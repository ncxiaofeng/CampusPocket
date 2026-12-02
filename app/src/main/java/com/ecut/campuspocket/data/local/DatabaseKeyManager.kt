package com.ecut.campuspocket.data.local

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * 用 Android Keystore 中的 AES-GCM 密钥保护 SQLCipher 数据库口令。
 *
 * 数据库口令是随机 256 bit，加密后存放在私有 SharedPreferences；
 * 即使应用数据被拷走，没有 Keystore 中的硬件保护密钥也无法解出口令。
 *
 * 若硬件 Keystore 密钥因刷机、隐藏模块劫持、恢复备份等原因失效导致解密失败，
 * 会原子性清理失效的密钥、密文并通过 [onKeyInvalidated] 回调清理无法再解密的旧库，
 * 随后重新生成全新的随机 256 bit 口令与 Keystore 密钥，既不降级安全性也不导致启动闪退。
 */
class DatabaseKeyManager internal constructor(
    private val store: KeyValueStore,
    private val keystoreCipher: KeystoreCipher,
    private val logger: (String, Throwable) -> Unit = { msg, err ->
        runCatching { Log.w(TAG, msg, err) }
    }
) {

    constructor(context: Context) : this(
        store = SharedPrefsKeyValueStore(
            context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        ),
        keystoreCipher = AndroidKeystoreCipher()
    )

    internal interface KeyValueStore {
        fun getString(key: String): String?
        fun putString(key: String, value: String)
        fun remove(key: String)
    }

    internal interface KeystoreCipher {
        fun encrypt(plain: ByteArray): String
        fun decrypt(encoded: String): ByteArray
        fun deleteKey()
    }

    private class SharedPrefsKeyValueStore(
        private val prefs: android.content.SharedPreferences
    ) : KeyValueStore {
        override fun getString(key: String): String? = prefs.getString(key, null)

        override fun putString(key: String, value: String) {
            prefs.edit().putString(key, value).commit()
        }

        override fun remove(key: String) {
            prefs.edit().remove(key).commit()
        }
    }

    private class AndroidKeystoreCipher : KeystoreCipher {
        override fun encrypt(plain: ByteArray): String {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
            val ciphertext = cipher.doFinal(plain)
            return Base64.encodeToString(cipher.iv, Base64.NO_WRAP) +
                SEPARATOR +
                Base64.encodeToString(ciphertext, Base64.NO_WRAP)
        }

        override fun decrypt(encoded: String): ByteArray {
            val parts = encoded.split(SEPARATOR)
            require(parts.size == 2) { "加密数据库口令格式损坏" }
            val iv = Base64.decode(parts[0], Base64.NO_WRAP)
            val ciphertext = Base64.decode(parts[1], Base64.NO_WRAP)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
            return cipher.doFinal(ciphertext)
        }

        override fun deleteKey() {
            val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            if (keyStore.containsAlias(KEY_ALIAS)) {
                keyStore.deleteEntry(KEY_ALIAS)
            }
        }

        private fun getOrCreateKey(): SecretKey {
            val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            val entry = keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry
            if (entry != null) return entry.secretKey

            val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
            val spec = KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
            generator.init(spec)
            return generator.generateKey()
        }
    }

    @Synchronized
    fun getOrCreatePassphrase(onKeyInvalidated: () -> Unit = {}): ByteArray {
        val stored = store.getString(KEY_WRAPPED_PASSPHRASE)
        if (stored != null) {
            try {
                return keystoreCipher.decrypt(stored)
            } catch (e: GeneralSecurityException) {
                logger("Keystore 解密数据库口令失败，将重置密钥并重建加密数据库", e)
            } catch (e: IllegalArgumentException) {
                logger("加密数据库口令格式损坏，将重置密钥并重建加密数据库", e)
            }
            // 旧密钥/密文已不可恢复：同步清理 Keystore 条目、旧密文以及调用方关联的旧库
            runCatching { keystoreCipher.deleteKey() }
            store.remove(KEY_WRAPPED_PASSPHRASE)
            onKeyInvalidated()
        }
        val passphrase = ByteArray(32).also { SecureRandom().nextBytes(it) }
        store.putString(KEY_WRAPPED_PASSPHRASE, keystoreCipher.encrypt(passphrase))
        return passphrase
    }

    companion object {
        private const val TAG = "DatabaseKeyManager"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "campuspocket.db.wrap.v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val PREFS_NAME = "campuspocket_keys"
        private const val KEY_WRAPPED_PASSPHRASE = "wrapped_db_passphrase"
        private const val SEPARATOR = ":"
    }
}
