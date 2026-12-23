import 'dart:convert';

import '../../core/campus_endpoints.dart';
import '../io_http.dart';
import 'carrier_detector.dart';
import 'parcel_api_config.dart';
import 'parcel_api_signatures.dart';
import 'parcel_models.dart';
import 'parcel_rules.dart';
import 'parcel_text_parser.dart';

/// 内嵌网页查单的源：百度快递（默认主源）与快递 100 H5（备选源）。
enum ParcelWebSource {
  baidu('百度快递'),
  kuaidi100('快递 100');

  final String displayName;
  const ParcelWebSource(this.displayName);
}

/// 查单成功返回的轨迹快照。
class TrackingSnapshot {
  final String trackingNo;
  final String? carrierCode;
  final ParcelStatus status;
  final String? lastTrackSummary;
  final List<String> lastTracks;
  final String? pickupCode;
  final String? stationName;
  final ParcelPlatform platform;
  final String sourceName;
  final int syncedAt;

  const TrackingSnapshot({
    required this.trackingNo,
    this.carrierCode,
    required this.status,
    this.lastTrackSummary,
    this.lastTracks = const [],
    this.pickupCode,
    this.stationName,
    this.platform = ParcelPlatform.other,
    required this.sourceName,
    required this.syncedAt,
  });
}

/// 公开查单源模板（纯本地、无 Key）。
///
/// 模板占位符：`{no}` 单号、`{com}` 快递100 承运商编码、`{carrier}` 内部承运商编码、
/// `{phone}` 手机后 4 位、`{phoneParam}` 仅在有手机后 4 位时展开为 `&phone=1234`。
class TrackingSource {
  final String name;
  final String urlTemplate;

  /// 需要先 GET 该地址换取会话 Cookie 的预热地址；null 表示该源无需预热。
  /// 仅默认移动端主源配置，测试 / 自定义源不会触发预热。
  final String? sessionWarmupUrl;

  const TrackingSource({
    required this.name,
    required this.urlTemplate,
    this.sessionWarmupUrl,
  });

  String buildUrl({
    required String trackingNo,
    required String carrierCode,
    required String kuaidi100Code,
    String? phoneTail4,
  }) {
    final tail = phoneTail4?.trim() ?? '';
    final encodedTail = tail.isEmpty ? '' : _encode(tail);
    final phoneParam = encodedTail.isEmpty ? '' : '&phone=$encodedTail';
    return urlTemplate
        .replaceAll('{no}', _encode(trackingNo))
        .replaceAll('{com}', _encode(kuaidi100Code))
        .replaceAll('{carrier}', _encode(carrierCode.toLowerCase()))
        .replaceAll('{phone}', encodedTail)
        .replaceAll('{phoneParam}', phoneParam);
  }

  static String _encode(String value) => Uri.encodeComponent(value);
}

/// 旧的纯文本取数函数（保持兼容，仅用于测试注入）。
typedef ParcelTextFetcher = Future<String?> Function(String url);

/// 一次查单 HTTP 响应：需要解析 `Set-Cookie` 与判定状态码，故不再只返回 body。
class ParcelFetchResult {
  final int statusCode;
  final String body;
  final List<String> setCookies;

  const ParcelFetchResult({
    required this.statusCode,
    required this.body,
    this.setCookies = const [],
  });

  bool get isSuccessful => statusCode >= 200 && statusCode < 300;
}

/// 可观察请求头的取数函数（测试可注入以断言 UA / Referer / Cookie）。
typedef ParcelRequestFetcher = Future<ParcelFetchResult> Function(
  String url,
  Map<String, String> headers,
);

/// 表单 POST 取数函数（快递鸟接口；测试可注入以断言签名 / 表单字段）。
typedef ParcelPostFetcher = Future<ParcelFetchResult> Function(
  String url,
  Map<String, String> headers,
  String body,
);

