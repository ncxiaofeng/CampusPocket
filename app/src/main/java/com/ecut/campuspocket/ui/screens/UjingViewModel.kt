package com.ecut.campuspocket.ui.screens

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.ecut.campuspocket.AppContainer
import com.ecut.campuspocket.data.location.CoordinateConverter
import com.ecut.campuspocket.data.location.DeviceLocationProvider
import com.ecut.campuspocket.data.remote.ujing.UJING_CAMPUSES
import com.ecut.campuspocket.data.remote.ujing.UjingCampus
import com.ecut.campuspocket.data.remote.ujing.UjingOrder
import com.ecut.campuspocket.data.remote.ujing.UjingProgramInfo
import com.ecut.campuspocket.data.remote.ujing.UjingStore
import com.ecut.campuspocket.data.remote.ujing.UjingStoreInfo
import com.ecut.campuspocket.data.remote.ujing.UjingStoreRef
import com.ecut.campuspocket.data.repository.UjingRepository
import com.ecut.campuspocket.network.SessionExpiredException
import kotlinx.coroutines.launch

class UjingViewModel(
    private val repository: UjingRepository,
    private val locationProvider: DeviceLocationProvider
) : ViewModel() {

    var hasSession by mutableStateOf(false)
        private set

    var needsLogin by mutableStateOf(false)
        private set

    var isBusy by mutableStateOf(false)
        private set

    var isStoreLoading by mutableStateOf(false)
        private set

    var message by mutableStateOf<String?>(null)
        private set

    val campuses: List<UjingCampus> = UJING_CAMPUSES

    var selectedCampus by mutableStateOf(UJING_CAMPUSES.first())
        private set

    /** 是否使用设备实际坐标查询附近洗衣房；手动切换校区后自动关闭。 */
    var usingDeviceLocation by mutableStateOf(false)
        private set

    /** 顶部栏/校区选择器显示的定位来源。 */
    val locationLabel: String
        get() = if (usingDeviceLocation) "当前位置" else selectedCampus.name

    var stores by mutableStateOf<List<UjingStore>>(emptyList())
        private set

    var selectedStore by mutableStateOf<UjingStore?>(null)
        private set

    var storeInfo by mutableStateOf<UjingStoreInfo?>(null)
        private set

    var programInfo by mutableStateOf<UjingProgramInfo?>(null)
        private set

    var waitMinutes by mutableStateOf<Int?>(null)
        private set

    var runningOrders by mutableStateOf<List<UjingOrder>>(emptyList())
        private set

    var historyOrders by mutableStateOf<List<UjingOrder>>(emptyList())
        private set

    var recentStores by mutableStateOf<List<UjingStoreRef>>(emptyList())
        private set

    /** 首页卡片展示用的常用洗衣房实时空闲状态（优先取最近使用楼栋，否则取附近最近一家）。 */
    val homeStoreInfo: UjingStoreInfo?
        get() = storeInfo

    val homeWaitMinutes: Int?
        get() = waitMinutes

    init {
        viewModelScope.launch {
            hasSession = repository.hasSession()
            // 如果天气页已经授权过定位，U净默认直接按当前位置查楼栋。
            usingDeviceLocation = locationProvider.hasPermission()
            if (hasSession) refresh()
        }
    }

    /** 从官方网页登录页返回后检查新保存的会话并自动加载数据。 */
    fun syncSessionOnResume() {
        if (isBusy) return
        viewModelScope.launch {
            val nowHasSession = repository.hasSession()
            if (nowHasSession && (!hasSession || needsLogin || stores.isEmpty())) {
                hasSession = true
                needsLogin = false
                usingDeviceLocation = locationProvider.hasPermission()
                refresh()
            }
        }
    }

    fun sendCaptcha(mobile: String) {
        if (mobile.length != 11 || !mobile.all { it.isDigit() }) {
            message = "请输入 11 位手机号"
            return
        }
        if (isBusy) return
        viewModelScope.launch {
            isBusy = true
            message = null
            runCatching { repository.sendCaptcha(mobile) }
                .onSuccess { message = "验证码已发送" }
                .onFailure { message = it.message ?: "验证码发送失败" }
            isBusy = false
        }
    }

    fun login(mobile: String, captcha: String) {
        if (mobile.length != 11 || !mobile.all { it.isDigit() }) {
            message = "请输入 11 位手机号"
            return
        }
        if (captcha.isBlank()) {
            message = "请输入验证码"
            return
        }
        if (isBusy) return
        viewModelScope.launch {
            isBusy = true
            message = null
            runCatching { repository.login(mobile, captcha) }
                .onSuccess {
                    hasSession = true
                    needsLogin = false
                    // 先释放 isBusy，refresh() 会检查它。
                    isBusy = false
                    refresh()
                    return@launch
                }
                .onFailure {
                    message = it.message ?: "登录失败"
                    hasSession = false
                }
            isBusy = false
        }
    }

    fun selectRecentStore(ref: UjingStoreRef) {
        selectStore(
            UjingStore(
                id = ref.storeId,
                name = ref.storeName,
                distanceKm = 0.0,
                deviceNum = 0,
                serviceSubjectName = "",
                address = "",
                latitude = 0.0,
                longitude = 0.0,
                washerCount = 0,
                dryerCount = 0
            )
        )
    }

    fun selectCampus(campus: UjingCampus) {
        if (campus.name == selectedCampus.name && !usingDeviceLocation) return
        usingDeviceLocation = false
        selectedCampus = campus
        selectedStore = null
        storeInfo = null
        programInfo = null
        waitMinutes = null
        refresh()
    }

    /** 使用设备实际位置查询附近洗衣房（需要定位权限）。 */
    fun useCurrentLocation() {
        if (usingDeviceLocation && !isBusy) return
        usingDeviceLocation = true
        selectedStore = null
        storeInfo = null
        programInfo = null
        waitMinutes = null
        refresh()
    }

    fun reportLocationDenied() {
        usingDeviceLocation = false
        message = "未授予定位权限，继续使用${selectedCampus.name}"
    }

    fun refresh() {
        if (isBusy) return
        viewModelScope.launch {
            isBusy = true
            message = null
            try {
                val deviceLocation = if (usingDeviceLocation) {
                    locationProvider.currentLocation(
                        maxAgeMs = 60_000L,
                        maxAcceptableAccuracyMeters = 80f
                    )
                } else {
                    null
                }
                if (usingDeviceLocation && deviceLocation == null) {
                    // 权限被撤销或系统没有可用定位时，回到当前选中的校区。
                    usingDeviceLocation = false
                    message = "定位失败，已回退到${selectedCampus.name}"
                }
                // Android LocationManager 输出 WGS-84，U净后端按 GCJ-02（高德坐标）检索附近楼栋。
                val (queryLat, queryLng) = if (deviceLocation != null) {
                    CoordinateConverter.wgs84ToGcj02(
                        deviceLocation.latitude,
                        deviceLocation.longitude
                    )
                } else {
                    selectedCampus.latitude to selectedCampus.longitude
                }
                // 各自容错：附近洗衣房失败时仍然展示运行中订单与历史订单；仅会话过期才切回登录页。
                val errors = mutableListOf<String>()
                runningOrders = try {
                    repository.runningOrders()
                } catch (error: SessionExpiredException) {
                    throw error
                } catch (error: Exception) {
                    errors += "进行中订单：${error.message ?: "读取失败"}"
                    runningOrders
                }
                val fetchedStores = try {
                    repository.nearbyStores(queryLat, queryLng)
                } catch (error: SessionExpiredException) {
                    throw error
                } catch (error: Exception) {
                    errors += "附近洗衣房：${error.message ?: "读取失败"}"
                    null
                }
                if (fetchedStores != null) {
                    stores = fetchedStores
                    val target = selectedStore?.let { current ->
                        stores.firstOrNull { it.id == current.id } ?: current
                    } ?: stores.firstOrNull()
                    if (target != null) {
                        selectStore(target, refreshOrders = false)
                    } else {
                        selectedStore = null
                        storeInfo = null
                        programInfo = null
                        waitMinutes = null
                    }
                }
                val history = try {
                    repository.historyOrders()
                } catch (error: SessionExpiredException) {
                    throw error
                } catch (error: Exception) {
                    errors += "历史订单：${error.message ?: "读取失败"}"
                    historyOrders
                }
                historyOrders = history
                if (history.isNotEmpty()) {
                    recentStores = try {
                        repository.recentStores(history)
                    } catch (_: Exception) {
                        recentStores
                    }
                }
                if (errors.isNotEmpty()) {
                    message = errors.joinToString("；")
                }
                hasSession = true
                needsLogin = false
            } catch (error: SessionExpiredException) {
                needsLogin = true
                hasSession = false
                message = "U净登录已过期，请重新登录"
            } catch (error: Exception) {
                message = error.message ?: "U净数据加载失败"
            } finally {
                isBusy = false
            }
        }
    }

    private var runningRefreshInFlight = false
    private var lastHomeStoreRefreshAt = 0L

    /** 仅静默刷新正在使用的订单，供首页与 U净页定时更新剩余时间。 */
    fun refreshRunningOrdersSilently() {
        if (runningRefreshInFlight) return
        viewModelScope.launch {
            runningRefreshInFlight = true
            try {
                val active = repository.hasSession()
                hasSession = active
                if (!active) {
                    runningOrders = emptyList()
                    return@launch
                }
                runningOrders = repository.runningOrders()
                needsLogin = false
            } catch (_: SessionExpiredException) {
                needsLogin = true
                hasSession = false
                runningOrders = emptyList()
            } catch (_: Exception) {
                // 静默轮询不打断用户当前页面
            } finally {
                runningRefreshInFlight = false
            }
        }
    }

    /**
     * 首页宿舍生活卡片专用：静默同步 U净 进行中订单 + 常用洗衣房设备空闲状态。
     * 优先使用用户历史订单反查到的“最近使用”楼栋（如 16栋-1），无历史时回退当前位置/校区最近一家。
     */
    fun refreshHomeSummarySilently(forceStore: Boolean = false) {
        if (runningRefreshInFlight) return
        viewModelScope.launch {
            runningRefreshInFlight = true
            try {
                val active = repository.hasSession()
                hasSession = active
                if (!active) {
                    runningOrders = emptyList()
                    return@launch
                }
                runningOrders = runCatching { repository.runningOrders() }
                    .onFailure { if (it is SessionExpiredException) throw it }
                    .getOrDefault(runningOrders)
                needsLogin = false

                val now = System.currentTimeMillis()
                if (!forceStore && storeInfo != null && now - lastHomeStoreRefreshAt < 45_000L) {
                    return@launch
                }

                var targetStoreId = recentStores.firstOrNull()?.storeId ?: selectedStore?.id
                if (targetStoreId.isNullOrBlank()) {
                    val history = runCatching { repository.historyOrders(limit = 5) }
                        .onFailure { if (it is SessionExpiredException) throw it }
                        .getOrDefault(emptyList())
                    if (history.isNotEmpty()) {
                        historyOrders = history
                        val refs = runCatching { repository.recentStores(history) }.getOrDefault(emptyList())
                        if (refs.isNotEmpty()) {
                            recentStores = refs
                            targetStoreId = refs.first().storeId
                        }
                    }
                }
                if (targetStoreId.isNullOrBlank()) {
                    val loc = if (locationProvider.hasPermission()) {
                        locationProvider.currentLocation(maxAgeMs = 120_000L, maxAcceptableAccuracyMeters = 120f)
                    } else null
                    val (lat, lng) = if (loc != null) {
                        CoordinateConverter.wgs84ToGcj02(loc.latitude, loc.longitude)
                    } else {
                        selectedCampus.latitude to selectedCampus.longitude
                    }
                    val near = runCatching { repository.nearbyStores(lat, lng) }.getOrDefault(emptyList())
                    if (near.isNotEmpty()) {
                        stores = near
                        targetStoreId = near.first().id
                    }
                }
                if (!targetStoreId.isNullOrBlank()) {
                    val info = runCatching { repository.storeInfo(targetStoreId) }
                        .onFailure { if (it is SessionExpiredException) throw it }
                        .getOrNull()
                    if (info != null) {
                        storeInfo = info
                        lastHomeStoreRefreshAt = now
                        val primaryTag = info.devices.firstOrNull { it.deviceTypeId == 2 }
                            ?: info.devices.firstOrNull()
                        if (primaryTag != null) {
                            waitMinutes = runCatching {
                                repository.waitTime(targetStoreId, primaryTag.deviceTypeId)
                            }.getOrNull()
                        }
                    }
                }
            } catch (_: SessionExpiredException) {
                needsLogin = true
                hasSession = false
                runningOrders = emptyList()
            } catch (_: Exception) {
                // 首页静默刷新不弹错误打断用户
            } finally {
                runningRefreshInFlight = false
            }
        }
    }

    fun selectStore(store: UjingStore, refreshOrders: Boolean = true) {
        selectedStore = store
        viewModelScope.launch {
            isStoreLoading = true
            try {
                val info = repository.storeInfo(store.id)
                storeInfo = info
                val tag = info.devices.firstOrNull { it.deviceTypeId == 2 }
                    ?: info.devices.firstOrNull()
                if (tag != null) {
                    loadProgramsInternal(store.id, tag.deviceTypeId)
                } else {
                    programInfo = null
                    waitMinutes = null
                }
                if (refreshOrders) {
                    runningOrders = repository.runningOrders()
                    historyOrders = repository.historyOrders()
                }
            } catch (error: SessionExpiredException) {
                needsLogin = true
                hasSession = false
                message = "U净登录已过期，请重新登录"
            } catch (error: Exception) {
                message = error.message ?: "洗衣房数据加载失败"
            } finally {
                isStoreLoading = false
            }
        }
    }

    fun loadPrograms(deviceTypeId: Int) {
        val store = selectedStore ?: return
        viewModelScope.launch {
            try {
                loadProgramsInternal(store.id, deviceTypeId)
            } catch (error: Exception) {
                message = error.message ?: "洗护程序加载失败"
            }
        }
    }

    private suspend fun loadProgramsInternal(storeId: String, deviceTypeId: Int) {
        programInfo = repository.programInfo(storeId, deviceTypeId)
        waitMinutes = runCatching {
            repository.waitTime(storeId, deviceTypeId)
        }.getOrNull()
    }

    fun logout() {
        viewModelScope.launch {
            repository.logout()
            hasSession = false
            stores = emptyList()
            selectedStore = null
            storeInfo = null
            programInfo = null
            waitMinutes = null
            runningOrders = emptyList()
            historyOrders = emptyList()
            recentStores = emptyList()
            message = null
        }
    }

    fun clearMessage() {
        message = null
    }

    companion object {
        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                UjingViewModel(
                    repository = AppContainer.ujingRepository,
                    locationProvider = AppContainer.deviceLocationProvider
                )
            }
        }
    }
}
