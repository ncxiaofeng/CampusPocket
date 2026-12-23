import 'parcel_models.dart';
import 'parcel_rules.dart';
import 'station_normalizer.dart';

/// 合单命中级别（按优先级从高到低）。
enum ParcelMatchLevel {
  /// ① 完整单号强匹配。
  trackingNo,

  /// ② 单号后 4 位 + 承运商（或一方为空）匹配在途 / 派送记录。
  tail4AndCarrier,

  /// ③ 24 小时内同取件码 + 同归一化驿站（或一方为空）的多渠道去重。
  pickupCodeWindow,
}

/// 合单结果。
abstract class ParcelMergeOutcome {
  const ParcelMergeOutcome();

  ParcelRecord get record;
}

class ParcelMergeUpdated extends ParcelMergeOutcome {
  @override
  final ParcelRecord record;
  final int matchedIndex;
  final ParcelMatchLevel matchedBy;

  const ParcelMergeUpdated({
    required this.record,
    required this.matchedIndex,
    required this.matchedBy,
  });
}

class ParcelMergeInserted extends ParcelMergeOutcome {
  @override
  final ParcelRecord record;

  const ParcelMergeInserted(this.record);
}

/// 快递三级优先级去重合单算法（与 Android 同构，纯 Dart 逻辑）。
class ParcelMerger {
  ParcelMerger({
    StationNormalizer? normalizer,
    this.windowMillis = DEFAULT_WINDOW_MILLIS,
    this.maxTracks = MAX_TRACKS,
  }) : _normalizer = normalizer ?? StationNormalizer(const StationAliasRules());

  final StationNormalizer _normalizer;
  final int windowMillis;
  final int maxTracks;

  ParcelMergeOutcome merge(
    List<ParcelRecord> existing,
    ParcelRecord incoming, {
    int? now,
  }) {
    final current = now ?? incoming.updatedAt;
    final incomingNo = _normalizeTrackingNo(incoming.trackingNo);
    final incomingTail = _normalizeTrackingNo(incoming.effectiveTrackingTail4);
    final incomingCarrier = _normalizeCarrier(incoming.carrierCode);
    final incomingCode = _normalizePickupCode(incoming.pickupCode);
    final incomingStation = _normalizeStation(incoming.stationName);
    final incomingRawStation = incoming.stationRawName?.trim().isNotEmpty == true
        ? incoming.stationRawName!.trim()
        : null;

    // ① 完整单号强匹配
    if (incomingNo != null) {
      final matches = <(int, ParcelRecord)>[];
      for (var i = 0; i < existing.length; i++) {
        if (_normalizeTrackingNo(existing[i].trackingNo) == incomingNo) {
          matches.add((i, existing[i]));
        }
      }
      final candidates = matches
          .where((e) => !_isNewInboundAfterPickup(e.$2, incoming, current))
          .toList();
      final chosen = _maxByUpdatedAt(candidates);
      if (chosen != null) {
        return ParcelMergeUpdated(
          record: _mergeRecords(
            existing: chosen.$2,
            incoming: incoming,
            incomingCode: incomingCode,
            incomingStation: incomingStation,
            incomingRawStation: incomingRawStation,
            now: current,
          ),
          matchedIndex: chosen.$1,
          matchedBy: ParcelMatchLevel.trackingNo,
        );
      }
    }

    // ② 单号后 4 位 + 承运商，与在途 / 派送记录合单
    if (incomingTail != null) {
      final matches = <(int, ParcelRecord)>[];
      for (var i = 0; i < existing.length; i++) {
        final record = existing[i];
        final status = record.status;
        if ((status == ParcelStatus.inTransit ||
                status == ParcelStatus.outForDelivery) &&
            _normalizeTrackingNo(record.effectiveTrackingTail4) ==
                incomingTail &&
            _carrierCompatible(record.carrierCode, incomingCarrier)) {
          matches.add((i, record));
        }
      }
      final chosen = _maxByUpdatedAt(matches);
      if (chosen != null) {
        return ParcelMergeUpdated(
          record: _mergeRecords(
            existing: chosen.$2,
            incoming: incoming,
            incomingCode: incomingCode,
            incomingStation: incomingStation,
            incomingRawStation: incomingRawStation,
            now: current,
          ),
          matchedIndex: chosen.$1,
          matchedBy: ParcelMatchLevel.tail4AndCarrier,
        );
      }
    }

    // ③ 24 小时时间窗内同取件码 + 同驿站的多渠道去重
    if (incomingCode != null) {
      final matches = <(int, ParcelRecord)>[];
      for (var i = 0; i < existing.length; i++) {
        final record = existing[i];
        if (_normalizePickupCode(record.pickupCode) == incomingCode &&
            _stationsCompatible(record.stationName, incoming.stationName) &&
            _withinWindow(record, incoming, current)) {
          matches.add((i, record));
        }
      }
      final chosen = _maxByUpdatedAt(matches);
      if (chosen != null) {
        return ParcelMergeUpdated(
          record: _mergeRecords(
            existing: chosen.$2,
            incoming: incoming,
            incomingCode: incomingCode,
            incomingStation: incomingStation,
            incomingRawStation: incomingRawStation,
            now: current,
          ),
          matchedIndex: chosen.$1,
          matchedBy: ParcelMatchLevel.pickupCodeWindow,
        );
      }
    }

    // ④ 无命中：作为新包裹入库
    return ParcelMergeInserted(
      incoming.copyWith(
        trackingTail4: incoming.effectiveTrackingTail4 ?? incoming.trackingTail4,
      ),
    );
  }