/// 可选 BYOK、多源查单客户端（与 Android 同构）。
///
/// 配置了有效的快递鸟 / 阿里云查单 API 时优先直连用户自己的接口，失败 / 蜜罐 / 查无结果
/// 再静默回退免 Key 公开源；百度快递 / 快递 100 网页地址由 [webQueryUrl] 提供。
class ParcelTrackingClient {
  ParcelTrackingClient({
    ParcelRules? rules,
    this.sources = DEFAULT_SOURCES,
    CarrierDetector? detector,
    ParcelTextParser? parser,
    ParcelTextFetcher? fetch,
    ParcelRequestFetcher? requestFetcher,
    ParcelPostFetcher? postFetcher,
    Future<ParcelApiConfig?> Function()? apiConfigProvider,
    int Function()? now,
  })  : rules = rules ?? ParcelRules.defaults,
        _detector = detector ?? CarrierDetector(rules ?? ParcelRules.defaults),
        _parser = parser ?? ParcelTextParser(rules ?? ParcelRules.defaults),
        _fetch = requestFetcher ??
            (fetch == null ? _defaultFetch : _fromTextFetcher(fetch)),
        _postFetch = postFetcher ?? _defaultPostFetch,
        _apiConfigProvider = apiConfigProvider,
        _now = now ?? (() => DateTime.now().millisecondsSinceEpoch);

  final ParcelRules rules;
  final List<TrackingSource> sources;
  final CarrierDetector _detector;
  final ParcelTextParser _parser;
  final ParcelRequestFetcher _fetch;
  final ParcelPostFetcher _postFetch;

  /// 可选 BYOK 查单 API 配置提供者；未注入 = 不启用任何鉴权接口。
  final Future<ParcelApiConfig?> Function()? _apiConfigProvider;
  final int Function() _now;

  /// 查单会话专用内存 Cookie：只存本次进程查单的 Set-Cookie，不写系统 / 教务 Cookie。
  final Map<String, String> _cookies = <String, String>{};

  static Future<ParcelFetchResult> _defaultFetch(
    String url,
    Map<String, String> headers,
  ) async {
    final result = await IoHttp.get(url, headers: headers);
    return ParcelFetchResult(
      statusCode: result.statusCode,
      body: result.body,
      setCookies: result.setCookies,
    );
  }

  static ParcelRequestFetcher _fromTextFetcher(ParcelTextFetcher fetch) {
    return (url, headers) async {
      final body = await fetch(url);
      if (body == null) {
        return const ParcelFetchResult(statusCode: 0, body: '');
      }
      return ParcelFetchResult(statusCode: 200, body: body);
    };
  }

  static Future<ParcelFetchResult> _defaultPostFetch(
    String url,
    Map<String, String> headers,
    String body,
  ) async {
    final result = await IoHttp.postForm(url, headers: headers, body: body);
    return ParcelFetchResult(statusCode: result.statusCode, body: result.body);
  }

