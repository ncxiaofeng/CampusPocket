package com.ecut.campuspocket.data.parcel

import java.time.LocalDate
import java.util.Locale

/**
 * 从内嵌网页（百度快递 / 快递 100 H5）的纯文本中提取真实物流轨迹的纯函数结果。
 *
 * 只包含从页面里「看得见」的时间戳 + 轨迹行，不包含任何广告 / 导航词。
 */
data class ParcelWebTrackResult(
    /** 按时间倒序排列的展示行，格式为 `时间 + 空格 + 轨迹正文`。 */
    val tracks: List<String>,
    /** 最新一条轨迹正文（不含时间），直接回填 `lastTrackSummary`。 */
    val lastTrackSummary: String,
    val pickupCode: String?,
    val stationName: String?,
    /** 仅可能为 IN_TRANSIT / OUT_FOR_DELIVERY / READY_FOR_PICKUP，绝不产生 PICKED_UP。 */
    val status: ParcelStatus,
    val platform: ParcelPlatform
)

/**
 * 内嵌网页查单的轨迹提取器（纯函数，无 Android / 网络依赖）。
 *
 * 处理 `document.body.innerText` 这类页面文本：
 * - 识别 `2026-12-23 14:20 ...`、`2026/12/23 14:20:33 ...`、`12-23 14:20 ...`、
 *   `12月23日 14:20`、`2026年12月23日 14:20`、`今天 / 昨天 / 前天 14:20` 等时间格式；
 * - 兼容移动端常见排版：时间 + 正文同行、正文 + 时间同行、时间在上正文在下、
 *   正文在上时间在下，以及时间与正文之间夹短状态词（如 `运输中`）；
 * - 兼容「最新进展：2026-12-23 18:46:58 正文…」这种带中文前缀、正文跨行续写的卡片；
 * - 严格过滤广告 / 导航词、查无结果文案，以及快递 100 蜜罐
 *   `000-0000-0001` / `揽收员：小周`；
 * - 返回按时间倒序的轨迹，并识别取件码 / 驿站以推进到 READY_FOR_PICKUP；
 *   **查单结果绝不自动置为 PICKED_UP**（核销归档权始终归用户）。
 *
 * [referenceDate] 默认今天，用于换算 `今天 / 昨天 / 前天` 相对日期，便于单测确定性验证。
 * [rules] 可选：传入时复用 [ParcelTextParser] 做更精确的取件码 / 驿站 / 平台识别；
 * 不传时退化为内置正则与关键词，保证纯函数可直接调用。
 */
object ParcelWebTrackExtractor {

