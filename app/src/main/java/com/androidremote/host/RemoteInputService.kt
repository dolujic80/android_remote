package com.androidremote.host

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Path
import android.graphics.Point
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.androidremote.net.Protocol
import com.androidremote.net.Stroke
import kotlin.math.hypot

/**
 * Injects remote input on the host. Android only lets non-system apps inject touches through an
 * accessibility service, so the user must enable it once in Settings > Accessibility.
 */
class RemoteInputService : AccessibilityService() {

    private val main = Handler(Looper.getMainLooper())

    // Unattended mode watchdog: this service is kept alive by the system and is allowed to start
    // activities from the background, so it is the one that (re)starts screen sharing.
    private val watchdog = object : Runnable {
        override fun run() {
            Unattended.ensureRunning(this@RemoteInputService)
            main.postDelayed(this, WATCHDOG_INTERVAL_MS)
        }
    }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = scheduleCheck(1_000)
    }

    fun scheduleCheck(delayMs: Long) {
        main.postDelayed({ Unattended.ensureRunning(this) }, delayMs)
    }

    override fun onServiceConnected() {
        instance = this
        ScreenShareService.instance?.onControlAvailabilityChanged()
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(screenReceiver, filter, RECEIVER_NOT_EXPORTED)
        else registerReceiver(screenReceiver, filter)
        main.postDelayed(watchdog, 3_000)
    }

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        try { unregisterReceiver(screenReceiver) } catch (_: Exception) {}
        if (instance === this) instance = null
        ScreenShareService.instance?.onControlAvailabilityChanged()
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    private fun screenSize(): Point {
        val display = getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        val p = Point()
        @Suppress("DEPRECATION")
        display.getRealSize(p)
        return p
    }

    fun performGesture(strokes: List<Stroke>) = main.post {
        if (strokes.isEmpty()) return@post
        val size = screenSize()
        val maxDuration = GestureDescription.getMaxGestureDuration()
        fun px(x: Float, max: Int) = (x.coerceIn(0f, 1f) * (max - 1)).coerceAtLeast(0f)

        if (strokes.size == 1 && tryHoldThenDrag(strokes[0], size, maxDuration)) return@post

        val builder = GestureDescription.Builder()
        for (s in strokes.take(GestureDescription.getMaxStrokeCount())) {
            val path = Path()
            s.points.forEachIndexed { i, p ->
                if (i == 0) path.moveTo(px(p.x, size.x), px(p.y, size.y))
                else path.lineTo(px(p.x, size.x), px(p.y, size.y))
            }
            val start = s.startMs.toLong().coerceIn(0, maxDuration - 1)
            val duration = s.durationMs.toLong().coerceIn(1, maxDuration - start)
            builder.addStroke(GestureDescription.StrokeDescription(path, start, duration))
        }
        dispatchGesture(builder.build(), null, null)
    }

    /**
     * A plain path is replayed at constant speed, which turns "long-press then drag" (moving icons,
     * selecting text) into a slow swipe. Replay the hold and the drag as two chained strokes.
     */
    private fun tryHoldThenDrag(stroke: Stroke, size: Point, maxDuration: Long): Boolean {
        val pts = stroke.points
        if (pts.size < 3) return false
        val p0 = pts[0]
        val x0 = p0.x * (size.x - 1)
        val y0 = p0.y * (size.y - 1)
        val slop = resources.displayMetrics.density * 12
        val moveIndex = pts.indexOfFirst {
            hypot(it.x * (size.x - 1) - x0, it.y * (size.y - 1) - y0) > slop
        }
        if (moveIndex <= 0) return false
        // A perfectly still finger produces no move events, so a long gap before the first
        // movement also counts as holding.
        val holdMs = maxOf(pts[moveIndex - 1].timeMs, pts[moveIndex].timeMs - 50).toLong()
        if (holdMs < 450) return false

        val holdPath = Path().apply { moveTo(x0, y0) }
        val hold = GestureDescription.StrokeDescription(holdPath, 0, holdMs.coerceIn(1, maxDuration), true)
        val dragPath = Path().apply {
            moveTo(x0, y0)
            for (i in moveIndex until pts.size) {
                lineTo((pts[i].x.coerceIn(0f, 1f)) * (size.x - 1), (pts[i].y.coerceIn(0f, 1f)) * (size.y - 1))
            }
        }
        val dragMs = (stroke.durationMs - holdMs).coerceIn(1, maxDuration)
        dispatchGesture(GestureDescription.Builder().addStroke(hold).build(), object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                val drag = hold.continueStroke(dragPath, 0, dragMs, false)
                dispatchGesture(GestureDescription.Builder().addStroke(drag).build(), null, null)
            }
        }, null)
        return true
    }

    fun performAction(action: Int): Boolean {
        val global = when (action) {
            Protocol.ACTION_BACK -> GLOBAL_ACTION_BACK
            Protocol.ACTION_HOME -> GLOBAL_ACTION_HOME
            Protocol.ACTION_RECENTS -> GLOBAL_ACTION_RECENTS
            Protocol.ACTION_NOTIFICATIONS -> GLOBAL_ACTION_NOTIFICATIONS
            Protocol.ACTION_QUICK_SETTINGS -> GLOBAL_ACTION_QUICK_SETTINGS
            Protocol.ACTION_POWER_DIALOG -> GLOBAL_ACTION_POWER_DIALOG
            Protocol.ACTION_LOCK_SCREEN -> if (Build.VERSION.SDK_INT >= 28) GLOBAL_ACTION_LOCK_SCREEN else return false
            Protocol.ACTION_SCREENSHOT -> if (Build.VERSION.SDK_INT >= 28) GLOBAL_ACTION_TAKE_SCREENSHOT else return false
            else -> return false
        }
        main.post { performGlobalAction(global) }
        return true
    }

    private fun focusedEditable(): AccessibilityNodeInfo? =
        findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.takeIf { it.isEditable }

    private fun currentText(node: AccessibilityNodeInfo): String {
        if (Build.VERSION.SDK_INT >= 26 && node.isShowingHintText) return ""
        return node.text?.toString() ?: ""
    }

    private fun selection(node: AccessibilityNodeInfo, text: String): Pair<Int, Int> {
        var s = node.textSelectionStart
        var e = node.textSelectionEnd
        if (s < 0 || e < 0 || s > text.length || e > text.length) { s = text.length; e = s }
        return if (s <= e) s to e else e to s
    }

    private fun setText(node: AccessibilityNodeInfo, text: String, cursor: Int) {
        node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        })
        node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, Bundle().apply {
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, cursor)
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, cursor)
        })
    }

    /** Returns false when no text field is focused on the host. */
    fun typeText(str: String): Boolean {
        val node = focusedEditable() ?: return false
        val text = currentText(node)
        val (s, e) = selection(node, text)
        setText(node, text.substring(0, s) + str + text.substring(e), s + str.length)
        return true
    }

    fun pressKey(key: Int): Boolean {
        val node = focusedEditable() ?: return false
        when (key) {
            Protocol.KEY_BACKSPACE -> {
                val text = currentText(node)
                var (s, e) = selection(node, text)
                if (s == e) {
                    if (s == 0) return true
                    s = if (s >= 2 && Character.isSurrogatePair(text[s - 2], text[s - 1])) s - 2 else s - 1
                }
                setText(node, text.substring(0, s) + text.substring(e), s)
            }
            Protocol.KEY_ENTER -> {
                if (Build.VERSION.SDK_INT >= 30 &&
                    node.actionList.any { it.id == AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id }
                ) {
                    node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
                } else if (node.isMultiLine) {
                    return typeText("\n")
                }
            }
        }
        return true
    }

    companion object {
        private const val WATCHDOG_INTERVAL_MS = 30_000L

        @Volatile var instance: RemoteInputService? = null
            private set

        fun isEnabled(context: Context): Boolean {
            val enabled = Settings.Secure.getString(
                context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false
            val me = ComponentName(context, RemoteInputService::class.java)
            return enabled.split(':').any { ComponentName.unflattenFromString(it) == me }
        }
    }
}
