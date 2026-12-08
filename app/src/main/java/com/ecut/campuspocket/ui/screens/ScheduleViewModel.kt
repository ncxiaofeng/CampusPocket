package com.ecut.campuspocket.ui.screens

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.ecut.campuspocket.AppContainer
import com.ecut.campuspocket.data.ClassTimes
import com.ecut.campuspocket.data.local.CourseEntity
import com.ecut.campuspocket.data.local.ExamEntity
import com.ecut.campuspocket.data.notifications.LiveCapsulePlanner
import com.ecut.campuspocket.data.notifications.LiveUpdateManager
import com.ecut.campuspocket.data.repository.ExamRepository
import com.ecut.campuspocket.data.repository.JwSyncManager
import com.ecut.campuspocket.data.repository.ScheduleRepository
import com.ecut.campuspocket.data.schedule.ParsedItemKind
import com.ecut.campuspocket.data.schedule.ParsedScheduleDraft
import com.ecut.campuspocket.data.schedule.ResolvedDayCourse
import com.ecut.campuspocket.data.schedule.ScheduleAdjustmentStore
import com.ecut.campuspocket.data.schedule.ScheduleAdjustmentType
import com.ecut.campuspocket.data.schedule.ScheduleAdjustments
import com.ecut.campuspocket.data.schedule.ScheduleDayAdjustment
import com.ecut.campuspocket.data.schedule.ScheduleExamFusion
import com.ecut.campuspocket.network.SessionExpiredException
import com.ecut.campuspocket.widget.WidgetRefresher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

