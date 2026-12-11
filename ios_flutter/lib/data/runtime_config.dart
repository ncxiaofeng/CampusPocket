import 'dart:convert';

import 'secure_vault.dart';

/// 运行期第三方参数配置（绝不内置在 IPA 或公开代码中，仅保存在本机 Keychain）。
///
/// 获取方式：`cp_claim` v2「从官网安全获取配置」（见 `claim_client.dart`）
/// 或手动粘贴 `key=value`。旧版 COS 预签名 `cp_claim` v1 解析与 DELETE 已彻底移除。
class RuntimeConfig {
  final String electricityOperatorPwd;
  final String ujingHmacKey;
  final String huilifeAppSignSalt;
  final Set<String> sealedFields;

  const RuntimeConfig({
    this.electricityOperatorPwd = '',
    this.ujingHmacKey = '',
    this.huilifeAppSignSalt = '',
    this.sealedFields = const {},
  });

  bool get hasElectricity => electricityOperatorPwd.trim().isNotEmpty;
  bool get hasUjing => ujingHmacKey.trim().isNotEmpty;
  bool get hasHuiLife => huilifeAppSignSalt.trim().isNotEmpty;

  bool isSealed(String shortKey) => sealedFields.contains(shortKey);

  RuntimeConfig copyWith({
    String? electricityOperatorPwd,
    String? ujingHmacKey,
    String? huilifeAppSignSalt,
    Set<String>? sealedFields,
  }) =>
      RuntimeConfig(
        electricityOperatorPwd:
            electricityOperatorPwd ?? this.electricityOperatorPwd,
        ujingHmacKey: ujingHmacKey ?? this.ujingHmacKey,
        huilifeAppSignSalt: huilifeAppSignSalt ?? this.huilifeAppSignSalt,
        sealedFields: sealedFields ?? this.sealedFields,
      );
}

class RuntimeConfigStore {
  RuntimeConfigStore(this._vault);

  static const String _kStorageKey = 'cp_runtime_config_v1';

  final SecureVault _vault;
  RuntimeConfig _cached = const RuntimeConfig();
  bool _loaded = false;

  RuntimeConfig get current => _cached;

  Future<RuntimeConfig> load() async {
    if (_loaded) return _cached;
    _loaded = true;
    final raw = await _vault.read(_kStorageKey);
    if (raw == null || raw.trim().isEmpty) return _cached;
    try {
      final map = jsonDecode(raw) as Map<String, dynamic>;
      final sealed = '${map['sealed'] ?? ''}'
          .split(',')
          .map((e) => e.trim())
          .where((e) => e.isNotEmpty)
          .toSet();
      _cached = RuntimeConfig(
        electricityOperatorPwd: '${map['e'] ?? ''}',
        ujingHmacKey: '${map['u'] ?? ''}',
        huilifeAppSignSalt: '${map['h'] ?? ''}',
        sealedFields: sealed,
      );
    } catch (_) {
      _cached = const RuntimeConfig();
    }
    return _cached;
  }

  Future<void> update(RuntimeConfig config) async {
    final normalizedSealed = <String>{
      if (config.sealedFields.contains('e') && config.hasElectricity) 'e',
      if (config.sealedFields.contains('u') && config.hasUjing) 'u',
      if (config.sealedFields.contains('h') && config.hasHuiLife) 'h',
    };
    _cached = config.copyWith(sealedFields: normalizedSealed);
    _loaded = true;
    await _vault.write(
      _kStorageKey,
      jsonEncode({
        'e': _cached.electricityOperatorPwd,
        'u': _cached.ujingHmacKey,
        'h': _cached.huilifeAppSignSalt,
        'sealed': normalizedSealed.join(','),
      }),
    );
  }

  Future<void> clear() async {
    _cached = const RuntimeConfig();
    _loaded = true;
    await _vault.delete(_kStorageKey);
  }
}

/// 解析三行 `key=value` 或 JSON `{"e","u","h"}` 批量配置文本。
///
/// 只处理本地明文粘贴；远程配置码走 `cp_claim` v2，不再在这里出现。
class RuntimeConfigTextParser {
  static const String keyElectricity = 'electricity.operator.pwd';
  static const String keyUjing = 'ujing.hmac.key';
  static const String keyHuiLife = 'huilife.app.sign.salt';

  static Map<String, String> parse(String text) {
    final trimmed = text.trim();
    if (trimmed.isEmpty) return const {};
    if (trimmed.startsWith('{')) return _parseJson(trimmed);
    return _parseLines(trimmed);
  }

  static Map<String, String> _parseLines(String text) {
    final values = <String, String>{};
    for (final line in const LineSplitter().convert(text)) {
      final idx = line.indexOf('=');
      if (idx <= 0) continue;
      final key = _canonical(line.substring(0, idx).trim());
      final val = line.substring(idx + 1).trim();
      if (key != null && val.isNotEmpty) values[key] = val;
    }
    return values;
  }

  static Map<String, String> _parseJson(String text) {
    try {
      final obj = jsonDecode(text);
      if (obj is! Map<String, dynamic>) return const {};
      final values = <String, String>{};
      obj.forEach((rawKey, rawVal) {
        if (rawVal == null || rawVal is Map || rawVal is List) return;
        final key = _canonical(rawKey.trim());
        final val = rawVal.toString().trim();
        if (key != null && val.isNotEmpty) values[key] = val;
      });
      return values;
    } catch (_) {
      return const {};
    }
  }

  static String? _canonical(String raw) => switch (raw.toLowerCase()) {
        keyElectricity || 'e' => keyElectricity,
        keyUjing || 'u' => keyUjing,
        keyHuiLife || 'h' => keyHuiLife,
        _ => null,
      };
}