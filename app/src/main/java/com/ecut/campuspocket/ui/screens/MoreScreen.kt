package com.ecut.campuspocket.ui.screens

import android.Manifest
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.BlurOn
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Campaign
import androidx.compose.material.icons.outlined.Celebration
import androidx.compose.material.icons.outlined.CreditCard
import androidx.compose.material.icons.outlined.DirectionsRun
import androidx.compose.material.icons.outlined.EventNote
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.LibraryBooks
import androidx.compose.material.icons.outlined.LocalLaundryService
import androidx.compose.material.icons.outlined.LocalShipping
import androidx.compose.material.icons.outlined.MeetingRoom
import androidx.compose.material.icons.outlined.MenuBook
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.OndemandVideo
import androidx.compose.material.icons.outlined.PrivacyTip
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material.icons.outlined.VpnLock
import androidx.compose.material.icons.outlined.WaterDrop
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ecut.campuspocket.AppContainer
import com.ecut.campuspocket.BuildConfig
import com.ecut.campuspocket.data.notifications.LiveUpdateManager
import com.ecut.campuspocket.data.notifications.ReminderNotifier
import com.ecut.campuspocket.navigation.Routes
import com.ecut.campuspocket.network.AtrustClient
import com.ecut.campuspocket.work.CampusAlertWorker
import com.ecut.campuspocket.ui.LocalTopBannerHeight
import com.ecut.campuspocket.ui.components.AppCard
import com.ecut.campuspocket.ui.components.IconBadge
import com.ecut.campuspocket.ui.components.SectionHeader
import com.ecut.campuspocket.ui.components.liquidGlassBottomBarContentInset
import com.ecut.campuspocket.ui.components.ThinDivider
import com.ecut.campuspocket.ui.components.StatusDot
import com.ecut.campuspocket.ui.liquid.LiquidGlassQuality
import com.ecut.campuspocket.ui.liquid.liquidModalSheetContainerColor
import com.ecut.campuspocket.ui.liquid.liquidModalSheetScrimColor
import com.ecut.campuspocket.ui.theme.CourseBlue
import com.ecut.campuspocket.ui.theme.CourseLavender
import com.ecut.campuspocket.ui.theme.CourseRose
import com.ecut.campuspocket.ui.theme.CourseTeal
import com.ecut.campuspocket.ui.theme.ErrorRed
import com.ecut.campuspocket.ui.theme.TealPrimary
import com.ecut.campuspocket.ui.theme.WarningAmber

/**
 * 「更多 / 设置」页分组卡片的统一几何规格（v5 T3）。
 *
 * 行内边距与分隔线缩进共用同一组常量：图标左缘 = 16dp，图标 38dp，图标与文字间距 12dp，
 * 因此分隔线必须缩进 `16 + 38 + 12 = 66dp` 才能与标题文字严格左对齐。
 */
private val MoreRowHorizontalPadding = 16.dp

/** 彩色圆角方图标边长（与 [IconBadge] 默认值一致，圆角约 12dp 的柔和方块）。 */
private val MoreIconSize = 38.dp

/** 图标与标题 / 副标题之间的水平间距。 */
private val MoreIconSpacing = 12.dp

/** 组内细分隔线的左缩进：让每一条线都从标题文字的左缘起笔，而不是从图标下面穿过。 */
private val MoreDividerInset = MoreRowHorizontalPadding + MoreIconSize + MoreIconSpacing

/**
 * 一条设置入口。
 *
 * @property badge 精炼单字徽章：当 [icon] 为空时由 `IconBadge` 的单字映射兜底成矢量图标，
 *   因此新增入口即使忘了补 [icon] 也不会退化成裸文字。
 * @property icon 显式的清晰矢量图标；同一分组里语义相近的入口（如「统一身份认证」与「数据同步」）
 *   可以借此拿到各自独立的图标，避免视觉重复。
 * @property trailingPill 是否把 [trailing] 渲染成轻量状态胶囊（当前仅用于回显液态玻璃画质档位）。
 * @property danger 危险操作（退出 / 清除类）使用错误色，便于与普通入口区分。
 */
