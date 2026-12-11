import 'dart:convert';
import 'dart:math';
import 'dart:typed_data';

import 'package:cryptography/cryptography.dart';

import '../network/campus_http_client.dart';
import 'claim_code.dart';
import 'claim_crypto.dart';
import 'claim_device_key.dart';

/// 官网 `cp_claim` **v2** 基地址（与官网 `DEFAULT_BASE_URL` 一致，可注入以便单测指向假服务端）。
const String defaultClaimBaseUrl = 'https://ecut.app.ncxiaofeng.top';

/// 一次 POST 的响应；只暴露状态码与文本，避免把 HTTP 实现泄漏进可注入的传输层。
class ClaimHttpResponse {
  const ClaimHttpResponse(this.statusCode, this.body);

  final int statusCode;
  final String body;
}

/// HTTP 传输层的可注入抽象。
///
/// 这里刻意只有 `post`：`cp_claim` v2 **没有** DELETE / 阅后即焚接口
/// （服务端在 `fetch` 成功时自行删除会话），从类型层面就杜绝旧版 v1 的销毁逻辑复活。
abstract class ClaimHttpTransport {
  Future<ClaimHttpResponse> post(String url, Map<String, dynamic> body);
}

/// 真实传输层：复用 [CampusHttpClient]，但**不带任何 Cookie**（领取与校内登录态无关）。
class CampusHttpClaimTransport implements ClaimHttpTransport {
  CampusHttpClaimTransport(this._client, {this.maxResponseBytes = 16384});

  final CampusHttpClient _client;
  final int maxResponseBytes;

  @override
  Future<ClaimHttpResponse> post(String url, Map<String, dynamic> body) async {
    final response = await _client.postJson(url, body, useCookies: false);
    if (response.body.length > maxResponseBytes) {
      throw ClaimException('官网返回内容异常（体积超限）');
    }
    return ClaimHttpResponse(response.statusCode, response.body);
  }
}

/// 面向用户的领取失败：message 可直接展示，code / httpStatus 便于诊断与测试断言。
class ClaimException implements Exception {
  const ClaimException(this.message, {this.code, this.httpStatus = 0});

  final String message;
  final String? code;
  final int httpStatus;

  @override
  String toString() => message;
}

/// 官网返回的密文信封（`v2`）。
class ClaimEnvelope {
  const ClaimEnvelope({
    required this.version,
    required this.code,
    required this.serverPub,
    required this.salt,
    required this.iv,
    required this.ct,
  });

  final int version;
  final String code;
  final String serverPub;
  final String salt;
  final String iv;
  final String ct;

  static ClaimEnvelope? fromJson(Object? raw) {
    if (raw is! Map<String, dynamic>) return null;
    final serverPub = _stringOrNull(raw['serverPub']);
    final salt = _stringOrNull(raw['salt']);
    final iv = _stringOrNull(raw['iv']);
    final ct = _stringOrNull(raw['ct']);
    final code = _stringOrNull(raw['code']);
    if (serverPub == null || salt == null || iv == null || ct == null || code == null) {
      return null;
    }
    final version = raw['v'] is num ? (raw['v'] as num).toInt() : 0;
    return ClaimEnvelope(
      version: version,
      code: code,
      serverPub: serverPub,
      salt: salt,
      iv: iv,
      ct: ct,
    );
  }
}

/// `fetch` 的两种正常结果：仍在等待网页验证 / 已经拿到可解密信封。
class ClaimFetchResult {
  const ClaimFetchResult.pending()
      : ready = false,
        values = const {},
        sealedFields = const {},
        scope = '';

  const ClaimFetchResult.ready({
    required this.values,
    required this.sealedFields,
    required this.scope,
  }) : ready = true;

  final bool ready;
  final Map<String, String> values;
  final Set<String> sealedFields;
  final String scope;
}

