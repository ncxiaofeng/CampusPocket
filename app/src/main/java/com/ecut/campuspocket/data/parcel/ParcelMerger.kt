package com.ecut.campuspocket.data.parcel

import kotlin.math.abs

/** 合单命中级别（按优先级从高到低）。 */
enum class ParcelMatchLevel {
    /** ① 完整单号强匹配。 */
    TRACKING_NO,
    /** ② 单号后 4 位 + 承运商（或一方为空）匹配在途 / 派送记录。 */
    TAIL4_AND_CARRIER,
    /** ③ 24 小时内同取件码 + 同归一化驿站（或一方为空）的多渠道去重。 */
    PICKUP_CODE_WINDOW
}

/** 合单结果。 */
sealed interface ParcelMergeOutcome {
    val record: ParcelRecord

    data class Updated(
        override val record: ParcelRecord,
        val matchedIndex: Int,
        val matchedBy: ParcelMatchLevel
    ) : ParcelMergeOutcome

    data class Inserted(
        override val record: ParcelRecord
    ) : ParcelMergeOutcome
}

/**
 * 快递三级优先级去重合单算法（纯 JVM 逻辑，可在单测中完整覆盖）。
 *
 * 输入：候选已有记录 [existing] + 新入库记录 [incoming]，返回「更新哪条」或「新增」。
 *
 * 1. **完整单号强匹配**：`trackingNo` 归一后相等 → 合并字段并推进状态；
 *    已核销（`PICKED_UP`）绝不回退；只有当同一单号在核销后**又出现不同取件码的新到站事件**
 *    才视为「新入库」而不是回退旧卡。
 * 2. **单号后 4 位 + 承运商**：`trackingTail4` 相同、承运商相同或一方为空、
 *    且已有记录处于 `IN_TRANSIT` / `OUT_FOR_DELIVERY` → 视为同一包裹，
 *    填充 `pickupCode` / `stationName`，状态推进为 `READY_FOR_PICKUP`（或 incoming 更高状态）。
 * 3. **24 小时窗口多渠道去重**：`pickupCode` 相同、归一化 `stationName` 相同或一方为空、
 *    到达时间相差不超过 [windowMillis] → 合并缺失字段，不新增重复卡片；驿站名不同（均非空）
 *    则绝不合并（可能是同码的不同驿站）。
 *
 * 字段合并原则：已有非空信息不被更旧的数据覆盖；状态只前进不回退；
 * 轨迹列表按时间新旧合并去重并限制长度。驿站名比较一律经过 [StationNormalizer]
 * （内置别名 + 用户自定义别名覆盖）。
 */
