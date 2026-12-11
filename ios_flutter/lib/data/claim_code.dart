/// 领取码规范化 / 展示格式，与官网 `functions/api/claim/_lib/codes.ts` 完全一致。
///
/// 字符集剔除了易混的 `0/O/1/I`；容忍大小写、空格与任意连字符。
class ClaimCode {
  ClaimCode._();

  static const String charset = 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789';
  static const int length = 8;

  static final RegExp _pattern = RegExp('^[$charset]{$length}\$');

  /// 返回 8 位大写短码；非法返回 null。
  static String? normalize(String? input) {
    final normalized =
        (input ?? '').replaceAll(RegExp(r'[\s-]+'), '').toUpperCase();
    return _pattern.hasMatch(normalized) ? normalized : null;
  }

  /// 展示格式 `XXXX-XXXX`；非法输入原样返回（不吞掉用户输入）。
  static String format(String? input) {
    final normalized = normalize(input);
    if (normalized == null) return input ?? '';
    return '${normalized.substring(0, 4)}-${normalized.substring(4)}';
  }
}

/// 官网验证成功后的回跳深链：`campuspocket://claim?code=XXXX-XXXX`。
///
/// 安全边界：只认 scheme `campuspocket` + host `claim`，其它 URL 一律返回 null；
/// 回跳**不携带任何密钥**，最多带一个领取码，这里只做规范化，不做网络 / 解密动作。
class ClaimDeepLink {
  ClaimDeepLink._();

  static const String scheme = 'campuspocket';
  static const String host = 'claim';

  /// 解析结果：`code == null` 表示链接合法但没带码（官网默认「返回 App」按钮）。
  static ClaimDeepLinkRequest? parse(String? rawUrl) {
    final text = (rawUrl ?? '').trim();
    if (text.isEmpty) return null;
    final uri = Uri.tryParse(text);
    if (uri == null) return null;
    if (uri.scheme.toLowerCase() != scheme) return null;
    if (uri.host.toLowerCase() != host) return null;
    final code = ClaimCode.normalize(uri.queryParameters['code']);
    return ClaimDeepLinkRequest(code);
  }

  static String build(String code) {
    final normalized = ClaimCode.normalize(code);
    if (normalized == null) return '$scheme://$host';
    return '$scheme://$host?code=${ClaimCode.format(normalized)}';
  }
}

class ClaimDeepLinkRequest {
  const ClaimDeepLinkRequest(this.code);

  final String? code;
}