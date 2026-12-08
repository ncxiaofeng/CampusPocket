package com.ecut.campuspocket.data.running

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * 校园跑进度统计 / 学期隔离 / 记录合并的纯函数单测。
 *
 * 覆盖任务要求的全部边界：
 * 1. 常规进度（次数与里程同步推进）；
 * 2. 已达标（次数 + 里程均达标 / 仅次数达标但里程未达标）；
 * 3. 临近截止（剩余 1~6 天不把每周次数放大 7 倍、当天截止、已过截止日）；
 * 4. 非法目标值（0 / 负数 / NaN / 截止日期无法解析）防除零、防 Infinity；
 * 5. 跨学期重置与旧学期记录隔离；
 * 6. 远端记录与手动补录合并去重（手动记录绝不丢失）。
 */
class CampusRunCalculatorTest {

    /** 2026–2027 学年第一学期（秋季）：2026-08-01 .. 2027-01-31。 */
    private val autumnKey = "2026-2027-1"

    // =========================================================================================
    // 1. 常规进度
    // =========================================================================================

    @Test
    fun `computes regular progress from count and distance`() {
        val goal = goal(
            targetCount = 30,
            targetDistanceKm = 60.0,
            deadlineDate = "2026-12-31"
        )
        // 11 月每次 2 km 跑了 10 次 ⇒ 20 km；距 12-31 还有 28 天（4 周）。
        val records = records(count = 10, distanceKm = 2.0, startDate = LocalDate.of(2026, 11, 1))
        val today = LocalDate.of(2026, 12, 3)

        val stats = CampusRunCalculator.calculate(goal, records, today)

        assertEquals(10, stats.completedCount)
        assertEquals(20, stats.remainingCount)
        assertEquals(20.0, stats.completedDistanceKm, 1e-9)
        assertEquals(40.0, stats.remainingDistanceKm, 1e-9)
        // 次数 10/30 与里程 20/60 都是 1/3，取较紧的一项。
        assertFraction(1f / 3f, stats.progressFraction)
        assertEquals(28, stats.daysUntilDeadline)
        assertFalse(stats.isGoalReached)
        assertFalse(stats.isOverdue)
        // ceil(20 / (28/7)) = ceil(20/4) = 5
        assertEquals(5, stats.requiredRunsPerWeek)
    }

    @Test
    fun `progress fraction follows the tighter of count and distance`() {
        val goal = goal(
            targetCount = 10,
            targetDistanceKm = 100.0,
            deadlineDate = "2026-12-31"
        )
        val records = records(count = 5, distanceKm = 2.0, startDate = LocalDate.of(2026, 11, 1))

        val stats = CampusRunCalculator.calculate(goal, records, LocalDate.of(2026, 11, 20))

        // 次数 5/10 = 0.5，里程 10/100 = 0.1 ⇒ 进度只能算 0.1。
        assertFraction(0.1f, stats.progressFraction)
    }

    // =========================================================================================
    // 2. 已达标
    // =========================================================================================

    @Test
    fun `marks goal reached when both count and distance are satisfied`() {
        val goal = goal(
            targetCount = 30,
            targetDistanceKm = 60.0,
            deadlineDate = "2026-12-31"
        )
        val records = records(count = 30, distanceKm = 2.0, startDate = LocalDate.of(2026, 11, 1))

        val stats = CampusRunCalculator.calculate(goal, records, LocalDate.of(2026, 12, 20))

        assertEquals(30, stats.completedCount)
        assertEquals(0, stats.remainingCount)
        assertEquals(0.0, stats.remainingDistanceKm, 1e-9)
        assertFraction(1f, stats.progressFraction)
        assertTrue(stats.isGoalReached)
        assertFalse(stats.isOverdue)
        // 已达标 ⇒ 每周要求恒为 0
        assertEquals(0, stats.requiredRunsPerWeek)
    }

