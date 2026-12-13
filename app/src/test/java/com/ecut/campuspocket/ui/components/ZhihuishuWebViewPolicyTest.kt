package com.ecut.campuspocket.ui.components

import com.ecut.campuspocket.network.CampusEndpoints
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 智慧树 WebView 跳转 / 登录完成判定的边界单测。
 *
 * 覆盖 P0 修复的核心约束：
 * 1. 登录域 passport 与学习域严格分离，离开 passport 不等于登录完成；
 * 2. 带 ticket / service 的 CAS 302 链必须交给 WebView 原生跟随；
 * 3. 学习域 + 有效会话 Cookie 才判定完成，仅 CASLOGC 不算；
 * 4. 端点契约：Cookie 域覆盖全部学习子域、UA 统一为移动端 Chrome。
 */
class ZhihuishuWebViewPolicyTest {

    private val requiredNames = setOf("castgc", "session", "cas_logined", "zhihuishu_token")

    // ---------------- host / URL 解析 ----------------

    @Test
    fun `hostOf parses absolute urls and rejects malformed input`() {
        assertEquals("onlineweb.zhihuishu.com", ZhihuishuWebViewPolicy.hostOf("https://onlineweb.zhihuishu.com/onlinestuh5"))
        assertEquals("passport.zhihuishu.com", ZhihuishuWebViewPolicy.hostOf("http://passport.zhihuishu.com/login?service=x"))
        assertEquals(
            "studyvideoh5.zhihuishu.com",
            ZhihuishuWebViewPolicy.hostOf("https://user@StudyVideoH5.Zhihuishu.com:443/stuStudy?courseId=1#/x")
        )
        assertEquals("onlineweb.zhihuishu.com", ZhihuishuWebViewPolicy.hostOf("  https://onlineweb.zhihuishu.com  "))
        assertEquals("", ZhihuishuWebViewPolicy.hostOf(""))
        assertEquals("", ZhihuishuWebViewPolicy.hostOf("   "))
        assertEquals("", ZhihuishuWebViewPolicy.hostOf("onlineweb.zhihuishu.com/onlinestuh5"))
        assertEquals("", ZhihuishuWebViewPolicy.hostOf("about:blank"))
        assertEquals("", ZhihuishuWebViewPolicy.hostOf("https://[::1]/onlinestuh5"))
    }

    @Test
    fun `pathOf returns slash for bare host and strips query and fragment`() {
        assertEquals("/onlinestuh5", ZhihuishuWebViewPolicy.pathOf("https://onlineweb.zhihuishu.com/onlinestuh5?ticket=a#/x"))
        assertEquals("/", ZhihuishuWebViewPolicy.pathOf("https://onlineweb.zhihuishu.com"))
        assertEquals("/", ZhihuishuWebViewPolicy.pathOf("https://onlineweb.zhihuishu.com?ticket=a"))
        assertEquals("", ZhihuishuWebViewPolicy.pathOf("not a url"))
    }

    // ---------------- 域判定 ----------------

    @Test
    fun `zhihuishu host matching is suffix safe`() {
        assertTrue(ZhihuishuWebViewPolicy.isZhihuishuHost("zhihuishu.com"))
        assertTrue(ZhihuishuWebViewPolicy.isZhihuishuHost("ONLINEWEB.ZHIHUISHU.COM"))
        assertTrue(ZhihuishuWebViewPolicy.isZhihuishuHost("studyvideoh5.zhihuishu.com."))
        assertFalse(ZhihuishuWebViewPolicy.isZhihuishuHost("zhihuishu.com.evil.com"))
        assertFalse(ZhihuishuWebViewPolicy.isZhihuishuHost("notzhihuishu.com"))
        assertFalse(ZhihuishuWebViewPolicy.isZhihuishuHost(""))
    }

