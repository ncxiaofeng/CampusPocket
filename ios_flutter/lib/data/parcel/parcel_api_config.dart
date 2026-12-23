import 'package:flutter_secure_storage/flutter_secure_storage.dart';
import 'package:shared_preferences/shared_preferences.dart';

/// 可选 BYOK 快递查单 API 模式。
///
/// - [none]：默认，不发任何鉴权 / 付费接口，只用免 Key 的百度快递 / 快递 100 网页查单；
/// - [kdniao]：快递鸟免费版（每日 500 次），用户自己的 EBusinessID + AppKey；
/// - [aliyunAppcode]：阿里云市场快递查询（按所购商品自由填写接口 URL），用户自己的 AppCode。
enum ParcelApiMode { none, kdniao, aliyunAppcode }

extension ParcelApiModeX on ParcelApiMode {
  String get displayName {
    switch (this) {
      case ParcelApiMode.none:
        return '关闭（仅免 Key 网页查单）';
      case ParcelApiMode.kdniao:
        return '快递鸟免费版（500 次/日）';
      case ParcelApiMode.aliyunAppcode:
        return '阿里云市场快递 API（AppCode）';
    }
  }

  String get storageKey {
    switch (this) {
      case ParcelApiMode.none:
        return 'none';
      case ParcelApiMode.kdniao:
        return 'kdniao';
      case ParcelApiMode.aliyunAppcode:
        return 'aliyun_appcode';
    }
  }

  static ParcelApiMode fromStorage(String? raw) {
    final value = raw?.trim() ?? '';
    for (final mode in ParcelApiMode.values) {
      if (mode.storageKey.toLowerCase() == value.toLowerCase() ||
          mode.name.toLowerCase() == value.toLowerCase()) {
        return mode;
      }
    }
    return ParcelApiMode.none;
  }
}

/// 内存中的一次查单 API 配置（**含密钥**），只在发起请求时组装，不落盘、不写日志。
class ParcelApiConfig {
  final ParcelApiMode mode;
  final String kdniaoBusinessId;
  final String kdniaoAppKey;
  final String aliyunAppCode;
  final String aliyunUrlTemplate;

  const ParcelApiConfig({
    this.mode = ParcelApiMode.none,
    this.kdniaoBusinessId = '',
    this.kdniaoAppKey = '',
    this.aliyunAppCode = '',
    this.aliyunUrlTemplate = defaultAliyunUrlTemplate,
  });

  /// 默认阿里云市场通用查单端点，用户可按自己购买的商品文档自由修改 URL 模板。
  static const String defaultAliyunUrlTemplate =
      'https://wuliu.market.alicloudapi.com/kdi?no={no}';

  /// 是否具备可发起 BYOK 请求的完整凭据；none / 缺字段一律视为未配置。
  bool get isConfigured {
    switch (mode) {
      case ParcelApiMode.none:
        return false;
      case ParcelApiMode.kdniao:
        return kdniaoBusinessId.trim().isNotEmpty &&
            kdniaoAppKey.trim().isNotEmpty;
      case ParcelApiMode.aliyunAppcode:
        return aliyunAppCode.trim().isNotEmpty &&
            aliyunUrlTemplate.contains('{no}');
    }
  }
}

/// 设置页回显用的本地配置快照（不包含明文 AppKey / AppCode）。
class ParcelApiStoredSnapshot {
  final ParcelApiMode mode;
  final String kdniaoBusinessId;
  final bool hasKdniaoAppKey;
  final String aliyunUrlTemplate;
  final bool hasAliyunAppCode;

  const ParcelApiStoredSnapshot({
    required this.mode,
    required this.kdniaoBusinessId,
    required this.hasKdniaoAppKey,
    required this.aliyunUrlTemplate,
    required this.hasAliyunAppCode,
  });
}

/// 可选 BYOK 快递查单 API 配置存储（与 [AiConfigStore] 同风格）。
///
/// - 模式 / 快递鸟商户 ID / 阿里云接口 URL 存普通 SharedPreferences；
/// - 快递鸟 AppKey 与阿里云 AppCode 存 `flutter_secure_storage`（iOS Keychain），
///   绝不写入普通偏好；
/// - 默认 [ParcelApiMode.none]，不配置也能用百度快递 / 快递 100 网页查单。
class ParcelApiConfigStore {
  ParcelApiConfigStore(this._prefs, {FlutterSecureStorage? secureStorage})
    : _secure = secureStorage ?? const FlutterSecureStorage();

  final SharedPreferences _prefs;
  final FlutterSecureStorage _secure;

  static const String _keyMode = 'parcel_api_mode';
  static const String _keyKdniaoBusinessId = 'parcel_kdniao_business_id';
  static const String _keyAliyunUrl = 'parcel_aliyun_url';
  static const String _secureKdniaoAppKey =
      'campuspocket.parcel.kdniao.app_key';
  static const String _secureAliyunAppCode =
      'campuspocket.parcel.aliyun.app_code';

  ParcelApiMode get mode =>
      ParcelApiModeX.fromStorage(_prefs.getString(_keyMode));

