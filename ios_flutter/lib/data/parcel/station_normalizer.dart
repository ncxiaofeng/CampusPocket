import 'parcel_rules.dart';

/// 驿站名归一化器：内置东华理工常见驿站清洗规则 + 用户自定义别名覆盖。
///
/// 处理管线与 Android `StationNormalizer` 保持一致：
/// 全角转半角 → 去括号 / 标点 / 空白并大写 → 剥离省市前缀 → 剥离学校与门店噪声 →
/// 整串替换 → 品牌 + 地点重组 → 用户别名覆盖。
class StationNormalizer {
  StationNormalizer(
    this.rules, {
    Map<String, String> userAliases = const {},
  }) : _userAliasMap = _buildUserAliasMap(userAliases) {
    _userAliasEntries = _userAliasMap.entries.toList()
      ..sort((a, b) => b.key.length.compareTo(a.key.length));
  }

  final StationAliasRules rules;
  final Map<String, String> _userAliasMap;
  late final List<MapEntry<String, String>> _userAliasEntries;

  List<RegExp> get _prefixRegexes => _compileAll(rules.stripPrefixPatterns);
  List<RegExp> get _noiseRegexes => _compileAll(rules.stripNoisePatterns);

  static final Map<int, List<RegExp>> _compileCache = {};

  static List<RegExp> _compileAll(List<String> patterns) {
    final key = patterns.hashCode;
    final cached = _compileCache[key];
    if (cached != null) return cached;
    final compiled = <RegExp>[];
    for (final pattern in patterns) {
      try {
        compiled.add(RegExp(pattern, caseSensitive: false));
      } catch (_) {
        // 单条规则损坏只跳过该条，绝不影响其它规则。
      }
    }
    _compileCache[key] = compiled;
    return compiled;
  }

  static Map<String, String> _buildUserAliasMap(Map<String, String> aliases) {
    final map = <String, String>{};
    for (final entry in aliases.entries) {
      final key = cleanText(entry.key);
      final value = entry.value.trim();
      if (key.isNotEmpty && value.isNotEmpty) map[key] = value;
    }
    return map;
  }

  /// 归一化入口：返回 canonical 驿站名；空白输入返回空串。
  String normalize(String? raw) {
    if (raw == null || raw.trim().isEmpty) return '';
    var s = cleanText(raw);
    if (s.isEmpty) return '';

    // 省 / 市 / 区前缀：最多连剥 3 层。
    for (var i = 0; i < 3; i++) {
      final next = _stripPrefixOnce(s);
      if (next == s) break;
      s = next;
    }
    for (final regex in _noiseRegexes) {
      s = s.replaceAll(regex, '');
    }
    if (s.isEmpty) return '';
    for (final replacement in rules.canonicalAliases) {
      if (replacement.from.trim().isEmpty || replacement.to.trim().isEmpty) {
        continue;
      }
      s = s.replaceAll(replacement.from, replacement.to);
    }

    StationKeywordAlias? brand;
    for (final alias in rules.brandAliases) {
      if (alias.canonical.trim().isEmpty) continue;
      if (alias.keywords.any((k) => k.isNotEmpty && s.contains(k))) {
        brand = alias;
        break;
      }
    }
    StationKeywordAlias? location;
    for (final alias in rules.locationAliases) {
      if (alias.canonical.trim().isEmpty) continue;
      if (alias.keywords.any((k) => k.isNotEmpty && s.contains(k))) {
        location = alias;
        break;
      }
    }

    String builtin;
    if (brand != null && location != null) {
      builtin = location.canonical + brand.canonical;
    } else if (brand != null) {
      final matched = brand.keywords
          .where((k) => k.isNotEmpty && s.contains(k))
          .fold<String>('', (best, k) => k.length > best.length ? k : best);
      if (s == matched ||
          s == brand.canonical ||
          s == cleanText(brand.canonical)) {
        builtin = brand.canonical;
      } else {
        builtin = s;
      }
    } else {
      builtin = s;
    }

    return _applyUserAliases(s, builtin);
  }

  /// 两个驿站名是否应视为同一驿站：任一为空视为兼容（缺字段可由合并器补齐）。
  bool stationsCompatible(String? a, String? b) {
    final left = a == null ? '' : normalize(a);
    final right = b == null ? '' : normalize(b);
    if (left.isEmpty || right.isEmpty) return true;
    return left == right;
  }

  /// 生成带自定义别名覆盖的新实例（用户别名表变化后重建）。
  StationNormalizer withUserAliases(Map<String, String> userAliases) =>
      StationNormalizer(rules, userAliases: userAliases);

  String _applyUserAliases(String cleaned, String builtin) {
    if (_userAliasMap.isEmpty) return builtin;
    final builtinKey = cleanText(builtin);
    final directCleaned = _userAliasMap[cleaned];
    if (directCleaned != null) return directCleaned;
    final directBuiltin = _userAliasMap[builtinKey];
    if (directBuiltin != null) return directBuiltin;
    for (final entry in _userAliasEntries) {
      if (entry.key.length >= 2 &&
          (cleaned.contains(entry.key) || builtin.contains(entry.key))) {
        return entry.value;
      }
    }
    return builtin;
  }

  String _stripPrefixOnce(String value) {
    for (final regex in _prefixRegexes) {
      final match = regex.firstMatch(value);
      if (match == null) continue;
      if (match.start != 0 || match.group(0)?.isEmpty != false) continue;
      final rest = value.substring(match.end);
      if (rest.isNotEmpty) return rest;
    }
    return value;
  }

  /// 文本清洗（alias key 与站名共用）：全角 → 半角、去括号字符（保留内容）、
  /// 去标点与空白、ASCII 大写。
  static String cleanText(String raw) {
    final buffer = StringBuffer();
    for (final rune in raw.trim().runes) {
      var ch = String.fromCharCode(rune);
      final code = rune;
      if (code >= 0xFF01 && code <= 0xFF5E) {
        ch = String.fromCharCode(code - 0xFEE0);
      } else if (code == 0x3000 || code == 0x00A0) {
        ch = ' ';
      }
      if (ch.trim().isNotEmpty) buffer.write(ch);
    }
    var s = buffer.toString();
    s = s.replaceAll(RegExp(r'[()（）\[\]【】［］{}｛｝〔〕]'), '');
    s = s.replaceAll(
      RegExp(r'''[,，.。;；:：!！?？"'“”‘’、·•・\-_/\\|#~`]+'''),
      '',
    );
    return s.toUpperCase();
  }
}
