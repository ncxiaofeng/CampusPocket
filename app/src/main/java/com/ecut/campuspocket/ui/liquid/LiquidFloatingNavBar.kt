package com.ecut.campuspocket.ui.liquid

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.semantics.onClick as semanticsOnClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.ecut.campuspocket.ui.components.isGlassDark
import com.ecut.campuspocket.ui.theme.ActionGreenDeep
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 悬浮液态玻璃导航栏的单个条目。
 *
 * 组件本身不关心路由：调用方只根据 [onSelect] 回传的 index 切页即可。
 */
data class LiquidNavItem(
    val label: String,
    val icon: ImageVector
)

/**
 * 悬浮导航栏总高度（不含系统安全区，由调用方自行 `navigationBarsPadding`）。
 *
 * v2 收紧到 `60.dp`：与双岛底栏同高，外层由
 * [LiquidGlassSurface]`(tier = FLOATING_CHROME)` 自动带 `12.dp` 悬浮投影。
 */
private val FloatingNavHeight = 60.dp

/** 外壳圆角：60dp 高度配 30dp 圆角，是完整的胶囊而不是圆角矩形。 */
private val FloatingNavCorner = 30.dp

/** 外壳内左右留白：让首尾胶囊与玻璃边缘保持呼吸感。 */
private val FloatingNavHorizontalPadding = 6.dp

/** 深色模式高亮绿（与底栏保持一致的高对比品牌浅绿）。 */
private val NavSelectedDark = Color(0xFF5BE39B)

/** 深色模式未选中文字：足够亮但不抢高亮。 */
private val NavUnselectedDark = Color(0xFFD5DEE8)

/**
 * 浅色模式未选中文字：刻意压深到 `#33414F`。
 *
 * 浅色玻璃托底是近白色，旧的 `#5A6878` 在亮玻璃上会明显发灰；压深后
 * 图标与文字都保持清晰，同时仍弱于选中态的深绿。
 */
private val NavUnselectedLight = Color(0xFF33414F)

/**
 * 通用「悬浮液态玻璃导航栏」。
 *
 * ## 渲染契约
 *
 * - 外壳**只**经由 [LiquidGlassSurface] + [LiquidGlassTier.FLOATING_CHROME] 渲染，
 *   因此自动继承三档画质：HIGH `vibrancy + blur + lens`、BALANCED 只模糊、REDUCED 纯托底描边，
 *   并自动带 `12.dp` 悬浮投影（外壳高度 60dp / 圆角 30dp）；模糊采样源是根布局唯一的
 *   `LocalLiquidBackdrop`（单层 `drawBackdrop`，绝无第二层 `graphicsLayer { renderEffect }`）；
 * - 活跃胶囊是**半透液态透镜胶囊**（v4）：完全融入底栏玻璃本体，只有一层纵向渐变
 *   （浅色 `White 0.46 → #0F172A 0.06` / 深色 `White 0.18 → White 0.10`）与一圈
 *   `0.75dp` 对角高光收边（顶部最亮），**无实心白块、无 `Modifier.shadow`、无模糊、无离屏图层**；
 *   几何由 [LiquidLensSpec] 统一给出：上下内缩 `4dp`、左右内缩 `3dp`、圆角 = 高度的一半；
 * - 胶囊的位移 / 拉伸**只在 `graphicsLayer { }` 绘制阶段读取** [Animatable]，拖动、
 *   弹簧回弹期间 0 次重组；
 * - 条目自身的颜色 / 缩放使用 `animate*AsState` 的 State 对象，同样在绘制阶段读取，
 *   不会把整条导航栏拖进逐帧重组；
 * - 浅色模式图标与文字使用深色前景（`#33414F` / `ActionGreenDeep`），不发灰。
 *
 * ## 手势契约
 *
 * - 点击任意条目：按下即把胶囊平滑移到指尖下方，松手落到该条目中心并切页；
 * - 水平拖拽：胶囊 1:1 粘滞跟随手指并做轻微横向拉伸，跨过条目边界时触发触觉反馈；
 * - **松手落点唯一**：无论点击还是连续拖拽，最终目标索引都由松手时的 x 坐标经
 *   [FloatingNavMetrics.targetIndexFor]（`roundToInt().coerceIn(...)`）算出，
 *   胶囊随后弹簧落到同一索引的中心 —— 视觉落点与切页结果 100% 一致；
 * - 指针被系统取消（来电 / 手势导航）时只回弹、不切页。
 *
 * @param items 条目（label + icon），空列表时组件不渲染任何内容。
 * @param selectedIndex 当前选中索引，越界会被安全收敛到合法范围。
 * @param onSelect 选中回调；只有松手落点与当前选中不同才会回调。
 */
