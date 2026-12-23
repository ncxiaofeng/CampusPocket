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
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.ecut.campuspocket.R
import com.ecut.campuspocket.data.calendar.SeasonalTheme
import com.ecut.campuspocket.ui.theme.ChampagneGlow
import com.ecut.campuspocket.ui.theme.ChristmasBerry
import com.ecut.campuspocket.ui.theme.LunarGoldGlow
import com.ecut.campuspocket.ui.theme.LunarVermilion
import com.ecut.campuspocket.ui.theme.LocalSeasonalTheme
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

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
     * 过滤出与 [viewport] 有交集、且面积有效的卡片矩形，按 `top` 升序（屏幕自上而下）
     * 返回最多 [limit] 个。
     *
     * 返回顺序是物理契约的一部分：雨丝 / 雪花的碰撞检测按列表顺序取**第一个**命中的卡片，
     * 因此必须严格保持「最顶部的卡片排在最前」，否则雨滴会穿到下方卡片背后。
     * 排序发生在截断之前，保证 [limit] 截掉的是屏幕更下方的卡片。
     *
     * 纯函数、无副作用（不改内部状态），便于 JVM 单测覆盖「可见过滤 + 排序」逻辑。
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
        }
        // 严格按屏幕「从上到下」排序：`ConcurrentHashMap` 的遍历顺序既不保证注册顺序、
        // 也不保证按 top 排序，不排序时雨滴可能先命中下方卡片、从下方卡片背后穿过。
        // 排序后碰撞检测永远优先砸在最顶部可见卡片的 26dp 圆角弧边上；
        // 列表滚动时 top 实时变化，命中会自然切换到新的最顶部卡片。
        result.sortBy { it.top }
        // 截断必须发生在排序之后：先截断再排序可能丢掉真正最顶部的卡片。
        while (result.size > limit) {
            result.removeAt(result.size - 1)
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

/** 预分配种子数量：雨滴 / 雪花共用同一批确定性伪随机值（雨丝需 45~60 根，故取 64）。 */
private const val SEED_COUNT = 64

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
 * - [WeatherScene.RAIN] / [WeatherScene.THUNDER]：**亮白细密雨丝**（45~60 根，按近/中/远景深分层，
 *   线宽 0.7~1.3dp，近亮远暗微斜）落到任一已注册卡片顶边即截断，落点高度由 [cardTopSurfaceY]
 *   沿卡片 **26dp 圆角弧面**逐 x 求解（贴着弧边真实碰撞），并在落点抛出 2~3 颗微小抛物线弹跳水珠
 *   （半径 1.0~1.8dp、0.25~0.4s 生命、重力回落消散）+ 贴合弧面切线的撞击微闪；
 *   卡片顶边**不再绘制任何常驻圆形水珠**；雨丝进入卡片正文区（弧面 + 8dp 以下）时
 *   alpha 降到 0.15 倍，不遮挡卡片内文字；滚动列表时随新顶边卡片实时跟随
 *   （注册表仍为 `ConcurrentHashMap`，零重组）；
 * - [WeatherScene.SNOW]：**径向羽化的柔焦雪花**（`White 0.85 → IceBlue 0.45 → Transparent`，
 *   远景 1.4dp 微粒 ~ 近景 4.2dp 失焦柔光，每颗独立摇摆相位）落至卡片顶边消融
 *   （留一圈柔和消融光晕），同时在可见卡片顶部圆角弧线上绘制半透明薄积雪高光边
 *   （随滚动实时贴合）。降雪**只在这一层绘制一次**，背景层 AGSL 分支不再叠加雪花；
 * - [WeatherScene.CLEAR]：白天从右上角太阳投射 3 道柔和丁达尔光束越过卡片上方，
 *   并在每张 26dp 圆角卡片内部（严格 `clipPath`）叠加**液态玻璃折射光晕**
 *   + 迎光弧面微光（越靠上的卡片越亮、下方自然衰减，随陀螺仪倾角轻微流动）；
 *   夜间改为冷银色月光扫光。**晴夜不再绘制任何闪烁星点**；
 * - [WeatherScene.CLOUDY] / [WeatherScene.FOG]：顶部标题区 1~2 层极柔和缓慢流动的体积薄雾；
 *   雾天额外用真实 `weather_cloud_wispy` 贴图叠 1~2 缕极柔和雾缕（`alpha ≤ 0.14`）
 *   缓慢掠过顶部标题与卡片缝隙，形状来自真实雾缕照片而不是圆形柔光斑。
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
    val seasonalTheme = LocalSeasonalTheme.current
    val seasonalActive = seasonalTheme != SeasonalTheme.NONE
    val motionEnabled = remember(context) { isWeatherMotionEnabled(context) }
    val scene = atmosphere.scene
    val animated = motionEnabled && (scene != WeatherScene.DEFAULT || seasonalActive)

    // 前景雾缕使用的真实薄云贴图：与背景层同样**只解码一次并 remember 缓存**，
    // 绘制阶段零解码、零分配。仅 CLOUDY / FOG 会真正用到，其他场景不受影响。
    val wispyCloud = ImageBitmap.imageResource(R.drawable.weather_cloud_wispy)

    // 时间只在 Draw 阶段读取；帧循环写入普通 FloatState，不触发任何重组。
    val elapsedSecState = remember { mutableFloatStateOf(0f) }

    LaunchedEffect(lifecycleOwner, scene, motionEnabled, seasonalActive) {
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
                    cards = cards,
                    wispy = wispyCloud
                )

                WeatherScene.DEFAULT -> Unit
            }

            // 限时节日前景：只画克制的暖金 / 流金微光与极轻雪粒，不挂任何描边细线；
            // 全部限制在顶部标题区与屏幕两侧，绝不压到卡片正文。
            if (seasonalActive) {
                drawSeasonalForeground(
                    theme = seasonalTheme,
                    dark = dark,
                    t = t,
                    seeds = seeds,
                    tiltX = tiltX,
                    tiltY = tiltY
                )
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
 * 卡片顶边在横坐标 [x] 处的真实高度（已含 26dp 圆角弧面），root 坐标系。
 *
 * 卡片是 `RoundedCornerShape(26.dp)` 的圆角矩形，顶边并不是一条水平直线：
 * 左右各有一段 90° 圆弧。雨丝截断、弹跳水珠起跳点、撞击微闪如果统一使用
 * `card.top`，在卡片左右两侧就会「悬空」在圆角外侧的空气里（真机可见缺陷）。
 *
 * [radiusPx] 为卡片圆角半径（[AppCardShapeRadius] 的像素值），这里会先收敛到
 * 不超过宽高一半，避免退化矩形上出现负的弧长：
 * - 中段 `x ∈ (left + r)..(right - r)`：即顶边直线段，直接返回 `card.top`；
 * - 左圆角弧段 `x < left + r`：以圆心 `(left + r, top + r)` 的圆方程求解，
 *   `dx = (left + r) - x`，`y = top + r - sqrt(r² - dx²)`；
 * - 右圆角弧段 `x > right - r`：同理 `dx = x - (right - r)`。
 *
 * 纯函数、无分配，可在 JVM 单测中直接覆盖（见 `WeatherCardBoundsRegistryTest`）。
 */
internal fun cardTopSurfaceY(card: Rect, x: Float, radiusPx: Float): Float {
    val r = radiusPx
        .coerceAtMost(card.width / 2f)
        .coerceAtMost(card.height / 2f)
    if (r <= 0f) return card.top
    return when {
        x < card.left + r -> {
            val dx = (card.left + r) - x
            card.top + r - sqrt((r * r - dx * dx).coerceAtLeast(0f))
        }
        x > card.right - r -> {
            val dx = x - (card.right - r)
            card.top + r - sqrt((r * r - dx * dx).coerceAtLeast(0f))
        }
        else -> card.top
    }
}

/**
 * **亮白细密雨丝** + 卡片顶边弹跳水珠 + 正文避让。
 *
 * 分层（`depth` ∈ 0.35..1.0，共 45~60 根）：
 * - 近景（depth 高）：线宽 ~1.3dp、更亮更长，落点水珠更大；
 * - 远景（depth 低）：线宽 ~0.7dp、更暗更短，形成真正的景深层次。
 *
 * 颜色刻意用**近乎纯白的冷白**（深色 `#F2FAFF` / 浅色 `#EAF5FF`）：
 * 饱和蓝灰雨幕上灰蓝雨丝会整个融进背景，只有亮白细丝才根根分明。
 *
 * 碰撞（`ConcurrentHashMap` 快照，零重组、零每帧分配）：
 * - 落点一律取 [cardTopSurfaceY]：卡片 26dp 圆角弧面沿真实几何逐 x 求解，
 *   雨丝在弧面上「贴着玻璃」截断，不会悬空在圆角外侧；
 * - 撞击点的瞬时微闪改为**贴合弧面的极短切线光**（按该点斜率取切线方向），
 *   不再画一条平直横线（那条横线在弧段上会明显穿出卡片轮廓）；
 * - 在撞击点抛出 2~3 颗微小抛物线水珠（半径 1.0~1.8dp，0.25~0.4s 生命，重力下落消散），
 *   每颗水珠的起跳高度同样取自身横坐标处的弧面高度；
 * - 雨丝一旦进入 `surfaceY + 8dp` 以下的正文区，立即截断并把 alpha 降到 0.15 倍，
 *   只在卡片边缘留下几乎看不见的极淡残影，不遮挡、不干扰卡片内文字阅读。
 *
 * 卡片顶边不再绘制任何常驻圆形水珠（旧的 `drawHangingDroplets` 已删除）：
 * 那批「挂边水珠」不跟随弧面、不随雨势变化，看起来像粘在卡片上的脏点。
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

    // 饱和天空上的**亮白细密雨丝**：深色模式用近乎纯白的冷白，
    // 浅色模式也不再是灰蓝（灰蓝雨丝落在饱和蓝灰雨幕上几乎看不见），改用明亮冷白。
    val rainColor = if (dark) Color(0xFFF2FAFF) else Color(0xFFEAF5FF)
    val splashColor = if (dark) Color(0xFFFFFFFF) else Color(0xFFF8FCFF)
    // 细密分层：45（小雨）~ 60（雷阵雨 / 暴雨）根。
    val count = (45 + (15 * level).toInt()).coerceIn(45, SEED_COUNT)
    val slant = 0.16f + 0.09f * level
    val speedMul = 0.85f + 0.55f * level
    val bodyInset = CARD_BODY_INSET_DP * density
    val edgeBand = CARD_TOP_TRANSITION_DP * density
    // 与 `AppCard` 的 26dp 圆角保持一致，弧面高度才与真实卡片边缘重合。
    val cardCornerRadiusPx = AppCardShapeRadius.toPx()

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
        // 亮白细密雨丝：亮度整体抬高（0.28~0.52），近景更实、远景更淡，
        // 在饱和蓝灰雨幕上仍然根根分明（旧版 0.20 的灰蓝几乎融进背景）。
        val alpha = ((if (dark) 0.34f else 0.30f) * (0.42f + 0.58f * seed.depth))
            .coerceIn(0f, 0.52f)
        // 该雨滴走完一个纵向循环所需的秒数（速度已归一化到「屏幕高度 / 秒」）。
        val cycleSeconds = (RAIN_Y_RANGE / (seed.speed * speedMul).coerceAtLeast(0.05f))
            .coerceIn(0.2f, 12f)

        var stopY = headY
        var drawAlpha = alpha
        var hitCard: Rect? = null
        var hitSurfaceY = -1f
        for (card in cards) {
            if (x < card.left + 4f * density || x > card.right - 4f * density) continue
            // 该横坐标处卡片顶边的真实高度（26dp 圆角弧面）。
            val surfaceY = cardTopSurfaceY(card, x, cardCornerRadiusPx)
            // 若该卡片顶边已滚出屏幕上方，雨滴跳过它自动落到当前屏幕内最靠上的可见卡片顶边。
            if (surfaceY < 0f) continue
            if (headY > surfaceY + bodyInset) {
                // 深入卡片内部（弧面顶 + 8dp 以下）：截断在弧面，alpha 降到 0.15 倍残影，
                // 雨丝绝不压到卡片正文，阅读不受任何干扰。
                stopY = surfaceY
                drawAlpha = alpha * RAIN_CARD_BODY_ALPHA
            } else if (headY > surfaceY - edgeBand) {
                // 顶边 ± 圆角过渡区：雨丝停在弧面上（完整亮度）。
                stopY = surfaceY
            }
            if (headY > surfaceY) {
                // 独立反推「距头部越过顶边过去了多久」：让弹跳水珠在越过顶边后的
                // 0.25~0.4s 内自然出现（无论雨滴此刻已落到多深），无需保存粒子状态。
                val topPhase = ((surfaceY / h - tiltShift) + 0.10f) / RAIN_Y_RANGE
                val sinceImpact = wrappedFraction(phase - topPhase) * cycleSeconds
                if (sinceImpact <= CARD_BOUNCE_LIFE_MAX) {
                    hitCard = card
                    hitSurfaceY = surfaceY
                }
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

        val landedCard = hitCard
        if (landedCard != null && hitSurfaceY >= 0f) {
            val topPhase = ((hitSurfaceY / h - tiltShift) + 0.10f) / RAIN_Y_RANGE
            val sinceImpact = wrappedFraction(phase - topPhase) * cycleSeconds
            // 撞击瞬时微闪：0.18s 内快速衰减。
            val flash = (1f - sinceImpact / 0.18f).coerceIn(0f, 1f)
            if (flash > 0f) {
                drawArcSurfaceFlash(
                    card = landedCard,
                    x = x,
                    surfaceY = hitSurfaceY,
                    radiusPx = cardCornerRadiusPx,
                    flash = flash
                )
            }
            // 2~3 颗微小抛物线弹跳水珠（0.25~0.4s 生命，重力回落消散）。
            drawTopEdgeBounceDrops(
                cx = x,
                card = landedCard,
                radiusPx = cardCornerRadiusPx,
                seed = seed,
                sinceImpact = sinceImpact,
                color = splashColor,
                count = if (seed.depth > 0.62f) 3 else 2
            )
        }
    }
}

/**
 * 撞击点的瞬时微闪：贴着 26dp 圆角弧面的**极短切线光**，而不是平直横线。
 *
 * 弧面在 [x] 处的斜率由 [cardTopSurfaceY] 采样相邻两点求得（中段斜率为 0，
 * 自动退化为水平短线；进入左右圆角后切线逐渐竖起，正好沿玻璃边缘流动）。
 * 另叠一枚极小的柔和点光，强调「水珠真的砸在玻璃面上」。
 */
private fun DrawScope.drawArcSurfaceFlash(
    card: Rect,
    x: Float,
    surfaceY: Float,
    radiusPx: Float,
    flash: Float
) {
    val sample = 1.5f * density
    val slope = (cardTopSurfaceY(card, x + sample, radiusPx) -
        cardTopSurfaceY(card, x - sample, radiusPx)) / (sample * 2f)
    // 归一化切线方向 (1, slope)。
    val norm = sqrt(1f + slope * slope)
    val halfLen = 5.5f * density
    val dx = halfLen / norm
    val dy = slope * dx
    drawLine(
        color = Color.White.copy(alpha = 0.50f * flash),
        start = Offset(x - dx, surfaceY - dy),
        end = Offset(x + dx, surfaceY + dy),
        strokeWidth = 1.1f * density,
        cap = StrokeCap.Round
    )
    drawCircle(
        color = Color.White.copy(alpha = 0.30f * flash),
        radius = 2.2f * density * (0.6f + 0.4f * flash),
        center = Offset(x, surfaceY)
    )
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
 * 每颗水珠的起跳高度由自身横坐标处的 26dp 圆角弧面高度决定
 * （[cardTopSurfaceY]），所以贴着圆角溅起的水珠不会悬空在卡片外。
 * 整个过程零对象分配，滚动中也保持零 GC、零重组。
 */
private fun DrawScope.drawTopEdgeBounceDrops(
    cx: Float,
    card: Rect,
    radiusPx: Float,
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
        val launchY = cardTopSurfaceY(card, px, radiusPx)
        val rise = 13f * density * (0.7f + abs(dir) * 0.5f)
        val py = launchY - (rise * staggered - rise * 1.9f * staggered * staggered)
        val dropFade = 1f - staggered
        // 半径 1.0dp（远/小）~ 1.8dp（近/大）。
        val radius = (1.0f + 0.8f * seed.depth) * density * (0.72f + 0.28f * dropFade)
        drawCircle(
            color = color.copy(alpha = (0.80f * dropFade).coerceIn(0f, 0.80f)),
            radius = radius,
            center = Offset(px, py)
        )
        // 高光点：让水珠有体积感（只有近景水珠带）。
        if (seed.depth > 0.5f) {
            drawCircle(
                color = Color.White.copy(alpha = (0.86f * dropFade).coerceIn(0f, 0.86f)),
                radius = (radius * 0.34f).coerceAtLeast(0.4f),
                center = Offset(px - radius * 0.3f, py - radius * 0.32f)
            )
        }
    }
}

// ---------------------------------------------------------------------------
// 雪
// ---------------------------------------------------------------------------

/**
 * 雪花径向羽化的冰蓝中间色：`White 0.85 → IceBlue 0.45 → Transparent` 的三段柔焦，
 * 替代旧的实心 `drawCircle`（实心圆在液态玻璃上就是一颗硬边白点）。
 */
private val SnowIceBlue = Color(0xFFCCE6FF)

/**
 * 雪花柔焦 Brush 缓存。
 *
 * 径向渐变的圆心固定在**本地原点**，绘制时用 [translate] 把画笔搬到雪花位置，
 * 于是 Brush 只与半径有关、与位置无关：按「像素半径」缓存一份即可在每帧复用，
 * 不需要每帧为每颗雪花新建 Brush（零 GC）。
 */
private class SnowFlakeBrushCache {
    private val cache = HashMap<Int, Brush>(24)

    /** 归还一份半径被量化到整像素的羽化雪花 Brush。 */
    fun brush(radiusPx: Float): Brush {
        val key = radiusPx.toInt().coerceIn(1, 64)
        cache[key]?.let { return it }
        val brush = Brush.radialGradient(
            colors = listOf(
                Color.White.copy(alpha = 0.85f),
                SnowIceBlue.copy(alpha = 0.45f),
                Color.Transparent
            ),
            center = Offset.Zero,
            radius = key.toFloat()
        )
        cache[key] = brush
        return brush
    }
}

private val snowFlakeBrushCache = SnowFlakeBrushCache()

/**
 * 自然柔焦降雪 + 卡片顶边消融。
 *
 * 三处彻底重做（消除旧版的硬边白点与「双份雪花」）：
 * - **径向羽化**：每颗雪花都是 `White 0.85 → IceBlue 0.45 → Transparent` 的径向渐变，
 *   边缘完全羽化（失焦景深），不存在任何硬边实心圆；
 * - **景深分尺寸**：远景 1.4dp 微粒 → 近景 4.2dp 失焦柔光，远小近大、远淡近亮；
 * - **摇摆相位**：`sin(t * 频率 + 相位)` + 一层更快的反向次级微摆，频率随景深变化，
 *   每颗雪花的下落轨迹都是独立缓摆曲线，不会整批同步平移。
 *
 * 背景层（[WeatherAtmosphereBackdrop]）的 API 33+ AGSL 分支**不再**绘制雪花，
 * 降雪只由本前景层负责一次，杜绝两层各画一遍的「双份叠加」。
 */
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

    // 2. 柔焦雪花：落到卡片顶边（含 26dp 圆角弧面）即消融，留一圈极淡的消融光晕
    val count = (14 + (10 * level).toInt()).coerceIn(14, SEED_COUNT)
    val speedMul = 0.10f + 0.06f * level
    val baseAlpha = if (dark) 0.78f else 0.92f
    val cardCornerRadiusPx = AppCardShapeRadius.toPx()

    for (i in 0 until count) {
        val seed = seeds[i]
        val yProgress = (seed.y + t * seed.speed * speedMul) % 1.12f - 0.06f
        // 摇摆：每颗雪花频率不同（随景深加大），并叠一层更快的反向次级微摆 → 非同步飘落。
        val swayFreq = 0.62f + seed.depth * 0.95f
        val sway = sin(t * swayFreq + seed.phase) * w * (0.012f + 0.030f * seed.depth)
        val microSway = cos(t * (swayFreq * 1.7f) - seed.phase) * w * 0.010f * seed.depth
        val x = (seed.x + tiltX * 0.024f * seed.depth) * w + sway + microSway
        val headY = (yProgress + tiltY * 0.014f * seed.depth) * h
        // 景深归一化：种子 depth ∈ 0.35..1.0，映射到 0..1 后再插值尺寸，
        // 保证最远的雪花正好 1.4dp、最近的正好 4.2dp（远景微粒 → 近景失焦柔光）。
        val depthNorm = ((seed.depth - 0.35f) / 0.65f).coerceIn(0f, 1f)
        val radius = ((1.4f + 2.8f * depthNorm) * density).coerceAtLeast(1f)
        val alpha = (baseAlpha * (0.34f + 0.66f * seed.depth)).coerceIn(0f, 0.92f)

        var stopY = headY
        var melt = -1f
        for (card in cards) {
            if (x < card.left + radius || x > card.right - radius) continue
            // 与雨丝共用同一套 26dp 圆角弧面几何：雪花贴在弧边上消融，不会悬空。
            val surfaceY = cardTopSurfaceY(card, x, cardCornerRadiusPx)
            if (headY > surfaceY - radius && headY < surfaceY + radius * 2.4f) {
                stopY = surfaceY
                melt = ((headY - surfaceY + radius) / (radius * 3.4f)).coerceIn(0f, 1f)
                break
            }
        }

        // 羽化雪花本体：先平移到雪花中心，再用「圆心在本地原点」的缓存 Brush 落笔。
        translate(left = x, top = stopY) {
            drawCircle(
                brush = snowFlakeBrushCache.brush(radius),
                radius = radius,
                center = Offset.Zero,
                alpha = alpha * (1f - melt.coerceAtLeast(0f) * 0.55f)
            )
        }
        if (melt >= 0f) {
            // 消融光晕：一圈更大的羽化冰蓝，随消融推进迅速扩散淡出。
            val haloRadius = radius * (1.9f + melt * 2.4f)
            translate(left = x, top = stopY) {
                drawCircle(
                    brush = snowFlakeBrushCache.brush(haloRadius),
                    radius = haloRadius,
                    center = Offset.Zero,
                    alpha = 0.30f * (1f - melt)
                )
            }
        }
    }
}

