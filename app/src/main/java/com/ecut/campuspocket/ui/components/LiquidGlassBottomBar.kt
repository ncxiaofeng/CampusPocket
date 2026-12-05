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

/**
 * 边缘弧面宽度（dp）：按 `LocalDensity` 换算成 px 后作为 `uBevelWidth` 传入 Shader，
 * 保证不同 dpi 下四分之一圆弧凸面的视觉宽度一致。
 */
private val LensBevelWidth = 15.dp

/**
 * 玻璃厚度（dp）：`uThickness`，直接决定斯涅尔折射的横向位移量——
 * 越厚越"凸"，边缘拉弯越明显；同样按密度换算成 px。
 */
private val LensThickness = 18.dp

/**
 * API 33+ 背景采样层的前置轻模糊：10dp。
 *
 * 从 6dp 提到 10dp：底栏文字与下层透出的卡片文字原本会「打架」，
 * 略微加大的前置模糊把底层文字轮廓揉开，同时仍保留足够清晰的结构供边缘折射拉弯。
 */
private val LensBlurRadius = 10.dp

/** API 31–32 无折射补偿，模糊半径略大一些（16dp）。 */
private val FallbackBlurRadius = 16.dp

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
 * - API 33+：先 `BlurEffect(10.dp)` 轻模糊，再由 3D 凸面 AGSL `RuntimeShader` 做物理折射
 *   （`sdRoundRect` + 解析梯度构建四分之一圆弧凸面法线 → 斯涅尔定律三通道 RGB 色散
 *   → Schlick 菲涅耳轮廓反射 + 随重力倾角滑动的 Blinn-Phong 镜面高光）；
 * - API 31–32：只用 `BlurEffect(16.dp)`；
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
 *    API 33+ 在这层上串联「10dp 轻模糊 → 3D 凸面折射」；
 * 2. 极薄光学着色：只做轻微调色 / 提亮，不盖住真实采样。
 *    折射生效时再压薄一档——底色与内部透光基底已由 Shader 负责，避免双重着色把折射洗掉；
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
    // 折射链路真正生效（API 33+ 且 RuntimeShader 创建成功）时才压薄外层着色。
    val refractionActive = lensShader != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
    val tint = remember(dark, refractionActive) { islandTintBrush(dark, refractionActive) }
    val fresnel = remember(dark) { islandFresnelBrush(dark) }
    val cornerPx = remember(density, cornerRadius) { with(density) { cornerRadius.toPx() } }
    // API 33+ 用 10dp 轻模糊（揉开底层卡片文字，同时保留清晰轮廓给 AGSL 凸面折射拉弯）；API 31–32 用 16dp 补偿无折射。
    val blurRadiusPx = remember(density) {
        val radius = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            LensBlurRadius
        } else {
            FallbackBlurRadius
        }
        with(density) { radius.toPx() }
    }
    // 弧面宽度与玻璃厚度一律按 LocalDensity 从 dp 换算，不再写死 px。
    val bevelWidthPx = remember(density) { with(density) { LensBevelWidth.toPx() } }
    val thicknessPx = remember(density) { with(density) { LensThickness.toPx() } }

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
                                bevelWidthPx = bevelWidthPx,
                                thicknessPx = thicknessPx,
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
 * - 非折射链路（API 26–32）保持原不透明度，保证低端机上仍有一定玻璃质感：
 *   浅色 `White(0.24f → 0.14f)`；深色 `Color(0xFF101820)(0.34f → 0.22f)`；
 * - 折射链路（API 33+）再把 alpha 压到约 55%，因为内部透光基底、菲涅耳与镜面高光
 *   已经全部由 AGSL 负责，叠加过重会把凸面折射洗成一片灰雾。
 */
