package com.ecut.campuspocket.data.remote.weather

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * L3 物理量 + 终极兜底层：Open-Meteo（[api.open-meteo.com]）。
 *
 * 定位：补齐 L1/L2 都没有的物理量（云量/阵风/气压/能见度/紫外线），
 * 并在前两层全挂时作为实况的最终兜底。
 *
 * 锁定参数（任务书强制，改动会影响可复现性）：
 * - `models=ecmwf_ifs025`：固定模型，避免默认 `best_match` 混用多套模型；
 * - `timezone=auto`：让 `current.time` 直接落在设备时区；
 * - `wind_speed_unit=ms`：与 MET Norway / nmc 统一成 m/s（UI 写着 km/h 但那是旧文案）。
 *
 * 超时预算 4000ms。
 *
 * **实况严格只读 `current` 对象**：`hourly[0]` 是当日 00:00 的模型值，
 * 读它会让中午显示凌晨的温度（旧实现最大的坑）。
 * `uv_index` / `visibility` 在 `ecmwf_ifs025` 下可能整段为 null，字段保持可空。
 */
internal class OpenMeteoWeatherProvider(
    private val transport: WeatherHttpTransport,
    override val timeoutMillis: Long = TIMEOUT_MILLIS
) : WeatherProvider {

    override val source: WeatherSource = WeatherSource.OPEN_METEO

    override suspend fun fetchObservation(location: WeatherLocation): ProviderObservation? {
        val payload = loadPayload(location) ?: return null
        return parseObservation(payload)
    }

    override suspend fun fetchForecast(location: WeatherLocation): ProviderForecast? {
        val payload = loadPayload(location) ?: return null
        val forecast = parseForecast(payload)
        if (forecast.isEmpty) return null
        // 同一次响应里已经把 current 解析出来了：顺手带回去给合并阶段补物理量，
        // 避免实况线与预报线对同一份 JSON 重复解析。
        return forecast.copy(physics = parseObservation(payload))
    }

    /**
     * 两个入口共用同一次请求的解析结果（避免实况线与预报线各发一次）。
     *
     * 这里不做跨请求缓存：Open-Meteo 的节流由 [WeatherRepository] 的
     * 「预报线 1~2 小时刷新间隔」统一负责，provider 保持无状态更好测。
     */
    private suspend fun loadPayload(location: WeatherLocation): JsonObject? {
        val response = runCatching {
            transport.get(
                url = buildUrl(location),
                headers = mapOf("Accept" to "application/json"),
                timeoutMillis = timeoutMillis
            )
        }.getOrNull() ?: return null
        if (!response.isSuccessful) return null
        val root = runCatching { JsonParser.parseString(response.body).asJsonObject }
            .getOrNull() ?: return null
        val hasError = root.get("error")?.takeIf { !it.isJsonNull }
            ?.let { runCatching { it.asBoolean }.getOrDefault(false) } ?: false
        if (hasError) return null
        return root
    }

    /**
     * 构造请求 URL。
     *
     * 只请求页面/物理量真正用到的字段；经纬度最多 4 位小数。
     */
    internal fun buildUrl(location: WeatherLocation): String =
        "https://api.open-meteo.com/v1/forecast" +
            "?latitude=${coordinateString(location.latitude)}" +
            "&longitude=${coordinateString(location.longitude)}" +
            "&current=$CURRENT_FIELDS" +
            "&hourly=$HOURLY_FIELDS" +
            "&daily=$DAILY_FIELDS" +
            "&models=ecmwf_ifs025" +
            "&timezone=auto" +
            "&wind_speed_unit=ms" +
            "&forecast_days=$FORECAST_DAYS"

    // ---------------------------------------------------------------------
    // 实况：严格只读 current
    // ---------------------------------------------------------------------

    /**
     * 解析 `current` 对象为实况。
     *
     * 虚假降雨纠偏只在这里生效（L3 作为实况主来源时），
     * 由 [WeatherCodeMapper.correctOpenMeteoFalseRain] 完成。
     */
    internal fun parseObservation(root: JsonObject): ProviderObservation? {
        // 关键：必须读 current，绝不读 hourly[0]。
        val current = root.objOrNull("current") ?: return null
        val time = current.stringOrNull("time")
            ?.let { parseLocalDateTime(it) } ?: return null
        val temperature = current.doubleOrNull("temperature_2m") ?: return null

        val precipitation = current.doubleOrNull("precipitation")
        val cloudCover = current.doubleOrNull("cloud_cover")?.toInt()?.coerceIn(0, 100)
        val rawCode = current.intOrNull("weather_code") ?: 3
        val correctedCode = WeatherCodeMapper.correctOpenMeteoFalseRain(
            code = rawCode,
            precipitation = precipitation,
            cloudCover = cloudCover
        )
        val isDay = current.intOrNull("is_day")?.let { it == 1 }

        return ProviderObservation(
            source = source,
            time = time,
            temperature = temperature,
            apparentTemperature = current.doubleOrNull("apparent_temperature"),
            humidity = current.doubleOrNull("relative_humidity_2m")?.toInt()?.coerceIn(0, 100),
            windSpeed = current.doubleOrNull("wind_speed_10m"),
            precipitation = precipitation,
            weatherCode = WeatherCodeMapper.normalizeWmo(correctedCode),
            description = weatherDescription(WeatherCodeMapper.normalizeWmo(correctedCode)),
            windText = windTextFor(
                current.doubleOrNull("wind_direction_10m"),
                current.doubleOrNull("wind_speed_10m")
            ),
            cloudCover = cloudCover,
            windGust = current.doubleOrNull("wind_gusts_10m"),
            windDirection = current.doubleOrNull("wind_direction_10m"),
            surfacePressure = current.doubleOrNull("surface_pressure"),
            visibilityKm = current.doubleOrNull("visibility")?.let { it / 1000.0 },
            uvIndex = current.doubleOrNull("uv_index"),
            snowfall = current.doubleOrNull("snowfall"),
            isDay = isDay,
            stationName = "",
            officialDaily = emptyList()
        )
    }

    // ---------------------------------------------------------------------
    // 预报：hourly + daily
    // ---------------------------------------------------------------------

    internal fun parseForecast(root: JsonObject): ProviderForecast {
        val hourlyRoot = root.objOrNull("hourly")
        val hourlyTimes = hourlyRoot?.arrOrNull("time")
        val hourlyTemps = hourlyRoot?.arrOrNull("temperature_2m")
        val hourlyProb = hourlyRoot?.arrOrNull("precipitation_probability")
        val hourlyCodes = hourlyRoot?.arrOrNull("weather_code")
        val hourlyRain = hourlyRoot?.arrOrNull("precipitation")

        val hourly = buildList {
            if (hourlyTimes == null) return@buildList
            for (index in 0 until hourlyTimes.size()) {
                // 注意：`continue` 只能作为语句使用，不能出现在 `add(...)` 的实参里，
                // 因此先把温度取出来做空值判定，再构造对象。
                val time = hourlyTimes.stringAt(index)
                    ?.let { parseLocalDateTime(it) } ?: continue
                val temperature = hourlyTemps?.doubleAt(index) ?: continue
                add(
                    WeatherHourly(
                        time = time,
                        temperature = temperature,
                        precipitationProbability = hourlyProb?.intAt(index) ?: 0,
                        weatherCode = WeatherCodeMapper.normalizeWmo(hourlyCodes?.intAt(index)),
                        precipitation = hourlyRain?.doubleAt(index)
                    )
                )
            }
        }

        // v4：今日高低温的归一化输入。`timezone=auto` 下 hourly 的时间就是本地时间，
        // 首条的小时日期即「今天」，与 daily[0] 对齐；用 current 实况约束区间。
        val currentTemperature = root.objOrNull("current")
            ?.doubleOrNull("temperature_2m")
        val today = hourly.firstOrNull()?.time?.toLocalDate()

        val dailyRoot = root.objOrNull("daily")
        val dailyTimes = dailyRoot?.arrOrNull("time")
        val dailyCodes = dailyRoot?.arrOrNull("weather_code")
        val dailyMax = dailyRoot?.arrOrNull("temperature_2m_max")
        val dailyMin = dailyRoot?.arrOrNull("temperature_2m_min")
        val dailyProb = dailyRoot?.arrOrNull("precipitation_probability_max")

        val daily = buildList {
            if (dailyTimes == null) return@buildList
            for (index in 0 until dailyTimes.size()) {
                val date = dailyTimes.stringAt(index)
                    ?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: continue
                val isToday = date == today
                // 单侧缺测也允许归一化（另一侧 + current / 逐小时兜底），
                // 不再因为 max 或 min 缺失就整条丢弃、逼 UI 回退到别的日期。
                val range = normalizeDailyTempRange(
                    currentTemp = currentTemperature.takeIf { isToday },
                    rawMinTemp = dailyMin?.doubleAt(index),
                    rawMaxTemp = dailyMax?.doubleAt(index),
                    todayHourlyTemps = if (isToday) {
                        hourly.filter { it.time.toLocalDate() == date }.map { it.temperature }
                    } else {
                        emptyList()
                    }
                ) ?: continue
                add(
                    WeatherDaily(
                        date = date,
                        weatherCode = WeatherCodeMapper.normalizeWmo(dailyCodes?.intAt(index)),
                        maxTemperature = range.maxTemperature,
                        minTemperature = range.minTemperature,
                        precipitationProbabilityMax = dailyProb?.intAt(index) ?: 0
                    )
                )
            }
        }

        return ProviderForecast(
            source = source,
            hourly = hourly,
            daily = daily,
            fetchedAt = System.currentTimeMillis()
        )
    }

    /** `timezone=auto` 下返回的就是本地时间，不带时区后缀。 */
    internal fun parseLocalDateTime(text: String): LocalDateTime? = runCatching {
        LocalDateTime.parse(text.trim())
    }.getOrNull()

    companion object {
        /** 任务书硬性要求：L3 超时 4000ms。 */
        const val TIMEOUT_MILLIS = 4000L

        private const val FORECAST_DAYS = 3

        /**
         * 实况字段全集。
         *
         * `uv_index` / `visibility` 在 `ecmwf_ifs025` 下可能返回 null，
         * 但保留在请求里可以拿到支持它们的模型版本，缺失时字段保持可空即可。
         */
        internal const val CURRENT_FIELDS =
            "temperature_2m,apparent_temperature,relative_humidity_2m,is_day," +
                "precipitation,rain,showers,snowfall,weather_code,cloud_cover," +
                "surface_pressure,wind_speed_10m,wind_direction_10m,wind_gusts_10m," +
                "uv_index,visibility"

        internal const val HOURLY_FIELDS =
            "temperature_2m,precipitation_probability,weather_code,precipitation"

        internal const val DAILY_FIELDS =
            "weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max"
    }
}
