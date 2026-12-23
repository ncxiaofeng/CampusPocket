import 'dart:math' as math;
import 'dart:ui';

import 'package:flutter/material.dart';

import '../../core/calendar_insight.dart';

/// 冻小梨液态玻璃配色与公用视觉组件（支持浅色 / 深色系统主题）。
class GlassColors {
  static const Color primary = Color(0xFF10B981);
  static const Color primaryLight = Color(0xFF34D399);
  static const Color inkLight = Color(0xFF1E293B);
  static const Color mutedLight = Color(0xFF64748B);
  static const Color inkDark = Color(0xFFF1F5F9);
  static const Color mutedDark = Color(0xFF94A3B8);
  static const Color blueGlow = Color(0xFF7DD3FC);
  static const Color purpleGlow = Color(0xFFC4B5FD);
  static const Color danger = Color(0xFFEF4444);
  static const Color warning = Color(0xFFF59E0B);

  // 限时节日主题的克制配色：松绿 / 浆果红 / 香槟金，以及朱砂 / 流金。
  static const Color christmasPine = Color(0xFF1F5C4A);
  static const Color christmasPineNight = Color(0xFF0C1A15);
  static const Color christmasBerry = Color(0xFF9C3344);
  static const Color champagneGold = Color(0xFFA67C3D);
  static const Color champagneGlow = Color(0xFFF2DCAE);
  static const Color lunarVermilion = Color(0xFFB02A2A);
  static const Color lunarVermilionNight = Color(0xFF1A0E11);
  static const Color lunarGold = Color(0xFFB07C37);
  static const Color lunarGoldGlow = Color(0xFFF1D9A8);

  static const List<Color> coursePalette = [
    Color(0xFF3B82F6),
    Color(0xFF10B981),
    Color(0xFFF59E0B),
    Color(0xFFEC4899),
    Color(0xFF8B5CF6),
    Color(0xFF06B6D4),
    Color(0xFFF97316),
    Color(0xFF6366F1),
  ];

  static bool isDark(BuildContext context) =>
      Theme.of(context).brightness == Brightness.dark;

  static Color ink(BuildContext context) =>
      isDark(context) ? inkDark : inkLight;

  static Color muted(BuildContext context) =>
      isDark(context) ? mutedDark : mutedLight;
}

/// 当前生效的节日主题，通过 [ThemeData.extensions] 下发到所有一二级页面。
class SeasonalThemeData extends ThemeExtension<SeasonalThemeData> {
  final SeasonalTheme theme;

  const SeasonalThemeData({this.theme = SeasonalTheme.none});

  bool get isActive => theme != SeasonalTheme.none;

  @override
  SeasonalThemeData copyWith({SeasonalTheme? theme}) =>
      SeasonalThemeData(theme: theme ?? this.theme);

  @override
  SeasonalThemeData lerp(SeasonalThemeData? other, double t) {
    if (other == null) return this;
    return SeasonalThemeData(theme: t < 0.5 ? theme : other.theme);
  }
}

SeasonalTheme seasonalThemeOf(BuildContext context) =>
    Theme.of(context).extension<SeasonalThemeData>()?.theme ??
    SeasonalTheme.none;

ThemeData buildCampusTheme(
  Brightness brightness, {
  SeasonalTheme seasonalTheme = SeasonalTheme.none,
}) {
  final isDark = brightness == Brightness.dark;
  final baseScheme = ColorScheme.fromSeed(
    seedColor: GlassColors.primary,
    brightness: brightness,
  );
  final colorScheme = seasonalTheme == SeasonalTheme.none
      ? baseScheme
      : _seasonalColorScheme(baseScheme, seasonalTheme, isDark);
  return ThemeData(
    useMaterial3: true,
    brightness: brightness,
    colorScheme: colorScheme,
    scaffoldBackgroundColor: Colors.transparent,
    extensions: [SeasonalThemeData(theme: seasonalTheme)],
    appBarTheme: AppBarTheme(
      backgroundColor: Colors.transparent,
      elevation: 0,
      scrolledUnderElevation: 0,
      foregroundColor: isDark ? GlassColors.inkDark : GlassColors.inkLight,
      titleTextStyle: TextStyle(
        fontSize: 19,
        fontWeight: FontWeight.w700,
        color: isDark ? GlassColors.inkDark : GlassColors.inkLight,
      ),
    ),
  );
}

