package com.ecut.campuspocket.data.remote.weather

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.LocalDate

/**
 * 天气聚合管线：三层免 Key 兜底 + 缓存先行 + 双线并发 + 熔断冷却 + L1 防覆盖锁。
 *
 * ### 数据流
 * ```
 * load(location)
 *   ├─ 1. 立即发射本地缓存（标记 isStale）          → onSnapshot(缓存, stale=true)
 *   ├─ 2. 双线并发（同时启动，严禁串行死等）：
 *   │     ├─ 实况线：L1 → L2 → L3，首个成功即产出核心实况
 *   │     └─ 预报/物理量线：L2 / L3 并发，产出逐小时 + 多日 + 物理量
 *   ├─ 3. 合并：L1 成功时锁死现象/温度，L3 物理量只补缺
 *   └─ 4. 三层全失败：保留缓存并标记 isStale=true    → onSnapshot(缓存, stale=true)
 * ```
 *
 * ### 三条硬约束
 * 1. **严禁串行死等**：实况线内部是「降级序」，但它与预报线**并发**；
 *    熔断中的层直接跳过，所以熔断后总耗时不叠加被熔断层的超时预算。
 * 2. **L1 防覆盖锁**：L1 成功时天气现象与实况温度只能由 L1 决定；
 *    L3 并发返回的物理量仅允许填补 L1 为 null 的字段。
 * 3. **缓存先行**：`load` 的第一个动作就是读缓存并发射，UI 首帧即可渲染；
 *    网络结果回来再平滑覆盖，任何异常都不清空界面。
 */
