package com.ecut.campuspocket.ui.liquid

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v6 T2 单层链式液态玻璃效果计划的纯 JVM 回归测试。
 *
 * 判定点只有 [resolveLiquidBackdropEffectPlan]：任何改动只要破坏了
 * 「REDUCED / API < 31 完全跳过 drawBackdrop」「HIGH 才叠 lens」「lens 仅 API 33+ 生效」
 * 中的任意一条，这里都会立即失败——避免为了更强观感把 120Hz 与低端机稳定性赔进去。
 */
class LiquidBackdropChromeTest {

    private val api30 = 30
    private val api31 = 31
    private val api32 = 32
    private val api33 = 33
    private val api34 = 34

    @Test
    fun `high builds one chained effect with vibrancy blur and lens on api 33 plus`() {
        val plan = resolveLiquidBackdropEffectPlan(
            quality = LiquidGlassQuality.HIGH,
            sdkInt = api34,
            hasBackdrop = true
        )
        assertTrue(plan.drawsBackdrop)
        assertTrue(plan.appliesVibrancy)
        assertEquals(14f, plan.blurRadiusDp, 0.001f)
        assertTrue(plan.usesLens)
        // 参数与 docs 一致：14dp 折射高度 / 22dp 位移 / 带色散。
        assertEquals(14f, plan.lensRefractionHeightDp, 0.001f)
        assertEquals(22f, plan.lensRefractionAmountDp, 0.001f)
        assertTrue(plan.lensChromaticAberration)

        val api33Plan = resolveLiquidBackdropEffectPlan(
            quality = LiquidGlassQuality.HIGH,
            sdkInt = api33,
            hasBackdrop = true
        )
        assertTrue(api33Plan.usesLens)
    }

    @Test
    fun `high keeps blur but drops lens on api 31 and 32`() {
        for (sdk in listOf(api31, api32)) {
            val plan = resolveLiquidBackdropEffectPlan(
                quality = LiquidGlassQuality.HIGH,
                sdkInt = sdk,
                hasBackdrop = true
            )
            assertTrue("api=$sdk 应保留单层模糊", plan.drawsBackdrop)
            assertTrue(plan.appliesVibrancy)
            assertEquals(14f, plan.blurRadiusDp, 0.001f)
            // lens 依赖 AGSL RuntimeShader（API 33+），31/32 绝不允许。
            assertFalse("api=$sdk 不得启用 lens", plan.usesLens)
            assertEquals(0f, plan.lensRefractionHeightDp, 0f)
            assertEquals(0f, plan.lensRefractionAmountDp, 0f)
            assertFalse(plan.lensChromaticAberration)
        }
    }

    @Test
    fun `api below 31 skips drawBackdrop entirely on every quality`() {
        for (quality in LiquidGlassQuality.entries) {
            val plan = resolveLiquidBackdropEffectPlan(
                quality = quality,
                sdkInt = api30,
                hasBackdrop = true
            )
            assertEquals(
                "API 30 不支持 RenderEffect，必须走纯半透托底 (quality=$quality)",
                LiquidBackdropEffectPlan.None,
                plan
            )
        }
    }

    @Test
    fun `balanced never builds the lens chain on any api`() {
        for (sdk in listOf(api31, api32, api33, api34)) {
            val plan = resolveLiquidBackdropEffectPlan(
                quality = LiquidGlassQuality.BALANCED,
                sdkInt = sdk,
                hasBackdrop = true
            )
            assertTrue("api=$sdk 应保留单层模糊", plan.drawsBackdrop)
            assertTrue(plan.appliesVibrancy)
            assertEquals(14f, plan.blurRadiusDp, 0.001f)
            assertFalse("api=$sdk 均衡档绝不允许 lens", plan.usesLens)
        }
    }

    @Test
    fun `reduced never records the backdrop on any api`() {
        for (sdk in listOf(api30, api31, api32, api33, api34)) {
            val plan = resolveLiquidBackdropEffectPlan(
                quality = LiquidGlassQuality.REDUCED,
                sdkInt = sdk,
                hasBackdrop = true
            )
            assertFalse("api=$sdk 精简档不得挂 drawBackdrop", plan.drawsBackdrop)
            assertFalse(plan.appliesVibrancy)
            assertEquals(0f, plan.blurRadiusDp, 0f)
            assertFalse(plan.usesLens)
        }
    }

    @Test
    fun `missing backdrop source degrades to the translucent fallback`() {
        for (quality in LiquidGlassQuality.entries) {
            val plan = resolveLiquidBackdropEffectPlan(
                quality = quality,
                sdkInt = api34,
                hasBackdrop = false
            )
            assertEquals(
                "没有录制源时不得空转一层 effects (quality=$quality)",
                LiquidBackdropEffectPlan.None,
                plan
            )
        }
    }

    @Test
    fun `render effect support boundary matches android 12`() {
        assertFalse(supportsLiquidBackdropEffects(api30))
        assertTrue(supportsLiquidBackdropEffects(api31))
        assertTrue(supportsLiquidBackdropEffects(api33))
        assertTrue(supportsLiquidBackdropEffects(api34))
    }
}
