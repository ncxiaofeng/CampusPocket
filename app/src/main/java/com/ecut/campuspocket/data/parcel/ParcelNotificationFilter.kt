package com.ecut.campuspocket.data.parcel

/**
 * 通知监听的双闸门过滤（纯 JVM，可单测）。
 *
 * 1. **包名白名单**：只接受菜鸟 / 淘宝 / 拼多多 / 京东 / 抖音 / 唯品会 / 顺丰 / 丰巢、
 *    系统短信与微信服务通知等已知来源；其它 App 的通知直接丢弃；
 * 2. **关键词 + 解析闸门**：通知文本必须含快递关键词，并且能被 [ParcelTextParser]
 *    解析出取件信息；普通营销 / 聊天 / 验证码通知不会落盘。
 *
 * 两条闸门是 AND 关系：仅包名命中但正文无关的通知不会入库。
 */
object ParcelNotificationFilter {

    /** 允许监听的包名白名单（短信 / 微信仅用于转发驿站取件通知）。 */
    val PACKAGE_WHITELIST: Set<String> = setOf(
        // 菜鸟 / 淘宝
        "com.cainiao.wireless",
        "com.taobao.taobao",
        "com.taobao.taobao.lite",
        "com.taobao.idlefish",
        // 拼多多
        "com.xunmeng.pinduoduo",
        // 京东
        "com.jingdong.app.mall",
        "com.jingdong.app.mall.lite",
        // 抖音商城
        "com.ss.android.ugc.aweme",
        "com.ss.android.ugc.aweme.lite",
        // 唯品会
        "com.achievo.vipshop",
        // 顺丰 / 丰巢
        "com.sf.activity",
        "com.sf.activity.lite",
        "com.fengchao.app",
        // 系统短信（各厂商短信 App）
        "com.android.mms",
        "com.android.messaging",
        "com.google.android.apps.messaging",
        "com.samsung.android.messaging",
        "com.miui.smsextra",
        "com.oneplus.mms",
        "com.coloros.mms",
        "com.huawei.message",
        "com.hihonor.messaging",
        // 微信服务通知
        "com.tencent.mm"
    )

    /** 快递关键词（命中任意一个才进入解析闸门）。 */
    val KEYWORDS: List<String> = listOf(
        "取件码", "取货码", "提货码", "取件", "取货", "驿站", "快递柜", "丰巢", "菜鸟",
        "多多驿站", "兔喜", "妈妈驿站", "快递", "包裹", "快件", "到件", "待取", "入库",
        "代收点", "快递超市", "速递易", "近邻宝"
    )

    fun isWhitelistedPackage(packageName: String?): Boolean {
        val pkg = packageName?.trim()?.lowercase().orEmpty()
        return pkg.isNotEmpty() && PACKAGE_WHITELIST.any { it.equals(pkg, ignoreCase = true) }
    }

    fun passesKeywordGate(text: String): Boolean =
        text.isNotBlank() && KEYWORDS.any { text.contains(it, ignoreCase = true) }

    /** 最终判定：包名白名单 + 关键词 + 可解析出取件信息。 */
    fun isCandidate(packageName: String?, text: String, rules: ParcelRules): Boolean {
        if (!isWhitelistedPackage(packageName)) return false
        if (!passesKeywordGate(text)) return false
        return ParcelTextParser(rules).parse(text).isNotEmpty()
    }
}
