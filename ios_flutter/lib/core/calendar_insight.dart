import 'dart:math' as math;

import '../data/models.dart';

/// 一个公历日期对应的中国农历日期（纯 Dart，与 Android 同构）。
class LunarDate {
  final int year;
  final int month;
  final int day;
  final bool isLeapMonth;
  final String monthName;
  final String dayName;
  final String yearGanZhi;
  final String zodiac;

  const LunarDate({
    required this.year,
    required this.month,
    required this.day,
    required this.isLeapMonth,
    required this.monthName,
    required this.dayName,
    required this.yearGanZhi,
    required this.zodiac,
  });

  String get monthDay => '$monthName$dayName';
  String get zodiacYear => '${yearGanZhi}${zodiac}年';
  String get fullText => '农历${yearGanZhi}年$monthDay';
}

/// 纯本地农历算法，覆盖 1901–2100 年；压缩位表与 Android 版本完全同源。
class ChineseLunarCalendar {
  ChineseLunarCalendar._();

  static const int minYear = 1901;
  static const int maxYear = 2100;
  static const int _tableStartYear = 1900;
  static const int _lunarMonthBit = 0x10000;
  static const int _leapDaysBit = 0x10000;

  static final DateTime _base = DateTime.utc(1900, 1, 31);

  static const List<int> _lunarInfo = <int>[
    0x04BD8, 0x04AE0, 0x0A570, 0x054D5, 0x0D260, 0x0D950, 0x16554, 0x056A0,
    0x09AD0, 0x055D2, 0x04AE0, 0x0A5B6, 0x0A4D0, 0x0D250, 0x1D255, 0x0B540,
    0x0D6A0, 0x0ADA2, 0x095B0, 0x14977, 0x04970, 0x0A4B0, 0x0B4B5, 0x06A50,
    0x06D40, 0x1AB54, 0x02B60, 0x09570, 0x052F2, 0x04970, 0x06566, 0x0D4A0,
    0x0EA50, 0x16A95, 0x05AD0, 0x02B60, 0x186E3, 0x092E0, 0x1C8D7, 0x0C950,
    0x0D4A0, 0x1D8A6, 0x0B550, 0x056A0, 0x1A5B4, 0x025D0, 0x092D0, 0x0D2B2,
    0x0A950, 0x0B557, 0x06CA0, 0x0B550, 0x15355, 0x04DA0, 0x0A5B0, 0x14573,
    0x052B0, 0x0A9A8, 0x0E950, 0x06AA0, 0x0AEA6, 0x0AB50, 0x04B60, 0x0AAE4,
    0x0A570, 0x05260, 0x0F263, 0x0D950, 0x05B57, 0x056A0, 0x096D0, 0x04DD5,
    0x04AD0, 0x0A4D0, 0x0D4D4, 0x0D250, 0x0D558, 0x0B540, 0x0B6A0, 0x195A6,
    0x095B0, 0x049B0, 0x0A974, 0x0A4B0, 0x0B27A, 0x06A50, 0x06D40, 0x0AF46,
    0x0AB60, 0x09570, 0x04AF5, 0x04970, 0x064B0, 0x074A3, 0x0EA50, 0x06B58,
    0x05AC0, 0x0AB60, 0x096D5, 0x092E0, 0x0C960, 0x0D954, 0x0D4A0, 0x0DA50,
    0x07552, 0x056A0, 0x0ABB7, 0x025D0, 0x092D0, 0x0CAB5, 0x0A950, 0x0B4A0,
    0x0BAA4, 0x0AD50, 0x055D9, 0x04BA0, 0x0A5B0, 0x15176, 0x052B0, 0x0A930,
    0x07954, 0x06AA0, 0x0AD50, 0x05B52, 0x04B60, 0x0A6E6, 0x0A4E0, 0x0D260,
    0x0EA65, 0x0D530, 0x05AA0, 0x076A3, 0x096D0, 0x04AFB, 0x04AD0, 0x0A4D0,
    0x1D0B6, 0x0D250, 0x0D520, 0x0DD45, 0x0B5A0, 0x056D0, 0x055B2, 0x049B0,
    0x0A577, 0x0A4B0, 0x0AA50, 0x1B255, 0x06D20, 0x0ADA0, 0x14B63, 0x09370,
    0x049F8, 0x04970, 0x064B0, 0x168A6, 0x0EA50, 0x06B20, 0x1A6C4, 0x0AAE0,
    0x092E0, 0x0D2E3, 0x0C960, 0x0D557, 0x0D4A0, 0x0DA50, 0x05D55, 0x056A0,
    0x0A6D0, 0x055D4, 0x052D0, 0x0A9B8, 0x0A950, 0x0B4A0, 0x0B6A6, 0x0AD50,
    0x055A0, 0x0ABA4, 0x0A5B0, 0x052B0, 0x0B273, 0x06930, 0x07337, 0x06AA0,
    0x0AD50, 0x14B55, 0x04B60, 0x0A570, 0x054E4, 0x0D260, 0x0E968, 0x0D520,
    0x0DAA0, 0x16AA6, 0x056D0, 0x04AE0, 0x0A9D4, 0x0A4D0, 0x0D150, 0x0F252,
    0x0D520,
  ];

  static const List<String> _monthNames = [
    '正月', '二月', '三月', '四月', '五月', '六月',
    '七月', '八月', '九月', '十月', '冬月', '腊月',
  ];

