package com.ecut.campuspocket.data.ai

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** 设置页回显用的本地配置快照（不包含明文 API Key）。 */
data class AiStoredConfig(
    val enabled: Boolean,
    val preset: AiProviderPreset,
    val baseUrl: String,
    val textModel: String,
    val visionModel: String
)

/** 一次识别请求实际使用的配置（仅存在于内存，不落盘、不写日志）。 */
data class AiCallConfig(
    val preset: AiProviderPreset,
    val baseUrl: String,
    val apiKey: String,
    val textModel: String,
    val visionModel: String
) {
    val chatCompletionsUrl: String
        get() = AiProviderPreset.buildChatCompletionsUrl(baseUrl)
}

/**
 * 可选 AI（BYOK）配置存储。
 *
 * - Base URL / 模型名 / 开关存普通 SharedPreferences；
 * - API Key 使用 Android Keystore 的 AES-GCM 密钥加密后存储（与 CredentialVault 同款模式），
 *   密钥不可导出，明文只在内存中短暂存在；
 * - App 不内置任何公共 Key，也不会上传账号密码、Cookie 或未选中的第三方数据。
 */
class AiConfigStore(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** 是否启用 AI 增强识别。未配置 Key 时即使开启也会安全回退本地离线解析。 */
    var enabled: Boolean
        get() = prefs.getBoolean(KEY_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_ENABLED, value).apply()

    /** 当前预设；损坏值回退智谱免费预设。 */
    var preset: AiProviderPreset
        get() = AiProviderPreset.fromName(prefs.getString(KEY_PRESET, null))
        set(value) = prefs.edit().putString(KEY_PRESET, value.name).apply()

    /** 用户填写或预设填充的 Base URL。 */
    var baseUrl: String
        get() = prefs.getString(KEY_BASE_URL, null)?.trim().orEmpty().ifBlank { preset.baseUrl }
        set(value) = prefs.edit().putString(KEY_BASE_URL, value.trim()).apply()

    var textModel: String
        get() = prefs.getString(KEY_TEXT_MODEL, null)?.trim().orEmpty().ifBlank { preset.textModel }
        set(value) = prefs.edit().putString(KEY_TEXT_MODEL, value.trim()).apply()

    var visionModel: String
        get() = prefs.getString(KEY_VISION_MODEL, null)?.trim().orEmpty().ifBlank { preset.visionModel }
        set(value) = prefs.edit().putString(KEY_VISION_MODEL, value.trim()).apply()

    val hasApiKey: Boolean
        get() = !prefs.getString(KEY_API_KEY_PAYLOAD, null).isNullOrBlank()

    /** 是否已具备可用的 AI 配置；未就绪时界面展示引导条并继续走本地识别。 */
    val isReady: Boolean
        get() = enabled && hasApiKey && baseUrl.isNotBlank() && textModel.isNotBlank()

    fun snapshot(): AiStoredConfig = AiStoredConfig(
        enabled = enabled,
        preset = preset,
        baseUrl = baseUrl,
        textModel = textModel,
        visionModel = visionModel
    )

    fun saveConfig(
        preset: AiProviderPreset,
        baseUrl: String,
        textModel: String,
        visionModel: String
    ) {
        prefs.edit()
            .putString(KEY_PRESET, preset.name)
            .putString(KEY_BASE_URL, baseUrl.trim())
            .putString(KEY_TEXT_MODEL, textModel.trim())
            .putString(KEY_VISION_MODEL, visionModel.trim())
            .apply()
    }

    /** 加密保存 API Key；传空串等价于 [clearApiKey]。 */
    fun saveApiKey(raw: String) {
        val key = raw.trim()
        if (key.isEmpty()) {
            clearApiKey()
            return
        }
        val secret = getOrCreateKey()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secret)
        val encrypted = cipher.doFinal(key.toByteArray(Charsets.UTF_8))
        val payload = ByteArray(cipher.iv.size + encrypted.size)
        cipher.iv.copyInto(payload, 0)
        encrypted.copyInto(payload, cipher.iv.size)
        prefs.edit()
            .putString(KEY_API_KEY_PAYLOAD, Base64.encodeToString(payload, Base64.NO_WRAP))
            .apply()
    }

    /** 读取并解密 API Key；密文损坏或 Keystore 密钥丢失时返回 null，由调用方回退本地识别。 */
    fun loadApiKey(): String? {
        val encoded = prefs.getString(KEY_API_KEY_PAYLOAD, null) ?: return null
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

    fun clearApiKey() {
        prefs.edit().remove(KEY_API_KEY_PAYLOAD).apply()
        runCatching {
            val keyStore = keyStore()
            if (keyStore.containsAlias(KEY_ALIAS)) keyStore.deleteEntry(KEY_ALIAS)
        }
    }

    /** 组装当前识别请求配置；未开启 / 缺 Key / 缺模型时返回 null（静默回退本地）。 */
    fun callConfig(): AiCallConfig? {
        if (!enabled) return null
        val apiKey = loadApiKey() ?: return null
        val effectiveBase = baseUrl
        val effectiveText = textModel
        val effectiveVision = visionModel
        if (effectiveBase.isBlank() || effectiveText.isBlank()) return null
        return AiCallConfig(
            preset = preset,
            baseUrl = effectiveBase,
            apiKey = apiKey,
            textModel = effectiveText,
            visionModel = effectiveVision
        )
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
        private const val PREFS_NAME = "campus_pocket_ai"
        private const val KEY_ENABLED = "ai_enabled"
        private const val KEY_PRESET = "ai_preset"
        private const val KEY_BASE_URL = "ai_base_url"
        private const val KEY_TEXT_MODEL = "ai_text_model"
        private const val KEY_VISION_MODEL = "ai_vision_model"
        private const val KEY_API_KEY_PAYLOAD = "ai_api_key"
        private const val KEY_ALIAS = "campuspocket.ai.byok"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}
