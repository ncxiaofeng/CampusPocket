import 'parcel_rules.dart';

/// 单号检测结果。
class CarrierDetection {
  final String normalizedTrackingNo;
  final String? carrierCode;
  final List<String> candidates;
  final bool requiresPhoneTail4;
  final bool ambiguous;

  const CarrierDetection({
    required this.normalizedTrackingNo,
    this.carrierCode,
    this.candidates = const [],
    this.requiresPhoneTail4 = false,
    this.ambiguous = false,
  });
}

/// 本地单号清洗 + 承运商前缀 / 单号规则识别（纯本地、零网络）。
class CarrierDetector {
  CarrierDetector(this.rules)
      : _prefixRules = rules.carriers
            .map(
              (rule) => MapEntry(
                rule,
                rule.prefixes
                    .map((e) => e.trim().toUpperCase())
                    .where((e) => e.isNotEmpty)
                    .toList()
                  ..sort((a, b) => b.length.compareTo(a.length)),
              ),
            )
            .toList(),
        _patternRules = rules.carriers
            .map(
              (rule) => MapEntry(
                rule,
                rule.patterns
                    .map(_compileRegex)
                    .whereType<RegExp>()
                    .toList(),
              ),
            )
            .toList(),
        _numericRules = rules.carriers
            .map(
              (rule) => MapEntry(
                rule,
                rule.numericPatterns
                    .map(_compileRegex)
                    .whereType<RegExp>()
                    .toList(),
              ),
            )
            .toList(),
        _numericFallback = CarrierDetector.NUMERIC_FALLBACK_CODES
            .map(rules.carrier)
            .whereType<CarrierRule>()
            .toList();

  final ParcelRules rules;
  final List<MapEntry<CarrierRule, List<String>>> _prefixRules;
  final List<MapEntry<CarrierRule, List<RegExp>>> _patternRules;
  final List<MapEntry<CarrierRule, List<RegExp>>> _numericRules;
  final List<CarrierRule> _numericFallback;

  /// 清洗单号：去掉空白、全角空格、中文前后缀与可读分隔符（连字符 / 中点），
  /// 只保留连续字母数字 token。多个 token 时优先带承运商形态的那一个。
  String normalize(String input) {
    var compact = input.trim().toUpperCase();
    compact = compact.replaceAll(RegExp(r'[\s\u3000\u00A0]+'), '');
    compact = compact.replaceAllMapped(
      RegExp(r'([A-Z0-9])[-－—](?=[A-Z0-9])'),
      (m) => m.group(1) ?? '',
    );
    if (compact.isEmpty) return '';
    final tokens = ALNUM_RUN
        .allMatches(compact)
        .map((m) => m.group(0) ?? '')
        .where((t) => t.length >= MIN_TOKEN_LENGTH)
        .toList();
    if (tokens.isEmpty) {
      return compact.replaceAll(NON_ALNUM, '');
    }
    for (final token in tokens) {
      if (_hasCarrierShape(token)) return token;
    }
    if (tokens.isEmpty) return '';
    tokens.sort((a, b) => b.length.compareTo(a.length));
    return tokens.first;
  }

