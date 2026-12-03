package com.ecut.campuspocket.data.notifications

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.ecut.campuspocket.MainActivity
import com.ecut.campuspocket.R
import com.ecut.campuspocket.navigation.Routes
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentHashMap

/**
 * 课前 / 上课中倒计时 Live Update（Android 16 Promoted Ongoing 标准路径）管理器。
 *
 * 设计原则：
 * 1. 纯本地触发，无任何后端或厂商推送依赖。
 * 2. 严格走 Android 16 标准 `NotificationCompat` Promoted Ongoing + `ProgressStyle` 路径，
 *    不接入小米 `miui.focus.param` 或 vivo 原子岛等私有准入协议，也不硬编码厂商型号判断。
 * 3. 倒计时交由系统 Chronometer（`setUsesChronometer(true)` + `setChronometerCountDown(true)`）
 *    在通知栏/胶囊内本地自走，并内置最小更新节流间隔（默认 30s），同时配合 `setOnlyAlertOnce(true)`
 *    确保状态从「课前」切换为「上课中」时静默更新而不频繁弹窗打扰。
 */
object LiveUpdateManager {

    private const val TAG = "LiveUpdateManager"

    /** 同一通知 ID 的最小刷新间隔（毫秒），防止高频重建吞掉 PendingIntent 点击事件。 */
    internal const val DEFAULT_MIN_UPDATE_INTERVAL_MS = 30_000L

    private const val COLOR_TEAL = 0xFF0F766E.toInt()

    private val lastPostedAtMs = ConcurrentHashMap<Int, Long>()
    private val lastPostedPhase = ConcurrentHashMap<Int, CoursePhase>()

    @Volatile
    private var activeNotificationId: Int? = null

    private val _liveNotificationActive = MutableStateFlow(false)
    val liveNotificationActive: StateFlow<Boolean> = _liveNotificationActive.asStateFlow()

    enum class CoursePhase {
        UPCOMING,
        IN_PROGRESS
    }

    data class CourseLiveUpdateRequest(
        val uniqueKey: String,
        val courseName: String,
        val room: String,
        val startClock: String,
        val endClock: String = "",
        val startMillis: Long,
        val endMillis: Long = startMillis + 45 * 60_000L,
        val leadMinutes: Int = 30,
        val minutesLeft: Int,
        val isInClass: Boolean = false,
        val forceUpdate: Boolean = false
    )

    data class LiveUpdateSpec(
        val notificationId: Int,
        val phase: CoursePhase,
        val shortCriticalText: String,
        val contentTitle: String,
        val contentText: String,
        val subText: String,
        val countdownTargetMillis: Long,
        val progressPercent: Int,
        val timeoutAfterMs: Long
    )

    enum class PostOutcome {
        POSTED_PROMOTED,
        POSTED_FALLBACK,
        THROTTLED,
        PERMISSION_DENIED
    }

    /**
     * 发送或更新课前 / 上课中倒计时 Live Update 通知。
     */
    fun postCourseCountdown(
        context: Context,
        request: CourseLiveUpdateRequest,
        nowMillis: Long = System.currentTimeMillis()
    ): PostOutcome {
        if (!ReminderNotifier.canPostNotifications(context)) {
            _liveNotificationActive.value = false
            return PostOutcome.PERMISSION_DENIED
        }
        ReminderNotifier.ensureChannels(context)

        val spec = buildCourseSpec(request, nowMillis)
        val previousPhase = lastPostedPhase[spec.notificationId]
        val phaseChanged = previousPhase != null && previousPhase != spec.phase

        if (!request.forceUpdate && !phaseChanged && shouldThrottle(spec.notificationId, nowMillis)) {
            Log.d(TAG, "Skip high-frequency update for id=${spec.notificationId}")
            return PostOutcome.THROTTLED
        }

        // 若切换到新课程通知，先清理上一条实况通知，避免多条胶囊并存占位
        val prevId = activeNotificationId
        if (prevId != null && prevId != spec.notificationId) {
            NotificationManagerCompat.from(context).cancel(prevId)
            lastPostedAtMs.remove(prevId)
            lastPostedPhase.remove(prevId)
        }

        val builder = buildNotification(context, spec, nowMillis)
        val postedPromoted = Build.VERSION.SDK_INT >= 36 && canPostPromotedNotifications(context)

        runCatching {
            NotificationManagerCompat.from(context).notify(spec.notificationId, builder.build())
            lastPostedAtMs[spec.notificationId] = nowMillis
            lastPostedPhase[spec.notificationId] = spec.phase
            activeNotificationId = spec.notificationId
            _liveNotificationActive.value = true
        }.onFailure { err ->
            Log.w(TAG, "Failed to post live update notification", err)
        }

        return if (postedPromoted) PostOutcome.POSTED_PROMOTED else PostOutcome.POSTED_FALLBACK
    }

