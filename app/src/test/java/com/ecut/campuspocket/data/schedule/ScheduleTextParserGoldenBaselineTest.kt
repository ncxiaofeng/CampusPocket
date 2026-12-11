package com.ecut.campuspocket.data.schedule

import com.google.gson.JsonElement
import com.google.gson.JsonParser
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * ScheduleTextParser 的「黄金样本基线」测试。
 *
 * 样本来自 `app/src/test/resources/exam-import-samples/cases.json`，均为真实场景
 * （无表头表格、合并单元格填充、一场考试多个教室、单元格内两个地点、课程名折行、
 * 借用表这类非考试内容、制表符分隔的 Excel 展开文本、群文字通知）。
 *
 * 设计目标：这是**基线**而不是维修单。当前解析器仍有不少不准确的场景，因此默认
 * （非严格模式）下无论样本通过与否测试都保持绿色，只把每个 case 的通过/失败、
 * 实际输出与逐字段差异写入 `app/build/reports/exam-import-baseline.md`，并在
 * 测试标准输出打印总览。需要把差异变成红灯时，设置系统属性或环境变量
 * `EXAM_BASELINE_STRICT=true` 再运行本测试即可。
 *
 * 断言约定：
 * - 仅比对 `expected` 中实际写出的字段（`seatNo: ""` 之类的空串同样会被断言）；
 * - `expected` 为空数组表示「应当不产出任何草稿」；
 * - 一场考试多个考场时解析器会拆成多条草稿（每条一个 room），
 *   匹配策略为：先按 room 精确匹配尚未使用的草稿，匹配不到时回退到同索引，
 *   再回退到任意尚未使用的草稿（该策略同时写进报告）。
 * - JSON 使用 Gson（`com.google.code.gson:gson` 已随 `converter-gson` 进入
 *   app 的编译/测试类路径，多个既有单测已在用），不使用 Android 的
 *   `org.json`（JVM 单测中是 stub）。
 */
class ScheduleTextParserGoldenBaselineTest {

    @Test
    fun `golden samples baseline for ScheduleTextParser`() {
        val strict = isStrictModeEnabled()
        val cases = loadCases()
        check(cases.isNotEmpty()) { "黄金样本 cases.json 未加载到任何 case" }

        val results = cases.map { case -> evaluateCase(case) }
        val passed = results.count { it.passed }
        val failed = results.size - passed

        val reportFile = resolveReportFile()
        val report = buildReport(results, strict)
        reportFile.parentFile?.mkdirs()
        reportFile.writeText(report, Charsets.UTF_8)

        printSummary(results, passed, failed, strict, reportFile)

        if (strict && failed > 0) {
            val failedIds = results.filterNot { it.passed }.joinToString(", ") { it.case.id }
            fail(
                "严格模式（EXAM_BASELINE_STRICT=true）：${failed}/${results.size} 个黄金样本未通过 " +
                    "[$failedIds]，差异明细见 ${reportFile.absolutePath}"
            )
        }
    }

    // ------------------------------------------------------------------
    // 样本加载
    // ------------------------------------------------------------------

    private fun loadCases(): List<GoldenCase> {
        val stream = javaClass.classLoader?.getResourceAsStream(RESOURCE_PATH)
            ?: error("找不到测试资源 $RESOURCE_PATH，请确认 app/src/test/resources 已参与单测类路径")
        val json = stream.use { input ->
            input.reader(Charsets.UTF_8).readText()
        }
        val root = JsonParser.parseString(json).asJsonObject
        val array = root.getAsJsonArray("cases")
            ?: error("cases.json 缺少 cases 数组")
        return array.map { element -> parseCase(element) }
    }

