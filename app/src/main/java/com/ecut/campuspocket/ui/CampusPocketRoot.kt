package com.ecut.campuspocket.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.webkit.CookieManager
import android.widget.Toast
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CreditCard
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Assignment
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.CreditCard
import androidx.compose.material.icons.outlined.DateRange
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.LocalLaundryService
import androidx.compose.material.icons.outlined.LocalLibrary
import androidx.compose.material.icons.outlined.LocalShipping
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.PrivacyTip
import androidx.compose.material.icons.outlined.School
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ecut.campuspocket.ui.components.AppCard
import com.ecut.campuspocket.ui.components.AppUpdateDialog
import com.ecut.campuspocket.ui.components.GlassBackdrop
import com.ecut.campuspocket.ui.components.GlassOverlay
import com.ecut.campuspocket.ui.components.IconBadge
import com.ecut.campuspocket.ui.components.LiquidGlassBottomBar
import com.ecut.campuspocket.ui.components.LiquidGlassBottomBarHeight
import com.ecut.campuspocket.ui.components.LiquidGlassTabItem
import com.ecut.campuspocket.ui.components.LocalWeatherCardRegistry
import com.ecut.campuspocket.ui.components.WeatherCardBoundsRegistry
import com.ecut.campuspocket.ui.components.WeatherForegroundOverlay
import com.ecut.campuspocket.ui.components.glassBorderBrush
import com.ecut.campuspocket.ui.components.isGlassDark
import com.ecut.campuspocket.ui.liquid.LiquidEdgeFadeOverlay
import com.ecut.campuspocket.ui.liquid.LiquidGlassQuality
import com.ecut.campuspocket.ui.liquid.LiquidGlassSurface
import com.ecut.campuspocket.ui.liquid.LiquidGlassTier
import com.ecut.campuspocket.ui.liquid.LocalAnimatedVisibilityScope
import com.ecut.campuspocket.ui.liquid.LocalLiquidBackdrop
import com.ecut.campuspocket.ui.liquid.LocalLiquidGlassQuality
import com.ecut.campuspocket.ui.liquid.LocalSharedTransitionScope
import com.ecut.campuspocket.ui.liquid.liquidModalSheetContainerColor
import com.ecut.campuspocket.ui.liquid.liquidModalSheetScrimColor
import com.ecut.campuspocket.ui.screens.HyperWeatherScreen
import com.ecut.campuspocket.ui.screens.ZhihuishuScreen
import com.ecut.campuspocket.ui.screens.ZhihuishuWebScreen
import com.ecut.campuspocket.ui.theme.ActionGreen
import com.ecut.campuspocket.ui.theme.ActionGreenBright
import com.ecut.campuspocket.ui.theme.ActionGreenDeep
import com.ecut.campuspocket.ui.theme.TealPrimary
import com.ecut.campuspocket.ui.theme.WarningAmber
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.ecut.campuspocket.AppContainer
import com.ecut.campuspocket.BuildConfig
import com.ecut.campuspocket.data.notifications.LiveUpdateManager
import com.ecut.campuspocket.data.remote.update.AppUpdateInfo
import com.ecut.campuspocket.data.remote.update.UpdateChecker
import com.ecut.campuspocket.navigation.Routes
import com.ecut.campuspocket.navigation.TopLevelRoutes
import com.ecut.campuspocket.navigation.resolveRouteTarget
import com.ecut.campuspocket.navigation.tabNavPlanFor
import com.ecut.campuspocket.network.CampusEndpoints
import com.ecut.campuspocket.network.CampusNetworkState
import com.ecut.campuspocket.network.CampusNetworkStatus
import com.ecut.campuspocket.network.CasAutoLogin
import com.ecut.campuspocket.network.SessionRecoveryResult
import com.ecut.campuspocket.ui.screens.AboutScreen
import com.ecut.campuspocket.ui.screens.AiSettingsScreen
import com.ecut.campuspocket.ui.screens.ApiSettingsSection
import com.ecut.campuspocket.ui.screens.AutoLoginScreen
import com.ecut.campuspocket.ui.screens.CampusCardScreen
import com.ecut.campuspocket.ui.screens.CampusRunScreen
import com.ecut.campuspocket.ui.screens.ChaoxingScreen
import com.ecut.campuspocket.ui.screens.CampusWebPageScreen
import com.ecut.campuspocket.ui.screens.WebAutoLoginMode
import com.ecut.campuspocket.ui.screens.ClassroomsScreen
import com.ecut.campuspocket.ui.screens.ElectricityScreen
import com.ecut.campuspocket.ui.screens.ExamsScreen
import com.ecut.campuspocket.ui.screens.GradesScreen
import com.ecut.campuspocket.ui.screens.HuiLifeScreen
import com.ecut.campuspocket.ui.screens.LibrarySeatsScreen
import com.ecut.campuspocket.ui.screens.LoginWebViewScreen
import com.ecut.campuspocket.ui.screens.MoreScreen
import com.ecut.campuspocket.ui.screens.MissingConfigScreen
import com.ecut.campuspocket.ui.screens.NoticesScreen
import com.ecut.campuspocket.ui.screens.ParcelIdentityCodeScreen
import com.ecut.campuspocket.ui.screens.ParcelScreen
import com.ecut.campuspocket.ui.screens.PlaceholderScreen
import com.ecut.campuspocket.ui.screens.RuntimeConfigScreen
import com.ecut.campuspocket.ui.screens.ScheduleScreen
import com.ecut.campuspocket.ui.screens.SyncScreen
import com.ecut.campuspocket.ui.screens.TodayScreen
import com.ecut.campuspocket.ui.screens.UjingLoginWebViewScreen
import com.ecut.campuspocket.ui.screens.UjingScreen
import com.ecut.campuspocket.ui.liquid.backdrop.layerBackdrop
import com.ecut.campuspocket.ui.liquid.backdrop.rememberLayerBackdrop
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * 零信任教务代理后台预热的轻节流：
 * 冷启动与「检测到校外」两个入口可能同时触发，串行执行且 60 秒内只跑一次，
 * 避免重复并发网络请求与验证码风控。
 */
private object JwProxyWarmupThrottle {
    private const val INTERVAL_MS = 60_000L
    private val mutex = Mutex()
    private var lastAttemptAt = 0L

    suspend fun run(block: suspend () -> Unit) {
        mutex.withLock {
            val now = System.currentTimeMillis()
            if (now - lastAttemptAt < INTERVAL_MS) return
            lastAttemptAt = now
            block()
        }
    }
}

private data class TabItem(
    val route: String,
    val label: String,
    val icon: ImageVector,
    val selectedIcon: ImageVector
)

private val tabs = listOf(
    TabItem(TopLevelRoutes.ROOT, "首页", Icons.Outlined.Home, Icons.Filled.Home),
    TabItem(Routes.SCHEDULE, "课表", Icons.Outlined.DateRange, Icons.Filled.DateRange),
    TabItem(Routes.CAMPUS_CARD, "校园卡", Icons.Outlined.CreditCard, Icons.Filled.CreditCard),
    TabItem(Routes.MORE, "更多", Icons.Outlined.Menu, Icons.Filled.Menu)
)

private val topLevelRoutes: Set<String> = TopLevelRoutes.SET

/**
 * 顶部浮层横幅的「净占位高度」。
 *
 * 横幅本身是浮层（叠在 NavHost 之上，不再把页面向下挤压），但对顶层页面来说，
 * 首屏内容必须让开这块被玻璃横幅遮住的区域，否则标题会被压住；
 * 反之若不留白，卡片向上滚动时又会从横幅下沿被「硬切」一刀。
 *
 * 因此根布局把本体测出的高度减去页面自身已有的状态栏基准（顶层页一律
 * `statusBarsPadding` / `top = statusBarTop`），只下发差值给 4 个顶层页面，
 * 由各页面自行追加到滚动内容的 `contentPadding.top`。无横幅时恒为 `0.dp`。
 */
