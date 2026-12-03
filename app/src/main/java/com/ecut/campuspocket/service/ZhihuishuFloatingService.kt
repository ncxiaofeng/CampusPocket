package com.ecut.campuspocket.service

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.ecut.campuspocket.AppContainer
import com.ecut.campuspocket.MainActivity
import com.ecut.campuspocket.R
import com.ecut.campuspocket.navigation.Routes
import com.ecut.campuspocket.network.CampusEndpoints
import com.ecut.campuspocket.ui.components.wrapIframeJs
import com.ecut.campuspocket.ui.screens.NativeTouchDispatcher
import com.ecut.campuspocket.ui.screens.WatchMachineState
import com.ecut.campuspocket.ui.screens.ZhihuishuViewModel
import com.ecut.campuspocket.ui.screens.decideWatchAction
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.random.Random

/** 悬浮挂课运行状态（供 ZhihuishuScreen 观察）。 */
data class ZhihuishuFloatingState(
    val running: Boolean = false,
    val title: String = "",
    val currentTimeSec: Int = 0,
    val durationSec: Int = 0,
    val solvedCount: Int = 0,
    val nextCount: Int = 0,
    val paused: Boolean = false,
    val statusText: String = ""
)

/**
 * 纯逻辑：胶囊松手后的贴边吸附坐标。
 * 靠近左侧（含中点偏左）吸附 x=edgePadding，否则吸附 x=screenWidth-viewWidth-edgePadding；
 * y 钳制在 [edgePadding, screenHeight-viewHeight-edgePadding] 内。
 */
/** 与前台页一致的秒数格式化（mm:ss）。 */
internal fun formatFloatingMediaSec(sec: Int): String {
    val s = sec.coerceAtLeast(0)
    return "%02d:%02d".format(s / 60, s % 60)
}

internal fun snapToEdge(
    x: Int,
    y: Int,
    viewWidth: Int,
    viewHeight: Int,
    screenWidth: Int,
    screenHeight: Int,
    edgePadding: Int = 12
): Pair<Int, Int> {
    val w = viewWidth.coerceAtLeast(1)
    val h = viewHeight.coerceAtLeast(1)
    val sw = screenWidth.coerceAtLeast(w + 2 * edgePadding)
    val sh = screenHeight.coerceAtLeast(h + 2 * edgePadding)
    val snappedX = if (x + w / 2 < sw / 2) edgePadding else sw - w - edgePadding
    val maxY = (sh - h - edgePadding).coerceAtLeast(edgePadding)
    val snappedY = y.coerceIn(edgePadding, maxY)
    return snappedX to snappedY
}

class ZhihuishuFloatingService : Service() {

