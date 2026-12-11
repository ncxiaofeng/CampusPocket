package com.ecut.campuspocket.data.claim

import com.ecut.campuspocket.data.RuntimeConfigTextParser
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * `cp_claim` v2 完整 HTTP 状态机测试。
 *
 * 这里用「假官网」[FakeClaimSite] 而不是 MockWebServer：假站点会**真的校验设备签名、
 * 真的生成 AES-GCM 信封**，因此 `init -> 202 pending -> 200 ready -> 404` 这条链路上
 * 的每个字节契约（签名原文、HKDF info、AAD、信封字段名）都被覆盖，且不需要额外依赖。
 */
class CpClaimV2ClientTest {

    private val baseUrl = "https://ecut.app.ncxiaofeng.top"
    private val fixedNow = 1_700_000_000L

    private fun newClient(site: FakeClaimSite): CpClaimV2Client = CpClaimV2Client(
        transport = site,
        deviceKey = SoftwareClaimDeviceKey.generate(),
        baseUrl = baseUrl,
        platform = "android",
        nowEpochSec = { fixedNow },
        nonce = { "abcdef0123456789abcdef01" }
    )

    @Test
    fun `init pending ready decrypts envelope and maps e u h`() {
        val site = FakeClaimSite()
        val client = newClient(site)

        val session = runBlocking { client.initClaim() }
        assertEquals("ABCD-EFGH", session.code)
        assertEquals("$baseUrl/claim?code=ABCD-EFGH", session.claimUrl)
        assertEquals(fixedNow + 300, session.expiresAtEpochSec)
        assertEquals(65, session.ephemeralPublicKeyRaw.size)
        assertEquals(64, session.deviceId.length)

        val pending = runBlocking { client.fetchClaim(session) }
        assertSame(ClaimFetchResult.Pending, pending)

        site.markVerified()
        val ready = runBlocking { client.fetchClaim(session) }
        assertTrue(ready is ClaimFetchResult.Ready)
        val outcome = ready as ClaimFetchResult.Ready
        assertEquals("elec-pwd", outcome.values[RuntimeConfigTextParser.KEY_ELECTRICITY])
        assertEquals("ujing-key", outcome.values[RuntimeConfigTextParser.KEY_UJING])
        assertEquals("huilife-salt", outcome.values[RuntimeConfigTextParser.KEY_HUILIFE])
        assertEquals(setOf("e", "u", "h"), outcome.sealedFields)
        assertEquals("all", outcome.scope)

        // 解出配置后临时私钥必须立即销毁，二次解密不应还能用。
        assertThrows(ClaimException::class.java) { session.requirePrivateKey() }

        // 请求只允许打到 init / fetch 两个端点，且没有旧版 COS 域名 / DELETE 动作。
        assertEquals(3, site.requestedUrls.size)
        assertTrue(site.requestedUrls[0].endsWith("/api/claim/init"))
        assertTrue(site.requestedUrls[1].endsWith("/api/claim/fetch"))
        assertTrue(site.requestedUrls[2].endsWith("/api/claim/fetch"))
        assertTrue(site.requestedUrls.all { it.startsWith("$baseUrl/api/claim/") })
        assertTrue(site.requestedUrls.none { it.contains("myqcloud") })
        assertTrue(site.requestedBodies.none { it.contains("DELETE", ignoreCase = true) })
    }

    @Test
    fun `fetch after ready returns 404 because the server burned the session`() {
        val site = FakeClaimSite()
        val client = newClient(site)
        val session = runBlocking { client.initClaim() }
        runBlocking { client.fetchClaim(session) } // pending
        site.markVerified()
        runBlocking { client.fetchClaim(session) } // ready + 服务端删除会话

        val error = assertThrows(ClaimException::class.java) {
            runBlocking { client.fetchClaim(session) }
        }
        assertEquals(404, error.httpStatus)
        assertEquals("NOT_FOUND", error.code)
        assertEquals("会话不存在、已过期或已被领取", error.message)
    }

