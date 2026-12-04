package com.ecut.campuspocket.ui.components

import android.graphics.RenderEffect as AndroidRenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ecut.campuspocket.ui.theme.ActionGreen
import com.ecut.campuspocket.ui.theme.ActionGreenDeep
import com.ecut.campuspocket.ui.theme.GlowTeal
import com.ecut.campuspocket.ui.theme.GlowViolet
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 可复用的底部 Tab 数据。
 *
 * 组件不关心路由；调用方根据 index 切页即可。
 */
data class LiquidGlassTabItem(
    val label: String,
    val icon: ImageVector,
    val selectedIcon: ImageVector
)

// ===== 分离式双玻璃岛布局常量 =====
// 左侧主 Tab 玻璃胶囊：60dp 高、30dp 圆角、占主宽度；
// 右侧独立圆形玻璃 `+` 岛：58dp 正圆，与胶囊共处同一个 Row，间距 10dp。
private val BarHeight = 60.dp
private val BarCorner = 30.dp
private val AddIslandSize = 58.dp
private val IslandGap = 10.dp
private val BarHorizontalMargin = 16.dp
private val BarBottomGap = 10.dp
private val RowHorizontalPadding = 6.dp
private val IslandShadowElevation = 16.dp

/** 深色模式下 `+` 图标使用的高对比品牌浅绿。 */
private val AddIconGreenDark = Color(0xFF5BE39B)

/** 边缘弧面宽度（dp）：按 `LocalDensity` 换算成 px，保证不同 dpi 下折射带视觉宽度一致。 */
private val LensEdgeWidth = 14.dp

/** 折射强度（dp）：同步按密度换算，高 dpi 屏上边缘拉弯幅度与低 dpi 屏相当。 */
private val LensRefractStrength = 12.dp

/** API 33+ 背景采样层的模糊半径：从 16dp 降到 8dp，保留清晰轮廓供边缘折射拉弯。 */
private val LensBlurRadius = 8.dp

/** API 31–32 无折射补偿，模糊半径略大一些。 */
private val FallbackBlurRadius = 18.dp

/** RGB 色散系数：拉大到 1.18 / 1.0 / 0.82，边缘色散更明显、更像真玻璃。 */
private const val LensDispersionR = 1.18f
private const val LensDispersionG = 1.0f
private const val LensDispersionB = 0.82f

/** 边缘菲涅耳镜面亮边强度：左上迎光更强，右下背光稍弱（整体压低，收敛刺眼白边）。 */
private const val LensRimLightDark = 0.26f
private const val LensRimLightBright = 0.10f

/** 底栏布局占用的高度（不含系统导航栏安全区）。 */
val LiquidGlassBottomBarHeight: Dp = BarHeight + BarBottomGap

/**
 * 页面滚动内容需要预留的底部空间。
 */
@Composable
fun liquidGlassBottomBarContentInset(): Dp {
    val navBar = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    return LiquidGlassBottomBarHeight + navBar + 16.dp
}

/**
 * 真实背景采样状态。
 */
class LiquidGlassBackdropState internal constructor(
    internal val layer: GraphicsLayer
) {
    internal var sourceOrigin by mutableStateOf(Offset.Zero)
}

@Composable
fun rememberLiquidGlassBackdropState(): LiquidGlassBackdropState {
    val layer = rememberGraphicsLayer()
    return remember(layer) { LiquidGlassBackdropState(layer) }
}

/**
 * 给页面内容加上这个 Modifier，内容就会被记录到 [state]。
 */
fun Modifier.liquidGlassBackdropSource(state: LiquidGlassBackdropState): Modifier =
    this
        .onGloballyPositioned { coordinates ->
            state.sourceOrigin = coordinates.positionInRoot()
        }
        .drawWithContent {
            val layerSize = IntSize(
                size.width.roundToInt(),
                size.height.roundToInt()
            )
            state.layer.record(
                density = this,
                layoutDirection = layoutDirection,
                size = layerSize
            ) {
                this@drawWithContent.drawContent()
            }
            drawContent()
        }

