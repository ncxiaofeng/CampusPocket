package com.ecut.campuspocket.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ecut.campuspocket.ui.liquid.LiquidGlassSurface
import com.ecut.campuspocket.ui.liquid.LiquidGlassTier
import com.ecut.campuspocket.ui.liquid.LiquidLensCapsule
import com.ecut.campuspocket.ui.liquid.LiquidLensSpec
import com.ecut.campuspocket.ui.liquid.liquidPressFeedback
import com.ecut.campuspocket.ui.theme.ActionGreen
import com.ecut.campuspocket.ui.theme.ActionGreenDeep
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs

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

/** 深色模式下 `+` 图标使用的高对比品牌浅绿。 */
private val AddIconGreenDark = Color(0xFF5BE39B)

/**
 * 底栏布局占用的高度（不含系统导航栏安全区）。
 *
 * 模糊半径统一由 [LiquidGlassTokens.resolve] 给出（HIGH / BALANCED 均为 14dp 单层磨砂），
 * 这里不再维护第二套 dp 常量，避免「设置页档位」与「真实渲染参数」出现漂移。
 */
val LiquidGlassBottomBarHeight: Dp = BarHeight + BarBottomGap

/**
 * 列表内容必须预留的最小底部空间（dp）：
 *
 * 双岛底栏 70dp + 常见手势条 + 呼吸留白通常已经超过该值；
 * 这里兜底 112dp，保证滚到底部时最后一张卡片完整露出、不被悬浮玻璃岛压住。
 */
val MinimumBottomBarContentInset: Dp = 112.dp

/**
 * 纯函数：由系统导航栏高度解析列表底部预留空间。
 *
 * 独立出来便于 JVM 单测直接验证 `maxOf(..., 112.dp)` 兜底，而不必构造 [WindowInsets]。
 */
internal fun resolveBottomBarContentInset(navigationBarPadding: Dp): Dp =
    maxOf(LiquidGlassBottomBarHeight + navigationBarPadding + 16.dp, MinimumBottomBarContentInset)

/**
 * 页面滚动内容需要预留的底部空间。
 */
@Composable
fun liquidGlassBottomBarContentInset(): Dp {
    val navBar = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    return resolveBottomBarContentInset(navBar)
}

/**
 * 液态玻璃悬浮底栏 —— 分离式双玻璃岛（左侧 4 Tab 主胶囊 + 右侧独立圆形 `+` 岛）。
 *
 * ## v6 T2 光学管线（单层链式 drawBackdrop，锁死 120Hz）
 *
 * 两座玻璃岛都直接使用 [LiquidGlassSurface]`(tier = FLOATING_CHROME)`，消费根布局下发的
 * `LocalLiquidBackdrop`：
 * - **只有一层** `Modifier.drawBackdrop` 链式效果（`vibrancy()` → `blur(14.dp)` → HIGH 档
 *   `lens(14.dp, 22.dp, chromaticAberration = true)`），采样源是根布局唯一的 `layerBackdrop`，
 *   覆盖 4 个一级 Tab 的全部滚动内容；校园卡流水滚到底栏背后会被真实模糊；
 * - **不再** 有 `hazeSource` / `liquidGlassBackdropSource` 整屏离屏录制，也**不再**在底栏内部
 *   构建第二层 `RuntimeShader` / `graphicsLayer { renderEffect }`（旧双层管线已删除）；
 * - `BALANCED`（默认档位）只做 `vibrancy + blur`、零折射；只有 `HIGH` 且 API 33+
 *   才由 [com.ecut.campuspocket.ui.liquid.liquidBackdropChrome] 追加透镜折射；
 * - `REDUCED` / API < 31 直接回退 tokens 半透托底，零录制、零 RenderEffect。
 *
 * ## 视觉层次
 *
 * - 主胶囊与右侧 `+` 岛均补齐 `12.dp` 柔和外投影（`clip = false`），呈现明显悬浮感；
 * - 浅色模式由 [LiquidGlassSurface] 先描一圈 `0.75dp` 冷灰定界外轮廓，再画 1dp 对角镜面高光，
 *   底栏在亮色卡片上方不再「隐身」；
 * - 选中滑块是**半透液态透镜胶囊**（v4，见 [LiquidLensSpec]）：直接融进底栏玻璃本体，
 *   只有一层纵向渐变（浅色 `White 0.46 → #0F172A 0.06` / 深色 `White 0.18 → White 0.10`）
 *   与一圈 `0.75dp` 对角高光收边（顶部最亮）；**无实心白块、无 `Modifier.shadow`、无模糊、无离屏图层**；
 * - 透镜胶囊相对底栏外框上下内缩 `4dp`、左右内缩 `3dp`，圆角恒为高度的一半，
 *   呈现修长的横向胶囊比例。
 *
 * ## 交互
 *
 * - 无 Material 灰色 Ripple 阴影；
 * - 触摸按下时立刻浮起液态玻璃滑块，并可左右自由拖动；
 * - 滑块所到之处实时高亮下方 Tab 图标与文字并伴随细腻触觉反馈；
 * - 松手后弹簧吸附至目标 Tab 并切换页面；
 * - 右侧 `+` 岛接入全局 [liquidPressFeedback]（1.06f 微放大 + 指尖聚光 + 轻振）。
 */