private data class MoreItem(
    val badge: String,
    val badgeColor: Color,
    val title: String,
    val subtitle: String? = null,
    val trailing: String? = null,
    val trailingPill: Boolean = false,
    val danger: Boolean = false,
    val icon: ImageVector? = null,
    val switchValue: Boolean? = null,
    val onClick: () -> Unit
)

/** 宫格入口：独立彩色圆角矢量图标 + 简短标题，无副标题，减少纵向堆砌。 */
private data class MoreGridItem(
    val icon: ImageVector,
    val color: Color,
    val title: String,
    val onClick: () -> Unit
)

@Composable
fun MoreScreen(
    onNavigate: (String) -> Unit,
    onLogout: () -> Unit,
    loggedIn: Boolean,
    vpnLoggedIn: Boolean = false,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val atrustPackage = remember { AtrustClient.installedPackage(context) }
    var showAlertSettings by remember { mutableStateOf(false) }
    var showGlassQuality by remember { mutableStateOf(false) }
    // 与设置项共享同一份 StateFlow：切换档位后这里的 trailing 文案实时回显。
    val liquidGlassQuality by AppContainer.preferences.liquidGlassQualityFlow
        .collectAsStateWithLifecycle()
    val seasonalThemeEnabled by AppContainer.preferences.seasonalThemeEnabledFlow
        .collectAsStateWithLifecycle()
    // 1) 学习与教务：4 列液态玻璃宫格（2 行 × 4 = 8 项），短标题 + 独立彩色圆角矢量图标。
    val studyGrid = listOf(
        MoreGridItem(Icons.Outlined.MenuBook, CourseBlue, "学习通") { onNavigate(Routes.CHAOXING) },
        MoreGridItem(Icons.Outlined.OndemandVideo, CourseTeal, "智慧树") { onNavigate(Routes.ZHIHUISHU) },
        MoreGridItem(Icons.Outlined.BarChart, CourseLavender, "成绩查询") { onNavigate(Routes.GRADES) },
        MoreGridItem(Icons.Outlined.EventNote, CourseRose, "考试安排") { onNavigate(Routes.EXAMS) },
        MoreGridItem(Icons.Outlined.MeetingRoom, CourseTeal, "空闲教室") { onNavigate(Routes.CLASSROOMS) },
        MoreGridItem(Icons.Outlined.Campaign, CourseRose, "通知公告") { onNavigate(Routes.NOTICES) },
        MoreGridItem(Icons.Outlined.LibraryBooks, CourseBlue, "图书馆") { onNavigate(Routes.LIBRARY) },
        MoreGridItem(Icons.Outlined.Public, CourseTeal, "办事大厅") { onNavigate(Routes.EHALL) }
    )

    // 2) 校园生活：3 列液态玻璃宫格（2 行 × 3 = 6 项）；快递取件用专属物流图标与独立配色。
    val lifeGrid = listOf(
        MoreGridItem(Icons.Outlined.LocalShipping, Color(0xFF0EA5E9), "快递取件") {
            onNavigate(Routes.PARCEL_HOME)
        },
        MoreGridItem(Icons.Outlined.Bolt, WarningAmber, "电费查询") { onNavigate(Routes.ELECTRICITY) },
        MoreGridItem(Icons.Outlined.CreditCard, TealPrimary, "校园卡") { onNavigate(Routes.CAMPUS_CARD) },
        MoreGridItem(Icons.Outlined.LocalLaundryService, Color(0xFF6366F1), "U净洗衣") {
            onNavigate(Routes.LAUNDRY)
        },
        MoreGridItem(Icons.Outlined.WaterDrop, CourseTeal, "慧生活798") { onNavigate(Routes.WATER) },
        MoreGridItem(Icons.Outlined.DirectionsRun, CourseRose, "校园跑") { onNavigate(Routes.RUN) }
    )

    val groups = listOf(
        "账号与校外访问" to listOf(
            MoreItem(
                badge = "同",
                badgeColor = TealPrimary,
                icon = Icons.Outlined.VerifiedUser,
                title = "统一身份认证",
                subtitle = if (loggedIn) {
                    "一次登录 · 课表/成绩/电费/校园卡共用"
                } else {
                    "登录一次后，所有校内系统自动授权"
                },
                trailing = if (loggedIn) "已登录" else "去登录"
            ) { onNavigate(Routes.LOGIN) },
            MoreItem(
                badge = "零",
                badgeColor = Color(0xFF607D8B),
                icon = Icons.Outlined.VpnLock,
                title = "零信任 VPN / 门户",
                subtitle = if (vpnLoggedIn) {
                    "统一认证会话已保存"
                } else {
                    "校外访问时先登录零信任门户"
                },
                trailing = if (vpnLoggedIn) "打开门户" else "去登录"
            ) {
                onNavigate(if (vpnLoggedIn) Routes.VPN_PORTAL else Routes.VPN_LOGIN)
            },
            MoreItem(
                badge = "登",
                badgeColor = WarningAmber,
                icon = Icons.Outlined.Key,
                title = "自动登录与校外保活",
                subtitle = "可选：本机加密保存账号密码，会话失效时自动重登",
                trailing = "设置"
            ) { onNavigate(Routes.AUTO_LOGIN) },
            MoreItem(
                badge = "隧",
                badgeColor = CourseTeal,
                title = "aTrust 隧道",
                subtitle = if (atrustPackage != null) {
                    "官方客户端已安装 · 需要完整内网时打开"
                } else {
                    "需要完整内网（非 WebVPN）时使用"
                },
                trailing = if (atrustPackage != null) "打开" else "去安装"
            ) {
                if (!AtrustClient.launch(context)) {
                    AtrustClient.openStoreOrGuide(context)
                }
            },
            MoreItem("同", CourseBlue, "数据同步", "课表、成绩、考试、电费", "立即同步") { onNavigate(Routes.SYNC) }
        ),
        "外观与提醒" to listOf(
            MoreItem(
                badge = "玻",
                badgeColor = CourseBlue,
                icon = Icons.Outlined.BlurOn,
                title = "液态玻璃画质档位",
                subtitle = "强 / 均衡（默认）/ 精简三档 · 低版本自动降级静态玻璃",
                trailing = liquidGlassQuality.displayName,
                trailingPill = true
            ) { showGlassQuality = true },
            MoreItem(
                badge = "节",
                badgeColor = CourseRose,
                icon = Icons.Outlined.Celebration,
                title = "节日限定主题开关（圣诞 / 农历新年）",
                subtitle = "仅在特定节日期间开放，关闭后立刻恢复常规主题；不影响农历 / 节气问候",
                switchValue = seasonalThemeEnabled
            ) { AppContainer.preferences.seasonalThemeEnabled = !seasonalThemeEnabled },
            MoreItem(
                badge = "醒",
                badgeColor = TealPrimary,
                icon = Icons.Outlined.NotificationsActive,
                title = "通知与实况胶囊",
                subtitle = "课程提醒 · 出分提醒 · 设备空闲 · 电费预警 · 流体云/超级岛适配",
                trailing = "设置"
            ) { showAlertSettings = true }
        ),
        "扩展与关于" to listOf(
            MoreItem(
                badge = "API",
                badgeColor = CourseTeal,
                icon = Icons.Outlined.AutoAwesome,
                title = "API 密钥与外部增强（AI 识别 · 快递查单）",
                subtitle = "可选免费 BYOK：AI 识别 + 快递鸟 / 阿里云查单 API，密钥本地加密",
                trailing = if (
                    AppContainer.aiConfigStore.isReady ||
                    AppContainer.parcelApiConfigStore.isReady
                ) "已启用" else "去配置"
            ) { onNavigate(Routes.AI_SETTINGS) },
            MoreItem(
                badge = "配",
                badgeColor = WarningAmber,
                icon = Icons.Outlined.Tune,
                title = "高级配置（电费 / 798）",
                subtitle = "电费 / 798一键启停（U净已免配置）",
                trailing = "设置"
            ) { onNavigate(Routes.ADVANCED_CONFIG) },
            MoreItem(
                badge = "隐",
                badgeColor = Color(0xFF607D8B),
                icon = Icons.Outlined.PrivacyTip,
                title = "隐私说明",
                subtitle = "凭据如何保存在本机"
            ) { onNavigate(Routes.PRIVACY) },
            MoreItem(
                badge = "关",
                badgeColor = Color(0xFF607D8B),
                icon = Icons.Outlined.Info,
                title = "关于 冻小梨",
                subtitle = "v${BuildConfig.VERSION_NAME} · 纯本地校园聚合"
            ) { onNavigate(Routes.ABOUT) }
        )
    )

    val statusBarTop = androidx.compose.foundation.layout.WindowInsets.statusBars
        .asPaddingValues()
        .calculateTopPadding()
    // 顶部悬浮玻璃横幅的净占位高度（无横幅时为 0.dp）：追加到列表顶部留白，
    // 「更多」标题不会被浮层横幅盖住，卡片向上滚动时也顺滑滑过横幅背后而非被硬切。
    val topBannerHeight = LocalTopBannerHeight.current
    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Transparent),
        contentPadding = PaddingValues(
            start = 20.dp,
            end = 20.dp,
            top = statusBarTop + 18.dp + topBannerHeight,
            bottom = 28.dp + liquidGlassBottomBarContentInset()
        ),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        item(key = "more_header") {
            Column {
                Text(
                    text = "更多",
                    style = MaterialTheme.typography.headlineMedium
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "校园服务与账号设置",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        item(key = "account_status") {
            AppCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .background(
                                MaterialTheme.colorScheme.primaryContainer,
                                CircleShape
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Sync,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = if (loggedIn) "已登录" else "尚未登录",
                            style = MaterialTheme.typography.titleMedium
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = if (loggedIn) {
                                "会话 Cookie 已加密保存在本机"
                            } else {
                                "登录后自动同步课表、成绩与考试"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Button(
                        onClick = { onNavigate(Routes.LOGIN) },
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                    ) {
                        Text(
                            text = if (loggedIn) "重新授权" else "去登录",
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                }
            }
        }

        item(key = "study_grid") {
            MoreGridGroup(title = "学习与教务", items = studyGrid, columns = 4)
        }

        item(key = "life_grid") {
            MoreGridGroup(title = "校园生活", items = lifeGrid, columns = 3)
        }

        groups.forEach { (title, items) ->
            item(key = title) {
                MoreGroup(title = title, items = items)
            }
        }

        item(key = "logout") {
            AppCard(onClick = onLogout, contentPadding = 16.dp) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "退出登录并清除本地数据",
                        style = MaterialTheme.typography.titleSmall,
                        color = ErrorRed,
                        modifier = Modifier.weight(1f)
                    )
                    Text("›", color = ErrorRed.copy(alpha = 0.7f), fontSize = 20.sp)
                }
            }
        }

        item(key = "footer") {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "冻小梨 · 纯本地校园聚合",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                )
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    StatusDot(MaterialTheme.colorScheme.primary.copy(alpha = 0.5f), size = 5.dp)
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = "课表 · 成绩 · 校园生活，凭据仅保存在本机",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                    )
                }
            }
        }
    }

    if (showAlertSettings) {
        AlertPreferencesSheet(onDismiss = { showAlertSettings = false })
    }

    if (showGlassQuality) {
        LiquidGlassQualitySheet(
            current = liquidGlassQuality,
            onSelect = { quality -> AppContainer.preferences.liquidGlassQuality = quality },
            onDismiss = { showGlassQuality = false }
        )
    }
}