/**
 * 液态玻璃悬浮底栏 —— 分离式双玻璃岛（左侧 4 Tab 主胶囊 + 右侧独立圆形 `+` 岛）。
 *
 * 光学管线（严格按 API 级别分级，防崩防重影）：
 * - API 33+：背景采样层串联 `BlurEffect(16.dp)` 与轻量 AGSL `RuntimeShader`
 *   （SDF 圆角矩形边缘弧面折射 + 微弱 RGB 色散 + 边缘菲涅耳提亮）；
 * - API 31–32：只用 `BlurEffect(18.dp)`；
 * - API 26–30：跳过未模糊的 `drawLayer`，回退半透明渐变玻璃，彻底消除文字重影。
 *
 * 交互：
 * - 无 Material 灰色 Ripple 阴影；
 * - 触摸按下时立刻浮起液态玻璃滑块，并可左右自由拖动；
 * - 滑块所到之处实时高亮下方 Tab 图标与文字并伴随细腻触觉反馈；
 * - 松手后弹簧吸附至目标 Tab 并切换页面；
 * - 右侧 `+` 岛保留 0.92f 弹性缩放点击反馈。
 */
@Composable
fun LiquidGlassBottomBar(
    tabs: List<LiquidGlassTabItem>,
    selectedIndex: Int,
    onTabSelected: (Int) -> Unit,
    onCenterClick: () -> Unit,
    modifier: Modifier = Modifier,
    backdrop: LiquidGlassBackdropState? = null
) {
    val dark = isGlassDark()
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    // 两座玻璃岛各持一个 RuntimeShader 实例：同一帧内两层的 uniform 互不覆盖。
    val tabLensShader = rememberLiquidGlassLensShader()
    val addLensShader = rememberLiquidGlassLensShader()

    // 避免 pointerInput 闭包长期捕获冷启动时的旧 selectedIndex（会导致切去别页后点不回首页）。
    val currentSelectedIndex by rememberUpdatedState(selectedIndex)
    val currentOnTabSelected by rememberUpdatedState(onTabSelected)

    var barWidthPx by remember { mutableFloatStateOf(0f) }
    var isTouching by remember { mutableStateOf(false) }
    var hoveredIndex by remember { mutableIntStateOf(selectedIndex) }
    var sliderInitialized by remember { mutableStateOf(false) }

    val padPx = with(density) { RowHorizontalPadding.toPx() }

    val layoutMetrics = remember(barWidthPx, tabs.size, padPx) {
        computeTabMetrics(
            totalWidth = barWidthPx,
            tabCount = tabs.size,
            horizontalPadding = padPx
        )
    }

    // 滑块位置与拉伸仅在 graphicsLayer 绘制阶段读取，拖动与动画期间 0 次重组、满帧跟手。
    val sliderCenterX = remember { Animatable(0f) }
    val stretchAnim = remember { Animatable(0f) }
    val dragPositionPx = remember { mutableFloatStateOf(0f) }
    val dragStretchRaw = remember { mutableFloatStateOf(0f) }
    val isDraggingRaw = remember { mutableStateOf(false) }

    // 外部 selectedIndex 变化（或首次量出宽度）时，平滑滑移到对应 Tab 中心。
    LaunchedEffect(selectedIndex, layoutMetrics) {
        if (!isTouching && layoutMetrics != null && selectedIndex in tabs.indices) {
            hoveredIndex = selectedIndex
            val targetX = layoutMetrics.centerOf(selectedIndex)
            if (!sliderInitialized) {
                sliderCenterX.snapTo(targetX)
                sliderInitialized = true
            } else {
                sliderCenterX.animateTo(
                    targetValue = targetX,
                    animationSpec = spring(
                        dampingRatio = 0.78f,
                        stiffness = 260f
                    )
                )
            }
        }
    }

    // 用 State 对象传入 graphicsLayer，避免动画每帧触发底栏重组。
    val pillScaleState = animateFloatAsState(
        targetValue = if (isTouching) 1.11f else 1.0f,
        animationSpec = spring(
            dampingRatio = 0.76f,
            stiffness = 280f
        ),
        label = "liquidPillScale"
    )
    val pillAlphaState = animateFloatAsState(
        targetValue = if (isTouching) 1f else 0.62f,
        animationSpec = spring(
            dampingRatio = 0.88f,
            stiffness = 260f
        ),
        label = "liquidPillAlpha"
    )

    val activeIndex = if (isTouching) hoveredIndex else selectedIndex

    Row(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(
                start = BarHorizontalMargin,
                end = BarHorizontalMargin,
                bottom = BarBottomGap
            )
            .height(BarHeight),
        horizontalArrangement = Arrangement.spacedBy(IslandGap),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // ===== 左侧：4 Tab 液态玻璃主胶囊 =====
        LiquidGlassIsland(
            shape = RoundedCornerShape(BarCorner),
            cornerRadius = BarCorner,
            dark = dark,
            backdrop = backdrop,
            lensShader = tabLensShader,
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .onSizeChanged { size -> barWidthPx = size.width.toFloat() }
                .pointerInput(tabs.size, layoutMetrics) {
                    val metrics = layoutMetrics ?: return@pointerInput
                    val dragThresholdPx = with(density) { 4.dp.toPx() }
                    var activeAnimJob: Job? = null
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val downX = down.position.x

                        activeAnimJob?.cancel()
                        val clampedStart = metrics.clampSliderX(downX)
                        val initialIdx = metrics.nearestTabIndex(clampedStart)
                        hoveredIndex = initialIdx
                        isTouching = true
                        isDraggingRaw.value = false
                        dragPositionPx.floatValue = clampedStart
                        dragStretchRaw.floatValue = 0f
                        if (!sliderInitialized) {
                            sliderInitialized = true
                            activeAnimJob = scope.launch { sliderCenterX.snapTo(clampedStart) }
                        } else {
                            // 按下其他 Tab 时先柔和滑向按压点，避免突兀瞬移。
                            activeAnimJob = scope.launch {
                                sliderCenterX.animateTo(
                                    targetValue = clampedStart,
                                    animationSpec = spring(
                                        dampingRatio = 0.82f,
                                        stiffness = 320f
                                    )
                                )
                            }
                        }

                        var targetIdx = initialIdx
                        var lastX = downX
                        var dragging = false
                        var smoothStretch = 0f
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id }
                                ?: event.changes.firstOrNull()
                                ?: break
                            if (!change.pressed) {
                                break
                            }
                            val currentX = change.position.x
                            val deltaX = currentX - lastX
                            lastX = currentX
                            if (!dragging && abs(currentX - downX) >= dragThresholdPx) {
                                dragging = true
                                activeAnimJob?.cancel()
                                isDraggingRaw.value = true
                            }
                            if (dragging) {
                                val clamped = metrics.clampSliderX(currentX)
                                // 拖动时直接写绘制层状态，不启协程、不触发重组，1:1 零延迟紧跟手指。
                                dragPositionPx.floatValue = clamped
                                val instantStretch = (abs(deltaX) / 24f).coerceIn(0f, 0.14f)
                                smoothStretch = smoothStretch * 0.72f + instantStretch * 0.28f
                                dragStretchRaw.floatValue = smoothStretch

                                val nextIdx = metrics.nearestTabIndex(clamped)
                                if (nextIdx != targetIdx) {
                                    targetIdx = nextIdx
                                    hoveredIndex = nextIdx
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                }
                            }
                            change.consume()
                        }

                        isTouching = false
                        activeAnimJob?.cancel()
                        val finalCenter = metrics.centerOf(targetIdx)
                        val releaseX = if (dragging) dragPositionPx.floatValue else sliderCenterX.value
                        val releaseStretch = if (dragging) dragStretchRaw.floatValue else stretchAnim.value
                        activeAnimJob = scope.launch {
                            if (dragging) {
                                sliderCenterX.snapTo(releaseX)
                                isDraggingRaw.value = false
                            }
                            sliderCenterX.animateTo(
                                targetValue = finalCenter,
                                animationSpec = spring(
                                    dampingRatio = 0.78f,
                                    stiffness = 260f
                                )
                            )
                        }
                        scope.launch {
                            if (dragging) {
                                stretchAnim.snapTo(releaseStretch)
                            }
                            stretchAnim.animateTo(
                                targetValue = 0f,
                                animationSpec = spring(
                                    dampingRatio = 0.72f,
                                    stiffness = 280f
                                )
                            )
                        }
                        if (targetIdx != currentSelectedIndex) {
                            currentOnTabSelected(targetIdx)
                        }
                    }
                }
        ) {
            // 液态玻璃可滑动透镜滑块（GPU 图层平移，0 重组满帧跟手）。
            if (layoutMetrics != null && sliderInitialized) {
                val minPillWidthPx = with(density) { 52.dp.toPx() }
                val pillWidthPx = (layoutMetrics.tabWidth - with(density) { 8.dp.toPx() })
                    .coerceAtLeast(minPillWidthPx)
                val pillHeightDp = BarHeight - 14.dp
                val pillWidthDp = with(density) { pillWidthPx.toDp() }

                LiquidGlassLensPill(
                    dark = dark,
                    isTouching = isTouching,
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .width(pillWidthDp)
                        .height(pillHeightDp)
                        .graphicsLayer {
                            val scale = pillScaleState.value
                            val centerX = if (isDraggingRaw.value) {
                                dragPositionPx.floatValue
                            } else {
                                sliderCenterX.value
                            }
                            val stretch = if (isDraggingRaw.value) {
                                dragStretchRaw.floatValue
                            } else {
                                stretchAnim.value
                            }
                            translationX = centerX - pillWidthPx / 2f
                            alpha = pillAlphaState.value
                            scaleX = scale * (1f + stretch)
                            scaleY = scale * (1f - stretch * 0.45f)
                        }
                )
            }

            // Tab：4 个 Tab 均分左侧主胶囊宽度；无 Ripple 阴影，状态实时响应滑块位置。
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = RowHorizontalPadding),
                verticalAlignment = Alignment.CenterVertically
            ) {
                tabs.forEachIndexed { index, tab ->
                    LiquidGlassTab(
                        item = tab,
                        selected = index == activeIndex,
                        emphasized = isTouching && index == activeIndex,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // ===== 右侧：独立圆形液态玻璃 `+` 岛 =====
        LiquidGlassAddIsland(
            dark = dark,
            backdrop = backdrop,
            lensShader = addLensShader,
            onClick = onCenterClick
        )
    }
}

/**
 * 单座液态玻璃岛的光学渲染管线。
 *
 * 图层顺序（自下而上）：
 * 1. 真实背景采样层：API 31+ 才绘制（未模糊的 `drawLayer` 在 API 26–30 会造成文字重影，直接跳过）；
 * 2. 极薄光学着色：只做轻微调色 / 提亮，不盖住真实采样；
 * 3. 0.65dp 锐利菲涅耳描边：画在模糊 / 着色层之外，永远保持锐利高光（透明度已压低）。
 */
@Composable
private fun LiquidGlassIsland(
    shape: Shape,
    cornerRadius: Dp,
    dark: Boolean,
    backdrop: LiquidGlassBackdropState?,
    lensShader: LiquidGlassLensShader?,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    val density = LocalDensity.current
    val tint = remember(dark) { islandTintBrush(dark) }
    val fresnel = remember(dark) { islandFresnelBrush(dark) }
    val cornerPx = remember(density, cornerRadius) { with(density) { cornerRadius.toPx() } }
    // API 33+ 用 8dp（保留清晰轮廓给 AGSL 边缘折射拉弯）；API 31–32 用 18dp 补偿无折射。
    val blurRadiusPx = remember(density) {
        val radius = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            LensBlurRadius
        } else {
            FallbackBlurRadius
        }
        with(density) { radius.toPx() }
    }
    // 折射弧面宽度与强度一律按 LocalDensity 从 dp 换算，不再写死 px。
    val edgeWidth = remember(density) { with(density) { LensEdgeWidth.toPx() } }
    val refractStrength = remember(density) { with(density) { LensRefractStrength.toPx() } }

    var islandOrigin by remember { mutableStateOf(Offset.Zero) }

    Box(
        modifier = modifier
            // 极轻环境阴影（alpha <= 0.12f），彻底移除厚重彩色投影。
            .shadow(
                elevation = IslandShadowElevation,
                shape = shape,
                clip = false,
                ambientColor = Color.Black.copy(alpha = 0.10f),
                spotColor = Color.Black.copy(alpha = 0.12f)
            )
            .onGloballyPositioned { coordinates ->
                islandOrigin = coordinates.positionInRoot()
            }
            .clip(shape)
    ) {
        // 1. 背景采样层：API 31+ 真模糊；API 33+ 再串联轻量 AGSL 透镜折射。
        if (backdrop != null && isGlassBlurSupported()) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .graphicsLayer {
                        val w = size.width
                        val h = size.height
                        if (w > 0f && h > 0f) {
                            renderEffect = buildIslandRenderEffect(
                                widthPx = w,
                                heightPx = h,
                                cornerPx = cornerPx,
                                blurRadiusPx = blurRadiusPx,
                                edgeWidth = edgeWidth,
                                refractStrength = refractStrength,
                                dark = dark,
                                lensShader = lensShader
                            )
                        }
                    }
                    .drawBehind {
                        translate(
                            left = backdrop.sourceOrigin.x - islandOrigin.x,
                            top = backdrop.sourceOrigin.y - islandOrigin.y
                        ) {
                            drawLayer(backdrop.layer)
                        }
                    }
            )
        }

        // 2. 极薄光学着色（压薄），保证真实采样透出来。
        Box(
            Modifier
                .matchParentSize()
                .background(tint)
        )

        // 3. 锐利菲涅耳描边（不在模糊层内，0.65dp 保持锐利且不刺眼）。
        Box(
            Modifier
                .matchParentSize()
                .border(FresnelBorderWidth, fresnel, shape)
        )

        content()
    }
}