    @Test
    fun `count reached but distance short is not a reached goal`() {
        val goal = goal(
            targetCount = 10,
            targetDistanceKm = 60.0,
            deadlineDate = "2026-12-31"
        )
        // 10 次 × 2 km = 20 km，次数达标（10/10），里程只到 1/3。
        val records = records(count = 10, distanceKm = 2.0, startDate = LocalDate.of(2026, 11, 1))

        val stats = CampusRunCalculator.calculate(goal, records, LocalDate.of(2026, 11, 20))

        assertEquals(10, stats.completedCount)
        assertEquals(0, stats.remainingCount)
        assertEquals(40.0, stats.remainingDistanceKm, 1e-9)
        assertFalse("里程未达标就不能算达标", stats.isGoalReached)
        assertFraction(1f / 3f, stats.progressFraction)
        // 次数已满 ⇒ 不再要求每周跑几趟（里程缺口不按「趟数」二次放大）
        assertEquals(0, stats.requiredRunsPerWeek)
    }

    @Test
    fun `marking reaches goal when either target is disabled`() {
        // 只卡次数：里程目标 0 视为不要求。
        val countOnly = CampusRunCalculator.calculate(
            goal(targetCount = 3, targetDistanceKm = 0.0, deadlineDate = "2026-12-31"),
            records(count = 3, distanceKm = 0.1, startDate = LocalDate.of(2026, 11, 1)),
            LocalDate.of(2026, 11, 20)
        )
        assertTrue(countOnly.isGoalReached)
        assertFraction(1f, countOnly.progressFraction)
    }

    // =========================================================================================
    // 3. 临近截止（严禁把「每周次数」放大 7 倍）
    // =========================================================================================

    @Test
    fun `one day left does not multiply weekly requirement by seven`() {
        val today = LocalDate.of(2026, 12, 30)
        val goal = goal(targetCount = 30, targetDistanceKm = 0.0, deadlineDate = "2026-12-31")
        val records = records(count = 10, distanceKm = 2.0, startDate = LocalDate.of(2026, 11, 1))

        val stats = CampusRunCalculator.calculate(goal, records, today)

        assertEquals(1, stats.daysUntilDeadline)
        assertEquals(20, stats.remainingCount)
        // 若按 `remaining / (days/7)` 会得到 140，这里必须直接等于剩余次数。
        assertEquals(20, stats.requiredRunsPerWeek)
    }

    @Test
    fun `six days left still behaves as a single week`() {
        val today = LocalDate.of(2026, 12, 25)
        val goal = goal(targetCount = 30, targetDistanceKm = 0.0, deadlineDate = "2026-12-31")
        val records = records(count = 10, distanceKm = 2.0, startDate = LocalDate.of(2026, 11, 1))

        val stats = CampusRunCalculator.calculate(goal, records, today)

        assertEquals(6, stats.daysUntilDeadline)
        assertEquals(20, stats.requiredRunsPerWeek)
    }

    @Test
    fun `deadline today keeps requirement equal to remaining count`() {
        val today = LocalDate.of(2026, 12, 31)
        val goal = goal(targetCount = 30, targetDistanceKm = 0.0, deadlineDate = "2026-12-31")
        val records = records(count = 25, distanceKm = 2.0, startDate = LocalDate.of(2026, 11, 1))

        val stats = CampusRunCalculator.calculate(goal, records, today)

        assertEquals(0, stats.daysUntilDeadline)
        assertEquals(5, stats.remainingCount)
        assertEquals(5, stats.requiredRunsPerWeek)
        assertFalse("今天截止还没到 0 点，不能判成已过期", stats.isOverdue)
    }

