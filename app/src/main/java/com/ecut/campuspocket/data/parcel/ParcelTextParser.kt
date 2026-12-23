package com.ecut.campuspocket.data.parcel

import java.util.Locale

/**
 * 一条短信 / 通知 / 剪贴板文本里提取出的取件信息。
 *
 * 单条短信含多个取件码（如「凭取件码 1-2-304、1-2-305」）时，解析器返回**多条**
 * [ParsedParcelNotice]（取件码不同、驿站 / 承运商 / 平台相同），由仓库逐条合单。
 */
data class ParsedParcelNotice(
    val pickupCode: String?,
    /** 归一化驿站名（canonical，用于去重）。 */
    val stationName: String?,
    /** 文本里原始匹配到的驿站名。 */
    val stationRawName: String?,
    val carrierCode: String?,
    val trackingNo: String?,
    /** 单号后 4 位（完整单号末尾 4 位，或通知里显式「单号后4位」）。 */
    val trackingTail4: String?,
    /** 通知里显式给出的收件手机后 4 位。 */
    val phoneTail4: String?,
    val platform: ParcelPlatform,
    /** 是否已可直接视为「待取件」（有取件码，或明确到站且有驿站名）。 */
    val isPickupReady: Boolean
)

/**
 * 基于外置规则 [ParcelRules] 的短信 / 通知 / 剪贴板解析器。
 *
 * 流程严格按「先闸门、后提取」：
 * 1. **快速闸门**：必须同时出现「包裹话题词」与「取件 / 到站信号词」；
 * 2. **严格拒收**：命中验证码 / 银行金融 / 营销关键词直接返回空（例如「验证码 123456」
 *    即便同时出现「快递」也不会被当成取件码）；
 * 3. 提取取件码（锚点词后紧跟的分段码 / 6~8 位纯数字，支持一条文本多个码）、
 *    驿站名（规则正则 + 归一化）、承运商（名称提示 + 单号识别）、单号后 4 位、平台（规则提示 + 模板）；
 * 4. 没有取件码时，只有「明确到站 + 识别到驿站名」才作为到站通知返回（供在途单合单），
 *    其余返回空列表（等价于「非快递文本返回 null」）。
 *
 * 全部纯函数、无网络、无 Android 依赖。
 */
