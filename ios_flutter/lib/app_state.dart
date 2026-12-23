import 'dart:async';
import 'dart:convert';
import 'dart:math';

import 'package:flutter/foundation.dart';
import 'package:shared_preferences/shared_preferences.dart';

import 'core/campus_endpoints.dart';
import 'core/class_times.dart';
import 'core/coordinate_converter.dart';
import 'core/exceptions.dart';
import 'core/schedule_adjustments.dart';
import 'core/schedule_exam_fusion.dart';
import 'core/schedule_text_parser.dart';
import 'core/semester_config.dart';
import 'data/ai/ai_config_store.dart';
import 'data/ai/ai_schedule_parser_client.dart';
import 'data/auth_repository.dart';
import 'data/claim_client.dart';
import 'data/claim_device_key.dart';
import 'data/models.dart';
import 'data/parcel/parcel_api_config.dart';
import 'data/parcel/parcel_deep_link.dart';
import 'data/parcel/parcel_models.dart';
import 'data/parcel/parcel_preferences.dart';
import 'data/parcel/parcel_repository.dart';
import 'data/parcel/parcel_web_track_extractor.dart';
import 'data/platform_bridges.dart';
import 'data/runtime_config.dart';
import 'data/secure_vault.dart';
import 'network/campus_card_client.dart';
import 'network/campus_cookie_jar.dart';
import 'network/campus_http_client.dart';
import 'network/campus_network_status.dart';
import 'network/cas_auto_login.dart';
import 'network/cas_sso_manager.dart';
import 'network/chaoxing_client.dart';
import 'network/electricity_client.dart';
import 'network/huilife_client.dart';
import 'network/jw_adapter.dart';
import 'network/library_seat_client.dart';
import 'network/ujing_client.dart';
import 'network/update_checker.dart';
import 'network/weather_client.dart';

/// 全局应用状态容器：统一管理加密登录态、运行期配置、本地缓存与全量校园业务。
class CampusAppState extends ChangeNotifier {
  CampusAppState({SecureVault? vault})
    : _vault = vault ?? KeychainSecureVault() {
    // 初始化前先用内存兜底，保证 widget 渲染烟雾测试 / 冷启动首帧也能安全读取快递状态。
    parcelPreferences = ParcelPreferences();
    parcelRepository = ParcelRepository(preferences: parcelPreferences);
    authRepository = AuthRepository(_vault);
    runtimeConfigStore = RuntimeConfigStore(_vault);
    credentialVault = CredentialVault(_vault);
    cookieJar = CampusCookieJar(authRepository);
    httpClient = CampusHttpClient(cookieJar: cookieJar);
    networkStatus = CampusNetworkStatus(httpClient);
    ssoManager = CasSsoManager(authRepository, httpClient);
    casAutoLogin = CasAutoLogin(
      httpClient: httpClient,
      authRepository: authRepository,
    );
    remoteClaimClient = CpClaimV2Client(
      transport: CampusHttpClaimTransport(httpClient),
      deviceKeyStore: claimDeviceKeyStore,
      platform: 'ios',
    );
    jwAdapter = JwAdapter(
      httpClient: httpClient,
      ssoManager: ssoManager,
      baseUrlsProvider: _resolveJwBaseUrls,
      onDirectReachable: _markOnCampusFromDirectSuccess,
      sessionRecovery: tryAutoRecoverCas,
    );
    cardClient = CampusCardClient(
      httpClient: httpClient,
      ssoManager: ssoManager,
    );
    electricityClient = ElectricityClient(
      httpClient: httpClient,
      operatorPwdProvider: () => runtimeConfig.electricityOperatorPwd,
      ssoManager: ssoManager,
      clearSessionCookies: () =>
          authRepository.clearCookiesForHost('xgwx.ecut.edu.cn'),
      onSessionRecovery: tryAutoRecoverCas,
    );
    ujingClient = UjingClient(
      httpClient: httpClient,
      hmacKeyProvider: () => runtimeConfig.ujingHmacKey,
    );
    huiLifeClient = HuiLifeClient(
      httpClient: httpClient,
      appSignSaltProvider: () => runtimeConfig.huilifeAppSignSalt,
    );
    libraryClient = LibrarySeatClient(httpClient: httpClient);
    weatherClient = WeatherClient(httpClient);
    updateChecker = UpdateChecker(httpClient);
  }

  static const String appVersion = '0.8.0';
  static const int appBuildNumber = 29;

  static const String _kCoursesCache = 'cp_cache_courses_v1';
  static const String _kGradesCache = 'cp_cache_grades_v1';
  static const String _kExamsCache = 'cp_cache_exams_v1';
  static const String _kScheduleAdjustments = 'cp_schedule_adjustments_v1';
  static const String _kElectricityCache = 'cp_cache_electricity_v1';
  static const String _kWeatherPref = 'cp_pref_weather_loc_v1';
  static const String _kLastSyncTime = 'cp_last_sync_at_v1';
  static const String _kChaoxingUid = 'cp_chaoxing_unique_id_v1';
  static const String _kZhihuishuSnapshot = 'zhs_snapshot_v2';
  static const String _kZhihuishuAutoMute = 'zhs_auto_mute_v1';
  static const String _kZhihuishuPlaybackRate = 'zhs_playback_rate_v1';
  static const String _kZhihuishuAutoNext = 'zhs_auto_next_v1';
  static const String _kZhihuishuAutoQuiz = 'zhs_auto_quiz_v1';
  static const String _kHuiLifeScanned = 'cp_huilife_scanned_devices_v1';
  static const String _kHuiLifeUid = 'cp_huilife_uid_v1';
  static const String _kSeasonalThemeEnabled = 'cp_pref_seasonal_theme_enabled_v1';

  final SecureVault _vault;
  late final AuthRepository authRepository;
  late final RuntimeConfigStore runtimeConfigStore;
  late final CredentialVault credentialVault;
  late final CampusCookieJar cookieJar;
  late final CampusHttpClient httpClient;
  late final CampusNetworkStatus networkStatus;
  late final CasSsoManager ssoManager;
  late final CasAutoLogin casAutoLogin;

  /// `cp_claim` v2 官网安全领取：设备签名密钥（Keychain）→ 客户端 → 本次会话（仅内存）。
  late final ClaimDeviceKeyStore claimDeviceKeyStore = ClaimDeviceKeyStore(_vault);
  final ClaimSessionStore claimSessions = ClaimSessionStore();
  late final CpClaimV2Client remoteClaimClient;
  late final JwAdapter jwAdapter;
  late final CampusCardClient cardClient;
  late final ElectricityClient electricityClient;
  late final UjingClient ujingClient;
  late final HuiLifeClient huiLifeClient;
  late final LibrarySeatClient libraryClient;
  late final WeatherClient weatherClient;
  late final UpdateChecker updateChecker;
  ChaoxingClient? _chaoxingClient;

  ChaoxingClient get chaoxingClient {
    _chaoxingClient ??= ChaoxingClient(
      httpClient: httpClient,
      authRepository: authRepository,
      uniqueId: _chaoxingUniqueId,
    );
    return _chaoxingClient!;
  }

  SharedPreferences? _prefs;
  String _chaoxingUniqueId = 'cpios000001';

  // 快递取件聚合与可选免费 AI（BYOK）
  late ParcelPreferences parcelPreferences;
  late ParcelRepository parcelRepository;
  late ParcelApiConfigStore parcelApiConfigStore;
  late final AiConfigStore aiConfigStore;
  AiScheduleParserClient? _aiClient;
  bool aiReady = false;
  bool parcelApiReady = false;
  final StreamController<ParcelOpenRequest> _parcelOpenRequests =
      StreamController<ParcelOpenRequest>.broadcast();

  /// 来自 `campuspocket://parcel/...` 深链的导航请求（App 运行中）。
  Stream<ParcelOpenRequest> get parcelOpenRequests =>
      _parcelOpenRequests.stream;

  // 运行期配置与自动登录
  RuntimeConfig get runtimeConfig => runtimeConfigStore.current;
  bool autoLoginEnabled = false;
  String autoLoginUsername = '';

  /// 节日限定主题（圣诞 / 农历新年）用户开关，默认开启。
  /// 关闭后首页与二级页面立即恢复常规主题与常规天气背景。
  bool seasonalThemeEnabled = true;

  // 网络与会话状态
  CampusNetworkState netState = CampusNetworkState.unknown;
  bool hasCasMaster = false;
  bool hasJwSession = false;
  bool hasProxySession = false;
  bool hasVpnSession = false;
  bool hasUjingSession = false;
  bool hasChaoxingSession = false;
  bool hasZhihuishuSession = false;
  bool hasHuiLifeAccount = false;
  bool hasHuiLifeApp = false;
  bool sessionExpired = false;
  String? sessionExpiredMessage;
  int? lastSyncAt;

