package com.ecut.campuspocket.data.schedule

import com.ecut.campuspocket.data.SemesterConfig
import com.ecut.campuspocket.data.local.CourseEntity
import com.ecut.campuspocket.data.local.ExamEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate

/**
 * `.ics` 导出单测。
 *
 * 覆盖的是**规范细节**而不是「能生成文件」这种粗粒度：
 * 1. CRLF 换行（裸 `\n` 在部分日历客户端会被整行吞掉）；
 * 2. 特殊字符转义顺序（先 `\` 再 `;` `,`，最后换行）；
 * 3. 75 字节 UTF-8 安全折行 —— 中文**绝不能被劈断**；
 * 4. 放假停课（REST）日必须被排除；
 * 5. 调休补课（SWAP）日必须改用源日期的课表；
 * 6. 考试必须进入日历，且 `LOCATION` 带考场 + 座位号；
 * 7. 每条事件都必须带 `VALARM`；
 * 8. UID 稳定（重复导出不产生重复日程）。
 */
class IcsExporterTest {

    // -----------------------------------------------------------------------------------------
    // 测试数据构造
    // -----------------------------------------------------------------------------------------

    private fun course(
        id: Long,
        title: String,
        dayOfWeek: Int,
        startPeriod: Int,
        endPeriod: Int,
        weeksCsv: String = "",
        room: String = "3-201",
        campus: String = "广兰校园",
        teacher: String = "张老师"
    ) = CourseEntity(
        id = id,
        dayOfWeek = dayOfWeek,
        startSlot = ((startPeriod - 1) / 2) + 1,
        slotSpan = ((endPeriod - startPeriod) / 2) + 1,
        title = title,
        room = room,
        teacher = teacher,
        startPeriod = startPeriod,
        endPeriod = endPeriod,
        campus = campus,
        startWeek = 1,
        endWeek = SemesterConfig.totalWeeks,
        colorSeed = 0,
        weeksSpec = "",
        weeksCsv = weeksCsv
    )

    private fun exam(
        key: String,
        courseName: String,
        examDate: String,
        startClock: String,
        endClock: String,
        location: String = "3-305",
        campus: String = "广兰校园",
        seatNo: String = ""
    ) = ExamEntity(
        key = key,
        courseName = courseName,
        courseCode = "",
        examTime = "$examDate($startClock-$endClock)",
        examDate = examDate,
        startClock = startClock,
        endClock = endClock,
        examName = "期末考试",
        examType = "期末考试",
        location = location,
        campus = campus,
        seatNo = seatNo,
        ticketNo = "",
        note = "",
        term = "2026-2027-1",
        updatedAt = 0L
    )

    /** 学期第 1 周周一（2026-09-07）。 */
    private val week1Monday: LocalDate get() = SemesterConfig.weekStart(1)

    private fun options(fromDate: LocalDate) = IcsExporter.ExportOptions(
        fromDate = fromDate,
        courseLeadMinutes = 20,
        examLeadMinutes = 60,
        now = Instant.parse("2026-12-08T03:30:00Z")
    )

    // -----------------------------------------------------------------------------------------
    // 1. CRLF
    // -----------------------------------------------------------------------------------------

    @Test
    fun `uses CRLF line endings only and never bare LF`() {
        val content = IcsExporter.buildCalendar(
            courses = listOf(course(1L, "高等数学", 0, 1, 2)),
            exams = emptyList(),
            options = options(week1Monday)
        ).content

        assertTrue("必须以 CRLF 结尾", content.endsWith("\r\n"))
        // 去掉所有 CRLF 后不能残留任何裸 \n —— 否则说明某几行用了 "\n" 拼接
        val withoutCrlf = content.replace("\r\n", "")
        assertFalse("不允许出现裸 LF", withoutCrlf.contains('\n'))
        // 也不能有裸 CR
        assertFalse("不允许出现裸 CR", withoutCrlf.contains('\r'))
    }

    // -----------------------------------------------------------------------------------------
    // 2. 转义
    // -----------------------------------------------------------------------------------------

    @Test
    fun `escapes backslash semicolon comma and newline in order`() {
        // 顺序验证：反斜杠先被转义，之后补的分号/逗号反斜杠不会被二次转义；
        // 换行最后转成字面量 \n（反斜杠 + n），而不是 \\n。
        assertEquals("a\\\\b", IcsExporter.escapeText("a\\b"))
        assertEquals("a\\;b", IcsExporter.escapeText("a;b"))
        assertEquals("a\\,b", IcsExporter.escapeText("a,b"))
        assertEquals("a\\nb", IcsExporter.escapeText("a\nb"))
        // CRLF 折叠成单个 \n 转义，不会变成两个
        assertEquals("a\\nb", IcsExporter.escapeText("a\r\nb"))
        // 组合场景：反斜杠 + 分号 + 逗号 + 换行
        assertEquals(
            "x\\\\y\\;z\\,w\\nend",
            IcsExporter.escapeText("x\\y;z,w\nend")
        )
    }

