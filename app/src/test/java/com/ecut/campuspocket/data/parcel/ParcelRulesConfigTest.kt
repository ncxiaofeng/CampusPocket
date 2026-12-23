package com.ecut.campuspocket.data.parcel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 外置规则资产校验：真实入口、scheme 黑名单、承运商覆盖、模板与别名规则，
 * 以及「远端覆盖 → assets → 空规则」的降级优先级。
 */
class ParcelRulesConfigTest {

    private val rules = ParcelTestFixtures.rules
    private val json = ParcelTestFixtures.rulesJson

    @Test
    fun `asset is parseable and declares the expected schema version`() {
        assertEquals(1, rules.schemaVersion)
        assertTrue(rules.isUsable())
        assertTrue(rules.updatedAt.isNotBlank())
    }

    @Test
    fun `taobao cainiao provider uses the real community verified entry and schemes`() {
        val provider = rules.provider("taobao_cainiao")
        assertNotNull(provider)
        provider!!
        assertEquals(ParcelPlatform.TAOBAO_CAINIAO.name, provider.platform)
        assertEquals(
            "https://market.m.taobao.com/app/cn-yz/multi-activity/authCode.html",
            provider.entryUrl
        )
        assertEquals(
            listOf(
                "tbopen://m.taobao.com/tbopen/index.html?h5Url=https%3A%2F%2Fmarket.m.taobao.com%2Fapp%2Fcn-yz%2Fmulti-activity%2FauthCode.html",
                "taobao://m.taobao.com/tbopen/index.html?h5Url=https%3A%2F%2Fmarket.m.taobao.com%2Fapp%2Fcn-yz%2Fmulti-activity%2FauthCode.html",
                "alipays://platformapi/startapp?appId=20000754",
                "cainiao://"
            ),
            provider.fallbackSchemes
        )
        assertEquals(listOf("tbopen", "taobao", "cainiao", "alipays", "intent"), provider.blockedAutoSchemes)
        assertTrue(provider.isAutoBlocked(provider.fallbackSchemes[0]))
        assertTrue(provider.isAutoBlocked("intent://foo"))
        assertFalse(provider.isAutoBlocked("https://market.m.taobao.com/app/cn-yz/multi-activity/authCode.html"))
        assertFalse(provider.isAutoBlocked("tbopenx://nope"))
        // 默认为空：不再注入任何裁剪 CSS，避免把弹窗正文误隐藏成空壳白条。
        assertEquals("", provider.injectCss)
        assertFalse(provider.injectCss.contains("download"))
        assertFalse(provider.injectCss.contains("header"))
    }

    @Test
    fun `pdd provider uses real entry, alternate host and blocked schemes`() {
        val provider = rules.provider("pdd")
        assertNotNull(provider)
        provider!!
        assertEquals(ParcelPlatform.PDD.name, provider.platform)
        assertEquals("https://mobile.yangkeduo.com/mdkd/package?tab=ID_CODE", provider.entryUrl)
        assertTrue(provider.alternateEntryUrls.contains("https://m.pinduoduo.net/mdkd/package?tab=ID_CODE"))
        assertEquals(
            listOf(
                "pinduoduo://com.xunmeng.pinduoduo/mdkd/package?tab=ID_CODE",
                "pinduoduo://mdkd/package?tab=ID_CODE",
                "pinduoduo://"
            ),
            provider.fallbackSchemes
        )
        assertEquals(listOf("pinduoduo", "intent"), provider.blockedAutoSchemes)
        assertTrue(provider.isAutoBlocked(provider.fallbackSchemes[0]))
        assertFalse(provider.isAutoBlocked(provider.entryUrl))
        assertEquals("", provider.injectCss)
    }

    @Test
    fun `provider entries are real urls rather than placeholders`() {
        for ((_, provider) in rules.providers) {
            assertTrue(provider.entryUrl.startsWith("https://"))
            assertFalse(provider.entryUrl.contains("example"))
            assertFalse(provider.entryUrl.contains("your-"))
            assertFalse(provider.entryUrl.contains("..."))
            assertTrue(provider.fallbackSchemes.isNotEmpty())
            assertTrue(provider.blockedAutoSchemes.isNotEmpty())
        }
    }

    @Test
    fun `carrier table covers all required express companies and compiles every regex`() {
        val required = listOf(
            "SF", "YTO", "ZTO", "STO", "YD", "JT", "JD", "EMS",
            "DBL", "CNSD", "DN", "KY", "FW", "SXJD"
        )
        for (code in required) {
            val carrier = rules.carrier(code)
            assertNotNull("缺少承运商规则 $code", carrier)
            carrier!!
            assertEquals(code, carrier.code)
            assertTrue(carrier.name.isNotBlank())
            assertTrue("$code 缺少前缀或正则", carrier.prefixes.isNotEmpty() || carrier.patterns.isNotEmpty())
            assertTrue("$code kuaidi100 编码为空", carrier.kuaidi100Code.isNotBlank())
        }
        // 顺丰强制手机后 4 位；中通支持携带（用于公开接口 phone 参数）。
        assertTrue(rules.carrier("SF")!!.requiresPhoneTail4)
        assertFalse(rules.carrier("YTO")!!.requiresPhoneTail4)
        assertTrue(rules.carrier("ZTO")!!.supportsPhoneTail4)
        // 京东多个前缀都归到同一承运商。
        assertTrue(rules.carrier("JD")!!.prefixes.containsAll(listOf("JD", "JDV", "JDX")))
        // 全部正则必须可编译（资产内转义错误会让线上识别直接失效）。
        for (carrier in rules.carriers) {
            for (pattern in carrier.patterns + carrier.numericPatterns) {
                val compiled = runCatching { Regex(pattern, RegexOption.IGNORE_CASE) }.getOrNull()
                assertNotNull("$carrier 的非法正则: $pattern", compiled)
            }
        }
    }

