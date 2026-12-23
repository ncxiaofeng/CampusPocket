package com.ecut.campuspocket

import android.content.Context
import com.ecut.campuspocket.data.ai.AiConfigStore
import com.ecut.campuspocket.data.ai.AiScheduleParserClient
import com.ecut.campuspocket.data.AppPreferences
import com.ecut.campuspocket.data.CredentialVault
import com.ecut.campuspocket.data.RuntimeConfigStore
import com.ecut.campuspocket.data.claim.AndroidClaimDeviceKeyStore
import com.ecut.campuspocket.data.claim.ClaimSessionStore
import com.ecut.campuspocket.data.claim.CpClaimV2Client
import com.ecut.campuspocket.data.claim.DEFAULT_CLAIM_BASE_URL
import com.ecut.campuspocket.data.claim.OkHttpClaimTransport
import com.ecut.campuspocket.data.local.CampusDatabase
import com.ecut.campuspocket.data.parcel.ParcelApiConfigStore
import com.ecut.campuspocket.data.parcel.ParcelPreferences
import com.ecut.campuspocket.data.parcel.ParcelRepository
import com.ecut.campuspocket.data.parcel.ParcelRules
import com.ecut.campuspocket.data.parcel.ParcelRulesConfig
import com.ecut.campuspocket.data.parcel.ParcelTrackingClient
import com.ecut.campuspocket.data.location.DeviceLocationProvider
import com.ecut.campuspocket.data.remote.ElectricitySource
import com.ecut.campuspocket.data.remote.chaoxing.ChaoxingClient
import com.ecut.campuspocket.data.remote.electricity.XgwxElectricityClient
import com.ecut.campuspocket.data.remote.card.CampusCardClient
import com.ecut.campuspocket.data.remote.huilife.HuiLifeClient
import com.ecut.campuspocket.data.remote.jw.JwAdapter
import com.ecut.campuspocket.data.remote.jw.JwBaseUrl
import com.ecut.campuspocket.data.remote.library.LibrarySeatClient
import com.ecut.campuspocket.data.remote.ujing.UjingClient
import com.ecut.campuspocket.data.remote.weather.WeatherClient
import com.ecut.campuspocket.data.repository.AuthRepository
import com.ecut.campuspocket.data.repository.ChaoxingRepository
import com.ecut.campuspocket.data.repository.ElectricityRepository
import com.ecut.campuspocket.data.repository.ExamRepository
import com.ecut.campuspocket.data.repository.GradeRepository
import com.ecut.campuspocket.data.repository.HuiLifeRepository
import com.ecut.campuspocket.data.repository.JwSyncManager
import com.ecut.campuspocket.data.repository.ScheduleRepository
import com.ecut.campuspocket.data.repository.UjingRepository
import com.ecut.campuspocket.data.repository.XgwxElectricityRepository
import com.ecut.campuspocket.data.repository.ZhihuishuRepository
import com.ecut.campuspocket.data.running.CampusRunRemoteSource
import com.ecut.campuspocket.data.running.CampusRunRepository
import com.ecut.campuspocket.data.schedule.ScheduleAdjustmentStore
import com.ecut.campuspocket.network.CampusCookieJar
import com.ecut.campuspocket.network.CampusEndpoints
import com.ecut.campuspocket.network.CampusNetworkState
import com.ecut.campuspocket.network.CampusNetworkStatus
import com.ecut.campuspocket.network.CasAutoLogin
import com.ecut.campuspocket.network.CasSsoManager
import com.ecut.campuspocket.network.ProxySessionRequiredException
import com.ecut.campuspocket.network.SessionExpiredInterceptor
import com.ecut.campuspocket.network.SessionRecoveryManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * 极简手工依赖容器；纯本地应用不需要引入 DI 框架。
 */
object AppContainer {

    @Volatile
    private var appContext: Context? = null

    fun init(context: Context) {
        if (appContext == null) {
            appContext = context.applicationContext
        }
    }

    val applicationContext: Context
        get() = requireContext()

    /** 进程级协程域：WebView 页面关闭后仍能完成 Cookie 落库。 */
    val appScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private fun requireContext(): Context =
        appContext ?: error("AppContainer 尚未初始化")

    val preferences: AppPreferences by lazy {
        AppPreferences(requireContext())
    }

    val credentialVault: CredentialVault by lazy {
        CredentialVault(requireContext())
    }

    /**
     * 可选 AI（BYOK）配置：Base URL / 模型名 / 开关存 SharedPreferences，
     * API Key 用 Android Keystore AES-GCM 加密存储；绝不内置公共 Key。
     */
    val aiConfigStore: AiConfigStore by lazy {
        AiConfigStore(requireContext())
    }