  /// 同步查单。任何失败都返回 null（静默降级），不抛异常。
  Future<TrackingSnapshot?> query(
    String trackingNo, {
    String? carrierCode,
    String? phoneTail4,
  }) async {
    final detection = _detector.detect(trackingNo);
    final no = detection.normalizedTrackingNo.trim().isNotEmpty
        ? detection.normalizedTrackingNo
        : trackingNo.trim().toUpperCase();
    if (no.isEmpty) return null;
    final tail = CarrierDetector.normalizePhoneTail4(phoneTail4);

    final candidates = <String>[];
    void addCandidate(String? code) {
      final value = code?.trim().toUpperCase() ?? '';
      if (value.isNotEmpty && !candidates.contains(value)) {
        candidates.add(value);
      }
    }

    addCandidate(carrierCode);
    addCandidate(detection.carrierCode);
    for (final code in detection.candidates) {
      addCandidate(code);
    }

    // 查单优先级：用户配置的 BYOK 真实接口 > 免 Key 公开 JSON 源 > 前端内嵌网页查单。
    // 配置不完整 / 接口异常 / 蜜罐 / 查无结果都静默回退，绝不因此崩溃。
    final byok = await _loadApiConfig();
    if (byok != null) {
      try {
        final snapshot = await _queryByok(
          byok,
          no,
          carrierCode: candidates.isEmpty ? null : candidates.first,
          phoneTail4: tail,
        );
        if (snapshot != null) return snapshot;
      } catch (_) {
        // 回退免 Key 源。
      }
    }
    if (candidates.isEmpty) return null;

    // 单次查单最多预热一次会话；自定义 / 测试源未配置预热地址，不会触发额外请求。
    var attemptedSessionWarmup = false;
    for (final code in candidates) {
      final rule = rules.carrier(code);
      if (rule == null) continue;
      if (rule.requiresPhoneTail4 && tail == null) continue;
      final kuaidi100 = rule.kuaidi100Code.trim().isNotEmpty
          ? rule.kuaidi100Code
          : rule.code.toLowerCase();
      for (final source in sources) {
        final url = source.buildUrl(
          trackingNo: no,
          carrierCode: rule.code,
          kuaidi100Code: kuaidi100,
          phoneTail4: tail,
        );
        final warmupUrl = source.sessionWarmupUrl;
        if (!attemptedSessionWarmup &&
            warmupUrl != null &&
            _cookies.isEmpty) {
          attemptedSessionWarmup = true;
          await _warmUpSession(warmupUrl);
        }
        ParcelFetchResult result;
        try {
          result = await _fetch(url, _queryHeaders());
        } catch (_) {
          continue;
        }
        _rememberCookies(result.setCookies);
        if (!result.isSuccessful || result.body.isEmpty) continue;
        final snapshot = _parseResponse(result.body, no, rule, source.name);
        if (snapshot != null) return snapshot;
      }
    }
    return null;
  }

  /// 构造 H5 兜底查单 URL（公开页面，无 Key）；无已知承运商时不附带空 `com`。
  String fallbackH5Url(String trackingNo, {String? carrierCode}) {
    final normalized = _detector.normalize(trackingNo);
    final no = normalized.isNotEmpty ? normalized : trackingNo.trim();
    final resolvedCarrier =
        carrierCode?.trim().isNotEmpty == true ? carrierCode!.trim() : null;
    final effective = resolvedCarrier ?? _detector.detect(no).carrierCode;
    final com = effective == null ? '' : rules.kuaidi100Code(effective);
    final base = '$H5_QUERY_BASE?nu=${Uri.encodeComponent(no)}';
    if (com.trim().isEmpty) return base;
    return '$base&com=${Uri.encodeComponent(com)}';
  }

  /// 快递 100 H5 查单页：`https://m.kuaidi100.com/result.jsp?nu=...(&com=...)`。
  String kuaidi100WebQueryUrl(String trackingNo, {String? carrierCode}) {
    final normalized = _detector.normalize(trackingNo);
    final no = normalized.isNotEmpty ? normalized : trackingNo.trim();
    final resolvedCarrier =
        carrierCode?.trim().isNotEmpty == true ? carrierCode!.trim() : null;
    final effective = resolvedCarrier ?? _detector.detect(no).carrierCode;
    final com = effective == null ? '' : rules.kuaidi100Code(effective);
    final base = '$H5_QUERY_BASE?nu=${Uri.encodeComponent(no)}';
    if (com.trim().isEmpty) return base;
    return '$base&com=${Uri.encodeComponent(com)}';
  }

  /// 百度快递网页查单（默认主源，免 Key、极稳）：`https://m.baidu.com/s?word=单号`。
  String baiduWebQueryUrl(String trackingNo) {
    final normalized = _detector.normalize(trackingNo);
    final no = normalized.isNotEmpty ? normalized : trackingNo.trim();
    return '$BAIDU_WEB_BASE?word=${Uri.encodeComponent(no)}';
  }

  /// 按源构造内嵌网页查单 URL。
  String webQueryUrl(
    ParcelWebSource source,
    String trackingNo, {
    String? carrierCode,
  }) {
    switch (source) {
      case ParcelWebSource.baidu:
        return baiduWebQueryUrl(trackingNo);
      case ParcelWebSource.kuaidi100:
        return kuaidi100WebQueryUrl(trackingNo, carrierCode: carrierCode);
    }
  }

