package com.ecut.campuspocket.data.schedule

import com.ecut.campuspocket.data.ClassTimes
import com.ecut.campuspocket.data.SemesterConfig
import java.time.LocalDate

/**
 * 「考试 / 加课」文本解析的表格结构化阶段（纯 JVM 逻辑，无 Android 依赖，可直接 JVM 单测）。
 *
 * 处理流程：
 * 1. 识别表头行，并按表头关键词确定每一列的语义（考试时间 / 课程 / 班级 / 人数 / 地点 / 老师 / 座位 …）；
 * 2. 合并 OCR/Excel 中「单元格内折行」产生的续行，把一条记录还原成一个逻辑行；
 * 3. 对合并单元格（日期 / 时间 / 课程只在首行出现）做向下填充；
 * 4. 一个单元格内写多个教室（如「3-602、三教阶16」「三教阶13、14」）时拆成多条草稿；
 * 5. 借用记录、成绩登记等非考试/加课表格直接返回空列表（成绩表含个人隐私，必须拒绝）；
 * 6. 无法确认是表格时返回 `null`，由 [ScheduleTextParser] 原样回落到既有文本解析逻辑。
 *
 * 注意：本阶段不针对任何具体样本字符串做特判；列语义只来自表头关键词与单元格内容特征。
 */
object ScheduleTableParser {

    /** 表格列语义。 */
    private enum class Column {
        TIME, COURSE, CLASS, PEOPLE, ROOM, TEACHER, GRADE, SEQ, CAMPUS, NOTE, SEAT, OTHER
    }

    private val whitespace = Regex("\\s+")

    private val classCodeRegex = Regex("\\d{6,9}[A-Za-z]?(?:-\\d{1,2})?")

    private val bareNumberRegex = Regex("\\d{1,3}")

    private val romanNumeralValues = mapOf(
        'Ⅰ' to "I", 'Ⅱ' to "II", 'Ⅲ' to "III", 'Ⅳ' to "IV",
        'Ⅴ' to "V", 'Ⅵ' to "VI", 'Ⅶ' to "VII", 'Ⅷ' to "VIII",
        'Ⅸ' to "IX", 'Ⅹ' to "X", 'Ⅺ' to "XI", 'Ⅻ' to "XII"
    )

    /**
     * 教室 token 的核心模式，用于「整串校验」与「从文本中抓取」。
     * 覆盖：3-602 / 教3-105 / 3教-阶10 / 三教阶13 / 3-阶13 / 阶16 / 阶一 / 实验楼302 / A101 …
     */
    private const val ROOM_CORE =
        "(?:\\d{1,2}\\s*[-—]\\s*阶(?:梯)?\\s*[\\d一二三四五六七八九十]{1,3}|" +
            "[一二三四五六七八九十\\d]{1,2}\\s*教\\s*[-—]?\\s*(?:阶(?:梯)?\\s*[\\d一二三四五六七八九十]{0,3}|[A-Za-z]?\\d{2,4})|" +
            "教\\s*\\d{1,2}\\s*[-—]?\\s*(?:阶(?:梯)?\\s*[\\d一二三四五六七八九十]{0,3}|[A-Za-z]?\\d{2,4})|" +
            "[A-Za-z]?\\d{1,2}[-—]\\d{3}|" +
            "(?:阶(?:梯)?|实验楼|实训楼|地学楼|软件楼|经管楼|文法楼|理工楼|教学楼|综合楼|主楼|核工楼|逸夫楼|机房|体育馆|操场|图书馆)\\s*[A-Za-z0-9\\-—一二三四五六七八九十]{1,10}|" +
            "[A-Za-z]\\d{3,4})"

    private val roomTokenRegex = Regex(ROOM_CORE)

