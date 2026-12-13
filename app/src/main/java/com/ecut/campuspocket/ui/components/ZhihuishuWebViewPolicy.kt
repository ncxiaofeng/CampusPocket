package com.ecut.campuspocket.ui.components

/**
 * 智慧树 WebView 跳转与登录完成判定的纯逻辑集合。
 *
 * 这里刻意不依赖任何 Android / AndroidX 类，目的是让
 * `:app:testDebugUnitTest` 能在纯 JVM 上覆盖重定向与登录完成的边界条件：
 *
 * 1. 登录域 `passport.zhihuishu.com` 与学习域（`onlineweb` / `onlineh5` /
 *    `studyvideoh5` / `coursehome`）严格分离：只有真正落在学习域且
 *    `onPageFinished` 之后仍持有有效会话，才算登录完成，绝不能刚看到
 *    `CASLOGC` 或刚离开 passport 就抢跳；
 * 2. 常规 `http` / `https`（尤其带 `ticket=` / `service=` 的 CAS 302 链）
 *    必须交给 WebView 原生跟随，手动 `loadUrl` 会丢失 `Referer` 并重复消费
 *    一次性 `ticket`；
 * 3. Cookie 解析只取「名称」，日志脱敏与判定共用同一份实现，永远不触碰值。
 */
object ZhihuishuWebViewPolicy {

    /** 智慧树统一登录域：在此域上完成的页面加载不算登录完成。 */
    const val PASSPORT_HOST = "passport.zhihuishu.com"

    /** 智慧树根域（相关子域共享 Cookie 的归属域）。 */
    const val ROOT_DOMAIN = "zhihuishu.com"

    /** 能承载「我的学堂 / H5 课程 / 视频播放」的学习域。 */
    val LEARNING_HOSTS: Set<String> = setOf(
        "onlineweb.zhihuishu.com",
        "onlineh5.zhihuishu.com",
        "studyvideoh5.zhihuishu.com",
        "coursehome.zhihuishu.com"
    )

    /** WebView 可以原生处理、不能交给外部应用的 scheme。 */
    private val NATIVE_WEB_SCHEMES = setOf("http", "https", "about")

    /** CAS 重定向链里不允许手动重放的参数名。 */
    private val CAS_REDIRECT_PARAMS = setOf("ticket", "service")

    /**
     * 从 URL 中提取小写主机名；解析失败返回空串。
     *
     * 纯 JVM 实现（不依赖 `android.net.Uri`），因此可以直接在单元测试里断言。
     */
    fun hostOf(url: String): String {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return ""
        val schemeIndex = trimmed.indexOf("://")
        if (schemeIndex <= 0) return ""
        val authority = trimmed.substring(schemeIndex + 3)
            .substringBefore('/')
            .substringBefore('?')
            .substringBefore('#')
        val hostPort = authority.substringAfterLast('@')
        // IPv6 字面量不可能属于智慧树域，直接判空。
        if (hostPort.startsWith("[")) return ""
        return normalizeHost(hostPort.substringBefore(':'))
    }

    /** URL 的路径部分（含前导 `/`，不含 query / fragment）；解析失败返回空串。 */
    fun pathOf(url: String): String {
        val trimmed = url.trim()
        val schemeIndex = trimmed.indexOf("://")
        if (schemeIndex <= 0) return ""
        val afterScheme = trimmed.substring(schemeIndex + 3)
        val slash = afterScheme.indexOf('/')
        if (slash < 0) return "/"
        return afterScheme.substring(slash).substringBefore('?').substringBefore('#').ifBlank { "/" }
    }

    /** 主机名归一化：去空白、去尾部点、转小写。 */
    fun normalizeHost(host: String): String = host.trim().trimEnd('.').lowercase()

    /** 是否为 `zhihuishu.com` 根域或其子域（严格后缀匹配，防 `zhihuishu.com.evil.com`）。 */
    fun isZhihuishuHost(host: String): Boolean {
        val h = normalizeHost(host)
        if (h.isEmpty()) return false
        return h == ROOT_DOMAIN || h.endsWith(".$ROOT_DOMAIN")
    }

