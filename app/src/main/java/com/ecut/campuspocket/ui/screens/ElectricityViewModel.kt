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
import com.ecut.campuspocket.data.electricity.ElectricityForecast
import com.ecut.campuspocket.data.repository.ElectricityDay
import com.ecut.campuspocket.data.repository.XgwxElectricityRepository
import com.ecut.campuspocket.network.SessionExpiredException
import com.ecut.campuspocket.network.SessionRecoveryResult
import com.ecut.campuspocket.widget.WidgetRefresher
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate

class ElectricityViewModel(
    private val repository: XgwxElectricityRepository
) : ViewModel() {

    val days: StateFlow<List<ElectricityDay>> = repository.observeDays()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptyList()
        )

    /**
     * 「预计可用天数」预测。
     *
     * 纯派生自 [days]（不额外请求、不写库、不开第二个数据库订阅）；样本不足时
     * [ElectricityForecast.estimate] 返回 `null`，UI 侧据此**完全隐藏**该行文案而不占位。
     */
    val forecast: StateFlow<ElectricityForecast.Forecast?> = days
        .map { ElectricityForecast.estimate(it, LocalDate.now()) }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = null
        )

    var isSyncing by mutableStateOf(false)
        private set

    var message by mutableStateOf<String?>(null)
        private set

    var needsLogin by mutableStateOf(false)
        private set

    private var lastSyncAt = 0L
    private var lastSuccessAt = 0L

    /** 首页使用：配置了电费参数时，按需静默同步，避免长期未打开电费页造成历史断层。 */
    fun ensureFresh(maxAgeMillis: Long = 30 * 60 * 1000L) {
        val now = System.currentTimeMillis()
        if (isSyncing) return
        if (lastSuccessAt > 0L && now - lastSuccessAt < maxAgeMillis) return
        if (now - lastSyncAt < 2 * 60 * 1000L) return
        lastSyncAt = now
        viewModelScope.launch {
            isSyncing = true
            val first = repository.refresh()
            if (first.isSuccess) {
                lastSuccessAt = System.currentTimeMillis()
            } else if (first.exceptionOrNull() is SessionExpiredException) {
                val recovery = runCatching {
                    AppContainer.sessionRecoveryManager.recoverElectricitySession()
                }.getOrNull()
                if (recovery is SessionRecoveryResult.AlreadyValid ||
                    recovery is SessionRecoveryResult.AutoLoggedIn
                ) {
                    if (repository.refresh().isSuccess) {
                        lastSuccessAt = System.currentTimeMillis()
                    }
                }
            }
            isSyncing = false
            // 首页静默刷新同样会写入新的电费采样：桌面看板也要跟上（否则会显示旧余额）
            WidgetRefresher.refreshDormStatusFromContainer()
        }
    }

    /**
     * 同步电费。默认 20 秒内重复进入页面不重复请求；
     * 从登录页返回时用 force = true。
     */
    fun sync(force: Boolean = false) {
        if (isSyncing) return
        if (!force && System.currentTimeMillis() - lastSyncAt < SYNC_THROTTLE_MS) return
        lastSyncAt = System.currentTimeMillis()
        viewModelScope.launch {
            isSyncing = true
            message = null
            needsLogin = false
            val first = repository.refresh()
            if (first.isSuccess) {
                reportSuccess(first.getOrThrow())
                isSyncing = false
                return@launch
            }

            val error = first.exceptionOrNull()
            if (error !is SessionExpiredException) {
                message = "同步失败：${error?.message ?: "请检查校园网连接"}"
                isSyncing = false
                return@launch
            }

            // 会话过期：先尝试用保存的账号密码自愈，再重试一次。
            message = "统一认证已过期，正在尝试自动恢复…"
            val recovery = runCatching {
                AppContainer.sessionRecoveryManager.recoverElectricitySession()
            }.getOrElse {
                SessionRecoveryResult.Failed(it.message ?: "自动恢复失败")
            }
            when (recovery) {
                is SessionRecoveryResult.AlreadyValid,
                is SessionRecoveryResult.AutoLoggedIn -> {
                    val second = repository.refresh()
                    if (second.isSuccess) {
                        reportSuccess(second.getOrThrow())
                    } else {
                        needsLogin = true
                        message = "自动恢复后电费仍读取失败：${second.exceptionOrNull()?.message ?: "未知错误"}"
                    }
                }
                is SessionRecoveryResult.NoCredentials -> {
                    needsLogin = true
                    message = "统一认证已过期，请登录一次；可在「更多 → 自动登录」开启会话失效自动重登。"
                }
                is SessionRecoveryResult.Failed -> {
                    needsLogin = true
                    message = "自动登录失败：${recovery.message}。请手动登录一次。"
                }
            }
            isSyncing = false
        }
    }

    private fun reportSuccess(snapshot: com.ecut.campuspocket.data.remote.electricity.XgwxSnapshot) {
        lastSuccessAt = System.currentTimeMillis()
        val balance = snapshot.balance?.let { "¥%.2f".format(it) } ?: "--"
        message = "已同步 ${snapshot.houseLabel} · 电表余额 $balance"
        // 4×1 桌面看板的余额与「预计可用天数」都来自本地电费采样，落库后立刻刷新
        WidgetRefresher.refreshDormStatusFromContainer()
    }

    fun clearMessage() {
        message = null
        needsLogin = false
    }

    companion object {
        private const val SYNC_THROTTLE_MS = 20_000L

        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                ElectricityViewModel(AppContainer.xgwxElectricityRepository)
            }
        }
    }
}
