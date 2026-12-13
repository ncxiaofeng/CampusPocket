package com.ecut.campuspocket.ui.liquid

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 悬浮液态玻璃导航栏的纯几何单测。
 *
 * 这里锁死的是**手势落点契约**：松手位置经 `roundToInt().coerceIn(...)` 得到的索引，
 * 必须与胶囊最终弹簧停靠的中心严格同源，否则就会出现「胶囊滑到 A、页面切到 B」。
 */
class LiquidFloatingNavBarMetricsTest {

    @Test
    fun `splits the capsule evenly between five nav items`() {
        val metrics = computeFloatingNavMetrics(
            totalWidth = 500f,
            itemCount = 5,
            horizontalPadding = 10f
        )
        assertNotNull(metrics)
        metrics!!
        // 可用宽度 = 500 - 20 = 480，每项 96。
        assertEquals(96f, metrics.itemWidth, 0.01f)
        assertEquals(480f, metrics.itemWidth * metrics.itemCount, 0.01f)

        // 中心：10 + 96 * i + 48。
        assertEquals(58f, metrics.centerOf(0), 0.01f)
        assertEquals(154f, metrics.centerOf(1), 0.01f)
        assertEquals(250f, metrics.centerOf(2), 0.01f)
        assertEquals(346f, metrics.centerOf(3), 0.01f)
        assertEquals(442f, metrics.centerOf(4), 0.01f)
    }

    @Test
    fun `maps every item center back to its own index`() {
        val metrics = computeFloatingNavMetrics(500f, 5, 10f)!!
        for (index in 0 until metrics.itemCount) {
            assertEquals(index, metrics.targetIndexFor(metrics.centerOf(index)))
        }
    }

    @Test
    fun `rounds continuous drag positions to the nearest item center`() {
        val metrics = computeFloatingNavMetrics(500f, 5, 10f)!!
        // 中心右侧但未过半：仍停在当前项。
        assertEquals(0, metrics.targetIndexFor(metrics.centerOf(0) + 40f))
        // 恰好过半（roundToInt 半入）：落到下一项。
        assertEquals(1, metrics.targetIndexFor(metrics.centerOf(0) + 48f))
        assertEquals(4, metrics.targetIndexFor(metrics.centerOf(4) - 47f))
        // 越界拖拽仍会收敛到首 / 尾。
        assertEquals(0, metrics.targetIndexFor(-1000f))
        assertEquals(4, metrics.targetIndexFor(1000f))
    }

    @Test
    fun `clamps the pill center to the first and last item`() {
        val metrics = computeFloatingNavMetrics(500f, 5, 10f)!!
        assertEquals(metrics.centerOf(0), metrics.clampCenter(-200f), 0.01f)
        assertEquals(metrics.centerOf(4), metrics.clampCenter(2000f), 0.01f)
        assertEquals(metrics.centerOf(2), metrics.clampCenter(metrics.centerOf(2)), 0.01f)
    }

    @Test
    fun `simulated left to right drag releases on the visual landing index`() {
        val metrics = computeFloatingNavMetrics(500f, 5, 10f)!!
        // 从第 0 项中心一路拖到第 3 项中心，再在最右端松手。
        val releaseX = metrics.clampCenter(metrics.centerOf(3) + 30f)
        val target = metrics.targetIndexFor(releaseX)
        assertEquals(3, target)
        // 胶囊最终停靠中心必须就是该索引的中心：视觉落点与切页结果一致。
        assertEquals(metrics.centerOf(3), metrics.centerOf(target), 0.01f)
    }

    @Test
    fun `returns null when width or item count is invalid`() {
        assertNull(computeFloatingNavMetrics(totalWidth = 0f, itemCount = 5, horizontalPadding = 10f))
        assertNull(computeFloatingNavMetrics(totalWidth = 500f, itemCount = 0, horizontalPadding = 10f))
        // 内边距吃掉全部宽度时不能返回负的 itemWidth。
        assertNull(computeFloatingNavMetrics(totalWidth = 10f, itemCount = 5, horizontalPadding = 10f))
    }
}
