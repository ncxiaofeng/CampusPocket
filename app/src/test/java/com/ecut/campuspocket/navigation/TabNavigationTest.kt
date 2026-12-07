package com.ecut.campuspocket.navigation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 通知落点事件流 / 底栏切页的纯逻辑回归测试。
 *
 * 覆盖两个真实线上问题：
 * 1. 从实况通知进入课表页后，点底栏「首页」完全无响应；
 * 2. 通知反复拉起 + Activity 重建导致返回栈叠加、或把用户拉回课表页。
 *
 * 这些根因全在导航参数与 Intent 消费策略上，因此对纯函数做直接断言，
 * 不依赖 Android Instrumentation 环境。
 */
class TabNavigationTest {

    // ===== 根路由固定性 =====

    @Test
    fun `root route is the home tab and stays fixed`() {
        // startDestination 必须恒为首页：一旦被动改写为课表，
        // 底栏 popUpTo(findStartDestination()) 就弹不回首页。
        assertEquals(Routes.TODAY, TopLevelRoutes.ROOT)
        assertTrue(TopLevelRoutes.isTopLevel(TopLevelRoutes.ROOT))
    }

    @Test
    fun `top level routes match the four bottom bar tabs`() {
        assertEquals(
            listOf(Routes.TODAY, Routes.SCHEDULE, Routes.CAMPUS_CARD, Routes.MORE),
            TopLevelRoutes.ALL
        )
        // 课表是顶层 Tab，但绝不是根。
        assertTrue(TopLevelRoutes.isTopLevel(Routes.SCHEDULE))
        assertFalse(TopLevelRoutes.ROOT == Routes.SCHEDULE)
    }

    @Test
    fun `secondary routes are not treated as top level`() {
        listOf(Routes.LOGIN, Routes.CHAOXING, Routes.ZHIHUISHU, Routes.GRADES).forEach {
            assertFalse("$it 不应被当作顶层 Tab", TopLevelRoutes.isTopLevel(it))
        }
    }

    // ===== 回首页：本次「点首页没反应」的核心修复点 =====

    @Test
    fun `navigating back to home never saves or restores tab state`() {
        val plan = tabNavPlanFor(TopLevelRoutes.ROOT)

        // 必须先弹回根，否则栈里的课表页会留在原地，底栏看起来毫无反应。
        assertTrue(plan.popUpToRoot)
        // 回首页绝不能 saveState：把刚弹掉的课表存成「首页的历史栈」毫无意义。
        assertFalse(plan.saveState)
        // 回首页绝不能 restoreState：这是旧实现最致命的错误——
        // 它会把刚存下的课表栈原样恢复，导致「点了首页，界面还停在课表」。
        assertFalse(plan.restoreState)
        assertTrue(plan.launchSingleTop)
    }

    @Test
    fun `home plan is idempotent for repeated taps`() {
        // 连点首页必须得到完全相同的参数，避免每次点击都往栈里压新页面。
        val first = tabNavPlanFor(TopLevelRoutes.ROOT)
        val second = tabNavPlanFor(TopLevelRoutes.ROOT)
        val third = tabNavPlanFor(TopLevelRoutes.ROOT)
        assertEquals(first, second)
        assertEquals(second, third)
    }

    // ===== 其它 Tab：保留各自的滚动位置与二级页面栈 =====

    @Test
    fun `navigating to a non-root tab keeps state restore`() {
        listOf(Routes.SCHEDULE, Routes.CAMPUS_CARD, Routes.MORE).forEach { route ->
            val plan = tabNavPlanFor(route)
            assertTrue("$route 需要弹到根", plan.popUpToRoot)
            assertTrue("$route 需要保存自身状态", plan.saveState)
            assertTrue("$route 需要恢复自身状态", plan.restoreState)
            assertTrue("$route 需要 launchSingleTop", plan.launchSingleTop)
        }
    }

    // ===== 通知 Extra 的清洗 =====

