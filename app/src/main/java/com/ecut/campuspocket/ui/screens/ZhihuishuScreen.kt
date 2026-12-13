package com.ecut.campuspocket.ui.screens

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.MotionEvent
import android.webkit.CookieManager
import android.webkit.WebView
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ecut.campuspocket.AppContainer
import com.ecut.campuspocket.data.remote.zhihuishu.ZhihuishuCourse
import com.ecut.campuspocket.data.remote.zhihuishu.ZhihuishuSign
import com.ecut.campuspocket.data.remote.zhihuishu.ZhihuishuTask
import com.ecut.campuspocket.data.repository.ZhihuishuRepository
import com.ecut.campuspocket.network.CampusEndpoints
import com.ecut.campuspocket.service.ZhihuishuFloatingService
import com.ecut.campuspocket.ui.components.AppCard
import com.ecut.campuspocket.ui.components.BaseCourseWebScreen
import com.ecut.campuspocket.ui.components.IconBadge
import com.ecut.campuspocket.ui.components.ZhihuishuWebViewPolicy
import com.ecut.campuspocket.ui.components.wrapIframeJs
import com.ecut.campuspocket.ui.theme.CourseBlue
import com.ecut.campuspocket.ui.theme.CourseLavender
import com.ecut.campuspocket.ui.theme.CourseRose
import com.ecut.campuspocket.ui.theme.CourseTeal
import com.ecut.campuspocket.ui.theme.ErrorRed
import com.ecut.campuspocket.ui.theme.ActionGreen
import com.ecut.campuspocket.ui.theme.WarningAmber
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.random.Random

private enum class ZhihuishuTab(val label: String) {
    COURSES("课程"),
    SIGNS("签到"),
    WORKS("作业"),
    EXAMS("考试")
}