    companion object {
        private const val CHANNEL_ID = "zhihuishu_floating_watch"
        private const val NOTIFICATION_ID = 20260705

        const val ACTION_START = "com.ecut.campuspocket.zhihuishu.floating.START"
        const val ACTION_STOP = "com.ecut.campuspocket.zhihuishu.floating.STOP"
        const val ACTION_TOGGLE_PREVIEW = "com.ecut.campuspocket.zhihuishu.floating.TOGGLE_PREVIEW"
        const val ACTION_RETURN = "com.ecut.campuspocket.zhihuishu.floating.RETURN"

        const val EXTRA_URL = "url"
        const val EXTRA_TITLE = "title"
        const val EXTRA_AUTO_MUTE = "auto_mute"
        const val EXTRA_RATE = "rate"
        const val EXTRA_AUTO_NEXT = "auto_next"
        const val EXTRA_AUTO_QUIZ = "auto_quiz"

        private val _stateFlow = MutableStateFlow(ZhihuishuFloatingState())
        val stateFlow: StateFlow<ZhihuishuFloatingState> = _stateFlow.asStateFlow()

        fun start(
            context: Context,
            url: String,
            title: String,
            autoMute: Boolean,
            playbackRate: Float,
            autoNext: Boolean,
            autoQuiz: Boolean
        ) {
            if (!Settings.canDrawOverlays(context)) return
            val intent = Intent(context, ZhihuishuFloatingService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_URL, url)
                putExtra(EXTRA_TITLE, title)
                putExtra(EXTRA_AUTO_MUTE, autoMute)
                putExtra(EXTRA_RATE, playbackRate)
                putExtra(EXTRA_AUTO_NEXT, autoNext)
                putExtra(EXTRA_AUTO_QUIZ, autoQuiz)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, ZhihuishuFloatingService::class.java).apply { action = ACTION_STOP }
            runCatching { context.startService(intent) }
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val dispatcher = NativeTouchDispatcher()

    private var windowManager: WindowManager? = null
    private var webView: WebView? = null
    private var webParams: WindowManager.LayoutParams? = null
    private var capsule: View? = null
    private var capsuleParams: WindowManager.LayoutParams? = null
    private var capsuleStatus: TextView? = null
    private var capsuleActions: View? = null
    private var togglePreviewButton: Button? = null

    private var machine = WatchMachineState()
    private var running = false
    private var expanded = false
    private var previewVisible = false

    private var currentUrl = CampusEndpoints.ZHIHUISHU_STUDY_HALL_URL
    private var currentTitle = "智慧树挂课"
    private var currentAutoMute = true
    private var currentRate = 1.0f
    private var currentAutoNext = true
    private var currentAutoQuiz = true

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_TOGGLE_PREVIEW -> {
                togglePreview()
                return START_STICKY
            }
            ACTION_RETURN -> {
                openApp()
                return START_STICKY
            }
            else -> {
                intent?.let {
                    currentUrl = it.getStringExtra(EXTRA_URL).takeUnless { s -> s.isNullOrBlank() }
                        ?: CampusEndpoints.ZHIHUISHU_STUDY_HALL_URL
                    currentTitle = it.getStringExtra(EXTRA_TITLE).takeUnless { s -> s.isNullOrBlank() }
                        ?: "智慧树挂课"
                    currentAutoMute = it.getBooleanExtra(EXTRA_AUTO_MUTE, true)
                    currentRate = it.getFloatExtra(EXTRA_RATE, 1.0f).coerceIn(1.0f, ZhihuishuViewModel.MAX_PLAYBACK_RATE)
                    currentAutoNext = it.getBooleanExtra(EXTRA_AUTO_NEXT, true)
                    currentAutoQuiz = it.getBooleanExtra(EXTRA_AUTO_QUIZ, true)
                }
                if (!running) startFloating()
                return START_STICKY
            }
        }
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    "智慧树悬浮挂课",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "贴边悬浮挂课时的常驻状态与快捷操作"
                    setSound(null, null)
                    enableVibration(false)
                }
            )
        }
    }

    private fun buildNotification(state: ZhihuishuFloatingState): Notification {
        ensureChannel()
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(MainActivity.EXTRA_OPEN_ROUTE, Routes.ZHIHUISHU)
        }
        val openPi = PendingIntent.getActivity(
            this, 1, openIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = Intent(this, ZhihuishuFloatingService::class.java).apply { action = ACTION_STOP }
        val stopPi = PendingIntent.getService(
            this, 2, stopIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val progress = if (state.durationSec > 0) {
            "${formatFloatingMediaSec(state.currentTimeSec)}/${formatFloatingMediaSec(state.durationSec)}"
        } else {
            state.statusText.ifBlank { "挂课中" }
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_frozen_foreground)
            .setContentTitle("智慧树悬浮挂课 · $progress")
            .setContentText("过题 ${state.solvedCount} · 切课 ${state.nextCount} · ${state.statusText}")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(openPi)
            .addAction(android.R.drawable.ic_media_play, "返回应用", openPi)
            .addAction(android.R.drawable.ic_delete, "停止挂课", stopPi)
            .build()
    }

    private fun postNotification(state: ZhihuishuFloatingState) {
        runCatching {
            ServiceCompat.startForeground(
                this, NOTIFICATION_ID, buildNotification(state),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        }
        runCatching { NotificationManagerCompat.from(this).notify(NOTIFICATION_ID, buildNotification(state)) }
    }

    @SuppressLint("SetJavaScriptEnabled", "InflateParams")
    private fun startFloating() {
        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return
        }
        ensureChannel()
        val state = ZhihuishuFloatingState(running = true, title = currentTitle, statusText = "正在加载课程…")
        _stateFlow.value = state
        postNotification(state)

        val wm = getSystemService(WindowManager::class.java) ?: run {
            stopSelf()
            return
        }
        windowManager = wm

        addWebViewOverlay(wm)
        addCapsuleOverlay(wm)
        running = true
        startPolling()
    }

    private fun screenBounds(): Pair<Int, Int> {
        val wm = windowManager ?: return 1080 to 1920
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val b = wm.currentWindowMetrics.bounds
            b.width() to b.height()
        } else {
            val dm = android.util.DisplayMetrics()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealMetrics(dm)
            dm.widthPixels to dm.heightPixels
        }
    }

    private fun dp(value: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, resources.displayMetrics).toInt()

    private fun baseOverlayFlags(collapsed: Boolean): Int {
        var flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        if (collapsed) {
            flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        } else {
            flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
        }
        return flags
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun addWebViewOverlay(wm: WindowManager) {
        val ctx = applicationContext
        val wv = WebView(ctx)
        wv.setBackgroundColor(Color.TRANSPARENT)
        wv.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            useWideViewPort = true
            loadWithOverviewMode = true
            mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            userAgentString = CampusEndpoints.DESKTOP_USER_AGENT
        }
        CookieManager.getInstance().setAcceptThirdPartyCookies(wv, true)
        wv.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                view?.evaluateJavascript(wrapIframeJs(ZhihuishuViewModel.DESKTOP_VIEWPORT_FIX_SCRIPT), null)
                view?.evaluateJavascript(
                    wrapIframeJs(ZhihuishuViewModel.buildPlaybackHelperScript(currentAutoMute, currentRate)),
                    null
                )
            }
        }
        webView = wv

        val (screenW, screenH) = screenBounds()
        val width = dp(320f)
        val height = dp(200f)
        val params = WindowManager.LayoutParams(
            width, height,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            baseOverlayFlags(collapsed = true),
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (screenW - width - dp(16f)).coerceAtLeast(0)
            y = dp(96f)
            alpha = 0.01f
        }
        webParams = params
        runCatching { wm.addView(wv, params) }

        // Cookie 预注入后再加载，确保与前台页使用同一登录态。
        scope.launch {
            withContext(Dispatchers.IO) {
                val cm = CookieManager.getInstance()
                cm.setAcceptCookie(true)
                for (host in CampusEndpoints.ZHIHUISHU_HOSTS) {
                    runCatching {
                        val rows = AppContainer.authRepository.loadCookiesForHost(host)
                        for (c in rows) {
                            val cleanDomain = c.domain.trimStart('.').ifBlank { host }
                            val domainAttr = if (c.domain.startsWith(".")) "; Domain=${c.domain}" else ""
                            cm.setCookie(
                                "https://$cleanDomain",
                                "${c.name}=${c.value}; Path=${c.path.ifBlank { "/" }}$domainAttr"
                            )
                        }
                    }
                }
                cm.flush()
            }
            if (!running) return@launch
            wv.loadUrl(currentUrl)
        }
    }

    private fun glassDrawable(dark: Boolean): GradientDrawable {
        val bg = if (dark) Color.argb(178, 20, 26, 38) else Color.argb(196, 250, 252, 255)
        val stroke = if (dark) Color.argb(90, 190, 205, 230) else Color.argb(140, 255, 255, 255)
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(22f).toFloat()
            setColor(bg)
            setStroke(1, stroke)
        }
    }

    @SuppressLint("InflateParams")
    private fun addCapsuleOverlay(wm: WindowManager) {
        val ctx = applicationContext
        val dark = (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        val root = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val status = TextView(ctx).apply {
            text = "智 · 加载中…"
            textSize = 13f
            setTextColor(if (dark) Color.WHITE else Color.rgb(24, 32, 48))
            gravity = Gravity.CENTER_VERTICAL
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(16f), dp(10f), dp(16f), dp(10f))
        }
        capsuleStatus = status
        root.addView(status, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        val actions = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            visibility = View.GONE
            setPadding(dp(8f), 0, dp(8f), dp(8f))
        }
        fun action(label: String, onClick: () -> Unit): Button = Button(ctx).apply {
            text = label
            textSize = 11f
            isAllCaps = false
            minimumWidth = 0
            minHeight = 0
            setPadding(dp(6f), dp(4f), dp(6f), dp(4f))
            setBackgroundColor(Color.TRANSPARENT)
            setTextColor(if (dark) Color.rgb(180, 220, 255) else Color.rgb(20, 90, 180))
            setOnClickListener { onClick() }
        }
        actions.addView(action("播放/暂停") { togglePlayPause() })
        val previewBtn = action("小窗开") { togglePreview() }
        togglePreviewButton = previewBtn
        actions.addView(previewBtn)
        actions.addView(action("回全屏") { openApp() })
        actions.addView(action("结束") { stopSelf() })
        capsuleActions = actions
        root.addView(actions, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        root.background = glassDrawable(dark)
        capsule = root

        val (screenW, screenH) = screenBounds()
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 0
            y = dp(160f)
        }
        capsuleParams = params

        var downX = 0
        var downY = 0
        var touchX = 0f
        var touchY = 0f
        var moved = false
        root.setOnTouchListener { v, event ->
            val p = capsuleParams ?: return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = p.x; downY = p.y
                    touchX = event.rawX; touchY = event.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchX).toInt()
                    val dy = (event.rawY - touchY).toInt()
                    if (abs(dx) > 8 || abs(dy) > 8) moved = true
                    if (moved) {
                        p.x = downX + dx
                        p.y = downY + dy
                        runCatching { wm.updateViewLayout(v, p) }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (moved) {
                        val (sx, sy) = snapToEdge(
                            p.x, p.y, v.width, v.height, screenW, screenH, dp(12f)
                        )
                        p.x = sx; p.y = sy
                        runCatching { wm.updateViewLayout(v, p) }
                    } else {
                        toggleExpanded()
                    }
                    true
                }
                else -> false
            }
        }
        runCatching { wm.addView(root, params) }
    }

    private fun toggleExpanded() {
        expanded = !expanded
        capsuleActions?.visibility = if (expanded) View.VISIBLE else View.GONE
        updateCapsuleText()
    }

    private fun togglePlayPause() {
        webView?.evaluateJavascript(wrapIframeJs(ZhihuishuViewModel.buildTogglePlayPauseScript()), null)
    }

    private fun openApp() {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(MainActivity.EXTRA_OPEN_ROUTE, Routes.ZHIHUISHU)
        }
        runCatching { startActivity(intent) }
    }

    private fun togglePreview() {
        previewVisible = !previewVisible
        val wv = webView
        val p = webParams
        val wm = windowManager
        if (wv != null && p != null && wm != null) {
            p.flags = baseOverlayFlags(collapsed = !previewVisible)
            p.alpha = if (previewVisible) 1f else 0.01f
            runCatching { wm.updateViewLayout(wv, p) }
        }
        togglePreviewButton?.text = if (previewVisible) "小窗关" else "小窗开"
        updateCapsuleText()
    }

    private fun updateCapsuleText() {
        val s = _stateFlow.value
        val progress = if (s.durationSec > 0) {
            "${formatFloatingMediaSec(s.currentTimeSec)}/${formatFloatingMediaSec(s.durationSec)}"
        } else {
            "加载中"
        }
        val solved = if (s.solvedCount > 0) " · 过题${s.solvedCount}" else ""
        capsuleStatus?.text = "智 · $progress$solved"
    }

    private fun startPolling() {
        scope.launch {
            while (running) {
                delay(2200L + Random.nextLong(0, 601))
                val wv = webView ?: continue
                val raw = suspendCoroutineEvaluateJavascript(wv, ZhihuishuViewModel.buildReadOnlyProbeScript())
                val parsed = ZhihuishuViewModel.parsePlayerStatus(raw) ?: continue
                val decision = decideWatchAction(
                    status = parsed,
                    state = machine,
                    autoNext = currentAutoNext,
                    autoQuiz = currentAutoQuiz,
                    now = System.currentTimeMillis()
                )
                machine = decision.state
                val touches = decision.touches.mapNotNull { point ->
                    ZhihuishuViewModel.mapCssToWebView(
                        point, parsed.viewportWidth, parsed.viewportHeight, wv.width, wv.height
                    )
                }
                if (touches.isNotEmpty()) dispatcher.dispatchSequence(wv, touches)
                if (decision.statusText == "正在恢复播放…" && parsed.paused && !parsed.ended && parsed.muted) {
                    wv.evaluateJavascript(ZhihuishuViewModel.buildMutedResumeScript(), null)
                }
                val state = ZhihuishuFloatingState(
                    running = true,
                    title = currentTitle,
                    currentTimeSec = parsed.currentTimeSec,
                    durationSec = parsed.durationSec,
                    solvedCount = decision.state.solvedCount,
                    nextCount = decision.state.nextCount,
                    paused = parsed.paused,
                    statusText = decision.statusText
                )
                _stateFlow.value = state
                updateCapsuleText()
                postNotification(state)
            }
        }
    }

    /** 同步等待 evaluateJavascript 结果（用于协程轮询，超时返回 null）。 */
    private suspend fun suspendCoroutineEvaluateJavascript(wv: WebView, script: String): String? =
        kotlinx.coroutines.suspendCancellableCoroutine { cont ->
            wv.evaluateJavascript(script) { raw ->
                if (cont.isActive) cont.resume(raw) {}
            }
        }

    private fun removeOverlays() {
        val wm = windowManager
        if (wm != null) {
            capsule?.let { runCatching { wm.removeView(it) } }
            webView?.let { runCatching { wm.removeView(it) } }
        }
        capsule = null
        capsuleParams = null
        capsuleStatus = null
        capsuleActions = null
        togglePreviewButton = null
        webParams = null
        webView?.let { wv ->
            wv.stopLoading()
            wv.loadUrl("about:blank")
            wv.clearHistory()
            wv.removeAllViews()
            wv.destroy()
        }
        webView = null
        windowManager = null
    }

    override fun onDestroy() {
        running = false
        scope.cancel()
        dispatcher.dispose()
        removeOverlays()
        _stateFlow.value = ZhihuishuFloatingState()
        runCatching { NotificationManagerCompat.from(this).cancel(NOTIFICATION_ID) }
        super.onDestroy()
    }
}
