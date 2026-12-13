package com.ecut.campuspocket.data.remote.weather

import java.io.IOException
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * 天气位置（校区固定坐标或设备实测坐标）。
 *
 * 对所有上游消费端（TodayScreen / WeatherViewModel / 动效状态）保持字段完全兼容。
 */
data class WeatherLocation(
    val name: String,
    val latitude: Double,
    val longitude: Double
)

/**
 * 三层免 Key 数据源标识。
 *
 * @property label 面向用户的数据来源短名
 * @property key 持久化缓存使用的稳定键（不要随意改名，否则已落盘的缓存会失效）
 */
enum class WeatherSource(val label: String, val key: String) {
    /** L1：中央气象台（www.nmc.cn）。 */
    NMC("中央气象台", "nmc"),

    /** L2：MET Norway（api.met.no）。 */
    MET_NORWAY("MET Norway", "met"),

    /** L3：Open-Meteo（api.open-meteo.com）。 */
    OPEN_METEO("Open-Meteo", "openmeteo");

    companion object {
        fun fromKey(key: String?): WeatherSource? = entries.firstOrNull { it.key == key }
    }
}

/**
 * 实况天气。
 *
 * 原有字段保持不变；新增字段全部带默认值，旧消费端无需改动即可编译。
 * 新增的物理量字段一律可空：缺测（含 nmc 的 999/9999 哨兵）必须保持 `null`，
 * 绝不能用 0 冒充真实观测值。
 */
data class WeatherNow(
    val time: LocalDateTime,
    val temperature: Double,
    val apparentTemperature: Double,
    val humidity: Int,
    val windSpeed: Double,
    val precipitation: Double,
    val weatherCode: Int,
    /** 中国气象局官方站中文天气描述（如有则优先展示）。 */
    val descriptionOverride: String = "",
    /** 中国气象局官方站风向风力（如“东北风 微风”）。 */
    val windText: String = "",
    /** 云量（%，可空）。 */
    val cloudCover: Int? = null,
    /** 阵风（m/s，可空）。 */
    val windGust: Double? = null,
    /** 风向（度，可空）。 */
    val windDirection: Double? = null,
    /** 海平面气压（hPa，可空）。 */
    val surfacePressure: Double? = null,
    /** 能见度（km，可空）。 */
    val visibilityKm: Double? = null,
    /** 紫外线指数（可空；Open-Meteo 组合模型常直接返回 null）。 */
    val uvIndex: Double? = null,
    /** 降雪量（cm，可空）。 */
    val snowfall: Double? = null,
    /** 是否为白天（可空，用于昼夜符号校验）。 */
    val isDay: Boolean? = null,
    /** 该实况由哪一层数据源产出。 */
    val source: WeatherSource? = null
)

data class WeatherHourly(
    val time: LocalDateTime,
    val temperature: Double,
    val precipitationProbability: Int,
    val weatherCode: Int,
    /** 该小时降水量（mm，可空）。 */
    val precipitation: Double? = null
)

data class WeatherDaily(
    val date: LocalDate,
    val weatherCode: Int,
    val maxTemperature: Double,
    val minTemperature: Double,
    val precipitationProbabilityMax: Int,
    /** 中国气象局官方每日现象（如“晴转小雨”）。 */
    val descriptionOverride: String = ""
)

/**
 * 页面渲染所需的完整天气快照。
 *
 * @property fetchedAt 实况数据的最后更新时间（毫秒）。缓存兜底时必须保留该值，
 *   供 UI 与状态层判断数据“多久以前”。
 * @property nowSource 实况由哪一层产出（NMC / MET / Open-Meteo）
 * @property forecastFetchedAt 逐小时/多日预报的最后拉取时间（预报线独立 1~2 小时节流）
 * @property isStale true 表示当前数据来自本地缓存兜底（三层全部失败或无网），界面不清空
 */
data class WeatherSnapshot(
    val location: WeatherLocation,
    val now: WeatherNow?,
    val hourly: List<WeatherHourly>,
    val daily: List<WeatherDaily>,
    val fetchedAt: Long,
    /** 数据来源标签，例如“中央气象台实况（南昌）”。 */
    val sourceLabel: String = "Open-Meteo 预报",
    val nowSource: WeatherSource? = null,
    val forecastFetchedAt: Long = 0L,
    val isStale: Boolean = false
)

/** 三层数据源全部不可用且本地也没有缓存时抛出。 */
class WeatherUnavailableException(
    message: String = "天气服务暂不可用"
) : IOException(message)

/** 把风向角换算成中文风向，风向缺测时返回空串。 */
internal fun windDirectionText(degrees: Double?): String {
    val value = degrees ?: return ""
    if (value.isNaN() || value < 0.0) return ""
    val normalized = ((value % 360.0) + 360.0) % 360.0
    val names = listOf("北风", "东北风", "东风", "东南风", "南风", "西南风", "西风", "西北风")
    val index = ((normalized + 22.5) / 45.0).toInt() % 8
    return names[index]
}

/**
 * 生成与中央气象台风格一致的风描述（如“西南风 3.1 m/s”）。
 *
 * 统一补 windText 而不是留空，是为了避免上游 UI 在 windText 为空时
 * 用「风速 X km/h」去标注已经以 m/s 为单位的数值。
 */
