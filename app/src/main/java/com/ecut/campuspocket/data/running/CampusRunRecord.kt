package com.ecut.campuspocket.data.running

import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.ceil
import kotlin.math.max

/**
 * 一条校园跑（阳光跑 / 闪动校园）打卡记录的来源。
 *
 * 只区分「用户手动补录」与「从只读接口同步来的远端记录」两类：
 * 同步记录永远只是**原样搬运**，App 侧不产生任何写回第三方服务器的动作。
 */
enum class CampusRunSource {
    /** 用户在本机手动 +1 打卡或补录。 */
    MANUAL,

    /** 由 [CampusRunRemoteSource] 只读拉取到的记录。 */
    REMOTE_SYNC
}

/**
 * 单条校园跑记录。
 *
 * @property id 稳定唯一 ID（本地生成或远端返回的原始 ID），合并去重就按它判断。
 * @property date 跑步日期，`yyyy-MM-dd`。解析失败时该条不参与统计（不抛异常）。
 * @property distanceKm 本次里程（公里）。负数 / NaN / Infinity 会被统计层夹成 0。
 * @property durationMinutes 时长（分钟），手动补录可为 0；仅展示用，不参与达标判断。
 * @property source 记录来源，见 [CampusRunSource]。
 * @property note 备注，可为空。
 * @property semesterKey 所属学期键（`"2026-2027-1"` 形式）。留空表示「按日期落在学期起止范围内判断」，
 * 便于兼容后来才补学期标记的历史记录 / 远端数据。
 * @property recordedAt 记录写入时间戳（毫秒）；0 表示未知。
 */
data class CampusRunRecord(
    val id: String,
    val date: String, // yyyy-MM-dd
    val distanceKm: Double,
    val durationMinutes: Int = 0,
    val source: CampusRunSource = CampusRunSource.MANUAL,
    val note: String = "",
    val semesterKey: String = "",
    val recordedAt: Long = 0L
)

/**
 * 某一学期的校园跑目标。
 *
 * @property semesterKey 学期键（`"2026-2027-1"` 表示 2026–2027 学年第一学期）。
 * 统计只采纳属于该学期的记录，切到新学期后旧学期打卡不会混进来。
 * @property targetCount 目标次数；<= 0 表示**不卡次数**（只按里程判断）。
 * @property targetDistanceKm 目标里程（公里）；<= 0 表示**不卡里程**。
 * @property deadlineDate 截止日期 `yyyy-MM-dd`；解析失败时回退到学期窗口末日。
 * @property defaultSingleDistanceKm 一键 +1 / 补录未填里程时使用的单次默认里程。
 */
data class CampusRunGoal(
    val semesterKey: String,
    val targetCount: Int = 30,
    val targetDistanceKm: Double = 60.0,
    val deadlineDate: String, // yyyy-MM-dd
    val defaultSingleDistanceKm: Double = 2.0
)

/**
 * 一个学期的起止窗口。
 *
 * 秋季学期按 8 月 1 日 – 次年 1 月 31 日、春季学期按 2 月 1 日 – 7 月 31 日兜底。
 * 这里刻意取得比教务 20 个教学周更宽：寒假 / 暑假补跑、以及学校实际起止日前后浮动
 * 都不至于让「没带 semesterKey 的历史记录」被判成别的学期。
 */
data class CampusRunSemester(
    val key: String,
    val startDate: LocalDate,
    val endDate: LocalDate
)

/**
 * 通过闪动校园只读界面同步到的本学期总览快照。
 *
 * 用户仅打开闪动校园首页（看到累计次数 / 里程）而尚未翻阅完整历史列表时，
 * 统计层会用该快照与本地逐条记录取较大值，避免「首页显示 8 次、冻小梨仍显示 0 次」；
 * 翻看跑步记录页后逐条明细自动并入，且切换新学期时按 [semesterKey] 严格隔离。
 */
