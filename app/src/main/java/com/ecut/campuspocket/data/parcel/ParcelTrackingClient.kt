package com.ecut.campuspocket.data.parcel

import com.ecut.campuspocket.network.CampusEndpoints
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/** 一次查单请求。 */
data class TrackingQuery(
    val trackingNo: String,
    /** 已知承运商编码（可空：自动识别）；值来自 [CarrierRule.code]。 */
    val carrierCode: String? = null,
    /** 收件手机后 4 位（顺丰强制；中通 / 圆通 / 韵达等建议携带）。 */
    val phoneTail4: String? = null
)

/** 内嵌网页查单的源：百度快递（默认主源）与快递 100 H5（备选源）。 */
enum class ParcelWebSource(val displayName: String) {
    BAIDU("百度快递"),
    KUAIDI100("快递 100")
}

/** 查单成功返回的轨迹快照。 */
data class TrackingSnapshot(
    val trackingNo: String,
    val carrierCode: String?,
    val status: ParcelStatus,
    val lastTrackSummary: String?,
    val lastTracks: List<String>,
    /** 从轨迹文案中内联识别出的取件码（若有）。 */
    val pickupCode: String?,
    /** 从轨迹文案中内联识别出的归一化驿站名（若有）。 */
    val stationName: String?,
    val platform: ParcelPlatform,
    /** 命中的查询源名称（多源降级时便于诊断）。 */
    val sourceName: String,
    val syncedAt: Long
)

/**
 * 公开查单源模板（纯本地、无 Key）。
 *
 * 模板占位符：`{no}` 单号、`{com}` 快递100 承运商编码、`{carrier}` 内部承运商编码、
 * `{phone}` 手机后 4 位、`{phoneParam}` 仅在有手机后 4 位时展开为 `&phone=1234`。
 * 所有占位值都会 URL 编码，防止单号 / 参数注入。
 *
 * 默认两个源都指向快递100 公开 JSON 查询端点：
 * 主源走移动端 `m.kuaidi100.com/query`（需先访问首页换取会话 Cookie），
 * 备选源走 `www.kuaidi100.com/query`（带 `resultv2=1`）。被限流 / 蜜罐假轨迹 / 返回 HTML 时
 * 静默换下一个，全部失败由前端使用 [ParcelTrackingClient.fallbackH5Url] 内嵌 H5 查单页。
 */
data class TrackingSource(
    val name: String,
    val urlTemplate: String,
    /**
     * 需要先 GET 该地址换取会话 Cookie 的预热地址；null 表示该源无需预热。
     * 仅默认的移动端主源配置，测试 / 自定义源不会触发预热。
     */
    val sessionWarmupUrl: String? = null
) {
    fun buildUrl(
        trackingNo: String,
        carrierCode: String,
        kuaidi100Code: String,
        phoneTail4: String?
    ): String {
        val encodedTail = phoneTail4?.trim()?.takeIf { it.isNotEmpty() }?.let { encode(it) }.orEmpty()
        val phoneParam = if (encodedTail.isEmpty()) "" else "&phone=$encodedTail"
        return urlTemplate
            .replace("{no}", encode(trackingNo))
            .replace("{com}", encode(kuaidi100Code))
            .replace("{carrier}", encode(carrierCode.lowercase()))
            .replace("{phone}", encodedTail)
            .replace("{phoneParam}", phoneParam)
    }

    private fun encode(value: String): String =
        URLEncoder.encode(value, StandardCharsets.UTF_8.name())
}

