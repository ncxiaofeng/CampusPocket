package com.ecut.campuspocket.data.remote.weather

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * 本地持久化缓存与 SWR 语义测试（纯 JVM，不依赖 Android）。
 */
class WeatherCacheStoreTest {

    private val location = WeatherClient.GUANGLAN
    private var now = 1_700_000_000_000L

    private fun store(storage: WeatherCacheStorage = InMemoryWeatherCacheStorage()) =
        WeatherCacheStore(storage) { now }

    private fun sampleSnapshot(): WeatherSnapshot = WeatherSnapshot(
        location = location,
        now = WeatherNow(
            time = LocalDateTime.of(2026, 12, 7, 12, 25),
            temperature = 19.2,
            apparentTemperature = 18.4,
            humidity = 68,
            windSpeed = 3.8,
            precipitation = 0.0,
            weatherCode = 2,
            descriptionOverride = "多云",
            windText = "东北风 3级",
            cloudCover = 100,
            windGust = 7.6,
            surfacePressure = 1009.3,
            uvIndex = 3.5,
            visibilityKm = 12.0,
            isDay = true,
            source = WeatherSource.NMC
        ),
        hourly = listOf(
            WeatherHourly(
                time = LocalDateTime.of(2026, 12, 7, 12, 0),
                temperature = 20.0,
                precipitationProbability = 10,
                weatherCode = 2,
                precipitation = 0.0
            )
        ),
        daily = listOf(
            WeatherDaily(
                date = LocalDate.of(2026, 12, 7),
                weatherCode = 2,
                maxTemperature = 22.0,
                minTemperature = 11.0,
                precipitationProbabilityMax = 15,
                descriptionOverride = "多云转小雨"
            )
        ),
        fetchedAt = 1_699_500_000_000L,
        sourceLabel = "中央气象台实况（南昌）",
        nowSource = WeatherSource.NMC,
        forecastFetchedAt = 1_699_400_000_000L,
        isStale = false
    )

    @Test
    fun `round trips every field through persistence`() {
        val cache = store()
        cache.writeSnapshot(location, sampleSnapshot())

        val cached = requireNotNull(cache.readSnapshot(location))
        assertEquals(now, cached.savedAtMillis)

        val restored = cached.snapshot
        assertEquals(location, restored.location)
        val now = requireNotNull(restored.now)
        assertEquals(19.2, now.temperature, 0.0001)
        assertEquals(18.4, now.apparentTemperature, 0.0001)
        assertEquals(68, now.humidity)
        assertEquals(3.8, now.windSpeed, 0.0001)
        assertEquals(2, now.weatherCode)
        assertEquals("多云", now.descriptionOverride)
        assertEquals("东北风 3级", now.windText)
        assertEquals(100, now.cloudCover)
        assertEquals(7.6, now.windGust!!, 0.0001)
        assertEquals(1009.3, now.surfacePressure!!, 0.0001)
        assertEquals(3.5, now.uvIndex!!, 0.0001)
        assertEquals(12.0, now.visibilityKm!!, 0.0001)
        assertEquals(true, now.isDay)
        assertEquals(WeatherSource.NMC, now.source)

        assertEquals(1, restored.hourly.size)
        assertEquals(10, restored.hourly[0].precipitationProbability)
        assertEquals(1, restored.daily.size)
        assertEquals("多云转小雨", restored.daily[0].descriptionOverride)

        // 时间戳语义必须分开：fetchedAt 是数据时间，savedAt 是落盘时间
        assertEquals(1_699_500_000_000L, restored.fetchedAt)
        assertEquals(1_699_400_000_000L, restored.forecastFetchedAt)
        assertEquals(WeatherSource.NMC, restored.nowSource)
        assertEquals("中央气象台实况（南昌）", restored.sourceLabel)
    }

    @Test
    fun `per location keys do not collide`() {
        val cache = store()
        cache.writeSnapshot(location, sampleSnapshot())
        cache.writeSnapshot(WeatherClient.FUZHOU, sampleSnapshot())

        assertNotNull(cache.readSnapshot(location))
        assertNotNull(cache.readSnapshot(WeatherClient.FUZHOU))
        assertNull(cache.readSnapshot(WeatherClient.QINGLAN))
    }

