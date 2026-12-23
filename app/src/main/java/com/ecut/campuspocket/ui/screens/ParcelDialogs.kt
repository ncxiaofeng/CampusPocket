package com.ecut.campuspocket.ui.screens

import android.graphics.Color as AndroidColor
import android.util.Base64
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.ecut.campuspocket.data.parcel.ParcelWebSource
import com.ecut.campuspocket.data.parcel.ParcelWebTrackExtractor
import com.ecut.campuspocket.data.parcel.ParcelWebTrackResult
import com.ecut.campuspocket.data.parcel.PddOpenMode
import com.ecut.campuspocket.network.CampusEndpoints
import com.ecut.campuspocket.ui.components.ChoiceChip
import com.ecut.campuspocket.ui.theme.ErrorRed
import kotlinx.coroutines.delay

/**
 * 快递设置弹窗：常用手机后 4 位（1–3 个）、自定义驿站别名合并表、
 * 拼多多默认亮码模式（WebView / Scheme）。数据落在独立 SharedPreferences。
 */
@Composable
fun ParcelSettingsDialog(
    phoneTails: List<String>,
    stationAliases: Map<String, String>,
    pddMode: PddOpenMode,
    onAddPhoneTail: (String) -> Unit,
    onRemovePhoneTail: (String) -> Unit,
    onAddAlias: (String, String) -> Unit,
    onRemoveAlias: (String) -> Unit,
    onPddModeChange: (PddOpenMode) -> Unit,
    onOpenApiSettings: () -> Unit,
    onDismiss: () -> Unit
) {
    var tailInput by remember { mutableStateOf("") }
    var aliasInput by remember { mutableStateOf("") }
    var canonicalInput by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("快递设置") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "快递查单 API（可选）",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "默认使用免 Key 的百度快递 / 快递 100 网页查单；要更稳的自动刷新，可在同一页配置免费快递鸟（500 次/日）或阿里云 AppCode。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                TextButton(
                    onClick = onOpenApiSettings,
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 4.dp)
                ) { Text("去配置快递查单 API") }

                Spacer(Modifier.height(2.dp))
                Text(
                    text = "常用手机后 4 位（1–3 个）",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                if (phoneTails.isEmpty()) {
                    Text(
                        text = "尚未设置，添加单号时不会自动关联尾号（顺丰查单需要尾号）。",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                phoneTails.forEach { tail ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "尾号 $tail",
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(
                            onClick = { onRemovePhoneTail(tail) },
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 6.dp)
                        ) { Text("移除", style = MaterialTheme.typography.labelSmall, color = ErrorRed) }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = tailInput,
                        onValueChange = { value -> tailInput = value.filter { it.isDigit() }.take(4) },
                        modifier = Modifier.weight(1f),
                        placeholder = { Text("4 位尾号") },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp)
                    )
                    TextButton(
                        onClick = {
                            onAddPhoneTail(tailInput)
                            tailInput = ""
                        },
                        enabled = tailInput.length == 4 && phoneTails.size < 3
                    ) { Text("添加") }
                }

                Spacer(Modifier.height(2.dp))
                Text(
                    text = "自定义驿站别名合并",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "把不同写法合并成同一个展示名，例如「南区菜鸟驿站」→「南区菜鸟驿站」。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                stationAliases.forEach { (alias, canonical) ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "$alias → $canonical",
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        TextButton(
                            onClick = { onRemoveAlias(alias) },
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 6.dp)
                        ) { Text("删除", style = MaterialTheme.typography.labelSmall, color = ErrorRed) }
                    }
                }
                OutlinedTextField(
                    value = aliasInput,
                    onValueChange = { aliasInput = it },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("输入写法 / 关键词") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp)
                )
                OutlinedTextField(
                    value = canonicalInput,
                    onValueChange = { canonicalInput = it },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("合并到（展示名）") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp)
                )
                TextButton(
                    onClick = {
                        onAddAlias(aliasInput, canonicalInput)
                        aliasInput = ""
                        canonicalInput = ""
                    },
                    enabled = aliasInput.isNotBlank() && canonicalInput.isNotBlank(),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 4.dp)
                ) { Text("添加别名") }

                Spacer(Modifier.height(2.dp))
                Text(
                    text = "拼多多默认亮码模式",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ChoiceChip(
                        text = "网页版（实验性）",
                        selected = pddMode == PddOpenMode.WEBVIEW,
                        onClick = { onPddModeChange(PddOpenMode.WEBVIEW) }
                    )
                    ChoiceChip(
                        text = "官方 App 一键直达",
                        selected = pddMode == PddOpenMode.SCHEME,
                        onClick = { onPddModeChange(PddOpenMode.SCHEME) }
                    )
                }
                Text(
                    text = "默认一键直达拼多多 App 身份码；网页版仅作备用，切到网页版时才会加载页面。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("完成") }
        }
    )
}

