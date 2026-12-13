package com.ecut.campuspocket.ui.liquid.backdrop

import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.RenderEffect as AndroidRenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.ecut.campuspocket.ui.liquid.LiquidBackdropEffectPlan

/**
 * 单层链式液态玻璃特效工厂（v6 T2）。
 *
 * ## 为什么必须是 chain
 *
 * Android 的 `RenderEffect` 一旦挂到 `GraphicsLayer` 上就会整层重算；如果在同一帧里
 * 再套一层 `graphicsLayer { renderEffect = ... }`，就会出现两次离屏 + 两次模糊，
 * 既费电又会让边缘出现重影。这里用 [AndroidRenderEffect.createChainEffect] 把
 * `vibrancy() → blur() → lens()` 串成**一条** DSP 链，只挂在一个图层上：
 *
 * - 颜色过滤（饱和度 ×1.5）成本极低，放在链首；
 * - `blur(14.dp)` 在链中段，`TileMode.Clamp` 避免边缘透明；
 * - `lens()` 是 API 33+ 的 AGSL 窄带折射（带轻微色散），放在链尾。
 *
 * ## 缓存契约（滚动期 0 分配）
 *
 * - uniform 必须在 `createRuntimeShaderEffect` **之前**写入，Android 在创建时快照 uniform；
 *   写晚了会永远是 0（表现为“透镜完全不折射”）；
 * - 生成的 `RenderEffect` 按 `尺寸 + 圆角 + 画质参数` 缓存，参数不变时直接复用；
 * - 缓存命中路径只做 Float/Boolean 比较，不构造 key 对象、不分配数组。
 */
internal class LiquidBackdropEffectCache {

    private var initialized = false
    private var cached: RenderEffect? = null

    private var lastWidth = -1
    private var lastHeight = -1
    private var lastCornerPx = -1f
    private var lastVibrancy = false
    private var lastBlurPx = -1f
    private var lastLensHeightPx = -1f
    private var lastLensAmountPx = -1f
    private var lastChromatic = false

    /** AGSL 着色器常驻；编译失败（极少数厂商 ROM）时保持 null 并自动降级为只有模糊。 */
    private var lensShader: RuntimeShader? = null
    private var lensShaderReady = false

    /**
     * 返回当前参数下的 Compose `RenderEffect`；无任何效果或系统不支持时返回 `null`。
     *
     * 调用方必须在 API 31+ 才调用（REDUCED / API < 31 根本不进入 drawBackdrop 路径）。
     */
    fun effectFor(
        widthPx: Int,
        heightPx: Int,
        cornerRadiusPx: Float,
        plan: LiquidBackdropEffectPlan,
        density: Density
    ): RenderEffect? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
        if (widthPx <= 0 || heightPx <= 0) return null

        val blurPx = if (plan.blurRadiusDp > 0f) with(density) { plan.blurRadiusDp.dp.toPx() } else 0f
        val lensHeightPx = if (plan.usesLens) {
            with(density) { plan.lensRefractionHeightDp.dp.toPx() }
        } else {
            0f
        }
        val lensAmountPx = if (plan.usesLens) {
            with(density) { plan.lensRefractionAmountDp.dp.toPx() }
        } else {
            0f
        }
        val chromatic = plan.usesLens && plan.lensChromaticAberration

        if (initialized &&
            widthPx == lastWidth &&
            heightPx == lastHeight &&
            cornerRadiusPx == lastCornerPx &&
            plan.appliesVibrancy == lastVibrancy &&
            blurPx == lastBlurPx &&
            lensHeightPx == lastLensHeightPx &&
            lensAmountPx == lastLensAmountPx &&
            chromatic == lastChromatic
        ) {
            return cached
        }

        val effect = buildChain(
            widthPx = widthPx,
            heightPx = heightPx,
            cornerRadiusPx = cornerRadiusPx,
            vibrancy = plan.appliesVibrancy,
            blurPx = blurPx,
            lensHeightPx = lensHeightPx,
            lensAmountPx = lensAmountPx,
            chromatic = chromatic
        )

