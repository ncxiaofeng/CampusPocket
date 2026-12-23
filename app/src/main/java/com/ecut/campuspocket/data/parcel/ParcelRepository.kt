package com.ecut.campuspocket.data.parcel

import com.ecut.campuspocket.data.local.ParcelDao
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * 快递取件聚合仓库：解析 → 三级合单 → 落库 → 查单同步 的唯一入口。
 *
 * 说明（本工作包只提供核心引擎与数据层，**不含 UI / NotificationListenerService**）：
 * - 短信 / 通知监听后续只需把原文交给 [ingestText]（或已解析的 [ingestNotice]）；
 * - 首页卡片后续订阅 [observeAll] / [observePendingPickup] / [observeInTransit] / [observePickedUp]；
 * - 手动添加单号使用 [addManualTracking]；用户强制刷新用 [syncParcel] 的 `force = true`；
 * - 定时巡检调用 [refreshAll]，内部按 [ParcelPollingPolicy] 退避（在途 90 分钟、派送 20 分钟、待取 / 已取停止）；
 * - 查单被限流 / 弹验证码时，用 [h5FallbackUrl] 让前端内嵌 H5 查单。
 *
 * 常用手机后 4 位、用户驿站别名、拼多多默认模式、规则覆盖文本都由 [ParcelPreferences] 管理；
 * 它们存放在独立 SharedPreferences 文件，不随教务退出登录清理。
 */
