package com.ecut.campuspocket.ui.screens

import android.content.Intent
import android.net.Uri
import android.widget.Toast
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
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ecut.campuspocket.AppContainer
import com.ecut.campuspocket.data.AppLinks
import com.ecut.campuspocket.data.ElectricityLinkParser
import com.ecut.campuspocket.data.RuntimeConfig
import com.ecut.campuspocket.data.RuntimeConfigTextParser
import com.ecut.campuspocket.data.claim.ActiveClaimSession
import com.ecut.campuspocket.data.claim.ClaimCode
import com.ecut.campuspocket.data.claim.ClaimException
import com.ecut.campuspocket.data.claim.ClaimFetchResult
import com.ecut.campuspocket.ui.components.AppCard
import com.ecut.campuspocket.ui.components.IconBadge
import com.ecut.campuspocket.ui.theme.ErrorRed
import com.ecut.campuspocket.ui.theme.TealPrimary
import com.ecut.campuspocket.ui.theme.WarningAmber
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 运行期第三方参数。APK 不再内嵌这些值，升级覆盖安装也不会丢。
 *
 * 获取方式只剩两条：
 * 1. 「从官网安全获取配置」——`cp_claim` v2 设备绑定加密签发（推荐）；
 * 2. 手动输入 / 粘贴 `key=value`（高级用户兜底）。
 *
 * 旧版 COS 预签名 `cp_claim` v1（扫码 / 粘贴 JSON 载荷 + 阅后即焚 DELETE）已彻底移除。
 */