    @Test
    fun `blank or null routes are discarded`() {
        assertNull(sanitizeIncomingRoute(null))
        assertNull(sanitizeIncomingRoute(""))
        assertNull(sanitizeIncomingRoute("   "))
    }

    @Test
    fun `route whitespace is trimmed`() {
        assertEquals(Routes.SCHEDULE, sanitizeIncomingRoute("  ${Routes.SCHEDULE}  "))
    }

    // ===== 通知落点解析：顶层 / 二级语义分流 =====

    @Test
    fun `schedule notification route resolves as a top level tab`() {
        // 实况通知写的是 Routes.SCHEDULE：必须以 Tab 语义落地，
        // 这样底栏「课表」才会同步高亮，而不是被当成二级页压栈。
        val target = resolveRouteTarget(Routes.SCHEDULE)
        requireNotNull(target)
        assertEquals(Routes.SCHEDULE, target.route)
        assertTrue(target.asTopLevelTab)
    }

    @Test
    fun `home route resolves as a top level tab`() {
        val target = resolveRouteTarget(Routes.TODAY)
        requireNotNull(target)
        assertTrue(target.asTopLevelTab)
    }

    @Test
    fun `secondary notification routes push onto the back stack`() {
        listOf(Routes.CHAOXING, Routes.ZHIHUISHU, Routes.ELECTRICITY).forEach { route ->
            val target = resolveRouteTarget(route)
            requireNotNull(target)
            assertEquals(route, target.route)
            assertFalse("$route 应作为二级页压栈", target.asTopLevelTab)
        }
    }

    @Test
    fun `blank notification route resolves to null instead of navigating nowhere`() {
        assertNull(resolveRouteTarget(null))
        assertNull(resolveRouteTarget(""))
    }

    // ===== onCreate 的一次性消费判定（防止重建后重放 Extra） =====

    @Test
    fun `fresh launch always consumes the notification route`() {
        // 冷启动：点通知进来，必须消费。
        assertTrue(
            shouldConsumeRouteOnCreate(
                hasSavedInstanceState = false,
                lastConsumedRoute = null,
                incomingRoute = Routes.SCHEDULE
            )
        )
        // 冷启动但拿不到路由：没有事件可发。
        assertFalse(
            shouldConsumeRouteOnCreate(
                hasSavedInstanceState = false,
                lastConsumedRoute = null,
                incomingRoute = null
            )
        )
    }

    @Test
    fun `activity recreation with the same route does not replay it`() {
        // 用户已从课表切回首页，随后旋转屏幕：Intent 被系统原样重投递，
        // 若这里返回 true，用户就会被拉回课表页 —— 正是本次要修的 bug。
        assertFalse(
            shouldConsumeRouteOnCreate(
                hasSavedInstanceState = true,
                lastConsumedRoute = Routes.SCHEDULE,
                incomingRoute = Routes.SCHEDULE
            )
        )
    }

    @Test
    fun `activity recreation with a genuinely new route consumes it`() {
        // 重建状态里带着旧目标，但系统确实带来了新点击（例如通知换成学习通），
        // 这属于新事件，必须消费。
        assertTrue(
            shouldConsumeRouteOnCreate(
                hasSavedInstanceState = true,
                lastConsumedRoute = Routes.SCHEDULE,
                incomingRoute = Routes.CHAOXING
            )
        )
    }

    @Test
    fun `recreation without prior record still consumes a pending route`() {
        // 极端场景：保存状态里没有记录（例如首次重建前就异常），
        // 此时保留消费能力比丢掉落点更安全——用户点通知必须能进对应页面。
        assertTrue(
            shouldConsumeRouteOnCreate(
                hasSavedInstanceState = true,
                lastConsumedRoute = null,
                incomingRoute = Routes.SCHEDULE
            )
        )
    }

    @Test
    fun `no incoming route is never consumed regardless of recreation`() {
        assertFalse(
            shouldConsumeRouteOnCreate(
                hasSavedInstanceState = true,
                lastConsumedRoute = Routes.SCHEDULE,
                incomingRoute = null
            )
        )
    }