/// `init` 成功后的领取会话（设备短码 + 过期时间 + 网页回跳地址）。
///
/// **临时 ECDH 私钥只活在内存里**：用完 / 取消 / 过期立刻 [destroy]，
/// 绝不写 Keychain 或日志；进程被杀后该会话自动作废。
class ActiveClaimSession {
  ActiveClaimSession({
    required this.code,
    required this.claimUrl,
    required this.expiresAtEpochSec,
    required this.deviceId,
    required this.ephemeralPublicRaw,
    required EcKeyPair ephemeralKeyPair,
  }) : _ephemeralKeyPair = ephemeralKeyPair;

  final String code;
  final String claimUrl;
  final int expiresAtEpochSec;
  final String deviceId;
  final Uint8List ephemeralPublicRaw;

  EcKeyPair? _ephemeralKeyPair;

  bool isExpired(int nowEpochSec) => nowEpochSec >= expiresAtEpochSec;

  EcKeyPair get ephemeralKeyPair {
    final pair = _ephemeralKeyPair;
    if (pair == null) {
      throw const ClaimException('本次领取会话已失效，请重新获取本机领取码');
    }
    return pair;
  }

  /// 立刻清空内存中的临时私钥与临时公钥（幂等）。
  void destroy() {
    _ephemeralKeyPair = null;
    ephemeralPublicRaw.fillRange(0, ephemeralPublicRaw.length, 0);
  }
}

/// 进程内的「本次领取会话」容器：临时私钥必须跨「切浏览器验证 → 回跳拉取」存活，
/// 但只存在内存；过期会话在读取时顺手销毁。
class ClaimSessionStore {
  ClaimSessionStore({DateTime Function()? clock}) : _clock = clock ?? DateTime.now;

  final DateTime Function() _clock;

  ActiveClaimSession? _session;

  ActiveClaimSession? get current {
    final session = _session;
    if (session == null) return null;
    final now = _clock().millisecondsSinceEpoch ~/ 1000;
    if (session.isExpired(now)) {
      session.destroy();
      _session = null;
      return null;
    }
    return session;
  }

  void put(ActiveClaimSession session) {
    final previous = _session;
    _session = session;
    if (previous != null && !identical(previous, session)) previous.destroy();
  }

  void clear() {
    _session?.destroy();
    _session = null;
  }
}

/// `cp_claim` v2 客户端：`init` 取设备短码 → 用户在网页提交兑换码 → `fetch` 拉取并解密。
///
/// 契约逐字节对齐官网 `functions/api/claim/`：
/// - `init` 签名原文 `init|devicePub|ephemeralPub|ts|nonce`；
/// - `fetch` 签名原文 `fetch|code|ts|nonce`；
/// - 202 = pending，200 = ready（`envelope` 用内存中的临时私钥解），其它状态取 `message`。
class CpClaimV2Client {
  CpClaimV2Client({
    required ClaimHttpTransport transport,
    required ClaimDeviceKeyStore deviceKeyStore,
    String baseUrl = defaultClaimBaseUrl,
    String platform = 'ios',
    DateTime Function()? clock,
    String Function()? nonceFactory,
  })  : _transport = transport,
        _deviceKeyStore = deviceKeyStore,
        _baseUrl = baseUrl.trim().replaceAll(RegExp(r'/+$'), ''),
        _platform = platform,
        _clock = clock ?? DateTime.now,
        _nonceFactory = nonceFactory ?? _randomNonce;

  final ClaimHttpTransport _transport;
  final ClaimDeviceKeyStore _deviceKeyStore;
  final String _baseUrl;
  final String _platform;
  final DateTime Function() _clock;
  final String Function() _nonceFactory;

  int get _nowEpochSec => _clock().millisecondsSinceEpoch ~/ 1000;

