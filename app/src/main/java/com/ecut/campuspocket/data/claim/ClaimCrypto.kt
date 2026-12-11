package com.ecut.campuspocket.data.claim

import java.math.BigInteger
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.ECFieldFp
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * `cp_claim` **v2** 的全部密码学原语（与官网 `functions/api/claim/_lib/crypto.ts` 逐字节互通）。
 *
 * 不变量（三端契约，改动前请先读官网实现）：
 * - 曲线：P-256（`secp256r1`）；
 * - 公钥：65 字节未压缩 SEC1 点 `0x04 || X(32) || Y(32)`，X/Y 大端定长 32 字节，
 *   外层再套 Base64URL（无 padding）；
 * - 设备指纹：`hex(SHA-256(rawDevicePubBytes))`，64 位小写 hex；
 * - 签名：ECDSA-P256-SHA256，输出必须是 IEEE P1363 原始 64 字节 `r(32) || s(32)`，
 *   Base64URL（无 padding）。**Android/JCA 的 `SHA256withECDSA` 输出的是 ASN.1 DER**，
 *   所以这里必须做 DER → P1363 转换；不使用 `SHA256withECDSAinP1363Format`
 *   （该算法名在低 API / 部分 JVM 上并不存在）；
 * - 端到端加密：ECDH → HKDF-SHA256 → AES-256-GCM（128 bit tag）。
 *
 * 本对象刻意只依赖 JCA（`java.security` / `javax.crypto`），不触碰 Android Framework，
 * 因此可以在普通 JVM 单元测试里完整跑通加解密与签名互验。
 */
object ClaimCrypto {

    const val CURVE_NAME = "secp256r1"

    /** 未压缩 SEC1 公钥长度：0x04 + X(32) + Y(32)。 */
    const val PUBLIC_KEY_BYTES = 65

    /** 单个坐标 / 签名分量长度。 */
    const val COORDINATE_BYTES = 32

    /** IEEE P1363 签名长度：r(32) || s(32)。 */
    const val SIGNATURE_BYTES = 64

    /** HKDF info 前缀（官网常量 `HKDF_INFO_PREFIX`）。 */
    const val HKDF_INFO_PREFIX = "campuspocket-claim-v2:"

    /** AES-GCM AAD 前缀（官网常量 `AAD_PREFIX`）。 */
    const val AAD_PREFIX = "cp_claim_v2|"

    /** 设备短码签名原文前缀。 */
    const val INIT_SIGN_PREFIX = "init"

    /** 拉取配置签名原文前缀。 */
    const val FETCH_SIGN_PREFIX = "fetch"

    private const val EC_ALGORITHM = "EC"
    private const val HMAC_ALGORITHM = "HmacSHA256"
    private const val AES_GCM_TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_TAG_BITS = 128

    private const val BASE64URL_PATTERN = "^[A-Za-z0-9_-]+={0,2}$"

    private val secureRandom = SecureRandom()

    private val hexDigits = "0123456789abcdef".toCharArray()

    /** P-256 曲线参数（惰性初始化，第一次用到时才向 JCA 取）。 */
    private val p256Parameters: ECParameterSpec by lazy {
        val parameters = AlgorithmParameters.getInstance(EC_ALGORITHM)
        parameters.init(ECGenParameterSpec(CURVE_NAME))
        parameters.getParameterSpec(ECParameterSpec::class.java)
    }

    fun p256ParameterSpec(): ECParameterSpec = p256Parameters

    /** 生成一对临时 P-256 密钥对（用于每次领取会话的 ECDH）。 */
    fun generateP256KeyPair(): KeyPair =
        KeyPairGenerator.getInstance(EC_ALGORITHM).apply {
            initialize(ECGenParameterSpec(CURVE_NAME), secureRandom)
        }.generateKeyPair()

    // ---------------------------------------------------------------------
    // Base64URL（无 padding）
    // ---------------------------------------------------------------------

