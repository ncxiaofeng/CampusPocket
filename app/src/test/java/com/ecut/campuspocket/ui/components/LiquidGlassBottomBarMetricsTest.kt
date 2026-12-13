package com.ecut.campuspocket.ui.components

import androidx.compose.ui.unit.dp
import com.ecut.campuspocket.ui.liquid.LiquidLensSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 分离式双玻璃岛底栏的几何度量测试。
 *
 * 布局变更：`+` 按钮已移出左侧主胶囊、独立成右侧圆形玻璃岛，
 * 因此左侧主胶囊里 4 个 Tab 均分宽度，不再为中央空隙预留 `centerGap`。
 */
class LiquidGlassBottomBarMetricsTest {

    @Test
    fun `splits the main tab island evenly between four tabs`() {
        val metrics = computeTabMetrics(
            totalWidth = 1000f,
            tabCount = 4,
            horizontalPadding = 20f
        )
        assertNotNull(metrics)
        metrics!!
        // 可用宽度 = 1000 - 40 = 960，每 Tab 宽 240（4 个 Tab 严格均分）
        assertEquals(240f, metrics.tabWidth, 0.1f)
        assertEquals(960f, metrics.tabWidth * metrics.tabCount, 0.1f)

        // 中心：0 -> 140, 1 -> 380, 2 -> 620, 3 -> 860
        assertEquals(140f, metrics.centerOf(0), 0.1f)
        assertEquals(380f, metrics.centerOf(1), 0.1f)
        assertEquals(620f, metrics.centerOf(2), 0.1f)
        assertEquals(860f, metrics.centerOf(3), 0.1f)

        // 相邻 Tab 中心间距恒等于单 Tab 宽度，说明没有为 `+` 预留任何空洞。
        assertEquals(
            metrics.tabWidth,
            metrics.centerOf(1) - metrics.centerOf(0),
            0.1f
        )
        assertEquals(
            metrics.tabWidth,
            metrics.centerOf(3) - metrics.centerOf(2),
            0.1f
        )
    }

    @Test
    fun `maps slide positions to the nearest tab inside the pill`() {
        val metrics = computeTabMetrics(
            totalWidth = 1000f,
            tabCount = 4,
            horizontalPadding = 20f
        )!!
        assertEquals(0, metrics.nearestTabIndex(100f))
        assertEquals(1, metrics.nearestTabIndex(400f))
        assertEquals(2, metrics.nearestTabIndex(600f))
        assertEquals(3, metrics.nearestTabIndex(920f))
        // 恰好在两 Tab 中点附近时偏向距离更近的一侧。
        assertEquals(1, metrics.nearestTabIndex(379f))
        assertEquals(2, metrics.nearestTabIndex(621f))
    }

    @Test
    fun `clamps slider travel to the first and last tab centers`() {
        val metrics = computeTabMetrics(
            totalWidth = 1000f,
            tabCount = 4,
            horizontalPadding = 20f
        )!!
        // 滑块不允许越过首尾 Tab 的中心（否则会滑出玻璃胶囊边缘）。
        assertEquals(metrics.centerOf(0), metrics.clampSliderX(-200f), 0.1f)
        assertEquals(metrics.centerOf(3), metrics.clampSliderX(2000f), 0.1f)
        assertEquals(metrics.centerOf(1), metrics.clampSliderX(metrics.centerOf(1)), 0.1f)
        // 越界拖拽仍会命中最近的有效 Tab。
        assertEquals(0, metrics.nearestTabIndex(-200f))
        assertEquals(3, metrics.nearestTabIndex(2000f))
    }

    @Test
    fun `real phone width keeps every tab wide enough for the lens pill`() {
        // 以 411dp 宽屏幕、16dp 左右外边距、6dp 胶囊内边距估算左侧主胶囊宽度。
        val islandWidth = 411f - 16f * 2f - 58f - 10f
        val pad = 6f
        val metrics = computeTabMetrics(
            totalWidth = islandWidth,
            tabCount = 4,
            horizontalPadding = pad
        )!!
        // v4：透镜胶囊 = Tab 槽位 - 左右各 3dp 内缩，且不得超出槽位。
        val pillWidth = LiquidLensSpec.widthFor(metrics.tabWidth.dp).value
        assertEquals(metrics.tabWidth - 6f, pillWidth, 0.01f)
        assertEquals(4, metrics.tabCount)
        // 滑块宽度不得超过单 Tab 槽位，避免相邻 Tab 高亮时视觉重叠。
        assertEquals(true, pillWidth <= metrics.tabWidth)
        // 首尾滑块完整落在胶囊内。
        assertEquals(true, metrics.centerOf(0) - pillWidth / 2f >= 0f)
        assertEquals(true, metrics.centerOf(3) + pillWidth / 2f <= islandWidth)
    }

    @Test
    fun `lens capsule keeps four dp vertical and three dp horizontal inset`() {
        // 60dp 底栏 → 52dp 胶囊；Tab 槽位 240px → 234px 胶囊。
        assertEquals(52f, LiquidLensSpec.heightFor(60.dp).value, 0.01f)
        assertEquals(234f, LiquidLensSpec.widthFor(240.dp).value, 0.01f)
        assertEquals(3f, LiquidLensSpec.HorizontalInset.value, 0.01f)
        assertEquals(4f, LiquidLensSpec.VerticalInset.value, 0.01f)
    }

    @Test
    fun `returns null when the pill has no usable width`() {
        assertNull(computeTabMetrics(totalWidth = 0f, tabCount = 4, horizontalPadding = 6f))
        assertNull(computeTabMetrics(totalWidth = 100f, tabCount = 0, horizontalPadding = 6f))
        // 内边距吃掉全部宽度时不能返回负的 Tab 宽度。
        assertNull(computeTabMetrics(totalWidth = 10f, tabCount = 4, horizontalPadding = 6f))
    }

    @Test
    fun `bottom content inset always reserves room for the floating bar`() {
        // v2 兜底：即使没有系统导航栏，也必须留出至少 112dp，最后一张卡片才能完整露出。
        assertEquals(112.dp, resolveBottomBarContentInset(navigationBarPadding = 0.dp))
        assertEquals(112.dp, resolveBottomBarContentInset(navigationBarPadding = 10.dp))
        // 三键导航 / 高手势条时按实际高度扩展，而不是被 112dp 截断。
        assertTrue(
            resolveBottomBarContentInset(navigationBarPadding = 48.dp) > 112.dp
        )
        assertEquals(
            LiquidGlassBottomBarHeight + 48.dp + 16.dp,
            resolveBottomBarContentInset(navigationBarPadding = 48.dp)
        )
    }
}
