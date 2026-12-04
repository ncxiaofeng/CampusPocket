package com.ecut.campuspocket.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Assignment
import androidx.compose.material.icons.automirrored.outlined.DirectionsRun
import androidx.compose.material.icons.automirrored.outlined.EventNote
import androidx.compose.material.icons.outlined.AccountBalanceWallet
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.Assessment
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Business
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Campaign
import androidx.compose.material.icons.outlined.Chair
import androidx.compose.material.icons.outlined.CreditCard
import androidx.compose.material.icons.outlined.HowToReg
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.LocalLaundryService
import androidx.compose.material.icons.outlined.LocalLibrary
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.PrivacyTip
import androidx.compose.material.icons.outlined.School
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.SystemUpdateAlt
import androidx.compose.material.icons.outlined.VpnKey
import androidx.compose.material.icons.outlined.WaterDrop
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 全局液态玻璃卡片：纯 Canvas 零模糊 Pass 的液态玻璃板渲染。
 *
 * containerColor 传入默认 surface 时使用玻璃质感；
 * 业务传了自定义色（提醒卡 / 品牌卡）时保留该色调并叠加透明度。
 *
 * 性能（120Hz 止血）：这里**刻意不再使用 `hazeEffect`**。每张卡片各挂一层真背景模糊，
 * 滚动时每个高刷帧都要重新采样整屏内容做高斯模糊，真机上直接表现为掉帧。
 * 改用纯解析的液态玻璃板（做减法后的极简光学层）：
 * - 极薄低饱和深蓝灰玻璃体 [glassBodyBrush]（深色去灰闷，更清澈通透）；
 * - 外圈仅 0.6dp、亮度很低的对角菲涅耳亮边 [glassCardRimBrush]，不再有厚重白框；
 * - 极简 [GlassOverlay]（单层顶部漫反射 + 一圈 0.5dp 内折射轮廓）
 *   + 内圈软暗影 [GlassCardOptics]，保留玻璃板厚度；
 * - 迎光边缘随天气光源与陀螺仪倾角流动的克制镜面扫光（alpha ≤ 0.22）。
 *
 * 同时通过 [LocalWeatherCardRegistry] 上报自身位置（普通 `ConcurrentHashMap`，
 * 不参与组合快照），供 [WeatherForegroundOverlay] 做雨雪落点/积雪/光束等物理交互。
 */
@Composable
fun AppCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    containerColor: Color = MaterialTheme.colorScheme.surface,
    contentPadding: Dp = 18.dp,
    content: @Composable () -> Unit
) {
    val shape = RoundedCornerShape(AppCardShapeRadius)
    val dark = isGlassDark()
    val usesDefault = containerColor == MaterialTheme.colorScheme.surface
    val tint = if (usesDefault) Color.Transparent else containerColor.copy(alpha = 0.72f)
    val rimBrush = glassCardRimBrush()
    val border = remember(rimBrush) { BorderStroke(CardFresnelWidth, rimBrush) }
    val colors = CardDefaults.cardColors(containerColor = Color.Transparent)
    val elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)

    // 卡片碰撞注册表：稳定整数 ID + 位置上报，滚动期间不触发任何重组。
    val registry = LocalWeatherCardRegistry.current
    val cardId = remember(registry) { WeatherCardBoundsRegistry.nextCardId() }
    DisposableEffect(registry, cardId) {
        onDispose { registry?.remove(cardId) }
    }

    val shadowed = modifier.shadow(
        elevation = if (dark) 8.dp else 14.dp,
        shape = shape,
        clip = false,
        ambientColor = glassShadowColor(),
        spotColor = glassShadowColor()
    )
    val tracked = if (registry != null) {
        shadowed.onGloballyPositioned { coords ->
            registry.update(cardId, coords.boundsInRoot())
        }
    } else {
        shadowed
    }

    val inner: @Composable () -> Unit = {
        Box(Modifier.fillMaxWidth()) {
            // 背景层：纯解析玻璃板着色 + 立体光学层，全程无模糊 Pass。
            Box(
                Modifier
                    .matchParentSize()
                    .background(glassBodyBrush())
                    .background(tint)
            ) {
                GlassOverlay(Modifier.matchParentSize())
                GlassCardOptics(Modifier.matchParentSize())
            }
            // 锐利菲涅耳描边由外层 Card 的 BorderStroke 提供（在着色层之外，保持锐利）。
            Box(Modifier.padding(contentPadding)) { content() }
        }
    }

    // 关键（深色模式止血）：这里**绝不再使用 `Card(onClick = ...)`**。
    // Material3 的可点击 Card 会自带 `LocalIndication`（默认是矩形 ripple），
    // 深色玻璃卡片上表现为点击/聚焦时突然冒出一块直角白块，与圆角玻璃完全割裂。
    // 改为「不可点击 Card + 自挂 clickable(indication = null)」：
    // - 先 clip 成同一圆角，命中区/绘制区域都与玻璃板一致，四角不再画出直角；
    // - 关闭默认指示器，静止/聚焦/按下都不再绘制任何白色矩形或水波纹；
    // - 仅用 0.985f 弹性微缩作为按压反馈，保持液态玻璃的轻盈感。
    if (onClick != null) {
        val interaction = remember { MutableInteractionSource() }
        val pressed by interaction.collectIsPressedAsState()
        val scale by animateFloatAsState(
            targetValue = if (pressed) 0.985f else 1f,
            animationSpec = spring(dampingRatio = 0.62f, stiffness = 620f),
            label = "appCardPressScale"
        )
        Card(
            modifier = tracked
                .clip(shape)
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }
                .clickable(
                    interactionSource = interaction,
                    indication = null,
                    role = Role.Button,
                    onClick = onClick
                ),
            shape = shape,
            colors = colors,
            elevation = elevation,
            border = border
        ) {
            inner()
        }
    } else {
        Card(
            modifier = tracked,
            shape = shape,
            colors = colors,
            elevation = elevation,
            border = border
        ) {
            inner()
        }
    }
}

