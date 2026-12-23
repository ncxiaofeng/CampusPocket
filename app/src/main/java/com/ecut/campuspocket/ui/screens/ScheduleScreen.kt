@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.ecut.campuspocket.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.EventBusy
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ecut.campuspocket.AppContainer
import com.ecut.campuspocket.data.ClassTimes
import com.ecut.campuspocket.data.SemesterConfig
import com.ecut.campuspocket.data.local.CourseEntity
import com.ecut.campuspocket.data.local.ExamEntity
import com.ecut.campuspocket.data.ocr.OfflineOcrRecognizer
import com.ecut.campuspocket.data.schedule.ScheduleAdjustmentType
import com.ecut.campuspocket.data.schedule.ScheduleAdjustments
import com.ecut.campuspocket.data.schedule.ScheduleExamFusion
import com.ecut.campuspocket.ui.LocalTopBannerHeight
import com.ecut.campuspocket.ui.components.AddOrEditCourseDialog
import com.ecut.campuspocket.ui.components.AddOrEditExamDialog
import com.ecut.campuspocket.ui.components.AddScheduleEntryDialog
import com.ecut.campuspocket.ui.components.CourseBlock
import com.ecut.campuspocket.ui.components.CoursePalette
import com.ecut.campuspocket.ui.components.HolidayAdjustmentDialog
import com.ecut.campuspocket.ui.components.IcsExportDialog
import com.ecut.campuspocket.ui.components.ScheduleGrid
import com.ecut.campuspocket.ui.components.ScheduleGridGeometry
import com.ecut.campuspocket.ui.components.SmartImportReviewDialog
import com.ecut.campuspocket.ui.components.SmartImportReviewPayload
import com.ecut.campuspocket.ui.components.isGlassDark
import com.ecut.campuspocket.ui.components.liquidGlassBottomBarContentInset
import com.ecut.campuspocket.ui.components.readCourseLeadMinutes
import com.ecut.campuspocket.ui.liquid.LiquidGlassSurface
import com.ecut.campuspocket.ui.liquid.LiquidGlassTier
import com.ecut.campuspocket.ui.liquid.liquidModalSheetContainerColor
import com.ecut.campuspocket.ui.liquid.liquidModalSheetScrimColor
import com.ecut.campuspocket.ui.liquid.liquidPressFeedback
import com.ecut.campuspocket.ui.theme.ErrorRed
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

private val ExamHighlightColor = Color(0xFFD93848)

/** 示例课表：颜色同样来自 v5 T2 色板，保证「示例数据」与真实课表视觉一致。 */
private fun demoBlocks(palette: List<Color>): List<CourseBlock> {
    fun color(index: Int): Color = palette[index % palette.size]
    return listOf(
        CourseBlock(0, 1, 2, "高等数学", "A101", "广兰校园", "张老师", color(0)),
        CourseBlock(0, 5, 6, "大学物理", "B203", "广兰校园", "李老师", color(1)),
        CourseBlock(1, 3, 4, "程序设计基础", "实验楼302", "广兰校园", "王老师", color(2)),
        CourseBlock(1, 9, 10, "体育", "东操场", "广兰校园", "", color(3)),
        CourseBlock(2, 1, 2, "高等数学", "A101", "广兰校园", "张老师", color(0)),
        CourseBlock(2, 5, 6, "大学英语", "C105", "广兰校园", "赵老师", color(4)),
        CourseBlock(3, 3, 4, "线性代数", "A204", "广兰校园", "孙老师", color(5)),
        CourseBlock(3, 7, 8, "思政理论", "理论楼", "广兰校园", "周老师", color(6)),
        CourseBlock(4, 1, 2, "数据结构", "实验楼201", "广兰校园", "吴老师", color(7)),
        CourseBlock(4, 9, 10, "艺术鉴赏", "艺术楼", "广兰校园", "", color(4))
    )
}

