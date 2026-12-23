import 'package:flutter/material.dart';
import 'package:url_launcher/url_launcher.dart';

import '../../app_state.dart';
import '../../core/campus_endpoints.dart';
import '../../data/models.dart';
import '../../network/campus_network_status.dart';
import '../theme/glass_theme.dart';
import '../widgets/markdown_content.dart';
import '../widgets/zhihuishu_floating_overlay.dart';
import 'about_screen.dart';
import 'ai_settings_screen.dart';
import 'auto_login_screen.dart';
import 'campus_card_screen.dart';
import 'campus_web_page_screen.dart';
import 'chaoxing_screen.dart';
import 'classrooms_screen.dart';
import 'electricity_screen.dart';
import 'exams_screen.dart';
import 'grades_screen.dart';
import 'huilife_screen.dart';
import 'library_screen.dart';
import 'login_webview_screen.dart';
import 'more_screen.dart';
import 'notices_screen.dart';
import 'parcel_screen.dart';
import 'runtime_config_screen.dart';
import 'schedule_screen.dart';
import 'today_screen.dart';
import 'ujing_screen.dart';
import 'zhihuishu_screen.dart';

/// 主框架：4 Tab 悬浮液态玻璃底栏 + 中央加号快捷面板 + 前台恢复自动重探校园网。
class ShellScreen extends StatefulWidget {
  final CampusAppState appState;

  const ShellScreen({super.key, required this.appState});

  @override
  State<ShellScreen> createState() => _ShellScreenState();
}

class _ShellScreenState extends State<ShellScreen> with WidgetsBindingObserver {
  int _tabIndex = 0;
  AppUpdateInfo? _autoUpdateInfo;

