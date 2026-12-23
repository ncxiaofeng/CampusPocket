package com.ecut.campuspocket.data

import android.content.Context
import com.ecut.campuspocket.network.SessionRecoverySettings
import com.ecut.campuspocket.ui.liquid.LiquidGlassQuality
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.UUID

/**
 * 常用洗衣房「上一次成功拉取」的轻量快照。
 *
 * 只保留 4×1 宿舍看板需要的四个标量：楼栋名、空闲台数、总台数、写入时间。
 * 刻意不缓存设备明细 / 洗护程序：那些数据体积大、易过期，且桌面小组件根本不展示。
 *
 * @property storeName 洗衣房（楼栋）名称，可能为空串（接口没给名字时）。
 * @property idleCount 空闲设备台数（含所有设备类型之和）。
 * @property totalCount 设备总台数；0 表示接口没给，此时不该展示「满载」。
 * @property updatedAt 快照写入时间戳（毫秒）；0 表示从未同步过。
 */
data class LaundryCacheSnapshot(
    val storeName: String,
    val idleCount: Int,
    val totalCount: Int,
    val updatedAt: Long
)

/**
 * 轻量本地设置与提醒去重记录。
 *
 * 凭据/密码不放在这里：会话 Cookie 在 SQLCipher 库里，密码在 [CredentialVault]。
 */
class AppPreferences(context: Context) : SessionRecoverySettings {

    private val prefs = context.applicationContext
        .getSharedPreferences("campus_pocket_prefs", Context.MODE_PRIVATE)

    /**
     * 液态玻璃画质的响应式镜像。
     *
     * SharedPreferences 本身不支持订阅；设置页写入 [liquidGlassQuality] 时同步更新这个
     * [MutableStateFlow]，根布局订阅 [liquidGlassQualityFlow] 即可做到「切换即生效」，
     * 持久化仍由 SharedPreferences 负责（重启后从磁盘读回）。
     */
    private val liquidGlassQualityState = MutableStateFlow(readLiquidGlassQuality())

    /**
     * 节日限定主题（圣诞 / 农历新年）的响应式镜像。
     *
     * 默认开启；关闭时根布局会立刻撤回节日配色与背景装饰，恢复常规液态玻璃主题。
     * 只在特定日期窗口内生效，其余日期即便开关为 true 也始终是常规主题。
     */
    private val seasonalThemeEnabledState = MutableStateFlow(readSeasonalThemeEnabled())

    private fun readSeasonalThemeEnabled(): Boolean =
        prefs.getBoolean(KEY_SEASONAL_THEME_ENABLED, true)

    var seasonalThemeEnabled: Boolean
        get() = readSeasonalThemeEnabled()
        set(value) {
            prefs.edit().putBoolean(KEY_SEASONAL_THEME_ENABLED, value).apply()
            seasonalThemeEnabledState.value = value
        }

    /** [seasonalThemeEnabled] 的只读响应式流：设置页 / 问候卡菜单切换后立即发射。 */
    val seasonalThemeEnabledFlow: StateFlow<Boolean> = seasonalThemeEnabledState

    /**
     * 液态玻璃画质档位：强 / 均衡 / 精简（默认 [LiquidGlassQuality.BALANCED]）。
     *
     * 未知 / 空 / 损坏的落盘值一律回退 [LiquidGlassQuality.BALANCED]（v3 默认档位：
     * 单层 14dp Haze 真实磨砂 + 关闭 AGSL 折射），绝不会因为设置项损坏把整个玻璃
     * 渲染链路卡死或把默认画质意外拉回实验性折射。
     */
    var liquidGlassQuality: LiquidGlassQuality
        get() = LiquidGlassQuality.fromStorageKey(
            prefs.getString(KEY_LIQUID_GLASS_QUALITY, null)
        )
        set(value) {
            val storedKey = value.storageKey
            if (prefs.getString(KEY_LIQUID_GLASS_QUALITY, null) != storedKey) {
                prefs.edit().putString(KEY_LIQUID_GLASS_QUALITY, storedKey).apply()
            }
            liquidGlassQualityState.value = value
        }

    /** [liquidGlassQuality] 的只读响应式流：切换档位立刻发射，供根布局下发 CompositionLocal。 */
    val liquidGlassQualityFlow: StateFlow<LiquidGlassQuality> = liquidGlassQualityState

    private fun readLiquidGlassQuality(): LiquidGlassQuality =
        LiquidGlassQuality.fromStorageKey(
            prefs.getString(KEY_LIQUID_GLASS_QUALITY, null)
        )