  // 教务数据
  List<JwCourse> courses = const [];
  List<JwGrade> grades = const [];
  List<JwExam> exams = const [];
  List<ScheduleDayAdjustment> scheduleAdjustments = const [];
  bool syncingJw = false;
  String? jwError;

  Map<String, ScheduleDayAdjustment> get scheduleAdjustmentsByDate => {
    for (final a in scheduleAdjustments) a.targetDate: a,
  };

  // 校园卡数据
  CampusCardOverview? cardOverview;
  CampusCardOverview? _serverCardOverview;
  List<CampusCardBill> cardBills = const [];
  int cardBillsTotal = 0;
  int _cardBillsPage = 1;
  bool loadingCard = false;
  String? cardError;

  // 电费数据
  ElectricitySnapshot? electricity;
  bool loadingElectricity = false;
  String? electricityError;

  // U净数据
  List<UjingStore> ujingStores = const [];
  List<UjingOrder> ujingRunning = const [];
  List<UjingOrder> ujingHistory = const [];
  (String storeId, String storeName)? ujingRecentStore;
  String ujingCampusPref = 'auto'; // auto | guanglan | qinglan | fuzhou
  String ujingLocationLabel = '当前位置';
  bool loadingUjing = false;
  String? ujingError;

  // 慧生活798 数据
  HuiLifeWallet? huiLifeWallet;
  List<HuiLifeDevice> huiLifeDevices = const [];
  List<HuiLifeBill> huiLifeBills = const [];
  final Map<String, HuiLifeDeviceStatus> huiLifeStatuses = {};
  final Set<String> huiLifeScannedIds = {};
  final Map<String, int> huiLifeLocalStartedAt = {};
  String huiLifeUid = '';
  bool loadingHuiLife = false;
  String? huiLifeError;

  // 学习通数据
  ChaoxingSnapshot? chaoxing;
  bool loadingChaoxing = false;
  String? chaoxingError;

  // 智慧树数据（只读 DOM 同步 + 挂课控制台）
  ZhihuishuSnapshot? zhihuishu;
  bool loadingZhihuishu = false;
  String? zhihuishuError;
  bool zhihuishuAutoMute = true;
  double zhihuishuPlaybackRate = 1.0;
  bool zhihuishuAutoNext = true;
  bool zhihuishuAutoQuiz = true;

  /// 应用内悬浮挂课：任意 Tab 存活的可拖拽胶囊 / 可展开小窗。
  String? zhihuishuFloatingUrl;
  String zhihuishuFloatingTitle = '';
  bool zhihuishuFloatingActive = false;

  // 天气 & 图书馆
  WeatherSnapshot? weather;
  String weatherLocationPref = 'auto';
  bool loadingWeather = false;
  String? weatherError;
  LibrarySeatSnapshot? librarySnapshot;
  bool loadingLibrary = false;
  String? libraryError;

  int get currentWeek => SemesterConfig.weekFor();

  Future<void> init() async {
    _prefs = await SharedPreferences.getInstance();
    parcelPreferences = ParcelPreferences(_prefs!);
    parcelApiConfigStore = ParcelApiConfigStore(_prefs!);
    parcelRepository = ParcelRepository(
      preferences: parcelPreferences,
      apiConfigProvider: parcelApiConfigStore.loadConfig,
    );
    await parcelRepository.load();
    parcelApiReady = await parcelApiConfigStore.isReady();
    aiConfigStore = AiConfigStore(_prefs!);
    aiReady = await aiConfigStore.isReady();
    await runtimeConfigStore.load();
    final autoCreds = await credentialVault.load();
    autoLoginEnabled = autoCreds?.enabled == true;
    autoLoginUsername = autoCreds?.username ?? '';
    _loadCaches();
    await refreshSessionFlags();
    notifyListeners();

    refreshNetwork();
    refreshWeather();
    if (hasCasMaster) {
      refreshCard(silent: true);
      if (runtimeConfig.hasElectricity) {
        refreshElectricity(silent: true);
      }
    }
    if (hasChaoxingSession) {
      refreshChaoxing(silent: true);
    }
    if (hasZhihuishuSession) {
      refreshZhihuishu(silent: true);
    }
    if (hasHuiLifeAccount || hasHuiLifeApp) {
      refreshHuiLife(silent: true);
    }
  }

  void _loadCaches() {
    final prefs = _prefs;
    if (prefs == null) return;
    weatherLocationPref = prefs.getString(_kWeatherPref) ?? 'auto';
    lastSyncAt = prefs.getInt(_kLastSyncTime);
    huiLifeUid = prefs.getString(_kHuiLifeUid) ?? '';
    huiLifeScannedIds
      ..clear()
      ..addAll(prefs.getStringList(_kHuiLifeScanned) ?? const []);

    var uid = prefs.getString(_kChaoxingUid);
    if (uid == null || uid.isEmpty) {
      final rnd = Random.secure();
      uid = List.generate(16, (_) => rnd.nextInt(16).toRadixString(16)).join();
      prefs.setString(_kChaoxingUid, uid);
    }
    _chaoxingUniqueId = uid;

    final rawCourses = prefs.getString(_kCoursesCache);
    if (rawCourses != null && rawCourses.isNotEmpty) {
      try {
        courses = (jsonDecode(rawCourses) as List)
            .whereType<Map<String, dynamic>>()
            .map(JwCourse.fromJson)
            .toList();
      } catch (_) {}
    }

    final rawAdjustments = prefs.getString(_kScheduleAdjustments);
    if (rawAdjustments != null && rawAdjustments.isNotEmpty) {
      try {
        scheduleAdjustments =
            (jsonDecode(rawAdjustments) as List)
                .whereType<Map<String, dynamic>>()
                .map(ScheduleDayAdjustment.fromJson)
                .where((a) => a.targetDate.isNotEmpty)
                .toList()
              ..sort((a, b) => a.targetDate.compareTo(b.targetDate));
      } catch (_) {}
    }

    final rawGrades = prefs.getString(_kGradesCache);
    if (rawGrades != null && rawGrades.isNotEmpty) {
      try {
        grades = (jsonDecode(rawGrades) as List)
            .whereType<Map<String, dynamic>>()
            .map(JwGrade.fromJson)
            .toList();
      } catch (_) {}
    }

    final rawExams = prefs.getString(_kExamsCache);
    if (rawExams != null && rawExams.isNotEmpty) {
      try {
        exams = (jsonDecode(rawExams) as List)
            .whereType<Map<String, dynamic>>()
            .map(JwExam.fromJson)
            .toList();
      } catch (_) {}
    }

    final rawElec = prefs.getString(_kElectricityCache);
    if (rawElec != null && rawElec.isNotEmpty) {
      try {
        electricity = ElectricitySnapshot.fromJson(
          jsonDecode(rawElec) as Map<String, dynamic>,
        );
      } catch (_) {}
    }

    final rawZhs = prefs.getString(_kZhihuishuSnapshot);
    if (rawZhs != null && rawZhs.isNotEmpty) {
      try {
        zhihuishu = ZhihuishuSnapshot.fromJson(
          jsonDecode(rawZhs) as Map<String, dynamic>,
        );
      } catch (_) {}
    }
    zhihuishuAutoMute = prefs.getBool(_kZhihuishuAutoMute) ?? true;
    zhihuishuPlaybackRate = prefs.getDouble(_kZhihuishuPlaybackRate) ?? 1.0;
    if (!const [1.0, 1.25, 1.5].contains(zhihuishuPlaybackRate)) {
      zhihuishuPlaybackRate = 1.0;
    }
    zhihuishuAutoNext = prefs.getBool(_kZhihuishuAutoNext) ?? true;
    zhihuishuAutoQuiz = prefs.getBool(_kZhihuishuAutoQuiz) ?? true;
    seasonalThemeEnabled = prefs.getBool(_kSeasonalThemeEnabled) ?? true;
  }

  Future<void> refreshSessionFlags() async {
    hasCasMaster = await ssoManager.hasMasterSession();
    hasJwSession = (await authRepository.loadCookiesForHost('172.20.130.13'))
        .isNotEmpty;
    hasProxySession = (await authRepository.loadCookiesForHost(
      CampusEndpoints.jwProxyHost,
    )).isNotEmpty;
    hasVpnSession =
        (await authRepository.getCredential(CampusEndpoints.systemCas)) != null;
    hasUjingSession =
        (await authRepository.getCredential(CampusEndpoints.systemUjing)) !=
        null;
    hasChaoxingSession = await chaoxingClient.hasSession();
    hasZhihuishuSession = await _detectZhihuishuSession();
    hasHuiLifeAccount =
        (await authRepository.getCredential(
          CampusEndpoints.systemHuiLifeAccount,
        )) !=
        null;
    hasHuiLifeApp =
        (await authRepository.getCredential(
          CampusEndpoints.systemHuiLifeApp,
        )) !=
        null;

    if (hasCasMaster) {
      sessionExpired = false;
      sessionExpiredMessage = null;
    }
    notifyListeners();
    startLiveActivityWatcher();
  }