    @Test
    fun `past deadline yields overdue and zero weekly requirement`() {
        val today = LocalDate.of(2026, 12, 3)
        val goal = goal(targetCount = 30, targetDistanceKm = 0.0, deadlineDate = "2026-11-30")
        val records = records(count = 10, distanceKm = 2.0, startDate = LocalDate.of(2026, 11, 1))

        val stats = CampusRunCalculator.calculate(goal, records, today)

        assertEquals(-3, stats.daysUntilDeadline)
        assertEquals(20, stats.remainingCount)
        assertTrue(stats.isOverdue)
        assertFalse(stats.isGoalReached)
        // 已过截止：绝不产出负数 / Infinity / NaN
        assertEquals(0, stats.requiredRunsPerWeek)
        assertTrue(stats.progressFraction.isFinite())
        assertTrue(stats.progressFraction in 0f..1f)
    }

    @Test
    fun `past deadline but goal already reached is not overdue`() {
        val today = LocalDate.of(2026, 12, 3)
        val goal = goal(targetCount = 5, targetDistanceKm = 10.0, deadlineDate = "2026-11-30")
        val records = records(count = 5, distanceKm = 2.0, startDate = LocalDate.of(2026, 11, 1))

        val stats = CampusRunCalculator.calculate(goal, records, today)

        assertTrue(stats.isGoalReached)
        assertFalse("达标之后路过截止日不算逾期", stats.isOverdue)
        assertEquals(0, stats.requiredRunsPerWeek)
    }

    // =========================================================================================
    // 4. 非法目标值防除零 / 防 Infinity
    // =========================================================================================

    @Test
    fun `zero targets are treated as already completed without division`() {
        val goal = goal(targetCount = 0, targetDistanceKm = 0.0, deadlineDate = "2026-12-31")

        val stats = CampusRunCalculator.calculate(goal, emptyList(), LocalDate.of(2026, 11, 20))

        assertEquals(0, stats.remainingCount)
        assertEquals(0.0, stats.remainingDistanceKm, 1e-9)
        assertFraction(1f, stats.progressFraction)
        assertTrue(stats.isGoalReached)
        assertEquals(0, stats.requiredRunsPerWeek)
    }

    @Test
    fun `negative targets are clamped and never divide by zero`() {
        val goal = goal(targetCount = -8, targetDistanceKm = -20.0, deadlineDate = "2026-12-31")

        val stats = CampusRunCalculator.calculate(
            goal,
            records(count = 2, distanceKm = 2.0, startDate = LocalDate.of(2026, 11, 1)),
            LocalDate.of(2026, 11, 20)
        )

        // 两项都不做要求 ⇒ 视为已完成，进度锁在 1f，不是 NaN / Infinity。
        assertTrue(stats.isGoalReached)
        assertFraction(1f, stats.progressFraction)
        assertEquals(0, stats.remainingCount)
        assertEquals(0.0, stats.remainingDistanceKm, 1e-9)
        assertEquals(0, stats.requiredRunsPerWeek)
    }

    @Test
    fun `non finite and negative distances are sanitized`() {
        val goal = goal(targetCount = 4, targetDistanceKm = 8.0, deadlineDate = "2026-12-31")
        val records = listOf(
            record(id = "a", date = "2026-11-01", distanceKm = 2.0),
            record(id = "b", date = "2026-11-02", distanceKm = -5.0),
            record(id = "c", date = "2026-11-03", distanceKm = Double.NaN),
            record(id = "d", date = "2026-11-04", distanceKm = Double.POSITIVE_INFINITY),
            record(id = "e", date = "2026-11-05", distanceKm = 2.0)
        )

        val stats = CampusRunCalculator.calculate(goal, records, LocalDate.of(2026, 11, 20))

        // 脏里程归 0，但次数照算（5 次里有 2 次有效里程）。
        assertEquals(5, stats.completedCount)
        assertEquals(4.0, stats.completedDistanceKm, 1e-9)
        assertTrue(stats.completedDistanceKm.isFinite())
        // 次数 5/4 已超额，里程 4/8 = 0.5 才是瓶颈 ⇒ 进度 0.5（且必须夹在 0f..1f）
        assertFraction(0.5f, stats.progressFraction)
    }

