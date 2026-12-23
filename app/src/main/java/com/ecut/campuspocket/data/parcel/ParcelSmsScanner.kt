package com.ecut.campuspocket.data.parcel

import android.content.Context
import android.provider.Telephony

/** 一条通过快递闸门过滤的短信。 */
data class ParcelSmsMessage(
    val id: Long = 0L,
    val address: String,
    val body: String,
    val date: Long
)

/**
 * 短信候选过滤（纯 JVM，可单测）。
 *
 * 双闸门：
 * 1. 发送方像快递服务号 / 快递品牌（或 1069 / 95 开头的服务端口）；
 * 2. 正文必须能被 [ParcelTextParser] 解析出取件信息——验证码 / 银行 / 营销短信
 *    即使同时出现「快递」也会被解析器的拒收词与信号词挡掉，返回 false。
 */
object ParcelSmsFilter {

    private val SENDER_KEYWORDS = listOf(
        "菜鸟", "快递", "驿站", "丰巢", "速递", "物流", "顺丰", "中通", "圆通", "申通", "韵达",
        "极兔", "京东", "拼多多", "多多", "兔喜", "妈妈驿站", "邮政", "EMS", "德邦", "跨越",
        "丹鸟", "淘宝", "天猫", "唯品会", "抖音", "菜鸟裹裹"
    )

    fun normalizeAddress(address: String?): String = address?.trim()?.uppercase().orEmpty()

    /** 发送方是否像快递服务号（中文品牌名 / 106 或 95 开头的服务端口）。 */
    fun isCourierSender(address: String?): Boolean {
        val normalized = normalizeAddress(address)
        if (normalized.isEmpty()) return false
        if (normalized.any { it in '\u4e00'..'\u9fa5' }) {
            return SENDER_KEYWORDS.any { normalized.contains(it.uppercase()) }
        }
        val digits = normalized.filter { it.isDigit() }
        if (digits.isEmpty()) return false
        return digits.startsWith("106") || digits.startsWith("95") || digits.startsWith("86106")
    }

    /**
     * 该短信是否值得入库：
     * 发送方闸门（快递服务号）与正文解析闸门同时通过。
     */
    fun isCandidate(address: String?, body: String, rules: ParcelRules): Boolean {
        if (body.isBlank()) return false
        if (!isCourierSender(address)) return false
        val notices = ParcelTextParser(rules).parse(body)
        return notices.isNotEmpty()
    }
}

/**
 * 可选的短信只读扫描器。
 *
 * - 仅在用户主动点击「扫描近期短信」且运行时授予 `READ_SMS` 后调用；
 * - 只读 `Telephony.Sms.Inbox`，不写短信、不发短信、不读彩信 / 联系人；
 * - 扫描近 [DEFAULT_DAYS] 天，逐条走 [ParcelSmsFilter] 严格过滤，最多 [MAX_MESSAGES] 条；
 * - 未授权 / 查询失败时静默返回空列表（调用方已在 UI 层做权限引导）。
 */
class ParcelSmsScanner(
    context: Context,
    private val rulesProvider: () -> ParcelRules
) {

    private val appContext: Context = context.applicationContext

    fun scanRecent(
        days: Int = DEFAULT_DAYS,
        now: Long = System.currentTimeMillis()
    ): List<ParcelSmsMessage> {
        val rules = rulesProvider()
        val since = now - days.coerceAtLeast(1) * DAY_MILLIS
        val uri = Telephony.Sms.Inbox.CONTENT_URI
        val projection = arrayOf(
            Telephony.Sms._ID,
            Telephony.Sms.ADDRESS,
            Telephony.Sms.BODY,
            Telephony.Sms.DATE
        )
        val selection = "${Telephony.Sms.DATE} >= ? AND ${Telephony.Sms.DATE} <= ?"
        val selectionArgs = arrayOf(since.toString(), now.toString())
        val result = mutableListOf<ParcelSmsMessage>()
        runCatching {
            appContext.contentResolver.query(
                uri,
                projection,
                selection,
                selectionArgs,
                "${Telephony.Sms.DATE} DESC"
            )?.use { cursor ->
                val idIndex = cursor.getColumnIndex(Telephony.Sms._ID)
                val addressIndex = cursor.getColumnIndex(Telephony.Sms.ADDRESS)
                val bodyIndex = cursor.getColumnIndex(Telephony.Sms.BODY)
                val dateIndex = cursor.getColumnIndex(Telephony.Sms.DATE)
                while (cursor.moveToNext() && result.size < MAX_MESSAGES) {
                    val body = if (bodyIndex >= 0) cursor.getString(bodyIndex).orEmpty() else ""
                    val address = if (addressIndex >= 0) cursor.getString(addressIndex).orEmpty() else ""
                    val date = if (dateIndex >= 0) cursor.getLong(dateIndex) else 0L
                    val id = if (idIndex >= 0) cursor.getLong(idIndex) else 0L
                    if (!ParcelSmsFilter.isCandidate(address, body, rules)) continue
                    result += ParcelSmsMessage(id = id, address = address, body = body, date = date)
                }
            }
        }
        return result
    }

    companion object {
        const val DEFAULT_DAYS = 14
        const val MAX_MESSAGES = 200
        private const val DAY_MILLIS = 24L * 60L * 60L * 1000L
    }

    /**
     * 扫描并批量送入 [ParcelRepository] 去重分类（来源标记为 [ParcelRawSource.SMS]）。
     * 返回 `(命中的快递短信数, 解析出的取件信息条数)`。
     */
    suspend fun scanAndIngest(
        repository: ParcelRepository,
        days: Int = DEFAULT_DAYS,
        now: Long = System.currentTimeMillis()
    ): Pair<Int, Int> {
        val messages = scanRecent(days = days, now = now)
        var parsedCount = 0
        for (message in messages) {
            parsedCount += repository.ingestText(
                rawText = message.body,
                source = ParcelRawSource.SMS,
                at = message.date
            ).size
        }
        return messages.size to parsedCount
    }
}