    @Test
    fun `passport host is detected but never treated as learning host`() {
        assertTrue(ZhihuishuWebViewPolicy.isPassportHost("passport.zhihuishu.com"))
        assertTrue(ZhihuishuWebViewPolicy.isPassportHost("PASSPORT.ZHIHUISHU.COM."))
        assertFalse(ZhihuishuWebViewPolicy.isPassportHost("onlineweb.zhihuishu.com"))
        assertFalse(ZhihuishuWebViewPolicy.isPassportHost("passport.zhihuishu.com.evil.com"))
        assertFalse(ZhihuishuWebViewPolicy.isLearningHost("passport.zhihuishu.com"))
        assertFalse(ZhihuishuWebViewPolicy.isLearningHost("www.zhihuishu.com"))
        assertFalse(ZhihuishuWebViewPolicy.isLearningHost("hike.zhihuishu.com"))
    }

    @Test
    fun `learning hosts cover all study subdomains`() {
        listOf(
            "onlineweb.zhihuishu.com",
            "onlineh5.zhihuishu.com",
            "studyvideoh5.zhihuishu.com",
            "coursehome.zhihuishu.com"
        ).forEach { assertTrue("$it must be a learning host", ZhihuishuWebViewPolicy.isLearningHost(it)) }
        assertTrue(ZhihuishuWebViewPolicy.isLearningHost("STUDYVIDEOH5.ZHIHUISHU.COM."))
    }

    // ---------------- shouldOverrideUrlLoading 决策 ----------------

    @Test
    fun `native web schemes are followed by webview`() {
        listOf("http", "https", "about", "HTTPS", " http ").forEach {
            assertTrue("$it should be native", ZhihuishuWebViewPolicy.isNativeWebScheme(it))
        }
        listOf("intent", "weixin", "alipays", "javascript", "file", "").forEach {
            assertFalse("$it must not be native", ZhihuishuWebViewPolicy.isNativeWebScheme(it))
        }
    }

    @Test
    fun `cas redirect chain detects ticket and service params only as query keys`() {
        assertTrue(
            ZhihuishuWebViewPolicy.isCasRedirectChain(
                "https://onlineweb.zhihuishu.com/onlinestuh5?ticket=ST-123&service=x"
            )
        )
        assertTrue(ZhihuishuWebViewPolicy.isCasRedirectChain("https://passport.zhihuishu.com/login?SERVICE=x"))
        assertTrue(ZhihuishuWebViewPolicy.isCasRedirectChain("https://a.com/p?x=1&ticket=ST-1"))
        assertFalse(ZhihuishuWebViewPolicy.isCasRedirectChain("https://onlineweb.zhihuishu.com/onlinestuh5"))
        assertFalse(ZhihuishuWebViewPolicy.isCasRedirectChain("https://a.com/p?myticket=1&services=2"))
        assertFalse(ZhihuishuWebViewPolicy.isCasRedirectChain("https://a.com/p#/ticket=1"))
        assertFalse(ZhihuishuWebViewPolicy.isCasRedirectChain(""))
    }

    @Test
    fun `one time ticket redirect is narrower than full cas chain`() {
        assertTrue(ZhihuishuWebViewPolicy.isOneTimeTicketRedirect("https://a.com/p?ticket=ST-1"))
        assertTrue(ZhihuishuWebViewPolicy.isOneTimeTicketRedirect("https://a.com/p?x=1&TICKET=ST-2#/y"))
        // 只有 service 时不拦截，保证其他平台既有的 http -> https 升级不受影响。
        assertFalse(ZhihuishuWebViewPolicy.isOneTimeTicketRedirect("https://a.com/p?service=x"))
        assertFalse(ZhihuishuWebViewPolicy.isOneTimeTicketRedirect("https://a.com/p?myticket=1"))
        assertFalse(ZhihuishuWebViewPolicy.isOneTimeTicketRedirect(""))
        assertTrue(ZhihuishuWebViewPolicy.isCasRedirectChain("https://a.com/p?service=x"))
    }

    // ---------------- 登录完成判定 ----------------

