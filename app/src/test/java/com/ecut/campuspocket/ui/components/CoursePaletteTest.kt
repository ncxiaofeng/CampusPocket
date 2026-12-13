package com.ecut.campuspocket.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.max
import kotlin.math.min

/**
 * v5 T2 课表色板的纯 JVM 单测。
 *
 * 锁死两件事：
 * 1. 任务书指定的 8 + 8 色板与 0.80 / 0.86 填充 alpha 必须一字不差；
 * 2. 深 / 浅两套色板在真实主题背景上的文字对比度必须达到可读标准：
 *    浅色板深墨文字 >= 4.5:1；深色板白字 >= 3.5:1（含最亮的赤陶橙）。
 */
class CoursePaletteTest {

    private fun contrast(foreground: Color, background: Color): Float {
        val a = foreground.luminance()
        val b = background.luminance()
        return (max(a, b) + 0.05f) / (min(a, b) + 0.05f)
    }

    @Test
    fun `dark palette keeps the eight specified morandi colors`() {
        val expected = listOf(
            0xFF4F8A8B,
            0xFF5B84B1,
            0xFFC86D7C,
            0xFFD48C5A,
            0xFF8373B8,
            0xFF5D9B7E,
            0xFFB87A9E,
            0xFF6495A6
        )
        assertEquals(8, CoursePalette.darkColors.size)
        expected.forEachIndexed { index, argb ->
            assertEquals(
                "dark palette index $index",
                Color(argb),
                CoursePalette.darkColors[index]
            )
        }
        assertEquals(0.80f, CoursePalette.DarkCardAlpha, 1f / 255f)
        assertEquals(0.80f, CoursePalette.cardAlpha(isDark = true), 1f / 255f)
    }

    @Test
    fun `light palette keeps the eight specified macaron colors`() {
        val expected = listOf(
            0xFF6CC7B3,
            0xFF6BA6E5,
            0xFFEB8A73,
            0xFF9F8CE8,
            0xFFE582A5,
            0xFF7BC47F,
            0xFFE6B566,
            0xFF66B8C9
        )
        assertEquals(8, CoursePalette.lightColors.size)
        expected.forEachIndexed { index, argb ->
            assertEquals(
                "light palette index $index",
                Color(argb),
                CoursePalette.lightColors[index]
            )
        }
        assertEquals(0.86f, CoursePalette.LightCardAlpha, 1f / 255f)
        assertEquals(0.86f, CoursePalette.cardAlpha(isDark = false), 1f / 255f)
    }

    @Test
    fun `light cards use deep ink with high contrast on every macaron color`() {
        val foreground = CoursePalette.foregroundFor(isDark = false)
        assertEquals(CoursePalette.Ink, foreground)
        for (base in CoursePalette.lightColors) {
            val background = CoursePalette.cardBackgroundOn(base, isDark = false)
            val ratio = contrast(foreground, background)
            assertTrue(
                "light color ${base.value} contrast=$ratio",
                ratio >= 4.5f
            )
        }
    }

    @Test
    fun `dark cards keep readable white text on every morandi color`() {
        val foreground = CoursePalette.foregroundFor(isDark = true)
        assertEquals(Color.White, foreground)
        for (base in CoursePalette.darkColors) {
            val background = CoursePalette.cardBackgroundOn(base, isDark = true)
            val ratio = contrast(foreground, background)
            assertTrue(
                "dark color ${base.value} contrast=$ratio",
                ratio >= 3.5f
            )
        }
    }

    @Test
    fun `secondary and tertiary text stay legible through alpha`() {
        // 次级 / 底部文字是同一前景色压 alpha，不能低到看不清。
        assertTrue(CoursePalette.secondaryForegroundFor(true).alpha >= 0.80f)
        assertTrue(CoursePalette.tertiaryForegroundFor(true).alpha >= 0.62f)
        assertTrue(CoursePalette.secondaryForegroundFor(false).alpha >= 0.70f)
        assertTrue(CoursePalette.tertiaryForegroundFor(false).alpha >= 0.60f)
        // 顶部微光边必须存在但足够轻，不能变成白框。
        val darkEdge = CoursePalette.topEdgeColor(isDark = true)
        assertTrue(darkEdge.alpha in 0.20f..0.50f)
        val lightEdge = CoursePalette.topEdgeColor(isDark = false)
        assertTrue(lightEdge.alpha in 0.50f..0.80f)
    }

    @Test
    fun `color seeds wrap safely for negative and large values`() {
        val light = CoursePalette.lightColors
        assertEquals(light[0], CoursePalette.colorFor(0, isDark = false))
        assertEquals(light[7], CoursePalette.colorFor(7, isDark = false))
        assertEquals(light[0], CoursePalette.colorFor(8, isDark = false))
        assertEquals(light[7], CoursePalette.colorFor(-1, isDark = false))
        assertEquals(light[0], CoursePalette.colorFor(-8, isDark = false))
        assertEquals(CoursePalette.darkColors[3], CoursePalette.colorFor(3, isDark = true))
    }
}