@Composable
fun SectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    action: String? = null,
    onAction: (() -> Unit)? = null
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onBackground
        )
        Spacer(Modifier.weight(1f))
        if (action != null) {
            Text(
                text = action,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .then(
                        if (onAction != null) {
                            // 同上：显式圆角 + 关闭默认指示器，避免深色下露出直角白块。
                            Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    onClick = onAction
                                )
                        } else {
                            Modifier
                        }
                    )
                    .padding(vertical = 4.dp)
            )
        }
    }
}

/**
 * 服务图标映射。任何未知标识都会回退到通用图标，
 * 不再把单个汉字当作图标绘制。
 */
private fun serviceIcon(text: String): ImageVector = when (text) {
    "洗" -> Icons.Outlined.LocalLaundryService
    "水" -> Icons.Outlined.WaterDrop
    "电" -> Icons.Outlined.Bolt
    "卡" -> Icons.Outlined.CreditCard
    "图" -> Icons.Outlined.LocalLibrary
    "教" -> Icons.Outlined.School
    "告" -> Icons.Outlined.Campaign
    "厅" -> Icons.Outlined.Business
    "绩" -> Icons.Outlined.Assessment
    "考" -> Icons.AutoMirrored.Outlined.EventNote
    "课" -> Icons.Outlined.CalendarMonth
    "零" -> Icons.Outlined.Shield
    "隧" -> Icons.Outlined.VpnKey
    "同" -> Icons.Outlined.Sync
    "跑" -> Icons.AutoMirrored.Outlined.DirectionsRun
    "隐" -> Icons.Outlined.PrivacyTip
    "余", "钱" -> Icons.Outlined.AccountBalanceWallet
    "账" -> Icons.Outlined.AccountCircle
    "锁" -> Icons.Outlined.Lock
    "学", "习" -> Icons.Outlined.School
    "铃" -> Icons.Outlined.NotificationsActive
    "签" -> Icons.Outlined.HowToReg
    "作" -> Icons.AutoMirrored.Outlined.Assignment
    "注" -> Icons.Outlined.Info
    "更" -> Icons.Outlined.SystemUpdateAlt
    "座" -> Icons.Outlined.Chair
    "关" -> Icons.Outlined.Info
    "C" -> Icons.Outlined.Info
    else -> Icons.Outlined.Apps
}