/**
 * 可选 BYOK、多源查单客户端（OkHttp）。
 *
 * - **BYOK 优先**：配置了有效的快递鸟 / 阿里云查单 API 时，先直连用户自己的接口；
 *   失败 / 蜜罐 / 查无结果再静默回退免 Key 公开源；
 * - **自动识别**：先用 [CarrierDetector] 从前缀 / 规则得出候选承运商（暴力枚举纯数字碰撞候选）；
 *   SF 强制携带手机后 4 位，缺失时不会发请求；中通等支持手机后 4 位的会带上 `phone` 参数；
 * - **多源降级**：按「承运商候选 → 查询源」两层循环，第一个成功解析出轨迹的结果即返回；
 *   网络错误、非 2xx、验证码 / HTML、空轨迹、`status != 200`、蜜罐假轨迹 / 仅「查无结果」一律
 *   静默换下一个，最终返回 null；
 * - **会话预热**：仅默认移动端源在内存无快递100 Cookie 时先 GET 首页换取会话 Cookie；
 *   Cookie 只存在客户端内置的内存 CookieJar 中，不写教务 CampusCookieJar；
 * - **状态保守推进**：把返回轨迹文案交给 [ParcelTextParser]；识别到取件码 / 驿站入库 / 派送中
 *   才推进状态。**查单结果绝不直接置为 `PICKED_UP`**（核销归档权归用户），快递100 `state=3`
 *   且未命中驿站 / 取件码时保持 `IN_TRANSIT`，最新轨迹照常展示；
 * - **短超时**：连接 3s / 读取 5s / 写入 5s / 整次调用 9s，失败快速降级，不阻塞巡检；
 * - **网页查单**：[baiduWebQueryUrl] / [kuaidi100WebQueryUrl] 生成百度快递与快递 100 H5 页面地址，
 *   当公开 JSON 源被限流或弹验证码时前端可直接内嵌查看并提取轨迹回填。
 *
 * 客户端不做持久化、不读写 SharedPreferences；BYOK 密钥由调用方传入，默认完全免 Key；
 * 所有网络调用都可由注入的 OkHttpClient 拦截（JVM 单测用拦截器覆盖，不触网）。
 */
