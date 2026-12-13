package com.ecut.campuspocket.ui.components

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * v5 T2 课表网格几何的唯一真源。
 *
 * 课表不再画纵横网格线，而是在第 4/5 节之间插入 `午休`、第 8/9 节之间插入 `晚休`
 * 两个**独立的分隔槽位**。所有纵向坐标都必须经过本对象计算，避免「卡片按
 * `rowHeight * (period - 1)` 定位、时间轴却另算一套」导致跨节课程块在分隔区错位。
 *
 * ## 坐标口径
 *
 * - [periodTop]：某一节在网格内的**上沿**（含它之前所有分隔槽位的高度）；
 * - [periodBottom]：某一节的下沿；
 * - [blockTop] / [blockHeight]：课程卡片相对 [periodTop] 再内缩 [CardVerticalInset]，
 *   因此跨越 `4→5` 或 `8→9` 的课程块会把整个分隔槽位高度算进卡片，视觉上连续不断裂；
 * - [contentHeight]：整张网格（含分隔槽位）的总高度。
 *
 * 全部为纯函数（只依赖 `Dp` 四则运算），可在 JVM 单测里穷举节次边界。
 */
object ScheduleGridGeometry {

    /** 午休分隔胶囊插在第 4 节之后（即第 4/5 节之间）。 */
    const val LunchBreakAfterPeriod: Int = 4

    /** 晚休分隔胶囊插在第 8 节之后（即第 8/9 节之间）。 */
    const val DinnerBreakAfterPeriod: Int = 8

    /** 分隔槽位总高度：胶囊 18dp + 上下各 3dp 呼吸。 */
    val BreakSlotHeight: Dp = 24.dp

    /** 分隔胶囊自身高度。 */
    val BreakCapsuleHeight: Dp = 18.dp

    /** 课程卡片左右内缩：相邻两列合计 3dp 呼吸间距。 */
    val CardHorizontalInset: Dp = 1.5.dp

    /** 课程卡片上下内缩：相邻两节合计 2.5dp 呼吸间距。 */
    val CardVerticalInset: Dp = 1.25.dp

    /** 网格内实际存在的分隔槽位数量（0 / 1 / 2）。 */
    fun breakSlotCount(periodCount: Int): Int {
        var count = 0
        if (periodCount > LunchBreakAfterPeriod) count++
        if (periodCount > DinnerBreakAfterPeriod) count++
        return count
    }

    /** `period` 之前（不含自身）一共跨过了几个分隔槽位。 */
    fun breakSlotsBefore(period: Int, periodCount: Int): Int {
        var count = 0
        if (periodCount > LunchBreakAfterPeriod && period > LunchBreakAfterPeriod) count++
        if (periodCount > DinnerBreakAfterPeriod && period > DinnerBreakAfterPeriod) count++
        return count
    }

    /**
     * 某一节的上沿 y 坐标。
     *
     * 第 1 节恒为 0；第 5 节自动加上午休槽位，第 9 节自动加上午休 + 晚休两个槽位。
     */
    fun periodTop(
        period: Int,
        rowHeight: Dp,
        periodCount: Int,
        breakSlotHeight: Dp = BreakSlotHeight
    ): Dp {
        val clamped = period.coerceAtLeast(1)
        val slots = breakSlotsBefore(clamped, periodCount)
        return rowHeight * (clamped - 1) + breakSlotHeight * slots
    }

    /** 某一节的下沿 y 坐标。 */
    fun periodBottom(
        period: Int,
        rowHeight: Dp,
        periodCount: Int,
        breakSlotHeight: Dp = BreakSlotHeight
    ): Dp = periodTop(period, rowHeight, periodCount, breakSlotHeight) + rowHeight

    /** 分隔槽位的上沿（紧贴 `afterPeriod` 那一节的下沿）。 */
    fun breakSlotTop(
        afterPeriod: Int,
        rowHeight: Dp,
        periodCount: Int,
        breakSlotHeight: Dp = BreakSlotHeight
    ): Dp = periodBottom(afterPeriod, rowHeight, periodCount, breakSlotHeight)

    /** 分隔胶囊的上沿：在槽位内垂直居中。 */
    fun breakCapsuleTop(
        afterPeriod: Int,
        rowHeight: Dp,
        periodCount: Int,
        breakSlotHeight: Dp = BreakSlotHeight,
        capsuleHeight: Dp = BreakCapsuleHeight
    ): Dp = breakSlotTop(afterPeriod, rowHeight, periodCount, breakSlotHeight) +
        (breakSlotHeight - capsuleHeight) / 2f

    /** 课程卡片的上沿。 */
    fun blockTop(
        startPeriod: Int,
        rowHeight: Dp,
        periodCount: Int,
        verticalInset: Dp = CardVerticalInset
    ): Dp = periodTop(startPeriod, rowHeight, periodCount) + verticalInset

    /**
     * 课程卡片高度：从起始节上沿到结束节下沿，减去上下内缩。
     *
     * 跨分隔区的块（如 4–5 / 8–9）会自动把 [BreakSlotHeight] 算进来，
     * 因此卡片高度与真实纵向坐标严格对齐，不会出现「卡片短一截」或「压住胶囊」。
     */
    fun blockHeight(
        startPeriod: Int,
        endPeriod: Int,
        rowHeight: Dp,
        periodCount: Int,
        verticalInset: Dp = CardVerticalInset
    ): Dp {
        val start = startPeriod.coerceAtLeast(1)
        val end = endPeriod.coerceAtLeast(start)
        val raw = periodBottom(end, rowHeight, periodCount) -
            periodTop(start, rowHeight, periodCount) -
            verticalInset * 2f
        return raw.coerceAtLeast(1.dp)
    }

    /** 整张网格（含分隔槽位）的总高度。 */
    fun contentHeight(
        periodCount: Int,
        rowHeight: Dp,
        breakSlotHeight: Dp = BreakSlotHeight
    ): Dp {
        val count = periodCount.coerceAtLeast(1)
        return rowHeight * count + breakSlotHeight * breakSlotCount(count)
    }
}
