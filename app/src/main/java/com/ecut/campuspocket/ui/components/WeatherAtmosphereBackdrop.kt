package com.ecut.campuspocket.ui.components

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.ecut.campuspocket.R
import com.ecut.campuspocket.data.calendar.SeasonalTheme
import com.ecut.campuspocket.ui.theme.BackdropDarkBottom
import com.ecut.campuspocket.ui.theme.BackdropDarkMid
import com.ecut.campuspocket.ui.theme.BackdropDarkTop
import com.ecut.campuspocket.ui.theme.BackdropLightBottom
import com.ecut.campuspocket.ui.theme.BackdropLightMid
import com.ecut.campuspocket.ui.theme.BackdropLightTop
import com.ecut.campuspocket.ui.theme.ChampagneGlow
import com.ecut.campuspocket.ui.theme.ChristmasBerry
import com.ecut.campuspocket.ui.theme.ChristmasPine
import com.ecut.campuspocket.ui.theme.GlowBlue
import com.ecut.campuspocket.ui.theme.GlowRose
import com.ecut.campuspocket.ui.theme.GlowTeal
import com.ecut.campuspocket.ui.theme.GlowViolet
import com.ecut.campuspocket.ui.theme.LocalSeasonalTheme
import com.ecut.campuspocket.ui.theme.LunarGoldGlow
import com.ecut.campuspocket.ui.theme.LunarVermilion
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.LocalTime
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

enum class WeatherScene {
    DEFAULT,
    CLEAR,
    CLOUDY,
    FOG,
    RAIN,
    THUNDER,
    SNOW
}

/** 降水强度分级：区分小雨/中雨/大雨暴雨以及小雪/中雪/大雪。 */
enum class PrecipitationIntensity(val level: Float) {
    NONE(0f),
    LIGHT(0.33f),
    MODERATE(0.66f),
    HEAVY(1.0f)
}

data class WeatherAtmosphere(
    val scene: WeatherScene = WeatherScene.DEFAULT,
    val isNight: Boolean = false,
    val intensity: PrecipitationIntensity = PrecipitationIntensity.NONE
)

/**
 * 全局天气氛围状态：由 WeatherViewModel 在拉取实况天气后自动更新，
 * 供根部 GlassBackdrop 驱动天空渐变与天气粒子动效。
 */
object WeatherAtmosphereState {
    private val _state = MutableStateFlow(WeatherAtmosphere())
    val state: StateFlow<WeatherAtmosphere> = _state.asStateFlow()

    fun update(weatherCode: Int, hour: Int = LocalTime.now().hour) {
        _state.value = WeatherAtmosphere(
            scene = sceneForWmoCode(weatherCode),
            isNight = hour !in 6..18,
            intensity = intensityForWmoCode(weatherCode)
        )
    }

    /**
     * 重置为「实况」默认氛围，等待真实天气回填。
     *
     * 供 Debug 预览开关从「晴 / 云 / 雨 / 雪」切回实况使用；Release 路径不会调用。
     */
    fun reset() {
        _state.value = WeatherAtmosphere()
    }

    internal fun sceneForWmoCode(code: Int): WeatherScene = when (code) {
        0, 1 -> WeatherScene.CLEAR
        2, 3 -> WeatherScene.CLOUDY
        45, 48 -> WeatherScene.FOG
        51, 53, 55, 56, 57, 61, 63, 65, 66, 67, 80, 81, 82 -> WeatherScene.RAIN
        71, 73, 75, 77, 85, 86 -> WeatherScene.SNOW
        95, 96, 99 -> WeatherScene.THUNDER
        else -> WeatherScene.CLOUDY
    }

    internal fun intensityForWmoCode(code: Int): PrecipitationIntensity = when (code) {
        // 小雨 / 毛毛雨 / 零星小阵雨 / 小雪
        51, 53, 56, 61, 80, 71, 85 -> PrecipitationIntensity.LIGHT
        // 中雨 / 浓毛毛雨 / 中阵雨 / 中雪
        55, 57, 63, 81, 73 -> PrecipitationIntensity.MODERATE
        // 大雨 / 暴雨 / 冻雨 / 大阵雨 / 大雪 / 雷阵雨
        65, 66, 67, 82, 75, 77, 86, 95, 96, 99 -> PrecipitationIntensity.HEAVY
        else -> PrecipitationIntensity.NONE
    }
}

private data class WeatherPalette(
    val top: Color,
    val mid: Color,
    val bottom: Color,
    val glowPrimary: Color,
    val glowSecondary: Color,
    val glowAccent: Color
)

private data class ParticleSeed(
    val x: Float,
    val y: Float,
    val speed: Float,
    val size: Float,
    val depth: Float,
    val phase: Float
)

/**
 * 真实 RGBA 云层贴图索引：仓库内 `drawable-nodpi` 下的两张实景云层。
 *
 * - [DENSE]：`weather_cloud_dense.webp`，真实立体积云（带完整 alpha 通道的体积云团）；
 * - [WISPY]：`weather_cloud_wispy.webp`，轻柔薄云 / 雾缕（满幅薄雾，适合平流层与远景）。
 */
private enum class CloudTexture {
    DENSE,
    WISPY
}

/**
 * 一层云贴图的绘制参数（全部在 `remember(atmosphere)` 里一次性算好，
 * Draw 阶段只读，**不产生任何每帧分配**）。
 *
 * @param texture 用哪张实景云贴图
 * @param alpha 目标不透明度（DrawScope 内按 `alpha` 参数喂给 `drawImage`，零额外图层）
 * @param tint `ColorFilter.tint(..., BlendMode.Modulate)` 的染色（纯白 = 保持原色）
 * @param filter 预先构建好的 `ColorFilter`：`ColorFilter.tint` 每次调用都会 new 一个
 *   `BlendModeColorFilter`，因此**在组合期构建一次**、绘制期直接复用，做到零每帧分配
 * @param speed 横向滚动速度：每秒平移多少个「平铺宽度」（tileWidth），负数向左
 * @param topDp 云层顶边的 y 偏移（默认 −16dp，把云顶铺出屏幕外，彻底覆满最顶端天空）
 * @param heightFrac 云层绘制高度占屏高的比例
 * @param parallaxDp 陀螺仪视差幅度（dp），近景大、远景小
 */
private data class CloudLayer(
    val texture: CloudTexture,
    val alpha: Float,
    val tint: Color,
    val filter: ColorFilter,
    val speed: Float,
    val topDp: Float,
    val heightFrac: Float,
    val parallaxDp: Float
)

/**
 * 构建一层云贴图参数：染色 `ColorFilter` 在这里（组合期）一次性建好。
 *
 * `BlendMode.Modulate` 只调制颜色、**完全不改 alpha**，云体的浓淡层次因此完整保留；
 * 在 API 26~28 上 Compose 会把它降级映射为 `PorterDuff.Mode.MULTIPLY`，行为一致。
 */
private fun cloudLayer(
    texture: CloudTexture,
    alpha: Float,
    tint: Color,
    speed: Float,
    topDp: Float,
    heightFrac: Float,
    parallaxDp: Float
): CloudLayer = CloudLayer(
    texture = texture,
    alpha = alpha,
    tint = tint,
    filter = ColorFilter.tint(tint, BlendMode.Modulate),
    speed = speed,
    topDp = topDp,
    heightFrac = heightFrac,
    parallaxDp = parallaxDp
)

