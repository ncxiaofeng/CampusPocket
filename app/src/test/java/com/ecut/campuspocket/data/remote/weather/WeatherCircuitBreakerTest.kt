package com.ecut.campuspocket.data.remote.weather

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 熔断器与站号解析的纯逻辑测试。
 */
class WeatherCircuitBreakerTest {

    @Test
    fun `opens after two consecutive failures and cools down for default window`() {
        var now = 1_000_000L
        val breaker = WeatherCircuitBreaker()

        assertFalse(breaker.isOpen(WeatherSource.NMC, now))

        // 第 1 次失败：不熔断
        breaker.recordFailure(WeatherSource.NMC, now)
        assertEquals(1, breaker.stateOf(WeatherSource.NMC).consecutiveFailures)
        assertFalse(breaker.isOpen(WeatherSource.NMC, now))

        // 第 2 次失败：熔断
        breaker.recordFailure(WeatherSource.NMC, now)
        assertEquals(2, breaker.stateOf(WeatherSource.NMC).consecutiveFailures)
        assertTrue(breaker.isOpen(WeatherSource.NMC, now))

        // 默认冷却窗口必须在任务书要求的 15~30 分钟区间内
        val openUntil = breaker.stateOf(WeatherSource.NMC).openUntilMillis
        val cooldownMinutes = (openUntil - now) / 60_000
        assertTrue(
            "cooldown=$cooldownMinutes min should be within 15..30",
            cooldownMinutes in 15..30
        )
    }

    @Test
    fun `layers are isolated from each other`() {
        var now = 1_000_000L
        val breaker = WeatherCircuitBreaker()
        repeat(2) { breaker.recordFailure(WeatherSource.NMC, now) }

        assertTrue(breaker.isOpen(WeatherSource.NMC, now))
        // L1 熔断不影响 L2 / L3
        assertFalse(breaker.isOpen(WeatherSource.MET_NORWAY, now))
        assertFalse(breaker.isOpen(WeatherSource.OPEN_METEO, now))
    }

    @Test
    fun `cooldown expiry reopens the layer for a probe`() {
        var now = 1_000_000L
        val breaker = WeatherCircuitBreaker()
        repeat(2) { breaker.recordFailure(WeatherSource.NMC, now) }
        assertTrue(breaker.isOpen(WeatherSource.NMC, now))

        // 冷却期最后一刻仍然熔断
        now += WeatherCircuitBreaker.DEFAULT_COOLDOWN_MILLIS - 1
        assertTrue(breaker.isOpen(WeatherSource.NMC, now))

        // 冷却期结束后放行
        now += 2
        assertFalse(breaker.isOpen(WeatherSource.NMC, now))
    }

    @Test
    fun `success clears the counter immediately`() {
        val breaker = WeatherCircuitBreaker()
        breaker.recordFailure(WeatherSource.NMC, 1_000L)
        assertEquals(1, breaker.stateOf(WeatherSource.NMC).consecutiveFailures)

        breaker.recordSuccess(WeatherSource.NMC)
        assertEquals(0, breaker.stateOf(WeatherSource.NMC).consecutiveFailures)
        assertFalse(breaker.isOpen(WeatherSource.NMC, 1_000L))
    }

    @Test
    fun `failure after cooldown keeps accumulating and reopens`() {
        var now = 1_000_000L
        val breaker = WeatherCircuitBreaker()
        repeat(2) { breaker.recordFailure(WeatherSource.NMC, now) }

        now += WeatherCircuitBreaker.DEFAULT_COOLDOWN_MILLIS + 1
        assertFalse(breaker.isOpen(WeatherSource.NMC, now))

        breaker.recordFailure(WeatherSource.NMC, now)
        assertEquals(3, breaker.stateOf(WeatherSource.NMC).consecutiveFailures)
        assertTrue(breaker.isOpen(WeatherSource.NMC, now))
    }