class ParcelMerger(
    private val normalizer: StationNormalizer = StationNormalizer(),
    private val windowMillis: Long = DEFAULT_WINDOW_MILLIS,
    private val maxTracks: Int = MAX_TRACKS
) {

    fun merge(
        existing: List<ParcelRecord>,
        incoming: ParcelRecord,
        now: Long = incoming.updatedAt
    ): ParcelMergeOutcome {
        val incomingNo = normalizeTrackingNo(incoming.trackingNo)
        val incomingTail = incoming.effectiveTrackingTail4()?.let { normalizeTrackingNo(it) }
        val incomingCarrier = normalizeCarrier(incoming.carrierCode)
        val incomingCode = normalizePickupCode(incoming.pickupCode)
        val incomingStation = normalizeStation(incoming.stationName)
        val incomingRawStation = incoming.stationRawName?.trim()?.takeIf { it.isNotEmpty() }

        // ① 完整单号强匹配
        if (incomingNo != null) {
            val matches = existing.withIndex().filter { (_, record) ->
                normalizeTrackingNo(record.trackingNo) == incomingNo
            }
            val chosen = matches
                .filterNot { (_, record) -> isNewInboundAfterPickup(record, incoming, now) }
                .maxByUpdatedAt()
            if (chosen != null) {
                return ParcelMergeOutcome.Updated(
                    record = mergeRecords(
                        existing = chosen.value,
                        incoming = incoming,
                        matchedBy = ParcelMatchLevel.TRACKING_NO,
                        incomingCode = incomingCode,
                        incomingStation = incomingStation,
                        incomingRawStation = incomingRawStation,
                        now = now
                    ),
                    matchedIndex = chosen.index,
                    matchedBy = ParcelMatchLevel.TRACKING_NO
                )
            }
        }

        // ② 单号后 4 位 + 承运商，与在途 / 派送记录合单
        if (incomingTail != null) {
            val matches = existing.withIndex().filter { (_, record) ->
                val recordStatus = record.status
                (recordStatus == ParcelStatus.IN_TRANSIT || recordStatus == ParcelStatus.OUT_FOR_DELIVERY) &&
                    normalizeTrackingNo(record.effectiveTrackingTail4()) == incomingTail &&
                    carrierCompatible(record.carrierCode, incomingCarrier)
            }
            val chosen = matches.maxByUpdatedAt()
            if (chosen != null) {
                return ParcelMergeOutcome.Updated(
                    record = mergeRecords(
                        existing = chosen.value,
                        incoming = incoming,
                        matchedBy = ParcelMatchLevel.TAIL4_AND_CARRIER,
                        incomingCode = incomingCode,
                        incomingStation = incomingStation,
                        incomingRawStation = incomingRawStation,
                        now = now
                    ),
                    matchedIndex = chosen.index,
                    matchedBy = ParcelMatchLevel.TAIL4_AND_CARRIER
                )
            }
        }

        // ③ 24 小时时间窗内同取件码 + 同驿站的多渠道去重
        if (incomingCode != null) {
            val matches = existing.withIndex().filter { (_, record) ->
                normalizePickupCode(record.pickupCode) == incomingCode &&
                    stationsCompatible(record.stationName, incoming.stationName) &&
                    withinWindow(record, incoming, now)
            }
            val chosen = matches.maxByUpdatedAt()
            if (chosen != null) {
                return ParcelMergeOutcome.Updated(
                    record = mergeRecords(
                        existing = chosen.value,
                        incoming = incoming,
                        matchedBy = ParcelMatchLevel.PICKUP_CODE_WINDOW,
                        incomingCode = incomingCode,
                        incomingStation = incomingStation,
                        incomingRawStation = incomingRawStation,
                        now = now
                    ),
                    matchedIndex = chosen.index,
                    matchedBy = ParcelMatchLevel.PICKUP_CODE_WINDOW
                )
            }
        }

        // ④ 无命中：作为新包裹入库
        return ParcelMergeOutcome.Inserted(
            record = incoming.copy(
                trackingTail4 = incoming.effectiveTrackingTail4() ?: incoming.trackingTail4,
                platform = incoming.platform
            )
        )
    }

    // ------------------------------------------------------------------
    // 匹配条件
    // ------------------------------------------------------------------

    /**
     * 已核销记录遇到「核销之后才到达、且取件码不同」的新到站通知：视为新入库，不合并回旧卡。
     * 同一取件码的重复短信 / 推送仍合并进旧卡，保持 `PICKED_UP` 不回退。
     */
    private fun isNewInboundAfterPickup(existing: ParcelRecord, incoming: ParcelRecord, now: Long): Boolean {
        if (existing.status != ParcelStatus.PICKED_UP) return false
        if (incoming.status != ParcelStatus.READY_FOR_PICKUP) return false
        val newCode = normalizePickupCode(incoming.pickupCode) ?: return false
        val oldCode = normalizePickupCode(existing.pickupCode)
        if (newCode == oldCode) return false
        val pickedUpAt = existing.pickedUpAt ?: existing.updatedAt
        val arrivedAt = incoming.arrivedAt
            ?: incoming.updatedAt.takeIf { it > 0L }
            ?: now
        return arrivedAt > pickedUpAt
    }

    private fun carrierCompatible(a: String?, b: String?): Boolean {
        val left = normalizeCarrier(a)
        val right = normalizeCarrier(b)
        return left == null || right == null || left == right
    }

    private fun stationsCompatible(a: String?, b: String?): Boolean {
        val left = normalizeStation(a)
        val right = normalizeStation(b)
        return left == null || right == null || left == right
    }

    private fun withinWindow(existing: ParcelRecord, incoming: ParcelRecord, now: Long): Boolean {
        val anchor = existing.arrivedAt?.takeIf { it > 0L }
            ?: existing.createdAt.takeIf { it > 0L }
            ?: existing.updatedAt.takeIf { it > 0L }
            ?: return false
        val reference = incoming.arrivedAt?.takeIf { it > 0L }
            ?: incoming.updatedAt.takeIf { it > 0L }
            ?: now
        return abs(reference - anchor) <= windowMillis
    }

    private fun List<IndexedValue<ParcelRecord>>.maxByUpdatedAt(): IndexedValue<ParcelRecord>? =
        this.maxWithOrNull(
            compareBy<IndexedValue<ParcelRecord>> { it.value.updatedAt }
                .thenBy { it.value.arrivedAt ?: 0L }
        )

    // ------------------------------------------------------------------
    // 字段合并
    // ------------------------------------------------------------------

    private fun mergeRecords(
        existing: ParcelRecord,
        incoming: ParcelRecord,
        matchedBy: ParcelMatchLevel,
        incomingCode: String?,
        incomingStation: String?,
        incomingRawStation: String?,
        now: Long
    ): ParcelRecord {
        val incomingNewer = incoming.updatedAt >= existing.updatedAt
        val existingStatus = existing.status
        val mergedStatus = advanceStatus(existingStatus, incoming.status)

        // 取件码：已有缺失必须补齐；已有与新值不同时，只有更新的数据且状态不回退才覆盖。
        val existingCode = normalizePickupCode(existing.pickupCode)
        val mergedCode: String? = when {
            incomingCode == null -> existingCode
            existingCode == null -> incomingCode
            existingCode == incomingCode -> existingCode
            incomingNewer && incoming.status.rank >= existingStatus.rank -> incomingCode
            else -> existingCode
        }

        // 驿站名：比较与存储都用归一化名；已有缺失必补，已有与新值不同时取较新且状态不回退的来源。
        val existingStation = normalizeStation(existing.stationName)
        val mergedStation: String? = when {
            incomingStation == null -> existingStation
            existingStation == null -> incomingStation
            existingStation == incomingStation -> existingStation
            incomingNewer && incoming.status.rank >= existingStatus.rank -> incomingStation
            else -> existingStation
        }
        // 原始驿站名必须与最终采用的归一化驿站名同源，避免「北门的原文配南区的规范化名」。
        val mergedRawStation: String? = when {
            mergedStation == null -> incomingRawStation ?: existing.stationRawName
            incomingStation != null && mergedStation == incomingStation && incomingRawStation != null ->
                incomingRawStation
            else -> existing.stationRawName
        }

        val existingNo = normalizeTrackingNo(existing.trackingNo)
        val incomingNo = normalizeTrackingNo(incoming.trackingNo)
        val mergedTrackingNo = existingNo ?: incomingNo
        val mergedTail = normalizeTrackingNo(existing.effectiveTrackingTail4())
            ?: normalizeTrackingNo(incoming.effectiveTrackingTail4())
        val mergedCarrier = normalizeCarrier(existing.carrierCode) ?: normalizeCarrier(incoming.carrierCode)

        val mergedPlatform = when {
            existing.platform == ParcelPlatform.OTHER && incoming.platform != ParcelPlatform.OTHER -> incoming.platform
            else -> existing.platform
        }

        // 最新轨迹：较新来源的摘要才覆盖；否则保留已有可读摘要。
        val mergedSummary = when {
            incoming.lastTrackSummary.isNullOrBlank() -> existing.lastTrackSummary
            existing.lastTrackSummary.isNullOrBlank() -> incoming.lastTrackSummary
            incomingNewer -> incoming.lastTrackSummary
            else -> existing.lastTrackSummary
        }

        // 轨迹列表：较新来源在前，去重后截断。
        val orderedTracks = if (incomingNewer) {
            incoming.lastTracks + existing.lastTracks
        } else {
            existing.lastTracks + incoming.lastTracks
        }
        val mergedTracks = orderedTracks
            .mapNotNull { it.trim().takeIf { text -> text.isNotEmpty() } }
            .distinct()
            .take(maxTracks.coerceAtLeast(1))

        // 到达时间：较新来源可把首次到达时间往前修正（取更早），但不能被更旧的通知改写。
        val mergedArrivedAt: Long? = when {
            existing.arrivedAt != null && incoming.arrivedAt != null ->
                if (incomingNewer) minOf(existing.arrivedAt, incoming.arrivedAt) else existing.arrivedAt
            existing.arrivedAt != null -> existing.arrivedAt
            incoming.arrivedAt != null -> incoming.arrivedAt
            mergedStatus.rank >= ParcelStatus.READY_FOR_PICKUP.rank -> now
            else -> null
        }
        val mergedPickedUpAt = existing.pickedUpAt
            ?: incoming.pickedUpAt
            ?: if (mergedStatus == ParcelStatus.PICKED_UP) now else null

        val mergedPhoneTail = existing.phoneTail4?.takeIf { it.isNotBlank() }
            ?: incoming.phoneTail4?.takeIf { it.isNotBlank() }
        val mergedNote = existing.note?.takeIf { it.isNotBlank() } ?: incoming.note
        val mergedCreatedAt = existing.createdAt.takeIf { it > 0L }
            ?: incoming.createdAt.takeIf { it > 0L }
            ?: now
        val mergedUpdatedAt = maxOf(existing.updatedAt, incoming.updatedAt, now)

        return existing.copy(
            trackingNo = mergedTrackingNo,
            trackingTail4 = mergedTail,
            carrierCode = mergedCarrier,
            platform = mergedPlatform,
            pickupCode = mergedCode,
            stationName = mergedStation,
            stationRawName = mergedRawStation,
            status = mergedStatus,
            lastTrackSummary = mergedSummary,
            lastTracks = mergedTracks,
            lastSyncedAt = maxOf(existing.lastSyncedAt, incoming.lastSyncedAt),
            arrivedAt = mergedArrivedAt,
            pickedUpAt = mergedPickedUpAt,
            // 原渠道保持不变：合单不应把短信来源改成推送来源。
            rawSource = existing.rawSource,
            phoneTail4 = mergedPhoneTail,
            note = mergedNote,
            createdAt = mergedCreatedAt,
            updatedAt = mergedUpdatedAt
        )
    }

    /**
     * 状态只前进且 **绝不自动核销**：已核销永远保持已核销；
     * 查单 / 通知等合单来源传入的 `PICKED_UP` 不得把未核销记录变成已取
     * （核销归档权归用户手动勾选）；其余取二者较高等级。
     */
    private fun advanceStatus(existing: ParcelStatus, incoming: ParcelStatus): ParcelStatus = when {
        existing == ParcelStatus.PICKED_UP -> ParcelStatus.PICKED_UP
        incoming == ParcelStatus.PICKED_UP -> existing
        incoming.rank > existing.rank -> incoming
        else -> existing
    }

    // ------------------------------------------------------------------
    // 规范化辅助
    // ------------------------------------------------------------------

    private fun normalizeTrackingNo(raw: String?): String? =
        raw?.trim()?.uppercase()?.filter { it.isLetterOrDigit() }?.takeIf { it.isNotEmpty() }

    private fun normalizeCarrier(raw: String?): String? =
        raw?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }

    private fun normalizePickupCode(raw: String?): String? =
        raw?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }

    private fun normalizeStation(raw: String?): String? =
        raw?.takeIf { it.isNotBlank() }?.let { normalizer.normalize(it) }?.takeIf { it.isNotEmpty() }

    companion object {
        /** 多渠道去重时间窗：24 小时。 */
        const val DEFAULT_WINDOW_MILLIS: Long = 24L * 60L * 60L * 1000L

        /** 单卡片最多保留的近期轨迹条数。 */
        const val MAX_TRACKS = 40
    }
}
