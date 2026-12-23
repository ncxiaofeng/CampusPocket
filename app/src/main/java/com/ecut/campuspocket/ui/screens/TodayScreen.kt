package com.ecut.campuspocket.ui.screens

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AcUnit
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.CreditCard
import androidx.compose.material.icons.outlined.Grain
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Thunderstorm
import androidx.compose.material.icons.outlined.WbCloudy
import androidx.compose.material.icons.outlined.WbSunny
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ecut.campuspocket.AppContainer
import com.ecut.campuspocket.BuildConfig
import com.ecut.campuspocket.data.ClassTimes
import com.ecut.campuspocket.data.calendar.FestivalInsightEngine
import com.ecut.campuspocket.data.calendar.WeatherAdviceEngine
import com.ecut.campuspocket.data.local.CourseEntity
import com.ecut.campuspocket.data.parcel.ParcelRecord
import com.ecut.campuspocket.data.notifications.LiveUpdateManager
import com.ecut.campuspocket.data.notifications.ReminderNotifier
import com.ecut.campuspocket.ui.components.LiveUpdateStatusPill
import com.ecut.campuspocket.data.schedule.ScheduleAdjustmentType
import com.ecut.campuspocket.data.schedule.ScheduleAdjustments
import com.ecut.campuspocket.data.schedule.ScheduleDayAdjustment
import com.ecut.campuspocket.data.remote.card.CampusCardBill
import com.ecut.campuspocket.data.remote.card.CampusCardOverview
import com.ecut.campuspocket.data.remote.chaoxing.ChaoxingSnapshot
import com.ecut.campuspocket.data.remote.huilife.HuiLifeDevice
import com.ecut.campuspocket.data.remote.huilife.HuiLifeDeviceStatus
import com.ecut.campuspocket.data.remote.ujing.UjingOrder
import com.ecut.campuspocket.data.remote.ujing.UjingStoreInfo
import com.ecut.campuspocket.data.repository.HuiLifeDashboard
import com.ecut.campuspocket.data.remote.weather.WeatherClient
import com.ecut.campuspocket.data.remote.weather.WeatherDaily
import com.ecut.campuspocket.data.remote.weather.WeatherHourly
import com.ecut.campuspocket.data.remote.weather.WeatherSnapshot
import com.ecut.campuspocket.data.remote.weather.WeatherLocation
import com.ecut.campuspocket.data.remote.weather.alignHour
import com.ecut.campuspocket.data.remote.weather.weatherDescription
import com.ecut.campuspocket.network.CampusNetworkState
import com.ecut.campuspocket.network.CampusNetworkStatus
import com.ecut.campuspocket.ui.LocalTopBannerHeight
import com.ecut.campuspocket.ui.components.AppCard
import com.ecut.campuspocket.ui.components.CalendarInsightDialog
import com.ecut.campuspocket.ui.components.IconBadge
import com.ecut.campuspocket.ui.components.MiniBarChart
import com.ecut.campuspocket.ui.components.liquidGlassBottomBarContentInset
import com.ecut.campuspocket.ui.components.SectionHeader
import com.ecut.campuspocket.ui.components.StatusDot
import com.ecut.campuspocket.ui.components.ThinDivider
import com.ecut.campuspocket.ui.components.TodayCalendarGreetingCard
import com.ecut.campuspocket.ui.components.WeatherAtmosphereState
import com.ecut.campuspocket.ui.components.glassBodyBrush
import com.ecut.campuspocket.ui.components.glassBorderBrush
import com.ecut.campuspocket.ui.components.isGlassDark
import com.ecut.campuspocket.ui.liquid.LiquidGlassTier
import com.ecut.campuspocket.ui.liquid.LiquidGlassTokens
import com.ecut.campuspocket.ui.liquid.LiquidSharedKeys
import com.ecut.campuspocket.ui.liquid.LocalLiquidGlassQuality
import com.ecut.campuspocket.ui.liquid.liquidModalSheetContainerColor
import com.ecut.campuspocket.ui.liquid.liquidPressFeedback
import com.ecut.campuspocket.ui.liquid.liquidSharedBounds
import com.ecut.campuspocket.ui.theme.CourseAmber
import com.ecut.campuspocket.ui.theme.CourseBlue
import com.ecut.campuspocket.ui.theme.CourseLavender
import com.ecut.campuspocket.ui.theme.CourseRose
import com.ecut.campuspocket.ui.theme.CourseTeal
import com.ecut.campuspocket.ui.theme.SpendRose
import com.ecut.campuspocket.ui.theme.TealPrimary
import com.ecut.campuspocket.ui.theme.WarningAmber
import com.ecut.campuspocket.ui.theme.WeatherRain
import com.ecut.campuspocket.ui.theme.WeatherSky
import androidx.core.content.ContextCompat
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private data class TodayCourse(
    val start: String,
    val end: String,
    val name: String,
    val room: String,
    val color: Color,
    val isExam: Boolean = false
)

private data class UpcomingDayCourses(
    val date: LocalDate,
    val dayOffset: Int,
    val adjustment: ScheduleDayAdjustment?,
    val courses: List<TodayCourse>
)

private fun isCourseEnded(course: TodayCourse, now: LocalTime): Boolean =
    runCatching { now.isAfter(LocalTime.parse(course.end)) }.getOrDefault(false)

/**
 * 切回首页时「错峰静默刷新」的任务槽。
 *
 * 为什么不是 Compose State：这里保存的只是一个后台 Job 句柄，
 * 每次 ON_RESUME 会被整体替换；如果用 `mutableStateOf<Job?>` 持有，
 * 每次切 Tab 都会多触发一轮无关重组，正好落在首帧关键帧上。
 *
 * 用普通可变字段（仅由 [LifecycleEventEffect] 读写）即可做到「后一次刷新顶掉前一次」，
 * 快速来回切 Tab 时不会堆叠出十几条并发刷新。
 */
private class ResumeRefreshSlot {
    var job: Job? = null
}

/** 首页切回时静默刷新整体延后的时长：避开切 Tab 首帧布局与底栏滑块弹簧动画的关键帧窗口。 */
private const val RESUME_REFRESH_DELAY_MS = 180L

/**
 * 卡片内可点击子区域的统一「液态玻璃点击」修饰符。
 *
 * 为什么不再用裸 `Modifier.clickable(onClick = ...)`：Compose 默认会使用
 * `LocalIndication`（Material3 下是矩形 ripple），在深色玻璃卡片里按下 / 聚焦时
 * 会在圆角玻璃上突然画出一块直角白块，既割裂又会溢出卡片圆角。
 *
 * 这里改为：
 * - `indication = null`：静止、聚焦、按下都不再绘制任何白色矩形或水波纹；
 * - 自持 `MutableInteractionSource`：只订阅按压态，不参与父级指示器分发；
 * - `0.985f` 弹性微缩：用极轻的物理反馈替代水波纹，保持玻璃的轻盈通透。
 *
 * 因为**完全没有**矩形 Ripple，这里不再需要调用方先 `clip` 成圆角：
 * 额外的 `Modifier.clip(RoundedCornerShape(16.dp))` 会真的裁掉绘制内容，
 * 把贴边的 [IconBadge] 圆角、标题与「后续预告」文字边角切掉（真机可见缺陷），
 * 因此调用方直接 `fillMaxWidth().glassPressable { }` 即可。
 */
@Composable
private fun Modifier.glassPressable(
    enabled: Boolean = true,
    onClick: () -> Unit
): Modifier {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) 0.985f else 1f,
        animationSpec = spring(dampingRatio = 0.66f, stiffness = 720f),
        label = "todayGlassPressScale"
    )
    return this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        .clickable(
            enabled = enabled,
            interactionSource = interaction,
            indication = null,
            role = Role.Button,
            onClick = onClick
        )
}

private fun buildDayItems(
    date: LocalDate,
    courses: List<CourseEntity>,
    exams: List<com.ecut.campuspocket.data.local.ExamEntity>,
    adjustmentsByDate: Map<String, ScheduleDayAdjustment>
): List<TodayCourse> {
    val iso = date.toString()
    val courseItems = ScheduleAdjustments.resolveDayCourses(courses, date, adjustmentsByDate)
        .map { it.course.toTodayCourse() }
    val examItems = exams
        .filter { it.examDate == iso }
        .map { exam ->
            TodayCourse(
                start = exam.startClock.ifBlank { "待定" },
                end = exam.endClock.ifBlank { "考试" },
                name = exam.courseName,
                room = listOf(
                    exam.campus,
                    exam.location,
                    exam.seatNo.takeIf { it.isNotBlank() }?.let { "座$it" }.orEmpty()
                )
                    .filter { it.isNotBlank() }
                    .joinToString(" · ")
                    .ifBlank { "考场待定" },
                color = Color(0xFFD93848),
                isExam = true
            )
        }
    return (courseItems + examItems).sortedBy { it.start }
}

private val coursePalette = listOf(CourseTeal, CourseBlue, CourseAmber, CourseLavender, CourseRose)