@Composable
fun IconBadge(
    icon: ImageVector,
    color: Color,
    size: Dp = 38.dp,
    modifier: Modifier = Modifier
) {
    // 粉彩色直接当图标色在浅色玻璃上太淡；浅色主题下把前景压深一档。
    val iconTint = if (!isGlassDark() && color.luminance() > 0.62f) {
        lerp(color, Color(0xFF123B36), 0.58f)
    } else {
        color
    }
    Box(
        modifier = modifier
            .size(size)
            .background(
                brush = Brush.linearGradient(
                    listOf(color.copy(alpha = 0.20f), color.copy(alpha = 0.10f))
                ),
                shape = RoundedCornerShape(size * 0.32f)
            )
            .border(
                width = 1.dp,
                brush = Brush.linearGradient(
                    listOf(Color.White.copy(alpha = 0.55f), Color.White.copy(alpha = 0.08f))
                ),
                shape = RoundedCornerShape(size * 0.32f)
            ),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = iconTint,
            modifier = Modifier.size(size * 0.56f)
        )
    }
}

@Composable
fun IconBadge(
    text: String,
    color: Color,
    size: Dp = 38.dp,
    modifier: Modifier = Modifier
) {
    IconBadge(
        icon = serviceIcon(text),
        color = color,
        size = size,
        modifier = modifier
    )
}

@Composable
fun StatusDot(
    color: Color,
    modifier: Modifier = Modifier,
    size: Dp = 7.dp
) {
    Box(
        modifier = modifier
            .size(size)
            .background(color, CircleShape)
    )
}

/**
 * 7 天微型柱状图。
 */
@Composable
fun MiniBarChart(
    values: List<Float>,
    labels: List<String>,
    modifier: Modifier = Modifier,
    highlightLast: Boolean = true
) {
    val primary = MaterialTheme.colorScheme.primary
    val base = MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)
    val baseline = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.8f)
    Column(modifier = modifier.fillMaxWidth()) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(104.dp)
        ) {
            if (values.isEmpty()) return@Canvas
            val slot = size.width / values.size
            val barWidth = slot * 0.42f
            val maxValue = values.maxOrNull()?.coerceAtLeast(0.1f) ?: 1f
            // 基线
            drawLine(
                color = baseline,
                start = Offset(0f, size.height - 1f),
                end = Offset(size.width, size.height - 1f),
                strokeWidth = 1.5f
            )
            values.forEachIndexed { index, value ->
                val ratio = (value / maxValue).coerceIn(0.04f, 1f)
                val barHeight = size.height * 0.82f * ratio
                val left = slot * index + (slot - barWidth) / 2f
                val isLast = index == values.lastIndex
                val color = if (isLast && highlightLast) primary else base
                drawRoundRect(
                    color = color,
                    topLeft = Offset(left, size.height - barHeight),
                    size = Size(barWidth, barHeight),
                    cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
                )
                if (isLast && highlightLast) {
                    drawCircle(
                        color = lerp(primary, Color.White, 0.55f),
                        radius = barWidth * 0.16f,
                        center = Offset(left + barWidth / 2f, size.height - barHeight - 8.dp.toPx())
                    )
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            labels.forEachIndexed { index, label ->
                Text(
                    text = label,
                    modifier = Modifier.weight(1f),
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (index == labels.lastIndex) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = 1
                )
            }
        }
    }
}

/**
 * 可选中的胶囊标签，用于日期 / 校区 / 节次等筛选。
 */
@Composable
fun ChoiceChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val foreground = if (selected) {
        MaterialTheme.colorScheme.onPrimary
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    val shape = RoundedCornerShape(14.dp)
    Box(
        modifier = modifier
            .background(glassPillBrush(selected), shape)
            .border(1.dp, glassBorderBrush(), shape)
            // 先裁圆角再挂无指示器点击：深色下不再出现直角白水波。
            .clip(shape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 13.dp, vertical = 8.dp)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = foreground,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
        )
    }
}

@Composable
fun ThinDivider(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f))
    )
}

@Composable
fun ValueWithUnit(
    value: String,
    unit: String,
    modifier: Modifier = Modifier,
    valueColor: Color = MaterialTheme.colorScheme.onSurface
) {
    Row(modifier = modifier, verticalAlignment = Alignment.Bottom) {
        Text(
            text = value,
            style = MaterialTheme.typography.headlineMedium,
            color = valueColor
        )
        Spacer(Modifier.width(4.dp))
        Text(
            text = unit,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 4.dp)
        )
    }
}
