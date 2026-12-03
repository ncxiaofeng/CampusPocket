package com.ecut.campuspocket.ui.screens

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.ecut.campuspocket.AppContainer
import com.ecut.campuspocket.data.remote.zhihuishu.ZhihuishuSnapshot
import com.ecut.campuspocket.data.repository.ZhihuishuRepository
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.launch

/**
 * 只读探针返回的 CSS 视口坐标点。[x]/[y] 仅在 0..viewportWidth/Height 范围内有效。
 */
data class ZhsPoint(val x: Float = -1f, val y: Float = -1f) {
    val isValid: Boolean get() = x >= 0f && y >= 0f
}

/** 弹题选项的只读快照。 */
data class ZhsOption(val x: Float, val y: Float, val selected: Boolean = false)

/** 弹题的只读快照，所有交互坐标均为 CSS 视口坐标。 */
data class ZhsQuizSnapshot(
    val visible: Boolean = false,
    val questionKey: String = "",
    val isMulti: Boolean = false,
    val answeredRight: Boolean = false,
    /** 页面明示的正确答案位掩码（A=1<<0 ... F=1<<5），0 表示无提示。 */
    val hintMask: Int = 0,
    val options: List<ZhsOption> = emptyList(),
    val submitTarget: ZhsPoint = ZhsPoint(),
    val closeTarget: ZhsPoint = ZhsPoint(),
    val closeIconTarget: ZhsPoint = ZhsPoint()
)

/**
 * 智慧树播放器只读快照（由纯只读探针脚本返回）。
 *
 * 所有挂课状态机（弹题尝试索引、多选组合进度、答题计数、切课计数、时间戳）
 * 均迁移到 Kotlin 侧维护，探针仅做 DOM 读取与 JSON 序列化。
 */
data class ZhihuishuPlayerStatus(
    val hasVideo: Boolean = false,
    val paused: Boolean = false,
    val ended: Boolean = false,
    val currentTimeSec: Int = 0,
    val durationSec: Int = 0,
    val muted: Boolean = false,
    val playbackRate: Float = 1.0f,
    val viewportWidth: Int = 0,
    val viewportHeight: Int = 0,
    val dismissTarget: ZhsPoint = ZhsPoint(),
    val quiz: ZhsQuizSnapshot = ZhsQuizSnapshot(),
    val playTarget: ZhsPoint = ZhsPoint(),
    val nextTarget: ZhsPoint = ZhsPoint(),
    // 下列字段由 Kotlin 状态机回填，不来自 JS 全局状态
    val quizVisible: Boolean = false,
    val quizAttempt: Int = 0,
    val quizTotal: Int = 0,
    val solvedCount: Int = 0,
    val nextCount: Int = 0,
    val statusText: String = "等待页面加载视频…"
)

/**
 * 智慧树平台 ViewModel（复用 [EduPlatformViewModel] 公共基类）。
 */
