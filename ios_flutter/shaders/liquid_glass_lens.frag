#version 460 core
#include <flutter/runtime_effect.glsl>

// ============================================================================
// 冻小梨 iOS 液态玻璃 3D 物理折射透镜（Impeller 原生 GLSL）
//
// 与 Android AGSL 版本（LiquidGlassBottomBar.kt 的 LIQUID_GLASS_LENS_AGSL）
// 保持完全一致的物理光学模型：
//   1. 精确解析 sdRoundRect + 解析 sdRoundRectGrad（不用 dFdx/dFdy）；
//   2. 在 uBevelWidth 内用 sqrt(1 - t^2) 构建四分之一圆弧凸面，
//      单位法线 normalize(vec3(grad * sinTheta, cosTheta))，sinTheta = smoothEdge * 0.88；
//   3. 斯涅尔定律按三通道折射率 1.44 / 1.48 / 1.53 分别求位移采样，形成真实 RGB 色散；
//   4. Schlick 菲涅耳轮廓反射（深色 0.36 / 浅色 0.48）；
//   5. 随 uTilt 滑动的 Blinn-Phong 镜面高光（指数 26.0，深色 0.38 / 浅色 0.52）；
//   6. 极轻内部透光基底（深色 (0.10,0.15,0.22) mix 0.16 / 浅色 (0.96,0.98,1.0) mix 0.14）。
//
// 只作用于底部双玻璃岛面积，绝不铺满全屏。所有几何量都是设备像素（FragCoord 坐标系），
// 由 Dart 侧按 devicePixelRatio 从逻辑像素换算后写入。
// ============================================================================

uniform vec2 uSize;
uniform float uCornerRadius;
uniform float uBevelWidth;
uniform float uThickness;
uniform vec2 uTilt;
uniform float uDark;
uniform sampler2D uTexture;

// Flutter 官方 runtime_effect 模板的写法：显式声明片元输出。
out vec4 fragColor;

// 符号函数（避免依赖三元运算符，各版本 Impeller 编译器都稳定支持）：
// v < 0 -> -1，v >= 0 -> +1。
float sgn(float v) {
    return step(0.0, v) * 2.0 - 1.0;
}

// 精确解析圆角矩形 SDF：p 为相对图层中心的坐标。
float sdRoundRect(vec2 p, vec2 halfSize, float r) {
    vec2 q = abs(p) - halfSize + vec2(r);
    return length(max(q, vec2(0.0))) + min(max(q.x, q.y), 0.0) - r;
}

// 解析梯度（不依赖屏幕导数）：角区取对角法线，直边区退化为单轴法线。
vec2 sdRoundRectGrad(vec2 p, vec2 halfSize, float r) {
    vec2 q = abs(p) - halfSize + vec2(r);
    vec2 sg = vec2(sgn(p.x), sgn(p.y));
    vec2 g = max(q, vec2(0.0)) * sg;
    float len = length(g);
    // 深内部 g 退化为 0：换成安全的对角方向，避免 0/0 产生 NaN
    //（该处 sinTheta 已趋近 0，方向不影响最终采样结果）。
    return mix(vec2(0.7071068, 0.7071068) * sg, g / max(len, 0.0001), step(0.0001, len));
}

// 单通道斯涅尔折射：eta = 1/ior，出射切向分量 = eta * sinI，
// 出射法向分量 = cosT = sqrt(1 - eta^2 * sinI^2)。
// 把切向分量按「穿到厚度 uThickness 处」投影回屏幕空间，
// 即 offset = n.xy * (eta / cosT) * thickness —— 凸面玻璃边缘把背景拉弯的量。
vec2 snellOffset(vec3 n, float ior, float thickness) {
    float eta = 1.0 / max(ior, 1.001);
    float cosI = clamp(n.z, 0.0, 1.0);
    float sinI2 = max(1.0 - cosI * cosI, 0.0);
    float cosT = sqrt(max(1.0 - eta * eta * sinI2, 0.0));
    float ratio = eta / max(cosT, 0.15);
    return n.xy * (ratio * thickness);
}

