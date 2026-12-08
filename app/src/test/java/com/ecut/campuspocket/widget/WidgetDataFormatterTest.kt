package com.ecut.campuspocket.widget

import com.ecut.campuspocket.data.LaundryCacheSnapshot
import com.ecut.campuspocket.data.SemesterConfig
import com.ecut.campuspocket.data.local.CourseEntity
import com.ecut.campuspocket.data.local.ExamEntity
import com.ecut.campuspocket.data.repository.ElectricityDay
import com.ecut.campuspocket.data.schedule.ScheduleAdjustmentType
import com.ecut.campuspocket.data.schedule.ScheduleDayAdjustment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * 桌面小组件快照纯函数单测。
 *
 * 分两块：
 * - **4×2 今日课表**：上课中 / 下节课 / 考试角标优先 / 今日无课 / 已结束 / 剩余节数；
 * - **4×1 宿舍看板**：余额 + 可用天数 / 余额为 0 / 样本不足隐藏天数 /
 *   洗衣房空闲、满载、未同步。
 *
 * 全部纯 JVM：不碰 `Context` / `RemoteViews` / `AppWidgetManager`。
 */
class WidgetDataFormatterTest {

    // -----------------------------------------------------------------------------------------
    // 测试数据
    // -----------------------------------------------------------------------------------------

    /**
     * 取一个「第 1 周周一」作为测试基准日。
     *
     * 直接用 [SemesterConfig.weekStart] 而不是写死日期：学期起点一旦调整，
     * 这些用例仍然指向第 1 周，不会静默退化成「查询区间外的一周，所有课程都被周次过滤掉」。
     */
    private val monday: LocalDate get() = SemesterConfig.weekStart(1)

    private fun course(
        id: Long,
        title: String,
        dayOfWeek: Int,
        startPeriod: Int,
        endPeriod: Int,
        weeksCsv: String = "1",
        room: String = "3-201",
        campus: String = "广兰校园"
    ) = CourseEntity(
        id = id,
        dayOfWeek = dayOfWeek,
        startSlot = ((startPeriod - 1) / 2) + 1,
        slotSpan = ((endPeriod - startPeriod) / 2) + 1,
        title = title,
        room = room,
        teacher = "张老师",
        startPeriod = startPeriod,
        endPeriod = endPeriod,
        campus = campus,
        startWeek = 1,
        endWeek = 1,
        colorSeed = 0,
        weeksSpec = "1周",
        weeksCsv = weeksCsv
    )

    private fun exam(
        key: String,
        courseName: String,
        examDate: LocalDate,
        startClock: String,
        endClock: String,
        location: String = "3-305",
        seatNo: String = ""
    ) = ExamEntity(
        key = key,
        courseName = courseName,
        courseCode = "",
        examTime = "${examDate}($startClock-$endClock)",
        examDate = examDate.toString(),
        startClock = startClock,
        endClock = endClock,
        examName = "期末考试",
        examType = "期末考试",
        location = location,
        campus = "广兰校园",
        seatNo = seatNo,
        ticketNo = "",
        note = "",
        term = "2026-2027-1",
        updatedAt = 0L
    )

    // =========================================================================================
    // 4×2 今日课表
    // =========================================================================================

    @Test
    fun `shows in-progress course with next course hint`() {
        val courses = listOf(
            course(1L, "GNSS原理", 0, 1, 2),
            course(2L, "数字图像处理", 0, 3, 4)
        )
        // 08:10：第 1-2 节（08:00-09:40）正在上
        val snapshot = WidgetDataFormatter.buildTodaySchedule(
            courses = courses,
            exams = emptyList(),
            now = monday.atTime(8, 10)
        )

        assertEquals("上课中", snapshot.headline)
        assertEquals("GNSS原理", snapshot.title)
        assertEquals("08:00-09:40", snapshot.timeRange)
        // 副标题带上教室与下一节的时间/课名
        assertTrue("应包含教室", snapshot.location.contains("3-201"))
        assertTrue("应提示下节课", snapshot.location.contains("下节 10:00"))
        assertTrue("应提示下节课名", snapshot.location.contains("数字图像处理"))
        assertNull("无考试时不应有角标", snapshot.examBadge)
        assertEquals("剩余 2 节", snapshot.remainingText)
        assertFalse(snapshot.isEmpty)
    }