@Composable
fun ZhihuishuScreen(
    onBack: () -> Unit,
    onOpenLogin: () -> Unit,
    onOpenWeb: (url: String, title: String, autoMute: Boolean, playbackRate: Float, autoNext: Boolean, autoQuiz: Boolean) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: ZhihuishuViewModel = viewModel(factory = ZhihuishuViewModel.Factory)
) {
    val context = LocalContext.current
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val snapshot = viewModel.snapshot
    val courses = snapshot?.courses.orEmpty()
    val signs = snapshot?.signs.orEmpty()
    val works = snapshot?.works.orEmpty()
    val exams = snapshot?.exams.orEmpty()
    val floatingState by ZhihuishuFloatingService.stateFlow.collectAsStateWithLifecycle()

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        viewModel.refresh(force = true)
    }

    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(top = statusBarTop)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 8.dp, end = 14.dp, top = 8.dp, bottom = 2.dp),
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
                Text("智慧树", style = MaterialTheme.typography.titleLarge)
                Text(
                    "课程 / 签到 / 作业 / 考试",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (viewModel.loading) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            } else {
                TextButton(onClick = { viewModel.refresh(force = true) }) {
                    Text("刷新")
                }
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 10.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            if (!viewModel.loggedIn) {
                if (viewModel.error != null) {
                    item {
                        AppCard(containerColor = MaterialTheme.colorScheme.errorContainer) {
                            Text(
                                viewModel.error.orEmpty(),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                    }
                }
                item {
                    ZhihuishuLoginCard(
                        onOpenLogin = onOpenLogin,
                        onBrowseDirect = {
                            onOpenWeb(
                                CampusEndpoints.ZHIHUISHU_HOME_URL,
                                "智慧树网",
                                viewModel.autoMute,
                                viewModel.playbackRate,
                                viewModel.autoNext,
                                viewModel.autoQuiz
                            )
                        }
                    )
                }
            } else {
                if (floatingState.running) {
                    item {
                        AppCard(containerColor = MaterialTheme.colorScheme.primaryContainer) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconBadge(text = "悬", color = CourseTeal, size = 34.dp)
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Text("悬浮挂课进行中", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                    Text(
                                        buildString {
                                            append(floatingState.title)
                                            if (floatingState.durationSec > 0) {
                                                append(" · ")
                                                append(formatMediaSec(floatingState.currentTimeSec))
                                                append("/")
                                                append(formatMediaSec(floatingState.durationSec))
                                            }
                                            append(" · 过题")
                                            append(floatingState.solvedCount)
                                            if (floatingState.statusText.isNotBlank()) {
                                                append(" · ")
                                                append(floatingState.statusText)
                                            }
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Spacer(Modifier.width(6.dp))
                                TextButton(onClick = { ZhihuishuFloatingService.stop(context) }) {
                                    Text("停止悬浮挂课", color = ErrorRed)
                                }
                            }
                        }
                    }
                }
                item {
                    AppCard {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconBadge(text = "智", color = CourseBlue, size = 38.dp)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    "已登录",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    "已同步课表与进度，支持原生挂课辅助",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            TextButton(onClick = { viewModel.logout() }) {
                                Text("退出", color = ErrorRed)
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        Button(
                            onClick = {
                                onOpenWeb(
                                    CampusEndpoints.ZHIHUISHU_STUDY_HALL_URL,
                                    "我的学堂（挂课模式）",
                                    viewModel.autoMute,
                                    viewModel.playbackRate,
                                    viewModel.autoNext,
                                    viewModel.autoQuiz
                                )
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(if (courses.isEmpty()) "同步并打开我的学堂" else "进入我的学堂开始挂课")
                        }
                    }
                }

                item {
                    AppCard {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconBadge(text = "挂", color = WarningAmber, size = 36.dp)
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text("挂课控制台", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                    Text(
                                        "自动连播、静音倍速与视频弹题（单选/多选）自动试答",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                            ZhihuishuSettingSwitchRow(
                                title = "自动连播下一集",
                                subtitle = "当前小节播完后自动切换下一节并恢复播放",
                                checked = viewModel.autoNext,
                                onCheckedChange = viewModel::updateAutoNext
                            )
                            ZhihuishuSettingSwitchRow(
                                title = "自动处理视频弹题",
                                subtitle = "遇到单选/多选弹题时自动循环试选直到答对并继续播放",
                                checked = viewModel.autoQuiz,
                                onCheckedChange = viewModel::updateAutoQuiz
                            )
                            ZhihuishuSettingSwitchRow(
                                title = "默认静音播放",
                                subtitle = "打开课程视频时自动静音并应用所选倍速",
                                checked = viewModel.autoMute,
                                onCheckedChange = viewModel::updateAutoMute
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                ZhihuishuViewModel.SUPPORTED_RATES.forEach { rate ->
                                    FilterChip(
                                        selected = abs(viewModel.playbackRate - rate) < 0.01f,
                                        onClick = { viewModel.updatePlaybackRate(rate) },
                                        label = { Text("${rate}x") }
                                    )
                                }
                            }
                        }
                    }
                }

                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ZhihuishuTab.entries.forEachIndexed { index, entry ->
                            ZhihuishuTabChip(
                                label = entry.label,
                                count = when (entry) {
                                    ZhihuishuTab.COURSES -> courses.size
                                    ZhihuishuTab.SIGNS -> signs.size
                                    ZhihuishuTab.WORKS -> works.size
                                    ZhihuishuTab.EXAMS -> exams.size
                                },
                                selected = tab == index,
                                modifier = Modifier.weight(1f),
                                onClick = { tab = index }
                            )
                        }
                    }
                }

                when (ZhihuishuTab.entries[tab]) {
                    ZhihuishuTab.COURSES -> {
                        if (courses.isEmpty()) {
                            item {
                                ZhihuishuEmptyActionCard(
                                    title = "尚未同步课程列表",
                                    detail = "点击下方进入「我的学堂」完成一次页面加载后，课程名称、教师与学习进度将自动同步到此处原生卡片。",
                                    buttonText = "前往我的学堂并同步",
                                    onClick = {
                                        onOpenWeb(
                                            CampusEndpoints.ZHIHUISHU_STUDY_HALL_URL,
                                            "我的学堂",
                                            viewModel.autoMute,
                                            viewModel.playbackRate,
                                            viewModel.autoNext,
                                            viewModel.autoQuiz
                                        )
                                    }
                                )
                            }
                        } else {
                            // 原生 `items(...)`：每个课程卡片是独立 Item，滚动时按需复用组合，
                            // 不再用一个 item 里的 Column 一次性把全部卡片全部组合出来。
                            // key 必须唯一且带 `course_` 前缀：不同分区（课程/作业/考试/签到）
                            // 的 ID 空间互不相干，裸 ID 会碰撞并抛
                            // `IllegalArgumentException: Key was already used`。
                            itemsIndexed(
                                items = courses,
                                key = { index, course -> "course_${index}_${course.courseId}" }
                            ) { _, course ->
                                ZhihuishuCourseCard(course) {
                                    onOpenWeb(
                                        course.url,
                                        course.name,
                                        viewModel.autoMute,
                                        viewModel.playbackRate,
                                        viewModel.autoNext,
                                        viewModel.autoQuiz
                                    )
                                }
                            }
                        }
                    }
                    ZhihuishuTab.SIGNS -> {
                        if (signs.isEmpty()) {
                            item {
                                ZhihuishuEmptyActionCard(
                                    title = "见面课签到与课堂互动",
                                    detail = "智慧树见面课签到与课堂互动可在学堂内实时查看与参与（只读打开，不代签）。",
                                    buttonText = "打开签到 / 见面课",
                                    onClick = {
                                        onOpenWeb(
                                            CampusEndpoints.ZHIHUISHU_STUDY_HALL_URL,
                                            "智慧树 · 签到与见面课",
                                            viewModel.autoMute,
                                            viewModel.playbackRate,
                                            viewModel.autoNext,
                                            viewModel.autoQuiz
                                        )
                                    }
                                )
                            }
                        } else {
                            itemsIndexed(
                                items = signs,
                                key = { index, sign -> "sign_${index}_${sign.id}" }
                            ) { _, sign ->
                                ZhihuishuSignCard(sign) {
                                    onOpenWeb(
                                        sign.url,
                                        sign.courseName,
                                        viewModel.autoMute,
                                        viewModel.playbackRate,
                                        viewModel.autoNext,
                                        viewModel.autoQuiz
                                    )
                                }
                            }
                        }
                    }
                    ZhihuishuTab.WORKS -> {
                        if (works.isEmpty()) {
                            item {
                                ZhihuishuEmptyActionCard(
                                    title = "尚未同步作业与章节测验",
                                    detail = "智慧树首页不直接展示各科作业明细，请点击「课程」或下方打开学堂，进入具体课程的作业/测验页后将自动同步到此处。",
                                    buttonText = "打开学堂同步作业与测验",
                                    onClick = {
                                        onOpenWeb(
                                            CampusEndpoints.ZHIHUISHU_STUDY_HALL_URL,
                                            "智慧树 · 作业与测验",
                                            viewModel.autoMute,
                                            viewModel.playbackRate,
                                            viewModel.autoNext,
                                            viewModel.autoQuiz
                                        )
                                    }
                                )
                            }
                        } else {
                            itemsIndexed(
                                items = works,
                                key = { index, task -> "task_${index}_${task.title}" }
                            ) { _, task ->
                                ZhihuishuTaskCard(task, CourseLavender) {
                                    onOpenWeb(
                                        task.url,
                                        task.courseName,
                                        viewModel.autoMute,
                                        viewModel.playbackRate,
                                        viewModel.autoNext,
                                        viewModel.autoQuiz
                                    )
                                }
                            }
                        }
                    }
                    ZhihuishuTab.EXAMS -> {
                        if (exams.isEmpty()) {
                            item {
                                ZhihuishuEmptyActionCard(
                                    title = "尚未同步考试信息",
                                    detail = "请进入具体课程的「作业/考试」页完成一次加载，考试信息将自动同步到此处原生卡片。",
                                    buttonText = "打开学堂同步考试",
                                    onClick = {
                                        onOpenWeb(
                                            CampusEndpoints.ZHIHUISHU_STUDY_HALL_URL,
                                            "智慧树 · 考试中心",
                                            viewModel.autoMute,
                                            viewModel.playbackRate,
                                            viewModel.autoNext,
                                            viewModel.autoQuiz
                                        )
                                    }
                                )
                            }
                        } else {
                            itemsIndexed(
                                items = exams,
                                key = { index, task -> "exam_${index}_${task.title}" }
                            ) { _, task ->
                                ZhihuishuTaskCard(task, CourseRose) {
                                    onOpenWeb(
                                        task.url,
                                        task.courseName,
                                        viewModel.autoMute,
                                        viewModel.playbackRate,
                                        viewModel.autoNext,
                                        viewModel.autoQuiz
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ZhihuishuCourseCard(course: ZhihuishuCourse, onClick: () -> Unit) {
    AppCard(onClick = onClick) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconBadge(text = "课", color = CourseBlue, size = 38.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        course.name,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    if (course.teacher.isNotBlank()) {
                        Text(
                            course.teacher,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                if (course.progressText.isNotBlank()) {
                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            course.progressText,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            "开始挂课 ›",
                            style = MaterialTheme.typography.labelSmall,
                            color = WarningAmber
                        )
                    }
                } else {
                    Text(
                        "开始挂课 ›",
                        style = MaterialTheme.typography.labelMedium,
                        color = WarningAmber,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
            if (course.progressPercent > 0) {
                Spacer(Modifier.height(10.dp))
                LinearProgressIndicator(
                    progress = { course.progressPercent / 100f },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                )
            }
        }
    }
}

@Composable
private fun ZhihuishuLoginCard(
    onOpenLogin: () -> Unit,
    onBrowseDirect: () -> Unit
) {
    AppCard {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconBadge(text = "智", color = CourseBlue, size = 40.dp)
                Spacer(Modifier.width(12.dp))
                Column {
                    Text("连接智慧树", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "查看我的学堂、见面课签到、作业与考试",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            Text(
                "在智慧树官方移动端页面完成登录（支持学校机构账号、手机号或微信扫码），App 只保存加密后的会话 Cookie。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(14.dp))
            Button(onClick = onOpenLogin, modifier = Modifier.fillMaxWidth()) {
                Text("登录智慧树")
            }
            TextButton(
                onClick = onBrowseDirect,
                modifier = Modifier.align(Alignment.End)
            ) {
                Text("直接浏览公开课 ›")
            }
        }
    }
}

@Composable
private fun ZhihuishuTabChip(
    label: String,
    count: Int,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(
                if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
                else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 9.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            if (count > 0) "$label $count" else label,
            style = MaterialTheme.typography.labelLarge,
            color = if (selected) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
        )
    }
}

@Composable
private fun ZhihuishuEmptyActionCard(
    title: String,
    detail: String,
    buttonText: String,
    onClick: () -> Unit
) {
    AppCard {
        Column {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            Text(
                detail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(12.dp))
            Button(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
                Text(buttonText)
            }
        }
    }
}

@Composable
private fun ZhihuishuSignCard(sign: ZhihuishuSign, onClick: () -> Unit) {
    AppCard(onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBadge(text = "签", color = CourseTeal, size = 36.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(sign.courseName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(
                    "${sign.title} · ${sign.statusText}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Text("前往 ›", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        }
    }
}

@Composable
private fun ZhihuishuTaskCard(task: ZhihuishuTask, accent: Color, onClick: () -> Unit) {
    AppCard(onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBadge(
                text = if (task.type == "exam") "考" else "作",
                color = accent,
                size = 36.dp
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(task.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(
                    "${task.courseName} · ${task.statusText}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Text("查看 ›", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        }
    }
}

@Composable
private fun ZhihuishuSettingSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(
                subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(Modifier.width(8.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

// ---------------------------------------------------------------------------
// 原生挂课状态机：所有尝试索引、组合进度、计数与时间戳均在 Kotlin 侧维护；
// WebView 中只运行只读探针脚本，交互全部通过 MotionEvent 真实触摸完成。
// ---------------------------------------------------------------------------

/** 单题自动试答的 Kotlin 侧状态。 */
internal data class QuizMachineState(
    val questionKey: String = "",
    val attempt: Int = 0,
    val masks: List<Int> = emptyList(),
    val done: Boolean = false,
    val awaitingClose: Boolean = false,
    val lastActionAt: Long = 0L
)

/** 整个挂课会话的 Kotlin 侧状态。 */
internal data class WatchMachineState(
    val quiz: QuizMachineState = QuizMachineState(),
    val solvedCount: Int = 0,
    val nextCount: Int = 0,
    val lastNextAt: Long = 0L,
    val lastResumeAt: Long = 0L,
    /** 连续尝试关闭同一提示窗的次数；dismissTarget 消失后清零。 */
    val dismissAttempts: Int = 0,
    /** 上一次派发关闭提示窗触摸的时间戳（System.currentTimeMillis）。 */
    val lastDismissAt: Long = 0L,
    val hint: String = "挂课助手就绪"
) {
    /** 提示窗节流：单次间隔 >= 1200ms；连续 2 次仍未消失则冷却 15000ms。 */
    val dismissCooldownMs: Long
        get() = if (dismissAttempts >= 2) 15_000L else 1_200L
}

/** 一次状态机决策产生的原生触摸动作列表。 */
internal data class WatchDecision(
    val touches: List<ZhsPoint> = emptyList(),
    val state: WatchMachineState,
    val statusText: String,
    val quizAttempt: Int = 0,
    val quizTotal: Int = 0
)

/**
 * 纯逻辑决策函数：根据只读探针快照与当前状态，计算下一步动作与新状态。
 * 不依赖 Android/AndroidX 类，便于单元测试。
 */
internal fun decideWatchAction(
    status: ZhihuishuPlayerStatus,
    state: WatchMachineState,
    autoNext: Boolean,
    autoQuiz: Boolean,
    now: Long
): WatchDecision {
    var s = state
    var touchList = mutableListOf<ZhsPoint>()
    var attempt = 0
    var total = 0

    // 1. 非弹题类遮挡提示窗：优先关闭，但受节流与上限保护，绝不饿死弹题作答与视频连播。
    //    「学前必读」等弹窗会盖在弹题上方拦截触摸，必须先清掉；此处不消耗弹题状态。
    //    真机根因修复：顶部横幅被全屏遮罩盖住时 elementFromPoint 校验虽已拦截，
    //    这里再加一道防线——弹题可见时最多尝试 2 次，之后直接放行弹题状态机。
    if (status.dismissTarget.isValid) {
        val quizzesVisible = status.quiz.visible
        val attemptsExhausted = quizzesVisible && s.dismissAttempts >= 2
        if (!attemptsExhausted && now - s.lastDismissAt >= s.dismissCooldownMs) {
            val next = s.copy(
                dismissAttempts = s.dismissAttempts + 1,
                lastDismissAt = now,
                hint = "正在关闭提示窗"
            )
            return WatchDecision(
                touches = listOf(status.dismissTarget),
                state = next,
                statusText = "正在关闭提示窗"
            )
        }
        // 冷却中或已达上限：不派发关闭触摸，继续往下走状态机（弹题/播放）。
    } else if (s.dismissAttempts > 0) {
        // 提示窗已消失：重置尝试计数，避免影响下一次真正的提示窗。
        s = s.copy(dismissAttempts = 0, lastDismissAt = 0L)
    }

    // 2. 弹题状态机
    if (autoQuiz && status.quiz.visible && status.quiz.options.isNotEmpty()) {
        val q = status.quiz
        val maxAttempts = ZhihuishuViewModel.maxAttemptsFor(q.isMulti, q.options.size)
        total = maxAttempts

        if (q.answeredRight) {
            // 首次答对优先点底部「关闭/继续播放」按钮；若上一轮已点过但弹题仍显示，
            // 下一轮回退到右上角 × 图标，消除原先同一分支的死代码。
            val closeTarget = if (s.quiz.awaitingClose) {
                if (q.closeIconTarget.isValid) q.closeIconTarget else q.closeTarget
            } else {
                if (q.closeTarget.isValid) q.closeTarget else q.closeIconTarget
            }
            if (closeTarget.isValid && now - s.quiz.lastActionAt >= 400L) {
                touchList.add(closeTarget)
                s = s.copy(
                    quiz = s.quiz.copy(awaitingClose = true, lastActionAt = now),
                    solvedCount = if (s.quiz.awaitingClose) s.solvedCount else s.solvedCount + 1,
                    hint = "弹题已答对，正在关闭并恢复播放"
                )
            }
            return WatchDecision(touchList, s, s.hint, s.quiz.attempt, total)
        }

        var qs = s.quiz
        if (qs.questionKey != q.questionKey) {
            qs = QuizMachineState(
                questionKey = q.questionKey,
                attempt = 0,
                masks = if (q.isMulti) ZhihuishuViewModel.buildMultiMasks(q.options.size) else emptyList(),
                lastActionAt = 0L
            )
        }

        if (qs.done || qs.attempt >= maxAttempts) {
            return WatchDecision(
                emptyList(),
                s.copy(quiz = qs.copy(done = true), hint = "弹题尝试已达上限，请手动确认"),
                "弹题尝试已达上限，请手动确认",
                maxAttempts,
                total
            )
        }

        // 节流：同一题的点击间隔 >= 900ms，避免机械式高频点击。
        if (now - qs.lastActionAt < 900L) {
            return WatchDecision(
                emptyList(),
                s.copy(quiz = qs, hint = "正在自动试答弹题 (${qs.attempt + 1}/$maxAttempts)"),
                "正在自动试答弹题 (${qs.attempt + 1}/$maxAttempts)",
                qs.attempt + 1,
                total
            )
        }

        // 页面明示正确答案时优先精准作答：多选仅切换与 hintMask 不一致的位，单选直接点对应位。
        // 未命中提示时才回退到原有试错组合/轮询索引。
        val useHint = q.hintMask > 0
        if (useHint) {
            val n = q.options.size.coerceAtMost(6)
            if (q.isMulti) {
                for (b in 0 until n) {
                    val should = (q.hintMask and (1 shl b)) != 0
                    if (q.options[b].selected != should) touchList.add(q.options[b].toPoint())
                }
            } else {
                val pickIndex = (0 until n).firstOrNull { (q.hintMask and (1 shl it)) != 0 }
                if (pickIndex != null && pickIndex < q.options.size) touchList.add(q.options[pickIndex].toPoint())
            }
        } else if (q.isMulti) {
            val mask = qs.masks.getOrNull(qs.attempt) ?: 0
            val n = q.options.size.coerceAtMost(6)
            for (b in 0 until n) {
                val should = (mask and (1 shl b)) != 0
                if (q.options[b].selected != should) touchList.add(q.options[b].toPoint())
            }
        } else {
            val pick = q.options[qs.attempt % q.options.size]
            touchList.add(pick.toPoint())
        }
        // 只追加提交按钮。严禁在未答对时点关闭：单选选错后立即关闭会触发
        // 「未做答的弹题不能关闭」遮挡选项；等下一周期探针确认 answeredRight 后再关闭。
        if (q.submitTarget.isValid) touchList.add(q.submitTarget)

        qs = qs.copy(attempt = qs.attempt + 1, lastActionAt = now)
        s = s.copy(quiz = qs, hint = "正在自动试答弹题 (${qs.attempt}/$maxAttempts)")
        return WatchDecision(touchList, s, s.hint, qs.attempt, total)
    }

    // 弹题已消失：结算并清理单题状态。
    if (s.quiz.questionKey.isNotEmpty()) {
        s = s.copy(
            quiz = QuizMachineState(),
            solvedCount = if (s.quiz.awaitingClose) s.solvedCount else s.solvedCount + 1,
            // 弹题刚关闭时立即清零续播冷却，使下一拍（本拍后续分支）立刻尝试恢复播放。
            lastResumeAt = 0L
        )
    }

    if (!status.hasVideo) {
        val hint = "未检测到视频播放器（请进入具体课程视频页）"
        return WatchDecision(emptyList(), s.copy(hint = hint), hint)
    }

    if (status.ended) {
        val hint = "本节已播完"
        if (autoNext && status.nextTarget.isValid && now - s.lastNextAt >= 5000L) {
            s = s.copy(lastNextAt = now, nextCount = s.nextCount + 1, hint = "已自动切换下一节")
            return WatchDecision(listOf(status.nextTarget), s, s.hint)
        }
        return WatchDecision(emptyList(), s.copy(hint = hint), hint)
    }

    if (status.paused && autoNext && status.playTarget.isValid && now - s.lastResumeAt >= 3000L) {
        // 静音开启时自动恢复播放；未静音时浏览器可能拦截自动播放，提示用户手动点击。
        if (status.muted) {
            s = s.copy(lastResumeAt = now, hint = "正在恢复播放…")
            return WatchDecision(listOf(status.playTarget), s, s.hint)
        }
        val hint = "请点击「播放」或开启静音以自动播放"
        return WatchDecision(emptyList(), s.copy(hint = hint), hint)
    }

    val hint = if (status.paused) "已暂停" else "挂课播放中"
    return WatchDecision(emptyList(), s.copy(hint = hint), hint)
}

internal fun ZhsOption.toPoint(): ZhsPoint = ZhsPoint(x, y)

/**
 * 智慧树内嵌桌面端看课页：复用 [BaseCourseWebScreen]，只读 DOM 同步 + 原生触摸自动挂课。
 * 公开函数签名保持不变，与 CampusPocketRoot 的路由调用完全兼容。
 */
@Composable
fun ZhihuishuWebScreen(
    url: String = CampusEndpoints.ZHIHUISHU_HOME_URL,
    title: String = "智慧树学堂",
    initialAutoMute: Boolean,
    initialPlaybackRate: Float,
    initialAutoNext: Boolean = true,
    initialAutoQuiz: Boolean = true,
    onBack: () -> Unit
) {
    var currentMute by remember { mutableStateOf(initialAutoMute) }
    var currentRate by remember { mutableFloatStateOf(initialPlaybackRate.coerceIn(1.0f, ZhihuishuViewModel.MAX_PLAYBACK_RATE)) }
    var currentAutoNext by remember { mutableStateOf(initialAutoNext) }
    var currentAutoQuiz by remember { mutableStateOf(initialAutoQuiz) }
    var playerStatus by remember { mutableStateOf(ZhihuishuPlayerStatus()) }
    val webViewRef = remember { mutableStateOf<WebView?>(null) }
    val rateOptions = remember { ZhihuishuViewModel.SUPPORTED_RATES }
    var machine by remember { mutableStateOf(WatchMachineState()) }
    var lastCookieSyncAt by remember { mutableLongStateOf(0L) }
    val context = LocalContext.current
    val extractScope = rememberCoroutineScope()
    var extractJob by remember { mutableStateOf<Job?>(null) }
    // 页面退出时取消挂起中的 DOM 采集，避免延迟任务访问已销毁的 WebView。
    DisposableEffect(Unit) {
        onDispose { extractJob?.cancel() }
    }

    fun startFloating() {
        if (!Settings.canDrawOverlays(context)) {
            android.widget.Toast.makeText(context, "请先授予「显示在其他应用上层」权限", android.widget.Toast.LENGTH_LONG).show()
            runCatching {
                context.startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:${context.packageName}")
                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
            return
        }
        ZhihuishuFloatingService.start(
            context = context,
            url = webViewRef.value?.url?.takeUnless { it.isNullOrBlank() } ?: url,
            title = title,
            autoMute = currentMute,
            playbackRate = currentRate,
            autoNext = currentAutoNext,
            autoQuiz = currentAutoQuiz
        )
        onBack()
    }

    // 原生触摸派发器：所有点击均通过 MotionEvent 触发，isTrusted === true。
    val dispatcher = remember { NativeTouchDispatcher() }
    DisposableEffect(Unit) {
        onDispose { dispatcher.dispose() }
    }

    fun applyJs(webView: WebView?, mute: Boolean, rate: Float) {
        val script = ZhihuishuViewModel.buildPlaybackHelperScript(mute, rate)
        webView?.evaluateJavascript(wrapIframeJs(script), null)
    }

    LaunchedEffect(Unit) {
        while (true) {
            // 2200~2800ms 随机抖动，避免固定 1s 心跳特征。
            delay(2200L + Random.nextLong(0, 601))
            val wv = webViewRef.value ?: continue
            // 探针脚本自带同源 iframe 遍历，直接执行即可；不套 wrapIframeJs 以免重复执行。
            wv.evaluateJavascript(ZhihuishuViewModel.buildReadOnlyProbeScript()) { raw ->
                val parsed = ZhihuishuViewModel.parsePlayerStatus(raw) ?: return@evaluateJavascript
                val decision = decideWatchAction(
                    status = parsed,
                    state = machine,
                    autoNext = currentAutoNext,
                    autoQuiz = currentAutoQuiz,
                    now = System.currentTimeMillis()
                )
                machine = decision.state
                val touches = decision.touches.mapNotNull { point ->
                    ZhihuishuViewModel.mapCssToWebView(
                        point,
                        parsed.viewportWidth,
                        parsed.viewportHeight,
                        wv.width,
                        wv.height
                    )
                }
                if (touches.isNotEmpty()) {
                    dispatcher.dispatchSequence(wv, touches)
                }
                // 弹题关闭后恢复播放这一拍：静音态同步调用一次轻量续播兜底脚本，
                // 穿透同源 iframe 立刻 play()，与原生触摸互补，不写任何全局状态、不改倍速。
                if (decision.statusText == "正在恢复播放…" && parsed.paused && !parsed.ended && parsed.muted) {
                    wv.evaluateJavascript(ZhihuishuViewModel.buildMutedResumeScript(), null)
                }
                playerStatus = parsed.copy(
                    quizVisible = parsed.quiz.visible,
                    quizAttempt = decision.quizAttempt,
                    quizTotal = decision.quizTotal,
                    solvedCount = decision.state.solvedCount,
                    nextCount = decision.state.nextCount,
                    statusText = decision.statusText
                )
            }
        }
    }

    BaseCourseWebScreen(
        title = title,
        url = url.ifBlank { CampusEndpoints.ZHIHUISHU_HOME_URL },
        onBack = onBack,
        cookieHosts = CampusEndpoints.ZHIHUISHU_HOSTS.toList(),
        // 与登录页统一使用移动端 Chrome UA：桌面 UA 会在 PC 门户与 onlinestuh5 之间
        // 来回互跳，导致「刚登录成功又被踢回 passport」。
        userAgent = CampusEndpoints.MOBILE_BROWSER_USER_AGENT,
        jsScriptsOnPageFinished = listOf(
            // 移动端 H5 页面自带正确 viewport，不再执行桌面 1280px 视口改写。
            ZhihuishuViewModel.buildPlaybackHelperScript(currentMute, currentRate)
        ),
        // 进入学习页绝不能清 Cookie：passport 与各学习子域共用同一份会话。
        clearCookiesOnDispose = false,
        onWebViewReady = { webViewRef.value = it },
        onPageFinishedCallback = { webView ->
            webViewRef.value = webView
            // 学习域真正加载完成后，把 WebView 里的全量子域 Cookie 同步回加密库，
            // 保证 passport / onlineweb / studyvideoh5 / coursehome 的会话一致。
            val finishedUrl = webView.url.orEmpty()
            if (ZhihuishuWebViewPolicy.isLearningLandingUrl(finishedUrl)) {
                val now = SystemClock.elapsedRealtime()
                if (now - lastCookieSyncAt >= COOKIE_SYNC_INTERVAL_MS) {
                    lastCookieSyncAt = now
                    extractScope.launch { syncZhihuishuSessionCookies() }
                }
            }
            // Vue SPA 异步渲染：三次只读 DOM 采集改为一个可取消的协程任务。
            // 新页面加载前先取消上一次未跑完的采集，页面退出时随 DisposableEffect 一并取消。
            extractJob?.cancel()
            extractJob = extractScope.launch {
                for (delayMs in listOf(1500L, 1500L, 2000L)) {
                    delay(delayMs)
                    // 每次执行 JS 前校验 WebView 仍然存活且已挂载，杜绝访问已销毁实例。
                    val wv = webViewRef.value
                    if (wv == null || !wv.isAttachedToWindow) return@launch
                    wv.evaluateJavascript(ZhihuishuRepository.DOM_EXTRACT_SCRIPT) { raw ->
                        if (!raw.isNullOrBlank() && raw != "null") {
                            AppContainer.zhihuishuRepository.updateFromDomJson(raw)
                        }
                    }
                }
            }
        },
        bottomBar = { webView ->
            ZhihuishuAutoWatchControlBar(
                status = playerStatus,
                autoNext = currentAutoNext,
                autoQuiz = currentAutoQuiz,
                autoMute = currentMute,
                playbackRate = currentRate,
                onTogglePlayPause = {
                    val wv = webView ?: webViewRef.value
                    wv?.evaluateJavascript(wrapIframeJs(ZhihuishuViewModel.buildTogglePlayPauseScript()), null)
                },
                onNextLesson = {
                    val wv = webView ?: webViewRef.value
                    wv?.evaluateJavascript(wrapIframeJs(ZhihuishuViewModel.buildTriggerNextLessonScript()), null)
                },
                onToggleAutoNext = { currentAutoNext = !currentAutoNext },
                onToggleAutoQuiz = { currentAutoQuiz = !currentAutoQuiz },
                onToggleMute = {
                    currentMute = !currentMute
                    applyJs(webView ?: webViewRef.value, currentMute, currentRate)
                },
                onCycleRate = {
                    val idx = rateOptions.indexOfFirst { abs(it - currentRate) < 0.01f }
                    val nextRate = rateOptions[(idx + 1) % rateOptions.size]
                    currentRate = nextRate
                    applyJs(webView ?: webViewRef.value, currentMute, nextRate)
                },
                onFloating = { startFloating() }
            )
        },
        actions = { webView ->
            TextButton(onClick = { startFloating() }) { Text("悬浮") }
            IconButton(
                onClick = {
                    currentMute = !currentMute
                    applyJs(webView, currentMute, currentRate)
                }
            ) {
                Icon(
                    imageVector = if (currentMute) {
                        Icons.AutoMirrored.Filled.VolumeOff
                    } else {
                        Icons.AutoMirrored.Filled.VolumeUp
                    },
                    contentDescription = if (currentMute) "取消静音" else "静音"
                )
            }
            TextButton(
                onClick = {
                    val idx = rateOptions.indexOfFirst { abs(it - currentRate) < 0.01f }
                    val nextRate = rateOptions[(idx + 1) % rateOptions.size]
                    currentRate = nextRate
                    applyJs(webView, currentMute, nextRate)
                }
            ) {
                Text("${currentRate}x")
            }
        }
    )
}

/**
 * 原生触摸派发工具：通过 ACTION_DOWN / ACTION_UP MotionEvent 触发 WebView 真实触摸，
 * 页面 JS 收到的事件 isTrusted === true。带 ±2px 随机偏移与 45~75ms 按压延迟，
 * 连续两点之间留 120~180ms 间隔，避免 Vue 多选框来不及响应。
 */
internal class NativeTouchDispatcher {
    private val handler = Handler(Looper.getMainLooper())

    fun dispatchSequence(webView: WebView, points: List<Pair<Float, Float>>) {
        handler.post {
            val maxX = (webView.width - 1).toFloat().coerceAtLeast(1f)
            val maxY = (webView.height - 1).toFloat().coerceAtLeast(1f)
            var delay = 0L
            for ((px, py) in points) {
                // 随机偏移后必须钳制在 WebView 可视区域内，避免落在边界外漏点。
                val x = (px + Random.nextDouble(-2.0, 2.0).toFloat()).coerceIn(1f, maxX)
                val y = (py + Random.nextDouble(-2.0, 2.0).toFloat()).coerceIn(1f, maxY)
                val upDelay = Random.nextLong(45L, 76L)
                val downDelay = delay
                // 按各自的 delay 依次在 UI 线程派发 ACTION_DOWN；同一对 DOWN/UP 共享 downTime。
                handler.postDelayed({
                    val downTime = SystemClock.uptimeMillis()
                    val down = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, x, y, 0)
                    runCatching { webView.dispatchTouchEvent(down) }
                    down.recycle()
                    handler.postDelayed({
                        val up = MotionEvent.obtain(
                            downTime, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, x, y, 0
                        )
                        runCatching { webView.dispatchTouchEvent(up) }
                        up.recycle()
                    }, upDelay)
                }, downDelay)
                // 上一点 ACTION_UP 到本点 ACTION_DOWN 之间留 120~180ms。
                delay += upDelay + Random.nextLong(120L, 181L)
            }
        }
    }

    fun dispose() {
        handler.removeCallbacksAndMessages(null)
    }
}

@Composable
private fun ZhihuishuAutoWatchControlBar(
    status: ZhihuishuPlayerStatus,
    autoNext: Boolean,
    autoQuiz: Boolean,
    autoMute: Boolean,
    playbackRate: Float,
    onTogglePlayPause: () -> Unit,
    onNextLesson: () -> Unit,
    onToggleAutoNext: () -> Unit,
    onToggleAutoQuiz: () -> Unit,
    onToggleMute: () -> Unit,
    onCycleRate: () -> Unit,
    onFloating: () -> Unit
) {
    Surface(
        tonalElevation = 3.dp,
        shadowElevation = 6.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val dotColor = when {
                    status.quizVisible -> WarningAmber
                    status.hasVideo && !status.paused -> ActionGreen
                    else -> MaterialTheme.colorScheme.outline
                }
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(dotColor)
                )
                Text(
                    text = buildString {
                        append(status.statusText.ifBlank { "挂课助手就绪" })
                        if (status.hasVideo && status.durationSec > 0) {
                            append(" · ")
                            append(formatMediaSec(status.currentTimeSec))
                            append("/")
                            append(formatMediaSec(status.durationSec))
                        }
                    },
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (status.solvedCount > 0) {
                    Text(
                        "过题 ${status.solvedCount}",
                        style = MaterialTheme.typography.labelSmall,
                        color = ActionGreen,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                if (status.nextCount > 0) {
                    Text(
                        "切课 ${status.nextCount}",
                        style = MaterialTheme.typography.labelSmall,
                        color = CourseBlue,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                IconButton(
                    onClick = onTogglePlayPause,
                    modifier = Modifier.size(34.dp)
                ) {
                    Icon(
                        imageVector = if (status.hasVideo && !status.paused) Icons.Default.Pause else Icons.Default.PlayArrow,
                        contentDescription = if (status.hasVideo && !status.paused) "暂停" else "播放",
                        modifier = Modifier.size(20.dp)
                    )
                }
                IconButton(
                    onClick = onNextLesson,
                    modifier = Modifier.size(34.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.SkipNext,
                        contentDescription = "下一集",
                        modifier = Modifier.size(20.dp)
                    )
                }
                HudToggleChip(
                    label = if (autoNext) "连播开" else "连播关",
                    active = autoNext,
                    onClick = onToggleAutoNext,
                    modifier = Modifier.weight(1f)
                )
                HudToggleChip(
                    label = if (autoQuiz) "弹题开" else "弹题关",
                    active = autoQuiz,
                    onClick = onToggleAutoQuiz,
                    modifier = Modifier.weight(1f)
                )
                HudToggleChip(
                    label = if (autoMute) "静音" else "有声",
                    active = autoMute,
                    onClick = onToggleMute,
                    modifier = Modifier.weight(0.85f)
                )
                HudToggleChip(
                    label = "${playbackRate}x",
                    active = playbackRate > 1.01f,
                    onClick = onCycleRate,
                    modifier = Modifier.weight(0.85f)
                )
                HudToggleChip(
                    label = "悬浮",
                    active = false,
                    onClick = onFloating,
                    modifier = Modifier.weight(0.85f)
                )
            }
        }
    }
}

@Composable
private fun HudToggleChip(
    label: String,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(
                if (active) MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1
        )
    }
}

private fun formatMediaSec(sec: Int): String {
    val s = sec.coerceAtLeast(0)
    val m = s / 60
    val r = s % 60
    return "%02d:%02d".format(m, r)
}

/** 学习页 Cookie 回写节流：频繁 SPA 路由切换时避免重复写库。 */
private const val COOKIE_SYNC_INTERVAL_MS = 5_000L

/**
 * 把 WebView 中智慧树全部相关子域的会话 Cookie 同步回加密库。
 *
 * 只覆盖 [CampusEndpoints.ZHIHUISHU_HOSTS]（passport / 学堂 / H5 视频 / 课程主页……），
 * 且仅在确实存在会话 Cookie 时写入，避免把登出后的空状态覆盖掉有效凭据。
 */
private suspend fun syncZhihuishuSessionCookies() {
    val manager = CookieManager.getInstance()
    runCatching { manager.flush() }
    val cookieByHost = linkedMapOf<String, String>()
    for (host in CampusEndpoints.ZHIHUISHU_HOSTS) {
        val raw = runCatching { manager.getCookie("https://$host/") }.getOrNull()
        if (!raw.isNullOrBlank()) cookieByHost[host] = raw
    }
    if (cookieByHost.isEmpty()) return
    val names = cookieByHost.values
        .flatMap { ZhihuishuWebViewPolicy.cookieNamesOf(it) }
        .toSet()
    if (names.none { it in CampusEndpoints.ZHIHUISHU_LOGIN.requiredAnyCookieNames }) return
    withContext(Dispatchers.IO) {
        runCatching {
            AppContainer.authRepository.saveLoginCookies(
                systemId = CampusEndpoints.SYSTEM_ZHIHUISHU,
                primaryHost = CampusEndpoints.ZHIHUISHU_LOGIN.primaryHost,
                cookieByHost = cookieByHost,
                pathByHost = mapOf(CampusEndpoints.ZHIHUISHU_LOGIN.primaryHost to "/")
            )
        }
    }
}
