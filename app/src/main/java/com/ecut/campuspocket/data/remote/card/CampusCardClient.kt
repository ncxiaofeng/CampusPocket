package com.ecut.campuspocket.data.remote.card

import com.ecut.campuspocket.network.CampusEndpoints
import com.ecut.campuspocket.network.CasSsoManager
import com.ecut.campuspocket.network.SessionExpiredException
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.abs
import kotlin.math.round

data class CampusCardOverview(
    val balance: Double,
    val cardState: String,
    val cardNumber: String,
    val monthSpend: Double,
    val monthRecharge: Double,
    val monthSpendCount: Int,
    val monthRechargeCount: Int
)

data class CampusCardBill(
    val time: String,
    val location: String,
    val amount: Double,
    val isRecharge: Boolean,
    val machine: String,
    val typeCode: String
)

data class CampusCardBillPage(
    val items: List<CampusCardBill>,
    val total: Int
)

/**
 * 当月流水汇总结果（金额取绝对值）。
 *
 * 服务端 `MONTHBILL` 的月账单有时会滞后或没有计入当月流水（例如 12 月返回 `0.00 / 0 笔`），
 * 而 `fetchBills` 里已经有真实的 `12-02` 记录。这里用本地流水汇总出同一口径的消费/充值统计，
 * 供 [reconcileCampusCardOverview] 与服务端返回值对齐。
 */
data class CampusCardMonthlySummary(
    val monthSpend: Double = 0.0,
    val monthSpendCount: Int = 0,
    val monthRecharge: Double = 0.0,
    val monthRechargeCount: Int = 0
)

/** 流水时间里的日期部分，兼容 `2026-12-02 11:34:56` / `2026/12/02` / `20261202` / `12-02 11:34`。 */
private val CAMPUS_CARD_FULL_DATE = Regex("""^(\d{4})[-/.年](\d{1,2})[-/.月](\d{1,2})日?$""")
private val CAMPUS_CARD_SHORT_DATE = Regex("""^(\d{1,2})[-/.月](\d{1,2})日?$""")

/** 充值类业务文案；配合金额正负号、`isRecharge` 一起判断，避免接口字段差异漏算。 */
private val CAMPUS_CARD_RECHARGE_KEYWORDS = listOf("充值", "圈存", "补助")
/** 消费类业务文案。 */
private val CAMPUS_CARD_SPEND_KEYWORDS = listOf("消费", "支出", "扣款")

/**
 * 解析一卡通流水的日期（只取日期，时分秒不影响按月汇总）。
 *
 * 无年份的格式（`12-02 11:34`、`M-d`）基于 [referenceDate] 倒推归属年份：
 * 月份晚于基准月时视为上一年（1 月看 12 月流水归去年），否则归基准年
 * （12 月看 12 月流水仍归今年）。绝不使用 0 基的 `Calendar.MONTH`。
 */
internal fun parseCampusCardBillDate(
    raw: String,
    referenceDate: LocalDate = LocalDate.now()
): LocalDate? {
    val token = raw.trim()
        .substringBefore(' ')
        .substringBefore('\t')
        .substringBefore('T')
        .substringBefore('t')
        .trim()
    if (token.isEmpty()) return null

    CAMPUS_CARD_FULL_DATE.find(token)?.let { match ->
        return localDateOrNull(
            year = match.groupValues[1].toInt(),
            month = match.groupValues[2].toInt(),
            day = match.groupValues[3].toInt()
        )
    }

    if (token.length == 8 && token.all { it.isDigit() }) {
        return localDateOrNull(
            year = token.substring(0, 4).toInt(),
            month = token.substring(4, 6).toInt(),
            day = token.substring(6, 8).toInt()
        )
    }

    CAMPUS_CARD_SHORT_DATE.find(token)?.let { match ->
        val month = match.groupValues[1].toInt()
        val day = match.groupValues[2].toInt()
        val year = if (month > referenceDate.monthValue) {
            referenceDate.year - 1
        } else {
            referenceDate.year
        }
        return localDateOrNull(year = year, month = month, day = day)
    }

    return null
}

