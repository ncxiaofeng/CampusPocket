package com.ecut.campuspocket.data.calendar

import com.ecut.campuspocket.data.remote.weather.WeatherDaily
import com.ecut.campuspocket.data.remote.weather.WeatherLocation
import com.ecut.campuspocket.data.remote.weather.WeatherNow
import com.ecut.campuspocket.data.remote.weather.WeatherSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * 首页深度问候与限时节日主题的纯本地引擎验收。
 *
 * 覆盖农历 / 除夕 / 节气、圣诞与农历新年窗口、用户关闭开关、以及天气建议优先级。
 */
class CalendarInsightEngineTest {

    // ---------------------------------------------------------------- 农历

    @Test
    fun `2026-12-23 is winter eleventh month fifteenth with bing-wu horse year`() {
        val lunar = ChineseLunarCalendar.fromSolar(LocalDate.of(2026, 12, 23))
        assertEquals(2026, lunar.year)
        assertEquals(11, lunar.month)
        assertEquals(15, lunar.day)
        assertFalse(lunar.isLeapMonth)
        assertEquals("冬月十五", lunar.monthDay)
        assertEquals("丙午马年", lunar.zodiacYear)
        assertEquals("丙午", lunar.yearGanZhi)
        assertEquals("马", lunar.zodiac)
    }

    @Test
    fun `2026 and 2027 lunar new year days are accurate`() {
        val spring2026 = ChineseLunarCalendar.fromSolar(LocalDate.of(2026, 2, 17))
        assertEquals("正月初一", spring2026.monthDay)
        assertEquals("丙午马年", spring2026.zodiacYear)

        val spring2027 = ChineseLunarCalendar.fromSolar(LocalDate.of(2027, 2, 6))
        assertEquals("正月初一", spring2027.monthDay)
        assertEquals("丁未羊年", spring2027.zodiacYear)
        assertEquals("丁未", spring2027.yearGanZhi)
        assertEquals("羊", spring2027.zodiac)
    }

    @Test
    fun `new year eve is detected for a big twelfth month and a small twelfth month`() {
        // 2024 腊月为大月三十；2025、2027 腊月为小月廿九。
        val eve2024 = LocalDate.of(2024, 2, 9)
        val eve2025 = LocalDate.of(2025, 1, 28)
        val eve2027 = LocalDate.of(2027, 2, 5)
        assertTrue(ChineseLunarCalendar.isLunarNewYearEve(eve2024))
        assertTrue(ChineseLunarCalendar.isLunarNewYearEve(eve2025))
        assertTrue(ChineseLunarCalendar.isLunarNewYearEve(eve2027))
        assertEquals("腊月三十", ChineseLunarCalendar.fromSolar(eve2024).monthDay)
        assertEquals("腊月廿九", ChineseLunarCalendar.fromSolar(eve2025).monthDay)
        assertEquals("腊月廿九", ChineseLunarCalendar.fromSolar(eve2027).monthDay)
        assertTrue(ChineseLunarCalendar.isLunarNewYearEve(LocalDate.of(2026, 2, 16)))
        assertFalse(ChineseLunarCalendar.isLunarNewYearEve(LocalDate.of(2025, 1, 27)))
    }

    @Test
    fun `leap month is represented in lunar text`() {
        val leapJune = ChineseLunarCalendar.fromSolar(LocalDate.of(2025, 7, 25))
        assertEquals(2025, leapJune.year)
        assertEquals(6, leapJune.month)
        assertTrue(leapJune.isLeapMonth)
        assertEquals("闰六月初一", leapJune.monthDay)
    }

    // ---------------------------------------------------------------- 节气

