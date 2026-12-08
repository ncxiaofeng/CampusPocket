package com.ecut.campuspocket.data.notifications

import com.ecut.campuspocket.data.local.ExamEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * Phase 1 实况胶囊扩展单测：
 * 1. U净洗衣全程实况胶囊（独立分组 / 请求码 / 通知 ID、到点决策、边界触发、进度单调递增）；
 * 2. 考试当天绯红实况胶囊（开考前 / 考试中 spec、绯红色、文案、路由、临场短态）；
 * 3. 考试优先级高于普通课程的选择纯函数。
 *
 * 全部为纯 JVM 测试：不碰 `Context` / `AlarmManager` / `NotificationManager`，
 * 只验证 `internal` 纯函数与数据类，避免引入 Robolectric 等新依赖。
 */
class LiveCapsulePhaseOneTest {

    @Before
    fun setUp() {
        LiveUpdateManager.resetThrottleForTest()
    }

    // =========================================================================================
    // 1.1 U净洗衣全程实况胶囊
    // =========================================================================================

    @Test
    fun exposesLaundryGroupDistinctFromCourseGroup() {
        // 洗衣与学业实况必须分组隔离，否则进程重启后按分组兜底清理会互相误删
        assertEquals("campus_laundry", LiveUpdateManager.GROUP_LAUNDRY_LIVE)
        assertNotEquals(LiveUpdateManager.GROUP_COURSE_LIVE, LiveUpdateManager.GROUP_LAUNDRY_LIVE)
    }

    @Test
    fun laundryRequestCodesAreDistinctFromCourseRequestCodes() {
        // 四个 requestCode 必须两两不同：取消逻辑按 requestCode 逐个执行，
        // 复用会让「撤洗衣闹钟」把课程闹钟一起 cancel 掉
        assertEquals(20260708, LiveUpdateManager.LAUNDRY_TICK_REQUEST_CODE)
        assertEquals(20260709, LiveUpdateManager.LAUNDRY_BOUNDARY_REQUEST_CODE)

        val all = setOf(
            LiveUpdateManager.TICK_REQUEST_CODE,
            LiveUpdateManager.BOUNDARY_REQUEST_CODE,
            LiveUpdateManager.LAUNDRY_TICK_REQUEST_CODE,
            LiveUpdateManager.LAUNDRY_BOUNDARY_REQUEST_CODE
        )
        assertEquals(4, all.size)
    }

    @Test
    fun laundryNotificationIdsNeverCollideWithCourseIds() {
        val orderIds = listOf(1L, 42L, 9001L, Long.MAX_VALUE)
        val courseKeys = listOf("2026-12-03|GNSS|3", "exam|abc|1700000000000", "1", "42")

        val laundryOngoing = orderIds.map { LiveUpdateManager.laundryNotificationId(it) }
        val laundryDone = orderIds.map { LiveUpdateManager.laundryFinishedNotificationId(it) }
        val courseIds = courseKeys.map { LiveUpdateManager.stableNotificationId(it) }

        // 洗衣进行中 / 完成态 / 课程三者互不相交
        assertTrue(laundryOngoing.intersect(laundryDone.toSet()).isEmpty())
        assertTrue(laundryOngoing.intersect(courseIds.toSet()).isEmpty())
        assertTrue(laundryDone.intersect(courseIds.toSet()).isEmpty())
        // 同一 orderId 的进行中与完成态必须是不同的 ID，否则完成提醒会被胶囊的
        // setOnlyAlertOnce(true) 静音语义吞掉，表现为「到点了但一声不响」
        orderIds.forEach {
            assertNotEquals(
                LiveUpdateManager.laundryNotificationId(it),
                LiveUpdateManager.laundryFinishedNotificationId(it)
            )
        }
        // 同一个 orderId 反复计算必须得到稳定 ID（否则每分钟会新建一条胶囊）
        assertEquals(laundryOngoing[2], LiveUpdateManager.laundryNotificationId(9001L))
    }

    @Test
    fun laundryNotificationIdsAreNonNegative() {
        // 负 ID 在部分 ROM 上会被当作非法通知 ID 丢弃
        listOf(0L, 1L, 7L, 123456789L).forEach { id ->
            assertTrue(LiveUpdateManager.laundryNotificationId(id) >= 0)
            assertTrue(LiveUpdateManager.laundryFinishedNotificationId(id) >= 0)
        }
    }

    @Test
    fun buildsLaundrySpecWithTitleAndSubText() {
        val now = 1_700_000_000_000L
        val finish = now + 20 * 60_000L
        val spec = LiveUpdateManager.buildLaundrySpec(
            request = LiveUpdateManager.LaundryLiveUpdateRequest(
                orderId = 777L,
                deviceTypeName = "滚筒洗衣机",
                deviceNo = "12",
                storeName = "16栋-1",
                finishMillis = finish,
                totalDurationMs = 40 * 60_000L
            ),
            nowMillis = now
        )

        assertEquals("洗衣中 · 滚筒洗衣机 12", spec.contentTitle)
        assertTrue(spec.contentText.startsWith("预计 "))
        assertTrue(spec.contentText.endsWith("洗完 · 16栋-1"))
        // 倒计时终点必须是预计完成时刻
        assertEquals(finish, spec.countdownTargetMillis)
        // 洗衣胶囊点击落点是洗衣页
        assertEquals(com.ecut.campuspocket.navigation.Routes.LAUNDRY, spec.route)
        assertTrue(spec.progressPercent in 1..LiveUpdateManager.PROGRESS_SEGMENT_MAX)
    }

