package com.ecut.campuspocket.data.running

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.util.UUID

/**
 * 校园跑卡片的完整可观察状态。
 *
 * @property goal 当前学期目标。
 * @property records 本机保存的全部记录（已按日期倒序；统计时再按学期过滤）。
 * @property remoteSourceName 已注入的只读数据源名称；`null` 表示尚未接入（当前默认）。
 * @property remoteAvailable 远端数据源当前是否可用（未注入时恒 false）。
 * @property syncing 是否正在做一次只读同步。
 * @property message 最近一次操作 / 同步的可读结果提示。
 * @property lastSyncedAt 最近一次只读同步成功的时间戳（毫秒）；0 表示从未同步。
 */
data class CampusRunState(
    val goal: CampusRunGoal,
    val records: List<CampusRunRecord> = emptyList(),
    val syncedSummary: CampusRunSyncedSummary? = null,
    val schoolRule: CampusRunSchoolRule? = null,
    val remoteSourceName: String? = null,
    val remoteAvailable: Boolean = false,
    val syncing: Boolean = false,
    val message: String? = null,
    val lastSyncedAt: Long = 0L
) {
    /** 便于 UI 直接拿当天的统计结果。 */
    fun stats(today: LocalDate = LocalDate.now()): CampusRunStats =
        CampusRunCalculator.calculate(goal, records, today, syncedSummary)
}

/**
 * 校园跑进度卡本地仓库。
 *
 * ## 为什么独立 SharedPreferences 而不是 Room
 *
 * 这是一份**与教务 / 电费等业务实体完全无关**的本地自记数据：
 * - 不进 Room 就不用改 schema 版本，不存在迁移失败把整个加密库拖下水的风险；
 * - JSON 单键存储，字段增删向前兼容（缺字段就当默认值）；
 * - 体量极小（一学期几十条），全量读写开销可忽略。
 *
 * ## 安全边界
 *
 * 本仓库**只增删改本机数据**。[syncFromRemote] 仅调用
 * [CampusRunRemoteSource] 的只读方法，App 内不存在任何提交 / 补跑 / 打卡写入第三方的能力。
 */
