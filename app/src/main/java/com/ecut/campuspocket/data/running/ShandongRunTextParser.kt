package com.ecut.campuspocket.data.running

import java.time.LocalDate
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 闪动校园界面文本的**纯函数**只读解析器。
 *
 * ## 真实界面布局兼容要点（已用 Redmi K40 闪动校园实测节点树校对）
 *
 * 1. **首页 (`RunIndexActivity`)**：
 *    - 学期头：`2026-2027第一学期` / `2026-2027 -1阳光健身跑` → `2026-2027-1`；
 *    - 跨 3 节点目标与进度：`目标` / `150` / `次`、`0次` / `/` / `150次`；
 *    - 数值在标签上方：`0.0` 在上、`有效里程 (km)` 在下；
 *    - 同行复合字段：`0.0km / 0次`。
 * 2. **学校规则页 (`RuleV3Activity`)**：
 *    - `目标总次数` → `150 次`；
 *    - `本学期跑步日期` → `2026/09/07-2027/01/10`（自动同步真实截止日）；
 *    - `配速要求` → `03'00"-10'00"`；
 *    - `跑步时段` → `周一至周日` + `06:00-22:00`；
 *    - `单次达标公里数` → `最低1.5km -- 最高10km`；
 *    - `每天跑步次数上限` → `3次`、`每周跑步次数上限` → `20次`；
 *    - **防误判**：规则页绝不产生 `completedCount` / `completedDistanceKm`，
 *      防止「每天跑步次数上限 3次」被误认成已完成 3 次。
 * 3. **隐私红线**：只提取跑步统计数字、规则与日期，不提取姓名、学号、手机号等个人信息。
 */
object ShandongRunTextParser {

    /** 从总览页提取的学期统计快照（缺失字段保持 null）。 */
    data class ParsedRunSummary(
        val semesterKey: String? = null,
        val completedCount: Int? = null,
        val targetCount: Int? = null,
        val completedDistanceKm: Double? = null,
        val targetDistanceKm: Double? = null
    ) {
        val hasProgress: Boolean
            get() = completedCount != null || completedDistanceKm != null

        val hasAnyField: Boolean
            get() = hasProgress || targetCount != null || targetDistanceKm != null
    }

    /** 从「学校规则」页提取的校方跑步规则。 */
    data class ParsedRunRule(
        val semesterKey: String? = null,
        val startDate: String? = null,
        val deadlineDate: String? = null,
        val targetCount: Int? = null,
        val targetDistanceKm: Double? = null,
        val minSingleDistanceKm: Double? = null,
        val maxSingleDistanceKm: Double? = null,
        val paceRequirement: String? = null,
        val runTimeWindow: String? = null,
        val dailyLimit: Int? = null,
        val weeklyLimit: Int? = null
    ) {
        val hasAnyField: Boolean
            get() = deadlineDate != null ||
                targetCount != null ||
                targetDistanceKm != null ||
                minSingleDistanceKm != null ||
                maxSingleDistanceKm != null ||
                !paceRequirement.isNullOrBlank() ||
                !runTimeWindow.isNullOrBlank() ||
                dailyLimit != null ||
                weeklyLimit != null
    }

    /** 从跑步记录列表页提取的单条有效记录。 */
    data class ParsedRunItem(
        val stableId: String,
        val date: String, // yyyy-MM-dd
        val distanceKm: Double,
        val durationMinutes: Int = 0,
        val note: String = ""
    )

    /** 一次屏幕解析的完整结果。 */
    data class ParseResult(
        val summary: ParsedRunSummary? = null,
        val rule: ParsedRunRule? = null,
        val items: List<ParsedRunItem> = emptyList()
    ) {
        val hasUsefulData: Boolean
            get() = (summary?.hasAnyField == true) ||
                (rule?.hasAnyField == true) ||
                items.isNotEmpty()
    }

    // -----------------------------------------------------------------------------------------
    // 关键词与正则
    // -----------------------------------------------------------------------------------------

    private val RULE_PAGE_MARKERS = listOf(
        "学校规则", "本页面所列规则均为校方规定", "跑步基础规则", "单次达标公里数", "本学期跑步日期"
    )