@Composable
fun LiquidFloatingNavBar(
    items: List<LiquidNavItem>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    if (items.isEmpty()) return

    val dark = isGlassDark()
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val currentSelectedIndex by rememberUpdatedState(selectedIndex)
    val currentOnSelect by rememberUpdatedState(onSelect)

    var barWidthPx by remember { mutableFloatStateOf(0f) }
    val horizontalPaddingPx = with(density) { FloatingNavHorizontalPadding.toPx() }
    val metrics = remember(barWidthPx, items.size, horizontalPaddingPx) {
        computeFloatingNavMetrics(
            totalWidth = barWidthPx,
            itemCount = items.size,
            horizontalPadding = horizontalPaddingPx
        )
    }

    // 滑块位置 / 拉伸全部只被 graphicsLayer 读取：拖动与弹簧动画期间 0 次重组。
    val pillCenter = remember { Animatable(0f) }
    val pillStretch = remember { Animatable(0f) }
    val dragCenterPx = remember { mutableFloatStateOf(0f) }
    val dragStretchRaw = remember { mutableFloatStateOf(0f) }
    val isDraggingRaw = remember { mutableStateOf(false) }

    var isTouching by remember { mutableStateOf(false) }
    var isSettling by remember { mutableStateOf(false) }
    var hoveredIndex by remember {
        mutableIntStateOf(selectedIndex.coerceIn(0, items.lastIndex))
    }
    var pillInitialized by remember { mutableStateOf(false) }

    // 外部选中态变化 / 首次量出宽度 / 手势结束：平滑滑到目标条目中心。
    LaunchedEffect(selectedIndex, metrics, isTouching, isSettling) {
        val current = metrics ?: return@LaunchedEffect
        if (isTouching || isSettling) return@LaunchedEffect
        val safeIndex = selectedIndex.coerceIn(0, items.lastIndex)
        hoveredIndex = safeIndex
        val target = current.centerOf(safeIndex)
        if (!pillInitialized) {
            pillCenter.snapTo(target)
            pillInitialized = true
        } else {
            pillCenter.animateTo(target, LiquidSprings.tabIndicator)
        }
    }

    val pressScaleState = animateFloatAsState(
        targetValue = if (isTouching) 1.05f else 1f,
        animationSpec = spring(dampingRatio = 0.78f, stiffness = 360f),
        label = "liquidFloatingNavPress"
    )

    val activeIndex = if ((isTouching || isSettling) && hoveredIndex in items.indices) {
        hoveredIndex
    } else {
        selectedIndex.coerceIn(0, items.lastIndex)
    }

    val pillWidthDp = metrics?.let { current ->
        val itemWidthDp = with(density) { current.itemWidth.toDp() }
        LiquidLensSpec.widthFor(itemWidthDp).coerceAtMost(itemWidthDp)
    } ?: 0.dp
    val pillWidthPx = with(density) { pillWidthDp.toPx() }
    val pillHeightDp = LiquidLensSpec.heightFor(FloatingNavHeight)

    LiquidGlassSurface(
        modifier = modifier.height(FloatingNavHeight),
        tier = LiquidGlassTier.FLOATING_CHROME,
        cornerRadius = FloatingNavCorner
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .onSizeChanged { size ->
                    if (size.width > 0 && size.width.toFloat() != barWidthPx) {
                        barWidthPx = size.width.toFloat()
                    }
                }
                .pointerInput(items.size, metrics) {
                    val currentMetrics = metrics ?: return@pointerInput
                    val dragThresholdPx = with(density) { 4.dp.toPx() }
                    val stretchUnitPx = with(density) { 24.dp.toPx() }
                    var animationJob: Job? = null

                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        // 已经被更外层的手势接管：不抢事件。
                        if (down.isConsumed) return@awaitEachGesture
                        down.consume()

                        val startX = down.position.x
                        val startIndex = currentMetrics.targetIndexFor(startX)
                        val startCenter = currentMetrics.clampCenter(startX)

                        animationJob?.cancel()
                        isTouching = true
                        isSettling = false
                        isDraggingRaw.value = false
                        hoveredIndex = startIndex
                        dragCenterPx.floatValue = startCenter
                        dragStretchRaw.floatValue = 0f

                        var targetIndex = startIndex
                        var lastX = startX
                        var releaseX = startX
                        var dragging = false
                        var smoothStretch = 0f
                        var completed = false

                        // 点击：先让胶囊柔和滑到指尖下方，而不是瞬移。
                        animationJob = scope.launch {
                            if (!pillInitialized) {
                                pillCenter.snapTo(startCenter)
                                pillInitialized = true
                            } else {
                                pillCenter.animateTo(
                                    targetValue = startCenter,
                                    animationSpec = spring(
                                        dampingRatio = 0.82f,
                                        stiffness = 340f
                                    )
                                )
                            }
                        }

                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id }
                                ?: break
                            releaseX = change.position.x
                            if (!change.pressed) {
                                completed = change.changedToUp()
                                break
                            }

                            val currentX = change.position.x
                            val deltaX = currentX - lastX
                            lastX = currentX
                            if (!dragging &&
                                abs(currentX - startX) >= dragThresholdPx
                            ) {
                                dragging = true
                                animationJob?.cancel()
                                isDraggingRaw.value = true
                            }
                            if (dragging) {
                                val clamped = currentMetrics.clampCenter(currentX)
                                // 拖动时直接写绘制层状态：1:1 跟手，不启协程、不触发重组。
                                dragCenterPx.floatValue = clamped
                                val instantStretch =
                                    (abs(deltaX) / stretchUnitPx).coerceIn(0f, 0.16f)
                                smoothStretch = smoothStretch * 0.72f +
                                    instantStretch * 0.28f
                                dragStretchRaw.floatValue = smoothStretch

                                val nextIndex = currentMetrics.targetIndexFor(clamped)
                                if (nextIndex != targetIndex) {
                                    targetIndex = nextIndex
                                    hoveredIndex = nextIndex
                                    haptic.performHapticFeedback(
                                        HapticFeedbackType.TextHandleMove
                                    )
                                }
                            }
                            change.consume()
                        }

                        isTouching = false
                        if (!dragging) {
                            isDraggingRaw.value = false
                        }

                        if (!completed) {
                            // 系统取消：只回弹到当前选中项，绝不切页。
                            isDraggingRaw.value = false
                            isSettling = false
                            animationJob = scope.launch {
                                pillCenter.animateTo(
                                    targetValue = currentMetrics.centerOf(
                                        currentSelectedIndex.coerceIn(0, items.lastIndex)
                                    ),
                                    animationSpec = LiquidSprings.tabIndicator
                                )
                            }
                            scope.launch {
                                pillStretch.animateTo(
                                    targetValue = 0f,
                                    animationSpec = spring(
                                        dampingRatio = 0.72f,
                                        stiffness = 280f
                                    )
                                )
                            }
                            return@awaitEachGesture
                        }

                        // 唯一落点：拖拽用「松手位置」，点击用「按下位置」，
                        // 两者都经 roundToInt().coerceIn(0, lastIndex) 映射。
                        if (dragging) {
                            val clampedRelease = currentMetrics.clampCenter(releaseX)
                            dragCenterPx.floatValue = clampedRelease
                            targetIndex = currentMetrics.targetIndexFor(clampedRelease)
                        } else {
                            targetIndex = currentMetrics.targetIndexFor(startX)
                        }
                        hoveredIndex = targetIndex
                        val finalCenter = currentMetrics.centerOf(targetIndex)
                        val releaseStretch =
                            if (dragging) dragStretchRaw.floatValue else 0f

                        isSettling = true
                        animationJob = scope.launch {
                            if (dragging) {
                                // 先把动画起点对齐到松手位置，避免在 1 帧内跳回旧选中项。
                                pillCenter.snapTo(dragCenterPx.floatValue)
                                isDraggingRaw.value = false
                            }
                            pillCenter.animateTo(
                                targetValue = finalCenter,
                                animationSpec = LiquidSprings.tabIndicator
                            )
                            isSettling = false
                        }
                        scope.launch {
                            if (dragging) {
                                pillStretch.snapTo(releaseStretch)
                            }
                            pillStretch.animateTo(
                                targetValue = 0f,
                                animationSpec = spring(
                                    dampingRatio = 0.72f,
                                    stiffness = 280f
                                )
                            )
                        }
                        if (targetIndex != currentSelectedIndex) {
                            // 松手落点确定后：先给一次触觉反馈，再走切页回调。
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            currentOnSelect(targetIndex)
                        }
                    }
                }
        ) {
            // 活跃胶囊：半透液态透镜，位移 / 拉伸全部在绘制阶段读取，0 次重组。
            if (metrics != null && pillInitialized && pillWidthDp > 0.dp) {
                LiquidLensCapsule(
                    dark = dark,
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .width(pillWidthDp)
                        .height(pillHeightDp)
                        .graphicsLayer {
                            val centerX = if (isDraggingRaw.value) {
                                dragCenterPx.floatValue
                            } else {
                                pillCenter.value
                            }
                            val stretch = if (isDraggingRaw.value) {
                                dragStretchRaw.floatValue
                            } else {
                                pillStretch.value
                            }
                            translationX = centerX - pillWidthPx / 2f
                            val press = pressScaleState.value
                            scaleX = press * (1f + stretch)
                            scaleY = press * (1f - stretch * 0.42f)
                        }
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = FloatingNavHorizontalPadding),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(0.dp)
            ) {
                items.forEachIndexed { index, item ->
                    LiquidNavTab(
                        item = item,
                        selected = index == activeIndex,
                        dark = dark,
                        clickAction = {
                            if (index != selectedIndex) currentOnSelect(index)
                        },
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                    )
                }
            }
        }
    }
}