  static const List<String> _dayNames = [
    '初一', '初二', '初三', '初四', '初五', '初六', '初七', '初八', '初九', '初十',
    '十一', '十二', '十三', '十四', '十五', '十六', '十七', '十八', '十九', '二十',
    '廿一', '廿二', '廿三', '廿四', '廿五', '廿六', '廿七', '廿八', '廿九', '三十',
  ];

  static const List<String> _stems = [
    '甲', '乙', '丙', '丁', '戊', '己', '庚', '辛', '壬', '癸',
  ];
  static const List<String> _branches = [
    '子', '丑', '寅', '卯', '辰', '巳', '午', '未', '申', '酉', '戌', '亥',
  ];
  static const List<String> _zodiac = [
    '鼠', '牛', '虎', '兔', '龙', '蛇', '马', '羊', '猴', '鸡', '狗', '猪',
  ];

  static DateTime _dateOnly(DateTime date) =>
      DateTime.utc(date.year, date.month, date.day);

  /// 将公历日期换算为农历；仅支持 1901-01-01 至 2100-12-31。
  static LunarDate fromSolar(DateTime date) {
    if (date.year < minYear || date.year > maxYear) {
      throw ArgumentError('农历算法仅覆盖 $minYear–$maxYear 年，收到 $date');
    }
    final day = _dateOnly(date);
    var offset = day.difference(_base).inDays;
    var lunarYear = _tableStartYear;
    if (offset < 0) {
      throw ArgumentError('日期早于农历算法基准日：$date');
    }
    while (lunarYear < maxYear && offset >= daysInYear(lunarYear)) {
      offset -= daysInYear(lunarYear);
      lunarYear++;
    }
    if (offset < 0 || offset >= daysInYear(lunarYear)) {
      throw ArgumentError('日期超出农历算法覆盖范围：$date');
    }

    final leapMonthOfYear = leapMonth(lunarYear);
    var month = 1;
    var isLeap = false;
    var lunarDay = offset + 1;
    while (month <= 12) {
      final monthDays = daysInMonth(lunarYear, month);
      if (offset < monthDays) {
        lunarDay = offset + 1;
        break;
      }
      offset -= monthDays;
      if (month == leapMonthOfYear) {
        final leapDays = leapMonthDays(lunarYear);
        if (offset < leapDays) {
          isLeap = true;
          lunarDay = offset + 1;
          break;
        }
        offset -= leapDays;
      }
      month++;
    }

    final stemIndex = ((lunarYear - 4) % 10 + 10) % 10;
    final branchIndex = ((lunarYear - 4) % 12 + 12) % 12;
    final ganZhi = '${_stems[stemIndex]}${_branches[branchIndex]}';
    return LunarDate(
      year: lunarYear,
      month: month,
      day: lunarDay,
      isLeapMonth: isLeap,
      monthName: '${isLeap ? '闰' : ''}${_monthNames[month - 1]}',
      dayName: _dayNames[lunarDay - 1],
      yearGanZhi: ganZhi,
      zodiac: _zodiac[branchIndex],
    );
  }

  /// 除夕唯一判定标准：次日为正月初一。腊月三十与小月廿九都适用。
  static bool isLunarNewYearEve(DateTime date) {
    try {
      final next = fromSolar(date.add(const Duration(days: 1)));
      return next.month == 1 && next.day == 1 && !next.isLeapMonth;
    } catch (_) {
      return false;
    }
  }

  static int leapMonth(int year) {
    if (year < _tableStartYear || year > maxYear) return 0;
    return _lunarInfo[year - _tableStartYear] & 0xF;
  }

  static int leapMonthDays(int year) {
    if (leapMonth(year) == 0) return 0;
    return (_lunarInfo[year - _tableStartYear] & _leapDaysBit) != 0 ? 30 : 29;
  }

  static int daysInMonth(int year, int month) {
    if (month < 1 || month > 12) {
      throw ArgumentError('农历月份必须在 1..12，收到 $month');
    }
    if (year < _tableStartYear || year > maxYear) return 29;
    final info = _lunarInfo[year - _tableStartYear];
    return (info & (_lunarMonthBit >> month)) != 0 ? 30 : 29;
  }

  static int daysInYear(int year) {
    if (year < _tableStartYear || year > maxYear) return 0;
    var total = 348;
    final info = _lunarInfo[year - _tableStartYear];
    for (var month = 1; month <= 12; month++) {
      if ((info & (_lunarMonthBit >> month)) != 0) total++;
    }
    return total + leapMonthDays(year);
  }
}

// 用一个小别名避免静态方法内与局部变量同名时的解析歧义。

/// 一个二十四节气的名称、传统习俗与简短时令建议。
class SolarTerm {
  final String name;
  final String custom;
  final String advice;

  const SolarTerm({
    required this.name,
    required this.custom,
    required this.advice,
  });
}

class SolarTermOccurrence {
  final SolarTerm term;
  final DateTime date;

  const SolarTermOccurrence({required this.term, required this.date});
}

/// 二十四节气天文定气计算器（与 Android 版同源公式与日期结果）。
class SolarTermCalculator {
  SolarTermCalculator._();

  static const double _julianUnixEpoch = 2440587.5;
  static const double _millisPerDay = 86400000.0;
  static const double _solarMotionDegPerDay = 0.98564736;
  static const double _degToRad = 3.141592653589793 / 180.0;