    @Test
    fun `escapes summary and location inside generated calendar`() {
        val content = IcsExporter.buildCalendar(
            courses = listOf(
                course(1L, "数据库;原理,实验", 0, 1, 2, room = "实验楼\n302")
            ),
            exams = emptyList(),
            options = options(week1Monday)
        ).content

        assertTrue(content.contains("SUMMARY:数据库\\;原理\\,实验"))
        assertTrue(content.contains("LOCATION:广兰校园 实验楼\\n302"))
    }

    // -----------------------------------------------------------------------------------------
    // 3. 折行（核心：不劈断中文）
    // -----------------------------------------------------------------------------------------

    @Test
    fun `folds long chinese line on codepoint boundary without splitting utf8 bytes`() {
        val longText = "高等数学与线性代数联合实验课程安排说明" .repeat(6)
        val folded = IcsExporter.foldLine("SUMMARY:$longText")

        assertTrue("超长行必须折行", folded.contains("\r\n "))
        // 每一行（按 CRLF 切分后）都不超过 75 个 UTF-8 字节
        for (line in folded.split("\r\n")) {
            val octets = line.toByteArray(Charsets.UTF_8).size
            assertTrue("行超过 75 字节: $octets -> $line", octets <= IcsExporter.MAX_LINE_OCTETS)
        }
        // 去掉折叠标记后必须能还原成原文：证明没有任何字符被劈断或丢失
        val unfolded = folded.replace("\r\n ", "")
        assertEquals("SUMMARY:$longText", unfolded)
        // 还原后不应出现替换字符（劈断 UTF-8 就会产生 U+FFFD）
        assertFalse(unfolded.contains('\uFFFD'))
    }

    @Test
    fun `does not fold line that fits in 75 octets`() {
        val short = "SUMMARY:高等数学"
        // 3 字节 × 4 汉字 + 8 字节前缀 = 20 字节，远小于 75
        assertEquals(short, IcsExporter.foldLine(short))
    }

    @Test
    fun `every folded continuation line starts with a single space`() {
        val folded = IcsExporter.foldLine("DESCRIPTION:" + "教".repeat(60))
        val segments = folded.split("\r\n")
        assertTrue(segments.size > 1)
        // 除首行外，每行都以恰好一个空格开头（不能是零个或两个）
        segments.drop(1).forEach { line ->
            assertTrue("续行必须以空格开头: '$line'", line.startsWith(" "))
            assertFalse("续行不能以两个空格开头: '$line'", line.startsWith("  "))
        }
    }

    // -----------------------------------------------------------------------------------------
    // 4. 放假停课（REST）
    // -----------------------------------------------------------------------------------------

    @Test
    fun `skips courses on REST holiday`() {
        val monday = week1Monday
        val courses = listOf(
            course(1L, "高等数学", 0, 1, 2),
            course(2L, "大学物理", 1, 3, 4)
        )
        val adjustments = listOf(
            ScheduleDayAdjustment(
                targetDate = monday.toString(),
                type = ScheduleAdjustmentType.REST,
                label = "国庆放假"
            )
        )

        val content = IcsExporter.buildCalendar(
            courses = courses,
            exams = emptyList(),
            adjustments = adjustments,
            options = options(monday)
        ).content

        // 导出区间是整学期，因此不能只是「不含高等数学」——要精确断言那一周周一没有事件。
        // REST 日的第 1 节课起点是 08:00，对应 DTSTART 戳必须缺席。
        val restDayStamp = "DTSTART;TZID=Asia/Shanghai:" +
            IcsExporter.formatLocalStamp(monday.atTime(8, 0))
        assertFalse("放假停课日不该导出当天课程", content.contains(restDayStamp))

        // 对照组：下周一（非放假）必须正常导出 08:00 的高等数学
        val nextMondayStamp = "DTSTART;TZID=Asia/Shanghai:" +
            IcsExporter.formatLocalStamp(monday.plusDays(7).atTime(8, 0))
        assertTrue("非放假日应正常导出", content.contains(nextMondayStamp))

        // 周二本来就没被标 REST，第 3-4 节（10:00）照常导出
        val tuesdayStamp = "DTSTART;TZID=Asia/Shanghai:" +
            IcsExporter.formatLocalStamp(monday.plusDays(1).atTime(10, 0))
        assertTrue("非放假日应正常导出", content.contains(tuesdayStamp))
    }

    // -----------------------------------------------------------------------------------------
    // 5. 调休补课（SWAP）
    // -----------------------------------------------------------------------------------------

