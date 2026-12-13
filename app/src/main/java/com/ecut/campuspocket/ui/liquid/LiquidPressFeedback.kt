package com.ecut.campuspocket.ui.liquid

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick as semanticsOnClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import kotlinx.coroutines.launch
import kotlin.math.max

/**
 * 液态玻璃按压反馈：按下微放大 + 轻触振感 + 边界内微粘滞拉伸 + 滑出取消 / 滑回重选。
 *
 * ## 性能红线（与 AGSL 折射彻底解耦）
 *
 * - `scaleX / scaleY` **只在 `graphicsLayer { }` 内读取** `Animatable.value`，属于绘制阶段，
 *   触摸 / 弹簧回弹期间不触发任何 Compose 重组；
 * - 指尖径向聚光**只在 `drawWithContent { }` 内读取** `glowAlphaAnim.value`，
 *   同样只失效绘制，不会把 `RenderEffect` 所在的图层重新组合；
 * - 聚光用三圈同心圆模拟径向衰减（纯色绘制，0 次 Brush / Shader 分配）。
 *
 * ## 手势契约（滚动兼容是硬约束）
 *
 * - **按下阶段绝不 `down.consume()`**：`LazyColumn` 的 `scrollable` 必须能在 Main 阶段正常
 *   接管纵向拖动。老实现在按下就消费 down，会让父级滚动容器漏掉这次按下的初始事件，
 *   表现为「手指压在卡片上时列表启动滚动变钝 / 偶尔迟滞一帧」；
 * - **仅当「边界内有效抬起」触发点击时 `change.consume()`**：既避免与父级点击器重复响应，
 *   又不会在按下 / 拖动阶段抢走任何滚动事件；
 * - 一旦 `change.isConsumed`（上游滚动 / 拖拽已接管）→ 立即取消按压复位且**绝不触发 onClick**；
 * - `cancelOnDrag = true`（列表卡片）时，相对按下点的位移一旦超过 `viewConfiguration.touchSlop`
 *   就视为滚动：立即复位、不消费、不点击，因此 `LazyColumn` 的纵向滚动完全不被阻滞；
 * - `cancelOnDrag = false`（悬浮按钮）保留完整「边界内拖拽粘滞 + 滑出取消 / 滑回重选」手感：
 *   手指滑出边界 → 取消按压（回弹 + 聚光淡出），滑回边界内 → 重新进入按压态；
 * - 仅在「按下后仍在边界内抬起」时触发一次 onClick。
 *
 * 列表卡片的轻触振感被推迟到「确认是点击」的那一刻：滚动时每一次触摸都会先按下，
 * 若按下即振会变成「划一下震一下」，因此 `cancelOnDrag = true` 时只在有效抬起时振动。
 *
 * @param enabled 关闭时不做任何包装（直接返回原 Modifier）。
 * @param pressedScale 按下时的目标缩放（默认 1.06f 的轻微放大）。
 * @param cancelOnDrag 是否在位移超过 `touchSlop` 时立即取消按压（列表 / 网格子项必须为 `true`；
 *   悬浮按钮传 `false` 以保留「边界内拖拽粘滞」的手感）。
 * @param glowColor 指尖聚光色（默认半透明白）。
 * @param onClick 有效的点击回调（仅在边界内抬起且未被上游消费时调用）。
 */
