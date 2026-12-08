package com.ecut.campuspocket.data.grades

import com.ecut.campuspocket.data.local.GradeEntity

/**
 * 成绩页「GPA 模拟计算器」的纯函数计算层。
 *
 * ## 与真实成绩的隔离约束
 *
 * 本对象**只读** `GradeEntity`，绝不构造 / 修改 / 回写任何实体，也完全不碰 Room：
 * 模拟只活在 `GradesViewModel` 的内存状态里，退出模拟模式后 UI 直接回到真实数据，
 * 数据库里一行都不会变。因此这里的入参全部是值传递（`List<GradeEntity>` 只被读取）。
 *
 * ## 绩点口径
 *
 * 真实成绩的 `GradeEntity.gpa` 直接来自正方教务的 `jd` 字段（`JwAdapter.toGrade`），
 * 即教务自己算好的绩点，本项目不做二次换算 —— 这一点必须在模拟里保持一致：
 * **没有临时覆盖分的课程沿用 `grade.gpa`，不用本地公式重算**，否则「模拟后 GPA」
 * 会和「当前 GPA」出现在同一个口径下的两个不同算法，凭空产生差值。
 *
 * 只有当用户给某门课填了「预期的临时分数」时，才用本地公式把分数折成绩点：
 * - `< 60` → `0.0`（不及格不给绩点，与教务一致）；
 * - `60..100` → `((score - 50) / 10)`，夹紧到 `0.0..5.0`；
 * - 超出 `0..100` 的输入按 `0..100` 夹紧（滑杆/输入框的脏值兜底）。
 *
 * 五级制快捷预设按常模折算成百分制中位分（优秀 95 / 良好 85 / 中等 75 / 及格 65 / 不及格 0），
 * 落在同一套公式里，避免维护两套换算表后互相漂移。
 */
object GpaSimulator {

    /** 绩点上限（五分制）。 */
    const val MAX_GPA = 5.0

    /** 及格线：低于此分数绩点为 0。 */
    const val PASS_SCORE = 60.0

    /** 分数下界（滑杆 / 输入框兜底）。 */
    const val MIN_SCORE = 0.0

    /** 分数上界。 */
    const val MAX_SCORE = 100.0

    /**
     * 一门「待出分假设课程」。
     *
     * 只在内存里存在：`enabled = false` 表示用户暂时把它排除在模拟之外（勾选取消），
     * 仍保留在列表里方便重新勾上。
     */
    data class SimulatedCourse(
        val id: String,
        val name: String,
        val credit: Double,
        val score: Double,
        val enabled: Boolean = true
    )

    /**
     * 一次模拟的对比结果。
     *
     * @property actualGpa 真实加权绩点（未覆盖分、无假设课程）。
     * @property simulatedGpa 模拟后的加权绩点。
     * @property deltaGpa `simulatedGpa - actualGpa`。
     * @property actualCredits 真实总学分。
     * @property simulatedCredits 模拟后总学分（含启用中的假设课程）。
     */
    data class GpaSimulationResult(
        val actualGpa: Double,
        val simulatedGpa: Double,
        val deltaGpa: Double,
        val actualCredits: Double,
        val simulatedCredits: Double
    )

    /** 五级制快捷预设：等级名 -> 折算百分制分数。 */
    val LEVEL_PRESETS: List<Pair<String, Double>> = listOf(
        "优秀" to 95.0,
        "良好" to 85.0,
        "中等" to 75.0,
        "及格" to 65.0,
        "不及格" to 0.0
    )

    /**
     * 把百分制分数折成五分制绩点。
     *
     * 与教务口径对齐：`< 60` 为 `0.0`；`60..100` 为 `(score - 50) / 10`，夹紧 `0.0..5.0`。
     * 非有限值（NaN / Infinity）一律按 `0.0` 处理，避免把 NaN 带进加权求和。
     */
    fun scoreToGpa(score: Double): Double {
        if (!score.isFinite()) return 0.0
        val clamped = score.coerceIn(MIN_SCORE, MAX_SCORE)
        if (clamped < PASS_SCORE) return 0.0
        return ((clamped - 50.0) / 10.0).coerceIn(0.0, MAX_GPA)
    }

    /** 五级制等级名折成百分制分数；未知等级返回 `null`。 */
    fun levelToScore(level: String): Double? =
        LEVEL_PRESETS.firstOrNull { it.first == level.trim() }?.second

    /** 五级制等级名直接折成绩点；未知等级返回 `null`。 */
    fun levelToGpa(level: String): Double? = levelToScore(level)?.let { scoreToGpa(it) }

