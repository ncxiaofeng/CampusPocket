package com.ecut.campuspocket.ui.screens

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.ecut.campuspocket.AppContainer
import com.ecut.campuspocket.data.running.CampusRunCalculator
import com.ecut.campuspocket.data.running.CampusRunRepository
import com.ecut.campuspocket.data.running.CampusRunState
import com.ecut.campuspocket.data.running.CampusRunStats
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.time.LocalDate

/**
 * 校园跑进度卡的极薄 ViewModel：把 [CampusRunRepository] 的状态与操作暴露给 Compose。
 *
 * 刻意不在这里做任何统计：统计一律走 [CampusRunCalculator] 纯函数，
 * 这样 JVM 单测覆盖的也就是线上真正跑的那套逻辑。
 */
class CampusRunViewModel(
    private val repository: CampusRunRepository
) : ViewModel() {

    val state: StateFlow<CampusRunState> = repository.state

    fun statsOf(state: CampusRunState, today: LocalDate = LocalDate.now()): CampusRunStats =
        CampusRunCalculator.calculate(state.goal, state.records, today, state.syncedSummary)

    fun saveGoal(
        targetCount: Int,
        targetDistanceKm: Double,
        deadlineDate: String,
        defaultSingleDistanceKm: Double
    ) {
        repository.updateGoal(
            targetCount = targetCount,
            targetDistanceKm = targetDistanceKm,
            deadlineDate = deadlineDate,
            defaultSingleDistanceKm = defaultSingleDistanceKm
        )
    }

    /** 手动 +1 打卡或补录（[distanceKm] 为 null 时用目标里的单次默认里程）。 */
    fun addManualRun(
        date: String = LocalDate.now().toString(),
        distanceKm: Double? = null,
        durationMinutes: Int = 0,
        note: String = ""
    ) {
        repository.addManualRun(
            distanceKm = distanceKm,
            date = date,
            durationMinutes = durationMinutes,
            note = note
        )
    }

    fun deleteRecord(id: String) {
        repository.deleteRecord(id)
    }

    fun resetSemester() {
        repository.resetSemester()
    }

    fun syncFromRemote() {
        viewModelScope.launch { repository.syncFromRemote() }
    }

    fun clearMessage() {
        repository.clearMessage()
    }

    companion object {
        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                CampusRunViewModel(AppContainer.campusRunRepository)
            }
        }
    }
}
