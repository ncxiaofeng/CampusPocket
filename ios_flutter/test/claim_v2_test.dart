import 'dart:convert';
import 'dart:typed_data';

import 'package:campuspocket_ios/data/claim_client.dart';
import 'package:campuspocket_ios/data/claim_code.dart';
import 'package:campuspocket_ios/data/claim_crypto.dart';
import 'package:campuspocket_ios/data/claim_device_key.dart';
import 'package:campuspocket_ios/data/runtime_config.dart';
import 'package:campuspocket_ios/data/secure_vault.dart';
import 'package:cryptography/cryptography.dart';
import 'package:flutter_test/flutter_test.dart';

/// `cp_claim` v2：密码学原语、设备密钥、HTTP 状态机与旧版 v1 移除的回归测试。
void main() {
  group('ClaimCode / ClaimDeepLink', () {
    test('领取码规范化与官网字符集一致', () {
      expect(ClaimCode.normalize('abcd-efgh'), 'ABCDEFGH');
      expect(ClaimCode.normalize(' ABCD EFGH '), 'ABCDEFGH');
      expect(ClaimCode.format('abcdefgh'), 'ABCD-EFGH');
      // 0 / O / 1 / I 不在字符集内。
      expect(ClaimCode.normalize('ABCD-EFG0'), isNull);
      expect(ClaimCode.normalize('ABCD-EFGI'), isNull);
      expect(ClaimCode.normalize('ABCD-EFG'), isNull);
      expect(ClaimCode.normalize(''), isNull);
      expect(ClaimCode.normalize(null), isNull);
    });

    test('深链只接受 campuspocket://claim', () {
      expect(ClaimDeepLink.parse('campuspocket://claim?code=ABCD-EFGH')?.code, 'ABCDEFGH');
      expect(ClaimDeepLink.parse('CAMPUSPOCKET://CLAIM?code=abcdefgh')?.code, 'ABCDEFGH');
      expect(ClaimDeepLink.parse('campuspocket://claim')?.code, isNull);
      expect(ClaimDeepLink.parse('campuspocket://other?code=ABCD-EFGH'), isNull);
      expect(ClaimDeepLink.parse('campuspocket2://claim?code=ABCD-EFGH'), isNull);
      expect(ClaimDeepLink.parse('https://ecut.app.ncxiaofeng.top/claim?code=ABCD-EFGH'), isNull);
      expect(ClaimDeepLink.parse(''), isNull);
      expect(ClaimDeepLink.build('abcdefgh'), 'campuspocket://claim?code=ABCD-EFGH');
    });
  });

  group('CpClaimCrypto', () {
    test('Base64URL 无 padding 且可解码', () {
      final bytes = List<int>.generate(65, (i) => (i * 7) & 0xFF);
      final encoded = CpClaimCrypto.base64UrlEncode(bytes);
      expect(encoded.contains('='), isFalse);
      expect(encoded.contains('+'), isFalse);
      expect(encoded.contains('/'), isFalse);
      expect(CpClaimCrypto.base64UrlDecode(encoded), bytes);
      expect(CpClaimCrypto.base64UrlDecode('not base64 !!'), isNull);
      expect(CpClaimCrypto.base64UrlDecode('A'), isNull);
    });

    test('EcPublicKey 65 字节未压缩点编解码往返', () async {
      final keyPair = await CpClaimCrypto.ecdh.newKeyPair();
      final publicKey = await keyPair.extractPublicKey();
      final raw = CpClaimCrypto.encodeEcPublicKey(publicKey);

      expect(raw.length, 65);
      expect(raw[0], 0x04);

      final decoded = CpClaimCrypto.decodeEcPublicKey(raw);
      expect(decoded.x.length, 32);
      expect(decoded.y.length, 32);
      expect(decoded.x, publicKey.x);
      expect(decoded.y, publicKey.y);
      // 二次编码必须逐字节一致。
      expect(CpClaimCrypto.encodeEcPublicKey(decoded), raw);
    });

    test('encodeEcPublicKey 对短坐标左补零到大端 32 字节', () {
      final key = EcPublicKey(
        x: const [0x01],
        y: const [0x02],
        type: KeyPairType.p256,
      );
      final raw = CpClaimCrypto.encodeEcPublicKey(key);

      expect(raw.length, 65);
      expect(raw[0], 0x04);
      expect(raw.sublist(1, 33), [...List<int>.filled(31, 0), 0x01]);
      expect(raw.sublist(33, 65), [...List<int>.filled(31, 0), 0x02]);

      final decoded = CpClaimCrypto.decodeEcPublicKey(raw);
      expect(decoded.x, [...List<int>.filled(31, 0), 0x01]);
      expect(decoded.y, [...List<int>.filled(31, 0), 0x02]);
    });

    test('decodeEcPublicKey 拒绝长度或前缀非法的输入', () {
      expect(
        () => CpClaimCrypto.decodeEcPublicKey(Uint8List(64)),
        throwsA(isA<FormatException>()),
      );
      final wrongPrefix = Uint8List(65);
      wrongPrefix[0] = 0x02;
      expect(
        () => CpClaimCrypto.decodeEcPublicKey(wrongPrefix),
        throwsA(isA<FormatException>()),
      );
    });

    test('DER 与 P1363 64 字节签名互转无损', () {
      final p1363 = Uint8List(64);
      p1363[0] = 0xFF; // r 最高位为 1 -> DER 需补 0x00
      p1363[31] = 0x01;
      p1363[63] = 0x2A; // s 只有 1 字节 -> P1363 需左补 0
      final der = CpClaimCrypto.p1363ToDer(p1363);
      expect(der[0], 0x30);
      expect(CpClaimCrypto.derToP1363(der), p1363);
      expect(CpClaimCrypto.normalizeSignature(der), p1363);
      expect(CpClaimCrypto.normalizeSignature(p1363), p1363);
      expect(
        () => CpClaimCrypto.p1363ToDer(Uint8List(63)),
        throwsA(isA<FormatException>()),
      );
      expect(
        () => CpClaimCrypto.derToP1363(Uint8List.fromList([0x30, 0x06, 0x02, 0x01, 0x01])),
        throwsA(isA<FormatException>()),
      );
    });

    test('设备指纹是公钥原始点的 SHA-256 小写 hex', () async {
      final keyPair = await CpClaimCrypto.ecdsa.newKeyPair();
      final publicKey = await keyPair.extractPublicKey();
      final raw = CpClaimCrypto.encodeEcPublicKey(publicKey);
      expect(raw.length, 65);
      expect(raw[0], 0x04);
      final deviceId = CpClaimCrypto.deviceId(raw);
      expect(RegExp(r'^[0-9a-f]{64}$').hasMatch(deviceId), isTrue);
    });

    test('签名原文与官网完全一致', () {
      expect(
        CpClaimCrypto.buildInitSignMessage('dp', 'ep', 1700000000, 'n1'),
        'init|dp|ep|1700000000|n1',
      );
      expect(
        CpClaimCrypto.buildFetchSignMessage('ABCD-EFGH', 1700000000, 'n2'),
        'fetch|ABCD-EFGH|1700000000|n2',
      );
      expect(
        utf8.decode(CpClaimCrypto.hkdfInfo('ABCD-EFGH')),
        'campuspocket-claim-v2:ABCD-EFGH',
      );
      expect(
        utf8.decode(CpClaimCrypto.aesGcmAad('ABCD-EFGH', 'device')),
        'cp_claim_v2|ABCD-EFGH|device',
      );
    });
  });

  group('设备签名密钥（Keychain）', () {
    test('同一 Keychain 中重复读取得到同一把设备密钥', () async {
      final vault = InMemorySecureVault();
      final store = ClaimDeviceKeyStore(vault);
      final first = await store.load();
      final second = await store.load();
      expect(second.publicKeyRaw, first.publicKeyRaw);
      expect(second.deviceId, first.deviceId);

      // 重新构造 store（模拟 App 重启，走 EcKeyPairData 恢复路径）仍然恢复同一把密钥。
      final restarted = ClaimDeviceKeyStore(vault);
      final restored = await restarted.load();
      expect(restored.publicKeyRaw, first.publicKeyRaw);
      expect(restored.deviceId, first.deviceId);
      expect(CpClaimCrypto.encodeEcPublicKey(restored.publicKey), first.publicKeyRaw);
    });

    test('签名是 64 字节 P1363 且官网侧验签通过', () async {
      final store = ClaimDeviceKeyStore(InMemorySecureVault());
      final key = await store.load();
      final message = CpClaimCrypto.buildFetchSignMessage('ABCD-EFGH', 1700000000, 'nonce');
      final signature = await key.sign(message);
      expect(signature.length, 64);
      expect(
        await CpClaimCrypto.verifyP1363(key.publicKey, utf8.encode(message), signature),
        isTrue,
      );
      expect(
        await CpClaimCrypto.verifyP1363(key.publicKey, utf8.encode('$message-x'), signature),
        isFalse,
      );
    });
  });

  group('端到端信封解密', () {
    test('官网加密 -> App 解密还原 e / u / h，且 code / deviceId / 密文篡改必失败', () async {
      final clientPair = await CpClaimCrypto.ecdh.newKeyPair();
      final clientPublic = await clientPair.extractPublicKey();
      final clientPublicRaw = CpClaimCrypto.encodeEcPublicKey(clientPublic);
      final deviceId = CpClaimCrypto.deviceId(clientPublicRaw);
      const code = 'ABCD-EFGH';

      final serverPair = await CpClaimCrypto.ecdh.newKeyPair();
      final serverPublic = await serverPair.extractPublicKey();
      final serverPublicRaw = CpClaimCrypto.encodeEcPublicKey(serverPublic);
      final salt = List<int>.generate(16, (i) => 0x10 + i);
      final iv = List<int>.generate(12, (i) => 0x20 + i);
      final plaintext = utf8.encode(
        '{"v":2,"e":"elec","u":"ujing","h":"huilife","scope":"all","issuedAt":1700000000}',
      );

      final ciphertext = await CpClaimCrypto.encryptEnvelopeForTest(
        serverKeyPair: serverPair,
        clientEphemeralPublic: clientPublic,
        code: code,
        deviceId: deviceId,
        plaintext: plaintext,
        salt: salt,
        iv: iv,
      );

      Future<Uint8List> decrypt({
        String? codeOverride,
        String? deviceIdOverride,
        Uint8List? ciphertextOverride,
      }) =>
          CpClaimCrypto.decryptEnvelope(
            ephemeralKeyPair: clientPair,
            serverPubBase64Url: CpClaimCrypto.base64UrlEncode(serverPublicRaw),
            saltBase64Url: CpClaimCrypto.base64UrlEncode(salt),
            ivBase64Url: CpClaimCrypto.base64UrlEncode(iv),
            ciphertextBase64Url:
                CpClaimCrypto.base64UrlEncode(ciphertextOverride ?? ciphertext),
            code: codeOverride ?? code,
            deviceId: deviceIdOverride ?? deviceId,
          );

      final decrypted = await decrypt();
      expect(decrypted, plaintext);
      expect(utf8.decode(decrypted), contains('"e":"elec"'));

      await expectLater(decrypt(codeOverride: 'ABCD-EFGI'), throwsA(anything));
      await expectLater(decrypt(deviceIdOverride: '0' * 64), throwsA(anything));

      final tampered = Uint8List.fromList(ciphertext);
      tampered[0] ^= 0x01;
      await expectLater(decrypt(ciphertextOverride: tampered), throwsA(anything));

      // 换私钥（ECDH 共享密钥不同）同样解不开。
      final otherPair = await CpClaimCrypto.ecdh.newKeyPair();
      await expectLater(
        CpClaimCrypto.decryptEnvelope(
          ephemeralKeyPair: otherPair,
          serverPubBase64Url: CpClaimCrypto.base64UrlEncode(serverPublicRaw),
          saltBase64Url: CpClaimCrypto.base64UrlEncode(salt),
          ivBase64Url: CpClaimCrypto.base64UrlEncode(iv),
          ciphertextBase64Url: CpClaimCrypto.base64UrlEncode(ciphertext),
          code: code,
          deviceId: deviceId,
        ),
        throwsA(anything),
      );
    });
  });

  group('CpClaimV2Client 状态机', () {
    late _FakeClaimSite site;
    late CpClaimV2Client client;

    setUp(() {
      site = _FakeClaimSite();
      client = CpClaimV2Client(
        transport: site,
        deviceKeyStore: ClaimDeviceKeyStore(InMemorySecureVault()),
        platform: 'ios',
        clock: () => DateTime.fromMillisecondsSinceEpoch(1700000000000),
        nonceFactory: () => 'abcdef0123456789abcdef01',
      );
    });

    test('init -> 202 pending -> 200 ready 解密并映射字段', () async {
      final session = await client.initClaim();
      expect(session.code, 'ABCD-EFGH');
      expect(session.claimUrl, 'https://ecut.app.ncxiaofeng.top/claim?code=ABCD-EFGH');
      expect(session.ephemeralPublicRaw.length, 65);
      expect(session.ephemeralPublicRaw[0], 0x04);

      final pending = await client.fetchClaim(session);
      expect(pending.ready, isFalse);

      site.markVerified();
      final ready = await client.fetchClaim(session);
      expect(ready.ready, isTrue);
      expect(ready.values[RuntimeConfigTextParser.keyElectricity], 'elec-pwd');
      expect(ready.values[RuntimeConfigTextParser.keyUjing], 'ujing-key');
      expect(ready.values[RuntimeConfigTextParser.keyHuiLife], 'huilife-salt');
      expect(ready.sealedFields, {'e', 'u', 'h'});
      expect(ready.scope, 'all');

      // 解出配置后临时私钥必须失效。
      expect(() => session.ephemeralKeyPair, throwsA(isA<ClaimException>()));

      expect(site.urls.length, 3);
      expect(site.urls[0].endsWith('/api/claim/init'), isTrue);
      expect(site.urls[1].endsWith('/api/claim/fetch'), isTrue);
      expect(site.urls.every((u) => u.startsWith('https://ecut.app.ncxiaofeng.top/api/claim/')), isTrue);
      expect(site.urls.any((u) => u.contains('myqcloud')), isFalse);
    });

    test('服务端阅后即焚后再拉取返回 404 并带服务端 message', () async {
      final session = await client.initClaim();
      await client.fetchClaim(session); // pending
      site.markVerified();
      await client.fetchClaim(session); // ready，服务端已删除会话

      await expectLater(
        client.fetchClaim(session),
        throwsA(
          isA<ClaimException>()
              .having((e) => e.httpStatus, 'httpStatus', 404)
              .having((e) => e.code, 'code', 'NOT_FOUND')
              .having((e) => e.message, 'message', '会话不存在、已过期或已被领取'),
        ),
      );
    });

    test('init 失败时透出官网 message / code', () async {
      final failing = _FakeClaimSite()
        ..initHttpStatus = 429
        ..initErrorBody =
            '{"ok":false,"code":"DEVICE_QUOTA_EXCEEDED","message":"该设备近期领取次数已达上限，请联系管理员"}';
      final failingClient = CpClaimV2Client(
        transport: failing,
        deviceKeyStore: ClaimDeviceKeyStore(InMemorySecureVault()),
        clock: () => DateTime.fromMillisecondsSinceEpoch(1700000000000),
      );
      await expectLater(
        failingClient.initClaim(),
        throwsA(
          isA<ClaimException>()
              .having((e) => e.httpStatus, 'httpStatus', 429)
              .having((e) => e.code, 'code', 'DEVICE_QUOTA_EXCEEDED')
              .having((e) => e.message, 'message', '该设备近期领取次数已达上限，请联系管理员'),
        ),
      );
    });

    test('信封 code 与本次领取码不一致时必须拒绝', () async {
      final session = await client.initClaim();
      site.envelopeCodeOverride = 'ZZZZ-ZZZZ';
      site.markVerified();
      await expectLater(
        client.fetchClaim(session),
        throwsA(isA<ClaimException>().having((e) => e.message, 'message', contains('不匹配'))),
      );
    });

    test('旧版 COS cp_claim v1 载荷不再被任何入口接受', () {
      const legacy =
          '{"cp_claim":1,"g":"https://demo-claim-1234567890.cos.ap-shanghai.myqcloud.com/claim/a.json?q-signature=1111111111111111111111111111111111111111","m":"once","exp":1700003600,"ds":"2222222222222222222222222222222222222222"}';
      expect(RuntimeConfigTextParser.parse(legacy), isEmpty);
      expect(ClaimCode.normalize(legacy), isNull);
      expect(
        ClaimDeepLink.parse(
          'https://demo-claim-1234567890.cos.ap-shanghai.myqcloud.com/claim/a.json',
        ),
        isNull,
      );
    });
  });
}

