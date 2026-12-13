package com.ecut.campuspocket.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ecut.campuspocket.data.ClassTimes
import com.ecut.campuspocket.data.schedule.ScheduleAdjustmentType
import com.ecut.campuspocket.data.schedule.ScheduleDayAdjustment
import com.ecut.campuspocket.ui.liquid.liquidPressFeedback
import com.ecut.campuspocket.ui.theme.CourseAmber
import com.ecut.campuspocket.ui.theme.TealPrimary
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime

data class CourseBlock(
    val dayOfWeek: Int,          // 0 = 周一
    val startPeriod: Int,        // 1 = 第 1 节
    val endPeriod: Int,
    val title: String,
    val room: String,
    val campus: String = "",
    val teacher: String = "",
    val color: Color,
    /** 空集合表示每周都显示（示例数据）。 */
    val weeks: Set<Int> = emptySet(),
    /** 原始周次文本，例如 4-9周。 */
    val weeksSpec: String = "",
    val isCustom: Boolean = false,
    val isExam: Boolean = false,
    val courseId: Long? = null,
    val examKey: String? = null,
    val examDate: String = "",
    val examClockRange: String = "",
    val examType: String = "",
    val seatNo: String = "",
    val note: String = "",
    val adjustedTag: String = "",
    val adjustedDetail: String = ""
)

private val dayNames = listOf("一", "二", "三", "四", "五", "六", "日")

/**
 * v5 T2 极简液态玻璃课表网格。
 *
 * ## 视觉
 *
 * - **没有一条纵横网格线**：空槽位完全透明，课表悬浮在干净通透的背景上；
 * - 第 4/5 节之间、第 8/9 节之间各插入一条极轻的半透 `午休` / `晚休` 分隔胶囊，
 *   所有纵向坐标（时间轴、课程卡片、分隔胶囊、当前时间短线）统一由
 *   [ScheduleGridGeometry] 计算，跨分隔区的课程块会完整包含分隔槽位高度，
 *   因此不会错位、不会压住胶囊；
 * - 课程卡片是低饱和半透色块，**没有整圈白框**，只在顶部画一条 `0.75dp` 微光边，
 *   卡片之间保留 2–3dp 呼吸间距；文字层级：课程名加粗（最多 3 行）→ `@地点`
 *   次级色 → 教师名底部弱化。
 *
 * ## 性能红线
 *
 * 本文件**绝不**使用 `hazeEffect` / `Modifier.blur` / `RuntimeShader` / `Modifier.shadow`：
 * - 卡片本体填充 + 顶部微光边合并进一次 [drawWithCache]，Brush 只在尺寸 / 颜色变化时
 *   构建，滚动 / 按压期间 0 次重建、0 次每帧分配；
 * - 按压反馈只写 `graphicsLayer` 与绘制阶段，触摸不触发重组；
 * - 背景 / 时间轴 / 当前时间短线都是纯 [Canvas] 绘制，没有离屏图层。
 *
 * @param nowTime 当前时间（由页面每 30s 刷新一次下发），用于高亮当前节次。
 */
