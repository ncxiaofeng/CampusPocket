package com.ecut.campuspocket.ui.liquid

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * v4 底栏选中态「液态透镜胶囊」的唯一规格表。
 *
 * 玻璃底栏的选中态不再是一块实心大白块：它是一枚**半透液态透镜**，直接融进底栏玻璃本体，
 * 只靠一层纵向渐变 + 一圈 0.75dp 对角高光收边（顶部最亮）表达「凸起的液面」。
 *
 * ## 性能红线
 *
 * 胶囊**没有** `Modifier.shadow` / `blur` / `hazeEffect` / `RuntimeShader`：
 * 全部绘制合并进一次 [drawWithCache]，渐变 Brush 只在尺寸 / 主题变化时构建，
 * 拖动、弹簧回弹、切页期间 0 次重组、0 次离屏录制。
 *
 * ## 几何规范
 *
 * - 上下各内缩 [VerticalInset]（`4.dp`），左右各内缩 [HorizontalInset]（`3.dp`）；
 * - 高度 = 底栏高度 - 8dp（60dp 底栏 → 52dp 胶囊），圆角恒为高度的一半，
 *   因此是修长的横向胶囊，而不是矮胖圆块；
 * - 宽度 = 单个 Tab 槽位宽度 - 6dp（下限 [MinimumWidth]，且调用方必须再 `coerceAtMost(tabWidth)`）。
 *
 * ## 排版规范
 *
 * 图标 [IconSize]（`21.dp`）、标签 [LabelFontSize]（`10.5.sp`）、图标与文字间距
 * [IconLabelSpacing]（`2.dp`）；选中 [FontWeight.Medium]、未选中 [FontWeight.Normal]，
 * 并配合 `Arrangement.spacedBy(2.dp, Alignment.CenterVertically)` 严格垂直居中。
 */
internal object LiquidLensSpec {

    /** 胶囊相对 Tab 槽位的左右内缩：3dp。 */
    val HorizontalInset: Dp = 3.dp

    /** 胶囊相对底栏外框的上下内缩：4dp。 */
    val VerticalInset: Dp = 4.dp

    /** Tab 图标尺寸：21dp。 */
    val IconSize: Dp = 21.dp

    /** 图标与标签的垂直间距：2dp。 */
    val IconLabelSpacing: Dp = 2.dp

    /** 标签字号：10.5sp。 */
    val LabelFontSize: TextUnit = 10.5.sp

    /** 对角高光收边线宽：0.75dp（顶部最亮）。 */
    val TopHighlightWidth: Dp = 0.75.dp

    /** 极窄屏兜底宽度：不允许胶囊缩成看不见的小点。 */
    val MinimumWidth: Dp = 36.dp

    /** 胶囊宽度：Tab 槽位宽度 - 左右内缩，至少 [MinimumWidth]。 */
    fun widthFor(tabWidth: Dp): Dp =
        (tabWidth - HorizontalInset * 2f).coerceAtLeast(MinimumWidth)

    /** 胶囊高度：底栏高度 - 上下内缩。 */
    fun heightFor(barHeight: Dp): Dp =
        (barHeight - VerticalInset * 2f).coerceAtLeast(1.dp)

    /** 选中态标签使用 Medium，未选中使用 Normal。 */
    fun labelFontWeight(selected: Boolean): FontWeight =
        if (selected) FontWeight.Medium else FontWeight.Normal

    /**
     * 浅色 / 深色两套透镜色板。
     *
     * 浅色：`White 0.46 → #0F172A 0.06`，顶部高光 `White 0.78 → Transparent → #0F172A 0.06`；
     * 深色：`White 0.18 → White 0.10`，顶部高光 `White 0.30 → Transparent → White 0.08`。
     */
    fun paletteFor(isDark: Boolean): LiquidLensPalette = if (isDark) {
        LiquidLensPalette(
            fillTop = Color.White.copy(alpha = 0.18f),
            fillBottom = Color.White.copy(alpha = 0.10f),
            highlightStart = Color.White.copy(alpha = 0.30f),
            highlightMiddle = Color.Transparent,
            highlightEnd = Color.White.copy(alpha = 0.08f)
        )
    } else {
        LiquidLensPalette(
            fillTop = Color.White.copy(alpha = 0.46f),
            fillBottom = Color(0xFF0F172A).copy(alpha = 0.06f),
            highlightStart = Color.White.copy(alpha = 0.78f),
            highlightMiddle = Color.Transparent,
            highlightEnd = Color(0xFF0F172A).copy(alpha = 0.06f)
        )
    }
}