private fun localDateOrNull(year: Int, month: Int, day: Int): LocalDate? =
    runCatching { LocalDate.of(year, month, day) }.getOrNull()

/**
 * 判断一条流水属于充值还是消费。
 *
 * 依次兼容：金额正负号 > 业务文案关键词 > 服务端 `isRecharge` 标记。
 * 负数一定是消费；文案同时出现两类关键词时视为不可判定，继续看 `isRecharge`，
 * 避免接口字段差异把消费算成充值。
 */
internal fun CampusCardBill.isRechargeRecord(): Boolean {
    if (amount < 0.0) return false
    val text = "$location $machine $typeCode"
    val hasRechargeText = CAMPUS_CARD_RECHARGE_KEYWORDS.any { text.contains(it) }
    val hasSpendText = CAMPUS_CARD_SPEND_KEYWORDS.any { text.contains(it) }
    if (hasRechargeText != hasSpendText) return hasRechargeText
    return isRecharge
}

/**
 * 把当月流水汇总成与服务端 `MONTHBILL` 同口径的消费/充值统计。
 *
 * 金额一律取绝对值；无法解析时间或金额非法的流水直接忽略，不会污染当月统计。
 */
internal fun summarizeMonthlyBills(
    bills: List<CampusCardBill>,
    referenceDate: LocalDate = LocalDate.now()
): CampusCardMonthlySummary {
    val target = YearMonth.from(referenceDate)
    var spend = 0.0
    var spendCount = 0
    var recharge = 0.0
    var rechargeCount = 0
    bills.forEach { bill ->
        val date = parseCampusCardBillDate(bill.time, referenceDate) ?: return@forEach
        if (YearMonth.from(date) != target) return@forEach
        val value = abs(bill.amount)
        if (value == 0.0 || value.isNaN() || value.isInfinite()) return@forEach
        if (bill.isRechargeRecord()) {
            recharge += value
            rechargeCount += 1
        } else {
            spend += value
            spendCount += 1
        }
    }
    return CampusCardMonthlySummary(
        monthSpend = roundToCents(spend),
        monthSpendCount = spendCount,
        monthRecharge = roundToCents(recharge),
        monthRechargeCount = rechargeCount
    )
}

/**
 * 用本地当月流水修正服务端 `MONTHBILL`：金额/笔数哪边更完整取哪边。
 *
 * 典型场景是服务端月账单滞后返回 `0.00 / 0 笔`，而首页流水里已经拉回了当月记录；
 * 分页加载更多流水后重新调用本函数即可继续补齐，不会因分页漏算。
 */
internal fun reconcileCampusCardOverview(
    overview: CampusCardOverview,
    bills: List<CampusCardBill>,
    referenceDate: LocalDate = LocalDate.now()
): CampusCardOverview {
    val summary = summarizeMonthlyBills(bills, referenceDate)
    return overview.copy(
        monthSpend = maxOf(overview.monthSpend, summary.monthSpend),
        monthSpendCount = maxOf(overview.monthSpendCount, summary.monthSpendCount),
        monthRecharge = maxOf(overview.monthRecharge, summary.monthRecharge),
        monthRechargeCount = maxOf(overview.monthRechargeCount, summary.monthRechargeCount)
    )
}

private fun roundToCents(value: Double): Double = round(value * 100.0) / 100.0

/**
 * ehall 一卡通只读接口。
 *
 * 需要先在“校园卡”官方页完成统一认证；CampusWebPageScreen 会把 ehall 会话 Cookie
 * 存进加密库，这里通过 CampusCookieJar 注入。
 */
