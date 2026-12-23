import 'dart:collection';

import 'carrier_detector.dart';
import 'parcel_models.dart';
import 'parcel_rules.dart';
import 'station_normalizer.dart';

/// 一条短信 / 通知 / 剪贴板文本里提取出的取件信息。
class ParsedParcelNotice {
  final String? pickupCode;
  final String? stationName;
  final String? stationRawName;
  final String? carrierCode;
  final String? trackingNo;
  final String? trackingTail4;
  final String? phoneTail4;
  final ParcelPlatform platform;
  final bool isPickupReady;

  const ParsedParcelNotice({
    this.pickupCode,
    this.stationName,
    this.stationRawName,
    this.carrierCode,
    this.trackingNo,
    this.trackingTail4,
    this.phoneTail4,
    this.platform = ParcelPlatform.other,
    this.isPickupReady = false,
  });
}

/// 基于外置规则的短信 / 通知 / 剪贴板解析器（与 Android 同构）。
class ParcelTextParser {
  ParcelTextParser(
    this.rules, {
    StationNormalizer? stationNormalizer,
  }) : _normalizer =
            stationNormalizer ?? StationNormalizer(rules.defaultStationAliases);

  final ParcelRules rules;
  final StationNormalizer _normalizer;

  late final CarrierDetector _detector = CarrierDetector(rules);
  late final SmsAndNotificationRules _sms = rules.smsAndNotificationRules;

  late final List<RegExp> _stationRegexes =
      _sms.stationPatterns.map(_compile).whereType<RegExp>().toList();
  late final List<RegExp> _phoneTailRegexes =
      _sms.phoneTailPatterns.map(_compile).whereType<RegExp>().toList();

  late final List<String> _gateKeywords =
      _sms.gateKeywords.map((e) => e.trim()).where((e) => e.isNotEmpty).toList();
  late final List<String> _signalKeywords = _sms.pickupSignalKeywords
      .map((e) => e.trim())
      .where((e) => e.isNotEmpty)
      .toList();
  late final List<String> _rejectKeywords = _sms.rejectKeywords
      .map((e) => e.trim())
      .where((e) => e.isNotEmpty)
      .toList();

  late final List<String> _anchors = _sms.pickupCodeAnchors
      .map((e) => e.trim())
      .where((e) => e.isNotEmpty)
      .toList()
    ..sort((a, b) => b.length.compareTo(a.length));

  late final RegExp? _anchorRegex = _anchors.isEmpty
      ? null
      : RegExp(_anchors.map(RegExp.escape).join('|'));

  /// 解析入口。返回空列表表示「不是取件文本 / 命中拒收词 / 没有可入库信息」。
  List<ParsedParcelNotice> parse(String rawText) {
    final text = _normalizeText(rawText);
    if (text.isEmpty) return const [];
    if (!_passesGate(text)) return const [];

    NotificationTemplate? matchedTemplate;
    for (final template in _sms.templates) {
      if (template.keywords.isNotEmpty &&
          template.keywords.every((k) => _contains(text, k))) {
        matchedTemplate = template;
        break;
      }
    }
    final platform = _resolvePlatform(text, matchedTemplate);

    final trackingToken = _extractTrackingToken(text);
    final detection = trackingToken == null ? null : _detector.detect(trackingToken);
    final namedCarrier = _detectCarrierByName(text);
    final carrierCode = namedCarrier ??
        detection?.carrierCode ??
        (detection?.candidates.length == 1 ? detection!.candidates.first : null) ??
        (matchedTemplate?.carrierCode.trim().isNotEmpty == true
            ? matchedTemplate!.carrierCode.trim()
            : null);
    String? trackingNo;
    if (trackingToken != null && detection != null) {
      if (trackingToken == detection.normalizedTrackingNo &&
          (detection.carrierCode != null || detection.candidates.isNotEmpty)) {
        trackingNo = trackingToken;
      }
    }
    final trackingTail4 = CarrierDetector.tail4Of(trackingNo) ??
        _extractContextTrackingTail4(text);
    final phoneTail4 = _extractPhoneTail4(text);
    final stationRaw = _extractStationRaw(text);
    final normalizedStation =
        stationRaw == null ? '' : _normalizer.normalize(stationRaw);
    final stationName = normalizedStation.isEmpty ? null : normalizedStation;

    final base = ParsedParcelNotice(
      pickupCode: null,
      stationName: stationName,
      stationRawName: stationRaw,
      carrierCode: carrierCode,
      trackingNo: trackingNo,
      trackingTail4: trackingTail4,
      phoneTail4: phoneTail4,
      platform: platform,
      isPickupReady: false,
    );

    final codes = _extractPickupCodes(text);
    if (codes.isNotEmpty) {
      return codes
          .map((code) => _copyNotice(base, pickupCode: code, isPickupReady: true))
          .toList();
    }

    // 没有取件码：仅当「明确到站 + 驿站名」时作为到站通知入库。
    final hasArrival = ARRIVAL_KEYWORDS.any((word) => text.contains(word));
    if (stationName != null && hasArrival && _containsAny(text, _signalKeywords)) {
      return [_copyNotice(base, isPickupReady: true)];
    }
    return const [];
  }