/**
 * 右侧独立圆形液态玻璃 `+` 岛：与左侧主胶囊同源背景采样，不使用不透明实心绿底，
 * 图标改用高对比品牌绿，并保留 0.92f 弹性点击缩放反馈。
 */
@Composable
private fun LiquidGlassAddIsland(
    dark: Boolean,
    backdrop: LiquidGlassBackdropState?,
    lensShader: LiquidGlassLensShader?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.92f else 1f,
        animationSpec = spring(
            dampingRatio = 0.56f,
            stiffness = 620f
        ),
        label = "liquidGlassAddScale"
    )
    val iconTint = if (dark) AddIconGreenDark else ActionGreen

    LiquidGlassIsland(
        shape = CircleShape,
        cornerRadius = AddIslandSize / 2,
        dark = dark,
        backdrop = backdrop,
        lensShader = lensShader,
        modifier = modifier
            .size(AddIslandSize)
            // 先裁成圆形再挂点击：命中区与视觉圆球一致，避免四角误触。
            .clip(CircleShape)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = onClick
            )
            .semantics {
                this.role = Role.Button
                this.contentDescription = "快捷操作"
            }
    ) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.Add,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(26.dp)
            )
        }
    }
}

/**
 * 触摸/选中时的液态玻璃透镜滑块：
 * 通透高光体 + 顶部折射弧线 + 青/紫色散边缘 + 极轻内部立体阴影。
 */