    @Test
    fun `shows upcoming course before first class`() {
        val courses = listOf(course(1L, "GNSS原理", 0, 1, 2))
        val snapshot = WidgetDataFormatter.buildTodaySchedule(
            courses = courses,
            exams = emptyList(),
            // 07:30，还没开课
            now = monday.atTime(7, 30)
        )
        assertEquals("即将上课", snapshot.headline)
        assertEquals("GNSS原理", snapshot.title)
        assertEquals("08:00-09:40", snapshot.timeRange)
        assertEquals("剩余 1 节", snapshot.remainingText)
    }

    @Test
    fun `exam badge takes priority over ordinary course`() {
        val courses = listOf(course(1L, "GNSS原理", 0, 1, 2))
        val exams = listOf(
            exam("e1", "高等数学", monday, "14:00", "16:00", seatNo = "12")
        )
        // 08:10：课程正在上，但当天下午有考试 → 角标必须出现
        val snapshot = WidgetDataFormatter.buildTodaySchedule(
            courses = courses,
            exams = exams,
            now = monday.atTime(8, 10)
        )

        assertNotNull("当天有考试时必须显示角标", snapshot.examBadge)
        val badge = snapshot.examBadge.orEmpty()
        assertTrue("角标应带考试标识", badge.contains("考试"))
        assertTrue("角标应带开考时刻", badge.contains("14:00"))
        assertTrue("角标应带考场", badge.contains("3-305"))
        assertTrue("角标应带座位号", badge.contains("12号座"))
        // 考试尚未开始、也不在开前 60 分钟内 → 主标题仍是正在上的课程
        assertEquals("上课中", snapshot.headline)
        assertEquals("GNSS原理", snapshot.title)
    }

    @Test
    fun `imminent exam takes over the main slot entirely`() {
        val courses = listOf(course(1L, "GNSS原理", 0, 1, 2))
        val exams = listOf(
            exam("e1", "高等数学", monday, "14:00", "16:00", seatNo = "12")
        )
        // 13:15：距 14:00 开考 45 分钟，进入开前 60 分钟窗口 → 考试抢占主位
        val snapshot = WidgetDataFormatter.buildTodaySchedule(
            courses = courses,
            exams = exams,
            now = monday.atTime(13, 15)
        )

        assertEquals("即将考试", snapshot.headline)
        assertEquals("高等数学", snapshot.title)
        assertEquals("14:00-16:00", snapshot.timeRange)
        assertTrue("应展示考场与座位", snapshot.location.contains("3-305"))
        assertNotNull(snapshot.examBadge)
    }

    @Test
    fun `in-progress exam is labelled as such`() {
        val exams = listOf(exam("e1", "高等数学", monday, "14:00", "16:00"))
        val snapshot = WidgetDataFormatter.buildTodaySchedule(
            courses = emptyList(),
            exams = exams,
            now = monday.atTime(14, 30)
        )
        assertEquals("考试中", snapshot.headline)
        assertEquals("高等数学", snapshot.title)
        assertNotNull(snapshot.examBadge)
        assertTrue("角标应为考试中", snapshot.examBadge.orEmpty().contains("考试中"))
    }

    @Test
    fun `finished exam no longer occupies the badge`() {
        val exams = listOf(exam("e1", "高等数学", monday, "14:00", "16:00"))
        // 16:30：交卷时刻已过
        val snapshot = WidgetDataFormatter.buildTodaySchedule(
            courses = emptyList(),
            exams = exams,
            now = monday.atTime(16, 30)
        )
        assertNull("考试结束后角标应消失", snapshot.examBadge)
        assertEquals("今日无课", snapshot.headline)
    }

