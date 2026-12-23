package com.ecut.campuspocket.data.parcel

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 网页查单轨迹提取：真实时间戳 + 轨迹行、按时间倒序、驿站 / 取件码推进待取、
 * 广告 / 导航词与蜜罐 / 查无结果过滤，以及绝不自动置为已取件。
 */
class ParcelWebTrackExtractorTest {

    @Test
    fun `extracts timestamped tracks from baidu page and filters ads`() {
        val pageText = """
            百度一下
            下载APP 立即下载
            首页 > 快递查询 > 物流信息
            2026-12-23 14:20:00 快件已到达【东华理工广兰校区菜鸟驿站】，请凭取件码 1-2-304 取件
            2026-12-23 09:10 快件已从【南昌转运中心】发出，下一站【广兰校区】
            12-22 18:00 快件已由【南昌青山湖营业点】揽收
            广告 相关推荐 快递100 快递查询
            百度首页 登录 注册
        """.trimIndent()

        val result = ParcelWebTrackExtractor.extract(pageText)
        assertNotNull(result)
        result!!
        assertEquals(3, result.tracks.size)
        assertEquals(
            "2026-12-23 14:20:00 快件已到达【东华理工广兰校区菜鸟驿站】，请凭取件码 1-2-304 取件",
            result.tracks.first()
        )
        assertEquals("2026-12-23 14:20:00", result.tracks.first().substringBefore(" 快件"))
        assertEquals(
            "快件已到达【东华理工广兰校区菜鸟驿站】，请凭取件码 1-2-304 取件",
            result.lastTrackSummary
        )
        assertEquals("1-2-304", result.pickupCode)
        assertEquals(ParcelStatus.READY_FOR_PICKUP, result.status)
        result.tracks.forEach { track ->
            assertFalse(track.contains("下载APP"))
            assertFalse(track.contains("百度一下"))
            assertFalse(track.contains("相关推荐"))
        }
    }

    @Test
    fun `supports short timestamps and timestamp and body on separate lines`() {
        val pageText = """
            12-23 14:20
            快件已到达东华理工北门丰巢快递柜，请及时取件
            12-23 08:00
            快件已从【南昌转运中心】发出
        """.trimIndent()

        val result = ParcelWebTrackExtractor.extract(pageText)
        assertNotNull(result)
        result!!
        assertEquals(2, result.tracks.size)
        assertEquals("12-23 14:20 快件已到达东华理工北门丰巢快递柜，请及时取件", result.tracks.first())
        assertEquals(ParcelStatus.READY_FOR_PICKUP, result.status)
        assertTrue(result.stationName?.contains("丰巢") == true)
    }

    @Test
    fun `honeypot and no result pages are rejected`() {
        val honeypot = """
            2026-12-23 14:20:00 快件已由【南昌测试营业点】揽收，揽收员：小周 000-0000-0001
            2026-12-23 09:10:00 快件已由【南昌测试营业点】揽收，揽收员:小周
        """.trimIndent()
        assertNull(ParcelWebTrackExtractor.extract(honeypot))

        val noResult = """
            2026-12-23 14:20:00 查无结果
            暂无物流信息
        """.trimIndent()
        assertNull(ParcelWebTrackExtractor.extract(noResult))
    }

    @Test
    fun `signed tracks never auto archive as picked up`() {
        val pageText = """
            2026-12-23 14:20 快件已签收，签收人：门卫代签
            2026-12-22 09:00 快件正在派送中
        """.trimIndent()

        val result = ParcelWebTrackExtractor.extract(pageText)
        assertNotNull(result)
        result!!
        assertTrue(result.status != ParcelStatus.PICKED_UP)
        assertEquals(ParcelStatus.IN_TRANSIT, result.status)
    }

    @Test
    fun `real tracks survive when a honeypot-looking ad line is present`() {
        val pageText = """
            相关推荐 揽收员：小周 000-0000-0001
            2026-12-23 14:20 快件已从【南昌转运中心】发出
        """.trimIndent()

        val result = ParcelWebTrackExtractor.extract(pageText)
        assertNotNull(result)
        assertEquals(1, result!!.tracks.size)
        assertFalse(result.tracks.first().contains("小周"))
    }

    @Test
    fun `baidu mobile body above timestamp pairs consecutive entries`() {
        val pageText = """
            百度一下
            【南昌市】快件已到达南昌中转部
            2026-12-23 14:20:15
            【南昌市】快件已离开南昌中转部，发往杭州
            2026-12-23 08:05:00
        """.trimIndent()

        val result = ParcelWebTrackExtractor.extract(pageText)
        assertNotNull(result)
        result!!
        assertEquals(2, result.tracks.size)
        assertEquals(
            "2026-12-23 14:20:15 【南昌市】快件已到达南昌中转部",
            result.tracks[0]
        )
        assertEquals(
            "2026-12-23 08:05:00 【南昌市】快件已离开南昌中转部，发往杭州",
            result.tracks[1]
        )
        assertEquals("【南昌市】快件已到达南昌中转部", result.lastTrackSummary)
        assertEquals(ParcelStatus.IN_TRANSIT, result.status)
    }

