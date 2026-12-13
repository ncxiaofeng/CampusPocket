package com.ecut.campuspocket.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ecut.campuspocket.data.grades.GpaSimulator
import com.ecut.campuspocket.data.local.GradeEntity
import com.ecut.campuspocket.ui.components.AppCard
import com.ecut.campuspocket.ui.components.ChoiceChip
import com.ecut.campuspocket.ui.components.IconBadge
import com.ecut.campuspocket.ui.components.SectionHeader
import com.ecut.campuspocket.ui.components.ThinDivider
import com.ecut.campuspocket.ui.liquid.liquidModalSheetContainerColor
import com.ecut.campuspocket.ui.theme.CourseBlue
import com.ecut.campuspocket.ui.theme.ErrorRed
import com.ecut.campuspocket.ui.theme.TealPrimary

@Composable
fun GradesScreen(
    onBack: () -> Unit,
    onOpenLogin: () -> Unit,
    viewModel: GradesViewModel = viewModel(factory = GradesViewModel.Factory)
) {
    val grades by viewModel.grades.collectAsStateWithLifecycle()
    val simulating = viewModel.isSimulationMode
    val overrides = viewModel.scoreOverrides
    val hypothetical = viewModel.hypotheticalCourses
    // 读取内存态的模拟结果：本行同时订阅真实成绩、覆盖分与假设课程三份状态。
    val result = viewModel.simulationResult

    val groups = remember(grades) {
        grades.groupBy { it.term.ifBlank { "未知学期" } }.toList()
    }
    var scoreEditorKey by remember { mutableStateOf<String?>(null) }
    val editing = scoreEditorKey?.let { key -> grades.firstOrNull { it.key == key } }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 8.dp, end = 10.dp, top = 8.dp, bottom = 2.dp),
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
            Text("成绩", style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.weight(1f))
            // 模拟算分开关：只在有成绩缓存时可用（没有真实成绩就没有可比对的基线）。
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "模拟算分",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (simulating) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    fontWeight = if (simulating) FontWeight.SemiBold else FontWeight.Normal
                )
                Spacer(Modifier.width(6.dp))
                Switch(
                    checked = simulating,
                    enabled = grades.isNotEmpty(),
                    onCheckedChange = { viewModel.applySimulationMode(it) }
                )
            }
            Spacer(Modifier.width(6.dp))
            TextButton(onClick = { viewModel.sync() }, enabled = !viewModel.isSyncing) {
                if (viewModel.isSyncing) {
                    CircularProgressIndicator(Modifier.size(15.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(6.dp))
                    Text("同步中")
                } else {
                    Text("同步")
                }
            }
        }

        if (viewModel.message != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = viewModel.message.orEmpty(),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (viewModel.needsLogin) ErrorRed else TealPrimary,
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

        if (grades.isEmpty() && !simulating) {
            EmptyGrades(onSync = { viewModel.sync() }, modifier = Modifier.weight(1f))
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                item {
                    if (simulating) {
                        SimulationSummaryCard(
                            result = result,
                            onReset = { viewModel.resetSimulation() },
                            onExit = { viewModel.applySimulationMode(false) }
                        )
                    } else {
                        SummaryCard(grades)
                    }
                }

                if (simulating) {
                    item {
                        AddHypotheticalCourseCard(
                            onAdd = { name, credit ->
                                viewModel.addHypotheticalCourse(name = name, credit = credit)
                            }
                        )
                    }
                    if (hypothetical.isNotEmpty()) {
                        item {
                            HypotheticalCoursesCard(
                                courses = hypothetical,
                                onToggle = { id, enabled ->
                                    viewModel.setHypotheticalEnabled(id, enabled)
                                },
                                onScore = { id, score -> viewModel.setHypotheticalScore(id, score) },
                                onCredit = { id, credit -> viewModel.setHypotheticalCredit(id, credit) },
                                onRemove = { id -> viewModel.removeHypotheticalCourse(id) }
                            )
                        }
                    }
                }

                groups.forEach { (term, termGrades) ->
                    item(key = "term_$term") {
                        Column {
                            SectionHeader(title = term, action = "${termGrades.size} 门")
                            Spacer(Modifier.height(10.dp))
                            AppCard(contentPadding = 0.dp) {
                                Column {
                                    termGrades.forEachIndexed { index, grade ->
                                        GradeRow(
                                            grade = grade,
                                            simulatedScore = if (simulating) overrides[grade.key] else null,
                                            onEditSimulation = if (simulating) {
                                                { scoreEditorKey = grade.key }
                                            } else {
                                                null
                                            },
                                            onClearSimulation = if (simulating && grade.key in overrides) {
                                                { viewModel.clearScoreOverride(grade.key) }
                                            } else {
                                                null
                                            }
                                        )
                                        if (index != termGrades.lastIndex) {
                                            ThinDivider(Modifier.padding(start = 16.dp))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                item {
                    Text(
                        text = if (simulating) {
                            "模拟算分只在内存中试算，不会修改本机成绩记录；退出模拟或重启应用即恢复真实数据。"
                        } else {
                            "成绩来自教务系统，只读缓存在本机；不同学期请以教务页面为准。"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.fillMaxWidth(),
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
    }

    if (editing != null) {
        ScoreAdjustDialog(
            title = editing.courseName,
            initialScore = overrides[editing.key] ?: currentScoreOf(editing),
            credit = editing.credit,
            realGpa = editing.gpa,
            onClear = editing.key in overrides,
            onDismiss = { scoreEditorKey = null },
            onConfirm = { score ->
                viewModel.setScoreOverride(editing.key, score)
                scoreEditorKey = null
            },
            onClearOverride = {
                viewModel.clearScoreOverride(editing.key)
                scoreEditorKey = null
            }
        )
    }
}

/** 已有成绩的真实分数：优先按教务给的 `score` 文本解析百分制数字，解析不出时用绩点反推。 */
private fun currentScoreOf(grade: GradeEntity): Double {
    grade.score.trim().toDoubleOrNull()?.let { raw ->
        if (raw.isFinite()) return raw.coerceIn(GpaSimulator.MIN_SCORE, GpaSimulator.MAX_SCORE)
    }
    // 五级制文本（优秀 / 良好 / …）走预设表；都没有就按绩点反推一个近似分数。
    GpaSimulator.levelToScore(grade.score)?.let { return it }
    val fromGpa = grade.gpa * 10.0 + 50.0
    return if (fromGpa.isFinite()) {
        fromGpa.coerceIn(GpaSimulator.MIN_SCORE, GpaSimulator.MAX_SCORE)
    } else {
        0.0
    }
}

@Composable
private fun SummaryCard(grades: List<GradeEntity>) {
    val totalCredit = grades.sumOf { it.credit }
    val weightedGpa = if (totalCredit > 0) {
        grades.sumOf { it.gpa * it.credit } / totalCredit
    } else {
        0.0
    }
    val passedCount = grades.count { it.passed }

    AppCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = "加权绩点",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "%.2f".format(weightedGpa),
                    style = MaterialTheme.typography.displaySmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = "已修 ${"%.1f".format(totalCredit)} 学分",
                    style = MaterialTheme.typography.titleSmall
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "通过 $passedCount / ${grades.size} 门",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.width(12.dp))
            IconBadge(text = "绩", color = TealPrimary, size = 44.dp)
        }
    }
}

/**
 * 模拟模式的实时对比摘要卡。
 *
 * 「当前 GPA → 模拟后 GPA」用箭头直接对比，差值单独着色（涨绿跌红），
 * 让用户一眼看出某门假设课程到底把绩点拉高还是拉低。
 */
@Composable
private fun SimulationSummaryCard(
    result: GpaSimulator.GpaSimulationResult,
    onReset: () -> Unit,
    onExit: () -> Unit
) {
    val rising = result.deltaGpa > 0.0001
    val falling = result.deltaGpa < -0.0001
    val accent = when {
        rising -> MaterialTheme.colorScheme.primary
        falling -> ErrorRed
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    AppCard(containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.06f)) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "模拟算分中",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.weight(1f))
                IconBadge(text = "算", color = CourseBlue, size = 34.dp)
            }
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    text = "%.2f".format(result.actualGpa),
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "→",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "%.2f".format(result.simulatedGpa),
                    style = MaterialTheme.typography.displaySmall,
                    fontWeight = FontWeight.Bold,
                    color = accent
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = GpaSimulator.formatDelta(result.deltaGpa),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = accent,
                    modifier = Modifier.padding(bottom = 6.dp)
                )
            }
            Spacer(Modifier.height(8.dp))
            Text(
                text = "学分 ${"%.1f".format(result.actualCredits)} → " +
                    "${"%.1f".format(result.simulatedCredits)} · 真实成绩全程只读",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = onReset, modifier = Modifier.weight(1f)) {
                    Text("一键重置")
                }
                Button(onClick = onExit, modifier = Modifier.weight(1f)) {
                    Text("退出模拟")
                }
            }
        }
    }
}

