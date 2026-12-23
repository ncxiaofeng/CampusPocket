package com.ecut.campuspocket.data.parcel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 短信 / 通知解析：常见驿站与快递柜模板、多取件码拆分、验证码 / 银行 / 营销拒收、
 * 驿站名归一化、承运商与平台标注、单号后 4 位与手机尾号。
 */
class ParcelTextParserTest {

    private val parser = ParcelTestFixtures.parser

    private fun single(text: String): ParsedParcelNotice {
        val notices = parser.parse(text)
        assertEquals("应只解析出一条：$text", 1, notices.size)
        return notices.first()
    }

    @Test
    fun `parses cainiao station sms with full station, code, phone tail and platform`() {
        val notice = single(
            "【菜鸟驿站】您的包裹已到东华理工广兰校区菜鸟驿站，请凭取件码 1-2-304 到站取件，" +
                "取件时间09:00-21:00，手机尾号1234"
        )
        assertEquals("1-2-304", notice.pickupCode)
        assertEquals("广兰校区菜鸟驿站", notice.stationName)
        // 原始驿站名保留「东华理工」前缀（定位噪声只在归一化时剥离），供详情页回显原文。
        assertEquals("东华理工广兰校区菜鸟驿站", notice.stationRawName)
        assertEquals(ParcelPlatform.TAOBAO_CAINIAO, notice.platform)
        assertEquals("1234", notice.phoneTail4)
        assertNull(notice.carrierCode)
        assertTrue(notice.isPickupReady)
    }

    @Test
    fun `parses duoduo station sms as pdd platform`() {
        val notice = single(
            "【多多驿站】您有快递已到东华理工大学南区多多驿站，取件码：A12-304，请及时取件。拼多多"
        )
        assertEquals("A12-304", notice.pickupCode)
        assertEquals("南区多多驿站", notice.stationName)
        assertEquals(ParcelPlatform.PDD, notice.platform)
        assertTrue(notice.isPickupReady)
    }

    @Test
    fun `parses hive locker sms with 8 digit pure pickup code`() {
        val notice = single(
            "【丰巢】您的快递已到东华理工广兰校区丰巢快递柜，取件码12345678，请及时取件"
        )
        assertEquals("12345678", notice.pickupCode)
        assertEquals("广兰校区丰巢快递柜", notice.stationName)
        assertEquals(ParcelPlatform.OTHER, notice.platform)
        assertTrue(notice.isPickupReady)
    }

    @Test
    fun `parses post easy locker sms with segmented code`() {
        val notice = single(
            "【中邮速递易】您的包裹已存放至北门速递易快递柜，提货码 6-8-1234，请凭码取件"
        )
        assertEquals("6-8-1234", notice.pickupCode)
        assertEquals("北门中邮速递易", notice.stationName)
        assertEquals(ParcelPlatform.OTHER, notice.platform)
    }

    @Test
    fun `parses tuxi, mama station, express supermarket and nearest locker templates`() {
        val tuxi = single("【兔喜生活】您的快件已到南区兔喜生活店，取件码：5-6-7890，请及时取件")
        assertEquals("5-6-7890", tuxi.pickupCode)
        assertEquals("南区兔喜快递超市", tuxi.stationName)

        val mama = single("【妈妈驿站】您的包裹已到东华理工北门妈妈驿站，取件码 7-8-1234，请及时取件")
        assertEquals("7-8-1234", mama.pickupCode)
        assertEquals("北门妈妈驿站", mama.stationName)

        val supermarket = single("【快递超市】您的包裹已到南区快递超市，取件码 8-9-1234，请及时取件")
        assertEquals("8-9-1234", supermarket.pickupCode)
        assertEquals("南区快递超市", supermarket.stationName)

        val neighbor = single("【近邻宝】您的包裹已到西区近邻宝快递柜，取件码：9-8-7654，请及时取件")
        assertEquals("9-8-7654", neighbor.pickupCode)
        assertEquals("西区近邻宝快递柜", neighbor.stationName)
    }