ColorScheme _seasonalColorScheme(
  ColorScheme base,
  SeasonalTheme theme,
  bool isDark,
) {
  if (theme == SeasonalTheme.christmas) {
    if (isDark) {
      return base.copyWith(
        primary: const Color(0xFFA8D5BE),
        onPrimary: const Color(0xFF0A2C22),
        primaryContainer: const Color(0xFF164A3B),
        onPrimaryContainer: const Color(0xFFD6EEE0),
        secondary: const Color(0xFFE8A3A9),
        onSecondary: const Color(0xFF3C0F16),
        secondaryContainer: const Color(0xFF5A1E29),
        onSecondaryContainer: const Color(0xFFFFD9DC),
        tertiary: const Color(0xFFE8C88E),
        onTertiary: const Color(0xFF3D2E13),
        tertiaryContainer: const Color(0xFF5A4524),
        onTertiaryContainer: const Color(0xFFF8E7C6),
        surface: const Color(0xFF0C1A15),
        onSurface: const Color(0xFFDDEAE3),
        surfaceContainerHighest: const Color(0xFF1F332B),
        onSurfaceVariant: const Color(0xFFB4C9BF),
        outline: const Color(0xFF849C91),
        outlineVariant: const Color(0xFF2C4238),
      );
    }
    return base.copyWith(
      primary: GlassColors.christmasPine,
      onPrimary: Colors.white,
      primaryContainer: const Color(0xFFDCEBE3),
      onPrimaryContainer: const Color(0xFF0C2E25),
      secondary: GlassColors.christmasBerry,
      onSecondary: Colors.white,
      secondaryContainer: const Color(0xFFF4DCE0),
      onSecondaryContainer: const Color(0xFF4A1420),
      tertiary: GlassColors.champagneGold,
      onTertiary: Colors.white,
      tertiaryContainer: const Color(0xFFF3E7D2),
      onTertiaryContainer: const Color(0xFF3A2A12),
      surface: const Color(0xFFF7FBF8),
      onSurface: const Color(0xFF18251F),
      surfaceContainerHighest: const Color(0xFFE4EEE8),
      onSurfaceVariant: const Color(0xFF56665D),
      outline: const Color(0xFF73857B),
      outlineVariant: const Color(0xFFD2E0D7),
    );
  }
  if (theme == SeasonalTheme.lunarNewYear) {
    if (isDark) {
      return base.copyWith(
        primary: const Color(0xFFE8C48C),
        onPrimary: const Color(0xFF38270E),
        primaryContainer: const Color(0xFF5A2626),
        onPrimaryContainer: const Color(0xFFFFE1D6),
        secondary: const Color(0xFFD97777),
        onSecondary: const Color(0xFF3C0F12),
        secondaryContainer: const Color(0xFF6A1F23),
        onSecondaryContainer: const Color(0xFFFFD9D6),
        tertiary: const Color(0xFFF0D5AA),
        onTertiary: const Color(0xFF3D2A10),
        tertiaryContainer: const Color(0xFF5A3E1F),
        onTertiaryContainer: const Color(0xFFF8E7C6),
        surface: const Color(0xFF1A0E11),
        onSurface: const Color(0xFFF3E6DC),
        surfaceContainerHighest: const Color(0xFF32201F),
        onSurfaceVariant: const Color(0xFFD4BBB1),
        outline: const Color(0xFFA8887B),
        outlineVariant: const Color(0xFF3E2928),
      );
    }
    return base.copyWith(
      primary: GlassColors.lunarVermilion,
      onPrimary: Colors.white,
      primaryContainer: const Color(0xFFF5DADA),
      onPrimaryContainer: const Color(0xFF471313),
      secondary: GlassColors.lunarGold,
      onSecondary: Colors.white,
      secondaryContainer: const Color(0xFFF4E4C8),
      onSecondaryContainer: const Color(0xFF3F2A0E),
      tertiary: const Color(0xFF8F1F1F),
      onTertiary: Colors.white,
      tertiaryContainer: const Color(0xFFF2D3D3),
      onTertiaryContainer: const Color(0xFF400D0D),
      surface: const Color(0xFFFFFBF6),
      onSurface: const Color(0xFF2B1D19),
      surfaceContainerHighest: const Color(0xFFF2E6DA),
      onSurfaceVariant: const Color(0xFF6A5549),
      outline: const Color(0xFF8C7769),
      outlineVariant: const Color(0xFFE5D4C5),
    );
  }
  return base;
}

/// 动态实景天气 + 流体光斑渐变背景（支持深浅色与小/中/大雨雪分级）。
class CampusBackdrop extends StatefulWidget {
  final Widget child;
  final int? weatherCode;

  const CampusBackdrop({super.key, required this.child, this.weatherCode});

  @override
  State<CampusBackdrop> createState() => _CampusBackdropState();
}

