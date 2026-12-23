package com.ecut.campuspocket.data.parcel

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URLDecoder

/** BYOK 查单 API：快递鸟签名 / 表单 / 轨迹解析、阿里云 AppCode / 通用 JSON、优先级与安全不变量。 */
class ParcelApiByokTest {

    private data class Reply(
        val code: Int,
        val body: String,
        val contentType: String = "application/json"
    )

    private class FakeHttp(private val router: (Request) -> Reply?) {
        val requests = mutableListOf<Request>()
        val bodies = mutableListOf<String>()
        val client: OkHttpClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val request = chain.request()
                val body = request.body?.let { requestBody ->
                    Buffer().also { requestBody.writeTo(it) }.readUtf8()
                }.orEmpty()
                requests += request
                bodies += body
                val reply = router(request) ?: Reply(503, "no route", "text/plain")
                Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                    .code(reply.code).message("fake")
                    .body(reply.body.toResponseBody(reply.contentType.toMediaType()))
                    .build()
            }
            .build()
    }

    private val rules = ParcelTestFixtures.rules

    private fun clientOf(
        fake: FakeHttp,
        config: ParcelApiConfig?
    ): ParcelTrackingClient = ParcelTrackingClient(
        client = fake.client,
        rules = rules,
        apiConfigProvider = { config },
        now = { 5_000L }
    )

    @Test
    fun `kdniao data sign matches base64 of lower md5 hex`() {
        val requestData = """{"LogisticCode":"YT1234567890123","ShipperCode":"YTO"}"""
        val appKey = "test-app-key"
        assertEquals(
            "991212f1be973dfa2392ec1e6e5d2f48",
            ParcelApiSignatures.md5LowerHex(requestData + appKey)
        )
        assertEquals(
            "OTkxMjEyZjFiZTk3M2RmYTIzOTJlYzFlNmU1ZDJmNDg=",
            ParcelApiSignatures.kdniaoDataSignRaw(requestData, appKey)
        )
        assertEquals(
            "OTkxMjEyZjFiZTk3M2RmYTIzOTJlYzFlNmU1ZDJmNDg%3D",
            ParcelApiSignatures.kdniaoDataSign(requestData, appKey)
        )
    }

    @Test
    fun `configured kdniao is queried first and its traces are parsed`() {
        val fake = FakeHttp { request ->
            if (request.url.toString() == ParcelTrackingClient.KDNIAO_ENDPOINT) {
                Reply(
                    200,
                    """
                    {
                      "EBusinessID": "123456",
                      "Success": true,
                      "State": "3",
                      "Traces": [
                        {"AcceptTime":"2026-12-23 14:20:00","AcceptStation":"快件已到达【东华理工广兰校区菜鸟驿站】，请凭取件码 1-2-304 取件"},
                        {"AcceptTime":"2026-12-22 09:00:00","AcceptStation":"快件已由【南昌转运中心】揽收"}
                      ]
                    }
                    """.trimIndent()
                )
            } else {
                null
            }
        }
        val config = ParcelApiConfig(
            mode = ParcelApiMode.KDNIAO,
            kdniaoBusinessId = "123456",
            kdniaoAppKey = "test-app-key"
        )
        val snapshot = clientOf(fake, config).query("YT1234567890123", "YTO", "1234")
        assertNotNull(snapshot)
        snapshot!!
        assertEquals("kdniao", snapshot.sourceName)
        assertEquals("YT1234567890123", snapshot.trackingNo)
        assertEquals("YTO", snapshot.carrierCode)
        assertEquals(ParcelStatus.READY_FOR_PICKUP, snapshot.status)
        assertTrue("BYOK 查单绝不自动置为已取件", snapshot.status != ParcelStatus.PICKED_UP)
        assertEquals("1-2-304", snapshot.pickupCode)
        assertEquals(
            "快件已到达【东华理工广兰校区菜鸟驿站】，请凭取件码 1-2-304 取件",
            snapshot.lastTrackSummary
        )
        assertEquals(2, snapshot.lastTracks.size)

        // 优先级：只应请求一次快递鸟接口，不应再触碰免 Key 公开源。
        assertEquals(1, fake.requests.size)
        val request = fake.requests.single()
        assertEquals("POST", request.method)
        assertEquals(ParcelTrackingClient.KDNIAO_ENDPOINT, request.url.toString())
        val form = fake.bodies.single()
        assertTrue(form, form.contains("RequestType=1002"))
        assertTrue(form, form.contains("DataType=2"))
        assertTrue(form, form.contains("EBusinessID=123456"))
        assertTrue(form, form.contains("RequestData=%7B%22LogisticCode%22%3A%22YT1234567890123%22"))
        assertTrue(form, form.contains("ShipperCode"))
        assertTrue(form, form.contains("DataSign="))
        assertFalse(form, form.contains("appKey"))
    }

    @Test
    fun `kdniao signed state stays in transit and never becomes picked up`() {
        val fake = FakeHttp { request ->
            if (request.url.toString() == ParcelTrackingClient.KDNIAO_ENDPOINT) {
                Reply(
                    200,
                    """
                    {"Success":true,"State":"3","Traces":[
                      {"AcceptTime":"2026-12-23 14:20:00","AcceptStation":"快件已签收，签收人：门卫代签"}
                    ]}
                    """.trimIndent()
                )
            } else {
                null
            }
        }
        val config = ParcelApiConfig(
            mode = ParcelApiMode.KDNIAO,
            kdniaoBusinessId = "123456",
            kdniaoAppKey = "test-app-key"
        )
        val snapshot = clientOf(fake, config).query("YT1234567890123", "YTO", "1234")
        assertNotNull(snapshot)
        assertEquals(ParcelStatus.IN_TRANSIT, snapshot!!.status)
        assertTrue(snapshot.status != ParcelStatus.PICKED_UP)
    }

    @Test
    fun `aliyun appcode sends authorization header and parses result list`() {
        val fake = FakeHttp { request ->
            if (request.url.host == "wuliu.market.alicloudapi.com" &&
                request.url.encodedPath == "/kdi" &&
                request.url.queryParameter("no") == "YT1234567890123"
            ) {
                Reply(
                    200,
                    """
                    {"msg":"成功","result":{"list":[
                      {"time":"2026-12-23 14:20","status":"快件已到达【南区菜鸟驿站】，凭取件码 3-4-567 取件"},
                      {"time":"2026-12-22 08:00","status":"运输中"}
                    ]}}
                    """.trimIndent()
                )
            } else {
                null
            }
        }
        val config = ParcelApiConfig(
            mode = ParcelApiMode.ALIYUN_APPCODE,
            aliyunAppCode = "ali-app-code"
        )
        val snapshot = clientOf(fake, config).query("YT1234567890123", "YTO", "1234")
        assertNotNull(snapshot)
        snapshot!!
        assertEquals("aliyun-appcode", snapshot.sourceName)
        assertEquals(ParcelStatus.READY_FOR_PICKUP, snapshot.status)
        assertEquals("3-4-567", snapshot.pickupCode)
        assertEquals(2, snapshot.lastTracks.size)
        val request = fake.requests.single()
        assertEquals("GET", request.method)
        assertEquals("APPCODE ali-app-code", request.header("Authorization"))
    }

    @Test
    fun `aliyun parses data ftime and context fallback shape`() {
        val fake = FakeHttp { request ->
            if (request.url.host == "wuliu.market.alicloudapi.com") {
                Reply(
                    200,
                    """
                    {"data":[
                      {"ftime":"2026-12-23 14:20:00","context":"快件已到达【北门丰巢快递柜】，请凭取件码 87654321 取件"}
                    ]}
                    """.trimIndent()
                )
            } else {
                null
            }
        }
        val config = ParcelApiConfig(
            mode = ParcelApiMode.ALIYUN_APPCODE,
            aliyunAppCode = "ali-app-code"
        )
        val snapshot = clientOf(fake, config).query("YT1234567890123", "YTO", "1234")
        assertNotNull(snapshot)
        snapshot!!
        assertEquals("87654321", snapshot.pickupCode)
        assertEquals(ParcelStatus.READY_FOR_PICKUP, snapshot.status)
        assertEquals("2026-12-23 14:20:00 快件已到达【北门丰巢快递柜】，请凭取件码 87654321 取件", snapshot.lastTracks.first())
    }

    @Test
    fun `none mode does not crash and falls back to keyless public source`() {
        val fake = FakeHttp { request ->
            if (request.url.host == "free.test") {
                Reply(
                    200,
                    """
                    {"status":"200","data":[{"ftime":"2026-12-23 10:00:00","context":"快件已从【南昌转运中心】发出"}]}
                    """.trimIndent()
                )
            } else {
                null
            }
        }
        val client = ParcelTrackingClient(
            client = fake.client,
            rules = rules,
            sources = listOf(
                TrackingSource("free", "https://free.test/query?no={no}&com={com}")
            ),
            apiConfigProvider = { ParcelApiConfig(mode = ParcelApiMode.NONE) },
            now = { 5_000L }
        )
        val snapshot = client.query("YT1234567890123", "YTO", "1234")
        assertNotNull(snapshot)
        assertEquals("free", snapshot!!.sourceName)
        assertEquals("https://free.test/query?no=YT1234567890123&com=yuantong", fake.requests.single().url.toString())
    }

    @Test
    fun `kdniao honeypot traces are rejected and fallback is used`() {
        val fallback = TrackingSource("fallback", "https://fallback.test/q?no={no}")
        val fake = FakeHttp { request ->
            when {
                request.url.toString() == ParcelTrackingClient.KDNIAO_ENDPOINT -> Reply(
                    200,
                    """
                    {"Success":true,"State":"1","Traces":[
                      {"AcceptTime":"2026-12-23 14:20:00","AcceptStation":"快件已由【测试营业点】揽收，揽收员：小周 000-0000-0001"}
                    ]}
                    """.trimIndent()
                )
                request.url.host == "fallback.test" -> Reply(
                    200,
                    """
                    {"status":"200","data":[{"ftime":"2026-12-23 09:00:00","context":"快件已从【南昌转运中心】发出"}]}
                    """.trimIndent()
                )
                else -> null
            }
        }
        val client = ParcelTrackingClient(
            client = fake.client,
            rules = rules,
            sources = listOf(fallback),
            apiConfigProvider = {
                ParcelApiConfig(
                    mode = ParcelApiMode.KDNIAO,
                    kdniaoBusinessId = "123456",
                    kdniaoAppKey = "test-app-key"
                )
            },
            now = { 5_000L }
        )
        val snapshot = client.query("YT1234567890123", "YTO", "1234")
        assertNotNull(snapshot)
        assertEquals("fallback", snapshot!!.sourceName)
        assertEquals(2, fake.requests.size)
    }

    @Test
    fun `incomplete kdniao configuration is ignored`() {
        val fake = FakeHttp { request ->
            if (request.url.host == "free.test") {
                Reply(
                    200,
                    """
                    {"status":"200","data":[{"ftime":"2026-12-23 10:00:00","context":"快件已从【南昌转运中心】发出"}]}
                    """.trimIndent()
                )
            } else {
                null
            }
        }
        val client = ParcelTrackingClient(
            client = fake.client,
            rules = rules,
            sources = listOf(TrackingSource("free", "https://free.test/query?no={no}")),
            apiConfigProvider = {
                ParcelApiConfig(mode = ParcelApiMode.KDNIAO, kdniaoBusinessId = "123")
            },
            now = { 5_000L }
        )
        val snapshot = client.query("YT1234567890123", "YTO", "1234")
        assertNotNull(snapshot)
        assertEquals("free", snapshot!!.sourceName)
        assertNull(fake.requests.firstOrNull { it.url.host == "api.kdniao.com" })
        assertEquals(1, fake.requests.size)
    }

    @Test
    fun `kdniao request data carries shipper code and decodes`() {
        val fake = FakeHttp { Reply(200, """{"Success":false,"Reason":"empty"}""") }
        val config = ParcelApiConfig(
            mode = ParcelApiMode.KDNIAO,
            kdniaoBusinessId = "123456",
            kdniaoAppKey = "test-app-key"
        )
        val client = ParcelTrackingClient(
            client = fake.client,
            rules = rules,
            sources = emptyList(),
            apiConfigProvider = { config },
            now = { 5_000L }
        )
        assertNull(client.query("YT1234567890123", "YTO", "1234"))
        val form = fake.bodies.single()
        val requestData = form.split("&")
            .first { it.startsWith("RequestData=") }
            .substringAfter("RequestData=")
            .let { URLDecoder.decode(it, "UTF-8") }
        assertEquals(
            """{"LogisticCode":"YT1234567890123","ShipperCode":"YTO"}""",
            requestData
        )
    }
}