@Composable
private fun LiquidGlassLensPill(
    dark: Boolean,
    isTouching: Boolean,
    modifier: Modifier = Modifier
) {
    // 高频 Brush 构造统一 remember 缓存，避免每帧重组期反复分配。
    val bodyBrush = remember(dark, isTouching) {
        if (dark) {
            Brush.verticalGradient(
                colors = listOf(
                    Color.White.copy(alpha = if (isTouching) 0.22f else 0.14f),
                    Color(0xFF7BE8D2).copy(alpha = if (isTouching) 0.14f else 0.08f),
                    Color.White.copy(alpha = if (isTouching) 0.10f else 0.05f)
                )
            )
        } else {
            Brush.verticalGradient(
                colors = listOf(
                    Color.White.copy(alpha = if (isTouching) 0.92f else 0.72f),
                    Color(0xFFE6FAFF).copy(alpha = if (isTouching) 0.68f else 0.42f),
                    Color.White.copy(alpha = if (isTouching) 0.76f else 0.52f)
                )
            )
        }
    }
    val specularBrush = remember {
        Brush.horizontalGradient(
            colors = listOf(
                Color.Transparent,
                Color.White.copy(alpha = 0.96f),
                Color.Transparent
            )
        )
    }
    // 液态玻璃色散描边（白 → 青 → 紫）
    val strokeBrush = remember(dark, isTouching) {
        Brush.linearGradient(
            colors = if (dark) {
                listOf(
                    Color.White.copy(alpha = if (isTouching) 0.36f else 0.22f),
                    GlowTeal.copy(alpha = if (isTouching) 0.34f else 0.18f),
                    GlowViolet.copy(alpha = if (isTouching) 0.30f else 0.16f),
                    Color.White.copy(alpha = if (isTouching) 0.24f else 0.14f)
                )
            } else {
                listOf(
                    Color.White.copy(alpha = if (isTouching) 0.98f else 0.85f),
                    GlowTeal.copy(alpha = if (isTouching) 0.48f else 0.26f),
                    GlowViolet.copy(alpha = if (isTouching) 0.42f else 0.22f),
                    Color.White.copy(alpha = if (isTouching) 0.92f else 0.72f)
                )
            }
        )
    }

    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val radius = CornerRadius(h / 2f, h / 2f)

        drawRoundRect(brush = bodyBrush, cornerRadius = radius)

        // 顶部镜面折射高光：仅在浅色亮玻璃上绘制，深色下避免顶部出现生硬的灰白色横线。
        if (!dark) {
            drawLine(
                brush = specularBrush,
                start = Offset(w * 0.22f, 2.2.dp.toPx()),
                end = Offset(w * 0.78f, 2.2.dp.toPx()),
                strokeWidth = (if (isTouching) 2.dp else 1.4.dp).toPx(),
                cap = StrokeCap.Round
            )
        }

        drawRoundRect(
            brush = strokeBrush,
            cornerRadius = radius,
            style = Stroke(width = (if (isTouching) 1.35.dp else 1.dp).toPx())
        )
    }
}

