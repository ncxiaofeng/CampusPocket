package com.ecut.campuspocket.data.remote.weather

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.concurrent.atomic.AtomicInteger

/**
 * 聚合管线的行为测试：
 * - 缓存先行 / 陈旧兜底
 * - L1 防覆盖锁
 * - 熔断冷却（跳过被熔断层，耗时不叠加）
 * - 双线并发（非串行）
 */
class WeatherRepositoryTest {

    private val location = WeatherClient.GUANGLAN

    // ---------------------------------------------------------------------
    // 测试替身
    // ---------------------------------------------------------------------

    /** 可编排行为的 provider 替身。 */
    private class FakeProvider(
        override val source: WeatherSource,
        override val timeoutMillis: Long = 1000L,
        var observation: ProviderObservation? = null,
        var forecast: ProviderForecast? = null,
        /** 模拟超时/解析异常；为 true 时直接抛异常。 */
        var throwOnFetch: Boolean = false,
        /** 模拟单次请求耗时（毫秒），用于并发断言。 */
        var fetchDelayMillis: Long = 0L
    ) : WeatherProvider {
        val observationCalls = AtomicInteger(0)
        val forecastCalls = AtomicInteger(0)

        override suspend fun fetchObservation(location: WeatherLocation): ProviderObservation? {
            observationCalls.incrementAndGet()
            if (fetchDelayMillis > 0) delay(fetchDelayMillis)
            if (throwOnFetch) throw java.io.IOException("模拟超时")
            return observation
        }

        override suspend fun fetchForecast(location: WeatherLocation): ProviderForecast? {
            forecastCalls.incrementAndGet()
            if (fetchDelayMillis > 0) delay(fetchDelayMillis)
            if (throwOnFetch) throw java.io.IOException("模拟超时")
            // 忠实模拟真实 provider：预报响应里同时带回 current/timeseries 的物理量，
            // 供合并阶段给 L1 补缺（WeatherRepository 只从 forecast.physics 取补充值）。
            return forecast?.let { it.copy(physics = it.physics ?: observation) }
        }
    }

    private fun observation(
        source: WeatherSource,
        code: Int = 0,
        temperature: Double = 19.5,
        description: String = "晴",
        cloudCover: Int? = null,
        humidity: Int? = 60,
        windText: String = "",
        stationName: String = ""
    ) = ProviderObservation(
        source = source,
        time = LocalDateTime.of(2026, 12, 7, 12, 25),
        temperature = temperature,
        apparentTemperature = temperature + 1,
        humidity = humidity,
        windSpeed = 3.8,
        precipitation = 0.0,
        weatherCode = code,
        description = description,
        windText = windText,
        cloudCover = cloudCover,
        stationName = stationName
    )

    private fun dailyForecast(date: LocalDate = LocalDate.of(2026, 12, 7)) = ProviderForecast(
        source = WeatherSource.OPEN_METEO,
        hourly = listOf(
            WeatherHourly(
                time = LocalDateTime.of(2026, 12, 7, 12, 0),
                temperature = 20.0,
                precipitationProbability = 10,
                weatherCode = 0
            )
        ),
        daily = listOf(
            WeatherDaily(
                date = date,
                weatherCode = 0,
                maxTemperature = 22.0,
                minTemperature = 11.0,
                precipitationProbabilityMax = 10
            )
        ),
        fetchedAt = 1_700_000_000_000L
    )

    private fun buildRepository(
        nmc: FakeProvider,
        met: FakeProvider,
        openMeteo: FakeProvider,
        storage: WeatherCacheStorage = InMemoryWeatherCacheStorage(),
        clock: () -> Long = { 1_700_000_000_000L }
    ): Triple<WeatherRepository, WeatherCacheStore, WeatherCircuitBreaker> {
        val cache = WeatherCacheStore(storage, clock)
        val breaker = WeatherCircuitBreaker()
        val repository = WeatherRepository(
            nmc = nmc,
            met = met,
            openMeteo = openMeteo,
            cache = cache,
            breaker = breaker,
            clock = clock
        )
        return Triple(repository, cache, breaker)
    }

    // ---------------------------------------------------------------------
    // 1. L1 防覆盖锁
    // ---------------------------------------------------------------------

