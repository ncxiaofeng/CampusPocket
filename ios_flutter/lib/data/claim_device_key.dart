import 'dart:convert';
import 'dart:typed_data';

import 'package:pointycastle/export.dart' as pc;

import 'claim_crypto.dart';
import 'secure_vault.dart';

/// 设备签名密钥：`cp_claim` v2 的长期身份。
class ClaimDeviceKey {
  ClaimDeviceKey(this._keyPair, this.publicKeyRaw);

  final P256KeyPair _keyPair;

  /// 65 字节未压缩 SEC1 公钥原始点。
  final Uint8List publicKeyRaw;

  pc.ECPublicKey get publicKey => _keyPair.publicKey;

  /// `hex(SHA-256(publicKeyRaw))`，64 位小写 hex。
  String get deviceId => CpClaimCrypto.deviceId(publicKeyRaw);

  /// 对 UTF-8 原文签名，返回 64 字节 IEEE P1363（`r(32) || s(32)`）。
  Future<Uint8List> sign(String message) async {
    final bytes = CpClaimCrypto.signP1363(_keyPair.privateKey, utf8.encode(message));
    if (bytes.length != CpClaimCrypto.signatureBytes) {
      throw StateError('设备签名格式异常');
    }
    return bytes;
  }
}

/// 设备签名密钥的持久化实现（iOS Keychain，经 [SecureVault] 抽象）。
///
/// Keychain 保存 32 字节大端私钥标量 `d`（Base64URL），恢复时通过 `Q = G * d` 确定性推导公钥。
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
      if (d == null || d.length != CpClaimCrypto.coordinateBytes) return null;
      final keyPair = CpClaimCrypto.keyPairFromPrivateScalar(d);
      return _build(keyPair);
    } catch (_) {
      return null;
    }
  }

  Future<ClaimDeviceKey> _generateAndPersist() async {
    final keyPair = CpClaimCrypto.generateP256KeyPair();
    final key = _build(keyPair);
    final dBytes = CpClaimCrypto.bigIntToFixedBytes(
      keyPair.privateKey.d!,
      CpClaimCrypto.coordinateBytes,
    );
    await _vault.write(
      _storageKey,
      jsonEncode({
        'v': 2,
        'd': CpClaimCrypto.base64UrlEncode(dBytes),
      }),
    );
    return key;
  }

  ClaimDeviceKey _build(P256KeyPair keyPair) {
    final raw = CpClaimCrypto.encodeEcPublicKey(keyPair.publicKey);
    if (raw.length != CpClaimCrypto.publicKeyBytes || raw[0] != 0x04) {
      throw StateError('P-256 公钥必须是 65 字节未压缩点');
    }
    return ClaimDeviceKey(keyPair, raw);
  }
}
