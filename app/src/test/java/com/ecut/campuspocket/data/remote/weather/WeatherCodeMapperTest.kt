package com.ecut.campuspocket.data.remote.weather

import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Open-Meteo 虚假降雨纠偏、nmc 哨兵清洗、三源状态码映射。
 *
 * 这些是纯函数测试，不需要网络也不需要 Android 运行时。
 */
class WeatherCodeMapperTest {

    // ---------------------------------------------------------------------
    // 1. Open-Meteo 虚假降雨纠偏
    // ---------------------------------------------------------------------

    @Test
    fun `downgrades false rain to clear when air is dry and sky is open`() {
        // 任务书用例：code=51/80, precipitation=0.05, cloud_cover=20 → 多云/晴
        // cloudCover=20 落在 20..50 区间 → 多云(2)
        assertEquals(
            2,
            WeatherCodeMapper.correctOpenMeteoFalseRain(
                code = 51, precipitation = 0.05, cloudCover = 20
            )
        )
        assertEquals(
            2,
            WeatherCodeMapper.correctOpenMeteoFalseRain(
                code = 80, precipitation = 0.05, cloudCover = 20
            )
        )
        // cloudCover=19 严格小于 20 → 晴(0)
        assertEquals(
            0,
            WeatherCodeMapper.correctOpenMeteoFalseRain(
                code = 51, precipitation = 0.05, cloudCover = 19
            )
        )
        // cloudCover=0 → 晴(0)
        assertEquals(
            0,
            WeatherCodeMapper.correctOpenMeteoFalseRain(
                code = 80, precipitation = 0.0, cloudCover = 0
            )
        )
    }

    @Test
    fun `downgrades false rain to overcast when thin rain under thick cloud`() {
        // 任务书用例：precipitation=0.05, cloud_cover=70 → 阴天(3)
        assertEquals(
            3,
            WeatherCodeMapper.correctOpenMeteoFalseRain(
                code = 51, precipitation = 0.05, cloudCover = 70
            )
        )
        assertEquals(
            3,
            WeatherCodeMapper.correctOpenMeteoFalseRain(
                code = 80, precipitation = 0.05, cloudCover = 100
            )
        )
    }

    @Test
    fun `keeps genuine heavy rain untouched`() {
        // 真大雨：降水量足够大，绝不降级
        assertEquals(
            65,
            WeatherCodeMapper.correctOpenMeteoFalseRain(
                code = 65, precipitation = 5.0, cloudCover = 100
            )
        )
        assertEquals(
            80,
            WeatherCodeMapper.correctOpenMeteoFalseRain(
                code = 80, precipitation = 3.2, cloudCover = 90
            )
        )
        // precipitation >= 0.2 且云量小：仍是降水，物理上不自洽但不臆断降级
        assertEquals(
            51,
            WeatherCodeMapper.correctOpenMeteoFalseRain(
                code = 51, precipitation = 0.9, cloudCover = 10
            )
        )
    }

    @Test
    fun `leaves non precipitation codes alone`() {
        listOf(0, 1, 2, 3, 45, 48, 71, 73, 95).forEach { code ->
            assertEquals(
                code,
                WeatherCodeMapper.correctOpenMeteoFalseRain(
                    code = code, precipitation = 0.0, cloudCover = 0
                )
            )
        }
    }

    @Test
    fun `does not guess when physics fields are missing`() {
        // 缺测（null）时不做臆断：降水码原样保留，避免把真实降水误判成晴
        assertEquals(
            61,
            WeatherCodeMapper.correctOpenMeteoFalseRain(
                code = 61, precipitation = null, cloudCover = 10
            )
        )
        assertEquals(
            61,
            WeatherCodeMapper.correctOpenMeteoFalseRain(
                code = 61, precipitation = 0.05, cloudCover = null
            )
        )
    }

    @Test
    fun `open meteo entry point applies correction then normalizes`() {
        // L3 作为实况主源：先纠偏再归一化
        assertEquals(2, WeatherCodeMapper.openMeteoToWmo(51, 0.05, 20))
        assertEquals(0, WeatherCodeMapper.openMeteoToWmo(80, 0.05, 10))
        assertEquals(3, WeatherCodeMapper.openMeteoToWmo(51, 0.05, 70))
        // 未知码归一成「阴」
        assertEquals(3, WeatherCodeMapper.openMeteoToWmo(999, null, null))
    }