void main() {
    float iorR = 1.44;
    float iorG = 1.48;
    float iorB = 1.53;
    float vibrancy = 1.16;
    float specularPower = 26.0;

    // FragCoord 是设备像素坐标；uSize 同样是设备像素。
    vec2 fragCoord = FlutterFragCoord().xy;
    vec2 safeSize = max(uSize, vec2(1.0));
    vec2 halfSize = safeSize * 0.5;
    vec2 p = fragCoord - halfSize;
    float r = clamp(uCornerRadius, 0.0, min(halfSize.x, halfSize.y));

    float d = sdRoundRect(p, halfSize, r);
    vec2 grad = sdRoundRectGrad(p, halfSize, r);

    // t：0 = 贴边，1 = 距边缘 >= uBevelWidth 的平坦内部。
    float t = clamp(-d / max(uBevelWidth, 1.0), 0.0, 1.0);
    // 四分之一圆弧凸面剖面：圆角半径 = uBevelWidth，从侧壁绕到顶面。
    // 贴边处（t = 0）法线最"横"、把背景拉弯最多；到内边界（t = 1）平滑收敛为垂直视线。
    float smoothEdge = sqrt(max(1.0 - t * t, 0.0));

    float sinTheta = smoothEdge * 0.88;
    float cosTheta = sqrt(max(1.0 - sinTheta * sinTheta, 0.0));
    vec3 normal = normalize(vec3(grad * sinTheta, cosTheta));

    // 归一化 UV（[0, 1]），用于 texture() 采样。
    vec2 maxPixel = max(safeSize - vec2(1.0), vec2(0.0));
    vec2 base = clamp(fragCoord, vec2(0.0), maxPixel);
    vec2 invSize = vec2(1.0) / safeSize;

    // 三通道分别按自己的折射率求位移 -> 真实的 RGB 色散，而不是整体平移。
    vec2 offR = snellOffset(normal, iorR, uThickness);
    vec2 offG = snellOffset(normal, iorG, uThickness);
    vec2 offB = snellOffset(normal, iorB, uThickness);

    vec2 uvR = clamp(base + offR, vec2(0.0), maxPixel) * invSize;
    vec2 uvG = clamp(base + offG, vec2(0.0), maxPixel) * invSize;
    vec2 uvB = clamp(base + offB, vec2(0.0), maxPixel) * invSize;

    vec4 sr = texture(uTexture, uvR);
    vec4 sg = texture(uTexture, uvG);
    vec4 sb = texture(uTexture, uvB);

    vec3 col = vec3(sr.r, sg.g, sb.b);

    // 轻微色彩通透度：围绕亮度做 1.16 的饱和度提升，玻璃后的颜色更通透。
    float luma = dot(col, vec3(0.2126, 0.7152, 0.0722));
    col = mix(vec3(luma), col, vibrancy);

    // 极轻内部透光基底：深色深蓝 / 浅色近白，只做 0.14~0.16 的薄雾。
    vec3 tint = mix(vec3(0.10, 0.15, 0.22), vec3(0.96, 0.98, 1.0), 1.0 - uDark);
    col = mix(col, tint, mix(0.16, 0.14, 1.0 - uDark));

    // Schlick 菲涅耳轮廓反射：视线越贴弧面反射越强（深色 0.36 / 浅色 0.48）。
    float fres = 0.04 + 0.96 * pow(1.0 - clamp(normal.z, 0.0, 1.0), 3.6);
    col += vec3(fres * mix(0.36, 0.48, 1.0 - uDark));

    // Blinn-Phong 镜面高光：光源随 uTilt（重力探针）在玻璃表面滑动。
    vec3 lightDir = normalize(vec3(-0.45 + uTilt.x * 0.42, -0.72 + uTilt.y * 0.30, 0.68));
    vec3 viewDir = vec3(0.0, 0.0, 1.0);
    vec3 halfDir = normalize(lightDir + viewDir);
    float spec = pow(max(dot(normal, halfDir), 0.0), specularPower);
    col += vec3(spec * mix(0.38, 0.52, 1.0 - uDark));

    float alpha = max(max(sr.a, sg.a), sb.a);
    fragColor = vec4(clamp(col, vec3(0.0), vec3(1.0)), alpha);
}
