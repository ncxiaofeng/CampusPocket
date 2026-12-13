package com.ecut.campuspocket.ui.liquid

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsContext
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.layer.setOutline
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.GlobalPositionAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.platform.LocalGraphicsContext
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.ecut.campuspocket.ui.liquid.backdrop.LayerBackdrop
import com.ecut.campuspocket.ui.liquid.backdrop.LiquidBackdropEffectCache
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 全应用唯一的离屏背景录制源（v6 T2，**单层链式液态玻璃**）。
 *
 * 根布局只创建一个 `rememberLayerBackdrop()`，并把 `Modifier.layerBackdrop(backdrop)` 挂在
 * 包裹「底层背景 + 4 个一级 Tab 的 NavHost」的内容容器上；本 Local 负责把它下发给所有
 * 浮层 chrome（底栏 / `+` 岛 / 课表顶栏胶囊 / 顶部提示条）。
 *
 * 关键收益：底栏与悬浮胶囊采样的是**同一份**包含当前 Tab 全部滚动内容的离屏图层，
 * 因此「校园卡」页的流水（如 `南二11-1`、`+12.30`）滚到悬浮底栏背后时会被真实模糊，
 * 而不再是只模糊到一层空背景。
 *
 * 使用 [staticCompositionLocalOf]：录制源只创建一次，切换画质时不会重组整棵页面树。
 *
 * `null` 表示当前环境没有可用录制源（单测 / 预览 / 未接入的孤立组件），
 * 此时所有 chrome 自动退化为纯半透明托底，绝不空转一层离屏录制。
 */
val LocalLiquidBackdrop = staticCompositionLocalOf<LayerBackdrop?> { null }

/**
 * 浮层 chrome 在「画质档位 × 系统 API × 是否有录制源」下要执行的**单层链式** `RenderEffect` 计划。
 *
 * 这是 v6 T2 的唯一效果判定入口：渲染层只按本计划的布尔值/像素值拼一次 effects 链，
 * 绝不在外层再套第二层 `graphicsLayer { renderEffect }`。
 *
 * @property drawsBackdrop 是否执行 `Modifier.drawBackdrop`（false = 走纯半透托底 + 描边）。
 * @property appliesVibrancy 是否先叠 `vibrancy()`（饱和度 ×1.5，颜色过滤，成本极低）。
 * @property blurRadiusDp 链式 `blur()` 半径（dp）。0 表示不模糊。
 * @property usesLens 是否叠 `lens()` 边缘透镜折射（仅 HIGH + API 33+）。
 * @property lensRefractionHeightDp 透镜折射高度（dp，必须 ≤ 圆角）。
 * @property lensRefractionAmountDp 透镜折射位移量（dp）。
 * @property lensChromaticAberration 透镜是否带轻微色散。
 */
@Immutable
data class LiquidBackdropEffectPlan(
    val drawsBackdrop: Boolean,
    val appliesVibrancy: Boolean,
    val blurRadiusDp: Float,
    val usesLens: Boolean,
    val lensRefractionHeightDp: Float,
    val lensRefractionAmountDp: Float,
    val lensChromaticAberration: Boolean
) {
    companion object {
        /** 不执行任何离屏录制 / 效果链：REDUCED、API < 31、或没有录制源。 */
        val None = LiquidBackdropEffectPlan(
            drawsBackdrop = false,
            appliesVibrancy = false,
            blurRadiusDp = 0f,
            usesLens = false,
            lensRefractionHeightDp = 0f,
            lensRefractionAmountDp = 0f,
            lensChromaticAberration = false
        )
    }
}

/** 透镜折射高度：14dp（必须 ≤ shape 最小圆角；底栏 30dp / 胶囊 21dp / 圆形岛 29dp 均满足）。 */
private const val LensRefractionHeightDp = 14f

/** 透镜折射位移量：22dp，边缘微凸但中心文字不被拉弯。 */
private const val LensRefractionAmountDp = 22f