class ParcelTrackingClient(
    client: OkHttpClient,
    private val rules: ParcelRules,
    private val sources: List<TrackingSource> = DEFAULT_SOURCES,
    private val detector: CarrierDetector = CarrierDetector(rules),
    private val parser: ParcelTextParser = ParcelTextParser(rules),
    private val now: () -> Long = { System.currentTimeMillis() },
    /**
     * 可选 BYOK 查单 API 配置提供者（默认 null = 不启用任何鉴权接口）。
     * 配置有效时优先走用户的快递鸟 / 阿里云接口；失败再回退免 Key 源。
     */
    private val apiConfigProvider: () -> ParcelApiConfig? = { null }
) {

    /** 未加短超时的原始客户端：仅在规则热更新重建派生实例时复用。 */
    private val baseClient: OkHttpClient = client

    /**
     * 查单会话专用内存 CookieJar：只保存本次进程查单拿到的 Cookie，
     * 覆盖底层客户端上的教务 CampusCookieJar，绝不把快递100 Cookie 写入教务库。
     */
    private val cookieJar = ParcelCookieJar()

    /** 派生带短超时的客户端；共享连接池与线程调度，不额外占资源。 */
    private val http: OkHttpClient = client.newBuilder()
        .cookieJar(cookieJar)
        .connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .writeTimeout(5, TimeUnit.SECONDS)
        .callTimeout(9, TimeUnit.SECONDS)
        .build()

    fun query(query: TrackingQuery): TrackingSnapshot? =
        query(query.trackingNo, query.carrierCode, query.phoneTail4)

    /**
     * 同步查单（调用方在 IO 线程执行，或在协程里 `withContext(Dispatchers.IO)`）。
     * 任何失败都返回 null（静默降级），不抛异常。
     */
    fun query(trackingNo: String, carrierCode: String? = null, phoneTail4: String? = null): TrackingSnapshot? {
        val detection = detector.detect(trackingNo)
        val no = detection.normalizedTrackingNo.ifBlank { trackingNo.trim().uppercase() }
        if (no.isBlank()) return null
        val tail = CarrierDetector.normalizePhoneTail4(phoneTail4)

        // 候选承运商：显式指定 → 自动识别唯一承运商 → 碰撞候选。去重且保持顺序。
        val carrierCandidates = LinkedHashSet<String>()
        carrierCode?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }?.let { carrierCandidates.add(it) }
        detection.carrierCode?.let { carrierCandidates.add(it) }
        carrierCandidates.addAll(detection.candidates)
        if (carrierCandidates.isEmpty() && apiConfigProviderSafe() == null) return null

        // 查单优先级：用户配置的 BYOK 真实接口 > 免 Key 公开 JSON 源 > 前端内嵌网页查单。
        // 任何异常 / 蜜罐 / 查无结果都静默回退，绝不因为 BYOK 配置不完整而崩溃。
        val byok = apiConfigProviderSafe()
        if (byok != null) {
            val snapshot = runCatching {
                queryByok(byok, no, carrierCandidates.firstOrNull(), tail)
            }.getOrNull()
            if (snapshot != null) return snapshot
        }
        if (carrierCandidates.isEmpty()) return null

        // 单次查单最多预热一次会话；自定义 / 测试源未配置预热地址，不会触发额外请求。
        var attemptedSessionWarmup = false
        for (code in carrierCandidates) {
            val rule = rules.carrier(code) ?: continue
            // 顺丰强制手机后 4 位：缺失时不发无意义请求（也避免误查他人包裹）。
            if (rule.requiresPhoneTail4 && tail == null) continue
            val kuaidi100Code = rule.kuaidi100Code.ifBlank { rule.code.lowercase() }
            for (source in sources) {
                val url = runCatching {
                    source.buildUrl(no, rule.code, kuaidi100Code, tail)
                }.getOrNull() ?: continue
                val warmupUrl = source.sessionWarmupUrl
                if (!attemptedSessionWarmup && warmupUrl != null && !cookieJar.hasKuaidiCookie()) {
                    attemptedSessionWarmup = true
                    warmUpSession(warmupUrl)
                }
                val body = fetch(url) ?: continue
                val snapshot = parseResponse(body, no, rule, source.name) ?: continue
                return snapshot
            }
        }
        return null
    }

    /**
     * 构造 H5 兜底查单 URL（公开页面，无 Key）；无已知承运商时不附带空 `com`。
     * 保留旧方法以兼容既有调用；新代码可按 [ParcelWebSource] 选择百度 / 快递 100。
     */
    fun fallbackH5Url(trackingNo: String, carrierCode: String? = null): String =
        kuaidi100WebQueryUrl(trackingNo, carrierCode)

    /** 快递 100 H5 查单页：`https://m.kuaidi100.com/result.jsp?nu=...(&com=...)`。 */
    fun kuaidi100WebQueryUrl(trackingNo: String, carrierCode: String? = null): String {
        val no = detector.normalize(trackingNo).ifBlank { trackingNo.trim() }
        val resolvedCarrier = carrierCode?.trim()?.takeIf { it.isNotEmpty() }
            ?: detector.detect(no).carrierCode
        val com = resolvedCarrier?.let { rules.kuaidi100Code(it) }.orEmpty()
        val base = "$H5_QUERY_BASE?nu=${encode(no)}"
        return if (com.isBlank()) base else "$base&com=${encode(com)}"
    }

    /** 百度快递网页查单（默认主源，免 Key、极稳）：`https://m.baidu.com/s?word=单号`。 */
    fun baiduWebQueryUrl(trackingNo: String): String {
        val no = detector.normalize(trackingNo).ifBlank { trackingNo.trim() }
        return "$BAIDU_WEB_BASE?word=${encode(no)}"
    }

    /** 按源构造内嵌网页查单 URL。 */
    fun webQueryUrl(
        source: ParcelWebSource,
        trackingNo: String,
        carrierCode: String? = null
    ): String = when (source) {
        ParcelWebSource.BAIDU -> baiduWebQueryUrl(trackingNo)
        ParcelWebSource.KUAIDI100 -> kuaidi100WebQueryUrl(trackingNo, carrierCode)
    }

    /** 规则热更新：用同一份底层 OkHttpClient / 查询源 / 时钟，按新规则重建检测器与解析器。 */
    fun withRules(newRules: ParcelRules): ParcelTrackingClient =
        ParcelTrackingClient(
            client = baseClient,
            rules = newRules,
            sources = sources,
            now = now,
            apiConfigProvider = apiConfigProvider
        )

    /** 读取 BYOK 配置；任何异常都按未配置处理，绝不抛给调用方。 */
    private fun apiConfigProviderSafe(): ParcelApiConfig? =
        runCatching { apiConfigProvider() }.getOrNull()?.takeIf { it.isConfigured }

    /** 按当前 BYOK 模式发起用户自己的查单接口；失败返回 null 由调用方回退免 Key 源。 */
    private fun queryByok(
        config: ParcelApiConfig,
        trackingNo: String,
        carrierCode: String?,
        phoneTail4: String?
    ): TrackingSnapshot? = when (config.mode) {
        ParcelApiMode.NONE -> null
        ParcelApiMode.KDNIAO -> queryKdniao(config, trackingNo, carrierCode)
        ParcelApiMode.ALIYUN_APPCODE ->
            queryAliyun(config, trackingNo, carrierCode, phoneTail4)
    }

    /** 快递鸟免费版（RequestType=1002 / DataType=2）直连查询。 */
    private fun queryKdniao(
        config: ParcelApiConfig,
        trackingNo: String,
        carrierCode: String?
    ): TrackingSnapshot? {
        val shipperCode = kdniaoShipperCode(carrierCode)
        val requestData = JsonObject().apply {
            addProperty("LogisticCode", trackingNo)
            if (!shipperCode.isNullOrBlank()) addProperty("ShipperCode", shipperCode)
        }.toString()
        val dataSign = ParcelApiSignatures.kdniaoDataSignRaw(requestData, config.kdniaoAppKey)
        val form = buildString {
            append("RequestData=").append(encode(requestData))
            append("&EBusinessID=").append(encode(config.kdniaoBusinessId))
            append("&RequestType=1002")
            append("&DataType=2")
            append("&DataSign=").append(encode(dataSign))
        }
        val body = postForm(
            url = KDNIAO_ENDPOINT,
            form = form,
            headers = mapOf(
                "Accept" to "application/json, text/plain, */*",
                "Accept-Language" to "zh-CN,zh;q=0.9"
            )
        ) ?: return null
        val root = runCatching { JsonParser.parseString(body).asJsonObject }.getOrNull() ?: return null
        val success = runCatching { root.get("Success")?.asBoolean }.getOrNull()
        if (success == false) return null
        val traces = runCatching { root.getAsJsonArray("Traces") }.getOrNull() ?: return null
        val tracks = traces.mapNotNull { element ->
            val obj = runCatching { element.asJsonObject }.getOrNull() ?: return@mapNotNull null
            val context = obj.stringOrNull("AcceptStation")?.trim()?.takeIf { it.isNotEmpty() }
                ?: return@mapNotNull null
            val time = obj.stringOrNull("AcceptTime")?.trim()?.takeIf { it.isNotEmpty() }
            KuaidiTrack(time = time, context = context)
        }
        if (tracks.isEmpty()) return null
        return buildSnapshot(
            tracks = tracks,
            trackingNo = trackingNo,
            carrierCode = carrierCode,
            state = root.stringOrNull("State"),
            sourceName = "kdniao",
            rule = rules.carrier(carrierCode)
        )
    }

    /** 阿里云市场快递 API（AppCode 鉴权，URL 模板可自由修改）。 */
    private fun queryAliyun(
        config: ParcelApiConfig,
        trackingNo: String,
        carrierCode: String?,
        phoneTail4: String?
    ): TrackingSnapshot? {
        val com = carrierCode?.let { rules.kuaidi100Code(it) }.orEmpty()
        val url = config.aliyunUrlTemplate
            .replace("{no}", encode(trackingNo))
            .replace("{com}", encode(com))
            .replace("{carrier}", encode(carrierCode.orEmpty().lowercase()))
            .replace("{phone}", encode(phoneTail4.orEmpty()))
        val body = getJson(
            url = url,
            headers = mapOf(
                "Authorization" to "APPCODE ${config.aliyunAppCode}",
                "Accept" to "application/json, text/plain, */*",
                "Accept-Language" to "zh-CN,zh;q=0.9"
            )
        ) ?: return null
        val root = runCatching { JsonParser.parseString(body).asJsonObject }.getOrNull() ?: return null

        val objects = LinkedHashSet<JsonObject>()
        fun collectArray(element: JsonElement?) {
            val array: JsonArray = element?.takeIf { it.isJsonArray }?.asJsonArray ?: return
            array.forEach { item ->
                if (item.isJsonObject) objects.add(item.asJsonObject)
            }
        }
        fun collectObject(container: JsonObject?) {
            if (container == null) return
            collectArray(container.get("list"))
            collectArray(container.get("data"))
            collectArray(container.get("traces"))
            if (container.has("ftime") || container.has("time")) objects.add(container)
        }

        val result = root.get("result")
        if (result != null && result.isJsonObject) {
            val resultObj = result.asJsonObject
            collectArray(resultObj.get("list"))
            collectArray(resultObj.get("data"))
            resultObj.get("data")?.takeIf { it.isJsonObject }?.let {
                collectObject(it.asJsonObject)
            }
            if (resultObj.has("ftime") || resultObj.has("time")) objects.add(resultObj)
        } else {
            collectArray(result)
        }
        val data = root.get("data")
        if (data != null && data.isJsonArray) {
            collectArray(data)
        } else if (data != null && data.isJsonObject) {
            collectObject(data.asJsonObject)
        }

        val tracks = objects.mapNotNull { obj ->
            val context = obj.firstString(
                "context", "status", "AcceptStation", "remark", "desc", "statusText", "message"
            )?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val time = obj.firstString("time", "ftime", "AcceptTime", "date", "datetime")
                ?.trim()?.takeIf { it.isNotEmpty() }
            KuaidiTrack(time = time, context = context)
        }
        if (tracks.isEmpty()) return null
        val state = root.stringOrNull("state")
            ?: root.get("result")?.takeIf { it.isJsonObject }?.asJsonObject?.stringOrNull("state")
        return buildSnapshot(
            tracks = tracks,
            trackingNo = trackingNo,
            carrierCode = carrierCode,
            state = state,
            sourceName = "aliyun-appcode",
            rule = rules.carrier(carrierCode)
        )
    }

    private fun JsonObject.firstString(vararg keys: String): String? {
        for (key in keys) {
            val value = stringOrNull(key)?.trim()
            if (!value.isNullOrEmpty()) return value
        }
        return null
    }

    private fun kdniaoShipperCode(carrierCode: String?): String? {
        val code = carrierCode?.trim()?.uppercase()?.takeIf { it.isNotEmpty() } ?: return null
        return when (code) {
            "JT" -> "JTSD"
            else -> code
        }
    }

    /** 阿里云 / 快递鸟通用 GET（不携带快递 100 的 Referer / Origin / Cookie）。 */
    private fun getJson(url: String, headers: Map<String, String>): String? = runCatching {
        val parsedUrl = url.toHttpUrlOrNull() ?: return@runCatching null
        val builder = Request.Builder()
            .url(parsedUrl)
            .header("User-Agent", USER_AGENT)
            .get()
        headers.forEach { (name, value) -> builder.header(name, value) }
        http.newCall(builder.build()).execute().use { response ->
            if (!response.isSuccessful) null else response.body?.string()
        }
    }.getOrNull()

    /** 表单 POST（快递鸟接口），失败 / 非 2xx 返回 null。 */
    private fun postForm(url: String, form: String, headers: Map<String, String>): String? = runCatching {
        val parsedUrl = url.toHttpUrlOrNull() ?: return@runCatching null
        val builder = Request.Builder()
            .url(parsedUrl)
            .header("User-Agent", USER_AGENT)
            .header("Content-Type", "application/x-www-form-urlencoded; charset=utf-8")
            .post(form.toRequestBody(FORM_MEDIA_TYPE))
        headers.forEach { (name, value) -> builder.header(name, value) }
        http.newCall(builder.build()).execute().use { response ->
            if (!response.isSuccessful) null else response.body?.string()
        }
    }.getOrNull()

    private fun fetch(url: String): String? = runCatching {
        val parsedUrl = url.toHttpUrlOrNull() ?: return@runCatching null
        val builder = Request.Builder()
            .url(parsedUrl)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/json, text/javascript, */*; q=0.01")
            .header("Accept-Language", "zh-CN,zh;q=0.9")
            .header("Referer", SESSION_BASE_URL)
            .header("Origin", SESSION_ORIGIN)
            .header("X-Requested-With", "XMLHttpRequest")
            .get()
        cookieJar.cookieHeader(parsedUrl)?.let { builder.header("Cookie", it) }
        http.newCall(builder.build()).execute().use { response ->
            cacheResponseCookies(response)
            if (!response.isSuccessful) null else response.body?.string()
        }
    }.getOrNull()

    /**
     * 静默访问移动端首页换取会话 Cookie。使用同一个带内存 CookieJar 的 OkHttpClient
     * （因此仍会经过单测注入的拦截器，不触网），失败 / 超时直接忽略并继续查单。
     */
    private fun warmUpSession(url: String) {
        runCatching {
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", USER_AGENT)
                .header(
                    "Accept",
                    "text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,*/*;q=0.8"
                )
                .header("Accept-Language", "zh-CN,zh;q=0.9")
                .get()
                .build()
            val call = http.newCall(request)
            call.timeout().timeout(SESSION_WARMUP_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            call.execute().use { response ->
                cacheResponseCookies(response)
            }
        }
    }

    /** 内存 CookieJar 不依赖 OkHttp 自动回填（单测拦截器会短路），这里显式兜底保存 Set-Cookie。 */
    private fun cacheResponseCookies(response: Response) {
        val setCookies = response.headers("Set-Cookie")
        if (setCookies.isEmpty()) return
        val url = response.request.url
        val parsed = setCookies.mapNotNull { raw ->
            runCatching { Cookie.parse(url, raw) }.getOrNull()
        }
        if (parsed.isNotEmpty()) cookieJar.saveFromResponse(url, parsed)
    }

    /**
     * 解析快递100 风格响应：`{status, message, state, data:[{ftime,time,context}]}`。
     * 任何不符合结构的响应（HTML 验证码页 / 限流文案 / 空数据）返回 null。
     */
    private fun parseResponse(
        body: String,
        trackingNo: String,
        rule: CarrierRule,
        sourceName: String
    ): TrackingSnapshot? {
        val root = runCatching { JsonParser.parseString(body).asJsonObject }.getOrNull() ?: return null
        val status = root.stringOrNull("status")
        if (status != null && status != "200") return null
        val data = runCatching { root.getAsJsonArray("data") }.getOrNull() ?: return null
        if (data.size() == 0) return null

        val tracks = data.mapNotNull { element ->
            val obj = runCatching { element.asJsonObject }.getOrNull() ?: return@mapNotNull null
            val context = obj.stringOrNull("context")?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            KuaidiTrack(
                time = obj.stringOrNull("ftime")?.trim()?.takeIf { it.isNotEmpty() }
                    ?: obj.stringOrNull("time")?.trim()?.takeIf { it.isNotEmpty() },
                context = context
            )
        }
        if (tracks.isEmpty()) return null
        return buildSnapshot(
            tracks = tracks,
            trackingNo = trackingNo,
            carrierCode = rule.code,
            state = root.stringOrNull("state"),
            sourceName = sourceName,
            rule = rule
        )
    }

    /**
     * 把任意查单源（公开 JSON / 快递鸟 / 阿里云）的轨迹统一转成 [TrackingSnapshot]。
     *
     * 铁律：这里**绝不产生 PICKED_UP**。`state=3` / 已签收只影响文案解析，
     * 是否「待取」由取件码 / 驿站 / 最新轨迹关键词决定；核销归档权始终归用户。
     */
    private fun buildSnapshot(
        tracks: List<KuaidiTrack>,
        trackingNo: String,
        carrierCode: String?,
        state: String?,
        sourceName: String,
        rule: CarrierRule?
    ): TrackingSnapshot? {
        if (tracks.isEmpty()) return null
        val contexts = tracks.map { it.context }
        // 反爬蜜罐假轨迹与「查无结果」硬熔断：返回 null 交给上层换源 / 降级，绝不落库展示。
        if (isHoneypotTracks(contexts) || isNoResultOnly(contexts)) return null

        val combinedContext = contexts.joinToString("\n")
        val notices = runCatching { parser.parse(combinedContext) }.getOrNull().orEmpty()
        val pickupNotice = notices.firstOrNull { !it.pickupCode.isNullOrBlank() }
            ?: notices.firstOrNull { !it.stationName.isNullOrBlank() }
        // 只有带取件码或明确「到站 + 驿站」的 notice 才能把状态推进到待取。
        val pickupCode = pickupNotice?.pickupCode
        val stationName = pickupNotice?.stationName ?: pickupNotice?.stationRawName

        val normalizedState = state?.trim()
        val latestTrack = tracks.first().context
        // 核销归档权归用户：查单结果绝不置为 PICKED_UP。
        // state=3 / 已签收在国内常被驿站代收 / 提前签收 / 旧单号历史轨迹复用，必须靠文案细分。
        val pickupInbound = pickupCode != null ||
            (pickupNotice?.isPickupReady == true && stationName != null) ||
            PICKUP_INBOUND_KEYWORDS.any { latestTrack.contains(it) }
        val outForDelivery = normalizedState == "5" ||
            DELIVERY_KEYWORDS.any { latestTrack.contains(it) }
        val statusEnum = when {
            pickupInbound -> ParcelStatus.READY_FOR_PICKUP
            outForDelivery -> ParcelStatus.OUT_FOR_DELIVERY
            else -> ParcelStatus.IN_TRANSIT
        }
        val platform = when {
            pickupNotice != null && pickupNotice.platform != ParcelPlatform.OTHER -> pickupNotice.platform
            rule?.code == "JD" -> ParcelPlatform.JD
            else -> ParcelPlatform.OTHER
        }
        val displayTracks = tracks.map { track ->
            if (track.time != null) "${track.time} ${track.context}" else track.context
        }.take(ParcelMerger.MAX_TRACKS)

        return TrackingSnapshot(
            trackingNo = trackingNo,
            carrierCode = carrierCode ?: rule?.code,
            status = statusEnum,
            lastTrackSummary = tracks.first().context,
            lastTracks = displayTracks,
            pickupCode = pickupCode,
            stationName = stationName,
            platform = platform,
            sourceName = sourceName,
            syncedAt = now()
        )
    }

    private fun JsonElement.stringOrNull(key: String): String? {
        if (!isJsonObject) return null
        val value = asJsonObject.get(key) ?: return null
        if (value.isJsonNull || !value.isJsonPrimitive) return null
        return runCatching { value.asString }.getOrNull()
    }

    private fun encode(value: String): String =
        URLEncoder.encode(value, StandardCharsets.UTF_8.name())

    companion object {
        /** 标准手机 Chrome UA（绝不再使用自定义 CampusPocket UA，避免触发反爬蜜罐）。 */
        const val USER_AGENT = CampusEndpoints.MOBILE_BROWSER_USER_AGENT
        const val SESSION_BASE_URL = "https://m.kuaidi100.com/"
        const val SESSION_ORIGIN = "https://m.kuaidi100.com"
        const val H5_QUERY_BASE = "https://m.kuaidi100.com/result.jsp"
        const val BAIDU_WEB_BASE = "https://m.baidu.com/s"
        const val KDNIAO_ENDPOINT = "https://api.kdniao.com/Ebusiness/EbusinessOrderHandle.aspx"
        private const val SESSION_WARMUP_TIMEOUT_MS = 4_000L
        private val FORM_MEDIA_TYPE = "application/x-www-form-urlencoded".toMediaType()

        /** 最新轨迹命中这些入库 / 待取关键词才推进到 READY_FOR_PICKUP。 */
        val PICKUP_INBOUND_KEYWORDS: List<String> = listOf(
            "驿站", "快递柜", "丰巢", "代收", "待取", "自提", "取件码", "已入库", "存放"
        )

        /** 最新轨迹命中这些派送关键词推进到 OUT_FOR_DELIVERY。 */
        val DELIVERY_KEYWORDS: List<String> = listOf(
            "派送中", "派件中", "正在为您派件"
        )

        /**
         * 默认查询源：快递100 公开 JSON 接口（主 / 备两个版本，均免 Key）。
         * 主源是移动端 m 站（反爬蜜罐只在缺少会话 Cookie 时触发，故配置首页预热）；
         * 备选源是 www 站 resultv2 版本。
         */
        val DEFAULT_SOURCES: List<TrackingSource> = listOf(
            TrackingSource(
                name = "kuaidi100-json",
                urlTemplate = "https://m.kuaidi100.com/query?type={com}&postid={no}&id=1&valicode=&temp=0.5{phoneParam}",
                sessionWarmupUrl = SESSION_BASE_URL
            ),
            TrackingSource(
                name = "kuaidi100-json-basic",
                urlTemplate = "https://www.kuaidi100.com/query?type={com}&postid={no}&resultv2=1{phoneParam}"
            )
        )
    }
}

/**
 * 查单专用轻量内存 CookieJar。
 *
 * 只保存本次进程查单会话的 Cookie，不落库、不读写教务 Cookie；进程退出即清空。
 */
private class ParcelCookieJar : CookieJar {
    private val cookies = ConcurrentHashMap<String, Cookie>()

    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        val now = System.currentTimeMillis()
        return cookies.values
            .filter { it.expiresAt > now && it.matches(url) }
            .sortedBy { it.name }
    }

    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        val now = System.currentTimeMillis()
        cookies.forEach { cookie ->
            val key = "${cookie.domain}|${cookie.name}|${cookie.path}"
            if (cookie.expiresAt <= now) {
                this.cookies.remove(key)
            } else {
                this.cookies[key] = cookie
            }
        }
    }

    /** 显式生成 Cookie 请求头：单测拦截器会短路 OkHttp 的 CookieJar 自动回填。 */
    fun cookieHeader(url: HttpUrl): String? {
        val matched = loadForRequest(url)
        if (matched.isEmpty()) return null
        return matched.joinToString("; ") { "${it.name}=${it.value}" }
    }

    fun hasKuaidiCookie(): Boolean {
        val now = System.currentTimeMillis()
        return cookies.values.any { cookie ->
            cookie.expiresAt > now && cookie.domain.contains("kuaidi100.com", ignoreCase = true)
        }
    }
}

