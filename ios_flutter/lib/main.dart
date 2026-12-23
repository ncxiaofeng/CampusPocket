import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import 'app_state.dart';
import 'core/calendar_insight.dart';
import 'data/platform_bridges.dart';
import 'ui/screens/parcel_identity_code_screen.dart';
import 'ui/screens/parcel_screen.dart';
import 'ui/screens/shell_screen.dart';
import 'ui/theme/glass_theme.dart';

Future<void> main() async {
  WidgetsFlutterBinding.ensureInitialized();
  await SystemChrome.setEnabledSystemUIMode(SystemUiMode.edgeToEdge);

  final appState = CampusAppState();
  await appState.init();

  runApp(CampusPocketIosApp(appState: appState));
}

class CampusPocketIosApp extends StatefulWidget {
  final CampusAppState appState;

  const CampusPocketIosApp({super.key, required this.appState});

  @override
  State<CampusPocketIosApp> createState() => _CampusPocketIosAppState();
}

class _CampusPocketIosAppState extends State<CampusPocketIosApp>
    with WidgetsBindingObserver {
  final GlobalKey<NavigatorState> _navigatorKey = GlobalKey<NavigatorState>();
  StreamSubscription<ParcelOpenRequest>? _parcelLinkSubscription;

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    // 快递深链：iOS 快捷指令 / 系统分享可通过 campuspocket://parcel/... 直接入库。
    ParcelLinkBridge.setHandler(widget.appState.handleParcelLink);
    _parcelLinkSubscription =
        widget.appState.parcelOpenRequests.listen(_onParcelOpenRequest);
    WidgetsBinding.instance.addPostFrameCallback((_) async {
      final initial = await ParcelLinkBridge.getInitialLink();
      if (initial != null && mounted) {
        await widget.appState.handleParcelLink(initial);
      }
    });
  }

  void _onParcelOpenRequest(ParcelOpenRequest request) {
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (!mounted) return;
      final navigator = _navigatorKey.currentState;
      if (navigator == null) return;
      if (request.target == ParcelOpenTarget.codes) {
        navigator.push(
          MaterialPageRoute<void>(
            builder: (_) => ParcelIdentityCodeScreen(
              appState: widget.appState,
              focusProvider: request.provider,
            ),
          ),
        );
      } else {
        navigator.push(
          MaterialPageRoute<void>(
            builder: (_) => ParcelScreen(appState: widget.appState),
          ),
        );
      }
    });
  }

  @override
  void dispose() {
    _parcelLinkSubscription?.cancel();
    ParcelLinkBridge.setHandler(null);
    WidgetsBinding.instance.removeObserver(this);
    super.dispose();
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    switch (state) {
      case AppLifecycleState.resumed:
        // 后台待机久了 Dart Timer 可能被系统挂起，回到前台时重建监听并立即校准一次。
        widget.appState.resumeLiveActivityWatcher();
        break;
      case AppLifecycleState.paused:
      case AppLifecycleState.hidden:
      case AppLifecycleState.detached:
        // 进入后台立即停掉分钟级 Timer，避免后台继续触发 Activity.request()。
        widget.appState.pauseLiveActivityWatcher();
        break;
      case AppLifecycleState.inactive:
        // 仅短暂失焦（如下拉通知中心 / 来电横幅），保持监听不断档。
        break;
    }
  }

  @override
  Widget build(BuildContext context) {
    return AnimatedBuilder(
      animation: widget.appState,
      builder: (context, _) {
        final seasonalTheme = FestivalInsightEngine.seasonalTheme(
          DateTime.now(),
          enabled: widget.appState.seasonalThemeEnabled,
        );
        return MaterialApp(
          title: '冻小梨',
          debugShowCheckedModeBanner: false,
          navigatorKey: _navigatorKey,
          themeMode: ThemeMode.system,
          theme: buildCampusTheme(
            Brightness.light,
            seasonalTheme: seasonalTheme,
          ),
          darkTheme: buildCampusTheme(
            Brightness.dark,
            seasonalTheme: seasonalTheme,
          ),
          home: ShellScreen(appState: widget.appState),
        );
      },
    );
  }
}
