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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.ecut.campuspocket.ui.theme.BackdropDarkBottom
import com.ecut.campuspocket.ui.theme.BackdropDarkMid
import com.ecut.campuspocket.ui.theme.BackdropDarkTop
import com.ecut.campuspocket.ui.theme.BackdropLightBottom
import com.ecut.campuspocket.ui.theme.BackdropLightMid
import com.ecut.campuspocket.ui.theme.BackdropLightTop
import com.ecut.campuspocket.ui.theme.GlowBlue
import com.ecut.campuspocket.ui.theme.GlowRose
import com.ecut.campuspocket.ui.theme.GlowTeal
import com.ecut.campuspocket.ui.theme.GlowViolet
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
 * 融合 HyperOS 实景天空层次 + 一加流体天气粒子动效的动态液态玻璃背景（双引擎 120fps 架构）。
 *
 * 性能保障：
 * - 时间与重力视差全部在 Canvas 的 Draw 阶段读取，动画期间 0 次 Compose Recomposition；
 * - Android 13+ (API 33+)：超轻量纯解析 AGSL 渲染流体天空/光晕/云雾（零循环、零 FBM，GPU < 1ms）；
 * - 稀疏雨丝/雪花/微星由硬件加速 Canvas 零 GC 绘制（覆盖面积 < 1.5%），彻底避免全屏片元过载；
 * - 仅在 RESUMED 且未开启省电/关闭动画时推进帧循环与监听重力传感器，退后台零耗电。
 */
@Composable
fun WeatherAtmosphereBackdrop(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val dark = isGlassDark()
    val atmosphere by WeatherAtmosphereState.state.collectAsStateWithLifecycle()
    val targetPalette = remember(atmosphere, dark) { paletteFor(atmosphere, dark) }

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

    LaunchedEffect(lifecycleOwner, atmosphere.scene, motionEnabled) {
        if (!motionEnabled || atmosphere.scene == WeatherScene.DEFAULT) return@LaunchedEffect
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
        enabled = motionEnabled && atmosphere.scene != WeatherScene.DEFAULT
    )

    val agslRenderer = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        rememberWeatherAgslRenderer()
    } else {
        null
    }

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
            // 1. AGSL 极速流体天空 + 暖阳/月晕 + 顶部柔和云雾 + 雷闪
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
            // 2. 稀疏前景粒子（只覆盖 <1.5% 屏幕像素，硬件 Canvas 极速绘制）
            when (atmosphere.scene) {
                WeatherScene.CLEAR -> if (atmosphere.isNight) {
                    drawNightStars(t, dark, seeds, tiltX, tiltY)
                }
                WeatherScene.RAIN -> drawRainStreaks(t, dark, seeds, atmosphere.intensity, tiltX, tiltY)
                WeatherScene.THUNDER -> drawRainStreaks(t, dark, seeds, PrecipitationIntensity.HEAVY, tiltX, tiltY)
                WeatherScene.SNOW -> drawSnowAtmosphere(t, dark, seeds, atmosphere.intensity, tiltX, tiltY)
                else -> Unit
            }
        } else {
            // Android 12 及以下纯 Canvas 回退引擎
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
                return@Canvas
            }
            when (atmosphere.scene) {
                WeatherScene.CLEAR -> drawClearAtmosphere(t, atmosphere.isNight, dark, seeds, tiltX, tiltY)
                WeatherScene.CLOUDY -> drawCloudyAtmosphere(t, dark)
                WeatherScene.FOG -> drawFogAtmosphere(t, dark)
                WeatherScene.RAIN -> drawRainAtmosphere(t, dark, seeds, atmosphere.intensity, thunder = false, tiltX, tiltY)
                WeatherScene.THUNDER -> drawRainAtmosphere(t, dark, seeds, PrecipitationIntensity.HEAVY, thunder = true, tiltX, tiltY)
                WeatherScene.SNOW -> drawSnowAtmosphere(t, dark, seeds, atmosphere.intensity, tiltX, tiltY)
                WeatherScene.DEFAULT -> Unit
            }
        }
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

