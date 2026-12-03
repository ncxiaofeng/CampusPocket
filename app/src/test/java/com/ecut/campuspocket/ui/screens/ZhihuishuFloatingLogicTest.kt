package com.ecut.campuspocket.ui.screens

import com.ecut.campuspocket.service.snapToEdge
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 纯逻辑单元测试：贴边吸附计算 + 弹题消失后立即清零 lastResumeAt 触发续播。
 * 不依赖 Android 运行时，仅验证 Kotlin 状态机与几何函数。
 */
class ZhihuishuFloatingLogicTest {

    // ---------------- 贴边吸附 ----------------

    @Test
    fun `snaps capsule to left edge when released on left half`() {
        val (x, y) = snapToEdge(
            x = 200, y = 500,
            viewWidth = 160, viewHeight = 60,
            screenWidth = 1080, screenHeight = 1920,
            edgePadding = 12
        )
        assertEquals(12, x)
        assertEquals(500, y)
    }

    @Test
    fun `snaps capsule to right edge when released on right half`() {
        val (x, y) = snapToEdge(
            x = 900, y = 600,
            viewWidth = 160, viewHeight = 60,
            screenWidth = 1080, screenHeight = 1920,
            edgePadding = 12
        )
        assertEquals(1080 - 160 - 12, x)
        assertEquals(600, y)
    }

    @Test
    fun `clamps y within screen bounds`() {
        val (_, top) = snapToEdge(0, -50, 160, 60, 1080, 1920, 12)
        assertEquals(12, top)

        val (_, bottom) = snapToEdge(0, 5000, 160, 60, 1080, 1920, 12)
        assertEquals(1920 - 60 - 12, bottom)
    }

    @Test
    fun `snaps to left at exact midpoint boundary`() {
        // viewWidth=160，中心 x+80；x=460 时中心=540 正好等于 screenWidth/2 → 左吸附（严格小于判定为右）。
        val (x, _) = snapToEdge(461, 300, 160, 60, 1080, 1920, 12)
        assertEquals(1080 - 160 - 12, x)
    }

    // ---------------- 弹题消失后立即续播 ----------------

    private fun pausedStatus(): ZhihuishuPlayerStatus = ZhihuishuPlayerStatus(
        hasVideo = true,
        paused = true,
        muted = true,
        viewportWidth = 1280,
        viewportHeight = 720,
        playTarget = ZhsPoint(640f, 360f)
    )

    private fun quizClosedState(now: Long): WatchMachineState = WatchMachineState(
        quiz = QuizMachineState(questionKey = "q1", awaitingClose = true, lastActionAt = now - 5000L),
        solvedCount = 1,
        lastResumeAt = now - 1000L // 若不清零，3s 冷却内无法恢复播放
    )

    @Test
    fun `quiz disappearance resets lastResumeAt to zero`() {
        val now = 10_000L
        val state = quizClosedState(now)
        // 用「未静音」阻断续播分支，单独观察弹题消失后的状态结算。
        val unmuted = pausedStatus().copy(muted = false)
        val cleared = decideWatchAction(unmuted, state, autoNext = true, autoQuiz = true, now = now)
        assertTrue(cleared.state.quiz.questionKey.isEmpty())
        assertTrue(cleared.state.solvedCount == 1)
        // 关键断言：弹题切换回空时立即清零 lastResumeAt，使下一拍不受 3 秒冷却限制。
        assertEquals(0L, cleared.state.lastResumeAt)
    }

    @Test
    fun `quiz disappearance resumes immediately in same tick`() {
        val now = 10_000L
        val state = quizClosedState(now)
        val decision = decideWatchAction(pausedStatus(), state, autoNext = true, autoQuiz = true, now = now)

        // 同拍即触发恢复播放（不再等待 3 秒冷却），派发播放按钮并写入 hint。
        assertTrue(decision.touches.isNotEmpty())
        assertEquals(ZhsPoint(640f, 360f), decision.touches[0])
        assertEquals("正在恢复播放…", decision.statusText)
        assertEquals(now, decision.state.lastResumeAt)
        assertTrue(decision.state.quiz.questionKey.isEmpty())
    }

    @Test
    fun `without quiz close the three second resume cooldown still applies`() {
        val now = 10_000L
        val state = WatchMachineState(lastResumeAt = now - 1000L)
        val decision = decideWatchAction(pausedStatus(), state, autoNext = true, autoQuiz = true, now = now)
        // 冷却未到，不派发恢复播放。
        assertTrue(decision.touches.isEmpty())
        assertTrue(decision.statusText != "正在恢复播放…")
    }

    @Test
    fun `muted resume script is single shot and writes no global state`() {
        val script = ZhihuishuViewModel.buildMutedResumeScript()
        assertTrue("must call play once", script.contains("v.play().catch(function(){})"))
        assertTrue("must gate on paused & !ended & muted", script.contains("v.paused && !v.ended && v.muted"))
        assertTrue("must penetrate same-origin iframes", script.contains("contentDocument"))
        assertTrue("must not write global zhs state", !script.contains("__zhs"))
        assertTrue("must not change playbackRate", !script.contains("playbackRate ="))
        assertTrue("must not change muted", !script.contains("muted ="))
    }

    @Test
    fun `probe script prefers control bar play button selectors`() {
        val script = ZhihuishuViewModel.buildReadOnlyProbeScript()
        for (sel in listOf(
            ".playButton", "#playButton", ".vjs-play-control", ".vjs-big-play-button",
            ".play-btn", "[class*=\"play-btn\"]", "[class*=\"playButton\"]",
            "[title=\"播放\"]", "[aria-label=\"Play\"]"
        )) {
            assertTrue("probe must include selector $sel", script.contains(sel))
        }
        assertTrue("probe must fall back to video center", script.contains("var vr = video.getBoundingClientRect()"))
    }
}