  /// 规则热更新：按新规则重建检测器与解析器，复用同一 HTTP 取数函数与时钟。
  ParcelTrackingClient withRules(ParcelRules newRules) => ParcelTrackingClient(
        rules: newRules,
        sources: sources,
        requestFetcher: _fetch,
        postFetcher: _postFetch,
        apiConfigProvider: _apiConfigProvider,
        now: _now,
      );

  /// 读取 BYOK 配置；任何异常都按未配置处理，绝不抛给调用方。
  Future<ParcelApiConfig?> _loadApiConfig() async {
    final provider = _apiConfigProvider;
    if (provider == null) return null;
    try {
      final config = await provider();
      if (config == null || !config.isConfigured) return null;
      return config;
    } catch (_) {
      return null;
    }
  }

  /// 按当前 BYOK 模式发起用户自己的查单接口；失败返回 null 由调用方回退免 Key 源。
  Future<TrackingSnapshot?> _queryByok(
    ParcelApiConfig config,
    String trackingNo, {
    String? carrierCode,
    String? phoneTail4,
  }) async {
    switch (config.mode) {
      case ParcelApiMode.none:
        return null;
      case ParcelApiMode.kdniao:
        return _queryKdniao(config, trackingNo, carrierCode);
      case ParcelApiMode.aliyunAppcode:
        return _queryAliyun(
          config,
          trackingNo,
          carrierCode: carrierCode,
          phoneTail4: phoneTail4,
        );
    }
  }

  /// 快递鸟免费版（RequestType=1002 / DataType=2）直连查询。
  Future<TrackingSnapshot?> _queryKdniao(
    ParcelApiConfig config,
    String trackingNo,
    String? carrierCode,
  ) async {
    final shipperCode = _kdniaoShipperCode(carrierCode);
    final requestDataMap = <String, dynamic>{'LogisticCode': trackingNo};
    if (shipperCode != null && shipperCode.isNotEmpty) {
      requestDataMap['ShipperCode'] = shipperCode;
    }
    final requestData = jsonEncode(requestDataMap);
    final dataSign = ParcelApiSignatures.kdniaoDataSignRaw(
      requestData,
      config.kdniaoAppKey,
    );
    final form = 'RequestData=${Uri.encodeQueryComponent(requestData)}'
        '&EBusinessID=${Uri.encodeQueryComponent(config.kdniaoBusinessId)}'
        '&RequestType=1002'
        '&DataType=2'
        '&DataSign=${Uri.encodeQueryComponent(dataSign)}';
    ParcelFetchResult result;
    try {
      result = await _postFetch(KDNIAO_ENDPOINT, {
        'User-Agent': USER_AGENT,
        'Accept': 'application/json, text/plain, */*',
        'Accept-Language': 'zh-CN,zh;q=0.9',
      }, form);
    } catch (_) {
      return null;
    }
    if (!result.isSuccessful || result.body.isEmpty) return null;
    final root = _decodeObject(result.body);
    if (root == null) return null;
    final success = root['Success'];
    if (success == false || success?.toString().toLowerCase() == 'false') {
      return null;
    }
    final traces = root['Traces'];
    if (traces is! List) return null;
    final tracks = <(String?, String)>[];
    for (final item in traces) {
      if (item is! Map) continue;
      final obj = Map<String, dynamic>.from(item);
      final context = (obj['AcceptStation'] ?? '').toString().trim();
      if (context.isEmpty) continue;
      final time = (obj['AcceptTime'] ?? '').toString().trim();
      tracks.add((time.isEmpty ? null : time, context));
    }
    if (tracks.isEmpty) return null;
    return _buildSnapshot(
      tracks: tracks,
      trackingNo: trackingNo,
      carrierCode: carrierCode,
      state: root['State']?.toString(),
      sourceName: 'kdniao',
      rule: rules.carrier(carrierCode),
    );
  }