@Composable
private fun LiquidGlassTab(
    item: LiquidGlassTabItem,
    selected: Boolean,
    emphasized: Boolean,
    modifier: Modifier = Modifier
) {
    val dark = isGlassDark()
    val selectedColor = if (dark) Color(0xFF5BE39B) else ActionGreenDeep
    val unselectedColor = if (dark) Color(0xFFD0D9E2) else Color(0xFF5A6878)
    val iconColor by animateColorAsState(
        targetValue = if (selected) selectedColor else unselectedColor,
        label = "liquidGlassTabColor"
    )
    val contentScale by animateFloatAsState(
        targetValue = when {
            emphasized -> 1.08f
            selected -> 1.03f
            else -> 1.0f
        },
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "liquidGlassTabScale"
    )

    Column(
        modifier = modifier
            .fillMaxHeight()
            .semantics {
                this.role = Role.Tab
                this.selected = selected
                this.contentDescription = item.label
            }
            .graphicsLayer {
                scaleX = contentScale
                scaleY = contentScale
            },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = if (selected) item.selectedIcon else item.icon,
            contentDescription = item.label,
            tint = iconColor,
            modifier = Modifier.size(23.dp)
        )
        Spacer(Modifier.height(3.dp))
        Text(
            text = item.label,
            color = iconColor,
            fontSize = 11.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1
        )
    }
}

