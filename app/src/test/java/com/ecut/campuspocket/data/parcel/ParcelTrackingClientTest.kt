package com.ecut.campuspocket.data.parcel

import com.ecut.campuspocket.network.CampusEndpoints
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 查单客户端：会话预热、请求头、退避冷却、轨迹解析、蜜罐熔断、多源降级、H5 兜底 URL（全部走本地拦截器，不触网）。 */
class ParcelTrackingClientTest {

    private data class Reply(
        val code: Int,
        val body: String,
        val contentType: String = "application/json",
        val setCookies: List<String> = emptyList()
    )

    private class FakeHttp(private val router: (String) -> Reply?) {
        val urls = mutableListOf<String>()
        val requests = mutableListOf<Request>()
        val client: OkHttpClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val request = chain.request()
                val url = request.url.toString()
                synchronized(urls) {
                    urls += url
                    requests += request
                }
                val reply = router(url) ?: Reply(503, "no route", "text/plain")
                val builder = Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                    .code(reply.code).message("fake")
                    .body(reply.body.toResponseBody(reply.contentType.toMediaType()))
                reply.setCookies.forEach { builder.addHeader("Set-Cookie", it) }
                builder.build()
            }
            .build()
    }

    private val rules = ParcelTestFixtures.rules
    private val now = 5_000L

    private fun kuaidiJson(contexts: List<String>, state: String? = "0", status: String = "200"): String {
        val data = JsonArray()
        contexts.forEach { context ->
            data.add(JsonObject().apply {
                addProperty("ftime", "2026-12-23 10:00:00")
                addProperty("context", context)
            })
        }
        return JsonObject().apply {
            addProperty("message", "ok")
            addProperty("status", status)
            if (state != null) addProperty("state", state)
            add("data", data)
        }.toString()
    }

    private fun clientOf(
        fake: FakeHttp,
        sources: List<TrackingSource> = ParcelTrackingClient.DEFAULT_SOURCES
    ): ParcelTrackingClient = ParcelTrackingClient(
        client = fake.client, rules = rules, sources = sources, now = { now }
    )

    private fun snapshotFor(context: String, state: String?, carrier: String = "YTO"): TrackingSnapshot? {
        val fake = FakeHttp { Reply(200, kuaidiJson(listOf(context), state)) }
        return clientOf(fake).query("YT1234567890123", carrier, "1234")
    }

    @Test
    fun `primary json source parses tracks, phone tail and inline pickup code`() {
        val fake = FakeHttp { url ->
            if (url.contains("m.kuaidi100.com/query") && url.contains("postid=YT1234567890123") &&
                url.contains("type=yuantong")
            ) {
                Reply(
                    200,
                    kuaidiJson(
                        listOf(
                            "快件已到达【东华理工广兰校区菜鸟驿站】，请凭取件码 1-2-304 取件",
                            "运输中"
                        )
                    )
                )
            } else null
        }
        val snapshot = clientOf(fake).query("YT1234567890123", "YTO", "1234")
        assertNotNull(snapshot)
        snapshot!!
        assertEquals("kuaidi100-json", snapshot.sourceName)
        assertEquals("YT1234567890123", snapshot.trackingNo)
        assertEquals("YTO", snapshot.carrierCode)
        assertEquals(ParcelStatus.READY_FOR_PICKUP, snapshot.status)
        assertEquals("1-2-304", snapshot.pickupCode)
        assertEquals("广兰校区菜鸟驿站", snapshot.stationName)
        assertEquals(ParcelPlatform.TAOBAO_CAINIAO, snapshot.platform)
        assertEquals(2, snapshot.lastTracks.size)
        assertEquals("快件已到达【东华理工广兰校区菜鸟驿站】，请凭取件码 1-2-304 取件", snapshot.lastTrackSummary)
        assertEquals(now, snapshot.syncedAt)
        assertEquals("先预热首页，再查主源", 2, fake.urls.size)
        assertEquals("https://m.kuaidi100.com/", fake.urls.first())
        val url = fake.urls.last()
        assertTrue(url, url.startsWith("https://m.kuaidi100.com/query?"))
        assertTrue(url, url.contains("type=yuantong"))
        assertTrue(url, url.contains("postid=YT1234567890123"))
        assertTrue(url, url.contains("id=1"))
        assertTrue(url, url.contains("valicode="))
        assertTrue(url, url.contains("temp=0.5"))
        assertTrue(url, url.contains("phone=1234"))
        assertFalse(url, url.contains("resultv2=1"))

        val request = fake.requests.last()
        assertEquals(CampusEndpoints.MOBILE_BROWSER_USER_AGENT, request.header("User-Agent"))
        assertTrue(request.header("User-Agent")!!.startsWith("Mozilla/5.0"))
        assertFalse(request.header("User-Agent")!!.contains("CampusPocket"))
        assertEquals("https://m.kuaidi100.com/", request.header("Referer"))
        assertEquals("https://m.kuaidi100.com", request.header("Origin"))
        assertEquals("XMLHttpRequest", request.header("X-Requested-With"))
        assertEquals("application/json, text/javascript, */*; q=0.01", request.header("Accept"))
        assertEquals("zh-CN,zh;q=0.9", request.header("Accept-Language"))
    }

    @Test
    fun `sf refuses to query without phone tail4 and carries it otherwise`() {
        val fake = FakeHttp { url ->
            if (url.contains("type=shunfeng") && url.contains("phone=0123")) {
                Reply(200, kuaidiJson(listOf("已签收，签收人本人"), state = "3"))
            } else null
        }
        val client = clientOf(fake)
        assertNull(client.query("SF1234567890123"))
        assertTrue("顺丰缺手机尾号不得发请求", fake.urls.isEmpty())

        val snapshot = client.query("SF1234567890123", null, "0123")
        assertNotNull(snapshot)
        assertEquals("SF", snapshot!!.carrierCode)
        assertEquals("查单 state=3 普通签收绝不自动归档", ParcelStatus.IN_TRANSIT, snapshot.status)
        assertEquals("预热 + 一次顺丰查询", 2, fake.urls.size)
        assertEquals("https://m.kuaidi100.com/", fake.urls.first())
        assertTrue(fake.urls.last().contains("type=shunfeng"))
        assertTrue(fake.urls.last().contains("postid=SF1234567890123"))
        assertTrue(fake.urls.last().contains("phone=0123"))
    }

    @Test
    fun `multi source fallback skips rate limited primary and uses the next source`() {
        val primary = TrackingSource("primary", "https://primary.test/query?type={com}&postid={no}{phoneParam}")
        val fallback = TrackingSource("fallback", "https://fallback.test/query?nu={no}&com={com}{phoneParam}")
        val fake = FakeHttp { url ->
            when {
                url.startsWith("https://primary.test/") -> Reply(200, kuaidiJson(emptyList(), status = "400"))
                url.startsWith("https://fallback.test/") -> Reply(
                    200,
                    kuaidiJson(listOf("快件已到达【北门丰巢快递柜】，凭取件码 87654321 取件"))
                )
                else -> null
            }
        }
        val snapshot = clientOf(fake, sources = listOf(primary, fallback))
            .query("ZTO123456789012", "ZTO", "5678")
        assertNotNull(snapshot)
        snapshot!!
        assertEquals("fallback", snapshot.sourceName)
        assertEquals("ZTO", snapshot.carrierCode)
        assertEquals(ParcelStatus.READY_FOR_PICKUP, snapshot.status)
        assertEquals("87654321", snapshot.pickupCode)
        assertEquals("北门丰巢快递柜", snapshot.stationName)
        assertEquals(
            listOf(
                "https://primary.test/query?type=zhongtong&postid=ZTO123456789012&phone=5678",
                "https://fallback.test/query?nu=ZTO123456789012&com=zhongtong&phone=5678"
            ),
            fake.urls
        )
    }

    @Test
    fun `silently degrades to null when all sources fail or return bad payloads`() {
        val failing = FakeHttp { null }
        assertNull(clientOf(failing).query("YT1234567890123", "YTO", "1234"))
        assertEquals("首页预热 + 默认两个公开源各尝试一次", 3, failing.urls.size)
        assertEquals("https://m.kuaidi100.com/", failing.urls.first())

        val htmlOnly = FakeHttp { Reply(200, "<html><body>请输入验证码</body></html>", "text/html") }
        assertNull(clientOf(htmlOnly).query("YT1234567890123", "YTO", "1234"))
        assertEquals(3, htmlOnly.urls.size)

        val empty = FakeHttp { Reply(200, kuaidiJson(emptyList())) }
        assertNull(clientOf(empty).query("YT1234567890123", "YTO", "1234"))
        assertEquals(3, empty.urls.size)
    }

    @Test
    fun `maps kuaidi100 state to parcel status and lets pickup code override out for delivery`() {
        assertEquals(ParcelStatus.OUT_FOR_DELIVERY, snapshotFor("快件正在派送中，请保持电话畅通", "5")!!.status)
        assertEquals(ParcelStatus.IN_TRANSIT, snapshotFor("快件已揽收", "0")!!.status)
        assertNull(snapshotFor("快件已揽收", "0")!!.pickupCode)

        val readyWins = snapshotFor("快件已到达【南区菜鸟驿站】，凭取件码 1-2-304 取件", "5")!!
        assertEquals(ParcelStatus.READY_FOR_PICKUP, readyWins.status)
        assertEquals("1-2-304", readyWins.pickupCode)

        val signedWins = snapshotFor("快件已到达【南区菜鸟驿站】，取件码 1-2-304 已签收", "3")!!
        assertEquals(ParcelStatus.READY_FOR_PICKUP, signedWins.status)
        assertEquals("1-2-304", signedWins.pickupCode)
    }

    @Test
    fun `state 3 with pickup code or station inbound becomes ready but never auto archives`() {
        val stationInbound = snapshotFor(
            "快件已到达【东华理工广兰校区菜鸟驿站】，请凭取件码 1-2-304 取件", "3"
        )!!
        assertEquals(ParcelStatus.READY_FOR_PICKUP, stationInbound.status)
        assertTrue("查单结果绝不能直接归档", stationInbound.status != ParcelStatus.PICKED_UP)
        assertEquals("1-2-304", stationInbound.pickupCode)

        // 无取件码但最新轨迹明确入库到驿站 / 快递柜：同样只推进到待取。
        val inboundOnly = snapshotFor("快件已到达东华理工北门丰巢快递柜，请及时取件", "3")!!
        assertEquals(ParcelStatus.READY_FOR_PICKUP, inboundOnly.status)

        // 普通签收（快递员提前点签收 / 门卫代签）：保持 IN_TRANSIT，轨迹完整展示，交由用户手动核销。
        val signed = snapshotFor("快件已签收，签收人：门卫代签", "3")!!
        assertEquals(ParcelStatus.IN_TRANSIT, signed.status)
        assertTrue(signed.status != ParcelStatus.PICKED_UP)
        assertEquals("快件已签收，签收人：门卫代签", signed.lastTrackSummary)

        // 明确派送中的最新轨迹即使 state=3 仍按派送中处理，不被归档。
        val delivering = snapshotFor("快件正在派送中，请保持电话畅通", "3")!!
        assertEquals(ParcelStatus.OUT_FOR_DELIVERY, delivering.status)
    }

    @Test
    fun `polling policy backs off by status and stops auto polling for ready or picked up`() {
        val minute = 60_000L
        val hour = 60 * minute
        assertFalse(ParcelPollingPolicy.shouldAutoPoll(ParcelStatus.IN_TRANSIT, now, now + 89 * minute))
        assertTrue(ParcelPollingPolicy.shouldAutoPoll(ParcelStatus.IN_TRANSIT, now, now + 90 * minute))
        assertFalse(ParcelPollingPolicy.shouldAutoPoll(ParcelStatus.OUT_FOR_DELIVERY, now, now + 19 * minute))
        assertTrue(ParcelPollingPolicy.shouldAutoPoll(ParcelStatus.OUT_FOR_DELIVERY, now, now + 20 * minute))
        assertFalse(ParcelPollingPolicy.shouldAutoPoll(ParcelStatus.READY_FOR_PICKUP, now, now + 30 * hour))
        assertFalse(ParcelPollingPolicy.shouldAutoPoll(ParcelStatus.PICKED_UP, now, now + 30 * hour))
        assertTrue("从未同步过应立即放行", ParcelPollingPolicy.shouldAutoPoll(ParcelStatus.IN_TRANSIT, 0L, now))

        assertTrue(ParcelPollingPolicy.shouldPoll(ParcelStatus.READY_FOR_PICKUP, now, now, force = true))
        assertTrue(ParcelPollingPolicy.shouldPoll(ParcelStatus.PICKED_UP, now, now, force = true))
        assertFalse(ParcelPollingPolicy.shouldPoll(ParcelStatus.READY_FOR_PICKUP, now, now + 30 * hour))
        assertTrue(ParcelPollingPolicy.shouldPoll(ParcelStatus.OUT_FOR_DELIVERY, now, now + 20 * minute))

        assertEquals(90 * minute, ParcelPollingPolicy.cooldownMillis(ParcelStatus.IN_TRANSIT))
        assertEquals(20 * minute, ParcelPollingPolicy.cooldownMillis(ParcelStatus.OUT_FOR_DELIVERY))
        assertNull(ParcelPollingPolicy.cooldownMillis(ParcelStatus.READY_FOR_PICKUP))
        assertNull(ParcelPollingPolicy.cooldownMillis(ParcelStatus.PICKED_UP))
        assertEquals(now + 90 * minute, ParcelPollingPolicy.nextAutoPollAt(ParcelStatus.IN_TRANSIT, now))
        assertNull(ParcelPollingPolicy.nextAutoPollAt(ParcelStatus.PICKED_UP, now))
    }

    @Test
    fun `h5 fallback url is correctly encoded and carries detected carrier code`() {
        val client = clientOf(FakeHttp { null })
        assertEquals(
            "https://m.kuaidi100.com/result.jsp?nu=SF1234567890123&com=shunfeng",
            client.fallbackH5Url("SF 1234 5678 90123")
        )
        assertEquals(
            "https://m.kuaidi100.com/result.jsp?nu=YT1234567890123&com=yuantong",
            client.fallbackH5Url("YT1234567890123", "YTO")
        )
        assertEquals(
            "https://m.kuaidi100.com/result.jsp?nu=ABC12345678",
            client.fallbackH5Url("ABC12345678")
        )
    }

    @Test
    fun `tracking source template encodes params and omits empty phone param`() {
        val source = TrackingSource("t", "https://x.test/q?no={no}&com={com}{phoneParam}")
        assertEquals(
            "https://x.test/q?no=SF1&com=shunfeng",
            source.buildUrl("SF1", "SF", "shunfeng", null)
        )
        assertEquals(
            "https://x.test/q?no=SF1&com=shunfeng&phone=0123",
            source.buildUrl("SF1", "SF", "shunfeng", "0123")
        )
    }

    @Test
    fun `honeypot fake tracks are always rejected`() {
        val patterns = listOf(
            listOf("快件已由【南昌青山湖测试营业点】揽收，揽收员：小周 000-0000-0001"),
            listOf("快件已由【测试营业点】揽收，揽收员:小周"),
            listOf(
                "快件已由【A营业点】揽收",
                "快件已由【B营业点】揽收",
                "快件已到达【测试分拨中心】"
            )
        )
        patterns.forEach { tracks ->
            assertTrue("应识别为蜜罐假轨迹: $tracks", isHoneypotTracks(tracks))
            val fake = FakeHttp { url ->
                if (url.contains("kuaidi100.com/query")) Reply(200, kuaidiJson(tracks)) else null
            }
            assertNull(
                "命中蜜罐必须返回 null 并尝试下一个源: $tracks",
                clientOf(fake).query("YT1234567890123", "YTO", "1234")
            )
        }
        assertFalse(isHoneypotTracks(listOf("快件已到达【东华理工广兰校区菜鸟驿站】")))
    }

    @Test
    fun `status 200 with only no result markers is rejected`() {
        val markers = listOf("查无结果", "暂无物流信息", "暂无轨迹", "无此单号")
        markers.forEach { marker ->
            assertTrue("应识别为空响应: $marker", isNoResultOnly(listOf(marker)))
            val fake = FakeHttp { url ->
                if (url.contains("kuaidi100.com/query")) {
                    Reply(200, kuaidiJson(listOf(marker)))
                } else null
            }
            assertNull(
                "仅含 $marker 的响应必须返回 null",
                clientOf(fake).query("YT1234567890123", "YTO", "1234")
            )
        }
        assertFalse(isNoResultOnly(listOf("快件已到达【东华理工广兰校区菜鸟驿站】")))
    }

    @Test
    fun `session warmup cookie is cached and real zto and sf tracks parse with browser headers`() {
        val fake = FakeHttp { url ->
            when {
                url == "https://m.kuaidi100.com/" -> Reply(
                    200,
                    "<html><body>home</body></html>",
                    "text/html",
                    setCookies = listOf("acw_tc=session-123; Path=/; Domain=.kuaidi100.com")
                )
                url.contains("kuaidi100.com/query") && url.contains("type=zhongtong") &&
                    url.contains("postid=ZTO123456789012") -> Reply(
                    200,
                    kuaidiJson(
                        listOf(
                            "快件已到达【东华理工广兰校区菜鸟驿站】，请凭取件码 2-3-456 取件",
                            "快件已由【南昌转运中心】揽收"
                        )
                    )
                )
                url.contains("kuaidi100.com/query") && url.contains("type=shunfeng") &&
                    url.contains("postid=SF1234567890123") -> Reply(
                    200,
                    kuaidiJson(listOf("快件已签收，签收人：本人"), state = "3")
                )
                else -> null
            }
        }
        val client = clientOf(fake)
        val zto = client.query("ZTO123456789012", "ZTO", "5678")
        assertNotNull(zto)
        zto!!
        assertEquals("ZTO", zto.carrierCode)
        assertEquals("kuaidi100-json", zto.sourceName)
        assertEquals("2-3-456", zto.pickupCode)
        assertEquals(2, zto.lastTracks.size)

        val sf = client.query("SF1234567890123", "SF", "0123")
        assertNotNull(sf)
        assertEquals(ParcelStatus.IN_TRANSIT, sf!!.status)

        // Cookie 已被内存 CookieJar 缓存：第二次查询不再重复预热。
        assertEquals(3, fake.urls.size)
        assertEquals("https://m.kuaidi100.com/", fake.urls[0])
        assertTrue(fake.urls[1].startsWith("https://m.kuaidi100.com/query?"))
        assertTrue(fake.urls[1].contains("type=zhongtong"))
        assertTrue(fake.urls[1].contains("postid=ZTO123456789012"))
        assertTrue(fake.urls[1].contains("id=1"))
        assertTrue(fake.urls[1].contains("valicode="))
        assertTrue(fake.urls[1].contains("temp=0.5"))
        assertTrue(fake.urls[1].contains("phone=5678"))
        assertTrue(fake.urls[2].contains("type=shunfeng"))
        assertTrue(fake.urls[2].contains("postid=SF1234567890123"))
        assertTrue(fake.urls[2].contains("phone=0123"))

        val queryRequest = fake.requests[1]
        assertEquals("acw_tc=session-123", queryRequest.header("Cookie"))
        assertEquals("https://m.kuaidi100.com/", queryRequest.header("Referer"))
        assertEquals("https://m.kuaidi100.com", queryRequest.header("Origin"))
        assertEquals("XMLHttpRequest", queryRequest.header("X-Requested-With"))
        assertEquals(CampusEndpoints.MOBILE_BROWSER_USER_AGENT, queryRequest.header("User-Agent"))
        assertFalse(queryRequest.header("User-Agent")!!.contains("CampusPocket"))
        assertEquals("acw_tc=session-123", fake.requests[2].header("Cookie"))
        assertEquals(CampusEndpoints.MOBILE_BROWSER_USER_AGENT, fake.requests[2].header("User-Agent"))
    }

    @Test
    fun `honeypot primary falls back to www backup endpoint`() {
        val fake = FakeHttp { url ->
            when {
                url.contains("m.kuaidi100.com/query") -> Reply(
                    200,
                    kuaidiJson(listOf("快件已由【假营业点】揽收，揽收员：小周 000-0000-0001"))
                )
                url.contains("www.kuaidi100.com/query") -> Reply(
                    200,
                    kuaidiJson(listOf("快件已从【南昌转运中心】发出，下一站【广兰校区】"))
                )
                else -> null
            }
        }
        val snapshot = clientOf(fake).query("YT1234567890123", "YTO", "1234")
        assertNotNull(snapshot)
        assertEquals("kuaidi100-json-basic", snapshot!!.sourceName)
        assertEquals("快件已从【南昌转运中心】发出，下一站【广兰校区】", snapshot.lastTrackSummary)
        val backupUrl = fake.urls.last()
        assertTrue(backupUrl.startsWith("https://www.kuaidi100.com/query?"))
        assertTrue(backupUrl.contains("type=yuantong"))
        assertTrue(backupUrl.contains("postid=YT1234567890123"))
        assertTrue(backupUrl.contains("resultv2=1"))
        assertTrue(backupUrl.contains("phone=1234"))
        assertEquals("https://m.kuaidi100.com/", fake.requests.last().header("Referer"))
        assertEquals("XMLHttpRequest", fake.requests.last().header("X-Requested-With"))
    }
}