    /** 表头关键词 → 列语义。 */
    private fun classifyHeaderCell(raw: String): Column {
        val cell = raw.replace(whitespace, "").trim(':', '：', '(', '（', ')', '）', ' ', '　')
        if (cell.isEmpty()) return Column.OTHER
        return when {
            cell.contains("考场序号") || cell.contains("序号") -> Column.SEQ
            cell.contains("座位号") || cell == "座位" -> Column.SEAT
            cell.contains("时间") || cell.contains("日期") -> Column.TIME
            cell.contains("课程") || cell.contains("科目") -> Column.COURSE
            cell.contains("班级") -> Column.CLASS
            cell.contains("人数") -> Column.PEOPLE
            cell.contains("地点") || cell.contains("考场") || cell.contains("教室") || cell == "位置" -> Column.ROOM
            cell.contains("监考") || cell.contains("老师") || cell.contains("教师") -> Column.TEACHER
            cell.contains("年级") -> Column.GRADE
            cell.contains("校区") -> Column.CAMPUS
            cell.contains("备注") -> Column.NOTE
            else -> Column.OTHER
        }
    }

    /** 含个人隐私的列（成绩登记表等），必须整体拒绝。 */
    private fun isPrivacyHeaderCell(cell: String): Boolean {
        val normalized = cell.replace(whitespace, "")
        return listOf("学号", "姓名", "成绩", "身份证", "手机号", "联系方式", "一卡通", "银行卡", "准考证号")
            .any { normalized.contains(it) }
    }

    /** 场地借用类列，说明这不是考试/加课安排。 */
    private fun isBookingHeaderCell(cell: String): Boolean {
        val normalized = cell.replace(whitespace, "")
        return listOf(
            "借用原因", "借用", "申请人", "审批", "场地编号", "场地名称", "场地类别",
            "借用人", "使用单位", "申请单位", "场地预约"
        ).any { normalized.contains(it) }
    }

    private fun splitCells(line: String): List<String> {
        return if (line.contains('\t')) {
            line.split('\t').map { it.trim() }
        } else {
            line.trim().split(whitespace).filter { it.isNotEmpty() }
        }
    }

    private fun isHeaderLine(line: String, referenceDate: LocalDate): Boolean {
        if (line.isBlank()) return false
        if (line.contains('|')) return false
        // 数据行（含具体日期/节次/时刻）不可能是表头
        if (ScheduleTextParser.extractDate(line, referenceDate) != null) return false
        if (ScheduleTextParser.extractPeriodRange(line) != null) return false
        if (ScheduleTextParser.extractClockRange(line) != null) return false
        val cells = splitCells(line)
        if (cells.size < 2) return false
        var recognized = 0
        for (cell in cells) {
            if (classifyHeaderCell(cell) != Column.OTHER) recognized++
            else if (isPrivacyHeaderCell(cell) || isBookingHeaderCell(cell)) recognized++
        }
        return recognized >= 3
    }

    /**
     * 尝试把文本按表格解析。
     *
     * @return `null` 表示无法确认是表格（调用方应回落既有逻辑）；
     *         空列表表示已确认是非考试/加课表格，应不产出草稿；
     *         非空列表为结构化后的草稿。
     */
    fun parse(
        rawText: String,
        referenceDate: LocalDate,
        defaultKindHint: ParsedItemKind? = null
    ): List<ParsedScheduleDraft>? {
        val text = rawText
            .replace("\r\n", "\n")
            .replace('\r', '\n')
            .replace(Regex("(?<=\\d)[ー–—－―](?=\\d)"), "-")
        if (text.isBlank()) return null

        val lines = text.lines().map { it.trimEnd() }
        val headerIndices = lines.indices.filter { isHeaderLine(lines[it], referenceDate) }
        if (headerIndices.isEmpty()) {
            return parseHeaderlessTable(lines, referenceDate)
        }

        val drafts = mutableListOf<ParsedScheduleDraft>()
        for ((position, headerIndex) in headerIndices.withIndex()) {
            val sectionEnd = headerIndices.getOrNull(position + 1) ?: lines.size
            val headerCells = splitCells(lines[headerIndex])
            val columns = headerCells.map { classifyHeaderCell(it) }

            // 成绩登记 / 场地借用等表格：直接拒绝，绝不进入旧逻辑
            if (headerCells.any { isPrivacyHeaderCell(it) } || headerCells.any { isBookingHeaderCell(it) }) {
                return emptyList()
            }
            if (!isScheduleTableHeader(columns)) return null

            val kind = detectTableKind(headerCells, defaultKindHint)
            val sectionDrafts = parseTableSection(
                lines = lines,
                from = headerIndex + 1,
                to = sectionEnd,
                headerColumns = columns,
                kind = kind,
                referenceDate = referenceDate
            ) ?: return null
            drafts += sectionDrafts
        }
        return drafts.ifEmpty { null }
    }

