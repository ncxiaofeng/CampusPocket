package com.ecut.campuspocket.ui.liquid

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeState

/**
 * 液态玻璃的三档「层级」。
 *
 * 层级决定**光学职责**，而不是尺寸：浮层 chrome（底栏 / 悬浮胶囊）可以吃实时模糊与边缘折射；
 * 内容卡片必须永远保持锐利、可读；模态面板牺牲折射换取更厚的托底。
 */
enum class LiquidGlassTier {
    /** 悬浮 chrome：底栏玻璃岛、悬浮胶囊、顶部玻璃横幅。 */
    FLOATING_CHROME,

    /** 内容卡片：任何档位下都不做实时模糊与折射，保证滚动时文字锐利、不丢帧。 */
    CONTENT_CARD,

    /** 模态面板：允许更厚的模糊托底，但永不折射（大块文字不能被拉弯）。 */
    MODAL_SHEET
}

/**
 * 液态玻璃画质档位（持久化在 `AppPreferences.liquidGlassQuality`）。
 *
 * - [HIGH]：实验性档位，单层实时模糊 + 边缘折射；只有 Android 13+ 才真正开启折射；
 * - [BALANCED]：**v3 默认档位**，单层 `14.dp` 实时磨砂模糊、严格关闭 AGSL 第二层折射；
 * - [REDUCED]：模糊与折射全部关闭，只剩高不透明托底 + 高光描边。
 *
 * [storageKey] 是写进 SharedPreferences 的稳定字符串，**不要**用 [name] 落盘：
 * 将来枚举重命名不会让老用户的设置失效。
 */
enum class LiquidGlassQuality(
    val storageKey: String,
    val displayName: String,
    val description: String
) {
    HIGH(
        storageKey = "high",
        displayName = "强",
        description = "实时模糊 + 边缘折射，最接近液态玻璃；仅 Android 13+ 全开"
    ),
    BALANCED(
        storageKey = "balanced",
        displayName = "均衡（默认）",
        description = "保留实时模糊，关闭边缘折射，中端机更稳"
    ),
    REDUCED(
        storageKey = "reduced",
        displayName = "精简",
        description = "关闭模糊与折射，仅保留半透明托底与高光描边"
    );

    companion object {
        /**
         * 安全解析落盘字符串：未知值 / 空值 / `null` 一律回退 [BALANCED]（v3 默认档位）。
         *
         * v3 起「均衡」是默认画质：单层 Haze 真实磨砂模糊 + 严格关闭 AGSL 第二层折射，
         * 在亮色卡片 / 文字上既保证可读性也锁死 120Hz。只有用户显式选择「强」才进入实验性折射。
         *
         * 解析同时接受 [storageKey]（如 `"high"`）与枚举名（如 `"HIGH"`），大小写不敏感，
         * 兼容将来手工写入 / 迁移的旧数据。
         */
        fun fromStorageKey(raw: String?): LiquidGlassQuality {
            val key = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return BALANCED
            return entries.firstOrNull {
                it.storageKey.equals(key, ignoreCase = true) ||
                    it.name.equals(key, ignoreCase = true)
            } ?: BALANCED
        }
    }
}

/**
 * 液态玻璃交互动画曲线（纯常量，不依赖主题，便于单元测试直接断言）。
 */
object LiquidSprings {
    /** 按下：响应快、回弹克制。 */
    val press: SpringSpec<Float> = spring(
        dampingRatio = 0.72f,
        stiffness = 620f
    )

    /** 松手 / 取消：比按下更软，形成「按下去弹回来」的液态感。 */
    val release: SpringSpec<Float> = spring(
        dampingRatio = 0.56f,
        stiffness = 460f
    )

    /** Tab 指示器滑动：Material 官方中低刚度 + 中弹跳。 */
    val tabIndicator: SpringSpec<Float> = spring(
        dampingRatio = Spring.DampingRatioMediumBouncy,
        stiffness = Spring.StiffnessMediumLow
    )
}

