import 'dart:math';

import 'carrier_detector.dart';
import 'parcel_api_config.dart';
import 'parcel_merger.dart';
import 'parcel_models.dart';
import 'parcel_preferences.dart';
import 'parcel_rules.dart';
import 'parcel_text_parser.dart';
import 'parcel_tracking_client.dart';
import 'parcel_web_track_extractor.dart';
import 'station_normalizer.dart';

/// 快递取件聚合仓库：解析 → 三级合单 → 本地落盘 → 查单同步 的唯一入口。
class ParcelRepository {
  ParcelRepository({
    required ParcelPreferences preferences,
    ParcelRules? rules,
    ParcelTrackingClient? trackingClient,
    Future<ParcelApiConfig?> Function()? apiConfigProvider,
    int Function()? now,
  })  : _preferences = preferences,
        rules = rules ?? ParcelRules.defaults,
        _trackingClient = trackingClient ??
            ParcelTrackingClient(
              rules: rules ?? ParcelRules.defaults,
              apiConfigProvider: apiConfigProvider,
            ),
        _now = now ?? (() => DateTime.now().millisecondsSinceEpoch);

  final ParcelPreferences _preferences;
  final ParcelRules rules;
  final ParcelTrackingClient _trackingClient;
  final int Function() _now;

  final List<ParcelRecord> _records = [];
  bool _loaded = false;
  static final Random _random = Random.secure();

  Future<void> load() async {
    if (_loaded) return;
    _loaded = true;
    _records
      ..clear()
      ..addAll(_preferences.loadRecords());
  }

  List<ParcelRecord> get records => List.unmodifiable(_records);

  List<ParcelRecord> get pendingPickup =>
      _records.where((r) => r.status == ParcelStatus.readyForPickup).toList();

  List<ParcelRecord> get inTransit => _records
      .where((r) =>
          r.status == ParcelStatus.inTransit ||
          r.status == ParcelStatus.outForDelivery)
      .toList();

  List<ParcelRecord> get pickedUp =>
      _records.where((r) => r.status == ParcelStatus.pickedUp).toList();

  ParcelRecord? getById(String id) {
    for (final record in _records) {
      if (record.id == id) return record;
    }
    return null;
  }

  StationNormalizer currentNormalizer() => StationNormalizer(
        rules.defaultStationAliases,
        userAliases: _preferences.stationAliases,
      );

  ParcelTextParser currentParser() =>
      ParcelTextParser(rules, stationNormalizer: currentNormalizer());

  // ------------------------------------------------------------------
  // 入库
  // ------------------------------------------------------------------

  /// 解析一段短信 / 通知 / 剪贴板 / 快捷指令原文并入库。
  Future<List<ParcelRecord>> ingestText(
    String rawText,
    ParcelRawSource source, {
    int? at,
  }) async {
    final timestamp = at ?? _now();
    final normalizer = currentNormalizer();
    final parser = ParcelTextParser(rules, stationNormalizer: normalizer);
    final notices = parser.parse(rawText);
    if (notices.isEmpty) return const [];
    final result = <ParcelRecord>[];
    for (final notice in notices) {
      result.add(await _ingestNotice(notice, source, timestamp, normalizer));
    }
    return result;
  }

  Future<ParcelRecord> _ingestNotice(
    ParsedParcelNotice notice,
    ParcelRawSource source,
    int at,
    StationNormalizer normalizer,
  ) async {
    final stationName = notice.stationName?.trim().isNotEmpty == true
        ? notice.stationName!.trim()
        : notice.stationRawName == null
            ? null
            : normalizer.normalize(notice.stationRawName);
    final ready =
        notice.isPickupReady || notice.pickupCode?.trim().isNotEmpty == true;
    final tails = _preferences.phoneTails;
    final incoming = ParcelRecord(
      id: _newId(),
      trackingNo: notice.trackingNo?.trim().toUpperCase(),
      trackingTail4: (notice.trackingTail4 ??
              CarrierDetector.tail4Of(notice.trackingNo))
          ?.trim()
          .toUpperCase(),
      carrierCode: notice.carrierCode?.trim().toUpperCase(),
      platform: notice.platform,
      pickupCode: notice.pickupCode?.trim().toUpperCase(),
      stationName: stationName?.isEmpty == true ? null : stationName,
      stationRawName: notice.stationRawName?.trim(),
      status: ready ? ParcelStatus.readyForPickup : ParcelStatus.inTransit,
      lastTrackSummary: null,
      lastTracks: const [],
      lastSyncedAt: 0,
      arrivedAt: ready ? at : null,
      pickedUpAt: null,
      rawSource: source,
      phoneTail4: notice.phoneTail4?.trim().isNotEmpty == true
          ? notice.phoneTail4
          : (tails.length == 1 ? tails.first : null),
      note: null,
      createdAt: at,
      updatedAt: at,
    );
    return _mergeAndPersist(incoming, at, normalizer);
  }

