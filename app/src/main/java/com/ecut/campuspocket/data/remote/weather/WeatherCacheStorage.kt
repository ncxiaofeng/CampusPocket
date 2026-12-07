package com.ecut.campuspocket.data.remote.weather

import android.content.Context

/**
 * 天气缓存的 Android 持久化实现。
 *
 * 单独用一个 SharedPreferences 文件（`campus_pocket_weather_cache`），
 * 不去挤占 [com.ecut.campuspocket.data.AppPreferences] 的主文件：
 * 天气缓存体积大、写入频繁（每次刷新一次），混在一起会拖慢所有设置读写。
 *
 * 写操作用 `apply()`（异步落盘、内存立即可见），
 * 保证「刷新完成 → 立刻切页面回来」也能读到最新值。
 */
internal class SharedPreferencesWeatherCacheStorage(
    context: Context
) : WeatherCacheStorage {

    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun read(key: String): String? = prefs.getString(key, null)

    override fun write(key: String, value: String) {
        prefs.edit().putString(key, value).apply()
    }

    override fun remove(key: String) {
        prefs.edit().remove(key).apply()
    }

    private companion object {
        const val PREFS_NAME = "campus_pocket_weather_cache"
    }
}