/**
 * 某一层级 + 画质档位 + 明暗主题解析出的完整光学参数。
 *
 * 所有字段都是渲染侧直接可用的最终值（几何量已按 `edgeBandPx` 的像素口径给出），
 * 避免渲染层再按 dp / 屏幕密度二次推导造成不同 dpi 下观感漂移。
 *
 * @property blurRadius 实时模糊半径；未开启实时模糊时恒为 [0.dp]。
 * @property enableRealtimeBlur 是否允许调用 Haze 实时模糊。
 * @property enableRefraction 是否允许 AGSL 边缘折射（仅 Android 13+ 且仅浮层 HIGH）。
 * @property refractionStrength 折射位移强度（0..1），关闭折射时为 0。
 * @property edgeBandPx 折射边缘带宽度（px），关闭折射时为 0。
 * @property containerColor 玻璃体托底色（已含 alpha），保证文字可读性。
 * @property fillTopColor 玻璃体纵向填充的顶部色（内容卡片为透光渐变上端）。
 * @property fillBottomColor 玻璃体纵向填充的底部色（内容卡片为透光渐变下端）。
 * @property borderTopLeftColor 左上迎光面对角高光描边色。
 * @property borderBottomRightColor 右下背光面折射描边色。
 * @property noiseFactor Haze 噪点系数；v3 恒为 0（关闭噪点采样提速）。
 */
@Immutable
data class LiquidGlassSpec(
    val blurRadius: Dp,
    val enableRealtimeBlur: Boolean,
    val enableRefraction: Boolean,
    val refractionStrength: Float,
    val edgeBandPx: Float,
    val containerColor: Color,
    val fillTopColor: Color,
    val fillBottomColor: Color,
    val borderTopLeftColor: Color,
    val borderBottomRightColor: Color,
    val noiseFactor: Float
)

/**
 * 单个玻璃面板在「画质档位 × 系统 API × 是否有 Haze 源」下的光学管线计划。
 *
 * v3 只有**一层**真实磨砂模糊：Haze 直接采样根布局的 `hazeSource`，
 * 不再有任何 `liquidGlassBackdropSource` 全屏离屏录制。
 *
 * - `samplesBackdrop`：是否有可用的 Haze 采样（有源 + API 31+ + 档位允许模糊）；
 * - `realtimeBlur`：是否真的会执行实时模糊；
 * - `refraction`：是否执行 AGSL 折射（仅 HIGH + API 33+ + 有采样）；
 * - `tokensBacking`：无需采样时是否回退到 tokens 半透明托底。
 */
@Immutable
data class LiquidGlassOpticsPlan(
    val samplesBackdrop: Boolean,
    val realtimeBlur: Boolean,
    val refraction: Boolean,
    val tokensBacking: Boolean
)

/**
 * 解析浮层（[LiquidGlassTier.FLOATING_CHROME]）的光学管线计划。
 *
 * 纯函数，`sdkInt` 显式传入，便于 JVM 单测穷举 30 / 31 / 33 三条降级边界与三档画质。
 *
 * v6 T2：参数名 `hasHazeSource` 为兼容既有单测保留，语义已升级为
 * 「是否有可用的离屏背景源」——现在指根布局唯一的 `LayerBackdrop`（`LocalLiquidBackdrop`）。
 * 渲染层据此决定是否挂 `Modifier.drawBackdrop`；`REDUCED` / API < 31 / 无源一律走纯半透托底。
 */
fun resolveFloatingChromeOptics(
    quality: LiquidGlassQuality,
    sdkInt: Int,
    hasHazeSource: Boolean
): LiquidGlassOpticsPlan {
    val spec = LiquidGlassTokens.resolve(
        tier = LiquidGlassTier.FLOATING_CHROME,
        quality = quality,
        isDark = false
    )
    val apiSupportsBlur = sdkInt >= 31
    val samplesBackdrop = hasHazeSource && apiSupportsBlur && spec.enableRealtimeBlur
    return LiquidGlassOpticsPlan(
        samplesBackdrop = samplesBackdrop,
        realtimeBlur = samplesBackdrop && spec.blurRadius > 0.dp,
        // 红线：只有「有采样 + 浮层 HIGH + API 33+」才允许 AGSL 第二层 RenderEffect。
        refraction = samplesBackdrop &&
            spec.enableRefraction &&
            sdkInt >= 33,
        tokensBacking = !samplesBackdrop
    )
}

/**
 * 液态玻璃参数的唯一真源。
 *
 * ## 红线不变量（任何调用方都不得绕过 [resolve] 自行拼参数）
 *
 * 1. [LiquidGlassTier.CONTENT_CARD] 在任何画质档位下：无实时模糊、无折射、`blurRadius = 0.dp`、
 *    无外投影（`shadowElevation = 0.dp`），只画纵向透光渐变 + 唯一一圈 1dp 对角描边；
 * 2. [LiquidGlassTier.MODAL_SHEET] 在任何档位下：无折射；允许模糊时 `blurRadius = 26.dp`，
 *    且托底色明显更不透明（亮底 / 暗化），保证面板里的大段文字可读；
 * 3. [LiquidGlassQuality.REDUCED] 在所有层级：实时模糊与折射全部关闭；
 * 4. [LiquidGlassQuality.BALANCED] 所有层级关闭折射，浮层与 HIGH 同为 `14.dp` 单层磨砂模糊；
 * 5. 边缘折射只可能在 [LiquidGlassTier.FLOATING_CHROME] + [LiquidGlassQuality.HIGH] 同时成立时开启，
 *    此时 `blurRadius = 14.dp`、`refractionStrength = 0.11f`、`edgeBandPx = 10f`；
 * 6. `noiseFactor` 恒为 `0f`：v3 关闭噪点采样，把 Haze 每帧成本压到最低。
 */