  /// 完整的检测结果。
  CarrierDetection detect(String input) {
    final token = normalize(input);
    if (token.isEmpty) {
      return const CarrierDetection(
        normalizedTrackingNo: '',
        carrierCode: null,
        candidates: [],
      );
    }
    // ① 强前缀
    final prefixRule = _matchPrefix(token);
    if (prefixRule != null) {
      return CarrierDetection(
        normalizedTrackingNo: token,
        carrierCode: prefixRule.code,
        candidates: [prefixRule.code],
        requiresPhoneTail4: prefixRule.requiresPhoneTail4,
        ambiguous: false,
      );
    }
    // ② 带前缀 / 特定格式的完整正则
    final regexRules = _patternRules
        .where((entry) => entry.value.any((regex) => regex.hasMatch(token)))
        .map((entry) => entry.key)
        .toList();
    if (regexRules.isNotEmpty) {
      final codes = regexRules.map((e) => e.code).toSet().toList();
      return CarrierDetection(
        normalizedTrackingNo: token,
        carrierCode: codes.length == 1 ? codes.first : null,
        candidates: codes,
        requiresPhoneTail4: codes.any(
          (code) => rules.carrier(code)?.requiresPhoneTail4 == true,
        ),
        ambiguous: codes.length > 1,
      );
    }
    // ③ 纯数字：候选列表（碰撞时绝不武断认定单一承运商）
    if (isPureDigits(token) && token.length >= NUMERIC_MIN_LENGTH && token.length <= NUMERIC_MAX_LENGTH) {
      final matched = _numericRules
          .where((entry) => entry.value.any((regex) => regex.hasMatch(token)))
          .map((entry) => entry.key)
          .toList();
      final pool = matched.isNotEmpty ? matched : _numericFallback;
      final codes = pool
          .map((e) => e.code)
          .where((e) => e.trim().isNotEmpty)
          .toSet()
          .toList();
      return CarrierDetection(
        normalizedTrackingNo: token,
        carrierCode: codes.length == 1 ? codes.first : null,
        candidates: codes,
        requiresPhoneTail4: codes.any(
          (code) => rules.carrier(code)?.requiresPhoneTail4 == true,
        ),
        ambiguous: codes.length > 1,
      );
    }
    // ④ 未知
    return CarrierDetection(
      normalizedTrackingNo: token,
      carrierCode: null,
      candidates: const [],
      requiresPhoneTail4: false,
      ambiguous: false,
    );
  }

  /// 该承运商查单是否强制手机后 4 位（顺丰）。
  bool requiresPhoneTail4(String? carrierCode) =>
      rules.carrier(carrierCode)?.requiresPhoneTail4 == true;

  /// 该承运商是否建议携带手机后 4 位。
  bool supportsPhoneTail4(String? carrierCode) =>
      rules.carrier(carrierCode)?.supportsPhoneTail4 == true;

  CarrierRule? carrierRule(String? carrierCode) => rules.carrier(carrierCode);

  CarrierRule? _matchPrefix(String token) {
    for (final entry in _prefixRules) {
      for (final prefix in entry.value) {
        if (!token.startsWith(prefix)) continue;
        final rest = token.substring(prefix.length);
        if (rest.length >= PREFIX_MIN_SUFFIX && _isAlnum(rest)) {
          return entry.key;
        }
      }
    }
    return null;
  }

  bool _hasCarrierShape(String token) {
    if (_matchPrefix(token) != null) return true;
    for (final entry in _patternRules) {
      if (entry.value.any((regex) => regex.hasMatch(token))) return true;
    }
    return isPureDigits(token) &&
        token.length >= NUMERIC_MIN_LENGTH &&
        token.length <= NUMERIC_MAX_LENGTH;
  }

  /// 取单号后 4 位（仅字母数字、保序）。
  static String? tail4Of(String? trackingNo) {
    final clean = trackingNo
        ?.trim()
        .toUpperCase()
        .replaceAll(RegExp(r'[^A-Z0-9]'), '');
    if (clean == null || clean.length < 4) return null;
    return clean.substring(clean.length - 4);
  }

  /// 归一化手机后 4 位；不是 4 位数字时返回 null。
  static String? normalizePhoneTail4(String? raw) {
    final digits = raw?.trim().replaceAll(RegExp(r'[^0-9]'), '') ?? '';
    return digits.length == 4 ? digits : null;
  }

  static bool isPureDigits(String value) =>
      value.isNotEmpty && RegExp(r'^[0-9]+$').hasMatch(value);

  static bool _isAlnum(String value) =>
      value.isNotEmpty && RegExp(r'^[A-Za-z0-9]+$').hasMatch(value);

  static RegExp? _compileRegex(String pattern) {
    try {
      return RegExp(pattern, caseSensitive: false);
    } catch (_) {
      return null;
    }
  }

  /// 纯数字 10~15 位才可能是运单号；手机号由调用方在文本场景额外排除。
  static const int NUMERIC_MIN_LENGTH = 10;
  static const int NUMERIC_MAX_LENGTH = 15;

  static const List<String> NUMERIC_FALLBACK_CODES = [
    'ZTO',
    'STO',
    'YD',
    'EMS',
  ];
}

const int MIN_TOKEN_LENGTH = 6;
final RegExp ALNUM_RUN = RegExp('[A-Z0-9]+');
final RegExp NON_ALNUM = RegExp('[^A-Z0-9]');
const int PREFIX_MIN_SUFFIX = 6;