    /**
     * 可选 AI 识别客户端：复用不带学校 Cookie 的连接池，短超时 25 秒，
     * 未配置 Key 或请求失败时由界面自动回退本地规则 / 离线 OCR。
     */
    val aiScheduleParserClient: AiScheduleParserClient by lazy {
        AiScheduleParserClient(
            client = baseHttpClient.newBuilder()
                .cookieJar(okhttp3.CookieJar.NO_COOKIES)
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(25, TimeUnit.SECONDS)
                .writeTimeout(25, TimeUnit.SECONDS)
                .callTimeout(25, TimeUnit.SECONDS)
                .build(),
            configSource = {
                runCatching { aiConfigStore.callConfig() }.getOrNull()
            }
        )
    }

    /** 电费 operatorPwd / U净 HMAC / 慧生活设备盐，运行期配置并加密保存。 */
    val runtimeConfig: RuntimeConfigStore by lazy {
        RuntimeConfigStore(requireContext())
    }

    /**
     * `cp_claim` v2 设备签名密钥：优先 Android Keystore 内的 EC P-256 私钥，
     * 不可用时降级为「Keystore AES 加密后存 SharedPreferences」的软件密钥。
     */
    val claimDeviceKey: AndroidClaimDeviceKeyStore by lazy {
        AndroidClaimDeviceKeyStore(requireContext())
    }

    /** 本次领取会话（临时 ECDH 私钥只存内存，进程结束即失效）。 */
    val claimSessionStore: ClaimSessionStore = ClaimSessionStore()

    /**
     * 官网安全领取客户端：只走 `/api/claim/init` 与 `/api/claim/fetch`，
     * 不携带校内 Cookie、不跟随重定向、不调用任何 DELETE 销毁接口。
     */
    val claimClient: CpClaimV2Client by lazy {
        CpClaimV2Client(
            transport = OkHttpClaimTransport(
                baseHttpClient.newBuilder()
                    .cookieJar(okhttp3.CookieJar.NO_COOKIES)
                    .followRedirects(false)
                    .followSslRedirects(false)
                    .build()
            ),
            deviceKey = claimDeviceKey,
            baseUrl = DEFAULT_CLAIM_BASE_URL,
            platform = "android"
        )
    }

    val database: CampusDatabase by lazy {
        CampusDatabase.create(requireContext())
    }

    val authRepository: AuthRepository by lazy {
        AuthRepository(
            authDao = database.authDao(),
            cookieDao = database.cookieDao(),
            electricityDao = database.electricityDao(),
            courseDao = database.courseDao(),
            gradeDao = database.gradeDao(),
            examDao = database.examDao()
        )
    }

    /**
     * 电费数据源。真实接口接入前为 null，Worker 不会启动。
     */
    @Volatile
    var electricitySource: ElectricitySource? = null

    val scheduleRepository: ScheduleRepository by lazy {
        ScheduleRepository(database.courseDao())
    }

    val scheduleAdjustments: ScheduleAdjustmentStore by lazy {
        ScheduleAdjustmentStore(requireContext())
    }

    /**
     * 校园跑**只读**远端数据源扩展口（预留闪动校园协议）。
     *
     * 拿到协议后把实现注入这里即可启用只读同步；当前为 null，
     * [CampusRunRepository.syncFromRemote] 会安全返回「尚未接入」提示。
     * 这里刻意只暴露只读入口：App 不提供、也不会接入任何自动打卡 / 代跑 / 写回第三方服务器的能力。
     */
    @Volatile
    var campusRunRemoteSource: CampusRunRemoteSource? = null

    /**
     * 校园跑（阳光跑）本地进度卡仓库。
     *
     * 数据全部落在独立 SharedPreferences（JSON），不进 Room、不改数据库版本，
     * 因此与教务 / 电费等业务数据完全隔离，升级也不会触发迁移。
     *
     * 远端数据源用 provider 形式晚绑定：将来注入 [campusRunRemoteSource] 后，
     * 下一次只读同步立刻生效，无需重建仓库。
     */
    val campusRunRepository: CampusRunRepository by lazy {
        // 具名传参：`remoteSourceProvider` 不是最后一个参数，
        // 用尾随 lambda 会被编译器绑定到 `now: () -> Long` 上。
        CampusRunRepository(
            context = requireContext(),
            remoteSourceProvider = { campusRunRemoteSource }
        )
    }

    val electricityRepository: ElectricityRepository by lazy {
        ElectricityRepository(database.electricityDao())
    }

    val gradeRepository: GradeRepository by lazy {
        GradeRepository(database.gradeDao())
    }

    val examRepository: ExamRepository by lazy {
        ExamRepository(database.examDao())
    }

