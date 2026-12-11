import 'dart:convert';
import 'dart:math';
import 'dart:typed_data';

import 'package:crypto/crypto.dart' as crypto;
import 'package:pointycastle/export.dart' as pc;

/// P-256 密钥对（纯 Dart PointyCastle，零原生通道依赖）。
class P256KeyPair {
  const P256KeyPair({required this.publicKey, required this.privateKey});

  final pc.ECPublicKey publicKey;
  final pc.ECPrivateKey privateKey;
}

/// `cp_claim` **v2** 的全部密码学原语（与官网 `functions/api/claim/_lib/crypto.ts` 逐字节互通）。
///
/// 不变量（三端契约，改之前先读官网实现）：
/// - 曲线：P-256（`secp256r1`）；
/// - 公钥：65 字节未压缩 SEC1 点 `0x04 || X(32) || Y(32)`，外层 Base64URL（无 padding）；
/// - 设备指纹：`hex(SHA-256(rawDevicePubBytes))`，64 位小写 hex；
/// - 签名：ECDSA-P256-SHA256（RFC 6979 确定性签名），输出 IEEE P1363 原始 64 字节 `r(32) || s(32)`；
/// - 端到端加密：ECDH → HKDF-SHA256 → AES-256-GCM（128 bit tag）。
class CpClaimCrypto {
  CpClaimCrypto._();

  static const int publicKeyBytes = 65;
  static const int coordinateBytes = 32;
  static const int signatureBytes = 64;

  static const String hkdfInfoPrefix = 'campuspocket-claim-v2:';
  static const String aadPrefix = 'cp_claim_v2|';
  static const String initSignPrefix = 'init';
  static const String fetchSignPrefix = 'fetch';

  static final pc.ECDomainParameters _p256 = pc.ECCurve_secp256r1();

  static pc.ECDomainParameters get p256 => _p256;

  static pc.SecureRandom _newSecureRandom() {
    final random = pc.FortunaRandom();
    final seed = Uint8List(32);
    final dartRandom = Random.secure();
    for (var i = 0; i < seed.length; i++) {
      seed[i] = dartRandom.nextInt(256);
    }
    random.seed(pc.KeyParameter(seed));
    return random;
  }

  /// 生成一对新的 P-256 密钥对（用于设备身份或会话临时 ECDH）。
  static P256KeyPair generateP256KeyPair() {
    final gen = pc.ECKeyGenerator()
      ..init(
        pc.ParametersWithRandom(
          pc.ECKeyGeneratorParameters(_p256),
          _newSecureRandom(),
        ),
      );
    final pair = gen.generateKeyPair();
    return P256KeyPair(
      publicKey: pair.publicKey as pc.ECPublicKey,
      privateKey: pair.privateKey as pc.ECPrivateKey,
    );
  }

  /// 从 32 字节大端私钥标量 `d` 确定性恢复 P-256 密钥对（公钥 `Q = G * d`）。
  static P256KeyPair keyPairFromPrivateScalar(Uint8List dBytes) {
    if (dBytes.length != coordinateBytes) {
      throw const FormatException('P-256 私钥标量必须是 32 字节');
    }
    final d = bytesToBigInt(dBytes);
    if (d <= BigInt.zero || d >= _p256.n) {
      throw const FormatException('P-256 私钥标量越界');
    }
    final q = _p256.G * d;
    if (q == null || q.isInfinity) {
      throw const FormatException('无法推导有效 P-256 公钥点');
    }
    return P256KeyPair(
      publicKey: pc.ECPublicKey(q, _p256),
      privateKey: pc.ECPrivateKey(d, _p256),
    );
  }

  // -------------------------------------------------------------------
  // Base64URL（无 padding） & BigInt 定长字节
  // -------------------------------------------------------------------

  static String base64UrlEncode(List<int> bytes) =>
      base64Url.encode(bytes).replaceAll('=', '');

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

  static BigInt bytesToBigInt(List<int> bytes) {
    var result = BigInt.zero;
    for (final byte in bytes) {
      result = (result << 8) | BigInt.from(byte & 0xFF);
    }
    return result;
  }

