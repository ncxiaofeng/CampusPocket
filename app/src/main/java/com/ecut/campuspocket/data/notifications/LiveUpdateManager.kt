package com.ecut.campuspocket.data.notifications

import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.ecut.campuspocket.AppContainer
import com.ecut.campuspocket.MainActivity
import com.ecut.campuspocket.R
import com.ecut.campuspocket.data.parcel.ParcelRecord
import com.ecut.campuspocket.data.remote.ujing.UjingOrder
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
 * 4. 开课 / 下课两个**阶段边界**由独立的精确闹钟（[BOUNDARY_REQUEST_CODE]）准点拉起，
 *    与常规 60 秒刷新（[TICK_REQUEST_CODE]）分离，避免常规刷新挤占 Doze 配额后
 *    边界刷新被延迟、导致胶囊到点卡在 `00:00` 不切换「正在上课」。
 */
object LiveUpdateManager {

    private const val TAG = "LiveUpdateManager"

    /** 同一通知 ID 的最小刷新间隔（毫秒），防止高频重建吞掉 PendingIntent 点击事件。 */
    internal const val DEFAULT_MIN_UPDATE_INTERVAL_MS = 30_000L

    /** 课程实况通知分组，用于进程重启后按分组兜底清理僵尸胶囊。 */
    const val GROUP_COURSE_LIVE = "campus_course"

    /**
     * U净洗衣实况通知分组。
     *
     * 与 [GROUP_COURSE_LIVE] **严格分离**的两层原因：
     * 1. 进程重启后按分组兜底清理僵尸胶囊时，撤洗衣胶囊不能顺手把课程 / 考试胶囊一起清掉；
     * 2. 用户可能在洗衣服的同时正在上课，两条胶囊必须能共存互不覆盖。
     */
    const val GROUP_LAUNDRY_LIVE = "campus_laundry"

    /**
     * 快递待取实况通知分组。
     *
     * 与课程 / 考试 / 洗衣实况位**完全独立**：独立通知 ID + 独立分组，更新或取消快递胶囊
     * 绝不会覆盖正在上课 / 考试的学业实况位。
     */
    const val GROUP_PARCEL_LIVE = "campus_parcel"

    /** 快递待取实况通知的固定 ID（与所有课程 `live_course|...` 哈希 ID 错开）。 */
    const val PARCEL_LIVE_NOTIFICATION_ID = 20261224

    /**
     * 洗衣实况常规进度刷新闹钟的固定 `PendingIntent` requestCode。
     *
     * 必须与课程侧的 [TICK_REQUEST_CODE] / [BOUNDARY_REQUEST_CODE] 全部不同：`PendingIntent`
     * 的身份由 (action, component, requestCode) 共同决定，但取消逻辑是按 requestCode 逐个做的，
     * 一旦复用就会出现「撤洗衣闹钟把课程闹钟一起 cancel 掉」的互相伤害。
     */
    internal const val LAUNDRY_TICK_REQUEST_CODE = 20260708

    /** 洗衣实况到点边界闹钟的 requestCode（与常规进度刷新分离，理由同课程侧双闹钟拆分）。 */
    internal const val LAUNDRY_BOUNDARY_REQUEST_CODE = 20260709

    /**
     * 进度条重推周期（60 秒）。
     *
     * [NotificationCompat.ProgressStyle] 的百分比是构建通知时写死的静态快照，系统只会自走
     * Chronometer 倒计时、**不会**自行推进进度条。而退后台后 `CoroutineScope.delay()` 会被冻结，
     * `WorkManager` 最小周期 15 分钟且同样被节流，两者都无法维持分钟级推进。
     *
     * 因此这里用 `AlarmManager` 链式单次闹钟每 60 秒拉起一次 [LiveUpdateTickReceiver]，
     * 按真实墙钟重算进度并以**同一个 notificationId** 覆盖 `notify()`。
     *
     * 注意：常规 60 秒刷新**刻意不用** `setExactAndAllowWhileIdle`。Doze 下
     * allow-while-idle 闹钟的配额非常有限（约每分钟一次且会被跨应用摊分），若把配额全烧在
     * 每分钟的进度刷新上，开课 / 下课这两个真正关键的时间点反而会被延迟，表现为「到点了
     * 胶囊还卡在 00:00 不切正在上课」。因此：
     * - 常规进度刷新走普通 [AlarmManager.setExact]（无能力时 [AlarmManager.set]）；
     * - 只有**阶段边界**闹钟才走 [AlarmManager.setExactAndAllowWhileIdle]
     *   （无能力时 [AlarmManager.setAndAllowWhileIdle]），把配额专留给开课与下课。
     *
     * 两条路径每次都按真实 `nowMillis` 重算，即使被系统合并延迟也绝不累积漂移。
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

    /**
     * 开课 / 下课**阶段边界**闹钟的独立 requestCode。
     *
     * 与 [TICK_REQUEST_CODE] 严格分离的原因：
     * - 两类闹钟的**调度策略不同**（边界走 `setExactAndAllowWhileIdle` 抢 Doze 配额，
     *   常规进度走普通 `setExact`），共用 requestCode 会让后者覆盖前者，导致开课准点
     *   那一次刷新被 60 秒步进吃掉，胶囊卡在 `00:00` 不切「正在上课」；
     * - 两类 `PendingIntent` 仍需**共用** `LiveUpdateTickReceiver.ACTION_PROGRESS_TICK` 与
     *   同一套 extras 快照，接收器侧无需任何改动，只靠 requestCode 区分两条预约。
     */
    internal const val BOUNDARY_REQUEST_CODE = 20260707

    private const val COLOR_TEAL = 0xFF0F766E.toInt()

    /**
     * 考试实况胶囊的绯红强调色。
     *
     * 取值与仓库中考试角标实际使用的绯红完全一致（`ScheduleScreen.ExamHighlightColor`、
     * `TodayScreen` 考试项与「有考试」徽标均为 `0xFFD93848`），让「胶囊是红的 → 点进去是考试」
     * 形成稳定的颜色语义。
     */
    internal const val COLOR_EXAM_CRIMSON = 0xFFD93848.toInt()

    private val lastPostedAtMs = ConcurrentHashMap<Int, Long>()
    private val lastPostedPhase = ConcurrentHashMap<Int, CoursePhase>()

    /**
     * 每笔洗衣订单已展示过的最大进度（`orderId -> 0..100`）。
     *
     * 与 [AppPreferences] 的「最大总时长」缓存互补：
     * - 总时长缓存解决「多次轮询之间推算起点漂移」；
     * - 这份进度地板兜住「后端把预计完成时间整体往后推」这种总时长不变、终点却后移的情形。
     *
     * 两者共同保证洗衣进度条**单调递增不回退**。进程重启后这份内存态自然清空，
     * 但总时长缓存仍在，重建出的起点与重启前一致，不会出现回跳。
     */
    private val laundryProgressFloor = ConcurrentHashMap<Long, Int>()

