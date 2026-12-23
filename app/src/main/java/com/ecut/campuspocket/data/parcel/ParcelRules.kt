package com.ecut.campuspocket.data.parcel

import android.content.Context
import com.google.gson.Gson
import com.google.gson.JsonParseException

/**
 * 快递取件聚合引擎的外置规则模型。
 *
 * 唯一默认数据源是 `assets/parcel_rules.json`（开源社区验证过的真实入口与承运商规则），
 * 运行时可用 [ParcelRulesConfig.resolve] 叠加一份远端静态 JSON 覆盖文本做热更新：
 * 覆盖文本解析失败 / 为空 / 缺少关键小节时自动回退到 assets 原件，绝不因为远端配置损坏
 * 让快递功能整体失效。
 *
 * 所有字段都带 Kotlin 默认值：Gson 会优先调用无参构造器，缺失字段保留默认值而非 null。
 */
data class ParcelRules(
    val schemaVersion: Int = 0,
    val updatedAt: String = "",
    val providers: Map<String, ParcelProviderRule> = emptyMap(),
    val carriers: List<CarrierRule> = emptyList(),
    val smsAndNotificationRules: SmsAndNotificationRules = SmsAndNotificationRules(),
    val defaultStationAliases: StationAliasRules = StationAliasRules()
) {
    /** 按 key 取电商平台入口规则（淘宝/菜鸟、拼多多）。 */
    fun provider(key: String): ParcelProviderRule? = providers[key]

    /** 按内部承运商编码取规则；大小写不敏感。 */
    fun carrier(code: String?): CarrierRule? {
        val normalized = code?.trim()?.uppercase().orEmpty()
        if (normalized.isEmpty()) return null
        return carriers.firstOrNull { it.code.uppercase() == normalized }
    }

    /** 快递100 的承运商编码（拿不到时退回内部编码的小写形式）。 */
    fun kuaidi100Code(carrierCode: String?): String {
        val rule = carrier(carrierCode) ?: return carrierCode?.trim()?.lowercase().orEmpty()
        return rule.kuaidi100Code.ifBlank { rule.code.lowercase() }
    }

    /** 反向找快递100 comCode → 内部编码（供自动识别响应映射）。 */
    fun carrierByKuaidi100Code(comCode: String): CarrierRule? {
        val normalized = comCode.trim().lowercase()
        if (normalized.isEmpty()) return null
        return carriers.firstOrNull { it.kuaidi100Code.equals(normalized, ignoreCase = true) }
    }

    /** 规则可用性：至少含一个平台入口与一家承运商。 */
    fun isUsable(): Boolean = providers.isNotEmpty() && carriers.isNotEmpty()
}

/** 电商 / 驿站 App 的 H5 入口与拉起 scheme 规则。 */
data class ParcelProviderRule(
    val key: String = "",
    val displayName: String = "",
    val platform: String = "OTHER",
    val entryUrl: String = "",
    val alternateEntryUrls: List<String> = emptyList(),
    val fallbackSchemes: List<String> = emptyList(),
    /** 禁止「自动跳转」的 scheme；用户手动点击之外一律不拉起，避免被 App 劫持返回首页。 */
    val blockedAutoSchemes: List<String> = emptyList(),
    /**
     * 可选 CSS 注入：默认空串，不隐藏任何页面内容。
     * 仅保留外置字段供未来通过精准选择器热更新；禁止使用 `[class*="download"]` / `header`
     * 这类宽泛通配符，避免把淘宝弹窗正文隐藏成空壳白条。
     */
    val injectCss: String = ""
) {
    /** 该 scheme 是否被禁止自动拉起（按 scheme 前缀判断）。 */
    fun isAutoBlocked(schemeUrl: String): Boolean {
        val scheme = schemeUrl.substringBefore(':', "").trim().lowercase()
        if (scheme.isEmpty()) return true
        return blockedAutoSchemes.any { it.trim().lowercase() == scheme }
    }
}

/** 承运商前缀 / 单号校验 / 查单编码规则。 */
data class CarrierRule(
    val code: String = "",
    val name: String = "",
    val kuaidi100Code: String = "",
    val prefixes: List<String> = emptyList(),
    /** 带前缀单号的完整正则（如 `^SF\d{10,15}$`）。 */
    val patterns: List<String> = emptyList(),
    /** 纯数字单号的候选正则（用于中通 / 申通 / 韵达 / 邮政等）。 */
    val numericPatterns: List<String> = emptyList(),
    /** 短信 / 通知里的承运商名称关键词（按规则顺序匹配）。 */
    val nameHints: List<String> = emptyList(),
    /** 查单是否强制需要收件手机后 4 位（顺丰）。 */
    val requiresPhoneTail4: Boolean = false,
    /** 公开查单接口是否支持 / 建议携带手机后 4 位（顺丰、中通等）。 */
    val supportsPhoneTail4: Boolean = false
)

