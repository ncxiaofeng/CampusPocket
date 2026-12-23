import 'dart:convert';

import 'package:flutter/material.dart';
import 'package:url_launcher/url_launcher.dart';
import 'package:webview_flutter/webview_flutter.dart';

import '../../app_state.dart';
import '../../core/campus_endpoints.dart';
import '../../data/parcel/parcel_identity_web_policy.dart';
import '../../data/parcel/parcel_models.dart';
import '../../data/parcel/parcel_rules.dart';
import '../../data/platform_bridges.dart';
import '../theme/glass_theme.dart';

/// 双平台身份码亮码页：淘宝 / 菜鸟与拼多多。
///
/// 外层液态玻璃风格，内部扫码区强制纯白底；只有实际处于网页版亮码
/// （至少一个平台网页版或全屏 WebView 打开）才自动提亮并保持常亮，
/// 默认官方 App 极速直达不改亮度；切回纯极速直达 / 退出 / 退后台立即恢复。
/// 拦截电商 App scheme 自动跳转，仅用户点击时显式唤起。
class ParcelIdentityCodeScreen extends StatefulWidget {
  final CampusAppState appState;
  final String? focusProvider;

  const ParcelIdentityCodeScreen({
    super.key,
    required this.appState,
    this.focusProvider,
  });

  @override
  State<ParcelIdentityCodeScreen> createState() =>
      _ParcelIdentityCodeScreenState();
}

