package com.ecut.campuspocket.navigation

/**
 * 顶层 Tab（底栏 4 个入口）路由的**唯一事实来源**。
 *
 * 底栏渲染、NavHost 的 `startDestination`、以及「点击通知应该以 Tab 语义落地」
 * 这三处必须共用同一份集合：任何一处各自维护一份字符串列表，都会出现
 * 「通知落的是课表、底栏却高亮首页」这类选中态错位，进而让底栏点击失效。
 */
object TopLevelRoutes {

    /** 首页：NavHost 的 `startDestination`，永远是返回栈的根，不允许被通知参数改写。 */
    const val ROOT: String = Routes.TODAY

    /** 底栏从左到右的 4 个顶层 Tab。 */
    val ALL: List<String> = listOf(
        Routes.TODAY,
        Routes.SCHEDULE,
        Routes.CAMPUS_CARD,
        Routes.MORE
    )

    val SET: Set<String> = ALL.toSet()

    fun isTopLevel(route: String?): Boolean = route != null && route in SET
}

/**
 * 一次顶层 Tab 切换所需的导航参数（纯数据，便于 JVM 单测直接断言）。
 *
 * 为什么要显式建模而不是把参数散落在 `navigate {}` 里：
 * 回首页与去其它 Tab 的语义**必须不同**，写错任意一个就会复现
 * 「从通知落在课表页后点首页没反应 / 被 restoreState 拉回课表页」。
 *
 * - `popUpToRoot`：始终 `popUpTo(startDestination)`，把根之上的所有页面弹掉；
 * - 回 [TopLevelRoutes.ROOT] 时 `saveState = false` 且 `restoreState = false`：
 *   绝不把刚弹掉的课表页保存成「首页的历史栈」，否则 `restoreState = true`
 *   会把它原样恢复回来，表现就是点了首页却还停在课表页；
 * - 去其它 Tab 时沿用 `saveState = true` + `restoreState = true`：
 *   保留各 Tab 自己的滚动位置与二级页面栈（官方推荐写法）。
 */
data class TabNavPlan(
    val popUpToRoot: Boolean,
    val saveState: Boolean,
    val launchSingleTop: Boolean,
    val restoreState: Boolean
)

/**
 * 计算切换到 [route] 时应使用的导航参数。
 *
 * 对同一个目标重复调用是幂等的（`launchSingleTop` + 弹到根），
 * 因此底栏重复点击、连点、通知反复拉起都不会堆积冗余返回栈。
 */
fun tabNavPlanFor(route: String): TabNavPlan {
    val isRoot = route == TopLevelRoutes.ROOT
    return TabNavPlan(
        popUpToRoot = true,
        saveState = !isRoot,
        launchSingleTop = true,
        restoreState = !isRoot
    )
}

/**
 * 校验通知 / 外部入口携带的目标路由。
 *
 * 空白串（`putExtra` 写了个空字符串、或 Extra 被清理过）一律折叠为 `null`，
 * 避免 `navigate("")` 抛异常或落到一个不存在的路由上。
 */
fun sanitizeIncomingRoute(raw: String?): String? =
    raw?.trim()?.takeIf { it.isNotEmpty() }

/**
 * 把通知目标路由解析成两种落地方式之一：
 *
 * - 顶层 Tab（首页 / 课表 / 校园卡 / 更多）：必须走底栏同一套 [tabNavPlanFor] 语义，
 *   这样底部导航栏的选中态会跟着 `currentBackStackEntryAsState` 自动同步，
 *   且返回栈永远只有「根 + 1 层」；
 * - 二级页面（学习通 / 智慧树 / 教务等）：直接 `navigate` 压栈，保持原有返回习惯。
 */
fun resolveRouteTarget(raw: String?): RouteTarget? {
    val route = sanitizeIncomingRoute(raw) ?: return null
    return if (TopLevelRoutes.isTopLevel(route)) {
        RouteTarget(route = route, asTopLevelTab = true)
    } else {
        RouteTarget(route = route, asTopLevelTab = false)
    }
}

/** [resolveRouteTarget] 的结果。 */
data class RouteTarget(
    val route: String,
    val asTopLevelTab: Boolean
)