  static final List<SolarTerm> _terms = const [
    SolarTerm(name: '小寒', custom: '三九严寒，喝腊八粥、吃糯米饭，围炉温补。', advice: '戴好帽子围巾，晨起动作放缓，室内定时通风。'),
    SolarTerm(name: '大寒', custom: '大寒迎年，扫尘备年货、吃消寒糕，冬藏收尾。', advice: '一年最冷时段，护好头颈与腰腹，别急着减衣。'),
    SolarTerm(name: '立春', custom: '咬春迎新，吃春饼、萝卜，咬住一年的好彩头。', advice: '乍暖还寒，早晚加件外套，适合舒展身心。'),
    SolarTerm(name: '雨水', custom: '春雨润物，回娘家、吃春芽，盼一年风调雨顺。', advice: '湿气渐重，带伞防雨，少碰生冷，别急着减衣。'),
    SolarTerm(name: '惊蛰', custom: '春雷惊百虫，吃梨润燥、炒虫祈丰。', advice: '春困来袭，规律作息，过敏体质注意防护。'),
    SolarTerm(name: '春分', custom: '昼夜平分，竖蛋、吃春菜，踏青放鸢正当时。', advice: '冷暖交替，饮食寒热均衡，适度户外舒展。'),
    SolarTerm(name: '清明', custom: '踏青思亲，扫墓插柳、吃青团，慎终追远。', advice: '春雨湿衣，出行带伞；花粉渐多，注意防护。'),
    SolarTerm(name: '谷雨', custom: '雨生百谷，赏牡丹、喝谷雨茶，祛湿健脾。', advice: '空气潮湿，注意防潮，过敏人群减少接触花粉。'),
    SolarTerm(name: '立夏', custom: '迎夏尝新，挂蛋、吃乌米饭，午间小憩养心。', advice: '气温升高，清淡饮食，户外注意补水防晒。'),
    SolarTerm(name: '小满', custom: '麦粒渐满，吃苦菜、祭车神，盼夏收丰盈。', advice: '湿热渐盛，饮食清爽，别贪凉饮冷。'),
    SolarTerm(name: '芒种', custom: '忙种忙收，煮青梅、送花神，一分耕耘一分收获。', advice: '暑气渐重，及时补水，午后户外注意休息。'),
    SolarTerm(name: '夏至', custom: '夏至吃面、尝新，阳气最盛，昼长夜短。', advice: '午间避暑，多喝水，别长时间暴晒。'),
    SolarTerm(name: '小暑', custom: '食新、晒书、吃藕，寻一处清凉消暑。', advice: '高温将至，备好防晒与饮水，午睡养神。'),
    SolarTerm(name: '大暑', custom: '喝伏茶、吃仙草、送大暑船，静心度盛夏。', advice: '高温高湿，尽量避开正午户外，及时补水和电解质。'),
    SolarTerm(name: '立秋', custom: '啃秋贴秋膘，吃西瓜、称人，暑气未消秋意渐起。', advice: '早晚转凉，白天仍需防暑，润燥少吃辛辣。'),
    SolarTerm(name: '处暑', custom: '出暑迎秋，吃鸭子、放河灯，早睡早起解秋乏。', advice: '昼夜温差拉开，早晚添衣，注意补水润燥。'),
    SolarTerm(name: '白露', custom: '露凝而白，吃龙眼、饮白露茶，护好腹背。', advice: '早晚明显转凉，出门带件薄外套，少露脚踝。'),
    SolarTerm(name: '秋分', custom: '昼夜均分，竖蛋、吃秋菜、祭月，收获与感恩同在。', advice: '冷空气渐多，适度秋练，饮食润燥均衡。'),
    SolarTerm(name: '寒露', custom: '露气寒冷，登高赏菊、吃芝麻，深秋意浓。', advice: '足部保暖，早晚添衣，防秋燥多喝温水。'),
    SolarTerm(name: '霜降', custom: '霜降吃柿子、赏红叶、进补，秋收冬藏。', advice: '早晚寒凉，护胃润燥，及时添衣防感冒。'),
    SolarTerm(name: '立冬', custom: '立冬补冬，吃饺子、羊肉汤，藏养阳气。', advice: '气温走低，早睡晚起，头颈腰腹注意保暖。'),
    SolarTerm(name: '小雪', custom: '腌菜、晒鱼干、吃糍粑，雪意初临。', advice: '室内保暖也要通风，外出注意防寒防滑。'),
    SolarTerm(name: '大雪', custom: '赏雪、腌肉、吃红薯粥，仲冬添衣。', advice: '雨雪渐多，路面易滑，出门穿防滑鞋，注意保暖。'),
    SolarTerm(name: '冬至', custom: '冬至大如年，北方吃饺子、南方吃汤圆，进入数九。', advice: '数九寒天开始，头颈手脚重点保暖，早睡养阳。'),
  ];

  static const List<(int, int)> _approxDates = [
    (1, 5), (1, 20), (2, 4), (2, 19), (3, 5), (3, 20),
    (4, 4), (4, 19), (5, 5), (5, 20), (6, 5), (6, 21),
    (7, 7), (7, 22), (8, 7), (8, 23), (9, 7), (9, 23),
    (10, 8), (10, 23), (11, 7), (11, 22), (12, 7), (12, 21),
  ];

  static final Map<int, List<SolarTermOccurrence>> _yearCache = {};