    @Test
    fun `exam day without any course shows the exam instead of an empty state`() {
        // 考试日往往本来就没课：如果此时仍显示「今日无课」，就把当天唯一有用的信息盖掉了
        val exams = listOf(exam("e1", "高等数学", monday, "14:00", "16:00", seatNo = "12"))
        val snapshot = WidgetDataFormatter.buildTodaySchedule(
            courses = emptyList(),
            exams = exams,
            // 早上 08:00：既没开考，也远在开前 60 分钟之外
            now = monday.atTime(8, 0)
        )
        assertEquals("即将考试", snapshot.headline)
        assertEquals("高等数学", snapshot.title)
        assertEquals("14:00-16:00", snapshot.timeRange)
        assertFalse("有考试就不该是空态", snapshot.isEmpty)
        assertNotNull(snapshot.examBadge)
    }

    @Test
    fun `no courses today yields explicit empty state`() {
        val snapshot = WidgetDataFormatter.buildTodaySchedule(
            courses = listOf(course(1L, "GNSS原理", 0, 1, 2)),
            exams = emptyList(),
            // 周二没有任何课
            now = monday.plusDays(1).atTime(9, 0)
        )
        assertEquals("今日无课", snapshot.headline)
        assertEquals("今日暂无课程安排", snapshot.title)
        assertEquals("", snapshot.timeRange)
        assertEquals("今日无课", snapshot.remainingText)
        assertEquals(0, snapshot.totalCourseCount)
        assertTrue(snapshot.isEmpty)
    }

    @Test
    fun `all courses finished yields finished state with zero remaining`() {
        val courses = listOf(course(1L, "GNSS原理", 0, 1, 2))
        // 20:00：当天所有课都上完了
        val snapshot = WidgetDataFormatter.buildTodaySchedule(
            courses = courses,
            exams = emptyList(),
            now = monday.atTime(20, 0)
        )
        assertEquals("已结束", snapshot.headline)
        // 仍展示最后那节课，便于用户确认「今天上过什么」
        assertEquals("GNSS原理", snapshot.title)
        assertEquals("今日课程已结束", snapshot.remainingText)
        assertFalse(snapshot.isEmpty)
    }

    @Test
    fun `remaining count decreases as classes finish`() {
        val courses = listOf(
            course(1L, "GNSS原理", 0, 1, 2),
            course(2L, "数字图像处理", 0, 3, 4),
            course(3L, "晚课", 0, 9, 10)
        )
        // 「剩余」= 交卷/下课时刻还没到的节数（正在上的那节也算，因为它还没结束）
        assertEquals(
            "剩余 3 节",
            WidgetDataFormatter.buildTodaySchedule(courses, emptyList(), now = monday.atTime(7, 0))
                .remainingText
        )
        assertEquals(
            "剩余 3 节",
            WidgetDataFormatter.buildTodaySchedule(courses, emptyList(), now = monday.atTime(8, 10))
                .remainingText
        )
        // 11:45：第 1-2 节（09:40 结束）与第 3-4 节（11:40 结束）都已下课，只剩晚课
        assertEquals(
            "剩余 1 节",
            WidgetDataFormatter.buildTodaySchedule(courses, emptyList(), now = monday.atTime(11, 45))
                .remainingText
        )
        assertEquals(
            "今日课程已结束",
            WidgetDataFormatter.buildTodaySchedule(courses, emptyList(), now = monday.atTime(21, 0))
                .remainingText
        )
    }

    @Test
    fun `REST adjustment hides today's courses in the widget`() {
        val courses = listOf(course(1L, "GNSS原理", 0, 1, 2))
        val adjustments = listOf(
            ScheduleDayAdjustment(
                targetDate = monday.toString(),
                type = ScheduleAdjustmentType.REST,
                label = "国庆放假"
            )
        )
        val snapshot = WidgetDataFormatter.buildTodaySchedule(
            courses = courses,
            exams = emptyList(),
            adjustments = adjustments,
            now = monday.atTime(8, 10)
        )
        assertEquals("放假日应显示无课", "今日无课", snapshot.headline)
        assertTrue(snapshot.isEmpty)
    }