    // ---------------------------------------------------------------------
    // 2. nmc `9999` 哨兵清洗
    // ---------------------------------------------------------------------

    @Test
    fun `cleans nmc numeric sentinels to null`() {
        assertNull(WeatherCodeMapper.cleanNmcNumber(9999.0))
        assertNull(WeatherCodeMapper.cleanNmcNumber(999.0))
        assertNull(WeatherCodeMapper.cleanNmcNumber(1234.5))
        assertNull(WeatherCodeMapper.cleanNmcNumber(null))
        assertNull(WeatherCodeMapper.cleanNmcNumber(Double.NaN))
        assertNull(WeatherCodeMapper.cleanNmcNumber(Double.POSITIVE_INFINITY))

        // 正常值必须原样保留（998 不算哨兵，999 才算）
        assertEquals(19.2, WeatherCodeMapper.cleanNmcNumber(19.2)!!, 0.0001)
        assertEquals(0.0, WeatherCodeMapper.cleanNmcNumber(0.0)!!, 0.0001)
        assertEquals(998.0, WeatherCodeMapper.cleanNmcNumber(998.0)!!, 0.0001)
    }

    @Test
    fun `cleans nmc text sentinels to null`() {
        assertNull(WeatherCodeMapper.cleanNmcText("9999"))
        assertNull(WeatherCodeMapper.cleanNmcText(" 9999 "))
        assertNull(WeatherCodeMapper.cleanNmcText("-"))
        assertNull(WeatherCodeMapper.cleanNmcText(""))
        assertNull(WeatherCodeMapper.cleanNmcText("   "))
        assertNull(WeatherCodeMapper.cleanNmcText(null))
        assertNull(WeatherCodeMapper.cleanNmcText("999.0"))

        assertEquals("多云", WeatherCodeMapper.cleanNmcText("多云"))
        assertEquals("1", WeatherCodeMapper.cleanNmcText("1"))
    }

    @Test
    fun `parses nmc img code and treats 9999 as missing`() {
        assertEquals(0, WeatherCodeMapper.parseNmcImg("0"))
        assertEquals(7, WeatherCodeMapper.parseNmcImg("7"))
        assertNull(WeatherCodeMapper.parseNmcImg("9999"))
        assertNull(WeatherCodeMapper.parseNmcImg(null))
        assertNull(WeatherCodeMapper.parseNmcImg("多云"))
    }

    // ---------------------------------------------------------------------
    // 3. L1 img 数字码映射
    // ---------------------------------------------------------------------

    @Test
    fun `maps nmc img codes covering every documented bucket`() {
        // 晴 / 多云 / 阴
        assertEquals(0, WeatherCodeMapper.mapNmcImg(0))
        assertEquals(2, WeatherCodeMapper.mapNmcImg(1))
        assertEquals(3, WeatherCodeMapper.mapNmcImg(2))
        // 雾
        listOf(18, 32, 49, 57, 58).forEach { assertEquals(45, WeatherCodeMapper.mapNmcImg(it)) }
        // 霾
        listOf(53, 54, 55, 56).forEach { assertEquals(45, WeatherCodeMapper.mapNmcImg(it)) }
        // 小雨 / 阵雨
        assertEquals(80, WeatherCodeMapper.mapNmcImg(3))
        assertEquals(61, WeatherCodeMapper.mapNmcImg(7))
        assertEquals(80, WeatherCodeMapper.mapNmcImg(21))
        // 中雨
        assertEquals(63, WeatherCodeMapper.mapNmcImg(8))
        assertEquals(63, WeatherCodeMapper.mapNmcImg(22))
        // 大雨暴雨
        listOf(9, 10, 11, 12, 19, 23, 24, 25).forEach {
            assertEquals(65, WeatherCodeMapper.mapNmcImg(it))
        }
        // 雷阵雨
        assertEquals(95, WeatherCodeMapper.mapNmcImg(4))
        assertEquals(95, WeatherCodeMapper.mapNmcImg(5))
        // 雨夹雪
        assertEquals(66, WeatherCodeMapper.mapNmcImg(6))
        // 小雪
        listOf(13, 14, 26).forEach { assertEquals(71, WeatherCodeMapper.mapNmcImg(it)) }
        // 中大暴雪
        listOf(15, 16, 17, 27, 28).forEach { assertEquals(75, WeatherCodeMapper.mapNmcImg(it)) }
        // 沙尘
        listOf(20, 29, 30, 31).forEach { assertEquals(45, WeatherCodeMapper.mapNmcImg(it)) }
        // 未命中
        assertNull(WeatherCodeMapper.mapNmcImg(999))
    }