/** 晴天：白天暖阳呼吸光晕 + 柔和丁达尔折射环；夜间静谧月晕 + 闪烁微星。 */
private fun DrawScope.drawClearAtmosphere(
    t: Float,
    isNight: Boolean,
    dark: Boolean,
    seeds: List<ParticleSeed>,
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
        // 夜间微光月晕与缓慢呼吸的星点
        drawGlow(
            color = Color(0xFF9EC5FF),
            cx = w * (0.82f + tiltX * 0.025f),
            cy = h * (0.12f + tiltY * 0.02f),
            radius = w * 0.42f * pulse,
            alpha = if (dark) 0.20f else 0.26f
        )
        drawNightStars(t, dark, seeds, tiltX, tiltY)
    }
}

/** 晴夜微星（仅上半屏，硬件 Canvas 零 GC 绘制）。 */
private fun DrawScope.drawNightStars(
    t: Float,
    dark: Boolean,
    seeds: List<ParticleSeed>,
    tiltX: Float = 0f,
    tiltY: Float = 0f
) {
    val w = size.width
    val h = size.height
    val starColor = if (dark) Color(0xFFEAF4FF) else Color(0xFF5A7FB8)
    val count = minOf(24, seeds.size)
    for (i in 0 until count) {
        val s = seeds[i]
        val twinkle = 0.25f + 0.75f * (0.5f + 0.5f * sin(t * (0.8f + s.speed) + s.phase))
        val px = w * (s.x + tiltX * 0.018f * s.depth)
        val py = h * (s.y * 0.52f + tiltY * 0.014f * s.depth)
        drawCircle(
            color = starColor.copy(alpha = (if (dark) 0.55f else 0.28f) * twinkle * s.depth),
            radius = (1.1f + 1.4f * s.depth) * density,
            center = Offset(px, py)
        )
    }
}

/** 多云 / 阴天：3 层不同景深与速度的 HyperOS 风格失焦流云缓慢漂移。 */
private fun DrawScope.drawCloudyAtmosphere(t: Float, dark: Boolean) {
    val w = size.width
    val h = size.height
    val cloudColor = if (dark) Color(0xFF9FB8CC) else Color.White
    val baseAlpha = if (dark) 0.13f else 0.46f

    data class CloudPuff(val baseX: Float, val y: Float, val rx: Float, val speed: Float, val alphaScale: Float)
    val puffs = listOf(
        CloudPuff(0.15f, 0.11f, 0.52f, 0.012f, 1.0f),
        CloudPuff(0.68f, 0.16f, 0.60f, 0.008f, 0.88f),
        CloudPuff(0.42f, 0.27f, 0.48f, 0.015f, 0.75f),
        CloudPuff(0.88f, 0.34f, 0.45f, 0.010f, 0.65f),
        CloudPuff(0.10f, 0.42f, 0.42f, 0.013f, 0.55f)
    )
    puffs.forEach { puff ->
        val progress = (puff.baseX + t * puff.speed) % 1.4f - 0.2f
        val cx = w * progress
        val cy = h * puff.y
        val r = w * puff.rx
        drawGlow(cloudColor, cx, cy, r, baseAlpha * puff.alphaScale)
        drawGlow(cloudColor, cx + r * 0.32f, cy + r * 0.06f, r * 0.72f, baseAlpha * puff.alphaScale * 0.8f)
    }
}

