package com.ecut.campuspocket.data.remote.weather

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * 三源解析器的离线测试：直接喂真实形状的 JSON，不联网。
 *
 * 覆盖任务书点名的关键防坑：
 * - nmc `9999` / `-` 哨兵清洗
 * - MET UTC 转本地 + 最近时刻选取 + 昼夜后缀剥离 + next_6_hours 回退
 * - Open-Meteo 只读 current + 虚假降雨纠偏 + 锁定参数
 */
class WeatherProviderParsingTest {

    private val zone = ZoneId.of("Asia/Shanghai")

    private fun nmcProvider() = NmcWeatherProvider(
        transport = NoopTransport,
        cache = WeatherCacheStore(InMemoryWeatherCacheStorage()),
        geocoder = NmcGeocoder.NONE
    )

    private fun metProvider() = MetNorwayWeatherProvider(
        transport = NoopTransport,
        cache = WeatherCacheStore(InMemoryWeatherCacheStorage()),
        userAgent = MetNorwayWeatherProvider.userAgentFor("0.7.6"),
        zoneId = zone
    )

    private fun openMeteoProvider() = OpenMeteoWeatherProvider(transport = NoopTransport)

    /** 永远不该被调用的传输层（这些测试只打纯解析函数）。 */
    private object NoopTransport : WeatherHttpTransport {
        override suspend fun get(
            url: String,
            headers: Map<String, String>,
            timeoutMillis: Long,
            ifModifiedSince: String?
        ): WeatherHttpResponse = error("解析测试不应发起网络请求")
    }

    // ---------------------------------------------------------------------
    // L1 nmc
    // ---------------------------------------------------------------------

    @Test
    fun `nmc real block wins over predict and cleans 9999 sentinels`() {
        // 真实响应形状：real.weather 的 airpressure/img 是 9999 哨兵，
        // 实况温度 19.2 才是观测值（predict 当日是 22/11 的预报值）。
        val body = """
            {
              "real": {
                "station": {"code": "JmxCz", "province": "江西省", "city": "南昌"},
                "publish_time": "2026-12-07 12:25",
                "weather": {
                  "temperature": 19.2,
                  "airpressure": 9999.0,
                  "humidity": 68.0,
                  "rain": 0.0,
                  "info": "-",
                  "img": "9999",
                  "feelst": 18.4
                },
                "wind": {"direct": "东北风", "degree": 57.0, "power": "3级", "speed": 3.8}
              },
              "predict": {
                "detail": [
                  {
                    "date": "2026-12-07",
                    "day": {"weather": {"info": "多云", "img": "1", "temperature": "22"}},
                    "night": {"weather": {"info": "小雨", "img": "7", "temperature": "11"}}
                  }
                ]
              }
            }
        """.trimIndent()

        val data = com.google.gson.JsonParser.parseString(body).asJsonObject
        val observation = requireNotNull(nmcProvider().toObservation(data))

        // 观测温度：用 real 的 19.2，不是 predict 的 22
        assertEquals(19.2, observation.temperature, 0.0001)
        assertEquals(18.4, observation.apparentTemperature!!, 0.0001)
        assertEquals(68, observation.humidity)
        assertEquals(3.8, observation.windSpeed!!, 0.0001)
        assertEquals("东北风 3级", observation.windText)
        // airpressure 9999 → null，严禁进入数值计算
        assertNull(observation.surfacePressure)
        // 实况 img/info 都是哨兵 → 退到当日官方预报现象（白天=多云）
        assertEquals(2, observation.weatherCode)
        assertEquals("南昌", observation.stationName)
        assertEquals(LocalDateTime.of(2026, 12, 7, 12, 25), observation.time)
    }

    @Test
    fun `nmc uses real img code when it is not a sentinel`() {
        val body = """
            {
              "real": {
                "station": {"code": "JmxCz", "city": "南昌"},
                "publish_time": "2026-12-07 12:25",
                "weather": {"temperature": 19.2, "img": "7", "info": "小雨"},
                "wind": {"direct": "东北风", "power": "3级", "speed": 3.8}
              }
            }
        """.trimIndent()
        val data = com.google.gson.JsonParser.parseString(body).asJsonObject
        val observation = requireNotNull(nmcProvider().toObservation(data))
        // img=7 → 小雨(61)，且用实况自己的文案
        assertEquals(61, observation.weatherCode)
        assertEquals("小雨", observation.description)
    }