    fun extract(
        pageText: String,
        rules: ParcelRules? = null,
        referenceDate: LocalDate = LocalDate.now()
    ): ParcelWebTrackResult? {
        val text = pageText.replace("\r\n", "\n").replace('\r', '\n')
        if (text.isBlank()) return null

        val lines = text.split('\n')
            .map { normalizeLine(it) }
            .filter { it.isNotEmpty() }
        if (lines.isEmpty()) return null

        val candidates = mutableListOf<Candidate>()
        var pendingDate: String? = null
        var pendingTimestamp: String? = null
        var pendingStatusLabel: String? = null
        var pendingProgress = false
        var lastBodyLine: String? = null
        var continuationIndex = -1

        fun nextBodyCandidateIndex(index: Int): Int? {
            val direct = lines.getOrNull(index + 1) ?: return null
            if (isBodyLineCandidate(direct)) return index + 1
            // 「时间 → 短状态词 → 正文」：状态词不是正文，继续看下一行。
            if (isStatusLabelOnly(direct)) {
                val after = lines.getOrNull(index + 2) ?: return null
                if (isBodyLineCandidate(after)) return index + 2
            }
            return null
        }

        /** 独立时间戳行：下方没有新正文时，才把上方候选正文与它配对。 */
        fun shouldPairBodyAbove(index: Int): Boolean {
            val below = nextBodyCandidateIndex(index) ?: return true
            if (below == index + 1) {
                // 「正文 → 时间 → 正文 → 时间」的连续排版：下方正文属于下一条时间。
                val after = lines.getOrNull(below + 1)
                if (after != null && isStandaloneTimestampLine(after)) return true
            }
            return false
        }

        fun processStandaloneTimestamp(rawTimestamp: String, index: Int) {
            pendingDate = null
            pendingProgress = false
            val priorBody = lastBodyLine
            if (priorBody != null && shouldPairBodyAbove(index)) {
                addCandidate(candidates, rawTimestamp, priorBody, referenceDate)
                lastBodyLine = null
                pendingTimestamp = null
                pendingStatusLabel = null
                continuationIndex = -1
            } else {
                if (priorBody != null && nextBodyCandidateIndex(index) != null) {
                    // 上方正文没有配给当前时间，避免后续再被错误消费。
                    lastBodyLine = null
                }
                pendingTimestamp = rawTimestamp
                pendingStatusLabel = null
                continuationIndex = -1
            }
        }

        for ((index, line) in lines.withIndex()) {
            // 带「最新进展：」前缀的正文可能跨行续写；先处理续行，再判断是否是新条目。
            if (continuationIndex >= 0) {
                if (isContinuationLine(line)) {
                    val existing = candidates[continuationIndex]
                    val merged = cleanContext("${existing.context} $line")
                    if (merged.isNotEmpty() && merged != existing.context) {
                        candidates[continuationIndex] = existing.copy(context = merged)
                    }
                    continue
                }
                continuationIndex = -1
            }

            val progress = parseProgressLine(line)
            if (progress != null) {
                pendingDate = null
                pendingTimestamp = null
                pendingStatusLabel = null
                pendingProgress = false
                lastBodyLine = null
                continuationIndex = -1
                val rawTimestamp = progress.second
                val (label, body) = splitStatusLabel(progress.third)
                if (body.isEmpty()) {
                    // 「最新进展：时间」后正文另起一行。
                    pendingTimestamp = rawTimestamp
                    pendingStatusLabel = label
                    pendingProgress = true
                } else {
                    val addedIndex = addCandidate(
                        candidates,
                        rawTimestamp,
                        combineStatusLabel(label, body),
                        referenceDate
                    )
                    if (addedIndex >= 0) continuationIndex = addedIndex
                }
                continue
            }

            if (isMetadataLine(line)) {
                pendingDate = null
                pendingTimestamp = null
                pendingStatusLabel = null
                pendingProgress = false
                lastBodyLine = null
                continuationIndex = -1
                continue
            }

            if (isNoiseLine(line) || isHoneypotLine(line)) {
                pendingDate = null
                pendingTimestamp = null
                pendingStatusLabel = null
                pendingProgress = false
                lastBodyLine = null
                continuationIndex = -1
                continue
            }

            val leading = parseTimestampLine(line)
            if (leading != null) {
                val rawTimestamp = leading.first
                val remainder = leading.second.trim()
                pendingDate = null
                pendingProgress = false
                if (remainder.isNotEmpty()) {
                    pendingTimestamp = null
                    pendingStatusLabel = null
                    lastBodyLine = null
                    continuationIndex = -1
                    val (label, body) = splitStatusLabel(remainder)
                    if (body.isEmpty()) {
                        // 「12-23 14:20 运输中」：时间与正文之间夹状态标签，继续等正文。
                        pendingTimestamp = rawTimestamp
                        pendingStatusLabel = label
                    } else {
                        addCandidate(
                            candidates,
                            rawTimestamp,
                            combineStatusLabel(label, body),
                            referenceDate
                        )
                    }
                } else {
                    processStandaloneTimestamp(rawTimestamp, index)
                }
                continue
            }

            // 日期单独一行，时间戳可能在下一行（快递 100 H5 常见排版）。
            val dateOnly = matchDateOnly(line)
            if (dateOnly != null) {
                pendingDate = dateOnly
                pendingTimestamp = null
                pendingStatusLabel = null
                pendingProgress = false
                continuationIndex = -1
                continue
            }

            val timeOnly = matchTimeOnly(line)
            if (timeOnly != null) {
                val date = pendingDate
                pendingDate = null
                if (date != null) {
                    processStandaloneTimestamp("$date $timeOnly", index)
                }
                continue
            }

            // 「日期行 + 时间 正文」：时间与正文同行。
            val leadingTime = parseLeadingTimeLine(line)
            if (leadingTime != null && pendingDate != null && leadingTime.second.isNotBlank()) {
                val rawTimestamp = "${pendingDate} ${leadingTime.first}"
                pendingDate = null
                pendingTimestamp = null
                pendingStatusLabel = null
                pendingProgress = false
                lastBodyLine = null
                continuationIndex = -1
                val (label, body) = splitStatusLabel(leadingTime.second)
                if (body.isNotEmpty()) {
                    addCandidate(
                        candidates,
                        rawTimestamp,
                        combineStatusLabel(label, body),
                        referenceDate
                    )
                }
                continue
            }

            // 「正文 + 时间」同一行，时间在末尾。
            val trailing = parseTrailingTimestampLine(line)
            if (trailing != null) {
                pendingDate = null
                pendingTimestamp = null
                pendingStatusLabel = null
                pendingProgress = false
                lastBodyLine = null
                continuationIndex = -1
                val (label, body) = splitStatusLabel(trailing.first)
                if (body.isNotEmpty()) {
                    addCandidate(
                        candidates,
                        trailing.second,
                        combineStatusLabel(label, body),
                        referenceDate
                    )
                }
                continue
            }

            // 正文行：优先接在单独的时间戳之后。
            val pending = pendingTimestamp
            if (pending != null) {
                val (label, body) = splitStatusLabel(line)
                if (body.isEmpty()) {
                    if (label != null) pendingStatusLabel = label
                    continue
                }
                val effectiveLabel = pendingStatusLabel ?: label
                val addedIndex = addCandidate(
                    candidates,
                    pending,
                    combineStatusLabel(effectiveLabel, body),
                    referenceDate
                )
                val wasProgress = pendingProgress
                pendingTimestamp = null
                pendingStatusLabel = null
                pendingProgress = false
                pendingDate = null
                lastBodyLine = null
                continuationIndex = if (wasProgress && addedIndex >= 0) addedIndex else -1
                continue
            }

            // 没有可配对的时间戳：记为「正文在上、时间在下」的候选正文行。
            val (label, body) = splitStatusLabel(line)
            if (body.isEmpty()) continue
            val candidateBody = combineStatusLabel(label, body)
            if (hasLogisticsFeatures(candidateBody)) {
                lastBodyLine = candidateBody
            }
        }

        if (candidates.isEmpty()) return null

        // 短格式（无年份）沿用页面里出现的年份；相对日期已由 referenceDate 换算。
        val explicitYear = candidates.firstNotNullOfOrNull { it.year }
        val sorted = candidates
            .map { candidate ->
                val year = candidate.year ?: explicitYear ?: referenceDate.year
                candidate to (year * 10000000000L + candidate.month * 100000000L +
                    candidate.day * 1000000L + candidate.hour * 10000L +
                    candidate.minute * 100L + candidate.second)
            }
            .sortedByDescending { it.second }
            .map { it.first }
            .distinctBy { it.time to it.context }

        val displayTracks = sorted
            .map { "${it.time} ${it.context}" }
            .take(ParcelMerger.MAX_TRACKS)
        if (displayTracks.isEmpty()) return null

        val latestContext = sorted.first().context
        val contexts = sorted.map { it.context }
        val combined = contexts.joinToString("\n")

        val parsed = rules?.let { activeRules ->
            runCatching { ParcelTextParser(activeRules).parse(combined) }.getOrNull().orEmpty()
        }.orEmpty()
        val pickupNotice = parsed.firstOrNull { !it.pickupCode.isNullOrBlank() }
            ?: parsed.firstOrNull { !it.stationName.isNullOrBlank() }

        val pickupCode = pickupNotice?.pickupCode?.trim()?.takeIf { it.isNotEmpty() }
            ?: extractPickupCode(combined)
        val stationName = pickupNotice?.stationName?.trim()?.takeIf { it.isNotEmpty() }
            ?: pickupNotice?.stationRawName?.trim()?.takeIf { it.isNotEmpty() }
            ?: extractStationName(combined)

        val pickupInbound = pickupCode != null || stationName != null ||
            ParcelTrackingClient.PICKUP_INBOUND_KEYWORDS.any { latestContext.contains(it) }
        val outForDelivery = ParcelTrackingClient.DELIVERY_KEYWORDS.any { latestContext.contains(it) }
        val status = when {
            pickupInbound -> ParcelStatus.READY_FOR_PICKUP
            outForDelivery -> ParcelStatus.OUT_FOR_DELIVERY
            else -> ParcelStatus.IN_TRANSIT
        }

        val platform = pickupNotice?.platform?.takeIf { it != ParcelPlatform.OTHER }
            ?: guessPlatform(combined)

        return ParcelWebTrackResult(
            tracks = displayTracks,
            lastTrackSummary = latestContext,
            pickupCode = pickupCode,
            stationName = stationName,
            status = status,
            platform = platform
        )
    }