data class CampusRunSyncedSummary(
    val semesterKey: String,
    val completedCount: Int? = null,
    val completedDistanceKm: Double? = null,
    val syncedAt: Long = 0L
)

/**
 * 通过闪动校园「学校规则」页只读同步到的校方跑步规则。
 */
data class CampusRunSchoolRule(
    val semesterKey: String = "",
    val startDate: String = "",
    val deadlineDate: String = "",
    val targetCount: Int? = null,
    val targetDistanceKm: Double? = null,
    val minSingleDistanceKm: Double? = null,
    val maxSingleDistanceKm: Double? = null,
    val paceRequirement: String = "",
    val runTimeWindow: String = "",
    val dailyLimit: Int? = null,
    val weeklyLimit: Int? = null,
    val syncedAt: Long = 0L
)

/**
 * 一次统计结果（纯值对象，UI 直接读字段即可）。
 *
 * @property completedCount 本学期已完成次数。
 * @property remainingCount 还差多少次（已达标为 0，永不为负）。
 * @property completedDistanceKm 本学期累计里程。
 * @property remainingDistanceKm 还差多少公里（已达标为 0，永不为负）。
 * @property progressFraction 进度 0f..1f：次数与里程两个目标的**较小值**（谁更紧就反映谁）。
 * 已达标恒为 1f；某项不做要求时只看另一项；两项都不做要求时视为已完成。
 * @property daysUntilDeadline 距截止天数（负数表示已过期，0 表示今天截止）。
 * @property isGoalReached 是否达标：次数与里程（设有目标的那些）**同时**满足。
 * @property isOverdue 是否「已过截止日但还没达标」。
 * @property requiredRunsPerWeek 按期达标所需每周跑几趟；已达标 / 已过截止恒为 0。
 */
data class CampusRunStats(
    val completedCount: Int,
    val remainingCount: Int,
    val completedDistanceKm: Double,
    val remainingDistanceKm: Double,
    val progressFraction: Float,
    val daysUntilDeadline: Int,
    val isGoalReached: Boolean,
    val isOverdue: Boolean,
    val requiredRunsPerWeek: Int
)

/**
 * 只读远端数据源扩展口（预留给「闪动校园」）。
 *
 * ## 安全边界（不可协商）
 *
 * 这个接口**只允许出现只读方法**：读取当前学期跑步记录。
 * 拿到闪动校园协议后，只需要写一个实现类注入
 * [com.ecut.campuspocket.AppContainer.campusRunRemoteSource] 即可启用只读同步；
 * 本 App 不会、也不应该新增任何「自动打卡 / 代跑 / 提交成绩 / 写入第三方服务器」的能力。
 */
interface CampusRunRemoteSource {

    /** 数据源展示名（如「闪动校园」）。 */
    val sourceName: String

    /** 当前是否具备只读拉取条件（登录态 / 校园网 / 协议可用）。 */
    suspend fun isAvailable(): Boolean

    /** 只读拉取指定学期的跑步记录；失败用 [Result.failure] 返回，由上层提示。 */
    suspend fun fetchCurrentSemesterRecords(semesterKey: String): Result<List<CampusRunRecord>>
}

/**
 * 校园跑统计 / 学期隔离 / 记录合并的纯函数层。
 *
 * 全部函数都是无副作用的值计算：不读 SharedPreferences、不碰数据库、不发网络请求，
 * 因此可以在 JVM 单测里把边界情况（临近截止、已过截止、非法目标、跨学期、远合并）跑满。
 */
object CampusRunCalculator {

    /** 里程比较的浮点容差：2.0 + 2.0 + … 的累加误差不应把「刚好达标」判成未达标。 */
    private const val DISTANCE_EPSILON = 1e-6

    /** 学期键正则：`2026-2027-1` / `2026-2027-2`。 */
    private val SEMESTER_KEY_REGEX = Regex("(\\d{4})\\s*-\\s*(\\d{4})\\s*-\\s*([12])")