/**
 * 左侧主 Tab 玻璃胶囊内 4 个 Tab 的均分几何计算（纯函数，便于单测验证滑动落点）。
 *
 * 4 个 Tab 等分 `totalWidth - horizontalPadding * 2`，不再为中央 `+` 预留空洞。
 */
internal data class TabBarMetrics(
    val totalWidth: Float,
    val horizontalPadding: Float,
    val tabWidth: Float,
    val tabCount: Int
) {
    fun centerOf(index: Int): Float {
        val clamped = index.coerceIn(0, (tabCount - 1).coerceAtLeast(0))
        return horizontalPadding + clamped * tabWidth + tabWidth / 2f
    }

    fun clampSliderX(x: Float): Float {
        if (tabCount <= 0) return x
        return x.coerceIn(centerOf(0), centerOf(tabCount - 1))
    }

    fun nearestTabIndex(x: Float): Int {
        if (tabCount <= 0) return 0
        var bestIdx = 0
        var bestDist = Float.MAX_VALUE
        for (i in 0 until tabCount) {
            val dist = abs(x - centerOf(i))
            if (dist < bestDist) {
                bestDist = dist
                bestIdx = i
            }
        }
        return bestIdx
    }
}

internal fun computeTabMetrics(
    totalWidth: Float,
    tabCount: Int,
    horizontalPadding: Float
): TabBarMetrics? {
    if (totalWidth <= 0f || tabCount <= 0) return null
    val usable = totalWidth - horizontalPadding * 2f
    if (usable <= 0f) return null
    return TabBarMetrics(
        totalWidth = totalWidth,
        horizontalPadding = horizontalPadding,
        tabWidth = usable / tabCount,
        tabCount = tabCount
    )
}

/**
 * 底栏着色层：压薄到几乎只剩一层光学薄膜，让下面的真实模糊采样透出来。
 *
 * 浅色 `White(0.24f → 0.14f)`；深色 `Color(0xFF101820)(0.34f → 0.22f)`。
 */
private fun islandTintBrush(dark: Boolean): Brush = if (dark) {
    Brush.verticalGradient(
        listOf(
            Color(0xFF101820).copy(alpha = 0.34f),
            Color(0xFF101820).copy(alpha = 0.22f)
        )
    )
} else {
    Brush.verticalGradient(
        listOf(
            Color.White.copy(alpha = 0.24f),
            Color.White.copy(alpha = 0.14f)
        )
    )
}

