import 'dart:async';
import 'dart:ui';

import 'package:flutter/material.dart';
import 'package:webview_flutter/webview_flutter.dart';

import '../../app_state.dart';
import '../../core/campus_endpoints.dart';
import '../../data/models.dart';
import '../../data/platform_bridges.dart';
import '../theme/glass_theme.dart';

/// 应用内悬浮挂课胶囊 / 可展开小窗：挂在 ShellScreen 顶部 Overlay，
/// 切换任意 Tab 都不会销毁；内部 WebView 继续播放课程视频。
class ZhihuishuFloatingOverlay extends StatefulWidget {
  final CampusAppState appState;
  final VoidCallback onRestoreFullScreen;

  const ZhihuishuFloatingOverlay({
    super.key,
    required this.appState,
    required this.onRestoreFullScreen,
  });

  @override
  State<ZhihuishuFloatingOverlay> createState() =>
      _ZhihuishuFloatingOverlayState();
}

class _ZhihuishuFloatingOverlayState extends State<ZhihuishuFloatingOverlay> {
  bool _expanded = false;
  Offset _offset = const Offset(16, 120);
  WebViewController? _controller;
  Timer? _syncTimer;

  static const double _collapsedWidth = 148.0;
  static const double _collapsedHeight = 46.0;

  @override
  void initState() {
    super.initState();
    _initWebView();
  }

  @override
  void dispose() {
    _syncTimer?.cancel();
    super.dispose();
  }

  Future<void> _initWebView() async {
    final url = widget.appState.zhihuishuFloatingUrl;
    if (url == null || url.isEmpty) return;

    final cookies = <CookieRecord>[];
    for (final host in CampusEndpoints.zhihuishuHosts) {
      cookies.addAll(
        await widget.appState.authRepository.loadCookiesForHost(host),
      );
    }
    await WkCookieBridge.setCookies(cookies);

    final controller = WebViewController();
    await controller.setJavaScriptMode(JavaScriptMode.unrestricted);
    await controller.setUserAgent(CampusEndpoints.desktopUserAgent);
    await controller.setNavigationDelegate(
      NavigationDelegate(
        onPageFinished: (_) async {
          try {
            await controller.runJavaScript(
              'var m=document.querySelector(\'meta[name="viewport"]\');'
              'if(m){m.setAttribute("content","width=1280, initial-scale=0.32");}',
            );
          } catch (_) {}
        },
      ),
    );
    await controller.loadRequest(Uri.parse(url));
    if (!mounted) return;
    setState(() => _controller = controller);
  }

  void _clampOffset(Size screen) {
    final maxX = (screen.width - _collapsedWidth - 8).clamp(
      0.0,
      double.maxFinite,
    );
    final maxY = (screen.height - 160).clamp(0.0, double.maxFinite);
    _offset = Offset(_offset.dx.clamp(8.0, maxX), _offset.dy.clamp(8.0, maxY));
  }