class WeatherRepository internal constructor(
    private val nmc: WeatherProvider,
    private val met: WeatherProvider,
    private val openMeteo: WeatherProvider,
    private val cache: WeatherCacheStore,
    private val breaker: WeatherCircuitBreaker = WeatherCircuitBreaker(),
    private val clock: () -> Long = System::currentTimeMillis,
    /**
     * 预报线刷新节流窗口（任务书要求 1~2 小时）。
     *
     * 命中窗口时预报线完全跳过网络，直接复用缓存里的逐小时/逐日数据，
     * 避免每次切回首页都重复拉一遍预报。
     */
    private val forecastRefreshIntervalMillis: Long = FORECAST_REFRESH_INTERVAL_MILLIS
) {

    private val refreshMutex = Mutex()

    /** 三层降级顺序：L1 → L2 → L3。 */
    private val ladder: List<WeatherProvider> get() = listOf(nmc, met, openMeteo)

    /**
     * 缓存先行 + 后台刷新的一站式入口。
     *
     * @param onSnapshot 每次有可用数据时回调（可能多次：先缓存、后网络）。
     *   回调中 `isStale=true` 表示缓存兜底，UI 应保留展示并标注陈旧时间。
     * @return 最终可用快照；三层全挂且本地无缓存时返回 null。
     */
    suspend fun load(
        location: WeatherLocation = WeatherClient.GUANGLAN,
        forceRefresh: Boolean = false,
        onSnapshot: (WeatherSnapshot) -> Unit
    ): WeatherSnapshot? = withContext(Dispatchers.IO) {
        // ── 1. 缓存先行：立即发射本地数据，UI 秒开 ──────────────────────────
        val cached = cache.readSnapshot(location)
            ?: cache.readLatestSnapshot()?.let { latest ->
                // 冷启动时用户可能还没定位完成；先用「上次任意位置」的快照兜住首帧，
                // 定位成功后再用正确坐标覆盖，比空白卡片好得多。
                CachedSnapshot(snapshot = latest, savedAtMillis = latest.fetchedAt)
            }

        val staleFromCache = cached?.let { entry ->
            entry.snapshot.copy(location = location, isStale = true)
        }
        if (staleFromCache != null) onSnapshot(staleFromCache)

        // ── 2. 双线并发刷新 ────────────────────────────────────────────────
        refreshMutex.withLock {
            val fresh = refreshInternal(
                location = location,
                forceRefresh = forceRefresh,
                fallback = cached?.snapshot
            )
            if (fresh != null) {
                // ── 3. 落盘 + 发射最终结果 ──────────────────────────────────
                cache.writeSnapshot(location, fresh)
                cache.writeLatestSnapshot(fresh)
                onSnapshot(fresh)
                return@withLock fresh
            }
            // ── 4. 三层全失败：保留缓存并标记陈旧，绝不清空 ─────────────────
            staleFromCache
        }
    }

    /**
     * 只做网络刷新（不读缓存、不落盘），供测试与「纯网络结果」调用方使用。
     */
    suspend fun refresh(
        location: WeatherLocation = WeatherClient.GUANGLAN,
        forceRefresh: Boolean = false
    ): WeatherSnapshot? = withContext(Dispatchers.IO) {
        refreshInternal(location, forceRefresh, fallback = null)
    }

    private suspend fun refreshInternal(
        location: WeatherLocation,
        forceRefresh: Boolean,
        fallback: WeatherSnapshot?
    ): WeatherSnapshot? = coroutineScope {
        val now = clock()

        // 实况线与预报线**同时**启动：严禁先等实况再拉预报。
        val observationDeferred = async {
            fetchObservationLine(location, now, forceRefresh)
        }
        val forecastDeferred = async {
            fetchForecastLine(location, now, forceRefresh, fallback)
        }

        val observation = runCatching { observationDeferred.await() }.getOrNull()
        val forecast = runCatching { forecastDeferred.await() }.getOrNull()

        if (observation == null && (forecast == null || forecast.isEmpty)) {
            return@coroutineScope null
        }

        buildSnapshot(location, observation, forecast)
    }

    // ---------------------------------------------------------------------
    // 实况线：L1 → L2 → L3（严格降级，首个成功即返回）
    // ---------------------------------------------------------------------

    private suspend fun fetchObservationLine(
        location: WeatherLocation,
        nowMillis: Long,
        forceRefresh: Boolean
    ): ProviderObservation? {
        for (provider in ladder) {
            // **熔断冷却**：冷却期内直接跳过，连请求都不发 →
            // 因此第 3 次请求不会叠加被熔断层自己的超时预算。
            if (!forceRefresh && breaker.isOpen(provider.source, nowMillis)) continue
            val observation = try {
                provider.fetchObservation(location)
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                null
            }
            if (observation != null) {
                breaker.recordSuccess(provider.source)
                return observation
            }
            // 只有真正的请求/解析失败才累加失败次数（含超时）。
            breaker.recordFailure(provider.source, nowMillis)
        }
        return null
    }

    // ---------------------------------------------------------------------
    // 预报/物理量线：L2 / L3 并发（节流 1~2h，独立缓存）
    // ---------------------------------------------------------------------

    /**
     * 预报线策略：
     * - 命中节流窗口且缓存里有预报 → 直接用缓存的预报（零网络）；
     * - 否则 **L2 与 L3 并发请求**，主源取「有逐小时」的那份，另一份补缺；
     * - 熔断中的层同样跳过。
     *
     * 之所以并发而不是串行：预报时效不敏感（1~2h 刷新一次），
     * 但用户点开天气卡片的等待感知很强，并发能把这一路 P95 压到最慢一家的水平。
     */
    private suspend fun fetchForecastLine(
        location: WeatherLocation,
        nowMillis: Long,
        forceRefresh: Boolean,
        fallback: WeatherSnapshot?
    ): ProviderForecast? {
        // 节流：缓存里的预报足够新就直接复用，不发请求。
        if (!forceRefresh && fallback != null) {
            val cachedAt = fallback.forecastFetchedAt
            val age = nowMillis - cachedAt
            if (cachedAt > 0L && age in 0..forecastRefreshIntervalMillis &&
                fallback.hourly.isNotEmpty()
            ) {
                return ProviderForecast(
                    source = fallback.nowSource ?: WeatherSource.OPEN_METEO,
                    hourly = fallback.hourly,
                    daily = fallback.daily,
                    fetchedAt = cachedAt
                )
            }
        }

        val candidates = listOf(met, openMeteo).filter { provider ->
            forceRefresh || !breaker.isOpen(provider.source, nowMillis)
        }
        if (candidates.isEmpty()) return null

        return coroutineScope {
            val deferred = candidates.map { provider ->
                async {
                    val value = try {
                        provider.fetchForecast(location)
                    } catch (error: Throwable) {
                        if (error is CancellationException) throw error
                        null
                    }
                    if (value != null && !value.isEmpty) {
                        breaker.recordSuccess(provider.source)
                        provider.source to value
                    } else {
                        breaker.recordFailure(provider.source, nowMillis)
                        null
                    }
                }
            }
            val results = deferred.mapNotNull { runCatching { it.await() }.getOrNull() }
            if (results.isEmpty()) return@coroutineScope null

            // 主源优先取「有逐小时」的那份（页面要给课程匹配逐小时预报）。
            val primary = results.firstOrNull { it.second.hourly.isNotEmpty() } ?: results.first()
            val secondary = results.firstOrNull { it.first != primary.first }
            mergeProviderForecasts(primary.second, secondary?.second)
        }
    }

    /** 两份预报合并：以主源为准，另一份只补空缺。 */
    private fun mergeProviderForecasts(
        primary: ProviderForecast,
        secondary: ProviderForecast?
    ): ProviderForecast {
        if (secondary == null) return primary
        return primary.copy(
            hourly = primary.hourly.ifEmpty { secondary.hourly },
            daily = primary.daily.ifEmpty { secondary.daily },
            physics = primary.physics ?: secondary.physics
        )
    }

    // ---------------------------------------------------------------------
    // 合并：L1 防覆盖锁
    // ---------------------------------------------------------------------

    /**
     * 把实况 + 预报合并成 [WeatherSnapshot]。
     *
     * **L1 防覆盖锁**（核心防误报规则）：
     * 当实况来自 L1（nmc.cn）时，`weatherCode` / `temperature` / `description` /
     * `windText` 一律以 L1 为准；预报线并发带回的 L3 物理量
     * **只允许填补 L1 为 null 的字段**（云量、阵风、能见度、紫外线、气压等），
     * 严禁改写天气状态。
     *
     * 防的是真实场景里的经典误报：
     * 「中央气象台说晴 → Open-Meteo 说小雨 → 卡片和天空动效一起变成下雨」。
     */
    internal fun buildSnapshot(
        location: WeatherLocation,
        observation: ProviderObservation?,
        forecast: ProviderForecast?
    ): WeatherSnapshot {
        val lockedByL1 = observation?.source == WeatherSource.NMC
        val mergedObservation = observation?.let { base ->
            val physics = forecast?.physics?.takeIf { it.source != base.source }
            if (physics == null) base else applyPhysicsSupplement(base, physics)
        }

        // 逐日：L1 官方预报优先（国内更准），缺失日期用预报层补齐；L1 无预报时全用预报层。
        val daily = mergeDaily(
            official = observation?.officialDaily.orEmpty(),
            forecast = forecast?.daily.orEmpty()
        )

        return WeatherSnapshot(
            location = location,
            now = mergedObservation?.toWeatherNow(),
            hourly = forecast?.hourly.orEmpty(),
            daily = daily,
            fetchedAt = if (observation != null) clock() else (forecast?.fetchedAt ?: clock()),
            sourceLabel = buildSourceLabel(mergedObservation, lockedByL1),
            nowSource = mergedObservation?.source,
            forecastFetchedAt = forecast?.fetchedAt ?: 0L,
            isStale = false
        )
    }

    /**
     * 物理量补充：**只填空，不覆盖**。
     *
     * 天气现象 `weatherCode`、实况温度 `temperature`、现象文案 `description`
     * 以及 `time` 都属于「状态」字段，永远以 [base]（当前实况主源）为准；
     * 只有可空物理量在该源缺测时，才允许用 [physics] 的值补上。
     */
    internal fun applyPhysicsSupplement(
        base: ProviderObservation,
        physics: ProviderObservation
    ): ProviderObservation = base.copy(
        // 状态字段完全不碰：weatherCode / temperature / description / windText / time
        cloudCover = base.cloudCover ?: physics.cloudCover,
        windGust = base.windGust ?: physics.windGust,
        windDirection = base.windDirection ?: physics.windDirection,
        surfacePressure = base.surfacePressure ?: physics.surfacePressure,
        visibilityKm = base.visibilityKm ?: physics.visibilityKm,
        uvIndex = base.uvIndex ?: physics.uvIndex,
        snowfall = base.snowfall ?: physics.snowfall,
        apparentTemperature = base.apparentTemperature ?: physics.apparentTemperature,
        humidity = base.humidity ?: physics.humidity,
        windSpeed = base.windSpeed ?: physics.windSpeed,
        isDay = base.isDay ?: physics.isDay
    )

    private fun ProviderObservation.toWeatherNow(): WeatherNow = WeatherNow(
        time = time,
        temperature = temperature,
        apparentTemperature = apparentTemperature ?: temperature,
        humidity = humidity ?: 0,
        windSpeed = windSpeed ?: 0.0,
        precipitation = precipitation ?: 0.0,
        weatherCode = weatherCode,
        descriptionOverride = description,
        windText = windText,
        cloudCover = cloudCover,
        windGust = windGust,
        windDirection = windDirection,
        surfacePressure = surfacePressure,
        visibilityKm = visibilityKm,
        uvIndex = uvIndex,
        snowfall = snowfall,
        isDay = isDay,
        source = source
    )

    /** 逐日合并：官方每日预报优先，缺的日期用预报层补齐并按日期排序去重。 */
    private fun mergeDaily(
        official: List<WeatherDaily>,
        forecast: List<WeatherDaily>
    ): List<WeatherDaily> {
        if (official.isEmpty()) return forecast
        if (forecast.isEmpty()) return official
        val merged = linkedMapOf<LocalDate, WeatherDaily>()
        forecast.forEach { merged[it.date] = it }
        official.forEach { merged[it.date] = it }
        return merged.values.sortedBy { it.date }
    }

    private fun buildSourceLabel(
        observation: ProviderObservation?,
        lockedByL1: Boolean
    ): String = when {
        observation == null -> WEATHER_LABEL_CACHE
        lockedByL1 -> {
            val station = observation.stationName.ifBlank { "官方站" }
            "中央气象台实况（$station）"
        }
        else -> when (observation.source) {
            WeatherSource.MET_NORWAY -> "MET Norway 实况"
            WeatherSource.OPEN_METEO -> "Open-Meteo 模型实况"
            WeatherSource.NMC -> "中央气象台实况"
        }
    }

    companion object {
        /** 预报线刷新间隔：1.5 小时，落在任务书 1~2 小时区间内。 */
        const val FORECAST_REFRESH_INTERVAL_MILLIS = 90L * 60 * 1000

        /** 缓存超过该时长即视为陈旧（UI 可展示「最后更新」）。 */
        const val STALE_AFTER_MILLIS = 20L * 60 * 1000

        /** 三层全挂时的来源标签。 */
        const val WEATHER_LABEL_CACHE = "本地缓存天气"
    }
}
