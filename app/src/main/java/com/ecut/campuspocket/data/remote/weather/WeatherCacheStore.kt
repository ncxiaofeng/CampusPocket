package com.ecut.campuspocket.data.remote.weather

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * 缓存存储抽象（读写键值对）。
 *
 * 抽象出来是为了让「缓存先行 / 陈旧兜底」的完整管线可以在纯 JVM 单测里
 * 用内存实现验证，不依赖 Android SharedPreferences。
 */
interface WeatherCacheStorage {
    fun read(key: String): String?
    fun write(key: String, value: String)
    fun remove(key: String)
}

/** 纯内存实现：单元测试用。 */
class InMemoryWeatherCacheStorage : WeatherCacheStorage {
    private val map = java.util.concurrent.ConcurrentHashMap<String, String>()
    override fun read(key: String): String? = map[key]
    override fun write(key: String, value: String) {
        map[key] = value
    }
    override fun remove(key: String) {
        map.remove(key)
    }
}

/**
 * 天气本地持久化缓存（Stale-While-Revalidate 的「缓存」那一半）。
 *
 * 所有键都带位置指纹，切校区不会互相污染；写入是整串 JSON，
 * 读取失败（脏数据 / 版本变更）一律当作没有缓存，绝不让解析异常冒到 UI。
 */
