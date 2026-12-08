package com.ecut.campuspocket.widget

import com.ecut.campuspocket.data.ClassTimes
import com.ecut.campuspocket.data.LaundryCacheSnapshot
import com.ecut.campuspocket.data.electricity.ElectricityForecast
import com.ecut.campuspocket.data.local.CourseEntity
import com.ecut.campuspocket.data.local.ExamEntity
import com.ecut.campuspocket.data.notifications.LiveCapsulePlanner
import com.ecut.campuspocket.data.notifications.LiveUpdateManager
import com.ecut.campuspocket.data.repository.ElectricityDay
import com.ecut.campuspocket.data.schedule.ScheduleAdjustments
import com.ecut.campuspocket.data.schedule.ScheduleDayAdjustment
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/**
 * 桌面小组件的「纯函数快照生成层」。
 *
 * ## 为什么单独抽出来
 *
 * `AppWidgetProvider` 里的代码没法在 JVM 单测里跑（`RemoteViews`、`goAsync`、
 * `AppWidgetManager` 全是 Android 类）。但小组件真正容易出错的全是**决策**：
 * 「现在算上课中还是下节课」「考试角标要不要盖过课程」「电费样本不足时该不该
 * 显示天数」「洗衣房 0 台空闲该叫什么」。这些必须能被断言，否则线上表现为
 * 「桌面永远写着上课中」「明明没数据却显示『可用 0 天』」这类没法复现的观感 bug。
 *
 * 因此本文件只做「输入数据 → 一段可渲染文本」，不碰任何 Android API；
 * Provider 侧只负责把这里的字符串 `setText` 到 `RemoteViews`。
 */
object WidgetDataFormatter {

    /** 电费余额的兜底文案（本地没有任何带余额的采样时）。 */
    const val BALANCE_UNKNOWN = "--"

    /** 洗衣房从未同步过的文案。 */
    const val LAUNDRY_NOT_SYNCED = "洗衣房未同步"

    /** 4×2 今日课表快照。 */
    data class TodayScheduleSnapshot(
        /** 状态短标签：`上课中` / `即将上课` / `考试中` / `即将考试` / `今日无课` / `已结束`。 */
        val headline: String,
        /** 主课程名（无课时为兜底文案）。 */
        val title: String,
        /** `HH:mm-HH:mm` 形式的时段；无课时为空串。 */
        val timeRange: String,
        /** 上课地点（校区 + 教室）；为空时用 [NO_LOCATION]。 */
        val location: String,
        /** 绯红考试角标的文案；`null` 表示不显示角标（View 置 GONE）。 */
        val examBadge: String?,
        /** 今日剩余节数文案，例如 `剩余 2 节`；无课或已结束时仍给出明确语义。 */
        val remainingText: String,
        /** 今日课程总节数（用于副标题）。 */
        val totalCourseCount: Int,
        /** 是否完全没有可展示的课程 / 考试（Provider 可据此展示空态）。 */
        val isEmpty: Boolean
    ) {
        /** 上课地点为空时的兜底文案。 */
        companion object {
            const val NO_LOCATION = "地点待定"
        }
    }

    /** 4×1 宿舍看板快照。 */
    data class DormStatusSnapshot(
        /** 电费余额文案，如 `¥32.50`；无采样时为 [BALANCE_UNKNOWN]。 */
        val balanceText: String,
        /** 原始余额（元）；无采样为 `null`。 */
        val balanceValue: Double?,
        /** 预计可用天数文案；样本不足时为 `null`（调用方隐藏该行，不占位误导）。 */
        val daysLeftText: String?,
        /** 常用洗衣房的空闲台数；未同步为 `null`。 */
        val laundryIdleCount: Int?,
        /** 常用洗衣房总台数；未同步为 `null`。 */
        val laundryTotalCount: Int?,
        /** 洗衣房一行文案：`空闲 3/8 台` / `满载` / `洗衣房未同步`。 */
        val laundryText: String,
        /** 常用洗衣房名称；未同步为空串。 */
        val laundryStoreName: String,
        /** 余额是否已归零（调用方可用红色强调）。 */
        val isBalanceDepleted: Boolean
    )