@Composable
fun SmsDeniedDialog(
    onOpenNotificationSettings: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("未授予短信权限") },
        text = {
            Text("可以改用「通知自动抓码」：开启通知使用权后，菜鸟 / 淘宝 / 拼多多等 App 的取件通知会自动入库；也可以直接粘贴取件短信或使用剪贴板识别。")
        },
        confirmButton = {
            TextButton(onClick = onOpenNotificationSettings) { Text("去开启通知监听") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("暂不") }
        }
    )
}

@Composable
fun PickupCodeDialog(
    initialCode: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var code by remember(initialCode) { mutableStateOf(initialCode) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("补填取件码") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "补填后包裹会自动进入待取分组，方便帮室友代取。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = code,
                    onValueChange = { code = it },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("如 3-2-108") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp)
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(code) },
                enabled = code.isNotBlank()
            ) { Text("保存") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

/**
 * 内嵌 WebView 的双源网页查单页（公开页面，白底）。
 *
 * - 顶部胶囊可在「百度快递」（默认主源）与「快递 100」之间切换；
 * - 使用标准手机 Chrome UA，开启 JS 与 DOM Storage；
 * - 页面加载稳定后自动、或用户点「提取轨迹到卡片」时，通过只读 JS 读取页面文本，
 *   交给 [ParcelWebTrackExtractor] 提取真实时间戳 + 轨迹行并回调上层回填卡片；
 * - 广告 / 导航词与快递 100 蜜罐（`000-0000-0001` / `揽收员：小周` / `查无结果`）会被严格过滤。
 */
@Composable
fun H5QueryDialog(
    title: String,
    baiduUrl: String,
    kuaidi100Url: String,
    onExtracted: (String) -> Unit,
    onDismiss: () -> Unit,
    initialSource: ParcelWebSource = ParcelWebSource.BAIDU
) {
    val context = LocalContext.current
    var source by remember { mutableStateOf(initialSource) }
    var loadGeneration by remember { mutableIntStateOf(0) }
    var lastAppliedText by remember { mutableStateOf<String?>(null) }
    var note by remember { mutableStateOf<String?>("页面加载中…") }
    var isPageLoading by remember { mutableStateOf(true) }
    var extracting by remember { mutableStateOf(false) }

    // 页面进度到达 80% 或 onPageFinished 时结束「加载中」提示，避免物流轨迹已渲染
    // 但顶部文案永远停在「页面加载中…」。
    fun markPageLoaded() {
        isPageLoading = false
        if (note == "页面加载中…") {
            note = "页面已加载 · 若已看到轨迹可点右上角提取"
        }
    }

    val webView = remember {
        WebView(context).apply {
            setBackgroundColor(AndroidColor.WHITE)
            // 标准手机 Chrome UA：避免被百度 / 快递100 反爬识别为自定义客户端。
            settings.userAgentString = CampusEndpoints.MOBILE_BROWSER_USER_AGENT
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.loadWithOverviewMode = true
            settings.useWideViewPort = true
            settings.builtInZoomControls = true
            settings.displayZoomControls = false
            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) {
                    markPageLoaded()
                    loadGeneration++
                }
            }
            webChromeClient = object : WebChromeClient() {
                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                    if (newProgress >= 80) markPageLoaded()
                }
            }
        }
    }

    fun currentUrl(): String = if (source == ParcelWebSource.BAIDU) baiduUrl else kuaidi100Url

    fun extractPage(done: (ParcelWebTrackResult?, String) -> Unit) {
        if (extracting) return
        extracting = true
        runCatching {
            webView.evaluateJavascript(READ_PAGE_TEXT_JS) { raw ->
                extracting = false
                val text = decodeBase64JsResult(raw)
                val result = runCatching { ParcelWebTrackExtractor.extract(text) }.getOrNull()
                done(result, text)
            }
        }.onFailure {
            extracting = false
            done(null, "")
        }
    }

    fun applyExtraction(auto: Boolean) {
        extractPage { result, text ->
            if (result == null) {
                if (!auto) note = "未提取到可信轨迹：请等页面加载完，或换一个源再点「提取轨迹到卡片」"
                return@extractPage
            }
            if (text == lastAppliedText) {
                if (!auto) note = "轨迹已回填，无需重复提取"
                return@extractPage
            }
            lastAppliedText = text
            onExtracted(text)
            note = "已${if (auto) "自动" else ""}提取 ${result.tracks.size} 条轨迹并回填卡片"
        }
    }

    LaunchedEffect(source) {
        isPageLoading = true
        note = "页面加载中…"
        lastAppliedText = null
        webView.loadUrl(currentUrl())
    }

    // 页面加载完成后再等一小段让异步物流组件渲染稳定，分别尝试两次自动提取。
    LaunchedEffect(loadGeneration) {
        if (loadGeneration <= 0) return@LaunchedEffect
        delay(1_400)
        applyExtraction(auto = true)
        delay(2_600)
        applyExtraction(auto = true)
    }

    DisposableEffect(webView) {
        onDispose {
            runCatching {
                webView.stopLoading()
                webView.loadUrl("about:blank")
                webView.destroy()
            }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.White)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color.White)
                    .padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "网页查单 · $title",
                    style = MaterialTheme.typography.titleSmall,
                    color = Color(0xFF111827),
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                TextButton(onClick = onDismiss) {
                    Text("关闭", color = Color(0xFF0B7C74))
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color.White)
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ChoiceChip(
                    text = ParcelWebSource.BAIDU.displayName,
                    selected = source == ParcelWebSource.BAIDU,
                    onClick = { source = ParcelWebSource.BAIDU }
                )
                ChoiceChip(
                    text = ParcelWebSource.KUAIDI100.displayName,
                    selected = source == ParcelWebSource.KUAIDI100,
                    onClick = { source = ParcelWebSource.KUAIDI100 }
                )
                TextButton(
                    onClick = { applyExtraction(auto = false) },
                    enabled = !extracting,
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp)
                ) {
                    Text(
                        text = if (extracting) "提取中…" else "提取轨迹到卡片",
                        style = MaterialTheme.typography.labelMedium,
                        color = Color(0xFF0B7C74)
                    )
                }
            }
            if (note != null) {
                Text(
                    text = note.orEmpty(),
                    style = MaterialTheme.typography.labelSmall,
                    color = Color(0xFF475569),
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp)
                )
            }
            AndroidView(
                factory = { webView },
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .background(Color.White)
            )
        }
    }
}