    private fun isScheduleTableHeader(columns: List<Column>): Boolean {
        val hasCourse = columns.contains(Column.COURSE)
        val hasTime = columns.contains(Column.TIME)
        val hasRoom = columns.contains(Column.ROOM)
        return hasCourse && (hasTime || hasRoom)
    }

    private fun detectTableKind(headerCells: List<String>, hint: ParsedItemKind?): ParsedItemKind {
        val headerText = headerCells.joinToString("")
        return when {
            headerText.contains("考试") || headerText.contains("考场") || headerText.contains("监考") ->
                ParsedItemKind.EXAM
            hint != null -> hint
            else -> ParsedItemKind.COURSE
        }
    }

    // ------------------------------------------------------------------
    // 表头表格
    // ------------------------------------------------------------------

    private fun parseTableSection(
        lines: List<String>,
        from: Int,
        to: Int,
        headerColumns: List<Column>,
        kind: ParsedItemKind,
        referenceDate: LocalDate
    ): List<ParsedScheduleDraft>? {
        val columnCount = headerColumns.size
        if (columnCount <= 0) return null
        val timeIndex = headerColumns.indexOfFirst { it == Column.TIME }
        val courseIndex = headerColumns.indexOfFirst { it == Column.COURSE }
        if (courseIndex < 0) return null
        val roomIndex = headerColumns.indexOfFirst { it == Column.ROOM }
        val teacherIndex = headerColumns.indexOfFirst { it == Column.TEACHER }
        val campusIndex = headerColumns.indexOfFirst { it == Column.CAMPUS }
        val seatIndex = headerColumns.indexOfFirst { it == Column.SEAT }

        val drafts = mutableListOf<ParsedScheduleDraft>()
        val prefixLines = mutableListOf<String>()
        var lastTimeText: String? = null
        var lastTimeCell: String? = null
        var lastCourseCell: String? = null
        var dataRowCount = 0

        for (lineIndex in from until to) {
            val rawLine = lines[lineIndex]
            if (rawLine.isBlank()) {
                prefixLines.clear()
                continue
            }
            if (!isPayloadLine(rawLine, columnCount)) {
                prefixLines.add(rawLine.trim())
                continue
            }

            var cells = splitCells(rawLine)
            val tabDelimited = rawLine.contains('\t')
            if (cells.size > columnCount) {
                if (!tabDelimited) cells = mergeAdjacentTimeCells(cells, referenceDate)
                if (cells.size != columnCount) return null
            }

            val aligned = mutableListOf<String>()
            var timeFilledDown = false
            var courseFilledDown = false
            if (cells.size < columnCount) {
                val missing = columnCount - cells.size
                for (index in 0 until missing) {
                    when (index) {
                        timeIndex -> {
                            val carried = lastTimeCell ?: return null
                            aligned.add(carried)
                            timeFilledDown = true
                        }
                        courseIndex -> {
                            val carried = lastCourseCell ?: return null
                            aligned.add(carried)
                            courseFilledDown = true
                        }
                        else -> return null
                    }
                }
            }
            aligned.addAll(cells)

            if (timeIndex >= 0 && aligned[timeIndex].isBlank()) {
                aligned[timeIndex] = lastTimeCell ?: return null
                timeFilledDown = true
            }
            if (aligned[courseIndex].isBlank()) {
                aligned[courseIndex] = lastCourseCell ?: return null
                courseFilledDown = true
            }

            val prefixText = prefixLines.joinToString(" ").trim()
            val rowText = if (prefixText.isEmpty()) rawLine.trim() else "$prefixText ${rawLine.trim()}"
            val timeText = if (timeFilledDown) {
                lastTimeText ?: return null
            } else {
                val timeCell = if (timeIndex >= 0) aligned[timeIndex].trim() else ""
                if (prefixText.isEmpty()) timeCell else "$prefixText $timeCell".trim()
            }

            val courseCell = normalizedTitle(aligned[courseIndex])
            if (courseCell.isBlank()) return null

            val date = ScheduleTextParser.extractDate(timeText, referenceDate)
                ?: ScheduleTextParser.extractDate(rowText, referenceDate)
            val clockRange = ScheduleTextParser.extractClockRange(timeText)
                ?: ScheduleTextParser.extractClockRange(rowText)
            val periodRange = ScheduleTextParser.extractPeriodRange(timeText)
                ?: ScheduleTextParser.extractPeriodRange(rowText)
            if (date == null && clockRange == null && periodRange == null) return null

            val weekday = ScheduleTextParser.extractWeekday(timeText)
                ?: ScheduleTextParser.extractWeekday(rowText)
            val weeksSpecRaw = ScheduleTextParser.extractWeeksSpec(timeText)
                .ifBlank { ScheduleTextParser.extractWeeksSpec(rowText) }

            val roomCell = if (roomIndex >= 0) aligned[roomIndex].trim() else ""
            val rooms = if (roomCell.isBlank()) listOf("") else parseRoomCell(roomCell).ifEmpty { listOf("") }
            val teacher = if (teacherIndex >= 0) aligned[teacherIndex].trim().replace(whitespace, "") else ""
            val campus = if (campusIndex >= 0) aligned[campusIndex].trim() else ""
            val seatNo = if (seatIndex >= 0) aligned[seatIndex].trim() else ""

            drafts += buildDrafts(
                kind = kind,
                title = courseCell,
                rooms = rooms,
                campus = campus,
                teacher = teacher,
                date = date,
                weekday = weekday,
                weeksSpecRaw = weeksSpecRaw,
                clockRange = clockRange,
                periodRange = periodRange,
                seatNo = seatNo,
                rawSnippet = rowText
            )

            lastTimeText = timeText
            lastTimeCell = if (timeIndex >= 0) {
                aligned[timeIndex].ifBlank { lastTimeCell ?: return null }
            } else {
                lastTimeCell
            }
            lastCourseCell = aligned[courseIndex]
            prefixLines.clear()
            dataRowCount++
        }

        return if (dataRowCount == 0 || drafts.isEmpty()) null else drafts
    }

