package com.ecut.campuspocket.data.parcel

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * 可选 BYOK 快递查单 API 模式。
 *
 * - `NONE`：默认，不发任何鉴权 / 付费接口，只用免 Key 的网页查单与公开 JSON 源；
 * - `KDNIAO`：快递鸟免费版（每日 500 次），用户自己的 EBusinessID + AppKey；
 * - `ALIYUN_APPCODE`：阿里云市场快递查询（按所购商品自由填写接口 URL），用户自己的 AppCode。
 */
enum class ParcelApiMode(val storageKey: String, val displayName: String) {
    NONE("none", "关闭（仅免 Key 网页查单）"),
    KDNIAO("kdniao", "快递鸟免费版（500 次/日）"),
    ALIYUN_APPCODE("aliyun_appcode", "阿里云市场快递 API（AppCode）");

    companion object {
        fun fromStorage(raw: String?): ParcelApiMode {
            val value = raw?.trim().orEmpty()
            return entries.firstOrNull {
                it.storageKey.equals(value, ignoreCase = true) || it.name.equals(value, ignoreCase = true)
            } ?: NONE
        }
    }
}

/**
 * 内存中的一次查单 API 配置（**含密钥**）。
 *
 * 只在发起查单请求时由 [ParcelApiConfigStore.loadConfig] 组装，调用后即丢弃，
 * 绝不写入日志、不上传到任何中转服务器。
 */
data class ParcelApiConfig(
    val mode: ParcelApiMode = ParcelApiMode.NONE,
    val kdniaoBusinessId: String = "",
    val kdniaoAppKey: String = "",
    val aliyunAppCode: String = "",
    val aliyunUrlTemplate: String = DEFAULT_ALIYUN_URL_TEMPLATE
) {
    /** 是否具备可发起 BYOK 请求的完整凭据。NONE / 缺字段一律视为未配置。 */
    val isConfigured: Boolean
        get() = when (mode) {
            ParcelApiMode.NONE -> false
            ParcelApiMode.KDNIAO -> kdniaoBusinessId.isNotBlank() && kdniaoAppKey.isNotBlank()
            ParcelApiMode.ALIYUN_APPCODE ->
                aliyunAppCode.isNotBlank() && aliyunUrlTemplate.contains("{no}")
        }

    companion object {
        /** 默认阿里云市场通用查单端点，用户可按自己购买的商品文档自由修改 URL 模板。 */
        const val DEFAULT_ALIYUN_URL_TEMPLATE = "https://wuliu.market.alicloudapi.com/kdi?no={no}"
    }
}

/** 设置页回显用的本地配置快照（不包含明文 AppKey / AppCode）。 */
data class ParcelApiStoredSnapshot(
    val mode: ParcelApiMode,
    val kdniaoBusinessId: String,
    val hasKdniaoAppKey: Boolean,
    val aliyunUrlTemplate: String,
    val hasAliyunAppCode: Boolean
)

/**
 * 可选 BYOK 快递查单 API 配置存储。
 *
 * - 模式 / 快递鸟商户 ID / 阿里云接口 URL 存普通 SharedPreferences；
 * - 快递鸟 AppKey 与阿里云 AppCode 使用 Android Keystore AES-GCM 加密后分别存储
 *   （与 [com.ecut.campuspocket.data.ai.AiConfigStore] 同款模式），密钥不可导出；
 * - 默认 `NONE`，不配置也能用百度快递 / 快递 100 网页查单，功能不降级。
 */
