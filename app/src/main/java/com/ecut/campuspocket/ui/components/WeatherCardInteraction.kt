package com.ecut.campuspocket.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * 卡片几何注册表：记录每张 [AppCard] 在 root 坐标系里的矩形，供前景天气交互层使用。
 *
 * 性能契约（真机 120Hz 丝滑滚动的关键）：
 * - 内部**必须是普通 [ConcurrentHashMap]**，**严禁**使用 `mutableStateMapOf`。
 *   后者会把每次位置更新写进 Compose 快照系统，滚动期间每帧都要触发重组；
 * - 对外暴露的 [cards] 快照只在增删改时重建一次数组，绘制帧直接读 `@Volatile` 引用，
 *   因此滚动的每一帧都是**零重组、零集合分配**；
 * - 已离开组合树的卡片由 [AppCard] 的 `DisposableEffect` 在 `onDispose` 中 [remove]。
 */
class WeatherCardBoundsRegistry {

    private val bounds = ConcurrentHashMap<Int, Rect>()

    /** 供绘制阶段直接读取的稳定快照：仅在增删改时替换引用。 */
    @Volatile
    private var snapshot: Array<Rect> = EMPTY_RECTS

    /** 上报一张卡片的最新位置（root 坐标系）。尺寸非正时忽略。 */
    fun update(cardId: Int, rect: Rect) {
        if (rect.width <= 0f || rect.height <= 0f) return
        val previous = bounds.put(cardId, rect)
        if (previous != rect) snapshot = bounds.values.toTypedArray()
    }

    /** 卡片离开组合树时移除，避免绘制阶段拿到已经滚走的旧矩形。 */
    fun remove(cardId: Int) {
        if (bounds.remove(cardId) != null) snapshot = bounds.values.toTypedArray()
    }

    /** 当前全部已注册矩形（绘制阶段使用，零分配）。 */
    fun cards(): Array<Rect> = snapshot

    /** 当前注册数量（供测试与调试使用）。 */
    fun size(): Int = bounds.size

    /**
     * 过滤出与 [viewport] 有交集、且面积有效的卡片矩形，最多返回 [limit] 个。
     *
     * 纯函数、无副作用（不改内部状态），便于 JVM 单测覆盖「可见过滤」逻辑。
     */
    fun visibleCards(viewport: Rect, limit: Int = 8): List<Rect> {
        if (limit <= 0) return emptyList()
        val result = ArrayList<Rect>(limit)
        for (rect in snapshot) {
            if (rect.width <= 0f || rect.height <= 0f) continue
            // 垂直方向无交集 = 已经滚出视口，不必参与雨雪截断与高光绘制。
            if (rect.bottom <= viewport.top || rect.top >= viewport.bottom) continue
            if (rect.right <= viewport.left || rect.left >= viewport.right) continue
            result.add(rect)
            if (result.size >= limit) break
        }
        return result
    }

    companion object {
        private val EMPTY_RECTS = emptyArray<Rect>()
        private val CARD_ID = AtomicInteger(0)

        /** 为一张卡片分配稳定且唯一的整数 ID（同一组合位置反复重组也复用同一个）。 */
        fun nextCardId(): Int = CARD_ID.incrementAndGet()
    }
}

/**
 * 向下下发卡片注册表；无 provider（预览 / 独立弹窗）时为 null，
 * [AppCard] 自动跳过位置上报，不影响任何渲染。
 *
 * 使用 [staticCompositionLocalOf] 而非 `compositionLocalOf`：
 * 注册表在整个应用生命周期内是同一个实例，不需要任何订阅与失效传播。
 */
val LocalWeatherCardRegistry = staticCompositionLocalOf<WeatherCardBoundsRegistry?> { null }

/** 前景粒子种子：确定性伪随机，零每帧 GC。 */
private data class ForegroundSeed(
    val x: Float,
    val y: Float,
    val speed: Float,
    val depth: Float,
    val phase: Float
)

/** 记录前景层自身在 root 坐标系中的原点，用于把 root 坐标换算成绘制坐标。 */
private class OverlayOrigin {
    @Volatile var x: Float = 0f
    @Volatile var y: Float = 0f
}