    // ------------------------------------------------------------------
    // 行解析
    // ------------------------------------------------------------------

    private data class Candidate(
        val time: String,
        val context: String,
        val year: Int?,
        val month: Int,
        val day: Int,
        val hour: Int,
        val minute: Int,
        val second: Int
    )

    private fun addCandidate(
        target: MutableList<Candidate>,
        timestamp: String,
        context: String,
        referenceDate: LocalDate
    ): Int {
        val cleaned = cleanContext(context)
        if (cleaned.isEmpty() || isNoiseLine(cleaned) || isHoneypotLine(cleaned)) return -1
        val parts = parseTimestampParts(timestamp, referenceDate) ?: return -1
        target += Candidate(
            time = parts.display,
            context = cleaned,
            year = parts.year,
            month = parts.month,
            day = parts.day,
            hour = parts.hour,
            minute = parts.minute,
            second = parts.second
        )
        return target.lastIndex
    }

    private fun normalizeLine(raw: String): String = raw
        .replace('\u00A0', ' ')
        .replace('\t', ' ')
        .replace(Regex("[ ]{2,}"), " ")
        .trim()
        .trimStart('•', '·', '●', '○', '◆', '◇', '-', '–', '—', '|', '｜')
        .trim()

    private fun cleanContext(raw: String): String = raw
        .replace(Regex("^[\\s:：\\-–—|｜·•]+"), "")
        .replace(Regex("[\\s]+"), " ")
        .trim()