  static List<SolarTermOccurrence> termsOf(int year) {
    if (year < ChineseLunarCalendar.minYear || year > ChineseLunarCalendar.maxYear) {
      throw ArgumentError('节气算法仅覆盖 ${ChineseLunarCalendar.minYear}–${ChineseLunarCalendar.maxYear} 年');
    }
    return _yearCache.putIfAbsent(year, () {
      final list = <SolarTermOccurrence>[
        for (var index = 0; index < _terms.length; index++)
          SolarTermOccurrence(
            term: _terms[index],
            date: _dateOfTerm(year, index),
          ),
      ]..sort((a, b) => a.date.compareTo(b.date));
      return list;
    });
  }

  static SolarTermOccurrence? termOn(DateTime date) {
    if (date.year < ChineseLunarCalendar.minYear || date.year > ChineseLunarCalendar.maxYear) {
      return null;
    }
    for (final occurrence in termsOf(date.year)) {
      if (occurrence.date.year == date.year &&
          occurrence.date.month == date.month &&
          occurrence.date.day == date.day) {
        return occurrence;
      }
    }
    return null;
  }

  /// 近 [days] 天内即将到来的节气（不含当日）。
  static List<SolarTermOccurrence> upcomingTerms(DateTime date, {int days = 3}) {
    if (days <= 0) return const [];
    final result = <SolarTermOccurrence>[];
    for (var offset = 1; offset <= days; offset++) {
      final target = date.add(Duration(days: offset));
      final occurrence = termOn(target);
      if (occurrence != null) result.add(occurrence);
    }
    return result;
  }

  static DateTime _dateOfTerm(int year, int index) {
    final targetLongitude = (285 + index * 15) % 360;
    final approx = _approxDates[index];
    var julianDay = _julianDayAtUtcMidnight(year, approx.$1, approx.$2);
    for (var i = 0; i < 16; i++) {
      final diff = _signedDegreeDifference(
        targetLongitude.toDouble(),
        _apparentSolarLongitude(julianDay),
      );
      if (diff.abs() < 1e-7) break;
      julianDay += diff / _solarMotionDegPerDay;
    }
    return _julianDayToLocalDate(julianDay);
  }

  static double _julianDayAtUtcMidnight(int year, int month, int day) {
    final millis = DateTime.utc(year, month, day).millisecondsSinceEpoch;
    return millis / _millisPerDay + _julianUnixEpoch;
  }

  static DateTime _julianDayToLocalDate(double julianDay) {
    final millis = ((julianDay - _julianUnixEpoch) * _millisPerDay).round();
    final local = DateTime.fromMillisecondsSinceEpoch(millis, isUtc: true)
        .add(const Duration(hours: 8));
    return DateTime.utc(local.year, local.month, local.day);
  }

  static double _apparentSolarLongitude(double julianDay) {
    final t = (julianDay - 2451545.0) / 36525.0;
    final meanLongitude = 280.46646 + 36000.76983 * t + 0.0003032 * t * t;
    final meanAnomaly = 357.52911 + 35999.05029 * t - 0.0001537 * t * t;
    final m = meanAnomaly * _degToRad;
    final center =
        (1.914602 - 0.004817 * t - 0.000014 * t * t) * math.sin(m) +
        (0.019993 - 0.000101 * t) * math.sin(2 * m) +
        0.000289 * math.sin(3 * m);
    final trueLongitude = meanLongitude + center;
    final omega = (125.04 - 1934.136 * t) * _degToRad;
    return _normalizeDegrees(
      trueLongitude - 0.00569 - 0.00478 * math.sin(omega),
    );
  }

  static double _normalizeDegrees(double value) {
    var result = value % 360.0;
    if (result < 0) result += 360.0;
    return result;
  }

  static double _signedDegreeDifference(double target, double actual) {
    var diff = (target - actual) % 360.0;
    if (diff > 180.0) diff -= 360.0;
    if (diff < -180.0) diff += 360.0;
    return diff;
  }
}

/// 限时节日主题；默认永远为常规液态玻璃主题。
enum SeasonalTheme {
  none('常规主题', ''),
  christmas('圣诞限定', '圣诞限定'),
  lunarNewYear('新春限定', '新春限定');

  final String displayName;
  final String capsuleLabel;

  const SeasonalTheme(this.displayName, this.capsuleLabel);
}

class FestivalInfo {
  final String id;
  final String title;
  final String badge;
  final String greeting;
  final String custom;
  final bool previewable;

  const FestivalInfo({
    required this.id,
    required this.title,
    required this.badge,
    required this.greeting,
    required this.custom,
    this.previewable = true,
  });
}

class UpcomingInsight {
  final DateTime date;
  final String title;
  final int daysUntil;
  final String custom;
  final bool isSolarTerm;

  const UpcomingInsight({
    required this.date,
    required this.title,
    required this.daysUntil,
    required this.custom,
    required this.isSolarTerm,
  });
}

class CalendarInsight {
  final DateTime date;
  final LunarDate lunar;
  final FestivalInfo? festival;
  final SolarTerm? solarTerm;
  final List<UpcomingInsight> upcoming;
  final SeasonalTheme seasonalTheme;
  final bool seasonalWindowActive;
  final String badge;
  final String lunarBadgeLine;
  final String greeting;
  final String summaryCustom;
  final String? previewText;

  const CalendarInsight({
    required this.date,
    required this.lunar,
    required this.festival,
    required this.solarTerm,
    required this.upcoming,
    required this.seasonalTheme,
    required this.seasonalWindowActive,
    required this.badge,
    required this.lunarBadgeLine,
    required this.greeting,
    required this.summaryCustom,
    required this.previewText,
  });