@Composable
fun LiquidGlassBottomBar(
    tabs: List<LiquidGlassTabItem>,
    selectedIndex: Int,
    onTabSelected: (Int) -> Unit,
    onCenterClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val dark = isGlassDark()
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()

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
        targetValue = if (isTouching) 1.14f else 1.0f,
        animationSpec = spring(
            dampingRatio = 0.56f,
            stiffness = 360f
        ),
        label = "liquidPillScale"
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
        // ===== 左侧：4 Tab 液态玻璃主胶囊（单层 Haze 真实磨砂） =====
        LiquidGlassSurface(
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
                        var releaseX = downX
                        var dragging = false
                        var smoothStretch = 0f
                        var completed = false
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id }
                                ?: event.changes.firstOrNull()
                                ?: break
                            // 记录每一帧（含抬起那一帧）的 x：松手落点必须由最终位置决定，
                            // 否则快速甩动后「视觉停在 A、结果切到 B」。
                            releaseX = change.position.x
                            if (!change.pressed) {
                                completed = change.changedToUp()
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

                        // 系统取消（来电 / 手势导航）：只回弹到当前选中项，绝不切页。
                        if (!completed) {
                            isDraggingRaw.value = false
                            activeAnimJob = scope.launch {
                                sliderCenterX.animateTo(
                                    targetValue = metrics.centerOf(
                                        currentSelectedIndex.coerceIn(
                                            0,
                                            tabs.lastIndex.coerceAtLeast(0)
                                        )
                                    ),
                                    animationSpec = spring(
                                        dampingRatio = 0.78f,
                                        stiffness = 260f
                                    )
                                )
                            }
                            scope.launch {
                                stretchAnim.animateTo(
                                    targetValue = 0f,
                                    animationSpec = spring(
                                        dampingRatio = 0.72f,
                                        stiffness = 280f
                                    )
                                )
                            }
                            return@awaitEachGesture
                        }

                        // 唯一落点：
                        // - 拖拽：用**松手位置**的最近 Tab（与胶囊最终停靠中心同源）；
                        // - 点击：用按下位置对应的 Tab。
                        // 胶囊随后弹簧落到 targetIdx 的中心，视觉落点与 onTabSelected 100% 一致。
                        val releaseCenter = if (dragging) {
                            metrics.clampSliderX(releaseX)
                        } else {
                            metrics.centerOf(targetIdx)
                        }
                        if (dragging) {
                            targetIdx = metrics.nearestTabIndex(releaseCenter)
                            dragPositionPx.floatValue = releaseCenter
                        }
                        val finalCenter = metrics.centerOf(targetIdx)
                        val releaseStretch = if (dragging) dragStretchRaw.floatValue else stretchAnim.value
                        activeAnimJob = scope.launch {
                            if (dragging) {
                                // 动画起点对齐到「松手位置」，避免 1 帧内跳回旧选中项。
                                sliderCenterX.snapTo(releaseCenter)
                                isDraggingRaw.value = false
                            }
                            sliderCenterX.animateTo(
                                targetValue = finalCenter,
                                animationSpec = spring(
                                    dampingRatio = 0.56f,
                                    stiffness = 320f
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
                                    dampingRatio = 0.52f,
                                    stiffness = 280f
                                )
                            )
                        }
                        if (targetIdx != currentSelectedIndex) {
                            currentOnTabSelected(targetIdx)
                        }
                    }
                },
            tier = LiquidGlassTier.FLOATING_CHROME,
            cornerRadius = BarCorner,
            isDark = dark
        ) {
            // 液态玻璃可滑动透镜胶囊（GPU 图层平移，0 重组满帧跟手）。
            if (layoutMetrics != null && sliderInitialized) {
                val tabWidthDp = with(density) { layoutMetrics.tabWidth.toDp() }
                val pillWidthDp = LiquidLensSpec.widthFor(tabWidthDp).coerceAtMost(tabWidthDp)
                val pillWidthPx = with(density) { pillWidthDp.toPx() }
                val pillHeightDp = LiquidLensSpec.heightFor(BarHeight)

                LiquidLensCapsule(
                    dark = dark,
                    emphasized = isTouching,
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
                            scaleX = scale * (1f + stretch * 1.25f)
                            scaleY = scale * (1f - stretch * 0.52f)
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

        // ===== 右侧：独立圆形液态玻璃 `+` 岛（与主胶囊同源单层 Haze） =====
        LiquidGlassSurface(
            modifier = Modifier
                .size(AddIslandSize)
                // v3：`+` 图标偏右下的根因是内容容器没有铺满圆形父级。
                // 这里由 LiquidGlassSurface 的第 2 层 `fillMaxSize`（见下方 Box）保证
                // 内容区域与圆形玻璃严格同尺寸、contentAlignment = Center 严格几何居中。
                .liquidPressFeedback(
                    pressedScale = 1.10f,
                    cancelOnDrag = false,
                    onClick = onCenterClick
                )
                .semantics {
                    this.role = Role.Button
                    this.contentDescription = "快捷操作"
                },
            tier = LiquidGlassTier.FLOATING_CHROME,
            cornerRadius = AddIslandSize / 2,
            isDark = dark
        ) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Add,
                    contentDescription = null,
                    tint = if (dark) AddIconGreenDark else ActionGreen,
                    modifier = Modifier.size(26.dp)
                )
            }
        }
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
    // 浅色未选中态压深到 #3A4856：亮玻璃托底上不发灰，同时仍弱于选中态深绿。
    val unselectedColor = if (dark) Color(0xFFD0D9E2) else Color(0xFF3A4856)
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
        // v4：图标 + 标签整体垂直居中，间距统一由 spacedBy(2.dp) 给出，
        // 不再依赖固定 Spacer 高度，彻底消除真机上的「文字贴底」观感。
        verticalArrangement = Arrangement.spacedBy(
            LiquidLensSpec.IconLabelSpacing,
            Alignment.CenterVertically
        )
    ) {
        Icon(
            imageVector = if (selected) item.selectedIcon else item.icon,
            contentDescription = item.label,
            tint = iconColor,
            modifier = Modifier.size(LiquidLensSpec.IconSize)
        )
        Text(
            text = item.label,
            color = iconColor,
            fontSize = LiquidLensSpec.LabelFontSize,
            fontWeight = LiquidLensSpec.labelFontWeight(selected),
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
