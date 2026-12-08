package com.ecut.campuspocket.data.grades

import com.ecut.campuspocket.data.local.GradeEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 「GPA 模拟计算器」纯函数单测。
 *
 * 覆盖：原始 GPA、勾选 / 未勾选假设课程、临时覆盖已有课程分数、差值计算、
 * 空列表 / 0 学分防除零，以及「绝不修改原实体」的隔离性。
 */
class GpaSimulatorTest {

    // =========================================================================================
    // 1. 原始 GPA
    // =========================================================================================

    @Test
    fun `computes credit weighted actual gpa`() {
        val grades = listOf(
            grade(key = "a", credit = 3.0, gpa = 4.0),
            grade(key = "b", credit = 1.0, gpa = 2.0)
        )

        // (4.0×3 + 2.0×1) / 4 = 3.5
        assertEquals(3.5, GpaSimulator.actualGpa(grades), 0.0001)

        val result = GpaSimulator.calculate(grades)
        assertEquals(3.5, result.actualGpa, 0.0001)
        assertEquals(3.5, result.simulatedGpa, 0.0001)
        assertEquals(0.0, result.deltaGpa, 0.0001)
        assertEquals(4.0, result.actualCredits, 0.0001)
        assertEquals(4.0, result.simulatedCredits, 0.0001)
    }

    @Test
    fun `uses the jw gpa field instead of recomputing it locally`() {
        // 教务给的 jd 是 3.7，而本地按 87 分重算会得到 3.7 —— 但这里关键是用「绩点」口径，
        // 所以一门 87 分 / 3.7 绩点的课必须原样沿用，不因 score 文本而改变。
        val grades = listOf(grade(key = "a", credit = 2.0, gpa = 3.7, score = "87"))
        assertEquals(3.7, GpaSimulator.calculate(grades).simulatedGpa, 0.0001)
    }

    // =========================================================================================
    // 2. 假设课程（勾选 / 未勾选）
    // =========================================================================================

    @Test
    fun `enabled hypothetical course raises the simulated gpa`() {
        val grades = listOf(
            grade(key = "a", credit = 3.0, gpa = 3.0),
            grade(key = "b", credit = 1.0, gpa = 3.0)
        )
        // 当前 3.0；加一门 4 学分、95 分（绩点 4.5）的假设课：
        // (3.0×4 + 4.5×4) / 8 = 3.75
        val simulated = GpaSimulator.SimulatedCourse(
            id = "s1",
            name = "假设课程",
            credit = 4.0,
            score = 95.0,
            enabled = true
        )

        val result = GpaSimulator.calculate(grades, hypotheticalCourses = listOf(simulated))

        assertEquals(3.0, result.actualGpa, 0.0001)
        assertEquals(3.75, result.simulatedGpa, 0.0001)
        assertEquals(0.75, result.deltaGpa, 0.0001)
        assertEquals(4.0, result.actualCredits, 0.0001)
        assertEquals(8.0, result.simulatedCredits, 0.0001)
    }

    @Test
    fun `disabled hypothetical course is excluded entirely`() {
        val grades = listOf(grade(key = "a", credit = 3.0, gpa = 3.0))
        val disabled = GpaSimulator.SimulatedCourse(
            id = "s1",
            name = "未启用",
            credit = 5.0,
            score = 20.0,
            enabled = false
        )

        val result = GpaSimulator.calculate(grades, hypotheticalCourses = listOf(disabled))

        assertEquals(3.0, result.simulatedGpa, 0.0001)
        assertEquals(3.0, result.simulatedCredits, 0.0001)
        assertEquals(0.0, result.deltaGpa, 0.0001)
    }

    @Test
    fun `hypothetical course with zero credit does not affect the gpa`() {
        val grades = listOf(grade(key = "a", credit = 3.0, gpa = 3.0))
        val zeroCredit = GpaSimulator.SimulatedCourse(
            id = "s1",
            name = "零学分",
            credit = 0.0,
            score = 100.0,
            enabled = true
        )

        val result = GpaSimulator.calculate(grades, hypotheticalCourses = listOf(zeroCredit))

        assertEquals(3.0, result.simulatedGpa, 0.0001)
        assertEquals(3.0, result.simulatedCredits, 0.0001)
    }

    @Test
    fun `a failing hypothetical course lowers the simulated gpa`() {
        val grades = listOf(grade(key = "a", credit = 3.0, gpa = 4.0))
        // 不及格 0 分 ⇒ 绩点 0；(4.0×3 + 0×3) / 6 = 2.0
        val failing = GpaSimulator.SimulatedCourse(
            id = "s1",
            name = "不及格假设",
            credit = 3.0,
            score = 30.0,
            enabled = true
        )

        val result = GpaSimulator.calculate(grades, hypotheticalCourses = listOf(failing))

        assertEquals(2.0, result.simulatedGpa, 0.0001)
        assertEquals(-2.0, result.deltaGpa, 0.0001)
    }

    // =========================================================================================
    // 3. 临时覆盖已有课程分数
    // =========================================================================================

