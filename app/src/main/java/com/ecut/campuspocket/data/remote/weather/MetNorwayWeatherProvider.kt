package com.ecut.campuspocket.data.remote.weather

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/**
 * L2 备选稳健层：MET Norway（[api.met.no]）。
 *
 * 定位：L1 被熔断 / 输出缺测时接替实况，并作为**预报主力**
 * （nmc 没有未来逐小时，MET 的 `next_1_hours` / `next_6_hours` 是可靠的物理量源）。
 *
 * 接口：`GET /weatherapi/locationforecast/2.0/compact?lat={lat}&lon={lon}`
 * - **经纬度强制最多 4 位小数**（MET 对精度不敏感，超精度会被 CDN 缓存打散）；
 * - **必须自定义 User-Agent**（MET 的服务条款要求可识别的 UA，
 *   默认 OkHttp UA 或空 UA 会被 403）；
 * - 支持条件请求：回传 `Last-Modified` + `Expires`，下次带 `If-Modified-Since`，
 *   304 时复用上次解析结果。
 *
 * 超时预算 3000ms（任务书硬要求）。
 *
 * 时间处理防坑：`timeseries[].time` 是 **UTC ISO-8601**（末尾 `Z`），
 * 必须转本地时区后，选取距当前时刻最近的一条作为实况——
 * 直接按字符串比较 UTC 会让实况偏 8 小时。
 */
