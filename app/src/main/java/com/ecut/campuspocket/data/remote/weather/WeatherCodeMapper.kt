package com.ecut.campuspocket.data.remote.weather

/**
 * 三源状态码统一映射：全部收敛到项目现有的 WMO 天气码体系。
 *
 * 重要约束：`WeatherAtmosphereState`（天空渐变/云层/粒子）与 `TodayScreen` 的
 * `weatherIcon` / `weatherTint` 只认识 WMO 码，因此这里产出的每一个码都必须落在
 * 它们已覆盖的集合内：
 * `0/1` 晴、`2/3` 阴晴、`45/48` 雾、`51..57` 毛毛雨、`61..67` 雨、
 * `71..77` 雪、`80..82` 阵雨、`85/86` 阵雪、`95..99` 雷。
 *
 * 本对象为纯函数集合，不持有任何状态，可直接在单元测试中调用。
 */
object WeatherCodeMapper {

    /** nmc.cn 缺失值哨兵：数值型 >= 999 或字符串 "9999" 都属于缺测。 */
    const val NMC_MISSING_NUMERIC = 999.0
    const val NMC_MISSING_TEXT = "9999"

    // ---------------------------------------------------------------------
    // 缺失值清洗
    // ---------------------------------------------------------------------

    /**
     * 清洗 nmc.cn 的缺失值哨兵。
     *
     * 规则：`value >= 999`（例如 `9999.0` / `999`）一律视为缺测返回 null。
     * 严禁把这个哨兵当成真实温度/湿度/气压展示，也严禁让它进入任何数值计算。
     */
    fun cleanNmcNumber(value: Double?): Double? {
        val v = value ?: return null
        if (v.isNaN() || v.isInfinite()) return null
        if (v >= NMC_MISSING_NUMERIC) return null
        return v
    }

    /** 清洗 nmc.cn 的字符串哨兵（`"9999"`、`"-"`、空串都算缺测）。 */
    fun cleanNmcText(value: String?): String? {
        val text = value?.trim().orEmpty()
        if (text.isEmpty()) return null
        if (text == NMC_MISSING_TEXT) return null
        if (text == "-") return null
        if (text.toDoubleOrNull()?.let { it >= NMC_MISSING_NUMERIC } == true) return null
        return text
    }

    /** 把 nmc 的 `img` 数字码解析成整数；`"9999"` 之类缺测返回 null。 */
    fun parseNmcImg(img: String?): Int? = cleanNmcText(img)?.toIntOrNull()

    // ---------------------------------------------------------------------
    // L1：中央气象台 img 数字码 -> WMO
    // ---------------------------------------------------------------------

    /**
     * 中央气象台 `img` 数字码 → WMO 码。
     *
     * 覆盖任务书给出的全部区间；未命中返回 null（交由 [mapNmcInfo] 用中文现象兜底）。
     *
     * 说明：WMO 没有「霾 / 浮尘 / 沙尘」码，统一落到 `45`（雾），
     * 使天空与粒子呈现灰蒙感，而不是错误地渲染成毛毛雨。
     */
    fun mapNmcImg(code: Int?): Int? = when (code) {
        null -> null
        0 -> 0                      // 晴
        1 -> 2                      // 多云
        2 -> 3                      // 阴
        3 -> 80                     // 阵雨
        4, 5 -> 95                  // 雷阵雨 / 雷阵雨伴有冰雹
        6 -> 66                     // 雨夹雪（渲染为冻雨系）
        7 -> 61                     // 小雨
        8 -> 63                     // 中雨
        9, 10, 11, 12 -> 65         // 大雨 / 暴雨 / 大暴雨 / 特大暴雨
        13, 14 -> 71                // 小雪 / 中雪
        15, 16, 17 -> 75            // 大雪 / 暴雪 / 大暴雪
        18 -> 45                    // 雾
        19 -> 65                    // 冻雨（按强降水渲染）
        20 -> 45                    // 沙尘
        21 -> 80                    // 小阵雨
        22 -> 63                    // 中阵雨
        23, 24, 25 -> 65            // 大阵雨 / 暴雨 / 大暴雨
        26 -> 71                    // 小阵雪
        27, 28 -> 75                // 中阵雪 / 大阵雪
        29, 30, 31 -> 45            // 浮尘 / 扬沙 / 强沙尘暴
        32, 49 -> 45                // 浓雾 / 强浓雾
        53, 54, 55, 56 -> 45        // 霾 / 中度霾 / 重度霾 / 严重霾
        57, 58 -> 45                // 大雾 / 特强浓雾
        71 -> 71                    // 少量积雪（小到中雪）
        72, 73 -> 75                // 积雪 / 大雪
        74 -> 75
        75 -> 75
        else -> null
    }