class WeatherCacheStore(
    private val storage: WeatherCacheStorage,
    private val clock: () -> Long = System::currentTimeMillis
) {

    fun now(): Long = clock()

    /** 读取某位置最近一次成功快照。 */
    fun readSnapshot(location: WeatherLocation): CachedSnapshot? {
        val raw = storage.read(snapshotKey(location)) ?: return null
        return runCatching { decodeWrappedSnapshot(raw) }.getOrNull()
    }

    /** 写入快照（缓存先行管线在拿到最新数据后立刻调用）。 */
    fun writeSnapshot(location: WeatherLocation, snapshot: WeatherSnapshot) {
        storage.write(
            snapshotKey(location),
            encodeWrappedSnapshot(snapshot, clock())
        )
    }

    /**
     * 读取「最近一次成功的任意位置快照」。
     *
     * 用于冷启动首帧：用户还没定位完成时，先把上次看过的天气渲染出来，
     * 比空白卡片好得多（定位成功后再换成正确坐标的数据）。
     */
    fun readLatestSnapshot(): WeatherSnapshot? {
        val raw = storage.read(LAST_SNAPSHOT_KEY) ?: return null
        return runCatching { decodeSnapshot(raw) }.getOrNull()
    }

    fun writeLatestSnapshot(snapshot: WeatherSnapshot) {
        storage.write(LAST_SNAPSHOT_KEY, encodeSnapshot(snapshot))
    }

    fun clearSnapshot(location: WeatherLocation) {
        storage.remove(snapshotKey(location))
    }

    // ---------------------------------------------------------------------
    // 站号映射缓存（城市/区县名 -> nmc stationid）
    // ---------------------------------------------------------------------

    /** 读取某地名命中的 nmc 站号。 */
    fun readStationMapping(cityName: String): String? {
        val raw = storage.read(STATION_MAP_KEY) ?: return null
        return runCatching {
            JsonParser.parseString(raw).asJsonObject
                .get(cityName.trim())?.takeIf { it.isJsonPrimitive }?.asString
        }.getOrNull()?.takeIf { it.isNotBlank() }
    }

    fun writeStationMapping(cityName: String, stationId: String) {
        val name = cityName.trim()
        if (name.isBlank() || stationId.isBlank()) return
        val current = runCatching {
            JsonParser.parseString(storage.read(STATION_MAP_KEY) ?: "{}")
                .asJsonObject
                .entrySet()
                .associate { (k, v) -> k to v.asString }
        }.getOrDefault(emptyMap()).toMutableMap()
        current[name] = stationId
        val json = JsonObject()
        current.forEach { (k, v) -> json.addProperty(k, v) }
        storage.write(STATION_MAP_KEY, json.toString())
    }

    /** 读取某个省的「城市/区县 → 站点编码」表（30 天有效）。 */
    fun readProvinceTable(provinceCode: String): List<NmcStation> {
        val raw = storage.read(provinceKey(provinceCode)) ?: return emptyList()
        val root = runCatching { JsonParser.parseString(raw).asJsonObject }.getOrNull()
            ?: return emptyList()
        val savedAt = root.get("savedAt")?.takeIf { it.isJsonPrimitive }?.asLong ?: 0L
        if (clock() - savedAt > PROVINCE_TABLE_TTL_MILLIS) return emptyList()
        return runCatching {
            root.getAsJsonArray("stations").map { el ->
                val obj = el.asJsonObject
                NmcStation(
                    code = obj.get("code").asString,
                    province = obj.get("province")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty(),
                    city = obj.get("city")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty(),
                    url = obj.get("url")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
                )
            }
        }.getOrDefault(emptyList())
    }

    fun writeProvinceTable(provinceCode: String, stations: List<NmcStation>) {
        val array = JsonArray()
        stations.forEach { station ->
            array.add(JsonObject().apply {
                addProperty("code", station.code)
                addProperty("province", station.province)
                addProperty("city", station.city)
                addProperty("url", station.url)
            })
        }
        storage.write(
            provinceKey(provinceCode),
            JsonObject().apply {
                addProperty("savedAt", clock())
                add("stations", array)
            }.toString()
        )
    }

    /** 读取缓存的省列表（30 天有效）。 */
    fun readProvinceList(): List<NmcProvince> {
        val raw = storage.read(PROVINCE_LIST_KEY) ?: return emptyList()
        val root = runCatching { JsonParser.parseString(raw).asJsonObject }.getOrNull()
            ?: return emptyList()
        val savedAt = root.get("savedAt")?.takeIf { it.isJsonPrimitive }?.asLong ?: 0L
        if (clock() - savedAt > PROVINCE_TABLE_TTL_MILLIS) return emptyList()
        return runCatching {
            root.getAsJsonArray("provinces").map { el ->
                val obj = el.asJsonObject
                NmcProvince(
                    code = obj.get("code").asString,
                    name = obj.get("name")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty(),
                    url = obj.get("url")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
                )
            }
        }.getOrDefault(emptyList())
    }

    fun writeProvinceList(provinces: List<NmcProvince>) {
        val array = JsonArray()
        provinces.forEach { province ->
            array.add(JsonObject().apply {
                addProperty("code", province.code)
                addProperty("name", province.name)
                addProperty("url", province.url)
            })
        }
        storage.write(
            PROVINCE_LIST_KEY,
            JsonObject().apply {
                addProperty("savedAt", clock())
                add("provinces", array)
            }.toString()
        )
    }

    // ---------------------------------------------------------------------
    // 序列化
    // ---------------------------------------------------------------------

    private fun snapshotKey(location: WeatherLocation): String =
        "weather_snapshot_v2_${fingerprint(location)}"

    private fun provinceKey(code: String): String = "weather_nmc_province_$code"

    companion object {
        private const val LAST_SNAPSHOT_KEY = "weather_snapshot_v2_last"
        private const val STATION_MAP_KEY = "weather_nmc_station_map"
        private const val PROVINCE_LIST_KEY = "weather_nmc_province_list"

        /** 省市表缓存 30 天（任务书要求）。 */
        const val PROVINCE_TABLE_TTL_MILLIS = 30L * 24 * 60 * 60 * 1000

        /**
         * 位置指纹：名称 + 4 位小数坐标。
         *
         * 注意不能用 `location.hashCode()`——进程间不稳定，缓存会莫名失效。
         */
        internal fun fingerprint(location: WeatherLocation): String =
            "${location.name}_${coordinateString(location.latitude)}_" +
                coordinateString(location.longitude)

        // -- 序列化 ----------------------------------------------------------

        /**
         * 带 `savedAt` 外层包装的编码：外层时间用于判断「缓存多久以前」，
         * 内层 `fetchedAt` 是数据自身的更新时间，两者语义不同，都要保留。
         */
        internal fun encodeWrappedSnapshot(snapshot: WeatherSnapshot, savedAt: Long): String =
            JsonObject().apply {
                addProperty("savedAt", savedAt)
                addProperty("payload", encodeSnapshot(snapshot))
            }.toString()

        internal fun decodeWrappedSnapshot(raw: String): CachedSnapshot? {
            val root = runCatching { JsonParser.parseString(raw).asJsonObject }.getOrNull()
                ?: return null
            val savedAt = root.doubleOrNull("savedAt")?.toLong() ?: 0L
            val payload = root.stringOrNull("payload") ?: return null
            val snapshot = decodeSnapshot(payload) ?: return null
            return CachedSnapshot(snapshot = snapshot, savedAtMillis = savedAt)
        }

        internal fun encodeSnapshot(snapshot: WeatherSnapshot): String = JsonObject().apply {
            add("location", JsonObject().apply {
                addProperty("name", snapshot.location.name)
                addProperty("latitude", snapshot.location.latitude)
                addProperty("longitude", snapshot.location.longitude)
            })
            snapshot.now?.let { now ->
                add("now", JsonObject().apply {
                    addProperty("time", now.time.toString())
                    addProperty("temperature", now.temperature)
                    addProperty("apparentTemperature", now.apparentTemperature)
                    addProperty("humidity", now.humidity)
                    addProperty("windSpeed", now.windSpeed)
                    addProperty("precipitation", now.precipitation)
                    addProperty("weatherCode", now.weatherCode)
                    addProperty("descriptionOverride", now.descriptionOverride)
                    addProperty("windText", now.windText)
                    now.cloudCover?.let { addProperty("cloudCover", it) }
                    now.windGust?.let { addProperty("windGust", it) }
                    now.windDirection?.let { addProperty("windDirection", it) }
                    now.surfacePressure?.let { addProperty("surfacePressure", it) }
                    now.visibilityKm?.let { addProperty("visibilityKm", it) }
                    now.uvIndex?.let { addProperty("uvIndex", it) }
                    now.snowfall?.let { addProperty("snowfall", it) }
                    now.isDay?.let { addProperty("isDay", it) }
                    now.source?.let { addProperty("source", it.key) }
                })
            }
            add("hourly", JsonArray().apply {
                snapshot.hourly.forEach { item ->
                    add(JsonObject().apply {
                        addProperty("time", item.time.toString())
                        addProperty("temperature", item.temperature)
                        addProperty("precipitationProbability", item.precipitationProbability)
                        addProperty("weatherCode", item.weatherCode)
                        item.precipitation?.let { addProperty("precipitation", it) }
                    })
                }
            })
            add("daily", JsonArray().apply {
                snapshot.daily.forEach { item ->
                    add(JsonObject().apply {
                        addProperty("date", item.date.toString())
                        addProperty("weatherCode", item.weatherCode)
                        addProperty("maxTemperature", item.maxTemperature)
                        addProperty("minTemperature", item.minTemperature)
                        addProperty("precipitationProbabilityMax", item.precipitationProbabilityMax)
                        addProperty("descriptionOverride", item.descriptionOverride)
                    })
                }
            })
            addProperty("fetchedAt", snapshot.fetchedAt)
            addProperty("sourceLabel", snapshot.sourceLabel)
            snapshot.nowSource?.let { addProperty("nowSource", it.key) }
            addProperty("forecastFetchedAt", snapshot.forecastFetchedAt)
            addProperty("isStale", snapshot.isStale)
        }.toString()

        internal fun decodeSnapshot(raw: String): WeatherSnapshot? {
            val root = runCatching { JsonParser.parseString(raw).asJsonObject }.getOrNull()
                ?: return null
            val locObj = root.objOrNull("location") ?: return null
            val location = WeatherLocation(
                name = locObj.stringOrNull("name").orEmpty(),
                latitude = locObj.doubleOrNull("latitude") ?: return null,
                longitude = locObj.doubleOrNull("longitude") ?: return null
            )
            val now = root.objOrNull("now")?.let { obj ->
                val time = obj.stringOrNull("time")
                    ?.let { runCatching { LocalDateTime.parse(it) }.getOrNull() }
                    ?: return@let null
                WeatherNow(
                    time = time,
                    temperature = obj.doubleOrNull("temperature") ?: return@let null,
                    apparentTemperature = obj.doubleOrNull("apparentTemperature") ?: 0.0,
                    humidity = obj.intOrNull("humidity") ?: 0,
                    windSpeed = obj.doubleOrNull("windSpeed") ?: 0.0,
                    precipitation = obj.doubleOrNull("precipitation") ?: 0.0,
                    weatherCode = obj.intOrNull("weatherCode") ?: 3,
                    descriptionOverride = obj.stringOrNull("descriptionOverride").orEmpty(),
                    windText = obj.stringOrNull("windText").orEmpty(),
                    cloudCover = obj.intOrNull("cloudCover"),
                    windGust = obj.doubleOrNull("windGust"),
                    windDirection = obj.doubleOrNull("windDirection"),
                    surfacePressure = obj.doubleOrNull("surfacePressure"),
                    visibilityKm = obj.doubleOrNull("visibilityKm"),
                    uvIndex = obj.doubleOrNull("uvIndex"),
                    snowfall = obj.doubleOrNull("snowfall"),
                    isDay = obj.get("isDay")?.takeIf { it.isJsonPrimitive }?.asBoolean,
                    source = WeatherSource.fromKey(obj.stringOrNull("source"))
                )
            }
            val hourly = buildList {
                val array = root.arrOrNull("hourly") ?: return@buildList
                for (index in 0 until array.size()) {
                    val obj = array.elementOrNull(index)
                        ?.takeIf { it.isJsonObject }?.asJsonObject ?: continue
                    val time = obj.stringOrNull("time")
                        ?.let { runCatching { LocalDateTime.parse(it) }.getOrNull() }
                        ?: continue
                    // `continue` 不能出现在 add(...) 的实参表达式里，先取出再判空。
                    val temperature = obj.doubleOrNull("temperature") ?: continue
                    add(
                        WeatherHourly(
                            time = time,
                            temperature = temperature,
                            precipitationProbability = obj.intOrNull("precipitationProbability") ?: 0,
                            weatherCode = obj.intOrNull("weatherCode") ?: 0,
                            precipitation = obj.doubleOrNull("precipitation")
                        )
                    )
                }
            }
            val daily = buildList {
                val array = root.arrOrNull("daily") ?: return@buildList
                for (index in 0 until array.size()) {
                    val obj = array.elementOrNull(index)
                        ?.takeIf { it.isJsonObject }?.asJsonObject ?: continue
                    val date = obj.stringOrNull("date")
                        ?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
                        ?: continue
                    val maxTemperature = obj.doubleOrNull("maxTemperature") ?: continue
                    val minTemperature = obj.doubleOrNull("minTemperature") ?: continue
                    add(
                        WeatherDaily(
                            date = date,
                            weatherCode = obj.intOrNull("weatherCode") ?: 0,
                            maxTemperature = maxTemperature,
                            minTemperature = minTemperature,
                            precipitationProbabilityMax =
                            obj.intOrNull("precipitationProbabilityMax") ?: 0,
                            descriptionOverride = obj.stringOrNull("descriptionOverride").orEmpty()
                        )
                    )
                }
            }
            return WeatherSnapshot(
                location = location,
                now = now,
                hourly = hourly,
                daily = daily,
                fetchedAt = root.doubleOrNull("fetchedAt")?.toLong() ?: 0L,
                sourceLabel = root.stringOrNull("sourceLabel").orEmpty(),
                nowSource = WeatherSource.fromKey(root.stringOrNull("nowSource")),
                forecastFetchedAt = root.doubleOrNull("forecastFetchedAt")?.toLong() ?: 0L,
                isStale = root.get("isStale")?.takeIf { it.isJsonPrimitive }?.asBoolean ?: false
            )
        }
    }
}

/** 缓存读出的快照（附带落盘时间）。 */
data class CachedSnapshot(
    val snapshot: WeatherSnapshot,
    val savedAtMillis: Long
)
