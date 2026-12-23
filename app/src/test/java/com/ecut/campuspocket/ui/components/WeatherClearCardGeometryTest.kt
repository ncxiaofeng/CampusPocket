package com.ecut.campuspocket.ui.components

import androidx.compose.ui.geometry.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 晴 / 晴夜卡片交互「无越界细线」回归：
 * - 纯几何：26dp 圆角弧面外接矩形与弧上采样点严格落在卡片轮廓内；
 * - 源码形态：晴夜分支与积雪高光都只在 `clipPath(RoundRect(card, 26dp))` 内绘制，
 *   不存在旧版那种对 `card.top + 1.4dp` 的裸 `drawLine`。
 */
class WeatherClearCardGeometryTest {

    private val card = Rect(40f, 200f, 440f, 480f)
    private val radius = 26f * 3f // 26dp @ 3x
    private val eps = 0.01f

    @Test
    fun `corner arc bounds stay inside the rounded card for every corner and inset`() {
        for (corner in CardCorner.entries) {
            for (inset in listOf(0f, 2.4f * 3f, 5.2f * 3f, radius)) {
                val bounds = cardCornerArcBounds(card, radius, corner, inset)
                assertTrue("$corner/$inset left", bounds.left >= card.left - eps)
                assertTrue("$corner/$inset top", bounds.top >= card.top - eps)
                assertTrue("$corner/$inset right", bounds.right <= card.right + eps)
                assertTrue("$corner/$inset bottom", bounds.bottom <= card.bottom + eps)
            }
        }
        // 退化小卡片：半径收敛到宽高一半，不产生 NaN / 越界。
        val tiny = Rect(10f, 20f, 11f, 21f)
        val tinyArc = cardCornerArcBounds(tiny, 78f, CardCorner.TOP_LEFT)
        assertTrue(tinyArc.width.isFinite() && tinyArc.height.isFinite())
        assertTrue(tinyArc.left >= tiny.left - eps && tinyArc.right <= tiny.right + eps)
    }

    @Test
    fun `arc sample points and stroke centers never escape the corner silhouette`() {
        val topLeft = listOf(180f, 198f, 210f, 225f, 240f, 255f, 268f)
        val topRight = listOf(272f, 285f, 300f, 315f, 330f, 345f, 360f)
        for (angle in topLeft) {
            val p = cardCornerArcPoint(card, radius, CardCorner.TOP_LEFT, angle)
            assertTrue(
                "top-left $angle° point=$p",
                isPointInsideRoundedCard(card, radius, p.x, p.y, slopPx = 0.05f)
            )
            val inset = cardCornerArcPoint(card, radius, CardCorner.TOP_LEFT, angle, insetPx = 2.4f * 3f)
            assertTrue(
                "top-left inset $angle° point=$inset",
                isPointInsideRoundedCard(card, radius, inset.x, inset.y)
            )
        }
        for (angle in topRight) {
            val p = cardCornerArcPoint(card, radius, CardCorner.TOP_RIGHT, angle)
            assertTrue(
                "top-right $angle° point=$p",
                isPointInsideRoundedCard(card, radius, p.x, p.y, slopPx = 0.05f)
            )
        }
        // 轮廓外 / 左上圆角直角的空气点必须判为越界（旧版裸横线起笔于 card.left + 2dp 上方）。
        assertFalse(isPointInsideRoundedCard(card, radius, card.left + 2f * 3f, card.top + 1.4f * 3f))
        assertFalse(isPointInsideRoundedCard(card, radius, card.left + 1f, card.top + 1f))
        assertFalse(isPointInsideRoundedCard(card, radius, card.right - 1f, card.bottom - 1f, slopPx = 0.5f))
    }

    @Test
    fun `clear night branch draws only clipped glass optics without bare top edge lines`() {
        val source = sourceOf("java/com/ecut/campuspocket/ui/components/WeatherCardInteraction.kt")
        assertFalse(
            "旧版晴夜裸横线不得回归",
            source.contains("start = Offset(card.left + 2f * density, card.top + 1.4f * density)")
        )
        val clear = functionBody(source, "private fun DrawScope.drawClearCardInteraction(")
        assertFalse("晴/晴夜卡片分支不得有裸 drawLine", clear.contains("drawLine("))
        assertTrue(clear.contains("drawSunLiquidGlassRefraction("))
        assertTrue(clear.contains("drawMoonLiquidGlassRefraction("))

        val moon = functionBody(source, "private fun DrawScope.drawMoonLiquidGlassRefraction(")
        assertTrue("晴夜光晕必须裁剪在圆角卡片内", moon.contains("clipPath(cardPath)"))
        assertTrue(moon.contains("RoundRect(rect = card"))
        assertFalse("晴夜光晕不得画平直顶边线", moon.contains("drawLine("))

        val sun = functionBody(source, "private fun DrawScope.drawSunLiquidGlassRefraction(")
        assertTrue(sun.contains("clipPath(cardPath)"))
        assertTrue(sun.contains("RoundRect(rect = card"))
        assertFalse(sun.contains("drawLine("))

        val snowRim = functionBody(source, "private fun DrawScope.drawSnowRim(")
        assertTrue("雪天顶边高光必须裁剪在圆角卡片内", snowRim.contains("clipPath(cardPath)"))
    }

    @Test
    fun `glass components contain no top edge line drawing`() {
        val glass = sourceOf("java/com/ecut/campuspocket/ui/components/Glass.kt")
        assertFalse("Glass.kt 不得画顶边细线", glass.contains("drawLine("))
        val liquid = sourceOf("java/com/ecut/campuspocket/ui/liquid/LiquidGlassSurface.kt")
        assertFalse("LiquidGlassSurface.kt 不得画顶边细线", liquid.contains("drawLine("))
        assertTrue("玻璃容器内容必须被圆角裁剪", liquid.contains(".clip(shape)"))
    }

    private fun sourceOf(relativeToMain: String): String {
        var dir: File? = File(System.getProperty("user.dir") ?: ".").absoluteFile
        repeat(8) {
            val current = dir ?: return@repeat
            for (prefix in listOf("src/main/", "app/src/main/")) {
                val file = File(current, prefix + relativeToMain)
                if (file.isFile) return file.readText(Charsets.UTF_8)
            }
            dir = current.parentFile
        }
        error("找不到主源文件 $relativeToMain（user.dir=${System.getProperty("user.dir")}）")
    }

    private fun functionBody(source: String, signature: String): String {
        val start = source.indexOf(signature)
        assertTrue("找不到函数签名 $signature", start >= 0)
        val braceStart = source.indexOf('{', start)
        assertTrue("函数缺少函数体 $signature", braceStart > start)
        var depth = 0
        for (i in braceStart until source.length) {
            when (source[i]) {
                '{' -> depth += 1
                '}' -> {
                    depth -= 1
                    if (depth == 0) return source.substring(braceStart, i + 1)
                }
            }
        }
        error("函数体未闭合 $signature")
    }
}
