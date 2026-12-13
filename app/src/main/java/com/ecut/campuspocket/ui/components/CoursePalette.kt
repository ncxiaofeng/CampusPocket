package com.ecut.campuspocket.ui.components

import androidx.compose.ui.graphics.Color

/**
 * v5 T2 课表课程色板的唯一真源。
 *
 * ## 设计口径（莫兰迪 / 马卡龙低饱和半透玻璃）
 *
 * - **深色主题**：8 色莫兰迪深色板，卡片填充 `alpha = 0.80f`，前景纯白；
 *   半透明底色叠在深色玻璃背景上会进一步压暗，白字对比度稳定在 4.5:1 以上；
 * - **浅色主题**：8 色马卡龙浅色板，卡片填充 `alpha = 0.86f`，前景使用深墨绿黑
 *   [Ink]；浅色板亮度高，只有深色文字才能保持高可读性，白字会直接糊在卡片里。
 *
 * ## 性能红线
 *
 * 整个对象只有不可变的 [Color] 常量与纯函数：`Color` 是 `@JvmInline value class`，
 * [foregroundFor] / [fillTopFor] 等调用**零堆分配**。课程卡片因此可以在
 * `drawWithCache` 内直接读取这些颜色，滚动 / 按压期间不会产生任何每帧分配。
 */
object CoursePalette {

    /** 深色板卡片填充透明度（任务书指定）。 */
    const val DarkCardAlpha: Float = 0.80f

    /** 浅色板卡片填充透明度（任务书指定）。 */
    const val LightCardAlpha: Float = 0.86f

    /** 浅色板卡片文字：深墨绿黑，保证马卡龙浅色上的高对比度。 */
    val Ink: Color = Color(0xFF10201E)

    /** 深色主题的背景基准（`Theme.kt` 的 `SurfaceDark`），仅用于对比度推导 / 单测。 */
    val DarkThemeBackdrop: Color = Color(0xFF121D1C)

    /** 浅色主题的背景基准（`Theme.kt` 的 `SurfaceLight`），仅用于对比度推导 / 单测。 */
    val LightThemeBackdrop: Color = Color(0xFFF9FEFD)

    /**
     * 深色主题 8 色莫兰迪色板（任务书原值，顺序不可调整）。
     *
     * 低饱和青、雾蓝、豆沙红、赤陶橙、灰紫、鼠尾草绿、灰粉、雾蓝青。
     */
    val darkColors: List<Color> = listOf(
        Color(0xFF4F8A8B),
        Color(0xFF5B84B1),
        Color(0xFFC86D7C),
        Color(0xFFD48C5A),
        Color(0xFF8373B8),
        Color(0xFF5D9B7E),
        Color(0xFFB87A9E),
        Color(0xFF6495A6)
    )

    /**
     * 浅色主题 8 色马卡龙色板（任务书原值，顺序不可调整）。
     *
     * 薄荷绿、晴空蓝、珊瑚橙、香芋紫、樱花粉、抹茶绿、蜂蜜黄、湖水青。
     */
    val lightColors: List<Color> = listOf(
        Color(0xFF6CC7B3),
        Color(0xFF6BA6E5),
        Color(0xFFEB8A73),
        Color(0xFF9F8CE8),
        Color(0xFFE582A5),
        Color(0xFF7BC47F),
        Color(0xFFE6B566),
        Color(0xFF66B8C9)
    )

    /** 当前主题对应的 8 色色板。 */
    fun colorsFor(isDark: Boolean): List<Color> = if (isDark) darkColors else lightColors

    /** 当前主题对应的卡片填充透明度。 */
    fun cardAlpha(isDark: Boolean): Float = if (isDark) DarkCardAlpha else LightCardAlpha

    /**
     * 按课程种子色取一个稳定的色板颜色。
     *
     * 负种子 / 任意大种子都安全归一，避免 `colorSeed` 为负数时数组越界。
     */
    fun colorFor(seed: Int, isDark: Boolean): Color {
        val palette = colorsFor(isDark)
        val index = ((seed % palette.size) + palette.size) % palette.size
        return palette[index]
    }

    /** 卡片主文字色：深色板纯白、浅色板深墨。 */
    fun foregroundFor(isDark: Boolean): Color = if (isDark) Color.White else Ink

    /** 次级文字（`@地点`）：同一前景色压到 8 成左右，不再换色以免显脏。 */
    fun secondaryForegroundFor(isDark: Boolean): Color =
        foregroundFor(isDark).copy(alpha = if (isDark) 0.86f else 0.78f)

    /** 底部弱化文字（教师名）：比次级再淡一档。 */
    fun tertiaryForegroundFor(isDark: Boolean): Color =
        foregroundFor(isDark).copy(alpha = if (isDark) 0.68f else 0.62f)

    /**
     * 卡片顶部 `0.75dp` 微光边颜色。
     *
     * 深色板用弱一点的白（0.34），浅色板用更亮一点的白（0.68）：
     * 马卡龙卡片本身很亮，光边太弱就完全看不见；深色卡片则不能糊成白框。
     */
    fun topEdgeColor(isDark: Boolean): Color =
        Color.White.copy(alpha = if (isDark) 0.34f else 0.68f)

    /** 卡片纵向渐变上端色（半透玻璃本体）。 */
    fun fillTopFor(base: Color, isDark: Boolean): Color =
        base.copy(alpha = cardAlpha(isDark))

    /** 卡片纵向渐变下端色：比顶端再透 8%，形成极轻的玻璃纵深。 */
    fun fillBottomFor(base: Color, isDark: Boolean): Color =
        base.copy(alpha = cardAlpha(isDark) * 0.92f)

    /** 当前主题背景基准色（仅对比度推导 / 单测使用）。 */
    fun backdropFor(isDark: Boolean): Color =
        if (isDark) DarkThemeBackdrop else LightThemeBackdrop

    /**
     * sRGB 空间下把 `source` 以 `alpha` 叠到 `background` 上，返回不透明合成色。
     *
     * 纯函数、零 Compose 依赖，供单测核对「半透卡片在真实主题背景上的文字对比度」。
     */
    fun compositeOver(source: Color, alpha: Float, background: Color): Color {
        val a = alpha.coerceIn(0f, 1f)
        return Color(
            red = source.red * a + background.red * (1f - a),
            green = source.green * a + background.green * (1f - a),
            blue = source.blue * a + background.blue * (1f - a),
            alpha = 1f
        )
    }

    /** 课程卡片在真实主题背景上的等效不透明合成色（含半透 alpha）。 */
    fun cardBackgroundOn(base: Color, isDark: Boolean): Color =
        compositeOver(base, cardAlpha(isDark), backdropFor(isDark))
}
