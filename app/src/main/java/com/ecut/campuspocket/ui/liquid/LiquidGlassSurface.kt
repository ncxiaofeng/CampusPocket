package com.ecut.campuspocket.ui.liquid

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ecut.campuspocket.ui.components.isGlassDark
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.hazeEffect

/**
 * 全应用统一的液态玻璃容器：**所有**玻璃面板都应经由这里渲染，而不是各自拼
 * `background + border + hazeEffect`。
 *
 * ## 渲染契约（v6 T2：浮层单层链式 drawBackdrop / 内容卡片零离屏）
 *
 * 1. 参数一律来自 [LiquidGlassTokens.resolve] 与 [resolveFloatingChromeOptics]，
 *    调用方只声明层级（[tier]）与主题明暗；
 * 2. **浮层**（[LiquidGlassTier.FLOATING_CHROME]）：**只有一层** [liquidBackdropChrome]，
 *    即一次 `Modifier.drawBackdrop(backdrop, shape, effects)`：
 *    - HIGH：`vibrancy()` + `blur(14.dp)` + `lens(14.dp, 22.dp, chromaticAberration = true)`（API 33+）；
 *    - BALANCED：`vibrancy()` + `blur(14.dp)`（无折射，稳帧）；
 *    - REDUCED / API < 31 / 无录制源：完全跳过 `drawBackdrop`，纯半透托底 + 描边；
 *    采样源是根布局唯一的 [LocalLiquidBackdrop]，**绝不**在外层再套第二层 `graphicsLayer` RenderEffect。
 * 3. **模态**（[LiquidGlassTier.MODAL_SHEET]）：保留 v3 的单层 Haze 厚托底，永不折射；
 * 4. **内容卡片**（[LiquidGlassTier.CONTENT_CARD]）：
 *    **零投影、零模糊、零折射、零 AGSL**，只有一个 `Box` + `clip(shape)` + 单次 `drawWithCache`：
 *    纵向透光玻璃渐变（浅色 `White 0.68 → 0.50` / 深色 `#1E2533 0.62 → #141923 0.48`）
 *    + 唯一一圈贴边 `1dp` 对角描边。绝不允许列表卡片挂硬件 `shadow` / `hazeEffect` / `blur` / `RuntimeShader`。
 *
 * 典型用法：
 * ```
 * LiquidGlassSurface(tier = LiquidGlassTier.CONTENT_CARD, cornerRadius = 26.dp) {
 *     Text("...")
 * }
 * ```
 */