    private val LIMIT_OR_RULE_EXCLUSIONS = listOf(
        "上限", "下限", "每天", "每日", "每周", "单日", "单周", "最多", "最少", "最低", "最高",
        "单次", "每次", "配速", "步频", "目标总次数", "目标次数", "要求次数"
    )

    private val COUNT_KEYWORDS = listOf(
        "有效次数", "达标次数", "已完成次数", "完成次数", "累计次数",
        "跑步次数", "阳光跑次数", "有效跑次", "已跑次数", "本学期次数", "次数"
    )

    private val TARGET_COUNT_KEYWORDS = listOf(
        "目标总次数", "目标次数", "要求次数", "学期目标次数"
    )

    private val DISTANCE_KEYWORDS = listOf(
        "有效里程", "累计里程", "总里程", "已完成里程", "完成里程",
        "达标里程", "已跑里程", "阳光跑里程", "累计距离", "有效距离", "里程"
    )

    private val TARGET_DISTANCE_KEYWORDS = listOf(
        "目标总里程", "目标里程", "要求里程", "学期目标里程"
    )

    private val INVALID_ITEM_MARKERS = listOf(
        "无效", "未达标", "不达标", "异常", "作弊", "审核失败", "申诉中", "已取消"
    )

    private val SEMESTER_CN_REGEX = Regex("""(20\d{2})\s*[-–]\s*(20\d{2})(?:学年)?第([一二12])学期""")
    private val SEMESTER_NUM_REGEX = Regex("""(20\d{2})\s*[-–]\s*(20\d{2})\s*[-–]\s*([12])""")

    // 规则页日期区间：2026/09/07-2027/01/10 或 2026-09-07 至 2027-01-10
    private val DATE_RANGE_REGEX = Regex(
        """(20\d{2})[-/.年](\d{1,2})[-/.月](\d{1,2})日?\s*(?:[-~～—至到]+)\s*(20\d{2})[-/.年](\d{1,2})[-/.月](\d{1,2})日?"""
    )

    // 单次达标里程：最低1.5km -- 最高10km
    private val MIN_KM_REGEX = Regex("""最低\s*(\d{1,3}(?:\.\d{1,2})?)\s*(?:km|KM|Km|公里)""")
    private val MAX_KM_REGEX = Regex("""最高\s*(\d{1,3}(?:\.\d{1,2})?)\s*(?:km|KM|Km|公里)""")
    private val TIME_WINDOW_REGEX = Regex("""\d{1,2}:\d{2}\s*[-~～]\s*\d{1,2}:\d{2}""")

    private val KM_SLASH_COUNT_REGEX = Regex(
        """(\d{1,4}(?:\.\d{1,3})?)\s*(?:km|KM|Km|公里)\s*/\s*(\d{1,3})\s*次"""
    )

    private val RATIO_INT_REGEX = Regex("""(\d{1,3})\s*次?\s*/\s*(\d{1,3})\s*次?""")
    private val SINGLE_INT_COUNT_REGEX = Regex("""(?<![.\d/])(\d{1,3})\s*次(?![\d/])""")
    private val BARE_INT_REGEX = Regex("""^(\d{1,3})(?:\s*次)?$""")

    private val RATIO_KM_REGEX = Regex(
        """(\d{1,4}(?:\.\d{1,3})?)\s*(?:km|KM|Km|公里)?\s*/\s*(\d{1,4}(?:\.\d{1,3})?)\s*(?:km|KM|Km|公里)?"""
    )
    private val KM_VALUE_REGEX = Regex(
        """(?<![.\d/])(\d{1,4}(?:\.\d{1,3})?)\s*(?:km|KM|Km|公里)"""
    )
    private val BARE_DECIMAL_REGEX = Regex("""^(\d{1,4}(?:\.\d{1,3})?)$""")
    private val COUNT_TOKEN_REGEX = Regex("""^(\d{1,3})\s*次$""")
    private val KM_TOKEN_REGEX = Regex("""^(\d{1,4}(?:\.\d{1,3})?)\s*(?:km|KM|Km|公里)$""")

