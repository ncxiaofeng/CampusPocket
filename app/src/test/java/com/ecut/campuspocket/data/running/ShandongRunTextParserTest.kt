package com.ecut.campuspocket.data.running

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class ShandongRunTextParserTest {

    private val today = LocalDate.of(2026, 12, 8)

    @Test
    fun parsesInlineSummaryDistanceAndCount() {
        val nodes = listOf(
            "阳光跑",
            "累计里程 12.5 km",
            "跑步次数 8 次"
        )
        val result = ShandongRunTextParser.parse(nodes, today)
        val summary = requireNotNull(result.summary)
        assertEquals(8, summary.completedCount)
        assertEquals(12.5, requireNotNull(summary.completedDistanceKm), 1e-6)
        assertNull(summary.targetCount)
        assertNull(summary.targetDistanceKm)
        assertTrue(result.items.isEmpty())
    }

    @Test
    fun parsesFlutterMultiLineContentDescriptionWithTargets() {
        val nodes = listOf(
            "2026-2027学年第一学期\n有效里程\n16.45/60km\n有效次数\n8/30次\n单次最低 2.0km"
        )
        val result = ShandongRunTextParser.parse(nodes, today)
        val summary = requireNotNull(result.summary)
        assertEquals(8, summary.completedCount)
        assertEquals(30, summary.targetCount)
        assertEquals(16.45, requireNotNull(summary.completedDistanceKm), 1e-6)
        assertEquals(60.0, requireNotNull(summary.targetDistanceKm), 1e-6)
    }

    @Test
    fun parsesSplitLabelAndValueAcrossAdjacentLines() {
        val nodes = listOf(
            "已完成里程",
            "24.80 公里",
            "目标里程",
            "60",
            "已完成次数",
            "11",
            "目标次数",
            "30"
        )
        val result = ShandongRunTextParser.parse(nodes, today)
        val summary = requireNotNull(result.summary)
        assertEquals(11, summary.completedCount)
        assertEquals(30, summary.targetCount)
        assertEquals(24.80, requireNotNull(summary.completedDistanceKm), 1e-6)
        assertEquals(60.0, requireNotNull(summary.targetDistanceKm), 1e-6)
    }

    @Test
    fun parsesRunHistoryItemsAndSkipsInvalidEntries() {
        val nodes = listOf(
            "跑步记录",
            "2026-12-08 07:32\n阳光跑\n2.15 km\n00:13:20\n配速 6'12\"/km\n有效",
            "2026-12-08 18:10\n阳光跑\n2.50 km\n15分钟\n有效",
            "2026-12-06 19:00\n阳光跑\n1.20 km\n未达标\n无效"
        )
        val result = ShandongRunTextParser.parse(nodes, today)
        assertEquals(2, result.items.size)

        val first = result.items[0]
        assertEquals("2026-12-08", first.date)
        assertEquals(2.15, first.distanceKm, 1e-6)
        assertEquals(13, first.durationMinutes)
        assertTrue(first.stableId.startsWith("shandong-2026-12-08-0732-"))

        val second = result.items[1]
        assertEquals("2026-12-08", second.date)
        assertEquals(2.50, second.distanceKm, 1e-6)
        assertEquals(15, second.durationMinutes)
        assertTrue(first.stableId != second.stableId)
    }

    @Test
    fun parsesShortDateAndDeduplicatesIdenticalRepeatedFrames() {
        val nodes = listOf(
            "12月05日 08:15",
            "2.08 公里",
            "12月05日 08:15",
            "2.08 公里"
        )
        val result = ShandongRunTextParser.parse(nodes, today)
        assertEquals(1, result.items.size)
        assertEquals("2026-12-05", result.items[0].date)
        assertEquals(2.08, result.items[0].distanceKm, 1e-6)
    }

    @Test
    fun ignoresNoisePaceAndDeadlineDates() {
        val nodes = listOf(
            "学期截止日期 2027-01-31",
            "单次最低里程 2.0 km",
            "平均配速 5:45/km",
            "今日步数 6543 步"
        )
        val result = ShandongRunTextParser.parse(nodes, today)
        assertFalse(result.hasUsefulData)
        assertNull(result.summary)
        assertTrue(result.items.isEmpty())
    }

    @Test
    fun calculatorUsesSyncedSummaryOnlyForMatchingSemester() {
        val goal = CampusRunGoal(
            semesterKey = "2026-2027-1",
            targetCount = 30,
            targetDistanceKm = 60.0,
            deadlineDate = "2027-01-31"
        )
        val oneRecord = listOf(
            CampusRunRecord(
                id = "manual-1",
                date = "2026-12-01",
                distanceKm = 2.0,
                semesterKey = "2026-2027-1"
            )
        )
        val matchingSummary = CampusRunSyncedSummary(
            semesterKey = "2026-2027-1",
            completedCount = 8,
            completedDistanceKm = 16.5,
            syncedAt = 1_700_000_000_000L
        )
        val statsMatched = CampusRunCalculator.calculate(goal, oneRecord, today, matchingSummary)
        assertEquals(8, statsMatched.completedCount)
        assertEquals(22, statsMatched.remainingCount)
        assertEquals(16.5, statsMatched.completedDistanceKm, 1e-6)

        val oldSemesterSummary = matchingSummary.copy(semesterKey = "2025-2026-2")
        val statsIsolated = CampusRunCalculator.calculate(goal, oneRecord, today, oldSemesterSummary)
        assertEquals(1, statsIsolated.completedCount)
        assertEquals(2.0, statsIsolated.completedDistanceKm, 1e-6)
    }

    @Test
    fun parsesRealEcutRunIndexActivityNodesWithZeroProgress() {
        // 真实 Redmi K40 闪动校园 RunIndexActivity 节点结构（脱敏样本）
        val realNodes = listOf(
            "2026-2027第一学期",
            "东华理工大学阳光跑",
            "目标",
            "150",
            "次",
            "当前目标进度：",
            "0.00%",
            "0次",
            "/",
            "150次",
            "闪金币",
            "(720)",
            "免打卡",
            "(0)",
            "0.0",
            "有效里程 (km)",
            "0.0km / 0次",
            "跑步奖励",
            "2026-2027 -1阳光健身跑",
            "空空如也..."
        )
        val result = ShandongRunTextParser.parse(realNodes, today)
        val summary = requireNotNull(result.summary)
        assertEquals("2026-2027-1", summary.semesterKey)
        assertEquals(0, summary.completedCount)
        assertEquals(150, summary.targetCount)
        assertEquals(0.0, requireNotNull(summary.completedDistanceKm), 1e-6)
        assertTrue(result.items.isEmpty())
    }

    @Test
    fun parsesRealRunIndexActivityNodesWithNonZeroProgressAndHistoricalSemester() {
        val nodes = listOf(
            "2025-2026第二学期",
            "东华理工大学阳光跑",
            "目标",
            "150",
            "次",
            "当前目标进度：",
            "8.00%",
            "12次",
            "/",
            "150次",
            "25.4",
            "有效里程 (km)",
            "25.4km / 12次"
        )
        val result = ShandongRunTextParser.parse(nodes, today)
        val summary = requireNotNull(result.summary)
        assertEquals("2025-2026-2", summary.semesterKey)
        assertEquals(12, summary.completedCount)
        assertEquals(150, summary.targetCount)
        assertEquals(25.4, requireNotNull(summary.completedDistanceKm), 1e-6)
    }

    @Test
    fun parsesRealRuleV3ActivityWithoutPollutingCompletedCount() {
        // 真实 Redmi K40 闪动校园 RuleV3Activity 节点结构
        val ruleNodes = listOf(
            "学校规则",
            "本页面所列规则均为校方规定",
            "跑步设置",
            "重要",
            "目标总次数",
            "150 次",
            "本学期跑步日期",
            "2026/09/07-2027/01/10",
            "配速要求",
            "03'00\"-10'00\"",
            "(每秒配速 2m~6m)",
            "1",
            "跑步时段",
            "周一至周日",
            "06:00-22:00",
            "2",
            "跑步基础规则",
            "单次达标公里数",
            "最低1.5km -- 最高10km",
            "每天跑步次数上限",
            "3次",
            "每周跑步次数上限",
            "20次"
        )
        val result = ShandongRunTextParser.parse(ruleNodes, today)

        // 绝不能把「每天跑步次数上限 3次」误判为已完成次数或跑步记录
        assertNull(result.summary)
        assertTrue(result.items.isEmpty())

        val rule = requireNotNull(result.rule)
        assertEquals("2026-2027-1", rule.semesterKey)
        assertEquals("2026-09-07", rule.startDate)
        assertEquals("2027-01-10", rule.deadlineDate)
        assertEquals(150, rule.targetCount)
        assertNull(rule.targetDistanceKm)
        assertEquals(1.5, requireNotNull(rule.minSingleDistanceKm), 1e-6)
        assertEquals(10.0, requireNotNull(rule.maxSingleDistanceKm), 1e-6)
        assertEquals("03'00\"-10'00\"", rule.paceRequirement)
        assertEquals("周一至周日 06:00-22:00", rule.runTimeWindow)
        assertEquals(3, rule.dailyLimit)
        assertEquals(20, rule.weeklyLimit)
    }
}