/** 预分配种子数量：雨滴 / 雪花共用同一批确定性伪随机值（雨丝需 40~55 根，故取 56）。 */
private const val SEED_COUNT = 56

/** 前景层最多同时交互的卡片数量，避免长列表把前景绘制拖垮。 */
private const val MAX_INTERACTIVE_CARDS = 6

/**
 * 「天气 × 卡片」前景物理交互层。
 *
 * 放置在 `CampusPocketRoot` 中 `NavHost` 之上、`LiquidGlassBottomBar` 之下，
 * 纯 [Canvas] 绘制，**绝不挂 `pointerInput` / `clickable`**，因此完全不拦截触摸事件，
 * 下面的列表照常滑动、卡片照常点击。
 *
 * 按天气类型渲染真实物理反馈：
 * - [WeatherScene.RAIN] / [WeatherScene.THUNDER]：细密景深分层雨丝（40~55 根，线宽 0.7~1.3dp，
 *   近亮远暗微斜）落到任一已注册卡片顶边即截断，并在落点抛出 2~3 颗微小抛物线弹跳水珠
 *   （半径 1.0~1.8dp、0.25~0.4s 生命、重力回落消散）+ 顶边水光微闪；
 *   卡片顶边另随机点缀 2~3 颗挂边水珠；雨丝进入卡片正文区（`top + 8dp` 以下）时 alpha 降到 0.15 倍，
 *   不遮挡卡片内文字；滚动列表时随新顶边卡片实时跟随（注册表仍为 `ConcurrentHashMap`，零重组）；
 * - [WeatherScene.SNOW]：雪花落至卡片顶边消融（留一下柔和消融光晕），
 *   同时在可见卡片顶部圆角弧线上绘制半透明薄积雪高光边（随滚动实时贴合）；
 * - [WeatherScene.CLEAR]：白天从右上角投射 3 道柔和丁达尔光束越过卡片上方，
 *   并在每张卡片迎光面叠加暖金镜面高光；夜间改为冷银色月光扫光；
 * - [WeatherScene.CLOUDY] / [WeatherScene.FOG]：顶部标题区 1~2 层极柔和缓慢流动的体积薄雾，
 *   外加 1~2 缕极淡（alpha ≤ 0.08）薄雾慢速轻掠卡片缝隙。
 *
 * 功耗：仅在宿主 `RESUMED` 且非省电模式下推进帧循环；退出前台立即停帧，后台零耗电。
 */