  /// 阿里云市场快递 API（AppCode 鉴权，URL 模板可自由修改）。
  Future<TrackingSnapshot?> _queryAliyun(
    ParcelApiConfig config,
    String trackingNo, {
    String? carrierCode,
    String? phoneTail4,
  }) async {
    final com = carrierCode == null ? '' : rules.kuaidi100Code(carrierCode);
    final url = config.aliyunUrlTemplate
        .replaceAll('{no}', Uri.encodeComponent(trackingNo))
        .replaceAll('{com}', Uri.encodeComponent(com))
        .replaceAll(
          '{carrier}',
          Uri.encodeComponent((carrierCode ?? '').toLowerCase()),
        )
        .replaceAll('{phone}', Uri.encodeComponent(phoneTail4 ?? ''));
    ParcelFetchResult result;
    try {
      result = await _fetch(url, {
        'User-Agent': USER_AGENT,
        'Authorization': 'APPCODE ${config.aliyunAppCode}',
        'Accept': 'application/json, text/plain, */*',
        'Accept-Language': 'zh-CN,zh;q=0.9',
      });
    } catch (_) {
      return null;
    }
    if (!result.isSuccessful || result.body.isEmpty) return null;
    final root = _decodeObject(result.body);
    if (root == null) return null;

    final objects = <Map<String, dynamic>>[];
    void collectArray(dynamic element) {
      if (element is List) {
        for (final item in element) {
          if (item is Map) objects.add(Map<String, dynamic>.from(item));
        }
      }
    }

    void collectObject(Map<String, dynamic>? container) {
      if (container == null) return;
      collectArray(container['list']);
      collectArray(container['data']);
      collectArray(container['traces']);
      if (container.containsKey('ftime') || container.containsKey('time')) {
        objects.add(container);
      }
    }

    final dynamic resultField = root['result'];
    if (resultField is Map) {
      final resultObj = Map<String, dynamic>.from(resultField);
      collectArray(resultObj['list']);
      collectArray(resultObj['data']);
      if (resultObj['data'] is Map) {
        collectObject(Map<String, dynamic>.from(resultObj['data'] as Map));
      }
      if (resultObj.containsKey('ftime') || resultObj.containsKey('time')) {
        objects.add(resultObj);
      }
    } else {
      collectArray(resultField);
    }
    final dynamic dataField = root['data'];
    if (dataField is List) {
      collectArray(dataField);
    } else if (dataField is Map) {
      collectObject(Map<String, dynamic>.from(dataField));
    }

    final tracks = <(String?, String)>[];
    final seen = <String>{};
    for (final obj in objects) {
      final context = _firstString(obj, const [
        'context',
        'status',
        'AcceptStation',
        'remark',
        'desc',
        'statusText',
        'message',
      ]);
      if (context == null) continue;
      final time = _firstString(obj, const [
        'time',
        'ftime',
        'AcceptTime',
        'date',
        'datetime',
      ]);
      final key = '$time\u0000$context';
      if (!seen.add(key)) continue;
      tracks.add((time, context));
    }
    if (tracks.isEmpty) return null;
    final resultObj =
        root['result'] is Map ? Map<String, dynamic>.from(root['result'] as Map) : null;
    final state = root['state']?.toString() ?? resultObj?['state']?.toString();
    return _buildSnapshot(
      tracks: tracks,
      trackingNo: trackingNo,
      carrierCode: carrierCode,
      state: state,
      sourceName: 'aliyun-appcode',
      rule: rules.carrier(carrierCode),
    );
  }

  Map<String, dynamic>? _decodeObject(String body) {
    try {
      final decoded = jsonDecode(body);
      if (decoded is Map) return Map<String, dynamic>.from(decoded);
    } catch (_) {
      // 非 JSON（HTML 验证码 / 限流页）直接按失败处理。
    }
    return null;
  }

  String? _firstString(Map<String, dynamic> obj, List<String> keys) {
    for (final key in keys) {
      final value = obj[key]?.toString().trim();
      if (value != null && value.isNotEmpty) return value;
    }
    return null;
  }