    private val FULL_DATE_REGEX = Regex(
        """(20\d{2})\s*[-/.年]\s*(\d{1,2})\s*[-/.月]\s*(\d{1,2})日?(?:\s+(\d{1,2}:\d{2})(?::\d{2})?)?"""
    )
    private val SHORT_DATE_REGEX = Regex(
        """(?<!\d)(\d{1,2})\s*(?:[-/.]|月)\s*(\d{1,2})日?(?:\s+(\d{1,2}:\d{2})(?::\d{2})?)?(?!\d)"""
    )
    private val CLOCK_ONLY_REGEX = Regex("""(?<!\d)([01]?\d|2[0-3]):([0-5]\d)(?::([0-5]\d))?(?!\d)""")
    private val DURATION_HMS_REGEX = Regex("""(?<!\d)(\d{1,2}):([0-5]\d):([0-5]\d)(?!\d)""")
    private val DURATION_MIN_REGEX = Regex("""(\d{1,3})\s*(?:分钟|min|分)""")

    // -----------------------------------------------------------------------------------------
    // 入口
    // -----------------------------------------------------------------------------------------

    fun parse(
        rawTexts: List<String>,
        today: LocalDate = LocalDate.now()
    ): ParseResult {
        if (rawTexts.isEmpty()) return ParseResult()

        val lines = flattenLines(rawTexts)
        if (lines.isEmpty()) return ParseResult()

        // 优先识别「学校规则」页：规则页只解析校方规则，绝不把每日/每周上限误判为已完成次数或跑步记录
        if (isRulePage(lines)) {
            val rule = parseSchoolRule(lines)
            return ParseResult(rule = rule?.takeIf { it.hasAnyField })
        }

        val summary = parseSummary(lines)
        val items = parseItems(lines, today)
        return ParseResult(
            summary = summary?.takeIf { it.hasAnyField },
            items = items
        )
    }

    internal fun flattenLines(rawTexts: List<String>): List<String> {
        val out = ArrayList<String>(rawTexts.size)
        for (raw in rawTexts) {
            if (raw.isBlank()) continue
            val split = raw.replace('\r', '\n').split('\n')
            for (part in split) {
                val cleaned = part.trim().replace(Regex("""\s+"""), " ")
                if (cleaned.isEmpty()) continue
                if (out.lastOrNull() != cleaned) {
                    out.add(cleaned)
                }
            }
        }
        return out
    }

    private fun isRulePage(lines: List<String>): Boolean {
        var hits = 0
        for (line in lines) {
            if (RULE_PAGE_MARKERS.any { line.contains(it) }) {
                hits++
                if (hits >= 2) return true
            }
        }
        // 仅命中强特征标题也认为是规则页（首页底部导航仅含「学校规则」1 词，不会被误判）
        return lines.any {
            it.contains("本页面所列规则均为校方规定") ||
                it.contains("跑步基础规则") ||
                it.contains("单次达标公里数") ||
                it.contains("本学期跑步日期")
        }
    }

    // -----------------------------------------------------------------------------------------
    // 学校规则页解析（RuleV3Activity）
    // -----------------------------------------------------------------------------------------