/** 「添加待出分假设课程」区块。 */
@Composable
private fun AddHypotheticalCourseCard(onAdd: (String, Double) -> Unit) {
    var name by remember { mutableStateOf("") }
    var creditText by remember { mutableStateOf("2") }

    AppCard {
        Column {
            Text(
                text = "添加待出分假设课程",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "假设「下学期这门课能考多少」，实时看绩点会变成什么样。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = name,
                onValueChange = { name = it.take(30) },
                label = { Text("课程名（可选）") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = creditText,
                onValueChange = { creditText = it.filter { ch -> ch.isDigit() || ch == '.' }.take(4) },
                label = { Text("学分") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(10.dp))
            Button(
                onClick = {
                    onAdd(name, creditText.toDoubleOrNull() ?: GradesViewModel.DEFAULT_HYPOTHETICAL_CREDIT)
                    name = ""
                    creditText = "2"
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("添加假设课程")
            }
        }
    }
}

/** 假设课程列表：勾选启用 / 预期分数滑杆 / 学分微调 / 删除。 */
@Composable
private fun HypotheticalCoursesCard(
    courses: List<GpaSimulator.SimulatedCourse>,
    onToggle: (String, Boolean) -> Unit,
    onScore: (String, Double) -> Unit,
    onCredit: (String, Double) -> Unit,
    onRemove: (String) -> Unit
) {
    AppCard(contentPadding = 0.dp) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "待出分假设课程",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = "${courses.count { it.enabled }} / ${courses.size} 已启用",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            ThinDivider()
            courses.forEachIndexed { index, course ->
                HypotheticalCourseRow(
                    course = course,
                    onToggle = { onToggle(course.id, it) },
                    onScore = { onScore(course.id, it) },
                    onCredit = { onCredit(course.id, it) },
                    onRemove = { onRemove(course.id) }
                )
                if (index != courses.lastIndex) {
                    ThinDivider(Modifier.padding(start = 16.dp))
                }
            }
        }
    }
}

@Composable
private fun HypotheticalCourseRow(
    course: GpaSimulator.SimulatedCourse,
    onToggle: (Boolean) -> Unit,
    onScore: (Double) -> Unit,
    onCredit: (Double) -> Unit,
    onRemove: () -> Unit
) {
    val gpa = GpaSimulator.scoreToGpa(course.score)
    Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = course.enabled, onCheckedChange = onToggle)
            Spacer(Modifier.width(4.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = course.name,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    color = if (course.enabled) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
                Text(
                    text = buildString {
                        append("预期 ${course.score.toInt()} 分 · 绩点 ${"%.1f".format(gpa)}")
                        append(" · 学分 ${"%.1f".format(course.credit)}")
                        if (!course.enabled) append(" · 未启用")
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            TextButton(
                onClick = onRemove,
                contentPadding = PaddingValues(horizontal = 6.dp)
            ) {
                Text("删除", color = ErrorRed, style = MaterialTheme.typography.labelSmall)
            }
        }
        Slider(
            value = course.score.toFloat(),
            onValueChange = { onScore(it.toDouble()) },
            valueRange = GpaSimulator.MIN_SCORE.toFloat()..GpaSimulator.MAX_SCORE.toFloat(),
            enabled = course.enabled
        )
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            GpaSimulator.LEVEL_PRESETS.forEach { (label, score) ->
                ChoiceChip(
                    text = label,
                    selected = course.score == score,
                    onClick = { onScore(score) }
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "学分",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.width(6.dp))
            listOf(1.0, 2.0, 3.0, 4.0, 6.0).forEach { credit ->
                Box(Modifier.padding(end = 6.dp)) {
                    ChoiceChip(
                        text = "%.1f".format(credit),
                        selected = course.credit == credit,
                        onClick = { onCredit(credit) }
                    )
                }
            }
        }
    }
}

@Composable
private fun GradeRow(
    grade: GradeEntity,
    simulatedScore: Double?,
    onEditSimulation: (() -> Unit)?,
    onClearSimulation: (() -> Unit)?
) {
    val simulatedGpa = simulatedScore?.let { GpaSimulator.scoreToGpa(it) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = grade.courseName,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 2
                )
                if (simulatedGpa != null) {
                    Spacer(Modifier.width(6.dp))
                    Box(
                        modifier = Modifier
                            .background(
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                                RoundedCornerShape(6.dp)
                            )
                            .padding(horizontal = 6.dp, vertical = 1.dp)
                    ) {
                        Text(
                            text = "已模拟",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
            Spacer(Modifier.height(3.dp))
            Text(
                text = buildString {
                    append("学分 ${"%.1f".format(grade.credit)}")
                    val shownGpa = simulatedGpa ?: grade.gpa
                    if (shownGpa > 0) append(" · 绩点 ${"%.1f".format(shownGpa)}")
                    if (grade.nature.isNotBlank()) append(" · ${grade.nature}")
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (onEditSimulation != null || onClearSimulation != null) {
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (onEditSimulation != null) {
                        TextButton(
                            onClick = onEditSimulation,
                            contentPadding = PaddingValues(horizontal = 0.dp)
                        ) {
                            Text(
                                text = if (simulatedScore != null) "调整模拟分" else "模拟微调",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                    if (onClearSimulation != null) {
                        Spacer(Modifier.width(8.dp))
                        TextButton(
                            onClick = onClearSimulation,
                            contentPadding = PaddingValues(horizontal = 0.dp)
                        ) {
                            Text(
                                text = "还原",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
        Spacer(Modifier.width(12.dp))
        Text(
            text = simulatedScore?.let { "${it.toInt()}" } ?: grade.score,
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            color = when {
                simulatedGpa != null && simulatedGpa <= 0.0 -> ErrorRed
                simulatedGpa != null -> MaterialTheme.colorScheme.primary
                grade.passed -> MaterialTheme.colorScheme.primary
                else -> ErrorRed
            }
        )
    }
}

/**
 * 已有课程的「临时分数」微调弹窗：滑杆 + 五级制快捷预设。
 *
 * 弹窗本身也是纯 UI 状态，确认后才调用 [GradesViewModel.setScoreOverride] 写入内存。
 */
@Composable
private fun ScoreAdjustDialog(
    title: String,
    initialScore: Double,
    credit: Double,
    realGpa: Double,
    onClear: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (Double) -> Unit,
    onClearOverride: () -> Unit
) {
    var score by remember { mutableFloatStateOf(initialScore.toFloat()) }
    // 保留两位小数：滑杆是连续量，直接显示 float 会出现 87.299995 这种脏数字。
    val displayScore = Math.round(score * 10f) / 10f
    val simulatedGpa = GpaSimulator.scoreToGpa(displayScore.toDouble())
    AlertDialog(
        onDismissRequest = onDismiss,
        // GPA 模拟弹窗沿用 MODAL_SHEET 的高可读托底：大段数字与滑杆绝不被折射拉弯。
        containerColor = liquidModalSheetContainerColor(),
        shape = RoundedCornerShape(28.dp),
        title = { Text("模拟分数 · $title") },
        text = {
            Column {
                Text(
                    text = "学分 ${"%.1f".format(credit)} · 真实绩点 ${"%.1f".format(realGpa)} · " +
                        "模拟绩点 ${"%.1f".format(simulatedGpa)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    text = "预期分数 ${displayScore.toInt()}",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Slider(
                    value = score,
                    onValueChange = { score = it },
                    valueRange = GpaSimulator.MIN_SCORE.toFloat()..GpaSimulator.MAX_SCORE.toFloat()
                )
                Spacer(Modifier.height(4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    GpaSimulator.LEVEL_PRESETS.forEach { (label, preset) ->
                        ChoiceChip(
                            text = label,
                            selected = displayScore.toDouble() == preset,
                            onClick = { score = preset.toFloat() }
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "仅用于试算，不会写入本机成绩。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(displayScore.toDouble()) }) { Text("应用") }
        },
        dismissButton = {
            Row {
                if (onClear) {
                    TextButton(onClick = onClearOverride) {
                        Text("还原", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text("取消", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    )
}

@Composable
private fun EmptyGrades(onSync: () -> Unit, modifier: Modifier = Modifier) {
    Box(modifier = modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        AppCard(modifier = Modifier.padding(horizontal = 24.dp)) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 12.dp)
            ) {
                IconBadge(text = "绩", color = TealPrimary, size = 54.dp)
                Spacer(Modifier.height(14.dp))
                Text("还没有成绩缓存", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "登录教务系统后点“同步”，成绩会加密缓存在本机。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(16.dp))
                Button(onClick = onSync) { Text("同步成绩") }
            }
        }
    }
}
