package com.androidremote.host

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Path
import android.graphics.Point
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.androidremote.net.Protocol
import com.androidremote.net.Stroke
import com.androidremote.net.Unlock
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
            if (HostSettings(this@RemoteInputService).accessibilityConsent) Unattended.ensureRunning(this@RemoteInputService)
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

    // ---- Unlocking a PIN/pattern lock ----
    // The unlock screen is invisible to screen sharing, so we operate it blind: find its views through
    // the accessibility tree where possible, and fall back to typical positions otherwise.

    private class UnlockStep(val diagnosis: String, val durationMs: Long)

    fun unlock(kind: Int, secret: String, geometry: FloatArray, report: (String) -> Unit) {
        main.post {
            val keyguard = getSystemService(KeyguardManager::class.java)
            // Turn the screen on first: it can be off while the phone isn't locked yet (Samsung locks after a delay).
            Waker.wake(this)
            // Don't draw on a dark screen: wait until the screen is really on.
            awaitScreenOn(3000) { screenOn ->
                when {
                    !screenOn -> report(
                        "The screen didn't turn on, so nothing was entered. If the phone is in a closed flip cover, open it."
                    )
                    !keyguard.isDeviceLocked -> report("The phone is already unlocked.")
                    else -> {
                        report("Unlocking…")
                        enterLock(kind, secret, geometry, keyguard, report)
                    }
                }
            }
        }
    }

    private fun awaitScreenOn(timeoutMs: Long, onDone: (Boolean) -> Unit) {
        val start = SystemClock.uptimeMillis()
        fun poll() {
            val on = Waker.isScreenOn(this)
            if (on || SystemClock.uptimeMillis() - start >= timeoutMs) onDone(on)
            else main.postDelayed({ poll() }, 200)
        }
        poll()
    }

    private fun enterLock(kind: Int, secret: String, geometry: FloatArray, keyguard: KeyguardManager, report: (String) -> Unit) {
        val isPattern = kind != Unlock.KIND_PIN
        val isTest = kind == Unlock.KIND_TEST
        // The entry pad may already be showing (screen left on, or an earlier try). Swiping then would
        // scribble on it, so look first and only swipe up from the clock screen.
        awaitPad(isPattern, 1500) { padShowing ->
            var settle = 0L
            if (!padShowing) {
                swipeUpAlongRightEdge()
                settle = 600
            }
            awaitPad(isPattern, if (padShowing) 0 else 3500, settle) { found ->
                // If the pad can't be seen through accessibility, give the swipe time to finish.
                val wait = if (found || padShowing) 200L else 2600L
                main.postDelayed({
                    val step = if (isPattern) drawPattern(secret, geometry) else enterPin(secret)
                    main.postDelayed({
                        report(
                            when {
                                isTest -> "Test drawn. Look at the remote phone: did the line follow dots ${secret.toList().joinToString("→")}?"
                                keyguard.isDeviceLocked -> "Still locked. ${step.diagnosis}"
                                else -> "Unlocked."
                            }
                        )
                    }, step.durationMs + 1500)
                }, wait)
            }
        }
    }

    /** Polls until the entry pad is on screen (or [timeoutMs] passes), then calls [onDone] with whether it was seen. */
    private fun awaitPad(isPattern: Boolean, timeoutMs: Long, startDelayMs: Long = 0, onDone: (Boolean) -> Unit) {
        val start = SystemClock.uptimeMillis() + startDelayMs
        fun poll() {
            val found = if (isPattern) patternView() != null else findKey("5") != null
            if (found || SystemClock.uptimeMillis() - start >= timeoutMs) onDone(found)
            else main.postDelayed({ poll() }, 250)
        }
        main.postDelayed({ poll() }, startDelayMs)
    }

    /**
     * Reveals the entry pad from the clock screen. It runs along the right edge, outside the pattern's
     * dots, so it can't register as input if the pad turns out to be showing already.
     */
    private fun swipeUpAlongRightEdge() {
        val size = screenSize()
        val path = Path().apply {
            moveTo(size.x * 0.94f, size.y * 0.88f)
            lineTo(size.x * 0.94f, size.y * 0.35f)
        }
        dispatchGesture(
            GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, 280)).build(), null, null
        )
    }

    /** First node (searching every window, including the lock screen) that matches [predicate]. */
    private fun findNode(predicate: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        val roots = (windows.mapNotNull { it.root } + listOfNotNull(rootInActiveWindow))
        val queue = ArrayDeque<AccessibilityNodeInfo>(roots)
        var visited = 0
        while (queue.isNotEmpty() && visited++ < 3000) {
            val node = queue.removeFirst()
            if (predicate(node)) return node
            for (i in 0 until node.childCount) node.getChild(i)?.let { queue.addLast(it) }
        }
        return null
    }

    /** What accessibility can see, to learn why the pattern view wasn't found. */
    private fun describeWindows(): String {
        val roots = windows.mapNotNull { it.root } + listOfNotNull(rootInActiveWindow)
        val queue = ArrayDeque<AccessibilityNodeInfo>(roots)
        val interesting = linkedSetOf<String>()
        var nodes = 0
        while (queue.isNotEmpty() && nodes < 2000) {
            val node = queue.removeFirst()
            nodes++
            val name = node.className?.toString()?.substringAfterLast('.').orEmpty()
            if (listOf("lock", "keyguard", "pattern", "bouncer").any { name.contains(it, ignoreCase = true) }) interesting.add(name)
            for (i in 0 until node.childCount) node.getChild(i)?.let { queue.addLast(it) }
        }
        return "Accessibility sees ${windows.size} windows and $nodes views; lock-related: " +
            (interesting.take(5).joinToString().ifEmpty { "none" }) + "."
    }

    private fun patternView(): AccessibilityNodeInfo? = findNode {
        if (it.className?.contains("PatternView", ignoreCase = true) != true || !it.isVisibleToUser) return@findNode false
        val r = Rect()
        it.getBoundsInScreen(r)
        r.width() > 100 && r.height() > 100
    }

    /** The 9 dots' centres when the pattern view exposes them as children (row by row), else null. */
    private fun cellCenters(view: AccessibilityNodeInfo): List<Pair<Float, Float>>? {
        val kids = (0 until view.childCount).mapNotNull { view.getChild(it) }
        if (kids.size != 9) return null
        val rects = kids.map { kid -> Rect().also { kid.getBoundsInScreen(it) } }
        if (rects.any { it.width() < 10 || it.height() < 10 }) return null
        return rects.sortedBy { it.exactCenterY() }.chunked(3)
            .flatMap { row -> row.sortedBy { it.exactCenterX() } }
            .map { Pair(it.exactCenterX(), it.exactCenterY()) }
    }

    private fun drawPattern(secret: String, geometry: FloatArray): UnlockStep {
        val size = screenSize()
        val view = patternView()
        val points: List<Pair<Float, Float>>
        val diagnosis: String
        if (view != null) {
            val rect = Rect()
            view.getBoundsInScreen(rect)
            val centers = cellCenters(view)
            if (centers != null) {
                points = secret.map { centers[it - '1'] }
                diagnosis = "Found the pattern dots at ${rect.flattenToString()}. Is the pattern right?"
            } else {
                points = Unlock.patternPoints(
                    rect.left.toFloat(), rect.top.toFloat(), rect.width().toFloat(), rect.height().toFloat(), secret
                )
                diagnosis = "Found the pattern area at ${rect.flattenToString()} but not its dots, so the dots were estimated."
            }
        } else {
            val side = size.x * geometry[2]
            points = Unlock.patternPoints(size.x * geometry[0], size.y * geometry[1], side, side, secret)
            diagnosis = "Couldn't see the pattern area on this phone, so its saved position was used " +
                "(use ⋮ → Calibrate unlock). ${describeWindows()}"
        }
        dragThrough(points)
        return UnlockStep(diagnosis, (points.size - 1) * (SEGMENT_MS + 150L))
    }

    /**
     * Drags one finger through [points], one segment at a time with the finger kept down. As a single
     * path the system only samples the finger every ~100 ms and cuts corners; this way every segment
     * ends exactly on a dot, so each dot is touched and turns are sharp.
     */
    private fun dragThrough(points: List<Pair<Float, Float>>) {
        if (points.size < 2) return
        var previous: GestureDescription.StrokeDescription? = null
        fun segment(i: Int) {
            val last = i == points.size - 1
            val path = Path().apply {
                moveTo(points[i - 1].first, points[i - 1].second)
                lineTo(points[i].first, points[i].second)
            }
            val stroke = previous?.continueStroke(path, 0, SEGMENT_MS, !last)
                ?: GestureDescription.StrokeDescription(path, 0, SEGMENT_MS, !last)
            previous = stroke
            dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    if (!last) segment(i + 1)
                }
            }, main)
        }
        segment(1)
    }

    private fun enterPin(secret: String): UnlockStep {
        val keysFound = secret.toSet().count { digit -> findKey(digit.toString()) != null }
        secret.forEachIndexed { i, digit -> main.postDelayed({ pressKeyNode(digit.toString()) }, i * 250L) }
        main.postDelayed({ pressNamedKey() }, secret.length * 250L + 150)
        val diagnosis = if (keysFound == 0) "Couldn't find the PIN keys on this phone's unlock screen."
        else "PIN entered. Is the PIN right?"
        return UnlockStep(diagnosis, secret.length * 250L + 300)
    }

    private fun findKey(label: String) = findNode {
        it.text?.toString() == label || it.contentDescription?.toString() == label
    }

    private fun clickableAncestor(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var n: AccessibilityNodeInfo? = node
        while (n != null && !n.isClickable) n = n.parent
        return n
    }

    private fun pressKeyNode(label: String) = pressNode(findKey(label))

    /** The confirm key, when this lock screen has one ("Enter", "OK", "Done"). */
    private fun pressNamedKey() = pressNode(findNode {
        val t = (it.contentDescription ?: it.text)?.toString()?.lowercase()
        t == "enter" || t == "ok" || t == "done"
    })

    private fun pressNode(node: AccessibilityNodeInfo?) {
        node ?: return
        if (clickableAncestor(node)?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) return
        val r = Rect()
        node.getBoundsInScreen(r)
        val path = Path().apply { moveTo(r.exactCenterX(), r.exactCenterY()) }
        dispatchGesture(
            GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, 60)).build(), null, null
        )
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
        private const val SEGMENT_MS = 450L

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
