package com.ecut.campuspocket.data.parcel

import java.util.Locale

/**
 * 驿站名归一化器：内置东华理工常见驿站清洗规则 + 用户自定义别名覆盖。
 *
 * 目标：同一驿站的不同写法（短信模板 / 推送 / 手工输入）归一为**同一个 canonical 名**，
 * 避免合并时同一驿站分裂成多张卡片。
 *
 * 处理管线（顺序执行）：
 * 1. [cleanText]：全角转半角、去括号字符（保留括号内信息）、去标点与所有空白、ASCII 大写；
 * 2. 按规则去掉省 / 市 / 区前缀（可连续剥离，如「南昌市青山湖区…」）；
 * 3. 去掉「东华理工(大学)」噪声与尾部门店字样；
 * 4. 应用规则里的整串替换（如 `兔喜生活 → 兔喜快递超市`）；
 * 5. 识别品牌词（菜鸟 / 多多 / 兔喜 / 妈妈驿站 / 丰巢 / 速递易 / 近邻宝 / 快递超市 / 驿站）
 *    与地点词（广兰 / 南区 / 北门 / 西区 / 东区），按「地点 + 品牌」重组为 canonical；
 *    地点缺失且文本本身只是品牌词时，直接取品牌 canonical；
 * 6. **用户自定义别名最后覆盖**：完整匹配优先，其次按最长包含关键词替换。
 *
 * 纯函数、无 Android 依赖，可在 JVM 单测中覆盖。
 */
class StationNormalizer(
    private val rules: StationAliasRules = StationAliasRules(),
    userAliases: Map<String, String> = emptyMap()
) {

    private val prefixRegexes: List<Regex> =
        rules.stripPrefixPatterns.mapNotNull { compile(it) }

    private val noiseRegexes: List<Regex> =
        rules.stripNoisePatterns.mapNotNull { compile(it) }

    private val canonicalReplacements: List<StationTextReplacement> =
        rules.canonicalAliases.filter { it.from.isNotBlank() && it.to.isNotBlank() }

    /** 用户别名表：key 按同一套清洗规则归一（去空白 / 标点 / 括号差异），value 保持用户语义。 */
    private val userAliasMap: Map<String, String> = userAliases.entries.mapNotNull { (rawKey, rawValue) ->
        val key = cleanText(rawKey)
        val value = rawValue.trim()
        if (key.isEmpty() || value.isEmpty()) null else key to value
    }.toMap()

    /** 最长 key 优先，避免短 alias 抢先覆盖长 alias。 */
    private val userAliasEntries: List<Map.Entry<String, String>> =
        userAliasMap.entries.sortedByDescending { it.key.length }

    /** 归一化入口：返回 canonical 驿站名；空白输入返回空串。 */
    fun normalize(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        var s = cleanText(raw)
        if (s.isEmpty()) return ""

        // 省 / 市 / 区前缀：最多连剥 3 层，防止配置了互相重叠的前缀。
        repeat(3) {
            val next = stripPrefixOnce(s)
            if (next == s) return@repeat
            s = next
        }
        // 学校名 / 门店尾缀噪声。
        for (regex in noiseRegexes) {
            s = regex.replace(s, "")
        }
        if (s.isEmpty()) return ""
        // 规则整串替换。
        for (replacement in canonicalReplacements) {
            s = s.replace(replacement.from, replacement.to)
        }

        val brand = rules.brandAliases.firstOrNull { alias ->
            alias.canonical.isNotBlank() && alias.keywords.any { it.isNotEmpty() && s.contains(it) }
        }
        val location = rules.locationAliases.firstOrNull { alias ->
            alias.canonical.isNotBlank() && alias.keywords.any { it.isNotEmpty() && s.contains(it) }
        }

        val builtin: String = when {
            brand != null && location != null -> location.canonical + brand.canonical
            brand != null -> {
                // 仅品牌词本身（如「丰巢」「菜鸟」）才取其 canonical；
                // 「东门快递柜」这类带未知地点的文本保留原文，避免丢失地点信息。
                val matchedKeyword = brand.keywords
                    .filter { it.isNotEmpty() && s.contains(it) }
                    .maxByOrNull { it.length }
                if (s == matchedKeyword || s == brand.canonical || s == cleanText(brand.canonical)) {
                    brand.canonical
                } else {
                    s
                }
            }
            else -> s
        }

        return applyUserAliases(s, builtin)
    }

    /** 两个驿站名是否应视为同一驿站：任一为空视为兼容（缺字段可由合并器补齐）。 */
    fun stationsCompatible(a: String?, b: String?): Boolean {
        val left = a?.let { normalize(it) }.orEmpty()
        val right = b?.let { normalize(it) }.orEmpty()
        if (left.isEmpty() || right.isEmpty()) return true
        return left == right
    }

    /** 生成带自定义别名覆盖的新实例（用户别名表变化后重建，保持不可变）。 */
    fun withUserAliases(userAliases: Map<String, String>): StationNormalizer =
        StationNormalizer(rules = rules, userAliases = userAliases)

    private fun applyUserAliases(cleaned: String, builtin: String): String {
        if (userAliasMap.isEmpty()) return builtin
        val builtinKey = cleanText(builtin)
        userAliasMap[cleaned]?.let { return it }
        userAliasMap[builtinKey]?.let { return it }
        val matched = userAliasEntries.firstOrNull { (key, _) ->
            key.length >= 2 && (cleaned.contains(key) || builtin.contains(key))
        }
        return matched?.value ?: builtin
    }

    private fun stripPrefixOnce(value: String): String {
        for (regex in prefixRegexes) {
            // 前缀模式均锚定 `^`；只删除匹配到的那段前缀，不消费后面的地名。
            val match = regex.find(value) ?: continue
            if (match.range.first != 0 || match.value.isEmpty()) continue
            val rest = value.substring(match.range.last + 1)
            if (rest.isNotEmpty()) return rest
        }
        return value
    }

    companion object {

        /**
         * 文本清洗（alias key 与站名共用）：全角 → 半角、去括号字符（保留内容）、
         * 去标点与空白、ASCII 大写。
         */
        fun cleanText(raw: String): String {
            val sb = StringBuilder(raw.length)
            for (ch in raw.trim()) {
                val c = when {
                    ch in '\uFF01'..'\uFF5E' -> (ch.code - 0xFEE0).toChar()
                    ch == '\u3000' || ch == '\u00A0' || ch.isWhitespace() -> ' '
                    else -> ch
                }
                if (c != ' ') sb.append(c)
            }
            var s = sb.toString()
            // 括号只去符号、保留内容：区分驿站的关键信息不能丢。
            s = s.replace(BRACKETS, "")
            // 标点统一删除（避免「南区·菜鸟驿站」「南区-菜鸟驿站」分裂）。
            s = s.replace(PUNCTUATION, "")
            return s.uppercase(Locale.ROOT)
        }

        private val BRACKETS = Regex("[()（）\\[\\]【】［］{}｛｝〔〕]")
        private val PUNCTUATION = Regex("[,，.。;；:：!！?？\"'“”‘’、·•・\\-_/\\\\|#~`]+")

        private fun compile(pattern: String): Regex? =
            runCatching { Regex(pattern) }.getOrNull()
    }
}