    @Test
    fun laundryTitleFallsBackWhenDeviceNameMissing() {
        assertEquals(
            "洗衣中 · U净洗衣机",
            LiveUpdateManager.composeLaundryTitle("", "")
        )
        // 只有编号时也要有内容，不能出现「洗衣中 · 」后跟空串
        assertEquals(
            "洗衣中 · 12",
            LiveUpdateManager.composeLaundryTitle("", "12")
        )
        assertEquals(
            "洗衣中 · 洗衣机",
            LiveUpdateManager.composeLaundryTitle(" 洗衣机 ", "   ")
        )
    }

    @Test
    fun laundrySubTextOmitsStoreWhenBlank() {
        val finish = 1_700_000_000_000L
        val withStore = LiveUpdateManager.composeLaundrySubText(finish, "16栋-1")
        val withoutStore = LiveUpdateManager.composeLaundrySubText(finish, "")

        assertTrue(withStore.endsWith("· 16栋-1"))
        assertFalse(withoutStore.contains("·"))
        assertTrue(withoutStore.startsWith("预计 "))
        assertTrue(withoutStore.endsWith("洗完"))
    }

    @Test
    fun laundryShortCriticalTextOnlyInLastMinute() {
        val now = 1_700_000_000_000L

        val far = LiveUpdateManager.buildLaundrySpec(
            request = LiveUpdateManager.LaundryLiveUpdateRequest(
                orderId = 1L,
                deviceTypeName = "洗衣机",
                deviceNo = "1",
                storeName = "",
                finishMillis = now + 10 * 60_000L,
                totalDurationMs = 30 * 60_000L
            ),
            nowMillis = now
        )
        // 常规倒计时期间不写死短态，交给系统 Chronometer 自动跳秒
        assertNull(far.shortCriticalText)

        val near = LiveUpdateManager.buildLaundrySpec(
            request = LiveUpdateManager.LaundryLiveUpdateRequest(
                orderId = 1L,
                deviceTypeName = "洗衣机",
                deviceNo = "1",
                storeName = "",
                finishMillis = now + 30_000L,
                totalDurationMs = 30 * 60_000L
            ),
            nowMillis = now
        )
        assertEquals("即将洗完", near.shortCriticalText)
    }

    @Test
    fun laundryDecisionCoversWholeLifecycle() {
        val finish = 1_700_000_000_000L

        assertEquals(
            LiveUpdateManager.LaundryDecision.WASHING,
            LiveUpdateManager.resolveLaundryDecision(finish - 60_000L, finish, true, true)
        )
        // 恰好到点即视为洗完（不是「大于」），保证边界闹钟准点切态
        assertEquals(
            LiveUpdateManager.LaundryDecision.FINISHED,
            LiveUpdateManager.resolveLaundryDecision(finish, finish, true, true)
        )
        assertEquals(
            LiveUpdateManager.LaundryDecision.FINISHED,
            LiveUpdateManager.resolveLaundryDecision(finish + 60_000L, finish, true, true)
        )
    }

    @Test
    fun laundryDecisionStopsWhenSwitchesAreOff() {
        val finish = 1_700_000_000_000L

        assertEquals(
            LiveUpdateManager.LaundryDecision.DISABLED,
            LiveUpdateManager.resolveLaundryDecision(finish + 60_000L, finish, false, true)
        )
        assertEquals(
            LiveUpdateManager.LaundryDecision.DISABLED,
            LiveUpdateManager.resolveLaundryDecision(finish + 60_000L, finish, true, false)
        )
    }

    @Test
    fun laundryDecisionRejectsMissingFinishTime() {
        // finishMillis <= 0（U净 未能估算出结束时间）：不得推算进度，直接收尾
        assertEquals(
            LiveUpdateManager.LaundryDecision.INVALID,
            LiveUpdateManager.resolveLaundryDecision(1_700_000_000_000L, 0L, true, true)
        )
        assertEquals(
            LiveUpdateManager.LaundryDecision.INVALID,
            LiveUpdateManager.resolveLaundryDecision(1_700_000_000_000L, -1L, true, true)
        )
    }

    @Test
    fun laundryBoundaryTriggersOneSecondAfterFinish() {
        val now = 1_700_000_000_000L
        val finish = now + 25 * 60_000L

        // 洗衣只有「洗完」一个边界：钉在 finish + 1s，确保闹钟醒来时 now >= finish，
        // resolveLaundryDecision 才会给出 FINISHED 而不是又被判成 WASHING
        val boundaryAt = finish + 1_000L
        assertTrue(boundaryAt > finish)
        assertEquals(
            LiveUpdateManager.LaundryDecision.FINISHED,
            LiveUpdateManager.resolveLaundryDecision(boundaryAt, finish, true, true)
        )
        // 距洗完还有 25 分钟时，常规 60 秒刷新早于边界 → 两者并存
        assertTrue(now + LiveUpdateManager.PROGRESS_TICK_INTERVAL_MS < boundaryAt)
    }