    /**
     * 主动结束并撤下指定课程的 Live Update 通知。
     */
    fun cancelCourseCountdown(context: Context, uniqueKey: String) {
        val id = stableNotificationId(uniqueKey)
        lastPostedAtMs.remove(id)
        lastPostedPhase.remove(id)
        if (activeNotificationId == id) {
            activeNotificationId = null
            _liveNotificationActive.value = false
        }
        NotificationManagerCompat.from(context).cancel(id)
    }

    /**
     * 当课程结束或当天无课时，清理当前正在展示的实况通知。
     */
    fun cancelActiveCourseCountdown(context: Context) {
        val id = activeNotificationId
        if (id != null) {
            NotificationManagerCompat.from(context).cancel(id)
            lastPostedAtMs.remove(id)
            lastPostedPhase.remove(id)
            activeNotificationId = null
        }
        _liveNotificationActive.value = false
    }

    /**
     * 查询当前设备是否支持并允许 Android 16 Promoted Notifications。
     */
    fun canPostPromotedNotifications(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < 36) return false
        val manager = context.getSystemService(NotificationManager::class.java) ?: return false
        return runCatching { manager.canPostPromotedNotifications() }.getOrDefault(false)
    }

    internal fun buildNotification(
        context: Context,
        spec: LiveUpdateSpec,
        nowMillis: Long
    ): NotificationCompat.Builder {
        val intent = Intent(context, MainActivity::class.java).apply {
            putExtra(MainActivity.EXTRA_OPEN_ROUTE, Routes.SCHEDULE)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            spec.notificationId,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(context, ReminderNotifier.CHANNEL_COURSE)
            .setSmallIcon(R.drawable.ic_launcher_frozen_monochrome)
            .setContentTitle(spec.contentTitle)
            .setContentText(spec.contentText)
            .setSubText(spec.subText)
            .setColor(COLOR_TEAL)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setGroup("campus_course")
            // Promoted Ongoing 硬性要求：ongoing=true 且不可被自动划掉
            .setOngoing(true)
            .setAutoCancel(false)
            // 确保状态从课前切为上课中时静默更新，不重复弹窗打扰用户
            .setOnlyAlertOnce(true)
            .setContentIntent(pendingIntent)
            .setTimeoutAfter(spec.timeoutAfterMs)
            // 标准 Android 16 Live Updates 字段
            .setRequestPromotedOngoing(true)
            .setShortCriticalText(spec.shortCriticalText)

        if (spec.countdownTargetMillis > nowMillis) {
            builder
                .setWhen(spec.countdownTargetMillis)
                .setShowWhen(true)
                .setUsesChronometer(true)
                .setChronometerCountDown(true)
        }

        // 按 Build.VERSION.SDK_INT 做样式兼容分支（不硬编码厂商）
        if (Build.VERSION.SDK_INT >= 36) {
            val progressStyle = NotificationCompat.ProgressStyle()
                .setStyledByProgress(true)
                .setProgress(spec.progressPercent)
                .setProgressSegments(
                    listOf(
                        NotificationCompat.ProgressStyle.Segment(100)
                            .setColor(COLOR_TEAL)
                    )
                )
            builder.setStyle(progressStyle)
        } else {
            builder.setStyle(
                NotificationCompat.BigTextStyle()
                    .setBigContentTitle(spec.contentTitle)
                    .bigText("${spec.contentText}\n${spec.subText}")
            )
            builder.setProgress(100, spec.progressPercent, false)
        }

        return builder
    }

    internal fun buildCourseSpec(
        request: CourseLiveUpdateRequest,
        nowMillis: Long = System.currentTimeMillis()
    ): LiveUpdateSpec {
        val cleanRoom = request.room.ifBlank { "教室待定" }
        val phase = if (request.isInClass) CoursePhase.IN_PROGRESS else CoursePhase.UPCOMING

        return if (phase == CoursePhase.IN_PROGRESS) {
            val totalClassMs = (request.endMillis - request.startMillis).coerceAtLeast(60_000L)
            val remainingMs = (request.endMillis - nowMillis).coerceAtLeast(0L)
            val minsToEnd = ((remainingMs + 59_999L) / 60_000L).toInt().coerceAtLeast(0)
            // 流体云未展开胶囊右侧宽度约 5~6 个汉字，优先放「余X分·短教室」确保时间与地点同时完整可见
            val shortText = buildCompactCapsuleText(
                minutes = minsToEnd,
                isInClass = true,
                room = request.room
            )
            val elapsedMs = (totalClassMs - remainingMs).coerceIn(0L, totalClassMs)
            val progressPercent = ((elapsedMs * 100f) / totalClassMs).toInt().coerceIn(5, 100)
            val endLabel = request.endClock.ifBlank { "本节结束" }

            LiveUpdateSpec(
                notificationId = stableNotificationId(request.uniqueKey),
                phase = phase,
                shortCriticalText = shortText,
                contentTitle = "正在上课 · ${request.courseName}（距下课 ${minsToEnd} 分）",
                contentText = "${request.courseName} · $cleanRoom",
                subText = "$endLabel 下课 · $cleanRoom",
                countdownTargetMillis = request.endMillis,
                progressPercent = progressPercent,
                timeoutAfterMs = remainingMs.coerceIn(60_000L, 4 * 60 * 60_000L)
            )
        } else {
            val cleanMinutes = request.minutesLeft.coerceAtLeast(0)
            // 流体云未展开胶囊右侧宽度约 5~6 个汉字，优先放「X分·短教室」确保不被截断
            val shortText = buildCompactCapsuleText(
                minutes = cleanMinutes,
                isInClass = false,
                room = request.room
            )
            val title = if (cleanMinutes <= 1) {
                "即将上课 · ${request.courseName}"
            } else {
                "距上课 ${cleanMinutes} 分钟 · ${request.courseName}"
            }
            val lead = request.leadMinutes.coerceAtLeast(1)
            val elapsed = (lead - cleanMinutes).coerceIn(0, lead)
            val progressPercent = ((elapsed * 100f) / lead).toInt().coerceIn(5, 100)
            val timeoutMs = ((request.startMillis - nowMillis).coerceAtLeast(0L) + 15 * 60_000L)
                .coerceIn(5 * 60_000L, 90 * 60_000L)

            LiveUpdateSpec(
                notificationId = stableNotificationId(request.uniqueKey),
                phase = phase,
                shortCriticalText = shortText,
                contentTitle = title,
                contentText = "${request.courseName} · $cleanRoom",
                subText = "${request.startClock} 开课 · $cleanRoom",
                countdownTargetMillis = request.startMillis,
                progressPercent = progressPercent,
                timeoutAfterMs = timeoutMs
            )
        }
    }

    private fun buildCompactCapsuleText(
        minutes: Int,
        isInClass: Boolean,
        room: String
    ): String {
        val compactRoom = room
            .replace("广兰校园", "")
            .replace("枫林校区", "")
            .replace("抚州校区", "")
            .replace("实验楼", "")
            .trim()
            .takeLast(6)

        val timePart = when {
            isInClass && minutes <= 1 -> "快下课"
            isInClass -> "余${minutes}分"
            minutes <= 1 -> "即将"
            else -> "${minutes}分"
        }

        return if (compactRoom.isNotBlank()) {
            "$timePart·$compactRoom".take(11)
        } else {
            when {
                isInClass && minutes <= 1 -> "即将下课"
                isInClass -> "距下课${minutes}分"
                minutes <= 1 -> "即将上课"
                else -> "距上课${minutes}分"
            }
        }
    }

    internal fun shouldThrottle(
        notificationId: Int,
        nowMillis: Long,
        minIntervalMs: Long = DEFAULT_MIN_UPDATE_INTERVAL_MS
    ): Boolean {
        val last = lastPostedAtMs[notificationId] ?: return false
        return (nowMillis - last) in 0 until minIntervalMs
    }

    internal fun recordPostForTest(notificationId: Int, timestampMs: Long) {
        lastPostedAtMs[notificationId] = timestampMs
    }

    internal fun resetThrottleForTest() {
        lastPostedAtMs.clear()
        lastPostedPhase.clear()
        activeNotificationId = null
        _liveNotificationActive.value = false
    }

    internal fun stableNotificationId(uniqueKey: String): Int =
        ("live_course|$uniqueKey").hashCode() and 0x7fffffff
}