    /**
     * 中央气象台中文现象 → WMO 码（`img` 缺失或未命中时的兜底）。
     *
     * 严格遵循「强天气 → 弱天气」的匹配顺序：先判雷暴，再冻雨/雨夹雪，再雪，
     * 再按雨量分级，再雾霾沙尘，最后阴晴。这样「雷阵雨转小雨」不会被误判成小雨。
     */
    fun mapNmcInfo(info: String?): Int? {
        val text = cleanNmcText(info) ?: return null
        // 1. 雷暴（最强，优先判定）
        if (text.contains("雷")) return 95
        // 2. 冻雨 / 雨夹雪
        if (text.contains("冻雨")) return 66
        if (text.contains("雨夹雪")) return 66
        // 3. 雪
        if (text.contains("雪")) {
            return when {
                text.contains("暴雪") -> 75
                text.contains("大雪") -> 75
                text.contains("中雪") -> 73
                text.contains("阵雪") -> 85
                else -> 71
            }
        }
        // 4. 雨（按量级从强到弱）
        if (text.contains("雨")) {
            return when {
                text.contains("特大暴雨") || text.contains("大暴雨") -> 65
                text.contains("暴雨") -> 65
                text.contains("大雨") -> 65
                text.contains("中雨") -> 63
                text.contains("阵雨") -> 80
                text.contains("毛毛雨") -> 51
                text.contains("小雨") -> 61
                text.contains("雨") -> 61
                else -> 61
            }
        }
        // 5. 雾 / 霾 / 沙尘
        if (text.contains("雾")) return 45
        if (text.contains("霾")) return 45
        if (text.contains("沙") || text.contains("尘")) return 45
        // 6. 阴晴
        if (text.contains("阴")) return 3
        if (text.contains("多云")) return 2
        if (text.contains("晴")) return 0
        return null
    }

    /**
     * L1 统一入口：优先 `img` 数字码，`9999` / 未命中时再用 `info` 中文兜底。
     *
     * 两者都不可用时返回 null，交由上层决定是否让 L2/L3 补位（不得瞎猜成“晴”）。
     */
    fun nmcToWmo(img: String?, info: String?): Int? =
        mapNmcImg(parseNmcImg(img)) ?: mapNmcInfo(info)

    // ---------------------------------------------------------------------
    // L2：MET Norway symbol_code -> WMO
    // ---------------------------------------------------------------------

    /** 昼夜后缀，查表前必须剥离（`clearsky_day` 与 `clearsky_night` 是同一现象）。 */
    private val DAY_NIGHT_SUFFIXES = listOf("_polartwilight", "_day", "_night")

    /** 剥离 `_day` / `_night` / `_polartwilight` 后缀，返回小写基础符号。 */
    fun stripMetSuffix(symbolCode: String?): String {
        var code = symbolCode?.trim()?.lowercase().orEmpty()
        DAY_NIGHT_SUFFIXES.forEach { suffix ->
            if (code.endsWith(suffix)) code = code.removeSuffix(suffix)
        }
        return code
    }

    /** 这个 symbol_code 是否带夜间标记（用于单独保存昼夜状态）。 */
    fun metIsNightSymbol(symbolCode: String?): Boolean =
        symbolCode?.trim()?.lowercase()?.endsWith("_night") == true

