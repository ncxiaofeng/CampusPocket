package com.ecut.campuspocket.data.parcel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ParcelIdentityWebPolicyTest {

    private val rules = ParcelTestFixtures.rules
    private val taobao = rules.provider(ParcelIdentityWebPolicy.PROVIDER_TAOBAO)!!
    private val pdd = rules.provider(ParcelIdentityWebPolicy.PROVIDER_PDD)!!

    @Test
    fun `extracts scheme case insensitively`() {
        assertEquals("tbopen", ParcelIdentityWebPolicy.schemeOf("TBOPEN://m.taobao.com/x"))
        assertEquals("https", ParcelIdentityWebPolicy.schemeOf("https://market.m.taobao.com"))
        assertEquals("", ParcelIdentityWebPolicy.schemeOf(""))
        assertEquals("", ParcelIdentityWebPolicy.schemeOf(null))
    }

    @Test
    fun `blocks all auto launched ecommerce schemes`() {
        assertTrue(ParcelIdentityWebPolicy.shouldBlockAuto("tbopen://m.taobao.com/tbopen/index.html", taobao))
        assertTrue(ParcelIdentityWebPolicy.shouldBlockAuto("taobao://m.taobao.com", taobao))
        assertTrue(ParcelIdentityWebPolicy.shouldBlockAuto("cainiao://home", taobao))
        assertTrue(ParcelIdentityWebPolicy.shouldBlockAuto("pinduoduo://com.xunmeng.pinduoduo/mdkd", pdd))
        assertTrue(ParcelIdentityWebPolicy.shouldBlockAuto("alipays://platformapi/startapp", taobao))
        assertTrue(ParcelIdentityWebPolicy.shouldBlockAuto("intent://scan/#Intent;scheme=zxing;end", taobao))
    }

    @Test
    fun `allows http and https pages to stay inside webview`() {
        assertFalse(ParcelIdentityWebPolicy.shouldBlockAuto("https://market.m.taobao.com/app/cn-yz/authCode.html", taobao))
        assertFalse(ParcelIdentityWebPolicy.shouldBlockAuto("http://m.pinduoduo.net/mdkd/package", pdd))
        assertTrue(ParcelIdentityWebPolicy.shouldLoadInWebView("https://mobile.yangkeduo.com/mdkd", pdd))
    }

    @Test
    fun `blocks custom provider schemes from rule file`() {
        val custom = ParcelProviderRule(
            key = "custom",
            entryUrl = "https://example.com",
            blockedAutoSchemes = listOf("foo", "bar")
        )
        assertTrue(ParcelIdentityWebPolicy.shouldBlockAuto("foo://open", custom))
        assertTrue(ParcelIdentityWebPolicy.shouldBlockAuto("bar://open", custom))
        assertFalse(ParcelIdentityWebPolicy.shouldBlockAuto("https://example.com/path", custom))
    }

    @Test
    fun `fallback schemes keep declared order and filter blanks`() {
        val ordered = ParcelIdentityWebPolicy.fallbackSchemes(taobao)
        assertTrue(ordered.isNotEmpty())
        assertTrue(ordered.first().startsWith("tbopen://"))
        assertEquals(taobao.fallbackSchemes.map { it.trim() }.filter { it.isNotEmpty() }, ordered)

        val messy = ParcelProviderRule(fallbackSchemes = listOf("  foo:// ", "", "bar://"))
        assertEquals(listOf("foo://", "bar://"), ParcelIdentityWebPolicy.fallbackSchemes(messy))
    }

    @Test
    fun `cookie domains are scoped to ecommerce only`() {
        val taobaoDomains = ParcelIdentityWebPolicy.cookieDomainsFor(ParcelIdentityWebPolicy.PROVIDER_TAOBAO)
        val pddDomains = ParcelIdentityWebPolicy.cookieDomainsFor(ParcelIdentityWebPolicy.PROVIDER_PDD)
        assertTrue(taobaoDomains.contains("taobao.com"))
        assertTrue(taobaoDomains.contains("cainiao.com"))
        assertTrue(pddDomains.contains("pinduoduo.com"))
        assertTrue(pddDomains.contains("yangkeduo.com"))

        val campusDomains = listOf("ecut.edu.cn", "chaoxing.com", "zhihuishu.com", "ujing", "xgwx")
        for (domain in taobaoDomains + pddDomains) {
            campusDomains.forEach { campus ->
                assertFalse("不应包含校园域 $campus：$domain", domain.contains(campus))
            }
        }
        assertTrue(ParcelIdentityWebPolicy.cookieDomainsFor("unknown").isEmpty())
    }

    @Test
    fun `cookie clear urls cover root and subdomains`() {
        val urls = ParcelIdentityWebPolicy.cookieClearUrlsFor(ParcelIdentityWebPolicy.PROVIDER_TAOBAO)
        assertTrue(urls.contains("https://taobao.com/"))
        assertTrue(urls.contains("https://www.taobao.com/"))
        assertTrue(urls.contains("https://m.taobao.com/"))
        assertFalse(urls.any { it.contains("ecut.edu.cn") })
    }

    @Test
    fun `cookie names are parsed without values`() {
        val names = ParcelIdentityWebPolicy.cookieNamesOf("_tb_token_=secret; cna=abc; isg=xyz")
        assertEquals(listOf("_tb_token_", "cna", "isg"), names)
        assertTrue(ParcelIdentityWebPolicy.cookieNamesOf(null).isEmpty())
        assertTrue(ParcelIdentityWebPolicy.cookieNamesOf("invalid").isEmpty())
    }

    @Test
    fun `h5 extract script is read only and never touches cookies or passwords`() {
        val script = ParcelIdentityWebPolicy.h5ExtractScript()
        assertTrue(script.contains("innerText"))
        assertFalse(script.contains("cookie", ignoreCase = true))
        assertFalse(script.contains("password", ignoreCase = true))
        assertFalse(script.contains("localStorage", ignoreCase = true))
        assertFalse(script.contains("fetch("))
    }

    @Test
    fun `css injection escapes quotes and wraps style tag`() {
        val script = ParcelIdentityWebPolicy.cssInjectionScript(".open-app{display:none!important}")
        assertTrue(script.contains("createElement('style')"))
        assertTrue(script.contains(".open-app{display:none!important}"))
        assertEquals("", ParcelIdentityWebPolicy.cssInjectionScript("   "))
    }

    @Test
    fun `entry urls include primary and alternates`() {
        val entries = ParcelIdentityWebPolicy.entryUrls(pdd)
        assertEquals(pdd.entryUrl, entries.first())
        assertTrue(entries.containsAll(pdd.alternateEntryUrls))
        assertTrue(ParcelIdentityWebPolicy.entryUrls(null).isEmpty())
    }

    @Test
    fun `pdd primary entry stays on official yangkeduo host`() {
        assertEquals(
            "https://mobile.yangkeduo.com/mdkd/package?tab=ID_CODE",
            pdd.entryUrl
        )
        assertEquals("mobile.yangkeduo.com", pdd.entryUrl.substringAfter("://").substringBefore('/'))
        assertTrue(
            pdd.alternateEntryUrls.contains("https://m.pinduoduo.net/mdkd/package?tab=ID_CODE")
        )
        assertEquals(pdd.entryUrl, ParcelIdentityWebPolicy.entryUrls(pdd).first())
    }

    @Test
    fun `detects taobao and pdd login or verification pages`() {
        val loginUrls = listOf(
            "https://login.m.taobao.com/msg/login.htm",
            "https://login.taobao.com/member/login.jhtml",
            "https://passport.taobao.com/auth/login",
            "https://passport.m.taobao.com/login",
            "https://mobile.yangkeduo.com/login.html?from=identity",
            "https://www.taobao.com/member/login.jhtml",
            "https://member.taobao.com/auth/login?from=identity",
            "https://mobile.yangkeduo.com/oauth/authorize",
            "https://h5api.m.taobao.com/captcha/verify",
            "http://login.m.taobao.com/login"
        )
        loginUrls.forEach { url ->
            assertTrue("应识别为登录/验证页：$url", ParcelIdentityWebPolicy.isLoginOrAuthUrl(url))
        }
        assertTrue(ParcelIdentityWebPolicy.isLoginOrAuthUrl("https://login.taobao.com/login"))
    }

    @Test
    fun `identity code pages are not treated as login pages`() {
        val identityUrls = listOf(
            "https://market.m.taobao.com/app/cn-yz/multi-activity/authCode.html",
            "https://mobile.yangkeduo.com/mdkd/package?tab=ID_CODE",
            "https://m.pinduoduo.net/mdkd/package?tab=ID_CODE",
            "https://h5.m.taobao.com/awp/core/detail.htm",
            "https://mobile.yangkeduo.com/mdkd/package?tab=ID_CODE&from=login"
        )
        identityUrls.forEach { url ->
            assertFalse("身份码页不应被当作登录页：$url", ParcelIdentityWebPolicy.isLoginOrAuthUrl(url))
        }
        // 默认不注入任何裁剪 CSS：仅保留外置字段供未来按精准选择器热更新，
        // 避免宽泛通配符把淘宝弹窗正文隐藏成空壳白条。
        assertEquals("", taobao.injectCss)
        assertEquals("", pdd.injectCss)
        assertFalse(ParcelIdentityWebPolicy.isLoginOrAuthUrl(null))
        assertFalse(ParcelIdentityWebPolicy.isLoginOrAuthUrl(""))
    }

    @Test
    fun `taobao launch targets keep primary alipay cainiao order with encoded urls`() {
        val targets = ParcelIdentityWebPolicy.launchTargets(
            ParcelIdentityWebPolicy.PROVIDER_TAOBAO,
            taobao
        )
        assertEquals(listOf("taobao", "alipay", "cainiao"), targets.map { it.key })

        val primary = targets.first()
        assertEquals(2, primary.schemes.size)
        assertTrue(primary.schemes[0].startsWith("tbopen://m.taobao.com/tbopen/index.html?h5Url="))
        assertTrue(primary.schemes[1].startsWith("taobao://m.taobao.com/tbopen/index.html?h5Url="))
        primary.schemes.forEach { url ->
            assertTrue(
                "h5Url 必须做 URL 编码：$url",
                url.endsWith(
                    "h5Url=https%3A%2F%2Fmarket.m.taobao.com%2Fapp%2Fcn-yz%2Fmulti-activity%2FauthCode.html"
                )
            )
            assertFalse(url.contains("h5Url=https://"))
        }
        assertEquals(listOf("alipays://platformapi/startapp?appId=20000754"), targets[1].schemes)
        assertEquals(listOf("cainiao://"), targets[2].schemes)
    }

    @Test
    fun `pdd launch target keeps four level fallback order`() {
        val targets = ParcelIdentityWebPolicy.launchTargets(
            ParcelIdentityWebPolicy.PROVIDER_PDD,
            pdd
        )
        assertEquals(1, targets.size)
        assertEquals(
            listOf(
                "pinduoduo://com.xunmeng.pinduoduo/mdkd/package?tab=ID_CODE",
                "pinduoduo://mdkd/package?tab=ID_CODE",
                "pinduoduo://"
            ),
            targets.single().schemes
        )
    }

    @Test
    fun `pdd cookie domains cover all required commerce hosts`() {
        val domains = ParcelIdentityWebPolicy.cookieDomainsFor(ParcelIdentityWebPolicy.PROVIDER_PDD)
        listOf(
            "mobile.yangkeduo.com",
            "yangkeduo.com",
            "m.pinduoduo.net",
            "pinduoduo.com",
            "pinduoduo.net"
        ).forEach { domain ->
            assertTrue("缺少 Cookie 域：$domain", domains.contains(domain))
        }
    }
}
