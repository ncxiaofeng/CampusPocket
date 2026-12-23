package com.ecut.campuspocket.data.notifications

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.ecut.campuspocket.AppContainer
import com.ecut.campuspocket.MainActivity
import com.ecut.campuspocket.R
import com.ecut.campuspocket.data.remote.chaoxing.ChaoxingSign
import com.ecut.campuspocket.data.remote.chaoxing.ChaoxingTask
import com.ecut.campuspocket.navigation.Routes
import com.google.gson.JsonObject

object ReminderNotifier {

    const val CHANNEL_SIGN = "chaoxing_sign"
    const val CHANNEL_TASK = "chaoxing_task"
    const val CHANNEL_COURSE = "campus_course_live"
    const val CHANNEL_DEVICE_IDLE = "campus_device_idle"
    const val CHANNEL_ELECTRICITY_LOW = "campus_electricity_low"
    const val CHANNEL_GRADE = "campus_grade_new"
    const val CHANNEL_PARCEL = "campus_parcel_pending"

    private const val COLOR_TEAL = 0xFF0F766E.toInt()
    private const val COLOR_BLUE = 0xFF2563EB.toInt()
    private const val COLOR_AMBER = 0xFFD97706.toInt()

    /**
     * U净洗衣实况胶囊的强调色（与 798 / 电费提醒的蓝、琥珀区分开）。
     *
     * 公开给 [LiveUpdateManager] 复用，避免「洗衣蓝」在两个文件里各写一份色值后漂移。
     */
    const val COLOR_LAUNDRY_BLUE = 0xFF1D6FD6.toInt()

    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_SIGN,
                "学习通签到提醒",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "检测到进行中的课堂签到时提醒"
                enableVibration(true)
            }
        )
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_TASK,
                "学习通作业/考试提醒",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "发现新的待完成作业或考试时提醒"
            }
        )
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_COURSE,
                "课程课前提醒（实况胶囊）",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "上课前倒计时提醒，兼容原生实况胶囊 / 流体云 / 超级岛"
                enableVibration(true)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
        )
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_DEVICE_IDLE,
                "宿舍设备空闲与洗衣提醒",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "798 常用设备或 U净 洗衣房空闲、洗衣即将完成时提醒"
                enableVibration(true)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
        )
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ELECTRICITY_LOW,
                "宿舍电费低余额预警",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "宿舍电费余额低于设定阈值时提醒及时充值"
                enableVibration(true)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
        )
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_PARCEL,
                "快递待取提醒",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "驿站有待取包裹时展示独立实况通知，点击直达双平台身份码"
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
        )
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_GRADE,
                "教务新成绩提醒",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "后台检测到教务系统有新成绩公布时提醒"
                enableVibration(true)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
        )
    }

    fun notifySign(context: Context, sign: ChaoxingSign) {
        val title = "《${sign.courseName}》正在签到"
        val text = sign.title.ifBlank { "请尽快打开学习通完成签到" }
        post(
            context = context,
            channel = CHANNEL_SIGN,
            id = stableId("sign", sign.key),
            title = title,
            text = text,
            route = Routes.CHAOXING,
            highPriority = true,
            group = "chaoxing_sign",
            capsuleShortText = "签到中",
            accentColor = COLOR_BLUE
        )
    }

    fun notifyTask(context: Context, task: ChaoxingTask) {
        val label = if (task.type == "exam") "考试" else "作业"
        val title = "《${task.courseName}》有新的$label"
        val text = buildString {
            append(task.title)
            if (task.detail.isNotBlank()) append(" · ").append(task.detail)
        }
        post(
            context = context,
            channel = CHANNEL_TASK,
            id = stableId("task", task.key),
            title = title,
            text = text,
            route = Routes.CHAOXING,
            highPriority = false,
            group = "chaoxing_task"
        )
    }

    /**
     * 课前实时倒计时胶囊通知：委托给 [LiveUpdateManager] 走 Android 16 Promoted Ongoing 标准路径，
     * 到点（开课 / 下课边界）由精确闹钟准点切换阶段，下课后自动撤下。
     *
     * [endClock] / [endMillis] 带默认值以保持向后兼容：调用方未提供时按「开课 + 45 分钟」估算
     * 一个合法区间，保证 `LiveUpdateManager` 侧不会因 `endMillis <= startMillis` 而判定为非法快照
     * 并直接收尾（那样胶囊会卡在 00:00 不切「正在上课」）。
     */
    fun notifyUpcomingCourse(
        context: Context,
        uniqueKey: String,
        courseName: String,
        room: String,
        startClock: String,
        startMillis: Long,
        minutesLeft: Int,
        leadMinutes: Int = 15,
        endClock: String = "",
        endMillis: Long = startMillis + 45 * 60_000L
    ) {
        val useLiveCapsule = runCatching { AppContainer.preferences.liveCapsuleEnabled }.getOrDefault(true)
        if (useLiveCapsule) {
            LiveUpdateManager.postCourseCountdown(
                context = context,
                request = LiveUpdateManager.CourseLiveUpdateRequest(
                    uniqueKey = uniqueKey,
                    courseName = courseName,
                    room = room,
                    startClock = startClock,
                    endClock = endClock,
                    startMillis = startMillis,
                    endMillis = endMillis,
                    leadMinutes = leadMinutes,
                    minutesLeft = minutesLeft
                )
            )
            return
        }

        val cleanRoom = room.ifBlank { "教室待定" }
        val title = if (minutesLeft <= 1) {
            "即将上课 · $courseName"
        } else {
            "${minutesLeft}分钟后上课 · $courseName"
        }
        val text = "$startClock 开始 · $cleanRoom"
        val timeoutMs = ((startMillis - System.currentTimeMillis()).coerceAtLeast(0L) + 15 * 60_000L)
            .coerceIn(5 * 60_000L, 90 * 60_000L)

        post(
            context = context,
            channel = CHANNEL_COURSE,
            id = stableId("course", uniqueKey),
            title = title,
            text = text,
            route = Routes.SCHEDULE,
            highPriority = true,
            group = "campus_course",
            countdownEndMillis = startMillis,
            timeoutAfterMs = timeoutMs,
            ongoing = false,
            accentColor = COLOR_TEAL
        )
    }

    /**
     * 宿舍设备空闲 / 洗衣即将完成提醒（798 / U净 共用）。
     */
    fun notifyDeviceIdle(
        context: Context,
        uniqueKey: String,
        title: String,
        text: String,
        shortCapsule: String,
        route: String,
        countdownEndMillis: Long? = null
    ) {
        post(
            context = context,
            channel = CHANNEL_DEVICE_IDLE,
            id = stableId("device_idle", uniqueKey),
            title = title,
            text = text,
            route = route,
            highPriority = true,
            group = "campus_device_idle",
            capsuleShortText = shortCapsule,
            countdownEndMillis = countdownEndMillis,
            timeoutAfterMs = 20 * 60_000L,
            ongoing = false,
            accentColor = COLOR_BLUE
        )
    }

    /**
     * 宿舍电费低余额预警提醒。
     */
    fun notifyElectricityLow(
        context: Context,
        dateKey: String,
        balanceYuan: Double,
        thresholdYuan: Float
    ) {
        val balanceText = String.format("%.2f", balanceYuan)
        val title = "宿舍电费不足 · 剩余 ¥$balanceText"
        val text = "已低于您设置的 ¥${thresholdYuan.toInt()} 预警线，建议尽快购电避免断电"
        post(
            context = context,
            channel = CHANNEL_ELECTRICITY_LOW,
            id = stableId("elec_low", dateKey),
            title = title,
            text = text,
            route = Routes.ELECTRICITY,
            highPriority = true,
            group = "campus_electricity_low",
            capsuleShortText = "电费¥$balanceText",
            timeoutAfterMs = 6 * 60 * 60_000L,
            ongoing = false,
            accentColor = COLOR_AMBER
        )
    }

    /**
     * 教务「新成绩已公布」提醒。
     *
     * 标题固定为 `新成绩已公布 · ${courseName}`，正文按可用信息拼「成绩 / 学分 / 绩点」，
     * 点击直达成绩页 [Routes.GRADES]。
     *
     * @param uniqueKey 稳定去重键（成绩 `key`），同一门课重推时复用同一个通知 ID 覆盖上一条，
     *   而不是堆一排一模一样的通知。
     * @param score 成绩原文（可能是「优秀」这类五级制文本，也可能是百分制数字），空则不显示。
     * @param credit 学分；`<= 0` 时不显示。
     * @param gpa 绩点；`<= 0` 时不显示（0 绩点通常意味着未出分或不及格，展示容易误解）。
     */
    fun notifyNewGrade(
        context: Context,
        uniqueKey: String,
        courseName: String,
        score: String = "",
        credit: Double = 0.0,
        gpa: Double = 0.0
    ) {
        val name = courseName.trim().ifBlank { "教务成绩" }
        val text = buildString {
            val cleanScore = score.trim()
            if (cleanScore.isNotBlank()) {
                append("成绩 ").append(cleanScore)
            }
            if (credit > 0.0) {
                if (isNotEmpty()) append(" · ")
                append("学分 ").append("%.1f".format(credit))
            }
            if (gpa > 0.0) {
                if (isNotEmpty()) append(" · ")
                append("绩点 ").append("%.1f".format(gpa))
            }
            if (isEmpty()) append("点击查看本学期成绩详情")
        }
        post(
            context = context,
            channel = CHANNEL_GRADE,
            id = stableId("grade_new", uniqueKey),
            title = "新成绩已公布 · $name",
            text = text,
            route = Routes.GRADES,
            highPriority = true,
            group = "campus_grade_new",
            capsuleShortText = "新成绩",
            timeoutAfterMs = 12 * 60 * 60_000L,
            ongoing = false,
            accentColor = COLOR_TEAL
        )
    }

    /**
     * 供用户在设置页一键验证实况胶囊 / 流体云 / 灵动胶囊通知效果。
     */
    fun notifyTestLiveCapsule(context: Context): Boolean {
        if (!canPostNotifications(context)) return false
        val now = System.currentTimeMillis()
        val endMillis = now + 15 * 60_000L
        val outcome = LiveUpdateManager.postCourseCountdown(
            context = context,
            request = LiveUpdateManager.CourseLiveUpdateRequest(
                uniqueKey = "test_capsule_preview",
                courseName = "GNSS 原理与应用（实况测试）",
                room = "广兰校园 3-608",
                startClock = "14:00",
                startMillis = endMillis,
                leadMinutes = 15,
                minutesLeft = 15,
                forceUpdate = true
            ),
            nowMillis = now
        )
        return outcome != LiveUpdateManager.PostOutcome.PERMISSION_DENIED
    }

    fun canPostNotifications(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    private fun post(
        context: Context,
        channel: String,
        id: Int,
        title: String,
        text: String,
        route: String,
        highPriority: Boolean,
        group: String,
        capsuleShortText: String? = null,
        countdownEndMillis: Long? = null,
        timeoutAfterMs: Long? = null,
        ongoing: Boolean = false,
        accentColor: Int = COLOR_TEAL
    ) {
        if (!canPostNotifications(context)) return

        val intent = Intent(context, MainActivity::class.java).apply {
            putExtra(MainActivity.EXTRA_OPEN_ROUTE, route)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pending = PendingIntent.getActivity(
            context,
            id,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val useLiveCapsule = runCatching { AppContainer.preferences.liveCapsuleEnabled }.getOrDefault(true)
        val builder = NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_launcher_frozen_monochrome)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setColor(accentColor)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setPriority(
                if (highPriority) NotificationCompat.PRIORITY_HIGH
                else NotificationCompat.PRIORITY_DEFAULT
            )
            .setCategory(
                when {
                    countdownEndMillis != null -> NotificationCompat.CATEGORY_PROGRESS
                    highPriority -> NotificationCompat.CATEGORY_EVENT
                    else -> NotificationCompat.CATEGORY_REMINDER
                }
            )
            .setGroup(group)
            .setOngoing(ongoing)
            .setAutoCancel(!ongoing)
            .setContentIntent(pending)

        if (timeoutAfterMs != null && timeoutAfterMs > 0L) {
            builder.setTimeoutAfter(timeoutAfterMs)
        }

        if (useLiveCapsule && !capsuleShortText.isNullOrBlank()) {
            applyLiveCapsuleMetadata(
                builder = builder,
                title = title,
                text = text,
                shortText = capsuleShortText,
                countdownEndMillis = countdownEndMillis,
                accentColor = accentColor
            )
        }

        runCatching {
            NotificationManagerCompat.from(context).notify(id, builder.build())
        }
    }

    /**
     * 统一写入多品牌实况胶囊（Android 15/16 Live Updates、HyperOS 焦点通知/超级岛、
     * ColorOS 流体云、OriginOS 原子岛、MagicOS 灵动胶囊）标准扩展字段。
     *
     * 注：各国产厂商私有岛通道在未获取厂商商用白名单前会由系统决定是否聚合上岛；
     * 写入官方标准键在所有设备上均安全无害，并可稳定呈现带实时倒计时的锁屏高优卡片。
     */
    private fun applyLiveCapsuleMetadata(
        builder: NotificationCompat.Builder,
        title: String,
        text: String,
        shortText: String,
        countdownEndMillis: Long?,
        accentColor: Int
    ) {
        if (countdownEndMillis != null && countdownEndMillis > System.currentTimeMillis()) {
            builder
                .setWhen(countdownEndMillis)
                .setShowWhen(true)
                .setUsesChronometer(true)
                .setChronometerCountDown(true)
        }

        val extras = Bundle().apply {
            // Android 16 (API 36) / Android 15+ Live Updates 原生实况胶囊官方键
            putBoolean("android.requestPromotedOngoing", true)
            putString("android.shortCriticalText", shortText.take(14))

            // HyperOS 焦点通知 / 澎湃超级岛标准协议载荷（支持的系统或放行环境自动识别）
            putBoolean("miui.focus.enable", true)
            putString(
                "miui.focus.param",
                buildHyperOsFocusParam(
                    title = title,
                    content = text,
                    shortText = shortText,
                    accentColorHex = String.format("#%06X", 0xFFFFFF and accentColor)
                )
            )
        }
        builder.addExtras(extras)
    }

    internal fun buildHyperOsFocusParam(
        title: String,
        content: String,
        shortText: String,
        accentColorHex: String
    ): String {
        val baseInfo = JsonObject().apply {
            addProperty("type", 1)
            addProperty("title", title.take(24))
            addProperty("content", content.take(40))
            addProperty("subTitle", shortText.take(14))
            addProperty("colorTitle", accentColorHex)
        }
        val paramV2 = JsonObject().apply {
            addProperty("business", "campus_pocket")
            addProperty("ticker", shortText.take(14))
            add("baseInfo", baseInfo)
            addProperty("enableFloat", true)
        }
        return JsonObject().apply {
            add("param_v2", paramV2)
        }.toString()
    }

    private fun stableId(prefix: String, key: String): Int =
        (prefix + "|" + key).hashCode() and 0x7fffffff
}