class _CampusBackdropState extends State<CampusBackdrop>
    with SingleTickerProviderStateMixin {
  late final AnimationController _controller;
  SeasonalTheme _seasonalTheme = SeasonalTheme.none;

  @override
  void initState() {
    super.initState();
    _controller = AnimationController(
      vsync: this,
      duration: const Duration(seconds: 12),
    );
    _syncAnimation();
  }

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    final next = seasonalThemeOf(context);
    if (next != _seasonalTheme) {
      _seasonalTheme = next;
      _syncAnimation();
    }
  }

  @override
  void didUpdateWidget(covariant CampusBackdrop oldWidget) {
    super.didUpdateWidget(oldWidget);
    _syncAnimation();
  }

  void _syncAnimation() {
    final shouldAnimate =
        widget.weatherCode != null || _seasonalTheme != SeasonalTheme.none;
    if (shouldAnimate && !_controller.isAnimating) {
      _controller.repeat();
    } else if (!shouldAnimate && _controller.isAnimating) {
      _controller.stop();
    }
  }

  @override
  void dispose() {
    _controller.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final isDark = GlassColors.isDark(context);
    final code = widget.weatherCode;
    final seasonal = _seasonalTheme;
    final baseColors = _skyColorsForCode(code, isDark);
    final colors = seasonal == SeasonalTheme.none
        ? baseColors
        : _seasonalSkyColors(baseColors, code, seasonal, isDark);
    final glows = _glowColors(seasonal, isDark);

    return AnimatedContainer(
      duration: const Duration(milliseconds: 800),
      decoration: BoxDecoration(
        gradient: LinearGradient(
          begin: Alignment.topLeft,
          end: Alignment.bottomRight,
          colors: colors,
        ),
      ),
      child: Stack(
        children: [
          Positioned(
            top: -90,
            right: -70,
            child: _GlowCircle(size: 280, color: glows[0]),
          ),
          Positioned(
            bottom: 160,
            left: -110,
            child: _GlowCircle(size: 320, color: glows[1]),
          ),
          Positioned(
            top: 300,
            right: -40,
            child: _GlowCircle(size: 220, color: glows[2]),
          ),
          if (code != null)
            Positioned.fill(
              child: IgnorePointer(
                child: AnimatedBuilder(
                  animation: _controller,
                  builder: (_, __) => CustomPaint(
                    painter: _WeatherAtmospherePainter(
                      progress: _controller.value,
                      weatherCode: code,
                      isDark: isDark,
                      isNight:
                          DateTime.now().hour < 6 || DateTime.now().hour > 18,
                    ),
                  ),
                ),
              ),
            ),
          // 节日的暖金微光 / 柔雪与流金只叠在底层天气之上、所有文字与卡片之下，
          // 不拦截触摸，也不会盖住任何内容；全部是柔光与微粒，不画任何线条。
          if (seasonal != SeasonalTheme.none)
            Positioned.fill(
              child: IgnorePointer(
                child: AnimatedBuilder(
                  animation: _controller,
                  builder: (_, __) => CustomPaint(
                    painter: _SeasonalAtmospherePainter(
                      progress: _controller.value,
                      theme: seasonal,
                      isDark: isDark,
                    ),
                  ),
                ),
              ),
            ),
          widget.child,
        ],
      ),
    );
  }

  static List<Color> _glowColors(SeasonalTheme theme, bool isDark) {
    switch (theme) {
      case SeasonalTheme.christmas:
        return isDark
            ? const [
                Color(0x4DF2DCAE),
                Color(0x3D1F5C4A),
                Color(0x339C3344),
              ]
            : const [
                Color(0x44F2DCAE),
                Color(0x331F5C4A),
                Color(0x229C3344),
              ];
      case SeasonalTheme.lunarNewYear:
        return isDark
            ? const [
                Color(0x4DF1D9A8),
                Color(0x4DB02A2A),
                Color(0x30B07C37),
              ]
            : const [
                Color(0x44F1D9A8),
                Color(0x33B02A2A),
                Color(0x2EB07C37),
              ];
      case SeasonalTheme.none:
        return isDark
            ? const [
                Color(0x3310B981),
                Color(0x338B5CF6),
                Color(0x2A38BDF8),
              ]
            : const [
                Color(0x5534D399),
                Color(0x55C4B5FD),
                Color(0x447DD3FC),
              ];
    }
  }

  static List<Color> _seasonalBaseColors(SeasonalTheme theme, bool isDark) {
    switch (theme) {
      case SeasonalTheme.christmas:
        return isDark
            ? const [Color(0xFF081511), Color(0xFF0D221A), Color(0xFF1A2A20)]
            : const [Color(0xFFF5F9F5), Color(0xFFEDF4EF), Color(0xFFF8F2EA)];
      case SeasonalTheme.lunarNewYear:
        return isDark
            ? const [Color(0xFF1A0D10), Color(0xFF241216), Color(0xFF2C1815)]
            : const [Color(0xFFFFF9F3), Color(0xFFFCF0E6), Color(0xFFF8E5DB)];
      case SeasonalTheme.none:
        return const [];
    }
  }

  static List<Color> _seasonalSkyColors(
    List<Color> weatherColors,
    int? weatherCode,
    SeasonalTheme theme,
    bool isDark,
  ) {
    final base = _seasonalBaseColors(theme, isDark);
    if (base.isEmpty) return weatherColors;
    if (weatherCode == null) return base;
    final blend = isDark ? 0.52 : 0.44;
    return [
      for (var i = 0; i < 3; i++)
        Color.lerp(weatherColors[i], base[i], blend) ?? weatherColors[i],
    ];
  }

  static List<Color> _skyColorsForCode(int? code, bool isDark) {
    if (code == null) {
      return isDark
          ? const [Color(0xFF0B1320), Color(0xFF131426), Color(0xFF0C1821)]
          : const [Color(0xFFEAF7FF), Color(0xFFF4EEFF), Color(0xFFE8F4FF)];
    }
    if (code == 0 || code == 1) {
      return isDark
          ? const [Color(0xFF0F2233), Color(0xFF152938), Color(0xFF131E2A)]
          : const [Color(0xFFD8F1FF), Color(0xFFECF8FF), Color(0xFFF6F5EC)];
    }
    if (code >= 51 && code <= 67 || (code >= 80 && code <= 82)) {
      return isDark
          ? const [Color(0xFF0E1B2A), Color(0xFF132436), Color(0xFF141F2E)]
          : const [Color(0xFFCCE0F2), Color(0xFFDFEBF6), Color(0xFFEAF0F8)];
    }
    if (code >= 95) {
      return isDark
          ? const [Color(0xFF111526), Color(0xFF181E34), Color(0xFF15192B)]
          : const [Color(0xFFC8D6EC), Color(0xFFDCE3F3), Color(0xFFE9EAF7)];
    }
    if ((code >= 71 && code <= 77) || code == 85 || code == 86) {
      return isDark
          ? const [Color(0xFF132232), Color(0xFF1A2C3E), Color(0xFF162432)]
          : const [Color(0xFFDCEEFF), Color(0xFFEDF6FF), Color(0xFFF6FAFF)];
    }
    return isDark
        ? const [Color(0xFF141E28), Color(0xFF1A2530), Color(0xFF17202A)]
        : const [Color(0xFFD9E6F2), Color(0xFFE8EFF6), Color(0xFFF1F4F8)];
  }
}

class _WeatherAtmospherePainter extends CustomPainter {
  final double progress;
  final int weatherCode;
  final bool isDark;
  final bool isNight;

  const _WeatherAtmospherePainter({
    required this.progress,
    required this.weatherCode,
    required this.isDark,
    required this.isNight,
  });