/**
 * 解析浮层 chrome 的单层链式效果计划（纯函数，便于 JVM 单测穷举三档画质 × API 边界）。
 *
 * 三档严格映射（判定复用 [resolveFloatingChromeOptics]，与既有 `LiquidGlassBottomBarQualityTest` 同源）：
 * - [LiquidGlassQuality.HIGH]：`vibrancy()` + `blur(14.dp)`，API 33+ 再叠
 *   `lens(14.dp, 22.dp, chromaticAberration = true)`；
 * - [LiquidGlassQuality.BALANCED]：`vibrancy()` + `blur(14.dp)`，**永不**折射；
 * - [LiquidGlassQuality.REDUCED]：完全跳过 `drawBackdrop`。
 *
 * 系统能力降级（红线）：
 * - API < 31（不支持 `RenderEffect` 模糊）→ 直接退化为 [LiquidBackdropEffectPlan.None]，
 *   渲染层走纯半透托底 + 1px 高光描边，绝不崩溃或黑屏；
 * - API 31 / 32 支持模糊但不支持 AGSL `RuntimeShader`（`lens` 依赖 API 33+）→ 只保留模糊。
 *
 * @param hasBackdrop 是否存在可用的全局 [LayerBackdrop] 录制源。
 */
fun resolveLiquidBackdropEffectPlan(
    quality: LiquidGlassQuality,
    sdkInt: Int,
    hasBackdrop: Boolean
): LiquidBackdropEffectPlan {
    val optics = resolveFloatingChromeOptics(
        quality = quality,
        sdkInt = sdkInt,
        hasHazeSource = hasBackdrop
    )
    if (!optics.samplesBackdrop || !optics.realtimeBlur) return LiquidBackdropEffectPlan.None

    val spec = LiquidGlassTokens.resolve(
        tier = LiquidGlassTier.FLOATING_CHROME,
        quality = quality,
        isDark = false
    )
    val useLens = optics.refraction && spec.enableRefraction
    return LiquidBackdropEffectPlan(
        drawsBackdrop = true,
        appliesVibrancy = true,
        blurRadiusDp = spec.blurRadius.value,
        usesLens = useLens,
        lensRefractionHeightDp = if (useLens) LensRefractionHeightDp else 0f,
        lensRefractionAmountDp = if (useLens) LensRefractionAmountDp else 0f,
        lensChromaticAberration = useLens
    )
}

/**
 * 浮层 chrome 的**单层链式**液态玻璃背景：在**同一个** [GraphicsLayer] 上依次完成
 * 离屏录制 → `vibrancy → blur → lens` chain RenderEffect → 合成回屏。
 *
 * ## 渲染契约
 *
 * - 背景层由本 Modifier 负责：把全局 [LayerBackdrop] 的离屏图层按当前 chrome 的
 *   位置/形状重采样进自己的图层，`onDrawSurface` 语义的托底色也画进同一层，
 *   然后挂**一条** `RenderEffect`（[LiquidBackdropEffectCache] 生成的 chain）；
 * - 高光描边仍由调用方的前景层绘制，因此这里不做库自带 highlight / shadow，
 *   保证浅色浮层的视觉语言与 v3 完全一致（`0.75dp` 定界轮廓 + `1dp` 对角镜面高光）；
 * - `REDUCED` / 无录制源 / API < 31 / 非圆角形状：**完全不挂**离屏特效，
 *   退化为 `background(containerColor, shape)`，零离屏、零 RenderEffect。
 *
 * 强调：这是唯一的一层 `RenderEffect`。外层 `LiquidGlassSurface` 只再叠一个纯
 * `drawWithCache` 前景描边层，不会出现「外层 graphicsLayer 再套一层 renderEffect」的嵌套。
 *
 * @param shape 必须是 [CornerBasedShape]（`lens` 依赖圆角半径，非圆角形状自动关闭折射）。
 * @param containerColor 玻璃体半透明托底色（由 [LiquidGlassTokens.resolve] 给出）。
 * @param isDark 当前明暗主题（仅用于阴影 / 描边令牌，效果链本身与明暗无关）。
 * @param quality 画质档位，默认读取根布局下发的 [LocalLiquidGlassQuality]。
 * @param backdrop 全局录制源，默认读取根布局下发的 [LocalLiquidBackdrop]。
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun Modifier.liquidBackdropChrome(
    shape: Shape,
    containerColor: Color,
    isDark: Boolean,
    quality: LiquidGlassQuality = LocalLiquidGlassQuality.current,
    backdrop: LayerBackdrop? = LocalLiquidBackdrop.current
): Modifier {
    val shapeSupportsLens = shape is CornerBasedShape
    val resolved = remember(quality, backdrop, shapeSupportsLens) {
        resolveLiquidBackdropEffectPlan(
            quality = quality,
            sdkInt = Build.VERSION.SDK_INT,
            hasBackdrop = backdrop != null
        )
    }
    val plan = if (shapeSupportsLens) {
        resolved
    } else {
        resolved.copy(
            usesLens = false,
            lensRefractionHeightDp = 0f,
            lensRefractionAmountDp = 0f,
            lensChromaticAberration = false
        )
    }

    // 红线：精简档 / 无录制源 / API < 31 一律不进入离屏 + RenderEffect 路径。
    if (!plan.drawsBackdrop || backdrop == null) {
        return background(containerColor, shape)
    }

    val graphicsContext = LocalGraphicsContext.current
    return this then LiquidBackdropChromeElement(
        backdrop = backdrop,
        shape = shape,
        surfaceColor = containerColor,
        plan = plan,
        graphicsContext = graphicsContext
    )
}

/**
 * 纯逻辑辅助：当前系统是否支持单层链式效果（供渲染层做快速短路，便于单测断言）。
 *
 * `isDark` 不参与判定：三档效果链与明暗无关，明暗只影响托底色与描边。
 */