        initialized = true
        cached = effect
        lastWidth = widthPx
        lastHeight = heightPx
        lastCornerPx = cornerRadiusPx
        lastVibrancy = plan.appliesVibrancy
        lastBlurPx = blurPx
        lastLensHeightPx = lensHeightPx
        lastLensAmountPx = lensAmountPx
        lastChromatic = chromatic
        return effect
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private fun buildChain(
        widthPx: Int,
        heightPx: Int,
        cornerRadiusPx: Float,
        vibrancy: Boolean,
        blurPx: Float,
        lensHeightPx: Float,
        lensAmountPx: Float,
        chromatic: Boolean
    ): RenderEffect? {
        // 链最多 3 段：vibrancy → blur → lens。预分配容量，只在参数变化时执行。
        val chain = ArrayList<AndroidRenderEffect>(3)
        if (vibrancy) {
            chain.add(AndroidRenderEffect.createColorFilterEffect(VibrantColorFilter))
        }
        if (blurPx > 0f) {
            chain.add(
                AndroidRenderEffect.createBlurEffect(
                    blurPx,
                    blurPx,
                    Shader.TileMode.CLAMP
                )
            )
        }
        if (lensHeightPx > 0f && lensAmountPx > 0f && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            createLensEffect(
                widthPx = widthPx,
                heightPx = heightPx,
                cornerRadiusPx = cornerRadiusPx,
                refractionHeightPx = lensHeightPx,
                refractionAmountPx = lensAmountPx,
                chromaticAberration = chromatic
            )?.let(chain::add)
        }

        // 单条链：Android 只有 createChainEffect(outer, inner) 二元版本，
        // 因此按 effects 顺序折叠：inner 先作用，outer 后作用。
        // 结果顺序为 vibrancy → blur → lens，与 docs 的「color filter ⇒ blur ⇒ lens」一致。
        var chained: AndroidRenderEffect? = null
        for (effect in chain) {
            chained = if (chained == null) {
                effect
            } else {
                AndroidRenderEffect.createChainEffect(effect, chained)
            }
        }
        return chained?.asComposeRenderEffect()
    }

    /**
     * 窄带透镜折射（API 33+）：先写 uniform，再 `createRuntimeShaderEffect`。
     *
     * 这一步只在参数键变化时执行；滚动 / 弹簧动画期间命中缓存，0 次原生分配。
     */
    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun createLensEffect(
        widthPx: Int,
        heightPx: Int,
        cornerRadiusPx: Float,
        refractionHeightPx: Float,
        refractionAmountPx: Float,
        chromaticAberration: Boolean
    ): AndroidRenderEffect? {
        val shader = obtainLensShader() ?: return null
        return runCatching {
            shader.setFloatUniform("uSize", widthPx.toFloat(), heightPx.toFloat())
            shader.setFloatUniform("uCornerRadius", cornerRadiusPx.coerceAtLeast(0f))
            shader.setFloatUniform("uRefractionHeight", refractionHeightPx.coerceAtLeast(1f))
            shader.setFloatUniform("uRefractionAmount", refractionAmountPx.coerceAtLeast(0f))
            shader.setFloatUniform("uChromatic", if (chromaticAberration) 1f else 0f)
            // 必须在 uniform 写完之后创建，Android 会在创建时快照当前 uniform。
            AndroidRenderEffect.createRuntimeShaderEffect(shader, "content")
        }.getOrNull()
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun obtainLensShader(): RuntimeShader? {
        if (lensShaderReady) return lensShader
        lensShaderReady = true
        lensShader = runCatching { RuntimeShader(LENS_REFRACTION_AGSL) }.getOrNull()
        return lensShader
    }

    private companion object {
        /** 饱和度 ×1.5，等价于 kyant0/backdrop 的 `vibrancy()`。 */
        val VibrantColorFilter: ColorMatrixColorFilter by lazy {
            ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(1.5f) })
        }

