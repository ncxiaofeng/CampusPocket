package com.ecut.campuspocket.data.grades

import com.ecut.campuspocket.data.local.GradeEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 教务出分提醒的「增量筛选 / 去重」纯函数单测。
 *
 * 覆盖任务要求：
 * 1. 首次 seed 不轰炸；
 * 2. 新增科目检出；
 * 3. 重复科目过滤；
 * 4. 额外边界：空列表、一次出分超上限、空 key、教务换 row_id。
 */
class GradeAlertDiffTest {

    // =========================================================================================
    // 1. 首次 seed 不轰炸
    // =========================================================================================

    @Test
    fun `first run with empty local cache seeds all grades instead of notifying`() {
        // 用户第一次开提醒、本机还没有任何成绩缓存：教务返回的十几门全是存量。
        val latest = (1..12).map { grade(key = "k$it") }

        val plan = GradeAlertDiff.plan(
            existingKeys = emptySet(),
            latestGrades = latest,
            seeded = false,
            alreadyNotifiedKeys = emptySet()
        )

        assertEquals(12, plan.seedKeys.size)
        assertTrue("首次基线绝不能推送任何通知", plan.notifyGrades.isEmpty())
        assertEquals(0, plan.suppressedCount)
        assertFalse(plan.isEmpty)
        assertEquals(latest.map { it.key }, plan.seedKeys)
    }

    @Test
    fun `seeded flag prevents the seed branch from re-running`() {
        // 基线已建立：同样的「本地为空」情形不能再 seed，而是走正常增量判断。
        val latest = (1..3).map { grade(key = "k$it") }

        val plan = GradeAlertDiff.plan(
            existingKeys = emptySet(),
            latestGrades = latest,
            seeded = true,
            alreadyNotifiedKeys = emptySet()
        )

        assertTrue(plan.seedKeys.isEmpty())
        assertEquals(3, plan.notifyGrades.size)
    }

    @Test
    fun `empty latest list produces an empty plan and never clears the baseline`() {
        val plan = GradeAlertDiff.plan(
            existingKeys = setOf("k1"),
            latestGrades = emptyList(),
            seeded = false,
            alreadyNotifiedKeys = emptySet()
        )
        assertTrue(plan.isEmpty)
        assertTrue(plan.seedKeys.isEmpty())
        assertTrue(plan.notifyGrades.isEmpty())
    }

    // =========================================================================================
    // 2. 新增科目检出
    // =========================================================================================

    @Test
    fun `detects newly published grades only`() {
        val latest = listOf(grade("old1"), grade("old2"), grade("new1"))

        val plan = GradeAlertDiff.plan(
            existingKeys = setOf("old1", "old2"),
            latestGrades = latest,
            seeded = true,
            alreadyNotifiedKeys = emptySet()
        )

        assertTrue(plan.seedKeys.isEmpty())
        assertEquals(listOf("new1"), plan.notifyGrades.map { it.key })
        assertEquals(0, plan.suppressedCount)
    }

    @Test
    fun `detects multiple new grades in the jw return order`() {
        val latest = listOf(grade("a"), grade("b"), grade("c"), grade("d"))

        val plan = GradeAlertDiff.plan(
            existingKeys = setOf("a", "c"),
            latestGrades = latest,
            seeded = true
        )

        assertEquals(listOf("b", "d"), plan.notifyGrades.map { it.key })
    }

    // =========================================================================================
    // 3. 重复科目过滤
    // =========================================================================================

    @Test
    fun `filters out grades that were already notified`() {
        // 本地没有 "k1" 的 key（例如换了 row_id），但历史上已经推过 —— 不能重复弹。
        val plan = GradeAlertDiff.plan(
            existingKeys = emptySet(),
            latestGrades = listOf(grade("k1"), grade("k2")),
            seeded = true,
            alreadyNotifiedKeys = setOf("k1")
        )

        assertEquals(listOf("k2"), plan.notifyGrades.map { it.key })
    }

