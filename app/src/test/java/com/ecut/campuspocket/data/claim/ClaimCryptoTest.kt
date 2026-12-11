package com.ecut.campuspocket.data.claim

import java.math.BigInteger
import java.security.Signature
import java.security.interfaces.ECPublicKey
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * `cp_claim` v2 密码学原语的字节级契约测试（与官网 `_lib/crypto.ts` 对齐）。
 */
class ClaimCryptoTest {

    // -----------------------------------------------------------------
    // 1. P-256 公钥：65 字节未压缩 SEC1 原始点
    // -----------------------------------------------------------------

    @Test
    fun `public key is encoded as 65 byte uncompressed sec1 point`() {
        val keyPair = ClaimCrypto.generateP256KeyPair()
        val raw = ClaimCrypto.encodeRawPublicKey(keyPair.public)

        assertEquals(ClaimCrypto.PUBLIC_KEY_BYTES, raw.size)
        assertEquals(0x04, raw[0].toInt() and 0xFF)

        val ec = keyPair.public as ECPublicKey
        val x = BigInteger(1, raw.copyOfRange(1, 33))
        val y = BigInteger(1, raw.copyOfRange(33, 65))
        assertEquals(ec.w.affineX, x)
        assertEquals(ec.w.affineY, y)

        val decoded = ClaimCrypto.decodeRawPublicKey(raw)
        assertEquals(ec.w, decoded.w)
    }

    @Test
    fun `base64url encoding is url safe without padding and round trips`() {
        val raw = ClaimCrypto.encodeRawPublicKey(ClaimCrypto.generateP256KeyPair().public)
        val encoded = ClaimCrypto.base64UrlEncode(raw)

        // 65 字节 -> ceil(65/3)*4 = 88，去 padding 后固定 87。
        assertEquals(87, encoded.length)
        assertFalse(encoded.contains('+'))
        assertFalse(encoded.contains('/'))
        assertFalse(encoded.contains('='))
        assertTrue(Regex("^[A-Za-z0-9_-]+$").matches(encoded))

        assertArrayEquals(raw, ClaimCrypto.base64UrlDecode(encoded))
        // 官网解码器容忍尾部 padding，客户端也要能接受。
        assertArrayEquals(raw, ClaimCrypto.base64UrlDecode("$encoded="))
        // 非法字符 / 非法长度一律返回 null，不抛异常。
        assertNull(ClaimCrypto.base64UrlDecode("not base64 !!"))
        assertNull(ClaimCrypto.base64UrlDecode("A"))
    }

    @Test
    fun `coordinate encoding pads to 32 bytes and strips sign byte`() {
        val one = ClaimCrypto.fixedLengthUnsigned(BigInteger.ONE, 32)
        assertEquals(32, one.size)
        assertEquals(1, one[31].toInt())
        assertTrue(one.copyOfRange(0, 31).all { it == 0.toByte() })

        // 最高位为 1 的 32 字节值：BigInteger.toByteArray 会多出符号位 0x00，必须去掉。
        val highBit = BigInteger("ff".repeat(32), 16)
        val encoded = ClaimCrypto.fixedLengthUnsigned(highBit, 32)
        assertEquals(32, encoded.size)
        assertEquals(0xFF, encoded[0].toInt() and 0xFF)
        assertEquals(highBit, BigInteger(1, encoded))
    }

    @Test
    fun `raw public key parser rejects wrong length prefix and off curve points`() {
        val valid = ClaimCrypto.encodeRawPublicKey(ClaimCrypto.generateP256KeyPair().public)
        assertThrows(IllegalArgumentException::class.java) {
            ClaimCrypto.decodeRawPublicKey(valid.copyOf(64))
        }
        val wrongPrefix = valid.copyOf().also { it[0] = 0x02 }
        assertThrows(IllegalArgumentException::class.java) {
            ClaimCrypto.decodeRawPublicKey(wrongPrefix)
        }
        val offCurve = valid.copyOf().also { it[64] = (it[64].toInt() xor 0x01).toByte() }
        assertThrows(IllegalArgumentException::class.java) {
            ClaimCrypto.decodeRawPublicKey(offCurve)
        }
    }