    private fun parseCase(element: JsonElement): GoldenCase {
        val obj = element.asJsonObject
        val id = obj.get("id")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
        require(id.isNotEmpty()) { "cases.json 中存在缺少 id 的 case" }

        val referenceDate = LocalDate.parse(obj.get("referenceDate").asString.trim())
        val input = obj.get("input").asString
        val source = obj.get("source")?.takeIf { !it.isJsonNull }?.asString.orEmpty()

        val expected = obj.getAsJsonArray("expected").map { expectedElement ->
            val fields = LinkedHashMap<String, String>()
            for ((name, value) in expectedElement.asJsonObject.entrySet()) {
                require(name in FIELD_READERS) {
                    "case $id 的 expected 含测试不认识的字段 `$name`（可用字段：${FIELD_READERS.keys.joinToString()}）"
                }
                fields[name] = canonicalExpectedValue(value)
            }
            fields
        }

        return GoldenCase(
            id = id,
            source = source,
            referenceDate = referenceDate,
            input = input,
            expected = expected
        )
    }

    /**
     * 把 expected 中的 JSON 标量转成与 Kotlin toString 可比对的规范字符串：
     * 数字 `3` -> `"3"`、布尔 `true` -> `"true"`、字符串保持原样。
     */
    private fun canonicalExpectedValue(value: JsonElement): String {
        if (value.isJsonNull) return ""
        if (!value.isJsonPrimitive) return value.toString()
        val primitive = value.asJsonPrimitive
        return when {
            primitive.isBoolean -> primitive.asBoolean.toString()
            primitive.isNumber -> {
                val asLong = primitive.asLong
                if (primitive.asDouble == asLong.toDouble()) asLong.toString() else primitive.asString
            }
            else -> primitive.asString
        }
    }

    // ------------------------------------------------------------------
    // 执行 + 比对
    // ------------------------------------------------------------------

    private fun evaluateCase(case: GoldenCase): CaseResult {
        var parseError: String? = null
        val drafts: List<ParsedScheduleDraft> = try {
            ScheduleTextParser.parse(
                rawText = case.input,
                referenceDate = case.referenceDate,
                defaultKindHint = null
            )
        } catch (e: Exception) {
            parseError = "${e.javaClass.simpleName}: ${e.message}"
            emptyList()
        }

        val comparisons = matchAndCompare(case.expected, drafts)
        val matchedActuals = comparisons.mapNotNull { it.actual }
        val extraDrafts = drafts.filterNot { matchedActuals.contains(it) }

        val failures = mutableListOf<String>()
        if (parseError != null) {
            failures += "解析抛出异常：$parseError"
        }
        if (case.expected.isEmpty() && drafts.isNotEmpty()) {
            failures += "期望无草稿，实际产生 ${drafts.size} 条"
        }
        if (case.expected.isNotEmpty() && drafts.isEmpty() && parseError == null) {
            failures += "未解析出任何草稿（期望 ${case.expected.size} 条）"
        }
        comparisons.forEach { comparison ->
            if (comparison.actual == null) {
                failures += "expected[${comparison.index}] 未匹配到实际草稿"
            }
        }
        if (extraDrafts.isNotEmpty()) {
            failures += "多出 ${extraDrafts.size} 条 expected 未列出的草稿"
        }

        return CaseResult(
            case = case,
            drafts = drafts,
            comparisons = comparisons,
            extraDrafts = extraDrafts,
            failures = failures,
            parseError = parseError
        )
    }

