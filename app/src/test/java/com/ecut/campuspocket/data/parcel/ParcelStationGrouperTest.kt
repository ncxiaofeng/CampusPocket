package com.ecut.campuspocket.data.parcel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ParcelStationGrouperTest {

    private fun record(
        id: String,
        station: String?,
        code: String? = "1-2-304",
        arrivedAt: Long = 0L,
        platform: ParcelPlatform = ParcelPlatform.OTHER
    ) = ParcelRecord(
        id = id,
        pickupCode = code,
        stationName = station,
        status = ParcelStatus.READY_FOR_PICKUP,
        platform = platform,
        arrivedAt = arrivedAt,
        updatedAt = arrivedAt
    )

    @Test
    fun `groups pending parcels by normalized station and orders by latest arrival`() {
        val pending = listOf(
            record("a", "南区菜鸟驿站", arrivedAt = 100L),
            record("b", "北门丰巢快递柜", arrivedAt = 300L),
            record("c", "南区菜鸟驿站", arrivedAt = 200L),
            record("d", null, arrivedAt = 150L)
        )
        val groups = ParcelStationGrouper.group(pending)

        assertEquals(3, groups.size)
        assertEquals("北门丰巢快递柜", groups[0].stationName)
        assertEquals(1, groups[0].count)
        assertEquals("南区菜鸟驿站", groups[1].stationName)
        assertEquals(2, groups[1].count)
        // 组内按到达时间倒序：200 的在 100 前面
        assertEquals(listOf("c", "a"), groups[1].records.map { it.id })
        assertEquals(ParcelStationGrouper.UNKNOWN_STATION, groups[2].displayName)
        assertEquals(1, groups[2].count)
    }

    @Test
    fun `builds station title with pickup count`() {
        val group = ParcelStationGrouper.group(
            listOf(
                record("a", "南区菜鸟驿站"),
                record("b", "南区菜鸟驿站"),
                record("c", "南区菜鸟驿站")
            )
        ).single()
        assertEquals("南区菜鸟驿站 · 待取 3 件", group.title)
    }

    @Test
    fun `empty pending produces no groups and no reminder summary`() {
        assertTrue(ParcelStationGrouper.group(emptyList()).isEmpty())
        assertNull(ParcelStationGrouper.reminderSummary(emptyList()))
    }

    @Test
    fun `chooses identity provider by station name before platform`() {
        val cainiaoStation = ParcelStationGrouper.group(
            listOf(record("a", "南区菜鸟驿站", platform = ParcelPlatform.OTHER))
        ).single()
        assertEquals(ParcelStationGrouper.PROVIDER_TAOBAO, ParcelStationGrouper.identityProviderFor(cainiaoStation))

        val duoduoStation = ParcelStationGrouper.group(
            listOf(record("b", "南区多多驿站", platform = ParcelPlatform.OTHER))
        ).single()
        assertEquals(ParcelStationGrouper.PROVIDER_PDD, ParcelStationGrouper.identityProviderFor(duoduoStation))

        val otherStation = ParcelStationGrouper.group(
            listOf(record("c", "北门丰巢快递柜", platform = ParcelPlatform.OTHER))
        ).single()
        assertNull(ParcelStationGrouper.identityProviderFor(otherStation))
    }

    @Test
    fun `falls back to parcel platform for unrecognized station`() {
        val taobao = ParcelStationGrouper.group(
            listOf(record("a", "北门快递柜", platform = ParcelPlatform.TAOBAO_CAINIAO))
        ).single()
        assertEquals(ParcelStationGrouper.PROVIDER_TAOBAO, ParcelStationGrouper.identityProviderFor(taobao))

        val pdd = ParcelStationGrouper.group(
            listOf(record("b", "北门快递柜", platform = ParcelPlatform.PDD))
        ).single()
        assertEquals(ParcelStationGrouper.PROVIDER_PDD, ParcelStationGrouper.identityProviderFor(pdd))
    }

    @Test
    fun `reminder summary uses latest group and falls back for missing code`() {
        val summary = ParcelStationGrouper.reminderSummary(
            listOf(
                record("a", "南区菜鸟驿站", code = "1-2-304", arrivedAt = 200L),
                record("b", "北门丰巢快递柜", code = null, arrivedAt = 100L)
            )
        )
        assertEquals("待取 2 件 · 南区菜鸟驿站 1-2-304", summary)

        val missing = ParcelStationGrouper.reminderSummary(
            listOf(record("c", null, code = null))
        )
        assertEquals("待取 1 件 · 未识别驿站 取件码待补", missing)
    }
}