class ScheduleViewModel(
    private val repository: ScheduleRepository,
    private val examRepository: ExamRepository,
    private val adjustmentStore: ScheduleAdjustmentStore,
    private val syncManager: JwSyncManager
) : ViewModel() {

    val courses: StateFlow<List<CourseEntity>> = repository.observeCourses()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptyList()
        )

    val exams: StateFlow<List<ExamEntity>> = examRepository.observeExams()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptyList()
        )

    val adjustments: StateFlow<List<ScheduleDayAdjustment>> = adjustmentStore.adjustments

    /**
     * 仅在分钟边界触发的本地时间流，避免每秒发射导致 Compose 整页高频重组。
     */
    private val minuteTicker: Flow<LocalDateTime> = flow {
        while (true) {
            val now = LocalDateTime.now()
            emit(now)
            val delayMs = (60_000L - (now.second * 1_000L + now.nano / 1_000_000L))
                .coerceIn(1_000L, 60_000L)
            delay(delayMs)
        }
    }

    /**
     * 实时订阅 Room 课表、调休规则与分钟级时钟，输出今日日程与下节课倒计时状态。
     */
    val todayCountdownUiState: StateFlow<TodayScheduleCountdownUiState> = combine(
        courses,
        adjustments,
        minuteTicker
    ) { allCourses, allAdjustments, now ->
        computeTodayScheduleState(
            allCourses = allCourses,
            adjustments = allAdjustments,
            now = now
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = TodayScheduleCountdownUiState()
    )

    /**
     * 由 UI 层按需驱动的 Live Update 同步入口。
     *
     * 不再在 [ScheduleViewModel] 内常驻 `collect`，避免 `SharingStarted.WhileSubscribed(5_000)`
     * 被永久订阅架空、导致分钟级时钟在后台无限唤醒；改由今日页 `LaunchedEffect` 在状态变化时调用。
     */
    fun syncLiveUpdate(context: Context, uiState: TodayScheduleCountdownUiState) {
        runCatching {
            val prefs = AppContainer.preferences
            if (prefs.courseReminders && prefs.liveCapsuleEnabled) {
                syncLiveUpdateFromState(context, uiState)
            } else {
                // 任一开关关闭：立即撤下状态栏胶囊，无需等回到今日页
                LiveUpdateManager.cancelActiveCourseCountdown(context.applicationContext)
            }
        }
    }

    private fun syncLiveUpdateFromState(
        context: Context,
        uiState: TodayScheduleCountdownUiState
    ) {
        val active = uiState.activeCourse?.course
        val today = LocalDate.now()
        val nowMillis = System.currentTimeMillis()
        val zone = ZoneId.systemDefault()
        // 与后台 CampusAlertWorker 共用同一份「课前提前量」偏好，避免前后台触发窗口不一致
        val leadMinutes = AppContainer.preferences.courseRemindLeadMinutes

        // ---- 考试优先：与后台巡检走同一个纯函数，避免「前台显示考试、后台却刷回课程」----
        // 考试与普通课程共用学业实况位（GROUP_COURSE_LIVE + 同一对闹钟），
        // 因此只要命中临考 / 进行中的考试，就必须提前返回，绝不再落到下面的课程分支。
        val examSelection = LiveCapsulePlanner.selectExamLive(
            exams = exams.value,
            nowMillis = nowMillis,
            zone = zone
        )
        if (examSelection != null) {
            LiveUpdateManager.postCourseCountdown(
                context = context.applicationContext,
                request = LiveCapsulePlanner.toCourseRequest(examSelection),
                nowMillis = nowMillis
            )
            return
        }

        // 触发前二次拦截：若当天已配置放假停课（REST）或课程已被调休移除，立即撤下实况通知
        val adjMap = adjustments.value.associateBy { it.targetDate }
        val todayAdj = adjMap[today.toString()]
        val isRestDay = todayAdj?.type == ScheduleAdjustmentType.REST
        val stillScheduled = active != null && ScheduleAdjustments
            .resolveDayCourses(courses.value, today, adjMap)
            .any { it.course.id == active.id && it.course.title == active.title }
        if (isRestDay || (active != null && !stillScheduled)) {
            LiveUpdateManager.cancelActiveCourseCountdown(context)
            return
        }

        when {
            uiState.isInClass && active != null -> {
                val startPeriod = active.startPeriod.takeIf { it > 0 } ?: ((active.startSlot - 1) * 2 + 1)
                val endPeriod = active.endPeriod.takeIf { it > 0 } ?: (startPeriod + (active.slotSpan * 2) - 1)
                val startClock = ClassTimes.startTime(startPeriod) ?: return
                val endClock = ClassTimes.endTime(endPeriod) ?: return
                val startTime = runCatching { LocalTime.parse(startClock) }.getOrNull() ?: return
                val endTime = runCatching { LocalTime.parse(endClock) }.getOrNull() ?: return
                val startMillis = LocalDateTime.of(today, startTime).atZone(zone).toInstant().toEpochMilli()
                val endMillis = LocalDateTime.of(today, endTime).atZone(zone).toInstant().toEpochMilli()
                val room = listOf(active.campus, active.room).filter { it.isNotBlank() }.joinToString(" ")

                LiveUpdateManager.postCourseCountdown(
                    context = context,
                    request = LiveUpdateManager.CourseLiveUpdateRequest(
                        uniqueKey = "${today}|${active.title}|$startPeriod",
                        courseName = active.title,
                        room = room,
                        startClock = startClock,
                        endClock = endClock,
                        startMillis = startMillis,
                        endMillis = endMillis,
                        leadMinutes = leadMinutes,
                        minutesLeft = 0,
                        isInClass = true
                    )
                )
            }
            uiState.minutesUntilNext != null &&
                uiState.minutesUntilNext in 0..leadMinutes && active != null -> {
                val startPeriod = active.startPeriod.takeIf { it > 0 } ?: ((active.startSlot - 1) * 2 + 1)
                val endPeriod = active.endPeriod.takeIf { it > 0 } ?: (startPeriod + (active.slotSpan * 2) - 1)
                val startClock = ClassTimes.startTime(startPeriod) ?: return
                val endClock = ClassTimes.endTime(endPeriod) ?: ""
                val startTime = runCatching { LocalTime.parse(startClock) }.getOrNull() ?: return
                val endTime = runCatching { LocalTime.parse(endClock) }.getOrNull() ?: startTime.plusMinutes(45)
                val startMillis = LocalDateTime.of(today, startTime).atZone(zone).toInstant().toEpochMilli()
                val endMillis = LocalDateTime.of(today, endTime).atZone(zone).toInstant().toEpochMilli()
                val room = listOf(active.campus, active.room).filter { it.isNotBlank() }.joinToString(" ")

                LiveUpdateManager.postCourseCountdown(
                    context = context,
                    request = LiveUpdateManager.CourseLiveUpdateRequest(
                        uniqueKey = "${today}|${active.title}|$startPeriod",
                        courseName = active.title,
                        room = room,
                        startClock = startClock,
                        endClock = endClock,
                        startMillis = startMillis,
                        endMillis = endMillis,
                        leadMinutes = leadMinutes,
                        minutesLeft = uiState.minutesUntilNext,
                        isInClass = false
                    )
                )
            }
            else -> {
                LiveUpdateManager.cancelActiveCourseCountdown(context)
            }
        }
    }

    var isSyncing by mutableStateOf(false)
        private set

    var message by mutableStateOf<String?>(null)
        private set

    var needsLogin by mutableStateOf(false)
        private set

    fun sync() {
        if (isSyncing) return
        viewModelScope.launch {
            isSyncing = true
            message = null
            needsLogin = false
            val result = syncManager.syncSchedule()
            result.fold(
                onSuccess = { count ->
                    message = "已同步 $count 个课程块"
                    // 课表是 4×2 桌面小组件的唯一数据源，同步完立刻让桌面跟上
                    WidgetRefresher.refreshTodayScheduleFromContainer()
                },
                onFailure = { error ->
                    needsLogin = error is SessionExpiredException
                    message = if (needsLogin) {
                        "教务系统登录已过期，请重新登录"
                    } else {
                        "同步失败：${error.message ?: "请检查校园网连接"}"
                    }
                }
            )
            isSyncing = false
        }
    }

    fun saveCustomCourse(
        id: Long = 0L,
        title: String,
        dayOfWeek: Int,
        startPeriod: Int,
        endPeriod: Int,
        weeksSpec: String,
        room: String,
        campus: String,
        teacher: String
    ) {
        viewModelScope.launch {
            val entity = ScheduleExamFusion.buildCustomCourseEntity(
                id = id,
                title = title,
                dayOfWeek = dayOfWeek,
                startPeriod = startPeriod,
                endPeriod = endPeriod,
                weeksSpec = weeksSpec,
                room = room,
                campus = campus,
                teacher = teacher
            )
            repository.upsertCustomCourse(entity)
            message = if (id == 0L) "已添加自定义课程「${entity.title}」" else "已更新自定义课程「${entity.title}」"
            WidgetRefresher.refreshTodayScheduleFromContainer()
        }
    }

    fun deleteCustomCourse(id: Long) {
        viewModelScope.launch {
            repository.deleteCourse(id)
            message = "已删除该自定义课程"
            WidgetRefresher.refreshTodayScheduleFromContainer()
        }
    }

    fun saveCustomExam(
        existingKey: String? = null,
        courseName: String,
        examDate: String,
        startClock: String,
        endClock: String,
        location: String,
        campus: String,
        examType: String,
        seatNo: String,
        note: String
    ) {
        viewModelScope.launch {
            val entity = ScheduleExamFusion.buildCustomExamEntity(
                existingKey = existingKey,
                courseName = courseName,
                examDate = examDate,
                startClock = startClock,
                endClock = endClock,
                location = location,
                campus = campus,
                examType = examType,
                seatNo = seatNo,
                note = note
            )
            examRepository.upsertCustomExam(entity)
            message = if (existingKey.isNullOrBlank()) {
                "已添加自定义考试「${entity.courseName}」，已同步显示在对应周课表"
            } else {
                "已更新自定义考试「${entity.courseName}」"
            }
            WidgetRefresher.refreshTodayScheduleFromContainer()
        }
    }

    fun deleteCustomExam(key: String) {
        viewModelScope.launch {
            examRepository.deleteExam(key)
            message = "已删除该自定义考试"
            WidgetRefresher.refreshTodayScheduleFromContainer()
        }
    }

    fun saveReviewedDrafts(drafts: List<ParsedScheduleDraft>) {
        val active = drafts.filter { it.selected && it.title.isNotBlank() }
        if (active.isEmpty()) return
        viewModelScope.launch {
            var courseCount = 0
            var examCount = 0
            active.forEach { d ->
                if (d.kind == ParsedItemKind.COURSE) {
                    repository.upsertCustomCourse(
                        ScheduleExamFusion.buildCustomCourseEntity(
                            title = d.title,
                            dayOfWeek = d.dayOfWeek,
                            startPeriod = d.startPeriod,
                            endPeriod = d.endPeriod,
                            weeksSpec = d.weeksSpec,
                            room = d.room,
                            campus = d.campus,
                            teacher = d.teacher
                        )
                    )
                    courseCount++
                } else {
                    examRepository.upsertCustomExam(
                        ScheduleExamFusion.buildCustomExamEntity(
                            courseName = d.title,
                            examDate = d.examDate,
                            startClock = d.startClock,
                            endClock = d.endClock,
                            location = d.room,
                            campus = d.campus,
                            examType = d.examType,
                            seatNo = d.seatNo,
                            note = d.note
                        )
                    )
                    examCount++
                }
            }
            val parts = buildList {
                if (courseCount > 0) add("$courseCount 节课程")
                if (examCount > 0) add("$examCount 场考试")
            }
            message = "审核确认完成，已加入 ${parts.joinToString("、")}"
            WidgetRefresher.refreshTodayScheduleFromContainer()
        }
    }

    fun saveSwapAdjustment(
        targetDate: String,
        sourceDate: String,
        label: String,
        markSourceAsRest: Boolean
    ) {
        adjustmentStore.upsertSwap(targetDate, sourceDate, label, markSourceAsRest)
        message = if (markSourceAsRest) {
            "已设置 $targetDate 调休补上 $sourceDate 课表（原日期已标为放假）"
        } else {
            "已设置 $targetDate 调休补上 $sourceDate 课表"
        }
        // 调休规则会直接改变「今天上哪天的课」，桌面小组件必须同步重算
        WidgetRefresher.refreshTodayScheduleFromContainer()
    }

    fun saveRestRangeAdjustment(startDate: String, endDate: String, label: String) {
        val count = adjustmentStore.upsertRestRange(startDate, endDate, label)
        if (count > 0) {
            message = "已设置 $count 天放假停课"
            WidgetRefresher.refreshTodayScheduleFromContainer()
        }
    }

    fun saveAdjustmentsBatch(rules: List<ScheduleDayAdjustment>) {
        if (rules.isEmpty()) return
        adjustmentStore.upsertAll(rules)
        message = "已应用 ${rules.size} 条节假日调休规则"
        WidgetRefresher.refreshTodayScheduleFromContainer()
    }

    fun deleteAdjustment(targetDate: String) {
        adjustmentStore.delete(targetDate)
        message = "已撤销 $targetDate 的调休设置"
        WidgetRefresher.refreshTodayScheduleFromContainer()
    }

    fun clearAllAdjustments() {
        adjustmentStore.clearAll()
        message = "已清空全部节假日调休规则"
        WidgetRefresher.refreshTodayScheduleFromContainer()
    }

    fun showNotice(text: String) {
        needsLogin = false
        message = text
    }

    fun clearMessage() {
        message = null
        needsLogin = false
    }

    companion object {
        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                ScheduleViewModel(
                    repository = AppContainer.scheduleRepository,
                    examRepository = AppContainer.examRepository,
                    adjustmentStore = AppContainer.scheduleAdjustments,
                    syncManager = AppContainer.jwSyncManager
                )
            }
        }
    }
}