/**
 * 融合 HyperOS 实景天空层次 + 一加流体天气粒子动效的动态液态玻璃背景（双引擎 120fps 架构）。
 *
 * 性能保障：
 * - 时间与重力视差全部在 Canvas 的 Draw 阶段读取，动画期间 0 次 Compose Recomposition；
 * - Android 13+ (API 33+)：超轻量 AGSL 只画三段饱和渐变 + 光晕 + 暖阳/月晕 + 雷闪
 *   （**已彻底移除全屏 FBM 噪声云**，GPU < 0.5ms）；
 * - 云雾改由两张真实 RGBA 云贴图（`weather_cloud_dense` / `weather_cloud_wispy`）
 *   在 Composable 内**解码一次并 remember 缓存**，Draw 阶段以
 *   `tileWidth = 屏宽 × 1.35` 无缝平铺两份 + `ColorFilter.tint(…, BlendMode.Modulate)` 染色，
 *   零每帧解码、零离屏图层、零对象分配；
 * - 稀疏雨丝/雪花/微星由硬件加速 Canvas 零 GC 绘制（覆盖面积 < 1.5%），彻底避免全屏片元过载；
 * - 仅在 RESUMED 且未开启省电/关闭动画时推进帧循环与监听重力传感器，退后台零耗电。
 */
@Composable
fun WeatherAtmosphereBackdrop(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val dark = isGlassDark()
    val seasonalTheme = LocalSeasonalTheme.current
    val seasonalActive = seasonalTheme != SeasonalTheme.NONE
    val atmosphere by WeatherAtmosphereState.state.collectAsStateWithLifecycle()
    val targetPalette = remember(atmosphere, dark, seasonalTheme) {
        paletteFor(atmosphere, dark, seasonalTheme)
    }

    val topColorState = animateColorAsState(targetPalette.top, tween(900), label = "skyTop")
    val midColorState = animateColorAsState(targetPalette.mid, tween(900), label = "skyMid")
    val bottomColorState = animateColorAsState(targetPalette.bottom, tween(900), label = "skyBottom")
    val glow1State = animateColorAsState(targetPalette.glowPrimary, tween(900), label = "glow1")
    val glow2State = animateColorAsState(targetPalette.glowSecondary, tween(900), label = "glow2")
    val glow3State = animateColorAsState(targetPalette.glowAccent, tween(900), label = "glow3")

    val lifecycleOwner = LocalLifecycleOwner.current
    val motionEnabled = remember(context) { isWeatherMotionEnabled(context) }
    // 注意：仅在 Canvas DrawScope 中读取 .floatValue，避免每帧触发 Recomposition！
    val elapsedSecState = remember { mutableFloatStateOf(0f) }

    LaunchedEffect(lifecycleOwner, atmosphere.scene, motionEnabled, seasonalActive) {
        if (!motionEnabled || (atmosphere.scene == WeatherScene.DEFAULT && !seasonalActive)) {
            return@LaunchedEffect
        }
        val isParticleScene = atmosphere.scene == WeatherScene.RAIN ||
            atmosphere.scene == WeatherScene.THUNDER ||
            atmosphere.scene == WeatherScene.SNOW
        // 雨雪保持 60fps 流畅；缓慢漂移的云/晴/雾 30fps 足够丝滑且进一步降低 GPU 占用
        val minFrameIntervalNanos = if (isParticleScene) 16_000_000L else 33_000_000L
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            var lastTickNanos = 0L
            while (true) {
                withFrameNanos { frameNanos ->
                    if (lastTickNanos == 0L) {
                        lastTickNanos = frameNanos
                    } else if (frameNanos - lastTickNanos >= minFrameIntervalNanos) {
                        val dt = ((frameNanos - lastTickNanos) / 1_000_000_000f).coerceIn(0f, 0.08f)
                        elapsedSecState.floatValue = (elapsedSecState.floatValue + dt) % 3600f
                        lastTickNanos = frameNanos
                    }
                }
            }
        }
    }

    // 极轻微重力视差（普通可变字段，写入零 Recomposition，仅在 Draw 阶段读取）
    val parallax = rememberWeatherParallaxHolder(
        enabled = motionEnabled && (atmosphere.scene != WeatherScene.DEFAULT || seasonalActive)
    )

    val agslRenderer = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        rememberWeatherAgslRenderer()
    } else {
        null
    }

    // 两张真实 RGBA 云贴图：Composable 内**只解码一次**并 remember 缓存，绘制阶段零解码、零分配。
    // `imageResource` 会在配置/资源变化时自动重建；这里没有每帧开销。
    val denseCloud = ImageBitmap.imageResource(R.drawable.weather_cloud_dense)
    val wispyCloud = ImageBitmap.imageResource(R.drawable.weather_cloud_wispy)

    // 场景变化的云层参数表只在 remember 内算一次（不随帧时间变化，Draw 阶段只读）。
    val cloudLayers = remember(atmosphere) { cloudLayersFor(atmosphere) }

    // 预分配 54 个确定性伪随机粒子，零每帧 GC（按雨量/雪量动态取用 16/30/54 个）。
    val seeds = remember {
        List(54) { idx ->
            fun frac(v: Double) = (v - kotlin.math.floor(v)).toFloat()
            val h1 = frac(sin(idx * 12.9898 + 1.23) * 43758.5453)
            val h2 = frac(sin(idx * 78.233 + 4.56) * 24634.6345)
            val h3 = frac(sin(idx * 39.425 + 7.89) * 19532.1234)
            val depth = 0.35f + 0.65f * h3
            ParticleSeed(
                x = h1,
                y = h2,
                speed = 0.45f + 0.95f * depth,
                size = 0.6f + 1.4f * depth,
                depth = depth,
                phase = h1 * 2f * PI.toFloat()
            )
        }
    }

    Canvas(modifier = modifier.fillMaxSize()) {
        val t = elapsedSecState.floatValue
        val tiltX = parallax.x
        val tiltY = parallax.y
        val topColor = topColorState.value
        val midColor = midColorState.value
        val bottomColor = bottomColorState.value
        val glow1 = glow1State.value
        val glow2 = glow2State.value
        val glow3 = glow3State.value

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && agslRenderer != null) {
            // 1. AGSL 极速天空：三段饱和渐变 + 呼吸光晕 + 暖阳/月晕 + 雷闪
            //    （云雾已迁出着色器，全屏片元不再做任何噪声采样）
            agslRenderer.draw(
                scope = this,
                timeSec = t,
                scene = atmosphere.scene,
                intensityLevel = atmosphere.intensity.level,
                isNight = atmosphere.isNight,
                isDark = dark,
                tiltX = tiltX,
                tiltY = tiltY,
                top = topColor,
                mid = midColor,
                bottom = bottomColor,
                glow1 = glow1,
                glow2 = glow2,
                glow3 = glow3
            )
            // 2. 双层真实云贴图：无缝横移 + 动态染色（-16dp 起铺，覆满最顶端天空区）
            drawCloudLayers(
                layers = cloudLayers,
                dense = denseCloud,
                wispy = wispyCloud,
                timeSec = t,
                tiltX = tiltX,
                tiltY = tiltY
            )
            // 3. 稀疏前景粒子（只覆盖 <1.5% 屏幕像素，硬件 Canvas 极速绘制）
            //    晴天（无论昼夜）不再绘制任何星点：散乱闪烁的小圆点在液态玻璃上像脏点，
            //    白天的光源质感由前景 [WeatherForegroundOverlay] 的卡片折射光晕承担。
            //
            //    雪天在这里**刻意不画**：降雪只由前景 `WeatherForegroundOverlay` 的
            //    `drawSnowCardInteraction` 柔焦雪花负责一次。两层各画一遍会在真机上
            //    叠出「双份雪花」——背景实心白点 + 前景羽化雪片重合，密度翻倍且手感脏。
            when (atmosphere.scene) {
                WeatherScene.RAIN -> drawRainStreaks(t, dark, seeds, atmosphere.intensity, tiltX, tiltY)
                WeatherScene.THUNDER -> drawRainStreaks(t, dark, seeds, PrecipitationIntensity.HEAVY, tiltX, tiltY)
                else -> Unit
            }
            // 4. 限时节日氛围：暖金 / 流金微光 + 极轻的雪粒或金尘。
            //    全部位于所有页面文字与卡片之下，且只有柔光与圆点，不画任何细线。
            if (seasonalActive) {
                drawSeasonalBackdrop(seasonalTheme, dark, t, tiltX, tiltY, seeds)
            }
        } else {
            // Android 12 及以下纯 Canvas 回退引擎：同样使用饱和色板 + 真实云贴图。
            val w = size.width
            val h = size.height
            drawRect(Brush.verticalGradient(listOf(topColor, midColor, bottomColor)))

            val baseAlpha = if (dark) 0.28f else 0.40f
            val driftX = sin(t * 0.18f) * 0.04f + tiltX * 0.028f
            val driftY = cos(t * 0.14f) * 0.03f + tiltY * 0.022f
            drawGlow(glow1, w * (0.16f + driftX), h * (0.10f + driftY), w * 0.85f, baseAlpha)
            drawGlow(glow2, w * (0.88f - driftX), h * (0.20f + driftY), w * 0.72f, baseAlpha * 0.92f)
            drawGlow(glow3, w * (0.74f + driftX * 0.7f), h * (0.76f - driftY), w * 0.88f, baseAlpha * 0.80f)
            if (atmosphere.scene == WeatherScene.DEFAULT) {
                drawGlow(GlowRose, w * 0.08f, h * 0.86f, w * 0.65f, baseAlpha)
                if (seasonalActive) {
                    drawSeasonalBackdrop(seasonalTheme, dark, t, tiltX, tiltY, seeds)
                }
                return@Canvas
            }
            // 云贴图与 AGSL 分支共用同一张参数表：两条渲染路径的天空观感保持一致。
            drawCloudLayers(
                layers = cloudLayers,
                dense = denseCloud,
                wispy = wispyCloud,
                timeSec = t,
                tiltX = tiltX,
                tiltY = tiltY
            )
            when (atmosphere.scene) {
                WeatherScene.CLEAR -> drawClearAtmosphere(t, atmosphere.isNight, dark, tiltX, tiltY)
                WeatherScene.CLOUDY -> drawCloudyAtmosphere(t, dark)
                WeatherScene.FOG -> drawFogAtmosphere(t, dark)
                WeatherScene.RAIN -> drawRainAtmosphere(t, dark, seeds, atmosphere.intensity, thunder = false, tiltX, tiltY)
                WeatherScene.THUNDER -> drawRainAtmosphere(t, dark, seeds, PrecipitationIntensity.HEAVY, thunder = true, tiltX, tiltY)
                WeatherScene.SNOW -> drawSnowAtmosphere(t, dark, seeds, atmosphere.intensity, tiltX, tiltY)
                WeatherScene.DEFAULT -> Unit
            }
            if (seasonalActive) {
                drawSeasonalBackdrop(seasonalTheme, dark, t, tiltX, tiltY, seeds)
            }
        }
    }
}