  @override
  void paint(Canvas canvas, Size size) {
    final t = progress * 12.0;
    final isRain =
        (weatherCode >= 51 && weatherCode <= 67) ||
        (weatherCode >= 80 && weatherCode <= 82) ||
        weatherCode >= 95;
    final isSnow =
        (weatherCode >= 71 && weatherCode <= 77) ||
        weatherCode == 85 ||
        weatherCode == 86;

    if (isRain) {
      final heavy =
          weatherCode == 65 ||
          weatherCode == 66 ||
          weatherCode == 67 ||
          weatherCode == 82 ||
          weatherCode >= 95;
      final light =
          weatherCode == 51 ||
          weatherCode == 53 ||
          weatherCode == 56 ||
          weatherCode == 61 ||
          weatherCode == 80;
      final count = heavy ? 46 : (light ? 16 : 28);
      final speed = heavy ? 1.45 : (light ? 0.72 : 1.05);
      final slant = heavy ? 0.25 : (light ? 0.12 : 0.18);
      final paint = Paint()
        ..strokeCap = StrokeCap.round
        ..style = PaintingStyle.stroke;
      final baseCol = isDark
          ? const Color(0xFFBEE3FF)
          : const Color(0xFF4F8CC9);
      for (int i = 0; i < count; i++) {
        final h1 = _frac(math.sin(i * 12.9898 + 1.23) * 43758.5453);
        final h2 = _frac(math.sin(i * 78.233 + 4.56) * 24634.6345);
        final depth =
            0.35 + 0.65 * _frac(math.sin(i * 39.425 + 7.89) * 19532.1);
        final yProg = (h2 + t * (0.45 + 0.85 * depth) * speed) % 1.18 - 0.10;
        final xPos = ((h1 + yProg * slant * 0.8) % 1.12 - 0.06) * size.width;
        final yPos = yProg * size.height;
        final len =
            (16.0 + 22.0 * depth) * (heavy ? 1.25 : (light ? 0.80 : 1.0));
        paint
          ..color = baseCol.withValues(
            alpha: (isDark ? 0.24 : 0.22) * (0.5 + 0.5 * depth),
          )
          ..strokeWidth = (0.75 + 0.85 * depth) * (heavy ? 1.2 : 0.9);
        canvas.drawLine(
          Offset(xPos, yPos),
          Offset(xPos + len * slant, yPos + len),
          paint,
        );
      }
    } else if (isSnow) {
      final heavy = weatherCode == 75 || weatherCode == 77 || weatherCode == 86;
      final light = weatherCode == 71 || weatherCode == 85;
      final count = heavy ? 42 : (light ? 16 : 28);
      final paint = Paint()..style = PaintingStyle.fill;
      final baseCol = isDark ? const Color(0xFFEAF6FF) : Colors.white;
      for (int i = 0; i < count; i++) {
        final h1 = _frac(math.sin(i * 12.9898 + 1.23) * 43758.5453);
        final h2 = _frac(math.sin(i * 78.233 + 4.56) * 24634.6345);
        final depth =
            0.35 + 0.65 * _frac(math.sin(i * 39.425 + 7.89) * 19532.1);
        final yProg = (h2 + t * (0.08 + 0.08 * depth)) % 1.12 - 0.06;
        final sway = math.sin(t * 0.9 + h1 * 6.28) * size.width * 0.03;
        paint.color = baseCol.withValues(
          alpha: (isDark ? 0.50 : 0.72) * (0.45 + 0.55 * depth),
        );
        canvas.drawCircle(
          Offset(h1 * size.width + sway, yProg * size.height),
          1.5 + 2.4 * depth,
          paint,
        );
      }
    } else if ((weatherCode == 0 || weatherCode == 1) && isNight) {
      final paint = Paint()..style = PaintingStyle.fill;
      final baseCol = isDark
          ? const Color(0xFFEAF4FF)
          : const Color(0xFF5A7FB8);
      for (int i = 0; i < 22; i++) {
        final h1 = _frac(math.sin(i * 12.9898 + 1.23) * 43758.5453);
        final h2 = _frac(math.sin(i * 78.233 + 4.56) * 24634.6345);
        final twinkle = 0.3 + 0.7 * (0.5 + 0.5 * math.sin(t * 1.4 + i * 1.7));
        paint.color = baseCol.withValues(
          alpha: (isDark ? 0.55 : 0.28) * twinkle,
        );
        canvas.drawCircle(
          Offset(h1 * size.width, h2 * size.height * 0.48),
          1.4 + (i % 3) * 0.45,
          paint,
        );
      }
    }
  }

  static double _frac(double v) => v - v.floorToDouble();

  @override
  bool shouldRepaint(covariant _WeatherAtmospherePainter oldDelegate) {
    return oldDelegate.progress != progress ||
        oldDelegate.weatherCode != weatherCode ||
        oldDelegate.isDark != isDark ||
        oldDelegate.isNight != isNight;
  }
}

class _SeasonalAtmospherePainter extends CustomPainter {
  final double progress;
  final SeasonalTheme theme;
  final bool isDark;

  const _SeasonalAtmospherePainter({
    required this.progress,
    required this.theme,
    required this.isDark,
  });

  @override
  void paint(Canvas canvas, Size size) {
    if (theme == SeasonalTheme.none) return;
    final t = progress * 12.0;
    if (theme == SeasonalTheme.christmas) {
      _glow(
        canvas,
        Offset(size.width * 0.16, size.height * 0.08),
        size.width * 0.86,
        GlassColors.champagneGlow,
        isDark ? 0.20 : 0.12,
      );
      _glow(
        canvas,
        Offset(size.width * 0.90, size.height * 0.58),
        size.width * 0.82,
        GlassColors.christmasPine,
        isDark ? 0.18 : 0.09,
      );
      _glow(
        canvas,
        Offset(size.width * 0.62, size.height * 0.30),
        size.width * 0.42,
        GlassColors.christmasBerry,
        isDark ? 0.08 : 0.05,
      );
      // 轻柔小雪：只画极小的柔焦雪粒，不画线、不挡文字。
      final paint = Paint()..style = PaintingStyle.fill;
      final snowColor = isDark ? const Color(0xFFF4ECDD) : Colors.white;
      for (var i = 0; i < 32; i++) {
        final h1 = _frac(math.sin(i * 12.9898 + 1.23) * 43758.5453);
        final h2 = _frac(math.sin(i * 78.233 + 4.56) * 24634.6345);
        final depth = 0.35 + 0.65 * _frac(math.sin(i * 39.425 + 7.89) * 19532.1);
        final yProg = (h2 + t * (0.008 + 0.012 * depth)) % 1.12 - 0.06;
        final sway = math.sin(t * 0.55 + h1 * 6.28) * size.width * 0.022;
        paint.color = snowColor.withValues(
          alpha: (isDark ? 0.23 : 0.18) * (0.40 + 0.60 * depth),
        );
        canvas.drawCircle(
          Offset(h1 * size.width + sway, yProg * size.height),
          0.8 + 1.4 * depth,
          paint,
        );
      }
      return;
    }

    _glow(
      canvas,
      Offset(size.width * 0.18, size.height * 0.10),
      size.width * 0.82,
      GlassColors.lunarVermilion,
      isDark ? 0.14 : 0.08,
    );
    _glow(
      canvas,
      Offset(size.width * 0.84, size.height * 0.44),
      size.width * 0.70,
      GlassColors.lunarGoldGlow,
      isDark ? 0.18 : 0.13,
    );
    _glow(
      canvas,
      Offset(size.width * 0.56, size.height * 0.88),
      size.width * 0.80,
      GlassColors.lunarVermilion,
      isDark ? 0.10 : 0.06,
    );
    // 流金微粒：缓慢上浮的细金尘，数量与透明度都刻意压得很轻。
    final paint = Paint()..style = PaintingStyle.fill;
    final dustColor = isDark
        ? const Color(0xFFF1D9A8)
        : const Color(0xFFD9B36D);
    for (var i = 0; i < 24; i++) {
      final h1 = _frac(math.sin(i * 21.137 + 2.7) * 15731.743);
      final h2 = _frac(math.sin(i * 63.991 + 5.1) * 29371.117);
      final depth = 0.35 + 0.65 * _frac(math.sin(i * 17.351 + 1.4) * 8137.77);
      final yProg = (h2 - t * (0.010 + 0.015 * depth)) % 1.12;
      final sway = math.sin(t * 0.45 + h1 * 6.28) * size.width * 0.018;
      paint.color = dustColor.withValues(
        alpha: (isDark ? 0.28 : 0.22) * (0.40 + 0.60 * depth),
      );
      canvas.drawCircle(
        Offset(h1 * size.width + sway, yProg * size.height),
        0.7 + 1.0 * depth,
        paint,
      );
    }
  }

