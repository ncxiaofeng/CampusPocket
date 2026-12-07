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
