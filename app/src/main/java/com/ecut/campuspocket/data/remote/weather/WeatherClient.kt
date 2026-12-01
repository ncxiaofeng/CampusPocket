package com.ecut.campuspocket.data.remote.weather

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter

data class WeatherLocation(
    val name: String,
    val latitude: Double,
    val longitude: Double
)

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
    val windText: String = ""
)

data class WeatherHourly(
    val time: LocalDateTime,
    val temperature: Double,
    val precipitationProbability: Int,
    val weatherCode: Int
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

data class WeatherSnapshot(
    val location: WeatherLocation,
    val now: WeatherNow?,
    val hourly: List<WeatherHourly>,
    val daily: List<WeatherDaily>,
    val fetchedAt: Long,
    /** 数据来源标签，例如“中国气象局实况”或“Open-Meteo 预报”。 */
    val sourceLabel: String = "Open-Meteo 预报"
)

/**
 * Open-Meteo 公开天气接口（免 API Key）。
 *
 * 只发送校区固定坐标，不携带账号、学号、设备标识等任何个人信息。
 */
class WeatherClient(
    private val client: OkHttpClient
) {

    suspend fun fetch(location: WeatherLocation = GUANGLAN): WeatherSnapshot =
        withContext(Dispatchers.IO) {
            val stationId = resolveCmaStationId(location)
            val cmaData = stationId?.let { id ->
                runCatching { fetchCmaView(id) }.getOrNull()
            }
            val openMeteo = runCatching { fetchOpenMeteo(location) }.getOrNull()
            when {
                cmaData != null && openMeteo != null -> mergeCmaWithOpenMeteo(cmaData, openMeteo, location)
                cmaData != null -> cmaOnlySnapshot(cmaData, location)
                openMeteo != null -> openMeteo
                else -> fetchOpenMeteo(location)
            }
        }

    private fun fetchOpenMeteo(location: WeatherLocation): WeatherSnapshot {
        val url = HttpUrl.Builder()
            .scheme("https")
            .host("api.open-meteo.com")
            .addPathSegment("v1")
            .addPathSegment("forecast")
            .addQueryParameter("latitude", location.latitude.toString())
            .addQueryParameter("longitude", location.longitude.toString())
            .addQueryParameter(
                "current",
                "temperature_2m,relative_humidity_2m,apparent_temperature," +
                    "precipitation,weather_code,wind_speed_10m"
            )
            .addQueryParameter(
                "hourly",
                "temperature_2m,precipitation_probability,weather_code"
            )
            .addQueryParameter(
                "daily",
                "weather_code,temperature_2m_max,temperature_2m_min," +
                    "precipitation_probability_max"
            )
            .addQueryParameter("timezone", "Asia/Shanghai")
            .addQueryParameter("forecast_days", "3")
            .build()

        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "CampusPocket")
            .header("Accept", "application/json")
            .get()
            .build()
        client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw IOException("天气服务返回 HTTP ${response.code}")
            }
            return parseWeather(body, location)
        }
    }

    internal data class CmaViewData(
        val stationName: String,
        val lastUpdate: LocalDateTime,
        val temperature: Double,
        val apparentTemperature: Double,
        val humidity: Int,
        val windSpeed: Double,
        val windText: String,
        val precipitation: Double,
        val daily: List<CmaDailyItem>
    )

    internal data class CmaDailyItem(
        val date: LocalDate,
        val high: Double,
        val low: Double,
        val dayText: String,
        val dayCode: Int,
        val nightText: String,
        val nightCode: Int
    ) {
        val summaryText: String
            get() = when {
                dayText.isBlank() -> nightText
                nightText.isBlank() || dayText == nightText -> dayText
                else -> "${dayText}转${nightText}"
            }
    }

    private fun fetchCmaView(stationId: String): CmaViewData? {
        val request = Request.Builder()
            .url("https://weather.cma.cn/api/weather/view?stationid=$stationId")
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/131.0.0.0")
            .header("Accept", "application/json")
            .get()
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            val body = response.body?.string().orEmpty()
            return parseCmaView(body)
        }
    }

    internal fun parseCmaView(body: String): CmaViewData? {
        val root = runCatching { JsonParser.parseString(body).asJsonObject }.getOrNull() ?: return null
        if (root.int("code") != 0) return null
        val data = root.get("data")?.takeIf { it.isJsonObject }?.asJsonObject ?: return null
        val nowObj = data.get("now")?.takeIf { it.isJsonObject }?.asJsonObject ?: return null
        val locObj = data.get("location")?.takeIf { it.isJsonObject }?.asJsonObject
        val updateStr = data.get("lastUpdate")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
        val lastUpdate = runCatching {
            LocalDateTime.parse(updateStr.trim(), DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm"))
        }.getOrDefault(LocalDateTime.now())
        val windDir = nowObj.get("windDirection")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
        val windScale = nowObj.get("windScale")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
        val windText = listOf(windDir, windScale).filter { it.isNotBlank() }.joinToString(" ")
        val dailyList = data.get("daily")?.takeIf { it.isJsonArray }?.asJsonArray
            ?.mapNotNull { el ->
                val item = el.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
                val dateStr = item.get("date")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
                val date = runCatching {
                    LocalDate.parse(dateStr.trim(), DateTimeFormatter.ofPattern("yyyy/MM/dd"))
                }.getOrNull() ?: return@mapNotNull null
                CmaDailyItem(
                    date = date,
                    high = item.double("high"),
                    low = item.double("low"),
                    dayText = item.get("dayText")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty(),
                    dayCode = item.int("dayCode"),
                    nightText = item.get("nightText")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty(),
                    nightCode = item.int("nightCode")
                )
            }.orEmpty()
        return CmaViewData(
            stationName = locObj?.get("name")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty(),
            lastUpdate = lastUpdate,
            temperature = nowObj.double("temperature"),
            apparentTemperature = nowObj.double("feelst").takeIf { it != 0.0 } ?: nowObj.double("temperature"),
            humidity = nowObj.double("humidity").toInt(),
            windSpeed = nowObj.double("windSpeed"),
            windText = windText,
            precipitation = nowObj.double("precipitation"),
            daily = dailyList
        )
    }

    private fun mergeCmaWithOpenMeteo(
        cma: CmaViewData,
        om: WeatherSnapshot,
        location: WeatherLocation
    ): WeatherSnapshot {
        val today = LocalDate.now()
        val isNight = LocalTime.now().hour !in 6..18
        val todayCma = cma.daily.firstOrNull { it.date == today } ?: cma.daily.firstOrNull()
        val nowCmaCode = if (isNight) todayCma?.nightCode else todayCma?.dayCode
        val nowCmaText = if (isNight) {
            todayCma?.nightText?.ifBlank { todayCma.dayText }.orEmpty()
        } else {
            todayCma?.dayText?.ifBlank { todayCma.nightText }.orEmpty()
        }
        val mappedWmo = nowCmaCode?.let(::cmaCodeToWmo) ?: om.now?.weatherCode ?: 2
        val mergedNow = WeatherNow(
            time = cma.lastUpdate,
            temperature = cma.temperature,
            apparentTemperature = cma.apparentTemperature,
            humidity = cma.humidity,
            windSpeed = cma.windSpeed,
            precipitation = cma.precipitation,
            weatherCode = mappedWmo,
            descriptionOverride = nowCmaText,
            windText = cma.windText
        )
        val cmaByDate = cma.daily.associateBy { it.date }
        val mergedDaily = if (om.daily.isNotEmpty()) {
            om.daily.map { omDay ->
                val cmaDay = cmaByDate[omDay.date]
                if (cmaDay != null) {
                    omDay.copy(
                        weatherCode = cmaCodeToWmo(cmaDay.dayCode),
                        maxTemperature = cmaDay.high,
                        minTemperature = cmaDay.low,
                        descriptionOverride = cmaDay.summaryText
                    )
                } else {
                    omDay
                }
            }
        } else {
            cma.daily.take(3).map { cmaDay ->
                WeatherDaily(
                    date = cmaDay.date,
                    weatherCode = cmaCodeToWmo(cmaDay.dayCode),
                    maxTemperature = cmaDay.high,
                    minTemperature = cmaDay.low,
                    precipitationProbabilityMax = 0,
                    descriptionOverride = cmaDay.summaryText
                )
            }
        }
        return om.copy(
            location = location,
            now = mergedNow,
            daily = mergedDaily,
            fetchedAt = System.currentTimeMillis(),
            sourceLabel = "中国气象局实况（${cma.stationName.ifBlank { "官方站" }}）"
        )
    }

    private fun cmaOnlySnapshot(cma: CmaViewData, location: WeatherLocation): WeatherSnapshot {
        val today = LocalDate.now()
        val isNight = LocalTime.now().hour !in 6..18
        val todayCma = cma.daily.firstOrNull { it.date == today } ?: cma.daily.firstOrNull()
        val nowCode = if (isNight) todayCma?.nightCode ?: 2 else todayCma?.dayCode ?: 2
        val nowText = if (isNight) {
            todayCma?.nightText?.ifBlank { todayCma.dayText }.orEmpty()
        } else {
            todayCma?.dayText?.ifBlank { todayCma.nightText }.orEmpty()
        }
        return WeatherSnapshot(
            location = location,
            now = WeatherNow(
                time = cma.lastUpdate,
                temperature = cma.temperature,
                apparentTemperature = cma.apparentTemperature,
                humidity = cma.humidity,
                windSpeed = cma.windSpeed,
                precipitation = cma.precipitation,
                weatherCode = cmaCodeToWmo(nowCode),
                descriptionOverride = nowText,
                windText = cma.windText
            ),
            hourly = emptyList(),
            daily = cma.daily.take(3).map { d ->
                WeatherDaily(
                    date = d.date,
                    weatherCode = cmaCodeToWmo(d.dayCode),
                    maxTemperature = d.high,
                    minTemperature = d.low,
                    precipitationProbabilityMax = 0,
                    descriptionOverride = d.summaryText
                )
            },
            fetchedAt = System.currentTimeMillis(),
            sourceLabel = "中国气象局实况（${cma.stationName.ifBlank { "官方站" }}）"
        )
    }

    internal fun parseWeather(body: String, location: WeatherLocation): WeatherSnapshot {
        val root = try {
            JsonParser.parseString(body).asJsonObject
        } catch (exception: Exception) {
            throw IOException("天气数据无法解析", exception)
        }
        val isError = root.get("error")
            ?.takeIf { !it.isJsonNull }
            ?.let { runCatching { it.asBoolean }.getOrDefault(false) }
            ?: false
        if (isError) {
            throw IOException(
                root.get("reason")?.takeIf { !it.isJsonNull }?.asString
                    ?: "天气服务返回错误"
            )
        }

        val current = root.get("current")?.takeIf { it.isJsonObject }?.asJsonObject
        val now = current?.let {
            val time = it.localDateTime("time") ?: return@let null
            WeatherNow(
                time = time,
                temperature = it.double("temperature_2m"),
                apparentTemperature = it.double("apparent_temperature"),
                humidity = it.int("relative_humidity_2m"),
                windSpeed = it.double("wind_speed_10m"),
                precipitation = it.double("precipitation"),
                weatherCode = it.int("weather_code")
            )
        }

        val hourlyRoot = root.get("hourly")?.takeIf { it.isJsonObject }?.asJsonObject
        val hourlyTimes = hourlyRoot?.get("time")?.takeIf { it.isJsonArray }?.asJsonArray
        val hourlyTemps = hourlyRoot?.get("temperature_2m")?.takeIf { it.isJsonArray }?.asJsonArray
        val hourlyRain = hourlyRoot?.get("precipitation_probability")?.takeIf { it.isJsonArray }?.asJsonArray
        val hourlyCodes = hourlyRoot?.get("weather_code")?.takeIf { it.isJsonArray }?.asJsonArray
        val hourly = buildList {
            val count = listOfNotNull(
                hourlyTimes?.size(),
                hourlyTemps?.size(),
                hourlyCodes?.size()
            ).minOrNull() ?: 0
            for (index in 0 until count) {
                val time = hourlyTimes?.stringAt(index)
                    ?.let { runCatching { LocalDateTime.parse(it) }.getOrNull() }
                    ?: continue
                add(
                    WeatherHourly(
                        time = time,
                        temperature = hourlyTemps?.doubleAt(index) ?: continue,
                        precipitationProbability = hourlyRain?.intAt(index) ?: 0,
                        weatherCode = hourlyCodes?.intAt(index) ?: 0
                    )
                )
            }
        }

        val dailyRoot = root.get("daily")?.takeIf { it.isJsonObject }?.asJsonObject
        val dailyTimes = dailyRoot?.get("time")?.takeIf { it.isJsonArray }?.asJsonArray
        val dailyCodes = dailyRoot?.get("weather_code")?.takeIf { it.isJsonArray }?.asJsonArray
        val dailyMax = dailyRoot?.get("temperature_2m_max")?.takeIf { it.isJsonArray }?.asJsonArray
        val dailyMin = dailyRoot?.get("temperature_2m_min")?.takeIf { it.isJsonArray }?.asJsonArray
        val dailyRain = dailyRoot?.get("precipitation_probability_max")?.takeIf { it.isJsonArray }?.asJsonArray
        val daily = buildList {
            val count = listOfNotNull(
                dailyTimes?.size(),
                dailyCodes?.size(),
                dailyMax?.size(),
                dailyMin?.size()
            ).minOrNull() ?: 0
            for (index in 0 until count) {
                val date = dailyTimes?.stringAt(index)
                    ?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
                    ?: continue
                add(
                    WeatherDaily(
                        date = date,
                        weatherCode = dailyCodes?.intAt(index) ?: 0,
                        maxTemperature = dailyMax?.doubleAt(index) ?: continue,
                        minTemperature = dailyMin?.doubleAt(index) ?: continue,
                        precipitationProbabilityMax = dailyRain?.intAt(index) ?: 0
                    )
                )
            }
        }

        return WeatherSnapshot(
            location = location,
            now = now,
            hourly = hourly,
            daily = daily,
            fetchedAt = System.currentTimeMillis()
        )
    }

    private fun JsonObject.localDateTime(key: String): LocalDateTime? {
        val text = get(key)?.takeIf { !it.isJsonNull }?.asString ?: return null
        return runCatching { LocalDateTime.parse(text) }.getOrNull()
    }

    private fun JsonObject.double(key: String): Double {
        val value = get(key) ?: return 0.0
        if (value.isJsonNull) return 0.0
        return runCatching { value.asDouble }
            .getOrElse { value.asString.toDoubleOrNull() ?: 0.0 }
    }

    private fun JsonObject.int(key: String): Int {
        val value = get(key) ?: return 0
        if (value.isJsonNull) return 0
        return runCatching { value.asInt }
            .getOrElse { value.asString.toIntOrNull() ?: 0 }
    }

    private fun JsonArray.elementAt(index: Int): JsonElement? =
        if (index in 0 until size()) get(index) else null

    private fun JsonArray.stringAt(index: Int): String? {
        val value = elementAt(index) ?: return null
        if (value.isJsonNull) return null
        return runCatching { value.asString }.getOrNull()
    }

    private fun JsonArray.doubleAt(index: Int): Double? {
        val value = elementAt(index) ?: return null
        if (value.isJsonNull) return null
        return runCatching { value.asDouble }
            .getOrElse { value.asString.toDoubleOrNull() }
    }

    private fun JsonArray.intAt(index: Int): Int? {
        val value = elementAt(index) ?: return null
        if (value.isJsonNull) return null
        return runCatching { value.asInt }
            .getOrElse { value.asString.toIntOrNull() }
    }

    companion object {
        const val CMA_STATION_NANCHANG = "58606"
        const val CMA_STATION_FUZHOU = "58619"

        val GUANGLAN = WeatherLocation(
            name = "南昌 · 广兰校区",
            latitude = 28.718795,
            longitude = 115.825926
        )

        val QINGLAN = WeatherLocation(
            name = "南昌 · 青岚校区",
            latitude = 28.7202,
            longitude = 115.8203
        )

        val FUZHOU = WeatherLocation(
            name = "抚州校区",
            latitude = 27.94705,
            longitude = 116.41202
        )

        /** 坐标在南昌或抚州约 60km 范围内时，自动匹配中国气象局对应官方观测站。 */
        internal fun resolveCmaStationId(location: WeatherLocation): String? {
            if (location.name.contains("抚州")) return CMA_STATION_FUZHOU
            if (location.name.contains("南昌") || location.name.contains("广兰") || location.name.contains("青岚")) {
                return CMA_STATION_NANCHANG
            }
            val dNanchang = kotlin.math.hypot(location.latitude - 28.68, location.longitude - 115.86)
            val dFuzhou = kotlin.math.hypot(location.latitude - 27.95, location.longitude - 116.36)
            return when {
                dNanchang <= 0.65 -> CMA_STATION_NANCHANG
                dFuzhou <= 0.65 -> CMA_STATION_FUZHOU
                else -> null
            }
        }

        /** 中国气象局天气代码 -> WMO 天气代码（用于复用图标与色调映射）。 */
        internal fun cmaCodeToWmo(code: Int): Int = when (code) {
            0 -> 0
            1 -> 2
            2 -> 3
            3 -> 80
            4, 5 -> 95
            6 -> 66
            7 -> 61
            8 -> 63
            9, 10, 11, 12 -> 65
            13, 14, 15, 16, 17 -> 73
            18, 53 -> 45
            19 -> 66
            else -> 2
        }
    }
}

/** WMO 天气代码 → 中文短语。 */
fun weatherDescription(code: Int): String = when (code) {
    0 -> "晴"
    1 -> "大部晴朗"
    2 -> "多云"
    3 -> "阴"
    45, 48 -> "有雾"
    51, 53, 55 -> "毛毛雨"
    56, 57 -> "冻雨"
    61, 63, 65 -> "下雨"
    66, 67 -> "冻雨"
    71, 73, 75, 77 -> "下雪"
    80, 81, 82 -> "阵雨"
    85, 86 -> "阵雪"
    95 -> "雷阵雨"
    96, 99 -> "雷暴伴冰雹"
    else -> "多云"
}

/** 把“08:05”这类课程时间对齐到整点，用于匹配逐小时预报。 */
fun alignHour(timeText: String): LocalTime? =
    runCatching { LocalTime.parse(timeText, DateTimeFormatter.ofPattern("HH:mm")) }
        .getOrNull()
        ?.withMinute(0)
        ?.withSecond(0)
        ?.withNano(0)
