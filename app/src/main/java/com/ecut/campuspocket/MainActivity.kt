package com.ecut.campuspocket

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ecut.campuspocket.data.calendar.FestivalInsightEngine
import com.ecut.campuspocket.data.claim.ClaimDeepLink
import com.ecut.campuspocket.data.parcel.ParcelDeepLink
import com.ecut.campuspocket.data.parcel.ParcelImportBus
import com.ecut.campuspocket.navigation.Routes
import com.ecut.campuspocket.navigation.sanitizeIncomingRoute
import com.ecut.campuspocket.navigation.shouldConsumeRouteOnCreate
import com.ecut.campuspocket.ui.CampusPocketRoot
import com.ecut.campuspocket.ui.theme.CampusPocketTheme
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow

/**
 * App 唯一的宿主 Activity。
 *
 * 通知（实况胶囊 / 学习通提醒 / 悬浮挂课）点击后通过 `EXTRA_OPEN_ROUTE` 指定落点。
 * 这条信息必须被当成**一次性事件**消费，不能当成「状态」反复读取。
 *
 * 旧实现的两个问题：
 * 1. Manifest 用的是 `singleTop`：通知 Intent 带 `FLAG_ACTIVITY_NEW_TASK`，
 *    MainActivity 不在任务栈顶时会被**再建一个实例**，两个 Compose host /
 *    两个 NavHost 同时存在 → 「Activity / 路由页面叠加」；
 * 2. 旧实现把 Extra 读进 `mutableStateOf(pendingRoute)`，而 Compose 的
 *    `LaunchedEffect(initialRoute)` 会在**每次重组 / 配置变更重建**时重新读到
 *    仍然躺在 `intent` 里的 Extra，把已经切回首页的用户又拽回课表页，
 *    肉眼表现为「点首页没反应」或「首页一闪又回课表」。
 *
 * 现在三重防护：
 * 1. Manifest 改 `singleTask`，重复点击通知一律走 [onNewIntent]，不再叠加 Activity；
 * 2. 取出路由后**立即** `intent.removeExtra(...)`，同一实例内不可能读第二次；
 * 3. [shouldConsumeRouteOnCreate] 拦住「Activity 重建时 Intent 被系统重新投递」
 *    这个 `removeExtra` 覆盖不到的情形（否则转个屏幕就会被拉回课表页），
 *    并把已消费目标存进 `savedInstanceState` 以便重建后比对。
 *
 * 事件通过容量为 1 的 [openRouteChannel]（`CONFLATED`）投递：Compose 首帧才订阅
 * 也不会漏事件，连续多次通知只保留最新目标，不排队击穿返回栈。
 */
class MainActivity : ComponentActivity() {

    /**
     * 一次性「打开某个路由」事件流。
     *
     * `CONFLATED`：只保留最新一次目标。连续 3 次点击通知落地时，
     * 若 UI 还没来得及消费，中间两次会被覆盖——这正是我们要的
     * 「不堆叠返回栈」语义，而不是排三次导航。
     */
    private val openRouteChannel = Channel<String>(Channel.CONFLATED)

    /**
     * 把 Channel 暴露成 Flow **只做一次**。
     *
     * `receiveAsFlow()` 每次调用都会新建一个 Flow 包装对象；若直接写在 `setContent`
     * 的 lambda 里，Compose 每次重组都会产生新实例，`LaunchedEffect(openRouteEvents)`
     * 便因为 key 变化而反复取消/重建收集器，其间到达的事件就可能被吞掉。
     */
    private val openRouteEvents = openRouteChannel.receiveAsFlow()

    /**
     * 官网 `campuspocket://claim?code=XXXX-XXXX` 深链的一次性事件流。
     *
     * 只传「领取码」（可为空串，表示官网默认的「返回 App」按钮），**不含任何密钥**；
     * 真正的解密私钥永远只在 App 进程内存里，从不经过 URL / 剪贴板 / 剪贴板历史。
     */
    private val claimLinkChannel = Channel<String>(Channel.CONFLATED)

