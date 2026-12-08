package com.ecut.campuspocket.widget

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.ecut.campuspocket.MainActivity

/**
 * 小组件点击 → `MainActivity` 的 `PendingIntent` 构造工具。
 *
 * ## 「点击叠加」是怎么发生的
 *
 * `PendingIntent.getActivity` 的身份由 `(requestCode, Intent 的 filterEquals)` 决定。
 * 若两个不同目标区域（例如「课程区」和「电费区」）**都不带 requestCode**，它们的
 * PendingIntent 会被系统判成同一个，后创建的会把前者的 extras 覆盖掉 —— 用户点了
 * 电费区却跳进课表，或者连点两次之后栈里叠出两个课表页。
 *
 * 因此这里强制要求每个落点自带**独立且稳定的** requestCode，并统一带上
 * `FLAG_ACTIVITY_NEW_TASK | FLAG_ACTIVITY_CLEAR_TOP | FLAG_ACTIVITY_SINGLE_TOP`：
 * - `NEW_TASK`：从桌面进程拉起时必须有，否则 `startActivity` 会抛异常；
 * - `CLEAR_TOP` + `SINGLE_TOP`：把已经存在的唯一 `MainActivity` 捞回前台走
 *   `onNewIntent`，配合 Manifest 的 `launchMode="singleTask"` 杜绝页面叠加；
 * - `data` 用 `campuspocket://widget/<route>`：让两个 PendingIntent 的 Intent
 *   在 `filterEquals` 层面就不可能相同，构成第二层隔离。
 *
 * 路由本身仍走 `MainActivity.EXTRA_OPEN_ROUTE`，与通知的落点机制完全一致，
 * 这样 `MainActivity` 那套「一次性消费 + 重建去重」逻辑对小组件同样生效。
 */
object WidgetClickRouter {

    /** 今日课表「课程区」的独立 requestCode。 */
    const val RC_TODAY_COURSE = 20260901

    /** 今日课表「整块背景」的独立 requestCode（与课程区同落点但分开，避免互相覆盖）。 */
    const val RC_TODAY_ROOT = 20260905

    /** 今日课表「考试角标区」的独立 requestCode（与课程区分开，落点也不同）。 */
    const val RC_TODAY_EXAM = 20260902

    /** 宿舍看板「整块背景」的独立 requestCode。 */
    const val RC_DORM_ROOT = 20260906

    /** 宿舍看板「电费区」的独立 requestCode。 */
    const val RC_DORM_ELECTRICITY = 20260903

    /** 宿舍看板「洗衣房区」的独立 requestCode。 */
    const val RC_DORM_LAUNDRY = 20260904

    /**
     * 全部小组件落点的 requestCode 集合。
     *
     * 供单测断言「两两不同」：一旦有人新增落点时随手复用旧常量，
     * 两个区域的 `PendingIntent` 会互相覆盖（表现是点了洗衣房却跳电费页）。
     */
    val ALL_REQUEST_CODES: Set<Int> = setOf(
        RC_TODAY_COURSE,
        RC_TODAY_ROOT,
        RC_TODAY_EXAM,
        RC_DORM_ROOT,
        RC_DORM_ELECTRICITY,
        RC_DORM_LAUNDRY
    )

    /**
     * 构造一个打开 [route] 的 `PendingIntent`。
     *
     * @param requestCode 必须与其它落点不同（见本文件顶部的常量）。
     * @param route [com.ecut.campuspocket.navigation.Routes] 中的目标路由。
     */
    fun build(context: Context, requestCode: Int, route: String): PendingIntent? = runCatching {
        val appContext = context.applicationContext
        val intent = Intent(appContext, MainActivity::class.java).apply {
            action = Intent.ACTION_MAIN
            putExtra(MainActivity.EXTRA_OPEN_ROUTE, route)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP
            // 唯一的 data：保证不同落点在 filterEquals 上互不相同，
            // 即便将来有人误写同一个 requestCode 也不会互相覆盖。
            data = Uri.parse("campuspocket://widget/$route/$requestCode")
        }
        PendingIntent.getActivity(
            appContext,
            requestCode,
            intent,
            // FLAG_IMMUTABLE 是 Android 12+ 的硬性要求（可变 PendingIntent 需显式声明）
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }.getOrNull()
}