/**
 * 一个圆角分组卡片：清晰的分组标题 + 10dp 留白 + `AppCard`（内部固定走
 * [com.ecut.campuspocket.ui.liquid.LiquidGlassTier.CONTENT_CARD]，零离屏开销）+ 细分隔线。
 *
 * 红线：本组件及其子项**只**使用背景色 / 渐变 / 1dp 描边，
 * 严禁出现 `hazeEffect` / `Modifier.blur` / `RuntimeShader` / `Modifier.shadow`——
 * 列表滚动期间不产生任何离屏图层或实时模糊，保证 120Hz 下文字始终锐利。
 */
@Composable
private fun MoreGroup(title: String, items: List<MoreItem>) {
    Column {
        SectionHeader(title = title)
        Spacer(Modifier.height(10.dp))
        AppCard(contentPadding = 0.dp) {
            Column {
                items.forEachIndexed { index, item ->
                    MoreRow(item)
                    if (index != items.lastIndex) {
                        ThinDivider(Modifier.padding(start = MoreDividerInset))
                    }
                }
            }
        }
    }
}

/**
 * 液态玻璃宫格分组：固定列数的彩色圆角矢量图标 + 短标题。
 * 与 [MoreGroup] 一样只使用普通背景 / 渐变 / 1dp 描边，不产生离屏模糊图层。
 */