    /** 单节课的时间解算结果（内部分解，避免到处重复 `startSlot` 的兜底公式）。 */
    private data class CourseWindow(
        val course: CourseEntity,
        val startPeriod: Int,
        val endPeriod: Int,
        val start: LocalTime,
        val end: LocalTime
    )

    /** 单场考试的时间解算结果。 */
    private data class ExamWindow(
        val exam: ExamEntity,
        val start: LocalTime,
        val end: LocalTime,
        val isInProgress: Boolean
    )

    // =========================================================================================
    // 4×2 今日课表
    // =========================================================================================

    /**
     * 生成 4×2「今日课表」快照。
     *
     * 展示优先级（与实况胶囊、今日页保持一致，避免桌面和 App 内说法打架）：
     * 1. **进行中 / 临近的考试 > 一切课程**：当天有「未结束」的考试时角标必定出现，
     *    若该考试正在进行或距开考不超过 [examLeadMinutes]，主标题也直接让给考试；
     * 2. **上课中**：正在上的那节课占主位，并提示下一节；
     * 3. **下节课**：还没开课时展示最近的一节；
     * 4. **已结束 / 今日无课**：给出明确空态，绝不残留上一条课程。
     *
     * @param now 决策时刻（调用方传 `LocalDateTime.now()`，单测注入固定值）。
     * @param examLeadMinutes 考试「临近」窗口，默认与实况胶囊一致（60 分钟）。
     */
    fun buildTodaySchedule(
        courses: List<CourseEntity>,
        exams: List<ExamEntity>,
        adjustments: List<ScheduleDayAdjustment> = emptyList(),
        now: LocalDateTime,
        examLeadMinutes: Int = LiveCapsulePlanner.EXAM_LEAD_MINUTES
    ): TodayScheduleSnapshot {
        val today = now.toLocalDate()
        val nowTime = now.toLocalTime()
        val adjustmentsByDate = adjustments.associateBy { it.targetDate }

        // 走同一套调休解析：放假停课日自动为空，调休补课日自动换成对应周课表
        val windows = ScheduleAdjustments
            .resolveDayCourses(courses, today, adjustmentsByDate)
            .mapNotNull { resolved -> toCourseWindow(resolved.course) }
            .sortedBy { it.start }

        val examWindow = selectTodayExamWindow(exams, today, nowTime)
        val examBadge = examWindow?.let { buildExamBadge(it) }
        val totalCount = windows.size
        val remainingCount = windows.count { it.end.isAfter(nowTime) }
        val remainingText = when {
            totalCount == 0 -> "今日无课"
            remainingCount == 0 -> "今日课程已结束"
            else -> "剩余 $remainingCount 节"
        }

        // 考试抢占主位：正在进行 / 已进入开前窗口；或今天根本没有课，
        // 只有考试 —— 这时候空态「今日无课」会盖掉当天唯一有用的信息。
        val examTakesOver = examWindow != null &&
            (examWindow.isInProgress ||
                isWithinLead(examWindow.start, nowTime, examLeadMinutes) ||
                totalCount == 0)
        if (examTakesOver) {
            // examWindow 非空已由上面的短路条件保证；这里用局部变量承接以做 smart-cast
            val inProgressExam = requireNotNull(examWindow)
            return TodayScheduleSnapshot(
                headline = if (inProgressExam.isInProgress) "考试中" else "即将考试",
                title = inProgressExam.exam.courseName.ifBlank { "考试" },
                timeRange = "${clock(inProgressExam.start)}-${clock(inProgressExam.end)}",
                location = composeExamLocation(inProgressExam.exam),
                examBadge = examBadge,
                remainingText = remainingText,
                totalCourseCount = totalCount,
                isEmpty = false
            )
        }

        val inProgress = windows.firstOrNull { !nowTime.isBefore(it.start) && nowTime.isBefore(it.end) }
        val upcoming = windows.firstOrNull { nowTime.isBefore(it.start) }

        val focus: CourseWindow = inProgress ?: upcoming ?: windows.lastOrNull() ?: run {
            // 完全没有任何课程与考试：给稳定的空态文案
            return TodayScheduleSnapshot(
                headline = "今日无课",
                title = "今日暂无课程安排",
                timeRange = "",
                location = TodayScheduleSnapshot.NO_LOCATION,
                examBadge = examBadge,
                remainingText = remainingText,
                totalCourseCount = 0,
                isEmpty = true
            )
        }

        val headline = when {
            inProgress != null -> "上课中"
            upcoming != null -> "即将上课"
            else -> "已结束"
        }
        // 「上课中」时把下一节的名字塞进副标题位（location 行保持教室），
        // 让用户不必展开 App 就知道后面还有课。
        val locationText = buildString {
            append(composeCourseLocation(focus.course))
            val next = if (inProgress != null) upcoming else null
            if (next != null) {
                append(" · 下节 ").append(clock(next.start)).append(' ').append(next.course.title)
            }
        }

        return TodayScheduleSnapshot(
            headline = headline,
            title = focus.course.title.ifBlank { "未命名课程" },
            timeRange = "${clock(focus.start)}-${clock(focus.end)}",
            location = locationText,
            examBadge = examBadge,
            remainingText = remainingText,
            totalCourseCount = totalCount,
            isEmpty = false
        )
    }