    @Test
    fun `init failure surfaces the server message and code`() {
        val site = FakeClaimSite().apply {
            initHttpStatus = 429
            initErrorBody =
                """{"ok":false,"code":"DEVICE_QUOTA_EXCEEDED","message":"该设备近期领取次数已达上限，请联系管理员"}"""
        }
        val client = newClient(site)

        val error = assertThrows(ClaimException::class.java) {
            runBlocking { client.initClaim() }
        }
        assertEquals(429, error.httpStatus)
        assertEquals("DEVICE_QUOTA_EXCEEDED", error.code)
        assertEquals("该设备近期领取次数已达上限，请联系管理员", error.message)
    }

    @Test
    fun `fetch 404 surfaces the server message`() {
        val site = FakeClaimSite()
        val client = newClient(site)
        val session = runBlocking { client.initClaim() }
        site.sessionMissing = true

        val error = assertThrows(ClaimException::class.java) {
            runBlocking { client.fetchClaim(session) }
        }
        assertEquals(404, error.httpStatus)
        assertEquals("会话不存在、已过期或已被领取", error.message)
    }

    @Test
    fun `fetch rejects an envelope that belongs to another claim code`() {
        val site = FakeClaimSite()
        val client = newClient(site)
        val session = runBlocking { client.initClaim() }
        site.envelopeCodeOverride = "ZZZZ-ZZZZ"
        site.markVerified()

        val error = assertThrows(ClaimException::class.java) {
            runBlocking { client.fetchClaim(session) }
        }
        assertTrue(error.message.orEmpty().contains("不匹配"))
    }

    @Test
    fun `post body contains exactly the documented init and fetch fields`() {
        val site = FakeClaimSite()
        val client = newClient(site)
        val session = runBlocking { client.initClaim() }
        runBlocking { client.fetchClaim(session) }

        val initBody = JsonParser.parseString(site.requestedBodies[0]).asJsonObject
        assertEquals(
            setOf("devicePub", "ephemeralPub", "ts", "nonce", "platform", "sig"),
            initBody.keySet()
        )
        assertEquals("android", initBody.get("platform").asString)
        assertEquals(fixedNow, initBody.get("ts").asLong)
        assertEquals(65, ClaimCrypto.base64UrlDecode(initBody.get("devicePub").asString)!!.size)
        assertEquals(65, ClaimCrypto.base64UrlDecode(initBody.get("ephemeralPub").asString)!!.size)
        assertEquals(64, ClaimCrypto.base64UrlDecode(initBody.get("sig").asString)!!.size)

        val fetchBody = JsonParser.parseString(site.requestedBodies[1]).asJsonObject
        assertEquals(setOf("code", "ts", "nonce", "sig"), fetchBody.keySet())
        assertEquals("ABCD-EFGH", fetchBody.get("code").asString)
        assertEquals(64, ClaimCrypto.base64UrlDecode(fetchBody.get("sig").asString)!!.size)
    }

    @Test
    fun `legacy cos v1 payload is no longer accepted anywhere`() {
        val legacyV1 =
            """{"cp_claim":1,"g":"https://demo-claim-1234567890.cos.ap-shanghai.myqcloud.com/claim/a.json?q-signature=1111111111111111111111111111111111111111","m":"once","exp":1700003600,"ds":"2222222222222222222222222222222222222222"}"""

        // 1) 高级配置页仅剩的文本导入器认不出 v1 载荷，不会导入任何参数。
        assertTrue(RuntimeConfigTextParser.parse(legacyV1).isEmpty())
        // 2) 深链解析只认 campuspocket://claim。
        assertNull(
            ClaimDeepLink.parse(
                "https://demo-claim-1234567890.cos.ap-shanghai.myqcloud.com/claim/a.json"
            )
        )
        // 3) 领取码规范化不会把 URL / 载荷当成码。
        assertNull(ClaimCode.normalize(legacyV1))
    }