  bool _isNewInboundAfterPickup(
    ParcelRecord existing,
    ParcelRecord incoming,
    int now,
  ) {
    if (existing.status != ParcelStatus.pickedUp) return false;
    if (incoming.status != ParcelStatus.readyForPickup) return false;
    final newCode = _normalizePickupCode(incoming.pickupCode);
    if (newCode == null) return false;
    final oldCode = _normalizePickupCode(existing.pickupCode);
    if (newCode == oldCode) return false;
    final pickedUpAt = existing.pickedUpAt ?? existing.updatedAt;
    final arrivedAt = incoming.arrivedAt ??
        (incoming.updatedAt > 0 ? incoming.updatedAt : now);
    return arrivedAt > pickedUpAt;
  }

  bool _carrierCompatible(String? a, String? b) {
    final left = _normalizeCarrier(a);
    final right = _normalizeCarrier(b);
    return left == null || right == null || left == right;
  }

  bool _stationsCompatible(String? a, String? b) {
    final left = _normalizeStation(a);
    final right = _normalizeStation(b);
    return left == null || right == null || left == right;
  }

  bool _withinWindow(
    ParcelRecord existing,
    ParcelRecord incoming,
    int now,
  ) {
    final anchor = existing.arrivedAt != null && existing.arrivedAt! > 0
        ? existing.arrivedAt!
        : existing.createdAt > 0
            ? existing.createdAt
            : existing.updatedAt > 0
                ? existing.updatedAt
                : null;
    if (anchor == null) return false;
    final reference = incoming.arrivedAt != null && incoming.arrivedAt! > 0
        ? incoming.arrivedAt!
        : incoming.updatedAt > 0
            ? incoming.updatedAt
            : now;
    return (reference - anchor).abs() <= windowMillis;
  }

  (int, ParcelRecord)? _maxByUpdatedAt(List<(int, ParcelRecord)> items) {
    if (items.isEmpty) return null;
    var best = items.first;
    for (final item in items.skip(1)) {
      final a = item.$2;
      final b = best.$2;
      if (a.updatedAt > b.updatedAt ||
          (a.updatedAt == b.updatedAt &&
              (a.arrivedAt ?? 0) > (b.arrivedAt ?? 0))) {
        best = item;
      }
    }
    return best;
  }

