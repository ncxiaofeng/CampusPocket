package com.ecut.campuspocket.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ecut.campuspocket.ui.theme.GlowBlue
import com.ecut.campuspocket.ui.theme.GlowTeal
import com.ecut.campuspocket.ui.theme.GlowViolet

/** 底栏玻璃岛锐利菲涅耳高光描边宽度：收到 0.65dp，画在模糊 / 着色层之外保持锐利。 */
internal val FresnelBorderWidth = 0.65.dp

/** 当前是否为深色玻璃主题。 */
@Composable
fun isGlassDark(): Boolean = MaterialTheme.colorScheme.surface.luminance() < 0.5f

/**
 * 全屏液态玻璃底色：柔和渐变 + 几团失焦光斑。
 *
 * 这里刻意不使用 Modifier.blur（minSdk 26 上不生效），
 * 而是用径向渐变模拟毛玻璃后面的色块，性能也更稳定。
 */
@Composable
fun GlassBackdrop(modifier: Modifier = Modifier) {
    WeatherAtmosphereBackdrop(modifier = modifier)
}

/**
 * 玻璃卡片的底色渐变：更通透的对角折射层，自然透出背后的动态天气氛围。
 *
 * 深色模式改为**低饱和深蓝灰半透明玻璃体**（`#1A2438 @ 0.48f → #141D2E @ 0.56f`）：
 * 不再用带灰绿的中性色叠三层（会发闷、发灰），也不再用发白的白色高光打头，
 * 卡片的亮度全部交给背后的天气氛围，因此更清澈、更有「深空玻璃」的深邃感。
 */
@Composable
fun glassBodyBrush(tinted: Boolean = false): Brush {
    val dark = isGlassDark()
    // MaterialTheme 读取必须发生在 remember 计算块之外。
    val primary = MaterialTheme.colorScheme.primary
    return remember(dark, tinted, primary) {
        if (dark) {
            Brush.linearGradient(
                listOf(
                    Color(0xFF1A2438).copy(alpha = 0.48f),
                    Color(0xFF141D2E).copy(alpha = 0.56f)
                )
            )
        } else if (tinted) {
            Brush.linearGradient(
                listOf(
                    primary.copy(alpha = 0.10f),
                    Color.White.copy(alpha = 0.22f),
                    Color(0xFFEAF7FF).copy(alpha = 0.34f)
                )
            )
        } else {
            Brush.linearGradient(
                listOf(
                    Color.White.copy(alpha = 0.42f),
                    Color(0xFFF3FAFF).copy(alpha = 0.22f),
                    Color.White.copy(alpha = 0.34f)
                )
            )
        }
    }
}

/**
 * 液态玻璃高光描边：左上极亮镜面高光、中段柔白过渡、右下青蓝/紫罗兰色散折射边。
 */
@Composable
fun glassBorderBrush(): Brush {
    val dark = isGlassDark()
    return remember(dark) {
        if (dark) {
            Brush.linearGradient(
                listOf(
                    // 左上镜面漫反射高光
                    Color.White.copy(alpha = 0.52f),
                    Color.White.copy(alpha = 0.16f),
                    // 中段内圈折射轮廓
                    GlowTeal.copy(alpha = 0.32f),
                    GlowBlue.copy(alpha = 0.30f),
                    // 右下极细色散高光边
                    GlowViolet.copy(alpha = 0.18f),
                    Color.White.copy(alpha = 0.28f)
                )
            )
        } else {
            Brush.linearGradient(
                listOf(
                    // 左上镜面漫反射高光
                    Color.White.copy(alpha = 0.98f),
                    Color.White.copy(alpha = 0.52f),
                    // 中段内圈折射轮廓
                    GlowTeal.copy(alpha = 0.30f),
                    GlowViolet.copy(alpha = 0.28f),
                    // 右下极细色散高光边
                    GlowBlue.copy(alpha = 0.14f),
                    Color.White.copy(alpha = 0.80f)
                )
            )
        }
    }
}

/**
 * 液态玻璃立体光学覆层（减法版）。
 *
 * 只保留两件事：
 * 1. 顶部一层极薄的弧形镜面漫反射（`alpha ≤ 0.14`，深色下克制到 0.10）；
 * 2. 一条极细（0.5dp）的内圈折射轮廓，给玻璃板一点点厚度。
 *
 * 已刻意移除（ColorOS 17 极简液态玻璃的要点是「少即是多」）：
 * - 多层重复的 `drawRoundRect` 亮框（内外双圈 + 色散圈叠加会糊成白框）；
 * - 粗顶部白线（1.3dp 实白线在深色卡上是最大的一块「发白」来源）；
 * - 左上角发白圆斑（原本想模拟凸面折射，实际只会让左上角脏白）。
 */
