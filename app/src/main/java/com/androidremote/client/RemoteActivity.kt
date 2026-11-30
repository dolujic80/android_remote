package com.androidremote.client

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.KeyEvent
import android.view.Menu
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.text.InputType
import android.widget.Button
import android.widget.CheckBox
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.FrameLayout
import android.widget.PopupMenu
import android.widget.TextView
import android.widget.Toast
import com.androidremote.R
import com.androidremote.net.Protocol
import com.androidremote.net.Unlock

class RemoteActivity : Activity(), RemoteConnection.Listener, SurfaceHolder.Callback {

    private lateinit var videoContainer: FrameLayout
    private lateinit var video: SurfaceView
    private lateinit var status: TextView
    private lateinit var textBar: View
    private lateinit var textInput: EditText
    private lateinit var decoder: VideoDecoder
    private var connection: RemoteConnection? = null
    private var videoWidth = 0
    private var videoHeight = 0
    private var deviceName = ""
    private var sentText = ""
    private var suppressWatcher = false

    private val host by lazy { intent.getStringExtra(EXTRA_HOST)!! }
    private val port by lazy { intent.getIntExtra(EXTRA_PORT, Protocol.DEFAULT_PORT) }
    private val password by lazy { intent.getStringExtra(EXTRA_PASSWORD) ?: "" }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_remote)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        deviceName = intent.getStringExtra(EXTRA_NAME) ?: host

        videoContainer = findViewById(R.id.videoContainer)
        video = findViewById(R.id.video)
        status = findViewById(R.id.status)
        textBar = findViewById(R.id.textBar)
        textInput = findViewById(R.id.textInput)

        decoder = VideoDecoder { connection?.requestKeyFrame() }
        video.holder.addCallback(this)
        val recorder = GestureRecorder { connection?.sendGesture(it) }
        video.setOnTouchListener(recorder)
        video.setOnGenericMotionListener { v, e -> recorder.scroll(v, e) }
        videoContainer.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> layoutVideo() }

        findViewById<View>(R.id.btnBack).setOnClickListener { action(Protocol.ACTION_BACK) }
        findViewById<View>(R.id.btnHome).setOnClickListener { action(Protocol.ACTION_HOME) }
        findViewById<View>(R.id.btnRecents).setOnClickListener { action(Protocol.ACTION_RECENTS) }
        findViewById<View>(R.id.btnKeyboard).setOnClickListener { toggleKeyboard() }
        findViewById<View>(R.id.btnMore).setOnClickListener { showMoreMenu(it) }
        findViewById<View>(R.id.btnBackspace).setOnClickListener { connection?.sendKey(Protocol.KEY_BACKSPACE) }
        findViewById<View>(R.id.btnEnter).setOnClickListener { sendEnter() }
        setupTextInput()
        setupWindow()
        connect()
        if (Build.VERSION.SDK_INT >= 33) {
            // From Android 16 (target 36) onBackPressed() is no longer called; forward Back to the remote phone here.
            onBackInvokedDispatcher.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT) {
                if (connection != null) action(Protocol.ACTION_BACK) else finish()
            }
        }
    }

    private fun setupWindow() {
        val root = findViewById<View>(R.id.root)
        root.setOnApplyWindowInsetsListener { v, insets ->
            if (Build.VERSION.SDK_INT >= 30) {
                val bars = insets.getInsets(WindowInsets.Type.displayCutout())
                val ime = insets.getInsets(WindowInsets.Type.ime())
                v.setPadding(bars.left, bars.top, bars.right, maxOf(bars.bottom, ime.bottom))
            } else if (Build.VERSION.SDK_INT >= 28) {
                val c = insets.displayCutout
                v.setPadding(c?.safeInsetLeft ?: 0, c?.safeInsetTop ?: 0, c?.safeInsetRight ?: 0, c?.safeInsetBottom ?: 0)
            }
            insets
        }
        hideSystemBars()
    }

    @Suppress("DEPRECATION")
    private fun hideSystemBars() {
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            window.insetsController?.let {
                it.hide(WindowInsets.Type.systemBars())
                it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            window.decorView.systemUiVisibility = (View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_FULLSCREEN
                or View.SYSTEM_UI_FLAG_LAYOUT_STABLE)
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    private fun connect() {
        connection?.close()
        showStatus("Connecting to $deviceName…")
        connection = RemoteConnection(host, port, password, this).also { it.connect() }
    }

    private fun showStatus(text: String?) {
        status.text = text
        status.visibility = if (text == null) View.GONE else View.VISIBLE
    }

    private fun layoutVideo() {
        val cw = videoContainer.width
        val ch = videoContainer.height
        if (cw == 0 || ch == 0 || videoWidth == 0 || videoHeight == 0) return
        val scale = minOf(cw.toFloat() / videoWidth, ch.toFloat() / videoHeight)
        val w = (videoWidth * scale).toInt()
        val h = (videoHeight * scale).toInt()
        val lp = video.layoutParams as FrameLayout.LayoutParams
        if (lp.width != w || lp.height != h) {
            video.layoutParams = FrameLayout.LayoutParams(w, h, Gravity.CENTER)
        }
    }

    private fun action(a: Int) {
        connection?.sendAction(a)
    }

    private fun sendEnter() {
        connection?.sendKey(Protocol.KEY_ENTER)
        resetTextInput()
    }

    // ---- Keyboard ----

    private fun setupTextInput() {
        textInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable) {
                if (suppressWatcher) return
                // Send only the difference against what the remote already has.
                val now = s.toString()
                var common = 0
                while (common < now.length && common < sentText.length && now[common] == sentText[common]) common++
                val removed = sentText.codePointCount(common, sentText.length)
                repeat(removed) { connection?.sendKey(Protocol.KEY_BACKSPACE) }
                if (common < now.length) connection?.sendText(now.substring(common))
                sentText = now
            }
        })
        textInput.setOnEditorActionListener { _, actionId, event ->
            if (actionId == EditorInfo.IME_ACTION_SEND || actionId == EditorInfo.IME_ACTION_DONE ||
                event?.keyCode == KeyEvent.KEYCODE_ENTER
            ) {
                sendEnter(); true
            } else false
        }
        textInput.setOnKeyListener { _, keyCode, event ->
            // Backspace on an empty field still deletes on the remote.
            if (keyCode == KeyEvent.KEYCODE_DEL && event.action == KeyEvent.ACTION_DOWN && textInput.text.isEmpty()) {
                connection?.sendKey(Protocol.KEY_BACKSPACE); true
            } else false
        }
    }

    private fun resetTextInput() {
        suppressWatcher = true
        textInput.text.clear()
        sentText = ""
        suppressWatcher = false
    }

    private fun toggleKeyboard() {
        val imm = getSystemService(InputMethodManager::class.java)
        if (textBar.visibility == View.VISIBLE) {
            textBar.visibility = View.GONE
            imm.hideSoftInputFromWindow(textInput.windowToken, 0)
            resetTextInput()
        } else {
            textBar.visibility = View.VISIBLE
            textInput.requestFocus()
            textInput.post { imm.showSoftInput(textInput, InputMethodManager.SHOW_IMPLICIT) }
        }
    }

    /** Hardware keyboard on the controller types on the remote. */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (textInput.hasFocus() && textBar.visibility == View.VISIBLE) return super.dispatchKeyEvent(event)
        val c = connection ?: return super.dispatchKeyEvent(event)
        if (event.action != KeyEvent.ACTION_DOWN) {
            return event.isPrintingKey || event.keyCode in HANDLED_KEYS || super.dispatchKeyEvent(event)
        }
        when (event.keyCode) {
            KeyEvent.KEYCODE_DEL -> c.sendKey(Protocol.KEY_BACKSPACE)
            KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> c.sendKey(Protocol.KEY_ENTER)
            KeyEvent.KEYCODE_ESCAPE -> c.sendAction(Protocol.ACTION_BACK)
            KeyEvent.KEYCODE_MOVE_HOME -> c.sendAction(Protocol.ACTION_HOME)
            KeyEvent.KEYCODE_VOLUME_UP -> c.sendAction(Protocol.ACTION_VOLUME_UP)
            KeyEvent.KEYCODE_VOLUME_DOWN -> c.sendAction(Protocol.ACTION_VOLUME_DOWN)
            else -> {
                val ch = event.unicodeChar
                if (ch == 0) return super.dispatchKeyEvent(event)
                c.sendText(String(Character.toChars(ch)))
            }
        }
        return true
    }

    // Android 8-12 (API < 33) have no OnBackInvokedDispatcher; from Android 13 the callback registered in
    // onCreate handles Back, and this is no longer called.
    @SuppressLint("GestureBackNavigation")
    @Deprecated("Back is forwarded to the remote device")
    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (connection != null) action(Protocol.ACTION_BACK) else super.onBackPressed()
    }

    // ---- Unlocking the remote phone (its lock screen is hidden from sharing, so it is entered blind) ----

    private fun unlockNow() {
        val saved = DeviceStore(this).find(host, port)?.unlock.orEmpty()
        if (saved.length < 3) showUnlockDialog() else sendUnlock(saved)
    }

    private fun sendUnlock(encoded: String) {
        val kind = if (encoded.startsWith("P:")) Unlock.KIND_PATTERN else Unlock.KIND_PIN
        connection?.sendUnlock(kind, encoded.substring(2), geometry())
        Toast.makeText(this, "Unlocking…", Toast.LENGTH_SHORT).show()
    }

    private fun geometry(): FloatArray = DeviceStore(this).find(host, port)?.geometryOrDefault() ?: Unlock.defaultGeometry()

    /**
     * The remote phone hides its pattern screen from us, so we find where the dots are by testing: the
     * host draws a 3-dot line (never a wrong attempt) and the user, looking at that phone, nudges the grid.
     */
    private fun showCalibration() {
        val dp = resources.displayMetrics.density
        val g = geometry()
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((20 * dp).toInt(), (8 * dp).toInt(), (20 * dp).toInt(), 0)
        }
        form.addView(TextView(this).apply {
            text = "Look at the REMOTE phone. Press a Test button: it wakes up and a line is drawn over three dots " +
                "(a short line is never counted as a wrong attempt). If the line misses the dots, move the " +
                "sliders and test again until it follows them exactly."
        })
        fun slider(name: String, min: Int, max: Int, index: Int) {
            val label = TextView(this).apply { setPadding(0, (12 * dp).toInt(), 0, 0) }
            val bar = SeekBar(this)
            bar.max = max - min
            bar.progress = Math.round(g[index] * 100) - min
            fun refresh() { g[index] = (bar.progress + min) / 100f; label.text = "$name: ${bar.progress + min}%" }
            refresh()
            bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, value: Int, fromUser: Boolean) = refresh()
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
            form.addView(label)
            form.addView(bar)
        }
        slider("Grid, from the left edge", 0, 40, 0)
        slider("Grid, from the top edge", 20, 80, 1)
        slider("Grid size (width)", 40, 100, 2)
        val tests = listOf(
            "1→2→3 top row" to "123", "1→4→7 left column" to "147",
            "7→8→9 bottom row" to "789", "4→7→8 turn" to "478",
        )
        for (pair in tests.chunked(2)) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for ((text, cells) in pair) {
                row.addView(Button(this).apply {
                    this.text = "Test $text"
                    isAllCaps = false
                    setOnClickListener { connection?.sendUnlock(Unlock.KIND_TEST, cells, g.copyOf()) }
                }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            }
            form.addView(row)
        }
        AlertDialog.Builder(this)
            .setTitle("Calibrate unlock")
            .setView(ScrollView(this).apply { addView(form) })
            .setPositiveButton("Save") { _, _ ->
                val store = DeviceStore(this)
                store.find(host, port)?.let {
                    store.save(it.copy(geometry = g.joinToString(",") { v -> "%.3f".format(java.util.Locale.US, v) }))
                    Toast.makeText(this, "Saved.", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showUnlockDialog() {
        val dp = resources.displayMetrics.density
        val pad = PatternPadView(this)
        val pin = EditText(this).apply {
            hint = "PIN"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            visibility = View.GONE
        }
        val patternId = View.generateViewId()
        val pinId = View.generateViewId()
        val modes = RadioGroup(this).apply {
            orientation = RadioGroup.HORIZONTAL
            addView(RadioButton(this@RemoteActivity).apply { text = "Pattern"; id = patternId })
            addView(RadioButton(this@RemoteActivity).apply { text = "PIN"; id = pinId })
            check(patternId)
            setOnCheckedChangeListener { _, id ->
                pad.visibility = if (id == patternId) View.VISIBLE else View.GONE
                pin.visibility = if (id == pinId) View.VISIBLE else View.GONE
            }
        }
        val remember = CheckBox(this).apply { text = "Remember on this phone"; isChecked = true }
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((20 * dp).toInt(), (8 * dp).toInt(), (20 * dp).toInt(), 0)
            addView(TextView(this@RemoteActivity).apply {
                text = "Enter the lock of the REMOTE phone. It is sent encrypted and never stored on that phone."
            })
            addView(modes)
            addView(pad)
            addView(pin)
            addView(remember)
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Unlock the remote phone")
            .setView(form)
            .setPositiveButton("Unlock", null)
            .setNeutralButton("Clear", null)
            .setNegativeButton("Cancel", null)
            .create()
        dialog.show()
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener { pad.clear(); pin.text.clear() }
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val isPattern = modes.checkedRadioButtonId == patternId
            val kind = if (isPattern) Unlock.KIND_PATTERN else Unlock.KIND_PIN
            val secret = if (isPattern) pad.pattern else pin.text.toString()
            if (!Unlock.isValid(kind, secret)) {
                Toast.makeText(this, if (isPattern) "Draw at least 4 dots." else "Enter 4 to 16 digits.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val encoded = (if (isPattern) "P:" else "N:") + secret
            val store = DeviceStore(this)
            store.find(host, port)?.let { store.save(it.copy(unlock = if (remember.isChecked) encoded else "")) }
            dialog.dismiss()
            sendUnlock(encoded)
        }
    }

    private fun showMoreMenu(anchor: View) {
        val menu = PopupMenu(this, anchor)
        val items = listOf(
            "Notifications" to { action(Protocol.ACTION_NOTIFICATIONS) },
            "Quick settings" to { action(Protocol.ACTION_QUICK_SETTINGS) },
            "Volume up" to { action(Protocol.ACTION_VOLUME_UP) },
            "Volume down" to { action(Protocol.ACTION_VOLUME_DOWN) },
            "Wake screen" to { action(Protocol.ACTION_WAKE) },
            "Unlock phone" to { unlockNow() },
            "Set unlock pattern/PIN…" to { showUnlockDialog() },
            "Calibrate unlock…" to { showCalibration() },
            "Lock screen" to { action(Protocol.ACTION_LOCK_SCREEN) },
            "Power menu" to { action(Protocol.ACTION_POWER_DIALOG) },
            "Take screenshot" to { action(Protocol.ACTION_SCREENSHOT) },
            "Disconnect" to { finish() },
        )
        items.forEachIndexed { i, (title, _) -> menu.menu.add(Menu.NONE, i, i, title) }
        menu.setOnMenuItemClickListener { items[it.itemId].second(); true }
        menu.show()
    }

    // ---- SurfaceHolder.Callback ----

    override fun surfaceCreated(holder: SurfaceHolder) {}

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        decoder.setSurface(holder.surface)
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        decoder.setSurface(null)
    }

    // ---- RemoteConnection.Listener (background thread) ----

    override fun onConnected(deviceName: String, controlEnabled: Boolean) = runOnUiThread {
        this.deviceName = deviceName
        if (videoWidth == 0) showStatus("Connected to $deviceName. Waiting for video…")
        if (!controlEnabled) {
            Toast.makeText(this, "View only: remote control (accessibility service) is off on $deviceName.",
                Toast.LENGTH_LONG).show()
        }
    }

    override fun onVideoConfig(width: Int, height: Int, csd: ByteArray) {
        decoder.setConfig(width, height, csd)
        runOnUiThread {
            val first = videoWidth == 0
            videoWidth = width
            videoHeight = height
            layoutVideo()
            showStatus(null)
            if (first) Toast.makeText(this, "Back = remote Back. Use ⋮ → Disconnect to leave.", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onVideoFrame(data: ByteArray, ptsUs: Long, keyFrame: Boolean) {
        decoder.feed(data, ptsUs, keyFrame)
    }

    override fun onStatus(message: String) = runOnUiThread {
        // Android truncates long toasts to two lines, so longer messages (diagnostics) get a dialog.
        if (message.length <= 70) {
            Toast.makeText(this, message, Toast.LENGTH_LONG).show()
        } else {
            AlertDialog.Builder(this).setMessage(message).setPositiveButton("OK", null).show()
        }
    }

    override fun onDisconnected(error: String?) = runOnUiThread {
        if (isFinishing) return@runOnUiThread
        connection = null
        showStatus("Disconnected")
        AlertDialog.Builder(this)
            .setTitle("Disconnected from $deviceName")
            .setMessage(error)
            .setPositiveButton("Retry") { _, _ -> connect() }
            .setNegativeButton("Close") { _, _ -> finish() }
            .setCancelable(false)
            .show()
    }

    override fun onDestroy() {
        connection?.close()
        connection = null
        decoder.release()
        super.onDestroy()
    }

    companion object {
        private const val EXTRA_HOST = "host"
        private const val EXTRA_PORT = "port"
        private const val EXTRA_PASSWORD = "password"
        private const val EXTRA_NAME = "name"
        private val HANDLED_KEYS = setOf(
            KeyEvent.KEYCODE_DEL, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_ESCAPE,
            KeyEvent.KEYCODE_MOVE_HOME, KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN,
        )

        fun start(context: Context, name: String, host: String, port: Int, password: String) {
            context.startActivity(
                Intent(context, RemoteActivity::class.java)
                    .putExtra(EXTRA_NAME, name)
                    .putExtra(EXTRA_HOST, host)
                    .putExtra(EXTRA_PORT, port)
                    .putExtra(EXTRA_PASSWORD, password)
            )
        }
    }
}
