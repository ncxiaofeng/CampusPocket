import 'dart:convert';

import 'package:shared_preferences/shared_preferences.dart';

import 'carrier_detector.dart';
import 'parcel_models.dart';

/// 快递取件功能的独立轻量设置（与教务 / 登录 / 电费设置完全隔离）。
///
/// 复用现有 `shared_preferences`，不引入 SQLite 等需要原生编译的新依赖；
/// 所有快递记录、常用手机尾号、驿站别名与拼多多模式都存放在本机。
///
/// 构造时可传入已加载的 [SharedPreferences]；未传入时退化为进程内内存存储，
/// 用于 App 初始化前的安全渲染（如 widget 烟雾测试），初始化后再注入真实偏好。
class ParcelPreferences {
  ParcelPreferences([SharedPreferences? prefs]) : _prefs = prefs;

  final SharedPreferences? _prefs;

  /// 未注入 SharedPreferences 时的进程内兜底存储。
  final Map<String, Object?> _memory = {};

  static const int maxPhoneTails = 3;

  static const String keyRecords = 'parcel_records_v1';
  static const String _keyPhoneTails = 'parcel_phone_tails';
  static const String _keyStationAliases = 'parcel_station_aliases';
  static const String _keyPddMode = 'parcel_pdd_open_mode';
  static const String _keyPddHintShown = 'parcel_pdd_scheme_hint_shown';
  static const String _keyTaobaoWebMode = 'parcel_taobao_web_mode';

  String? _readString(String key) {
    final prefs = _prefs;
    if (prefs != null) return prefs.getString(key);
    final raw = _memory[key];
    return raw is String ? raw : null;
  }

  List<String> _readStringList(String key) {
    final prefs = _prefs;
    if (prefs != null) return prefs.getStringList(key) ?? const [];
    final raw = _memory[key];
    if (raw is List) return raw.whereType<String>().toList();
    return const [];
  }

  bool _readBool(String key, bool fallback) {
    final prefs = _prefs;
    if (prefs != null) return prefs.getBool(key) ?? fallback;
    final raw = _memory[key];
    return raw is bool ? raw : fallback;
  }

  Future<void> _writeString(String key, String value) async {
    final prefs = _prefs;
    if (prefs != null) {
      await prefs.setString(key, value);
    } else {
      _memory[key] = value;
    }
  }

  Future<void> _writeStringList(String key, List<String> value) async {
    final prefs = _prefs;
    if (prefs != null) {
      await prefs.setStringList(key, value);
    } else {
      _memory[key] = List<String>.from(value);
    }
  }

  Future<void> _writeBool(String key, bool value) async {
    final prefs = _prefs;
    if (prefs != null) {
      await prefs.setBool(key, value);
    } else {
      _memory[key] = value;
    }
  }

  Future<void> _remove(String key) async {
    final prefs = _prefs;
    if (prefs != null) {
      await prefs.remove(key);
    } else {
      _memory.remove(key);
    }
  }

  // ------------------------------------------------------------------
  // 包裹记录（JSON 序列化持久化的 ParcelRecord 列表）
  // ------------------------------------------------------------------

  List<ParcelRecord> loadRecords() {
    final raw = _readString(keyRecords);
    if (raw == null || raw.trim().isEmpty) return const [];
    try {
      final decoded = jsonDecode(raw);
      if (decoded is! List) return const [];
      final result = <ParcelRecord>[];
      for (final item in decoded) {
        if (item is Map) {
          final record = ParcelRecord.fromJson(
            Map<String, dynamic>.from(item),
          );
          if (record.id.isNotEmpty) result.add(record);
        }
      }
      return result;
    } catch (_) {
      return const [];
    }
  }

  Future<void> saveRecords(List<ParcelRecord> records) => _writeString(
        keyRecords,
        jsonEncode(records.map((e) => e.toJson()).toList()),
      );

  Future<void> clearRecords() => _remove(keyRecords);

  // ------------------------------------------------------------------
  // 常用收件手机后 4 位（1~3 个）
  // ------------------------------------------------------------------