    @Test
    fun finishedFallbackOnlyWhenTrackedOrderDisappearedFromRunning() {
        // 订单还在进行中：不该补推完成态
        assertFalse(
            LiveUpdateManager.shouldPostFinishedFallback(
                trackedOrderId = 42L,
                runningOrderIds = listOf(42L, 43L)
            )
        )
        // 订单已从进行中消失：应补推一次完成态（边界闹钟被拦的标准兜底）
        assertTrue(
            LiveUpdateManager.shouldPostFinishedFallback(
                trackedOrderId = 42L,
                runningOrderIds = listOf(43L)
            )
        )
        // 从来没有胶囊：无需补推
        assertFalse(LiveUpdateManager.shouldPostFinishedFallback(null, emptyList()))
        // 非法 orderId：不补推（无法去重，宁可静默）
        assertFalse(LiveUpdateManager.shouldPostFinishedFallback(0L, emptyList()))
        assertFalse(LiveUpdateManager.shouldPostFinishedFallback(-1L, emptyList()))
    }

    @Test
    fun laundryRegularTickIsSuppressedWhenFinishWithinOneStep() {
        val now = 1_700_000_000_000L
        val finish = now + 30_000L
        val boundaryAt = finish + 1_000L

        // 距洗完不足 60 秒：不再排常规 tick，避免它在边界之后才醒来把状态刷回去
        assertFalse(now + LiveUpdateManager.PROGRESS_TICK_INTERVAL_MS < boundaryAt)
    }

    @Test
    fun laundryProgressIsZeroWithoutTotalDuration() {
        val now = 1_700_000_000_000L
        val finish = now + 10 * 60_000L

        // 缺总时长信息时宁可进度条不动，也绝不制造一个会回退的假进度
        assertEquals(
            0,
            LiveUpdateManager.computeLaundryProgress(
                finishMillis = finish,
                totalDurationMs = 0L,
                nowMillis = now
            )
        )
    }

    @Test
    fun laundryProgressIsZeroForMissingFinishTime() {
        assertEquals(
            0,
            LiveUpdateManager.computeLaundryProgress(
                finishMillis = 0L,
                totalDurationMs = 30 * 60_000L,
                nowMillis = 1_700_000_000_000L
            )
        )
    }

    @Test
    fun laundryProgressIsMonotonicAcrossRepeatedPolls() {
        // 40 分钟总时长，洗到第 20 分钟
        val total = 40 * 60_000L
        val finish = 1_700_000_000_000L + 20 * 60_000L
        var previous = -1
        // 模拟 0..40 分钟每分钟一次 tick：进度必须单调递增（允许相等，绝不允许回退）
        for (minute in 0..40) {
            val now = finish - total + minute * 60_000L
            val progress = LiveUpdateManager.computeLaundryProgress(
                finishMillis = finish,
                totalDurationMs = total,
                nowMillis = now
            )
            assertTrue("minute=$minute progress=$progress 回退", progress >= previous)
            previous = progress
        }
        assertEquals(LiveUpdateManager.PROGRESS_SEGMENT_MAX, previous)
    }

    @Test
    fun laundryProgressClampsAtSegmentMaxAfterFinish() {
        val total = 40 * 60_000L
        val finish = 1_700_000_000_000L

        assertEquals(
            LiveUpdateManager.PROGRESS_SEGMENT_MAX,
            LiveUpdateManager.computeLaundryProgress(finish, total, finish)
        )
        // 洗完很久之后也不能溢出 Segment 总长
        assertEquals(
            LiveUpdateManager.PROGRESS_SEGMENT_MAX,
            LiveUpdateManager.computeLaundryProgress(finish, total, finish + 6 * 60 * 60_000L)
        )
    }

    @Test
    fun laundryProgressMatchesHalfwayAtHalfTotalDuration() {
        val total = 40 * 60_000L
        val finish = 1_700_000_000_000L
        val now = finish - total / 2

        // 正好洗到一半 → 50/100
        assertEquals(50, LiveUpdateManager.computeLaundryProgress(finish, total, now))
    }

    @Test
    fun laundryProgressNeverRegressesWhenTotalSecondsOnlyGrows() {
        // 模拟「首次观测 20 分钟、后来缓存里变成 25 分钟」的真实场景：
        // 总时长只增不减 → 起点只会往前移 → 同一 nowMillis 下进度不减少
        val finish = 1_700_000_000_000L
        val now = finish - 5 * 60_000L

        val withSmallerTotal = LiveUpdateManager.computeLaundryProgress(
            finishMillis = finish,
            totalDurationMs = 20 * 60_000L,
            nowMillis = now
        )
        val withLargerTotal = LiveUpdateManager.computeLaundryProgress(
            finishMillis = finish,
            totalDurationMs = 25 * 60_000L,
            nowMillis = now
        )

        // 总时长变大意味着起点更早 → 已走过的时间更多 → 进度更大或相等
        assertTrue(withLargerTotal >= withSmallerTotal)
    }