    @Test
    fun `L1 lock keeps nmc clear sky even when open meteo reports light rain`() = runBlocking {
        // L1：晴天，19.5°C，官方站「新建」
        val nmc = FakeProvider(
            source = WeatherSource.NMC,
            observation = observation(
                source = WeatherSource.NMC,
                code = 0,
                temperature = 19.5,
                description = "晴",
                windText = "东北风 3级",
                stationName = "新建"
            )
        )
        // L2 不可用（让 L1 成功被采纳）
        val met = FakeProvider(source = WeatherSource.MET_NORWAY, throwOnFetch = true)
        // L3：并发返回「小雨」，并带一个 L1 没有的物理量（云量 85）
        val openMeteo = FakeProvider(
            source = WeatherSource.OPEN_METEO,
            observation = observation(
                source = WeatherSource.OPEN_METEO,
                code = 61,
                temperature = 25.0,
                description = "下雨",
                cloudCover = 85
            ),
            forecast = dailyForecast()
        )

        val (repository, _, _) = buildRepository(nmc, met, openMeteo)
        val snapshot = repository.refresh(location, forceRefresh = true)
        assertNotNull(snapshot)

        val now = requireNotNull(snapshot!!.now)
        // 关键断言：天气现象与温度锁死以 L1 为准，绝不被 L3 覆盖
        assertEquals(0, now.weatherCode)
        assertEquals(19.5, now.temperature, 0.0001)
        assertEquals("晴", now.descriptionOverride)
        assertEquals("东北风 3级", now.windText)
        // 来源标签指向 L1
        assertEquals(WeatherSource.NMC, now.source)
        assertEquals(WeatherSource.NMC, snapshot.nowSource)
        assertTrue(snapshot.sourceLabel.contains("中央气象台"))
        assertTrue(snapshot.sourceLabel.contains("新建"))
        // 同时保留 L3 补充的物理量（只补缺）
        assertEquals(85, now.cloudCover)
    }

    @Test
    fun `L1 lock does not overwrite L1 own physical values`() = runBlocking {
        val nmc = FakeProvider(
            source = WeatherSource.NMC,
            observation = observation(
                source = WeatherSource.NMC, code = 3, cloudCover = 40
            ).copy(surfacePressure = 1010.0)
        )
        val met = FakeProvider(source = WeatherSource.MET_NORWAY, throwOnFetch = true)
        val openMeteo = FakeProvider(
            source = WeatherSource.OPEN_METEO,
            observation = observation(
                source = WeatherSource.OPEN_METEO, code = 0, cloudCover = 99
            ).copy(surfacePressure = 999.9),
            forecast = dailyForecast()
        )

        val (repository, _, _) = buildRepository(nmc, met, openMeteo)
        val now = requireNotNull(repository.refresh(location, forceRefresh = true)!!.now)

        // L1 已有的值不被 L3 覆盖
        assertEquals(3, now.weatherCode)
        assertEquals(40, now.cloudCover)
        assertEquals(1010.0, now.surfacePressure!!, 0.0001)
    }

    // ---------------------------------------------------------------------
    // 2. 熔断冷却
    // ---------------------------------------------------------------------

    @Test
    fun `opens L1 breaker after two failures and third call skips L1 without its timeout`() =
        runBlocking {
            // L1 每次请求都「超时」，且单次耗时 200ms（模拟它的 2000ms 预算开销）。
            // 取 200ms 而不是很小的值，是为了让「第 3 次耗时不叠加 L1」的断言
            // 有足够大的区分度，不会因为协程调度抖动而假失败。
            val nmc = FakeProvider(
                source = WeatherSource.NMC,
                throwOnFetch = true,
                fetchDelayMillis = 200L
            )
            val met = FakeProvider(
                source = WeatherSource.MET_NORWAY,
                observation = observation(source = WeatherSource.MET_NORWAY, code = 3),
                forecast = ProviderForecast(
                    source = WeatherSource.MET_NORWAY,
                    hourly = dailyForecast().hourly,
                    daily = dailyForecast().daily
                )
            )
            val openMeteo = FakeProvider(
                source = WeatherSource.OPEN_METEO,
                observation = observation(source = WeatherSource.OPEN_METEO, code = 3)
            )

            val (repository, _, breaker) = buildRepository(nmc, met, openMeteo)
            val nowMillis = { 1_700_000_000_000L }

            // 第 1 次：L1 失败 → 熔断计数 1（未熔断）
            repository.refresh(location, forceRefresh = true)
            assertEquals(1, breaker.stateOf(WeatherSource.NMC).consecutiveFailures)
            assertFalse(breaker.isOpen(WeatherSource.NMC, nowMillis()))
            assertEquals(1, nmc.observationCalls.get())

            // 第 2 次：L1 再失败 → 熔断计数 2 → 打开冷却
            repository.refresh(location, forceRefresh = true)
            assertEquals(2, breaker.stateOf(WeatherSource.NMC).consecutiveFailures)
            assertTrue(breaker.isOpen(WeatherSource.NMC, nowMillis()))
            assertEquals(2, nmc.observationCalls.get())

            // 第 3 次：冷却期内直接跳过 L1（forceRefresh=false 才走熔断判断）
            val startedAt = System.nanoTime()
            val snapshot = repository.refresh(location, forceRefresh = false)
            val elapsedMillis = (System.nanoTime() - startedAt) / 1_000_000

            // L1 一次都没有被再调用
            assertEquals(2, nmc.observationCalls.get())
            // 而且这一次的总耗时不包含 L1 的 200ms 超时开销
            assertTrue(
                "elapsed=$elapsedMillis ms should be < L1 delay 200ms",
                elapsedMillis < 200L
            )
            // 实况由 L2 接替
            assertNotNull(snapshot)
            assertEquals(WeatherSource.MET_NORWAY, snapshot!!.nowSource)
        }

