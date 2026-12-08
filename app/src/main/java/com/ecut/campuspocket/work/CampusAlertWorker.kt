package com.ecut.campuspocket.work

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.ecut.campuspocket.AppContainer
import com.ecut.campuspocket.data.ClassTimes
import com.ecut.campuspocket.data.grades.GradeAlertDiff
import com.ecut.campuspocket.data.notifications.LiveCapsulePlanner
import com.ecut.campuspocket.data.notifications.LiveUpdateManager
import com.ecut.campuspocket.data.notifications.ReminderNotifier
import com.ecut.campuspocket.data.schedule.ScheduleAdjustments
import com.ecut.campuspocket.navigation.Routes
import com.ecut.campuspocket.network.CampusEndpoints
import com.ecut.campuspocket.widget.WidgetRefresher
import kotlinx.coroutines.flow.first
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.util.concurrent.TimeUnit

/**
 * 校园主动提醒统一后台巡检（每 15 分钟一次）：
 * 1. 课前倒计时提醒（纯本地课表 + 调休表，零网络耗时）；
 * 2. 798 常用设备 & U净常用洗衣房空闲 / 洗衣即将完成提醒（仅“忙→闲”或临近结束触发，防轰炸）；
 * 3. 宿舍电费低余额预警（每天最多提醒一次）。
 */
