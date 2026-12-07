package com.ecut.campuspocket.data.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.ecut.campuspocket.AppContainer

/**
 * 实况通知进度推进的轻量内部接收器（免权限、免前台服务）。
 *
 * 背景：`NotificationCompat.ProgressStyle` 的进度值是构建通知时写死的静态快照。
 * 系统只会让 `Chronometer` 自己跳秒，不会替我们推进进度条；退后台后 `CoroutineScope.delay()`
 * 会被冻结、`WorkManager` 最小周期 15 分钟且同样被节流，于是出现「秒数在跳、进度条冻住」的错位。
 *
 * 这里由 [LiveUpdateManager] 用 `AlarmManager` 链式单次闹钟每 60 秒（以及开课 / 下课边界）
 * 唤起本接收器，按真实墙钟重算进度并以同一 notificationId 覆盖 `notify()`（`setOnlyAlertOnce` 静默），
 * 在课程结束时准点撤下通知、终止后续预约。
 *
 * 约束：
 * - 本接收器可能唤醒冷进程，所有外部输入都要做空值 / 异常防护；
 * - 不做网络请求、不启动前台服务、不读取课程表数据库，只按 intent 里携带的快照重算进度。
 */
class LiveUpdateTickReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        // 冷启动唤醒时 AppContainer 可能尚未完成初始化，任何异常都只记录并退出，绝不抛给系统
        runCatching {
            handleTick(context.applicationContext, intent)
        }.onFailure { err ->
            Log.w(TAG, "Live update tick failed", err)
        }
    }

    private fun handleTick(appContext: Context, intent: Intent?) {
        if (intent == null || intent.action != ACTION_PROGRESS_TICK) return

        // 开关关闭（或冷进程读不到偏好）时立即收尾，不再预约后续跳，避免后台空转
        val prefs = runCatching { AppContainer.preferences }.getOrNull()
        val remindersEnabled = prefs?.courseReminders == true
        val capsuleEnabled = prefs?.liveCapsuleEnabled == true

        val uniqueKey = intent.getStringExtra(EXTRA_UNIQUE_KEY).orEmpty()
        val startMillis = intent.getLongExtra(EXTRA_START_MILLIS, 0L)
        val endMillis = intent.getLongExtra(EXTRA_END_MILLIS, 0L)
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
            "liveUpdateTick decision=$decision courseName=${intent.getStringExtra(EXTRA_COURSE_NAME)} " +
                "start=$startMillis end=$endMillis now=$now"
        )

        when (decision) {
            // 开关关闭 / 快照非法 / 已下课：一律收尾（撤通知 + 撤闹钟），绝不空转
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
            forceUpdate = true
        )

        // postCourseCountdown 成功后内部会链式预约下一跳；失败则由系统侧保持现状，不再空转
        LiveUpdateManager.postCourseCountdown(
            context = appContext,
            request = request,
            nowMillis = now
        )
    }

    companion object {
        private const val TAG = "LiveUpdateTickReceiver"

        /** 本接收器唯一处理的内部动作（非导出的显式广播）。 */
        const val ACTION_PROGRESS_TICK = "com.ecut.campuspocket.action.LIVE_UPDATE_PROGRESS_TICK"

        const val EXTRA_UNIQUE_KEY = "com.ecut.campuspocket.extra.LIVE_UNIQUE_KEY"
        const val EXTRA_COURSE_NAME = "com.ecut.campuspocket.extra.LIVE_COURSE_NAME"
        const val EXTRA_ROOM = "com.ecut.campuspocket.extra.LIVE_ROOM"
        const val EXTRA_START_CLOCK = "com.ecut.campuspocket.extra.LIVE_START_CLOCK"
        const val EXTRA_END_CLOCK = "com.ecut.campuspocket.extra.LIVE_END_CLOCK"
        const val EXTRA_START_MILLIS = "com.ecut.campuspocket.extra.LIVE_START_MILLIS"
        const val EXTRA_END_MILLIS = "com.ecut.campuspocket.extra.LIVE_END_MILLIS"
        const val EXTRA_LEAD_MINUTES = "com.ecut.campuspocket.extra.LIVE_LEAD_MINUTES"

        /** 与 UI 默认值一致：课前 30 分钟开始展示实况倒计时。 */
        internal const val DEFAULT_LEAD_MINUTES = 30
    }
}
