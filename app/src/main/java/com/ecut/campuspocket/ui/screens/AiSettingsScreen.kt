package com.ecut.campuspocket.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ecut.campuspocket.AppContainer
import com.ecut.campuspocket.data.ai.AiProviderPreset
import com.ecut.campuspocket.data.parcel.ParcelApiConfig
import com.ecut.campuspocket.data.parcel.ParcelApiMode
import com.ecut.campuspocket.ui.components.AppCard
import com.ecut.campuspocket.ui.components.ChoiceChip
import com.ecut.campuspocket.ui.components.IconBadge
import com.ecut.campuspocket.ui.theme.CourseBlue
import com.ecut.campuspocket.ui.theme.CourseTeal
import com.ecut.campuspocket.ui.theme.ErrorRed
import com.ecut.campuspocket.ui.theme.TealPrimary
import com.ecut.campuspocket.ui.theme.WarningAmber
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 「API 密钥与外部增强」页内的两个分区。路由常量 [Routes.AI_SETTINGS] 保持不变。 */
enum class ApiSettingsSection(val label: String) {
    AI("AI 课表/截图识别"),
    PARCEL_API("快递查单 API")
}

/**
 * 可选 BYOK（自带密钥）外部增强配置页：AI 课表 / 截图识别与快递查单 API 共用同一入口。
 *
 * - AI 区：所有请求由用户自己的 API Key 直连所选厂商；未配置时识别流程继续走本地规则 / OCR；
 * - 快递区：可选配置快递鸟免费版（500 次/日）或阿里云市场 AppCode，未配置时仍可用
 *   百度快递 / 快递 100 免 Key 网页查单。
 * - 两处密钥都只保存在本机（AI Key / 快递 AppKey / AppCode 均用 Android Keystore AES-GCM 加密）。
 */