/** 快递100 响应里的一条轨迹（私有中间模型）。 */
private data class KuaidiTrack(val time: String?, val context: String)

/**
 * 反爬蜜罐假轨迹判定（纯函数）。
 *
 * 快递100 对缺少会话 / 指纹异常的自定义 UA 请求会返回 `status=200` 的伪造轨迹：
 * - 联系电话占位 `000-0000-0001`；
 * - 固定揽收员「小周」；
 * - 同一响应中多个不同营业点反复 `快件已由【` 揽收。
 * 命中任一特征即判定为假数据，调用方必须立即丢弃并换源 / 降级。
 */
fun isHoneypotTracks(tracks: List<String>): Boolean {
    var pickupCount = 0
    for (track in tracks) {
        if (track.contains("000-0000-0001")) return true
        val compact = track.filterNot { it.isWhitespace() }
        if (compact.contains("揽收员：小周") || compact.contains("揽收员:小周")) return true
        pickupCount += countOccurrences(track, "快件已由【")
        if (pickupCount >= 2) return true
    }
    return false
}

/**
 * 仅「查无结果」类空响应判定（纯函数）。
 *
 * 快递100 对空单同样返回 `status=200`，但 data 里只有「查无结果 / 暂无物流信息 /
 * 暂无轨迹 / 无此单号」。此类响应必须返回 null，绝不能覆盖已有轨迹或落库。
 */