    @Test
    fun `score override replaces the stored gpa for that course only`() {
        val grades = listOf(
            grade(key = "a", credit = 2.0, gpa = 2.0, score = "70"),
            grade(key = "b", credit = 2.0, gpa = 4.0, score = "90")
        )
        // 把 a 覆盖成 100 分（绩点 5.0）：(5.0×2 + 4.0×2) / 4 = 4.5
        val result = GpaSimulator.calculate(grades, scoreOverrides = mapOf("a" to 100.0))

        assertEquals(3.0, result.actualGpa, 0.0001)
        assertEquals(4.5, result.simulatedGpa, 0.0001)
        assertEquals(1.5, result.deltaGpa, 0.0001)
        assertEquals(4.0, result.simulatedCredits, 0.0001)
    }

    @Test
    fun `score override below sixty yields zero gpa`() {
        val grades = listOf(grade(key = "a", credit = 2.0, gpa = 4.0))
        val result = GpaSimulator.calculate(grades, scoreOverrides = mapOf("a" to 59.0))
        assertEquals(0.0, result.simulatedGpa, 0.0001)
    }

    @Test
    fun `score override and hypothetical courses combine`() {
        val grades = listOf(grade(key = "a", credit = 2.0, gpa = 2.0))
        val hypothetical = GpaSimulator.SimulatedCourse(
            id = "s1",
            name = "假设",
            credit = 2.0,
            score = 85.0,
            enabled = true
        )
        // a 覆盖成 90 分（绩点 4.0）；假设 85 分（绩点 3.5）：
        // (4.0×2 + 3.5×2) / 4 = 3.75
        val result = GpaSimulator.calculate(
            actualGrades = grades,
            scoreOverrides = mapOf("a" to 90.0),
            hypotheticalCourses = listOf(hypothetical)
        )

        assertEquals(2.0, result.actualGpa, 0.0001)
        assertEquals(3.75, result.simulatedGpa, 0.0001)
        assertEquals(1.75, result.deltaGpa, 0.0001)
        assertEquals(2.0, result.actualCredits, 0.0001)
        assertEquals(4.0, result.simulatedCredits, 0.0001)
    }

    @Test
    fun `override for an unknown key is ignored`() {
        val grades = listOf(grade(key = "a", credit = 2.0, gpa = 3.0))
        val result = GpaSimulator.calculate(grades, scoreOverrides = mapOf("nope" to 100.0))
        assertEquals(3.0, result.simulatedGpa, 0.0001)
        assertEquals(0.0, result.deltaGpa, 0.0001)
    }

    // =========================================================================================
    // 4. 差值格式化
    // =========================================================================================

    @Test
    fun `formats positive negative and zero deltas`() {
        assertEquals("+0.08", GpaSimulator.formatDelta(0.08))
        assertEquals("-0.03", GpaSimulator.formatDelta(-0.03))
        assertEquals("±0.00", GpaSimulator.formatDelta(0.0))
        // 负零不能显示成 -0.00
        assertEquals("±0.00", GpaSimulator.formatDelta(-0.001))
        assertEquals("+0.50", GpaSimulator.formatDelta(0.5))
    }

    // =========================================================================================
    // 5. 空列表 / 0 学分防除零
    // =========================================================================================

    @Test
    fun `empty grade list yields zeros without dividing by zero`() {
        val result = GpaSimulator.calculate(emptyList())
        assertZeroResult(result)
        assertEquals(0.0, GpaSimulator.actualGpa(emptyList()), 0.0)
    }

    @Test
    fun `all zero credit grades yield zeros without NaN`() {
        val grades = listOf(
            grade(key = "a", credit = 0.0, gpa = 4.0),
            grade(key = "b", credit = 0.0, gpa = 3.0)
        )
        val result = GpaSimulator.calculate(grades)
        assertZeroResult(result)
    }

    @Test
    fun `negative or non finite credits are filtered out`() {
        val grades = listOf(
            grade(key = "a", credit = -2.0, gpa = 4.0),
            grade(key = "b", credit = Double.NaN, gpa = 5.0),
            grade(key = "c", credit = 2.0, gpa = 3.0)
        )
        val result = GpaSimulator.calculate(grades)
        assertEquals(3.0, result.simulatedGpa, 0.0001)
        assertEquals(2.0, result.simulatedCredits, 0.0001)
        assertFalse(result.simulatedGpa.isNaN())
    }

    @Test
    fun `only hypothetical courses still produce a finite gpa`() {
        val hypothetical = GpaSimulator.SimulatedCourse(
            id = "s1",
            name = "假设",
            credit = 3.0,
            score = 90.0,
            enabled = true
        )
        val result = GpaSimulator.calculate(
            actualGrades = emptyList(),
            hypotheticalCourses = listOf(hypothetical)
        )
        assertEquals(0.0, result.actualGpa, 0.0001)
        assertEquals(4.0, result.simulatedGpa, 0.0001)
        assertEquals(4.0, result.deltaGpa, 0.0001)
        assertEquals(0.0, result.actualCredits, 0.0001)
        assertEquals(3.0, result.simulatedCredits, 0.0001)
    }