@Composable
fun GlassOverlay(modifier: Modifier = Modifier) {
    val dark = isGlassDark()
    // 尺寸无关的渐变统一缓存，避免每帧 Draw 阶段重新分配 Brush。
    val topSheen = remember(dark) {
        Brush.verticalGradient(
            0f to Color.White.copy(alpha = if (dark) 0.10f else 0.32f),
            0.30f to Color.White.copy(alpha = if (dark) 0.02f else 0.08f),
            0.62f to Color.Transparent,
            1f to Color.Transparent
        )
    }
    val innerRim = remember(dark) {
        Brush.verticalGradient(
            colors = listOf(
                Color.White.copy(alpha = if (dark) 0.10f else 0.42f),
                Color.Transparent,
                Color.White.copy(alpha = if (dark) 0.04f else 0.16f)
            )
        )
    }
    Canvas(modifier = modifier) {
        val cornerPx = 25.dp.toPx()
        // 1. 顶部液态玻璃漫反射高光渐变（唯一的大面亮层）
        drawRect(brush = topSheen)
        // 2. 内圈极细高光折射轮廓：只有一圈，0.5dp。
        val inset = 1.2.dp.toPx()
        val innerSize = Size(
            (size.width - inset * 2f).coerceAtLeast(1f),
            (size.height - inset * 2f).coerceAtLeast(1f)
        )
        drawRoundRect(
            brush = innerRim,
            topLeft = Offset(inset, inset),
            size = innerSize,
            cornerRadius = CornerRadius(cornerPx, cornerPx),
            style = Stroke(width = 0.5.dp.toPx())
        )
    }
}

/** 卡片圆角：`AppCard` 与前景天气交互层共用同一半径，保证边缘高光贴合。 */
internal val AppCardShapeRadius = 26.dp

/** 卡片外圈锐利菲涅耳亮边宽度：收到 0.6dp，配合压低的亮度消除「厚重白框」感。 */
internal val CardFresnelWidth = 0.6.dp

/**
 * 卡片玻璃板的外圈「对角菲涅耳亮边」：左上冷白镜面高光 → 右下青紫色散折射边。
 *
 * 收敛后亮度很低（左上白仅 0.24、右下白仅 0.06），在深色深蓝灰玻璃上只留下
 * 一条几乎察觉不到的边缘轮廓，彻底去掉之前的发白、厚重白框感。
 */
@Composable
fun glassCardRimBrush(): Brush = remember {
    Brush.linearGradient(
        colors = listOf(
            // 左上迎光面：冷白镜面高光（克制）
            Color.White.copy(alpha = 0.24f),
            Color.White.copy(alpha = 0.10f),
            // 中段极淡色散
            GlowTeal.copy(alpha = 0.08f),
            // 右下背光面：几乎只剩一点冷色折射
            GlowViolet.copy(alpha = 0.10f),
            Color.White.copy(alpha = 0.06f)
        )
    )
}

/** 卡片内圈柔和折光暗影：底部更沉，模拟玻璃板的厚度与折射吸收。 */
@Composable
private fun cardInnerShadowBrush(): Brush = remember {
    Brush.verticalGradient(
        colors = listOf(
            Color.Black.copy(alpha = 0.06f),
            Color.Transparent,
            Color.Black.copy(alpha = 0.16f)
        )
    )
}

/**
 * 卡片玻璃板的立体光学层（纯 Canvas，零模糊 Pass）。
 *
 * 之所以不再走 `hazeEffect`：每张卡片各挂一层真背景模糊，滚动时 120Hz 上会
 * 反复重采整屏内容做高斯模糊，是真实设备掉帧的主因。这里改为纯解析绘制：
 * 1. 内圈柔和折光暗影——营造玻璃板厚度，替代模糊带来的「雾感」；
 * 2. 迎光边缘的动态镜面扫光——光源方向取自当前天气氛围（晴/雨/雪/夜），
 *    倾角复用背景层已有的重力传感器状态（[WeatherTiltProbe]），拿不到则平滑降级为 0。
 *
 * 扫光动画值只保留为 `State<Float>` 并在 Draw 阶段读取，**滚动期间 0 次重组**。
 * 天气色同样在 Draw 阶段读取（无限动画本身每帧都会重绘，因此无需再订阅 StateFlow）。
 */
