package com.ecut.campuspocket.ui.screens

import android.Manifest
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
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
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Sync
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
import com.ecut.campuspocket.ui.theme.CourseBlue
import com.ecut.campuspocket.ui.theme.CourseLavender
import com.ecut.campuspocket.ui.theme.CourseRose
import com.ecut.campuspocket.ui.theme.CourseTeal
import com.ecut.campuspocket.ui.theme.ErrorRed
import com.ecut.campuspocket.ui.theme.TealPrimary
import com.ecut.campuspocket.ui.theme.WarningAmber

private data class MoreItem(
    val badge: String,
    val badgeColor: Color,
    val title: String,
    val subtitle: String? = null,
    val trailing: String? = null,
    val danger: Boolean = false,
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
    val groups = listOf(
        "账号与同步" to listOf(
            MoreItem(
                badge = "同",
                badgeColor = TealPrimary,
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
                title = "零信任 VPN",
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
                title = "自动登录",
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
        "学习空间" to listOf(
            MoreItem("习", CourseBlue, "学习通", "作业、考试与签到提醒", null) { onNavigate(Routes.CHAOXING) },
            MoreItem("智", CourseTeal, "智慧树", "网课进度、见面课签到与挂课助手", null) { onNavigate(Routes.ZHIHUISHU) },
            MoreItem("绩", CourseLavender, "成绩查询", "学期成绩与绩点", null) { onNavigate(Routes.GRADES) },
            MoreItem("考", CourseRose, "考试安排", "考场与考试时间", null) { onNavigate(Routes.EXAMS) },
            MoreItem("教", CourseTeal, "空闲教室", "按教学楼查询空教室", null) { onNavigate(Routes.CLASSROOMS) },
            MoreItem("告", CourseRose, "通知公告", "教务通知与教学安排", null) { onNavigate(Routes.NOTICES) },
            MoreItem("图", CourseBlue, "图书馆空位", "座位余量与预约入口", null) { onNavigate(Routes.LIBRARY) },
            MoreItem("厅", CourseTeal, "网上办事大厅", "教务 / 校园卡 / 通知等官方入口", null) { onNavigate(Routes.EHALL) }
        ),
        "生活服务" to listOf(
            MoreItem("电", WarningAmber, "电费查询", "照明 / 空调分项用电", null) { onNavigate(Routes.ELECTRICITY) },
            MoreItem("卡", TealPrimary, "校园卡", "余额与消费流水", null) { onNavigate(Routes.CAMPUS_CARD) },
            MoreItem("洗", CourseBlue, "U净洗衣", "查询洗衣机空闲状态", null) { onNavigate(Routes.LAUNDRY) },
            MoreItem("水", CourseTeal, "慧生活798", "余额 / 设备 / 一键启动", null) { onNavigate(Routes.WATER) },
            MoreItem(
                "跑",
                CourseRose,
                "校园跑进度",
                "本地打卡与目标跟踪 · 闪动校园只读同步（预留）",
                null
            ) { onNavigate(Routes.RUN) }
        ),
        "其他" to listOf(
            MoreItem(
                "醒",
                TealPrimary,
                "通知与实况胶囊",
                "课程提醒 · 出分提醒 · 设备空闲 · 电费预警 · 流体云/超级岛适配",
                "设置"
            ) { showAlertSettings = true },
            MoreItem(
                "配",
                WarningAmber,
                "高级配置",
                "电费 / 798一键启停（U净已免配置）",
                "设置"
            ) { onNavigate(Routes.ADVANCED_CONFIG) },
            MoreItem("隐", Color(0xFF607D8B), "隐私说明", "凭据如何保存在本机", null) { onNavigate(Routes.PRIVACY) },
            MoreItem(
                "关",
                Color(0xFF607D8B),
                "关于 冻小梨",
                "v${BuildConfig.VERSION_NAME} · 仅限校内网使用",
                null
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
        item {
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

        item {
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

        groups.forEach { (title, items) ->
            item(key = title) {
                MoreGroup(title = title, items = items)
            }
        }

        item {
            AppCard(containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.06f)) {
                Row(verticalAlignment = Alignment.Top) {
                    Icon(
                        imageVector = Icons.Outlined.Lock,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .padding(top = 1.dp)
                            .size(18.dp)
                    )
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text(
                            text = "密码默认不保存",
                            style = MaterialTheme.typography.titleSmall
                        )
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = "登录在官方网页中完成，App 默认仅保存加密后的会话 Cookie。只有你在「自动登录」里主动开启，才会用 Android Keystore 加密保存账号密码。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        item {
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

        item {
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
                        text = "仅在校园网环境可用",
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
}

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
                        ThinDivider(Modifier.padding(start = 64.dp))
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

    ModalBottomSheet(onDismissRequest = onDismiss) {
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
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconBadge(text = item.badge, color = item.badgeColor, size = 34.dp)
        Spacer(Modifier.width(12.dp))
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
        if (item.trailing != null) {
            Text(
                text = item.trailing,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary
            )
        }
        Spacer(Modifier.width(6.dp))
        Text(
            text = "›",
            fontSize = 19.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
        )
    }
}