  /// 手动添加单号（在途追踪）。同一单号重复添加会通过合单器合并。
  Future<ParcelRecord?> addManualTracking({
    required String trackingNo,
    String? carrierCode,
    String? phoneTail4,
    ParcelPlatform platform = ParcelPlatform.other,
    String? note,
    int? at,
  }) async {
    final timestamp = at ?? _now();
    final detector = CarrierDetector(rules);
    final detection = detector.detect(trackingNo);
    final normalizedNo = detection.normalizedTrackingNo.trim().isNotEmpty
        ? detection.normalizedTrackingNo
        : trackingNo.trim().toUpperCase();
    if (normalizedNo.length < 6) return null;
    final carrier = carrierCode?.trim().isNotEmpty == true
        ? carrierCode!.trim().toUpperCase()
        : detection.carrierCode ??
            (detection.candidates.length == 1
                ? detection.candidates.first
                : null);
    final tailInput = CarrierDetector.normalizePhoneTail4(phoneTail4);
    final tails = _preferences.phoneTails;
    final tail = tailInput ?? (tails.length == 1 ? tails.first : null);
    final incoming = ParcelRecord(
      id: _newId(),
      trackingNo: normalizedNo,
      trackingTail4: CarrierDetector.tail4Of(normalizedNo),
      carrierCode: carrier,
      platform: platform,
      status: ParcelStatus.inTransit,
      rawSource: ParcelRawSource.manual,
      phoneTail4: tail,
      note: note?.trim(),
      createdAt: timestamp,
      updatedAt: timestamp,
    );
    return _mergeAndPersist(incoming, timestamp, currentNormalizer());
  }

  // ------------------------------------------------------------------
  // 查单同步
  // ------------------------------------------------------------------

  /// 同步一条记录。失败静默返回 null（只推进冷却时间），不抛异常。
  Future<ParcelRecord?> syncParcel(
    String id, {
    bool force = false,
    int? at,
  }) async {
    final timestamp = at ?? _now();
    final index = _records.indexWhere((r) => r.id == id);
    if (index < 0) return null;
    var record = _records[index];
    // 历史版本可能已把快递100 蜜罐假轨迹落盘：一旦命中，无论本轮能否刷新成功都先清掉，
    // 避免老记录继续展示伪造的「小周」轨迹。
    final legacyFakeTracks = isHoneypotTracks(record.lastTracks) ||
        isHoneypotTracks([
          if (record.lastTrackSummary != null) record.lastTrackSummary!,
        ]);
    if (legacyFakeTracks) {
      record = record.copyWith(clearTrackHistory: true);
      _records[index] = record;
      await _persist();
    }
    if (!ParcelPollingPolicy.shouldPoll(
      record.status,
      record.lastSyncedAt,
      timestamp,
      force: force,
    )) {
      return record;
    }
    final trackingNo = record.trackingNo?.trim() ?? '';
    if (trackingNo.isEmpty) return record;

    final tails = <String>[];
    if (record.phoneTail4?.trim().isNotEmpty == true) {
      tails.add(record.phoneTail4!.trim());
    }
    for (final tail in _preferences.phoneTails) {
      if (!tails.contains(tail)) tails.add(tail);
    }
    TrackingSnapshot? snapshot;
    if (tails.isEmpty) {
      snapshot = await _trackingClient.query(
        trackingNo,
        carrierCode: record.carrierCode,
      );
    } else {
      for (final tail in tails) {
        snapshot = await _trackingClient.query(
          trackingNo,
          carrierCode: record.carrierCode,
          phoneTail4: tail,
        );
        if (snapshot != null) break;
      }
    }
    if (snapshot == null) {
      _records[index] = record.copyWith(lastSyncedAt: timestamp);
      await _persist();
      return null;
    }

    final normalizer = currentNormalizer();
    final snap = snapshot;
    final ready = snap.status.rank >= ParcelStatus.readyForPickup.rank;
    final mergedStation = snap.stationName == null
        ? record.stationName
        : normalizer.normalize(snap.stationName);
    final incoming = ParcelRecord(
      id: record.id,
      trackingNo: snap.trackingNo,
      trackingTail4:
          record.effectiveTrackingTail4 ?? CarrierDetector.tail4Of(snap.trackingNo),
      carrierCode: snap.carrierCode ?? record.carrierCode,
      platform: snap.platform != ParcelPlatform.other
          ? snap.platform
          : record.platform,
      pickupCode: snap.pickupCode?.trim().isNotEmpty == true
          ? snap.pickupCode!.trim().toUpperCase()
          : record.pickupCode,
      stationName:
          mergedStation == null || mergedStation.trim().isEmpty
              ? record.stationName
              : mergedStation,
      stationRawName: record.stationRawName,
      status: snap.status,
      lastTrackSummary: snap.lastTrackSummary ?? record.lastTrackSummary,
      lastTracks: snap.lastTracks.isNotEmpty ? snap.lastTracks : record.lastTracks,
      lastSyncedAt: timestamp,
      arrivedAt: ready ? (record.arrivedAt ?? timestamp) : record.arrivedAt,
      pickedUpAt: snap.status == ParcelStatus.pickedUp
          ? (record.pickedUpAt ?? timestamp)
          : record.pickedUpAt,
      rawSource: record.rawSource,
      phoneTail4: record.phoneTail4,
      note: record.note,
      createdAt: record.createdAt,
      updatedAt: timestamp,
    );
    final outcome = ParcelMerger(normalizer: normalizer)
        .merge(_records, incoming, now: timestamp);
    if (outcome is ParcelMergeUpdated) {
      _records[outcome.matchedIndex] = outcome.record;
    } else {
      _records.add(outcome.record);
    }
    await _persist();
    return outcome.record;
  }

