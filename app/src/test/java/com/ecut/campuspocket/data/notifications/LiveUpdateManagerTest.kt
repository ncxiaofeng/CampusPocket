package com.ecut.campuspocket.data.notifications

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

        assertEquals("15分·3-608", spec.shortCriticalText)
        assertTrue(spec.contentTitle.contains("GNSS原理与应用"))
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
        assertTrue(spec.contentText.contains("教室待定"))
        assertTrue(spec.progressPercent >= 90)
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
        assertEquals("余30分·3-608", spec.shortCriticalText)
        assertTrue(spec.contentTitle.startsWith("正在上课 · GNSS原理与应用"))
        assertTrue(spec.subText.contains("08:45 下课"))
        assertEquals(end, spec.countdownTargetMillis)
    }
}
