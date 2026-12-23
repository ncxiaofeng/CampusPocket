package com.ecut.campuspocket.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.LocalShipping
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Sms
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ecut.campuspocket.data.parcel.ParcelImportBus
import com.ecut.campuspocket.data.parcel.ParcelPlatform
import com.ecut.campuspocket.data.parcel.ParcelRawSource
import com.ecut.campuspocket.data.parcel.ParcelRecord
import com.ecut.campuspocket.data.parcel.ParcelStationGroup
import com.ecut.campuspocket.data.parcel.ParcelStationGrouper
import com.ecut.campuspocket.data.parcel.ParcelStatus
import com.ecut.campuspocket.data.parcel.ParcelWebSource
import com.ecut.campuspocket.service.ParcelNotificationListenerService
import com.ecut.campuspocket.ui.components.AppCard
import com.ecut.campuspocket.ui.components.ChoiceChip
import com.ecut.campuspocket.ui.components.IconBadge
import com.ecut.campuspocket.ui.components.ThinDivider
import com.ecut.campuspocket.ui.theme.CourseBlue
import com.ecut.campuspocket.ui.theme.CourseTeal
import com.ecut.campuspocket.ui.theme.ErrorRed
import com.ecut.campuspocket.ui.theme.TealPrimary
import io.github.g00fy2.quickie.QRResult
import io.github.g00fy2.quickie.ScanCustomCode
import io.github.g00fy2.quickie.config.BarcodeFormat
import io.github.g00fy2.quickie.config.ScannerConfig

