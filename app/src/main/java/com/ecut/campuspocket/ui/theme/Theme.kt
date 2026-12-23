package com.ecut.campuspocket.ui.theme

import android.app.Activity
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import com.ecut.campuspocket.data.calendar.SeasonalTheme

private val LightColors = lightColorScheme(
    primary = TealPrimary,
    onPrimary = TealOnPrimary,
    primaryContainer = TealContainer,
    onPrimaryContainer = TealOnContainer,
    secondary = SlateSecondary,
    onSecondary = Color.White,
    secondaryContainer = SlateContainer,
    onSecondaryContainer = SlateOnContainer,
    tertiary = BlueTertiary,
    tertiaryContainer = BlueContainer,
    onTertiaryContainer = Color(0xFF160E67),
    background = AppBackground,
    onBackground = TextPrimary,
    surface = SurfaceLight,
    onSurface = TextPrimary,
    surfaceVariant = Color(0xFFE1EFEC),
    onSurfaceVariant = TextSecondary,
    outline = Color(0xFF6F817D),
    outlineVariant = OutlineSoft,
    error = ErrorRed,
    onError = Color.White
)

private val DarkColors = darkColorScheme(
    primary = TealDark,
    onPrimary = Color(0xFF003731),
    primaryContainer = Color(0xFF115E56),
    onPrimaryContainer = TealContainer,
    secondary = Color(0xFFB9D2EA),
    onSecondary = Color(0xFF123149),
    secondaryContainer = Color(0xFF2A4357),
    onSecondaryContainer = Color(0xFFD7E8F7),
    tertiary = Color(0xFFC5C4FF),
    tertiaryContainer = Color(0xFF3A3A85),
    onTertiaryContainer = Color(0xFFE0E0FF),
    background = AppBackgroundDark,
    onBackground = Color(0xFFE0EAE7),
    surface = SurfaceDark,
    onSurface = Color(0xFFE0EAE7),
    surfaceVariant = Color(0xFF263634),
    onSurfaceVariant = Color(0xFFB6C8C3),
    outline = Color(0xFF849691),
    outlineVariant = Color(0xFF2C3E3A),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005)
)

private val ChristmasLightColors = lightColorScheme(
    primary = ChristmasPine,
    onPrimary = Color.White,
    primaryContainer = ChristmasPineContainer,
    onPrimaryContainer = Color(0xFF0C2E25),
    secondary = ChristmasBerry,
    onSecondary = Color.White,
    secondaryContainer = ChristmasBerryContainer,
    onSecondaryContainer = Color(0xFF4A1420),
    tertiary = ChampagneGold,
    onTertiary = Color.White,
    tertiaryContainer = ChampagneGoldContainer,
    onTertiaryContainer = Color(0xFF3A2A12),
    background = AppBackground,
    onBackground = Color(0xFF1C2A25),
    surface = Color(0xFFF7FBF8),
    onSurface = Color(0xFF18251F),
    surfaceVariant = Color(0xFFE4EEE8),
    onSurfaceVariant = Color(0xFF56665D),
    outline = Color(0xFF73857B),
    outlineVariant = Color(0xFFD2E0D7),
    error = ErrorRed,
    onError = Color.White
)

private val ChristmasDarkColors = darkColorScheme(
    primary = Color(0xFFA8D5BE),
    onPrimary = Color(0xFF0A2C22),
    primaryContainer = Color(0xFF164A3B),
    onPrimaryContainer = Color(0xFFD6EEE0),
    secondary = Color(0xFFE8A3A9),
    onSecondary = Color(0xFF3C0F16),
    secondaryContainer = Color(0xFF5A1E29),
    onSecondaryContainer = Color(0xFFFFD9DC),
    tertiary = Color(0xFFE8C88E),
    onTertiary = Color(0xFF3D2E13),
    tertiaryContainer = Color(0xFF5A4524),
    onTertiaryContainer = Color(0xFFF8E7C6),
    background = AppBackgroundDark,
    onBackground = Color(0xFFE2EAE5),
    surface = ChristmasPineNight,
    onSurface = Color(0xFFDDEAE3),
    surfaceVariant = Color(0xFF1F332B),
    onSurfaceVariant = Color(0xFFB4C9BF),
    outline = Color(0xFF849C91),
    outlineVariant = Color(0xFF2C4238),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005)
)