/** 单个悬浮导航条目：图标 + 文字，颜色与缩放在绘制阶段读取。 */
@Composable
private fun LiquidNavTab(
    item: LiquidNavItem,
    selected: Boolean,
    dark: Boolean,
    clickAction: () -> Unit,
    modifier: Modifier = Modifier
) {
    val contentColor by animateColorAsState(
        targetValue = when {
            selected && dark -> NavSelectedDark
            selected -> ActionGreenDeep
            dark -> NavUnselectedDark
            else -> NavUnselectedLight
        },
        animationSpec = androidx.compose.animation.core.tween(durationMillis = 180),
        label = "liquidFloatingNavColor"
    )
    val scaleState = animateFloatAsState(
        targetValue = if (selected) 1.04f else 1f,
        animationSpec = spring(
            dampingRatio = 0.78f,
            stiffness = 420f
        ),
        label = "liquidFloatingNavTabScale"
    )

    Column(
        modifier = modifier
            .semantics {
                role = Role.Tab
                this.selected = selected
                contentDescription = item.label
                // 无障碍点击走同一条切页路径，不依赖手势层。
                semanticsOnClick(label = item.label) {
                    clickAction()
                    true
                }
            }
            .graphicsLayer {
                // 仅绘制阶段读取，避免缩放动画逐帧重组整条导航栏。
                scaleX = scaleState.value
                scaleY = scaleState.value
            },
        horizontalAlignment = Alignment.CenterHorizontally,
        // v4：图标 + 标签作为整体在 Tab 内严格垂直居中，间距由 spacedBy 统一给出，
        // 不再用固定高度 Spacer 把文字顶到底部（真机上曾被误读成「文字贴底」）。
        verticalArrangement = Arrangement.spacedBy(
            LiquidLensSpec.IconLabelSpacing,
            Alignment.CenterVertically
        )
    ) {
        Icon(
            imageVector = item.icon,
            contentDescription = null,
            tint = contentColor,
            modifier = Modifier.size(LiquidLensSpec.IconSize)
        )
        Text(
            text = item.label,
            color = contentColor,
            fontSize = LiquidLensSpec.LabelFontSize,
            fontWeight = LiquidLensSpec.labelFontWeight(selected),
            maxLines = 1
        )
    }
}