/** 短信 / 通知解析规则：闸门词、拒收词、取件码锚点、驿站正则、平台与模板提示。 */
data class SmsAndNotificationRules(
    val gateKeywords: List<String> = emptyList(),
    val pickupSignalKeywords: List<String> = emptyList(),
    val rejectKeywords: List<String> = emptyList(),
    val pickupCodeAnchors: List<String> = emptyList(),
    val phoneTailPatterns: List<String> = emptyList(),
    val stationPatterns: List<String> = emptyList(),
    val platformHints: List<PlatformHint> = emptyList(),
    val templates: List<NotificationTemplate> = emptyList()
)

/** 关键词 → 电商平台。 */
data class PlatformHint(
    val platform: String = "OTHER",
    val keywords: List<String> = emptyList()
)

/** 常见短信 / 通知模板（用于补全平台与承运商提示）。 */
data class NotificationTemplate(
    val id: String = "",
    val summary: String = "",
    val platform: String = "OTHER",
    val carrierCode: String = "",
    /** 关键词全部命中才视为该模板（AND 语义）。 */
    val keywords: List<String> = emptyList()
)

/** 驿站名归一化规则。 */
data class StationAliasRules(
    /** 去掉省 / 市 / 区前缀的锚定正则。 */
    val stripPrefixPatterns: List<String> = emptyList(),
    /** 去掉学校名 / 尾部门店字样等噪声的正则。 */
    val stripNoisePatterns: List<String> = emptyList(),
    val brandAliases: List<StationKeywordAlias> = emptyList(),
    val locationAliases: List<StationKeywordAlias> = emptyList(),
    val canonicalAliases: List<StationTextReplacement> = emptyList()
)

data class StationKeywordAlias(
    val canonical: String = "",
    val keywords: List<String> = emptyList()
)

data class StationTextReplacement(
    val from: String = "",
    val to: String = ""
)

/**
 * 规则加载 / 解析器。
 *
 * 优先级：远端静态 JSON 覆盖（[overrideJson]） > 本地 assets `parcel_rules.json`。
 * 任何一层损坏都静默降级到下一层；都不可用时返回空规则（[ParcelRules.isUsable] 为 false），
 * 解析器与查单客户端会自然退化为「不拦截、不误报」的安全行为。
 */
object ParcelRulesConfig {

    const val ASSET_NAME = "parcel_rules.json"

    private val gson = Gson()

    /** 严格解析一段规则 JSON；语法错误或结构损坏抛出 [IllegalArgumentException]。 */
    fun parse(json: String): ParcelRules {
        if (json.isBlank()) throw IllegalArgumentException("parcel rules json is blank")
        val parsed = try {
            gson.fromJson(json, ParcelRules::class.java)
        } catch (e: JsonParseException) {
            throw IllegalArgumentException("parcel rules json is malformed", e)
        } ?: throw IllegalArgumentException("parcel rules json is empty")
        if (!parsed.isUsable()) throw IllegalArgumentException("parcel rules json misses providers/carriers")
        return parsed
    }

    /** 纯函数：按「覆盖文本 → assets 文本 → 空规则」的优先级解析，便于 JVM 单测。 */
    fun resolve(assetJson: String?, overrideJson: String?): ParcelRules {
        val override = overrideJson?.takeIf { it.isNotBlank() }?.let {
            runCatching { parse(it) }.getOrNull()
        }
        if (override != null) return override
        val asset = assetJson?.takeIf { it.isNotBlank() }?.let {
            runCatching { parse(it) }.getOrNull()
        }
        return asset ?: ParcelRules()
    }

    /**
     * 运行时加载：读取 assets 兜底文件，并尝试应用用户/远端下发的覆盖文本。
     * 调用方应在 IO 线程调用（assets 读取很小，通常可忽略）。
     */
    fun load(context: Context, overrideJson: String? = null): ParcelRules {
        val assetJson = runCatching {
            context.applicationContext.assets.open(ASSET_NAME)
                .bufferedReader(Charsets.UTF_8)
                .use { it.readText() }
        }.getOrNull()
        return resolve(assetJson, overrideJson)
    }
}
