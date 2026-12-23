package com.ecut.campuspocket.data.ai

/**
 * 可选 AI 服务预设（全部为 OpenAI 兼容接口）。
 *
 * 所有请求都由用户自己的 API Key 直连对应厂商；App 不内置任何公共 Key，
 * 也不会把识别内容发往用户所选厂商以外的第三方。
 */
enum class AiProviderPreset(
    val displayName: String,
    val tag: String,
    val baseUrl: String,
    val textModel: String,
    val visionModel: String,
    val note: String,
    val applyUrl: String
) {
    /** 智谱 BigModel：免费开放、国内直连（推荐）。 */
    ZHIPU(
        displayName = "智谱 BigModel",
        tag = "推荐 · 免费",
        baseUrl = "https://open.bigmodel.cn/api/paas/v4",
        textModel = "glm-4.7-flash",
        visionModel = "glm-4.6v-flash",
        note = "免费开放、国内直连；GLM-4.7-Flash 文本解析 + GLM-4.6V-Flash 截图识图",
        applyUrl = "https://open.bigmodel.cn/"
    ),

    /** 阿里云百炼 OpenAI 兼容模式。 */
    DASHSCOPE(
        displayName = "阿里云百炼",
        tag = "兼容模式",
        baseUrl = "https://dashscope.aliyuncs.com/compatible-mode/v1",
        textModel = "qwen-plus",
        visionModel = "qwen-vl-plus",
        note = "百炼 OpenAI 兼容模式；额度与计费以阿里云控制台为准",
        applyUrl = "https://bailian.console.aliyun.com/"
    ),

    /** 硅基流动 SiliconFlow。 */
    SILICONFLOW(
        displayName = "硅基流动 SiliconFlow",
        tag = "开源模型",
        baseUrl = "https://api.siliconflow.cn/v1",
        textModel = "Qwen/Qwen2.5-7B-Instruct",
        visionModel = "Qwen/Qwen2.5-VL-72B-Instruct",
        note = "OpenAI 兼容接口，可选开源文本与视觉模型",
        applyUrl = "https://cloud.siliconflow.cn/"
    ),

    /** 任意自定义 OpenAI 兼容服务。 */
    CUSTOM(
        displayName = "自定义 OpenAI 兼容接口",
        tag = "自定义",
        baseUrl = "",
        textModel = "",
        visionModel = "",
        note = "自由填写 Base URL、文本模型与识图模型",
        applyUrl = ""
    );

    val isCustom: Boolean get() = this == CUSTOM

    /** 按当前预设（或自定义 Base URL）拼出 chat/completions 地址。 */
    fun chatCompletionsUrl(overrideBaseUrl: String? = null): String =
        buildChatCompletionsUrl(overrideBaseUrl?.trim()?.ifBlank { null } ?: baseUrl)

    companion object {
        val DEFAULT: AiProviderPreset = ZHIPU

        fun fromName(raw: String?): AiProviderPreset =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: DEFAULT

        /**
         * 规范化并拼接 `/chat/completions`：
         * 去掉首尾空白与末尾斜杠；已经是完整路径时不重复拼接；为空返回空串。
         */
        fun buildChatCompletionsUrl(baseUrl: String): String {
            val cleaned = baseUrl.trim().trimEnd('/')
            if (cleaned.isBlank()) return ""
            return if (cleaned.endsWith("/chat/completions")) cleaned
            else "$cleaned/chat/completions"
        }
    }
}
