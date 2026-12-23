package com.ecut.campuspocket.data.parcel

import android.content.Context
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken

/**
 * 快递取件功能的独立轻量设置（**独立 SharedPreferences 文件**，与教务 / 登录 / 电费设置完全隔离）。
 *
 * 刻意不放进 [com.ecut.campuspocket.data.AppPreferences] 的 `campus_pocket_prefs`：
 * 退出登录 / 切换教务账号时 [com.ecut.campuspocket.data.repository.AuthRepository] 清理的是
 * 教务与登录态，不会、也不应该把用户本地维护的快递记录与常用手机尾号一并清掉。
 *
 * 管理内容：
 * - 1~3 个常用收件手机后 4 位（自添加单号查单时自动关联；顺丰强制、中通等建议携带）；
 * - 用户自定义驿站别名表（覆盖内置归一化结果，同名驿站不分裂）；
 * - 拼多多打开模式（默认 [PddOpenMode.SCHEME] 官方 App 一键直达 / [PddOpenMode.WEBVIEW] 网页版）；
 * - 淘宝 / 菜鸟是否切到「网页版（实验性）」（默认 false = 官方 App 极速直达）；
 * - 远端静态规则 JSON 覆盖文本（热更新；解析失败自动回退 assets 原件）。
 */
class ParcelPreferences(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val gson = Gson()

    // ------------------------------------------------------------------
    // 常用收件手机后 4 位（1~3 个）
    // ------------------------------------------------------------------

    var phoneTails: List<String>
        get() {
            val raw = prefs.getString(KEY_PHONE_TAILS, null).orEmpty()
            if (raw.isBlank()) return emptyList()
            val parsed = runCatching {
                val type = object : TypeToken<List<String>>() {}.type
                gson.fromJson<List<String>>(raw, type).orEmpty()
            }.getOrDefault(emptyList())
            return parsed.mapNotNull { CarrierDetector.normalizePhoneTail4(it) }
                .distinct()
                .take(MAX_PHONE_TAILS)
        }
        set(value) {
            val clean = value.mapNotNull { CarrierDetector.normalizePhoneTail4(it) }
                .distinct()
                .takeLast(MAX_PHONE_TAILS)
            prefs.edit().putString(KEY_PHONE_TAILS, gson.toJson(clean)).apply()
        }

    /** 追加一个手机尾号；超过 3 个时淘汰最早加入的一个。返回最新列表。 */
    @Synchronized
    fun addPhoneTail(raw: String): List<String> {
        val clean = CarrierDetector.normalizePhoneTail4(raw) ?: return phoneTails
        val updated = (phoneTails + clean).distinct().takeLast(MAX_PHONE_TAILS)
        phoneTails = updated
        return updated
    }

    @Synchronized
    fun removePhoneTail(raw: String): List<String> {
        val clean = CarrierDetector.normalizePhoneTail4(raw) ?: return phoneTails
        val updated = phoneTails.filterNot { it == clean }
        phoneTails = updated
        return updated
    }

    fun clearPhoneTails() {
        prefs.edit().remove(KEY_PHONE_TAILS).apply()
    }

    // ------------------------------------------------------------------
    // 用户自定义驿站别名
    // ------------------------------------------------------------------

    /** alias（输入写法 / 关键词）→ canonical（期望展示名）。 */
    var stationAliases: Map<String, String>
        get() {
            val raw = prefs.getString(KEY_STATION_ALIASES, null).orEmpty()
            if (raw.isBlank()) return emptyMap()
            return runCatching {
                val type = object : TypeToken<Map<String, String>>() {}.type
                gson.fromJson<Map<String, String>>(raw, type).orEmpty()
            }.getOrDefault(emptyMap())
        }
        set(value) {
            val clean = LinkedHashMap<String, String>()
            for ((alias, canonical) in value) {
                val key = alias.trim()
                val target = canonical.trim()
                if (key.isNotEmpty() && target.isNotEmpty()) clean[key] = target
            }
            prefs.edit().putString(KEY_STATION_ALIASES, gson.toJson(clean)).apply()
        }

    @Synchronized
    fun setStationAlias(alias: String, canonical: String): Map<String, String> {
        val key = alias.trim()
        val target = canonical.trim()
        if (key.isEmpty() || target.isEmpty()) return stationAliases
        val updated = LinkedHashMap(stationAliases)
        updated[key] = target
        stationAliases = updated
        return stationAliases
    }

    @Synchronized
    fun removeStationAlias(alias: String): Map<String, String> {
        val key = alias.trim()
        val updated = LinkedHashMap(stationAliases)
        if (updated.remove(key) != null) stationAliases = updated
        return stationAliases
    }

    fun clearStationAliases() {
        prefs.edit().remove(KEY_STATION_ALIASES).apply()
    }

    // ------------------------------------------------------------------
    // 拼多多默认模式
    // ------------------------------------------------------------------

    var pddOpenMode: PddOpenMode
        get() = PddOpenMode.fromStorage(prefs.getString(KEY_PDD_MODE, null))
        set(value) {
            prefs.edit().putString(KEY_PDD_MODE, value.storageKey).apply()
        }

    /** 是否已经提示过「官方 App 一键直达」说明。只提示一次。 */
    var pddSchemeHintShown: Boolean
        get() = prefs.getBoolean(KEY_PDD_HINT_SHOWN, false)
        set(value) {
            prefs.edit().putBoolean(KEY_PDD_HINT_SHOWN, value).apply()
        }

    /** 淘宝 / 菜鸟亮码页是否切到「网页版（实验性）」。默认 false = 官方 App 极速直达。 */
    var taobaoWebMode: Boolean
        get() = prefs.getBoolean(KEY_TAOBAO_WEB_MODE, false)
        set(value) {
            prefs.edit().putBoolean(KEY_TAOBAO_WEB_MODE, value).apply()
        }

    // ------------------------------------------------------------------
    // 远端静态规则覆盖（热更新文本）
    // ------------------------------------------------------------------

    /** 合法的远端规则 JSON 原文；空串 / null 表示回退 assets 原件。 */
    var rulesOverrideJson: String?
        get() = prefs.getString(KEY_RULES_OVERRIDE, null)?.takeIf { it.isNotBlank() }
        set(value) {
            val clean = value?.trim().orEmpty()
            if (clean.isEmpty()) {
                prefs.edit().remove(KEY_RULES_OVERRIDE).apply()
            } else {
                prefs.edit().putString(KEY_RULES_OVERRIDE, clean).apply()
            }
        }

    /** 最近一次规则覆盖文本的写入时间（仅用于展示 / 诊断）。 */
    var rulesOverrideUpdatedAt: Long
        get() = prefs.getLong(KEY_RULES_OVERRIDE_AT, 0L)
        set(value) {
            prefs.edit().putLong(KEY_RULES_OVERRIDE_AT, value).apply()
        }

    /** 丢弃覆盖文本，回到 assets 内置规则。 */
    fun clearRulesOverride() {
        prefs.edit().remove(KEY_RULES_OVERRIDE).remove(KEY_RULES_OVERRIDE_AT).apply()
    }

    /** 只清空快递模块自己的设置文件内容（不影响教务 / 登录 / 电费）。 */
    fun clearAll() {
        prefs.edit().clear().apply()
    }

    companion object {
        /** 独立文件名：与教务偏好彻底隔离。 */
        const val PREFS_NAME = "campus_pocket_parcel_prefs"

        const val MAX_PHONE_TAILS = 3

        private const val KEY_PHONE_TAILS = "parcel_phone_tails"
        private const val KEY_STATION_ALIASES = "parcel_station_aliases"
        private const val KEY_PDD_MODE = "parcel_pdd_open_mode"
        private const val KEY_PDD_HINT_SHOWN = "parcel_pdd_scheme_hint_shown"
        private const val KEY_TAOBAO_WEB_MODE = "parcel_taobao_web_mode"
        private const val KEY_RULES_OVERRIDE = "parcel_rules_override_json"
        private const val KEY_RULES_OVERRIDE_AT = "parcel_rules_override_at"
    }
}