    @Test
    fun `claim code normalization matches the official charset`() {
        assertEquals("ABCDEFGH", ClaimCode.normalize("abcd-efgh"))
        assertEquals("ABCDEFGH", ClaimCode.normalize(" ABCD EFGH "))
        assertEquals("ABCD-EFGH", ClaimCode.format("abcdefgh"))
        // 0/O/1/I 不在字符集内，避免手抄歧义。
        assertNull(ClaimCode.normalize("ABCD-EFG0"))
        assertNull(ClaimCode.normalize("ABCD-EFGI"))
        assertNull(ClaimCode.normalize("ABCD-EFG"))
        assertNull(ClaimCode.normalize(""))
        assertNull(ClaimCode.normalize(null))
    }

    @Test
    fun `deep link parser only accepts campuspocket claim urls`() {
        assertEquals("ABCDEFGH", ClaimDeepLink.parse("campuspocket://claim?code=ABCD-EFGH")?.code)
        assertEquals("ABCDEFGH", ClaimDeepLink.parse("CAMPUSPOCKET://CLAIM?code=abcdefgh")?.code)
        assertNull(ClaimDeepLink.parse("campuspocket://claim")?.code)
        assertNull(ClaimDeepLink.parse("campuspocket://other?code=ABCD-EFGH"))
        assertNull(ClaimDeepLink.parse("campuspocket2://claim?code=ABCD-EFGH"))
        assertNull(ClaimDeepLink.parse("https://ecut.app.ncxiaofeng.top/claim?code=ABCD-EFGH"))
        assertNull(ClaimDeepLink.parse(""))
        assertNull(ClaimDeepLink.parse(null))
        // 畸形 / 相对 URI 不能抛异常，只能被判非法。
        assertNull(ClaimDeepLink.parse("claim?code=ABCD-EFGH"))
        assertNull(ClaimDeepLink.parse("campuspocket:claim?code=ABCD-EFGH"))
        assertNull(ClaimDeepLink.parse("campuspocket://claim/%zz"))
        assertEquals("campuspocket://claim?code=ABCD-EFGH", ClaimDeepLink.build("abcdefgh"))
    }

    @Test
    fun `session store drops expired sessions and destroys replaced ones`() {
        val store = ClaimSessionStore(nowEpochSec = { 1_000L })
        val deviceKey = SoftwareClaimDeviceKey.generate()

        val first = newSession(deviceKey, code = "AAAA-AAAA", expiresAt = 1_010L)
        store.put(first)
        assertSame(first, store.current())

        val second = newSession(deviceKey, code = "BBBB-BBBB", expiresAt = 2_000L)
        store.put(second)
        assertSame(second, store.current())
        // 被替换的会话必须立刻销毁临时私钥。
        assertThrows(ClaimException::class.java) { first.requirePrivateKey() }

        // 过期后读取会自动清理。
        store.put(newSession(deviceKey, code = "CCCC-CCCC", expiresAt = 999L))
        assertNull(store.current())

        store.put(newSession(deviceKey, code = "DDDD-DDDD", expiresAt = 2_000L))
        store.clear()
        assertNull(store.current())
    }

    @Test
    fun `session device id is derived from the device public key`() {
        val key = SoftwareClaimDeviceKey.generate()
        val session = ActiveClaimSession(
            code = "ABCD-EFGH",
            claimUrl = "https://example.com/claim",
            expiresAtEpochSec = 2_000L,
            deviceId = key.deviceId(),
            ephemeralPublicRaw =
            ClaimCrypto.encodeRawPublicKey(ClaimCrypto.generateP256KeyPair().public),
            privateKey = ClaimCrypto.generateP256KeyPair().private
        )
        assertEquals(ClaimCrypto.deviceId(key.publicKeyRaw()), session.deviceId)
        assertEquals(ClaimCrypto.PUBLIC_KEY_BYTES, session.ephemeralPublicKeyRaw.size)
        assertEquals(0x04, session.ephemeralPublicKeyRaw[0].toInt())
        // 临时公钥每次生成都不同（一次性 ECDH）。
        assertTrue(
            !session.ephemeralPublicKeyRaw.contentEquals(
                ClaimCrypto.encodeRawPublicKey(ClaimCrypto.generateP256KeyPair().public)
            )
        )
    }