@Composable
fun WeatherForegroundOverlay(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val atmosphere by WeatherAtmosphereState.state.collectAsStateWithLifecycle()
    val registry = LocalWeatherCardRegistry.current
    val dark = isGlassDark()
    val motionEnabled = remember(context) { isWeatherMotionEnabled(context) }
    val scene = atmosphere.scene
    val animated = motionEnabled && scene != WeatherScene.DEFAULT

    // 时间只在 Draw 阶段读取；帧循环写入普通 FloatState，不触发任何重组。
    val elapsedSecState = remember { mutableFloatStateOf(0f) }

    LaunchedEffect(lifecycleOwner, scene, motionEnabled) {
        if (!animated) return@LaunchedEffect
        val isParticleScene = scene == WeatherScene.RAIN ||
            scene == WeatherScene.THUNDER ||
            scene == WeatherScene.SNOW
        // 雨雪需要 60fps 的落点触感；薄雾/光束慢速漂移 30fps 已足够丝滑。
        val minFrameIntervalNanos = if (isParticleScene) 16_000_000L else 33_000_000L
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            var lastTickNanos = 0L
            while (true) {
                withFrameNanos { frameNanos ->
                    if (lastTickNanos == 0L) {
                        lastTickNanos = frameNanos
                    } else if (frameNanos - lastTickNanos >= minFrameIntervalNanos) {
                        val dt = ((frameNanos - lastTickNanos) / 1_000_000_000f)
                            .coerceIn(0f, 0.08f)
                        elapsedSecState.floatValue = (elapsedSecState.floatValue + dt) % 3600f
                        lastTickNanos = frameNanos
                    }
                }
            }
        }
    }

    val origin = remember { OverlayOrigin() }
    // 预分配确定性伪随机种子（雨滴 / 雪花共用），零每帧 GC。
    val seeds = remember {
        List(SEED_COUNT) { index ->
            fun frac(v: Double) = (v - kotlin.math.floor(v)).toFloat()
            val h1 = frac(sin(index * 12.9898 + 1.23) * 43758.5453)
            val h2 = frac(sin(index * 78.233 + 4.56) * 24634.6345)
            val h3 = frac(sin(index * 39.425 + 7.89) * 19532.1234)
            ForegroundSeed(
                x = h1,
                y = h2,
                speed = 0.45f + 0.95f * h3,
                depth = 0.35f + 0.65f * h3,
                phase = h1 * 2f * PI.toFloat()
            )
        }
    }

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .onGloballyPositioned { coordinates ->
                val position = coordinates.positionInRoot()
                origin.x = position.x
                origin.y = position.y
            }
    ) {
        if (!animated) return@Canvas
        val t = elapsedSecState.floatValue
        val tiltX = WeatherTiltProbe.x
        val tiltY = WeatherTiltProbe.y
        // 视口用 root 坐标表达，交给注册表做可见过滤（已滚出屏幕的卡片不参与交互）。
        val viewport = Rect(
            origin.x,
            origin.y,
            origin.x + size.width,
            origin.y + size.height
        )
        val cards = registry?.visibleCards(viewport, MAX_INTERACTIVE_CARDS).orEmpty()

        translate(left = -origin.x, top = -origin.y) {
            when (scene) {
                WeatherScene.RAIN, WeatherScene.THUNDER -> drawRainCardInteraction(
                    t = t,
                    dark = dark,
                    seeds = seeds,
                    level = if (scene == WeatherScene.THUNDER) 1f else atmosphere.intensity.level,
                    tiltX = tiltX,
                    tiltY = tiltY,
                    cards = cards
                )

                WeatherScene.SNOW -> drawSnowCardInteraction(
                    t = t,
                    dark = dark,
                    seeds = seeds,
                    level = atmosphere.intensity.level,
                    tiltX = tiltX,
                    tiltY = tiltY,
                    cards = cards
                )

                WeatherScene.CLEAR -> drawClearCardInteraction(
                    t = t,
                    dark = dark,
                    night = atmosphere.isNight,
                    tiltX = tiltX,
                    tiltY = tiltY,
                    cards = cards
                )

                WeatherScene.CLOUDY, WeatherScene.FOG -> drawMistCardInteraction(
                    t = t,
                    dark = dark,
                    fog = scene == WeatherScene.FOG,
                    cards = cards
                )

                WeatherScene.DEFAULT -> Unit
            }
        }
    }
}

// ---------------------------------------------------------------------------
// 雨 / 雷阵雨
// ---------------------------------------------------------------------------

/** 雨丝在卡片正文区的避让透明度（契约：0.15 倍）。 */
private const val RAIN_CARD_BODY_ALPHA = 0.15f

/** 卡片顶边圆角过渡区（dp）：雨滴进入该纵向区间即视为命中了顶边弧面。 */
private const val CARD_TOP_TRANSITION_DP = 10f

/** 正文避让起始偏移（dp）：`rect.top + 8dp` 以下视为卡片正文区域。 */
private const val CARD_BODY_INSET_DP = 8f

/** 弹跳水珠最长生命期（秒）：撞击后超过该时长就不再绘制（契约 0.25~0.4s）。 */
private const val CARD_BOUNCE_LIFE_MAX = 0.40f

/**
 * 细密景深雨丝 + 卡片顶边弹跳水珠 + 正文避让。
 *
 * 分层（`depth` ∈ 0.35..1.0，共 40~55 根）：
 * - 近景（depth 高）：线宽 ~1.3dp、更亮更长，落点水珠更大；
 * - 远景（depth 低）：线宽 ~0.7dp、更暗更短，形成真正的景深层次。
 *
 * 碰撞（`ConcurrentHashMap` 快照，零重组、零每帧分配）：
 * - 雨滴头部越过可见卡片顶边（`rect.top` ± 10dp 圆角过渡区）时截断；
 * - 在撞击点抛出 2~3 颗微小抛物线水珠（半径 1.0~1.8dp，0.25~0.4s 生命，重力下落消散）；
 * - 雨丝一旦进入 `rect.top + 8dp` 以下的正文区，立即截断在卡片顶边并把 alpha 降到 0.15 倍，
 *   只在卡片边缘留下几乎看不见的极淡残影，不遮挡、不干扰卡片内文字阅读。
 */