/** 卡片顶部圆角弧线的薄积雪高光边：顶部一条亮边 + 左右两个圆角小弧。 */
private fun DrawScope.drawSnowRim(card: Rect, dark: Boolean) {
    val r = effectiveCardCornerRadius(card, AppCardShapeRadius.toPx())
    if (r <= 0f || card.width <= r * 2f) return
    val alpha = if (dark) 0.20f else 0.46f
    val width = 1.6f * density
    // 与晴/雨分支同源的圆角裁剪：积雪高光边严格限制在 26dp 圆角卡片轮廓内，
    // 即使描边半宽在圆角切点处有浮点误差也绝不伸出卡片外缘。
    val cardPath = Path().apply {
        addRoundRect(RoundRect(rect = card, radiusX = r, radiusY = r))
    }
    clipPath(cardPath) {
        drawLine(
            color = Color.White.copy(alpha = alpha),
            start = Offset(card.left + r, card.top + width * 0.5f),
            end = Offset(card.right - r, card.top + width * 0.5f),
            strokeWidth = width,
            cap = StrokeCap.Round
        )
        val leftArc = cardCornerArcBounds(card, AppCardShapeRadius.toPx(), CardCorner.TOP_LEFT)
        drawArc(
            color = Color.White.copy(alpha = alpha * 0.82f),
            startAngle = 180f,
            sweepAngle = 90f,
            useCenter = false,
            topLeft = Offset(leftArc.left + width * 0.5f, leftArc.top + width * 0.5f),
            size = Size(leftArc.width - width, leftArc.height - width),
            style = Stroke(width = width)
        )
        val rightArc = cardCornerArcBounds(card, AppCardShapeRadius.toPx(), CardCorner.TOP_RIGHT)
        drawArc(
            color = Color.White.copy(alpha = alpha * 0.82f),
            startAngle = 270f,
            sweepAngle = 90f,
            useCenter = false,
            topLeft = Offset(rightArc.left + width * 0.5f, rightArc.top + width * 0.5f),
            size = Size(rightArc.width - width, rightArc.height - width),
            style = Stroke(width = width)
        )
    }
}