val LocalTopBannerHeight = compositionLocalOf { 0.dp }

/**
 * 是否为「顶层 Tab ↔ 顶层 Tab」之间的切换。
 *
 * 这种情况下必须禁用 NavHost 的淡入淡出转场：默认 700ms 的转场会让
 * 新旧两个顶层页面在同一帧里同时合成（双份整屏绘制），是切 Tab 掉帧的元凶。
 */
private fun isTopLevelRouteSwap(initialRoute: String?, targetRoute: String?): Boolean =
    initialRoute != null &&
        targetRoute != null &&
        initialRoute in topLevelRoutes &&
        targetRoute in topLevelRoutes

/**
 * 底栏 Tab 数据提升为顶层只读常量：
 * 若在 `bottomBar` lambda 内 `tabs.map { ... }`，每次重组都会生成新的 `List` 实例，
 * 破坏 `LiquidGlassBottomBar(tabs = ...)` 的参数稳定性并触发无谓重组。
 */
private val liquidGlassTabs: List<LiquidGlassTabItem> = tabs.map {
    LiquidGlassTabItem(
        label = it.label,
        icon = it.icon,
        selectedIcon = it.selectedIcon
    )
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun CampusPocketRoot(
    /**
     * 通知 / 外部入口的一次性落点事件流。
     *
     * 消费方只订阅、不持有状态：每条事件到达时导航一次，然后由上游（Activity）
     * 负责擦掉 Intent 里的 Extra。Compose 重组、配置变更、`ON_RESUME` 都不会
     * 让同一条事件重新发出，因此不可能把已经回到首页的用户再拽去课表页。
     */
    openRouteEvents: Flow<String> = emptyFlow(),
    /**
     * 官网验证成功后 `campuspocket://claim?code=...` 回跳的一次性事件流。
     *
     * 空串表示官网默认「返回 App」按钮（没有带码），同样落到「高级配置」页，
     * 由页面提示用户重新获取本机领取码。回跳事件绝不携带任何密钥。
     */
    claimLinkEvents: Flow<String> = emptyFlow()
) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // 统一身份认证主凭据（CASTGC）：真正决定“是否已登录”的那一个。
    val casMasterCredential by AppContainer.authRepository
        .observeCredential(CampusEndpoints.SYSTEM_CAS_MASTER)
        .collectAsStateWithLifecycle(initialValue = null)
    val vpnCredential by AppContainer.authRepository
        .observeCredential(CampusEndpoints.SYSTEM_CAS)
        .collectAsStateWithLifecycle(initialValue = null)
    val proxyCredential by AppContainer.authRepository
        .observeCredential(CampusEndpoints.SYSTEM_JW_PROXY)
        .collectAsStateWithLifecycle(initialValue = null)
    val sessionExpired by SessionState.expired.collectAsStateWithLifecycle()
    val networkState by CampusNetworkStatus.state.collectAsStateWithLifecycle()
    var autoJumpHandled by rememberSaveable { mutableStateOf(false) }
    var showQuickActions by rememberSaveable { mutableStateOf(false) }
    var autoUpdateInfo by remember { mutableStateOf<AppUpdateInfo?>(null) }
    // 液态玻璃画质：设置页写入后 StateFlow 立即发射，经 static CompositionLocal 下发；
    // 读取方（LiquidGlassSurface 等）单独重组，不会带着整棵页面树一起重绘。
    val liquidGlassQuality by AppContainer.preferences.liquidGlassQualityFlow
        .collectAsStateWithLifecycle()
    // v6 T2：全应用唯一的离屏背景录制源（单层链式液态玻璃）。
    //
    // `Modifier.layerBackdrop(glassBackdrop)` 挂在包裹「底层背景 + 4 个一级 Tab 的 NavHost」
    // 的内容容器上；底栏 / `+` 岛 / 课表顶栏胶囊 / 顶部提示条都通过 LocalLiquidBackdrop
    // 采样同一份离屏图层 —— 校园卡流水滚到悬浮底栏背后时会被真实模糊，
    // 而不是只模糊到一层空背景。天气雨滴层刻意留在这个图层之外，绝不拖累每帧重录。
    val glassBackdrop = rememberLayerBackdrop()
    val layoutDirection = LocalLayoutDirection.current
    val showBottomBar = currentRoute != null && currentRoute in topLevelRoutes
    // 卡片碰撞注册表（普通 ConcurrentHashMap）：供前景天气交互层做落点/积雪/光束定位。
    // 全应用只此一份，向下通过 staticCompositionLocalOf 下发，滚动期间 0 次重组。
    val weatherCardRegistry = remember { WeatherCardBoundsRegistry() }

    /**
     * 底栏 Tab 切换（也是所有「跳到某个顶层页」的唯一入口）。
     *
     * 必须先 `popUpTo(根路由)` 把栈顶页面全部弹掉，再 `navigate` 目标 Tab：
     *
     * - 回「首页」时**不保存也不恢复**任何状态（`tabNavPlanFor` 里 `isRoot = true`）。
     *   这是本次「点首页没反应」的根因修复：旧实现无条件 `saveState = true` +
     *   `restoreState = true`，在从通知落进课表页（栈为 `首页 → 课表`）后点首页时，
     *   `popUpTo(根)` 弹掉课表并把它的状态存了起来，紧接着 `navigate(首页)` 又带着
     *   `restoreState = true`，Navigation 会把刚存下的课表栈重新灌回来——
     *   结果是「点了首页，界面又停在课表」，肉眼就是完全没响应。
     * - 去其它 Tab 时保留 `saveState/restoreState`，滚动位置与二级页面栈不丢。
     *
     * 无论冷启动通知、热启动通知还是连续多次通知进入课表页，栈都恒为
     * `首页 → 课表`（根永远在最底），所以回首页后按一次返回键即直接回桌面。
     */
    fun openTab(route: String) {
        val plan = tabNavPlanFor(route)
        navController.navigate(route) {
            if (plan.popUpToRoot) {
                popUpTo(navController.graph.findStartDestination().id) {
                    saveState = plan.saveState
                }
            }
            launchSingleTop = plan.launchSingleTop
            restoreState = plan.restoreState
        }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        scope.launch { CampusNetworkStatus.refresh() }
    }

    // 每次冷启动检查一次更新；用户可在「关于」里关闭。
    LaunchedEffect(Unit) {
        if (!AppContainer.preferences.autoCheckUpdates) return@LaunchedEffect
        val result = withContext(Dispatchers.IO) {
            UpdateChecker(AppContainer.baseHttpClient).check(BuildConfig.VERSION_NAME)
        }
        result.getOrNull()?.let { autoUpdateInfo = it }
    }

    // 开启了「自动登录」时，启动后静默检查/恢复一次统一认证会话，并预热校外教务代理会话。
    LaunchedEffect(Unit) {
        if (AppContainer.preferences.autoLoginEnabled &&
            AppContainer.credentialVault.hasCredentials
        ) {
            withContext(Dispatchers.IO) {
                runCatching { AppContainer.sessionRecoveryManager.recoverCasSession() }
                JwProxyWarmupThrottle.run {
                    runCatching { AppContainer.sessionRecoveryManager.recoverJwProxySession() }
                }
            }
        }
    }

    // 检测到校外时再静默预热一次零信任教务代理会话（与冷启动入口共用节流，不会并发重复）。
    LaunchedEffect(networkState) {
        if (networkState is CampusNetworkState.OffCampus &&
            AppContainer.sessionRecoveryManager.isAutoLoginReady()
        ) {
            withContext(Dispatchers.IO) {
                JwProxyWarmupThrottle.run {
                    runCatching { AppContainer.sessionRecoveryManager.recoverJwProxySession() }
                }
            }
        }
    }

    // 通知点进来时按目标路由落地：一次性事件，消费即止。
    //
    // 关键：这里用 `collect` 而不是「读一个 state 值 + LaunchedEffect 重建」。
    // 订阅流只会在**新事件真正到达**时执行一次导航；重组、配置变更、
    // 页面从后台回前台都不会重放历史事件，因此不会再出现
    // 「刚点首页又被拽回课表页」。上游 Activity 已在取出 Extra 后立即擦除，
    // 双保险确保同一次点击只生效一次。
    LaunchedEffect(openRouteEvents) {
        openRouteEvents.collect { rawRoute ->
            val target = resolveRouteTarget(rawRoute) ?: return@collect
            if (target.asTopLevelTab) {
                // 顶层 Tab 落点（课表就是其中之一）必须走底栏同一套语义，
                // 这样底部导航栏选中态才能同步高亮，返回栈也始终保持「根 + 1 层」。
                openTab(target.route)
            } else {
                navController.navigate(target.route) { launchSingleTop = true }
            }
        }
    }

    // 官网验证完成后的深链回跳：直接落到「高级配置」并带上领取码。
    //
    // 领取码只用于「对齐本次会话 + 自动触发一次 fetch」，页面上永远不会展示
    // 任何密钥；若进程已被回收（临时 ECDH 私钥随之销毁），页面会提示重新获取。
    LaunchedEffect(claimLinkEvents) {
        claimLinkEvents.collect { claimCode ->
            val route = if (claimCode.isBlank()) {
                Routes.ADVANCED_CONFIG
            } else {
                Routes.ADVANCED_CONFIG + "?claimCode=" + Uri.encode(claimCode)
            }
            navController.navigate(route) { launchSingleTop = true }
        }
    }

    // 快递待取实况通知联动：待取列表变化时实时同步独立通知（归零自动取消）。
    // 通知监听服务在后台也会调用 ParcelLiveSync，这里保证前台操作（核销 / 删除 / 扫码）立即生效。
    LaunchedEffect(Unit) {
        AppContainer.parcelRepository.observePendingPickup().collect { pending ->
            withContext(Dispatchers.IO) {
                LiveUpdateManager.syncParcelPending(AppContainer.applicationContext, pending)
            }
        }
    }

    fun openExternal(url: String) {
        runCatching {
            context.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse(url))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }

    LaunchedEffect(networkState, vpnCredential) {
        when (networkState) {
            is CampusNetworkState.OffCampus -> {
                // 已经完成零信任认证时不再反复拉登录页；门户入口在顶部横幅和“更多”里。
                if (vpnCredential != null) {
                    autoJumpHandled = true
                } else if (!autoJumpHandled) {
                    autoJumpHandled = true
                    if (AppContainer.sessionRecoveryManager.isAutoLoginReady()) {
                        // 开启了自动登录：先后台无感认证零信任门户，成功则不打断用户。
                        val res = withContext(Dispatchers.IO) {
                            runCatching {
                                AppContainer.sessionRecoveryManager.recoverPortalSession()
                            }.getOrElse {
                                SessionRecoveryResult.Failed(it.message ?: "自动登录失败")
                            }
                        }
                        if (res !is SessionRecoveryResult.AlreadyValid &&
                            res !is SessionRecoveryResult.AutoLoggedIn
                        ) {
                            navController.navigate(Routes.VPN_LOGIN) {
                                launchSingleTop = true
                            }
                        }
                    } else {
                        navController.navigate(Routes.VPN_LOGIN) {
                            launchSingleTop = true
                        }
                    }
                }
            }
            is CampusNetworkState.OnCampus -> autoJumpHandled = true
            else -> Unit
        }
    }

    // 原生教务接口与官方兜底页共用同一套地址选择：校内直连，校外走 WebVPN 代理。
    val proxyReady = proxyCredential?.domain == CampusEndpoints.JW_PROXY_HOST
    fun jwBaseUrl(): String = when {
        networkState is CampusNetworkState.OnCampus -> CampusEndpoints.JW_BASE_URL
        proxyReady -> CampusEndpoints.JW_PROXY_BASE_URL
        else -> CampusEndpoints.JW_BASE_URL
    }

    // 顶部提示只在「异常」时出现：
    // - 校外 + 零信任已认证 + 代理就绪：网络完全可用，**不再展示任何通栏横幅**，
    //   首页顶部保持通透无绿条，入口统一收敛到 TodayHeader 的「● 零信任已认证」玻璃胶囊；
    // - 其余异常（未连接校园网 / 零信任未认证 / 代理未就绪 / 会话过期）才浮出轻量玻璃提示条。
    val zeroTrustHealthy = vpnCredential != null && proxyReady
    val onVpnFlow = currentRoute == Routes.VPN_LOGIN || currentRoute == Routes.VPN_PORTAL
    val showNetworkBanner = networkState is CampusNetworkState.OffCampus &&
        !zeroTrustHealthy &&
        !onVpnFlow
    val showTopBanner = showNetworkBanner || sessionExpired
    // 横幅浮层的「净占位高度」：横幅叠在 NavHost 之上，不把页面往下挤压，
    // 因此顶层页面需要自己把这段高度追加到列表 contentPadding.top，卡片才能顺滑
    // 滑过悬浮玻璃横幅背后（消灭横幅下沿的水平硬切线）。
    //
    // 注意：顶层页面自身已经 `statusBarsPadding` / `top = statusBarTop`，
    // 所以这里只下发「横幅总高 - 状态栏基准」的净值，绝不重复叠加两次状态栏留白。
    val density = LocalDensity.current
    val statusBarHeight = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    var bannerHeightDp by remember { mutableStateOf(0.dp) }
    val topBannerInset = if (!showTopBanner) {
        0.dp
    } else {
        (bannerHeightDp - if (showBottomBar) statusBarHeight else 0.dp)
            .coerceAtLeast(0.dp)
    }
    // 精简档：彻底跳过 LayerBackdrop 的整屏离屏录制，让 REDUCED 成为真正的
    // 「零录制、零模糊、零折射」省电档；浮层 chrome 自动退化为纯半透托底 + 描边。
    // API < 31（Android 12 以下）不支持 RenderEffect 模糊，同样不需要录制整屏。
    val glassBackdropRecording = liquidGlassQuality != LiquidGlassQuality.REDUCED &&
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    // 顶 / 底滚动淡出层的基色：跟随当前明暗主题的 surface，并以半透明收尾，
    // 让内容在悬浮玻璃 chrome 下方柔和淡出，而不是被硬切一刀。
    val edgeFadeColor = MaterialTheme.colorScheme.surface.copy(
        alpha = if (isGlassDark()) 0.56f else 0.46f
    )

    // 液态玻璃画质 / 离屏录制源的根注入：覆盖 Scaffold（含 bottomBar 槽位）与所有弹窗，
    // 因此底栏、悬浮胶囊、顶部提示条读到的都是同一份画质档位与同一个 LayerBackdrop。
    CompositionLocalProvider(
        LocalLiquidGlassQuality provides liquidGlassQuality,
        LocalLiquidBackdrop provides glassBackdrop
    ) {
    Box(Modifier.fillMaxSize()) {
        Scaffold(
        containerColor = Color.Transparent,
        bottomBar = {
            if (showBottomBar) {
                LiquidGlassBottomBar(
                    tabs = liquidGlassTabs,
                    selectedIndex = tabs
                        .indexOfFirst { it.route == currentRoute }
                        .coerceAtLeast(0),
                    onTabSelected = { index -> openTab(tabs[index].route) },
                    onCenterClick = { showQuickActions = true }
                )
            }
        }
    ) { innerPadding ->
        // Edge-to-Edge 悬浮骨架（v6 T2 单层链式液态玻璃）：
        // - 内容区这层 Box 是全应用**唯一**的 layerBackdrop 录制容器，且只包裹
        //   「底层静态背景 + NavHost 的全部 4 个一级 Tab 内容」；
        // - **已移除** 旧的 `hazeSource` 与 `liquidGlassBackdropSource` 双路整屏录制：
        //   它们才是滚动/切页掉帧与「校园卡流水没被模糊」的根因；
        // - 天气前景交互层（雨雪）、顶 / 底边缘淡出层、Scaffold 的 bottomBar（双岛玻璃底栏）
        //   全部是该录制容器的**同级兄弟节点**，drawBackdrop 永远不会采样到「自己」；
        // - REDUCED 档直接跳过 LayerBackdrop 录制，滚动期间零离屏开销。
        Box(Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .then(
                        if (glassBackdropRecording) {
                            Modifier.layerBackdrop(glassBackdrop)
                        } else {
                            Modifier
                        }
                    )
            ) {
            Box(Modifier.fillMaxSize()) {
                GlassBackdrop()
            }
            // 安全红线：NavHost 位于 layerBackdrop 录制源内部，内部子页面的浮层胶囊绝不能
            // 采样外层 glassBackdrop（否则 A 录 B、B 画 A 会造成 libhwui RenderNode 环闪退）。
            // 底栏与顶部悬浮横幅位于本 Box 之外（同级兄弟节点），不受此处置空影响。
            CompositionLocalProvider(
                LocalLiquidBackdrop provides null,
                LocalWeatherCardRegistry provides weatherCardRegistry,
                LocalTopBannerHeight provides topBannerInset
            ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(
                        start = innerPadding.calculateStartPadding(layoutDirection),
                        // 顶层 Tab 页始终全屏沉浸进透明状态栏（横幅已改为悬浮圆角玻璃条，
                        // 自身带 statusBarsPadding，不再需要靠根布局让出状态栏）；
                        // 二级页面仍按 Scaffold 的安全区正常收缩。
                        top = if (showBottomBar) 0.dp
                        else innerPadding.calculateTopPadding(),
                        end = innerPadding.calculateEndPadding(layoutDirection),
                        // 顶层页面让内容延伸到悬浮底栏后面，由页面自己预留底部空间；
                        // 二级页面（底栏隐藏）仍按 Scaffold 的安全区正常收缩。
                        bottom = if (showBottomBar) 0.dp
                        else innerPadding.calculateBottomPadding()
                    )
            ) {
            // 共享元素形变根容器：SharedTransitionLayout 提供 SharedTransitionScope，
            // 通过 CompositionLocal 下发给所有页面；页面只在有 key 匹配时才做形变，
            // 没有共享元素的路由（绝大多数二级页）行为与改造前完全一致。
            // 只包裹 NavHost，不改写 NavHost 自身的转场配置：
            // 顶层 4 Tab 之间仍是 EnterTransition.None / ExitTransition.None（见下方红线）。
            SharedTransitionLayout(modifier = Modifier.fillMaxSize()) {
            CompositionLocalProvider(
                LocalSharedTransitionScope provides this@SharedTransitionLayout
            ) {
            // NavHost 始终 fillMaxSize 全屏高度：横幅是浮层而非同级 Column 子项，
            // 页面不再被横幅向下挤出屏幕、也不再出现横幅下沿的水平裁切线。
            //
            // 只有二级页面例外：它们（WebView / 列表页）的标题栏与返回键就贴在最上方，
            // 直接叠一层横幅会把它盖住，因此仍按「横幅净占位」把内容让下去，
            // 与改造前「横幅占一行、页面顺次下移」的观感一致。
            NavHost(
                navController = navController,
                // 根路由**永远是首页**，绝不接受通知参数之类的动态改写：
                // 一旦 startDestination 被改成课表，栈底就不再是首页，
                // 底栏 `popUpTo(findStartDestination())` 也就弹不回首页，
                // 直接表现为「点首页完全没反应」。通知落课表只能靠 navigate 切页。
                startDestination = TopLevelRoutes.ROOT,
                modifier = Modifier
                    .fillMaxSize()
                    .then(
                        if (!showBottomBar && showTopBanner) {
                            Modifier.padding(top = topBannerInset)
                        } else {
                            Modifier
                        }
                    ),
                // 顶层 4 个 Tab 之间切换：直接 EnterTransition.None / ExitTransition.None，
                // 彻底避免 700ms 转场期间两个页面同时合成（双份绘制 = 掉帧）。
                // 丝滑感全部交给底栏液态透镜滑块的弹簧动画承担。
                enterTransition = {
                    if (isTopLevelRouteSwap(
                            initialState.destination.route,
                            targetState.destination.route
                        )
                    ) {
                        EnterTransition.None
                    } else {
                        fadeIn(animationSpec = tween(durationMillis = 180))
                    }
                },
                exitTransition = {
                    if (isTopLevelRouteSwap(
                            initialState.destination.route,
                            targetState.destination.route
                        )
                    ) {
                        ExitTransition.None
                    } else {
                        fadeOut(animationSpec = tween(durationMillis = 180))
                    }
                },
                popEnterTransition = {
                    if (isTopLevelRouteSwap(
                            initialState.destination.route,
                            targetState.destination.route
                        )
                    ) {
                        EnterTransition.None
                    } else {
                        fadeIn(animationSpec = tween(durationMillis = 180))
                    }
                },
                popExitTransition = {
                    if (isTopLevelRouteSwap(
                            initialState.destination.route,
                            targetState.destination.route
                        )
                    ) {
                        ExitTransition.None
                    } else {
                        fadeOut(animationSpec = tween(durationMillis = 180))
                    }
                }
            ) {
            composable(Routes.TODAY) {
                // NavHost 的 composable 内容 lambda 接收者就是该目的地的
                // AnimatedVisibilityScope；下发给页面后，`liquidSharedBounds`
                // 才能把首页天气卡片与沉浸式天气页顶部容器配成一对共享元素。
                val animatedVisibilityScope = this
                CompositionLocalProvider(
                    LocalAnimatedVisibilityScope provides animatedVisibilityScope
                ) {
                    TodayScreen(
                        onOpenElectricity = { navController.navigate(Routes.ELECTRICITY) },
                        onOpenCampusCard = { openTab(Routes.CAMPUS_CARD) },
                        onOpenSchedule = { openTab(Routes.SCHEDULE) },
                        onOpenChaoxing = { navController.navigate(Routes.CHAOXING) },
                        onOpenZhihuishu = { navController.navigate(Routes.ZHIHUISHU) },
                        onOpenHuiLife = { navController.navigate(Routes.WATER) },
                        onOpenUjing = { navController.navigate(Routes.LAUNDRY) },
                        onOpenCampusRun = { navController.navigate(Routes.RUN) },
                        onOpenHyperWeather = {
                            navController.navigate(Routes.HYPER_WEATHER)
                        },
                        // 顶部通栏横幅已下沉到 TodayHeader 的玻璃胶囊：
                        // 已认证 + 代理就绪时首页不再有绿条，网络入口只剩这里的轻量玻璃菜单。
                        onOpenVpnPortal = { navController.navigate(Routes.VPN_PORTAL) },
                        onOpenParcelHome = { navController.navigate(Routes.PARCEL_HOME) },
                        onOpenParcelCodes = { provider ->
                            navController.navigate(
                                Routes.PARCEL_CODES +
                                    if (provider.isNullOrBlank()) "" else "?focus=$provider"
                            )
                        },
                        vpnAuthenticated = vpnCredential != null
                    )
                }
            }
            composable(Routes.HYPER_WEATHER) {
                val animatedVisibilityScope = this
                CompositionLocalProvider(
                    LocalAnimatedVisibilityScope provides animatedVisibilityScope
                ) {
                    HyperWeatherScreen(
                        onBack = { navController.popBackStack() },
                        onOpenSchedule = { openTab(Routes.SCHEDULE) },
                        onOpenMore = { openTab(Routes.MORE) }
                    )
                }
            }
            composable(Routes.SCHEDULE) {
                ScheduleScreen(
                    onOpenLogin = { navController.navigate(Routes.LOGIN) },
                    onOpenAiSettings = { navController.navigate(Routes.AI_SETTINGS) }
                )
            }
            composable(Routes.MORE) {
                MoreScreen(
                    onNavigate = { route ->
                        if (route == Routes.CAMPUS_CARD) openTab(route)
                        else navController.navigate(route)
                    },
                    onLogout = {
                        scope.launch {
                            runCatching { AppContainer.authRepository.clearAll() }
                            runCatching { AppContainer.chaoxingRepository.logout() }
                            runCatching { AppContainer.zhihuishuRepository.logout() }
                            runCatching {
                                AppContainer.credentialVault.clear()
                                AppContainer.preferences.autoLoginEnabled = false
                                AppContainer.preferences.huiLifePhone = ""
                            }
                            val cookieManager = CookieManager.getInstance()
                            cookieManager.removeAllCookies(null)
                            cookieManager.flush()
                            SessionState.clear()
                            Toast.makeText(context, "本地登录数据已清除", Toast.LENGTH_SHORT).show()
                        }
                    },
                    loggedIn = casMasterCredential != null,
                    vpnLoggedIn = vpnCredential != null
                )
            }

            composable(Routes.LOGIN) {
                // 校内：直接打开教务 SSO 页。WebView 会执行完整重定向，
                // 一次同时拿到 CASTGC 和教务 JSESSIONID，避免再走一遍
                // 对集群粘性 Cookie 很敏感的 OkHttp 静默换票。
                if (networkState is CampusNetworkState.OnCampus) {
                    CampusWebPageScreen(
                        title = "统一身份认证 · 教务",
                        url = CampusEndpoints.JW_SSO_URL,
                        onBack = {
                            SessionState.clear()
                            navController.popBackStack()
                        },
                        helperText = "登录成功后会落在课表页；返回 App 点“同步”即可。",
                        extraCookieHosts = listOf(CampusEndpoints.CAS_HOST),
                        saveSessionHost = java.net.URI(CampusEndpoints.JW_BASE_URL).host,
                        saveSessionSystemId = CampusEndpoints.SYSTEM_JW,
                        saveSessionPathPrefix = "/jwglxt",
                        saveSessionPath = "/jwglxt",
                        detectSessionLost = false,
                        sourceName = "教务系统",
                        rememberCasLogin = true,
                        autoLoginMode = WebAutoLoginMode.CAS,
                        onFallbackPortal = {
                            navController.navigate(Routes.VPN_PORTAL) {
                                popUpTo(Routes.LOGIN) { inclusive = true }
                            }
                        }
                    )
                } else {
                    // 校外：教务内网地址不可达，先完成统一认证（落到 ehall）。
                    // 课表同步仍需在零信任门户里建立 WebVPN 代理会话。
                    LoginWebViewScreen(
                        target = CampusEndpoints.CAS_LOGIN,
                        onBack = {
                            SessionState.clear()
                            navController.popBackStack()
                        }
                    )
                }
            }
            composable(Routes.VPN_LOGIN) {
                LoginWebViewScreen(
                    target = CampusEndpoints.ATRUST_LOGIN,
                    onBack = { navController.popBackStack() }
                )
            }
            composable(Routes.VPN_PORTAL) {
                CampusWebPageScreen(
                    title = "零信任门户",
                    url = CampusEndpoints.ATRUST_PORTAL_URL,
                    onBack = { navController.popBackStack() },
                    helperText = "学校零信任门户；可切 PC 版。进入“新教务管理系统”任一功能一次，之后 App 就能校外同步课表/成绩。",
                    extraCookieHosts = listOf(
                        CasAutoLogin.ATRUST_PORTAL_HOST,
                        CasAutoLogin.ATRUST_CAS_HOST,
                        CampusEndpoints.JW_PROXY_HOST
                    ),
                    userAgent = CampusEndpoints.MOBILE_BROWSER_USER_AGENT,
                    detectSessionLost = false,
                    sourceName = "零信任门户",
                    openInBrowser = true,
                    saveProxySession = true,
                    userAgentSwitch = true,
                    rememberCasLogin = true,
                    autoLoginMode = WebAutoLoginMode.PORTAL
                )
            }
            composable(Routes.ELECTRICITY_LOGIN) {
                val operatorPwd = AppContainer.runtimeConfig.get().electricityOperatorPwd
                if (operatorPwd.isBlank()) {
                    MissingConfigScreen(
                        title = "宿舍电费登录",
                        message = "学校宿舍缴费系统在冷启动会话时校验 operatorPwd，公开版不内置该参数。" +
                            "你可以直接用今日校园查电费，或在「高级配置」里填写 / 从官网安全获取配置。",
                        onOpenConfig = { navController.navigate(Routes.ADVANCED_CONFIG) },
                        onBack = { navController.popBackStack() }
                    )
                } else {
                    LoginWebViewScreen(
                        target = CampusEndpoints.electricityLogin(operatorPwd),
                        onBack = { navController.popBackStack() }
                    )
                }
            }
            composable(Routes.SYNC) {
                SyncScreen(
                    onBack = { navController.popBackStack() },
                    onOpenLogin = { navController.navigate(Routes.LOGIN) },
                    onOpenPortal = { navController.navigate(Routes.VPN_PORTAL) }
                )
            }
            composable(Routes.GRADES) {
                GradesScreen(
                    onBack = { navController.popBackStack() },
                    onOpenLogin = { navController.navigate(Routes.LOGIN) }
                )
            }
            composable(Routes.EXAMS) {
                ExamsScreen(
                    onBack = { navController.popBackStack() },
                    onOpenLogin = { navController.navigate(Routes.LOGIN) },
                    onOpenAiSettings = { navController.navigate(Routes.AI_SETTINGS) }
                )
            }
            composable(Routes.CLASSROOMS) {
                ClassroomsScreen(
                    onBack = { navController.popBackStack() },
                    onOpenLogin = { navController.navigate(Routes.LOGIN) },
                    onOpenOfficial = { navController.navigate(Routes.CLASSROOMS_OFFICIAL) }
                )
            }
            composable(Routes.CLASSROOMS_OFFICIAL) {
                CampusWebPageScreen(
                    title = "空闲教室 · 官方页",
                    url = CampusEndpoints.JW_CLASSROOM_URL,
                    onBack = { navController.popBackStack() },
                    onOpenLogin = { navController.navigate(Routes.LOGIN) },
                    helperText = "教务官方空闲教室页面（只读），可用更多筛选条件。",
                    extraCookieHosts = listOf("authserver.ecut.edu.cn"),
                    rememberCasLogin = true,
                    autoLoginMode = WebAutoLoginMode.CAS
                )
            }
            composable(Routes.NOTICES) {
                NoticesScreen(
                    onBack = { navController.popBackStack() },
                    onOpenLogin = { navController.navigate(Routes.LOGIN) },
                    onOpenOfficial = { navController.navigate(Routes.NOTICES_OFFICIAL) },
                    onOpenNoticeOfficial = { notice ->
                        navController.navigate(
                            Routes.NOTICE_OFFICIAL_DETAIL +
                                "?xwbh=${Uri.encode(notice.id)}"
                        )
                    }
                )
            }
            composable(Routes.NOTICES_OFFICIAL) {
                CampusWebPageScreen(
                    title = "通知公告 · 官方页",
                    url = jwBaseUrl() + CampusEndpoints.JW_NOTICE_PATH,
                    onBack = { navController.popBackStack() },
                    onOpenLogin = { navController.navigate(Routes.LOGIN) },
                    helperText = "教务官方通知公告页面（只读），可查看图片、表格等完整排版。",
                    extraCookieHosts = listOf("authserver.ecut.edu.cn"),
                    desktopUserAgent = false,
                    sourceName = "通知公告"
                )
            }
            composable(
                route = Routes.NOTICE_OFFICIAL_DETAIL + "?xwbh={xwbh}",
                arguments = listOf(
                    navArgument("xwbh") { defaultValue = "" }
                )
            ) { entry ->
                val noticeId = entry.arguments?.getString("xwbh").orEmpty()
                val url = if (noticeId.isBlank()) {
                    jwBaseUrl() + CampusEndpoints.JW_NOTICE_PATH
                } else {
                    jwBaseUrl() +
                        "/jwglxt/xtgl/xwglMobile_cxXwDetail.html?xwbh=" +
                        Uri.encode(noticeId) +
                        "&hasHeader="
                }
                CampusWebPageScreen(
                    title = "公告详情 · 官方页",
                    url = url,
                    onBack = { navController.popBackStack() },
                    onOpenLogin = { navController.navigate(Routes.LOGIN) },
                    helperText = "教务官方公告详情（只读），图片、表格等完整排版以此页为准。",
                    extraCookieHosts = listOf("authserver.ecut.edu.cn"),
                    desktopUserAgent = false,
                    sourceName = "通知公告"
                )
            }
            composable(Routes.ELECTRICITY) {
                ElectricityScreen(
                    onBack = { navController.popBackStack() },
                    onOpenLogin = { navController.navigate(Routes.ELECTRICITY_LOGIN) },
                    onOpenConfig = { navController.navigate(Routes.ADVANCED_CONFIG) }
                )
            }
            composable(Routes.EHALL) {
                CampusWebPageScreen(
                    title = "网上办事大厅",
                    url = CampusEndpoints.EHALL_URL,
                    onBack = { navController.popBackStack() },
                    helperText = "学校网上办事大厅（PC 版）；校外建议先在零信任门户认证。",
                    extraCookieHosts = listOf("authserver.ecut.edu.cn"),
                    desktopUserAgent = true,
                    detectSessionLost = false,
                    sourceName = "网上办事大厅",
                    openInBrowser = true,
                    userAgentSwitch = true,
                    rememberCasLogin = true,
                    autoLoginMode = WebAutoLoginMode.CAS
                )
            }
            composable(Routes.LIBRARY) {
                LibrarySeatsScreen(
                    onBack = { navController.popBackStack() },
                    onOpenBooking = { navController.navigate(Routes.LIBRARY_BOOKING) }
                )
            }
            composable(Routes.LIBRARY_BOOKING) {
                CampusWebPageScreen(
                    title = "图书馆预约",
                    url = CampusEndpoints.LIBRARY_H5_URL,
                    onBack = { navController.popBackStack() },
                    helperText = "图书馆空间预约官方页面；登录、预约与签到均在此页面完成。",
                    desktopUserAgent = false,
                    detectSessionLost = false,
                    sourceName = "图书馆"
                )
            }
            composable(Routes.CAMPUS_CARD) {
                CampusCardScreen(
                    onBack = { openTab(Routes.TODAY) },
                    onOpenOfficial = { navController.navigate(Routes.CARD_WEB) },
                    showBack = false
                )
            }
            composable(Routes.CARD_WEB) {
                CampusWebPageScreen(
                    title = "校园卡 · 官方页",
                    url = CampusEndpoints.EHALL_CARD_URL,
                    onBack = { navController.popBackStack() },
                    helperText = "学校一卡通官方页面；登录后返回即可读取余额与流水。",
                    extraCookieHosts = listOf("authserver.ecut.edu.cn"),
                    desktopUserAgent = true,
                    detectSessionLost = false,
                    sourceName = "一卡通",
                    openInBrowser = true,
                    saveSessionHost = "ehall.ecut.edu.cn",
                    saveSessionSystemId = CampusEndpoints.SYSTEM_CARD,
                    userAgentSwitch = true,
                    rememberCasLogin = true,
                    autoLoginMode = WebAutoLoginMode.CAS
                )
            }
            composable(Routes.LAUNDRY) {
                UjingScreen(
                    onBack = { navController.popBackStack() },
                    onOpenWebLogin = { navController.navigate(Routes.UJING_LOGIN) }
                )
            }
            composable(Routes.UJING_LOGIN) {
                UjingLoginWebViewScreen(
                    onBack = { navController.popBackStack() }
                )
            }
            composable(Routes.WATER) {
                HuiLifeScreen(
                    onBack = { navController.popBackStack() },
                    onOpenConfig = { navController.navigate(Routes.ADVANCED_CONFIG) }
                )
            }
            composable(Routes.RUN) {
                CampusRunScreen(onBack = { navController.popBackStack() })
            }
            composable(Routes.PARCEL_HOME) {
                ParcelScreen(
                    onBack = { navController.popBackStack() },
                    onOpenCodes = { provider ->
                        navController.navigate(
                            Routes.PARCEL_CODES +
                                if (provider.isNullOrBlank()) "" else "?focus=$provider"
                        )
                    },
                    onOpenApiSettings = {
                        navController.navigate(Routes.AI_SETTINGS + "?section=parcel")
                    }
                )
            }
            composable(
                route = Routes.PARCEL_CODES + "?focus={focus}",
                arguments = listOf(navArgument("focus") { defaultValue = "" })
            ) { entry ->
                ParcelIdentityCodeScreen(
                    focusProvider = entry.arguments?.getString("focus").orEmpty(),
                    onBack = { navController.popBackStack() }
                )
            }
            composable(Routes.PRIVACY) {
                PlaceholderScreen(
                    title = "隐私说明",
                    icon = Icons.Outlined.PrivacyTip,
                    description = "所有凭据仅保存在本机加密数据库中，App 不上传任何个人数据。密码默认不保存；只有你主动开启「自动登录」时，才会用 Android Keystore 加密保存账号密码。天气接口只发送设备定位或校区坐标。",
                    onBack = { navController.popBackStack() }
                )
            }
            composable(Routes.ABOUT) {
                AboutScreen(
                    onBack = { navController.popBackStack() },
                    onOpenPrivacy = { navController.navigate(Routes.PRIVACY) }
                )
            }
            composable(
                // 可选查询参数：其它调用点仍可直接 navigate("advanced_config")。
                route = Routes.ADVANCED_CONFIG + "?claimCode={claimCode}",
                arguments = listOf(navArgument("claimCode") { defaultValue = "" })
            ) { entry ->
                RuntimeConfigScreen(
                    onBack = { navController.popBackStack() },
                    initialClaimCode = entry.arguments?.getString("claimCode").orEmpty()
                )
            }
            composable(Routes.AUTO_LOGIN) {
                AutoLoginScreen(onBack = { navController.popBackStack() })
            }
            composable(
                route = Routes.AI_SETTINGS + "?section={section}",
                arguments = listOf(navArgument("section") { defaultValue = "" })
            ) { entry ->
                val section = entry.arguments?.getString("section").orEmpty()
                AiSettingsScreen(
                    onBack = { navController.popBackStack() },
                    initialSection = if (section == "parcel") {
                        ApiSettingsSection.PARCEL_API
                    } else {
                        ApiSettingsSection.AI
                    }
                )
            }
            composable(Routes.CHAOXING) {
                ChaoxingScreen(
                    onBack = { navController.popBackStack() },
                    onOpenLogin = { navController.navigate(Routes.CHAOXING_LOGIN) },
                    onOpenUrl = { url ->
                        navController.navigate(Routes.CHAOXING_WEB + "?url=" + Uri.encode(url))
                    }
                )
            }
            composable(Routes.CHAOXING_LOGIN) {
                LoginWebViewScreen(
                    target = CampusEndpoints.CHAOXING_LOGIN,
                    onBack = { navController.popBackStack() }
                )
            }
            composable(
                route = Routes.CHAOXING_WEB + "?url={url}",
                arguments = listOf(
                    navArgument("url") { defaultValue = "" }
                )
            ) { entry ->
                val url = entry.arguments?.getString("url").orEmpty()
                CampusWebPageScreen(
                    title = "学习通",
                    url = url.ifBlank { CampusEndpoints.CHAOXING_LOGIN_URL },
                    onBack = { navController.popBackStack() },
                    helperText = "学习通官方页面（只读）；支持双指缩放、右上角切换阅读版或浏览器打开。",
                    extraCookieHosts = CampusEndpoints.CHAOXING_HOSTS.toList(),
                    desktopUserAgent = false,
                    userAgent = CampusEndpoints.MOBILE_BROWSER_USER_AGENT,
                    detectSessionLost = false,
                    sourceName = "学习通",
                    openInBrowser = true,
                    mobileViewportFix = true,
                    readerModeAvailable = true
                )
            }
            composable(Routes.ZHIHUISHU) {
                ZhihuishuScreen(
                    onBack = { navController.popBackStack() },
                    onOpenLogin = { navController.navigate(Routes.ZHIHUISHU_LOGIN) },
                    onOpenWeb = { url, title, mute, rate, autoNext, autoQuiz ->
                        val encUrl = android.net.Uri.encode(url)
                        val encTitle = android.net.Uri.encode(title)
                        navController.navigate(
                            "${Routes.ZHIHUISHU_WEB}?url=$encUrl&title=$encTitle&mute=$mute&rate=$rate&autoNext=$autoNext&autoQuiz=$autoQuiz"
                        )
                    }
                )
            }
            composable(Routes.ZHIHUISHU_LOGIN) {
                LoginWebViewScreen(
                    target = CampusEndpoints.ZHIHUISHU_LOGIN,
                    onBack = { navController.popBackStack() }
                )
            }
            composable(
                route = Routes.ZHIHUISHU_WEB + "?url={url}&title={title}&mute={mute}&rate={rate}&autoNext={autoNext}&autoQuiz={autoQuiz}",
                arguments = listOf(
                    navArgument("url") { defaultValue = "" },
                    navArgument("title") { defaultValue = "智慧树学堂" },
                    navArgument("mute") { defaultValue = "false" },
                    navArgument("rate") { defaultValue = "1.0" },
                    navArgument("autoNext") { defaultValue = "true" },
                    navArgument("autoQuiz") { defaultValue = "true" }
                )
            ) { entry ->
                val url = entry.arguments?.getString("url").orEmpty()
                val title = entry.arguments?.getString("title").orEmpty().ifBlank { "智慧树学堂" }
                val mute = entry.arguments?.getString("mute")?.toBooleanStrictOrNull() ?: false
                val rate = entry.arguments?.getString("rate")?.toFloatOrNull() ?: 1.0f
                val autoNext = entry.arguments?.getString("autoNext")?.toBooleanStrictOrNull() ?: true
                val autoQuiz = entry.arguments?.getString("autoQuiz")?.toBooleanStrictOrNull() ?: true
                ZhihuishuWebScreen(
                    url = url.ifBlank { CampusEndpoints.ZHIHUISHU_HOME_URL },
                    title = title,
                    initialAutoMute = mute,
                    initialPlaybackRate = rate,
                    initialAutoNext = autoNext,
                    initialAutoQuiz = autoQuiz,
                    onBack = { navController.popBackStack() }
                )
            }
            }
            }  // ===== CompositionLocalProvider(LocalSharedTransitionScope) 闭合 =====
            }  // ===== SharedTransitionLayout 闭合 =====
            }  // ===== composable / NavHost / 内容 Box 依次闭合 =====
            }  // ===== CompositionLocalProvider(LocalWeatherCardRegistry / LocalTopBannerHeight) 闭合 =====
            }  // ===== 全应用唯一 LayerBackdrop 录制容器闭合（只含背景 + NavHost 全部 Tab 内容）=====

            // 前景「天气 × 卡片」物理交互层（v6：layerBackdrop 录制容器的**同级兄弟节点**）：
            // 旧结构里它嵌在录制容器内部，雨滴 / 雪花每帧动画都会把整屏采样重新录一遍，
            // 浮层 drawBackdrop 因此每帧都要重建；移出后粒子层只重绘自己的 Canvas，
            // 绝不拖累 LayerBackdrop 的每帧重录。纯 Canvas 绘制，不挂 pointerInput / clickable，
            // 因此完全不拦截触摸，列表照常滑动、卡片照常点击；仍保留 LocalWeatherCardRegistry 下发，
            // 雨滴继续落到最顶部可见卡片（WeatherCardInteraction 的滚屏跟随修复不受影响）。
            // 绘制范围限制在悬浮底栏上沿以上：底栏区域不再参与每帧粒子合成。
            CompositionLocalProvider(LocalWeatherCardRegistry provides weatherCardRegistry) {
                // v5 T2：课表页里前景天气层被裁剪进顶部状态栏安全区。
                //
                // 课表页的主视觉是悬浮玻璃课程卡片，雨滴 / 雪花粒子一旦叠加到卡片正文上
                // 就会直接压住课程名与地点文字。这里把这一层限制在状态栏那一条窄带内：
                // - 粒子 Canvas 仍可正常渲染天气氛围，但**绝不进入课表内容区**；
                // - 首页（TODAY）与其他页面保持既有的「雨滴落卡 / 积雪 / 光束」交互完全不变；
                // - 只是限制绘制范围，不新增任何模糊 / 离屏 / 阴影图层（120Hz 红线不变）。
                if (currentRoute == Routes.SCHEDULE) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .fillMaxWidth()
                            .height((statusBarHeight + 4.dp).coerceAtLeast(24.dp))
                            .clipToBounds()
                    ) {
                        WeatherForegroundOverlay(Modifier.fillMaxSize())
                    }
                } else {
                    WeatherForegroundOverlay(
                        Modifier
                            .fillMaxSize()
                            .padding(
                                bottom = if (showBottomBar) LiquidGlassBottomBarHeight else 0.dp
                            )
                    )
                }
            }

            // 顶 / 底边缘柔和淡出（v6：与 LayerBackdrop 录制容器**同级**，不参与离屏采样）：
            // - 顶部保持轻量状态栏过渡；
            // - 底部 88dp 柔和渐变遮罩，让滚动内容在悬浮双岛玻璃底栏下沿自然淡出，
            //   而不是被硬切一刀；渐变完全透明收尾，不会出现硬白条。
            if (showBottomBar) {
                LiquidEdgeFadeOverlay(
                    isTop = true,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .height(48.dp),
                    baseColor = edgeFadeColor.copy(alpha = edgeFadeColor.alpha * 0.45f)
                )
                LiquidEdgeFadeOverlay(
                    isTop = false,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(88.dp),
                    baseColor = edgeFadeColor
                )
            }

            // 顶部提示浮层（层级：NavHost 之上、前景交互层与弹窗之下）：
            // 作为 LayerBackdrop 录制容器的兄弟层绘制，drawBackdrop 采样的是页面内容而不是自己。
            // 从原来的同级 Column 子项改为叠加在内容区顶部，NavHost 因此保持全屏高度，
            // 卡片向上滚动时是「滑过悬浮玻璃横幅背后」，而不是被横幅挤下去再被硬切一刀。
            if (showTopBanner) {
                Column(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        // 只做高度测量（净占位），不参与布局尺寸计算：
                        // 放在 padding / statusBarsPadding 外层，量到的是「从内容区顶部算起」的
                        // 横幅总占用高度（含状态栏留白与 8dp 上间距）。
                        .onSizeChanged { size ->
                            val measured = with(density) { size.height.toDp() }
                            if (measured != bannerHeightDp) bannerHeightDp = measured
                        }
                        .then(if (showBottomBar) Modifier.statusBarsPadding() else Modifier)
                        .padding(start = 16.dp, end = 16.dp, top = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (showNetworkBanner) {
                        CampusNetworkBanner(
                            vpnAuthenticated = vpnCredential != null,
                            proxyReady = proxyReady,
                            onVpnLogin = { navController.navigate(Routes.VPN_LOGIN) },
                            onOpenPortal = { navController.navigate(Routes.VPN_PORTAL) },
                            onRetry = { scope.launch { CampusNetworkStatus.refresh() } }
                        )
                    }
                    if (sessionExpired) {
                        SessionExpiredBanner(
                            onRelogin = {
                                SessionState.clear()
                                navController.navigate(Routes.LOGIN)
                            },
                            onDismiss = { SessionState.clear() }
                        )
                    }
                }
            }
        }  // ===== Scaffold 内容区 Box 闭合 =====
        }  // ===== Scaffold 内容 lambda 闭合 =====
        if (showQuickActions) {
            QuickActionsSheet(
                onDismiss = { showQuickActions = false },
                onAction = { route, asTab ->
                    showQuickActions = false
                    if (asTab) openTab(route) else navController.navigate(route)
                }
            )
        }
        autoUpdateInfo?.let { info ->
            AppUpdateDialog(
                info = info,
                onDismiss = { autoUpdateInfo = null },
                onOpenUrl = ::openExternal
            )
        }
    }
    }  // ===== 液态玻璃画质 / LayerBackdrop 根注入闭合 =====
}

