package com.ecut.campuspocket.ui.components

import androidx.compose.ui.geometry.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 卡片碰撞注册表纯 JVM 单测。
 *
 * 该注册表是整个「天气 × 卡片」物理交互层的数据源，且它是真机 120Hz 不掉帧的前提：
 * 内部必须是普通 [java.util.concurrent.ConcurrentHashMap]（而非 `mutableStateMapOf`），
 * 增删改都不能经过 Compose 快照系统，否则滚动期间每帧都会触发重组。
 */
class WeatherCardBoundsRegistryTest {

    private fun rect(l: Float, t: Float, r: Float, b: Float) = Rect(l, t, r, b)

    @Test
    fun `registers and removes card bounds by stable id`() {
        val registry = WeatherCardBoundsRegistry()
        assertEquals(0, registry.size())
        assertEquals(0, registry.cards().size)

        registry.update(1, rect(0f, 100f, 400f, 300f))
        registry.update(2, rect(0f, 320f, 400f, 520f))
        assertEquals(2, registry.size())
        assertEquals(2, registry.cards().size)

        // 同一 ID 重复上报只覆盖，不新增。
        registry.update(1, rect(0f, 90f, 400f, 290f))
        assertEquals(2, registry.size())
        assertEquals(90f, registry.cards().first { it.top == 90f }.top, 0.01f)

        // remove 后快照同步收缩
        registry.remove(1)
        assertEquals(1, registry.size())
        assertEquals(1, registry.cards().size)

        // 移除不存在的 ID 是安全的幂等操作
        registry.remove(999)
        assertEquals(1, registry.size())
    }

    @Test
    fun `ignores degenerate rects so overlay never divides by zero`() {
        val registry = WeatherCardBoundsRegistry()
        registry.update(1, rect(0f, 0f, 0f, 0f))
        registry.update(2, rect(0f, 0f, 100f, 0f))
        registry.update(3, rect(0f, 0f, 0f, 100f))
        assertEquals(0, registry.size())

        registry.update(4, rect(10f, 20f, 110f, 220f))
        assertEquals(1, registry.size())
    }

    @Test
    fun `filters out cards scrolled outside the viewport`() {
        val registry = WeatherCardBoundsRegistry()
        registry.update(1, rect(0f, -300f, 400f, -100f))   // 已滚出顶部
        registry.update(2, rect(0f, 100f, 400f, 300f))     // 可见
        registry.update(3, rect(0f, 2100f, 400f, 2400f))   // 已滚出底部
        registry.update(4, rect(-600f, 400f, -200f, 600f)) // 水平完全在视口外
        registry.update(5, rect(0f, 500f, 400f, 700f))     // 可见

        val viewport = rect(0f, 0f, 400f, 2000f)
        val visible = registry.visibleCards(viewport)
        assertEquals(2, visible.size)
        assertTrue(visible.any { it.top == 100f })
        assertTrue(visible.any { it.top == 500f })
        assertFalse(visible.any { it.top == -300f })
        assertFalse(visible.any { it.top == 2100f })
        assertFalse(visible.any { any -> any.top == 400f })
    }

    @Test
    fun `honours the visible card limit and zero limit`() {
        val registry = WeatherCardBoundsRegistry()
        repeat(10) { index ->
            val top = index * 200f
            registry.update(index + 1, rect(0f, top, 400f, top + 180f))
        }
        val viewport = rect(0f, 0f, 400f, 2000f)
        assertEquals(3, registry.visibleCards(viewport, limit = 3).size)
        assertEquals(0, registry.visibleCards(viewport, limit = 0).size)
        // 放大限制后可取回全部可见卡片
        assertEquals(10, registry.visibleCards(viewport, limit = 16).size)
    }

    @Test
    fun `visibleCards is ordered from top to bottom so rain hits the topmost card first`() {
        val registry = WeatherCardBoundsRegistry()
        // 故意按乱序注册（模拟 ConcurrentHashMap 不保证的遍历顺序 / 组合树重建顺序）。
        registry.update(3, rect(0f, 900f, 400f, 1100f))
        registry.update(1, rect(0f, 300f, 400f, 500f))
        registry.update(4, rect(0f, -150f, 400f, 60f)) // 部分露出：仍在视口内且最靠上
        registry.update(2, rect(0f, 520f, 400f, 720f))

        val viewport = rect(0f, 0f, 400f, 2000f)
        val visible = registry.visibleCards(viewport, limit = 16)

        assertEquals(4, visible.size)
        // 严格按 top 升序：碰撞检测取首个命中卡片，因此最顶部的卡片必须排在最前。
        assertEquals(visible.map { it.top }.sorted(), visible.map { it.top })
        assertEquals(-150f, visible.first().top, 0.001f)
        assertEquals(900f, visible.last().top, 0.001f)
    }

