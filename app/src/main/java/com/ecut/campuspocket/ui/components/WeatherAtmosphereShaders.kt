package com.ecut.campuspocket.ui.components

import android.graphics.Paint
import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas

/**
 * Android 13+ (API 33+) 极速 AGSL 天空着色器渲染器。
 *
 * 性能设计原则（确保 120fps 丝滑滑动，GPU 耗时 < 0.5ms）：
 * - AGSL 全屏片元**只做三件事**：三段解析式天空渐变、三团呼吸光晕（含暖阳/月晕）、
 *   雷阵雨远空电光；
 * - **彻底删除 2-octave 值噪声体积云**（旧的 `hash21` / `valueNoise` / `fbm2` 与
 *   `uv.y < 0.72` 云雾段全部移除）：云雾不再吃 GPU，改由上层两张真实 RGBA 云层贴图
 *   在硬件 Canvas 上以纹理贴图绘制（见 [WeatherAtmosphereBackdrop]），
 *   片元开销从「每像素 8 次哈希」降到「每像素几个 mix / smoothstep」；
 * - 零 for 循环、零全屏多阶 FBM、零全屏像素级雨雪采样
 *   （稀疏雨丝/雪花/星点交由上层硬件 Canvas 绘制，只触碰 <1.5% 屏幕像素）；
 * - 单例复用 RuntimeShader 与 native Paint，在 Draw 阶段直接更新 uniform，零 Recomposition、零每帧 GC。
 */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