  ParsedParcelNotice? parseSingle(String rawText) {
    final result = parse(rawText);
    return result.isEmpty ? null : result.first;
  }

  ParsedParcelNotice _copyNotice(
    ParsedParcelNotice base, {
    String? pickupCode,
    bool? isPickupReady,
  }) =>
      ParsedParcelNotice(
        pickupCode: pickupCode ?? base.pickupCode,
        stationName: base.stationName,
        stationRawName: base.stationRawName,
        carrierCode: base.carrierCode,
        trackingNo: base.trackingNo,
        trackingTail4: base.trackingTail4,
        phoneTail4: base.phoneTail4,
        platform: base.platform,
        isPickupReady: isPickupReady ?? base.isPickupReady,
      );

  // ------------------------------------------------------------------
  // 闸门
  // ------------------------------------------------------------------

  bool _passesGate(String text) {
    if (_containsAny(text, _rejectKeywords)) return false;
    if (!_containsAny(text, _gateKeywords)) return false;
    if (!_containsAny(text, _signalKeywords)) return false;
    return true;
  }

  bool _containsAny(String text, List<String> keywords) =>
      keywords.any((keyword) => _contains(text, keyword));

  bool _contains(String text, String keyword) =>
      keyword.isNotEmpty &&
      text.toLowerCase().contains(keyword.toLowerCase());

  // ------------------------------------------------------------------
  // 平台 / 承运商 / 单号
  // ------------------------------------------------------------------

  ParcelPlatform _resolvePlatform(
    String text,
    NotificationTemplate? template,
  ) {
    for (final hint in _sms.platformHints) {
      if (hint.keywords.any((k) => k.isNotEmpty && _contains(text, k))) {
        return ParcelPlatform.fromStorage(hint.platform.trim().toUpperCase());
      }
    }
    final raw = template?.platform;
    if (raw != null) {
      final parsed = ParcelPlatform.fromStorage(raw);
      if (parsed != ParcelPlatform.other ||
          raw.trim().toUpperCase() == 'OTHER') {
        return parsed;
      }
    }
    return ParcelPlatform.other;
  }

  String? _detectCarrierByName(String text) {
    for (final carrier in rules.carriers) {
      if (carrier.code.trim().isEmpty) continue;
      if (carrier.nameHints.any(
        (hint) => hint.trim().isNotEmpty && _contains(text, hint),
      )) {
        return carrier.code;
      }
    }
    return null;
  }