class ParcelTextParser(
    private val rules: ParcelRules,
    private val stationNormalizer: StationNormalizer = StationNormalizer(rules.defaultStationAliases)
) {

    private val detector = CarrierDetector(rules)
    private val sms = rules.smsAndNotificationRules

    private val stationRegexes: List<Regex> = sms.stationPatterns.mapNotNull { compile(it) }
    private val phoneTailRegexes: List<Regex> = sms.phoneTailPatterns.mapNotNull { compile(it) }

    private val gateKeywords: List<String> = sms.gateKeywords.map { it.trim() }.filter { it.isNotEmpty() }
    private val signalKeywords: List<String> = sms.pickupSignalKeywords.map { it.trim() }.filter { it.isNotEmpty() }
    private val rejectKeywords: List<String> = sms.rejectKeywords.map { it.trim() }.filter { it.isNotEmpty() }

    private val anchors: List<String> = sms.pickupCodeAnchors
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .sortedByDescending { it.length }
    private val anchorRegex: Regex? = anchors.takeIf { it.isNotEmpty() }
        ?.let { list -> Regex(list.joinToString("|") { Regex.escape(it) }) }

    private val platformHints: List<PlatformHint> = sms.platformHints
        .map { hint -> hint.copy(platform = hint.platform.trim().uppercase(Locale.ROOT)) }
    private val templates: List<NotificationTemplate> = sms.templates

    /**
     * 解析入口。返回空列表表示「不是取件文本 / 命中拒收词 / 没有可入库信息」。
     */
    fun parse(rawText: String): List<ParsedParcelNotice> {
        val text = normalizeText(rawText)
        if (text.isEmpty()) return emptyList()
        if (!passesGate(text)) return emptyList()

        val matchedTemplate = templates.firstOrNull { template ->
            template.keywords.isNotEmpty() && template.keywords.all { text.contains(it, ignoreCase = true) }
        }
        val platform = resolvePlatform(text, matchedTemplate)

        val trackingToken = extractTrackingToken(text)
        val detection = trackingToken?.let { detector.detect(it) }
        val namedCarrier = detectCarrierByName(text)
        val carrierCode = namedCarrier
            ?: detection?.carrierCode
            ?: detection?.candidates?.singleOrNull()
            ?: matchedTemplate?.carrierCode?.trim()?.takeIf { it.isNotEmpty() }
        val trackingNo = trackingToken?.takeIf { token ->
            val d = detection ?: return@takeIf false
            token == d.normalizedTrackingNo && (d.carrierCode != null || d.candidates.isNotEmpty())
        }
        val trackingTail4 = CarrierDetector.tail4Of(trackingNo) ?: extractContextTrackingTail4(text)
        val phoneTail4 = extractPhoneTail4(text)
        val stationRaw = extractStationRaw(text)
        val stationName = stationRaw?.let { stationNormalizer.normalize(it) }?.takeIf { it.isNotEmpty() }

        val base = ParsedParcelNotice(
            pickupCode = null,
            stationName = stationName,
            stationRawName = stationRaw,
            carrierCode = carrierCode,
            trackingNo = trackingNo,
            trackingTail4 = trackingTail4,
            phoneTail4 = phoneTail4,
            platform = platform,
            isPickupReady = false
        )

        val codes = extractPickupCodes(text)
        if (codes.isNotEmpty()) {
            return codes.map { code -> base.copy(pickupCode = code, isPickupReady = true) }
        }

        // 没有取件码：仅当「明确到站 + 驿站名」时作为到站通知入库（后续由在途单合单补码）。
        val hasArrival = ARRIVAL_KEYWORDS.any { text.contains(it) }
        if (stationName != null && hasArrival && containsAny(text, signalKeywords)) {
            return listOf(base.copy(isPickupReady = true))
        }
        return emptyList()
    }

    /** 只要第一条（单码场景的便捷入口）。 */
    fun parseSingle(rawText: String): ParsedParcelNotice? = parse(rawText).firstOrNull()

    // ------------------------------------------------------------------
    // 闸门
    // ------------------------------------------------------------------

    private fun passesGate(text: String): Boolean {
        // 拒收优先：验证码 / 银行 / 营销。
        if (containsAny(text, rejectKeywords)) return false
        if (!containsAny(text, gateKeywords)) return false
        if (!containsAny(text, signalKeywords)) return false
        return true
    }

    private fun containsAny(text: String, keywords: List<String>): Boolean =
        keywords.any { text.contains(it, ignoreCase = true) }

    // ------------------------------------------------------------------
    // 平台 / 承运商 / 单号
    // ------------------------------------------------------------------

    private fun resolvePlatform(text: String, template: NotificationTemplate?): ParcelPlatform {
        platformHints.firstOrNull { hint ->
            hint.keywords.any { it.isNotEmpty() && text.contains(it, ignoreCase = true) }
        }?.let { return ParcelPlatform.fromStorage(it.platform) }
        template?.platform?.let { raw ->
            val parsed = ParcelPlatform.fromStorage(raw)
            if (parsed != ParcelPlatform.OTHER || raw.trim().equals("OTHER", ignoreCase = true)) return parsed
        }
        return ParcelPlatform.OTHER
    }

    private fun detectCarrierByName(text: String): String? {
        for (carrier in rules.carriers) {
            if (carrier.code.isBlank()) continue
            if (carrier.nameHints.any { it.isNotBlank() && text.contains(it, ignoreCase = true) }) {
                return carrier.code
            }
        }
        return null
    }

    private fun extractTrackingToken(text: String): String? {
        val tokens = TRACKING_TOKEN.findAll(text)
            .map { match -> match.value.uppercase(Locale.ROOT) to match.range.first }
            .filter { (token, _) ->
                token.length in 8..20 &&
                    !MOBILE_PATTERN.matches(token) &&
                    !LANDLINE_OR_HOTLINE_PATTERN.matches(token)
            }
            .toList()
        if (tokens.isEmpty()) return null
        // 优先带承运商形态的 token（前缀 / 完整正则），避免先抓到订单号 / 流水号。
        tokens.firstOrNull { (token, _) -> detector.detect(token).carrierCode != null }
            ?.let { return it.first }
        // 其次：10~15 位纯数字（可能命中中通 / 申通 / 韵达 / 邮政等待定候选），
        // 但必须紧跟在「运单 / 单号 / 物流 / 快递 / 包裹 / 快件」语境之后，
        // 并排除「订单号 / 流水号 / 编号 / 取件码」等明显不是运单号的编号。
        return tokens.firstOrNull { (token, start) ->
            CarrierDetector.isPureDigits(token) &&
                detector.detect(token).candidates.isNotEmpty() &&
                hasTrackingContextBefore(text, start)
        }?.first
    }

    private fun hasTrackingContextBefore(text: String, tokenStart: Int): Boolean {
        if (tokenStart <= 0) return false
        val before = text.substring(maxOf(0, tokenStart - 14), tokenStart)
        if (NON_TRACKING_NO_PREFIX.containsMatchIn(before)) return false
        return TRACKING_CONTEXT_WORDS.any { before.contains(it) }
    }

    private fun extractContextTrackingTail4(text: String): String? {
        for (regex in TRACKING_TAIL_CONTEXT) {
            val value = regex.find(text)?.groupValues?.getOrNull(1)?.trim().orEmpty()
            if (value.length == 4 && value.all { it.isLetterOrDigit() }) return value.uppercase(Locale.ROOT)
        }
        return null
    }

    private fun extractPhoneTail4(text: String): String? {
        for (regex in phoneTailRegexes) {
            val value = regex.find(text)?.groupValues?.getOrNull(1).orEmpty()
            if (value.length == 4 && value.all { it in '0'..'9' }) return value
        }
        return null
    }

    // ------------------------------------------------------------------
    // 驿站名
    // ------------------------------------------------------------------

    /**
     * 提取驿站名：遍历全部规则正则的所有匹配，清洗掉前导动词 / 代词后，
     * 选**归一化后最长**（信息最完整）的候选。例：「【菜鸟驿站】…已到东华理工广兰校区
     * 菜鸟驿站」会得到 `广兰校区菜鸟驿站` 而不是信息量不足的 `菜鸟驿站`，
     * 避免同一驿站因短信模板里品牌名先出现而被拆成多张卡片。
     */
    private fun extractStationRaw(text: String): String? {
        var bestRaw: String? = null
        var bestScore = -1
        for (regex in stationRegexes) {
            var examined = 0
            for (match in regex.findAll(text)) {
                if (++examined > MAX_STATION_CANDIDATES) break
                val raw = sanitizeStationRaw(match.groupValues.getOrNull(1).orEmpty())
                if (raw.length < 2) continue
                val normalizedLength = stationNormalizer.normalize(raw).length
                val score = normalizedLength * 100 + raw.length
                if (score > bestScore) {
                    bestScore = score
                    bestRaw = raw
                }
            }
        }
        return bestRaw
    }

    /** 去掉规则正则因「从最早字符开始匹配」卷进来的前导动词 / 代词 / 标点。 */
    private fun sanitizeStationRaw(raw: String): String {
        var s = raw.trim()
        var changed = true
        var guard = 0
        while (changed && guard < 6) {
            changed = false
            guard += 1
            for (marker in STATION_MARKERS) {
                val idx = s.lastIndexOf(marker)
                if (idx < 0) continue
                val rest = s.substring(idx + marker.length).trim()
                if (rest.length >= 2 && rest != s) {
                    s = rest
                    changed = true
                }
            }
        }
        return s.trim { ch ->
            ch.isWhitespace() || ch in STATION_TRIM_CHARS
        }
    }

    // ------------------------------------------------------------------
    // 取件码
    // ------------------------------------------------------------------

    private fun extractPickupCodes(text: String): List<String> {
        val regex = anchorRegex ?: return emptyList()
        val result = LinkedHashSet<String>()
        var consumedUntil = -1
        for (match in regex.findAll(text)) {
            if (match.range.first < consumedUntil) continue
            val codes = scanCodesAfterAnchor(text, match.range.last + 1)
            if (codes.codes.isEmpty()) continue
            result.addAll(codes.codes)
            consumedUntil = maxOf(consumedUntil, codes.endExclusive)
        }
        return result.toList()
    }

    private data class CodeScan(val codes: List<String>, val endExclusive: Int)

    /**
     * 从锚点词之后扫描一个取件码，以及其后仅由分隔符（、，,/ 空格 / 和 / 及 / 或 / 与）连接的
     * 追加取件码。遇到任何其他字符立即停止，避免把后续金额 / 时间 / 手机号卷进来。
     */
    private fun scanCodesAfterAnchor(text: String, anchorEnd: Int): CodeScan {
        var pos = skipAnchorConnectors(text, anchorEnd)
        val codes = mutableListOf<String>()
        var end = pos
        while (pos < text.length) {
            val match = CODE_TOKEN.find(text, pos) ?: break
            if (match.range.first != pos) break
            val code = match.value.uppercase(Locale.ROOT)
            if (!isValidPickupCode(code)) break
            codes.add(code)
            end = match.range.last + 1
            val next = skipListSeparators(text, end)
            if (next == end) break
            pos = next
        }
        return CodeScan(codes, end)
    }

    /** 锚点之后的连接词 / 标点（如「取件码已送达：」「凭取件码」「取件码为」）。 */
    private fun skipAnchorConnectors(text: String, start: Int): Int {
        var i = start
        var guard = 0
        while (i < text.length && guard < 24) {
            val ch = text[i]
            if (ch.isWhitespace() || ch in ANCHOR_SEPARATORS) {
                i += 1
                guard += 1
                continue
            }
            val connector = CONNECTORS.firstOrNull { word ->
                i + word.length <= text.length && text.regionMatches(i, word, 0, word.length)
            }
            if (connector != null) {
                i += connector.length
                guard += connector.length
                continue
            }
            // 「凭取件码 1-2-304」：主锚点是「凭」，后面紧跟另一个锚点词。
            val nestedAnchor = anchors.firstOrNull { word ->
                i + word.length <= text.length && text.regionMatches(i, word, 0, word.length)
            }
            if (nestedAnchor != null) {
                i += nestedAnchor.length
                guard += nestedAnchor.length
                continue
            }
            break
        }
        return i
    }

    /** 追加取件码之间的分隔符 / 连接词；不含任何内容词，避免越过字段边界。 */
    private fun skipListSeparators(text: String, start: Int): Int {
        var i = start
        var guard = 0
        while (i < text.length && guard < 12) {
            val ch = text[i]
            if (ch.isWhitespace() || ch in LIST_SEPARATORS) {
                i += 1
                guard += 1
                continue
            }
            val connector = LIST_CONNECTORS.firstOrNull { word ->
                i + word.length <= text.length && text.regionMatches(i, word, 0, word.length)
            }
            if (connector != null) {
                i += connector.length
                guard += connector.length
                continue
            }
            break
        }
        return i
    }

    /**
     * 取件码合法性（防误报的核心）：
     * - 分段码 `4-2-108` / `A12-304` / `1-2-3045`：2~4 段、每段 1~6 位字母数字、至少含数字；
     *   排除日期 `2024-01-10`、400 热线 `400-800-8888`、固话 `010-12345678` 等形态；
     * - 纯数字：只接受 6~8 位（4~6 位常见于验证码，已由拒收词拦截；奖励不在这里放宽）。
     */
    private fun isValidPickupCode(code: String): Boolean {
        if (code.length < 4 || code.length > 16) return false
        if (code.none { it in '0'..'9' }) return false
        if (!code.contains('-')) {
            if (!code.all { it in '0'..'9' }) return false
            return code.length in 6..8
        }
        val segments = code.split('-')
        if (segments.size !in 2..4) return false
        if (segments.any { it.isEmpty() || it.length > 6 || it.any { c -> !c.isLetterOrDigit() } }) return false
        if (segments.all { segment -> segment.all { it in '0'..'9' } }) {
            // 日期：YYYY-M(M)-D(D)
            if (segments[0].length == 4 && segments[1].length <= 2 && segments[2].length <= 2) return false
            // 400 / 800 热线、固话区号
            if (segments[0].length == 3 && segments[1].length == 3) return false
            if (segments[0].length == 3 && segments[1].length == 4) return false
            // 至少 3 位数字，避免把「1-2」这类序号当取件码
            if (segments.sumOf { it.length } < 3) return false
        }
        return true
    }

    // ------------------------------------------------------------------
    // 文本规范化
    // ------------------------------------------------------------------

    /** 全角 → 半角（数字 / 字母 / 冒号 / 连字符），统一空白；保留中文与换行。 */
    private fun normalizeText(raw: String): String {
        if (raw.isBlank()) return ""
        val sb = StringBuilder(raw.length)
        for (ch in raw) {
            val c = when {
                ch in '\uFF01'..'\uFF5E' -> (ch.code - 0xFEE0).toChar()
                ch == '\u3000' || ch == '\u00A0' -> ' '
                else -> ch
            }
            sb.append(c)
        }
        return sb.toString()
            .replace(Regex("[ \\t]+"), " ")
            .trim()
    }

    private companion object {
        val ARRIVAL_KEYWORDS = listOf(
            "已到", "到达", "到站", "到件", "已入库", "入库", "待取", "请取", "取件", "取货", "提货", "领取", "存入"
        )
        val CONNECTORS = listOf(
            "已送达", "已生成", "已发放", "已发送", "已下发", "已到达", "如下", "请查收", "查收",
            "为", "是", "请", "凭", "您", "你", "的"
        )
        val LIST_CONNECTORS = listOf("以及", "和", "及", "或", "与")
        val ANCHOR_SEPARATORS = charArrayOf(':', '：', ',', '，', ';', '；', '、', '。', '.', '【', '】', '[', ']', '（', '(', '）', ')', ' ', '\n', '\r', '\t')
        val LIST_SEPARATORS = charArrayOf('、', ',', '，', ';', '；', '/', '+', '&', ' ', '\n', '\r', '\t')

        const val MAX_STATION_CANDIDATES = 24
        val STATION_TRIM_CHARS = charArrayOf(',', '，', '。', '.', '；', ';', ':', '：', '!', '！', '?', '？', '、', '【', '】', '[', ']', '（', '(', '）', ')')
        /** 规则正则可能从最早字符开始匹配，这里按动词 / 代词切掉前导噪声。 */
        val STATION_MARKERS = listOf(
            "请到", "请至", "请前往", "前往", "已到达", "已到达", "已到", "到达", "到", "至",
            "位于", "地址", "地点", "位置", "存入", "存放至", "放至", "放在", "在",
            "您的", "你的", "您", "请", "的"
        )

        val TRACKING_TOKEN = Regex("[A-Za-z0-9]{8,20}")
        val MOBILE_PATTERN = Regex("^(?:\\+?86)?1[3-9]\\d{9}$")
        val LANDLINE_OR_HOTLINE_PATTERN = Regex("^(?:0\\d{2,3}\\d{7,8}|400\\d{7}|800\\d{7}|95\\d{3,5})$")
        val TRACKING_CONTEXT_WORDS = listOf("运单", "单号", "物流", "快递", "包裹", "快件", "邮包")
        val NON_TRACKING_NO_PREFIX = Regex("(?:订单号|订单编号|订单|流水号|交易号|取件码|取货码|验证码|编号|会员号|房间号)[：:\\s]*$")
        val TRACKING_TAIL_CONTEXT = listOf(
            Regex("(?:运单号|快递单号|物流单号|单号)(?:后4位|后四位|尾号|末4位)[：:为是\\s]*([A-Za-z0-9]{4})(?![A-Za-z0-9])"),
            Regex("(?:运单号|快递单号|物流单号)[：:为是\\s]*[*＊xX]{2,}([A-Za-z0-9]{4})(?![A-Za-z0-9])")
        )

        val CODE_TOKEN = Regex(
            "(?<![A-Za-z0-9])(?:[A-Za-z0-9]{1,6}(?:-[A-Za-z0-9]{1,6}){1,3}|[0-9]{6,8})(?![A-Za-z0-9])"
        )

        fun compile(pattern: String): Regex? =
            runCatching { Regex(pattern, RegexOption.IGNORE_CASE) }.getOrNull()
    }
}
