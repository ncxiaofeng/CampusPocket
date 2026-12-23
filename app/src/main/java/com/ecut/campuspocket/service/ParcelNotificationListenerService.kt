package com.ecut.campuspocket.service

import android.app.Notification
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import androidx.core.app.NotificationManagerCompat
import com.ecut.campuspocket.AppContainer
import com.ecut.campuspocket.data.notifications.ParcelLiveSync
import com.ecut.campuspocket.data.parcel.ParcelNotificationFilter
import com.ecut.campuspocket.data.parcel.ParcelRawSource
import com.ecut.campuspocket.data.parcel.ParcelRulesConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * 零 Root 快递取件通知抓码服务。
 *
 * 工作方式（**只读**）：
 * 1. 只监听 `ParcelNotificationFilter.PACKAGE_WHITELIST` 中的 App（菜鸟 / 淘宝 / 拼多多 /
 *    京东 / 抖音 / 唯品会 / 顺丰 / 丰巢 / 系统短信 / 微信服务通知）；
 * 2. 通知文本先过关键词闸门，再交给 [ParcelTextParser] 解析；非快递取件通知直接丢弃、不落盘；
 * 3. 命中后通过 [AppContainer.parcelRepository] 的三级去重合单入库，并刷新快递待取实况通知。
 *
 * 不读取通知里的验证码 / 银行信息，不申请无障碍权限，不修改或清除任何通知。
 */
class ParcelNotificationListenerService : NotificationListenerService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** 同一通知的重复更新去重：`notificationKey -> 首次处理时间`。 */
    private val recentKeys = ConcurrentHashMap<String, Long>()

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val source = sbn ?: return
        val packageName = source.packageName ?: return
        if (!ParcelNotificationFilter.isWhitelistedPackage(packageName)) return

        val extras = source.notification?.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty()
        val subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString().orEmpty()
        val combined = listOf(title, text, bigText, subText)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .joinToString("\n")
        if (combined.isBlank()) return
        if (!ParcelNotificationFilter.passesKeywordGate(combined)) return

        val now = System.currentTimeMillis()
        val dedupKey = "${source.key}|${combined.hashCode()}"
        if (!markSeen(dedupKey, now)) return

        scope.launch {
            runCatching {
                val context = applicationContext
                val rules = ParcelRulesConfig.load(
                    context,
                    AppContainer.parcelPreferences.rulesOverrideJson
                )
                if (!ParcelNotificationFilter.isCandidate(packageName, combined, rules)) return@launch
                val ingested = AppContainer.parcelRepository.ingestText(
                    rawText = combined,
                    source = ParcelRawSource.NOTIFICATION,
                    at = now
                )
                if (ingested.isNotEmpty()) {
                    ParcelLiveSync.refresh(context)
                }
            }.onFailure { err ->
                Log.w(TAG, "Failed to ingest parcel notification", err)
            }
        }
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        scope.launch {
            runCatching { ParcelLiveSync.refresh(applicationContext) }
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    /** 去重窗口内的同一通知只处理一次，避免通知进度刷新反复入库。 */
    private fun markSeen(key: String, now: Long): Boolean {
        if (recentKeys.size > MAX_KEYS) {
            recentKeys.entries.removeIf { now - it.value > DEDUP_WINDOW_MS }
        }
        val previous = recentKeys.put(key, now)
        return previous == null || now - previous > DEDUP_WINDOW_MS
    }

    companion object {
        private const val TAG = "ParcelNotificationListener"
        private const val DEDUP_WINDOW_MS = 10 * 60 * 1000L
        private const val MAX_KEYS = 200

        /** 是否已在系统「通知使用权」中授权本 App。 */
        fun isEnabled(context: Context): Boolean =
            runCatching {
                NotificationManagerCompat.getEnabledListenerPackages(context)
                    .contains(context.packageName)
            }.getOrDefault(false)

        /** 跳转系统「通知使用权」设置页的 Intent。 */
        fun settingsIntent(context: Context): Intent =
            Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
    }
}