    @Test
    fun laundrySpecHonoursProgressFloorWhenFinishTimeMovesLater() {
        // 后端把预计完成时间整体往后推：总时长不变时 start 也随之后移，
        // 裸算出的进度会下降。进度地板必须拦住这种回退。
        val total = 40 * 60_000L
        val now = 1_700_000_000_000L

        val before = LiveUpdateManager.buildLaundrySpec(
            request = LiveUpdateManager.LaundryLiveUpdateRequest(
                orderId = 9L,
                deviceTypeName = "洗衣机",
                deviceNo = "9",
                storeName = "",
                finishMillis = now + 5 * 60_000L,
                totalDurationMs = total
            ),
            nowMillis = now
        )
        // 终点被推后 10 分钟，裸算进度会掉下来
        val rawAfterPush = LiveUpdateManager.buildLaundrySpec(
            request = LiveUpdateManager.LaundryLiveUpdateRequest(
                orderId = 9L,
                deviceTypeName = "洗衣机",
                deviceNo = "9",
                storeName = "",
                finishMillis = now + 15 * 60_000L,
                totalDurationMs = total
            ),
            nowMillis = now
        )
        assertTrue(rawAfterPush.progressPercent < before.progressPercent)

        // 带上进度地板后不再回退
        val floored = LiveUpdateManager.buildLaundrySpec(
            request = LiveUpdateManager.LaundryLiveUpdateRequest(
                orderId = 9L,
                deviceTypeName = "洗衣机",
                deviceNo = "9",
                storeName = "",
                finishMillis = now + 15 * 60_000L,
                totalDurationMs = total
            ),
            nowMillis = now,
            progressFloor = before.progressPercent
        )
        assertEquals(before.progressPercent, floored.progressPercent)
        assertTrue(floored.progressPercent <= LiveUpdateManager.PROGRESS_SEGMENT_MAX)
    }

    @Test
    fun laundryProgressFloorIsClampedToSegmentMax() {
        val now = 1_700_000_000_000L
        val spec = LiveUpdateManager.buildLaundrySpec(
            request = LiveUpdateManager.LaundryLiveUpdateRequest(
                orderId = 10L,
                deviceTypeName = "洗衣机",
                deviceNo = "10",
                storeName = "",
                finishMillis = now + 20 * 60_000L,
                totalDurationMs = 40 * 60_000L
            ),
            nowMillis = now,
            // 传入非法超大值也不得让进度超过 Segment 总长
            progressFloor = 9_999
        )
        assertEquals(LiveUpdateManager.PROGRESS_SEGMENT_MAX, spec.progressPercent)
    }

    // =========================================================================================
    // 1.2 考试当天绯红实况胶囊
    // =========================================================================================

    private val zone: ZoneId = ZoneId.systemDefault()
    private val examDate: LocalDate = LocalDate.of(2026, 1, 10)

    private fun examMillis(clock: String): Long =
        examDate.atTime(LocalTime.parse(clock)).atZone(zone).toInstant().toEpochMilli()

    private fun sampleExam(
        key: String = "exam-1",
        courseName: String = "GNSS原理与应用",
        startClock: String = "09:00",
        endClock: String = "11:00",
        location: String = "广兰校园 3-608",
        campus: String = "",
        seatNo: String = "23"
    ) = ExamEntity(
        key = key,
        courseName = courseName,
        courseCode = "GNSS101",
        examTime = "$examDate($startClock-$endClock)",
        examDate = examDate.toString(),
        startClock = startClock,
        endClock = endClock,
        examName = "期末考试",
        examType = "考试",
        location = location,
        campus = campus,
        seatNo = seatNo,
        ticketNo = "",
        note = "",
        term = "2025-2026-1",
        updatedAt = 0L,
        isCustom = false
    )

    @Test
    fun examSpecBeforeStartIsCrimsonUpcomingWithRoomSeat() {
        val now = examMillis("09:00") - 30 * 60_000L
        val spec = LiveUpdateManager.buildCourseSpec(
            request = LiveUpdateManager.CourseLiveUpdateRequest(
                uniqueKey = "exam|exam-1|${examMillis("09:00")}",
                courseName = "GNSS原理与应用",
                room = "广兰校园 3-608",
                startClock = "09:00",
                endClock = "11:00",
                startMillis = examMillis("09:00"),
                endMillis = examMillis("11:00"),
                leadMinutes = LiveCapsulePlanner.EXAM_LEAD_MINUTES,
                minutesLeft = 30,
                isInClass = false,
                isExam = true,
                seatNo = "23"
            ),
            nowMillis = now
        )

        assertEquals(LiveUpdateManager.CoursePhase.EXAM_UPCOMING, spec.phase)
        assertEquals("即将考试 · GNSS原理与应用", spec.contentTitle)
        assertTrue(spec.subText.contains("09:00 开考"))
        // 考场 + 座位号拼接
        assertTrue(spec.subText.contains("广兰校园 3-608 23号座"))
        // 绯红强调色（与课表考试角标同系）
        assertEquals(LiveUpdateManager.COLOR_EXAM_CRIMSON, spec.accentColor)
        // 考试点击跳转考试页，而不是课表页
        assertEquals(com.ecut.campuspocket.navigation.Routes.EXAMS, spec.route)
        // 倒计时指向开考时间
        assertEquals(examMillis("09:00"), spec.countdownTargetMillis)
        // 距开考 30 分钟 > 1 分钟 → 不写临场短态
        assertNull(spec.shortCriticalText)
    }