@Composable
fun RuntimeConfigScreen(
    onBack: () -> Unit,
    /** 官网 `campuspocket://claim?code=...` 回跳携带的领取码（可为空）。 */
    initialClaimCode: String = "",
    modifier: Modifier = Modifier
) {
    val store = AppContainer.runtimeConfig
    val claimClient = AppContainer.claimClient
    val claimSessions = AppContainer.claimSessionStore
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val initial = remember { store.get() }
    var electricity by remember { mutableStateOf(initial.electricityOperatorPwd) }
    var ujing by remember { mutableStateOf(initial.ujingHmacKey) }
    var huilife by remember { mutableStateOf(initial.huilifeAppSignSalt) }
    var sealedFields by remember { mutableStateOf(initial.sealedFields) }
    var reveal by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }

    var claimSession by remember { mutableStateOf(claimSessions.current()) }
    var claimBusy by remember { mutableStateOf(false) }
    var claimMessage by remember { mutableStateOf<String?>(null) }
    var claimRemainingSec by remember { mutableLongStateOf(0L) }
    val context = LocalContext.current

    // 倒计时：只用于「有效期剩余 mm:ss」提示，不参与任何密钥生命周期决策。
    LaunchedEffect(claimSession) {
        while (true) {
            val session = claimSession ?: break
            val remaining = session.expiresAtEpochSec - System.currentTimeMillis() / 1000L
            claimRemainingSec = remaining.coerceAtLeast(0L)
            if (remaining <= 0L) {
                claimSessions.clear()
                claimSession = null
                claimMessage = "领取码已过期，请重新获取本机领取码"
                break
            }
            delay(1_000L)
        }
    }

    fun applyClaimValues(result: ClaimFetchResult.Ready, source: String) {
        val current = store.get()
        var nextElectricity = current.electricityOperatorPwd
        var nextUjing = current.ujingHmacKey
        var nextHuilife = current.huilifeAppSignSalt
        val nextSealed = current.sealedFields.toMutableSet()
        val importedLabels = mutableListOf<String>()

        result.values[RuntimeConfigTextParser.KEY_ELECTRICITY]?.let {
            nextElectricity = it
            nextSealed.add("e")
            importedLabels.add("电费")
        }
        result.values[RuntimeConfigTextParser.KEY_UJING]?.let {
            nextUjing = it
            nextSealed.add("u")
            importedLabels.add("U净")
        }
        result.values[RuntimeConfigTextParser.KEY_HUILIFE]?.let {
            nextHuilife = it
            nextSealed.add("h")
            importedLabels.add("798设备控制")
        }

        val merged = RuntimeConfig(
            electricityOperatorPwd = nextElectricity,
            ujingHmacKey = nextUjing,
            huilifeAppSignSalt = nextHuilife,
            sealedFields = nextSealed
        )
        runCatching { store.update(merged) }.fold(
            onSuccess = {
                electricity = merged.electricityOperatorPwd
                ujing = merged.ujingHmacKey
                huilife = merged.huilifeAppSignSalt
                sealedFields = store.get().sealedFields
                val items = importedLabels.joinToString("、")
                claimMessage = "已从${source}导入（${items}），本机已加密锁定，返回即可生效"
            },
            onFailure = { error ->
                claimMessage = "配置已解密，但本机加密保存失败：${error.message ?: "Keystore 不可用"}"
            }
        )
    }

    fun pullClaim(session: ActiveClaimSession, source: String) {
        if (claimBusy) return
        claimBusy = true
        claimMessage = "正在向官网拉取并解密配置…"
        scope.launch {
            try {
                when (val result = claimClient.fetchClaim(session)) {
                    is ClaimFetchResult.Pending ->
                        claimMessage = "等待官网验证完成，请先在网页提交兑换码"

                    is ClaimFetchResult.Ready -> {
                        applyClaimValues(result, source)
                        // 已完成：临时会话（含已销毁的临时私钥引用）立刻从内存容器摘除。
                        claimSessions.clear()
                        claimSession = null
                        claimRemainingSec = 0L
                    }
                }
            } catch (error: ClaimException) {
                claimMessage = error.message ?: "拉取配置失败，请稍后重试"
                if (error.httpStatus == 404) {
                    // 会话已过期 / 已被领取：本机临时密钥留着也没用了。
                    claimSessions.clear()
                    claimSession = null
                }
            } catch (error: Exception) {
                claimMessage = "拉取配置失败：${error.message ?: "未知错误"}"
            } finally {
                claimBusy = false
            }
        }
    }

    fun startClaim() {
        if (claimBusy) return
        claimBusy = true
        claimMessage = "正在向官网申请本机领取码…"
        scope.launch {
            try {
                val session = claimClient.initClaim()
                claimSessions.put(session)
                claimSession = session
                claimRemainingSec = (session.expiresAtEpochSec - System.currentTimeMillis() / 1000L)
                    .coerceAtLeast(0L)
                claimMessage = "请复制下方领取码，点击「打开官网验证」后在网页提交兑换码"
            } catch (error: ClaimException) {
                claimMessage = error.message ?: "领取码申请失败，请稍后重试"
            } catch (error: Exception) {
                claimMessage = "领取码申请失败：${error.message ?: "未知错误"}"
            } finally {
                claimBusy = false
            }
        }
    }

    fun cancelClaim() {
        claimSessions.clear()
        claimSession = null
        claimMessage = "已取消本次领取，临时密钥已清除"
    }

    fun copyClaimCode(session: ActiveClaimSession) {
        clipboard.setText(AnnotatedString(ClaimCode.format(session.code)))
        Toast.makeText(context, "领取码已复制", Toast.LENGTH_SHORT).show()
    }

    fun openClaimPage(session: ActiveClaimSession) {
        val opened = runCatching {
            context.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse(session.claimUrl))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }.isSuccess
        if (!opened) {
            claimMessage = "没有找到可用浏览器，请手动访问 ${session.claimUrl}"
        }
    }

    // 官网验证完成 → 深链回跳：同一进程内临时私钥仍在，自动拉取一次。
    LaunchedEffect(initialClaimCode) {
        if (initialClaimCode.isBlank()) return@LaunchedEffect
        val normalizedCode = ClaimCode.normalize(initialClaimCode)
        val session = claimSessions.current()
        when {
            session != null && normalizedCode != null &&
                ClaimCode.normalize(session.code) == normalizedCode -> {
                claimSession = session
                pullClaim(session, "官网回跳")
            }

            session != null -> {
                claimSession = session
                claimMessage = "官网回跳的领取码与本次会话不一致；请确认网页上提交的是当前领取码"
            }

            else -> {
                claimMessage = "已从官网返回，但本机的临时密钥已随进程结束清除；" +
                    "出于安全必须重新获取本机领取码"
            }
        }
    }

    fun applyConfigText(text: String, source: String) {
        if (text.isBlank()) {
            message = "${source}内容为空"
            return
        }
        val values = RuntimeConfigTextParser.parse(text)
        var found = 0
        val nextSealed = sealedFields.toMutableSet()
        values[RuntimeConfigTextParser.KEY_ELECTRICITY]?.let {
            electricity = it
            nextSealed.remove("e")
            found++
        }
        values[RuntimeConfigTextParser.KEY_UJING]?.let {
            ujing = it
            nextSealed.remove("u")
            found++
        }
        values[RuntimeConfigTextParser.KEY_HUILIFE]?.let {
            huilife = it
            nextSealed.remove("h")
            found++
        }
        sealedFields = nextSealed
        message = if (found == 0) {
            "没有识别到配置内容；支持 key=value 或 JSON（远程配置码请用上方「从官网安全获取配置」）"
        } else {
            "已从${source}导入 $found 项，检查后点保存"
        }
    }

    fun importFromClipboard() {
        applyConfigText(clipboard.getText()?.text.orEmpty(), "剪贴板")
    }

    fun importElectricityLink() {
        val text = clipboard.getText()?.text.orEmpty()
        val pwd = ElectricityLinkParser.extractOperatorPwd(text)
        if (pwd.isNullOrBlank()) {
            message = "没找到 operatorPwd；请确认复制的是宿舍缴费入口链接"
            return
        }
        electricity = pwd
        sealedFields = sealedFields - "e"
        message = "已从链接提取 operatorPwd，检查后点保存"
    }

    fun save() {
        if (saving) return
        saving = true
        runCatching {
            val updated = RuntimeConfig(
                electricityOperatorPwd = electricity.trim(),
                ujingHmacKey = ujing.trim(),
                huilifeAppSignSalt = huilife.trim(),
                sealedFields = sealedFields
            )
            store.update(updated)
            sealedFields = store.get().sealedFields
        }.fold(
            onSuccess = { message = "已加密保存，返回后重新同步即可" },
            onFailure = { message = "保存失败：${it.message ?: "Keystore 不可用"}" }
        )
        saving = false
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
            Text("高级配置", style = MaterialTheme.typography.titleLarge)
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 10.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                AppCard {
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconBadge(text = "配", color = WarningAmber, size = 36.dp)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    "第三方系统参数",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    "不是你的账号密码；只保存在本机加密存储",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(checked = reveal, onCheckedChange = { reveal = it })
                        }
                        Spacer(Modifier.height(10.dp))
                        Text(
                            "U净洗衣（官方网页免参登录）与慧生活798 查询端已默认可用。" +
                                "此处仅用于电费（operatorPwd）与 798 App 内一键启停设备（sign.salt），" +
                                "不编进 APK，只保存在本机加密存储。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            item {
                AppCard {
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconBadge(text = "码", color = TealPrimary, size = 36.dp)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    "从官网安全获取配置",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    "设备绑定加密签发（cp_claim v2），官网只下发密文信封",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        Text(
                            "1）点「获取本机领取码」生成 8 位设备短码；" +
                                "2）点「打开官网验证」在网页提交兑换码；" +
                                "3）回到本页点「已完成验证，拉取配置」（从网页回跳会自动触发）。" +
                                "配置以 AES-256-GCM 密文传输，只有本机临时密钥能解开。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(10.dp))

                        val session = claimSession
                        if (session == null) {
                            Button(
                                onClick = { startClaim() },
                                enabled = !claimBusy,
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("获取本机领取码") }
                        } else {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(
                                        color = TealPrimary.copy(alpha = 0.08f),
                                        shape = RoundedCornerShape(12.dp)
                                    )
                                    .padding(horizontal = 14.dp, vertical = 12.dp)
                            ) {
                                Text(
                                    "设备领取码",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Spacer(Modifier.height(2.dp))
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        ClaimCode.format(session.code),
                                        style = MaterialTheme.typography.headlineSmall,
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = FontFamily.Monospace,
                                        color = TealPrimary,
                                        modifier = Modifier.weight(1f)
                                    )
                                    TextButton(
                                        onClick = { copyClaimCode(session) },
                                        contentPadding = PaddingValues(horizontal = 8.dp)
                                    ) { Text("复制") }
                                }
                                Text(
                                    "有效期剩余 ${formatClaimRemaining(claimRemainingSec)}（过期需重新获取）",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Spacer(Modifier.height(10.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                OutlinedButton(
                                    onClick = { openClaimPage(session) },
                                    enabled = !claimBusy,
                                    modifier = Modifier.weight(1f)
                                ) { Text("打开官网验证") }
                                Button(
                                    onClick = { pullClaim(session, "官网安全配置") },
                                    enabled = !claimBusy,
                                    modifier = Modifier.weight(1f)
                                ) { Text("已完成验证，拉取配置") }
                            }
                            Spacer(Modifier.height(4.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (claimBusy) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp
                                    )
                                    Spacer(Modifier.width(8.dp))
                                }
                                TextButton(
                                    onClick = { cancelClaim() },
                                    enabled = !claimBusy,
                                    contentPadding = PaddingValues(horizontal = 0.dp)
                                ) { Text("取消本次领取", color = ErrorRed) }
                            }
                        }

                        claimMessage?.let { text ->
                            Spacer(Modifier.height(8.dp))
                            Text(
                                text,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            }

            item {
                AppCard {
                    Column {
                        Text("电费 · operatorPwd", style = MaterialTheme.typography.titleSmall)
                        Spacer(Modifier.height(8.dp))
                        if ("e" in sealedFields && electricity.isNotBlank()) {
                            SealedConfigBadge(
                                onClear = {
                                    electricity = ""
                                    sealedFields = sealedFields - "e"
                                    message = "已清除电费配置，点「保存配置」生效或重新获取安全配置"
                                }
                            )
                        } else {
                            ConfigField(
                                value = electricity,
                                onValueChange = { electricity = it },
                                label = "electricity.operator.pwd",
                                reveal = reveal
                            )
                        }
                    }
                }
            }

            item {
                AppCard {
                    Column {
                        Text("电费官方入口", style = MaterialTheme.typography.titleSmall)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "今日校园内的缴费页不能直接导出链接。如果你手上有带 operatorPwd 的" +
                                "完整链接（例如别人私下给的），可以粘贴导入；否则请直接用今日校园查电费。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(8.dp))
                        TextButton(
                            onClick = { importElectricityLink() },
                            enabled = !claimBusy,
                            contentPadding = PaddingValues(horizontal = 0.dp)
                        ) { Text("从剪贴板链接导入（需含 operatorPwd）") }
                    }
                }
            }

            item {
                AppCard {
                    Column {
                        Text(
                            "U净洗衣 · HMAC key（公开版已免配置，可选）",
                            style = MaterialTheme.typography.titleSmall
                        )
                        Spacer(Modifier.height(8.dp))
                        if ("u" in sealedFields && ujing.isNotBlank()) {
                            SealedConfigBadge(
                                onClear = {
                                    ujing = ""
                                    sealedFields = sealedFields - "u"
                                    message = "已清除 U净配置，点「保存配置」生效"
                                }
                            )
                        } else {
                            ConfigField(
                                value = ujing,
                                onValueChange = { ujing = it },
                                label = "ujing.hmac.key",
                                reveal = reveal
                            )
                        }
                    }
                }
            }

            item {
                AppCard {
                    Column {
                        Text("慧生活798 · 设备登录盐", style = MaterialTheme.typography.titleSmall)
                        Spacer(Modifier.height(8.dp))
                        if ("h" in sealedFields && huilife.isNotBlank()) {
                            SealedConfigBadge(
                                onClear = {
                                    huilife = ""
                                    sealedFields = sealedFields - "h"
                                    message = "已清除 798 设备盐配置，点「保存配置」生效"
                                }
                            )
                        } else {
                            ConfigField(
                                value = huilife,
                                onValueChange = { huilife = it },
                                label = "huilife.app.sign.salt",
                                reveal = reveal
                            )
                        }
                    }
                }
            }

            item {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = { save() },
                        enabled = !saving && !claimBusy,
                        modifier = Modifier.weight(1f)
                    ) { Text("保存配置") }
                    TextButton(
                        onClick = { importFromClipboard() },
                        enabled = !claimBusy,
                        contentPadding = PaddingValues(horizontal = 10.dp)
                    ) { Text("从剪贴板导入") }
                }
            }

            if (message != null) {
                item {
                    AppCard {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                message.orEmpty(),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(onClick = { message = null }) { Text("知道了") }
                        }
                    }
                }
            }

            item {
                AppCard(containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.05f)) {
                    Column {
                        Text(
                            "安全说明：官网不保存本机设备私钥，配置明文只以 AES-256-GCM 密文形式" +
                                "下发一次；一次性兑换码在服务端原子核销，信封被拉取后立即失效。" +
                                "如需获取兑换码或反馈问题，可加入 QQ 交流群 ${AppLinks.QQ_GROUP_NUMBER}。",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(4.dp))
                        TextButton(
                            onClick = {
                                clipboard.setText(AnnotatedString(AppLinks.QQ_GROUP_NUMBER))
                                Toast.makeText(
                                    context,
                                    "已复制 QQ 群号 ${AppLinks.QQ_GROUP_NUMBER}",
                                    Toast.LENGTH_SHORT
                                ).show()
                            },
                            contentPadding = PaddingValues(horizontal = 0.dp)
                        ) { Text("复制交流群号（${AppLinks.QQ_GROUP_NUMBER}）") }
                    }
                }
            }

            item {
                TextButton(
                    onClick = {
                        runCatching { store.clear() }
                        electricity = ""
                        ujing = ""
                        huilife = ""
                        sealedFields = emptySet()
                        message = "已清空本机保存的三项配置"
                    },
                    enabled = !claimBusy,
                    contentPadding = PaddingValues(0.dp)
                ) { Text("清空已保存配置", color = ErrorRed) }
            }
        }
    }
}