    private fun parseSchoolRule(lines: List<String>): ParsedRunRule? {
        var semesterKey: String? = null
        var startDate: String? = null
        var deadlineDate: String? = null
        var targetCount: Int? = null
        var targetDistanceKm: Double? = null
        var minSingleKm: Double? = null
        var maxSingleKm: Double? = null
        var paceRequirement: String? = null
        var runTimeWindow: String? = null
        var dailyLimit: Int? = null
        var weeklyLimit: Int? = null

        for (i in lines.indices) {
            val line = lines[i]
            val next = lines.getOrNull(i + 1).orEmpty()
            val next2 = lines.getOrNull(i + 2).orEmpty()

            if (semesterKey == null) {
                semesterKey = extractSemesterKey(line)
            }

            // 1. 目标总次数 / 目标总里程
            if (targetCount == null && containsAny(line, TARGET_COUNT_KEYWORDS)) {
                val v = extractSingleInt(line) ?: extractSingleInt(next) ?: extractBareInt(next)
                if (v != null && v in 1..CampusRunCalculator.MAX_TARGET_COUNT) {
                    targetCount = v
                }
            }
            if (targetDistanceKm == null && containsAny(line, TARGET_DISTANCE_KEYWORDS)) {
                val v = extractKm(line) ?: extractKm(next) ?: extractBareDecimal(next)
                if (v != null && v > 0.0 && v <= CampusRunCalculator.MAX_DISTANCE_KM) {
                    targetDistanceKm = v
                }
            }

            // 2. 本学期跑步日期：2026/09/07-2027/01/10
            if (deadlineDate == null && (line.contains("跑步日期") || line.contains("活动日期") || DATE_RANGE_REGEX.containsMatchIn(line))) {
                val candidate = if (DATE_RANGE_REGEX.containsMatchIn(line)) line else next
                DATE_RANGE_REGEX.find(candidate)?.let { m ->
                    val s = runCatching {
                        LocalDate.of(
                            m.groupValues[1].toInt(),
                            m.groupValues[2].toInt(),
                            m.groupValues[3].toInt()
                        )
                    }.getOrNull()
                    val e = runCatching {
                        LocalDate.of(
                            m.groupValues[4].toInt(),
                            m.groupValues[5].toInt(),
                            m.groupValues[6].toInt()
                        )
                    }.getOrNull()
                    if (s != null && e != null && !e.isBefore(s)) {
                        startDate = s.toString()
                        deadlineDate = e.toString()
                        if (semesterKey == null) {
                            semesterKey = CampusRunCalculator.semesterFor(s).key
                        }
                    }
                }
            }

            // 3. 配速要求：03'00"-10'00"
            if (paceRequirement == null && line.contains("配速要求")) {
                val value = line.substringAfter("配速要求").trim().ifBlank { next.trim() }
                if (value.isNotBlank() && !value.contains("规则")) {
                    paceRequirement = value
                }
            }

            // 4. 跑步时段：周一至周日 + 06:00-22:00
            if (runTimeWindow == null && line.contains("跑步时段")) {
                val parts = buildList {
                    if (next.isNotBlank() && !next.matches(Regex("""^\d+$"""))) add(next)
                    if (TIME_WINDOW_REGEX.containsMatchIn(next2)) add(next2)
                }
                if (parts.isNotEmpty()) {
                    runTimeWindow = parts.joinToString(" ")
                }
            }

            // 5. 单次达标公里数：最低1.5km -- 最高10km
            if (line.contains("单次达标") || MIN_KM_REGEX.containsMatchIn(line) || MAX_KM_REGEX.containsMatchIn(line)) {
                val targetLine = if (MIN_KM_REGEX.containsMatchIn(line) || MAX_KM_REGEX.containsMatchIn(line)) {
                    line
                } else {
                    next
                }
                if (minSingleKm == null) {
                    MIN_KM_REGEX.find(targetLine)?.groupValues?.get(1)?.toDoubleOrNull()?.let { v ->
                        if (v in 0.2..42.5) minSingleKm = v
                    }
                }
                if (maxSingleKm == null) {
                    MAX_KM_REGEX.find(targetLine)?.groupValues?.get(1)?.toDoubleOrNull()?.let { v ->
                        if (v in 0.2..100.0) maxSingleKm = v
                    }
                }
            }

            // 6. 每天 / 每周次数上限
            if (dailyLimit == null && (line.contains("每天") || line.contains("每日")) && line.contains("上限")) {
                val v = extractSingleInt(line) ?: extractSingleInt(next) ?: extractBareInt(next)
                if (v != null && v in 1..20) dailyLimit = v
            }
            if (weeklyLimit == null && line.contains("每周") && line.contains("上限")) {
                val v = extractSingleInt(line) ?: extractSingleInt(next) ?: extractBareInt(next)
                if (v != null && v in 1..100) weeklyLimit = v
            }
        }

        val rule = ParsedRunRule(
            semesterKey = semesterKey,
            startDate = startDate,
            deadlineDate = deadlineDate,
            targetCount = targetCount,
            targetDistanceKm = targetDistanceKm,
            minSingleDistanceKm = minSingleKm,
            maxSingleDistanceKm = maxSingleKm,
            paceRequirement = paceRequirement,
            runTimeWindow = runTimeWindow,
            dailyLimit = dailyLimit,
            weeklyLimit = weeklyLimit
        )
        return if (rule.hasAnyField) rule else null
    }