    @Test
    fun examSpecInProgressIsCrimsonAndCountsDownToEnd() {
        val now = examMillis("09:00") + 30 * 60_000L
        val spec = LiveUpdateManager.buildCourseSpec(
            request = LiveUpdateManager.CourseLiveUpdateRequest(
                uniqueKey = "exam|exam-1|${examMillis("09:00")}",
                courseName = "GNSS原理与应用",
                room = "广兰校园 3-608",
                startClock = "09:00",
                endClock = "11:00",
                startMillis = examMillis("09:00"),
                endMillis = examMillis("11:00"),
                leadMinutes = LiveCapsulePlanner.EXAM_LEAD_MINUTES,
                minutesLeft = 0,
                isInClass = true,
                isExam = true,
                seatNo = "23"
            ),
            nowMillis = now
        )

        assertEquals(LiveUpdateManager.CoursePhase.EXAM_IN_PROGRESS, spec.phase)
        assertEquals("考试中 · GNSS原理与应用", spec.contentTitle)
        assertTrue(spec.subText.contains("11:00 结束"))
        assertTrue(spec.subText.contains("广兰校园 3-608 23号座"))
        assertEquals(LiveUpdateManager.COLOR_EXAM_CRIMSON, spec.accentColor)
        assertEquals(com.ecut.campuspocket.navigation.Routes.EXAMS, spec.route)
        // 倒计时指向交卷时间，绝不是已经过去的开考时间
        assertEquals(examMillis("11:00"), spec.countdownTargetMillis)
        assertTrue(spec.countdownTargetMillis > now)
    }

    @Test
    fun examSpecUsesBonusCriticalTextNearStart() {
        val now = examMillis("09:00") - 30_000L
        val spec = LiveUpdateManager.buildCourseSpec(
            request = LiveUpdateManager.CourseLiveUpdateRequest(
                uniqueKey = "exam-imminent",
                courseName = "GNSS原理与应用",
                room = "3-608",
                startClock = "09:00",
                startMillis = examMillis("09:00"),
                endMillis = examMillis("11:00"),
                minutesLeft = 0,
                isExam = true,
                seatNo = ""
            ),
            nowMillis = now
        )
        assertEquals("即将开考", spec.shortCriticalText)
        // 短态必须 <= 4 字，超长会在胶囊里被截断成乱码
        assertTrue(spec.shortCriticalText!!.length <= 4)
    }

    @Test
    fun examSpecUsesSubmitCriticalTextNearEnd() {
        val now = examMillis("11:00") - 30_000L
        val spec = LiveUpdateManager.buildCourseSpec(
            request = LiveUpdateManager.CourseLiveUpdateRequest(
                uniqueKey = "exam-submit",
                courseName = "GNSS原理与应用",
                room = "3-608",
                startClock = "09:00",
                endClock = "11:00",
                startMillis = examMillis("09:00"),
                endMillis = examMillis("11:00"),
                minutesLeft = 0,
                isInClass = true,
                isExam = true,
                seatNo = ""
            ),
            nowMillis = now
        )
        assertEquals("即将交卷", spec.shortCriticalText)
        assertTrue(spec.shortCriticalText!!.length <= 4)
    }

    @Test
    fun examSpecFallsBackToExamRoomPendingWhenRoomBlank() {
        val now = examMillis("09:00") - 10 * 60_000L
        val spec = LiveUpdateManager.buildCourseSpec(
            request = LiveUpdateManager.CourseLiveUpdateRequest(
                uniqueKey = "exam-noroom",
                courseName = "大学英语",
                room = "",
                startClock = "09:00",
                startMillis = examMillis("09:00"),
                endMillis = examMillis("11:00"),
                minutesLeft = 10,
                isExam = true,
                seatNo = ""
            ),
            nowMillis = now
        )
        assertTrue(spec.subText.contains("考场待定"))
    }

    @Test
    fun roomSeatIgnoresBlankSeat() {
        assertEquals("3-608", LiveUpdateManager.composeRoomSeat("3-608", ""))
        assertEquals("3-608", LiveUpdateManager.composeRoomSeat("3-608", "   "))
    }

    @Test
    fun roomSeatAppendsNumberSuffixOnce() {
        // 纯数字座位号 → 追加「号座」
        assertEquals("3-608 23号座", LiveUpdateManager.composeRoomSeat("3-608", "23"))
        // 已含「座」字 → 不再追加「号座」，否则会变成「3座号座」
        assertEquals("3-608 3座", LiveUpdateManager.composeRoomSeat("3-608", "3座"))
        assertEquals(
            "3-608 第3排12座",
            LiveUpdateManager.composeRoomSeat("3-608", "第3排12座")
        )
    }

    @Test
    fun roomSeatFallsBackToPendingRoom() {
        assertEquals("考场待定", LiveUpdateManager.composeRoomSeat("", ""))
        assertEquals("考场待定 23号座", LiveUpdateManager.composeRoomSeat("   ", "23"))
    }