  Future<bool> refreshNetwork() async {
    netState = CampusNetworkState.checking;
    notifyListeners();
    final onCampus = await networkStatus.refresh();
    netState = networkStatus.state;
    notifyListeners();
    return onCampus;
  }

  void _markOnCampusFromDirectSuccess() {
    if (netState != CampusNetworkState.onCampus) {
      netState = CampusNetworkState.onCampus;
      notifyListeners();
    }
  }

  Future<bool> tryAutoRecoverCas() async {
    final creds = await credentialVault.load();
    if (creds == null || !creds.enabled) return false;
    try {
      if (netState == CampusNetworkState.offCampus) {
        // 校外优先走零信任门户 CAS，登录后立即预热教务代理会话，实现自愈。
        try {
          await casAutoLogin.loginPortal(creds.username, creds.password);
          await casAutoLogin.primeJwProxySession();
          await refreshSessionFlags();
          return true;
        } catch (_) {
          // 门户自动登录失败（如二次验证）时仍尝试直连 CAS，保留手动登录回退。
        }
      }
      await casAutoLogin.login(creds.username, creds.password);
      await refreshSessionFlags();
      return true;
    } catch (_) {
      return false;
    }
  }

  /// 在已持有零信任门户会话时，后台静默预热 / 自愈教务代理会话。
  ///
  /// 成功返回 true；校外同步前的 [_resolveJwBaseUrls] 与门户登录完成后都会调用。
  Future<bool> primeJwProxyIfPossible() async {
    if (netState != CampusNetworkState.offCampus) return hasProxySession;
    if (hasProxySession) return true;
    final portalCred =
        await authRepository.getCredential(CampusEndpoints.systemCas);
    final casRows =
        await authRepository.loadCookiesForHost(CampusEndpoints.atrustCasHost);
    final portalRows = await authRepository
        .loadCookiesForHost(CampusEndpoints.atrustPortalHost);
    if (portalCred == null && casRows.isEmpty && portalRows.isEmpty) {
      return false;
    }
    try {
      await casAutoLogin.primeJwProxySession();
      hasProxySession = (await authRepository
              .loadCookiesForHost(CampusEndpoints.jwProxyHost))
          .isNotEmpty;
      notifyListeners();
      return hasProxySession;
    } catch (_) {
      return false;
    }
  }

  /// 彻底修复真机校内误报零信任门户的问题：
  /// 1. 如果尚未明确为校内，同步前先实时复探一次；
  /// 2. 绝不直接一刀切拒绝直连——即使首次因 iOS 本地网络弹窗未放行被判为校外，
  ///    仍把直连 `172.20.130.13` 放进候选（若已有代理会话则校外时优先代理、回退直连），
  ///    直连只要能连通会自动回标 `onCampus`。
  Future<List<JwBaseUrl>> _resolveJwBaseUrls() async {
    if (netState != CampusNetworkState.onCampus) {
      await refreshNetwork();
    }
    var hasProxy = (await authRepository.loadCookiesForHost(
      CampusEndpoints.jwProxyHost,
    )).isNotEmpty;
    if (!hasProxy && netState == CampusNetworkState.offCampus) {
      // 门户会话仍在但代理会话缺失 / 过期：同步前自动预热，避免直接失败。
      final primed = await primeJwProxyIfPossible();
      if (primed) hasProxy = true;
    }
    if (netState == CampusNetworkState.onCampus) {
      return [
        const JwBaseUrl(CampusEndpoints.jwBaseUrl, isProxy: false),
        if (hasProxy)
          const JwBaseUrl(CampusEndpoints.jwProxyBaseUrl, isProxy: true),
      ];
    }
    if (hasProxy) {
      return const [
        JwBaseUrl(CampusEndpoints.jwProxyBaseUrl, isProxy: true),
        JwBaseUrl(CampusEndpoints.jwBaseUrl, isProxy: false),
      ];
    }
    return const [JwBaseUrl(CampusEndpoints.jwBaseUrl, isProxy: false)];
  }

  Future<String> syncJwAll() async {
    if (syncingJw) return '正在同步中…';
    syncingJw = true;
    jwError = null;
    notifyListeners();

    try {
      await refreshSessionFlags();
      final scheduleRes = await jwAdapter.fetchSchedule();
      final preservedCustomCourses = courses.where((c) => c.isCustom).toList();
      courses = [...scheduleRes.courses, ...preservedCustomCourses];
      await _persistCourses();

      final fetchedGrades = await jwAdapter.fetchGrades();
      grades = fetchedGrades;
      await _prefs?.setString(
        _kGradesCache,
        jsonEncode(grades.map((e) => e.toJson()).toList()),
      );

      try {
        final fetchedExams = await jwAdapter.fetchExams();
        final preservedCustomExams = exams.where((e) => e.isCustom).toList();
        exams = [...fetchedExams, ...preservedCustomExams]..sort(_compareExams);
        await _persistExams();
      } catch (_) {}

      lastSyncAt = DateTime.now().millisecondsSinceEpoch;
      await _prefs?.setInt(_kLastSyncTime, lastSyncAt!);
      sessionExpired = false;
      sessionExpiredMessage = null;
      syncingJw = false;
      notifyListeners();
      return '同步完成：${courses.length} 节课程、${grades.length} 门成绩、${exams.length} 场考试';
    } on ProxySessionRequiredException catch (e) {
      jwError = e.message;
      syncingJw = false;
      notifyListeners();
      return e.message;
    } on SessionExpiredException catch (e) {
      jwError = e.message;
      sessionExpired = true;
      sessionExpiredMessage = e.message;
      syncingJw = false;
      notifyListeners();
      return e.message;
    } catch (e) {
      jwError = '同步失败：$e';
      syncingJw = false;
      notifyListeners();
      return jwError!;
    }
  }

  // ---- 自定义课表 / 自定义考试（教务同步永不覆盖）----

  Future<void> _persistCourses() async {
    await _prefs?.setString(
      _kCoursesCache,
      jsonEncode(courses.map((e) => e.toJson()).toList()),
    );
  }

  Future<void> _persistExams() async {
    await _prefs?.setString(
      _kExamsCache,
      jsonEncode(exams.map((e) => e.toJson()).toList()),
    );
  }

  int _compareExams(JwExam a, JwExam b) {
    final c1 = a.examDate.compareTo(b.examDate);
    if (c1 != 0) return c1;
    final c2 = a.startClock.compareTo(b.startClock);
    if (c2 != 0) return c2;
    return a.courseName.compareTo(b.courseName);
  }

  Future<void> upsertCustomCourse({
    String? existingId,
    required String name,
    required int dayOfWeek,
    required int startPeriod,
    required int endPeriod,
    required String weeksSpec,
    String room = '',
    String campus = '',
    String teacher = '',
  }) async {
    final item = ScheduleExamFusion.buildCustomCourse(
      existingId: existingId,
      name: name,
      dayOfWeek: dayOfWeek,
      startPeriod: startPeriod,
      endPeriod: endPeriod,
      weeksSpec: weeksSpec,
      room: room,
      campus: campus,
      teacher: teacher,
    );
    final next = courses.where((c) => !(c.isCustom && c.id == item.id)).toList()
      ..add(item);
    courses = next;
    await _persistCourses();
    notifyListeners();
  }

  Future<void> deleteCustomCourse(String id) async {
    courses = courses.where((c) => !(c.isCustom && c.id == id)).toList();
    await _persistCourses();
    notifyListeners();
  }

  Future<void> upsertCustomExam({
    String? existingKey,
    required String courseName,
    required String examDate,
    required String startClock,
    required String endClock,
    String location = '',
    String campus = '',
    String examType = '自定义考试',
    String seatNo = '',
    String note = '',
  }) async {
    final item = ScheduleExamFusion.buildCustomExam(
      existingKey: existingKey,
      courseName: courseName,
      examDate: examDate,
      startClock: startClock,
      endClock: endClock,
      location: location,
      campus: campus,
      examType: examType,
      seatNo: seatNo,
      note: note,
    );
    final next = exams.where((e) => e.key != item.key).toList()
      ..add(item)
      ..sort(_compareExams);
    exams = next;
    await _persistExams();
    notifyListeners();
  }

