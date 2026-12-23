package com.ecut.campuspocket.data.parcel

import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Base64

/**
 * 快递鸟免费版接口签名（纯函数，可在 JVM 单测中覆盖）。
 *
 * 标准签名：`DataSign = Base64(MD5_hex_lower(RequestData + AppKey))`，
 * 以表单提交时再做一次 URL 编码。这里把「原始 Base64」与「URL 编码后的传输值」
 * 拆成两个方法，便于单测逐字节校验，也避免调用方重复编码。
 */
object ParcelApiSignatures {

    /** MD5 的小写十六进制字符串（UTF-8 编码）。 */
    fun md5LowerHex(text: String): String {
        val digest = MessageDigest.getInstance("MD5").digest(text.toByteArray(StandardCharsets.UTF_8))
        val builder = StringBuilder(digest.size * 2)
        digest.forEach { byte ->
            val value = byte.toInt() and 0xFF
            builder.append(HEX[value ushr 4]).append(HEX[value and 0x0F])
        }
        return builder.toString()
    }

    /** 快递鸟 DataSign 的原始 Base64 值（未 URL 编码）。 */
    fun kdniaoDataSignRaw(requestData: String, appKey: String): String {
        val md5Hex = md5LowerHex(requestData + appKey)
        return Base64.getEncoder().encodeToString(md5Hex.toByteArray(StandardCharsets.UTF_8))
    }

    /** 快递鸟 DataSign 的 URL 编码传输值（表单提交用）。 */
    fun kdniaoDataSign(requestData: String, appKey: String): String =
        URLEncoder.encode(kdniaoDataSignRaw(requestData, appKey), StandardCharsets.UTF_8.name())

    private const val HEX = "0123456789abcdef"
}