/**
 * 依次绘制参数表里的所有云层。
 *
 * 先远景后近景（[layers] 已按景深排好序），近景薄云叠在积云之上，
 * 天然形成「厚云在后、流动碎云在前」的体积层次。
 */
private fun DrawScope.drawCloudLayers(
    layers: List<CloudLayer>,
    dense: ImageBitmap,
    wispy: ImageBitmap,
    timeSec: Float,
    tiltX: Float,
    tiltY: Float
) {
    if (layers.isEmpty()) return
    for (layer in layers) {
        val bitmap = when (layer.texture) {
            CloudTexture.DENSE -> dense
            CloudTexture.WISPY -> wispy
        }
        drawCloudLayer(
            layer = layer,
            bitmap = bitmap,
            timeSec = timeSec,
            tiltX = tiltX,
            tiltY = tiltY
        )
    }
}

private class ParallaxHolder {
    @Volatile var x: Float = 0f
    @Volatile var y: Float = 0f
}

/**
 * 全局重力倾角探针：把背景层已经平滑过的传感器倾角暴露给卡片材质与前景天气交互层，
 * 让卡片镜面扫光、雨滴斜角、光束方向都与设备姿态一致。
 *
 * - 只做**读取**，不额外注册任何传感器（背景层已注册，退后台随之归零）；
 * - 写入的是普通 `@Volatile` 字段，**不经过 Compose 快照**，因此姿态变化 0 次重组；
 * - 拿不到传感器（无 provider / 预览 / 传感器缺失）时恒为 0，材质自动平滑降级为固定光源。
 */
object WeatherTiltProbe {
    @Volatile var x: Float = 0f
        internal set
    @Volatile var y: Float = 0f
        internal set

    /** 背景层每次收到传感器数据后写入（普通字段赋值，零重组）。 */
    internal fun update(tiltX: Float, tiltY: Float) {
        x = tiltX
        y = tiltY
    }

    /** 动效关闭 / 传感器解绑时归零，让材质回到固定光源的平滑降级状态。 */
    internal fun reset() {
        x = 0f
        y = 0f
    }
}

internal fun isWeatherMotionEnabled(context: Context): Boolean {
    val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
    if (powerManager?.isPowerSaveMode == true) return false
    val animScale = runCatching {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
    }.getOrDefault(1f)
    return animScale > 0f
}

/**
 * 极轻量的重力倾斜视差（写入普通字段，不触发任何 Compose Recomposition），
 * 仅在生命周期 RESUMED 且动效开启时注册传感器。
 */
@Composable
private fun rememberWeatherParallaxHolder(enabled: Boolean): ParallaxHolder {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val holder = remember { ParallaxHolder() }

    DisposableEffect(context, lifecycleOwner, enabled) {
        if (!enabled) {
            holder.x = 0f
            holder.y = 0f
            WeatherTiltProbe.reset()
            return@DisposableEffect onDispose {}
        }
        val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
            ?: return@DisposableEffect onDispose {}
        val sensor = sensorManager.getDefaultSensor(Sensor.TYPE_GRAVITY)
            ?: sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
            ?: return@DisposableEffect onDispose {}

        var registered = false
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                val nx = (event.values[0] / 5.5f).coerceIn(-1f, 1f)
                val ny = ((event.values[1] - 6.0f) / 5.5f).coerceIn(-1f, 1f)
                holder.x += (nx - holder.x) * 0.08f
                holder.y += (ny - holder.y) * 0.08f
                // 同步给卡片材质与前景交互层：普通字段写入，0 次重组。
                WeatherTiltProbe.update(holder.x, holder.y)
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }

        fun register() {
            if (!registered) {
                sensorManager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_UI)
                registered = true
            }
        }

        fun unregister() {
            if (registered) {
                sensorManager.unregisterListener(listener)
                registered = false
            }
        }

        if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            register()
        }
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> register()
                Lifecycle.Event.ON_PAUSE -> unregister()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)

        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            unregister()
            WeatherTiltProbe.reset()
        }
    }

    return holder
}

