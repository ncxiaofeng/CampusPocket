import 'dart:convert';
import 'dart:typed_data';

import 'package:crypto/crypto.dart' as crypto;
import 'package:cryptography/cryptography.dart';

/// `cp_claim` **v2** 的全部密码学原语（与官网 `functions/api/claim/_lib/crypto.ts` 逐字节互通）。
///
/// 不变量（三端契约，改之前先读官网实现）：
/// - 曲线：P-256（`secp256r1`）；
/// - 公钥：65 字节未压缩 SEC1 点 `0x04 || X(32) || Y(32)`，X/Y 大端定长 32 字节，
///   外层 Base64URL（无 padding）；
/// - 设备指纹：`hex(SHA-256(rawDevicePubBytes))`，64 位小写 hex；
/// - 签名：ECDSA-P256-SHA256，输出 IEEE P1363 原始 64 字节 `r(32) || s(32)`，
///   Base64URL（无 padding）。第三方包对 ECDSA 的编码可能是 DER，也可能是 P1363，
///   这里统一用 [normalizeSignature] 归一化，绝不假设某一种；
/// - 端到端加密：ECDH → HKDF-SHA256 → AES-256-GCM（128 bit tag）。
///
/// `package:cryptography` 2.x 的 EC 密钥类型是 [EcKeyPair] / [EcPublicKey]
/// （`EcPublicKey` 只有 `x`、`y` 两个坐标分量，不提供原始点字节），
/// 因此 65 字节未压缩点统一由 [encodeEcPublicKey] / [decodeEcPublicKey] 编解码。
///
/// 依赖 `package:cryptography` 的纯 Dart 实现，因此不依赖 iOS 原生通道，
/// 可以在任意平台的 `flutter test` 里跑完整加解密。
class CpClaimCrypto {
  CpClaimCrypto._();

  static const int publicKeyBytes = 65;
  static const int coordinateBytes = 32;
  static const int signatureBytes = 64;

  /// HKDF info 前缀（官网常量 `HKDF_INFO_PREFIX`）。
  static const String hkdfInfoPrefix = 'campuspocket-claim-v2:';

  /// AES-GCM AAD 前缀（官网常量 `AAD_PREFIX`）。
  static const String aadPrefix = 'cp_claim_v2|';

  static const String initSignPrefix = 'init';
  static const String fetchSignPrefix = 'fetch';

  static final Ecdh _ecdh = Ecdh.p256(length: 32);
  static final Ecdsa _ecdsa = Ecdsa.p256(Sha256());
  static final AesGcm _aesGcm = AesGcm.with256bits();
  static final Hkdf _hkdf = Hkdf(hmac: Hmac.sha256(), outputLength: 32);

  static Ecdh get ecdh => _ecdh;
  static Ecdsa get ecdsa => _ecdsa;
  static AesGcm get aesGcm => _aesGcm;
  static Hkdf get hkdf => _hkdf;

  // -------------------------------------------------------------------
  // Base64URL（无 padding）
  // -------------------------------------------------------------------

  static String base64UrlEncode(List<int> bytes) =>
      base64Url.encode(bytes).replaceAll('=', '');

  /// 解码 Base64URL：只接受 URL 安全字符，容忍尾部 padding；非法返回 null。
  static Uint8List? base64UrlDecode(String? value) {
    final text = (value ?? '').trim();
    if (text.isEmpty || text.length > 4096) return null;
    if (!RegExp(r'^[A-Za-z0-9_-]+={0,2}$').hasMatch(text)) return null;
    final unpadded = text.replaceAll(RegExp(r'=+$'), '');
    if (unpadded.isEmpty || unpadded.length % 4 == 1) return null;
    final padded = unpadded + '=' * ((4 - unpadded.length % 4) % 4);
    try {
      return Uint8List.fromList(base64Url.decode(padded));
    } catch (_) {
      return null;
    }
  }

  // -------------------------------------------------------------------
  // EC 公钥 <-> 65 字节未压缩 SEC1 点
  // -------------------------------------------------------------------