    @Test
    fun `unparsable deadline falls back to the semester window end`() {
        val goal = goal(targetCount = 10, targetDistanceKm = 20.0, deadlineDate = "不是日期")

        val stats = CampusRunCalculator.calculate(goal, emptyList(), LocalDate.of(2026, 11, 20))

        // 秋季学期窗口末日 2027-01-31 ⇒ 2026-11-20 到 2027-01-31 共 72 天。
        assertEquals(72, stats.daysUntilDeadline)
        assertEquals(0.0, stats.completedDistanceKm, 1e-9)
    }

    @Test
    fun `records with unparsable dates are skipped instead of counted`() {
        val goal = goal(targetCount = 10, targetDistanceKm = 20.0, deadlineDate = "2026-12-31")
        val records = listOf(
            record(id = "a", date = "2026-11-01", distanceKm = 2.0),
            record(id = "b", date = "2026-13-45", distanceKm = 2.0),
            record(id = "c", date = "", distanceKm = 2.0)
        )

        val stats = CampusRunCalculator.calculate(goal, records, LocalDate.of(2026, 11, 20))

        assertEquals(1, stats.completedCount)
        assertEquals(2.0, stats.completedDistanceKm, 1e-9)
    }

    // =========================================================================================
    // 5. 跨学期隔离与新学期重置
    // =========================================================================================

    @Test
    fun `old semester records never leak into the new semester stats`() {
        val springGoal = CampusRunCalculator.newSemesterGoal(
            previous = goal(targetCount = 30, targetDistanceKm = 60.0, deadlineDate = "2027-01-31"),
            semesterKey = "2026-2027-2",
            fallbackDate = LocalDate.of(2027, 3, 1)
        )
        assertEquals("2026-2027-2", springGoal.semesterKey)
        assertEquals("2027-07-31", springGoal.deadlineDate)
        // 用户自定义的目标次数 / 里程 / 单次里程必须保留
        assertEquals(30, springGoal.targetCount)
        assertEquals(60.0, springGoal.targetDistanceKm, 1e-9)
        assertEquals(2.0, springGoal.defaultSingleDistanceKm, 1e-9)

        val records = listOf(
            // 旧学期：带显式 semesterKey
            record(id = "old-1", date = "2026-11-10", distanceKm = 2.0, semesterKey = autumnKey),
            record(id = "old-2", date = "2026-12-01", distanceKm = 2.0, semesterKey = autumnKey),
            // 旧学期：semesterKey 留空，但日期落在秋季窗口内 ⇒ 同样不算新学期
            record(id = "old-3", date = "2027-01-20", distanceKm = 2.0),
            // 新学期
            record(id = "new-1", date = "2027-03-05", distanceKm = 2.0),
            record(id = "new-2", date = "2027-03-12", distanceKm = 2.0, semesterKey = "2026-2027-2")
        )

        val stats = CampusRunCalculator.calculate(
            springGoal,
            records,
            LocalDate.of(2027, 3, 20)
        )

        assertEquals("旧学期 3 条必须被隔离", 2, stats.completedCount)
        assertEquals(4.0, stats.completedDistanceKm, 1e-9)
        assertEquals(28, stats.remainingCount)
    }

    @Test
    fun `spring semester key maps to a february to july window`() {
        val window = CampusRunCalculator.semesterWindowOf("2026-2027-2", LocalDate.of(2027, 3, 1))

        assertEquals("2026-2027-2", window.key)
        assertEquals(LocalDate.of(2027, 2, 1), window.startDate)
        assertEquals(LocalDate.of(2027, 7, 31), window.endDate)
    }

    @Test
    fun `semester for a month outside august to january is the spring term`() {
        val semester = CampusRunCalculator.semesterFor(LocalDate.of(2027, 3, 15))

        assertEquals("2026-2027-2", semester.key)
        assertFalse(LocalDate.of(2027, 3, 15).isBefore(semester.startDate))
        assertFalse(LocalDate.of(2027, 3, 15).isAfter(semester.endDate))
    }