  String? _kdniaoShipperCode(String? carrierCode) {
    final code = carrierCode?.trim().toUpperCase() ?? '';
    if (code.isEmpty) return null;
    if (code == 'JT') return 'JTSD';
    return code;
  }

  static const String SESSION_BASE_URL = 'https://m.kuaidi100.com/';
  static const String SESSION_ORIGIN = 'https://m.kuaidi100.com';
  static const String USER_AGENT = CampusEndpoints.mobileBrowserUserAgent;

  /// 静默访问移动端首页换取会话 Cookie；失败 / 超时直接忽略并继续查单。
  Future<void> _warmUpSession(String url) async {
    try {
      final result = await _fetch(url, const {
        'User-Agent': USER_AGENT,
        'Accept':
            'text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,*/*;q=0.8',
        'Accept-Language': 'zh-CN,zh;q=0.9',
      });
      _rememberCookies(result.setCookies);
    } catch (_) {
      // 预热失败不阻塞查单：继续用当前 Cookie 状态请求，由上层多源降级兜底。
    }
  }

  Map<String, String> _queryHeaders() {
    final headers = <String, String>{
      'User-Agent': USER_AGENT,
      'Accept': 'application/json, text/javascript, */*; q=0.01',
      'Accept-Language': 'zh-CN,zh;q=0.9',
      'Referer': SESSION_BASE_URL,
      'Origin': SESSION_ORIGIN,
      'X-Requested-With': 'XMLHttpRequest',
    };
    final cookie = _cookieHeader();
    if (cookie != null) headers['Cookie'] = cookie;
    return headers;
  }

  String? _cookieHeader() {
    if (_cookies.isEmpty) return null;
    final names = _cookies.keys.toList()..sort();
    return names.map((name) => '$name=${_cookies[name]}').join('; ');
  }

  void _rememberCookies(List<String> setCookies) {
    for (final raw in setCookies) {
      final first = raw.split(';').first.trim();
      final index = first.indexOf('=');
      if (index <= 0) continue;
      final name = first.substring(0, index).trim();
      final value = first.substring(index + 1).trim();
      if (name.isNotEmpty) _cookies[name] = value;
    }
  }

  TrackingSnapshot? _parseResponse(
    String body,
    String trackingNo,
    CarrierRule rule,
    String sourceName,
  ) {
    final root = _decodeObject(body);
    if (root == null) return null;
    final status = root['status']?.toString().trim();
    if (status != null && status.isNotEmpty && status != '200') return null;
    final rawData = root['data'];
    if (rawData is! List || rawData.isEmpty) return null;

    final tracks = <(String?, String)>[];
    for (final item in rawData) {
      if (item is! Map) continue;
      final obj = Map<String, dynamic>.from(item);
      final context = (obj['context'] ?? '').toString().trim();
      if (context.isEmpty) continue;
      var time = (obj['ftime'] ?? '').toString().trim();
      if (time.isEmpty) time = (obj['time'] ?? '').toString().trim();
      tracks.add((time.isEmpty ? null : time, context));
    }
    if (tracks.isEmpty) return null;
    return _buildSnapshot(
      tracks: tracks,
      trackingNo: trackingNo,
      carrierCode: rule.code,
      state: root['state']?.toString(),
      sourceName: sourceName,
      rule: rule,
    );
  }