    @Test
    fun `custom threshold and cooldown are honoured`() {
        var now = 0L
        val breaker = WeatherCircuitBreaker(
            failureThreshold = 3,
            cooldownMillis = 15 * 60 * 1000L
        )
        repeat(2) { breaker.recordFailure(WeatherSource.MET_NORWAY, now) }
        assertFalse(breaker.isOpen(WeatherSource.MET_NORWAY, now))

        breaker.recordFailure(WeatherSource.MET_NORWAY, now)
        assertTrue(breaker.isOpen(WeatherSource.MET_NORWAY, now))
        assertEquals(15 * 60 * 1000L, breaker.stateOf(WeatherSource.MET_NORWAY).openUntilMillis)
    }

    @Test
    fun `reset clears one or all layers`() {
        val breaker = WeatherCircuitBreaker()
        repeat(2) { breaker.recordFailure(WeatherSource.NMC, 1L) }
        repeat(2) { breaker.recordFailure(WeatherSource.MET_NORWAY, 1L) }

        breaker.reset(WeatherSource.NMC)
        assertFalse(breaker.isOpen(WeatherSource.NMC, 1L))
        assertTrue(breaker.isOpen(WeatherSource.MET_NORWAY, 1L))

        breaker.reset()
        assertFalse(breaker.isOpen(WeatherSource.MET_NORWAY, 1L))
    }
}

/**
 * 站号解析：缓存命中、Geocoder 匹配、IP 兜底，全部用替身，不联网。
 */
class NmcStationResolverTest {

    private val cache = WeatherCacheStore(InMemoryWeatherCacheStorage())

    private fun provider(
        geocoder: NmcGeocoder = NmcGeocoder.NONE,
        transport: WeatherHttpTransport = FailingTransport
    ) = NmcWeatherProvider(transport, cache, geocoder)

    /** 固定返回给定反地理编码结果的替身。 */
    private fun fixedGeocoder(result: ReverseGeocodeResult?) = object : NmcGeocoder {
        override suspend fun reverse(
            latitude: Double,
            longitude: Double
        ): ReverseGeocodeResult? = result
    }

    /**
     * 记录请求过的 URL，并按 URL 返回预设响应。
     *
     * 注意：必须按 **key 从长到短** 匹配。`/rest/province` 是
     * `/rest/province/AJX` 的前缀，按插入顺序匹配会让省站表请求
     * 错误地拿到省列表的响应。
     */
    private class RecordingTransport(
        private val responses: Map<String, String>
    ) : WeatherHttpTransport {
        val requested = mutableListOf<String>()
        private val ordered = responses.entries.sortedByDescending { it.key.length }

        override suspend fun get(
            url: String,
            headers: Map<String, String>,
            timeoutMillis: Long,
            ifModifiedSince: String?
        ): WeatherHttpResponse {
            requested.add(url)
            val body = ordered.firstOrNull { url.contains(it.key) }?.value
                ?: return WeatherHttpResponse(code = 404, body = "")
            return WeatherHttpResponse(code = 200, body = body)
        }
    }

    private object FailingTransport : WeatherHttpTransport {
        override suspend fun get(
            url: String,
            headers: Map<String, String>,
            timeoutMillis: Long,
            ifModifiedSince: String?
        ): WeatherHttpResponse = WeatherHttpResponse(code = 500, body = "")
    }

    @Test
    fun `known campus mapping wins without any network`() = kotlinx.coroutines.runBlocking {
        val transport = RecordingTransport(emptyMap())
        val resolved = provider(transport = transport)
            .resolveStationId(WeatherClient.GUANGLAN)
        assertEquals("JmxCz", resolved)
        assertEquals("抚州" to "toCHD", "抚州" to provider(transport = transport)
            .resolveStationId(WeatherClient.FUZHOU))
        // 校区命中，一次网络请求都不应发出
        assertTrue(transport.requested.isEmpty())
    }

