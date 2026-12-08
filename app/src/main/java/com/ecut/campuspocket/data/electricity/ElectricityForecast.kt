package com.ecut.campuspocket.data.electricity

import com.ecut.campuspocket.data.repository.ElectricityDay
import java.time.LocalDate
import kotlin.math.floor

/**
 * 宿舍电费「预计可用天数」纯函数。
 *
 * ## 为什么必须独立成纯函数
 *
 * 电费页与首页电费卡片都要展示同一句预测文案，而数据侧有两个非常容易算错的坑：
 *
 * 1. **单位不统一**：`ElectricityDay.balance` 是「元」，`ElectricityDay.totalKwh` 是「度」。
 *    直接拿 `balance / totalKwh` 得到的是「元/度」，不是「天」；必须先乘/除单位电价再算天数。
 * 2. **历史数据天然残缺**：[XgwxElectricityRepository] 同步历史时只给「最新有记录的一天」
 *    写入 `balance`，其余历史天通常只有 `totalKwh` 而没有余额。因此「余额差反推电价」
 *    只能在少数相邻余额样本上做，样本不足时必须回退到校园默认电价，绝不能把缺失值当 0 用。
 *
 * 所有异常路径一律返回 `null`（样本不足 / 无余额 / 日均耗电为 0），由 UI 直接隐藏，
 * 宁可不显示，也不给用户一个会误导购电的数字。
 */
object ElectricityForecast {

    /**
     * 默认校园宿舍电价（元/度）。
     *
     * 当近 7 天里凑不齐两对「无充值」的相邻余额样本、无法反推真实电价时使用。
     * 该值只影响「可用天数」的量级，真实余额仍以电表为准。
     */
    const val DEFAULT_UNIT_PRICE_YUAN_PER_KWH = 0.60

    /** 均值窗口天数：`today - 6 .. today`。 */
    const val WINDOW_DAYS = 7

    /** 有效用电日的最少样本数；不足即返回 `null`（UI 隐藏，不展示误导数字）。 */
    const val MIN_VALID_SAMPLE_DAYS = 2

    /** 异常尖峰判定倍率：某日用量 > 中位数 × 该倍率。 */
    const val SPIKE_FACTOR = 3.0

    /** 异常尖峰的绝对下限（度）：用量不到这个量级不算尖峰，避免小用量场景误杀。 */
    const val SPIKE_MIN_KWH = 30.0

    /** 反推电价的合理区间（元/度）下界。 */
    const val MIN_UNIT_PRICE_YUAN_PER_KWH = 0.3

    /** 反推电价的合理区间（元/度）上界。 */
    const val MAX_UNIT_PRICE_YUAN_PER_KWH = 1.5

    /** 至少需要多少对相邻余额样本才认为「反推电价可信」。 */
    const val MIN_PRICE_PAIRS = 2

    /**
     * 一次预测的结果。
     *
     * @property currentBalance 当前电表余额（元）。
     * @property avgDailyKwh 近 [WINDOW_DAYS] 天有效样本的日均用电（度）；余额已耗尽时为 0。
     * @property unitPriceYuanPerKwh 本次采用的单位电价（元/度）。
     * @property avgDailyYuan 日均电费（元）；余额已耗尽时为 0。
     * @property estimatedDaysLeft 预计可用天数（向下取整，0 表示今天就会欠费）。
     * @property estimatedDepletionDate 预计欠费日期。
     * @property validSampleDays 参与日均计算的真实用电日数量。
     * @property inferredUnitPrice true 表示单位电价由相邻余额差反推得到，false 表示用了默认值。
     */
    data class Forecast(
        val currentBalance: Double,
        val avgDailyKwh: Double,
        val unitPriceYuanPerKwh: Double,
        val avgDailyYuan: Double,
        val estimatedDaysLeft: Int,
        val estimatedDepletionDate: LocalDate,
        val validSampleDays: Int,
        val inferredUnitPrice: Boolean
    )