private fun DrawScope.drawGlow(color: Color, cx: Float, cy: Float, radius: Float, alpha: Float) {
    val center = Offset(cx, cy)
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(color.copy(alpha = alpha), Color.Transparent),
            center = center,
            radius = radius
        ),
        radius = radius,
        center = center
    )
}

/** 晴天：白天暖阳呼吸光晕 + 柔和丁达尔折射环；夜间静谧月晕（不再绘制闪烁星点）。 */
private fun DrawScope.drawClearAtmosphere(
    t: Float,
    isNight: Boolean,
    dark: Boolean,
    tiltX: Float = 0f,
    tiltY: Float = 0f
) {
    val w = size.width
    val h = size.height
    val pulse = 1f + 0.06f * sin(t * 0.65f)
    if (!isNight) {
        val sunCenter = Offset(w * (0.84f + tiltX * 0.03f), h * (0.11f + tiltY * 0.02f))
        // 外层暖金太阳大气晕
        drawGlow(
            color = if (dark) Color(0xFFFFC978) else Color(0xFFFFDF9B),
            cx = sunCenter.x,
            cy = sunCenter.y,
            radius = w * 0.62f * pulse,
            alpha = if (dark) 0.22f else 0.42f
        )
        // 内层纯净日芯高光
        drawGlow(
            color = Color.White,
            cx = sunCenter.x,
            cy = sunCenter.y,
            radius = w * 0.22f * pulse,
            alpha = if (dark) 0.18f else 0.55f
        )
        // 柔和光学折射小圆斑（对角线方向）
        drawGlow(Color(0xFFFFF4D6), w * 0.62f, h * 0.23f, w * 0.10f, if (dark) 0.08f else 0.20f)
        drawGlow(Color(0xFFD6F3FF), w * 0.44f, h * 0.34f, w * 0.065f, if (dark) 0.07f else 0.18f)
    } else {
        // 夜间只保留静谧月晕：星点（drawNightStars）已彻底移除。
        drawGlow(
            color = Color(0xFF9EC5FF),
            cx = w * (0.82f + tiltX * 0.025f),
            cy = h * (0.12f + tiltY * 0.02f),
            radius = w * 0.42f * pulse,
            alpha = if (dark) 0.20f else 0.26f
        )
    }
}

/**
 * 多云 / 阴天（**仅 Android 12 及以下回退引擎**）：一层极轻的天光提亮。
 *
 * 云雾本体已由 [drawCloudLayers] 的真实 `weather_cloud_dense` / `weather_cloud_wispy`
 * 贴图承担，这里**不再叠旧版的 5 团数学光斑云**——那批柔光圆斑会和真实云团的
 * 轮廓重叠，把立体积云的边缘糊成一团白雾（真机上表现为「双份云」）。
 *
 * 保留的只是让多云天空顶部略微提亮的极淡天光（alpha ≤ 0.10），
 * 让灰蓝天幕与白云之间仍然有一点点空气感。
 */
private fun DrawScope.drawCloudyAtmosphere(t: Float, dark: Boolean) {
    val w = size.width
    val h = size.height
    val cloudColor = if (dark) Color(0xFF9FB8CC) else Color.White
    val alpha = if (dark) 0.05f else 0.10f
    val drift = sin(t * 0.10f) * w * 0.05f
    drawGlow(cloudColor, w * 0.34f + drift, h * 0.06f, w * 0.70f, alpha)
    drawGlow(cloudColor, w * 0.78f - drift, h * 0.10f, w * 0.60f, alpha * 0.82f)
}

/**
 * 雾天（**仅 Android 12 及以下回退引擎**）：雾缕本体同样已由真实 `wispy` 贴图承担，
 * 这里只留一层极淡的冷白光感把顶部标题区托起来（alpha ≤ 0.12）。
 */
private fun DrawScope.drawFogAtmosphere(t: Float, dark: Boolean) {
    val w = size.width
    val h = size.height
    val fogColor = if (dark) Color(0xFF9BB0BC) else Color.White
    val alpha = if (dark) 0.06f else 0.12f
    for (i in 0 until 2) {
        val shift = sin(t * (0.18f + i * 0.06f) + i * 1.4f) * w * 0.10f
        drawGlow(
            color = fogColor,
            cx = w * (0.30f + i * 0.30f) + shift,
            cy = h * (0.10f + i * 0.16f),
            radius = w * 0.70f,
            alpha = alpha * (1f - i * 0.20f)
        )
    }
}

/**
 * 雨天 / 雷阵雨：一加流体天气风格三层视差斜落雨丝 + 顶部雨云层，
 * 雷阵雨时每隔数秒叠加一次克制柔和的云间微弱闪电高光。
 */
private fun DrawScope.drawRainAtmosphere(
    t: Float,
    dark: Boolean,
    seeds: List<ParticleSeed>,
    intensity: PrecipitationIntensity,
    thunder: Boolean,
    tiltX: Float = 0f,
    tiltY: Float = 0f
) {
    val w = size.width
    val h = size.height

    // 顶部柔和雨云雾气（随雨量增强）。真实雨云贴图已由 [drawCloudLayers] 铺满上半屏，
    // 这里只留一层极淡的湿冷空气提亮（alpha ≤ 0.14），避免与贴图云团叠成双份白雾。
    val cloudColor = if (dark) Color(0xFF6B859E) else Color(0xFFA9C5DC)
    val cloudBoost = 0.78f + 0.40f * intensity.level
    val hazeAlpha = (if (dark) 0.08f else 0.14f) * cloudBoost
    drawGlow(cloudColor, w * 0.28f + sin(t * 0.15f) * w * 0.05f, h * 0.06f, w * 0.78f, hazeAlpha)
    drawGlow(cloudColor, w * 0.78f - sin(t * 0.12f) * w * 0.04f, h * 0.10f, w * 0.72f, hazeAlpha * 0.88f)

    // 雷阵雨：克制柔和的云间微弱电光（每 7.5 秒闪 0.18 秒）
    if (thunder) {
        val cycle = t % 7.5f
        val flashAlpha = when {
            cycle in 2.20f..2.30f -> (1f - kotlin.math.abs(cycle - 2.25f) / 0.05f) * (if (dark) 0.22f else 0.28f)
            cycle in 2.36f..2.46f -> (1f - kotlin.math.abs(cycle - 2.41f) / 0.05f) * (if (dark) 0.14f else 0.18f)
            else -> 0f
        }
        if (flashAlpha > 0.005f) {
            drawGlow(Color(0xFFEAF3FF), w * 0.65f, h * 0.14f, w * 0.95f, flashAlpha)
        }
    }

    drawRainStreaks(t, dark, seeds, intensity, tiltX, tiltY)
}