/**
 * 只读 JS：读取页面可见文本（含同源 iframe）并 Base64 回传，避免中文 / 换行 / 引号在
 * evaluateJavascript 中转义出错。Base64 编码优先使用标准 TextEncoder，仅在旧 WebView 上
 * 回退到手工 UTF-8 百分号解码，不再依赖已弃用的 unescape。
 */
private const val READ_PAGE_TEXT_JS = """
(function() {
  function readText(doc) {
    try {
      if (!doc) return '';
      var body = (doc.body && doc.body.innerText) ? doc.body.innerText : '';
      if (!body) {
        body = (doc.documentElement && doc.documentElement.innerText) || '';
      }
      return body || '';
    } catch (e) { return ''; }
  }
  function toBase64(text) {
    var binary = '';
    try {
      if (typeof TextEncoder !== 'undefined') {
        var bytes = new TextEncoder().encode(text);
        var chunk = 0x8000;
        for (var i = 0; i < bytes.length; i += chunk) {
          binary += String.fromCharCode.apply(null, bytes.subarray(i, i + chunk));
        }
        return btoa(binary);
      }
    } catch (e) {}
    // 兼容回退：没有 TextEncoder 时手工把 UTF-8 百分号编码还原为字节串。
    var encoded = encodeURIComponent(text);
    for (var j = 0; j < encoded.length; j++) {
      if (encoded.charAt(j) === '%') {
        binary += String.fromCharCode(parseInt(encoded.substr(j + 1, 2), 16));
        j += 2;
      } else {
        binary += encoded.charAt(j);
      }
    }
    return btoa(binary);
  }
  try {
    var parts = [];
    var total = 0;
    function add(text) {
      if (!text || total >= 200000) return;
      var slice = String(text).slice(0, 200000 - total);
      if (slice) { parts.push(slice); total += slice.length; }
    }
    add(readText(document));
    // 同源 iframe 一并读取；跨域访问会抛异常，安全忽略。
    var frames = window.frames || [];
    for (var f = 0; f < frames.length; f++) {
      try {
        var frame = frames[f];
        if (!frame || frame === window) continue;
        add(readText(frame.document));
      } catch (e) {}
    }
    return toBase64(parts.join('\n').slice(0, 200000));
  } catch (e) { return ''; }
})()
"""

/** 解码 `evaluateJavascript` 返回的 Base64 字符串。 */
private fun decodeBase64JsResult(raw: String?): String {
    if (raw.isNullOrBlank() || raw == "null") return ""
    val clean = raw.trim().trim('"').replace("\\/", "/")
    if (clean.isEmpty()) return ""
    return runCatching {
        String(Base64.decode(clean, Base64.DEFAULT), Charsets.UTF_8)
    }.getOrDefault("")
}