/// 假官网：按 `functions/api/claim/` 的真实行为回应（含真实验签与真实 AES-GCM 信封）。
class _FakeClaimSite implements ClaimHttpTransport {
  static const String code = 'ABCD-EFGH';

  final List<String> urls = [];
  final List<Map<String, dynamic>> bodies = [];

  String status = 'pending';
  bool sessionMissing = false;
  int initHttpStatus = 200;
  String? initErrorBody;
  String? envelopeCodeOverride;

  EcPublicKey? _devicePublicKey;
  Uint8List? _ephemeralPubRaw;
  String _deviceId = '';

  void markVerified() {
    status = 'ready';
  }

  @override
  Future<ClaimHttpResponse> post(String url, Map<String, dynamic> body) async {
    urls.add(url);
    bodies.add(body);
    if (url.endsWith('/api/claim/init')) return _handleInit(body);
    if (url.endsWith('/api/claim/fetch')) return _handleFetch(body);
    return _badRequest('NOT_FOUND', '接口不存在');
  }

  Future<ClaimHttpResponse> _handleInit(Map<String, dynamic> body) async {
    final error = initErrorBody;
    if (error != null) return ClaimHttpResponse(initHttpStatus, error);

    final devicePub = '${body['devicePub']}';
    final ephemeralPub = '${body['ephemeralPub']}';
    final ts = body['ts'] as int;
    final nonce = '${body['nonce']}';
    final platform = '${body['platform']}';
    final signature = CpClaimCrypto.base64UrlDecode('${body['sig']}');

    final deviceBytes = CpClaimCrypto.base64UrlDecode(devicePub);
    final ephemeralBytes = CpClaimCrypto.base64UrlDecode(ephemeralPub);
    if (deviceBytes == null || deviceBytes.length != 65 || deviceBytes[0] != 0x04) {
      return _badRequest('DEVICE_PUB_INVALID', '设备公钥格式不正确');
    }
    if (ephemeralBytes == null || ephemeralBytes.length != 65 || ephemeralBytes[0] != 0x04) {
      return _badRequest('EPHEMERAL_PUB_INVALID', '临时公钥格式不正确');
    }
    if (!RegExp(r'^[A-Za-z0-9._:-]{8,128}$').hasMatch(nonce)) {
      return _badRequest('NONCE_INVALID', '请求随机数格式不正确');
    }
    if (platform != 'ios' && platform != 'android') {
      return _badRequest('PLATFORM_INVALID', '平台参数不正确');
    }
    if (signature == null) return _unauthorized();
    final publicKey = CpClaimCrypto.decodeEcPublicKey(deviceBytes);
    final message = CpClaimCrypto.buildInitSignMessage(devicePub, ephemeralPub, ts, nonce);
    if (!await CpClaimCrypto.verifyP1363(publicKey, utf8.encode(message), signature)) {
      return _unauthorized();
    }

    _devicePublicKey = publicKey;
    _ephemeralPubRaw = ephemeralBytes;
    _deviceId = CpClaimCrypto.deviceId(deviceBytes);

    return ClaimHttpResponse(
      200,
      jsonEncode({
        'ok': true,
        'code': code,
        'expiresAt': ts + 300,
        'claimUrl': 'https://ecut.app.ncxiaofeng.top/claim?code=$code',
      }),
    );
  }

