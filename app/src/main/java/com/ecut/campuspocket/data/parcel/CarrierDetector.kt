package com.ecut.campuspocket.data.parcel

import java.util.Locale

/**
 * 本地单号清洗 + 承运商前缀 / 单号规则识别。
 *
 * 纯本地、零网络：规则来自 [ParcelRules.carriers]（assets JSON）。
 * 识别顺序：
 * 1. 强前缀（`SF` / `YT` / `ZTO` / `STO` / `YD` / `JT` / `JD*` / `EMS` / `DBL` / `CNSD` / `DN` / `KY` / `FW` / `SXJD`）→ 唯一承运商；
 * 2. 带前缀完整单号正则（如万国邮联 `EA123456789CN`）→ 唯一承运商；
 * 3. 纯数字 10~15 位 → 按 `numericPatterns` 给出**碰撞候选列表**（中通 / 申通 / 韵达 / 邮政），
 *    无候选时退回默认数字候选组，由查单客户端逐个尝试；
 * 4. 剩余情况 → 无候选（未知承运商），交由 H5 兜底查单。
 */
class CarrierDetector(private val rules: ParcelRules) {

    private val prefixRules: List<Pair<CarrierRule, List<String>>> = rules.carriers.map { rule ->
        rule to rule.prefixes
            .map { it.trim().uppercase(Locale.ROOT) }
            .filter { it.isNotEmpty() }
            .sortedByDescending { it.length }
    }

    private val patternRules: List<Pair<CarrierRule, List<Regex>>> = rules.carriers.map { rule ->
        rule to rule.patterns.mapNotNull { compileRegex(it) }
    }

    private val numericRules: List<Pair<CarrierRule, List<Regex>>> = rules.carriers.map { rule ->
        rule to rule.numericPatterns.mapNotNull { compileRegex(it) }
    }

    /** `rules` 里规定的纯数字兜底候选顺序。 */
    private val numericFallback: List<CarrierRule> = NUMERIC_FALLBACK_CODES.mapNotNull { rules.carrier(it) }

    /**
     * 清洗单号：去掉空白、全角空格、中文前后缀与可读分隔符（连字符 / 中点），
     * 只保留连续字母数字 token。多个 token 时优先带承运商形态的那一个（避免短信里误取手机号）。
     */
    fun normalize(input: String): String {
        val compact = input.trim().uppercase(Locale.ROOT)
            .replace(Regex("[\\s\\u3000\\u00A0]+"), "")
            // 单号内部的可读连字符（如手敲的 SF-1234...）在两侧都是字母数字时去掉；
            // 取件码不在本函数处理，因此不会破坏 `1-2-304` 这类分段码。
            .replace(Regex("(?<=[A-Z0-9])[-－—](?=[A-Z0-9])"), "")
        if (compact.isEmpty()) return ""
        val tokens = ALNUM_RUN.findAll(compact)
            .map { it.value }
            .filter { it.length >= MIN_TOKEN_LENGTH }
            .toList()
        if (tokens.isEmpty()) return compact.replace(NON_ALNUM, "")
        return tokens.firstOrNull { hasCarrierShape(it) }
            ?: tokens.maxByOrNull { it.length }
            ?: ""
    }

    /** 完整的检测结果。 */
    fun detect(input: String): CarrierDetection {
        val token = normalize(input)
        if (token.isEmpty()) {
            return CarrierDetection("", null, emptyList(), requiresPhoneTail4 = false, ambiguous = false)
        }
        // ① 强前缀
        val prefixRule = matchPrefix(token)
        if (prefixRule != null) {
            return CarrierDetection(
                normalizedTrackingNo = token,
                carrierCode = prefixRule.code,
                candidates = listOf(prefixRule.code),
                requiresPhoneTail4 = prefixRule.requiresPhoneTail4,
                ambiguous = false
            )
        }
        // ② 带前缀 / 特定格式的完整正则
        val regexRules = patternRules
            .filter { (_, patterns) -> patterns.any { it.matches(token) } }
            .map { it.first }
        if (regexRules.isNotEmpty()) {
            val codes = regexRules.map { it.code }.distinct()
            return CarrierDetection(
                normalizedTrackingNo = token,
                carrierCode = codes.singleOrNull(),
                candidates = codes,
                requiresPhoneTail4 = codes.any { rules.carrier(it)?.requiresPhoneTail4 == true },
                ambiguous = codes.size > 1
            )
        }
        // ③ 纯数字：候选列表（碰撞时绝不武断认定单一承运商）
        if (isPureDigits(token) && token.length in NUMERIC_MIN_LENGTH..NUMERIC_MAX_LENGTH) {
            val matched = numericRules
                .filter { (_, patterns) -> patterns.any { it.matches(token) } }
                .map { it.first }
            val pool = if (matched.isNotEmpty()) matched else numericFallback
            val codes = pool.map { it.code }.filter { it.isNotBlank() }.distinct()
            return CarrierDetection(
                normalizedTrackingNo = token,
                carrierCode = codes.singleOrNull(),
                candidates = codes,
                requiresPhoneTail4 = codes.any { rules.carrier(it)?.requiresPhoneTail4 == true },
                ambiguous = codes.size > 1
            )
        }
        // ④ 未知
        return CarrierDetection(
            normalizedTrackingNo = token,
            carrierCode = null,
            candidates = emptyList(),
            requiresPhoneTail4 = false,
            ambiguous = false
        )
    }