    @Test
    fun `selected solar terms match authoritative dates`() {
        assertEquals("立春", SolarTermCalculator.termOn(LocalDate.of(2024, 2, 4))?.term?.name)
        assertEquals("雨水", SolarTermCalculator.termOn(LocalDate.of(2026, 2, 18))?.term?.name)
        assertEquals("清明", SolarTermCalculator.termOn(LocalDate.of(2026, 4, 5))?.term?.name)
        assertEquals("冬至", SolarTermCalculator.termOn(LocalDate.of(2025, 12, 21))?.term?.name)
        assertEquals("冬至", SolarTermCalculator.termOn(LocalDate.of(2026, 12, 22))?.term?.name)
        assertNull(SolarTermCalculator.termOn(LocalDate.of(2026, 12, 23)))
    }

    @Test
    fun `2024 through 2035 exposes all 24 solar terms without duplicates`() {
        for (year in 2024..2035) {
            val terms = SolarTermCalculator.termsOf(year)
            assertEquals("$year 年节气数量", 24, terms.size)
            assertEquals("$year 年节气名称", 24, terms.map { it.term.name }.toSet().size)
            assertTrue("$year 年节气日期应升序", terms.zipWithNext().all { it.first.date < it.second.date })
        }
    }

    @Test
    fun `upcoming terms stay inside three days and exclude today`() {
        // 2026-12-19 之后三天分别是 20、21、22 日，其中 22 日冬至。
        val upcoming = SolarTermCalculator.upcomingTerms(LocalDate.of(2026, 12, 19))
        assertEquals(listOf("冬至"), upcoming.map { it.term.name })
        assertEquals(LocalDate.of(2026, 12, 22), upcoming.single().date)
        assertTrue(SolarTermCalculator.upcomingTerms(LocalDate.of(2026, 12, 22)).isEmpty())
    }

    // ------------------------------------------------- 圣诞 / 农历新年窗口

    @Test
    fun `christmas theme opens only from december 23 to 26`() {
        assertEquals(SeasonalTheme.CHRISTMAS, FestivalInsightEngine.seasonalTheme(LocalDate.of(2026, 12, 23)))
        assertEquals(SeasonalTheme.CHRISTMAS, FestivalInsightEngine.seasonalTheme(LocalDate.of(2026, 12, 24)))
        assertEquals(SeasonalTheme.CHRISTMAS, FestivalInsightEngine.seasonalTheme(LocalDate.of(2026, 12, 25)))
        assertEquals(SeasonalTheme.CHRISTMAS, FestivalInsightEngine.seasonalTheme(LocalDate.of(2026, 12, 26)))
        assertEquals(SeasonalTheme.NONE, FestivalInsightEngine.seasonalTheme(LocalDate.of(2026, 12, 22)))
        assertEquals(SeasonalTheme.NONE, FestivalInsightEngine.seasonalTheme(LocalDate.of(2026, 12, 27)))
    }

    @Test
    fun `lunar new year theme opens from twelfth month 28 through first month 7`() {
        // 2027 正月初一为 2 月 6 日，因此腊月廿八为 2 月 4 日，初七为 2 月 13 日。
        assertEquals(SeasonalTheme.NONE, FestivalInsightEngine.seasonalTheme(LocalDate.of(2027, 2, 3)))
        assertEquals(SeasonalTheme.LUNAR_NEW_YEAR, FestivalInsightEngine.seasonalTheme(LocalDate.of(2027, 2, 4)))
        assertEquals(SeasonalTheme.LUNAR_NEW_YEAR, FestivalInsightEngine.seasonalTheme(LocalDate.of(2027, 2, 5)))
        assertEquals(SeasonalTheme.LUNAR_NEW_YEAR, FestivalInsightEngine.seasonalTheme(LocalDate.of(2027, 2, 6)))
        assertEquals(SeasonalTheme.LUNAR_NEW_YEAR, FestivalInsightEngine.seasonalTheme(LocalDate.of(2027, 2, 12)))
        assertEquals(SeasonalTheme.NONE, FestivalInsightEngine.seasonalTheme(LocalDate.of(2027, 2, 13)))
    }

