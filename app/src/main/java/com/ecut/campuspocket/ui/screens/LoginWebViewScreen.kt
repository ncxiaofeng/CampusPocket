package com.ecut.campuspocket.ui.screens

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.net.Uri
import android.net.http.SslError
import android.webkit.CookieManager
import android.webkit.SslErrorHandler
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.ecut.campuspocket.AppContainer
import com.ecut.campuspocket.network.CampusEndpoints
import com.ecut.campuspocket.network.CasAutoLogin
import com.ecut.campuspocket.network.LoginTarget
import com.ecut.campuspocket.network.SessionRecoveryResult
import com.ecut.campuspocket.ui.components.WebViewDiagnostics
import com.ecut.campuspocket.ui.components.ZhihuishuWebViewPolicy
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 官方网页登录容器。
 *
 * 用户只在学校官方页面输入账号密码，App 不读取 DOM、不拦截按键，
 * 点击“完成登录”时才通过 CookieManager 取会话 Cookie 并加密保存。
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun LoginWebViewScreen(
    onBack: () -> Unit,
    target: LoginTarget = CampusEndpoints.JW_LOGIN
) {
    val repo = AppContainer.authRepository
    val recoveryManager = AppContainer.sessionRecoveryManager
    val scope = rememberCoroutineScope()
    val primaryHost = remember(target) { target.primaryHost }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var statusIsError by remember { mutableStateOf(false) }
    var isLoading by remember { mutableStateOf(true) }
    var saved by remember { mutableStateOf(false) }
    var autoCompleting by remember { mutableStateOf(false) }
    var autoLoginAttempted by remember(target.systemId) { mutableStateOf(false) }
    val webViewRef = remember { mutableStateOf<WebView?>(null) }
    // 仅 Debug 使用的脱敏 host 链：不含 path / query，ticket 不会进入日志。
    val redirectHosts = remember(target.systemId) { mutableListOf<String>() }

    fun flushCookies() {
        runCatching { CookieManager.getInstance().flush() }
    }

    fun recordRedirect(url: String) {
        if (!WebViewDiagnostics.isEnabled()) return
        val host = ZhihuishuWebViewPolicy.hostOf(url)
        if (host.isBlank()) return
        redirectHosts.add(host)
        WebViewDiagnostics.logRedirectChain("login", redirectHosts)
    }

    suspend fun preloadCookiesToWebView() {
        val manager = CookieManager.getInstance()
        manager.setAcceptCookie(true)
        val hosts = linkedSetOf(primaryHost, CampusEndpoints.CAS_HOST)
        if (target.systemId == CampusEndpoints.SYSTEM_CAS) {
            hosts += CasAutoLogin.ATRUST_CAS_HOST
            hosts += CasAutoLogin.ATRUST_PORTAL_HOST
        }
        target.extraCookieUrls.mapNotNullTo(hosts) { Uri.parse(it).host }
        hosts.filter { it.isNotBlank() }.forEach { host ->
            val rows = runCatching {
                repo.loadCookiesForHost(host)
            }.getOrDefault(emptyList())
            // CAS 域没有 CASTGC 时切勿注入残留的旧 route / JSESSIONID，否则首次提交登录会串节点回弹。
            if (host == CampusEndpoints.CAS_HOST &&
                rows.none { it.name.lowercase() in CampusEndpoints.CAS_TICKET_COOKIE_NAMES }
            ) {
                return@forEach
            }
            val scheme = when {
                host in target.httpsHosts -> "https"
                host.contains("authserver") ||
                    host.contains("atrust") ||
                    host.contains("libspace") -> "https"
                target.startUrl.startsWith("https://") -> "https"
                else -> "http"
            }
            rows.forEach { row ->
                val path = row.path.ifBlank { "/" }
                manager.setCookie(
                    "$scheme://$host$path",
                    "${row.name}=${row.value}; path=$path"
                )
            }
        }
        manager.flush()
    }

    // 开启了「自动登录」时，进入 CAS / 零信任 / 电费登录页先尝试后台无感完成，
    // 成功直接返回（或把新会话注入 WebView 自动落页），减少手动输密码。
    LaunchedEffect(target.systemId) {
        if (!target.rememberLogin || autoLoginAttempted || !recoveryManager.isAutoLoginReady()) {
            return@LaunchedEffect
        }
        autoLoginAttempted = true
        statusIsError = false
        statusMessage = "正在尝试后台自动登录…"
        val recovery = runCatching {
            when (target.systemId) {
                CampusEndpoints.SYSTEM_CAS ->
                    recoveryManager.recoverPortalSession(forceRetry = true)
                CampusEndpoints.SYSTEM_ELECTRICITY ->
                    recoveryManager.recoverElectricitySession(forceRetry = true)
                else ->
                    recoveryManager.recoverCasSession(forceRetry = true)
            }
        }.getOrElse {
            SessionRecoveryResult.Failed(it.message ?: "自动登录失败")
        }
        when (recovery) {
            is SessionRecoveryResult.AlreadyValid,
            is SessionRecoveryResult.AutoLoggedIn -> {
                if (target.systemId == CampusEndpoints.SYSTEM_CAS ||
                    target.systemId == CampusEndpoints.SYSTEM_CAS_MASTER
                ) {
                    saved = true
                    statusIsError = false
                    statusMessage = "已通过自动登录完成认证"
                    delay(600)
                    onBack()
                } else {
                    preloadCookiesToWebView()
                    flushCookies()
                    statusIsError = false
                    statusMessage = "已恢复统一认证，正在自动进入…"
                    webViewRef.value?.loadUrl(target.startUrl)
                }
            }
            is SessionRecoveryResult.Failed -> {
                statusIsError = true
                statusMessage = "自动登录暂停：${recovery.message}，请在下方手动登录"
            }
            is SessionRecoveryResult.NoCredentials -> {
                statusMessage = null
            }
        }
    }

    fun cookieNamesOf(raw: String): Set<String> = ZhihuishuWebViewPolicy.cookieNamesOf(raw)

    fun captureCookies(): Map<String, String> {
        val urls = linkedSetOf<String>()
        webViewRef.value?.url?.let(urls::add)
        urls.addAll(target.extraCookieUrls)
        // 智慧树会话分散在 passport / 学堂 / H5 视频 / 课程主页等子域，
        // 只有把所有相关域都采集一遍，落库后才不会出现「登录页有会话、学习页没会话」。
        if (target.systemId == CampusEndpoints.SYSTEM_ZHIHUISHU) {
            CampusEndpoints.ZHIHUISHU_HOSTS.forEach { urls.add("https://$it/") }
        }
        // 无论从哪个系统登录，都顺手把 CAS 主凭据（CASTGC）带回去。
        urls.add(CampusEndpoints.AUTH_SERVER_LOGIN_URL)

        val manager = CookieManager.getInstance()
        val result = LinkedHashMap<String, String>()
        urls.forEach { url ->
            val host = Uri.parse(url).host ?: return@forEach
            val raw = manager.getCookie(url)
            if (!raw.isNullOrBlank()) {
                val existing = result[host]
                result[host] = if (existing.isNullOrBlank()) raw else "$existing; $raw"
            }
        }
        // 超星学习通 Cookie 属于 .chaoxing.com 泛域，额外同步一份到根域 chaoxing.com，
        // 让 OkHttp 请求 mooc2-ans / mooc1-1 等任意子域时都能正确携带会话。
        if (target.systemId == CampusEndpoints.SYSTEM_CHAOXING) {
            val chaoxingMerged = result
                .filterKeys { it.endsWith(CampusEndpoints.CHAOXING_ROOT_DOMAIN, ignoreCase = true) }
                .values
                .filter { it.isNotBlank() }
                .joinToString("; ")
            if (chaoxingMerged.isNotBlank()) {
                result[CampusEndpoints.CHAOXING_ROOT_DOMAIN] = chaoxingMerged
            }
        }
        return result
    }

    fun hasReadyAutoCompleteSession(cookieByHost: Map<String, String>): Boolean {
        val allNames = cookieByHost.values.flatMap { cookieNamesOf(it) }.toSet()
        return when {
            target.systemId == CampusEndpoints.SYSTEM_CHAOXING ->
                allNames.any { it == "_uid" || it == "uid" } &&
                    allNames.any { it == "_d" || it == "vc3" || it == "uf" }
            target.requiredPrimaryCookie != null ->
                cookieNamesOf(cookieByHost[primaryHost].orEmpty())
                    .contains(target.requiredPrimaryCookie)
            target.requiredAnyCookieNames.isNotEmpty() ->
                allNames.any { it in target.requiredAnyCookieNames }
            else -> allNames.isNotEmpty()
        }
    }

    fun completeLogin() {
        if (saved) return
        // 采集前先落盘：部分子域 Cookie 可能还停留在内存 CookieStore。
        flushCookies()
        val cookieByHost = captureCookies()
        val primaryNames = cookieNamesOf(cookieByHost[primaryHost].orEmpty())
        val allNames = cookieByHost.values.flatMap { cookieNamesOf(it) }.toSet()
        val requiredPrimaryCookie = target.requiredPrimaryCookie
        val currentUrl = webViewRef.value?.url.orEmpty()
        val currentUri = runCatching { Uri.parse(currentUrl) }.getOrNull()
        val requiredPath = target.primaryPathPrefix.orEmpty()
        val onPrimaryPage = requiredPrimaryCookie == null || (
            currentUri != null &&
                currentUri.host == primaryHost &&
                (requiredPath.isEmpty() || currentUri.path.orEmpty().startsWith(requiredPath)) &&
                !currentUrl.contains("login_slogin") &&
                !currentUrl.contains("/authserver/")
            )
        val looksLoggedIn = when {
            requiredPrimaryCookie != null ->
                primaryNames.contains(requiredPrimaryCookie) && onPrimaryPage
            target.requiredAnyCookieNames.isNotEmpty() ->
                allNames.any { it in target.requiredAnyCookieNames }
            else ->
                allNames.any { it in setOf("castgc", "tgc", "jsessionid", "mod_auth_cas") }
        }
        if (cookieByHost.isEmpty() || !looksLoggedIn) {
            autoCompleting = false
            statusIsError = true
            statusMessage = if (requiredPrimaryCookie != null) {
                "尚未检测到${target.title}会话。请先完成登录并进入业务首页，再点击“完成登录”。"
            } else {
                "未检测到登录凭证。请先在页面中完成登录，再点击“完成登录”。"
            }
            return
        }
        statusIsError = false
        statusMessage = "正在加密保存…"
        scope.launch {
            val result = runCatching {
                repo.saveLoginCookies(
                    systemId = target.systemId,
                    primaryHost = primaryHost,
                    cookieByHost = cookieByHost,
                    pathByHost = buildMap {
                        put(
                            primaryHost,
                            when {
                                target.systemId == CampusEndpoints.SYSTEM_CAS_MASTER ->
                                    "/authserver"
                                primaryHost == "172.20.130.13" -> "/jwglxt"
                                primaryHost == "xgwx.ecut.edu.cn" -> "/app"
                                else -> "/"
                            }
                        )
                        putIfAbsent(CampusEndpoints.CAS_HOST, "/authserver")
                    }
                )
            }
            if (result.isSuccess) {
                // 登录任意系统都可能经过 CAS；只要出现 CASTGC，就更新一次主凭据。
                runCatching {
                    repo.saveCasMasterCookies(cookieByHost[CampusEndpoints.CAS_HOST].orEmpty())
                }
                if (primaryHost != CampusEndpoints.CAS_HOST) {
                    // 零信任代理域名（authserver-...atrust...）下拿到的 CASTGC 也镜像到 CAS 主域，
                    // 让“先登零信任”同样能一次性解锁电费 / 校园卡。
                    // 这里只取 ticket，主域的 route/JSESSIONID 由 fromCasHost=false 分支保留。
                    runCatching {
                        repo.saveCasMasterCookies(
                            cookieByHost[primaryHost].orEmpty(),
                            fromCasHost = false
                        )
                    }
                }
                if (target.clearWebViewCookiesAfterSave) {
                    // 凭证已写入 SQLCipher，清除 WebView 的明文 Cookie 副本。
                    val cookieManager = CookieManager.getInstance()
                    cookieManager.removeAllCookies(null)
                    cookieManager.flush()
                }
                saved = true
                statusMessage = "登录凭证已加密保存到本机"
                flushCookies()
                delay(900)
                onBack()
            } else {
                statusIsError = true
                statusMessage = "保存失败：${result.exceptionOrNull()?.message ?: "未知错误"}"
            }
        }
    }

    fun restartLogin() {
        val manager = CookieManager.getInstance()
        manager.removeAllCookies(null)
        manager.flush()
        val hosts = linkedSetOf(primaryHost)
        target.extraCookieUrls.mapNotNullTo(hosts) { Uri.parse(it).host }
        webViewRef.value?.url?.let { Uri.parse(it).host }?.let(hosts::add)
        scope.launch {
            runCatching { repo.clearSystem(target.systemId, hosts.filter { it.isNotBlank() }) }
        }
        saved = false
        statusMessage = null
        webViewRef.value?.loadUrl(target.startUrl)
    }

    /**
     * 智慧树登录完成调度：必须等学习域 `onPageFinished` 后再延迟二次校验。
     *
     * 绝不在 `onPageStarted`（302 途中）或刚离开 passport 时抢跳：
     * 学习域加载完成后服务端仍可能在 1s 内二次重定向回 passport，此时保存会话
     * 会把「票已消费、会话未建立」的中间态写进加密库，表现为反复登录。
     */
    fun scheduleZhihuishuAutoComplete(view: WebView?, finishedUrl: String?) {
        if (saved || autoCompleting) return
        val required = target.requiredAnyCookieNames
        if (!ZhihuishuWebViewPolicy.shouldCompleteLogin(
                finishedUrl.orEmpty(),
                captureCookies().values,
                required
            )
        ) {
            return
        }
        autoCompleting = true
        statusIsError = false
        statusMessage = "已进入智慧树学习页，正在校验并保存会话…"
        view?.postDelayed({
            val latestUrl = webViewRef.value?.url.orEmpty()
            val latestHost = ZhihuishuWebViewPolicy.hostOf(latestUrl)
            val stillReady = !saved &&
                ZhihuishuWebViewPolicy.isLearningHost(latestHost) &&
                ZhihuishuWebViewPolicy.shouldCompleteLogin(
                    latestUrl,
                    captureCookies().values,
                    required
                )
            if (stillReady) {
                completeLogin()
            } else {
                // 又被服务端重定向回 passport / 登录页：放弃本次自动完成，
                // 继续让 WebView 原生跟随跳转，绝不打断 302 链。
                autoCompleting = false
                statusMessage = null
            }
        }, 1200)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 4.dp, end = 10.dp, top = 8.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clickable(onClick = onBack),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "‹",
                    fontSize = 28.sp,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
            Text(
                text = target.title,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(start = 2.dp)
            )
            Spacer(Modifier.weight(1f))
            TextButton(
                onClick = { restartLogin() },
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp)
            ) {
                Text("重新登录", style = MaterialTheme.typography.labelMedium)
            }
            Spacer(Modifier.width(4.dp))
            Button(
                onClick = { completeLogin() },
                enabled = !saved,
                shape = RoundedCornerShape(12.dp),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                    horizontal = 12.dp,
                    vertical = 6.dp
                ),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary
                )
            ) {
                Text(
                    text = if (saved) "已保存" else "完成登录",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }

        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 6.dp),
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.08f)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Outlined.Lock,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(8.dp))
                Column {
                    Text(
                        text = "密码默认不在本地保存",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "登录在官方网页完成，App 默认只保存加密后的会话 Cookie；" +
                            "只有你在「自动登录」里主动开启，才会用 Keystore 加密保存账号密码。",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        if (target.helperText != null) {
            Text(
                text = target.helperText,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 4.dp)
            )
        }

        if (statusMessage != null) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 4.dp),
                shape = RoundedCornerShape(12.dp),
                color = if (statusIsError) {
                    MaterialTheme.colorScheme.errorContainer
                } else {
                    MaterialTheme.colorScheme.secondaryContainer
                }
            ) {
                Text(
                    text = statusMessage.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (statusIsError) {
                        MaterialTheme.colorScheme.onErrorContainer
                    } else {
                        MaterialTheme.colorScheme.onSecondaryContainer
                    },
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)
                )
            }
        }

        Box(Modifier.weight(1f)) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { context ->
                    val webView = WebView(context)
                    webView.layoutParams = android.view.ViewGroup.LayoutParams(
                        android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                        android.view.ViewGroup.LayoutParams.MATCH_PARENT
                    )
                    webView.settings.apply {
                        javaScriptEnabled = true
                        domStorageEnabled = true
                        // 智慧树 H5 会把登录态写入 WebSQL / IndexedDB，关闭 databaseEnabled 会反复掉登录。
                        databaseEnabled = true
                        useWideViewPort = true
                        loadWithOverviewMode = true
                        mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                        allowFileAccess = false
                        allowContentAccess = false
                        setSupportMultipleWindows(false)
                        cacheMode = WebSettings.LOAD_DEFAULT
                        userAgentString =
                            target.userAgent ?: CampusEndpoints.DESKTOP_USER_AGENT
                    }
                    // 显式开启第一方 + 第三方 Cookie：智慧树 passport 登录页与学习域
                    // 分属不同子域，仅 setAcceptCookie 会丢第三方上下文里的会话。
                    val cookieManager = CookieManager.getInstance()
                    cookieManager.setAcceptCookie(true)
                    cookieManager.setAcceptThirdPartyCookies(webView, true)
                    webView.webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(
                            view: WebView?,
                            request: WebResourceRequest?
                        ): Boolean {
                            val uri = request?.url ?: return false
                            val rawUrl = uri.toString()
                            val scheme = uri.scheme.orEmpty().lowercase()
                            recordRedirect(rawUrl)
                            val isHttp = scheme == "http" || scheme == "https"

                            // 智慧树登录链（passport -> 学堂 / H5 视频 / 课程主页）必然包含
                            // 一次性 CAS `ticket` 302。一律返回 false 交给 WebView 原生跟随：
                            // 手动 loadUrl 会丢失 Referer 并让 ticket 被消费两次，最终又被踢回登录页。
                            if (target.systemId == CampusEndpoints.SYSTEM_ZHIHUISHU) {
                                if (isHttp) flushCookies()
                                return false
                            }

                            // 其他平台只拦截真正的一次性 ticket：手动重放会让票据作废。
                            // 其余 http 跳转保持原有 https 升级行为，避免影响教务 / 零信任登录。
                            if (isHttp && ZhihuishuWebViewPolicy.isOneTimeTicketRedirect(rawUrl)) {
                                flushCookies()
                                return false
                            }

                            // 学校部分旧入口会把 CAS 302 到 http://authserver.ecut.edu.cn（80 端口返回 502 / ERR_EMPTY_RESPONSE），
                            // 仅对 GET 跳转自动升级为 https://，不干扰 POST 表单提交。
                            if (request.method.equals("GET", ignoreCase = true) &&
                                uri.scheme.equals("http", ignoreCase = true) &&
                                uri.host.orEmpty() in target.httpsHosts
                            ) {
                                flushCookies()
                                val upgraded = uri.buildUpon().scheme("https").build().toString()
                                view?.loadUrl(upgraded)
                                return true
                            }
                            return false
                        }

                        override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                            isLoading = true
                            if (WebViewDiagnostics.isEnabled()) {
                                val startedHost = ZhihuishuWebViewPolicy.hostOf(url.orEmpty())
                                if (startedHost.isNotBlank() && redirectHosts.lastOrNull() != startedHost) {
                                    redirectHosts.add(startedHost)
                                    WebViewDiagnostics.logRedirectChain("login", redirectHosts)
                                }
                            }
                        }

                        override fun onPageFinished(view: WebView?, url: String?) {
                            isLoading = false
                            // 学习页完成即落盘 Cookie：随后进入 studyvideoh5 / coursehome
                            // 等子域时才不会因为内存态未持久化而丢掉会话。
                            flushCookies()
                            val currentHost = Uri.parse(url.orEmpty()).host.orEmpty()
                            if (WebViewDiagnostics.isEnabled()) {
                                WebViewDiagnostics.logCookieKeys(
                                    "login",
                                    currentHost,
                                    runCatching {
                                        CookieManager.getInstance().getCookie("https://$currentHost/")
                                    }.getOrNull()
                                )
                            }
                            if (target.systemId == CampusEndpoints.SYSTEM_ZHIHUISHU) {
                                // 移动端 UA 下登录页本身就是 H5 布局，不再强改 viewport；
                                // 只隐藏 passport 背景视频，避免遮挡输入框。
                                view?.evaluateJavascript(ZHIHUISHU_PASSPORT_TIDY_SCRIPT, null)
                                // 只有真正落在学习域（非 passport）且会话有效时，
                                // 才延迟二次校验并保存，绝不在 302 中途抢跳。
                                scheduleZhihuishuAutoComplete(view, url)
                            } else if (currentHost in target.autoCompleteHosts &&
                                !saved &&
                                !autoCompleting &&
                                hasReadyAutoCompleteSession(captureCookies())
                            ) {
                                autoCompleting = true
                                statusIsError = false
                                statusMessage = "认证已完成，正在保存会话…"
                                view?.postDelayed({ completeLogin() }, 800)
                            }
                            // CAS 登录页默认勾选「一周内免登录」，让 CASTGC 尽量长期有效。
                            if (target.rememberLogin &&
                                url.orEmpty().contains("/authserver/login")
                            ) {
                                view?.evaluateJavascript(REMEMBER_ME_SCRIPT, null)
                            }
                            // 统一认证：已经离开 CAS 登录页且 CASTGC 出现，自动保存，
                            // 不必再让用户点“完成登录”。停在 CAS 页时不动，避免把失效凭据存回去。
                            if (target.systemId == CampusEndpoints.SYSTEM_CAS_MASTER &&
                                currentHost.isNotBlank() &&
                                currentHost != CampusEndpoints.CAS_HOST &&
                                !saved &&
                                !autoCompleting
                            ) {
                                val casRaw = CookieManager.getInstance()
                                    .getCookie(CampusEndpoints.AUTH_SERVER_LOGIN_URL)
                                    .orEmpty()
                                val hasTicket = cookieNamesOf(casRaw)
                                    .any { it in target.requiredAnyCookieNames }
                                if (hasTicket) {
                                    autoCompleting = true
                                    statusIsError = false
                                    statusMessage = "统一认证已完成，正在保存…"
                                    view?.postDelayed({ completeLogin() }, 500)
                                }
                            }
                        }

                        override fun onReceivedError(
                            view: WebView?,
                            request: WebResourceRequest?,
                            error: WebResourceError?
                        ) {
                            if (request?.isForMainFrame == true) {
                                isLoading = false
                                statusIsError = true
                                statusMessage =
                                    "网页加载失败：${error?.description ?: "网络错误"}"
                            }
                        }

                        override fun onReceivedHttpError(
                            view: WebView?,
                            request: WebResourceRequest?,
                            errorResponse: WebResourceResponse?
                        ) {
                            if (request?.isForMainFrame == true) {
                                val code = errorResponse?.statusCode ?: 0
                                if (code >= 400) {
                                    isLoading = false
                                    statusIsError = true
                                    statusMessage = "网页返回 HTTP $code，请稍后重试。"
                                }
                            }
                        }

                        override fun onReceivedSslError(
                            view: WebView?,
                            handler: SslErrorHandler?,
                            error: SslError?
                        ) {
                            handler?.cancel()
                            isLoading = false
                            statusIsError = true
                            statusMessage = "HTTPS 证书校验失败，已停止加载。"
                        }
                    }
                    webViewRef.value = webView
                    if (target.preloadStoredCookies) {
                        scope.launch {
                            preloadCookiesToWebView()
                            webView.loadUrl(target.startUrl)
                        }
                    } else {
                        webView.loadUrl(target.startUrl)
                    }
                    webView
                }
            )
            if (isLoading) {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter)
                        .height(2.dp)
                )
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            // 销毁前落盘，避免学习域会话只停留在内存 CookieStore。
            flushCookies()
            webViewRef.value?.apply {
                stopLoading()
                destroy()
            }
            webViewRef.value = null
        }
    }
}

