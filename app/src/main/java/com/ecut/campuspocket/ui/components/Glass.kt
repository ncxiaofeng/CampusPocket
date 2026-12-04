package com.ecut.campuspocket.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.unit.dp
import com.ecut.campuspocket.ui.theme.GlowBlue
import com.ecut.campuspocket.ui.theme.GlowTeal
import com.ecut.campuspocket.ui.theme.GlowViolet

/** 锐利菲涅耳高光描边宽度：统一 0.75dp，画在模糊 / 着色层之外保持锐利。 */
internal val FresnelBorderWidth = 0.75.dp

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

/** 玻璃卡片的底色渐变：更通透的对角折射层，自然透出背后的动态天气氛围。 */
@Composable
fun glassBodyBrush(tinted: Boolean = false): Brush {
    val dark = isGlassDark()
    // MaterialTheme 读取必须发生在 remember 计算块之外。
    val primary = MaterialTheme.colorScheme.primary
    return remember(dark, tinted, primary) {
        if (dark) {
            Brush.linearGradient(
                listOf(
                    Color(0xFF21373C).copy(alpha = 0.46f),
                    Color(0xFF132227).copy(alpha = 0.28f),
                    Color(0xFF192B33).copy(alpha = 0.36f)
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
 * 液态玻璃立体光学覆层：
 * - 顶部柔和弧形镜面漫反射；
 * - 整圈 0.9dp 内发光折射轮廓（Inset Specular Rim）；
 * - 上沿主高光条 + 底部微弱厚度折射影。
 */
@Composable
fun GlassOverlay(modifier: Modifier = Modifier) {
    val dark = isGlassDark()
    // 尺寸无关的渐变统一缓存，避免每帧 Draw 阶段重新分配 Brush。
    val topSheen = remember(dark) {
        Brush.verticalGradient(
            0f to Color.White.copy(alpha = if (dark) 0.14f else 0.36f),
            0.28f to Color.White.copy(alpha = if (dark) 0.04f else 0.10f),
            0.55f to Color.Transparent,
            1f to Color.Transparent
        )
    }
    val innerRim = remember(dark) {
        Brush.verticalGradient(
            colors = listOf(
                Color.White.copy(alpha = if (dark) 0.22f else 0.68f),
                Color.Transparent,
                Color.White.copy(alpha = if (dark) 0.10f else 0.30f)
            )
        )
    }
    val dispersionRim = remember(dark) {
        Brush.linearGradient(
            colors = listOf(
                GlowTeal.copy(alpha = if (dark) 0.16f else 0.24f),
                Color.Transparent,
                GlowViolet.copy(alpha = if (dark) 0.12f else 0.18f)
            )
        )
    }
    Canvas(modifier = modifier) {
        val cornerPx = 25.dp.toPx()
        // 1. 顶部液态玻璃漫反射高光渐变
        drawRect(brush = topSheen)
        // 2. 左上角柔和曲面光斑（模拟凸面玻璃折射）
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    Color.White.copy(alpha = if (dark) 0.10f else 0.32f),
                    Color.Transparent
                ),
                center = Offset(size.width * 0.18f, -size.height * 0.15f),
                radius = size.width * 0.58f
            ),
            radius = size.width * 0.58f,
            center = Offset(size.width * 0.18f, -size.height * 0.15f)
        )
        // 3. 内圈极细高光折射轮廓，增强玻璃厚度感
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
            style = Stroke(width = 0.9.dp.toPx())
        )
        // 3b. 内圈更细的色散轮廓：青→紫的极淡过渡，模拟玻璃边缘的光谱分离
        drawRoundRect(
            brush = dispersionRim,
            topLeft = Offset(inset + 1.dp.toPx(), inset + 1.dp.toPx()),
            size = Size(
                (innerSize.width - 2.dp.toPx()).coerceAtLeast(1f),
                (innerSize.height - 2.dp.toPx()).coerceAtLeast(1f)
            ),
            cornerRadius = CornerRadius(cornerPx, cornerPx),
            style = Stroke(width = 0.5.dp.toPx())
        )
        // 4. 顶部沿边缘的锐利镜面高光线
        drawLine(
            color = Color.White.copy(alpha = if (dark) 0.34f else 0.92f),
            start = Offset(size.width * 0.08f, 1.4.dp.toPx()),
            end = Offset(size.width * 0.56f, 1.4.dp.toPx()),
            strokeWidth = 1.3.dp.toPx(),
            cap = StrokeCap.Round
        )
        // 5. 底部细微厚度暗影
        drawLine(
            color = Color.Black.copy(alpha = if (dark) 0.26f else 0.055f),
            start = Offset(size.width * 0.16f, size.height - 1.dp.toPx()),
            end = Offset(size.width * 0.92f, size.height - 1.dp.toPx()),
            strokeWidth = 1.dp.toPx(),
            cap = StrokeCap.Round
        )
    }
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