    @Test
    fun `lantern festival is a one day lunar new year theme window`() {
        // 2027 正月十五为 2 月 20 日。
        assertEquals(SeasonalTheme.LUNAR_NEW_YEAR, FestivalInsightEngine.seasonalTheme(LocalDate.of(2027, 2, 20)))
        assertEquals(SeasonalTheme.NONE, FestivalInsightEngine.seasonalTheme(LocalDate.of(2027, 2, 19)))
        assertEquals(SeasonalTheme.NONE, FestivalInsightEngine.seasonalTheme(LocalDate.of(2027, 2, 21)))
    }

    @Test
    fun `disabling seasonal theme forces NONE while keeping calendar insight`() {
        val date = LocalDate.of(2026, 12, 25)
        assertEquals(SeasonalTheme.NONE, FestivalInsightEngine.seasonalTheme(date, enabled = false))
        val insight = FestivalInsightEngine.insight(date, seasonalThemeEnabled = false)
        assertEquals(SeasonalTheme.NONE, insight.seasonalTheme)
        assertTrue(insight.seasonalWindowActive)
        assertEquals("圣诞节", insight.festival?.title)
    }

    // ------------------------------------------------------- 节日与临近预告

    @Test
    fun `december 23 previews christmas eve and christmas with gentle greeting`() {
        val insight = FestivalInsightEngine.insight(LocalDate.of(2026, 12, 23))
        assertEquals("圣诞前夕", insight.badge)
        assertEquals("冬月十五 · 圣诞前夕", insight.lunarBadgeLine)
        assertEquals(listOf("平安夜", "圣诞节"), insight.upcoming.map { it.title })
        assertEquals("平安夜与圣诞节将至", insight.previewText)
        assertTrue(insight.greeting.contains("平安夜与圣诞节将至"))
        assertEquals(SeasonalTheme.CHRISTMAS, insight.seasonalTheme)
    }

    @Test
    fun `spring festival days have distinct customs`() {
        val nianChuYi = FestivalInsightEngine.insight(LocalDate.of(2026, 2, 17))
        assertEquals("春节", nianChuYi.festival?.title)
        assertEquals("丙午马年", nianChuYi.badge)
        assertTrue(nianChuYi.festival?.custom.orEmpty().contains("拜年"))

        val nianChuEr = FestivalInsightEngine.insight(LocalDate.of(2026, 2, 18))
        assertEquals("回门", nianChuEr.badge)
        assertTrue(nianChuEr.festival?.custom.orEmpty().contains("回门"))

        val nianChuWu = FestivalInsightEngine.insight(LocalDate.of(2026, 2, 21))
        assertEquals("迎财神", nianChuWu.badge)
        assertTrue(nianChuWu.festival?.custom.orEmpty().contains("迎财神"))
    }

    @Test
    fun `new year eve, lantern festival and qingming are recognized`() {
        assertEquals("除夕", FestivalInsightEngine.insight(LocalDate.of(2027, 2, 5)).festival?.title)
        assertEquals("元宵节", FestivalInsightEngine.insight(LocalDate.of(2027, 2, 20)).festival?.title)
        assertEquals("清明", FestivalInsightEngine.insight(LocalDate.of(2026, 4, 5)).festival?.title)

        val nianEve = FestivalInsightEngine.insight(LocalDate.of(2027, 2, 4))
        assertTrue(nianEve.upcoming.any { it.title == "除夕" })
        assertTrue(nianEve.upcoming.any { it.title == "春节" })
    }

    // ---------------------------------------------------------- 天气生活建议

    @Test
    fun `hot weather advises light clothing and sun protection`() {
        val snapshot = snapshot(
            current = 34.0,
            max = 36.0,
            min = 28.0,
            code = 0,
            precipitationProbability = 0
        )
        val advice = WeatherAdviceEngine.suggestions(snapshot, LocalDate.of(2026, 7, 20))
        assertTrue(advice.any { it.contains("高温") })
        assertTrue(advice.any { it.contains("轻薄") })
    }