@Composable
fun ScheduleScreen(
    modifier: Modifier = Modifier,
    onOpenLogin: () -> Unit = {},
    /** 打开「AI 设置」页，用于未配置 Key 时的引导条。 */
    onOpenAiSettings: () -> Unit = {},
    viewModel: ScheduleViewModel = viewModel(factory = ScheduleViewModel.Factory)
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val today = remember { LocalDate.now() }
    val currentWeek = remember(today) { SemesterConfig.weekFor(today) }
    var week by rememberSaveable { mutableIntStateOf(currentWeek) }
    var selectedBlock by remember { mutableStateOf<CourseBlock?>(null) }
    var showAddMenu by remember { mutableStateOf(false) }
    var showAddCourseDialog by remember { mutableStateOf(false) }
    var editingCourse by remember { mutableStateOf<CourseEntity?>(null) }
    var showAddExamDialog by remember { mutableStateOf(false) }
    var editingExam by remember { mutableStateOf<ExamEntity?>(null) }
    var showHolidayDialog by remember { mutableStateOf(false) }
    var showIcsExportDialog by remember { mutableStateOf(false) }
    var showWeekPicker by remember { mutableStateOf(false) }
    var showMoreMenu by remember { mutableStateOf(false) }
    var showSemesterDialog by remember { mutableStateOf(false) }
    var reviewPayload by remember { mutableStateOf<SmartImportReviewPayload?>(null) }
    var ocrLoading by remember { mutableStateOf(false) }
    // 当前时间（30s 刷新一次）：只用于左侧时间轴的当前节次高亮与今日列微光短线。
    var nowTime by remember { mutableStateOf(LocalTime.now()) }

    val isDark = isGlassDark()
    val palette = remember(isDark) { CoursePalette.colorsFor(isDark) }

    // 左右滑切周：Pager 是周次的主交互面，`week` 是唯一业务状态，两者双向同步。
    val pagerState = rememberPagerState(
        initialPage = (week - 1).coerceIn(0, SemesterConfig.totalWeeks - 1),
        pageCount = { SemesterConfig.totalWeeks }
    )

    // 手指滑动 / 惯性滚动结束 → 把 Pager 当前页写回业务周次。
    // 只在「非滚动中」写回，避免长距离 animateScrollToPage 经过的中间页覆盖目标周。
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.isScrollInProgress to pagerState.currentPage }
            .collect { (scrolling, page) ->
                if (!scrolling) {
                    val target = (page + 1).coerceIn(1, SemesterConfig.totalWeeks)
                    if (week != target) week = target
                }
            }
    }

    // 周次被任何入口修改（周次选择器 / 回到本周）→ 平滑滚动到目标页。
    // 两者都指向同一页时不会产生任何滚动，因此不会与上面的回写形成循环。
    LaunchedEffect(week) {
        val target = (week - 1).coerceIn(0, SemesterConfig.totalWeeks - 1)
        if (pagerState.currentPage != target) {
            pagerState.animateScrollToPage(target)
        }
    }

    fun selectWeek(target: Int) {
        week = target.coerceIn(1, SemesterConfig.totalWeeks)
    }

    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000L)
            nowTime = LocalTime.now()
        }
    }

    val entities by viewModel.courses.collectAsStateWithLifecycle()
    val examEntities by viewModel.exams.collectAsStateWithLifecycle()
    val adjustments by viewModel.adjustments.collectAsStateWithLifecycle()
    val adjustmentsByDate = remember(adjustments) {
        adjustments.associateBy { it.targetDate }
    }

    fun submitClipboardText(clipText: String) {
        if (!AppContainer.aiConfigStore.isReady) {
            reviewPayload = SmartImportReviewPayload(
                sourceLabel = "剪贴板消息",
                rawText = clipText
            )
            return
        }
        ocrLoading = true
        viewModel.showNotice("正在用 AI 增强识别剪贴板内容…")
        val startDate = SemesterConfig.startDate.toString()
        scope.launch {
            val result = AppContainer.aiScheduleParserClient.parseText(
                rawText = clipText,
                currentSemesterStartDate = startDate,
                currentWeek = currentWeek
            )
            ocrLoading = false
            viewModel.clearMessage()
            val drafts = result.getOrNull()
            if (!drafts.isNullOrEmpty()) {
                reviewPayload = SmartImportReviewPayload(
                    sourceLabel = "剪贴板 · AI 增强识别",
                    rawText = clipText,
                    drafts = drafts,
                    aiAssisted = true
                )
            } else {
                reviewPayload = SmartImportReviewPayload(
                    sourceLabel = "剪贴板消息（本地解析）",
                    rawText = clipText,
                    aiHint = "AI 识别未成功，已自动回退本地离线解析" +
                        "（${(result.exceptionOrNull()?.message ?: "未知原因").take(80)}）"
                )
            }
        }
    }

    fun submitScreenshotUri(uri: Uri) {
        val aiReady = AppContainer.aiConfigStore.isReady
        ocrLoading = true
        viewModel.showNotice(if (aiReady) "正在用 AI 识别截图…" else "正在本地离线识别截图文字…")
        val startDate = SemesterConfig.startDate.toString()
        scope.launch {
            var aiFailed = false
            if (aiReady) {
                val bytes = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    }.getOrNull()
                }
                if (bytes != null && bytes.isNotEmpty()) {
                    val result = AppContainer.aiScheduleParserClient.parseImage(
                        jpegBytes = bytes,
                        hintText = null,
                        currentSemesterStartDate = startDate,
                        currentWeek = currentWeek
                    )
                    val drafts = result.getOrNull()
                    if (!drafts.isNullOrEmpty()) {
                        ocrLoading = false
                        viewModel.clearMessage()
                        reviewPayload = SmartImportReviewPayload(
                            sourceLabel = "截图 · AI 增强识别",
                            rawText = "",
                            drafts = drafts,
                            aiAssisted = true
                        )
                        return@launch
                    }
                    aiFailed = true
                } else {
                    aiFailed = true
                }
            }
            // AI 未配置 / 读取失败 / 返回异常：一律回退原有离线 OCR + 本地规则。
            OfflineOcrRecognizer.recognizeFromUri(context, uri).fold(
                onSuccess = { text ->
                    ocrLoading = false
                    viewModel.clearMessage()
                    if (text.isBlank()) {
                        viewModel.showNotice("未从截图中识别到文字，请换一张清晰截图或改用剪贴板导入")
                    } else {
                        reviewPayload = SmartImportReviewPayload(
                            sourceLabel = if (aiFailed) "截图离线识别（AI 未成功，已回退）" else "截图离线识别",
                            rawText = text,
                            aiHint = if (aiFailed) "AI 识别未成功，已自动回退本地离线 OCR" else null
                        )
                    }
                },
                onFailure = { err ->
                    ocrLoading = false
                    viewModel.showNotice("截图识别失败：${err.message ?: "请重试"}")
                }
            )
        }
    }

    val pickImageLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) submitScreenshotUri(uri)
    }

    val weekStart = SemesterConfig.weekStart(week)
    val weekEnd = weekStart.plusDays(6)

    val usingDemo = entities.isEmpty() && examEntities.isEmpty()
    val weekAdjustments = remember(weekStart, adjustmentsByDate) {
        ScheduleAdjustments.adjustmentsInWeek(weekStart, adjustmentsByDate)
    }
    val weekCourseBlocks = remember(entities, weekStart, adjustmentsByDate, usingDemo, palette) {
        if (usingDemo) {
            demoBlocks(palette)
        } else {
            ScheduleAdjustments.resolveWeekCourses(entities, weekStart, adjustmentsByDate)
                .map { resolved ->
                    resolved.course.toBlock(
                        overrideDayOfWeek = resolved.displayDayOfWeek,
                        adjustedTag = resolved.adjustedTag,
                        adjustedDetail = resolved.adjustedDetail,
                        palette = palette
                    )
                }
        }
    }
    val weekExamBlocks = remember(examEntities, weekStart) {
        examEntities.mapNotNull { exam -> exam.toScheduleBlockOrNull(weekStart) }
    }
    val visibleBlocks = remember(weekCourseBlocks, weekExamBlocks) {
        weekCourseBlocks + weekExamBlocks
    }

    // 节次数取「全部课程可能用到的最大节次」与「本周实际块」的较大值：
    // 翻到别的周时节次数不会突然塌缩，课程行高也不会因此跳动。
    val globalPeriodCount = remember(entities) {
        val maxEnd = entities.maxOfOrNull { course ->
            course.endPeriod.takeIf { it > 0 } ?: ((course.startSlot + course.slotSpan) * 2)
        } ?: ClassTimes.regularPeriods
        maxEnd.coerceIn(ClassTimes.regularPeriods, 12)
    }
    val periodCount = remember(globalPeriodCount, visibleBlocks) {
        val currentMax = visibleBlocks.maxOfOrNull { it.endPeriod } ?: ClassTimes.regularPeriods
        maxOf(globalPeriodCount, currentMax).coerceIn(ClassTimes.regularPeriods, 12)
    }
    val showCampus = remember(visibleBlocks) {
        visibleBlocks.map { it.campus }.filter { it.isNotBlank() }.toSet().size > 1
    }

    val fullDateFormatter = remember { DateTimeFormatter.ofPattern("yyyy/M/d", Locale.CHINA) }
    val shortDateFormatter = remember { DateTimeFormatter.ofPattern("M/d", Locale.CHINA) }
    val isCurrentWeek = week == currentWeek
    val topBannerHeight = LocalTopBannerHeight.current
    val bottomInset = liquidGlassBottomBarContentInset()

    Column(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding()
            .padding(horizontal = 10.dp)
    ) {
        // ===== 精简顶栏：左「第 X 周 ⌄」，右「+」「⋯」两枚 FLOATING_CHROME 玻璃胶囊 =====
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 4.dp, top = 10.dp + topBannerHeight),
            verticalAlignment = Alignment.CenterVertically
        ) {
            WeekSelectorPill(
                week = week,
                isCurrentWeek = isCurrentWeek,
                onClick = { showWeekPicker = true }
            )
            Spacer(Modifier.weight(1f))
            HeaderGlassButton(
                icon = Icons.Outlined.Add,
                label = "添加或智能识别",
                loading = ocrLoading,
                onClick = { showAddMenu = true }
            )
            Spacer(Modifier.width(8.dp))
            Box {
                HeaderGlassButton(
                    icon = Icons.Outlined.MoreHoriz,
                    label = "更多课表操作",
                    onClick = { showMoreMenu = true }
                )
                // ⋯ 更多菜单：同步刷新 / 导出 ICS / 调休管理 / 学期设置。
                // 原有顶栏的同步、导出入口在这里完整保留；加课 / 导入 / 考试仍在「+」里。
                DropdownMenu(
                    expanded = showMoreMenu,
                    onDismissRequest = { showMoreMenu = false },
                    containerColor = liquidModalSheetContainerColor()
                ) {
                    DropdownMenuItem(
                        text = { Text(if (viewModel.isSyncing) "正在同步…" else "同步刷新") },
                        leadingIcon = {
                            if (viewModel.isSyncing) {
                                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                            } else {
                                Icon(Icons.Outlined.Refresh, contentDescription = null)
                            }
                        },
                        enabled = !viewModel.isSyncing,
                        onClick = {
                            showMoreMenu = false
                            viewModel.sync()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("导出 ICS 日历") },
                        leadingIcon = { Icon(Icons.Outlined.CalendarMonth, contentDescription = null) },
                        onClick = {
                            showMoreMenu = false
                            showIcsExportDialog = true
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("调休 / 停课管理") },
                        leadingIcon = { Icon(Icons.Outlined.EventBusy, contentDescription = null) },
                        onClick = {
                            showMoreMenu = false
                            showHolidayDialog = true
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("学期设置") },
                        leadingIcon = { Icon(Icons.Outlined.Settings, contentDescription = null) },
                        onClick = {
                            showMoreMenu = false
                            showSemesterDialog = true
                        }
                    )
                }
            }
        }

        // ===== 次级信息：日期范围 / 课程数 + 回到本周（不抢顶栏视觉重心）=====
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 6.dp, top = 6.dp, end = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = buildString {
                    append(weekStart.format(fullDateFormatter))
                    append(" - ")
                    append(weekEnd.format(shortDateFormatter))
                    append(" · ")
                    if (usingDemo) {
                        append("示例课表")
                    } else {
                        append("${weekCourseBlocks.size} 课")
                        if (weekExamBlocks.isNotEmpty()) {
                            append(" · ${weekExamBlocks.size} 考")
                        }
                    }
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (!isCurrentWeek) {
                Text(
                    text = "回到本周",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .clickable { selectWeek(currentWeek) }
                        .padding(horizontal = 8.dp, vertical = 2.dp)
                )
            }
        }

        if (viewModel.message != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 4.dp, top = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = viewModel.message.orEmpty(),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (viewModel.needsLogin) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.primary
                    },
                    modifier = Modifier.weight(1f)
                )
                if (viewModel.needsLogin) {
                    TextButton(
                        onClick = {
                            viewModel.clearMessage()
                            onOpenLogin()
                        },
                        contentPadding = PaddingValues(horizontal = 6.dp)
                    ) { Text("去登录") }
                } else {
                    TextButton(
                        onClick = { viewModel.clearMessage() },
                        contentPadding = PaddingValues(horizontal = 6.dp)
                    ) { Text("知道了") }
                }
            }
        }

        if (weekAdjustments.isNotEmpty()) {
            val summary = weekAdjustments.values.joinToString(" · ") { adj ->
                if (adj.type == ScheduleAdjustmentType.SWAP) {
                    "${ScheduleAdjustments.shortDateWithWeekday(adj.targetDate)} 调上 ${ScheduleAdjustments.shortDateWithWeekday(adj.sourceDate)}"
                } else {
                    "${ScheduleAdjustments.shortDateWithWeekday(adj.targetDate)} 休"
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.08f))
                    .clickable { showHolidayDialog = true }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "本周调休：$summary",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "管理",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }

        Spacer(Modifier.height(8.dp))

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            val headerHeight = 58.dp
            val breakSlots = ScheduleGridGeometry.breakSlotCount(periodCount)
            // 让出悬浮底栏 + 分隔胶囊槽位后再计算行高，保证 9–10 节能滚出底栏。
            val usableHeight = (maxHeight - bottomInset).coerceAtLeast(headerHeight + 48.dp)
            val rowHeight = (
                (usableHeight - headerHeight - ScheduleGridGeometry.BreakSlotHeight * breakSlots) /
                    periodCount
                ).coerceIn(44.dp, 76.dp)

            HorizontalPager(
                state = pagerState,
                modifier = Modifier.fillMaxSize()
            ) { page ->
                val pageWeek = page + 1
                val pageWeekStart = SemesterConfig.weekStart(pageWeek)
                val pageAdjustments = remember(pageWeekStart, adjustmentsByDate) {
                    ScheduleAdjustments.adjustmentsInWeek(pageWeekStart, adjustmentsByDate)
                }
                val pageCourseBlocks = remember(
                    entities,
                    pageWeekStart,
                    adjustmentsByDate,
                    usingDemo,
                    palette
                ) {
                    if (usingDemo) {
                        demoBlocks(palette)
                    } else {
                        ScheduleAdjustments
                            .resolveWeekCourses(entities, pageWeekStart, adjustmentsByDate)
                            .map { resolved ->
                                resolved.course.toBlock(
                                    overrideDayOfWeek = resolved.displayDayOfWeek,
                                    adjustedTag = resolved.adjustedTag,
                                    adjustedDetail = resolved.adjustedDetail,
                                    palette = palette
                                )
                            }
                    }
                }
                val pageExamBlocks = remember(examEntities, pageWeekStart) {
                    examEntities.mapNotNull { exam -> exam.toScheduleBlockOrNull(pageWeekStart) }
                }
                val pageBlocks = remember(pageCourseBlocks, pageExamBlocks) {
                    pageCourseBlocks + pageExamBlocks
                }
                val pagePeriodCount = remember(pageBlocks, periodCount) {
                    val pageMax = pageBlocks.maxOfOrNull { it.endPeriod } ?: periodCount
                    maxOf(periodCount, pageMax).coerceIn(ClassTimes.regularPeriods, 12)
                }
                val pageScrollState = rememberScrollState()

                Column(
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(pageScrollState)
                ) {
                    ScheduleGrid(
                        blocks = pageBlocks,
                        weekStart = pageWeekStart,
                        periodCount = pagePeriodCount,
                        rowHeight = rowHeight,
                        headerHeight = headerHeight,
                        // 只有真实「本周」才高亮今天与当前节次，翻看别的周不误导。
                        highlightToday = pageWeek == currentWeek,
                        showCampus = showCampus,
                        dayAdjustments = pageAdjustments,
                        nowTime = nowTime,
                        onBlockClick = { selectedBlock = it }
                    )
                    // >= 112dp 底部留白：与 `liquidGlassBottomBarContentInset()` 同源，
                    // 保证滚到底时第 9–10 节完整露出、不被悬浮玻璃岛压住。
                    Spacer(Modifier.height(bottomInset))
                }
            }
        }
        Spacer(Modifier.height(8.dp))
    }

    if (showWeekPicker) {
        WeekPickerSheet(
            selectedWeek = week,
            currentWeek = currentWeek,
            totalWeeks = SemesterConfig.totalWeeks,
            onSelect = { target ->
                showWeekPicker = false
                selectWeek(target)
            },
            onCurrentWeek = {
                showWeekPicker = false
                selectWeek(currentWeek)
            },
            onDismiss = { showWeekPicker = false }
        )
    }

    if (showSemesterDialog) {
        SemesterInfoDialog(
            currentWeek = currentWeek,
            selectedWeek = week,
            fullDateFormatter = fullDateFormatter,
            onJumpToCurrentWeek = {
                showSemesterDialog = false
                selectWeek(currentWeek)
            },
            onDismiss = { showSemesterDialog = false }
        )
    }

    selectedBlock?.let { block ->
        BlockDetailDialog(
            block = block,
            onDismiss = { selectedBlock = null },
            onEditCustom = {
                selectedBlock = null
                if (block.isExam) {
                    editingExam = examEntities.firstOrNull { it.key == block.examKey }
                } else {
                    editingCourse = entities.firstOrNull { it.id == block.courseId }
                }
            },
            onDeleteCustom = {
                selectedBlock = null
                if (block.isExam) {
                    block.examKey?.let { viewModel.deleteCustomExam(it) }
                } else {
                    block.courseId?.let { viewModel.deleteCustomCourse(it) }
                }
            }
        )
    }

    if (showAddMenu) {
        AddScheduleEntryDialog(
            onDismiss = { showAddMenu = false },
            onImportClipboard = {
                val clipText = clipboard.getText()?.text.orEmpty().trim()
                if (clipText.isBlank()) {
                    viewModel.showNotice("剪贴板为空，请先复制加课或考试通知消息")
                } else {
                    submitClipboardText(clipText)
                }
            },
            onImportScreenshot = {
                pickImageLauncher.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                )
            },
            onAddCourse = { showAddCourseDialog = true },
            onAddExam = { showAddExamDialog = true },
            onHolidayAdjust = { showHolidayDialog = true },
            onExportCalendar = { showIcsExportDialog = true },
            aiReady = AppContainer.aiConfigStore.isReady,
            onOpenAiSettings = onOpenAiSettings
        )
    }

    if (showIcsExportDialog) {
        IcsExportDialog(
            courses = entities,
            exams = examEntities,
            adjustments = adjustments,
            courseLeadMinutes = remember { readCourseLeadMinutes() },
            onDismiss = { showIcsExportDialog = false }
        )
    }

    if (showHolidayDialog) {
        HolidayAdjustmentDialog(
            adjustments = adjustments,
            onReadClipboard = { clipboard.getText()?.text.orEmpty() },
            onSaveSwap = { target, source, label, markRest ->
                viewModel.saveSwapAdjustment(target, source, label, markRest)
            },
            onSaveRestRange = { start, end, label ->
                viewModel.saveRestRangeAdjustment(start, end, label)
            },
            onApplyBatch = { rules ->
                viewModel.saveAdjustmentsBatch(rules)
            },
            onDelete = { target ->
                viewModel.deleteAdjustment(target)
            },
            onClearAll = {
                viewModel.clearAllAdjustments()
            },
            onDismiss = { showHolidayDialog = false }
        )
    }

    if (showAddCourseDialog || editingCourse != null) {
        AddOrEditCourseDialog(
            initial = editingCourse,
            defaultWeek = week,
            onDismiss = {
                showAddCourseDialog = false
                editingCourse = null
            },
            onSave = { id, title, dayOfWeek, sp, ep, weeksSpec, room, campus, teacher ->
                viewModel.saveCustomCourse(
                    id = id,
                    title = title,
                    dayOfWeek = dayOfWeek,
                    startPeriod = sp,
                    endPeriod = ep,
                    weeksSpec = weeksSpec,
                    room = room,
                    campus = campus,
                    teacher = teacher
                )
            },
            onDelete = { id -> viewModel.deleteCustomCourse(id) }
        )
    }

    if (showAddExamDialog || editingExam != null) {
        AddOrEditExamDialog(
            initial = editingExam,
            onDismiss = {
                showAddExamDialog = false
                editingExam = null
            },
            onSave = { key, courseName, examDate, startClock, endClock, location, campus, examType, seatNo, note ->
                viewModel.saveCustomExam(
                    existingKey = key,
                    courseName = courseName,
                    examDate = examDate,
                    startClock = startClock,
                    endClock = endClock,
                    location = location,
                    campus = campus,
                    examType = examType,
                    seatNo = seatNo,
                    note = note
                )
            },
            onDelete = { key -> viewModel.deleteCustomExam(key) }
        )
    }

    reviewPayload?.let { payload ->
        SmartImportReviewDialog(
            sourceLabel = payload.sourceLabel,
            initialRawText = payload.rawText,
            initialDrafts = payload.drafts,
            aiAssisted = payload.aiAssisted,
            aiHint = payload.aiHint,
            aiReady = AppContainer.aiConfigStore.isReady,
            onOpenAiSettings = {
                reviewPayload = null
                onOpenAiSettings()
            },
            onDismiss = { reviewPayload = null },
            onConfirm = { approved -> viewModel.saveReviewedDrafts(approved) }
        )
    }
}

