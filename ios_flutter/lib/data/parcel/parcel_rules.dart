import 'dart:convert';

import 'parcel_rules_data.dart';

/// 电商 / 驿站 App 的 H5 入口与拉起 scheme 规则。
class ParcelProviderRule {
  final String key;
  final String displayName;
  final String platform;
  final String entryUrl;
  final List<String> alternateEntryUrls;
  final List<String> fallbackSchemes;

  /// 禁止「自动跳转」的 scheme；用户手动点击之外一律不拉起，避免被 App 劫持返回首页。
  final List<String> blockedAutoSchemes;

  /// 可选 CSS 注入：默认空串，不隐藏任何页面内容。
  /// 仅保留外置字段供未来通过精准选择器热更新；禁止使用 `[class*="download"]` / `header`
  /// 这类宽泛通配符，避免把淘宝弹窗正文隐藏成空壳白条。
  final String injectCss;

  const ParcelProviderRule({
    this.key = '',
    this.displayName = '',
    this.platform = 'OTHER',
    this.entryUrl = '',
    this.alternateEntryUrls = const [],
    this.fallbackSchemes = const [],
    this.blockedAutoSchemes = const [],
    this.injectCss = '',
  });

  factory ParcelProviderRule.fromJson(Map<String, dynamic> json) =>
      ParcelProviderRule(
        key: _str(json['key']),
        displayName: _str(json['displayName']),
        platform: _str(json['platform'], 'OTHER'),
        entryUrl: _str(json['entryUrl']),
        alternateEntryUrls: _strList(json['alternateEntryUrls']),
        fallbackSchemes: _strList(json['fallbackSchemes']),
        blockedAutoSchemes: _strList(json['blockedAutoSchemes']),
        injectCss: _str(json['injectCss']),
      );

  /// 该 scheme 是否被禁止自动拉起（按 scheme 前缀判断）。
  bool isAutoBlocked(String schemeUrl) {
    final trimmed = schemeUrl.trim();
    final index = trimmed.indexOf(':');
    if (index <= 0) return true;
    final scheme = trimmed.substring(0, index).trim().toLowerCase();
    if (scheme.isEmpty) return true;
    return blockedAutoSchemes.any((e) => e.trim().toLowerCase() == scheme);
  }
}

/// 承运商前缀 / 单号校验 / 查单编码规则。
class CarrierRule {
  final String code;
  final String name;
  final String kuaidi100Code;
  final List<String> prefixes;

  /// 带前缀单号的完整正则（如 `^SF\d{10,15}$`）。
  final List<String> patterns;

  /// 纯数字单号的候选正则（用于中通 / 申通 / 韵达 / 邮政等）。
  final List<String> numericPatterns;

  /// 短信 / 通知里的承运商名称关键词（按规则顺序匹配）。
  final List<String> nameHints;

  /// 查单是否强制需要收件手机后 4 位（顺丰）。
  final bool requiresPhoneTail4;

  /// 公开查单接口是否支持 / 建议携带手机后 4 位（顺丰、中通等）。
  final bool supportsPhoneTail4;

  const CarrierRule({
    this.code = '',
    this.name = '',
    this.kuaidi100Code = '',
    this.prefixes = const [],
    this.patterns = const [],
    this.numericPatterns = const [],
    this.nameHints = const [],
    this.requiresPhoneTail4 = false,
    this.supportsPhoneTail4 = false,
  });

  factory CarrierRule.fromJson(Map<String, dynamic> json) => CarrierRule(
        code: _str(json['code']),
        name: _str(json['name']),
        kuaidi100Code: _str(json['kuaidi100Code']),
        prefixes: _strList(json['prefixes']),
        patterns: _strList(json['patterns']),
        numericPatterns: _strList(json['numericPatterns']),
        nameHints: _strList(json['nameHints']),
        requiresPhoneTail4: json['requiresPhoneTail4'] == true,
        supportsPhoneTail4: json['supportsPhoneTail4'] == true,
      );
}

class PlatformHint {
  final String platform;
  final List<String> keywords;

  const PlatformHint({this.platform = 'OTHER', this.keywords = const []});

  factory PlatformHint.fromJson(Map<String, dynamic> json) => PlatformHint(
        platform: _str(json['platform'], 'OTHER'),
        keywords: _strList(json['keywords']),
      );
}

class NotificationTemplate {
  final String id;
  final String summary;
  final String platform;
  final String carrierCode;

  /// 关键词全部命中才视为该模板（AND 语义）。
  final List<String> keywords;

  const NotificationTemplate({
    this.id = '',
    this.summary = '',
    this.platform = 'OTHER',
    this.carrierCode = '',
    this.keywords = const [],
  });

