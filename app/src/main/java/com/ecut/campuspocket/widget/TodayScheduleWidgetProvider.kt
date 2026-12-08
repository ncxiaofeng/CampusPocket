package com.ecut.campuspocket.widget

import android.app.PendingIntent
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
import java.time.LocalDateTime

/**
 * 4×2「今日课表」桌面小组件。
 *
 * ## 为什么必须 `goAsync()` + 后台线程
 *
 * 课表存在 **SQLCipher** 加密库里。`onUpdate` 跑在主线程，而 SQLCipher 首次打开
 * 要 `System.loadLibrary` + 派生密钥 + 解密数据页，冷启动（例如重启手机后系统
 * 一次性刷全部小组件）时轻松超过 5 秒 —— 直接在主线程查就是 ANR，
 * 严重时还会被系统判定「小组件宿主无响应」而直接杀掉。
 *
 * 因此这里固定三段式：
 * 1. `goAsync()` 拿到 `PendingResult`，把系统的「本次更新尚未结束」计时权握在手里；
 * 2. 切到 `Dispatchers.IO` 查数据 + 渲染 `RemoteViews` + `updateAppWidget`；
 * 3. `finally` 里**无条件** `pendingResult.finish()`。
 *
 * 第 3 步是最容易漏的一处：漏了 `finish()` 会让系统认为该次更新永不结束，
 * 之后 `updatePeriodMillis` 与我们的显式广播刷新都会被直接丢弃（桌面从此不再更新）；
 * 外层 `runCatching` 则保证「数据库尚未就绪 / 容器未初始化 / ROM 权限异常」任何一种
 * 失败都不会让广播退出时崩溃。
 */
class TodayScheduleWidgetProvider : AppWidgetProvider() {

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
                Log.w(TAG, "render today schedule widget failed", error)
                // 失败也要给出一份可渲染的空态，绝不能让桌面留着上一次的旧内容装成新数据
                runCatching {
                    val fallback = WidgetDataFormatter.buildTodaySchedule(
                        courses = emptyList(),
                        exams = emptyList(),
                        now = LocalDateTime.now()
                    )
                    val views = buildViews(appContext, fallback)
                    appWidgetIds.forEach { id ->
                        appWidgetManager.updateAppWidget(id, views)
                    }
                }.onFailure { Log.w(TAG, "fallback render failed", it) }
            } finally {
                // 无条件收尾：漏掉会让系统判定本次更新未结束并丢弃后续刷新
                runCatching { pendingResult?.finish() }
            }
        }
    }

    /** 用户拉伸 / 缩小小组件时重算一次，让文字不被裁切。 */
    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle
    ) {
        super.onAppWidgetOptionsChanged(context, appWidgetManager, appWidgetId, newOptions)
        onUpdate(context, appWidgetManager, intArrayOf(appWidgetId))
    }

    /** 第一个实例被添加到桌面时立刻渲染，不必等 30 分钟的周期刷新。 */
    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        runCatching { WidgetRefresher.refreshTodaySchedule(context) }
    }

    private suspend fun renderAll(
        context: Context,
        manager: AppWidgetManager,
        ids: IntArray
    ) {
        val snapshot = withContext(Dispatchers.IO) { loadSnapshot(context) }
        // updateAppWidget 需要主线程（RemoteViews 内部会 bind 到 AppWidget 服务）
        withContext(Dispatchers.Main) {
            val views = buildViews(context, snapshot)
            ids.forEach { id ->
                runCatching { manager.updateAppWidget(id, views) }
                    .onFailure { Log.w(TAG, "updateAppWidget[$id] failed", it) }
            }
        }
    }

    /**
     * 读取课表 / 考试 / 调休规则并生成快照。
     *
     * 三处数据分别 `runCatching`：课表 / 考试要走数据库，调休规则在 SharedPreferences。
     * 任何一个读取失败都降级成空列表继续渲染，而不是让整块小组件空白或崩溃。
     */
    private suspend fun loadSnapshot(context: Context): WidgetDataFormatter.TodayScheduleSnapshot {
        val now = LocalDateTime.now()
        val courses = runCatching {
            AppContainer.scheduleRepository.observeCourses().first()
        }.getOrElse {
            Log.w(TAG, "load courses failed", it)
            emptyList()
        }
        val exams = runCatching {
            AppContainer.examRepository.observeExams().first()
        }.getOrElse {
            Log.w(TAG, "load exams failed", it)
            emptyList()
        }
        val adjustments = runCatching {
            AppContainer.scheduleAdjustments.adjustments.value
        }.getOrElse { emptyList() }

        return WidgetDataFormatter.buildTodaySchedule(
            courses = courses,
            exams = exams,
            adjustments = adjustments,
            now = now
        ).also { snapshot ->
            Log.d(
                TAG,
                "snapshot today=${now.toLocalDate()} headline=${snapshot.headline} " +
                    "title=${snapshot.title} courses=${snapshot.totalCourseCount} " +
                    "exams=${exams.size} adjustments=${adjustments.size}"
            )
        }
    }

    private fun buildViews(
        context: Context,
        snapshot: WidgetDataFormatter.TodayScheduleSnapshot
    ): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_today_schedule)
        views.setTextViewText(R.id.widget_today_headline, snapshot.headline)
        views.setTextViewText(R.id.widget_today_title, snapshot.title)

        if (snapshot.timeRange.isBlank()) {
            views.setViewVisibility(R.id.widget_today_time, View.GONE)
        } else {
            views.setViewVisibility(R.id.widget_today_time, View.VISIBLE)
            views.setTextViewText(R.id.widget_today_time, snapshot.timeRange)
        }
        views.setTextViewText(R.id.widget_today_location, snapshot.location)
        views.setTextViewText(R.id.widget_today_remaining, snapshot.remainingText)

        val badge = snapshot.examBadge
        if (badge.isNullOrBlank()) {
            views.setViewVisibility(R.id.widget_today_exam_badge, View.GONE)
        } else {
            views.setViewVisibility(R.id.widget_today_exam_badge, View.VISIBLE)
            views.setTextViewText(R.id.widget_today_exam_badge, badge)
            // 角标是独立落点：此刻用户关心的是考场与座位，直接去考试页
            views.trySetClickIntent(
                context,
                R.id.widget_today_exam_badge,
                WidgetClickRouter.RC_TODAY_EXAM,
                Routes.EXAMS
            )
        }

        // 课程区 / 整块点击都落课表页；独立 requestCode 与角标互不覆盖
        val coursePending = WidgetClickRouter.build(
            context,
            WidgetClickRouter.RC_TODAY_COURSE,
            Routes.SCHEDULE
        )
        if (coursePending != null) {
            views.setOnClickPendingIntent(R.id.widget_today_course_area, coursePending)
        }
        // 整块背景也去课表页，但用独立 requestCode 避免与课程区互相覆盖
        views.trySetClickIntent(
            context,
            R.id.widget_today_root,
            WidgetClickRouter.RC_TODAY_ROOT,
            Routes.SCHEDULE
        )
        return views
    }

    companion object {
        private const val TAG = "TodayScheduleWidget"
    }
}

/**
 * 安全地挂点击 Intent：`PendingIntent` 构造失败时（极少见，ROM 限制）
 * 宁可这块区域不响应点击，也不能让整块小组件渲染失败。
 */
internal fun RemoteViews.trySetClickIntent(
    context: Context,
    viewId: Int,
    requestCode: Int,
    route: String
) {
    val pending: PendingIntent = WidgetClickRouter.build(context, requestCode, route) ?: return
    setOnClickPendingIntent(viewId, pending)
}