private val LunarLightColors = lightColorScheme(
    primary = LunarVermilion,
    onPrimary = Color.White,
    primaryContainer = LunarVermilionContainer,
    onPrimaryContainer = Color(0xFF471313),
    secondary = LunarGold,
    onSecondary = Color.White,
    secondaryContainer = LunarGoldContainer,
    onSecondaryContainer = Color(0xFF3F2A0E),
    tertiary = Color(0xFF8F1F1F),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFF2D3D3),
    onTertiaryContainer = Color(0xFF400D0D),
    background = AppBackground,
    onBackground = Color(0xFF2B1E1B),
    surface = Color(0xFFFFFBF6),
    onSurface = Color(0xFF2B1D19),
    surfaceVariant = Color(0xFFF2E6DA),
    onSurfaceVariant = Color(0xFF6A5549),
    outline = Color(0xFF8C7769),
    outlineVariant = Color(0xFFE5D4C5),
    error = ErrorRed,
    onError = Color.White
)

private val LunarDarkColors = darkColorScheme(
    primary = Color(0xFFE8C48C),
    onPrimary = Color(0xFF38270E),
    primaryContainer = Color(0xFF5A2626),
    onPrimaryContainer = Color(0xFFFFE1D6),
    secondary = Color(0xFFD97777),
    onSecondary = Color(0xFF3C0F12),
    secondaryContainer = Color(0xFF6A1F23),
    onSecondaryContainer = Color(0xFFFFD9D6),
    tertiary = Color(0xFFF0D5AA),
    onTertiary = Color(0xFF3D2A10),
    tertiaryContainer = Color(0xFF5A3E1F),
    onTertiaryContainer = Color(0xFFF8E7C6),
    background = AppBackgroundDark,
    onBackground = Color(0xFFF2E5DA),
    surface = LunarVermilionNight,
    onSurface = Color(0xFFF3E6DC),
    surfaceVariant = Color(0xFF32201F),
    onSurfaceVariant = Color(0xFFD4BBB1),
    outline = Color(0xFFA8887B),
    outlineVariant = Color(0xFF3E2928),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005)
)

/**
 * 当前生效的节日主题。默认是 [SeasonalTheme.NONE]；
 * 由 [CampusPocketTheme] 注入，背景、前景天气层与首页问候卡都从这里读取。
 */
val LocalSeasonalTheme = staticCompositionLocalOf { SeasonalTheme.NONE }

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(12.dp),
    small = RoundedCornerShape(16.dp),
    medium = RoundedCornerShape(20.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(30.dp)
)

@Composable
fun CampusPocketTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    seasonalTheme: SeasonalTheme = SeasonalTheme.NONE,
    content: @Composable () -> Unit
) {
    val colorScheme = when (seasonalTheme) {
        SeasonalTheme.NONE -> if (darkTheme) DarkColors else LightColors
        SeasonalTheme.CHRISTMAS -> if (darkTheme) ChristmasDarkColors else ChristmasLightColors
        SeasonalTheme.LUNAR_NEW_YEAR -> if (darkTheme) LunarDarkColors else LunarLightColors
    }
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as Activity).window
            window.statusBarColor = Color.Transparent.toArgb()
            window.navigationBarColor = Color.Transparent.toArgb()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                window.isStatusBarContrastEnforced = false
                window.isNavigationBarContrastEnforced = false
            }
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !darkTheme
                isAppearanceLightNavigationBars = !darkTheme && Build.VERSION.SDK_INT >= 26
            }
        }
    }
    CompositionLocalProvider(LocalSeasonalTheme provides seasonalTheme) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = CampusTypography,
            shapes = AppShapes,
            content = content
        )
    }
}