  ParcelRecord _mergeRecords({
    required ParcelRecord existing,
    required ParcelRecord incoming,
    required String? incomingCode,
    required String? incomingStation,
    required String? incomingRawStation,
    required int now,
  }) {
    final incomingNewer = incoming.updatedAt >= existing.updatedAt;
    final existingStatus = existing.status;
    final mergedStatus = _advanceStatus(existingStatus, incoming.status);

    final existingCode = _normalizePickupCode(existing.pickupCode);
    String? mergedCode;
    if (incomingCode == null) {
      mergedCode = existingCode;
    } else if (existingCode == null) {
      mergedCode = incomingCode;
    } else if (existingCode == incomingCode) {
      mergedCode = existingCode;
    } else if (incomingNewer && incoming.status.rank >= existingStatus.rank) {
      mergedCode = incomingCode;
    } else {
      mergedCode = existingCode;
    }

    final existingStation = _normalizeStation(existing.stationName);
    String? mergedStation;
    if (incomingStation == null) {
      mergedStation = existingStation;
    } else if (existingStation == null) {
      mergedStation = incomingStation;
    } else if (existingStation == incomingStation) {
      mergedStation = existingStation;
    } else if (incomingNewer && incoming.status.rank >= existingStatus.rank) {
      mergedStation = incomingStation;
    } else {
      mergedStation = existingStation;
    }

    String? mergedRawStation;
    if (mergedStation == null) {
      mergedRawStation = incomingRawStation ?? existing.stationRawName;
    } else if (incomingStation != null &&
        mergedStation == incomingStation &&
        incomingRawStation != null) {
      mergedRawStation = incomingRawStation;
    } else {
      mergedRawStation = existing.stationRawName;
    }

    final existingNo = _normalizeTrackingNo(existing.trackingNo);
    final incomingNo = _normalizeTrackingNo(incoming.trackingNo);
    final mergedTrackingNo = existingNo ?? incomingNo;
    final mergedTail = _normalizeTrackingNo(existing.effectiveTrackingTail4) ??
        _normalizeTrackingNo(incoming.effectiveTrackingTail4);
    final mergedCarrier = _normalizeCarrier(existing.carrierCode) ??
        _normalizeCarrier(incoming.carrierCode);

    final mergedPlatform =
        existing.platform == ParcelPlatform.other &&
                incoming.platform != ParcelPlatform.other
            ? incoming.platform
            : existing.platform;

    String? mergedSummary;
    if (incoming.lastTrackSummary == null ||
        incoming.lastTrackSummary!.trim().isEmpty) {
      mergedSummary = existing.lastTrackSummary;
    } else if (existing.lastTrackSummary == null ||
        existing.lastTrackSummary!.trim().isEmpty) {
      mergedSummary = incoming.lastTrackSummary;
    } else if (incomingNewer) {
      mergedSummary = incoming.lastTrackSummary;
    } else {
      mergedSummary = existing.lastTrackSummary;
    }

    final orderedTracks = incomingNewer
        ? [...incoming.lastTracks, ...existing.lastTracks]
        : [...existing.lastTracks, ...incoming.lastTracks];
    final seen = <String>{};
    final mergedTracks = <String>[];
    for (final track in orderedTracks) {
      final clean = track.trim();
      if (clean.isEmpty) continue;
      if (!seen.add(clean)) continue;
      mergedTracks.add(clean);
      if (mergedTracks.length >= (maxTracks < 1 ? 1 : maxTracks)) break;
    }

    int? mergedArrivedAt;
    if (existing.arrivedAt != null && incoming.arrivedAt != null) {
      mergedArrivedAt = incomingNewer
          ? (existing.arrivedAt! < incoming.arrivedAt!
              ? existing.arrivedAt
              : incoming.arrivedAt)
          : existing.arrivedAt;
    } else if (existing.arrivedAt != null) {
      mergedArrivedAt = existing.arrivedAt;
    } else if (incoming.arrivedAt != null) {
      mergedArrivedAt = incoming.arrivedAt;
    } else if (mergedStatus.rank >= ParcelStatus.readyForPickup.rank) {
      mergedArrivedAt = now;
    }

    final mergedPickedUpAt = existing.pickedUpAt ??
        incoming.pickedUpAt ??
        (mergedStatus == ParcelStatus.pickedUp ? now : null);

    final mergedPhoneTail = existing.phoneTail4?.trim().isNotEmpty == true
        ? existing.phoneTail4
        : incoming.phoneTail4?.trim().isNotEmpty == true
            ? incoming.phoneTail4
            : null;
    final mergedNote = existing.note?.trim().isNotEmpty == true
        ? existing.note
        : incoming.note;
    final mergedCreatedAt = existing.createdAt > 0
        ? existing.createdAt
        : incoming.createdAt > 0
            ? incoming.createdAt
            : now;
    final mergedUpdatedAt = [existing.updatedAt, incoming.updatedAt, now]
        .reduce((a, b) => a > b ? a : b);

    return ParcelRecord(
      id: existing.id,
      trackingNo: mergedTrackingNo,
      trackingTail4: mergedTail,
      carrierCode: mergedCarrier,
      platform: mergedPlatform,
      pickupCode: mergedCode,
      stationName: mergedStation,
      stationRawName: mergedRawStation,
      status: mergedStatus,
      lastTrackSummary: mergedSummary,
      lastTracks: mergedTracks,
      lastSyncedAt: existing.lastSyncedAt > incoming.lastSyncedAt
          ? existing.lastSyncedAt
          : incoming.lastSyncedAt,
      arrivedAt: mergedArrivedAt,
      pickedUpAt: mergedPickedUpAt,
      rawSource: existing.rawSource,
      phoneTail4: mergedPhoneTail,
      note: mergedNote,
      createdAt: mergedCreatedAt,
      updatedAt: mergedUpdatedAt,
    );
  }

  /// 状态只前进且 **绝不自动核销**：已核销永远保持已核销；
  /// 查单 / 通知等合单来源传入的 `pickedUp` 不得把未核销记录变成已取
  /// （核销归档权归用户手动勾选）；其余取二者较高等级。
  ParcelStatus _advanceStatus(
    ParcelStatus existing,
    ParcelStatus incoming,
  ) {
    if (existing == ParcelStatus.pickedUp) return ParcelStatus.pickedUp;
    if (incoming == ParcelStatus.pickedUp) return existing;
    if (incoming.rank > existing.rank) return incoming;
    return existing;
  }

  String? _normalizeTrackingNo(String? raw) {
    final value = raw
        ?.trim()
        .toUpperCase()
        .replaceAll(RegExp(r'[^A-Z0-9]'), '');
    return value == null || value.isEmpty ? null : value;
  }

  String? _normalizeCarrier(String? raw) {
    final value = raw?.trim().toUpperCase();
    return value == null || value.isEmpty ? null : value;
  }

  String? _normalizePickupCode(String? raw) {
    final value = raw?.trim().toUpperCase();
    return value == null || value.isEmpty ? null : value;
  }

  String? _normalizeStation(String? raw) {
    if (raw == null || raw.trim().isEmpty) return null;
    final value = _normalizer.normalize(raw);
    return value.isEmpty ? null : value;
  }

  /// 多渠道去重时间窗：24 小时。
  static const int DEFAULT_WINDOW_MILLIS = 24 * 60 * 60 * 1000;

  /// 单卡片最多保留的近期轨迹条数。
  static const int MAX_TRACKS = 40;
}
