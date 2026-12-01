package com.ecut.campuspocket.data.remote.ujing

import com.ecut.campuspocket.ui.screens.formatUjingRemaining
import com.google.gson.JsonParser
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class UjingOrderRemainTest {

    private val client = UjingClient(OkHttpClient(), hmacKeyProvider = { "" })

    @Test
    fun normalizeRemainSecondsHandlesMinutesSecondsAndEndTime() {
        val now = 1_700_000_000_000L
        assertEquals(25 * 60, UjingClient.normalizeRemainSeconds(0, 25, 0L, now))
        assertEquals(1500, UjingClient.normalizeRemainSeconds(0, 1500, 0L, now))
        assertEquals(420, UjingClient.normalizeRemainSeconds(420, 10, 0L, now))
        assertEquals(600, UjingClient.normalizeRemainSeconds(0, 0, now + 600_000L, now))
        assertEquals(0, UjingClient.normalizeRemainSeconds(0, 0, now - 10_000L, now))
    }

    @Test
    fun parseOrderAndCountdownWorkWithMinutesAndProgramName() {
        val now = 1_700_000_000_000L
        val json = JsonParser.parseString(
            """
            {
              "orderId": 1001,
              "deviceTypeId": 2,
              "deviceTypeName": "滚筒机",
              "deviceNo": "03",
              "storeName": "16栋-1",
              "createAt": "2026-12-01T10:00:00Z",
              "status": "10",
              "statusRemark": "洗涤中",
              "remainTime": 18,
              "workModelName": "标准洗"
            }
            """.trimIndent()
        )
        val order = client.parseOrder(json, nowMillis = now)
        assertNotNull(order)
        assertEquals("标准洗", order!!.programName)
        assertEquals(18, order.remainTime)
        assertEquals(18 * 60, order.remainingSecondsAt(now))
        // 过了 120 秒后本地倒计时应自动减少到 16 分钟
        assertEquals(16 * 60, order.remainingSecondsAt(now + 120_000L))
    }

    @Test
    fun formatUjingRemainingShowsMinutesAndPreciseSecondsUnderFiveMinutes() {
        assertEquals("即将完成", formatUjingRemaining(0))
        assertEquals("剩余 04:05", formatUjingRemaining(245))
        assertEquals("剩余 18 分钟", formatUjingRemaining(18 * 60))
        assertEquals("剩余 6 分钟", formatUjingRemaining(301))
    }
}