    /** 同一行里的时间戳 + 正文。返回 (时间戳, 剩余正文)。 */
    private fun parseTimestampLine(line: String): Pair<String, String>? {
        LEADING_TIMESTAMP_LINE.matchEntire(line)?.let { match ->
            return normalizeTimestamp(match.groupValues[1]) to match.groupValues[2]
        }
        return null
    }

    /** 「最新进展：2026-12-23 18:46:58 正文」返回 (前缀, 时间戳, 正文)。 */
    private fun parseProgressLine(line: String): Triple<String, String, String>? {
        PROGRESS_TIMESTAMP_LINE.matchEntire(line)?.let { match ->
            return Triple(
                match.groupValues[1],
                normalizeTimestamp(match.groupValues[2]),
                match.groupValues[3]
            )
        }
        return null
    }

    /** 「正文 + 时间」同一行且时间在末尾。返回 (正文, 时间戳)。 */
    private fun parseTrailingTimestampLine(line: String): Pair<String, String>? {
        TRAILING_TIMESTAMP_LINE.matchEntire(line)?.let { match ->
            return match.groupValues[1] to normalizeTimestamp(match.groupValues[2])
        }
        return null
    }

    /** 「时间 + 正文」同一行（日期在上一行时需要先补日期）。返回 (时间, 剩余正文)。 */
    private fun parseLeadingTimeLine(line: String): Pair<String, String>? {
        LEADING_TIME_LINE.matchEntire(line)?.let { match ->
            return normalizeTimestamp(match.groupValues[1]) to match.groupValues[2]
        }
        return null
    }

