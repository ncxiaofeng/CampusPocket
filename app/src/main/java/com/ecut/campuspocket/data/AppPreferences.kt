package com.ecut.campuspocket.data

import android.content.Context
import java.util.UUID

/**
 * 轻量本地设置与提醒去重记录。
 *
 * 凭据/密码不放在这里：会话 Cookie 在 SQLCipher 库里，密码在 [CredentialVault]。
 */
class AppPreferences(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences("campus_pocket_prefs", Context.MODE_PRIVATE)

    /** 启动后自动检查更新，默认开启。 */
    var autoCheckUpdates: Boolean
        get() = prefs.getBoolean(KEY_AUTO_CHECK_UPDATES, true)
        set(value) = prefs.edit().putBoolean(KEY_AUTO_CHECK_UPDATES, value).apply()

    /** 是否启用「加密保存账号密码 + 会话失效时自动登录」。默认关闭。 */
    var autoLoginEnabled: Boolean
        get() = prefs.getBoolean(KEY_AUTO_LOGIN, false)
        set(value) = prefs.edit().putBoolean(KEY_AUTO_LOGIN, value).apply()

    /** 学习通后台提醒开关（登录后可开，默认开）。 */
    var chaoxingReminders: Boolean
        get() = prefs.getBoolean(KEY_CHAOXING_REMINDERS, true)
        set(value) = prefs.edit().putBoolean(KEY_CHAOXING_REMINDERS, value).apply()

    /** 课程课前提醒开关（默认开）。 */
    var courseReminders: Boolean
        get() = prefs.getBoolean(KEY_COURSE_REMINDERS, true)
        set(value) = prefs.edit().putBoolean(KEY_COURSE_REMINDERS, value).apply()

    /** 课前提前提醒分钟数（默认 20 分钟）。 */
    var courseRemindLeadMinutes: Int
        get() = prefs.getInt(KEY_COURSE_REMIND_LEAD_MIN, 20).coerceIn(5, 60)
        set(value) = prefs.edit().putInt(KEY_COURSE_REMIND_LEAD_MIN, value.coerceIn(5, 60)).apply()

    /** 798 / U净 常用设备空闲或洗衣完成提醒开关（默认开）。 */
    var deviceIdleReminders: Boolean
        get() = prefs.getBoolean(KEY_DEVICE_IDLE_REMINDERS, true)
        set(value) = prefs.edit().putBoolean(KEY_DEVICE_IDLE_REMINDERS, value).apply()

    /** 宿舍电费低余额预警开关（默认开）。 */
    var electricityLowAlertEnabled: Boolean
        get() = prefs.getBoolean(KEY_ELECTRICITY_LOW_ALERT, true)
        set(value) = prefs.edit().putBoolean(KEY_ELECTRICITY_LOW_ALERT, value).apply()

    /** 宿舍电费预警阈值（元，默认 20 元）。 */
    var electricityLowThresholdYuan: Float
        get() = prefs.getFloat(KEY_ELECTRICITY_LOW_THRESHOLD, 20f).coerceIn(1f, 200f)
        set(value) = prefs.edit().putFloat(KEY_ELECTRICITY_LOW_THRESHOLD, value.coerceIn(1f, 200f)).apply()

    /** 启用多品牌实况胶囊 / 流体云 / 超级岛倒计时通知模式（默认开）。 */
    var liveCapsuleEnabled: Boolean
        get() = prefs.getBoolean(KEY_LIVE_CAPSULE_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_LIVE_CAPSULE_ENABLED, value).apply()

    /** 上次检测时处于忙碌中的 798 设备 ID，用于仅在“忙→闲”瞬间提醒。 */
    var lastBusyHuiLifeDeviceIds: Set<String>
        get() = prefs.getStringSet(KEY_LAST_BUSY_HUILIFE, emptySet()).orEmpty().toSet()
        set(value) = prefs.edit().putStringSet(KEY_LAST_BUSY_HUILIFE, value).apply()

    /** 上次检测时 U净常用洗衣房是否为 0 台空闲（用于“满→空”瞬间提醒）。 */
    var lastUjingStoreWasFull: Boolean
        get() = prefs.getBoolean(KEY_LAST_UJING_FULL, false)
        set(value) = prefs.edit().putBoolean(KEY_LAST_UJING_FULL, value).apply()

    /** 学习通稳定设备标识，用于官方 UA 与接口识别。 */
    val chaoxingUniqueId: String
        get() {
            val existing = prefs.getString(KEY_CHAOXING_UNIQUE_ID, null)
            if (!existing.isNullOrBlank()) return existing
            val created = UUID.randomUUID().toString().replace("-", "")
            prefs.edit().putString(KEY_CHAOXING_UNIQUE_ID, created).apply()
            return created
        }

    /** 自动登录失败后的冷却截止时间，避免反复触发风控。 */
    var autoLoginBlockedUntil: Long
        get() = prefs.getLong(KEY_AUTO_LOGIN_BLOCKED_UNTIL, 0L)
        set(value) = prefs.edit().putLong(KEY_AUTO_LOGIN_BLOCKED_UNTIL, value).apply()

    /** 天气位置：device / guanglan / qinglan / fuzhou。 */
    var weatherLocation: String
        get() = prefs.getString(KEY_WEATHER_LOCATION, "device").orEmpty()
        set(value) = prefs.edit().putString(KEY_WEATHER_LOCATION, value).apply()

    /** 慧生活登录手机号，仅用于界面回显。 */
    var huiLifePhone: String
        get() = prefs.getString(KEY_HUILIFE_PHONE, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_HUILIFE_PHONE, value).apply()

    /**
     * 用户主动扫过二维码的 798 设备。
     *
     * 只有这份集合里的设备才显示「启动」；其余设备只读状态。
     * 这是产品规则，不是服务端权限校验。
     */
    val huiLifeScannedDevices: Set<String>
        get() = prefs.getStringSet(KEY_HUILIFE_SCANNED, emptySet()).orEmpty().toSet()

    @Synchronized
    fun markHuiLifeDeviceScanned(deviceId: String): Set<String> {
        val current = huiLifeScannedDevices.toMutableSet()
        if (current.add(deviceId)) {
            prefs.edit().putStringSet(KEY_HUILIFE_SCANNED, current).apply()
        }
        return current
    }

    @Synchronized
    fun removeHuiLifeScannedDevice(deviceId: String): Set<String> {
        val current = huiLifeScannedDevices.toMutableSet()
        if (current.remove(deviceId)) {
            prefs.edit().putStringSet(KEY_HUILIFE_SCANNED, current).apply()
        }
        return current
    }

    /** 服务端解析出的 798 设备真实名称缓存（deviceId -> name）。 */
    val huiLifeDeviceNames: Map<String, String>
        get() = readStringMap(KEY_HUILIFE_DEVICE_NAMES)

    @Synchronized
    fun saveHuiLifeDeviceName(deviceId: String, name: String): Map<String, String> {
        val cleaned = name.trim()
        if (deviceId.isBlank() || cleaned.isBlank()) return huiLifeDeviceNames
        val current = huiLifeDeviceNames.toMutableMap()
        if (current[deviceId] != cleaned) {
            current[deviceId] = cleaned
            writeStringMap(KEY_HUILIFE_DEVICE_NAMES, current)
        }
        return current
    }

    /** 服务端解析出的 798 设备位置/区域副标题缓存（deviceId -> detail）。 */
    val huiLifeDeviceDetails: Map<String, String>
        get() = readStringMap(KEY_HUILIFE_DEVICE_DETAILS)

    @Synchronized
    fun saveHuiLifeDeviceDetail(deviceId: String, detail: String): Map<String, String> {
        val cleaned = detail.trim()
        if (deviceId.isBlank() || cleaned.isBlank()) return huiLifeDeviceDetails
        val current = huiLifeDeviceDetails.toMutableMap()
        if (current[deviceId] != cleaned) {
            current[deviceId] = cleaned
            writeStringMap(KEY_HUILIFE_DEVICE_DETAILS, current)
        }
        return current
    }

    /** 用户手动为 798 设备设置的备注名称（优先于服务端名称展示）。 */
    val huiLifeCustomDeviceNames: Map<String, String>
        get() = readStringMap(KEY_HUILIFE_CUSTOM_NAMES)

    @Synchronized
    fun saveHuiLifeCustomDeviceName(deviceId: String, name: String): Map<String, String> {
        if (deviceId.isBlank()) return huiLifeCustomDeviceNames
        val current = huiLifeCustomDeviceNames.toMutableMap()
        val cleaned = name.trim()
        if (cleaned.isBlank()) {
            current.remove(deviceId)
        } else {
            current[deviceId] = cleaned
        }
        writeStringMap(KEY_HUILIFE_CUSTOM_NAMES, current)
        return current
    }

    private fun readStringMap(key: String): Map<String, String> {
        val raw = prefs.getString(key, null).orEmpty()
        if (raw.isBlank()) return emptyMap()
        return runCatching {
            val json = org.json.JSONObject(raw)
            buildMap {
                val keys = json.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = json.optString(k, "").trim()
                    if (k.isNotBlank() && v.isNotBlank()) put(k, v)
                }
            }
        }.getOrDefault(emptyMap())
    }

    private fun writeStringMap(key: String, map: Map<String, String>) {
        val json = org.json.JSONObject()
        map.forEach { (k, v) ->
            if (k.isNotBlank() && v.isNotBlank()) json.put(k, v)
        }
        prefs.edit().putString(key, json.toString()).apply()
    }

    /** 上次完整拉取作业/考试的时间，避免每 15 分钟都请求全部课程。 */
    var chaoxingTasksFetchedAt: Long
        get() = prefs.getLong(KEY_CHAOXING_TASKS_AT, 0L)
        set(value) = prefs.edit().putLong(KEY_CHAOXING_TASKS_AT, value).apply()

    /** 首次完整同步时只记录已有作业，不一次性弹一堆旧提醒。 */
    var chaoxingTasksSeeded: Boolean
        get() = prefs.getBoolean(KEY_CHAOXING_TASKS_SEEDED, false)
        set(value) = prefs.edit().putBoolean(KEY_CHAOXING_TASKS_SEEDED, value).apply()

    /**
     * 记录一个已提醒的条目；返回 true 表示这是第一次出现。
     *
     * 用有界集合，避免 SharedPreferences 无限增长。
     */
    @Synchronized
    fun markNotified(bucket: String, id: String, maxSize: Int = 240): Boolean {
        if (id.isBlank()) return false
        val key = "$KEY_NOTIFIED_PREFIX$bucket"
        val current = prefs.getStringSet(key, emptySet()).orEmpty().toMutableSet()
        if (!current.add(id)) return false
        while (current.size > maxSize) {
            current.remove(current.first())
        }
        prefs.edit().putStringSet(key, current).apply()
        return true
    }

    @Synchronized
    fun clearNotified(bucket: String) {
        prefs.edit().remove("$KEY_NOTIFIED_PREFIX$bucket").apply()
    }

    companion object {
        private const val KEY_AUTO_CHECK_UPDATES = "auto_check_updates"
        private const val KEY_AUTO_LOGIN = "auto_login"
        private const val KEY_AUTO_LOGIN_BLOCKED_UNTIL = "auto_login_blocked_until"
        private const val KEY_CHAOXING_REMINDERS = "chaoxing_reminders"
        private const val KEY_COURSE_REMINDERS = "course_reminders"
        private const val KEY_COURSE_REMIND_LEAD_MIN = "course_remind_lead_min"
        private const val KEY_DEVICE_IDLE_REMINDERS = "device_idle_reminders"
        private const val KEY_ELECTRICITY_LOW_ALERT = "electricity_low_alert"
        private const val KEY_ELECTRICITY_LOW_THRESHOLD = "electricity_low_threshold"
        private const val KEY_LIVE_CAPSULE_ENABLED = "live_capsule_enabled"
        private const val KEY_LAST_BUSY_HUILIFE = "last_busy_huilife_devices"
        private const val KEY_LAST_UJING_FULL = "last_ujing_store_full"
        private const val KEY_CHAOXING_UNIQUE_ID = "chaoxing_unique_id"
        private const val KEY_CHAOXING_TASKS_AT = "chaoxing_tasks_at"
        private const val KEY_CHAOXING_TASKS_SEEDED = "chaoxing_tasks_seeded"
        private const val KEY_WEATHER_LOCATION = "weather_location"
        private const val KEY_HUILIFE_PHONE = "huilife_phone"
        private const val KEY_HUILIFE_SCANNED = "huilife_scanned_devices"
        private const val KEY_HUILIFE_DEVICE_NAMES = "huilife_device_names"
        private const val KEY_HUILIFE_DEVICE_DETAILS = "huilife_device_details"
        private const val KEY_HUILIFE_CUSTOM_NAMES = "huilife_custom_device_names"
        private const val KEY_NOTIFIED_PREFIX = "notified_"
    }
}
