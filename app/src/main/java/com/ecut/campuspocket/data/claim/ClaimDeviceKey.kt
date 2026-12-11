package com.ecut.campuspocket.data.claim

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.PublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import org.json.JSONObject

/**
 * 设备签名密钥：`cp_claim` v2 的**长期身份**。
 *
 * 它只做一件事：对 `init|...` / `fetch|...` 原文做 ECDSA-P256-SHA256 签名
 * （输出 64 字节 P1363）。设备指纹 `deviceId = hex(SHA-256(公钥原始点))` 由它推导，
 * 官网据此做单设备配额与信封 AAD 绑定。
 */
interface ClaimDeviceKey {

    /** 65 字节未压缩 SEC1 公钥原始点。 */
    fun publicKeyRaw(): ByteArray

    /** 对 UTF-8 原文签名，返回 64 字节 IEEE P1363（`r(32) || s(32)`）。 */
    fun sign(message: ByteArray): ByteArray

    /** `hex(SHA-256(publicKeyRaw))`。 */
    fun deviceId(): String = ClaimCrypto.deviceId(publicKeyRaw())
}

/**
 * 纯 JCA 实现的设备签名密钥。
 *
 * 两个用途：
 * 1. 普通 JVM 单元测试（Android Keystore 在单测里不可用）；
 * 2. Android Keystore 不支持 EC 签名密钥机型上的**加密降级**载体：
 *    私钥会被 [AndroidClaimDeviceKeyStore] 用 Keystore AES 密钥加密后落到
 *    SharedPreferences，明文私钥永不落盘。
 */
class SoftwareClaimDeviceKey(private val keyPair: KeyPair) : ClaimDeviceKey {

    override fun publicKeyRaw(): ByteArray = ClaimCrypto.encodeRawPublicKey(keyPair.public)

    override fun sign(message: ByteArray): ByteArray =
        ClaimCrypto.signP1363(keyPair.private, message)

    val privateKey: PrivateKey get() = keyPair.private
    val publicKey: PublicKey get() = keyPair.public

    companion object {
        /** 生成一把全新的软件 P-256 密钥对。 */
        fun generate(): SoftwareClaimDeviceKey =
            SoftwareClaimDeviceKey(ClaimCrypto.generateP256KeyPair())

        /** 从持久化的 PKCS#8 私钥 + X.509 公钥重建。 */
        fun fromEncoded(privateKeyPkcs8: ByteArray, publicKeyX509: ByteArray): SoftwareClaimDeviceKey {
            val factory = KeyFactory.getInstance("EC")
            val privateKey = factory.generatePrivate(PKCS8EncodedKeySpec(privateKeyPkcs8))
            val publicKey = factory.generatePublic(X509EncodedKeySpec(publicKeyX509))
            return SoftwareClaimDeviceKey(KeyPair(publicKey, privateKey))
        }
    }
}

/**
 * Android 端设备签名密钥的持久化实现（顺序降级，绝不静默降级成明文存储）：
 *
 * 1. **首选** Android Keystore 的 EC P-256 签名密钥（私钥不可导出）；
 * 2. Keystore 不支持 EC 签名密钥时，退化为「软件 EC 密钥 + Keystore AES-GCM 加密后
 *    存 SharedPreferences」（等价于 [com.ecut.campuspocket.data.RuntimeConfigStore]
 *    的保护级别）；
 * 3. 两者都不可用时抛异常，由 UI 提示用户，绝不写入明文私钥。
 */
class AndroidClaimDeviceKeyStore(context: Context) : ClaimDeviceKey {

    private val appContext = context.applicationContext

    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    @Volatile
    private var cached: ClaimDeviceKey? = null

    private val lock = Any()

    override fun publicKeyRaw(): ByteArray = deviceKey().publicKeyRaw()

    override fun sign(message: ByteArray): ByteArray = deviceKey().sign(message)

    override fun deviceId(): String = deviceKey().deviceId()

    private fun deviceKey(): ClaimDeviceKey =
        cached ?: synchronized(lock) {
            cached ?: loadOrCreate().also { cached = it }
        }

    private fun loadOrCreate(): ClaimDeviceKey {
        val keyStore = runCatching { androidKeyStore() }.getOrNull()
        if (keyStore != null) {
            if (keyStore.containsAlias(KEYSTORE_ALIAS)) {
                keystoreDeviceKey()?.let { return it }
                // 别名已存在但读不到公钥：**不再重复创建**，否则设备身份每次启动都会漂移，
                // 直接退到软件密钥路径。
            } else {
                createKeystoreDeviceKey()?.let { return it }
            }
        }
        restoreSoftwareKey()?.let { return it }
        return createSoftwareKey()
    }

    // ---------------------------------------------------------------------
    // 1) Android Keystore EC 签名密钥
    // ---------------------------------------------------------------------