internal class MetNorwayWeatherProvider(
    private val transport: WeatherHttpTransport,
    private val cache: WeatherCacheStore,
    private val userAgent: String,
    override val timeoutMillis: Long = TIMEOUT_MILLIS,
    private val zoneId: ZoneId = ZoneId.systemDefault()
) : WeatherProvider {

    override val source: WeatherSource = WeatherSource.MET_NORWAY

    /** 条件请求的上次响应头（内存缓存，跟随进程生命周期即可）。 */
    private var lastModified: String? = null
    private var expiresAtMillis: Long = 0L
    private var cachedSeries: List<MetEntry> = emptyList()

    override suspend fun fetchObservation(location: WeatherLocation): ProviderObservation? {
        val series = loadSeries(location) ?: return null
        return toObservation(series, System.currentTimeMillis())
    }

    override suspend fun fetchForecast(location: WeatherLocation): ProviderForecast? {
        val series = loadSeries(location) ?: return null
        val forecast = toForecast(series)
        if (forecast.isEmpty) return null
        // 同一份 timeseries 里也含实况：带回给合并阶段补物理量（只填空，不覆盖状态）。
        return forecast.copy(physics = toObservation(series, System.currentTimeMillis()))
    }

    // ---------------------------------------------------------------------
    // 抓取（含 304 条件请求）
    // ---------------------------------------------------------------------

    private suspend fun loadSeries(location: WeatherLocation): List<MetEntry>? {
        val now = System.currentTimeMillis()
        // 命中服务端 Expires：直接复用内存里的解析结果，一次网络都不发。
        if (expiresAtMillis > now && cachedSeries.isNotEmpty()) return cachedSeries

        val url = buildUrl(location)
        val response = runCatching {
            transport.get(
                url = url,
                headers = metHeaders(userAgent),
                timeoutMillis = timeoutMillis,
                ifModifiedSince = lastModified
            )
        }.getOrNull() ?: return null

        if (response.isNotModified) {
            // 304：内容没变，沿用上次解析结果（若内存里没有则视为失败）。
            return cachedSeries.takeIf { it.isNotEmpty() }
        }
        if (!response.isSuccessful) return null

        val parsed = parseSeries(response.body) ?: return null
        if (parsed.isEmpty()) return null
        lastModified = response.lastModified ?: lastModified
        expiresAtMillis = response.expiresAtMillis
        cachedSeries = parsed
        return parsed
    }

    /**
     * 构造请求 URL。
     *
     * 经纬度用 [coordinateString] 固定 4 位小数——这是任务书的强制约束，
     * 也是 MET 文档要求的「不要让坐标精度制造无意义的缓存分片」。
     */
    internal fun buildUrl(location: WeatherLocation): String =
        "https://api.met.no/weatherapi/locationforecast/2.0/compact" +
            "?lat=${coordinateString(location.latitude)}" +
            "&lon=${coordinateString(location.longitude)}"

    // ---------------------------------------------------------------------
    // 解析
    // ---------------------------------------------------------------------

    /**
     * 解析 `properties.timeseries`。
     *
     * 每条 entry 保留：
     * - `instant.details`（温度/湿度/气压/云量/风向/风速）
     * - `next_1_hours.summary.symbol_code`（首选现象）
     * - `next_6_hours.summary.symbol_code`（远期没有 1h 时回退）
     */
    internal fun parseSeries(body: String): List<MetEntry>? {
        val root = runCatching { JsonParser.parseString(body).asJsonObject }.getOrNull()
            ?: return null
        val timeseries = root.objOrNull("properties")?.arrOrNull("timeseries") ?: return null
        return buildList {
            for (index in 0 until timeseries.size()) {
                val obj = timeseries.elementOrNull(index)
                    ?.takeIf { it.isJsonObject }?.asJsonObject ?: continue
                val timeText = obj.stringOrNull("time") ?: continue
                // timeseries.time 是 UTC（结尾 Z）：必须按 Instant 解析再切本地时区。
                val instant = runCatching { Instant.parse(timeText) }.getOrNull() ?: continue
                val localTime = LocalDateTime.ofInstant(instant, zoneId)
                val data = obj.objOrNull("data") ?: continue
                val details = data.objOrNull("instant")?.objOrNull("details")
                val next1 = data.objOrNull("next_1_hours")
                val next6 = data.objOrNull("next_6_hours")
                // 远期条目只有 next_6_hours，这是任务书要求的回退路径。
                val summary = next1?.objOrNull("summary") ?: next6?.objOrNull("summary")
                val symbol = summary?.stringOrNull("symbol_code").orEmpty()
                val precipitationAmount = next1?.objOrNull("details")
                    ?.doubleOrNull("precipitation_amount")
                    ?: next6?.objOrNull("details")?.doubleOrNull("precipitation_amount")
                add(
                    MetEntry(
                        time = localTime,
                        instantUtc = instant,
                        temperature = details?.doubleOrNull("air_temperature"),
                        humidity = details?.doubleOrNull("relative_humidity")?.toInt(),
                        pressure = details?.doubleOrNull("air_pressure_at_sea_level"),
                        cloudCover = details?.doubleOrNull("cloud_area_fraction")?.toInt(),
                        windDirection = details?.doubleOrNull("wind_from_direction"),
                        windSpeed = details?.doubleOrNull("wind_speed"),
                        symbolCode = symbol,
                        precipitationAmount = precipitationAmount,
                        hasNext1Hours = next1 != null
                    )
                )
            }
        }
    }

    /**
     * 选取「距当前时刻最近」的一条作为实况。
     *
     * 用 `abs(Duration.between(now, time).toMinutes())` 比较，
     * 而不是「第一条不早于 now」——MET 的 timeseries 首条可能比 now 早数小时，
     * 那种情况下最近的一条才代表当前天气。
     */
    internal fun pickNearest(series: List<MetEntry>, nowMillis: Long): MetEntry? {
        if (series.isEmpty()) return null
        val now = LocalDateTime.ofInstant(Instant.ofEpochMilli(nowMillis), zoneId)
        return series.minByOrNull { entry ->
            kotlin.math.abs(ChronoUnit.MINUTES.between(now, entry.time))
        }
    }

    internal fun toObservation(series: List<MetEntry>, nowMillis: Long): ProviderObservation? {
        val entry = pickNearest(series, nowMillis) ?: return null
        val temperature = entry.temperature ?: return null
        val code = WeatherCodeMapper.metToWmo(entry.symbolCode)
        val isNightSymbol = WeatherCodeMapper.metIsNightSymbol(entry.symbolCode)
        return ProviderObservation(
            source = source,
            time = entry.time,
            temperature = temperature,
            apparentTemperature = null,
            humidity = entry.humidity?.takeIf { it in 0..100 },
            windSpeed = entry.windSpeed,
            precipitation = entry.precipitationAmount,
            weatherCode = code,
            description = metSymbolDescription(entry.symbolCode),
            windText = windTextFor(entry.windDirection, entry.windSpeed),
            cloudCover = entry.cloudCover?.takeIf { it in 0..100 },
            windDirection = entry.windDirection,
            surfacePressure = entry.pressure,
            isDay = if (entry.symbolCode.isBlank()) null else !isNightSymbol,
            // 昼夜标记单独保存，不参与 WMO 查表（后缀已剥离）。
            stationName = "",
            officialDaily = emptyList()
        )
    }

    internal fun toForecast(series: List<MetEntry>): ProviderForecast {
        if (series.isEmpty()) return ProviderForecast(source = source)
        // 逐小时：只保留 1h 分辨率的条目（6h 条目的时间是 6 小时间隔，混进逐小时会断层）。
        val hourly = series.mapNotNull { entry ->
            val temperature = entry.temperature ?: return@mapNotNull null
            if (!entry.hasNext1Hours) return@mapNotNull null
            WeatherHourly(
                time = entry.time,
                temperature = temperature,
                precipitationProbability = 0,
                weatherCode = WeatherCodeMapper.metToWmo(entry.symbolCode),
                precipitation = entry.precipitationAmount
            )
        }.sortedBy { it.time }

        val nowMillis = System.currentTimeMillis()
        val today = LocalDateTime.ofInstant(Instant.ofEpochMilli(nowMillis), zoneId)
            .toLocalDate()
        // 最近一条 timeseries 的即时温度 = 今日实况，用于收敛今日高低温区间。
        val currentTemperature = pickNearest(series, nowMillis)?.temperature

        // 逐日：按本地日期聚合，取当天最高/最低温度与代表现象（优先白天符号）。
        // v4：今日区间统一走 normalizeDailyTempRange，保证 min <= current <= max。
        val daily = series.filter { it.temperature != null }
            .groupBy { it.time.toLocalDate() }
            .entries
            .sortedBy { it.key }
            .take(MAX_FORECAST_DAYS)
            .mapNotNull { (date, items) ->
                val temps = items.mapNotNull { it.temperature }
                if (temps.isEmpty()) return@mapNotNull null
                val isToday = date == today
                val range = normalizeDailyTempRange(
                    currentTemp = currentTemperature.takeIf { isToday },
                    rawMinTemp = temps.min(),
                    rawMaxTemp = temps.max(),
                    todayHourlyTemps = temps.takeIf { isToday }.orEmpty()
                ) ?: return@mapNotNull null
                val representative = items.firstOrNull {
                    !WeatherCodeMapper.metIsNightSymbol(it.symbolCode)
                } ?: items.first()
                WeatherDaily(
                    date = date,
                    weatherCode = WeatherCodeMapper.metToWmo(representative.symbolCode),
                    maxTemperature = range.maxTemperature,
                    minTemperature = range.minTemperature,
                    precipitationProbabilityMax = 0,
                    descriptionOverride = ""
                )
            }

        return ProviderForecast(
            source = source,
            hourly = hourly,
            daily = daily,
            fetchedAt = System.currentTimeMillis()
        )
    }

    companion object {
        /** 任务书硬性要求：L2 超时 3000ms。 */
        const val TIMEOUT_MILLIS = 3000L

        private const val MAX_FORECAST_DAYS = 7

        /**
         * MET Norway 的 User-Agent 必须能标识应用与项目地址（服务条款要求）。
         *
         * 严禁使用 OkHttp 默认 UA 或空字符串——那会被直接 403。
         */
        internal fun userAgentFor(versionName: String): String =
            "CampusPocket/$versionName (https://github.com/ncxiaofeng/CampusPocket)"

        internal fun metHeaders(userAgent: String): Map<String, String> = mapOf(
            "User-Agent" to userAgent,
            "Accept" to "application/json"
        )
    }
}