  Future<void> deleteCustomExam(String key) async {
    exams = exams.where((e) => e.key != key).toList();
    await _persistExams();
    notifyListeners();
  }

  Future<String> saveReviewedDrafts(List<ParsedScheduleDraft> drafts) async {
    final active = drafts
        .where((d) => d.selected && d.title.trim().isNotEmpty)
        .toList();
    if (active.isEmpty) return '未选中任何条目';
    var courseCount = 0;
    var examCount = 0;
    for (final d in active) {
      if (d.kind == ParsedItemKind.course) {
        await upsertCustomCourse(
          name: d.title,
          dayOfWeek: d.dayOfWeek,
          startPeriod: d.startPeriod,
          endPeriod: d.endPeriod,
          weeksSpec: d.weeksSpec,
          room: d.room,
          campus: d.campus,
          teacher: d.teacher,
        );
        courseCount++;
      } else {
        await upsertCustomExam(
          courseName: d.title,
          examDate: d.examDate,
          startClock: d.startClock,
          endClock: d.endClock,
          location: d.room,
          campus: d.campus,
          examType: d.examType,
          seatNo: d.seatNo,
          note: d.note,
        );
        examCount++;
      }
    }
    final parts = <String>[
      if (courseCount > 0) '$courseCount 节课程',
      if (examCount > 0) '$examCount 场考试',
    ];
    return '审核确认完成，已加入 ${parts.join('、')}';
  }

  // ---- 校园卡 ----

  Future<void> refreshCard({bool silent = false}) async {
    if (loadingCard) return;
    loadingCard = true;
    if (!silent) cardError = null;
    notifyListeners();
    try {
      final overview = await cardClient.fetchOverview();
      final page1 = await cardClient.fetchBills(page: 1, pageSize: 30);
      _serverCardOverview = overview;
      cardOverview = reconcileCampusCardOverview(overview, page1.items);
      cardBills = page1.items;
      cardBillsTotal = page1.total;
      _cardBillsPage = 1;
      cardError = null;
    } on SessionExpiredException catch (e) {
      if (!silent) cardError = e.message;
    } catch (e) {
      if (!silent) cardError = '校园卡同步失败：$e';
    } finally {
      loadingCard = false;
      notifyListeners();
    }
  }

  Future<void> loadMoreCardBills() async {
    if (loadingCard || cardBills.length >= cardBillsTotal) return;
    loadingCard = true;
    notifyListeners();
    try {
      final nextPage = _cardBillsPage + 1;
      final pageData = await cardClient.fetchBills(
        page: nextPage,
        pageSize: 30,
      );
      final merged = [...cardBills, ...pageData.items];
      cardBills = merged;
      cardBillsTotal = pageData.total;
      _cardBillsPage = nextPage;
      final base = _serverCardOverview;
      if (base != null) {
        cardOverview = reconcileCampusCardOverview(base, merged);
      }
    } catch (e) {
      cardError = '加载更多流水失败：$e';
    } finally {
      loadingCard = false;
      notifyListeners();
    }
  }

  // ---- 宿舍电费 ----

  Future<void> refreshElectricity({bool silent = false}) async {
    if (loadingElectricity) return;
    loadingElectricity = true;
    if (!silent) electricityError = null;
    notifyListeners();
    try {
      final snap = await electricityClient.fetchSnapshot();
      electricity = snap;
      await _prefs?.setString(_kElectricityCache, jsonEncode(snap.toJson()));
      electricityError = null;
    } on ConfigurationRequiredException catch (e) {
      if (!silent) electricityError = e.message;
    } on SessionExpiredException catch (e) {
      if (!silent) electricityError = e.message;
    } catch (e) {
      if (!silent) electricityError = '电费同步失败：$e';
    } finally {
      loadingElectricity = false;
      notifyListeners();
    }
  }

  // ---- U净洗衣 ----

  Future<void> saveUjingToken(String token) async {
    await authRepository.saveOpaqueToken(
      systemId: CampusEndpoints.systemUjing,
      domain: 'phoenix.ujing.online',
      token: token,
    );
    await refreshSessionFlags();
  }

  Future<void> loginUjing(String mobile, String captcha) async {
    final token = await ujingClient.login(mobile, captcha);
    await saveUjingToken(token);
  }

  Future<void> setUjingCampusPref(String pref) async {
    ujingCampusPref = pref;
    notifyListeners();
    await refreshUjing();
  }

  Future<void> refreshUjing() async {
    final cred = await authRepository.getCredential(
      CampusEndpoints.systemUjing,
    );
    if (cred == null || cred.cookie.trim().isEmpty) {
      hasUjingSession = false;
      notifyListeners();
      return;
    }
    final token = cred.cookie.trim();
    loadingUjing = true;
    ujingError = null;
    notifyListeners();
    try {
      double lat = kUjingCampuses.first.latitude;
      double lng = kUjingCampuses.first.longitude;
      if (ujingCampusPref == 'auto') {
        final pos = await DeviceLocationBridge.getCurrentLocation();
        if (pos != null) {
          final gcj = CoordinateConverter.wgs84ToGcj02(
            pos.latitude,
            pos.longitude,
          );
          lat = gcj.$1;
          lng = gcj.$2;
          ujingLocationLabel = '当前位置（已纠偏）';
        } else {
          ujingLocationLabel = '${kUjingCampuses.first.name}（定位未授权回退）';
        }
      } else {
        final found =
            kUjingCampuses.where((c) => c.id == ujingCampusPref).firstOrNull ??
            kUjingCampuses.first;
        lat = found.latitude;
        lng = found.longitude;
        ujingLocationLabel = found.name;
      }

      ujingStores = await ujingClient.nearbyStores(lat, lng, token);
      ujingRunning = await ujingClient.runningOrders(token);
      ujingHistory = await ujingClient.historyOrders(token, limit: 10);
      if (ujingHistory.isNotEmpty) {
        try {
          ujingRecentStore = await ujingClient.orderDetailStore(
            ujingHistory.first.orderId,
            token,
          );
        } catch (_) {}
      }
      ujingError = null;
    } on SessionExpiredException catch (e) {
      ujingError = e.message;
      await authRepository.clearSystem(CampusEndpoints.systemUjing, const []);
      hasUjingSession = false;
    } catch (e) {
      ujingError = 'U净刷新失败：$e';
    } finally {
      loadingUjing = false;
      notifyListeners();
    }
  }

  Future<void> logoutUjing() async {
    await authRepository.clearSystem(CampusEndpoints.systemUjing, const []);
    ujingStores = const [];
    ujingRunning = const [];
    ujingHistory = const [];
    ujingRecentStore = null;
    hasUjingSession = false;
    notifyListeners();
  }

  // ---- 慧生活798 ----

  Future<void> loginHuiLife({
    required String phone,
    required String smsCode,
    required HuiLifePlatform platform,
  }) async {
    final session = await huiLifeClient.login(
      phone: phone,
      smsCode: smsCode,
      platform: platform,
    );
    final sysId = platform == HuiLifePlatform.app
        ? CampusEndpoints.systemHuiLifeApp
        : CampusEndpoints.systemHuiLifeAccount;
    await authRepository.saveOpaqueToken(
      systemId: sysId,
      domain: 'i.ilife798.com',
      token: session.token,
    );
    if (session.uid.isNotEmpty) {
      huiLifeUid = session.uid;
      await _prefs?.setString(_kHuiLifeUid, huiLifeUid);
    }
    await refreshSessionFlags();
    await refreshHuiLife();
  }

  Future<String?> getHuiLifeToken(HuiLifePlatform platform) async {
    final sysId = platform == HuiLifePlatform.app
        ? CampusEndpoints.systemHuiLifeApp
        : CampusEndpoints.systemHuiLifeAccount;
    final cred = await authRepository.getCredential(sysId);
    return cred?.cookie.trim().isEmpty == true ? null : cred?.cookie.trim();
  }

  Future<void> addHuiLifeScannedDevice(HuiLifeDevice device) async {
    huiLifeScannedIds.add(device.id);
    await _prefs?.setStringList(_kHuiLifeScanned, huiLifeScannedIds.toList());
    if (!huiLifeDevices.any((d) => d.id == device.id)) {
      huiLifeDevices = [device, ...huiLifeDevices];
    }
    notifyListeners();
    await refreshHuiLifeDeviceStatuses();
  }

