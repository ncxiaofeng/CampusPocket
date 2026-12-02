package com.ecut.campuspocket.work

import com.ecut.campuspocket.data.notifications.ReminderNotifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalTime

class CampusAlertLogicTest {

    @Test
    fun parsesValidClassClockStrings() {
        assertEquals(LocalTime.of(8, 0), CampusAlertWorker.parseClock("08:00"))
        assertEquals(LocalTime.of(16, 0), CampusAlertWorker.parseClock(" 16:00 "))
        assertNull(CampusAlertWorker.parseClock("invalid"))
        assertNull(CampusAlertWorker.parseClock("25:99"))
    }

    @Test
    fun buildsValidHyperOsFocusJsonPayload() {
        val json = ReminderNotifier.buildHyperOsFocusParam(
            title = "15分钟后上课 · GNSS原理",
            content = "16:00 开始 · 广兰校园 3-608",
            shortText = "15分后·3-608",
            accentColorHex = "#0F766E"
        )
        assertTrue(json.contains("param_v2"))
        assertTrue(json.contains("campus_pocket"))
        assertTrue(json.contains("15分后·3-608"))
    }
}
