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
import com.ecut.campuspocket.data.AppPreferences
import com.ecut.campuspocket.data.location.DeviceLocationProvider
import com.ecut.campuspocket.data.location.toWeatherLocation
import com.ecut.campuspocket.data.remote.weather.WeatherClient
import com.ecut.campuspocket.data.remote.weather.WeatherLocation
import com.ecut.campuspocket.data.remote.weather.WeatherRepository
import com.ecut.campuspocket.data.remote.weather.WeatherSnapshot
import com.ecut.campuspocket.ui.components.WeatherAtmosphereState
import kotlinx.coroutines.launch

/**
 * 天气页状态机（缓存先行 / Stale-While-Revalidate）。
 *
 * 行为约定：
 * 1. `init` 里立刻读一次本地缓存并把 [snapshot] 填上 → 首帧就有内容，不白屏；
 * 2. 随后发起网络刷新，新数据回来**平滑覆盖**同一份 [snapshot]，
 *    UI 不会出现「先有后无」的闪烁；
 * 3. 三层全挂 / 无网时保留缓存并置 [isStale]，界面继续展示上次数据，
 *    [lastUpdatedAt] 如实反映数据实际更新时间；
 * 4. 只有「三层全挂 + 本地无任何缓存」时才会出现 `snapshot == null`。
 */
class WeatherViewModel(
    private val client: WeatherClient,
    private val locationProvider: DeviceLocationProvider,
    private val preferences: AppPreferences
) : ViewModel() {

    var snapshot by mutableStateOf<WeatherSnapshot?>(null)
        private set

    var isLoading by mutableStateOf(false)
        private set

    var message by mutableStateOf<String?>(null)
        private set

    /** true 表示当前展示的是缓存兜底数据（三层全挂或尚未刷新成功）。 */
    var isStale by mutableStateOf(false)
        private set

    /** 数据自身最后更新时间（毫秒），缓存兜底时**不会被改成 now**。 */
    var lastUpdatedAt by mutableStateOf(0L)
        private set

    /** null 表示跟随设备定位；非 null 是用户手动选择的校区。 */
    var locationOverride by mutableStateOf<WeatherLocation?>(null)
        private set

    private var lastSuccessAt = 0L

    init {
        // 恢复上次手动选择的校区；默认跟随设备定位。
        locationOverride = locationForKey(preferences.weatherLocation)

        // ① 缓存先行：同步把上次的实况铺到界面上（不联网、不等待）。
        //    这里用默认校区读一次缓存，定位成功后 refreshWithLocation 会再覆盖。
        primeFromCache(locationOverride ?: WeatherClient.GUANGLAN)

        // ② 紧接着发起真实刷新。
        refreshWithDeviceLocation()
    }

    /**
     * 从本地缓存预热界面。
     *
     * 失败（无缓存 / 脏数据）就什么都不做，让 UI 继续显示「获取中…」。
     */
    private fun primeFromCache(location: WeatherLocation) {
        val cached = runCatching { client.cachedSnapshot(location) }.getOrNull() ?: return
        snapshot = cached
        lastUpdatedAt = cached.fetchedAt
        isStale = true
        cached.now?.weatherCode?.let { WeatherAtmosphereState.update(it) }
    }

    fun refreshIfStale(maxAgeMillis: Long = 20 * 60 * 1000L) {
        if (isLoading) return
        if (snapshot != null && System.currentTimeMillis() - lastSuccessAt < maxAgeMillis) return
        refreshWithDeviceLocation()
    }

    /** 手动刷新也优先使用当前选中的位置。 */
    fun refresh() {
        refreshWithDeviceLocation()
    }

    fun selectLocation(location: WeatherLocation?) {
        locationOverride = location
        preferences.weatherLocation = keyForLocation(location)
        if (location != null) {
            // 切校区时立刻把该位置的缓存铺上，避免切到另一个校区先空白一屏。
            primeFromCache(location)
            refreshWithLocation(location)
        } else {
            refreshWithDeviceLocation()
        }
    }

    /**
     * 请求一次设备位置后刷新天气。
     *
     * 权限被拒绝或定位失败时，天气管线会退回按 IP 定位 / 校区已知站号，
     * 不会让天气卡片变成空白。
     */
    fun refreshWithDeviceLocation() {
        if (isLoading) return
        val override = locationOverride
        if (override != null) {
            refreshWithLocation(override)
            return
        }
        viewModelScope.launch {
            isLoading = true
            val location = runCatching { locationProvider.currentLocation() }.getOrNull()
            val target = location?.toWeatherLocation() ?: WeatherClient.GUANGLAN
            applyRefresh(target)
            isLoading = false
        }
    }

    private fun refreshWithLocation(location: WeatherLocation) {
        if (isLoading) return
        viewModelScope.launch {
            isLoading = true
            applyRefresh(location)
            isLoading = false
        }
    }

    /**
     * 执行一次「缓存先行 + 后台刷新」，并把结果平滑落到状态上。
     *
     * `onSnapshot` 会被调用多次（缓存 → 网络），每次都覆盖同一份 [snapshot]，
     * 因此界面只会「从旧数据平滑换成新数据」，不会闪空。
     */
    private suspend fun applyRefresh(location: WeatherLocation) {
        var networkApplied = false
        val result = runCatching {
            client.load(location) { incoming ->
                snapshot = incoming
                lastUpdatedAt = incoming.fetchedAt
                isStale = incoming.isStale
                if (!incoming.isStale) {
                    networkApplied = true
                    lastSuccessAt = System.currentTimeMillis()
                }
                incoming.now?.weatherCode?.let { WeatherAtmosphereState.update(it) }
            }
        }.getOrNull()

        when {
            result != null && networkApplied -> {
                message = null
            }
            // 三层全挂但有缓存：保留界面，只标注陈旧与最后更新时间。
            result != null -> {
                isStale = true
                message = "网络不佳，正在显示 ${formatStaleHint(lastUpdatedAt)} 的天气"
            }
            // 三层全挂且无任何缓存：这时才允许提示不可用。
            else -> {
                isStale = true
                message = snapshot?.let {
                    "网络不佳，正在显示 ${formatStaleHint(lastUpdatedAt)} 的天气"
                } ?: "天气服务暂不可用"
            }
        }
    }

    private fun formatStaleHint(fetchedAt: Long): String {
        if (fetchedAt <= 0L) return "上次"
        val minutes = (System.currentTimeMillis() - fetchedAt) / 60000L
        return when {
            minutes <= 1L -> "刚刚"
            minutes < 60L -> "$minutes 分钟前"
            else -> "${minutes / 60L} 小时前"
        }
    }

    private fun locationForKey(key: String): WeatherLocation? = when (key) {
        "guanglan" -> WeatherClient.GUANGLAN
        "qinglan" -> WeatherClient.QINGLAN
        "fuzhou" -> WeatherClient.FUZHOU
        else -> null
    }

    private fun keyForLocation(location: WeatherLocation?): String = when (location) {
        WeatherClient.GUANGLAN -> "guanglan"
        WeatherClient.QINGLAN -> "qinglan"
        WeatherClient.FUZHOU -> "fuzhou"
        else -> "device"
    }

    companion object {
        /** 预报线节流窗口（与 WeatherRepository 保持一致）。 */
        val FORECAST_REFRESH_INTERVAL_MILLIS
            get() = WeatherRepository.FORECAST_REFRESH_INTERVAL_MILLIS

        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                WeatherViewModel(
                    client = AppContainer.weatherClient,
                    locationProvider = AppContainer.deviceLocationProvider,
                    preferences = AppContainer.preferences
                )
            }
        }
    }
}