  Future<void> refreshHuiLife({bool silent = false}) async {
    final appToken = await getHuiLifeToken(HuiLifePlatform.app);
    final accountToken = await getHuiLifeToken(HuiLifePlatform.account);
    final activeToken = appToken ?? accountToken;
    final activePlatform = appToken != null
        ? HuiLifePlatform.app
        : HuiLifePlatform.account;
    if (activeToken == null) return;

    loadingHuiLife = true;
    if (!silent) huiLifeError = null;
    notifyListeners();
    try {
      final mergedDevices = <String, HuiLifeDevice>{};
      for (final d in huiLifeDevices) {
        if (huiLifeScannedIds.contains(d.id)) mergedDevices[d.id] = d;
      }

      try {
        huiLifeWallet = await huiLifeClient.fetchWallet(
          activeToken,
          activePlatform,
        );
      } catch (_) {}

      try {
        final master = await huiLifeClient.fetchMaster(
          activeToken,
          activePlatform,
        );
        for (final d in master) {
          mergedDevices[d.id] = d;
        }
      } catch (_) {}

      try {
        huiLifeBills = await huiLifeClient.fetchBills(
          activeToken,
          activePlatform,
        );
        for (final b in huiLifeBills) {
          if (b.deviceId.isNotEmpty && !mergedDevices.containsKey(b.deviceId)) {
            mergedDevices[b.deviceId] = HuiLifeDevice(
              id: b.deviceId,
              name: b.deviceName.isNotEmpty ? b.deviceName : '最近使用设备',
              detail: '来自消费记录',
            );
          }
        }
      } catch (_) {}

      huiLifeDevices = mergedDevices.values.toList();
      huiLifeError = null;
      await refreshHuiLifeDeviceStatuses();
    } on HuiLifeTokenExpiredException catch (e) {
      if (!silent) huiLifeError = e.message;
    } catch (e) {
      if (!silent) huiLifeError = '慧生活刷新失败：$e';
    } finally {
      loadingHuiLife = false;
      notifyListeners();
    }
  }

  Future<void> refreshHuiLifeDeviceStatuses() async {
    final appToken = await getHuiLifeToken(HuiLifePlatform.app);
    final accountToken = await getHuiLifeToken(HuiLifePlatform.account);
    final token = appToken ?? accountToken;
    final platform = appToken != null
        ? HuiLifePlatform.app
        : HuiLifePlatform.account;
    if (token == null || huiLifeDevices.isEmpty) return;

    for (final dev in huiLifeDevices) {
      try {
        final status = await huiLifeClient.fetchDeviceStatus(
          token,
          platform,
          dev.id,
          more: dev.name == '扫码设备' || dev.name == '未命名设备',
        );
        huiLifeStatuses[dev.id] = status;
      } catch (_) {}
    }
    notifyListeners();
  }

  Future<void> startHuiLifeDevice(String deviceId) async {
    final appToken = await getHuiLifeToken(HuiLifePlatform.app);
    if (appToken == null) {
      throw const HuiLifeTokenExpiredException('请先完成「设备控制端」短信登录');
    }
    await huiLifeClient.startDevice(appToken, deviceId);
    huiLifeLocalStartedAt[deviceId] = DateTime.now().millisecondsSinceEpoch;
    await refreshHuiLifeDeviceStatuses();
  }

  Future<void> stopHuiLifeDevice(String deviceId) async {
    final appToken = await getHuiLifeToken(HuiLifePlatform.app);
    if (appToken == null) {
      throw const HuiLifeTokenExpiredException('请先完成「设备控制端」短信登录');
    }
    await huiLifeClient.stopDevice(appToken, deviceId);
    huiLifeLocalStartedAt.remove(deviceId);
    await refreshHuiLifeDeviceStatuses();
  }

  // ---- 超星学习通 ----

  Future<void> refreshChaoxing({bool silent = false}) async {
    if (loadingChaoxing) return;
    if (!await chaoxingClient.hasSession()) {
      hasChaoxingSession = false;
      notifyListeners();
      return;
    }
    loadingChaoxing = true;
    if (!silent) chaoxingError = null;
    notifyListeners();
    try {
      chaoxing = await chaoxingClient.fetchSnapshot();
      chaoxingError = null;
    } on ChaoxingSessionExpiredException catch (e) {
      if (!silent) chaoxingError = e.message;
    } catch (e) {
      if (!silent) chaoxingError = '学习通同步失败：$e';
    } finally {
      loadingChaoxing = false;
      notifyListeners();
    }
  }

  // ---- 智慧树（只读 DOM 同步 + 应用内悬浮挂课）----

  Future<bool> _detectZhihuishuSession() async {
    if (await authRepository.getCredential(CampusEndpoints.systemZhihuishu) !=
        null) {
      return true;
    }
    for (final host in const [
      'onlineweb.zhihuishu.com',
      'passport.zhihuishu.com',
    ]) {
      if ((await authRepository.loadCookiesForHost(host)).isNotEmpty) {
        return true;
      }
    }
    return false;
  }

  Future<void> refreshZhihuishu({bool silent = false}) async {
    if (loadingZhihuishu) return;
    loadingZhihuishu = true;
    if (!silent) zhihuishuError = null;
    notifyListeners();
    try {
      hasZhihuishuSession = await _detectZhihuishuSession();
      if (!hasZhihuishuSession) {
        zhihuishu = null;
        zhihuishuError = null;
        return;
      }
      // 快照数据只在官方看课页完成 DOM 提取时写入；此处仅复检会话状态。
      zhihuishuError = null;
    } catch (e) {
      if (!silent) zhihuishuError = '智慧树同步失败：$e';
    } finally {
      loadingZhihuishu = false;
      notifyListeners();
    }
  }

  /// 解析看课页注入脚本返回的 JSON（可能是被 JSON.stringify 二次编码的字符串），
  /// 与 Android ZhihuishuRepository.updateFromDomJson 行为一致：空数据不覆盖旧快照，
  /// 作业/考试按「课程|标题」合并去重。
  Future<void> updateZhihuishuFromDomJson(String raw) async {
    try {
      var trimmed = raw.trim();
      if (trimmed.isEmpty || trimmed == 'null') return;
      if (trimmed.startsWith('"') && trimmed.endsWith('"')) {
        try {
          final decoded = jsonDecode(trimmed);
          if (decoded is String) trimmed = decoded;
        } catch (_) {}
      }
      final obj = jsonDecode(trimmed) as Map<String, dynamic>;

      ZhihuishuCourse parseCourse(Map<String, dynamic> item, int index) {
        final name = (item['name'] ?? '').toString().trim();
        return ZhihuishuCourse(
          courseId: (item['courseId'] ?? 'c_$index').toString(),
          recruitId: (item['recruitId'] ?? '').toString(),
          name: name,
          teacher: (item['teacher'] ?? '').toString().trim(),
          progressText: (item['progressText'] ?? '').toString().trim(),
          progressPercent: ((item['progressPercent'] as num?)?.toInt() ?? 0)
              .clamp(0, 100),
          url: (item['url'] ?? '').toString().isEmpty
              ? CampusEndpoints.zhihuishuStudyHallUrl
              : (item['url'] ?? '').toString(),
        );
      }

      ZhihuishuSign parseSign(Map<String, dynamic> item, int index) {
        final title = (item['title'] ?? '').toString().trim();
        return ZhihuishuSign(
          id: (item['id'] ?? 's_$index').toString(),
          title: title,
          courseName: (item['courseName'] ?? '见面课').toString(),
          statusText: (item['statusText'] ?? '进行中').toString(),
          url: (item['url'] ?? '').toString().isEmpty
              ? CampusEndpoints.zhihuishuStudyHallUrl
              : (item['url'] ?? '').toString(),
        );
      }

      ZhihuishuTask parseTask(
        Map<String, dynamic> item,
        String type,
        String fallbackStatus,
      ) {
        final title = (item['title'] ?? '').toString().trim();
        return ZhihuishuTask(
          type: type,
          title: title,
          courseName: (item['courseName'] ?? '智慧树课程').toString(),
          statusText: (item['statusText'] ?? fallbackStatus).toString(),
          detail: (item['detail'] ?? '').toString(),
          isPending: item['isPending'] != false,
          url: (item['url'] ?? '').toString().isEmpty
              ? CampusEndpoints.zhihuishuStudyHallUrl
              : (item['url'] ?? '').toString(),
        );
      }

      List<Map<String, dynamic>> arrayOf(String key) =>
          ((obj[key] as List?) ?? const [])
              .whereType<Map<String, dynamic>>()
              .toList();

      final courses = <ZhihuishuCourse>[];
      final seenCourses = <String>{};
      for (final entry in arrayOf('courses').asMap().entries) {
        final course = parseCourse(entry.value, entry.key);
        if (course.name.isEmpty || seenCourses.contains(course.name)) continue;
        seenCourses.add(course.name);
        courses.add(course);
      }
      final signs = <ZhihuishuSign>[];
      final seenSigns = <String>{};
      for (final entry in arrayOf('signs').asMap().entries) {
        final sign = parseSign(entry.value, entry.key);
        if (sign.title.isEmpty) continue;
        final key = '${sign.courseName}|${sign.title}';
        if (seenSigns.contains(key)) continue;
        seenSigns.add(key);
        signs.add(sign);
      }
      final works = arrayOf('works')
          .where((e) => (e['title'] ?? '').toString().trim().isNotEmpty)
          .map((e) => parseTask(e, 'work', '待查看'))
          .toList();
      final exams = arrayOf('exams')
          .where((e) => (e['title'] ?? '').toString().trim().isNotEmpty)
          .map((e) => parseTask(e, 'exam', '待考试'))
          .toList();

      if (courses.isEmpty && signs.isEmpty && works.isEmpty && exams.isEmpty) {
        return;
      }

      List<ZhihuishuTask> mergeTasks(
        List<ZhihuishuTask> existing,
        List<ZhihuishuTask> incoming,
      ) {
        if (incoming.isEmpty) return existing;
        final byKey = <String, ZhihuishuTask>{
          for (final t in existing) '${t.courseName}|${t.title}': t,
        };
        for (final t in incoming) {
          byKey['${t.courseName}|${t.title}'] = t;
        }
        return byKey.values.toList();
      }

      final prev = zhihuishu;
      zhihuishu = ZhihuishuSnapshot(
        courses: courses.isNotEmpty ? courses : (prev?.courses ?? const []),
        signs: signs.isNotEmpty ? signs : (prev?.signs ?? const []),
        works: mergeTasks(prev?.works ?? const [], works),
        exams: mergeTasks(prev?.exams ?? const [], exams),
        fetchedAt: DateTime.now().millisecondsSinceEpoch,
      );
      await _prefs?.setString(
        _kZhihuishuSnapshot,
        jsonEncode(zhihuishu!.toJson()),
      );
      zhihuishuError = null;
      notifyListeners();
    } catch (_) {
      // DOM 提取脚本偶发返回非 JSON（如页面尚未渲染完成时），保持旧快照不报错。
    }
  }