@Composable
fun LiquidGlassSurface(
    modifier: Modifier = Modifier,
    tier: LiquidGlassTier = LiquidGlassTier.FLOATING_CHROME,
    cornerRadius: Dp = 24.dp,
    isDark: Boolean = isGlassDark(),
    shadowElevation: Dp = LiquidGlassTokens.shadowElevation(tier),
    content: @Composable BoxScope.() -> Unit
) {
    val quality = LocalLiquidGlassQuality.current
    val hazeState = LocalHazeState.current
    val backdrop = LocalLiquidBackdrop.current
    val spec = remember(tier, quality, isDark) {
        LiquidGlassTokens.resolve(tier = tier, quality = quality, isDark = isDark)
    }
    val shape = remember(cornerRadius) { RoundedCornerShape(cornerRadius) }
    // 唯一的模糊判定入口（档位 × API × 是否有离屏背景源）。
    val optics = remember(quality, hazeState) {
        resolveFloatingChromeOptics(
            quality = quality,
            sdkInt = Build.VERSION.SDK_INT,
            hasHazeSource = hazeState != null
        )
    }
    val isContentCard = tier == LiquidGlassTier.CONTENT_CARD
    val isModalSheet = tier == LiquidGlassTier.MODAL_SHEET
    // P5 红线：内容卡片即使调用方显式传了 elevation 也强制归零（列表内绝不挂 hardware shadow）。
    val effectiveShadowElevation = if (isContentCard) 0.dp else shadowElevation
    // 内容卡片永远不吃实时模糊；模态面板保留原有的 Haze 厚托底（浮层已切到 drawBackdrop）。
    val effectiveHazeState = hazeState?.takeIf {
        isModalSheet && optics.realtimeBlur && spec.enableRealtimeBlur
    }
    val hazeStyle = remember(spec) {
        HazeStyle(
            backgroundColor = spec.containerColor,
            tints = emptyList(),
            blurRadius = spec.blurRadius,
            noiseFactor = spec.noiseFactor
        )
    }
    // 浮层 / 模态的柔和外投影（内容卡片 elevation = 0.dp，绝不挂 shadow）。
    val ambientShadow = LiquidGlassTokens.shadowAmbient(isDark)
    val spotShadow = LiquidGlassTokens.shadowSpot(isDark)
    // v3 纵向透光玻璃渐变（内容卡片真正使用；浮层上下同色，仅作统一绘制路径）。
    val fillTop = spec.fillTopColor
    val fillBottom = spec.fillBottomColor
    val rimTop = spec.borderTopLeftColor
    val rimBottom = spec.borderBottomRightColor
    // 浅色浮层在亮色卡片上会隐身：先描一圈 0.75dp 冷灰外轮廓定界。
    val outlineColor = if (isContentCard) Color.Transparent
    else LiquidGlassTokens.floatingChromeOutlineColor(isDark)
    val innerHighlight = if (isDark) {
        Color.White.copy(alpha = 0.06f)
    } else {
        Color.White.copy(alpha = 0.10f)
    }

    Box(
        modifier = if (effectiveShadowElevation > 0.dp) {
            modifier.shadow(
                elevation = effectiveShadowElevation,
                shape = shape,
                clip = false,
                ambientColor = ambientShadow,
                spotColor = spotShadow
            )
        } else {
            modifier
        }
    ) {
        if (isContentCard) {
            // ===== 内容卡片：单一 Box + 单次 drawWithCache（渐变 + 唯一一圈描边，零阴影零模糊） =====
            Box(
                modifier = Modifier
                    .clip(shape)
                    .drawWithCache {
                        val fill = Brush.verticalGradient(listOf(fillTop, fillBottom))
                        val rim = Brush.linearGradient(
                            colors = listOf(rimTop, Color.Transparent, rimBottom),
                            start = Offset.Zero,
                            end = Offset(size.width, size.height)
                        )
                        val cornerPx = cornerRadius.toPx()
                        val strokeWidthPx = BorderStrokeWidth.toPx()
                        onDrawWithContent {
                            drawRect(brush = fill)
                            drawContent()
                            drawRoundRect(
                                brush = rim,
                                cornerRadius = CornerRadius(cornerPx, cornerPx),
                                style = Stroke(width = strokeWidthPx)
                            )
                        }
                    },
                content = content
            )
        } else {
            // ===== 第 1 层：纯背景 =====
            if (isModalSheet) {
                // 模态面板保留 v3 的 Haze 厚托底（大段文字可读，永不折射）。
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .clip(shape)
                ) {
                    Box(
                        modifier = Modifier
                            .matchParentSize()
                            .then(
                                if (effectiveHazeState != null) {
                                    Modifier.hazeEffect(
                                        state = effectiveHazeState,
                                        style = hazeStyle
                                    )
                                } else {
                                    Modifier.background(spec.containerColor, shape)
                                }
                            )
                    )
                }
            } else {
                // v6 T2 浮层：**唯一一层** drawBackdrop 链式效果
                // （vibrancy → blur → HIGH 档 lens 色散），绝不再叠第二层 graphicsLayer renderEffect。
                // REDUCED / API < 31 / 无录制源时该 Modifier 自己退化为纯半透托底。
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .liquidBackdropChrome(
                            shape = shape,
                            containerColor = spec.containerColor,
                            isDark = isDark,
                            quality = quality,
                            backdrop = backdrop
                        )
                )
            }

            // ===== 第 2 层：前景 + 定界外轮廓 + 1dp 对角镜面高光（绝不过折射 Shader） =====
            Box(
                modifier = Modifier
                    .clip(shape)
                    .drawWithCache {
                        val cornerPx = cornerRadius.toPx()
                        val width = size.width
                        val height = size.height
                        val rimBrush = Brush.linearGradient(
                            colors = listOf(rimTop, Color.Transparent, rimBottom),
                            start = Offset.Zero,
                            end = Offset(width, height)
                        )
                        val strokeWidthPx = BorderStrokeWidth.toPx()
                        val outlineWidthPx = OutlineStrokeWidth.toPx()
                        val innerInsetPx = InnerHighlightInset.toPx()
                        val innerWidthPx = InnerHighlightWidth.toPx()
                        val showOutline = outlineColor.alpha > 0f
                        val showInner = innerHighlight.alpha > 0f &&
                            width > innerInsetPx * 2f &&
                            height > innerInsetPx * 2f
                        onDrawWithContent {
                            drawContent()
                            // 1) 浅色定界外轮廓：让底栏在亮色卡片上方立体浮起。
                            if (showOutline) {
                                drawRoundRect(
                                    color = outlineColor,
                                    cornerRadius = CornerRadius(cornerPx, cornerPx),
                                    style = Stroke(width = outlineWidthPx)
                                )
                            }
                            // 2) 唯一一圈 1dp 对角镜面高光：左上亮白 → 中段透明 → 右下冷蓝。
                            drawRoundRect(
                                brush = rimBrush,
                                cornerRadius = CornerRadius(cornerPx, cornerPx),
                                style = Stroke(width = strokeWidthPx)
                            )
                            // 3) 极轻内亮边：贴住描边内侧，只做一层几乎不可见的体积感。
                            if (showInner) {
                                drawRoundRect(
                                    color = innerHighlight,
                                    topLeft = Offset(innerInsetPx, innerInsetPx),
                                    size = Size(
                                        width - innerInsetPx * 2f,
                                        height - innerInsetPx * 2f
                                    ),
                                    cornerRadius = CornerRadius(
                                        (cornerPx - innerInsetPx).coerceAtLeast(0f),
                                        (cornerPx - innerInsetPx).coerceAtLeast(0f)
                                    ),
                                    style = Stroke(width = innerWidthPx)
                                )
                            }
                        }
                    },
                content = content
            )
        }
    }
}