    private fun isPayloadLine(line: String, columnCount: Int): Boolean {
        if (line.isBlank()) return false
        if (line.contains('\t')) return splitCells(line).size >= 2
        val tokens = splitCells(line)
        if (tokens.isEmpty()) return false
        if (tokens.size >= columnCount - 1 && tokens.size >= 2) return true
        if (tokens.size < 3) return false
        return tokens.any { looksLikeRoomToken(it) } ||
            tokens.any { classCodeRegex.matches(it) }
    }

    /**
     * 表头列数与单元格数不一致时，把「日期 + 时刻/节次」这类被空格拆开的同一格重新合并。
     */
    private fun mergeAdjacentTimeCells(tokens: List<String>, referenceDate: LocalDate): List<String> {
        val merged = mutableListOf<String>()
        var index = 0
        while (index < tokens.size) {
            val current = tokens[index]
            val next = tokens.getOrNull(index + 1)
            if (next != null &&
                ScheduleTextParser.extractDate(current, referenceDate) != null &&
                (ScheduleTextParser.extractClockRange(next) != null ||
                    ScheduleTextParser.extractPeriodRange(next) != null)
            ) {
                merged.add("$current $next")
                index += 2
            } else {
                merged.add(current)
                index++
            }
        }
        return merged
    }

    // ------------------------------------------------------------------
    // 无表头表格：按内容特征推断列
    // ------------------------------------------------------------------

