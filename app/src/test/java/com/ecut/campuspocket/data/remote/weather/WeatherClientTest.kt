package com.ecut.campuspocket.data.remote.weather

import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalTime

/**
 * 门面层测试：保持对旧消费接口的兼容性 + Open-Meteo 解析口径。
 */
class WeatherClientTest {

    private val client = WeatherClient(OkHttpClient())

    @Test
    fun `parses current hourly and daily weather`() {
        val snapshot = client.parseWeather(SAMPLE, WeatherClient.GUANGLAN)

        val now = snapshot.now
        assertNotNull(now)
        assertEquals(24.1, now!!.temperature, 0.001)
        assertEquals(65, now.humidity)
        assertEquals(0, now.weatherCode)
        // 新增字段：Open-Meteo 的云量/阵风等可空物理量
        assertEquals(100, now.cloudCover)

        assertEquals(3, snapshot.hourly.size)
        assertEquals(22.0, snapshot.hourly[0].temperature, 0.001)
        assertEquals(10, snapshot.hourly[0].precipitationProbability)
        assertEquals(LocalTime.of(8, 0), snapshot.hourly[0].time.toLocalTime())

        assertEquals(2, snapshot.daily.size)
        // v4：实况 24.1° 必须落在今日区间内，因此最高温由官方 24.0° 收敛到 24.1°，
        // 不允许出现「实时 24.1° 却显示 18°~24°」这种自相矛盾的展示。
        assertEquals(24.1, snapshot.daily[0].maxTemperature, 0.001)
        assertEquals(18.0, snapshot.daily[0].minTemperature, 0.001)
        assertTrue(snapshot.daily[0].minTemperature <= 24.1)
        assertTrue(24.1 <= snapshot.daily[0].maxTemperature)
        assertEquals(6, snapshot.daily[0].precipitationProbabilityMax)
    }

    @Test
    fun `tolerates missing optional arrays`() {
        val json = """
            {
              "current": {
                "time": "2026-10-25T16:00",
                "temperature_2m": 20.5,
                "apparent_temperature": 21.0,
                "relative_humidity_2m": 70,
                "wind_speed_10m": 8.0,
                "precipitation": 0,
                "weather_code": 3
              },
              "hourly": {
                "time": ["2026-10-25T16:00"],
                "temperature_2m": [20.5],
                "weather_code": [3]
              }
            }
        """.trimIndent()

        val snapshot = client.parseWeather(json, WeatherClient.GUANGLAN)

        assertEquals(1, snapshot.hourly.size)
        assertEquals(0, snapshot.hourly[0].precipitationProbability)
        assertTrue(snapshot.daily.isEmpty())
        // 缺失的可空物理量必须保持 null，不能用 0 冒充
        assertNull(snapshot.now!!.cloudCover)
        assertNull(snapshot.now!!.windGust)
        assertNull(snapshot.now!!.uvIndex)
    }

    @Test
    fun `reads current object not hourly zero`() {
        // 午间响应：current 是 24.1°C，而 hourly[0] 是当天 00:00 的 10.0°C。
        // 旧实现误读 hourly[0] 会显示凌晨温度，这里锁死必须取 current。
        val json = """
            {
              "current": {
                "time": "2026-10-25T13:00",
                "temperature_2m": 24.1,
                "apparent_temperature": 25.0,
                "relative_humidity_2m": 65,
                "precipitation": 0.0,
                "weather_code": 0,
                "cloud_cover": 10,
                "wind_speed_10m": 3.1
              },
              "hourly": {
                "time": ["2026-10-25T00:00", "2026-10-25T13:00"],
                "temperature_2m": [10.0, 24.1],
                "precipitation_probability": [0, 0],
                "weather_code": [0, 0]
              }
            }
        """.trimIndent()

        val now = client.parseWeather(json, WeatherClient.GUANGLAN).now!!
        assertEquals(24.1, now.temperature, 0.001)
        assertEquals(LocalTime.of(13, 0), now.time.toLocalTime())
    }

    @Test
    fun `applies false rain correction on open meteo current`() {
        val json = """
            {
              "current": {
                "time": "2026-12-07T12:00",
                "temperature_2m": 18.0,
                "apparent_temperature": 17.0,
                "relative_humidity_2m": 40,
                "precipitation": 0.05,
                "weather_code": 51,
                "cloud_cover": 15,
                "wind_speed_10m": 2.0
              }
            }
        """.trimIndent()

        val now = client.parseWeather(json, WeatherClient.GUANGLAN).now!!
        // 干旱 + 无云 → 纠偏成晴
        assertEquals(0, now.weatherCode)
        assertEquals("晴", now.descriptionOverride)
    }