/**
 * 上下边缘的垂直渐进遮罩：让滚动内容在玻璃 chrome 下沿「淡出」而不是被硬切一刀。
 *
 * [Brush] 在 `drawWithCache` 内构造并缓存（只与颜色 / 方向有关，与尺寸无关），
 * 滚动期间 0 次分配。
 *
 * @param isTop `true` 为顶部遮罩（上实下透明）；`false` 为底部遮罩（上透明下实）。
 * @param baseColor 渐变的实体端颜色，默认取主题背景色。
 */
@Composable
fun LiquidEdgeFadeOverlay(
    isTop: Boolean,
    modifier: Modifier = Modifier,
    baseColor: Color = MaterialTheme.colorScheme.background
) {
    Box(
        modifier = modifier.drawWithCache {
            val solid = baseColor
            val faded = baseColor.copy(alpha = 0f)
            val mid = baseColor.copy(alpha = baseColor.alpha * 0.45f)
            val brush = if (isTop) {
                Brush.verticalGradient(
                    0f to solid,
                    0.55f to mid,
                    1f to faded
                )
            } else {
                Brush.verticalGradient(
                    0f to faded,
                    0.45f to mid,
                    1f to solid
                )
            }
            onDrawBehind { drawRect(brush = brush) }
        }
    )
}

/** 玻璃描边宽度：1dp 足以勾出边缘，又不会在浅色玻璃上变成厚重白框。 */
private val BorderStrokeWidth = 1.dp

/** 浅色浮层定界外轮廓：0.75dp 冷灰，只负责「不隐身」而不是加厚边框。 */
private val OutlineStrokeWidth = 0.75.dp

/** 极轻内亮边：贴着外圈描边内收 1.5dp，宽度 0.5dp。 */
private val InnerHighlightInset = 1.5.dp

/** 极轻内亮边的线宽。 */
private val InnerHighlightWidth = 0.5.dp