    @Test
    fun nonExamRequestKeepsTealStyleAndScheduleRoute() {
        // 向后兼容红线：非考试请求的强调色与落点必须与之前完全一致
        val now = 1_700_000_000_000L
        val request = LiveUpdateManager.CourseLiveUpdateRequest(
            uniqueKey = "course-1",
            courseName = "GNSS原理与应用",
            room = "3-608",
            startClock = "09:00",
            startMillis = now + 10 * 60_000L,
            minutesLeft = 10
        )
        val spec = LiveUpdateManager.buildCourseSpec(request, now)

        assertEquals(LiveUpdateManager.CoursePhase.UPCOMING, spec.phase)
        assertEquals(com.ecut.campuspocket.navigation.Routes.SCHEDULE, spec.route)
        // 默认强调色是课程青绿，不是绯红
        assertNotEquals(LiveUpdateManager.COLOR_EXAM_CRIMSON, spec.accentColor)
        assertFalse(spec.contentTitle.startsWith("即将考试"))
    }

    @Test
    fun classPhaseNotificationIdIsStableWithinOneExam() {
        // 同一场考试在开考前与进行中必须复用同一条 notificationId（胶囊平滑切态不重新响铃）
        val start = examMillis("09:00")
        val end = examMillis("11:00")
        val key = "exam|exam-1|$start"

        val upcoming = LiveUpdateManager.buildCourseSpec(
            request = LiveUpdateManager.CourseLiveUpdateRequest(
                uniqueKey = key,
                courseName = "GNSS原理与应用",
                room = "3-608",
                startClock = "09:00",
                endClock = "11:00",
                startMillis = start,
                endMillis = end,
                minutesLeft = 20,
                isExam = true
            ),
            nowMillis = start - 20 * 60_000L
        )
        val inProgress = LiveUpdateManager.buildCourseSpec(
            request = LiveUpdateManager.CourseLiveUpdateRequest(
                uniqueKey = key,
                courseName = "GNSS原理与应用",
                room = "3-608",
                startClock = "09:00",
                endClock = "11:00",
                startMillis = start,
                endMillis = end,
                minutesLeft = 0,
                isInClass = true,
                isExam = true
            ),
            nowMillis = start + 20 * 60_000L
        )

        assertEquals(upcoming.notificationId, inProgress.notificationId)
        assertNotEquals(upcoming.phase, inProgress.phase)
    }

    @Test
    fun examAndCourseCapsulesUseDifferentNotificationIds() {
        val examReq = LiveUpdateManager.CourseLiveUpdateRequest(
            uniqueKey = "exam|x|1",
            courseName = "GNSS",
            room = "3-608",
            startClock = "09:00",
            startMillis = 1_700_000_000_000L,
            minutesLeft = 10,
            isExam = true
        )
        val courseReq = examReq.copy(uniqueKey = "course|x|1", isExam = false, seatNo = "")
        assertNotEquals(
            LiveUpdateManager.buildCourseSpec(examReq, 1_700_000_000_000L).notificationId,
            LiveUpdateManager.buildCourseSpec(courseReq, 1_700_000_000_000L).notificationId
        )
    }

    // =========================================================================================
    // 3. 考试优先级高于普通课程（选择纯函数）
    // =========================================================================================

    @Test
    fun selectsExamWhenWithinSixtyMinuteLeadWindow() {
        val now = examMillis("09:00") - 30 * 60_000L
        val selection = LiveCapsulePlanner.selectLive(
            exams = listOf(sampleExam()),
            nowMillis = now,
            hasCourseCandidate = true,
            zone = zone
        )

        assertEquals(LiveCapsulePlanner.LiveKind.EXAM, selection.kind)
        assertNotNull(selection.exam)
        assertFalse(selection.exam!!.isInClass)
        assertEquals(30, selection.exam!!.minutesUntilStart)
    }

    @Test
    fun selectsExamWhenInProgressEvenIfCourseAlsoActive() {
        val now = examMillis("09:00") + 30 * 60_000L
        val selection = LiveCapsulePlanner.selectLive(
            exams = listOf(sampleExam()),
            nowMillis = now,
            hasCourseCandidate = true,
            zone = zone
        )

        assertEquals(LiveCapsulePlanner.LiveKind.EXAM, selection.kind)
        assertTrue(selection.exam!!.isInClass)
        assertEquals(0, selection.exam!!.minutesUntilStart)
    }

    @Test
    fun fallsBackToCourseWhenExamIsMoreThanSixtyMinutesAway() {
        // 距开考 90 分钟 > 60 分钟窗口 → 考试不该抢位，回退普通课程
        val now = examMillis("09:00") - 90 * 60_000L
        val selection = LiveCapsulePlanner.selectLive(
            exams = listOf(sampleExam()),
            nowMillis = now,
            hasCourseCandidate = true,
            zone = zone
        )

        assertEquals(LiveCapsulePlanner.LiveKind.COURSE, selection.kind)
        assertNull(selection.exam)
    }

    @Test
    fun returnsNoneWhenExamTooFarAndNoCourseCandidate() {
        val now = examMillis("09:00") - 90 * 60_000L
        val selection = LiveCapsulePlanner.selectLive(
            exams = listOf(sampleExam()),
            nowMillis = now,
            hasCourseCandidate = false,
            zone = zone
        )

        assertEquals(LiveCapsulePlanner.LiveKind.NONE, selection.kind)
        assertFalse(selection.hasContent)
    }

