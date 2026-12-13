package com.ecut.campuspocket.ui.components

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v5 T2 课表网格几何的纯 JVM 单测。
 *
 * 这里锁死的是「午休 / 晚休分隔槽位」的纵向坐标契约：任何人改行高或分隔高度时，
 * 只要跨节课程块与时间轴 / 分隔胶囊开始错位，测试就会立刻失败。
 */
class ScheduleGridGeometryTest {

    private val rowHeight = 56.dp
    private val breakHeight = ScheduleGridGeometry.BreakSlotHeight

    @Test
    fun `break slots only appear above their insertion periods`() {
        assertEquals(0, ScheduleGridGeometry.breakSlotCount(4))
        assertEquals(1, ScheduleGridGeometry.breakSlotCount(5))
        assertEquals(1, ScheduleGridGeometry.breakSlotCount(8))
        assertEquals(2, ScheduleGridGeometry.breakSlotCount(9))
        assertEquals(2, ScheduleGridGeometry.breakSlotCount(10))

        assertEquals(0, ScheduleGridGeometry.breakSlotsBefore(4, 10))
        assertEquals(1, ScheduleGridGeometry.breakSlotsBefore(5, 10))
        assertEquals(1, ScheduleGridGeometry.breakSlotsBefore(8, 10))
        assertEquals(2, ScheduleGridGeometry.breakSlotsBefore(9, 10))
    }

    @Test
    fun `period tops account for the lunch and dinner break slots`() {
        assertEquals(0f, ScheduleGridGeometry.periodTop(1, rowHeight, 10).value, 0.01f)
        assertEquals(168f, ScheduleGridGeometry.periodTop(4, rowHeight, 10).value, 0.01f)
        // 第 5 节前插入了午休槽位：4 * 56 + 24 = 248。
        assertEquals(248f, ScheduleGridGeometry.periodTop(5, rowHeight, 10).value, 0.01f)
        assertEquals(416f, ScheduleGridGeometry.periodTop(8, rowHeight, 10).value, 0.01f)
        // 第 9 节前同时有午休 + 晚休：8 * 56 + 48 = 496。
        assertEquals(496f, ScheduleGridGeometry.periodTop(9, rowHeight, 10).value, 0.01f)
        assertEquals(552f, ScheduleGridGeometry.periodTop(10, rowHeight, 10).value, 0.01f)
    }

    @Test
    fun `content height includes every rendered break slot`() {
        assertEquals(4 * 56f, ScheduleGridGeometry.contentHeight(4, rowHeight).value, 0.01f)
        assertEquals(5 * 56f + 24f, ScheduleGridGeometry.contentHeight(5, rowHeight).value, 0.01f)
        assertEquals(8 * 56f + 24f, ScheduleGridGeometry.contentHeight(8, rowHeight).value, 0.01f)
        assertEquals(9 * 56f + 48f, ScheduleGridGeometry.contentHeight(9, rowHeight).value, 0.01f)
        assertEquals(10 * 56f + 48f, ScheduleGridGeometry.contentHeight(10, rowHeight).value, 0.01f)
    }

    @Test
    fun `adjacent periods are separated by exactly the break slot height`() {
        for (period in 1 until 10) {
            val bottom = ScheduleGridGeometry.periodBottom(period, rowHeight, 10)
            val nextTop = ScheduleGridGeometry.periodTop(period + 1, rowHeight, 10)
            val expectedGap = when (period) {
                ScheduleGridGeometry.LunchBreakAfterPeriod,
                ScheduleGridGeometry.DinnerBreakAfterPeriod -> breakHeight
                else -> 0.dp
            }
            assertEquals(
                "gap after period $period",
                expectedGap.value,
                (nextTop - bottom).value,
                0.01f
            )
        }
    }

    @Test
    fun `blocks spanning a break slot include the slot height`() {
        // 4–5 跨午休：2 * 56 + 24 - 2 * 1.25 = 133.5。
        assertEquals(
            133.5f,
            ScheduleGridGeometry.blockHeight(4, 5, rowHeight, 10).value,
            0.01f
        )
        // 8–9 跨晚休：同样 133.5。
        assertEquals(
            133.5f,
            ScheduleGridGeometry.blockHeight(8, 9, rowHeight, 10).value,
            0.01f
        )
        // 单节块：56 - 2.5 = 53.5。
        assertEquals(
            53.5f,
            ScheduleGridGeometry.blockHeight(4, 4, rowHeight, 10).value,
            0.01f
        )
        // 5–8 不跨任何槽位：4 * 56 - 2.5 = 221.5。
        assertEquals(
            221.5f,
            ScheduleGridGeometry.blockHeight(5, 8, rowHeight, 10).value,
            0.01f
        )
    }

    @Test
    fun `break capsules sit inside their slots without touching block tops`() {
        // 午休槽位上沿 = 第 4 节下沿 = 224；胶囊居中后上沿 227，下沿 245。
        assertEquals(224f, ScheduleGridGeometry.breakSlotTop(4, rowHeight, 10).value, 0.01f)
        assertEquals(227f, ScheduleGridGeometry.breakCapsuleTop(4, rowHeight, 10).value, 0.01f)
        // 第 5 节卡片上沿 248 + 1.25 = 249.25，严格低于胶囊下沿 245。
        val blockTop = ScheduleGridGeometry.blockTop(5, rowHeight, 10)
        val capsuleBottom = ScheduleGridGeometry.breakCapsuleTop(4, rowHeight, 10) +
            ScheduleGridGeometry.BreakCapsuleHeight
        assertTrue(
            "block top ${blockTop.value} must be below capsule bottom ${capsuleBottom.value}",
            blockTop > capsuleBottom
        )
    }

    @Test
    fun `taller rows scale every coordinate monotonically`() {
        val tall = 76.dp
        var previous = -1f
        for (period in 1..10) {
            val top = ScheduleGridGeometry.periodTop(period, tall, 10).value
            assertTrue("period $period top must increase", top > previous)
            previous = top
        }
        assertEquals(
            10 * 76f + 48f,
            ScheduleGridGeometry.contentHeight(10, tall).value,
            0.01f
        )
    }
}
