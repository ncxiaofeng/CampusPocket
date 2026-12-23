package com.ecut.campuspocket.ui.screens

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.WindowManager
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.LocalShipping
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ecut.campuspocket.AppContainer
import com.ecut.campuspocket.data.parcel.ParcelIdentityWebPolicy
import com.ecut.campuspocket.data.parcel.ParcelLaunchTarget
import com.ecut.campuspocket.data.parcel.ParcelProviderRule
import com.ecut.campuspocket.data.parcel.ParcelRawSource
import com.ecut.campuspocket.data.parcel.ParcelRecord
import com.ecut.campuspocket.data.parcel.ParcelRulesConfig
import com.ecut.campuspocket.data.parcel.PddOpenMode
import com.ecut.campuspocket.ui.components.AppCard
import com.ecut.campuspocket.ui.components.ChoiceChip
import com.ecut.campuspocket.ui.components.IconBadge
import com.ecut.campuspocket.ui.components.isGlassDark
import com.ecut.campuspocket.ui.theme.CourseTeal
import com.ecut.campuspocket.ui.theme.ErrorRed
import com.ecut.campuspocket.ui.theme.TealPrimary

/**
 * 双平台身份码亮码页。
 *
 * - 默认「官方 App 极速直达」：淘宝 / 菜鸟提供 3 个直达入口，拼多多一键直达身份码；
 * - 网页版（实验性）默认关闭，只有用户显式切换后才创建并加载 WebView；
 * - 顶部联动展示本地 READY_FOR_PICKUP 待取包裹货架号，点击即可勾选已取；
 * - 只有至少一个平台处于网页版（或打开全屏 WebView）时才把窗口亮度提到 0.95 并保持常亮，
 *   默认极速直达模式绝不改亮度；切回全部极速直达 / 离开 / 切后台立即恢复原始亮度与常亮标志；
 * - 进入网页版前不会自动拉起电商 App；用户点击入口时按 fallbackSchemes 顺序显式唤起；
 * - 清会话只清当前电商域 Cookie，绝不全局清 Cookie。
 */