    /** 目标次数上限（脏值兜底，避免 UI 里输入一个天文数字把整个学期算爆）。 */
    const val MAX_TARGET_COUNT = 300

    /** 目标里程 / 单次里程上限（公里）。 */
    const val MAX_DISTANCE_KM = 5000.0

    /**
     * 给某个自然日归学期：8 月–次年 1 月算秋季（第一学期），2 月–7 月算春季（第二学期）。
     */
    fun semesterFor(date: LocalDate): CampusRunSemester {
        val month = date.monthValue
        return when {
            month >= 8 -> autumnWindow(date.year)
            month <= 1 -> autumnWindow(date.year - 1)
            else -> springWindow(date.year)
        }
    }

    /**
     * 由学期键反推学期起止窗口；键无法解析时回退到 [fallbackDate] 所在学期。
     *
     * 这一步是「记录没带 semesterKey 时按学期起止范围判断」的依据。
     */
    fun semesterWindowOf(
        semesterKey: String,
        fallbackDate: LocalDate = LocalDate.now()
    ): CampusRunSemester {
        val match = SEMESTER_KEY_REGEX.find(semesterKey.trim())
        if (match != null) {
            val firstYear = match.groupValues[1].toIntOrNull()
            val secondYear = match.groupValues[2].toIntOrNull()
            val term = match.groupValues[3].toIntOrNull()
            if (firstYear != null && secondYear != null && term != null && secondYear == firstYear + 1) {
                return if (term == 1) {
                    CampusRunSemester(
                        key = "$firstYear-$secondYear-1",
                        startDate = LocalDate.of(firstYear, 8, 1),
                        endDate = LocalDate.of(secondYear, 1, 31)
                    )
                } else {
                    CampusRunSemester(
                        key = "$firstYear-$secondYear-2",
                        startDate = LocalDate.of(secondYear, 2, 1),
                        endDate = LocalDate.of(secondYear, 7, 31)
                    )
                }
            }
        }
        return semesterFor(fallbackDate)
    }

    /** 把学期键归一成 `2026-2027-1` 形式；不可解析时原样返回（去空白）。 */
    fun normalizeSemesterKey(
        semesterKey: String,
        fallbackDate: LocalDate = LocalDate.now()
    ): String {
        val trimmed = semesterKey.trim()
        if (trimmed.isEmpty()) return semesterFor(fallbackDate).key
        val match = SEMESTER_KEY_REGEX.find(trimmed) ?: return trimmed
        val firstYear = match.groupValues[1].toIntOrNull() ?: return trimmed
        val secondYear = match.groupValues[2].toIntOrNull() ?: return trimmed
        val term = match.groupValues[3].toIntOrNull() ?: return trimmed
        if (secondYear != firstYear + 1) return trimmed
        return "$firstYear-$secondYear-$term"
    }

    /** 当前日期所在学期的默认目标（截止日取学期窗口末日，用户可再改）。 */
    fun defaultGoal(today: LocalDate = LocalDate.now()): CampusRunGoal {
        val semester = semesterFor(today)
        return CampusRunGoal(
            semesterKey = semester.key,
            deadlineDate = semester.endDate.toString()
        )
    }

    /**
     * 新学期默认目标生成：保留用户自定义的目标次数 / 目标里程 / 单次默认里程，
     * 但学期键与截止日必须换成新学期，避免新学期第一天就显示「已过期」。
     */
    fun newSemesterGoal(
        previous: CampusRunGoal?,
        semesterKey: String,
        fallbackDate: LocalDate = LocalDate.now()
    ): CampusRunGoal {
        val semester = semesterWindowOf(semesterKey, fallbackDate)
        val base = previous ?: CampusRunGoal(
            semesterKey = semester.key,
            deadlineDate = semester.endDate.toString()
        )
        return CampusRunGoal(
            semesterKey = semester.key,
            targetCount = base.targetCount.coerceIn(0, MAX_TARGET_COUNT),
            targetDistanceKm = sanitizeDistance(base.targetDistanceKm).coerceIn(0.0, MAX_DISTANCE_KM),
            deadlineDate = semester.endDate.toString(),
            defaultSingleDistanceKm = sanitizeDistance(base.defaultSingleDistanceKm)
                .coerceIn(0.0, MAX_DISTANCE_KM)
                .let { if (it <= 0.0) 2.0 else it }
        )
    }