    @Test
    fun `sms rules cover stations, cabinets, platforms and templates`() {
        val sms = rules.smsAndNotificationRules
        assertTrue(sms.gateKeywords.isNotEmpty())
        assertTrue(sms.pickupSignalKeywords.isNotEmpty())
        assertTrue(sms.rejectKeywords.contains("验证码"))
        assertTrue(sms.rejectKeywords.contains("银行"))
        assertTrue(sms.pickupCodeAnchors.contains("取件码"))
        assertTrue(sms.stationPatterns.isNotEmpty())
        for (pattern in sms.stationPatterns + sms.phoneTailPatterns) {
            assertNotNull(
                "非法规则正则: $pattern",
                runCatching { Regex(pattern, RegexOption.IGNORE_CASE) }.getOrNull()
            )
        }
        val platforms = sms.platformHints.map { it.platform }.toSet()
        assertTrue(platforms.containsAll(listOf("PDD", "JD", "DOUYIN", "VIPSHOP", "TAOBAO_CAINIAO")))
        val templateIds = sms.templates.map { it.id }.toSet()
        assertTrue(
            templateIds.containsAll(
                listOf(
                    "cainiao_station", "pdd_parcel", "duoduo_station", "hive_box", "post_easy_box",
                    "tuxi_station", "mama_station", "express_supermarket", "sf_pickup", "jd_pickup",
                    "douyin_pickup", "vipshop_pickup"
                )
            )
        )
        // 规则资产必须覆盖常见驿站 / 快递柜名称，避免解析器只认菜鸟。
        val allStationPatterns = sms.stationPatterns.joinToString("\n")
        for (keyword in listOf("菜鸟驿站", "多多驿站", "妈妈驿站", "兔喜", "丰巢", "速递易", "近邻宝", "快递超市", "驿站")) {
            assertTrue("站位规则未覆盖 $keyword", allStationPatterns.contains(keyword))
        }
    }

    @Test
    fun `default station alias rules normalize Donghua campus aliases`() {
        val aliases = rules.defaultStationAliases
        assertTrue(aliases.stripPrefixPatterns.isNotEmpty())
        assertTrue(aliases.stripNoisePatterns.any { it.contains("东华理工") })
        val brands = aliases.brandAliases.map { it.canonical }.toSet()
        assertTrue(brands.containsAll(listOf("菜鸟驿站", "多多驿站", "兔喜快递超市", "妈妈驿站", "丰巢快递柜")))
        val locations = aliases.locationAliases.map { it.canonical }.toSet()
        assertTrue(locations.containsAll(listOf("广兰校区", "南区", "北门")))
    }

    @Test
    fun `override json wins over asset and invalid override falls back to asset`() {
        val override = json.replace("\"shunfeng\"", "\"shunfeng_override\"")
        val resolved = ParcelRulesConfig.resolve(assetJson = json, overrideJson = override)
        assertEquals("shunfeng_override", resolved.kuaidi100Code("SF"))
        assertTrue(resolved.isUsable())

        val malformedOverride = ParcelRulesConfig.resolve(assetJson = json, overrideJson = "{not-json")
        assertEquals("shunfeng", malformedOverride.kuaidi100Code("SF"))
        assertTrue(malformedOverride.isUsable())

        val emptyOverride = ParcelRulesConfig.resolve(assetJson = json, overrideJson = "   ")
        assertEquals("shunfeng", emptyOverride.kuaidi100Code("SF"))

        // 覆盖 JSON 语法合法但缺少 providers / carriers：不可用 → 回退 assets。
        val incompleteOverride = ParcelRulesConfig.resolve(assetJson = json, overrideJson = """{"schemaVersion":2}""")
        assertEquals("shunfeng", incompleteOverride.kuaidi100Code("SF"))
        assertTrue(incompleteOverride.isUsable())

        // override 与 asset 都缺失 → 空规则（isUsable=false），不抛异常。
        val none = ParcelRulesConfig.resolve(assetJson = null, overrideJson = null)
        assertFalse(none.isUsable())
        assertNull(none.provider("taobao_cainiao"))

        val brokenAsset = ParcelRulesConfig.resolve(assetJson = "not json", overrideJson = null)
        assertFalse(brokenAsset.isUsable())
    }
}