@Composable
fun AiSettingsScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    initialSection: ApiSettingsSection = ApiSettingsSection.AI
) {
    val store = AppContainer.aiConfigStore
    val parcelApiStore = AppContainer.parcelApiConfigStore
    val scope = rememberCoroutineScope()
    val uriHandler = LocalUriHandler.current
    val initial = remember { store.snapshot() }
    val initialParcel = remember { parcelApiStore.snapshot() }

    var section by remember { mutableStateOf(initialSection) }
    var enabled by remember { mutableStateOf(initial.enabled) }
    var selectedPreset by remember { mutableStateOf(initial.preset) }
    var baseUrl by remember { mutableStateOf(initial.baseUrl) }
    var textModel by remember { mutableStateOf(initial.textModel) }
    var visionModel by remember { mutableStateOf(initial.visionModel) }
    var apiKey by remember { mutableStateOf("") }
    var hasKey by remember { mutableStateOf(store.hasApiKey) }
    var showKey by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }

    // 快递查单 API（可选 BYOK）状态
    var parcelMode by remember { mutableStateOf(initialParcel.mode) }
    var kdniaoBusinessId by remember { mutableStateOf(initialParcel.kdniaoBusinessId) }
    var kdniaoAppKey by remember { mutableStateOf("") }
    var aliyunAppCode by remember { mutableStateOf("") }
    var aliyunUrlTemplate by remember { mutableStateOf(initialParcel.aliyunUrlTemplate) }
    var hasKdniaoKey by remember { mutableStateOf(initialParcel.hasKdniaoAppKey) }
    var hasAliyunCode by remember { mutableStateOf(initialParcel.hasAliyunAppCode) }
    var showKdniaoKey by remember { mutableStateOf(false) }
    var showAliyunCode by remember { mutableStateOf(false) }
    var parcelMessage by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        val loaded = withContext(Dispatchers.IO) {
            store.loadApiKey().orEmpty()
        }
        val loadedKdniao = withContext(Dispatchers.IO) {
            parcelApiStore.loadKdniaoAppKey().orEmpty()
        }
        val loadedAliyun = withContext(Dispatchers.IO) {
            parcelApiStore.loadAliyunAppCode().orEmpty()
        }
        apiKey = loaded
        hasKey = store.hasApiKey
        kdniaoAppKey = loadedKdniao
        aliyunAppCode = loadedAliyun
        hasKdniaoKey = parcelApiStore.hasKdniaoAppKey
        hasAliyunCode = parcelApiStore.hasAliyunAppCode
    }

    fun persistConfig(): Boolean {
        store.enabled = enabled
        store.saveConfig(selectedPreset, baseUrl, textModel, visionModel)
        if (apiKey.isNotBlank()) {
            val saved = runCatching { store.saveApiKey(apiKey) }
            if (saved.isFailure) {
                message = "加密保存失败：${saved.exceptionOrNull()?.message ?: "Keystore 不可用"}"
                return false
            }
        }
        hasKey = store.hasApiKey
        return true
    }

    fun saveAll() {
        if (!persistConfig()) return
        if (!hasKey) {
            message = "设置已保存；还没有填写 API Key，识别会继续使用本地离线规则"
        } else if (!enabled) {
            message = "设置已保存，AI 增强识别当前关闭"
        } else {
            message = "已保存，AI 增强识别已启用"
        }
    }

    fun testConnection() {
        if (busy) return
        if (!persistConfig()) return
        if (!store.hasApiKey) {
            message = "请先填写 API Key 再测试"
            return
        }
        busy = true
        message = "正在测试 ${textModel.ifBlank { "AI" }} 的连通性…"
        val originalEnabled = enabled
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                try {
                    // 测试连通性不应被「启用」开关挡住：临时放开，结束后还原。
                    store.enabled = true
                    AppContainer.aiScheduleParserClient.testConnection()
                } finally {
                    store.enabled = originalEnabled
                }
            }
            busy = false
            result.fold(
                onSuccess = { message = it },
                onFailure = { message = "测试失败：${it.message ?: "请检查 Key、Base URL 与模型名"}" }
            )
        }
    }

    fun clearKey() {
        runCatching { store.clearApiKey() }
        apiKey = ""
        hasKey = false
        showKey = false
        message = "已清除本机加密保存的 API Key"
    }

    fun saveParcelApi() {
        val saved = runCatching {
            parcelApiStore.saveConfig(
                mode = parcelMode,
                kdniaoBusinessId = kdniaoBusinessId,
                kdniaoAppKey = kdniaoAppKey,
                aliyunUrlTemplate = aliyunUrlTemplate,
                aliyunAppCode = aliyunAppCode
            )
        }
        if (saved.isFailure) {
            parcelMessage = "加密保存失败：${saved.exceptionOrNull()?.message ?: "Keystore 不可用"}"
            return
        }
        hasKdniaoKey = parcelApiStore.hasKdniaoAppKey
        hasAliyunCode = parcelApiStore.hasAliyunAppCode
        parcelMessage = when (parcelMode) {
            ParcelApiMode.NONE ->
                "已保存：关闭查单 API，仅使用免 Key 的百度快递 / 快递 100 网页查单"
            ParcelApiMode.KDNIAO -> if (kdniaoBusinessId.isNotBlank() && hasKdniaoKey) {
                "已保存：快递鸟查单已启用，刷新快递时会优先走你的接口"
            } else {
                "已保存模式，但还缺 EBusinessID 或 AppKey；补齐后再保存一次"
            }
            ParcelApiMode.ALIYUN_APPCODE -> if (hasAliyunCode && aliyunUrlTemplate.contains("{no}")) {
                "已保存：阿里云 AppCode 查单已启用，刷新快递时会优先走你的接口"
            } else {
                "已保存模式，但还缺 AppCode，或 URL 模板里没有 {no} 占位符"
            }
        }
    }

    fun clearKdniaoKey() {
        runCatching { parcelApiStore.clearKdniao() }
        kdniaoAppKey = ""
        hasKdniaoKey = false
        showKdniaoKey = false
        parcelMessage = "已清除本机加密保存的快递鸟 AppKey"
    }

    fun clearAliyunCode() {
        runCatching { parcelApiStore.clearAliyun() }
        aliyunAppCode = ""
        hasAliyunCode = false
        showAliyunCode = false
        parcelMessage = "已清除本机加密保存的阿里云 AppCode"
    }

    fun clearAllParcelApi() {
        runCatching { parcelApiStore.clearAll() }
        parcelMode = ParcelApiMode.NONE
        kdniaoBusinessId = ""
        kdniaoAppKey = ""
        aliyunAppCode = ""
        aliyunUrlTemplate = ParcelApiConfig.DEFAULT_ALIYUN_URL_TEMPLATE
        hasKdniaoKey = false
        hasAliyunCode = false
        showKdniaoKey = false
        showAliyunCode = false
        parcelMessage = "已清除本机保存的全部快递查单 API 配置"
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 4.dp, end = 12.dp, top = 8.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clickable(onClick = onBack),
                contentAlignment = Alignment.Center
            ) {
                Text("‹", fontSize = 28.sp, color = MaterialTheme.colorScheme.onSurface)
            }
            Spacer(Modifier.width(4.dp))
            Column {
                Text("API 密钥与外部增强", style = MaterialTheme.typography.titleLarge)
                Text(
                    "AI 识别 · 快递查单 · 个人 Key 仅存本机加密存储",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ApiSettingsSection.entries.forEach { option ->
                ChoiceChip(
                    text = option.label,
                    selected = section == option,
                    onClick = { section = option }
                )
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 10.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            if (section == ApiSettingsSection.AI) {
            item {
                AppCard(containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.06f)) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconBadge(text = "免", color = TealPrimary, size = 38.dp)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    "免费 AI 申请 3 步引导",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    "以智谱开放平台 BigModel 为例，完全个人独享、无共享限流风控",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        GuideStep(
                            index = "1",
                            text = "一键打开 https://open.bigmodel.cn/ 注册登录（手机号即可）"
                        )
                        GuideStep(
                            index = "2",
                            text = "在控制台 API Keys 页面新建密钥并复制（只展示一次）"
                        )
                        GuideStep(
                            index = "3",
                            text = "粘贴到下方「API Key」，即可免费使用 GLM-4.7-Flash 文本解析与 GLM-4.6V-Flash 截图识图"
                        )
                        OutlinedButton(
                            onClick = {
                                runCatching { uriHandler.openUri("https://open.bigmodel.cn/") }
                                    .onFailure { message = "无法打开浏览器，请手动访问 https://open.bigmodel.cn/" }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("打开智谱开放平台")
                        }
                    }
                }
            }

            item {
                AppCard {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconBadge(text = "智", color = CourseBlue, size = 38.dp)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    "AI 增强识别",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    "识别时优先用 AI；网络超时、限流或解析失败自动回退本地规则 / OCR",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = enabled,
                                onCheckedChange = { value ->
                                    enabled = value
                                    store.enabled = value
                                    message = if (value) {
                                        "AI 增强识别已开启（仍需填写 API Key）"
                                    } else {
                                        "AI 增强识别已关闭，将使用本地离线识别"
                                    }
                                }
                            )
                        }

                        Text(
                            "选择服务商（OpenAI 兼容接口）",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        AiProviderPreset.entries.forEach { preset ->
                            PresetOptionRow(
                                preset = preset,
                                selected = selectedPreset == preset,
                                onClick = {
                                    selectedPreset = preset
                                    if (!preset.isCustom) {
                                        baseUrl = preset.baseUrl
                                        textModel = preset.textModel
                                        visionModel = preset.visionModel
                                    }
                                    store.saveConfig(selectedPreset, baseUrl, textModel, visionModel)
                                    message = "已切换预设：${preset.displayName}，记得保存/测试"
                                }
                            )
                        }

                        OutlinedTextField(
                            value = baseUrl,
                            onValueChange = { baseUrl = it.trim() },
                            label = { Text("Base URL（OpenAI 兼容）") },
                            placeholder = { Text("https://open.bigmodel.cn/api/paas/v4") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = textModel,
                            onValueChange = { textModel = it.trim() },
                            label = { Text("文本模型") },
                            placeholder = { Text("glm-4.7-flash") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = visionModel,
                            onValueChange = { visionModel = it.trim() },
                            label = { Text("识图模型") },
                            placeholder = { Text("glm-4.6v-flash") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = apiKey,
                            onValueChange = { apiKey = it.trim() },
                            label = { Text(if (hasKey) "API Key（已加密保存，可替换）" else "API Key") },
                            placeholder = { Text("粘贴你的个人 API Key") },
                            singleLine = true,
                            visualTransformation = if (showKey) {
                                VisualTransformation.None
                            } else {
                                PasswordVisualTransformation()
                            },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            trailingIcon = {
                                TextButton(
                                    onClick = { showKey = !showKey },
                                    contentPadding = PaddingValues(horizontal = 6.dp)
                                ) {
                                    Text(if (showKey) "隐藏" else "显示")
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        )

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { saveAll() },
                                enabled = !busy,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("保存设置")
                            }
                            OutlinedButton(
                                onClick = { testConnection() },
                                enabled = !busy,
                                modifier = Modifier.weight(1f)
                            ) {
                                if (busy) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(15.dp),
                                        strokeWidth = 2.dp
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text("测试中")
                                } else {
                                    Text("测试连通性")
                                }
                            }
                        }
                        if (hasKey) {
                            TextButton(
                                onClick = { clearKey() },
                                enabled = !busy,
                                contentPadding = PaddingValues(horizontal = 4.dp)
                            ) {
                                Text("清除密钥", color = ErrorRed)
                            }
                        }
                        if (message != null) {
                            Text(
                                text = message.orEmpty(),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            }

            item {
                AppCard(containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.05f)) {
                    Row(verticalAlignment = Alignment.Top) {
                        IconBadge(text = "隐", color = WarningAmber, size = 32.dp)
                        Spacer(Modifier.width(10.dp))
                        Text(
                            "API Key 使用 Android Keystore AES-GCM 加密后仅存本机；" +
                                "识别文本/截图只会直连你选择的 AI 厂商，不经过任何中转服务器。" +
                                "App 不内置公共 Key；不配置时可继续使用完全离线的本地规则与 OCR。" +
                                "高敏内容（如含学号、身份证号）请先自行打码。",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            }

            if (section == ApiSettingsSection.PARCEL_API) {
            item {
                AppCard(containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.06f)) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconBadge(text = "递", color = CourseBlue, size = 38.dp)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    "快递查单 API（可选 · BYOK）",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    "不配置也能用百度快递 / 快递 100 网页查单；配置后刷新时优先走你的接口",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        GuideStep(
                            index = "1",
                            text = "打开快递鸟官网 https://www.kdniao.com/ 注册登录并完成实名认证（免费版每日 500 次）"
                        )
                        GuideStep(
                            index = "2",
                            text = "在快递鸟控制台获取 EBusinessID（商户 ID）与 AppKey；或在阿里云市场购买快递查询商品，获取 AppCode"
                        )
                        GuideStep(
                            index = "3",
                            text = "选择下方查单 API 模式，填入对应密钥并保存；之后在快递页点刷新会优先调用你的接口"
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = {
                                    runCatching { uriHandler.openUri("https://www.kdniao.com/") }
                                        .onFailure { parcelMessage = "无法打开浏览器，请手动访问 https://www.kdniao.com/" }
                                },
                                modifier = Modifier.weight(1f)
                            ) { Text("打开快递鸟官网", maxLines = 1) }
                            OutlinedButton(
                                onClick = {
                                    runCatching { uriHandler.openUri("https://market.aliyun.com/") }
                                        .onFailure { parcelMessage = "无法打开浏览器，请手动访问 https://market.aliyun.com/" }
                                },
                                modifier = Modifier.weight(1f)
                            ) { Text("打开阿里云市场", maxLines = 1) }
                        }

                        Text(
                            "查单 API 模式",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ParcelApiMode.entries.forEach { mode ->
                                val label = when (mode) {
                                    ParcelApiMode.NONE -> "关闭"
                                    ParcelApiMode.KDNIAO -> "快递鸟"
                                    ParcelApiMode.ALIYUN_APPCODE -> "阿里云 AppCode"
                                }
                                ChoiceChip(
                                    text = label,
                                    selected = parcelMode == mode,
                                    onClick = { parcelMode = mode }
                                )
                            }
                        }

                        when (parcelMode) {
                            ParcelApiMode.NONE -> Text(
                                "关闭：不发送任何鉴权 / 付费接口。刷新时若无可用 JSON 轨迹，会提示点「网页查单」用百度快递 / 快递 100 真实页面查看并一键回填。",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )

                            ParcelApiMode.KDNIAO -> {
                                OutlinedTextField(
                                    value = kdniaoBusinessId,
                                    onValueChange = { kdniaoBusinessId = it.trim() },
                                    label = { Text("EBusinessID（商户 ID）") },
                                    placeholder = { Text("快递鸟控制台里的商户 ID") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                OutlinedTextField(
                                    value = kdniaoAppKey,
                                    onValueChange = { kdniaoAppKey = it.trim() },
                                    label = {
                                        Text(if (hasKdniaoKey) "AppKey（已加密保存，可替换）" else "AppKey")
                                    },
                                    placeholder = { Text("粘贴快递鸟 AppKey") },
                                    singleLine = true,
                                    visualTransformation = if (showKdniaoKey) {
                                        VisualTransformation.None
                                    } else {
                                        PasswordVisualTransformation()
                                    },
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                                    trailingIcon = {
                                        TextButton(
                                            onClick = { showKdniaoKey = !showKdniaoKey },
                                            contentPadding = PaddingValues(horizontal = 6.dp)
                                        ) { Text(if (showKdniaoKey) "隐藏" else "显示") }
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                if (hasKdniaoKey) {
                                    TextButton(
                                        onClick = { clearKdniaoKey() },
                                        contentPadding = PaddingValues(horizontal = 4.dp)
                                    ) { Text("清除快递鸟 AppKey", color = ErrorRed) }
                                }
                            }

                            ParcelApiMode.ALIYUN_APPCODE -> {
                                OutlinedTextField(
                                    value = aliyunAppCode,
                                    onValueChange = { aliyunAppCode = it.trim() },
                                    label = {
                                        Text(if (hasAliyunCode) "AppCode（已加密保存，可替换）" else "AppCode")
                                    },
                                    placeholder = { Text("粘贴阿里云市场 AppCode") },
                                    singleLine = true,
                                    visualTransformation = if (showAliyunCode) {
                                        VisualTransformation.None
                                    } else {
                                        PasswordVisualTransformation()
                                    },
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                                    trailingIcon = {
                                        TextButton(
                                            onClick = { showAliyunCode = !showAliyunCode },
                                            contentPadding = PaddingValues(horizontal = 6.dp)
                                        ) { Text(if (showAliyunCode) "隐藏" else "显示") }
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                OutlinedTextField(
                                    value = aliyunUrlTemplate,
                                    onValueChange = { aliyunUrlTemplate = it.trim() },
                                    label = { Text("接口 URL 模板（必须含 {no}）") },
                                    placeholder = { Text("https://wuliu.market.alicloudapi.com/kdi?no={no}") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Text(
                                    "默认预置通用查单端点，可按你所购商品文档自由修改；支持 {no}、{phone}、{com}、{carrier} 占位符，请求头会自动带 Authorization: APPCODE <AppCode>。",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                if (hasAliyunCode) {
                                    TextButton(
                                        onClick = { clearAliyunCode() },
                                        contentPadding = PaddingValues(horizontal = 4.dp)
                                    ) { Text("清除阿里云 AppCode", color = ErrorRed) }
                                }
                            }
                        }

                        Button(
                            onClick = { saveParcelApi() },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("保存查单 API") }

                        if (parcelMode != ParcelApiMode.NONE || hasKdniaoKey || hasAliyunCode) {
                            TextButton(
                                onClick = { clearAllParcelApi() },
                                contentPadding = PaddingValues(horizontal = 4.dp)
                            ) { Text("清除全部查单 API 配置", color = ErrorRed) }
                        }

                        if (parcelMessage != null) {
                            Text(
                                text = parcelMessage.orEmpty(),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            }

            item {
                AppCard(containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.05f)) {
                    Row(verticalAlignment = Alignment.Top) {
                        IconBadge(text = "隐", color = WarningAmber, size = 32.dp)
                        Spacer(Modifier.width(10.dp))
                        Text(
                            "快递鸟 AppKey 与阿里云 AppCode 使用 Android Keystore AES-GCM 加密后仅存本机；" +
                                "查单请求只直连你填写的快递鸟 / 阿里云接口，不经过任何中转服务器。" +
                                "App 不内置任何公共 Key；不配置时仍可用百度快递 / 快递 100 免 Key 网页查单。" +
                                "网页提取的轨迹会先经过蜜罐 / 查无结果过滤，且绝不会自动把包裹置为已取件。",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            }
        }
    }
}

@Composable
private fun GuideStep(index: String, text: String) {
    Row(verticalAlignment = Alignment.Top) {
        Box(
            modifier = Modifier
                .size(22.dp)
                .clip(RoundedCornerShape(50))
                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = index,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Bold
            )
        }
        Spacer(Modifier.width(8.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun PresetOptionRow(
    preset: AiProviderPreset,
    selected: Boolean,
    onClick: () -> Unit
) {
    val accent = if (preset == AiProviderPreset.ZHIPU) CourseTeal else CourseBlue
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(
                if (selected) accent.copy(alpha = 0.14f)
                else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = preset.displayName,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = if (selected) accent else MaterialTheme.colorScheme.onSurface
                )
                Spacer(Modifier.width(6.dp))
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(accent.copy(alpha = 0.12f))
                        .padding(horizontal = 6.dp, vertical = 1.dp)
                ) {
                    Text(
                        text = preset.tag,
                        style = MaterialTheme.typography.labelSmall,
                        color = accent
                    )
                }
            }
            Spacer(Modifier.height(2.dp))
            Text(
                text = preset.note,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (selected) {
            Spacer(Modifier.width(8.dp))
            Text(
                text = "当前",
                style = MaterialTheme.typography.labelSmall,
                color = accent,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}