  void _glow(
    Canvas canvas,
    Offset center,
    double radius,
    Color color,
    double alpha,
  ) {
    final paint = Paint()
      ..shader = RadialGradient(
        colors: [
          color.withValues(alpha: alpha),
          color.withValues(alpha: 0),
        ],
        stops: const [0, 0.78],
        radius: 0.78,
      ).createShader(Rect.fromCircle(center: center, radius: radius));
    canvas.drawCircle(center, radius, paint);
  }

  static double _frac(double v) => v - v.floorToDouble();

  @override
  bool shouldRepaint(covariant _SeasonalAtmospherePainter oldDelegate) {
    return oldDelegate.progress != progress ||
        oldDelegate.theme != theme ||
        oldDelegate.isDark != isDark;
  }
}

class _GlowCircle extends StatelessWidget {
  final double size;
  final Color color;

  const _GlowCircle({required this.size, required this.color});

  @override
  Widget build(BuildContext context) {
    return IgnorePointer(
      child: Container(
        width: size,
        height: size,
        decoration: BoxDecoration(
          shape: BoxShape.circle,
          gradient: RadialGradient(
            colors: [color, color.withValues(alpha: 0)],
            stops: const [0, 0.72],
            radius: 0.72,
          ),
        ),
      ),
    );
  }
}

/// 液态玻璃卡片：更强高斯模糊 + 顶部镜面高光 + 青紫色散折射描边 +
/// 自适应深浅色通透底色，与 Android v0.7.5 液态玻璃风格对齐。
class GlassCard extends StatelessWidget {
  final Widget child;
  final EdgeInsetsGeometry padding;
  final double radius;
  final VoidCallback? onTap;

  const GlassCard({
    super.key,
    required this.child,
    this.padding = const EdgeInsets.all(16),
    this.radius = 24,
    this.onTap,
  });

  @override
  Widget build(BuildContext context) {
    final isDark = GlassColors.isDark(context);
    final borderRadius = BorderRadius.circular(radius);

    return Container(
      decoration: BoxDecoration(
        borderRadius: borderRadius,
        // 外缘镜面折射描边：左上高光 → 青绿 → 紫罗兰色散。
        gradient: LinearGradient(
          begin: Alignment.topLeft,
          end: Alignment.bottomRight,
          colors: isDark
              ? [
                  Colors.white.withValues(alpha: 0.34),
                  GlassColors.blueGlow.withValues(alpha: 0.20),
                  GlassColors.purpleGlow.withValues(alpha: 0.14),
                  Colors.white.withValues(alpha: 0.20),
                ]
              : [
                  Colors.white.withValues(alpha: 0.96),
                  GlassColors.blueGlow.withValues(alpha: 0.28),
                  GlassColors.purpleGlow.withValues(alpha: 0.22),
                  Colors.white.withValues(alpha: 0.72),
                ],
        ),
        boxShadow: [
          BoxShadow(
            color: (isDark ? Colors.black : GlassColors.blueGlow).withValues(
              alpha: isDark ? 0.30 : 0.18,
            ),
            blurRadius: 28,
            spreadRadius: -8,
            offset: const Offset(0, 12),
          ),
          BoxShadow(
            color: (isDark ? Colors.black : GlassColors.purpleGlow).withValues(
              alpha: isDark ? 0.18 : 0.12,
            ),
            blurRadius: 18,
            spreadRadius: -10,
            offset: const Offset(0, 4),
          ),
        ],
      ),
      child: Padding(
        padding: const EdgeInsets.all(1.1),
        child: DecoratedBox(
          decoration: BoxDecoration(borderRadius: borderRadius),
          child: ClipRRect(
            borderRadius: borderRadius,
            child: BackdropFilter(
              // 提升高斯模糊，让背景天气光斑更柔和地透出。
              filter: ImageFilter.blur(sigmaX: 28, sigmaY: 28),
              child: Container(
                decoration: BoxDecoration(
                  borderRadius: borderRadius,
                  gradient: LinearGradient(
                    begin: Alignment.topLeft,
                    end: Alignment.bottomRight,
                    colors: isDark
                        ? [
                            const Color(0xFF21373C).withValues(alpha: 0.46),
                            const Color(0xFF132227).withValues(alpha: 0.30),
                            const Color(0xFF192B33).withValues(alpha: 0.38),
                          ]
                        : [
                            Colors.white.withValues(alpha: 0.42),
                            const Color(0xFFF3FAFF).withValues(alpha: 0.24),
                            Colors.white.withValues(alpha: 0.34),
                          ],
                  ),
                ),
                child: Stack(
                  children: [
                    // 顶部弧形镜面漫反射高光（不拦截手势）。
                    Positioned.fill(
                      child: IgnorePointer(
                        child: DecoratedBox(
                          decoration: BoxDecoration(
                            borderRadius: borderRadius,
                            gradient: LinearGradient(
                              begin: Alignment.topCenter,
                              end: Alignment.center,
                              colors: isDark
                                  ? [
                                      Colors.white.withValues(alpha: 0.10),
                                      Colors.transparent,
                                    ]
                                  : [
                                      Colors.white.withValues(alpha: 0.30),
                                      Colors.transparent,
                                    ],
                            ),
                          ),
                        ),
                      ),
                    ),
                    Material(
                      color: Colors.transparent,
                      child: InkWell(
                        onTap: onTap,
                        borderRadius: borderRadius,
                        child: Padding(padding: padding, child: child),
                      ),
                    ),
                  ],
                ),
              ),
            ),
          ),
        ),
      ),
    );
  }
}

class NavTabItem {
  final String label;
  final IconData icon;
  final IconData activeIcon;

  const NavTabItem(this.label, this.icon, this.activeIcon);
}

