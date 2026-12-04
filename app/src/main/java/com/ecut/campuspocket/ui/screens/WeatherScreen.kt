package com.ecut.campuspocket.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ecut.campuspocket.data.ClassTimes
import com.ecut.campuspocket.data.notifications.LiveUpdateManager
import com.ecut.campuspocket.data.schedule.ResolvedDayCourse
import com.ecut.campuspocket.ui.components.DynamicGradientBackground
import com.ecut.campuspocket.ui.components.GlassCard
import com.ecut.campuspocket.ui.components.GlassText
import com.ecut.campuspocket.ui.components.LiveUpdateStatusPill
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect
import dev.chrisbanes.haze.hazeSource

/**
 * 沉浸式玻璃拟态今日课程倒计时页面（复刻 HyperOS 视觉层次）。
 *
 * - 底层：纯 Compose `DynamicGradientBackground`（按早/午/晚/夜时段渐变并缓慢流动）
 * - 中层：订阅 `ScheduleViewModel.todayCountdownUiState`（分钟级 Flow + 真实 Room 课表）
 * - 模糊源：`hazeSource` 挂在整个页面父 `Box` 上，同层包裹渐变背景与滚动内容
 * - 顶层：底部悬浮胶囊栏挂载 `hazeEffect`，实时透视模糊底层渐变与滚动内容
 */