    @Test
    fun `visibleCards truncates after sorting so the limit keeps the topmost cards`() {
        val registry = WeatherCardBoundsRegistry()
        // 注册顺序与 top 顺序完全相反：若先截断再排序，会保留屏幕下方的卡片。
        registry.update(1, rect(0f, 820f, 400f, 1000f))
        registry.update(2, rect(0f, 560f, 400f, 740f))
        registry.update(3, rect(0f, 300f, 400f, 480f))
        registry.update(4, rect(0f, 40f, 400f, 220f))

        val viewport = rect(0f, 0f, 400f, 2000f)
        val limited = registry.visibleCards(viewport, limit = 2)

        assertEquals(2, limited.size)
        assertEquals(40f, limited[0].top, 0.001f)
        assertEquals(300f, limited[1].top, 0.001f)
    }

    @Test
    fun `card ids are unique and monotonic`() {
        val ids = List(64) { WeatherCardBoundsRegistry.nextCardId() }
        assertEquals(ids.size, ids.toSet().size)
        assertEquals(ids, ids.sorted())
    }

    // -----------------------------------------------------------------------
    // 26dp 圆角弧面高度：雨丝截断 / 水珠起跳点 / 撞击微闪的统一几何来源
    // -----------------------------------------------------------------------

    @Test
    fun `cardTopSurfaceY is flat across the straight middle edge`() {
        val card = rect(0f, 100f, 400f, 300f)
        val r = 26f * 3f // 26dp @ 3x 密度
        // 中段（含两端圆弧切点）必须严格等于 card.top，不能有任何偏差。
        assertEquals(100f, cardTopSurfaceY(card, 0f + r, r), 0.001f)
        assertEquals(100f, cardTopSurfaceY(card, 200f, r), 0.001f)
        assertEquals(100f, cardTopSurfaceY(card, 400f - r, r), 0.001f)
    }

    @Test
    fun `cardTopSurfaceY follows the left and right corner arcs`() {
        val card = rect(0f, 100f, 400f, 300f)
        val r = 78f
        // 左圆弧最左端点：正好是圆心的水平位置 → 高度 top + r。
        assertEquals(100f + r, cardTopSurfaceY(card, 0f, r), 0.001f)
        // 右圆弧最右端点同理。
        assertEquals(100f + r, cardTopSurfaceY(card, 400f, r), 0.001f)

        // 弧上任意一点必须落在 [top, top + r] 内，且左右对称。
        for (step in 0..10) {
            val inset = r * step / 10f
            val leftY = cardTopSurfaceY(card, inset, r)
            val rightY = cardTopSurfaceY(card, 400f - inset, r)
            assertTrue("left y=$leftY out of arc", leftY >= 100f && leftY <= 100f + r)
            assertEquals(leftY, rightY, 0.001f)
        }

        // 45° 处：dx = r * cos45 → y = top + r - r * sin45。
        val dx45 = r * 0.70710678f
        val expected = 100f + r - r * 0.70710678f
        assertEquals(expected, cardTopSurfaceY(card, r - dx45, r), 0.01f)
    }

    @Test
    fun `cardTopSurfaceY degrades safely on tiny cards`() {
        // 圆角半径收敛到不超过宽高一半：1x1 卡片不会产生 NaN / 越界。
        val tiny = rect(10f, 20f, 11f, 21f)
        val y = cardTopSurfaceY(tiny, 10.5f, 78f)
        assertTrue("y=$y must be finite", y.isFinite())
        assertTrue("y=$y must not exceed top + halfHeight", y <= 20.5f + 0.001f)
        // 半径为 0（或负）时退化为平直顶边。
        assertEquals(20f, cardTopSurfaceY(tiny, 10.5f, 0f), 0.001f)
        assertEquals(20f, cardTopSurfaceY(tiny, 10.5f, -5f), 0.001f)
    }
}
