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
        assertEquals(end, spec.countdownTargetMillis)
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

    @Test
    fun keepsFiveMinuteStepWhenCourseStartsMoreThanOneStepAway() {
        val now = 1_700_000_000_000L
        val start = now + 20 * 60_000L
        val end = start + 45 * 60_000L

        // 课前还剩 20 分钟：常规 5 分钟步进早于开课边界，取 5 分钟
        val triggerAt = requireNotNull(
            LiveUpdateManager.computeNextProgressTickTriggerAt(
                startMillis = start,
                endMillis = end,
                nowMillis = now
            )
        )

        assertEquals(now + LiveUpdateManager.PROGRESS_STEP_MS, triggerAt)
        assertEquals(now + 5 * 60_000L, triggerAt)
    }

    @Test
    fun snapsToStartBoundaryWhenCourseStartsWithinOneStep() {
        val now = 1_700_000_000_000L
        val start = now + 2 * 60_000L
        val end = start + 45 * 60_000L

        // 课前不足 5 分钟：应命中开课准点边界 startMillis + 1s，而不是拖到 5 分钟后
        val triggerAt = requireNotNull(
            LiveUpdateManager.computeNextProgressTickTriggerAt(
                startMillis = start,
                endMillis = end,
                nowMillis = now
            )
        )

        assertEquals(start + 1_000L, triggerAt)
        assertTrue(triggerAt < now + LiveUpdateManager.PROGRESS_STEP_MS)
    }

    @Test
    fun keepsFiveMinuteStepWhileInClass() {
        val now = 1_700_000_000_000L
        val start = now - 10 * 60_000L
        val end = now + 35 * 60_000L

        // 上课中且距下课 35 分钟：常规 5 分钟步进更早，保证进度条持续推进
        val triggerAt = requireNotNull(
            LiveUpdateManager.computeNextProgressTickTriggerAt(
                startMillis = start,
                endMillis = end,
                nowMillis = now
            )
        )

        assertEquals(now + LiveUpdateManager.PROGRESS_STEP_MS, triggerAt)
    }

    @Test
    fun snapsToEndBoundaryWhenClassEndsWithinOneStep() {
        val now = 1_700_000_000_000L
        val start = now - 44 * 60_000L
        val end = now + 3 * 60_000L

        // 上课中不足 5 分钟即下课：应命中下课准点边界 endMillis + 1s 以准点撤下通知
        val triggerAt = requireNotNull(
            LiveUpdateManager.computeNextProgressTickTriggerAt(
                startMillis = start,
                endMillis = end,
                nowMillis = now
            )
        )

        assertEquals(end + 1_000L, triggerAt)
        assertTrue(triggerAt < now + LiveUpdateManager.PROGRESS_STEP_MS)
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
    fun honoursCustomStepForTickComputation() {
        val now = 1_700_000_000_000L
        val start = now + 10 * 60_000L
        val end = start + 45 * 60_000L

        // 自定义 1 分钟步进应被采纳，且默认步长常量本身保持 5 分钟
        assertEquals(5 * 60_000L, LiveUpdateManager.PROGRESS_STEP_MS)
        assertEquals(
            now + 60_000L,
            requireNotNull(
                LiveUpdateManager.computeNextProgressTickTriggerAt(
                    startMillis = start,
                    endMillis = end,
                    nowMillis = now,
                    stepMs = 60_000L
                )
            )
        )
    }

    @Test
    fun usesStablePendingIntentRequestCodeForTickAlarm() {
        // 固定 requestCode 确保同一时刻只存在一条实况进度闹钟，避免多条胶囊互相打架
        assertEquals(20260706, LiveUpdateManager.TICK_REQUEST_CODE)
    }
}