  String greetingWith(List<String> weatherAdvice) {
    for (final tip in weatherAdvice) {
      if (tip.trim().isNotEmpty) return '$greeting · $tip';
    }
    return greeting;
  }
}

/// 纯本地节日、节气、习俗与限时主题引擎（与 Android 版同构）。
class FestivalInsightEngine {
  FestivalInsightEngine._();

  static final Map<(int, int), FestivalInfo> _fixedFestivals = {
    (1, 1): const FestivalInfo(
      id: 'new_year_day',
      title: '元旦',
      badge: '元旦',
      greeting: '新年伊始，万事可期',
      custom: '元旦是公历新年的第一天，人们互道祝福、写下新年心愿，把旧岁轻轻收好。',
    ),
    (5, 1): const FestivalInfo(
      id: 'labor_day',
      title: '劳动节',
      badge: '劳动节',
      greeting: '劳动创造美好，节日快乐',
      custom: '五一劳动节，致敬每一份认真生活、努力工作的你；也别忘了给自己放个假。',
    ),
    (9, 10): const FestivalInfo(
      id: 'teachers_day',
      title: '教师节',
      badge: '教师节',
      greeting: '师恩如光，教师节快乐',
      custom: '一支粉笔、三尺讲台，教师节记得向曾照亮你的人道一声谢谢。',
    ),
    (10, 1): const FestivalInfo(
      id: 'national_day',
      title: '国庆节',
      badge: '国庆',
      greeting: '山河锦绣，国庆快乐',
      custom: '金秋十月，家国同庆；趁着假期看看山河，也好好休息。',
    ),
    (12, 24): const FestivalInfo(
      id: 'christmas_eve',
      title: '平安夜',
      badge: '平安夜',
      greeting: '平安夜，愿灯火温暖归途',
      custom: '平安夜在圣诞前夕，人们点亮灯烛、互赠苹果，愿平安与温暖如约而至。',
    ),
    (12, 25): const FestivalInfo(
      id: 'christmas',
      title: '圣诞节',
      badge: '圣诞节',
      greeting: '圣诞快乐，愿你被温暖与惊喜包围',
      custom: '圣诞节是冬日里明亮的节日，挂起松枝与彩灯，与重要的人交换礼物和祝福。',
    ),
    (12, 26): const FestivalInfo(
      id: 'boxing_day',
      title: '节礼日',
      badge: '节礼日',
      greeting: '节礼日，把圣诞的暖意再延长一天',
      custom: '节礼日是圣诞季的延续，拆开礼物、分享余温，把冬日的心意送给身边的人。',
      previewable: false,
    ),
  };

  static const FestivalInfo _qingming = FestivalInfo(
    id: 'qingming',
    title: '清明',
    badge: '清明',
    greeting: '清明寄思，踏青向春',
    custom: '清明既是节气也是节日，扫墓祭祖、踏青插柳，在追思里珍惜眼前春光。',
  );

  static const String _springFestivalId = 'spring_festival';
  static const List<(String, String, String)> _springDays = [
    ('初一', '新春大吉，万事顺意', '初一拜年，给长辈亲友送上祝福，说吉祥话、发压岁钱，开门纳福迎新岁。'),
    ('回门', '初二回门，亲情团圆', '初二回门日，出嫁的女儿带着家人回娘家，吃一顿热热闹闹的团圆饭。'),
    ('赤口', '初三赤口，安静纳福', '初三称赤口日，传统上少外出、不口角，适合在家休息，给忙碌按下暂停。'),
    ('迎灶', '初四迎灶，家宅安宁', '初四迎灶神、接五路，整理供品、打扫庭院，把日子过得井井有条。'),
    ('迎财神', '初五迎财神，财源广进', '初五破五、迎财神，吃饺子、放鞭炮，也把新一年的目标郑重写下。'),
    ('送穷', '初六送穷，清爽启程', '初六送穷神、启市开张，扫走旧日尘埃，带着清爽的心情重新出发。'),
    ('人日', '初七人日，平安顺遂', '初七是人的生日，吃七宝羹、戴人胜，愿这一年身心安康、诸事顺遂。'),
  ];

