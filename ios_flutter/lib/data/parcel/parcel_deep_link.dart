/// `campuspocket://parcel/...` 深链解析结果（纯字符串实现，便于单测）。
enum ParcelDeepLinkKind { home, codes, import }

class ParcelDeepLinkResult {
  final ParcelDeepLinkKind kind;
  final String? provider;

  /// 需要导入的快递文本（`import` 深链携带的 `text` 参数）。
  final String? text;

  /// 来源标记（如 `ios_shortcut`）。
  final String? source;

  const ParcelDeepLinkResult({
    required this.kind,
    this.provider,
    this.text,
    this.source,
  });
}

/// 深链解析：
/// - `campuspocket://parcel/home` → 快递主页
/// - `campuspocket://parcel/codes` → 双平台亮码页
/// - `campuspocket://parcel/codes?provider=pdd` → 亮码页并优先展示拼多多
/// - `campuspocket://parcel/import?source=ios_shortcut&text=...` → 解析并入库快递文本
class ParcelDeepLink {
  ParcelDeepLink._();

  static const String scheme = 'campuspocket';
  static const String host = 'parcel';

  static ParcelDeepLinkResult? parse(String? url) {
    final raw = url?.trim() ?? '';
    if (raw.isEmpty) return null;
    final prefix = '$scheme://$host';
    if (!raw.toLowerCase().startsWith(prefix)) return null;
    final rest = raw.substring(prefix.length).split('#').first;
    final queryIndex = rest.indexOf('?');
    final path = (queryIndex >= 0 ? rest.substring(0, queryIndex) : rest)
        .replaceAll(RegExp(r'^/+|/+$'), '')
        .toLowerCase();
    final query =
        queryIndex >= 0 ? rest.substring(queryIndex + 1) : '';
    final params = _parseQuery(query);

    switch (path) {
      case '':
      case 'home':
        return const ParcelDeepLinkResult(kind: ParcelDeepLinkKind.home);
      case 'codes':
        final provider = _clean(params['provider']) ?? _clean(params['focus']);
        return ParcelDeepLinkResult(
          kind: ParcelDeepLinkKind.codes,
          provider: provider?.toLowerCase(),
        );
      case 'import':
        final text = params['text'];
        return ParcelDeepLinkResult(
          kind: ParcelDeepLinkKind.import,
          text: text?.trim().isEmpty == true ? null : text?.trim(),
          source: _clean(params['source']),
        );
      default:
        return null;
    }
  }

  /// 兼容 Android 路由约定的辅助入口：返回路由字符串。
  static String? routeFor(String? url) {
    final result = parse(url);
    if (result == null) return null;
    switch (result.kind) {
      case ParcelDeepLinkKind.home:
      case ParcelDeepLinkKind.import:
        return '/parcel';
      case ParcelDeepLinkKind.codes:
        final provider = result.provider;
        return provider == null || provider.isEmpty
            ? '/parcel/codes'
            : '/parcel/codes?focus=$provider';
    }
  }

  static Map<String, String> _parseQuery(String query) {
    final result = <String, String>{};
    if (query.trim().isEmpty) return result;
    for (final part in query.split('&')) {
      if (part.isEmpty) continue;
      final index = part.indexOf('=');
      final rawKey = index >= 0 ? part.substring(0, index) : part;
      final rawValue = index >= 0 ? part.substring(index + 1) : '';
      final key = _decode(rawKey).trim().toLowerCase();
      if (key.isEmpty) continue;
      result[key] = _decode(rawValue);
    }
    return result;
  }

  static String _decode(String value) {
    try {
      return Uri.decodeQueryComponent(value);
    } catch (_) {
      return value;
    }
  }

  static String? _clean(String? value) {
    final clean = value?.trim() ?? '';
    return clean.isEmpty ? null : clean;
  }
}