    /** 该承运商查单是否强制手机后 4 位（顺丰）。 */
    fun requiresPhoneTail4(carrierCode: String?): Boolean =
        rules.carrier(carrierCode)?.requiresPhoneTail4 == true

    /** 该承运商是否建议携带手机后 4 位（顺丰 / 中通 / 圆通 / 韵达等）。 */
    fun supportsPhoneTail4(carrierCode: String?): Boolean =
        rules.carrier(carrierCode)?.supportsPhoneTail4 == true

    fun carrierRule(carrierCode: String?): CarrierRule? = rules.carrier(carrierCode)

    private fun matchPrefix(token: String): CarrierRule? {
        for ((rule, prefixes) in prefixRules) {
            for (prefix in prefixes) {
                if (!token.startsWith(prefix)) continue
                val rest = token.substring(prefix.length)
                // 前缀后必须还有足够长的字母数字主体，避免把 "JD" 之类的普通词误判。
                if (rest.length >= PREFIX_MIN_SUFFIX && rest.all { it.isLetterOrDigit() }) return rule
            }
        }
        return null
    }

    private fun hasCarrierShape(token: String): Boolean {
        if (matchPrefix(token) != null) return true
        if (patternRules.any { (_, patterns) -> patterns.any { it.matches(token) } }) return true
        return isPureDigits(token) && token.length in NUMERIC_MIN_LENGTH..NUMERIC_MAX_LENGTH
    }

    companion object {
        /** 纯数字 10~15 位才可能是运单号；手机号（11 位 1 开头）由调用方在文本场景额外排除。 */
        const val NUMERIC_MIN_LENGTH = 10
        const val NUMERIC_MAX_LENGTH = 15
        private const val MIN_TOKEN_LENGTH = 6
        private const val PREFIX_MIN_SUFFIX = 6

        /** 纯数字单号无明确候选时的默认尝试顺序（按规则表过滤，缺规则的自动跳过）。 */
        val NUMERIC_FALLBACK_CODES: List<String> = listOf("ZTO", "STO", "YD", "EMS")

        private val ALNUM_RUN = Regex("[A-Z0-9]+")
        private val NON_ALNUM = Regex("[^A-Z0-9]")

        fun isPureDigits(value: String): Boolean = value.isNotEmpty() && value.all { it in '0'..'9' }

        /** 取单号后 4 位（仅字母数字、保序）。 */
        fun tail4Of(trackingNo: String?): String? {
            val clean = trackingNo?.trim()?.uppercase(Locale.ROOT)
                ?.filter { it.isLetterOrDigit() }
                .orEmpty()
            return clean.takeLast(4).takeIf { it.length == 4 }
        }

        /** 归一化手机后 4 位；不是 4 位数字时返回 null。 */
        fun normalizePhoneTail4(raw: String?): String? {
            val digits = raw?.trim()?.filter { it in '0'..'9' }.orEmpty()
            return digits.takeIf { it.length == 4 }
        }

        private fun compileRegex(pattern: String): Regex? =
            runCatching { Regex(pattern, RegexOption.IGNORE_CASE) }.getOrNull()
    }
}

/**
 * 单号检测结果。
 *
 * @property normalizedTrackingNo 清洗后的单号
 * @property carrierCode 唯一确定的承运商（纯数字碰撞 / 未知时为 null）
 * @property candidates 按规则顺序尝试的候选承运商
 * @property requiresPhoneTail4 候选承运商中是否存在「强制手机后 4 位」者（顺丰）
 * @property ambiguous 是否存在多个候选
 */
data class CarrierDetection(
    val normalizedTrackingNo: String,
    val carrierCode: String?,
    val candidates: List<String>,
    val requiresPhoneTail4: Boolean,
    val ambiguous: Boolean
)
