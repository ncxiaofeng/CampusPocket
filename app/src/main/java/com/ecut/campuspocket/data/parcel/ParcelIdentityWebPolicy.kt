package com.ecut.campuspocket.data.parcel

/**
 * 亮码页「官方 App 极速直达」入口：一个按钮对应一组按声明顺序尝试的 scheme。
 *
 * 与规则文件里的 `fallbackSchemes` 同源，避免 UI 文案 / 唤起顺序与热更新规则漂移。
 */
data class ParcelLaunchTarget(
    val key: String,
    val title: String,
    val subtitle: String,
    val schemes: List<String>
)

/**
 * 双平台身份码 WebView 的纯策略集合（无 Android 依赖，JVM 单测直接覆盖）。
 *
 * 关键红线：
 * 1. **禁止自动拉起电商 App**：`tbopen` / `taobao` / `cainiao` / `pinduoduo` / `alipays` / `intent`
 *    等 scheme 在 `shouldOverrideUrlLoading` 中一律拦截，避免 H5 自己跳走导致亮码页被开屏广告顶掉；
 *    只有用户显式点击「极速直达 / 去官方 App」入口时才按 `fallbackSchemes` 顺序尝试唤起。
 * 2. **会话隔离**：清理 Cookie 只覆盖对应电商域，绝不调用全局 `CookieManager.removeAllCookies()`，
 *    以免误清教务 / 学习通 / U净 等其它 WebView 会话。
 * 3. **只读提取**：JS 只读取 `document.body.innerText`，不碰密码框 / Cookie / localStorage。
 */
object ParcelIdentityWebPolicy {

    const val PROVIDER_TAOBAO = "taobao_cainiao"
    const val PROVIDER_PDD = "pdd"

    /** 拼多多网页版登录页：停在「当前账号未登录」时用同会话 WebView 补登录。 */
    const val PDD_WEB_LOGIN_URL = "https://mobile.yangkeduo.com/login.html"

    private val TAOBAO_APP_SCHEMES = setOf("tbopen", "taobao")

    /** 已知会劫持亮码页的电商 App scheme（额外再叠加规则文件里的 blockedAutoSchemes）。 */
    val BLOCKED_AUTO_SCHEMES: Set<String> = setOf(
        "tbopen",
        "taobao",
        "cainiao",
        "pinduoduo",
        "alipays",
        "intent"
    )

    private val WEB_SCHEMES = setOf("http", "https")

    /** 从 URL 中提取小写 scheme；空串 / 非法返回空串。 */
    fun schemeOf(url: String?): String = url?.trim().orEmpty().substringBefore(':', "").trim().lowercase()

    /** 是否为 WebView 可直接加载的 http(s) 地址。 */
    fun isWebUrl(url: String?): Boolean = schemeOf(url) in WEB_SCHEMES

    /** 该 URL 是否属于被禁止自动拉起的电商 App scheme。 */
    fun isBlockedAutoScheme(url: String?): Boolean = schemeOf(url) in BLOCKED_AUTO_SCHEMES

    /**
     * `shouldOverrideUrlLoading` 是否应拦截（返回 true 表示消费掉、不交给系统 / 外部 App）。
     *
     * - http(s) 一律交给 WebView 原生跟随（返回 false）；
     * - 任何非 http(s) 的 scheme（包括规则文件里的 blockedAutoSchemes）都拦截。
     */
    fun shouldBlockAuto(url: String?, provider: ParcelProviderRule? = null): Boolean {
        val scheme = schemeOf(url)
        if (scheme.isEmpty()) return true
        if (scheme in WEB_SCHEMES) return false
        if (isBlockedAutoScheme(url)) return true
        return provider?.isAutoBlocked(url.orEmpty()) == true
    }

    /** 是否允许在 WebView 内继续加载。 */
    fun shouldLoadInWebView(url: String?, provider: ParcelProviderRule? = null): Boolean =
        !shouldBlockAuto(url, provider)

    /** 登录 / 验证类页面的主机提示（例如 `login.m.taobao.com`、`passport.taobao.com`）。 */
    private val LOGIN_OR_AUTH_HOST_HINTS = listOf(
        "login.",
        "passport.",
        "oauth",
        "verify",
        "captcha"
    )

    /** 登录 / 验证类页面的路径提示（例如 `/login`、`/oauth`、`/captcha`）。 */
    private val LOGIN_OR_AUTH_PATH_HINTS = listOf(
        "/login",
        "oauth",
        "verify",
        "captcha",
        "auth/login"
    )

    /**
     * 当前 URL 是否为淘宝 / 拼多多的登录、验证码或授权回调页面。
     *
     * 登录 / 验证页严禁注入裁剪 CSS（会误伤登录确认按钮、滑块验证层与协议勾选框），
     * 也暂不触发 1.8s 文本抓取；规则默认 `injectCss` 为空，只有真正落到身份码页且
     * 远端规则提供精准选择器时才允许注入。
     *
     * 只检查主机与路径，不检查 query，避免身份码页的 `?from=login` 之类参数被误判。
     */
    fun isLoginOrAuthUrl(url: String?): Boolean {
        val raw = url?.trim().orEmpty()
        if (raw.isEmpty()) return false
        // 去掉 fragment 与 query，只保留 host + path。
        val withoutFragment = raw.substringBefore('#')
        val withoutScheme = withoutFragment.substringAfter("://", withoutFragment)
        val withoutQuery = withoutScheme.substringBefore('?')
        val hostAndPath = withoutQuery.lowercase()
        val host = hostAndPath.substringBefore('/')
        if (host.isEmpty()) return false
        val path = hostAndPath.substringAfter('/', "").let {
            if (it.isEmpty()) "" else "/$it"
        }
        return LOGIN_OR_AUTH_HOST_HINTS.any { host.contains(it) } ||
            LOGIN_OR_AUTH_PATH_HINTS.any { path.contains(it) }
    }