    private fun toCourseWindow(course: CourseEntity): CourseWindow? {
        val startPeriod = course.startPeriod.takeIf { it > 0 } ?: ((course.startSlot - 1) * 2 + 1)
        val endPeriod = course.endPeriod.takeIf { it >= startPeriod }
            ?: (startPeriod + (course.slotSpan * 2) - 1)
        val startClock = ClassTimes.startTime(startPeriod) ?: return null
        val endClock = ClassTimes.endTime(endPeriod) ?: return null
        val start = parseClock(startClock) ?: return null
        val end = parseClock(endClock) ?: return null
        return CourseWindow(course, startPeriod, endPeriod, start, end)
    }

    /**
     * 选出当天「还需要盯着」的那场考试。
     *
     * 条件是**交卷时刻还没到**（含正在考、还没开考），而不是实况胶囊那条更窄的
     * 「开考前 60 分钟」窗口 —— 桌面小组件是全天可见的信息位，早上就该提醒
     * 「今天下午有考试」，等到考前 1 小时才出现角标毫无意义。
     *
     * 同时候选中优先**进行中**，其次开考最早的。
     */
    private fun selectTodayExamWindow(
        exams: List<ExamEntity>,
        today: LocalDate,
        nowTime: LocalTime
    ): ExamWindow? {
        if (exams.isEmpty()) return null
        return exams
            .asSequence()
            .mapNotNull { exam ->
                val date = LiveCapsulePlanner.parseExamDate(exam.examDate) ?: return@mapNotNull null
                if (date != today) return@mapNotNull null
                val start = LiveCapsulePlanner.parseClock(exam.startClock) ?: return@mapNotNull null
                val end = LiveCapsulePlanner.parseClock(exam.endClock)
                    ?.takeIf { it.isAfter(start) }
                    ?: start.plusMinutes(LiveCapsulePlanner.DEFAULT_EXAM_DURATION_MINUTES.toLong())
                val inProgress = !nowTime.isBefore(start) && nowTime.isBefore(end)
                // 未开考但交卷时刻必然在未来的也要保留（当天的考试整天可见）
                ExamWindow(exam, start, end, inProgress)
            }
            // 交卷时刻已过的考试不再占用今日看板
            .filter { it.end.isAfter(nowTime) }
            .sortedWith(
                compareByDescending<ExamWindow> { it.isInProgress }
                    .thenBy { it.start }
            )
            .firstOrNull()
    }

    private fun isWithinLead(start: LocalTime, nowTime: LocalTime, leadMinutes: Int): Boolean {
        if (nowTime.isAfter(start)) return false
        val minutes = Duration.between(nowTime, start).toMinutes()
        return minutes in 0..leadMinutes.coerceAtLeast(0).toLong()
    }