    @Test
    fun `maps nmc info text with strong weather first`() {
        // 强天气优先：「雷阵雨转小雨」必须判成雷
        assertEquals(95, WeatherCodeMapper.mapNmcInfo("雷阵雨转小雨"))
        assertEquals(95, WeatherCodeMapper.mapNmcInfo("雷阵雨"))
        // 冻雨 / 雨夹雪 先于雪与雨
        assertEquals(66, WeatherCodeMapper.mapNmcInfo("冻雨"))
        assertEquals(66, WeatherCodeMapper.mapNmcInfo("雨夹雪"))
        // 雪分级
        assertEquals(75, WeatherCodeMapper.mapNmcInfo("暴雪"))
        assertEquals(75, WeatherCodeMapper.mapNmcInfo("大雪"))
        assertEquals(73, WeatherCodeMapper.mapNmcInfo("中雪"))
        assertEquals(85, WeatherCodeMapper.mapNmcInfo("阵雪"))
        assertEquals(71, WeatherCodeMapper.mapNmcInfo("小雪"))
        // 雨分级（强 → 弱）
        assertEquals(65, WeatherCodeMapper.mapNmcInfo("特大暴雨"))
        assertEquals(65, WeatherCodeMapper.mapNmcInfo("暴雨"))
        assertEquals(65, WeatherCodeMapper.mapNmcInfo("大雨"))
        assertEquals(63, WeatherCodeMapper.mapNmcInfo("中雨"))
        assertEquals(80, WeatherCodeMapper.mapNmcInfo("阵雨"))
        assertEquals(51, WeatherCodeMapper.mapNmcInfo("毛毛雨"))
        assertEquals(61, WeatherCodeMapper.mapNmcInfo("小雨"))
        // 雾 / 霾 / 沙尘
        assertEquals(45, WeatherCodeMapper.mapNmcInfo("大雾"))
        assertEquals(45, WeatherCodeMapper.mapNmcInfo("中度霾"))
        assertEquals(45, WeatherCodeMapper.mapNmcInfo("扬沙"))
        // 阴晴：多云必须先于晴判定
        assertEquals(3, WeatherCodeMapper.mapNmcInfo("阴"))
        assertEquals(2, WeatherCodeMapper.mapNmcInfo("多云"))
        assertEquals(0, WeatherCodeMapper.mapNmcInfo("晴"))
        // 缺测
        assertNull(WeatherCodeMapper.mapNmcInfo("9999"))
        assertNull(WeatherCodeMapper.mapNmcInfo("-"))
        assertNull(WeatherCodeMapper.mapNmcInfo(null))
    }

    @Test
    fun `nmc entry prefers img then falls back to info`() {
        // img 可用 → 用 img，忽略 info
        assertEquals(0, WeatherCodeMapper.nmcToWmo("0", "小雨"))
        // img 是哨兵 → 用 info 兜底
        assertEquals(61, WeatherCodeMapper.nmcToWmo("9999", "小雨"))
        assertEquals(2, WeatherCodeMapper.nmcToWmo("9999", "多云"))
        // 两者都不可用
        assertNull(WeatherCodeMapper.nmcToWmo("9999", "-"))
        assertNull(WeatherCodeMapper.nmcToWmo(null, null))
    }

    // ---------------------------------------------------------------------
    // 4. L2 MET Norway 映射
    // ---------------------------------------------------------------------

    @Test
    fun `strips met day night and polar twilight suffixes`() {
        assertEquals("clearsky", WeatherCodeMapper.stripMetSuffix("clearsky_day"))
        assertEquals("clearsky", WeatherCodeMapper.stripMetSuffix("clearsky_night"))
        assertEquals("clearsky", WeatherCodeMapper.stripMetSuffix("clearsky_polartwilight"))
        assertEquals("clearsky", WeatherCodeMapper.stripMetSuffix("CLEARSKY_DAY"))
        assertEquals("lightrain", WeatherCodeMapper.stripMetSuffix("lightrain"))
        assertEquals("", WeatherCodeMapper.stripMetSuffix(null))
    }