object LiquidGlassTokens {

    /** 浮层实时模糊半径：v3 单层干净磨砂（HIGH / BALANCED 同口径）。 */
    private val FloatingBlurRadius = 14.dp

    /** 模态面板的实时模糊半径：更厚，把背后的页面内容压成柔和的色块。 */
    private val ModalBlurRadius = 26.dp

    /** 折射边缘带宽度（px）：贴边 1–2px 内收边，内部完全不位移。 */
    private const val RefractionEdgeBandPx = 10f

    /** 折射强度：只弯边缘、不位移中心，保持文字锐利。 */
    private const val RefractionStrength = 0.11f

    /**
     * 解析指定层级 / 画质 / 明暗组合下的光学参数。
     *
     * 纯函数，无 Compose 组合依赖：可以在 JVM 单测里穷举三档 × 三层 × 明暗全部组合。
     */
    fun resolve(
        tier: LiquidGlassTier,
        quality: LiquidGlassQuality,
        isDark: Boolean
    ): LiquidGlassSpec {
        val blurRadius = when (quality) {
            LiquidGlassQuality.REDUCED -> 0.dp
            LiquidGlassQuality.HIGH, LiquidGlassQuality.BALANCED -> when (tier) {
                // v3：HIGH 与 BALANCED 都是 14dp 单层磨砂；只有 HIGH 才额外叠 AGSL 折射。
                LiquidGlassTier.FLOATING_CHROME -> FloatingBlurRadius
                LiquidGlassTier.CONTENT_CARD -> 0.dp
                LiquidGlassTier.MODAL_SHEET -> ModalBlurRadius
            }
        }
        // 红线：内容卡片永远无实时模糊；REDUCED 永远无实时模糊。
        val enableRealtimeBlur = quality != LiquidGlassQuality.REDUCED &&
            tier != LiquidGlassTier.CONTENT_CARD &&
            blurRadius > 0.dp
        // 红线：只有「浮层 + HIGH」才允许边缘折射，且 REDUCED / BALANCED 全关。
        val enableRefraction = tier == LiquidGlassTier.FLOATING_CHROME &&
            quality == LiquidGlassQuality.HIGH
        val fillTop = resolveFillTopColor(tier, quality, isDark)
        val fillBottom = resolveFillBottomColor(tier, quality, isDark)

        return LiquidGlassSpec(
            blurRadius = blurRadius,
            enableRealtimeBlur = enableRealtimeBlur,
            enableRefraction = enableRefraction,
            refractionStrength = if (enableRefraction) RefractionStrength else 0f,
            edgeBandPx = if (enableRefraction) RefractionEdgeBandPx else 0f,
            containerColor = fillBottom,
            fillTopColor = fillTop,
            fillBottomColor = fillBottom,
            borderTopLeftColor = resolveBorderTopLeftColor(tier, quality, isDark),
            borderBottomRightColor = resolveBorderBottomRightColor(tier, quality, isDark),
            // v3：关闭噪点采样，Haze 每帧只做一次干净的模糊采样。
            noiseFactor = 0f
        )
    }

    /**
     * 各层级默认的外投影 elevation（`clip = false`，不裁切投影）。
     *
     * v3 的「虚实分工」：
     * - [LiquidGlassTier.FLOATING_CHROME]：`12.dp`，玻璃岛明显浮在滚动内容之上；
     * - [LiquidGlassTier.CONTENT_CARD]：`0.dp`，**严禁**列表卡片挂硬件投影（P5 稳帧红线）；
     * - [LiquidGlassTier.MODAL_SHEET]：`16.dp`，模态面板压住整页。
     */
    fun shadowElevation(tier: LiquidGlassTier): Dp = when (tier) {
        LiquidGlassTier.FLOATING_CHROME -> 12.dp
        LiquidGlassTier.CONTENT_CARD -> 0.dp
        LiquidGlassTier.MODAL_SHEET -> 16.dp
    }

