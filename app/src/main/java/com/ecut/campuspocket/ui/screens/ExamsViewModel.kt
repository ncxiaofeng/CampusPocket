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
import com.ecut.campuspocket.data.local.CourseEntity
import com.ecut.campuspocket.data.local.ExamEntity
import com.ecut.campuspocket.data.notifications.LiveCapsulePlanner
import com.ecut.campuspocket.data.notifications.LiveUpdateManager
import com.ecut.campuspocket.data.repository.ExamRepository
import com.ecut.campuspocket.data.repository.JwSyncManager
import com.ecut.campuspocket.data.repository.ScheduleRepository
import com.ecut.campuspocket.data.schedule.ParsedItemKind
import com.ecut.campuspocket.data.schedule.ParsedScheduleDraft
import com.ecut.campuspocket.data.schedule.ScheduleAdjustmentStore
import com.ecut.campuspocket.data.schedule.ScheduleDayAdjustment
import com.ecut.campuspocket.data.schedule.ScheduleExamFusion
import com.ecut.campuspocket.network.SessionExpiredException
import com.ecut.campuspocket.widget.WidgetRefresher
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class ExamsViewModel(
    private val repository: ExamRepository,
    private val scheduleRepository: ScheduleRepository,
    private val syncManager: JwSyncManager,
    private val adjustmentStore: ScheduleAdjustmentStore
) : ViewModel() {

    val exams: StateFlow<List<ExamEntity>> = repository.observeExams()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptyList()
        )

    /**
     * 考试页的「导出日历 (.ics)」入口需要课程数据。
     *
     * 为什么考试页也要订阅整份课表：`.ics` 导出是一个**合一产物**（课程 + 考试一起写进
     * 同一份日历），若考试页只导出考试，用户在两个页面点同一个按钮会得到内容不同的文件，
     * 属于典型的「同一个功能两种结果」。这里复用 `ScheduleRepository` 的同一路流，
     * 不额外开数据库连接、不产生额外查询（Room 的 `Flow` 是共享的观察者）。
     */
    val courses: StateFlow<List<CourseEntity>> = scheduleRepository.observeCourses()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptyList()
        )

    /** 调休 / 放假规则：导出的日历必须与 App 内看到的课表严格一致。 */
    val adjustments: StateFlow<List<ScheduleDayAdjustment>> = adjustmentStore.adjustments

    var isSyncing by mutableStateOf(false)
        private set

    /** 是否已经成功同步过（用于区分“未同步”和“教务确实没有考试”）。 */
    var hasSynced by mutableStateOf(false)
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
            syncManager.syncExams().fold(
                onSuccess = { count ->
                    hasSynced = true
                    message = if (count == 0) {
                        "教务系统尚未发布本学期考试安排"
                    } else {
                        "已同步 $count 场考试"
                    }
                    // 考试变化会直接改变今日课表小组件的角标与主标题，同步完顺手刷新桌面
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
            repository.upsertCustomExam(entity)
            message = if (existingKey.isNullOrBlank()) {
                "已添加自定义考试「${entity.courseName}」"
            } else {
                "已更新自定义考试「${entity.courseName}」"
            }
            WidgetRefresher.refreshTodayScheduleFromContainer()
        }
    }

    fun deleteCustomExam(key: String) {
        viewModelScope.launch {
            repository.deleteExam(key)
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
                if (d.kind == ParsedItemKind.EXAM) {
                    repository.upsertCustomExam(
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
                } else {
                    scheduleRepository.upsertCustomCourse(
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
                }
            }
            val parts = buildList {
                if (examCount > 0) add("$examCount 场考试")
                if (courseCount > 0) add("$courseCount 节课程")
            }
            message = "审核确认完成，已加入 ${parts.joinToString("、")}"
            WidgetRefresher.refreshTodayScheduleFromContainer()
        }
    }

    fun showNotice(text: String) {
        needsLogin = false
        message = text
    }

    fun clearMessage() {
        message = null
        needsLogin = false
    }

    /**
     * 由考试页 / 首页在可见时驱动一次「学业实况位」同步。
     *
     * 为什么考试页也要主动同步：考试数据只在这里（或课表页）变化。用户在考试当天打开考试页
     * 确认考场时，若只等 15 分钟的 `CampusAlertWorker` 巡检，实况位可能仍然停留在上一节课，
     * 表现为「都到考场了胶囊还是语文课」。
     *
     * 只处理考试这一半：没有任何临考 / 进行中的考试时**不**主动撤下胶囊，
     * 因为那块位置此时合法地属于普通课程，撤下会造成胶囊闪烁。课程侧的收尾仍由
     * `ScheduleViewModel.syncLiveUpdate` / `CampusAlertWorker` 负责。
     */
    fun syncLiveUpdate(context: Context) {
        runCatching {
            val prefs = AppContainer.preferences
            if (!prefs.courseReminders || !prefs.liveCapsuleEnabled) return
            val nowMillis = System.currentTimeMillis()
            val selection = LiveCapsulePlanner.selectExamLive(
                exams = exams.value,
                nowMillis = nowMillis
            ) ?: return
            LiveUpdateManager.postCourseCountdown(
                context = context.applicationContext,
                request = LiveCapsulePlanner.toCourseRequest(selection),
                nowMillis = nowMillis
            )
        }
    }

    companion object {
        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                ExamsViewModel(
                    repository = AppContainer.examRepository,
                    scheduleRepository = AppContainer.scheduleRepository,
                    syncManager = AppContainer.jwSyncManager,
                    adjustmentStore = AppContainer.scheduleAdjustments
                )
            }
        }
    }
}
