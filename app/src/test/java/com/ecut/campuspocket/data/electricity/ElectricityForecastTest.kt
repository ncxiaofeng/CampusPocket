package com.ecut.campuspocket.data.electricity

import com.ecut.campuspocket.data.repository.ElectricityDay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * 电费「预计可用天数」纯函数单测。
 *
 * 覆盖任务要求的全部边界：
 * 1. 正常近 7 日日均；
 * 2. 充值跳变日过滤；
 * 3. 极端异常日过滤；
 * 4. 样本不足（< 2 天）返回 null；
 * 5. 余额为 0 边界。
 */
class ElectricityForecastTest {

    private val today = LocalDate.of(2026, 12, 14)

    // =========================================================================================
    // 1. 正常近 7 日日均
    // =========================================================================================

    @Test
    fun `estimates days left from last seven days average usage`() {
        // 近 7 天每天 5 度、默认电价 0.6 元/度 ⇒ 日均 3 元；余额 18 元 ⇒ 6 天。
        val days = (0..6).map { offset ->
            day(offset = offset, kwh = 5.0, balance = if (offset == 6) 18.0 else null)
        }

        val forecast = ElectricityForecast.estimate(days, today)

        assertNotNull(forecast)
        forecast!!
        assertEquals(18.0, forecast.currentBalance, 0.001)
        assertEquals(5.0, forecast.avgDailyKwh, 0.001)
        assertEquals(
            ElectricityForecast.DEFAULT_UNIT_PRICE_YUAN_PER_KWH,
            forecast.unitPriceYuanPerKwh,
            0.001
        )
        assertEquals(3.0, forecast.avgDailyYuan, 0.001)
        assertEquals(6, forecast.estimatedDaysLeft)
        assertEquals(today.plusDays(6), forecast.estimatedDepletionDate)
        assertEquals(7, forecast.validSampleDays)
        assertFalse("样本不足 2 对的余额差时不得反推电价", forecast.inferredUnitPrice)
    }

    @Test
    fun `ignores days older than the seven day window`() {
        // 窗口外的 20 度/天 不该拉高日均。
        val stale = (20L..26L).map { daysAgo -> dayAgo(daysAgo, 20.0, null) }
        val recent = (0..6).map { offset ->
            day(offset = offset, kwh = 4.0, balance = if (offset == 6) 12.0 else null)
        }

        val forecast = ElectricityForecast.estimate(stale + recent, today)!!

        assertEquals(4.0, forecast.avgDailyKwh, 0.001)
        assertEquals(7, forecast.validSampleDays)
        assertEquals(5, forecast.estimatedDaysLeft)
    }

    @Test
    fun `infers real unit price from non recharge adjacent balance samples`() {
        // 每天 10 度；余额差 7 元 ⇒ 电价 0.70 元/度；两对样本足够反推。
        val days = listOf(
            day(offset = 3, kwh = 10.0, balance = 51.0),
            day(offset = 4, kwh = 10.0, balance = 44.0),
            day(offset = 5, kwh = 10.0, balance = 37.0),
            day(offset = 6, kwh = 10.0, balance = 30.0)
        )

        val forecast = ElectricityForecast.estimate(days, today)!!

        assertTrue(forecast.inferredUnitPrice)
        assertEquals(0.70, forecast.unitPriceYuanPerKwh, 0.001)
        assertEquals(7.0, forecast.avgDailyYuan, 0.001)
        assertEquals(4, forecast.estimatedDaysLeft)
    }

    @Test
    fun `clamps inferred price into a sane range`() {
        // 余额差 100 元 / 10 度 = 10 元/度，远超合理区间 ⇒ 夹紧到 1.5。
        val expensive = listOf(
            day(offset = 4, kwh = 10.0, balance = 220.0),
            day(offset = 5, kwh = 10.0, balance = 120.0),
            day(offset = 6, kwh = 10.0, balance = 20.0)
        )
        assertEquals(1.5, ElectricityForecast.estimate(expensive, today)!!.unitPriceYuanPerKwh, 0.001)

        // 余额差 1 元 / 10 度 = 0.1 元/度，低于下界 ⇒ 夹紧到 0.3。
        val cheap = listOf(
            day(offset = 4, kwh = 10.0, balance = 22.0),
            day(offset = 5, kwh = 10.0, balance = 21.0),
            day(offset = 6, kwh = 10.0, balance = 20.0)
        )
        assertEquals(0.3, ElectricityForecast.estimate(cheap, today)!!.unitPriceYuanPerKwh, 0.001)
    }