@Composable
fun GlassCardOptics(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = AppCardShapeRadius
) {
    val innerShadow = cardInnerShadowBrush()
    val sweep = rememberCardSpecularSweep()

    Canvas(modifier = modifier) {
        val cornerPx = cornerRadius.toPx()
        // 1. 内圈柔和折光暗影（玻璃板厚度感）：压薄到 1.8dp，与减薄后的玻璃体一致。
        val inset = 1.4.dp.toPx()
        val innerW = (size.width - inset * 2f).coerceAtLeast(1f)
        val innerH = (size.height - inset * 2f).coerceAtLeast(1f)
        drawRoundRect(
            brush = innerShadow,
            topLeft = Offset(inset, inset),
            size = Size(innerW, innerH),
            cornerRadius = CornerRadius(cornerPx, cornerPx),
            style = Stroke(width = 1.8.dp.toPx())
        )

        // 2. 迎光边缘的动态镜面扫光：沿卡片顶边流动，光色跟随天气氛围。
        //    全部使用原始 float / 内联 Color，Draw 阶段零对象分配。
        val atmosphere = WeatherAtmosphereState.state.value
        val tiltX = WeatherTiltProbe.x
        val lightDirX: Float
        val lightColor: Color
        val lightAlpha: Float
        // 扫光亮度整体收敛到 0.14~0.22：保留天气光源的存在感，但不再在顶边堆白光。
        when (atmosphere.scene) {
            WeatherScene.CLEAR -> if (atmosphere.isNight) {
                // 夜间：冷银色月光自左上斜掠
                lightDirX = -0.86f - tiltX * 0.12f
                lightColor = Color(0xFFD9E8FF)
                lightAlpha = 0.18f
            } else {
                // 白天：暖金日光自右上斜射
                lightDirX = 0.86f + tiltX * 0.12f
                lightColor = Color(0xFFFFE2B0)
                lightAlpha = 0.22f
            }
            WeatherScene.RAIN, WeatherScene.THUNDER -> {
                lightDirX = 0.62f + tiltX * 0.16f
                lightColor = Color(0xFFCDE9FF)
                lightAlpha = 0.16f
            }
            WeatherScene.SNOW -> {
                lightDirX = 0.70f + tiltX * 0.14f
                lightColor = Color(0xFFF2FAFF)
                lightAlpha = 0.20f
            }
            WeatherScene.CLOUDY, WeatherScene.FOG, WeatherScene.DEFAULT -> {
                lightDirX = 0.80f + tiltX * 0.10f
                lightColor = Color(0xFFEAF1FA)
                lightAlpha = 0.14f
            }
        }

        val progress = sweep.value
        val bandWidth = (size.width * 0.34f).coerceAtLeast(1f)
        val travel = size.width + bandWidth * 2f
        // 光源在右侧时扫光右行；光源在左侧（夜间月光）时反向。
        val headX = if (lightDirX >= 0f) {
            -bandWidth + travel * progress
        } else {
            size.width + bandWidth - travel * progress
        }
        val sweepBrush = Brush.horizontalGradient(
            colors = listOf(
                Color.Transparent,
                lightColor.copy(alpha = lightAlpha),
                Color.Transparent
            ),
            startX = headX,
            endX = headX + bandWidth
        )
        val edgeY = 1.2.dp.toPx()
        drawLine(
            brush = sweepBrush,
            start = Offset(headX, edgeY),
            end = Offset(headX + bandWidth, edgeY),
            strokeWidth = 1.1.dp.toPx(),
            cap = StrokeCap.Round
        )
    }
}

/** 卡片镜面扫光的慢速循环钟：只在 Draw 阶段读取，滚动期间 0 次重组。 */
@Composable
private fun rememberCardSpecularSweep(): State<Float> {
    val transition = rememberInfiniteTransition(label = "cardSpecularSweep")
    return transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 7_200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "cardSpecularSweepProgress"
    )
}

/** 深色模式下的玻璃阴影颜色。 */
@Composable
fun glassShadowColor(): Color = if (isGlassDark()) {
    Color.Black.copy(alpha = 0.22f)
} else {
    Color(0xFF2A5B55).copy(alpha = 0.10f)
}

/** 选中胶囊等小面积的玻璃底色。 */
@Composable
fun glassPillBrush(selected: Boolean): Brush {
    val dark = isGlassDark()
    val primary = MaterialTheme.colorScheme.primary
    return remember(dark, selected, primary) {
        when {
            selected -> Brush.horizontalGradient(
                listOf(primary.copy(alpha = 0.90f), primary.copy(alpha = 0.74f))
            )
            dark -> Brush.horizontalGradient(
                listOf(Color.White.copy(alpha = 0.10f), Color.White.copy(alpha = 0.04f))
            )
            else -> Brush.horizontalGradient(
                listOf(Color.White.copy(alpha = 0.62f), Color.White.copy(alpha = 0.34f))
            )
        }
    }
}