    @Test
    fun `completes only on learning host with a valid session cookie`() {
        val url = "https://onlineweb.zhihuishu.com/onlinestuh5"
        assertTrue(
            ZhihuishuWebViewPolicy.shouldCompleteLogin(url, listOf("CASLOGC=x; SESSION=y"), requiredNames)
        )
        assertTrue(
            ZhihuishuWebViewPolicy.shouldCompleteLogin(
                "https://studyvideoh5.zhihuishu.com/stuStudy?courseId=1",
                listOf("cas_logined=1"),
                requiredNames
            )
        )
        assertTrue(
            ZhihuishuWebViewPolicy.shouldCompleteLogin(
                "https://coursehome.zhihuishu.com/courseHome/1",
                listOf("zhihuishu_token=abc"),
                requiredNames
            )
        )
        // 会话 Cookie 可能来自另一个子域的采集结果，只要集合里存在即可。
        assertTrue(
            ZhihuishuWebViewPolicy.shouldCompleteLogin(
                url,
                listOf("", "CASTGC=abc; foo=bar"),
                requiredNames
            )
        )
    }

    @Test
    fun `does not complete while still on passport or login redirect`() {
        assertFalse(
            ZhihuishuWebViewPolicy.shouldCompleteLogin(
                "https://passport.zhihuishu.com/login?service=https%3A%2F%2Fonlineweb.zhihuishu.com%2Fonlinestuh5",
                listOf("CASTGC=abc; SESSION=y"),
                requiredNames
            )
        )
        // 学习域 URL 上仍挂着回跳 passport 的 service 参数：视为尚未完成。
        assertFalse(
            ZhihuishuWebViewPolicy.shouldCompleteLogin(
                "https://onlineweb.zhihuishu.com/onlinestuh5?service=https%3A%2F%2Fpassport.zhihuishu.com%2Flogin",
                listOf("SESSION=y"),
                requiredNames
            )
        )
        assertFalse(
            ZhihuishuWebViewPolicy.shouldCompleteLogin(
                "https://onlineweb.zhihuishu.com/login",
                listOf("SESSION=y"),
                requiredNames
            )
        )
    }

    @Test
    fun `does not complete on portal or activity hosts with cookies`() {
        listOf(
            "https://www.zhihuishu.com/",
            "https://hike.zhihuishu.com/activity",
            "https://passport.zhihuishu.com/"
        ).forEach { url ->
            assertFalse("$url must not complete login", ZhihuishuWebViewPolicy.shouldCompleteLogin(url, listOf("SESSION=y"), requiredNames))
        }
    }

    @Test
    fun `caslogc alone is not a completed login`() {
        // 真机根因：刚拿到 passport 的 CASLOGC 就抢跳，会造成反复登录。
        assertFalse(
            ZhihuishuWebViewPolicy.shouldCompleteLogin(
                "https://onlineweb.zhihuishu.com/onlinestuh5",
                listOf("CASLOGC=only-login-ticket"),
                requiredNames
            )
        )
        // 没有任何 Cookie 时同样不完成。
        assertFalse(
            ZhihuishuWebViewPolicy.shouldCompleteLogin(
                "https://onlineweb.zhihuishu.com/onlinestuh5",
                emptyList(),
                requiredNames
            )
        )
        assertFalse(
            ZhihuishuWebViewPolicy.shouldCompleteLogin(
                "https://onlineweb.zhihuishu.com/onlinestuh5",
                listOf(""),
                requiredNames
            )
        )
    }

    @Test
    fun `blank or malformed url never completes login`() {
        listOf("", "  ", "not a url", "about:blank").forEach { url ->
            assertFalse(
                ZhihuishuWebViewPolicy.shouldCompleteLogin(url, listOf("SESSION=y"), requiredNames)
            )
        }
    }