    /** 是否停留在统一登录域（含子域）。 */
    fun isPassportHost(host: String): Boolean {
        val h = normalizeHost(host)
        return h == PASSPORT_HOST || h.endsWith(".$PASSPORT_HOST")
    }

    /** 是否为可判定「已进入学习页」的学习域。 */
    fun isLearningHost(host: String): Boolean = normalizeHost(host) in LEARNING_HOSTS

    /** 该 scheme 是否可由 WebView 原生处理（此时 `shouldOverrideUrlLoading` 必须返回 false）。 */
    fun isNativeWebScheme(scheme: String): Boolean =
        scheme.trim().trimEnd(':').lowercase() in NATIVE_WEB_SCHEMES

    /**
     * URL 是否属于 CAS 302 链（带一次性 `ticket` 或 `service` 参数）。
     * 这类跳转绝不能 `loadUrl` 重放。
     */
    fun isCasRedirectChain(url: String): Boolean = queryParamNamesOf(url).any { it in CAS_REDIRECT_PARAMS }

    /**
     * URL 是否带一次性 CAS `ticket` 参数。
     *
     * 与 [isCasRedirectChain] 分开，是为了让教务 / 零信任等既有平台保持原有
     * `http -> https` 升级行为，只拦截真正会被「重放即作废」的 ticket 跳转。
     */
    fun isOneTimeTicketRedirect(url: String): Boolean = "ticket" in queryParamNamesOf(url)

    private fun queryParamNamesOf(url: String): Set<String> {
        val query = url.substringAfter('?', "").substringBefore('#')
        if (query.isEmpty()) return emptySet()
        return query.split('&')
            .map { it.substringBefore('=').trim().lowercase() }
            .filter { it.isNotEmpty() }
            .toSet()
    }

    /**
     * 从 Cookie 请求头中解析 Cookie 名称集合（小写）。
     *
     * 只返回名称，绝不返回、也不记录任何值。用于登录态判定与脱敏诊断，
     * 例如 `"CASLOGC=xxx; SESSION=yyy"` -> `{"caslogc","session"}`。
     */
    fun cookieNamesOf(rawCookieHeader: String): Set<String> =
        rawCookieHeader.split(';')
            .mapNotNull { part ->
                val index = part.indexOf('=')
                if (index <= 0) return@mapNotNull null
                part.substring(0, index).trim().lowercase().takeIf { it.isNotEmpty() }
            }
            .toSet()

    /**
     * 智慧树登录完成判定。
     *
     * 必须同时满足：
     * 1. 当前 URL 落在学习域（`onlineweb` / `onlineh5` / `studyvideoh5` / `coursehome`），
     *    绝不能是 `passport.zhihuishu.com` 或统一登录页；
     * 2. URL 自身不再指向 passport / 登录页（`service=` 回跳登录、`/login` 路径都算未完成）；
     * 3. Cookie 中确实存在 [requiredCookieNames] 里的会话名。
     *
     * 仅存在 `CASLOGC` 但不在 [requiredCookieNames] 内时不会判定完成，
     * 从而避免「刚拿到登录票就抢跳学习页」造成的反复登录。
     */
    fun shouldCompleteLogin(
        currentUrl: String,
        cookieHeaders: Collection<String>,
        requiredCookieNames: Set<String>
    ): Boolean {
        val host = hostOf(currentUrl)
        if (!isLearningHost(host)) return false
        if (isPassportHost(host)) return false
        val lowerUrl = currentUrl.lowercase()
        if (lowerUrl.contains(PASSPORT_HOST)) return false
        if (pathOf(currentUrl).lowercase().contains("login")) return false

        val names = cookieHeaders.asSequence()
            .flatMap { cookieNamesOf(it).asSequence() }
            .toSet()
        return names.any { it in requiredCookieNames }
    }

    /**
     * 学习页跳转前的就绪判定：URL 已落在学习域，且没有回跳登录域。
     * 用于「进入学习页时不得清 Cookie / WebStorage」的前置校验。
     */
    fun isLearningLandingUrl(url: String): Boolean {
        val host = hostOf(url)
        if (!isLearningHost(host)) return false
        return !url.lowercase().contains(PASSPORT_HOST)
    }
}