  String? _extractTrackingToken(String text) {
    final tokens = <(String, int)>[];
    for (final match in TRACKING_TOKEN.allMatches(text)) {
      final token = (match.group(0) ?? '').toUpperCase();
      if (token.length < 8 || token.length > 20) continue;
      if (MOBILE_PATTERN.hasMatch(token)) continue;
      if (LANDLINE_OR_HOTLINE_PATTERN.hasMatch(token)) continue;
      tokens.add((token, match.start));
    }
    if (tokens.isEmpty) return null;
    // 优先带承运商形态的 token（前缀 / 完整正则），避免先抓到订单号 / 流水号。
    for (final (token, _) in tokens) {
      if (_detector.detect(token).carrierCode != null) return token;
    }
    // 其次：10~15 位纯数字，必须紧跟运单语境并排除订单号 / 取件码等编号。
    for (final (token, start) in tokens) {
      if (CarrierDetector.isPureDigits(token) &&
          _detector.detect(token).candidates.isNotEmpty &&
          _hasTrackingContextBefore(text, start)) {
        return token;
      }
    }
    return null;
  }

  bool _hasTrackingContextBefore(String text, int tokenStart) {
    if (tokenStart <= 0) return false;
    final before = text.substring(
      tokenStart - 14 < 0 ? 0 : tokenStart - 14,
      tokenStart,
    );
    if (NON_TRACKING_NO_PREFIX.hasMatch(before)) return false;
    return TRACKING_CONTEXT_WORDS.any((word) => before.contains(word));
  }

  String? _extractContextTrackingTail4(String text) {
    for (final regex in TRACKING_TAIL_CONTEXT) {
      final match = regex.firstMatch(text);
      final value = match?.group(1)?.trim() ?? '';
      if (value.length == 4 && _isAsciiAlnum(value)) {
        return value.toUpperCase();
      }
    }
    return null;
  }

  String? _extractPhoneTail4(String text) {
    for (final regex in _phoneTailRegexes) {
      final value = regex.firstMatch(text)?.group(1) ?? '';
      if (value.length == 4 && RegExp(r'^[0-9]{4}$').hasMatch(value)) {
        return value;
      }
    }
    return null;
  }

  // ------------------------------------------------------------------
  // 驿站名
  // ------------------------------------------------------------------

  String? _extractStationRaw(String text) {
    String? bestRaw;
    var bestScore = -1;
    for (final regex in _stationRegexes) {
      var examined = 0;
      for (final match in regex.allMatches(text)) {
        if (++examined > MAX_STATION_CANDIDATES) break;
        final raw = _sanitizeStationRaw(match.group(1) ?? '');
        if (raw.length < 2) continue;
        final normalizedLength = _normalizer.normalize(raw).length;
        final score = normalizedLength * 100 + raw.length;
        if (score > bestScore) {
          bestScore = score;
          bestRaw = raw;
        }
      }
    }
    return bestRaw;
  }

  String _sanitizeStationRaw(String raw) {
    var s = raw.trim();
    var changed = true;
    var guard = 0;
    while (changed && guard < 6) {
      changed = false;
      guard += 1;
      for (final marker in STATION_MARKERS) {
        final index = s.lastIndexOf(marker);
        if (index < 0) continue;
        final rest = s.substring(index + marker.length).trim();
        if (rest.length >= 2 && rest != s) {
          s = rest;
          changed = true;
        }
      }
    }
    return _trimChars(s, STATION_TRIM_CHARS);
  }

  // ------------------------------------------------------------------
  // 取件码
  // ------------------------------------------------------------------

  List<String> _extractPickupCodes(String text) {
    final regex = _anchorRegex;
    if (regex == null) return const [];
    final result = LinkedHashSet<String>();
    var consumedUntil = -1;
    for (final match in regex.allMatches(text)) {
      if (match.start < consumedUntil) continue;
      final scan = _scanCodesAfterAnchor(text, match.end);
      if (scan.codes.isEmpty) continue;
      result.addAll(scan.codes);
      if (scan.endExclusive > consumedUntil) consumedUntil = scan.endExclusive;
    }
    return result.toList();
  }

