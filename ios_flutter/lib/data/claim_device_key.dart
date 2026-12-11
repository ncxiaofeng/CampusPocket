import 'dart:convert';
import 'dart:typed_data';

import 'package:cryptography/cryptography.dart';

import 'claim_crypto.dart';
import 'secure_vault.dart';

/// 设备签名密钥：`cp_claim` v2 的长期身份。
///
/// 它只做一件事：对 `init|...` / `fetch|...` 原文做 ECDSA-P256-SHA256 签名
/// （输出 64 字节 P1363）。设备指纹 `deviceId = hex(SHA-256(公钥原始点))` 由它推导，
/// 官网据此做单设备配额与信封 AAD 绑定。
class ClaimDeviceKey {
  ClaimDeviceKey(this._keyPair, this._publicKey, this.publicKeyRaw);

  final EcKeyPair _keyPair;
  final EcPublicKey _publicKey;

  /// 65 字节未压缩 SEC1 公钥原始点。
  final Uint8List publicKeyRaw;

  EcPublicKey get publicKey => _publicKey;

  /// `hex(SHA-256(publicKeyRaw))`，64 位小写 hex。
  String get deviceId => CpClaimCrypto.deviceId(publicKeyRaw);

  /// 对 UTF-8 原文签名，返回 64 字节 IEEE P1363（`r(32) || s(32)`）。
  Future<Uint8List> sign(String message) async {
    final signature = await CpClaimCrypto.ecdsa.sign(
      utf8.encode(message),
      keyPair: _keyPair,
    );
    final bytes = CpClaimCrypto.normalizeSignature(signature.bytes);
    if (bytes.length != CpClaimCrypto.signatureBytes) {
      throw StateError('设备签名格式异常');
    }
    return bytes;
  }
}

/// 设备签名密钥的持久化实现（iOS Keychain，经 [SecureVault] 抽象）。
///
/// Keychain 里保存的是 `package:cryptography` 2.x 的 EC 私钥/公钥分量
/// （`EcKeyPairData` 的 `d`、`x`、`y`，各自 Base64URL），读取时重建
/// [EcKeyPairData] 与 [EcKeyPair]；公钥统一由
/// [CpClaimCrypto.encodeEcPublicKey] 导出 65 字节未压缩 SEC1 点。
///
/// 读取时如果 Keychain 内容损坏，会重新生成并把新 key 写回，绝不半途而废。
class ClaimDeviceKeyStore {
  ClaimDeviceKeyStore(this._vault);

  static const String _storageKey = 'cp_claim_device_key_v1';

  final SecureVault _vault;

  ClaimDeviceKey? _cached;

  Future<ClaimDeviceKey> load() async {
    final cached = _cached;
    if (cached != null) return cached;
    final restored = await _restore();
    if (restored != null) {
      _cached = restored;
      return restored;
    }
    final created = await _generateAndPersist();
    _cached = created;
    return created;
  }

  Future<void> clear() async {
    _cached = null;
    await _vault.delete(_storageKey);
  }

  Future<ClaimDeviceKey?> _restore() async {
    final raw = await _vault.read(_storageKey);
    if (raw == null || raw.trim().isEmpty) return null;
    try {
      final map = jsonDecode(raw) as Map<String, dynamic>;
      final d = CpClaimCrypto.base64UrlDecode('${map['d'] ?? ''}');
      final x = CpClaimCrypto.base64UrlDecode('${map['x'] ?? ''}');
      final y = CpClaimCrypto.base64UrlDecode('${map['y'] ?? ''}');
      if (d == null || x == null || y == null) return null;

      final data = EcKeyPairData(
        d: _fixedCoordinate(d),
        x: _fixedCoordinate(x),
        y: _fixedCoordinate(y),
        type: KeyPairType.p256,
      );
      final publicKey = await data.extractPublicKey();
      return _build(data, publicKey);
    } catch (_) {
      return null;
    }
  }

  Future<ClaimDeviceKey> _generateAndPersist() async {
    final keyPair = await CpClaimCrypto.ecdsa.newKeyPair();
    final data = await keyPair.extract();
    final publicKey = await keyPair.extractPublicKey();
    final key = _build(keyPair, publicKey);
    await _vault.write(
      _storageKey,
      jsonEncode({
        'v': 1,
        'd': CpClaimCrypto.base64UrlEncode(_fixedCoordinate(data.d)),
        'x': CpClaimCrypto.base64UrlEncode(_fixedCoordinate(data.x)),
        'y': CpClaimCrypto.base64UrlEncode(_fixedCoordinate(data.y)),
      }),
    );
    return key;
  }

  ClaimDeviceKey _build(EcKeyPair keyPair, EcPublicKey publicKey) {
    final raw = CpClaimCrypto.encodeEcPublicKey(publicKey);
    if (raw.length != CpClaimCrypto.publicKeyBytes || raw[0] != 0x04) {
      throw StateError('P-256 公钥必须是 65 字节未压缩点');
    }
    return ClaimDeviceKey(keyPair, publicKey, raw);
  }

  /// 大端定长 32 字节：去多余前导 0、必要时左补 0（Keychain 里存的是 d / x / y）。
  static Uint8List _fixedCoordinate(List<int> value) {
    if (value.isEmpty) {
      throw const FormatException('EC 坐标分量不能为空');
    }
    var start = 0;
    while (start < value.length - 1 && value[start] == 0) {
      start++;
    }
    final size = value.length - start;
    if (size > CpClaimCrypto.coordinateBytes) {
      throw const FormatException('EC 坐标分量超过 32 字节');
    }
    final out = Uint8List(CpClaimCrypto.coordinateBytes);
    out.setRange(
      CpClaimCrypto.coordinateBytes - size,
      CpClaimCrypto.coordinateBytes,
      value.sublist(start),
    );
    return out;
  }
}