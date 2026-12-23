package com.ecut.campuspocket.data.parcel

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ParcelSmsFilterTest {

    private val rules = ParcelTestFixtures.rules

    private val pickupSms =
        "【菜鸟驿站】您的包裹已到东华理工广兰校区菜鸟驿站，请凭取件码 1-2-304 到站取件，手机尾号1234"

    @Test
    fun `accepts pickup sms from service port and courier brand sender`() {
        assertTrue(ParcelSmsFilter.isCandidate("10690001", pickupSms, rules))
        assertTrue(ParcelSmsFilter.isCandidate("菜鸟驿站", pickupSms, rules))
    }

    @Test
    fun `rejects bank verification sms even from 95 service port`() {
        val bank = "【某银行】您的验证码 123456，用于登录手机银行，请勿泄露。"
        assertFalse(ParcelSmsFilter.isCandidate("95588", bank, rules))
    }

    @Test
    fun `rejects marketing sms mentioning courier words`() {
        val marketing = "【菜鸟驿站】快递优惠券大放送，满减红包限时领取！"
        assertFalse(ParcelSmsFilter.isCandidate("10690001", marketing, rules))
    }

    @Test
    fun `rejects courier sender with non parcel body`() {
        assertFalse(ParcelSmsFilter.isCandidate("10690001", "您的快递到了", rules))
    }

    @Test
    fun `rejects unknown non service sender`() {
        assertFalse(ParcelSmsFilter.isCandidate("13800138000", pickupSms, rules))
        assertFalse(ParcelSmsFilter.isCandidate("", pickupSms, rules))
    }

    @Test
    fun `normalizes sender address`() {
        assertTrue(ParcelSmsFilter.isCourierSender(" 菜鸟驿站 "))
        assertTrue(ParcelSmsFilter.isCourierSender("+8610690001"))
        assertFalse(ParcelSmsFilter.isCourierSender("13800138000"))
    }
}