    private val claimLinkEvents = claimLinkChannel.receiveAsFlow()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val incoming = sanitizeIncomingRoute(intent?.getStringExtra(EXTRA_OPEN_ROUTE))
        // 重建场景下先把上一位「已消费目标」接回来，供下面的去重判定使用。
        lastConsumedRoute = savedInstanceState?.getString(STATE_LAST_CONSUMED_ROUTE)
        lastConsumedClaimLink = savedInstanceState?.getString(STATE_LAST_CONSUMED_CLAIM)
        lastConsumedParcelRoute = savedInstanceState?.getString(STATE_LAST_CONSUMED_PARCEL)
        lastConsumedShare = savedInstanceState?.getString(STATE_LAST_CONSUMED_SHARE)

        if (shouldConsumeRouteOnCreate(
                hasSavedInstanceState = savedInstanceState != null,
                lastConsumedRoute = lastConsumedRoute,
                incomingRoute = incoming
            )
        ) {
            consumeRouteFrom(intent)
        } else {
            // 不消费也必须擦掉：Intent 在后续任何一次误读里都不该再带着旧路由。
            intent?.removeExtra(EXTRA_OPEN_ROUTE)
        }

        // 领取码深链同样是一次性事件：Activity 重建时系统会重投递同一个 Intent，
        // 若不按「上次已消费的 URL」去重，转屏就会重复导航并重复发起 fetch。
        val claimLink = intent?.dataString?.takeIf { ClaimDeepLink.parse(it) != null }
        if (claimLink != null && claimLink != lastConsumedClaimLink) {
            consumeClaimLink(claimLink)
        } else if (claimLink != null) {
            intent?.data = null
        }

        // 快递深链：campuspocket://parcel/home 与 campuspocket://parcel/codes。
        val parcelLink = intent?.dataString?.let { ParcelDeepLink.routeFor(it) }
        if (parcelLink != null && parcelLink != lastConsumedParcelRoute) {
            lastConsumedParcelRoute = parcelLink
            intent?.data = null
            openRouteChannel.trySend(parcelLink)
        } else if (parcelLink != null) {
            intent?.data = null
        }

        // 系统分享导入快递文本（ACTION_SEND text/plain）：一次性事件，避免重建时重复导入。
        consumeParcelShare(intent, fromCreate = savedInstanceState != null)

        setContent {
            // 节日限定主题：只在圣诞 / 农历新年的特定日期窗口开放；
            // 用户关闭开关后 StateFlow 立即发射，根布局在下一帧就回到常规主题。
            val seasonalThemeEnabled by AppContainer.preferences.seasonalThemeEnabledFlow
                .collectAsStateWithLifecycle()
            var today by remember { mutableStateOf(java.time.LocalDate.now()) }
            LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
                today = java.time.LocalDate.now()
            }
            val seasonalTheme = remember(today, seasonalThemeEnabled) {
                FestivalInsightEngine.seasonalTheme(today, seasonalThemeEnabled)
            }
            CampusPocketTheme(seasonalTheme = seasonalTheme) {
                CampusPocketRoot(openRouteEvents = openRouteEvents, claimLinkEvents = claimLinkEvents)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // 必须回写：否则后续 getIntent() 仍返回旧的 Intent，Extra 清理也就失去了意义。
        setIntent(intent)
        // Activity 已存活，这是一次真正的「新点击」，无条件消费。
        consumeRouteFrom(intent)
        val incomingData = intent.dataString
        incomingData?.takeIf { ClaimDeepLink.parse(it) != null }?.let { consumeClaimLink(it) }
        ParcelDeepLink.routeFor(incomingData)?.let { route ->
            lastConsumedParcelRoute = route
            intent.data = null
            openRouteChannel.trySend(route)
        }
        consumeParcelShare(intent, fromCreate = false)
    }

