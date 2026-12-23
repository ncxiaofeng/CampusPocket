package com.ecut.campuspocket.ui.screens

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import com.ecut.campuspocket.data.parcel.ParcelIdentityWebPolicy
import com.ecut.campuspocket.data.parcel.ParcelProviderRule
import com.ecut.campuspocket.network.CampusEndpoints
import org.json.JSONTokener

/**
 * 双平台身份码 WebView 的会话 / 唤起辅助。
 *
 * **绝不调用 `CookieManager.removeAllCookies()`**：只按 [ParcelIdentityWebPolicy.cookieDomainsFor]
 * 给出的电商域逐个写入过期 Cookie，确保教务 / 学习通 / U净 等其它 WebView 会话不受影响。
 */
object ParcelIdentityWebSession {

    /** 只清当前平台对应的电商域 Cookie（域级清理，不动全局）。 */
    fun clearCookiesFor(providerKey: String) {
        val manager = CookieManager.getInstance()
        for (url in ParcelIdentityWebPolicy.cookieClearUrlsFor(providerKey)) {
            val header = runCatching { manager.getCookie(url) }.getOrNull().orEmpty()
            for (name in ParcelIdentityWebPolicy.cookieNamesOf(header)) {
                runCatching {
                    manager.setCookie(
                        url,
                        "$name=; Max-Age=0; expires=Thu, 01 Jan 1970 00:00:00 GMT; path=/"
                    )
                }
            }
        }
        runCatching { manager.flush() }
    }

    /**
     * 用户显式点击「去官方 App」时，按 `fallbackSchemes` 顺序逐个尝试唤起。
     * 返回 false 表示所有 scheme 均无法唤起（调用方提示继续使用页内亮码）。
     */
    fun launchOfficialApp(context: Context, provider: ParcelProviderRule?): Boolean =
        launchSchemes(context, ParcelIdentityWebPolicy.fallbackSchemes(provider))

    /**
     * 按给定顺序逐个尝试唤起 scheme；返回 false 表示全部无法唤起。
     * 供「官方 App 极速直达」的单个入口按钮与旧「去官方 App」共用。
     */
    fun launchSchemes(context: Context, schemes: List<String>): Boolean {
        for (raw in schemes) {
            val intent = runCatching {
                Intent(Intent.ACTION_VIEW, Uri.parse(raw)).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }.getOrNull() ?: continue
            if (!isResolvable(context, raw)) continue
            val started = runCatching { context.startActivity(intent) }.isSuccess
            if (started) return true
        }
        return false
    }

    /** 该组 scheme 中任一能被当前设备解析（Android 端「已安装」检测）。 */
    fun anyResolvable(context: Context, schemes: List<String>): Boolean =
        schemes.any { isResolvable(context, it) }

    /** 单个 scheme 是否能被 PackageManager 解析到可处理 Activity。 */
    fun isResolvable(context: Context, raw: String): Boolean {
        val intent = runCatching {
            Intent(Intent.ACTION_VIEW, Uri.parse(raw)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }.getOrNull() ?: return false
        return runCatching {
            context.packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY) != null
        }.getOrDefault(false)
    }
}

/** 供页面按钮调用的 WebView 句柄（刷新 / 清当前域 / 只读同步本页待取件）。 */
class ParcelIdentityWebHandle {
    internal var webView: WebView? = null

    fun reload() {
        runCatching { webView?.reload() }
    }

    /** 在同一 WebView 会话里加载指定地址（拼多多网页版补登录入口使用）。 */
    fun loadUrl(url: String) {
        runCatching { webView?.loadUrl(url) }
    }

    /** 清掉当前页面源的 localStorage / sessionStorage（只作用于当前电商域）。 */
    fun clearPageStorage() {
        runCatching {
            webView?.evaluateJavascript(
                "try{localStorage.clear();sessionStorage.clear();}catch(e){}",
                null
            )
        }
    }

    /** 通过安全 JS 只读提取当前 H5 页面文本，回调在主线程。 */
    fun syncText(onText: (String) -> Unit) {
        val view = webView ?: return
        runCatching {
            view.evaluateJavascript(ParcelIdentityWebPolicy.h5ExtractScript()) { raw ->
                decodeJsString(raw)?.let(onText)
            }
        }
    }
}

/** `evaluateJavascript` 返回的是 JSON 编码的字符串，这里安全解码；失败返回 null。 */
internal fun decodeJsString(raw: String?): String? {
    if (raw.isNullOrBlank() || raw == "null") return null
    return runCatching {
        JSONTokener(raw).nextValue() as? String
    }.getOrNull()?.takeIf { it.isNotBlank() }
}