    private fun parseHeaderlessTable(
        lines: List<String>,
        referenceDate: LocalDate
    ): List<ParsedScheduleDraft>? {
        val contentLines = lines.map { it.trim() }.filter { it.isNotEmpty() }
        if (contentLines.size < 2) return null
        // 含竖线/制表符的 OCR 残片由既有逻辑处理，不在此阶段猜测
        if (contentLines.any { it.contains('|') || it.contains('\t') }) return null

        val tokenRows = contentLines.map { it.split(whitespace) }
        if (tokenRows.any { it.size < 4 }) return null
        val width = tokenRows.first().size
        if (tokenRows.any { it.size != width }) return null

        for ((index, line) in contentLines.withIndex()) {
            if (ScheduleTextParser.extractDate(line, referenceDate) == null) return null
            val hasTimeSignal = ScheduleTextParser.extractPeriodRange(line) != null ||
                ScheduleTextParser.extractClockRange(line) != null
            if (!hasTimeSignal) return null
            if (tokenRows[index].none { looksLikeRoomToken(it) }) return null
        }

        val columns = inferHeaderlessColumns(tokenRows, referenceDate) ?: return null
        val courseIndex = columns.indexOf(Column.COURSE)
        val roomIndex = columns.indexOf(Column.ROOM)
        val classIndex = columns.indexOf(Column.CLASS)
        if (courseIndex < 0 || roomIndex < 0) return null

        val drafts = mutableListOf<ParsedScheduleDraft>()
        for ((index, line) in contentLines.withIndex()) {
            val tokens = tokenRows[index]
            val title = normalizedTitle(tokens[courseIndex])
            if (title.isBlank()) return null
            val date = ScheduleTextParser.extractDate(line, referenceDate) ?: return null
            val clockRange = ScheduleTextParser.extractClockRange(line)
            val periodRange = ScheduleTextParser.extractPeriodRange(line)
            val weekday = ScheduleTextParser.extractWeekday(line)
            val weeksSpecRaw = ScheduleTextParser.extractWeeksSpec(line)
            val classCode = if (classIndex >= 0) tokens[classIndex].trim() else ""
            val rooms = parseRoomCell(tokens[roomIndex]).ifEmpty { listOf(tokens[roomIndex].trim()) }
            drafts += buildDrafts(
                kind = ParsedItemKind.EXAM,
                title = title,
                rooms = rooms,
                campus = "",
                teacher = "",
                date = date,
                weekday = weekday,
                weeksSpecRaw = weeksSpecRaw,
                clockRange = clockRange,
                periodRange = periodRange,
                seatNo = "",
                rawSnippet = line,
                note = if (classCode.isBlank()) "" else "班级 $classCode"
            )
        }
        return drafts.ifEmpty { null }
    }

    private fun inferHeaderlessColumns(
        rows: List<List<String>>,
        referenceDate: LocalDate
    ): List<Column>? {
        val width = rows.first().size
        val columns = MutableList(width) { Column.OTHER }
        for (index in 0 until width) {
            val values = rows.map { it[index] }
            columns[index] = when {
                values.all { ScheduleTextParser.extractDate(it, referenceDate) != null } -> Column.TIME
                values.all {
                    ScheduleTextParser.extractPeriodRange(it) != null ||
                        ScheduleTextParser.extractClockRange(it) != null ||
                        ScheduleTextParser.extractWeekday(it) != null
                } -> Column.TIME
                values.all { looksLikeRoomToken(it) } -> Column.ROOM
                values.all { classCodeRegex.matches(it) } -> Column.CLASS
                values.all { bareNumberRegex.matches(it) } -> Column.PEOPLE
                values.all { value -> value.any { isCjk(it) } } -> Column.COURSE
                else -> Column.OTHER
            }
        }
        if (columns.count { it == Column.TIME } < 1) return null
        if (columns.count { it == Column.COURSE } != 1) return null
        if (columns.count { it == Column.ROOM } != 1) return null
        return columns
    }

    // ------------------------------------------------------------------
    // 草稿构造
    // ------------------------------------------------------------------

