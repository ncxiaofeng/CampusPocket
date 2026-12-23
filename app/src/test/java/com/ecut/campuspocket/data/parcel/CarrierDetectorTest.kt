package com.ecut.campuspocket.data.parcel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 承运商识别：完整单号清洗、前缀 / 正则秒判、纯数字碰撞候选、顺丰强制手机尾号标记。
 */
class CarrierDetectorTest {

    private val detector = ParcelTestFixtures.detector

    @Test
    fun `detects prefixed tracking numbers for every required carrier`() {
        val cases = listOf(
            "SF1234567890123" to "SF",
            "YT1234567890123" to "YTO",
            "ZTO123456789012" to "ZTO",
            "STO123456789012" to "STO",
            "YD1234567890123" to "YD",
            "JT1234567890123" to "JT",
            "JDVA12345678901" to "JD",
            "JDVB12345678901" to "JD",
            "JDVC12345678901" to "JD",
            "JDV123456789012" to "JD",
            "JDX123456789012" to "JD",
            "JD123456789012" to "JD",
            "EMS1234567890" to "EMS",
            "EA123456789CN" to "EMS",
            "DBL1234567890" to "DBL",
            "DPK1234567890" to "DBL",
            "CNSD1234567890" to "CNSD",
            "DN123456789012" to "DN",
            "KY123456789012" to "KY",
            "FW123456789012" to "FW",
            "SXJD1234567890" to "SXJD"
        )
        for ((input, expected) in cases) {
            val detection = detector.detect(input)
            assertEquals("input=$input", expected, detection.carrierCode)
            assertEquals(listOf(expected), detection.candidates)
            assertFalse("input=$input 不应有歧义", detection.ambiguous)
            assertEquals(input.uppercase(), detection.normalizedTrackingNo)
        }
    }

    @Test
    fun `cleans Chinese prefixes, spaces and readable hyphens before detection`() {
        val expected = "SF1234567890123"
        for (raw in listOf(
            "顺丰快递：SF 1234 5678 90123",
            "顺丰速运 SF-1234-5678-90123",
            "运单号：SF1234567890123（顺丰）",
            "   sf1234567890123  ",
            "【顺丰】单号 SF1234567890123"
        )) {
            assertEquals(raw, expected, detector.normalize(raw))
            val detection = detector.detect(raw)
            assertEquals(raw, "SF", detection.carrierCode)
            assertEquals(raw, expected, detection.normalizedTrackingNo)
            assertTrue("顺丰必须强制手机后 4 位", detection.requiresPhoneTail4)
        }
    }

    @Test
    fun `sf requires phone tail4 while other carriers do not`() {
        assertTrue(detector.requiresPhoneTail4("SF"))
        assertTrue(detector.requiresPhoneTail4("sf"))
        assertFalse(detector.requiresPhoneTail4("YTO"))
        assertFalse(detector.requiresPhoneTail4("ZTO"))
        assertFalse(detector.requiresPhoneTail4("JD"))
        assertFalse(detector.requiresPhoneTail4(null))
        assertTrue(detector.supportsPhoneTail4("SF"))
        assertTrue(detector.supportsPhoneTail4("ZTO"))
        assertTrue(detector.supportsPhoneTail4("YTO"))
        assertFalse(detector.supportsPhoneTail4("STO"))
    }

    @Test
    fun `pure numeric single match resolves carrier while collisions stay ambiguous`() {
        // 75 开头 12 位 → 中通 numericPattern 命中。
        val zto = detector.detect("753123456789")
        assertEquals("ZTO", zto.carrierCode)
        assertEquals(listOf("ZTO"), zto.candidates)
        assertFalse(zto.ambiguous)
        assertFalse(zto.requiresPhoneTail4)

        // 77 开头 12 位同时命中中通（7[3-9]…）与申通（77…）→ 碰撞候选，不武断认定。
        val collision = detector.detect("773123456789")
        assertNull(collision.carrierCode)
        assertEquals(listOf("ZTO", "STO"), collision.candidates)
        assertTrue(collision.ambiguous)

        // 13 位 31 开头 → 韵达。
        val yunda = detector.detect("3112345678901")
        assertEquals("YD", yunda.carrierCode)
        assertEquals(listOf("YD"), yunda.candidates)

        // 13 位 98 开头 → 邮政 EMS。
        val ems = detector.detect("9812345678901")
        assertEquals("EMS", ems.carrierCode)
        assertEquals(listOf("EMS"), ems.candidates)

        // 12 位无任何规则命中 → 默认数字候选组（按规则表顺序），承运商待定。
        val fallback = detector.detect("123456789012")
        assertNull(fallback.carrierCode)
        assertEquals(listOf("ZTO", "STO", "YD", "EMS"), fallback.candidates)
        assertTrue(fallback.ambiguous)
    }

    @Test
    fun `unknown or too short tokens produce no carrier candidates`() {
        for (raw in listOf("", "   ", "12345", "ABC123", "ORDER-2024", "恭喜中奖")) {
            val detection = detector.detect(raw)
            assertNull("raw=$raw", detection.carrierCode)
            assertTrue("raw=$raw candidates=${detection.candidates}", detection.candidates.isEmpty())
            assertFalse(detection.requiresPhoneTail4)
            assertFalse(detection.ambiguous)
        }
    }

    @Test
    fun `tail4 and phone tail helpers normalize correctly`() {
        assertEquals("0123", CarrierDetector.tail4Of("SF1234567890123"))
        assertEquals("6789", CarrierDetector.tail4Of("753123456789"))
        assertNull(CarrierDetector.tail4Of(null))
        assertEquals("AB12", CarrierDetector.tail4Of("AB12"))
        assertNull(CarrierDetector.tail4Of("AB1"))
        assertNull(CarrierDetector.tail4Of("ABC"))

        assertEquals("1234", CarrierDetector.normalizePhoneTail4(" 1234 "))
        assertEquals("0123", CarrierDetector.normalizePhoneTail4("0123"))
        assertNull(CarrierDetector.normalizePhoneTail4("1381234"))
        assertNull(CarrierDetector.normalizePhoneTail4("12a4"))
        assertNull(CarrierDetector.normalizePhoneTail4(null))
    }
}