fun supportsLiquidBackdropEffects(sdkInt: Int): Boolean = sdkInt >= 31

// ===== 渲染节点：唯一的一层离屏 + 唯一的一条 RenderEffect 链 =====

private class LiquidBackdropChromeElement(
    val backdrop: LayerBackdrop,
    val shape: Shape,
    val surfaceColor: Color,
    val plan: LiquidBackdropEffectPlan,
    val graphicsContext: GraphicsContext
) : ModifierNodeElement<LiquidBackdropChromeNode>() {

    override fun create(): LiquidBackdropChromeNode = LiquidBackdropChromeNode(
        backdrop = backdrop,
        shape = shape,
        surfaceColor = surfaceColor,
        plan = plan,
        graphicsContext = graphicsContext
    )

    override fun update(node: LiquidBackdropChromeNode) {
        node.update(backdrop, shape, surfaceColor, plan, graphicsContext)
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is LiquidBackdropChromeElement) return false
        return other.backdrop === backdrop &&
            other.shape == shape &&
            other.surfaceColor == surfaceColor &&
            other.plan == plan &&
            other.graphicsContext === graphicsContext
    }

    override fun hashCode(): Int {
        var result = System.identityHashCode(backdrop)
        result = 31 * result + shape.hashCode()
        result = 31 * result + surfaceColor.hashCode()
        result = 31 * result + plan.hashCode()
        result = 31 * result + System.identityHashCode(graphicsContext)
        return result
    }
}