    /**
     * 重建后恢复「上次消费过的目标」，让 [shouldConsumeRouteOnCreate] 在
     * 下一次 `onCreate` 能判断出 Intent 里的是不是同一个历史事件。
     */
    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        lastConsumedRoute?.let { outState.putString(STATE_LAST_CONSUMED_ROUTE, it) }
        lastConsumedClaimLink?.let { outState.putString(STATE_LAST_CONSUMED_CLAIM, it) }
        lastConsumedParcelRoute?.let { outState.putString(STATE_LAST_CONSUMED_PARCEL, it) }
        lastConsumedShare?.let { outState.putString(STATE_LAST_CONSUMED_SHARE, it) }
    }

    /** 最近一次已生效的落点路由（仅用于重建后去重，不参与任何 UI 决策）。 */
    private var lastConsumedRoute: String? = null

    /** 最近一次已消费的领取码深链（仅用于重建后去重）。 */
    private var lastConsumedClaimLink: String? = null

    /** 最近一次已消费的快递深链路由（仅用于重建后去重）。 */
    private var lastConsumedParcelRoute: String? = null

    /** 最近一次已导入的分享文本（仅用于重建后去重）。 */
    private var lastConsumedShare: String? = null

    /**
     * 从 [source] 里取出一次落点路由并立刻擦除 Extra。
     *
     * 擦除是第一道防线：`removeExtra` 之后，同一个 Intent 对象在
     * `onResume`、后续 `LaunchedEffect`、以及任何重复读取处都拿不到旧路由。
     */
    private fun consumeRouteFrom(source: Intent?) {
        val target = source ?: return
        val route = sanitizeIncomingRoute(target.getStringExtra(EXTRA_OPEN_ROUTE))
        target.removeExtra(EXTRA_OPEN_ROUTE)
        if (route != null) {
            lastConsumedRoute = route
            // CONFLATED + trySend：永不阻塞主线程，也永远不会让点击事件丢失。
            openRouteChannel.trySend(route)
        }
    }

    /**
     * 系统分享（`ACTION_SEND` + `text/plain`）导入快递文本：
     * 交给 [ParcelImportBus] 缓冲，并导航到快递页消费。取出后立即擦除 Extra。
     */
    private fun consumeParcelShare(source: Intent?, fromCreate: Boolean) {
        val target = source ?: return
        if (target.action != Intent.ACTION_SEND) return
        val text = target.getStringExtra(Intent.EXTRA_TEXT)?.trim().orEmpty()
        target.removeExtra(Intent.EXTRA_TEXT)
        if (text.isEmpty()) return
        if (fromCreate && text == lastConsumedShare) return
        lastConsumedShare = text
        ParcelImportBus.offer(text)
        lastConsumedRoute = Routes.PARCEL_HOME
        openRouteChannel.trySend(Routes.PARCEL_HOME)
    }

    /** 从 [rawUrl] 取出领取码并投递一次（空串 = 官网默认「返回 App」按钮，无码）。 */
    private fun consumeClaimLink(rawUrl: String) {
        val request = ClaimDeepLink.parse(rawUrl) ?: return
        lastConsumedClaimLink = rawUrl
        // 擦掉深链数据：本实例内不可能被第二次读取（重建场景由 lastConsumedClaimLink 兜底）。
        intent?.let { it.data = null }
        claimLinkChannel.trySend(request.code.orEmpty())
    }

    companion object {
        const val EXTRA_OPEN_ROUTE = "open_route"

        /** 保存「上次消费过的落点」，用于重建后识别系统重投递的历史 Intent。 */
        private const val STATE_LAST_CONSUMED_ROUTE = "state_last_consumed_route"

        /** 保存「上次消费过的领取码深链」，作用同上。 */
        private const val STATE_LAST_CONSUMED_CLAIM = "state_last_consumed_claim"

        /** 保存「上次消费过的快递深链路由」，作用同上。 */
        private const val STATE_LAST_CONSUMED_PARCEL = "state_last_consumed_parcel"

        /** 保存「上次导入过的分享文本」，作用同上。 */
        private const val STATE_LAST_CONSUMED_SHARE = "state_last_consumed_share"
    }
}