    private fun normalizeTimestamp(raw: String): String = raw
        .replace(Regex("\\s+"), " ")
        .trim()

    private fun matchDateOnly(line: String): String? =
        (FULL_DATE_ONLY.matchEntire(line) ?: SHORT_DATE_ONLY.matchEntire(line))
            ?.groupValues?.getOrNull(1)

    private fun matchTimeOnly(line: String): String? =
        TIME_ONLY.matchEntire(line)?.groupValues?.getOrNull(1)

    private data class TimestampParts(
        val display: String,
        val year: Int?,
        val month: Int,
        val day: Int,
        val hour: Int,
        val minute: Int,
        val second: Int
    )

    private fun parseTimestampParts(timestamp: String, referenceDate: LocalDate): TimestampParts? {
        val raw = normalizeTimestamp(timestamp)
        FULL_TIMESTAMP_PREFIX.matchEntire(raw)?.let { match ->
            val year = match.groupValues[1].toIntOrNull() ?: return null
            val month = match.groupValues[2].toIntOrNull() ?: return null
            val day = match.groupValues[3].toIntOrNull() ?: return null
            val date = runCatching { LocalDate.of(year, month, day) }.getOrNull() ?: return null
            return TimestampParts(
                display = raw,
                year = date.year,
                month = date.monthValue,
                day = date.dayOfMonth,
                hour = match.groupValues[4].toIntOrNull() ?: return null,
                minute = match.groupValues[5].toIntOrNull() ?: return null,
                second = match.groupValues[6].toIntOrNull() ?: 0
            )
        }
        RELATIVE_TIMESTAMP_PREFIX.matchEntire(raw)?.let { match ->
            val date = when (match.groupValues[1]) {
                "今天" -> referenceDate
                "昨天" -> referenceDate.minusDays(1)
                "前天" -> referenceDate.minusDays(2)
                else -> return null
            }
            return TimestampParts(
                display = raw,
                year = date.year,
                month = date.monthValue,
                day = date.dayOfMonth,
                hour = match.groupValues[2].toIntOrNull() ?: return null,
                minute = match.groupValues[3].toIntOrNull() ?: return null,
                second = match.groupValues[4].toIntOrNull() ?: 0
            )
        }
        CHINESE_SHORT_TIMESTAMP_PREFIX.matchEntire(raw)?.let { match ->
            val month = match.groupValues[1].toIntOrNull() ?: return null
            val day = match.groupValues[2].toIntOrNull() ?: return null
            if (month !in 1..12 || day !in 1..31) return null
            return TimestampParts(
                display = raw,
                year = null,
                month = month,
                day = day,
                hour = match.groupValues[3].toIntOrNull() ?: return null,
                minute = match.groupValues[4].toIntOrNull() ?: return null,
                second = match.groupValues[5].toIntOrNull() ?: 0
            )
        }
        SHORT_TIMESTAMP_PREFIX.matchEntire(raw)?.let { match ->
            val month = match.groupValues[1].toIntOrNull() ?: return null
            val day = match.groupValues[2].toIntOrNull() ?: return null
            if (month !in 1..12 || day !in 1..31) return null
            return TimestampParts(
                display = raw,
                year = null,
                month = month,
                day = day,
                hour = match.groupValues[3].toIntOrNull() ?: return null,
                minute = match.groupValues[4].toIntOrNull() ?: return null,
                second = match.groupValues[5].toIntOrNull() ?: 0
            )
        }
        return null
    }

    // ------------------------------------------------------------------
    // 状态词 / 正文候选 / 续行判断
    // ------------------------------------------------------------------