/**
 * 一个独立平台的亮码 WebView（内部强制纯白底，避免毛玻璃透底影响出库仪扫码）。
 *
 * - 拦截 `blockedAutoSchemes` 等非 http(s) 跳转，防止自动跳走；
 * - `onPageFinished` 仅在规则提供精准 `injectCss` 时注入（默认空串，不隐藏任何内容）；
 * - 页面稳定后延迟 1.8s 做一次轻量只读文本提取（不读密码 / Cookie）。
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun ParcelIdentityWebView(
    provider: ParcelProviderRule,
    reloadKey: Int,
    handle: ParcelIdentityWebHandle,
    onPageStableText: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val entryUrls = remember(provider.entryUrl, provider.alternateEntryUrls) {
        ParcelIdentityWebPolicy.entryUrls(provider)
    }
    val stableCallback by rememberUpdatedState(onPageStableText)
    var createdView by remember { mutableStateOf<WebView?>(null) }
    var loadedKey by remember(provider.key, provider.entryUrl) { mutableIntStateOf(-1) }

    DisposableEffect(Unit) {
        onDispose {
            handle.webView = null
            val view = createdView
            createdView = null
            if (view != null) {
                runCatching {
                    view.stopLoading()
                    view.loadUrl("about:blank")
                    view.removeAllViews()
                    view.destroy()
                }
            }
        }
    }

    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            WebView(ctx).apply {
                setBackgroundColor(AndroidColor.WHITE)
                // 必须使用干净的标准手机 Chrome UA：Android WebView 默认 UA 带 `; wv`，
                // 拼多多 / 淘宝 H5 登录会直接触发风控（登录失败或验证码后阻断）。
                settings.userAgentString = CampusEndpoints.MOBILE_BROWSER_USER_AGENT
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.databaseEnabled = true
                // 登录授权页可能通过 window.open / 自动跳转拉起同源回调页，放行 JS 弹窗。
                settings.javaScriptCanOpenWindowsAutomatically = true
                settings.setSupportMultipleWindows(false)
                settings.mediaPlaybackRequiresUserGesture = true
                // 淘宝 / 拼多多移动端页面自带 responsive viewport：
                // 开启 wideViewPort + overviewMode 会把登录页异常缩小、输入框与滑块错位。
                settings.builtInZoomControls = false
                settings.displayZoomControls = false
                settings.useWideViewPort = false
                settings.loadWithOverviewMode = false
                settings.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                CookieManager.getInstance().setAcceptCookie(true)
                CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)

                webViewClient = object : WebViewClient() {
                    /**
                     * 只消费非 http(s) 的 App scheme；淘宝 / 拼多多登录、验证码与 OAuth 回调
                     * （login.m.taobao.com / passport.taobao.com / h5api.m.taobao.com /
                     * mobile.yangkeduo.com / yangkeduo.com）都是 http(s)，一律原样放行。
                     */
                    override fun shouldOverrideUrlLoading(
                        view: WebView?,
                        request: WebResourceRequest?
                    ): Boolean {
                        val url = request?.url?.toString().orEmpty()
                        if (ParcelIdentityWebPolicy.isWebUrl(url)) return false
                        return ParcelIdentityWebPolicy.shouldBlockAuto(url, provider)
                    }

                    @Deprecated("Deprecated in Java")
                    override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean {
                        if (ParcelIdentityWebPolicy.isWebUrl(url)) return false
                        return ParcelIdentityWebPolicy.shouldBlockAuto(url, provider)
                    }

                    override fun onPageFinished(view: WebView?, url: String?) {
                        super.onPageFinished(view, url)
                        // 登录 Cookie 可能在任意一页写入，及时 flush 落盘，避免被踢回后会话丢失。
                        flushCookies()
                        val pageUrl = url ?: view?.url
                        // 登录 / 验证码 / 授权页：严禁注入裁剪 CSS，也暂不做文本抓取，
                        // 否则会误隐藏登录确认按钮、滑块验证层或协议勾选框。
                        if (ParcelIdentityWebPolicy.isLoginOrAuthUrl(pageUrl)) return
                        val css = provider.injectCss
                        if (css.isNotBlank()) {
                            view?.evaluateJavascript(
                                ParcelIdentityWebPolicy.cssInjectionScript(css),
                                null
                            )
                        }
                        // 页面稳定后的轻量只读提取：延迟等待登录跳转 / 动态码渲染结束。
                        view?.postDelayed({
                            val current = view ?: return@postDelayed
                            val currentUrl = current.url
                            if (currentUrl?.startsWith("http") == true &&
                                !ParcelIdentityWebPolicy.isLoginOrAuthUrl(currentUrl)
                            ) {
                                current.evaluateJavascript(
                                    ParcelIdentityWebPolicy.h5ExtractScript()
                                ) { raw ->
                                    decodeJsString(raw)?.let(stableCallback)
                                }
                            }
                        }, 1_800L)
                    }

                    override fun doUpdateVisitedHistory(
                        view: WebView?,
                        url: String?,
                        isReload: Boolean
                    ) {
                        super.doUpdateVisitedHistory(view, url, isReload)
                        flushCookies()
                    }

                    private fun flushCookies() {
                        runCatching { CookieManager.getInstance().flush() }
                    }

                    override fun onReceivedError(
                        view: WebView?,
                        request: WebResourceRequest?,
                        error: WebResourceError?
                    ) {
                        super.onReceivedError(view, request, error)
                        if (request?.isForMainFrame == true && entryUrls.size > 1) {
                            view?.loadUrl(entryUrls[1])
                        }
                    }
                }
                webChromeClient = WebChromeClient()
                handle.webView = this
                createdView = this
            }
        },
        update = { view ->
            if (loadedKey != reloadKey) {
                loadedKey = reloadKey
                entryUrls.firstOrNull()?.let { view.loadUrl(it) }
            }
        }
    )
}
