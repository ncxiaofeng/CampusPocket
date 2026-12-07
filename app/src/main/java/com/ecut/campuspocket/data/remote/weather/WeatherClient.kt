package com.ecut.campuspocket.data.remote.weather

import android.content.Context
import android.location.Geocoder
import okhttp3.OkHttpClient
import java.time.LocalTime
import java.time.format.DateTimeFormatter

/**
 * 天气数据入口（对外门面）。
 *
 * 内部已经重构为三层免 Key 兜底架构：
 * - L1 中央气象台 `nmc.cn`（主力实况，2000ms）
 * - L2 MET Norway `api.met.no`（备选实况 + 预报主力，3000ms）
 * - L3 Open-Meteo `api.open-meteo.com`（物理量 + 终极兜底，4000ms）
 *
 * 加上「缓存先行（SWR）+ 双线并发 + 熔断冷却 + L1 防覆盖锁」，
 * 对外仍然只暴露 [fetch] / [load] 两个入口，且 [WeatherSnapshot] 等
 * 数据结构保持字段兼容（新增字段一律带默认值），
 * 因此 `TodayScreen` / `WeatherViewModel` / `WeatherAtmosphereState` 无需改动。
 *
 * 旧的中国气象网 `weather.com.cn` / `weather.cma.cn` 抓取逻辑已彻底移除。
 */
class WeatherClient internal constructor(
    private val transport: WeatherHttpTransport,
    private val context: Context?,
    private val versionName: String
) {

    constructor(
        client: OkHttpClient,
        context: Context? = null,
        versionName: String = DEFAULT_VERSION_NAME
    ) : this(
        transport = OkHttpWeatherTransport(client),
        context = context,
        versionName = versionName
    )

    /**
     * 持久化缓存。
     *
     * 有 Context 时用 SharedPreferences 落盘（首屏冷启动秒开的关键），
     * 没有 Context（纯 JVM 单测 / 预览）时退化为进程内内存缓存，行为一致。
     */
    private val persistentStorage: WeatherCacheStorage by lazy {
        val appContext = context?.applicationContext
        if (appContext == null) {
            InMemoryWeatherCacheStorage()
        } else {
            SharedPreferencesWeatherCacheStorage(appContext)
        }
    }

    private val persistentCache: WeatherCacheStore by lazy {
        WeatherCacheStore(persistentStorage)
    }

    private val geocoder: NmcGeocoder by lazy {
        AndroidNmcGeocoder {
            val appContext = context?.applicationContext ?: return@AndroidNmcGeocoder null
            Geocoder(appContext)
        }
    }

    internal val circuitBreaker: WeatherCircuitBreaker = WeatherCircuitBreaker()

    private val nmcProvider = NmcWeatherProvider(
        transport = transport,
        cache = persistentCache,
        geocoder = geocoder
    )

    private val metProvider = MetNorwayWeatherProvider(
        transport = transport,
        cache = persistentCache,
        userAgent = MetNorwayWeatherProvider.userAgentFor(versionName)
    )

    private val openMeteoProvider = OpenMeteoWeatherProvider(transport = transport)

    internal val repository = WeatherRepository(
        nmc = nmcProvider,
        met = metProvider,
        openMeteo = openMeteoProvider,
        cache = persistentCache,
        breaker = circuitBreaker
    )

    /**
     * 缓存先行拉取：先同步回调本地缓存（秒开），再异步回调最新数据。
     *
     * @param onSnapshot 每次有数据可用时回调，`isStale=true` 表示缓存兜底
     */
    suspend fun load(
        location: WeatherLocation = GUANGLAN,
        forceRefresh: Boolean = false,
        onSnapshot: (WeatherSnapshot) -> Unit
    ): WeatherSnapshot? = repository.load(location, forceRefresh, onSnapshot)

    /**
     * 一次性拉取（保持旧调用方兼容）。
     *
     * 与旧实现的区别：不再「串行等 CMA 再等 Open-Meteo」，
     * 而是三层降级 + 双线并发；全部失败时若有本地缓存则返回缓存（`isStale=true`），
     * 只有「三层全挂 + 无缓存」才抛出 [WeatherUnavailableException]。
     */
    suspend fun fetch(location: WeatherLocation = GUANGLAN): WeatherSnapshot {
        var latest: WeatherSnapshot? = null
        val result = load(location) { snapshot -> latest = snapshot }
        return result
            ?: latest
            ?: throw WeatherUnavailableException()
    }

    /** 读取本地缓存（不联网），供首帧同步渲染或调试使用。 */
    fun cachedSnapshot(location: WeatherLocation = GUANGLAN): WeatherSnapshot? =
        persistentCache.readSnapshot(location)?.snapshot

    // ---------------------------------------------------------------------
    // 兼容旧测试 / 诊断用的解析入口
    // ---------------------------------------------------------------------

    /** 解析 Open-Meteo JSON（保留旧入口，内部走 L3 provider 的解析）。 */
    internal fun parseWeather(body: String, location: WeatherLocation): WeatherSnapshot {
        val root = runCatching {
            com.google.gson.JsonParser.parseString(body).asJsonObject
        }.getOrElse { throw java.io.IOException("天气数据无法解析", it) }
        val observation = openMeteoProvider.parseObservation(root)
        val forecast = openMeteoProvider.parseForecast(root)
        return repository.buildSnapshot(location, observation, forecast)
    }

    companion object {
        /** 未拿到真实 versionName 时的兜底（单元测试 / 预览）。 */
        const val DEFAULT_VERSION_NAME = "dev"

        /**
         * 校区已知站号（保留历史常量，供诊断与测试引用）。
         *
         * nmc.cn 的站号是 `JmxCz` 这类短编码，而不是 CMA 的 `58606` 数字站号；
         * 这里保留旧常量名以减少调用方改动，值已更新为 nmc 真实编码。
         */
        const val CMA_STATION_NANCHANG = "JmxCz"
        const val CMA_STATION_FUZHOU = "toCHD"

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

        /** 兼容旧入口：按校区/坐标推断 nmc 站号。 */
        internal fun resolveCmaStationId(location: WeatherLocation): String? =
            NmcWeatherProvider.KNOWN_CAMPUS_STATIONS
                .firstOrNull { (key, _) -> location.name.contains(key) }
                ?.second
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