    @Test
    fun `closes L1 breaker again after cooldown expires`() = runBlocking {
        var now = 1_000_000L
        val nmc = FakeProvider(source = WeatherSource.NMC, throwOnFetch = true)
        val met = FakeProvider(
            source = WeatherSource.MET_NORWAY,
            observation = observation(source = WeatherSource.MET_NORWAY)
        )
        val openMeteo = FakeProvider(
            source = WeatherSource.OPEN_METEO,
            observation = observation(source = WeatherSource.OPEN_METEO)
        )
        val cache = WeatherCacheStore(InMemoryWeatherCacheStorage()) { now }
        val breaker = WeatherCircuitBreaker()
        val repository = WeatherRepository(
            nmc = nmc, met = met, openMeteo = openMeteo,
            cache = cache, breaker = breaker, clock = { now }
        )

        repository.refresh(location, forceRefresh = true)
        repository.refresh(location, forceRefresh = true)
        assertTrue(breaker.isOpen(WeatherSource.NMC, now))

        // 冷却期结束（+20 分钟后）→ 放行试探
        now += WeatherCircuitBreaker.DEFAULT_COOLDOWN_MILLIS + 1
        assertFalse(breaker.isOpen(WeatherSource.NMC, now))

        repository.refresh(location, forceRefresh = false)
        // 试探仍然失败 → 重新熔断（计数继续累加）
        assertTrue(breaker.isOpen(WeatherSource.NMC, now))
        assertEquals(3, nmc.observationCalls.get())
    }

    @Test
    fun `successful fetch resets breaker failure count`() = runBlocking {
        val nmc = FakeProvider(source = WeatherSource.NMC, throwOnFetch = true)
        val met = FakeProvider(
            source = WeatherSource.MET_NORWAY,
            observation = observation(source = WeatherSource.MET_NORWAY)
        )
        val openMeteo = FakeProvider(
            source = WeatherSource.OPEN_METEO,
            observation = observation(source = WeatherSource.OPEN_METEO)
        )
        val (repository, _, breaker) = buildRepository(nmc, met, openMeteo)

        repository.refresh(location, forceRefresh = true)
        assertEquals(1, breaker.stateOf(WeatherSource.NMC).consecutiveFailures)

        // L1 恢复
        nmc.throwOnFetch = false
        nmc.observation = observation(source = WeatherSource.NMC, code = 0)
        repository.refresh(location, forceRefresh = true)

        assertEquals(0, breaker.stateOf(WeatherSource.NMC).consecutiveFailures)
        assertFalse(breaker.isOpen(WeatherSource.NMC))
    }

    // ---------------------------------------------------------------------
    // 3. 降级顺序
    // ---------------------------------------------------------------------