    /**
     * 估算「按当前余额还能用几天」。
     *
     * 返回 `null` 的全部情形（调用方应完全隐藏该行文案、不占位）：
     * - [days] 为空，或所有记录都没有余额；
     * - 近 7 天窗口内没有任何有效用电日；
     * - 异常尖峰过滤后有效样本 < [MIN_VALID_SAMPLE_DAYS]；
     * - 算出的日均电费 <= 0。
     *
     * 余额 `<= 0.0` 是**有效结果而不是异常**：返回
     * `estimatedDaysLeft = 0` / `estimatedDepletionDate = today`，
     * 由 [formatSummary] / [formatShort] 展示「余额已用尽 · 请及时购电」。
     *
     * @param unitPriceYuanPerKwh 无法反推真实电价时使用的兜底电价。
     */
    fun estimate(
        days: List<ElectricityDay>,
        today: LocalDate,
        unitPriceYuanPerKwh: Double = DEFAULT_UNIT_PRICE_YUAN_PER_KWH
    ): Forecast? {
        if (days.isEmpty()) return null
        val sorted = days.sortedBy { it.epochDay }

        // 余额挂在实际返回的最新一天上（历史天通常只有 totalKwh）。
        val currentBalance = sorted.lastOrNull { it.balance != null }?.balance ?: return null
        val fallbackPrice = unitPriceYuanPerKwh.takeIf {
            it.isFinite() && it > 0.0
        } ?: DEFAULT_UNIT_PRICE_YUAN_PER_KWH

        // 余额已耗尽 / 已欠费：这是确定性结论，不需要再算日均。
        if (currentBalance <= 0.0) {
            return Forecast(
                currentBalance = currentBalance,
                avgDailyKwh = 0.0,
                unitPriceYuanPerKwh = fallbackPrice,
                avgDailyYuan = 0.0,
                estimatedDaysLeft = 0,
                estimatedDepletionDate = today,
                validSampleDays = 0,
                inferredUnitPrice = false
            )
        }

        val windowStart = today.minusDays(WINDOW_DAYS - 1L).toEpochDay()
        val windowEnd = today.toEpochDay()
        val usageDays = sorted
            .filter { it.epochDay in windowStart..windowEnd }
            .filter { it.totalKwh.isFinite() && it.totalKwh > 0.0 }
        if (usageDays.isEmpty()) return null

        // 充值跳变日：相邻两天都有余额、且后一天余额反而变高。
        // 这类日子的「余额差」是充值的副作用，不能用来反推电价，也不该被当成异常高消耗。
        val rechargeDays = rechargeJumpDays(sorted)
        // 尖峰检测只在「非充值跳变日」上做：充值当天很容易被接口写成多天累计的大数，
        // 若把它算进中位数，会把真正的中位日在比较里整体抬高而漏掉尖峰。
        val spikeCandidates = usageDays.filter { it.epochDay !in rechargeDays }
        val spikes = spikeDays(spikeCandidates)
        val effectiveDays = usageDays.filter {
            it.epochDay !in spikes && it.epochDay !in rechargeDays
        }
        if (effectiveDays.size < MIN_VALID_SAMPLE_DAYS) return null

        val avgDailyKwh = effectiveDays.sumOf { it.totalKwh } / effectiveDays.size
        if (!avgDailyKwh.isFinite() || avgDailyKwh <= 0.0) return null

        val inferredPrice = inferUnitPrice(sorted, windowStart, windowEnd, rechargeDays)
        val unitPrice = inferredPrice ?: fallbackPrice
        val avgDailyYuan = avgDailyKwh * unitPrice
        if (!avgDailyYuan.isFinite() || avgDailyYuan <= 0.0) return null

        val daysLeft = floor(currentBalance / avgDailyYuan).toInt().coerceAtLeast(0)
        return Forecast(
            currentBalance = currentBalance,
            avgDailyKwh = avgDailyKwh,
            unitPriceYuanPerKwh = unitPrice,
            avgDailyYuan = avgDailyYuan,
            estimatedDaysLeft = daysLeft,
            estimatedDepletionDate = today.plusDays(daysLeft.toLong()),
            validSampleDays = effectiveDays.size,
            inferredUnitPrice = inferredPrice != null
        )
    }

    /**
     * 电费页使用的完整文案；[forecast] 为 `null` 时返回 `null`（调用方完全隐藏）。
     *
     * 例：「按近 7 日日均约可用 6 天 · 预计 12/14 欠费」。
     */
    fun formatSummary(forecast: Forecast?): String? {
        if (forecast == null) return null
        if (forecast.currentBalance <= 0.0) return "余额已用尽 · 请及时购电"
        if (forecast.estimatedDaysLeft <= 0) {
            return "按近 $WINDOW_DAYS 日日均不足 1 天 · 预计今天欠费"
        }
        val date = forecast.estimatedDepletionDate
        return "按近 $WINDOW_DAYS 日日均约可用 ${forecast.estimatedDaysLeft} 天 · " +
            "预计 ${date.monthValue}/${date.dayOfMonth} 欠费"
    }

