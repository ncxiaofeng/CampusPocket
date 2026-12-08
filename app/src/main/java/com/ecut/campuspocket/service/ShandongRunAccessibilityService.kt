package com.ecut.campuspocket.service

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Toast
import com.ecut.campuspocket.AppContainer
import com.ecut.campuspocket.data.running.ShandongRunTextParser
import com.ecut.campuspocket.widget.WidgetRefresher

/**
 * 闪动校园（`com.huachenjie.shandong_school`）只读无障碍同步服务。
 *
 * ## 安全与隐私红线
 *
 * 1. **严格单包白名单**：XML 配置与代码入口双层校验 `packageName == com.huachenjie.shandong_school`，
 *    绝不监听或读取任何其他应用的屏幕内容。
 * 2. **纯只读、零操作**：`canPerformGestures="false"`，本类不调用任何 `performAction` /
 *    `dispatchGesture`，绝不自动点击、不代打卡、不做虚拟定位。
 * 3. **不留存原始文本**：只把节点文字交给 [ShandongRunTextParser] 提取跑步次数、里程与日期，
 *    不落盘、不上传任何屏幕原文或个人身份信息。
 * 4. **兼容 Flutter Semantics 树**：闪动校园主体基于 Flutter，文字常落在 `contentDescription`
 *    而非 `text`，因此同时采集两类属性并按行拆平后解析。
 */
class ShandongRunAccessibilityService : AccessibilityService() {

    private var lastParsedAtMs = 0L
    private var lastSnapshotHash = 0
    private var lastToastAtMs = 0L
    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onServiceConnected() {
        super.onServiceConnected()
        Log.i(TAG, "ShandongRunAccessibilityService connected (read-only for $TARGET_PACKAGE)")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val pkg = event.packageName?.toString()
        if (pkg != TARGET_PACKAGE) return

        val now = System.currentTimeMillis()
        if (now - lastParsedAtMs < MIN_PARSE_INTERVAL_MS) return

        runCatching {
            val root = rootInActiveWindow ?: return
            if (root.packageName?.toString() != TARGET_PACKAGE) return

            val texts = ArrayList<String>(64)
            val counter = intArrayOf(0)
            collectNodeTexts(root, depth = 0, counter = counter, out = texts)
            if (texts.isEmpty()) return

            val snapshotHash = texts.hashCode()
            if (snapshotHash == lastSnapshotHash && now - lastParsedAtMs < SAME_CONTENT_RECHECK_MS) {
                return
            }

            lastParsedAtMs = now
            lastSnapshotHash = snapshotHash

            val parsed = ShandongRunTextParser.parse(texts)
            if (!parsed.hasUsefulData) return

            // 冷启动时确保 AppContainer 已初始化（Application.onCreate 通常已完成）
            AppContainer.init(applicationContext)
            val outcome = AppContainer.campusRunRepository.applyShandongAccessibilityCapture(parsed)
            if (outcome.changed) {
                Log.i(
                    TAG,
                    "Synced shandong run data: addedItems=${outcome.addedItems}, " +
                        "updatedSummary=${outcome.updatedSummary}, updatedGoal=${outcome.updatedGoal}, " +
                        "updatedRule=${outcome.updatedRule}"
                )
                runCatching { WidgetRefresher.refreshAll(applicationContext) }
                val summaryText = outcome.toastSummary
                if (!summaryText.isNullOrBlank() && now - lastToastAtMs >= TOAST_COOLDOWN_MS) {
                    lastToastAtMs = now
                    mainHandler.post {
                        runCatching {
                            Toast.makeText(
                                applicationContext,
                                "冻小梨已同步校园跑：$summaryText",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                }
            }
        }.onFailure { err ->
            Log.w(TAG, "Failed to read shandong accessibility tree", err)
        }
    }

    override fun onInterrupt() {
        // 纯只读被动监听服务，无需中断清理动作
    }

    private fun collectNodeTexts(
        node: AccessibilityNodeInfo?,
        depth: Int,
        counter: IntArray,
        out: MutableList<String>
    ) {
        if (node == null) return
        if (depth > MAX_TREE_DEPTH || counter[0] >= MAX_NODE_VISIT) return
        counter[0]++

        val text = node.text?.toString()?.trim().orEmpty()
        if (text.isNotEmpty()) {
            out.add(text)
        }
        val desc = node.contentDescription?.toString()?.trim().orEmpty()
        if (desc.isNotEmpty() && desc != text) {
            out.add(desc)
        }

        val childCount = node.childCount
        for (i in 0 until childCount) {
            if (counter[0] >= MAX_NODE_VISIT) break
            val child = runCatching { node.getChild(i) }.getOrNull() ?: continue
            collectNodeTexts(child, depth + 1, counter, out)
        }
    }

    companion object {
        private const val TAG = "ShandongRunA11y"

        /** 唯一允许监听的目标包名：闪动校园。 */
        const val TARGET_PACKAGE = "com.huachenjie.shandong_school"

        private const val MIN_PARSE_INTERVAL_MS = 1_200L
        private const val SAME_CONTENT_RECHECK_MS = 10_000L
        private const val TOAST_COOLDOWN_MS = 8_000L
        private const val MAX_TREE_DEPTH = 32
        private const val MAX_NODE_VISIT = 500

        /** 检查当前系统的无障碍开关中是否已启用本只读同步服务。 */
        fun isServiceEnabled(context: Context): Boolean = runCatching {
            val enabledFlag = Settings.Secure.getInt(
                context.contentResolver,
                Settings.Secure.ACCESSIBILITY_ENABLED,
                0
            )
            if (enabledFlag != 1) return@runCatching false

            val enabledList = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ).orEmpty()
            if (enabledList.isBlank()) return@runCatching false

            val expected = ComponentName(context.packageName, ShandongRunAccessibilityService::class.java.name)
            val flatFull = expected.flattenToString()
            val flatShort = expected.flattenToShortString()
            enabledList.split(':').any { entry ->
                entry.equals(flatFull, ignoreCase = true) ||
                    entry.equals(flatShort, ignoreCase = true) ||
                    ComponentName.unflattenFromString(entry) == expected
            }
        }.getOrDefault(false)

        /** 检查本机是否已安装闪动校园。 */
        fun isShandongAppInstalled(context: Context): Boolean = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(
                    TARGET_PACKAGE,
                    PackageManager.PackageInfoFlags.of(0)
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(TARGET_PACKAGE, 0)
            }
            true
        }.getOrDefault(false)

        /** 一键拉起闪动校园 App；未安装时返回 false。 */
        fun launchShandongApp(context: Context): Boolean = runCatching {
            val intent = context.packageManager.getLaunchIntentForPackage(TARGET_PACKAGE)
                ?: return@runCatching false
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            true
        }.getOrDefault(false)

        /** 打开系统「无障碍」设置页供用户手动授权。 */
        fun openAccessibilitySettings(context: Context) {
            runCatching {
                val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
            }
        }

        /**
         * 打开本应用的系统「应用信息」页。
         *
         * Android 13+ 对侧载（自分发）APK 开启无障碍时会触发「受限设置」拦截，
         * 需先在应用信息页右上角菜单点击「允许受限设置」后再返回无障碍页开启。
         */
        fun openAppDetailsSettings(context: Context) {
            runCatching {
                val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                    data = Uri.fromParts("package", context.packageName, null)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
            }
        }
    }
}