    @Test
    fun `falls back L1 to L2 to L3 in strict order`() = runBlocking {
        val nmc = FakeProvider(source = WeatherSource.NMC, throwOnFetch = true)
        val met = FakeProvider(source = WeatherSource.MET_NORWAY, throwOnFetch = true)
        val openMeteo = FakeProvider(
            source = WeatherSource.OPEN_METEO,
            observation = observation(source = WeatherSource.OPEN_METEO, code = 63)
        )
        val (repository, _, _) = buildRepository(nmc, met, openMeteo)

        val snapshot = requireNotNull(repository.refresh(location, forceRefresh = true))
        assertEquals(WeatherSource.OPEN_METEO, snapshot.nowSource)
        assertEquals(63, snapshot.now!!.weatherCode)
        assertTrue(snapshot.sourceLabel.contains("Open-Meteo"))
    }

    // ---------------------------------------------------------------------
    // 4. 双线并发（非串行）
    // ---------------------------------------------------------------------

    @Test
    fun `observation and forecast lines run concurrently not serially`() = runBlocking {
        val nmc = FakeProvider(
            source = WeatherSource.NMC,
            observation = observation(source = WeatherSource.NMC),
            fetchDelayMillis = 120L
        )
        val met = FakeProvider(
            source = WeatherSource.MET_NORWAY,
            forecast = ProviderForecast(
                source = WeatherSource.MET_NORWAY,
                hourly = dailyForecast().hourly,
                daily = dailyForecast().daily
            ),
            fetchDelayMillis = 120L
        )
        val openMeteo = FakeProvider(
            source = WeatherSource.OPEN_METEO,
            forecast = dailyForecast(),
            fetchDelayMillis = 120L
        )
        val (repository, _, _) = buildRepository(nmc, met, openMeteo)

        val startedAt = System.nanoTime()
        val snapshot = repository.refresh(location, forceRefresh = true)
        val elapsedMillis = (System.nanoTime() - startedAt) / 1_000_000

        assertNotNull(snapshot)
        // 串行会至少 120(实况) + 120(预报) = 240ms；并发应显著更低。
        assertTrue(
            "elapsed=$elapsedMillis ms suggests serial execution",
            elapsedMillis < 220L
        )
        // 两线都真的跑过
        assertEquals(1, nmc.observationCalls.get())
        assertTrue(met.forecastCalls.get() + openMeteo.forecastCalls.get() >= 1)
    }

    // ---------------------------------------------------------------------
    // 5. 缓存先行 / 陈旧兜底
    // ---------------------------------------------------------------------

    @Test
    fun `emits cached snapshot first then fresh network result`() = runBlocking {
        val storage = InMemoryWeatherCacheStorage()
        val cache = WeatherCacheStore(storage) { 1_700_000_000_000L }
        // 预置一条缓存
        cache.writeSnapshot(
            location,
            WeatherSnapshot(
                location = location,
                now = WeatherNow(
                    time = LocalDateTime.of(2026, 12, 7, 8, 0),
                    temperature = 12.0,
                    apparentTemperature = 11.0,
                    humidity = 55,
                    windSpeed = 2.0,
                    precipitation = 0.0,
                    weatherCode = 3,
                    descriptionOverride = "阴"
                ),
                hourly = emptyList(),
                daily = emptyList(),
                fetchedAt = 1_699_000_000_000L,
                sourceLabel = "缓存天气"
            )
        )

        val nmc = FakeProvider(
            source = WeatherSource.NMC,
            observation = observation(source = WeatherSource.NMC, code = 0, temperature = 19.5)
        )
        val met = FakeProvider(source = WeatherSource.MET_NORWAY, throwOnFetch = true)
        val openMeteo = FakeProvider(source = WeatherSource.OPEN_METEO, forecast = dailyForecast())
        val breaker = WeatherCircuitBreaker()
        val repository = WeatherRepository(
            nmc, met, openMeteo, cache, breaker, clock = { 1_700_000_000_000L }
        )

        val emitted = mutableListOf<WeatherSnapshot>()
        val result = repository.load(location) { emitted.add(it) }

        // 至少两次回调：先缓存（stale），后网络
        assertTrue("expected >=2 emissions but got ${emitted.size}", emitted.size >= 2)
        // 第一次必须是缓存且标记陈旧，保留原 fetchedAt
        val first = emitted.first()
        assertTrue(first.isStale)
        assertEquals(1_699_000_000_000L, first.fetchedAt)
        assertEquals(3, first.now!!.weatherCode)

        // 最后一次是网络结果，非陈旧
        val last = emitted.last()
        assertFalse(last.isStale)
        assertEquals(0, last.now!!.weatherCode)
        assertEquals(19.5, last.now!!.temperature, 0.0001)
        assertEquals(last, result)
    }