fun Modifier.liquidPressFeedback(
    enabled: Boolean = true,
    pressedScale: Float = 1.06f,
    cancelOnDrag: Boolean = false,
    glowColor: Color = Color.White.copy(alpha = 0.28f),
    onClick: () -> Unit
): Modifier {
    if (!enabled) return this
    return composed {
        val scope = rememberCoroutineScope()
        val haptics = LocalHapticFeedback.current
        val currentOnClick = rememberUpdatedState(onClick)

        // 三个 state 都只在绘制阶段读取（graphicsLayer / drawWithContent），写入不会触发重组。
        val pressScale = remember { Animatable(1f) }
        val glowAlpha = remember { Animatable(0f) }
        val glowCenter = remember { mutableStateOf(Offset.Unspecified) }
        val stickyStretch = remember { mutableStateOf(Offset.Zero) }

        fun animatePress() {
            scope.launch { pressScale.animateTo(pressedScale, LiquidSprings.press) }
            scope.launch { glowAlpha.animateTo(1f, GlowInSpec) }
        }

        fun animateRelease() {
            scope.launch { pressScale.animateTo(1f, LiquidSprings.release) }
            scope.launch { glowAlpha.animateTo(0f, GlowOutSpec) }
            stickyStretch.value = Offset.Zero
        }

        this
            .semantics {
                role = Role.Button
                // 无障碍点击：读当前回调，避免持有过期 lambda。
                semanticsOnClick(label = null) {
                    currentOnClick.value()
                    true
                }
            }
            .graphicsLayer {
                // 红线：缩放只在这里读 Animatable.value，不参与重组。
                val scale = pressScale.value
                scaleX = scale * (1f + stickyStretch.value.x * StickyStretchFactor)
                scaleY = scale * (1f + stickyStretch.value.y * StickyStretchFactor)
            }
            .drawWithContent {
                drawContent()
                // 红线：聚光透明度只在这里读取，绘制阶段失效，与底层 RenderEffect 解耦。
                val alpha = glowAlpha.value
                if (alpha <= 0.01f) return@drawWithContent
                val center = glowCenter.value.let { position ->
                    if (position.isValid()) position else Offset(size.width / 2f, size.height / 2f)
                }
                val radius = max(size.minDimension * 0.42f, 1f)
                val core = glowColor.copy(alpha = glowColor.alpha * alpha)
                // 三圈同心圆近似径向衰减：越靠中心越亮，0 次 Brush / Shader 分配。
                drawCircle(
                    color = core.copy(alpha = core.alpha * 0.62f),
                    radius = radius * 0.55f,
                    center = center
                )
                drawCircle(
                    color = core.copy(alpha = core.alpha * 0.22f),
                    radius = radius,
                    center = center
                )
                drawCircle(
                    color = core.copy(alpha = core.alpha * 0.07f),
                    radius = radius * 1.7f,
                    center = center
                )
            }
            .pointerInput(pressedScale, cancelOnDrag) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    // 已经被更外层的手势（父 clickable / 拖拽）接管：不抢事件、不做反馈。
                    if (down.isConsumed) return@awaitEachGesture

                    // 关键（滚动兼容）：这里**绝不消费 down**。
                    // 悬浮按钮没有滚动父级，不消费 down 也不会丢事件；
                    // 而列表卡片一旦消费 down，父级 scrollable 的拖动启动就会被拖慢 / 漏事件。
                    val downPosition = down.position
                    val width = size.width.toFloat()
                    val height = size.height.toFloat()
                    val touchSlop = viewConfiguration.touchSlop
                    var pressed = true
                    glowCenter.value = downPosition
                    stickyStretch.value = stickyStretchOf(downPosition, width, height)
                    // 悬浮按钮：按下即振，手感跟手；
                    // 列表卡片：滚动里的每次触摸都会按下，推迟到「确认点击」再振。
                    if (!cancelOnDrag) {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    }
                    animatePress()

                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Main)
                        val change = event.changes.firstOrNull { it.id == down.id }
                        if (change == null) {
                            // 指针被系统取消（来电 / 手势导航）：静默复位，不触发点击。
                            pressed = false
                            animateRelease()
                            break
                        }

                        if (change.isConsumed) {
                            // 上游滚动容器 / 拖拽已接管：取消按压复位且不触发 onClick，
                            // 否则会劫持 LazyColumn 的纵向滚动。
                            pressed = false
                            animateRelease()
                            break
                        }

                        if (cancelOnDrag &&
                            (change.position - downPosition).getDistance() > touchSlop
                        ) {
                            // 列表卡片：越过 touchSlop 即视为滚动。
                            // 不消费事件、立即复位、绝不 onClick —— 纵向滚动完全不被打断。
                            pressed = false
                            animateRelease()
                            break
                        }

                        val inside = isInsideBounds(change.position, width, height)
                        if (change.changedToUp()) {
                            if (pressed && inside) {
                                // 只在「边界内有效抬起」时消费 up：避免与父级点击器重复响应，
                                // 按下与拖动阶段始终保持「零消费」，滚动不会被阻滞。
                                change.consume()
                                if (cancelOnDrag) {
                                    haptics.performHapticFeedback(
                                        HapticFeedbackType.TextHandleMove
                                    )
                                }
                                currentOnClick.value()
                            }
                            animateRelease()
                            break
                        }

                        glowCenter.value = change.position
                        if (inside) {
                            // 边界内：轻微粘滞拉伸跟随指尖位置（最大 ±2.5%）。
                            stickyStretch.value = stickyStretchOf(change.position, width, height)
                            if (!pressed) {
                                // 滑出后又滑回：重新进入按压态（「重选」语义）。
                                pressed = true
                                animatePress()
                            }
                        } else {
                            stickyStretch.value = Offset.Zero
                            if (pressed) {
                                pressed = false
                                animateRelease()
                            }
                        }
                    }
                }
            }
    }
}

/** 聚光淡入时长：要足够快，才像「指尖按下瞬间亮起」。 */
private val GlowInSpec: AnimationSpec<Float> = tween(durationMillis = 90)

/** 聚光淡出时长：比淡入慢一档，松手后余辉自然收掉。 */
private val GlowOutSpec: AnimationSpec<Float> = tween(durationMillis = 180)

/** 边界内微粘滞拉伸系数：单轴最多 ±2.5%，肉眼看是「软」而不是「变形」。 */
private const val StickyStretchFactor = 0.025f

/** 手指是否仍在组件边界内（含边界线）。 */
private fun isInsideBounds(position: Offset, width: Float, height: Float): Boolean =
    position.x >= 0f &&
        position.y >= 0f &&
        position.x <= width &&
        position.y <= height

/**
 * 把指尖位置映射成 `[-1, 1]` 的归一化拉伸方向：
 * 越靠右 / 下，拉伸越向外，形成边界内「微粘滞」的手感。
 */
private fun stickyStretchOf(position: Offset, width: Float, height: Float): Offset {
    if (width <= 0f || height <= 0f) return Offset.Zero
    return Offset(
        x = ((position.x / width) * 2f - 1f).coerceIn(-1f, 1f),
        y = ((position.y / height) * 2f - 1f).coerceIn(-1f, 1f)
    )
}
