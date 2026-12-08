package com.ecut.campuspocket.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.util.Log

/**
 * 小组件更新的**唯一入口**。
 *
 * ## 为什么不允许各处直接 `AppWidgetManager.updateAppWidget`
 *
 * 数据刷新现在散落在 `ScheduleViewModel` / `ExamsViewModel` / `ElectricityViewModel` /
 * `UjingViewModel` / `CampusAlertWorker` / `LiveUpdateTickReceiver` 六个地方。
 * 若每处各自拼一个 `ComponentName` + `RemoteViews`，崩溃点会有六份，且很容易出现
 * 「只刷新了今日课表、忘了宿舍看板」。这里统一收敛成两种语义：
 *
 * - [refreshTodaySchedule]：只唤醒 4×2（课表 / 考试数据变了）；
 * - [refreshDormStatus]：只唤醒 4×1（电费 / 洗衣房数据变了）；
 * - [refreshAll]：两者都醒（同步收尾、开机、时区变更等粗粒度时机）。
 *
 * ## 两条硬约束
 *
 * 1. **绝不在主线程做 IO**：这里只发广播（`sendBroadcast`），真正的数据库查询由
 *    Provider 的 `goAsync()` + `Dispatchers.IO` 负责。这是「禁止主线程查 SQLCipher」
 *    落地的关键：更新入口越轻，被误用在主线程的风险越小。
 * 2. **任何失败都不能抛给调用方**：小组件是附属功能，`AppWidgetManager` 在某些 ROM
 *    / 冷启动 / 用户已移除全部小组件的情况下会抛 `IllegalArgumentException`。
 *    全部 `runCatching` 兜底，失败只记日志 —— 绝不能因为刷新桌面小组件让同步流程崩掉。
 */
object WidgetRefresher {

    private const val TAG = "WidgetRefresher"

    /**
     * 触发某个 Provider 的 `onUpdate`。
     *
     * 用显式广播而不是直接调 `AppWidgetManager.updateAppWidget([], ...)`：
     * 直接把空 `RemoteViews` 推过去会把已有小组件刷成空白，而显式广播能让
     * Provider 自己决定「有数据就渲染、没数据就展示空态」，也顺带复用了
     * `goAsync()` 那套后台查询逻辑。
     */
    private fun trigger(context: Context, providerClass: Class<*>) {
        runCatching {
            val appContext = context.applicationContext
            val intent = Intent(appContext, providerClass).apply {
                action = AppWidgetManager.ACTION_APPWIDGET_UPDATE
                // 把当前桌面上真实存在的 widgetId 全带上：Provider 侧据此只更新
                // 有效实例，不会因为「广播里没 id」而跳过更新。
                val ids = AppWidgetManager.getInstance(appContext)
                    .getAppWidgetIds(ComponentName(appContext, providerClass))
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids)
            }
            appContext.sendBroadcast(intent)
        }.onFailure { error ->
            Log.w(TAG, "trigger ${providerClass.simpleName} failed", error)
        }
    }

    /** 4×2 今日课表：课表 / 考试 / 调休规则变化后调用。 */
    fun refreshTodaySchedule(context: Context) {
        trigger(context, TodayScheduleWidgetProvider::class.java)
    }

    /** 4×1 宿舍看板：电费采样 / 洗衣房空闲变化后调用。 */
    fun refreshDormStatus(context: Context) {
        trigger(context, DormStatusWidgetProvider::class.java)
    }

    /** 全部小组件（同步收尾、开机、系统时间/时区变化等粗粒度时机）。 */
    fun refreshAll(context: Context) {
        val appContext = context.applicationContext
        // 「全部刷新」通常是粗粒度时机（后台巡检收尾）：桌面上一块小组件都没有时直接返回，
        // 避免每 15 分钟一次的空广播把 Provider 进程拉起来又立刻退出。
        if (!hasTodayScheduleWidgets(appContext) && !hasDormStatusWidgets(appContext)) return
        refreshTodaySchedule(appContext)
        refreshDormStatus(appContext)
    }

    /**
     * 用 `AppContainer` 的进程级 Context 触发，供**没有 Context 参数**的同步路径使用
     * （例如 `ScheduleViewModel.sync()` 成功后的收尾）。
     *
     * 拿不到 Context（容器未初始化）时静默跳过：绝不为了刷新桌面去 `error()` 抛异常。
     */
    /**
     * 用 `AppContainer` 的进程级 Context 触发，供**没有 Context 参数**的同步路径使用
     * （例如 `ScheduleViewModel.sync()` 成功后的收尾）。
     *
     * 拿不到 Context（容器未初始化）时静默跳过：绝不为了刷新桌面去 `error()` 抛异常。
     * 桌面上一个相关小组件都没有时也直接返回 —— 广播虽然便宜，但没必要为
     * 「用户根本没放小组件」的绝大多数场景持续制造唤醒。
     */
    fun refreshTodayScheduleFromContainer() {
        val context = containerContext() ?: return
        if (!hasTodayScheduleWidgets(context)) return
        refreshTodaySchedule(context)
    }

    fun refreshDormStatusFromContainer() {
        val context = containerContext() ?: return
        if (!hasDormStatusWidgets(context)) return
        refreshDormStatus(context)
    }

    private fun containerContext(): Context? = runCatching {
        com.ecut.campuspocket.AppContainer.applicationContext
    }.getOrNull()

    /** 当前是否至少有一个今日课表小组件在桌面上（避免无意义的数据库查询）。 */
    fun hasTodayScheduleWidgets(context: Context): Boolean = runCatching {
        AppWidgetManager.getInstance(context.applicationContext)
            .getAppWidgetIds(ComponentName(context.applicationContext, TodayScheduleWidgetProvider::class.java))
            .isNotEmpty()
    }.getOrDefault(false)

    /** 当前是否至少有一个宿舍看板小组件在桌面上。 */
    fun hasDormStatusWidgets(context: Context): Boolean = runCatching {
        AppWidgetManager.getInstance(context.applicationContext)
            .getAppWidgetIds(ComponentName(context.applicationContext, DormStatusWidgetProvider::class.java))
            .isNotEmpty()
    }.getOrDefault(false)
}