    /**
     * 首页电费卡片使用的短文案；[forecast] 为 `null` 时返回 `null`（调用方完全不占位）。
     */
    fun formatShort(forecast: Forecast?): String? {
        if (forecast == null) return null
        if (forecast.currentBalance <= 0.0) return "余额已用尽 · 请及时购电"
        if (forecast.estimatedDaysLeft <= 0) return "不足 1 天 · 今天可能欠费"
        val date = forecast.estimatedDepletionDate
        return "约可用 ${forecast.estimatedDaysLeft} 天 · ${date.monthValue}/${date.dayOfMonth} 欠费"
    }

    /**
     * 找出「充值跳变日」的 epochDay 集合。
     *
     * 只比较**相邻**两天（中间缺失一天以上就不构成可用的余额差样本）：
     * 后一天余额 > 前一天余额 ⇒ 这一天发生过充值。
     */
    internal fun rechargeJumpDays(sortedDays: List<ElectricityDay>): Set<Long> {
        if (sortedDays.size < 2) return emptySet()
        val result = mutableSetOf<Long>()
        for (index in 1 until sortedDays.size) {
            val previous = sortedDays[index - 1]
            val current = sortedDays[index]
            val before = previous.balance ?: continue
            val after = current.balance ?: continue
            if (after > before) result.add(current.epochDay)
        }
        return result
    }

    /**
     * 极端异常尖峰日：有效样本 >= 3 天，且某日用量 > 中位数 × [SPIKE_FACTOR] 且 > [SPIKE_MIN_KWH] 度。
     *
     * 典型来源是接口把「多天累计」当成单日返回；不过滤会把日均直接拉高数倍，
     * 让「可用天数」严重偏小。
     */
    internal fun spikeDays(usageDays: List<ElectricityDay>): Set<Long> {
        if (usageDays.size < 3) return emptySet()
        val median = medianOf(usageDays.map { it.totalKwh })
        if (!median.isFinite() || median <= 0.0) return emptySet()
        return usageDays
            .filter { it.totalKwh > median * SPIKE_FACTOR && it.totalKwh > SPIKE_MIN_KWH }
            .map { it.epochDay }
            .toSet()
    }

    /**
     * 用近 7 天内「无充值」的相邻余额样本反推单位电价（元/度）。
     *
     * 相邻两天的余额差 ≈ 后一天用电量 × 电价。因此
     * `price = (前一日余额 - 后一日余额) / 后一日用电量`。
     *
     * 只有凑够 [MIN_PRICE_PAIRS] 对才返回均值，并夹紧到
     * [MIN_UNIT_PRICE_YUAN_PER_KWH]..[MAX_UNIT_PRICE_YUAN_PER_KWH]；
     * 否则返回 `null`，交由调用方使用默认电价。
     */
    internal fun inferUnitPrice(
        sortedDays: List<ElectricityDay>,
        windowStart: Long,
        windowEnd: Long,
        rechargeDays: Set<Long>
    ): Double? {
        if (sortedDays.size < 2) return null
        val prices = mutableListOf<Double>()
        for (index in 1 until sortedDays.size) {
            val previous = sortedDays[index - 1]
            val current = sortedDays[index]
            // 只取落在窗口内的那一段，避免用几个月前的旧电价污染当前预测。
            if (current.epochDay !in windowStart..windowEnd) continue
            if (current.epochDay in rechargeDays) continue
            val before = previous.balance ?: continue
            val after = current.balance ?: continue
            val kwh = current.totalKwh
            if (!kwh.isFinite() || kwh <= 0.0) continue
            if (before <= after) continue
            val price = (before - after) / kwh
            if (price.isFinite() && price > 0.0) prices.add(price)
        }
        if (prices.size < MIN_PRICE_PAIRS) return null
        val average = prices.sum() / prices.size
        if (!average.isFinite() || average <= 0.0) return null
        return average.coerceIn(MIN_UNIT_PRICE_YUAN_PER_KWH, MAX_UNIT_PRICE_YUAN_PER_KWH)
    }

    /** 中位数（偶数个样本取中间两个的平均值）。 */
    internal fun medianOf(values: List<Double>): Double {
        if (values.isEmpty()) return 0.0
        val sorted = values.sorted()
        val middle = sorted.size / 2
        return if (sorted.size % 2 == 0) {
            (sorted[middle - 1] + sorted[middle]) / 2.0
        } else {
            sorted[middle]
        }
    }
}