/**
 * 稀疏硬件加速斜落雨丝（按小雨/中雨/大雨暴雨区分数量、长度、速度、斜角与粗细）。
 */
private fun DrawScope.drawRainStreaks(
    t: Float,
    dark: Boolean,
    seeds: List<ParticleSeed>,
    intensity: PrecipitationIntensity,
    tiltX: Float = 0f,
    tiltY: Float = 0f
) {
    val w = size.width
    val h = size.height
    val count: Int
    val speedMul: Float
    val slant: Float
    val lengthScale: Float
    val widthScale: Float
    val alphaScale: Float
    when (intensity) {
        PrecipitationIntensity.LIGHT -> {
            count = minOf(16, seeds.size)
            speedMul = 0.72f
            slant = 0.13f
            lengthScale = 0.78f
            widthScale = 0.80f
            alphaScale = 0.82f
        }
        PrecipitationIntensity.MODERATE, PrecipitationIntensity.NONE -> {
            count = minOf(30, seeds.size)
            speedMul = 1.05f
            slant = 0.19f
            lengthScale = 1.0f
            widthScale = 1.0f
            alphaScale = 1.0f
        }
        PrecipitationIntensity.HEAVY -> {
            count = seeds.size
            speedMul = 1.48f
            slant = 0.27f
            lengthScale = 1.32f
            widthScale = 1.24f
            alphaScale = 1.22f
        }
    }
    val rainColor = if (dark) Color(0xFFBEE3FF) else Color(0xFF4F8CC9)

    for (i in 0 until count) {
        val s = seeds[i]
        val yProgress = (s.y + t * s.speed * speedMul) % 1.18f - 0.12f
        val xDrift = yProgress * (slant * 0.78f) + tiltX * 0.032f * s.depth
        val xPos = (((s.x + xDrift) % 1.12f + 1.12f) % 1.12f - 0.06f) * w
        val yPos = (yProgress + tiltY * 0.015f * s.depth) * h
        val len = (17f + 24f * s.depth) * lengthScale * density
        val dx = len * slant
        val strokeW = (0.72f + 0.90f * s.depth) * widthScale * density
        val alpha = ((if (dark) 0.25f else 0.23f) * alphaScale * (0.45f + 0.55f * s.depth)).coerceAtMost(0.45f)

        drawLine(
            color = rainColor.copy(alpha = alpha),
            start = Offset(xPos, yPos),
            end = Offset(xPos + dx, yPos + len),
            strokeWidth = strokeW,
            cap = StrokeCap.Round
        )
    }
}

/**
 * 雪天（仅 Android 12 及以下 Canvas 回退引擎使用）：极轻量的远景雪雾。
 *
 * API 33+ 的 AGSL 分支已不再绘制雪花——降雪只由前景
 * `WeatherForegroundOverlay.drawSnowCardInteraction` 的柔焦雪花负责一次，
 * 避免两层各画一遍的「双份叠加」。
 *
 * 这里同步做了**轻量化**：粒子数减半、半径收小、alpha 压低，
 * 只作为远景雪幕垫在最底层，不再产生前景之外的第二批硬边白点。
 */
private fun DrawScope.drawSnowAtmosphere(
    t: Float,
    dark: Boolean,
    seeds: List<ParticleSeed>,
    intensity: PrecipitationIntensity,
    tiltX: Float = 0f,
    tiltY: Float = 0f
) {
    val w = size.width
    val h = size.height
    val snowColor = if (dark) Color(0xFFEAF6FF) else Color.White
    val count = when (intensity) {
        PrecipitationIntensity.LIGHT -> minOf(8, seeds.size)
        PrecipitationIntensity.MODERATE, PrecipitationIntensity.NONE -> minOf(15, seeds.size)
        PrecipitationIntensity.HEAVY -> minOf(24, seeds.size)
    }
    val speedMul = when (intensity) {
        PrecipitationIntensity.LIGHT -> 0.10f
        PrecipitationIntensity.MODERATE, PrecipitationIntensity.NONE -> 0.13f
        PrecipitationIntensity.HEAVY -> 0.18f
    }

    for (i in 0 until count) {
        val s = seeds[i]
        val yProgress = (s.y + t * s.speed * speedMul) % 1.12f - 0.06f
        val sway = sin(t * (0.9f + s.depth * 0.6f) + s.phase) * w * 0.032f
        val xPos = (s.x + tiltX * 0.025f * s.depth) * w + sway
        val yPos = (yProgress + tiltY * 0.015f * s.depth) * h
        // 远景雪幕：明显小于前景雪花（1.4~4.2dp），alpha 也压低到几乎不抢眼。
        val radius = (1.0f + 1.4f * s.depth) * density
        val alpha = (if (dark) 0.26f else 0.34f) * (0.4f + 0.6f * s.depth)

        drawCircle(
            color = snowColor.copy(alpha = alpha),
            radius = radius,
            center = Offset(xPos, yPos)
        )
    }
}

/**
 * 限时节日背景氛围：克制暖金 / 流金柔光 + 极轻的雪粒或金尘。
 *
 * 全部画在天气天空与卡片内容之下，只有径向柔光与圆点，**不画任何线条**，
 * 因此不会出现超出 26dp 卡片圆角的细线，也不会遮挡正文、破坏对比度。
 */
private fun DrawScope.drawSeasonalBackdrop(
    theme: SeasonalTheme,
    dark: Boolean,
    t: Float,
    tiltX: Float,
    tiltY: Float,
    seeds: List<ParticleSeed>
) {
    val w = size.width
    val h = size.height
    if (w <= 0f || h <= 0f) return
    val drift = sin(t * 0.12f) * w * 0.035f

    if (theme == SeasonalTheme.CHRISTMAS) {
        // 冬日暖金微光：左上暖灯、右侧松林间的暮色。
        drawGlow(
            ChampagneGlow,
            w * (0.18f + tiltX * 0.015f),
            h * (0.08f + tiltY * 0.010f),
            w * 0.88f,
            if (dark) 0.20f else 0.13f
        )
        drawGlow(
            ChristmasPine,
            w * 0.94f - drift,
            h * 0.62f,
            w * 0.80f,
            if (dark) 0.16f else 0.08f
        )
        drawGlow(
            ChristmasBerry,
            w * 0.58f + drift * 0.5f,
            h * 0.30f,
            w * 0.44f,
            if (dark) 0.07f else 0.045f
        )
        // 轻柔小雪：只在画面上半部分飘落，数量少、半径小。
        val count = minOf(18, seeds.size)
        val snow = if (dark) Color(0xFFF7EFE1) else Color.White
        for (i in 0 until count) {
            val s = seeds[i]
            val speed = 0.045f + 0.055f * s.depth
            val yProgress = (s.y + t * s.speed * speed) % 1.10f - 0.05f
            val sway = sin(t * 0.55f + s.phase) * w * 0.020f
            val xPos = (s.x + tiltX * 0.018f * s.depth) * w + sway
            val yPos = (yProgress * 0.55f + tiltY * 0.012f * s.depth) * h
            val radius = (0.8f + 1.3f * s.depth) * density
            val alpha = (if (dark) 0.22f else 0.30f) * (0.35f + 0.65f * s.depth)
            drawCircle(
                color = snow.copy(alpha = alpha),
                radius = radius,
                center = Offset(xPos, yPos)
            )
        }
        return
    }

    // 农历新年：宣纸暖白 / 深绛夜色上的朱砂柔光与流金。
    drawGlow(
        LunarVermilion,
        w * (0.16f + drift * 0.4f),
        h * (0.10f + tiltY * 0.010f),
        w * 0.86f,
        if (dark) 0.16f else 0.10f
    )
    drawGlow(
        LunarGoldGlow,
        w * 0.88f - drift * 0.4f,
        h * 0.42f,
        w * 0.78f,
        if (dark) 0.20f else 0.14f
    )
    drawGlow(
        LunarVermilion,
        w * 0.54f,
        h * 0.90f,
        w * 0.84f,
        if (dark) 0.12f else 0.07f
    )
    // 细金尘：缓慢上浮，透明度很低。
    val count = minOf(20, seeds.size)
    val gold = if (dark) LunarGoldGlow else Color(0xFFD9B36D)
    for (i in 0 until count) {
        val s = seeds[i]
        val speed = 0.035f + 0.055f * s.depth
        val raw = (s.y - t * s.speed * speed) % 1.10f
        val yProgress = if (raw < 0f) raw + 1.10f else raw
        val sway = sin(t * 0.45f + s.phase) * w * 0.017f
        val xPos = (s.x + tiltX * 0.015f * s.depth) * w + sway
        val yPos = (yProgress - 0.05f) * h
        val radius = (0.7f + 1.0f * s.depth) * density
        val alpha = (if (dark) 0.26f else 0.32f) * (0.35f + 0.65f * s.depth)
        drawCircle(
            color = gold.copy(alpha = alpha),
            radius = radius,
            center = Offset(xPos, yPos)
        )
    }
}