private fun islandTintBrush(dark: Boolean, refractionActive: Boolean = false): Brush {
    val scale = if (refractionActive) 0.55f else 1f
    return if (dark) {
        Brush.verticalGradient(
            listOf(
                Color(0xFF101820).copy(alpha = 0.34f * scale),
                Color(0xFF101820).copy(alpha = 0.22f * scale)
            )
        )
    } else {
        Brush.verticalGradient(
            listOf(
                Color.White.copy(alpha = 0.24f * scale),
                Color.White.copy(alpha = 0.14f * scale)
            )
        )
    }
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
 * - API 33+：[LiquidGlassLensShader] 3D 凸面折射（外层）串联平台轻模糊（内层）：
 *   `createChainEffect(runtimeEffect, blurEffect)` 先做 10dp 模糊，再让凸面法线去折射模糊后的内容；
 *   整条链由 [LiquidGlassLensShader.cachedChainEffect] 按参数键缓存，
 *   切 Tab / 滑块弹簧动画期间 0 次原生 `RenderEffect` 分配；
 * - API 31–32：仅 `BlurEffect(16dp)`；
 * - API 26–30：调用方直接跳过该图层（未模糊的 `drawLayer` 会造成文字重影）。
 *
 * 尺寸为 0 时返回 null，避免 `setFloatUniform` 抛 `IllegalArgumentException`。
 */
@RequiresApi(Build.VERSION_CODES.S)
private fun buildIslandRenderEffect(
    widthPx: Float,
    heightPx: Float,
    cornerPx: Float,
    blurRadiusPx: Float,
    bevelWidthPx: Float,
    thicknessPx: Float,
    dark: Boolean,
    lensShader: LiquidGlassLensShader?
): RenderEffect? {
    if (widthPx <= 0f || heightPx <= 0f) return null
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && lensShader != null) {
        return lensShader.cachedChainEffect(
            widthPx = widthPx,
            heightPx = heightPx,
            cornerPx = cornerPx,
            blurRadiusPx = blurRadiusPx,
            bevelWidthPx = bevelWidthPx,
            thicknessPx = thicknessPx,
            dark = dark,
            tiltX = WeatherTiltProbe.x,
            tiltY = WeatherTiltProbe.y
        )
    }
    return BlurEffect(blurRadiusPx, blurRadiusPx, TileMode.Clamp)
}

/**
 * Android 13+ (API 33+) 3D 物理折射 AGSL 液态透镜。
 *
 * uniform 契约（与 [LIQUID_GLASS_LENS_AGSL] 一一对应）：
 * - `uSize` 图层像素尺寸；`uCornerRadius` 圆角半径；
 * - `uBevelWidth` = `15.dp` 换算 px，四分之一圆弧凸面起的带宽；
 * - `uThickness` = `18.dp` 换算 px，斯涅尔折射的玻璃厚度；
 * - `uTilt` = [WeatherTiltProbe] 的 `(x, y)`，驱动 Blinn-Phong 镜面高光移动，
 *   无传感器时探针恒为 `(0, 0)`，高光平滑回到固定光源；
 * - `uDark` 深色 `1.0` / 浅色 `0.0`。
 *
 * RuntimeShader 单例缓存（左右两岛各一份，互不覆盖 uniform），
 * uniform 仅在 `size > 0` 时写入，0 每帧分配。
 */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