    private fun newSession(
        deviceKey: ClaimDeviceKey,
        code: String,
        expiresAt: Long
    ): ActiveClaimSession {
        val pair = ClaimCrypto.generateP256KeyPair()
        return ActiveClaimSession(
            code = code,
            claimUrl = "$baseUrl/claim?code=$code",
            expiresAtEpochSec = expiresAt,
            deviceId = deviceKey.deviceId(),
            ephemeralPublicRaw = ClaimCrypto.encodeRawPublicKey(pair.public),
            privateKey = pair.private
        )
    }

    /**
     * 假官网：按 `functions/api/claim/` 的真实行为回应。
     *
     * - `init`：校验 65 字节公钥、nonce 字符集、platform、ECDSA 签名，登记设备公钥与临时公钥；
     * - `fetch`：校验签名原文 `fetch|code|ts|nonce`，pending 返回 202，
     *   ready 用客户端临时公钥生成真实信封并**先删会话**（再次请求即 404）。
     */
    private class FakeClaimSite : ClaimHttpTransport {

        val requestedUrls = mutableListOf<String>()
        val requestedBodies = mutableListOf<String>()

        var status: String = "pending"
        var sessionMissing = false
        var initHttpStatus = 200
        var initErrorBody: String? = null
        var envelopeCodeOverride: String? = null

        private var devicePublicKey: java.security.PublicKey? = null
        private var ephemeralPubRaw: ByteArray? = null
        private var deviceId: String = ""
        private val claimCode = "ABCD-EFGH"

        private val secrets = linkedMapOf(
            "e" to "elec-pwd",
            "u" to "ujing-key",
            "h" to "huilife-salt"
        )

        fun markVerified() {
            status = "ready"
        }

        override fun post(url: String, jsonBody: String): ClaimHttpResponse {
            requestedUrls.add(url)
            requestedBodies.add(jsonBody)
            return when {
                url.endsWith("/api/claim/init") -> handleInit(jsonBody)
                url.endsWith("/api/claim/fetch") -> handleFetch(jsonBody)
                else -> badRequest("NOT_FOUND", "接口不存在")
            }
        }

        private fun handleInit(body: String): ClaimHttpResponse {
            val initError = initErrorBody
            if (initError != null) {
                return ClaimHttpResponse(initHttpStatus, initError)
            }
            val json = JsonParser.parseString(body).asJsonObject
            val devicePub = json.get("devicePub").asString
            val ephemeralPub = json.get("ephemeralPub").asString
            val ts = json.get("ts").asLong
            val nonce = json.get("nonce").asString
            val platform = json.get("platform").asString
            val signature = json.get("sig").asString

            val deviceBytes = ClaimCrypto.base64UrlDecode(devicePub)
                ?: return badRequest("DEVICE_PUB_INVALID", "设备公钥格式不正确")
            val ephemeralBytes = ClaimCrypto.base64UrlDecode(ephemeralPub)
                ?: return badRequest("EPHEMERAL_PUB_INVALID", "临时公钥格式不正确")
            if (deviceBytes.size != 65 || deviceBytes[0] != 0x04.toByte()) {
                return badRequest("DEVICE_PUB_INVALID", "设备公钥格式不正确")
            }
            if (ephemeralBytes.size != 65 || ephemeralBytes[0] != 0x04.toByte()) {
                return badRequest("EPHEMERAL_PUB_INVALID", "临时公钥格式不正确")
            }
            if (!nonce.matches(Regex("^[A-Za-z0-9._:-]{8,128}$"))) {
                return badRequest("NONCE_INVALID", "请求随机数格式不正确")
            }
            if (platform != "android" && platform != "ios") {
                return badRequest("PLATFORM_INVALID", "平台参数不正确")
            }
            val signatureBytes = ClaimCrypto.base64UrlDecode(signature) ?: return unauthorized()
            val publicKey = ClaimCrypto.decodeRawPublicKey(deviceBytes)
            val message = ClaimCrypto.buildInitSignMessage(devicePub, ephemeralPub, ts, nonce)
            if (!ClaimCrypto.verifyP1363(publicKey, message.toByteArray(), signatureBytes)) {
                return unauthorized()
            }

            devicePublicKey = publicKey
            ephemeralPubRaw = ephemeralBytes
            deviceId = ClaimCrypto.deviceId(deviceBytes)

            return ClaimHttpResponse(
                200,
                JsonObject().apply {
                    addProperty("ok", true)
                    addProperty("code", claimCode)
                    addProperty("expiresAt", ts + 300)
                    addProperty("claimUrl", "https://ecut.app.ncxiaofeng.top/claim?code=$claimCode")
                }.toString()
            )
        }