class ParcelApiConfigStore(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var mode: ParcelApiMode
        get() = ParcelApiMode.fromStorage(prefs.getString(KEY_MODE, null))
        set(value) = prefs.edit().putString(KEY_MODE, value.storageKey).apply()

    var kdniaoBusinessId: String
        get() = prefs.getString(KEY_KDNIAO_BUSINESS_ID, null)?.trim().orEmpty()
        set(value) = prefs.edit().putString(KEY_KDNIAO_BUSINESS_ID, value.trim()).apply()

    var aliyunUrlTemplate: String
        get() = prefs.getString(KEY_ALIYUN_URL, null)?.trim().orEmpty()
            .ifBlank { ParcelApiConfig.DEFAULT_ALIYUN_URL_TEMPLATE }
        set(value) = prefs.edit()
            .putString(KEY_ALIYUN_URL, value.trim().ifBlank { ParcelApiConfig.DEFAULT_ALIYUN_URL_TEMPLATE })
            .apply()

    val hasKdniaoAppKey: Boolean
        get() = !prefs.getString(KEY_KDNIAO_APP_KEY, null).isNullOrBlank()

    val hasAliyunAppCode: Boolean
        get() = !prefs.getString(KEY_ALIYUN_APP_CODE, null).isNullOrBlank()

    /** 当前是否已具备可用的 BYOK 配置（Key 能解密且字段完整）。 */
    val isReady: Boolean
        get() = when (mode) {
            ParcelApiMode.NONE -> false
            ParcelApiMode.KDNIAO -> kdniaoBusinessId.isNotBlank() && hasKdniaoAppKey
            ParcelApiMode.ALIYUN_APPCODE -> hasAliyunAppCode && aliyunUrlTemplate.contains("{no}")
        }

    fun snapshot(): ParcelApiStoredSnapshot = ParcelApiStoredSnapshot(
        mode = mode,
        kdniaoBusinessId = kdniaoBusinessId,
        hasKdniaoAppKey = hasKdniaoAppKey,
        aliyunUrlTemplate = aliyunUrlTemplate,
        hasAliyunAppCode = hasAliyunAppCode
    )

    /** 读取并解密快递鸟 AppKey；缺失 / 密文损坏 / Keystore 密钥丢失时返回 null。 */
    fun loadKdniaoAppKey(): String? = loadSecret(KEY_KDNIAO_APP_KEY)

    /** 读取并解密阿里云 AppCode；缺失 / 密文损坏 / Keystore 密钥丢失时返回 null。 */
    fun loadAliyunAppCode(): String? = loadSecret(KEY_ALIYUN_APP_CODE)

    /** 加密保存快递鸟 AppKey；传空串保留旧值（显式清除请调用 [clearKdniao]）。 */
    fun saveKdniaoAppKey(raw: String) {
        val key = raw.trim()
        if (key.isEmpty()) return
        runCatching { saveSecret(KEY_KDNIAO_APP_KEY, key) }
    }

    /** 加密保存阿里云 AppCode；传空串保留旧值（显式清除请调用 [clearAliyun]）。 */
    fun saveAliyunAppCode(raw: String) {
        val key = raw.trim()
        if (key.isEmpty()) return
        runCatching { saveSecret(KEY_ALIYUN_APP_CODE, key) }
    }

    /** 一次保存模式与（可选的）新凭据；密钥字段留空时不覆盖本机已存密钥。 */
    fun saveConfig(
        mode: ParcelApiMode,
        kdniaoBusinessId: String? = null,
        kdniaoAppKey: String = "",
        aliyunUrlTemplate: String? = null,
        aliyunAppCode: String = ""
    ) {
        this.mode = mode
        if (kdniaoBusinessId != null) this.kdniaoBusinessId = kdniaoBusinessId
        if (aliyunUrlTemplate != null) this.aliyunUrlTemplate = aliyunUrlTemplate
        if (kdniaoAppKey.isNotBlank()) saveKdniaoAppKey(kdniaoAppKey)
        if (aliyunAppCode.isNotBlank()) saveAliyunAppCode(aliyunAppCode)
    }

    fun clearKdniao() {
        prefs.edit().remove(KEY_KDNIAO_APP_KEY).apply()
    }

    fun clearAliyun() {
        prefs.edit().remove(KEY_ALIYUN_APP_CODE).apply()
    }

    /** 清除全部快递查单 API 配置（模式回退 NONE）并删除 Keystore 密钥。 */
    fun clearAll() {
        prefs.edit().clear().apply()
        runCatching {
            val keyStore = keyStore()
            if (keyStore.containsAlias(KEY_ALIAS)) keyStore.deleteEntry(KEY_ALIAS)
        }
    }

    /**
     * 组装一次查单请求配置；`NONE` 或字段不完整返回 null，由调用方回退免 Key 网页 / 公开源。
     * 不抛异常，Keystore 不可用时按未配置处理。
     */
    fun loadConfig(): ParcelApiConfig? {
        val currentMode = mode
        if (currentMode == ParcelApiMode.NONE) return null
        val config = runCatching {
            ParcelApiConfig(
                mode = currentMode,
                kdniaoBusinessId = kdniaoBusinessId,
                kdniaoAppKey = loadKdniaoAppKey().orEmpty(),
                aliyunAppCode = loadAliyunAppCode().orEmpty(),
                aliyunUrlTemplate = aliyunUrlTemplate
            )
        }.getOrNull() ?: return null
        return config.takeIf { it.isConfigured }
    }

    private fun saveSecret(prefKey: String, raw: String) {
        val secret = getOrCreateKey()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secret)
        val encrypted = cipher.doFinal(raw.toByteArray(Charsets.UTF_8))
        val payload = ByteArray(cipher.iv.size + encrypted.size)
        cipher.iv.copyInto(payload, 0)
        encrypted.copyInto(payload, cipher.iv.size)
        prefs.edit()
            .putString(prefKey, Base64.encodeToString(payload, Base64.NO_WRAP))
            .apply()
    }

    private fun loadSecret(prefKey: String): String? {
        val encoded = prefs.getString(prefKey, null) ?: return null
        return runCatching {
            val payload = Base64.decode(encoded, Base64.NO_WRAP)
            val ivLength = 12
            require(payload.size > ivLength)
            val iv = payload.copyOfRange(0, ivLength)
            val encrypted = payload.copyOfRange(ivLength, payload.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
            String(cipher.doFinal(encrypted), Charsets.UTF_8).trim()
        }.getOrNull()?.takeIf { it.isNotEmpty() }
    }

    private fun getOrCreateKey(): SecretKey {
        val keyStore = keyStore()
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES,
            "AndroidKeyStore"
        )
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return generator.generateKey()
    }

    private fun keyStore(): KeyStore =
        KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    companion object {
        private const val PREFS_NAME = "campus_pocket_parcel_api"
        private const val KEY_MODE = "parcel_api_mode"
        private const val KEY_KDNIAO_BUSINESS_ID = "parcel_kdniao_business_id"
        private const val KEY_KDNIAO_APP_KEY = "parcel_kdniao_app_key"
        private const val KEY_ALIYUN_APP_CODE = "parcel_aliyun_app_code"
        private const val KEY_ALIYUN_URL = "parcel_aliyun_url"
        private const val KEY_ALIAS = "campuspocket.parcel.byok"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}