    /** 用户显式点击「去官方 App」时的 scheme 尝试顺序（过滤空串、去重）。 */
    fun fallbackSchemes(provider: ParcelProviderRule?): List<String> =
        provider?.fallbackSchemes.orEmpty()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()

    /**
     * 「官方 App 极速直达」入口列表（按主推顺序）。
     *
     * - 淘宝 / 菜鸟：淘宝 App → 支付宝（菜鸟裹裹）→ 菜鸟 App；
     * - 拼多多：一个主按钮按规则里的 `fallbackSchemes` 做四级兜底
     *   （带包名身份码 → 身份码 → 拼多多首页 → 提示未安装）。
     *
     * 同一个 scheme 只出现在对应入口里，保证按钮语义与规则顺序一致。
     */
    fun launchTargets(providerKey: String?, provider: ParcelProviderRule?): List<ParcelLaunchTarget> {
        if (provider == null) return emptyList()
        val schemes = fallbackSchemes(provider)
        return when (providerKey?.trim()?.lowercase()) {
            PROVIDER_TAOBAO -> listOf(
                ParcelLaunchTarget(
                    key = "taobao",
                    title = "淘宝 · 菜鸟身份码",
                    subtitle = "优先淘宝 App，一键直达身份码页",
                    schemes = schemes.filter { schemeOf(it) in TAOBAO_APP_SCHEMES }
                ),
                ParcelLaunchTarget(
                    key = "alipay",
                    title = "支付宝 · 菜鸟裹裹",
                    subtitle = "免装菜鸟 App，支付宝内出示身份码",
                    schemes = schemes.filter { schemeOf(it) == "alipays" }
                ),
                ParcelLaunchTarget(
                    key = "cainiao",
                    title = "菜鸟 App",
                    subtitle = "已装菜鸟时最快直达",
                    schemes = schemes.filter { schemeOf(it) == "cainiao" }
                )
            ).filter { it.schemes.isNotEmpty() }
            PROVIDER_PDD -> listOf(
                ParcelLaunchTarget(
                    key = "pdd",
                    title = "一键直达多多身份码",
                    subtitle = "依次尝试带包名直达 → 身份码 → 拼多多首页",
                    schemes = schemes
                )
            ).filter { it.schemes.isNotEmpty() }
            else -> emptyList()
        }
    }

    /** 拼多多 / 淘宝 H5 入口候选（主入口为空时用备用入口兜底）。 */
    fun entryUrls(provider: ParcelProviderRule?): List<String> {
        if (provider == null) return emptyList()
        return (listOf(provider.entryUrl) + provider.alternateEntryUrls)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
    }

    /**
     * 每个平台允许清理 Cookie 的域。**只包含电商域**，绝不包含学校 / 教务 / 学习通 / U净域。
     */
    fun cookieDomainsFor(providerKey: String?): List<String> = when (providerKey?.trim()?.lowercase()) {
        PROVIDER_TAOBAO -> listOf(
            "taobao.com",
            "tmall.com",
            "cainiao.com",
            "tb.cn",
            "m.tb.cn",
            "alipay.com",
            "market.m.taobao.com",
            "m.taobao.com",
            "www.taobao.com",
            "h5.m.taobao.com",
            "login.taobao.com",
            "passport.taobao.com",
            "auth.alipay.com",
            "render.alipay.com"
        )
        PROVIDER_PDD -> listOf(
            "pinduoduo.com",
            "yangkeduo.com",
            "pinduoduo.net",
            "yangkeduo.net",
            "m.pinduoduo.net",
            "mobile.pinduoduo.com",
            "mobile.yangkeduo.com",
            "www.pinduoduo.com"
        )
        else -> emptyList()
    }

    /** 清理 Cookie 时逐域请求的 URL 列表（同时覆盖根域与 www / m 子域）。 */
    fun cookieClearUrlsFor(providerKey: String?): List<String> =
        cookieDomainsFor(providerKey)
            .flatMap { domain -> listOf("https://$domain/", "https://www.$domain/", "https://m.$domain/") }
            .distinct()

    /**
     * 解析 Cookie 请求头里的名称列表（只返回名称，不读取值）。
     * 用于对对应域逐个写入过期 Cookie，实现「域级」清理。
     */
    fun cookieNamesOf(cookieHeader: String?): List<String> =
        cookieHeader.orEmpty()
            .split(';')
            .mapNotNull { part ->
                val index = part.indexOf('=')
                if (index <= 0) return@mapNotNull null
                part.substring(0, index).trim().takeIf { it.isNotEmpty() }
            }
            .distinct()

    /** 只读提取当前 H5 页面可见文本（不读密码框、不读 Cookie、不写任何存储）。 */
    fun h5ExtractScript(): String =
        "(function(){try{" +
            "var b=document.body;" +
            "if(!b){return '';}" +
            "var t=(b.innerText||b.textContent||'');" +
            "return t.replace(/\\s+/g,' ').trim().slice(0,12000);" +
            "}catch(e){return '';}})()"

    /** 隐藏下载条 / 打开 App 浮层的 CSS 注入脚本。 */
    fun cssInjectionScript(css: String): String {
        if (css.isBlank()) return ""
        val escaped = css
            .replace("\\", "\\\\")
            .replace("'", "\\'")
            .replace("\n", "\\n")
            .replace("\r", "")
        return "(function(){try{var s=document.createElement('style');s.type='text/css';" +
            "s.appendChild(document.createTextNode('$escaped'));" +
            "(document.head||document.documentElement).appendChild(s);}catch(e){}})()"
    }
}