private fun DrawScope.drawRainCardInteraction(
    t: Float,
    dark: Boolean,
    seeds: List<ForegroundSeed>,
    level: Float,
    tiltX: Float,
    tiltY: Float,
    cards: List<Rect>
) {
    val w = size.width
    val h = size.height
    if (w <= 0f || h <= 0f) return

    val rainColor = if (dark) Color(0xFFD6ECFF) else Color(0xFF5E97C8)
    val splashColor = if (dark) Color(0xFFEAF6FF) else Color(0xFFA9CBE6)
    // 细密分层：40（小雨）~ 55（雷阵雨 / 暴雨）根。
    val count = (40 + (15 * level).toInt()).coerceIn(40, SEED_COUNT)
    val slant = 0.16f + 0.09f * level
    val speedMul = 0.85f + 0.55f * level
    val bodyInset = CARD_BODY_INSET_DP * density
    val edgeBand = CARD_TOP_TRANSITION_DP * density

    for (i in 0 until count) {
        val seed = seeds[i]
        // 纵向循环相位 ∈ [0,1)：同一相位既驱动绘制，也用于反推撞击时刻。
        val phase = wrappedFraction(seed.y + t * seed.speed * speedMul / RAIN_Y_RANGE)
        val yProgress = phase * RAIN_Y_RANGE - 0.10f
        val xDrift = yProgress * slant * 0.8f + tiltX * 0.03f * seed.depth
        val x = ((((seed.x + xDrift) % 1.10f + 1.10f) % 1.10f) - 0.05f) * w
        val tiltShift = tiltY * 0.012f * seed.depth
        val headY = (yProgress + tiltShift) * h
        // 景深分层：线宽 0.7dp（远）~ 1.3dp（近），长度同步拉伸。
        val strokeW = (0.7f + 0.6f * seed.depth) * density
        val length = (14f + 22f * seed.depth) * density * (0.85f + 0.3f * level)
        val alpha = ((if (dark) 0.24f else 0.20f) * (0.42f + 0.58f * seed.depth))
            .coerceIn(0f, 0.42f)
        // 该雨滴走完一个纵向循环所需的秒数（速度已归一化到「屏幕高度 / 秒」）。
        val cycleSeconds = (RAIN_Y_RANGE / (seed.speed * speedMul).coerceAtLeast(0.05f))
            .coerceIn(0.2f, 12f)

        var stopY = headY
        var drawAlpha = alpha
        var hitCardTop = -1f
        for (card in cards) {
            if (x < card.left + 4f * density || x > card.right - 4f * density) continue
            val top = card.top
            if (headY > top + bodyInset) {
                // 深入卡片内部（rect.top + 8dp 以下）：截断在顶边，alpha 降到 0.15 倍残影，
                // 雨丝绝不压到卡片正文，阅读不受任何干扰。
                stopY = top
                drawAlpha = alpha * RAIN_CARD_BODY_ALPHA
            } else if (headY > top - edgeBand) {
                // 顶边 ± 圆角过渡区：雨丝停在该卡片的可见顶边上（完整亮度）。
                stopY = top
            }
            if (headY > top) {
                // 独立反推「距头部越过顶边过去了多久」：让弹跳水珠在越过顶边后的
                // 0.25~0.4s 内自然出现（无论雨滴此刻已落到多深），无需保存粒子状态。
                val topPhase = ((top / h - tiltShift) + 0.10f) / RAIN_Y_RANGE
                val sinceImpact = wrappedFraction(phase - topPhase) * cycleSeconds
                if (sinceImpact <= CARD_BOUNCE_LIFE_MAX) hitCardTop = top
            }
            break
        }

        drawLine(
            color = rainColor.copy(alpha = drawAlpha),
            start = Offset(x - length * slant, stopY - length),
            end = Offset(x, stopY),
            strokeWidth = strokeW,
            cap = StrokeCap.Round
        )

        if (hitCardTop >= 0f) {
            val topPhase = ((hitCardTop / h - tiltShift) + 0.10f) / RAIN_Y_RANGE
            val sinceImpact = wrappedFraction(phase - topPhase) * cycleSeconds
            // 顶边水光微闪：撞击后 0.18s 内快速衰减。
            val flash = (1f - sinceImpact / 0.18f).coerceIn(0f, 1f)
            if (flash > 0f) {
                drawLine(
                    color = Color.White.copy(alpha = 0.34f * flash),
                    start = Offset(x - 7f * density, hitCardTop),
                    end = Offset(x + 7f * density, hitCardTop),
                    strokeWidth = 1.1f * density,
                    cap = StrokeCap.Round
                )
            }
            // 2~3 颗微小抛物线弹跳水珠（0.25~0.4s 生命，重力回落消散）。
            drawTopEdgeBounceDrops(
                cx = x,
                topY = hitCardTop,
                seed = seed,
                sinceImpact = sinceImpact,
                color = splashColor,
                count = if (seed.depth > 0.62f) 3 else 2
            )
        }
    }

    // 卡片顶边的挂边水珠（带白色高光点）
    for (card in cards) {
        drawHangingDroplets(card = card, dark = dark, t = t, cardSeed = card.left.toInt())
    }
}