    @Test
    fun `SWAP adjustment shows the source day timetable in the widget`() {
        // 第 1 周周六本该没课；调休补上周一（dayOfWeek=0）的课
        val saturday = monday.plusDays(5)
        val courses = listOf(course(1L, "GNSS原理", 0, 1, 2))
        val adjustments = listOf(
            ScheduleDayAdjustment(
                targetDate = saturday.toString(),
                type = ScheduleAdjustmentType.SWAP,
                sourceDate = monday.toString(),
                label = "国庆调休"
            )
        )
        val snapshot = WidgetDataFormatter.buildTodaySchedule(
            courses = courses,
            exams = emptyList(),
            adjustments = adjustments,
            now = saturday.atTime(8, 10)
        )
        assertEquals("上课中", snapshot.headline)
        assertEquals("GNSS原理", snapshot.title)
    }

    @Test
    fun `empty course title falls back to a readable placeholder`() {
        val snapshot = WidgetDataFormatter.buildTodaySchedule(
            courses = listOf(course(1L, "  ", 0, 1, 2)),
            exams = emptyList(),
            now = monday.atTime(8, 10)
        )
        assertEquals("未命名课程", snapshot.title)
    }

    // =========================================================================================
    // 4×1 宿舍看板
    // =========================================================================================

    private fun day(epochDay: Long, kwh: Double, balance: Double?) = ElectricityDay(
        epochDay = epochDay,
        lightingKwh = kwh,
        acKwh = 0.0,
        balance = balance,
        updatedAt = 0L
    )

    /** 构造一组「样本充足」的电费日：近 7 天 3 天各 2 度，余额 30 元。 */
    private fun healthyDays(today: LocalDate): List<ElectricityDay> {
        val base = today.toEpochDay()
        return listOf(
            day(base - 2, 2.0, 30.0),
            day(base - 1, 2.0, 30.0),
            day(base, 2.0, 30.0)
        )
    }

    @Test
    fun `dorm widget shows balance and estimated days when samples suffice`() {
        val today = LocalDate.of(2026, 12, 8)
        val snapshot = WidgetDataFormatter.buildDormStatus(
            days = healthyDays(today),
            laundry = LaundryCacheSnapshot(
                storeName = "16栋-1",
                idleCount = 3,
                totalCount = 8,
                updatedAt = 1L
            ),
            today = today
        )

        assertEquals("¥30.00", snapshot.balanceText)
        assertEquals(30.0, snapshot.balanceValue!!, 0.001)
        assertNotNull("样本充足时必须给出可用天数", snapshot.daysLeftText)
        assertTrue("文案应含可用天数", snapshot.daysLeftText.orEmpty().contains("可用"))
        // 日均 2 度 × 0.6 元 = 1.2 元/天 → 30 / 1.2 = 25 天
        assertTrue(
            "可用天数应约 25 天，实际 ${snapshot.daysLeftText}",
            snapshot.daysLeftText.orEmpty().contains("25")
        )
        assertEquals("空闲 3/8 台", snapshot.laundryText)
        assertEquals(3, snapshot.laundryIdleCount)
        assertEquals(8, snapshot.laundryTotalCount)
        assertEquals("16栋-1", snapshot.laundryStoreName)
        assertFalse(snapshot.isBalanceDepleted)
    }

    @Test
    fun `zero balance is reported as depleted`() {
        val today = LocalDate.of(2026, 12, 8)
        val snapshot = WidgetDataFormatter.buildDormStatus(
            days = listOf(day(today.toEpochDay(), 2.0, 0.0)),
            laundry = null,
            today = today
        )
        assertEquals("¥0.00", snapshot.balanceText)
        assertTrue("余额为 0 应标记为耗尽", snapshot.isBalanceDepleted)
        // 余额耗尽时 ElectrictyForecast 给出确定性结论，文案必须明确提示购电
        assertEquals("余额已用尽 · 请及时购电", snapshot.daysLeftText)
    }

    @Test
    fun `insufficient samples hide estimated days instead of showing misleading number`() {
        val today = LocalDate.of(2026, 12, 8)
        // 只有 1 天用电样本：低于 ElectricityForecast 的 2 天门槛
        val snapshot = WidgetDataFormatter.buildDormStatus(
            days = listOf(day(today.toEpochDay(), 2.0, 30.0)),
            laundry = null,
            today = today
        )
        assertEquals("¥30.00", snapshot.balanceText)
        assertNull("样本不足时必须隐藏天数（而非显示 0）", snapshot.daysLeftText)
    }