    @Test
    fun `parses sf sms with carrier and 4 digit segmented code`() {
        val notice = single(
            "【顺丰速运】您的快件已到达东华理工北门丰巢快递柜，请凭取件码 3-4-5678 领取"
        )
        assertEquals("3-4-5678", notice.pickupCode)
        assertEquals("北门丰巢快递柜", notice.stationName)
        assertEquals("SF", notice.carrierCode)
        assertEquals(ParcelPlatform.OTHER, notice.platform)
    }

    @Test
    fun `parses jd, douyin and vipshop sources with platform annotation`() {
        val jd = single("【京东】您的包裹已到京东物流广兰校区代收点，取件码 12-3-4567，凭码取件")
        assertEquals("12-3-4567", jd.pickupCode)
        assertEquals("京东物流广兰校区代收点", jd.stationName)
        assertEquals("JD", jd.carrierCode)
        assertEquals(ParcelPlatform.JD, jd.platform)

        val douyin = single("【抖音商城】您的包裹已到南区驿站，取件码 8-9-1234，请及时取件")
        assertEquals("8-9-1234", douyin.pickupCode)
        assertEquals("南区驿站", douyin.stationName)
        assertEquals(ParcelPlatform.DOUYIN, douyin.platform)

        val vipshop = single("【唯品会】您的包裹已到北门菜鸟驿站，取件码 4-5-6789，请及时取件")
        assertEquals("4-5-6789", vipshop.pickupCode)
        assertEquals("北门菜鸟驿站", vipshop.stationName)
        assertEquals(ParcelPlatform.VIPSHOP, vipshop.platform)
        // 菜鸟驿站只是代收点，不应被误标成菜鸟速递承运商。
        assertNull(vipshop.carrierCode)
    }

    @Test
    fun `splits multiple pickup codes from a single sms into separate notices`() {
        val notices = parser.parse(
            "【菜鸟驿站】您的包裹已到广兰校区菜鸟驿站，凭取件码 1-2-304、1-2-305 取件"
        )
        assertEquals(2, notices.size)
        assertEquals(listOf("1-2-304", "1-2-305"), notices.map { it.pickupCode })
        assertEquals(listOf("广兰校区菜鸟驿站", "广兰校区菜鸟驿站"), notices.map { it.stationName })
        assertEquals(listOf(ParcelPlatform.TAOBAO_CAINIAO, ParcelPlatform.TAOBAO_CAINIAO), notices.map { it.platform })
        assertTrue(notices.all { it.isPickupReady })
    }

    @Test
    fun `supports 6 to 8 digit pure codes but not 4 to 5 digit codes`() {
        assertEquals(
            "123456",
            single("【丰巢】您的快递已到北门丰巢快递柜，取件码：123456，请及时取件").pickupCode
        )
        assertEquals(
            "87654321",
            single("【菜鸟驿站】您的包裹已到南区菜鸟驿站，取货码 87654321，请凭码取件").pickupCode
        )
        // 5 位纯数字不是取件码（常见验证码长度），不得提取；但明确到站 + 驿站名仍作为到站通知入库。
        val fiveDigits = single("【丰巢】您的快递已到北门丰巢快递柜，取件码：12345，请及时取件")
        assertNull(fiveDigits.pickupCode)
        assertEquals("北门丰巢快递柜", fiveDigits.stationName)
    }

    @Test
    fun `extracts tracking number tail4 and carrier for sms containing full tracking number`() {
        val notice = single(
            "【中通快递】您的快递 753123456789 已到南区菜鸟驿站，取件码 3-4-5678，手机尾号1234"
        )
        assertEquals("3-4-5678", notice.pickupCode)
        assertEquals("753123456789", notice.trackingNo)
        assertEquals("6789", notice.trackingTail4)
        assertEquals("ZTO", notice.carrierCode)
        assertEquals("1234", notice.phoneTail4)
        assertEquals("南区菜鸟驿站", notice.stationName)
        assertEquals(ParcelPlatform.TAOBAO_CAINIAO, notice.platform)
    }