  static Uint8List bigIntToFixedBytes(BigInt value, int length) {
    if (value.isNegative) {
      throw const FormatException('不能编码负数');
    }
    final out = Uint8List(length);
    var v = value;
    for (var i = length - 1; i >= 0; i--) {
      out[i] = (v & BigInt.from(0xFF)).toInt();
      v = v >> 8;
    }
    if (v != BigInt.zero) {
      throw FormatException('整数超出 $length 字节');
    }
    return out;
  }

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

  // -------------------------------------------------------------------
  // EC 公钥 <-> 65 字节未压缩 SEC1 点
  // -------------------------------------------------------------------

  static Uint8List encodeEcPublicKey(pc.ECPublicKey key) {
    final q = key.Q;
    if (q == null || q.isInfinity) {
      throw const FormatException('无效 P-256 公钥点');
    }
    final encoded = q.getEncoded(false);
    if (encoded.length == publicKeyBytes && encoded[0] == 0x04) {
      return encoded;
    }
    final out = Uint8List(publicKeyBytes);
    out[0] = 0x04;
    out.setRange(1, 1 + coordinateBytes, bigIntToFixedBytes(q.x!.toBigInteger()!, coordinateBytes));
    out.setRange(1 + coordinateBytes, publicKeyBytes, bigIntToFixedBytes(q.y!.toBigInteger()!, coordinateBytes));
    return out;
  }

  /// 将原始坐标分量编码为 65 字节未压缩点（兼容短坐标左补零校验）。
  static Uint8List encodeRawCoordinates(List<int> x, List<int> y) {
    final out = Uint8List(publicKeyBytes);
    out[0] = 0x04;
    out.setRange(1, 1 + coordinateBytes, _fixedCoordinate(x));
    out.setRange(1 + coordinateBytes, publicKeyBytes, _fixedCoordinate(y));
    return out;
  }

  static pc.ECPublicKey decodeEcPublicKey(Uint8List raw) {
    if (raw.length != publicKeyBytes || raw[0] != 0x04) {
      throw const FormatException('P-256 公钥必须是 65 字节未压缩 SEC1 点');
    }
    try {
      final q = _p256.curve.decodePoint(raw);
      if (q == null || q.isInfinity) {
        throw const FormatException('P-256 公钥点无效');
      }
      return pc.ECPublicKey(q, _p256);
    } on FormatException {
      rethrow;
    } catch (_) {
      throw const FormatException('P-256 公钥点不在曲线上');
    }
  }

  // -------------------------------------------------------------------
  // 设备指纹 / 签名原文
  // -------------------------------------------------------------------

  static String deviceId(List<int> rawPublicKey) =>
      crypto.sha256.convert(rawPublicKey).toString();

  static String buildInitSignMessage(
    String devicePub,
    String ephemeralPub,
    int ts,
    String nonce,
  ) =>
      '$initSignPrefix|$devicePub|$ephemeralPub|$ts|$nonce';

  static String buildFetchSignMessage(String code, int ts, String nonce) =>
      '$fetchSignPrefix|$code|$ts|$nonce';

  static Uint8List hkdfInfo(String code) =>
      Uint8List.fromList(utf8.encode('$hkdfInfoPrefix$code'));

  static Uint8List aesGcmAad(String code, String deviceId) =>
      Uint8List.fromList(utf8.encode('$aadPrefix$code|$deviceId'));

  // -------------------------------------------------------------------
  // ECDSA-P256-SHA256（IEEE P1363 64 字节）& DER 互转
  // -------------------------------------------------------------------

  static Uint8List signP1363(pc.ECPrivateKey privateKey, List<int> message) {
    final signer = pc.ECDSASigner(
      pc.SHA256Digest(),
      pc.HMac(pc.SHA256Digest(), 64),
    )..init(true, pc.PrivateKeyParameter<pc.ECPrivateKey>(privateKey));
    final sig = signer.generateSignature(Uint8List.fromList(message)) as pc.ECSignature;
    final out = Uint8List(signatureBytes);
    out.setRange(0, coordinateBytes, bigIntToFixedBytes(sig.r, coordinateBytes));
    out.setRange(coordinateBytes, signatureBytes, bigIntToFixedBytes(sig.s, coordinateBytes));
    return out;
  }