  Future<void> setMode(ParcelApiMode value) =>
      _prefs.setString(_keyMode, value.storageKey);

  String get kdniaoBusinessId =>
      (_prefs.getString(_keyKdniaoBusinessId) ?? '').trim();

  Future<void> setKdniaoBusinessId(String value) =>
      _prefs.setString(_keyKdniaoBusinessId, value.trim());

  String get aliyunUrlTemplate {
    final raw = (_prefs.getString(_keyAliyunUrl) ?? '').trim();
    return raw.isEmpty ? ParcelApiConfig.defaultAliyunUrlTemplate : raw;
  }

  Future<void> setAliyunUrlTemplate(String value) => _prefs.setString(
    _keyAliyunUrl,
    value.trim().isEmpty
        ? ParcelApiConfig.defaultAliyunUrlTemplate
        : value.trim(),
  );

  /// 读取并解密快递鸟 AppKey；未配置 / 安全存储不可用时返回 null。
  Future<String?> loadKdniaoAppKey() => _loadSecret(_secureKdniaoAppKey);

  /// 读取并解密阿里云 AppCode；未配置 / 安全存储不可用时返回 null。
  Future<String?> loadAliyunAppCode() => _loadSecret(_secureAliyunAppCode);

  Future<bool> hasKdniaoAppKey() async => (await loadKdniaoAppKey()) != null;

  Future<bool> hasAliyunAppCode() async => (await loadAliyunAppCode()) != null;

  /// 保存快递鸟 AppKey；传空串等价于清除。
  Future<void> saveKdniaoAppKey(String raw) async {
    final key = raw.trim();
    if (key.isEmpty) {
      await clearKdniaoAppKey();
      return;
    }
    try {
      await _secure.write(key: _secureKdniaoAppKey, value: key);
    } catch (_) {
      // 安全存储不可用时忽略；调用方按未配置处理并继续网页查单。
    }
  }

  /// 保存阿里云 AppCode；传空串等价于清除。
  Future<void> saveAliyunAppCode(String raw) async {
    final code = raw.trim();
    if (code.isEmpty) {
      await clearAliyunAppCode();
      return;
    }
    try {
      await _secure.write(key: _secureAliyunAppCode, value: code);
    } catch (_) {
      // 同上。
    }
  }

  Future<void> clearKdniaoAppKey() async {
    try {
      await _secure.delete(key: _secureKdniaoAppKey);
    } catch (_) {
      // Keychain 异常按未配置处理。
    }
  }

  Future<void> clearAliyunAppCode() async {
    try {
      await _secure.delete(key: _secureAliyunAppCode);
    } catch (_) {
      // 同上。
    }
  }

  /// 清除全部快递查单 API 配置（模式回退 none）。
  Future<void> clearAll() async {
    await _prefs.remove(_keyMode);
    await _prefs.remove(_keyKdniaoBusinessId);
    await _prefs.remove(_keyAliyunUrl);
    await clearKdniaoAppKey();
    await clearAliyunAppCode();
  }

  /// 一次保存模式与（可选的）新凭据；密钥字段留空时不覆盖已存密钥。
  Future<void> saveConfig({
    required ParcelApiMode mode,
    String? kdniaoBusinessId,
    String kdniaoAppKey = '',
    String? aliyunUrlTemplate,
    String aliyunAppCode = '',
  }) async {
    await setMode(mode);
    if (kdniaoBusinessId != null) {
      await setKdniaoBusinessId(kdniaoBusinessId);
    }
    if (aliyunUrlTemplate != null) {
      await setAliyunUrlTemplate(aliyunUrlTemplate);
    }
    if (kdniaoAppKey.trim().isNotEmpty) {
      await saveKdniaoAppKey(kdniaoAppKey);
    }
    if (aliyunAppCode.trim().isNotEmpty) {
      await saveAliyunAppCode(aliyunAppCode);
    }
  }

  Future<ParcelApiStoredSnapshot> snapshot() async => ParcelApiStoredSnapshot(
    mode: mode,
    kdniaoBusinessId: kdniaoBusinessId,
    hasKdniaoAppKey: await hasKdniaoAppKey(),
    aliyunUrlTemplate: aliyunUrlTemplate,
    hasAliyunAppCode: await hasAliyunAppCode(),
  );

  /// 组装一次查单请求配置；none 或字段不完整返回 null。
  Future<ParcelApiConfig?> loadConfig() async {
    final currentMode = mode;
    if (currentMode == ParcelApiMode.none) return null;
    final config = ParcelApiConfig(
      mode: currentMode,
      kdniaoBusinessId: kdniaoBusinessId,
      kdniaoAppKey: (await loadKdniaoAppKey()) ?? '',
      aliyunAppCode: (await loadAliyunAppCode()) ?? '',
      aliyunUrlTemplate: aliyunUrlTemplate,
    );
    return config.isConfigured ? config : null;
  }

  Future<bool> isReady() async => (await loadConfig()) != null;

  Future<String?> _loadSecret(String key) async {
    try {
      final value = await _secure.read(key: key);
      final clean = value?.trim() ?? '';
      return clean.isEmpty ? null : clean;
    } catch (_) {
      return null;
    }
  }
}