    @Test
    fun `dedupes repeated keys inside a single round`() {
        val latest = listOf(
            grade("dup", name = "高等数学"),
            grade("dup", name = "高等数学（重复行）"),
            grade("solo")
        )

        val plan = GradeAlertDiff.plan(
            existingKeys = emptySet(),
            latestGrades = latest,
            seeded = true
        )

        assertEquals(listOf("dup", "solo"), plan.notifyGrades.map { it.key })
        assertEquals("保留教务返回的第一个同名行", "高等数学", plan.notifyGrades[0].courseName)
    }

    @Test
    fun `drops blank keys because they cannot be deduped`() {
        val latest = listOf(grade(""), grade("valid"))

        val plan = GradeAlertDiff.plan(
            existingKeys = emptySet(),
            latestGrades = latest,
            seeded = true
        )

        assertEquals(listOf("valid"), plan.notifyGrades.map { it.key })
    }

    @Test
    fun `returns an empty plan when nothing is new`() {
        val latest = listOf(grade("a"), grade("b"))

        val plan = GradeAlertDiff.plan(
            existingKeys = setOf("a", "b"),
            latestGrades = latest,
            seeded = true,
            alreadyNotifiedKeys = setOf("a", "b")
        )

        assertTrue(plan.isEmpty)
        assertEquals(0, plan.suppressedCount)
    }

    // =========================================================================================
    // 4. 系统通知限流：超上限截断
    // =========================================================================================

    @Test
    fun `caps a burst of results to the per round maximum`() {
        val latest = (1..12).map { grade(key = "new$it") }

        val plan = GradeAlertDiff.plan(
            existingKeys = emptySet(),
            latestGrades = latest,
            seeded = true
        )

        assertEquals(GradeAlertDiff.MAX_NOTIFY_PER_ROUND, plan.notifyGrades.size)
        assertEquals(5, plan.notifyGrades.size)
        assertEquals(7, plan.suppressedCount)
        // 截断保留教务返回的前 N 门，而不是随机挑。
        assertEquals(listOf("new1", "new2", "new3", "new4", "new5"), plan.notifyGrades.map { it.key })
    }

    @Test
    fun `respects a custom per round maximum`() {
        val latest = (1..4).map { grade(key = "n$it") }

        val plan = GradeAlertDiff.plan(
            existingKeys = emptySet(),
            latestGrades = latest,
            seeded = true,
            maxNotifications = 2
        )

        assertEquals(2, plan.notifyGrades.size)
        assertEquals(2, plan.suppressedCount)
    }

    @Test
    fun `zero maximum suppresses everything without crashing`() {
        val latest = (1..3).map { grade(key = "n$it") }

        val plan = GradeAlertDiff.plan(
            existingKeys = emptySet(),
            latestGrades = latest,
            seeded = true,
            maxNotifications = 0
        )

        assertTrue(plan.notifyGrades.isEmpty())
        assertEquals(3, plan.suppressedCount)
        assertTrue(plan.isEmpty)
    }

    // =========================================================================================
    // 5. findNewlyPublishedGrades 直接断言（同一套规则的可测试形态）
    // =========================================================================================

    @Test
    fun `findNewlyPublishedGrades returns only unseen and un notified keys`() {
        val latest = listOf(grade("a"), grade("b"), grade("c"))

        val found = GradeAlertDiff.findNewlyPublishedGrades(
            latestGrades = latest,
            existingKeys = setOf("a"),
            alreadyNotifiedKeys = setOf("b")
        )

        assertEquals(listOf("c"), found.map { it.key })
    }

    @Test
    fun `findNewlyPublishedGrades handles empty inputs`() {
        assertTrue(GradeAlertDiff.findNewlyPublishedGrades(emptyList(), emptySet()).isEmpty())
        assertTrue(
            GradeAlertDiff.findNewlyPublishedGrades(
                latestGrades = listOf(grade("a")),
                existingKeys = setOf("a")
            ).isEmpty()
        )
    }

    // =========================================================================================
    // helpers
    // =========================================================================================

    private fun grade(key: String, name: String = "课程-$key") = GradeEntity(
        key = key,
        courseName = name,
        score = "88",
        credit = 2.0,
        gpa = 3.8,
        term = "2025-2026 · 第1学期",
        courseCode = "C-$key",
        nature = "必修",
        examType = "考试",
        passed = true,
        updatedAt = 0L
    )
}
