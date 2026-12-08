package com.ecut.campuspocket.ui.components

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.ecut.campuspocket.R
import com.ecut.campuspocket.data.local.CourseEntity
import com.ecut.campuspocket.data.local.ExamEntity
import com.ecut.campuspocket.data.schedule.IcsExporter
import com.ecut.campuspocket.data.schedule.ScheduleDayAdjustment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

/**
 * 「导出日历 (.ics)」弹窗。
 *
 * ## 交互设计要点
 *
 * 1. **先说明再导出**：`.ics` 对普通用户是陌生概念，弹窗里必须写清「会导出哪些内容、
 *    调休/放假已经生效、可以导入任何日历应用」，否则用户会以为这是在导出 CSV；
 * 2. **导出在主线程之外**：`prepareShareIntent` 会逐日展开整个学期（约 140 天 × N 节课）
 *    并写文件，放在主线程会明显卡顿。这里走 `Dispatchers.IO`；
 * 3. **无日历应用不崩溃**：部分精简 ROM 上没有任何能处理 `text/calendar` 的应用，
 *    `createChooser` 会抛 `ActivityNotFoundException`。捕获后改成友好提示；
 * 4. **空内容也能明确告知**：一节可导出的课与考试都没有时提示「暂无可导出的内容」，
 *    而不是让用户点了一个「什么都没发生」的按钮。
 */
@Composable
fun IcsExportDialog(
    courses: List<CourseEntity>,
    exams: List<ExamEntity>,
    adjustments: List<ScheduleDayAdjustment>,
    courseLeadMinutes: Int,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var statusText by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(stringRes(R.string.ics_export_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = stringRes(R.string.ics_export_description),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "课程 ${courses.size} 条 · 考试 ${exams.size} 条 · 调休规则 ${adjustments.size} 条",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold
                )
                statusText?.let { text ->
                    Text(
                        text = text,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        textAlign = TextAlign.Start,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !busy,
                modifier = Modifier.testTag("ics_export_confirm"),
                onClick = {
                    busy = true
                    statusText = null
                    scope.launch {
                        val message = exportAndShare(
                            context = context,
                            courses = courses,
                            exams = exams,
                            adjustments = adjustments,
                            courseLeadMinutes = courseLeadMinutes
                        )
                        statusText = message
                        busy = false
                    }
                }
            ) { Text(if (busy) "生成中…" else stringRes(R.string.ics_export_action)) }
        },
        dismissButton = {
            TextButton(enabled = !busy, onClick = onDismiss) { Text("取消") }
        }
    )
}

/**
 * 执行导出 + 拉起系统分享。
 *
 * @return 面向用户的单行结果文案（永远不返回 `null`，也永远不抛异常）。
 */
suspend fun exportAndShare(
    context: Context,
    courses: List<CourseEntity>,
    exams: List<ExamEntity>,
    adjustments: List<ScheduleDayAdjustment>,
    courseLeadMinutes: Int
): String = withContext(Dispatchers.IO) {
    // 先从「今天」截断：已经过去的课导进日历没有意义，反而会把用户的日历塞满历史
    val fromDate = LocalDate.now()
    val result = runCatching {
        IcsExporter.prepareShareIntent(
            context = context,
            courses = courses,
            exams = exams,
            adjustments = adjustments,
            options = IcsExporter.defaultOptions(
                fromDate = fromDate,
                courseLeadMinutes = courseLeadMinutes
            )
        )
    }.getOrElse { error ->
        return@withContext context.getString(
            R.string.ics_export_failed,
            error.message ?: error::class.java.simpleName
        )
    }

    if (result.eventCount <= 0) {
        return@withContext context.getString(R.string.ics_export_empty)
    }

    val chooser = Intent.createChooser(result.intent, context.getString(R.string.ics_export_share_title))
    // 从非 Activity Context 启动 chooser 必须带 NEW_TASK
    chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    val launched = runCatching { context.startActivity(chooser) }.isSuccess
    if (!launched) {
        // 部分精简 ROM 上没有能处理 text/calendar 的应用
        return@withContext context.getString(R.string.ics_export_no_app)
    }
    context.getString(
        R.string.ics_export_success,
        result.eventCount,
        result.courseEventCount,
        result.examEventCount
    )
}

@Composable
private fun stringRes(id: Int): String = stringResource(id)

/**
 * 读取用户偏好里的「课前提醒提前量」，作为 `.ics` 课程事件的 `VALARM` 提前量。
 *
 * 与实况胶囊 / 后台巡检共用同一份偏好：用户在设置里把提前量改成 10 分钟，
 * 导出的日历提醒也必须是 10 分钟，否则「App 提前 10 分钟提醒、日历却提前 20 分钟」
 * 会让人以为两边数据不同步。
 *
 * 容器未初始化（极端冷启动路径）时回退到 [IcsExporter.DEFAULT_COURSE_LEAD_MINUTES]。
 */
fun readCourseLeadMinutes(): Int = runCatching {
    com.ecut.campuspocket.AppContainer.preferences.courseRemindLeadMinutes
}.getOrDefault(IcsExporter.DEFAULT_COURSE_LEAD_MINUTES)