@Composable
fun TodayScreen(
    onOpenElectricity: () -> Unit,
    onOpenCampusCard: () -> Unit,
    onOpenSchedule: () -> Unit,
    onOpenChaoxing: () -> Unit,
    onOpenZhihuishu: () -> Unit,
    onOpenHuiLife: () -> Unit,
    onOpenUjing: () -> Unit = {},
    onOpenHyperWeather: () -> Unit = {},
    onOpenVpnPortal: () -> Unit = {},
    onOpenParcelHome: () -> Unit = {},
    onOpenParcelCodes: (String?) -> Unit = {},
    onOpenCampusRun: () -> Unit = {},
    modifier: Modifier = Modifier,
    vpnAuthenticated: Boolean = false,
    scheduleViewModel: ScheduleViewModel = viewModel(factory = ScheduleViewModel.Factory),
    electricityViewModel: ElectricityViewModel = viewModel(factory = ElectricityViewModel.Factory),
    campusCardViewModel: CampusCardViewModel = viewModel(factory = CampusCardViewModel.Factory),
    weatherViewModel: WeatherViewModel = viewModel(factory = WeatherViewModel.Factory),
    chaoxingViewModel: ChaoxingViewModel = viewModel(factory = ChaoxingViewModel.Factory),
    zhihuishuViewModel: ZhihuishuViewModel = viewModel(factory = ZhihuishuViewModel.Factory),
    huiLifeViewModel: HuiLifeViewModel = viewModel(factory = HuiLifeViewModel.Factory),
    ujingViewModel: UjingViewModel = viewModel(factory = UjingViewModel.Factory),
    campusRunViewModel: CampusRunViewModel = viewModel(factory = CampusRunViewModel.Factory)
) {
    // 关键（跨午夜 / 跨课时止血）：`today` 与 `nowTime` 必须是可变状态，并在 ON_RESUME 时刷新。
    // 之前用 `remember { LocalDate.now() }` 固化，App 隔夜挂在后台再回到前台时仍停留在昨天：
    // 课表算的是昨天的星期、天气取的是昨天的 daily、「今日已结课」也不会重新判定。
    var today by remember { mutableStateOf(LocalDate.now()) }
    var nowTime by remember { mutableStateOf(LocalTime.now()) }
    val dateText = remember(today) {
        today.format(DateTimeFormatter.ofPattern("M月d日 EEEE", Locale.CHINA))
    }
    val greeting = remember(nowTime) {
        when (nowTime.hour) {
            in 5..10 -> "早上好"
            in 11..13 -> "中午好"
            in 14..18 -> "下午好"
            else -> "晚上好"
        }
    }
    // 首页深度问候：纯本地农历 / 节气 / 节日与天气建议，不触发任何网络请求。
    // 节日主题开关通过 StateFlow 下发：用户在「更多」或问候卡菜单里关闭后，
    // 这里与根布局的 CampusPocketTheme 都会立即回到常规主题。
    val seasonalThemeEnabled by AppContainer.preferences.seasonalThemeEnabledFlow
        .collectAsStateWithLifecycle()
    val calendarInsight = remember(today, seasonalThemeEnabled) {
        FestivalInsightEngine.insight(today, seasonalThemeEnabled)
    }
    val weatherAdvice = remember(weatherViewModel.snapshot, today) {
        WeatherAdviceEngine.suggestions(weatherViewModel.snapshot, today)
    }
    var showCalendarInsightDialog by rememberSaveable { mutableStateOf(false) }
    val courses by scheduleViewModel.courses.collectAsStateWithLifecycle()
    // 快递待取提醒卡：直接订阅仓库待取 Flow，有待取时在首页插入紧凑卡片。
    val parcelPendingFlow = remember { AppContainer.parcelRepository.observePendingPickup() }
    val parcelPending by parcelPendingFlow.collectAsStateWithLifecycle(
        initialValue = emptyList<ParcelRecord>()
    )
    val exams by scheduleViewModel.exams.collectAsStateWithLifecycle()
    val adjustments by scheduleViewModel.adjustments.collectAsStateWithLifecycle()
    val countdownUiState by scheduleViewModel.todayCountdownUiState.collectAsStateWithLifecycle()
    val adjustmentsByDate = remember(adjustments) { adjustments.associateBy { it.targetDate } }
    val electricityDays by electricityViewModel.days.collectAsStateWithLifecycle()
    val electricityForecast by electricityViewModel.forecast.collectAsStateWithLifecycle()
    val configVersion by AppContainer.runtimeConfig.version.collectAsStateWithLifecycle()
    val electricityConfigured = remember(configVersion) {
        AppContainer.runtimeConfig.get().hasElectricity
    }
    val todayIndex = today.dayOfWeek.value - 1
    val todayIso = remember(today) { today.toString() }
    val todayAdjustment = adjustmentsByDate[todayIso]
    val currentWeek = com.ecut.campuspocket.data.SemesterConfig.weekFor(today)
    val todayCourses = remember(courses, exams, adjustmentsByDate, today) {
        buildDayItems(today, courses, exams, adjustmentsByDate)
    }
    val todayAllEnded = remember(todayCourses, nowTime) {
        todayCourses.isNotEmpty() && todayCourses.all { isCourseEnded(it, nowTime) }
    }
    val upcomingPreview = remember(courses, exams, adjustmentsByDate, today, todayCourses, todayAllEnded) {
        if (todayCourses.isNotEmpty() && !todayAllEnded) {
            null
        } else {
            (1..7).firstNotNullOfOrNull { offset ->
                val date = today.plusDays(offset.toLong())
                val items = buildDayItems(date, courses, exams, adjustmentsByDate)
                if (items.isNotEmpty()) {
                    UpcomingDayCourses(
                        date = date,
                        dayOffset = offset,
                        adjustment = adjustmentsByDate[date.toString()],
                        courses = items
                    )
                } else {
                    null
                }
            }
        }
    }
    val latestDay = electricityDays.lastOrNull()
    val latestBalanceDay = remember(electricityDays) {
        electricityDays.lastOrNull { it.balance != null }
    }
    val networkState by CampusNetworkStatus.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    // 校园跑进度卡：卡片开关读取本地偏好；关闭时下方那个 `item {}` 整块不渲染
    // （不是渲染一个空 AppCard + Spacer），因此首页不会多出任何空隙。
    // 这里用 mutableState + ON_RESUME 重新读一次，保证在「更多」里切开关后回来立刻生效。
    var campusRunCardEnabled by remember {
        mutableStateOf(AppContainer.preferences.campusRunCardEnabled)
    }
    val campusRunState by campusRunViewModel.state.collectAsStateWithLifecycle()
    val campusRunStats = remember(campusRunState.goal, campusRunState.records, today) {
        com.ecut.campuspocket.data.running.CampusRunCalculator.calculate(
            goal = campusRunState.goal,
            records = campusRunState.records,
            today = today
        )
    }
    // 切回首页时的错峰静默刷新任务槽：只保留最后一次，避免快速来回切 Tab 时任务堆积。
    // 用普通可变字段（非 Compose State）持有 Job，任务替换不会触发任何重组。
    val resumeRefreshSlot = remember { ResumeRefreshSlot() }
    var hasNotificationPermission by remember {
        mutableStateOf(ReminderNotifier.canPostNotifications(context))
    }
    var showNotifSettingsGuide by remember { mutableStateOf(false) }
    val notifPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasNotificationPermission = granted && ReminderNotifier.canPostNotifications(context)
        if (!hasNotificationPermission) {
            showNotifSettingsGuide = true
        }
    }
    var locationPermissionRequested by rememberSaveable { mutableStateOf(false) }
    val locationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        if (permissions.values.any { it }) {
            weatherViewModel.refreshWithDeviceLocation()
        }
    }

    LaunchedEffect(Unit) {
        val coarseGranted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val fineGranted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED

        if (coarseGranted || fineGranted) {
            weatherViewModel.refreshWithDeviceLocation()
        } else if (!locationPermissionRequested) {
            locationPermissionRequested = true
            locationPermissionLauncher.launch(
                arrayOf(
                    Manifest.permission.ACCESS_COARSE_LOCATION,
                    Manifest.permission.ACCESS_FINE_LOCATION
                )
            )
        }
    }

    // 今日页在可见时按分钟边界驱动实况通知同步：开关均开启则发/更新，否则立即撤下胶囊。
    LaunchedEffect(countdownUiState) {
        scheduleViewModel.syncLiveUpdate(context, countdownUiState)
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        hasNotificationPermission = ReminderNotifier.canPostNotifications(context)
        // 回到前台的**第一件事**：立刻把「今天」和「此刻」拉到真实时间。
        // 这两行必须是同步的（不能塞进下面 delay(180) 的协程里），否则隔夜回前台的第一帧
        // 仍会按昨天的日期渲染课表与「今日已结课」状态，之后再闪一下才是今天。
        val currentDate = LocalDate.now()
        if (currentDate != today) today = currentDate
        nowTime = LocalTime.now()
        // 校园跑卡片开关是在「更多」页改的：回到首页时同步一次，
        // 保证关掉后立刻消失（且不留任何占位空间），打开后立刻出现。
        campusRunCardEnabled = AppContainer.preferences.campusRunCardEnabled
        // 错峰刷新：切回首页时如果同步触发十几个 ViewModel 的静默刷新，
        // 会正好砸在「切 Tab 首帧布局 + 底栏滑块弹簧动画」的关键帧窗口里（120Hz 下直接掉帧）。
        // 因此统一延后 180ms；并先取消上一次尚未跑完的刷新任务，避免快速来回切 Tab 时任务堆积。
        resumeRefreshSlot.job?.cancel()
        resumeRefreshSlot.job = scope.launch {
            delay(RESUME_REFRESH_DELAY_MS)
            weatherViewModel.refreshIfStale()
            campusCardViewModel.ensureFresh()
            chaoxingViewModel.refresh()
            zhihuishuViewModel.refresh()
            huiLifeViewModel.refresh()
            ujingViewModel.refreshHomeSummarySilently()
            if (electricityConfigured) {
                electricityViewModel.ensureFresh()
            }
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    val huiLifeLoggedIn = huiLifeViewModel.accountLoggedIn || huiLifeViewModel.appLoggedIn
    val huiLifeDevices = huiLifeViewModel.allDevices
    val ujingLoggedIn = ujingViewModel.hasSession && !ujingViewModel.needsLogin
    val ujingRunningOrders = ujingViewModel.runningOrders
    val ujingStoreInfo = ujingViewModel.homeStoreInfo
    val ujingWaitMinutes = ujingViewModel.homeWaitMinutes
    var nowMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }

    // 首页停留在前台时，每 15 秒静默刷新一次 798 设备状态，确保首页状态实时可用。
    LaunchedEffect(lifecycleOwner, huiLifeLoggedIn, huiLifeDevices.size) {
        if (!huiLifeLoggedIn || huiLifeDevices.isEmpty()) return@LaunchedEffect
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                delay(15_000L)
                huiLifeViewModel.refreshStatuses()
            }
        }
    }

    // 有 U净进行中订单时，每 30 秒静默同步一次后端并每秒推进本地倒计时。
    LaunchedEffect(lifecycleOwner, ujingRunningOrders.isNotEmpty()) {
        if (ujingRunningOrders.isEmpty()) return@LaunchedEffect
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            var elapsed = 0
            while (true) {
                nowMillis = System.currentTimeMillis()
                delay(1_000L)
                elapsed++
                if (elapsed >= 30) {
                    elapsed = 0
                    ujingViewModel.refreshHomeSummarySilently(forceStore = true)
                }
            }
        }
    }

    val dayByEpoch = remember(electricityDays) {
        electricityDays.associateBy { it.epochDay }
    }
    val yesterdayDay = dayByEpoch[today.minusDays(1).toEpochDay()]
    val chartDays = remember(today, dayByEpoch) {
        (6 downTo 0).map { offset ->
            val date = today.minusDays(offset.toLong())
            date to dayByEpoch[date.toEpochDay()]
        }
    }
    val chartLabels = chartDays.map { "${it.first.monthValue}/${it.first.dayOfMonth}" }
    val chartValues = chartDays.map { it.second?.totalKwh?.toFloat() ?: 0f }
    val hasChartData = chartValues.any { it > 0f }
    val statusBarTop = androidx.compose.foundation.layout.WindowInsets.statusBars
        .asPaddingValues()
        .calculateTopPadding()
    // v2：inset 已自带 112dp 兜底，再追加 28dp 呼吸留白，
    // 保证滚到底部时最后一张卡片完整露出、不被悬浮双岛玻璃压住。
    val listBottomPadding = 28.dp + liquidGlassBottomBarContentInset()
    // 顶部悬浮玻璃横幅的净占位高度（无横幅时为 0.dp）：
    // 横幅已改为叠在页面上方的浮层，这里把它的占位追加到列表顶部留白，
    // 首屏标题不会被横幅压住，卡片向上滚动时也能顺滑滑过横幅背后而不是被硬切一刀。
    val topBannerHeight = LocalTopBannerHeight.current

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Transparent),
        contentPadding = PaddingValues(
            start = 20.dp,
            end = 20.dp,
            top = statusBarTop + 14.dp + topBannerHeight,
            bottom = listBottomPadding
        ),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        // P5：核心 LazyColumn 每个 item 都带稳定 key，滚动 / 数据刷新时不重建整列。
        item(key = "today_header") {
            TodayHeader(
                greeting = greeting,
                dateText = dateText,
                networkState = networkState,
                vpnAuthenticated = vpnAuthenticated,
                onRetryNetwork = { scope.launch { CampusNetworkStatus.refresh() } },
                onOpenVpnPortal = onOpenVpnPortal
            )
        }

        item(key = "today_calendar_greeting") {
            TodayCalendarGreetingCard(
                insight = calendarInsight,
                weatherAdvice = weatherAdvice,
                onOpenCalendarInsight = { showCalendarInsightDialog = true },
                onDisableSeasonalTheme = {
                    AppContainer.preferences.seasonalThemeEnabled = false
                }
            )
        }

        item(key = "today_schedule_weather") {
            TodayScheduleWeatherCard(
                today = today,
                nowTime = nowTime,
                todayCourses = todayCourses,
                todayAllEnded = todayAllEnded,
                upcomingPreview = upcomingPreview,
                hasAnyCourses = courses.isNotEmpty(),
                week = currentWeek,
                todayIndex = todayIndex,
                todayAdjustment = todayAdjustment,
                countdownState = countdownUiState,
                weatherSnapshot = weatherViewModel.snapshot,
                weatherLoading = weatherViewModel.isLoading,
                weatherMessage = weatherViewModel.message,
                selectedLocation = weatherViewModel.locationOverride,
                onSelectLocation = { weatherViewModel.selectLocation(it) },
                onRefreshWeather = { weatherViewModel.refresh() },
                onOpenSchedule = onOpenSchedule,
                onOpenHyperWeather = onOpenHyperWeather
            )
        }

        if (parcelPending.isNotEmpty()) {
            item(key = "parcel_pending") {
                ParcelHomeReminderCard(
                    pending = parcelPending,
                    onOpenHome = onOpenParcelHome,
                    onOpenCodes = onOpenParcelCodes
                )
            }
        }

        item(key = "edu_platforms") {
            EduPlatformsHomeCard(
                chaoxingSnapshot = chaoxingViewModel.snapshot,
                chaoxingLoggedIn = chaoxingViewModel.loggedIn,
                chaoxingLoading = chaoxingViewModel.loading,
                chaoxingError = chaoxingViewModel.error,
                zhihuishuSnapshot = zhihuishuViewModel.snapshot,
                zhihuishuLoggedIn = zhihuishuViewModel.loggedIn,
                onOpenChaoxing = onOpenChaoxing,
                onOpenZhihuishu = onOpenZhihuishu
            )
        }

        item(key = "dorm_devices") {
            DormDevicesHomeCard(
                huiLifeDashboard = huiLifeViewModel.dashboard,
                huiLifeDevices = huiLifeDevices,
                huiLifeStatuses = huiLifeViewModel.statusById,
                huiLifeLoggedIn = huiLifeLoggedIn,
                huiLifeLoading = huiLifeViewModel.loading,
                ujingLoggedIn = ujingLoggedIn,
                ujingStoreInfo = ujingStoreInfo,
                ujingWaitMinutes = ujingWaitMinutes,
                ujingRunningOrders = ujingRunningOrders,
                nowMillis = nowMillis,
                onOpenHuiLife = onOpenHuiLife,
                onOpenUjing = onOpenUjing
            )
        }

        // 校园跑进度卡：`campusRunCardEnabled` 为 false 时**整块 item 都不进 LazyColumn**，
        // 因此不会留下空卡片、空盒子或额外 Spacer，首页也没有多出来的 item 间距。
        if (campusRunCardEnabled) {
            item(key = "campus_run") {
                CampusRunHomeCard(
                    stats = campusRunStats,
                    targetCount = campusRunState.goal.targetCount,
                    targetDistanceKm = campusRunState.goal.targetDistanceKm,
                    onOpenDetail = onOpenCampusRun,
                    // +1 只写本机一条记录（默认里程），绝不向第三方提交任何内容。
                    onQuickAdd = { campusRunViewModel.addManualRun() }
                )
            }
        }

        if (electricityConfigured) {
            item(key = "electricity") {
                ElectricitySection(
                    yesterday = yesterdayDay,
                    latestBalance = latestBalanceDay?.balance,
                    latestBalanceAt = latestBalanceDay?.updatedAt,
                    forecastText = com.ecut.campuspocket.data.electricity.ElectricityForecast
                        .formatShort(electricityForecast),
                    chartLabels = chartLabels,
                    chartValues = chartValues,
                    hasChartData = hasChartData,
                    onOpenElectricity = onOpenElectricity
                )
            }
        }

        item(key = "campus_card") {
            CampusCardSection(
                overview = campusCardViewModel.overview,
                bills = campusCardViewModel.bills,
                isLoading = campusCardViewModel.isLoading,
                onOpenCampusCard = onOpenCampusCard
            )
        }

        item(key = "live_update_pill") {
            val liveActive by LiveUpdateManager.liveNotificationActive.collectAsStateWithLifecycle()
            val showPill = !hasNotificationPermission || liveActive
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp, bottom = 12.dp),
                contentAlignment = Alignment.Center
            ) {
                LiveUpdateStatusPill(
                    visible = showPill,
                    text = if (hasNotificationPermission) "实况通知已开启" else "点击开启实况提醒",
                    dotColor = if (hasNotificationPermission) Color(0xFF34D399) else Color(0xFFF59E0B),
                    textColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    onClick = if (!hasNotificationPermission) {
                        {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            } else {
                                showNotifSettingsGuide = true
                            }
                        }
                    } else {
                        null
                    }
                )
            }
        }
    }

    if (showNotifSettingsGuide) {
        AlertDialog(
            onDismissRequest = { showNotifSettingsGuide = false },
            title = { Text("开启通知权限") },
            text = {
                Text("课前倒计时与实况胶囊需要通知权限才能展示在状态栏和锁屏上。请在系统设置中允许「冻小梨」发送通知。")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showNotifSettingsGuide = false
                        val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                            putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                            flags = Intent.FLAG_ACTIVITY_NEW_TASK
                        }
                        runCatching { context.startActivity(intent) }.onFailure {
                            val fallback = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                data = Uri.fromParts("package", context.packageName, null)
                                flags = Intent.FLAG_ACTIVITY_NEW_TASK
                            }
                            runCatching { context.startActivity(fallback) }
                        }
                    }
                ) {
                    Text("去系统设置")
                }
            },
            dismissButton = {
                TextButton(onClick = { showNotifSettingsGuide = false }) {
                    Text("暂不开启")
                }
            }
        )
    }

    if (showCalendarInsightDialog) {
        CalendarInsightDialog(
            insight = calendarInsight,
            seasonalThemeEnabled = seasonalThemeEnabled,
            weatherAdvice = weatherAdvice,
            onToggleSeasonalTheme = { enabled ->
                AppContainer.preferences.seasonalThemeEnabled = enabled
            },
            onDismiss = { showCalendarInsightDialog = false }
        )
    }
}

