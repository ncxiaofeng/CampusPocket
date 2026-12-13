package com.ecut.campuspocket.data.remote.weather

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * L1 主力实况层：中央气象台 [www.nmc.cn]。
 *
 * 为什么是它：nmc.cn 的 `real` 段是**国家级观测站实况**，不是模型反演，
 * 国内（尤其校区所在的南昌/抚州）准确度明显高于境外模型，且免 Key。
 *
 * 接口（全部免 Key）：
 * - `GET /rest/weather?stationid={stationId}&_={epochMillis}` 实况 + 预报 + 逐时气温曲线
 * - `GET /rest/position?_={epochMillis}`          按 IP 定位兜底
 * - `GET /rest/province`                          省级行政区列表
 * - `GET /rest/province/{provinceCode}`           省内城市/区县 → 站点编码
 *
 * 超时预算 2000ms（任务书硬要求）。
 *
 * 缺失值哨兵：nmc 用 `999` / `9999` 表示缺测（例如 `airpressure: 9999.0`、
 * `img: "9999"`、`info: "-"`、预警字段整段 9999），必须由
 * [WeatherCodeMapper.cleanNmcNumber] / [WeatherCodeMapper.cleanNmcText] 统一清洗成 null。
 */
internal class NmcWeatherProvider(
    private val transport: WeatherHttpTransport,
    private val cache: WeatherCacheStore,
    private val geocoder: NmcGeocoder,
    override val timeoutMillis: Long = TIMEOUT_MILLIS
) : WeatherProvider {

    override val source: WeatherSource = WeatherSource.NMC

    override suspend fun fetchObservation(location: WeatherLocation): ProviderObservation? {
        val stationId = resolveStationId(location) ?: return null
        val payload = fetchStationPayload(stationId)
        return payload?.let(::toObservation)
    }

    override suspend fun fetchForecast(location: WeatherLocation): ProviderForecast? {
        val stationId = resolveStationId(location) ?: return null
        val payload = fetchStationPayload(stationId)
            ?: return null
        // nmc 的逐小时只有 `passedchart`（过去 24 小时），没有真正的未来逐小时；
        // 因此这里只交回官方逐日预报，逐小时交给 L3 补齐后由管线合并。
        // v4：官方逐日必须先过一遍高低温归一化，傍晚 day.temperature=9999 时
        // 不能把「夜间 5°」同时当成今天的最高与最低温。
        val daily = parseOfficialDaily(payload)
        if (daily.isEmpty()) return null
        return ProviderForecast(
            source = source,
            hourly = emptyList(),
            daily = daily,
            fetchedAt = System.currentTimeMillis()
        )
    }

    // ---------------------------------------------------------------------
    // 站号解析
    // ---------------------------------------------------------------------

    /**
     * 站号解析优先级（任务书要求）：
     * 1. 校区已知映射（本地常量，零网络）；
     * 2. 本地缓存的地名 → stationid 映射；
     * 3. Geocoder 反地理编码 → `/rest/province` + `/rest/province/{code}` 按**区县优先、市次之**匹配；
     * 4. 无权限 / 失败 → `/rest/position` 按 IP 兜底。
     */
    suspend fun resolveStationId(location: WeatherLocation): String? {
        // 1. 校区已知映射
        KNOWN_CAMPUS_STATIONS.firstOrNull { (key, _) ->
            location.name.contains(key, ignoreCase = true)
        }?.let { return it.second }

        // 2. 本地缓存映射（按地名）
        cache.readStationMapping(location.name)?.let { return it }

        // 3. Geocoder + 省市表
        val geocoded = runCatching { geocoder.reverse(location.latitude, location.longitude) }
            .getOrNull()
        if (geocoded != null && geocoded.isUsable) {
            resolveFromProvinceTables(geocoded)?.let { station ->
                cache.writeStationMapping(location.name, station.code)
                return station.code
            }
        }

        // 4. IP 兜底
        return fetchIpBasedStation()?.also { station ->
            cache.writeStationMapping(location.name, station.code)
        }?.code
    }

    /**
     * 在省市表里按「区县优先、市次之」的顺序匹配站点。
     *
     * 省级列表与省内站点表都有 30 天本地缓存，正常情况下只有首次解析会走网络。
     */
    private suspend fun resolveFromProvinceTables(geocoded: ReverseGeocodeResult): NmcStation? {
        val provinces = loadProvinceList()
        if (provinces.isEmpty()) return null
        // 找到与反地理编码省份名匹配的省（如「江西省」）。
        val province = provinces.firstOrNull { p ->
            geocoded.preferredNames.any { name ->
                p.name.contains(name) || name.contains(normalizeProvince(p.name))
            }
        } ?: provinces.firstOrNull { p -> p.name.contains("江西") } ?: return null

        val stations = loadProvinceStations(province.code)
        if (stations.isEmpty()) return null
        return matchStation(stations, geocoded)
    }

    /**
     * 站点匹配：**区县优先、市次之**。
     *
     * 先把地名里的行政后缀剥掉（「新建区」→「新建」、「南昌市」→「南昌」），
     * 再做包含匹配；这样「广兰大道」反查得到「新建区」时能命中 `新建` 站，
     * 而不是错配到省会城市站。
     */
    private fun matchStation(
        stations: List<NmcStation>,
        geocoded: ReverseGeocodeResult
    ): NmcStation? {
        val candidates = geocoded.preferredNames.flatMap { raw ->
            val stripped = stripAdministrativeSuffix(raw)
            listOf(raw, stripped).filter { it.isNotBlank() }.distinct()
        }
        // 区县优先：按 preferredNames 顺序逐个尝试（district 在最前）。
        for (name in candidates) {
            stations.firstOrNull { it.city == name }?.let { return it }
        }
        for (name in candidates) {
            stations.firstOrNull { it.city.contains(name) || name.contains(it.city) }
                ?.let { return it }
        }
        return null
    }

    private fun stripAdministrativeSuffix(name: String): String = name.trim()
        .removeSuffix("特别行政区")
        .removeSuffix("自治区")
        .removeSuffix("自治州")
        .removeSuffix("自治县")
        .removeSuffix("地区")
        .removeSuffix("省")
        .removeSuffix("市")
        .removeSuffix("区")
        .removeSuffix("县")
        .trim()

    private fun normalizeProvince(name: String): String = stripAdministrativeSuffix(name)

    private suspend fun loadProvinceList(): List<NmcProvince> {
        cache.readProvinceList().takeIf { it.isNotEmpty() }?.let { return it }
        val url = "https://www.nmc.cn/rest/province"
        val response = runCatching {
            transport.get(url, nmcHeaders(), timeoutMillis)
        }.getOrNull() ?: return emptyList()
        if (!response.isSuccessful) return emptyList()
        val parsed = runCatching {
            JsonParser.parseString(response.body).asJsonArray.mapNotNull { el ->
                val obj = el.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
                val code = obj.stringOrNull("code") ?: return@mapNotNull null
                NmcProvince(
                    code = code,
                    name = obj.stringOrNull("name").orEmpty(),
                    url = obj.stringOrNull("url").orEmpty()
                )
            }
        }.getOrDefault(emptyList())
        if (parsed.isNotEmpty()) cache.writeProvinceList(parsed)
        return parsed
    }

    private suspend fun loadProvinceStations(provinceCode: String): List<NmcStation> {
        cache.readProvinceTable(provinceCode).takeIf { it.isNotEmpty() }?.let { return it }
        val url = "https://www.nmc.cn/rest/province/$provinceCode"
        val response = runCatching {
            transport.get(url, nmcHeaders(), timeoutMillis)
        }.getOrNull() ?: return emptyList()
        if (!response.isSuccessful) return emptyList()
        val parsed = parseProvinceStations(response.body)
        if (parsed.isNotEmpty()) cache.writeProvinceTable(provinceCode, parsed)
        return parsed
    }

    /**
     * `/rest/position` 按 IP 定位：返回 `{"code":"JmxCz","province":"江西省","city":"南昌",...}`。
     *
     * 注意这个 `code` 直接就是可用的 stationid。
     */
    private suspend fun fetchIpBasedStation(): NmcStation? {
        val url = "https://www.nmc.cn/rest/position?_=${System.currentTimeMillis()}"
        val response = runCatching {
            transport.get(url, nmcHeaders(), timeoutMillis)
        }.getOrNull() ?: return null
        if (!response.isSuccessful) return null
        return runCatching {
            val obj = JsonParser.parseString(response.body).asJsonObject
            val code = obj.stringOrNull("code")?.let { WeatherCodeMapper.cleanNmcText(it) }
                ?: return@runCatching null
            NmcStation(
                code = code,
                province = obj.stringOrNull("province").orEmpty(),
                city = obj.stringOrNull("city").orEmpty(),
                url = obj.stringOrNull("url").orEmpty()
            )
        }.getOrNull()
    }

    // ---------------------------------------------------------------------
    // 实况抓取 + 解析
    // ---------------------------------------------------------------------

    private suspend fun fetchStationPayload(stationId: String): JsonObject? {
        val url = "https://www.nmc.cn/rest/weather?stationid=$stationId" +
            "&_=${System.currentTimeMillis()}"
        val response = runCatching {
            transport.get(url, nmcHeaders(), timeoutMillis)
        }.getOrNull() ?: return null
        if (!response.isSuccessful) return null
        val root = runCatching {
            JsonParser.parseString(response.body).asJsonObject
        }.getOrNull() ?: return null
        // nmc 在站号无效时返回 {"msg":"success","code":0,"data":""}，必须当作失败。
        root.intOrNull("code")?.let { if (it != 0) return null }
        val data = root.objOrNull("data") ?: return null
        if (data.entrySet().isEmpty()) return null
        return data
    }

    /**
     * 解析 `data` 段为实况。
     *
     * 关键防坑：
     * - `real.weather.temperature` 才是观测温度，绝不能用 `predict.detail[].day.temperature`；
     * - `img == "9999"` 或 `info == "-"` 时必须走 `predict` 当日现象兜底，
     *   不能把「未知」渲染成「晴」；
     * - `airpressure/rain/windSpeed` 的 9999 哨兵清洗成 null。
     */
    internal fun toObservation(data: JsonObject): ProviderObservation? {
        val real = data.objOrNull("real") ?: return null
        val weather = real.objOrNull("weather") ?: return null
        val wind = real.objOrNull("wind")

        val temperature = WeatherCodeMapper.cleanNmcNumber(weather.doubleOrNull("temperature"))
            ?: return null
        val publishTime = real.stringOrNull("publish_time")
            ?.let { parseNmcDateTime(it) }
            ?: LocalDateTime.now()

        val feelsLike = WeatherCodeMapper.cleanNmcNumber(weather.doubleOrNull("feelst"))
        val humidity = WeatherCodeMapper.cleanNmcNumber(weather.doubleOrNull("humidity"))
            ?.toInt()?.takeIf { it in 0..100 }
        val rain = WeatherCodeMapper.cleanNmcNumber(weather.doubleOrNull("rain"))
        val pressure = WeatherCodeMapper.cleanNmcNumber(weather.doubleOrNull("airpressure"))

        val img = WeatherCodeMapper.cleanNmcText(weather.stringOrNull("img"))
        val info = WeatherCodeMapper.cleanNmcText(weather.stringOrNull("info"))
        val daily = parsePredict(data)
        val currentDay = daily.firstOrNull { it.date == publishTime.toLocalDate() }
            ?: daily.firstOrNull()
        val isNight = publishTime.toLocalTime().hour !in DAY_START_HOUR..DAY_END_HOUR

        // 实况现象：实况 img/info 可用就用它；否则退到当日/当夜的官方预报现象。
        val codeFromReal = WeatherCodeMapper.nmcToWmo(img, info)
        val fallbackInfo = if (isNight) {
            currentDay?.nightInfo?.ifBlank { currentDay.dayInfo }
        } else {
            currentDay?.dayInfo?.ifBlank { currentDay.nightInfo }
        }
        val fallbackImg = if (isNight) currentDay?.nightImg else currentDay?.dayImg
        val weatherCode = codeFromReal
            ?: WeatherCodeMapper.nmcToWmo(fallbackImg, fallbackInfo)
            ?: 3

        val description = info
            ?: fallbackInfo
            ?: ""

        val windDirection = WeatherCodeMapper.cleanNmcNumber(wind?.doubleOrNull("degree"))
        val windSpeed = WeatherCodeMapper.cleanNmcNumber(wind?.doubleOrNull("speed"))
        val windPower = WeatherCodeMapper.cleanNmcText(wind?.stringOrNull("power"))
        val windDirect = WeatherCodeMapper.cleanNmcText(wind?.stringOrNull("direct"))
        val windText = listOf(windDirect, windPower).filterNotNull().joinToString(" ")

        return ProviderObservation(
            source = source,
            time = publishTime,
            temperature = temperature,
            apparentTemperature = feelsLike ?: temperature,
            humidity = humidity,
            windSpeed = windSpeed,
            precipitation = rain ?: 0.0,
            weatherCode = weatherCode,
            description = description,
            windText = windText,
            cloudCover = null,
            windDirection = windDirection,
            surfacePressure = pressure,
            isDay = !isNight,
            stationName = real.objOrNull("station")?.stringOrNull("city").orEmpty(),
            officialDaily = parseOfficialDaily(data, daily)
        )
    }

    /**
     * 把 `predict.detail` 解析成官方逐日预报。
     *
     * 只保留 3 天（与页面展示一致），`img == 9999` 时用 `info` 兜底。
     */
    internal fun parsePredict(data: JsonObject): List<NmcDaily> {
        val detail = data.objOrNull("predict")?.arrOrNull("detail") ?: return emptyList()
        return buildList {
            for (index in 0 until detail.size()) {
                val obj = detail.elementOrNull(index)
                    ?.takeIf { it.isJsonObject }?.asJsonObject ?: continue
                val dateText = obj.stringOrNull("date") ?: continue
                val date = runCatching { LocalDate.parse(dateText.trim()) }.getOrNull() ?: continue
                val day = obj.objOrNull("day")
                val night = obj.objOrNull("night")
                val dayWeather = day?.objOrNull("weather")
                val nightWeather = night?.objOrNull("weather")
                val dayInfo = WeatherCodeMapper.cleanNmcText(dayWeather?.stringOrNull("info")).orEmpty()
                val nightInfo = WeatherCodeMapper.cleanNmcText(nightWeather?.stringOrNull("info")).orEmpty()
                val dayHigh = WeatherCodeMapper.cleanNmcNumber(dayWeather?.doubleOrNull("temperature"))
                val nightLow = WeatherCodeMapper.cleanNmcNumber(nightWeather?.doubleOrNull("temperature"))
                add(
                    NmcDaily(
                        date = date,
                        dayInfo = dayInfo,
                        nightInfo = nightInfo,
                        dayImg = WeatherCodeMapper.cleanNmcText(dayWeather?.stringOrNull("img")),
                        nightImg = WeatherCodeMapper.cleanNmcText(nightWeather?.stringOrNull("img")),
                        high = dayHigh,
                        low = nightLow
                    )
                )
            }
        }
    }

    /** 从 `real.weather.temperature` 读取实况温度（已清洗 9999 哨兵）；缺测返回 null。 */
    internal fun parseCurrentTemperature(data: JsonObject): Double? =
        sanitizeTemperature(
            data.objOrNull("real")?.objOrNull("weather")?.doubleOrNull("temperature")
        )

    /**
     * 解析 `passedchart`（过去 24 小时温度曲线）里属于 [referenceDate] 的温度。
     *
     * nmc 没有未来逐小时，这条曲线是「今日最高温缺测」时唯一可靠的兜底数据：
     * 傍晚 17:00 后它已经包含当天午后的真实高温，足以避免 5°~5° 这种错误展示。
     *
     * 时间格式兼容 `yyyy-MM-dd HH:mm` 与 `HH:mm`；解析不出日期时保留该温度
     * （曲线本身就是最近 24 小时，作为兜底比直接丢弃更合理）。
     */
    internal fun parsePassedChartTemperatures(
        data: JsonObject,
        referenceDate: LocalDate
    ): List<Double> {
        val chart = data.arrOrNull("passedchart") ?: return emptyList()
        return buildList {
            for (index in 0 until chart.size()) {
                val obj = chart.elementOrNull(index)
                    ?.takeIf { it.isJsonObject }?.asJsonObject ?: continue
                val temperature = sanitizeTemperature(obj.doubleOrNull("temperature"))
                    ?: continue
                val time = obj.stringOrNull("time")?.let { text ->
                    parseNmcDateTime(text) ?: parseClockOnDate(text, referenceDate)
                }
                if (time == null || time.toLocalDate() == referenceDate) add(temperature)
            }
        }
    }

    /**
     * 官方逐日的高低温归一化入口。
     *
     * 今日（`publish_time` 当天，缺失时回退系统当天）：结合实况温度与 `passedchart`
     * 逐小时温度，统一走 [normalizeDailyTempRange]；其余日期只做倒挂 / 单侧缺测收敛。
     *
     * 这一步是 `9° 小雨 5°~5°` 的直接修复点：白天最高温为 `9999` 时，最高温由
     * 实况 9° 与逐小时 10° 收敛为 10°，而不是退回夜间低温 5°。
     */
    internal fun parseOfficialDaily(
        data: JsonObject,
        daily: List<NmcDaily> = parsePredict(data)
    ): List<WeatherDaily> {
        if (daily.isEmpty()) return emptyList()
        val publishDate = data.objOrNull("real")?.stringOrNull("publish_time")
            ?.let { parseNmcDateTime(it) }?.toLocalDate()
            ?: LocalDate.now()
        val currentTemperature = parseCurrentTemperature(data)
        val hourlyTemperatures = parsePassedChartTemperatures(data, publishDate)
        return daily.map { day ->
            val isToday = day.date == publishDate
            day.toWeatherDaily(
                currentTemperature = currentTemperature.takeIf { isToday },
                todayHourlyTemperatures = hourlyTemperatures.takeIf { isToday }.orEmpty()
            )
        }
    }

    /** `passedchart.time` 可能只给 `HH:mm`：补上参考日期后即可判日。 */
    private fun parseClockOnDate(text: String, referenceDate: LocalDate): LocalDateTime? =
        runCatching {
            val time = java.time.LocalTime.parse(
                text.trim(),
                DateTimeFormatter.ofPattern("HH:mm")
            )
            referenceDate.atTime(time)
        }.getOrNull()

    internal fun parseProvinceStations(body: String): List<NmcStation> = runCatching {
        JsonParser.parseString(body).asJsonArray.mapNotNull { el ->
            val obj = el.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
            val code = obj.stringOrNull("code") ?: return@mapNotNull null
            NmcStation(
                code = code,
                province = obj.stringOrNull("province").orEmpty(),
                city = obj.stringOrNull("city").orEmpty(),
                url = obj.stringOrNull("url").orEmpty()
            )
        }
    }.getOrDefault(emptyList())

    /** `/rest/position` 解析（单独提出，便于单测）。 */
    internal fun parsePosition(body: String): NmcStation? = runCatching {
        val obj = JsonParser.parseString(body).asJsonObject
        val code = obj.stringOrNull("code")?.let { WeatherCodeMapper.cleanNmcText(it) }
            ?: return@runCatching null
        NmcStation(
            code = code,
            province = obj.stringOrNull("province").orEmpty(),
            city = obj.stringOrNull("city").orEmpty(),
            url = obj.stringOrNull("url").orEmpty()
        )
    }.getOrNull()

    companion object {
        /** 任务书硬性要求：L1 超时 2000ms（连接 + 读取）。 */
        const val TIMEOUT_MILLIS = 2000L

        private const val DAY_START_HOUR = 6
        private const val DAY_END_HOUR = 18

        /** 校区已知站点映射（保留旧实现的正确值，零网络即可命中）。 */
        val KNOWN_CAMPUS_STATIONS: List<Pair<String, String>> = listOf(
            "广兰" to "JmxCz",
            "青岚" to "JmxCz",
            "南昌" to "JmxCz",
            "抚州" to "toCHD"
        )

        /** nmc.cn 强制要求的三条 Header：没有 Referer 会被拒绝。 */
        internal fun nmcHeaders(): Map<String, String> = mapOf(
            "Referer" to "https://www.nmc.cn/",
            "User-Agent" to "Mozilla/5.0 (Linux; Android 16) AppleWebKit/537.36",
            "Accept" to "application/json"
        )

        /** nmc 的时间格式是 `yyyy-MM-dd HH:mm`（`publish_time`）。 */
        internal fun parseNmcDateTime(text: String): LocalDateTime? = runCatching {
            LocalDateTime.parse(text.trim(), DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
        }.getOrNull()

        internal fun parseNmcDateTimeOrNull(text: String?): LocalDateTime? =
            text?.let { parseNmcDateTime(it) }
    }
}

/** nmc 官方逐日预报的中间形态（字段可空，便于哨兵清洗）。 */
internal data class NmcDaily(
    val date: LocalDate,
    val dayInfo: String,
    val nightInfo: String,
    val dayImg: String?,
    val nightImg: String?,
    val high: Double?,
    val low: Double?
) {
    /** 「晴」「多云转小雨」这类展示文案；昼夜相同则只留一个。 */
    val summaryText: String
        get() = when {
            dayInfo.isBlank() -> nightInfo
            nightInfo.isBlank() || dayInfo == nightInfo -> dayInfo
            else -> "${dayInfo}转$nightInfo"
        }

    fun toWeatherDaily(
        currentTemperature: Double? = null,
        todayHourlyTemperatures: List<Double> = emptyList()
    ): WeatherDaily {
        // 逐日以白天现象为主（与 UI「今天/明天」的语义一致），夜间仅用于实况兜底。
        val code = WeatherCodeMapper.nmcToWmo(dayImg, dayInfo)
            ?: WeatherCodeMapper.nmcToWmo(nightImg, nightInfo)
            ?: 3
        // v4：高低温必须经过同一套防御性归一化，绝不允许 day=9999 时把
        // 夜间低温同时当成最高/最低温（真机表现为 `9° 小雨 5°~5°`）。
        val range = normalizeDailyTempRange(
            currentTemp = currentTemperature,
            rawMinTemp = low,
            rawMaxTemp = high,
            todayHourlyTemps = todayHourlyTemperatures
        )
        val maxValue = range?.maxTemperature ?: high ?: low ?: 0.0
        val minValue = range?.minTemperature ?: low ?: high ?: 0.0
        return WeatherDaily(
            date = date,
            weatherCode = code,
            maxTemperature = maxValue,
            minTemperature = minValue,
            precipitationProbabilityMax = 0,
            descriptionOverride = summaryText
        )
    }
}