  Future<void> logoutZhihuishu() async {
    stopZhihuishuFloating();
    await authRepository.clearSystem(
      CampusEndpoints.systemZhihuishu,
      CampusEndpoints.zhihuishuHosts,
    );
    zhihuishu = null;
    zhihuishuError = null;
    hasZhihuishuSession = false;
    await _prefs?.remove(_kZhihuishuSnapshot);
    notifyListeners();
  }

  Future<void> updateZhihuishuAutoMute(bool value) async {
    zhihuishuAutoMute = value;
    await _prefs?.setBool(_kZhihuishuAutoMute, value);
    notifyListeners();
  }

  Future<void> updateZhihuishuPlaybackRate(double value) async {
    // 合规倍速：1.0x / 1.25x / 1.5x，绝不引入超速档位。
    zhihuishuPlaybackRate = const [1.0, 1.25, 1.5].contains(value)
        ? value
        : 1.0;
    await _prefs?.setDouble(_kZhihuishuPlaybackRate, zhihuishuPlaybackRate);
    notifyListeners();
  }

  Future<void> updateZhihuishuAutoNext(bool value) async {
    zhihuishuAutoNext = value;
    await _prefs?.setBool(_kZhihuishuAutoNext, value);
    notifyListeners();
  }

  Future<void> updateZhihuishuAutoQuiz(bool value) async {
    zhihuishuAutoQuiz = value;
    await _prefs?.setBool(_kZhihuishuAutoQuiz, value);
    notifyListeners();
  }

  void startZhihuishuFloating({required String url, required String title}) {
    zhihuishuFloatingUrl = url;
    zhihuishuFloatingTitle = title;
    zhihuishuFloatingActive = true;
    notifyListeners();
  }

  void stopZhihuishuFloating() {
    if (!zhihuishuFloatingActive &&
        zhihuishuFloatingUrl == null &&
        zhihuishuFloatingTitle.isEmpty) {
      return;
    }
    zhihuishuFloatingActive = false;
    zhihuishuFloatingUrl = null;
    zhihuishuFloatingTitle = '';
    notifyListeners();
  }

  Future<void> _persistScheduleAdjustments() async {
    await _prefs?.setString(
      _kScheduleAdjustments,
      jsonEncode(scheduleAdjustments.map((e) => e.toJson()).toList()),
    );
  }

  Future<void> upsertScheduleAdjustments(
    List<ScheduleDayAdjustment> rules,
  ) async {
    if (rules.isEmpty) return;
    final map = {for (final a in scheduleAdjustments) a.targetDate: a};
    for (final r in rules) {
      map[r.targetDate] = r;
    }
    scheduleAdjustments = map.values.toList()
      ..sort((a, b) => a.targetDate.compareTo(b.targetDate));
    await _persistScheduleAdjustments();
    notifyListeners();
  }

  Future<void> saveSwapAdjustment({
    required String targetDate,
    required String sourceDate,
    required String label,
    required bool markSourceAsRest,
  }) async {
    final cleanLabel = label.trim().isEmpty ? '节假日调休' : label.trim();
    final rules = <ScheduleDayAdjustment>[
      ScheduleDayAdjustment(
        targetDate: targetDate.trim(),
        type: ScheduleAdjustmentType.swap,
        sourceDate: sourceDate.trim(),
        label: cleanLabel,
      ),
    ];
    if (markSourceAsRest && sourceDate.trim() != targetDate.trim()) {
      rules.add(
        ScheduleDayAdjustment(
          targetDate: sourceDate.trim(),
          type: ScheduleAdjustmentType.rest,
          label: cleanLabel.replaceAll('调休', '放假'),
        ),
      );
    }
    await upsertScheduleAdjustments(rules);
  }

  Future<int> saveRestRangeAdjustment({
    required String startDate,
    required String endDate,
    required String label,
  }) async {
    final rules = ScheduleAdjustments.expandRestRange(
      startDate,
      endDate,
      label,
    );
    await upsertScheduleAdjustments(rules);
    return rules.length;
  }

  Future<void> deleteScheduleAdjustment(String targetDate) async {
    scheduleAdjustments = scheduleAdjustments
        .where((a) => a.targetDate != targetDate)
        .toList();
    await _persistScheduleAdjustments();
    notifyListeners();
  }

  Future<void> clearAllScheduleAdjustments() async {
    scheduleAdjustments = const [];
    await _persistScheduleAdjustments();
    notifyListeners();
  }

  // ---- 高级配置 & 自动登录 ----

  /// 当前仍有效的本机领取会话（临时 ECDH 私钥只存内存，过期即销毁）。
  ActiveClaimSession? get activeClaimSession => claimSessions.current;

  /// 向官网申请本机领取码（`POST /api/claim/init`）。
  ///
  /// 每次都会生成新的临时 ECDH 密钥对；会话只保存在内存，进程结束即失效。
  Future<ActiveClaimSession> startClaim() async {
    final session = await remoteClaimClient.initClaim();
    claimSessions.put(session);
    notifyListeners();
    return session;
  }

  /// 拉取并解密官网配置信封（`POST /api/claim/fetch`）。
  ///
  /// pending 时返回 `ready == false`，由页面提示「等待官网验证完成」；
  /// ready 时把非空字段写入 Keychain 并标记 sealedFields。
  Future<ClaimFetchResult> pullClaim(ActiveClaimSession session) async {
    final result = await remoteClaimClient.fetchClaim(session);
    if (!result.ready) {
      notifyListeners();
      return result;
    }
    claimSessions.clear();
    final previous = runtimeConfig;
    var e = previous.electricityOperatorPwd;
    var u = previous.ujingHmacKey;
    var h = previous.huilifeAppSignSalt;
    final sealed = Set<String>.from(previous.sealedFields);
    final electricity = result.values[RuntimeConfigTextParser.keyElectricity];
    if (electricity != null) {
      e = electricity;
      sealed.add('e');
    }
    final ujing = result.values[RuntimeConfigTextParser.keyUjing];
    if (ujing != null) {
      u = ujing;
      sealed.add('u');
    }
    final huilife = result.values[RuntimeConfigTextParser.keyHuiLife];
    if (huilife != null) {
      h = huilife;
      sealed.add('h');
    }
    await updateRuntimeConfig(
      RuntimeConfig(
        electricityOperatorPwd: e,
        ujingHmacKey: u,
        huilifeAppSignSalt: h,
        sealedFields: sealed,
      ),
    );
    return result;
  }

  /// 取消本次领取：立刻销毁临时密钥。
  void cancelClaim() {
    claimSessions.clear();
    notifyListeners();
  }