    @Test
    fun returnsNoneWhenExamAlreadyFinished() {
        // 已过交卷时刻：结束准点撤除，不再占用实况位
        val now = examMillis("11:00") + 1_000L
        val selection = LiveCapsulePlanner.selectLive(
            exams = listOf(sampleExam()),
            nowMillis = now,
            hasCourseCandidate = true,
            zone = zone
        )

        assertEquals(LiveCapsulePlanner.LiveKind.COURSE, selection.kind)
        assertNull(LiveCapsulePlanner.selectExamLive(listOf(sampleExam()), now, zone))
    }

    @Test
    fun prefersInProgressExamOverUpcomingExam() {
        // 同一天两场考试：一场上午进行中、一场下午即将开考 → 进行中的胜出
        val now = examMillis("11:00") - 10 * 60_000L
        val inProgress = sampleExam(
            key = "morning",
            courseName = "上午考试",
            startClock = "08:00",
            endClock = "11:00"
        )
        val upcoming = sampleExam(
            key = "afternoon",
            courseName = "下午考试",
            startClock = "11:30",
            endClock = "13:30"
        )

        val selection = LiveCapsulePlanner.selectExamLive(
            exams = listOf(upcoming, inProgress),
            nowMillis = now,
            zone = zone
        )

        assertNotNull(selection)
        assertEquals("morning", selection!!.exam.key)
        assertTrue(selection.isInClass)
    }

    @Test
    fun picksEarliestStartWhenTwoUpcomingExamsTie() {
        // 两场考试都落在 60 分钟窗口内（距开考 10 分钟 / 30 分钟）→ 开考更早的胜出
        val now = examMillis("08:50")
        val later = sampleExam(
            key = "later",
            courseName = "晚场",
            startClock = "09:20",
            endClock = "11:20"
        )
        val earlier = sampleExam(
            key = "earlier",
            courseName = "早场",
            startClock = "09:00",
            endClock = "11:00"
        )

        val selection = LiveCapsulePlanner.selectExamLive(
            exams = listOf(later, earlier),
            nowMillis = now,
            zone = zone
        )

        assertEquals("earlier", selection!!.exam.key)
    }

    @Test
    fun ignoresExamsOnOtherDates() {
        val now = examMillis("09:00") - 10 * 60_000L
        val tomorrow = sampleExam(key = "tomorrow").copy(examDate = examDate.plusDays(1).toString())

        assertNull(LiveCapsulePlanner.selectExamLive(listOf(tomorrow), now, zone))
    }

    @Test
    fun degradesSafelyOnMalformedExamDateOrClock() {
        val now = examMillis("09:00") - 10 * 60_000L

        // examDate 非法
        assertNull(
            LiveCapsulePlanner.selectExamLive(
                listOf(sampleExam().copy(examDate = "not-a-date")),
                now,
                zone
            )
        )
        // examDate 为空
        assertNull(
            LiveCapsulePlanner.selectExamLive(
                listOf(sampleExam().copy(examDate = "")),
                now,
                zone
            )
        )
        // startClock 为空（没有开考时刻就无法倒计时）
        assertNull(
            LiveCapsulePlanner.selectExamLive(
                listOf(sampleExam().copy(startClock = "")),
                now,
                zone
            )
        )
        // startClock 越界
        assertNull(
            LiveCapsulePlanner.selectExamLive(
                listOf(sampleExam().copy(startClock = "25:99")),
                now,
                zone
            )
        )
    }

    @Test
    fun fallsBackToDefaultDurationWhenEndClockMissing() {
        val now = examMillis("09:00") - 10 * 60_000L
        val selection = LiveCapsulePlanner.selectExamLive(
            listOf(sampleExam().copy(endClock = "")),
            now,
            zone
        )

        assertNotNull(selection)
        // 缺交卷时刻 → 按 120 分钟兜底，保证 endMillis > startMillis 不被判非法
        assertEquals(
            examMillis("09:00") + LiveCapsulePlanner.DEFAULT_EXAM_DURATION_MINUTES * 60_000L,
            selection!!.endMillis
        )
        assertTrue(selection.endMillis > selection.startMillis)
    }

    @Test
    fun fallsBackToDefaultDurationWhenEndClockIsBeforeStartClock() {
        val now = examMillis("09:00") - 10 * 60_000L
        val selection = LiveCapsulePlanner.selectExamLive(
            listOf(sampleExam().copy(endClock = "08:00")),
            now,
            zone
        )

        assertNotNull(selection)
        assertTrue(selection!!.endMillis > selection.startMillis)
    }

    @Test
    fun lateNightExamEndTimeWrapsToNextDayWithoutInvertingInterval() {
        // 23:00 开考 + 缺 endClock → 兜底 120 分钟落在次日 01:00。
        // 若直接 date.atTime(01:00) 会得到**当天凌晨**，算出 endMillis < startMillis 的
        // 倒挂区间，整个快照会被判非法、胶囊到点不切态。必须顺延一天。
        val lateExam = sampleExam(
            key = "latenight",
            courseName = "晚场考试",
            startClock = "23:00",
            endClock = ""
        )
        val now = examMillis("22:30")
        val selection = LiveCapsulePlanner.selectExamLive(listOf(lateExam), now, zone)

        assertNotNull(selection)
        assertTrue(
            "endMillis=${selection!!.endMillis} start=${selection.startMillis}",
            selection.endMillis > selection.startMillis
        )
        // 兜底 120 分钟 + 跨天 = 次日 01:00
        assertEquals(
            examMillis("23:00") + LiveCapsulePlanner.DEFAULT_EXAM_DURATION_MINUTES * 60_000L,
            selection.endMillis
        )
    }