    /**
     * 核心统计。
     *
     * 关键防坑点（每一条都有对应单测）：
     * - 只统计属于 [CampusRunGoal.semesterKey] 的记录；切学期后旧记录不混入；
     * - 目标次数 / 里程为 0 或负数表示「不卡这一项」，且绝不参与除法；
     * - 距截止不足 1 周（0..6 天，含今天截止）时按 `weeksLeft = 1.0` 计算，
     *   不会出现 `remaining / (1/7)` 这种把「每周要跑几次」放大 7 倍的荒谬结果；
     * - 已过截止日时 [CampusRunStats.requiredRunsPerWeek] 直接为 0，不产出负数 / Infinity / NaN。
     */
    fun calculate(
        goal: CampusRunGoal,
        records: List<CampusRunRecord>,
        today: LocalDate,
        syncedSummary: CampusRunSyncedSummary? = null
    ): CampusRunStats {
        val semester = semesterWindowOf(goal.semesterKey, today)
        val currentKey = normalizeSemesterKey(goal.semesterKey, today)
        val inSemester = records.filter { belongsToSemester(it, currentKey, semester) }

        val activeSummary = syncedSummary?.takeIf {
            normalizeSemesterKey(it.semesterKey, today) == currentKey
        }
        val summaryCount = activeSummary?.completedCount?.coerceIn(0, MAX_TARGET_COUNT) ?: 0
        val summaryDistance = activeSummary?.completedDistanceKm?.let {
            sanitizeDistance(it).coerceIn(0.0, MAX_DISTANCE_KM)
        } ?: 0.0

        val completedCount = max(inSemester.size, summaryCount)
        val completedDistanceKm = max(
            inSemester.sumOf { sanitizeDistance(it.distanceKm) },
            summaryDistance
        )

        val targetCount = goal.targetCount.coerceIn(0, MAX_TARGET_COUNT)
        val targetDistanceKm = sanitizeDistance(goal.targetDistanceKm).coerceIn(0.0, MAX_DISTANCE_KM)

        val deadline = runCatching { LocalDate.parse(goal.deadlineDate.trim()) }.getOrNull()
            ?: semester.endDate
        val daysUntilDeadline = ChronoUnit.DAYS.between(today, deadline).toInt()

        val remainingCount = (targetCount - completedCount).coerceAtLeast(0)
        val remainingDistanceKm = (targetDistanceKm - completedDistanceKm)
            .coerceAtLeast(0.0)
            .coerceAtMost(targetDistanceKm)

        val countSatisfied = targetCount <= 0 || completedCount >= targetCount
        val distanceSatisfied = targetDistanceKm <= 0.0 ||
            completedDistanceKm + DISTANCE_EPSILON >= targetDistanceKm
        val isGoalReached = countSatisfied && distanceSatisfied
        val isOverdue = !isGoalReached && daysUntilDeadline < 0

        val progressFraction = when {
            isGoalReached -> 1f
            else -> {
                val countFraction = if (targetCount > 0) {
                    completedCount.toFloat() / targetCount.toFloat()
                } else {
                    1f
                }
                val distanceFraction = if (targetDistanceKm > 0.0) {
                    (completedDistanceKm / targetDistanceKm).toFloat()
                } else {
                    1f
                }
                minOf(countFraction, distanceFraction).coerceIn(0f, 1f)
            }
        }

        val requiredRunsPerWeek = when {
            remainingCount == 0 -> 0
            daysUntilDeadline < 0 -> 0
            else -> {
                // 不足 1 周（含今天截止）时把可用周数按 1 周算：
                // 直接 `remaining / (days/7)` 会在 days = 1 时变成 7 倍，UI 上荒谬。
                val weeksLeft = max(1.0, daysUntilDeadline / 7.0)
                ceil(remainingCount / weeksLeft)
                    .toInt()
                    .coerceIn(0, remainingCount)
            }
        }

        return CampusRunStats(
            completedCount = completedCount,
            remainingCount = remainingCount,
            completedDistanceKm = completedDistanceKm,
            remainingDistanceKm = remainingDistanceKm,
            progressFraction = progressFraction,
            daysUntilDeadline = daysUntilDeadline,
            isGoalReached = isGoalReached,
            isOverdue = isOverdue,
            requiredRunsPerWeek = requiredRunsPerWeek
        )
    }