  static const FestivalInfo _laba = FestivalInfo(
    id: 'laba',
    title: '腊八节',
    badge: '腊八',
    greeting: '腊八粥暖，年味渐浓',
    custom: '腊八节喝腊八粥、泡腊八蒜，一碗热粥把年的序幕慢慢熬开。',
  );
  static const FestivalInfo _xiaonian = FestivalInfo(
    id: 'xiaonian',
    title: '小年',
    badge: '小年',
    greeting: '小年纳福，扫尘迎新',
    custom: '小年祭灶王、扫尘土、备年货，从这一天起，年味一天比一天浓。',
  );
  static const FestivalInfo _preNewYear28 = FestivalInfo(
    id: 'pre_new_year_28',
    title: '腊月廿八',
    badge: '年味渐浓',
    greeting: '腊月廿八，年味渐浓',
    custom: '腊月廿八发面蒸馍、贴花花，把屋子装点成新年的模样。',
    previewable: false,
  );
  static const FestivalInfo _preNewYear29 = FestivalInfo(
    id: 'pre_new_year_29',
    title: '小除夕',
    badge: '小除夕',
    greeting: '小除夕，备年忙',
    custom: '腊月廿九称小除夕，置办年货、挂灯笼，只等团圆的钟声敲响。',
    previewable: false,
  );
  static const FestivalInfo _newYearEve = FestivalInfo(
    id: 'new_year_eve',
    title: '除夕',
    badge: '除夕',
    greeting: '除夕团圆，守岁迎新',
    custom: '除夕是农历年的最后一夜，贴春联、吃团圆饭、守岁，把旧岁温柔收尾。',
  );
  static const FestivalInfo _lanternFestival = FestivalInfo(
    id: 'lantern',
    title: '元宵节',
    badge: '元宵',
    greeting: '灯火可亲，元宵快乐',
    custom: '正月十五闹元宵，赏花灯、猜灯谜、吃汤圆，把年味收进一轮圆月里。',
  );
  static const FestivalInfo _dragonHead = FestivalInfo(
    id: 'dragon_head',
    title: '龙抬头',
    badge: '龙抬头',
    greeting: '二月二，龙抬头，鸿运当头',
    custom: '二月二剃龙头、吃龙须面，春耕开始，愿一年精神抖擞、抬头见喜。',
  );
  static const FestivalInfo _dragonBoat = FestivalInfo(
    id: 'dragon_boat',
    title: '端午节',
    badge: '端午',
    greeting: '端午安康，粽叶飘香',
    custom: '端午节包粽子、挂艾草、赛龙舟，在仲夏里祈求平安与健康。',
  );
  static const FestivalInfo _qixi = FestivalInfo(
    id: 'qixi',
    title: '七夕',
    badge: '七夕',
    greeting: '七夕相逢，愿有爱可依',
    custom: '七夕又称乞巧节，女孩们穿针乞巧、遥望星河，愿心意有回响。',
  );
  static const FestivalInfo _midAutumn = FestivalInfo(
    id: 'mid_autumn',
    title: '中秋节',
    badge: '中秋',
    greeting: '月圆人圆，中秋安康',
    custom: '中秋节赏月、吃月饼、话团圆，一轮明月照见思念与相聚。',
  );
  static const FestivalInfo _doubleNinth = FestivalInfo(
    id: 'double_ninth',
    title: '重阳节',
    badge: '重阳',
    greeting: '九九重阳，久久安康',
    custom: '重阳节登高、赏菊、敬老，把最长情的祝福送给家中长辈。',
  );

  static CalendarInsight insight(DateTime date, {bool seasonalThemeEnabled = true}) {
    final day = DateTime.utc(date.year, date.month, date.day);
    final lunar = ChineseLunarCalendar.fromSolar(day);
    final term = SolarTermCalculator.termOn(day)?.term;
    final windowTheme = _seasonalWindowTheme(day, lunar);
    final festival = _festivalFor(day, lunar, term);
    final upcoming = _buildUpcoming(day, festival);
    final preview = _previewText(upcoming);
    final badge = festival?.badge ??
        (windowTheme != SeasonalTheme.none
            ? _seasonalDayLabel(day, lunar, windowTheme) ?? lunar.zodiacYear
            : term?.name ?? lunar.zodiacYear);
    final effectiveTheme = seasonalThemeEnabled ? windowTheme : SeasonalTheme.none;
    final greeting = festival?.greeting ??
        (term != null
            ? _termGreeting(term)
            : (preview != null
                ? _previewGreeting(preview, windowTheme)
                : '新的一天，愿你所遇皆温柔'));
    final summaryCustom = festival?.custom ??
        term?.custom ??
        (upcoming.isNotEmpty ? upcoming.first.custom : null) ??
        '今天没有特别的节气或节日，按自己的节奏，好好生活。';
    return CalendarInsight(
      date: day,
      lunar: lunar,
      festival: festival,
      solarTerm: term,
      upcoming: upcoming,
      seasonalTheme: effectiveTheme,
      seasonalWindowActive: windowTheme != SeasonalTheme.none,
      badge: badge,
      lunarBadgeLine: '${lunar.monthDay} · $badge',
      greeting: greeting,
      summaryCustom: summaryCustom,
      previewText: preview,
    );
  }

  static SeasonalTheme seasonalTheme(DateTime date, {bool enabled = true}) {
    if (!enabled) return SeasonalTheme.none;
    final day = DateTime.utc(date.year, date.month, date.day);
    return _seasonalWindowTheme(day, ChineseLunarCalendar.fromSolar(day));
  }

  static bool seasonalWindowActive(DateTime date) {
    final day = DateTime.utc(date.year, date.month, date.day);
    return _seasonalWindowTheme(day, ChineseLunarCalendar.fromSolar(day)) !=
        SeasonalTheme.none;
  }

  static String? seasonalDayLabel(DateTime date) {
    final day = DateTime.utc(date.year, date.month, date.day);
    final lunar = ChineseLunarCalendar.fromSolar(day);
    return _seasonalDayLabel(day, lunar, _seasonalWindowTheme(day, lunar));
  }

  static SeasonalTheme _seasonalWindowTheme(DateTime date, LunarDate lunar) {
    if (date.month == 12 && date.day >= 23 && date.day <= 26) {
      return SeasonalTheme.christmas;
    }
    if (!lunar.isLeapMonth) {
      final beforeOrAtNewYear = lunar.month == 12 && lunar.day >= 28 && lunar.day <= 30;
      final firstSevenDays = lunar.month == 1 && lunar.day >= 1 && lunar.day <= 7;
      final lanternDay = lunar.month == 1 && lunar.day == 15;
      if (beforeOrAtNewYear || firstSevenDays || lanternDay) {
        return SeasonalTheme.lunarNewYear;
      }
    }
    return SeasonalTheme.none;
  }