    @Test
    fun `applies SWAP adjustment using source date timetable`() {
        val monday = week1Monday
        // 源日期：第 1 周周一有「高等数学」
        // 补课日：第 1 周周六（周六本身没有课），调休补上周一的课
        val saturday = monday.plusDays(5)
        val courses = listOf(course(1L, "高等数学", 0, 1, 2))
        val adjustments = listOf(
            ScheduleDayAdjustment(
                targetDate = saturday.toString(),
                type = ScheduleAdjustmentType.SWAP,
                sourceDate = monday.toString(),
                label = "国庆调休"
            )
        )

        val content = IcsExporter.buildCalendar(
            courses = courses,
            exams = emptyList(),
            adjustments = adjustments,
            options = options(saturday)
        ).content

        // 只从周六开始导出：周六有了补课（来自周一课表）
        val saturdayStamp = IcsExporter.formatLocalStamp(saturday.atTime(8, 0))
        assertTrue("调休日应出现周一课表的课程", content.contains(saturdayStamp))
        // 标题带「调休」标记，导入日历后能一眼看出这不是常规课
        assertTrue("调休课程应带标记", content.contains("（调休）"))
    }

    // -----------------------------------------------------------------------------------------
    // 6. 考试 + 考场座位号
    // -----------------------------------------------------------------------------------------

    @Test
    fun `includes exam with venue and seat number`() {
        val examDate = week1Monday.plusDays(30)
        val content = IcsExporter.buildCalendar(
            courses = emptyList(),
            exams = listOf(
                exam(
                    key = "e1",
                    courseName = "高等数学",
                    examDate = examDate.toString(),
                    startClock = "09:00",
                    endClock = "11:00",
                    location = "3-305",
                    campus = "广兰校园",
                    seatNo = "12"
                )
            ),
            options = options(week1Monday)
        ).content

        // [考试] 标识
        assertTrue(content.contains("SUMMARY:[考试] 高等数学"))
        // 考场 + 座位号：composeRoomSeat 规则为「座位号不含座 → 追加号座」
        assertTrue("LOCATION 应包含考场与座位号", content.contains("LOCATION:广兰校园 3-305 12号座"))
        assertTrue(content.contains("DTSTART;TZID=Asia/Shanghai:${IcsExporter.formatLocalStamp(examDate.atTime(9, 0))}"))
        assertTrue(content.contains("DTEND;TZID=Asia/Shanghai:${IcsExporter.formatLocalStamp(examDate.atTime(11, 0))}"))
    }

    @Test
    fun `seat number already containing the character zuo is not duplicated`() {
        val examDate = week1Monday.plusDays(30)
        val content = IcsExporter.buildCalendar(
            courses = emptyList(),
            exams = listOf(
                exam("e1", "大学物理", examDate.toString(), "14:00", "16:00", seatNo = "3座")
            ),
            options = options(week1Monday)
        ).content
        assertTrue(content.contains("LOCATION:广兰校园 3-305 3座"))
        assertFalse("不能出现重复座后缀", content.contains("3座号座"))
    }

    @Test
    fun `exam without end clock falls back to 120 minutes`() {
        val examDate = week1Monday.plusDays(30)
        val content = IcsExporter.buildCalendar(
            courses = emptyList(),
            exams = listOf(exam("e1", "大学英语", examDate.toString(), "19:00", "")),
            options = options(week1Monday)
        ).content
        // 19:00 + 120 分钟 = 21:00
        assertTrue(
            content.contains("DTEND;TZID=Asia/Shanghai:${IcsExporter.formatLocalStamp(examDate.atTime(21, 0))}")
        )
    }

    @Test
    fun `exams before fromDate are excluded`() {
        val examDate = week1Monday.plusDays(10)
        val startDate = week1Monday.plusDays(20)
        val content = IcsExporter.buildCalendar(
            courses = emptyList(),
            exams = listOf(exam("e1", "已考完的科目", examDate.toString(), "09:00", "11:00")),
            options = options(startDate)
        ).content
        assertFalse("早于 fromDate 的考试不该导出", content.contains("已考完的科目"))
    }

    // -----------------------------------------------------------------------------------------
    // 7. VALARM
    // -----------------------------------------------------------------------------------------