// ===== 纯逻辑几何：便于 JVM 单测穷举「松手落点 ↔ Tab 索引」 =====

/**
 * 悬浮导航栏的条目几何。
 *
 * 条目严格等分 `totalWidth - horizontalPadding * 2`，不存在任何中心空洞。
 * 所有方法都是纯函数，不持有 Compose 状态。
 */
internal data class FloatingNavMetrics(
    val totalWidth: Float,
    val horizontalPadding: Float,
    val itemWidth: Float,
    val itemCount: Int
) {
    /** 第 [index] 个条目中心 x（相对导航栏左边缘）。 */
    fun centerOf(index: Int): Float {
        if (itemCount <= 0) return horizontalPadding
        val clamped = index.coerceIn(0, itemCount - 1)
        return horizontalPadding + clamped * itemWidth + itemWidth / 2f
    }

    /** 把胶囊中心限制在首尾条目中心之间，避免滑出玻璃外壳。 */
    fun clampCenter(x: Float): Float {
        if (itemCount <= 0) return x
        return x.coerceIn(centerOf(0), centerOf(itemCount - 1))
    }

    /**
     * 把任意 x 映射成**最近条目索引**。
     *
     * 这是手势落点的唯一真源：`roundToInt().coerceIn(0, itemCount - 1)`。
     * 胶囊最终弹簧到的 [centerOf] 与该索引严格同源，因此视觉落点与切页结果
     * 不可能出现「滑到 A、切到 B」的错位。
     */
    fun targetIndexFor(x: Float): Int {
        if (itemCount <= 0) return 0
        val continuousIndex = (x - horizontalPadding) / itemWidth - 0.5f
        return continuousIndex.roundToInt().coerceIn(0, itemCount - 1)
    }
}

/** 量出可用宽度后计算条目几何；宽度或条目数非法时返回 `null`。 */
internal fun computeFloatingNavMetrics(
    totalWidth: Float,
    itemCount: Int,
    horizontalPadding: Float
): FloatingNavMetrics? {
    if (totalWidth <= 0f || itemCount <= 0) return null
    val usable = totalWidth - horizontalPadding * 2f
    if (usable <= 0f) return null
    return FloatingNavMetrics(
        totalWidth = totalWidth,
        horizontalPadding = horizontalPadding,
        itemWidth = usable / itemCount,
        itemCount = itemCount
    )
}