@Composable
fun HyperWeatherScreen(
    scheduleViewModel: ScheduleViewModel = viewModel(factory = ScheduleViewModel.Factory),
    locationLabel: String = "新建区 广兰大道",
    onBack: () -> Unit = {},
    onOpenSchedule: () -> Unit = {},
    onOpenMore: () -> Unit = {}
) {
    val hazeState = remember { HazeState() }
    val uiState by scheduleViewModel.todayCountdownUiState.collectAsStateWithLifecycle()
    val liveNotificationActive by LiveUpdateManager.liveNotificationActive.collectAsStateWithLifecycle()
    val focusCourse = uiState.activeCourse?.course ?: uiState.nextCourse?.course

    Box(modifier = Modifier.fillMaxSize()) {
        // hazeSource 挂在一个父 Box 上，同时包裹底层动态渐变与中层滚动内容，
        // 底部悬浮胶囊的 hazeEffect 才能同时模糊到背景渐变与列表内容。
        // 注意：hazeEffect 必须是该 hazeSource 的「兄弟节点」，不能嵌在 source 内部。
        Box(
            modifier = Modifier
                .fillMaxSize()
                .hazeSource(state = hazeState)
        ) {
            // 1. 底层：纯 Compose 动态渐变背景
            DynamicGradientBackground(hour = uiState.currentHour)

            // 2. 中层：可滚动内容
            val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
            val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = 20.dp,
                    end = 20.dp,
                    top = statusBarTop + 20.dp,
                    bottom = navBarBottom + 104.dp
                ),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                // 顶部地点
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.LocationOn,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = locationLabel,
                            color = Color.White,
                            fontSize = 28.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                // 玻璃字大数字：分钟级倒计时 / 「上课中」
                item {
                    val headlineFontSize = if (uiState.headlineText.any { it.code > 127 }) 72.sp else 140.sp
                    Column(modifier = Modifier.padding(top = 10.dp, bottom = 8.dp)) {
                        Text(
                            text = uiState.subtitleText,
                            color = Color.White.copy(alpha = 0.82f),
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium
                        )
                        GlassText(
                            text = uiState.headlineText,
                            fontSize = headlineFontSize,
                            fontWeight = FontWeight.Light
                        )
                        if (focusCourse != null) {
                            val period = focusCourse.startPeriod.takeIf { it > 0 }
                                ?: ((focusCourse.startSlot - 1) * 2 + 1)
                            val startClock = ClassTimes.startTime(period) ?: "--:--"
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Default.Schedule,
                                    contentDescription = null,
                                    tint = Color.White.copy(alpha = 0.9f),
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "${focusCourse.title} · $startClock · ${focusCourse.campus} ${focusCourse.room}".trim(),
                                    color = Color.White.copy(alpha = 0.88f),
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }
                    }
                }

                // 玻璃卡片 1：当前 / 下节课程提醒摘要
                if (focusCourse != null) {
                    item {
                        val startPeriod = focusCourse.startPeriod.takeIf { it > 0 }
                            ?: ((focusCourse.startSlot - 1) * 2 + 1)
                        val endPeriod = focusCourse.endPeriod.takeIf { it > 0 }
                            ?: (startPeriod + (focusCourse.slotSpan * 2) - 1)
                        val startClock = ClassTimes.startTime(startPeriod) ?: "--:--"
                        val endClock = ClassTimes.endTime(endPeriod) ?: "--:--"

                        GlassCard {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Default.Notifications,
                                    contentDescription = null,
                                    tint = Color(0xFF80CBC4),
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = if (uiState.isInClass) "当前课堂" else "课前实况提醒",
                                    color = Color.White,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = "${focusCourse.title}（第${startPeriod}-${endPeriod}节 $startClock-$endClock）· ${focusCourse.campus} ${focusCourse.room} · ${focusCourse.teacher}".trim(),
                                color = Color.White.copy(alpha = 0.82f),
                                fontSize = 13.sp,
                                lineHeight = 19.sp
                            )
                        }
                    }
                }

                // 玻璃卡片 2：真实 Room 今日课程日程列表
                item {
                    GlassCard {
                        Text(
                            text = "今日课程日程（共 ${uiState.todayCourses.size} 门）",
                            color = Color.White.copy(alpha = 0.72f),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        if (uiState.todayCourses.isEmpty()) {
                            Text(
                                text = "今日暂无排课，祝你度过轻松的一天",
                                color = Color.White.copy(alpha = 0.78f),
                                fontSize = 14.sp,
                                modifier = Modifier.padding(vertical = 8.dp)
                            )
                        } else {
                            uiState.todayCourses.forEachIndexed { index, resolved ->
                                TodayCourseRow(resolved = resolved)
                                if (index < uiState.todayCourses.lastIndex) {
                                    HorizontalDivider(
                                        thickness = 0.5.dp,
                                        color = Color.White.copy(alpha = 0.1f)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // 3. 顶层：底部悬浮胶囊栏 + 实况状态微弱呼吸灯提示
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(horizontal = 24.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            LiveUpdateStatusPill(visible = liveNotificationActive)
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .hazeEffect(state = hazeState) {
                        blurRadius = 24.dp
                        tints = listOf(HazeTint(Color.White.copy(alpha = 0.1f)))
                    }
                    .background(Color.White.copy(alpha = 0.1f))
                    .padding(horizontal = 24.dp, vertical = 14.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(28.dp)
                ) {
                    CapsuleBarItem(icon = Icons.Default.Schedule, label = "日程", onClick = onOpenSchedule)
                    CapsuleBarItem(icon = Icons.Default.WbSunny, label = "首页", onClick = onBack)
                    CapsuleBarItem(icon = Icons.Default.Menu, label = "更多", onClick = onOpenMore)
                }
            }
        }
    }
}

@Composable
private fun TodayCourseRow(resolved: ResolvedDayCourse) {
    val course = resolved.course
    val startPeriod = course.startPeriod.takeIf { it > 0 } ?: ((course.startSlot - 1) * 2 + 1)
    val endPeriod = course.endPeriod.takeIf { it > 0 } ?: (startPeriod + (course.slotSpan * 2) - 1)
    val startClock = ClassTimes.startTime(startPeriod) ?: "--:--"
    val endClock = ClassTimes.endTime(endPeriod) ?: "--:--"

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 11.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = course.title,
                color = Color.White,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = "${course.campus} ${course.room} · ${course.teacher}".trim(),
                color = Color.White.copy(alpha = 0.72f),
                fontSize = 12.sp
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(horizontalAlignment = Alignment.End) {
            Text(
                text = "$startClock-$endClock",
                color = Color.White.copy(alpha = 0.92f),
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = "第${startPeriod}-${endPeriod}节",
                color = Color.White.copy(alpha = 0.65f),
                fontSize = 11.sp
            )
        }
    }
}

@Composable
private fun CapsuleBarItem(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit = {}
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = Color.White,
            modifier = Modifier.size(18.dp)
        )
        Text(
            text = label,
            color = Color.White,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium
        )
    }
}