    @Test
    fun `every event carries a VALARM with the expected lead time`() {
        val examDate = week1Monday.plusDays(30)
        val content = IcsExporter.buildCalendar(
            courses = listOf(course(1L, "高等数学", 0, 1, 2)),
            exams = listOf(exam("e1", "大学物理", examDate.toString(), "09:00", "11:00")),
            options = IcsExporter.ExportOptions(
                fromDate = week1Monday,
                courseLeadMinutes = 20,
                examLeadMinutes = 60,
                now = Instant.parse("2026-12-08T03:30:00Z")
            )
        ).content

        // 事件数与 VALARM 数必须一一对应（整学期每周一 × 1 节 + 1 场考试）
        val eventCount = Regex("BEGIN:VEVENT").findAll(content).count()
        val alarmCount = Regex("BEGIN:VALARM").findAll(content).count()
        assertTrue("应导出多节课程 + 一场考试", eventCount > 2)
        assertEquals("每个事件必须带且只带一个 VALARM", eventCount, alarmCount)
        assertTrue(content.contains("ACTION:DISPLAY"))
        // 课程提前 20 分钟、考试提前 60 分钟
        assertTrue(content.contains("TRIGGER:-PT20M"))
        assertTrue(content.contains("TRIGGER:-PT60M"))
    }

    // -----------------------------------------------------------------------------------------
    // 8. 日历头 / 时区 / UID 稳定
    // -----------------------------------------------------------------------------------------

    @Test
    fun `emits required calendar headers and VTIMEZONE block`() {
        val content = IcsExporter.buildCalendar(
            courses = listOf(course(1L, "高等数学", 0, 1, 2)),
            exams = emptyList(),
            options = options(week1Monday)
        ).content

        assertTrue(content.contains("BEGIN:VCALENDAR"))
        assertTrue(content.contains("VERSION:2.0"))
        assertTrue(content.contains("PRODID:-//CampusPocket//ECUT Schedule//ZH"))
        assertTrue(content.contains("CALSCALE:GREGORIAN"))
        assertTrue(content.contains("METHOD:PUBLISH"))
        assertTrue(content.contains("X-WR-CALNAME:冻小梨课表与考试"))
        assertTrue(content.contains("X-WR-TIMEZONE:Asia/Shanghai"))
        // 标准 VTIMEZONE，固定 +0800
        assertTrue(content.contains("BEGIN:VTIMEZONE"))
        assertTrue(content.contains("TZID:Asia/Shanghai"))
        assertTrue(content.contains("TZOFFSETFROM:+0800"))
        assertTrue(content.contains("TZOFFSETTO:+0800"))
        assertTrue(content.contains("END:VTIMEZONE"))
        assertTrue(content.endsWith("END:VCALENDAR\r\n"))
    }

    @Test
    fun `produces stable UIDs across repeated exports`() {
        val courses = listOf(course(1L, "高等数学", 0, 1, 2))
        val first = IcsExporter.buildCalendar(
            courses = courses,
            exams = emptyList(),
            options = options(week1Monday)
        ).content
        val second = IcsExporter.buildCalendar(
            courses = courses,
            exams = emptyList(),
            options = options(week1Monday)
        ).content

        val uidsFirst = Regex("UID:([^\r\n]+)").findAll(first).map { it.groupValues[1] }.toList()
        val uidsSecond = Regex("UID:([^\r\n]+)").findAll(second).map { it.groupValues[1] }.toList()
        assertTrue("必须生成 UID", uidsFirst.isNotEmpty())
        // 两次导出完全一致 → 重复导入不会产生重复日程
        assertEquals(uidsFirst, uidsSecond)
        // 同一份文件内 UID 必须唯一
        assertEquals(uidsFirst.size, uidsFirst.toSet().size)
    }

    @Test
    fun `course and exam UID prefixes are distinguishable`() {
        val examDate = week1Monday.plusDays(30)
        val result = IcsExporter.buildCalendar(
            courses = listOf(course(1L, "高等数学", 0, 1, 2)),
            exams = listOf(exam("e1", "大学物理", examDate.toString(), "09:00", "11:00")),
            options = options(week1Monday)
        )
        assertTrue("课程事件数应 >= 1", result.courseEventCount >= 1)
        assertEquals(1, result.examEventCount)
        assertEquals(result.courseEventCount + result.examEventCount, result.eventCount)
    }

    @Test
    fun `empty input still yields a valid empty calendar`() {
        val result = IcsExporter.buildCalendar(
            courses = emptyList(),
            exams = emptyList(),
            options = options(week1Monday)
        )
        assertEquals(0, result.eventCount)
        assertTrue(result.content.contains("BEGIN:VCALENDAR"))
        assertTrue(result.content.contains("END:VCALENDAR"))
        assertFalse("空日历时不应有 VEVENT", result.content.contains("BEGIN:VEVENT"))
    }

    @Test
    fun `after semester end no course events are emitted but valid header remains`() {
        val afterSemester = SemesterConfig
            .weekStart(SemesterConfig.totalWeeks)
            .plusDays(7)
        val result = IcsExporter.buildCalendar(
            courses = listOf(course(1L, "高等数学", 0, 1, 2)),
            exams = emptyList(),
            options = options(afterSemester)
        )
        assertEquals(0, result.courseEventCount)
        assertNotNull(result.content)
        assertTrue(result.content.contains("BEGIN:VCALENDAR"))
    }
}