fun isNoResultOnly(tracks: List<String>): Boolean {
    if (tracks.isEmpty()) return false
    return tracks.all { track ->
        NO_RESULT_NOISE.replace(track, "") in NO_RESULT_MARKERS
    }
}

private val NO_RESULT_MARKERS = setOf("查无结果", "暂无物流信息", "暂无轨迹", "无此单号")
private val NO_RESULT_NOISE = Regex("[\\s。.！!，,；;]+")

private fun countOccurrences(text: String, needle: String): Int {
    if (needle.isEmpty()) return 0
    var count = 0
    var index = text.indexOf(needle)
    while (index >= 0) {
        count++
        index = text.indexOf(needle, index + needle.length)
    }
    return count
}

/**
 * 自动轮询退避策略（纯函数）。
 *
 * - `IN_TRANSIT`：上次同步后至少 **90 分钟**才自动轮询；
 * - `OUT_FOR_DELIVERY`：至少 **20 分钟**；
 * - `READY_FOR_PICKUP` / `PICKED_UP`：**停止自动轮询**（待取提醒靠取件码推送，不靠反复查单）；
 * - 手动强制刷新（[shouldPoll] 的 `force = true`）不受冷却限制，可刷新任意状态。
 *
 * `lastSyncedAt <= 0` 表示从未同步过，首次自动轮询立即放行。
 */