    @Test
    fun `default goal targets the current semester window end`() {
        val goal = CampusRunCalculator.defaultGoal(LocalDate.of(2026, 12, 8))

        assertEquals("2026-2027-1", goal.semesterKey)
        assertEquals("2027-01-31", goal.deadlineDate)
        assertEquals(30, goal.targetCount)
        assertEquals(60.0, goal.targetDistanceKm, 1e-9)
        assertEquals(2.0, goal.defaultSingleDistanceKm, 1e-9)
    }

    @Test
    fun `new semester goal falls back to defaults when there is no previous goal`() {
        val goal = CampusRunCalculator.newSemesterGoal(
            previous = null,
            semesterKey = "2027-2028-1",
            fallbackDate = LocalDate.of(2027, 9, 10)
        )

        assertEquals("2027-2028-1", goal.semesterKey)
        assertEquals("2028-01-31", goal.deadlineDate)
        assertEquals(30, goal.targetCount)
        assertEquals(60.0, goal.targetDistanceKm, 1e-9)
        assertEquals(2.0, goal.defaultSingleDistanceKm, 1e-9)
    }

    @Test
    fun `unparsable semester key normalizes to the fallback semester`() {
        assertEquals(
            "2026-2027-1",
            CampusRunCalculator.normalizeSemesterKey("", LocalDate.of(2026, 11, 1))
        )
        assertEquals(
            "2026-2027-1",
            CampusRunCalculator.normalizeSemesterKey(" 2026 - 2027 - 1 ", LocalDate.of(2026, 11, 1))
        )
    }

    // =========================================================================================
    // 6. 远端与手动记录合并去重
    // =========================================================================================

    @Test
    fun `manual records are preserved when remote syncs the same id`() {
        val local = listOf(
            record(
                id = "shared",
                date = "2026-11-10",
                distanceKm = 2.0,
                source = CampusRunSource.MANUAL,
                note = "手动补录",
                recordedAt = 1_000L
            ),
            record(id = "manual-only", date = "2026-11-11", distanceKm = 2.0, recordedAt = 1_100L)
        )
        val remote = listOf(
            record(
                id = "shared",
                date = "2026-11-10",
                distanceKm = 5.0,
                source = CampusRunSource.REMOTE_SYNC,
                recordedAt = 9_999L
            ),
            record(
                id = "remote-only",
                date = "2026-11-12",
                distanceKm = 3.0,
                source = CampusRunSource.REMOTE_SYNC,
                recordedAt = 2_000L
            )
        )

        val merged = CampusRunCalculator.mergeRecords(local, remote)

        assertEquals(3, merged.size)
        val shared = merged.first { it.id == "shared" }
        assertEquals("手动补录绝不能被远端覆盖", 2.0, shared.distanceKm, 1e-9)
        assertEquals(CampusRunSource.MANUAL, shared.source)
        assertEquals("手动补录", shared.note)
        assertTrue(merged.any { it.id == "manual-only" })
        assertTrue(merged.any { it.id == "remote-only" })
        // 日期倒序：11-12 → 11-11 → 11-10
        assertEquals(listOf("2026-11-12", "2026-11-11", "2026-11-10"), merged.map { it.date })
    }

    @Test
    fun `merging twice is idempotent and keeps a single copy per id`() {
        val local = listOf(record(id = "a", date = "2026-11-10", distanceKm = 2.0, recordedAt = 10L))
        val remote = listOf(
            record(
                id = "b",
                date = "2026-11-11",
                distanceKm = 3.0,
                source = CampusRunSource.REMOTE_SYNC,
                recordedAt = 20L
            )
        )

        val once = CampusRunCalculator.mergeRecords(local, remote)
        val twice = CampusRunCalculator.mergeRecords(once, remote)

        assertEquals(once, twice)
        assertEquals(2, twice.size)
    }

