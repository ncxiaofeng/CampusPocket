package com.ecut.campuspocket.data.remote.weather

import android.location.Geocoder

/**
 * nmc.cn 的一个观测站/预报页条目。
 *
 * `/rest/province/{code}` 返回的每个条目就形如
 * `{"code":"JmxCz","province":"江西省","city":"南昌","url":"/publish/forecast/AJX/nanchang.html"}`。
 */
data class NmcStation(
    val code: String,
    val province: String,
    val city: String,
    val url: String
)

/** nmc.cn 的省级行政区条目（`/rest/province`）。 */
data class NmcProvince(
    val code: String,
    val name: String,
    val url: String
)

/**
 * 反地理编码结果（只保留定位站号需要的粒度）。
 */
data class ReverseGeocodeResult(
    val province: String,
    val city: String,
    val district: String
) {
    /** 区县优先、市次之：`广兰大道` 这类地址先按区县匹配，匹配不到再退回市。 */
    val preferredNames: List<String>
        get() = listOf(district, city, province)
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()

    val isUsable: Boolean get() = preferredNames.isNotEmpty()
}

/**
 * Android [Geocoder] 的薄包装。
 *
 * 抽成接口是为了：
 * 1. 单元测试可以注入固定返回值（Geocoder 在 JVM 单测里不可用）；
 * 2. 无网络/无权限/无该 API 时的失败被收敛成 `null`，不会抛出到天气管线。
 */
interface NmcGeocoder {
    suspend fun reverse(latitude: Double, longitude: Double): ReverseGeocodeResult?

    companion object {
        /** 永不命中任何结果的空实现（无 Context / 单测场景）。 */
        val NONE: NmcGeocoder = object : NmcGeocoder {
            override suspend fun reverse(
                latitude: Double,
                longitude: Double
            ): ReverseGeocodeResult? = null
        }
    }
}

/**
 * 基于 Android [Geocoder] 的实现（API 33+ 用异步 `getFromLocation`，
 * 低版本回退到已废弃但可用的同步重载）。
 */
class AndroidNmcGeocoder(
    private val geocoderProvider: () -> Geocoder?
) : NmcGeocoder {

    /**
     * 反地理编码。
     *
     * `Geocoder.getFromLocation` 的同步重载在高版本被标记为 deprecated，
     * 但它仍是 minSdk 26 上唯一对所有机型都可用的通路（异步重载要 API 33）。
     * 因此保留并局部压制告警，而不是为少数机型写两套分叉逻辑。
     */
    @Suppress("DEPRECATION")
    override suspend fun reverse(
        latitude: Double,
        longitude: Double
    ): ReverseGeocodeResult? = kotlinx.coroutines.withContext(
        kotlinx.coroutines.Dispatchers.IO
    ) {
        val geocoder = runCatching { geocoderProvider() }.getOrNull() ?: return@withContext null
        if (!runCatching { Geocoder.isPresent() }.getOrDefault(false)) return@withContext null
        val address = runCatching {
            geocoder.getFromLocation(latitude, longitude, 1)?.firstOrNull()
        }.getOrNull() ?: return@withContext null
        ReverseGeocodeResult(
            province = address.adminArea.orEmpty(),
            city = address.locality ?: address.subAdminArea.orEmpty(),
            district = address.subLocality ?: address.locality.orEmpty()
        ).takeIf { it.isUsable }
    }
}