    @Test
    fun `device id is lowercase sha256 hex of the raw public key`() {
        val raw = byteArrayOf(0x04, 0x01, 0x02, 0x03)
        val deviceId = ClaimCrypto.deviceId(raw)
        assertEquals(64, deviceId.length)
        assertTrue(Regex("^[0-9a-f]{64}$").matches(deviceId))
        assertEquals(deviceId, ClaimCrypto.deviceId(raw.copyOf()))
        assertNotEquals(deviceId, ClaimCrypto.deviceId(byteArrayOf(0x04, 0x01, 0x02, 0x04)))
    }

    // -----------------------------------------------------------------
    // 2. DER <-> IEEE P1363 64 字节
    // -----------------------------------------------------------------

    @Test
    fun `jca der signature converts to 64 byte p1363 and verifies back`() {
        val keyPair = ClaimCrypto.generateP256KeyPair()
        val message = "init|devicePub|ephemeralPub|1700000000|nonce".toByteArray()

        val signer = Signature.getInstance("SHA256withECDSA")
        signer.initSign(keyPair.private)
        signer.update(message)
        val der = signer.sign()
        assertEquals(0x30, der[0].toInt() and 0xFF)

        val p1363 = ClaimCrypto.derToP1363(der)
        assertEquals(ClaimCrypto.SIGNATURE_BYTES, p1363.size)
        assertTrue(ClaimCrypto.verifyP1363(keyPair.public, message, p1363))

        // P1363 -> DER -> P1363 必须无损（r/s 的 0x00 符号位处理是这里的坑）。
        assertArrayEquals(p1363, ClaimCrypto.derToP1363(ClaimCrypto.p1363ToDer(p1363)))
    }

    @Test
    fun `p1363 sign helper produces verifiable 64 byte signatures`() {
        val keyPair = ClaimCrypto.generateP256KeyPair()
        val message = "fetch|ABCD-EFGH|1700000000|abcdef0123456789abcdef01".toByteArray()
        val signature = ClaimCrypto.signP1363(keyPair.private, message)

        assertEquals(64, signature.size)
        assertTrue(ClaimCrypto.verifyP1363(keyPair.public, message, signature))
        assertFalse(ClaimCrypto.verifyP1363(keyPair.public, message + byteArrayOf(0), signature))

        val tampered = signature.copyOf().also { it[0] = (it[0].toInt() xor 0x01).toByte() }
        assertFalse(ClaimCrypto.verifyP1363(keyPair.public, message, tampered))
        assertFalse(ClaimCrypto.verifyP1363(keyPair.public, message, signature.copyOf(63)))
    }

    @Test
    fun `der conversion handles high bit and short integers`() {
        // r 最高位为 1（DER 需要补 0x00），s 只有 1 字节（P1363 需要左补 31 个 0）。
        val p1363 = ByteArray(64)
        p1363[0] = 0xFF.toByte()
        p1363[31] = 0x01
        p1363[63] = 0x2A
        val der = ClaimCrypto.p1363ToDer(p1363)

        assertEquals(0x30, der[0].toInt() and 0xFF)
        assertArrayEquals(p1363, ClaimCrypto.derToP1363(der))
    }

    @Test
    fun `der parser rejects malformed signatures`() {
        val notSequence = ByteArray(70) { 0x00 }
        assertThrows(IllegalArgumentException::class.java) {
            ClaimCrypto.derToP1363(notSequence)
        }
        val truncated = byteArrayOf(0x30, 0x06, 0x02, 0x01, 0x01)
        assertThrows(IllegalArgumentException::class.java) {
            ClaimCrypto.derToP1363(truncated)
        }
        assertThrows(IllegalArgumentException::class.java) {
            ClaimCrypto.p1363ToDer(ByteArray(63))
        }
    }

    // -----------------------------------------------------------------
    // 3. RFC 5869 HKDF-SHA256 已知答案向量
    // -----------------------------------------------------------------