    @Test
    fun `nmc rejects payload without usable temperature`() {
        val body = """
            {
              "real": {
                "publish_time": "2026-12-07 12:25",
                "weather": {"temperature": 9999.0, "img": "0"}
              }
            }
        """.trimIndent()
        val data = com.google.gson.JsonParser.parseString(body).asJsonObject
        // 温度是哨兵 → 这条实况不可用，交给 L2/L3
        assertNull(nmcProvider().toObservation(data))
    }

    @Test
    fun `nmc daily keeps official high low and joins day night text`() {
        val body = """
            {
              "predict": {
                "detail": [
                  {
                    "date": "2026-12-07",
                    "day": {"weather": {"info": "多云", "img": "1", "temperature": "22"}},
                    "night": {"weather": {"info": "小雨", "img": "7", "temperature": "11"}}
                  },
                  {
                    "date": "2026-12-08",
                    "day": {"weather": {"info": "小雨", "img": "7", "temperature": "11"}},
                    "night": {"weather": {"info": "9999", "img": "9999", "temperature": "9999"}}
                  }
                ]
              }
            }
        """.trimIndent()
        val data = com.google.gson.JsonParser.parseString(body).asJsonObject
        val daily = nmcProvider().parsePredict(data)

        assertEquals(2, daily.size)
        assertEquals(LocalDate.of(2026, 12, 7), daily[0].date)
        assertEquals("多云转小雨", daily[0].summaryText)
        assertEquals(22.0, daily[0].high!!, 0.0001)
        assertEquals(11.0, daily[0].low!!, 0.0001)

        // 次日夜间是哨兵：文案只留白天现象，低温回落成高温
        assertEquals("小雨", daily[1].summaryText)
        assertNull(daily[1].low)
        val day = daily[1].toWeatherDaily()
        assertEquals(11.0, day.maxTemperature, 0.0001)
        assertEquals(11.0, day.minTemperature, 0.0001)
    }

    @Test
    fun `nmc evening sentinel day high never collapses today into the night low`() {
        // 真机 bug 复现：傍晚 17:20 后 nmc 的 day.weather.temperature 变成 "9999"，
        // 夜间 5°，而实况是 9°；旧实现把 5° 同时当成最高/最低温 → 展示 `9° 小雨 5°~5°`。
        val body = """
            {
              "real": {
                "publish_time": "2026-12-13 17:20",
                "weather": {"temperature": 9.0, "img": "7", "info": "小雨"}
              },
              "predict": {
                "detail": [
                  {
                    "date": "2026-12-13",
                    "day": {"weather": {"info": "小雨", "img": "7", "temperature": "9999"}},
                    "night": {"weather": {"info": "小雨", "img": "7", "temperature": "5"}}
                  }
                ]
              },
              "passedchart": [
                {"time": "2026-12-13 10:00", "temperature": 10.0},
                {"time": "2026-12-13 12:00", "temperature": 9.0},
                {"time": "2026-12-13 15:00", "temperature": 8.0}
              ]
            }
        """.trimIndent()
        val data = com.google.gson.JsonParser.parseString(body).asJsonObject
        val provider = nmcProvider()

        // 实况温度仍是 9°，不受官方逐日哨兵影响。
        val observation = requireNotNull(provider.toObservation(data))
        assertEquals(9.0, observation.temperature, 0.0001)

        val daily = provider.parseOfficialDaily(data)
        assertEquals(1, daily.size)
        val today = daily.single()
        // 夜间 5° 保留为最低温，最高温由逐小时 10° 收敛，而不是退回 5°。
        assertEquals(5.0, today.minTemperature, 0.0001)
        assertEquals(10.0, today.maxTemperature, 0.0001)
        assertTrue("min 必须 <= current", today.minTemperature <= 9.0)
        assertTrue("current 必须 <= max", 9.0 <= today.maxTemperature)
        assertTrue("不得再出现 5°~5°", today.maxTemperature > today.minTemperature)
        // 弹窗/列表两条读取路径必须一致（officialDaily 已归一化）。
        val official = observation.officialDaily.single()
        assertEquals(today.minTemperature, official.minTemperature, 0.0001)
        assertEquals(today.maxTemperature, official.maxTemperature, 0.0001)
    }