    @Test
    fun `maps met symbol codes with thunder first`() {
        // thunder 优先：即便同时含 rain 也先判雷
        assertEquals(95, WeatherCodeMapper.metToWmo("rainandthunder"))
        assertEquals(95, WeatherCodeMapper.metToWmo("heavyrainandthunder"))
        assertEquals(95, WeatherCodeMapper.metToWmo("rainandthunder_day"))
        // sleet 先于 snow / rain
        assertEquals(66, WeatherCodeMapper.metToWmo("sleet"))
        assertEquals(66, WeatherCodeMapper.metToWmo("lightsleet"))
        // snow
        assertEquals(71, WeatherCodeMapper.metToWmo("lightsnow"))
        assertEquals(71, WeatherCodeMapper.metToWmo("snow"))
        assertEquals(75, WeatherCodeMapper.metToWmo("heavysnow"))
        assertEquals(85, WeatherCodeMapper.metToWmo("snowshowers"))
        // rain
        assertEquals(61, WeatherCodeMapper.metToWmo("lightrain"))
        assertEquals(61, WeatherCodeMapper.metToWmo("lightrainshowers"))
        assertEquals(63, WeatherCodeMapper.metToWmo("rain"))
        assertEquals(65, WeatherCodeMapper.metToWmo("heavyrain"))
        assertEquals(80, WeatherCodeMapper.metToWmo("rainshowers"))
        // fog
        assertEquals(45, WeatherCodeMapper.metToWmo("fog"))
        // cloudy
        assertEquals(2, WeatherCodeMapper.metToWmo("partlycloudy_day"))
        assertEquals(3, WeatherCodeMapper.metToWmo("cloudy"))
        // clear / fair
        assertEquals(0, WeatherCodeMapper.metToWmo("clearsky_day"))
        assertEquals(0, WeatherCodeMapper.metToWmo("clearsky_night"))
        assertEquals(1, WeatherCodeMapper.metToWmo("fair_day"))
        // 未知
        assertEquals(3, WeatherCodeMapper.metToWmo(null))
        assertEquals(3, WeatherCodeMapper.metToWmo(""))
    }

    @Test
    fun `detects met night suffix separately from code table`() {
        assertTrue(WeatherCodeMapper.metIsNightSymbol("clearsky_night"))
        assertTrue(WeatherCodeMapper.metIsNightSymbol("PARTLYCLOUDY_NIGHT"))
        assertTrue(!WeatherCodeMapper.metIsNightSymbol("clearsky_day"))
        assertTrue(!WeatherCodeMapper.metIsNightSymbol("clearsky"))
        assertTrue(!WeatherCodeMapper.metIsNightSymbol(null))
        // 昼夜标记不影响码表结果
        assertEquals(
            WeatherCodeMapper.metToWmo("clearsky_day"),
            WeatherCodeMapper.metToWmo("clearsky_night")
        )
    }

    // ---------------------------------------------------------------------
    // 5. WMO 归一化（保证渲染层永远有场景）
    // ---------------------------------------------------------------------

    @Test
    fun `normalizes unknown wmo codes to overcast`() {
        assertEquals(3, WeatherCodeMapper.normalizeWmo(null))
        assertEquals(3, WeatherCodeMapper.normalizeWmo(999))
        assertEquals(3, WeatherCodeMapper.normalizeWmo(-1))
        // 已知码原样保留
        listOf(0, 1, 2, 3, 45, 48, 61, 65, 71, 80, 95, 99).forEach {
            assertEquals(it, WeatherCodeMapper.normalizeWmo(it))
        }
    }

    @Test
    fun `recognizes precipitation code ranges`() {
        listOf(51, 53, 55, 56, 57, 61, 63, 65, 66, 67, 80, 81, 82).forEach {
            assertTrue("$it should be precipitation", WeatherCodeMapper.isWmoPrecipitation(it))
        }
        listOf(0, 1, 2, 3, 45, 48, 71, 73, 75, 85, 95).forEach {
            assertTrue("$it should not be precipitation", !WeatherCodeMapper.isWmoPrecipitation(it))
        }
    }
}