/**
 * 液态透镜色板：一层纵向渐变本体 + 顶部高光边的三段色。
 */
@Immutable
internal data class LiquidLensPalette(
    val fillTop: Color,
    val fillBottom: Color,
    val highlightStart: Color,
    val highlightMiddle: Color,
    val highlightEnd: Color
)

/**
 * 绘制一枚液态透镜胶囊：半透纵向渐变本体 + 一圈 0.75dp 对角高光收边。
 *
 * 高光边沿用 v3 的「左上迎光面 → 中段透明 → 右下背光面」对角渐变语言：
 * 顶部因此呈现极细亮白高光，底部则收敛为冷暗色，与全局 1dp 对角描边同源。
 *
 * 调用方负责尺寸 / 位移 / 缩放（通常挂在 `graphicsLayer` 里），本组件只负责材质。
 * 全部绘制位于一次 [drawWithCache] 内：Brush 与像素量只在尺寸 / 主题变化时重建，
 * 拖动与弹簧动画期间没有额外分配，也没有任何阴影 / 模糊 / 离屏图层。
 */
@Composable
internal fun LiquidLensCapsule(
    dark: Boolean,
    emphasized: Boolean = false,
    modifier: Modifier = Modifier
) {
    val palette = remember(dark) { LiquidLensSpec.paletteFor(dark) }
    val boost = if (emphasized) 1.38f else 1f
    Box(
        modifier = modifier.drawWithCache {
            val cornerPx = size.height / 2f
            val body = Brush.verticalGradient(
                colors = listOf(
                    palette.fillTop.copy(alpha = (palette.fillTop.alpha * boost).coerceAtMost(0.68f)),
                    palette.fillBottom.copy(alpha = (palette.fillBottom.alpha * boost).coerceAtMost(0.28f))
                ),
                startY = 0f,
                endY = size.height
            )
            // 水滴顶部柔光折射斑（灵动感核心）：触摸拖动时亮度自然抬升。
            val topSpecular = Brush.radialGradient(
                colors = listOf(
                    Color.White.copy(alpha = if (dark) (if (emphasized) 0.24f else 0.14f) else (if (emphasized) 0.62f else 0.38f)),
                    Color.Transparent
                ),
                center = Offset(size.width * 0.5f, size.height * 0.12f),
                radius = maxOf(size.width * 0.58f, 1f)
            )
            val rim = Brush.linearGradient(
                colors = listOf(
                    palette.highlightStart.copy(alpha = (palette.highlightStart.alpha * boost).coerceAtMost(0.95f)),
                    palette.highlightMiddle,
                    palette.highlightEnd.copy(alpha = (palette.highlightEnd.alpha * boost).coerceAtMost(0.32f))
                ),
                start = Offset.Zero,
                end = Offset(size.width, size.height)
            )
            val rimWidthPx = (if (emphasized) 1.dp else LiquidLensSpec.TopHighlightWidth).toPx()
            onDrawBehind {
                drawRoundRect(
                    brush = body,
                    cornerRadius = CornerRadius(cornerPx, cornerPx)
                )
                drawRoundRect(
                    brush = topSpecular,
                    cornerRadius = CornerRadius(cornerPx, cornerPx)
                )
                // 唯一一圈贴边对角高光：顶部最亮，触控时微幅提亮。
                drawRoundRect(
                    brush = rim,
                    cornerRadius = CornerRadius(cornerPx, cornerPx),
                    style = Stroke(width = rimWidthPx)
                )
            }
        }
    )
}