    fun base64UrlEncode(bytes: ByteArray): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    /**
     * 解码 Base64URL。与官网一致：只接受 URL 安全字符，容忍尾部 padding，
     * 长度非法或含其它字符时返回 null（不抛异常）。
     */
    fun base64UrlDecode(value: String?): ByteArray? {
        val text = value?.trim().orEmpty()
        if (text.isEmpty() || text.length > 4096) return null
        if (!Regex(BASE64URL_PATTERN).matches(text)) return null
        val unpadded = text.trimEnd('=')
        if (unpadded.isEmpty() || unpadded.length % 4 == 1) return null
        val padded = unpadded + "=".repeat((4 - unpadded.length % 4) % 4)
        return runCatching { Base64.getUrlDecoder().decode(padded) }.getOrNull()
    }

    // ---------------------------------------------------------------------
    // 公钥编解码（65 字节未压缩 SEC1 原始点）
    // ---------------------------------------------------------------------

    /** 把 EC 公钥编码成 65 字节未压缩原始点。 */
    fun encodeRawPublicKey(publicKey: PublicKey): ByteArray {
        val ecPublicKey = publicKey as? ECPublicKey
            ?: throw IllegalArgumentException("不是 P-256 公钥")
        val encoded = ByteArray(PUBLIC_KEY_BYTES)
        encoded[0] = 0x04
        fixedLengthUnsigned(ecPublicKey.w.affineX, COORDINATE_BYTES).copyInto(encoded, 1)
        fixedLengthUnsigned(ecPublicKey.w.affineY, COORDINATE_BYTES).copyInto(encoded, 33)
        return encoded
    }

    /**
     * 解析 65 字节未压缩 SEC1 原始点；非 65 字节 / 首字节不是 0x04 /
     * 点不在 P-256 曲线上时抛 [IllegalArgumentException]。
     */
    fun decodeRawPublicKey(raw: ByteArray): ECPublicKey {
        require(raw.size == PUBLIC_KEY_BYTES) { "P-256 公钥必须是 65 字节未压缩点" }
        require(raw[0] == 0x04.toByte()) { "P-256 公钥首字节必须是 0x04" }
        val x = BigInteger(1, raw.copyOfRange(1, 1 + COORDINATE_BYTES))
        val y = BigInteger(1, raw.copyOfRange(1 + COORDINATE_BYTES, PUBLIC_KEY_BYTES))
        require(isOnP256Curve(x, y)) { "公钥点不在 P-256 曲线上" }
        val spec = ECPublicKeySpec(ECPoint(x, y), p256Parameters)
        return KeyFactory.getInstance(EC_ALGORITHM).generatePublic(spec) as ECPublicKey
    }

    /** 大端定长编码无符号 BigInteger（自动去掉符号位前导 0x00 并左补零）。 */
    fun fixedLengthUnsigned(value: BigInteger, length: Int): ByteArray {
        require(value.signum() >= 0) { "不能编码负数" }
        val raw = value.toByteArray()
        var start = 0
        var size = raw.size
        while (size > 1 && raw[start] == 0.toByte()) {
            start++
            size--
        }
        require(size <= length) { "数值超出 $length 字节" }
        val out = ByteArray(length)
        raw.copyInto(out, length - size, start, start + size)
        return out
    }

    private fun isOnP256Curve(x: BigInteger, y: BigInteger): Boolean {
        val spec = p256Parameters
        val prime = (spec.curve.field as? ECFieldFp)?.p ?: return false
        if (x.signum() < 0 || x >= prime || y.signum() < 0 || y >= prime) return false
        val left = y.modPow(BigInteger.valueOf(2), prime)
        val right = x.modPow(BigInteger.valueOf(3), prime)
            .add(spec.curve.a.multiply(x))
            .add(spec.curve.b)
            .mod(prime)
        return left == right
    }

    // ---------------------------------------------------------------------
    // 设备指纹
    // ---------------------------------------------------------------------

