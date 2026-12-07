package com.ecut.campuspocket.navigation

/**
 * 「这一条来自 Intent 的通知落点，在 `onCreate` 里要不要消费」的纯判定逻辑。
 *
 * 单独抽成纯函数的原因：这里的边界条件是本次 bug 的真正核心，必须能被 JVM
 * 单测直接覆盖，而不是埋在一个没法测的 `Activity` 生命周期回调里。
 *
 * ## 背景：`Intent` 在 Activity 重建时会被系统**重新投递**
 *
 * `removeExtra` 只能保证「同一个 Activity 实例内不被读第二次」。一旦 Activity 被
 * 销毁重建（旋转屏幕、深色模式切换、后台被系统回收后恢复），系统存的是
 * `ActivityRecord` 里 Intent 的副本，我们改过的那个对象已经不复存在——Extra
 * 会原样回来。若此时照样消费，用户明明已经切回首页，转一下屏幕又被拽回课表页，
 * 正是用户反馈的那类症状。
 *
 * ## 判定规则
 *
 * | 场景 | savedInstanceState | 已消费记录 vs 本次路由 | 是否消费 |
 * |---|---|---|---|
 * | 全新启动（含点通知冷启动） | null | —— | ✅ 消费 |
 * | 旋转 / 配置变更，同一目标 | 非 null | 相同 | ❌ 不消费（重投递的历史事件） |
 * | 重建后带来**不同**的新目标 | 非 null | 不同 | ✅ 消费（这是新的一次点击） |
 *
 * @param hasSavedInstanceState 系统是否带回了保存状态（true 表示「重建」而非全新启动）
 * @param lastConsumedRoute 上一次已经消费过的路由（来自保存状态；没有则为 null）
 * @param incomingRoute 本次 Intent 携带的路由（已清洗，空白为 null）
 * @return true 表示应当把 [incomingRoute] 作为新事件发出
 */
fun shouldConsumeRouteOnCreate(
    hasSavedInstanceState: Boolean,
    lastConsumedRoute: String?,
    incomingRoute: String?
): Boolean {
    // 没有路由就没有事件可发，任何场景都不消费。
    if (incomingRoute == null) return false
    // 全新启动：这是用户真实的一次点击，无条件消费。
    if (!hasSavedInstanceState) return true
    // 重建场景：只有「目标确实变了」才认定为新点击；
    // 目标与上次相同就是被系统重投递的历史事件，必须丢弃。
    return incomingRoute != lastConsumedRoute
}
