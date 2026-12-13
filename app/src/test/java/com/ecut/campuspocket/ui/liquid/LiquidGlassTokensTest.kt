package com.ecut.campuspocket.ui.liquid

import androidx.compose.animation.core.Spring
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 液态玻璃设计令牌的纯 JVM 单测。
 *
 * 这里锁死的是**渲染红线**而不是像素：任何人改 [LiquidGlassTokens.resolve] 时，
 * 只要破坏了「内容卡片不模糊 / 模态不折射 / 精简全关 / 只有浮层 HIGH 折射」中任意一条，
 * 测试就会立刻失败，避免为了「更好看」把整机 120Hz 滚动性能悄悄赔进去。
 */
class LiquidGlassTokensTest {

    private val allTiers = LiquidGlassTier.entries
    private val allQualities = LiquidGlassQuality.entries
    private val allThemes = listOf(false, true)

    /**
     * [androidx.compose.ui.graphics.Color] 的 sRGB 通道按 8 bit 量化，
     * `0.62f` 实际会读回 `158/255 ≈ 0.6196`。断言必须留 1/255 的容差，
     * 否则测的就不是设计令牌而是浮点打包细节。
     */
    private val alphaEpsilon = 1f / 255f

    // ===== 持久化解析 =====

    @Test
    fun `parses every known storage key`() {
        assertEquals(LiquidGlassQuality.HIGH, LiquidGlassQuality.fromStorageKey("high"))
        assertEquals(LiquidGlassQuality.BALANCED, LiquidGlassQuality.fromStorageKey("balanced"))
        assertEquals(LiquidGlassQuality.REDUCED, LiquidGlassQuality.fromStorageKey("reduced"))
    }

    @Test
    fun `parses storage keys case insensitively and tolerates surrounding blanks`() {
        assertEquals(LiquidGlassQuality.HIGH, LiquidGlassQuality.fromStorageKey("HIGH"))
        assertEquals(LiquidGlassQuality.BALANCED, LiquidGlassQuality.fromStorageKey(" Balanced "))
        assertEquals(LiquidGlassQuality.REDUCED, LiquidGlassQuality.fromStorageKey("REDUCED"))
        // 兼容按枚举名写入的历史数据。
        assertEquals(LiquidGlassQuality.BALANCED, LiquidGlassQuality.fromStorageKey("balanced"))
    }

    @Test
    fun `unknown blank or null keys fall back to balanced`() {
        // v3：默认画质改为 BALANCED，任何未知 / 空 / 损坏的落盘值都不得回退到实验性折射档。
        assertEquals(LiquidGlassQuality.BALANCED, LiquidGlassQuality.fromStorageKey(null))
        assertEquals(LiquidGlassQuality.BALANCED, LiquidGlassQuality.fromStorageKey(""))
        assertEquals(LiquidGlassQuality.BALANCED, LiquidGlassQuality.fromStorageKey("   "))
        assertEquals(LiquidGlassQuality.BALANCED, LiquidGlassQuality.fromStorageKey("ultra"))
        assertEquals(LiquidGlassQuality.BALANCED, LiquidGlassQuality.fromStorageKey("reduced?"))
    }

    @Test
    fun `balanced quality is the labelled default in the settings copy`() {
        // 设置页三档文案必须准确标明「均衡（默认）」；落盘键保持稳定，
        // 保证老用户已经写入的 "balanced" 不会因为改文案而失效。
        assertEquals("均衡（默认）", LiquidGlassQuality.BALANCED.displayName)
        assertEquals("balanced", LiquidGlassQuality.BALANCED.storageKey)
        assertEquals("强", LiquidGlassQuality.HIGH.displayName)
        assertEquals("精简", LiquidGlassQuality.REDUCED.displayName)
    }

    // ===== 弹簧常量 =====

    @Test
    fun `spring tokens keep the documented response`() {
        assertEquals(0.72f, LiquidSprings.press.dampingRatio, 0.0001f)
        assertEquals(620f, LiquidSprings.press.stiffness, 0.0001f)
        assertEquals(0.56f, LiquidSprings.release.dampingRatio, 0.0001f)
        assertEquals(460f, LiquidSprings.release.stiffness, 0.0001f)
        assertEquals(
            Spring.DampingRatioMediumBouncy,
            LiquidSprings.tabIndicator.dampingRatio,
            0.0001f
        )
        assertEquals(Spring.StiffnessMediumLow, LiquidSprings.tabIndicator.stiffness, 0.0001f)
    }

