import 'package:flutter_secure_storage/flutter_secure_storage.dart';
import 'package:shared_preferences/shared_preferences.dart';

import 'ai_provider_preset.dart';

/// 可选 AI（BYOK）配置存储。
///
/// - Base URL / 模型名 / 开关存普通 SharedPreferences；
/// - API Key 使用 `flutter_secure_storage`（iOS Keychain）保存，绝不写入普通偏好；
/// - App 不内置任何公共 Key，也不会把识别内容发往用户所选厂商以外的第三方。
class AiConfigStore {
  AiConfigStore(
    this._prefs, {
    FlutterSecureStorage? secureStorage,
  }) : _secure = secureStorage ?? const FlutterSecureStorage();

  final SharedPreferences _prefs;
  final FlutterSecureStorage _secure;

  static const String _keyEnabled = 'ai_enabled';
  static const String _keyPreset = 'ai_preset';
  static const String _keyBaseUrl = 'ai_base_url';
  static const String _keyTextModel = 'ai_text_model';
  static const String _keyVisionModel = 'ai_vision_model';
  static const String _secureApiKey = 'campuspocket.ai.byok.api_key';

  bool get enabled => _prefs.getBool(_keyEnabled) ?? true;

  Future<void> setEnabled(bool value) => _prefs.setBool(_keyEnabled, value);

  AiProviderPreset get preset =>
      AiProviderPreset.fromName(_prefs.getString(_keyPreset));

  Future<void> setPreset(AiProviderPreset value) =>
      _prefs.setString(_keyPreset, value.name);

  String get baseUrl {
    final raw = _prefs.getString(_keyBaseUrl)?.trim() ?? '';
    return raw.isEmpty ? preset.baseUrl : raw;
  }

  String get textModel {
    final raw = _prefs.getString(_keyTextModel)?.trim() ?? '';
    return raw.isEmpty ? preset.textModel : raw;
  }

  String get visionModel {
    final raw = _prefs.getString(_keyVisionModel)?.trim() ?? '';
    return raw.isEmpty ? preset.visionModel : raw;
  }

  Future<void> saveConfig({
    required AiProviderPreset preset,
    required String baseUrl,
    required String textModel,
    required String visionModel,
  }) async {
    await _prefs.setString(_keyPreset, preset.name);
    await _prefs.setString(_keyBaseUrl, baseUrl.trim());
    await _prefs.setString(_keyTextModel, textModel.trim());
    await _prefs.setString(_keyVisionModel, visionModel.trim());
  }

  /// 读取 API Key；未配置 / 安全存储不可用时返回 null，由调用方回退本地识别。
  Future<String?> loadApiKey() async {
    try {
      final value = await _secure.read(key: _secureApiKey);
      final clean = value?.trim() ?? '';
      return clean.isEmpty ? null : clean;
    } catch (_) {
      return null;
    }
  }

  Future<bool> hasApiKey() async => (await loadApiKey()) != null;

  /// 保存 API Key；传空串等价于清除。
  Future<void> saveApiKey(String raw) async {
    final key = raw.trim();
    if (key.isEmpty) {
      await clearApiKey();
      return;
    }
    await _secure.write(key: _secureApiKey, value: key);
  }

  Future<void> clearApiKey() async {
    try {
      await _secure.delete(key: _secureApiKey);
    } catch (_) {
      // Keychain 异常时忽略，下一步会按未配置处理并回退本地识别。
    }
  }

  Future<AiStoredConfig> snapshot() async => AiStoredConfig(
        enabled: enabled,
        preset: preset,
        baseUrl: baseUrl,
        textModel: textModel,
        visionModel: visionModel,
      );

  /// 是否已具备可用的 AI 配置；未就绪时界面展示引导条并继续走本地识别。
  Future<bool> isReady() async {
    if (!enabled) return false;
    if (await loadApiKey() == null) return false;
    return baseUrl.trim().isNotEmpty && textModel.trim().isNotEmpty;
  }

  /// 组装当前识别请求配置；未开启 / 缺 Key / 缺模型时返回 null。
  Future<AiCallConfig?> callConfig() async {
    if (!enabled) return null;
    final apiKey = await loadApiKey();
    if (apiKey == null) return null;
    final effectiveBase = baseUrl;
    final effectiveText = textModel;
    final effectiveVision = visionModel;
    if (effectiveBase.trim().isEmpty || effectiveText.trim().isEmpty) {
      return null;
    }
    return AiCallConfig(
      preset: preset,
      baseUrl: effectiveBase,
      apiKey: apiKey,
      textModel: effectiveText,
      visionModel: effectiveVision,
    );
  }
}