/** 顶栏左侧「第 X 周 ⌄」玻璃胶囊：点击打开周次快速选择器。 */
@Composable
private fun WeekSelectorPill(
    week: Int,
    isCurrentWeek: Boolean,
    onClick: () -> Unit
) {
    LiquidGlassSurface(
        modifier = Modifier.height(42.dp),
        tier = LiquidGlassTier.FLOATING_CHROME,
        cornerRadius = 21.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxHeight()
                // 悬浮 chrome（非滚动区）：cancelOnDrag = false，保留完整液态按压手感。
                .liquidPressFeedback(
                    pressedScale = 1.05f,
                    cancelOnDrag = false,
                    onClick = onClick
                )
                .padding(horizontal = 13.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "第 $week 周",
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(Modifier.width(2.dp))
            Icon(
                imageVector = Icons.Outlined.ExpandMore,
                contentDescription = "选择周次",
                tint = if (isCurrentWeek) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

/** 顶栏右侧 42dp 圆形玻璃胶囊：加载中原地显示进度圈，不改变胶囊尺寸。 */
@Composable
private fun HeaderGlassButton(
    icon: ImageVector,
    label: String,
    loading: Boolean = false,
    onClick: () -> Unit
) {
    LiquidGlassSurface(
        modifier = Modifier.size(42.dp),
        tier = LiquidGlassTier.FLOATING_CHROME,
        cornerRadius = 21.dp
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .liquidPressFeedback(
                    pressedScale = 1.08f,
                    cancelOnDrag = false,
                    onClick = onClick
                ),
            contentAlignment = Alignment.Center
        ) {
            if (loading) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
            } else {
                Icon(
                    imageVector = icon,
                    contentDescription = label,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(21.dp)
                )
            }
        }
    }
}

/**
 * 周次快速选择器：一键切到任意周，并保留「回到本周」。
 *
 * 与顶栏胶囊、底栏、二级页共用 MODAL_SHEET 托底与统一遮罩色，
 * 面板内**零折射**，大段数字 / 按钮保持锐利。
 */
@Composable
private fun WeekPickerSheet(
    selectedWeek: Int,
    currentWeek: Int,
    totalWeeks: Int,
    onSelect: (Int) -> Unit,
    onCurrentWeek: () -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = liquidModalSheetContainerColor(),
        scrimColor = liquidModalSheetScrimColor(),
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        dragHandle = null,
        contentWindowInsets = { WindowInsets(0, 0, 0, 0) }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 24.dp)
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
            Spacer(Modifier.height(14.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "选择周次",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "共 $totalWeeks 周 · 当前第 $currentWeek 周",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                TextButton(onClick = onCurrentWeek) { Text("回到本周") }
            }
            Spacer(Modifier.height(10.dp))
            (1..totalWeeks).chunked(5).forEach { rowWeeks ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    rowWeeks.forEach { weekNumber ->
                        WeekCell(
                            week = weekNumber,
                            selected = weekNumber == selectedWeek,
                            isCurrent = weekNumber == currentWeek,
                            modifier = Modifier.weight(1f),
                            onClick = { onSelect(weekNumber) }
                        )
                    }
                    repeat(5 - rowWeeks.size) {
                        Spacer(Modifier.weight(1f))
                    }
                }
                Spacer(Modifier.height(8.dp))
            }
        }
    }
}

