package com.ecut.campuspocket.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ZhihuishuProbeLogicTest {

    // ---------------- 探针 JSON 解析 ----------------

    @Test
    fun `parses full read only probe payload`() {
        val json = """
            {
              "hasVideo": true, "paused": false, "ended": false,
              "currentTimeSec": 42, "durationSec": 600,
              "muted": true, "playbackRate": 1.25,
              "viewportWidth": 1280, "viewportHeight": 720,
              "dismissTarget": {"x": 100.5, "y": 200.5},
              "playTarget": {"x": 640, "y": 360},
              "nextTarget": {"x": 1200, "y": 400},
              "quiz": {
                "visible": true,
                "questionKey": "单选题示例|4|single",
                "isMulti": false,
                "answeredRight": false,
                "options": [
                  {"x": 100, "y": 300, "selected": false},
                  {"x": 200, "y": 300, "selected": true}
                ],
                "submitTarget": {"x": 640, "y": 500},
                "closeTarget": {"x": 1200, "y": 80},
                "closeIconTarget": {"x": 1250, "y": 30}
              }
            }
        """.trimIndent()
        val status = ZhihuishuViewModel.parsePlayerStatus(json)
        assertNotNull(status)
        status!!
        assertTrue(status.hasVideo)
        assertFalse(status.paused)
        assertEquals(42, status.currentTimeSec)
        assertEquals(600, status.durationSec)
        assertTrue(status.muted)
        assertEquals(1.25f, status.playbackRate, 0.001f)
        assertEquals(1280, status.viewportWidth)
        assertEquals(720, status.viewportHeight)
        assertEquals(100.5f, status.dismissTarget.x, 0.001f)
        assertTrue(status.quizVisible)
        assertEquals("单选题示例|4|single", status.quiz.questionKey)
        assertFalse(status.quiz.isMulti)
        assertEquals(2, status.quiz.options.size)
        assertTrue(status.quiz.options[1].selected)
        assertEquals(640f, status.quiz.submitTarget.x, 0.001f)
        assertEquals(1200f, status.quiz.closeTarget.x, 0.001f)
        assertEquals(1250f, status.quiz.closeIconTarget.x, 0.001f)
        assertEquals(30f, status.quiz.closeIconTarget.y, 0.001f)
        assertTrue(status.playTarget.isValid)
        assertTrue(status.nextTarget.isValid)
    }

    @Test
    fun `probe script field contract matches parsePlayerStatus`() {
        // 直接校验 buildReadOnlyProbeScript() 输出的 JSON 键与 parseQuiz() 读取的键一致，
        // 防止 JS 输出 submit/close 而 Kotlin 读取 submitTarget/closeTarget 的键名漂移。
        val script = ZhihuishuViewModel.buildReadOnlyProbeScript()
        for (key in listOf("submitTarget", "closeTarget", "closeIconTarget")) {
            assertTrue("probe must declare quiz.$key in its initial object", script.contains("$key: { x: -1, y: -1 }"))
            assertTrue("probe must assign quiz.$key", script.contains("quiz.$key ="))
        }
        assertFalse("probe must not emit legacy quiz.submit key", script.contains("quiz.submit ="))
        assertFalse("probe must not emit legacy quiz.close key", script.contains("quiz.close ="))

        val json = """
            {"quiz": {
              "visible": true,
              "questionKey": "契约校验|2|single",
              "options": [{"x": 10, "y": 20, "selected": false}],
              "submitTarget": {"x": 100, "y": 200},
              "closeTarget": {"x": 300, "y": 400},
              "closeIconTarget": {"x": 500, "y": 600}
            }}
        """.trimIndent()
        val parsed = ZhihuishuViewModel.parsePlayerStatus(json)!!
        assertEquals(ZhsPoint(100f, 200f), parsed.quiz.submitTarget)
        assertEquals(ZhsPoint(300f, 400f), parsed.quiz.closeTarget)
        assertEquals(ZhsPoint(500f, 600f), parsed.quiz.closeIconTarget)
    }

    @Test
    fun `handles null blank and malformed probe json`() {
        assertNull(ZhihuishuViewModel.parsePlayerStatus(null))
        assertNull(ZhihuishuViewModel.parsePlayerStatus(""))
        assertNull(ZhihuishuViewModel.parsePlayerStatus("   "))
        assertNull(ZhihuishuViewModel.parsePlayerStatus("null"))
        assertNull(ZhihuishuViewModel.parsePlayerStatus("{ broken"))
        // 合法 JSON 但缺少所有字段时仍返回安全默认值
        val empty = ZhihuishuViewModel.parsePlayerStatus("{}")
        assertNotNull(empty)
        empty!!
        assertFalse(empty.hasVideo)
        assertFalse(empty.quiz.visible)
        assertEquals(ZhsPoint(), empty.playTarget)
        assertTrue(empty.quiz.options.isEmpty())
    }

    @Test
    fun `handles javascript string wrapped json and clamps rate`() {
        val json = "{\"hasVideo\":true,\"playbackRate\":3.0}"
        val quoted = "\"" + json.replace("\"", "\\\"") + "\""
        val status = ZhihuishuViewModel.parsePlayerStatus(quoted)
        assertNotNull(status)
        status!!
        assertTrue(status.hasVideo)
        assertEquals(ZhihuishuViewModel.MAX_PLAYBACK_RATE, status.playbackRate, 0.001f)
    }

    @Test
    fun `ignores invalid option and target coordinates`() {
        val json = """
            {
              "quiz": {
                "visible": true,
                "options": [
                  {"x": -1, "y": 300},
                  {"x": 200, "y": 300},
                  {"x": "bad", "y": 300}
                ],
                "closeTarget": {"x": 10, "y": -5}
              },
              "playTarget": {"x": -1, "y": -1}
            }
        """.trimIndent()
        val status = ZhihuishuViewModel.parsePlayerStatus(json)!!
        assertEquals(1, status.quiz.options.size)
        assertFalse(status.quiz.closeTarget.isValid)
        assertFalse(status.playTarget.isValid)
    }

    @Test
    fun `probe script contains no global zhs state and no synthetic clicks`() {
        val script = ZhihuishuViewModel.buildReadOnlyProbeScript()
        assertFalse(script.contains("__zhs"))
        assertFalse(script.contains("dispatchEvent"))
        assertFalse(script.contains(".click()"))
        assertFalse(script.contains("playbackRate ="))
        assertFalse(script.contains("muted ="))
        assertFalse(script.contains("style.display"))
        assertTrue(script.contains("JSON.stringify"))
    }

    @Test
    fun `playback helper clamps to compliant rates and viewport script runs once only`() {
        val script = ZhihuishuViewModel.buildPlaybackHelperScript(true, 2.0f)
        assertTrue(script.contains("1.5"))
        assertFalse(script.contains("2.0"))
        assertEquals(listOf(1.0f, 1.25f, 1.5f), ZhihuishuViewModel.SUPPORTED_RATES)
        assertTrue(ZhihuishuViewModel.DESKTOP_VIEWPORT_FIX_SCRIPT.contains("width=1280"))
    }

    // ---------------- 多选组合掩码 ----------------

    @Test
    fun `multi masks prioritize two or more options then singles`() {
        val masks = ZhihuishuViewModel.buildMultiMasks(4)
        // 4 选：C(4,2)=6 双选 + C(4,3)=4 三选 + C(4,4)=1 四选 = 11，随后 4 个单选 = 15
        assertEquals(15, masks.size)
        assertEquals(6, masks.take(6).count { it.countOneBits() == 2 })
        assertEquals(4, masks.subList(6, 10).count { it.countOneBits() == 3 })
        assertEquals(0b1111, masks[10])
        assertEquals(listOf(1, 2, 4, 8), masks.takeLast(4))
        assertEquals(masks.toSet().size, masks.size)
    }

    @Test
    fun `multi masks are capped at six options`() {
        val masks = ZhihuishuViewModel.buildMultiMasks(9)
        // 2^6 - 1 = 63（含 6 个单选兜底）
        assertEquals(63, masks.size)
        assertTrue(masks.all { it and (1 shl 6) == 0 })
        assertEquals(0, ZhihuishuViewModel.buildMultiMasks(0).size)
        assertEquals(listOf(1), ZhihuishuViewModel.buildMultiMasks(1))
    }

    // ---------------- 坐标换算边界 ----------------

    @Test
    fun `maps css coordinates to webview pixels`() {
        assertEquals(640f to 360f, ZhihuishuViewModel.mapCssToWebView(ZhsPoint(640f, 360f), 1280, 720, 1280, 720))
        assertEquals(320f to 180f, ZhihuishuViewModel.mapCssToWebView(ZhsPoint(640f, 360f), 1280, 720, 640, 360))
        assertEquals(1230f to 706f, ZhihuishuViewModel.mapCssToWebView(ZhsPoint(1230f, 706f), 1280, 720, 1280, 720)!!)
    }

    @Test
    fun `rejects out of range coordinates and viewports`() {
        assertNull(ZhihuishuViewModel.mapCssToWebView(ZhsPoint(-1f, 5f), 1280, 720, 1280, 720))
        assertNull(ZhihuishuViewModel.mapCssToWebView(ZhsPoint(5f, -1f), 1280, 720, 1280, 720))
        assertNull(ZhihuishuViewModel.mapCssToWebView(ZhsPoint(1281f, 5f), 1280, 720, 1280, 720))
        assertNull(ZhihuishuViewModel.mapCssToWebView(ZhsPoint(5f, 721f), 1280, 720, 1280, 720))
        assertNull(ZhihuishuViewModel.mapCssToWebView(ZhsPoint(5f, 5f), 0, 720, 1280, 720))
        assertNull(ZhihuishuViewModel.mapCssToWebView(ZhsPoint(5f, 5f), 1280, 720, 1280, 0))
        assertEquals(0f to 0f, ZhihuishuViewModel.mapCssToWebView(ZhsPoint(0f, 0f), 1280, 720, 1280, 720))
        assertEquals(1280f to 720f, ZhihuishuViewModel.mapCssToWebView(ZhsPoint(1280f, 720f), 1280, 720, 1280, 720))
    }

    // ---------------- 真机根因回归：visualViewport / answeredRight / hintMask ----------------

    @Test
    fun `probe script uses visualViewport for width height and subtracts offsets`() {
        val script = ZhihuishuViewModel.buildReadOnlyProbeScript()
        assertTrue("probe must prefer visualViewport width", script.contains("vvp ? vvp.width"))
        assertTrue("probe must prefer visualViewport height", script.contains("vvp ? vvp.height"))
        assertTrue("probe must subtract visualViewport offsetLeft", script.contains("x -= vvp.offsetLeft || 0"))
        assertTrue("probe must subtract visualViewport offsetTop", script.contains("y -= vvp.offsetTop || 0"))
        // 不得再用 innerWidth 作为唯一的视口基准。
        assertTrue(script.contains("var vvp = vv.visualViewport || null"))
    }

    @Test
    fun `probe script guards answeredRight against false positive and parses hint mask`() {
        val script = ZhihuishuViewModel.buildReadOnlyProbeScript()
        // 错误词优先，且「正确答案」不再作为正确标志。
        assertTrue(script.contains("/回答错误|答错了|答错|未做答/.test(dt)"))
        assertTrue(script.contains("quiz.answeredRight = !hasError && hasCorrectMark"))
        assertFalse("bare 正确答案 must not be a correct mark", script.contains("已答对|正确答案/.test(dt)"))
        // 独立词「正确」带边界。
        assertTrue(script.contains("(?:^|[\\s\\n【])正确(?:[\\s\\n】]|$)"))
        // 正确答案：X 解析为位掩码。
        assertTrue(script.contains("正确答案[：:]\\s*([A-F](?:[\\s,，、]*[A-F])*)"))
        assertTrue(script.contains("quiz.hintMask = 0"))
        assertTrue(script.contains("1 << (letters[hi].charCodeAt(0) - 65)"))
        // quiz 初始对象必须声明 hintMask 字段，且与 parseQuiz 键名一致。
        assertTrue(script.contains("answeredRight: false, hintMask: 0"))
    }

    // ---------------- 真机根因回归：dismissTarget 顶层命中校验 ----------------

    @Test
    fun `probe script guards dismiss target with top level elementFromPoint hit test`() {
        val script = ZhihuishuViewModel.buildReadOnlyProbeScript()
        // 1. 顶层命中校验函数必须存在，并在主文档 elementFromPoint 上判定。
        assertTrue("probe must declare isTopClickable", script.contains("function isTopClickable(el, pt, doc)"))
        assertTrue("probe must use topDoc.elementFromPoint", script.contains("topDoc.elementFromPoint(x, y)"))
        // 2. 布局视口坐标换算：补回 visualViewport 偏移（pointOf 减去、命中补回）。
        assertTrue("probe must add back visualViewport offsetLeft", script.contains("pt.x + (vvp ? (vvp.offsetLeft || 0) : 0)"))
        assertTrue("probe must add back visualViewport offsetTop", script.contains("pt.y + (vvp ? (vvp.offsetTop || 0) : 0)"))
        // 3. 命中元素必须是目标自身、后代或祖先，被 .v-modal / 弹题弹窗遮挡时放弃。
        assertTrue(script.contains("hit === el || el.contains(hit) || hit.contains(el)"))
        assertTrue("occluded dismiss target must be rejected", script.contains("if (!hit) return false;"))
        // 4. dismissTarget 派发前必须通过 isTopClickable。
        assertTrue("banner target must pass top hit test", script.contains("bp.x >= 0 && isTopClickable(b, bp, docs[d0])"))
        assertTrue("dialog close target must pass top hit test", script.contains("xp.x >= 0 && isTopClickable(x, xp, docs[d0])"))
    }

    @Test
    fun `probe script skips top banner when quiz dialog is visible`() {
        val script = ZhihuishuViewModel.buildReadOnlyProbeScript()
        assertTrue("probe must detect visible quiz dialog", script.contains("function hasVisibleQuizDialog()"))
        assertTrue("probe must gate banner on quiz visibility", script.contains("var quizDialogVisible = hasVisibleQuizDialog()"))
        assertTrue("probe must skip 不再提示 while quiz dialog visible", script.contains("if (quizDialogVisible) continue;"))
        // 弹题标识必须覆盖「弹题测验」与各选项类型，避免横幅误报。
        assertTrue(script.contains("/弹题测验|单选题|多选题|回答正确|答对了/"))
    }

    @Test
    fun `parses hint mask from probe json and defaults to zero`() {
        val json = """
            {"quiz": {
              "visible": true,
              "questionKey": "带提示|4|single",
              "hintMask": 5,
              "options": [
                {"x": 100, "y": 300, "selected": false},
                {"x": 200, "y": 300, "selected": false}
              ]
            }}
        """.trimIndent()
        val status = ZhihuishuViewModel.parsePlayerStatus(json)!!
        assertEquals(5, status.quiz.hintMask) // A,C -> (1<<0)|(1<<2)

        // 缺省字段为 0；越界值钳制到 0..0x3F。
        val missing = ZhihuishuViewModel.parsePlayerStatus("""{"quiz":{"visible":true}}""")!!
        assertEquals(0, missing.quiz.hintMask)
        val outOfRange = ZhihuishuViewModel.parsePlayerStatus("""{"quiz":{"hintMask":999}}""")!!
        assertEquals(0x3F, outOfRange.quiz.hintMask)
        val negative = ZhihuishuViewModel.parsePlayerStatus("""{"quiz":{"hintMask":-4}}""")!!
        assertEquals(0, negative.quiz.hintMask)
    }
}