internal class LiquidGlassLensShader private constructor(
    private val shader: RuntimeShader
) {
    private val lensEffect: AndroidRenderEffect =
        AndroidRenderEffect.createRuntimeShaderEffect(shader, "content")

    /**
     * 原生 `RenderEffect` 链缓存键：尺寸 / 圆角 / 厚度 / 模糊半径 + 深色标记 + **量化后的倾角**。
     *
     * 倾角按 [TILT_QUANT_STEP] 步长取整：传感器噪声级别的抖动不会击穿缓存，
     * 而视觉上 0.02 的倾角差在玻璃高光位移上不可感知。
     */
    private data class ChainKey(
        val widthPx: Float,
        val heightPx: Float,
        val cornerPx: Float,
        val blurRadiusPx: Float,
        val bevelWidthPx: Float,
        val thicknessPx: Float,
        val dark: Boolean,
        val tiltXSteps: Int,
        val tiltYSteps: Int
    )

    private var cachedKey: ChainKey? = null
    private var cachedChain: RenderEffect? = null

    /**
     * 按当前图层尺寸 / 姿态刷新 uniform 并返回凸面折射效果；尺寸无效时返回 null。
     */
    fun refractionEffect(
        widthPx: Float,
        heightPx: Float,
        cornerPx: Float,
        bevelWidthPx: Float,
        thicknessPx: Float,
        dark: Boolean,
        tiltX: Float = 0f,
        tiltY: Float = 0f
    ): AndroidRenderEffect? {
        // uSize > 0 防护：0 尺寸写入 uniform 会让 AGSL 端除零，直接跳过。
        if (widthPx <= 0f || heightPx <= 0f) return null
        val safeCorner = cornerPx.coerceIn(0f, minOf(widthPx, heightPx) / 2f)
        return runCatching {
            shader.setFloatUniform("uSize", widthPx, heightPx)
            shader.setFloatUniform("uCornerRadius", safeCorner)
            shader.setFloatUniform("uBevelWidth", bevelWidthPx.coerceAtLeast(1f))
            shader.setFloatUniform("uThickness", thicknessPx.coerceAtLeast(1f))
            shader.setFloatUniform(
                "uTilt",
                tiltX.coerceIn(-1f, 1f),
                tiltY.coerceIn(-1f, 1f)
            )
            shader.setFloatUniform("uDark", if (dark) 1f else 0f)
            lensEffect
        }.getOrNull()
    }

    /**
     * 120Hz 零分配的统一入口：`BlurEffect + RuntimeShaderEffect` 链只在参数键真正变化时重建。
     *
     * 滑块弹簧动画期间每帧都会走一次 `graphicsLayer` 绘制块，但
     * `(widthPx, heightPx, dark, 量化倾角)` 在整段动画里基本不变，
     * 因此这里直接返回上一次的 Compose `RenderEffect`，切 Tab / 松手回弹期间 0 次原生分配。
     */
    fun cachedChainEffect(
        widthPx: Float,
        heightPx: Float,
        cornerPx: Float,
        blurRadiusPx: Float,
        bevelWidthPx: Float,
        thicknessPx: Float,
        dark: Boolean,
        tiltX: Float = 0f,
        tiltY: Float = 0f
    ): RenderEffect? {
        if (widthPx <= 0f || heightPx <= 0f) return null
        val key = ChainKey(
            widthPx = widthPx,
            heightPx = heightPx,
            cornerPx = cornerPx,
            blurRadiusPx = blurRadiusPx,
            bevelWidthPx = bevelWidthPx,
            thicknessPx = thicknessPx,
            dark = dark,
            tiltXSteps = quantizeTiltSteps(tiltX),
            tiltYSteps = quantizeTiltSteps(tiltY)
        )
        val cached = cachedChain
        if (cached != null && key == cachedKey) return cached
        val refract = refractionEffect(
            widthPx = widthPx,
            heightPx = heightPx,
            cornerPx = cornerPx,
            bevelWidthPx = bevelWidthPx,
            thicknessPx = thicknessPx,
            dark = dark,
            tiltX = tiltX,
            tiltY = tiltY
        ) ?: return cached
        val chain = runCatching {
            val blurred = AndroidRenderEffect.createBlurEffect(
                blurRadiusPx,
                blurRadiusPx,
                Shader.TileMode.CLAMP
            )
            // createChainEffect(outer, inner)：先模糊，再做凸面折射。
            AndroidRenderEffect.createChainEffect(refract, blurred).asComposeRenderEffect()
        }.getOrNull() ?: return cached
        cachedKey = key
        cachedChain = chain
        return chain
    }

    private fun quantizeTiltSteps(value: Float): Int =
        (value.coerceIn(-1f, 1f) / TILT_QUANT_STEP).roundToInt()

    companion object {
        /** 倾角量化步长：0.02 的差值在玻璃镜面高光位移上不可感知，却能把传感器抖动挡在缓存外。 */
        private const val TILT_QUANT_STEP = 0.02f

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
 * 3D 物理折射 AGSL 液态透镜（API 33+）。
 *
 * 光学模型（纯解析，无 `dFdx`/`dFdy`、无循环、无噪声采样）：
 * 1. `sdRoundRect` 精确解析 SDF + `sdRoundRectGrad` 解析梯度（角区对角法线 / 直边单轴法线）；
 * 2. 在 `uBevelWidth` 内用 `sqrt(1 - t^2)` 构建四分之一圆弧凸面，
 *    单位法线 `normalize(float3(grad * sinTheta, cosTheta))`，`sinTheta = smoothEdge * 0.88`；
 * 3. 斯涅尔定律按三通道折射率 `IOR_R / G / B = 1.44 / 1.48 / 1.53` 分别求折射位移，
 *    以 `uThickness` 作为玻璃厚度把位移换算成屏幕空间采样偏移，形成真实的 RGB 色散；
 * 4. Schlick 菲涅耳轮廓反射 + 随 `uTilt` 滑动的 Blinn-Phong 镜面高光；
 * 5. 极轻内部透光基底（深色深蓝 / 浅色近白），只留薄薄一层玻璃雾。
 *
 * 所有几何参数都由 Compose 侧按 `LocalDensity` 从 dp 换算成 px 后写入，
 * 因此不同 dpi 屏幕上的弧面宽度与折射强度视觉一致。
 */
private const val LIQUID_GLASS_LENS_AGSL = """
uniform shader content;
uniform float2 uSize;
uniform float uCornerRadius;
uniform float uBevelWidth;
uniform float uThickness;
uniform float2 uTilt;
uniform float uDark;

// 符号函数（避免三元运算符，RuntimeShader 各版本编译器都稳定支持）：
// v < 0 → -1，v >= 0 → +1。
float sgn(float v) {
    return step(0.0, v) * 2.0 - 1.0;
}

// 精确解析圆角矩形 SDF：p 为相对图层中心的坐标。
float sdRoundRect(float2 p, float2 halfSize, float r) {
    float2 q = abs(p) - halfSize + float2(r);
    return length(max(q, float2(0.0))) + min(max(q.x, q.y), 0.0) - r;
}

// 解析梯度（不依赖屏幕导数 dFdx/dFdy）：角区取对角法线，直边区退化为单轴法线。
float2 sdRoundRectGrad(float2 p, float2 halfSize, float r) {
    float2 q = abs(p) - halfSize + float2(r);
    float2 sg = float2(sgn(p.x), sgn(p.y));
    float2 g = max(q, float2(0.0)) * sg;
    float len = length(g);
    // 深内部 g 退化为 0：换成安全的对角方向，避免 0/0 → NaN
    //（该处 sinTheta 已趋近 0，方向不影响最终采样结果）。
    return mix(float2(0.7071068, 0.7071068) * sg, g / max(len, 0.0001), step(0.0001, len));
}

// 单通道斯涅尔折射：eta = 1/ior，出射切向分量 = eta * sinI，
// 出射法向分量 = cosT = sqrt(1 - eta^2 * sinI^2)。
// 把切向分量按「穿到厚度 uThickness 处」投影回屏幕空间，
// 即 offset = n.xy * (eta / cosT) * thickness —— 这就是凸面玻璃边缘把背景拉弯的量。
float2 snellOffset(float3 n, float ior, float thickness) {
    float eta = 1.0 / max(ior, 1.001);
    float cosI = clamp(n.z, 0.0, 1.0);
    float sinI2 = max(1.0 - cosI * cosI, 0.0);
    float cosT = sqrt(max(1.0 - eta * eta * sinI2, 0.0));
    float ratio = eta / max(cosT, 0.15);
    return n.xy * (ratio * thickness);
}

half4 main(float2 fragCoord) {
    float iorR = 1.44;
    float iorG = 1.48;
    float iorB = 1.53;
    float vibrancy = 1.16;
    float specularPower = 26.0;

    float2 halfSize = max(uSize * 0.5, float2(1.0));
    float2 p = fragCoord - halfSize;
    float r = clamp(uCornerRadius, 0.0, min(halfSize.x, halfSize.y));

    float d = sdRoundRect(p, halfSize, r);
    float2 grad = sdRoundRectGrad(p, halfSize, r);

    // t：0 = 贴边，1 = 距边缘 >= uBevelWidth 的平坦内部。
    float t = clamp(-d / max(uBevelWidth, 1.0), 0.0, 1.0);
    // 四分之一圆弧凸面剖面：圆角半径 = uBevelWidth，从侧壁绕到顶面。
    // 贴边处（t = 0）法线最"横"、把背景拉弯最多；到内边界（t = 1）平滑收敛为垂直视线。
    float smoothEdge = sqrt(max(1.0 - t * t, 0.0));

    float sinTheta = smoothEdge * 0.88;
    float cosTheta = sqrt(max(1.0 - sinTheta * sinTheta, 0.0));
    float3 normal = normalize(float3(grad * sinTheta, cosTheta));

    float2 maxCoord = max(uSize - float2(1.0), float2(0.0));
    float2 base = clamp(fragCoord, float2(0.0), maxCoord);

    // 三通道分别按自己的折射率求位移 → 真实的 RGB 色散，而不是整体平移。
    float2 offR = snellOffset(normal, iorR, uThickness);
    float2 offG = snellOffset(normal, iorG, uThickness);
    float2 offB = snellOffset(normal, iorB, uThickness);

    half4 sr = content.eval(clamp(base + offR, float2(0.0), maxCoord));
    half4 sg = content.eval(clamp(base + offG, float2(0.0), maxCoord));
    half4 sb = content.eval(clamp(base + offB, float2(0.0), maxCoord));

    float3 col = float3(float(sr.r), float(sg.g), float(sb.b));

    // 轻微色彩通透度：围绕亮度做 1.16 的饱和度提升，玻璃后的颜色更通透。
    float luma = dot(col, float3(0.2126, 0.7152, 0.0722));
    col = mix(float3(luma), col, vibrancy);

    // 极轻内部透光基底：深色深蓝 / 浅色近白。
    // 浅色底色的混合比从 0.14 提到 0.24：底栏下方透出的卡片文字原本会与底栏文字打架，
    // 略厚的浅色雾面把底层文字压下去一档，同时仍保留凸面折射与色散的可见度。
    float3 tint = mix(float3(0.10, 0.15, 0.22), float3(0.96, 0.98, 1.0), 1.0 - uDark);
    col = mix(col, tint, mix(0.16, 0.24, 1.0 - uDark));

    // Schlick 菲涅耳轮廓反射：视线越贴弧面反射越强（深色 0.36 / 浅色 0.48）。
    float fres = 0.04 + 0.96 * pow(1.0 - clamp(normal.z, 0.0, 1.0), 3.6);
    col += float3(fres * mix(0.36, 0.48, 1.0 - uDark));

    // Blinn-Phong 镜面高光：光源随 uTilt（重力探针）在玻璃表面滑动。
    float3 lightDir = normalize(float3(-0.45 + uTilt.x * 0.42, -0.72 + uTilt.y * 0.30, 0.68));
    float3 viewDir = float3(0.0, 0.0, 1.0);
    float3 halfDir = normalize(lightDir + viewDir);
    float spec = pow(max(dot(normal, halfDir), 0.0), specularPower);
    col += float3(spec * mix(0.38, 0.52, 1.0 - uDark));

    half alpha = max(max(sr.a, sg.a), sb.a);
    return half4(half3(clamp(col, float3(0.0), float3(1.0))), alpha);
}
"""