    /**
     * MET Norway `symbol_code` → WMO 码。
     *
     * 顺序（任务书强调）：先 `thunder`（雷阵雨），再 `sleet` → `snow` → `rain`
     * → `fog` → `cloudy` → `clear/fair`。
     */
    fun metToWmo(symbolCode: String?): Int {
        val code = stripMetSuffix(symbolCode)
        if (code.isEmpty()) return 3
        // 1. 雷
        if (code.contains("thunder")) return 95
        // 2. 雨夹雪 / 冻雨
        if (code.contains("sleet")) return when {
            code.contains("heavy") -> 66
            else -> 66
        }
        // 3. 雪
        if (code.contains("snow")) return when {
            code.contains("heavy") -> 75
            code.contains("light") -> 71
            code.contains("shower") -> 85
            else -> 71
        }
        // 4. 雨
        if (code.contains("rain")) return when {
            code.contains("heavy") -> 65
            code.contains("light") -> 61
            code.contains("shower") -> 80
            else -> 63
        }
        // 5. 雾
        if (code.contains("fog")) return 45
        // 6. 云
        if (code.contains("cloudy")) return if (code.contains("partly")) 2 else 3
        // 7. 晴
        if (code.contains("clear")) return 0
        if (code.contains("fair")) return 1
        return 3
    }

    // ---------------------------------------------------------------------
    // L3：Open-Meteo / WMO -> 项目统一码
    // ---------------------------------------------------------------------

    /** 渲染层已覆盖的 WMO 码集合；不在此集合内的一律归一成「阴」，避免动效落空。 */
    private val KNOWN_WMO = setOf(
        0, 1, 2, 3, 45, 48,
        51, 53, 55, 56, 57,
        61, 63, 65, 66, 67,
        71, 73, 75, 77,
        80, 81, 82,
        85, 86,
        95, 96, 99
    )

    /** 降水类 WMO 码区间（用于虚假降雨纠偏判定）。 */
    fun isWmoPrecipitation(code: Int): Boolean =
        code in 51..67 || code in 80..82

    /** 归一化 WMO 码：未知值折叠为 3（阴），保证渲染层永远有对应场景。 */
    fun normalizeWmo(code: Int?): Int = when {
        code == null -> 3
        code in KNOWN_WMO -> code
        else -> 3
    }

    /**
     * Open-Meteo 虚假降雨纠偏（**仅在 L3 作为实况主来源时调用**）。
     *
     * Open-Meteo 组合模型（`ecmwf_ifs025`）在干燥空气里偶尔给出
     * `weather_code=51/61/80` 却几乎不下雨，导致「大晴天显示下雨」的误报。
     * 用 `precipitation` + `cloud_cover` 做物理一致性校验并降级：
     *
     * 1. `precipitation < 0.2 && cloudCover < 50`：
     *    - `cloudCover < 20` → 晴（0）
     *    - `20 <= cloudCover < 50` → 多云（2）
     * 2. 否则 `precipitation < 0.1 && cloudCover >= 50` → 阴（3）
     *
     * 真降水（如 `precipitation=5.0, cloudCover=100`）原样保留。
     *
     * @param code Open-Meteo `current.weather_code`
     * @param precipitation `current.precipitation`（mm，缺测传 null 表示信息不足、不改判）
     * @param cloudCover `current.cloud_cover`（%，缺测传 null 表示信息不足、不改判）
     * @return 纠正后的 WMO 码
     */
    fun correctOpenMeteoFalseRain(
        code: Int,
        precipitation: Double?,
        cloudCover: Int?
    ): Int {
        if (!isWmoPrecipitation(code)) return code
        // 任一物理量缺测时不做臆断，避免把真实降水误判成晴。
        val rain = precipitation ?: return code
        val clouds = cloudCover ?: return code
        if (rain < 0.2 && clouds < 50) {
            return if (clouds < 20) 0 else 2
        }
        if (rain < 0.1 && clouds >= 50) {
            return 3
        }
        return code
    }

    /**
     * L3 作为实况主源的完整映射：先纠偏，再归一化。
     */
    fun openMeteoToWmo(
        code: Int?,
        precipitation: Double?,
        cloudCover: Int?
    ): Int = normalizeWmo(
        correctOpenMeteoFalseRain(
            code = code ?: 3,
            precipitation = precipitation,
            cloudCover = cloudCover
        )
    )
}