    @Test
    fun `learning landing requires learning host and no passport in url`() {
        assertTrue(ZhihuishuWebViewPolicy.isLearningLandingUrl("https://onlineweb.zhihuishu.com/onlinestuh5"))
        assertTrue(ZhihuishuWebViewPolicy.isLearningLandingUrl("https://coursehome.zhihuishu.com/courseHome/1#/home"))
        assertFalse(ZhihuishuWebViewPolicy.isLearningLandingUrl("https://passport.zhihuishu.com/login"))
        assertFalse(ZhihuishuWebViewPolicy.isLearningLandingUrl("https://www.zhihuishu.com/"))
        assertFalse(
            ZhihuishuWebViewPolicy.isLearningLandingUrl(
                "https://onlineweb.zhihuishu.com/onlinestuh5?next=https%3A%2F%2Fpassport.zhihuishu.com%2Flogin"
            )
        )
    }

    // ---------------- Cookie 名称解析（脱敏日志同源） ----------------

    @Test
    fun `cookie names parse values with equals and skip malformed pairs`() {
        val names = ZhihuishuWebViewPolicy.cookieNamesOf(
            " CASLOGC=abc==; SESSION=xyz; noEquals; =empty; Token=1 "
        )
        assertEquals(setOf("caslogc", "session", "token"), names)
        assertEquals(emptySet<String>(), ZhihuishuWebViewPolicy.cookieNamesOf(""))
        assertEquals(emptySet<String>(), ZhihuishuWebViewPolicy.cookieNamesOf(";;;"))
        // 只解析名称，不把值当作名称返回。
        assertFalse(names.contains("abc"))
    }

    // ---------------- 端点契约（P0 域列表 / UA） ----------------

    @Test
    fun `zhihuishu endpoint covers passport and every learning subdomain`() {
        listOf(
            "passport.zhihuishu.com",
            "onlineweb.zhihuishu.com",
            "onlineh5.zhihuishu.com",
            "studyvideoh5.zhihuishu.com",
            "coursehome.zhihuishu.com"
        ).forEach { host ->
            assertTrue("ZHIHUISHU_HOSTS must contain $host", host in CampusEndpoints.ZHIHUISHU_HOSTS)
        }
        // 每个自动完成域都必须是真正的学习域，避免在门户 / 活动页抢跳。
        CampusEndpoints.ZHIHUISHU_LOGIN.autoCompleteHosts.forEach { host ->
            assertTrue("$host must be a learning host", ZhihuishuWebViewPolicy.isLearningHost(host))
        }
    }

    @Test
    fun `zhihuishu login uses mobile chrome ua and keeps webview cookies`() {
        assertEquals(
            CampusEndpoints.MOBILE_BROWSER_USER_AGENT,
            CampusEndpoints.ZHIHUISHU_LOGIN.userAgent
        )
        assertTrue(
            "mobile UA must not carry webview wv token",
            !CampusEndpoints.MOBILE_BROWSER_USER_AGENT.contains("; wv")
        )
        assertTrue(CampusEndpoints.MOBILE_BROWSER_USER_AGENT.contains("Mobile Safari/537.36"))
        assertFalse(
            "learning flow must not clear webview cookies",
            CampusEndpoints.ZHIHUISHU_LOGIN.clearWebViewCookiesAfterSave
        )
        assertEquals(
            CampusEndpoints.ZHIHUISHU_SESSION_COOKIE_NAMES,
            CampusEndpoints.ZHIHUISHU_LOGIN.requiredAnyCookieNames
        )
    }

    @Test
    fun `extra cookie urls cover configured zhihuishu hosts`() {
        val extraHosts = CampusEndpoints.ZHIHUISHU_LOGIN.extraCookieUrls
            .map { java.net.URI(it).host }
            .toSet()
        listOf(
            "passport.zhihuishu.com",
            "onlineweb.zhihuishu.com",
            "onlineh5.zhihuishu.com",
            "studyvideoh5.zhihuishu.com",
            "coursehome.zhihuishu.com"
        ).forEach { host ->
            assertTrue("extraCookieUrls must capture $host", host in extraHosts)
        }
        assertTrue(CampusEndpoints.ZHIHUISHU_HOSTS.containsAll(extraHosts))
    }
}
