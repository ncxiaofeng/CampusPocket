package com.ecut.campuspocket.ui.components

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.ecut.campuspocket.AppContainer
import com.ecut.campuspocket.network.CampusEndpoints
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 公共网课 WebView 容器组件（保留现有 CampusWebPageScreen 不动，供新平台安全复用）。
 *
 * 封装能力：
 * 1. 加密库 Cookie 预注入；
 * 2. 顶部栏 + 加载进度条 + 自定义右侧操作插槽；
 * 3. `BackHandler` 优先执行 `webView.goBack()`，无可回退页面时退出；
 * 4. `onPageFinished` 自动执行 `jsScripts`（支持穿透同源 iframe）；
 * 5. `DisposableEffect` 严格销毁 WebView，防止视频在后台继续播放或内存泄漏。
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun BaseCourseWebScreen(
    title: String,
    url: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    cookieHosts: List<String> = emptyList(),
    userAgent: String = CampusEndpoints.DESKTOP_USER_AGENT,
    jsScriptsOnPageFinished: List<String> = emptyList(),
    clearCookiesOnDispose: Boolean = false,
    onWebViewReady: (WebView) -> Unit = {},
    onPageFinishedCallback: ((WebView) -> Unit)? = null,
    bottomBar: @Composable (WebView?) -> Unit = {},
    actions: @Composable RowScope.(WebView?) -> Unit = {}
) {
    var cookiesReady by remember(url) { mutableStateOf(cookieHosts.isEmpty()) }
    var progress by remember(url) { mutableIntStateOf(0) }
    var isLoading by remember(url) { mutableStateOf(true) }
    var canGoBack by remember { mutableStateOf(false) }
    val webViewHolder = remember { mutableStateOf<WebView?>(null) }
    // 仅 Debug 构建使用的脱敏 host 链，不包含 path / query（ticket 不会落日志）。
    val redirectHosts = remember(url) { mutableListOf<String>() }

    // AndroidView 的 factory 只在首次组合时执行一次，闭包会永久捕获那一刻的入参。
    // 用 rememberUpdatedState 转发到最新值，保证页面切换后 onPageFinished 仍执行最新脚本/回调。
    val latestJsScripts by rememberUpdatedState(jsScriptsOnPageFinished)
    val latestOnPageFinished by rememberUpdatedState(onPageFinishedCallback)

    // 预注入加密数据库里的平台 Cookie
    LaunchedEffect(url, cookieHosts) {
        if (cookieHosts.isEmpty()) {
            cookiesReady = true
            return@LaunchedEffect
        }
        withContext(Dispatchers.IO) {
            val cm = CookieManager.getInstance()
            cm.setAcceptCookie(true)
            val repo = AppContainer.authRepository
            for (host in cookieHosts) {
                val rows = runCatching { repo.loadCookiesForHost(host) }.getOrDefault(emptyList())
                for (c in rows) {
                    val cleanDomain = c.domain.trimStart('.').ifBlank { host }
                    val domainAttr = if (c.domain.startsWith(".")) "; Domain=${c.domain}" else ""
                    val header = "${c.name}=${c.value}; Path=${c.path.ifBlank { "/" }}$domainAttr"
                    cm.setCookie("https://$cleanDomain", header)
                }
            }
            cm.flush()
        }
        cookiesReady = true
    }

    // 优先拦截系统返回键，执行 WebView 内部后退
    BackHandler {
        val wv = webViewHolder.value
        if (wv != null && wv.canGoBack()) {
            wv.goBack()
        } else {
            onBack()
        }
    }

    // 严格释放 WebView 资源，防止视频后台偷跑或内存泄漏。
    // 顺序不可调整：先停播放与加载，再解绑客户端，最后从父容器摘下并 destroy()，
    // 否则会触发 "WebView.destroy() called while still attached"。
    DisposableEffect(Unit) {
        onDispose {
            // 销毁前先落盘：学习页会话若只存在于内存 CookieStore，子域跳转/重启后会丢失，
            // 表现为重新打开学堂又被踢回 passport 登录页。
            runCatching { CookieManager.getInstance().flush() }
            webViewHolder.value?.let { wv ->
                runCatching { wv.onPause() }
                runCatching { wv.stopLoading() }
                runCatching { wv.loadUrl("about:blank") }
                runCatching { wv.clearHistory() }
                runCatching { wv.webChromeClient = null }
                runCatching { wv.webViewClient = WebViewClient() }
                runCatching { (wv.parent as? ViewGroup)?.removeView(wv) }
                runCatching { wv.removeAllViews() }
                runCatching { wv.destroy() }
            }
            webViewHolder.value = null
            if (clearCookiesOnDispose) {
                CookieManager.getInstance().removeSessionCookies(null)
            }
        }
    }

    // 跟随宿主生命周期暂停/恢复 WebView，避免页面不可见时音频继续播放。
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        webViewHolder.value?.onResume()
    }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
        webViewHolder.value?.onPause()
    }

    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()

    Column(modifier = modifier.fillMaxSize()) {
        Surface(
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
            tonalElevation = 2.dp
        ) {
            Column(modifier = Modifier.padding(top = statusBarTop)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = {
                                val wv = webViewHolder.value
                                if (wv != null && wv.canGoBack()) {
                                    wv.goBack()
                                } else {
                                    onBack()
                                }
                            }
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "返回"
                            )
                        }
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        actions(webViewHolder.value)
                    }
                }
                if (isLoading && progress in 1..99) {
                    LinearProgressIndicator(
                        progress = { progress / 100f },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(2.dp)
                    )
                } else if (isLoading) {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(2.dp)
                    )
                }
            }
        }

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            if (cookiesReady) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        WebView(ctx).apply {
                            layoutParams = ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT
                            )
                            settings.apply {
                                javaScriptEnabled = true
                                domStorageEnabled = true
                                // 智慧树 H5 学习页会把登录态/播放进度写 IndexedDB 与 WebSQL，
                                // 关掉 databaseEnabled 会导致刷新后重新登录。
                                databaseEnabled = true
                                mediaPlaybackRequiresUserGesture = false
                                useWideViewPort = true
                                loadWithOverviewMode = true
                                setSupportZoom(true)
                                builtInZoomControls = true
                                displayZoomControls = false
                                mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                                userAgentString = userAgent
                            }
                            // 显式开启第一方 + 第三方 Cookie：passport 与学习域跨子域，
                            // 只开 setAcceptCookie 会丢第三方上下文里的会话。
                            val cookieManager = CookieManager.getInstance()
                            cookieManager.setAcceptCookie(true)
                            cookieManager.setAcceptThirdPartyCookies(this, true)
                            webChromeClient = object : WebChromeClient() {
                                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                    progress = newProgress
                                    isLoading = newProgress < 100
                                }
                            }
                            webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(
                                    view: WebView?,
                                    request: WebResourceRequest?
                                ): Boolean {
                                    val target = request?.url?.toString().orEmpty()
                                    val scheme = target.substringBefore(':', "").lowercase()
                                    recordRedirect(target, redirectHosts, "course")
                                    if (ZhihuishuWebViewPolicy.isNativeWebScheme(scheme)) {
                                        // 关键修复：常规 http/https（含 CAS 带 ticket= 的 302 链）
                                        // 一律返回 false 交给 WebView 原生跟随。
                                        // 绝不在这里 loadUrl 重放：那会丢失 Referer，
                                        // 并让一次性 ticket 被消费两次，最终被 passport 再次踢回登录页。
                                        // 跳转前先 flush，避免跨子域 Cookie 停留在内存。
                                        runCatching { CookieManager.getInstance().flush() }
                                        return false
                                    }
                                    // intent://、weixin://、alipays:// 等自定义 scheme 在 WebView 内
                                    // 无法处理，交由外部应用处理并终止加载，避免 ERR_UNKNOWN_URL_SCHEME。
                                    return true
                                }

                                override fun onPageStarted(
                                    view: WebView?,
                                    url: String?,
                                    favicon: Bitmap?
                                ) {
                                    isLoading = true
                                    canGoBack = view?.canGoBack() == true
                                }

                                override fun onPageFinished(view: WebView?, url: String?) {
                                    isLoading = false
                                    canGoBack = view?.canGoBack() == true
                                    // 关键修复：学习页真正加载完成后立即落盘 Cookie，
                                    // 否则随后进入 studyvideoh5 / coursehome 等子域时拿不到会话。
                                    runCatching { CookieManager.getInstance().flush() }
                                    if (WebViewDiagnostics.isEnabled()) {
                                        val finishedHost = ZhihuishuWebViewPolicy.hostOf(url.orEmpty())
                                        WebViewDiagnostics.logCookieKeys(
                                            "course",
                                            finishedHost,
                                            runCatching {
                                                CookieManager.getInstance().getCookie("https://$finishedHost/")
                                            }.getOrNull()
                                        )
                                    }
                                    if (view != null) {
                                        for (script in latestJsScripts) {
                                            view.evaluateJavascript(wrapIframeJs(script), null)
                                        }
                                        latestOnPageFinished?.invoke(view)
                                    }
                                }
                            }
                            webViewHolder.value = this
                            onWebViewReady(this)
                            loadUrl(url)
                        }
                    },
                    update = { view ->
                        if (view.settings.userAgentString != userAgent) {
                            view.settings.userAgentString = userAgent
                        }
                    }
                )
            }
        }

        bottomBar(webViewHolder.value)
    }
}

/**
 * 记录脱敏重定向 host 链。仅 Debug 构建输出，且只保留 host，绝不携带 path / query。
 */
private fun recordRedirect(url: String, chain: MutableList<String>, scope: String) {
    if (!WebViewDiagnostics.isEnabled()) return
    val host = ZhihuishuWebViewPolicy.hostOf(url)
    if (host.isBlank()) return
    chain.add(host)
    WebViewDiagnostics.logRedirectChain(scope, chain)
}

/**
 * 将 JS 片段包装为支持递归穿透同源 iframe 的执行器，保证嵌套播放器也能接收到辅助脚本。
 */
fun wrapIframeJs(innerScript: String): String = """
    (function() {
        function runInDoc(doc) {
            if (!doc) return;
            try {
                (function(document) {
                    $innerScript
                })(doc);
            } catch (e) {}
            try {
                var frames = doc.querySelectorAll('iframe');
                for (var i = 0; i < frames.length; i++) {
                    try {
                        var childDoc = frames[i].contentDocument || (frames[i].contentWindow && frames[i].contentWindow.document);
                        runInDoc(childDoc);
                    } catch (err) {}
                }
            } catch (e2) {}
        }
        runInDoc(document);
    })();
""".trimIndent()