// ---------------------------------------------------------------------------
// 晴
// ---------------------------------------------------------------------------

/** 卡片四个圆角（前景几何辅助纯函数与绘制层共用）。 */
internal enum class CardCorner { TOP_LEFT, TOP_RIGHT, BOTTOM_LEFT, BOTTOM_RIGHT }

/** 把卡片圆角半径收敛到不超过宽高一半、且非负，避免退化卡片上的负弧长。 */
internal fun effectiveCardCornerRadius(card: Rect, radiusPx: Float): Float =
    radiusPx.coerceAtLeast(0f)
        .coerceAtMost(card.width / 2f)
        .coerceAtMost(card.height / 2f)

/**
 * 某个圆角弧所在圆的**外接矩形**（`topLeft + size` 形式），供 `drawArc` 直接使用。
 *
 * [insetPx] 为沿半径方向向内收的距离（用于内圈高光弧）：圆心不变、半径减小，
 * 因而对任意 `insetPx ∈ [0, r]`，返回矩形都严格落在卡片矩形内部。
 * 这是「弧面微光绝不越出 26dp 圆角轮廓」的纯几何契约，可在 JVM 单测中覆盖。
 */
internal fun cardCornerArcBounds(
    card: Rect,
    radiusPx: Float,
    corner: CardCorner,
    insetPx: Float = 0f
): Rect {
    val r = effectiveCardCornerRadius(card, radiusPx)
    if (r <= 0f || card.width <= 0f || card.height <= 0f) {
        return Rect(card.left, card.top, card.left, card.top)
    }
    val inset = insetPx.coerceIn(0f, r)
    val arcRadius = r - inset
    val centerX = when (corner) {
        CardCorner.TOP_LEFT, CardCorner.BOTTOM_LEFT -> card.left + r
        CardCorner.TOP_RIGHT, CardCorner.BOTTOM_RIGHT -> card.right - r
    }
    val centerY = when (corner) {
        CardCorner.TOP_LEFT, CardCorner.TOP_RIGHT -> card.top + r
        CardCorner.BOTTOM_LEFT, CardCorner.BOTTOM_RIGHT -> card.bottom - r
    }
    return Rect(
        centerX - arcRadius,
        centerY - arcRadius,
        centerX + arcRadius,
        centerY + arcRadius
    )
}