    private val clockFormatter: DateTimeFormatter =
        DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault())

    private val laundryClockFormatter: DateTimeFormatter =
        DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.systemDefault())

    @Volatile
    private var activeNotificationId: Int? = null

    /**
     * 当前展示中的洗衣实况胶囊 ID。
     *
     * 与 [activeNotificationId]（学业实况位）完全独立：取消 / 更新洗衣胶囊时不能碰到课程 / 考试胶囊，
     * 反之亦然。两条线各有自己的闹钟与清理路径，共享的只有通知渠道与构建工具函数。
     */
    @Volatile
    private var activeLaundryNotificationId: Int? = null

    /**
     * 当前展示中的洗衣胶囊对应的 orderId。
     *
     * 用来兜住「边界闹钟被 ROM 拦掉、用户在洗完**之后**才打开 App」这种情形：
     * 那一单已经从 `runningOrders` 里消失，光靠「无进行中订单就撤胶囊」会静默收尾，
     * 用户永远收不到取衣提醒。有了这个字段就能在订单消失时补推一次完成态。
     */
    @Volatile
    private var activeLaundryOrderId: Long? = null

    /**
     * 最近一次成功推送的洗衣请求快照。
     *
     * 订单从 `runningOrders` 消失后本地已没有 finishMillis / 设备号可用于补推完成态提醒，
     * 因此这里留一份最后的快照：只要它对应的订单不再出现在进行中列表里，
     * 就视为「洗完了但边界闹钟被拦掉」，用它补最后一条提醒。
     */
    @Volatile
    private var lastLaundryRequest: LaundryLiveUpdateRequest? = null

    private val _liveNotificationActive = MutableStateFlow(false)
    val liveNotificationActive: StateFlow<Boolean> = _liveNotificationActive.asStateFlow()

    private val _laundryLiveActive = MutableStateFlow(false)
    val laundryLiveActive: StateFlow<Boolean> = _laundryLiveActive.asStateFlow()

    private val _parcelLiveActive = MutableStateFlow(false)
    val parcelLiveActive: StateFlow<Boolean> = _parcelLiveActive.asStateFlow()

    enum class CoursePhase {
        UPCOMING,
        IN_PROGRESS,

        /** 考试专用：距开考 <= 60 分钟的「即将考试」。 */
        EXAM_UPCOMING,

        /** 考试专用：考试进行中的「考试中」。 */
        EXAM_IN_PROGRESS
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
        val forceUpdate: Boolean = false,
        /**
         * 本条实况是否为**考试**。
         *
         * 带默认值以保证向后兼容：既有的全部课程调用方无需改动，行为与之前完全一致。
         * 为 true 时 [buildCourseSpec] 会切到绯红样式 + 考试副文案 + `Routes.EXAMS` 落点。
         */
        val isExam: Boolean = false,
        /** 考试座位号；非考试请求恒为空串，为空时不拼接「号座」。 */
        val seatNo: String = ""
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
        val timeoutAfterMs: Long,
        /**
         * 强调色。默认青绿（课程语义），考试为绯红 [COLOR_EXAM_CRIMSON]。
         *
         * 带默认值以保持既有构造点与单测向后兼容。
         */
        val accentColor: Int = COLOR_TEAL,
        /** 点击落点路由。默认课表页，考试为 [Routes.EXAMS]。 */
        val route: String = Routes.SCHEDULE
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
     * 计算下一次**阶段边界**闹钟的触发时刻；返回 `null` 表示已无边界可等、应直接收尾。
     *
     * 与 [computeNextProgressTickTriggerAt] 的分工：
     * - 本函数只负责「开课 / 下课」两个关键时间点，**不带** 60 秒步进，纯粹贴着边界；
     * - [computeNextProgressTickTriggerAt] 仍负责常规进度推进（内部已含边界吸附逻辑，
     *   保留其原有语义以兼容既有单测与调用方）。
     *
     * 边界判定：
     * - `endMillis <= startMillis`（非法区间）→ `null`，绝不预约；
     * - 开课前（`nowMillis < startMillis`）→ `startMillis + 1_000L`，准点切「正在上课」；
     * - 课中（`nowMillis < endMillis`）→ `endMillis + 1_000L`，准点撤下胶囊；
     * - 已下课 → `null`。
     *
     * `+1_000L` 的原因：略过边界本身，确保闹钟回调时读到的墙钟已经越过边界，
     * `resolveTickDecision` 才会给出切换后的新阶段，而不是又被判定成旧阶段。
     */
    internal fun computeNextBoundaryTriggerAt(
        startMillis: Long,
        endMillis: Long,
        nowMillis: Long
    ): Long? {
        if (endMillis <= startMillis) return null
        return when {
            nowMillis < startMillis -> startMillis + 1_000L
            nowMillis < endMillis -> endMillis + 1_000L
            else -> null
        }
    }

    /**
     * 预约下一跳闹钟，返回**阶段边界闹钟**实际预约的触发时刻（`null` 表示已收尾、不再预约）。
     *
     * 采用「双闹钟拆分」策略，把有限的 Doze `allow-while-idle` 配额专留给关键边界：
     *
     * 1. **阶段边界闹钟**（[BOUNDARY_REQUEST_CODE]）—— 触发时刻取 [computeNextBoundaryTriggerAt]：
     *    - 有精确闹钟能力 → [AlarmManager.setExactAndAllowWhileIdle]（Doze 下也准点唤醒）；
     *    - 无能力 / 接口抛异常 → 降级 [AlarmManager.setAndAllowWhileIdle]（免权限，可能被合并延迟）。
     * 2. **常规进度刷新闹钟**（[TICK_REQUEST_CODE]）—— 仅当距离边界还有富余
     *    （`nowMillis + PROGRESS_TICK_INTERVAL_MS < boundaryTriggerAt`）时才预约：
     *    - 有精确闹钟能力 → 普通 [AlarmManager.setExact]（**刻意不用** allow-while-idle，
     *      避免 60 秒一条的常规刷新挤占 Doze 配额，把边界闹钟饿到延迟）；
     *    - 无能力 / 抛异常 → 降级 [AlarmManager.set]。
     *    距离边界不足 60 秒时**不预约**常规 tick，并取消可能残留的旧 tick 闹钟，
     *    防止它在边界之后才醒来、把刚切换好的通知又刷回旧阶段。
     */
    internal fun scheduleNextProgressTick(
        context: Context,
        request: CourseLiveUpdateRequest,
        nowMillis: Long
    ): Long? {
        val boundaryTriggerAt = computeNextBoundaryTriggerAt(
            startMillis = request.startMillis,
            endMillis = request.endMillis,
            nowMillis = nowMillis
        )
        if (boundaryTriggerAt == null) {
            cancelScheduledTick(context)
            return null
        }

        // 距离边界不足一个常规步进：不排常规 tick，只留边界闹钟
        val tickTriggerAt = if (nowMillis + PROGRESS_TICK_INTERVAL_MS < boundaryTriggerAt) {
            nowMillis + PROGRESS_TICK_INTERVAL_MS
        } else {
            null
        }

        runCatching {
            val alarmManager = context.getSystemService(AlarmManager::class.java)
            if (alarmManager == null) {
                Log.w(TAG, "AlarmManager unavailable, skip live update progress tick")
                return null
            }

            val useExact = canScheduleExactAlarms(alarmManager)

            // ---- 1. 阶段边界闹钟：优先精确 + allow-while-idle（关键准点，值得消耗配额）----
            val boundaryPi = buildTickPendingIntent(
                context,
                PendingIntent.FLAG_UPDATE_CURRENT,
                request,
                BOUNDARY_REQUEST_CODE
            ) ?: return null
            var boundaryExact = false
            if (useExact) {
                boundaryExact = runCatching {
                    alarmManager.setExactAndAllowWhileIdle(
                        AlarmManager.RTC_WAKEUP,
                        boundaryTriggerAt,
                        boundaryPi
                    )
                    true
                }.getOrElse { err ->
                    Log.w(TAG, "Exact boundary alarm rejected, fallback to allow-while-idle", err)
                    false
                }
            }
            if (!boundaryExact) {
                alarmManager.setAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    boundaryTriggerAt,
                    boundaryPi
                )
            }

            // ---- 2. 常规进度刷新闹钟：普通 setExact / set，绝不占用 allow-while-idle 配额 ----
            var tickExact = false
            if (tickTriggerAt != null) {
                val tickPi = buildTickPendingIntent(
                    context,
                    PendingIntent.FLAG_UPDATE_CURRENT,
                    request,
                    TICK_REQUEST_CODE
                )
                if (tickPi != null) {
                    if (useExact) {
                        tickExact = runCatching {
                            alarmManager.setExact(
                                AlarmManager.RTC_WAKEUP,
                                tickTriggerAt,
                                tickPi
                            )
                            true
                        }.getOrElse { err ->
                            Log.w(TAG, "Exact progress tick rejected, fallback to inexact", err)
                            false
                        }
                    }
                    if (!tickExact) {
                        alarmManager.set(
                            AlarmManager.RTC_WAKEUP,
                            tickTriggerAt,
                            tickPi
                        )
                    }
                }
            } else {
                // 距边界不足 60 秒：清掉可能残留的旧常规 tick，避免边界后被旧阶段覆盖
                cancelPendingIntent(context, alarmManager, TICK_REQUEST_CODE)
            }

            Log.i(
                TAG,
                "liveUpdateTickScheduled course=${request.courseName} exact=$useExact " +
                    "boundaryExact=$boundaryExact tickExact=$tickExact " +
                    "boundaryTriggerTime=${formatClock(boundaryTriggerAt)} " +
                    "boundaryTriggerAt=$boundaryTriggerAt " +
                    "nextTickTime=${formatClock(tickTriggerAt)} " +
                    "nextTickAt=${tickTriggerAt ?: "none"} " +
                    "now=${formatClock(nowMillis)}"
            )
        }.onFailure { err ->
            // 部分厂商 ROM 会在后台限制闹钟；预约失败只降级为「进度条停在上一次快照」，不影响倒计时
            Log.w(TAG, "Failed to schedule live update progress tick", err)
            return null
        }

        return boundaryTriggerAt
    }

    /** 撤掉尚未触发的全部实况闹钟（常规进度 + 阶段边界），确保关闭或结束后不留悬空闹钟。 */
    internal fun cancelScheduledTick(context: Context) {
        runCatching {
            val alarmManager = context.getSystemService(AlarmManager::class.java)
            if (alarmManager == null) {
                Log.w(TAG, "AlarmManager unavailable, skip cancel live update progress tick")
                return
            }
            cancelPendingIntent(context, alarmManager, TICK_REQUEST_CODE)
            cancelPendingIntent(context, alarmManager, BOUNDARY_REQUEST_CODE)
            Log.d(TAG, "liveUpdateTickCancelled nextTickTime=none boundaryTriggerTime=none")
        }.onFailure { err ->
            Log.w(TAG, "Failed to cancel live update progress tick", err)
        }
    }

    /** 按 requestCode 取消单个已注册的实况闹钟 `PendingIntent`（不存在时静默跳过）。 */
    private fun cancelPendingIntent(
        context: Context,
        alarmManager: AlarmManager,
        requestCode: Int
    ) {
        val existing = buildTickPendingIntent(
            context,
            PendingIntent.FLAG_NO_CREATE,
            null,
            requestCode
        ) ?: return
        alarmManager.cancel(existing)
        existing.cancel()
    }

    /**
     * 查询系统是否允许本应用使用精确闹钟。
     *
     * - Android 13+（API 33+）：清单声明 `USE_EXACT_ALARM`，自分发安装默认授予，
     *   `canScheduleExactAlarms()` 直接返回 true；
     * - Android 12 / 12L（API 31–32）：需要用户授予 `SCHEDULE_EXACT_ALARM`，
     *   未授权时返回 false，由调用方降级为免权限的 `set` / `setAndAllowWhileIdle`；
     * - API 31 以下：精确闹钟无需授权，恒为 true。
     */
    private fun canScheduleExactAlarms(alarmManager: AlarmManager): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching { alarmManager.canScheduleExactAlarms() }.getOrDefault(false)
        } else {
            true
        }

    /**
     * 构建实况闹钟的 [PendingIntent]。
     *
     * 固定 [requestCode] 保证同一时刻同一类闹钟只有一条存在；两类闹钟（常规进度 / 阶段边界）
     * 共用同一个 action、component 与 extras 快照，仅靠 [requestCode] 区分，因此
     * `LiveUpdateTickReceiver` 侧无需任何改动即可同时服务两条预约。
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
        request: CourseLiveUpdateRequest? = null,
        requestCode: Int = TICK_REQUEST_CODE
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
                // 考试标记与座位号必须随快照一起透传：冷启动唤醒时接收器无法再查数据库，
                // 漏传会让「考试中」胶囊在闹钟推进后退化成普通课程的青绿样式并丢掉座位号。
                putExtra(LiveUpdateTickReceiver.EXTRA_IS_EXAM, request.isExam)
                putExtra(LiveUpdateTickReceiver.EXTRA_SEAT_NO, request.seatNo)
            }
        }
        return PendingIntent.getBroadcast(
            context,
            requestCode,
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
            putExtra(MainActivity.EXTRA_OPEN_ROUTE, spec.route)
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
        val accent = spec.accentColor

        val builder = NotificationCompat.Builder(context, ReminderNotifier.CHANNEL_COURSE)
            .setSmallIcon(R.drawable.ic_launcher_frozen_monochrome)
            .setContentTitle(spec.contentTitle)
            .setContentText(spec.contentText)
            .setSubText(spec.subText)
            .setColor(accent)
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
                            .setColor(accent)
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
        if (request.isExam) return buildExamSpec(request, nowMillis)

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

    // -----------------------------------------------------------------------------------------
    // 考试实况胶囊（与普通课程共用学业实况位，但样式 / 文案 / 落点不同）
    // -----------------------------------------------------------------------------------------

    /**
     * 拼接「考场 + 座位号」副文案片段。
     *
     * 规则（纯函数，可直接单测）：
     * - 考场为空 → 兜底 `考场待定`；
     * - 座位号为空 → 只显示考场；
     * - 座位号已含「座」字（如「3座」/「第 3 排 12 座」）→ 直接拼接，**不再**追加「号座」，
     *   否则会出现「3座号座」这种重复后缀；
     * - 其余情况 → `${room} ${seatNo}号座`。
     */
    fun composeRoomSeat(room: String, seatNo: String): String {
        val cleanRoom = room.trim().ifBlank { "考场待定" }
        val cleanSeat = seatNo.trim()
        if (cleanSeat.isBlank()) return cleanRoom
        return if (cleanSeat.contains("座")) "$cleanRoom $cleanSeat" else "$cleanRoom ${cleanSeat}号座"
    }

    /**
     * 构建考试实况 spec（开考前 60 分钟窗口内 / 考试进行中两个阶段）。
     *
     * 与普通课程的关键差异：
     * - [CoursePhase] 用 `EXAM_*` 独立枚举值，便于 [LiveUpdateTickReceiver] 与优先级选择器判定；
     * - 强调色为绯红 [COLOR_EXAM_CRIMSON]，点击落点 `Routes.EXAMS`；
     * - 副文案带「考场 + 座位」，标题固定为「即将考试 / 考试中」。
     */
    internal fun buildExamSpec(
        request: CourseLiveUpdateRequest,
        nowMillis: Long
    ): LiveUpdateSpec {
        val roomSeat = composeRoomSeat(request.room, request.seatNo)
        val notificationId = stableNotificationId(request.uniqueKey)

        return if (request.isInClass) {
            val remainingMs = (request.endMillis - nowMillis).coerceAtLeast(0L)
            val endLabel = request.endClock.ifBlank { "考试结束" }
            // 临场（<= 1 分钟）短态：强调「马上要交卷了」
            val shortText = if (remainingMs <= 60_000L) "即将交卷" else null
            LiveUpdateSpec(
                notificationId = notificationId,
                phase = CoursePhase.EXAM_IN_PROGRESS,
                shortCriticalText = shortText,
                contentTitle = "考试中 · ${request.courseName}",
                contentText = "${request.courseName} · $roomSeat",
                subText = "$endLabel 结束 · $roomSeat",
                // 倒计时指向交卷时间，结束准点由边界闹钟撤除
                countdownTargetMillis = request.endMillis,
                progressPercent = computeCourseProgress(
                    startMillis = request.startMillis,
                    endMillis = request.endMillis,
                    nowMillis = nowMillis
                ),
                timeoutAfterMs = (remainingMs + PROGRESS_TICK_INTERVAL_MS * 2)
                    .coerceIn(PROGRESS_TICK_INTERVAL_MS * 2, 6 * 60 * 60_000L),
                accentColor = COLOR_EXAM_CRIMSON,
                route = Routes.EXAMS
            )
        } else {
            val remainsNext = (request.startMillis - nowMillis).coerceAtLeast(0L)
            // 考试窗口固定 60 分钟（与「距开考 <= 60 分钟才展示」一致）
            val lead = request.leadMinutes.coerceAtLeast(1)
            val shortText = if (remainsNext <= 60_000L) "即将开考" else null
            LiveUpdateSpec(
                notificationId = notificationId,
                phase = CoursePhase.EXAM_UPCOMING,
                shortCriticalText = shortText,
                contentTitle = "即将考试 · ${request.courseName}",
                contentText = "${request.courseName} · $roomSeat",
                subText = "${request.startClock} 开考 · $roomSeat",
                // 倒计时指向开考时间
                countdownTargetMillis = request.startMillis,
                progressPercent = computeUpcomingProgress(
                    startMillis = request.startMillis,
                    nowMillis = nowMillis,
                    leadMinutes = lead
                ),
                timeoutAfterMs = (remainsNext + 15 * 60_000L)
                    .coerceIn(5 * 60_000L, 120 * 60_000L),
                accentColor = COLOR_EXAM_CRIMSON,
                route = Routes.EXAMS
            )
        }
    }

    // -----------------------------------------------------------------------------------------
    // U净洗衣实况胶囊
    // -----------------------------------------------------------------------------------------

    /** U净洗衣实况请求（独立于学业实况位，可与课程 / 考试胶囊共存）。 */
    data class LaundryLiveUpdateRequest(
        val orderId: Long,
        /** 设备类型名，如「滚筒洗衣机」；为空时兜底「U净洗衣机」。 */
        val deviceTypeName: String,
        /** 设备编号，如「12」；为空时标题只显示设备类型。 */
        val deviceNo: String,
        /** 洗衣房名称，可为空。 */
        val storeName: String,
        /** 预计完成时间戳（毫秒）；<= 0 表示无法估算，不推送胶囊。 */
        val finishMillis: Long,
        /**
         * 观测到的「已进行时长」毫秒数，用于反推开始时间。
         *
         * 由调用方按订单首次观测到的最大总时长推算（见 [AppPreferences] 轻缓存），
         * 保证多次轮询下 [LiveUpdateSpec.progressPercent] 单调递增不回跳。
         */
        val totalDurationMs: Long = 0L
    )

    /**
     * 洗衣胶囊的阶段判定结果。
     *
     * 与课程侧的 [TickDecision] 分离，因为洗衣没有「开课」概念，
     * 只有「进行中 → 已完成」这一条状态迁移。
     */
    enum class LaundryDecision {
        /** 开关关闭：应撤下 ongoing 胶囊与双闹钟。 */
        DISABLED,

        /** 结束时间戳非法（<= 0）：不得推算进度，应直接收尾。 */
        INVALID,

        /** 还没洗完：继续按分钟推进进度条。 */
        WASHING,

        /** 已到 / 已过预计结束时间：撤胶囊并转「已洗完 · 请尽快取衣」一次性提醒。 */
        FINISHED
    }

    /**
     * 洗衣胶囊到点决策（纯函数，便于单测覆盖进行中 / 到点 / 开关关闭 / 非法快照）。
     */
    fun resolveLaundryDecision(
        nowMillis: Long,
        finishMillis: Long,
        remindersEnabled: Boolean,
        liveCapsuleEnabled: Boolean
    ): LaundryDecision {
        if (!remindersEnabled || !liveCapsuleEnabled) return LaundryDecision.DISABLED
        if (finishMillis <= 0L) return LaundryDecision.INVALID
        return if (nowMillis >= finishMillis) LaundryDecision.FINISHED else LaundryDecision.WASHING
    }

    /**
     * 反推洗衣开始时间并算出进度（0..[PROGRESS_SEGMENT_MAX]，**单调递增不回退**）。
     *
     * 关键约束：U净 订单只给 `remainSeconds` / `estimatedEndMillis()`，**没有**总时长。
     * 若每次 tick 都用「当前剩余秒数」现推开始时间，进度会在多次轮询之间来回抖动
     * （后端剩余秒数取整、网络抖动都会让推算起点漂移，进度条看起来会倒退）。
     *
     * 这里的解法：用调用方传入的 [totalDurationMs]（首次观测到的最大总时长，由
     * `AppPreferences` 有界缓存持有）固定起点：
     * `startMillis = finishMillis - totalDurationMs`，
     * 再委托 [computeCourseProgress] 保证 0..100 且到点满格。
     *
     * 若 [totalDurationMs] <= 0（缺少总时长信息），直接返回 0——宁可进度条不动，
     * 也绝不制造一个会回退的假进度。
     */
    fun computeLaundryProgress(
        finishMillis: Long,
        totalDurationMs: Long,
        nowMillis: Long,
        segmentMax: Int = PROGRESS_SEGMENT_MAX
    ): Int {
        if (finishMillis <= 0L) return 0
        if (totalDurationMs <= 0L) return 0
        val startMillis = finishMillis - totalDurationMs
        return computeCourseProgress(
            startMillis = startMillis,
            endMillis = finishMillis,
            nowMillis = nowMillis,
            segmentMax = segmentMax
        )
    }

    /**
     * 洗衣胶囊标题：`洗衣中 · ${deviceTypeName} ${deviceNo}`。
     *
     * 空格拼接过滤空串，两者都空时兜底「U净洗衣机」。
     */
    fun composeLaundryTitle(deviceTypeName: String, deviceNo: String): String {
        val name = listOf(deviceTypeName, deviceNo)
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .joinToString(" ")
            .ifBlank { "U净洗衣机" }
        return "洗衣中 · $name"
    }

    /**
     * 洗衣胶囊副文案：`预计 ${finishClock} 洗完 · ${storeName}`（storeName 为空时省略后半段）。
     */
    fun composeLaundrySubText(finishMillis: Long, storeName: String): String {
        val finishClock = if (finishMillis > 0L) {
            laundryClockFormatter.format(Instant.ofEpochMilli(finishMillis))
        } else {
            "--:--"
        }
        val base = "预计 $finishClock 洗完"
        val cleanStore = storeName.trim()
        return if (cleanStore.isBlank()) base else "$base · $cleanStore"
    }

    /**
     * 构建洗衣实况 spec。
     *
     * 与学业实况位的隔离点：`notificationId` 走 [laundryNotificationId]（`live_laundry|` 前缀），
     * 与 [stableNotificationId] 的 `live_course|` 前缀永不碰撞。
     */
    internal fun buildLaundrySpec(
        request: LaundryLiveUpdateRequest,
        nowMillis: Long = System.currentTimeMillis(),
        /**
         * 进度地板：同一条洗衣胶囊此前已经展示过的最大进度。
         *
         * 默认 0 保持纯函数语义（单测可完全确定性地断言）。真实推送时由
         * [postLaundryCountdown] 传入记忆值，用于兜住「后端把预计完成时间往后推」
         * 这类会让 `start = finish - total` 整体后移、进度反而下降的情形——
         * 进度条一旦回退，用户会以为洗衣机重新开始洗了。
         */
        progressFloor: Int = 0
    ): LiveUpdateSpec {
        val remainingMs = (request.finishMillis - nowMillis).coerceAtLeast(0L)
        // 临场（<= 1 分钟）短态：提示即将洗完
        val shortText = if (remainingMs in 0..60_000L) "即将洗完" else null
        val computed = computeLaundryProgress(
            finishMillis = request.finishMillis,
            totalDurationMs = request.totalDurationMs,
            nowMillis = nowMillis
        )
        val progress = maxOf(computed, progressFloor.coerceIn(0, PROGRESS_SEGMENT_MAX))
        return LiveUpdateSpec(
            notificationId = laundryNotificationId(request.orderId),
            phase = CoursePhase.IN_PROGRESS,
            shortCriticalText = shortText,
            contentTitle = composeLaundryTitle(request.deviceTypeName, request.deviceNo),
            contentText = composeLaundrySubText(request.finishMillis, request.storeName),
            subText = composeLaundrySubText(request.finishMillis, request.storeName),
            countdownTargetMillis = request.finishMillis,
            progressPercent = progress,
            // 超时清理兜底：闹钟被 ROM 拦下时由系统自动撤下，不残留僵尸胶囊
            timeoutAfterMs = (remainingMs + PROGRESS_TICK_INTERVAL_MS * 3)
                .coerceIn(PROGRESS_TICK_INTERVAL_MS * 3, 6 * 60 * 60_000L),
            accentColor = ReminderNotifier.COLOR_LAUNDRY_BLUE,
            route = Routes.LAUNDRY
        )
    }

    /**
     * 推送 / 更新洗衣实况胶囊（独立分组 + 独立闹钟，绝不影响课程 / 考试胶囊）。
     *
     * @return 发送结果；`PERMISSION_DENIED` 表示没有通知权限，未做任何副作用。
     */
    fun postLaundryCountdown(
        context: Context,
        request: LaundryLiveUpdateRequest,
        nowMillis: Long = System.currentTimeMillis(),
        forceUpdate: Boolean = false
    ): PostOutcome {
        if (!ReminderNotifier.canPostNotifications(context)) {
            _laundryLiveActive.value = false
            return PostOutcome.PERMISSION_DENIED
        }
        // 已到点：交给完成态流程（带 orderId 去重，绝不反复响铃），不再推 ongoing 胶囊
        if (request.finishMillis > 0L && nowMillis >= request.finishMillis) {
            finishLaundryCapsule(context, request)
            return PostOutcome.POSTED_FALLBACK
        }
        ReminderNotifier.ensureChannels(context)

        val spec = buildLaundrySpec(request, nowMillis, laundryProgressFloor[request.orderId] ?: 0)
        if (!forceUpdate && shouldThrottle(spec.notificationId, nowMillis)) {
            Log.d(TAG, "Skip high-frequency laundry update id=${spec.notificationId}")
            return PostOutcome.THROTTLED
        }

        // 切换到另一笔订单时先撤上一条洗衣胶囊（只作用于洗衣分组，不触碰学业实况位）
        val prevId = activeLaundryNotificationId
        if (prevId != null && prevId != spec.notificationId) {
            NotificationManagerCompat.from(context).cancel(prevId)
            lastPostedAtMs.remove(prevId)
        }

        val builder = buildLaundryNotification(context, spec, nowMillis)
        val postedPromoted = Build.VERSION.SDK_INT >= 36 && canPostPromotedNotifications(context)

        var posted = false
        runCatching {
            NotificationManagerCompat.from(context).notify(spec.notificationId, builder.build())
            lastPostedAtMs[spec.notificationId] = nowMillis
            activeLaundryNotificationId = spec.notificationId
            activeLaundryOrderId = request.orderId
            lastLaundryRequest = request
            // 记住本单已展示过的最大进度：后续即使后端把预计完成时间往后推，
            // 也不会让进度条退回去（用户会误以为洗衣机重新开始洗了）
            laundryProgressFloor[request.orderId] = maxOf(
                laundryProgressFloor[request.orderId] ?: 0,
                spec.progressPercent
            )
            _laundryLiveActive.value = true
            posted = true
        }.onFailure { err ->
            Log.w(TAG, "Failed to post laundry live update", err)
        }

        var nextTriggerAt: Long? = null
        if (posted) {
            nextTriggerAt = scheduleNextLaundryTick(context.applicationContext, request, nowMillis)
        }

        Log.i(
            TAG,
            "laundryLiveUpdateRefresh orderId=${request.orderId} " +
                "progress=${spec.progressPercent} finish=${formatClock(request.finishMillis)} " +
                "nextTriggerTime=${formatClock(nextTriggerAt)} id=${spec.notificationId} " +
                "posted=$posted promoted=$postedPromoted now=${formatClock(nowMillis)}"
        )

        return if (postedPromoted) PostOutcome.POSTED_PROMOTED else PostOutcome.POSTED_FALLBACK
    }

    /**
     * 构建洗衣实况通知（渠道复用 [ReminderNotifier.CHANNEL_DEVICE_IDLE]：
     * 已是 `IMPORTANCE_HIGH` + `VISIBILITY_PUBLIC`，无需新建渠道）。
     */
    internal fun buildLaundryNotification(
        context: Context,
        spec: LiveUpdateSpec,
        nowMillis: Long
    ): NotificationCompat.Builder {
        val intent = Intent(context, MainActivity::class.java).apply {
            putExtra(MainActivity.EXTRA_OPEN_ROUTE, Routes.LAUNDRY)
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

        val progress = spec.progressPercent.coerceIn(0, PROGRESS_SEGMENT_MAX)
        val accent = spec.accentColor

        val builder = NotificationCompat.Builder(context, ReminderNotifier.CHANNEL_DEVICE_IDLE)
            .setSmallIcon(R.drawable.ic_launcher_frozen_monochrome)
            .setContentTitle(spec.contentTitle)
            .setContentText(spec.contentText)
            .setColor(accent)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setGroup(GROUP_LAUNDRY_LIVE)
            .setOngoing(true)
            .setAutoCancel(false)
            .setOnlyAlertOnce(true)
            .setContentIntent(pendingIntent)
            .setTimeoutAfter(spec.timeoutAfterMs)
            .setRequestPromotedOngoing(true)

        spec.shortCriticalText?.takeIf { it.isNotBlank() }?.let { builder.setShortCriticalText(it) }

        if (spec.countdownTargetMillis > nowMillis) {
            builder
                .setWhen(spec.countdownTargetMillis)
                .setShowWhen(true)
                .setUsesChronometer(true)
                .setChronometerCountDown(true)
        }

        if (Build.VERSION.SDK_INT >= 36) {
            builder.setStyle(
                NotificationCompat.ProgressStyle()
                    .setStyledByProgress(true)
                    .setProgress(progress)
                    .setProgressSegments(
                        listOf(
                            NotificationCompat.ProgressStyle.Segment(PROGRESS_SEGMENT_MAX)
                                .setColor(accent)
                        )
                    )
            )
        } else {
            builder.setStyle(
                NotificationCompat.BigTextStyle()
                    .setBigContentTitle(spec.contentTitle)
                    .bigText(spec.contentText)
            )
            builder.setProgress(PROGRESS_SEGMENT_MAX, progress, false)
        }

        return builder
    }

    /**
     * 到点收尾：撤 ongoing 胶囊与双闹钟，再按 orderId 去重推一条「已洗完 · 请尽快取衣」。
     *
     * **唯一的完成态入口**：Alarm 边界回调、`LiveUpdateTickReceiver`、后台巡检、
     * `UjingViewModel` 轮询都走这里，去重才有意义——任何一条路径重复触发都只会响一次铃。
     */
    fun finishLaundryCapsule(context: Context, request: LaundryLiveUpdateRequest) {
        // 先撤胶囊与闹钟，确保即使下面的 notify 失败也不会留下到点卡住的 ongoing 通知
        cancelLaundryCountdown(context.applicationContext, sweepGroup = true)
        // 消费掉快照：完成态只处理一次，后续轮询不会反复进入「订单已消失」补推分支
        lastLaundryRequest = null
        if (request.orderId <= 0L) {
            // 没有 orderId 无法去重，宁可静默收尾也不发一条可能反复响的提醒
            Log.w(TAG, "Skip laundry finished reminder without orderId")
            return
        }
        val prefs = runCatching { AppContainer.preferences }.getOrNull() ?: return
        if (prefs.markNotified(BUCKET_LAUNDRY_DONE, request.orderId.toString())) {
            notifyLaundryFinished(context.applicationContext, request)
            // 该单已结束，清掉总时长缓存与内存进度地板，避免下一笔复用同一 orderId 时初值错乱
            runCatching { prefs.forgetLaundryTotalSeconds(request.orderId) }
            forgetLaundryProgressFloor(request.orderId)
        }
    }

    /**
     * 到点推送「已洗完 · 请尽快取衣」一次性提醒。
     *
     * 与 ongoing 胶囊的关键差异：
     * - `setOngoing(false)` + `setAutoCancel(true)`：用户可以划掉；
     * - `setOnlyAlertOnce(false)`：**必须**显式关掉，否则会继承同 ID 家族上一条
     *   `setOnlyAlertOnce(true)` 的静音语义，表现为「到点了但一声不响」；
     * - 使用独立完成态通知 ID（[laundryFinishedNotificationId]），与 ongoing 胶囊完全分离，
     *   既能响铃又不会被胶囊的静默覆盖吞掉；
     * - 去重由 [finishLaundryCapsule] 的 `prefs.markNotified` 负责，本函数只负责发。
     */
    fun notifyLaundryFinished(context: Context, request: LaundryLiveUpdateRequest) {
        if (!ReminderNotifier.canPostNotifications(context)) return
        ReminderNotifier.ensureChannels(context)

        val name = listOf(request.deviceTypeName, request.deviceNo)
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .joinToString(" ")
            .ifBlank { "U净洗衣机" }
        val store = request.storeName.trim()
        val intent = Intent(context, MainActivity::class.java).apply {
            putExtra(MainActivity.EXTRA_OPEN_ROUTE, Routes.LAUNDRY)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val id = laundryFinishedNotificationId(request.orderId)
        val pendingIntent = PendingIntent.getActivity(
            context,
            id,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = NotificationCompat.Builder(context, ReminderNotifier.CHANNEL_DEVICE_IDLE)
            .setSmallIcon(R.drawable.ic_launcher_frozen_monochrome)
            .setContentTitle("已洗完 · 请尽快取衣")
            .setContentText(if (store.isBlank()) name else "$name · $store")
            .setColor(ReminderNotifier.COLOR_LAUNDRY_BLUE)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setGroup(GROUP_LAUNDRY_LIVE)
            .setOngoing(false)
            .setAutoCancel(true)
            // 显式关掉静音：否则会沿用胶囊上一条 setOnlyAlertOnce(true)，到点一声不响
            .setOnlyAlertOnce(false)
            .setContentIntent(pendingIntent)

        runCatching {
            NotificationManagerCompat.from(context).notify(id, builder.build())
        }.onFailure { err ->
            Log.w(TAG, "Failed to post laundry finished reminder", err)
        }
    }

    /**
     * 撤下进行中的洗衣实况胶囊与其双闹钟。
     *
     * **绝不**触碰 [activeNotificationId] / 课程闹钟，反之课程侧的
     * [cancelActiveCourseCountdown] 也不会触碰洗衣侧。
     *
     * @param sweepGroup 为 true 时额外按分组扫描系统存活通知兜底清理
     *   （进程重启后内存态已丢失时使用）；撤下的只是 [GROUP_LAUNDRY_LIVE] 分组的
     *   **ongoing** 通知，已发出的一次性取衣提醒（非 ongoing）会保留。
     */
    fun cancelLaundryCountdown(context: Context, sweepGroup: Boolean = false) {
        cancelScheduledLaundryTick(context.applicationContext)

        val id = activeLaundryNotificationId
        if (id != null) {
            NotificationManagerCompat.from(context).cancel(id)
            lastPostedAtMs.remove(id)
            activeLaundryNotificationId = null
            activeLaundryOrderId = null
            // 注意：不清 lastLaundryRequest。订单消失后补推完成态提醒还要用它；
            // 它只保留「最后一笔」的内存引用，进程重启即自然清空。
        }
        if (sweepGroup) {
            runCatching {
                val manager = context.getSystemService(NotificationManager::class.java)
                manager?.activeNotifications
                    ?.filter { it.notification?.group == GROUP_LAUNDRY_LIVE && it.isOngoing }
                    ?.forEach { status ->
                        NotificationManagerCompat.from(context).cancel(status.id)
                        lastPostedAtMs.remove(status.id)
                    }
            }.onFailure { err ->
                Log.w(TAG, "Failed to sweep stale laundry notifications", err)
            }
        }

        _laundryLiveActive.value = false
    }

    /**
     * 预约下一跳洗衣闹钟，返回**边界闹钟**实际预约的触发时刻（`null` 表示已收尾）。
     *
     * 复用与课程侧完全相同的双闹钟策略，只是 requestCode 换成
     * [LAUNDRY_TICK_REQUEST_CODE] / [LAUNDRY_BOUNDARY_REQUEST_CODE]：
     * - 边界闹钟钉在 `finishMillis + 1_000L`，走 `setExactAndAllowWhileIdle`，
     *   保证洗完那一刻准点把胶囊切成就绪提醒；
     * - 常规 60 秒刷新走普通 `setExact`，不占用 Doze 配额。
     *
     * 这里刻意不套用 [computeNextBoundaryTriggerAt]：洗衣只有一个终点、没有起点边界，
     * 套用会把「已过 finish 的前半段」也算成边界，语义反而绕。
     */
    internal fun scheduleNextLaundryTick(
        context: Context,
        request: LaundryLiveUpdateRequest,
        nowMillis: Long
    ): Long? {
        val finishMillis = request.finishMillis
        if (finishMillis <= 0L || nowMillis >= finishMillis) {
            cancelScheduledLaundryTick(context)
            return null
        }

        val boundaryTriggerAt = finishMillis + 1_000L
        // 距离洗完不足一个常规步进：不排常规 tick，只留边界闹钟
        val tickTriggerAt = if (nowMillis + PROGRESS_TICK_INTERVAL_MS < boundaryTriggerAt) {
            nowMillis + PROGRESS_TICK_INTERVAL_MS
        } else {
            null
        }

        runCatching {
            val alarmManager = context.getSystemService(AlarmManager::class.java)
            if (alarmManager == null) {
                Log.w(TAG, "AlarmManager unavailable, skip laundry progress tick")
                return null
            }
            val useExact = canScheduleExactAlarms(alarmManager)

            val boundaryPi = buildLaundryPendingIntent(
                context,
                PendingIntent.FLAG_UPDATE_CURRENT,
                request,
                LAUNDRY_BOUNDARY_REQUEST_CODE
            ) ?: return null
            var boundaryExact = false
            if (useExact) {
                boundaryExact = runCatching {
                    alarmManager.setExactAndAllowWhileIdle(
                        AlarmManager.RTC_WAKEUP,
                        boundaryTriggerAt,
                        boundaryPi
                    )
                    true
                }.getOrElse { err ->
                    Log.w(TAG, "Exact laundry boundary alarm rejected, fallback", err)
                    false
                }
            }
            if (!boundaryExact) {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, boundaryTriggerAt, boundaryPi)
            }

            var tickExact = false
            if (tickTriggerAt != null) {
                val tickPi = buildLaundryPendingIntent(
                    context,
                    PendingIntent.FLAG_UPDATE_CURRENT,
                    request,
                    LAUNDRY_TICK_REQUEST_CODE
                )
                if (tickPi != null) {
                    if (useExact) {
                        tickExact = runCatching {
                            alarmManager.setExact(AlarmManager.RTC_WAKEUP, tickTriggerAt, tickPi)
                            true
                        }.getOrElse { err ->
                            Log.w(TAG, "Exact laundry tick rejected, fallback", err)
                            false
                        }
                    }
                    if (!tickExact) {
                        alarmManager.set(AlarmManager.RTC_WAKEUP, tickTriggerAt, tickPi)
                    }
                }
            } else {
                cancelLaundryPendingIntent(context, alarmManager, LAUNDRY_TICK_REQUEST_CODE)
            }

            Log.i(
                TAG,
                "laundryTickScheduled orderId=${request.orderId} exact=$useExact " +
                    "boundaryExact=$boundaryExact tickExact=$tickExact " +
                    "boundaryTriggerAt=$boundaryTriggerAt nextTickAt=${tickTriggerAt ?: "none"}"
            )
        }.onFailure { err ->
            Log.w(TAG, "Failed to schedule laundry progress tick", err)
            return null
        }

        return boundaryTriggerAt
    }

    /** 撤掉洗衣侧的两类闹钟，不触碰课程侧的同名预约。 */
    internal fun cancelScheduledLaundryTick(context: Context) {
        runCatching {
            val alarmManager = context.getSystemService(AlarmManager::class.java)
            if (alarmManager == null) {
                Log.w(TAG, "AlarmManager unavailable, skip cancel laundry tick")
                return
            }
            cancelLaundryPendingIntent(context, alarmManager, LAUNDRY_TICK_REQUEST_CODE)
            cancelLaundryPendingIntent(context, alarmManager, LAUNDRY_BOUNDARY_REQUEST_CODE)
        }.onFailure { err ->
            Log.w(TAG, "Failed to cancel laundry progress tick", err)
        }
    }

    private fun cancelLaundryPendingIntent(
        context: Context,
        alarmManager: AlarmManager,
        requestCode: Int
    ) {
        val existing = buildLaundryPendingIntent(
            context,
            PendingIntent.FLAG_NO_CREATE,
            null,
            requestCode
        ) ?: return
        alarmManager.cancel(existing)
        existing.cancel()
    }

    /** 构建洗衣闹钟的 `PendingIntent`（action 与课程侧完全不同，双保险隔离）。 */
    private fun buildLaundryPendingIntent(
        context: Context,
        flags: Int,
        request: LaundryLiveUpdateRequest? = null,
        requestCode: Int = LAUNDRY_TICK_REQUEST_CODE
    ): PendingIntent? {
        val intent = Intent(context, LiveUpdateTickReceiver::class.java).apply {
            action = LiveUpdateTickReceiver.ACTION_LAUNDRY_PROGRESS_TICK
            setPackage(context.packageName)
            if (request != null) {
                putExtra(LiveUpdateTickReceiver.EXTRA_LAUNDRY_ORDER_ID, request.orderId)
                putExtra(LiveUpdateTickReceiver.EXTRA_LAUNDRY_DEVICE_TYPE, request.deviceTypeName)
                putExtra(LiveUpdateTickReceiver.EXTRA_LAUNDRY_DEVICE_NO, request.deviceNo)
                putExtra(LiveUpdateTickReceiver.EXTRA_LAUNDRY_STORE, request.storeName)
                putExtra(LiveUpdateTickReceiver.EXTRA_LAUNDRY_FINISH_MILLIS, request.finishMillis)
                putExtra(LiveUpdateTickReceiver.EXTRA_LAUNDRY_TOTAL_MS, request.totalDurationMs)
            }
        }
        return PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            flags or PendingIntent.FLAG_IMMUTABLE
        )
    }

    /**
     * 全部进行中订单都已消失时的收尾决策（纯函数，便于单测）。
     *
     * 为什么不能一律「撤胶囊」：边界闹钟可能被 ROM 拦掉，用户在洗完**之后**才打开 App，
     * 那一单已从 `runningOrders` 消失。此时若只撤胶囊，用户永远收不到「请尽快取衣」。
     *
     * @param trackedOrderId 上一次胶囊展示的订单（没有则为 null / <= 0）
     * @param runningOrderIds 本次拉取到的全部进行中订单 ID
     * @return true 表示应补推一次完成态提醒，false 表示只需静默撤下胶囊
     */
    fun shouldPostFinishedFallback(
        trackedOrderId: Long?,
        runningOrderIds: Collection<Long>
    ): Boolean {
        val tracked = trackedOrderId ?: return false
        if (tracked <= 0L) return false
        return tracked !in runningOrderIds
    }

    /**
     * 由最新一次拉取到的进行中订单同步洗衣胶囊（无进行中订单时撤下 ongoing 胶囊）。
     *
     * 供 `CampusAlertWorker` 与 `UjingViewModel` 共用：
     * - 开关未开 → 撤下；
     * - 无进行中订单 → 撤下 ongoing 胶囊，但**保留**已发出的一次性取衣提醒；
     * - 有进行中订单 → 以剩余时间最短的一笔为准推送，并把首次观测到的最大总时长
     *   写入 [AppPreferences] 轻缓存，保证进度单调递增。
     *
     * 纯本地：不发起任何网络请求，只消费调用方已拉取到的订单快照。
     */
    fun syncLaundryCapsuleFromOrders(
        context: Context,
        orders: List<UjingOrder>,
        remindersEnabled: Boolean,
        liveCapsuleEnabled: Boolean,
        nowMillis: Long = System.currentTimeMillis()
    ) {
        if (!remindersEnabled || !liveCapsuleEnabled) {
            cancelLaundryCountdown(context.applicationContext, sweepGroup = true)
            return
        }
        val active = orders
            .filter { it.orderId > 0L }
            .filter { it.remainingSecondsAt(nowMillis) > 0 }
            .minByOrNull { it.remainingSecondsAt(nowMillis) }

        if (active == null) {
            // 关键兜底：胶囊上那条订单已经从「进行中」里消失，但我们从没为它发过完成态提醒
            // （典型场景：边界闹钟被 ROM 拦掉，用户在洗完之后才打开 App）。此时补推一次，
            // 否则用户只会看到胶囊凭空消失、却收不到「请尽快取衣」。
            val pending = lastLaundryRequest
            if (pending != null &&
                shouldPostFinishedFallback(pending.orderId, orders.map { it.orderId })
            ) {
                finishLaundryCapsule(context.applicationContext, pending)
            } else {
                cancelLaundryCountdown(context.applicationContext, sweepGroup = true)
            }
            return
        }

        val finishMillis = active.estimatedEndMillis(nowMillis)
        if (finishMillis <= 0L) {
            cancelLaundryCountdown(context.applicationContext, sweepGroup = true)
            return
        }

        val prefs = runCatching { AppContainer.preferences }.getOrNull()
        val totalSeconds = prefs?.observeLaundryTotalSeconds(
            orderId = active.orderId,
            observedTotalSeconds = active.remainingSecondsAt(nowMillis)
        ) ?: active.remainingSecondsAt(nowMillis)

        postLaundryCountdown(
            context = context.applicationContext,
            request = LaundryLiveUpdateRequest(
                orderId = active.orderId,
                deviceTypeName = active.deviceTypeName,
                deviceNo = active.deviceNo,
                storeName = active.storeName,
                finishMillis = finishMillis,
                totalDurationMs = totalSeconds.coerceAtLeast(0) * 1_000L
            ),
            nowMillis = nowMillis,
            forceUpdate = true
        )
    }

    // -----------------------------------------------------------------------------------------
    // 快递待取实况通知（独立 ID / 独立分组，不占用学业实况位）
    // -----------------------------------------------------------------------------------------

    /**
     * 快递待取胶囊文案：`待取 N 件 · 驿站 取件码`。
     *
     * - 无待取包裹返回 null（调用方应撤下通知）；
     * - 展示最近到达的那一条的驿站与取件码，缺失时兜底「驿站」「取件码待补」；
     * - 纯函数，便于 JVM 单测直接断言。
     */
    fun composeParcelLiveText(pending: List<ParcelRecord>): String? {
        if (pending.isEmpty()) return null
        val first = pending.sortedWith(
            compareByDescending<ParcelRecord> { it.arrivedAt ?: 0L }
                .thenByDescending { it.updatedAt }
        ).first()
        val station = first.stationName?.trim().orEmpty().ifEmpty { "驿站" }
        val code = first.pickupCode?.trim().orEmpty().ifEmpty { "取件码待补" }
        return "待取 ${pending.size} 件 · $station $code"
    }

    /**
     * 同步快递待取实况通知：
     * - `pending` 为空 → 自动取消（全部核销归零后不会残留僵尸胶囊）；
     * - 有待取包裹 → 使用独立通知 ID 推送，点击深链直达亮码页；
     * - 未授予通知权限时安全降级为不推送。
     */
    fun syncParcelPending(context: Context, pending: List<ParcelRecord>): Boolean {
        if (pending.isEmpty()) {
            cancelParcelPending(context)
            return false
        }
        if (!ReminderNotifier.canPostNotifications(context)) {
            _parcelLiveActive.value = false
            return false
        }
        val text = composeParcelLiveText(pending) ?: return false
        ReminderNotifier.ensureChannels(context)

        val intent = Intent(context, MainActivity::class.java).apply {
            // 双保险：既走既有的一次性路由 Extra，也带 campuspocket://parcel/codes 深链。
            data = Uri.parse("campuspocket://parcel/codes")
            putExtra(MainActivity.EXTRA_OPEN_ROUTE, Routes.PARCEL_CODES)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            PARCEL_LIVE_NOTIFICATION_ID,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = NotificationCompat.Builder(context, ReminderNotifier.CHANNEL_PARCEL)
            .setSmallIcon(R.drawable.ic_launcher_frozen_monochrome)
            .setContentTitle("快递待取 · ${pending.size} 件")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setColor(COLOR_TEAL)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setGroup(GROUP_PARCEL_LIVE)
            // 独立实况位：ongoing 且只响一次，状态变化时静默覆盖
            .setOngoing(true)
            .setAutoCancel(false)
            .setOnlyAlertOnce(true)
            .setContentIntent(pendingIntent)
            .setRequestPromotedOngoing(true)

        var posted = false
        runCatching {
            NotificationManagerCompat.from(context)
                .notify(PARCEL_LIVE_NOTIFICATION_ID, builder.build())
            posted = true
        }.onFailure { err ->
            Log.w(TAG, "Failed to post parcel pending notification", err)
        }
        _parcelLiveActive.value = posted
        return posted
    }

    /** 撤下快递待取实况通知（不影响课程 / 考试 / 洗衣实况位）。 */
    fun cancelParcelPending(context: Context) {
        runCatching {
            NotificationManagerCompat.from(context).cancel(PARCEL_LIVE_NOTIFICATION_ID)
        }.onFailure { err ->
            Log.w(TAG, "Failed to cancel parcel pending notification", err)
        }
        _parcelLiveActive.value = false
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
        laundryProgressFloor.clear()
        activeNotificationId = null
        activeLaundryNotificationId = null
        activeLaundryOrderId = null
        lastLaundryRequest = null
        _liveNotificationActive.value = false
        _laundryLiveActive.value = false
        _parcelLiveActive.value = false
    }

    /** 清理某笔订单的进度地板（订单结束时调用，避免下一笔复用同一 orderId 时起点错乱）。 */
    internal fun forgetLaundryProgressFloor(orderId: Long) {
        laundryProgressFloor.remove(orderId)
    }

    internal fun stableNotificationId(uniqueKey: String): Int =
        ("live_course|$uniqueKey").hashCode() and 0x7fffffff

    /** 洗衣进行中胶囊的通知 ID：`live_laundry|` 前缀，与 `live_course|` 永不碰撞。 */
    internal fun laundryNotificationId(orderId: Long): Int =
        ("live_laundry|$orderId").hashCode() and 0x7fffffff

    /** 洗衣完成态（可划掉）通知的独立 ID：与 ongoing 胶囊刻意不同，保证能重新响铃。 */
    internal fun laundryFinishedNotificationId(orderId: Long): Int =
        ("live_laundry_done|$orderId").hashCode() and 0x7fffffff

    /** 洗衣完成态提醒的去重桶名（与课程 / 设备提醒分桶，互不挤占有界集合）。 */
    private const val BUCKET_LAUNDRY_DONE = "ujing_laundry_done"

    /** 结构化日志用的时钟格式化（`null` 表示无后续触发）。 */
    private fun formatClock(millis: Long?): String =
        if (millis == null || millis <= 0L) "none" else clockFormatter.format(Instant.ofEpochMilli(millis))
}