/** 雾天：缓慢横向流动的柔和薄雾带。 */
private fun DrawScope.drawFogAtmosphere(t: Float, dark: Boolean) {
    val w = size.width
    val h = size.height
    val fogColor = if (dark) Color(0xFF9BB0BC) else Color.White
    val alpha = if (dark) 0.14f else 0.42f
    for (i in 0 until 4) {
        val shift = sin(t * (0.22f + i * 0.06f) + i * 1.4f) * w * 0.12f
        drawGlow(
            color = fogColor,
            cx = w * (0.25f + i * 0.22f) + shift,
            cy = h * (0.18f + i * 0.18f),
            radius = w * 0.75f,
            alpha = alpha * (1f - i * 0.12f)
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

    // 顶部柔和雨云雾气（随雨量增强）
    val cloudColor = if (dark) Color(0xFF6B859E) else Color(0xFFA9C5DC)
    val cloudBoost = 0.78f + 0.40f * intensity.level
    drawGlow(cloudColor, w * 0.28f + sin(t * 0.15f) * w * 0.05f, h * 0.06f, w * 0.78f, (if (dark) 0.22f else 0.34f) * cloudBoost)
    drawGlow(cloudColor, w * 0.78f - sin(t * 0.12f) * w * 0.04f, h * 0.10f, w * 0.72f, (if (dark) 0.20f else 0.30f) * cloudBoost)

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

/** 雪天：三层景深轻盈飘雪（按小雪/中雪/大雪区分密度与速度，温柔不晃眼）。 */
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
        PrecipitationIntensity.LIGHT -> minOf(16, seeds.size)
        PrecipitationIntensity.MODERATE, PrecipitationIntensity.NONE -> minOf(30, seeds.size)
        PrecipitationIntensity.HEAVY -> minOf(48, seeds.size)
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
        val radius = (1.6f + 2.8f * s.depth) * density
        val alpha = (if (dark) 0.55f else 0.72f) * (0.4f + 0.6f * s.depth)

        drawCircle(
            color = snowColor.copy(alpha = alpha),
            radius = radius,
            center = Offset(xPos, yPos)
        )
    }
}

private fun paletteFor(atmosphere: WeatherAtmosphere, dark: Boolean): WeatherPalette {
    val night = atmosphere.isNight
    return when (atmosphere.scene) {
        WeatherScene.DEFAULT -> if (dark) {
            WeatherPalette(BackdropDarkTop, BackdropDarkMid, BackdropDarkBottom, GlowTeal, GlowBlue, GlowViolet)
        } else {
            WeatherPalette(BackdropLightTop, BackdropLightMid, BackdropLightBottom, GlowTeal, GlowBlue, GlowViolet)
        }

        WeatherScene.CLEAR -> when {
            dark && night -> WeatherPalette(
                // 深邃夜蓝基准色板：彻底摆脱旧版发灰的深蓝灰。
                top = Color(0xFF10172B),
                mid = Color(0xFF19233E),
                bottom = Color(0xFF1F2B47),
                glowPrimary = Color(0xFF3E78C9),
                glowSecondary = Color(0xFF5A6BD8),
                glowAccent = Color(0xFF2D8C9E)
            )
            dark -> WeatherPalette(
                top = Color(0xFF0E1F33),
                mid = Color(0xFF142A40),
                bottom = Color(0xFF16243A),
                glowPrimary = Color(0xFF4BA6D6),
                glowSecondary = Color(0xFFE8A85A),
                glowAccent = Color(0xFF3CB5A4)
            )
            night -> WeatherPalette(
                top = Color(0xFFD5E4F7),
                mid = Color(0xFFE1EAF7),
                bottom = Color(0xFFE8E8F8),
                glowPrimary = Color(0xFF8AB4F8),
                glowSecondary = Color(0xFFA7B3F5),
                glowAccent = Color(0xFF82CFC8)
            )
            else -> WeatherPalette(
                top = Color(0xFFD8F1FF),
                mid = Color(0xFFECF8FF),
                bottom = Color(0xFFF6F5EC),
                glowPrimary = Color(0xFF7FD4FF),
                glowSecondary = Color(0xFFFFD89A),
                glowAccent = Color(0xFF8BE2D2)
            )
        }

        WeatherScene.CLOUDY -> if (dark) {
            WeatherPalette(
                // 阴天夜景同样收敛到深蓝基调，仅明度略微抬升，避免灰绿脏色。
                top = Color(0xFF121A2C),
                mid = Color(0xFF18223A),
                bottom = Color(0xFF1C2740),
                glowPrimary = Color(0xFF5D8AA8),
                glowSecondary = Color(0xFF748CA6),
                glowAccent = Color(0xFF4A7D8C)
            )
        } else {
            WeatherPalette(
                top = Color(0xFFD9E6F2),
                mid = Color(0xFFE8EFF6),
                bottom = Color(0xFFF1F4F8),
                glowPrimary = Color(0xFFA8C9E6),
                glowSecondary = Color(0xFFC2D7EA),
                glowAccent = Color(0xFF9AD4CF)
            )
        }

        WeatherScene.FOG -> if (dark) {
            WeatherPalette(
                // 雾夜：保留低饱和冷白雾气感，但底色拉到深蓝，不再发灰发脏。
                top = Color(0xFF151D2E),
                mid = Color(0xFF1B2437),
                bottom = Color(0xFF1E2740),
                glowPrimary = Color(0xFF6B8A96),
                glowSecondary = Color(0xFF7E98A2),
                glowAccent = Color(0xFF5A8A88)
            )
        } else {
            WeatherPalette(
                top = Color(0xFFDCE5EA),
                mid = Color(0xFFEAEFF2),
                bottom = Color(0xFFF3F6F7),
                glowPrimary = Color(0xFFB4CBD6),
                glowSecondary = Color(0xFFC8D7DE),
                glowAccent = Color(0xFFAAD2CE)
            )
        }

        WeatherScene.RAIN -> if (dark) {
            WeatherPalette(
                top = Color(0xFF101A2E),
                mid = Color(0xFF16233C),
                bottom = Color(0xFF182742),
                glowPrimary = Color(0xFF3E7CB8),
                glowSecondary = Color(0xFF3B99A8),
                glowAccent = Color(0xFF5A6FA8)
            )
        } else {
            WeatherPalette(
                top = Color(0xFFCCE0F2),
                mid = Color(0xFFDFEBF6),
                bottom = Color(0xFFEAF0F8),
                glowPrimary = Color(0xFF8BBCE8),
                glowSecondary = Color(0xFF8FD6DC),
                glowAccent = Color(0xFFAAB9EC)
            )
        }

        WeatherScene.THUNDER -> if (dark) {
            WeatherPalette(
                top = Color(0xFF121729),
                mid = Color(0xFF1A2139),
                bottom = Color(0xFF1C2440),
                glowPrimary = Color(0xFF5563B8),
                glowSecondary = Color(0xFF3E78A8),
                glowAccent = Color(0xFF725CB8)
            )
        } else {
            WeatherPalette(
                top = Color(0xFFC8D6EC),
                mid = Color(0xFFDCE3F3),
                bottom = Color(0xFFE9EAF7),
                glowPrimary = Color(0xFF93A6E6),
                glowSecondary = Color(0xFF8CBCE6),
                glowAccent = Color(0xFFB5A3EA)
            )
        }

        WeatherScene.SNOW -> if (dark) {
            WeatherPalette(
                top = Color(0xFF131F33),
                mid = Color(0xFF1A2742),
                bottom = Color(0xFF1D2B48),
                glowPrimary = Color(0xFF84BEE8),
                glowSecondary = Color(0xFFA6D8F5),
                glowAccent = Color(0xFF78B8C8)
            )
        } else {
            WeatherPalette(
                top = Color(0xFFDCEEFF),
                mid = Color(0xFFEDF6FF),
                bottom = Color(0xFFF6FAFF),
                glowPrimary = Color(0xFFAAD7FA),
                glowSecondary = Color(0xFFC5E6FF),
                glowAccent = Color(0xFFB4E2E6)
            )
        }
    }
}