  @override
  Widget build(BuildContext context) {
    final screen = MediaQuery.sizeOf(context);
    _clampOffset(screen);

    final width = _expanded
        ? (screen.width - 32).clamp(0.0, 420.0)
        : _collapsedWidth;
    final height = _expanded ? 300.0 : _collapsedHeight;

    return Positioned(
      left: _offset.dx,
      top: _offset.dy,
      child: GestureDetector(
        behavior: HitTestBehavior.opaque,
        onPanUpdate: (details) {
          if (!mounted) return;
          setState(() {
            _offset += details.delta;
          });
        },
        onPanEnd: (_) {
          if (!mounted) return;
          // 松手自动贴边：横向吸附最近左右边缘，保留少量留白与底栏间距。
          final maxX = (screen.width - _collapsedWidth - 8).clamp(
            0.0,
            double.maxFinite,
          );
          setState(() {
            _offset = Offset(
              _offset.dx < maxX / 2 ? 8 : maxX,
              _offset.dy.clamp(
                8.0,
                (screen.height - 160).clamp(0.0, double.maxFinite),
              ),
            );
          });
        },
        onTap: _expanded ? null : () => setState(() => _expanded = true),
        child: AnimatedContainer(
          duration: const Duration(milliseconds: 200),
          width: width,
          height: height,
          decoration: BoxDecoration(
            borderRadius: BorderRadius.circular(_expanded ? 20 : 24),
            boxShadow: [
              BoxShadow(
                color: Colors.black.withValues(alpha: 0.28),
                blurRadius: 20,
                offset: const Offset(0, 8),
              ),
            ],
          ),
          clipBehavior: Clip.antiAlias,
          child: BackdropFilter(
            filter: ImageFilter.blur(sigmaX: 20, sigmaY: 20),
            child: Container(
              decoration: BoxDecoration(
                color:
                    (Theme.of(context).brightness == Brightness.dark
                            ? Colors.black
                            : Colors.white)
                        .withValues(alpha: 0.88),
                borderRadius: BorderRadius.circular(_expanded ? 20 : 24),
                border: Border.all(
                  color: GlassColors.primary.withValues(alpha: 0.35),
                ),
              ),
              child: _expanded ? _buildExpanded() : _buildCollapsed(),
            ),
          ),
        ),
      ),
    );
  }

  Widget _buildCollapsed() {
    return Row(
      mainAxisSize: MainAxisSize.min,
      children: [
        const SizedBox(width: 10),
        Container(
          width: 9,
          height: 9,
          decoration: const BoxDecoration(
            color: GlassColors.primary,
            shape: BoxShape.circle,
          ),
        ),
        const SizedBox(width: 8),
        Expanded(
          child: Column(
            mainAxisAlignment: MainAxisAlignment.center,
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              const Text(
                '智慧树挂课中',
                style: TextStyle(fontSize: 11.5, fontWeight: FontWeight.w800),
              ),
              Text(
                widget.appState.zhihuishuFloatingTitle,
                maxLines: 1,
                overflow: TextOverflow.ellipsis,
                style: TextStyle(
                  fontSize: 10,
                  color: GlassColors.muted(context),
                ),
              ),
            ],
          ),
        ),
        const Icon(Icons.expand_less_rounded, size: 18),
        const SizedBox(width: 8),
      ],
    );
  }

  Widget _buildExpanded() {
    return Column(
      children: [
        Container(
          padding: const EdgeInsets.symmetric(horizontal: 8),
          child: Row(
            children: [
              const Icon(
                Icons.school_outlined,
                size: 16,
                color: GlassColors.primary,
              ),
              const SizedBox(width: 6),
              Expanded(
                child: Text(
                  widget.appState.zhihuishuFloatingTitle,
                  maxLines: 1,
                  overflow: TextOverflow.ellipsis,
                  style: const TextStyle(
                    fontSize: 12.5,
                    fontWeight: FontWeight.w800,
                  ),
                ),
              ),
              IconButton(
                tooltip: '切回全屏',
                onPressed: widget.onRestoreFullScreen,
                icon: const Icon(Icons.fullscreen_rounded, size: 18),
                visualDensity: VisualDensity.compact,
              ),
              IconButton(
                tooltip: '收起',
                onPressed: () => setState(() => _expanded = false),
                icon: const Icon(Icons.expand_more_rounded, size: 18),
                visualDensity: VisualDensity.compact,
              ),
              IconButton(
                tooltip: '结束挂课',
                onPressed: () => widget.appState.stopZhihuishuFloating(),
                icon: const Icon(
                  Icons.close_rounded,
                  size: 18,
                  color: GlassColors.danger,
                ),
                visualDensity: VisualDensity.compact,
              ),
            ],
          ),
        ),
        Expanded(
          child: _controller == null
              ? const Center(child: CircularProgressIndicator())
              : WebViewWidget(controller: _controller!),
        ),
      ],
    );
  }
}