  /// 把一个坐标分量规范成大端定长 32 字节（左补 0x00 / 去掉多余前导 0）。
  static Uint8List _fixedCoordinate(List<int> value) {
    var start = 0;
    while (start < value.length - 1 && value[start] == 0) {
      start++;
    }
    final size = value.length - start;
    if (size > coordinateBytes) {
      throw StateError('P-256 坐标分量超过 $coordinateBytes 字节');
    }
    final out = Uint8List(coordinateBytes);
    out.setRange(coordinateBytes - size, coordinateBytes, value.sublist(start));
    return out;
  }

  /// `EcPublicKey` → 65 字节未压缩 SEC1 点 `0x04 || X(32) || Y(32)`。
  static Uint8List encodeEcPublicKey(EcPublicKey key) {
    final out = Uint8List(publicKeyBytes);
    out[0] = 0x04;
    out.setRange(1, 1 + coordinateBytes, _fixedCoordinate(key.x));
    out.setRange(
      1 + coordinateBytes,
      publicKeyBytes,
      _fixedCoordinate(key.y),
    );
    return out;
  }

  /// 65 字节未压缩 SEC1 点 → `EcPublicKey`；长度或首字节非法时抛 [FormatException]。
  static EcPublicKey decodeEcPublicKey(Uint8List raw) {
    if (raw.length != publicKeyBytes || raw[0] != 0x04) {
      throw const FormatException('P-256 公钥必须是 65 字节未压缩 SEC1 点');
    }
    return EcPublicKey(
      x: Uint8List.fromList(raw.sublist(1, 1 + coordinateBytes)),
      y: Uint8List.fromList(raw.sublist(1 + coordinateBytes, publicKeyBytes)),
      type: KeyPairType.p256,
    );
  }

  // -------------------------------------------------------------------
  // 设备指纹 / 签名原文
  // -------------------------------------------------------------------

  /// `deviceId = hex(SHA-256(rawDevicePubBytes))`，64 位小写 hex。
  static String deviceId(List<int> rawPublicKey) =>
      crypto.sha256.convert(rawPublicKey).toString();

  /// `init|devicePub|ephemeralPub|ts|nonce`
  static String buildInitSignMessage(
    String devicePub,
    String ephemeralPub,
    int ts,
    String nonce,
  ) =>
      '$initSignPrefix|$devicePub|$ephemeralPub|$ts|$nonce';

  /// `fetch|code|ts|nonce`
  static String buildFetchSignMessage(String code, int ts, String nonce) =>
      '$fetchSignPrefix|$code|$ts|$nonce';

  /// `campuspocket-claim-v2:<code>`
  static List<int> hkdfInfo(String code) => utf8.encode('$hkdfInfoPrefix$code');

  /// `cp_claim_v2|<code>|<deviceId>`
  static List<int> aesGcmAad(String code, String deviceId) =>
      utf8.encode('$aadPrefix$code|$deviceId');

  // -------------------------------------------------------------------
  // 签名编码：DER <-> IEEE P1363
  // -------------------------------------------------------------------

  /// 把任意来源的 ECDSA 签名归一化成长度 64 的 P1363（`r(32) || s(32)`）。
  static Uint8List normalizeSignature(List<int> signature) {
    if (signature.length == signatureBytes) {
      return Uint8List.fromList(signature);
    }
    return derToP1363(signature);
  }

