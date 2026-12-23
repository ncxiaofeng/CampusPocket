import 'dart:async';
import 'dart:convert';

import 'package:flutter/material.dart';
import 'package:webview_flutter/webview_flutter.dart';

import '../../app_state.dart';
import '../../core/campus_endpoints.dart';
import '../../data/parcel/parcel_models.dart';
import '../../data/parcel/parcel_tracking_client.dart';
import '../../data/parcel/parcel_web_track_extractor.dart';
import '../theme/glass_theme.dart';

/// 内嵌双源网页查单页：百度快递（默认主源）/ 快递 100 H5。
///
/// - 标准手机 Safari UA，开启 JS 与 DOM Storage；
/// - 页面加载稳定后自动、或用户点「提取轨迹到卡片」时，通过只读 JS 读取页面文本，
///   交给 [ParcelWebTrackExtractor] 提取真实时间戳 + 轨迹行并回填卡片；
/// - 广告 / 导航词与快递 100 蜜罐会被严格过滤，且绝不会自动把包裹置为已取件。
class ParcelWebQueryScreen extends StatefulWidget {
  final CampusAppState appState;
  final ParcelRecord record;
  final ParcelWebSource initialSource;

  const ParcelWebQueryScreen({
    super.key,
    required this.appState,
    required this.record,
    this.initialSource = ParcelWebSource.baidu,
  });

  @override
  State<ParcelWebQueryScreen> createState() => _ParcelWebQueryScreenState();
}

class _ParcelWebQueryScreenState extends State<ParcelWebQueryScreen> {
  late final WebViewController _controller;
  late ParcelWebSource _source;
  int _loadGeneration = 0;
  String? _lastAppliedText;
  String? _note = '页面加载中…';
  bool _isPageLoading = true;
  bool _extracting = false;

  CampusAppState get app => widget.appState;

  @override
  void initState() {
    super.initState();
    _source = widget.initialSource;
    _controller = WebViewController()
      ..setJavaScriptMode(JavaScriptMode.unrestricted)
      ..setBackgroundColor(Colors.white)
      ..setUserAgent(CampusEndpoints.mobileBrowserUserAgent)
      ..setNavigationDelegate(
        NavigationDelegate(
          onPageFinished: (_) {
            _markPageLoaded();
            _loadGeneration++;
            _scheduleAutoExtract(_loadGeneration);
          },
          onProgress: (progress) {
            if (progress >= 80) _markPageLoaded();
          },
        ),
      );
    _loadSource(_source);
  }

  String _urlFor(ParcelWebSource source) =>
      app.parcelRepository.webQueryUrl(widget.record, source);

  void _loadSource(ParcelWebSource source) {
    _controller.loadRequest(Uri.parse(_urlFor(source)));
  }

  /// 页面进度到达 80% 或 onPageFinished 时结束「加载中」提示，避免物流轨迹已渲染
  /// 但顶部文案永远停在「页面加载中…」。
  void _markPageLoaded() {
    if (!mounted) return;
    if (!_isPageLoading && _note != '页面加载中…') return;
    setState(() {
      _isPageLoading = false;
      if (_note == '页面加载中…') {
        _note = '页面已加载 · 若已看到轨迹可点右上角提取';
      }
    });
  }

  void _scheduleAutoExtract(int generation) {
    Future<void>.delayed(const Duration(milliseconds: 1500), () {
      if (!mounted || generation != _loadGeneration) return;
      _extract(auto: true);
    });
    Future<void>.delayed(const Duration(milliseconds: 4200), () {
      if (!mounted || generation != _loadGeneration) return;
      _extract(auto: true);
    });
  }

  Future<String> _readPageText() async {
    try {
      final raw = await _controller.runJavaScriptReturningResult(
        _READ_PAGE_TEXT_JS,
      );
      return _decodeBase64Js(raw);
    } catch (_) {
      return '';
    }
  }

  Future<void> _extract({required bool auto}) async {
    if (_extracting) return;
    _extracting = true;
    try {
      final text = await _readPageText();
      ParcelWebTrackResult? result;
      try {
        result = ParcelWebTrackExtractor.extract(text);
      } catch (_) {
        result = null;
      }
      if (!mounted) return;
      if (result == null) {
        if (!auto) {
          setState(() => _note = '未提取到可信轨迹：请等页面加载完，或换一个源再点「提取轨迹到卡片」');
        }
        return;
      }
      if (text == _lastAppliedText) {
        if (!auto) {
          setState(() => _note = '轨迹已回填，无需重复提取');
        }
        return;
      }
      _lastAppliedText = text;
      final applied = await app.applyParcelWebTracks(widget.record.id, text);
      if (!mounted) return;
      setState(() {
        _note = applied == null
            ? '页面轨迹未能写入卡片，请稍后重试'
            : '已${auto ? '自动' : ''}提取 ${result!.tracks.length} 条轨迹并回填卡片';
      });
    } finally {
      _extracting = false;
    }
  }