    @Test
    fun toleratesClockStringsWithSeconds() {
        assertEquals(LocalTime.of(9, 0, 0), LiveCapsulePlanner.parseClock("09:00:00"))
        assertEquals(LocalTime.of(9, 0), LiveCapsulePlanner.parseClock("9:00"))
        assertEquals(LocalTime.of(9, 0), LiveCapsulePlanner.parseClock(" 09:00 "))
        assertNull(LiveCapsulePlanner.parseClock(""))
        assertNull(LiveCapsulePlanner.parseClock("09"))
        assertEquals("09:00", LiveCapsulePlanner.formatClock("09:00:00"))
        assertNull(LiveCapsulePlanner.formatClock("bad"))
    }

    @Test
    fun parsesExamDateWithTrailingExamTimeSuffix() {
        // 教务同步来的 examDate 可能夹带括号时间后缀
        assertEquals(examDate, LiveCapsulePlanner.parseExamDate("2026-01-10(09:00-11:00)"))
        assertEquals(examDate, LiveCapsulePlanner.parseExamDate("2026-01-10"))
        assertEquals(examDate, LiveCapsulePlanner.parseExamDate(" 2026-01-10 "))
        assertEquals(LocalDate.of(2026, 1, 5), LiveCapsulePlanner.parseExamDate("2026-1-5"))
        assertNull(LiveCapsulePlanner.parseExamDate(""))
        assertNull(LiveCapsulePlanner.parseExamDate("2026/01/10"))
    }

    @Test
    fun examSelectionCarriesPrefixedUniqueKey() {
        val now = examMillis("09:00") - 20 * 60_000L
        val selection = LiveCapsulePlanner.selectExamLive(listOf(sampleExam()), now, zone)!!
        val request = LiveCapsulePlanner.toCourseRequest(selection)

        // uniqueKey 必须带 exam| 前缀 + 开考毫秒，既区分考试与课程，也让同一场考试两阶段复用同 ID
        assertTrue(request.uniqueKey.startsWith("exam|"))
        assertTrue(request.uniqueKey.contains(examMillis("09:00").toString()))
        assertTrue(request.isExam)
        assertEquals("23", request.seatNo)
        assertFalse(request.isInClass)
        assertEquals(LiveCapsulePlanner.EXAM_LEAD_MINUTES, request.leadMinutes)
    }

    @Test
    fun examSelectionComposesRoomFromCampusAndLocation() {
        val now = examMillis("09:00") - 20 * 60_000L
        val selection = LiveCapsulePlanner.selectExamLive(
            listOf(sampleExam(campus = "广兰校园", location = "3-608")),
            now,
            zone
        )!!

        assertEquals("广兰校园 3-608 23号座", selection.roomSeat)
    }

    @Test
    fun examSelectionFallsBackToPendingRoomWhenBothBlank() {
        val now = examMillis("09:00") - 20 * 60_000L
        val selection = LiveCapsulePlanner.selectExamLive(
            listOf(sampleExam(campus = "", location = "", seatNo = "")),
            now,
            zone
        )!!

        assertEquals("考场待定", selection.roomSeat)
    }

    @Test
    fun examLeadWindowIsSixtyMinutes() {
        assertEquals(60, LiveCapsulePlanner.EXAM_LEAD_MINUTES)
    }

    @Test
    fun selectionFromExamSurvivesColdStartRoundTrip() {
        // 冷启动场景模拟：只靠 uniqueKey / startMillis / endMillis / isExam / seatNo
        // 这几个「快照字段」重建请求，必须还原出完全一致的绯红 spec。
        val now = examMillis("09:00") + 15 * 60_000L
        val selection = LiveCapsulePlanner.selectExamLive(listOf(sampleExam()), now, zone)!!
        val fromPlanner = LiveUpdateManager.buildCourseSpec(
            LiveCapsulePlanner.toCourseRequest(selection),
            now
        )
        // 模拟接收器冷启动：用同样的快照字段重建请求
        val rebuilt = LiveUpdateManager.buildCourseSpec(
            LiveUpdateManager.CourseLiveUpdateRequest(
                uniqueKey = selection.exam.key.let { "exam|$it|${selection.startMillis}" },
                courseName = selection.exam.courseName,
                room = listOf(selection.exam.campus, selection.exam.location)
                    .filter { it.isNotBlank() }
                    .joinToString(" "),
                startClock = "09:00",
                endClock = "11:00",
                startMillis = selection.startMillis,
                endMillis = selection.endMillis,
                leadMinutes = LiveCapsulePlanner.EXAM_LEAD_MINUTES,
                minutesLeft = 0,
                isInClass = true,
                forceUpdate = true,
                isExam = true,
                seatNo = selection.exam.seatNo
            ),
            now
        )

        assertEquals(fromPlanner.notificationId, rebuilt.notificationId)
        assertEquals(fromPlanner.contentTitle, rebuilt.contentTitle)
        assertEquals(LiveUpdateManager.COLOR_EXAM_CRIMSON, rebuilt.accentColor)
        assertEquals(com.ecut.campuspocket.navigation.Routes.EXAMS, rebuilt.route)
    }
}
