package com.ecut.campuspocket.data.notifications

import com.ecut.campuspocket.data.parcel.ParcelRecord
import com.ecut.campuspocket.data.parcel.ParcelStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 快递待取实况胶囊文案格式化（纯函数）。
 */
class ParcelLiveTextTest {

    private fun pending(
        id: String,
        station: String?,
        code: String?,
        arrivedAt: Long
    ) = ParcelRecord(
        id = id,
        pickupCode = code,
        stationName = station,
        status = ParcelStatus.READY_FOR_PICKUP,
        arrivedAt = arrivedAt,
        updatedAt = arrivedAt
    )

    @Test
    fun `empty pending has no live text so notification is cancelled`() {
        assertNull(LiveUpdateManager.composeParcelLiveText(emptyList()))
    }

    @Test
    fun `formats count station and pickup code`() {
        val text = LiveUpdateManager.composeParcelLiveText(
            listOf(
                pending("a", "南区菜鸟驿站", "1-2-304", 100L),
                pending("b", "北门丰巢快递柜", "12345678", 200L)
            )
        )
        assertEquals("待取 2 件 · 北门丰巢快递柜 12345678", text)
    }

    @Test
    fun `uses latest arrived parcel for station and code`() {
        val text = LiveUpdateManager.composeParcelLiveText(
            listOf(
                pending("old", "北门丰巢快递柜", "12345678", 100L),
                pending("new", "南区菜鸟驿站", "A12-304", 900L),
                pending("mid", "南区菜鸟驿站", "A12-305", 500L)
            )
        )
        assertEquals("待取 3 件 · 南区菜鸟驿站 A12-304", text)
    }

    @Test
    fun `falls back when station or code missing`() {
        val text = LiveUpdateManager.composeParcelLiveText(
            listOf(pending("a", null, null, 100L))
        )
        assertEquals("待取 1 件 · 驿站 取件码待补", text)
    }
}
