package com.ecut.campuspocket.ui.screens

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.DirectionsRun
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ecut.campuspocket.data.running.CampusRunCalculator
import com.ecut.campuspocket.data.running.CampusRunRecord
import com.ecut.campuspocket.data.running.CampusRunRepository
import com.ecut.campuspocket.data.running.CampusRunSchoolRule
import com.ecut.campuspocket.data.running.CampusRunSource
import com.ecut.campuspocket.data.running.CampusRunStats
import com.ecut.campuspocket.service.ShandongRunAccessibilityService
import com.ecut.campuspocket.ui.components.AppCard
import com.ecut.campuspocket.ui.components.IconBadge
import com.ecut.campuspocket.ui.components.SectionHeader
import com.ecut.campuspocket.ui.components.StatusDot
import com.ecut.campuspocket.ui.components.ThinDivider
import com.ecut.campuspocket.ui.components.glassBorderBrush
import com.ecut.campuspocket.ui.theme.CourseRose
import com.ecut.campuspocket.ui.theme.CourseTeal
import com.ecut.campuspocket.ui.theme.ErrorRed
import com.ecut.campuspocket.ui.theme.TealPrimary
import com.ecut.campuspocket.ui.theme.WarningAmber
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * 首页「校园跑进度」紧凑卡（液态玻璃）。
 *
 * 只做三件事：进度概览（次数 / 里程 / 距截止）、每周要求、一键 +1 打卡。
 * 点击卡片空白处进详情页；`+1` 是独立子按钮，不会误触成跳转。
 *
 * 注意：本卡**不提供**任何自动打卡 / 代跑入口，`+1` 只是本地记一笔你自己跑过的量。
 */
@Composable
fun CampusRunHomeCard(
    stats: CampusRunStats,
    targetCount: Int,
    targetDistanceKm: Double,
    modifier: Modifier = Modifier,
    onOpenDetail: () -> Unit,
    onQuickAdd: () -> Unit
) {
    val accent = MaterialTheme.colorScheme.primary
    AppCard(modifier = modifier, onClick = onOpenDetail) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconBadge(
                    icon = Icons.AutoMirrored.Outlined.DirectionsRun,
                    color = CourseRose,
                    size = 34.dp
                )
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "校园跑进度",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = campusRunDeadlineHint(stats),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (stats.isOverdue) {
                            ErrorRed
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                CampusRunQuickAddButton(onClick = onQuickAdd)
            }

            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                CampusRunMetricTile(
                    value = "${stats.completedCount}",
                    label = "已完成 / 目标 $targetCount 次",
                    accent = accent,
                    modifier = Modifier.weight(1f)
                )
                CampusRunMetricTile(
                    value = "${stats.remainingCount}",
                    label = "还差次数",
                    accent = if (stats.remainingCount == 0) TealPrimary else CourseRose,
                    modifier = Modifier.weight(1f)
                )
                CampusRunMetricTile(
                    value = if (stats.daysUntilDeadline >= 0) {
                        "${stats.daysUntilDeadline} 天"
                    } else {
                        "已过期"
                    },
                    label = "距截止",
                    accent = if (stats.isOverdue) ErrorRed else WarningAmber,
                    modifier = Modifier.weight(1f)
                )
            }

            Spacer(Modifier.height(10.dp))
            LinearProgressIndicator(
                progress = { stats.progressFraction },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(5.dp)
                    .clip(RoundedCornerShape(3.dp))
            )
            Spacer(Modifier.height(5.dp))
            Text(
                text = if (targetDistanceKm > 0.0) {
                    "里程 ${CampusRunRepository.formatDistance(stats.completedDistanceKm)} / " +
                        "${CampusRunRepository.formatDistance(targetDistanceKm)} km"
                } else {
                    "有效里程 ${CampusRunRepository.formatDistance(stats.completedDistanceKm)} km"
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                StatusDot(
                    color = when {
                        stats.isGoalReached -> TealPrimary
                        stats.isOverdue -> ErrorRed
                        else -> MaterialTheme.colorScheme.primary
                    },
                    size = 5.dp
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = campusRunWeeklyHint(stats),
                    style = MaterialTheme.typography.labelSmall,
                    color = when {
                        stats.isGoalReached -> TealPrimary
                        stats.isOverdue -> ErrorRed
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/** 首页卡片 +1 小按钮：按压微缩、无矩形水波纹，与卡片玻璃质感一致。 */
@Composable
private fun CampusRunQuickAddButton(onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (pressed) 0.94f else 1f,
        animationSpec = androidx.compose.animation.core.spring(
            dampingRatio = 0.62f,
            stiffness = 720f
        ),
        label = "campusRunQuickAddScale"
    )
    val shape = RoundedCornerShape(12.dp)
    Row(
        modifier = Modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f), shape)
            .border(1.dp, glassBorderBrush(), shape)
            .clip(shape)
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = onClick
            )
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = Icons.Outlined.Add,
            contentDescription = "记录一次打卡",
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(14.dp)
        )
        Spacer(Modifier.width(3.dp))
        Text(
            text = "+1",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary
        )
    }
}

