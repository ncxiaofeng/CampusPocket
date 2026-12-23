import 'dart:async';
import 'dart:convert';
import 'dart:io';

/// 一次 HTTP 响应（保留状态码、UTF-8 文本与 Set-Cookie，供纯 Dart 查单 / AI 调用使用）。
class IoHttpResult {
  final int statusCode;
  final String body;

  /// 本次请求（含重定向链）收到的全部 `Set-Cookie` 原始头。
  final List<String> setCookies;

  const IoHttpResult({
    required this.statusCode,
    required this.body,
    this.setCookies = const [],
  });

  bool get isSuccessful => statusCode >= 200 && statusCode < 300;
}

/// 轻量纯 Dart HTTP 工具：不携带任何学校 Cookie，不依赖第三方包。
class IoHttp {
  IoHttp._();

  static const String defaultUserAgent =
      'Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X) '
      'AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.0 '
      'Mobile/15E148 Safari/604.1';

  static Future<IoHttpResult> get(
    String url, {
    Map<String, String> headers = const {},
    Duration timeout = const Duration(seconds: 9),
  }) async {
    final client = HttpClient()..connectionTimeout = timeout;
    final collectedCookies = <String>[];
    try {
      var current = Uri.parse(url);
      const maxRedirects = 5;
      for (var hop = 0;; hop++) {
        final request = await client.getUrl(current).timeout(timeout);
        request.followRedirects = false;
        _applyHeaders(request, headers);
        if (collectedCookies.isNotEmpty) {
          final merged = _mergeCookieHeader(
            request.headers.value(HttpHeaders.cookieHeader),
            collectedCookies,
          );
          if (merged != null) {
            request.headers.set(HttpHeaders.cookieHeader, merged);
          }
        }
        final response = await request.close().timeout(timeout);
        response.headers.forEach((name, values) {
          if (name.toLowerCase() == HttpHeaders.setCookieHeader) {
            collectedCookies.addAll(values);
          }
        });
        final location = response.headers.value(HttpHeaders.locationHeader);
        final isRedirect = response.statusCode == 301 ||
            response.statusCode == 302 ||
            response.statusCode == 303 ||
            response.statusCode == 307 ||
            response.statusCode == 308;
        if (isRedirect && location != null && location.isNotEmpty) {
          await response.drain<void>().timeout(timeout);
          if (hop >= maxRedirects) {
            return IoHttpResult(
              statusCode: 0,
              body: '',
              setCookies: List.unmodifiable(collectedCookies),
            );
          }
          current = current.resolve(location);
          continue;
        }
        final text = await response
            .transform(utf8.decoder)
            .join()
            .timeout(timeout);
        return IoHttpResult(
          statusCode: response.statusCode,
          body: text,
          setCookies: List.unmodifiable(collectedCookies),
        );
      }
    } catch (_) {
      return IoHttpResult(
        statusCode: 0,
        body: '',
        setCookies: List.unmodifiable(collectedCookies),
      );
    } finally {
      client.close(force: true);
    }
  }

  static Future<IoHttpResult> postJson(
    String url, {
    required Map<String, String> headers,
    required String body,
    Duration timeout = const Duration(seconds: 30),
  }) {
    return _send(
      method: 'POST',
      url: url,
      headers: headers,
      body: body,
      timeout: timeout,
      contentType: ContentType.json,
    );
  }

  /// 表单 POST（`application/x-www-form-urlencoded`），供快递鸟等传统表单接口使用。
  static Future<IoHttpResult> postForm(
    String url, {
    required Map<String, String> headers,
    required String body,
    Duration timeout = const Duration(seconds: 20),
  }) {
    return _send(
      method: 'POST',
      url: url,
      headers: headers,
      body: body,
      timeout: timeout,
      contentType:
          ContentType('application', 'x-www-form-urlencoded', charset: 'utf-8'),
    );
  }

  static Future<IoHttpResult> _send({
    required String method,
    required String url,
    required Map<String, String> headers,
    String? body,
    required Duration timeout,
    ContentType? contentType,
  }) async {
    final client = HttpClient()..connectionTimeout = timeout;
    try {
      final uri = Uri.parse(url);
      final request = method == 'POST'
          ? await client.postUrl(uri).timeout(timeout)
          : await client.getUrl(uri).timeout(timeout);
      _applyHeaders(request, headers);
      if (body != null) {
        final bytes = utf8.encode(body);
        request.headers.contentType = contentType ?? ContentType.json;
        request.contentLength = bytes.length;
        request.add(bytes);
      }
      final response = await request.close().timeout(timeout);
      final text = await response
          .transform(utf8.decoder)
          .join()
          .timeout(timeout);
      return IoHttpResult(statusCode: response.statusCode, body: text);
    } catch (_) {
      return const IoHttpResult(statusCode: 0, body: '');
    } finally {
      client.close(force: true);
    }
  }

  static void _applyHeaders(
    HttpClientRequest request,
    Map<String, String> headers,
  ) {
    request.headers.set(
      HttpHeaders.userAgentHeader,
      headers['User-Agent'] ?? defaultUserAgent,
    );
    for (final entry in headers.entries) {
      if (entry.key.toLowerCase() == 'user-agent') continue;
      request.headers.set(entry.key, entry.value);
    }
  }

  /// 合并已有 Cookie 头与本轮重定向链收集到的 Set-Cookie，供下一跳继续携带。
  static String? _mergeCookieHeader(
    String? existing,
    List<String> setCookies,
  ) {
    final pairs = <String, String>{};
    void addPairs(String header) {
      for (final part in header.split(';')) {
        final index = part.indexOf('=');
        if (index <= 0) continue;
        final name = part.substring(0, index).trim();
        final value = part.substring(index + 1).trim();
        if (name.isNotEmpty) pairs[name] = value;
      }
    }

    final current = existing?.trim() ?? '';
    if (current.isNotEmpty) addPairs(current);
    for (final raw in setCookies) {
      final first = raw.split(';').first.trim();
      if (first.isEmpty) continue;
      addPairs(first);
    }
    if (pairs.isEmpty) return null;
    return pairs.entries.map((e) => '${e.key}=${e.value}').join('; ');
  }
}