private data class QuickActionItem(
    val label: String,
    val route: String,
    val icon: ImageVector,
    val color: Color,
    val asTab: Boolean = false
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun QuickActionsSheet(
    onDismiss: () -> Unit,
    onAction: (route: String, asTab: Boolean) -> Unit
) {
    val shape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp)
    val items = listOf(
        QuickActionItem("数据同步", Routes.SYNC, Icons.Outlined.Sync, ActionGreen),
        QuickActionItem("电费查询", Routes.ELECTRICITY, Icons.Outlined.Bolt, WarningAmber),
        QuickActionItem(
            "校园卡",
            Routes.CAMPUS_CARD,
            Icons.Outlined.CreditCard,
            TealPrimary,
            asTab = true
        ),
        QuickActionItem("空闲教室", Routes.CLASSROOMS, Icons.Outlined.School, Color(0xFF3B7BBF)),
        QuickActionItem("学习通", Routes.CHAOXING, Icons.Outlined.Assignment, Color(0xFF4A7BD0)),
        QuickActionItem("智慧树", Routes.ZHIHUISHU, Icons.Outlined.PlayCircle, Color(0xFF0EA5E9)),
        QuickActionItem("图书馆", Routes.LIBRARY, Icons.Outlined.LocalLibrary, Color(0xFF7C5CC4)),
        QuickActionItem("快递取件", Routes.PARCEL_HOME, Icons.Outlined.LocalShipping, Color(0xFF0EA5E9)),
        QuickActionItem(
            "U净洗衣",
            Routes.LAUNDRY,
            Icons.Outlined.LocalLaundryService,
            Color(0xFFD94F7E)
        )
    )
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = liquidModalSheetContainerColor(),
        contentColor = MaterialTheme.colorScheme.onSurface,
        shape = shape,
        // 明确的暗化遮罩：浅色 / 深色下都把背后的页面推远，弹窗内文字与按钮对比度稳定。
        scrimColor = liquidModalSheetScrimColor(),
        dragHandle = null,
        contentWindowInsets = { WindowInsets(0, 0, 0, 0) }
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .border(1.dp, glassBorderBrush(), shape)
                .navigationBarsPadding()
        ) {
            GlassOverlay(Modifier.matchParentSize())
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 20.dp, top = 10.dp, bottom = 30.dp)
            ) {
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .width(38.dp)
                        .height(4.dp)
                        .background(
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.28f),
                            RoundedCornerShape(2.dp)
                        )
                )
                Spacer(Modifier.height(16.dp))
                Text(
                    text = "快捷操作",
                    style = MaterialTheme.typography.titleLarge
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    text = "常用的校园服务，一步直达",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(16.dp))
                items.chunked(3).forEachIndexed { rowIndex, rowItems ->
                    if (rowIndex > 0) Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        rowItems.forEach { item ->
                            QuickActionTile(
                                item = item,
                                modifier = Modifier.weight(1f),
                                onClick = { onAction(item.route, item.asTab) }
                            )
                        }
                        repeat(3 - rowItems.size) {
                            androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun QuickActionTile(
    item: QuickActionItem,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    AppCard(
        modifier = modifier,
        onClick = onClick,
        contentPadding = 12.dp
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            IconBadge(icon = item.icon, color = item.color, size = 36.dp)
            Spacer(Modifier.height(8.dp))
            Text(
                text = item.label,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

/**
 * 顶部提示条的统一液态玻璃外壳：悬浮圆角条，不再是全宽直角的实心 `Surface`。
 *
 * 材质统一走 [LiquidGlassSurface] + [LiquidGlassTier.FLOATING_CHROME]：
 * - 自动读取根布局下发的 `LocalLiquidGlassQuality` / `LocalLiquidBackdrop`，三档画质严格降级
 *   （HIGH `vibrancy + blur + lens` / BALANCED 只模糊 / REDUCED 纯半透托底 + 锐利高光描边）；
 * - 有 LayerBackdrop 录制源时吃真实背景模糊，没有时为更厚的半透明托底，文字对比度始终清晰；
 * - `RoundedCornerShape(20.dp)` 悬浮圆角胶囊条 + 16dp 左右内缩（外边距由调用方给），
 *   与卡片共享同一套玻璃语言，透出背后的天气氛围；
 * - 悬浮外投影由 [LiquidGlassSurface] 按 FLOATING_CHROME 统一给出（12dp、`clip = false`），
 *   因此这里不需要也不应该再叠第二层 `Modifier.shadow`；
 * - 极淡语义色 tint（错误 / 主色）只做提示识别，不改变玻璃质感。
 */
@Composable
private fun GlassNotice(
    tint: Color,
    content: @Composable RowScope.() -> Unit
) {
    LiquidGlassSurface(
        modifier = Modifier.fillMaxWidth(),
        tier = LiquidGlassTier.FLOATING_CHROME,
        cornerRadius = 20.dp
    ) {
        // 语义色只做识别：叠在玻璃层之上、内容之下，不改变玻璃的模糊 / 折射。
        Box(
            Modifier
                .matchParentSize()
                .background(tint)
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            content = content
        )
    }
}

@Composable
private fun SessionExpiredBanner(
    onRelogin: () -> Unit,
    onDismiss: () -> Unit
) {
    val accent = MaterialTheme.colorScheme.error
    GlassNotice(tint = accent.copy(alpha = 0.18f)) {
        Text(
            text = "登录已过期",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurface
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = "重新登录一次即可恢复课表/电费/校园卡",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f)
        )
        TextButton(
            onClick = onRelogin,
            contentPadding = PaddingValues(horizontal = 8.dp)
        ) {
            Text(
                text = "重新登录",
                style = MaterialTheme.typography.labelMedium,
                color = accent
            )
        }
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(10.dp))
                .clickable(onClick = onDismiss)
                .padding(horizontal = 8.dp, vertical = 4.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "×",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f)
            )
        }
    }
}

@Composable
private fun CampusNetworkBanner(
    vpnAuthenticated: Boolean,
    proxyReady: Boolean,
    onVpnLogin: () -> Unit,
    onOpenPortal: () -> Unit,
    onRetry: () -> Unit
) {
    val accent = if (vpnAuthenticated) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.error
    }
    GlassNotice(tint = accent.copy(alpha = 0.14f)) {
        Text(
            text = if (vpnAuthenticated) "代理未就绪" else "未连接校园网",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurface
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = when {
                vpnAuthenticated && proxyReady -> "教务走 WebVPN 代理"
                vpnAuthenticated -> "打开门户进入教务即可同步"
                else -> "内网服务不可用"
            },
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
            maxLines = 1
        )
        TextButton(
            onClick = onRetry,
            contentPadding = PaddingValues(horizontal = 6.dp)
        ) {
            Text(
                text = "重试",
                style = MaterialTheme.typography.labelMedium,
                color = accent
            )
        }
        TextButton(
            onClick = if (vpnAuthenticated) onOpenPortal else onVpnLogin,
            contentPadding = PaddingValues(horizontal = 6.dp)
        ) {
            Text(
                text = if (vpnAuthenticated) "零信任门户" else "零信任登录",
                style = MaterialTheme.typography.labelMedium,
                color = accent
            )
        }
    }
}