    /** 启动后自动检查更新，默认开启。 */
    var autoCheckUpdates: Boolean
        get() = prefs.getBoolean(KEY_AUTO_CHECK_UPDATES, true)
        set(value) = prefs.edit().putBoolean(KEY_AUTO_CHECK_UPDATES, value).apply()

    /** 是否启用「加密保存账号密码 + 会话失效时自动登录」。默认关闭。 */
    override var autoLoginEnabled: Boolean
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

    /** 教务「新成绩出分」主动提醒开关（默认开）。 */
    var gradeReminders: Boolean
        get() = prefs.getBoolean(KEY_GRADE_REMINDERS, true)
        set(value) = prefs.edit().putBoolean(KEY_GRADE_REMINDERS, value).apply()

    /**
     * 上次静默检查成绩的时间戳（毫秒），用于 2 小时冷却。
     *
     * 冷却的意义：出分高峰往往集中在期末两三天，15 分钟一轮巡检若每次都打教务接口，
     * 既浪费流量也容易被教务限流 / 触发风控。
     */
    var gradeCheckLastAt: Long
        get() = prefs.getLong(KEY_GRADE_CHECK_LAST_AT, 0L)
        set(value) = prefs.edit().putLong(KEY_GRADE_CHECK_LAST_AT, value).apply()

    /**
     * 是否已经为出分提醒建立过「存量基线」。
     *
     * 首次开启提醒（或老用户升级到本版本）时本机可能已缓存一整个学期的成绩；
     * 若不先登记基线，第一次巡检会把十几门旧成绩全部当成「新出分」弹一遍。
     */
    var gradeAlertsSeeded: Boolean
        get() = prefs.getBoolean(KEY_GRADE_ALERTS_SEEDED, false)
        set(value) = prefs.edit().putBoolean(KEY_GRADE_ALERTS_SEEDED, value).apply()

    /** 宿舍电费预警阈值（元，默认 20 元）。 */
    var electricityLowThresholdYuan: Float
        get() = prefs.getFloat(KEY_ELECTRICITY_LOW_THRESHOLD, 20f).coerceIn(1f, 200f)
        set(value) = prefs.edit().putFloat(KEY_ELECTRICITY_LOW_THRESHOLD, value.coerceIn(1f, 200f)).apply()

    /**
     * 首页是否显示「校园跑进度卡」（默认开）。
     *
     * 关闭时首页必须**完全不占空间**：不渲染空卡片，也不补一个占位 Spacer。
     * 开关本身的口径放在「更多 → 通知与实况胶囊」设置面板里，随时可重新打开。
     */
    var campusRunCardEnabled: Boolean
        get() = prefs.getBoolean(KEY_CAMPUS_RUN_CARD_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_CAMPUS_RUN_CARD_ENABLED, value).apply()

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

    /**
     * U净洗衣订单「首次观测到的最大总时长」轻缓存（`orderId -> 秒`）。
     *
     * ## 为什么需要它
     *
     * U净 接口只给 `remainSeconds` / 预计结束时间，**不给**总时长。而实况胶囊的进度条需要
     * `(now - start) / (end - start)`：没有总长就只能每轮现推 `start = now`，进度永远为 0；
     * 若用「当前剩余秒数」反推 `start = finish - remain`，后端剩余秒数的取整抖动、
     * 两次轮询之间的时间漂移都会让推算起点往返跳动，进度条会**看得见地往回退**。
     *
     * 因此这里按 `orderId` 记录「历次观测到的最大剩余秒数」作为该单的总时长下界：
     * - 第一次观测到某单时，当前剩余秒数就是最接近真实总时长的值（订单刚开始时最大）；
     * - 后续轮询剩余只会变小，取 `max(旧值, 新观测)` 保证总时长只增不减 →
     *   `start = finish - total` 只会往前移 → 进度**单调递增不回退**。
     *
     * 缓存上限 [LAUNDRY_TOTAL_CACHE_MAX] 条，超出时按插入顺序淘汰最旧的键，
     * 避免 SharedPreferences 随订单数无限增长。订单在完成态提醒后可由调用方经
     * [forgetLaundryTotalSeconds] 清理。
     */
    @Synchronized
    fun observeLaundryTotalSeconds(orderId: Long, observedTotalSeconds: Int): Int {
        if (orderId <= 0L) return observedTotalSeconds.coerceAtLeast(0)
        val key = orderId.toString()
        val current = readLaundryTotalMap()
        val previous = current[key] ?: 0
        // 只增不减：保证 startMillis 只往前移，进度条严格单调
        val merged = maxOf(previous, observedTotalSeconds.coerceAtLeast(0))
        if (merged == previous && key in current) return merged
        if (merged <= 0) {
            // 观测不到任何有效剩余时间：不写入，避免缓存里塞进无意义的 0
            if (key in current) {
                val cleaned = LinkedHashMap(current).apply { remove(key) }
                writeLaundryTotalMap(cleaned)
            }
            return 0
        }
        val updated = LinkedHashMap(current)
        // 先删再放：让该 orderId 成为「最近使用」，淘汰时优先清掉更久没碰的单
        updated.remove(key)
        updated[key] = merged
        while (updated.size > LAUNDRY_TOTAL_CACHE_MAX) {
            val oldest = updated.keys.firstOrNull() ?: break
            updated.remove(oldest)
        }
        writeLaundryTotalMap(updated)
        return merged
    }

