package com.ecut.campuspocket.data.remote.weather

import java.time.LocalDateTime

/**
 * 统一的数据源适配契约。
 *
 * 三层（L1 nmc.cn / L2 MET Norway / L3 Open-Meteo）各自实现它，
 * 输出**已经清洗并映射到项目统一 WMO 码**的实况与预报，
 * 上层（[WeatherRepository]）只做「选源 + 合并」，不关心各家 JSON 形状。
 *
 * 之所以拆成 `fetchObservation` 与 `fetchForecast` 两个方法：
 * 实况线要按 L1→L2→L3 顺序降级（严格序、要快），
 * 预报/物理量线要 L2/L3 并发拉取（可慢、可独立缓存），
 * 两条线的失败语义与超时预算完全不同。
 */
internal interface WeatherProvider {

    /** 该适配器对应的数据源标识。 */
    val source: WeatherSource

    /** 单次请求的超时上限（毫秒），由各数据源在任务书里给定的预算决定。 */
    val timeoutMillis: Long

    /**
     * 拉实况核心状态（温度 / 天气现象 / 湿度 / 风）。
     *
     * @return 解析成功且有可用实况时返回非空；缺测/格式异常返回 null（由上层降级）
     */
    suspend fun fetchObservation(location: WeatherLocation): ProviderObservation?

    /**
     * 拉逐小时 + 多日预报及物理量补充字段。
     *
     * @return 没有可用预报时返回 null
     */
    suspend fun fetchForecast(location: WeatherLocation): ProviderForecast?
}

/**
 * 单层产出的实况。
 *
 * 数值字段全部可空 —— 缺测必须保持 null，绝不用 0 冒充观测值。
 */
internal data class ProviderObservation(
    val source: WeatherSource,
    val time: LocalDateTime,
    /** 实况温度（°C），必填：温度拿不到就等于这条实况不可用。 */
    val temperature: Double,
    val apparentTemperature: Double? = null,
    val humidity: Int? = null,
    /** 风速（m/s，三源统一）。 */
    val windSpeed: Double? = null,
    val precipitation: Double? = null,
    /** 已映射到项目统一 WMO 码的天气现象。 */
    val weatherCode: Int,
    val description: String = "",
    val windText: String = "",
    val cloudCover: Int? = null,
    val windGust: Double? = null,
    val windDirection: Double? = null,
    val surfacePressure: Double? = null,
    val visibilityKm: Double? = null,
    val uvIndex: Double? = null,
    val snowfall: Double? = null,
    val isDay: Boolean? = null,
    /** 官方站名（nmc 才有）。 */
    val stationName: String = "",
    /** 官方每日预报（nmc 的 predict），用于覆盖逐日高低温与现象文案。 */
    val officialDaily: List<WeatherDaily> = emptyList()
)

/** 单层产出的预报（逐小时 + 多日）。 */
internal data class ProviderForecast(
    val source: WeatherSource,
    val hourly: List<WeatherHourly> = emptyList(),
    val daily: List<WeatherDaily> = emptyList(),
    val fetchedAt: Long = System.currentTimeMillis(),
    /**
     * 该层同时带回的物理量实况（云量/阵风/气压/能见度/紫外线等）。
     *
     * 预报线并发跑 L2/L3 时，L3 的 `current` 也一并解析出来了；
     * 把它挂在这里，供合并阶段给 L1 实况**补齐缺失字段**
     * （只填空，绝不覆盖 L1 的天气现象与温度）。
     */
    val physics: ProviderObservation? = null
) {
    val isEmpty: Boolean get() = hourly.isEmpty() && daily.isEmpty()
}