class CampusCardClient(
    private val client: OkHttpClient,
    private val baseUrl: String = CampusEndpoints.EHALL_BASE_URL,
    private val ssoManager: CasSsoManager? = null,
    private val sessionRecovery: (suspend () -> Boolean)? = null
) {

    suspend fun fetchOverview(): CampusCardOverview = withContext(Dispatchers.IO) {
        val info = postData(
            path = "/psfw/sys/psxykapp/modules/WisCardViewController/getWisCardInformation.do",
            payload = """{"XFNY":"${YearMonth.now()}"}"""
        )
        val infoData = info.objOrNull("data")
        val csxx = infoData?.objOrNull("CSXX")
        val csdm = csxx?.string("CSDM").orEmpty()
        val jkfs = csxx?.string("JKFS").orEmpty()
        val base = postData(
            path = "/psfw/sys/psxykapp/modules/CampusCardActionController/queryBaseInfo.do",
            payload = """{"CSDM":"$csdm","JKFS":"$jkfs"}"""
        )
        val baseData = base.objOrNull("data")
        val month = infoData?.objOrNull("MONTHBILL")
        CampusCardOverview(
            balance = baseData?.double("BALANCE") ?: 0.0,
            cardState = baseData?.string("CARD_STATE").orEmpty(),
            cardNumber = baseData?.string("CARD_ACCNUM").orEmpty(),
            monthSpend = month?.double("XFJE") ?: 0.0,
            monthRecharge = month?.double("CZJE") ?: 0.0,
            monthSpendCount = month?.int("XFZS") ?: 0,
            monthRechargeCount = month?.int("CZZS") ?: 0
        )
    }

    suspend fun fetchBills(page: Int, pageSize: Int): CampusCardBillPage =
        withContext(Dispatchers.IO) {
            val payload =
                """{"pagenum":${page.coerceAtLeast(1)},""" +
                    """"pagesize":${pageSize.coerceIn(1, 100)},"querySetting":"[]"}"""
            val root = postData(
                path = "/psfw/sys/psxykapp/modules/WisCardViewController/getWisCardBill.do",
                payload = payload
            )
            val data = root.objOrNull("data")
            val items = data?.arrOrNull("BILL_ARRAY")?.mapNotNull { element ->
                val item = element.takeIf { it.isJsonObject }?.asJsonObject
                    ?: return@mapNotNull null
                val amount = item.double("JE")
                CampusCardBill(
                    time = item.string("SJ"),
                    location = item.string("ZDMC"),
                    amount = amount,
                    isRecharge = item.string("XFFS") == "1",
                    machine = item.string("MC"),
                    typeCode = item.string("LXDM")
                )
            }.orEmpty()
            val total = data?.objOrNull("COUNT")?.int("COUNT") ?: items.size
            CampusCardBillPage(items = items, total = total)
        }

    /**
     * ehall 会话过期时，先用 CASTGC 静默换票 + 打开一次卡片页（建立 psxykapp 应用上下文），
     * 再重试一次；主凭据也失效才提示用户登录。
     *
     * 401/403 既可能是会话失效，也可能是 ehall 的“当前角色权限不足”；
     * 两种都先重建会话重试一次，避免把本可以自愈的 403 直接抛给用户。
     */
    private suspend fun postData(path: String, payload: String): JsonObject {
        var response = postDataRaw(path, payload)
        if (response.sessionExpired) {
            var renewed = ssoManager
                ?.ensureServiceSession(CampusEndpoints.EHALL_CARD_SERVICE_URL) == true
            val recovery = sessionRecovery
            if (!renewed && recovery != null) {
                val recovered = runCatching { recovery.invoke() }.getOrDefault(false)
                if (recovered) {
                    renewed = ssoManager
                        ?.ensureServiceSession(CampusEndpoints.EHALL_CARD_SERVICE_URL) == true
                }
            }
            if (!renewed) {
                throw SessionExpiredException("统一认证已过期，请重新登录")
            }
            primeCardPage()
            response = postDataRaw(path, payload)
            if (response.sessionExpired) {
                throw SessionExpiredException("一卡通接口拒绝了当前会话，请打开校园卡官方页刷新一次")
            }
        }
        val text = response.body
        val root = try {
            JsonParser.parseString(text).asJsonObject
        } catch (exception: Exception) {
            throw IOException("一卡通返回数据无法解析", exception)
        }
        val code = root.get("code")?.takeIf { !it.isJsonNull }?.asString
        if (code != "0") {
            throw IOException(
                root.get("msg")?.takeIf { !it.isJsonNull }?.asString
                    ?: "一卡通系统返回错误"
            )
        }
        return root
    }

    /**
     * 用浏览器的方式把 ehall 卡片页“预热”一次。
     *
     * 只靠 CAS 换票得到的 `MOD_AUTH_CAS` 可能还没有 psxykapp 的应用/角色上下文；
     * 官方页面加载时会请求 getAppConfig / emappagelog，这里按同样顺序补上。
     * 全部按尽力而为处理，失败不影响后续原接口重试。
     */
    private suspend fun primeCardPage() {
        val urls = listOf(
            CampusEndpoints.EHALL_CARD_SERVICE_URL,
            "$baseUrl/psfw/sys/xgpspubapp/indexmenu/getAppConfig.do" +
                "?appId=$CARD_APP_ID&appName=psxykapp",
            "$baseUrl/psfw/sys/emappagelog/config/psxykapp.do"
        )
        urls.forEach { url ->
            runCatching {
                val request = Request.Builder()
                    .url(url)
                    .header("User-Agent", CampusEndpoints.DESKTOP_USER_AGENT)
                    .header("Referer", CampusEndpoints.EHALL_CARD_SERVICE_URL)
                    .get()
                    .build()
                client.newCall(request).execute().use { response ->
                    response.body?.string()
                }
            }
        }
    }

    private fun postDataRaw(path: String, payload: String): RawResponse {
        val body = FormBody.Builder().add("data", payload).build()
        val request = Request.Builder()
            .url(baseUrl + path)
            .post(body)
            .header("User-Agent", CampusEndpoints.DESKTOP_USER_AGENT)
            .header("Accept", "application/json, text/javascript, */*; q=0.01")
            .header("X-Requested-With", "XMLHttpRequest")
            .header("Content-Type", "application/x-www-form-urlencoded;charset=UTF-8")
            .header("Referer", CampusEndpoints.EHALL_CARD_SERVICE_URL)
            .build()
        client.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            val status = response.code
            // 401/403：会话失效或 ehall 角色权限不足，交给 postData 重建会话后重试。
            if (status == 401 || status == 403) {
                return RawResponse(text, sessionExpired = true, status = status)
            }
            if (!response.isSuccessful) {
                throw IOException("一卡通系统返回 $status")
            }
            val expired = text.contains("authserver") ||
                text.contains("login_slogin") ||
                text.trimStart().startsWith("<")
            return RawResponse(text, expired, status)
        }
    }

    private data class RawResponse(
        val body: String,
        val sessionExpired: Boolean,
        val status: Int
    )

    private fun JsonObject.objOrNull(key: String): JsonObject? {
        val value = get(key) ?: return null
        return if (value.isJsonObject) value.asJsonObject else null
    }

    private fun JsonObject.arrOrNull(key: String): com.google.gson.JsonArray? {
        val value = get(key) ?: return null
        return if (value.isJsonArray) value.asJsonArray else null
    }

    private fun JsonObject.string(key: String): String {
        val value = get(key) ?: return ""
        if (value.isJsonNull || !value.isJsonPrimitive) return ""
        return runCatching { value.asString }.getOrDefault("")
    }

    private fun JsonObject.double(key: String): Double {
        val value = get(key) ?: return 0.0
        if (value.isJsonNull || !value.isJsonPrimitive) return 0.0
        return runCatching { value.asDouble }
            .getOrElse { value.asString.toDoubleOrNull() ?: 0.0 }
    }

    private fun JsonObject.int(key: String): Int {
        val value = get(key) ?: return 0
        if (value.isJsonNull || !value.isJsonPrimitive) return 0
        return runCatching { value.asInt }
            .getOrElse { value.asString.toIntOrNull() ?: 0 }
    }

    private companion object {
        /** ehall 里 psxykapp（一卡通）的应用 ID，来自官方页面 getAppConfig 请求。 */
        const val CARD_APP_ID = "5476902092873882"
    }
}