    // ===== 红线不变量：穷举 3 层 × 3 档 × 明暗 =====

    @Test
    fun `content cards never blur or refract in any combination`() {
        for (quality in allQualities) {
            for (dark in allThemes) {
                val spec = LiquidGlassTokens.resolve(
                    tier = LiquidGlassTier.CONTENT_CARD,
                    quality = quality,
                    isDark = dark
                )
                assertFalse(
                    "CONTENT_CARD must never blur (quality=$quality, dark=$dark)",
                    spec.enableRealtimeBlur
                )
                assertFalse(
                    "CONTENT_CARD must never refract (quality=$quality, dark=$dark)",
                    spec.enableRefraction
                )
                assertEquals(0.dp, spec.blurRadius)
                assertEquals(0f, spec.refractionStrength, 0f)
                assertEquals(0f, spec.edgeBandPx, 0f)
                assertEquals(0f, spec.noiseFactor, 0f)
            }
        }
    }

    @Test
    fun `modal sheets never refract but keep a thick blur when enabled`() {
        for (quality in allQualities) {
            for (dark in allThemes) {
                val spec = LiquidGlassTokens.resolve(
                    tier = LiquidGlassTier.MODAL_SHEET,
                    quality = quality,
                    isDark = dark
                )
                assertFalse(
                    "MODAL_SHEET must never refract (quality=$quality, dark=$dark)",
                    spec.enableRefraction
                )
                assertEquals(0f, spec.refractionStrength, 0f)
                assertEquals(0f, spec.edgeBandPx, 0f)
                if (quality == LiquidGlassQuality.REDUCED) {
                    assertFalse(spec.enableRealtimeBlur)
                    assertEquals(0.dp, spec.blurRadius)
                } else {
                    assertTrue(spec.enableRealtimeBlur)
                    assertEquals(26.dp, spec.blurRadius)
                }
            }
        }
    }

    @Test
    fun `reduced quality disables blur and refraction on every tier`() {
        for (tier in allTiers) {
            for (dark in allThemes) {
                val spec = LiquidGlassTokens.resolve(
                    tier = tier,
                    quality = LiquidGlassQuality.REDUCED,
                    isDark = dark
                )
                assertFalse(
                    "REDUCED must disable blur (tier=$tier, dark=$dark)",
                    spec.enableRealtimeBlur
                )
                assertFalse(
                    "REDUCED must disable refraction (tier=$tier, dark=$dark)",
                    spec.enableRefraction
                )
                assertEquals(0.dp, spec.blurRadius)
                assertEquals(0f, spec.refractionStrength, 0f)
                assertEquals(0f, spec.edgeBandPx, 0f)
                assertEquals(0f, spec.noiseFactor, 0f)
            }
        }
    }

    @Test
    fun `balanced keeps tier blur but always disables refraction`() {
        for (tier in allTiers) {
            for (dark in allThemes) {
                val spec = LiquidGlassTokens.resolve(
                    tier = tier,
                    quality = LiquidGlassQuality.BALANCED,
                    isDark = dark
                )
                assertFalse(spec.enableRefraction)
                assertEquals(0f, spec.refractionStrength, 0f)
                assertEquals(0f, spec.edgeBandPx, 0f)
                when (tier) {
                    LiquidGlassTier.FLOATING_CHROME -> {
                        assertTrue(spec.enableRealtimeBlur)
                        // v3：BALANCED 与 HIGH 同为 14dp 单层干净磨砂。
                        assertEquals(14.dp, spec.blurRadius)
                    }
                    LiquidGlassTier.CONTENT_CARD -> {
                        assertFalse(spec.enableRealtimeBlur)
                        assertEquals(0.dp, spec.blurRadius)
                    }
                    LiquidGlassTier.MODAL_SHEET -> {
                        assertTrue(spec.enableRealtimeBlur)
                        assertEquals(26.dp, spec.blurRadius)
                    }
                }
            }
        }
    }