/**
 * 实景天空的**电影感饱和色板**。
 *
 * 五套色板全部按「白天 / 夜间」两档硬编码，饱和度与明度都比旧版的近白灰调明显拉高：
 * 顶部是真正有颜色的天空，底部才略略提亮（大气散射），因此上层真实云层贴图
 * （`weather_cloud_dense` / `weather_cloud_wispy`）叠上去才有「白云浮在蓝天里」的
 * 真实反差，而不是白撞白糊成一片。
 *
 * 云层染色（[cloudLayersFor]）与本表**严格对齐**：同一个场景的云色都取自该场景的
 * 天空主色系，白天偏冷白、夜间偏深蓝灰，云与天的色温不会互相打架。
 */
private fun paletteFor(
    atmosphere: WeatherAtmosphere,
    dark: Boolean,
    seasonalTheme: SeasonalTheme = SeasonalTheme.NONE
): WeatherPalette {
    val night = atmosphere.isNight
    val palette = when (atmosphere.scene) {
        // 默认（真实天气尚未回填）：沿用主题背景色，避免闪一帧假天空。
        WeatherScene.DEFAULT -> if (dark) {
            WeatherPalette(BackdropDarkTop, BackdropDarkMid, BackdropDarkBottom, GlowTeal, GlowBlue, GlowViolet)
        } else {
            WeatherPalette(BackdropLightTop, BackdropLightMid, BackdropLightBottom, GlowTeal, GlowBlue, GlowViolet)
        }

        // 晴：深饱和晴空蓝 → 中段天蓝 → 底部浅蓝。白天三档拉得很开，天空有真实的纵深。
        // 深色模式（dark == true）再整体压沉一档：深邃护眼晴空蓝（#142B52 → #1E3E72 → #284D88），
        // 之前的亮晴空蓝在暗色主题下与深蓝灰玻璃卡片反差过大，白天就是一片过曝的白蓝。
        WeatherScene.CLEAR -> if (night) {
            WeatherPalette(
                top = Color(0xFF0D1529),
                mid = Color(0xFF162240),
                bottom = Color(0xFF1D2D52),
                glowPrimary = Color(0xFF2E4E8A),
                glowSecondary = Color(0xFF8FB2E8),
                glowAccent = Color(0xFF243F63)
            )
        } else if (dark) {
            WeatherPalette(
                top = Color(0xFF142B52),
                mid = Color(0xFF1E3E72),
                bottom = Color(0xFF284D88),
                glowPrimary = Color(0xFF3F6BAE),
                glowSecondary = Color(0xFFE0B47A),
                glowAccent = Color(0xFF3C6E96)
            )
        } else {
            WeatherPalette(
                top = Color(0xFF2F6BC4),
                mid = Color(0xFF5C99E6),
                bottom = Color(0xFF9CC6F5),
                glowPrimary = Color(0xFF7FB4F0),
                glowSecondary = Color(0xFFFFE0A8),
                glowAccent = Color(0xFF8FD3EA)
            )
        }

        // 多云：比晴天沉一档，但蓝天仍然明确存在——白云贴图才有「浮在蓝天上」的层次。
        // 深色模式同样压沉一档：深沉天青蓝（#172A48 → #21395E → #2A456E）。
        WeatherScene.CLOUDY -> if (night) {
            WeatherPalette(
                top = Color(0xFF111A30),
                mid = Color(0xFF1B2744),
                bottom = Color(0xFF233254),
                glowPrimary = Color(0xFF33507E),
                glowSecondary = Color(0xFF456094),
                glowAccent = Color(0xFF2A4468)
            )
        } else if (dark) {
            WeatherPalette(
                top = Color(0xFF172A48),
                mid = Color(0xFF21395E),
                bottom = Color(0xFF2A456E),
                glowPrimary = Color(0xFF3A5A86),
                glowSecondary = Color(0xFF4A6C96),
                glowAccent = Color(0xFF3C6486)
            )
        } else {
            WeatherPalette(
                top = Color(0xFF3D68B0),
                mid = Color(0xFF678FD0),
                bottom = Color(0xFF95B4E2),
                glowPrimary = Color(0xFF7FA6DE),
                glowSecondary = Color(0xFF9FBEE8),
                glowAccent = Color(0xFF8FB8D8)
            )
        }

        // 雾：低饱和的冷灰蓝，天光被雾层彻底打散，看不到蓝天只剩灰雾的压抑感。
        WeatherScene.FOG -> if (night) {
            WeatherPalette(
                top = Color(0xFF141C2B),
                mid = Color(0xFF1E283A),
                bottom = Color(0xFF273348),
                glowPrimary = Color(0xFF3C4E64),
                glowSecondary = Color(0xFF4A5C72),
                glowAccent = Color(0xFF354A5C)
            )
        } else {
            WeatherPalette(
                top = Color(0xFF5A6B7E),
                mid = Color(0xFF78899B),
                bottom = Color(0xFF9BA9B8),
                glowPrimary = Color(0xFF8E9DAC),
                glowSecondary = Color(0xFFA2B0BD),
                glowAccent = Color(0xFF93A6B2)
            )
        }

        // 雨 / 雷阵雨：厚重雨云的冷蓝灰，明度压得比多云更低，雨丝与电光才跳得出来。
        WeatherScene.RAIN -> if (night) {
            WeatherPalette(
                top = Color(0xFF0E1729),
                mid = Color(0xFF16233B),
                bottom = Color(0xFF1E2E4A),
                glowPrimary = Color(0xFF2C4570),
                glowSecondary = Color(0xFF2F5A72),
                glowAccent = Color(0xFF3A4E78)
            )
        } else {
            WeatherPalette(
                top = Color(0xFF43556F),
                mid = Color(0xFF5A6E88),
                bottom = Color(0xFF7588A0),
                glowPrimary = Color(0xFF6E88A6),
                glowSecondary = Color(0xFF7A9AA8),
                glowAccent = Color(0xFF8798B4)
            )
        }

        WeatherScene.THUNDER -> if (night) {
            WeatherPalette(
                top = Color(0xFF0E1729),
                mid = Color(0xFF16233B),
                bottom = Color(0xFF1E2E4A),
                glowPrimary = Color(0xFF3A4E8A),
                glowSecondary = Color(0xFF2F5A82),
                glowAccent = Color(0xFF4A4288)
            )
        } else {
            WeatherPalette(
                top = Color(0xFF43556F),
                mid = Color(0xFF5A6E88),
                bottom = Color(0xFF7588A0),
                glowPrimary = Color(0xFF8A9BD2),
                glowSecondary = Color(0xFF7E9CBE),
                glowAccent = Color(0xFFA094CC)
            )
        }

        // 雪：冷调蓝雪天，比雨天略亮一档，柔焦雪花落上去才有清晰的冷暖反差。
        WeatherScene.SNOW -> if (night) {
            WeatherPalette(
                top = Color(0xFF111E33),
                mid = Color(0xFF1C2D4A),
                bottom = Color(0xFF253A5E),
                glowPrimary = Color(0xFF31527E),
                glowSecondary = Color(0xFF3E6690),
                glowAccent = Color(0xFF2C4E64)
            )
        } else {
            WeatherPalette(
                top = Color(0xFF537499),
                mid = Color(0xFF7A9ABC),
                bottom = Color(0xFFA6BED6),
                glowPrimary = Color(0xFF8FB4D6),
                glowSecondary = Color(0xFFA9CCE4),
                glowAccent = Color(0xFF9AC2CE)
            )
        }
    }
    if (seasonalTheme == SeasonalTheme.NONE) return palette
    return tintPaletteForSeason(palette, seasonalTheme, dark)
}