/** 雨丝纵向循环跨度：`yProgress = fract(...) * RAIN_Y_RANGE - 0.10`。 */
private const val RAIN_Y_RANGE = 1.15f

/** 归一化到 [0, 1) 的小数部分（负数也正确包裹）。 */
private fun wrappedFraction(value: Float): Float {
    val frac = value % 1f
    return if (frac < 0f) frac + 1f else frac
}

/**
 * 卡片顶边的 2~3 颗微小弹跳水珠：半径 1.0~1.8dp，生命 0.25~0.4s，
 * 以抛物线飞起后自然受重力回落并淡出。
 *
 * [sinceImpact] 是距最近一次撞顶的秒数：只有撞顶后 0.25~0.4s 内才可见，
 * 因此水珠是**真正撞击时才出现**，随后被重力拉回、迅速消散。
 * 整个过程零对象分配，滚动中也保持零 GC、零重组。
 */
private fun DrawScope.drawTopEdgeBounceDrops(
    cx: Float,
    topY: Float,
    seed: ForegroundSeed,
    sinceImpact: Float,
    color: Color,
    count: Int
) {
    // 生命期 0.25~0.4s（近景水珠稍长，更有体积感）。
    val life = 0.25f + 0.15f * seed.depth
    if (sinceImpact < 0f || sinceImpact > life) return
    for (k in 0 until count) {
        val dir = if (count == 1) 0f else (k.toFloat() / (count - 1) * 2f - 1f)
        // 每颗水珠起飞时刻略微错开（0 ~ 0.09s），形成自然的连续弹跳。
        val own = sinceImpact - k * 0.045f
        if (own < 0f) continue
        val staggered = (own / life).coerceIn(0f, 1f)
        val spread = 7f * density * (0.7f + seed.depth * 0.6f)
        // 水平抛物位移 + 垂直抛物线（先上后下，重力主导回落）。
        val px = cx + dir * spread * staggered * 1.8f
        val rise = 13f * density * (0.7f + abs(dir) * 0.5f)
        val py = topY - (rise * staggered - rise * 1.9f * staggered * staggered)
        val dropFade = 1f - staggered
        // 半径 1.0dp（远/小）~ 1.8dp（近/大）。
        val radius = (1.0f + 0.8f * seed.depth) * density * (0.72f + 0.28f * dropFade)
        drawCircle(
            color = color.copy(alpha = (0.62f * dropFade).coerceIn(0f, 0.62f)),
            radius = radius,
            center = Offset(px, py)
        )
        // 高光点：让水珠有体积感（只有近景水珠带）。
        if (seed.depth > 0.5f) {
            drawCircle(
                color = Color.White.copy(alpha = (0.68f * dropFade).coerceIn(0f, 0.68f)),
                radius = (radius * 0.34f).coerceAtLeast(0.4f),
                center = Offset(px - radius * 0.3f, py - radius * 0.32f)
            )
        }
    }
}

