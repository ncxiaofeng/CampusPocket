package com.ecut.campuspocket.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ZhihuishuStateMachineTest {

    private fun quizStatus(
        key: String = "q1",
        multi: Boolean = false,
        answeredRight: Boolean = false,
        optionCount: Int = 3,
        selected: Set<Int> = emptySet(),
        hintMask: Int = 0
    ): ZhihuishuPlayerStatus {
        val opts = (0 until optionCount).map { i ->
            ZhsOption(100f + i * 50f, 300f, i in selected)
        }
        return ZhihuishuPlayerStatus(
            hasVideo = true,
            viewportWidth = 1280,
            viewportHeight = 720,
            quiz = ZhsQuizSnapshot(
                visible = true,
                questionKey = key,
                isMulti = multi,
                answeredRight = answeredRight,
                hintMask = hintMask,
                options = opts,
                submitTarget = ZhsPoint(640f, 500f),
                closeTarget = ZhsPoint(1200f, 80f),
                closeIconTarget = ZhsPoint(1250f, 30f)
            )
        )
    }

    // ---------------- 状态机上限保护 ----------------

    @Test
    fun `single choice advances one attempt per cycle and stops at limit`() {
        val status = quizStatus(optionCount = 3)
        val max = ZhihuishuViewModel.maxAttemptsFor(false, 3)
        assertEquals(6, max)

        var state = WatchMachineState()
        var lastDecision: WatchDecision? = null
        for (i in 1..max) {
            val d = decideWatchAction(status, state, autoNext = true, autoQuiz = true, now = i * 1000L)
            assertTrue("cycle $i should dispatch touches", d.touches.isNotEmpty())
            // 选项 + 提交按钮
            assertEquals(2, d.touches.size)
            assertEquals(i, d.quizAttempt)
            state = d.state
            lastDecision = d
        }
        assertEquals(max, state.quiz.attempt)
        assertFalse(state.quiz.done)

        // 下一周期（已到上限）不再派发，提示手动确认。
        val over = decideWatchAction(status, state, true, true, (max + 1) * 1000L)
        assertTrue(over.touches.isEmpty())
        assertTrue(over.state.quiz.done)
        assertTrue(over.statusText.contains("请手动确认"))
        assertEquals(max, lastDecision!!.quizTotal)
    }

    @Test
    fun `multi choice only toggles mismatched options and honors attempt cap`() {
        // 3 选项多选：掩码 = 双选3 + 三选1 + 单选3 = 7
        val status = quizStatus(multi = true, optionCount = 3, selected = setOf(0))
        val max = ZhihuishuViewModel.maxAttemptsFor(true, 3)
        assertEquals(7, max)

        // 首轮目标掩码 0b011（选 0、1），当前已选 0，只应点击选项 1 + 提交 = 2 次触摸。
        val first = decideWatchAction(status, WatchMachineState(), true, true, now = 1000L)
        assertEquals(2, first.touches.size)
        assertEquals(1, first.quizAttempt)

        var state = first.state
        for (i in 2..max) {
            val d = decideWatchAction(status, state, true, true, now = i * 1000L)
            assertFalse("exhausted state must not dispatch", state.quiz.done && d.touches.isNotEmpty())
            state = d.state
        }
        assertEquals(max, state.quiz.attempt)
        val exhausted = decideWatchAction(status, state, true, true, (max + 1) * 1000L)
        assertTrue(exhausted.touches.isEmpty())
        assertTrue(exhausted.statusText.contains("请手动确认"))
    }

    @Test
    fun `throttles rapid cycles within one quiz`() {
        val status = quizStatus(optionCount = 3)
        val first = decideWatchAction(status, WatchMachineState(), true, true, now = 1000L)
        assertTrue(first.touches.isNotEmpty())
        val rapid = decideWatchAction(status, first.state, true, true, now = 1200L)
        assertTrue(rapid.touches.isEmpty())
        assertEquals(1, rapid.state.quiz.attempt)
        val later = decideWatchAction(status, first.state, true, true, now = 2100L)
        assertTrue(later.touches.isNotEmpty())
        assertEquals(2, later.quizAttempt)
    }

    @Test
    fun `new question key resets attempt state`() {
        val q1 = quizStatus(key = "q1", optionCount = 3)
        val first = decideWatchAction(q1, WatchMachineState(), true, true, now = 1000L)
        val q2 = quizStatus(key = "q2", optionCount = 3)
        val switched = decideWatchAction(q2, first.state, true, true, now = 1500L)
        // 换题后索引重置为 0，attempt 报告为 1，且立即允许点击（lastActionAt=0）。
        assertEquals(1, switched.quizAttempt)
        assertEquals(1, switched.state.quiz.attempt)
        assertTrue(switched.touches.isNotEmpty())
    }

    @Test
    fun `answered right dispatches close and increments solved count once`() {
        val status = quizStatus(answeredRight = true)
        val first = decideWatchAction(status, WatchMachineState(), true, true, now = 1000L)
        assertEquals(1, first.touches.size)
        assertEquals(ZhsPoint(1200f, 80f), first.touches[0])
        assertEquals(1, first.state.solvedCount)
        assertTrue(first.state.quiz.awaitingClose)

        val again = decideWatchAction(status, first.state, true, true, now = 2000L)
        assertTrue(again.state.quiz.awaitingClose)
        assertEquals(1, again.state.solvedCount)

        // 弹题消失后结算并清空状态，不再重复计数。
        val noQuiz = ZhihuishuPlayerStatus(hasVideo = true, viewportWidth = 1280, viewportHeight = 720)
        val cleared = decideWatchAction(noQuiz, again.state, true, true, now = 3000L)
        assertEquals(1, cleared.state.solvedCount)
        assertTrue(cleared.state.quiz.questionKey.isEmpty())
    }

    @Test
    fun `answered right falls back to close icon on second cycle`() {
        val status = quizStatus(answeredRight = true)
        // 首次：底部关闭按钮。
        val first = decideWatchAction(status, WatchMachineState(), true, true, now = 1000L)
        assertEquals(ZhsPoint(1200f, 80f), first.touches[0])
        assertTrue(first.state.quiz.awaitingClose)

        // 第二轮仍答对未关闭：回退到右上角 × 图标，而非重复点击同一个按钮。
        val second = decideWatchAction(status, first.state, true, true, now = 2000L)
        assertEquals(1, second.touches.size)
        assertEquals(ZhsPoint(1250f, 30f), second.touches[0])
        // 计数只在首次增加。
        assertEquals(1, second.state.solvedCount)
    }

    @Test
    fun `answered right uses close icon directly when bottom button absent`() {
        val status = quizStatus(answeredRight = true).copy(
            quiz = quizStatus(answeredRight = true).quiz.copy(closeTarget = ZhsPoint())
        )
        val first = decideWatchAction(status, WatchMachineState(), true, true, now = 1000L)
        assertEquals(ZhsPoint(1250f, 30f), first.touches[0])
    }

    @Test
    fun `dismiss target overrides visible quiz without consuming quiz state`() {
        val base = quizStatus(optionCount = 3)
        val status = base.copy(dismissTarget = ZhsPoint(50f, 60f))
        // now 必须 >= 1200ms 才通过首次关闭冷却。
        val d = decideWatchAction(status, WatchMachineState(), true, true, now = 2000L)
        assertEquals(listOf(ZhsPoint(50f, 60f)), d.touches)
        // 弹题状态机未被触碰：attempt 仍为 0，questionKey 为空。
        assertEquals(0, d.state.quiz.attempt)
        assertEquals("", d.state.quiz.questionKey)
        assertTrue(d.statusText.contains("提示窗"))
    }

    // ---------------- 非弹题行为 ----------------

    @Test
    fun `auto next requires ended valid target and five second throttle`() {
        val ended = ZhihuishuPlayerStatus(
            hasVideo = true,
            ended = true,
            viewportWidth = 1280,
            viewportHeight = 720,
            nextTarget = ZhsPoint(1200f, 400f)
        )
        val first = decideWatchAction(ended, WatchMachineState(), true, true, now = 10000L)
        assertEquals(1, first.touches.size)
        assertEquals(ZhsPoint(1200f, 400f), first.touches[0])
        assertEquals(1, first.state.nextCount)

        val rapid = decideWatchAction(ended, first.state, true, true, now = 12000L)
        assertTrue(rapid.touches.isEmpty())
        assertEquals(1, rapid.state.nextCount)
        val later = decideWatchAction(ended, first.state, true, true, now = 16000L)
        assertEquals(1, later.touches.size)
        assertEquals(2, later.state.nextCount)

        val disabled = decideWatchAction(ended, WatchMachineState(), false, true, now = 10000L)
        assertTrue(disabled.touches.isEmpty())
    }

    @Test
    fun `resumes paused video only when muted and target valid`() {
        val paused = ZhihuishuPlayerStatus(
            hasVideo = true,
            paused = true,
            muted = true,
            viewportWidth = 1280,
            viewportHeight = 720,
            playTarget = ZhsPoint(640f, 360f)
        )
        val resumed = decideWatchAction(paused, WatchMachineState(), true, true, now = 4000L)
        assertEquals(1, resumed.touches.size)
        assertEquals(ZhsPoint(640f, 360f), resumed.touches[0])

        val unmuted = paused.copy(muted = false)
        val blocked = decideWatchAction(unmuted, WatchMachineState(), true, true, now = 4000L)
        assertTrue(blocked.touches.isEmpty())
        assertTrue(blocked.statusText.contains("请点击"))
    }

    @Test
    fun `dismiss target takes priority over idle playback`() {
        val status = ZhihuishuPlayerStatus(
            hasVideo = true,
            viewportWidth = 1280,
            viewportHeight = 720,
            dismissTarget = ZhsPoint(100f, 200f)
        )
        // now 必须 >= 1200ms 才通过首次关闭冷却。
        val d = decideWatchAction(status, WatchMachineState(), true, true, now = 2000L)
        assertEquals(listOf(ZhsPoint(100f, 200f)), d.touches)
    }

    // ---------------- 真机根因回归：关不掉的提示窗不得饿死弹题/连播 ----------------

    @Test
    fun `stuck dismiss target yields to quiz state machine after two attempts`() {
        // 提示窗始终存在且弹题可见：前两次允许关闭，之后必须放行弹题自动作答，绝不死循环。
        val status = quizStatus(optionCount = 3).copy(dismissTarget = ZhsPoint(50f, 60f))
        var state = WatchMachineState()

        val first = decideWatchAction(status, state, true, true, now = 2000L)
        assertEquals(listOf(ZhsPoint(50f, 60f)), first.touches)
        assertEquals(1, first.state.dismissAttempts)
        state = first.state

        // 冷却 1200ms 之前不再派发关闭触摸（可能已进入弹题作答，这不是错误）。
        val cooled = decideWatchAction(status, state, true, true, now = 1000L)
        assertFalse("must not dismiss during cooldown", cooled.touches.contains(ZhsPoint(50f, 60f)))
        assertEquals(1, cooled.state.dismissAttempts)

        val second = decideWatchAction(status, state, true, true, now = 4000L)
        assertEquals(listOf(ZhsPoint(50f, 60f)), second.touches)
        assertEquals(2, second.state.dismissAttempts)
        state = second.state

        // 第 3 次：已达上限，即使 15s 冷却结束，弹题仍必须优先作答。
        val third = decideWatchAction(status, state, true, true, now = 20_000L)
        assertFalse("quiz must not starve even if dismiss target persists", third.touches.contains(ZhsPoint(50f, 60f)))
        assertEquals(2, third.state.dismissAttempts) // 不再增加
        assertTrue("quiz touches must be dispatched", third.touches.isNotEmpty())
        assertEquals(1, third.quizAttempt)
        assertTrue(third.statusText.contains("正在自动试答"))
    }

    @Test
    fun `stuck dismiss target with quiz visible never stays in closing hint after two tries`() {
        val status = quizStatus(optionCount = 3).copy(dismissTarget = ZhsPoint(50f, 60f))
        var state = WatchMachineState()
        // 模拟多轮心跳（每轮 3s），条款要求：超过 2 次后必须放行弹题，不得卡在「正在关闭提示窗」。
        var now = 0L
        var sawQuizTouch = false
        repeat(8) {
            val d = decideWatchAction(status, state, true, true, now = now)
            if (d.touches.any { p -> p != ZhsPoint(50f, 60f) }) sawQuizTouch = true
            state = d.state
            now += 3_000L
        }
        assertTrue("quiz answering must proceed", sawQuizTouch)
        assertEquals(2, state.dismissAttempts)
        assertTrue(state.quiz.attempt > 0)
    }

    @Test
    fun `dismiss attempts reset when target disappears`() {
        val status = quizStatus(optionCount = 3).copy(dismissTarget = ZhsPoint(50f, 60f))
        val first = decideWatchAction(status, WatchMachineState(), true, true, now = 2000L)
        assertEquals(1, first.state.dismissAttempts)

        val noDismiss = status.copy(dismissTarget = ZhsPoint())
        val cleared = decideWatchAction(noDismiss, first.state, true, true, now = 1000L)
        assertEquals(0, cleared.state.dismissAttempts)
        assertEquals(0L, cleared.state.lastDismissAt)

        // 之后再次出现提示窗，计数应从 0 重新开始。
        val again = decideWatchAction(status, cleared.state, true, true, now = 2000L)
        assertEquals(1, again.state.dismissAttempts)
    }

    @Test
    fun `single choice quiz still honors hint mask while dismiss cooldown applies`() {
        // 冷却期间的确认不会破坏弹题精准作答（hintMask 优先）。
        val status = quizStatus(optionCount = 4, hintMask = 4).copy(dismissTarget = ZhsPoint(50f, 60f))
        var state = WatchMachineState(dismissAttempts = 2, lastDismissAt = 0L)
        val d = decideWatchAction(status, state, true, true, now = 1000L)
        assertFalse(d.touches.contains(ZhsPoint(50f, 60f)))
        assertEquals(ZhsPoint(200f, 300f), d.touches[0])
        assertEquals(ZhsPoint(640f, 500f), d.touches[1])
    }

    // ---------------- 真机根因回归：hintMask 优先 + 选错不点关闭 ----------------

    @Test
    fun `single choice uses hint mask first and never appends close target`() {
        // 单选正确答案 C（索引 2），hintMask = 1<<2 = 4。
        val status = quizStatus(optionCount = 4, hintMask = 4)
        val d = decideWatchAction(status, WatchMachineState(), true, true, now = 1000L)
        // 应直接点 C + 提交，共 2 次触摸，绝不附加关闭按钮。
        assertEquals(2, d.touches.size)
        assertEquals(ZhsPoint(200f, 300f), d.touches[0]) // 选项 C: 100 + 2*50
        assertEquals(ZhsPoint(640f, 500f), d.touches[1]) // submitTarget
        assertFalse(d.touches.contains(ZhsPoint(1200f, 80f))) // closeTarget
        assertFalse(d.touches.contains(ZhsPoint(1250f, 30f))) // closeIconTarget
        assertTrue(d.statusText.contains("正在自动试答"))
    }

    @Test
    fun `multi choice hint mask toggles only mismatched bits`() {
        // 多选正确答案 A、C（hintMask = 1|4 = 5），当前已选 A（索引 0）。
        val status = quizStatus(multi = true, optionCount = 4, selected = setOf(0), hintMask = 5)
        val d = decideWatchAction(status, WatchMachineState(), true, true, now = 1000L)
        // 只需要点 C（索引 2）+ 提交 = 2 次触摸。
        assertEquals(2, d.touches.size)
        assertEquals(ZhsPoint(200f, 300f), d.touches[0])
        assertEquals(ZhsPoint(640f, 500f), d.touches[1])
        assertFalse(d.touches.contains(ZhsPoint(1200f, 80f)))
    }

    @Test
    fun `multi choice hint mask with all bits already selected only submits`() {
        val status = quizStatus(multi = true, optionCount = 2, selected = setOf(0, 1), hintMask = 3)
        val d = decideWatchAction(status, WatchMachineState(), true, true, now = 1000L)
        assertEquals(1, d.touches.size)
        assertEquals(ZhsPoint(640f, 500f), d.touches[0])
    }

    @Test
    fun `no hint mask falls back to original trial and still never appends close target`() {
        val status = quizStatus(optionCount = 3)
        val d = decideWatchAction(status, WatchMachineState(), true, true, now = 1000L)
        // 旧逻辑：选项 + 提交。原先无提交时会退化为 closeTarget，现已移除。
        assertEquals(2, d.touches.size)
        assertFalse(d.touches.contains(ZhsPoint(1200f, 80f)))
        assertFalse(d.touches.contains(ZhsPoint(1250f, 30f)))
    }

    @Test
    fun `wrong answer does not pre-close and answered right next cycle closes`() {
        val wrong = quizStatus(optionCount = 3, hintMask = 2)
        val first = decideWatchAction(wrong, WatchMachineState(), true, true, now = 1000L)
        assertFalse("must not dispatch close target on wrong answer", first.touches.contains(ZhsPoint(1200f, 80f)))
        assertFalse(first.state.quiz.awaitingClose)

        // 下一周期探针确认答对：仅派发关闭按钮，且只结算一次。
        val right = wrong.copy(quiz = wrong.quiz.copy(answeredRight = true))
        val second = decideWatchAction(right, first.state, true, true, now = 3000L)
        assertEquals(1, second.touches.size)
        assertEquals(ZhsPoint(1200f, 80f), second.touches[0])
        assertEquals(1, second.state.solvedCount)
        assertTrue(second.state.quiz.awaitingClose)
    }
}
