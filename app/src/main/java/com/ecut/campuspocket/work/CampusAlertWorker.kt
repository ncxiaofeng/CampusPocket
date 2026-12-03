package com.ecut.campuspocket.work

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.ecut.campuspocket.AppContainer
import com.ecut.campuspocket.data.ClassTimes
import com.ecut.campuspocket.data.notifications.LiveUpdateManager
import com.ecut.campuspocket.data.notifications.ReminderNotifier
import com.ecut.campuspocket.data.schedule.ScheduleAdjustments
import com.ecut.campuspocket.navigation.Routes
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

        if (prefs.courseReminders) {
            runCatching { checkUpcomingCourses() }
        }
        if (prefs.electricityLowAlertEnabled) {
            runCatching { checkElectricityLowAlert(applicationContext) }
        }
        if (prefs.deviceIdleReminders) {
            runCatching { checkDeviceIdleReminders() }
        }
        return Result.success()
    }

    private suspend fun checkUpcomingCourses() {
        val prefs = AppContainer.preferences
        val leadMin = prefs.courseRemindLeadMinutes
        val today = LocalDate.now()
        val nowTime = LocalTime.now()
        val courses = AppContainer.scheduleRepository.observeCourses().first()
        if (courses.isEmpty()) return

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
            val zone = ZoneId.systemDefault()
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
                        leadMinutes = leadMin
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
        }
    }

    companion object {
        private const val UNIQUE_NAME = "campus_alerts_15m"
        private const val BUCKET_COURSE = "course_remind"
        private const val BUCKET_DEVICE = "device_idle"
        private const val BUCKET_ELECTRICITY = "electricity_low"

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
                prefs.electricityLowAlertEnabled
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