/**
 * 锐利菲涅耳描边：左上镜面高光 → 中段柔白 → 右下青/紫色散。
 *
 * 玻璃岛描边宽度收敛到 [BarFresnelWidth] = 0.65dp，且亮度整体压低一档，
 * 让底栏外圈更通透克制、不再有刺眼白边。
 */
private fun islandFresnelBrush(dark: Boolean): Brush = if (dark) {
    Brush.linearGradient(
        listOf(
            Color.White.copy(alpha = 0.22f),
            Color.White.copy(alpha = 0.06f),
            GlowTeal.copy(alpha = 0.15f),
            GlowViolet.copy(alpha = 0.16f)
        )
    )
} else {
    Brush.linearGradient(
        listOf(
            Color.White.copy(alpha = 0.72f),
            Color.White.copy(alpha = 0.30f),
            GlowTeal.copy(alpha = 0.18f),
            GlowViolet.copy(alpha = 0.16f)
        )
    )
}

/** API 31+ 才支持背景采样层的 RenderEffect 模糊；更低版本直接回退渐变玻璃。 */
private fun isGlassBlurSupported(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

/**
 * 组装单座玻璃岛的背景采样 RenderEffect。
 *
 * - API 33+：[LiquidGlassLensShader] 折射（外层）串联平台高斯模糊（内层）；
 * - API 31–32：仅高斯模糊。
 *
 * 尺寸为 0 时返回 null，避免 `setFloatUniform` 抛 `IllegalArgumentException`。
 */
@RequiresApi(Build.VERSION_CODES.S)
private fun buildIslandRenderEffect(
    widthPx: Float,
    heightPx: Float,
    cornerPx: Float,
    blurRadiusPx: Float,
    edgeWidth: Float,
    refractStrength: Float,
    dark: Boolean,
    lensShader: LiquidGlassLensShader?
): RenderEffect? {
    if (widthPx <= 0f || heightPx <= 0f) return null
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && lensShader != null) {
        return runCatching {
            val blurred = AndroidRenderEffect.createBlurEffect(
                blurRadiusPx,
                blurRadiusPx,
                Shader.TileMode.CLAMP
            )
            val refract = lensShader.refractionEffect(
                widthPx = widthPx,
                heightPx = heightPx,
                cornerPx = cornerPx,
                edgeWidth = edgeWidth,
                refractStrength = refractStrength,
                dark = dark
            ) ?: return@runCatching null
            // createChainEffect(outer, inner)：先模糊，再做透镜折射。
            AndroidRenderEffect.createChainEffect(refract, blurred).asComposeRenderEffect()
        }.getOrNull()
    }
    return BlurEffect(blurRadiusPx, blurRadiusPx, TileMode.Clamp)
}

/**
 * Android 13+ (API 33+) 轻量液态透镜 AGSL 渲染器。
 *
 * - 仅做边缘弧面折射（SDF 圆角矩形，边缘 [edgeWidthPx] 内，按密度从 14dp 换算）；
 * - 折射强度 [refractPx]（12dp 换算），配 1.18 / 1.0 / 0.82 的明显 RGB 色散；
 * - 左上 0.34 / 右下 0.14 双侧菲涅耳镜面亮边，玻璃厚度与边缘通透感更强；
 * - RuntimeShader 单例缓存，uniform 仅在 `size > 0` 时写入，零每帧分配。
 */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