@Composable
private fun MoreGridGroup(title: String, items: List<MoreGridItem>, columns: Int) {
    Column {
        SectionHeader(title = title)
        Spacer(Modifier.height(10.dp))
        AppCard(contentPadding = 0.dp) {
            Column(Modifier.padding(vertical = 4.dp)) {
                items.chunked(columns).forEach { rowItems ->
                    Row(Modifier.fillMaxWidth()) {
                        rowItems.forEach { item ->
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable(onClick = item.onClick)
                                    .padding(vertical = 10.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                IconBadge(icon = item.icon, color = item.color, size = 42.dp)
                                Spacer(Modifier.height(7.dp))
                                Text(
                                    text = item.title,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        repeat(columns - rowItems.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AlertPreferencesSheet(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val prefs = AppContainer.preferences
    var courseOn by remember { mutableStateOf(prefs.courseReminders) }
    var courseLead by remember { mutableIntStateOf(prefs.courseRemindLeadMinutes) }
    var deviceIdleOn by remember { mutableStateOf(prefs.deviceIdleReminders) }
    var elecLowOn by remember { mutableStateOf(prefs.electricityLowAlertEnabled) }
    var elecThreshold by remember { mutableFloatStateOf(prefs.electricityLowThresholdYuan) }
    var capsuleOn by remember { mutableStateOf(prefs.liveCapsuleEnabled) }
    var gradeOn by remember { mutableStateOf(prefs.gradeReminders) }
    var campusRunCardOn by remember { mutableStateOf(prefs.campusRunCardEnabled) }

    val notifPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            ReminderNotifier.notifyTestLiveCapsule(context)
            Toast.makeText(context, "已发送实况胶囊测试通知", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(context, "请在系统设置中开启通知权限", Toast.LENGTH_SHORT).show()
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = liquidModalSheetContainerColor(),
        contentColor = MaterialTheme.colorScheme.onSurface,
        // 明确的暗化遮罩：浅色 / 深色下都把背后的页面推远，弹窗内文字与按钮对比度稳定。
        scrimColor = liquidModalSheetScrimColor()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "通知与实况胶囊",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold
            )

            // 1. 课程提醒
            AlertSwitchRow(
                title = "课前倒计时提醒",
                subtitle = "提前 $courseLead 分钟推送课程与教室，自动适配调休",
                checked = courseOn,
                onCheckedChange = {
                    courseOn = it
                    prefs.courseReminders = it
                    CampusAlertWorker.ensureScheduled(context)
                    // 用户关闭课前提醒时，立即撤下状态栏/流体云胶囊，无需等回到今日页
                    if (!it) {
                        LiveUpdateManager.cancelActiveCourseCountdown(context.applicationContext)
                    }
                }
            )
            if (courseOn) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(10, 15, 20, 30).forEach { min ->
                        FilterChip(
                            selected = courseLead == min,
                            onClick = {
                                courseLead = min
                                prefs.courseRemindLeadMinutes = min
                            },
                            label = { Text("${min}分") }
                        )
                    }
                }
            }

            // 2. 设备空闲提醒
            AlertSwitchRow(
                title = "设备空闲与取衣提醒",
                subtitle = "798 常用设备空出、U净洗衣房有空机或洗完前提醒",
                checked = deviceIdleOn,
                onCheckedChange = {
                    deviceIdleOn = it
                    prefs.deviceIdleReminders = it
                    CampusAlertWorker.ensureScheduled(context)
                }
            )

            // 3. 电费预警
            AlertSwitchRow(
                title = "宿舍电费低余额预警",
                subtitle = "电费余额低于 ¥${elecThreshold.toInt()} 时每日提醒一次",
                checked = elecLowOn,
                onCheckedChange = {
                    elecLowOn = it
                    prefs.electricityLowAlertEnabled = it
                    CampusAlertWorker.ensureScheduled(context)
                }
            )
            if (elecLowOn) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(10f, 20f, 30f, 50f).forEach { yuan ->
                        FilterChip(
                            selected = elecThreshold.toInt() == yuan.toInt(),
                            onClick = {
                                elecThreshold = yuan
                                prefs.electricityLowThresholdYuan = yuan
                            },
                            label = { Text("¥${yuan.toInt()}") }
                        )
                    }
                }
            }

            // 4. 多品牌实况胶囊
            AlertSwitchRow(
                title = "实况胶囊 / 流体云 / 超级岛",
                subtitle = "写入 Android 原生实况胶囊与 HyperOS 焦点协议字段，附带实时倒计时",
                checked = capsuleOn,
                onCheckedChange = {
                    capsuleOn = it
                    prefs.liveCapsuleEnabled = it
                    // 关闭实况胶囊时立即撤下已展示的胶囊
                    if (!it) {
                        LiveUpdateManager.cancelActiveCourseCountdown(context.applicationContext)
                    }
                }
            )

            // 5. 教务新成绩出分提醒
            AlertSwitchRow(
                title = "新成绩出分提醒",
                subtitle = "后台每 2 小时静默检查一次教务，有新科目出分时通知",
                checked = gradeOn,
                onCheckedChange = {
                    gradeOn = it
                    prefs.gradeReminders = it
                    if (it) {
                        // 重新开启时清掉基线标记：否则用户在别的设备上已出分的科目
                        // 会一直被当成「非新增」而永远不提醒。
                        // 但已登记的去重集合保留，避免重复弹同一门课。
                        prefs.gradeAlertsSeeded = false
                    }
                    CampusAlertWorker.ensureScheduled(context)
                }
            )

            // 6. 首页「校园跑进度卡」显示开关
            // 关掉后首页那一整块 LazyColumn item 都不进组合，因此不占任何空间。
            Spacer(Modifier.height(4.dp))
            ThinDivider()
            Spacer(Modifier.height(8.dp))
            Text(
                text = "首页显示",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
            AlertSwitchRow(
                title = "首页显示校园跑进度卡",
                subtitle = "已完成次数 / 里程进度 / 距截止天数，与「每周至少需跑几次」；关闭后首页不留空位",
                checked = campusRunCardOn,
                onCheckedChange = {
                    campusRunCardOn = it
                    prefs.campusRunCardEnabled = it
                }
            )

            Text(
                text = "注：已适配 Android 15/16 原生 Live Updates 与主流国产系统实时倒计时规范；部分品牌私有岛通道需系统版本放行，未放行时自动呈现为锁屏高优倒计时卡片。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        if (ReminderNotifier.canPostNotifications(context)) {
                            ReminderNotifier.notifyTestLiveCapsule(context)
                            Toast.makeText(context, "已发送实况胶囊测试通知", Toast.LENGTH_SHORT).show()
                        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        } else {
                            Toast.makeText(context, "请在系统设置中开启通知权限", Toast.LENGTH_SHORT).show()
                        }
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("发送测试胶囊")
                }
                Button(
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("完成")
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

/**
 * 液态玻璃画质三档切换面板。
 *
 * 选择即写入 [AppContainer.preferences]，根布局的 StateFlow 立即发射并下发新的
 * CompositionLocal —— 关掉面板回到页面就能看到新档位，重启后仍然保持。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LiquidGlassQualitySheet(
    current: LiquidGlassQuality,
    onSelect: (LiquidGlassQuality) -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = liquidModalSheetContainerColor(),
        contentColor = MaterialTheme.colorScheme.onSurface,
        // 与通知设置面板同一套模态材质：零折射 + 明确暗化遮罩。
        scrimColor = liquidModalSheetScrimColor()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "液态玻璃画质",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = "决定实时模糊与边缘折射的强度。切换后立即生效，重启 App 后保持。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            LiquidGlassQuality.entries.forEach { option ->
                val selected = option == current
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .clickable {
                            onSelect(option)
                            onDismiss()
                        }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = option.displayName,
                            style = MaterialTheme.typography.titleSmall,
                            color = if (selected) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            }
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = option.description,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (selected) {
                        Spacer(Modifier.width(10.dp))
                        MoreStatusPill(text = "当前")
                    }
                }
            }

            Spacer(Modifier.height(2.dp))
            ThinDivider()
            Text(
                text = "说明：Android 12（API 32）及以下不支持 AGSL 运行时着色器，" +
                    "边缘折射会自动关闭、画质自动降级为静态玻璃；圆角托底与高光描边仍然保留。" +
                    "内容卡片在任何档位下都不会实时模糊，以保证滚动时文字锐利。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Button(
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("完成")
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun AlertSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.titleSmall)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun MoreRow(item: MoreItem) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = item.onClick)
            .padding(horizontal = MoreRowHorizontalPadding, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // 彩色圆角方图标：柔和线性渐变底色 + 1dp 高光描边 + 清晰矢量图标（纯 Canvas 徽章）。
        if (item.icon != null) {
            IconBadge(icon = item.icon, color = item.badgeColor, size = MoreIconSize)
        } else {
            IconBadge(text = item.badge, color = item.badgeColor, size = MoreIconSize)
        }
        Spacer(Modifier.width(MoreIconSpacing))
        Column(Modifier.weight(1f)) {
            Text(
                text = item.title,
                style = MaterialTheme.typography.titleSmall,
                color = if (item.danger) ErrorRed else MaterialTheme.colorScheme.onSurface
            )
            if (item.subtitle != null) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = item.subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        if (item.switchValue != null) {
            Spacer(Modifier.width(8.dp))
            Switch(
                checked = item.switchValue == true,
                onCheckedChange = { item.onClick() }
            )
        } else if (item.trailing != null) {
            Spacer(Modifier.width(8.dp))
            if (item.trailingPill) {
                // 当前档位 / 状态用轻量胶囊回显：比裸文字更容易在分组里被扫到。
                MoreStatusPill(text = item.trailing)
            } else {
                Text(
                    text = item.trailing,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1
                )
            }
        }
        if (item.switchValue == null) {
            Spacer(Modifier.width(6.dp))
            Text(
                text = "›",
                fontSize = 19.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
            )
        }
    }
}

/**
 * 轻量状态胶囊：设置项右侧的当前档位 / 当前状态回显。
 *
 * 结构与内容卡片同源——圆角裁切 + 半透明主色底 + 1dp 主色描边，
 * **没有**模糊 / 折射 / 投影 / 离屏图层，只占一次普通背景绘制。
 */
@Composable
private fun MoreStatusPill(text: String, modifier: Modifier = Modifier) {
    val accent = MaterialTheme.colorScheme.primary
    val shape = RoundedCornerShape(50)
    Box(
        modifier = modifier
            .clip(shape)
            .background(accent.copy(alpha = 0.12f), shape)
            .border(1.dp, accent.copy(alpha = 0.22f), shape)
            .padding(horizontal = 9.dp, vertical = 3.dp)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = accent,
            fontWeight = FontWeight.Medium,
            maxLines = 1
        )
    }
}