        /**
         * 圆角矩形窄带透镜折射 AGSL（API 33+）。
         *
         * - 用解析 `sdRoundRect` 求有符号距离场，位移能量只压在贴边窄带内，
         *   玻璃中心（`t = 0`）位移恒为 0，文字与图标不会被拉弯；
         * - `uRefractionHeight` 是折射带高度、`uRefractionAmount` 是最大位移量，
         *   由调用方按 14dp / 22dp 的 dp 口径换算成 px；
         * - `uChromatic = 1` 时对 R/G/B 三通道使用 1.04 / 1.00 / 0.96 的采样倍率，
         *   形成极轻的贴边色散；
         * - 只做解析几何，无循环、无 `dFdx/dFdy`，移动 GPU 单次采样成本可控。
         */
        const val LENS_REFRACTION_AGSL = """
uniform shader content;
uniform float2 uSize;
uniform float uCornerRadius;
uniform float uRefractionHeight;
uniform float uRefractionAmount;
uniform float uChromatic;

// 精确解析圆角矩形 SDF：p 为相对图层中心的坐标。
float sdRoundRect(float2 p, float2 halfSize, float r) {
    float2 q = abs(p) - halfSize + float2(r);
    return length(max(q, float2(0.0))) + min(max(q.x, q.y), 0.0) - r;
}

// 精确中心差分 SDF 梯度：直边与圆角区法线全部精确。
float2 sdRoundRectGrad(float2 p, float2 halfSize, float r) {
    float eps = 1.0;
    float gx = sdRoundRect(p + float2(eps, 0.0), halfSize, r) - sdRoundRect(p - float2(eps, 0.0), halfSize, r);
    float gy = sdRoundRect(p + float2(0.0, eps), halfSize, r) - sdRoundRect(p - float2(0.0, eps), halfSize, r);
    return normalize(float2(gx, gy) + float2(1e-5));
}

half4 main(float2 fragCoord) {
    float2 halfSize = max(uSize * 0.5, float2(1.0));
    float2 p = fragCoord - halfSize;
    float r = clamp(uCornerRadius, 0.0, min(halfSize.x, halfSize.y));

    float d = sdRoundRect(p, halfSize, r);
    float2 grad = sdRoundRectGrad(p, halfSize, r);
    float band = max(uRefractionHeight, 1.0);

    // t = 1 贴边（折射最强）；t = 0 到达折射带内边界；更深处被 clamp 到 0。
    float t = 1.0 - clamp(-d / band, 0.0, 1.0);
    // 液态弯月面折射曲线：贴边快速弯折，中心平坦区位移恒为 0 保锐利。
    float lensCurve = pow(t, 2.0);

    float2 maxCoord = max(uSize - float2(1.0), float2(0.0));
    float2 base = clamp(fragCoord, float2(0.0), maxCoord);
    // 沿法线与径向复合拉弯：直边与圆角处都能把底层色块与文字柔和拉弯贴边。
    float2 radialDir = normalize(p + float2(1e-5));
    float2 dir = normalize(grad * 0.72 + radialDir * 0.28);

    float shiftPx = lensCurve * min(uRefractionAmount, band * 1.8);

    half4 result;
    if (uChromatic > 0.5) {
        // 贴边棱镜微色散（±10% R/B 分离，仅在边缘带生效，中心 0 色散）。
        half4 sr = content.eval(clamp(base - dir * (shiftPx * 1.10), float2(0.0), maxCoord));
        half4 sg = content.eval(clamp(base - dir * shiftPx, float2(0.0), maxCoord));
        half4 sb = content.eval(clamp(base - dir * (shiftPx * 0.90), float2(0.0), maxCoord));
        result = half4(float3(float(sr.r), float(sg.g), float(sb.b)), max(max(sr.a, sg.a), sb.a));
    } else {
        result = content.eval(clamp(base - dir * shiftPx, float2(0.0), maxCoord));
    }

    // 借鉴 base.apk.1 双端对角镜面高光（uLightDir + uLightOpposite）：
    // 仅落在最外圈 2–3px 极细弧边，赋予玻璃灵动的双端追光质感。
    float rimMask = smoothstep(0.78, 1.0, t);
    float2 lightDir = normalize(float2(-0.68, -0.73));
    float primaryRim = pow(max(dot(grad, lightDir), 0.0), 3.0);
    float oppositeRim = pow(max(dot(grad, -lightDir), 0.0), 3.6) * 0.52;
    float spec = (primaryRim + oppositeRim) * rimMask * 0.36;
    float3 lit = clamp(float3(result.rgb) + float3(spec), float3(0.0), float3(1.0));
    return half4(half3(lit), result.a);
}
"""
    }
}