    private val STATUS_LABELS: List<String> = listOf(
        "运输中", "派送中", "派件中", "已揽收", "已发货", "已签收", "待取件", "在途"
    )

    private fun splitStatusLabel(text: String): Pair<String?, String> {
        val trimmed = cleanContext(text)
        for (label in STATUS_LABELS) {
            if (trimmed == label) return label to ""
            if (trimmed.startsWith(label)) {
                val restRaw = trimmed.substring(label.length)
                if (restRaw.isNotEmpty() && isStatusSeparator(restRaw[0])) {
                    val rest = cleanContext(restRaw)
                    if (rest.isNotEmpty()) return label to rest
                }
            }
        }
        return null to trimmed
    }

    private fun isStatusSeparator(ch: Char): Boolean =
        ch == ' ' || ch == '\t' || ch == ':' || ch == '：' || ch == '-' || ch == '–' ||
            ch == '—' || ch == '|' || ch == '｜'

    private fun combineStatusLabel(label: String?, body: String): String {
        val cleanedBody = cleanContext(body)
        if (label == null || cleanedBody.isEmpty()) return cleanedBody
        return "[$label] $cleanedBody"
    }

    private fun isStatusLabelOnly(line: String): Boolean {
        val (label, body) = splitStatusLabel(line)
        return label != null && body.isEmpty()
    }

    private val LOGISTICS_FEATURE_MARKERS: List<String> = listOf(
        "快件", "包裹", "快递", "物流", "签收", "派送", "派件", "揽收", "揽件",
        "发出", "到达", "中转", "驿站", "代收", "取件", "运输", "已到", "离开",
        "发往", "投递", "妥投", "入库", "装车", "卸车", "清关", "报关", "航班",
        "营业点", "分拨", "网点", "快递柜", "丰巢", "待取", "自提", "派送员",
        "快递员", "收件", "寄件", "退回", "拒收", "签收人", "发货", "集包",
        "服务点", "正在"
    )

    private fun hasLogisticsFeatures(line: String): Boolean {
        val compact = line.replace(Regex("\\s+"), "")
        if (compact.startsWith("【")) return true
        return LOGISTICS_FEATURE_MARKERS.any { compact.contains(it) }
    }

    private fun isBodyLineCandidate(line: String): Boolean {
        if (parseProgressLine(line) != null) return false
        if (isMetadataLine(line) || isNoiseLine(line) || isHoneypotLine(line)) return false
        if (isStatusLabelOnly(line)) return false
        if (parseTimestampLine(line) != null) return false
        if (parseTrailingTimestampLine(line) != null) return false
        if (matchDateOnly(line) != null || matchTimeOnly(line) != null) return false
        if (parseLeadingTimeLine(line) != null) return false
        return hasLogisticsFeatures(line)
    }

    private fun isStandaloneTimestampLine(line: String): Boolean {
        val parsed = parseTimestampLine(line) ?: return false
        return parsed.second.isBlank()
    }

    private fun isContinuationLine(line: String): Boolean {
        if (isMetadataLine(line) || isNoiseLine(line) || isHoneypotLine(line)) return false
        if (isStatusLabelOnly(line)) return false
        if (parseProgressLine(line) != null) return false
        if (parseTimestampLine(line) != null) return false
        if (parseTrailingTimestampLine(line) != null) return false
        if (matchDateOnly(line) != null || matchTimeOnly(line) != null) return false
        if (parseLeadingTimeLine(line) != null) return false
        return true
    }

    // ------------------------------------------------------------------
    // 元信息 / 广告 / 导航 / 蜜罐过滤
    // ------------------------------------------------------------------

    private val METADATA_PREFIXES: List<String> = listOf(
        "发件时间", "进展更新于", "物流更新于", "更新时间", "快递单号", "运单号",
        "订单编号", "订单号", "本服务由", "官方", "服务由"
    )

    private val UI_CONTROL_LINES: Set<String> = setOf(
        "展开全部", "收起", "查看全部", "复制", "分享", "返回", "关闭"
    )