  /// 巡检全部可自动轮询的记录；返回本轮成功拿到轨迹的条数。
  Future<int> refreshAll({bool force = false, int? at}) async {
    final timestamp = at ?? _now();
    var success = 0;
    final snapshot = [..._records];
    for (final record in snapshot) {
      if (record.trackingNo?.trim().isEmpty != false) continue;
      if (!ParcelPollingPolicy.shouldPoll(
        record.status,
        record.lastSyncedAt,
        timestamp,
        force: force,
      )) {
        continue;
      }
      final updated = await syncParcel(
        record.id,
        force: force,
        at: timestamp,
      );
      if (updated != null) success += 1;
    }
    return success;
  }

  int? nextAutoPollAt(ParcelRecord record) =>
      ParcelPollingPolicy.nextAutoPollAt(record.status, record.lastSyncedAt);

  /// 公开 H5 兜底查单 URL。
  String h5FallbackUrl(ParcelRecord record) => _trackingClient.fallbackH5Url(
        record.trackingNo ?? '',
        carrierCode: record.carrierCode,
      );

  /// 按源构造内嵌网页查单 URL（百度快递主源 / 快递 100 备选源）。
  String webQueryUrl(ParcelRecord record, ParcelWebSource source) =>
      _trackingClient.webQueryUrl(
        source,
        record.trackingNo ?? '',
        carrierCode: record.carrierCode,
      );

  /// 用内嵌网页提取出的真实轨迹回填一条运单（网页查单的「提取轨迹到卡片」）。
  ///
  /// - 只写用户当前这条运单；找不到记录 / 页面无有效轨迹返回 null；
  /// - 命中取件码 / 驿站时状态可推进到 readyForPickup，但**绝不自动置为 pickedUp**；
  /// - 已核销记录保持 pickedUp，同时仍可用最新网页轨迹刷新文案。
  Future<ParcelWebTrackResult?> applyWebTrackText(
    String id,
    String pageText, {
    int? at,
  }) async {
    final timestamp = at ?? _now();
    final index = _records.indexWhere((r) => r.id == id);
    if (index < 0) return null;
    final record = _records[index];
    final ParcelWebTrackResult? result;
    try {
      result = ParcelWebTrackExtractor.extract(pageText, rules: rules);
    } catch (_) {
      return null;
    }
    if (result == null) return null;
    final normalizer = currentNormalizer();
    final ParcelStatus promotedStatus;
    if (record.status == ParcelStatus.pickedUp) {
      promotedStatus = ParcelStatus.pickedUp;
    } else if (result.status.rank > record.status.rank) {
      promotedStatus = result.status;
    } else {
      promotedStatus = record.status;
    }
    final mergedStation = result.stationName == null
        ? record.stationName
        : normalizer.normalize(result.stationName!);
    final updated = record.copyWith(
      platform: result.platform != ParcelPlatform.other
          ? result.platform
          : record.platform,
      pickupCode: result.pickupCode?.trim().isNotEmpty == true
          ? result.pickupCode!.trim().toUpperCase()
          : record.pickupCode,
      stationName: mergedStation == null || mergedStation.trim().isEmpty
          ? record.stationName
          : mergedStation,
      status: promotedStatus,
      lastTrackSummary: result.lastTrackSummary,
      lastTracks: result.tracks,
      lastSyncedAt: timestamp,
      arrivedAt: promotedStatus == ParcelStatus.readyForPickup
          ? (record.arrivedAt ?? timestamp)
          : record.arrivedAt,
      updatedAt: timestamp,
    );
    _records[index] = updated;
    await _persist();
    return result;
  }