/// 液态玻璃 3D 物理折射透镜的程序缓存与降级开关。
///
/// 与 Android `LiquidGlassBottomBar.kt` 的 `LIQUID_GLASS_LENS_AGSL` 同源光学模型：
/// 解析 SDF 圆角矩形 + 四分之一圆弧凸面法线 → 斯涅尔定律三通道 RGB 色散
/// → Schlick 菲涅耳轮廓反射 → Blinn-Phong 镜面高光。
///
/// 降级策略（绝不崩溃）：
/// - 程序未加载完成 / 加载失败（旧版 Flutter、Skia 后端、资源缺失、编译期不识别）：
///   回退到既有的 `ImageFilter.blur(sigmaX: 22, sigmaY: 22)`；
/// - 运行时不支持 `ImageFilter.shader`：同样回退；
/// - 所有着色器构造都包在 `try-catch` 内，任何异常都只影响视觉，不影响功能。
class LiquidGlassLens {
  LiquidGlassLens._();

  /// 与 `pubspec.yaml` 里 `flutter: shaders:` 声明保持一致的资源路径。
  static const String assetPath = 'shaders/liquid_glass_lens.frag';

  /// 凸面弧带宽度（逻辑像素，对应 Android 的 `15.dp`）。
  static const double bevelWidth = 15.0;

  /// 玻璃厚度（逻辑像素，对应 Android 的 `18.dp`）。
  static const double thickness = 18.0;

  /// 前置轻模糊 sigma（对应 Android 的 `6.dp` 模糊）。
  static const double preBlurSigma = 8.0;

  /// 降级时使用的原有模糊 sigma，保持与升级前完全一致的观感。
  static const double fallbackBlurSigma = 22.0;

  static FragmentProgram? _program;
  static Future<void>? _loading;
  static bool _failed = false;

  /// 缓存世代：加载成功或永久失败时 +1，供上层缓存失效（程序是异步就绪的）。
  static int _generation = 0;
  static int get generation => _generation;

  /// 程序是否已经可用（同步读取，供 build 阶段判定；不做任何 await）。
  static bool get isReady => _program != null;

  /// 预加载 GLSL 程序。重复调用安全，失败只记录一次并永久回退。
  static Future<void> warmUp() {
    if (_program != null || _failed) return Future<void>.value();
    return _loading ??= _load();
  }

  static Future<void> _load() async {
    try {
      _program = await FragmentProgram.fromAsset(assetPath);
    } catch (_) {
      // 旧版 Flutter / Skia 后端 / 资源未打包：永久回退到纯模糊，不重试、不崩溃。
      _failed = true;
      _program = null;
    } finally {
      _generation++;
    }
  }

  /// 构造单座玻璃岛的背景滤镜。
  ///
  /// [sizePx] / [radiusPx] 必须是设备像素（FragCoord 坐标系），
  /// [dpr] 用于把 dp 常量换算成设备像素。
  /// 返回 `null` 表示应当降级到纯模糊。
  static ImageFilter? buildFilter({
    required Size sizePx,
    required double radiusPx,
    required double dpr,
    required bool isDark,
  }) {
    final program = _program;
    if (program == null) return null;
    if (sizePx.width <= 0 || sizePx.height <= 0) return null;
    final scale = dpr <= 0 ? 1.0 : dpr;
    try {
      final shader = program.fragmentShader();
      // uniform 顺序必须与 .frag 声明完全一致：
      // uSize(2) → uCornerRadius(1) → uBevelWidth(1) → uThickness(1)
      // → uTilt(2) → uDark(1)。采样器 uTexture 在 `ImageFilter.shader` 管线中
      // 由背景截图隐式提供，不参与 float uniform 索引。
      shader.setFloat(0, sizePx.width);
      shader.setFloat(1, sizePx.height);
      shader.setFloat(
        2,
        radiusPx.clamp(0.0, sizePx.shortestSide / 2).toDouble(),
      );
      shader.setFloat(3, bevelWidth * scale);
      shader.setFloat(4, thickness * scale);
      // 无传感器数据时固定为平滑的 (0, 0)，高光回到固定光源。
      shader.setFloat(5, 0.0);
      shader.setFloat(6, 0.0);
      shader.setFloat(7, isDark ? 1.0 : 0.0);

      return ImageFilter.compose(
        outer: ImageFilter.shader(shader),
        inner: ImageFilter.blur(sigmaX: preBlurSigma, sigmaY: preBlurSigma),
      );
    } catch (_) {
      // 任何构造期异常（含运行时不支持 ImageFilter.shader）都回退，绝不上抛。
      return null;
    }
  }

  /// 降级滤镜：与升级前的 `BackdropFilter` 观感完全一致。
  static ImageFilter fallbackFilter() =>
      ImageFilter.blur(sigmaX: fallbackBlurSigma, sigmaY: fallbackBlurSigma);
}

/// 单座玻璃岛的背景滤镜层：优先 3D 折射，任何情况下都能安全降级。
///
/// - 在布局阶段拿到精确的设备像素尺寸后才构造 `FragmentShader`，
///   避免 `uSize = 0` 让 GLSL 端除零；
/// - 已按 `(尺寸, 圆角, 深浅色)` 缓存滤镜实例，稳态下 0 次重复分配。
class _LiquidGlassBackdrop extends StatefulWidget {
  final bool isDark;
  final double radius;
  final Widget child;

  const _LiquidGlassBackdrop({
    required this.isDark,
    required this.radius,
    required this.child,
  });

  @override
  State<_LiquidGlassBackdrop> createState() => _LiquidGlassBackdropState();
}

class _LiquidGlassBackdropState extends State<_LiquidGlassBackdrop> {
  ImageFilter? _cached;
  double _cachedW = -1;
  double _cachedH = -1;
  double _cachedRadius = -1;
  bool? _cachedDark;

  /// 缓存世代：程序异步就绪（或永久失败）后必须让缓存失效，
  /// 否则首帧构造的降级滤镜会被尺寸相同的缓存键永久复用。
  int _cachedGeneration = -1;

  @override
  void initState() {
    super.initState();
    // 预加载完成后重建一次，让折射无缝接管（加载失败则永久停在模糊降级）。
    if (!LiquidGlassLens.isReady) {
      LiquidGlassLens.warmUp().then((_) {
        if (mounted) setState(() {});
      });
    }
  }