    @Test
    fun `extracts explicit tracking tail4 when the sms only gives the masked tail`() {
        val notice = single(
            "【顺丰速运】您的快件已到北门丰巢快递柜，单号后4位 9012，取件码 1-2-304，请凭码领取"
        )
        assertEquals("9012", notice.trackingTail4)
        assertNull(notice.trackingNo)
        assertEquals("SF", notice.carrierCode)
    }

    @Test
    fun `arrival notice without pickup code is ingested only with a station name`() {
        val notice = single(
            "【菜鸟驿站】您的包裹已到达东华理工广兰校区菜鸟驿站，请及时取件"
        )
        assertNull(notice.pickupCode)
        assertEquals("广兰校区菜鸟驿站", notice.stationName)
        assertTrue(notice.isPickupReady)

        assertTrue(parser.parse("您的包裹已到达，请及时取件").isEmpty())
    }

    @Test
    fun `rejects verification code bank and marketing texts even when they mention parcels`() {
        val rejected = listOf(
            "【京东快递】您的验证码是 123456，请勿泄露给他人",
            "【菜鸟驿站】您的取件码验证码 1-2-304，请勿泄露",
            "【某银行】您的快递联名信用卡已到，取件码 123456，消费提醒",
            "【菜鸟】快递优惠券大放送，点击领取取件码红包 1-2-304",
            "【拼多多】快递抽奖活动中奖啦，取件码 123456 元现金红包",
            "【某平台】您正在登录，取件码 123456 仅用于本次登录验证，请勿泄露"
        )
        for (text in rejected) {
            assertTrue("应拒收：$text", parser.parse(text).isEmpty())
        }
    }

    @Test
    fun `rejects non parcel texts and tracking only notifications`() {
        val nonParcel = listOf(
            "明天下午三点开会，请带好笔记本",
            "【某电商】您的订单已发货，物流单号SF1234567890123",
            "您的手机号 13800138000 已绑定成功，验证码 123456",
            "【菜鸟驿站】今日天气晴朗，欢迎光临"
        )
        for (text in nonParcel) {
            assertTrue("非取件文本应返回空：$text", parser.parse(text).isEmpty())
        }
        assertNull(parser.parseSingle("明天下午三点开会"))
    }

    @Test
    fun `does not mistake dates times order numbers or phone numbers for pickup codes`() {
        val notices = parser.parse(
            "【丰巢】您的快递已到北门丰巢快递柜，取件码 1-2-304，取件时间2024-01-10 09:00-21:00，" +
                "客服电话400-800-8888，订单号123456789012，手机号13800138000"
        )
        assertEquals(1, notices.size)
        assertEquals("1-2-304", notices.single().pickupCode)
        // 完整 12 位订单号不会被当成取件码；同时也不应误当运单号强行标记承运商。
        assertNull(notices.single().trackingNo)
        assertNull(notices.single().carrierCode)
    }

    @Test
    fun `normalizes full width digits and punctuation in sms`() {
        val notice = single("【菜鸟驿站】您的包裹已到南区菜鸟驿站，取件码：１２－３－４５６７，请及时取件")
        assertEquals("12-3-4567", notice.pickupCode)
        assertEquals("南区菜鸟驿站", notice.stationName)
    }

    @Test
    fun `station with brand first and full location later resolves to the most informative name`() {
        val notice = single(
            "【菜鸟驿站】您的包裹已到东华理工广兰校区菜鸟驿站，取件码 2-3-4567，请及时取件"
        )
        assertEquals("广兰校区菜鸟驿站", notice.stationName)
        assertNotNull(notice.stationName)
        assertFalse(notice.stationName.isNullOrBlank())
    }
}