/**
 * 点是否落在 26dp 圆角卡片轮廓内部（[slopPx] 为允许的浮点误差）。
 *
 * 用于单测验证：迎光弧微光 / 积雪高光边的采样点与描边范围都必须在圆角卡片内，
 * 任何「悬空在圆角外侧」的顶边细线都会在这里被判定为越界。
 */
internal fun isPointInsideRoundedCard(
    card: Rect,
    radiusPx: Float,
    x: Float,
    y: Float,
    slopPx: Float = 0f
): Boolean {
    if (card.width <= 0f || card.height <= 0f) return false
    val slop = slopPx.coerceAtLeast(0f)
    if (x < card.left - slop || x > card.right + slop) return false
    if (y < card.top - slop || y > card.bottom + slop) return false
    val r = effectiveCardCornerRadius(card, radiusPx)
    if (r <= 0f) return true
    // 横向落在顶/底直边段、或纵向落在左/右直边段：矩形内即圆角矩形内。
    if (x in (card.left + r)..(card.right - r)) return true
    if (y in (card.top + r)..(card.bottom - r)) return true
    val centerX = if (x < card.left + r) card.left + r else card.right - r
    val centerY = if (y < card.top + r) card.top + r else card.bottom - r
    val dx = x - centerX
    val dy = y - centerY
    val limit = r + slop
    return dx * dx + dy * dy <= limit * limit
}