@Composable
fun ScheduleGrid(
    blocks: List<CourseBlock>,
    modifier: Modifier = Modifier,
    periodCount: Int = ClassTimes.regularPeriods,
    rowHeight: Dp = 56.dp,
    headerHeight: Dp = 58.dp,
    weekStart: LocalDate = LocalDate.now().minusDays((LocalDate.now().dayOfWeek.value - 1).toLong()),
    highlightToday: Boolean = true,
    showCampus: Boolean = true,
    dayAdjustments: Map<Int, ScheduleDayAdjustment> = emptyMap(),
    nowTime: LocalTime = LocalTime.now(),
    onBlockClick: (CourseBlock) -> Unit = {}
) {
    val labelWidth = 40.dp
    val darkTheme = isGlassDark()
    val primary = MaterialTheme.colorScheme.primary
    val onSurface = MaterialTheme.colorScheme.onSurface
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant
    val todayIndex = if (highlightToday) LocalDate.now().dayOfWeek.value - 1 else -1
    val monday = weekStart
    val nowPosition = if (highlightToday) currentPeriodPosition(nowTime) else null
    val currentPeriod = nowPosition?.first?.plus(1)
    val gridHeight = remember(periodCount, rowHeight) {
        ScheduleGridGeometry.contentHeight(periodCount, rowHeight)
    }
    // 午休 / 晚休胶囊只在对应槽位真正存在时渲染。
    val breakCapsules = remember(periodCount) {
        buildList {
            if (periodCount > ScheduleGridGeometry.LunchBreakAfterPeriod) {
                add("午休" to ScheduleGridGeometry.LunchBreakAfterPeriod)
            }
            if (periodCount > ScheduleGridGeometry.DinnerBreakAfterPeriod) {
                add("晚休" to ScheduleGridGeometry.DinnerBreakAfterPeriod)
            }
        }
    }
    val cardShape = remember { RoundedCornerShape(12.dp) }
    val capsuleShape = remember { RoundedCornerShape(50) }
    // 胶囊底色是一次性构建的极轻横向渐变，两个胶囊共用，滚动 / 切周 0 次重建。
    val capsuleBrush = remember(primary) {
        Brush.horizontalGradient(
            colors = listOf(
                primary.copy(alpha = 0f),
                primary.copy(alpha = 0.10f),
                primary.copy(alpha = 0f)
            )
        )
    }
    val restLabelTop = remember(periodCount, rowHeight) {
        ScheduleGridGeometry.periodTop(
            period = minOf(3, periodCount),
            rowHeight = rowHeight,
            periodCount = periodCount
        )
    }

    Column(modifier = modifier.fillMaxWidth()) {
        // ===== 星期 / 日期表头（无边框，纯文字 + 今日色块）=====
        Row(
            Modifier
                .fillMaxWidth()
                .height(headerHeight)
        ) {
            Box(
                Modifier
                    .width(labelWidth)
                    .fillMaxHeight(),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "${monday.monthValue}月",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Medium,
                    color = onSurfaceVariant.copy(alpha = 0.72f)
                )
            }
            dayNames.forEachIndexed { index, name ->
                val date = monday.plusDays(index.toLong())
                val isToday = index == todayIndex
                val adj = dayAdjustments[index]
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = name,
                            fontSize = 11.sp,
                            fontWeight = if (isToday) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (isToday) primary else onSurfaceVariant
                        )
                        if (adj != null) {
                            val badgeColor = if (adj.type == ScheduleAdjustmentType.SWAP) TealPrimary else CourseAmber
                            Box(
                                modifier = Modifier
                                    .padding(start = 2.dp)
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(badgeColor.copy(alpha = 0.16f))
                                    .padding(horizontal = 3.dp)
                            ) {
                                Text(
                                    text = if (adj.type == ScheduleAdjustmentType.SWAP) "调" else "休",
                                    fontSize = 8.sp,
                                    lineHeight = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = badgeColor
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(2.dp))
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(RoundedCornerShape(9.dp))
                            .background(if (isToday) primary else Color.Transparent),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "${date.dayOfMonth}",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            textAlign = TextAlign.Center,
                            color = if (isToday) MaterialTheme.colorScheme.onPrimary else onSurface
                        )
                    }
                }
            }
        }

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .height(gridHeight)
        ) {
            val cellWidth = (maxWidth - labelWidth) / 7

            // ===== 背景：完全没有网格线，只保留「今日列」与「放假停课列」的极淡色块 =====
            Canvas(Modifier.fillMaxSize()) {
                val labelPx = labelWidth.toPx()
                val cellPx = cellWidth.toPx()
                dayAdjustments.forEach { (col, adj) ->
                    if (col in 0..6 && adj.type == ScheduleAdjustmentType.REST) {
                        drawRoundRect(
                            color = CourseAmber.copy(alpha = 0.06f),
                            topLeft = Offset(labelPx + cellPx * col, 0f),
                            size = Size(cellPx, size.height),
                            cornerRadius = CornerRadius(10.dp.toPx(), 10.dp.toPx())
                        )
                    }
                }
                if (todayIndex in 0..6) {
                    drawRoundRect(
                        color = primary.copy(alpha = 0.035f),
                        topLeft = Offset(labelPx + cellPx * todayIndex, 0f),
                        size = Size(cellPx, size.height),
                        cornerRadius = CornerRadius(12.dp.toPx(), 12.dp.toPx())
                    )
                }
            }

            // ===== 左侧节次轴：跨分隔槽位精确定位；当前节次数字 / 时间用主色高亮 =====
            Box(
                Modifier
                    .width(labelWidth)
                    .height(gridHeight)
            ) {
                for (period in 1..periodCount) {
                    val isCurrent = currentPeriod == period
                    val periodTop = ScheduleGridGeometry.periodTop(period, rowHeight, periodCount)
                    val start = ClassTimes.startTime(period)
                    val end = ClassTimes.endTime(period)
                    Box(
                        Modifier
                            .offset(y = periodTop)
                            .width(labelWidth)
                            .height(rowHeight),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = "$period",
                                fontSize = if (isCurrent) 13.sp else 12.sp,
                                fontWeight = FontWeight.Bold,
                                // 提亮主数字对比度：不再用半透明的 onSurfaceVariant 灰。
                                color = if (isCurrent) primary else onSurface.copy(alpha = 0.86f)
                            )
                            if (start != null && end != null) {
                                Text(
                                    text = start,
                                    fontSize = 8.sp,
                                    lineHeight = 10.sp,
                                    fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (isCurrent) primary.copy(alpha = 0.92f) else onSurfaceVariant.copy(alpha = 0.72f)
                                )
                                Text(
                                    text = end,
                                    fontSize = 8.sp,
                                    lineHeight = 10.sp,
                                    color = if (isCurrent) primary.copy(alpha = 0.72f) else onSurfaceVariant.copy(alpha = 0.55f)
                                )
                            } else {
                                Text(
                                    text = "夜间",
                                    fontSize = 8.sp,
                                    lineHeight = 10.sp,
                                    color = if (isCurrent) primary.copy(alpha = 0.72f) else onSurfaceVariant.copy(alpha = 0.55f)
                                )
                            }
                        }
                    }
                }
            }

            // ===== 午休 / 晚休分隔胶囊：极轻半透横向渐变，不遮挡任何课程卡片 =====
            breakCapsules.forEach { (label, afterPeriod) ->
                Box(
                    modifier = Modifier
                        .offset(
                            x = labelWidth + 4.dp,
                            y = ScheduleGridGeometry.breakCapsuleTop(afterPeriod, rowHeight, periodCount)
                        )
                        .width(maxWidth - labelWidth - 8.dp)
                        .height(ScheduleGridGeometry.BreakCapsuleHeight)
                        .clip(capsuleShape)
                        .background(capsuleBrush, capsuleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = label,
                        fontSize = 8.5.sp,
                        lineHeight = 9.5.sp,
                        fontWeight = FontWeight.Medium,
                        letterSpacing = 2.sp,
                        color = onSurfaceVariant.copy(alpha = 0.58f)
                    )
                }
            }

            // ===== 当前时间提示：只在「今日」那一列画一条 1.5dp 柔和微光短线 =====
            // 不再有刺眼的通栏大红时间线；当前节次的强调交给左侧时间轴。
            if (nowPosition != null && todayIndex in 0..6) {
                val (periodIndex, fraction) = nowPosition
                Canvas(Modifier.fillMaxSize()) {
                    val periodTopPx = ScheduleGridGeometry
                        .periodTop(periodIndex + 1, rowHeight, periodCount)
                        .toPx()
                    val y = periodTopPx + rowHeight.toPx() * fraction
                    val labelPx = labelWidth.toPx()
                    val cellPx = cellWidth.toPx()
                    val left = labelPx + cellPx * todayIndex + 8.dp.toPx()
                    val right = labelPx + cellPx * (todayIndex + 1) - 8.dp.toPx()
                    if (right > left) {
                        // 外层更宽、更低透明度的一圈「微光」，内层是 1.5dp 的柔和实线。
                        drawLine(
                            color = primary.copy(alpha = 0.12f),
                            start = Offset(left, y),
                            end = Offset(right, y),
                            strokeWidth = 5.dp.toPx(),
                            cap = StrokeCap.Round
                        )
                        drawLine(
                            color = primary.copy(alpha = 0.52f),
                            start = Offset(left, y),
                            end = Offset(right, y),
                            strokeWidth = 1.5.dp.toPx(),
                            cap = StrokeCap.Round
                        )
                    }
                }
            }

            // ===== 课程与考试块：先画普通课程，再画考试块，确保考试卡片永不被普通课遮挡 =====
            val orderedBlocks = blocks.sortedBy { if (it.isExam) 1 else 0 }
            orderedBlocks.forEach { block ->
                val startPeriod = block.startPeriod.coerceIn(1, periodCount)
                val endPeriod = block.endPeriod.coerceIn(startPeriod, periodCount)
                val span = endPeriod - startPeriod + 1
                val shortCampus = block.campus
                    .removeSuffix("校园")
                    .removeSuffix("校区")
                    .ifBlank { block.campus }
                val place = buildString {
                    if (showCampus && shortCampus.isNotBlank()) {
                        append("@")
                        append(shortCampus)
                        if (block.room.isNotBlank()) append(" ")
                    }
                    append(block.room)
                }
                val cardHeight = ScheduleGridGeometry.blockHeight(
                    startPeriod = startPeriod,
                    endPeriod = endPeriod,
                    rowHeight = rowHeight,
                    periodCount = periodCount
                )
                val showPlace = place.isNotBlank() && cardHeight >= 36.dp
                // 教师名置于卡片底部：空间不足时直接不渲染，绝不把教室 / 时间挤掉。
                val showTeacher = !block.isExam &&
                    block.teacher.isNotBlank() &&
                    cardHeight >= 92.dp
                val titleLines = when {
                    block.isExam && span >= 2 -> 3
                    span >= 3 -> 3
                    span == 2 -> 2
                    else -> 1
                }
                val foreground = if (block.isExam) Color.White else CoursePalette.foregroundFor(darkTheme)
                val secondary = if (block.isExam) {
                    Color.White.copy(alpha = 0.92f)
                } else {
                    CoursePalette.secondaryForegroundFor(darkTheme)
                }
                val tertiary = if (block.isExam) {
                    Color.White.copy(alpha = 0.80f)
                } else {
                    CoursePalette.tertiaryForegroundFor(darkTheme)
                }
                val fillTop = CoursePalette.fillTopFor(block.color, darkTheme)
                val fillBottom = CoursePalette.fillBottomFor(block.color, darkTheme)
                val topEdge = CoursePalette.topEdgeColor(darkTheme)
                val cardPadding = if (span >= 2) 5.dp else 4.dp

                Box(
                    modifier = Modifier
                        .offset(
                            x = labelWidth + cellWidth * block.dayOfWeek + ScheduleGridGeometry.CardHorizontalInset,
                            y = ScheduleGridGeometry.blockTop(startPeriod, rowHeight, periodCount)
                        )
                        .width(cellWidth - ScheduleGridGeometry.CardHorizontalInset * 2f)
                        .height(cardHeight)
                        // 悬浮课表卡片：取消滚动误触，按压只有弹簧缩放，无 ripple / 无图层特效。
                        .liquidPressFeedback(
                            pressedScale = 1.015f,
                            cancelOnDrag = true,
                            glowColor = Color.White.copy(alpha = 0.16f),
                            onClick = { onBlockClick(block) }
                        )
                        .clip(cardShape)
                        // 红线：卡片填充 + 顶部 0.75dp 微光边合并进一次 drawWithCache。
                        // 没有整圈白框、没有 shadow / blur / haze / RuntimeShader。
                        .drawWithCache {
                            val cornerPx = 12.dp.toPx()
                            val strokePx = 0.75.dp.toPx()
                            val fill = Brush.verticalGradient(listOf(fillTop, fillBottom))
                            val edge = Brush.horizontalGradient(
                                colors = listOf(Color.Transparent, topEdge, Color.Transparent),
                                startX = 0f,
                                endX = size.width
                            )
                            // 顶部光边两端收在圆角以内，不会在圆角处「出头」。
                            val edgeInset = cornerPx * 0.6f
                            onDrawWithContent {
                                drawRect(brush = fill)
                                drawContent()
                                drawLine(
                                    brush = edge,
                                    start = Offset(edgeInset, strokePx / 2f),
                                    end = Offset(size.width - edgeInset, strokePx / 2f),
                                    strokeWidth = strokePx,
                                    cap = StrokeCap.Round
                                )
                            }
                        }
                        .padding(horizontal = cardPadding, vertical = 3.dp)
                ) {
                    Column(Modifier.fillMaxSize()) {
                        if (block.isExam) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(Color.White.copy(alpha = 0.92f))
                                    .padding(horizontal = 3.dp, vertical = 0.5.dp)
                            ) {
                                Text(
                                    text = if (block.isCustom) "考·自" else "考试",
                                    fontSize = 8.sp,
                                    lineHeight = 9.5.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = block.color
                                )
                            }
                            Spacer(Modifier.height(1.dp))
                        } else if (block.adjustedTag.isNotBlank() || block.isCustom) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(foreground.copy(alpha = 0.16f))
                                    .padding(horizontal = 3.dp, vertical = 0.5.dp)
                            ) {
                                Text(
                                    text = block.adjustedTag.ifBlank { "自定义" },
                                    fontSize = 7.5.sp,
                                    lineHeight = 9.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = foreground
                                )
                            }
                            Spacer(Modifier.height(1.dp))
                        }
                        Text(
                            text = block.title,
                            fontSize = 11.5.sp,
                            lineHeight = 13.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = foreground,
                            maxLines = titleLines,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (block.isExam && block.examClockRange.isNotBlank()) {
                            Text(
                                text = block.examClockRange,
                                fontSize = 8.5.sp,
                                lineHeight = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = secondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (showPlace) {
                            Text(
                                // `@` 归属于地点：视觉上比课程名小一档、颜色弱一档。
                                text = place,
                                fontSize = 9.sp,
                                lineHeight = 10.5.sp,
                                fontWeight = FontWeight.Medium,
                                color = secondary,
                                maxLines = if (cardHeight >= 84.dp) 2 else 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (showTeacher) {
                            Spacer(Modifier.weight(1f))
                            Text(
                                text = block.teacher,
                                fontSize = 8.5.sp,
                                lineHeight = 10.sp,
                                color = tertiary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            // ===== 放假停课列在无卡片时显示清爽的「放假停课」标签 =====
            dayAdjustments.forEach { (col, adj) ->
                if (col in 0..6 && adj.type == ScheduleAdjustmentType.REST && blocks.none { it.dayOfWeek == col }) {
                    Box(
                        modifier = Modifier
                            .offset(
                                x = labelWidth + cellWidth * col + 3.dp,
                                y = restLabelTop
                            )
                            .width(cellWidth - 6.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(CourseAmber.copy(alpha = 0.14f))
                            .padding(horizontal = 3.dp, vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = adj.label.ifBlank { "放假停课" },
                            fontSize = 9.5.sp,
                            lineHeight = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = CourseAmber,
                            textAlign = TextAlign.Center,
                            maxLines = 4,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

/** 返回 (第几节的下标 0..9, 该节内进度 0..1)；不在上课时间返回 null。 */
private fun currentPeriodPosition(now: LocalTime): Pair<Int, Float>? {
    ClassTimes.periods.forEachIndexed { index, (startText, endText) ->
        val start = runCatching { LocalTime.parse(startText) }.getOrNull()
            ?: return@forEachIndexed
        val end = runCatching { LocalTime.parse(endText) }.getOrNull()
            ?: return@forEachIndexed
        if (now >= start && now <= end) {
            val total = Duration.between(start, end).seconds.toFloat().coerceAtLeast(1f)
            val elapsed = Duration.between(start, now).seconds.toFloat()
            return index to (elapsed / total).coerceIn(0f, 1f)
        }
    }
    return null
}