    @Test
    fun `keeps cache and marks stale when all three layers fail`() = runBlocking {
        val cache = WeatherCacheStore(InMemoryWeatherCacheStorage()) { 1_700_000_000_000L }
        cache.writeSnapshot(
            location,
            WeatherSnapshot(
                location = location,
                now = WeatherNow(
                    time = LocalDateTime.of(2026, 12, 7, 7, 0),
                    temperature = 9.0,
                    apparentTemperature = 8.0,
                    humidity = 70,
                    windSpeed = 1.0,
                    precipitation = 0.5,
                    weatherCode = 61,
                    descriptionOverride = "小雨"
                ),
                hourly = emptyList(),
                daily = emptyList(),
                fetchedAt = 1_698_000_000_000L,
                sourceLabel = "中央气象台实况（南昌）"
            )
        )

        val nmc = FakeProvider(source = WeatherSource.NMC, throwOnFetch = true)
        val met = FakeProvider(source = WeatherSource.MET_NORWAY, throwOnFetch = true)
        val openMeteo = FakeProvider(source = WeatherSource.OPEN_METEO, throwOnFetch = true)
        val repository = WeatherRepository(
            nmc, met, openMeteo, cache, WeatherCircuitBreaker(),
            clock = { 1_700_000_000_000L }
        )

        val emitted = mutableListOf<WeatherSnapshot>()
        val result = repository.load(location) { emitted.add(it) }

        assertNotNull("must not return null when cache exists", result)
        val final = requireNotNull(result)
        assertTrue(final.isStale)
        // 界面不清空：缓存内容原样保留
        assertEquals(61, final.now!!.weatherCode)
        assertEquals(9.0, final.now!!.temperature, 0.0001)
        assertEquals("小雨", final.now!!.descriptionOverride)
        // 上次更新时间保留（不被改成 now）
        assertEquals(1_698_000_000_000L, final.fetchedAt)
        // 每次发射都保留缓存内容
        assertTrue(emitted.all { it.now?.weatherCode == 61 })
    }

    @Test
    fun `returns null only when no cache and all layers fail`() = runBlocking {
        val nmc = FakeProvider(source = WeatherSource.NMC, throwOnFetch = true)
        val met = FakeProvider(source = WeatherSource.MET_NORWAY, throwOnFetch = true)
        val openMeteo = FakeProvider(source = WeatherSource.OPEN_METEO, throwOnFetch = true)
        val (repository, _, _) = buildRepository(nmc, met, openMeteo)

        val result = repository.load(location) { }
        assertNull(result)
    }

    // ---------------------------------------------------------------------
    // 6. 预报线节流
    // ---------------------------------------------------------------------

    @Test
    fun `forecast line is throttled by refresh interval`() = runBlocking {
        var now = 1_700_000_000_000L
        val cache = WeatherCacheStore(InMemoryWeatherCacheStorage()) { now }
        // 预置缓存：预报刚拉过（0 秒前），命中节流窗口
        cache.writeSnapshot(
            location,
            WeatherSnapshot(
                location = location,
                now = WeatherNow(
                    time = LocalDateTime.of(2026, 12, 7, 12, 0),
                    temperature = 20.0,
                    apparentTemperature = 20.0,
                    humidity = 60,
                    windSpeed = 2.0,
                    precipitation = 0.0,
                    weatherCode = 0
                ),
                hourly = dailyForecast().hourly,
                daily = dailyForecast().daily,
                fetchedAt = now,
                forecastFetchedAt = now
            )
        )

        val nmc = FakeProvider(
            source = WeatherSource.NMC,
            observation = observation(source = WeatherSource.NMC)
        )
        val met = FakeProvider(
            source = WeatherSource.MET_NORWAY,
            forecast = dailyForecast()
        )
        val openMeteo = FakeProvider(
            source = WeatherSource.OPEN_METEO,
            forecast = dailyForecast()
        )
        val repository = WeatherRepository(
            nmc, met, openMeteo, cache, WeatherCircuitBreaker(), clock = { now }
        )

        repository.load(location) { }

        // 节流窗口内：预报线一次网络都不发
        assertEquals(0, met.forecastCalls.get())
        assertEquals(0, openMeteo.forecastCalls.get())

        // 窗口过期后（+2 小时）再拉一次，应该真的发请求
        now += 2 * 60 * 60 * 1000L
        nmc.observation = observation(source = WeatherSource.NMC)
        repository.load(location) { }
        assertTrue(
            "forecast should refetch after throttle window",
            met.forecastCalls.get() + openMeteo.forecastCalls.get() > 0
        )
    }