    /** 浅色环境下的柔和暗影：冷蓝黑低透明度，不会在玻璃下透出脏灰块。 */
    fun shadowAmbient(isDark: Boolean): Color = if (isDark) {
        Color.Black.copy(alpha = 0.36f)
    } else {
        Color(0xFF0F172A).copy(alpha = 0.10f)
    }

    /** 环境主投影色，比 [shadowAmbient] 略重，负责「贴着地面」的那层实影。 */
    fun shadowSpot(isDark: Boolean): Color = if (isDark) {
        Color.Black.copy(alpha = 0.44f)
    } else {
        Color(0xFF0F172A).copy(alpha = 0.16f)
    }

    /**
     * 浮层的定界外轮廓：浅色在亮色卡片上会「隐身」，因此先描一圈 0.75dp 冷灰轮廓。
     *
     * 深色模式返回透明（深色玻璃本身已有足够对比度，不需要再加一圈灰边）。
     */
    fun floatingChromeOutlineColor(isDark: Boolean): Color = if (isDark) {
        Color.Transparent
    } else {
        // 0.08 alpha 已到 sRGB 8bit 量化边界（约 20/255），既能定界又不显脏。
        Color(0xFF0F172A).copy(alpha = 0.08f)
    }

    /**
     * 玻璃体纵向填充的顶部色。
     *
     * v3 口径：
     * - 浮层：顶部 = 底部 = 托底色（浮层不吃纵向渐变，靠 Haze / 描边表达材质）；
     * - [LiquidGlassTier.CONTENT_CARD]：**纵向透光玻璃**，浅色 `White 0.68` / 深色 `#1E2533 0.62`；
     * - [LiquidGlassTier.MODAL_SHEET]：近不透明托底，渐变只是极轻的纵深；
     * - [LiquidGlassQuality.REDUCED]：内容卡片略微提高不透明度兜底（浅色 0.78 / 深色 0.70）。
     */
    private fun resolveFillTopColor(
        tier: LiquidGlassTier,
        quality: LiquidGlassQuality,
        isDark: Boolean
    ): Color = when (tier) {
        LiquidGlassTier.FLOATING_CHROME ->
            floatingChromeBackingColor(quality, isDark)

        LiquidGlassTier.CONTENT_CARD -> {
            val reducedBoost = if (quality == LiquidGlassQuality.REDUCED) 0.10f else 0f
            if (isDark) {
                Color(0xFF1E2533).copy(alpha = 0.62f + reducedBoost * 0.8f)
            } else {
                Color.White.copy(alpha = 0.68f + reducedBoost)
            }
        }

        LiquidGlassTier.MODAL_SHEET -> if (isDark) {
            Color(0xFF10161F).copy(
                alpha = when (quality) {
                    LiquidGlassQuality.HIGH -> 0.93f
                    LiquidGlassQuality.BALANCED -> 0.94f
                    LiquidGlassQuality.REDUCED -> 0.95f
                }
            )
        } else {
            Color(0xFFFFFEFC).copy(
                alpha = when (quality) {
                    LiquidGlassQuality.HIGH -> 0.96f
                    LiquidGlassQuality.BALANCED -> 0.96f
                    LiquidGlassQuality.REDUCED -> 0.97f
                }
            )
        }
    }

    /**
     * 玻璃体纵向填充的底部色（同时作为 `containerColor` 的无渐变兜底）。
     *
     * - 浮层：浅色 `White 0.34` / 深色 `#141820 0.40`（v3 单层 14dp 磨砂，托底可以很透）；
     * - 内容卡片：浅色 `White 0.50` / 深色 `#141923 0.48`（REDUCED 加厚到 0.62 / 0.58）；
     * - 模态面板：与顶部同色，保持大段文字可读。
     */
    private fun resolveFillBottomColor(
        tier: LiquidGlassTier,
        quality: LiquidGlassQuality,
        isDark: Boolean
    ): Color = when (tier) {
        LiquidGlassTier.FLOATING_CHROME ->
            floatingChromeBackingColor(quality, isDark)

        LiquidGlassTier.CONTENT_CARD -> {
            val reducedBoost = if (quality == LiquidGlassQuality.REDUCED) 0.12f else 0f
            if (isDark) {
                Color(0xFF141923).copy(alpha = 0.48f + reducedBoost * 0.85f)
            } else {
                Color.White.copy(alpha = 0.50f + reducedBoost)
            }
        }

        LiquidGlassTier.MODAL_SHEET -> resolveFillTopColor(
            tier = LiquidGlassTier.MODAL_SHEET,
            quality = quality,
            isDark = isDark
        )
    }

