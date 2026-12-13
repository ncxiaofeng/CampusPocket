package com.ecut.campuspocket.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ecut.campuspocket.ui.liquid.LiquidGlassTier
import com.ecut.campuspocket.ui.liquid.LiquidGlassTokens
import com.ecut.campuspocket.ui.liquid.LocalLiquidGlassQuality
import java.time.LocalTime

/**
 * 渐变玻璃字组件：通过 Brush.verticalGradient 实现从纯白到半透明白的垂直渐变反光效果。
 */
@Composable
fun GlassText(
    text: String,
    modifier: Modifier = Modifier,
    fontSize: TextUnit = 140.sp,
    fontWeight: FontWeight = FontWeight.Light
) {
    Text(
        text = text,
        modifier = modifier,
        style = TextStyle(
            fontSize = fontSize,
            fontWeight = fontWeight,
            brush = Brush.verticalGradient(
                colors = listOf(
                    Color.White,
                    Color.White.copy(alpha = 0.35f)
                )
            )
        )
    )
}

/**
 * 玻璃拟态卡片组件：液态玻璃渐变基底 + 定制圆角，叠加极细对角高光描边模拟边缘折射。
 *
 * 材质与 [AppCard] 完全同源：参数唯一来自
 * [LiquidGlassTokens.resolve]`(CONTENT_CARD, quality, dark)`，任何画质档位下都
 * **零实时模糊、零 AGSL 折射、零 `Modifier.shadow`**，滚动时文字始终锐利。
 *
 * @param isDark 解析 tokens 时使用的明暗基准。该卡片目前只出现在
 *   [com.ecut.campuspocket.ui.screens.HyperWeatherScreen] 的暗色天空背景上，
 *   因此默认 `true`（深灰蓝玻璃托底），保证其上纯白文字的高对比度；
 *   若将来用于跟随主题的浅色页面，显式传入 `isGlassDark()`。
 */
@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 26.dp,
    isDark: Boolean = true,
    content: @Composable ColumnScope.() -> Unit
) {
    val shape = RoundedCornerShape(cornerRadius)
    val quality = LocalLiquidGlassQuality.current
    val spec = remember(quality, isDark) {
        LiquidGlassTokens.resolve(
            tier = LiquidGlassTier.CONTENT_CARD,
            quality = quality,
            isDark = isDark
        )
    }
    // 托底透明度由 tokens 决定，v3 用纵向透光玻璃渐变（与 AppCard 同一套材质语言）。
    val bodyBrush = remember(spec) {
        Brush.verticalGradient(
            listOf(
                spec.fillTopColor,
                spec.fillBottomColor
            )
        )
    }
    // 对角高光描边与 AppCard / LiquidGlassSurface 同源：左上迎光面 → 右下背光面。
    val borderBrush = remember(spec) {
        Brush.linearGradient(
            listOf(spec.borderTopLeftColor, spec.borderBottomRightColor)
        )
    }
    Box(modifier = modifier.fillMaxWidth()) {
        // 背景层：tokens 解析出的 CONTENT_CARD 玻璃托底 + 光学覆层，无任何模糊 Pass。
        Box(
            Modifier
                .matchParentSize()
                .clip(shape)
                .background(bodyBrush)
        ) {
            GlassOverlay(Modifier.matchParentSize())
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .border(width = 1.dp, brush = borderBrush, shape = shape)
                .padding(18.dp),
            content = content
        )
    }
}

/**
 * 纯 Compose 绘制的动态渐变背景：
 * - 根据当前时段（早晨/下午/傍晚/夜晚）自动切换晨曦蓝、晴空蓝、晚霞紫、深空灰蓝配色。
 * - 使用 rememberInfiniteTransition 驱动色彩与垂直光带缓慢漂移，模拟云层流动感。
 *
 * 性能约束：动画值保留为 `State<Float>`，只在 `Canvas` 的 draw 回调里读取，
 * 因此渐变漂移完全走绘制阶段（不触发任何重组），支持硬件层直接复用。
 * 暗色可读性遮罩合并进同一个 `Canvas` 绘制，避免多一层全屏 20% 黑色 Overdraw。
 */
@Composable
fun DynamicGradientBackground(
    modifier: Modifier = Modifier,
    hour: Int = LocalTime.now().hour
) {
    // 时段配色只与 hour 有关，缓存后避免每次重组重建 List。
    val palette = remember(hour) {
        when (hour) {
            in 5..11 -> listOf(
                Color(0xFF1A4B7C),
                Color(0xFF2D74A8),
                Color(0xFF5CA3C6)
            ) // 早晨：晨曦蓝
            in 12..16 -> listOf(
                Color(0xFF133C68),
                Color(0xFF1F659E),
                Color(0xFF4895C9)
            ) // 下午：晴空蓝
            in 17..19 -> listOf(
                Color(0xFF251B47),
                Color(0xFF5B2E6E),
                Color(0xFFA8516B)
            ) // 傍晚：晚霞紫
            else -> listOf(
                Color(0xFF0A0F1A),
                Color(0xFF151E2E),
                Color(0xFF222E42)
            ) // 夜晚：深空灰蓝
        }
    }

    val transition = rememberInfiniteTransition(label = "dynamic_bg_flow")
    // 刻意不做 `by` 解包：解包会在组合阶段读取动画值，导致每帧重组整个页面背景。
    val driftState: State<Float> = transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 12_000, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "gradient_drift"
    )

    Canvas(modifier = modifier.fillMaxSize()) {
        // 绘制阶段读取动画值：只有 draw 重新执行，组合与布局均被跳过。
        val drift = driftState.value
        drawRect(
            brush = Brush.verticalGradient(
                colors = listOf(
                    lerp(palette[0], palette[1], drift * 0.35f),
                    lerp(palette[1], palette[2], drift * 0.45f),
                    lerp(palette[2], palette[0], drift * 0.25f)
                ),
                startY = -size.height * 0.15f * drift,
                endY = size.height * (1.0f + 0.15f * (1f - drift))
            )
        )
        // 柔和云层光斑漂移
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    Color.White.copy(alpha = 0.10f),
                    Color.Transparent
                ),
                center = Offset(
                    x = size.width * (0.25f + 0.5f * drift),
                    y = size.height * (0.22f + 0.08f * (1f - drift))
                ),
                radius = size.width * 0.75f
            )
        )
        // 统一叠加 20% 暗色遮罩保证前景白色文字可读性（同 Canvas 内绘制，零额外 Overdraw）。
        drawRect(color = Color.Black.copy(alpha = 0.2f))
    }
}

/**
 * 页面底部的细微实况通知状态提示：带呼吸灯圆点 +「实况通知已开启」小文字。
 */
@Composable
fun LiveUpdateStatusPill(
    visible: Boolean,
    modifier: Modifier = Modifier,
    text: String = "实况通知已开启",
    dotColor: Color = Color(0xFF34D399),
    textColor: Color = Color.White.copy(alpha = 0.78f),
    onClick: (() -> Unit)? = null
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = modifier
    ) {
        val transition = rememberInfiniteTransition(label = "live_pill_pulse")
        val pulseAlpha by transition.animateFloat(
            initialValue = 0.35f,
            targetValue = 1.0f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1_400, easing = LinearEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "dot_alpha"
        )
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(50))
                .background(Color.White.copy(alpha = 0.08f))
                .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .alpha(pulseAlpha)
                    .clip(CircleShape)
                    .background(dotColor)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = text,
                color = textColor,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium
            )
        }
    }
}
