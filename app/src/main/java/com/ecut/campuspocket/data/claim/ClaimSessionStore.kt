package com.ecut.campuspocket.data.claim

import java.net.URI

/**
 * 进程内的「本次领取会话」容器。
 *
 * 临时 ECDH 私钥必须跨「发起 → 切浏览器验证 → 回跳拉取」的 UI 生命周期存活，
 * 所以放在进程级单例里；但它**只存在内存**，进程结束即失效（安全优先，见
 * [ActiveClaimSession]）。过期会话在读取时顺手销毁，避免私钥长期驻留。
 */
class ClaimSessionStore(
    private val nowEpochSec: () -> Long = { System.currentTimeMillis() / 1000L }
) {

    @Volatile
    private var session: ActiveClaimSession? = null

    private val lock = Any()

    /** 取当前仍有效的会话；过期 / 不存在返回 null。 */
    fun current(): ActiveClaimSession? {
        val current = session ?: return null
        if (current.isExpired(nowEpochSec())) {
            synchronized(lock) {
                if (session === current) {
                    current.destroy()
                    session = null
                }
            }
            return null
        }
        return current
    }

    /** 写入新会话；旧的（若存在且不是同一个）立即销毁。 */
    fun put(newSession: ActiveClaimSession) {
        val previous = synchronized(lock) {
            val old = session
            session = newSession
            old
        }
        if (previous != null && previous !== newSession) previous.destroy()
    }

    /** 取消 / 完成本次会话，清空临时密钥（幂等）。 */
    fun clear() {
        val previous = synchronized(lock) {
            val old = session
            session = null
            old
        }
        previous?.destroy()
    }
}

/**
 * `campuspocket://claim?code=XXXX-XXXX` 深链解析（官网验证成功后回跳 App）。
 *
 * 安全边界：只认 scheme `campuspocket` + host `claim`，其它 URL 一律返回 null；
 * 回跳**不携带任何密钥**，最多带一个领取码，且这里只做规范化，不做任何网络 / 解密动作。
 */
object ClaimDeepLink {

    const val SCHEME = "campuspocket"
    const val HOST = "claim"

    /** 解析结果：`code == null` 表示链接合法但没带码（官网「返回 App」按钮的默认链接）。 */
    data class Request(val code: String?)

    fun parse(rawUrl: String?): Request? {
        val text = rawUrl?.trim().orEmpty()
        if (text.isEmpty()) return null
        val uri = runCatching { URI(text) }.getOrNull() ?: return null
        // 注意：`java.net.URI` 对相对 URI（如 `claim?code=x`）的 scheme / host 是 null，
        // 这里必须显式判空，不能直接调 equals（否则畸形深链会直接 NPE）。
        val scheme = uri.scheme ?: return null
        if (!scheme.equals(SCHEME, ignoreCase = true)) return null
        val host = uri.host ?: return null
        if (!host.equals(HOST, ignoreCase = true)) return null
        val code = uri.rawQuery
            ?.split('&')
            ?.mapNotNull { pair ->
                val index = pair.indexOf('=')
                if (index <= 0) null else pair.substring(0, index) to pair.substring(index + 1)
            }
            ?.firstOrNull { (key, _) -> key == "code" }
            ?.second
            ?.let { decodeComponent(it) }
            ?.let { ClaimCode.normalize(it) }
        return Request(code)
    }

    /** 构造回跳链接（仅用于展示 / 测试，App 本身不会主动打开它）。 */
    fun build(code: String): String {
        val normalized = ClaimCode.normalize(code)
        return if (normalized == null) {
            "$SCHEME://$HOST"
        } else {
            "$SCHEME://$HOST?code=${ClaimCode.format(normalized)}"
        }
    }

    private fun decodeComponent(value: String): String =
        runCatching { java.net.URLDecoder.decode(value, "UTF-8") }.getOrDefault(value)
}