    /**
     * 浮层托底色：v3 浅色 `White 0.34` / 深色 `#141820 0.40`，精简档加厚兜底。
     *
     * 14dp 单层磨砂已经能把背后文字压成柔和色块，因此托底刻意做得很透，
     * 避免底栏变成一块「白板」。
     */
    private fun floatingChromeBackingColor(
        quality: LiquidGlassQuality,
        isDark: Boolean
    ): Color = if (isDark) {
        Color(0xFF141820).copy(
            alpha = if (quality == LiquidGlassQuality.REDUCED) 0.84f else 0.40f
        )
    } else {
        Color.White.copy(
            alpha = if (quality == LiquidGlassQuality.REDUCED) 0.90f else 0.34f
        )
    }

    /**
     * 左上迎光面对角高光。
     *
     * v3 只为浮层与内容卡片定义固定亮度（浮层浅色 0.92 / 深色 0.38；卡片浅色 0.85 / 深色 0.22），
     * 不随画质档位缩放：它是一条 1dp 锐利收边，不是用来表达模糊强度的。
     * 模态面板保持原有「近镜面白 + 精简档收敛」策略。
     */
    private fun resolveBorderTopLeftColor(
        tier: LiquidGlassTier,
        quality: LiquidGlassQuality,
        isDark: Boolean
    ): Color = when (tier) {
        LiquidGlassTier.FLOATING_CHROME -> if (isDark) {
            Color.White.copy(alpha = 0.38f)
        } else {
            Color.White.copy(alpha = 0.92f)
        }

        LiquidGlassTier.CONTENT_CARD -> if (isDark) {
            Color.White.copy(alpha = 0.22f)
        } else {
            Color.White.copy(alpha = 0.85f)
        }

        LiquidGlassTier.MODAL_SHEET -> {
            val scale = if (quality == LiquidGlassQuality.REDUCED) 0.72f else 1f
            if (isDark) {
                Color.White.copy(alpha = 0.34f * scale)
            } else {
                Color.White.copy(alpha = 0.95f * scale)
            }
        }
    }

    /**
     * 右下背光面折射边：浮层浅色用近黑的冷蓝（`#0F172A` 0.12）勾出收边，
     * 深色用 0.12 白；内容卡片更轻（浅色 0.06 / 深色 0.06），避免卡片出现白框。
     */
    private fun resolveBorderBottomRightColor(
        tier: LiquidGlassTier,
        quality: LiquidGlassQuality,
        isDark: Boolean
    ): Color = when (tier) {
        LiquidGlassTier.FLOATING_CHROME -> if (isDark) {
            Color.White.copy(alpha = 0.12f)
        } else {
            Color(0xFF0F172A).copy(alpha = 0.12f)
        }

        LiquidGlassTier.CONTENT_CARD -> if (isDark) {
            Color.White.copy(alpha = 0.06f)
        } else {
            Color(0xFF0F172A).copy(alpha = 0.06f)
        }

        LiquidGlassTier.MODAL_SHEET -> {
            val scale = if (quality == LiquidGlassQuality.REDUCED) 0.72f else 1f
            if (isDark) {
                Color(0xFF5BE3C8).copy(alpha = 0.24f * scale)
            } else {
                Color(0xFF163C3A).copy(alpha = 0.20f * scale)
            }
        }
    }
}

/**
 * 当前生效的液态玻璃画质。
 *
 * 默认 [LiquidGlassQuality.BALANCED]（v3 默认档位）：单层 14dp Haze 真实磨砂，
 * 严格关闭 AGSL 第二层 `RenderEffect`，锁死 120Hz。
 *
 * 使用 [staticCompositionLocalOf]：切换档位时只重组**真正读取该 Local 的**玻璃渲染节点，
 * 不会把整棵页面树一起重组（`compositionLocalOf` 会）。
 */
val LocalLiquidGlassQuality = staticCompositionLocalOf { LiquidGlassQuality.BALANCED }

/**
 * 模态面板专用的 Haze 模糊源状态（v6 起浮层 chrome 已改用 `LocalLiquidBackdrop`）。
 *
 * `null` 表示当前环境没有可用的 `hazeSource`（例如单测 / 预览 / 尚未接入的二级页），
 * [LiquidGlassSurface] 的 MODAL_SHEET 分支会因此自动退化为纯色托底，绝不空转一层实时模糊。
 */
val LocalHazeState = staticCompositionLocalOf<HazeState?> { null }
