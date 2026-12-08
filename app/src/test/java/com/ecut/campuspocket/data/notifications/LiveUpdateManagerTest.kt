package com.ecut.campuspocket.data.notifications

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class LiveUpdateManagerTest {

    @Before
    fun setUp() {
        LiveUpdateManager.resetThrottleForTest()
    }

    @Test
    fun buildsCompactAndExpandedSpecForUpcomingCourse() {
        val now = 1_700_000_000_000L
        val spec = LiveUpdateManager.buildCourseSpec(
            request = LiveUpdateManager.CourseLiveUpdateRequest(
                uniqueKey = "2026-12-03|GNSS|3",
                courseName = "GNSS原理与应用",
                room = "广兰校园 3-608",
                startClock = "14:00",
                startMillis = now + 15 * 60_000L,
                leadMinutes = 20,
                minutesLeft = 15
            ),
            nowMillis = now
        )

        // 常规倒计时不再写死静态分钟数，交给系统 Chronometer 自动跳秒
        assertNull(spec.shortCriticalText)
        assertTrue(spec.contentTitle.contains("GNSS原理与应用"))
        assertFalse(spec.contentTitle.contains("15"))
        assertFalse(spec.contentTitle.contains("分"))
        assertTrue(spec.contentText.contains("广兰校园 3-608"))
        assertTrue(spec.subText.contains("14:00"))
        assertTrue(spec.subText.contains("广兰校园 3-608"))
        // 课前 20 分钟窗口内已过去 5 分钟 → 5/20 = 25/100
        assertEquals(25, spec.progressPercent)
        assertEquals(30 * 60_000L, spec.timeoutAfterMs)
    }

    @Test
    fun usesImminentLabelWhenOneMinuteOrLessLeft() {
        val now = 1_700_000_000_000L
        val spec = LiveUpdateManager.buildCourseSpec(
            request = LiveUpdateManager.CourseLiveUpdateRequest(
                uniqueKey = "imminent",
                courseName = "地理信息系统",
                room = "",
                startClock = "08:00",
                startMillis = now + 60_000L,
                leadMinutes = 15,
                minutesLeft = 1
            ),
            nowMillis = now
        )

        assertEquals("即将上课", spec.shortCriticalText)
        assertTrue(spec.contentTitle.contains("即将上课"))
        assertFalse(spec.contentTitle.contains("分"))
        assertTrue(spec.contentText.contains("教室待定"))
        assertTrue(spec.progressPercent >= 90)
        // 进度不得超过 Segment 总长，否则胶囊内进度条会溢出
        assertTrue(spec.progressPercent <= LiveUpdateManager.PROGRESS_SEGMENT_MAX)
    }

    @Test
    fun keepsImminentLabelWhenWallClockIsWithinOneMinute() {
        val now = 1_700_000_000_000L
        // 分钟取整可能让 minutesLeft 仍为 1 之外的值，此时以真实剩余毫秒为准
        val spec = LiveUpdateManager.buildCourseSpec(
            request = LiveUpdateManager.CourseLiveUpdateRequest(
                uniqueKey = "imminent-wall",
                courseName = "遥感导论",
                room = "枫林校区 1-101",
                startClock = "09:00",
                startMillis = now + 30_000L,
                leadMinutes = 15,
                minutesLeft = 2
            ),
            nowMillis = now
        )

        assertEquals("即将上课", spec.shortCriticalText)
        assertEquals(4, spec.shortCriticalText!!.length)
    }

    @Test
    fun throttlesFrequentUpdatesWithinMinimumInterval() {
        val id = LiveUpdateManager.stableNotificationId("course_1")
        val t0 = 1_700_000_000_000L

        assertFalse(LiveUpdateManager.shouldThrottle(id, t0))
        LiveUpdateManager.recordPostForTest(id, t0)
        // 1 秒后再次刷新应当被节流，避免高频重建吞掉点击事件
        assertTrue(LiveUpdateManager.shouldThrottle(id, t0 + 1_000L))
        // 超过最小间隔（30 秒）后允许更新
        assertFalse(LiveUpdateManager.shouldThrottle(id, t0 + LiveUpdateManager.DEFAULT_MIN_UPDATE_INTERVAL_MS))
    }

    @Test
    fun switchesToInClassDismissalCountdownWhenInClass() {
        val now = 1_700_000_000_000L
        val start = now - 15 * 60_000L
        val end = now + 30 * 60_000L
        val spec = LiveUpdateManager.buildCourseSpec(
            request = LiveUpdateManager.CourseLiveUpdateRequest(
                uniqueKey = "2026-12-03|GNSS|1",
                courseName = "GNSS原理与应用",
                room = "广兰校园 3-608",
                startClock = "08:00",
                endClock = "08:45",
                startMillis = start,
                endMillis = end,
                leadMinutes = 30,
                minutesLeft = 0,
                isInClass = true
            ),
            nowMillis = now
        )

        assertEquals(LiveUpdateManager.CoursePhase.IN_PROGRESS, spec.phase)
        // 上课中且剩余 > 1 分钟：不写短态，胶囊右侧由系统 Chronometer 自动跳秒
        assertNull(spec.shortCriticalText)
        assertEquals("正在上课 · GNSS原理与应用", spec.contentTitle)
        assertFalse(spec.contentTitle.contains("分"))
        assertTrue(spec.subText.contains("08:45 下课"))
        // 倒计时终点必须是未来的下课时间，而不是已经过去的开课时间
        assertEquals(end, spec.countdownTargetMillis)
        assertTrue(spec.countdownTargetMillis > now)
        // 45 分钟课已上 15 分钟 → 33/100
        assertEquals(33, spec.progressPercent)
    }

    @Test
    fun usesDismissalLabelWhenInClassUnderOneMinute() {
        val now = 1_700_000_000_000L
        val start = now - (44 * 60_000L + 30_000L)
        val end = now + 30_000L
        val spec = LiveUpdateManager.buildCourseSpec(
            request = LiveUpdateManager.CourseLiveUpdateRequest(
                uniqueKey = "2026-12-03|GNSS|2",
                courseName = "GNSS原理与应用",
                room = "广兰校园 3-608",
                startClock = "08:00",
                endClock = "08:45",
                startMillis = start,
                endMillis = end,
                leadMinutes = 30,
                minutesLeft = 0,
                isInClass = true
            ),
            nowMillis = now
        )

        assertEquals(LiveUpdateManager.CoursePhase.IN_PROGRESS, spec.phase)
        assertEquals("即将下课", spec.shortCriticalText)
        assertEquals(4, spec.shortCriticalText!!.length)
        assertTrue(spec.progressPercent >= 95)
        assertTrue(spec.progressPercent <= LiveUpdateManager.PROGRESS_SEGMENT_MAX)
    }

    @Test
    fun keepsPhaseSwitchingBehaviourBetweenUpcomingAndInProgress() {
        val now = 1_700_000_000_000L
        val upcoming = LiveUpdateManager.buildCourseSpec(
            request = LiveUpdateManager.CourseLiveUpdateRequest(
                uniqueKey = "phase-switch",
                courseName = "摄影测量学",
                room = "广兰校园 2-201",
                startClock = "10:00",
                startMillis = now + 5 * 60_000L,
                leadMinutes = 30,
                minutesLeft = 5
            ),
            nowMillis = now
        )
        val inProgress = LiveUpdateManager.buildCourseSpec(
            request = LiveUpdateManager.CourseLiveUpdateRequest(
                uniqueKey = "phase-switch",
                courseName = "摄影测量学",
                room = "广兰校园 2-201",
                startClock = "10:00",
                endClock = "10:45",
                startMillis = now,
                endMillis = now + 45 * 60_000L,
                leadMinutes = 30,
                minutesLeft = 0,
                isInClass = true
            ),
            nowMillis = now
        )

        assertEquals(LiveUpdateManager.CoursePhase.UPCOMING, upcoming.phase)
        assertEquals(LiveUpdateManager.CoursePhase.IN_PROGRESS, inProgress.phase)
        assertEquals(upcoming.notificationId, inProgress.notificationId)
        assertTrue(upcoming.contentTitle.startsWith("即将上课"))
        assertTrue(inProgress.contentTitle.startsWith("正在上课"))
        // 两阶段常规期间均不冻结静态分钟数
        assertNull(upcoming.shortCriticalText)
        assertNull(inProgress.shortCriticalText)
    }

    @Test
    fun exposesCourseGroupForZombieNotificationCleanup() {
        assertEquals("campus_course", LiveUpdateManager.GROUP_COURSE_LIVE)
    }

    // ---------------------------------------------------------------------------------------------
    // 进度计算：开课前 / 课中 10%-50%-90% / 下课后 / 非法区间
    // ---------------------------------------------------------------------------------------------

    @Test
    fun progressIsZeroBeforeCourseStarts() {
        val start = 1_700_000_000_000L
        val end = start + 45 * 60_000L

        assertEquals(
            0,
            LiveUpdateManager.computeCourseProgress(startMillis = start, endMillis = end, nowMillis = start)
        )
        assertEquals(
            0,
            LiveUpdateManager.computeCourseProgress(
                startMillis = start,
                endMillis = end,
                nowMillis = start - 30 * 60_000L
            )
        )
    }

    @Test
    fun progressAdvancesAtTenFiftyNinetyPercent() {
        val start = 1_700_000_000_000L
        // 100 分钟课时：1% 恰好等于 1 分钟，便于精确断言
        val end = start + 100 * 60_000L

        assertEquals(
            10,
            LiveUpdateManager.computeCourseProgress(start, end, start + 10 * 60_000L)
        )
        assertEquals(
            50,
            LiveUpdateManager.computeCourseProgress(start, end, start + 50 * 60_000L)
        )
        assertEquals(
            90,
            LiveUpdateManager.computeCourseProgress(start, end, start + 90 * 60_000L)
        )
    }

    @Test
    fun progressClampsToSegmentMaxAfterCourseEnded() {
        val start = 1_700_000_000_000L
        val end = start + 45 * 60_000L

        assertEquals(
            LiveUpdateManager.PROGRESS_SEGMENT_MAX,
            LiveUpdateManager.computeCourseProgress(start, end, end)
        )
        assertEquals(
            LiveUpdateManager.PROGRESS_SEGMENT_MAX,
            LiveUpdateManager.computeCourseProgress(start, end, end + 6 * 60 * 60_000L)
        )
    }

    @Test
    fun progressNeverDividesByZeroOnIllegalInterval() {
        val start = 1_700_000_000_000L

        // end == start（零长度区间）不得抛 ArithmeticException
        assertEquals(0, LiveUpdateManager.computeCourseProgress(start, start, start))
        assertEquals(0, LiveUpdateManager.computeCourseProgress(start, start, start + 60_000L))
        // end < start（倒挂区间）同样安全返回 0
        assertEquals(0, LiveUpdateManager.computeCourseProgress(start, start - 60_000L, start))
        // 总长非法时也不能超过 Segment 总长
        assertEquals(0, LiveUpdateManager.computeCourseProgress(0L, 0L, 0L, 60))
    }

    @Test
    fun progressHonoursCustomSegmentLength() {
        val start = 1_700_000_000_000L
        val end = start + 60 * 60_000L

        // 自定义 Segment 总长 60：半小时 → 30，且不超过总长上限
        assertEquals(
            30,
            LiveUpdateManager.computeCourseProgress(start, end, start + 30 * 60_000L, segmentMax = 60)
        )
        assertEquals(
            60,
            LiveUpdateManager.computeCourseProgress(start, end, end + 1_000L, segmentMax = 60)
        )
        // 非法的 segmentMax 直接返回 0，避免除零与负长度
        assertEquals(0, LiveUpdateManager.computeCourseProgress(start, end, end, segmentMax = 0))
    }

    @Test
    fun upcomingProgressRisesAcrossLeadWindow() {
        val start = 1_700_000_000_000L
        val lead = 30

        // 刚进入 30 分钟提前量窗口 → 0
        assertEquals(
            0,
            LiveUpdateManager.computeUpcomingProgress(
                startMillis = start,
                nowMillis = start - 30 * 60_000L,
                leadMinutes = lead
            )
        )
        // 只剩 15 分钟 → 50/100
        assertEquals(
            50,
            LiveUpdateManager.computeUpcomingProgress(
                startMillis = start,
                nowMillis = start - 15 * 60_000L,
                leadMinutes = lead
            )
        )
        // 已开课 → 满格，不再超过 Segment 总长
        assertEquals(
            LiveUpdateManager.PROGRESS_SEGMENT_MAX,
            LiveUpdateManager.computeUpcomingProgress(
                startMillis = start,
                nowMillis = start + 60_000L,
                leadMinutes = lead
            )
        )
    }

    @Test
    fun segmentMaxIsAlignedWithProgressUnit() {
        // Segment 总长与 setProgress 取值域必须同一单位（100），否则进度条会被系统按比例 clamp 成 0
        assertEquals(100, LiveUpdateManager.PROGRESS_SEGMENT_MAX)
        val start = 1_700_000_000_000L
        val end = start + 45 * 60_000L
        val tenPercent = LiveUpdateManager.computeCourseProgress(
            start,
            end,
            start + 45 * 60_000L / 10
        )
        assertTrue(tenPercent in 1..LiveUpdateManager.PROGRESS_SEGMENT_MAX)
    }

    // ---------------------------------------------------------------------------------------------
    // 调度状态 / 收尾决策
    // ---------------------------------------------------------------------------------------------

    @Test
    fun resolveTickDecisionCoversWholeLifecycle() {
        val start = 1_700_000_000_000L
        val end = start + 45 * 60_000L

        assertEquals(
            LiveUpdateManager.TickDecision.UPCOMING,
            LiveUpdateManager.resolveTickDecision(start - 60_000L, start, end, true, true)
        )
        assertEquals(
            LiveUpdateManager.TickDecision.IN_PROGRESS,
            LiveUpdateManager.resolveTickDecision(start + 60_000L, start, end, true, true)
        )
        assertEquals(
            LiveUpdateManager.TickDecision.COURSE_FINISHED,
            LiveUpdateManager.resolveTickDecision(end, start, end, true, true)
        )
        assertEquals(
            LiveUpdateManager.TickDecision.COURSE_FINISHED,
            LiveUpdateManager.resolveTickDecision(end + 60 * 60_000L, start, end, true, true)
        )
    }

    @Test
    fun resolveTickDecisionStopsWhenSwitchesAreOff() {
        val start = 1_700_000_000_000L
        val end = start + 45 * 60_000L

        // 课程提醒总开关关闭 → 收尾
        assertEquals(
            LiveUpdateManager.TickDecision.DISABLED,
            LiveUpdateManager.resolveTickDecision(start + 60_000L, start, end, false, true)
        )
        // 实况开关关闭 → 收尾
        assertEquals(
            LiveUpdateManager.TickDecision.DISABLED,
            LiveUpdateManager.resolveTickDecision(start + 60_000L, start, end, true, false)
        )
    }

    @Test
    fun resolveTickDecisionRejectsIllegalSnapshot() {
        // 缺少开课时间（0）→ 非法，不得参与计算
        assertEquals(
            LiveUpdateManager.TickDecision.INVALID,
            LiveUpdateManager.resolveTickDecision(1_700_000_000_000L, 0L, 0L, true, true)
        )
        // 区间倒挂 → 非法
        assertEquals(
            LiveUpdateManager.TickDecision.INVALID,
            LiveUpdateManager.resolveTickDecision(
                1_700_000_000_000L,
                1_700_000_000_000L,
                1_700_000_000_000L - 60_000L,
                true,
                true
            )
        )
    }

    @Test
    fun tickIntervalIsOneMinute() {
        // 每 60 秒重推一次：既满足「按分钟推进」，又不至于被系统限流折叠
        assertEquals(60_000L, LiveUpdateManager.PROGRESS_TICK_INTERVAL_MS)
    }

    @Test
    fun keepsOneMinuteStepWhenCourseStartsMoreThanOneStepAway() {
        val now = 1_700_000_000_000L
        val start = now + 20 * 60_000L
        val end = start + 45 * 60_000L

        // 课前还剩 20 分钟：常规 60 秒步进早于开课边界，取 60 秒
        val triggerAt = requireNotNull(
            LiveUpdateManager.computeNextProgressTickTriggerAt(
                startMillis = start,
                endMillis = end,
                nowMillis = now
            )
        )

        assertEquals(now + LiveUpdateManager.PROGRESS_TICK_INTERVAL_MS, triggerAt)
        assertEquals(now + 60_000L, triggerAt)
    }

    @Test
    fun snapsToStartBoundaryWhenCourseStartsWithinOneStep() {
        val now = 1_700_000_000_000L
        val start = now + 30_000L
        val end = start + 45 * 60_000L

        // 课前不足 60 秒：应命中开课准点边界 startMillis + 1s，而不是拖到 60 秒后
        val triggerAt = requireNotNull(
            LiveUpdateManager.computeNextProgressTickTriggerAt(
                startMillis = start,
                endMillis = end,
                nowMillis = now
            )
        )

        assertEquals(start + 1_000L, triggerAt)
        assertTrue(triggerAt < now + LiveUpdateManager.PROGRESS_TICK_INTERVAL_MS)
    }

    @Test
    fun keepsOneMinuteStepWhileInClass() {
        val now = 1_700_000_000_000L
        val start = now - 10 * 60_000L
        val end = now + 35 * 60_000L

        // 上课中且距下课 35 分钟：常规 60 秒步进更早，保证进度条按分钟推进
        val triggerAt = requireNotNull(
            LiveUpdateManager.computeNextProgressTickTriggerAt(
                startMillis = start,
                endMillis = end,
                nowMillis = now
            )
        )

        assertEquals(now + LiveUpdateManager.PROGRESS_TICK_INTERVAL_MS, triggerAt)
    }

    @Test
    fun snapsToEndBoundaryWhenClassEndsWithinOneStep() {
        val now = 1_700_000_000_000L
        val start = now - 44 * 60_000L
        val end = now + 20_000L

        // 上课中不足 60 秒即下课：应命中下课准点边界 endMillis + 1s 以准点撤下通知
        val triggerAt = requireNotNull(
            LiveUpdateManager.computeNextProgressTickTriggerAt(
                startMillis = start,
                endMillis = end,
                nowMillis = now
            )
        )

        assertEquals(end + 1_000L, triggerAt)
        assertTrue(triggerAt < now + LiveUpdateManager.PROGRESS_TICK_INTERVAL_MS)
    }

    @Test
    fun returnsNullAfterCourseAlreadyEnded() {
        val now = 1_700_000_000_000L
        val start = now - 60 * 60_000L
        val end = now - 15 * 60_000L

        // 已下课：不再预约任何后续跳，交由接收器收尾撤下通知
        assertNull(
            LiveUpdateManager.computeNextProgressTickTriggerAt(
                startMillis = start,
                endMillis = end,
                nowMillis = now
            )
        )
    }

    @Test
    fun returnsNullForIllegalIntervalInsteadOfScheduling() {
        val now = 1_700_000_000_000L

        // 区间倒挂 / 零长度：不调度，避免除零与死循环
        assertNull(
            LiveUpdateManager.computeNextProgressTickTriggerAt(
                startMillis = now,
                endMillis = now,
                nowMillis = now
            )
        )
        assertNull(
            LiveUpdateManager.computeNextProgressTickTriggerAt(
                startMillis = now,
                endMillis = now - 60_000L,
                nowMillis = now
            )
        )
    }

    @Test
    fun honoursCustomStepForTickComputation() {
        val now = 1_700_000_000_000L
        val start = now + 10 * 60_000L
        val end = start + 45 * 60_000L

        // 自定义 2 分钟步进应被采纳，且默认步长常量本身保持 60 秒
        assertEquals(60_000L, LiveUpdateManager.PROGRESS_TICK_INTERVAL_MS)
        assertEquals(
            now + 120_000L,
            requireNotNull(
                LiveUpdateManager.computeNextProgressTickTriggerAt(
                    startMillis = start,
                    endMillis = end,
                    nowMillis = now,
                    stepMs = 120_000L
                )
            )
        )
    }

    @Test
    fun usesStablePendingIntentRequestCodeForTickAlarm() {
        // 固定 requestCode 确保同一时刻只存在一条实况进度闹钟，避免多条胶囊互相打架
        assertEquals(20260706, LiveUpdateManager.TICK_REQUEST_CODE)
    }

    // ---------------------------------------------------------------------------------------------
    // 阶段边界闹钟（双闹钟拆分）：开课 / 下课准点触发，与常规 60 秒进度刷新分离
    // ---------------------------------------------------------------------------------------------

    @Test
    fun boundaryRequestCodeIsDistinctFromTickRequestCode() {
        // 两类闹钟必须使用不同 requestCode，否则常规刷新会覆盖边界闹钟，
        // 导致开课那一次准点刷新被 60 秒步进吃掉，胶囊卡在 00:00 不切「正在上课」
        assertEquals(20260707, LiveUpdateManager.BOUNDARY_REQUEST_CODE)
        assertTrue(LiveUpdateManager.BOUNDARY_REQUEST_CODE != LiveUpdateManager.TICK_REQUEST_CODE)
    }

    @Test
    fun boundaryHitsStartPlusOneSecondBeforeCourseStarts() {
        val now = 1_700_000_000_000L
        val start = now + 20 * 60_000L
        val end = start + 45 * 60_000L

        // 课前：无论距离开课还有多久，边界闹钟都直接钉在开课准点后 1 秒
        assertEquals(
            start + 1_000L,
            LiveUpdateManager.computeNextBoundaryTriggerAt(
                startMillis = start,
                endMillis = end,
                nowMillis = now
            )
        )
    }

    @Test
    fun boundaryHitsEndPlusOneSecondWhileInClass() {
        val now = 1_700_000_000_000L
        val start = now - 10 * 60_000L
        val end = now + 35 * 60_000L

        // 课中：下一次边界是下课，准点后 1 秒撤下胶囊
        assertEquals(
            end + 1_000L,
            LiveUpdateManager.computeNextBoundaryTriggerAt(
                startMillis = start,
                endMillis = end,
                nowMillis = now
            )
        )
    }

    @Test
    fun boundaryReturnsNullAfterCourseEnded() {
        val now = 1_700_000_000_000L
        val start = now - 60 * 60_000L
        val end = now - 15 * 60_000L

        // 已下课：不再有任何边界可等，应返回 null 让调用方收尾
        assertNull(
            LiveUpdateManager.computeNextBoundaryTriggerAt(
                startMillis = start,
                endMillis = end,
                nowMillis = now
            )
        )
        // 恰好卡在下课时刻（now == end）同样视为已无边界
        assertNull(
            LiveUpdateManager.computeNextBoundaryTriggerAt(
                startMillis = start,
                endMillis = now,
                nowMillis = now
            )
        )
    }

    @Test
    fun boundaryReturnsNullForIllegalInterval() {
        val now = 1_700_000_000_000L

        // 零长度区间
        assertNull(
            LiveUpdateManager.computeNextBoundaryTriggerAt(
                startMillis = now,
                endMillis = now,
                nowMillis = now
            )
        )
        // 区间倒挂
        assertNull(
            LiveUpdateManager.computeNextBoundaryTriggerAt(
                startMillis = now,
                endMillis = now - 60_000L,
                nowMillis = now
            )
        )
        // 缺快照（end == start == 0）
        assertNull(
            LiveUpdateManager.computeNextBoundaryTriggerAt(
                startMillis = 0L,
                endMillis = 0L,
                nowMillis = now
            )
        )
    }

    @Test
    fun boundaryIgnoresSixtySecondStepAndStaysOnExactEdge() {
        val now = 1_700_000_000_000L
        val start = now + 30_000L
        val end = start + 45 * 60_000L

        // 边界函数不带 60 秒步进：即便距离开课只有 30 秒，也仍钉在 start + 1s
        val boundaryAt = requireNotNull(
            LiveUpdateManager.computeNextBoundaryTriggerAt(start, end, now)
        )
        assertEquals(start + 1_000L, boundaryAt)
        // 与旧 tick 计算在「贴边界」场景下取值一致，说明拆分不改变准点语义
        assertEquals(
            LiveUpdateManager.computeNextProgressTickTriggerAt(start, end, now),
            boundaryAt
        )
    }

    @Test
    fun regularTickIsSuppressedWhenBoundaryIsLessThanOneStepAway() {
        val now = 1_700_000_000_000L
        val start = now + 30_000L
        val end = start + 45 * 60_000L

        val boundaryAt = requireNotNull(
            LiveUpdateManager.computeNextBoundaryTriggerAt(start, end, now)
        )
        // 调度条件：nowMillis + PROGRESS_TICK_INTERVAL_MS < boundaryTriggerAt 才排常规 tick
        val shouldScheduleTick =
            now + LiveUpdateManager.PROGRESS_TICK_INTERVAL_MS < boundaryAt
        assertFalse(shouldScheduleTick)
    }

    @Test
    fun regularTickIsScheduledWhenBoundaryIsMoreThanOneStepAway() {
        val now = 1_700_000_000_000L
        val start = now + 20 * 60_000L
        val end = start + 45 * 60_000L

        val boundaryAt = requireNotNull(
            LiveUpdateManager.computeNextBoundaryTriggerAt(start, end, now)
        )
        // 距开课还有 20 分钟：常规 60 秒刷新与边界闹钟同时存在，且 tick 更早触发
        assertTrue(now + LiveUpdateManager.PROGRESS_TICK_INTERVAL_MS < boundaryAt)
        assertEquals(now + LiveUpdateManager.PROGRESS_TICK_INTERVAL_MS, now + 60_000L)
    }

    @Test
    fun reusesSameNotificationIdAcrossEveryTick() {
        // 每分钟重推必须复用同一个 notificationId，配合 setOnlyAlertOnce(true) 才不会重复响铃震动
        val now = 1_700_000_000_000L
        val start = now - 10 * 60_000L
        val end = now + 35 * 60_000L

        fun specAt(nowMillis: Long) = LiveUpdateManager.buildCourseSpec(
            request = LiveUpdateManager.CourseLiveUpdateRequest(
                uniqueKey = "stable-id",
                courseName = "大地测量学",
                room = "广兰校园 1-101",
                startClock = "08:00",
                endClock = "08:45",
                startMillis = start,
                endMillis = end,
                leadMinutes = 30,
                minutesLeft = 0,
                isInClass = true
            ),
            nowMillis = nowMillis
        )

        val first = specAt(now)
        val second = specAt(now + LiveUpdateManager.PROGRESS_TICK_INTERVAL_MS)
        val third = specAt(now + 2 * LiveUpdateManager.PROGRESS_TICK_INTERVAL_MS)

        assertEquals(first.notificationId, second.notificationId)
        assertEquals(second.notificationId, third.notificationId)
        // 同一课程、同一时间终点，只有进度在推进
        assertEquals(first.countdownTargetMillis, third.countdownTargetMillis)
        assertTrue(third.progressPercent > first.progressPercent)
    }
}
