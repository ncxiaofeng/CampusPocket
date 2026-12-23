package com.ecut.campuspocket.data.parcel

import com.ecut.campuspocket.data.local.ParcelEntity
import com.google.gson.Gson
import java.util.UUID

/** 包裹生命周期状态（顺序即推进方向，只能前进不能回退）。 */
enum class ParcelStatus {
    IN_TRANSIT,
    OUT_FOR_DELIVERY,
    READY_FOR_PICKUP,
    PICKED_UP;

    /** 状态推进等级：越大越接近完成。 */
    val rank: Int get() = ordinal

    /** 是否终态（已核销后不再自动轮询、不再被新轨迹回退）。 */
    val isFinal: Boolean get() = this == PICKED_UP

    companion object {
        fun fromStorage(raw: String?): ParcelStatus =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: IN_TRANSIT

        fun parse(raw: String?): ParcelStatus = fromStorage(raw)
    }
}

/** 电商 / 驿站来源平台。 */
enum class ParcelPlatform(val displayName: String) {
    TAOBAO_CAINIAO("淘宝 / 菜鸟"),
    PDD("拼多多"),
    JD("京东"),
    DOUYIN("抖音商城"),
    VIPSHOP("唯品会"),
    OTHER("其他");

    val storageKey: String get() = name

    companion object {
        fun fromStorage(raw: String?): ParcelPlatform =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: OTHER

        fun parse(raw: String?): ParcelPlatform = fromStorage(raw)
    }
}

/** 记录来源渠道。 */
enum class ParcelRawSource {
    MANUAL,
    NOTIFICATION,
    SMS,
    WEBVIEW_SYNC,
    CLIPBOARD,
    SHARE;

    val storageKey: String get() = name

    companion object {
        fun fromStorage(raw: String?): ParcelRawSource =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: MANUAL

        fun parse(raw: String?): ParcelRawSource = fromStorage(raw)
    }
}

/** 拼多多打开模式：官方 App 一键直达（默认）或网页版（实验性）。 */
enum class PddOpenMode(val storageKey: String) {
    WEBVIEW("webview"),
    SCHEME("scheme");

    companion object {
        fun fromStorage(raw: String?): PddOpenMode =
            entries.firstOrNull { it.storageKey.equals(raw?.trim(), ignoreCase = true) } ?: SCHEME
    }
}

/**
 * 快递聚合领域模型（与 Room `ParcelEntity` 一一对应）。
 *
 * 引擎（解析 / 合并 / 查单）只依赖本模型，不直接接触 Room 注解类型，
 * 因此全部核心算法都能在纯 JVM 单测中覆盖。
 */
data class ParcelRecord(
    val id: String = UUID.randomUUID().toString(),
    val trackingNo: String? = null,
    val trackingTail4: String? = null,
    val carrierCode: String? = null,
    val platform: ParcelPlatform = ParcelPlatform.OTHER,
    val pickupCode: String? = null,
    val stationName: String? = null,
    val stationRawName: String? = null,
    val status: ParcelStatus = ParcelStatus.IN_TRANSIT,
    val lastTrackSummary: String? = null,
    val lastTracks: List<String> = emptyList(),
    val lastSyncedAt: Long = 0L,
    val arrivedAt: Long? = null,
    val pickedUpAt: Long? = null,
    val rawSource: ParcelRawSource = ParcelRawSource.MANUAL,
    val phoneTail4: String? = null,
    val note: String? = null,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L
) {
    /** 单号后 4 位：优先显式字段，缺失时从完整单号推导（仅字母数字）。 */
    fun effectiveTrackingTail4(): String? {
        trackingTail4?.trim()?.takeIf { it.isNotEmpty() }?.let { return it.uppercase() }
        val no = trackingNo?.trim()?.uppercase()?.filter { it.isLetterOrDigit() }.orEmpty()
        return no.takeLast(4).takeIf { it.isNotEmpty() }
    }
}

private val parcelGson = Gson()

internal fun encodeTracks(tracks: List<String>): String? {
    val clean = tracks.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    if (clean.isEmpty()) return null
    return parcelGson.toJson(clean)
}

internal fun decodeTracks(json: String?): List<String> {
    if (json.isNullOrBlank()) return emptyList()
    return runCatching {
        parcelGson.fromJson(json, Array<String>::class.java)
            ?.mapNotNull { it?.trim() }
            ?.filter { it.isNotEmpty() }
            ?: emptyList()
    }.getOrDefault(emptyList())
}

/** 领域模型 → Room 实体。 */
fun ParcelRecord.toEntity(): ParcelEntity = ParcelEntity(
    id = id,
    trackingNo = trackingNo?.trim()?.takeIf { it.isNotEmpty() },
    trackingTail4 = trackingTail4?.trim()?.takeIf { it.isNotEmpty() }?.uppercase(),
    carrierCode = carrierCode?.trim()?.takeIf { it.isNotEmpty() }?.uppercase(),
    platform = platform.storageKey,
    pickupCode = pickupCode?.trim()?.takeIf { it.isNotEmpty() }?.uppercase(),
    stationName = stationName?.trim()?.takeIf { it.isNotEmpty() },
    stationRawName = stationRawName?.trim()?.takeIf { it.isNotEmpty() },
    status = status.name,
    lastTrackSummary = lastTrackSummary?.trim()?.takeIf { it.isNotEmpty() },
    lastTracksJson = encodeTracks(lastTracks),
    lastSyncedAt = lastSyncedAt,
    arrivedAt = arrivedAt,
    pickedUpAt = pickedUpAt,
    rawSource = rawSource.name,
    phoneTail4 = phoneTail4?.trim()?.takeIf { it.isNotEmpty() },
    note = note?.trim()?.takeIf { it.isNotEmpty() },
    createdAt = createdAt,
    updatedAt = updatedAt
)

/** Room 实体 → 领域模型；坏数据（未知枚举 / 损坏 JSON）安全回退默认值。 */
fun ParcelEntity.toRecord(): ParcelRecord = ParcelRecord(
    id = id,
    trackingNo = trackingNo,
    trackingTail4 = trackingTail4,
    carrierCode = carrierCode,
    platform = ParcelPlatform.fromStorage(platform),
    pickupCode = pickupCode,
    stationName = stationName,
    stationRawName = stationRawName,
    status = ParcelStatus.fromStorage(status),
    lastTrackSummary = lastTrackSummary,
    lastTracks = decodeTracks(lastTracksJson),
    lastSyncedAt = lastSyncedAt,
    arrivedAt = arrivedAt,
    pickedUpAt = pickedUpAt,
    rawSource = ParcelRawSource.fromStorage(rawSource),
    phoneTail4 = phoneTail4,
    note = note,
    createdAt = createdAt,
    updatedAt = updatedAt
)
