package com.ecut.campuspocket.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ecut.campuspocket.ui.liquid.LiquidGlassTier
import com.ecut.campuspocket.ui.liquid.LiquidGlassTokens
import com.ecut.campuspocket.ui.liquid.LocalLiquidGlassQuality
import com.ecut.campuspocket.ui.liquid.liquidPressFeedback

/**
 * 全局液态玻璃卡片：纯 Canvas 零模糊 Pass 的液态玻璃板渲染。
 *
 * containerColor 传入默认 surface 时使用玻璃质感；
 * 业务传了自定义色（提醒卡 / 品牌卡）时保留该色调并叠加透明度。
 *
 * 材质分级（三档画质统一，v3）：
 * - 光学参数唯一来自 [LiquidGlassTokens.resolve]`(CONTENT_CARD, quality, dark)`；
 * - **红线**：内容卡片在任何档位下都不实时模糊、不 AGSL 折射、不挂硬件投影；
 * - **纵向渐变透光玻璃**：浅色 `White 0.68 → 0.50` / 深色 `#1E2533 0.62 → #141923 0.48`
 *   （REDUCED 略微加厚兜底），与底部实时模糊玻璃形成强烈虚实反差；
 * - 唯一一圈 `1dp` 对角微光描边：左上迎光面 → 中段透明 → 右下背光面，
 *   与 [com.ecut.campuspocket.ui.liquid.LiquidGlassSurface] 保持同一套视觉语言；
 * - **单一 `Box` + 单次 `drawWithCache`**：不再套 Material `Card(border = ...)` +
 *   内部 `GlassOverlay` 双层叠画，彻底消除卡片顶部外侧那条「悬空错位细白弧线」。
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
    val quality = LocalLiquidGlassQuality.current
    val dark = isGlassDark()
    val spec = remember(quality, dark) {
        LiquidGlassTokens.resolve(
            tier = LiquidGlassTier.CONTENT_CARD,
            quality = quality,
            isDark = dark
        )
    }
    val usesDefault = containerColor == MaterialTheme.colorScheme.surface
    val tint = if (usesDefault) Color.Transparent else containerColor.copy(alpha = 0.72f)
    // v3：纵向渐变透光玻璃的唯一真源（浅色 White 0.68 → 0.50 / 深色 #1E2533 0.62 → #141923 0.48）。
    val fillTop = spec.fillTopColor
    val fillBottom = spec.fillBottomColor
    // 对角微光描边与 LiquidGlassSurface / GlassCard 同源：左上迎光面 → 中段透明 → 右下背光面。
    val rimTop = spec.borderTopLeftColor
    val rimBottom = spec.borderBottomRightColor

    // 卡片碰撞注册表：稳定整数 ID + 位置上报，滚动期间不触发任何重组。
    val registry = LocalWeatherCardRegistry.current
    val cardId = remember(registry) { WeatherCardBoundsRegistry.nextCardId() }
    DisposableEffect(registry, cardId) {
        onDispose { registry?.remove(cardId) }
    }

    val tracked = if (registry != null) {
        modifier.onGloballyPositioned { coords ->
            registry.update(cardId, coords.boundsInRoot())
        }
    } else {
        modifier
    }

    // 关键（P3 止血）：**不再**套 Material `Card(border = ...)` + 内部 `GlassOverlay` 双层叠画。
    // 旧结构里 `Card` 的 `BorderStroke` 与外层 `clip` / 内层 `background` 在圆角处不同源，
    // 真机表现为卡片顶部外侧一条「悬空错位的细白弧线」。v3 改为：
    // 单一 `Box` + `clip(shape)` + 单次 `drawWithCache`：背景纵向渐变 + 唯一一圈 1dp 对角描边。
    // 同时**零 `Modifier.shadow` / 零 `hazeEffect` / 零 `blur` / 零 `RuntimeShader`**（P5 稳帧红线）。
    //
    // 关键（深色模式止血）：**绝不使用 `Card(onClick = ...)`**。
    // Material3 的可点击 Card 会自带 `LocalIndication`（默认是矩形 ripple），
    // 深色玻璃卡片上表现为点击/聚焦时突然冒出一块直角白块，与圆角玻璃完全割裂。
    // 改用「无 Card + 全局液态按压反馈 `liquidPressFeedback`」：
    // - **`liquidPressFeedback` 必须挂在 `clip` 之前**：它是 1.02f 的 graphicsLayer 缩放，
    //   挂在里面只会缩放内容、不缩放背景渐变，按下去会「内容放大、玻璃板不动」；
    // - 1.02f 是克制的大卡缩放：大卡片放大到 1.06f 会撞到相邻卡片边缘；
    // - **列表滚动兼容红线**：`cancelOnDrag = true` —— 纵向拖动一旦越过 touchSlop
    //   立即取消按压且不消费事件，`LazyColumn` 的滚动绝不会被卡片按压手势阻滞。
    val interaction = if (onClick != null) {
        tracked.liquidPressFeedback(
            pressedScale = 1.02f,
            cancelOnDrag = true,
            onClick = onClick
        )
    } else {
        tracked
    }

    val decorated = interaction
        .clip(shape)
        .drawWithCache {
            val fill = Brush.verticalGradient(listOf(fillTop, fillBottom))
            val rim = Brush.linearGradient(
                colors = listOf(rimTop, Color.Transparent, rimBottom),
                start = Offset.Zero,
                end = Offset(size.width, size.height)
            )
            val cornerPx = AppCardShapeRadius.toPx()
            val strokeWidthPx = AppCardBorderWidth.toPx()
            onDrawWithContent {
                drawRect(brush = fill)
                // 业务自定义底色（提醒卡 / 品牌卡）叠在玻璃渐变之上，保留原有色调识别。
                if (tint != Color.Transparent) {
                    drawRect(color = tint)
                }
                drawContent()
                // 唯一一圈贴边 1dp 对角描边（在内容之后绘制，保证边缘锐利不被内容压住）。
                drawRoundRect(
                    brush = rim,
                    cornerRadius = CornerRadius(cornerPx, cornerPx),
                    style = Stroke(width = strokeWidthPx)
                )
            }
        }

    Box(modifier = decorated) {
        Box(Modifier.fillMaxWidth().padding(contentPadding)) { content() }
    }
}

/** 内容卡片唯一一圈贴边对角描边宽度（v3 固定 1dp）。 */
private val AppCardBorderWidth = 1.dp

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
