package com.ecut.campuspocket.data.claim

import com.ecut.campuspocket.data.RuntimeConfigTextParser
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.IOException
import java.net.URLEncoder
import java.security.PrivateKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * 官网 `cp_claim` **v2** 基地址（与官网 `DEFAULT_BASE_URL` 一致，可注入以指向 MockWebServer）。
 */
const val DEFAULT_CLAIM_BASE_URL = "https://ecut.app.ncxiaofeng.top"

/** 单个响应体的最大字节数，防御异常服务端 / 中间人塞入超大内容。 */
private const val MAX_RESPONSE_BYTES = 16 * 1024

/** 领取码字符集（与官网 `CLAIM_CODE_CHARSET` 一致，剔除 0/O/1/I）。 */
private const val CLAIM_CODE_CHARSET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"

private const val CLAIM_CODE_LENGTH = 8

/**
 * 一次 `POST` 的响应。只暴露状态码与文本，避免把 OkHttp 类型泄漏进可注入的传输层。
 */
data class ClaimHttpResponse(val statusCode: Int, val body: String)

/**
 * HTTP 传输层的可注入抽象。
 *
 * 这里刻意只有 `post`：`cp_claim` v2 **没有** DELETE / 阅后即焚接口
 * （服务端在 `fetch` 成功时自行删除会话），从类型层面就杜绝旧版 v1 的销毁逻辑复活。
 */
fun interface ClaimHttpTransport {
    fun post(url: String, jsonBody: String): ClaimHttpResponse
}

/** 真实传输层：无 Cookie、禁止重定向，逐字节按官网 `/api/claim/...` 契约收发 JSON。 */
class OkHttpClaimTransport(private val client: OkHttpClient) : ClaimHttpTransport {

    override fun post(url: String, jsonBody: String): ClaimHttpResponse {
        val request = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .post(jsonBody.toRequestBody(JSON_MEDIA_TYPE))
            .build()
        return client.newCall(request).execute().use { response ->
            val bytes = response.body?.bytes() ?: ByteArray(0)
            if (bytes.size > MAX_RESPONSE_BYTES) {
                throw ClaimException("官网返回内容异常（体积超限）")
            }
            ClaimHttpResponse(response.code, String(bytes, Charsets.UTF_8))
        }
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}

/** 官网返回的密文信封（`v2`）。 */
data class ClaimEnvelope(
    val version: Int,
    val code: String,
    val serverPub: String,
    val salt: String,
    val iv: String,
    val ct: String
) {
    companion object {
        fun fromJson(json: JsonObject): ClaimEnvelope? {
            val serverPub = json.stringOrNull("serverPub") ?: return null
            val salt = json.stringOrNull("salt") ?: return null
            val iv = json.stringOrNull("iv") ?: return null
            val ct = json.stringOrNull("ct") ?: return null
            val code = json.stringOrNull("code") ?: return null
            val version = json.get("v")?.takeIf { it.isJsonPrimitive }?.asInt ?: 0
            return ClaimEnvelope(version, code, serverPub, salt, iv, ct)
        }
    }
}

/** `fetch` 的两种正常结果：仍在等待网页验证 / 已经拿到可解密信封。 */
sealed interface ClaimFetchResult {

    /** 202：官网还没提交兑换码，继续等。 */
    data object Pending : ClaimFetchResult

