package com.ecut.campuspocket.network

import com.ecut.campuspocket.data.SavedLoginCredentials
import com.ecut.campuspocket.data.remote.jw.JwAdapter
import com.ecut.campuspocket.data.remote.jw.JwBaseUrl
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JwProxyRecoveryTest {

    private class FakeSettings(
        override var autoLoginEnabled: Boolean = true,
        override var autoLoginBlockedUntil: Long = 0L
    ) : SessionRecoverySettings

    private class FakeVault : SessionRecoveryCredentials {
        override val hasCredentials: Boolean = true
        override suspend fun loadCredentials(): SavedLoginCredentials =
            SavedLoginCredentials("20250001", "not-a-real-password")
    }

    private class FakeSso : CasServiceSessions {
        override suspend fun ensureServiceSession(serviceUrl: String): Boolean = true
    }

    private class FakeAutoLogin(
        var portalValid: Boolean = true,
        var loginPortalResult: Result<Unit> = Result.success(Unit),
        var primeResult: Result<Unit> = Result.success(Unit)
    ) : PortalAutoLogin {
        var loginPortalCalls = 0
        var primeCalls = 0
        var proxySaved = false

        override suspend fun login(username: String, password: String): Result<Unit> =
            Result.success(Unit)

        override suspend fun loginPortal(username: String, password: String): Result<Unit> {
            loginPortalCalls++
            return loginPortalResult
        }

        override suspend fun checkPortalSessionValid(): Boolean = portalValid

        override suspend fun primeJwProxySession(): Result<Unit> {
            primeCalls++
            return primeResult.onSuccess { proxySaved = true }
        }
    }

    private fun manager(
        autoLogin: FakeAutoLogin,
        settings: FakeSettings = FakeSettings()
    ): SessionRecoveryManager = SessionRecoveryManager(
        ssoManager = FakeSso(),
        vault = FakeVault(),
        preferences = settings,
        autoLoginFactory = { autoLogin },
        electricityIndexUrlProvider = { "" }
    )

    @Test
    fun `recovers portal then primes and persists jw proxy session`() = runBlocking {
        val auto = FakeAutoLogin(portalValid = true)
        val result = manager(auto).recoverJwProxySession()

        assertTrue(result is SessionRecoveryResult.AlreadyValid || result is SessionRecoveryResult.AutoLoggedIn)
        assertEquals(0, auto.loginPortalCalls)
        assertEquals(1, auto.primeCalls)
        assertTrue("代理会话应通过 primeJwProxySession 落库", auto.proxySaved)
    }

    @Test
    fun `portal failure stops before jw proxy ticket exchange and sets cooldown`() = runBlocking {
        val settings = FakeSettings()
        val auto = FakeAutoLogin(
            portalValid = false,
            loginPortalResult = Result.failure(IllegalStateException("需要二次验证，请手动登录一次"))
        )
        val before = System.currentTimeMillis()
        val result = manager(auto, settings).recoverJwProxySession()

        assertTrue(result is SessionRecoveryResult.Failed)
        assertTrue((result as SessionRecoveryResult.Failed).message.contains("二次验证"))
        assertEquals(0, auto.primeCalls)
        assertTrue(settings.autoLoginBlockedUntil >= before + 3 * 60 * 1000L - 1)
    }

    @Test
    fun `proxy failure enters cooldown and skips repeated priming`() = runBlocking {
        val settings = FakeSettings()
        val auto = FakeAutoLogin(
            primeResult = Result.failure(IllegalStateException("需要图形验证码，请手动登录一次"))
        )
        val recovery = manager(auto, settings)

        val first = recovery.recoverJwProxySession()
        assertTrue(first is SessionRecoveryResult.Failed)
        assertTrue((first as SessionRecoveryResult.Failed).message.contains("图形验证码"))
        assertEquals(1, auto.primeCalls)
        val blockedUntil = settings.autoLoginBlockedUntil
        assertTrue(blockedUntil > System.currentTimeMillis())

        val second = recovery.recoverJwProxySession()
        assertTrue(second is SessionRecoveryResult.Failed)
        assertTrue((second as SessionRecoveryResult.Failed).message.contains("暂停"))
        assertEquals("冷却期内不应再次请求代理换票", 1, auto.primeCalls)
        assertEquals(blockedUntil, settings.autoLoginBlockedUntil)
    }

    @Test
    fun `successful proxy recovery clears previous cooldown`() = runBlocking {
        val settings = FakeSettings(autoLoginBlockedUntil = System.currentTimeMillis() + 60_000L)
        val auto = FakeAutoLogin(portalValid = true)
        val result = manager(auto, settings).recoverJwProxySession(forceRetry = true)

        assertNotNull(result)
        assertEquals(1, auto.primeCalls)
        assertEquals(0L, settings.autoLoginBlockedUntil)
    }

    @Test
    fun `jw adapter retries once after proxy self heal and then succeeds`() = runBlocking {
        var providerCalls = 0
        var recoveries = 0
        val client = jsonClient {
            """{"items":[{"bfzcj":"90","kcmc":"高等数学","xf":"4","jd":"4.0"}]}"""
        }
        val adapter = JwAdapter(
            client = client,
            proxySessionRecovery = {
                recoveries++
                true
            },
            baseUrlsProvider = {
                providerCalls++
                if (providerCalls == 1) throw ProxySessionRequiredException()
                listOf(JwBaseUrl(CampusEndpoints.JW_PROXY_BASE_URL, isProxy = true))
            }
        )

        val grades = adapter.fetchGrades()

        assertEquals(1, grades.size)
        assertEquals("高等数学", grades.first().courseName)
        assertEquals(1, recoveries)
        assertEquals(2, providerCalls)
    }

    @Test
    fun `jw adapter heals expired proxy session from html login response with one retry`() = runBlocking {
        var requestCalls = 0
        var recoveries = 0
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                requestCalls++
                val body = if (requestCalls == 1) {
                    "<html><body>authserver/login</body></html>"
                } else {
                    """{"items":[{"bfzcj":"85","kcmc":"线性代数","xf":"3","jd":"3.5"}]}"""
                }
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(body.toResponseBody("text/html".toMediaType()))
                    .build()
            }
            .build()
        val adapter = JwAdapter(
            client = client,
            proxySessionRecovery = {
                recoveries++
                true
            },
            baseUrlsProvider = {
                listOf(JwBaseUrl(CampusEndpoints.JW_PROXY_BASE_URL, isProxy = true))
            }
        )

        val grades = adapter.fetchGrades()

        assertEquals(1, grades.size)
        assertEquals("线性代数", grades.first().courseName)
        assertEquals(1, recoveries)
        assertEquals(2, requestCalls)
    }

    @Test
    fun `jw adapter never retries more than once when recovery keeps returning true`() = runBlocking {
        var providerCalls = 0
        var recoveries = 0
        val adapter = JwAdapter(
            client = OkHttpClient(),
            proxySessionRecovery = {
                recoveries++
                true
            },
            baseUrlsProvider = {
                providerCalls++
                throw ProxySessionRequiredException()
            }
        )

        val error = runCatching { adapter.fetchGrades() }.exceptionOrNull()

        assertTrue(error is ProxySessionRequiredException)
        assertEquals("单次请求最多自愈重试 1 次", 1, recoveries)
        assertEquals("首轮请求 + 1 次重试", 2, providerCalls)
    }

    private fun jsonClient(body: () -> String): OkHttpClient =
        OkHttpClient.Builder()
            .addInterceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(body().toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()
}