    // -----------------------------------------------------------------------------------------
    // 总览统计解析
    // -----------------------------------------------------------------------------------------

    private fun parseSummary(lines: List<String>): ParsedRunSummary? {
        var semesterKey: String? = null
        var completedCount: Int? = null
        var targetCount: Int? = null
        var completedDistanceKm: Double? = null
        var targetDistanceKm: Double? = null

        for (i in lines.indices) {
            val prev = lines.getOrNull(i - 1).orEmpty()
            val line = lines[i]
            val next = lines.getOrNull(i + 1).orEmpty()
            val next2 = lines.getOrNull(i + 2).orEmpty()

            if (semesterKey == null) {
                semesterKey = extractSemesterKey(line)
            }

            // A. 同行复合「里程 / 次数」（实测：`0.0km / 0次`）
            KM_SLASH_COUNT_REGEX.find(line)?.let { m ->
                val km = m.groupValues[1].toDoubleOrNull()
                val cnt = m.groupValues[2].toIntOrNull()
                if (km != null && km in 0.0..CampusRunCalculator.MAX_DISTANCE_KM && completedDistanceKm == null) {
                    completedDistanceKm = km
                }
                if (cnt != null && cnt in 0..CampusRunCalculator.MAX_TARGET_COUNT && completedCount == null) {
                    completedCount = cnt
                }
            }

            // B. 跨 3 节点「目标 + 数值 + 单位」（实测：`目标` / `150` / `次`）
            if (line == "目标" || line == "学期目标") {
                val unit = next2.trim().lowercase(Locale.ROOT)
                if (unit == "次") {
                    val v = extractBareInt(next)
                    if (v != null && v in 1..CampusRunCalculator.MAX_TARGET_COUNT && targetCount == null) {
                        targetCount = v
                    }
                } else if (unit == "km" || unit == "公里") {
                    val v = extractBareDecimal(next)
                    if (v != null && v > 0.0 && v <= CampusRunCalculator.MAX_DISTANCE_KM && targetDistanceKm == null) {
                        targetDistanceKm = v
                    }
                }
            }

            // C. 跨 3 节点「当前 / 目标」（实测：`0次` / `/` / `150次`）
            if (line == "/") {
                val leftCount = COUNT_TOKEN_REGEX.find(prev)?.groupValues?.get(1)?.toIntOrNull()
                val rightCount = COUNT_TOKEN_REGEX.find(next)?.groupValues?.get(1)?.toIntOrNull()
                if (leftCount != null && rightCount != null &&
                    leftCount in 0..CampusRunCalculator.MAX_TARGET_COUNT &&
                    rightCount in 1..CampusRunCalculator.MAX_TARGET_COUNT
                ) {
                    if (completedCount == null) completedCount = leftCount
                    if (targetCount == null) targetCount = rightCount
                }

                val leftKm = KM_TOKEN_REGEX.find(prev)?.groupValues?.get(1)?.toDoubleOrNull()
                val rightKm = KM_TOKEN_REGEX.find(next)?.groupValues?.get(1)?.toDoubleOrNull()
                if (leftKm != null && rightKm != null &&
                    leftKm in 0.0..CampusRunCalculator.MAX_DISTANCE_KM &&
                    rightKm > 0.0 &&
                    rightKm <= CampusRunCalculator.MAX_DISTANCE_KM
                ) {
                    if (completedDistanceKm == null) completedDistanceKm = leftKm
                    if (targetDistanceKm == null) targetDistanceKm = rightKm
                }
            }

            // 1. 单独的目标次数
            if (targetCount == null && containsAny(line, TARGET_COUNT_KEYWORDS)) {
                val extracted = extractSingleInt(line) ?: extractBareInt(next) ?: extractBareInt(prev)
                if (extracted != null && extracted in 1..CampusRunCalculator.MAX_TARGET_COUNT) {
                    targetCount = extracted
                }
            }

            // 2. 单独的目标里程
            if (targetDistanceKm == null && containsAny(line, TARGET_DISTANCE_KEYWORDS)) {
                val extracted = extractKm(line)
                    ?: extractKm(next)
                    ?: extractBareDecimal(next)
                    ?: extractKm(prev)
                    ?: extractBareDecimal(prev)
                if (extracted != null && extracted > 0.0 && extracted <= CampusRunCalculator.MAX_DISTANCE_KM) {
                    targetDistanceKm = extracted
                }
            }

            // 3. 已完成次数 / 次数比例（排除任何规则/上限文案）
            if (completedCount == null &&
                containsAny(line, COUNT_KEYWORDS) &&
                !containsAny(line, TARGET_COUNT_KEYWORDS) &&
                !containsAny(line, LIMIT_OR_RULE_EXCLUSIONS)
            ) {
                val ratio = extractIntRatio(line)
                    ?: extractIntRatio(next)
                    ?: if (next.isNotBlank() && next2.isNotBlank() && next.endsWith("/")) {
                        extractIntRatio("$next$next2")
                    } else null

                if (ratio != null &&
                    ratio.first in 0..CampusRunCalculator.MAX_TARGET_COUNT &&
                    ratio.second in 1..CampusRunCalculator.MAX_TARGET_COUNT
                ) {
                    completedCount = ratio.first
                    if (targetCount == null) targetCount = ratio.second
                } else {
                    val single = extractSingleInt(line)
                        ?: extractSingleInt(next)
                        ?: extractBareInt(next)
                        ?: extractSingleInt(prev)
                        ?: extractBareInt(prev)
                    if (single != null && single in 0..CampusRunCalculator.MAX_TARGET_COUNT) {
                        completedCount = single
                    }
                }
            }

            // 4. 累计里程 / 里程比例（支持大字在标签上方）
            if (completedDistanceKm == null &&
                containsAny(line, DISTANCE_KEYWORDS) &&
                !containsAny(line, TARGET_DISTANCE_KEYWORDS) &&
                !containsAny(line, LIMIT_OR_RULE_EXCLUSIONS)
            ) {
                val ratio = extractKmRatio(line) ?: extractKmRatio(next)
                if (ratio != null &&
                    ratio.first in 0.0..CampusRunCalculator.MAX_DISTANCE_KM &&
                    ratio.second > 0.0 &&
                    ratio.second <= CampusRunCalculator.MAX_DISTANCE_KM
                ) {
                    completedDistanceKm = ratio.first
                    if (targetDistanceKm == null) targetDistanceKm = ratio.second
                } else {
                    val km = extractKm(line)
                        ?: extractKm(prev)
                        ?: extractBareDecimal(prev)
                        ?: extractKm(next)
                        ?: extractBareDecimal(next)
                    if (km != null && km in 0.0..CampusRunCalculator.MAX_DISTANCE_KM) {
                        completedDistanceKm = km
                    }
                }
            }
        }

        val summary = ParsedRunSummary(
            semesterKey = semesterKey,
            completedCount = completedCount,
            targetCount = targetCount,
            completedDistanceKm = completedDistanceKm,
            targetDistanceKm = targetDistanceKm
        )
        return if (summary.hasAnyField) summary else null
    }