private fun formatClaimRemaining(seconds: Long): String {
    val safe = seconds.coerceAtLeast(0L)
    val minutes = safe / 60
    val rest = safe % 60
    return "${minutes}分${rest.toString().padStart(2, '0')}秒"
}

@Composable
private fun SealedConfigBadge(
    onClear: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                color = TealPrimary.copy(alpha = 0.10f),
                shape = RoundedCornerShape(10.dp)
            )
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                "已通过安全配置码加密导入",
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.SemiBold,
                color = TealPrimary
            )
            Text(
                "已锁定不展示明文（本机加密生效中）",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        TextButton(
            onClick = onClear,
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
        ) {
            Text("清除重填", color = ErrorRed, style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
private fun ConfigField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    reveal: Boolean
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        singleLine = true,
        visualTransformation = if (reveal) VisualTransformation.None
        else PasswordVisualTransformation(),
        modifier = Modifier.fillMaxWidth()
    )
}

@Composable
fun MissingConfigScreen(
    title: String,
    message: String,
    onOpenConfig: () -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    Column(
        modifier = Modifier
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
            Text(title, style = MaterialTheme.typography.titleLarge)
        }
        AppCard(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp)
        ) {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconBadge(text = "配", color = WarningAmber, size = 38.dp)
                    Spacer(Modifier.width(12.dp))
                    Text("需要先配置第三方参数", style = MaterialTheme.typography.titleMedium)
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(14.dp))
                Button(onClick = onOpenConfig, modifier = Modifier.fillMaxWidth()) {
                    Text("去「高级配置」填写")
                }
                Spacer(Modifier.height(8.dp))
                TextButton(
                    onClick = { CampusTodayLauncher.open(context) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("打开今日校园查电费")
                }
            }
        }
    }
}