class CampusAlertWorker(
    context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val prefs = AppContainer.preferences
        if (!ReminderNotifier.canPostNotifications(applicationContext)) {
            return Result.success()
        }

        // 实况胶囊总开关关闭：先把两条 ongoing 胶囊连闹钟一起撤干净。
        // 注意不能直接 return —— 开关只影响胶囊形态，课前提醒 / 洗衣即将完成这些
        // 「一次性可划掉提醒」仍会以普通通知形式发出（各自独立通知 ID，互不覆盖）。
        if (!prefs.liveCapsuleEnabled) {
            runCatching { LiveUpdateManager.cancelActiveCourseCountdown(applicationContext) }
            runCatching { LiveUpdateManager.cancelLaundryCountdown(applicationContext, sweepGroup = true) }
        }

        if (prefs.courseReminders) {
            runCatching { checkUpcomingCourses() }
        } else {
            // 课程 / 考试提醒总开关关闭：撤下学业实况位胶囊与闹钟，避免关掉开关后胶囊赖着不走
            runCatching { LiveUpdateManager.cancelActiveCourseCountdown(applicationContext) }
        }
        if (prefs.electricityLowAlertEnabled) {
            runCatching { checkElectricityLowAlert(applicationContext) }
        }
        if (prefs.deviceIdleReminders) {
            runCatching { checkDeviceIdleReminders() }
        } else {
            // 设备 / 洗衣提醒开关关闭：撤下洗衣胶囊与其双闹钟（已发出的一次性取衣提醒保留）
            runCatching { LiveUpdateManager.cancelLaundryCountdown(applicationContext, sweepGroup = true) }
        }
        // 教务出分主动提醒：全程静默执行，任何失败（含会话过期 / 网络异常）一律吞掉，
        // 绝不因为后台巡检失败而打扰用户。
        if (prefs.gradeReminders) {
            runCatching { checkNewGrades() }
        }
        // 本轮巡检可能已经更新了奖励/课表/电费/洗衣房相关状态：
        // 让桌面小组件在巡检收尾时统一重绘一次，避免「后台数据是新的、桌面还是半小时前的」。
        // 刷新本身是发广播 + 后台查询，不占用本 Worker 的剩余执行时间。
        runCatching { WidgetRefresher.refreshAll(applicationContext) }
        return Result.success()
    }

    /**
     * 教务出分主动提醒。
     *
     * ## 为什么每一步都要「先判后做」
     *
     * 1. **冷却先行**：[GRADE_CHECK_COOLDOWN_MS] 内直接返回，避免 15 分钟一轮的巡检
     *    把教务接口打成压力源（期末出分高峰尤其容易触发风控）。
     * 2. **会话先行**：没有任何教务 / CAS 会话时直接返回 —— 后台 Worker 拿不到凭据，
     *    继续往下走只会白跑一次网络请求并拖长巡检耗时。
     * 3. **增量对比**：先快照同步**前**的本地 key 集合，再静默拉取，最后对比，
     *    这样「新出分」才有意义；顺序颠倒会把全部成绩都当成新增。
     * 4. **首次基线**：本机已有旧成绩时不推通知，只登记（见 [GradeAlertDiff]）。
     *
     * 时间戳 `gradeCheckLastAt` 只在**同步尝试结束后**写入（成功与否都写），
     * 否则一旦教务持续失败，每轮都会重试并持续消耗流量。
     */
    private suspend fun checkNewGrades() {
        val prefs = AppContainer.preferences
        val now = System.currentTimeMillis()
        if (now - prefs.gradeCheckLastAt < GRADE_CHECK_COOLDOWN_MS) return

        // 没有任何教务 / CAS 会话：后台无法读取成绩，直接跳过（不写时间戳，
        // 让用户下次登录后第一轮巡检就能立刻检查）。
        if (!hasGradeSession()) return

        val gradeRepository = AppContainer.gradeRepository
        val existingKeys = runCatching {
            gradeRepository.observeGrades().first().map { it.key }.toSet()
        }.getOrElse { emptySet() }

        val syncResult = runCatching { AppContainer.jwSyncManager.syncGrades() }.getOrNull()
        // 无论成功失败都记录本次尝试时间：避免失败时每轮都重试并反复打教务接口。
        prefs.gradeCheckLastAt = System.currentTimeMillis()
        // 同步失败 / 会话过期：静默吞掉，不推送、不改基线（基线留给下次成功时建立）。
        if (syncResult == null || syncResult.isFailure) return

        val latest = runCatching {
            gradeRepository.observeGrades().first()
        }.getOrElse { return }
        if (latest.isEmpty()) return

        val plan = GradeAlertDiff.plan(
            existingKeys = existingKeys,
            latestGrades = latest,
            seeded = prefs.gradeAlertsSeeded,
            alreadyNotifiedKeys = prefs.notifiedKeys(BUCKET_GRADE)
        )

        // 首次基线：把这批存量成绩全部登记为已通知，本轮不推任何通知。
        if (plan.seedKeys.isNotEmpty()) {
            plan.seedKeys.forEach { prefs.markNotified(BUCKET_GRADE, it) }
            prefs.gradeAlertsSeeded = true
            return
        }
        if (plan.notifyGrades.isEmpty()) {
            // 没有新增但同步成功：说明基线已经隐含建立（例如旧版本没有 seed 标记），
            // 这里补写一次，避免后续反复走首次基线分支。
            if (!prefs.gradeAlertsSeeded) prefs.gradeAlertsSeeded = true
            return
        }

        // 真正的增量推送：逐条 markNotified 再去重，markNotified 返回 false 说明别的路径
        //（前台成绩页手动同步 / 上一轮巡检）已经推过，这里直接跳过。
        plan.notifyGrades.forEach { grade ->
            if (prefs.markNotified(BUCKET_GRADE, grade.key)) {
                ReminderNotifier.notifyNewGrade(
                    context = applicationContext,
                    uniqueKey = grade.key,
                    courseName = grade.courseName,
                    score = grade.score,
                    credit = grade.credit,
                    gpa = grade.gpa
                )
            }
        }
        prefs.gradeAlertsSeeded = true
    }

    /**
     * 后台巡检时判断「是否存在可用于拉取成绩的会话」。
     *
     * 教务走 CAS 换票：真正决定能否读取成绩的是统一认证主凭据
     * （[CampusEndpoints.SYSTEM_CAS_MASTER] 的 CASTGC），以及显式保存的
     * 教务直连 / 零信任代理会话。三者任一存在都值得尝试一次静默同步。
     */
    private suspend fun hasGradeSession(): Boolean {
        val auth = AppContainer.authRepository
        val candidates = listOf(
            CampusEndpoints.SYSTEM_CAS_MASTER,
            CampusEndpoints.SYSTEM_JW,
            CampusEndpoints.SYSTEM_JW_PROXY
        )
        return candidates.any { systemId ->
            runCatching { auth.getCredential(systemId) != null }.getOrDefault(false)
        }
    }

    private suspend fun checkUpcomingCourses() {
        val prefs = AppContainer.preferences
        val leadMin = prefs.courseRemindLeadMinutes
        val today = LocalDate.now()
        val nowTime = LocalTime.now()
        val nowMillis = System.currentTimeMillis()
        val zone = ZoneId.systemDefault()

        // ---- 考试优先：距开考 <= 60 分钟或考试进行中时，考试胶囊严格压制普通课程胶囊 ----
        // 考试与课程共用同一块「学业实况位」（GROUP_COURSE_LIVE + 同一对闹钟），
        // 所以这里必须先判考试并**提前返回**，绝不能再往下走课程分支。
        val exams = runCatching { AppContainer.examRepository.observeExams().first() }
            .getOrDefault(emptyList())
        val examSelection = LiveCapsulePlanner.selectExamLive(exams, nowMillis, zone)
        if (examSelection != null) {
            if (prefs.liveCapsuleEnabled) {
                LiveUpdateManager.postCourseCountdown(
                    context = applicationContext,
                    request = LiveCapsulePlanner.toCourseRequest(examSelection),
                    nowMillis = nowMillis
                )
            } else {
                LiveUpdateManager.cancelActiveCourseCountdown(applicationContext)
            }
            return
        }

        val courses = AppContainer.scheduleRepository.observeCourses().first()
        if (courses.isEmpty()) {
            LiveUpdateManager.cancelActiveCourseCountdown(applicationContext)
            return
        }

        val adjustments = AppContainer.scheduleAdjustments.adjustments.value
            .associateBy { it.targetDate }
        val todayCourses = ScheduleAdjustments.resolveDayCourses(courses, today, adjustments)
        if (todayCourses.isEmpty()) {
            LiveUpdateManager.cancelActiveCourseCountdown(applicationContext)
            return
        }

        var hasActiveLiveCourse = false
        for (resolved in todayCourses) {
            val course = resolved.course
            val period = if (course.startPeriod > 0) {
                course.startPeriod
            } else {
                (course.startSlot - 1) * 2 + 1
            }
            val endPeriod = if (course.endPeriod > 0) {
                course.endPeriod
            } else {
                period + (course.slotSpan * 2) - 1
            }
            val startStr = ClassTimes.startTime(period) ?: continue
            val endStr = ClassTimes.endTime(endPeriod) ?: ""
            val startTime = parseClock(startStr) ?: continue
            val endTime = parseClock(endStr) ?: startTime.plusMinutes(45)
            val startMillis = LocalDateTime.of(today, startTime).atZone(zone).toInstant().toEpochMilli()
            val endMillis = LocalDateTime.of(today, endTime).atZone(zone).toInstant().toEpochMilli()
            val fullRoom = listOf(course.campus, course.room)
                .filter { it.isNotBlank() }
                .joinToString(" ")
            val key = "${today}|${course.title}|$period"

            if (!nowTime.isBefore(startTime) && nowTime.isBefore(endTime)) {
                // 上课中：切换为「正在上课 / 距下课 X 分」并倒计时到下课时间
                hasActiveLiveCourse = true
                if (prefs.liveCapsuleEnabled) {
                    LiveUpdateManager.postCourseCountdown(
                        context = applicationContext,
                        request = LiveUpdateManager.CourseLiveUpdateRequest(
                            uniqueKey = key,
                            courseName = course.title,
                            room = fullRoom,
                            startClock = startStr,
                            endClock = endStr,
                            startMillis = startMillis,
                            endMillis = endMillis,
                            leadMinutes = leadMin,
                            minutesLeft = 0,
                            isInClass = true
                        )
                    )
                }
                continue
            }

            val minutesUntil = java.time.Duration.between(nowTime, startTime).toMinutes().toInt()
            if (minutesUntil in 0..leadMin) {
                hasActiveLiveCourse = true
                if (prefs.markNotified(BUCKET_COURSE, key) || prefs.liveCapsuleEnabled) {
                    ReminderNotifier.notifyUpcomingCourse(
                        context = applicationContext,
                        uniqueKey = key,
                        courseName = course.title,
                        room = fullRoom,
                        startClock = startStr,
                        startMillis = startMillis,
                        minutesLeft = minutesUntil,
                        leadMinutes = leadMin,
                        // 透传已算好的真实下课时间：缺少 endMillis 会让快照被判为非法区间，
                        // 胶囊到点无法切换到「正在上课」
                        endClock = endStr,
                        endMillis = endMillis
                    )
                }
            }
        }

        if (!hasActiveLiveCourse) {
            LiveUpdateManager.cancelActiveCourseCountdown(applicationContext)
        }
    }

    private suspend fun checkDeviceIdleReminders() {
        val prefs = AppContainer.preferences

        // 1. 慧生活 798：最多巡检前 4 台常用设备，从「使用中」变为「空闲」时提醒
        val huiRepo = AppContainer.huiLifeRepository
        if (huiRepo.hasApp() || huiRepo.hasAccount()) {
            val dashboard = huiRepo.loadDashboard().getOrNull()
            if (dashboard != null && dashboard.devices.isNotEmpty()) {
                val previousBusy = prefs.lastBusyHuiLifeDeviceIds
                val nowBusy = mutableSetOf<String>()
                for (device in dashboard.devices.take(4)) {
                    val status = huiRepo.fetchDeviceStatus(device.id).getOrNull() ?: continue
                    if (status.isRunning) {
                        nowBusy.add(device.id)
                    } else if (status.canStart && device.id in previousBusy) {
                        val displayName = prefs.huiLifeCustomDeviceNames[device.id]
                            ?: status.deviceName.ifBlank { device.name }.ifBlank { "798 常用设备" }
                        ReminderNotifier.notifyDeviceIdle(
                            context = applicationContext,
                            uniqueKey = "798_${device.id}_${System.currentTimeMillis() / 300_000L}",
                            title = "$displayName 已空闲",
                            text = "刚刚使用结束，现在可以前往使用了",
                            shortCapsule = "${displayName.take(6)}空闲",
                            route = Routes.WATER
                        )
                    }
                }
                prefs.lastBusyHuiLifeDeviceIds = nowBusy
            }
        }

        // 2. U净洗衣：进行中订单剩余 <= 5 分钟提醒取衣；常用洗衣房从 0 台变有空闲时提醒
        val ujingRepo = AppContainer.ujingRepository
        if (ujingRepo.hasSession()) {
            val running = runCatching { ujingRepo.runningOrders() }.getOrDefault(emptyList())
            for (order in running) {
                if (order.remainSeconds in 1..300) {
                    val key = "ujing_done_${order.orderId}"
                    if (prefs.markNotified(BUCKET_DEVICE, key)) {
                        val endMillis = System.currentTimeMillis() + order.remainSeconds * 1000L
                        val mins = ((order.remainSeconds + 59) / 60).coerceAtLeast(1)
                        val name = listOf(order.deviceTypeName, order.deviceNo)
                            .filter { it.isNotBlank() }
                            .joinToString(" ")
                            .ifBlank { "U净洗衣机" }
                        ReminderNotifier.notifyDeviceIdle(
                            context = applicationContext,
                            uniqueKey = key,
                            title = "$name 约 ${mins} 分钟后洗完",
                            text = "请准备前往取衣，避免衣物久放",
                            shortCapsule = "约${mins}分取衣",
                            route = Routes.LAUNDRY,
                            countdownEndMillis = endMillis
                        )
                    }
                }
            }

            // 常用洗衣房空闲变化检测（通过最近订单定位常去洗衣房）
            val recentOrder = running.firstOrNull()
                ?: runCatching { ujingRepo.historyOrders(limit = 3) }.getOrDefault(emptyList()).firstOrNull()
            if (recentOrder != null) {
                val storeRef = runCatching { ujingRepo.recentStores(listOf(recentOrder)) }
                    .getOrDefault(emptyList())
                    .firstOrNull()
                if (storeRef != null) {
                    val info = runCatching { ujingRepo.storeInfo(storeRef.storeId) }.getOrNull()
                    if (info != null) {
                        val idleCount = info.devices.sumOf { it.idle }
                        // 后台巡检拿到的洗衣房状态同时写进轻量快照：
                        // 用户一天没打开 App 时，4×1 宿舍看板也有「最后一次已知」的实时数据。
                        runCatching {
                            prefs.saveLaundrySnapshot(
                                storeName = info.storeName.ifBlank { storeRef.storeName },
                                idleCount = idleCount,
                                totalCount = info.devices.sumOf { it.total }
                            )
                        }
                        if (idleCount > 0 && prefs.lastUjingStoreWasFull) {
                            val storeName = info.storeName.ifBlank { storeRef.storeName }.ifBlank { "常用洗衣房" }
                            ReminderNotifier.notifyDeviceIdle(
                                context = applicationContext,
                                uniqueKey = "ujing_idle_${storeRef.storeId}_${System.currentTimeMillis() / 300_000L}",
                                title = "$storeName 有 $idleCount 台空闲",
                                text = "洗衣机刚刚空出来了，快去洗衣服吧",
                                shortCapsule = "${idleCount}台空闲",
                                route = Routes.LAUNDRY
                            )
                        }
                        prefs.lastUjingStoreWasFull = (idleCount == 0)
                    }
                }
            }

            // ---- U净洗衣实况胶囊：进行中订单推送 / 到点转完成态；无进行中订单则撤下 ----
            // 与上面的「剩余 <= 5 分钟一次性提醒」并行不悖：前者是每分钟推进的 ongoing 胶囊，
            // 后者是响铃一次的可划掉提醒。两者使用各自独立的分组与通知 ID，互不覆盖。
            LiveUpdateManager.syncLaundryCapsuleFromOrders(
                context = applicationContext,
                orders = running,
                remindersEnabled = prefs.deviceIdleReminders,
                liveCapsuleEnabled = prefs.liveCapsuleEnabled
            )
        } else {
            // 未登录 / 会话失效：撤下进行中的洗衣胶囊（已发出的一次性取衣提醒保留）
            LiveUpdateManager.cancelLaundryCountdown(applicationContext, sweepGroup = true)
        }
    }

    companion object {
        private const val UNIQUE_NAME = "campus_alerts_15m"
        private const val BUCKET_COURSE = "course_remind"
        private const val BUCKET_DEVICE = "device_idle"
        private const val BUCKET_ELECTRICITY = "electricity_low"
        private const val BUCKET_GRADE = "grade_new"

        /**
         * 出分检查的冷却间隔（2 小时）。
         *
         * 巡检本身是 15 分钟一轮，但出分不需要这种实时性；2 小时足够在「刚出分」的
         * 窗口内推送，又能把对教务接口的调用次数压到 1/8，显著降低被限流的概率。
         */
        internal const val GRADE_CHECK_COOLDOWN_MS = 2 * 60 * 60_000L

        internal fun parseClock(clock: String): LocalTime? {
            val parts = clock.trim().split(":")
            if (parts.size != 2) return null
            val h = parts[0].toIntOrNull() ?: return null
            val m = parts[1].toIntOrNull() ?: return null
            return runCatching { LocalTime.of(h, m) }.getOrNull()
        }

        /** 电费采样完成后或后台巡检时共用此入口，每天最多触发一次低余额预警。 */
        suspend fun checkElectricityLowAlert(context: Context) {
            val prefs = AppContainer.preferences
            if (!prefs.electricityLowAlertEnabled) return
            val balance = AppContainer.electricityRepository.latestBalance() ?: return
            val threshold = prefs.electricityLowThresholdYuan
            if (balance >= 0.0 && balance < threshold.toDouble()) {
                val dateKey = LocalDate.now().toString()
                if (prefs.markNotified(BUCKET_ELECTRICITY, dateKey)) {
                    ReminderNotifier.notifyElectricityLow(
                        context = context,
                        dateKey = dateKey,
                        balanceYuan = balance,
                        thresholdYuan = threshold
                    )
                }
            }
        }

        fun ensureScheduled(context: Context) {
            val prefs = AppContainer.preferences
            val anyEnabled = prefs.courseReminders ||
                prefs.deviceIdleReminders ||
                prefs.electricityLowAlertEnabled ||
                prefs.gradeReminders
            if (!anyEnabled) {
                WorkManager.getInstance(context).cancelUniqueWork(UNIQUE_NAME)
                return
            }
            val request = PeriodicWorkRequestBuilder<CampusAlertWorker>(
                15,
                TimeUnit.MINUTES
            ).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                UNIQUE_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request
            )
        }
    }
}