/** 周次选择器里的单个周次胶囊。 */
@Composable
private fun WeekCell(
    week: Int,
    selected: Boolean,
    isCurrent: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val primary = MaterialTheme.colorScheme.primary
    val shape = RoundedCornerShape(14.dp)
    val cellBackground = when {
        selected -> primary.copy(alpha = 0.18f)
        isCurrent -> primary.copy(alpha = 0.10f)
        else -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.045f)
    }
    val highlight = if (isCurrent && !selected) {
        Modifier.border(1.dp, primary.copy(alpha = 0.55f), shape)
    } else {
        Modifier
    }
    Box(
        modifier = modifier
            .height(46.dp)
            .clip(shape)
            .background(cellBackground, shape)
            .then(highlight)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = "$week",
                fontSize = 14.sp,
                lineHeight = 16.sp,
                fontWeight = if (selected || isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                color = if (selected || isCurrent) primary else MaterialTheme.colorScheme.onSurface
            )
            if (isCurrent) {
                Text(
                    text = "本周",
                    fontSize = 8.sp,
                    lineHeight = 9.sp,
                    color = primary.copy(alpha = 0.80f)
                )
            }
        }
    }
}

/** 学期设置：展示本机学期配置，并提供一键回到本周（不修改任何学期 / 数据库配置）。 */
@Composable
private fun SemesterInfoDialog(
    currentWeek: Int,
    selectedWeek: Int,
    fullDateFormatter: DateTimeFormatter,
    onJumpToCurrentWeek: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = liquidModalSheetContainerColor(),
        shape = RoundedCornerShape(28.dp),
        title = { Text("学期设置") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                DetailRow(
                    label = "开学",
                    value = SemesterConfig.startDate.format(fullDateFormatter)
                )
                DetailRow(label = "总周数", value = "${SemesterConfig.totalWeeks} 周")
                DetailRow(label = "当前周", value = "第 $currentWeek 周")
                DetailRow(label = "查看中", value = "第 $selectedWeek 周")
                Text(
                    text = "学期起点与总周数由教务校历决定，本页只读展示；课表数据与导入逻辑均不受影响。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("知道了") }
        },
        dismissButton = {
            TextButton(onClick = onJumpToCurrentWeek) { Text("回到本周") }
        }
    )
}

