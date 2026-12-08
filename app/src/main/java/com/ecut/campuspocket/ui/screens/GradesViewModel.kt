package com.ecut.campuspocket.ui.screens

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.ecut.campuspocket.AppContainer
import com.ecut.campuspocket.data.grades.GpaSimulator
import com.ecut.campuspocket.data.local.GradeEntity
import com.ecut.campuspocket.data.repository.GradeRepository
import com.ecut.campuspocket.data.repository.JwSyncManager
import com.ecut.campuspocket.network.SessionExpiredException
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong

/**
 * 成绩页 ViewModel。
 *
 * ## 模拟算分的存储边界（重要）
 *
 * 「GPA 模拟计算器」的全部状态都只活在**本 ViewModel 的内存里**：
 * [scoreOverrides] / [hypotheticalCourses] 都是普通 Compose 状态，
 * 既不写入 Room，也不写 SharedPreferences。因此：
 * - 退出模拟模式 = 清空覆盖分与假设课程，UI 立刻回到真实成绩与真实 GPA；
 * - 进程被杀 = 模拟结果自然消失，绝不会污染真实成绩记录；
 * - 同一份 `GradeEntity` 列表既被真实展示又被模拟计算复用，但模拟只用值、不回写。
 */
class GradesViewModel(
    private val repository: GradeRepository,
    private val syncManager: JwSyncManager
) : ViewModel() {

    val grades: StateFlow<List<GradeEntity>> = repository.observeGrades()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptyList()
        )

    var isSyncing by mutableStateOf(false)
        private set

    var message by mutableStateOf<String?>(null)
        private set

    var needsLogin by mutableStateOf(false)
        private set

    // ────────────────────────────── 模拟算分状态（纯内存） ──────────────────────────────

    /** 是否处于模拟算分模式。 */
    var isSimulationMode by mutableStateOf(false)
        private set

    /**
     * 已存在课程的临时分数覆盖：`grade.key -> 预期分数`。
     *
     * 只影响模拟计算，绝不会改动 [grades] 里的真实成绩。
     */
    var scoreOverrides by mutableStateOf<Map<String, Double>>(emptyMap())
        private set

    /** 待出分假设课程（全部只在内存中）。 */
    var hypotheticalCourses by mutableStateOf<List<GpaSimulator.SimulatedCourse>>(emptyList())
        private set

    /** 当前模拟结果；始终基于最新真实成绩 + 内存态覆盖/假设课程实时重算。 */
    val simulationResult: GpaSimulator.GpaSimulationResult
        get() = GpaSimulator.calculate(
            actualGrades = grades.value,
            scoreOverrides = scoreOverrides,
            hypotheticalCourses = hypotheticalCourses
        )

    /** 真实加权绩点（未开启模拟或已退出模拟时的口径）。 */
    val actualGpa: Double
        get() = GpaSimulator.calculate(actualGrades = grades.value).actualGpa

    /** 进入模拟模式：不清空已有草稿，方便用户在多次进出之间保留试算结果。 */
    fun enterSimulation() {
        isSimulationMode = true
    }

    /** 退出模拟模式并**重置全部草稿**，UI 完整恢复真实成绩与真实 GPA。 */
    fun exitSimulation() {
        isSimulationMode = false
        scoreOverrides = emptyMap()
        hypotheticalCourses = emptyList()
    }

    /** 切换「模拟算分」总开关。 */
    fun applySimulationMode(enabled: Boolean) {
        if (enabled) enterSimulation() else exitSimulation()
    }

    /** 一键重置：清空覆盖分与假设课程，但仍停留在模拟模式。 */
    fun resetSimulation() {
        scoreOverrides = emptyMap()
        hypotheticalCourses = emptyList()
    }

    /**
     * 给已有课程设置临时分数；[score] 传 `null` 表示还原该门课的模拟。
     *
     * 分数会被夹紧到 0..100，避免滑杆抖动或输入框脏值把绩点算成天文数字。
     */
    fun setScoreOverride(key: String, score: Double?) {
        if (key.isBlank()) return
        val current = scoreOverrides
        scoreOverrides = if (score == null || !score.isFinite()) {
            current - key
        } else {
            current + (key to score.coerceIn(GpaSimulator.MIN_SCORE, GpaSimulator.MAX_SCORE))
        }
    }

    /** 还原单门课的临时分数。 */
    fun clearScoreOverride(key: String) {
        if (key.isBlank()) return
        if (key !in scoreOverrides) return
        scoreOverrides = scoreOverrides - key
    }

    /** 还原全部已有课程的临时分数（假设课程保留）。 */
    fun clearAllScoreOverrides() {
        if (scoreOverrides.isEmpty()) return
        scoreOverrides = emptyMap()
    }

    /**
     * 添加一门待出分假设课程。
     *
     * @param name 课程名；留空时自动生成「假设课程 N」，保证列表里可区分。
     * @param credit 学分；`<= 0` 或非法一律按 0 处理（该课程不参与绩点计算，但仍在列表里可编辑）。
     * @param score 预期分数，夹紧 0..100。
     */
    fun addHypotheticalCourse(
        name: String = "",
        credit: Double = DEFAULT_HYPOTHETICAL_CREDIT,
        score: Double = DEFAULT_HYPOTHETICAL_SCORE
    ): String {
        val id = "sim_${idGenerator.incrementAndGet()}"
        val displayName = name.trim().ifBlank {
            "假设课程 ${hypotheticalCourses.size + 1}"
        }
        val course = GpaSimulator.SimulatedCourse(
            id = id,
            name = displayName,
            credit = if (credit.isFinite() && credit > 0.0) credit.coerceIn(0.5, 10.0) else 0.0,
            score = if (score.isFinite()) {
                score.coerceIn(GpaSimulator.MIN_SCORE, GpaSimulator.MAX_SCORE)
            } else {
                DEFAULT_HYPOTHETICAL_SCORE
            },
            enabled = true
        )
        hypotheticalCourses = hypotheticalCourses + course
        return id
    }

    /** 勾选 / 取消勾选某门假设课程（取消勾选 = 暂不并入模拟，但仍保留在列表里）。 */
    fun setHypotheticalEnabled(id: String, enabled: Boolean) {
        if (hypotheticalCourses.none { it.id == id }) return
        hypotheticalCourses = hypotheticalCourses.map {
            if (it.id == id) it.copy(enabled = enabled) else it
        }
    }

    /** 调整假设课程的学分。 */
    fun setHypotheticalCredit(id: String, credit: Double) {
        if (hypotheticalCourses.none { it.id == id }) return
        val safe = if (credit.isFinite() && credit > 0.0) credit.coerceIn(0.5, 10.0) else 0.0
        hypotheticalCourses = hypotheticalCourses.map {
            if (it.id == id) it.copy(credit = safe) else it
        }
    }

    /** 调整假设课程的预期分数。 */
    fun setHypotheticalScore(id: String, score: Double) {
        if (hypotheticalCourses.none { it.id == id }) return
        val safe = if (score.isFinite()) {
            score.coerceIn(GpaSimulator.MIN_SCORE, GpaSimulator.MAX_SCORE)
        } else {
            DEFAULT_HYPOTHETICAL_SCORE
        }
        hypotheticalCourses = hypotheticalCourses.map {
            if (it.id == id) it.copy(score = safe) else it
        }
    }

    /** 重命名假设课程。 */
    fun renameHypotheticalCourse(id: String, name: String) {
        if (hypotheticalCourses.none { it.id == id }) return
        val safe = name.trim().take(30)
        hypotheticalCourses = hypotheticalCourses.map {
            if (it.id == id) it.copy(name = safe.ifBlank { it.name }) else it
        }
    }

    /** 删除假设课程。 */
    fun removeHypotheticalCourse(id: String) {
        if (hypotheticalCourses.none { it.id == id }) return
        hypotheticalCourses = hypotheticalCourses.filterNot { it.id == id }
    }

    fun sync() {
        if (isSyncing) return
        viewModelScope.launch {
            isSyncing = true
            message = null
            needsLogin = false
            syncManager.syncGrades().fold(
                onSuccess = { count -> message = "已同步 $count 门成绩" },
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

    fun clearMessage() {
        message = null
        needsLogin = false
    }

    companion object {
        /** 假设课程默认学分。 */
        const val DEFAULT_HYPOTHETICAL_CREDIT = 2.0

        /** 假设课程默认预期分数（「良好」档，便于用户拖动微调）。 */
        const val DEFAULT_HYPOTHETICAL_SCORE = 85.0

        /**
         * 假设课程 ID 生成器。
         *
         * 用进程级自增序号而不是随机 UUID：ID 会参与 Compose 的 `key(...)`，
         * 单调递增长度稳定、可预测，也不会在同一进程内碰撞。
         */
        private val idGenerator = AtomicLong(0L)

        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                GradesViewModel(
                    repository = AppContainer.gradeRepository,
                    syncManager = AppContainer.jwSyncManager
                )
            }
        }
    }
}