@Composable
private fun TodayHeader(
    greeting: String,
    dateText: String,
    networkState: CampusNetworkState,
    vpnAuthenticated: Boolean,
    onRetryNetwork: () -> Unit = {},
    onOpenVpnPortal: () -> Unit = {}
) {
    val (networkLabel, networkColor) = when {
        networkState is CampusNetworkState.OnCampus ->
            "校园网" to MaterialTheme.colorScheme.primary
        networkState is CampusNetworkState.OffCampus && vpnAuthenticated ->
            "零信任已认证" to MaterialTheme.colorScheme.primary
        networkState is CampusNetworkState.OffCampus ->
            "未连接校园网" to MaterialTheme.colorScheme.error
        networkState is CampusNetworkState.Checking ->
            "检测中" to MaterialTheme.colorScheme.onSurfaceVariant
        else ->
            "校园网检测" to MaterialTheme.colorScheme.onSurfaceVariant
    }
    var menuExpanded by remember { mutableStateOf(false) }
    val pillShape = RoundedCornerShape(10.dp)
    // 顶部标题浮在饱和实景天空上：无论浅色 / 深色主题，文字一律用纯白 + 柔和暗色投影，
    // 保证在明亮晴空（尤其右上角太阳光晕）、深蓝夜空、灰蓝雨幕与云层贴图上都锐利可读。
    // 阴影用 `Color(0x550E1E36)` 的深蓝黑 + 2px 下偏移 + 10px 模糊，比纯黑阴影更贴合天空基调。
    val titleShadow = remember {
        Shadow(
            color = Color(0x550E1E36),
            offset = Offset(0f, 2f),
            blurRadius = 10f
        )
    }
    // 网络状态胶囊：与 LiquidGlassTokens 的 FLOATING_CHROME 深色托底同源。
    // 旧的浅白玻璃底在太阳光晕 / 亮云层上几乎消失，白字也随之糊掉；
    // 深色玻璃底在高光区仍是稳定的深底，且透明度随 HIGH / BALANCED / REDUCED 加厚，
    // 文字对比度不再依赖背景亮度。
    val liquidQuality = LocalLiquidGlassQuality.current
    val pillSpec = remember(liquidQuality) {
        LiquidGlassTokens.resolve(
            tier = LiquidGlassTier.FLOATING_CHROME,
            quality = liquidQuality,
            isDark = true
        )
    }
    val pillGlass = pillSpec.containerColor
    val pillBorder = remember(pillSpec) {
        Brush.linearGradient(
            listOf(pillSpec.borderTopLeftColor, pillSpec.borderBottomRightColor)
        )
    }
    val pillText = Color.White
    // 状态点：连接正常用主题主色；未连接 / 异常用高亮浅红；检测中用中性亮蓝灰。
    val dotColor = when {
        networkState is CampusNetworkState.OnCampus -> networkColor
        networkState is CampusNetworkState.OffCampus -> Color(0xFFFF8A8A)
        else -> Color(0xFFBFD3E6)
    }
    Column(Modifier.padding(top = 8.dp, bottom = 2.dp)) {
        Text(
            text = "$greeting，同学",
            style = MaterialTheme.typography.headlineMedium.copy(shadow = titleShadow),
            color = Color.White
        )
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = dateText,
                style = MaterialTheme.typography.bodySmall.copy(shadow = titleShadow),
                color = Color.White.copy(alpha = 0.92f)
            )
            Spacer(Modifier.width(10.dp))
            // 网络状态玻璃胶囊：顶部不再有通栏横幅时，这里就是唯一的网络入口。
            // 点击弹出轻量玻璃菜单（重新检测 / 零信任门户），而不是把用户甩进全屏页。
            Box {
                Row(
                    modifier = Modifier
                        // 顶部网络 / 操作胶囊：悬浮 chrome，接入全局液态按压反馈。
                        // 按压反馈放在裁剪 / 背景 / 描边外层：1.06f 的放大不会被 clip 裁回原尺寸。
                        .liquidPressFeedback(
                            pressedScale = 1.06f,
                            cancelOnDrag = false
                        ) { menuExpanded = true }
                        .clip(pillShape)
                        .background(pillGlass, pillShape)
                        .border(1.dp, pillBorder, pillShape)
                        .padding(horizontal = 9.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // 未连接时用高亮浅红状态点，配合纯白文字仍能一眼识别。
                    StatusDot(dotColor, size = 5.dp)
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = networkLabel,
                        style = MaterialTheme.typography.labelSmall.copy(shadow = titleShadow),
                        color = pillText
                    )
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                    offset = DpOffset(0.dp, 6.dp),
                    shape = RoundedCornerShape(18.dp),
                    // 模态面板统一走 tokens 的 MODAL_SHEET 托底色，去掉硬编码的深/浅色块。
                    containerColor = liquidModalSheetContainerColor(),
                    tonalElevation = 0.dp,
                    shadowElevation = 12.dp,
                    border = BorderStroke(0.8.dp, glassBorderBrush())
                ) {
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = "重新检测网络",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        },
                        onClick = {
                            menuExpanded = false
                            onRetryNetwork()
                        }
                    )
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = "打开零信任门户",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        },
                        onClick = {
                            menuExpanded = false
                            onOpenVpnPortal()
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun TodayScheduleWeatherCard(
    today: LocalDate,
    nowTime: LocalTime,
    todayCourses: List<TodayCourse>,
    todayAllEnded: Boolean,
    upcomingPreview: UpcomingDayCourses?,
    hasAnyCourses: Boolean,
    week: Int,
    todayIndex: Int,
    todayAdjustment: ScheduleDayAdjustment?,
    countdownState: TodayScheduleCountdownUiState,
    weatherSnapshot: WeatherSnapshot?,
    weatherLoading: Boolean,
    weatherMessage: String?,
    selectedLocation: WeatherLocation?,
    onSelectLocation: (WeatherLocation?) -> Unit,
    onRefreshWeather: () -> Unit,
    onOpenSchedule: () -> Unit,
    onOpenHyperWeather: () -> Unit
) {
    var showLocationDialog by remember { mutableStateOf(false) }
    var weatherExpanded by rememberSaveable { mutableStateOf(false) }
    val showingPreview = (todayCourses.isEmpty() || todayAllEnded) && upcomingPreview != null
    val displayCourses = if (showingPreview) upcomingPreview!!.courses else todayCourses
    val displayDate = if (showingPreview) upcomingPreview!!.date else today
    val examCount = displayCourses.count { it.isExam }
    val courseCount = displayCourses.size - examCount

    val hourNow = weatherSnapshot?.let { currentHour(it) }
    val currentTemp = weatherSnapshot?.now?.temperature ?: hourNow?.temperature
    val currentCode = weatherSnapshot?.now?.weatherCode ?: hourNow?.weatherCode ?: 2
    val currentDesc = weatherSnapshot?.now?.descriptionOverride?.takeIf { it.isNotBlank() }
        ?: weatherDescription(currentCode)
    val todayDaily = weatherSnapshot?.daily?.firstOrNull { it.date == today }
        ?: weatherSnapshot?.daily?.firstOrNull()
    val tomorrowDaily = weatherSnapshot?.daily?.firstOrNull { it.date == today.plusDays(1) }
        ?: weatherSnapshot?.daily?.getOrNull(1)

    // 核心天气入口卡片：整卡可点击进入沉浸式天气页（HyperWeatherScreen），
    // 同时作为共享元素 hero 与天气页顶部天气主信息容器做「进入 / 返回」的无缝形变。
    // 卡内天气行 / 课程区 / 位置 / 刷新等子交互会先消费手势，优先级高于整卡点击。
    // 按压反馈由 AppCard 内部统一接入（liquidPressFeedback：1.02f + cancelOnDrag）。
    AppCard(
        modifier = Modifier.liquidSharedBounds(LiquidSharedKeys.WEATHER_HERO),
        onClick = onOpenHyperWeather
    ) {
        Column {
            // ── 顶部：极简实时天气栏（点击可展开今明详情与体感/湿度） ──
            // 不再 `.clip(RoundedCornerShape(16.dp))`：`glassPressable` 已设 `indication = null`
            //（无矩形 ripple），额外 clip 只会把贴边 IconBadge 的圆角与文字边角切掉。
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .glassPressable(enabled = weatherSnapshot != null) {
                        weatherExpanded = !weatherExpanded
                    },
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconBadge(
                    icon = weatherIcon(currentCode),
                    color = weatherTint(currentCode),
                    size = 36.dp
                )
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = currentTemp?.let { "${it.roundToInt()}°" } ?: "--°",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = if (weatherSnapshot != null) currentDesc else if (weatherLoading) "获取中…" else "暂不可用",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        if (todayDaily != null) {
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "${todayDaily.minTemperature.roundToInt()}°~${todayDaily.maxTemperature.roundToInt()}°",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    val subWeather = when {
                        weatherSnapshot == null -> weatherMessage ?: "南昌 · 广兰校区"
                        tomorrowDaily != null -> {
                            val tmDesc = tomorrowDaily.descriptionOverride.ifBlank {
                                weatherDescription(tomorrowDaily.weatherCode)
                            }
                            "${weatherSnapshot.location.name} · 明日 ${tomorrowDaily.minTemperature.roundToInt()}°~${tomorrowDaily.maxTemperature.roundToInt()}° $tmDesc"
                        }
                        else -> weatherSnapshot.location.name
                    }
                    Text(
                        text = subWeather,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                TextButton(
                    onClick = { showLocationDialog = true },
                    contentPadding = PaddingValues(horizontal = 6.dp)
                ) { Text("位置", style = MaterialTheme.typography.labelMedium) }
                if (weatherLoading) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                } else {
                    IconButton(onClick = onRefreshWeather, modifier = Modifier.size(30.dp)) {
                        Icon(
                            imageVector = Icons.Outlined.Refresh,
                            contentDescription = "刷新天气",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(17.dp)
                        )
                    }
                }
            }

            if (weatherExpanded && weatherSnapshot != null) {
                Spacer(Modifier.height(10.dp))
                weatherSnapshot.now?.let { now ->
                    val wind = now.windText.ifBlank { "风速 ${now.windSpeed.roundToInt()} km/h" }
                    Text(
                        text = "体感 ${now.apparentTemperature.roundToInt()}° · 湿度 ${now.humidity}% · $wind · ${weatherSnapshot.sourceLabel}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (todayDaily != null || tomorrowDaily != null) {
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        todayDaily?.let { d ->
                            val desc = d.descriptionOverride.ifBlank { weatherDescription(d.weatherCode) }
                            val rain = if (d.precipitationProbabilityMax > 0) " · 降水 ${d.precipitationProbabilityMax}%" else ""
                            WeatherSummaryPill(
                                label = "今天",
                                value = "${d.minTemperature.roundToInt()}° ~ ${d.maxTemperature.roundToInt()}°",
                                detail = "$desc$rain",
                                modifier = Modifier.weight(1f)
                            )
                        }
                        tomorrowDaily?.let { d ->
                            val desc = d.descriptionOverride.ifBlank { weatherDescription(d.weatherCode) }
                            val rain = if (d.precipitationProbabilityMax > 0) " · 降水 ${d.precipitationProbabilityMax}%" else ""
                            WeatherSummaryPill(
                                label = "明天",
                                value = "${d.minTemperature.roundToInt()}° ~ ${d.maxTemperature.roundToInt()}°",
                                detail = "$desc$rain",
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(14.dp))
            ThinDivider()
            Spacer(Modifier.height(14.dp))

            // ── 融合实况倒计时：课前 60 分钟内或上课中直接在主卡片内展示 ──
            val focusCourse = countdownState.activeCourse?.course
            val showInlineCountdown = focusCourse != null &&
                (countdownState.isInClass || (countdownState.minutesUntilNext != null && countdownState.minutesUntilNext <= 60))
            if (showInlineCountdown && focusCourse != null) {
                val roomText = listOf(focusCourse.campus, focusCourse.room)
                    .filter { it.isNotBlank() }
                    .joinToString(" ")
                    .ifBlank { "教室待定" }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        // 圆角交给 background / border 的 shape 参数，不再用 `clip` 图层：
                        // clip 会把这里的文字与倒计时数字边缘切掉（真机可见的裁切缺陷）。
                        .background(
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.08f),
                            RoundedCornerShape(16.dp)
                        )
                        .border(1.dp, glassBorderBrush(), RoundedCornerShape(16.dp))
                        .glassPressable(onClick = onOpenSchedule)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = countdownState.subtitleText,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = "${focusCourse.title} · $roomText",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Text(
                        text = countdownState.headlineText,
                        style = androidx.compose.ui.text.TextStyle(
                            fontSize = if (countdownState.headlineText.any { it.code > 127 }) 22.sp else 32.sp,
                            fontWeight = FontWeight.Light,
                            brush = androidx.compose.ui.graphics.Brush.verticalGradient(
                                colors = listOf(
                                    MaterialTheme.colorScheme.primary,
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
                                )
                            )
                        )
                    )
                }
                Spacer(Modifier.height(12.dp))
            }

            // ── 主区域：今日课程 / 后续课程预告（点击进课表） ──
            // 不再 clip：这块区域包含「后续预告」标题与最后一行正文，clip 会把贴边文字切掉。
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .glassPressable(onClick = onOpenSchedule)
            ) {
                val sectionTitle = when {
                    showingPreview -> when (upcomingPreview!!.dayOffset) {
                        1 -> "明日预告"
                        2 -> "后天预告"
                        else -> "后续预告"
                    }
                    examCount > 0 -> "今日课程与考试"
                    else -> "今日课程"
                }

                val sectionSub = if (showingPreview) {
                    val preview = upcomingPreview!!
                    val previewWeek = com.ecut.campuspocket.data.SemesterConfig.weekFor(preview.date)
                    val weekday = listOf("一", "二", "三", "四", "五", "六", "日")[preview.date.dayOfWeek.value - 1]
                    buildString {
                        append("第 $previewWeek 周 · ${preview.date.monthValue}月${preview.date.dayOfMonth}日 周$weekday")
                        if (preview.adjustment?.type == ScheduleAdjustmentType.SWAP) {
                            append(" · 调休")
                        }
                    }
                } else {
                    buildString {
                        append("第 $week 周 · 周${listOf("一", "二", "三", "四", "五", "六", "日")[todayIndex]}")
                        when (todayAdjustment?.type) {
                            ScheduleAdjustmentType.REST -> append(" · ${todayAdjustment.label.ifBlank { "放假停课" }}")
                            ScheduleAdjustmentType.SWAP -> append(" · 调休上 ${ScheduleAdjustments.shortDateWithWeekday(todayAdjustment.sourceDate)} 课")
                            null -> Unit
                        }
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = sectionTitle,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1
                            )
                            if (todayAllEnded) {
                                Spacer(Modifier.width(8.dp))
                                // 深色可读性：这里必须跟随主题 primary（深色下是亮青 #5EEAD4），
                                // 硬编码 TealPrimary(#0B7C74) 在深色玻璃上几乎糊成一片。
                                val endedAccent = MaterialTheme.colorScheme.primary
                                Box(
                                    modifier = Modifier
                                        .background(
                                            endedAccent.copy(alpha = 0.12f),
                                            RoundedCornerShape(8.dp)
                                        )
                                        .padding(horizontal = 7.dp, vertical = 2.dp)
                                ) {
                                    Text(
                                        text = "今日已结课",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = endedAccent,
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = sectionSub,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (!showingPreview && todayAdjustment != null) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (displayCourses.isNotEmpty()) {
                        val badgeText = when {
                            examCount > 0 && courseCount > 0 -> "$courseCount 课 · $examCount 考"
                            examCount > 0 -> "$examCount 场考试"
                            else -> "$courseCount 门"
                        }
                        val badgeColor = if (examCount > 0) Color(0xFFD93848) else MaterialTheme.colorScheme.primary
                        Box(
                            modifier = Modifier
                                .background(
                                    badgeColor.copy(alpha = 0.10f),
                                    RoundedCornerShape(10.dp)
                                )
                                .padding(horizontal = 10.dp, vertical = 5.dp)
                        ) {
                            Text(
                                text = badgeText,
                                style = MaterialTheme.typography.labelSmall,
                                color = badgeColor,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    } else if (todayAdjustment?.type == ScheduleAdjustmentType.REST) {
                        Box(
                            modifier = Modifier
                                .background(
                                    CourseAmber.copy(alpha = 0.14f),
                                    RoundedCornerShape(10.dp)
                                )
                                .padding(horizontal = 10.dp, vertical = 5.dp)
                        ) {
                            Text(
                                text = "放假停课",
                                style = MaterialTheme.typography.labelSmall,
                                color = CourseAmber,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }

                Spacer(Modifier.height(14.dp))
                if (displayCourses.isEmpty()) {
                    Text(
                        text = if (todayAdjustment?.type == ScheduleAdjustmentType.REST) {
                            "今日放假停课，未来 7 天暂无排课"
                        } else if (hasAnyCourses) {
                            "今起 7 天暂无排课，点此查看完整课表"
                        } else {
                            "登录教务系统并同步后，课表会显示在这里"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (weatherSnapshot != null && weatherSnapshot.hourly.isNotEmpty()) {
                        Spacer(Modifier.height(12.dp))
                        val nowHour = LocalDateTime.now().withMinute(0).withSecond(0).withNano(0)
                        val nextHours = weatherSnapshot.hourly.filter { !it.time.isBefore(nowHour) }.take(3)
                        if (nextHours.isNotEmpty()) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                nextHours.forEach { item ->
                                    WeatherHourPill(item = item, modifier = Modifier.weight(1f))
                                }
                            }
                        }
                    }
                } else {
                    displayCourses.forEachIndexed { index, course ->
                        if (index > 0) {
                            ThinDivider(Modifier.padding(vertical = 11.dp))
                        }
                        val ended = !showingPreview && isCourseEnded(course, nowTime)
                        val forecast = weatherSnapshot?.let {
                            forecastForCourse(course, displayDate, it.hourly)
                        }
                        CourseRow(
                            course = course,
                            forecast = forecast,
                            ended = ended
                        )
                    }
                }
            }
        }
    }

    if (showLocationDialog) {
        AlertDialog(
            onDismissRequest = { showLocationDialog = false },
            title = { Text("天气位置") },
            text = {
                Column {
                    LocationChoice(
                        label = "当前位置（设备定位）",
                        selected = selectedLocation == null
                    ) {
                        onSelectLocation(null)
                        showLocationDialog = false
                    }
                    LocationChoice(
                        label = "南昌 · 广兰校区",
                        selected = selectedLocation == WeatherClient.GUANGLAN
                    ) {
                        onSelectLocation(WeatherClient.GUANGLAN)
                        showLocationDialog = false
                    }
                    LocationChoice(
                        label = "南昌 · 青岚校区",
                        selected = selectedLocation == WeatherClient.QINGLAN
                    ) {
                        onSelectLocation(WeatherClient.QINGLAN)
                        showLocationDialog = false
                    }
                    LocationChoice(
                        label = "抚州校区",
                        selected = selectedLocation == WeatherClient.FUZHOU
                    ) {
                        onSelectLocation(WeatherClient.FUZHOU)
                        showLocationDialog = false
                    }
                    // 仅 Debug 包展示：真机一键验收四种天气与「天气 × 卡片」物理交互。
                    // Release 包通过 BuildConfig.DEBUG 编译期常量裁剪，不展示也不占体积。
                    if (BuildConfig.DEBUG) {
                        Spacer(Modifier.height(10.dp))
                        ThinDivider()
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = "预览：实况 / 晴 / 云 / 雨 / 雪",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(4.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                            WeatherPreviewChip("晴", 0)
                            WeatherPreviewChip("云", 3)
                            WeatherPreviewChip("雨", 63)
                            WeatherPreviewChip("雪", 73)
                            WeatherPreviewChip("实况", null)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showLocationDialog = false }) { Text("关闭") }
            }
        )
    }
}

/**
 * Debug 专用天气预览小按钮：直接调用 [WeatherAtmosphereState] 的更新/重置接口。
 *
 * @param weatherCode 传 null 表示「实况」——重置为默认氛围，等待真实天气回填。
 */
@Composable
private fun WeatherPreviewChip(label: String, weatherCode: Int?) {
    TextButton(
        onClick = {
            if (weatherCode == null) {
                WeatherAtmosphereState.reset()
            } else {
                WeatherAtmosphereState.update(weatherCode)
            }
        },
        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)
    ) {
        Text(text = label, style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
private fun CourseRow(
    course: TodayCourse,
    forecast: WeatherHourly? = null,
    ended: Boolean = false
) {
    val alpha = if (ended) 0.48f else 1f
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.width(46.dp)) {
            Text(
                text = course.start,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = alpha)
            )
            Text(
                text = course.end,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = alpha)
            )
        }
        Box(
            Modifier
                .width(3.5.dp)
                .height(38.dp)
                .background(course.color.copy(alpha = alpha), RoundedCornerShape(2.dp))
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            // 第一行：课程名独享整行宽度（最多 2 行，不再被右侧天气挤断）
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (course.isExam) {
                    Box(
                        modifier = Modifier
                            .background(course.color.copy(alpha = 0.14f), RoundedCornerShape(6.dp))
                            .padding(horizontal = 6.dp, vertical = 1.dp)
                    ) {
                        Text(
                            text = "考试",
                            style = MaterialTheme.typography.labelSmall,
                            color = course.color,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Spacer(Modifier.width(6.dp))
                }
                Text(
                    text = course.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = alpha),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.height(4.dp))
            // 第二行：左侧教室 + 右侧极简上课时段天气徽章
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = course.room,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = alpha),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (forecast != null) {
                    Spacer(Modifier.width(8.dp))
                    val showRain = forecast.precipitationProbability >= 20
                    val tintColor = if (forecast.precipitationProbability >= 40) {
                        WeatherRain
                    } else {
                        weatherTint(forecast.weatherCode)
                    }
                    Row(
                        modifier = Modifier
                            .background(
                                tintColor.copy(alpha = 0.10f * alpha),
                                RoundedCornerShape(8.dp)
                            )
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = weatherIcon(forecast.weatherCode),
                            contentDescription = null,
                            tint = tintColor.copy(alpha = alpha),
                            modifier = Modifier.size(13.dp)
                        )
                        Spacer(Modifier.width(3.dp))
                        Text(
                            text = if (showRain) {
                                "${forecast.temperature.roundToInt()}° · ${forecast.precipitationProbability}%"
                            } else {
                                "${forecast.temperature.roundToInt()}°"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Medium,
                            color = if (forecast.precipitationProbability >= 40) {
                                WeatherRain.copy(alpha = alpha)
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = alpha)
                            }
                        )
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// 天气
// ---------------------------------------------------------------------------

private fun weatherIcon(code: Int): ImageVector = when (code) {
    0, 1 -> Icons.Outlined.WbSunny
    2 -> Icons.Outlined.WbCloudy
    3, 45, 48 -> Icons.Outlined.Cloud
    51, 53, 55, 56, 57, 61, 63, 65, 66, 67, 80, 81, 82 ->
        Icons.Outlined.Grain
    71, 73, 75, 77, 85, 86 -> Icons.Outlined.AcUnit
    95, 96, 99 -> Icons.Outlined.Thunderstorm
    else -> Icons.Outlined.Cloud
}

private fun weatherTint(code: Int): Color = when (code) {
    0, 1 -> com.ecut.campuspocket.ui.theme.WeatherSun
    51, 53, 55, 56, 57, 61, 63, 65, 66, 67, 80, 81, 82 -> WeatherRain
    71, 73, 75, 77, 85, 86 -> Color(0xFF6AA9E9)
    95, 96, 99 -> Color(0xFF7C5CD6)
    else -> WeatherSky
}

private fun currentHour(snapshot: WeatherSnapshot): WeatherHourly? {
    val now = LocalDateTime.now().withMinute(0).withSecond(0).withNano(0)
    return snapshot.hourly.firstOrNull { it.time == now }
        ?: snapshot.hourly.minByOrNull {
            abs(Duration.between(now, it.time).toMinutes())
        }
}

private fun forecastForCourse(
    course: TodayCourse,
    date: LocalDate,
    hourly: List<WeatherHourly>
): WeatherHourly? {
    val start = alignHour(course.start) ?: return null
    val target = LocalDateTime.of(date, start)
    return hourly.firstOrNull { it.time == target }
        ?: hourly.filter { it.time.toLocalDate() == date }
            .minByOrNull { abs(Duration.between(target, it.time).toMinutes()) }
}

@Composable
private fun LocationChoice(label: String, selected: Boolean, onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 10.dp)
    ) {
        Text(
            text = if (selected) "✓  $label" else "     $label",
            modifier = Modifier.fillMaxWidth(),
            style = MaterialTheme.typography.bodyMedium,
            color = if (selected) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.onSurface
        )
    }
}

@Composable
private fun WeatherSummaryPill(
    label: String,
    value: String,
    detail: String,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(glassBodyBrush(tinted = true))
            .border(1.dp, glassBorderBrush(), RoundedCornerShape(14.dp))
            .padding(horizontal = 11.dp, vertical = 8.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold
        )
        Text(
            text = detail,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun WeatherHourPill(item: WeatherHourly, modifier: Modifier = Modifier) {
    val dark = isGlassDark()
    val shape = remember { RoundedCornerShape(14.dp) }
    // v3「玻璃嵌玻璃」：小时卡是内容卡片里再嵌一层更透的玻璃。
    // - 浅色：White 0.36 透光底 + 顶部 0.5dp 极轻亮白微光（上亮下隐，做出嵌层厚度）；
    // - 深色：White 0.08 极淡白玻璃 + 顶部 0.5dp 极轻微光。
    // 全程 0 阴影 / 0 模糊 / 0 RuntimeShader，滚动时不会拖累列表帧率。
    val fill = remember(dark) {
        if (dark) {
            Color.White.copy(alpha = 0.08f)
        } else {
            Color.White.copy(alpha = 0.36f)
        }
    }
    val topGlow = remember(dark) {
        val peak = if (dark) Color.White.copy(alpha = 0.16f) else Color.White.copy(alpha = 0.55f)
        Brush.verticalGradient(
            0f to peak,
            0.42f to peak.copy(alpha = peak.alpha * 0.24f),
            1f to Color.Transparent
        )
    }
    Column(
        modifier = modifier
            .clip(shape)
            .background(fill, shape)
            // 只画一圈极细渐变描边：顶端亮、往下迅速透明，视觉上就是「顶部 0.5dp 微光」。
            .border(0.5.dp, topGlow, shape)
            .padding(horizontal = 8.dp, vertical = 9.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = item.time.format(DateTimeFormatter.ofPattern("HH:mm")),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(4.dp))
        Icon(
            imageVector = weatherIcon(item.weatherCode),
            contentDescription = null,
            tint = weatherTint(item.weatherCode),
            modifier = Modifier.size(22.dp)
        )
        Spacer(Modifier.height(3.dp))
        Text(
            text = "${item.temperature.roundToInt()}°",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold
        )
        Text(
            text = if (item.precipitationProbability > 0) {
                "${item.precipitationProbability}%"
            } else {
                "降水概率 0%"
            },
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

// ---------------------------------------------------------------------------
/**
 * 首页「学习通 + 智慧树」融合卡片：一张液态玻璃 AppCard 内以半透明分割线分隔
 * 两个在线学习平台入口，各自保留独立状态摘要与跳转。
 */
@Composable
private fun EduPlatformsHomeCard(
    chaoxingSnapshot: ChaoxingSnapshot?,
    chaoxingLoggedIn: Boolean,
    chaoxingLoading: Boolean,
    chaoxingError: String?,
    zhihuishuSnapshot: com.ecut.campuspocket.data.remote.zhihuishu.ZhihuishuSnapshot?,
    zhihuishuLoggedIn: Boolean,
    onOpenChaoxing: () -> Unit,
    onOpenZhihuishu: () -> Unit
) {
    AppCard {
        Column {
            // ---------- 学习通 ----------
            val cxReady = chaoxingLoggedIn && chaoxingSnapshot != null
            val ongoingSigns = chaoxingSnapshot?.signs?.count { it.isOngoing } ?: 0
            val pendingWorks = chaoxingSnapshot?.pendingWorks?.size ?: 0
            val pendingExams = chaoxingSnapshot?.pendingExams?.size ?: 0
            val nextTask = chaoxingSnapshot?.pendingWorks?.firstOrNull()
                ?: chaoxingSnapshot?.pendingExams?.firstOrNull()
            val hasPending = ongoingSigns > 0 || pendingWorks > 0 || pendingExams > 0

            val cxHint = when {
                !chaoxingLoggedIn -> "登录后查看作业、考试与签到提醒"
                chaoxingLoading && chaoxingSnapshot == null -> "正在同步学习通…"
                chaoxingError != null -> "读取失败，点此查看详情"
                cxReady && !hasPending -> "当前暂无待办任务"
                cxReady -> "有待处理事项"
                else -> "点此进入学习通"
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    // 去掉多余 clip：无矩形 ripple 时它会切掉贴边 IconBadge 与文字边角。
                    .glassPressable(onClick = onOpenChaoxing),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconBadge(text = "习", color = CourseBlue, size = 36.dp)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "学习通",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = cxHint,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (chaoxingError != null && chaoxingLoggedIn) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    text = if (chaoxingLoggedIn) "进入 ›" else "去登录 ›",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            if (cxReady) {
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    HomeMetricTile(
                        value = "$ongoingSigns",
                        label = "进行中签到",
                        accent = if (ongoingSigns > 0) WarningAmber else null,
                        modifier = Modifier.weight(1f)
                    )
                    HomeMetricTile(
                        value = "$pendingWorks",
                        label = "待办作业",
                        accent = if (pendingWorks > 0) CourseBlue else null,
                        modifier = Modifier.weight(1f)
                    )
                    HomeMetricTile(
                        value = "$pendingExams",
                        label = "待办考试",
                        accent = if (pendingExams > 0) CourseAmber else null,
                        modifier = Modifier.weight(1f)
                    )
                }
                if (nextTask != null) {
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                CourseBlue.copy(alpha = 0.08f),
                                RoundedCornerShape(10.dp)
                            )
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        StatusDot(CourseBlue, size = 6.dp)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "${nextTask.title} · ${nextTask.statusLabel}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            // ---------- 半透明分割线（内嵌双子行） ----------
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 14.dp)
                    .height(1.dp)
                    .background(
                        Brush.horizontalGradient(
                            listOf(
                                Color.Transparent,
                                MaterialTheme.colorScheme.onSurface.copy(alpha = 0.14f),
                                Color.Transparent
                            )
                        )
                    )
            )

            // ---------- 智慧树 ----------
            val zhsReady = zhihuishuLoggedIn && zhihuishuSnapshot != null
            val zhsCourses = zhihuishuSnapshot?.courses?.size ?: 0
            val zhsExams = zhihuishuSnapshot?.exams?.count { it.isPending } ?: 0
            val zhsSigns = zhihuishuSnapshot?.signs?.size ?: 0
            val zhsHint = when {
                !zhihuishuLoggedIn -> "登录后同步课程、考试与悬浮挂课"
                !zhsReady -> "点击同步我的学堂"
                zhsCourses == 0 && zhsExams == 0 && zhsSigns == 0 -> "点击同步我的学堂"
                else -> buildString {
                    append("$zhsCourses 门课")
                    if (zhsExams > 0) append(" · $zhsExams 场考试")
                    if (zhsSigns > 0) append(" · $zhsSigns 场见面课")
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    // 同上：去掉多余 clip，避免切掉贴边 IconBadge 与文字边角。
                    .glassPressable(onClick = onOpenZhihuishu),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconBadge(text = "智", color = CourseTeal, size = 36.dp)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "智慧树",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = zhsHint,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    text = if (zhihuishuLoggedIn) "进入 ›" else "去登录 ›",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}

@Composable
private fun DormDevicesHomeCard(
    huiLifeDashboard: HuiLifeDashboard?,
    huiLifeDevices: List<HuiLifeDevice>,
    huiLifeStatuses: Map<String, HuiLifeDeviceStatus>,
    huiLifeLoggedIn: Boolean,
    huiLifeLoading: Boolean,
    ujingLoggedIn: Boolean,
    ujingStoreInfo: UjingStoreInfo?,
    ujingWaitMinutes: Int?,
    ujingRunningOrders: List<UjingOrder>,
    nowMillis: Long,
    onOpenHuiLife: () -> Unit,
    onOpenUjing: () -> Unit
) {
    val wallet = huiLifeDashboard?.wallet
    val lastBill = huiLifeDashboard?.bills?.firstOrNull()
    val online = huiLifeDevices.count { huiLifeStatuses[it.id]?.label == "在线" }
    val inUse = huiLifeDevices.count {
        huiLifeStatuses[it.id]?.label == "使用中" || huiLifeStatuses[it.id]?.label == "启动中"
    }
    val huiLifeSubLine = when {
        !huiLifeLoggedIn -> "登录后查看钱包余额与设备实时状态"
        huiLifeLoading && huiLifeDashboard == null && huiLifeDevices.isEmpty() -> "正在同步设备状态…"
        huiLifeDevices.isEmpty() -> "暂未绑定设备，点此扫码添加"
        huiLifeStatuses.isEmpty() -> "共 ${huiLifeDevices.size} 台设备 · 正在获取状态…"
        inUse > 0 -> "在线 $online/${huiLifeDevices.size} · 使用中 $inUse"
        else -> "在线 $online/${huiLifeDevices.size} 台"
    }

    val ujingSubLine = when {
        !ujingLoggedIn -> "登录后查看常用洗衣房空闲与订单倒计时"
        ujingRunningOrders.isNotEmpty() -> "${ujingRunningOrders.size} 个订单正在运行"
        ujingStoreInfo != null -> buildString {
            append(ujingStoreInfo.storeName.ifBlank { "常用洗衣房" })
            val totalIdle = ujingStoreInfo.devices.sumOf { it.idle }
            if (totalIdle > 0) {
                append(" · 有 $totalIdle 台空闲")
            } else if (ujingWaitMinutes != null && ujingWaitMinutes > 0) {
                append(" · 预计等 $ujingWaitMinutes 分钟")
            } else if (ujingStoreInfo.devices.isNotEmpty()) {
                append(" · 当前全忙")
            }
        }
        else -> "正在读取常用洗衣房…"
    }

    AppCard {
        Column {
            // ── 上半区：慧生活 798 常用设备与余额（点击进 798 页） ──
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    // 去掉多余 clip：上半区含贴边 IconBadge 与余额文字，clip 会切边角。
                    .glassPressable(onClick = onOpenHuiLife)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconBadge(text = "水", color = CourseTeal, size = 36.dp)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = "慧生活798",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = huiLifeSubLine,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (huiLifeLoggedIn && wallet != null) {
                        Column(horizontalAlignment = Alignment.End) {
                            Text(
                                text = "¥%.2f".format(wallet.balance),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "余额 ›",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    } else {
                        Text(
                            text = if (huiLifeLoggedIn) "详情 ›" else "去登录 ›",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
                if (huiLifeLoggedIn && huiLifeDevices.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        huiLifeDevices.take(4).forEach { device ->
                            val status = huiLifeStatuses[device.id]
                            val statusText = status?.label ?: "读取中"
                            val statusColor = when (status?.label) {
                                "在线" -> TealPrimary
                                "使用中", "启动中" -> WarningAmber
                                "禁用", "离线" -> MaterialTheme.colorScheme.error
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            }
                            val remainHint = if (status?.isRunning == true && status.endTimeMillis > nowMillis) {
                                val mins = (((status.endTimeMillis - nowMillis) + 59_999L) / 60_000L)
                                    .coerceAtLeast(1L)
                                " · 约${mins}分"
                            } else {
                                ""
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                StatusDot(color = statusColor, size = 7.dp)
                                Spacer(Modifier.width(9.dp))
                                Text(
                                    text = device.name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Spacer(Modifier.width(8.dp))
                                Box(
                                    modifier = Modifier
                                        .background(
                                            color = statusColor.copy(alpha = 0.12f),
                                            shape = RoundedCornerShape(8.dp)
                                        )
                                        .padding(horizontal = 9.dp, vertical = 3.dp)
                                ) {
                                    Text(
                                        text = "$statusText$remainHint",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = statusColor,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                        }
                        if (huiLifeDevices.size > 4) {
                            Text(
                                text = "还有 ${huiLifeDevices.size - 4} 台设备，点此查看全部",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
                if (huiLifeLoggedIn && lastBill != null) {
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "最近 · ${homeBillTime(lastBill.time)} ${lastBill.title}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "¥%.2f".format(lastBill.amount),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            Spacer(Modifier.height(14.dp))
            ThinDivider()
            Spacer(Modifier.height(14.dp))

            // ── 下半区：U净洗衣常用洗衣房空闲 & 进行中订单倒计时（点击进 U净 页） ──
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    // 去掉多余 clip：下半区同样含贴边 IconBadge 与文字。
                    .glassPressable(onClick = onOpenUjing)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconBadge(text = "洗", color = CourseBlue, size = 36.dp)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = "U净洗衣",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = ujingSubLine,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (ujingRunningOrders.isNotEmpty()) TealPrimary
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Text(
                        text = if (ujingLoggedIn) "详情 ›" else "去登录 ›",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                if (ujingLoggedIn && ujingRunningOrders.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        ujingRunningOrders.take(2).forEach { order ->
                            val remSec = order.remainingSecondsAt(nowMillis)
                            val remainText = formatUjingRemaining(remSec)
                            val endMillis = order.estimatedEndMillis(nowMillis)
                            val endText = if (endMillis > 0L) {
                                "预计 ${homeClockText(endMillis)} 完成"
                            } else {
                                order.statusRemark.ifBlank { "运行中" }
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(
                                        color = TealPrimary.copy(alpha = 0.08f),
                                        shape = RoundedCornerShape(10.dp)
                                    )
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        text = listOf(order.storeName, "${order.deviceTypeName}${order.deviceNo}")
                                            .filter { it.isNotBlank() }
                                            .joinToString(" · ")
                                            .ifBlank { "U净洗衣机" },
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = listOf(order.programName, endText)
                                            .filter { it.isNotBlank() }
                                            .joinToString(" · "),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Spacer(Modifier.width(8.dp))
                                Box(
                                    modifier = Modifier
                                        .background(
                                            color = TealPrimary.copy(alpha = 0.16f),
                                            shape = RoundedCornerShape(8.dp)
                                        )
                                        .padding(horizontal = 9.dp, vertical = 4.dp)
                                ) {
                                    Text(
                                        text = remainText,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = TealPrimary,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                    }
                }

                if (ujingLoggedIn && ujingStoreInfo != null && ujingStoreInfo.devices.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        ujingStoreInfo.devices.take(3).forEach { tag ->
                            val hasIdle = tag.idle > 0
                            val chipColor = if (hasIdle) TealPrimary else WarningAmber
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .background(
                                        color = chipColor.copy(alpha = 0.10f),
                                        shape = RoundedCornerShape(10.dp)
                                    )
                                    .padding(horizontal = 10.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                StatusDot(color = chipColor, size = 6.dp)
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = tag.name,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    text = "${tag.idle}/${tag.total}",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = chipColor
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HomeMetricTile(
    value: String,
    label: String,
    modifier: Modifier = Modifier,
    accent: Color? = null
) {
    val bgColor = accent?.copy(alpha = 0.10f)
        ?: MaterialTheme.colorScheme.onSurface.copy(alpha = 0.04f)
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(bgColor)
            .padding(horizontal = 10.dp, vertical = 9.dp)
    ) {
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = accent ?: MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

internal fun formatUjingRemaining(remainingSeconds: Int): String = when {
    remainingSeconds <= 0 -> "即将完成"
    remainingSeconds < 300 -> {
        val m = remainingSeconds / 60
        val s = remainingSeconds % 60
        "剩余 %02d:%02d".format(m, s)
    }
    else -> "剩余 ${(remainingSeconds + 59) / 60} 分钟"
}

private fun homeClockText(timestamp: Long): String {
    if (timestamp <= 0L) return "--:--"
    return runCatching {
        Instant.ofEpochMilli(timestamp)
            .atZone(ZoneId.systemDefault())
            .format(DateTimeFormatter.ofPattern("HH:mm"))
    }.getOrDefault("--:--")
}

private fun homeBillTime(timestamp: Long): String {
    if (timestamp <= 0) return "--"
    return runCatching {
        Instant.ofEpochMilli(timestamp)
            .atZone(ZoneId.systemDefault())
            .format(DateTimeFormatter.ofPattern("M/d HH:mm"))
    }.getOrDefault("--")
}

// 电费
// ---------------------------------------------------------------------------

@Composable
private fun ElectricitySection(
    yesterday: com.ecut.campuspocket.data.repository.ElectricityDay?,
    latestBalance: Double?,
    latestBalanceAt: Long?,
    chartLabels: List<String>,
    chartValues: List<Float>,
    hasChartData: Boolean,
    forecastText: String? = null,
    onOpenElectricity: () -> Unit
) {
    AppCard(onClick = onOpenElectricity) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconBadge(text = "电", color = WarningAmber, size = 36.dp)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "宿舍电费",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = latestBalanceAt?.let { "更新于 ${formatClock(it)}" } ?: "尚未同步电费数据",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Text(
                    text = "详情 ›",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                HomeMetricTile(
                    value = latestBalance?.let { "¥%.2f".format(it) } ?: "--",
                    label = "电表余额",
                    accent = TealPrimary,
                    modifier = Modifier.weight(1f)
                )
                HomeMetricTile(
                    value = yesterday?.totalKwh?.let { "%.1f 度".format(it) } ?: "--",
                    label = if (hasChartData) "昨日 · 近7天 ${"%.1f".format(chartValues.sum())} 度" else "昨日用电",
                    accent = WarningAmber,
                    modifier = Modifier.weight(1f)
                )
            }
            // 预计可用天数：样本不足（forecastText == null）时整块不渲染，首页卡片高度不变。
            if (forecastText != null) {
                val lowBalance = latestBalance != null && latestBalance <= 0.0
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    StatusDot(
                        color = if (lowBalance) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.primary
                        },
                        size = 5.dp
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = forecastText,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (lowBalance) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.primary
                        }
                    )
                }
            }
            if (hasChartData) {
                Spacer(Modifier.height(14.dp))
                ThinDivider()
                Spacer(Modifier.height(12.dp))
                MiniBarChart(values = chartValues, labels = chartLabels)
            }
        }
    }
}

// ---------------------------------------------------------------------------
// 校园卡
// ---------------------------------------------------------------------------

@Composable
private fun CampusCardSection(
    overview: CampusCardOverview?,
    bills: List<CampusCardBill>,
    isLoading: Boolean,
    onOpenCampusCard: () -> Unit
) {
    if (overview == null) {
        AppCard(onClick = onOpenCampusCard) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconBadge(
                    icon = Icons.Outlined.CreditCard,
                    color = TealPrimary,
                    size = 36.dp
                )
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = if (isLoading) "正在读取校园卡…" else "校园卡",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = if (isLoading) {
                            "正在同步余额与流水"
                        } else {
                            "点击进入校园卡页完成认证后自动读取"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    text = "详情 ›",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
        return
    }

    val recentSpend = bills.filter { !it.isRecharge }.take(3)
    AppCard(onClick = onOpenCampusCard) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconBadge(
                    icon = Icons.Outlined.CreditCard,
                    color = TealPrimary,
                    size = 36.dp
                )
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "校园卡",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = buildString {
                            if (overview.cardState.isNotBlank()) append(overview.cardState)
                            if (overview.cardNumber.isNotBlank()) {
                                if (isNotEmpty()) append(" · ")
                                append(maskCardNumber(overview.cardNumber))
                            }
                        }.ifBlank { "一卡通" },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = "¥${"%.2f".format(overview.balance)}",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "流水 ›",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                HomeMetricTile(
                    value = "¥${"%.2f".format(overview.monthSpend)}",
                    label = "本月消费 · ${overview.monthSpendCount} 笔",
                    accent = SpendRose,
                    modifier = Modifier.weight(1f)
                )
                HomeMetricTile(
                    value = "¥${"%.2f".format(overview.monthRecharge)}",
                    label = "本月充值 · ${overview.monthRechargeCount} 笔",
                    accent = TealPrimary,
                    modifier = Modifier.weight(1f)
                )
            }
            if (recentSpend.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                ThinDivider()
                Spacer(Modifier.height(6.dp))
                recentSpend.forEach { bill ->
                    RecentSpendRow(bill)
                }
            }
        }
    }
}

@Composable
private fun RecentSpendRow(bill: CampusCardBill) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = bill.location.ifBlank { bill.machine.ifBlank { "校园卡消费" } },
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = formatBillTime(bill.time),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(Modifier.width(8.dp))
        Text(
            text = "-¥${"%.2f".format(bill.amount)}",
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            color = SpendRose
        )
    }
}

// ---------------------------------------------------------------------------
// 工具
// ---------------------------------------------------------------------------

private fun CourseEntity.isActiveInWeek(week: Int): Boolean {
    if (weeksCsv.isBlank()) return true
    return weeksCsv.split(",").any { it.trim().toIntOrNull() == week }
}

private fun CourseEntity.toTodayCourse(): TodayCourse {
    val start = startPeriod.takeIf { it > 0 } ?: (startSlot * 2 + 1)
    val end = endPeriod.takeIf { it >= start } ?: ((startSlot + slotSpan) * 2)
    val size = coursePalette.size
    return TodayCourse(
        start = ClassTimes.startTime(start) ?: "--:--",
        end = ClassTimes.endTime(end) ?: "--:--",
        name = title,
        room = listOf(campus, room)
            .filter { it.isNotBlank() }
            .joinToString(" "),
        color = coursePalette[((colorSeed % size) + size) % size]
    )
}

private fun formatTime(millis: Long): String {
    return java.time.Instant.ofEpochMilli(millis)
        .atZone(java.time.ZoneId.systemDefault())
        .format(DateTimeFormatter.ofPattern("HH:mm"))
}

private fun formatClock(millis: Long): String {
    return java.time.Instant.ofEpochMilli(millis)
        .atZone(java.time.ZoneId.systemDefault())
        .format(DateTimeFormatter.ofPattern("M/d HH:mm"))
}

private fun formatBillTime(raw: String): String {
    val cleaned = raw.replace(Regex("""^\d{4}-"""), "")
    return cleaned.substringBeforeLast(":").take(16)
}

private fun maskCardNumber(number: String): String {
    if (number.length <= 4) return number
    return "****" + number.takeLast(4)
}