    @Test
    fun `nmc numeric 9999 day high with string night low is normalized too`() {
        // 数字哨兵 + 字符串温度混合的真实形状；没有 passedchart 时用实况 9° 收敛。
        val body = """
            {
              "real": {
                "publish_time": "2026-12-13 18:05",
                "weather": {"temperature": "9", "img": "7", "info": "小雨"}
              },
              "predict": {
                "detail": [
                  {
                    "date": "2026-12-13",
                    "day": {"weather": {"info": "小雨", "img": "7", "temperature": 9999.0}},
                    "night": {"weather": {"info": "小雨", "img": "7", "temperature": "5"}}
                  }
                ]
              }
            }
        """.trimIndent()
        val data = com.google.gson.JsonParser.parseString(body).asJsonObject
        val today = nmcProvider().parseOfficialDaily(data).single()
        assertEquals(5.0, today.minTemperature, 0.0001)
        assertEquals(9.0, today.maxTemperature, 0.0001)
        assertTrue(today.minTemperature <= 9.0 && 9.0 <= today.maxTemperature)
    }

    @Test
    fun `nmc parses province stations and ip position`() {
        val provinceBody = """
            [
              {"code":"JmxCz","province":"江西省","city":"南昌","url":"/publish/forecast/AJX/nanchang.html"},
              {"code":"WQiHO","province":"江西省","city":"新建","url":"/publish/forecast/AJX/xinjian.html"},
              {"code":"toCHD","province":"江西省","city":"抚州","url":"/publish/forecast/AJX/fuzhou.html"}
            ]
        """.trimIndent()
        val stations = nmcProvider().parseProvinceStations(provinceBody)
        assertEquals(3, stations.size)
        assertEquals("WQiHO", stations[1].code)
        assertEquals("新建", stations[1].city)

        val positionBody = """
            {"code":"JmxCz","province":"江西省","city":"南昌","url":"/publish/forecast/AJX/nanchang.html"}
        """.trimIndent()
        val position = requireNotNull(nmcProvider().parsePosition(positionBody))
        assertEquals("JmxCz", position.code)
        assertEquals("南昌", position.city)
    }

    @Test
    fun `nmc parses publish time format`() {
        assertEquals(
            LocalDateTime.of(2026, 12, 7, 12, 25),
            NmcWeatherProvider.parseNmcDateTime("2026-12-07 12:25")
        )
        assertNull(NmcWeatherProvider.parseNmcDateTime("2026/12/07 12:25"))
        assertNull(NmcWeatherProvider.parseNmcDateTime("9999"))
    }

    @Test
    fun `nmc requires referer user agent and accept headers`() {
        val headers = NmcWeatherProvider.nmcHeaders()
        assertEquals("https://www.nmc.cn/", headers["Referer"])
        assertEquals(
            "Mozilla/5.0 (Linux; Android 16) AppleWebKit/537.36",
            headers["User-Agent"]
        )
        assertEquals("application/json", headers["Accept"])
    }

    // ---------------------------------------------------------------------
    // L2 MET Norway
    // ---------------------------------------------------------------------

    @Test
    fun `met converts utc timeseries to local and picks nearest entry`() {
        // 03:16Z ≈ 11:16 本地（+8）；timeseries 从 04:00Z(=12:00本地) 起算。
        val body = """
            {
              "properties": {
                "meta": {"updated_at": "2026-12-07T01:16:54Z"},
                "timeseries": [
                  {"time":"2026-12-07T04:00:00Z","data":{
                    "instant":{"details":{"air_pressure_at_sea_level":1012.6,"air_temperature":17.5,
                      "cloud_area_fraction":100.0,"relative_humidity":78.8,
                      "wind_from_direction":22.6,"wind_speed":4.2}},
                    "next_1_hours":{"summary":{"symbol_code":"cloudy"},"details":{"precipitation_amount":0.0}}
                  }},
                  {"time":"2026-12-07T05:00:00Z","data":{
                    "instant":{"details":{"air_pressure_at_sea_level":1012.0,"air_temperature":17.5,
                      "cloud_area_fraction":100.0,"relative_humidity":73.5,
                      "wind_from_direction":17.2,"wind_speed":4.4}},
                    "next_1_hours":{"summary":{"symbol_code":"cloudy"},"details":{"precipitation_amount":0.0}}
                  }},
                  {"time":"2026-12-07T06:00:00Z","data":{
                    "instant":{"details":{"air_temperature":14.0,"relative_humidity":73.8,
                      "cloud_area_fraction":100.0,"wind_speed":6.6,"wind_from_direction":3.0}},
                    "next_1_hours":{"summary":{"symbol_code":"lightrain"},"details":{"precipitation_amount":0.2}}
                  }}
                ]
              }
            }
        """.trimIndent()

        val series = requireNotNull(metProvider().parseSeries(body))
        assertEquals(3, series.size)
        // UTC 04:00Z → 本地 12:00
        assertEquals(LocalDateTime.of(2026, 12, 7, 12, 0), series[0].time)
        assertEquals(LocalDateTime.of(2026, 12, 7, 14, 0), series[2].time)

        // 当前时刻本地 12:30 → 应选本地 12:00 那条（最近），而不是 14:00
        val nowLocal = LocalDateTime.of(2026, 12, 7, 12, 30)
        val nowMillis = nowLocal.atZone(zone).toInstant().toEpochMilli()
        val nearest = requireNotNull(metProvider().pickNearest(series, nowMillis))
        assertEquals(LocalDateTime.of(2026, 12, 7, 12, 0), nearest.time)
        assertEquals(17.5, nearest.temperature!!, 0.0001)
    }

