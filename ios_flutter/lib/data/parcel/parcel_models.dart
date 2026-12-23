/// 包裹生命周期状态（顺序即推进方向，只能前进不能回退）。
enum ParcelStatus {
  inTransit('IN_TRANSIT'),
  outForDelivery('OUT_FOR_DELIVERY'),
  readyForPickup('READY_FOR_PICKUP'),
  pickedUp('PICKED_UP');

  final String storageKey;
  const ParcelStatus(this.storageKey);

  int get rank => index;

  bool get isFinal => this == ParcelStatus.pickedUp;

  static ParcelStatus fromStorage(Object? raw) {
    final text = raw?.toString().trim().toUpperCase() ?? '';
    for (final value in ParcelStatus.values) {
      if (value.storageKey == text) return value;
    }
    return ParcelStatus.inTransit;
  }
}

/// 电商 / 驿站来源平台。
enum ParcelPlatform {
  taobaoCainiao('TAOBAO_CAINIAO', '淘宝 / 菜鸟'),
  pdd('PDD', '拼多多'),
  jd('JD', '京东'),
  douyin('DOUYIN', '抖音商城'),
  vipshop('VIPSHOP', '唯品会'),
  other('OTHER', '其他');

  final String storageKey;
  final String displayName;
  const ParcelPlatform(this.storageKey, this.displayName);

  static ParcelPlatform fromStorage(Object? raw) {
    final text = raw?.toString().trim().toUpperCase() ?? '';
    for (final value in ParcelPlatform.values) {
      if (value.storageKey == text) return value;
    }
    return ParcelPlatform.other;
  }
}

/// 记录来源渠道。
enum ParcelRawSource {
  manual('MANUAL'),
  notification('NOTIFICATION'),
  sms('SMS'),
  webviewSync('WEBVIEW_SYNC'),
  clipboard('CLIPBOARD'),
  share('SHARE'),
  iosShortcut('IOS_SHORTCUT');

  final String storageKey;
  const ParcelRawSource(this.storageKey);

  static ParcelRawSource fromStorage(Object? raw) {
    final text = raw?.toString().trim().toUpperCase() ?? '';
    for (final value in ParcelRawSource.values) {
      if (value.storageKey == text) return value;
    }
    return ParcelRawSource.manual;
  }
}

/// 拼多多打开模式：官方 App 一键直达（默认）或网页版（实验性）。
enum PddOpenMode {
  webview('webview'),
  scheme('scheme');

  final String storageKey;
  const PddOpenMode(this.storageKey);

  static PddOpenMode fromStorage(Object? raw) {
    final text = raw?.toString().trim().toLowerCase() ?? '';
    for (final value in PddOpenMode.values) {
      if (value.storageKey == text) return value;
    }
    return PddOpenMode.scheme;
  }
}

/// 快递聚合领域模型（与 Android `ParcelRecord` 一一对应）。
class ParcelRecord {
  final String id;
  final String? trackingNo;
  final String? trackingTail4;
  final String? carrierCode;
  final ParcelPlatform platform;
  final String? pickupCode;
  final String? stationName;
  final String? stationRawName;
  final ParcelStatus status;
  final String? lastTrackSummary;
  final List<String> lastTracks;
  final int lastSyncedAt;
  final int? arrivedAt;
  final int? pickedUpAt;
  final ParcelRawSource rawSource;
  final String? phoneTail4;
  final String? note;
  final int createdAt;
  final int updatedAt;

  const ParcelRecord({
    this.id = '',
    this.trackingNo,
    this.trackingTail4,
    this.carrierCode,
    this.platform = ParcelPlatform.other,
    this.pickupCode,
    this.stationName,
    this.stationRawName,
    this.status = ParcelStatus.inTransit,
    this.lastTrackSummary,
    this.lastTracks = const [],
    this.lastSyncedAt = 0,
    this.arrivedAt,
    this.pickedUpAt,
    this.rawSource = ParcelRawSource.manual,
    this.phoneTail4,
    this.note,
    this.createdAt = 0,
    this.updatedAt = 0,
  });

  /// 单号后 4 位：优先显式字段，缺失时从完整单号推导（仅字母数字）。
  String? get effectiveTrackingTail4 {
    final explicit = trackingTail4?.trim();
    if (explicit != null && explicit.isNotEmpty) return explicit.toUpperCase();
    final no = trackingNo
            ?.trim()
            .toUpperCase()
            .replaceAll(RegExp(r'[^A-Z0-9]'), '') ??
        '';
    if (no.isEmpty) return null;
    return no.length <= 4 ? no : no.substring(no.length - 4);
  }