  Future<void> updateRuntimeConfig(RuntimeConfig config) async {
    await runtimeConfigStore.update(config);
    notifyListeners();
  }

  Future<void> clearRuntimeConfig() async {
    await runtimeConfigStore.clear();
    notifyListeners();
  }

  Future<void> enableAutoLogin(String username, String password) async {
    await casAutoLogin.login(username, password);
    await credentialVault.save(username, password, enabled: true);
    autoLoginEnabled = true;
    autoLoginUsername = username.trim();
    await refreshSessionFlags();
  }

  Future<void> disableAutoLogin() async {
    await credentialVault.clear();
    autoLoginEnabled = false;
    autoLoginUsername = '';
    notifyListeners();
  }

  // ---- 天气 & 图书馆 ----

  /// 切换节日限定主题。写入 SharedPreferences 并通知监听者：
  /// `MaterialApp` 的 ThemeData 与全局 `CampusBackdrop` 会立刻改变，无需重启。
  Future<void> updateSeasonalThemeEnabled(bool value) async {
    if (seasonalThemeEnabled == value) return;
    seasonalThemeEnabled = value;
    // 先通知界面立即换肤，再把开关落盘；SharedPreferences 写入失败时仍可在本次会话内生效。
    notifyListeners();
    await _prefs?.setBool(_kSeasonalThemeEnabled, value);
  }

  Future<void> setWeatherLocationPref(String pref) async {
    weatherLocationPref = pref;
    await _prefs?.setString(_kWeatherPref, pref);
    notifyListeners();
    await refreshWeather(force: true);
  }

  Future<void> refreshWeather({bool force = false}) async {
    if (loadingWeather) return;
    final now = DateTime.now().millisecondsSinceEpoch;
    if (!force &&
        weather != null &&
        now - weather!.fetchedAt < 20 * 60 * 1000) {
      return;
    }
    loadingWeather = true;
    weatherError = null;
    notifyListeners();
    try {
      var target = WeatherClient.guanglan;
      if (weatherLocationPref == 'auto') {
        final pos = await DeviceLocationBridge.getCurrentLocation();
        if (pos != null) {
          target = WeatherLocation(
            id: 'auto',
            name: '当前位置',
            latitude: pos.latitude,
            longitude: pos.longitude,
          );
        }
      } else {
        target =
            WeatherClient.presetLocations
                .where((l) => l.id == weatherLocationPref)
                .firstOrNull ??
            WeatherClient.guanglan;
      }
      weather = await weatherClient.fetch(target);
      weatherError = null;
    } catch (e) {
      weatherError = '天气获取失败：$e';
    } finally {
      loadingWeather = false;
      notifyListeners();
    }
  }

  Future<void> refreshLibrary({
    required String day,
    String? startTime,
    String? endTime,
  }) async {
    loadingLibrary = true;
    libraryError = null;
    notifyListeners();
    try {
      librarySnapshot = await libraryClient.fetchAvailability(
        day: day,
        startTime: startTime,
        endTime: endTime,
      );
    } catch (e) {
      libraryError = '图书馆座位获取失败：$e';
    } finally {
      loadingLibrary = false;
      notifyListeners();
    }
  }

  // ---- 快递取件聚合（iOS 快捷指令 / 剪贴板 / 手动） ----

  /// 接管 `campuspocket://parcel/...` 深链：
  /// - `import?source=ios_shortcut&text=...` 解码后送入库并打开快递主页；
  /// - `codes` 打开双平台亮码页（可带 `provider`）；
  /// - `home` 打开快递主页。
  Future<void> handleParcelLink(String url) async {
    final link = ParcelDeepLink.parse(url);
    if (link == null) return;
    switch (link.kind) {
      case ParcelDeepLinkKind.import:
        final text = link.text;
        if (text != null && text.isNotEmpty) {
          await parcelRepository.ingestText(
            text,
            ParcelRawSource.iosShortcut,
          );
        }
        _emitParcelOpen(const ParcelOpenRequest(target: ParcelOpenTarget.home));
        break;
      case ParcelDeepLinkKind.codes:
        _emitParcelOpen(
          ParcelOpenRequest(
            target: ParcelOpenTarget.codes,
            provider: link.provider,
          ),
        );
        break;
      case ParcelDeepLinkKind.home:
        _emitParcelOpen(const ParcelOpenRequest(target: ParcelOpenTarget.home));
        break;
    }
    notifyListeners();
  }

  void _emitParcelOpen(ParcelOpenRequest request) {
    if (!_parcelOpenRequests.isClosed) _parcelOpenRequests.add(request);
  }

  Future<List<ParcelRecord>> ingestParcelText(
    String rawText,
    ParcelRawSource source,
  ) async {
    final records = await parcelRepository.ingestText(rawText, source);
    notifyListeners();
    return records;
  }

  Future<ParcelRecord?> addParcelTracking(
    String raw,
  ) async {
    final records = await parcelRepository.ingestText(
      raw,
      ParcelRawSource.manual,
    );
    if (records.isNotEmpty) {
      notifyListeners();
      return records.first;
    }
    final added = await parcelRepository.addManualTracking(
      trackingNo: raw,
      phoneTail4: parcelPreferences.phoneTails.length == 1
          ? parcelPreferences.phoneTails.first
          : null,
    );
    notifyListeners();
    return added;
  }

  Future<int> refreshParcels({bool force = true}) async {
    final count = await parcelRepository.refreshAll(force: force);
    notifyListeners();
    return count;
  }

  Future<ParcelRecord?> syncParcel(String id, {bool force = true}) async {
    final updated =
        await parcelRepository.syncParcel(id, force: force);
    notifyListeners();
    return updated;
  }

  /// 把内嵌网页（百度快递 / 快递 100）提取出的真实轨迹回填到指定运单。
  Future<ParcelWebTrackResult?> applyParcelWebTracks(
    String id,
    String pageText,
  ) async {
    final result = await parcelRepository.applyWebTrackText(id, pageText);
    notifyListeners();
    return result;
  }

  /// 快递查单 API 配置变更后刷新「是否已配置」状态。
  Future<void> refreshParcelApiReady() async {
    parcelApiReady = await parcelApiConfigStore.isReady();
    notifyListeners();
  }

  Future<bool> markParcelPickedUp(String id) async {
    final ok = await parcelRepository.markPickedUp(id);
    notifyListeners();
    return ok;
  }

  Future<int> markStationParcelsPickedUp(String stationName) async {
    final count =
        await parcelRepository.markPickedUpByStation(stationName);
    notifyListeners();
    return count;
  }

  Future<ParcelRecord?> setParcelPickupCode(String id, String code) async {
    final updated = await parcelRepository.setPickupCode(id, code);
    notifyListeners();
    return updated;
  }

  Future<ParcelRecord?> restoreParcel(String id) async {
    final updated = await parcelRepository.restoreFromPickedUp(id);
    notifyListeners();
    return updated;
  }

  Future<void> clearPickedUpParcels() async {
    await parcelRepository.clearPickedUp();
    notifyListeners();
  }

  Future<void> deleteParcel(String id) async {
    await parcelRepository.delete(id);
    notifyListeners();
  }

  Future<void> clearAllParcels() async {
    await parcelRepository.clearAll();
    notifyListeners();
  }

  Future<List<String>> addParcelPhoneTail(String raw) async {
    final result = await parcelPreferences.addPhoneTail(raw);
    notifyListeners();
    return result;
  }

  Future<List<String>> removeParcelPhoneTail(String raw) async {
    final result = await parcelPreferences.removePhoneTail(raw);
    notifyListeners();
    return result;
  }

  Future<Map<String, String>> setParcelStationAlias(
    String alias,
    String canonical,
  ) async {
    final result =
        await parcelPreferences.setStationAlias(alias, canonical);
    notifyListeners();
    return result;
  }

  Future<Map<String, String>> removeParcelStationAlias(String alias) async {
    final result = await parcelPreferences.removeStationAlias(alias);
    notifyListeners();
    return result;
  }

  Future<void> setParcelPddOpenMode(PddOpenMode mode) async {
    await parcelPreferences.setPddOpenMode(mode);
    notifyListeners();
  }

  /// 淘宝 / 菜鸟亮码页是否切到「网页版（实验性）」；默认 false = 官方 App 极速直达。
  Future<void> setParcelTaobaoWebMode(bool enabled) async {
    await parcelPreferences.setTaobaoWebMode(enabled);
    notifyListeners();
  }

  /// 首次切换到 Scheme 模式时提示「已启用一键直达」；返回 true 表示本次应提示。
  Future<bool> consumePddSchemeHint() async {
    if (parcelPreferences.pddSchemeHintShown) return false;
    await parcelPreferences.setPddSchemeHintShown(true);
    return true;
  }