    // =========================================================================================
    // 2. 充值跳变日过滤
    // =========================================================================================

    @Test
    fun `skips recharge jump days when inferring the unit price`() {
        // 第 5 天充值：余额从 20 元跳到 100 元。这一对样本「余额变高」，
        // 绝不能被当成负消耗（-8 元/度）拿去污染电价均值。
        val days = listOf(
            day(offset = 3, kwh = 10.0, balance = 30.0),
            day(offset = 4, kwh = 10.0, balance = 20.0),
            day(offset = 5, kwh = 10.0, balance = 100.0),
            day(offset = 6, kwh = 10.0, balance = 93.0)
        )

        val jumps = ElectricityForecast.rechargeJumpDays(days)
        assertEquals(setOf(today.minusDays(1).toEpochDay()), jumps)

        val forecast = ElectricityForecast.estimate(days, today)!!
        // 可用的两对样本：(3→4) 1.00 元/度、(5→6) 0.70 元/度 ⇒ 均值 0.85，落在合理区间内。
        assertTrue(forecast.inferredUnitPrice)
        assertEquals(0.85, forecast.unitPriceYuanPerKwh, 0.001)
    }

    @Test
    fun `recharge jump day is excluded from the average usage`() {
        // 充值当天接口常见「多天累计」写法（这里用 45 度模拟），不剔除会把日均从 5 拉高到 11.7。
        val before = listOf(
            day(offset = 0, kwh = 5.0, balance = 30.0),
            day(offset = 1, kwh = 5.0, balance = 25.0),
            day(offset = 2, kwh = 5.0, balance = 20.0),
            day(offset = 3, kwh = 5.0, balance = 15.0)
        )
        val rechargeDay = day(offset = 4, kwh = 45.0, balance = 120.0)
        val afterRecharge = listOf(
            day(offset = 5, kwh = 5.0, balance = 115.0),
            day(offset = 6, kwh = 5.0, balance = 110.0)
        )
        val all = (before + rechargeDay + afterRecharge).sortedBy { it.epochDay }

        val forecast = ElectricityForecast.estimate(all, today)!!

        assertEquals(setOf(rechargeDay.epochDay), ElectricityForecast.rechargeJumpDays(all))
        // 45 度的充值累计日被剔除后，日均回到真实的 5 度/天。
        assertEquals(5.0, forecast.avgDailyKwh, 0.001)
        assertEquals(6, forecast.validSampleDays)
        // 余额 110 元、日均 5 度 × 反推电价 1.0 元/度 ⇒ 22 天。
        assertEquals(1.0, forecast.unitPriceYuanPerKwh, 0.001)
        assertEquals(22, forecast.estimatedDaysLeft)
    }

    // =========================================================================================
    // 3. 极端异常日过滤
    // =========================================================================================

    @Test
    fun `filters out an extreme usage spike`() {
        // 中位数 5 度；其中一天 80 度 > 5×3 且 > 30 ⇒ 判为尖峰剔除。
        val days = listOf(
            day(offset = 0, kwh = 5.0, balance = null),
            day(offset = 1, kwh = 5.0, balance = null),
            day(offset = 2, kwh = 80.0, balance = null),
            day(offset = 3, kwh = 5.0, balance = null),
            day(offset = 4, kwh = 5.0, balance = null),
            day(offset = 5, kwh = 5.0, balance = null),
            day(offset = 6, kwh = 5.0, balance = 60.0)
        )

        val spikes = ElectricityForecast.spikeDays(days)
        assertEquals(setOf(today.minusDays(4).toEpochDay()), spikes)

        val forecast = ElectricityForecast.estimate(days, today)!!
        assertEquals(5.0, forecast.avgDailyKwh, 0.001)
        assertEquals(6, forecast.validSampleDays)
        assertEquals(20, forecast.estimatedDaysLeft)
    }