    private fun isMetadataLine(line: String): Boolean {
        val compact = line.replace(Regex("\\s+"), "")
        if (compact in UI_CONTROL_LINES) return true
        return METADATA_PREFIXES.any { compact.startsWith(it) }
    }

    /**
     * 广告与导航词。只挑绝对不会出现在真实物流轨迹里的短语，避免误伤
     * 「驿站」「派送」「签收」等正常轨迹。
     */
    private val NOISE_MARKERS: List<String> = listOf(
        "下载APP", "下载app", "下载客户端", "立即下载", "打开APP", "打开app",
        "百度APP", "百度app", "去百度", "百度一下", "相关搜索", "相关推荐",
        "热门推荐", "广告", "推广", "立即查询", "免费查询", "查快递", "快递查询",
        "网点查询", "价格查询", "寄快递", "预约寄件", "我的订单", "我的包裹",
        "快递100", "快递 100", "首页", "登录", "注册", "客服", "帮助中心",
        "隐私政策", "用户协议", "关于我们", "网站地图", "查看更多", "返回顶部",
        "扫一扫", "全部分类", "搜索结果", "百度快递", "更多工具", "地图",
        "手机百度", "百度首页", "百度热搜", "百度百科", "友情链接", "商务合作"
    )

    private val NO_RESULT_MARKERS: List<String> = listOf(
        "查无结果", "暂无物流信息", "暂无轨迹", "无此单号", "暂无信息", "没有找到"
    )

    private val HONEYPOT_MARKERS: List<String> = listOf(
        "000-0000-0001", "揽收员：小周", "揽收员:小周"
    )

    private fun isNoiseLine(line: String): Boolean {
        val compact = line.replace(Regex("\\s+"), "")
        if (compact.length < 2) return true
        if (NO_RESULT_MARKERS.any { compact.contains(it) }) return true
        return NOISE_MARKERS.any { marker ->
            val compactMarker = marker.replace(Regex("\\s+"), "")
            compact.contains(compactMarker, ignoreCase = true)
        }
    }

    private fun isHoneypotLine(line: String): Boolean {
        val compact = line.replace(Regex("\\s+"), "")
        return HONEYPOT_MARKERS.any { marker ->
            compact.contains(marker.replace(Regex("\\s+"), ""), ignoreCase = true)
        }
    }

    // ------------------------------------------------------------------
    // 取件码 / 驿站 / 平台兜底识别
    // ------------------------------------------------------------------

    private val PICKUP_CODE_PATTERNS = listOf(
        Regex("(?:取件码|取货码|提货码|取件密码)\\s*[：:]?\\s*([A-Za-z0-9][A-Za-z0-9\\-]{2,})"),
        Regex("凭\\s*([A-Za-z0-9][A-Za-z0-9\\-]{2,})\\s*(?:取件|领取|提取)")
    )

    private val STATION_BRACKET = Regex("【([^】]{2,40}?(?:驿站|快递柜|丰巢|代收点|自提点|服务站|营业点|服务中心))】")

    private val STATION_PLAIN = Regex(
        "(?:到达|已到|存入|存放在|放在|寄存在|投递至|入)\\s*([^，。；\\s]{2,30}" +
            "(?:驿站|快递柜|丰巢|代收点|自提点|服务站|营业点|服务中心))"
    )

    private fun extractPickupCode(text: String): String? {
        for (line in text.split('\n')) {
            if (isNoiseLine(line) || isHoneypotLine(line)) continue
            for (pattern in PICKUP_CODE_PATTERNS) {
                val code = pattern.find(line)?.groupValues?.getOrNull(1)?.trim()
                if (!code.isNullOrEmpty() && !looksLikeDate(code)) return code.uppercase(Locale.ROOT)
            }
        }
        return null
    }

    private fun looksLikeDate(value: String): Boolean =
        Regex("^\\d{4}[-/.年]\\d{1,2}[-/.月]\\d{1,2}日?$").matches(value)

