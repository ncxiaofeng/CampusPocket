package com.ecut.campuspocket.data.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.ecut.campuspocket.AppContainer
import com.ecut.campuspocket.widget.WidgetRefresher

/**
 * 实况通知进度推进的轻量内部接收器（免权限、免前台服务）。
 *
 * 背景：`NotificationCompat.ProgressStyle` 的进度值是构建通知时写死的静态快照。
 * 系统只会让 `Chronometer` 自己跳秒，不会替我们推进进度条；退后台后 `CoroutineScope.delay()`
 * 会被冻结、`WorkManager` 最小周期 15 分钟且同样被节流，于是出现「秒数在跳、进度条冻住」的错位。
 *
 * 这里由 [LiveUpdateManager] 用 `AlarmManager` 链式单次闹钟每 60 秒（以及阶段边界）
 * 唤起本接收器，按真实墙钟重算进度并以同一 notificationId 覆盖 `notify()`（`setOnlyAlertOnce` 静默），
 * 在结束时准点撤下通知、终止后续预约。
 *
 * ## 两条完全独立的处理链路
 *
 * | Action | 实况位 | 分组 | 闹钟 requestCode |
 * |---|---|---|---|
 * | [ACTION_PROGRESS_TICK] | 学业（课程 / 考试） | `campus_course` | 20260706 / 20260707 |
 * | [ACTION_LAUNDRY_PROGRESS_TICK] | U净洗衣 | `campus_laundry` | 20260708 / 20260709 |
 *
 * 两条链路共用本接收器（少一个清单声明、少一份冷启动开销），但**互不触碰**对方的
 * 通知 ID、分组与闹钟：课程 tick 收尾时只撤课程胶囊，洗衣 tick 收尾时只撤洗衣胶囊。
 *
 * 约束：
 * - 本接收器可能唤醒冷进程，所有外部输入都要做空值 / 异常防护；
 * - 不做网络请求、不启动前台服务、不读取课表数据库，只按 intent 里携带的快照重算进度。
 */
class LiveUpdateTickReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        // 冷启动唤醒时 AppContainer 可能尚未完成初始化，任何异常都只记录并退出，绝不抛给系统
        runCatching {
            when (intent?.action) {
                ACTION_PROGRESS_TICK -> handleCourseTick(context.applicationContext, intent)
                ACTION_LAUNDRY_PROGRESS_TICK -> handleLaundryTick(context.applicationContext, intent)
                else -> Unit
            }
        }.onFailure { err ->
            Log.w(TAG, "Live update tick failed action=${intent?.action}", err)
        }
        // 无论哪条链路，本接收器被拉起的时机恰好都是「课堂 / 洗衣状态可能刚发生变化」：
        // 开课、下课、洗衣完成，都是桌面小组件该换一行字的时刻。
        // 放在 runCatching 之外、但同样用 runCatching 兜住：刷新失败绝不能影响胶囊收尾。
        runCatching { WidgetRefresher.refreshAll(context.applicationContext) }
    }

    // -----------------------------------------------------------------------------------------
    // 学业实况位（课程 / 考试共用，靠 isExam 区分样式与落点）
    // -----------------------------------------------------------------------------------------

    private fun handleCourseTick(appContext: Context, intent: Intent) {
        // 开关关闭（或冷进程读不到偏好）时立即收尾，不再预约后续跳，避免后台空转
        val prefs = runCatching { AppContainer.preferences }.getOrNull()
        val remindersEnabled = prefs?.courseReminders == true
        val capsuleEnabled = prefs?.liveCapsuleEnabled == true

        val uniqueKey = intent.getStringExtra(EXTRA_UNIQUE_KEY).orEmpty()
        val startMillis = intent.getLongExtra(EXTRA_START_MILLIS, 0L)
        val endMillis = intent.getLongExtra(EXTRA_END_MILLIS, 0L)
        // 考试标记 / 座位号从快照里恢复：冷启动时接收器没有数据库可查，
        // 漏了这两项就会把绯红考试胶囊退化成普通课程的青绿样式。
        val isExam = intent.getBooleanExtra(EXTRA_IS_EXAM, false)
        val seatNo = intent.getStringExtra(EXTRA_SEAT_NO).orEmpty()
        val now = System.currentTimeMillis()

        val decision = LiveUpdateManager.resolveTickDecision(
            nowMillis = now,
            startMillis = startMillis,
            endMillis = endMillis,
            remindersEnabled = remindersEnabled,
            liveCapsuleEnabled = capsuleEnabled
        )

        Log.i(
            TAG,
            "liveUpdateTick decision=$decision isExam=$isExam " +
                "courseName=${intent.getStringExtra(EXTRA_COURSE_NAME)} " +
                "start=$startMillis end=$endMillis now=$now"
        )

        when (decision) {
            // 开关关闭 / 快照非法 / 已结束：一律收尾（撤通知 + 撤闹钟），绝不空转
            LiveUpdateManager.TickDecision.DISABLED,
            LiveUpdateManager.TickDecision.INVALID,
            LiveUpdateManager.TickDecision.COURSE_FINISHED -> {
                LiveUpdateManager.cancelActiveCourseCountdown(appContext)
                return
            }

            LiveUpdateManager.TickDecision.UPCOMING,
            LiveUpdateManager.TickDecision.IN_PROGRESS -> Unit
        }

        if (uniqueKey.isBlank()) {
            // 防御：无 key 无法定位通知，直接收尾而不是发一条无名胶囊
            LiveUpdateManager.cancelActiveCourseCountdown(appContext)
            return
        }

        val isInClass = decision == LiveUpdateManager.TickDecision.IN_PROGRESS
        val minsLeft = if (isInClass) {
            ((endMillis - now) + 59_999L) / 60_000L
        } else {
            ((startMillis - now) + 59_999L) / 60_000L
        }

        val request = LiveUpdateManager.CourseLiveUpdateRequest(
            uniqueKey = uniqueKey,
            courseName = intent.getStringExtra(EXTRA_COURSE_NAME).orEmpty(),
            room = intent.getStringExtra(EXTRA_ROOM).orEmpty(),
            startClock = intent.getStringExtra(EXTRA_START_CLOCK).orEmpty(),
            endClock = intent.getStringExtra(EXTRA_END_CLOCK).orEmpty(),
            startMillis = startMillis,
            endMillis = endMillis,
            leadMinutes = intent.getIntExtra(EXTRA_LEAD_MINUTES, DEFAULT_LEAD_MINUTES),
            minutesLeft = minsLeft.toInt().coerceAtLeast(0),
            isInClass = isInClass,
            // 闹钟回调本身就是低频事件（60s），强制刷新以绕过节流，确保进度条真的前进
            forceUpdate = true,
            isExam = isExam,
            seatNo = seatNo
        )

        // postCourseCountdown 成功后内部会链式预约下一跳；失败则由系统侧保持现状，不再空转
        LiveUpdateManager.postCourseCountdown(
            context = appContext,
            request = request,
            nowMillis = now
        )
    }

    // -----------------------------------------------------------------------------------------
    // U净洗衣实况（独立分组 / 独立闹钟 / 独立通知 ID）
    // -----------------------------------------------------------------------------------------

    private fun handleLaundryTick(appContext: Context, intent: Intent) {
        val prefs = runCatching { AppContainer.preferences }.getOrNull()
        val remindersEnabled = prefs?.deviceIdleReminders == true
        val capsuleEnabled = prefs?.liveCapsuleEnabled == true

        val orderId = intent.getLongExtra(EXTRA_LAUNDRY_ORDER_ID, 0L)
        val finishMillis = intent.getLongExtra(EXTRA_LAUNDRY_FINISH_MILLIS, 0L)
        val totalMs = intent.getLongExtra(EXTRA_LAUNDRY_TOTAL_MS, 0L)
        val now = System.currentTimeMillis()

        val decision = LiveUpdateManager.resolveLaundryDecision(
            nowMillis = now,
            finishMillis = finishMillis,
            remindersEnabled = remindersEnabled,
            liveCapsuleEnabled = capsuleEnabled
        )

        Log.i(
            TAG,
            "laundryUpdateTick decision=$decision orderId=$orderId " +
                "finish=$finishMillis total=$totalMs now=$now"
        )

        // 到点：先撤 ongoing 胶囊与双闹钟，再推一次性取衣提醒（按 orderId 去重防反复响铃）
        if (decision == LiveUpdateManager.LaundryDecision.FINISHED) {
            LiveUpdateManager.finishLaundryCapsule(
                context = appContext,
                request = LiveUpdateManager.LaundryLiveUpdateRequest(
                    orderId = orderId,
                    deviceTypeName = intent.getStringExtra(EXTRA_LAUNDRY_DEVICE_TYPE).orEmpty(),
                    deviceNo = intent.getStringExtra(EXTRA_LAUNDRY_DEVICE_NO).orEmpty(),
                    storeName = intent.getStringExtra(EXTRA_LAUNDRY_STORE).orEmpty(),
                    finishMillis = finishMillis,
                    totalDurationMs = totalMs
                )
            )
            return
        }

        // 开关关闭 / 快照非法：只撤洗衣胶囊，绝不碰课程与考试胶囊
        if (decision == LiveUpdateManager.LaundryDecision.DISABLED ||
            decision == LiveUpdateManager.LaundryDecision.INVALID
        ) {
            LiveUpdateManager.cancelLaundryCountdown(appContext, sweepGroup = true)
            return
        }

        if (orderId <= 0L) {
            LiveUpdateManager.cancelLaundryCountdown(appContext, sweepGroup = true)
            return
        }

        val request = LiveUpdateManager.LaundryLiveUpdateRequest(
            orderId = orderId,
            deviceTypeName = intent.getStringExtra(EXTRA_LAUNDRY_DEVICE_TYPE).orEmpty(),
            deviceNo = intent.getStringExtra(EXTRA_LAUNDRY_DEVICE_NO).orEmpty(),
            storeName = intent.getStringExtra(EXTRA_LAUNDRY_STORE).orEmpty(),
            finishMillis = finishMillis,
            totalDurationMs = totalMs
        )
        LiveUpdateManager.postLaundryCountdown(
            context = appContext,
            request = request,
            nowMillis = now,
            // 闹钟回调本身就是低频事件，强制刷新以绕过节流，确保进度条真的前进
            forceUpdate = true
        )
    }

    companion object {
        private const val TAG = "LiveUpdateTickReceiver"

        /** 学业实况（课程 / 考试）进度推进的内部动作（非导出的显式广播）。 */
        const val ACTION_PROGRESS_TICK = "com.ecut.campuspocket.action.LIVE_UPDATE_PROGRESS_TICK"

        /**
         * U净洗衣实况进度推进的内部动作。
         *
         * 刻意与 [ACTION_PROGRESS_TICK] 使用不同 action（而不是靠 extras 里的一个布尔标记区分）：
         * `PendingIntent` 的身份包含 action，两条链路的 action 不同 → 即便某次 requestCode
         * 被误写成相同值，洗衣闹钟也无法覆盖课程闹钟，形成第二层隔离保险。
         */
        const val ACTION_LAUNDRY_PROGRESS_TICK =
            "com.ecut.campuspocket.action.LAUNDRY_LIVE_UPDATE_PROGRESS_TICK"

        const val EXTRA_UNIQUE_KEY = "com.ecut.campuspocket.extra.LIVE_UNIQUE_KEY"
        const val EXTRA_COURSE_NAME = "com.ecut.campuspocket.extra.LIVE_COURSE_NAME"
        const val EXTRA_ROOM = "com.ecut.campuspocket.extra.LIVE_ROOM"
        const val EXTRA_START_CLOCK = "com.ecut.campuspocket.extra.LIVE_START_CLOCK"
        const val EXTRA_END_CLOCK = "com.ecut.campuspocket.extra.LIVE_END_CLOCK"
        const val EXTRA_START_MILLIS = "com.ecut.campuspocket.extra.LIVE_START_MILLIS"
        const val EXTRA_END_MILLIS = "com.ecut.campuspocket.extra.LIVE_END_MILLIS"
        const val EXTRA_LEAD_MINUTES = "com.ecut.campuspocket.extra.LIVE_LEAD_MINUTES"

        /** 考试标记（true = 绯红考试胶囊，点击落 `Routes.EXAMS`）。 */
        const val EXTRA_IS_EXAM = "com.ecut.campuspocket.extra.LIVE_IS_EXAM"

        /** 考试座位号；空串表示不拼接「号座」。 */
        const val EXTRA_SEAT_NO = "com.ecut.campuspocket.extra.LIVE_SEAT_NO"

        const val EXTRA_LAUNDRY_ORDER_ID = "com.ecut.campuspocket.extra.LAUNDRY_ORDER_ID"
        const val EXTRA_LAUNDRY_DEVICE_TYPE = "com.ecut.campuspocket.extra.LAUNDRY_DEVICE_TYPE"
        const val EXTRA_LAUNDRY_DEVICE_NO = "com.ecut.campuspocket.extra.LAUNDRY_DEVICE_NO"
        const val EXTRA_LAUNDRY_STORE = "com.ecut.campuspocket.extra.LAUNDRY_STORE"
        const val EXTRA_LAUNDRY_FINISH_MILLIS = "com.ecut.campuspocket.extra.LAUNDRY_FINISH_MILLIS"
        const val EXTRA_LAUNDRY_TOTAL_MS = "com.ecut.campuspocket.extra.LAUNDRY_TOTAL_MS"

        /** 与 UI 默认值一致：课前 30 分钟开始展示实况倒计时。 */
        internal const val DEFAULT_LEAD_MINUTES = 30
    }
}