  Future<ClaimHttpResponse> _handleFetch(Map<String, dynamic> body) async {
    final publicKey = _devicePublicKey;
    if (publicKey == null) {
      return _badRequest('SESSION_NOT_FOUND', '领取会话不存在或已过期，请回到 App 重新发起');
    }
    final code_ = '${body['code']}';
    final ts = body['ts'] as int;
    final nonce = '${body['nonce']}';
    final signature = CpClaimCrypto.base64UrlDecode('${body['sig']}');
    if (signature == null) return _unauthorized();
    final message = CpClaimCrypto.buildFetchSignMessage(code_, ts, nonce);
    if (!await CpClaimCrypto.verifyP1363(publicKey, utf8.encode(message), signature)) {
      return _unauthorized();
    }

    if (sessionMissing) {
      return const ClaimHttpResponse(
        404,
        '{"ok":false,"code":"NOT_FOUND","message":"会话不存在、已过期或已被领取"}',
      );
    }
    if (status == 'pending') {
      return const ClaimHttpResponse(
        202,
        '{"ok":false,"status":"pending","message":"等待官网验证完成"}',
      );
    }

    final ephemeralBytes = _ephemeralPubRaw;
    if (ephemeralBytes == null) {
      return _badRequest('SESSION_CORRUPT', '领取会话数据异常，请回到 App 重新发起');
    }
    final envelopeCode = envelopeCodeOverride ?? code;
    final serverPair = await CpClaimCrypto.ecdh.newKeyPair();
    final serverPublic = await serverPair.extractPublicKey();
    final serverPublicRaw = CpClaimCrypto.encodeEcPublicKey(serverPublic);
    final salt = List<int>.generate(16, (i) => 0x10 + i);
    final iv = List<int>.generate(12, (i) => 0x20 + i);
    final plaintext = utf8.encode(jsonEncode({
      'v': 2,
      'e': 'elec-pwd',
      'u': 'ujing-key',
      'h': 'huilife-salt',
      'scope': 'all',
      'issuedAt': ts,
    }));
    final ciphertext = await CpClaimCrypto.encryptEnvelopeForTest(
      serverKeyPair: serverPair,
      clientEphemeralPublic: CpClaimCrypto.decodeEcPublicKey(ephemeralBytes),
      code: envelopeCode,
      deviceId: _deviceId,
      plaintext: plaintext,
      salt: salt,
      iv: iv,
    );

    // 阅后即焚：先删会话再回信封，后续请求只会 404。
    sessionMissing = true;

    return ClaimHttpResponse(
      200,
      jsonEncode({
        'ok': true,
        'status': 'ready',
        'envelope': {
          'v': 2,
          'code': envelopeCode,
          'serverPub': CpClaimCrypto.base64UrlEncode(serverPublicRaw),
          'salt': CpClaimCrypto.base64UrlEncode(salt),
          'iv': CpClaimCrypto.base64UrlEncode(iv),
          'ct': CpClaimCrypto.base64UrlEncode(ciphertext),
        },
      }),
    );
  }

  ClaimHttpResponse _badRequest(String code, String message) =>
      ClaimHttpResponse(400, jsonEncode({'ok': false, 'code': code, 'message': message}));

  ClaimHttpResponse _unauthorized() => const ClaimHttpResponse(
        401,
        '{"ok":false,"code":"BAD_SIGNATURE","message":"设备签名校验失败"}',
      );
}