  static String? _seasonalDayLabel(
    DateTime date,
    LunarDate lunar,
    SeasonalTheme theme,
  ) {
    if (theme == SeasonalTheme.christmas) {
      switch (date.day) {
        case 23:
          return '圣诞前夕';
        case 24:
          return '平安夜';
        case 25:
          return '圣诞节';
        case 26:
          return '节礼日';
        default:
          return null;
      }
    }
    if (theme == SeasonalTheme.lunarNewYear) {
      if (lunar.month == 12 && lunar.day == 28) return '年味渐浓';
      if (lunar.month == 12 && lunar.day == 29) {
        return ChineseLunarCalendar.isLunarNewYearEve(date) ? '除夕' : '小除夕';
      }
      if (lunar.month == 12 && lunar.day == 30) return '除夕';
      if (lunar.month == 1 && lunar.day == 1) return lunar.zodiacYear;
      if (lunar.month == 1 && lunar.day >= 2 && lunar.day <= 7) return '春节';
      if (lunar.month == 1 && lunar.day == 15) return '元宵';
    }
    return null;
  }

  static FestivalInfo? _festivalFor(
    DateTime date,
    LunarDate lunar,
    SolarTerm? term,
  ) {
    final fixed = _fixedFestivals[(date.month, date.day)];
    if (fixed != null) return fixed;
    if (term?.name == '清明') return _qingming;
    if (lunar.isLeapMonth) return null;

    if (lunar.month == 12) {
      if (ChineseLunarCalendar.isLunarNewYearEve(date)) return _newYearEve;
      switch (lunar.day) {
        case 8:
          return _laba;
        case 23:
          return _xiaonian;
        case 28:
          return _preNewYear28;
        case 29:
          return _preNewYear29;
      }
    }
    if (lunar.month == 1) {
      if (lunar.day >= 1 && lunar.day <= 7) {
        final day = _springDays[lunar.day - 1];
        return FestivalInfo(
          id: _springFestivalId,
          title: '春节',
          badge: lunar.day == 1 ? lunar.zodiacYear : day.$1,
          greeting: day.$2,
          custom: day.$3,
        );
      }
      if (lunar.day == 15) return _lanternFestival;
    }
    switch ((lunar.month, lunar.day)) {
      case (2, 2):
        return _dragonHead;
      case (5, 5):
        return _dragonBoat;
      case (7, 7):
        return _qixi;
      case (8, 15):
        return _midAutumn;
      case (9, 9):
        return _doubleNinth;
      default:
        return null;
    }
  }

  static List<UpcomingInsight> _buildUpcoming(
    DateTime date,
    FestivalInfo? todayFestival,
  ) {
    final result = <UpcomingInsight>[];
    for (var offset = 1; offset <= 3; offset++) {
      final target = date.add(Duration(days: offset));
      LunarDate lunar;
      try {
        lunar = ChineseLunarCalendar.fromSolar(target);
      } catch (_) {
        continue;
      }
      final term = SolarTermCalculator.termOn(target)?.term;
      final festival = _festivalFor(target, lunar, term);
      UpcomingInsight? candidate;
      if (festival != null && festival.previewable && festival.title != todayFestival?.title) {
        candidate = UpcomingInsight(
          date: target,
          title: festival.title,
          daysUntil: offset,
          custom: festival.custom,
          isSolarTerm: false,
        );
      } else if (festival == null && term != null) {
        candidate = UpcomingInsight(
          date: target,
          title: term.name,
          daysUntil: offset,
          custom: term.custom,
          isSolarTerm: true,
        );
      }
      if (candidate != null && result.every((e) => e.title != candidate!.title)) {
        result.add(candidate);
      }
    }
    return result;
  }

  static String? _previewText(List<UpcomingInsight> upcoming) {
    if (upcoming.isEmpty) return null;
    final titles = upcoming.map((e) => e.title).toList();
    final String joined;
    if (titles.length == 1) {
      joined = titles[0];
    } else if (titles.length == 2) {
      joined = '${titles[0]}与${titles[1]}';
    } else {
      joined = '${titles.sublist(0, titles.length - 1).join('、')}与${titles.last}';
    }
    return '${joined}将至';
  }

  static String _previewGreeting(String preview, SeasonalTheme theme) {
    switch (theme) {
      case SeasonalTheme.christmas:
        return '$preview，愿灯火与祝福如约而至';
      case SeasonalTheme.lunarNewYear:
        return '$preview，年味渐浓，归期可期';
      case SeasonalTheme.none:
        return '$preview，提前道一声问候';
    }
  }

  static String _termGreeting(SolarTerm term) {
    final afterFirst = term.custom.contains('，')
        ? term.custom.substring(term.custom.indexOf('，') + 1)
        : term.custom;
    final flavor = afterFirst.contains('，')
        ? afterFirst.substring(0, afterFirst.indexOf('，'))
        : afterFirst;
    return '${term.name}已至，$flavor';
  }
}

/// 纯本地天气生活建议引擎（与 Android 版同构）。
class WeatherAdviceEngine {
  WeatherAdviceEngine._();

