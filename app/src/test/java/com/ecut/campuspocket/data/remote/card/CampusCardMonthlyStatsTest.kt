package com.ecut.campuspocket.data.remote.card

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

/**
 * 校园卡「本月消费 / 本月充值」纯函数汇总单测。
 *
 * 覆盖 T1 回归点：
 * 1. 12 月基准日期下，`12-02 11:34` 的 +10.00 充值 / -10.00 消费各计 1 笔，`11-30` 上月流水不计入；
 * 2. 兼容 `yyyy-MM-dd HH:mm:ss`、`yyyy/MM/dd`、`yyyyMMdd`、无年份 `MM-dd HH:mm` 等日期格式；
 * 3. 无年份流水按基准日期倒推年份：1 月看到的 12 月流水归去年，且不误算进 1 月；
 * 4. 服务端 `MONTHBILL` 返回 `0.00 / 0 笔` 时被本地当月流水正确纠偏；
 * 5. 收支类型兼容 `isRecharge`、金额正负号与业务文案关键词。
 */
class CampusCardMonthlyStatsTest {

    /** 用户在 12 月反馈问题的基准日期。 */
    private val december = LocalDate.of(2026, 12, 13)

    private fun bill(
        time: String,
        amount: Double,
        isRecharge: Boolean,
        location: String = "",
        machine: String = "",
        typeCode: String = ""
    ) = CampusCardBill(
        time = time,
        location = location,
        amount = amount,
        isRecharge = isRecharge,
        machine = machine,
        typeCode = typeCode
    )

    private fun overview(
        monthSpend: Double = 0.0,
        monthSpendCount: Int = 0,
        monthRecharge: Double = 0.0,
        monthRechargeCount: Int = 0
    ) = CampusCardOverview(
        balance = 42.50,
        cardState = "正常",
        cardNumber = "6222000011112222",
        monthSpend = monthSpend,
        monthRecharge = monthRecharge,
        monthSpendCount = monthSpendCount,
        monthRechargeCount = monthRechargeCount
    )

    // =========================================================================================
    // 1. 12 月流水回归：只统计当月，11 月不计入
    // =========================================================================================

    @Test
    fun `december bills are counted and november bill is excluded`() {
        val bills = listOf(
            bill(time = "12-02 11:34", amount = 10.00, isRecharge = true),
            bill(time = "12-02 11:34", amount = -10.00, isRecharge = false),
            bill(time = "11-30 12:56", amount = -7.50, isRecharge = false)
        )

        val summary = summarizeMonthlyBills(bills, december)

        assertEquals(10.00, summary.monthSpend, 0.0001)
        assertEquals(1, summary.monthSpendCount)
        assertEquals(10.00, summary.monthRecharge, 0.0001)
        assertEquals(1, summary.monthRechargeCount)
    }

    @Test
    fun `statistics use absolute amounts for signed bills`() {
        val bills = listOf(
            bill(time = "2026-12-05 08:00:00", amount = -12.34, isRecharge = false),
            bill(time = "2026-12-06 09:00:00", amount = 56.78, isRecharge = true)
        )

        val summary = summarizeMonthlyBills(bills, december)

        assertEquals(12.34, summary.monthSpend, 0.0001)
        assertEquals(1, summary.monthSpendCount)
        assertEquals(56.78, summary.monthRecharge, 0.0001)
        assertEquals(1, summary.monthRechargeCount)
    }

    // =========================================================================================
    // 2. 多日期格式解析
    // =========================================================================================

    @Test
    fun `parses supported campus card date formats`() {
        val expected = LocalDate.of(2026, 12, 2)

        assertEquals(expected, parseCampusCardBillDate("2026-12-02 11:34:56", december))
        assertEquals(expected, parseCampusCardBillDate("2026-12-02 11:34", december))
        assertEquals(expected, parseCampusCardBillDate("2026-12-02", december))
        assertEquals(expected, parseCampusCardBillDate("2026/12/02 08:05", december))
        assertEquals(expected, parseCampusCardBillDate("2026/12/02", december))
        assertEquals(expected, parseCampusCardBillDate("20261202", december))
        assertEquals(expected, parseCampusCardBillDate("2026年12月2日 11:34", december))
    }

