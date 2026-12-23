import 'dart:convert';

import 'package:crypto/crypto.dart';

/// 快递鸟免费版接口签名（纯函数）。
///
/// 标准签名：`DataSign = Base64(MD5_hex_lower(RequestData + AppKey))`，
/// 表单提交时再做一次 URL 编码。
class ParcelApiSignatures {
  ParcelApiSignatures._();

  /// MD5 的小写十六进制字符串（UTF-8 编码）。
  static String md5LowerHex(String text) =>
      md5.convert(utf8.encode(text)).toString().toLowerCase();

  /// 快递鸟 DataSign 的原始 Base64 值（未 URL 编码）。
  static String kdniaoDataSignRaw(String requestData, String appKey) {
    final hex = md5LowerHex('$requestData$appKey');
    return base64Encode(utf8.encode(hex));
  }

  /// 快递鸟 DataSign 的 URL 编码传输值（表单提交用）。
  static String kdniaoDataSign(String requestData, String appKey) =>
      Uri.encodeComponent(kdniaoDataSignRaw(requestData, appKey));
}