internal fun windTextFor(direction: Double?, speed: Double?): String {
    val dir = windDirectionText(direction)
    val speedText = speed?.takeIf { it >= 0.0 && !it.isNaN() }
        ?.let { String.format(java.util.Locale.US, "%.1f m/s", it) }
        .orEmpty()
    return listOf(dir, speedText).filter { it.isNotBlank() }.joinToString(" ")
}

// =====================================================================
// 日高低温防御性归一化（v4 天气修复）
// =====================================================================

/** 温度的物理合理下限；小于等于该值一律视为缺测 / 哨兵。 */
private const val MIN_PLAUSIBLE_TEMPERATURE = -90.0

/** 温度的物理合理上限；大于等于该值一律视为缺测 / 哨兵（含 nmc 的 9999）。 */
private const val MAX_PLAUSIBLE_TEMPERATURE = 90.0

/**
 * 单日高低温的归一化结果（恒满足 `minTemperature <= maxTemperature`）。
 */
internal data class DailyTempRange(
    val minTemperature: Double,
    val maxTemperature: Double
)

/**
 * 过滤温度哨兵值：`NaN` / `±Infinity` / `<= -90.0` / `>= 90.0` 一律视为缺测。
 *
 * nmc.cn 在傍晚会把白天最高温写成 `"9999"` / `9999.0`（字符串或数字两种形态），
 * 旧解析把它清洗成 `null` 后又用夜间低温同时充当最高/最低温，于是出现
 * `9° 小雨 5°~5°`（且最高温低于实时温度）这种自相矛盾的展示。
 */
internal fun sanitizeTemperature(value: Double?): Double? {
    val raw = value ?: return null
    if (!raw.isFinite()) return null
    if (raw <= MIN_PLAUSIBLE_TEMPERATURE || raw >= MAX_PLAUSIBLE_TEMPERATURE) return null
    return raw
}

/**
 * 把任意来源的「今日高低温」收敛成一个物理自洽的区间。
 *
 * ## 规则（按优先级）
 *
 * 1. `rawMinTemp` / `rawMaxTemp` 都有效：以官方区间为准（若倒挂则交换，绝不翻转）；
 * 2. 只有一侧有效：**保留该有效边界**，用 `currentTemp` 与 [todayHourlyTemps] 的
 *    另一侧极值补出缺失边界（单侧有效时也不得把区间收成 `min == max == 夜间低温`）；
 * 3. 两侧都缺测：用 `currentTemp` 与今日逐小时温度收敛；全部缺失返回 `null`，
 *    由调用方决定兜底展示，绝不编造 `0°`。
 * 4. 最后强制 `currentTemp` 落在区间内，并保证 `minTemp <= maxTemp`。
 *
 * @param currentTemp 当前实况温度（可为 null）
 * @param rawMinTemp 上游给出的最低温（可为哨兵 / null）
 * @param rawMaxTemp 上游给出的最高温（可为哨兵 / null）
 * @param todayHourlyTemps 今日逐小时预报温度（作为兜底，可为空）
 * @return 归一化后的区间；没有任何可用温度时返回 `null`
 */
internal fun normalizeDailyTempRange(
    currentTemp: Double?,
    rawMinTemp: Double?,
    rawMaxTemp: Double?,
    todayHourlyTemps: List<Double> = emptyList()
): DailyTempRange? {
    val current = sanitizeTemperature(currentTemp)
    val rawMin = sanitizeTemperature(rawMinTemp)
    val rawMax = sanitizeTemperature(rawMaxTemp)
    val hourly = todayHourlyTemps.mapNotNull(::sanitizeTemperature)
    // 兜底候选：实况温度 + 今日逐小时（顺序不影响 min/max 计算）。
    val fallback = buildList {
        if (current != null) add(current)
        addAll(hourly)
    }
    if (rawMin == null && rawMax == null && fallback.isEmpty()) return null

    var resolvedMin: Double
    var resolvedMax: Double
    when {
        rawMin != null && rawMax != null -> {
            resolvedMin = rawMin
            resolvedMax = rawMax
        }
        rawMin != null -> {
            // 最高温缺测（nmc 傍晚 9999）：用实况 / 逐小时里的最高值补，且不低于最低温。
            resolvedMin = rawMin
            resolvedMax = (fallback.maxOrNull() ?: rawMin).coerceAtLeast(rawMin)
        }
        rawMax != null -> {
            // 最低温缺测：用实况 / 逐小时里的最低值补，且不高于最高温。
            resolvedMin = (fallback.minOrNull() ?: rawMax).coerceAtMost(rawMax)
            resolvedMax = rawMax
        }
        else -> {
            resolvedMin = fallback.min()
            resolvedMax = fallback.max()
        }
    }

    // 实况温度必须落在区间内：既能修「最高温低于实时温度」，也能修凌晨最低温偏高。
    if (current != null) {
        resolvedMin = minOf(resolvedMin, current)
        resolvedMax = maxOf(resolvedMax, current)
    }
    // 双保险：任何输入组合（含官方上下限倒挂）都不得翻转。
    if (resolvedMin > resolvedMax) {
        val swap = resolvedMin
        resolvedMin = resolvedMax
        resolvedMax = swap
    }
    return DailyTempRange(
        minTemperature = resolvedMin,
        maxTemperature = resolvedMax
    )
}
