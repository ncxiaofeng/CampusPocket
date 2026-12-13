package com.ecut.campuspocket.ui.liquid

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v4 底栏「液态透镜胶囊」规格回归测试。
 *
 * 这里锁死三件真机上最容易回退的事：
 * 1. 几何：上下 4dp / 左右 3dp 内缩，60dp 底栏得到 52dp 修长胶囊；
 * 2. 排版：21dp 图标、10.5sp 标签、2dp 间距、选中 Medium / 未选中 Normal；
 * 3. 材质：浅色 / 深色两套半透渐变 + 0.75dp 顶部高光边，且不再出现
 *    实心 `White 0.88f` 大白块（旧实现）。
 */
class LiquidLensSpecTest {

    @Test
    fun `capsule geometry matches the v4 inset contract`() {
        assertEquals(3f, LiquidLensSpec.HorizontalInset.value, 0.001f)
        assertEquals(4f, LiquidLensSpec.VerticalInset.value, 0.001f)
        // 60dp 底栏 - 上下各 4dp = 52dp 胶囊，圆角 = 高度 / 2 = 26dp。
        assertEquals(52f, LiquidLensSpec.heightFor(60.dp).value, 0.001f)
        assertEquals(26f, LiquidLensSpec.heightFor(60.dp).value / 2f, 0.001f)
        // Tab 槽位 74dp - 左右各 3dp = 68dp。
        assertEquals(68f, LiquidLensSpec.widthFor(74.dp).value, 0.001f)
    }

    @Test
    fun `capsule width never collapses below the minimum or exceeds the tab slot`() {
        // 极窄屏兜底：36dp 下限，避免胶囊缩成不可见的小点。
        assertEquals(36f, LiquidLensSpec.widthFor(20.dp).value, 0.001f)
        // 正常宽度严格是槽位 - 6dp。
        assertEquals(94f, LiquidLensSpec.widthFor(100.dp).value, 0.001f)
        // 高度也不会因为异常底栏高度变成负数。
        assertTrue(LiquidLensSpec.heightFor(2.dp).value >= 1f)
    }

    @Test
    fun `tab typography matches the v4 spec`() {
        assertEquals(21f, LiquidLensSpec.IconSize.value, 0.001f)
        assertEquals(2f, LiquidLensSpec.IconLabelSpacing.value, 0.001f)
        assertEquals(10.5f, LiquidLensSpec.LabelFontSize.value, 0.001f)
        assertEquals(10.5.sp, LiquidLensSpec.LabelFontSize)
        assertEquals(FontWeight.Medium, LiquidLensSpec.labelFontWeight(selected = true))
        assertEquals(FontWeight.Normal, LiquidLensSpec.labelFontWeight(selected = false))
        // 0.75dp 的顶部极细高光边。
        assertEquals(0.75f, LiquidLensSpec.TopHighlightWidth.value, 0.001f)
    }

    @Test
    fun `light capsule is translucent instead of a solid white block`() {
        val palette = LiquidLensSpec.paletteFor(isDark = false)
        // 纵向渐变：White 0.46 → #0F172A 0.06。
        // 注意：Compose Color 的 alpha 按 8bit 量化（0.46 → 117/255 ≈ 0.4588），
        // 断言用 0.01 容差即可锁死档位，又不会误报量化误差。
        assertEquals(0.46f, palette.fillTop.alpha, 0.01f)
        assertEquals(Color.White.red, palette.fillTop.red, 0.001f)
        assertEquals(0.06f, palette.fillBottom.alpha, 0.01f)
        assertEquals(0x0F / 255f, palette.fillBottom.red, 0.01f)
        assertEquals(0x17 / 255f, palette.fillBottom.green, 0.01f)
        assertEquals(0x2A / 255f, palette.fillBottom.blue, 0.01f)
        // 顶部高光：White 0.78 → Transparent → #0F172A 0.06。
        assertEquals(0.78f, palette.highlightStart.alpha, 0.01f)
        assertEquals(0f, palette.highlightMiddle.alpha, 0.001f)
        assertEquals(0.06f, palette.highlightEnd.alpha, 0.01f)
        // 旧 v2/v3 的实心白块（White 0.88）必须彻底消失。
        assertNotEquals(0.88f, palette.fillTop.alpha, 0.01f)
    }

    @Test
    fun `dark capsule keeps the low contrast white lens gradient`() {
        val palette = LiquidLensSpec.paletteFor(isDark = true)
        assertEquals(0.18f, palette.fillTop.alpha, 0.01f)
        assertEquals(0.10f, palette.fillBottom.alpha, 0.01f)
        assertEquals(0.30f, palette.highlightStart.alpha, 0.01f)
        assertEquals(0f, palette.highlightMiddle.alpha, 0.001f)
        assertEquals(0.08f, palette.highlightEnd.alpha, 0.01f)
        // 深色模式下本体两段都是白色（只是透明度不同），不会出现冷蓝色偏。
        assertEquals(palette.fillTop.red, palette.fillBottom.red, 0.001f)
        assertEquals(palette.fillTop.green, palette.fillBottom.green, 0.001f)
        assertEquals(palette.fillTop.blue, palette.fillBottom.blue, 0.001f)
    }
}
