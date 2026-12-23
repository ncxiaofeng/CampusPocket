package com.ecut.campuspocket.data.notifications

import android.content.Context
import com.ecut.campuspocket.AppContainer

/**
 * 快递待取实况通知的同步入口。
 *
 * 通知监听服务 / 短信扫描 / 快递页操作在入库或核销后调用 [refresh]，
 * 由数据库当前待取快照驱动实况通知：有待取就展示，归零自动取消。
 */
object ParcelLiveSync {

    suspend fun refresh(context: Context) {
        val appContext = context.applicationContext
        val pending = runCatching {
            AppContainer.parcelRepository.getPendingPickup()
        }.getOrDefault(emptyList())
        LiveUpdateManager.syncParcelPending(appContext, pending)
    }
}