  @override
  Widget build(BuildContext context) {
    final dpr = MediaQuery.devicePixelRatioOf(context);
    return LayoutBuilder(
      builder: (context, constraints) {
        // 无界约束下拿不到真实尺寸：直接降级，避免把 uSize = 0 传给 GLSL。
        if (!constraints.hasBoundedWidth || !constraints.hasBoundedHeight) {
          return BackdropFilter(
            filter: LiquidGlassLens.fallbackFilter(),
            child: widget.child,
          );
        }
        final sizePx = Size(
          constraints.maxWidth * dpr,
          constraints.maxHeight * dpr,
        );
        final radiusPx = widget.radius * dpr;
        final generation = LiquidGlassLens.generation;
        if (_cached == null ||
            _cachedW != sizePx.width ||
            _cachedH != sizePx.height ||
            _cachedRadius != radiusPx ||
            _cachedDark != widget.isDark ||
            _cachedGeneration != generation) {
          _cachedW = sizePx.width;
          _cachedH = sizePx.height;
          _cachedRadius = radiusPx;
          _cachedDark = widget.isDark;
          _cachedGeneration = generation;
          _cached = LiquidGlassLens.buildFilter(
                sizePx: sizePx,
                radiusPx: radiusPx,
                dpr: dpr,
                isDark: widget.isDark,
              ) ??
              LiquidGlassLens.fallbackFilter();
        }
        return BackdropFilter(filter: _cached!, child: widget.child);
      },
    );
  }
}

/// 分离式双玻璃岛底栏（左侧 4 Tab 液态玻璃主胶囊 + 右侧独立圆形玻璃 `+` 岛）。
///
/// 光学层级（自下而上）：
/// 1. 同源 [BackdropFilter]：优先 3D 物理折射（`shaders/liquid_glass_lens.frag`
///    解析 SDF + 斯涅尔 RGB 色散 + 菲涅耳 + Blinn-Phong），
///    环境不支持时无缝降级为原有的 `sigma 22` 真背景模糊（详见 [LiquidGlassLens]）；
/// 2. 极薄渐变着色（浅色 `White 0.24 → 0.14`，深色 `#101820 0.34 → 0.22`）；
/// 3. 0.85px 锐利菲涅耳描边（画在模糊层之外，不被模糊）；
/// 4. 选中项内置 [AnimatedPositioned] 液态透镜滑块。
///
/// 构造函数参数（`items` / `currentIndex` / `onTabSelected` / `onAddPressed`）
/// 与静态常量 [barHeight] / [contentBottomInset] 保持向后兼容。
class LiquidGlassBottomBar extends StatelessWidget {
  final List<NavTabItem> items;
  final int currentIndex;
  final ValueChanged<int> onTabSelected;
  final VoidCallback onAddPressed;

  const LiquidGlassBottomBar({
    super.key,
    required this.items,
    required this.currentIndex,
    required this.onTabSelected,
    required this.onAddPressed,
  });

  /// 玻璃岛高度（左侧主胶囊与右侧圆球同高语境下取主胶囊高度）。
  static const double barHeight = 60;

  /// 页面滚动内容需要预留的底部空间。
  static const double contentBottomInset = 96;

  /// 右侧独立圆形 `+` 岛直径。
  static const double addIslandSize = 58;

  /// 两座玻璃岛之间的间距。
  static const double islandGap = 10;

  /// 主胶囊圆角（= barHeight / 2，标准液态玻璃胶囊）。
  static const double barRadius = barHeight / 2;

  /// 菲涅耳描边宽度。
  static const double fresnelWidth = 0.85;

  @override
  Widget build(BuildContext context) {
    final isDark = GlassColors.isDark(context);
    final radius = BorderRadius.circular(barRadius);

    return SafeArea(
      top: false,
      child: Padding(
        padding: const EdgeInsets.fromLTRB(16, 0, 16, 10),
        child: SizedBox(
          height: barHeight,
          child: Row(
            children: [
              // ===== 左侧：4 Tab 液态玻璃主胶囊 =====
              Expanded(
                child: _GlassIsland(
                  radius: radius,
                  isDark: isDark,
                  child: Padding(
                    padding: const EdgeInsets.symmetric(horizontal: 6),
                    child: LayoutBuilder(
                      builder: (context, constraints) {
                        final slotWidth =
                            constraints.maxWidth / math.max(items.length, 1);
                        return Stack(
                          children: [
                            // 内置液态透镜滑块：随选中项用 AnimatedPositioned 平移。
                            AnimatedPositioned(
                              duration: const Duration(milliseconds: 320),
                              curve: Curves.easeOutCubic,
                              left: slotWidth * currentIndex,
                              top: 0,
                              width: slotWidth,
                              height: barHeight,
                              child: _NavLensIndicator(isDark: isDark),
                            ),
                            Row(
                              children: [
                                for (var i = 0; i < items.length; i++)
                                  SizedBox(
                                    width: slotWidth,
                                    height: barHeight,
                                    child: _NavTabButton(
                                      item: items[i],
                                      selected: currentIndex == i,
                                      onTap: () => onTabSelected(i),
                                    ),
                                  ),
                              ],
                            ),
                          ],
                        );
                      },
                    ),
                  ),
                ),
              ),
              const SizedBox(width: islandGap),
              // ===== 右侧：独立圆形液态玻璃 `+` 岛 =====
              _GlassAddIsland(isDark: isDark, onTap: onAddPressed),
            ],
          ),
        ),
      ),
    );
  }
}

/// 单座液态玻璃岛：真背景模糊 + 极薄着色 + 锐利菲涅耳描边 + 柔和环境阴影。
class _GlassIsland extends StatelessWidget {
  final BorderRadius radius;
  final bool isDark;
  final Widget child;

  const _GlassIsland({
    required this.radius,
    required this.isDark,
    required this.child,
  });