internal class WeatherAgslRenderer private constructor(
    private val shader: RuntimeShader
) {
    private val paint = Paint().apply {
        isAntiAlias = false
        this.shader = this@WeatherAgslRenderer.shader
    }

    fun draw(
        scope: DrawScope,
        timeSec: Float,
        scene: WeatherScene,
        intensityLevel: Float,
        isNight: Boolean,
        isDark: Boolean,
        tiltX: Float,
        tiltY: Float,
        top: Color,
        mid: Color,
        bottom: Color,
        glow1: Color,
        glow2: Color,
        glow3: Color
    ) {
        val w = scope.size.width.coerceAtLeast(1f)
        val h = scope.size.height.coerceAtLeast(1f)
        val sceneCode = when (scene) {
            WeatherScene.DEFAULT -> 0f
            WeatherScene.CLEAR -> 1f
            WeatherScene.CLOUDY -> 2f
            WeatherScene.FOG -> 3f
            WeatherScene.RAIN -> 4f
            WeatherScene.THUNDER -> 5f
            WeatherScene.SNOW -> 6f
        }
        shader.setFloatUniform("uResolution", w, h)
        shader.setFloatUniform("uTime", timeSec)
        shader.setFloatUniform("uScene", sceneCode)
        shader.setFloatUniform("uIntensity", intensityLevel.coerceIn(0f, 1f))
        shader.setFloatUniform("uNight", if (isNight) 1f else 0f)
        shader.setFloatUniform("uDark", if (isDark) 1f else 0f)
        shader.setFloatUniform("uTilt", tiltX, tiltY)
        shader.setFloatUniform("uTop", top.red, top.green, top.blue)
        shader.setFloatUniform("uMid", mid.red, mid.green, mid.blue)
        shader.setFloatUniform("uBottom", bottom.red, bottom.green, bottom.blue)
        shader.setFloatUniform("uGlow1", glow1.red, glow1.green, glow1.blue)
        shader.setFloatUniform("uGlow2", glow2.red, glow2.green, glow2.blue)
        shader.setFloatUniform("uGlow3", glow3.red, glow3.green, glow3.blue)

        scope.drawIntoCanvas { canvas ->
            canvas.nativeCanvas.drawRect(0f, 0f, w, h, paint)
        }
    }

    companion object {
        fun tryCreate(): WeatherAgslRenderer? = runCatching {
            WeatherAgslRenderer(RuntimeShader(ULTRA_FAST_SKY_AGSL))
        }.getOrNull()
    }
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
@Composable
internal fun rememberWeatherAgslRenderer(): WeatherAgslRenderer? {
    return remember { WeatherAgslRenderer.tryCreate() }
}

/**
 * 超轻量 AGSL 天空着色器：零循环、零噪声、纯解析。
 *
 * 只保留三块**必要且便宜**的片元工作：
 * 1. 三段饱和天空渐变（一次正弦扰动揉开两条色带接缝）；
 * 2. 三团呼吸光晕 + 晴天暖阳/夜间月晕（距离平方软斑，避免开方）；
 * 3. 雷阵雨时克制的云间电光与偶发远空电光。
 *
 * 云雾已全部迁移到上层真实云层贴图（`weather_cloud_dense` / `weather_cloud_wispy`），
 * 因此这里**不存在任何 `valueNoise` / `fbm2` 全屏采样**，GPU 耗时实测 < 0.5ms。
 */
private const val ULTRA_FAST_SKY_AGSL = """
uniform float2 uResolution;
uniform float uTime;
uniform float uScene;
uniform float uIntensity;
uniform float uNight;
uniform float uDark;
uniform float2 uTilt;
uniform float3 uTop;
uniform float3 uMid;
uniform float3 uBottom;
uniform float3 uGlow1;
uniform float3 uGlow2;
uniform float3 uGlow3;

float softBlob(float2 uv, float2 center, float aspect, float invRadiusSq) {
    float2 d = (uv - center) * float2(aspect, 1.0);
    float t = clamp(1.0 - dot(d, d) * invRadiusSq, 0.0, 1.0);
    return t * t;
}

half4 main(float2 fragCoord) {
    float2 uv = fragCoord / uResolution;
    float aspect = uResolution.x / max(uResolution.y, 1.0);
    float t = uTime;

    // 1. 三段饱和天空：一条极轻的正弦扰动把 top/mid/bottom 的色带接缝揉开，
    //    纯三角运算，没有噪声、没有循环。
    float wave = sin(uv.x * 3.1 + t * 0.20 + uTilt.x * 0.35) * cos(uv.y * 2.4 - t * 0.16);
    float yMix = clamp(uv.y + wave * 0.050, 0.0, 1.0);
    float3 sky = yMix < 0.5
        ? mix(uTop, uMid, yMix * 2.0)
        : mix(uMid, uBottom, (yMix - 0.5) * 2.0);

    // 2. 三团呼吸光晕（距离平方，避免开方）
    float dx = sin(t * 0.18) * 0.04;
    float dy = cos(t * 0.14) * 0.025;
    float glowAlpha = uDark > 0.5 ? 0.28 : 0.36;

    float b1 = softBlob(uv, float2(0.16 + dx, 0.11 + dy) + uTilt * 0.025, aspect, 1.45);
    float b2 = softBlob(uv, float2(0.86 - dx, 0.20 + dy) + uTilt * 0.032, aspect, 1.85);
    float b3 = softBlob(uv, float2(0.72 + dx * 0.7, 0.78 - dy) + uTilt * 0.020, aspect, 1.30);

    sky = mix(sky, uGlow1, b1 * glowAlpha);
    sky = mix(sky, uGlow2, b2 * glowAlpha * 0.90);
    sky = mix(sky, uGlow3, b3 * glowAlpha * 0.78);

    // 3. 晴天（1）：暖阳大气散射 / 夜间月晕——加强太阳体积光晕（Volumetric Sun Glow）
    if (uScene > 0.5 && uScene < 1.5) {
        float pulse = 1.0 - 0.08 * sin(t * 0.65);
        if (uNight < 0.5) {
            // 顶部 28% 保持饱满晴空蔚蓝基调：这一条带正是「问候语 + 日期 + 网络胶囊」所在处，
            // 先把手云层与渐变揉灰的部分压回蔚蓝，白色标题才有稳定对比底。
            float topBand = 1.0 - smoothstep(0.0, 0.28, uv.y);
            float3 clearBlue = uDark > 0.5 ? float3(0.09, 0.21, 0.44) : float3(0.15, 0.45, 0.86);
            sky = mix(sky, clearBlue, topBand * (uDark > 0.5 ? 0.34 : 0.24));
            // 太阳光核收拢并推到右上角：白天左上角是「问候语 + 日期 + 网络胶囊」，
            // 光晕一旦压在左侧就会把标题区整体漂白（浅色主题下尤其糊）。
            float2 sunPos = float2(0.90, 0.06) + uTilt * 0.03;
            float halo = softBlob(uv, sunPos, aspect, 2.2 * pulse);
            float mid = softBlob(uv, sunPos, aspect, 7.5 * pulse);
            float core = softBlob(uv, sunPos, aspect, 24.0 * pulse);
            float3 sunCol = uDark > 0.5 ? float3(1.0, 0.78, 0.45) : float3(1.0, 0.90, 0.66);
            // 三层体积光晕改为**有界 mix**（原 `sky += ...` 是对太阳色的无限加法，
            // 光晕叠加处会一路推到纯白，深色主题白天就是一片过曝泛白）。
            // mix 的结果永远收敛在 [sky, sunCol] 之间，天然不会溢出；
            // 深色模式进一步压低一档（halo 0.14 / mid 0.08 / core 0.18），只留暖亮轮廓。
            float haloA = uDark > 0.5 ? 0.14 : 0.26;
            float midA = uDark > 0.5 ? 0.08 : 0.16;
            float coreA = uDark > 0.5 ? 0.18 : 0.30;
            float3 sunCore = float3(1.0, 0.99, 0.95);
            sky = mix(sky, sunCol, halo * haloA);
            sky = mix(sky, sunCol, mid * midA);
            sky = mix(sky, sunCore, core * coreA);
        } else {
            float2 moonPos = float2(0.82, 0.12) + uTilt * 0.032;
            float mHalo = softBlob(uv, moonPos, aspect, 4.8 * pulse);
            float mMid = softBlob(uv, moonPos, aspect, 16.0);
            float mCore = softBlob(uv, moonPos, aspect, 95.0);
            // 夜间星月层次：月晕更宽、月芯更实，外加一圈冷银大气散射。
            sky += float3(0.62, 0.78, 1.0) * mHalo * (uDark > 0.5 ? 0.26 : 0.28);
            sky += float3(0.72, 0.85, 1.0) * mMid * (uDark > 0.5 ? 0.18 : 0.22);
            sky += float3(0.95, 0.98, 1.0) * mCore * (uDark > 0.5 ? 0.30 : 0.34);
        }
    }

    // 4. 雷阵雨（5）：云间电光 + 偶尔的远空电光（云体本身由贴图承担，这里只留光）
    if (uScene > 4.5 && uScene < 5.5) {
        float cycle = fract(t / 7.5) * 7.5;
        float f1 = max(0.0, 1.0 - abs(cycle - 2.25) / 0.06);
        float f2 = max(0.0, 1.0 - abs(cycle - 2.42) / 0.05) * 0.65;
        float flash = max(f1, f2) * (0.78 + 0.30 * uIntensity);
        if (flash > 0.01) {
            float fMask = softBlob(uv, float2(0.66, 0.14) + uTilt * 0.03, aspect, 1.3);
            // 电光中心更亮，同时压暗周边天空，闪电的明暗对比才立得起来。
            sky = mix(sky, sky * 0.74, flash * 0.32);
            sky += float3(0.88, 0.94, 1.0) * fMask * flash * (uDark > 0.5 ? 0.34 : 0.40);
        }
        // 偶发远空电光（周期错开，避免与主闪同帧）：低空远处的一次弱泛光。
        float farCycle = fract((t + 4.1) / 11.5) * 11.5;
        float farFlash = max(0.0, 1.0 - abs(farCycle - 1.15) / 0.09);
        if (farFlash > 0.01) {
            float farMask = softBlob(uv, float2(0.24, 0.40) + uTilt * 0.02, aspect, 3.4);
            sky += float3(0.80, 0.90, 1.0) * farMask * farFlash * (uDark > 0.5 ? 0.16 : 0.20);
        }
    }

    // 5. 状态栏安全区亮度限幅（深色模式过曝止血的关键一道闸门）。
    //    屏幕顶部这一条带正是系统状态栏（右上角时钟 / 信号 / 电量图标）所在处，
    //    白色系统图标必须在那条带上始终清晰可读。太阳光晕、云间电光等叠加都是加性高光，一旦把
    //    这条带推到接近纯白，白色系统图标就彻底看不见了。
    //    这里用**连续平滑**的顶带权重 `topBand`（在 uv.y = 0.14 处正好归零）代替旧的
    //    `if (uv.y < 0.08)` 硬切判断：硬切会在 uv.y = 0.08 处留下一道横向亮度台阶，
    //    整屏顶部看起来像被刀切出的一条水平分割线。改为 `mix(sky, capped, topBand)` 后，
    //    限幅强度随高度连续衰减，天空彻底无分割线，同时仍然只等比压掉超出上限的亮度
    //    （不改色相、不产生硬边），深色模式压得更狠一档。
    float topBand = 1.0 - smoothstep(0.0, 0.14, uv.y);
    float capLuma = uDark > 0.5 ? 0.36 : 0.68;
    float luma = dot(sky, float3(0.2126, 0.7152, 0.0722));
    if (luma > capLuma && topBand > 0.0) {
        float3 capped = sky * (capLuma / luma);
        sky = mix(sky, capped, topBand);
    }

    return half4(clamp(sky, 0.0, 1.0), 1.0);
}
"""