internal class LiquidGlassLensShader private constructor(
    private val shader: RuntimeShader
) {
    private val lensEffect: AndroidRenderEffect =
        AndroidRenderEffect.createRuntimeShaderEffect(shader, "content")

    /**
     * 按当前图层尺寸刷新 uniform 并返回折射效果；尺寸无效时返回 null。
     */
    fun refractionEffect(
        widthPx: Float,
        heightPx: Float,
        cornerPx: Float,
        edgeWidth: Float,
        refractStrength: Float,
        dark: Boolean
    ): AndroidRenderEffect? {
        if (widthPx <= 0f || heightPx <= 0f) return null
        val safeCorner = cornerPx.coerceIn(0f, minOf(widthPx, heightPx) / 2f)
        return runCatching {
            shader.setFloatUniform("uSize", widthPx, heightPx)
            shader.setFloatUniform("uCorner", safeCorner)
            shader.setFloatUniform("edgeWidth", edgeWidth.coerceAtLeast(1f))
            shader.setFloatUniform("refractStrength", refractStrength.coerceAtLeast(1f))
            shader.setFloatUniform(
                "uDispersion",
                LensDispersionR,
                LensDispersionG,
                LensDispersionB
            )
            // 左上迎光更强，深色模式略压一档避免过曝。
            shader.setFloatUniform(
                "uRim",
                if (dark) LensRimLightDark else LensRimLightDark + 0.06f
            )
            shader.setFloatUniform("uRimShadow", LensRimLightBright)
            lensEffect
        }.getOrNull()
    }

    companion object {
        fun tryCreate(): LiquidGlassLensShader? = runCatching {
            LiquidGlassLensShader(RuntimeShader(LIQUID_GLASS_LENS_AGSL))
        }.getOrNull()
    }
}

/**
 * 按需缓存 AGSL 透镜渲染器；API 33 以下返回 null（渲染管线自动降级为纯模糊）。
 *
 * 注意：`remember` 必须无条件调用（Compose 槽位约束），是否受支持只影响内部取值。
 */
@Composable
internal fun rememberLiquidGlassLensShader(): LiquidGlassLensShader? {
    val supported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
    return remember(supported) {
        if (supported) LiquidGlassLensShader.tryCreate() else null
    }
}

/**
 * 强折射 AGSL 液态透镜：SDF 圆角矩形边缘弧面折射 + 明显 RGB 色散 + 双侧菲涅耳镜面亮边。
 * 无循环、无噪声采样，单次片元仅几次乘加，GPU 开销可忽略。
 *
 * 折射带宽 [uEdgeWidth] 与强度 [uRefractStrength] 都由 Compose 侧按 `LocalDensity`
 * 从 14dp / 12dp 换算成像素后写入，因此不同 dpi 屏幕上的视觉宽度保持一致。
 */
private const val LIQUID_GLASS_LENS_AGSL = """
uniform shader content;
uniform float2 uSize;
uniform float uCorner;
uniform float edgeWidth;
uniform float refractStrength;
uniform float3 uDispersion;
uniform float uRim;
uniform float uRimShadow;

float sdRoundRect(float2 p, float2 halfSize, float r) {
    float2 q = abs(p) - halfSize + float2(r);
    return length(max(q, float2(0.0))) + min(max(q.x, q.y), 0.0) - r;
}

float2 clampCoord(float2 c) {
    return clamp(c, float2(0.5), uSize - float2(0.5));
}

half4 main(float2 fragCoord) {
    float2 halfSize = uSize * 0.5;
    float2 p = fragCoord - halfSize;
    float r = clamp(uCorner, 0.0, min(halfSize.x, halfSize.y));
    float d = sdRoundRect(p, halfSize, r);

    // 0 = 贴边，1 = 距边缘 >= edgeWidth 的内部
    float t = clamp(-d / max(edgeWidth, 1.0), 0.0, 1.0);
    // 二次曲线：折射集中在最外侧弧面上，往里迅速衰减，弧面感更"圆"。
    float edgeBand = 1.0 - t;
    float curve = edgeBand * edgeBand;

    float2 dir = p / max(length(p), 0.001);
    float bend = refractStrength * curve;

    half4 sr = content.eval(clampCoord(fragCoord + dir * bend * uDispersion.x));
    half4 sg = content.eval(clampCoord(fragCoord + dir * bend * uDispersion.y));
    half4 sb = content.eval(clampCoord(fragCoord + dir * bend * uDispersion.z));

    float3 col = float3(float(sr.r), float(sg.g), float(sb.b));

    // 双侧菲涅耳镜面亮边：左上迎光更强（uRim），右下补一层更弱的背光折射边（uRimShadow）。
    // dot(dir, float2(-0.7071, -0.7071)) 在左上为正、右下为负，据此分出两侧。
    float upLeft = clamp(dot(dir, float2(-0.7071, -0.7071)), 0.0, 1.0);
    float downRight = clamp(dot(dir, float2(0.7071, 0.7071)), 0.0, 1.0);
    float rim = curve * (upLeft * uRim + downRight * uRimShadow);
    col += float3(rim);

    half alpha = max(max(sr.a, sg.a), sb.a);
    return half4(half3(clamp(col, float3(0.0), float3(1.0))), alpha);
}
"""