    // ---------------------------------------------------------------------
    // 7. 逐日合并
    // ---------------------------------------------------------------------

    @Test
    fun `official nmc daily forecast overrides model daily on same date`() = runBlocking {
        val officialToday = WeatherDaily(
            date = LocalDate.of(2026, 12, 7),
            weatherCode = 2,
            maxTemperature = 23.0,
            minTemperature = 9.0,
            precipitationProbabilityMax = 0,
            descriptionOverride = "多云转小雨"
        )
        val nmc = FakeProvider(
            source = WeatherSource.NMC,
            observation = observation(source = WeatherSource.NMC).copy(
                officialDaily = listOf(officialToday)
            )
        )
        val met = FakeProvider(source = WeatherSource.MET_NORWAY, throwOnFetch = true)
        // L3 的逐日：今天 22/11 晴
        val openMeteo = FakeProvider(
            source = WeatherSource.OPEN_METEO,
            forecast = dailyForecast(date = LocalDate.of(2026, 12, 7))
        )
        val (repository, _, _) = buildRepository(nmc, met, openMeteo)

        val snapshot = requireNotNull(repository.refresh(location, forceRefresh = true))
        val today = snapshot.daily.first { it.date == LocalDate.of(2026, 12, 7) }
        // 同日官方值覆盖模型值
        assertEquals(23.0, today.maxTemperature, 0.0001)
        assertEquals(9.0, today.minTemperature, 0.0001)
        assertEquals("多云转小雨", today.descriptionOverride)
        assertEquals(2, today.weatherCode)
    }

    @Test
    fun `merges daily keeping model days not covered by official forecast`() = runBlocking {
        val nmc = FakeProvider(
            source = WeatherSource.NMC,
            observation = observation(source = WeatherSource.NMC).copy(
                officialDaily = listOf(
                    WeatherDaily(
                        date = LocalDate.of(2026, 12, 7),
                        weatherCode = 2,
                        maxTemperature = 23.0,
                        minTemperature = 9.0,
                        precipitationProbabilityMax = 0,
                        descriptionOverride = "多云"
                    )
                )
            )
        )
        val met = FakeProvider(source = WeatherSource.MET_NORWAY, throwOnFetch = true)
        val openMeteo = FakeProvider(
            source = WeatherSource.OPEN_METEO,
            forecast = ProviderForecast(
                source = WeatherSource.OPEN_METEO,
                daily = listOf(
                    WeatherDaily(
                        date = LocalDate.of(2026, 12, 8),
                        weatherCode = 61,
                        maxTemperature = 11.0,
                        minTemperature = 6.0,
                        precipitationProbabilityMax = 80
                    )
                ),
                fetchedAt = 1_700_000_000_000L
            )
        )
        val (repository, _, _) = buildRepository(nmc, met, openMeteo)

        val snapshot = requireNotNull(repository.refresh(location, forceRefresh = true))
        assertEquals(2, snapshot.daily.size)
        // 排序稳定
        assertEquals(LocalDate.of(2026, 12, 7), snapshot.daily[0].date)
        assertEquals(LocalDate.of(2026, 12, 8), snapshot.daily[1].date)
    }

    // ---------------------------------------------------------------------
    // 8. 空结果保护
    // ---------------------------------------------------------------------

    @Test
    fun `forecast only result still produces a snapshot when observation fails`() = runBlocking {
        val nmc = FakeProvider(source = WeatherSource.NMC, throwOnFetch = true)
        val met = FakeProvider(
            source = WeatherSource.MET_NORWAY,
            forecast = dailyForecast()
        )
        val openMeteo = FakeProvider(source = WeatherSource.OPEN_METEO, throwOnFetch = true)
        val (repository, _, _) = buildRepository(nmc, met, openMeteo)

        val snapshot = requireNotNull(repository.refresh(location, forceRefresh = true))
        assertNull(snapshot.now)
        assertTrue(snapshot.hourly.isNotEmpty())
        assertTrue(snapshot.daily.isNotEmpty())
        assertFalse(snapshot.isStale)
    }
}