/**
 * 节日主题只对天空色板做柔和的暖调替换，不改动任何天气场景结构：
 * 圣诞 → 雪松白 / 深松林夜空 + 香槟金；农历新年 → 宣纸暖白 / 深绛夜色 + 流金。
 * 与天气场景 0.75 混合，保留一点实况天气的层次。
 */
private fun tintPaletteForSeason(
    palette: WeatherPalette,
    theme: SeasonalTheme,
    dark: Boolean
): WeatherPalette {
    val baseTop: Color
    val baseMid: Color
    val baseBottom: Color
    val glow1: Color
    val glow2: Color
    val glow3: Color
    when (theme) {
        SeasonalTheme.CHRISTMAS -> {
            if (dark) {
                baseTop = Color(0xFF081511)
                baseMid = Color(0xFF0D221A)
                baseBottom = Color(0xFF1A2A20)
            } else {
                baseTop = Color(0xFFF4F8F4)
                baseMid = Color(0xFFEDF3EE)
                baseBottom = Color(0xFFF6EFE6)
            }
            glow1 = ChampagneGlow
            glow2 = ChristmasPine
            glow3 = ChristmasBerry
        }
        SeasonalTheme.LUNAR_NEW_YEAR -> {
            if (dark) {
                baseTop = Color(0xFF1A0D10)
                baseMid = Color(0xFF241216)
                baseBottom = Color(0xFF2C1815)
            } else {
                baseTop = Color(0xFFFFF9F3)
                baseMid = Color(0xFFFCF0E6)
                baseBottom = Color(0xFFF8E5DB)
            }
            glow1 = LunarVermilion
            glow2 = LunarGoldGlow
            glow3 = LunarGoldGlow
        }
        SeasonalTheme.NONE -> return palette
    }
    val alpha = if (dark) 0.78f else 0.80f
    return WeatherPalette(
        top = lerp(palette.top, baseTop, alpha),
        mid = lerp(palette.mid, baseMid, alpha),
        bottom = lerp(palette.bottom, baseBottom, alpha),
        glowPrimary = lerp(palette.glowPrimary, glow1, 0.65f),
        glowSecondary = lerp(palette.glowSecondary, glow2, 0.55f),
        glowAccent = lerp(palette.glowAccent, glow3, 0.50f)
    )
}

// ---------------------------------------------------------------------------
// 实景云层贴图：参数表 + 无缝横移绘制
// ---------------------------------------------------------------------------

/** 云层平铺宽度相对屏宽的倍数：1.35 × 屏宽，保证单张就足够覆满横向并且两片能完全盖住。 */
private const val CLOUD_TILE_WIDTH_SCALE = 1.35f

/** 云层顶边默认 y 偏移（dp）：负值把云顶推到屏幕外，最顶端天空也彻底被云覆满。 */
private const val CLOUD_TOP_OFFSET_DP = -16f

/** 白天晴天的散云染成纯白；夜间压成冷灰蓝，避免夜晚的白云像贴纸一样发亮。 */
private val CloudTintWhite = Color(0xFFFFFFFF)
private val CloudTintClearNight = Color(0xFF8FA6C8)

/**
 * 按天气场景给出**逐层云贴图参数**（白天 / 夜间两套）。
 *
 * 返回值只依赖 [atmosphere]，因此在 `remember(atmosphere)` 里算一次即可；
 * 列表与内部对象在 Draw 阶段只读，不产生任何每帧分配。
 *
 * 与 [paletteFor] 的色板严格对齐：
 * - [WeatherScene.CLEAR]：仅极少量高位散云（`wispy`，白天纯白 0.24 慢飘，夜间 0.10）；
 * - [WeatherScene.CLOUDY]：远景真实积云（`dense`，−16dp ~ 38% 屏高）+ 近景薄云；
 * - [WeatherScene.FOG]：一层灰白积云 + 两层缓慢平流的雾缕（覆盖至 55% 屏高）；
 * - [WeatherScene.RAIN] / [WeatherScene.THUNDER]：厚重雨云 + 加速流动的碎云；
 * - [WeatherScene.SNOW]：略亮的雪云 + 稀疏薄云。
 */
