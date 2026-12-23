import 'package:campuspocket_ios/core/calendar_insight.dart';
import 'package:campuspocket_ios/data/models.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  group('农历与除夕', () {
    test('2026-12-23 为冬月十五、丙午马年', () {
      final lunar = ChineseLunarCalendar.fromSolar(DateTime.utc(2026, 12, 23));
      expect(lunar.year, 2026);
      expect(lunar.month, 11);
      expect(lunar.day, 15);
      expect(lunar.isLeapMonth, isFalse);
      expect(lunar.monthDay, '冬月十五');
      expect(lunar.yearGanZhi, '丙午');
      expect(lunar.zodiac, '马');
      expect(lunar.zodiacYear, '丙午马年');
    });

    test('2026 与 2027 正月初一准确', () {
      final spring2026 = ChineseLunarCalendar.fromSolar(
        DateTime.utc(2026, 2, 17),
      );
      expect(spring2026.monthDay, '正月初一');
      expect(spring2026.zodiacYear, '丙午马年');

      final spring2027 = ChineseLunarCalendar.fromSolar(
        DateTime.utc(2027, 2, 6),
      );
      expect(spring2027.monthDay, '正月初一');
      expect(spring2027.yearGanZhi, '丁未');
      expect(spring2027.zodiac, '羊');
      expect(spring2027.zodiacYear, '丁未羊年');
    });

    test('除夕判定不依赖腊月大小，次日为正月初一即为除夕', () {
      // 2024 腊月三十大月；2025/2027 腊月廿九小月。
      expect(ChineseLunarCalendar.isLunarNewYearEve(DateTime.utc(2024, 2, 9)),
          isTrue);
      expect(ChineseLunarCalendar.isLunarNewYearEve(DateTime.utc(2025, 1, 28)),
          isTrue);
      expect(ChineseLunarCalendar.isLunarNewYearEve(DateTime.utc(2027, 2, 5)),
          isTrue);
      expect(ChineseLunarCalendar.fromSolar(DateTime.utc(2025, 1, 28)).monthDay,
          '腊月廿九');
      expect(ChineseLunarCalendar.isLunarNewYearEve(DateTime.utc(2025, 1, 27)),
          isFalse);
    });

    test('闰月显示为「闰六月」', () {
      final leap = ChineseLunarCalendar.fromSolar(DateTime.utc(2025, 7, 25));
      expect(leap.year, 2025);
      expect(leap.month, 6);
      expect(leap.isLeapMonth, isTrue);
      expect(leap.monthDay, '闰六月初一');
    });
  });

  group('二十四节气', () {
    test('权威日期抽查与当日节气', () {
      expect(SolarTermCalculator.termOn(DateTime.utc(2024, 2, 4))?.term.name,
          '立春');
      expect(SolarTermCalculator.termOn(DateTime.utc(2026, 4, 5))?.term.name,
          '清明');
      expect(SolarTermCalculator.termOn(DateTime.utc(2025, 12, 21))?.term.name,
          '冬至');
      expect(SolarTermCalculator.termOn(DateTime.utc(2026, 12, 22))?.term.name,
          '冬至');
      expect(SolarTermCalculator.termOn(DateTime.utc(2026, 12, 23)), isNull);
    });

    test('2024–2035 每年 24 个节气且不重复、按日期升序', () {
      for (var year = 2024; year <= 2035; year++) {
        final terms = SolarTermCalculator.termsOf(year);
        expect(terms.length, 24, reason: '$year 年节气数量');
        expect(terms.map((e) => e.term.name).toSet().length, 24,
            reason: '$year 年节气名称');
        for (var i = 1; i < terms.length; i++) {
          expect(terms[i].date.isAfter(terms[i - 1].date), isTrue);
        }
      }
    });

    test('近三日预告不含当日', () {
      final upcoming =
          SolarTermCalculator.upcomingTerms(DateTime.utc(2026, 12, 19));
      expect(upcoming.map((e) => e.term.name), ['冬至']);
      expect(upcoming.single.date, DateTime.utc(2026, 12, 22));
      expect(
        SolarTermCalculator.upcomingTerms(DateTime.utc(2026, 12, 22)),
        isEmpty,
      );
    });
  });

  group('圣诞与农历新年限时窗口', () {
    test('圣诞主题仅在 12/23–12/26 开放', () {
      for (var day = 23; day <= 26; day++) {
        expect(
          FestivalInsightEngine.seasonalTheme(DateTime.utc(2026, 12, day)),
          SeasonalTheme.christmas,
        );
      }
      expect(
        FestivalInsightEngine.seasonalTheme(DateTime.utc(2026, 12, 22)),
        SeasonalTheme.none,
      );
      expect(
        FestivalInsightEngine.seasonalTheme(DateTime.utc(2026, 12, 27)),
        SeasonalTheme.none,
      );
    });

    test('农历新年主题从腊月廿八至正月初七，元宵当日再次开放', () {
      // 2027 正月初一为 2/6；腊月廿八为 2/4，初七为 2/12。
      expect(
        FestivalInsightEngine.seasonalTheme(DateTime.utc(2027, 2, 3)),
        SeasonalTheme.none,
      );
      for (final date in [
        DateTime.utc(2027, 2, 4),
        DateTime.utc(2027, 2, 5),
        DateTime.utc(2027, 2, 6),
        DateTime.utc(2027, 2, 12),
      ]) {
        expect(
          FestivalInsightEngine.seasonalTheme(date),
          SeasonalTheme.lunarNewYear,
          reason: '$date',
        );
      }
      expect(
        FestivalInsightEngine.seasonalTheme(DateTime.utc(2027, 2, 13)),
        SeasonalTheme.none,
      );
      // 2027 正月十五为 2/20。
      expect(
        FestivalInsightEngine.seasonalTheme(DateTime.utc(2027, 2, 20)),
        SeasonalTheme.lunarNewYear,
      );
      expect(
        FestivalInsightEngine.seasonalTheme(DateTime.utc(2027, 2, 19)),
        SeasonalTheme.none,
      );
    });

    test('用户关闭开关后强制返回 NONE，但当日节日信息仍保留', () {
      final date = DateTime.utc(2026, 12, 25);
      expect(
        FestivalInsightEngine.seasonalTheme(date, enabled: false),
        SeasonalTheme.none,
      );
      final insight = FestivalInsightEngine.insight(
        date,
        seasonalThemeEnabled: false,
      );
      expect(insight.seasonalTheme, SeasonalTheme.none);
      expect(insight.seasonalWindowActive, isTrue);
      expect(insight.festival?.title, '圣诞节');
    });
  });

  group('节日与临近预告', () {
    test('12/23 温和预告平安夜与圣诞节', () {
      final insight = FestivalInsightEngine.insight(DateTime.utc(2026, 12, 23));
      expect(insight.badge, '圣诞前夕');
      expect(insight.lunarBadgeLine, '冬月十五 · 圣诞前夕');
      expect(
        insight.upcoming.map((e) => e.title).toList(),
        ['平安夜', '圣诞节'],
      );
      expect(insight.previewText, '平安夜与圣诞节将至');
      expect(insight.greeting, contains('平安夜与圣诞节将至'));
      expect(insight.seasonalTheme, SeasonalTheme.christmas);
    });

    test('春节初一至初七每日年俗不同', () {
      final chuYi = FestivalInsightEngine.insight(DateTime.utc(2026, 2, 17));
      expect(chuYi.festival?.title, '春节');
      expect(chuYi.badge, '丙午马年');
      expect(chuYi.festival?.custom, contains('拜年'));

      final chuEr = FestivalInsightEngine.insight(DateTime.utc(2026, 2, 18));
      expect(chuEr.badge, '回门');
      expect(chuEr.festival?.custom, contains('回门'));

      final chuWu = FestivalInsightEngine.insight(DateTime.utc(2026, 2, 21));
      expect(chuWu.badge, '迎财神');
      expect(chuWu.festival?.custom, contains('迎财神'));
    });

    test('除夕、元宵与清明识别', () {
      expect(
        FestivalInsightEngine.insight(DateTime.utc(2027, 2, 5)).festival?.title,
        '除夕',
      );
      expect(
        FestivalInsightEngine.insight(DateTime.utc(2027, 2, 20)).festival?.title,
        '元宵节',
      );
      expect(
        FestivalInsightEngine.insight(DateTime.utc(2026, 4, 5)).festival?.title,
        '清明',
      );
    });
  });

  group('天气生活建议', () {
    test('高温建议轻薄衣物与防晒', () {
      final advice = WeatherAdviceEngine.suggestions(
        _snapshot(current: 34, max: 36, min: 28, code: 0),
        date: DateTime.utc(2026, 7, 20),
      );
      expect(advice.any((e) => e.contains('高温')), isTrue);
      expect(advice.any((e) => e.contains('轻薄')), isTrue);
    });

    test('低温建议羽绒服或防寒', () {
      final advice = WeatherAdviceEngine.suggestions(
        _snapshot(current: -1, max: 3, min: -4, code: 0),
        date: DateTime.utc(2026, 12, 20),
      );
      expect(
        advice.any((e) => e.contains('羽绒服') || e.contains('防寒')),
        isTrue,
      );
    });

    test('昼夜温差 ≥ 10℃ 建议叠穿', () {
      final advice = WeatherAdviceEngine.suggestions(
        _snapshot(current: 17, max: 18, min: 6, code: 2),
        date: DateTime.utc(2026, 10, 20),
      );
      expect(
        advice.any((e) => e.contains('昼夜温差') && e.contains('叠穿')),
        isTrue,
      );
    });

    test('雨雪分别提示带伞与防滑', () {
      final rain = WeatherAdviceEngine.suggestions(
        _snapshot(
          current: 14,
          max: 16,
          min: 10,
          code: 61,
          precipitation: 0.8,
          precipitationProbability: 80,
        ),
        date: DateTime.utc(2026, 10, 20),
      );
      expect(rain.any((e) => e.contains('带伞')), isTrue);

      final snow = WeatherAdviceEngine.suggestions(
        _snapshot(
          current: 0,
          max: 1,
          min: -2,
          code: 75,
          precipitationProbability: 100,
        ),
        date: DateTime.utc(2026, 12, 20),
      );
      expect(snow.any((e) => e.contains('防滑')), isTrue);
    });

    test('雷暴安全提醒优先级最高且最多两条', () {
      final advice = WeatherAdviceEngine.suggestions(
        _snapshot(
          current: 22,
          max: 25,
          min: 17,
          code: 95,
          windSpeed: 12,
          precipitationProbability: 90,
        ),
        date: DateTime.utc(2026, 8, 1),
      );
      expect(advice.first, contains('雷暴'));
      expect(advice.length, lessThanOrEqualTo(2));
    });

    test('缺失天气时给出温和兜底', () {
      final advice = WeatherAdviceEngine.suggestions(null);
      expect(advice.length, 1);
      expect(advice.single, contains('天气数据'));
    });
  });
}

WeatherSnapshot _snapshot({
  required double current,
  required double max,
  required double min,
  required int code,
  int precipitationProbability = 0,
  double precipitation = 0,
  double windSpeed = 1,
}) {
  final date = DateTime.utc(2026, 1, 1);
  return WeatherSnapshot(
    location: const WeatherLocation(
      id: 'test',
      name: '测试校区',
      latitude: 28.68,
      longitude: 115.86,
    ),
    now: WeatherNow(
      time: DateTime.utc(2026, 1, 1, 8),
      temperature: current,
      apparentTemperature: current,
      humidity: 60,
      windSpeed: windSpeed,
      precipitation: precipitation,
      weatherCode: code,
    ),
    hourly: const [],
    daily: [
      WeatherDaily(
        date: date,
        weatherCode: code,
        maxTemperature: max,
        minTemperature: min,
        precipitationProbabilityMax: precipitationProbability,
      ),
    ],
    fetchedAt: 0,
  );
}