/** MET Norway timeseries 的中间形态。 */
internal data class MetEntry(
    val time: LocalDateTime,
    val instantUtc: Instant,
    val temperature: Double?,
    val humidity: Int?,
    val pressure: Double?,
    val cloudCover: Int?,
    val windDirection: Double?,
    val windSpeed: Double?,
    val symbolCode: String,
    val precipitationAmount: Double?,
    val hasNext1Hours: Boolean
)

/**
 * MET `symbol_code` → 中文短语。
 *
 * 查表前先剥离昼夜后缀（`clearsky_day` 与 `clearsky_night` 都是「晴」）。
 */
internal fun metSymbolDescription(symbolCode: String?): String {
    val code = WeatherCodeMapper.stripMetSuffix(symbolCode)
    if (code.isEmpty()) return ""
    return when {
        code.contains("thunder") -> "雷阵雨"
        code.contains("sleet") -> "雨夹雪"
        code.contains("snow") -> when {
            code.contains("heavy") -> "大雪"
            code.contains("light") -> "小雪"
            code.contains("shower") -> "阵雪"
            else -> "中雪"
        }
        code.contains("rain") -> when {
            code.contains("heavy") -> "大雨"
            code.contains("light") -> "小雨"
            code.contains("shower") -> "阵雨"
            else -> "中雨"
        }
        code.contains("fog") -> "有雾"
        code.contains("partlycloudy") -> "多云"
        code.contains("cloudy") -> "阴"
        code.contains("clearsky") -> "晴"
        code.contains("fair") -> "大部晴朗"
        else -> ""
    }
}