    val xgwxElectricityClient: XgwxElectricityClient by lazy {
        // 宿舍缴费过期时会 302 到 CAS；允许跟随重定向，用本地 CASTGC 自动换票，必要时触发自动登录。
        XgwxElectricityClient(
            client = baseHttpClient,
            ssoManager = casSsoManager,
            operatorPwdProvider = { runtimeConfig.get().electricityOperatorPwd },
            clearSessionCookies = { authRepository.clearCookiesForHost("xgwx.ecut.edu.cn") },
            onSessionRecovery = {
                val res = sessionRecoveryManager.recoverElectricitySession()
                res is com.ecut.campuspocket.network.SessionRecoveryResult.AlreadyValid ||
                    res is com.ecut.campuspocket.network.SessionRecoveryResult.AutoLoggedIn
            }
        )
    }

    val xgwxElectricityRepository: XgwxElectricityRepository by lazy {
        XgwxElectricityRepository(xgwxElectricityClient, electricityRepository)
    }

    val baseHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .cookieJar(CampusCookieJar(database.authDao(), database.cookieDao()))
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    /**
     * 需要统一认证的请求使用这个客户端，会话过期会抛 SessionExpiredException。
     */
    val casHttpClient: OkHttpClient by lazy {
        baseHttpClient.newBuilder()
            .followRedirects(false)
            .followSslRedirects(false)
            .addInterceptor(SessionExpiredInterceptor())
            .build()
    }

    /**
     * CAS 单点登录：CASTGC 是唯一的“总凭证”，
     * 教务 / 电费 / 办事大厅 / 一卡通各自过期时都从这里静默换票。
     */
    val casSsoManager: CasSsoManager by lazy {
        CasSsoManager(authRepository, baseHttpClient)
    }

    val casAutoLogin: CasAutoLogin by lazy {
        CasAutoLogin(baseHttpClient, authRepository)
    }

    val sessionRecoveryManager: SessionRecoveryManager by lazy {
        SessionRecoveryManager(
            ssoManager = casSsoManager,
            vault = credentialVault,
            preferences = preferences,
            autoLoginFactory = { casAutoLogin },
            electricityIndexUrlProvider = {
                val pwd = runtimeConfig.get().electricityOperatorPwd
                if (pwd.isBlank()) "" else CampusEndpoints.electricityIndexUrl(pwd)
            },
            clearHostCookies = { host -> authRepository.clearCookiesForHost(host) }
        )
    }

    val jwAdapter: JwAdapter by lazy {
        JwAdapter(
            client = casHttpClient,
            ssoManager = casSsoManager,
            sessionRecovery = {
                val res = sessionRecoveryManager.recoverJwDirectSession()
                res is com.ecut.campuspocket.network.SessionRecoveryResult.AlreadyValid ||
                    res is com.ecut.campuspocket.network.SessionRecoveryResult.AutoLoggedIn
            },
            proxySessionRecovery = {
                // 仅在「校外 + 已开启自动登录」时后台恢复零信任门户与教务代理，
                // 成功后 JwAdapter 会重试当前请求一次；失败按既有冷却回退手动引导。
                val state = CampusNetworkStatus.state.value
                if (state !is CampusNetworkState.OnCampus &&
                    sessionRecoveryManager.isAutoLoginReady()
                ) {
                    val res = sessionRecoveryManager.recoverJwProxySession()
                    res is com.ecut.campuspocket.network.SessionRecoveryResult.AlreadyValid ||
                        res is com.ecut.campuspocket.network.SessionRecoveryResult.AutoLoggedIn
                } else {
                    false
                }
            }
        ) {
            val state = CampusNetworkStatus.state.value
            val proxyCredential = authRepository.getCredential(CampusEndpoints.SYSTEM_JW_PROXY)
            // 只有落在教务代理域名上的会话才可用；门户主页 atrust1 的 Cookie 不算。
            val proxyReady = proxyCredential?.domain == CampusEndpoints.JW_PROXY_HOST
            val direct = JwBaseUrl(CampusEndpoints.JW_BASE_URL, isProxy = false)
            val proxy = JwBaseUrl(CampusEndpoints.JW_PROXY_BASE_URL, isProxy = true)
            when {
                // 校内（含共享校园网的热点）：优先直连；若直连遇连接重置等网络故障且已有 HTTPS 代理会话，自动回退代理。
                state is CampusNetworkState.OnCampus ->
                    if (proxyReady) listOf(direct, proxy) else listOf(direct)
                // 明确校外：只走代理；没有代理会话就给出可操作提示。
                state is CampusNetworkState.OffCampus -> {
                    if (proxyReady) listOf(proxy) else throw ProxySessionRequiredException()
                }
                // 检测中/未知：有代理会话时先代理再直连，否则按校内直连尝试。
                proxyReady -> listOf(proxy, direct)
                else -> listOf(direct)
            }
        }
    }

    val librarySeatClient: LibrarySeatClient by lazy {
        LibrarySeatClient(baseHttpClient, CampusEndpoints.LIBRARY_BASE_URL)
    }

