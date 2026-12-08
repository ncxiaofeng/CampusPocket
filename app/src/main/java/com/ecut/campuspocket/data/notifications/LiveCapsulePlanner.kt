package com.ecut.campuspocket.data.notifications

import com.ecut.campuspocket.data.local.ExamEntity
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * 「当天实况胶囊该展示什么」的纯决策层。
 *
 * 抽成纯函数的三个理由：
 * 1. `CampusAlertWorker`（后台 15 分钟巡检）、`ScheduleViewModel`（今日页分钟时钟）、
 *    `ExamsViewModel`（考试页）三处都要做**同一套**「考试优先于普通课程」判断，
 *    各写一份必然漂移成「前台显示考试、后台却把课程胶囊刷出来」；
 * 2. 考试数据来自教务 + 自定义两条路径，`examDate` / `startClock` / `endClock`
 *    任何一个缺失或畸形都必须安全降级而不是崩溃或算出一个负数区间；
 * 3. 决策逻辑是这一期最容易出错的边界（跨日、开考前 60 分钟窗口、考试与课程同时段重叠），
 *    必须是 JVM 单测能直接覆盖的形态。
 *
 * 本文件刻意不触碰 `Context` / `AlarmManager` / 通知 API：这里只回答「选谁、算什么时刻」，
 * 真正发通知与排闹钟仍由 [LiveUpdateManager] 负责。
 */
object LiveCapsulePlanner {

    /**
     * 考试实况的开前窗口（分钟）。
     *
     * 与普通课程共用同一块「学业实况位」，所以窗口必须够短才有意义：60 分钟意味着
     * 一天最多只有临考前那一段时间被考试占用，其余时间仍正常显示下一节课。
     */
    const val EXAM_LEAD_MINUTES = 60

    /**
     * 考试缺少 `endClock` 时的兜底时长（分钟）。
     *
     * 教务偶尔只给开考时刻。此时按 120 分钟估算交卷时间，避免 `endMillis <= startMillis`
     * 让整个快照被 [LiveUpdateManager.resolveTickDecision] 判成非法而直接收尾。
     */
    const val DEFAULT_EXAM_DURATION_MINUTES = 120

    /** 实况位当前应当展示的类别。 */
    enum class LiveKind {
        /** 当天有「距开考 <= 60 分钟」或「正在进行」的考试：压制普通课程。 */
        EXAM,

        /** 当天没有临考 / 进行中的考试：按原逻辑展示普通课程。 */
        COURSE,

        /** 什么都没有：应撤下学业实况位胶囊。 */
        NONE
    }

    /**
     * 一场「当前应当占用实况位」的考试及其已解析好的时刻。
     */
    data class ExamLiveSelection(
        val exam: ExamEntity,
        /** 开考时间戳（毫秒）。 */
        val startMillis: Long,
        /** 交卷时间戳（毫秒）；缺 `endClock` 时按 [DEFAULT_EXAM_DURATION_MINUTES] 兜底。 */
        val endMillis: Long,
        /** true = 考试进行中；false = 距开考 <= [EXAM_LEAD_MINUTES] 的开前倒计时。 */
        val isInClass: Boolean,
        /** 距开考还有多少分钟（进行中恒为 0）。 */
        val minutesUntilStart: Int,
        /** 已拼好的「考场 + 座位号」，空考场兜底「考场待定」。 */
        val roomSeat: String,
        /** 规范成 `HH:mm` 的开考时刻，供胶囊副文案直接使用。 */
        val startClockLabel: String,
        /** 规范成 `HH:mm` 的交卷时刻；`endClock` 缺失时由兜底时长推得。 */
        val endClockLabel: String
    )

    /** 实况位的最终选择结果。 */
    data class LiveSelection(
        val kind: LiveKind,
        val exam: ExamLiveSelection? = null
    ) {
        val hasContent: Boolean get() = kind != LiveKind.NONE
    }

