package com.ecut.campuspocket.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.os.Bundle
import android.util.Log
import android.view.View
import android.widget.RemoteViews
import com.ecut.campuspocket.AppContainer
import com.ecut.campuspocket.R
import com.ecut.campuspocket.navigation.Routes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

/**
 * 4×1「宿舍看板」桌面小组件：电费余额 / 预计可用天数 / 常用洗衣房空闲台数。
 *
 * ## 数据来源的两条不同路径
 *
 * - **电费**：本地 `electricity_records`（SQLCipher）→ 必须后台查，不能主线程；
 * - **洗衣房**：SharedPreferences 里的「上一次成功快照」→ 纯本地标量读取，
 *   不阻塞、不联网。这条设计的意义在于：即使校园网断了 / U净会话过期，
 *   桌面看板仍能显示「最后一次已知」的空闲台数，而不是一个转圈或空白。
 *
 * 与今日课表小组件一样走 `goAsync()` + `Dispatchers.IO`，`finally` 无条件 `finish()`，
 * 外层 `runCatching` 兜底，保证冷启动 / 数据库未就绪 / ROM 限制下都不 ANR 不崩溃。
 */
class DormStatusWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        if (appWidgetIds.isEmpty()) return
        val appContext = context.applicationContext
        val pendingResult = runCatching { goAsync() }.getOrNull()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        scope.launch {
            try {
                renderAll(appContext, appWidgetManager, appWidgetIds)
            } catch (error: Throwable) {
                Log.w(TAG, "render dorm widget failed", error)
                runCatching {
                    val fallback = WidgetDataFormatter.buildDormStatus(
                        days = emptyList(),
                        laundry = null,
                        today = LocalDate.now()
                    )
                    val views = buildViews(appContext, fallback)
                    appWidgetIds.forEach { id -> appWidgetManager.updateAppWidget(id, views) }
                }.onFailure { Log.w(TAG, "fallback render failed", it) }
            } finally {
                // 无条件收尾：漏掉会让系统判定本次更新未结束并丢弃后续所有刷新
                runCatching { pendingResult?.finish() }
            }
        }
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle
    ) {
        super.onAppWidgetOptionsChanged(context, appWidgetManager, appWidgetId, newOptions)
        onUpdate(context, appWidgetManager, intArrayOf(appWidgetId))
    }

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        runCatching { WidgetRefresher.refreshDormStatus(context) }
    }

    private suspend fun renderAll(
        context: Context,
        manager: AppWidgetManager,
        ids: IntArray
    ) {
        val snapshot = withContext(Dispatchers.IO) { loadSnapshot(context) }
        withContext(Dispatchers.Main) {
            val views = buildViews(context, snapshot)
            ids.forEach { id ->
                runCatching { manager.updateAppWidget(id, views) }
                    .onFailure { Log.w(TAG, "updateAppWidget[$id] failed", it) }
            }
        }
    }

    /** 读电费采样（数据库）+ 洗衣房快照（SharedPreferences），任一失败都降级。 */
    private suspend fun loadSnapshot(context: Context): WidgetDataFormatter.DormStatusSnapshot {
        val days = runCatching {
            AppContainer.electricityRepository.observeDays().first()
        }.getOrElse {
            Log.w(TAG, "load electricity days failed", it)
            emptyList()
        }
        // 洗衣房快照只读 SharedPreferences 标量，不触发任何网络 / 数据库访问
        val laundry = runCatching { AppContainer.preferences.readLaundrySnapshot() }
            .getOrElse {
                Log.w(TAG, "read laundry snapshot failed", it)
                null
            }
        return WidgetDataFormatter.buildDormStatus(
            days = days,
            laundry = laundry,
            today = LocalDate.now()
        ).also { snapshot ->
            Log.d(
                TAG,
                "snapshot balance=${snapshot.balanceText} days=${snapshot.daysLeftText} " +
                    "laundry=${snapshot.laundryText}"
            )
        }
    }

    private fun buildViews(
        context: Context,
        snapshot: WidgetDataFormatter.DormStatusSnapshot
    ): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_dorm_status)
        views.setTextViewText(R.id.widget_dorm_balance, snapshot.balanceText)

        // 样本不足 / 余额已耗尽时该行整体隐藏：绝不显示「可用 -- 天」这种误导性占位
        val daysText = snapshot.daysLeftText
        if (daysText.isNullOrBlank()) {
            views.setViewVisibility(R.id.widget_dorm_days, View.GONE)
        } else {
            views.setViewVisibility(R.id.widget_dorm_days, View.VISIBLE)
            views.setTextViewText(R.id.widget_dorm_days, daysText)
        }

        views.setTextViewText(R.id.widget_dorm_laundry, snapshot.laundryText)
        if (snapshot.laundryStoreName.isBlank()) {
            views.setViewVisibility(R.id.widget_dorm_laundry_store, View.GONE)
        } else {
            views.setViewVisibility(R.id.widget_dorm_laundry_store, View.VISIBLE)
            views.setTextViewText(R.id.widget_dorm_laundry_store, snapshot.laundryStoreName)
        }

        // 余额耗尽：把余额文字换成警示色（深浅色模式各有一套，见 res/values*/colors.xml）
        val balanceColorRes = if (snapshot.isBalanceDepleted) {
            R.color.widget_dorm_balance_alert
        } else {
            R.color.widget_dorm_balance
        }
        views.setTextColor(R.id.widget_dorm_balance, context.getColor(balanceColorRes))

        // 三个独立落点：电费区 → 电费页；洗衣房区 → 洗衣页；整块 → 电费页
        views.trySetClickIntent(
            context,
            R.id.widget_dorm_electricity_area,
            WidgetClickRouter.RC_DORM_ELECTRICITY,
            Routes.ELECTRICITY
        )
        views.trySetClickIntent(
            context,
            R.id.widget_dorm_laundry_area,
            WidgetClickRouter.RC_DORM_LAUNDRY,
            Routes.LAUNDRY
        )
        views.trySetClickIntent(
            context,
            R.id.widget_dorm_root,
            WidgetClickRouter.RC_DORM_ROOT,
            Routes.ELECTRICITY
        )
        return views
    }

    companion object {
        private const val TAG = "DormStatusWidget"
    }
}