private class LiquidBackdropChromeNode(
    var backdrop: LayerBackdrop,
    var shape: Shape,
    var surfaceColor: Color,
    var plan: LiquidBackdropEffectPlan,
    var graphicsContext: GraphicsContext
) : Modifier.Node(), DrawModifierNode, GlobalPositionAwareModifierNode {

    private var layer: GraphicsLayer? = null
    private var ownCoordinates: LayoutCoordinates? = null
    private val effectCache = LiquidBackdropEffectCache()

    private var geometryDirty = true
    private var lastVersion = Long.MIN_VALUE
    private var lastOffsetX = Float.NaN
    private var lastOffsetY = Float.NaN
    private var lastWidth = -1
    private var lastHeight = -1

    override fun onAttach() {
        layer = graphicsContext.createGraphicsLayer()
        backdrop.attachConsumer(this)
        geometryDirty = true
    }

    override fun onDetach() {
        backdrop.detachConsumer(this)
        layer?.let { graphicsContext.releaseGraphicsLayer(it) }
        layer = null
    }

    fun update(
        backdrop: LayerBackdrop,
        shape: Shape,
        surfaceColor: Color,
        plan: LiquidBackdropEffectPlan,
        graphicsContext: GraphicsContext
    ) {
        var changed = false
        if (this.graphicsContext !== graphicsContext) {
            layer?.let { this.graphicsContext.releaseGraphicsLayer(it) }
            layer = graphicsContext.createGraphicsLayer()
            this.graphicsContext = graphicsContext
            changed = true
        }
        if (this.backdrop !== backdrop) {
            this.backdrop.detachConsumer(this)
            this.backdrop = backdrop
            backdrop.attachConsumer(this)
            changed = true
        }
        if (this.shape != shape || this.surfaceColor != surfaceColor || this.plan != plan) {
            this.shape = shape
            this.surfaceColor = surfaceColor
            this.plan = plan
            changed = true
        }
        if (changed) {
            geometryDirty = true
            invalidateDraw()
        }
    }

    override fun onGloballyPositioned(coordinates: LayoutCoordinates) {
        ownCoordinates = coordinates
        invalidateDraw()
    }

    override fun ContentDrawScope.draw() {
        val layer = layer ?: return
        val surface = surfaceColor
        // 绝对防环兜底：如果本节点恰好被包裹在正在录制的 backdrop 内部，绝不采样自身图层。
        if (backdrop.isRecording) {
            drawRect(surface)
            return
        }
        val backdropCoordinates = backdrop.coordinates
        val own = ownCoordinates
        val width = size.width.roundToInt()
        val height = size.height.roundToInt()
        if (backdropCoordinates == null || own == null || width <= 0 || height <= 0) {
            // 首帧 / 脱离窗口：先画可读的半透托底，下一帧再进入单层效果链。
            drawRect(surface)
            return
        }

        val offset = try {
            backdropCoordinates.localPositionOf(own)
        } catch (_: Throwable) {
            Offset.Zero
        }
        val sizePx = Size(width.toFloat(), height.toFloat())
        val geometryChanged = geometryDirty ||
            width != lastWidth ||
            height != lastHeight ||
            offset.x != lastOffsetX ||
            offset.y != lastOffsetY

        if (geometryChanged) {
            val cornerPx = cornerRadiusPx(shape, sizePx, this)
            layer.renderEffect = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                effectCache.effectFor(
                    widthPx = width,
                    heightPx = height,
                    cornerRadiusPx = cornerPx,
                    plan = plan,
                    density = this
                )
            } else {
                null
            }
            // 圆角裁剪放在图层自身：不会多建一层，也不会让折射在四角画出直角亮边。
            layer.clip = true
            layer.setOutline(shape.createOutline(sizePx, layoutDirection, this))
            lastWidth = width
            lastHeight = height
            lastOffsetX = offset.x
            lastOffsetY = offset.y
            geometryDirty = false
            lastVersion = Long.MIN_VALUE
        }

        if (lastVersion != backdrop.contentVersion) {
            // 唯一的一次离屏录制：把全局背景图层平移到当前 chrome 的局部坐标系，
            // 再叠一层半透托底色；两者一起进入 chain RenderEffect。
            layer.record(IntSize(width, height)) {
                withTransform({ translate(-offset.x, -offset.y) }) {
                    drawLayer(backdrop.graphicsLayer)
                }
                drawRect(surface)
            }
            lastVersion = backdrop.contentVersion
        }

        drawLayer(layer)
    }
}

/** 从 [CornerBasedShape] 解析统一圆角像素值；非圆角形状返回 0（lens 会被关闭）。 */
private fun cornerRadiusPx(shape: Shape, size: Size, density: Density): Float {
    if (shape !is CornerBasedShape) return 0f
    val maxRadius = min(size.width, size.height) / 2f
    val topLeft = shape.topStart.toPx(size, density)
    val topRight = shape.topEnd.toPx(size, density)
    val bottomRight = shape.bottomEnd.toPx(size, density)
    val bottomLeft = shape.bottomStart.toPx(size, density)
    return min(minOf(topLeft, topRight), min(bottomRight, bottomLeft)).coerceIn(0f, maxRadius)
}