    @Test
    fun `non finite gpa on a grade is treated as zero`() {
        val grades = listOf(
            grade(key = "a", credit = 2.0, gpa = Double.NaN),
            grade(key = "b", credit = 2.0, gpa = 4.0)
        )
        val result = GpaSimulator.calculate(grades)
        assertEquals(2.0, result.simulatedGpa, 0.0001)
    }

    // =========================================================================================
    // 6. 隔离性：绝不修改原实体
    // =========================================================================================

    @Test
    fun `calculate never mutates the original grade entities`() {
        val original = listOf(
            grade(key = "a", credit = 2.0, gpa = 2.0, score = "70"),
            grade(key = "b", credit = 3.0, gpa = 4.0, score = "90")
        )
        val snapshot = original.map { it.copy() }

        GpaSimulator.calculate(
            actualGrades = original,
            scoreOverrides = mapOf("a" to 100.0, "b" to 10.0),
            hypotheticalCourses = listOf(
                GpaSimulator.SimulatedCourse("s1", "假设", 4.0, 95.0, true)
            )
        )

        assertEquals(snapshot, original)
        // 逐个字段再确认一次，防止未来有人给 GradeEntity 加了引用类型字段。
        original.forEachIndexed { index, grade ->
            assertEquals(snapshot[index].key, grade.key)
            assertEquals(snapshot[index].score, grade.score)
            assertEquals(snapshot[index].gpa, grade.gpa, 0.0)
            assertEquals(snapshot[index].credit, grade.credit, 0.0)
        }
    }

    // =========================================================================================
    // 7. 分数换算与五级制预设
    // =========================================================================================

    @Test
    fun `converts percentage scores to five point gpa`() {
        assertEquals(0.0, GpaSimulator.scoreToGpa(0.0), 0.0)
        assertEquals(0.0, GpaSimulator.scoreToGpa(59.9), 0.0)
        assertEquals(1.0, GpaSimulator.scoreToGpa(60.0), 0.0001)
        assertEquals(2.5, GpaSimulator.scoreToGpa(75.0), 0.0001)
        assertEquals(4.0, GpaSimulator.scoreToGpa(90.0), 0.0001)
        assertEquals(5.0, GpaSimulator.scoreToGpa(100.0), 0.0001)
        // 超出 100 按 100 夹紧，不会溢出到 5 以上。
        assertEquals(5.0, GpaSimulator.scoreToGpa(120.0), 0.0001)
        // NaN / 无穷一律按 0 处理，避免把脏值带进加权求和。
        assertEquals(0.0, GpaSimulator.scoreToGpa(Double.NaN), 0.0)
        assertEquals(0.0, GpaSimulator.scoreToGpa(Double.POSITIVE_INFINITY), 0.0)
        assertEquals(0.0, GpaSimulator.scoreToGpa(Double.NEGATIVE_INFINITY), 0.0)
    }

    @Test
    fun `maps five level presets to scores and gpas`() {
        assertEquals(95.0, GpaSimulator.levelToScore("优秀")!!, 0.0)
        assertEquals(85.0, GpaSimulator.levelToScore("良好")!!, 0.0)
        assertEquals(75.0, GpaSimulator.levelToScore("中等")!!, 0.0)
        assertEquals(65.0, GpaSimulator.levelToScore("及格")!!, 0.0)
        assertEquals(0.0, GpaSimulator.levelToScore("不及格")!!, 0.0)
        assertNull(GpaSimulator.levelToScore("未知"))

        assertEquals(4.5, GpaSimulator.levelToGpa("优秀")!!, 0.0001)
        assertEquals(3.5, GpaSimulator.levelToGpa("良好")!!, 0.0001)
        assertNull(GpaSimulator.levelToGpa("未知"))
    }

    @Test
    fun `exposes exactly the five documented level presets`() {
        assertEquals(5, GpaSimulator.LEVEL_PRESETS.size)
        assertEquals(
            listOf("优秀", "良好", "中等", "及格", "不及格"),
            GpaSimulator.LEVEL_PRESETS.map { it.first }
        )
    }

    // =========================================================================================
    // helpers
    // =========================================================================================

    private fun assertZeroResult(result: GpaSimulator.GpaSimulationResult) {
        assertNotNull(result)
        assertEquals(0.0, result.actualGpa, 0.0)
        assertEquals(0.0, result.simulatedGpa, 0.0)
        assertEquals(0.0, result.deltaGpa, 0.0)
        assertEquals(0.0, result.actualCredits, 0.0)
        assertEquals(0.0, result.simulatedCredits, 0.0)
        assertFalse(result.actualGpa.isNaN())
        assertFalse(result.simulatedGpa.isNaN())
        assertTrue(result.deltaGpa.isFinite())
    }

    private fun grade(
        key: String,
        credit: Double,
        gpa: Double,
        score: String = "80"
    ) = GradeEntity(
        key = key,
        courseName = "课程 $key",
        score = score,
        credit = credit,
        gpa = gpa,
        term = "2025-2026 · 第1学期",
        courseCode = "C$key",
        nature = "必修",
        examType = "考试",
        passed = score.toDoubleOrNull()?.let { it >= 60 } ?: true,
        updatedAt = 0L
    )
}
