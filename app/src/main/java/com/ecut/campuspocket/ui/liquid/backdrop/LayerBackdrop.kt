package com.ecut.campuspocket.ui.liquid.backdrop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.GlobalPositionAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.platform.LocalGraphicsContext
import androidx.compose.ui.unit.IntSize
import kotlin.math.roundToInt

/**
 * 全应用唯一的离屏背景录制源（v6 T2，**单层链式液态玻璃**）。
 *
 * 根布局只创建一个实例，并把 [Modifier.layerBackdrop] 挂在包裹「底层背景 + 全部一级 Tab」
 * 的内容容器上；所有浮层 chrome（底栏 / `+` 岛 / 课表顶栏胶囊 / 顶部提示条）通过
 * `LocalLiquidBackdrop` 采样同一份离屏图层。
 *
 * 与 `dev.chrisbanes.haze` 的 `hazeSource` 的关键差异：
 * - 这里**只录制、不加特效**，录制层原样合成回屏；
 * - 模糊 / 透镜折射由消费方（[com.ecut.campuspocket.ui.liquid.liquidBackdropChrome]）
 *   在自己的**单个** `GraphicsLayer` 上以 chain RenderEffect 一次算完；
 * - 录制完成后通过 [markRecorded] 直接 `invalidateDraw()` 下游消费者，
 *   不需要 snapshot 状态，也没有每帧重组。
 */
@Stable
class LayerBackdrop internal constructor(
    /** 根内容容器的离屏图层：录制「背景 + 当前 Tab 的全部滚动内容」。 */
    val graphicsLayer: GraphicsLayer
) {
    /** 录制容器在窗口中的坐标：消费方据此把背景对齐到自己的局部坐标系。 */
    internal var coordinates: LayoutCoordinates? = null

    /**
     * 内容版本号：每完成一次离屏录制 +1。
     *
     * 消费方在 `draw()` 里比较版本号即可跳过「内容没变」时的重复录制，
     * 空闲帧不产生任何额外的离屏开销。
     */
    internal var contentVersion: Long = 0L
        private set

    /** 重入保护：正在录制本 backdrop 时，禁止内部子节点反过来 drawLayer(this) 造成 RenderNode 死循环。 */
    internal var isRecording: Boolean = false

    /** 已挂载的 chrome 绘制节点：录制完成时逐个失效，让它们在同一帧重新采样背景。 */
    private val consumers = ArrayList<DrawModifierNode>(4)

    internal fun attachConsumer(node: DrawModifierNode) {
        if (!consumers.contains(node)) consumers.add(node)
    }

    internal fun detachConsumer(node: DrawModifierNode) {
        consumers.remove(node)
    }

    internal fun markRecorded() {
        contentVersion++
        for (index in consumers.indices) {
            consumers[index].invalidateDraw()
        }
    }
}

/**
 * 创建并记住唯一的 [LayerBackdrop]。
 *
 * 图层来自 `LocalGraphicsContext`（Compose 1.7.6 已提供），随组合销毁自动释放；
 * 组件级预览 / 单测里没有 Compose Owner 时才会读到默认值，因此调用方只在根布局使用。
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun rememberLayerBackdrop(): LayerBackdrop {
    val graphicsContext = LocalGraphicsContext.current
    val layer = remember(graphicsContext) { graphicsContext.createGraphicsLayer() }
    DisposableEffect(graphicsContext, layer) {
        onDispose { graphicsContext.releaseGraphicsLayer(layer) }
    }
    return remember(layer) { LayerBackdrop(layer) }
}

/**
 * 把 Composable 的全部内容录制进 [backdrop] 的离屏图层。
 *
 * 实现要点（Compose 1.7.6）：
 * - 用 `DrawScope.record(graphicsLayer, size) { ... }` 把当前绘制上下文临时切到离屏图层；
 * - 先 `record` 再 `drawLayer`，内容只真正绘制一次（写入图层），屏幕上是图层合成结果；
 * - 不需要 Haze 的第二套采样管线，也不产生第二层 RenderEffect。
 */
fun Modifier.layerBackdrop(backdrop: LayerBackdrop): Modifier =
    this then LayerBackdropElement(backdrop)

private class LayerBackdropElement(
    val backdrop: LayerBackdrop
) : ModifierNodeElement<LayerBackdropNode>() {

    override fun create(): LayerBackdropNode = LayerBackdropNode(backdrop)

    override fun update(node: LayerBackdropNode) {
        node.backdrop = backdrop
        node.invalidateDraw()
    }

    override fun equals(other: Any?): Boolean =
        other is LayerBackdropElement && other.backdrop === backdrop

    override fun hashCode(): Int = System.identityHashCode(backdrop)
}

private class LayerBackdropNode(
    var backdrop: LayerBackdrop
) : Modifier.Node(), DrawModifierNode, GlobalPositionAwareModifierNode {

    override fun ContentDrawScope.draw() {
        val width = size.width.roundToInt()
        val height = size.height.roundToInt()
        if (width <= 0 || height <= 0) {
            drawContent()
            return
        }
        // 关键：GraphicsLayer.record 会临时把当前 DrawScope 的绘制上下文切到 backdrop 图层，
        // 因此这一次 drawContent() 直接写进离屏层，屏幕只做一次 drawLayer 合成。
        backdrop.isRecording = true
        try {
            backdrop.graphicsLayer.record(IntSize(width, height)) {
                this@draw.drawContent()
            }
        } finally {
            backdrop.isRecording = false
        }
        drawLayer(backdrop.graphicsLayer)
        backdrop.markRecorded()
    }

    override fun onGloballyPositioned(coordinates: LayoutCoordinates) {
        backdrop.coordinates = coordinates
    }

    override fun onDetach() {
        backdrop.coordinates = null
    }
}