    @Test
    fun `does not filter spikes when there are fewer than three samples`() {
        // 只有 2 天：样本太少，无法判断谁是尖峰，此时不做剔除（反而会返回 null 更安全）。
        val days = listOf(
            day(offset = 5, kwh = 5.0, balance = null),
            day(offset = 6, kwh = 80.0, balance = 60.0)
        )
        assertTrue(ElectricityForecast.spikeDays(days).isEmpty())
        assertNotNull(ElectricityForecast.estimate(days, today))
    }

    @Test
    fun `does not filter moderate high usage below the absolute floor`() {
        // 中位数 2 度，某天 20 度：比例上 > 3 倍，但没到 30 度的绝对下限，不算尖峰。
        val days = listOf(
            day(offset = 4, kwh = 2.0, balance = null),
            day(offset = 5, kwh = 2.0, balance = null),
            day(offset = 6, kwh = 20.0, balance = 60.0)
        )
        assertTrue(ElectricityForecast.spikeDays(days).isEmpty())
        val forecast = ElectricityForecast.estimate(days, today)!!
        assertEquals(3, forecast.validSampleDays)
    }

    // =========================================================================================
    // 4. 样本不足 / 无余额
    // =========================================================================================

    @Test
    fun `returns null when there are no days at all`() {
        assertNull(ElectricityForecast.estimate(emptyList(), today))
    }

    @Test
    fun `returns null when no day carries a balance`() {
        val days = (0..6).map { offset -> day(offset = offset, kwh = 5.0, balance = null) }
        assertNull(ElectricityForecast.estimate(days, today))
    }

    @Test
    fun `returns null when fewer than two valid usage days remain`() {
        // 只有 1 天有效用电（另一天是 0 度缺失记录）⇒ 样本不足，优雅隐藏。
        val days = listOf(
            day(offset = 5, kwh = 0.0, balance = null),
            day(offset = 6, kwh = 5.0, balance = 30.0)
        )
        assertNull(ElectricityForecast.estimate(days, today))
    }

    @Test
    fun `returns null when all usage days fall outside the window`() {
        val days = (20L..26L).map { daysAgo ->
            dayAgo(daysAgo, 5.0, if (daysAgo == 20L) 30.0 else null)
        }
        assertNull(ElectricityForecast.estimate(days, today))
    }

    @Test
    fun `returns null when the averaged daily cost is not positive`() {
        // 唯一的有效日用 0 度以外没有别的 —— 这里用极小值构造 avgDailyYuan 仍 > 0，
        // 所以改为断言「所有日用都是 0 度」的情形已经被上面的样本不足覆盖。
        val days = listOf(
            day(offset = 5, kwh = 0.0, balance = 30.0),
            day(offset = 6, kwh = 0.0, balance = 30.0)
        )
        assertNull(ElectricityForecast.estimate(days, today))
    }

    // =========================================================================================
    // 5. 余额为 0 边界
    // =========================================================================================

    @Test
    fun `zero balance yields zero days and today as depletion date`() {
        val days = (0..6).map { offset ->
            day(offset = offset, kwh = 5.0, balance = if (offset == 6) 0.0 else null)
        }

        val forecast = ElectricityForecast.estimate(days, today)

        assertNotNull("余额为 0 是确定结论，不能被当成空数据", forecast)
        forecast!!
        assertEquals(0.0, forecast.currentBalance, 0.001)
        assertEquals(0, forecast.estimatedDaysLeft)
        assertEquals(today, forecast.estimatedDepletionDate)
        assertEquals("余额已用尽 · 请及时购电", ElectricityForecast.formatSummary(forecast))
        assertEquals("余额已用尽 · 请及时购电", ElectricityForecast.formatShort(forecast))
    }

