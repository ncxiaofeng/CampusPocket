package com.ecut.campuspocket.ui.components

import android.util.Log
import com.ecut.campuspocket.BuildConfig

/**
 * 脱敏 WebView 诊断日志。
 *
 * 仅在 [BuildConfig.DEBUG] 构建输出，且只记录：
 * 1. 重定向的 `host` 链（不记录 path / query，避免 ticket 泄漏）；
 * 2. 目标域 Cookie 的 Key 名称与存在性/数量。
 *
 * 严禁记录任何 Cookie 明文值、账号、密码或 token。
 */
object WebViewDiagnostics {

    private const val TAG = "CpWebDiag"
    private const val MAX_CHAIN = 12

    fun isEnabled(): Boolean = BuildConfig.DEBUG

    /** 记录 host 跳转链，例如 `passport.zhihuishu.com > onlineweb.zhihuishu.com`。 */
    fun logRedirectChain(scope: String, hosts: List<String>) {
        if (!BuildConfig.DEBUG) return
        val chain = hosts.filter { it.isNotBlank() }.takeLast(MAX_CHAIN)
        if (chain.isEmpty()) return
        Log.d(TAG, "$scope redirectHosts=${chain.joinToString(" > ")}")
    }

    /** 记录某个域上「存在哪些 Cookie Key」；只输出名称集合与数量。 */
    fun logCookieKeys(scope: String, host: String, rawCookieHeader: String?) {
        if (!BuildConfig.DEBUG) return
        if (host.isBlank()) return
        val names = ZhihuishuWebViewPolicy.cookieNamesOf(rawCookieHeader.orEmpty()).sorted()
        Log.d(TAG, "$scope cookieKeys[$host]=${names.joinToString(",")} count=${names.size}")
    }
}
