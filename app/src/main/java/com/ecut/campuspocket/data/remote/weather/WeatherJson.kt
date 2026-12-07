package com.ecut.campuspocket.data.remote.weather

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject

/**
 * Gson 的轻量读取扩展。
 *
 * 三源 JSON 都同时存在「数字 / 字符串数字 / null / 缺失」四种形态
 * （典型如 nmc 的 `"temperature": "22"`、`"airpressure": 9999.0`），
 * 因此所有取值都走这组宽松 helper，缺测一律返回 null，绝不用 0 冒充。
 */
internal fun JsonObject.objOrNull(key: String): JsonObject? =
    get(key)?.takeIf { it.isJsonObject }?.asJsonObject

internal fun JsonObject.arrOrNull(key: String): JsonArray? =
    get(key)?.takeIf { it.isJsonArray }?.asJsonArray

internal fun JsonObject.stringOrNull(key: String): String? {
    val value = get(key) ?: return null
    if (value.isJsonNull || !value.isJsonPrimitive) return null
    return runCatching { value.asString }.getOrNull()?.takeIf { it.isNotBlank() }
}

internal fun JsonObject.doubleOrNull(key: String): Double? {
    val value = get(key) ?: return null
    if (value.isJsonNull || !value.isJsonPrimitive) return null
    return runCatching { value.asDouble }
        .getOrElse { value.asString.toDoubleOrNull() }
        ?.takeIf { !it.isNaN() && !it.isInfinite() }
}

internal fun JsonObject.intOrNull(key: String): Int? {
    val value = get(key) ?: return null
    if (value.isJsonNull || !value.isJsonPrimitive) return null
    return runCatching { value.asInt }
        .getOrElse { value.asString.toDoubleOrNull()?.toInt() }
}

internal fun JsonArray.elementOrNull(index: Int): JsonElement? =
    if (index in 0 until size()) get(index) else null

internal fun JsonArray.stringAt(index: Int): String? {
    val value = elementOrNull(index) ?: return null
    if (value.isJsonNull || !value.isJsonPrimitive) return null
    return runCatching { value.asString }.getOrNull()?.takeIf { it.isNotBlank() }
}

internal fun JsonArray.doubleAt(index: Int): Double? {
    val value = elementOrNull(index) ?: return null
    if (value.isJsonNull || !value.isJsonPrimitive) return null
    return runCatching { value.asDouble }
        .getOrElse { value.asString.toDoubleOrNull() }
        ?.takeIf { !it.isNaN() && !it.isInfinite() }
}

internal fun JsonArray.intAt(index: Int): Int? {
    val value = elementOrNull(index) ?: return null
    if (value.isJsonNull || !value.isJsonPrimitive) return null
    return runCatching { value.asInt }
        .getOrElse { value.asString.toDoubleOrNull()?.toInt() }
}

/** 把经纬度格式化成 Open-Meteo / MET Norway 要求的「最多 4 位小数」。 */
internal fun coordinateString(value: Double): String =
    String.format(java.util.Locale.US, "%.4f", value)