@Composable
private fun BlockDetailDialog(
    block: CourseBlock,
    onDismiss: () -> Unit,
    onEditCustom: () -> Unit,
    onDeleteCustom: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        // 弹窗统一走 MODAL_SHEET 的高可读托底（零折射 + 厚托底），与底部面板同源。
        containerColor = liquidModalSheetContainerColor(),
        shape = RoundedCornerShape(28.dp),
        dismissButton = if (block.isCustom) {
            {
                Row {
                    TextButton(onClick = onDeleteCustom) {
                        Text("删除", color = ErrorRed)
                    }
                    TextButton(onClick = onEditCustom) {
                        Text("编辑")
                    }
                }
            }
        } else {
            null
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("知道了") }
        },
        title = {
            Text(
                text = if (block.isExam) "【考试】${block.title}" else block.title
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                if (block.isExam) {
                    if (block.examDate.isNotBlank()) {
                        DetailRow(label = "日期", value = block.examDate)
                    }
                    DetailRow(
                        label = "时间",
                        value = block.examClockRange.ifBlank {
                            "第 ${block.startPeriod}-${block.endPeriod} 节"
                        }
                    )
                    if (block.campus.isNotBlank() || block.room.isNotBlank()) {
                        DetailRow(
                            label = "考场",
                            value = listOf(block.campus, block.room)
                                .filter { it.isNotBlank() }
                                .joinToString(" ")
                        )
                    }
                    if (block.examType.isNotBlank()) {
                        DetailRow(label = "类型", value = block.examType)
                    }
                    if (block.seatNo.isNotBlank()) {
                        DetailRow(label = "座位", value = block.seatNo)
                    }
                    if (block.note.isNotBlank()) {
                        DetailRow(label = "备注", value = block.note)
                    }
                    DetailRow(
                        label = "来源",
                        value = if (block.isCustom) "自定义考试（教务同步不覆盖）" else "教务系统"
                    )
                } else {
                    DetailRow(
                        label = "时间",
                        value = buildString {
                            append("第 ${block.startPeriod}-${block.endPeriod} 节")
                            val start = ClassTimes.startTime(block.startPeriod)
                            val end = ClassTimes.endTime(block.endPeriod)
                            if (start != null && end != null) {
                                append(" · ").append(start).append("-").append(end)
                            }
                        }
                    )
                    if (block.campus.isNotBlank() || block.room.isNotBlank()) {
                        DetailRow(
                            label = "地点",
                            value = listOf(block.campus, block.room)
                                .filter { it.isNotBlank() }
                                .joinToString(" ")
                        )
                    }
                    if (block.teacher.isNotBlank()) {
                        DetailRow(label = "教师", value = block.teacher)
                    }
                    DetailRow(
                        label = "周次",
                        value = block.weeksSpec.ifBlank {
                            if (block.weeks.isEmpty()) {
                                "每周"
                            } else {
                                "第 ${block.weeks.sorted().joinToString(",")} 周"
                            }
                        }
                    )
                    if (block.adjustedDetail.isNotBlank()) {
                        DetailRow(label = "调休", value = block.adjustedDetail)
                    }
                    if (block.isCustom) {
                        DetailRow(label = "来源", value = "自定义课程（教务同步不覆盖）")
                    }
                }
            }
        }
    )
}