/**
 * 圆角弧上角度为 [angleDegrees]（Compose 口径：0° 指向右、顺时针增大）的采样点。
 * 左上圆角为 180°..270°，右上为 270°..360°。
 */
internal fun cardCornerArcPoint(
    card: Rect,
    radiusPx: Float,
    corner: CardCorner,
    angleDegrees: Float,
    insetPx: Float = 0f
): Offset {
    val bounds = cardCornerArcBounds(card, radiusPx, corner, insetPx)
    val arcRadius = bounds.width / 2f
    val cx = bounds.center.x
    val cy = bounds.center.y
    val radians = angleDegrees * (PI / 180.0)
    return Offset(
        cx + arcRadius * cos(radians).toFloat(),
        cy + arcRadius * sin(radians).toFloat()
    )
}

/** 圆角弧上 45° 位置的三角函数常数（迎光角取点用，避免每帧重复计算）。 */
private const val COS45 = 0.70710678f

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
        // 1. 右上角射出的 3 道柔和丁达尔光束，越过卡片上方。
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
        // 2. 太阳射向卡片的液态玻璃折射光晕（严格裁剪在 26dp 圆角卡片内部）。
        if (cards.isNotEmpty()) {
            drawSunLiquidGlassRefraction(
                w = w,
                dark = dark,
                t = t,
                tiltX = tiltX,
                tiltY = tiltY,
                cards = cards
            )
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
        // 晴夜卡片：与白天 `drawSunLiquidGlassRefraction` 完全同源的**裁剪式**液态玻璃
        // 折射光晕 + 迎光弧面微光（`clipPath(RoundRect(card, 26dp))`）。
        // 绝不直接对卡片顶边执行裸 drawLine —— 旧版那条从 `card.left + 2dp` 起笔、
        // 未裁剪的冷银横线在 26dp 圆角处会伸出卡片左上轮廓，晴天夜间呈悬空灰白细线。
        if (cards.isNotEmpty()) {
            drawMoonLiquidGlassRefraction(
                w = w,
                dark = dark,
                t = t,
                tiltX = tiltX,
                tiltY = tiltY,
                cards = cards
            )
        }
    }
}

/**
 * 晴夜 → 卡片的**冷银月光液态玻璃折射**（与白天阳光版本同源、同裁剪契约）。
 *
 * 与 [drawSunLiquidGlassRefraction] 的唯一差别是光心/色温：
 * - 光心在左上角（月光斜照），色温冷银 `#CFE2FF`；
 * - 每张可见卡片仍然先 `clipPath(addRoundRect(card, 26dp))`，再在裁剪区内绘制
 *   径向折射光晕与**贴合 26dp 圆角弧面的迎光弧微光**；
 * - 绘制内容只有裁剪区内的径向光场与弧面描边，**没有任何一条平直顶边横线**，
 *   不存在伸出圆角卡片轮廓的灰白细线；
 * - 复用同一份 Path（每帧一次分配，逐卡 reset），弧面微光用纯 Color + Stroke，
 *   循环内零 Brush 分配。
 * - 上方横跨的柔光带是缓慢流动的整屏月光（不属于卡片顶边装饰线），保持原有观感。
 */
