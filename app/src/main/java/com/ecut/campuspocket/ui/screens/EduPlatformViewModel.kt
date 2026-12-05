package com.ecut.campuspocket.ui.screens

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.launch

/**
 * 在线课程平台公共 ViewModel 基类。
 *
 * 统一管理登录态、加载态、错误与提示消息，并提供带节流的 refresh() 与 logout() 模板方法，
 * 供新增平台（如智慧树）直接复用，同时保持现有 ChaoxingViewModel 兼容稳定。
 */
abstract class EduPlatformViewModel(
    private val refreshThrottleMs: Long = 10_000L
) : ViewModel() {

    var loggedIn by mutableStateOf(false)
        protected set
    var loading by mutableStateOf(false)
        protected set
    var error by mutableStateOf<String?>(null)
        protected set
    var message by mutableStateOf<String?>(null)
        protected set

    private var lastRefreshAt = 0L

    protected abstract suspend fun checkHasSession(): Boolean
    protected abstract suspend fun onLoadPlatformData()
    protected abstract suspend fun onClearPlatformSession()

    fun refresh(force: Boolean = false) {
        if (loading) return
        val now = System.currentTimeMillis()
        if (!force && now - lastRefreshAt < refreshThrottleMs) return
        lastRefreshAt = now

        viewModelScope.launch {
            loading = true
            error = null
            val hasSession = runCatching { checkHasSession() }.getOrDefault(false)
            loggedIn = hasSession
            if (hasSession) {
                runCatching { onLoadPlatformData() }.onFailure { err ->
                    lastRefreshAt = 0L
                    error = err.message ?: "平台数据加载失败"
                }
            }
            loading = false
        }
    }

    fun logout(successMessage: String = "已退出登录") {
        viewModelScope.launch {
            runCatching { onClearPlatformSession() }
            // 关键（退出重登止血）：节流时间戳必须随退出一起清零。
            // 否则退出后 10 秒内重新登录时，首页 ON_RESUME 发起的那次非强制 refresh()
            // 会被 `now - lastRefreshAt < refreshThrottleMs` 直接吞掉，
            // 表现为「刚登录成功但界面空白、要再切一次页面才出数据」。
            lastRefreshAt = 0L
            loggedIn = false
            error = null
            message = successMessage
        }
    }

    fun clearMessage() {
        message = null
    }
}
