package com.ecut.campuspocket.data.ai

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.ecut.campuspocket.data.SemesterConfig
import com.ecut.campuspocket.data.schedule.ParsedItemKind
import com.ecut.campuspocket.data.schedule.ParsedScheduleDraft
import com.ecut.campuspocket.data.schedule.ScheduleExamFusion
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import java.util.Base64
import kotlin.math.ceil

/**
 * 可选 BYOK（Bring Your Own Key）AI 识别客户端：只走用户所选厂商的 OpenAI 兼容接口。
 *
 * - 复用不带学校 Cookie 的 OkHttpClient，短超时，纯本地发起；
 * - 未配置 Key / 网络超时 / 限流 / 返回格式异常时一律返回 [Result.failure]，
 *   由调用方静默或轻提示回退到原有本地规则 / 离线 OCR；
 * - 绝不内置公共 Key，也绝不把内容发往用户所选厂商以外的第三方。
 */
class AiScheduleParserClient(
    private val client: OkHttpClient,
    private val configSource: () -> AiCallConfig?
) {

    /**
     * 把任意格式的调课/加课/考试通知文本交给文本模型解析。
     * 返回的草稿仍需用户在审核弹窗中核对后才会落库。
     */
    suspend fun parseText(
        rawText: String,
        currentSemesterStartDate: String,
        currentWeek: Int
    ): Result<List<ParsedScheduleDraft>> = withContext(Dispatchers.IO) {
        val text = rawText.trim()
        if (text.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("识别文本为空"))
        }
        val config = configSource()
            ?: return@withContext Result.failure(IllegalStateException("未配置 AI 服务"))
        if (config.textModel.isBlank()) {
            return@withContext Result.failure(IllegalStateException("未配置文本模型"))
        }
        val messages = JsonArray().apply {
            add(roleMessage("system", systemPrompt(currentSemesterStartDate, currentWeek, image = false)))
            add(roleMessage("user", text))
        }
        chat(config, config.textModel, messages).mapCatching { content ->
            draftsFromContent(content, currentSemesterStartDate, currentWeek, text.take(180))
                .ifEmpty { error("AI 未识别到课程或考试") }
        }
    }

    /**
     * 把用户选中的课表/考试截图压缩（长边 <= 1440px、JPEG 82%）后以 data URL
     * 发给识图模型；失败时由调用方回退离线 OCR + 本地规则。
     */
    suspend fun parseImage(
        jpegBytes: ByteArray,
        hintText: String?,
        currentSemesterStartDate: String,
        currentWeek: Int
    ): Result<List<ParsedScheduleDraft>> = withContext(Dispatchers.IO) {
        if (jpegBytes.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("图片为空"))
        }
        val config = configSource()
            ?: return@withContext Result.failure(IllegalStateException("未配置 AI 服务"))
        if (config.visionModel.isBlank()) {
            return@withContext Result.failure(IllegalStateException("未配置识图模型"))
        }
        val compressed = runCatching { compressJpeg(jpegBytes) }.getOrDefault(jpegBytes)
        val dataUrl = buildImageDataUrl(compressed)
        val instruction = buildString {
            append("请识别图片中的课程表、调课/加课通知或考试安排，按系统要求输出 JSON。")
            if (!hintText.isNullOrBlank()) {
                append(" 补充说明：").append(hintText.trim())
            }
        }
        val messages = JsonArray().apply {
            add(roleMessage("system", systemPrompt(currentSemesterStartDate, currentWeek, image = true)))
            add(imageMessage(instruction, dataUrl))
        }
        chat(config, config.visionModel, messages).mapCatching { content ->
            draftsFromContent(
                content,
                currentSemesterStartDate,
                currentWeek,
                hintText.orEmpty().take(180)
            ).ifEmpty { error("AI 未识别到课程或考试") }
        }
    }

    /** 极简探活：用当前文本模型发一条最小请求，验证 Key、Base URL 与模型名是否可用。 */
    suspend fun testConnection(): Result<String> = withContext(Dispatchers.IO) {
        val config = configSource()
            ?: return@withContext Result.failure(IllegalStateException("请先填写并保存 API Key"))
        val model = config.textModel.ifBlank { config.visionModel }
        if (model.isBlank()) {
            return@withContext Result.failure(IllegalStateException("请先填写文本模型"))
        }
        val body = JsonObject().apply {
            addProperty("model", model)
            addProperty("max_tokens", 8)
            addProperty("temperature", 0)
            add(
                "messages",
                JsonArray().apply { add(roleMessage("user", "ping")) }
            )
        }
        postChat(config, body).mapCatching { "连接成功：$model" }
    }

    private fun chat(
        config: AiCallConfig,
        model: String,
        messages: JsonArray
    ): Result<String> {
        val body = JsonObject().apply {
            addProperty("model", model)
            addProperty("temperature", 0.1)
            add("messages", messages)
            add("response_format", JsonObject().apply { addProperty("type", "json_object") })
        }
        return postChat(config, body).mapCatching { raw ->
            extractContent(raw) ?: error("AI 返回格式异常")
        }
    }

    private fun postChat(config: AiCallConfig, body: JsonObject): Result<String> {
        val url = config.chatCompletionsUrl
        if (url.isBlank()) return Result.failure(IllegalStateException("未配置 Base URL"))
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer ${config.apiKey}")
            .header("Content-Type", "application/json")
            .header("Accept", "application/json")
            .post(body.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()
        return try {
            client.newCall(request).execute().use { response ->
                val text = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    Result.failure(IllegalStateException(errorMessage(response.code, text)))
                } else {
                    Result.success(text)
                }
            }
        } catch (error: Exception) {
            Result.failure(IllegalStateException("AI 请求失败：${error.message ?: "网络异常"}", error))
        }
    }

    private fun systemPrompt(startDate: String, currentWeek: Int, image: Boolean): String = buildString {
        append("你是课程表与考试安排结构化助手。只输出一个 JSON 对象，不要输出解释、Markdown 或代码块。\n")
        append("JSON 结构：{\"items\":[{\"kind\":\"course|exam\",\"title\":\"\",\"campus\":\"\",")
        append("\"room\":\"\",\"teacher\":\"\",\"dayOfWeek\":0,\"startPeriod\":1,\"endPeriod\":2,")
        append("\"weeks\":\"1-16周\",\"examDate\":\"yyyy-MM-dd\",\"startClock\":\"HH:mm\",")
        append("\"endClock\":\"HH:mm\",\"examType\":\"\",\"seatNo\":\"\",\"note\":\"\"}]}\n")
        append("规则：\n")
        append("1. kind：补课、加课、调课、常规课程用 course；考试、补考、缓考、随堂测验用 exam。\n")
        append("2. dayOfWeek：0=周一，1=周二，2=周三，3=周四，4=周五，5=周六，6=周日。\n")
        append("3. startPeriod / endPeriod 是 1-12 的整数节次；weeks 写周次字符串，如 1-16周、第3周、1-16周(单)。\n")
        append("4. examDate 用 yyyy-MM-dd；时间用 24 小时制 HH:mm。无法确定就留空，不要编造。\n")
        append("5. 一条通知里有多门课或考试时必须拆成多条放进 items；没有可识别条目返回 {\"items\":[]}。\n")
        append("6. 当前学期第 1 周周一是 $startDate，现在是第 $currentWeek 周；相对日期（今天/明天/下周X）按此换算。\n")
        if (image) {
            append("7. 图片可能是课表或考试安排截图：按视觉行列对齐识别，不要遗漏同一格里的多条信息。\n")
        }
    }

    private fun roleMessage(role: String, content: String): JsonObject = JsonObject().apply {
        addProperty("role", role)
        addProperty("content", content)
    }

    private fun imageMessage(text: String, dataUrl: String): JsonObject {
        val parts = JsonArray().apply {
            add(JsonObject().apply {
                addProperty("type", "text")
                addProperty("text", text)
            })
            add(JsonObject().apply {
                addProperty("type", "image_url")
                add("image_url", JsonObject().apply { addProperty("url", dataUrl) })
            })
        }
        return JsonObject().apply {
            addProperty("role", "user")
            add("content", parts)
        }
    }

    private fun extractContent(raw: String): String? {
        val root = runCatching { JsonParser.parseString(raw) }.getOrNull() ?: return null
        if (!root.isJsonObject) return null
        val choices = root.asJsonObject.get("choices")
            ?.takeIf { it.isJsonArray }?.asJsonArray ?: return null
        if (choices.size() == 0) return null
        val first = choices.get(0).takeIf { it.isJsonObject }?.asJsonObject ?: return null
        val message = first.get("message").takeIf { it?.isJsonObject == true }?.asJsonObject ?: return null
        val content = message.get("content") ?: return null
        return when {
            content.isJsonPrimitive -> content.asString
            content.isJsonArray -> content.asJsonArray.mapNotNull { part ->
                val obj = part.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
                obj.get("text")?.takeIf { it.isJsonPrimitive }?.asString
                    ?: obj.get("content")?.takeIf { it.isJsonPrimitive }?.asString
            }.joinToString("")
            else -> null
        }
    }

    private fun errorMessage(code: Int, body: String): String {
        val detail = runCatching {
            val root = JsonParser.parseString(body).asJsonObject
            val error = root.get("error")
            when {
                error != null && error.isJsonObject ->
                    error.asJsonObject.get("message")?.asString.orEmpty()
                error != null && error.isJsonPrimitive -> error.asString
                else -> root.get("message")?.asString.orEmpty()
            }
        }.getOrDefault("")
        val prefix = when (code) {
            401, 403 -> "API Key 无效或没有权限"
            404 -> "接口地址或模型名不正确"
            429 -> "请求过于频繁（限流）"
            in 500..599 -> "AI 服务暂时不可用"
            else -> "AI 服务返回 HTTP $code"
        }
        return if (detail.isBlank()) prefix else "$prefix：${detail.take(160)}"
    }

    private fun compressJpeg(raw: ByteArray): ByteArray {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(raw, 0, raw.size, bounds)
        val longest = maxOf(bounds.outWidth, bounds.outHeight)
        if (longest <= 0) return raw
        var sample = 1
        while (ceil(longest.toDouble() / sample) > MAX_IMAGE_DIMENSION) sample *= 2
        val bitmap = BitmapFactory.decodeByteArray(
            raw, 0, raw.size,
            BitmapFactory.Options().apply { inSampleSize = sample }
        ) ?: return raw
        val currentLongest = maxOf(bitmap.width, bitmap.height)
        val scaled = if (currentLongest > MAX_IMAGE_DIMENSION) {
            val ratio = MAX_IMAGE_DIMENSION.toFloat() / currentLongest
            Bitmap.createScaledBitmap(
                bitmap,
                (bitmap.width * ratio).toInt().coerceAtLeast(1),
                (bitmap.height * ratio).toInt().coerceAtLeast(1),
                true
            )
        } else {
            bitmap
        }
        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, IMAGE_QUALITY, out)
        if (scaled !== bitmap) scaled.recycle()
        bitmap.recycle()
        val result = out.toByteArray()
        return result.takeIf { it.isNotEmpty() } ?: raw
    }

    companion object {
        private const val MAX_IMAGE_DIMENSION = 1440
        private const val IMAGE_QUALITY = 82
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        /** 把已压缩的 JPEG 字节转成 OpenAI 兼容识图接口需要的 base64 data URL。 */
        internal fun buildImageDataUrl(jpegBytes: ByteArray): String =
            "data:image/jpeg;base64," + Base64.getEncoder().encodeToString(jpegBytes)

        /** 容错剥离 Markdown 代码块 / 前后解释文字，只保留 JSON 主体。 */
        internal fun stripCodeFence(raw: String): String {
            var text = raw.trim()
            if (text.startsWith("```")) {
                val firstNewline = text.indexOf('\n')
                if (firstNewline >= 0) text = text.substring(firstNewline + 1)
                text = text.trimEnd()
                if (text.endsWith("```")) text = text.removeSuffix("```").trimEnd()
            }
            text = text.trim()
            if (text.startsWith("{") || text.startsWith("[")) return text
            val startObj = text.indexOf('{')
            val startArr = text.indexOf('[')
            val start = listOf(startObj, startArr).filter { it >= 0 }.minOrNull() ?: return text
            val end = maxOf(text.lastIndexOf('}'), text.lastIndexOf(']'))
            return if (end > start) text.substring(start, end + 1) else text
        }

        /**
         * 把模型返回的 JSON 内容映射为现有草稿结构：
         * 越界周次 / 节次 / 星期会被安全收敛，非法日期或时间置空并尽量由周次反推，
         * 非法 JSON 会抛出异常由上层 [Result] 捕获并回退本地规则。
         */
        internal fun draftsFromContent(
            content: String,
            currentSemesterStartDate: String,
            currentWeek: Int,
            rawSnippet: String
        ): List<ParsedScheduleDraft> {
            val json = stripCodeFence(content)
            val parsed = JsonParser.parseString(json)
            val array = when {
                parsed.isJsonArray -> parsed.asJsonArray
                parsed.isJsonObject -> {
                    val obj = parsed.asJsonObject
                    arrayOrNull(obj, "items")
                        ?: arrayOrNull(obj, "data")
                        ?: arrayOrNull(obj, "results")
                        ?: JsonArray()
                }
                else -> JsonArray()
            }
            val semesterStart = runCatching {
                LocalDate.parse(currentSemesterStartDate.trim())
            }.getOrNull()
            return array.mapNotNull { element ->
                val item = element.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
                toDraft(item, semesterStart, currentWeek, rawSnippet)
            }
        }

        private fun toDraft(
            item: JsonObject,
            semesterStart: LocalDate?,
            currentWeek: Int,
            rawSnippet: String
        ): ParsedScheduleDraft? {
            val title = item.text("title", "courseName", "name", "课程", "科目").take(60)
            if (title.isBlank()) return null
            val kindText = item.text("kind", "type", "类型").lowercase()
            val examDateRaw = item.text("examDate", "exam_date", "date", "考试日期")
            val examTimeRaw = item.text("examTime", "exam_time", "考试时间")
            val kind = when {
                kindText.contains("exam") || kindText.contains("考") -> ParsedItemKind.EXAM
                kindText.contains("course") || kindText.contains("课") -> ParsedItemKind.COURSE
                examDateRaw.isNotBlank() -> ParsedItemKind.EXAM
                else -> ParsedItemKind.COURSE
            }

            val givenDate = parseDate(examDateRaw.ifBlank { extractDate(examTimeRaw) })
            val givenWeeks = ScheduleExamFusion.parseWeeksSpec(item.weeksText())
                .filter { it in 1..SemesterConfig.totalWeeks }
                .toSet()
            val weekFromDate = if (givenDate != null && semesterStart != null) {
                weekFor(givenDate, semesterStart)
            } else {
                null
            }
            val finalWeeks = when {
                givenWeeks.isNotEmpty() -> givenWeeks
                weekFromDate != null -> setOf(weekFromDate)
                else -> setOf(currentWeek.coerceIn(1, SemesterConfig.totalWeeks))
            }

            val dayRaw = item.int("dayOfWeek", "day_of_week", "weekday")
            val dayFromDate = givenDate?.dayOfWeek?.value?.minus(1)
            val finalDay = dayFromDate
                ?: dayRaw?.let { if (it in 0..6) it else if (it == 7) 6 else 0 }
                ?: 0

            val finalDate = givenDate ?: if (semesterStart != null) {
                semesterStart.plusWeeks((finalWeeks.first() - 1).toLong()).plusDays(finalDay.toLong())
            } else {
                null
            }

            val startPeriod = item.int("startPeriod", "start_period", "start")
                ?.coerceIn(1, 12) ?: 1
            val endPeriod = item.int("endPeriod", "end_period", "end")
                ?.coerceIn(startPeriod, 12) ?: (startPeriod + 1).coerceAtMost(12)

            val startClock = sanitizeClock(
                item.text("startClock", "startTime", "start_time")
                    .ifBlank { extractClockRange(examTimeRaw)?.first.orEmpty() }
            )
            val endClock = sanitizeClock(
                item.text("endClock", "endTime", "end_time")
                    .ifBlank { extractClockRange(examTimeRaw)?.second.orEmpty() }
            )

            return ParsedScheduleDraft(
                kind = kind,
                title = title,
                campus = item.text("campus", "校区"),
                room = item.text("room", "location", "classroom", "教室", "地点", "考场"),
                teacher = item.text("teacher", "教师", "老师"),
                dayOfWeek = finalDay,
                startPeriod = startPeriod,
                endPeriod = endPeriod,
                weeksSpec = ScheduleExamFusion.formatWeeksSpec(finalWeeks),
                examDate = finalDate?.toString().orEmpty(),
                startClock = startClock,
                endClock = endClock,
                examType = item.text("examType", "exam_type", "考试类型")
                    .ifBlank { "考试" },
                seatNo = item.text("seatNo", "seat_no", "座位号"),
                note = item.text("note", "备注"),
                rawSnippet = rawSnippet.take(180)
            )
        }

        private fun JsonObject.text(vararg keys: String): String {
            for (key in keys) {
                val value = get(key) ?: continue
                if (value.isJsonNull) continue
                if (value.isJsonPrimitive) return value.asString.trim()
            }
            return ""
        }

        private fun JsonObject.int(vararg keys: String): Int? {
            for (key in keys) {
                val value = get(key) ?: continue
                if (value.isJsonNull || !value.isJsonPrimitive) continue
                value.asString.trim().toIntOrNull()?.let { return it }
            }
            return null
        }

        private fun JsonObject.weeksText(): String {
            val value = get("weeks") ?: get("weeksSpec") ?: get("周次") ?: return ""
            if (value.isJsonNull) return ""
            return when {
                value.isJsonPrimitive -> value.asString
                value.isJsonArray -> value.asJsonArray.mapNotNull { part ->
                    part.takeIf { it.isJsonPrimitive }?.asString
                }.joinToString(",")
                else -> ""
            }
        }

        private fun arrayOrNull(obj: JsonObject, key: String): JsonArray? =
            obj.get(key)?.takeIf { it.isJsonArray }?.asJsonArray

        private fun parseDate(raw: String): LocalDate? {
            val text = raw.trim()
            if (text.isBlank()) return null
            runCatching { LocalDate.parse(text) }.getOrNull()?.let { return it }
            val match = Regex("(\\d{4})\\s*[-/.年]\\s*(\\d{1,2})\\s*[-/.月]\\s*(\\d{1,2})").find(text)
                ?: return null
            val year = match.groupValues[1].toIntOrNull() ?: return null
            val month = match.groupValues[2].toIntOrNull() ?: return null
            val day = match.groupValues[3].toIntOrNull() ?: return null
            return runCatching { LocalDate.of(year, month, day) }.getOrNull()
        }

        private fun extractDate(raw: String): String =
            Regex("(\\d{4})\\s*[-/.年]\\s*(\\d{1,2})\\s*[-/.月]\\s*(\\d{1,2})")
                .find(raw)?.value.orEmpty()

        private fun extractClockRange(raw: String): Pair<String, String>? {
            val match = Regex("(\\d{1,2})\\s*[:：]\\s*(\\d{2})\\s*[-~～—至到]\\s*(\\d{1,2})\\s*[:：]\\s*(\\d{2})")
                .find(raw) ?: return null
            val start = sanitizeClock("${match.groupValues[1]}:${match.groupValues[2]}")
            val end = sanitizeClock("${match.groupValues[3]}:${match.groupValues[4]}")
            if (start.isBlank() || end.isBlank()) return null
            return start to end
        }

        private fun sanitizeClock(raw: String): String {
            val match = Regex("(\\d{1,2})\\s*[:：]\\s*(\\d{2})").find(raw) ?: return ""
            val hour = match.groupValues[1].toIntOrNull() ?: return ""
            val minute = match.groupValues[2].toIntOrNull() ?: return ""
            if (hour !in 0..23 || minute !in 0..59) return ""
            return "%02d:%02d".format(hour, minute)
        }

        private fun weekFor(date: LocalDate, semesterStart: LocalDate): Int {
            if (date.isBefore(semesterStart)) return 1
            val days = java.time.temporal.ChronoUnit.DAYS.between(semesterStart, date)
            return ((days / 7).toInt() + 1).coerceIn(1, SemesterConfig.totalWeeks)
        }
    }
}
