package com.ecut.campuspocket.ui.liquid

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier

/**
 * 全局「共享元素形变过渡」骨架（Compose 1.7 内置 [SharedTransitionScope]）。
 *
 * 设计目标：让首页核心天气卡片与沉浸式天气页顶部主信息容器在进入 / 返回时
 * 沿同一条 key 做位置 + 尺寸形变，而不是各自淡入淡出。
 *
 * ## 为什么是「CompositionLocal + 安全修饰符」而不是直接传参
 *
 * - [SharedTransitionScope] 与 [AnimatedVisibilityScope] 都由导航层
 *   （`SharedTransitionLayout` + `NavHost` 的 `composable` 内容 lambda）提供，
 *   页面本身不应该知道导航实现；
 * - 用 `staticCompositionLocalOf` 下发：两个 Scope 在单个目的地生命周期内恒定不变，
 *   读取方不会因为「值没变」而重组（static 版本没有订阅开销）；
 * - 默认值都是 `null`：`Preview` / 单元测试 / 没有共享过渡的路由里所有读取方
 *   都会拿到 `null`，[liquidSharedBounds] 静默退化成原 Modifier，不会崩溃、不会报错。
 */
@OptIn(ExperimentalSharedTransitionApi::class)
val LocalSharedTransitionScope = staticCompositionLocalOf<SharedTransitionScope?> { null }

/**
 * 当前导航目的地的 [AnimatedVisibilityScope]。
 *
 * 只有 `NavHost` 的 `composable` 内容 lambda 能拿到它，因此由根布局在
 * `composable(Routes.TODAY)` / `composable(Routes.HYPER_WEATHER)` 内单独下发；
 * 其它路由 / Preview 下为 `null`，共享元素修饰符自动降级为普通 Modifier。
 */
val LocalAnimatedVisibilityScope = staticCompositionLocalOf<AnimatedVisibilityScope?> { null }

/**
 * 共享元素 key 常量。
 *
 * 两端必须使用完全相同的 key 才会互相形变；key 用可读字符串而不是对象，
 * 保证跨页面 / 重组 / 进程内重建时都稳定可匹配。
 */
object LiquidSharedKeys {
    /** 首页「天气 × 课表」核心卡片 ↔ 沉浸式天气页顶部天气主信息容器。 */
    const val WEATHER_HERO = "liquid_weather_hero"
}

/**
 * 安全共享元素修饰符：把当前组件注册为 [key] 的共享元素。
 *
 * - **任一 Scope 为 `null` 时静默返回 `this`**：不破坏 `Preview` / 单元测试 /
 *   其它没有 `SharedTransitionLayout` 包裹的路由（例如二级 WebView 页）；
 * - 两者均非空时走 `with(sharedScope) { sharedBounds(rememberSharedContentState(key), avScope) }`，
 *   在进入 / 返回时对两端做平滑形变（默认 `ResizeMode.ScaleToBounds` + 淡入淡出）；
 * - 必须作为 `@Composable` 调用（内部 `rememberSharedContentState` 要占用组合槽位），
 *   与 `Modifier.glassPressable` 等既有写法一致。
 *
 * 注意（红线）：共享元素只负责形变，不引入任何模糊 / 折射；因此把它挂在
 * `LazyColumn` 子项上也完全符合「列表子项禁止 hazeEffect / drawBackdrop / blur」的约束。
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun Modifier.liquidSharedBounds(key: Any): Modifier {
    val sharedScope = LocalSharedTransitionScope.current ?: return this
    val animatedVisibilityScope = LocalAnimatedVisibilityScope.current ?: return this
    return with(sharedScope) {
        this@liquidSharedBounds.sharedBounds(
            sharedContentState = rememberSharedContentState(key = key),
            animatedVisibilityScope = animatedVisibilityScope
        )
    }
}