  /// 把任意查单源（公开 JSON / 快递鸟 / 阿里云）的轨迹统一转成 [TrackingSnapshot]。
  ///
  /// 铁律：这里**绝不产生 pickedUp**。`state=3` / 已签收只影响文案解析，
  /// 是否待取由取件码 / 驿站 / 最新轨迹关键词决定；核销归档权始终归用户。
  TrackingSnapshot? _buildSnapshot({
    required List<(String?, String)> tracks,
    required String trackingNo,
    required String? carrierCode,
    required String? state,
    required String sourceName,
    required CarrierRule? rule,
  }) {
    if (tracks.isEmpty) return null;
    final contexts = tracks.map((e) => e.$2).toList();
    // 反爬蜜罐假轨迹与「查无结果」硬熔断：返回 null 交给上层换源 / 降级，绝不落库展示。
    if (isHoneypotTracks(contexts) || isNoResultOnly(contexts)) return null;

    final combinedContext = contexts.join('\n');
    final notices = _parser.parse(combinedContext);
    ParsedParcelNotice? pickupNotice;
    for (final notice in notices) {
      if (notice.pickupCode != null && notice.pickupCode!.trim().isNotEmpty) {
        pickupNotice = notice;
        break;
      }
    }
    pickupNotice ??= notices
        .where((notice) =>
            notice.stationName != null && notice.stationName!.trim().isNotEmpty)
        .firstOrNull;
    final pickupCode = pickupNotice?.pickupCode;
    final stationName = pickupNotice?.stationName ?? pickupNotice?.stationRawName;

    final normalizedState = state?.trim();
    final latestTrack = tracks.first.$2;
    // 核销归档权归用户：查单结果绝不置为 pickedUp。
    // state=3 / 已签收在国内常被驿站代收 / 提前签收 / 旧单号历史轨迹复用，必须靠文案细分。
    final pickupInbound = pickupCode != null ||
        (pickupNotice?.isPickupReady == true && stationName != null) ||
        PICKUP_INBOUND_KEYWORDS.any((keyword) => latestTrack.contains(keyword));
    final outForDelivery = normalizedState == '5' ||
        DELIVERY_KEYWORDS.any((keyword) => latestTrack.contains(keyword));
    final ParcelStatus statusEnum;
    if (pickupInbound) {
      statusEnum = ParcelStatus.readyForPickup;
    } else if (outForDelivery) {
      statusEnum = ParcelStatus.outForDelivery;
    } else {
      statusEnum = ParcelStatus.inTransit;
    }
    final platform = pickupNotice != null &&
            pickupNotice.platform != ParcelPlatform.other
        ? pickupNotice.platform
        : rule?.code == 'JD'
            ? ParcelPlatform.jd
            : ParcelPlatform.other;
    final displayTracks = tracks
        .map((e) => e.$1 == null ? e.$2 : '${e.$1} ${e.$2}')
        .take(ParcelMergerConstants.maxTracks)
        .toList();

    return TrackingSnapshot(
      trackingNo: trackingNo,
      carrierCode: carrierCode ?? rule?.code,
      status: statusEnum,
      lastTrackSummary: tracks.first.$2,
      lastTracks: displayTracks,
      pickupCode: pickupCode,
      stationName: stationName,
      platform: platform,
      sourceName: sourceName,
      syncedAt: _now(),
    );
  }

  static const String H5_QUERY_BASE = 'https://m.kuaidi100.com/result.jsp';
  static const String BAIDU_WEB_BASE = 'https://m.baidu.com/s';
  static const String KDNIAO_ENDPOINT =
      'https://api.kdniao.com/Ebusiness/EbusinessOrderHandle.aspx';

  /// 最新轨迹命中这些入库 / 待取关键词才推进到 readyForPickup。
  static const List<String> PICKUP_INBOUND_KEYWORDS = [
    '驿站',
    '快递柜',
    '丰巢',
    '代收',
    '待取',
    '自提',
    '取件码',
    '已入库',
    '存放',
  ];

  /// 最新轨迹命中这些派送关键词推进到 outForDelivery。
  static const List<String> DELIVERY_KEYWORDS = [
    '派送中',
    '派件中',
    '正在为您派件',
  ];

  /// 默认查询源：快递100 公开 JSON 接口（主 / 备两个版本，均免 Key）。
  /// 主源是移动端 m 站（需先访问首页换取会话 Cookie）；备选源是 www 站 resultv2 版本。
  static const List<TrackingSource> DEFAULT_SOURCES = [
    TrackingSource(
      name: 'kuaidi100-json',
      urlTemplate:
          'https://m.kuaidi100.com/query?type={com}&postid={no}&id=1&valicode=&temp=0.5{phoneParam}',
      sessionWarmupUrl: SESSION_BASE_URL,
    ),
    TrackingSource(
      name: 'kuaidi100-json-basic',
      urlTemplate:
          'https://www.kuaidi100.com/query?type={com}&postid={no}&resultv2=1{phoneParam}',
    ),
  ];
}