    @Test
    fun `met observation strips suffix and stores day night flag separately`() {
        val body = """
            {
              "properties": {"timeseries": [
                {"time":"2026-12-07T04:00:00Z","data":{
                  "instant":{"details":{"air_temperature":17.5,"relative_humidity":78.8,
                    "cloud_area_fraction":100.0,"wind_from_direction":22.6,"wind_speed":4.2}},
                  "next_1_hours":{"summary":{"symbol_code":"clearsky_night"}}
                }}
              ]}
            }
        """.trimIndent()
        val series = requireNotNull(metProvider().parseSeries(body))
        val nowMillis = LocalDateTime.of(2026, 12, 7, 12, 0)
            .atZone(zone).toInstant().toEpochMilli()
        val observation = requireNotNull(metProvider().toObservation(series, nowMillis))

        // 剥离 _night 后 clearsky → 晴(0)
        assertEquals(0, observation.weatherCode)
        // 昼夜标记单独保存
        assertEquals(false, observation.isDay)
    }

    @Test
    fun `met falls back to next_6_hours when next_1_hours absent`() {
        val body = """
            {
              "properties": {"timeseries": [
                {"time":"2026-12-09T13:00:00Z","data":{
                  "instant":{"details":{"air_temperature":6.3,"relative_humidity":89.5,
                    "cloud_area_fraction":100.0,"wind_speed":4.5,"wind_from_direction":12.1}},
                  "next_1_hours":{"summary":{"symbol_code":"cloudy"}}
                }},
                {"time":"2026-12-09T18:00:00Z","data":{
                  "instant":{"details":{"air_temperature":6.2,"relative_humidity":85.1,
                    "cloud_area_fraction":100.0,"wind_speed":4.1,"wind_from_direction":4.8}},
                  "next_12_hours":{"summary":{"symbol_code":"partlycloudy_day"}},
                  "next_6_hours":{"summary":{"symbol_code":"cloudy"},"details":{"precipitation_amount":0.1}}
                }}
              ]}
            }
        """.trimIndent()
        val series = requireNotNull(metProvider().parseSeries(body))
        assertEquals(2, series.size)
        // 第二条没有 next_1_hours → 回退到 next_6_hours 的 cloudy
        assertFalse(series[1].hasNext1Hours)
        assertEquals("cloudy", series[1].symbolCode)
        assertEquals(0.1, series[1].precipitationAmount!!, 0.0001)
        // 不应误取 next_12_hours 的 partlycloudy_day
        assertEquals(3, WeatherCodeMapper.metToWmo(series[1].symbolCode))
    }

    @Test
    fun `met forecast skips 6h entries from hourly series`() {
        val body = """
            {
              "properties": {"timeseries": [
                {"time":"2026-12-07T04:00:00Z","data":{
                  "instant":{"details":{"air_temperature":17.5,"wind_speed":4.2}},
                  "next_1_hours":{"summary":{"symbol_code":"cloudy"}}
                }},
                {"time":"2026-12-10T06:00:00Z","data":{
                  "instant":{"details":{"air_temperature":7.6,"wind_speed":3.5}},
                  "next_6_hours":{"summary":{"symbol_code":"cloudy"}}
                }}
              ]}
            }
        """.trimIndent()
        val series = requireNotNull(metProvider().parseSeries(body))
        val forecast = metProvider().toForecast(series)
        // 逐小时只保留有 1h 分辨率的条目
        assertEquals(1, forecast.hourly.size)
        // 逐日按本地日期聚合
        assertEquals(2, forecast.daily.size)
    }