  /// 发起领取：生成一次性 ECDH 密钥对 → `POST /api/claim/init`。
  Future<ActiveClaimSession> initClaim() async {
    final deviceKey = await _loadDeviceKey();
    final ephemeralKeyPair = await CpClaimCrypto.ecdh.newKeyPair();
    final ephemeralPublic = await ephemeralKeyPair.extractPublicKey();
    final ephemeralPubRaw = CpClaimCrypto.encodeEcPublicKey(ephemeralPublic);

    final devicePub = CpClaimCrypto.base64UrlEncode(deviceKey.publicKeyRaw);
    final ephemeralPub = CpClaimCrypto.base64UrlEncode(ephemeralPubRaw);
    final ts = _nowEpochSec;
    final nonce = _nonceFactory();
    final signature = CpClaimCrypto.base64UrlEncode(
      await _sign(deviceKey, CpClaimCrypto.buildInitSignMessage(devicePub, ephemeralPub, ts, nonce)),
    );

    final response = await _post('/api/claim/init', {
      'devicePub': devicePub,
      'ephemeralPub': ephemeralPub,
      'ts': ts,
      'nonce': nonce,
      'platform': _platform,
      'sig': signature,
    });

    if (response.statusCode < 200 || response.statusCode >= 300) {
      throw _failureFrom(response, '领取码申请失败');
    }
    final json = _parseObject(response.body);
    if (json == null) throw const ClaimException('官网返回格式异常，请稍后重试');
    if (json['ok'] == false) {
      throw ClaimException(
        _stringOrNull(json['message']) ?? '领取码申请失败',
        code: _stringOrNull(json['code']),
        httpStatus: response.statusCode,
      );
    }
    final code = _stringOrNull(json['code']);
    if (code == null) throw const ClaimException('官网未返回领取码，请稍后重试');
    final expiresAt = json['expiresAt'] is num
        ? (json['expiresAt'] as num).toInt()
        : ts + 300;
    final claimUrl = _stringOrNull(json['claimUrl']) ??
        '$_baseUrl/claim?code=${Uri.encodeComponent(code)}';

    return ActiveClaimSession(
      code: code,
      claimUrl: claimUrl,
      expiresAtEpochSec: expiresAt,
      deviceId: CpClaimCrypto.deviceId(deviceKey.publicKeyRaw),
      ephemeralPublicRaw: ephemeralPubRaw,
      ephemeralKeyPair: ephemeralKeyPair,
    );
  }

  /// 拉取并解密配置信封；pending 时返回 [ClaimFetchResult.ready] == false。
  Future<ClaimFetchResult> fetchClaim(ActiveClaimSession session) async {
    final deviceKey = await _loadDeviceKey();
    final ts = _nowEpochSec;
    final nonce = _nonceFactory();
    final signature = CpClaimCrypto.base64UrlEncode(
      await _sign(deviceKey, CpClaimCrypto.buildFetchSignMessage(session.code, ts, nonce)),
    );

    final response = await _post('/api/claim/fetch', {
      'code': session.code,
      'ts': ts,
      'nonce': nonce,
      'sig': signature,
    });

    if (response.statusCode == 202) {
      // 契约：202 { ok:false, status:"pending", message:"等待官网验证完成" }
      final status = _stringOrNull(_parseObject(response.body)?['status']);
      if (status != null && status != 'pending') {
        throw ClaimException('官网返回了未知状态：$status', httpStatus: 202);
      }
      return const ClaimFetchResult.pending();
    }
    if (response.statusCode < 200 || response.statusCode >= 300) {
      throw _failureFrom(response, '拉取配置失败');
    }

    final json = _parseObject(response.body);
    if (json == null) throw const ClaimException('官网返回格式异常，请稍后重试');
    final status = _stringOrNull(json['status']);
    if (status != null && status != 'ready') {
      throw ClaimException('官网正在处理，请稍后重试', code: status, httpStatus: response.statusCode);
    }
    final envelope = ClaimEnvelope.fromJson(json['envelope']);
    if (envelope == null) {
      throw const ClaimException('配置信封格式不正确，请重新获取领取码');
    }
    return _decryptEnvelope(deviceKey, session, envelope);
  }