class ParcelRepository(
    private val dao: ParcelDao,
    private val rulesProvider: () -> ParcelRules,
    private val trackingClient: ParcelTrackingClient,
    private val preferences: ParcelPreferences,
    private val now: () -> Long = { System.currentTimeMillis() }
) {

    @Volatile
    private var cachedOverrideKey: String? = null

    @Volatile
    private var cachedRules: ParcelRules? = null

    @Volatile
    private var activeTrackingClient: ParcelTrackingClient? = null

    @Volatile
    private var activeTrackingRules: ParcelRules? = null

    // ------------------------------------------------------------------
    // 查询（Flow / 快照）
    // ------------------------------------------------------------------

    fun observeAll(): Flow<List<ParcelRecord>> =
        dao.observeAll().map { list -> list.map { it.toRecord() } }

    fun observePendingPickup(): Flow<List<ParcelRecord>> =
        dao.observePendingPickup().map { list -> list.map { it.toRecord() } }

    fun observeInTransit(): Flow<List<ParcelRecord>> =
        dao.observeInTransit().map { list -> list.map { it.toRecord() } }

    fun observePickedUp(): Flow<List<ParcelRecord>> =
        dao.observePickedUp().map { list -> list.map { it.toRecord() } }

    suspend fun getAll(): List<ParcelRecord> = dao.getAll().map { it.toRecord() }

    suspend fun getById(id: String): ParcelRecord? = dao.getById(id)?.toRecord()

    // ------------------------------------------------------------------
    // 入库：短信 / 通知 / 剪贴板 / 手动
    // ------------------------------------------------------------------

    /**
     * 解析一段短信 / 通知原文并入库。非取件文本返回空列表（不产生任何记录）。
     * 单条文本含多个取件码时返回多条记录（各自成卡，除非能通过单号 / 尾号合单）。
     */
    suspend fun ingestText(
        rawText: String,
        source: ParcelRawSource,
        at: Long = now()
    ): List<ParcelRecord> {
        val rules = currentRules()
        val normalizer = currentNormalizer(rules)
        val parser = ParcelTextParser(rules, normalizer)
        val notices = parser.parse(rawText)
        if (notices.isEmpty()) return emptyList()
        return notices.map { notice -> ingestNotice(notice, source, at, normalizer) }
    }

    /** 入库一条已解析的取件信息（供未来的通知监听 / 分享入口直接调用）。 */
    suspend fun ingestNotice(
        notice: ParsedParcelNotice,
        source: ParcelRawSource,
        at: Long = now()
    ): ParcelRecord {
        val rules = currentRules()
        return ingestNotice(notice, source, at, currentNormalizer(rules))
    }

    private suspend fun ingestNotice(
        notice: ParsedParcelNotice,
        source: ParcelRawSource,
        at: Long,
        normalizer: StationNormalizer
    ): ParcelRecord {
        val stationName = notice.stationName?.takeIf { it.isNotBlank() }
            ?: notice.stationRawName?.let { normalizer.normalize(it) }?.takeIf { it.isNotEmpty() }
        val ready = notice.isPickupReady || !notice.pickupCode.isNullOrBlank()
        val incoming = ParcelRecord(
            trackingNo = notice.trackingNo?.trim()?.uppercase()?.takeIf { it.isNotEmpty() },
            trackingTail4 = (notice.trackingTail4 ?: CarrierDetector.tail4Of(notice.trackingNo))
                ?.trim()?.uppercase()?.takeIf { it.isNotEmpty() },
            carrierCode = notice.carrierCode?.trim()?.uppercase()?.takeIf { it.isNotEmpty() },
            platform = notice.platform,
            pickupCode = notice.pickupCode?.trim()?.uppercase()?.takeIf { it.isNotEmpty() },
            stationName = stationName,
            stationRawName = notice.stationRawName?.trim()?.takeIf { it.isNotEmpty() },
            status = if (ready) ParcelStatus.READY_FOR_PICKUP else ParcelStatus.IN_TRANSIT,
            lastTrackSummary = null,
            lastTracks = emptyList(),
            lastSyncedAt = 0L,
            arrivedAt = if (ready) at else null,
            pickedUpAt = null,
            rawSource = source,
            phoneTail4 = notice.phoneTail4?.takeIf { it.isNotBlank() } ?: preferences.phoneTails.singleOrNull(),
            note = null,
            createdAt = at,
            updatedAt = at
        )
        return mergeAndPersist(incoming, at, normalizer)
    }

    /**
     * 手动添加单号（在途追踪）。同一单号重复添加会通过合单器合并，不产生重复卡片。
     * 关联的手机后 4 位：显式传入 > 唯一常用尾号；多个常用尾号时查单阶段逐个尝试。
     * 单号为空 / 过短返回 null。
     */
    suspend fun addManualTracking(
        trackingNo: String,
        carrierCode: String? = null,
        phoneTail4: String? = null,
        platform: ParcelPlatform = ParcelPlatform.OTHER,
        note: String? = null,
        at: Long = now()
    ): ParcelRecord? {
        val rules = currentRules()
        val detector = CarrierDetector(rules)
        val detection = detector.detect(trackingNo)
        val normalizedNo = detection.normalizedTrackingNo.ifBlank { trackingNo.trim().uppercase() }
        if (normalizedNo.length < 6) return null
        val carrier = carrierCode?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }
            ?: detection.carrierCode
            ?: detection.candidates.singleOrNull()
        val tail = CarrierDetector.normalizePhoneTail4(phoneTail4) ?: preferences.phoneTails.singleOrNull()
        val incoming = ParcelRecord(
            trackingNo = normalizedNo,
            trackingTail4 = CarrierDetector.tail4Of(normalizedNo),
            carrierCode = carrier,
            platform = platform,
            status = ParcelStatus.IN_TRANSIT,
            rawSource = ParcelRawSource.MANUAL,
            phoneTail4 = tail,
            note = note?.trim()?.takeIf { it.isNotEmpty() },
            createdAt = at,
            updatedAt = at
        )
        return mergeAndPersist(incoming, at, currentNormalizer(rules))
    }

    // ------------------------------------------------------------------
    // 查单同步
    // ------------------------------------------------------------------

    /**
     * 同步一条记录。
     *
     * - 不满足退避条件（且未 `force`）时直接返回当前记录，不发请求；
     * - 终态 / 待取默认不自动轮询；
     * - 查单失败静默降级：只推进 `lastSyncedAt`（用于冷却），返回 null；
     * - 查单成功：把轨迹状态与解析出的取件码 / 驿站写回（状态只前进不回退）。
     */
    suspend fun syncParcel(id: String, force: Boolean = false, at: Long = now()): ParcelRecord? {
        val entity = dao.getById(id) ?: return null
        val stored = entity.toRecord()
        // 历史版本可能已把快递100 蜜罐假轨迹落库：一旦命中，无论本轮能否刷新成功都先清掉，
        // 避免测试机 / 老用户记录里继续展示伪造的「小周」轨迹。
        val legacyFakeTracks = isHoneypotTracks(stored.lastTracks) ||
            isHoneypotTracks(listOfNotNull(stored.lastTrackSummary))
        val record = if (legacyFakeTracks) {
            stored.copy(lastTrackSummary = null, lastTracks = emptyList()).also {
                dao.upsert(it.toEntity())
            }
        } else {
            stored
        }
        if (!ParcelPollingPolicy.shouldPoll(record.status, record.lastSyncedAt, at, force)) return record
        val trackingNo = record.trackingNo?.trim()?.takeIf { it.isNotEmpty() } ?: return record
        val rules = currentRules()
        val normalizer = currentNormalizer(rules)
        val client = activeClient(rules)

        val tails = buildList {
            record.phoneTail4?.takeIf { it.isNotBlank() }?.let { add(it) }
            addAll(preferences.phoneTails)
        }.distinct()
        var snapshot: TrackingSnapshot? = null
        if (tails.isEmpty()) {
            snapshot = client.query(trackingNo, record.carrierCode, null)
        } else {
            for (tail in tails) {
                snapshot = client.query(trackingNo, record.carrierCode, tail)
                if (snapshot != null) break
            }
        }
        if (snapshot == null) {
            // 失败也记录同步时间：避免每轮巡检都对限流源重试。
            dao.upsert(record.copy(lastSyncedAt = at).toEntity())
            return null
        }

        val ready = snapshot.status.rank >= ParcelStatus.READY_FOR_PICKUP.rank
        val incoming = record.copy(
            trackingNo = snapshot.trackingNo,
            trackingTail4 = record.effectiveTrackingTail4() ?: CarrierDetector.tail4Of(snapshot.trackingNo),
            carrierCode = snapshot.carrierCode ?: record.carrierCode,
            platform = if (snapshot.platform != ParcelPlatform.OTHER) snapshot.platform else record.platform,
            pickupCode = snapshot.pickupCode?.trim()?.uppercase()?.takeIf { it.isNotEmpty() } ?: record.pickupCode,
            stationName = snapshot.stationName?.let { normalizer.normalize(it) }?.takeIf { it.isNotEmpty() }
                ?: record.stationName,
            status = snapshot.status,
            lastTrackSummary = snapshot.lastTrackSummary ?: record.lastTrackSummary,
            lastTracks = if (snapshot.lastTracks.isNotEmpty()) snapshot.lastTracks else record.lastTracks,
            lastSyncedAt = at,
            arrivedAt = if (ready) record.arrivedAt ?: at else record.arrivedAt,
            pickedUpAt = if (snapshot.status == ParcelStatus.PICKED_UP) {
                record.pickedUpAt ?: at
            } else {
                record.pickedUpAt
            },
            updatedAt = at
        )
        return when (val outcome = ParcelMerger(normalizer).merge(listOf(record), incoming, at)) {
            is ParcelMergeOutcome.Updated -> {
                dao.upsert(outcome.record.toEntity())
                outcome.record
            }
            is ParcelMergeOutcome.Inserted -> {
                dao.upsert(outcome.record.toEntity())
                outcome.record
            }
        }
    }

    /**
     * 巡检全部可自动轮询的记录（在途 / 派送且冷却已到）；`force = true` 时无视冷却与终态，
     * 用于用户手动「全部刷新」。返回本轮成功拿到轨迹的条数；失败静默跳过。
     */
    suspend fun refreshAll(force: Boolean = false, at: Long = now()): Int {
        var success = 0
        for (record in dao.getAll().map { it.toRecord() }) {
            if (record.trackingNo.isNullOrBlank()) continue
            if (!ParcelPollingPolicy.shouldPoll(record.status, record.lastSyncedAt, at, force)) continue
            if (syncParcel(record.id, force = force, at = at) != null) success += 1
        }
        return success
    }

    /** 下一条记录下一次允许自动轮询的时间戳；停止自动轮询时返回 null。 */
    fun nextAutoPollAt(record: ParcelRecord): Long? =
        ParcelPollingPolicy.nextAutoPollAt(record.status, record.lastSyncedAt)

    /** 公开 H5 兜底查单 URL（JSON 源被限流 / 弹验证码时前端内嵌查单页）。 */
    fun h5FallbackUrl(record: ParcelRecord): String =
        activeClient(currentRules()).fallbackH5Url(record.trackingNo.orEmpty(), record.carrierCode)

    /** 按源构造内嵌网页查单 URL（百度快递主源 / 快递 100 备选源）。 */
    fun webQueryUrl(record: ParcelRecord, source: ParcelWebSource): String =
        activeClient(currentRules()).webQueryUrl(
            source = source,
            trackingNo = record.trackingNo.orEmpty(),
            carrierCode = record.carrierCode
        )

    /**
     * 用内嵌网页提取出的真实轨迹回填一条运单（网页查单的「提取轨迹到卡片」）。
     *
     * - 只写用户当前这条运单；找不到记录 / 页面无有效轨迹返回 null；
     * - 命中取件码 / 驿站时状态可推进到 READY_FOR_PICKUP，但**绝不自动置为 PICKED_UP**；
     * - 已核销记录保持 PICKED_UP，同时仍可用最新网页轨迹刷新文案。
     */
    suspend fun applyWebTrackText(
        id: String,
        pageText: String,
        at: Long = now()
    ): ParcelWebTrackResult? {
        val record = dao.getById(id)?.toRecord() ?: return null
        val rules = currentRules()
        val result = runCatching {
            ParcelWebTrackExtractor.extract(pageText, rules)
        }.getOrNull() ?: return null
        val normalizer = currentNormalizer(rules)
        val promotedStatus = when {
            record.status == ParcelStatus.PICKED_UP -> ParcelStatus.PICKED_UP
            result.status.rank > record.status.rank -> result.status
            else -> record.status
        }
        val updated = record.copy(
            platform = if (result.platform != ParcelPlatform.OTHER) {
                result.platform
            } else {
                record.platform
            },
            pickupCode = result.pickupCode?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }
                ?: record.pickupCode,
            stationName = result.stationName?.let { normalizer.normalize(it) }
                ?.takeIf { it.isNotEmpty() } ?: record.stationName,
            status = promotedStatus,
            lastTrackSummary = result.lastTrackSummary,
            lastTracks = result.tracks,
            lastSyncedAt = at,
            arrivedAt = if (promotedStatus == ParcelStatus.READY_FOR_PICKUP) {
                record.arrivedAt ?: at
            } else {
                record.arrivedAt
            },
            updatedAt = at
        )
        dao.upsert(updated.toEntity())
        return result
    }

    // ------------------------------------------------------------------
    // 核销 / 删除
    // ------------------------------------------------------------------

    /** 单条核销为已取件；记录不存在返回 false。 */
    suspend fun markPickedUp(id: String, at: Long = now()): Boolean {
        val record = dao.getById(id)?.toRecord() ?: return false
        dao.upsert(
            record.copy(
                status = ParcelStatus.PICKED_UP,
                pickedUpAt = record.pickedUpAt ?: at,
                updatedAt = at
            ).toEntity()
        )
        return true
    }

    /** 批量按驿站核销：该驿站当前全部待取包裹标记为已取，返回影响行数。 */
    suspend fun markPickedUpByStation(stationName: String, at: Long = now()): Int {
        val normalized = currentNormalizer(currentRules()).normalize(stationName)
            .ifBlank { stationName.trim() }
        if (normalized.isEmpty()) return 0
        return dao.markPickedUpByStation(normalized, at)
    }

    /**
     * 手动补填 / 修正取件码（帮室友代取、短信只给了单号时使用）。
     *
     * 补码后状态推进到 `READY_FOR_PICKUP`；已核销记录保持已核销不回退。空码返回 null。
     */
    suspend fun setPickupCode(id: String, pickupCode: String, at: Long = now()): ParcelRecord? {
        val record = dao.getById(id)?.toRecord() ?: return null
        val code = pickupCode.trim().uppercase().takeIf { it.isNotEmpty() } ?: return null
        val updated = record.copy(
            pickupCode = code,
            status = if (record.status == ParcelStatus.PICKED_UP) {
                ParcelStatus.PICKED_UP
            } else {
                ParcelStatus.READY_FOR_PICKUP
            },
            arrivedAt = record.arrivedAt ?: at,
            updatedAt = at
        )
        dao.upsert(updated.toEntity())
        return updated
    }

    /**
     * 从「已取归档」恢复到待取（有取件码）或在途（无取件码），并清空核销时间。
     */
    suspend fun restoreFromPickedUp(id: String, at: Long = now()): ParcelRecord? {
        val record = dao.getById(id)?.toRecord() ?: return null
        val restored = record.copy(
            status = if (!record.pickupCode.isNullOrBlank()) {
                ParcelStatus.READY_FOR_PICKUP
            } else {
                ParcelStatus.IN_TRANSIT
            },
            pickedUpAt = null,
            updatedAt = at
        )
        dao.upsert(restored.toEntity())
        return restored
    }

    /** 当前待取快照（供实况胶囊 / 通知监听在后台同步使用）。 */
    suspend fun getPendingPickup(): List<ParcelRecord> =
        dao.getAll().map { it.toRecord() }.filter { it.status == ParcelStatus.READY_FOR_PICKUP }

    /** 清理全部已取归档。 */
    suspend fun clearPickedUp() {
        dao.clearPickedUp()
    }

    suspend fun delete(id: String) {
        dao.deleteById(id)
    }

    suspend fun clearAll() {
        dao.clear()
    }

    // ------------------------------------------------------------------
    // 内部辅助
    // ------------------------------------------------------------------

    private suspend fun mergeAndPersist(
        incoming: ParcelRecord,
        at: Long,
        normalizer: StationNormalizer
    ): ParcelRecord {
        val existing = candidatesFor(incoming, at)
        val outcome = ParcelMerger(normalizer).merge(existing, incoming, at)
        dao.upsert(outcome.record.toEntity())
        return outcome.record
    }

    /**
     * 按三级去重所需的三个入口取候选：
     * 完整单号 / 单号后 4 位 / 24h 内同取件码。都为空时由合并器直接作为新记录插入。
     */
    private suspend fun candidatesFor(incoming: ParcelRecord, at: Long): List<ParcelRecord> {
        val merged = LinkedHashMap<String, ParcelRecord>()
        incoming.trackingNo?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }?.let { no ->
            dao.findByTrackingNo(no).forEach { merged[it.id] = it.toRecord() }
        }
        incoming.effectiveTrackingTail4()?.let { tail ->
            dao.findByTrackingTail4(tail).forEach { merged[it.id] = it.toRecord() }
        }
        incoming.pickupCode?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }?.let { code ->
            dao.findByPickupCodeSince(code, at - ParcelMerger.DEFAULT_WINDOW_MILLIS)
                .forEach { merged[it.id] = it.toRecord() }
        }
        return merged.values.toList()
    }

    private fun currentNormalizer(rules: ParcelRules): StationNormalizer =
        StationNormalizer(rules.defaultStationAliases, preferences.stationAliases)

    /** 规则热更新后的查单客户端：规则实例变化时按新规则重建（复用底层 OkHttpClient）。 */
    private fun activeClient(rules: ParcelRules): ParcelTrackingClient {
        val cached = activeTrackingClient
        if (cached != null && activeTrackingRules === rules) return cached
        return trackingClient.withRules(rules).also {
            activeTrackingClient = it
            activeTrackingRules = rules
        }
    }

    /**
     * 当前生效规则：按用户覆盖文本缓存解析结果；覆盖文本变化立即重建，
     * 覆盖 JSON 损坏时规则加载器自动回退 assets 原件。
     */
    private fun currentRules(): ParcelRules {
        val overrideKey = preferences.rulesOverrideJson.orEmpty()
        val cached = cachedRules
        if (cached != null && cachedOverrideKey == overrideKey) return cached
        val loaded = rulesProvider()
        cachedRules = loaded
        cachedOverrideKey = overrideKey
        return loaded
    }
}