    private fun buildDrafts(
        kind: ParsedItemKind,
        title: String,
        rooms: List<String>,
        campus: String,
        teacher: String,
        date: LocalDate?,
        weekday: Int?,
        weeksSpecRaw: String,
        clockRange: Pair<String, String>?,
        periodRange: Pair<Int, Int>?,
        seatNo: String,
        rawSnippet: String,
        note: String = ""
    ): List<ParsedScheduleDraft> {
        val dayOfWeek = date?.dayOfWeek?.value?.minus(1) ?: weekday ?: 0
        val weeksSpec = when {
            weeksSpecRaw.isNotBlank() -> weeksSpecRaw
            date != null -> "第${SemesterConfig.weekFor(date)}周"
            else -> ""
        }
        val examDate = when {
            date != null -> date.toString()
            weekday != null && weeksSpec.isNotBlank() -> {
                val week = ScheduleExamFusion.parseWeeksSpec(weeksSpec).firstOrNull() ?: return emptyList()
                SemesterConfig.weekStart(week).plusDays(dayOfWeek.toLong()).toString()
            }
            else -> ""
        }
        val periods = periodRange
            ?: clockRange?.let { ScheduleExamFusion.clockRangeToPeriods(it.first, it.second) }
            ?: (1 to 2)
        val startClock = clockRange?.first ?: ClassTimes.startTime(periods.first).orEmpty()
        val endClock = clockRange?.second ?: ClassTimes.endTime(periods.second).orEmpty()

        val uniqueRooms = rooms.map { it.trim() }.distinct()
        return uniqueRooms.map { room ->
            ParsedScheduleDraft(
                kind = kind,
                title = title,
                campus = campus,
                room = room,
                teacher = teacher,
                dayOfWeek = dayOfWeek,
                startPeriod = periods.first,
                endPeriod = periods.second,
                weeksSpec = weeksSpec,
                examDate = examDate,
                startClock = startClock,
                endClock = endClock,
                seatNo = seatNo,
                note = note,
                rawSnippet = rawSnippet.take(180)
            )
        }
    }

    // ------------------------------------------------------------------
    // 教室单元格
    // ------------------------------------------------------------------

    private fun parseRoomCell(raw: String): List<String> {
        val cleaned = raw.replace('\n', ' ').trim()
        if (cleaned.isBlank()) return emptyList()
        val head = cleaned.substringBefore('：').substringBefore(':')
        val pieces = head.split(Regex("[、,，/;；]+"))
            .map { normalizeRoomToken(it) }
            .filter { it.isNotBlank() }
        if (pieces.isEmpty()) return emptyList()

        val expanded = mutableListOf<String>()
        var currentPrefix: String? = null
        for (piece in pieces) {
            if (bareNumberRegex.matches(piece) || Regex("[一二三四五六七八九十]{1,3}").matches(piece)) {
                val prefix = currentPrefix
                if (prefix != null) {
                    expanded.add(prefix + piece)
                    continue
                }
            }
            expanded.add(piece)
            currentPrefix = roomPrefixOf(piece)
        }
        return expanded.filter { looksLikeRoomToken(it) }.distinct().take(4)
    }

    /** 例如 `三教阶13` 的前缀是 `三教阶`，用于把紧随其后的裸编号 `14` 补全成 `三教阶14`。 */
    private fun roomPrefixOf(room: String): String? {
        val match = Regex("^(.*?(?:阶|教|楼|馆|室|场|栋|区))\\s*[\\d一二三四五六七八九十]{1,4}$").find(room)
            ?: return null
        return match.groupValues[1].replace(whitespace, "")
    }

    private fun normalizeRoomToken(raw: String): String {
        var value = raw.replace(whitespace, "")
        value = value.substringBefore('：').substringBefore(':')
        value = value.replace(Regex("(?:考场|教室|地点|座位号?|监考|人数)$"), "")
        return value.trim('、', ',', '，', ';', '；', '-', '—', '(', ')', '（', '）', '.', '…', ' ')
    }

    private fun looksLikeRoomToken(raw: String): Boolean {
        val value = raw.replace(whitespace, "").trim()
        if (value.length < 2) return false
        if (classCodeRegex.matches(value)) return false
        return roomTokenRegex.matches(value)
    }

    private fun normalizedTitle(raw: String): String {
        val compact = raw.replace(whitespace, " ").trim()
        if (compact.isEmpty()) return ""
        val builder = StringBuilder(compact.length)
        for (char in compact) {
            val replacement = romanNumeralValues[char]
            if (replacement != null) builder.append(replacement) else builder.append(char)
        }
        return builder.toString().trim()
    }

    private fun isCjk(char: Char): Boolean = char.code in 0x4E00..0x9FFF
}