    @Test
    fun `met builds url with at most four decimals and required user agent`() {
        val url = metProvider().buildUrl(
            WeatherLocation("测试", 28.718795123, 115.825926456)
        )
        assertTrue(url.startsWith("https://api.met.no/weatherapi/locationforecast/2.0/compact"))
        assertTrue("url should clamp lat: $url", url.contains("lat=28.7188"))
        assertTrue("url should clamp lon: $url", url.contains("lon=115.8259"))
        assertFalse("must not leak extra decimals: $url", url.contains("28.7187951"))

        val headers = MetNorwayWeatherProvider.metHeaders(
            MetNorwayWeatherProvider.userAgentFor("0.7.6")
        )
        assertEquals(
            "CampusPocket/0.7.6 (https://github.com/ncxiaofeng/CampusPocket)",
            headers["User-Agent"]
        )
        assertEquals("application/json", headers["Accept"])
    }

    @Test
    fun `met user agent never falls back to default okhttp`() {
        val ua = MetNorwayWeatherProvider.userAgentFor("0.7.6")
        assertTrue(ua.startsWith("CampusPocket/"))
        assertTrue(ua.contains("(https://github.com/ncxiaofeng/CampusPocket)"))
        assertFalse(ua.contains("okhttp", ignoreCase = true))
    }

    // ---------------------------------------------------------------------
    // L3 Open-Meteo
    // ---------------------------------------------------------------------

    @Test
    fun `open meteo locks required query parameters`() {
        val url = openMeteoProvider().buildUrl(
            WeatherLocation("测试", 28.718795123, 115.825926456)
        )
        assertTrue(url.contains("models=ecmwf_ifs025"))
        assertTrue(url.contains("timezone=auto"))
        assertTrue(url.contains("wind_speed_unit=ms"))
        assertTrue(url.contains("latitude=28.7188"))
        assertTrue(url.contains("longitude=115.8259"))
        // 绝不出现更高精度坐标
        assertFalse(url.contains("28.7187951"))
        // 精简字段：必须含任务书点名的物理量
        listOf(
            "temperature_2m", "apparent_temperature", "relative_humidity_2m", "is_day",
            "precipitation", "rain", "showers", "snowfall", "weather_code", "cloud_cover",
            "surface_pressure", "wind_speed_10m", "wind_direction_10m", "wind_gusts_10m"
        ).forEach { field ->
            assertTrue("current fields must contain $field", url.contains(field))
        }
        // 可缺失字段也要请求（拿到就是可选补充）
        assertTrue(url.contains("uv_index"))
        assertTrue(url.contains("visibility"))
    }

    @Test
    fun `open meteo observation reads current not hourly zero`() {
        val body = """
            {
              "current": {
                "time": "2026-12-07T12:45",
                "temperature_2m": 17.8,
                "apparent_temperature": 17.5,
                "relative_humidity_2m": 79,
                "is_day": 1,
                "precipitation": 0.0,
                "weather_code": 3,
                "cloud_cover": 100,
                "surface_pressure": 1009.3,
                "wind_speed_10m": 3.14,
                "wind_direction_10m": 22,
                "wind_gusts_10m": 7.6,
                "uv_index": null,
                "visibility": null
              },
              "hourly": {
                "time": ["2026-12-07T00:00", "2026-12-07T12:00"],
                "temperature_2m": [21.3, 17.5],
                "precipitation_probability": [72, 80],
                "weather_code": [51, 3]
              }
            }
        """.trimIndent()
        val root = com.google.gson.JsonParser.parseString(body).asJsonObject
        val observation = requireNotNull(openMeteoProvider().parseObservation(root))

        // 必须是 current 的 17.8，不是 hourly[0] 的 21.3
        assertEquals(17.8, observation.temperature, 0.0001)
        assertEquals(LocalDateTime.of(2026, 12, 7, 12, 45), observation.time)
        assertEquals(79, observation.humidity)
        assertEquals(100, observation.cloudCover)
        assertEquals(7.6, observation.windGust!!, 0.0001)
        assertEquals(1009.3, observation.surfacePressure!!, 0.0001)
        assertEquals(true, observation.isDay)
        // 缺失物理量保持 null
        assertNull(observation.uvIndex)
        assertNull(observation.visibilityKm)
    }

    @Test
    fun `open meteo converts visibility meters to km`() {
        val body = """
            {"current":{"time":"2026-12-07T12:45","temperature_2m":17.8,
              "precipitation":0.0,"weather_code":0,"cloud_cover":0,
              "visibility":12000,"uv_index":3.5}}
        """.trimIndent()
        val root = com.google.gson.JsonParser.parseString(body).asJsonObject
        val observation = requireNotNull(openMeteoProvider().parseObservation(root))
        assertEquals(12.0, observation.visibilityKm!!, 0.0001)
        assertEquals(3.5, observation.uvIndex!!, 0.0001)
    }