/**
 * 快递取件聚合主页。
 *
 * 视觉严格复用现有液态玻璃体系：AppCard（渐变透光 + 1dp 对角高光描边）与
 * 统一的 20dp 横向留白 / 卡片间距节奏，不退回 Material 默认卡片。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ParcelScreen(
    onBack: () -> Unit,
    onOpenCodes: (String?) -> Unit,
    onOpenApiSettings: () -> Unit = {},
    viewModel: ParcelViewModel = viewModel(factory = ParcelViewModel.Factory)
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val pendingGroups by viewModel.pendingGroups.collectAsStateWithLifecycle()
    val inTransit by viewModel.inTransit.collectAsStateWithLifecycle()
    val pickedUp by viewModel.pickedUp.collectAsStateWithLifecycle()
    val busy by viewModel.busy.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()

    var input by rememberSaveable { mutableStateOf("") }
    var note by rememberSaveable { mutableStateOf("") }
    var platformName by rememberSaveable { mutableStateOf(ParcelPlatform.OTHER.name) }
    val platform = ParcelPlatform.fromStorage(platformName)
    var inTransitExpanded by rememberSaveable { mutableStateOf(false) }
    var pickedExpanded by rememberSaveable { mutableStateOf(false) }
    var expandedTrackIds by remember { mutableStateOf(setOf<String>()) }
    var showSettings by rememberSaveable { mutableStateOf(false) }
    var showSmsDenied by rememberSaveable { mutableStateOf(false) }
    var queryRecord by remember { mutableStateOf<ParcelRecord?>(null) }
    var pickupRecord by remember { mutableStateOf<ParcelRecord?>(null) }
    var notificationEnabled by remember {
        mutableStateOf(ParcelNotificationListenerService.isEnabled(context))
    }

    // 系统分享 / 深链导入的快递文本：一次性事件，消费即止。
    LaunchedEffect(Unit) {
        ParcelImportBus.events.collect { text ->
            input = text
            viewModel.submitInput(text, platform, note, ParcelRawSource.SHARE)
        }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        notificationEnabled = ParcelNotificationListenerService.isEnabled(context)
    }

    val scanner = rememberLauncherForActivityResult(ScanCustomCode()) { result ->
        when (result) {
            is QRResult.QRSuccess -> {
                val raw = result.content.rawValue.orEmpty().trim()
                if (raw.isBlank()) {
                    Toast.makeText(context, "条码内容为空", Toast.LENGTH_SHORT).show()
                } else {
                    input = raw
                    viewModel.submitInput(raw, platform, note, ParcelRawSource.MANUAL)
                }
            }
            is QRResult.QRError -> Toast.makeText(
                context,
                "扫码失败：${result.exception.localizedMessage ?: "请调整距离后重试"}",
                Toast.LENGTH_LONG
            ).show()
            QRResult.QRMissingPermission -> Toast.makeText(
                context,
                "需要相机权限才能扫码",
                Toast.LENGTH_LONG
            ).show()
            QRResult.QRUserCanceled -> Unit
        }
    }
    val cameraPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) scanner.launch(parcelScannerConfig()) else
            Toast.makeText(context, "需要相机权限才能扫码", Toast.LENGTH_LONG).show()
    }
    val smsPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) viewModel.scanSms() else showSmsDenied = true
    }

    fun launchScan() {
        if (context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            scanner.launch(parcelScannerConfig())
        } else {
            cameraPermission.launch(Manifest.permission.CAMERA)
        }
    }

    fun scanRecentSms() {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_SMS) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            viewModel.scanSms()
        } else {
            smsPermission.launch(Manifest.permission.READ_SMS)
        }
    }

    fun openNotificationSettings() {
        runCatching { context.startActivity(ParcelNotificationListenerService.settingsIntent(context)) }
            .onFailure { Toast.makeText(context, "无法打开通知使用权设置", Toast.LENGTH_SHORT).show() }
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
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center
            ) {
                TextButton(onClick = onBack, contentPadding = PaddingValues(0.dp)) {
                    Text("‹", fontSize = 28.sp, color = MaterialTheme.colorScheme.onSurface)
                }
            }
            Spacer(Modifier.width(4.dp))
            Column(Modifier.weight(1f)) {
                Text("快递取件", style = MaterialTheme.typography.titleLarge)
                Text(
                    text = "按驿站聚合 · 通知 / 短信 / 剪贴板 / 分享 多通道抓码",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            IconButton(onClick = { viewModel.refreshAll() }, enabled = !busy) {
                Icon(
                    imageVector = Icons.Outlined.Refresh,
                    contentDescription = "刷新",
                    tint = if (busy) MaterialTheme.colorScheme.onSurfaceVariant
                    else MaterialTheme.colorScheme.primary
                )
            }
        }

        if (message != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = message.orEmpty(),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f)
                )
                if (message.orEmpty().contains("查单") || message.orEmpty().contains("轨迹")) {
                    TextButton(
                        onClick = onOpenApiSettings,
                        contentPadding = PaddingValues(horizontal = 6.dp)
                    ) { Text("查单 API", style = MaterialTheme.typography.labelSmall) }
                }
                TextButton(
                    onClick = { viewModel.clearMessage() },
                    contentPadding = PaddingValues(horizontal = 6.dp)
                ) { Text("知道了", style = MaterialTheme.typography.labelSmall) }
            }
        }

        PullToRefreshBox(
            isRefreshing = busy,
            onRefresh = { viewModel.refreshAll() },
            modifier = Modifier.weight(1f)
        ) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                item(key = "parcel_input") {
                    ParcelInputCard(
                        input = input,
                        onInputChange = { input = it },
                        note = note,
                        onNoteChange = { note = it },
                        platform = platform,
                        onPlatformChange = { platformName = it.name },
                        busy = busy,
                        onPaste = {
                            val text = clipboard.getText()?.text?.trim().orEmpty()
                            if (text.isEmpty()) {
                                Toast.makeText(context, "剪贴板里没有文本", Toast.LENGTH_SHORT).show()
                            } else {
                                input = text
                                viewModel.submitInput(text, platform, note, ParcelRawSource.CLIPBOARD)
                            }
                        },
                        onScan = { launchScan() },
                        onSubmit = {
                            viewModel.submitInput(input, platform, note, ParcelRawSource.MANUAL)
                        }
                    )
                }

                item(key = "parcel_direct_codes") {
                    AppCard(
                        onClick = { onOpenCodes(null) },
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentPadding = 16.dp
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconBadge(
                                icon = Icons.Outlined.QrCodeScanner,
                                color = Color.White,
                                size = 38.dp
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = "直接亮双码",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onPrimary
                                )
                                Text(
                                    text = "淘宝 / 菜鸟 + 多多驿站 同屏亮码",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.82f)
                                )
                            }
                            Text(
                                text = "›",
                                fontSize = 26.sp,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                        }
                    }
                }

                item(key = "parcel_quick_actions") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        ParcelQuickAction(
                            modifier = Modifier.weight(1f),
                            title = "扫描近期短信",
                            subtitle = "近 14 天",
                            icon = Icons.Outlined.Sms,
                            onClick = { scanRecentSms() }
                        )
                        ParcelQuickAction(
                            modifier = Modifier.weight(1f),
                            title = "通知自动抓码",
                            subtitle = if (notificationEnabled) "已开启" else "未开启",
                            icon = Icons.Outlined.NotificationsActive,
                            onClick = { openNotificationSettings() }
                        )
                        ParcelQuickAction(
                            modifier = Modifier.weight(1f),
                            title = "快递设置",
                            subtitle = "尾号 / 别名 / 模式",
                            icon = Icons.Outlined.Settings,
                            onClick = { showSettings = true }
                        )
                    }
                }

                if (pendingGroups.isEmpty()) {
                    item(key = "parcel_empty") {
                        AppCard {
                            Column {
                                Text(
                                    text = "还没有待取包裹",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = "粘贴取件短信、扫快递条码，或在「通知自动抓码」里开启通知使用权，驿站短信会自动聚合到这里。",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                } else {
                    items(
                        items = pendingGroups,
                        key = { group -> "station_${group.stationName}" }
                    ) { group ->
                        StationGroupCard(
                            group = group,
                            carrierNameOf = viewModel::carrierName,
                            onPickedUp = { id -> viewModel.markPickedUp(id) },
                            onPickedUpAll = { viewModel.markStationPickedUp(group.stationName) },
                            onShowCodes = onOpenCodes
                        )
                    }
                }

                item(key = "parcel_in_transit_header") {
                    ParcelSectionHeader(
                        title = "在途 / 派送中",
                        count = inTransit.size,
                        expanded = inTransitExpanded,
                        onToggle = { inTransitExpanded = !inTransitExpanded }
                    )
                }
                if (inTransitExpanded) {
                    if (inTransit.isEmpty()) {
                        item(key = "parcel_in_transit_empty") {
                            Text(
                                text = "暂无在途包裹。手动添加单号后会自动查单同步轨迹。",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    } else {
                        items(items = inTransit, key = { record -> "transit_${record.id}" }) { record ->
                            InTransitCard(
                                record = record,
                                carrierName = viewModel.carrierName(record.carrierCode),
                                expanded = record.id in expandedTrackIds,
                                onToggleTracks = {
                                    expandedTrackIds = if (record.id in expandedTrackIds) {
                                        expandedTrackIds - record.id
                                    } else {
                                        expandedTrackIds + record.id
                                    }
                                },
                                onSync = { viewModel.syncParcel(record.id) },
                                onQueryH5 = { queryRecord = record },
                                onEditPickupCode = { pickupRecord = record }
                            )
                        }
                    }
                }

                item(key = "parcel_picked_header") {
                    ParcelSectionHeader(
                        title = "已取归档",
                        count = pickedUp.size,
                        expanded = pickedExpanded,
                        onToggle = { pickedExpanded = !pickedExpanded }
                    )
                }
                if (pickedExpanded) {
                    if (pickedUp.isNotEmpty()) {
                        item(key = "parcel_picked_clear") {
                            TextButton(
                                onClick = { viewModel.clearPickedUp() },
                                contentPadding = PaddingValues(horizontal = 4.dp)
                            ) {
                                Text(
                                    text = "清理全部已取归档",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = ErrorRed
                                )
                            }
                        }
                    }
                    if (pickedUp.isEmpty()) {
                        item(key = "parcel_picked_empty") {
                            Text(
                                text = "暂无已取记录",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    } else {
                        items(items = pickedUp, key = { record -> "picked_${record.id}" }) { record ->
                            PickedUpRow(
                                record = record,
                                carrierName = viewModel.carrierName(record.carrierCode),
                                onRestore = { viewModel.restoreFromPickedUp(record.id) },
                                onDelete = { viewModel.delete(record.id) }
                            )
                        }
                    }
                }
            }
        }
    }

    if (showSettings) {
        ParcelSettingsDialog(
            phoneTails = viewModel.phoneTails,
            stationAliases = viewModel.stationAliases,
            pddMode = viewModel.pddOpenMode,
            onAddPhoneTail = { viewModel.addPhoneTail(it) },
            onRemovePhoneTail = { viewModel.removePhoneTail(it) },
            onAddAlias = { alias, canonical -> viewModel.addStationAlias(alias, canonical) },
            onRemoveAlias = { viewModel.removeStationAlias(it) },
            onPddModeChange = { mode ->
                viewModel.changePddOpenMode(mode)
                if (mode == com.ecut.campuspocket.data.parcel.PddOpenMode.SCHEME &&
                    viewModel.consumePddSchemeHint()
                ) {
                    Toast.makeText(
                        context,
                        "已启用官方 App 一键直达；网页版（实验性）仅作备用",
                        Toast.LENGTH_LONG
                    ).show()
                }
            },
            onOpenApiSettings = {
                showSettings = false
                onOpenApiSettings()
            },
            onDismiss = { showSettings = false }
        )
    }

    if (showSmsDenied) {
        SmsDeniedDialog(
            onOpenNotificationSettings = {
                showSmsDenied = false
                openNotificationSettings()
            },
            onDismiss = { showSmsDenied = false }
        )
    }

    queryRecord?.let { record ->
        H5QueryDialog(
            title = record.trackingNo?.takeIf { it.isNotBlank() } ?: "物流轨迹",
            baiduUrl = viewModel.webQueryUrl(record, ParcelWebSource.BAIDU),
            kuaidi100Url = viewModel.webQueryUrl(record, ParcelWebSource.KUAIDI100),
            onExtracted = { pageText -> viewModel.applyWebTrackText(record.id, pageText) },
            onDismiss = { queryRecord = null }
        )
    }

    pickupRecord?.let { record ->
        PickupCodeDialog(
            initialCode = record.pickupCode.orEmpty(),
            onConfirm = { code ->
                viewModel.setPickupCode(record.id, code)
                pickupRecord = null
            },
            onDismiss = { pickupRecord = null }
        )
    }
}

/**
 * 首页紧凑液态玻璃待取提醒卡（仅有待取包裹时展示）。
 */
