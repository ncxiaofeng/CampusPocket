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
    fun `card ids are unique and monotonic`() {
        val ids = List(64) { WeatherCardBoundsRegistry.nextCardId() }
        assertEquals(ids.size, ids.toSet().size)
        assertEquals(ids, ids.sorted())
    }
}