  @override
  Widget build(BuildContext context) {
    return Container(
      decoration: BoxDecoration(
        borderRadius: radius,
        // 柔和环境阴影（低 alpha），放弃厚重彩色投影。
        boxShadow: [
          BoxShadow(
            color: Colors.black.withValues(alpha: isDark ? 0.12 : 0.10),
            blurRadius: 18,
            spreadRadius: -6,
            offset: const Offset(0, 8),
          ),
        ],
      ),
      child: ClipRRect(
        borderRadius: radius,
        // 3D 物理折射优先；不支持时内部自动降级为 sigma 22 的纯模糊。
        child: _LiquidGlassBackdrop(
          isDark: isDark,
          radius: radius.topLeft.x,
          child: Stack(
            children: [
              // 极薄光学着色：只做轻微调色，让真实采样透出来。
              Positioned.fill(
                child: DecoratedBox(
                  decoration: BoxDecoration(
                    borderRadius: radius,
                    gradient: LinearGradient(
                      begin: Alignment.topCenter,
                      end: Alignment.bottomCenter,
                      colors: isDark
                          ? [
                              const Color(0xFF101820).withValues(alpha: 0.34),
                              const Color(0xFF101820).withValues(alpha: 0.22),
                            ]
                          : [
                              Colors.white.withValues(alpha: 0.24),
                              Colors.white.withValues(alpha: 0.14),
                            ],
                    ),
                  ),
                ),
              ),
              // 0.85px 锐利菲涅耳描边：叠在着色层之上，不被模糊。
              Positioned.fill(
                child: DecoratedBox(
                  decoration: BoxDecoration(
                    borderRadius: radius,
                    border: Border.all(
                      color: isDark
                          ? Colors.white.withValues(alpha: 0.26)
                          : Colors.white.withValues(alpha: 0.78),
                      width: LiquidGlassBottomBar.fresnelWidth,
                    ),
                  ),
                ),
              ),
              child,
            ],
          ),
        ),
      ),
    );
  }
}

/// 选中项内置的液态玻璃透镜滑块（顶部镜面高光 + 青紫色散描边）。
class _NavLensIndicator extends StatelessWidget {
  final bool isDark;

  const _NavLensIndicator({required this.isDark});

  @override
  Widget build(BuildContext context) {
    final radius = BorderRadius.circular(LiquidGlassBottomBar.barRadius - 8);
    return Padding(
      padding: const EdgeInsets.symmetric(horizontal: 4, vertical: 7),
      child: DecoratedBox(
        decoration: BoxDecoration(
          borderRadius: radius,
          gradient: LinearGradient(
            begin: Alignment.topCenter,
            end: Alignment.bottomCenter,
            colors: isDark
                ? [
                    Colors.white.withValues(alpha: 0.16),
                    const Color(0xFF7BE8D2).withValues(alpha: 0.10),
                    Colors.white.withValues(alpha: 0.06),
                  ]
                : [
                    Colors.white.withValues(alpha: 0.74),
                    const Color(0xFFE6FAFF).withValues(alpha: 0.46),
                    Colors.white.withValues(alpha: 0.54),
                  ],
          ),
          border: Border.all(
            color: isDark
                ? Colors.white.withValues(alpha: 0.24)
                : Colors.white.withValues(alpha: 0.88),
            width: 1,
          ),
        ),
      ),
    );
  }
}

class _NavTabButton extends StatelessWidget {
  final NavTabItem item;
  final bool selected;
  final VoidCallback onTap;

  const _NavTabButton({
    required this.item,
    required this.selected,
    required this.onTap,
  });

  @override
  Widget build(BuildContext context) {
    final color = selected
        ? Theme.of(context).colorScheme.primary
        : GlassColors.muted(context);
    return InkWell(
      onTap: onTap,
      borderRadius: BorderRadius.circular(22),
      child: Column(
        mainAxisAlignment: MainAxisAlignment.center,
        children: [
          Icon(selected ? item.activeIcon : item.icon, size: 22, color: color),
          const SizedBox(height: 2),
          Text(
            item.label,
            style: TextStyle(
              fontSize: 10.5,
              fontWeight: selected ? FontWeight.w700 : FontWeight.w500,
              color: color,
            ),
          ),
        ],
      ),
    );
  }
}

/// 右侧独立圆形液态玻璃 `+` 岛：同源背景模糊，图标用高对比品牌绿。
class _GlassAddIsland extends StatelessWidget {
  final bool isDark;
  final VoidCallback onTap;

  const _GlassAddIsland({required this.isDark, required this.onTap});

  @override
  Widget build(BuildContext context) {
    const size = LiquidGlassBottomBar.addIslandSize;
    final iconColor = Theme.of(context).colorScheme.primary;

    return Container(
      width: size,
      height: size,
      decoration: const BoxDecoration(
        shape: BoxShape.circle,
        boxShadow: [
          BoxShadow(
            color: Color(0x1A000000),
            blurRadius: 18,
            spreadRadius: -6,
            offset: Offset(0, 8),
          ),
        ],
      ),
      child: ClipOval(
        // 右侧圆球同样走 3D 折射（圆角半径 = 直径 / 2），降级时回到 sigma 22 模糊。
        child: _LiquidGlassBackdrop(
          isDark: isDark,
          radius: size / 2,
          child: Stack(
            children: [
              Positioned.fill(
                child: DecoratedBox(
                  decoration: BoxDecoration(
                    shape: BoxShape.circle,
                    gradient: LinearGradient(
                      begin: Alignment.topCenter,
                      end: Alignment.bottomCenter,
                      colors: isDark
                          ? [
                              const Color(0xFF101820).withValues(alpha: 0.34),
                              const Color(0xFF101820).withValues(alpha: 0.22),
                            ]
                          : [
                              Colors.white.withValues(alpha: 0.24),
                              Colors.white.withValues(alpha: 0.14),
                            ],
                    ),
                  ),
                ),
              ),
              Positioned.fill(
                child: DecoratedBox(
                  decoration: BoxDecoration(
                    shape: BoxShape.circle,
                    border: Border.all(
                      color: isDark
                          ? Colors.white.withValues(alpha: 0.26)
                          : Colors.white.withValues(alpha: 0.78),
                      width: LiquidGlassBottomBar.fresnelWidth,
                    ),
                  ),
                ),
              ),
              Positioned.fill(
                child: Material(
                  color: Colors.transparent,
                  child: InkWell(
                    customBorder: const CircleBorder(),
                    onTap: onTap,
                    child: Center(
                      child: Icon(
                        Icons.add_rounded,
                        color: iconColor,
                        size: 28,
                      ),
                    ),
                  ),
                ),
              ),
            ],
          ),
        ),
      ),
    );
  }
}

/// 统一的图标徽章组件（纯 Material 图标，不显示单汉字）。
class IconBadge extends StatelessWidget {
  final IconData icon;
  final Color color;
  final double size;

  const IconBadge({
    super.key,
    required this.icon,
    required this.color,
    this.size = 40,
  });

  @override
  Widget build(BuildContext context) {
    return Container(
      width: size,
      height: size,
      decoration: BoxDecoration(
        color: color.withValues(alpha: 0.14),
        borderRadius: BorderRadius.circular(size * 0.34),
      ),
      child: Icon(icon, color: color, size: size * 0.55),
    );
  }
}