/** 卡片顶边 2~3 颗透明挂边水珠，带白色高光点；位置由卡片自身几何确定性推导。 */
private fun DrawScope.drawHangingDroplets(
    card: Rect,
    dark: Boolean,
    t: Float,
    cardSeed: Int
) {
    val usableWidth = card.width - 24f * density
    if (usableWidth <= 0f) return
    val bodyColor = if (dark) Color(0xFFCFE6F7) else Color(0xFFB9D8EC)
    val count = if (usableWidth > 180f * density) 3 else 2
    for (k in 0 until count) {
        val h = abs(sin((cardSeed + k * 37) * 12.9898f))
        val h2 = abs(sin((cardSeed + k * 53) * 78.233f))
        val cx = card.left + 12f * density + usableWidth * h
        val wobble = sin(t * (0.6f + h2 * 0.5f) + k) * 0.6f * density
        val cy = card.top + 2.2f * density + wobble
        val r = (1.9f + h2 * 1.5f) * density
        drawCircle(color = bodyColor.copy(alpha = 0.42f), radius = r, center = Offset(cx, cy))
        drawCircle(
            color = Color.White.copy(alpha = 0.86f),
            radius = (r * 0.34f).coerceAtLeast(0.5f),
            center = Offset(cx - r * 0.32f, cy - r * 0.34f)
        )
    }
}

// ---------------------------------------------------------------------------
// 雪
// ---------------------------------------------------------------------------

private fun DrawScope.drawSnowCardInteraction(
    t: Float,
    dark: Boolean,
    seeds: List<ForegroundSeed>,
    level: Float,
    tiltX: Float,
    tiltY: Float,
    cards: List<Rect>
) {
    val w = size.width
    val h = size.height
    if (w <= 0f || h <= 0f) return

    // 1. 可见卡片顶部圆角弧线上的半透明薄积雪高光边（随滚动实时贴合）
    for (card in cards) {
        drawSnowRim(card = card, dark = dark)
    }

    // 2. 雪花：落到卡片顶边即消融，先截断并留一下柔和消融光晕
    val snowColor = if (dark) Color(0xFFF0F9FF) else Color.White
    val count = (14 + (10 * level).toInt()).coerceIn(14, SEED_COUNT)
    val speedMul = 0.10f + 0.06f * level
    for (i in 0 until count) {
        val seed = seeds[i]
        val yProgress = (seed.y + t * seed.speed * speedMul) % 1.12f - 0.06f
        val sway = sin(t * (0.9f + seed.depth * 0.6f) + seed.phase) * w * 0.03f
        val x = (seed.x + tiltX * 0.024f * seed.depth) * w + sway
        val headY = (yProgress + tiltY * 0.014f * seed.depth) * h
        val radius = (1.5f + 2.6f * seed.depth) * density
        val alpha = ((if (dark) 0.55f else 0.70f) * (0.4f + 0.6f * seed.depth))
            .coerceIn(0f, 0.9f)

        var stopY = headY
        var melt = -1f
        for (card in cards) {
            if (x < card.left + radius || x > card.right - radius) continue
            if (headY > card.top && headY < card.top + radius * 2.2f) {
                stopY = card.top
                melt = ((headY - card.top) / (radius * 2.2f)).coerceIn(0f, 1f)
                break
            }
        }

        drawCircle(
            color = snowColor.copy(alpha = alpha),
            radius = radius,
            center = Offset(x, stopY)
        )
        if (melt >= 0f) {
            // 消融光晕：极柔和的一圈白色扩散
            drawCircle(
                color = Color.White.copy(alpha = 0.26f * (1f - melt)),
                radius = radius * (1.4f + melt * 1.8f),
                center = Offset(x, stopY)
            )
        }
    }
}

