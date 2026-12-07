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
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.ConcurrentHashMap

/**
 * 课前 / 上课中倒计时 Live Update（Android 16 Promoted Ongoing 标准路径）管理器。
 *
 * 设计原则：
 * 1. 纯本地触发，无任何后端或厂商推送依赖。
 * 2. 严格走 Android 16 标准 `NotificationCompat` Promoted Ongoing + `ProgressStyle` 路径，
 *    不接入厂商私有准入协议，也不硬编码厂商型号判断。
 * 3. 倒计时交由系统 Chronometer（`setUsesChronometer(true)` + `setChronometerCountDown(true)`）
 *    在通知栏/胶囊内本地自走；**进度条**由 [scheduleNextProgressTick] 的 60 秒链式闹钟
 *    重算并覆盖 `notify()`，保证退后台 / 锁屏后仍按分钟推进。
 */
object LiveUpdateManager {

    private const val TAG = "LiveUpdateManager"

    /** 同一通知 ID 的最小刷新间隔（毫秒），防止高频重建吞掉 PendingIntent 点击事件。 */
    internal const val DEFAULT_MIN_UPDATE_INTERVAL_MS = 30_000L

    /** 课程实况通知分组，用于进程重启后按分组兜底清理僵尸胶囊。 */
    const val GROUP_COURSE_LIVE = "campus_course"

    /**
     * 进度条重推周期（60 秒）。
     *
     * [NotificationCompat.ProgressStyle] 的百分比是构建通知时写死的静态快照，系统只会自走
     * Chronometer 倒计时、**不会**自行推进进度条。而退后台后 `CoroutineScope.delay()` 会被冻结，
     * `WorkManager` 最小周期 15 分钟且同样被节流，两者都无法维持分钟级推进。
     *
     * 因此这里用 `AlarmManager` 链式单次闹钟每 60 秒拉起一次 [LiveUpdateTickReceiver]，
     * 按真实墙钟重算进度并以**同一个 notificationId** 覆盖 `notify()`：
     * - 有精确闹钟能力时走 [AlarmManager.setExactAndAllowWhileIdle]（系统对 allow-while-idle
     *   精确闹钟的配额正好是每分钟一次，与 60s 周期自然吻合）；
     * - 无精确闹钟权限时平滑降级为 [AlarmManager.setAndAllowWhileIdle]（免权限；
     *   Doze 下可能被合并延迟，但每次都按真实 `nowMillis` 重算，绝不累积漂移）。
     *
     * 刻意不做每秒刷新：既会被系统限流折叠，也无必要——胶囊右侧秒数由原生 Chronometer 自走。
     */
    internal const val PROGRESS_TICK_INTERVAL_MS = 60_000L

    /**
     * `ProgressStyle` 的进度总长基准。
     *
     * 关键约束：[NotificationCompat.ProgressStyle.setProgress] 的单位必须与
     * `Segment` 长度之和（即 `getProgressMax()`）完全一致。这里 `Segment(PROGRESS_SEGMENT_MAX)`
     * 与 `setProgress(0..PROGRESS_SEGMENT_MAX)` 严格对齐；
     * 绝不能把 `0f..1f` 的浮点比例直接 `toInt()`（会恒为 0，进度条永不前进）。
     */
    internal const val PROGRESS_SEGMENT_MAX = 100

    /** 实况进度跳闹钟的固定 `PendingIntent` requestCode（单个课程倒计时同时只存在一条实况）。 */
    internal const val TICK_REQUEST_CODE = 20260706

    private const val COLOR_TEAL = 0xFF0F766E.toInt()

    private val lastPostedAtMs = ConcurrentHashMap<Int, Long>()
    private val lastPostedPhase = ConcurrentHashMap<Int, CoursePhase>()