object ParcelPollingPolicy {
    const val IN_TRANSIT_COOLDOWN_MILLIS: Long = 90L * 60L * 1000L
    const val OUT_FOR_DELIVERY_COOLDOWN_MILLIS: Long = 20L * 60L * 1000L

    /** 自动轮询冷却间隔；终态 / 待取返回 null 表示停止自动轮询。 */
    fun cooldownMillis(status: ParcelStatus): Long? = when (status) {
        ParcelStatus.IN_TRANSIT -> IN_TRANSIT_COOLDOWN_MILLIS
        ParcelStatus.OUT_FOR_DELIVERY -> OUT_FOR_DELIVERY_COOLDOWN_MILLIS
        ParcelStatus.READY_FOR_PICKUP, ParcelStatus.PICKED_UP -> null
    }

    fun shouldAutoPoll(status: ParcelStatus, lastSyncedAt: Long, now: Long): Boolean {
        val cooldown = cooldownMillis(status) ?: return false
        if (lastSyncedAt <= 0L) return true
        return now - lastSyncedAt >= cooldown
    }

    fun shouldPoll(
        status: ParcelStatus,
        lastSyncedAt: Long,
        now: Long,
        force: Boolean = false
    ): Boolean = force || shouldAutoPoll(status, lastSyncedAt, now)

    /** 下一次允许自动轮询的时间戳；停止自动轮询时为 null。 */
    fun nextAutoPollAt(status: ParcelStatus, lastSyncedAt: Long): Long? {
        val cooldown = cooldownMillis(status) ?: return null
        return lastSyncedAt.coerceAtLeast(0L) + cooldown
    }
}