    @Test
    fun `maps wmo codes and aligns course start hour`() {
        assertEquals("晴", weatherDescription(0))
        assertEquals("雷阵雨", weatherDescription(95))
        assertEquals("阵雪", weatherDescription(85))
        assertEquals(LocalTime.of(8, 0), alignHour("08:00"))
        assertEquals(LocalTime.of(14, 0), alignHour("14:00"))
        assertNull(alignHour("--:--"))
    }

    @Test
    fun `resolves known campus station ids without network`() {
        assertEquals(
            WeatherClient.CMA_STATION_NANCHANG,
            WeatherClient.resolveCmaStationId(WeatherClient.GUANGLAN)
        )
        assertEquals(
            WeatherClient.CMA_STATION_NANCHANG,
            WeatherClient.resolveCmaStationId(WeatherClient.QINGLAN)
        )
        assertEquals(
            WeatherClient.CMA_STATION_FUZHOU,
            WeatherClient.resolveCmaStationId(WeatherClient.FUZHOU)
        )
        assertNull(WeatherClient.resolveCmaStationId(WeatherLocation("北京", 39.9, 116.4)))
    }

    @Test
    fun `exposes cached snapshot accessor without network`() {
        // 没有写入过缓存时必须返回 null，且绝不能抛异常
        assertNull(client.cachedSnapshot(WeatherClient.GUANGLAN))
    }

    @Test
    fun `fetch throws only when no cache and all layers unavailable`() = kotlinx.coroutines.runBlocking {
        // 注入「永远失败」的传输层，才能真正模拟三层全挂：
        // 若用带真实 OkHttp 的客户端，provider 会按各自 2s/3s/4s 预算
        // 覆盖掉外层 1ms 超时，测试反而联网成功。
        val alwaysFailing = object : WeatherHttpTransport {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMillis: Long,
                ifModifiedSince: String?
            ): WeatherHttpResponse = WeatherHttpResponse(code = 503, body = "")
        }
        val offline = WeatherClient(
            transport = alwaysFailing,
            context = null,
            versionName = "test"
        )

        // load 不抛异常，只返回 null（三层全挂 + 无缓存）
        val loadResult = runCatching { offline.load(WeatherClient.GUANGLAN) { } }
        assertTrue(loadResult.isSuccess)
        assertNull(loadResult.getOrNull())

        // 只有这种情况下 fetch() 才允许抛 WeatherUnavailableException
        val fetchResult = runCatching { offline.fetch(WeatherClient.GUANGLAN) }
        assertTrue(fetchResult.isFailure)
        assertTrue(fetchResult.exceptionOrNull() is WeatherUnavailableException)
    }

    @Test
    fun `new snapshot fields have defaults so old consumers compile`() {
        val snapshot = WeatherSnapshot(
            location = WeatherClient.GUANGLAN,
            now = null,
            hourly = emptyList(),
            daily = emptyList(),
            fetchedAt = 1L
        )
        // 全部新增字段都必须有默认值
        assertEquals("Open-Meteo 预报", snapshot.sourceLabel)
        assertNull(snapshot.nowSource)
        assertEquals(0L, snapshot.forecastFetchedAt)
        assertFalse(snapshot.isStale)

        val now = WeatherNow(
            time = java.time.LocalDateTime.of(2026, 1, 1, 0, 0),
            temperature = 1.0,
            apparentTemperature = 1.0,
            humidity = 1,
            windSpeed = 1.0,
            precipitation = 0.0,
            weatherCode = 0
        )
        assertEquals("", now.descriptionOverride)
        assertEquals("", now.windText)
        assertNull(now.cloudCover)
        assertNull(now.source)
    }

    private companion object {
        val SAMPLE = """
            {
              "latitude": 28.7,
              "longitude": 115.8,
              "timezone": "Asia/Shanghai",
              "current": {
                "time": "2026-10-25T16:00",
                "temperature_2m": 24.1,
                "relative_humidity_2m": 65,
                "apparent_temperature": 25.0,
                "precipitation": 0.0,
                "weather_code": 0,
                "wind_speed_10m": 10.7,
                "cloud_cover": 100
              },
              "hourly": {
                "time": ["2026-10-25T08:00", "2026-10-25T09:00", "2026-10-25T10:00"],
                "temperature_2m": [22.0, 23.0, 24.0],
                "precipitation_probability": [10, 5, null],
                "weather_code": [0, 1, 2]
              },
              "daily": {
                "time": ["2026-10-25", "2026-10-26"],
                "weather_code": [0, 3],
                "temperature_2m_max": [24.0, 26.0],
                "temperature_2m_min": [18.0, 18.0],
                "precipitation_probability_max": [6, 0]
              }
            }
        """.trimIndent()
    }
}
