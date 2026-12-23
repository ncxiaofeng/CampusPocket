package com.ecut.campuspocket.data.parcel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 三级优先级合单：完整单号、尾号 + 承运商、24h 取件码窗口；状态不回退 / 别名归一化。 */
class ParcelMergerTest {

    private val normalizer = ParcelTestFixtures.normalizer
    private val merger = ParcelMerger(normalizer)
    private val t0 = 1_700_000_000_000L
    private val hour = 60L * 60L * 1000L

    private fun ready(
        id: String = "new",
        pickupCode: String? = "1-2-304",
        station: String? = "南区菜鸟驿站",
        arrivedAt: Long? = t0,
        updatedAt: Long = arrivedAt ?: t0,
        source: ParcelRawSource = ParcelRawSource.NOTIFICATION,
        trackingNo: String? = null,
        tail4: String? = null,
        carrier: String? = null,
        platform: ParcelPlatform = ParcelPlatform.OTHER,
        status: ParcelStatus = ParcelStatus.READY_FOR_PICKUP
    ) = ParcelRecord(
        id = id, trackingNo = trackingNo, trackingTail4 = tail4, carrierCode = carrier,
        platform = platform, pickupCode = pickupCode, stationName = station, status = status,
        arrivedAt = arrivedAt, rawSource = source, createdAt = t0, updatedAt = updatedAt
    )

    private fun transit(
        id: String = "old",
        trackingNo: String? = "YT1234567890123",
        carrier: String? = "YTO",
        status: ParcelStatus = ParcelStatus.IN_TRANSIT,
        updatedAt: Long = t0
    ) = ParcelRecord(
        id = id, trackingNo = trackingNo, trackingTail4 = CarrierDetector.tail4Of(trackingNo),
        carrierCode = carrier, status = status, rawSource = ParcelRawSource.MANUAL,
        createdAt = t0, updatedAt = updatedAt
    )

    private fun ParcelMergeOutcome.updated(): ParcelMergeOutcome.Updated {
        assertTrue("应命中已有记录而不是新增：$this", this is ParcelMergeOutcome.Updated)
        return this as ParcelMergeOutcome.Updated
    }

    @Test
    fun `full tracking number merges and advances to ready for pickup`() {
        val existing = transit()
        val incoming = ready(
            trackingNo = "YT 1234 5678 90123", carrier = "YTO",
            pickupCode = "a12-304", station = "菜鸟驿站（东华理工南区店）",
            arrivedAt = t0 + hour, source = ParcelRawSource.SMS
        )
        val outcome = merger.merge(listOf(existing), incoming, t0 + hour).updated()
        assertEquals(ParcelMatchLevel.TRACKING_NO, outcome.matchedBy)
        val merged = outcome.record
        assertEquals("old", merged.id)
        assertEquals("YT1234567890123", merged.trackingNo)
        assertEquals("0123", merged.trackingTail4)
        assertEquals("YTO", merged.carrierCode)
        assertEquals("A12-304", merged.pickupCode)
        assertEquals("南区菜鸟驿站", merged.stationName)
        assertEquals(ParcelStatus.READY_FOR_PICKUP, merged.status)
        assertEquals(t0 + hour, merged.arrivedAt)
        assertEquals(ParcelRawSource.MANUAL, merged.rawSource) // 原渠道不被合单篡改
    }

    @Test
    fun `picked up status never regresses and a fresh inbound after pickup becomes a new card`() {
        val picked = transit(status = ParcelStatus.PICKED_UP, updatedAt = t0 + 4 * hour).copy(
            pickupCode = "A12-304", stationName = "南区菜鸟驿站",
            arrivedAt = t0, pickedUpAt = t0 + 4 * hour
        )
        // 同一取件码的重复 / 迟到通知：合并进旧卡，保持已核销。
        val duplicate = ready(pickupCode = "A12-304", arrivedAt = t0 + hour, updatedAt = t0 + hour)
        val merged = merger.merge(listOf(picked), duplicate, t0 + 5 * hour).updated().record
        assertEquals(ParcelStatus.PICKED_UP, merged.status)
        assertEquals(t0 + 4 * hour, merged.pickedUpAt)
        assertEquals("A12-304", merged.pickupCode)

        // 核销之后出现的不同取件码到站通知：视为新入库，不把旧卡从已取件拉回待取。
        val fresh = ready(pickupCode = "B12-304", arrivedAt = t0 + 6 * hour, updatedAt = t0 + 6 * hour)
        val outcome = merger.merge(listOf(picked), fresh, t0 + 6 * hour)
        assertTrue(outcome is ParcelMergeOutcome.Inserted)
        assertEquals("B12-304", outcome.record.pickupCode)
    }

