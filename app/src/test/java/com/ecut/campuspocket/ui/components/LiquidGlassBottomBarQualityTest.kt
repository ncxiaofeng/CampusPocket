package com.ecut.campuspocket.ui.components

import com.ecut.campuspocket.ui.liquid.LiquidGlassQuality
import com.ecut.campuspocket.ui.liquid.resolveFloatingChromeOptics
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 双岛底栏三档画质降级的纯逻辑回归测试（v3 单层 Haze 契约）。
 *
 * 判定点只有 [resolveFloatingChromeOptics] 一处：任何人改动底栏渲染管线时，只要破坏了
 * 「单层 Haze 磨砂 / BALANCED 永不折射 / REDUCED 全关 / HIGH 仅 API 33+ 折射」中的任意一条，
 * 这里都会立刻失败。
 *
 * v3 起底栏不再有 `liquidGlassBackdropSource` 全屏离屏录制，也没有底栏私有的第二层
 * `RenderEffect` 管线：`hasHazeSource` 指的就是根布局唯一的 `hazeSource`。
 */
class LiquidGlassBottomBarQualityTest {

    private val api30 = 30
    private val api31 = 31
    private val api32 = 32
    private val api33 = 33
    private val api34 = 34

    @Test
    fun `high keeps one haze blur layer and adds refraction only on api 33 plus`() {
        val p33 = resolveFloatingChromeOptics(LiquidGlassQuality.HIGH, api33, hasHazeSource = true)
        assertTrue(p33.samplesBackdrop)
        assertTrue(p33.realtimeBlur)
        assertTrue(p33.refraction)
        assertFalse(p33.tokensBacking)

        val p32 = resolveFloatingChromeOptics(LiquidGlassQuality.HIGH, api32, hasHazeSource = true)
        assertTrue(p32.samplesBackdrop)
        assertTrue(p32.realtimeBlur)
        assertFalse("API 32 不支持 AGSL 折射", p32.refraction)
        assertFalse(p32.tokensBacking)

        val p31 = resolveFloatingChromeOptics(LiquidGlassQuality.HIGH, api31, hasHazeSource = true)
        assertTrue(p31.samplesBackdrop)
        assertTrue(p31.realtimeBlur)
        assertFalse(p31.refraction)
    }

    @Test
    fun `high falls back to translucent tokens glass below api 31`() {
        val plan = resolveFloatingChromeOptics(LiquidGlassQuality.HIGH, api30, hasHazeSource = true)
        assertFalse(plan.samplesBackdrop)
        assertFalse(plan.realtimeBlur)
        assertFalse(plan.refraction)
        assertTrue(plan.tokensBacking)
    }

    @Test
    fun `balanced keeps blur but never builds the refraction chain on any api`() {
        for (sdk in listOf(api31, api32, api33, api34)) {
            val plan = resolveFloatingChromeOptics(
                LiquidGlassQuality.BALANCED,
                sdk,
                hasHazeSource = true
            )
            assertTrue("api=$sdk 应保留单层 Haze 磨砂", plan.samplesBackdrop)
            assertTrue("api=$sdk 应保留单层 Haze 磨砂", plan.realtimeBlur)
            assertFalse("api=$sdk 绝不允许 AGSL 第二层折射", plan.refraction)
            assertFalse(plan.tokensBacking)
        }
        // API < 31 无模糊能力：回退纯半透玻璃。
        val fallback = resolveFloatingChromeOptics(
            LiquidGlassQuality.BALANCED,
            api30,
            hasHazeSource = true
        )
        assertFalse(fallback.samplesBackdrop)
        assertTrue(fallback.tokensBacking)
    }

    @Test
    fun `reduced disables sampling blur and refraction on every api`() {
        for (sdk in listOf(api30, api31, api32, api33, api34)) {
            val plan = resolveFloatingChromeOptics(
                LiquidGlassQuality.REDUCED,
                sdk,
                hasHazeSource = true
            )
            assertFalse("api=$sdk 不得采样 hazeSource", plan.samplesBackdrop)
            assertFalse("api=$sdk 不得实时模糊", plan.realtimeBlur)
            assertFalse("api=$sdk 不得折射", plan.refraction)
            assertTrue("api=$sdk 必须使用 tokens 半透托底", plan.tokensBacking)
        }
    }

    @Test
    fun `missing haze source never leaves a blur effect spinning`() {
        for (quality in LiquidGlassQuality.entries) {
            val plan = resolveFloatingChromeOptics(quality, api33, hasHazeSource = false)
            assertFalse(plan.samplesBackdrop)
            assertFalse(plan.realtimeBlur)
            assertFalse(plan.refraction)
            assertTrue(plan.tokensBacking)
        }
    }
}