    /**
     * 200：信封已解密。
     *
     * [values] 用 `RuntimeConfigTextParser.KEY_*` 作为键；[sealedFields] 是 `"e"/"u"/"h"`。
     */
    data class Ready(
        val values: Map<String, String>,
        val sealedFields: Set<String>,
        val scope: String
    ) : ClaimFetchResult
}

/** 面向用户的领取失败：message 可直接展示，code / httpStatus 便于诊断与测试断言。 */
class ClaimException(
    message: String,
    val code: String? = null,
    val httpStatus: Int = 0,
    cause: Throwable? = null
) : Exception(message, cause)

/** `init` 成功后的领取会话（设备短码 + 过期时间 + 网页回跳地址）。 */
data class ClaimInitResult(
    val code: String,
    val expiresAtEpochSec: Long,
    val claimUrl: String
)

/**
 * 进程内的一次有效领取会话。
 *
 * **临时 ECDH 私钥只活在内存里**：用完 / 取消 / 过期立刻 [destroy]，
 * 绝不写 SharedPreferences、Keychain 或日志；进程被杀后该会话自动作废，
 * 用户需要重新点「获取本机领取码」（官网侧 pending 会话会自然过期）。
 */
class ActiveClaimSession internal constructor(
    val code: String,
    val claimUrl: String,
    val expiresAtEpochSec: Long,
    val deviceId: String,
    ephemeralPublicRaw: ByteArray,
    privateKey: PrivateKey
) {
    private val ephemeralPublic: ByteArray = ephemeralPublicRaw.copyOf()

    @Volatile
    private var ephemeralPrivate: PrivateKey? = privateKey

    val ephemeralPublicKeyRaw: ByteArray
        get() = ephemeralPublic.copyOf()

    fun isExpired(nowEpochSec: Long): Boolean = nowEpochSec >= expiresAtEpochSec

    internal fun requirePrivateKey(): PrivateKey =
        ephemeralPrivate ?: throw ClaimException("本次领取会话已失效，请重新获取本机领取码")

    /** 立刻清空内存中的临时私钥与临时公钥（幂等）。 */
    fun destroy() {
        ephemeralPrivate = null
        ephemeralPublic.fill(0)
    }
}

/**
 * `cp_claim` v2 客户端：`init` 取设备短码 → 用户在网页提交兑换码 → `fetch` 拉取并解密。
 *
 * 契约逐字节对齐官网 `functions/api/claim/`：
 * - `init` 签名原文 `init|devicePub|ephemeralPub|ts|nonce`；
 * - `fetch` 签名原文 `fetch|code|ts|nonce`；
 * - 202 = pending，200 = ready（`envelope` 用内存中的临时私钥解），其它状态取 `message`。
 */
class CpClaimV2Client(
    private val transport: ClaimHttpTransport,
    private val deviceKey: ClaimDeviceKey,
    private val baseUrl: String = DEFAULT_CLAIM_BASE_URL,
    private val platform: String = "android",
    private val nowEpochSec: () -> Long = { System.currentTimeMillis() / 1000L },
    private val nonce: () -> String = { ClaimCrypto.randomNonce() }
) {

    private val normalizedBaseUrl: String = baseUrl.trim().trimEnd('/')

    /** 发起领取：生成一次性 ECDH 密钥对 → `POST /api/claim/init`。 */
    suspend fun initClaim(): ActiveClaimSession = withContext(Dispatchers.IO) {
        val devicePubRaw = requireDevicePublicKey()
        val ephemeralPair = ClaimCrypto.generateP256KeyPair()
        val ephemeralPubRaw = ClaimCrypto.encodeRawPublicKey(ephemeralPair.public)
        val devicePub = ClaimCrypto.base64UrlEncode(devicePubRaw)
        val ephemeralPub = ClaimCrypto.base64UrlEncode(ephemeralPubRaw)
        val ts = nowEpochSec()
        val requestNonce = nonce()
        val message = ClaimCrypto.buildInitSignMessage(devicePub, ephemeralPub, ts, requestNonce)
        val signature = signMessage(message)

        val body = JsonObject().apply {
            addProperty("devicePub", devicePub)
            addProperty("ephemeralPub", ephemeralPub)
            addProperty("ts", ts)
            addProperty("nonce", requestNonce)
            addProperty("platform", platform)
            addProperty("sig", signature)
        }.toString()

        val response = try {
            transport.post("$normalizedBaseUrl/api/claim/init", body)
        } catch (error: IOException) {
            throw ClaimException("无法连接官网，请检查网络后重试", cause = error)
        } catch (error: ClaimException) {
            throw error
        } catch (error: Exception) {
            throw ClaimException("领取码申请失败：${error.message ?: "网络异常"}", cause = error)
        }

        if (response.statusCode !in 200..299) {
            throw failureFrom(response, fallback = "领取码申请失败")
        }
        val json = parseObject(response.body) ?: throw ClaimException("官网返回格式异常，请稍后重试")
        if (json.booleanOrNull("ok") == false) {
            throw ClaimException(
                message = json.stringOrNull("message") ?: "领取码申请失败",
                code = json.stringOrNull("code"),
                httpStatus = response.statusCode
            )
        }
        val code = json.stringOrNull("code") ?: throw ClaimException("官网未返回领取码，请稍后重试")
        val expiresAt = json.get("expiresAt")?.takeIf { it.isJsonPrimitive }?.asLong ?: (ts + 300)
        val claimUrl = json.stringOrNull("claimUrl")
            ?: "$normalizedBaseUrl/claim?code=${URLEncoder.encode(code, "UTF-8")}"

        ActiveClaimSession(
            code = code,
            claimUrl = claimUrl,
            expiresAtEpochSec = expiresAt,
            deviceId = ClaimCrypto.deviceId(devicePubRaw),
            ephemeralPublicRaw = ephemeralPubRaw,
            privateKey = ephemeralPair.private
        )
    }

    /** 拉取并解密配置信封；pending 时返回 [ClaimFetchResult.Pending]。 */
    suspend fun fetchClaim(session: ActiveClaimSession): ClaimFetchResult = withContext(Dispatchers.IO) {
        val ts = nowEpochSec()
        val requestNonce = nonce()
        val message = ClaimCrypto.buildFetchSignMessage(session.code, ts, requestNonce)
        val signature = signMessage(message)
        val body = JsonObject().apply {
            addProperty("code", session.code)
            addProperty("ts", ts)
            addProperty("nonce", requestNonce)
            addProperty("sig", signature)
        }.toString()

        val response = try {
            transport.post("$normalizedBaseUrl/api/claim/fetch", body)
        } catch (error: IOException) {
            throw ClaimException("无法连接官网，请检查网络后重试", cause = error)
        } catch (error: ClaimException) {
            throw error
        } catch (error: Exception) {
            throw ClaimException("拉取配置失败：${error.message ?: "网络异常"}", cause = error)
        }

        when {
            response.statusCode == 202 -> {
                // 契约：202 { ok:false, status:"pending", message:"等待官网验证完成" }
                val status = parseObject(response.body)?.stringOrNull("status")
                if (status != null && status != "pending") {
                    throw ClaimException("官网返回了未知状态：$status", httpStatus = 202)
                }
                ClaimFetchResult.Pending
            }

            response.statusCode in 200..299 -> {
                val json = parseObject(response.body)
                    ?: throw ClaimException("官网返回格式异常，请稍后重试")
                val status = json.stringOrNull("status")
                if (status != null && status != "ready") {
                    throw ClaimException(
                        message = "官网正在处理，请稍后重试",
                        code = status,
                        httpStatus = response.statusCode
                    )
                }
                val envelope = ClaimEnvelope.fromJson(
                    json.getAsJsonObject("envelope")
                        ?: throw ClaimException("官网未返回配置信封，请重新获取领取码")
                ) ?: throw ClaimException("配置信封格式不正确，请重新获取领取码")
                decryptEnvelope(session, envelope)
            }

            else -> throw failureFrom(response, fallback = "拉取配置失败")
        }
    }

    private fun decryptEnvelope(
        session: ActiveClaimSession,
        envelope: ClaimEnvelope
    ): ClaimFetchResult.Ready {
        if (envelope.version != 2) {
            throw ClaimException("配置信封版本不受支持，请更新 App")
        }
        val currentDeviceId = try {
            deviceKey.deviceId()
        } catch (error: Exception) {
            throw ClaimException("本机设备密钥不可用，请重新获取领取码", cause = error)
        }
        if (currentDeviceId != session.deviceId) {
            throw ClaimException("本机设备密钥已变更，请重新获取领取码")
        }
        // 信封里的 code 是服务端规范化后的展示格式（XXXX-XXXX）；必须与本次会话同码，
        // 否则说明服务端回了别人的信封（HKDF info / AAD 也会因此对不上）。
        if (ClaimCode.normalize(envelope.code) != ClaimCode.normalize(session.code)) {
            throw ClaimException("配置信封与当前领取码不匹配，请重新获取领取码")
        }

        val plaintext = try {
            ClaimCrypto.decryptClaimEnvelope(
                ephemeralPrivateKey = session.requirePrivateKey(),
                serverPubBase64Url = envelope.serverPub,
                saltBase64Url = envelope.salt,
                ivBase64Url = envelope.iv,
                ciphertextBase64Url = envelope.ct,
                code = envelope.code,
                deviceId = session.deviceId
            )
        } catch (error: Exception) {
            throw ClaimException("配置解密失败，请重新获取领取码后重试", cause = error)
        }

        val payload = parseObject(String(plaintext, Charsets.UTF_8))
            ?: throw ClaimException("配置内容格式异常，请重新获取领取码")
        val version = payload.get("v")?.takeIf { it.isJsonPrimitive }?.asInt ?: 0
        if (version != 2) {
            throw ClaimException("配置内容版本不受支持，请更新 App")
        }

        val values = LinkedHashMap<String, String>()
        val sealedFields = LinkedHashSet<String>()
        payload.stringOrNull("e")?.let {
            values[RuntimeConfigTextParser.KEY_ELECTRICITY] = it
            sealedFields.add("e")
        }
        payload.stringOrNull("u")?.let {
            values[RuntimeConfigTextParser.KEY_UJING] = it
            sealedFields.add("u")
        }
        payload.stringOrNull("h")?.let {
            values[RuntimeConfigTextParser.KEY_HUILIFE] = it
            sealedFields.add("h")
        }
        if (values.isEmpty()) {
            throw ClaimException("配置信封里没有可导入的参数")
        }
        session.destroy()
        return ClaimFetchResult.Ready(
            values = values,
            sealedFields = sealedFields,
            scope = payload.stringOrNull("scope").orEmpty()
        )
    }

    private fun signMessage(message: String): String {
        val signature = try {
            deviceKey.sign(message.toByteArray(Charsets.UTF_8))
        } catch (error: Exception) {
            throw ClaimException("本机设备密钥不可用，请检查系统安全存储后再试", cause = error)
        }
        if (signature.size != ClaimCrypto.SIGNATURE_BYTES) {
            throw ClaimException("设备签名格式异常，请重试")
        }
        return ClaimCrypto.base64UrlEncode(signature)
    }

    private fun requireDevicePublicKey(): ByteArray {
        val raw = try {
            deviceKey.publicKeyRaw()
        } catch (error: Exception) {
            throw ClaimException("本机安全存储不可用，无法生成设备密钥", cause = error)
        }
        if (raw.size != ClaimCrypto.PUBLIC_KEY_BYTES) {
            throw ClaimException("设备公钥格式异常，请重试")
        }
        return raw
    }

    /** 非 2xx：优先使用服务端 `message`（`{ok:false,code,message}`）。 */
    private fun failureFrom(response: ClaimHttpResponse, fallback: String): ClaimException {
        val json = parseObject(response.body)
        val message = json?.stringOrNull("message")
        val code = json?.stringOrNull("code")
        return ClaimException(
            message = message ?: "$fallback（HTTP ${response.statusCode}）",
            code = code,
            httpStatus = response.statusCode
        )
    }

    private fun parseObject(body: String): JsonObject? {
        val trimmed = body.trim()
        if (trimmed.isEmpty() || !trimmed.startsWith("{")) return null
        return runCatching { JsonParser.parseString(trimmed).asJsonObject }.getOrNull()
    }
}

private fun JsonObject.stringOrNull(key: String): String? =
    get(key)?.takeIf { it.isJsonPrimitive }?.asString?.trim()?.takeIf { it.isNotEmpty() }

private fun JsonObject.booleanOrNull(key: String): Boolean? =
    get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean }?.asBoolean

/**
 * 领取码规范化 / 展示格式，与官网 `_lib/codes.ts` 完全一致：
 * 容忍大小写、空格、任意连字符；字符集剔除易混的 0/O/1/I。
 */
object ClaimCode {

    private val pattern = Regex("^[$CLAIM_CODE_CHARSET]{$CLAIM_CODE_LENGTH}\$")

    /** 返回 8 位大写短码；非法返回 null。 */
    fun normalize(input: String?): String? {
        val normalized = input?.replace(Regex("[\\s-]+"), "")?.uppercase().orEmpty()
        return if (pattern.matches(normalized)) normalized else null
    }

    /** 展示格式 `XXXX-XXXX`；非法输入原样返回（避免吞掉用户输入）。 */
    fun format(input: String?): String {
        val normalized = normalize(input) ?: return input.orEmpty()
        return normalized.substring(0, 4) + "-" + normalized.substring(4)
    }
}