  /// ASN.1 DER `SEQUENCE { INTEGER r, INTEGER s }` → `r(32) || s(32)`。
  static Uint8List derToP1363(List<int> der) {
    final bytes = Uint8List.fromList(der);
    if (bytes.length < 8 || bytes.length > 72 || bytes[0] != 0x30) {
      throw const FormatException('不是合法的 DER ECDSA 签名');
    }
    var offset = 1;
    final sequence = _readLength(bytes, offset);
    offset = sequence.next;
    if (offset + sequence.length != bytes.length) {
      throw const FormatException('DER 签名长度不一致');
    }

    if (bytes[offset] != 0x02) throw const FormatException('DER 签名缺少 INTEGER r');
    offset += 1;
    final rLength = _readLength(bytes, offset);
    offset = rLength.next;
    if (offset + rLength.length > bytes.length) {
      throw const FormatException('DER 签名 r 越界');
    }
    final r = bytes.sublist(offset, offset + rLength.length);
    offset += rLength.length;

    if (offset >= bytes.length || bytes[offset] != 0x02) {
      throw const FormatException('DER 签名缺少 INTEGER s');
    }
    offset += 1;
    final sLength = _readLength(bytes, offset);
    offset = sLength.next;
    if (offset + sLength.length > bytes.length) {
      throw const FormatException('DER 签名 s 越界');
    }
    final s = bytes.sublist(offset, offset + sLength.length);

    final out = Uint8List(signatureBytes);
    out.setRange(0, coordinateBytes, _derIntegerToFixed(r, coordinateBytes));
    out.setRange(
      coordinateBytes,
      signatureBytes,
      _derIntegerToFixed(s, coordinateBytes),
    );
    return out;
  }

  /// `r(32) || s(32)` → ASN.1 DER `SEQUENCE { INTEGER r, INTEGER s }`。
  static Uint8List p1363ToDer(List<int> signature) {
    if (signature.length != signatureBytes) {
      throw const FormatException('P1363 签名必须是 64 字节');
    }
    final r = _encodeDerInteger(signature.sublist(0, coordinateBytes));
    final s = _encodeDerInteger(signature.sublist(coordinateBytes));
    final bodyLength = r.length + s.length;
    final der = Uint8List(2 + bodyLength);
    der[0] = 0x30;
    der[1] = bodyLength;
    der.setRange(2, 2 + r.length, r);
    der.setRange(2 + r.length, der.length, s);
    return der;
  }

  static _DerLength _readLength(Uint8List der, int offset) {
    if (offset >= der.length) throw const FormatException('DER 长度字段越界');
    final first = der[offset];
    if (first < 0x80) return _DerLength(first, offset + 1);
    final byteCount = first & 0x7F;
    if (byteCount < 1 || byteCount > 2) {
      throw const FormatException('不支持的 DER 长度编码');
    }
    if (offset + byteCount >= der.length) {
      throw const FormatException('DER 长度字段越界');
    }
    var value = 0;
    for (var index = 0; index < byteCount; index++) {
      value = (value << 8) | der[offset + 1 + index];
    }
    return _DerLength(value, offset + 1 + byteCount);
  }

  static Uint8List _derIntegerToFixed(List<int> content, int length) {
    if (content.isEmpty) throw const FormatException('DER INTEGER 不能为空');
    var index = 0;
    while (index < content.length - 1 && content[index] == 0) {
      index++;
    }
    final size = content.length - index;
    if (size > length) throw const FormatException('DER INTEGER 超出 32 字节');
    final out = Uint8List(length);
    out.setRange(length - size, length, content.sublist(index));
    return out;
  }

  static Uint8List _encodeDerInteger(List<int> fixed) {
    var index = 0;
    while (index < fixed.length - 1 && fixed[index] == 0) {
      index++;
    }
    final size = fixed.length - index;
    final needsSignByte = (fixed[index] & 0x80) != 0;
    final contentLength = size + (needsSignByte ? 1 : 0);
    final out = Uint8List(2 + contentLength);
    out[0] = 0x02;
    out[1] = contentLength;
    out.setRange(
      2 + (needsSignByte ? 1 : 0),
      out.length,
      fixed.sublist(index),
    );
    return out;
  }

  // -------------------------------------------------------------------
  // 端到端解密
  // -------------------------------------------------------------------