  // ---- 可选免费 AI（BYOK）识别增强 ----

  AiScheduleParserClient get aiClient =>
      _aiClient ??= AiScheduleParserClient(configSource: aiConfigStore.callConfig);

  Future<void> refreshAiReady() async {
    aiReady = await aiConfigStore.isReady();
    notifyListeners();
  }

  /// 用文本模型增强识别课程表 / 调课 / 考试通知；未配置时由调用方回退本地规则。
  Future<List<ParsedScheduleDraft>> parseScheduleTextWithAi(String rawText) async {
    final start = SemesterConfig.startDate;
    final startIso =
        '${start.year.toString().padLeft(4, '0')}-${start.month.toString().padLeft(2, '0')}-${start.day.toString().padLeft(2, '0')}';
    return aiClient.parseText(
      rawText: rawText,
      currentSemesterStartDate: startIso,
      currentWeek: currentWeek,
    );
  }

  Future<String> testAiConnection() => aiClient.testConnection();

  Timer? _liveActivityTimer;
  String? _activeLiveActivityKey;
  bool _activeLiveActivityInClass = false;

  Future<void> logoutAndClearAll() async {
    _liveActivityTimer?.cancel();
    _activeLiveActivityKey = null;
    _activeLiveActivityInClass = false;
    await LiveActivityBridge.endCourseCountdown();
    await authRepository.clearAll();
    await credentialVault.clear();
    await WkCookieBridge.clearAllCookies();
    await _prefs?.remove(_kCoursesCache);
    await _prefs?.remove(_kGradesCache);
    await _prefs?.remove(_kExamsCache);
    await _prefs?.remove(_kElectricityCache);
    await _prefs?.remove(_kZhihuishuSnapshot);
    await _prefs?.remove(_kLastSyncTime);
    courses = const [];
    grades = const [];
    exams = const [];
    cardOverview = null;
    _serverCardOverview = null;
    cardBills = const [];
    cardBillsTotal = 0;
    electricity = null;
    ujingStores = const [];
    ujingRunning = const [];
    ujingHistory = const [];
    ujingRecentStore = null;
    huiLifeWallet = null;
    huiLifeDevices = const [];
    huiLifeBills = const [];
    huiLifeStatuses.clear();
    huiLifeLocalStartedAt.clear();
    chaoxing = null;
    zhihuishu = null;
    zhihuishuError = null;
    stopZhihuishuFloating();
    autoLoginEnabled = false;
    autoLoginUsername = '';
    hasCasMaster = false;
    hasJwSession = false;
    hasProxySession = false;
    hasVpnSession = false;
    hasUjingSession = false;
    hasChaoxingSession = false;
    hasZhihuishuSession = false;
    hasHuiLifeAccount = false;
    hasHuiLifeApp = false;
    sessionExpired = false;
    sessionExpiredMessage = null;
    notifyListeners();
  }

  /// 启动纯本地分钟级 Live Activity 状态监听（仅 iOS 有效）。
  void startLiveActivityWatcher() {
    if (kIsWeb || defaultTargetPlatform != TargetPlatform.iOS) return;
    _liveActivityTimer?.cancel();
    unawaited(syncLiveActivityNow());
    _liveActivityTimer = Timer.periodic(const Duration(minutes: 1), (_) {
      unawaited(syncLiveActivityNow());
    });
  }

  /// 进入后台时暂停分钟级监听：取消 Timer 并置空，
  /// 避免应用退到后台后仍反复触发 `Activity.request()`。
  void pauseLiveActivityWatcher() {
    _liveActivityTimer?.cancel();
    _liveActivityTimer = null;
  }

  /// 回到前台时恢复监听：复用 [startLiveActivityWatcher] 重建 Timer，
  /// 并立即同步一次，校准后台期间可能错过的上下课切换。
  void resumeLiveActivityWatcher() {
    startLiveActivityWatcher();
  }

  /// 根据当前课表与时间，自动执行 LiveActivityBridge.start / update / end。
  Future<void> syncLiveActivityNow() async {
    if (kIsWeb || defaultTargetPlatform != TargetPlatform.iOS) return;
    final now = DateTime.now();
    final adjMap = {for (final a in scheduleAdjustments) a.targetDate: a};
    final todayCourses =
        ScheduleAdjustments.resolveDayCourses(courses, now, adjMap)
          ..sort((a, b) {
            final pa = a.course.startPeriod > 0
                ? a.course.startPeriod
                : ((a.course.startSlot - 1) * 2 + 1);
            final pb = b.course.startPeriod > 0
                ? b.course.startPeriod
                : ((b.course.startSlot - 1) * 2 + 1);
            return pa.compareTo(pb);
          });

    if (todayCourses.isEmpty) {
      // 冷启动时内存态必为 null，但系统里可能还残留上次进程遗留的灵动岛，
      // 因此无条件清空本地状态并让原生侧清理全部 Activity。
      _activeLiveActivityKey = null;
      _activeLiveActivityInClass = false;
      await LiveActivityBridge.endCourseCountdown();
      return;
    }

    for (final resolved in todayCourses) {
      final c = resolved.course;
      final startPeriod = c.startPeriod > 0
          ? c.startPeriod
          : ((c.startSlot - 1) * 2 + 1);
      final endPeriod = c.endPeriod > 0
          ? c.endPeriod
          : (startPeriod + (c.slotSpan * 2) - 1);
      final startClock = ClassTimes.startTime(startPeriod);
      final endClock = ClassTimes.endTime(endPeriod);
      if (startClock == null || endClock == null) continue;

      final startDt = _parseTodayClock(now, startClock);
      final endDt = _parseTodayClock(now, endClock);
      if (startDt == null || endDt == null) continue;

      final room = [
        c.campus,
        c.room,
      ].where((s) => s.trim().isNotEmpty).join(' ');
      final key = '${now.year}-${now.month}-${now.day}|${c.name}|$startPeriod';

      // 1. 上课中：更新（或启动）为倒计时到下课时间
      if (!now.isBefore(startDt) && now.isBefore(endDt)) {
        if (_activeLiveActivityKey == key && _activeLiveActivityInClass) {
          return;
        }
        final ok = _activeLiveActivityKey == key
            ? await LiveActivityBridge.updateCourseCountdown(
                courseName: c.name,
                room: room.isEmpty ? '教室待定' : room,
                startClock: endClock,
                startTimestampMs: endDt.millisecondsSinceEpoch,
                isInClass: true,
              )
            : await LiveActivityBridge.startCourseCountdown(
                courseId: key,
                courseName: c.name,
                room: room.isEmpty ? '教室待定' : room,
                startClock: endClock,
                startTimestampMs: endDt.millisecondsSinceEpoch,
                isInClass: true,
              );
        if (ok) {
          _activeLiveActivityKey = key;
          _activeLiveActivityInClass = true;
        }
        return;
      }

      // 2. 课前 <= 30 分钟：自动开启课前倒计时
      final minsUntil = startDt.difference(now).inMinutes;
      if (minsUntil >= 0 && minsUntil <= 30) {
        if (_activeLiveActivityKey == key && !_activeLiveActivityInClass) {
          return;
        }
        final ok = await LiveActivityBridge.startCourseCountdown(
          courseId: key,
          courseName: c.name,
          room: room.isEmpty ? '教室待定' : room,
          startClock: startClock,
          startTimestampMs: startDt.millisecondsSinceEpoch,
          isInClass: false,
        );
        if (ok) {
          _activeLiveActivityKey = key;
          _activeLiveActivityInClass = false;
        }
        return;
      }
    }

    // 3. 当天课程已结束或暂无临近课程：清理 Live Activity
    // 同样不依赖内存标记：冷启动后内存必为 null，仍需清掉系统里的残留灵动岛。
    _activeLiveActivityKey = null;
    _activeLiveActivityInClass = false;
    await LiveActivityBridge.endCourseCountdown();
  }

  DateTime? _parseTodayClock(DateTime date, String clock) {
    final parts = clock.split(':');
    if (parts.length != 2) return null;
    final h = int.tryParse(parts[0]);
    final m = int.tryParse(parts[1]);
    if (h == null || m == null) return null;
    return DateTime(date.year, date.month, date.day, h, m);
  }

  @override
  void dispose() {
    _liveActivityTimer?.cancel();
    _parcelOpenRequests.close();
    super.dispose();
  }
}

/// 快递相关深链导航目标。
enum ParcelOpenTarget { home, codes }

/// 由 `campuspocket://parcel/...` 触发的页面打开请求。
class ParcelOpenRequest {
  final ParcelOpenTarget target;
  final String? provider;

  const ParcelOpenRequest({
    required this.target,
    this.provider,
  });
}
