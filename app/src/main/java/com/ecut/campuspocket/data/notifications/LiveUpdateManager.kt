package com.ecut.campuspocket.data.notifications

import android.app.AlarmManager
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

    /** 课程实况通知分组，用于进程重启后按分组兜底清理僵尸胶囊。 */
    const val GROUP_COURSE_LIVE = "campus_course"

    /**
     * 进度条推进步长（5 分钟）。
     *
     * [NotificationCompat.ProgressStyle] 的百分比是构建通知时写死的静态值，系统只会自走 Chronometer
     * 倒计时、不会自行推进进度条；退后台后 `WorkManager` 被系统节流，静态进度条就会「冻住」。
     * 因此用免权限的 [AlarmManager.setAndAllowWhileIdle] 每 5 分钟重建一次通知，并在开课 / 下课
     * 边界各补一跳，既让进度条按 5 分钟粒度推进，又能准点撤下通知。
     */
    internal const val PROGRESS_STEP_MS = 5 * 60_000L

    /** 实况进度跳闹钟的固定 `PendingIntent` requestCode（单个课程倒计时同时只存在一条实况）。 */
    internal const val TICK_REQUEST_CODE = 20260706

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
        /**
         * 胶囊右侧短态文案。常规倒计时期间保持为 null，交由系统原生 Chronometer 自动跳秒；
         * 仅在剩余 <= 1 分钟时写入 4 字以内的临场文案（"即将上课" / "即将下课"）。
         */
        val shortCriticalText: String?,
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

        var posted = false
        runCatching {
            NotificationManagerCompat.from(context).notify(spec.notificationId, builder.build())
            lastPostedAtMs[spec.notificationId] = nowMillis
            lastPostedPhase[spec.notificationId] = spec.phase
            activeNotificationId = spec.notificationId
            _liveNotificationActive.value = true
            posted = true
        }.onFailure { err ->
            Log.w(TAG, "Failed to post live update notification", err)
        }

        // 通知真正发出后才链式预约下一跳进度推进，避免失败时留下空转闹钟
        if (posted) {
            scheduleNextProgressTick(context.applicationContext, request, nowMillis)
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
        // 手动关闭该课程实况后必须同步撤掉预约，避免悬空闹钟把通知又推回来
        cancelScheduledTick(context.applicationContext)
    }

    /**
     * 当课程结束、当天无课、或用户关闭实况开关时，清理当前正在展示的实况通知。
     *
     * 除内存中的 [activeNotificationId] 外，还会通过系统 [NotificationManager.getActiveNotifications]
     * 兜底扫描同分组中仍存活（ongoing）的通知并逐一撤下。这样即使 App 进程已被系统回收重建、
     * 内存态丢失，也不会残留无人回收的僵尸胶囊。
     */
    fun cancelActiveCourseCountdown(context: Context) {
        // 先撤预约，防止取消过程中闹钟回调又把通知重新发出来
        cancelScheduledTick(context.applicationContext)

        val id = activeNotificationId
        if (id != null) {
            NotificationManagerCompat.from(context).cancel(id)
            lastPostedAtMs.remove(id)
            lastPostedPhase.remove(id)
            activeNotificationId = null
        }

        // 进程重启后 activeNotificationId 已丢失，需按分组兜底清理残留的 ongoing 通知
        runCatching {
            val manager = context.getSystemService(NotificationManager::class.java)
            manager?.activeNotifications
                ?.filter { it.notification?.group == GROUP_COURSE_LIVE && it.isOngoing }
                ?.forEach { status ->
                    val staleId = status.id
                    NotificationManagerCompat.from(context).cancel(staleId)
                    lastPostedAtMs.remove(staleId)
                    lastPostedPhase.remove(staleId)
                }
        }.onFailure { err ->
            Log.w(TAG, "Failed to sweep stale live update notifications", err)
        }

        _liveNotificationActive.value = false
    }

    /**
     * 计算下一次进度推进闹钟的触发时刻；返回 `null` 表示无需（或不应）再预约。
     *
     * 规则：
     * - 取下一阶段边界：课前为 [startMillis]（开课准点切换），上课中为 [endMillis]（下课准点撤下）；
     * - 边界已经到达 / 越过时返回 `null`，交由调用方直接收尾；
     * - 否则在「常规 5 分钟步进」与「下一阶段边界后 1 秒」之间取更早者，
     *   保证开课、下课两个时间点都能准点触发一次刷新，而不是被 5 分钟步进拖到边界之后。
     */
    internal fun computeNextProgressTickTriggerAt(
        startMillis: Long,
        endMillis: Long,
        nowMillis: Long,
        stepMs: Long = PROGRESS_STEP_MS
    ): Long? {
        val nextBoundary = if (nowMillis < startMillis) startMillis else endMillis
        if (nextBoundary <= nowMillis) return null
        // +1_000L：略过边界本身，确保边界时刻拿到的已是切换后的新阶段
        return minOf(nowMillis + stepMs, nextBoundary + 1_000L)
    }

    /**
     * 预约下一跳进度推进（免权限、免前台服务、免 `SCHEDULE_EXACT_ALARM`）。
     *
     * 使用 [AlarmManager.setAndAllowWhileIdle] 而非精确闹钟接口：精度足以支撑 5 分钟粒度的进度条推进，
     * 且在 Doze 下仍会唤醒一次，无需任何特殊权限。
     */
    internal fun scheduleNextProgressTick(
        context: Context,
        request: CourseLiveUpdateRequest,
        nowMillis: Long
    ) {
        val triggerAt = computeNextProgressTickTriggerAt(
            startMillis = request.startMillis,
            endMillis = request.endMillis,
            nowMillis = nowMillis
        )
        if (triggerAt == null) {
            cancelScheduledTick(context)
            return
        }

        runCatching {
            val alarmManager = context.getSystemService(AlarmManager::class.java)
            if (alarmManager == null) {
                Log.w(TAG, "AlarmManager unavailable, skip live update progress tick")
                return@runCatching
            }
            val pendingIntent = buildTickPendingIntent(
                context,
                PendingIntent.FLAG_UPDATE_CURRENT,
                request
            ) ?: return@runCatching
            alarmManager.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                triggerAt,
                pendingIntent
            )
        }.onFailure { err ->
            // 部分厂商 ROM 会在后台限制闹钟；预约失败只降级为「进度条停在上一次快照」，不影响倒计时
            Log.w(TAG, "Failed to schedule live update progress tick", err)
        }
    }

    /** 撤掉尚未触发的进度推进闹钟，确保手动关闭或课程结束后不留悬空闹钟。 */
    internal fun cancelScheduledTick(context: Context) {
        runCatching {
            val alarmManager = context.getSystemService(AlarmManager::class.java)
            if (alarmManager == null) {
                Log.w(TAG, "AlarmManager unavailable, skip cancel live update progress tick")
                return@runCatching
            }
            val existing = buildTickPendingIntent(context, PendingIntent.FLAG_NO_CREATE)
                ?: return@runCatching
            alarmManager.cancel(existing)
            existing.cancel()
        }.onFailure { err ->
            Log.w(TAG, "Failed to cancel live update progress tick", err)
        }
    }

    /**
     * 构建进度推进闹钟的 [PendingIntent]。
     *
     * 固定 [TICK_REQUEST_CODE] 保证同一时刻只有一条课程实况的闹钟存在；
     * 显式 `setPackage` 让 Android 12+ 的隐式广播限制下仍能精确投递到本应用的接收器。
     * 课程快照通过 extras 随 `PendingIntent` 一起携带，接收器冷启动时无需再查数据库。
     * 传 `null` 的 [request] 搭配 [PendingIntent.FLAG_NO_CREATE] 即为纯取消场景：
     * 此时若不存在已注册的 `PendingIntent` 会返回 `null`。
     *
     * 注意：`PendingIntent` 的身份匹配不包含 extras，因此取消用的 intent 只保留
     * action + component 即可命中同一个 `PendingIntent`。
     */
    private fun buildTickPendingIntent(
        context: Context,
        flags: Int,
        request: CourseLiveUpdateRequest? = null
    ): PendingIntent? {
        val intent = Intent(context, LiveUpdateTickReceiver::class.java).apply {
            action = LiveUpdateTickReceiver.ACTION_PROGRESS_TICK
            setPackage(context.packageName)
            if (request != null) {
                putExtra(LiveUpdateTickReceiver.EXTRA_UNIQUE_KEY, request.uniqueKey)
                putExtra(LiveUpdateTickReceiver.EXTRA_COURSE_NAME, request.courseName)
                putExtra(LiveUpdateTickReceiver.EXTRA_ROOM, request.room)
                putExtra(LiveUpdateTickReceiver.EXTRA_START_CLOCK, request.startClock)
                putExtra(LiveUpdateTickReceiver.EXTRA_END_CLOCK, request.endClock)
                putExtra(LiveUpdateTickReceiver.EXTRA_START_MILLIS, request.startMillis)
                putExtra(LiveUpdateTickReceiver.EXTRA_END_MILLIS, request.endMillis)
                putExtra(LiveUpdateTickReceiver.EXTRA_LEAD_MINUTES, request.leadMinutes)
            }
        }
        return PendingIntent.getBroadcast(
            context,
            TICK_REQUEST_CODE,
            intent,
            flags or PendingIntent.FLAG_IMMUTABLE
        )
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
            .setGroup(GROUP_COURSE_LIVE)
            // Promoted Ongoing 硬性要求：ongoing=true 且不可被自动划掉
            .setOngoing(true)
            .setAutoCancel(false)
            // 确保状态从课前切为上课中时静默更新，不重复弹窗打扰用户
            .setOnlyAlertOnce(true)
            .setContentIntent(pendingIntent)
            .setTimeoutAfter(spec.timeoutAfterMs)
            // 标准 Android 16 Live Updates 字段
            .setRequestPromotedOngoing(true)

        // 仅临场时刻写入短态文案；常规倒计时留空，交给系统 Chronometer 自动跳秒避免静态分钟数冻结
        val shortText = spec.shortCriticalText
        if (!shortText.isNullOrBlank()) {
            builder.setShortCriticalText(shortText)
        }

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
            val elapsedMs = (totalClassMs - remainingMs).coerceIn(0L, totalClassMs)
            val progressPercent = ((elapsedMs * 100f) / totalClassMs).toInt().coerceIn(5, 100)
            val endLabel = request.endClock.ifBlank { "本节结束" }
            // 仅在最后 1 分钟内给出 4 字临场文案，其余时间交给系统 Chronometer 跳秒
            val shortText = if (remainingMs <= 60_000L) "即将下课" else null

            LiveUpdateSpec(
                notificationId = stableNotificationId(request.uniqueKey),
                phase = phase,
                shortCriticalText = shortText,
                contentTitle = "正在上课 · ${request.courseName}",
                contentText = "${request.courseName} · $cleanRoom",
                subText = "$endLabel 下课 · $cleanRoom",
                countdownTargetMillis = request.endMillis,
                progressPercent = progressPercent,
                timeoutAfterMs = remainingMs.coerceIn(60_000L, 4 * 60 * 60_000L)
            )
        } else {
            val cleanMinutes = request.minutesLeft.coerceAtLeast(0)
            val remainsNext = (request.startMillis - nowMillis).coerceAtLeast(0L)
            // 同上：常规课前倒计时留空短态，仅在 <= 1 分钟时写「即将上课」
            val shortText = if (cleanMinutes <= 1 || remainsNext <= 60_000L) "即将上课" else null
            val lead = request.leadMinutes.coerceAtLeast(1)
            val elapsed = (lead - cleanMinutes).coerceIn(0, lead)
            val progressPercent = ((elapsed * 100f) / lead).toInt().coerceIn(5, 100)
            val timeoutMs = (remainsNext + 15 * 60_000L)
                .coerceIn(5 * 60_000L, 90 * 60_000L)

            LiveUpdateSpec(
                notificationId = stableNotificationId(request.uniqueKey),
                phase = phase,
                shortCriticalText = shortText,
                contentTitle = "即将上课 · ${request.courseName}",
                contentText = "${request.courseName} · $cleanRoom",
                subText = "${request.startClock} 开课 · $cleanRoom",
                countdownTargetMillis = request.startMillis,
                progressPercent = progressPercent,
                timeoutAfterMs = timeoutMs
            )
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