    @Test
    fun `hkdf sha256 matches rfc5869 test case 1`() {
        val ikm = ByteArray(22) { 0x0b }
        val salt = hex("000102030405060708090a0b0c")
        val info = hex("f0f1f2f3f4f5f6f7f8f9")

        val okm = ClaimCrypto.hkdfSha256(ikm, salt, info, 42)

        assertEquals(
            "3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf" +
                "34007208d5b887185865",
            toHex(okm)
        )
    }

    @Test
    fun `hkdf sha256 matches rfc5869 test case 3 with empty salt and info`() {
        val ikm = ByteArray(22) { 0x0b }

        val okm = ClaimCrypto.hkdfSha256(ikm, ByteArray(0), ByteArray(0), 42)

        assertEquals(
            "8da4e775a563c18f715f802a063c5a31b8a11f5c5ee1879ec3454e5f3c738d2d" +
                "9d201395faa4b61a96c8",
            toHex(okm)
        )
    }

    @Test
    fun `hkdf aes key derivation is bound to the claim code`() {
        val shared = ByteArray(32) { it.toByte() }
        val salt = ByteArray(16) { (it * 3).toByte() }

        val keyA = ClaimCrypto.hkdfSha256(shared, salt, ClaimCrypto.hkdfInfo("ABCD-EFGH"), 32)
        val keyB = ClaimCrypto.hkdfSha256(shared, salt, ClaimCrypto.hkdfInfo("ABCD-EFGI"), 32)

        assertEquals(32, keyA.size)
        assertNotEquals(toHex(keyA), toHex(keyB))
    }

    // -----------------------------------------------------------------
    // 4. ECDH -> HKDF -> AES-256-GCM 端到端（模拟官网服务端加密）
    // -----------------------------------------------------------------

    @Test
    fun `envelope end to end decrypt restores e u h`() {
        val clientPair = ClaimCrypto.generateP256KeyPair()
        val code = "ABCD-EFGH"
        val deviceId = ClaimCrypto.deviceId(ClaimCrypto.encodeRawPublicKey(clientPair.public))
        val plaintext = (
            """{"v":2,"e":"elec-secret","u":"ujing-secret","h":"huilife-secret","scope":"all","issuedAt":1700000000}"""
            ).toByteArray()

        val envelope = simulateServerEnvelope(
            clientEphemeralPublic = clientPair.public as ECPublicKey,
            code = code,
            deviceId = deviceId,
            plaintext = plaintext
        )

        val decrypted = ClaimCrypto.decryptClaimEnvelope(
            ephemeralPrivateKey = clientPair.private,
            serverPubBase64Url = envelope.serverPub,
            saltBase64Url = envelope.salt,
            ivBase64Url = envelope.iv,
            ciphertextBase64Url = envelope.ciphertext,
            code = code,
            deviceId = deviceId
        )

        assertArrayEquals(plaintext, decrypted)
        val text = String(decrypted, Charsets.UTF_8)
        assertTrue(text.contains("\"e\":\"elec-secret\""))
        assertTrue(text.contains("\"u\":\"ujing-secret\""))
        assertTrue(text.contains("\"h\":\"huilife-secret\""))
    }