    @Test
    fun `remote duplicate ids keep the newest recordedAt`() {
        val older = record(
            id = "dup",
            date = "2026-11-10",
            distanceKm = 2.0,
            source = CampusRunSource.REMOTE_SYNC,
            recordedAt = 100L
        )
        val newer = record(
            id = "dup",
            date = "2026-11-10",
            distanceKm = 4.0,
            source = CampusRunSource.REMOTE_SYNC,
            recordedAt = 200L
        )

        val merged = CampusRunCalculator.mergeRecords(emptyList(), listOf(older, newer))

        assertEquals(1, merged.size)
        assertEquals(4.0, merged.first().distanceKm, 1e-9)
    }

    @Test
    fun `records without an id are dropped during merge`() {
        val merged = CampusRunCalculator.mergeRecords(
            listOf(record(id = "ok", date = "2026-11-10", distanceKm = 2.0)),
            listOf(
                record(id = "", date = "2026-11-11", distanceKm = 9.0),
                record(id = "   ", date = "2026-11-12", distanceKm = 9.0)
            )
        )

        assertEquals(1, merged.size)
        assertEquals("ok", merged.first().id)
    }

    @Test
    fun `merged records feed the same statistics as a hand built list`() {
        val goal = goal(targetCount = 5, targetDistanceKm = 10.0, deadlineDate = "2026-12-31")
        val local = listOf(
            record(id = "m1", date = "2026-11-01", distanceKm = 2.0, recordedAt = 10L),
            record(id = "m2", date = "2026-11-02", distanceKm = 2.0, recordedAt = 20L)
        )
        val remote = listOf(
            record(
                id = "r1",
                date = "2026-11-03",
                distanceKm = 2.0,
                source = CampusRunSource.REMOTE_SYNC,
                recordedAt = 30L
            ),
            // 与本地 m1 同 id：保持手动记录
            record(
                id = "m1",
                date = "2026-11-01",
                distanceKm = 99.0,
                source = CampusRunSource.REMOTE_SYNC,
                recordedAt = 40L
            )
        )

        val merged = CampusRunCalculator.mergeRecords(local, remote)
        val stats = CampusRunCalculator.calculate(goal, merged, LocalDate.of(2026, 11, 20))

        assertEquals(3, stats.completedCount)
        assertEquals(6.0, stats.completedDistanceKm, 1e-9)
        assertFalse(stats.isGoalReached)
    }

    // =========================================================================================
    // 辅助构造
    // =========================================================================================

    /** 进度分数断言：浮点容差比较，避免 1f/3f 这类循环小数在 Float 精度下判等失败。 */
    private fun assertFraction(expected: Float, actual: Float) {
        assertTrue(
            "progressFraction 期望 $expected 实际 $actual",
            kotlin.math.abs(expected - actual) <= 1e-5f
        )
    }

    private fun goal(
        targetCount: Int,
        targetDistanceKm: Double,
        deadlineDate: String
    ) = CampusRunGoal(
        semesterKey = autumnKey,
        targetCount = targetCount,
        targetDistanceKm = targetDistanceKm,
        deadlineDate = deadlineDate,
        defaultSingleDistanceKm = 2.0
    )

    private fun record(
        id: String,
        date: String,
        distanceKm: Double,
        source: CampusRunSource = CampusRunSource.MANUAL,
        note: String = "",
        semesterKey: String = "",
        recordedAt: Long = 0L
    ) = CampusRunRecord(
        id = id,
        date = date,
        distanceKm = distanceKm,
        source = source,
        note = note,
        semesterKey = semesterKey,
        recordedAt = recordedAt
    )

    private fun records(
        count: Int,
        distanceKm: Double,
        startDate: LocalDate
    ): List<CampusRunRecord> = (0 until count).map { index ->
        record(
            id = "r$index",
            date = startDate.plusDays(index.toLong()).toString(),
            distanceKm = distanceKm,
            recordedAt = index.toLong() + 1L
        )
    }
}
