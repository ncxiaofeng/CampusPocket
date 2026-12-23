package com.ecut.campuspocket.data.parcel

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ParcelNotificationFilterTest {

    private val rules = ParcelTestFixtures.rules

    private val pickupText =
        "【菜鸟驿站】您的包裹已到东华理工广兰校区菜鸟驿站，请凭取件码 1-2-304 到站取件，手机尾号1234"

    @Test
    fun `accepts whitelisted courier app notification with pickup text`() {
        assertTrue(ParcelNotificationFilter.isCandidate("com.cainiao.wireless", pickupText, rules))
        assertTrue(ParcelNotificationFilter.isCandidate("com.taobao.taobao", pickupText, rules))
        assertTrue(ParcelNotificationFilter.isCandidate("com.xunmeng.pinduoduo", pickupText, rules))
    }

    @Test
    fun `accepts system sms and wechat service notification as whitelisted packages`() {
        assertTrue(ParcelNotificationFilter.isCandidate("com.android.mms", pickupText, rules))
        assertTrue(ParcelNotificationFilter.isCandidate("com.tencent.mm", pickupText, rules))
    }

    @Test
    fun `rejects non whitelisted package even with pickup text`() {
        assertFalse(ParcelNotificationFilter.isCandidate("com.example.other", pickupText, rules))
        assertFalse(ParcelNotificationFilter.isCandidate(null, pickupText, rules))
        assertFalse(ParcelNotificationFilter.isCandidate("", pickupText, rules))
    }

    @Test
    fun `rejects whitelisted package without parcel keywords`() {
        assertFalse(
            ParcelNotificationFilter.isCandidate(
                "com.cainiao.wireless",
                "您有一条新的好友消息，点击查看",
                rules
            )
        )
    }

    @Test
    fun `rejects whitelisted package with marketing text that parser refuses`() {
        assertFalse(
            ParcelNotificationFilter.isCandidate(
                "com.taobao.taobao",
                "【菜鸟驿站】快递优惠券大放送，满减红包限时领取！",
                rules
            )
        )
    }

    @Test
    fun `rejects keyword only text that cannot produce pickup notice`() {
        assertFalse(
            ParcelNotificationFilter.isCandidate(
                "com.cainiao.wireless",
                "您的快递到了",
                rules
            )
        )
    }
}