/** 卡片顶部圆角弧线的薄积雪高光边：顶部一条亮边 + 左右两个圆角小弧。 */
private fun DrawScope.drawSnowRim(card: Rect, dark: Boolean) {
    val r = AppCardShapeRadius.toPx().coerceAtMost(card.height * 0.5f)
    if (r <= 0f || card.width <= r * 2f) return
    val alpha = if (dark) 0.20f else 0.46f
    val width = 1.6f * density
    drawLine(
        color = Color.White.copy(alpha = alpha),
        start = Offset(card.left + r, card.top + width * 0.5f),
        end = Offset(card.right - r, card.top + width * 0.5f),
        strokeWidth = width,
        cap = StrokeCap.Round
    )
    drawArc(
        color = Color.White.copy(alpha = alpha * 0.82f),
        startAngle = 180f,
        sweepAngle = 90f,
        useCenter = false,
        topLeft = Offset(card.left + width * 0.5f, card.top + width * 0.5f),
        size = Size(r * 2f, r * 2f),
        style = Stroke(width = width)
    )
    drawArc(
        color = Color.White.copy(alpha = alpha * 0.82f),
        startAngle = 270f,
        sweepAngle = 90f,
        useCenter = false,
        topLeft = Offset(card.right - r * 2f - width * 0.5f, card.top + width * 0.5f),
        size = Size(r * 2f, r * 2f),
        style = Stroke(width = width)
    )
}

// ---------------------------------------------------------------------------
// 晴
// ---------------------------------------------------------------------------

private fun DrawScope.drawClearCardInteraction(
    t: Float,
    dark: Boolean,
    night: Boolean,
    tiltX: Float,
    tiltY: Float,
    cards: List<Rect>
) {
    val w = size.width
    val h = size.height
    if (w <= 0f || h <= 0f) return

    if (!night) {
        // 1. 右上角射出的 3 道柔和丁达尔光束，越过卡片上方
        val beamColor = if (dark) Color(0xFFFFE3B5) else Color(0xFFFFF1CE)
        val baseAlpha = if (dark) 0.075f else 0.11f
        for (k in 0 until 3) {
            val angle = -(26f + k * 11f) + tiltX * 2.4f
            val beamWidth = w * (0.085f + k * 0.02f)
            val startX = w * (0.78f + k * 0.06f)
            val startY = -h * 0.06f + tiltY * h * 0.01f
            val breathe = 0.78f + 0.22f * sin(t * 0.42f + k * 1.7f)
            val beamAlpha = baseAlpha * breathe
            rotate(degrees = angle, pivot = Offset(startX, startY)) {
                drawRect(
                    brush = Brush.horizontalGradient(
                        colors = listOf(
                            Color.Transparent,
                            beamColor.copy(alpha = beamAlpha),
                            Color.Transparent
                        ),
                        startX = startX - beamWidth * 0.5f,
                        endX = startX + beamWidth * 0.5f
                    ),
                    topLeft = Offset(startX - beamWidth * 0.5f, startY),
                    size = Size(beamWidth, h * 0.92f)
                )
            }
        }
        // 2. 每张卡片迎光面（右上）的暖金镜面高光
        for (card in cards) {
            drawCardWarmSpecular(card = card, t = t, tiltX = tiltX)
        }
    } else {
        // 夜间：冷银色月光扫光，缓慢横扫过卡片上方与卡片迎光面
        val moonColor = Color(0xFFCFE2FF)
        val sweep = 0.5f + 0.5f * sin(t * 0.30f + tiltX * 0.2f)
        val bandX = w * (0.15f + sweep * 0.7f)
        val bandW = w * 0.42f
        rotate(degrees = -18f + tiltY * 3f, pivot = Offset(bandX, h * 0.12f)) {
            drawRect(
                brush = Brush.horizontalGradient(
                    colors = listOf(
                        Color.Transparent,
                        moonColor.copy(alpha = if (dark) 0.07f else 0.10f),
                        Color.Transparent
                    ),
                    startX = bandX - bandW * 0.5f,
                    endX = bandX + bandW * 0.5f
                ),
                topLeft = Offset(bandX - bandW * 0.5f, -h * 0.05f),
                size = Size(bandW, h * 0.95f)
            )
        }
        for (card in cards) {
            // 冷银月光在卡片左上迎光面
            drawLine(
                brush = Brush.horizontalGradient(
                    colors = listOf(
                        moonColor.copy(alpha = if (dark) 0.22f else 0.30f),
                        Color.Transparent
                    ),
                    startX = card.left,
                    endX = card.left + card.width * 0.55f
                ),
                start = Offset(card.left + 2f * density, card.top + 1.4f * density),
                end = Offset(card.left + card.width * 0.55f, card.top + 1.4f * density),
                strokeWidth = 1.2f * density,
                cap = StrokeCap.Round
            )
        }
    }
}

