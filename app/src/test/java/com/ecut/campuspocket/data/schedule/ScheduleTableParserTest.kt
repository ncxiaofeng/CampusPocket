package com.ecut.campuspocket.data.schedule

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * [ScheduleTableParser]（表格结构化阶段）的专项单测。
 *
 * 重点覆盖：
 * - 表头识别与列语义映射；
 * - 合并单元格（日期/时间/课程只在首行）向下填充；
 * - 一格多教室拆成多条草稿、教室前缀补全；
 * - 中文冒号时间与「教学周第X周（M月D日）」单元格的提取；
 * - 负例：场地借用表、成绩登记表（个人隐私）必须返回空；普通群通知必须回落旧逻辑。
 */
class ScheduleTableParserTest {

    private val referenceDate: LocalDate = LocalDate.of(2026, 12, 11)

    @Test
    fun `fills down merged date and course cells`() {
        val text = """
            考试时间	考试课程	考场	人数
            2026-12-20 08:30-10:30	高等数学	3-101	30
            		3-102	28
        """.trimIndent()

        val drafts = ScheduleTableParser.parse(text, referenceDate)
        assertEquals(2, drafts?.size)
        assertEquals(listOf("3-101", "3-102"), drafts!!.map { it.room })
        drafts.forEach { draft ->
            assertEquals(ParsedItemKind.EXAM, draft.kind)
            assertEquals("高等数学", draft.title)
            assertEquals("2026-12-20", draft.examDate)
            assertEquals("08:30", draft.startClock)
            assertEquals("10:30", draft.endClock)
        }
    }

    @Test
    fun `fills down merged date for space separated merged rows`() {
        val text = """
            考试时间 考试课程 考场序号 班级 人数 考试地点
            2025-12-30
            星期二
            14:30-16:30 线性代数 18 2424401 28 3-205
            19 2424402 29 3-207
            62 2420502 30 3-413
        """.trimIndent()

        val drafts = ScheduleTableParser.parse(text, referenceDate)
        assertEquals(3, drafts?.size)
        assertEquals(listOf("3-205", "3-207", "3-413"), drafts!!.map { it.room })
        drafts.forEach { draft ->
            assertEquals("线性代数", draft.title)
            assertEquals("2025-12-30", draft.examDate)
            assertEquals("14:30", draft.startClock)
            assertEquals("16:30", draft.endClock)
        }
    }

    @Test
    fun `splits multiple rooms in one cell and completes bare room numbers`() {
        val text = """
            考试时间 考试课程 考试地点
            2026-12-20 08:30-10:30 高等数学 3-101、3-102
            2026-12-21 14:00-16:00 线性代数 三教阶13、14
        """.trimIndent()

        val drafts = ScheduleTableParser.parse(text, referenceDate)
        assertEquals(4, drafts?.size)
        assertEquals(listOf("3-101", "3-102", "三教阶13", "三教阶14"), drafts!!.map { it.room }.sortedBy { it })
        assertEquals(2, drafts.count { it.title == "线性代数" })
        assertTrue(drafts.filter { it.title == "线性代数" }.all { it.room.startsWith("三教阶") })
    }

    @Test
    fun `parses chinese colon clock and weekday period inside merged cell with teacher column`() {
        val text = """
            考试时间 考试课程 地点 任课老师
            教学周第15周
            （12月21日）
            周日5-6节
            14：00—15：40 大学日语Ⅲ 3-阶13 刘艳绒
        """.trimIndent()

        val drafts = ScheduleTableParser.parse(text, referenceDate)
        assertEquals(1, drafts?.size)
        val draft = drafts!!.single()
        assertEquals(ParsedItemKind.EXAM, draft.kind)
        // Unicode 罗马数字会按 OCR 常见写法归一为 ASCII（Ⅲ -> III）
        assertEquals("大学日语III", draft.title)
        assertEquals("2026-12-21", draft.examDate)
        assertEquals("14:00", draft.startClock)
        assertEquals("15:40", draft.endClock)
        assertEquals(5, draft.startPeriod)
        assertEquals(6, draft.endPeriod)
        assertEquals("3-阶13", draft.room)
        assertEquals("刘艳绒", draft.teacher)
    }

