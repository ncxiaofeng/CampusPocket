package com.ecut.campuspocket.data.remote.weather

import java.util.concurrent.ConcurrentHashMap

/**
 * 单层熔断器的状态快照（不可变，便于测试断言）。
 *
 * @property consecutiveFailures 连续失败次数（一旦成功立即清零）
 * @property openUntilMillis 冷却截止时间戳；<= now 表示当前未熔断
 */
data class CircuitState(
    val consecutiveFailures: Int = 0,
    val openUntilMillis: Long = 0L
) {
    fun isOpen(nowMillis: Long): Boolean = nowMillis < openUntilMillis
}

/**
 * 三层数据源的独立熔断 + 冷却（Circuit Breaker）。
 *
 * 设计要点：
 * - **每层独立计数**：L1 挂了不会连带把 L2 也熔断；
 * - 连续失败 [failureThreshold] 次（含超时/解析异常）即熔断，
 *   进入 [cooldownMillis] 冷却期；
 * - 冷却期内该层被**直接跳过**，不再发起请求（因此不会叠加该层超时）；
 * - 冷却期结束后放行一次试探（此时 [isOpen] 已返回 false），
 *   成功即清零，再失败则重新熔断。
 *
 * 线程安全：状态存在 [ConcurrentHashMap]，管线会在多个协程里并发读写。
 */
class WeatherCircuitBreaker(
    private val failureThreshold: Int = DEFAULT_FAILURE_THRESHOLD,
    private val cooldownMillis: Long = DEFAULT_COOLDOWN_MILLIS
) {

    private val states = ConcurrentHashMap<WeatherSource, CircuitState>()

    /** 该层当前是否处于熔断冷却期（冷却期内必须直接跳过）。 */
    fun isOpen(source: WeatherSource, nowMillis: Long = System.currentTimeMillis()): Boolean =
        states[source]?.isOpen(nowMillis) == true

    /** 读取某层当前状态（测试与诊断用）。 */
    fun stateOf(source: WeatherSource): CircuitState =
        states[source] ?: CircuitState()

    /** 记录一次成功：连续失败次数清零并解除熔断。 */
    fun recordSuccess(source: WeatherSource) {
        states.remove(source)
    }

    /**
     * 记录一次失败（超时 / 连接失败 / 解析异常都算）。
     *
     * @return 本次失败之后的熔断状态
     */
    fun recordFailure(
        source: WeatherSource,
        nowMillis: Long = System.currentTimeMillis()
    ): CircuitState {
        val previous = states[source] ?: CircuitState()
        val failures = previous.consecutiveFailures + 1
        val next = if (failures >= failureThreshold) {
            CircuitState(
                consecutiveFailures = failures,
                openUntilMillis = nowMillis + cooldownMillis
            )
        } else {
            CircuitState(consecutiveFailures = failures, openUntilMillis = 0L)
        }
        states[source] = next
        return next
    }

    /** 进程内重置（测试与「用户手动刷新」强制重试时使用）。 */
    fun reset(source: WeatherSource? = null) {
        if (source == null) states.clear() else states.remove(source)
    }

    companion object {
        /** 连续失败 2 次即熔断（任务书要求）。 */
        const val DEFAULT_FAILURE_THRESHOLD = 2

        /** 默认冷却 20 分钟，落在任务书要求的 15~30 分钟区间内。 */
        const val DEFAULT_COOLDOWN_MILLIS = 20 * 60 * 1000L
    }
}