/** 卡片迎光面（右上）的暖金镜面高光：一条亮边 + 一枚柔和暖光斑。 */
private fun DrawScope.drawCardWarmSpecular(card: Rect, t: Float, tiltX: Float) {
    val warm = Color(0xFFFFDCA6)
    val breathe = 0.82f + 0.18f * sin(t * 0.55f)
    val rimEnd = card.left + card.width * (0.82f + tiltX * 0.04f)
    drawLine(
        brush = Brush.horizontalGradient(
            colors = listOf(
                Color.Transparent,
                warm.copy(alpha = 0.36f * breathe),
                warm.copy(alpha = 0.14f * breathe)
            ),
            startX = card.left + card.width * 0.35f,
            endX = rimEnd
        ),
        start = Offset(card.left + card.width * 0.35f, card.top + 1.3f * density),
        end = Offset(rimEnd, card.top + 1.3f * density),
        strokeWidth = 1.3f * density,
        cap = StrokeCap.Round
    )
    val glowCenter = Offset(card.right - card.width * 0.16f, card.top + card.height * 0.10f)
    val glowRadius = (card.width * 0.34f).coerceAtLeast(12f * density)
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(
                warm.copy(alpha = 0.16f * breathe),
                Color.Transparent
            ),
            center = glowCenter,
            radius = glowRadius
        ),
        radius = glowRadius,
        center = glowCenter
    )
}

// ---------------------------------------------------------------------------
// 云 / 雾
// ---------------------------------------------------------------------------

private fun DrawScope.drawMistCardInteraction(
    t: Float,
    dark: Boolean,
    fog: Boolean,
    cards: List<Rect>
) {
    val w = size.width
    val h = size.height
    if (w <= 0f || h <= 0f) return
    val mistColor = if (dark) Color(0xFFD3E2EE) else Color.White
    // 契约：极淡（alpha ≤ 0.08）
    val baseAlpha = if (fog) 0.070f else 0.050f

    // 1. 顶部标题区的 1~2 层体积薄雾：极柔和、缓慢横向流动，
    //    让标题像是浮在穿行的雾气里（fog 两层，cloudy 一层）。
    val titleWisps = if (fog) 2 else 1
    for (k in 0 until titleWisps) {
        val drift = sin(t * (0.09f + k * 0.04f) + k * 1.9f)
        val cx = w * (0.44f + k * 0.20f) + drift * w * 0.26f
        val cy = h * (0.075f + k * 0.075f) + cos(t * 0.07f + k) * h * 0.010f
        val radius = w * (0.66f - k * 0.10f)
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    mistColor.copy(alpha = baseAlpha * (0.9f - k * 0.22f)),
                    Color.Transparent
                ),
                center = Offset(cx, cy),
                radius = radius
            ),
            radius = radius,
            center = Offset(cx, cy)
        )
    }

    // 2. 沿着卡片缝隙慢速掠过的薄雾（没有卡片时退化为全屏漂移）。
    val wisps = if (fog) 2 else 1
    for (k in 0 until wisps) {
        val anchorY = cards.getOrNull(k)?.let { it.top - it.height * 0.06f }
            ?: h * (0.42f + k * 0.16f)
        val drift = sin(t * (0.16f + k * 0.05f) + k * 2.1f)
        val cx = w * (0.42f + k * 0.18f) + drift * w * 0.30f
        val cy = anchorY + cos(t * 0.12f + k) * h * 0.012f
        val radius = w * (0.55f + k * 0.12f)
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    mistColor.copy(alpha = baseAlpha),
                    Color.Transparent
                ),
                center = Offset(cx, cy),
                radius = radius
            ),
            radius = radius,
            center = Offset(cx, cy)
        )
    }
}