  static const Set<int> _rainCodes = {
    51, 53, 55, 56, 57, 61, 63, 65, 66, 67, 80, 81, 82,
  };
  static const Set<int> _snowCodes = {71, 73, 75, 77, 85, 86};
  static const Set<int> _thunderCodes = {95, 96, 99};

  static List<String> suggestions(
    WeatherSnapshot? snapshot, {
    DateTime? date,
    int maxSuggestions = 2,
  }) {
    if (snapshot == null) {
      return const ['天气数据暂未更新，出门前看一眼窗外，备件薄外套更稳妥。'];
    }
    if (maxSuggestions <= 0) return const [];
    final now = snapshot.now;
    final targetDate = date ?? DateTime.now();
    WeatherDaily? today;
    for (final d in snapshot.daily) {
      if (d.date.year == targetDate.year &&
          d.date.month == targetDate.month &&
          d.date.day == targetDate.day) {
        today = d;
        break;
      }
    }
    today ??= snapshot.daily.isNotEmpty ? snapshot.daily.first : null;
    final code = now?.weatherCode ?? today?.weatherCode ?? 2;
    final currentTemp = now?.temperature;
    final apparent = now?.apparentTemperature ?? currentTemp;
    final maxTemp = today?.maxTemperature;
    final minTemp = today?.minTemperature;
    final range = (maxTemp != null && minTemp != null && maxTemp >= minTemp)
        ? maxTemp - minTemp
        : null;
    final tempForClothing = currentTemp ??
        ((maxTemp != null && minTemp != null) ? (maxTemp + minTemp) / 2.0 : null);

    final isThunder = _thunderCodes.contains(code);
    final isSnow = _snowCodes.contains(code);
    final isRain = _rainCodes.contains(code) ||
        (now?.precipitation ?? 0) > 0 ||
        (today?.precipitationProbabilityMax ?? 0) >= 40;
    final isHeat = (currentTemp ?? double.negativeInfinity) >= 35 ||
        (apparent ?? double.negativeInfinity) >= 35 ||
        (maxTemp ?? double.negativeInfinity) >= 35;
    final isCold = (currentTemp ?? double.infinity) <= 2 ||
        (apparent ?? double.infinity) <= 0 ||
        (minTemp ?? double.infinity) <= 0;
    final isWindy = (now?.windSpeed ?? 0) >= 8.0;

    final candidates = <(int, String)>[];
    if (isThunder) {
      candidates.add((100, '雷暴大风，尽量避开树下、广告牌和空旷地带，雷雨时先在室内暂避。'));
    } else if (isSnow) {
      final icy = (currentTemp ?? 0) <= 1 || (minTemp ?? 0) <= 0;
      candidates.add((
        90,
        icy
            ? '有雪，带伞并穿防滑鞋，注意路面结冰，慢行不赶路。'
            : '有雪，带伞并穿防滑鞋，留意路面湿滑。',
      ));
    } else if (isRain) {
      candidates.add((85, '有雨，带伞出门；路面湿滑，步行和骑行都慢一点。'));
    }
    if (isHeat) {
      candidates.add((80, '高温天气，穿轻薄透气衣物，遮阳补水，尽量避开正午长时间户外。'));
    }
    if (isCold) {
      candidates.add((75, _clothingForCold(currentTemp, minTemp, apparent)));
    }
    if (range != null && range >= 10) {
      candidates.add((
        70,
        '昼夜温差 ${range.round()}℃，建议叠穿，早晚加件外套，中午方便脱。',
      ));
    }
    if (isWindy) {
      candidates.add((60, '风力较大，穿防风外套，骑行与高空作业注意安全。'));
    }
    if (!isHeat && !isCold && tempForClothing != null) {
      candidates.add((40, _clothingForMild(tempForClothing)));
    }

    candidates.sort((a, b) => b.$1.compareTo(a.$1));
    final result = <String>[];
    for (final candidate in candidates) {
      if (candidate.$2.isNotEmpty && !result.contains(candidate.$2)) {
        result.add(candidate.$2);
        if (result.length >= maxSuggestions) break;
      }
    }
    if (result.isEmpty) {
      result.add(tempForClothing != null
          ? _clothingForMild(tempForClothing)
          : '天气较为平稳，出门前留意温度变化，随身带件薄外套。');
    }
    return result;
  }

  static String _clothingForCold(
    double? currentTemp,
    double? minTemp,
    double? apparent,
  ) {
    final reference = currentTemp ?? minTemp ?? apparent;
    if (reference == null) return '气温较低，穿羽绒服或厚外套，注意防寒保暖。';
    if (reference <= -5) {
      return '严寒，厚羽绒服、帽子、围巾和手套都要备上，减少长时间户外停留。';
    }
    if (reference <= 4) return '气温较低，穿羽绒服或厚外套，护好头颈与手脚。';
    return '早晚偏冷，毛衣加外套，别让温差钻了空子。';
  }

  static String _clothingForMild(double temp) {
    if (temp >= 30) return '天气炎热，短袖等轻薄透气衣物更舒服，注意防晒补水。';
    if (temp >= 24) return '体感偏热，短袖或薄衬衫即可，室内可备一件薄外套。';
    if (temp >= 18) return '温度宜人，薄长袖或针织开衫刚刚好。';
    if (temp >= 12) return '有些凉意，卫衣或夹克更稳妥。';
    if (temp >= 5) return '气温偏低，毛衣加厚外套，早晚别着凉。';
    return '天冷，羽绒服或棉服配好围巾，注意保暖。';
  }
}