    val campusCardClient: CampusCardClient by lazy {
        CampusCardClient(
            client = baseHttpClient,
            ssoManager = casSsoManager,
            sessionRecovery = {
                val res = sessionRecoveryManager.recoverCasSession()
                res is com.ecut.campuspocket.network.SessionRecoveryResult.AlreadyValid ||
                    res is com.ecut.campuspocket.network.SessionRecoveryResult.AutoLoggedIn
            }
        )
    }

    /**
     * 公开天气接口，不需要登录态；复用同一个 OkHttp 连接池。
     *
     * 三层免 Key 兜底（nmc.cn → MET Norway → Open-Meteo）+ 缓存先行，
     * 需要 Context 才能把缓存落盘（首屏冷启动秒开）并使用 Geocoder 反查站号；
     * versionName 用于 MET Norway 要求的可识别 User-Agent。
     */
    val weatherClient: WeatherClient by lazy {
        WeatherClient(
            client = baseHttpClient,
            context = requireContext(),
            versionName = BuildConfig.VERSION_NAME
        )
    }

    /** 原生 LocationManager 定位，用于让天气使用设备实际位置。 */
    val deviceLocationProvider: DeviceLocationProvider by lazy {
        DeviceLocationProvider(requireContext())
    }

    val ujingClient: UjingClient by lazy {
        UjingClient(
            client = baseHttpClient,
            hmacKeyProvider = { runtimeConfig.get().ujingHmacKey }
        )
    }

    val ujingRepository: UjingRepository by lazy {
        UjingRepository(database.authDao(), ujingClient)
    }

    val chaoxingClient: ChaoxingClient by lazy {
        ChaoxingClient(baseHttpClient, authRepository, preferences)
    }

    val chaoxingRepository: ChaoxingRepository by lazy {
        ChaoxingRepository(chaoxingClient, authRepository, preferences)
    }

    val zhihuishuRepository: ZhihuishuRepository by lazy {
        ZhihuishuRepository(authRepository, requireContext())
    }

    val huiLifeClient: HuiLifeClient by lazy {
        HuiLifeClient(
            client = baseHttpClient,
            appSignSaltProvider = { runtimeConfig.get().huilifeAppSignSalt }
        )
    }

    val huiLifeRepository: HuiLifeRepository by lazy {
        HuiLifeRepository(huiLifeClient, authRepository, preferences)
    }

    val jwSyncManager: JwSyncManager by lazy {
        JwSyncManager(jwAdapter, scheduleRepository, gradeRepository, examRepository)
    }

    // ------------------------------------------------------------------
    // 快递取件聚合引擎（v6）
    // ------------------------------------------------------------------

    /**
     * 快递模块独立偏好：常用手机后 4 位 / 自定义驿站别名 / 拼多多打开模式 / 规则覆盖文本。
     * 存放在独立 SharedPreferences 文件，**不随教务退出登录清理**（AuthRepository 不感知它）。
     */
    val parcelPreferences: ParcelPreferences by lazy {
        ParcelPreferences(requireContext())
    }

    /** assets 内置规则 + 用户覆盖文本（覆盖损坏自动回退 assets 原件）。 */
    val parcelRules: ParcelRules by lazy {
        ParcelRulesConfig.load(requireContext(), parcelPreferences.rulesOverrideJson)
    }

    /**
     * 可选 BYOK 快递查单 API 配置（Keystore AES-GCM 加密保存 AppKey / AppCode）。
     * 默认 NONE；不配置时完全不影响百度快递 / 快递 100 网页查单。
     */
    val parcelApiConfigStore: ParcelApiConfigStore by lazy {
        ParcelApiConfigStore(requireContext())
    }

    /** 纯本地多源查单客户端：配置了 BYOK 时优先走用户自己的快递鸟 / 阿里云接口。 */
    val parcelTrackingClient: ParcelTrackingClient by lazy {
        ParcelTrackingClient(
            client = baseHttpClient,
            rules = parcelRules,
            apiConfigProvider = { parcelApiConfigStore.loadConfig() }
        )
    }

    /**
     * 快递取件聚合仓库（懒加载）。
     *
     * - 数据落 Room `parcels` 表（v6 显式迁移，不动课表 / 登录态 / 电费数据）；
     * - 规则 provider 每次读取当前覆盖文本，仓库内按覆盖文本缓存并在变化时热重建解析器 / 查单客户端；
     * - 本工作包不注册 NotificationListenerService / 不写 UI，后续工作包直接复用本仓库。
     */
    val parcelRepository: ParcelRepository by lazy {
        ParcelRepository(
            dao = database.parcelDao(),
            rulesProvider = {
                ParcelRulesConfig.load(requireContext(), parcelPreferences.rulesOverrideJson)
            },
            trackingClient = parcelTrackingClient,
            preferences = parcelPreferences
        )
    }
}