    /** 绯红角标文案：`考试 14:00 · 3-201`（考场与座位号一起给出）。 */
    private fun buildExamBadge(window: ExamWindow): String {
        val roomSeat = LiveUpdateManager.composeRoomSeat(
            room = listOf(window.exam.campus, window.exam.location)
                .map { it.trim() }
                .filter { it.isNotBlank() }
                .joinToString(" "),
            seatNo = window.exam.seatNo
        )
        val prefix = if (window.isInProgress) "考试中" else "考试"
        return "$prefix ${clock(window.start)} · $roomSeat"
    }

    private fun composeExamLocation(exam: ExamEntity): String {
        val room = listOf(exam.campus, exam.location)
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .joinToString(" ")
        return LiveUpdateManager.composeRoomSeat(room = room, seatNo = exam.seatNo)
            .ifBlank { TodayScheduleSnapshot.NO_LOCATION }
    }

    private fun composeCourseLocation(course: CourseEntity): String {
        val text = listOf(course.campus, course.room)
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .joinToString(" ")
        return text.ifBlank { TodayScheduleSnapshot.NO_LOCATION }
    }

    private fun clock(value: LocalTime): String = "%02d:%02d".format(value.hour, value.minute)

    private fun parseClock(raw: String): LocalTime? =
        runCatching { LocalTime.parse(raw.trim()) }.getOrNull()

    // =========================================================================================
    // 4×1 宿舍看板
    // =========================================================================================

    /**
     * 生成 4×1「宿舍看板」快照。
     *
     * 三条防误导规则：
     * 1. **余额缺失 ≠ 余额为 0**：本地没有任何带余额的采样时显示 [BALANCE_UNKNOWN]，
     *    绝不能把「没同步过」渲染成 `¥0.00`（用户会以为欠费）；
     * 2. **样本不足不显示天数**：[ElectricityForecast.estimate] 返回 `null` 时
     *    [daysLeftText] 也为 `null`，调用方把该 TextView 置 `GONE` 而不是显示 `--`；
     * 3. **洗衣房未同步要和满载区分开**：`null` 快照显示「洗衣房未同步」，
     *    0 台空闲显示「满载」——两者是完全不同的行动建议。
     */
    fun buildDormStatus(
        days: List<ElectricityDay>,
        laundry: LaundryCacheSnapshot?,
        today: LocalDate = LocalDate.now()
    ): DormStatusSnapshot {
        val balance = latestBalance(days)
        val forecast = if (days.isEmpty()) null else ElectricityForecast.estimate(days, today)

        val laundryIdle = laundry?.idleCount
        val laundryTotal = laundry?.totalCount
        val synced = laundry != null && laundry.updatedAt > 0L

        return DormStatusSnapshot(
            balanceText = balance?.let { "¥%.2f".format(it) } ?: BALANCE_UNKNOWN,
            balanceValue = balance,
            daysLeftText = ElectricityForecast.formatShort(forecast),
            laundryIdleCount = if (synced) laundryIdle else null,
            laundryTotalCount = if (synced) laundryTotal else null,
            laundryText = formatLaundry(laundry),
            laundryStoreName = if (synced) laundry.storeName.trim() else "",
            isBalanceDepleted = balance != null && balance <= 0.0
        )
    }

    /** 余额取「最新一条带余额的采样」，与电费页 / 预测逻辑保持一致。 */
    fun latestBalance(days: List<ElectricityDay>): Double? =
        days.sortedBy { it.epochDay }.lastOrNull { it.balance != null }?.balance

    /** 洗衣房一行文案。 */
    fun formatLaundry(laundry: LaundryCacheSnapshot?): String {
        if (laundry == null || laundry.updatedAt <= 0L) return LAUNDRY_NOT_SYNCED
        val idle = laundry.idleCount.coerceAtLeast(0)
        val total = laundry.totalCount.coerceAtLeast(0)
        if (total <= 0) return LAUNDRY_NOT_SYNCED
        return if (idle <= 0) "满载" else "空闲 $idle/$total 台"
    }
}
