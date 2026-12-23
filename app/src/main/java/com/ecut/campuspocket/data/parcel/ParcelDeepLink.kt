package com.ecut.campuspocket.data.parcel

import com.ecut.campuspocket.navigation.Routes

/**
 * `campuspocket://parcel/...` 深链解析（纯字符串实现，便于 JVM 单测）。
 *
 * - `campuspocket://parcel/home` → 快递主页
 * - `campuspocket://parcel/codes` → 双平台亮码页
 * - `campuspocket://parcel/codes?provider=pdd` → 亮码页并优先展示拼多多
 */
object ParcelDeepLink {

    const val SCHEME = "campuspocket"
    const val HOST = "parcel"

    fun routeFor(url: String?): String? {
        val raw = url?.trim().orEmpty()
        if (raw.isEmpty()) return null
        val prefix = "$SCHEME://$HOST"
        if (!raw.lowercase().startsWith(prefix)) return null
        val rest = raw.substring(prefix.length).substringBefore('#')
        val path = rest.substringBefore('?').trim('/').lowercase()
        val query = rest.substringAfter('?', "")
        return when (path) {
            "", "home" -> Routes.PARCEL_HOME
            "codes" -> {
                val provider = query.split('&')
                    .firstOrNull { it.startsWith("provider=", ignoreCase = true) }
                    ?.substringAfter('=')
                    ?.trim()
                    ?.lowercase()
                    ?.takeIf { it.isNotEmpty() }
                if (provider == null) Routes.PARCEL_CODES else Routes.PARCEL_CODES + "?focus=" + provider
            }
            else -> null
        }
    }
}
