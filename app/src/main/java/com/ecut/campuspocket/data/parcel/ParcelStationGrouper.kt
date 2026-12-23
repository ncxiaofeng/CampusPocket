package com.ecut.campuspocket.data.parcel

/**
 * 按物理驿站聚合后的待取分组。
 *
 * [stationName] 是仓库写入的归一化驿站名；为空时展示 [ParcelStationGrouper.UNKNOWN_STATION]。
 */
data class ParcelStationGroup(
    val stationName: String,
    val records: List<ParcelRecord>
) {
    val count: Int get() = records.size

    val displayName: String
        get() = stationName.trim().ifEmpty { ParcelStationGrouper.UNKNOWN_STATION }

    /** 卡片标题：`南区菜鸟驿站 · 待取 3 件`。 */
    val title: String get() = "$displayName · 待取 $count 件"
}

/**
 * 待取包裹的驿站分组（纯 JVM 逻辑，便于单测覆盖）。
 *
 * - 仅依赖仓库已经归一化好的 `stationName`；空驿站归入「未识别驿站」一组；
 * - 组内按到达时间倒序（新到的排前面），组间按最近到达时间倒序；
 * - 不修改输入列表，也不做任何 Android / 网络访问。
 */
object ParcelStationGrouper {

    const val UNKNOWN_STATION = "未识别驿站"

    const val PROVIDER_TAOBAO = "taobao_cainiao"
    const val PROVIDER_PDD = "pdd"

    fun group(pending: List<ParcelRecord>): List<ParcelStationGroup> {
        if (pending.isEmpty()) return emptyList()
        val grouped = LinkedHashMap<String, MutableList<ParcelRecord>>()
        for (record in pending) {
            val key = record.stationName?.trim().orEmpty().ifEmpty { UNKNOWN_STATION }
            grouped.getOrPut(key) { mutableListOf() }.add(record)
        }
        return grouped.map { (station, list) ->
            ParcelStationGroup(
                stationName = station,
                records = list.sortedWith(
                    compareByDescending<ParcelRecord> { it.arrivedAt ?: 0L }
                        .thenByDescending { it.updatedAt }
                )
            )
        }.sortedWith(
            compareByDescending<ParcelStationGroup> { group ->
                group.records.maxOf { it.arrivedAt ?: 0L }
            }.thenBy { it.stationName }
        )
    }

    /**
     * 该驿站「出示身份码」时优先打开的平台。
     *
     * 菜鸟 / 淘宝站优先淘宝·菜鸟码，多多站优先多多码；其他站返回 null 表示打开双码页。
     * 驿站名优先于包裹平台，因为同一个多多驿站也可能代收淘宝包裹。
     */
    fun identityProviderFor(group: ParcelStationGroup): String? = identityProviderFor(group.records, group.displayName)

    fun identityProviderFor(records: List<ParcelRecord>, stationName: String? = null): String? {
        val name = stationName?.trim().orEmpty()
        if (name.contains("菜鸟")) return PROVIDER_TAOBAO
        if (name.contains("多多")) return PROVIDER_PDD
        if (records.any { it.platform == ParcelPlatform.TAOBAO_CAINIAO }) return PROVIDER_TAOBAO
        if (records.any { it.platform == ParcelPlatform.PDD }) return PROVIDER_PDD
        return null
    }

    /** 首页紧凑提醒卡的副标题：`待取 N 件 · 驿站 取件码`（无包裹时返回 null）。 */
    fun reminderSummary(pending: List<ParcelRecord>): String? {
        val groups = group(pending)
        val first = groups.firstOrNull() ?: return null
        val record = first.records.firstOrNull()
        val code = record?.pickupCode?.trim().orEmpty().ifEmpty { "取件码待补" }
        return "待取 ${pending.size} 件 · ${first.displayName} $code"
    }
}