  _CodeScan _scanCodesAfterAnchor(String text, int anchorEnd) {
    var pos = _skipAnchorConnectors(text, anchorEnd);
    final codes = <String>[];
    var end = pos;
    while (pos < text.length) {
      final match = CODE_TOKEN.matchAsPrefix(text, pos);
      if (match == null) break;
      if (match.start != pos) break;
      if (match.end < text.length && _isAsciiAlnum(text[match.end])) break;
      if (pos > 0 && _isAsciiAlnum(text[pos - 1])) break;
      final code = (match.group(0) ?? '').toUpperCase();
      if (!_isValidPickupCode(code)) break;
      codes.add(code);
      end = match.end;
      final next = _skipListSeparators(text, end);
      if (next == end) break;
      pos = next;
    }
    return _CodeScan(codes, end);
  }

  int _skipAnchorConnectors(String text, int start) {
    var i = start;
    var guard = 0;
    while (i < text.length && guard < 24) {
      final ch = text[i];
      if (_isWhitespace(ch) || ANCHOR_SEPARATORS.contains(ch)) {
        i += 1;
        guard += 1;
        continue;
      }
      final connector = CONNECTORS.cast<String?>().firstWhere(
            (word) => _regionMatchesAt(text, i, word!),
            orElse: () => null,
          );
      if (connector != null) {
        i += connector.length;
        guard += connector.length;
        continue;
      }
      final nestedAnchor = _anchors.cast<String?>().firstWhere(
            (word) => _regionMatchesAt(text, i, word!),
            orElse: () => null,
          );
      if (nestedAnchor != null) {
        i += nestedAnchor.length;
        guard += nestedAnchor.length;
        continue;
      }
      break;
    }
    return i;
  }

  int _skipListSeparators(String text, int start) {
    var i = start;
    var guard = 0;
    while (i < text.length && guard < 12) {
      final ch = text[i];
      if (_isWhitespace(ch) || LIST_SEPARATORS.contains(ch)) {
        i += 1;
        guard += 1;
        continue;
      }
      final connector = LIST_CONNECTORS.cast<String?>().firstWhere(
            (word) => _regionMatchesAt(text, i, word!),
            orElse: () => null,
          );
      if (connector != null) {
        i += connector.length;
        guard += connector.length;
        continue;
      }
      break;
    }
    return i;
  }

  bool _regionMatchesAt(String text, int start, String word) {
    final end = start + word.length;
    if (end > text.length) return false;
    return text.substring(start, end) == word;
  }

  /// 取件码合法性（防误报的核心）。
  bool _isValidPickupCode(String code) {
    if (code.length < 4 || code.length > 16) return false;
    if (!RegExp(r'[0-9]').hasMatch(code)) return false;
    if (!code.contains('-')) {
      if (!RegExp(r'^[0-9]+$').hasMatch(code)) return false;
      return code.length >= 6 && code.length <= 8;
    }
    final segments = code.split('-');
    if (segments.length < 2 || segments.length > 4) return false;
    for (final segment in segments) {
      if (segment.isEmpty) return false;
      if (segment.length > 6) return false;
      if (!_isAsciiAlnum(segment)) return false;
    }
    if (segments.every((s) => RegExp(r'^[0-9]+$').hasMatch(s))) {
      // 日期：YYYY-M(M)-D(D)
      if (segments[0].length == 4 &&
          segments[1].length <= 2 &&
          segments.length > 2 &&
          segments[2].length <= 2) {
        return false;
      }
      // 400 / 800 热线、固话区号
      if (segments[0].length == 3 &&
          segments.length > 1 &&
          (segments[1].length == 3 || segments[1].length == 4)) {
        return false;
      }
      final digitCount =
          segments.fold<int>(0, (sum, s) => sum + s.length);
      if (digitCount < 3) return false;
    }
    return true;
  }

  // ------------------------------------------------------------------
  // 文本规范化
  // ------------------------------------------------------------------

  String _normalizeText(String raw) {
    if (raw.trim().isEmpty) return '';
    final buffer = StringBuffer();
    for (final rune in raw.runes) {
      if (rune >= 0xFF01 && rune <= 0xFF5E) {
        buffer.writeCharCode(rune - 0xFEE0);
      } else if (rune == 0x3000 || rune == 0x00A0) {
        buffer.write(' ');
      } else {
        buffer.writeCharCode(rune);
      }
    }
    return buffer
        .toString()
        .replaceAll(RegExp(r'[ \t]+'), ' ')
        .trim();
  }

