package com.ecut.campuspocket.data.remote.weather

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 今日高低温防御性归一化的哨兵边界测试（v4 天气修复）。
 *
 * 目标：任何来源（nmc 傍晚 `9999`、单侧缺测、上下限倒挂、current 越界）都不能
 * 产出「最高温 == 最低温 == 夜间温度」或 `min > max` 的区间。
 */
class WeatherTempRangeNormalizationTest {

    @Test
    fun `sentinel values are filtered before any math`() {
        // 9999 / NaN / ±Infinity / ±90 全部属于缺测；没有任何可用值时返回 null，
        // 绝不用 0° 冒充真实温度。
        assertNull(normalizeDailyTempRange(currentTemp = null, rawMinTemp = 9999.0, rawMaxTemp = 9999.0))
        assertNull(
            normalizeDailyTempRange(
                currentTemp = null,
                rawMinTemp = Double.NaN,
                rawMaxTemp = Double.POSITIVE_INFINITY,
                todayHourlyTemps = listOf(Double.NEGATIVE_INFINITY)
            )
        )
        assertNull(normalizeDailyTempRange(currentTemp = null, rawMinTemp = -90.0, rawMaxTemp = 90.0))

        assertEquals(null, sanitizeTemperature(9999.0))
        assertEquals(null, sanitizeTemperature(-90.0))
        assertEquals(null, sanitizeTemperature(90.0))
        assertEquals(null, sanitizeTemperature(Double.NaN))
        assertEquals(9.0, sanitizeTemperature(9.0)!!, 0.0001)
    }

    @Test
    fun `missing day high uses hourly and current instead of the night low`() {
        // nmc 傍晚：day high = 9999（→ null）、night low = 5、current = 9、逐小时 10/9/8。
        val range = normalizeDailyTempRange(
            currentTemp = 9.0,
            rawMinTemp = 5.0,
            rawMaxTemp = 9999.0,
            todayHourlyTemps = listOf(10.0, 9.0, 8.0)
        )
        assertNotNull(range)
        range!!
        assertEquals(5.0, range.minTemperature, 0.0001)
        assertEquals(10.0, range.maxTemperature, 0.0001)
        assertTrue("不得出现 5°~5°", range.maxTemperature > range.minTemperature)
        assertTrue(range.minTemperature <= 9.0 && 9.0 <= range.maxTemperature)
    }

    @Test
    fun `missing night low uses hourly and current without flipping the range`() {
        val range = normalizeDailyTempRange(
            currentTemp = 9.0,
            rawMinTemp = null,
            rawMaxTemp = 12.0,
            todayHourlyTemps = listOf(7.0, 8.0)
        )!!
        assertEquals(7.0, range.minTemperature, 0.0001)
        assertEquals(12.0, range.maxTemperature, 0.0001)
        assertTrue(range.minTemperature < range.maxTemperature)
    }

    @Test
    fun `both bounds sentinel falls back to current and hourly`() {
        val range = normalizeDailyTempRange(
            currentTemp = 9.0,
            rawMinTemp = 9999.0,
            rawMaxTemp = 9999.0,
            todayHourlyTemps = listOf(10.0, 9.0, 8.0)
        )!!
        assertEquals(8.0, range.minTemperature, 0.0001)
        assertEquals(10.0, range.maxTemperature, 0.0001)
        assertTrue(range.minTemperature <= 9.0 && 9.0 <= range.maxTemperature)
    }

    @Test
    fun `current is always clamped inside the normalized range`() {
        // 夜间低温把区间压成 5~5：current 9 必须把最高温顶到 9。
        val hotCurrent = normalizeDailyTempRange(
            currentTemp = 9.0,
            rawMinTemp = 5.0,
            rawMaxTemp = 5.0
        )!!
        assertEquals(5.0, hotCurrent.minTemperature, 0.0001)
        assertEquals(9.0, hotCurrent.maxTemperature, 0.0001)
        assertTrue(hotCurrent.minTemperature <= 9.0 && 9.0 <= hotCurrent.maxTemperature)

        // 凌晨实况比官方最低温还低：最低温必须下探到实况温度。
        val coldCurrent = normalizeDailyTempRange(
            currentTemp = 3.0,
            rawMinTemp = 8.0,
            rawMaxTemp = 15.0
        )!!
        assertEquals(3.0, coldCurrent.minTemperature, 0.0001)
        assertEquals(15.0, coldCurrent.maxTemperature, 0.0001)
        assertTrue(coldCurrent.minTemperature <= 3.0 && 3.0 <= coldCurrent.maxTemperature)
    }

    @Test
    fun `inverted official bounds are swapped instead of shown upside down`() {
        val range = normalizeDailyTempRange(
            currentTemp = null,
            rawMinTemp = 12.0,
            rawMaxTemp = 4.0
        )!!
        assertEquals(4.0, range.minTemperature, 0.0001)
        assertEquals(12.0, range.maxTemperature, 0.0001)
        assertTrue(range.minTemperature < range.maxTemperature)
    }

    @Test
    fun `single valid bound without fallback stays a degenerate but valid range`() {
        val onlyMin = normalizeDailyTempRange(
            currentTemp = null,
            rawMinTemp = 5.0,
            rawMaxTemp = null
        )!!
        assertEquals(5.0, onlyMin.minTemperature, 0.0001)
        assertEquals(5.0, onlyMin.maxTemperature, 0.0001)
        assertTrue(onlyMin.minTemperature <= onlyMin.maxTemperature)

        val onlyMax = normalizeDailyTempRange(
            currentTemp = null,
            rawMinTemp = null,
            rawMaxTemp = 12.0
        )!!
        assertEquals(12.0, onlyMax.minTemperature, 0.0001)
        assertEquals(12.0, onlyMax.maxTemperature, 0.0001)
    }
}
