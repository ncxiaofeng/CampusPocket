package com.ecut.campuspocket.network

import com.ecut.campuspocket.data.SavedLoginCredentials
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

sealed interface SessionRecoveryResult {
    /** 本机会话仍然有效。 */
    data object AlreadyValid : SessionRecoveryResult

    /** 用保存的账号密码自动登录成功。 */
    data object AutoLoggedIn : SessionRecoveryResult

    /** 未开启自动登录或没有保存密码。 */
    data object NoCredentials : SessionRecoveryResult

    /** 尝试过自动登录但失败。 */
    data class Failed(val message: String) : SessionRecoveryResult
}

/** 自动登录开关与失败冷却的持久化读写（[com.ecut.campuspocket.data.AppPreferences] 实现）。 */
interface SessionRecoverySettings {
    var autoLoginEnabled: Boolean
    var autoLoginBlockedUntil: Long
}

/** 加密保存的账号密码读取（[com.ecut.campuspocket.data.CredentialVault] 实现）。 */
interface SessionRecoveryCredentials {
    val hasCredentials: Boolean
    suspend fun loadCredentials(): SavedLoginCredentials?
}

/** 零信任门户 / 教务代理的后台自动登录入口（[CasAutoLogin] 实现）。 */
interface PortalAutoLogin {
    suspend fun login(username: String, password: String): Result<Unit>
    suspend fun loginPortal(username: String, password: String): Result<Unit>
    suspend fun checkPortalSessionValid(): Boolean
    suspend fun primeJwProxySession(): Result<Unit>
}

/** CAS service 静默换票入口（[CasSsoManager] 实现）。 */
interface CasServiceSessions {
    suspend fun ensureServiceSession(serviceUrl: String): Boolean
}

/**
 * 统一认证与零信任门户的会话自愈：
 * 先试本机 CASTGC/门户会话，失败后按用户开关尝试加密保存的账号密码后台无感登录。
 */