    private fun extractSemesterKey(line: String): String? {
        SEMESTER_CN_REGEX.find(line)?.let { m ->
            val y1 = m.groupValues[1].toIntOrNull() ?: return@let
            val y2 = m.groupValues[2].toIntOrNull() ?: return@let
            if (y2 != y1 + 1) return@let
            val term = when (m.groupValues[3]) {
                "一", "1" -> 1
                "二", "2" -> 2
                else -> return@let
            }
            return "$y1-$y2-$term"
        }
        SEMESTER_NUM_REGEX.find(line)?.let { m ->
            val y1 = m.groupValues[1].toIntOrNull() ?: return@let
            val y2 = m.groupValues[2].toIntOrNull() ?: return@let
            val term = m.groupValues[3].toIntOrNull() ?: return@let
            if (y2 == y1 + 1 && term in 1..2) {
                return "$y1-$y2-$term"
            }
        }
        return null
    }

    // -----------------------------------------------------------------------------------------
    // 单条跑步记录解析
    // -----------------------------------------------------------------------------------------

    private fun parseItems(lines: List<String>, today: LocalDate): List<ParsedRunItem> {
        val dateAnchors = mutableListOf<DateAnchor>()
        for (i in lines.indices) {
            val parsed = parseDateAnchor(lines[i], today) ?: continue
            dateAnchors.add(parsed.copy(lineIndex = i))
        }
        if (dateAnchors.isEmpty()) return emptyList()

        val dedup = LinkedHashMap<String, ParsedRunItem>()
        for (aIdx in dateAnchors.indices) {
            val anchor = dateAnchors[aIdx]
            val endExclusive = minOf(
                lines.size,
                dateAnchors.getOrNull(aIdx + 1)?.lineIndex ?: (anchor.lineIndex + 8),
                anchor.lineIndex + 8
            )
            val blockLines = lines.subList(anchor.lineIndex, endExclusive)
            val blockText = blockLines.joinToString(" ")

            if (INVALID_ITEM_MARKERS.any { blockText.contains(it) }) {
                continue
            }

            val anchorLine = lines[anchor.lineIndex]
            if (anchorLine.contains("截止") || anchorLine.contains("学期") || anchorLine.contains("计划")) {
                continue
            }

            val distance = extractSingleRunDistance(blockLines) ?: continue
            val clock = anchor.clock ?: extractClock(blockLines.drop(1))
            val durationMin = extractDurationMinutes(blockLines)
            val distCenti = (distance * 100.0).roundToInt()
            val clockKey = clock?.replace(":", "") ?: "day"
            val stableId = "shandong-${anchor.date}-$clockKey-$distCenti"

            val note = buildString {
                append("闪动校园读取")
                if (!clock.isNullOrBlank()) {
                    append(" · ")
                    append(clock)
                }
            }

            dedup[stableId] = ParsedRunItem(
                stableId = stableId,
                date = anchor.date.toString(),
                distanceKm = distance,
                durationMinutes = durationMin,
                note = note
            )
        }
        return dedup.values.toList()
    }