    private fun extractStationName(text: String): String? {
        for (line in text.split('\n')) {
            if (isNoiseLine(line) || isHoneypotLine(line)) continue
            STATION_BRACKET.find(line)?.groupValues?.getOrNull(1)?.trim()?.let { return it }
            STATION_PLAIN.find(line)?.groupValues?.getOrNull(1)?.trim()?.let { return it }
        }
        return null
    }

    private fun guessPlatform(text: String): ParcelPlatform = when {
        text.contains("京东") || text.contains("京东物流") -> ParcelPlatform.JD
        text.contains("拼多多") || text.contains("多多驿站") -> ParcelPlatform.PDD
        text.contains("菜鸟") || text.contains("淘宝") || text.contains("天猫") -> ParcelPlatform.TAOBAO_CAINIAO
        text.contains("唯品会") -> ParcelPlatform.VIPSHOP
        text.contains("抖音") -> ParcelPlatform.DOUYIN
        else -> ParcelPlatform.OTHER
    }

    private const val TIMESTAMP_BODY = "\\d{1,2}:\\d{2}(?::\\d{2})?"
    private const val FULL_DATE = "\\d{4}[-/.年]\\d{1,2}[-/.月]\\d{1,2}日?"
    private const val CHINESE_SHORT_DATE = "\\d{1,2}月\\d{1,2}日?"
    private const val SHORT_DATE = "\\d{1,2}[-/.]\\d{1,2}"
    private const val RELATIVE_DATE = "(?:今天|昨天|前天)"
    private const val DATE_ANY = "(?:$FULL_DATE|$CHINESE_SHORT_DATE|$SHORT_DATE|$RELATIVE_DATE)"
    private const val TIMESTAMP_ANY = "$DATE_ANY\\s*$TIMESTAMP_BODY"

    private val LEADING_TIMESTAMP_LINE =
        Regex("^[\\[（(]?($TIMESTAMP_ANY)[\\]）)]?\\s*(.*)$")
    private val PROGRESS_TIMESTAMP_LINE =
        Regex("^(最新进展|物流进展|当前状态|最新动态)\\s*[:：]\\s*[\\[（(]?($TIMESTAMP_ANY)[\\]）)]?\\s*(.*)$")
    private val TRAILING_TIMESTAMP_LINE =
        Regex("^(.+?)\\s*[\\[（(]?($TIMESTAMP_ANY)[\\]）)]?\\s*$")
    private val LEADING_TIME_LINE =
        Regex("^[\\[（(]?($TIMESTAMP_BODY)[\\]）)]?\\s*(.*)$")
    private val FULL_DATE_ONLY =
        Regex("^[\\[（(]?($FULL_DATE)[\\]）)]?$")
    private val SHORT_DATE_ONLY =
        Regex("^[\\[（(]?($CHINESE_SHORT_DATE|$SHORT_DATE|$RELATIVE_DATE)[\\]）)]?$")
    private val TIME_ONLY = Regex("^[\\[（(]?($TIMESTAMP_BODY)[\\]）)]?$")

    private val FULL_TIMESTAMP_PREFIX =
        Regex("^(\\d{4})[-/.年](\\d{1,2})[-/.月](\\d{1,2})日?\\s*(\\d{1,2}):(\\d{2})(?::(\\d{2}))?$")
    private val RELATIVE_TIMESTAMP_PREFIX =
        Regex("^(今天|昨天|前天)\\s*(\\d{1,2}):(\\d{2})(?::(\\d{2}))?$")
    private val CHINESE_SHORT_TIMESTAMP_PREFIX =
        Regex("^(\\d{1,2})月(\\d{1,2})日?\\s*(\\d{1,2}):(\\d{2})(?::(\\d{2}))?$")
    private val SHORT_TIMESTAMP_PREFIX =
        Regex("^(\\d{1,2})[-/.](\\d{1,2})\\s*(\\d{1,2}):(\\d{2})(?::(\\d{2}))?$")
}