  static const _tabs = [
    NavTabItem('首页', Icons.home_outlined, Icons.home_rounded),
    NavTabItem(
      '课表',
      Icons.calendar_month_outlined,
      Icons.calendar_month_rounded,
    ),
    NavTabItem('校园卡', Icons.credit_card_outlined, Icons.credit_card_rounded),
    NavTabItem('更多', Icons.menu_rounded, Icons.menu_open_rounded),
  ];

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    _checkUpdateOnStart();
  }

  Future<void> _checkUpdateOnStart() async {
    try {
      final info = await widget.appState.updateChecker.check(
        CampusAppState.appVersion,
      );
      if (info != null && mounted) {
        setState(() => _autoUpdateInfo = info);
      }
    } catch (_) {
      // 冷启动更新检查失败静默忽略，用户可在「关于」页手动重试。
    }
  }

  void _openExternal(String url) {
    final uri = Uri.tryParse(url);
    if (uri == null) return;
    launchUrl(uri, mode: LaunchMode.externalApplication);
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    super.dispose();
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    if (state == AppLifecycleState.resumed) {
      // 用户在系统弹窗点击允许“本地网络”或切 Wi-Fi 回到前台时自动重探校园网。
      widget.appState.refreshNetwork();
    }
  }

  void _push(Widget page) {
    Navigator.of(context).push(MaterialPageRoute(builder: (_) => page));
  }

  Future<void> _openLogin(LoginTarget target) async {
    final ok = await Navigator.of(context).push<bool>(
      MaterialPageRoute(
        builder: (_) =>
            LoginWebViewScreen(appState: widget.appState, target: target),
      ),
    );
    if (ok == true && mounted) {
      await widget.appState.refreshSessionFlags();
      if (target.systemId == CampusEndpoints.systemCas) {
        // 零信任门户登录完成后立即预热校外教务代理会话。
        await widget.appState.primeJwProxyIfPossible();
      }
      if (target.systemId == CampusEndpoints.systemCasMaster ||
          target.systemId == CampusEndpoints.systemJw) {
        _syncJw();
      }
    }
  }

  void _openSmartLogin() {
    if (widget.appState.netState == CampusNetworkState.onCampus) {
      _openLogin(CampusEndpoints.jwLogin);
    } else {
      _openLogin(CampusEndpoints.casLogin);
    }
  }

  void _openPortal() {
    _push(
      CampusWebPageScreen(
        appState: widget.appState,
        title: '零信任 WebVPN 门户',
        url: CampusEndpoints.atrustPortalUrl,
        desktopUserAgent: true,
        allowUserAgentSwitch: true,
        saveProxySession: true,
        helperText: '校外使用：登录后点击「新教务管理系统」进入任意页面一次，即可自动捕获代理会话并回 App 原生同步课表成绩。',
      ),
    );
  }

  void _openCardOfficialPage() {
    _push(
      CampusWebPageScreen(
        appState: widget.appState,
        title: '校园卡官方页',
        url: CampusEndpoints.ehallCardUrl,
        saveSessionHost: 'ehall.ecut.edu.cn',
        saveSessionSystemId: CampusEndpoints.systemCard,
        helperText: '登录后返回校园卡页会自动同步余额与本月流水。',
      ),
    );
  }

  void _openEhall() {
    _push(
      CampusWebPageScreen(
        appState: widget.appState,
        title: '网上办事大厅',
        url: CampusEndpoints.ehallUrl,
        desktopUserAgent: true,
        allowUserAgentSwitch: true,
        saveSessionHost: 'ehall.ecut.edu.cn',
        saveSessionSystemId: CampusEndpoints.systemCard,
      ),
    );
  }

  Future<void> _syncJw() async {
    final msg = await widget.appState.syncJwAll();
    if (!mounted) return;
    ScaffoldMessenger.of(context).showSnackBar(
      SnackBar(content: Text(msg), behavior: SnackBarBehavior.floating),
    );
  }

  void _restoreZhihuishuFullScreen() {
    final app = widget.appState;
    final url = app.zhihuishuFloatingUrl;
    if (url == null || url.isEmpty) return;
    final title = app.zhihuishuFloatingTitle;
    app.stopZhihuishuFloating();
    _push(ZhihuishuWebScreen(appState: app, url: url, title: title));
  }

  void _showQuickActions() {
    showModalBottomSheet<void>(
      context: context,
      backgroundColor: Colors.transparent,
      builder: (ctx) {
        final actions = [
          ('立即同步', Icons.sync_rounded, GlassColors.primary, _syncJw),
          (
            '宿舍电费',
            Icons.bolt_rounded,
            const Color(0xFFF59E0B),
            () => _push(ElectricityScreen(appState: widget.appState)),
          ),
          (
            'U净洗衣',
            Icons.local_laundry_service_rounded,
            const Color(0xFFEC4899),
            () => _push(UjingScreen(appState: widget.appState)),
          ),
          (
            '慧生活798',
            Icons.water_drop_outlined,
            const Color(0xFF0EA5E9),
            () => _push(HuiLifeScreen(appState: widget.appState)),
          ),
          (
            '学习通',
            Icons.assignment_outlined,
            const Color(0xFF6366F1),
            () => _push(ChaoxingScreen(appState: widget.appState)),
          ),
          (
            '智慧树',
            Icons.school_outlined,
            const Color(0xFF0D9488),
            () => _push(ZhihuishuScreen(appState: widget.appState)),
          ),
          (
            '快递取件',
            Icons.local_shipping_rounded,
            const Color(0xFF10B981),
            () => _push(ParcelScreen(appState: widget.appState)),
          ),
          (
            '空闲教室',
            Icons.meeting_room_outlined,
            const Color(0xFF3B82F6),
            () => _push(ClassroomsScreen(appState: widget.appState)),
          ),
        ];

        return SafeArea(
          child: Padding(
            padding: const EdgeInsets.fromLTRB(16, 0, 16, 16),
            child: GlassCard(
              radius: 30,
              padding: const EdgeInsets.fromLTRB(20, 14, 20, 22),
              child: Column(
                mainAxisSize: MainAxisSize.min,
                children: [
                  Container(
                    width: 38,
                    height: 4,
                    decoration: BoxDecoration(
                      color: GlassColors.muted(context).withValues(alpha: 0.35),
                      borderRadius: BorderRadius.circular(2),
                    ),
                  ),
                  const SizedBox(height: 14),
                  Row(
                    children: [
                      Expanded(
                        child: Text(
                          '快捷操作',
                          style: TextStyle(
                            fontSize: 18,
                            fontWeight: FontWeight.w800,
                            color: GlassColors.ink(context),
                          ),
                        ),
                      ),
                      IconButton(
                        onPressed: () => Navigator.of(ctx).pop(),
                        icon: const Icon(Icons.close_rounded),
                      ),
                    ],
                  ),
                  const SizedBox(height: 10),
                  GridView.count(
                    crossAxisCount: 3,
                    shrinkWrap: true,
                    physics: const NeverScrollableScrollPhysics(),
                    mainAxisSpacing: 10,
                    crossAxisSpacing: 10,
                    childAspectRatio: 1.12,
                    children: [
                      for (final a in actions)
                        InkWell(
                          onTap: () {
                            Navigator.of(ctx).pop();
                            a.$4();
                          },
                          borderRadius: BorderRadius.circular(18),
                          child: Container(
                            decoration: BoxDecoration(
                              color: a.$3.withValues(alpha: 0.10),
                              borderRadius: BorderRadius.circular(18),
                            ),
                            child: Column(
                              mainAxisAlignment: MainAxisAlignment.center,
                              children: [
                                IconBadge(icon: a.$2, color: a.$3, size: 38),
                                const SizedBox(height: 6),
                                Text(
                                  a.$1,
                                  style: TextStyle(
                                    fontSize: 12,
                                    fontWeight: FontWeight.w600,
                                    color: GlassColors.ink(context),
                                  ),
                                ),
                              ],
                            ),
                          ),
                        ),
                    ],
                  ),
                ],
              ),
            ),
          ),
        );
      },
    );
  }

  @override
  Widget build(BuildContext context) {
    return ListenableBuilder(
      listenable: widget.appState,
      builder: (context, _) {
        final pages = [
          TodayScreen(
            appState: widget.appState,
            onOpenLogin: _openSmartLogin,
            onOpenPortal: _openPortal,
            onOpenSchedule: () => setState(() => _tabIndex = 1),
            onOpenCard: () => setState(() => _tabIndex = 2),
            onOpenGrades: () =>
                _push(GradesScreen(appState: widget.appState, onSync: _syncJw)),
            onOpenExams: () =>
                _push(ExamsScreen(appState: widget.appState, onSync: _syncJw)),
            onOpenClassrooms: () =>
                _push(ClassroomsScreen(appState: widget.appState)),
            onOpenNotices: () =>
                _push(NoticesScreen(appState: widget.appState)),
            onOpenLibrary: () =>
                _push(LibraryScreen(appState: widget.appState)),
            onOpenElectricity: () =>
                _push(ElectricityScreen(appState: widget.appState)),
            onOpenUjing: () => _push(UjingScreen(appState: widget.appState)),
            onOpenHuiLife: () =>
                _push(HuiLifeScreen(appState: widget.appState)),
            onOpenChaoxing: () =>
                _push(ChaoxingScreen(appState: widget.appState)),
            onOpenZhihuishu: () =>
                _push(ZhihuishuScreen(appState: widget.appState)),
            onSync: _syncJw,
            onOpenParcel: () =>
                _push(ParcelScreen(appState: widget.appState)),
            onOpenAiSettings: () =>
                _push(AiSettingsScreen(appState: widget.appState)),
          ),
          ScheduleScreen(appState: widget.appState, onSync: _syncJw),
          CampusCardScreen(
            appState: widget.appState,
            onOpenOfficialPage: _openCardOfficialPage,
          ),
          MoreScreen(
            appState: widget.appState,
            onOpenCasLogin: () => _openLogin(CampusEndpoints.casLogin),
            onOpenJwLogin: () => _openLogin(CampusEndpoints.jwLogin),
            onOpenVpnLogin: () => _openLogin(CampusEndpoints.atrustLogin),
            onOpenPortal: _openPortal,
            onOpenEhall: _openEhall,
            onOpenGrades: () =>
                _push(GradesScreen(appState: widget.appState, onSync: _syncJw)),
            onOpenExams: () =>
                _push(ExamsScreen(appState: widget.appState, onSync: _syncJw)),
            onOpenClassrooms: () =>
                _push(ClassroomsScreen(appState: widget.appState)),
            onOpenNotices: () =>
                _push(NoticesScreen(appState: widget.appState)),
            onOpenLibrary: () =>
                _push(LibraryScreen(appState: widget.appState)),
            onOpenElectricity: () =>
                _push(ElectricityScreen(appState: widget.appState)),
            onOpenUjing: () => _push(UjingScreen(appState: widget.appState)),
            onOpenHuiLife: () =>
                _push(HuiLifeScreen(appState: widget.appState)),
            onOpenChaoxing: () =>
                _push(ChaoxingScreen(appState: widget.appState)),
            onOpenZhihuishu: () =>
                _push(ZhihuishuScreen(appState: widget.appState)),
            onOpenAutoLogin: () =>
                _push(AutoLoginScreen(appState: widget.appState)),
            onOpenRuntimeConfig: () =>
                _push(RuntimeConfigScreen(appState: widget.appState)),
            onOpenAbout: () => _push(AboutScreen(appState: widget.appState)),
            onSync: _syncJw,
            onOpenParcel: () =>
                _push(ParcelScreen(appState: widget.appState)),
            onOpenAiSettings: () =>
                _push(AiSettingsScreen(appState: widget.appState)),
            onOpenCampusCard: () => setState(() => _tabIndex = 2),
          ),
        ];

        final info = _autoUpdateInfo;
        return Stack(
          children: [
            CampusBackdrop(
              weatherCode: widget.appState.weather?.now?.weatherCode,
              child: Scaffold(
                extendBody: true,
                backgroundColor: Colors.transparent,
                body: Stack(
                  children: [
                    Positioned.fill(
                      child: SafeArea(
                        top: _tabIndex != 0,
                        bottom: false,
                        child: IndexedStack(index: _tabIndex, children: pages),
                      ),
                    ),
                    // 应用内悬浮挂课：跨 Tab 存活，可拖拽贴边 / 展开小窗 / 切回全屏。
                    if (widget.appState.zhihuishuFloatingActive &&
                        widget.appState.zhihuishuFloatingUrl != null)
                      ZhihuishuFloatingOverlay(
                        appState: widget.appState,
                        onRestoreFullScreen: _restoreZhihuishuFullScreen,
                      ),
                  ],
                ),
                bottomNavigationBar: LiquidGlassBottomBar(
                  items: _tabs,
                  currentIndex: _tabIndex,
                  onTabSelected: (idx) => setState(() => _tabIndex = idx),
                  onAddPressed: _showQuickActions,
                ),
              ),
            ),
            // 冷启动自动更新弹窗：Markdown 渲染 releaseNotes。
            if (info != null)
              AlertDialog(
                title: Text('发现新版本 v${info.version}'),
                content: SizedBox(
                  width: double.maxFinite,
                  height: 340,
                  child: SingleChildScrollView(
                    child: MarkdownContent(
                      markdown: info.releaseNotes.isEmpty
                          ? '本次更新没有附带说明。'
                          : info.releaseNotes,
                      onOpenUrl: _openExternal,
                    ),
                  ),
                ),
                actions: [
                  TextButton(
                    onPressed: () => setState(() => _autoUpdateInfo = null),
                    child: const Text('稍后'),
                  ),
                  FilledButton(
                    onPressed: () {
                      _openExternal(info.ipaDownloadUrl ?? info.releasePageUrl);
                      setState(() => _autoUpdateInfo = null);
                    },
                    child: const Text('前往下载 IPA'),
                  ),
                ],
              ),
          ],
        );
      },
    );
  }
}