    private data class DateAnchor(
        val lineIndex: Int,
        val date: LocalDate,
        val clock: String?
    )

    private fun parseDateAnchor(line: String, today: LocalDate): DateAnchor? {
        if (DATE_RANGE_REGEX.containsMatchIn(line)) return null
        FULL_DATE_REGEX.find(line)?.let { m ->
            val y = m.groupValues[1].toIntOrNull() ?: return null
            val mo = m.groupValues[2].toIntOrNull() ?: return null
            val d = m.groupValues[3].toIntOrNull() ?: return null
            val date = runCatching { LocalDate.of(y, mo, d) }.getOrNull() ?: return null
            val clock = m.groupValues[4].takeIf { it.isNotBlank() }?.let(::normalizeClock)
            return DateAnchor(0, date, clock)
        }
        if (line.contains("/") && (line.contains("次") || line.contains("km", ignoreCase = true) || line.contains("公里"))) {
            return null
        }
        SHORT_DATE_REGEX.find(line)?.let { m ->
            val mo = m.groupValues[1].toIntOrNull() ?: return null
            val d = m.groupValues[2].toIntOrNull() ?: return null
            if (mo !in 1..12 || d !in 1..31) return null
            if (m.value.contains(".") && !line.contains("月") && !line.contains(":")) {
                return null
            }
            val inferredYear = if (mo > today.monthValue + 1) today.year - 1 else today.year
            val date = runCatching { LocalDate.of(inferredYear, mo, d) }.getOrNull() ?: return null
            val clock = m.groupValues[3].takeIf { it.isNotBlank() }?.let(::normalizeClock)
            return DateAnchor(0, date, clock)
        }
        return null
    }