    @Test
    fun `keeps empty room cell in tab separated sheet row`() {
        val text = """
            考试时间	考试课程	考场	人数
            2026-06-27 09:00-11:00	概率论与数理统计	3-219	30
            			28
        """.trimIndent()

        val drafts = ScheduleTableParser.parse(text, referenceDate)
        assertEquals(2, drafts?.size)
        assertEquals("3-219", drafts!![0].room)
        assertEquals("", drafts[1].room)
        assertEquals("概率论与数理统计", drafts[1].title)
        assertEquals("2026-06-27", drafts[1].examDate)
        assertEquals("09:00", drafts[1].startClock)
    }

    @Test
    fun `parses addition course table as course kind`() {
        val text = """
            上课时间 课程名称 教室 任课教师
            周一第3-4节 高等数学 3-101 王老师
        """.trimIndent()

        val drafts = ScheduleTableParser.parse(text, referenceDate)
        assertEquals(1, drafts?.size)
        val draft = drafts!!.single()
        assertEquals(ParsedItemKind.COURSE, draft.kind)
        assertEquals("高等数学", draft.title)
        assertEquals("3-101", draft.room)
        assertEquals(0, draft.dayOfWeek)
        assertEquals(3, draft.startPeriod)
        assertEquals(4, draft.endPeriod)
    }

    @Test
    fun `rejects venue booking table instead of parsing it as courses`() {
        val text = """
            开始日期 结束日期 周次 星期 节次 场地编号 场地名称 借用原因
            2026-11-04 2026-11-04 9 星期三 3-4 阶8 阶8 教学使用
            2026-11-05 2026-11-05 9 星期四 5-6 阶9 阶9 教学使用
        """.trimIndent()

        assertEquals(emptyList<ParsedScheduleDraft>(), ScheduleTableParser.parse(text, referenceDate))
        assertEquals(emptyList<ParsedScheduleDraft>(), ScheduleTextParser.parse(text, referenceDate))
    }

    @Test
    fun `rejects score registration table with privacy columns`() {
        val text = """
            学号 姓名 班级 考试成绩
            2024001 张三 2420501 88
            2024002 李四 2420502 91
        """.trimIndent()

        assertEquals(emptyList<ParsedScheduleDraft>(), ScheduleTableParser.parse(text, referenceDate))
        assertEquals(emptyList<ParsedScheduleDraft>(), ScheduleTextParser.parse(text, referenceDate))
    }

    @Test
    fun `returns null for plain group notice so legacy parser keeps handling it`() {
        val text = "同学们注意：下周三第3-4节的高等数学课调到周五，教室不变，请相互转告。"
        assertNull(ScheduleTableParser.parse(text, referenceDate))
    }

    @Test
    fun `returns null for single exam notice that is not a table`() {
        val text = "【期末考试通知】《高等数学》 12月15日 14:00-16:00 地点：广兰 3-201 座位号：18 闭卷"
        assertNull(ScheduleTableParser.parse(text, referenceDate))
    }

    @Test
    fun `infers columns for headerless table rows`() {
        val text = """
            2026/12/9 2420501Z-2 周三3-4节 14 3-622 数字图像处理
            2026/12/9 2420503-4 周三3-4节 14 3-623 数字图像处理
        """.trimIndent()

        val drafts = ScheduleTableParser.parse(text, referenceDate)
        assertEquals(2, drafts?.size)
        assertEquals(listOf("3-622", "3-623"), drafts!!.map { it.room })
        drafts.forEach { draft ->
            assertEquals(ParsedItemKind.EXAM, draft.kind)
            assertEquals("数字图像处理", draft.title)
            assertEquals("2026-12-09", draft.examDate)
            assertEquals(3, draft.startPeriod)
            assertEquals(4, draft.endPeriod)
        }
    }
}