@Composable
fun ParcelIdentityCodeScreen(
    focusProvider: String? = null,
    onBack: () -> Unit,
    viewModel: ParcelViewModel = viewModel(factory = ParcelViewModel.Factory)
) {
    val context = LocalContext.current
    val message by viewModel.message.collectAsStateWithLifecycle()
    val pending by viewModel.pending.collectAsStateWithLifecycle()
    val rules = remember {
        ParcelRulesConfig.load(context, AppContainer.parcelPreferences.rulesOverrideJson)
    }

    val providers = remember(rules) {
        listOfNotNull(
            rules.provider(ParcelIdentityWebPolicy.PROVIDER_TAOBAO)?.let {
                ParcelIdentityWebPolicy.PROVIDER_TAOBAO to it
            },
            rules.provider(ParcelIdentityWebPolicy.PROVIDER_PDD)?.let {
                ParcelIdentityWebPolicy.PROVIDER_PDD to it
            }
        )
    }
    val orderedProviders = remember(providers, focusProvider) {
        val focus = focusProvider?.trim()?.lowercase().orEmpty()
        if (focus.isEmpty()) providers
        else providers.sortedByDescending { it.first == focus }
    }
    val handles = remember {
        mapOf(
            ParcelIdentityWebPolicy.PROVIDER_TAOBAO to ParcelIdentityWebHandle(),
            ParcelIdentityWebPolicy.PROVIDER_PDD to ParcelIdentityWebHandle()
        )
    }
    val reloadKeys = remember { mutableStateMapOf<String, Int>() }
    var fullscreenProviderKey by remember { mutableStateOf<String?>(null) }
    val pddMode = viewModel.pddOpenMode
    val taobaoWebMode = viewModel.taobaoWebMode
    // 只有实际存在网页版亮码（或全屏 WebView）时才提亮；默认极速直达不碰亮度 / 常亮标志。
    val shouldBoostBrightness = pddMode == PddOpenMode.WEBVIEW || taobaoWebMode || fullscreenProviderKey != null

    // 自动提亮 + 防息屏：仅在网页版亮码时生效；切回极速直达 / ON_PAUSE / onDispose 恢复原始亮度与 flag。
    val activity = remember(context) { context.findActivity() }
    val window = activity?.window
    val originalBrightness = remember(window) {
        window?.attributes?.screenBrightness ?: WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, window, shouldBoostBrightness) {
        val win = window
        fun applyBright() {
            if (win == null) return
            val attrs = win.attributes
            attrs.screenBrightness = 0.95f
            win.attributes = attrs
            win.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        fun restoreBright() {
            if (win == null) return
            val attrs = win.attributes
            attrs.screenBrightness = originalBrightness
            win.attributes = attrs
            win.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        if (shouldBoostBrightness) applyBright() else restoreBright()
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> restoreBright()
                Lifecycle.Event.ON_RESUME -> if (shouldBoostBrightness) applyBright() else restoreBright()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            restoreBright()
        }
    }

    fun reload(providerKey: String) {
        reloadKeys[providerKey] = (reloadKeys[providerKey] ?: 0) + 1
    }

    fun showPddModeHintIfNeeded(mode: PddOpenMode) {
        if (mode == PddOpenMode.SCHEME && viewModel.consumePddSchemeHint()) {
            Toast.makeText(
                context,
                "已启用官方 App 一键直达；如未安装拼多多，可切回网页版（实验性）",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 8.dp, end = 10.dp, top = 8.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .width(40.dp)
                    .height(40.dp)
                    .clip(RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center
            ) {
                TextButton(
                    onClick = onBack,
                    contentPadding = PaddingValues(0.dp)
                ) {
                    Text("‹", fontSize = 28.sp, color = MaterialTheme.colorScheme.onSurface)
                }
            }
            Spacer(Modifier.width(4.dp))
            Column(Modifier.weight(1f)) {
                Text("亮码取件", style = MaterialTheme.typography.titleLarge)
                Text(
                    text = if (shouldBoostBrightness) {
                        "网页亮码中 · 已自动提亮并保持常亮"
                    } else {
                        "一键直达官方身份码页 · 零风控免翻找"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        if (message != null) {
            // 顶部反馈条直接叠在云层天空之上，半透明文字几乎不可读；
            // 统一包一层高对比度胶囊（深色 0xCC121B2A / 浅色 0xE6FFFFFF + 1dp 描边）。
            val dark = isGlassDark()
            val pillShape = RoundedCornerShape(50)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 4.dp)
                    .clip(pillShape)
                    .background(if (dark) Color(0xCC121B2A) else Color(0xE6FFFFFF))
                    .border(
                        width = 1.dp,
                        color = if (dark) {
                            Color.White.copy(alpha = 0.18f)
                        } else {
                            Color(0xFF0F172A).copy(alpha = 0.12f)
                        },
                        shape = pillShape
                    )
                    .padding(start = 14.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = message.orEmpty(),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (dark) Color(0xFFF8FAFC) else Color(0xFF0F172A),
                    modifier = Modifier.weight(1f)
                )
                TextButton(
                    onClick = { viewModel.clearMessage() },
                    contentPadding = PaddingValues(horizontal = 8.dp)
                ) {
                    Text(
                        text = "知道了",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }

        if (orderedProviders.isEmpty()) {
            AppCard(modifier = Modifier.padding(20.dp)) {
                Text(
                    text = "未加载到身份码入口规则，请检查 parcel_rules.json。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = ErrorRed
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                if (pending.isNotEmpty()) {
                    item(key = "pending_shelf_strip") {
                        PendingShelfStrip(
                            pending = pending,
                            onPickedUp = { id -> viewModel.markPickedUp(id) }
                        )
                    }
                }
                orderedProviders.forEach { (providerKey, provider) ->
                    item(key = providerKey) {
                        key(providerKey, provider.entryUrl) {
                            IdentityPlatformCard(
                                providerKey = providerKey,
                                provider = provider,
                                handle = handles.getValue(providerKey),
                                reloadKey = reloadKeys[providerKey] ?: 0,
                                pddMode = pddMode,
                                taobaoWebMode = taobaoWebMode,
                                onReload = { reload(providerKey) },
                                onOpenFullscreen = { fullscreenProviderKey = providerKey },
                                onOpenOfficial = {
                                    if (!ParcelIdentityWebSession.launchOfficialApp(context, provider)) {
                                        Toast.makeText(
                                            context,
                                            "未安装官方 App 或无法唤起，可继续使用页内亮码",
                                            Toast.LENGTH_LONG
                                        ).show()
                                    }
                                },
                                onRelogin = {
                                    ParcelIdentityWebSession.clearCookiesFor(providerKey)
                                    handles.getValue(providerKey).clearPageStorage()
                                    reload(providerKey)
                                    Toast.makeText(
                                        context,
                                        "已清理当前电商域会话，请重新登录",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                },
                                onSync = {
                                    if (handles.getValue(providerKey).webView == null) {
                                        Toast.makeText(
                                            context,
                                            "当前未加载网页，无法同步本页待取件",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    } else {
                                        handles.getValue(providerKey).syncText { text ->
                                            viewModel.ingestText(text, ParcelRawSource.WEBVIEW_SYNC)
                                        }
                                    }
                                },
                                onPddModeChange = { mode ->
                                    if (mode != pddMode) {
                                        viewModel.changePddOpenMode(mode)
                                        showPddModeHintIfNeeded(mode)
                                    }
                                },
                                onTaobaoWebModeChange = { webMode ->
                                    viewModel.changeTaobaoWebMode(webMode)
                                },
                                onLaunchSchemes = { schemes ->
                                    if (!ParcelIdentityWebSession.launchSchemes(context, schemes)) {
                                        Toast.makeText(
                                            context,
                                            "未安装对应 App 或无法唤起，可换用其他入口或切到网页版（实验性）",
                                            Toast.LENGTH_LONG
                                        ).show()
                                    }
                                },
                                onPageStableText = { text ->
                                    viewModel.ingestText(
                                        text,
                                        ParcelRawSource.WEBVIEW_SYNC,
                                        silent = true
                                    )
                                }
                            )
                        }
                    }
                }
            }
        }
    }

    val fullscreen = fullscreenProviderKey?.let { key ->
        orderedProviders.firstOrNull { it.first == key }
    }
    if (fullscreen != null) {
        ParcelIdentityFullscreenDialog(
            providerKey = fullscreen.first,
            provider = fullscreen.second,
            onPageStableText = { text ->
                viewModel.ingestText(text, ParcelRawSource.WEBVIEW_SYNC, silent = true)
            },
            onDismiss = {
                fullscreenProviderKey = null
                // 全屏里写入的登录 Cookie 已 flush；刷新同屏 WebView 复用新会话。
                reload(fullscreen.first)
            }
        )
    }
}

@Composable
private fun IdentityPlatformCard(
    providerKey: String,
    provider: ParcelProviderRule,
    handle: ParcelIdentityWebHandle,
    reloadKey: Int,
    pddMode: PddOpenMode,
    taobaoWebMode: Boolean,
    onReload: () -> Unit,
    onOpenFullscreen: () -> Unit,
    onOpenOfficial: () -> Unit,
    onRelogin: () -> Unit,
    onSync: () -> Unit,
    onPddModeChange: (PddOpenMode) -> Unit,
    onTaobaoWebModeChange: (Boolean) -> Unit,
    onLaunchSchemes: (List<String>) -> Unit,
    onPageStableText: (String) -> Unit
) {
    val isPdd = providerKey == ParcelIdentityWebPolicy.PROVIDER_PDD
    val accent = if (isPdd) Color(0xFFE02E24) else Color(0xFFFF6A00)
    val title = if (isPdd) "多多驿站" else "淘宝 / 菜鸟驿站"
    val subtitle = if (isPdd) "拼多多身份码" else "菜鸟身份码 · 淘宝扫码取件"
    val webMode = if (isPdd) pddMode == PddOpenMode.WEBVIEW else taobaoWebMode
    val targets = remember(providerKey, provider) {
        ParcelIdentityWebPolicy.launchTargets(providerKey, provider)
    }

    AppCard(contentPadding = 14.dp) {
        Column(Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconBadge(
                    icon = Icons.Outlined.LocalShipping,
                    color = if (isPdd) CourseTeal else accent,
                    size = 34.dp
                )
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ChoiceChip(
                    text = if (isPdd) "一键直达" else "极速直达",
                    selected = !webMode,
                    onClick = {
                        if (isPdd) onPddModeChange(PddOpenMode.SCHEME)
                        else onTaobaoWebModeChange(false)
                    }
                )
                ChoiceChip(
                    text = "网页版（实验性）",
                    selected = webMode,
                    onClick = {
                        if (isPdd) onPddModeChange(PddOpenMode.WEBVIEW)
                        else onTaobaoWebModeChange(true)
                    }
                )
            }

            if (webMode) {
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    IdentityCardAction("刷新", onReload)
                    IdentityCardAction("全屏", onOpenFullscreen)
                    IdentityCardAction("去官方 App", onOpenOfficial)
                    IdentityCardAction("重登/清会话", onRelogin)
                }
            }

            Spacer(Modifier.height(8.dp))
            if (webMode) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(Color.White)
                ) {
                    ParcelIdentityWebView(
                        provider = provider,
                        reloadKey = reloadKey,
                        handle = handle,
                        onPageStableText = onPageStableText,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(430.dp)
                    )
                }
                if (isPdd) {
                    Spacer(Modifier.height(2.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(
                            onClick = {
                                handle.loadUrl(ParcelIdentityWebPolicy.PDD_WEB_LOGIN_URL)
                            },
                            contentPadding = PaddingValues(horizontal = 6.dp)
                        ) {
                            Text(
                                text = "去拼多多网页登录",
                                style = MaterialTheme.typography.labelMedium,
                                color = TealPrimary
                            )
                        }
                        Text(
                            text = "登录后点「刷新」回到身份码页",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(
                        onClick = onSync,
                        contentPadding = PaddingValues(horizontal = 8.dp)
                    ) {
                        Text(
                            text = "同步本页待取件",
                            style = MaterialTheme.typography.labelMedium,
                            color = TealPrimary
                        )
                    }
                    Text(
                        text = "只读提取页面文本，自动匹配单号并回填取件码",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                }
            } else {
                SchemeLaunchPanel(
                    isPdd = isPdd,
                    targets = targets,
                    accent = accent,
                    onLaunchSchemes = onLaunchSchemes
                )
            }
        }
    }
}

/**
 * 官方 App 极速直达入口面板。
 *
 * Android 端用 PackageManager 检测各入口是否已安装：已装入口高亮主推，未装入口显示「未安装」。
 */
@Composable
private fun SchemeLaunchPanel(
    isPdd: Boolean,
    targets: List<ParcelLaunchTarget>,
    accent: Color,
    onLaunchSchemes: (List<String>) -> Unit
) {
    val context = LocalContext.current
    val installed = remember(context, targets) {
        targets.associate { target ->
            target.key to ParcelIdentityWebSession.anyResolvable(context, target.schemes)
        }
    }
    val highlightedKey = targets.firstOrNull { installed[it.key] == true }?.key ?: targets.firstOrNull()?.key

    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBadge(icon = Icons.Outlined.LocalShipping, color = accent, size = 28.dp)
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = "官方 App 极速直达",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = if (isPdd) {
                        "一键直达多多身份码 · 四重兜底（身份码 → 首页 → 提示未安装）"
                    } else {
                        "零风控 · 1 秒直达身份码页，优先高亮本机已安装入口"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        if (targets.isEmpty()) {
            Text(
                text = "未配置官方 App 直达入口，请切到网页版（实验性）或更新规则文件。",
                style = MaterialTheme.typography.bodySmall,
                color = ErrorRed
            )
            return@Column
        }
        targets.forEach { target ->
            val isInstalled = installed[target.key] == true
            LaunchTargetButton(
                target = target,
                installed = isInstalled,
                highlighted = isInstalled && target.key == highlightedKey,
                accent = accent,
                onClick = { onLaunchSchemes(target.schemes) }
            )
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun LaunchTargetButton(
    target: ParcelLaunchTarget,
    installed: Boolean,
    highlighted: Boolean,
    accent: Color,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(14.dp)
    val padding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)
    if (highlighted) {
        Button(
            onClick = onClick,
            modifier = Modifier.fillMaxWidth(),
            shape = shape,
            contentPadding = padding,
            colors = ButtonDefaults.buttonColors(
                containerColor = accent,
                contentColor = Color.White
            )
        ) {
            LaunchTargetContent(target = target, installed = installed, color = Color.White)
        }
    } else {
        OutlinedButton(
            onClick = onClick,
            modifier = Modifier.fillMaxWidth(),
            shape = shape,
            contentPadding = padding
        ) {
            LaunchTargetContent(
                target = target,
                installed = installed,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

@Composable
private fun LaunchTargetContent(
    target: ParcelLaunchTarget,
    installed: Boolean,
    color: Color
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = target.title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = color
            )
            Text(
                text = target.subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = color.copy(alpha = 0.78f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(8.dp))
        Text(
            text = if (installed) "已安装" else "未安装",
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = if (installed) color else color.copy(alpha = 0.65f)
        )
    }
}

/**
 * 顶部「待取货架速览条」：本地存在 READY_FOR_PICKUP 待取包裹时展示，
 * 先看货架号拿包裹，再一键直达对应 App 身份码出库；点击条目即勾选已取。
 */
@Composable
private fun PendingShelfStrip(
    pending: List<ParcelRecord>,
    onPickedUp: (String) -> Unit
) {
    val sorted = remember(pending) {
        pending.sortedWith(
            compareByDescending<ParcelRecord> { it.arrivedAt ?: 0L }
                .thenByDescending { it.updatedAt }
        )
    }
    AppCard(contentPadding = 12.dp) {
        Column(Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconBadge(icon = Icons.Outlined.LocalShipping, color = TealPrimary, size = 28.dp)
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "待取货架速览",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "到驿站先看货架号拿包裹，再一键直达 App 身份码",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Text(
                    text = "${pending.size} 件",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold
                )
            }
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                sorted.forEach { record ->
                    PendingShelfItem(record = record, onPickedUp = { onPickedUp(record.id) })
                }
            }
        }
    }
}

@Composable
private fun PendingShelfItem(
    record: ParcelRecord,
    onPickedUp: () -> Unit
) {
    val shape = RoundedCornerShape(14.dp)
    Column(
        modifier = Modifier
            .width(152.dp)
            .clip(shape)
            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.10f))
            .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.22f), shape)
            .clickable(onClick = onPickedUp)
            .padding(horizontal = 10.dp, vertical = 8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = record.stationName?.takeIf { it.isNotBlank() } ?: "驿站待识别",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(4.dp))
            Icon(
                imageVector = Icons.Filled.CheckCircle,
                contentDescription = "勾选已取",
                tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.7f),
                modifier = Modifier.size(16.dp)
            )
        }
        Spacer(Modifier.height(2.dp))
        Text(
            text = record.pickupCode?.takeIf { it.isNotBlank() } ?: "取件码待补",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = "点击勾选已取",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/**
 * 「全屏查看 / 登录」弹窗：纯白底 + 同 Cookie 会话的独立 WebView。
 *
 * 用于淘宝 / 拼多多在完整视口下完成验证码、滑块与登录；关闭后调用方刷新同屏 WebView
 * 以复用刚写入的登录 Cookie。独立 [ParcelIdentityWebHandle] 避免覆盖同屏 WebView 的句柄。
 */
@Composable
private fun ParcelIdentityFullscreenDialog(
    providerKey: String,
    provider: ParcelProviderRule,
    onPageStableText: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val isPdd = providerKey == ParcelIdentityWebPolicy.PROVIDER_PDD
    val title = if (isPdd) "多多驿站" else "淘宝 / 菜鸟驿站"
    val handle = remember(provider.key, provider.entryUrl) { ParcelIdentityWebHandle() }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.White)
                .systemBarsPadding()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color.White)
                    .padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "$title · 全屏登录",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(0xFF111827)
                    )
                    Text(
                        text = "完成验证码 / 滑块 / 登录后点「收起」返回双码同屏",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFF6B7280)
                    )
                }
                TextButton(onClick = onDismiss) {
                    Text(
                        text = "收起",
                        style = MaterialTheme.typography.labelLarge,
                        color = Color(0xFF0F766E),
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
            ParcelIdentityWebView(
                provider = provider,
                reloadKey = 0,
                handle = handle,
                onPageStableText = onPageStableText,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .background(Color.White)
            )
        }
    }
}

@Composable
private fun IdentityCardAction(text: String, onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary
        )
    }
}

internal fun Context.findActivity(): Activity? {
    var current: Context? = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return null
}
