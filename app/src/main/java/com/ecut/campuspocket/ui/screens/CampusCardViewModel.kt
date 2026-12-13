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
import com.ecut.campuspocket.data.remote.card.CampusCardBill
import com.ecut.campuspocket.data.remote.card.CampusCardClient
import com.ecut.campuspocket.data.remote.card.CampusCardOverview
import com.ecut.campuspocket.data.remote.card.reconcileCampusCardOverview
import com.ecut.campuspocket.network.SessionExpiredException
import kotlinx.coroutines.launch

class CampusCardViewModel(
    private val client: CampusCardClient
) : ViewModel() {

    var overview by mutableStateOf<CampusCardOverview?>(null)
        private set

    var bills by mutableStateOf<List<CampusCardBill>>(emptyList())
        private set

    var total by mutableStateOf(0)
        private set

    var isLoading by mutableStateOf(false)
        private set

    var isLoadingMore by mutableStateOf(false)
        private set

    var message by mutableStateOf<String?>(null)
        private set

    var needsLogin by mutableStateOf(false)
        private set

    private var nextPage = 2
    private var lastSuccessAt = 0L
    private var lastAttemptAt = 0L

    /**
     * 服务端 `MONTHBILL` 原始值。展示用 [overview] 会叠加本地当月流水汇总，
     * 分页加载更多流水后需要基于这份原始值重新纠偏，避免把上一次的补齐结果重复累加。
     */
    private var serverOverview: CampusCardOverview? = null

    init {
        load()
    }

    /**
     * 首页使用：有数据且未过期就不打扰接口；
     * 刚失败过也先等一会儿，避免每次回到前台都重试。
     */
    fun ensureFresh(maxAgeMillis: Long = 5 * 60 * 1000L) {
        val now = System.currentTimeMillis()
        if (isLoading) return
        if (overview != null && now - lastSuccessAt < maxAgeMillis) return
        if (now - lastAttemptAt < 15_000L) return
        load()
    }

    fun load() {
        if (isLoading) return
        viewModelScope.launch {
            isLoading = true
            lastAttemptAt = System.currentTimeMillis()
            message = null
            needsLogin = false
            runCatching {
                val overview = client.fetchOverview()
                val page = client.fetchBills(page = 1, pageSize = PAGE_SIZE)
                overview to page
            }.fold(
                onSuccess = { (serverOverview, page) ->
                    this@CampusCardViewModel.serverOverview = serverOverview
                    this@CampusCardViewModel.overview =
                        reconcileCampusCardOverview(serverOverview, page.items)
                    bills = page.items
                    total = page.total
                    nextPage = 2
                    lastSuccessAt = System.currentTimeMillis()
                    message = null
                },
                onFailure = { error ->
                    needsLogin = error is SessionExpiredException
                    message = if (needsLogin) {
                        "一卡通需要在线会话：点右侧按钮打开官方页加载一次，再返回刷新"
                    } else {
                        "读取失败：${error.message ?: "请检查网络连接"}"
                    }
                }
            )
            isLoading = false
        }
    }

    fun loadMore() {
        if (isLoadingMore || isLoading || bills.size >= total) return
        viewModelScope.launch {
            isLoadingMore = true
            runCatching { client.fetchBills(page = nextPage, pageSize = PAGE_SIZE) }
                .onSuccess { page ->
                    val merged = bills + page.items
                    bills = merged
                    total = page.total
                    nextPage += 1
                    // 分页补齐后按全部已加载流水重新汇总，避免跨月/翻页漏算。
                    val base = serverOverview
                    if (base != null) {
                        overview = reconcileCampusCardOverview(base, merged)
                    }
                }
                .onFailure { error ->
                    needsLogin = error is SessionExpiredException
                    message = if (needsLogin) {
                        "一卡通需要在线会话：点右侧按钮打开官方页加载一次，再返回刷新"
                    } else {
                        "加载更多失败：${error.message ?: "请检查网络连接"}"
                    }
                }
            isLoadingMore = false
        }
    }

    fun clearMessage() {
        message = null
        needsLogin = false
    }

    companion object {
        private const val PAGE_SIZE = 30

        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                CampusCardViewModel(client = AppContainer.campusCardClient)
            }
        }
    }
}