class SessionRecoveryManager(
    private val ssoManager: CasServiceSessions,
    private val vault: SessionRecoveryCredentials,
    private val preferences: SessionRecoverySettings,
    private val autoLoginFactory: () -> PortalAutoLogin,
    private val electricityIndexUrlProvider: () -> String,
    private val clearHostCookies: suspend (String) -> Unit = {}
) {

    private val mutex = Mutex()
    private val proxyMutex = Mutex()

    fun isAutoLoginReady(): Boolean = preferences.autoLoginEnabled && vault.hasCredentials

    suspend fun recoverCasSession(forceRetry: Boolean = false): SessionRecoveryResult =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                if (ssoManager.ensureServiceSession(CampusEndpoints.EHALL_CARD_SERVICE_URL)) {
                    return@withLock SessionRecoveryResult.AlreadyValid
                }
                if (!preferences.autoLoginEnabled || !vault.hasCredentials) {
                    return@withLock SessionRecoveryResult.NoCredentials
                }
                val now = System.currentTimeMillis()
                if (!forceRetry && now < preferences.autoLoginBlockedUntil) {
                    return@withLock SessionRecoveryResult.Failed("自动登录刚刚失败，已暂停 3 分钟")
                }
                val credentials = vault.loadCredentials()
                    ?: return@withLock SessionRecoveryResult.Failed("本机保存的账号密码无法解密")
                autoLoginFactory().login(credentials.username, credentials.password).fold(
                    onSuccess = {
                        preferences.autoLoginBlockedUntil = 0L
                        SessionRecoveryResult.AutoLoggedIn
                    },
                    onFailure = {
                        preferences.autoLoginBlockedUntil = now + FAILURE_COOLDOWN_MS
                        SessionRecoveryResult.Failed(it.message ?: "自动登录失败")
                    }
                )
            }
        }

    /**
     * 零信任门户（atrust1.ecut.edu.cn）无感登录。
     *
     * 先检查本机门户会话是否依然有效；失效且开启自动登录时，后台走零信任 CAS 自动认证，
     * 成功后直接把门户 Cookie 落库，打开门户 WebView 时注入即可免输入密码。
     */
    suspend fun recoverPortalSession(forceRetry: Boolean = false): SessionRecoveryResult =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val autoLogin = autoLoginFactory()
                if (autoLogin.checkPortalSessionValid()) {
                    return@withLock SessionRecoveryResult.AlreadyValid
                }
                if (!preferences.autoLoginEnabled || !vault.hasCredentials) {
                    return@withLock SessionRecoveryResult.NoCredentials
                }
                val now = System.currentTimeMillis()
                if (!forceRetry && now < preferences.autoLoginBlockedUntil) {
                    return@withLock SessionRecoveryResult.Failed("自动登录刚刚失败，已暂停 3 分钟")
                }
                val credentials = vault.loadCredentials()
                    ?: return@withLock SessionRecoveryResult.Failed("本机保存的账号密码无法解密")
                autoLogin.loginPortal(credentials.username, credentials.password).fold(
                    onSuccess = {
                        preferences.autoLoginBlockedUntil = 0L
                        SessionRecoveryResult.AutoLoggedIn
                    },
                    onFailure = {
                        preferences.autoLoginBlockedUntil = now + FAILURE_COOLDOWN_MS
                        SessionRecoveryResult.Failed(it.message ?: "零信任门户自动登录失败")
                    }
                )
            }
        }

    /**
     * 校外教务代理（`172-20-130-13.atrust.ecut.edu.cn`）会话静默恢复。
     *
     * 先保活/自动登录零信任门户；门户就绪后立即后台请求教务代理 SSO 入口，
     * 把代理域 Cookie 持久化为 `SYSTEM_JW_PROXY`。门户或代理任一环节失败都会返回
     * [SessionRecoveryResult.Failed]，并遵循与手动自动登录一致的 3 分钟失败冷却。
     */
    suspend fun recoverJwProxySession(forceRetry: Boolean = false): SessionRecoveryResult =
        withContext(Dispatchers.IO) {
            val portalResult = recoverPortalSession(forceRetry = forceRetry)
            if (portalResult is SessionRecoveryResult.Failed ||
                portalResult is SessionRecoveryResult.NoCredentials
            ) {
                // 门户没有就绪时不要继续换教务代理票，否则只会把门户登录页 Cookie 误存成代理会话。
                return@withContext portalResult
            }
            proxyMutex.withLock {
                val now = System.currentTimeMillis()
                if (!forceRetry && now < preferences.autoLoginBlockedUntil) {
                    return@withLock SessionRecoveryResult.Failed("教务代理会话恢复刚刚失败，已暂停 3 分钟")
                }
                val primer = runCatching { autoLoginFactory().primeJwProxySession() }
                    .getOrElse { Result.failure(it) }
                primer.fold(
                    onSuccess = {
                        preferences.autoLoginBlockedUntil = 0L
                        SessionRecoveryResult.AutoLoggedIn
                    },
                    onFailure = {
                        preferences.autoLoginBlockedUntil = now + FAILURE_COOLDOWN_MS
                        SessionRecoveryResult.Failed(
                            it.message ?: "零信任教务代理会话建立失败"
                        )
                    }
                )
            }
        }

    /**
     * 校内教务直连专用：恢复 CAS 后立刻换一次正方教务会话。
     */
    suspend fun recoverJwDirectSession(forceRetry: Boolean = false): SessionRecoveryResult =
        withContext(Dispatchers.IO) {
            val casResult = recoverCasSession(forceRetry = forceRetry)
            if (casResult is SessionRecoveryResult.Failed ||
                casResult is SessionRecoveryResult.NoCredentials
            ) {
                return@withContext casResult
            }
            ssoManager.ensureServiceSession(CampusEndpoints.JW_SSO_URL)
            casResult
        }

    /**
     * 电费专用：先恢复 CAS，清掉可能损坏的旧 xgwx Cookie，再用 CAS 换一次 xgwx 会话。
     */
    suspend fun recoverElectricitySession(forceRetry: Boolean = false): SessionRecoveryResult =
        withContext(Dispatchers.IO) {
            val casResult = recoverCasSession(forceRetry = forceRetry)
            if (casResult is SessionRecoveryResult.Failed ||
                casResult is SessionRecoveryResult.NoCredentials
            ) {
                return@withContext casResult
            }
            val electricityUrl = runCatching { electricityIndexUrlProvider() }.getOrDefault("")
            if (electricityUrl.isNotBlank()) {
                runCatching { clearHostCookies("xgwx.ecut.edu.cn") }
                ssoManager.ensureServiceSession(electricityUrl)
            }
            casResult
        }

    companion object {
        private const val FAILURE_COOLDOWN_MS = 3 * 60 * 1000L
    }
}