    @Test
    fun `cached station mapping is used before geocoding`() = kotlinx.coroutines.runBlocking {
        cache.writeStationMapping("测试地点", "CACHED1")
        val geocoder = fixedGeocoder(ReverseGeocodeResult("江西省", "南昌", "新建"))
        val transport = RecordingTransport(emptyMap())
        val resolved = provider(geocoder, transport)
            .resolveStationId(WeatherLocation("测试地点", 30.0, 120.0))
        assertEquals("CACHED1", resolved)
        assertTrue(transport.requested.isEmpty())
    }

    @Test
    fun `geocoder resolves district before city and caches the mapping`() =
        kotlinx.coroutines.runBlocking {
            val geocoder = fixedGeocoder(ReverseGeocodeResult("江西省", "南昌", "新建"))
            val transport = RecordingTransport(
                mapOf(
                    "/rest/province" to """
                        [{"code":"AJX","name":"江西省","url":"/publish/forecast/AJX.html"}]
                    """.trimIndent(),
                    "/rest/province/AJX" to """
                        [
                          {"code":"JmxCz","province":"江西省","city":"南昌","url":"/a"},
                          {"code":"WQiHO","province":"江西省","city":"新建","url":"/b"},
                          {"code":"toCHD","province":"江西省","city":"抚州","url":"/c"}
                        ]
                    """.trimIndent()
                )
            )
            val p = provider(geocoder, transport)
            val resolved = p.resolveStationId(WeatherLocation("未知地点", 28.7, 115.8))

            // 区县「新建」优先于市「南昌」
            assertEquals("WQiHO", resolved)
            // 且已持久化到缓存
            assertEquals("WQiHO", cache.readStationMapping("未知地点"))
        }

    @Test
    fun `falls back to ip position when geocoder unavailable`() = kotlinx.coroutines.runBlocking {
        val transport = RecordingTransport(
            mapOf(
                "/rest/position" to """
                    {"code":"JmxCz","province":"江西省","city":"南昌"}
                """.trimIndent()
            )
        )
        val resolved = provider(NmcGeocoder.NONE, transport)
            .resolveStationId(WeatherLocation("无定位地点", 40.0, 100.0))
        assertEquals("JmxCz", resolved)
        // 必须真的请求了 /rest/position
        assertTrue(transport.requested.any { it.contains("/rest/position") })
    }

    @Test
    fun `returns null when every resolution path fails`() = kotlinx.coroutines.runBlocking {
        val transport = RecordingTransport(
            mapOf(
                "/rest/province" to "[]",
                "/rest/province/AJX" to "[]"
            )
        )
        val resolved = provider(NmcGeocoder.NONE, transport)
            .resolveStationId(WeatherLocation("无法解析", 1.0, 2.0))
        assertNull(resolved)
    }

    @Test
    fun `province matches by name when province list is cached`() = kotlinx.coroutines.runBlocking {
        cache.writeProvinceList(
            listOf(NmcProvince("AJX", "江西省", "/publish/forecast/AJX.html"))
        )
        cache.writeProvinceTable(
            "AJX",
            listOf(
                NmcStation("JmxCz", "江西省", "南昌", "/a"),
                NmcStation("toCHD", "江西省", "抚州", "/c")
            )
        )
        // 有省市表缓存时，只因为 Geocoder 命中省名而解析，一次网络都不发
        val transport = RecordingTransport(
            mapOf("/rest/position" to """{"code":"IMPLICIT","province":"x","city":"y"}""")
        )
        val p = provider(
            fixedGeocoder(ReverseGeocodeResult("江西省", "抚州", "临川")),
            transport
        )
        val resolved = p.resolveStationId(WeatherLocation("某地", 27.9, 116.4))

        // 「临川」不在这份表里 → 退到市「抚州」
        assertEquals("toCHD", resolved)
        assertTrue(transport.requested.isEmpty())
    }
}