    private fun extractSingleRunDistance(blockLines: List<String>): Double? {
        for (line in blockLines) {
            if (line.contains("/km", ignoreCase = true) || line.contains("配速")) continue
            if (KM_SLASH_COUNT_REGEX.containsMatchIn(line)) continue
            if (RATIO_KM_REGEX.containsMatchIn(line) && line.contains("/")) continue
            val m = KM_VALUE_REGEX.find(line) ?: continue
            val value = m.groupValues[1].toDoubleOrNull() ?: continue
            if (value in 0.2..42.5) {
                return value
            }
        }
        return null
    }

    private fun extractClock(lines: List<String>): String? {
        for (line in lines.take(2)) {
            if (line.contains("配速") || line.contains("用时") || line.contains("时长")) continue
            val m = CLOCK_ONLY_REGEX.find(line) ?: continue
            val hh = m.groupValues[1].toIntOrNull() ?: continue
            val mm = m.groupValues[2].toIntOrNull() ?: continue
            if (hh in 0..23 && mm in 0..59) {
                return String.format(Locale.US, "%02d:%02d", hh, mm)
            }
        }
        return null
    }

    private fun extractDurationMinutes(blockLines: List<String>): Int {
        for (line in blockLines) {
            if (line.contains("配速")) continue
            DURATION_HMS_REGEX.find(line)?.let { m ->
                val h = m.groupValues[1].toIntOrNull() ?: 0
                val min = m.groupValues[2].toIntOrNull() ?: 0
                val sec = m.groupValues[3].toIntOrNull() ?: 0
                val totalMin = h * 60 + min + if (sec >= 30) 1 else 0
                if (totalMin in 1..240) return totalMin
            }
            DURATION_MIN_REGEX.find(line)?.let { m ->
                val min = m.groupValues[1].toIntOrNull() ?: 0
                if (min in 1..240) return min
            }
        }
        return 0
    }

    // -----------------------------------------------------------------------------------------
    // 辅助提取
    // -----------------------------------------------------------------------------------------

    private fun containsAny(text: String, keywords: List<String>): Boolean =
        keywords.any { text.contains(it) }

    private fun extractIntRatio(line: String): Pair<Int, Int>? {
        if (KM_SLASH_COUNT_REGEX.containsMatchIn(line)) return null
        val m = RATIO_INT_REGEX.find(line) ?: return null
        val a = m.groupValues[1].toIntOrNull() ?: return null
        val b = m.groupValues[2].toIntOrNull() ?: return null
        return a to b
    }

    private fun extractSingleInt(line: String): Int? =
        SINGLE_INT_COUNT_REGEX.find(line)?.groupValues?.get(1)?.toIntOrNull()
            ?: Regex("""(?<![.\d/])(\d{1,3})(?![.\d/])""").find(line)?.groupValues?.get(1)?.toIntOrNull()

    private fun extractBareInt(line: String): Int? =
        BARE_INT_REGEX.find(line.trim())?.groupValues?.get(1)?.toIntOrNull()

    private fun extractKmRatio(line: String): Pair<Double, Double>? {
        if (!line.contains("/") || KM_SLASH_COUNT_REGEX.containsMatchIn(line)) return null
        val m = RATIO_KM_REGEX.find(line) ?: return null
        val a = m.groupValues[1].toDoubleOrNull() ?: return null
        val b = m.groupValues[2].toDoubleOrNull() ?: return null
        return a to b
    }

    private fun extractKm(line: String): Double? {
        if (line.contains("/km", ignoreCase = true) || line.contains("配速")) return null
        if (KM_SLASH_COUNT_REGEX.containsMatchIn(line)) return null
        return KM_VALUE_REGEX.find(line)?.groupValues?.get(1)?.toDoubleOrNull()
    }

    private fun extractBareDecimal(line: String): Double? =
        BARE_DECIMAL_REGEX.find(line.trim())?.groupValues?.get(1)?.toDoubleOrNull()

    private fun normalizeClock(raw: String): String {
        val parts = raw.split(":")
        val h = parts.getOrNull(0)?.toIntOrNull() ?: return raw
        val m = parts.getOrNull(1)?.toIntOrNull() ?: return raw
        return String.format(Locale.US, "%02d:%02d", h, m)
    }
}