private fun DrawScope.drawMoonLiquidGlassRefraction(
    w: Float,
    dark: Boolean,
    t: Float,
    tiltX: Float,
    tiltY: Float,
    cards: List<Rect>
) {
    // 光心：左上角冷月（随陀螺仪倾角轻微流动）。
    val lightX = w * 0.16f + tiltX * w * 0.03f
    val lightY = size.height * 0.08f + tiltY * size.height * 0.02f
    val moon = Color(0xFFCFE2FF)
    val moonWarm = Color(0xFFE7F1FF)
    // 唯一一份径向光场：以月光为圆心，半径覆盖全屏；卡片只取自己所在位置的亮度。
    val glowBrush = Brush.radialGradient(
        colors = listOf(
            moon.copy(alpha = if (dark) 0.26f else 0.30f),
            moon.copy(alpha = if (dark) 0.10f else 0.14f),
            Color.Transparent
        ),
        center = Offset(lightX, lightY),
        radius = w * 1.45f
    )

    val baseRadius = AppCardShapeRadius.toPx()
    val breathe = 0.86f + 0.14f * sin(t * 0.36f)
    val cardPath = Path()
    val haloAlphaScale = if (dark) 1f else 0.86f

    for (card in cards) {
        val r = effectiveCardCornerRadius(card, baseRadius)
        if (r <= 0f) continue
        // 迎光角：左上圆角弧上的 45° 点（月光正对的那一小段弧）。
        val cornerX = card.left + r * (1f - COS45)
        val cornerY = card.top + r * (1f - COS45)
        val dx = cornerX - lightX
        val dy = cornerY - lightY
        val dist = sqrt(dx * dx + dy * dy).coerceAtLeast(1f)
        val attenuation = (1f - dist / (w * 1.55f)).coerceIn(0f, 1f)
        if (attenuation <= 0.02f) continue
        val falloff = attenuation * attenuation * breathe
        val dirX = dx / dist
        val dirY = dy / dist

        cardPath.reset()
        cardPath.addRoundRect(RoundRect(rect = card, radiusX = r, radiusY = r))
        // 严格裁剪在 26dp 圆角卡片内部：光晕不出卡、不画任何平直横线。
        clipPath(cardPath) {
            // ① 冷银月光折射光晕：整块卡片按其在光场中的位置取亮度。
            drawRect(brush = glowBrush, alpha = haloAlphaScale * falloff)
            // ② 左上迎光弧面微光：贴合 26dp 圆角弧（约 180°..270°）的柔和弧光，
            //    起始角随方位向量 / 倾角沿弧面流动，始终落在圆角轮廓内。
            val cornerArc = cardCornerArcBounds(
                card = card,
                radiusPx = baseRadius,
                corner = CardCorner.TOP_LEFT
            )
            val startAngle = 198f + dirX * 12f - tiltY * 4f
            val sweepAngle = 30f + 10f * (1f - dirY.coerceIn(-1f, 1f)) * 0.5f
            drawArc(
                color = moonWarm.copy(alpha = 0.30f * falloff),
                startAngle = startAngle,
                sweepAngle = sweepAngle,
                useCenter = false,
                topLeft = cornerArc.topLeft,
                size = cornerArc.size,
                style = Stroke(width = 1.4f * density)
            )
            // ③ 弧内侧一圈更淡的冷白散光（沿半径内收 2.4dp），贴着弧面、不出卡。
            val innerInset = 2.4f * density
            val innerArc = cardCornerArcBounds(
                card = card,
                radiusPx = baseRadius,
                corner = CardCorner.TOP_LEFT,
                insetPx = innerInset
            )
            drawArc(
                color = Color.White.copy(alpha = 0.16f * falloff),
                startAngle = startAngle + 2f,
                sweepAngle = sweepAngle + 8f,
                useCenter = false,
                topLeft = innerArc.topLeft,
                size = innerArc.size,
                style = Stroke(width = 2f * density)
            )
        }
    }
}

/**
 * 太阳 → 卡片的**液态玻璃折射光晕**（替代旧的「顶部一条暖金横线 + 光斑」）。
 *
 * 光心固定在右上角太阳处（随陀螺仪倾角轻微流动）：
 * `lightOrigin = (w * 0.84 + tiltX * w * 0.04, h * 0.10 + tiltY * h * 0.03)`。
 *
 * 每张可见卡片：
 * 1. 取卡片右上 26dp 圆弧上的 45° 点作为「迎光角」，算出由光源指向它的方位向量
 *    与距离衰减——离太阳越近（越靠上）越亮，向下按平方自然衰减到 0；
 * 2. 用 `clipPath(addRoundRect(card, 26dp))` 把绘制**严格裁剪在圆角卡片内部**，
 *    因此光晕永远不会溢出到卡片外的直角区域，也不会画出任何一条平直横线；
 * 3. 光晕本身复用同一个「以光源为圆心」的径向渐变 Brush（每帧只创建一次），
 *    靠 `drawRect(alpha = …)` 逐卡调衰减系数——上下卡片共享同一份光场，
 *    视觉上是同一束阳光透过不同位置的玻璃；
 * 4. 迎光圆弧再叠一层贴合弧面的微光（暖金 + 内侧一圈冷青色散），
 *    起始角随方位向量与倾角轻微偏移，晃动手机时光沿弧面流动。
 *
 * GC 友好：Path 每帧只分配一次，循环内 `reset()` 后重新 `addRoundRect`；
 * 弧面微光用纯 Color 绘制、不建 Brush，整个循环零 Brush 分配。
 */