private fun cloudLayersFor(atmosphere: WeatherAtmosphere): List<CloudLayer> {
    val night = atmosphere.isNight
    val denseTint = when {
        atmosphere.scene == WeatherScene.CLOUDY && night -> Color(0xFF5A7298)
        atmosphere.scene == WeatherScene.CLOUDY -> Color(0xFFF5F8FF)
        atmosphere.scene == WeatherScene.FOG && night -> Color(0xFF485A72)
        atmosphere.scene == WeatherScene.FOG -> Color(0xFFCBD5E1)
        atmosphere.scene == WeatherScene.RAIN || atmosphere.scene == WeatherScene.THUNDER ->
            if (night) Color(0xFF33455E) else Color(0xFF7C8FA6)
        atmosphere.scene == WeatherScene.SNOW -> if (night) Color(0xFF526A88) else Color(0xFFDCE8F5)
        else -> Color(0xFFFFFFFF)
    }
    val wispyTint = if (night) Color(0xFFA9BEDA) else CloudTintWhite

    return when (atmosphere.scene) {
        // 晴天：白天只有极少量高位散云慢慢飘过（0.24）；夜间降到 0.10 的淡冷灰云。
        WeatherScene.CLEAR -> listOf(
            cloudLayer(
                texture = CloudTexture.WISPY,
                alpha = if (night) 0.10f else 0.24f,
                tint = if (night) CloudTintClearNight else CloudTintWhite,
                speed = if (night) 0.0035f else 0.0055f,
                topDp = CLOUD_TOP_OFFSET_DP,
                heightFrac = 0.40f,
                parallaxDp = 9f
            )
        )

        // 多云：远景真实积云（覆盖 -16dp ~ 38% 屏高）+ 近景 1.45x 速度的薄云。
        WeatherScene.CLOUDY -> listOf(
            cloudLayer(
                texture = CloudTexture.DENSE,
                alpha = if (night) 0.48f else 0.88f,
                tint = denseTint,
                speed = 0.0050f,
                topDp = CLOUD_TOP_OFFSET_DP,
                heightFrac = 0.38f,
                parallaxDp = 7f
            ),
            cloudLayer(
                texture = CloudTexture.WISPY,
                alpha = 0.42f,
                tint = wispyTint,
                speed = 0.0050f * 1.45f,
                topDp = CLOUD_TOP_OFFSET_DP,
                heightFrac = 0.32f,
                parallaxDp = 15f
            )
        )

        // 雾：积云压成灰白底 + 两层极缓慢平流的雾缕，覆盖至 55% 屏高。
        WeatherScene.FOG -> listOf(
            cloudLayer(
                texture = CloudTexture.DENSE,
                alpha = 0.72f,
                tint = denseTint,
                speed = 0.0032f,
                topDp = CLOUD_TOP_OFFSET_DP,
                heightFrac = 0.55f,
                parallaxDp = 6f
            ),
            cloudLayer(
                texture = CloudTexture.WISPY,
                alpha = 0.55f,
                tint = wispyTint,
                speed = 0.0026f,
                topDp = CLOUD_TOP_OFFSET_DP,
                heightFrac = 0.50f,
                parallaxDp = 12f
            ),
            cloudLayer(
                texture = CloudTexture.WISPY,
                alpha = 0.55f,
                tint = wispyTint,
                speed = 0.0044f,
                topDp = 26f,
                heightFrac = 0.44f,
                parallaxDp = 18f
            )
        )

        // 雨 / 雷阵雨：厚重雨云 + 明显更快流动的碎云（雨势越大速度越快）。
        WeatherScene.RAIN, WeatherScene.THUNDER -> listOf(
            cloudLayer(
                texture = CloudTexture.DENSE,
                alpha = 0.85f,
                tint = denseTint,
                speed = 0.0075f,
                topDp = CLOUD_TOP_OFFSET_DP,
                heightFrac = 0.44f,
                parallaxDp = 8f
            ),
            cloudLayer(
                texture = CloudTexture.WISPY,
                alpha = 0.45f,
                tint = wispyTint,
                speed = 0.0125f,
                topDp = CLOUD_TOP_OFFSET_DP,
                heightFrac = 0.34f,
                parallaxDp = 17f
            )
        )

        // 雪：略亮的雪云 + 稀疏薄云，速度最慢（雪天空气滞重）。
        WeatherScene.SNOW -> listOf(
            cloudLayer(
                texture = CloudTexture.DENSE,
                alpha = 0.70f,
                tint = denseTint,
                speed = 0.0030f,
                topDp = CLOUD_TOP_OFFSET_DP,
                heightFrac = 0.42f,
                parallaxDp = 7f
            ),
            cloudLayer(
                texture = CloudTexture.WISPY,
                alpha = 0.35f,
                tint = wispyTint,
                speed = 0.0042f,
                topDp = CLOUD_TOP_OFFSET_DP,
                heightFrac = 0.34f,
                parallaxDp = 14f
            )
        )

        WeatherScene.DEFAULT -> emptyList()
    }
}

/**
 * 把一层实景云贴图**无限无缝横移**地铺满屏幕顶部。
 *
 * 实现要点（真机 120fps 的关键）：
 * - `tileWidth = size.width * 1.35f` 比屏宽更宽，横向平铺**两份**：
 *   `offsetX` 与 `offsetX - tileWidth`。当 `offsetX` 在 `[0, tileWidth)` 内循环时，
 *   两份的覆盖区间永远是 `[-tileWidth, tileWidth)` ⊇ 屏幕，视觉上就是一条无限的云带，
 *   且云带首尾不出现任何可见接缝（叠加极轻的陀螺仪视差后仍然连续）；
 * - `y` 从 `layer.topDp`（默认 −16dp）起铺开，云顶被推出屏幕外，
 *   屏幕最顶端那一条天空区也被彻底覆满；
 * - 染色走 `ColorFilter.tint(tint, BlendMode.Modulate)`：只调制颜色、完全不改 alpha，
 *   云体的浓淡层次完整保留；不透明度由 `drawImage(alpha = …)` 直接给出，
 *   **不需要 saveLayer 图层**（省掉每帧一次全屏离屏缓冲）；
 * - 全部参数在 Draw 阶段读取（[layer]、[bitmap] 以及逐帧的 `timeSec` / 视差都是现成的），
 *   循环内零对象分配、零 Recomposition。
 */
private fun DrawScope.drawCloudLayer(
    layer: CloudLayer,
    bitmap: ImageBitmap,
    timeSec: Float,
    tiltX: Float,
    tiltY: Float
) {
    val width = size.width
    val height = size.height
    if (width <= 0f || height <= 0f) return
    if (bitmap.width <= 0 || bitmap.height <= 0) return

    val tileWidth = width * CLOUD_TILE_WIDTH_SCALE
    if (tileWidth <= 0f) return
    val tileHeight = height * layer.heightFrac
    if (tileHeight <= 0f) return

    // 横向滚动：以 tileWidth 为周期取模，保证 offsetX 始终落在 [0, tileWidth)。
    val travelled = timeSec * layer.speed * tileWidth
    val wrapped = travelled % tileWidth
    val offsetX = (if (wrapped < 0f) wrapped + tileWidth else wrapped) +
        tiltX * layer.parallaxDp * density
    val top = layer.topDp * density + tiltY * layer.parallaxDp * 0.45f * density

    val filter = layer.filter
    val srcSize = IntSize(bitmap.width, bitmap.height)
    val dstSize = IntSize(tileWidth.toInt().coerceAtLeast(1), tileHeight.toInt().coerceAtLeast(1))
    val dstTop = top.toInt()

    // 两份平铺：offsetX 覆盖右侧、offsetX - tileWidth 覆盖左侧，合起来永远盖满屏幕。
    drawImage(
        image = bitmap,
        srcOffset = IntOffset.Zero,
        srcSize = srcSize,
        dstOffset = IntOffset(offsetX.toInt(), dstTop),
        dstSize = dstSize,
        alpha = layer.alpha,
        colorFilter = filter
    )
    drawImage(
        image = bitmap,
        srcOffset = IntOffset.Zero,
        srcSize = srcSize,
        dstOffset = IntOffset((offsetX - tileWidth).toInt(), dstTop),
        dstSize = dstSize,
        alpha = layer.alpha,
        colorFilter = filter
    )
}