class _ParcelIdentityCodeScreenState extends State<ParcelIdentityCodeScreen>
    with WidgetsBindingObserver {
  final Map<String, WebViewController> _controllers = {};
  final Map<String, ParcelProviderRule> _providers = {};

  /// 官方 App 极速直达入口的安装检测结果：`providerKey:targetKey` → 是否可唤起。
  final Map<String, bool> _installedTargets = {};
  String? _message;
  String? _fullscreenKey;

  CampusAppState get app => widget.appState;

  /// 是否实际处于网页版亮码：至少一个平台网页版或全屏 WebView 打开。
  bool get _shouldBoostBrightness {
    if (_fullscreenKey != null) return true;
    if (app.parcelPreferences.pddOpenMode == PddOpenMode.webview) return true;
    return app.parcelPreferences.taobaoWebMode;
  }

  /// 只在网页版亮码时提亮 + 常亮；默认极速直达保持系统亮度与息屏策略。
  void _syncBrightness() {
    if (_shouldBoostBrightness) {
      ScreenBrightnessBridge.raiseForIdentityCode();
    } else {
      ScreenBrightnessBridge.restoreAfterIdentityCode();
    }
  }

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    _initProviders();
    WidgetsBinding.instance.addPostFrameCallback((_) {
      _syncBrightness();
      _detectInstalledTargets();
    });
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    ScreenBrightnessBridge.restoreAfterIdentityCode();
    super.dispose();
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    switch (state) {
      case AppLifecycleState.resumed:
        _syncBrightness();
        break;
      case AppLifecycleState.paused:
      case AppLifecycleState.hidden:
      case AppLifecycleState.detached:
        ScreenBrightnessBridge.restoreAfterIdentityCode();
        break;
      case AppLifecycleState.inactive:
        break;
    }
  }

  void _initProviders() {
    final rules = app.parcelRepository.rules;
    final order = [
      ParcelIdentityWebPolicy.providerTaobao,
      ParcelIdentityWebPolicy.providerPdd,
    ];
    final focus = widget.focusProvider?.trim().toLowerCase() ?? '';
    if (focus.isNotEmpty && order.contains(focus)) {
      order.remove(focus);
      order.insert(0, focus);
    }
    for (final key in order) {
      final provider = rules.provider(key);
      if (provider == null) continue;
      _providers[key] = provider;
      // 默认极速直达不创建 WebView；只有已保存为网页版（实验性）才提前加载。
      if (_isWebMode(key)) _ensureController(key);
    }
  }

  bool _isWebMode(String key) {
    if (key == ParcelIdentityWebPolicy.providerPdd) {
      return app.parcelPreferences.pddOpenMode == PddOpenMode.webview;
    }
    return app.parcelPreferences.taobaoWebMode;
  }

  WebViewController? _ensureController(String key) {
    final existing = _controllers[key];
    if (existing != null) return existing;
    final provider = _providers[key];
    if (provider == null) return null;
    final controller = _createController(key, provider);
    _controllers[key] = controller;
    return controller;
  }

  /// 用 `canLaunchUrl` 检测各直达入口（Android 端对应 PackageManager 检测）。
  Future<void> _detectInstalledTargets() async {
    final result = <String, bool>{};
    for (final entry in _providers.entries) {
      for (final target in ParcelIdentityWebPolicy.launchTargets(
        entry.key,
        entry.value,
      )) {
        var available = false;
        for (final raw in target.schemes) {
          final uri = Uri.tryParse(raw);
          if (uri == null) continue;
          try {
            if (await canLaunchUrl(uri)) {
              available = true;
              break;
            }
          } catch (_) {}
        }
        result['${entry.key}:${target.key}'] = available;
      }
    }
    if (!mounted) return;
    setState(() {
      _installedTargets
        ..clear()
        ..addAll(result);
    });
  }

  WebViewController _createController(
    String key,
    ParcelProviderRule provider,
  ) {
    final urls = ParcelIdentityWebPolicy.entryUrls(provider);
    var triedAlternate = false;
    late final WebViewController controller;
    controller = WebViewController()
      ..setJavaScriptMode(JavaScriptMode.unrestricted)
      ..setBackgroundColor(Colors.white)
      // 标准 Safari Mobile UA，避免 WebView 特征被淘宝 / 拼多多风控拦截。
      ..setUserAgent(CampusEndpoints.mobileBrowserUserAgent)
      ..setNavigationDelegate(
        NavigationDelegate(
          onNavigationRequest: (request) {
            final blocked = ParcelIdentityWebPolicy.shouldBlockAuto(
              request.url,
              provider: provider,
            );
            return blocked
                ? NavigationDecision.prevent
                : NavigationDecision.navigate;
          },
          onPageFinished: (url) {
            _onPageFinished(key, provider, controller, url);
          },
          onWebResourceError: (error) {
            if (error.isForMainFrame != true) return;
            if (urls.length > 1 && !triedAlternate) {
              triedAlternate = true;
              controller.loadRequest(Uri.parse(urls[1]));
            }
          },
        ),
      );
    if (urls.isNotEmpty) {
      controller.loadRequest(Uri.parse(urls.first));
    }
    return controller;
  }

  Future<void> _onPageFinished(
    String key,
    ParcelProviderRule provider,
    WebViewController controller,
    String url,
  ) async {
    // 登录 / 验证码 / 授权页：严禁注入裁剪 CSS（会误隐藏登录确认按钮、滑块验证层
    // 或协议勾选框），也暂不触发 1.8s 文本抓取，等真正落到身份码页再处理。
    if (ParcelIdentityWebPolicy.isLoginOrAuthUrl(url)) return;
    final css = provider.injectCss;
    if (css.trim().isNotEmpty) {
      try {
        await controller.runJavaScript(
          ParcelIdentityWebPolicy.cssInjectionScript(css),
        );
      } catch (_) {}
    }
    // 等待登录跳转 / 动态码渲染结束，再轻量只读提取页面文本。
    await Future<void>.delayed(const Duration(milliseconds: 1800));
    if (!mounted || _controllers[key] != controller) return;
    String? currentUrl;
    try {
      currentUrl = await controller.currentUrl();
    } catch (_) {}
    if (ParcelIdentityWebPolicy.isLoginOrAuthUrl(currentUrl)) return;
    await _syncPageText(key, controller, silent: true);
  }

  Future<void> _syncPageText(
    String key,
    WebViewController controller, {
    required bool silent,
  }) async {
    try {
      final raw = await controller.runJavaScriptReturningResult(
        ParcelIdentityWebPolicy.h5ExtractScript(),
      );
      final text = _decodeJsString(raw);
      if (text == null || text.isEmpty) {
        if (!silent && mounted) {
          setState(() => _message = '未读取到页面文本，请等待页面加载完成');
        }
        return;
      }
      final records = await app.ingestParcelText(
        text,
        ParcelRawSource.webviewSync,
      );
      if (!silent && mounted) {
        setState(() => _message = records.isEmpty
            ? '未识别到取件信息'
            : '已同步本页待取件 ${records.length} 条');
      }
    } catch (_) {
      if (!silent && mounted) {
        setState(() => _message = '同步页面文本失败，请稍后重试');
      }
    }
  }

  String? _decodeJsString(Object? raw) {
    if (raw == null) return null;
    final value = raw.toString().trim();
    if (value.isEmpty || value == 'null') return null;
    if (value.startsWith('"')) {
      try {
        final decoded = jsonDecode(value);
        if (decoded is String) {
          final clean = decoded.trim();
          return clean.isEmpty ? null : clean;
        }
      } catch (_) {}
    }
    return value;
  }

  Future<void> _reload(String key) async {
    final controller = _controllers[key] ?? _ensureController(key);
    if (controller == null) return;
    final urls = ParcelIdentityWebPolicy.entryUrls(_providers[key]);
    try {
      // 每次「刷新」回到身份码入口页；网页登录后点刷新即可离开登录 / 未登录提示页。
      if (urls.isNotEmpty) {
        await controller.loadRequest(Uri.parse(urls.first));
      } else {
        await controller.reload();
      }
    } catch (_) {}
  }

  Future<void> _clearPageSession(String key) async {
    final controller = _controllers[key];
    if (controller == null) return;
    try {
      await controller.runJavaScript(
        'try{localStorage.clear();sessionStorage.clear();}catch(e){}',
      );
      await controller.reload();
    } catch (_) {}
    if (mounted) {
      setState(() => _message = '已清空当前平台页内缓存，请重新登录');
    }
  }

  Future<bool> _launchOfficialApp(ParcelProviderRule provider) =>
      _launchSchemes(ParcelIdentityWebPolicy.fallbackSchemes(provider));

  Future<bool> _launchSchemes(List<String> schemes) async {
    for (final raw in schemes) {
      final uri = Uri.tryParse(raw);
      if (uri == null) continue;
      try {
        if (!await canLaunchUrl(uri)) continue;
        final ok = await launchUrl(uri, mode: LaunchMode.externalApplication);
        if (ok) return true;
      } catch (_) {}
    }
    return false;
  }

  Future<void> _launchTarget(ParcelLaunchTarget target) async {
    final ok = await _launchSchemes(target.schemes);
    if (!ok && mounted) {
      setState(
        () => _message =
            '未安装 ${target.title} 对应 App 或无法唤起，可换用其他入口或网页版（实验性）',
      );
    }
  }

  Future<void> _openOfficial(ParcelProviderRule provider) async {
    final ok = await _launchOfficialApp(provider);
    if (!ok && mounted) {
      setState(() => _message = '未安装官方 App 或无法唤起，可继续使用页内亮码');
    }
  }

  Future<void> _openPddWebLogin(String key) async {
    final controller = _controllers[key] ?? _ensureController(key);
    if (controller == null) return;
    try {
      await controller.loadRequest(
        Uri.parse(ParcelIdentityWebPolicy.pddWebLoginUrl),
      );
    } catch (_) {}
  }

  Future<void> _changePddMode(PddOpenMode mode) async {
    await app.setParcelPddOpenMode(mode);
    if (mode == PddOpenMode.webview) {
      _ensureController(ParcelIdentityWebPolicy.providerPdd);
    }
    if (mode == PddOpenMode.scheme && await app.consumePddSchemeHint()) {
      if (mounted) {
        setState(
          () => _message = '已启用官方 App 一键直达；如未安装拼多多，可切回网页版（实验性）',
        );
      }
    }
    if (mounted) {
      setState(() {});
      _syncBrightness();
    }
  }

  Future<void> _changeTaobaoWebMode(bool webMode) async {
    await app.setParcelTaobaoWebMode(webMode);
    if (webMode) _ensureController(ParcelIdentityWebPolicy.providerTaobao);
    if (mounted) {
      setState(() {});
      _syncBrightness();
    }
  }

  Future<void> _markPickedUp(ParcelRecord record) async {
    final ok = await app.markParcelPickedUp(record.id);
    if (!mounted) return;
    final station = record.stationName?.trim() ?? '';
    final code = record.pickupCode?.trim() ?? '';
    setState(() {
      _message = ok
          ? '已取：${station.isEmpty ? '待取包裹' : station}${code.isEmpty ? '' : ' · $code'}'
          : '核销失败，请稍后重试';
    });
  }

  Future<void> _openFullscreen(String key) async {
    final controller = _controllers[key];
    if (controller == null) return;
    // 先把同屏 WebViewWidget 从树上摘掉，确保同一个 WebViewController
    // 同一时刻只挂在一个原生平台视图上；收起后再重新挂回同屏卡片。
    setState(() => _fullscreenKey = key);
    _syncBrightness();
    await WidgetsBinding.instance.endOfFrame;
    if (!mounted) return;
    final isPdd = key == ParcelIdentityWebPolicy.providerPdd;
    final title = isPdd ? '多多驿站' : '淘宝 / 菜鸟驿站';
    await showDialog<void>(
      context: context,
      barrierDismissible: false,
      builder: (ctx) => Dialog(
        backgroundColor: Colors.white,
        insetPadding: EdgeInsets.zero,
        child: SafeArea(
          child: Column(
            children: [
              Container(
                padding: const EdgeInsets.fromLTRB(16, 8, 8, 8),
                decoration: const BoxDecoration(
                  color: Colors.white,
                  border: Border(
                    bottom: BorderSide(color: Color(0xFFE5E7EB)),
                  ),
                ),
                child: Row(
                  children: [
                    Expanded(
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          Text(
                            '$title · 全屏登录',
                            style: const TextStyle(
                              fontSize: 15,
                              fontWeight: FontWeight.w700,
                              color: Color(0xFF111827),
                            ),
                          ),
                          const Text(
                            '完成验证码 / 滑块 / 登录后点「收起」返回双码同屏',
                            style: TextStyle(
                              fontSize: 11.5,
                              color: Color(0xFF6B7280),
                            ),
                          ),
                        ],
                      ),
                    ),
                    TextButton(
                      onPressed: () => Navigator.of(ctx).pop(),
                      child: const Text('收起'),
                    ),
                  ],
                ),
              ),
              Expanded(
                child: ColoredBox(
                  color: Colors.white,
                  child: WebViewWidget(controller: controller),
                ),
              ),
            ],
          ),
        ),
      ),
    );
    if (mounted) {
      setState(() => _fullscreenKey = null);
      _syncBrightness();
    }
  }

  @override
  Widget build(BuildContext context) {
    final providers = _providers.entries.toList();
    final pddMode = app.parcelPreferences.pddOpenMode;
    return CampusBackdrop(
      weatherCode: app.weather?.now?.weatherCode,
      child: Scaffold(
        backgroundColor: Colors.transparent,
        appBar: AppBar(
          backgroundColor: Colors.transparent,
          elevation: 0,
          scrolledUnderElevation: 0,
          title: const Text('亮码取件'),
        ),
        body: ListView(
          padding: const EdgeInsets.fromLTRB(16, 4, 16, 32),
          children: [
            Text(
              _shouldBoostBrightness
                  ? '网页亮码中 · 已自动提亮并保持常亮'
                  : '一键直达官方身份码页 · 零风控免翻找',
              style: TextStyle(
                fontSize: 12,
                color: GlassColors.muted(context),
              ),
            ),
            if (_message != null) ...[
              const SizedBox(height: 8),
              // 反馈条叠在云层天空背景上，需高对比度胶囊托底（深色 0xCC121B2A /
              // 浅色 0xE6FFFFFF + 1dp 描边），避免浅色文字被云层吞掉。
              Builder(
                builder: (pillContext) {
                  final isDark = GlassColors.isDark(pillContext);
                  return Container(
                    width: double.infinity,
                    padding: const EdgeInsets.only(
                      left: 14,
                      right: 4,
                      top: 2,
                      bottom: 2,
                    ),
                    decoration: BoxDecoration(
                      color: isDark
                          ? const Color(0xCC121B2A)
                          : const Color(0xE6FFFFFF),
                      borderRadius: BorderRadius.circular(50),
                      border: Border.all(
                        width: 1,
                        color: isDark
                            ? Colors.white.withValues(alpha: 0.18)
                            : const Color(0xFF0F172A).withValues(alpha: 0.12),
                      ),
                    ),
                    child: Row(
                      children: [
                        Expanded(
                          child: Text(
                            _message!,
                            style: TextStyle(
                              fontSize: 12,
                              color: isDark
                                  ? const Color(0xFFF8FAFC)
                                  : const Color(0xFF0F172A),
                            ),
                          ),
                        ),
                        TextButton(
                          onPressed: () => setState(() => _message = null),
                          child: Text(
                            '知道了',
                            style: TextStyle(
                              fontSize: 12,
                              fontWeight: FontWeight.w600,
                              color: Theme.of(pillContext).colorScheme.primary,
                            ),
                          ),
                        ),
                      ],
                    ),
                  );
                },
              ),
            ],
            ListenableBuilder(
              listenable: app,
              builder: (context, _) {
                final pending = app.parcelRepository.pendingPickup;
                if (pending.isEmpty) return const SizedBox.shrink();
                return Padding(
                  padding: const EdgeInsets.only(top: 10),
                  child: _buildPendingShelf(context, pending),
                );
              },
            ),
            const SizedBox(height: 10),
            if (providers.isEmpty)
              GlassCard(
                child: Text(
                  '未加载到身份码入口规则，请检查内置 parcel_rules.json。',
                  style: TextStyle(color: GlassColors.danger),
                ),
              )
            else
              for (final entry in providers) ...[
                _buildProviderCard(
                  context,
                  key: entry.key,
                  provider: entry.value,
                  pddMode: pddMode,
                ),
                const SizedBox(height: 14),
              ],
          ],
        ),
      ),
    );
  }

  Widget _buildProviderCard(
    BuildContext context, {
    required String key,
    required ParcelProviderRule provider,
    required PddOpenMode pddMode,
  }) {
    final isPdd = key == ParcelIdentityWebPolicy.providerPdd;
    final accent = isPdd ? const Color(0xFFE02E24) : const Color(0xFFFF6A00);
    final title = isPdd ? '多多驿站' : '淘宝 / 菜鸟驿站';
    final subtitle = isPdd ? '拼多多身份码' : '菜鸟身份码 · 淘宝扫码取件';
    final controller = _controllers[key];
    final webMode = isPdd
        ? pddMode == PddOpenMode.webview
        : app.parcelPreferences.taobaoWebMode;
    final targets = ParcelIdentityWebPolicy.launchTargets(key, provider);
    return GlassCard(
      padding: const EdgeInsets.all(14),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            children: [
              IconBadge(
                icon: Icons.local_shipping_rounded,
                color: isPdd ? const Color(0xFF0D9488) : accent,
                size: 34,
              ),
              const SizedBox(width: 10),
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text(
                      title,
                      style: TextStyle(
                        fontSize: 15,
                        fontWeight: FontWeight.w700,
                        color: GlassColors.ink(context),
                      ),
                    ),
                    Text(
                      subtitle,
                      style: TextStyle(
                        fontSize: 11.5,
                        color: GlassColors.muted(context),
                      ),
                    ),
                  ],
                ),
              ),
            ],
          ),
          const SizedBox(height: 8),
          Wrap(
            spacing: 6,
            runSpacing: 6,
            children: [
              ChoiceChip(
                label: Text(isPdd ? '一键直达' : '极速直达'),
                selected: !webMode,
                onSelected: (_) {
                  if (isPdd) {
                    _changePddMode(PddOpenMode.scheme);
                  } else {
                    _changeTaobaoWebMode(false);
                  }
                },
              ),
              ChoiceChip(
                label: const Text('网页版（实验性）'),
                selected: webMode,
                onSelected: (_) {
                  if (isPdd) {
                    _changePddMode(PddOpenMode.webview);
                  } else {
                    _changeTaobaoWebMode(true);
                  }
                },
              ),
            ],
          ),
          if (webMode) ...[
            const SizedBox(height: 4),
            Wrap(
              spacing: 4,
              runSpacing: 4,
              alignment: WrapAlignment.end,
              children: [
                TextButton(
                  onPressed: () => _reload(key),
                  child: const Text('刷新'),
                ),
                TextButton(
                  onPressed:
                      controller == null ? null : () => _openFullscreen(key),
                  child: const Text('全屏'),
                ),
                TextButton(
                  onPressed: () => _openOfficial(provider),
                  child: const Text('去官方 App'),
                ),
                TextButton(
                  onPressed: () => _clearPageSession(key),
                  child: const Text('清页内会话'),
                ),
              ],
            ),
            const SizedBox(height: 6),
            // 内部扫码区强制纯白底色，避免外层毛玻璃影响出库仪识别。
            ClipRRect(
              borderRadius: BorderRadius.circular(18),
              child: Container(
                color: Colors.white,
                child: SizedBox(
                  height: 430,
                  width: double.infinity,
                  child: controller == null
                      ? const Center(child: Text('正在加载网页版…'))
                      : _fullscreenKey == key
                          ? const Center(
                              child: Text('已展开到全屏，请在全屏窗口完成验证'),
                            )
                          : WebViewWidget(controller: controller),
                ),
              ),
            ),
            if (isPdd) ...[
              const SizedBox(height: 2),
              Row(
                children: [
                  TextButton(
                    onPressed: () => _openPddWebLogin(key),
                    child: const Text('去拼多多网页登录'),
                  ),
                  Expanded(
                    child: Text(
                      '登录后点「刷新」回到身份码页',
                      style: TextStyle(
                        fontSize: 11,
                        color: GlassColors.muted(context),
                      ),
                    ),
                  ),
                ],
              ),
            ],
            const SizedBox(height: 4),
            Row(
              children: [
                TextButton(
                  onPressed: () async {
                    final ctrl = _controllers[key];
                    if (ctrl == null) return;
                    await _syncPageText(key, ctrl, silent: false);
                  },
                  child: const Text('同步本页待取件'),
                ),
                Expanded(
                  child: Text(
                    '只读提取页面文本，自动匹配单号并回填取件码',
                    style: TextStyle(
                      fontSize: 11,
                      color: GlassColors.muted(context),
                    ),
                  ),
                ),
              ],
            ),
          ] else ...[
            const SizedBox(height: 8),
            _buildSchemePanel(
              context,
              key: key,
              targets: targets,
            ),
          ],
        ],
      ),
    );
  }

  Widget _buildSchemePanel(
    BuildContext context, {
    required String key,
    required List<ParcelLaunchTarget> targets,
  }) {
    final isPdd = key == ParcelIdentityWebPolicy.providerPdd;
    final accent = isPdd ? const Color(0xFFE02E24) : const Color(0xFFFF6A00);
    ParcelLaunchTarget? firstInstalled;
    for (final target in targets) {
      if (_installedTargets['$key:${target.key}'] == true) {
        firstInstalled = target;
        break;
      }
    }
    final highlightedKey = firstInstalled?.key;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Row(
          children: [
            IconBadge(
              icon: Icons.local_shipping_rounded,
              color: accent,
              size: 28,
            ),
            const SizedBox(width: 8),
            Expanded(
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text(
                    '官方 App 极速直达',
                    style: TextStyle(
                      fontSize: 13.5,
                      fontWeight: FontWeight.w700,
                      color: GlassColors.ink(context),
                    ),
                  ),
                  Text(
                    isPdd
                        ? '一键直达多多身份码 · 四重兜底（身份码 → 首页 → 提示未安装）'
                        : '零风控 · 1 秒直达身份码页，优先高亮本机已安装入口',
                    style: TextStyle(
                      fontSize: 11,
                      color: GlassColors.muted(context),
                    ),
                  ),
                ],
              ),
            ),
          ],
        ),
        const SizedBox(height: 8),
        if (targets.isEmpty)
          Text(
            '未配置官方 App 直达入口，请切到网页版（实验性）或更新规则文件。',
            style: TextStyle(color: GlassColors.danger),
          )
        else
          for (final target in targets)
            Padding(
              padding: const EdgeInsets.only(bottom: 8),
              child: SizedBox(
                width: double.infinity,
                child: _buildSchemeTargetButton(
                  context,
                  providerKey: key,
                  target: target,
                  highlightedKey: highlightedKey,
                ),
              ),
            ),
      ],
    );
  }

  Widget _buildSchemeTargetButton(
    BuildContext context, {
    required String providerKey,
    required ParcelLaunchTarget target,
    required String? highlightedKey,
  }) {
    final isPdd = providerKey == ParcelIdentityWebPolicy.providerPdd;
    final accent = isPdd ? const Color(0xFFE02E24) : const Color(0xFFFF6A00);
    final installedState = _installedTargets['$providerKey:${target.key}'];
    final isInstalled = installedState == true;
    final highlighted = isInstalled && target.key == highlightedKey;
    final foreground = highlighted ? Colors.white : GlassColors.ink(context);
    final content = Row(
      children: [
        Expanded(
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Text(
                target.title,
                style: TextStyle(
                  fontSize: 13.5,
                  fontWeight: FontWeight.w700,
                  color: foreground,
                ),
              ),
              Text(
                target.subtitle,
                style: TextStyle(
                  fontSize: 11,
                  color: foreground.withValues(alpha: 0.78),
                ),
              ),
            ],
          ),
        ),
        const SizedBox(width: 8),
        Text(
          installedState == null
              ? '检测中'
              : (isInstalled ? '已安装' : '未安装'),
          style: TextStyle(
            fontSize: 11,
            fontWeight: FontWeight.w700,
            color: foreground.withValues(alpha: isInstalled ? 1 : 0.65),
          ),
        ),
      ],
    );
    final shape = RoundedRectangleBorder(
      borderRadius: BorderRadius.circular(14),
    );
    const padding = EdgeInsets.symmetric(horizontal: 14, vertical: 10);
    if (highlighted) {
      return FilledButton(
        onPressed: () => _launchTarget(target),
        style: FilledButton.styleFrom(
          backgroundColor: accent,
          foregroundColor: Colors.white,
          padding: padding,
          shape: shape,
        ),
        child: content,
      );
    }
    return OutlinedButton(
      onPressed: () => _launchTarget(target),
      style: OutlinedButton.styleFrom(
        foregroundColor: GlassColors.ink(context),
        padding: padding,
        shape: shape,
      ),
      child: content,
    );
  }

  /// 顶部「待取货架速览条」：本地存在 READY_FOR_PICKUP 待取包裹时展示。
  Widget _buildPendingShelf(
    BuildContext context,
    List<ParcelRecord> pending,
  ) {
    final sorted = [...pending]..sort((a, b) {
        final byArrived = (b.arrivedAt ?? 0).compareTo(a.arrivedAt ?? 0);
        if (byArrived != 0) return byArrived;
        return b.updatedAt.compareTo(a.updatedAt);
      });
    return GlassCard(
      padding: const EdgeInsets.all(12),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            children: [
              const IconBadge(
                icon: Icons.local_shipping_rounded,
                color: Color(0xFF0F766E),
                size: 28,
              ),
              const SizedBox(width: 8),
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text(
                      '待取货架速览',
                      style: TextStyle(
                        fontSize: 13.5,
                        fontWeight: FontWeight.w700,
                        color: GlassColors.ink(context),
                      ),
                    ),
                    Text(
                      '到驿站先看货架号拿包裹，再一键直达 App 身份码',
                      style: TextStyle(
                        fontSize: 11,
                        color: GlassColors.muted(context),
                      ),
                    ),
                  ],
                ),
              ),
              Text(
                '${pending.length} 件',
                style: const TextStyle(
                  fontSize: 11,
                  fontWeight: FontWeight.w700,
                  color: Color(0xFF10B981),
                ),
              ),
            ],
          ),
          const SizedBox(height: 8),
          SizedBox(
            height: 96,
            child: ListView.separated(
              scrollDirection: Axis.horizontal,
              itemCount: sorted.length,
              separatorBuilder: (_, __) => const SizedBox(width: 8),
              itemBuilder: (context, index) =>
                  _buildPendingShelfItem(context, sorted[index]),
            ),
          ),
        ],
      ),
    );
  }

  Widget _buildPendingShelfItem(BuildContext context, ParcelRecord record) {
    final station = record.stationName?.trim() ?? '';
    final code = record.pickupCode?.trim() ?? '';
    return SizedBox(
      width: 152,
      child: Material(
        color: const Color(0xFF10B981).withValues(alpha: 0.10),
        shape: RoundedRectangleBorder(
          borderRadius: BorderRadius.circular(14),
          side: BorderSide(
            color: const Color(0xFF10B981).withValues(alpha: 0.22),
          ),
        ),
        clipBehavior: Clip.antiAlias,
        child: InkWell(
          onTap: () => _markPickedUp(record),
          child: Padding(
            padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 8),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              mainAxisAlignment: MainAxisAlignment.center,
              children: [
                Row(
                  children: [
                    Expanded(
                      child: Text(
                        station.isEmpty ? '驿站待识别' : station,
                        maxLines: 1,
                        overflow: TextOverflow.ellipsis,
                        style: TextStyle(
                          fontSize: 11,
                          color: GlassColors.muted(context),
                        ),
                      ),
                    ),
                    const Icon(
                      Icons.check_circle_rounded,
                      size: 15,
                      color: Color(0xFF10B981),
                    ),
                  ],
                ),
                const SizedBox(height: 2),
                Text(
                  code.isEmpty ? '取件码待补' : code,
                  maxLines: 1,
                  overflow: TextOverflow.ellipsis,
                  style: const TextStyle(
                    fontSize: 22,
                    fontWeight: FontWeight.w800,
                    color: Color(0xFF047857),
                  ),
                ),
                Text(
                  '点击勾选已取',
                  style: TextStyle(
                    fontSize: 10.5,
                    color: GlassColors.muted(context),
                  ),
                ),
              ],
            ),
          ),
        ),
      ),
    );
  }
}