    @Test
    fun `open meteo forecast parses hourly and daily`() {
        val body = """
            {
              "current": {"time":"2026-12-07T12:45","temperature_2m":17.8,
                "precipitation":0.0,"weather_code":3,"cloud_cover":100},
              "hourly": {
                "time": ["2026-12-07T12:00","2026-12-07T13:00"],
                "temperature_2m": [17.5,17.9],
                "precipitation_probability": [80,55],
                "weather_code": [3,51],
                "precipitation": [0.0,0.0]
              },
              "daily": {
                "time": ["2026-12-07","2026-12-08"],
                "weather_code": [53,51],
                "temperature_2m_max": [21.7,11.4],
                "temperature_2m_min": [11.6,7.8],
                "precipitation_probability_max": [100,100]
              }
            }
        """.trimIndent()
        val root = com.google.gson.JsonParser.parseString(body).asJsonObject
        val forecast = openMeteoProvider().parseForecast(root)

        assertEquals(2, forecast.hourly.size)
        assertEquals(17.5, forecast.hourly[0].temperature, 0.0001)
        assertEquals(LocalDateTime.of(2026, 12, 7, 12, 0), forecast.hourly[0].time)
        assertEquals(2, forecast.daily.size)
        assertEquals(LocalDate.of(2026, 12, 7), forecast.daily[0].date)
        assertEquals(21.7, forecast.daily[0].maxTemperature, 0.0001)
        assertEquals(100, forecast.daily[0].precipitationProbabilityMax)
    }

    @Test
    fun `open meteo forecast carries current as physics supplement`() = kotlinx.coroutines.runBlocking {
        // fetchForecast 必须把 current 一并解析回 physics（供 L1 补缺）
        val payload = """
            {
              "current": {"time":"2026-12-07T12:45","temperature_2m":17.8,
                "precipitation":0.0,"weather_code":0,"cloud_cover":35,
                "wind_gusts_10m":8.1,"surface_pressure":1009.3},
              "hourly": {"time":["2026-12-07T12:00"],"temperature_2m":[17.5],
                "precipitation_probability":[0],"weather_code":[0]},
              "daily": {"time":["2026-12-07"],"weather_code":[0],
                "temperature_2m_max":[21.7],"temperature_2m_min":[11.6],
                "precipitation_probability_max":[0]}
            }
        """.trimIndent()

        val transport = FixedTransport(
            WeatherHttpResponse(code = 200, body = payload)
        )
        val provider = OpenMeteoWeatherProvider(transport)
        val forecast = requireNotNull(provider.fetchForecast(WeatherClient.GUANGLAN))
        val physics = requireNotNull(forecast.physics)

        assertEquals(WeatherSource.OPEN_METEO, physics.source)
        assertEquals(35, physics.cloudCover)
        assertEquals(8.1, physics.windGust!!, 0.0001)
        assertEquals(17.8, physics.temperature, 0.0001)
    }

    @Test
    fun `open meteo rejects error payloads`() = kotlinx.coroutines.runBlocking {
        val transport = FixedTransport(
            WeatherHttpResponse(
                code = 200,
                body = """{"error":true,"reason":"Cannot initialize WeatherVariable"}"""
            )
        )
        assertNull(OpenMeteoWeatherProvider(transport).fetchObservation(WeatherClient.GUANGLAN))
    }

    // ---------------------------------------------------------------------
    // 网络层失败语义
    // ---------------------------------------------------------------------

    @Test
    fun `http failure surfaces as IOException and 304 is not failure`() {
        // httpFailure 的返回类型本身就是 IOException（熔断器按 IOException 累加失败）
        val error: java.io.IOException = httpFailure("https://example.test", 403)
        assertTrue(error.message!!.contains("403"))
        assertTrue(error.message!!.contains("https://example.test"))

        assertTrue(notModifiedMarker("https://example.test", 304))
        assertFalse(notModifiedMarker("https://example.test", 200))
    }

    /** 固定响应的传输层。 */
    private class FixedTransport(
        private val response: WeatherHttpResponse
    ) : WeatherHttpTransport {
        override suspend fun get(
            url: String,
            headers: Map<String, String>,
            timeoutMillis: Long,
            ifModifiedSince: String?
        ): WeatherHttpResponse = response
    }
}