  Future<ClaimFetchResult> _decryptEnvelope(
    ClaimDeviceKey deviceKey,
    ActiveClaimSession session,
    ClaimEnvelope envelope,
  ) async {
    if (envelope.version != 2) {
      throw const ClaimException('配置信封版本不受支持，请更新 App');
    }
    if (deviceKey.deviceId != session.deviceId) {
      throw const ClaimException('本机设备密钥已变更，请重新获取领取码');
    }
    // 信封里的 code 是服务端规范化后的展示格式（XXXX-XXXX），必须与本次会话同码。
    if (ClaimCode.normalize(envelope.code) != ClaimCode.normalize(session.code)) {
      throw const ClaimException('配置信封与当前领取码不匹配，请重新获取领取码');
    }

    late final Uint8List plaintext;
    try {
      plaintext = await CpClaimCrypto.decryptEnvelope(
        ephemeralKeyPair: session.ephemeralKeyPair,
        serverPubBase64Url: envelope.serverPub,
        saltBase64Url: envelope.salt,
        ivBase64Url: envelope.iv,
        ciphertextBase64Url: envelope.ct,
        code: envelope.code,
        deviceId: session.deviceId,
      );
    } catch (_) {
      throw const ClaimException('配置解密失败，请重新获取领取码后重试');
    }

    final payload = _parseObject(utf8.decode(plaintext, allowMalformed: true));
    if (payload == null) {
      throw const ClaimException('配置内容格式异常，请重新获取领取码');
    }
    final version = payload['v'] is num ? (payload['v'] as num).toInt() : 0;
    if (version != 2) {
      throw const ClaimException('配置内容版本不受支持，请更新 App');
    }

    final values = <String, String>{};
    final sealedFields = <String>{};
    final electricity = _stringOrNull(payload['e']);
    if (electricity != null) {
      values['electricity.operator.pwd'] = electricity;
      sealedFields.add('e');
    }
    final ujing = _stringOrNull(payload['u']);
    if (ujing != null) {
      values['ujing.hmac.key'] = ujing;
      sealedFields.add('u');
    }
    final huilife = _stringOrNull(payload['h']);
    if (huilife != null) {
      values['huilife.app.sign.salt'] = huilife;
      sealedFields.add('h');
    }
    if (values.isEmpty) {
      throw const ClaimException('配置信封里没有可导入的参数');
    }

    session.destroy();
    return ClaimFetchResult.ready(
      values: values,
      sealedFields: sealedFields,
      scope: _stringOrNull(payload['scope']) ?? '',
    );
  }

  Future<ClaimHttpResponse> _post(String path, Map<String, dynamic> body) async {
    try {
      return await _transport.post('$_baseUrl$path', body);
    } on ClaimException {
      rethrow;
    } catch (_) {
      throw const ClaimException('无法连接官网，请检查网络后重试');
    }
  }

  Future<Uint8List> _sign(ClaimDeviceKey deviceKey, String message) async {
    try {
      return await deviceKey.sign(message);
    } catch (_) {
      throw const ClaimException('本机设备密钥不可用，请检查系统安全存储后再试');
    }
  }

  Future<ClaimDeviceKey> _loadDeviceKey() async {
    try {
      return await _deviceKeyStore.load();
    } catch (_) {
      throw const ClaimException('本机安全存储不可用，无法生成设备密钥');
    }
  }

  ClaimException _failureFrom(ClaimHttpResponse response, String fallback) {
    final json = _parseObject(response.body);
    return ClaimException(
      _stringOrNull(json?['message']) ?? '$fallback（HTTP ${response.statusCode}）',
      code: _stringOrNull(json?['code']),
      httpStatus: response.statusCode,
    );
  }

  static Map<String, dynamic>? _parseObject(String body) {
    final trimmed = body.trim();
    if (trimmed.isEmpty || !trimmed.startsWith('{')) return null;
    try {
      final decoded = jsonDecode(trimmed);
      return decoded is Map<String, dynamic> ? decoded : null;
    } catch (_) {
      return null;
    }
  }

  static String? _stringOrNull(Object? value) {
    if (value == null) return null;
    if (value is Map || value is List) return null;
    final text = '$value'.trim();
    return text.isEmpty ? null : text;
  }

  /// 24 位 URL 安全随机串（满足官网 `^[A-Za-z0-9._:-]{8,128}$`）。
  static String _randomNonce() {
    final random = Random.secure();
    final bytes = List<int>.generate(12, (_) => random.nextInt(256));
    return bytes.map((b) => b.toRadixString(16).padLeft(2, '0')).join();
  }
}