    @Test
    fun `only floating chrome on high enables edge refraction`() {
        for (tier in allTiers) {
            for (quality in allQualities) {
                for (dark in allThemes) {
                    val spec = LiquidGlassTokens.resolve(tier, quality, dark)
                    val expected = tier == LiquidGlassTier.FLOATING_CHROME &&
                        quality == LiquidGlassQuality.HIGH
                    assertEquals(
                        "refraction gate wrong for tier=$tier quality=$quality dark=$dark",
                        expected,
                        spec.enableRefraction
                    )
                    if (expected) {
                        assertTrue(spec.enableRealtimeBlur)
                        // v3：HIGH 与 BALANCED 共用 14dp 单层磨砂，HIGH 才额外叠折射。
                        assertEquals(14.dp, spec.blurRadius)
                        // v3 窄带：10px 折射带 + 0.11 强度，贴边 1–2px 收边。
                        assertEquals(0.11f, spec.refractionStrength, 0.0001f)
                        assertEquals(10f, spec.edgeBandPx, 0.0001f)
                        // v3：噪点采样彻底关闭（锁 120Hz）。
                        assertEquals(0f, spec.noiseFactor, 0f)
                    } else {
                        assertEquals(0f, spec.refractionStrength, 0f)
                        assertEquals(0f, spec.edgeBandPx, 0f)
                    }
                }
            }
        }
    }

    // ===== 托底色可读性 =====

    @Test
    fun `floating chrome keeps a readable light backing in light theme`() {
        for (quality in allQualities) {
            val color = LiquidGlassTokens
                .resolve(LiquidGlassTier.FLOATING_CHROME, quality, isDark = false)
                .containerColor
            // v3：HIGH / BALANCED 实时模糊开启时托底刻意更透（0.34），REDUCED 0.90。
            assertTrue(
                "light floating alpha=${color.alpha} at quality=$quality",
                color.alpha >= 0.34f - alphaEpsilon && color.alpha <= 0.90f + alphaEpsilon
            )
            // 亮白托底：三通道都必须接近白色，不能是灰调。
            assertTrue("light red=${color.red}", color.red >= 0.90f)
            assertTrue("light green=${color.green}", color.green >= 0.90f)
            assertTrue("light blue=${color.blue}", color.blue >= 0.95f)
        }
    }

    @Test
    fun `floating chrome keeps a dark blue grey backing in dark theme`() {
        for (quality in allQualities) {
            val color = LiquidGlassTokens
                .resolve(LiquidGlassTier.FLOATING_CHROME, quality, isDark = true)
                .containerColor
            assertTrue(
                "dark floating alpha=${color.alpha} at quality=$quality",
                color.alpha >= 0.40f - alphaEpsilon && color.alpha <= 0.84f + alphaEpsilon
            )
            // 深灰蓝：整体压暗，且蓝色分量高于红色（不是中性灰）。
            assertTrue("dark red=${color.red}", color.red < 0.20f)
            assertTrue("dark green=${color.green}", color.green < 0.20f)
            assertTrue("dark blue=${color.blue}", color.blue < 0.25f)
            assertTrue("dark blue>=red", color.blue >= color.red)
        }
    }

    @Test
    fun `modal backing is more opaque than floating chrome`() {
        for (quality in allQualities) {
            for (dark in allThemes) {
                val floating = LiquidGlassTokens
                    .resolve(LiquidGlassTier.FLOATING_CHROME, quality, dark)
                val modal = LiquidGlassTokens
                    .resolve(LiquidGlassTier.MODAL_SHEET, quality, dark)
                assertTrue(
                    "modal alpha=${modal.containerColor.alpha} should exceed " +
                        "floating alpha=${floating.containerColor.alpha} " +
                        "(quality=$quality, dark=$dark)",
                    modal.containerColor.alpha > floating.containerColor.alpha
                )
            }
        }
    }