  // ------------------------------------------------------------------
  // 核销 / 删除 / 设置
  // ------------------------------------------------------------------

  Future<bool> markPickedUp(String id, {int? at}) async {
    final timestamp = at ?? _now();
    final index = _records.indexWhere((r) => r.id == id);
    if (index < 0) return false;
    final record = _records[index];
    _records[index] = record.copyWith(
      status: ParcelStatus.pickedUp,
      pickedUpAt: record.pickedUpAt ?? timestamp,
      updatedAt: timestamp,
    );
    await _persist();
    return true;
  }

  /// 批量按驿站核销：该驿站当前全部待取包裹标记为已取。
  Future<int> markPickedUpByStation(String stationName, {int? at}) async {
    final timestamp = at ?? _now();
    final normalizer = currentNormalizer();
    var normalized = normalizer.normalize(stationName);
    if (normalized.isEmpty) normalized = stationName.trim();
    if (normalized.isEmpty) return 0;
    var count = 0;
    for (var i = 0; i < _records.length; i++) {
      final record = _records[i];
      if (record.status != ParcelStatus.readyForPickup) continue;
      if (normalizer.normalize(record.stationName ?? '') != normalized) {
        continue;
      }
      _records[i] = record.copyWith(
        status: ParcelStatus.pickedUp,
        pickedUpAt: record.pickedUpAt ?? timestamp,
        updatedAt: timestamp,
      );
      count += 1;
    }
    if (count > 0) await _persist();
    return count;
  }

  /// 手动补填 / 修正取件码：补码后状态推进到待取，已核销不回退。
  Future<ParcelRecord?> setPickupCode(
    String id,
    String pickupCode, {
    int? at,
  }) async {
    final timestamp = at ?? _now();
    final code = pickupCode.trim().toUpperCase();
    if (code.isEmpty) return null;
    final index = _records.indexWhere((r) => r.id == id);
    if (index < 0) return null;
    final record = _records[index];
    final updated = record.copyWith(
      pickupCode: code,
      status: record.status == ParcelStatus.pickedUp
          ? ParcelStatus.pickedUp
          : ParcelStatus.readyForPickup,
      arrivedAt: record.arrivedAt ?? timestamp,
      updatedAt: timestamp,
    );
    _records[index] = updated;
    await _persist();
    return updated;
  }

  /// 从「已取归档」恢复到待取（有取件码）或在途（无取件码）。
  Future<ParcelRecord?> restoreFromPickedUp(String id, {int? at}) async {
    final timestamp = at ?? _now();
    final index = _records.indexWhere((r) => r.id == id);
    if (index < 0) return null;
    final record = _records[index];
    final updated = record.copyWith(
      status: record.pickupCode?.trim().isNotEmpty == true
          ? ParcelStatus.readyForPickup
          : ParcelStatus.inTransit,
      clearPickedUpAt: true,
      updatedAt: timestamp,
    );
    _records[index] = updated;
    await _persist();
    return updated;
  }

  Future<void> clearPickedUp() async {
    _records.removeWhere((r) => r.status == ParcelStatus.pickedUp);
    await _persist();
  }

  Future<void> delete(String id) async {
    _records.removeWhere((r) => r.id == id);
    await _persist();
  }

  Future<void> clearAll() async {
    _records.clear();
    await _persist();
  }

  // ------------------------------------------------------------------
  // 内部辅助
  // ------------------------------------------------------------------

  Future<ParcelRecord> _mergeAndPersist(
    ParcelRecord incoming,
    int at,
    StationNormalizer normalizer,
  ) async {
    final outcome =
        ParcelMerger(normalizer: normalizer).merge(_records, incoming, now: at);
    if (outcome is ParcelMergeUpdated) {
      _records[outcome.matchedIndex] = outcome.record;
    } else {
      _records.add(outcome.record);
    }
    await _persist();
    return outcome.record;
  }

  Future<void> _persist() => _preferences.saveRecords(_records);

  String _newId() {
    final timestamp = _now();
    final randomPart = List.generate(
      12,
      (_) => _random.nextInt(16).toRadixString(16),
    ).join();
    return '$timestamp-$randomPart';
  }
}