    @Test
    fun `negative balance is treated as depleted not as missing data`() {
        val days = listOf(
            day(offset = 5, kwh = 5.0, balance = null),
            day(offset = 6, kwh = 5.0, balance = -3.5)
        )

        val forecast = ElectricityForecast.estimate(days, today)!!

        assertEquals(-3.5, forecast.currentBalance, 0.001)
        assertEquals(0, forecast.estimatedDaysLeft)
        assertEquals(today, forecast.estimatedDepletionDate)
        assertEquals("余额已用尽 · 请及时购电", ElectricityForecast.formatSummary(forecast))
    }

    @Test
    fun `zero balance wins even when usage samples are insufficient`() {
        // 只有 1 天有效用电：正常会返回 null，但余额为 0 是硬结论，仍要给出预测。
        val days = listOf(day(offset = 6, kwh = 5.0, balance = 0.0))
        val forecast = ElectricityForecast.estimate(days, today)
        assertNotNull(forecast)
        assertEquals(0, forecast!!.estimatedDaysLeft)
    }

    // =========================================================================================
    // 格式化文案
    // =========================================================================================

    @Test
    fun `formats summary and short text with days and depletion date`() {
        val forecast = ElectricityForecast.estimate(
            (0..6).map { offset ->
                day(offset = offset, kwh = 5.0, balance = if (offset == 6) 18.0 else null)
            },
            today
        )!!

        assertEquals(
            "按近 7 日日均约可用 6 天 · 预计 12/20 欠费",
            ElectricityForecast.formatSummary(forecast)
        )
        assertEquals("约可用 6 天 · 12/20 欠费", ElectricityForecast.formatShort(forecast))
    }

    @Test
    fun `formats null forecast as null so the ui can hide the row`() {
        assertNull(ElectricityForecast.formatSummary(null))
        assertNull(ElectricityForecast.formatShort(null))
    }

    @Test
    fun `formats less than one day left without showing a zero day count`() {
        // 余额 1 元 / 日均 3 元 ⇒ 0 天，但余额仍为正：文案要说明「不足 1 天」而不是「可用 0 天」。
        val forecast = ElectricityForecast.estimate(
            (0..6).map { offset ->
                day(offset = offset, kwh = 5.0, balance = if (offset == 6) 1.0 else null)
            },
            today
        )!!
        assertEquals(0, forecast.estimatedDaysLeft)
        assertEquals("按近 7 日日均不足 1 天 · 预计今天欠费", ElectricityForecast.formatSummary(forecast))
        assertEquals("不足 1 天 · 今天可能欠费", ElectricityForecast.formatShort(forecast))
    }

    // =========================================================================================
    // 内部纯函数
    // =========================================================================================

    @Test
    fun `computes median for odd and even sample counts`() {
        assertEquals(5.0, ElectricityForecast.medianOf(listOf(1.0, 5.0, 9.0)), 0.001)
        assertEquals(5.0, ElectricityForecast.medianOf(listOf(1.0, 4.0, 6.0, 9.0)), 0.001)
        assertEquals(0.0, ElectricityForecast.medianOf(emptyList()), 0.001)
    }

    @Test
    fun `ignores missing usage days and never divides by zero`() {
        val days = listOf(
            day(offset = 5, kwh = 0.0, balance = 50.0),
            day(offset = 6, kwh = 0.0, balance = 45.0)
        )
        assertNull(ElectricityForecast.estimate(days, today))
    }

    // =========================================================================================
    // helpers
    // =========================================================================================

    /** 构造「今天往前 [offset] 天」的位置参数不便时用的锚点：offset 0..6 映射到 today-6..today。 */
    private fun day(offset: Int, kwh: Double, balance: Double?): ElectricityDay =
        dayAgo((6 - offset).toLong(), kwh, balance)

    /** 构造「今天往前 [daysAgo] 天」的一条电费记录。 */
    private fun dayAgo(daysAgo: Long, kwh: Double, balance: Double?): ElectricityDay {
        val date = today.minusDays(daysAgo)
        return ElectricityDay(
            epochDay = date.toEpochDay(),
            lightingKwh = kwh,
            acKwh = 0.0,
            balance = balance,
            updatedAt = date.toEpochDay() * 1000L
        )
    }
}