    private val clockFormatter: DateTimeFormatter =
        DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault())

    @Volatile
    private var activeNotificationId: Int? = null

    private val _liveNotificationActive = MutableStateFlow(false)
    val liveNotificationActive: StateFlow<Boolean> = _liveNotificationActive.asStateFlow()

    enum class CoursePhase {
        UPCOMING,
        IN_PROGRESS
    }

    /**
     * 闹钟回调时的阶段判定结果（纯函数输出，便于单元测试覆盖调度状态与收尾决策）。
     */
    enum class TickDecision {
        /** 课程提醒 / 实况开关被关闭：应撤下通知并终止后续预约。 */
        DISABLED,

        /** 时间快照非法（缺 key、`endMillis <= startMillis` 等）：不得除零、应直接收尾。 */
        INVALID,

        /** 已到 / 已过下课时间：应撤下通知并终止后续预约。 */
        COURSE_FINISHED,

        /** 还没开课：继续按分钟推进课前进度条。 */
        UPCOMING,

        /** 正在上课：继续按分钟推进课中进度条。 */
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
        /** 倒计时终点：上课中为**下课**时间，课前为**开课**时间，两者都必须指向未来。 */
        val countdownTargetMillis: Long,
        /** 已写好的进度值，取值域 `0..[PROGRESS_SEGMENT_MAX]`，与 Segment 总长严格一致。 */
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
        var nextTriggerAt: Long? = null
        if (posted) {
            nextTriggerAt = scheduleNextProgressTick(context.applicationContext, request, nowMillis)
        }

        // 每次刷新都打印结构化日志，真机可用 adb logcat -s LiveUpdateManager 快速核验
        Log.i(
            TAG,
            "liveUpdateRefresh courseName=${request.courseName} progress=${spec.progressPercent} " +
                "segmentMax=$PROGRESS_SEGMENT_MAX phase=${spec.phase} " +
                "nextTriggerTime=${formatClock(nextTriggerAt)} " +
                "countdownTarget=${formatClock(spec.countdownTargetMillis)} " +
                "id=${spec.notificationId} posted=$posted promoted=$postedPromoted " +
                "now=${formatClock(nowMillis)}"
        )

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
     * 计算课程进度（0..[segmentMax]），严格对齐 `ProgressStyle` 的 `Segment` 总长。
     *
     * 边界约定（全部为纯函数，可直接单测）：
     * - `endMillis <= startMillis`（非法区间）→ 0，**绝不做除法**，避免除零异常；
     * - 开课前（`now <= startMillis`）→ 0；
     * - 下课后（`now >= endMillis`）→ [segmentMax]（不溢出、不超过总长）；
     * - 课中 → `(now - start) * segmentMax / (end - start)`，整型运算，杜绝浮点 `toInt()` 归零。
     */
    fun computeCourseProgress(
        startMillis: Long,
        endMillis: Long,
        nowMillis: Long,
        segmentMax: Int = PROGRESS_SEGMENT_MAX
    ): Int {
        if (segmentMax <= 0) return 0
        // 非法区间（含 endMillis == startMillis 的除零风险）：直接返回 0，不做任何除法
        if (endMillis <= startMillis) return 0
        if (nowMillis <= startMillis) return 0
        if (nowMillis >= endMillis) return segmentMax
        val elapsedMs = nowMillis - startMillis
        val totalMs = endMillis - startMillis
        return ((elapsedMs * segmentMax) / totalMs).toInt().coerceIn(0, segmentMax)
    }

    /**
     * 课前进度：在「提前量窗口」[startMillis - leadMs, startMillis] 内从 0 推进到 [segmentMax]。
     */
    internal fun computeUpcomingProgress(
        startMillis: Long,
        nowMillis: Long,
        leadMinutes: Int,
        segmentMax: Int = PROGRESS_SEGMENT_MAX
    ): Int {
        if (segmentMax <= 0) return 0
        val leadMs = leadMinutes.coerceAtLeast(1) * 60_000L
        val windowStart = startMillis - leadMs
        return computeCourseProgress(
            startMillis = windowStart,
            endMillis = startMillis,
            nowMillis = nowMillis,
            segmentMax = segmentMax
        )
    }

    /**
     * 闹钟回调时的收尾 / 续跳决策（纯函数，便于单测覆盖开课前、课中、下课后与开关关闭）。
     */
    fun resolveTickDecision(
        nowMillis: Long,
        startMillis: Long,
        endMillis: Long,
        remindersEnabled: Boolean,
        liveCapsuleEnabled: Boolean
    ): TickDecision {
        if (!remindersEnabled || !liveCapsuleEnabled) return TickDecision.DISABLED
        if (startMillis <= 0L || endMillis <= startMillis) return TickDecision.INVALID
        if (nowMillis >= endMillis) return TickDecision.COURSE_FINISHED
        return if (nowMillis < startMillis) TickDecision.UPCOMING else TickDecision.IN_PROGRESS
    }

    /**
     * 计算下一次进度推进闹钟的触发时刻；返回 `null` 表示无需（或不应）再预约。
     *
     * 规则：
     * - 取下一阶段边界：课前为 [startMillis]（开课准点切换），上课中为 [endMillis]（下课准点撤下）；
     * - 边界已经到达 / 越过时返回 `null`，交由调用方直接收尾；
     * - 否则在「常规 60 秒步进」与「下一阶段边界后 1 秒」之间取更早者，
     *   保证开课、下课两个时间点都能准点触发一次刷新，而不是被 60 秒步进拖到边界之后。
     */
    internal fun computeNextProgressTickTriggerAt(
        startMillis: Long,
        endMillis: Long,
        nowMillis: Long,
        stepMs: Long = PROGRESS_TICK_INTERVAL_MS
    ): Long? {
        if (endMillis <= startMillis) return null
        val nextBoundary = if (nowMillis < startMillis) startMillis else endMillis
        if (nextBoundary <= nowMillis) return null
        // +1_000L：略过边界本身，确保边界时刻拿到的已是切换后的新阶段
        return minOf(nowMillis + stepMs, nextBoundary + 1_000L)
    }

    /**
     * 预约下一跳进度推进，返回实际预约的触发时刻（`null` 表示已收尾、不再预约）。
     *
     * 优先走 [AlarmManager.setExactAndAllowWhileIdle]（准点 60s，系统配额为每分钟一次）；
     * 无精确闹钟权限或接口抛 `SecurityException` 时，平滑降级为免权限的
     * [AlarmManager.setAndAllowWhileIdle]。两条路径都只是「唤醒一次重算进度」，
     * 因此即使被系统合并延迟，下一次触发仍按真实墙钟重算，进度不会累积漂移。
     */
    internal fun scheduleNextProgressTick(
        context: Context,
        request: CourseLiveUpdateRequest,
        nowMillis: Long
    ): Long? {
        val triggerAt = computeNextProgressTickTriggerAt(
            startMillis = request.startMillis,
            endMillis = request.endMillis,
            nowMillis = nowMillis
        )
        if (triggerAt == null) {
            cancelScheduledTick(context)
            return null
        }

        runCatching {
            val alarmManager = context.getSystemService(AlarmManager::class.java)
            if (alarmManager == null) {
                Log.w(TAG, "AlarmManager unavailable, skip live update progress tick")
                return null
            }
            val pendingIntent = buildTickPendingIntent(
                context,
                PendingIntent.FLAG_UPDATE_CURRENT,
                request
            ) ?: return null

            val useExact = canScheduleExactAlarms(alarmManager)
            val exactScheduled = if (useExact) {
                runCatching {
                    alarmManager.setExactAndAllowWhileIdle(
                        AlarmManager.RTC_WAKEUP,
                        triggerAt,
                        pendingIntent
                    )
                    true
                }.getOrElse { err ->
                    // 精确闹钟被 ROM 拒绝（配额耗尽 / 权限被回收）：降级，绝不让链式调度断掉
                    Log.w(TAG, "Exact alarm rejected, fallback to inexact allow-while-idle", err)
                    false
                }
            } else {
                false
            }
            if (!exactScheduled) {
                alarmManager.setAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    triggerAt,
                    pendingIntent
                )
            }
            Log.i(
                TAG,
                "liveUpdateTickScheduled course=${request.courseName} exact=$exactScheduled " +
                    "nextTriggerTime=${formatClock(triggerAt)} " +
                    "nextTriggerAt=$triggerAt now=${formatClock(nowMillis)}"
            )
        }.onFailure { err ->
            // 部分厂商 ROM 会在后台限制闹钟；预约失败只降级为「进度条停在上一次快照」，不影响倒计时
            Log.w(TAG, "Failed to schedule live update progress tick", err)
            return null
        }

        return triggerAt
    }

    /** 撤掉尚未触发的进度推进闹钟，确保手动关闭或课程结束后不留悬空闹钟。 */
    internal fun cancelScheduledTick(context: Context) {
        runCatching {
            val alarmManager = context.getSystemService(AlarmManager::class.java)
            if (alarmManager == null) {
                Log.w(TAG, "AlarmManager unavailable, skip cancel live update progress tick")
                return
            }
            val existing = buildTickPendingIntent(context, PendingIntent.FLAG_NO_CREATE)
                ?: return
            alarmManager.cancel(existing)
            existing.cancel()
            Log.d(TAG, "liveUpdateTickCancelled nextTriggerTime=none")
        }.onFailure { err ->
            Log.w(TAG, "Failed to cancel live update progress tick", err)
        }
    }

    /**
     * 查询系统是否允许本应用使用精确闹钟（Android 12+ 需要 `SCHEDULE_EXACT_ALARM` 授权）。
     */
    private fun canScheduleExactAlarms(alarmManager: AlarmManager): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching { alarmManager.canScheduleExactAlarms() }.getOrDefault(false)
        } else {
            true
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
            // CLEAR_TOP + SINGLE_TOP：把已存在的任务栈直接捞回前台并复用唯一的 MainActivity
            // 实例（走 onNewIntent），既不会新建第二个 Activity 造成页面叠加，也不会在任务栈
            // 里堆出重复的 MainActivity 记录。配合 Manifest 的 launchMode="singleTask" 形成双保险：
            // 即使某次系统重建了实例，栈也只会保留这一个。
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            spec.notificationId,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        // 进度值二次夹紧：既不超过 Segment 总长，也不为负
        val progress = spec.progressPercent.coerceIn(0, PROGRESS_SEGMENT_MAX)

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
            // 关键：同一 notificationId 每分钟静默覆盖，绝不重复响铃 / 震动 / 弹横幅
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

        // setWhen 一律指向**未来的**倒计时终点（上课中=下课时间，课前=开课时间），
        // 绝不能用已经过去的开课开始时间，否则 Chronometer 会显示成递增的已过去时长。
        if (spec.countdownTargetMillis > nowMillis) {
            builder
                .setWhen(spec.countdownTargetMillis)
                .setShowWhen(true)
                .setUsesChronometer(true)
                .setChronometerCountDown(true)
        }

        // 按 Build.VERSION.SDK_INT 做样式兼容分支（不硬编码厂商）
        if (Build.VERSION.SDK_INT >= 36) {
            // Android 16 正式路径：ProgressStyle.setProgress(0..segmentMax)，
            // 单位与 Segment 总长严格一致（100），由每分钟重推推进
            val progressStyle = NotificationCompat.ProgressStyle()
                .setStyledByProgress(true)
                .setProgress(progress)
                .setProgressSegments(
                    listOf(
                        NotificationCompat.ProgressStyle.Segment(PROGRESS_SEGMENT_MAX)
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
            // 低版本沿用兼容进度条，同样使用 0..PROGRESS_SEGMENT_MAX 的整型单位
            builder.setProgress(PROGRESS_SEGMENT_MAX, progress, false)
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
            val remainingMs = (request.endMillis - nowMillis).coerceAtLeast(0L)
            // 课中进度严格按 (now - start) / (end - start) 计算，与 Segment 总长 100 对齐
            val progressPercent = computeCourseProgress(
                startMillis = request.startMillis,
                endMillis = request.endMillis,
                nowMillis = nowMillis
            )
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
                // 倒计时终点必须是未来的下课时间
                countdownTargetMillis = request.endMillis,
                progressPercent = progressPercent,
                // 超时清理：覆盖到下次刷新 + 一小段冗余即可；即使闹钟被 ROM 拦下，
                // 系统也会在 timeout 到点后自动撤下通知，不会留下僵尸胶囊
                timeoutAfterMs = (remainingMs + PROGRESS_TICK_INTERVAL_MS * 2)
                    .coerceIn(PROGRESS_TICK_INTERVAL_MS * 2, 4 * 60 * 60_000L)
            )
        } else {
            val cleanMinutes = request.minutesLeft.coerceAtLeast(0)
            val remainsNext = (request.startMillis - nowMillis).coerceAtLeast(0L)
            // 同上：常规课前倒计时留空短态，仅在 <= 1 分钟时写「即将上课」
            val shortText = if (cleanMinutes <= 1 || remainsNext <= 60_000L) "即将上课" else null
            val lead = request.leadMinutes.coerceAtLeast(1)
            // 课前进度在 lead 分钟窗口内从 0 推进到 100
            val progressPercent = computeUpcomingProgress(
                startMillis = request.startMillis,
                nowMillis = nowMillis,
                leadMinutes = lead
            )
            val timeoutMs = (remainsNext + 15 * 60_000L)
                .coerceIn(5 * 60_000L, 90 * 60_000L)

            LiveUpdateSpec(
                notificationId = stableNotificationId(request.uniqueKey),
                phase = phase,
                shortCriticalText = shortText,
                contentTitle = "即将上课 · ${request.courseName}",
                contentText = "${request.courseName} · $cleanRoom",
                subText = "${request.startClock} 开课 · $cleanRoom",
                // 倒计时终点是未来的开课时间，绝不是过去的时间点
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

    /** 结构化日志用的时钟格式化（`null` 表示无后续触发）。 */
    private fun formatClock(millis: Long?): String =
        if (millis == null || millis <= 0L) "none" else clockFormatter.format(Instant.ofEpochMilli(millis))
}