@Composable
private fun CampusRunMetricTile(
    value: String,
    label: String,
    accent: Color,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(accent.copy(alpha = 0.10f))
            .padding(horizontal = 9.dp, vertical = 8.dp)
    ) {
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = accent,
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

/** 首页卡副标题：截止日 / 已截止 / 已达标。 */
internal fun campusRunDeadlineHint(stats: CampusRunStats): String = when {
    stats.isGoalReached -> "本学期目标已达成"
    stats.isOverdue -> "已过截止日 ${-stats.daysUntilDeadline} 天"
    stats.daysUntilDeadline == 0 -> "今天截止，抓紧补上"
    else -> "距截止还有 ${stats.daysUntilDeadline} 天"
}

/** 首页卡「每周至少需跑 X 次」文案（已达标 / 已截止各有专门措辞）。 */
internal fun campusRunWeeklyHint(stats: CampusRunStats): String = when {
    stats.isGoalReached -> "已达标，保持节奏即可"
    stats.isOverdue -> "已截止：本学期剩余目标未完成"
    stats.remainingCount == 0 -> "次数已满，里程还差 " +
        "${CampusRunRepository.formatDistance(stats.remainingDistanceKm)} km"
    else -> "每周至少需跑 ${stats.requiredRunsPerWeek} 次"
}

// =============================================================================================
// 管理页
// =============================================================================================

private val campusRunDateFormat = DateTimeFormatter.ofPattern("M月d日 EEE", Locale.CHINA)

/**
 * 校园跑进度详情 / 配置页。
 *
 * 能力边界（页面内也明示）：
 * - 只维护**本机**记录：+1 打卡、按日期补录、删除误录、新学期重置、目标配置；
 * - 只读数据源状态如实展示，闪动校园协议接入后自动变为「只读同步可用」；
 * - 没有任何自动打卡 / 代跑 / 提交成绩的能力，也不会写第三方服务器。
 */
@Composable
fun CampusRunScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: CampusRunViewModel = viewModel(factory = CampusRunViewModel.Factory)
) {
    val context = LocalContext.current
    val state by viewModel.state.collectAsStateWithLifecycle()
    val today = LocalDate.now()
    val stats = remember(state, today) { viewModel.statsOf(state, today) }
    val inSemesterRecords = remember(state, today) {
        val semester = CampusRunCalculator.semesterWindowOf(state.goal.semesterKey, today)
        val key = CampusRunCalculator.normalizeSemesterKey(state.goal.semesterKey, today)
        state.records.filter { CampusRunCalculator.belongsToSemester(it, key, semester) }
    }

    var a11yEnabled by remember {
        mutableStateOf(ShandongRunAccessibilityService.isServiceEnabled(context))
    }
    var shandongInstalled by remember {
        mutableStateOf(ShandongRunAccessibilityService.isShandongAppInstalled(context))
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        a11yEnabled = ShandongRunAccessibilityService.isServiceEnabled(context)
        shandongInstalled = ShandongRunAccessibilityService.isShandongAppInstalled(context)
    }

    var showGoalEditor by rememberSaveable { mutableStateOf(false) }
    var showAddRecord by rememberSaveable { mutableStateOf(false) }
    var showResetConfirm by rememberSaveable { mutableStateOf(false) }
    var deletingId by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 8.dp, end = 12.dp, top = 8.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clickable(onClick = onBack),
                contentAlignment = Alignment.Center
            ) {
                Text("‹", fontSize = 28.sp, color = MaterialTheme.colorScheme.onSurface)
            }
            Spacer(Modifier.width(4.dp))
            Column(Modifier.weight(1f)) {
                Text("校园跑", style = MaterialTheme.typography.titleLarge)
                Text(
                    text = "本地进度跟踪 · 不含自动打卡",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (state.syncing) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
            }
        }

        if (state.message != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = state.message.orEmpty(),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f)
                )
                TextButton(
                    onClick = { viewModel.clearMessage() },
                    contentPadding = PaddingValues(horizontal = 6.dp)
                ) { Text("知道了") }
            }
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(top = 8.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // ── 进度总览 ──
            AppCard {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconBadge(
                            icon = Icons.AutoMirrored.Outlined.DirectionsRun,
                            color = CourseRose,
                            size = 38.dp
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = "本学期进度",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "${state.goal.semesterKey} · 截止 ${state.goal.deadlineDate}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        TextButton(
                            onClick = { showGoalEditor = true },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Edit,
                                contentDescription = null,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = "目标",
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        CampusRunMetricTile(
                            value = "${stats.completedCount} / ${state.goal.targetCount}",
                            label = "完成次数",
                            accent = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.weight(1f)
                        )
                        CampusRunMetricTile(
                            value = CampusRunRepository.formatDistance(stats.completedDistanceKm),
                            label = "累计里程 km",
                            accent = CourseTeal,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        CampusRunMetricTile(
                            value = "${stats.remainingCount}",
                            label = "剩余次数",
                            accent = if (stats.remainingCount == 0) TealPrimary else CourseRose,
                            modifier = Modifier.weight(1f)
                        )
                        CampusRunMetricTile(
                            value = if (stats.isOverdue) "已截止" else "${stats.daysUntilDeadline} 天",
                            label = "距截止",
                            accent = if (stats.isOverdue) ErrorRed else WarningAmber,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    LinearProgressIndicator(
                        progress = { stats.progressFraction },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(3.dp))
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = campusRunWeeklyHint(stats),
                        style = MaterialTheme.typography.bodySmall,
                        color = when {
                            stats.isGoalReached -> TealPrimary
                            stats.isOverdue -> ErrorRed
                            else -> MaterialTheme.colorScheme.onSurface
                        }
                    )
                    if (stats.remainingDistanceKm > 0.0) {
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = "里程还差 " +
                                "${CampusRunRepository.formatDistance(stats.remainingDistanceKm)} km" +
                                "（目标 ${CampusRunRepository.formatDistance(state.goal.targetDistanceKm)} km）",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // ── 打卡 / 补录 / 重置 ──
            AppCard {
                Column {
                    Text("记录打卡", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = "默认单次 ${CampusRunRepository.formatDistance(state.goal.defaultSingleDistanceKm)} km；仅保存在本机，不向任何第三方提交。",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(
                            onClick = { viewModel.addManualRun() },
                            modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Add,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = "今日 +1",
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Button(
                            onClick = { showAddRecord = true },
                            modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
                        ) {
                            Text(
                                text = "手动补录",
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    TextButton(
                        onClick = { showResetConfirm = true },
                        contentPadding = PaddingValues(horizontal = 0.dp)
                    ) {
                        Text("一键新学期重置", color = WarningAmber)
                    }
                }
            }

            // ── 学校跑步规则（从闪动校园规则页自动同步） ──
            state.schoolRule?.let { rule ->
                CampusRunSchoolRuleCard(rule = rule)
            }

            // ── 数据源状态 ──
            AppCard {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "数据源",
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.weight(1f)
                        )
                        Box(
                            modifier = Modifier
                                .background(
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.10f),
                                    RoundedCornerShape(8.dp)
                                )
                                .padding(horizontal = 8.dp, vertical = 3.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                StatusDot(
                                    color = if (state.remoteSourceName != null) {
                                        TealPrimary
                                    } else {
                                        MaterialTheme.colorScheme.primary
                                    },
                                    size = 5.dp
                                )
                                Spacer(Modifier.width(5.dp))
                                Text(
                                    text = "只读",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    CampusRunSourceRow(
                        title = "本地手动记录",
                        subtitle = "本机打卡与补录 · ${state.records.size} 条",
                        active = true
                    )
                    Spacer(Modifier.height(8.dp))
                    ThinDivider()
                    Spacer(Modifier.height(8.dp))
                    CampusRunSourceRow(
                        title = "闪动校园（无障碍自动同步）",
                        subtitle = if (a11yEnabled) {
                            "后台已就绪 · 以后打开闪动校园跑步页即自动静默同步，无需切回操作"
                        } else {
                            "未开启 · 授权后每次打开闪动校园跑步页自动后台抄录次数与里程"
                        },
                        active = a11yEnabled
                    )
                    if (state.syncedSummary != null) {
                        val s = state.syncedSummary!!
                        val parts = buildList {
                            s.completedCount?.let { add("$it 次") }
                            s.completedDistanceKm?.let { add("${CampusRunRepository.formatDistance(it)} km") }
                        }
                        if (parts.isNotEmpty()) {
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = "已读取总览快照：${parts.joinToString(" · ")}",
                                style = MaterialTheme.typography.labelSmall,
                                color = TealPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    if (state.lastSyncedAt > 0L) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "上次自动同步：${formatCampusRunTimestamp(state.lastSyncedAt)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(
                            onClick = {
                                ShandongRunAccessibilityService.openAccessibilitySettings(context)
                            },
                            modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp)
                        ) {
                            Text(
                                text = if (a11yEnabled) "管理无障碍" else "开启无障碍",
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Button(
                            onClick = {
                                if (!ShandongRunAccessibilityService.launchShandongApp(context)) {
                                    Toast.makeText(
                                        context,
                                        "本机尚未安装闪动校园（com.huachenjie.shandong_school）",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                            },
                            modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp)
                        ) {
                            Text(
                                text = if (shandongInstalled) "打开闪动校园" else "打开闪动",
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    if (!a11yEnabled) {
                        Spacer(Modifier.height(6.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Android 13+ 若无法勾选无障碍，请先允许受限设置",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(
                                onClick = {
                                    ShandongRunAccessibilityService.openAppDetailsSettings(context)
                                },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                            ) {
                                Text(
                                    text = "应用信息",
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                    }
                    if (state.remoteSourceName != null) {
                        TextButton(
                            onClick = { viewModel.syncFromRemote() },
                            enabled = !state.syncing,
                            contentPadding = PaddingValues(horizontal = 0.dp)
                        ) {
                            Text(if (state.syncing) "同步中…" else "从${state.remoteSourceName}拉取")
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "权限红线：仅监听 com.huachenjie.shandong_school，绝不监听其他应用、不执行自动点击、不做虚拟定位，不上传任何屏幕内容。",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // ── 历史记录 ──
            Column {
                SectionHeader(
                    title = "本学期记录",
                    action = if (inSemesterRecords.isEmpty()) null else "${inSemesterRecords.size} 条"
                )
                Spacer(Modifier.height(10.dp))
                if (inSemesterRecords.isEmpty()) {
                    AppCard {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = "还没有打卡记录",
                                style = MaterialTheme.typography.titleSmall
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = "点上方「今日 +1」或「补录」开始记录本学期进度",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                } else {
                    AppCard(contentPadding = 0.dp) {
                        Column {
                            inSemesterRecords.forEachIndexed { index, record ->
                                CampusRunRecordRow(
                                    record = record,
                                    onDelete = { deletingId = record.id }
                                )
                                if (index != inSemesterRecords.lastIndex) {
                                    ThinDivider(Modifier.padding(start = 16.dp, end = 16.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showGoalEditor) {
        CampusRunGoalDialog(
            initial = state.goal,
            onDismiss = { showGoalEditor = false },
            onSave = { count, distance, deadline, single ->
                viewModel.saveGoal(count, distance, deadline, single)
                showGoalEditor = false
            }
        )
    }

    if (showAddRecord) {
        CampusRunAddRecordDialog(
            defaultDistanceKm = state.goal.defaultSingleDistanceKm,
            onDismiss = { showAddRecord = false },
            onSave = { date, distance, note ->
                viewModel.addManualRun(date = date, distanceKm = distance, note = note)
                showAddRecord = false
            }
        )
    }

    if (showResetConfirm) {
        AlertDialog(
            onDismissRequest = { showResetConfirm = false },
            title = { Text("一键新学期重置") },
            text = {
                Text(
                    "将清空当前学期全部记录，并把目标切到新学期（保留你设置的目标次数、目标里程与单次默认里程）。此操作只影响本机，不会改动任何第三方系统的数据。"
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showResetConfirm = false
                        viewModel.resetSemester()
                    }
                ) { Text("确认重置", color = WarningAmber) }
            },
            dismissButton = {
                TextButton(onClick = { showResetConfirm = false }) { Text("取消") }
            }
        )
    }

    val pendingDelete = deletingId
    if (pendingDelete != null) {
        AlertDialog(
            onDismissRequest = { deletingId = null },
            title = { Text("删除这条记录？") },
            text = { Text("只会从本机删除这条误录，不影响其他记录与目标设置。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.deleteRecord(pendingDelete)
                        deletingId = null
                    }
                ) { Text("删除", color = ErrorRed) }
            },
            dismissButton = {
                TextButton(onClick = { deletingId = null }) { Text("取消") }
            }
        )
    }
}

@Composable
private fun CampusRunSchoolRuleCard(rule: CampusRunSchoolRule) {
    AppCard {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "学校跑步规则",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "已自动同步",
                    style = MaterialTheme.typography.labelSmall,
                    color = TealPrimary,
                    maxLines = 1,
                    softWrap = false
                )
            }
            if (rule.startDate.isNotBlank() && rule.deadlineDate.isNotBlank()) {
                CampusRunRuleItem("本学期日期", "${rule.startDate} ~ ${rule.deadlineDate}")
            }
            if (rule.runTimeWindow.isNotBlank()) {
                CampusRunRuleItem("跑步时段", rule.runTimeWindow)
            }
            if (rule.paceRequirement.isNotBlank()) {
                CampusRunRuleItem("配速要求", rule.paceRequirement)
            }
            if (rule.minSingleDistanceKm != null || rule.maxSingleDistanceKm != null) {
                val rangeText = buildString {
                    rule.minSingleDistanceKm?.let {
                        append("最低 ${CampusRunRepository.formatDistance(it)} km")
                    }
                    rule.maxSingleDistanceKm?.let {
                        if (isNotEmpty()) append(" · ")
                        append("最高 ${CampusRunRepository.formatDistance(it)} km")
                    }
                }
                CampusRunRuleItem("单次达标", rangeText)
            }
            if (rule.dailyLimit != null || rule.weeklyLimit != null) {
                val limitText = buildList {
                    rule.dailyLimit?.let { add("每天 $it 次") }
                    rule.weeklyLimit?.let { add("每周 $it 次") }
                }.joinToString(" · ")
                CampusRunRuleItem("次数上限", limitText)
            }
        }
    }
}

@Composable
private fun CampusRunRuleItem(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            softWrap = false
        )
        Spacer(Modifier.width(12.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
            textAlign = androidx.compose.ui.text.style.TextAlign.End,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun CampusRunSourceRow(title: String, subtitle: String, active: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        StatusDot(
            color = if (active) {
                TealPrimary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
            },
            size = 5.dp
        )
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.titleSmall)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun CampusRunRecordRow(record: CampusRunRecord, onDelete: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = formatCampusRunDate(record.date),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium
                )
                Spacer(Modifier.width(6.dp))
                Box(
                    modifier = Modifier
                        .background(
                            if (record.source == CampusRunSource.REMOTE_SYNC) {
                                TealPrimary.copy(alpha = 0.12f)
                            } else {
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.10f)
                            },
                            RoundedCornerShape(6.dp)
                        )
                        .padding(horizontal = 5.dp, vertical = 1.dp)
                ) {
                    Text(
                        text = if (record.source == CampusRunSource.REMOTE_SYNC) "同步" else "手动",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (record.source == CampusRunSource.REMOTE_SYNC) {
                            TealPrimary
                        } else {
                            MaterialTheme.colorScheme.primary
                        }
                    )
                }
            }
            Text(
                text = buildString {
                    append(CampusRunRepository.formatDistance(record.distanceKm))
                    append(" km")
                    if (record.durationMinutes > 0) {
                        append(" · ${record.durationMinutes} 分钟")
                    }
                    if (record.note.isNotBlank()) {
                        append(" · ${record.note}")
                    }
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(6.dp))
        Box(
            modifier = Modifier
                .size(30.dp)
                .clip(CircleShape)
                .clickable(onClick = onDelete),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Outlined.DeleteOutline,
                contentDescription = "删除这条记录",
                tint = ErrorRed.copy(alpha = 0.8f),
                modifier = Modifier.size(17.dp)
            )
        }
    }
}

@Composable
private fun CampusRunGoalDialog(
    initial: com.ecut.campuspocket.data.running.CampusRunGoal,
    onDismiss: () -> Unit,
    onSave: (count: Int, distanceKm: Double, deadlineDate: String, singleDistanceKm: Double) -> Unit
) {
    var countText by remember { mutableStateOf(initial.targetCount.toString()) }
    var distanceText by remember { mutableStateOf(initial.targetDistanceKm.toString()) }
    var singleText by remember {
        mutableStateOf(CampusRunRepository.formatDistance(initial.defaultSingleDistanceKm))
    }
    var deadlineText by remember { mutableStateOf(initial.deadlineDate) }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("本学期目标") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 480.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "学期 ${initial.semesterKey}（切换学期请用「一键新学期重置」）",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = countText,
                    onValueChange = { value ->
                        countText = value.filter { it.isDigit() }.take(3)
                        error = null
                    },
                    label = { Text("目标次数（0 表示不卡次数）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                )
                OutlinedTextField(
                    value = distanceText,
                    onValueChange = { value ->
                        distanceText = value.filter { it.isDigit() || it == '.' }.take(8)
                        error = null
                    },
                    label = { Text("目标里程 km（0 表示不卡里程）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                )
                OutlinedTextField(
                    value = singleText,
                    onValueChange = { value ->
                        singleText = value.filter { it.isDigit() || it == '.' }.take(8)
                        error = null
                    },
                    label = { Text("单次默认里程 km（+1 打卡用）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                )
                OutlinedTextField(
                    value = deadlineText,
                    onValueChange = { value ->
                        deadlineText = value.take(10)
                        error = null
                    },
                    label = { Text("截止日期（yyyy-MM-dd）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (error != null) {
                    Text(
                        text = error.orEmpty(),
                        style = MaterialTheme.typography.labelSmall,
                        color = ErrorRed
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val deadline = runCatching { LocalDate.parse(deadlineText.trim()) }.getOrNull()
                    if (deadline == null) {
                        error = "截止日期格式应为 yyyy-MM-dd，例如 2027-01-31"
                        return@Button
                    }
                    onSave(
                        countText.toIntOrNull() ?: 0,
                        distanceText.toDoubleOrNull() ?: 0.0,
                        deadline.toString(),
                        singleText.toDoubleOrNull() ?: 0.0
                    )
                }
            ) { Text("保存") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

@Composable
private fun CampusRunAddRecordDialog(
    defaultDistanceKm: Double,
    onDismiss: () -> Unit,
    onSave: (date: String, distanceKm: Double, note: String) -> Unit
) {
    val todayIso = remember { LocalDate.now().toString() }
    var dateText by remember { mutableStateOf(todayIso) }
    var distanceText by remember {
        mutableStateOf(CampusRunRepository.formatDistance(defaultDistanceKm))
    }
    var noteText by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("补录一次跑步") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = dateText,
                    onValueChange = { value ->
                        dateText = value.take(10)
                        error = null
                    },
                    label = { Text("日期（yyyy-MM-dd）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = distanceText,
                    onValueChange = { value ->
                        distanceText = value.filter { it.isDigit() || it == '.' }.take(8)
                        error = null
                    },
                    label = { Text("里程 km") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                )
                OutlinedTextField(
                    value = noteText,
                    onValueChange = { value -> noteText = value.take(40) },
                    label = { Text("备注（可选）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    text = "补录只会写入本机记录，不会提交到闪动校园或学校系统。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (error != null) {
                    Text(
                        text = error.orEmpty(),
                        style = MaterialTheme.typography.labelSmall,
                        color = ErrorRed
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val date = runCatching { LocalDate.parse(dateText.trim()) }.getOrNull()
                    if (date == null) {
                        error = "日期格式应为 yyyy-MM-dd，例如 2026-11-20"
                        return@Button
                    }
                    if (date.isAfter(LocalDate.now())) {
                        error = "不能补录未来的日期"
                        return@Button
                    }
                    onSave(
                        date.toString(),
                        distanceText.toDoubleOrNull() ?: 0.0,
                        noteText.trim()
                    )
                }
            ) { Text("保存") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

private fun formatCampusRunDate(isoDate: String): String {
    val date = runCatching { LocalDate.parse(isoDate) }.getOrNull() ?: return isoDate
    return date.format(campusRunDateFormat)
}

private fun formatCampusRunTimestamp(millis: Long): String = runCatching {
    java.time.Instant.ofEpochMilli(millis)
        .atZone(java.time.ZoneId.systemDefault())
        .format(DateTimeFormatter.ofPattern("M/d HH:mm", Locale.CHINA))
}.getOrDefault("--")