    @Test
    fun `status label between time and body is kept as prefix`() {
        val pageText = """
            12-23 14:20
            运输中
            快件离开杭州发往南昌
            12-23 10:00 运输中 快件已到达杭州转运中心
        """.trimIndent()

        val result = ParcelWebTrackExtractor.extract(pageText)
        assertNotNull(result)
        result!!
        assertEquals(2, result.tracks.size)
        assertEquals("12-23 14:20 [运输中] 快件离开杭州发往南昌", result.tracks[0])
        assertEquals("12-23 10:00 [运输中] 快件已到达杭州转运中心", result.tracks[1])
    }

    @Test
    fun `chinese dates and relative dates resolve with reference date`() {
        val pageText = """
            12月23日 14:20
            快件已从杭州发往南昌
            昨天 18:30
            快件已到达南昌中转部
            前天 09:10
            快件已由杭州营业点揽收
        """.trimIndent()

        val result = ParcelWebTrackExtractor.extract(
            pageText,
            referenceDate = LocalDate.of(2026, 12, 23)
        )
        assertNotNull(result)
        result!!
        assertEquals(3, result.tracks.size)
        assertTrue(result.tracks[0].startsWith("12月23日 14:20 "))
        assertTrue(result.tracks[1].startsWith("昨天 18:30 "))
        assertTrue(result.tracks[2].startsWith("前天 09:10 "))
        assertTrue(result.tracks[0].contains("快件已从杭州发往南昌"))
    }

    @Test
    fun `full chinese date timestamp and trailing timestamp are supported`() {
        val pageText = """
            2026年12月23日 14:20 快件已离开杭州发往南昌
            快件已到达【南昌中转部】 2026-12-23 09:10
            快件已从【杭州转运中心】发出 2026-12-23 08:00
        """.trimIndent()

        val result = ParcelWebTrackExtractor.extract(pageText)
        assertNotNull(result)
        result!!
        assertEquals(3, result.tracks.size)
        assertEquals(
            "2026年12月23日 14:20 快件已离开杭州发往南昌",
            result.tracks[0]
        )
        assertEquals(
            "2026-12-23 09:10 快件已到达【南昌中转部】",
            result.tracks[1]
        )
        assertEquals(
            "2026-12-23 08:00 快件已从【杭州转运中心】发出",
            result.tracks[2]
        )
    }

    @Test
    fun `real baidu mobile official card extracts latest progress with multiline continuation`() {
        val pageText = """
            官方 申通快递单号查询 >
            本服务由申通快递为您提供
            已签收
            快递单号：773458452646672
            发件时间：2026-12-22 18:28:14
            最新进展：2026-12-23 18:46:58 【驿站】包裹已签收！如有问题请联系：代收点18970945848，
            您的快递已经妥投，投诉电话：950560。有事呼叫我，勿找平台，多一份感恩。
            进展更新于2026-12-23 18:46:58
        """.trimIndent()

        val result = ParcelWebTrackExtractor.extract(pageText)
        assertNotNull(result)
        result!!
        assertEquals(1, result.tracks.size)
        val track = result.tracks.first()
        assertTrue(track.startsWith("2026-12-23 18:46:58 "))
        assertTrue(track.contains("【驿站】包裹已签收"))
        assertTrue(track.contains("代收点18970945848"))
        assertTrue(track.contains("您的快递已经妥投"))
        assertFalse(track.contains("进展更新于"))
        assertFalse(track.contains("发件时间"))
        assertEquals(ParcelStatus.READY_FOR_PICKUP, result.status)
        assertTrue(result.status != ParcelStatus.PICKED_UP)
        assertEquals(result.lastTrackSummary, track.substringAfter("2026-12-23 18:46:58 "))
    }

    @Test
    fun `kuaidi100 date line time line then body line extracts tracks`() {
        val pageText = """
            2026-12-23
            14:20
            快件已到达【东华理工广兰校区菜鸟驿站】，请凭取件码 1-2-304 取件
            2026-12-22
            09:10
            快件已从【南昌转运中心】发出
        """.trimIndent()

        val result = ParcelWebTrackExtractor.extract(pageText)
        assertNotNull(result)
        result!!
        assertEquals(2, result.tracks.size)
        assertEquals(
            "2026-12-23 14:20 快件已到达【东华理工广兰校区菜鸟驿站】，请凭取件码 1-2-304 取件",
            result.tracks[0]
        )
        assertEquals("2026-12-22 09:10 快件已从【南昌转运中心】发出", result.tracks[1])
        assertEquals("1-2-304", result.pickupCode)
        assertEquals(ParcelStatus.READY_FOR_PICKUP, result.status)
    }

    @Test
    fun `ad and honeypot noise never leaks into parsed tracks`() {
        val pageText = """
            百度一下
            下载APP 立即下载
            相关推荐 揽收员：小周 000-0000-0001
            2026-12-23 14:20 快件已从【南昌转运中心】发出
            2026-12-22 09:10 快件已到达【东华理工广兰校区菜鸟驿站】，请凭取件码 1-2-304 取件
            广告 快递100 快递查询 百度首页 登录 注册
        """.trimIndent()

        val result = ParcelWebTrackExtractor.extract(pageText)
        assertNotNull(result)
        result!!
        assertEquals(2, result.tracks.size)
        result.tracks.forEach { track ->
            assertFalse(track.contains("下载APP"))
            assertFalse(track.contains("百度一下"))
            assertFalse(track.contains("相关推荐"))
            assertFalse(track.contains("广告"))
            assertFalse(track.contains("小周"))
            assertFalse(track.contains("000-0000-0001"))
        }
        assertEquals(ParcelStatus.READY_FOR_PICKUP, result.status)
    }
}