    @Test
    fun `non blurring tiers still paint a legible translucent glass gradient`() {
        for (quality in allQualities) {
            for (dark in allThemes) {
                val spec = LiquidGlassTokens.resolve(
                    LiquidGlassTier.CONTENT_CARD,
                    quality,
                    dark
                )
                // v3：内容卡片是「纵向渐变透光玻璃」，即使不模糊也要保证文字可读。
                // 浅色最低 0.50（REDUCED 0.62），深色最低 0.48（REDUCED 0.58）。
                val floor = if (dark) 0.48f else 0.50f
                assertTrue(
                    "card bottom alpha=${spec.fillBottomColor.alpha} at quality=$quality dark=$dark",
                    spec.fillBottomColor.alpha >= floor - alphaEpsilon
                )
                assertTrue(
                    "card top alpha=${spec.fillTopColor.alpha} at quality=$quality dark=$dark",
                    spec.fillTopColor.alpha >= spec.fillBottomColor.alpha - alphaEpsilon
                )
                // containerColor 是渐变底端的无渐变兜底，必须与底部色一致。
                assertEquals(
                    spec.fillBottomColor.alpha,
                    spec.containerColor.alpha,
                    alphaEpsilon
                )
            }
        }
    }

    // ===== v3 液态玻璃质感精修：单层 14dp 磨砂 + 120Hz =====

    @Test
    fun `v3 floating chrome pins one 14dp blur layer with a translucent backing`() {
        for (quality in listOf(LiquidGlassQuality.HIGH, LiquidGlassQuality.BALANCED)) {
            val light = LiquidGlassTokens.resolve(
                LiquidGlassTier.FLOATING_CHROME,
                quality,
                isDark = false
            )
            // v3：HIGH / BALANCED 都是 14dp 单层干净磨砂。
            assertEquals("blur at $quality", 14.dp, light.blurRadius)
            assertTrue(light.enableRealtimeBlur)
            // 噪点采样关闭（锁 120Hz）。
            assertEquals(0f, light.noiseFactor, 0f)
            // 浅色：White 0.34 托底（磨砂负责可读性，托底刻意做透）。
            assertEquals(0.34f, light.containerColor.alpha, alphaEpsilon)
            assertEquals(1f, light.containerColor.red, 0f)
            assertEquals(1f, light.containerColor.green, 0f)
            assertEquals(1f, light.containerColor.blue, 0f)

            val dark = LiquidGlassTokens.resolve(
                LiquidGlassTier.FLOATING_CHROME,
                quality,
                isDark = true
            )
            // 深色：#141820 0.40 托底。
            assertEquals(0.40f, dark.containerColor.alpha, alphaEpsilon)
            assertEquals(20f / 255f, dark.containerColor.red, alphaEpsilon)
            assertEquals(24f / 255f, dark.containerColor.green, alphaEpsilon)
            assertEquals(32f / 255f, dark.containerColor.blue, alphaEpsilon)
        }
        // BALANCED 绝不折射；只有 HIGH 才启用实验性 AGSL 折射。
        assertFalse(
            LiquidGlassTokens.resolve(
                LiquidGlassTier.FLOATING_CHROME,
                LiquidGlassQuality.BALANCED,
                isDark = false
            ).enableRefraction
        )
        assertTrue(
            LiquidGlassTokens.resolve(
                LiquidGlassTier.FLOATING_CHROME,
                LiquidGlassQuality.HIGH,
                isDark = false
            ).enableRefraction
        )
    }

    @Test
    fun `v3 reduced floating chrome thickens the backing as a fallback`() {
        val light = LiquidGlassTokens.resolve(
            LiquidGlassTier.FLOATING_CHROME,
            LiquidGlassQuality.REDUCED,
            isDark = false
        )
        assertEquals(0.90f, light.containerColor.alpha, alphaEpsilon)
        assertFalse(light.enableRealtimeBlur)
        assertEquals(0.dp, light.blurRadius)

        val dark = LiquidGlassTokens.resolve(
            LiquidGlassTier.FLOATING_CHROME,
            LiquidGlassQuality.REDUCED,
            isDark = true
        )
        assertEquals(0.84f, dark.containerColor.alpha, alphaEpsilon)
    }