    @Test
    fun `parses yearless month and day formats`() {
        assertEquals(LocalDate.of(2026, 12, 2), parseCampusCardBillDate("12-02 11:34", december))
        assertEquals(LocalDate.of(2026, 12, 2), parseCampusCardBillDate("12-02", december))
        assertEquals(LocalDate.of(2026, 12, 2), parseCampusCardBillDate("12/2 11:34", december))
        assertEquals(LocalDate.of(2026, 11, 30), parseCampusCardBillDate("11-30 12:56", december))
    }

    @Test
    fun `date summary merges different formats within the same month`() {
        val bills = listOf(
            bill(time = "2026-12-01 08:00:00", amount = 1.00, isRecharge = true),
            bill(time = "2026/12/02", amount = 2.00, isRecharge = true),
            bill(time = "20261203", amount = 3.00, isRecharge = true),
            bill(time = "12-04 09:30", amount = 4.00, isRecharge = true)
        )

        val summary = summarizeMonthlyBills(bills, december)

        assertEquals(10.00, summary.monthRecharge, 0.0001)
        assertEquals(4, summary.monthRechargeCount)
    }

    @Test
    fun `invalid or empty bill time is ignored`() {
        val bills = listOf(
            bill(time = "", amount = 10.00, isRecharge = true),
            bill(time = "unknown-time", amount = 10.00, isRecharge = true),
            bill(time = "02-30 10:00", amount = 10.00, isRecharge = true)
        )

        val summary = summarizeMonthlyBills(bills, december)

        assertEquals(0.0, summary.monthRecharge, 0.0001)
        assertEquals(0, summary.monthRechargeCount)
        assertNull(parseCampusCardBillDate("02-30 10:00", december))
    }

    // =========================================================================================
    // 3. 跨年倒推：1 月回看 12 月流水归去年
    // =========================================================================================

    @Test
    fun `december bill read in january belongs to previous year`() {
        val january = LocalDate.of(2027, 1, 5)

        assertEquals(
            LocalDate.of(2026, 12, 28),
            parseCampusCardBillDate("12-28 09:10", january)
        )

        val bills = listOf(bill(time = "12-28 09:10", amount = -8.00, isRecharge = false))
        val januarySummary = summarizeMonthlyBills(bills, january)

        // 12 月流水不能误算进 1 月。
        assertEquals(0.00, januarySummary.monthSpend, 0.0001)
        assertEquals(0, januarySummary.monthSpendCount)

        // 以 12 月为基准时，同一批流水正常计入 2026 年 12 月。
        val decemberSummary = summarizeMonthlyBills(bills, LocalDate.of(2026, 12, 31))
        assertEquals(8.00, decemberSummary.monthSpend, 0.0001)
        assertEquals(1, decemberSummary.monthSpendCount)
    }

    @Test
    fun `december bills still belong to current year in december`() {
        assertEquals(
            LocalDate.of(2026, 12, 2),
            parseCampusCardBillDate("12-02 11:34", december)
        )
    }

    // =========================================================================================
    // 4. 与服务端 MONTHBILL 对齐
    // =========================================================================================

    @Test
    fun `zero monthbill is corrected by current month bills`() {
        val server = overview(monthSpend = 0.0, monthSpendCount = 0, monthRecharge = 0.0, monthRechargeCount = 0)
        val bills = listOf(
            bill(time = "12-02 11:34", amount = 10.00, isRecharge = true),
            bill(time = "12-02 11:34", amount = -10.00, isRecharge = false),
            bill(time = "11-30 12:56", amount = -10.00, isRecharge = false)
        )

        val reconciled = reconcileCampusCardOverview(server, bills, december)

        assertEquals(10.00, reconciled.monthSpend, 0.0001)
        assertEquals(1, reconciled.monthSpendCount)
        assertEquals(10.00, reconciled.monthRecharge, 0.0001)
        assertEquals(1, reconciled.monthRechargeCount)
        // 余额/卡号等其它字段保持不变。
        assertEquals(42.50, reconciled.balance, 0.0001)
        assertEquals("正常", reconciled.cardState)
        assertEquals("6222000011112222", reconciled.cardNumber)
    }