        private fun handleFetch(body: String): ClaimHttpResponse {
            val publicKey = devicePublicKey
                ?: return badRequest("SESSION_NOT_FOUND", "领取会话不存在或已过期，请回到 App 重新发起")
            val json = JsonParser.parseString(body).asJsonObject
            val code = json.get("code").asString
            val ts = json.get("ts").asLong
            val nonce = json.get("nonce").asString
            val signature = json.get("sig").asString

            val signatureBytes = ClaimCrypto.base64UrlDecode(signature) ?: return unauthorized()
            val message = ClaimCrypto.buildFetchSignMessage(code, ts, nonce)
            if (!ClaimCrypto.verifyP1363(publicKey, message.toByteArray(), signatureBytes)) {
                return unauthorized()
            }

            if (sessionMissing) {
                return ClaimHttpResponse(
                    404,
                    """{"ok":false,"code":"NOT_FOUND","message":"会话不存在、已过期或已被领取"}"""
                )
            }
            if (status == "pending") {
                return ClaimHttpResponse(
                    202,
                    """{"ok":false,"status":"pending","message":"等待官网验证完成"}"""
                )
            }

            val ephemeralBytes = ephemeralPubRaw
                ?: return badRequest("SESSION_CORRUPT", "领取会话数据异常，请回到 App 重新发起")
            val ephemeralKey = ClaimCrypto.decodeRawPublicKey(ephemeralBytes)
            val envelopeCode = envelopeCodeOverride ?: claimCode
            val plaintext = JsonObject().apply {
                addProperty("v", 2)
                secrets.forEach { (key, value) -> addProperty(key, value) }
                addProperty("scope", "all")
                addProperty("issuedAt", ts)
            }.toString().toByteArray()

            val simulated = ClaimCryptoTest.simulateServerEnvelope(
                clientEphemeralPublic = ephemeralKey,
                code = envelopeCode,
                deviceId = deviceId,
                plaintext = plaintext
            )

            // 阅后即焚：先删会话再回信封，后续请求只会 404。
            sessionMissing = true

            val envelope = JsonObject().apply {
                addProperty("v", 2)
                addProperty("code", envelopeCode)
                addProperty("serverPub", simulated.serverPub)
                addProperty("salt", simulated.salt)
                addProperty("iv", simulated.iv)
                addProperty("ct", simulated.ciphertext)
            }
            return ClaimHttpResponse(
                200,
                JsonObject().apply {
                    addProperty("ok", true)
                    addProperty("status", "ready")
                    add("envelope", envelope)
                }.toString()
            )
        }

        private fun badRequest(code: String, message: String): ClaimHttpResponse =
            ClaimHttpResponse(400, """{"ok":false,"code":"$code","message":"$message"}""")

        private fun unauthorized(): ClaimHttpResponse =
            ClaimHttpResponse(
                401,
                """{"ok":false,"code":"BAD_SIGNATURE","message":"设备签名校验失败"}"""
            )
    }
}