    /**
     * 匹配策略（报告里也会写明）：
     * 1. expected 写了 room 时，优先找 room 完全相同的未使用草稿；
     * 2. 否则回退到与 expected 相同下标的草稿；
     * 3. 再回退到任意一条未使用的草稿；
     * 4. 都没有则视为缺失。
     *
     * 选择原因：多考场样本中解析器可能把某个考场拆错/写错（此时下标仍然对得上），
     * 也可能只产出部分考场（此时 room 精确匹配能抓住对应关系），两级回退比纯下标
     * 或纯 room 都更稳。
     */
    private fun matchAndCompare(
        expectedList: List<Map<String, String>>,
        drafts: List<ParsedScheduleDraft>
    ): List<DraftComparison> {
        val used = BooleanArray(drafts.size)
        val comparisons = mutableListOf<DraftComparison>()

        fun findUnused(predicate: (Int) -> Boolean): Int? {
            for (i in drafts.indices) {
                if (!used[i] && predicate(i)) return i
            }
            return null
        }

        expectedList.forEachIndexed { index, expected ->
            val expectedRoom = expected["room"]?.trim().orEmpty()
            val byRoom = if (expectedRoom.isNotEmpty()) {
                findUnused { drafts[it].room.trim() == expectedRoom }
            } else {
                null
            }
            val byIndex = findUnused { it == index }
            val actualIdx = byRoom ?: byIndex ?: findUnused { true }
            val actual = actualIdx?.let { idx ->
                used[idx] = true
                drafts[idx]
            }
            comparisons += DraftComparison(
                index = index,
                expected = expected,
                actual = actual,
                mismatches = fieldMismatches(expected, actual)
            )
        }
        return comparisons
    }

    private fun fieldMismatches(
        expected: Map<String, String>,
        actual: ParsedScheduleDraft?
    ): List<FieldMismatch> {
        if (actual == null) return emptyList()
        return expected.mapNotNull { (field, expectedValue) ->
            val reader = FIELD_READERS[field] ?: return@mapNotNull null
            val actualValue = reader(actual)?.toString().orEmpty().trim()
            if (actualValue == expectedValue.trim()) {
                null
            } else {
                FieldMismatch(field = field, expected = expectedValue, actual = actualValue)
            }
        }
    }

    // ------------------------------------------------------------------
    // 报告
    // ------------------------------------------------------------------

