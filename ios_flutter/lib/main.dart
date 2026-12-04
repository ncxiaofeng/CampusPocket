import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import 'app_state.dart';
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
  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
  }

  @override
  void dispose() {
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
    return MaterialApp(
      title: '冻小梨',
      debugShowCheckedModeBanner: false,
      themeMode: ThemeMode.system,
      theme: buildCampusTheme(Brightness.light),
      darkTheme: buildCampusTheme(Brightness.dark),
      home: ShellScreen(appState: widget.appState),
    );
  }
}