    @Test
    fun `damaged cache is treated as absent not as crash`() {
        // 底层存储返回坏 JSON：readSnapshot 必须安静返回 null，绝不把
        // 解析异常抛给天气管线（否则脏数据会让整个首屏崩掉）。
        val badStorage = object : WeatherCacheStorage {
            var value: String? = "not-a-json{{{"
            override fun read(key: String): String? = value
            override fun write(key: String, value: String) {
                this.value = value
            }
            override fun remove(key: String) {
                value = null
            }
        }
        val badCache = WeatherCacheStore(badStorage) { now }
        assertNull(badCache.readSnapshot(location))
        assertNull(badCache.readLatestSnapshot())

        // 外层是合法 JSON 但缺 payload → 同样视为无缓存
        badStorage.value = """{"savedAt":123}"""
        assertNull(badCache.readSnapshot(location))

        // 外层合法、payload 是坏 JSON → 仍视为无缓存
        badStorage.value = """{"savedAt":123,"payload":"{{{ broken"}"""
        assertNull(badCache.readSnapshot(location))
    }

    @Test
    fun `latest snapshot is readable without knowing location`() {
        val cache = store()
        cache.writeLatestSnapshot(sampleSnapshot())
        val latest = requireNotNull(cache.readLatestSnapshot())
        assertEquals(location, latest.location)
        assertEquals(2, latest.now!!.weatherCode)
    }

    @Test
    fun `fingerprint uses stable coordinates not hashcode`() {
        val a = WeatherCacheStore.fingerprint(WeatherClient.GUANGLAN)
        val b = WeatherCacheStore.fingerprint(
            WeatherLocation(
                name = WeatherClient.GUANGLAN.name,
                latitude = WeatherClient.GUANGLAN.latitude,
                longitude = WeatherClient.GUANGLAN.longitude
            )
        )
        // 同一坐标必须得到同一键（跨进程稳定）
        assertEquals(a, b)
        // 不同坐标必须不同键
        assertTrue(a != WeatherCacheStore.fingerprint(WeatherClient.FUZHOU))
        // 坐标最多 4 位小数进入键
        assertTrue(a.contains("28.7188"))
    }

    // ---------------------------------------------------------------------
    // 站号映射 / 省市表缓存
    // ---------------------------------------------------------------------

    @Test
    fun `station mapping persists per city name`() {
        val cache = store()
        assertNull(cache.readStationMapping("南昌"))
        cache.writeStationMapping("南昌", "JmxCz")
        cache.writeStationMapping("抚州", "toCHD")

        assertEquals("JmxCz", cache.readStationMapping("南昌"))
        assertEquals("toCHD", cache.readStationMapping("抚州"))
        assertEquals("JmxCz", cache.readStationMapping("  南昌  "))
        assertNull(cache.readStationMapping("北京"))
    }

    @Test
    fun `province tables honour thirty day ttl`() {
        val cache = store()
        val stations = listOf(
            NmcStation("JmxCz", "江西省", "南昌", "/publish/forecast/AJX/nanchang.html"),
            NmcStation("WQiHO", "江西省", "新建", "/publish/forecast/AJX/xinjian.html")
        )
        cache.writeProvinceTable("AJX", stations)
        cache.writeProvinceList(listOf(NmcProvince("AJX", "江西省", "/publish/forecast/AJX.html")))

        assertEquals(2, cache.readProvinceTable("AJX").size)
        assertEquals("新建", cache.readProvinceTable("AJX")[1].city)
        assertEquals(1, cache.readProvinceList().size)
        assertEquals("江西省", cache.readProvinceList()[0].name)

        // 29 天后仍然有效
        now += 29L * 24 * 60 * 60 * 1000
        assertEquals(2, cache.readProvinceTable("AJX").size)

        // 超过 30 天后过期，必须重新拉取
        now += 2L * 24 * 60 * 60 * 1000
        assertTrue(cache.readProvinceTable("AJX").isEmpty())
        assertTrue(cache.readProvinceList().isEmpty())
    }

    @Test
    fun `stale snapshot keeps original fetched timestamp`() {
        val cache = store()
        cache.writeSnapshot(location, sampleSnapshot())
        val cached = requireNotNull(cache.readSnapshot(location))

        // 模拟「三层全挂 → 标陈旧」：location 换成请求位置，fetchedAt 不变
        val stale = cached.snapshot.copy(location = location, isStale = true)
        assertTrue(stale.isStale)
        assertEquals(1_699_500_000_000L, stale.fetchedAt)
        assertEquals(2, stale.now!!.weatherCode)
        assertFalse(stale.fetchedAt == now)
    }

    @Test
    fun `clear removes only the targeted location`() {
        val cache = store()
        cache.writeSnapshot(location, sampleSnapshot())
        cache.writeSnapshot(WeatherClient.FUZHOU, sampleSnapshot())

        cache.clearSnapshot(location)
        assertNull(cache.readSnapshot(location))
        assertNotNull(cache.readSnapshot(WeatherClient.FUZHOU))
    }
}