  factory NotificationTemplate.fromJson(Map<String, dynamic> json) =>
      NotificationTemplate(
        id: _str(json['id']),
        summary: _str(json['summary']),
        platform: _str(json['platform'], 'OTHER'),
        carrierCode: _str(json['carrierCode']),
        keywords: _strList(json['keywords']),
      );
}

class SmsAndNotificationRules {
  final List<String> gateKeywords;
  final List<String> pickupSignalKeywords;
  final List<String> rejectKeywords;
  final List<String> pickupCodeAnchors;
  final List<String> phoneTailPatterns;
  final List<String> stationPatterns;
  final List<PlatformHint> platformHints;
  final List<NotificationTemplate> templates;

  const SmsAndNotificationRules({
    this.gateKeywords = const [],
    this.pickupSignalKeywords = const [],
    this.rejectKeywords = const [],
    this.pickupCodeAnchors = const [],
    this.phoneTailPatterns = const [],
    this.stationPatterns = const [],
    this.platformHints = const [],
    this.templates = const [],
  });

  factory SmsAndNotificationRules.fromJson(Map<String, dynamic> json) =>
      SmsAndNotificationRules(
        gateKeywords: _strList(json['gateKeywords']),
        pickupSignalKeywords: _strList(json['pickupSignalKeywords']),
        rejectKeywords: _strList(json['rejectKeywords']),
        pickupCodeAnchors: _strList(json['pickupCodeAnchors']),
        phoneTailPatterns: _strList(json['phoneTailPatterns']),
        stationPatterns: _strList(json['stationPatterns']),
        platformHints: _mapList(json['platformHints'])
            .map(PlatformHint.fromJson)
            .toList(),
        templates: _mapList(json['templates'])
            .map(NotificationTemplate.fromJson)
            .toList(),
      );
}

class StationKeywordAlias {
  final String canonical;
  final List<String> keywords;

  const StationKeywordAlias({this.canonical = '', this.keywords = const []});

  factory StationKeywordAlias.fromJson(Map<String, dynamic> json) =>
      StationKeywordAlias(
        canonical: _str(json['canonical']),
        keywords: _strList(json['keywords']),
      );
}

class StationTextReplacement {
  final String from;
  final String to;

  const StationTextReplacement({this.from = '', this.to = ''});

  factory StationTextReplacement.fromJson(Map<String, dynamic> json) =>
      StationTextReplacement(from: _str(json['from']), to: _str(json['to']));
}

class StationAliasRules {
  final List<String> stripPrefixPatterns;
  final List<String> stripNoisePatterns;
  final List<StationKeywordAlias> brandAliases;
  final List<StationKeywordAlias> locationAliases;
  final List<StationTextReplacement> canonicalAliases;

  const StationAliasRules({
    this.stripPrefixPatterns = const [],
    this.stripNoisePatterns = const [],
    this.brandAliases = const [],
    this.locationAliases = const [],
    this.canonicalAliases = const [],
  });

  factory StationAliasRules.fromJson(Map<String, dynamic> json) =>
      StationAliasRules(
        stripPrefixPatterns: _strList(json['stripPrefixPatterns']),
        stripNoisePatterns: _strList(json['stripNoisePatterns']),
        brandAliases: _mapList(json['brandAliases'])
            .map(StationKeywordAlias.fromJson)
            .toList(),
        locationAliases: _mapList(json['locationAliases'])
            .map(StationKeywordAlias.fromJson)
            .toList(),
        canonicalAliases: _mapList(json['canonicalAliases'])
            .map(StationTextReplacement.fromJson)
            .toList(),
      );
}

/// 快递取件聚合引擎的外置规则模型。
///
/// 数据源与 Android 保持一致：内置 [defaultParcelRulesJson]（同一份
/// `parcel_rules.json`），可叠加一份覆盖 JSON，解析失败自动回退内置规则。
class ParcelRules {
  final int schemaVersion;
  final String updatedAt;
  final Map<String, ParcelProviderRule> providers;
  final List<CarrierRule> carriers;
  final SmsAndNotificationRules smsAndNotificationRules;
  final StationAliasRules defaultStationAliases;

  const ParcelRules({
    this.schemaVersion = 0,
    this.updatedAt = '',
    this.providers = const {},
    this.carriers = const [],
    this.smsAndNotificationRules = const SmsAndNotificationRules(),
    this.defaultStationAliases = const StationAliasRules(),
  });