    @Test
    fun `cold weather advises padded clothing`() {
        val snapshot = snapshot(
            current = -1.0,
            max = 3.0,
            min = -4.0,
            code = 0,
            precipitationProbability = 0
        )
        val advice = WeatherAdviceEngine.suggestions(snapshot, LocalDate.of(2026, 12, 20))
        assertTrue(advice.any { it.contains("羽绒服") || it.contains("防寒") })
    }

    @Test
    fun `large day night temperature gap advises layering`() {
        val snapshot = snapshot(
            current = 17.0,
            max = 18.0,
            min = 6.0,
            code = 2,
            precipitationProbability = 10
        )
        val advice = WeatherAdviceEngine.suggestions(snapshot, LocalDate.of(2026, 10, 20))
        assertTrue(advice.any { it.contains("昼夜温差") && it.contains("叠穿") })
    }

    @Test
    fun `rain and snow both advise umbrella and caution`() {
        val rain = snapshot(
            current = 14.0,
            max = 16.0,
            min = 10.0,
            code = 61,
            precipitationProbability = 80,
            precipitation = 0.8
        )
        assertTrue(WeatherAdviceEngine.suggestions(rain, LocalDate.of(2026, 10, 20)).any {
            it.contains("带伞")
        })

        val snow = snapshot(
            current = 0.0,
            max = 1.0,
            min = -2.0,
            code = 75,
            precipitationProbability = 100,
            snowfall = 2.0
        )
        assertTrue(WeatherAdviceEngine.suggestions(snow, LocalDate.of(2026, 12, 20)).any {
            it.contains("防滑")
        })
    }

    @Test
    fun `thunderstorm safety takes priority over clothing`() {
        val snapshot = snapshot(
            current = 22.0,
            max = 25.0,
            min = 17.0,
            code = 95,
            precipitationProbability = 90,
            windSpeed = 12.0
        )
        val advice = WeatherAdviceEngine.suggestions(snapshot, LocalDate.of(2026, 8, 1))
        assertTrue(advice.first().contains("雷暴"))
        assertTrue(advice.size <= 2)
    }

    @Test
    fun `missing weather gives a gentle fallback advice`() {
        val advice = WeatherAdviceEngine.suggestions(null)
        assertEquals(1, advice.size)
        assertTrue(advice.single().contains("天气数据"))
    }

    @Test
    fun `calendar greeting combines festival with weather advice`() {
        val insight = FestivalInsightEngine.insight(LocalDate.of(2026, 12, 25))
        val line = insight.greetingWith(listOf("昼夜温差 12℃，建议叠穿，早晚加件外套。"))
        assertTrue(line.contains("圣诞快乐"))
        assertTrue(line.contains("叠穿"))
        assertNull(insight.solarTerm)
        assertNull(FestivalInsightEngine.insight(LocalDate.of(2026, 12, 27)).festival)
    }

    private fun snapshot(
        current: Double,
        max: Double,
        min: Double,
        code: Int,
        precipitationProbability: Int,
        precipitation: Double = 0.0,
        snowfall: Double = 0.0,
        windSpeed: Double = 1.0
    ): WeatherSnapshot {
        val date = LocalDate.of(2026, 1, 1)
        return WeatherSnapshot(
            location = WeatherLocation("测试校区", 28.68, 115.86),
            now = WeatherNow(
                time = LocalDateTime.of(2026, 1, 1, 8, 0),
                temperature = current,
                apparentTemperature = current,
                humidity = 60,
                windSpeed = windSpeed,
                precipitation = precipitation,
                weatherCode = code,
                snowfall = snowfall
            ),
            hourly = emptyList(),
            daily = listOf(
                WeatherDaily(
                    date = date,
                    weatherCode = code,
                    maxTemperature = max,
                    minTemperature = min,
                    precipitationProbabilityMax = precipitationProbability
                )
            ),
            fetchedAt = 0L
        )
    }
}