  void _switchSource(ParcelWebSource source) {
    if (source == _source) return;
    setState(() {
      _source = source;
      _isPageLoading = true;
      _lastAppliedText = null;
      _note = '页面加载中…';
    });
    _loadSource(source);
  }

  @override
  Widget build(BuildContext context) {
    final title = widget.record.trackingNo?.trim().isNotEmpty == true
        ? widget.record.trackingNo!.trim()
        : '物流轨迹';
    return Scaffold(
      backgroundColor: Colors.white,
      appBar: AppBar(
        backgroundColor: Colors.white,
        foregroundColor: const Color(0xFF111827),
        elevation: 0,
        scrolledUnderElevation: 0,
        title: Text('网页查单 · $title'),
      ),
      body: Column(
        children: [
          Padding(
            padding: const EdgeInsets.fromLTRB(12, 4, 12, 6),
            child: Row(
              children: [
                ChoiceChip(
                  label: Text(ParcelWebSource.baidu.displayName),
                  selected: _source == ParcelWebSource.baidu,
                  onSelected: (_) => _switchSource(ParcelWebSource.baidu),
                ),
                const SizedBox(width: 8),
                ChoiceChip(
                  label: Text(ParcelWebSource.kuaidi100.displayName),
                  selected: _source == ParcelWebSource.kuaidi100,
                  onSelected: (_) => _switchSource(ParcelWebSource.kuaidi100),
                ),
                const Spacer(),
                TextButton(
                  onPressed: _extracting ? null : () => _extract(auto: false),
                  child: Text(_extracting ? '提取中…' : '提取轨迹到卡片'),
                ),
              ],
            ),
          ),
          if (_note != null)
            Padding(
              padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 2),
              child: Align(
                alignment: Alignment.centerLeft,
                child: Text(
                  _note!,
                  style: TextStyle(
                    fontSize: 11.5,
                    color: GlassColors.muted(context),
                  ),
                ),
              ),
            ),
          Expanded(child: WebViewWidget(controller: _controller)),
        ],
      ),
    );
  }
}

/// 只读 JS：读取页面可见文本（含同源 iframe）并 Base64 回传，避免中文 / 换行 / 引号在
/// 桥接中转义出错。Base64 编码优先使用标准 TextEncoder，仅在旧 WebView 上回退到手工
/// UTF-8 百分号解码，不再依赖已弃用的 unescape。
const String _READ_PAGE_TEXT_JS = '''
(function() {
  function readText(doc) {
    try {
      if (!doc) return '';
      var body = (doc.body && doc.body.innerText) ? doc.body.innerText : '';
      if (!body) {
        body = (doc.documentElement && doc.documentElement.innerText) || '';
      }
      return body || '';
    } catch (e) { return ''; }
  }
  function toBase64(text) {
    var binary = '';
    try {
      if (typeof TextEncoder !== 'undefined') {
        var bytes = new TextEncoder().encode(text);
        var chunk = 0x8000;
        for (var i = 0; i < bytes.length; i += chunk) {
          binary += String.fromCharCode.apply(null, bytes.subarray(i, i + chunk));
        }
        return btoa(binary);
      }
    } catch (e) {}
    // 兼容回退：没有 TextEncoder 时手工把 UTF-8 百分号编码还原为字节串。
    var encoded = encodeURIComponent(text);
    for (var j = 0; j < encoded.length; j++) {
      if (encoded.charAt(j) === '%') {
        binary += String.fromCharCode(parseInt(encoded.substr(j + 1, 2), 16));
        j += 2;
      } else {
        binary += encoded.charAt(j);
      }
    }
    return btoa(binary);
  }
  try {
    var parts = [];
    var total = 0;
    function add(text) {
      if (!text || total >= 200000) return;
      var slice = String(text).slice(0, 200000 - total);
      if (slice) { parts.push(slice); total += slice.length; }
    }
    add(readText(document));
    // 同源 iframe 一并读取；跨域访问会抛异常，安全忽略。
    var frames = window.frames || [];
    for (var f = 0; f < frames.length; f++) {
      try {
        var frame = frames[f];
        if (!frame || frame === window) continue;
        add(readText(frame.document));
      } catch (e) {}
    }
    return toBase64(parts.join('\\n').slice(0, 200000));
  } catch (e) { return ''; }
})()
''';

String _decodeBase64Js(Object? raw) {
  if (raw == null) return '';
  var value = raw.toString().trim();
  if (value.isEmpty || value == 'null') return '';
  if (value.startsWith('"')) {
    try {
      final decoded = jsonDecode(value);
      if (decoded is String) value = decoded;
    } catch (_) {
      // 保持原值再尝试 Base64 解码。
    }
  }
  value = value.replaceAll(r'\/', '/');
  if (value.isEmpty) return '';
  try {
    return utf8.decode(base64Decode(value));
  } catch (_) {
    return '';
  }
}