    private fun keystoreDeviceKey(): ClaimDeviceKey? = runCatching {
        val keyStore = androidKeyStore()
        val privateKey = keyStore.getKey(KEYSTORE_ALIAS, null) as? PrivateKey ?: return@runCatching null
        val publicKey = keyStore.getCertificate(KEYSTORE_ALIAS)?.publicKey ?: return@runCatching null
        KeystoreClaimDeviceKey(privateKey, publicKey)
    }.getOrNull()

    private class KeystoreClaimDeviceKey(
        private val privateKey: PrivateKey,
        private val publicKey: PublicKey
    ) : ClaimDeviceKey {
        override fun publicKeyRaw(): ByteArray = ClaimCrypto.encodeRawPublicKey(publicKey)
        override fun sign(message: ByteArray): ByteArray =
            ClaimCrypto.signP1363(privateKey, message)
    }

    private fun androidKeyStore(): KeyStore =
        KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }

    /**
     * 创建 Keystore EC 签名密钥。部分机型 / 旧 ROM 会在 `KeyGenParameterSpec`
     * 的 EC 参数上直接抛异常，此时返回 null 交给软件密钥降级路径。
     */
    private fun createKeystoreDeviceKey(): ClaimDeviceKey? = runCatching {
        val generator = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, ANDROID_KEYSTORE)
        generator.initialize(
            KeyGenParameterSpec.Builder(
                KEYSTORE_ALIAS,
                KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY
            )
                .setAlgorithmParameterSpec(ECGenParameterSpec(ClaimCrypto.CURVE_NAME))
                .setDigests(KeyProperties.DIGEST_SHA256)
                .build()
        )
        val keyPair = generator.generateKeyPair()
        KeystoreClaimDeviceKey(keyPair.private, keyPair.public)
    }.getOrNull()

    // ---------------------------------------------------------------------
    // 2) 软件密钥 + Keystore AES-GCM 加密落盘
    // ---------------------------------------------------------------------

    private fun restoreSoftwareKey(): ClaimDeviceKey? = runCatching {
        val encoded = prefs.getString(KEY_SOFTWARE_PAYLOAD, null)?.takeIf { it.isNotBlank() }
            ?: return@runCatching null
        val payload = Base64.decode(encoded, Base64.NO_WRAP)
        require(payload.size > IV_BYTES)
        val iv = payload.copyOfRange(0, IV_BYTES)
        val ciphertext = payload.copyOfRange(IV_BYTES, payload.size)
        val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, wrapKey(), GCMParameterSpec(128, iv))
        val json = JSONObject(String(cipher.doFinal(ciphertext), Charsets.UTF_8))
        val privateKey = Base64.decode(json.getString("priv"), Base64.NO_WRAP)
        val publicKey = Base64.decode(json.getString("pub"), Base64.NO_WRAP)
        SoftwareClaimDeviceKey.fromEncoded(privateKey, publicKey)
    }.getOrNull()

    private fun createSoftwareKey(): ClaimDeviceKey {
        val software = SoftwareClaimDeviceKey.generate()
        val json = JSONObject()
            .put("priv", Base64.encodeToString(software.privateKey.encoded, Base64.NO_WRAP))
            .put("pub", Base64.encodeToString(software.publicKey.encoded, Base64.NO_WRAP))
            .toString()
            .toByteArray(Charsets.UTF_8)
        val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, wrapKey())
        val ciphertext = cipher.doFinal(json)
        val payload = ByteArray(cipher.iv.size + ciphertext.size)
        cipher.iv.copyInto(payload, 0)
        ciphertext.copyInto(payload, cipher.iv.size)
        prefs.edit()
            .putString(KEY_SOFTWARE_PAYLOAD, Base64.encodeToString(payload, Base64.NO_WRAP))
            .apply()
        return software
    }

    private fun wrapKey(): SecretKey {
        val keyStore = androidKeyStore()
        (keyStore.getKey(WRAP_KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                WRAP_KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return generator.generateKey()
    }

    fun clear() {
        synchronized(lock) {
            cached = null
            prefs.edit().remove(KEY_SOFTWARE_PAYLOAD).apply()
            runCatching {
                val keyStore = androidKeyStore()
                if (keyStore.containsAlias(KEYSTORE_ALIAS)) keyStore.deleteEntry(KEYSTORE_ALIAS)
            }
        }
    }

    companion object {
        private const val PREFS_NAME = "campus_pocket_claim_device"
        private const val KEY_SOFTWARE_PAYLOAD = "encrypted_device_key"
        private const val KEYSTORE_ALIAS = "campuspocket.claim.device.v2"
        private const val WRAP_KEY_ALIAS = "campuspocket.claim.device.wrap"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val AES_GCM_TRANSFORMATION = "AES/GCM/NoPadding"
        private const val IV_BYTES = 12
    }
}