    /** 订单结束 / 会话失效时清理该单缓存，避免不同用户复用同一 orderId 时串味。 */
    @Synchronized
    fun forgetLaundryTotalSeconds(orderId: Long) {
        if (orderId <= 0L) return
        val current = readLaundryTotalMap()
        if (orderId.toString() !in current) return
        val updated = LinkedHashMap(current)
        updated.remove(orderId.toString())
        writeLaundryTotalMap(updated)
    }

    /** 清空整份洗衣总时长缓存（退出登录 / 切换账号时调用）。 */
    @Synchronized
    fun clearLaundryTotalSeconds() {
        prefs.edit().remove(KEY_LAUNDRY_TOTAL_SECONDS).apply()
    }

    private fun readLaundryTotalMap(): Map<String, Int> {
        val raw = prefs.getString(KEY_LAUNDRY_TOTAL_SECONDS, null).orEmpty()
        if (raw.isBlank()) return emptyMap()
        return runCatching {
            val json = org.json.JSONObject(raw)
            buildMap {
                val keys = json.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = json.optInt(k, 0)
                    if (k.isNotBlank() && v > 0) put(k, v)
                }
            }
        }.getOrDefault(emptyMap())
    }

    private fun writeLaundryTotalMap(map: Map<String, Int>) {
        val json = org.json.JSONObject()
        map.forEach { (k, v) ->
            if (k.isNotBlank() && v > 0) json.put(k, v)
        }
        prefs.edit().putString(KEY_LAUNDRY_TOTAL_SECONDS, json.toString()).apply()
    }

    /**
     * 最近一次「常用洗衣房」快照，供 4×1 宿舍看板小组件**纯本地秒渲染**。
     *
     * ## 为什么必须缓存而不是让小组件去查
     *
     * 小组件的 `onUpdate` 只给很短的时间窗（`goAsync` 也有上限），而查常用洗衣房要先
     * `historyOrders` 反查楼栋、再打一次 `storeInfo`，在没有会话 / 校园网不通时
     * 会直接超时。把「上一次成功拿到的空闲台数」留在 SharedPreferences 里，
     * 桌面就能像本地面板一样立刻出内容，网络失败也不影响观感。
     *
     * 三字段分开存而不是塞一个 JSON：读写都是标量，跨版本向前兼容最省事
     * （新增字段不会让旧数据解析失败）。
     */
    var laundrySnapshotStoreName: String
        get() = prefs.getString(KEY_LAUNDRY_SNAPSHOT_STORE, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_LAUNDRY_SNAPSHOT_STORE, value.trim()).apply()

    var laundrySnapshotIdleCount: Int
        get() = prefs.getInt(KEY_LAUNDRY_SNAPSHOT_IDLE, 0).coerceAtLeast(0)
        set(value) = prefs.edit().putInt(KEY_LAUNDRY_SNAPSHOT_IDLE, value.coerceAtLeast(0)).apply()

    var laundrySnapshotTotalCount: Int
        get() = prefs.getInt(KEY_LAUNDRY_SNAPSHOT_TOTAL, 0).coerceAtLeast(0)
        set(value) = prefs.edit().putInt(KEY_LAUNDRY_SNAPSHOT_TOTAL, value.coerceAtLeast(0)).apply()

    /** 快照写入时间戳（毫秒）；0 表示从未同步过。 */
    var laundrySnapshotUpdatedAt: Long
        get() = prefs.getLong(KEY_LAUNDRY_SNAPSHOT_UPDATED_AT, 0L)
        set(value) = prefs.edit().putLong(KEY_LAUNDRY_SNAPSHOT_UPDATED_AT, value).apply()

    /**
     * 读取洗衣房快照。从未同步过时返回 `null`，交由调用方展示「洗衣房未同步」，
     * 而不是渲染成「0 台空闲 / 满载」这种会误导用户的结论。
     */
    fun readLaundrySnapshot(): LaundryCacheSnapshot? {
        val updatedAt = laundrySnapshotUpdatedAt
        if (updatedAt <= 0L) return null
        return LaundryCacheSnapshot(
            storeName = laundrySnapshotStoreName,
            idleCount = laundrySnapshotIdleCount,
            totalCount = laundrySnapshotTotalCount,
            updatedAt = updatedAt
        )
    }

    /**
     * 写入洗衣房快照；重复写入同一份数据时跳过（避免每次巡检都触发一次磁盘写）。
     */
    @Synchronized
    fun saveLaundrySnapshot(
        storeName: String,
        idleCount: Int,
        totalCount: Int,
        updatedAt: Long = System.currentTimeMillis()
    ) {
        val cleanName = storeName.trim()
        val idle = idleCount.coerceAtLeast(0)
        val total = totalCount.coerceAtLeast(0)
        val previous = readLaundrySnapshot()
        if (previous != null &&
            previous.storeName == cleanName &&
            previous.idleCount == idle &&
            previous.totalCount == total
        ) {
            // 内容没变时不刷新 updatedAt：小组件据此能看出「这份快照确实是旧的」，
            // 但也不会因为读取到相同数值就误以为刚刚联网成功过。
            return
        }
        prefs.edit()
            .putString(KEY_LAUNDRY_SNAPSHOT_STORE, cleanName)
            .putInt(KEY_LAUNDRY_SNAPSHOT_IDLE, idle)
            .putInt(KEY_LAUNDRY_SNAPSHOT_TOTAL, total)
            .putLong(KEY_LAUNDRY_SNAPSHOT_UPDATED_AT, updatedAt)
            .apply()
    }

    /** 退出登录 / 切换账号时清空非本人的洗衣房快照。 */
    @Synchronized
    fun clearLaundrySnapshot() {
        prefs.edit()
            .remove(KEY_LAUNDRY_SNAPSHOT_STORE)
            .remove(KEY_LAUNDRY_SNAPSHOT_IDLE)
            .remove(KEY_LAUNDRY_SNAPSHOT_TOTAL)
            .remove(KEY_LAUNDRY_SNAPSHOT_UPDATED_AT)
            .apply()
    }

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
    override var autoLoginBlockedUntil: Long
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

    /**
     * 读取某个桶里已登记的条目集合。
     *
     * 出分提醒需要一次性把整个桶读出来交给 [com.ecut.campuspocket.data.grades.GradeAlertDiff]
     * 做去重判断，而不是对每条成绩逐个 `markNotified` 试探 —— 后者的副作用是
     * 「试探即登记」，会把本轮注定不推送的成绩也一起写进已通知集合。
     */
    @Synchronized
    fun notifiedKeys(bucket: String): Set<String> =
        prefs.getStringSet("$KEY_NOTIFIED_PREFIX$bucket", emptySet()).orEmpty().toSet()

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
        private const val KEY_GRADE_REMINDERS = "grade_reminders"
        private const val KEY_GRADE_CHECK_LAST_AT = "grade_check_last_at"
        private const val KEY_GRADE_ALERTS_SEEDED = "grade_alerts_seeded"
        private const val KEY_LIVE_CAPSULE_ENABLED = "live_capsule_enabled"
        private const val KEY_LIQUID_GLASS_QUALITY = "liquid_glass_quality"
        private const val KEY_SEASONAL_THEME_ENABLED = "seasonal_theme_enabled"
        private const val KEY_CAMPUS_RUN_CARD_ENABLED = "campus_run_card_enabled"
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

        /** 4×1 宿舍看板小组件的常用洗衣房快照（分散的标量键，便于向前兼容）。 */
        private const val KEY_LAUNDRY_SNAPSHOT_STORE = "laundry_snapshot_store_name"
        private const val KEY_LAUNDRY_SNAPSHOT_IDLE = "laundry_snapshot_idle_count"
        private const val KEY_LAUNDRY_SNAPSHOT_TOTAL = "laundry_snapshot_total_count"
        private const val KEY_LAUNDRY_SNAPSHOT_UPDATED_AT = "laundry_snapshot_updated_at"

        /** U净洗衣订单「首次观测到的最大总时长」轻缓存键（`orderId -> 秒` 的 JSON）。 */
        private const val KEY_LAUNDRY_TOTAL_SECONDS = "ujing_laundry_total_seconds"

        /**
         * 洗衣总时长缓存条目上限。
         *
         * 单次洗衣通常只有 1–2 笔进行中订单，这里留 16 条足以覆盖「登录后连续洗了几次」
         * 的窗口，同时保证 SharedPreferences 里的 JSON 永远很小、读取开销可忽略。
         */
        private const val LAUNDRY_TOTAL_CACHE_MAX = 16
    }
}
