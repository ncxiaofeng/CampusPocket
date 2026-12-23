package com.ecut.campuspocket.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.ecut.campuspocket.data.calendar.CalendarInsight
import com.ecut.campuspocket.data.calendar.SeasonalTheme
import com.ecut.campuspocket.data.calendar.UpcomingInsight
import com.ecut.campuspocket.ui.liquid.liquidModalSheetContainerColor
import com.ecut.campuspocket.ui.liquid.liquidPressFeedback
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * 首页深度问候卡：农历、节气 / 节日徽标、精炼问候与天气建议。
 *
 * 整卡可点击打开完整弹窗；右上角节日限定胶囊拥有独立点击区域与轻量菜单。
 */
@Composable
fun TodayCalendarGreetingCard(
    insight: CalendarInsight,
    weatherAdvice: List<String>,
    onOpenCalendarInsight: () -> Unit,
    onDisableSeasonalTheme: () -> Unit,
    modifier: Modifier = Modifier
) {
    AppCard(
        modifier = modifier,
        onClick = onOpenCalendarInsight,
        contentPadding = 16.dp
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = insight.lunar.monthDay,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(Modifier.width(8.dp))
                BadgePill(text = insight.badge)
                Spacer(Modifier.weight(1f))
                if (insight.seasonalTheme != SeasonalTheme.NONE) {
                    Spacer(Modifier.width(8.dp))
                    SeasonalThemeCapsule(
                        label = insight.seasonalTheme.capsuleLabel,
                        accent = seasonalAccent(insight.seasonalTheme),
                        onViewFestival = onOpenCalendarInsight,
                        onDisableTheme = onDisableSeasonalTheme
                    )
                }
            }

            Text(
                text = insight.greetingWith(weatherAdvice),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                lineHeight = 20.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Text(
                    text = "查看今日日历与生活贴士",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = "›",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}

@Composable
private fun seasonalAccent(theme: SeasonalTheme): Color = when (theme) {
    SeasonalTheme.CHRISTMAS -> MaterialTheme.colorScheme.secondary
    SeasonalTheme.LUNAR_NEW_YEAR -> MaterialTheme.colorScheme.primary
    SeasonalTheme.NONE -> MaterialTheme.colorScheme.primary
}

@Composable
private fun BadgePill(text: String) {
    val accent = MaterialTheme.colorScheme.primary
    val shape = RoundedCornerShape(50)
    Box(
        modifier = Modifier
            .clip(shape)
            .background(accent.copy(alpha = 0.10f), shape)
            .border(1.dp, accent.copy(alpha = 0.18f), shape)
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

@Composable
private fun SeasonalThemeCapsule(
    label: String,
    accent: Color,
    onViewFestival: () -> Unit,
    onDisableTheme: () -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(50)
    Box {
        Row(
            modifier = Modifier
                .liquidPressFeedback(
                    pressedScale = 1.04f,
                    cancelOnDrag = false
                ) { menuExpanded = true }
                .clip(shape)
                .background(accent.copy(alpha = 0.10f), shape)
                .border(1.dp, accent.copy(alpha = 0.26f), shape)
                .padding(horizontal = 9.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            androidx.compose.material3.Icon(
                imageVector = Icons.Outlined.AutoAwesome,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.padding(end = 3.dp).size(12.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = accent,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1
            )
        }
        DropdownMenu(
            expanded = menuExpanded,
            onDismissRequest = { menuExpanded = false },
            offset = DpOffset(0.dp, 6.dp),
            shape = RoundedCornerShape(16.dp),
            containerColor = liquidModalSheetContainerColor(),
            tonalElevation = 0.dp,
            shadowElevation = 10.dp,
            border = BorderStroke(0.8.dp, glassBorderBrush())
        ) {
            DropdownMenuItem(
                text = {
                    Text(
                        text = "查看今日节日习俗",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                },
                onClick = {
                    menuExpanded = false
                    onViewFestival()
                }
            )
            DropdownMenuItem(
                text = {
                    Text(
                        text = "关闭节日主题",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                },
                onClick = {
                    menuExpanded = false
                    onDisableTheme()
                }
            )
        }
    }
}

/**
 * 「今日日历与生活贴士」液态玻璃弹窗。
 *
 * 展示完整农历 / 干支 / 生肖、节日或节气习俗、近三日预告与天气建议；
 * 当日期处于圣诞 / 农历新年窗口时，底部提供一键开启或关闭主题的按钮。
 */
@Composable
fun CalendarInsightDialog(
    insight: CalendarInsight,
    seasonalThemeEnabled: Boolean,
    weatherAdvice: List<String>,
    onToggleSeasonalTheme: (Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val dateText = remember(insight.date) {
        insight.date.format(
            DateTimeFormatter.ofPattern("yyyy年M月d日 EEEE", Locale.CHINA)
        )
    }
    // 弹窗禁用半透明 AppCard：首页卡片会从背后透上来与正文重叠。
    // 这里使用近不透明的高对比度表面（深色 0xF2 / 浅色 0xF5，alpha >= 0.94），
    // 配合液态玻璃描边与适度外阴影，保证深/浅色及节日主题下都能清晰阅读。
    val dark = isGlassDark()
    val surfaceColor = if (dark) Color(0xF2151E2E) else Color(0xF5F7FAFC)
    val shape = RoundedCornerShape(26.dp)
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .widthIn(max = 440.dp),
            shape = shape,
            color = surfaceColor,
            contentColor = MaterialTheme.colorScheme.onSurface,
            tonalElevation = 0.dp,
            shadowElevation = 22.dp,
            border = BorderStroke(1.dp, glassBorderBrush())
        ) {
            Box(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        androidx.compose.material3.Icon(
                            imageVector = Icons.Outlined.CalendarMonth,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "今日日历与生活贴士",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Text(
                        text = dateText,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "${insight.lunar.fullText} · 生肖${insight.lunar.zodiac}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )

                    insight.festival?.let { festival ->
                        InsightSection(
                            title = "今日节日 · ${festival.title}",
                            custom = festival.custom
                        )
                    }
                    insight.solarTerm?.let { term ->
                        InsightSection(
                            title = "节气 · ${term.name}",
                            custom = term.custom,
                            endNote = "时令建议：${term.advice}"
                        )
                    }
                    if (insight.festival == null && insight.solarTerm == null) {
                        InsightSection(
                            title = "今日习俗",
                            custom = insight.summaryCustom
                        )
                    }

                    if (insight.upcoming.isNotEmpty()) {
                        Text(
                            text = "近三日预告",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold
                        )
                        insight.upcoming.forEach { upcoming ->
                            UpcomingRow(upcoming)
                        }
                    }

                    Text(
                        text = "天气与生活建议",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.SemiBold
                    )
                    if (weatherAdvice.isEmpty()) {
                        Text(
                            text = "天气数据暂未更新，出门前记得看一眼窗外。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        weatherAdvice.forEach { tip ->
                            Row(
                                verticalAlignment = Alignment.Top,
                                horizontalArrangement = Arrangement.spacedBy(7.dp)
                            ) {
                                Text(
                                    text = "·",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = tip,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }

                    if (insight.seasonalWindowActive) {
                        HorizontalDivider(
                            thickness = 1.dp,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.18f)
                        )
                        Button(
                            onClick = { onToggleSeasonalTheme(!seasonalThemeEnabled) },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = if (seasonalThemeEnabled) {
                                    "关闭节日主题（恢复常规）"
                                } else {
                                    "开启${insight.seasonalTheme.displayName.takeIf { it != "常规主题" } ?: "节日"}主题"
                                }
                            )
                        }
                        Text(
                            text = "节日主题仅在圣诞（12/23–12/26）与农历新年（腊月廿八至正月初七、正月十五）开放。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    TextButton(
                        onClick = onDismiss,
                        modifier = Modifier.align(Alignment.End)
                    ) {
                        Text("关闭")
                    }
                }
            }
        }
    }
}

@Composable
private fun InsightSection(
    title: String,
    custom: String,
    endNote: String? = null
) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        fontWeight = FontWeight.SemiBold
    )
    Text(
        text = custom,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurface,
        lineHeight = 21.sp
    )
    if (endNote != null) {
        Text(
            text = endNote,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            lineHeight = 18.sp
        )
    }
}

@Composable
private fun UpcomingRow(upcoming: UpcomingInsight) {
    val dateLabel = remember(upcoming.date) {
        "${upcoming.date.monthValue}月${upcoming.date.dayOfMonth}日"
    }
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = "$dateLabel · ${upcoming.title}（${upcoming.daysUntil}天后）",
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface
        )
        Text(
            text = upcoming.custom,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            lineHeight = 18.sp
        )
    }
}