    // ===== 冷启动 / 热启动 / 连续 3 次通知的返回栈建模 =====
    //
    // 用纯逻辑模拟底栏与通知的落点序列，验证返回栈形态：
    // 栈底恒为首页，栈高恒 <= 2，因此回首页后按一次返回键即退出。

    @Test
    fun `repeated notification landings never build up the back stack`() {
        // 初始冷启动：栈 = [首页]
        val stack = mutableListOf(TopLevelRoutes.ROOT)

        repeat(3) {
            // 每次通知落课表：Tab 语义 = 弹到根后再压课表
            applyTabPlan(stack, Routes.SCHEDULE)
            assertEquals("第 ${it + 1} 次通知后栈高", 2, stack.size)
            assertEquals(TopLevelRoutes.ROOT, stack.first())
            assertEquals(Routes.SCHEDULE, stack.last())
        }
    }

    @Test
    fun `tapping home after repeated notifications returns to a single root entry`() {
        val stack = mutableListOf(TopLevelRoutes.ROOT)
        // 连续 3 次通知都落在课表页
        repeat(3) { applyTabPlan(stack, Routes.SCHEDULE) }

        // 此时点底栏「首页」必须无条件立刻回到只有首页的栈
        applyTabPlan(stack, TopLevelRoutes.ROOT)

        assertEquals(1, stack.size)
        assertEquals(TopLevelRoutes.ROOT, stack.single())
        // 栈里只剩根：按 1 次返回键即退出到桌面。
        assertTrue(stack.size == 1)
    }

    @Test
    fun `switching between non-root tabs keeps the stack at root plus one`() {
        val stack = mutableListOf(TopLevelRoutes.ROOT)
        applyTabPlan(stack, Routes.SCHEDULE)
        applyTabPlan(stack, Routes.CAMPUS_CARD)
        applyTabPlan(stack, Routes.MORE)
        applyTabPlan(stack, Routes.SCHEDULE)

        assertEquals(2, stack.size)
        assertEquals(TopLevelRoutes.ROOT, stack.first())
        assertEquals(Routes.SCHEDULE, stack.last())
    }

    @Test
    fun `repeated home taps keep exactly one root entry`() {
        val stack = mutableListOf(TopLevelRoutes.ROOT)
        repeat(5) { applyTabPlan(stack, TopLevelRoutes.ROOT) }

        assertEquals(1, stack.size)
        assertEquals(TopLevelRoutes.ROOT, stack.single())
    }

    @Test
    fun `home returns to root even when a secondary page sits on top`() {
        // 从课表进二级页（登录）后点底栏首页，也必须一次弹干净。
        val stack = mutableListOf(TopLevelRoutes.ROOT)
        applyTabPlan(stack, Routes.SCHEDULE)
        stack.add(Routes.LOGIN)

        applyTabPlan(stack, TopLevelRoutes.ROOT)

        assertEquals(1, stack.size)
        assertEquals(TopLevelRoutes.ROOT, stack.single())
    }

    /**
     * 按 [tabNavPlanFor] 的语义把 [route] 应用到模拟返回栈。
     *
     * 与 `NavController.navigate(route) { popUpTo(root) {...}; launchSingleTop; restoreState }`
     * 的行为对齐：
     * - `popUpToRoot`：弹掉根之上的全部记录（根保留）；
     * - `saveState = false` 时不产生可恢复的历史，`restoreState = false` 时也不回灌；
     * - `launchSingleTop`：目标恰在栈顶时不重复入栈。
     */
    private fun applyTabPlan(stack: MutableList<String>, route: String) {
        val plan = tabNavPlanFor(route)
        if (plan.popUpToRoot) {
            // 只保留栈底的根，等价于 popUpTo(根) { inclusive = false }
            while (stack.size > 1) stack.removeAt(stack.lastIndex)
        }
        if (plan.launchSingleTop && stack.isNotEmpty() && stack.last() == route) {
            return
        }
        stack.add(route)
    }
}
