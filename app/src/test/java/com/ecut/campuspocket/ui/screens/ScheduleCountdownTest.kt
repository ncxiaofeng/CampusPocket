package com.ecut.campuspocket.ui.screens

import com.ecut.campuspocket.data.SemesterConfig
import com.ecut.campuspocket.data.local.CourseEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

class ScheduleCountdownTest {

    private fun sampleCourse(
        id: Long,
        title: String,
        dayOfWeek: Int,
        startPeriod: Int,
        endPeriod: Int,
        week: Int
    ) = CourseEntity(
        id = id,
        dayOfWeek = dayOfWeek,
        startSlot = ((startPeriod - 1) / 2) + 1,
        slotSpan = 1,
        title = title,
        room = "3-608",
        teacher = "张老师",
        startPeriod = startPeriod,
        endPeriod = endPeriod,
        campus = "广兰校园",
        startWeek = week,
        endWeek = week,
        colorSeed = id.toInt(),
        weeksSpec = "${week}周",
        weeksCsv = week.toString()
    )

    @Test
    fun computesCountdownAndInClassAndNextCourseTransitions() {
        val today = LocalDate.now()
        val week = SemesterConfig.weekFor(today)
        val dow = today.dayOfWeek.value - 1
        val courses = listOf(
            sampleCourse(1L, "GNSS原理", dow, startPeriod = 1, endPeriod = 2, week = week),
            sampleCourse(2L, "数字图像处理", dow, startPeriod = 3, endPeriod = 4, week = week)
        )

        // 07:45 -> 距第 1 节（08:00）还有 15 分钟
        val beforeFirst = computeTodayScheduleState(
            allCourses = courses,
            adjustments = emptyList(),
            now = LocalDateTime.of(today, LocalTime.of(7, 45))
        )
        assertFalse(beforeFirst.isInClass)
        assertEquals(15, beforeFirst.minutesUntilNext)
        assertEquals("15′", beforeFirst.headlineText)
        assertEquals("GNSS原理", beforeFirst.activeCourse?.course?.title)

        // 08:10 -> 第 1 节上课中，且预告下节课为数字图像处理
        val duringFirst = computeTodayScheduleState(
            allCourses = courses,
            adjustments = emptyList(),
            now = LocalDateTime.of(today, LocalTime.of(8, 10))
        )
        assertTrue(duringFirst.isInClass)
        assertEquals("上课中", duringFirst.headlineText)
        assertEquals("GNSS原理", duringFirst.activeCourse?.course?.title)
        assertEquals("数字图像处理", duringFirst.nextCourse?.course?.title)

        // 09:45 -> 下课后自动切换到第 2 节（10:00），倒计时 15 分钟
        val betweenClasses = computeTodayScheduleState(
            allCourses = courses,
            adjustments = emptyList(),
            now = LocalDateTime.of(today, LocalTime.of(9, 45))
        )
        assertFalse(betweenClasses.isInClass)
        assertEquals(15, betweenClasses.minutesUntilNext)
        assertEquals("15′", betweenClasses.headlineText)
        assertEquals("数字图像处理", betweenClasses.activeCourse?.course?.title)
    }
}