    @Test
    fun `more complete server totals are kept`() {
        val server = overview(monthSpend = 25.50, monthSpendCount = 3, monthRecharge = 50.00, monthRechargeCount = 2)
        val bills = listOf(
            bill(time = "12-02 11:34", amount = 10.00, isRecharge = true),
            bill(time = "12-02 11:34", amount = -10.00, isRecharge = false)
        )

        val reconciled = reconcileCampusCardOverview(server, bills, december)

        assertEquals(25.50, reconciled.monthSpend, 0.0001)
        assertEquals(3, reconciled.monthSpendCount)
        assertEquals(50.00, reconciled.monthRecharge, 0.0001)
        assertEquals(2, reconciled.monthRechargeCount)
    }

    @Test
    fun `reconcile picks the more complete value per field`() {
        // 服务端只统计到消费，充值仍是 0；本地流水能补齐充值。
        val server = overview(monthSpend = 30.00, monthSpendCount = 2, monthRecharge = 0.0, monthRechargeCount = 0)
        val bills = listOf(
            bill(time = "12-02 11:34", amount = -10.00, isRecharge = false),
            bill(time = "12-02 11:34", amount = 10.00, isRecharge = true)
        )

        val reconciled = reconcileCampusCardOverview(server, bills, december)

        assertEquals(30.00, reconciled.monthSpend, 0.0001)
        assertEquals(2, reconciled.monthSpendCount)
        assertEquals(10.00, reconciled.monthRecharge, 0.0001)
        assertEquals(1, reconciled.monthRechargeCount)
    }

    @Test
    fun `reconcile reflects newly appended page items`() {
        val server = overview()
        val pageOne = listOf(bill(time = "12-02 11:34", amount = -10.00, isRecharge = false))
        val pageTwo = pageOne + listOf(bill(time = "12-03 12:00", amount = -5.00, isRecharge = false))

        val first = reconcileCampusCardOverview(server, pageOne, december)
        assertEquals(10.00, first.monthSpend, 0.0001)
        assertEquals(1, first.monthSpendCount)

        // loadMore 后按全部已加载流水重算，不能只保留第一页。
        val afterMore = reconcileCampusCardOverview(server, pageTwo, december)
        assertEquals(15.00, afterMore.monthSpend, 0.0001)
        assertEquals(2, afterMore.monthSpendCount)
    }

    // =========================================================================================
    // 5. 收支类型判定：isRecharge / 金额符号 / 业务文案
    // =========================================================================================

    @Test
    fun `classifies by business keywords when flag is ambiguous`() {
        val bills = listOf(
            bill(time = "12-02 09:00", amount = 20.00, isRecharge = false, location = "支付宝圈存"),
            bill(time = "12-03 12:00", amount = 15.00, isRecharge = false, location = "一卡通补助"),
            bill(time = "12-04 18:00", amount = 5.00, isRecharge = false, location = "第三食堂消费"),
            bill(time = "12-05 19:00", amount = 3.00, isRecharge = false, location = "图书馆扣款")
        )

        val summary = summarizeMonthlyBills(bills, december)

        assertEquals(8.00, summary.monthSpend, 0.0001)
        assertEquals(2, summary.monthSpendCount)
        assertEquals(35.00, summary.monthRecharge, 0.0001)
        assertEquals(2, summary.monthRechargeCount)
    }

    @Test
    fun `classifies by recharge flag when amounts are unsigned`() {
        val bills = listOf(
            bill(time = "12-02 09:00", amount = 20.00, isRecharge = true),
            bill(time = "12-03 12:00", amount = 8.00, isRecharge = false)
        )

        val summary = summarizeMonthlyBills(bills, december)

        assertEquals(20.00, summary.monthRecharge, 0.0001)
        assertEquals(1, summary.monthRechargeCount)
        assertEquals(8.00, summary.monthSpend, 0.0001)
        assertEquals(1, summary.monthSpendCount)
    }

    @Test
    fun `negative amounts are always consumption`() {
        val bills = listOf(
            bill(time = "12-02 09:00", amount = -18.00, isRecharge = false),
            // 即使服务端标记冲突，负数流水也按消费统计，绝不虚增充值。
            bill(time = "12-03 12:00", amount = -7.00, isRecharge = true)
        )

        val summary = summarizeMonthlyBills(bills, december)

        assertEquals(25.00, summary.monthSpend, 0.0001)
        assertEquals(2, summary.monthSpendCount)
        assertEquals(0.00, summary.monthRecharge, 0.0001)
        assertEquals(0, summary.monthRechargeCount)
    }
}