    @Test
    fun `merge never promotes a non picked record to picked up`() {
        // 查单 / 第三方通知里即便出现已签收状态，合单也只能维持原状态，绝不擅自核销。
        val existing = transit(status = ParcelStatus.READY_FOR_PICKUP, updatedAt = t0 + hour)
        val incoming = ready(
            trackingNo = "YT1234567890123", carrier = "YTO", status = ParcelStatus.PICKED_UP,
            arrivedAt = t0 + hour, updatedAt = t0 + 2 * hour
        )
        val merged = merger.merge(listOf(existing), incoming, t0 + 2 * hour).updated().record
        assertEquals(ParcelStatus.READY_FOR_PICKUP, merged.status)

        val inTransit = transit(status = ParcelStatus.IN_TRANSIT, updatedAt = t0)
        val stillTransit = merger.merge(listOf(inTransit), incoming, t0 + 2 * hour).updated().record
        assertEquals(ParcelStatus.IN_TRANSIT, stillTransit.status)

        // 用户手动核销过的记录仍保持已取，不回退。
        val picked = existing.copy(status = ParcelStatus.PICKED_UP, pickedUpAt = t0 + 3 * hour)
        val keepPicked = merger.merge(listOf(picked), ready(
            trackingNo = "YT1234567890123", carrier = "YTO", updatedAt = t0 + 4 * hour
        ), t0 + 4 * hour).updated().record
        assertEquals(ParcelStatus.PICKED_UP, keepPicked.status)
        assertEquals(t0 + 3 * hour, keepPicked.pickedUpAt)
    }

    @Test
    fun `tail4 plus carrier merges in transit record and turns it ready`() {
        val existing = transit(trackingNo = "SF1234567890123", carrier = "SF")
        val incoming = ready(
            trackingNo = null, tail4 = "0123", carrier = "SF", pickupCode = "3-4-5678",
            station = "东华理工北门丰巢快递柜", arrivedAt = t0 + hour
        )
        val outcome = merger.merge(listOf(existing), incoming, t0 + hour).updated()
        assertEquals(ParcelMatchLevel.TAIL4_AND_CARRIER, outcome.matchedBy)
        assertEquals("old", outcome.record.id)
        assertEquals("SF1234567890123", outcome.record.trackingNo)
        assertEquals("3-4-5678", outcome.record.pickupCode)
        assertEquals("北门丰巢快递柜", outcome.record.stationName)
        assertEquals(ParcelStatus.READY_FOR_PICKUP, outcome.record.status)
        assertEquals(t0 + hour, outcome.record.arrivedAt)

        // 承运商冲突（中通/顺丰）绝不能凭尾号合单。
        val conflict = incoming.copy(carrierCode = "ZTO")
        assertTrue(merger.merge(listOf(existing), conflict, t0 + hour) is ParcelMergeOutcome.Inserted)
        // 一方承运商为空仍允许合单。
        assertTrue(merger.merge(listOf(existing), incoming.copy(carrierCode = null), t0 + hour) is ParcelMergeOutcome.Updated)
    }