    @Test
    fun `v3 content cards use a vertical translucent gradient across every quality`() {
        for (quality in allQualities) {
            val light = LiquidGlassTokens.resolve(
                LiquidGlassTier.CONTENT_CARD,
                quality,
                isDark = false
            )
            val dark = LiquidGlassTokens.resolve(
                LiquidGlassTier.CONTENT_CARD,
                quality,
                isDark = true
            )
            // 红线：不模糊 / 不折射 / 零噪点在所有档位成立。
            assertFalse(light.enableRealtimeBlur)
            assertFalse(light.enableRefraction)
            assertEquals(0.dp, light.blurRadius)
            assertEquals(0f, light.noiseFactor, 0f)

            // 浅色：顶部 White 0.68 → 底部 White 0.50（REDUCED 略微加厚兜底）。
            val lightTop = if (quality == LiquidGlassQuality.REDUCED) 0.78f else 0.68f
            val lightBottom = if (quality == LiquidGlassQuality.REDUCED) 0.62f else 0.50f
            assertEquals("light card top alpha at $quality", lightTop, light.fillTopColor.alpha, alphaEpsilon)
            assertEquals(
                "light card bottom alpha at $quality",
                lightBottom,
                light.fillBottomColor.alpha,
                alphaEpsilon
            )
            assertEquals(1f, light.fillTopColor.red, 0f)
            assertEquals(1f, light.fillTopColor.green, 0f)
            assertEquals(1f, light.fillTopColor.blue, 0f)

            // 深色：#1E2533 0.62 → #141923 0.48（REDUCED 略微加厚兜底）。
            val darkTop = if (quality == LiquidGlassQuality.REDUCED) 0.70f else 0.62f
            val darkBottom = if (quality == LiquidGlassQuality.REDUCED) 0.58f else 0.48f
            assertEquals("dark card top alpha at $quality", darkTop, dark.fillTopColor.alpha, 0.006f)
            assertEquals(
                "dark card bottom alpha at $quality",
                darkBottom,
                dark.fillBottomColor.alpha,
                0.006f
            )
            assertEquals(
                "dark card top red at $quality",
                30f / 255f,
                dark.fillTopColor.red,
                alphaEpsilon
            )
            assertEquals(
                "dark card bottom red at $quality",
                20f / 255f,
                dark.fillBottomColor.red,
                alphaEpsilon
            )
            assertEquals(
                "dark card bottom blue at $quality",
                35f / 255f,
                dark.fillBottomColor.blue,
                alphaEpsilon
            )
        }
    }

    @Test
    fun `v3 tier shadows keep content cards completely flat`() {
        assertEquals(12.dp, LiquidGlassTokens.shadowElevation(LiquidGlassTier.FLOATING_CHROME))
        // P5 红线：列表内容卡片零硬件投影，绝不能挂 Modifier.shadow。
        assertEquals(0.dp, LiquidGlassTokens.shadowElevation(LiquidGlassTier.CONTENT_CARD))
        assertEquals(16.dp, LiquidGlassTokens.shadowElevation(LiquidGlassTier.MODAL_SHEET))
        // 浅色柔和暗影：冷蓝黑低透明度；深色压暗：纯黑更重。
        for (dark in allThemes) {
            val ambient = LiquidGlassTokens.shadowAmbient(dark)
            val spot = LiquidGlassTokens.shadowSpot(dark)
            assertTrue("ambient alpha=${ambient.alpha}", ambient.alpha > 0f)
            assertTrue(
                "spot alpha=${spot.alpha} must be >= ambient",
                spot.alpha >= ambient.alpha
            )
        }
        assertTrue(
            LiquidGlassTokens.shadowSpot(isDark = true).alpha >
                LiquidGlassTokens.shadowSpot(isDark = false).alpha
        )
    }

    @Test
    fun `v3 floating chrome outline only exists in light theme`() {
        val light = LiquidGlassTokens.floatingChromeOutlineColor(isDark = false)
        assertEquals(0.08f, light.alpha, alphaEpsilon)
        assertEquals(15f / 255f, light.red, alphaEpsilon)
        assertEquals(23f / 255f, light.green, alphaEpsilon)
        assertEquals(42f / 255f, light.blue, alphaEpsilon)
        // 深色玻璃本身对比度足够，不再叠加灰边。
        assertEquals(Color.Transparent, LiquidGlassTokens.floatingChromeOutlineColor(isDark = true))
    }
}