class CampusRunRepository(
    context: Context,
    /**
     * 只读远端数据源扩展口；预留闪动校园协议接入，默认未注入。
     *
     * 用 provider 而不是直接持有实例：将来在 `AppContainer` 里晚注入实现时，
     * 仓库下一次同步就会看到新实现，不需要重建仓库或重启进程。
     */
    private val remoteSourceProvider: () -> CampusRunRemoteSource? = { null },
    /** 时钟注入点，便于将来测试 / 调试；默认系统时间。 */
    private val now: () -> Long = { System.currentTimeMillis() }
) {

    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _state = MutableStateFlow(loadInitialState())
    val state: StateFlow<CampusRunState> = _state.asStateFlow()

    private fun loadInitialState(): CampusRunState {
        val today = LocalDate.now()
        val goal = readGoal() ?: CampusRunCalculator.defaultGoal(today)
        val records = readRecords()
        val syncedSummary = readSyncedSummary()
        val schoolRule = readSchoolRule()
        val injected = remoteSourceProvider()
        return CampusRunState(
            goal = goal,
            records = records,
            syncedSummary = syncedSummary,
            schoolRule = schoolRule,
            remoteSourceName = injected?.sourceName,
            remoteAvailable = injected != null,
            lastSyncedAt = prefs.getLong(KEY_LAST_SYNCED_AT, 0L)
        )
    }

    /** 当前注入的只读远端数据源（未接入时为 null）。 */
    val remoteSource: CampusRunRemoteSource?
        get() = remoteSourceProvider()

    // =====================================================================================
    // 目标
    // =====================================================================================

    /**
     * 更新本学期目标。
     *
     * 所有脏值都在这里夹紧一次，避免 UI 把「空输入 → 0 → 除零」带进统计层。
     */
    fun updateGoal(
        targetCount: Int,
        targetDistanceKm: Double,
        deadlineDate: String,
        defaultSingleDistanceKm: Double,
        semesterKey: String = _state.value.goal.semesterKey
    ) {
        val today = LocalDate.now()
        val normalizedKey = CampusRunCalculator.normalizeSemesterKey(semesterKey, today)
        val semester = CampusRunCalculator.semesterWindowOf(normalizedKey, today)
        val deadline = runCatching { LocalDate.parse(deadlineDate.trim()) }
            .getOrNull()
            ?.toString()
            ?: semester.endDate.toString()
        val goal = CampusRunGoal(
            semesterKey = semester.key,
            targetCount = targetCount.coerceIn(0, CampusRunCalculator.MAX_TARGET_COUNT),
            targetDistanceKm = CampusRunCalculator.sanitizeDistance(targetDistanceKm)
                .coerceIn(0.0, CampusRunCalculator.MAX_DISTANCE_KM),
            deadlineDate = deadline,
            defaultSingleDistanceKm = CampusRunCalculator.sanitizeDistance(defaultSingleDistanceKm)
                .coerceIn(0.0, CampusRunCalculator.MAX_DISTANCE_KM)
                .let { if (it <= 0.0) 2.0 else it }
        )
        writeGoal(goal)
        _state.value = _state.value.copy(goal = goal, message = "目标已保存")
    }

    // =====================================================================================
    // 记录
    // =====================================================================================

    /**
     * 手动 +1 打卡：按目标里的 [CampusRunGoal.defaultSingleDistanceKm] 记一笔今天的跑步。
     *
     * @return 新记录的 ID；写入失败返回 `null`（不会抛异常给 UI）。
     */
    fun addManualRun(
        distanceKm: Double? = null,
        date: String = LocalDate.now().toString(),
        durationMinutes: Int = 0,
        note: String = ""
    ): String? {
        val current = _state.value
        val resolvedDate = runCatching { LocalDate.parse(date.trim()) }.getOrNull()
            ?: LocalDate.now()
        val distance = CampusRunCalculator.sanitizeDistance(
            distanceKm ?: current.goal.defaultSingleDistanceKm
        ).coerceIn(0.0, CampusRunCalculator.MAX_DISTANCE_KM)
        val record = CampusRunRecord(
            id = "manual-${UUID.randomUUID()}",
            date = resolvedDate.toString(),
            distanceKm = distance,
            durationMinutes = durationMinutes.coerceAtLeast(0),
            source = CampusRunSource.MANUAL,
            note = note.trim(),
            semesterKey = CampusRunCalculator.semesterFor(resolvedDate).key,
            recordedAt = now()
        )
        val updated = CampusRunCalculator.mergeRecords(
            listOf(record) + current.records,
            emptyList()
        )
        writeRecords(updated)
        _state.value = current.copy(
            records = updated,
            message = "已记录 ${formatDistance(distance)} km 打卡"
        )
        return record.id
    }

    /** 删除单条误录记录；返回是否真的删掉了。 */
    fun deleteRecord(id: String): Boolean {
        val current = _state.value
        val updated = current.records.filterNot { it.id == id }
        if (updated.size == current.records.size) return false
        writeRecords(updated)
        _state.value = current.copy(records = updated, message = "已删除该条记录")
        return true
    }

    /**
     * 一键新学期重置：清空本赛季记录，并把目标换成新学期的默认目标
     * （保留用户自定义的次数 / 里程 / 单次默认里程）。
     */
    fun resetSemester(today: LocalDate = LocalDate.now()) {
        val current = _state.value
        val semesterKey = CampusRunCalculator.semesterFor(today).key
        val nextGoal = CampusRunCalculator.newSemesterGoal(current.goal, semesterKey, today)
        writeGoal(nextGoal)
        writeRecords(emptyList())
        prefs.edit()
            .remove(KEY_LAST_SYNCED_AT)
            .remove(KEY_SYNCED_SUMMARY)
            .remove(KEY_SCHOOL_RULE)
            .apply()
        val injected = remoteSourceProvider()
        _state.value = CampusRunState(
            goal = nextGoal,
            records = emptyList(),
            syncedSummary = null,
            schoolRule = null,
            remoteSourceName = injected?.sourceName,
            remoteAvailable = injected != null,
            lastSyncedAt = 0L,
            message = "已切换到 ${nextGoal.semesterKey}，记录已清空"
        )
    }

    // =====================================================================================
    // 只读同步
    // =====================================================================================

    /**
     * 从只读数据源同步本学期记录。
     *
     * 未注入 [CampusRunRemoteSource]（当前默认状态）时**安全返回提示**，不做任何网络动作；
     * 注入后也只调用 [CampusRunRemoteSource.fetchCurrentSemesterRecords]，
     * 合并时保留用户手动补录，绝不向第三方写回任何内容。
     *
     * @return 面向用户的提示文案。
     */
    suspend fun syncFromRemote(): String {
        val source = remoteSource
        val current = _state.value
        if (source == null) {
            val hint = "尚未接入只读数据源（闪动校园协议预留中）。当前数据全部来自本机手动打卡与补录。"
            _state.value = current.copy(
                remoteSourceName = null,
                remoteAvailable = false,
                message = hint
            )
            return hint
        }
        _state.value = current.copy(
            remoteSourceName = source.sourceName,
            remoteAvailable = true,
            syncing = true,
            message = "正在从${source.sourceName}只读同步…"
        )
        val available = runCatching { source.isAvailable() }.getOrDefault(false)
        if (!available) {
            val hint = "${source.sourceName}当前不可用（未登录 / 不在校园网）。已保留本机记录。"
            _state.value = _state.value.copy(
                remoteAvailable = false,
                syncing = false,
                message = hint
            )
            return hint
        }
        val result = runCatching {
            source.fetchCurrentSemesterRecords(_state.value.goal.semesterKey)
        }.getOrElse { Result.failure(it) }
        return result.fold(
            onSuccess = { remote ->
                val merged = CampusRunCalculator.mergeRecords(_state.value.records, remote)
                val added = merged.size - _state.value.records.size
                writeRecords(merged)
                val stamp = now()
                prefs.edit().putLong(KEY_LAST_SYNCED_AT, stamp).apply()
                val hint = when {
                    added > 0 -> "已只读同步 $added 条记录（手动补录已保留）"
                    remote.isEmpty() -> "${source.sourceName}暂无可同步记录"
                    else -> "记录已是最新（手工补录已保留）"
                }
                _state.value = _state.value.copy(
                    records = merged,
                    remoteSourceName = source.sourceName,
                    remoteAvailable = true,
                    syncing = false,
                    lastSyncedAt = stamp,
                    message = hint
                )
                hint
            },
            onFailure = { error ->
                val hint = "只读同步失败：${error.message ?: "未知错误"}。本机记录未受影响。"
                _state.value = _state.value.copy(
                    syncing = false,
                    message = hint
                )
                hint
            }
        )
    }

    /** 无障碍只读同步一次屏幕解析后的落库摘要。 */
    data class AccessibilitySyncOutcome(
        val changed: Boolean,
        val addedItems: Int,
        val updatedSummary: Boolean,
        val updatedGoal: Boolean,
        val updatedRule: Boolean = false,
        val toastSummary: String? = null
    )

    /**
     * 接收来自「闪动校园无障碍只读服务」的结构化解析结果并安全去重落库。
     *
     * 特性：
     * - 仅写入本机 SharedPreferences，不触发任何网络请求；
     * - 若页面包含明确学期标识（如 `2026-2027-1`），仅在匹配本学期时更新目标与总览，
     *   避免在闪动校园翻看历史学期时污染当前学期进度；
     * - 同 ID 单条记录按 [CampusRunCalculator.mergeRecords] 去重且保留用户手动记录；
     * - 无实际变化时不刷新状态、不刷屏提示。
     */
    @Synchronized
    fun applyShandongAccessibilityCapture(
        result: ShandongRunTextParser.ParseResult,
        today: LocalDate = LocalDate.now()
    ): AccessibilitySyncOutcome {
        if (!result.hasUsefulData) {
            return AccessibilitySyncOutcome(
                changed = false,
                addedItems = 0,
                updatedSummary = false,
                updatedGoal = false
            )
        }

        val current = _state.value
        val stamp = now()
        val currentSemesterKey = CampusRunCalculator.normalizeSemesterKey(current.goal.semesterKey, today)
        var nextGoal = current.goal
        var goalChanged = false

        val parsedSummary = result.summary
        val summaryMatchesSemester = parsedSummary?.semesterKey == null ||
            CampusRunCalculator.normalizeSemesterKey(parsedSummary.semesterKey, today) == currentSemesterKey

        if (parsedSummary != null && summaryMatchesSemester) {
            val newTargetCount = parsedSummary.targetCount
                ?.coerceIn(1, CampusRunCalculator.MAX_TARGET_COUNT)
            val newTargetKm = parsedSummary.targetDistanceKm
                ?.let { CampusRunCalculator.sanitizeDistance(it).coerceIn(0.0, CampusRunCalculator.MAX_DISTANCE_KM) }
                ?.takeIf { it > 0.0 }
            if (newTargetCount != null && newTargetCount != nextGoal.targetCount) {
                nextGoal = nextGoal.copy(targetCount = newTargetCount)
                goalChanged = true
            }
            if (newTargetKm != null && kotlin.math.abs(newTargetKm - nextGoal.targetDistanceKm) > 0.05) {
                nextGoal = nextGoal.copy(targetDistanceKm = newTargetKm)
                goalChanged = true
            }
        }

        // ---- 学校规则页（RuleV3Activity）同步：截止日期 / 单次最低里程 / 目标总次数 / 规则明细 ----
        var nextRule = current.schoolRule
        var ruleChanged = false
        val parsedRule = result.rule
        val ruleMatchesSemester = parsedRule?.semesterKey == null ||
            CampusRunCalculator.normalizeSemesterKey(parsedRule.semesterKey, today) == currentSemesterKey
        if (parsedRule != null && ruleMatchesSemester) {
            val prevRule = current.schoolRule
            val mergedRule = CampusRunSchoolRule(
                semesterKey = parsedRule.semesterKey ?: prevRule?.semesterKey ?: currentSemesterKey,
                startDate = parsedRule.startDate ?: prevRule?.startDate.orEmpty(),
                deadlineDate = parsedRule.deadlineDate ?: prevRule?.deadlineDate.orEmpty(),
                targetCount = parsedRule.targetCount ?: prevRule?.targetCount,
                targetDistanceKm = parsedRule.targetDistanceKm ?: prevRule?.targetDistanceKm,
                minSingleDistanceKm = parsedRule.minSingleDistanceKm ?: prevRule?.minSingleDistanceKm,
                maxSingleDistanceKm = parsedRule.maxSingleDistanceKm ?: prevRule?.maxSingleDistanceKm,
                paceRequirement = parsedRule.paceRequirement ?: prevRule?.paceRequirement.orEmpty(),
                runTimeWindow = parsedRule.runTimeWindow ?: prevRule?.runTimeWindow.orEmpty(),
                dailyLimit = parsedRule.dailyLimit ?: prevRule?.dailyLimit,
                weeklyLimit = parsedRule.weeklyLimit ?: prevRule?.weeklyLimit,
                syncedAt = stamp
            )
            if (prevRule == null || prevRule.copy(syncedAt = 0L) != mergedRule.copy(syncedAt = 0L)) {
                nextRule = mergedRule
                ruleChanged = true
            }
            if (mergedRule.deadlineDate.isNotBlank() && mergedRule.deadlineDate != nextGoal.deadlineDate) {
                nextGoal = nextGoal.copy(deadlineDate = mergedRule.deadlineDate)
                goalChanged = true
            }
            if (mergedRule.targetCount != null && mergedRule.targetCount != nextGoal.targetCount) {
                nextGoal = nextGoal.copy(targetCount = mergedRule.targetCount)
                goalChanged = true
            }
            // 若校方规则只考核「目标总次数」且目标里程仍为初始默认值 60.0，切为不卡里程（0.0），
            // 让进度条完全按校方次数考核推进；用户仍可在「目标」弹窗手动设置里程。
            if (mergedRule.targetCount != null &&
                mergedRule.targetDistanceKm == null &&
                kotlin.math.abs(nextGoal.targetDistanceKm - 60.0) < 0.01
            ) {
                nextGoal = nextGoal.copy(targetDistanceKm = 0.0)
                goalChanged = true
            }
            if (mergedRule.minSingleDistanceKm != null &&
                mergedRule.minSingleDistanceKm > 0.0 &&
                kotlin.math.abs(mergedRule.minSingleDistanceKm - nextGoal.defaultSingleDistanceKm) > 0.01
            ) {
                nextGoal = nextGoal.copy(defaultSingleDistanceKm = mergedRule.minSingleDistanceKm)
                goalChanged = true
            }
        }

        var nextSummary = current.syncedSummary
        var summaryChanged = false
        if (parsedSummary != null && summaryMatchesSemester && parsedSummary.hasProgress) {
            val prevForSemester = current.syncedSummary?.takeIf {
                CampusRunCalculator.normalizeSemesterKey(it.semesterKey, today) == currentSemesterKey
            }
            val mergedCount = parsedSummary.completedCount
                ?.coerceIn(0, CampusRunCalculator.MAX_TARGET_COUNT)
                ?: prevForSemester?.completedCount
            val mergedKm = parsedSummary.completedDistanceKm
                ?.let { CampusRunCalculator.sanitizeDistance(it).coerceIn(0.0, CampusRunCalculator.MAX_DISTANCE_KM) }
                ?: prevForSemester?.completedDistanceKm

            val candidate = CampusRunSyncedSummary(
                semesterKey = currentSemesterKey,
                completedCount = mergedCount,
                completedDistanceKm = mergedKm,
                syncedAt = stamp
            )
            if (prevForSemester == null ||
                prevForSemester.completedCount != candidate.completedCount ||
                (prevForSemester.completedDistanceKm ?: -1.0) != (candidate.completedDistanceKm ?: -1.0)
            ) {
                nextSummary = candidate
                summaryChanged = true
            }
        }

        val incomingRecords = result.items.mapNotNull { item ->
            val parsedDate = runCatching { LocalDate.parse(item.date) }.getOrNull() ?: return@mapNotNull null
            CampusRunRecord(
                id = item.stableId,
                date = parsedDate.toString(),
                distanceKm = CampusRunCalculator.sanitizeDistance(item.distanceKm)
                    .coerceIn(0.0, CampusRunCalculator.MAX_DISTANCE_KM),
                durationMinutes = item.durationMinutes.coerceAtLeast(0),
                source = CampusRunSource.REMOTE_SYNC,
                note = item.note,
                semesterKey = CampusRunCalculator.semesterFor(parsedDate).key,
                recordedAt = stamp
            )
        }
        val mergedRecords = if (incomingRecords.isNotEmpty()) {
            CampusRunCalculator.mergeRecords(current.records, incomingRecords)
        } else {
            current.records
        }
        val addedItems = (mergedRecords.size - current.records.size).coerceAtLeast(0)
        val recordsChanged = addedItems > 0

        val anythingChanged = goalChanged || summaryChanged || recordsChanged || ruleChanged
        if (!anythingChanged) {
            return AccessibilitySyncOutcome(
                changed = false,
                addedItems = 0,
                updatedSummary = false,
                updatedGoal = false,
                updatedRule = false
            )
        }

        if (goalChanged) writeGoal(nextGoal)
        if (recordsChanged) writeRecords(mergedRecords)
        if (summaryChanged && nextSummary != null) writeSyncedSummary(nextSummary)
        if (ruleChanged && nextRule != null) writeSchoolRule(nextRule)
        prefs.edit().putLong(KEY_LAST_SYNCED_AT, stamp).apply()

        val updatedStats = CampusRunCalculator.calculate(nextGoal, mergedRecords, today, nextSummary)
        val brief = if (ruleChanged && !summaryChanged && !recordsChanged) {
            buildList {
                if (nextGoal.deadlineDate.isNotBlank()) add("截止 ${nextGoal.deadlineDate}")
                nextRule?.minSingleDistanceKm?.let { add("最低 ${formatDistance(it)} km") }
                if (nextGoal.targetCount > 0) add("目标 ${nextGoal.targetCount} 次")
            }.joinToString(" · ")
        } else {
            "${updatedStats.completedCount}/${nextGoal.targetCount}次 · " +
                "${formatDistance(updatedStats.completedDistanceKm)} km"
        }
        val hintParts = buildList {
            if (addedItems > 0) add("新增 $addedItems 条记录")
            if (ruleChanged) add("同步学校规则")
            if (goalChanged) add("截止 ${nextGoal.deadlineDate} / 目标 ${nextGoal.targetCount} 次")
            if (summaryChanged) add("进度 ${updatedStats.completedCount}/${nextGoal.targetCount}次")
        }
        _state.value = current.copy(
            goal = nextGoal,
            records = mergedRecords,
            syncedSummary = nextSummary,
            schoolRule = nextRule,
            lastSyncedAt = stamp,
            message = "已从闪动校园只读同步：${hintParts.joinToString("，")}"
        )
        return AccessibilitySyncOutcome(
            changed = true,
            addedItems = addedItems,
            updatedSummary = summaryChanged,
            updatedGoal = goalChanged,
            updatedRule = ruleChanged,
            toastSummary = brief
        )
    }

    /** 清空提示文案（UI 展示后调用）。 */
    fun clearMessage() {
        _state.value = _state.value.copy(message = null)
    }

    // =====================================================================================
    // 持久化
    // =====================================================================================

    private fun readGoal(): CampusRunGoal? {
        val raw = prefs.getString(KEY_GOAL, null).orEmpty()
        if (raw.isBlank()) return null
        return runCatching {
            val json = JSONObject(raw)
            val key = json.optString("semesterKey").trim()
            val deadline = json.optString("deadlineDate").trim()
            if (key.isBlank() || deadline.isBlank()) return@runCatching null
            CampusRunGoal(
                semesterKey = key,
                targetCount = json.optInt("targetCount", 30)
                    .coerceIn(0, CampusRunCalculator.MAX_TARGET_COUNT),
                targetDistanceKm = CampusRunCalculator.sanitizeDistance(
                    json.optDouble("targetDistanceKm", 60.0)
                ).coerceIn(0.0, CampusRunCalculator.MAX_DISTANCE_KM),
                deadlineDate = deadline,
                defaultSingleDistanceKm = CampusRunCalculator.sanitizeDistance(
                    json.optDouble("defaultSingleDistanceKm", 2.0)
                ).coerceIn(0.0, CampusRunCalculator.MAX_DISTANCE_KM)
                    .let { if (it <= 0.0) 2.0 else it }
            )
        }.getOrNull()
    }

    private fun writeGoal(goal: CampusRunGoal) {
        val json = JSONObject().apply {
            put("semesterKey", goal.semesterKey)
            put("targetCount", goal.targetCount)
            put("targetDistanceKm", goal.targetDistanceKm)
            put("deadlineDate", goal.deadlineDate)
            put("defaultSingleDistanceKm", goal.defaultSingleDistanceKm)
        }
        prefs.edit().putString(KEY_GOAL, json.toString()).apply()
    }

    private fun readRecords(): List<CampusRunRecord> {
        val raw = prefs.getString(KEY_RECORDS, null).orEmpty()
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val id = o.optString("id").trim()
                    val date = o.optString("date").trim()
                    if (id.isBlank() || date.isBlank()) continue
                    if (runCatching { LocalDate.parse(date) }.getOrNull() == null) continue
                    add(
                        CampusRunRecord(
                            id = id,
                            date = date,
                            distanceKm = CampusRunCalculator.sanitizeDistance(
                                o.optDouble("distanceKm", 0.0)
                            ),
                            durationMinutes = o.optInt("durationMinutes", 0)
                                .coerceAtLeast(0),
                            source = runCatching {
                                CampusRunSource.valueOf(o.optString("source"))
                            }.getOrDefault(CampusRunSource.MANUAL),
                            note = o.optString("note").trim(),
                            semesterKey = o.optString("semesterKey").trim(),
                            recordedAt = o.optLong("recordedAt", 0L)
                        )
                    )
                }
            }.sortedWith(
                compareByDescending<CampusRunRecord> { it.date }
                    .thenByDescending { it.recordedAt }
            )
        }.getOrDefault(emptyList())
    }

    private fun writeRecords(records: List<CampusRunRecord>) {
        val arr = JSONArray()
        for (record in records) {
            arr.put(
                JSONObject().apply {
                    put("id", record.id)
                    put("date", record.date)
                    put("distanceKm", record.distanceKm)
                    put("durationMinutes", record.durationMinutes)
                    put("source", record.source.name)
                    put("note", record.note)
                    put("semesterKey", record.semesterKey)
                    put("recordedAt", record.recordedAt)
                }
            )
        }
        prefs.edit().putString(KEY_RECORDS, arr.toString()).apply()
    }

    private fun readSyncedSummary(): CampusRunSyncedSummary? {
        val raw = prefs.getString(KEY_SYNCED_SUMMARY, null).orEmpty()
        if (raw.isBlank()) return null
        return runCatching {
            val json = JSONObject(raw)
            val key = json.optString("semesterKey").trim()
            if (key.isBlank()) return@runCatching null
            CampusRunSyncedSummary(
                semesterKey = key,
                completedCount = if (json.has("completedCount") && !json.isNull("completedCount")) {
                    json.optInt("completedCount").coerceIn(0, CampusRunCalculator.MAX_TARGET_COUNT)
                } else null,
                completedDistanceKm = if (json.has("completedDistanceKm") && !json.isNull("completedDistanceKm")) {
                    CampusRunCalculator.sanitizeDistance(json.optDouble("completedDistanceKm"))
                        .coerceIn(0.0, CampusRunCalculator.MAX_DISTANCE_KM)
                } else null,
                syncedAt = json.optLong("syncedAt", 0L)
            )
        }.getOrNull()
    }

    private fun writeSyncedSummary(summary: CampusRunSyncedSummary) {
        val json = JSONObject().apply {
            put("semesterKey", summary.semesterKey)
            if (summary.completedCount != null) put("completedCount", summary.completedCount)
            if (summary.completedDistanceKm != null) put("completedDistanceKm", summary.completedDistanceKm)
            put("syncedAt", summary.syncedAt)
        }
        prefs.edit().putString(KEY_SYNCED_SUMMARY, json.toString()).apply()
    }

    private fun readSchoolRule(): CampusRunSchoolRule? {
        val raw = prefs.getString(KEY_SCHOOL_RULE, null).orEmpty()
        if (raw.isBlank()) return null
        return runCatching {
            val json = JSONObject(raw)
            CampusRunSchoolRule(
                semesterKey = json.optString("semesterKey").trim(),
                startDate = json.optString("startDate").trim(),
                deadlineDate = json.optString("deadlineDate").trim(),
                targetCount = if (json.has("targetCount") && !json.isNull("targetCount")) {
                    json.optInt("targetCount").coerceIn(1, CampusRunCalculator.MAX_TARGET_COUNT)
                } else null,
                targetDistanceKm = if (json.has("targetDistanceKm") && !json.isNull("targetDistanceKm")) {
                    CampusRunCalculator.sanitizeDistance(json.optDouble("targetDistanceKm"))
                        .takeIf { it > 0.0 }
                } else null,
                minSingleDistanceKm = if (json.has("minSingleDistanceKm") && !json.isNull("minSingleDistanceKm")) {
                    CampusRunCalculator.sanitizeDistance(json.optDouble("minSingleDistanceKm"))
                        .takeIf { it > 0.0 }
                } else null,
                maxSingleDistanceKm = if (json.has("maxSingleDistanceKm") && !json.isNull("maxSingleDistanceKm")) {
                    CampusRunCalculator.sanitizeDistance(json.optDouble("maxSingleDistanceKm"))
                        .takeIf { it > 0.0 }
                } else null,
                paceRequirement = json.optString("paceRequirement").trim(),
                runTimeWindow = json.optString("runTimeWindow").trim(),
                dailyLimit = if (json.has("dailyLimit") && !json.isNull("dailyLimit")) {
                    json.optInt("dailyLimit").takeIf { it > 0 }
                } else null,
                weeklyLimit = if (json.has("weeklyLimit") && !json.isNull("weeklyLimit")) {
                    json.optInt("weeklyLimit").takeIf { it > 0 }
                } else null,
                syncedAt = json.optLong("syncedAt", 0L)
            )
        }.getOrNull()
    }

    private fun writeSchoolRule(rule: CampusRunSchoolRule) {
        val json = JSONObject().apply {
            put("semesterKey", rule.semesterKey)
            put("startDate", rule.startDate)
            put("deadlineDate", rule.deadlineDate)
            if (rule.targetCount != null) put("targetCount", rule.targetCount)
            if (rule.targetDistanceKm != null) put("targetDistanceKm", rule.targetDistanceKm)
            if (rule.minSingleDistanceKm != null) put("minSingleDistanceKm", rule.minSingleDistanceKm)
            if (rule.maxSingleDistanceKm != null) put("maxSingleDistanceKm", rule.maxSingleDistanceKm)
            put("paceRequirement", rule.paceRequirement)
            put("runTimeWindow", rule.runTimeWindow)
            if (rule.dailyLimit != null) put("dailyLimit", rule.dailyLimit)
            if (rule.weeklyLimit != null) put("weeklyLimit", rule.weeklyLimit)
            put("syncedAt", rule.syncedAt)
        }
        prefs.edit().putString(KEY_SCHOOL_RULE, json.toString()).apply()
    }

    companion object {
        private const val PREFS_NAME = "campuspocket_campus_run"
        private const val KEY_GOAL = "goal_json_v1"
        private const val KEY_RECORDS = "records_json_v1"
        private const val KEY_SYNCED_SUMMARY = "synced_summary_json_v1"
        private const val KEY_SCHOOL_RULE = "school_rule_json_v1"
        private const val KEY_LAST_SYNCED_AT = "last_synced_at"

        /** 里程展示：去掉多余的小数尾巴（2.0 → 2，2.35 → 2.35）。 */
        fun formatDistance(km: Double): String {
            val safe = CampusRunCalculator.sanitizeDistance(km)
            return if (safe == safe.toLong().toDouble()) {
                safe.toLong().toString()
            } else {
                String.format(java.util.Locale.US, "%.2f", safe).trimEnd('0').trimEnd('.')
            }
        }
    }
}