private fun DrawScope.drawSunLiquidGlassRefraction(
    w: Float,
    dark: Boolean,
    t: Float,
    tiltX: Float,
    tiltY: Float,
    cards: List<Rect>
) {
    // 光心：右上角太阳（与背景层 [WeatherAtmosphereBackdrop] 的日芯位置一致）。
    val lightX = w * 0.84f + tiltX * w * 0.04f
    val lightY = size.height * 0.10f + tiltY * size.height * 0.03f

    val warm = if (dark) Color(0xFFFFD9A0) else Color(0xFFFFEBC4)
    // 唯一一份径向光场：以光源为圆心，半径覆盖全屏；卡片只取自己所在位置的亮度。
    val glowBrush = Brush.radialGradient(
        colors = listOf(
            warm.copy(alpha = 0.34f),
            warm.copy(alpha = 0.15f),
            Color.Transparent
        ),
        center = Offset(lightX, lightY),
        radius = w * 1.35f
    )

    val baseRadius = AppCardShapeRadius.toPx()
    val breathe = 0.86f + 0.14f * sin(t * 0.52f)
    // 复用 Path：每帧一次分配，逐卡 reset，避免 6 张卡片 × 60fps 的对象抖动。
    val cardPath = Path()
    val haloAlphaScale = if (dark) 1f else 0.82f

    for (card in cards) {
        val r = baseRadius
            .coerceAtMost(card.width / 2f)
            .coerceAtMost(card.height / 2f)
        if (r <= 0f) continue
        // 迎光角：右上圆角圆弧上的 45° 点（光源正对的那一小段弧）。
        val cornerX = card.right - r * (1f - COS45)
        val cornerY = card.top + r * (1f - COS45)
        val dx = cornerX - lightX
        val dy = cornerY - lightY
        val dist = sqrt(dx * dx + dy * dy).coerceAtLeast(1f)
        // 距离衰减：上方卡片离光心近、反射更强，下方自然减淡到不可见。
        val attenuation = (1f - dist / (w * 1.45f)).coerceIn(0f, 1f)
        if (attenuation <= 0.02f) continue
        // 平方衰减让「越靠上越亮」更接近真实的光照梯度。
        val falloff = attenuation * attenuation * breathe
        // 方位向量：光源 → 迎光角（决定弧面微光的起始角与流向）。
        val dirX = dx / dist
        val dirY = dy / dist

        cardPath.reset()
        // 四角统一 26dp 圆角（radiusX/radiusY 构造器），与 `AppCard` 的 shape 完全一致。
        cardPath.addRoundRect(RoundRect(rect = card, radiusX = r, radiusY = r))
        // 严格裁剪在 26dp 圆角卡片内部：光晕不出卡、不画任何平直横线。
        clipPath(cardPath) {
            // ① 液态玻璃折射光晕：整块卡片按其在光场中的位置取亮度。
            drawRect(brush = glowBrush, alpha = haloAlphaScale * falloff)
            // ② 迎光弧面微光：贴合右上 26dp 圆弧的柔和切线光，起点随方位/倾角流动。
            //    弧段角度由方位向量偏移（朝向太阳的那段弧更亮）。
            val startAngle = 268f + dirX * 14f + tiltX * 4f
            val sweepAngle = 34f + 10f * (1f - dirY.coerceIn(-1f, 1f)) * 0.5f
            drawArc(
                color = Color.White.copy(alpha = 0.30f * falloff),
                startAngle = startAngle,
                sweepAngle = sweepAngle,
                useCenter = false,
                topLeft = Offset(card.right - r * 2f, card.top),
                size = Size(r * 2f, r * 2f),
                style = Stroke(width = 1.5f * density)
            )
            drawArc(
                color = warm.copy(alpha = 0.26f * falloff),
                startAngle = startAngle - 4f,
                sweepAngle = sweepAngle + 10f,
                useCenter = false,
                topLeft = Offset(card.right - (r - 2.4f * density) * 2f, card.top + 2.4f * density),
                size = Size((r - 2.4f * density) * 2f, (r - 2.4f * density) * 2f),
                style = Stroke(width = 2.2f * density)
            )
            // ③ 弧面的冷青色散（液态玻璃的边缘色散），紧贴弧的内侧、极淡。
            drawArc(
                color = Color(0xFFBFEBFF).copy(alpha = 0.14f * falloff),
                startAngle = startAngle - 2f,
                sweepAngle = sweepAngle + 6f,
                useCenter = false,
                topLeft = Offset(card.right - (r - 5.2f * density) * 2f, card.top + 5.2f * density),
                size = Size((r - 5.2f * density) * 2f, (r - 5.2f * density) * 2f),
                style = Stroke(width = 3f * density)
            )
        }
    }
}

// ---------------------------------------------------------------------------
// 云 / 雾
// ---------------------------------------------------------------------------

/**
 * 雾天前景雾缕使用的两张预构建染色滤镜（类加载时建好一次，绘制期直接复用 → 零每帧分配）。
 *
 * `BlendMode.Modulate` 只调制颜色、不改 alpha，真实雾缕的浓淡层次完整保留。
 * 刻意**不**在 DrawScope 里调 `ColorFilter.tint`：它每次都会 new 一个
 * `BlendModeColorFilter`，逐帧调用就是每帧两笔可避免的分配。
 */
private val FogWispFilterLight = ColorFilter.tint(Color.White, BlendMode.Modulate)
private val FogWispFilterDark = ColorFilter.tint(Color(0xFFD3E2EE), BlendMode.Modulate)

/** 雾天前景雾缕的横向平铺宽度（相对屏宽）：与背景云带同一套无缝平铺手法。 */
private const val MIST_TILE_WIDTH_SCALE = 1.35f

/**
 * 雾天 / 多云的前景薄雾（**0 重组、0 每帧分配**）。
 *
 * 分三块：
 * 1. **真实薄云贴图雾缕**（仅 [fog] 场景，1~2 缕）：把 `weather_cloud_wispy` 按
 *    `tileWidth = 屏宽 × 1.35` 无缝横移两份，`alpha ≤ 0.14`（契约），缓慢掠过顶部标题
 *    与卡片缝隙。这样雾的形状来自真实雾缕照片，而不是圆形柔光斑——旧版的
 *    `radialGradient` 圆斑在饱和灰蓝雾天上看起来像一块块脏污。
 * 2. 顶部标题区的 1~2 层极淡体积薄雾（`alpha ≤ 0.08` 契约），负责把标题托在空气里。
 * 3. 沿卡片缝隙慢速掠过的薄雾（没有卡片时退化为全屏漂移）。
 */