    @Test
    fun `within 24h same pickup code and station dedupes sms and notification`() {
        val sms = transit(trackingNo = null, carrier = null).copy(
            id = "sms", status = ParcelStatus.READY_FOR_PICKUP, pickupCode = "1-2-304",
            stationName = "广兰校区菜鸟驿站", rawSource = ParcelRawSource.SMS,
            arrivedAt = t0, phoneTail4 = "1234"
        )
        val push = ready(station = "菜鸟驿站(东华理工广兰校区店)", arrivedAt = t0 + 2 * hour,
            source = ParcelRawSource.NOTIFICATION)
        val outcome = merger.merge(listOf(sms), push, t0 + 2 * hour).updated()
        assertEquals(ParcelMatchLevel.PICKUP_CODE_WINDOW, outcome.matchedBy)
        assertEquals("sms", outcome.record.id)
        assertEquals(ParcelRawSource.SMS, outcome.record.rawSource)
        assertEquals("1234", outcome.record.phoneTail4)
        assertEquals(t0, outcome.record.arrivedAt)

        // 超过 24h → 不再视为重复。
        assertTrue(merger.merge(listOf(sms), push.copy(arrivedAt = t0 + 25 * hour), t0 + 25 * hour)
            is ParcelMergeOutcome.Inserted)
        // 同码但驿站不同（均非空）→ 不合单。
        assertTrue(merger.merge(listOf(sms), push.copy(stationName = "北门菜鸟驿站"), t0 + hour)
            is ParcelMergeOutcome.Inserted)
        // 驿站名缺失的一方允许补齐合并。
        val missingStation = sms.copy(stationName = null, stationRawName = null, id = "nostation")
        val filled = merger.merge(listOf(missingStation), push, t0 + hour).updated().record
        assertEquals("广兰校区菜鸟驿站", filled.stationName)
    }

    @Test
    fun `station alias normalization and user overrides keep one card per station`() {
        // 不同写法归一为同一驿站 → 24h 内同码合单。
        val sms = ready(id = "a", station = "菜鸟驿站（东华理工南区店）", pickupCode = "A12-304")
        val push = ready(id = "b", station = "【南区】菜鸟驿站", pickupCode = "A12-304",
            arrivedAt = t0 + hour)
        val merged = merger.merge(listOf(sms), push, t0 + hour).updated().record
        assertEquals("南区菜鸟驿站", merged.stationName)
        assertEquals("a", merged.id)

        // 用户自定义别名覆盖内置结果：把两个不同内置驿站名映射到同一展示名 → 合单。
        val customNormalizer = normalizer.withUserAliases(
            mapOf("南区菜鸟驿站" to "南苑驿站", "南区兔喜快递超市" to "南苑驿站")
        )
        val customMerger = ParcelMerger(customNormalizer)
        val customExisting = ready(id = "c", station = "南区菜鸟驿站", pickupCode = "Q-1-100")
        val customIncoming = ready(id = "d", station = "南区兔喜快递超市", pickupCode = "Q-1-100",
            arrivedAt = t0 + hour)
        val outcome = customMerger.merge(listOf(customExisting), customIncoming, t0 + hour)
            .updated()
        assertEquals("南苑驿站", outcome.record.stationName)
        assertEquals("c", outcome.record.id)
    }

    @Test
    fun `tracking summary and tracks merge newest first with dedupe and limits`() {
        val old = transit(updatedAt = t0).copy(
            lastTrackSummary = "运输中", lastTracks = listOf("运输中", "已揽收"), lastSyncedAt = t0
        )
        val fresh = ready(trackingNo = "YT1234567890123", carrier = "YTO", updatedAt = t0 + hour,
            arrivedAt = null, status = ParcelStatus.OUT_FOR_DELIVERY, pickupCode = null,
            station = null).copy(
            lastTrackSummary = "派送中", lastTracks = listOf("派送中", "运输中"),
            lastSyncedAt = t0 + hour
        )
        val merged = merger.merge(listOf(old), fresh, t0 + hour).updated().record
        assertEquals("派送中", merged.lastTrackSummary)
        assertEquals(listOf("派送中", "运输中", "已揽收"), merged.lastTracks)
        assertEquals(t0 + hour, merged.lastSyncedAt)
        assertEquals(ParcelStatus.OUT_FOR_DELIVERY, merged.status)
        assertNull(merged.pickupCode)
    }
}