    /**
     * 解析单场考试在 [nowMillis] 时刻是否应当占用实况位。
     *
     * 安全降级规则（全部返回 `null`，绝不算出非法区间）：
     * - `examDate` 不是合法的 `yyyy-MM-dd` → `null`；
     * - `startClock` 为空 / 无法解析 → `null`（没有开考时刻就无法倒计时）；
     * - `endClock` 为空 / 无法解析 / 不晚于开考 → 按 [DEFAULT_EXAM_DURATION_MINUTES] 兜底；
     * - 早于「开考前 [leadMinutes] 分钟」或已过交卷时刻 → `null`。
     *
     * @param leadMinutes 开前窗口，默认 [EXAM_LEAD_MINUTES]。
     */
    fun resolveExamLive(
        exam: ExamEntity,
        nowMillis: Long,
        zone: ZoneId = ZoneId.systemDefault(),
        leadMinutes: Int = EXAM_LEAD_MINUTES
    ): ExamLiveSelection? {
        val date = parseExamDate(exam.examDate) ?: return null
        val startTime = parseClock(exam.startClock) ?: return null
        val startMillis = date.atTime(startTime).atZone(zone).toInstant().toEpochMilli()

        val endTime = parseClock(exam.endClock)?.takeIf { !it.isBefore(startTime) }
            ?: startTime.plusMinutes(DEFAULT_EXAM_DURATION_MINUTES.toLong())
        // 跨午夜兜底：晚场考试（如 23:00 开考、兜底 120 分钟 → 01:00）在 `date.atTime`
        // 下会落到**当天凌晨**，算出 endMillis < startMillis 的倒挂区间，
        // 让整个快照被 resolveTickDecision 判为非法、胶囊到点不切态。这里显式顺延一天。
        val endMillis = date.atTime(endTime)
            .let { if (endTime.isBefore(startTime)) it.plusDays(1) else it }
            .atZone(zone)
            .toInstant()
            .toEpochMilli()

        // 已过交卷时刻：不再占用实况位（结束准点撤除）
        if (nowMillis >= endMillis) return null

        val leadMs = leadMinutes.coerceAtLeast(0) * 60_000L
        val windowStart = startMillis - leadMs
        // 还早于开前窗口：考试不该抢普通课程的位
        if (nowMillis < windowStart) return null

        val isInClass = nowMillis >= startMillis
        val minutesUntilStart = if (isInClass) {
            0
        } else {
            ((startMillis - nowMillis) + 59_999L) / 60_000L
        }

        return ExamLiveSelection(
            exam = exam,
            startMillis = startMillis,
            endMillis = endMillis,
            isInClass = isInClass,
            minutesUntilStart = minutesUntilStart.toInt().coerceAtLeast(0),
            roomSeat = LiveUpdateManager.composeRoomSeat(
                room = listOf(exam.campus, exam.location)
                    .map { it.trim() }
                    .filter { it.isNotBlank() }
                    .joinToString(" "),
                seatNo = exam.seatNo
            ),
            // 时刻文案统一在这里格式化一次：调用方（Worker / ViewModel / 接收器）直接复用，
            // 避免三处各写一份 `HH:mm` 拼接而导致文案不一致。
            startClockLabel = "%02d:%02d".format(startTime.hour, startTime.minute),
            endClockLabel = "%02d:%02d".format(endTime.hour, endTime.minute)
        )
    }

    /**
     * 从当天全部考试里挑出「最该展示」的一场。
     *
     * 优先级：**进行中优先于即将开考**；同类中取开考时间最早的一场
     * （同一天两场考试并存时，先结束的那场更需要被盯着）。
     *
     * @param exams 全部考试的原始列表（教务 + 自定义），内部自行按日期筛当天。
     */
    fun selectExamLive(
        exams: List<ExamEntity>,
        nowMillis: Long,
        zone: ZoneId = ZoneId.systemDefault(),
        leadMinutes: Int = EXAM_LEAD_MINUTES
    ): ExamLiveSelection? {
        if (exams.isEmpty()) return null
        val candidates = exams
            .asSequence()
            .mapNotNull { resolveExamLive(it, nowMillis, zone, leadMinutes) }
            .sortedWith(
                compareByDescending<ExamLiveSelection> { it.isInClass }
                    .thenBy { it.startMillis }
            )
            .toList()
        return candidates.firstOrNull()
    }

