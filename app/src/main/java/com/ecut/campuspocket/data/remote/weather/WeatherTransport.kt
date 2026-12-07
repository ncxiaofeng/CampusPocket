package com.ecut.campuspocket.data.remote.weather

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/** 一次 HTTP 抓取的结果（含条件请求所需的响应头）。 */
internal data class WeatherHttpResponse(
    val code: Int,
    val body: String,
    val lastModified: String? = null,
    val expiresAtMillis: Long = 0L
) {
    val isSuccessful: Boolean get() = code in 200..299
    val isNotModified: Boolean get() = code == 304
}

/**
 * 天气数据源的网络传输抽象。
 *
 * 抽出接口的目的：让每个 provider 的解析逻辑可以在**纯 JVM 单元测试**里
 * 直接喂 JSON 字符串验证，不需要真机网络，也不需要 MockWebServer。
 */
internal interface WeatherHttpTransport {
    suspend fun get(
        url: String,
        headers: Map<String, String>,
        timeoutMillis: Long,
        ifModifiedSince: String? = null
    ): WeatherHttpResponse
}

/**
 * OkHttp 实现。
 *
 * 每次调用按数据源的超时上限构建**共享**的派生客户端（同超时值只建一次），
 * 避免每帧 new 一个 OkHttpClient（那会丢掉连接池并泄漏线程）。
 */
internal class OkHttpWeatherTransport(
    private val baseClient: OkHttpClient
) : WeatherHttpTransport {

    private val clients = ConcurrentHashMap<Long, OkHttpClient>()

    private fun clientFor(timeoutMillis: Long): OkHttpClient =
        clients.getOrPut(timeoutMillis) {
            baseClient.newBuilder()
                .connectTimeout(timeoutMillis, TimeUnit.MILLISECONDS)
                .readTimeout(timeoutMillis, TimeUnit.MILLISECONDS)
                .writeTimeout(timeoutMillis, TimeUnit.MILLISECONDS)
                .callTimeout(timeoutMillis, TimeUnit.MILLISECONDS)
                .followRedirects(true)
                // 天气数据是公开只读资源；不复用校园 CookieJar。
                .cookieJar(okhttp3.CookieJar.NO_COOKIES)
                .build()
        }

    override suspend fun get(
        url: String,
        headers: Map<String, String>,
        timeoutMillis: Long,
        ifModifiedSince: String?
    ): WeatherHttpResponse = withContext(Dispatchers.IO) {
        val builder = Request.Builder().url(url).get()
        headers.forEach { (name, value) -> builder.header(name, value) }
        if (!ifModifiedSince.isNullOrBlank()) {
            builder.header("If-Modified-Since", ifModifiedSince)
        }
        clientFor(timeoutMillis).newCall(builder.build()).execute().use { response ->
            val code = response.code
            val expiresMillis = response.header("Expires")
                ?.let { parseHttpDateMillis(it) }
                ?: 0L
            WeatherHttpResponse(
                code = code,
                body = if (code == 304) "" else response.body?.string().orEmpty(),
                lastModified = response.header("Last-Modified"),
                expiresAtMillis = expiresMillis
            )
        }
    }

    private fun parseHttpDateMillis(text: String): Long? = runCatching {
        ZonedDateTime.parse(text.trim(), DateTimeFormatter.RFC_1123_DATE_TIME)
            .toInstant()
            .toEpochMilli()
    }.getOrNull()
}

/** HTTP 非成功状态码 → 统一异常（熔断器据此累加连续失败次数）。 */
internal fun httpFailure(url: String, code: Int): IOException =
    IOException("天气服务返回 HTTP $code（$url）")

/** HTTP 304 → 不是失败，由调用方复用上次解析结果。 */
internal fun notModifiedMarker(url: String, code: Int): Boolean = code == 304