private fun DrawScope.drawMistCardInteraction(
    t: Float,
    dark: Boolean,
    fog: Boolean,
    cards: List<Rect>,
    wispy: ImageBitmap? = null
) {
    val w = size.width
    val h = size.height
    if (w <= 0f || h <= 0f) return
    val mistColor = if (dark) Color(0xFFD3E2EE) else Color.White
    // 契约：极淡（alpha ≤ 0.08）
    val baseAlpha = if (fog) 0.070f else 0.050f

    // 1. 真实薄云贴图雾缕：只有雾天才画（多云自有背景云带，前景再加就糊了）。
    if (fog && wispy != null && wispy.width > 0 && wispy.height > 0) {
        val tileWidth = w * MIST_TILE_WIDTH_SCALE
        for (k in 0 until 2) {
            // 两缕速度/高度/alpha 都错开，避免看起来像同一张图平移两次。
            val speed = if (k == 0) 0.0060f else 0.0042f
            val travelled = t * speed * tileWidth
            val wrapped = travelled % tileWidth
            val offsetX = (if (wrapped < 0f) wrapped + tileWidth else wrapped) +
                WeatherTiltProbe.x * (10f + k * 6f) * density
            val tileHeight = h * (if (k == 0) 0.20f else 0.15f)
            val top = h * (if (k == 0) 0.045f else 0.175f) +
                WeatherTiltProbe.y * 3f * density
            // 契约：雾天前景雾缕 alpha ≤ 0.14。
            val alpha = if (k == 0) (if (dark) 0.10f else 0.14f) else (if (dark) 0.07f else 0.10f)
            val filter = if (dark) FogWispFilterDark else FogWispFilterLight
            val srcSize = IntSize(wispy.width, wispy.height)
            val dstSize = IntSize(tileWidth.toInt().coerceAtLeast(1), tileHeight.toInt().coerceAtLeast(1))
            val dstTop = top.toInt()
            drawImage(
                image = wispy,
                srcOffset = IntOffset.Zero,
                srcSize = srcSize,
                dstOffset = IntOffset(offsetX.toInt(), dstTop),
                dstSize = dstSize,
                alpha = alpha,
                colorFilter = filter
            )
            drawImage(
                image = wispy,
                srcOffset = IntOffset.Zero,
                srcSize = srcSize,
                dstOffset = IntOffset((offsetX - tileWidth).toInt(), dstTop),
                dstSize = dstSize,
                alpha = alpha,
                colorFilter = filter
            )
        }
    }

    // 2. 顶部标题区的 1~2 层体积薄雾：极柔和、缓慢横向流动，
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

    // 3. 沿着卡片缝隙慢速掠过的薄雾（没有卡片时退化为全屏漂移）。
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

/**
 * 限时节日前景：冬日暖金微光 / 轻柔小雪（圣诞）与流金柔光 / 细金尘（农历新年）。
 *
 * 只覆盖顶部标题带与两侧边缘，透明度上限很低；全部是柔光圆斑与微小圆点，
 * **不画任何线段或描边**，因此不会出现超出 26dp 卡片圆角的细线，也不遮挡正文。
 */
private fun DrawScope.drawSeasonalForeground(
    theme: SeasonalTheme,
    dark: Boolean,
    t: Float,
    seeds: List<ForegroundSeed>,
    tiltX: Float,
    tiltY: Float
) {
    val w = size.width
    val h = size.height
    if (w <= 0f || h <= 0f) return
    val band = h * 0.32f

    if (theme == SeasonalTheme.CHRISTMAS) {
        // 顶部左右的香槟金微光，像远处窗灯透进雪夜。
        val glowAlpha = if (dark) 0.10f else 0.07f
        drawSeasonalGlow(
            color = ChampagneGlow,
            cx = w * (0.18f + tiltX * 0.02f),
            cy = h * 0.06f + tiltY * h * 0.01f,
            radius = w * 0.62f,
            alpha = glowAlpha
        )
        drawSeasonalGlow(
            color = ChristmasBerry,
            cx = w * 0.92f,
            cy = h * 0.16f,
            radius = w * 0.48f,
            alpha = glowAlpha * 0.7f
        )
        // 极轻的小雪：只在顶部 32% 的标题带内缓缓落下。
        val count = minOf(20, seeds.size)
        val snow = if (dark) Color(0xFFF6EFE2) else Color.White
        for (i in 0 until count) {
            val s = seeds[i]
            val depth = s.depth
            val yProgress = (s.y + t * s.speed * 0.035f) % 1f
            val y = yProgress * band - band * 0.08f
            val sway = sin(t * 0.55f + s.phase) * w * 0.018f
            val x = (s.x + tiltX * 0.012f * depth) * w + sway
            drawCircle(
                color = snow.copy(alpha = (if (dark) 0.18f else 0.24f) * (0.35f + 0.65f * depth)),
                radius = (0.7f + 1.3f * depth) * density,
                center = Offset(x, y)
            )
        }
        return
    }

    // 农历新年：绯红与流金的柔光斑，疏淡金尘。
    val glowAlpha = if (dark) 0.10f else 0.07f
    drawSeasonalGlow(
        color = LunarVermilion,
        cx = w * 0.16f,
        cy = h * 0.05f + tiltY * h * 0.008f,
        radius = w * 0.62f,
        alpha = glowAlpha
    )
    drawSeasonalGlow(
        color = LunarGoldGlow,
        cx = w * 0.88f,
        cy = h * 0.18f,
        radius = w * 0.52f,
        alpha = glowAlpha * 1.15f
    )
    val count = minOf(16, seeds.size)
    val gold = if (dark) LunarGoldGlow else Color(0xFFC99A4E)
    for (i in 0 until count) {
        val s = seeds[i]
        val depth = s.depth
        val yProgress = (s.y - t * s.speed * 0.025f) % 1f
        val y = ((yProgress + 1f) % 1f) * band - band * 0.06f
        val sway = sin(t * 0.42f + s.phase) * w * 0.015f
        val x = (s.x + tiltX * 0.010f * depth) * w + sway
        drawCircle(
            color = gold.copy(alpha = (if (dark) 0.22f else 0.26f) * (0.35f + 0.65f * depth)),
            radius = (0.6f + 0.9f * depth) * density,
            center = Offset(x, y)
        )
    }
}

private fun DrawScope.drawSeasonalGlow(
    color: Color,
    cx: Float,
    cy: Float,
    radius: Float,
    alpha: Float
) {
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(color.copy(alpha = alpha), Color.Transparent),
            center = Offset(cx, cy),
            radius = radius
        ),
        radius = radius,
        center = Offset(cx, cy)
    )
}