    /**
     * 合并本地记录与远端记录（供 `syncFromRemote` 使用）。
     *
     * 规则：
     * - 按 [CampusRunRecord.id] 去重，空 id 的远端记录直接丢弃（无法去重就是脏数据）；
     * - 同 id 时**本地手动补录优先**：手动记录是用户的原始输入，不能被远端覆盖掉；
     * - 同 id 的两条远端记录保留 [CampusRunRecord.recordedAt] 更新的一条；
     * - 结果按日期倒序（同日期按 recordedAt 倒序），UI 直接展示最近的在前。
     */
    fun mergeRecords(
        local: List<CampusRunRecord>,
        remote: List<CampusRunRecord>
    ): List<CampusRunRecord> {
        val merged = LinkedHashMap<String, CampusRunRecord>()
        for (record in local) {
            if (record.id.isBlank()) continue
            merged[record.id] = record
        }
        for (record in remote) {
            if (record.id.isBlank()) continue
            val existing = merged[record.id]
            if (existing != null && existing.source == CampusRunSource.MANUAL) {
                // 用户本地补录绝不丢失：远端同 id 记录直接让位。
                continue
            }
            val incoming = if (record.source != CampusRunSource.REMOTE_SYNC) {
                record.copy(source = CampusRunSource.REMOTE_SYNC)
            } else {
                record
            }
            if (existing == null || incoming.recordedAt >= existing.recordedAt) {
                merged[record.id] = incoming
            }
        }
        return merged.values.sortedWith(
            compareByDescending<CampusRunRecord> { it.date.trim() }
                .thenByDescending { it.recordedAt }
                .thenBy { it.id }
        )
    }

    /** 单条记录是否属于给定学期（先看 semesterKey，留空时再看日期是否落在学期窗口内）。 */
    fun belongsToSemester(
        record: CampusRunRecord,
        normalizedSemesterKey: String,
        semester: CampusRunSemester
    ): Boolean {
        val recordKey = record.semesterKey.trim()
        if (recordKey.isNotEmpty()) {
            return normalizeSemesterKey(recordKey, semester.endDate) == normalizedSemesterKey
        }
        val date = runCatching { LocalDate.parse(record.date.trim()) }.getOrNull() ?: return false
        return !date.isBefore(semester.startDate) && !date.isAfter(semester.endDate)
    }

    /** 里程脏值兜底：负数 / NaN / Infinity 一律归 0，保证统计可加、可比较。 */
    fun sanitizeDistance(raw: Double): Double =
        if (raw.isNaN() || raw.isInfinite() || raw < 0.0) 0.0 else raw

    private fun autumnWindow(startYear: Int) = CampusRunSemester(
        key = "$startYear-${startYear + 1}-1",
        startDate = LocalDate.of(startYear, 8, 1),
        endDate = LocalDate.of(startYear + 1, 1, 31)
    )

    private fun springWindow(year: Int) = CampusRunSemester(
        key = "${year - 1}-$year-2",
        startDate = LocalDate.of(year, 2, 1),
        endDate = LocalDate.of(year, 7, 31)
    )
}