class ZhihuishuViewModel(
    private val repository: ZhihuishuRepository
) : EduPlatformViewModel() {

    var snapshot by mutableStateOf<ZhihuishuSnapshot?>(null)
        private set

    var autoMute by mutableStateOf(true)
        private set

    var playbackRate by mutableFloatStateOf(1.0f)
        private set

    var autoNext by mutableStateOf(true)
        private set

    var autoQuiz by mutableStateOf(true)
        private set

    init {
        viewModelScope.launch {
            repository.snapshotFlow.collect { latest ->
                if (latest != null) {
                    snapshot = latest
                }
            }
        }
        refresh(force = true)
    }

    fun updateAutoMute(enabled: Boolean) {
        autoMute = enabled
    }

    fun updatePlaybackRate(rate: Float) {
        // 智慧树仅保留官方合规档位，最高 1.5x。
        playbackRate = rate.coerceIn(1.0f, MAX_PLAYBACK_RATE)
    }

    fun updateAutoNext(enabled: Boolean) {
        autoNext = enabled
    }

    fun updateAutoQuiz(enabled: Boolean) {
        autoQuiz = enabled
    }

    override suspend fun checkHasSession(): Boolean = repository.hasSession()

    override suspend fun onLoadPlatformData() {
        snapshot = repository.loadSnapshot()
    }

    override suspend fun onClearPlatformSession() {
        repository.logout()
        snapshot = null
    }

    companion object {
        const val MAX_PLAYBACK_RATE: Float = 1.5f
        val SUPPORTED_RATES = listOf(1.0f, 1.25f, 1.5f)

        /**
         * 智慧树桌面端（1280px）视口适配脚本：
         * 仅在 onPageFinished 执行一次，避免轮询中反复重写 viewport 触发风控。
         */
        val DESKTOP_VIEWPORT_FIX_SCRIPT = """
            (function() {
                var head = document.head || document.getElementsByTagName('head')[0];
                var vp = document.querySelector('meta[name="viewport"]');
                if (!vp && head) {
                    vp = document.createElement('meta');
                    vp.setAttribute('name', 'viewport');
                    head.appendChild(vp);
                }
                if (vp) {
                    vp.setAttribute('content', 'width=1280, initial-scale=0.32, minimum-scale=0.25, maximum-scale=3.0, user-scalable=yes');
                }
            })();
        """.trimIndent()

        /**
         * 单次应用静音/合规倍速（仅在页面首次就绪、用户主动切换倍速或静音时调用）。
         * 绝不写入任何 window 全局状态，也不修改页面 DOM。
         */
        fun buildPlaybackHelperScript(autoMute: Boolean, playbackRate: Float): String {
            val safeRate = playbackRate.coerceIn(1.0f, MAX_PLAYBACK_RATE)
            return """
                (function() {
                    var videos = document.querySelectorAll('video');
                    for (var i = 0; i < videos.length; i++) {
                        var v = videos[i];
                        v.muted = $autoMute;
                        v.playbackRate = $safeRate;
                    }
                })();
            """.trimIndent()
        }

        /**
         * 用户手动切换播放/暂停（单次 JS 设置 isTrusted 仍为 false，仅用于原生按钮的显式用户手势）。
         */
        fun buildTogglePlayPauseScript(): String = """
            (function() {
                var videos = document.querySelectorAll('video');
                for (var i = 0; i < videos.length; i++) {
                    var v = videos[i];
                    if (v.paused) { v.play().catch(function(){}); } else { v.pause(); }
                }
            })();
        """.trimIndent()

        /**
         * 轻量单次续播兜底脚本：穿透同源 iframe，仅在静音且暂停未结束时调用一次 play()。
         * - 不写任何 window.__zhs* 全局状态；
         * - 不修改 playbackRate / muted / DOM；
         * - play() 的 Promise 拒绝被吞掉，绝不触发异常脚本检测；
         * 供弹题关闭后原生触摸旁同步调用，确保立刻续播。
         */
        fun buildMutedResumeScript(): String = """
            (function() {
                function runInDoc(doc) {
                    if (!doc) return;
                    try {
                        var videos = doc.querySelectorAll('video');
                        for (var i = 0; i < videos.length; i++) {
                            var v = videos[i];
                            if (v.paused && !v.ended && v.muted) { v.play().catch(function(){}); }
                        }
                    } catch (e) {}
                    try {
                        var frames = doc.querySelectorAll('iframe');
                        for (var f = 0; f < frames.length; f++) {
                            try {
                                runInDoc(frames[f].contentDocument || (frames[f].contentWindow && frames[f].contentWindow.document));
                            } catch (e2) {}
                        }
                    } catch (e3) {}
                }
                runInDoc(document);
            })();
        """.trimIndent()

        /**
         * 用户手动触发下一集（显式用户手势，不在自动轮询中调用）。
         */
        fun buildTriggerNextLessonScript(): String = """
            (function() {
                var btns = document.querySelectorAll('button, a, span, div');
                for (var i = 0; i < btns.length; i++) {
                    var t = (btns[i].innerText || '').trim();
                    if (/^(下一节|下一集|下一课|继续学习)$/.test(t) && btns[i].offsetParent !== null) {
                        btns[i].click();
                        break;
                    }
                }
            })();
        """.trimIndent()

        /**
         * 纯只读探测脚本：穿透同源 iframe，只读取 DOM 状态与交互目标坐标，
         * 返回单个 JSON 字符串。不写入 window 全局、不修改 DOM、不派发任何合成事件。
         *
         * 坐标系：所有 x/y 均为「主文档 CSS 视口坐标」，iframe 内元素坐标会叠加其
         * getBoundingClientRect() 左上角偏移，可直接由 Kotlin 侧换算到 WebView 像素。
         */
        fun buildReadOnlyProbeScript(): String = """
            (function() {
                function collectDocs(doc, out) {
                    if (!doc) return;
                    out.push(doc);
                    try {
                        var frames = doc.querySelectorAll('iframe');
                        for (var i = 0; i < frames.length; i++) {
                            try {
                                var d = frames[i].contentDocument || (frames[i].contentWindow && frames[i].contentWindow.document);
                                collectDocs(d, out);
                            } catch (e) {}
                        }
                    } catch (e) {}
                }

                var topDoc = document;
                var docs = [];
                collectDocs(topDoc, docs);
                var vv = topDoc.defaultView || window;
                // 手机 WebView 下 innerWidth 是布局视口宽度，与真实可视视口存在缩放/偏移差。
                // 优先使用 visualViewport 作为坐标系基准，缺失时回退到布局视口。
                var vvp = vv.visualViewport || null;
                var vw = vvp ? vvp.width : (vv.innerWidth || topDoc.documentElement.clientWidth || 1);
                var vh = vvp ? vvp.height : (vv.innerHeight || topDoc.documentElement.clientHeight || 1);

                function isVisible(el) {
                    if (!el) return false;
                    try {
                        var st = vv.getComputedStyle(el);
                        if (st.display === 'none' || st.visibility === 'hidden' || parseFloat(st.opacity || '1') === 0) return false;
                        var r = el.getBoundingClientRect();
                        return r.width > 4 && r.height > 4;
                    } catch (e) { return el.offsetParent !== null; }
                }

                // 真机根因修复：横幅虽 isVisible，但可能被 .v-modal / 弹题弹窗覆盖。
                // 只在主文档上用布局视口坐标做 elementFromPoint 顶层命中校验；
                // 命中元素必须是目标自身、其后代或其祖先，否则说明被遮挡，触摸打不到，放弃。
                function isTopClickable(el, pt, doc) {
                    if (!el || !pt || pt.x < 0 || pt.y < 0) return false;
                    try {
                        // pointOf 返回的是可视视口坐标；elementFromPoint 使用布局视口坐标，需补回偏移。
                        var x = pt.x + (vvp ? (vvp.offsetLeft || 0) : 0);
                        var y = pt.y + (vvp ? (vvp.offsetTop || 0) : 0);
                        var hit = topDoc.elementFromPoint(x, y);
                        if (!hit) return false;
                        return hit === el || el.contains(hit) || hit.contains(el);
                    } catch (e) { return false; }
                }

                // 页面是否存在可见的弹题弹窗：存在时绝不因顶部横幅「不再提示」打断弹题。
                function hasVisibleQuizDialog() {
                    var sels = '.dialog-test, [class*="questionDialog"], [class*="topic-box"], [class*="pop-box"], [role="dialog"]';
                    for (var dq = 0; dq < docs.length; dq++) {
                        try {
                            var qs = docs[dq].querySelectorAll(sels);
                            for (var q = 0; q < qs.length; q++) {
                                if (!isVisible(qs[q])) continue;
                                var qt = (qs[q].innerText || '');
                                if (/弹题测验|单选题|多选题|回答正确|答对了/.test(qt)) return true;
                                if (qs[q].querySelectorAll('.topic-item, .option-item, input[type="radio"], input[type="checkbox"]').length > 0) return true;
                            }
                        } catch (e) {}
                    }
                    return false;
                }

                // 把元素中心换算成主文档 CSS 视口坐标（叠加所有同源 iframe 的偏移）。
                function pointOf(el, doc) {
                    if (!el || !isVisible(el)) return { x: -1, y: -1 };
                    try {
                        var r = el.getBoundingClientRect();
                        var x = r.left + r.width / 2;
                        var y = r.top + r.height / 2;
                        var d = doc;
                        while (d && d !== topDoc) {
                            var owner = null;
                            for (var k = 0; k < docs.length; k++) {
                                try {
                                    var fr = docs[k].querySelectorAll('iframe');
                                    for (var f = 0; f < fr.length; f++) {
                                        if ((fr[f].contentDocument || (fr[f].contentWindow && fr[f].contentWindow.document)) === d) { owner = fr[f]; break; }
                                    }
                                } catch (e) {}
                                if (owner) break;
                            }
                            if (!owner) break;
                            var ir = owner.getBoundingClientRect();
                            x += ir.left; y += ir.top;
                            d = owner.ownerDocument;
                        }
                        // getBoundingClientRect 基于布局视口；减去可视视口偏移才是真实触摸坐标。
                        if (vvp) {
                            x -= vvp.offsetLeft || 0;
                            y -= vvp.offsetTop || 0;
                        }
                        if (x < 0 || y < 0 || x > vw || y > vh) return { x: -1, y: -1 };
                        return { x: Math.round(x * 10) / 10, y: Math.round(y * 10) / 10 };
                    } catch (e) { return { x: -1, y: -1 }; }
                }

                function findActionBtn(root, regex, doc) {
                    if (!root) return { x: -1, y: -1 };
                    var btns = root.querySelectorAll('button, .btn, [role="button"], a, span, div');
                    var best = null;
                    for (var i = 0; i < btns.length; i++) {
                        var b = btns[i];
                        if (!isVisible(b)) continue;
                        var t = (b.innerText || '').trim().replace(/\s+/g, '');
                        if (t.length === 0 || t.length > 8 || !regex.test(t)) continue;
                        if (b.disabled || b.classList.contains('is-disabled') || b.classList.contains('disabled')) continue;
                        if (!best || b.children.length <= best.children.length) best = b;
                    }
                    return pointOf(best, doc);
                }

                function isOptionSelected(opt) {
                    if (!opt) return false;
                    if (opt.classList.contains('is-checked') || opt.classList.contains('active') ||
                        opt.classList.contains('selected') || opt.classList.contains('checked')) return true;
                    if (opt.getAttribute('aria-checked') === 'true') return true;
                    var inp = opt.querySelector('input[type="radio"], input[type="checkbox"]');
                    return !!(inp && inp.checked);
                }

                // 0. 查找非弹题类遮挡提示窗的关闭坐标（只读，不点击、不隐藏 DOM）
                //    顶层命中校验：被 .v-modal / 弹题弹窗遮挡的横幅不可点击，必须放弃。
                var dismiss = { x: -1, y: -1 };
                var quizDialogVisible = hasVisibleQuizDialog();
                for (var d0 = 0; d0 < docs.length && dismiss.x < 0; d0++) {
                    try {
                        var btns = docs[d0].querySelectorAll('button, span, a, div');
                        for (var bi = 0; bi < btns.length; bi++) {
                            var b = btns[bi];
                            if ((b.innerText || '').trim() !== '不再提示' || !isVisible(b)) continue;
                            // 弹题可见时直接跳过顶部横幅「不再提示」，绝不因它打断弹题。
                            if (quizDialogVisible) continue;
                            var bp = pointOf(b, docs[d0]);
                            if (bp.x >= 0 && isTopClickable(b, bp, docs[d0])) { dismiss = bp; break; }
                        }
                        if (dismiss.x < 0) {
                            var dlgs = docs[d0].querySelectorAll('.el-dialog__wrapper, .el-dialog, [role="dialog"], [class*="dialog"], [class*="modal"], [class*="guide"]');
                            for (var di = 0; di < dlgs.length; di++) {
                                var dlg = dlgs[di];
                                if (!isVisible(dlg)) continue;
                                var txt = dlg.innerText || '';
                                if (!/欢迎你加入课程|本次课程学校未设置补考|火狐浏览器|感谢你选择修读/.test(txt)) continue;
                                if (/弹题测验|单选题|多选题|回答正确|答对了/.test(txt)) continue;
                                if (dlg.querySelectorAll('.topic-item, .option-item, input[type="radio"], input[type="checkbox"]').length > 0) continue;
                                var x = dlg.querySelector('.el-dialog__headerbtn, [aria-label="Close"], [class*="close"], [class*="Close"], i.iconfont');
                                if (!x || !isVisible(x)) continue;
                                var xp = pointOf(x, docs[d0]);
                                if (xp.x >= 0 && isTopClickable(x, xp, docs[d0])) { dismiss = xp; break; }
                            }
                        }
                    } catch (e) {}
                }

                // 1. 视频状态（只读）
                var video = null;
                for (var d1 = 0; d1 < docs.length; d1++) {
                    try {
                        var vs = docs[d1].querySelectorAll('video');
                        for (var vi = 0; vi < vs.length; vi++) {
                            if (!video || (vs[vi].duration > 0 && (video.duration || 0) <= 0)) video = vs[vi];
                        }
                    } catch (e) {}
                }
                var playTarget = { x: -1, y: -1 };
                var vDoc = null;
                // 优先查找播放器控制栏的播放按钮（原生触摸它是可信手势，最易触发恢复播放）。
                var playBtnSel = '.playButton, #playButton, .vjs-play-control, .vjs-big-play-button, .play-btn, [class*="play-btn"], [class*="playButton"], [title="播放"], [aria-label="Play"]';
                for (var d2 = 0; d2 < docs.length && playTarget.x < 0; d2++) {
                    try {
                        var ctrls = docs[d2].querySelectorAll(playBtnSel);
                        for (var cb = 0; cb < ctrls.length; cb++) {
                            if (!isVisible(ctrls[cb]) || ctrls[cb].disabled) continue;
                            var cp = pointOf(ctrls[cb], docs[d2]);
                            if (cp.x >= 0 && isTopClickable(ctrls[cb], cp, docs[d2])) { playTarget = cp; break; }
                        }
                        if (playTarget.x < 0) {
                            var vids = docs[d2].querySelectorAll('video');
                            for (var vj = 0; vj < vids.length; vj++) {
                                if (vids[vj] !== video) continue;
                                var wrap = video.closest('.video-player, .player, [class*="player"], [class*="video-wrap"]') || video.parentElement;
                                var bigBtn = wrap && wrap.querySelector('.vjs-big-play-button, .play-btn, [class*="play-btn"], [class*="playButton"]');
                                playTarget = pointOf(bigBtn && isVisible(bigBtn) ? bigBtn : video, docs[d2]);
                                vDoc = docs[d2];
                                break;
                            }
                        }
                    } catch (e) {}
                }
                if (playTarget.x < 0 && video) {
                    var vr = video.getBoundingClientRect();
                    playTarget = { x: vr.left + vr.width / 2, y: vr.top + vr.height / 2 };
                }

                // 2. 弹题只读探测
                var quiz = { visible: false, questionKey: '', isMulti: false, answeredRight: false, hintMask: 0,
                             options: [], submitTarget: { x: -1, y: -1 },
                             closeTarget: { x: -1, y: -1 }, closeIconTarget: { x: -1, y: -1 } };
                var dialogSel = '.dialog-test, .el-dialog__wrapper, .el-dialog, [class*="questionDialog"], [class*="topic-box"], [class*="pop-box"], [role="dialog"]';
                var quizDialog = null, quizDoc = null, quizOpts = [];
                for (var d3 = 0; d3 < docs.length && !quizDialog; d3++) {
                    try {
                        var dialogs = docs[d3].querySelectorAll(dialogSel);
                        for (var qi = 0; qi < dialogs.length; qi++) {
                            var qd = dialogs[qi];
                            if (!isVisible(qd)) continue;
                            var qr = qd.getBoundingClientRect();
                            if (qr.width < 160 || qr.height < 100) continue;
                            var qtxt = (qd.innerText || '').trim();
                            var raw = Array.prototype.slice.call(qd.querySelectorAll('.topic-item, .option-item, .el-radio, .el-checkbox, li[class*="option"], label[class*="radio"], label[class*="checkbox"]'));
                            var opts = raw.filter(isVisible);
                            if (opts.length < 2) {
                                var fb = Array.prototype.slice.call(qd.querySelectorAll('li, label')).filter(function(el) {
                                    if (!isVisible(el)) return false;
                                    var t = (el.innerText || '').trim();
                                    return /^[A-F][.、\s]/.test(t) || !!el.querySelector('input[type="radio"], input[type="checkbox"]');
                                });
                                if (fb.length >= 2) opts = fb;
                            }
                            opts = opts.filter(function(el) {
                                for (var oi = 0; oi < opts.length; oi++) {
                                    if (opts[oi] !== el && opts[oi].contains(el)) return false;
                                }
                                return true;
                            });
                            if (opts.length >= 2 || /回答正确|答对了|弹题|单选题|多选题/.test(qtxt)) {
                                quizDialog = qd; quizDoc = docs[d3]; quizOpts = opts;
                                break;
                            }
                        }
                    } catch (e) {}
                }
                if (quizDialog) {
                    quiz.visible = true;
                    var dt = (quizDialog.innerText || '').replace(/\s+/g, ' ').trim();
                    quiz.questionKey = dt.slice(0, 72) + '|' + quizOpts.length + '|' +
                        ((quizDialog.querySelector('.el-checkbox, input[type="checkbox"]') || /多选|多项选择/.test(dt)) ? 'multi' : 'single');
                    quiz.isMulti = !!(quizDialog.querySelector('.el-checkbox, input[type="checkbox"]') || /多选|多项选择/.test(dt));
                    // 「错误 … 正确答案：C」不得误判为答对：错误词优先，其次必须有明确正确标志。
                    // 独立词「正确」需带边界，避免把「正确答案」整体当作正确提示。
                    var hasError = /回答错误|答错了|答错|未做答/.test(dt);
                    var hasCorrectMark = /回答正确|答对了|恭喜|已答对/.test(dt) ||
                        /(?:^|[\s\n【])正确(?:[\s\n】]|$)/.test(dt) ||
                        !!quizDialog.querySelector('.right, .correct, .el-icon-success, .icon-correct, [class*="right-ans"]');
                    quiz.answeredRight = !hasError && hasCorrectMark;
                    // 页面已给出「正确答案：X」时解析为位掩码（A=0..F=5），供状态机优先精准作答。
                    quiz.hintMask = 0;
                    var hintMatch = dt.match(/正确答案[：:]\s*([A-F](?:[\s,，、]*[A-F])*)/);
                    if (hintMatch && hintMatch[1]) {
                        var letters = hintMatch[1].match(/[A-F]/g) || [];
                        for (var hi = 0; hi < letters.length; hi++) {
                            quiz.hintMask |= (1 << (letters[hi].charCodeAt(0) - 65));
                        }
                    }
                    for (var oi2 = 0; oi2 < quizOpts.length; oi2++) {
                        var p = pointOf(quizOpts[oi2], quizDoc);
                        quiz.options.push({ x: p.x, y: p.y, selected: isOptionSelected(quizOpts[oi2]) });
                    }
                    quiz.submitTarget = findActionBtn(quizDialog, /^(确定|提交|确认|下一题)$/, quizDoc);
                    quiz.closeTarget = findActionBtn(quizDialog, /^(关闭|继续播放|完成|我知道了)$/, quizDoc);
                    // 右上角 × 图标独立探测，供答对后关闭按钮仍遮挡时回退使用。
                    quiz.closeIconTarget = pointOf(quizDialog.querySelector('.el-dialog__headerbtn, [aria-label="Close"], .close, .icon-close'), quizDoc);
                }

                // 3. 下一节坐标（只读）
                var nextTarget = { x: -1, y: -1 };
                for (var d4 = 0; d4 < docs.length && nextTarget.x < 0; d4++) {
                    try {
                        var all = docs[d4].querySelectorAll('button, a, span, div');
                        for (var ni = 0; ni < all.length; ni++) {
                            var nt = (all[ni].innerText || '').trim();
                            if (/^(下一节|下一集|下一课|继续学习)$/.test(nt) && isVisible(all[ni])) {
                                nextTarget = pointOf(all[ni], docs[d4]);
                                if (nextTarget.x >= 0) break;
                            }
                        }
                        if (nextTarget.x < 0) {
                            var active = docs[d4].querySelector('.current_play, li.active, [class*="playing"], [class*="current_lesson"]');
                            if (active) {
                                var items = Array.prototype.slice.call(docs[d4].querySelectorAll('.catalog-list li, .chapter-list li, .video-list li, li.clearfix, [class*="lesson-item"], [class*="video-item"]'));
                                var idx = items.indexOf(active);
                                if (idx >= 0 && idx + 1 < items.length) nextTarget = pointOf(items[idx + 1], docs[d4]);
                            }
                        }
                    } catch (e) {}
                }

                return JSON.stringify({
                    hasVideo: !!video,
                    paused: video ? !!video.paused : false,
                    ended: video ? !!video.ended : false,
                    currentTimeSec: video && isFinite(video.currentTime) ? Math.floor(video.currentTime) : 0,
                    durationSec: video && isFinite(video.duration) ? Math.floor(video.duration) : 0,
                    muted: video ? !!video.muted : true,
                    playbackRate: video ? (video.playbackRate || 1) : 1,
                    viewportWidth: vw,
                    viewportHeight: vh,
                    dismissTarget: dismiss,
                    quiz: quiz,
                    playTarget: playTarget,
                    nextTarget: nextTarget
                });
            })();
        """.trimIndent()

        /**
         * 解析只读探针 JSON。空值、非法 JSON、字段类型异常均安全兜底。
         */
        fun parsePlayerStatus(raw: String?): ZhihuishuPlayerStatus? {
            val obj = parseProbeObject(raw) ?: return null
            val quiz = parseQuiz(obj.obj("quiz"))
            return ZhihuishuPlayerStatus(
                hasVideo = obj.bool("hasVideo"),
                paused = obj.bool("paused"),
                ended = obj.bool("ended"),
                currentTimeSec = obj.int("currentTimeSec"),
                durationSec = obj.int("durationSec"),
                muted = obj.bool("muted"),
                playbackRate = obj.double("playbackRate", 1.0).toFloat().coerceIn(1.0f, MAX_PLAYBACK_RATE),
                viewportWidth = obj.int("viewportWidth").coerceAtLeast(0),
                viewportHeight = obj.int("viewportHeight").coerceAtLeast(0),
                dismissTarget = parsePoint(obj.obj("dismissTarget")),
                quiz = quiz,
                playTarget = parsePoint(obj.obj("playTarget")),
                nextTarget = parsePoint(obj.obj("nextTarget")),
                quizVisible = quiz.visible
            )
        }

        private fun parseProbeObject(raw: String?): JsonObject? {
            if (raw.isNullOrBlank() || raw == "null") return null
            val unquoted = if (raw.trim().startsWith("\"") && raw.trim().endsWith("\"")) {
                runCatching {
                    val parsed = JsonParser.parseString(raw)
                    if (parsed.isJsonPrimitive && parsed.asJsonPrimitive.isString) parsed.asString else raw
                }.getOrNull() ?: raw
            } else {
                raw
            }
            return runCatching {
                val parsed = JsonParser.parseString(unquoted)
                if (parsed.isJsonObject) parsed.asJsonObject else null
            }.getOrNull()
        }

        private fun JsonObject?.obj(name: String): JsonObject? =
            this?.get(name)?.takeIf { it.isJsonObject }?.asJsonObject

        private fun JsonObject?.bool(name: String): Boolean =
            this?.get(name)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean }?.asBoolean ?: false

        private fun JsonObject?.int(name: String): Int =
            this?.get(name)?.let { e ->
                runCatching {
                    if (e.isJsonPrimitive && e.asJsonPrimitive.isNumber) e.asInt else 0
                }.getOrDefault(0)
            } ?: 0

        private fun JsonObject?.double(name: String, fallback: Double): Double =
            this?.get(name)?.let { e ->
                runCatching {
                    if (e.isJsonPrimitive && e.asJsonPrimitive.isNumber) e.asDouble else fallback
                }.getOrDefault(fallback)
            } ?: fallback

        private fun JsonObject?.string(name: String): String =
            this?.get(name)?.let { e ->
                runCatching {
                    if (e.isJsonPrimitive && e.asJsonPrimitive.isString) e.asString else ""
                }.getOrDefault("")
            } ?: ""

        private fun parsePoint(value: JsonObject?): ZhsPoint {
            if (value == null) return ZhsPoint()
            val x = value.double("x", Double.NaN).toFloat()
            val y = value.double("y", Double.NaN).toFloat()
            if (!x.isFinite() || !y.isFinite() || x < 0f || y < 0f) return ZhsPoint()
            return ZhsPoint(x, y)
        }

        private fun parseQuiz(value: JsonObject?): ZhsQuizSnapshot {
            if (value == null) return ZhsQuizSnapshot()
            val opts = mutableListOf<ZhsOption>()
            value.get("options")?.takeIf { it.isJsonArray }?.asJsonArray?.let { arr ->
                for (e: JsonElement in arr) {
                    val o = e.takeIf { it.isJsonObject }?.asJsonObject ?: continue
                    val p = parsePoint(o)
                    if (p.isValid) opts.add(ZhsOption(p.x, p.y, o.bool("selected")))
                }
            }
            return ZhsQuizSnapshot(
                visible = value.bool("visible"),
                questionKey = value.string("questionKey"),
                isMulti = value.bool("isMulti"),
                answeredRight = value.bool("answeredRight"),
                hintMask = value.int("hintMask").coerceIn(0, 0x3F),
                options = opts,
                submitTarget = parsePoint(value.obj("submitTarget")),
                closeTarget = parsePoint(value.obj("closeTarget")),
                closeIconTarget = parsePoint(value.obj("closeIconTarget"))
            )
        }

        fun parsePoint(raw: String?): ZhsPoint = parsePoint(parseProbeObject(raw))

        /**
         * 多选组合掩码生成：优先 2 项及以上组合（按 popcount 从小到大、组内按位序），
         * 最后再兜底全部单项。最多覆盖前 6 个选项。
         */
        fun buildMultiMasks(n: Int): List<Int> {
            val capped = n.coerceIn(0, 6)
            if (capped == 0) return emptyList()
            val masks = mutableListOf<Int>()
            for (popCount in 2..capped) {
                for (mask in 1 until (1 shl capped)) {
                    if (mask.countOneBits() == popCount) masks.add(mask)
                }
            }
            for (single in 0 until capped) masks.add(1 shl single)
            return masks
        }

        /**
         * CSS 视口坐标 → WebView 本地像素坐标映射。
         * 坐标越界（<=0 视口/负坐标/x>视口宽/y>视口高）返回 null，调用方必须跳过派发。
         */
        fun mapCssToWebView(point: ZhsPoint, viewportW: Int, viewportH: Int, webW: Int, webH: Int): Pair<Float, Float>? {
            if (!point.isValid || viewportW <= 0 || viewportH <= 0 || webW <= 0 || webH <= 0) return null
            if (point.x > viewportW.toFloat() || point.y > viewportH.toFloat()) return null
            val px = point.x * webW / viewportW
            val py = point.y * webH / viewportH
            if (px < 0f || py < 0f || px > webW.toFloat() || py > webH.toFloat()) return null
            return px to py
        }

        /**
         * 单题最大尝试次数上限（防止死循环）。
         */
        fun maxAttemptsFor(isMulti: Boolean, optionCount: Int): Int =
            if (isMulti) buildMultiMasks(optionCount).size else (optionCount * 2).coerceAtMost(12)

        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                ZhihuishuViewModel(repository = AppContainer.zhihuishuRepository)
            }
        }
    }
}