    @Test
    fun `envelope decryption fails when code device id ciphertext or key is tampered`() {
        val clientPair = ClaimCrypto.generateP256KeyPair()
        val code = "ABCD-EFGH"
        val deviceId = ClaimCrypto.deviceId(ClaimCrypto.encodeRawPublicKey(clientPair.public))
        val plaintext = """{"v":2,"e":"secret","scope":"elec","issuedAt":1700000000}""".toByteArray()
        val envelope = simulateServerEnvelope(
            clientEphemeralPublic = clientPair.public as ECPublicKey,
            code = code,
            deviceId = deviceId,
            plaintext = plaintext
        )

        // 1) 换 code：HKDF info 与 AAD 同时变化。
        assertThrows(Exception::class.java) {
            ClaimCrypto.decryptClaimEnvelope(
                clientPair.private, envelope.serverPub, envelope.salt, envelope.iv,
                envelope.ciphertext, "ABCD-EFGI", deviceId
            )
        }
        // 2) 换 deviceId：AAD 不匹配。
        assertThrows(Exception::class.java) {
            ClaimCrypto.decryptClaimEnvelope(
                clientPair.private, envelope.serverPub, envelope.salt, envelope.iv,
                envelope.ciphertext, code, "0".repeat(64)
            )
        }
        // 3) 篡改密文：GCM tag 校验失败。
        val tampered = ClaimCrypto.base64UrlDecode(envelope.ciphertext)!!.copyOf()
        tampered[0] = (tampered[0].toInt() xor 0x01).toByte()
        assertThrows(Exception::class.java) {
            ClaimCrypto.decryptClaimEnvelope(
                clientPair.private, envelope.serverPub, envelope.salt, envelope.iv,
                ClaimCrypto.base64UrlEncode(tampered), code, deviceId
            )
        }
        // 4) 换私钥：ECDH 共享密钥不同。
        assertThrows(Exception::class.java) {
            ClaimCrypto.decryptClaimEnvelope(
                ClaimCrypto.generateP256KeyPair().private, envelope.serverPub, envelope.salt,
                envelope.iv, envelope.ciphertext, code, deviceId
            )
        }
        // 5) 篡改 salt / iv 同样必须失败。
        assertThrows(Exception::class.java) {
            ClaimCrypto.decryptClaimEnvelope(
                clientPair.private, envelope.serverPub,
                ClaimCrypto.base64UrlEncode(ByteArray(16)), envelope.iv,
                envelope.ciphertext, code, deviceId
            )
        }
        assertThrows(Exception::class.java) {
            ClaimCrypto.decryptClaimEnvelope(
                clientPair.private, envelope.serverPub, envelope.salt,
                ClaimCrypto.base64UrlEncode(ByteArray(12)), envelope.ciphertext, code, deviceId
            )
        }
    }

    @Test
    fun `shared secret is 32 bytes and symmetric between peers`() {
        val client = ClaimCrypto.generateP256KeyPair()
        val server = ClaimCrypto.generateP256KeyPair()

        val fromClient = ClaimCrypto.ecdhSharedSecret(client.private, server.public)
        val fromServer = ClaimCrypto.ecdhSharedSecret(server.private, client.public)

        assertEquals(32, fromClient.size)
        assertArrayEquals(fromClient, fromServer)
    }

    // -----------------------------------------------------------------
    // 辅助：与官网 createClaimEnvelope 完全一致的「服务端」加密实现
    // -----------------------------------------------------------------

    data class SimulatedEnvelope(
        val serverPub: String,
        val salt: String,
        val iv: String,
        val ciphertext: String
    )

    companion object {

        fun simulateServerEnvelope(
            clientEphemeralPublic: ECPublicKey,
            code: String,
            deviceId: String,
            plaintext: ByteArray
        ): SimulatedEnvelope {
            val serverPair = ClaimCrypto.generateP256KeyPair()
            val sharedSecret = ClaimCrypto.ecdhSharedSecret(serverPair.private, clientEphemeralPublic)
            val salt = ByteArray(16) { (0x10 + it).toByte() }
            val iv = ByteArray(12) { (0x20 + it).toByte() }
            val aesKey = ClaimCrypto.hkdfSha256(
                sharedSecret,
                salt,
                ClaimCrypto.hkdfInfo(code),
                32
            )
            val aad = ClaimCrypto.aesGcmAad(code, deviceId)
            val ciphertext = ClaimCrypto.aesGcmEncrypt(aesKey, iv, plaintext, aad)
            return SimulatedEnvelope(
                serverPub = ClaimCrypto.base64UrlEncode(
                    ClaimCrypto.encodeRawPublicKey(serverPair.public)
                ),
                salt = ClaimCrypto.base64UrlEncode(salt),
                iv = ClaimCrypto.base64UrlEncode(iv),
                ciphertext = ClaimCrypto.base64UrlEncode(ciphertext)
            )
        }

        fun hex(value: String): ByteArray {
            require(value.length % 2 == 0)
            return ByteArray(value.length / 2) { index ->
                value.substring(index * 2, index * 2 + 2).toInt(16).toByte()
            }
        }

        fun toHex(bytes: ByteArray): String = bytes.joinToString("") {
            "%02x".format(it.toInt() and 0xFF)
        }
    }
}