  List<String> get phoneTails {
    final raw = _readStringList(_keyPhoneTails);
    final result = <String>[];
    for (final item in raw) {
      final clean = CarrierDetector.normalizePhoneTail4(item);
      if (clean != null && !result.contains(clean)) result.add(clean);
    }
    if (result.length > maxPhoneTails) {
      return result.sublist(result.length - maxPhoneTails);
    }
    return result;
  }

  Future<List<String>> setPhoneTails(List<String> values) async {
    final clean = <String>[];
    for (final item in values) {
      final tail = CarrierDetector.normalizePhoneTail4(item);
      if (tail != null && !clean.contains(tail)) clean.add(tail);
    }
    final limited = clean.length > maxPhoneTails
        ? clean.sublist(clean.length - maxPhoneTails)
        : clean;
    await _writeStringList(_keyPhoneTails, limited);
    return limited;
  }

  Future<List<String>> addPhoneTail(String raw) async {
    final clean = CarrierDetector.normalizePhoneTail4(raw);
    if (clean == null) return phoneTails;
    return setPhoneTails([...phoneTails, clean]);
  }

  Future<List<String>> removePhoneTail(String raw) async {
    final clean = CarrierDetector.normalizePhoneTail4(raw);
    if (clean == null) return phoneTails;
    return setPhoneTails(phoneTails.where((e) => e != clean).toList());
  }

  Future<void> clearPhoneTails() => _remove(_keyPhoneTails);

  // ------------------------------------------------------------------
  // 用户自定义驿站别名
  // ------------------------------------------------------------------

  Map<String, String> get stationAliases {
    final raw = _readString(_keyStationAliases);
    if (raw == null || raw.trim().isEmpty) return const {};
    try {
      final decoded = jsonDecode(raw);
      if (decoded is! Map) return const {};
      final result = <String, String>{};
      for (final entry in decoded.entries) {
        final key = entry.key.toString().trim();
        final value = entry.value?.toString().trim() ?? '';
        if (key.isNotEmpty && value.isNotEmpty) result[key] = value;
      }
      return result;
    } catch (_) {
      return const {};
    }
  }

  Future<void> _writeStationAliases(Map<String, String> aliases) async {
    final clean = <String, String>{};
    for (final entry in aliases.entries) {
      final key = entry.key.trim();
      final value = entry.value.trim();
      if (key.isNotEmpty && value.isNotEmpty) clean[key] = value;
    }
    await _writeString(_keyStationAliases, jsonEncode(clean));
  }

  Future<Map<String, String>> setStationAlias(
    String alias,
    String canonical,
  ) async {
    final key = alias.trim();
    final value = canonical.trim();
    if (key.isEmpty || value.isEmpty) return stationAliases;
    final updated = <String, String>{...stationAliases, key: value};
    await _writeStationAliases(updated);
    return updated;
  }

  Future<Map<String, String>> removeStationAlias(String alias) async {
    final key = alias.trim();
    final updated = Map<String, String>.from(stationAliases)..remove(key);
    await _writeStationAliases(updated);
    return updated;
  }

  Future<void> clearStationAliases() => _remove(_keyStationAliases);

  // ------------------------------------------------------------------
  // 拼多多默认模式
  // ------------------------------------------------------------------

  PddOpenMode get pddOpenMode => PddOpenMode.fromStorage(
        _readString(_keyPddMode),
      );

  Future<void> setPddOpenMode(PddOpenMode mode) =>
      _writeString(_keyPddMode, mode.storageKey);

  bool get pddSchemeHintShown =>
      _readBool(_keyPddHintShown, false);

  Future<void> setPddSchemeHintShown(bool value) =>
      _writeBool(_keyPddHintShown, value);

  /// 淘宝 / 菜鸟亮码页是否切到「网页版（实验性）」。默认 false = 官方 App 极速直达。
  bool get taobaoWebMode => _readBool(_keyTaobaoWebMode, false);

  Future<void> setTaobaoWebMode(bool value) =>
      _writeBool(_keyTaobaoWebMode, value);

  /// 只清空快递模块自己的设置（不影响教务 / 登录 / 电费）。
  Future<void> clearAll() async {
    await _remove(keyRecords);
    await _remove(_keyPhoneTails);
    await _remove(_keyStationAliases);
    await _remove(_keyPddMode);
    await _remove(_keyPddHintShown);
    await _remove(_keyTaobaoWebMode);
  }
}