/// 反爬蜜罐假轨迹判定（纯函数）。
///
/// 快递100 对缺少会话 / 指纹异常的自定义 UA 请求会返回 `status=200` 的伪造轨迹：
/// - 联系电话占位 `000-0000-0001`；
/// - 固定揽收员「小周」；
/// - 同一响应中多个不同营业点反复 `快件已由【` 揽收。
/// 命中任一特征即判定为假数据，调用方必须立即丢弃并换源 / 降级。
bool isHoneypotTracks(List<String> tracks) {
  var pickupCount = 0;
  for (final track in tracks) {
    if (track.contains('000-0000-0001')) return true;
    final compact = track.replaceAll(RegExp(r'\s+'), '');
    if (compact.contains('揽收员：小周') || compact.contains('揽收员:小周')) {
      return true;
    }
    pickupCount += _countOccurrences(track, '快件已由【');
    if (pickupCount >= 2) return true;
  }
  return false;
}

/// 仅「查无结果」类空响应判定（纯函数）。
///
/// 快递100 对空单同样返回 `status=200`，但 data 里只有「查无结果 / 暂无物流信息 /
/// 暂无轨迹 / 无此单号」。此类响应必须返回 null，绝不能覆盖已有轨迹或落库。
bool isNoResultOnly(List<String> tracks) {
  if (tracks.isEmpty) return false;
  return tracks.every((track) {
    final normalized =
        track.replaceAll(RegExp(r'\s+'), '').replaceAll(RegExp(r'[。.！!，,；;]+'), '');
    return _noResultMarkers.contains(normalized);
  });
}

const Set<String> _noResultMarkers = {
  '查无结果',
  '暂无物流信息',
  '暂无轨迹',
  '无此单号',
};

int _countOccurrences(String text, String needle) {
  if (needle.isEmpty) return 0;
  var count = 0;
  var index = text.indexOf(needle);
  while (index >= 0) {
    count++;
    index = text.indexOf(needle, index + needle.length);
  }
  return count;
}

/// 自动轮询退避策略（纯函数）。
class ParcelPollingPolicy {
  ParcelPollingPolicy._();

  static const int IN_TRANSIT_COOLDOWN_MILLIS = 90 * 60 * 1000;
  static const int OUT_FOR_DELIVERY_COOLDOWN_MILLIS = 20 * 60 * 1000;

  static int? cooldownMillis(ParcelStatus status) {
    switch (status) {
      case ParcelStatus.inTransit:
        return IN_TRANSIT_COOLDOWN_MILLIS;
      case ParcelStatus.outForDelivery:
        return OUT_FOR_DELIVERY_COOLDOWN_MILLIS;
      case ParcelStatus.readyForPickup:
      case ParcelStatus.pickedUp:
        return null;
    }
  }

  static bool shouldAutoPoll(ParcelStatus status, int lastSyncedAt, int now) {
    final cooldown = cooldownMillis(status);
    if (cooldown == null) return false;
    if (lastSyncedAt <= 0) return true;
    return now - lastSyncedAt >= cooldown;
  }

  static bool shouldPoll(
    ParcelStatus status,
    int lastSyncedAt,
    int now, {
    bool force = false,
  }) =>
      force || shouldAutoPoll(status, lastSyncedAt, now);

  static int? nextAutoPollAt(ParcelStatus status, int lastSyncedAt) {
    final cooldown = cooldownMillis(status);
    if (cooldown == null) return null;
    return (lastSyncedAt < 0 ? 0 : lastSyncedAt) + cooldown;
  }
}

/// 仅用于避免把 merger 常量重复暴露。
class ParcelMergerConstants {
  static const int maxTracks = 40;
}