  /// 用内存中的临时 ECDH 私钥解开官网返回的信封，返回明文 JSON 字节。
  ///
  /// 任何篡改（code / deviceId / ct / iv / salt / 换私钥）都会在 HKDF 或 GCM tag
  /// 校验处失败并抛异常，调用方应把它当成「必须重新领取」处理。
  static Future<Uint8List> decryptEnvelope({
    required EcKeyPair ephemeralKeyPair,
    required String serverPubBase64Url,
    required String saltBase64Url,
    required String ivBase64Url,
    required String ciphertextBase64Url,
    required String code,
    required String deviceId,
  }) async {
    final serverPub = base64UrlDecode(serverPubBase64Url);
    if (serverPub == null || serverPub.length != publicKeyBytes) {
      throw const FormatException('服务端公钥格式不正确');
    }
    final salt = base64UrlDecode(saltBase64Url);
    if (salt == null) throw const FormatException('信封 salt 格式不正确');
    final iv = base64UrlDecode(ivBase64Url);
    if (iv == null || iv.length != 12) {
      throw const FormatException('信封 iv 格式不正确');
    }
    final ciphertext = base64UrlDecode(ciphertextBase64Url);
    if (ciphertext == null || ciphertext.length < 16) {
      throw const FormatException('信封密文格式不正确');
    }

    final sharedKey = await _ecdh.sharedSecretKey(
      keyPair: ephemeralKeyPair,
      remotePublicKey: decodeEcPublicKey(serverPub),
    );
    final sharedSecret = await sharedKey.extractBytes();
    final aesKey = await _hkdf.deriveKey(
      secretKey: SecretKey(sharedSecret),
      nonce: salt,
      info: hkdfInfo(code),
    );
    final keyBytes = await aesKey.extractBytes();

    final tag = ciphertext.sublist(ciphertext.length - 16);
    final body = ciphertext.sublist(0, ciphertext.length - 16);
    final plaintext = await _aesGcm.decrypt(
      SecretBox(body, nonce: iv, mac: Mac(tag)),
      secretKey: SecretKey(keyBytes),
      aad: aesGcmAad(code, deviceId),
    );
    return Uint8List.fromList(plaintext);
  }

  /// 与 [decryptEnvelope] 对称的加密实现。
  ///
  /// 生产代码不用它（只有官网服务端会加密）；放在这里是为了让单元测试能在
  /// 纯 Dart 环境里完整复现「官网加密 → App 解密」链路。
  static Future<Uint8List> encryptEnvelopeForTest({
    required EcKeyPair serverKeyPair,
    required EcPublicKey clientEphemeralPublic,
    required String code,
    required String deviceId,
    required List<int> plaintext,
    required List<int> salt,
    required List<int> iv,
  }) async {
    final sharedKey = await _ecdh.sharedSecretKey(
      keyPair: serverKeyPair,
      remotePublicKey: clientEphemeralPublic,
    );
    final sharedSecret = await sharedKey.extractBytes();
    final aesKey = await _hkdf.deriveKey(
      secretKey: SecretKey(sharedSecret),
      nonce: salt,
      info: hkdfInfo(code),
    );
    final box = await _aesGcm.encrypt(
      plaintext,
      secretKey: aesKey,
      nonce: iv,
      aad: aesGcmAad(code, deviceId),
    );
    return Uint8List.fromList([...box.cipherText, ...box.mac.bytes]);
  }

  /// 校验 64 字节 P1363 签名（单元测试里扮演官网的验签逻辑）。
  static Future<bool> verifyP1363(
    EcPublicKey publicKey,
    List<int> message,
    List<int> signature,
  ) async {
    final p1363 = normalizeSignature(signature);
    try {
      return await _ecdsa.verify(
        message,
        signature: Signature(p1363, publicKey: publicKey),
      );
    } catch (_) {
      // 部分实现在验签时要求 DER 编码，再试一次。
      try {
        return await _ecdsa.verify(
          message,
          signature: Signature(p1363ToDer(p1363), publicKey: publicKey),
        );
      } catch (_) {
        return false;
      }
    }
  }
}

class _DerLength {
  const _DerLength(this.length, this.next);

  final int length;
  final int next;
}