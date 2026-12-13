package com.ecut.campuspocket.ui.liquid

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import com.ecut.campuspocket.ui.components.isGlassDark

/**
 * 模态面板（BottomSheet / 大型弹层）的统一托底色。
 *
 * 唯一真源仍然是 [LiquidGlassTokens.resolve]：这里只负责把「当前画质档位 + 明暗主题」
 * 翻译成 [LiquidGlassTier.MODAL_SHEET] 的 `containerColor`，避免每个 BottomSheet
 * 各自手拼一份渐变色 / 硬编码色块，导致浅色下偏灰、深色下发白。
 *
 * 模态层在任何档位下都**不折射**（见 [LiquidGlassTokens] 红线），因此弹窗里的大段
 * 文字与按钮永远不会被 AGSL 拉弯；托底色随画质档位加厚，保证对比度。
 */
@Composable
fun liquidModalSheetContainerColor(): Color {
    val quality = LocalLiquidGlassQuality.current
    val dark = isGlassDark()
    return remember(quality, dark) {
        LiquidGlassTokens.resolve(
            tier = LiquidGlassTier.MODAL_SHEET,
            quality = quality,
            isDark = dark
        ).containerColor
    }
}

/**
 * 模态面板背后遮罩的统一暗化色。
 *
 * 深色主题用纯黑 56% 压暗背景，浅色主题用深蓝黑 36%：两者都足够把背后的页面
 * 推远，又不会在浅色模式下糊成一块死黑，弹窗内文字的对比度因此始终稳定。
 */
@Composable
fun liquidModalSheetScrimColor(): Color = if (isGlassDark()) {
    Color.Black.copy(alpha = 0.56f)
} else {
    Color(0xFF0F172A).copy(alpha = 0.36f)
}