/**
 * 移动端 passport 登录页清理脚本：只隐藏背景视频，不再改写 viewport。
 *
 * 旧实现把 viewport 固定为 `width=1200`，在移动端 UA 下会把 H5 登录页
 * 撑成桌面宽屏，输入框漂移到屏幕外，用户以为「登录没反应」。
 */
private const val ZHIHUISHU_PASSPORT_TIDY_SCRIPT = """
(function() {
  try {
    if (location.hostname.indexOf('passport.zhihuishu.com') === -1) return;
    var videos = document.querySelectorAll('video');
    for (var i = 0; i < videos.length; i++) { videos[i].style.display = 'none'; }
  } catch (e) {}
})();
"""

/**
 * Apereo CAS 的「一周内免登录」复选框。用户仍需自己输入账号密码，
 * App 只替他把这个官方选项勾上，以延长 CASTGC 的有效期。
 */
private const val REMEMBER_ME_SCRIPT = """
(function(){
  function tick(){
    try {
      var box = document.getElementById('rememberMe');
      if (!box) return;
      if (window.jQuery) {
        var jq = window.jQuery('#rememberMe');
        if (jq.length && typeof jq.iCheck === 'function') { jq.iCheck('check'); }
      }
      if (!box.checked) {
        box.checked = true;
        box.dispatchEvent(new Event('change', {bubbles: true}));
        box.dispatchEvent(new Event('ifChecked', {bubbles: true}));
      }
    } catch (e) {}
  }
  tick();
  setTimeout(tick, 500);
  setTimeout(tick, 1500);
})()
"""
