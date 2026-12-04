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
 * Android 13+ (API 33+) 极速 AGSL 流体天空着色器渲染器。
 *
 * 性能设计原则（确保 120fps 丝滑滑动，GPU 耗时 < 1ms）：
 * - AGSL 全屏片元仅计算解析式流体网格天空、呼吸光斑、暖阳/月晕、轻柔顶部云雾与雷闪；
 * - 零 for 循环、零全屏多阶 FBM、零全屏像素级雨雪采样（稀疏雨丝/雪花/星点交由上层硬件 Canvas 绘制，
 *   只触碰 <1.5% 屏幕像素，避免 1080x2400 全屏过载）；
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
 * 超轻量纯解析 AGSL 天空着色器：无循环、无噪声哈希采样，全部使用基础 ALU 运算与距离平方。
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

    // 1. 一加流体风格平滑网格渐变（纯三角解析扰动，极低 GPU 负载）
    float wave = sin(uv.x * 3.1 + t * 0.20 + uTilt.x * 0.35) * cos(uv.y * 2.4 - t * 0.16);
    float yMix = clamp(uv.y + wave * 0.055, 0.0, 1.0);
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
            float2 sunPos = float2(0.84, 0.10) + uTilt * 0.038;
            float halo = softBlob(uv, sunPos, aspect, 2.2 * pulse);
            float mid = softBlob(uv, sunPos, aspect, 7.5 * pulse);
            float core = softBlob(uv, sunPos, aspect, 24.0 * pulse);
            float3 sunCol = uDark > 0.5 ? float3(1.0, 0.78, 0.45) : float3(1.0, 0.90, 0.66);
            // 三层体积光晕：外晕 + 中层暖散射 + 高亮日芯，深/浅色均明显增强。
            sky += sunCol * halo * (uDark > 0.5 ? 0.32 : 0.48);
            sky += sunCol * mid * (uDark > 0.5 ? 0.20 : 0.30);
            sky += float3(1.0, 0.99, 0.95) * core * (uDark > 0.5 ? 0.22 : 0.46);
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

    // 4. 多云 / 雾 / 雨云 / 雪云（仅上半屏做轻量解析云带）
    if (uScene > 1.5 && uv.y < 0.68) {
        float xShift = uv.x * 4.2 - t * 0.12 + uTilt.x * 0.45;
        float c1 = 0.5 + 0.5 * sin(xShift + sin(uv.y * 5.2 + t * 0.08));
        float c2 = 0.5 + 0.5 * cos(xShift * 1.65 - uv.y * 4.0 + 1.3);
        float cloud = smoothstep(0.32, 0.88, c1 * 0.6 + c2 * 0.4) * smoothstep(0.68, 0.02, uv.y);

        float3 cloudCol = uDark > 0.5 ? float3(0.58, 0.70, 0.80) : float3(0.98, 0.99, 1.0);
        // 深色多云不再是「几乎看不见」的 0.16，提至 0.34 让云层真正立起来。
        float cloudStrength = uDark > 0.5 ? 0.34 : 0.40;
        if (uScene > 3.5 && uScene < 5.5) {
            cloudCol = uDark > 0.5 ? float3(0.32, 0.44, 0.58) : float3(0.66, 0.78, 0.90);
            float rainDensity = 0.72 + 0.52 * uIntensity;
            cloudStrength = (uDark > 0.5 ? 0.34 : 0.40) * rainDensity;
        }
        sky = mix(sky, cloudCol, cloud * cloudStrength);

        // 4b. 夜间月光云缘银边（Cloud Rim Light）：云带顶部被月光勾出一道银边。
        if (uNight > 0.5) {
            float rimMask = smoothstep(0.06, 0.30, uv.y) * (1.0 - smoothstep(0.34, 0.60, uv.y));
            float rimEdge = smoothstep(0.34, 0.86, c1 * 0.6 + c2 * 0.4);
            float rim = rimEdge * rimMask * smoothstep(0.02, 0.22, uv.y);
            sky += float3(0.78, 0.87, 1.0) * rim * (uDark > 0.5 ? 0.26 : 0.14);
        }
    }

    // 5. 雷阵雨（5）：云间电光 + 偶尔的远空电光
    if (uScene > 4.5 && uScene < 5.5 && uv.y < 0.72) {
        float cycle = fract(t / 7.5) * 7.5;
        float f1 = max(0.0, 1.0 - abs(cycle - 2.25) / 0.06);
        float f2 = max(0.0, 1.0 - abs(cycle - 2.42) / 0.05) * 0.65;
        float flash = max(f1, f2);
        if (flash > 0.01) {
            float fMask = softBlob(uv, float2(0.66, 0.14) + uTilt * 0.03, aspect, 1.3);
            // 加强雨云明暗对比：电光中心更亮，同时压暗周边云体。
            sky = mix(sky, sky * 0.72, flash * 0.35);
            sky += float3(0.88, 0.94, 1.0) * fMask * flash * (uDark > 0.5 ? 0.34 : 0.40);
        }
        // 偶发远空电光（周期错开，避免与主闪同帧）
        float farCycle = fract((t + 4.1) / 11.5) * 11.5;
        float farFlash = max(0.0, 1.0 - abs(farCycle - 1.15) / 0.09);
        if (farFlash > 0.01 && uv.y > 0.34) {
            float farMask = softBlob(uv, float2(0.24, 0.52) + uTilt * 0.02, aspect, 3.4);
            sky += float3(0.80, 0.90, 1.0) * farMask * farFlash * (uDark > 0.5 ? 0.16 : 0.20);
        }
    }

    return half4(clamp(sky, 0.0, 1.0), 1.0);
}
"""