  static bool _isWhitespace(String ch) =>
      ch == ' ' ||
      ch == '\n' ||
      ch == '\r' ||
      ch == '\t' ||
      ch == '\u3000' ||
      ch == '\u00A0';

  static bool _isAsciiAlnum(String value) =>
      value.isNotEmpty && RegExp(r'^[A-Za-z0-9]+$').hasMatch(value);

  static String _trimChars(String value, String chars) {
    var start = 0;
    var end = value.length;
    while (start < end && chars.contains(value[start])) {
      start++;
    }
    while (end > start && chars.contains(value[end - 1])) {
      end--;
    }
    return value.substring(start, end);
  }

  static RegExp? _compile(String pattern) {
    try {
      return RegExp(pattern, caseSensitive: false);
    } catch (_) {
      return null;
    }
  }
}

class _CodeScan {
  final List<String> codes;
  final int endExclusive;

  const _CodeScan(this.codes, this.endExclusive);
}

const int MAX_STATION_CANDIDATES = 24;
const String STATION_TRIM_CHARS = ',，。.；;:：!！?？、【】[]（）()';
const List<String> STATION_MARKERS = [
  '请到', '请至', '请前往', '前往', '已到达', '已到', '到达', '到', '至',
  '位于', '地址', '地点', '位置', '存入', '存放至', '放至', '放在', '在',
  '您的', '你的', '您', '请', '的',
];
const List<String> ARRIVAL_KEYWORDS = [
  '已到', '到达', '到站', '到件', '已入库', '入库', '待取', '请取', '取件', '取货', '提货', '领取', '存入'
];
const List<String> CONNECTORS = [
  '已送达', '已生成', '已发放', '已发送', '已下发', '已到达', '如下', '请查收', '查收',
  '为', '是', '请', '凭', '您', '你', '的'
];
const List<String> LIST_CONNECTORS = ['以及', '和', '及', '或', '与'];
const List<String> ANCHOR_SEPARATORS = [
  ':', '：', ',', '，', ';', '；', '、', '。', '.', '【', '】', '[', ']', '（', '(', '）', ')', ' ', '\n', '\r', '\t'
];
const List<String> LIST_SEPARATORS = [
  '、', ',', '，', ';', '；', '/', '+', '&', ' ', '\n', '\r', '\t'
];

final RegExp TRACKING_TOKEN = RegExp('[A-Za-z0-9]{8,20}');
final RegExp MOBILE_PATTERN = RegExp(r'^(?:\+?86)?1[3-9]\d{9}$');
final RegExp LANDLINE_OR_HOTLINE_PATTERN = RegExp(
  r'^(?:0\d{2,3}\d{7,8}|400\d{7}|800\d{7}|95\d{3,5})$',
);
const List<String> TRACKING_CONTEXT_WORDS = [
  '运单', '单号', '物流', '快递', '包裹', '快件', '邮包'
];
final RegExp NON_TRACKING_NO_PREFIX = RegExp(
  r'(?:订单号|订单编号|订单|流水号|交易号|取件码|取货码|验证码|编号|会员号|房间号)[：:\s]*$',
);
final List<RegExp> TRACKING_TAIL_CONTEXT = [
  RegExp(
    r'(?:运单号|快递单号|物流单号|单号)(?:后4位|后四位|尾号|末4位)[：:为是\s]*([A-Za-z0-9]{4})(?![A-Za-z0-9])',
    caseSensitive: false,
  ),
  RegExp(
    r'(?:运单号|快递单号|物流单号)[：:为是\s]*[*＊xX]{2,}([A-Za-z0-9]{4})(?![A-Za-z0-9])',
    caseSensitive: false,
  ),
];
final RegExp CODE_TOKEN = RegExp(
  r'[A-Za-z0-9]{1,6}(?:-[A-Za-z0-9]{1,6}){1,3}|[0-9]{6,8}',
);