  factory ParcelRules.fromJson(Map<String, dynamic> json) => ParcelRules(
        schemaVersion: (json['schemaVersion'] as num?)?.toInt() ?? 0,
        updatedAt: _str(json['updatedAt']),
        providers: {
          for (final entry in _mapOfMaps(json['providers']).entries)
            entry.key: ParcelProviderRule.fromJson(entry.value),
        },
        carriers:
            _mapList(json['carriers']).map(CarrierRule.fromJson).toList(),
        smsAndNotificationRules: json['smsAndNotificationRules'] is Map
            ? SmsAndNotificationRules.fromJson(
                Map<String, dynamic>.from(
                  json['smsAndNotificationRules'] as Map,
                ),
              )
            : const SmsAndNotificationRules(),
        defaultStationAliases: json['defaultStationAliases'] is Map
            ? StationAliasRules.fromJson(
                Map<String, dynamic>.from(
                  json['defaultStationAliases'] as Map,
                ),
              )
            : const StationAliasRules(),
      );

  /// 按 key 取电商平台入口规则（淘宝/菜鸟、拼多多）。
  ParcelProviderRule? provider(String key) => providers[key];

  /// 按内部承运商编码取规则；大小写不敏感。
  CarrierRule? carrier(String? code) {
    final normalized = code?.trim().toUpperCase() ?? '';
    if (normalized.isEmpty) return null;
    for (final rule in carriers) {
      if (rule.code.toUpperCase() == normalized) return rule;
    }
    return null;
  }

  /// 快递100 的承运商编码（拿不到时退回内部编码的小写形式）。
  String kuaidi100Code(String? carrierCode) {
    final rule = carrier(carrierCode);
    if (rule == null) return carrierCode?.trim().toLowerCase() ?? '';
    return rule.kuaidi100Code.trim().isNotEmpty
        ? rule.kuaidi100Code
        : rule.code.toLowerCase();
  }

  /// 反向找快递100 comCode → 内部编码（供自动识别响应映射）。
  CarrierRule? carrierByKuaidi100Code(String comCode) {
    final normalized = comCode.trim().toLowerCase();
    if (normalized.isEmpty) return null;
    for (final rule in carriers) {
      if (rule.kuaidi100Code.toLowerCase() == normalized) return rule;
    }
    return null;
  }

  /// 规则可用性：至少含一个平台入口与一家承运商。
  bool isUsable() => providers.isNotEmpty && carriers.isNotEmpty;

  /// 严格解析一段规则 JSON；语法错误或结构损坏抛 [FormatException]。
  static ParcelRules parse(String json) {
    if (json.trim().isEmpty) {
      throw const FormatException('parcel rules json is blank');
    }
    final Object? decoded;
    try {
      decoded = jsonDecode(json);
    } catch (e) {
      throw FormatException('parcel rules json is malformed', e);
    }
    if (decoded is! Map) {
      throw const FormatException('parcel rules json is not an object');
    }
    final parsed = ParcelRules.fromJson(Map<String, dynamic>.from(decoded));
    if (!parsed.isUsable()) {
      throw const FormatException('parcel rules json misses providers/carriers');
    }
    return parsed;
  }

  /// 纯函数：按「覆盖文本 → 内置文本 → 空规则」的优先级解析，便于单测。
  static ParcelRules resolve({
    String? defaultJson,
    String? overrideJson,
  }) {
    final override = _tryParse(overrideJson);
    if (override != null) return override;
    final fallback = _tryParse(defaultJson ?? defaultParcelRulesJson);
    return fallback ?? const ParcelRules();
  }

  /// 当前生效的默认规则（内置与 Android 同源的规则文件）。
  static final ParcelRules defaults =
      resolve(defaultJson: defaultParcelRulesJson);

  static ParcelRules? _tryParse(String? text) {
    if (text == null || text.trim().isEmpty) return null;
    try {
      return parse(text);
    } catch (_) {
      return null;
    }
  }
}

String _str(Object? value, [String fallback = '']) =>
    value == null ? fallback : value.toString();

List<String> _strList(Object? value) {
  if (value is List) {
    return value
        .map((e) => e?.toString() ?? '')
        .where((e) => e.isNotEmpty)
        .toList();
  }
  return const [];
}

List<Map<String, dynamic>> _mapList(Object? value) {
  if (value is! List) return const [];
  final result = <Map<String, dynamic>>[];
  for (final item in value) {
    if (item is Map) result.add(Map<String, dynamic>.from(item));
  }
  return result;
}

Map<String, Map<String, dynamic>> _mapOfMaps(Object? value) {
  if (value is! Map) return const {};
  final result = <String, Map<String, dynamic>>{};
  for (final entry in value.entries) {
    final raw = entry.value;
    if (raw is Map) {
      result[entry.key.toString()] = Map<String, dynamic>.from(raw);
    }
  }
  return result;
}