    /**
     * 真实成绩的加权绩点；总学分为 0 时返回 `0.0`（不除零、不产生 NaN）。
     */
    fun actualGpa(grades: List<GradeEntity>): Double {
        val credited = grades.filter { it.credit.isFinite() && it.credit > 0.0 }
        val totalCredit = credited.sumOf { it.credit }
        if (!totalCredit.isFinite() || totalCredit <= 0.0) return 0.0
        val weighted = credited.sumOf { safeGpa(it.gpa) * it.credit }
        if (!weighted.isFinite()) return 0.0
        return weighted / totalCredit
    }

    /**
     * 完整的模拟计算。
     *
     * @param actualGrades 真实成绩（只读，不会被修改）。
     * @param scoreOverrides `grade.key -> 预期分数`：命中时用覆盖分折成的绩点替代 `grade.gpa`。
     *   **只影响模拟结果**，[GpaSimulationResult.actualGpa] 永远按真实绩点计算。
     * @param hypotheticalCourses 待出分假设课程；只有 `enabled == true` 且 `credit > 0` 的参与计算。
     *
     * 空列表 / 总学分为 0 一律返回 0.0 的绩点，绝不出现除零或 NaN。
     */
    fun calculate(
        actualGrades: List<GradeEntity>,
        scoreOverrides: Map<String, Double> = emptyMap(),
        hypotheticalCourses: List<SimulatedCourse> = emptyList()
    ): GpaSimulationResult {
        val baseGrades = actualGrades.filter { it.credit.isFinite() && it.credit > 0.0 }
        val actualCredits = baseGrades.sumOf { it.credit }
        // 真实基线必须**完全不看**覆盖分与假设课程：它就是用户当前在成绩页看到的那个数字。
        // 这里若把 overrides 传进去，「当前 GPA → 模拟后 GPA」的两端会共用同一套覆盖，差值恒为 0。
        val actual = weightedGpaOf(baseGrades, emptyMap())

        // 假设课程：勾选启用 + 学分有效才并入。分数异常时按 0 分（0 绩点）处理，
        // 而不是整门课消失 —— 用户删掉勾选才是「不参与」的正确表达。
        val simulatedCourses = hypotheticalCourses.filter {
            it.enabled && it.credit.isFinite() && it.credit > 0.0
        }
        val simulatedCredits = actualCredits + simulatedCourses.sumOf { it.credit }

        var weightedSum = baseGrades.sumOf { grade ->
            safeGpa(scoreOverrides[grade.key]?.let { scoreToGpa(it) } ?: grade.gpa) * grade.credit
        }
        simulatedCourses.forEach { course ->
            weightedSum += scoreToGpa(course.score) * course.credit
        }

        // 两个总和都必须是有限值：脏输入（NaN 学分等）已在上面过滤，这里只做最后一道闸。
        if (!actualCredits.isFinite() || actualCredits < 0.0) {
            return GpaSimulationResult(0.0, 0.0, 0.0, 0.0, 0.0)
        }
        val simulated = if (!simulatedCredits.isFinite() || simulatedCredits <= 0.0) {
            0.0
        } else if (!weightedSum.isFinite()) {
            0.0
        } else {
            weightedSum / simulatedCredits
        }
        val actualSafe = if (actual.isFinite()) actual else 0.0
        val delta = if (simulated.isFinite()) simulated - actualSafe else 0.0
        return GpaSimulationResult(
            actualGpa = actualSafe,
            simulatedGpa = simulated,
            deltaGpa = if (delta.isFinite()) delta else 0.0,
            actualCredits = actualCredits,
            simulatedCredits = if (simulatedCredits.isFinite()) simulatedCredits else actualCredits
        )
    }

    /**
     * 把差值格式化成 `+0.08` / `-0.03` / `±0.00`。
     *
     * 保留两位小数；`-0.00` 归一成 `±0.00`，避免出现负零这种看着像 bug 的字符串。
     */
    fun formatDelta(delta: Double): String {
        if (!delta.isFinite()) return "±0.00"
        val scaled = Math.round(delta * 100.0) / 100.0
        return when {
            scaled > 0.0 -> "+%.2f".format(scaled)
            scaled < 0.0 -> "%.2f".format(scaled)
            else -> "±0.00"
        }
    }

    private fun weightedGpaOf(
        grades: List<GradeEntity>,
        scoreOverrides: Map<String, Double>
    ): Double {
        val totalCredit = grades.sumOf { it.credit }
        if (!totalCredit.isFinite() || totalCredit <= 0.0) return 0.0
        val weighted = grades.sumOf { grade ->
            safeGpa(scoreOverrides[grade.key]?.let { scoreToGpa(it) } ?: grade.gpa) * grade.credit
        }
        if (!weighted.isFinite()) return 0.0
        return weighted / totalCredit
    }

    /** 绩点兜底：非有限值按 0 处理，并夹紧到 `0..MAX_GPA`。 */
    private fun safeGpa(gpa: Double): Double {
        if (!gpa.isFinite()) return 0.0
        return gpa.coerceIn(0.0, MAX_GPA)
    }
}
