package com.ecut.campuspocket.ui.screens

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.ecut.campuspocket.AppContainer
import com.ecut.campuspocket.data.notifications.ParcelLiveSync
import com.ecut.campuspocket.data.parcel.ParcelPlatform
import com.ecut.campuspocket.data.parcel.ParcelPreferences
import com.ecut.campuspocket.data.parcel.ParcelRawSource
import com.ecut.campuspocket.data.parcel.ParcelRecord
import com.ecut.campuspocket.data.parcel.ParcelRepository
import com.ecut.campuspocket.data.parcel.ParcelRules
import com.ecut.campuspocket.data.parcel.ParcelRulesConfig
import com.ecut.campuspocket.data.parcel.ParcelSmsScanner
import com.ecut.campuspocket.data.parcel.ParcelStationGroup
import com.ecut.campuspocket.data.parcel.ParcelStationGrouper
import com.ecut.campuspocket.data.parcel.PddOpenMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 快递取件页的 ViewModel：只做 Flow 聚合与仓库调用，分组等纯逻辑交给
 * [ParcelStationGrouper]，解析 / 合单 / 查单全部复用 [ParcelRepository]。
 */
class ParcelViewModel(
    private val repository: ParcelRepository,
    private val preferences: ParcelPreferences,
    private val context: Context
) : ViewModel() {

    private val rules: ParcelRules = ParcelRulesConfig.load(context, preferences.rulesOverrideJson)

    val pending: StateFlow<List<ParcelRecord>> = repository.observePendingPickup()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val inTransit: StateFlow<List<ParcelRecord>> = repository.observeInTransit()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val pickedUp: StateFlow<List<ParcelRecord>> = repository.observePickedUp()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** 待取包裹按物理驿站聚合（组内到达时间倒序、组间最近到达时间倒序）。 */
    val pendingGroups: StateFlow<List<ParcelStationGroup>> = pending
        .map { ParcelStationGrouper.group(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    var phoneTails by mutableStateOf(preferences.phoneTails)
        private set

    var stationAliases by mutableStateOf(preferences.stationAliases)
        private set

    var pddOpenMode by mutableStateOf(preferences.pddOpenMode)
        private set

    var taobaoWebMode by mutableStateOf(preferences.taobaoWebMode)
        private set

    fun carrierName(carrierCode: String?): String {
        val code = carrierCode?.trim().orEmpty()
        if (code.isEmpty()) return "承运商待识别"
        return rules.carrier(code)?.name?.takeIf { it.isNotBlank() } ?: code
    }

    fun h5FallbackUrl(record: ParcelRecord): String = repository.h5FallbackUrl(record)

    fun webQueryUrl(record: ParcelRecord, source: com.ecut.campuspocket.data.parcel.ParcelWebSource): String =
        repository.webQueryUrl(record, source)

    // ------------------------------------------------------------------
    // 输入 / 剪贴板 / 扫码 / 分享
    // ------------------------------------------------------------------

    /**
     * 万能输入：先按取件短信解析（支持一条文本多个取件码），解析不到再按单号添加在途记录。
     * 手动添加时自动关联默认手机后 4 位，并写入所选平台与代取备注。
     */
    fun submitInput(
        raw: String,
        platform: ParcelPlatform = ParcelPlatform.OTHER,
        note: String = "",
        source: ParcelRawSource = ParcelRawSource.MANUAL
    ) {
        val text = raw.trim()
        if (text.isEmpty()) {
            _message.value = "请先输入快递单号或粘贴取件短信"
            return
        }
        viewModelScope.launch {
            _busy.value = true
            try {
                val parsed = withContext(Dispatchers.IO) {
                    repository.ingestText(text, source)
                }
                if (parsed.isNotEmpty()) {
                    _message.value = "已识别 ${parsed.size} 条取件信息"
                    refreshLive()
                    return@launch
                }
                val added = withContext(Dispatchers.IO) {
                    repository.addManualTracking(
                        trackingNo = text,
                        phoneTail4 = preferences.phoneTails.firstOrNull(),
                        platform = platform,
                        note = note
                    )
                }
                _message.value = if (added != null) {
                    "已添加运单 ${added.trackingNo.orEmpty()}"
                } else {
                    "未识别到取件信息或有效单号"
                }
            } finally {
                _busy.value = false
            }
        }
    }

    /** 分享 / 剪贴板文本只做解析入库，不把纯文本误当单号。 */
    fun ingestText(raw: String, source: ParcelRawSource, silent: Boolean = false) {
        val text = raw.trim()
        if (text.isEmpty()) return
        viewModelScope.launch {
            val records = withContext(Dispatchers.IO) {
                repository.ingestText(text, source)
            }
            if (records.isNotEmpty()) {
                _message.value = "已识别 ${records.size} 条取件信息"
                refreshLive()
            } else if (!silent) {
                _message.value = "未识别到取件信息"
            }
        }
    }

    // ------------------------------------------------------------------
    // 短信扫描
    // ------------------------------------------------------------------

    fun scanSms() {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_SMS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            _message.value = "未授予短信权限，可改用通知监听或剪贴板识别"
            return
        }
        viewModelScope.launch {
            _busy.value = true
            try {
                val result = withContext(Dispatchers.IO) {
                    val scanner = ParcelSmsScanner(context) {
                        ParcelRulesConfig.load(context, preferences.rulesOverrideJson)
                    }
                    scanner.scanAndIngest(repository)
                }
                _message.value = if (result.first == 0) {
                    "近 14 天没有发现快递取件短信"
                } else {
                    "已扫描 ${result.first} 条快递短信，识别 ${result.second} 条取件信息"
                }
                if (result.second > 0) refreshLive()
            } finally {
                _busy.value = false
            }
        }
    }

    // ------------------------------------------------------------------
    // 查单 / 核销 / 归档
    // ------------------------------------------------------------------

    fun refreshAll() {
        viewModelScope.launch {
            _busy.value = true
            try {
                val success = withContext(Dispatchers.IO) {
                    repository.refreshAll(force = true)
                }
                _message.value = if (success > 0) {
                    "已刷新 $success 条物流轨迹"
                } else {
                    "暂无新的物流轨迹：可用「网页查单」查看百度快递 / 快递 100 真实页面并一键回填，或点「查单 API」配置快递鸟 / 阿里云"
                }
                refreshLive()
            } finally {
                _busy.value = false
            }
        }
    }

    fun syncParcel(id: String) {
        viewModelScope.launch {
            val updated = withContext(Dispatchers.IO) {
                repository.syncParcel(id, force = true)
            }
            _message.value = if (updated != null) {
                "已刷新物流轨迹"
            } else {
                "查单失败：可点「网页查单」看百度快递 / 快递 100 真实页面并一键回填，或在「API 密钥与外部增强」配置快递鸟 / 阿里云查单 API"
            }
            refreshLive()
        }
    }

    /**
     * 把内嵌网页提取出的真实轨迹回填到指定运单。
     * 成功时给出条数与状态提示；失败时温和提示可重试或配置 BYOK 接口。
     */
    fun applyWebTrackText(id: String, pageText: String) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                repository.applyWebTrackText(id, pageText)
            }
            if (result != null) {
                val readyHint = if (result.status == com.ecut.campuspocket.data.parcel.ParcelStatus.READY_FOR_PICKUP) {
                    "，已更新为待取"
                } else {
                    ""
                }
                _message.value = "已回填 ${result.tracks.size} 条网页轨迹$readyHint"
            } else {
                _message.value = "未在页面中提取到可信轨迹，请等页面加载完再点「提取轨迹到卡片」"
            }
            refreshLive()
        }
    }

    fun markPickedUp(id: String) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { repository.markPickedUp(id) }
            _message.value = "已核销"
            refreshLive()
        }
    }

    fun markStationPickedUp(stationName: String) {
        viewModelScope.launch {
            val count = withContext(Dispatchers.IO) {
                repository.markPickedUpByStation(stationName)
            }
            _message.value = if (count > 0) "已核销本站 $count 件" else "该驿站没有待取包裹"
            refreshLive()
        }
    }

    fun restoreFromPickedUp(id: String) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { repository.restoreFromPickedUp(id) }
            _message.value = "已恢复到待取"
            refreshLive()
        }
    }

    fun delete(id: String) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { repository.delete(id) }
            _message.value = "已删除"
            refreshLive()
        }
    }

    fun clearPickedUp() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { repository.clearPickedUp() }
            _message.value = "已清理已取归档"
        }
    }

    /** 手动补填取件码（帮室友代取）：补码后自动进入待取分组。 */
    fun setPickupCode(id: String, pickupCode: String) {
        val code = pickupCode.trim()
        if (code.isEmpty()) {
            _message.value = "请填写取件码"
            return
        }
        viewModelScope.launch {
            val updated = withContext(Dispatchers.IO) {
                repository.setPickupCode(id, code)
            }
            _message.value = if (updated != null) "已补填取件码 $code" else "补填失败"
            refreshLive()
        }
    }

    // ------------------------------------------------------------------
    // 设置（独立 SharedPreferences，不影响教务登录态）
    // ------------------------------------------------------------------

    fun addPhoneTail(raw: String) {
        phoneTails = preferences.addPhoneTail(raw)
        if (phoneTails.isEmpty()) _message.value = "请输入 4 位手机尾号"
    }

    fun removePhoneTail(raw: String) {
        phoneTails = preferences.removePhoneTail(raw)
    }

    fun addStationAlias(alias: String, canonical: String) {
        val updated = preferences.setStationAlias(alias, canonical)
        stationAliases = updated
        if (alias.isBlank() || canonical.isBlank()) _message.value = "别名与目标名称都不能为空"
    }

    fun removeStationAlias(alias: String) {
        stationAliases = preferences.removeStationAlias(alias)
    }

    fun changePddOpenMode(mode: PddOpenMode) {
        preferences.pddOpenMode = mode
        pddOpenMode = mode
    }

    fun changeTaobaoWebMode(webMode: Boolean) {
        preferences.taobaoWebMode = webMode
        taobaoWebMode = webMode
    }

    /** 首次切换到 Scheme 模式时提示「已启用一键直达」；返回 true 表示本次应提示。 */
    fun consumePddSchemeHint(): Boolean {
        if (preferences.pddSchemeHintShown) return false
        preferences.pddSchemeHintShown = true
        return true
    }

    fun clearMessage() {
        _message.value = null
    }

    private suspend fun refreshLive() {
        runCatching { ParcelLiveSync.refresh(context) }
    }

    companion object {
        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                ParcelViewModel(
                    repository = AppContainer.parcelRepository,
                    preferences = AppContainer.parcelPreferences,
                    context = AppContainer.applicationContext
                )
            }
        }
    }
}