  ParcelRecord copyWith({
    String? id,
    String? trackingNo,
    String? trackingTail4,
    String? carrierCode,
    ParcelPlatform? platform,
    String? pickupCode,
    String? stationName,
    String? stationRawName,
    ParcelStatus? status,
    String? lastTrackSummary,
    List<String>? lastTracks,
    int? lastSyncedAt,
    int? arrivedAt,
    int? pickedUpAt,
    ParcelRawSource? rawSource,
    String? phoneTail4,
    String? note,
    int? createdAt,
    int? updatedAt,
    bool clearArrivedAt = false,
    bool clearPickedUpAt = false,
    bool clearStation = false,
    bool clearPickupCode = false,
    bool clearTrackHistory = false,
  }) =>
      ParcelRecord(
        id: id ?? this.id,
        trackingNo: trackingNo ?? this.trackingNo,
        trackingTail4: trackingTail4 ?? this.trackingTail4,
        carrierCode: carrierCode ?? this.carrierCode,
        platform: platform ?? this.platform,
        pickupCode: clearPickupCode ? null : (pickupCode ?? this.pickupCode),
        stationName: clearStation ? null : (stationName ?? this.stationName),
        stationRawName: stationRawName ?? this.stationRawName,
        status: status ?? this.status,
        lastTrackSummary:
            clearTrackHistory ? null : (lastTrackSummary ?? this.lastTrackSummary),
        lastTracks:
            clearTrackHistory ? const [] : (lastTracks ?? this.lastTracks),
        lastSyncedAt: lastSyncedAt ?? this.lastSyncedAt,
        arrivedAt: clearArrivedAt ? null : (arrivedAt ?? this.arrivedAt),
        pickedUpAt: clearPickedUpAt ? null : (pickedUpAt ?? this.pickedUpAt),
        rawSource: rawSource ?? this.rawSource,
        phoneTail4: phoneTail4 ?? this.phoneTail4,
        note: note ?? this.note,
        createdAt: createdAt ?? this.createdAt,
        updatedAt: updatedAt ?? this.updatedAt,
      );

  Map<String, dynamic> toJson() => {
        'id': id,
        'trackingNo': trackingNo,
        'trackingTail4': trackingTail4,
        'carrierCode': carrierCode,
        'platform': platform.storageKey,
        'pickupCode': pickupCode,
        'stationName': stationName,
        'stationRawName': stationRawName,
        'status': status.storageKey,
        'lastTrackSummary': lastTrackSummary,
        'lastTracks': lastTracks,
        'lastSyncedAt': lastSyncedAt,
        'arrivedAt': arrivedAt,
        'pickedUpAt': pickedUpAt,
        'rawSource': rawSource.storageKey,
        'phoneTail4': phoneTail4,
        'note': note,
        'createdAt': createdAt,
        'updatedAt': updatedAt,
      };

  factory ParcelRecord.fromJson(Map<String, dynamic> json) {
    final rawTracks = json['lastTracks'];
    final tracks = rawTracks is List
        ? rawTracks
            .map((e) => e?.toString().trim() ?? '')
            .where((e) => e.isNotEmpty)
            .toList()
        : <String>[];
    return ParcelRecord(
      id: _text(json['id']) ?? '',
      trackingNo: _text(json['trackingNo']),
      trackingTail4: _text(json['trackingTail4']),
      carrierCode: _text(json['carrierCode']),
      platform: ParcelPlatform.fromStorage(json['platform']),
      pickupCode: _text(json['pickupCode']),
      stationName: _text(json['stationName']),
      stationRawName: _text(json['stationRawName']),
      status: ParcelStatus.fromStorage(json['status']),
      lastTrackSummary: _text(json['lastTrackSummary']),
      lastTracks: tracks,
      lastSyncedAt: (json['lastSyncedAt'] as num?)?.toInt() ?? 0,
      arrivedAt: (json['arrivedAt'] as num?)?.toInt(),
      pickedUpAt: (json['pickedUpAt'] as num?)?.toInt(),
      rawSource: ParcelRawSource.fromStorage(json['rawSource']),
      phoneTail4: _text(json['phoneTail4']),
      note: _text(json['note']),
      createdAt: (json['createdAt'] as num?)?.toInt() ?? 0,
      updatedAt: (json['updatedAt'] as num?)?.toInt() ?? 0,
    );
  }

  static String? _text(Object? raw) {
    if (raw == null) return null;
    final value = raw.toString().trim();
    return value.isEmpty ? null : value;
  }
}