@Composable
private fun DetailRow(label: String, value: String) {
    Row {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(42.dp)
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

private fun CourseEntity.toBlock(
    overrideDayOfWeek: Int = dayOfWeek,
    adjustedTag: String = "",
    adjustedDetail: String = "",
    palette: List<Color>
): CourseBlock {
    val color = palette[((colorSeed % palette.size) + palette.size) % palette.size]
    val weeks = weeksCsv.split(",").mapNotNull { it.trim().toIntOrNull() }.toSet()
    val start = startPeriod.takeIf { it > 0 } ?: (startSlot * 2 + 1)
    val end = endPeriod.takeIf { it >= start } ?: ((startSlot + slotSpan) * 2)
    return CourseBlock(
        dayOfWeek = overrideDayOfWeek,
        startPeriod = start,
        endPeriod = end,
        title = title,
        room = room,
        campus = campus,
        teacher = teacher,
        color = color,
        weeks = weeks,
        weeksSpec = weeksSpec,
        isCustom = isCustom,
        isExam = false,
        courseId = id,
        adjustedTag = adjustedTag,
        adjustedDetail = adjustedDetail
    )
}

private fun ExamEntity.toScheduleBlockOrNull(weekStart: LocalDate): CourseBlock? {
    val (dayOfWeek, startPeriod, endPeriod) =
        ScheduleExamFusion.examSlotInWeek(this, weekStart) ?: return null
    val clockRange = when {
        startClock.isNotBlank() && endClock.isNotBlank() -> "$startClock-$endClock"
        startClock.isNotBlank() -> startClock
        else -> ""
    }
    return CourseBlock(
        dayOfWeek = dayOfWeek,
        startPeriod = startPeriod,
        endPeriod = endPeriod,
        title = courseName,
        room = location,
        campus = campus,
        color = ExamHighlightColor,
        isCustom = isCustom,
        isExam = true,
        examKey = key,
        examDate = examDate,
        examClockRange = clockRange,
        examType = examType.ifBlank { examName },
        seatNo = seatNo,
        note = note
    )
}
