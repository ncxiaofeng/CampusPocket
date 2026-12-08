package com.ecut.campuspocket.data.schedule

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.FileProvider
import com.ecut.campuspocket.data.ClassTimes
import com.ecut.campuspocket.data.SemesterConfig
import com.ecut.campuspocket.data.local.CourseEntity
import com.ecut.campuspocket.data.local.ExamEntity
import com.ecut.campuspocket.data.notifications.LiveCapsulePlanner
import com.ecut.campuspocket.data.notifications.LiveUpdateManager
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * 课表 / 考试一键导出为 RFC 5545 `.ics`。
 *
 * ## 为什么把「拼字符串」和「写文件 + 分享」拆开
 *
 * `.ics` 的正确性几乎全在**文本层**（CRLF、转义、75 字节折行、UTC 时间格式），
 * 而这一层是可以被 JVM 单测逐条断言的纯函数；写缓存文件与拉起系统分享则必须碰
 * `Context` / `FileProvider`，没法在单测里跑。因此 [buildCalendar] 保持纯函数，
 * [prepareShareIntent] 只负责落盘 + 组 Intent。
 *
 * ## 几个必须按规范卡死的点（全部踩过坑）
 *
 * 1. **换行只能是 CRLF**：Android 日历 / Outlook 对裸 `\n` 的容忍度不一致，
 *    用 `\n` 拼出来的文件在部分客户端上会被当成「一整行超长属性」直接吞掉。
 * 2. **转义必须按 `\` → `;` → `,` → 换行 的顺序**：先转义反斜杠，否则后面为逗号 /
 *    分号补的那些反斜杠会被二次转义成 `\\\\;`，导入端显示成字面量垃圾。
 * 3. **折行按 UTF-8 字节而不是字符**：RFC 5545 §3.1 规定「不超过 75 个八位字节」。
 *    中文一个字符 3 字节，按字符数折行会在 25 字处就超限；而按字节硬切会把一个
 *    汉字的 3 字节劈成两段，导入端解出来是 `�`。这里按 **码点** 累加字节数折行。
 * 4. **稳定 UID**：重复导出再导入时，客户端靠 UID 去重。UID 里带上课程 id / 日期 /
 *    节次，同一节课每次导出都得到同一个 UID，反复导入不会把课表翻倍。
 * 5. **放假 / 调休必须生效**：逐日展开时一律走
 *    [ScheduleAdjustments.resolveDayCourses]，`REST` 日自动跳过、`SWAP` 日自动补课，
 *    导出的日历与 App 内看到的课表严格一致。
 */
object IcsExporter {

    private const val TAG = "IcsExporter"

    /** 系统分享 / 日历导入识别的 MIME 类型。 */
    const val MIME_TYPE = "text/calendar"

    /** 导出文件名（固定，覆盖写，避免缓存目录无限增长）。 */
    const val EXPORT_FILE_NAME = "campuspocket_schedule.ics"

    /** 缓存目录下的导出子目录（必须与 `res/xml/file_paths.xml` 的 `path` 一致）。 */
    const val EXPORT_DIR_NAME = "exports"

    /** 日历显示名。 */
    const val CALENDAR_NAME = "冻小梨课表与考试"

    /** 时区：全校统一 Asia/Shanghai，偏移固定 +0800（国内无夏令时）。 */
    const val TIME_ZONE_ID = "Asia/Shanghai"

    /** RFC 5545 §3.1：单行（不含 CRLF）最多 75 个八位字节。 */
    const val MAX_LINE_OCTETS = 75

    /** 行折叠后的续行前缀：一个空格（该空格计入 75 字节上限）。 */
    private const val FOLD_CONTINUATION_PREFIX = " "

    /** 课程事件默认提前提醒分钟数（调用方会用用户偏好覆盖）。 */
    const val DEFAULT_COURSE_LEAD_MINUTES = 20

    /** 考试事件默认提前提醒分钟数。 */
    const val DEFAULT_EXAM_LEAD_MINUTES = 60

    /** 考试缺少 `endClock` 时的兜底时长；直接复用实况胶囊的常量，避免两处口径漂移。 */
    private const val DEFAULT_EXAM_DURATION_MINUTES = LiveCapsulePlanner.DEFAULT_EXAM_DURATION_MINUTES

    private val dateStampFormatter: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC)

    private val localStampFormatter: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss")

    /** 导出参数。 */
    data class ExportOptions(
        /** 从哪一天开始导出（含）。默认今天，避免把已过去的课程全部塞进日历。 */
        val fromDate: LocalDate = LocalDate.now(),
        /** 课程事件提前提醒分钟数（取用户偏好，默认 20）。 */
        val courseLeadMinutes: Int = DEFAULT_COURSE_LEAD_MINUTES,
        /** 考试事件提前提醒分钟数（默认 60）。 */
        val examLeadMinutes: Int = DEFAULT_EXAM_LEAD_MINUTES,
        /** 生成 `DTSTAMP` 用的「当前时刻」，单测可注入固定值。 */
        val now: Instant = Instant.now()
    )

    /** 纯函数产物：整份 `.ics` 文本与事件统计。 */
    data class CalendarResult(
        val content: String,
        val courseEventCount: Int,
        val examEventCount: Int
    ) {
        val eventCount: Int get() = courseEventCount + examEventCount
    }

    /** 落盘并组好分享 Intent 的产物。 */
    data class ShareResult(
        val eventCount: Int,
        val courseEventCount: Int,
        val examEventCount: Int,
        val intent: Intent
    )

    /** 单条待渲染事件（课程与考试共用一套渲染逻辑，差异只在文案与时长为提前量）。 */
    private data class CalendarEvent(
        val uid: String,
        val start: LocalDateTime,
        val end: LocalDateTime,
        val summary: String,
        val location: String,
        val description: String,
        val leadMinutes: Int
    )

    // =========================================================================================
    // 纯函数：文本转义 / 折行 / 时间格式
    // =========================================================================================

    /**
     * RFC 5545 §3.3.11 TEXT 转义。
     *
     * 顺序不可调换：
     * 1. `\` → `\\`（必须先做，否则后两步引入的反斜杠会被二次转义）；
     * 2. `;` → `\;`；
     * 3. `,` → `\,`；
     * 4. `\r\n` / `\r` / `\n` → 字面量 `\n`（两个字符：反斜杠 + 字母 n）。
     *
     * 第 4 步发生在反斜杠转义**之后**，因此它新增的那个反斜杠是唯一的、正确的；
     * 若顺序颠倒，换行会先变成 `\n`，再被第 1 步转义成 `\\n`，导入端就看不到换行了。
     */
    fun escapeText(raw: String): String {
        if (raw.isEmpty()) return ""
        val builder = StringBuilder(raw.length + 8)
        var index = 0
        while (index < raw.length) {
            when (val ch = raw[index]) {
                '\\' -> builder.append("\\\\")
                ';' -> builder.append("\\;")
                ',' -> builder.append("\\,")
                '\r' -> {
                    // CRLF / 裸 CR 一律折叠成一个换行转义；紧跟的 LF 一并吃掉
                    builder.append("\\n")
                    if (index + 1 < raw.length && raw[index + 1] == '\n') index++
                }
                '\n' -> builder.append("\\n")
                else -> builder.append(ch)
            }
            index++
        }
        return builder.toString()
    }

    /**
     * RFC 5545 §3.1 行折叠。
     *
     * 逐 **码点** 累计 UTF-8 字节数（不是字符数、更不是 Java 的 UTF-16 char 数），
     * 超过 [MAX_LINE_OCTETS] 就在码点边界插入 `\r\n` + 一个空格续行。
     * 这样中文永远不会被劈断：一个三字节汉字要么整块留在本行，要么整块挪到下一行。
     *
     * @return 折叠后的多行文本，行间用 `\r\n ` 连接，**末尾不含** `\r\n`。
     */
    fun foldLine(line: String): String {
        if (line.isEmpty()) return line
        val totalOctets = line.toByteArray(Charsets.UTF_8).size
        if (totalOctets <= MAX_LINE_OCTETS) return line

        val out = StringBuilder(line.length + line.length / 20 + 8)
        var usedOctets = 0
        // 续行要额外占用一个空格字节，因此续行内容上限是 MAX_LINE_OCTETS - 1。
        var limit = MAX_LINE_OCTETS
        var index = 0
        while (index < line.length) {
            val codePoint = line.codePointAt(index)
            val charCount = Character.charCount(codePoint)
            val piece = line.substring(index, index + charCount)
            val pieceOctets = piece.toByteArray(Charsets.UTF_8).size
            if (usedOctets + pieceOctets > limit) {
                out.append("\r\n").append(FOLD_CONTINUATION_PREFIX)
                usedOctets = 0
                limit = MAX_LINE_OCTETS - FOLD_CONTINUATION_PREFIX.toByteArray(Charsets.UTF_8).size
            }
            out.append(piece)
            usedOctets += pieceOctets
            index += charCount
        }
        return out.toString()
    }

    /** 把 `LocalDateTime` 格式化成带 TZID 的本地时间值（`20260907T080000`）。 */
    fun formatLocalStamp(value: LocalDateTime): String = value.format(localStampFormatter)

    /** 把时刻格式化成 UTC 的 `DTSTAMP` 值（`20261208T033000Z`）。 */
    fun formatUtcStamp(value: Instant): String = dateStampFormatter.format(value)

    /**
     * 单条内容行 → 折叠后的安全行。
     *
     * 折行必须在**转义之后**做：转义会改变行长（`;` → `\;`），若先折行再转义，
     * 折出来的 75 字节会重新溢出。
     */
    private fun contentLine(name: String, value: String): String =
        foldLine("$name:$value")

    /** 带参数的内容行，例如 `DTSTART;TZID=Asia/Shanghai:20260907T080000`。 */
    private fun parameterizedLine(name: String, params: String, value: String): String =
        foldLine("$name;$params:$value")

    // =========================================================================================
    // 纯函数：构建整份日历
    // =========================================================================================

    /**
     * 生成整份 `.ics` 文本。
     *
     * @param courses 全部课程（自定义 + 教务同步）。
     * @param exams 全部考试（自定义 + 教务同步）。
     * @param adjustments 节假日调休 / 放假规则。
     */
    fun buildCalendar(
        courses: List<CourseEntity>,
        exams: List<ExamEntity>,
        adjustments: List<ScheduleDayAdjustment> = emptyList(),
        options: ExportOptions = ExportOptions()
    ): CalendarResult {
        val adjustmentsByDate = adjustments.associateBy { it.targetDate }
        val events = buildList {
            addAll(buildCourseEvents(courses, adjustmentsByDate, options))
            addAll(buildExamEvents(exams, options))
        }.sortedWith(compareBy<CalendarEvent>({ it.start }, { it.summary }))

        val lines = mutableListOf<String>()
        lines += "BEGIN:VCALENDAR"
        lines += "VERSION:2.0"
        lines += "PRODID:-//CampusPocket//ECUT Schedule//ZH"
        lines += "CALSCALE:GREGORIAN"
        lines += "METHOD:PUBLISH"
        lines += contentLine("X-WR-CALNAME", escapeText(CALENDAR_NAME))
        lines += contentLine("X-WR-TIMEZONE", TIME_ZONE_ID)
        // 标准 VTIMEZONE：手工构造而不是靠 Calendar API，保证固定 +0800、无 DST 分支。
        lines += "BEGIN:VTIMEZONE"
        lines += "TZID:$TIME_ZONE_ID"
        lines += "X-LIC-LOCATION:$TIME_ZONE_ID"
        lines += "BEGIN:STANDARD"
        lines += "DTSTART:19700101T000000"
        lines += "TZOFFSETFROM:+0800"
        lines += "TZOFFSETTO:+0800"
        lines += "TZNAME:CST"
        lines += "END:STANDARD"
        lines += "END:VTIMEZONE"

        val dtStamp = formatUtcStamp(options.now)
        for (event in events) {
            lines += "BEGIN:VEVENT"
            lines += contentLine("UID", event.uid)
            lines += contentLine("DTSTAMP", dtStamp)
            lines += parameterizedLine("DTSTART", "TZID=$TIME_ZONE_ID", formatLocalStamp(event.start))
            lines += parameterizedLine("DTEND", "TZID=$TIME_ZONE_ID", formatLocalStamp(event.end))
            lines += contentLine("SUMMARY", escapeText(event.summary))
            if (event.location.isNotBlank()) {
                lines += contentLine("LOCATION", escapeText(event.location))
            }
            if (event.description.isNotBlank()) {
                lines += contentLine("DESCRIPTION", escapeText(event.description))
            }
            lines += "BEGIN:VALARM"
            lines += "ACTION:DISPLAY"
            lines += contentLine("DESCRIPTION", escapeText(event.summary))
            lines += "TRIGGER:-PT${event.leadMinutes.coerceAtLeast(0)}M"
            lines += "END:VALARM"
            lines += "END:VEVENT"
        }
        lines += "END:VCALENDAR"

        // 每个属性行自己已经可能被折成多行（内含 `\r\n `），再统一用 CRLF 拼接。
        val content = buildString { append(lines.joinToString("\r\n")); append("\r\n") }
        return CalendarResult(
            content = content,
            courseEventCount = events.count { it.uid.startsWith(UID_PREFIX_COURSE) },
            examEventCount = events.count { it.uid.startsWith(UID_PREFIX_EXAM) }
        )
    }

    /**
     * 逐日展开课程。
     *
     * 展开区间是 `[fromDate, 学期最后一周的周日]`；`fromDate` 晚于学期末时**不展开课程**
     * （考试仍按 `examDate >= fromDate` 独立筛选，不会因为学期结束而漏掉补考）。
     */
    private fun buildCourseEvents(
        courses: List<CourseEntity>,
        adjustmentsByDate: Map<String, ScheduleDayAdjustment>,
        options: ExportOptions
    ): List<CalendarEvent> {
        if (courses.isEmpty()) return emptyList()
        val fromDate = options.fromDate
        val semesterEnd = SemesterConfig.weekStart(SemesterConfig.totalWeeks).plusDays(6)
        if (fromDate.isAfter(semesterEnd)) return emptyList()

        val lead = options.courseLeadMinutes.coerceAtLeast(0)
        val result = mutableListOf<CalendarEvent>()
        var date = fromDate
        while (!date.isAfter(semesterEnd)) {
            val dayCourses = ScheduleAdjustments
                .resolveDayCourses(courses, date, adjustmentsByDate)
                // 同一天多节课按开始节次排序，导出顺序与课表一致
                .sortedBy { resolved -> resolved.course.startPeriodOrFallback() }
            for (resolved in dayCourses) {
                val course = resolved.course
                val startPeriod = course.startPeriodOrFallback()
                val endPeriod = course.endPeriod.takeIf { it >= startPeriod }
                    ?: (startPeriod + (course.slotSpan * 2) - 1)
                val startClock = ClassTimes.startTime(startPeriod) ?: continue
                val endClock = ClassTimes.endTime(endPeriod)
                    ?: runCatching { LocalTime.parse(startClock).plusMinutes(45).toString() }
                        .getOrNull()
                    ?: continue
                val startTime = parseClockSafe(startClock) ?: continue
                val endTime = parseClockSafe(endClock) ?: continue

                val location = listOf(course.campus, course.room)
                    .map { it.trim() }
                    .filter { it.isNotBlank() }
                    .joinToString(" ")
                val description = buildString {
                    if (course.teacher.isNotBlank()) append("教师：${course.teacher}")
                    val weeks = course.weeksSpec.ifBlank {
                        if (course.startWeek > 0) "第${course.startWeek}-${course.endWeek}周" else ""
                    }
                    if (weeks.isNotBlank()) {
                        if (isNotEmpty()) append("\n")
                        append("周次：").append(weeks)
                    }
                    if (resolved.adjustedDetail.isNotBlank()) {
                        if (isNotEmpty()) append("\n")
                        append("调休：").append(resolved.adjustedDetail)
                    }
                }
                result += CalendarEvent(
                    // UID 里带日期 + 节次：同一节课在不同周是不同事件，重复导出仍保持同一 UID
                    uid = "$UID_PREFIX_COURSE${course.id}-${date}-$startPeriod$UID_SUFFIX",
                    start = LocalDateTime.of(date, startTime),
                    end = LocalDateTime.of(date, endTime),
                    summary = if (resolved.adjustedTag.isNotBlank()) {
                        "${course.title}（${resolved.adjustedTag}）"
                    } else {
                        course.title
                    },
                    location = location,
                    description = description,
                    leadMinutes = lead
                )
            }
            date = date.plusDays(1)
        }
        return result
    }

    /**
     * 考试事件。
     *
     * 时间是「教务 + 自定义」两条来源的混合数据，任何一个字段畸形都不能让整份导出失败：
     * - `examDate` 走 [LiveCapsulePlanner.parseExamDate]（容忍 `2026-1-5` 这类补零缺失，
     *   以及 `2026-01-10(09:00-11:00)` 这种带后缀的原始文本）；
     * - 开考时刻走 [LiveCapsulePlanner.parseClock]，解析不出来就跳过该场；
     * - 缺 `endClock` / 交卷早于开考 → 按 [DEFAULT_EXAM_DURATION_MINUTES] 兜底。
     */
    private fun buildExamEvents(
        exams: List<ExamEntity>,
        options: ExportOptions
    ): List<CalendarEvent> {
        if (exams.isEmpty()) return emptyList()
        val lead = options.examLeadMinutes.coerceAtLeast(0)
        return exams
            .asSequence()
            .mapNotNull { exam ->
                val date = LiveCapsulePlanner.parseExamDate(exam.examDate) ?: return@mapNotNull null
                if (date.isBefore(options.fromDate)) return@mapNotNull null
                val startTime = LiveCapsulePlanner.parseClock(exam.startClock)
                    ?: return@mapNotNull null
                val endTime = LiveCapsulePlanner.parseClock(exam.endClock)
                    ?.takeIf { it.isAfter(startTime) }
                    ?: startTime.plusMinutes(DEFAULT_EXAM_DURATION_MINUTES.toLong())
                // 跨午夜兜底：晚场考试（23:00 开考 + 120 分钟 → 01:00）若直接
                // `date.atTime(01:00)` 会算出 end < start 的倒挂区间，日历导入后可能被
                // 判为非法事件而丢弃，或显示成一场「-22 小时」的考试。显式顺延一天。
                val startAt = LocalDateTime.of(date, startTime)
                val endAt = LocalDateTime.of(date, endTime)
                    .let { if (endTime.isBefore(startTime)) it.plusDays(1) else it }

                val room = listOf(exam.campus, exam.location)
                    .map { it.trim() }
                    .filter { it.isNotBlank() }
                    .joinToString(" ")
                // 复用实况胶囊的座位号拼接，避免出现「3座号座」这种重复后缀
                val roomSeat = LiveUpdateManager.composeRoomSeat(room = room, seatNo = exam.seatNo)
                val description = buildString {
                    append("考试类型：").append(exam.examType.ifBlank { exam.examName }.ifBlank { "考试" })
                    if (exam.ticketNo.isNotBlank()) append("\n准考证号：").append(exam.ticketNo)
                    if (exam.seatNo.isNotBlank()) append("\n座位号：").append(exam.seatNo)
                    if (exam.note.isNotBlank()) append("\n备注：").append(exam.note)
                    append("\n来源：").append(if (exam.isCustom) "自定义考试" else "教务系统")
                }
                CalendarEvent(
                    uid = "$UID_PREFIX_EXAM${exam.key}-${date}$UID_SUFFIX",
                    start = startAt,
                    end = endAt,
                    // 统一带 [考试] 前缀：导入日历后「这是考试不是上课」一眼可辨
                    summary = "[考试] ${exam.courseName.ifBlank { "考试" }}",
                    location = roomSeat,
                    description = description,
                    leadMinutes = lead
                )
            }
            .sortedWith(compareBy<CalendarEvent>({ it.start }, { it.summary }))
            .toList()
    }

    private fun CourseEntity.startPeriodOrFallback(): Int =
        startPeriod.takeIf { it > 0 } ?: ((startSlot - 1) * 2 + 1)

    private fun parseClockSafe(clock: String): LocalTime? =
        runCatching { LocalTime.parse(clock.trim()) }.getOrNull()

    private const val UID_PREFIX_COURSE = "course-"
    private const val UID_PREFIX_EXAM = "exam-"
    private const val UID_SUFFIX = "@campuspocket.ecut.edu.cn"

    // =========================================================================================
    // Android 侧：落盘 + FileProvider 分享
    // =========================================================================================

    /** 把 `.ics` 写入 `cacheDir/exports/`（固定文件名，覆盖写），返回写好的文件。 */
    fun writeToCache(context: Context, content: String): File {
        val dir = File(context.cacheDir, EXPORT_DIR_NAME)
        if (!dir.exists() && !dir.mkdirs()) {
            Log.w(TAG, "export dir unavailable: ${dir.absolutePath}")
        }
        val file = File(dir, EXPORT_FILE_NAME)
        file.writeText(content, Charsets.UTF_8)
        return file
    }

    /**
     * 生成整份日历、落盘并组好「系统分享 / 导入日历」的 Intent。
     *
     * 全过程只做本地文件写入，不联网、不申请任何额外权限；URI 通过
     * `FileProvider` 以 `FLAG_GRANT_READ_URI_PERMISSION` 单向授权给接收方应用。
     *
     * 调用方必须放在后台线程执行（有磁盘 IO）。
     */
    fun prepareShareIntent(
        context: Context,
        courses: List<CourseEntity>,
        exams: List<ExamEntity>,
        adjustments: List<ScheduleDayAdjustment> = emptyList(),
        options: ExportOptions = ExportOptions()
    ): ShareResult {
        val calendar = buildCalendar(
            courses = courses,
            exams = exams,
            adjustments = adjustments,
            options = options
        )
        val file = writeToCache(context.applicationContext, calendar.content)
        val authority = "${context.applicationContext.packageName}.fileprovider"
        val uri = FileProvider.getUriForFile(context.applicationContext, authority, file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = MIME_TYPE
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, CALENDAR_NAME)
            putExtra(Intent.EXTRA_TEXT, "由冻小梨导出的课表与考试日历（共 ${calendar.eventCount} 项）")
            // Android 7+ 起 file:// 会被 FileUriExposedException 拦掉；
            // 这里显式授予读权限，并对 Android 10+ 的剪贴板式授权补一份 ClipData，
            // 否则部分 ROM 上的日历应用会拿到一个「没有权限的 content://」。
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            clipData = ClipData.newRawUri(EXPORT_FILE_NAME, uri)
        }
        return ShareResult(
            eventCount = calendar.eventCount,
            courseEventCount = calendar.courseEventCount,
            examEventCount = calendar.examEventCount,
            intent = intent
        )
    }

    /**
     * 供 UI 直接使用：从导出时间点开始的整学期日历。
     *
     * 所有 `DTSTART` / `DTEND` 都带 `TZID=Asia/Shanghai`，与设备当前时区无关，
     * 因此这里不需要（也不应该）读 `ZoneId.systemDefault()`：用户改过系统时区后，
     * 导出结果必须仍是学校的真实上课时刻，而不是整体平移过的钟点。
     */
    fun defaultOptions(
        fromDate: LocalDate = LocalDate.now(),
        courseLeadMinutes: Int = DEFAULT_COURSE_LEAD_MINUTES
    ): ExportOptions = ExportOptions(
        fromDate = fromDate,
        courseLeadMinutes = courseLeadMinutes,
        examLeadMinutes = DEFAULT_EXAM_LEAD_MINUTES,
        now = Instant.now()
    )
}