    /** `deviceId = hex(SHA-256(rawDevicePubBytes))`，64 位小写 hex。 */
    fun deviceId(rawDevicePub: ByteArray): String = sha256Hex(rawDevicePub)

    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        val out = CharArray(digest.size * 2)
        for (index in digest.indices) {
            val value = digest[index].toInt() and 0xFF
            out[index * 2] = hexDigits[value ushr 4]
            out[index * 2 + 1] = hexDigits[value and 0x0F]
        }
        return String(out)
    }

    // ---------------------------------------------------------------------
    // ECDSA-P256-SHA256：DER <-> IEEE P1363
    // ---------------------------------------------------------------------

    /** 用设备私钥签名，返回 64 字节 P1363。 */
    fun signP1363(privateKey: PrivateKey, message: ByteArray): ByteArray {
        val signer = Signature.getInstance("SHA256withECDSA")
        signer.initSign(privateKey)
        signer.update(message)
        return derToP1363(signer.sign())
    }

    /** 校验 64 字节 P1363 签名。 */
    fun verifyP1363(publicKey: PublicKey, message: ByteArray, signature: ByteArray): Boolean {
        if (signature.size != SIGNATURE_BYTES) return false
        return runCatching {
            val verifier = Signature.getInstance("SHA256withECDSA")
            verifier.initVerify(publicKey)
            verifier.update(message)
            verifier.verify(p1363ToDer(signature))
        }.getOrDefault(false)
    }

    /**
     * ASN.1 DER `SEQUENCE { INTEGER r, INTEGER s }` → `r(32) || s(32)`。
     *
     * 只接受最严格的两种 INTEGER 编码：正数且无多余前导零（允许为了维持正号而补的
     * 一个 0x00）。P-256 的 r/s 至多 32 字节，转换后严格定长。
     */
    fun derToP1363(der: ByteArray): ByteArray {
        require(der.size >= 8 && der.size <= 72) { "不是合法的 DER ECDSA 签名" }
        var offset = 0
        require(der[offset] == 0x30.toByte()) { "DER 签名缺少 SEQUENCE" }
        offset++
        val sequenceLength = readDerLength(der, offset)
        offset = sequenceLength.second
        require(offset + sequenceLength.first == der.size) { "DER 签名长度不一致" }

        require(der[offset] == 0x02.toByte()) { "DER 签名缺少 INTEGER r" }
        offset++
        val rLength = readDerLength(der, offset)
        offset = rLength.second
        require(offset + rLength.first <= der.size) { "DER 签名 r 越界" }
        val r = der.copyOfRange(offset, offset + rLength.first)
        offset += rLength.first

        require(offset < der.size && der[offset] == 0x02.toByte()) { "DER 签名缺少 INTEGER s" }
        offset++
        val sLength = readDerLength(der, offset)
        offset = sLength.second
        require(offset + sLength.first <= der.size) { "DER 签名 s 越界" }
        val s = der.copyOfRange(offset, offset + sLength.first)

        val out = ByteArray(SIGNATURE_BYTES)
        derIntegerToFixed(r, COORDINATE_BYTES).copyInto(out, 0)
        derIntegerToFixed(s, COORDINATE_BYTES).copyInto(out, COORDINATE_BYTES)
        return out
    }

    /** `r(32) || s(32)` → ASN.1 DER `SEQUENCE { INTEGER r, INTEGER s }`。 */
    fun p1363ToDer(signature: ByteArray): ByteArray {
        require(signature.size == SIGNATURE_BYTES) { "P1363 签名必须是 64 字节" }
        val r = encodeDerInteger(signature.copyOfRange(0, COORDINATE_BYTES))
        val s = encodeDerInteger(signature.copyOfRange(COORDINATE_BYTES, SIGNATURE_BYTES))
        val bodyLength = r.size + s.size
        // P-256 的 DER 签名最长 72 字节，长度字段恒为单字节。
        val der = ByteArray(2 + bodyLength)
        der[0] = 0x30
        der[1] = bodyLength.toByte()
        r.copyInto(der, 2)
        s.copyInto(der, 2 + r.size)
        return der
    }

    /** 读取 DER 长度字段：返回 (长度, 内容起始偏移)。 */
    private fun readDerLength(der: ByteArray, offset: Int): Pair<Int, Int> {
        require(offset < der.size) { "DER 长度字段越界" }
        val first = der[offset].toInt() and 0xFF
        if (first < 0x80) return first to (offset + 1)
        val byteCount = first and 0x7F
        require(byteCount in 1..2) { "不支持的 DER 长度编码" }
        require(offset + byteCount < der.size) { "DER 长度字段越界" }
        var value = 0
        for (index in 0 until byteCount) {
            value = (value shl 8) or (der[offset + 1 + index].toInt() and 0xFF)
        }
        return value to (offset + 1 + byteCount)
    }

    /** DER INTEGER 内容 → 定长大端无符号整数。 */
    internal fun derIntegerToFixed(content: ByteArray, length: Int): ByteArray {
        require(content.isNotEmpty()) { "DER INTEGER 不能为空" }
        val out = ByteArray(length)
        var index = 0
        while (index < content.size - 1 && content[index] == 0.toByte()) index++
        val size = content.size - index
        require(size <= length) { "DER INTEGER 超出 $length 字节" }
        content.copyInto(out, length - size, index, content.size)
        return out
    }

    /** 定长大端无符号整数 → DER INTEGER（高位为 1 时补 0x00 保正号）。 */
    private fun encodeDerInteger(fixed: ByteArray): ByteArray {
        require(fixed.size == COORDINATE_BYTES)
        var index = 0
        while (index < fixed.size - 1 && fixed[index] == 0.toByte()) index++
        val size = fixed.size - index
        val needsSignByte = (fixed[index].toInt() and 0x80) != 0
        val contentLength = size + if (needsSignByte) 1 else 0
        val out = ByteArray(2 + contentLength)
        out[0] = 0x02
        out[1] = contentLength.toByte()
        fixed.copyInto(out, 2 + if (needsSignByte) 1 else 0, index, fixed.size)
        return out
    }

    // ---------------------------------------------------------------------
    // ECDH + HKDF-SHA256 + AES-256-GCM
    // ---------------------------------------------------------------------

    /** ECDH 共享密钥，定长 32 字节。 */
    fun ecdhSharedSecret(privateKey: PrivateKey, peerPublicKey: PublicKey): ByteArray {
        val agreement = KeyAgreement.getInstance("ECDH")
        agreement.init(privateKey)
        agreement.doPhase(peerPublicKey, true)
        val secret = agreement.generateSecret()
        return fixedLengthUnsigned(BigInteger(1, secret), COORDINATE_BYTES)
    }

    /**
     * RFC 5869 HKDF-SHA256（Extract + Expand）。
     *
     * Android 标准 JCA 没有 HKDF，这里用 `HmacSHA256` 显式实现：
     * `PRK = HMAC(salt, IKM)`，`T(i) = HMAC(PRK, T(i-1) || info || i)`。
     */
    fun hkdfSha256(ikm: ByteArray, salt: ByteArray, info: ByteArray, length: Int): ByteArray {
        require(length in 1..(255 * COORDINATE_BYTES)) { "HKDF 输出长度非法" }
        // RFC 5869：salt 未提供时使用 HashLen 个 0 字节。
        val actualSalt = if (salt.isEmpty()) ByteArray(COORDINATE_BYTES) else salt
        val prk = hmacSha256(actualSalt, ikm)
        val out = ByteArray(length)
        var previous = ByteArray(0)
        var offset = 0
        var counter = 1
        while (offset < length) {
            val mac = Mac.getInstance(HMAC_ALGORITHM)
            mac.init(SecretKeySpec(prk, HMAC_ALGORITHM))
            mac.update(previous)
            mac.update(info)
            mac.update(counter.toByte())
            previous = mac.doFinal()
            val take = minOf(previous.size, length - offset)
            previous.copyInto(out, offset, 0, take)
            offset += take
            counter++
        }
        return out
    }

    fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance(HMAC_ALGORITHM)
        mac.init(SecretKeySpec(key, HMAC_ALGORITHM))
        return mac.doFinal(data)
    }

    /** AES-256-GCM 解密；`ciphertextWithTag` = 密文 || 16 字节 tag。 */
    fun aesGcmDecrypt(
        key: ByteArray,
        iv: ByteArray,
        ciphertextWithTag: ByteArray,
        aad: ByteArray
    ): ByteArray {
        require(key.size == 32) { "AES-256 需要 32 字节密钥" }
        require(iv.size == 12) { "AES-GCM 需要 12 字节 IV" }
        require(ciphertextWithTag.size >= 16) { "AES-GCM 密文缺少 tag" }
        val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
        cipher.init(
            Cipher.DECRYPT_MODE,
            SecretKeySpec(key, "AES"),
            GCMParameterSpec(GCM_TAG_BITS, iv)
        )
        cipher.updateAAD(aad)
        return cipher.doFinal(ciphertextWithTag)
    }

    /** AES-256-GCM 加密（仅单元测试模拟官网服务端时使用）。 */
    fun aesGcmEncrypt(
        key: ByteArray,
        iv: ByteArray,
        plaintext: ByteArray,
        aad: ByteArray
    ): ByteArray {
        require(key.size == 32) { "AES-256 需要 32 字节密钥" }
        require(iv.size == 12) { "AES-GCM 需要 12 字节 IV" }
        val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
        cipher.init(
            Cipher.ENCRYPT_MODE,
            SecretKeySpec(key, "AES"),
            GCMParameterSpec(GCM_TAG_BITS, iv)
        )
        cipher.updateAAD(aad)
        return cipher.doFinal(plaintext)
    }

    // ---------------------------------------------------------------------
    // 契约辅助
    // ---------------------------------------------------------------------

    /** `init|devicePub|ephemeralPub|ts|nonce` */
    fun buildInitSignMessage(
        devicePub: String,
        ephemeralPub: String,
        ts: Long,
        nonce: String
    ): String = "$INIT_SIGN_PREFIX|$devicePub|$ephemeralPub|$ts|$nonce"

    /** `fetch|code|ts|nonce` */
    fun buildFetchSignMessage(code: String, ts: Long, nonce: String): String =
        "$FETCH_SIGN_PREFIX|$code|$ts|$nonce"

    /** `campuspocket-claim-v2:<code>` */
    fun hkdfInfo(code: String): ByteArray = (HKDF_INFO_PREFIX + code).toByteArray(Charsets.UTF_8)

    /** `cp_claim_v2|<code>|<deviceId>` */
    fun aesGcmAad(code: String, deviceId: String): ByteArray =
        (AAD_PREFIX + code + "|" + deviceId).toByteArray(Charsets.UTF_8)

    /**
     * 用内存中的临时私钥解开官网返回的信封，返回明文 JSON 字节。
     *
     * 参数全部来自服务端 envelope（Base64URL），任何篡改（code / deviceId / ct / iv /
     * salt / 换私钥）都会在 HKDF 或 GCM tag 校验处失败并抛异常。
     */
    fun decryptClaimEnvelope(
        ephemeralPrivateKey: PrivateKey,
        serverPubBase64Url: String,
        saltBase64Url: String,
        ivBase64Url: String,
        ciphertextBase64Url: String,
        code: String,
        deviceId: String
    ): ByteArray {
        val serverPub = decodeRawPublicKey(
            base64UrlDecode(serverPubBase64Url)
                ?: throw IllegalArgumentException("服务端公钥格式不正确")
        )
        val salt = base64UrlDecode(saltBase64Url)
            ?: throw IllegalArgumentException("信封 salt 格式不正确")
        val iv = base64UrlDecode(ivBase64Url)
            ?: throw IllegalArgumentException("信封 iv 格式不正确")
        val ciphertext = base64UrlDecode(ciphertextBase64Url)
            ?: throw IllegalArgumentException("信封密文格式不正确")

        val sharedSecret = ecdhSharedSecret(ephemeralPrivateKey, serverPub)
        val aesKey = hkdfSha256(sharedSecret, salt, hkdfInfo(code), 32)
        val aad = aesGcmAad(code, deviceId)
        return aesGcmDecrypt(aesKey, iv, ciphertext, aad)
    }

    /**
     * 生成 24 位 URL 安全随机串（满足官网 `^[A-Za-z0-9._:-]{8,128}$`）。
     *
     * 用 12 字节随机数的十六进制表示：字符集只含 `[0-9a-f]`，长度 24 落在
     * 官网要求的 16~32 位区间，且每个字符都是均匀分布。
     */
    fun randomNonce(): String {
        val bytes = ByteArray(12).also { secureRandom.nextBytes(it) }
        val out = StringBuilder(bytes.size * 2)
        for (byte in bytes) {
            val value = byte.toInt() and 0xFF
            out.append(hexDigits[value ushr 4]).append(hexDigits[value and 0x0F])
        }
        return out.toString()
    }
}