  static bool verifyP1363(
    pc.ECPublicKey publicKey,
    List<int> message,
    List<int> signature,
  ) {
    try {
      final p1363 = normalizeSignature(signature);
      final r = bytesToBigInt(p1363.sublist(0, coordinateBytes));
      final s = bytesToBigInt(p1363.sublist(coordinateBytes));
      if (r <= BigInt.zero || r >= _p256.n || s <= BigInt.zero || s >= _p256.n) {
        return false;
      }
      final verifier = pc.ECDSASigner(pc.SHA256Digest())
        ..init(false, pc.PublicKeyParameter<pc.ECPublicKey>(publicKey));
      return verifier.verifySignature(
        Uint8List.fromList(message),
        pc.ECSignature(r, s),
      );
    } catch (_) {
      return false;
    }
  }

  static Uint8List normalizeSignature(List<int> signature) {
    if (signature.length == signatureBytes) {
      return Uint8List.fromList(signature);
    }
    return derToP1363(signature);
  }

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
    out.setRange(coordinateBytes, signatureBytes, _derIntegerToFixed(s, coordinateBytes));
    return out;
  }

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
    out.setRange(2 + (needsSignByte ? 1 : 0), out.length, fixed.sublist(index));
    return out;
  }

  // -------------------------------------------------------------------
  // ECDH + HKDF-SHA256 + AES-256-GCM 端到端加解密
  // -------------------------------------------------------------------

  static Uint8List ecdhSharedSecret(
    pc.ECPrivateKey privateKey,
    pc.ECPublicKey peerPublicKey,
  ) {
    final agreement = pc.ECDHBasicAgreement()..init(privateKey);
    final z = agreement.calculateAgreement(peerPublicKey);
    return bigIntToFixedBytes(z, coordinateBytes);
  }

  static Uint8List hkdfSha256({
    required Uint8List ikm,
    required Uint8List salt,
    required Uint8List info,
    int length = 32,
  }) {
    final derivator = pc.HKDFKeyDerivator(pc.SHA256Digest())
      ..init(pc.HkdfParameters(ikm, length, salt, info));
    return derivator.process(Uint8List(0));
  }

  static Uint8List _aesGcm({
    required bool encrypt,
    required Uint8List key,
    required Uint8List iv,
    required Uint8List input,
    required Uint8List aad,
  }) {
    final cipher = pc.GCMBlockCipher(pc.AESEngine())
      ..init(
        encrypt,
        pc.AEADParameters(pc.KeyParameter(key), 128, iv, aad),
      );
    return cipher.process(input);
  }

  static Future<Uint8List> decryptEnvelope({
    required P256KeyPair ephemeralKeyPair,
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

    final peerKey = decodeEcPublicKey(serverPub);
    final sharedSecret = ecdhSharedSecret(ephemeralKeyPair.privateKey, peerKey);
    final aesKey = hkdfSha256(
      ikm: sharedSecret,
      salt: salt,
      info: hkdfInfo(code),
    );
    return _aesGcm(
      encrypt: false,
      key: aesKey,
      iv: iv,
      input: ciphertext,
      aad: aesGcmAad(code, deviceId),
    );
  }

  static Future<Uint8List> encryptEnvelopeForTest({
    required P256KeyPair serverKeyPair,
    required pc.ECPublicKey clientEphemeralPublic,
    required String code,
    required String deviceId,
    required List<int> plaintext,
    required List<int> salt,
    required List<int> iv,
  }) async {
    final sharedSecret = ecdhSharedSecret(serverKeyPair.privateKey, clientEphemeralPublic);
    final aesKey = hkdfSha256(
      ikm: sharedSecret,
      salt: Uint8List.fromList(salt),
      info: hkdfInfo(code),
    );
    return _aesGcm(
      encrypt: true,
      key: aesKey,
      iv: Uint8List.fromList(iv),
      input: Uint8List.fromList(plaintext),
      aad: aesGcmAad(code, deviceId),
    );
  }
}

class _DerLength {
  const _DerLength(this.length, this.next);

  final int length;
  final int next;
}