@Composable
fun ParcelHomeReminderCard(
    pending: List<ParcelRecord>,
    onOpenHome: () -> Unit,
    onOpenCodes: (String?) -> Unit,
    modifier: Modifier = Modifier
) {
    if (pending.isEmpty()) return
    val groups = remember(pending) { ParcelStationGrouper.group(pending) }
    val provider = groups.firstOrNull()?.let { ParcelStationGrouper.identityProviderFor(it) }
    val summary = remember(pending) { ParcelStationGrouper.reminderSummary(pending) }.orEmpty()
    AppCard(modifier = modifier, onClick = onOpenHome, contentPadding = 14.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBadge(icon = Icons.Outlined.LocalShipping, color = CourseBlue, size = 34.dp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = "待取 ${pending.size} 件快递",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = summary,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            TextButton(
                onClick = { onOpenCodes(provider) },
                contentPadding = PaddingValues(horizontal = 8.dp)
            ) {
                Text("亮码", style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@Composable
private fun ParcelInputCard(
    input: String,
    onInputChange: (String) -> Unit,
    note: String,
    onNoteChange: (String) -> Unit,
    platform: ParcelPlatform,
    onPlatformChange: (ParcelPlatform) -> Unit,
    busy: Boolean,
    onPaste: () -> Unit,
    onScan: () -> Unit,
    onSubmit: () -> Unit
) {
    AppCard(contentPadding = 14.dp) {
        Column(Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconBadge(icon = Icons.Outlined.LocalShipping, color = CourseBlue, size = 32.dp)
                Spacer(Modifier.width(9.dp))
                Column(Modifier.weight(1f)) {
                    Text("万能输入", style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = "输入单号或粘贴取件短信；自动关联默认手机后 4 位",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = input,
                onValueChange = onInputChange,
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("输入快递单号，或粘贴取件短信") },
                maxLines = 4,
                shape = RoundedCornerShape(16.dp)
            )
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = onPaste,
                    enabled = !busy,
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp)
                ) { Text("识别剪贴板", style = MaterialTheme.typography.labelMedium) }
                OutlinedButton(
                    onClick = onScan,
                    enabled = !busy,
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp)
                ) { Text("扫快递条码", style = MaterialTheme.typography.labelMedium) }
                Button(
                    onClick = onSubmit,
                    enabled = !busy && input.isNotBlank(),
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp)
                ) { Text(if (busy) "处理中" else "识别 / 添加", style = MaterialTheme.typography.labelMedium) }
            }
            Spacer(Modifier.height(10.dp))
            Text(
                text = "手动添加单号时可选电商平台与代取备注",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(4.dp))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(ParcelPlatform.entries) { item ->
                    ChoiceChip(
                        text = item.displayName,
                        selected = platform == item,
                        onClick = { onPlatformChange(item) }
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(
                value = note,
                onValueChange = onNoteChange,
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("代取备注（可选），如：帮室友带 3 号架") },
                singleLine = true,
                shape = RoundedCornerShape(16.dp)
            )
        }
    }
}

@Composable
private fun ParcelQuickAction(
    title: String,
    subtitle: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    AppCard(modifier = modifier, onClick = onClick, contentPadding = 10.dp) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            IconBadge(icon = icon, color = CourseBlue, size = 30.dp)
            Spacer(Modifier.height(5.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun StationGroupCard(
    group: ParcelStationGroup,
    carrierNameOf: (String?) -> String,
    onPickedUp: (String) -> Unit,
    onPickedUpAll: () -> Unit,
    onShowCodes: (String?) -> Unit
) {
    AppCard(contentPadding = 14.dp) {
        Column(Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconBadge(icon = Icons.Outlined.LocalShipping, color = CourseTeal, size = 34.dp)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = group.title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "勾选单件核销 · 右上角一键核销本站",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                TextButton(
                    onClick = onPickedUpAll,
                    contentPadding = PaddingValues(horizontal = 6.dp)
                ) {
                    Text(
                        text = "本站全部已取",
                        style = MaterialTheme.typography.labelSmall,
                        color = TealPrimary
                    )
                }
            }
            group.records.forEach { record ->
                ThinDivider(Modifier.padding(vertical = 8.dp))
                PendingParcelRow(
                    record = record,
                    carrierName = carrierNameOf(record.carrierCode),
                    onPickedUp = { onPickedUp(record.id) }
                )
            }
            Spacer(Modifier.height(8.dp))
            val provider = ParcelStationGrouper.identityProviderFor(group)
            val label = when (provider) {
                ParcelStationGrouper.PROVIDER_TAOBAO -> "出示身份码 · 淘宝 / 菜鸟码"
                ParcelStationGrouper.PROVIDER_PDD -> "出示身份码 · 多多码"
                else -> "出示身份码 · 双码页"
            }
            Button(
                onClick = { onShowCodes(provider) },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp)
            ) {
                Text(label, style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

@Composable
private fun PendingParcelRow(
    record: ParcelRecord,
    carrierName: String,
    onPickedUp: () -> Unit
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Checkbox(
            checked = false,
            onCheckedChange = { checked -> if (checked) onPickedUp() }
        )
        Column(Modifier.weight(1f)) {
            Text(
                text = record.pickupCode?.takeIf { it.isNotBlank() } ?: "取件码待补",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
            )
            Spacer(Modifier.height(3.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ParcelTag(record.platform.displayName, platformColor(record.platform))
                ParcelTag(carrierName, MaterialTheme.colorScheme.secondary)
                record.phoneTail4?.takeIf { it.isNotBlank() }?.let {
                    ParcelTag("尾号 $it", MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            record.note?.takeIf { it.isNotBlank() }?.let {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "备注：$it",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            record.stationRawName?.takeIf {
                it.isNotBlank() && it != record.stationName
            }?.let {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "原始：$it",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun InTransitCard(
    record: ParcelRecord,
    carrierName: String,
    expanded: Boolean,
    onToggleTracks: () -> Unit,
    onSync: () -> Unit,
    onQueryH5: () -> Unit,
    onEditPickupCode: () -> Unit
) {
    AppCard(contentPadding = 14.dp) {
        Column(Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = record.trackingNo?.takeIf { it.isNotBlank() } ?: "单号待补",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(Modifier.height(3.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        ParcelTag(record.platform.displayName, platformColor(record.platform))
                        ParcelTag(carrierName, MaterialTheme.colorScheme.secondary)
                        ParcelTag(parcelStatusLabel(record.status), statusColor(record.status))
                    }
                    record.lastTrackSummary?.takeIf { it.isNotBlank() }?.let {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = it,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    record.phoneTail4?.takeIf { it.isNotBlank() }?.let {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = "收件手机尾号 $it",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                TextButton(
                    onClick = onSync,
                    contentPadding = PaddingValues(horizontal = 6.dp)
                ) { Text("刷新", style = MaterialTheme.typography.labelSmall) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                TextButton(
                    onClick = onToggleTracks,
                    contentPadding = PaddingValues(horizontal = 6.dp)
                ) {
                    Text(
                        text = if (expanded) "收起轨迹" else "展开轨迹",
                        style = MaterialTheme.typography.labelSmall
                    )
                }
                TextButton(
                    onClick = onQueryH5,
                    contentPadding = PaddingValues(horizontal = 6.dp)
                ) { Text("网页查单", style = MaterialTheme.typography.labelSmall) }
                TextButton(
                    onClick = onEditPickupCode,
                    contentPadding = PaddingValues(horizontal = 6.dp)
                ) { Text("补填取件码", style = MaterialTheme.typography.labelSmall) }
            }
            if (expanded) {
                Spacer(Modifier.height(2.dp))
                if (record.lastTracks.isEmpty()) {
                    Text(
                        text = "暂无轨迹，可点刷新或网页查单（百度 / 快递 100）",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        record.lastTracks.forEach { track ->
                            Text(
                                text = "· $track",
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
private fun PickedUpRow(
    record: ParcelRecord,
    carrierName: String,
    onRestore: () -> Unit,
    onDelete: () -> Unit
) {
    AppCard(contentPadding = 12.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = record.trackingNo?.takeIf { it.isNotBlank() }
                        ?: record.pickupCode?.takeIf { it.isNotBlank() }
                        ?: "已取包裹",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                val subtitle = listOfNotNull(
                    record.stationName?.takeIf { it.isNotBlank() },
                    record.pickupCode?.takeIf { it.isNotBlank() },
                    carrierName.takeIf { it.isNotBlank() }
                ).joinToString(" · ")
                if (subtitle.isNotBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            TextButton(
                onClick = onRestore,
                contentPadding = PaddingValues(horizontal = 6.dp)
            ) { Text("恢复", style = MaterialTheme.typography.labelSmall) }
            TextButton(
                onClick = onDelete,
                contentPadding = PaddingValues(horizontal = 6.dp)
            ) { Text("删除", style = MaterialTheme.typography.labelSmall, color = ErrorRed) }
        }
    }
}

@Composable
private fun ParcelSectionHeader(
    title: String,
    count: Int,
    expanded: Boolean,
    onToggle: () -> Unit
) {
    AppCard(onClick = onToggle, contentPadding = 14.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = "$count 件",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.weight(1f))
            Icon(
                imageVector = if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                contentDescription = if (expanded) "收起" else "展开",
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun ParcelTag(text: String, color: Color) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(color.copy(alpha = 0.16f))
            .padding(horizontal = 7.dp, vertical = 3.dp)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = color,
            maxLines = 1
        )
    }
}

private fun platformColor(platform: ParcelPlatform): Color = when (platform) {
    ParcelPlatform.TAOBAO_CAINIAO -> Color(0xFFFF6A00)
    ParcelPlatform.PDD -> Color(0xFFE02E24)
    ParcelPlatform.JD -> Color(0xFFE1251B)
    ParcelPlatform.DOUYIN -> Color(0xFF111827)
    ParcelPlatform.VIPSHOP -> Color(0xFFD81E8A)
    ParcelPlatform.OTHER -> Color(0xFF607D8B)
}

private fun statusColor(status: ParcelStatus): Color = when (status) {
    ParcelStatus.IN_TRANSIT -> Color(0xFF2563EB)
    ParcelStatus.OUT_FOR_DELIVERY -> Color(0xFFD97706)
    ParcelStatus.READY_FOR_PICKUP -> Color(0xFF0B7C74)
    ParcelStatus.PICKED_UP -> Color(0xFF6B7280)
}

private fun parcelStatusLabel(status: ParcelStatus): String = when (status) {
    ParcelStatus.IN_TRANSIT -> "在途"
    ParcelStatus.OUT_FOR_DELIVERY -> "派送中"
    ParcelStatus.READY_FOR_PICKUP -> "待取"
    ParcelStatus.PICKED_UP -> "已取"
}

private fun parcelScannerConfig(): ScannerConfig = ScannerConfig.build {
    setBarcodeFormats(
        listOf(
            BarcodeFormat.QR_CODE,
            BarcodeFormat.CODE_128,
            BarcodeFormat.CODE_39,
            BarcodeFormat.EAN_13
        )
    )
    setHapticSuccessFeedback(true)
    setShowTorchToggle(true)
    setShowCloseButton(true)
    setKeepScreenOn(true)
}