    @Test
    fun `no electricity samples at all shows unknown balance not zero`() {
        val snapshot = WidgetDataFormatter.buildDormStatus(
            days = emptyList(),
            laundry = null,
            today = LocalDate.of(2026, 12, 8)
        )
        assertEquals("--", snapshot.balanceText)
        assertNull(snapshot.balanceValue)
        assertNull(snapshot.daysLeftText)
        assertFalse("未知余额不能当成欠费", snapshot.isBalanceDepleted)
        assertEquals("洗衣房未同步", snapshot.laundryText)
    }

    @Test
    fun `laundry full state is distinct from not synced`() {
        val today = LocalDate.of(2026, 12, 8)
        val snapshot = WidgetDataFormatter.buildDormStatus(
            days = healthyDays(today),
            laundry = LaundryCacheSnapshot(
                storeName = "16栋-1",
                idleCount = 0,
                totalCount = 8,
                updatedAt = 1L
            ),
            today = today
        )
        assertEquals("满载", snapshot.laundryText)
        assertEquals(0, snapshot.laundryIdleCount)
        assertEquals(8, snapshot.laundryTotalCount)
        // 满载与「未同步」必须是两种不同文案：一个是明确结论，一个是缺数据
        assertFalse(snapshot.laundryText == WidgetDataFormatter.LAUNDRY_NOT_SYNCED)
    }

    @Test
    fun `laundry snapshot with zero updatedAt counts as not synced`() {
        val today = LocalDate.of(2026, 12, 8)
        val snapshot = WidgetDataFormatter.buildDormStatus(
            days = healthyDays(today),
            // updatedAt = 0 表示从未成功同步过，即使台数字段有值也不能采信
            laundry = LaundryCacheSnapshot(
                storeName = "16栋-1",
                idleCount = 5,
                totalCount = 8,
                updatedAt = 0L
            ),
            today = today
        )
        assertEquals("洗衣房未同步", snapshot.laundryText)
        assertNull("未同步时不应暴露台数", snapshot.laundryIdleCount)
        assertEquals("", snapshot.laundryStoreName)
    }

    @Test
    fun `laundry snapshot with zero total devices is treated as not synced`() {
        assertEquals(
            WidgetDataFormatter.LAUNDRY_NOT_SYNCED,
            WidgetDataFormatter.formatLaundry(
                LaundryCacheSnapshot("16栋-1", idleCount = 0, totalCount = 0, updatedAt = 1L)
            )
        )
    }

    @Test
    fun `latestBalance picks the newest day that actually carries a balance`() {
        val days = listOf(
            day(100L, 2.0, 50.0),
            // 最新一天只有用电量、没有余额（历史同步的常见形态）
            day(101L, 2.0, null),
            day(99L, 2.0, 60.0)
        )
        assertEquals("应取 epochDay 最大的带余额样本", 50.0, WidgetDataFormatter.latestBalance(days)!!, 0.001)
        assertNull("全为空余额时应返回 null", WidgetDataFormatter.latestBalance(listOf(day(1L, 1.0, null))))
    }

    // =========================================================================================
    // 点击路由 requestCode 唯一性（防「点了洗衣房却跳电费页」）
    // =========================================================================================

    @Test
    fun `all widget click request codes are distinct`() {
        val codes = WidgetClickRouter.ALL_REQUEST_CODES
        assertEquals(6, codes.size)
        // 集合本身就去重，这里再显式断言一次总数，防止有人新增常量却忘了加进 ALL_REQUEST_CODES
        val declared = listOf(
            WidgetClickRouter.RC_TODAY_COURSE,
            WidgetClickRouter.RC_TODAY_ROOT,
            WidgetClickRouter.RC_TODAY_EXAM,
            WidgetClickRouter.RC_DORM_ROOT,
            WidgetClickRouter.RC_DORM_ELECTRICITY,
            WidgetClickRouter.RC_DORM_LAUNDRY
        )
        assertEquals("每个常量都必须登记进 ALL_REQUEST_CODES", declared.size, codes.size)
        assertEquals("落点 requestCode 必须两两不同", declared.size, declared.toSet().size)
    }
}
