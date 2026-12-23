import 'parcel_models.dart';

/// 按物理驿站聚合后的待取分组。
class ParcelStationGroup {
  final String stationName;
  final List<ParcelRecord> records;

  const ParcelStationGroup({
    required this.stationName,
    required this.records,
  });

  int get count => records.length;

  String get displayName {
    final clean = stationName.trim();
    return clean.isEmpty ? ParcelStationGrouper.unknownStation : clean;
  }

  /// 卡片标题：`南区菜鸟驿站 · 待取 3 件`。
  String get title => '$displayName · 待取 $count 件';
}

/// 待取包裹的驿站分组（纯 Dart 逻辑）。
class ParcelStationGrouper {
  ParcelStationGrouper._();

  static const String unknownStation = '未识别驿站';
  static const String providerTaobao = 'taobao_cainiao';
  static const String providerPdd = 'pdd';

  static List<ParcelStationGroup> group(List<ParcelRecord> pending) {
    if (pending.isEmpty) return const [];
    final grouped = <String, List<ParcelRecord>>{};
    for (final record in pending) {
      final key = record.stationName?.trim() ?? '';
      final station = key.isEmpty ? unknownStation : key;
      grouped.putIfAbsent(station, () => []).add(record);
    }
    final result = <ParcelStationGroup>[];
    for (final entry in grouped.entries) {
      final records = [...entry.value]..sort((a, b) {
          final byArrived =
              (b.arrivedAt ?? 0).compareTo(a.arrivedAt ?? 0);
          if (byArrived != 0) return byArrived;
          return b.updatedAt.compareTo(a.updatedAt);
        });
      result.add(ParcelStationGroup(stationName: entry.key, records: records));
    }
    result.sort((a, b) {
      final aLatest =
          a.records.fold<int>(0, (m, r) => (r.arrivedAt ?? 0) > m ? r.arrivedAt ?? 0 : m);
      final bLatest =
          b.records.fold<int>(0, (m, r) => (r.arrivedAt ?? 0) > m ? r.arrivedAt ?? 0 : m);
      final byLatest = bLatest.compareTo(aLatest);
      if (byLatest != 0) return byLatest;
      return a.stationName.compareTo(b.stationName);
    });
    return result;
  }

  /// 该驿站「出示身份码」时优先打开的平台。
  static String? identityProviderForGroup(ParcelStationGroup group) =>
      identityProviderForRecords(
        group.records,
        stationName: group.displayName,
      );

  static String? identityProviderForRecords(
    List<ParcelRecord> records, {
    String? stationName,
  }) {
    final name = stationName?.trim() ?? '';
    if (name.contains('菜鸟')) return providerTaobao;
    if (name.contains('多多')) return providerPdd;
    if (records.any((r) => r.platform == ParcelPlatform.taobaoCainiao)) {
      return providerTaobao;
    }
    if (records.any((r) => r.platform == ParcelPlatform.pdd)) {
      return providerPdd;
    }
    return null;
  }

  /// 首页紧凑提醒卡的副标题：`待取 N 件 · 驿站 取件码`。
  static String? reminderSummary(List<ParcelRecord> pending) {
    final groups = group(pending);
    if (groups.isEmpty) return null;
    final first = groups.first;
    final record = first.records.isEmpty ? null : first.records.first;
    final code = record?.pickupCode?.trim() ?? '';
    final displayCode = code.isEmpty ? '取件码待补' : code;
    return '待取 ${pending.length} 件 · ${first.displayName} $displayCode';
  }
}