    /**
     * 学业实况位的最终选择：**考试严格优先于普通课程**。
     *
     * @param hasCourseCandidate 普通课程候选是否存在（即原有逻辑是否会发出课程胶囊）。
     *   这里刻意只接收布尔值而不是整份课程快照：调用方本来就已经算好了课程状态，
     *   传整份快照会让这个纯函数被迫理解 `CourseEntity` 的节次映射，职责过宽。
     */
    fun selectLive(
        exams: List<ExamEntity>,
        nowMillis: Long,
        hasCourseCandidate: Boolean,
        zone: ZoneId = ZoneId.systemDefault(),
        leadMinutes: Int = EXAM_LEAD_MINUTES
    ): LiveSelection {
        val exam = selectExamLive(exams, nowMillis, zone, leadMinutes)
        if (exam != null) return LiveSelection(kind = LiveKind.EXAM, exam = exam)
        return if (hasCourseCandidate) {
            LiveSelection(kind = LiveKind.COURSE)
        } else {
            LiveSelection(kind = LiveKind.NONE)
        }
    }

    /**
     * 把选中的考试转成 [LiveUpdateManager.CourseLiveUpdateRequest]。
     *
     * `uniqueKey` 用 `exam|<key>|<开考毫秒>`：同一场考试在开考前与进行中仍然复用同一条
     * notificationId（胶囊平滑切态、不重新响铃），而不同场考试绝不会互相覆盖。
     */
    fun toCourseRequest(
        selection: ExamLiveSelection,
        leadMinutes: Int = EXAM_LEAD_MINUTES
    ): LiveUpdateManager.CourseLiveUpdateRequest {
        val exam = selection.exam
        return LiveUpdateManager.CourseLiveUpdateRequest(
            uniqueKey = "exam|${exam.key}|${selection.startMillis}",
            courseName = exam.courseName.ifBlank { "考试" },
            room = listOf(exam.campus, exam.location)
                .map { it.trim() }
                .filter { it.isNotBlank() }
                .joinToString(" "),
            startClock = selection.startClockLabel,
            endClock = selection.endClockLabel,
            startMillis = selection.startMillis,
            endMillis = selection.endMillis,
            leadMinutes = leadMinutes,
            minutesLeft = selection.minutesUntilStart,
            isInClass = selection.isInClass,
            // 带默认值的向后兼容字段：只有考试路径会写 true
            isExam = true,
            seatNo = exam.seatNo
        )
    }

    /**
     * 解析 `yyyy-MM-dd` 形式的考试日期；非法 / 空白一律返回 `null`。
     *
     * 不用 `LocalDate.parse` 直接裸调：`examDate` 可能带着时间后缀（比如教务同步来的
     * `2026-01-10(09:00-11:00)`），因此先按括号 / 空格 / `T` 截断再解析。
     */
    fun parseExamDate(raw: String): LocalDate? {
        val trimmed = raw.trim()
        if (trimmed.isBlank()) return null
        val head = trimmed
            .substringBefore('(')
            .substringBefore('（')
            .substringBefore('T')
            .substringBefore(' ')
            .trim()
        if (!head.matches(Regex("\\d{4}-\\d{1,2}-\\d{1,2}"))) return null
        // 手工补齐两位：`LocalDate.parse` 的 ISO 格式要求 `yyyy-MM-dd`，
        // 而用户手填的自定义考试常写成 `2026-1-5`，直接 parse 会抛异常。
        val parts = head.split("-")
        val year = parts[0].toIntOrNull() ?: return null
        val month = parts[1].toIntOrNull() ?: return null
        val day = parts[2].toIntOrNull() ?: return null
        return runCatching { LocalDate.of(year, month, day) }.getOrNull()
    }

    /**
     * 解析 `HH:mm` / `HH:mm:ss` / `H:mm` 形式的时刻；非法返回 `null`。
     *
     * 与 `CampusAlertWorker.parseClock` 保持同一套宽松语义（只按冒号切分、越界即失败），
     * 但额外容忍秒级后缀，因为自定义考试允许用户写 `09:00:00`。
     */
    fun parseClock(raw: String): LocalTime? {
        val parts = raw.trim().split(":")
        if (parts.size !in 2..3) return null
        val hour = parts[0].toIntOrNull() ?: return null
        val minute = parts[1].toIntOrNull() ?: return null
        val second = if (parts.size == 3) parts[2].toIntOrNull() ?: return null else 0
        return runCatching { LocalTime.of(hour, minute, second) }.getOrNull()
    }

    /** 把宽松时刻串规范成 `HH:mm`；无法解析时返回 `null`。 */
    fun formatClock(raw: String): String? {
        val time = parseClock(raw) ?: return null
        return "%02d:%02d".format(time.hour, time.minute)
    }
}
