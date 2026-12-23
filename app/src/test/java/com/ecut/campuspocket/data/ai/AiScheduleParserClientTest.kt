package com.ecut.campuspocket.data.ai

import com.ecut.campuspocket.data.schedule.ParsedItemKind
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class AiScheduleParserClientTest {

    private fun zhipuConfig() = AiCallConfig(
        preset = AiProviderPreset.ZHIPU,
        baseUrl = AiProviderPreset.ZHIPU.baseUrl,
        apiKey = "unit-test-key-only",
        textModel = AiProviderPreset.ZHIPU.textModel,
        visionModel = AiProviderPreset.ZHIPU.visionModel
    )

    private fun clientWith(
        content: String,
        config: AiCallConfig = zhipuConfig(),
        onRequest: (Request) -> Unit = {}
    ): AiScheduleParserClient {
        val http = OkHttpClient.Builder()
            .addInterceptor { chain ->
                onRequest(chain.request())
                val envelope = JsonObject().apply {
                    add(
                        "choices",
                        JsonArray().apply {
                            add(
                                JsonObject().apply {
                                    add(
                                        "message",
                                        JsonObject().apply { addProperty("content", content) }
                                    )
                                }
                            )
                        }
                    )
                }
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(envelope.toString().toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()
        return AiScheduleParserClient(http) { config }
    }

    @Test
    fun `built in presets and custom base url build chat completions endpoints`() {
        assertEquals("https://open.bigmodel.cn/api/paas/v4", AiProviderPreset.ZHIPU.baseUrl)
        assertEquals("glm-4.7-flash", AiProviderPreset.ZHIPU.textModel)
        assertEquals("glm-4.6v-flash", AiProviderPreset.ZHIPU.visionModel)
        assertEquals(
            "https://open.bigmodel.cn/api/paas/v4/chat/completions",
            AiProviderPreset.ZHIPU.chatCompletionsUrl()
        )
        assertEquals(
            "https://dashscope.aliyuncs.com/compatible-mode/v1/chat/completions",
            AiProviderPreset.DASHSCOPE.chatCompletionsUrl()
        )
        assertEquals(
            "https://api.siliconflow.cn/v1/chat/completions",
            AiProviderPreset.SILICONFLOW.chatCompletionsUrl()
        )
        assertEquals(
            "https://my-llm.example/v1/chat/completions",
            AiProviderPreset.CUSTOM.chatCompletionsUrl(" https://my-llm.example/v1/ ")
        )
        assertEquals(
            "https://my-llm.example/v1/chat/completions",
            AiProviderPreset.buildChatCompletionsUrl("https://my-llm.example/v1/chat/completions")
        )
    }

    @Test
    fun `parseText posts bearer request to zhipu and tolerates fenced json`() = runBlocking {
        var requestUrl = ""
        var authHeader = ""
        var requestBody = ""
        val fenced = "```json\n" +
            """{"items":[{"kind":"course","title":"高等数学","room":"3-201","teacher":"张老师","dayOfWeek":0,"startPeriod":1,"endPeriod":2,"weeks":"1-16周"}]}""" +
            "\n```"
        val client = clientWith(fenced) { request ->
            requestUrl = request.url.toString()
            authHeader = request.header("Authorization").orEmpty()
            val buffer = Buffer()
            request.body?.writeTo(buffer)
            requestBody = buffer.readUtf8()
        }

        val result = client.parseText("明天加一节高数课", "2026-09-07", 4)

        assertTrue(result.isSuccess)
        val drafts = result.getOrThrow()
        assertEquals(1, drafts.size)
        assertEquals("高等数学", drafts.first().title)
        assertEquals("3-201", drafts.first().room)
        assertEquals("张老师", drafts.first().teacher)
        assertEquals("1-16周", drafts.first().weeksSpec)
        assertEquals("https://open.bigmodel.cn/api/paas/v4/chat/completions", requestUrl)
        assertEquals("Bearer unit-test-key-only", authHeader)
        assertTrue(requestBody.contains("\"model\":\"glm-4.7-flash\""))
        assertTrue(requestBody.contains("明天加一节高数课"))
        assertTrue(requestBody.contains("response_format"))
    }

    @Test
    fun `parseText uses custom base url and model as configured`() = runBlocking {
        var requestUrl = ""
        var requestBody = ""
        val custom = AiCallConfig(
            preset = AiProviderPreset.CUSTOM,
            baseUrl = "https://my-llm.example/v1/",
            apiKey = "custom-unit-test-key",
            textModel = "my-text-model",
            visionModel = "my-vision-model"
        )
        val content = """{"items":[{"kind":"course","title":"测试课程","weeks":"第3周"}]}"""
        val client = clientWith(content, custom) { request ->
            requestUrl = request.url.toString()
            val buffer = Buffer()
            request.body?.writeTo(buffer)
            requestBody = buffer.readUtf8()
        }

        val result = client.parseText("测试文本", "2026-09-07", 3)

        assertTrue(result.isSuccess)
        assertEquals("https://my-llm.example/v1/chat/completions", requestUrl)
        assertTrue(requestBody.contains("\"model\":\"my-text-model\""))
        assertEquals("第3周", result.getOrThrow().first().weeksSpec)
    }

    @Test
    fun `mixed course and exam output is mapped and out of range values are clamped`() {
        val content = "```json\n" + """{"items":[""" +
            """{"kind":"course","title":"高等数学","room":"3-201","teacher":"张老师","dayOfWeek":9,"startPeriod":99,"endPeriod":0,"weeks":"1-30周","note":"补课"},""" +
            """{"kind":"exam","title":"线性代数","examDate":"2026-12-15","startClock":"14:00","endClock":"16:00","room":"阶13","examType":"期末考试","seatNo":"A12"}""" +
            """]}""" + "\n```"

        val drafts = AiScheduleParserClient.draftsFromContent(content, "2026-09-07", 4, "raw")

        assertEquals(2, drafts.size)
        val course = drafts[0]
        assertEquals(ParsedItemKind.COURSE, course.kind)
        assertEquals("高等数学", course.title)
        assertEquals("3-201", course.room)
        assertEquals("张老师", course.teacher)
        assertEquals("补课", course.note)
        assertEquals("越界星期安全收敛", 0, course.dayOfWeek)
        assertTrue(course.startPeriod in 1..12)
        assertTrue(course.endPeriod in course.startPeriod..12)
        assertEquals("越界周次收敛到本学期范围", "1-20周", course.weeksSpec)

        val exam = drafts[1]
        assertEquals(ParsedItemKind.EXAM, exam.kind)
        assertEquals("线性代数", exam.title)
        assertEquals("2026-12-15", exam.examDate)
        assertEquals("14:00", exam.startClock)
        assertEquals("16:00", exam.endClock)
        assertEquals("阶13", exam.room)
        assertEquals("期末考试", exam.examType)
        assertEquals("A12", exam.seatNo)
        assertEquals("2026-12-15 是周二", 1, exam.dayOfWeek)
        assertEquals("第15周", exam.weeksSpec)
    }

    @Test
    fun `invalid json throws and empty array is rejected for local fallback`() = runBlocking {
        assertThrows(Exception::class.java) {
            AiScheduleParserClient.draftsFromContent("这不是 JSON", "2026-09-07", 4, "raw")
        }
        val invalid = clientWith("```json\n{broken json\n```").parseText("通知", "2026-09-07", 4)
        assertTrue(invalid.isFailure)
        val empty = clientWith("""{"items":[]}""").parseText("通知", "2026-09-07", 4)
        assertTrue("空数组应视为未识别，交由本地规则回退", empty.isFailure)
    }

    @Test
    fun `missing ai config fails cleanly without touching network`() = runBlocking {
        var calls = 0
        val http = OkHttpClient.Builder()
            .addInterceptor { chain ->
                calls++
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body("".toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()
        val client = AiScheduleParserClient(http) { null }

        val result = client.parseText("通知", "2026-09-07", 4)

        assertTrue(result.isFailure)
        assertEquals(0, calls)
    }

    @Test
    fun `image data url uses jpeg base64 prefix`() {
        val dataUrl = AiScheduleParserClient.buildImageDataUrl(byteArrayOf(1, 2, 3))
        assertTrue(dataUrl.startsWith("data:image/jpeg;base64,"))
        assertEquals("data:image/jpeg;base64,AQID", dataUrl)
    }
}