    private fun buildReport(results: List<CaseResult>, strict: Boolean): String {
        val passed = results.count { it.passed }
        val failed = results.size - passed
        val now = LocalDateTime.now(ZoneId.systemDefault())
            .format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))

        return buildString {
            appendLine("# 考试/加课文本解析黄金样本基线")
            appendLine()
            appendLine("- 生成时间：$now（${ZoneId.systemDefault().id}）")
            appendLine("- 被测入口：`ScheduleTextParser.parse(rawText, referenceDate, defaultKindHint = null)`")
            appendLine("- 样本文件：`app/src/test/resources/exam-import-samples/cases.json`（只读，未修改）")
            appendLine("- 严格模式（`EXAM_BASELINE_STRICT=true`）：${if (strict) "已开启（失败即测试红灯）" else "关闭（基线模式，测试保持绿灯）"}")
            appendLine("- 结果：**通过 $passed / ${results.size}**，失败 $failed")
            appendLine()
            appendLine("## 断言与匹配约定")
            appendLine()
            appendLine("- 仅比对 `expected` 中实际写出的字段，未写出的字段不做断言；`expected` 为空数组表示应无草稿。")
            appendLine("- 每个字段都先转成字符串再比较（数字 `3` 与 `\"3\"` 等价；`kind` 取 `ParsedItemKind.name`，如 `EXAM`）。")
            appendLine("- 一场考试多个考场时解析器应拆成多条草稿（每条一个 room）。匹配顺序：")
            appendLine("  1. expected 写了 room 时，优先匹配 room 完全相同的未使用草稿；")
            appendLine("  2. 否则回退到同下标的草稿；")
            appendLine("  3. 再回退到任意未使用的草稿；都没有则视为缺失。")
            appendLine("- 除逐字段比对外，还检查草稿条数：缺失匹配或多出 expected 未列出的草稿都记为失败。")
            appendLine("- 本测试是基线：默认模式下失败只写入本报告与测试日志，不会让构建失败。")
            appendLine()
            appendLine("## Case 总览")
            appendLine()
            appendLine("| case | 场景 | 期望条数 | 实际条数 | 差异数 | 结果 |")
            appendLine("| --- | --- | ---: | ---: | ---: | --- |")
            results.forEach { result ->
                appendLine(
                    "| ${escapeCell(result.case.id)} " +
                        "| ${escapeCell(result.case.source)} " +
                        "| ${result.case.expected.size} " +
                        "| ${result.drafts.size} " +
                        "| ${result.diffCount} " +
                        "| ${if (result.passed) "✅ 通过" else "❌ 失败"} |"
                )
            }
            appendLine()
            appendLine("## Case 详情")
            appendLine()
            results.forEach { result -> appendCaseDetail(result) }
            appendLine("---")
            appendLine()
            appendLine("说明：本报告由 `ScheduleTextParserGoldenBaselineTest` 每次运行时重写，位于 `app/build/reports/`，属于构建产物，不入库。")
        }
    }

    private fun StringBuilder.appendCaseDetail(result: CaseResult) {
        val case = result.case
        appendLine("### ${case.id} — ${if (result.passed) "✅ 通过" else "❌ 失败"}")
        appendLine()
        appendLine("- 场景：${case.source.ifBlank { "未提供" }}")
        appendLine("- referenceDate：`${case.referenceDate}`")
        appendLine("- 期望草稿数：${case.expected.size} / 实际草稿数：${result.drafts.size}")
        appendLine("- 状态：${if (result.passed) "通过" else "失败"}")
        if (result.passed) {
            appendLine("- 差异：无（仅断言 expected 中列出的字段）")
        } else {
            appendLine("- 差异：")
            if (result.failures.isNotEmpty()) {
                result.failures.forEach { appendLine("  - $it") }
            }
            result.comparisons.forEach { comparison ->
                // 缺失草稿已在 failures 中统一列出，这里只展示已匹配草稿的字段差异，避免重复。
                comparison.actual?.let { actual ->
                    comparison.mismatches.forEach { mismatch ->
                        appendLine(
                            "  - expected[${comparison.index}].${mismatch.field}：" +
                                "期望 `${inlineCode(mismatch.expected)}`，实际 `${inlineCode(mismatch.actual)}`"
                        )
                    }
                }
            }
        }
        appendLine()
        appendLine("实际输出（${result.drafts.size} 条）：")
        appendLine()
        appendLine("```text")
        if (result.drafts.isEmpty()) {
            appendLine("（无）")
        } else {
            result.drafts.forEachIndexed { index, draft -> appendLine(formatDraft(index, draft)) }
        }
        appendLine("```")
        appendLine()
        appendLine("输入（${case.input.length} 字符，最多展示 400）：")
        appendLine()
        appendLine("```text")
        appendLine(inputPreview(case.input))
        appendLine("```")
        appendLine()
    }

    private fun formatDraft(index: Int, draft: ParsedScheduleDraft): String {
        val snippet = draft.rawSnippet.replace("\n", "\\n")
        return buildString {
            append("[$index] kind=${draft.kind.name}")
            append(", title=${draft.title}")
            append(", campus=${orDash(draft.campus)}")
            append(", room=${orDash(draft.room)}")
            append(", teacher=${orDash(draft.teacher)}")
            append(", dayOfWeek=${draft.dayOfWeek}")
            append(", startPeriod=${draft.startPeriod}")
            append(", endPeriod=${draft.endPeriod}")
            append(", weeksSpec=${orDash(draft.weeksSpec)}")
            append(", examDate=${orDash(draft.examDate)}")
            append(", startClock=${orDash(draft.startClock)}")
            append(", endClock=${orDash(draft.endClock)}")
            append(", examType=${draft.examType}")
            append(", seatNo=${orDash(draft.seatNo)}")
            append(", note=${orDash(draft.note)}")
            append(", rawSnippet=${snippet.take(100)}")
        }
    }

    private fun orDash(value: String): String = if (value.isBlank()) "-" else value

    private fun inputPreview(input: String): String {
        val preview = input.take(400)
        return if (input.length > 400) "$preview…" else preview
    }

    private fun inlineCode(value: String): String {
        val safe = value.ifEmpty { "(空)" }
        return safe.replace("`", "\\`")
    }

    private fun escapeCell(value: String): String =
        value.replace("\n", " ").replace("|", "\\|")

    private fun printSummary(
        results: List<CaseResult>,
        passed: Int,
        failed: Int,
        strict: Boolean,
        reportFile: File
    ) {
        val lines = mutableListOf<String>()
        lines += "===== ScheduleTextParser 黄金样本基线 ====="
        lines += "严格模式(EXAM_BASELINE_STRICT): ${if (strict) "ON" else "OFF（默认；设为 true 可让失败 case 断言失败）"}"
        lines += "总览: 通过 $passed/${results.size}，失败 $failed"
        results.forEach { result ->
            lines += " - ${result.case.id}: ${if (result.passed) "PASS" else "FAIL(${result.diffCount} 处差异)"}"
        }
        lines += "报告: ${reportFile.absolutePath}"
        val summary = lines.joinToString("\n")
        println(summary)
    }

    // ------------------------------------------------------------------
    // 环境相关
    // ------------------------------------------------------------------

    private fun isStrictModeEnabled(): Boolean =
        listOf(System.getProperty(STRICT_FLAG), System.getenv(STRICT_FLAG))
            .filterNotNull()
            .any { it.trim().equals("true", ignoreCase = true) || it.trim() == "1" }

    private fun resolveReportFile(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".").absoluteFile
        while (dir != null) {
            if (File(dir, "src/main/AndroidManifest.xml").isFile) {
                return File(dir, "build/reports/exam-import-baseline.md")
            }
            if (File(dir, "app/src/main/AndroidManifest.xml").isFile) {
                return File(dir, "app/build/reports/exam-import-baseline.md")
            }
            dir = dir.parentFile
        }
        return File(System.getProperty("user.dir") ?: ".", "build/reports/exam-import-baseline.md")
            .absoluteFile
    }

    // ------------------------------------------------------------------
    // 数据模型
    // ------------------------------------------------------------------

    private data class GoldenCase(
        val id: String,
        val source: String,
        val referenceDate: LocalDate,
        val input: String,
        val expected: List<Map<String, String>>
    )

    private data class DraftComparison(
        val index: Int,
        val expected: Map<String, String>,
        val actual: ParsedScheduleDraft?,
        val mismatches: List<FieldMismatch>
    )

    private data class FieldMismatch(
        val field: String,
        val expected: String,
        val actual: String
    )

    private data class CaseResult(
        val case: GoldenCase,
        val drafts: List<ParsedScheduleDraft>,
        val comparisons: List<DraftComparison>,
        val extraDrafts: List<ParsedScheduleDraft>,
        val failures: List<String>,
        val parseError: String?
    ) {
        val diffCount: Int
            get() = failures.size + comparisons.sumOf { it.mismatches.size }

        val passed: Boolean
            get() = failures.isEmpty() &&
                comparisons.all { it.actual != null && it.mismatches.isEmpty() } &&
                extraDrafts.isEmpty()
    }

    companion object {
        private const val RESOURCE_PATH = "exam-import-samples/cases.json"
        private const val STRICT_FLAG = "EXAM_BASELINE_STRICT"

        private val FIELD_READERS: Map<String, (ParsedScheduleDraft) -> Any?> = mapOf(
            "kind" to { draft -> draft.kind.name },
            "title" to { draft -> draft.title },
            "campus" to { draft -> draft.campus },
            "room" to { draft -> draft.room },
            "teacher" to { draft -> draft.teacher },
            "dayOfWeek" to { draft -> draft.dayOfWeek },
            "startPeriod" to { draft -> draft.startPeriod },
            "endPeriod" to { draft -> draft.endPeriod },
            "weeksSpec" to { draft -> draft.weeksSpec },
            "examDate" to { draft -> draft.examDate },
            "startClock" to { draft -> draft.startClock },
            "endClock" to { draft -> draft.endClock },
            "examType" to { draft -> draft.examType },
            "seatNo" to { draft -> draft.seatNo },
            "note" to { draft -> draft.note },
            "selected" to { draft -> draft.selected },
            "rawSnippet" to { draft -> draft.rawSnippet }
        )
    }
}