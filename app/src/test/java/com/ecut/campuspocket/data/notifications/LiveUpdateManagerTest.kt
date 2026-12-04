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
}