data class TodayScheduleCountdownUiState(
    val todayCourses: List<ResolvedDayCourse> = emptyList(),
    val activeCourse: ResolvedDayCourse? = null,
    val nextCourse: ResolvedDayCourse? = null,
    val isInClass: Boolean = false,
    val minutesUntilNext: Int? = null,
    val headlineText: String = "无课",
    val subtitleText: String = "今日暂无课程安排",
    val currentHour: Int = 12
)

internal fun computeTodayScheduleState(
    allCourses: List<CourseEntity>,
    adjustments: List<ScheduleDayAdjustment>,
    now: LocalDateTime
): TodayScheduleCountdownUiState {
    val today: LocalDate = now.toLocalDate()
    val nowTime: LocalTime = now.toLocalTime()
    val adjMap = adjustments.associateBy { it.targetDate }
    val todayCourses = ScheduleAdjustments.resolveDayCourses(allCourses, today, adjMap)
        .sortedBy { resolved ->
            resolved.course.startPeriod.takeIf { it > 0 }
                ?: ((resolved.course.startSlot - 1) * 2 + 1)
        }

    if (todayCourses.isEmpty()) {
        return TodayScheduleCountdownUiState(
            todayCourses = emptyList(),
            headlineText = "无课",
            subtitleText = "今日暂无课程安排",
            currentHour = now.hour
        )
    }

    var inProgress: ResolvedDayCourse? = null
    var upcoming: ResolvedDayCourse? = null
    var upcomingMinutes: Int? = null

    for (resolved in todayCourses) {
        val c = resolved.course
        val startPeriod = c.startPeriod.takeIf { it > 0 } ?: ((c.startSlot - 1) * 2 + 1)
        val endPeriod = c.endPeriod.takeIf { it > 0 } ?: (startPeriod + (c.slotSpan * 2) - 1)
        val startClock = ClassTimes.startTime(startPeriod) ?: continue
        val endClock = ClassTimes.endTime(endPeriod) ?: continue
        val startTime = runCatching { LocalTime.parse(startClock) }.getOrNull() ?: continue
        val endTime = runCatching { LocalTime.parse(endClock) }.getOrNull() ?: continue

        if (!nowTime.isBefore(startTime) && nowTime.isBefore(endTime)) {
            if (inProgress == null) inProgress = resolved
        } else if (nowTime.isBefore(startTime)) {
            val mins = Duration.between(nowTime, startTime).toMinutes().toInt().coerceAtLeast(0)
            if (upcoming == null) {
                upcoming = resolved
                upcomingMinutes = mins
            }
        }
    }

    return when {
        inProgress != null -> {
            val nextSubtitle = upcoming?.let {
                val p = it.course.startPeriod.takeIf { sp -> sp > 0 } ?: ((it.course.startSlot - 1) * 2 + 1)
                val clock = ClassTimes.startTime(p) ?: "--:--"
                "正在上「${inProgress.course.title}」 · 下节 $clock ${it.course.title}"
            } ?: "正在上「${inProgress.course.title}」"
            TodayScheduleCountdownUiState(
                todayCourses = todayCourses,
                activeCourse = inProgress,
                nextCourse = upcoming,
                isInClass = true,
                minutesUntilNext = 0,
                headlineText = "上课中",
                subtitleText = nextSubtitle,
                currentHour = now.hour
            )
        }
        upcoming != null && upcomingMinutes != null -> {
            if (upcomingMinutes == 0) {
                TodayScheduleCountdownUiState(
                    todayCourses = todayCourses,
                    activeCourse = upcoming,
                    nextCourse = upcoming,
                    isInClass = true,
                    minutesUntilNext = 0,
                    headlineText = "上课中",
                    subtitleText = "「${upcoming.course.title}」即将开始",
                    currentHour = now.hour
                )
            } else {
                TodayScheduleCountdownUiState(
                    todayCourses = todayCourses,
                    activeCourse = upcoming,
                    nextCourse = upcoming,
                    isInClass = false,
                    minutesUntilNext = upcomingMinutes,
                    headlineText = "${upcomingMinutes}′",
                    subtitleText = "距离下一节课还有",
                    currentHour = now.hour
                )
            }
        }
        else -> {
            TodayScheduleCountdownUiState(
                todayCourses = todayCourses,
                activeCourse = null,
                nextCourse = null,
                isInClass = false,
                minutesUntilNext = null,
                headlineText = "已结束",
                subtitleText = "今日课程已全部结束",
                currentHour = now.hour
            )
        }
    }
}
