package com.androidremote

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import com.androidremote.client.DeviceStore
import com.androidremote.client.Discovery
import com.androidremote.client.FoundDevice
import com.androidremote.client.RemoteActivity
import com.androidremote.client.SavedDevice
import com.androidremote.host.AdbSetupService
import com.androidremote.host.HostSettings
import com.androidremote.host.RemoteInputService
import com.androidremote.host.ScreenShareService
import com.androidremote.host.Unattended
import com.androidremote.net.Protocol
import com.androidremote.usbadb.UsbSetupActivity
import java.net.Inet4Address
import java.net.NetworkInterface

class MainActivity : Activity() {

    private lateinit var settings: HostSettings
    private lateinit var store: DeviceStore
    private lateinit var discovery: Discovery
    private var nearby: List<FoundDevice> = emptyList()

    private lateinit var shareStatus: TextView
    private lateinit var shareButton: Button
    private lateinit var passwordView: TextView
    private lateinit var addressView: TextView
    private lateinit var controlStatus: TextView
    private lateinit var controlButton: Button
    private lateinit var nearbyList: LinearLayout
    private lateinit var savedList: LinearLayout
    private lateinit var unattendedStatus: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        settings = HostSettings(this)
        store = DeviceStore(this)
        discovery = Discovery(this) { nearby = it; renderDevices() }

        findViewById<TextView>(R.id.appVersion).text = AppVersion.label(this)
        shareStatus = findViewById(R.id.shareStatus)
        shareButton = findViewById(R.id.shareButton)
        passwordView = findViewById(R.id.password)
        addressView = findViewById(R.id.addresses)
        controlStatus = findViewById(R.id.controlStatus)
        controlButton = findViewById(R.id.controlButton)
        nearbyList = findViewById(R.id.nearbyList)
        savedList = findViewById(R.id.savedList)
        unattendedStatus = findViewById(R.id.unattendedStatus)
        findViewById<CheckBox>(R.id.unattended).apply {
            isChecked = settings.unattended
            setOnCheckedChangeListener { _, checked ->
                settings.unattended = checked
                if (checked) {
                    Unattended.stoppedByUser = false
                    if (!Unattended.isCaptureGranted(this@MainActivity)) {
                        Toast.makeText(this@MainActivity, "Run the ADB command first (see below).", Toast.LENGTH_LONG).show()
                    } else if (!RemoteInputService.isEnabled(this@MainActivity)) {
                        Toast.makeText(this@MainActivity, "Also allow remote control (accessibility).", Toast.LENGTH_LONG).show()
                    }
                    Unattended.ensureRunning(this@MainActivity)
                }
                renderHost()
            }
        }
        handleSetupIntent(intent)
        if (!settings.accessibilityConsent) showAccessibilityDisclosure()
        findViewById<View>(R.id.copyAdb).setOnClickListener {
            getSystemService(ClipboardManager::class.java)
                .setPrimaryClip(ClipData.newPlainText("ADB command", Unattended.adbCommand(this)))
            Toast.makeText(this, "Copied: ${Unattended.adbCommand(this)}", Toast.LENGTH_LONG).show()
        }
        findViewById<View>(R.id.batteryButton).setOnClickListener { openBatterySettings() }
        findViewById<View>(R.id.probeCapture).apply {
            visibility = if (Build.VERSION.SDK_INT >= 30) View.VISIBLE else View.GONE
            setOnClickListener {
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("Test protected-screen capture")
                    .setMessage(
                        "Takes one screenshot of THIS phone as the ADB shell user and tells you whether protected " +
                        "screens (like your lock pattern) come out black.\n\n" +
                        "1. Wireless debugging must be on (already paired, no code needed).\n" +
                        "2. Press Start, then pull down the Android Remote notification.\n" +
                        "3. Within 20 seconds open Settings → Lock screen → Screen lock type so the pattern screen is showing.\n" +
                        "4. Wait for the result."
                    )
                    .setPositiveButton("Start") { _, _ -> if (Build.VERSION.SDK_INT >= 30) AdbSetupService.startProbe(this@MainActivity) }
                    .setNegativeButton("Cancel", null)
                    .show()
            }
        }
        findViewById<View>(R.id.usbSetup).apply {
            visibility = if (packageManager.hasSystemFeature(PackageManager.FEATURE_USB_HOST)) View.VISIBLE else View.GONE
            setOnClickListener { startActivity(Intent(this@MainActivity, UsbSetupActivity::class.java)) }
        }
        findViewById<View>(R.id.adbSetup).apply {
            visibility = if (Build.VERSION.SDK_INT >= 30) View.VISIBLE else View.GONE
            setOnClickListener { showAdbSetup() }
        }

        shareButton.setOnClickListener {
            if (ScreenShareService.running) ScreenShareService.stop(this) else startSharing()
        }
        controlButton.setOnClickListener { ensureConsent { openAccessibilitySettings() } }
        findViewById<View>(R.id.newPassword).setOnClickListener {
            settings.password = HostSettings.generatePassword()
            renderHost()
            restartHint()
        }
        findViewById<View>(R.id.editPassword).setOnClickListener { editPassword() }
        findViewById<View>(R.id.addDevice).setOnClickListener { editDevice(null) }
        findViewById<CheckBox>(R.id.keepAwake).apply {
            isChecked = settings.keepAwake
            setOnCheckedChangeListener { _, checked -> settings.keepAwake = checked }
        }
        setupSpinner(R.id.sizeSpinner, HostSettings.SIZE_OPTIONS, settings.maxSize,
            { if (it == 0) "Native" else "${it}p" }) { settings.maxSize = it; restartHint() }
        setupSpinner(R.id.bitrateSpinner, HostSettings.BITRATE_OPTIONS, settings.bitrateMbps,
            { "$it Mbps" }) { settings.bitrateMbps = it; restartHint() }
        setupSpinner(R.id.fpsSpinner, HostSettings.FPS_OPTIONS, settings.fps,
            { "$it fps" }) { settings.fps = it; restartHint() }
    }

    override fun onResume() {
        super.onResume()
        ScreenShareService.stateListener = { runOnUiThread { renderHost() } }
        renderHost()
        renderDevices()
        discovery.start()
    }

    override fun onPause() {
        ScreenShareService.stateListener = null
        discovery.stop()
        super.onPause()
    }

    private fun setupSpinner(id: Int, values: List<Int>, current: Int, label: (Int) -> String, onPick: (Int) -> Unit) {
        val spinner = findViewById<Spinner>(id)
        spinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, values.map(label))
        spinner.setSelection(values.indexOf(current).coerceAtLeast(0))
        spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (values[position] != current || spinner.tag != null) onPick(values[position])
                spinner.tag = true
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
    }

    private fun restartHint() {
        if (ScreenShareService.running) {
            Toast.makeText(this, "Stop and start sharing again to apply.", Toast.LENGTH_SHORT).show()
        }
    }

    // ---- Host ----

    private fun renderHost() {
        val running = ScreenShareService.running
        shareStatus.text = when {
            running && ScreenShareService.clientCount > 0 ->
                "Sharing · ${ScreenShareService.clientCount} controller(s) connected"
            running -> "Sharing · waiting for a controller"
            ScreenShareService.lastError != null -> ScreenShareService.lastError
            else -> "Not sharing"
        }
        shareButton.text = if (running) "Stop sharing" else "Start sharing"
        passwordView.text = settings.password
        val ips = localAddresses()
        addressView.text = if (ips.isEmpty()) "No network connection"
        else ips.joinToString("\n") { "$it:${settings.port}" }

        val enabled = RemoteInputService.isEnabled(this)
        controlStatus.text = if (enabled) "Remote control allowed (accessibility service on)."
        else "View only. To allow controlling this device, turn on “Android Remote” under Accessibility." +
            " On Android 13+, if it is greyed out: App info → ⋮ → Allow restricted settings."
        controlButton.text = if (enabled) "Accessibility settings" else "Allow remote control"

        val granted = Unattended.isCaptureGranted(this)
        val battery = Unattended.isIgnoringBatteryOptimizations(this)
        fun mark(ok: Boolean) = if (ok) "✓" else "✗"
        unattendedStatus.text = buildString {
            append("${mark(granted)} Screen capture pre-approved")
            if (!granted) {
                append(if (Build.VERSION.SDK_INT >= 30) " — tap “Set up on this phone”, or from a PC run:"
                else " — connect to a PC once and run:")
                append("\n    ${Unattended.adbCommand(this@MainActivity)}")
            }
            append("\n${mark(enabled)} Remote control (accessibility) on — also used to auto-start")
            append("\n${mark(battery)} Battery optimization off for this app")
            if (settings.unattended) {
                append(if (granted && enabled) "\nSharing starts at boot and restarts if it stops."
                else "\nUnattended mode is on but can't work until the ✗ items are fixed.")
                append(" After a reboot, a PIN/pattern-locked phone must be unlocked once.")
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleSetupIntent(intent)
    }

    /** Sent by a USB/ADB setup from another phone once it has granted screen capture. */
    private fun handleSetupIntent(intent: Intent?) {
        if (intent?.getBooleanExtra(Unattended.EXTRA_ENABLE, false) != true) return
        intent.removeExtra(Unattended.EXTRA_ENABLE)
        // Ignored unless the ADB grant is really in place, so a normal app can't switch this on.
        if (!Unattended.isCaptureGranted(this)) return
        settings.unattended = true
        Unattended.stoppedByUser = false
        findViewById<CheckBox>(R.id.unattended).isChecked = true
        Unattended.ensureRunning(this)
    }

    private fun showAdbSetup() {
        AlertDialog.Builder(this)
            .setTitle("Set up unattended access")
            .setMessage(
                "This uses Android's Wireless debugging to give the app, once, the permissions that " +
                "normally need a PC: screen capture without the prompt, remote control and no battery limits.\n\n" +
                "1. Connect to Wi-Fi.\n" +
                "2. Developer options must be on (Settings → About phone → tap Build number 7 times).\n" +
                "3. In Developer options, turn on Wireless debugging, tap on it, then tap “Pair device with pairing code”.\n" +
                "4. Keep that code on screen, pull down the Android Remote notification, tap “Enter pairing code” and type it.\n\n" +
                "When it says Done, you can turn Wireless debugging off again."
            )
            .setPositiveButton("Start") { _, _ -> ensureConsent { startAdbSetup() } }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun startAdbSetup() {
        if (Build.VERSION.SDK_INT < 30) return
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIFICATIONS_SETUP)
            return
        }
        AdbSetupService.start(this)
        try {
            startActivity(
                Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
                    .putExtra(":settings:fragment_args_key", "toggle_adb_wireless")
            )
        } catch (e: Exception) {
            Toast.makeText(this, "Turn on Developer options first: tap Build number 7 times.", Toast.LENGTH_LONG).show()
            startActivity(Intent(Settings.ACTION_DEVICE_INFO_SETTINGS))
        }
    }

    private fun openBatterySettings() {
        try {
            // The list of apps; pick Android Remote and choose "Don't optimize". (The one-tap request dialog
            // needs a permission that Google Play restricts.)
            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        } catch (e: Exception) {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        }
    }

    private fun startSharing() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIFICATIONS)
            return
        }
        requestCapture()
    }

    private fun requestCapture() {
        ScreenShareService.lastError = null
        val mpm = getSystemService(MediaProjectionManager::class.java)
        // Touches are mapped onto the whole screen, so don't offer "share one app" on Android 14+.
        val intent = if (Build.VERSION.SDK_INT >= 34) {
            mpm.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
        } else mpm.createScreenCaptureIntent()
        @Suppress("DEPRECATION")
        startActivityForResult(intent, REQ_CAPTURE)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        // Sharing works without the notification permission; we just asked once.
        if (requestCode == REQ_NOTIFICATIONS) requestCapture()
        if (requestCode == REQ_NOTIFICATIONS_SETUP) {
            if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) startAdbSetup()
            else Toast.makeText(this, "Setup needs notifications: the pairing code is typed into one.", Toast.LENGTH_LONG).show()
        }
    }

    @Deprecated("Deprecated in Java")
    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_CAPTURE) {
            if (resultCode == RESULT_OK && data != null) {
                Unattended.stoppedByUser = false
                ScreenShareService.start(this, resultCode, data)
                shareStatus.text = "Starting…"
            } else {
                Toast.makeText(this, "Screen capture permission denied.", Toast.LENGTH_SHORT).show()
            }
        }
    }

    /**
     * The in-app notice Google Play requires before the Accessibility service is used: it says what the
     * service can access and why, and needs an explicit tap to agree.
     */
    private fun showAccessibilityDisclosure(onAccept: () -> Unit = {}) {
        AlertDialog.Builder(this)
            .setTitle("Allow remote control of this phone?")
            .setMessage(R.string.accessibility_disclosure)
            .setCancelable(false)
            .setPositiveButton("I agree") { _, _ ->
                settings.accessibilityConsent = true
                renderHost()
                onAccept()
            }
            .setNegativeButton("No thanks") { _, _ ->
                Toast.makeText(this, "Remote control stays off. You can still watch and control other phones.", Toast.LENGTH_LONG).show()
            }
            .show()
    }

    private fun ensureConsent(then: () -> Unit) {
        if (settings.accessibilityConsent) then() else showAccessibilityDisclosure(then)
    }

    private fun openAccessibilitySettings() {
        try {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        } catch (e: Exception) {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        }
    }

    private fun editPassword() {
        val input = EditText(this).apply {
            setText(settings.password)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
        }
        AlertDialog.Builder(this)
            .setTitle("Access password")
            .setMessage("Controllers need this password. Use at least 8 characters.")
            .setView(padded(input))
            .setPositiveButton("Save") { _, _ ->
                val pw = input.text.toString().trim()
                if (pw.length < 8) {
                    Toast.makeText(this, "Password too short.", Toast.LENGTH_SHORT).show()
                } else {
                    settings.password = pw
                    renderHost()
                    restartHint()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun localAddresses(): List<String> = try {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.toList() }
            .filterIsInstance<Inet4Address>()
            .mapNotNull { it.hostAddress }
    } catch (e: Exception) {
        emptyList()
    }

    // ---- Controller ----

    private fun renderDevices() {
        nearbyList.removeAllViews()
        if (nearby.isEmpty()) {
            nearbyList.addView(hint("Searching the local network… Devices appear here once they start sharing."))
        }
        for (d in nearby) {
            nearbyList.addView(deviceRow(d.name, "${d.host}:${d.port}") { connectTo(d.name, d.host, d.port) })
        }

        savedList.removeAllViews()
        val saved = store.all()
        if (saved.isEmpty()) savedList.addView(hint("No saved devices yet."))
        for (d in saved) {
            val row = deviceRow(d.name, "${d.host}:${d.port}") { RemoteActivity.start(this, d.name, d.host, d.port, d.password) }
            row.setOnLongClickListener { editDevice(d); true }
            savedList.addView(row)
        }
    }

    private fun hint(text: String) = TextView(this).apply {
        this.text = text
        setTextAppearance(android.R.style.TextAppearance_Material_Body1)
        alpha = 0.7f
        setPadding(0, dp(8), 0, dp(8))
    }

    private fun deviceRow(title: String, subtitle: String, onClick: () -> Unit): View {
        val row = layoutInflater.inflate(R.layout.item_device, nearbyList, false)
        row.findViewById<TextView>(R.id.title).text = title
        row.findViewById<TextView>(R.id.subtitle).text = subtitle
        row.setOnClickListener { onClick() }
        return row
    }

    private fun connectTo(name: String, host: String, port: Int) {
        val saved = store.find(host, port)
        if (saved != null && saved.password.isNotEmpty()) {
            RemoteActivity.start(this, saved.name, host, port, saved.password)
            return
        }
        val input = EditText(this).apply {
            hint = "Password shown on $name"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
        }
        AlertDialog.Builder(this)
            .setTitle("Connect to $name")
            .setView(padded(input))
            .setPositiveButton("Connect") { _, _ ->
                val pw = input.text.toString().trim()
                store.save(SavedDevice(name, host, port, pw))
                renderDevices()
                RemoteActivity.start(this, name, host, port, pw)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun editDevice(existing: SavedDevice?) {
        val form = layoutInflater.inflate(R.layout.dialog_device, null)
        val name = form.findViewById<EditText>(R.id.name)
        val host = form.findViewById<EditText>(R.id.host)
        val port = form.findViewById<EditText>(R.id.port)
        val password = form.findViewById<EditText>(R.id.devicePassword)
        if (existing != null) {
            name.setText(existing.name)
            host.setText(existing.host)
            port.setText(existing.port.toString())
            password.setText(existing.password)
        } else {
            port.setText(Protocol.DEFAULT_PORT.toString())
        }
        val builder = AlertDialog.Builder(this)
            .setTitle(if (existing == null) "Add device" else "Edit device")
            .setView(form)
            .setPositiveButton(if (existing == null) "Save & connect" else "Save") { _, _ ->
                val h = host.text.toString().trim()
                if (h.isEmpty()) {
                    Toast.makeText(this, "Enter the device's address.", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                val device = SavedDevice(
                    name.text.toString().trim().ifEmpty { h }, h,
                    port.text.toString().toIntOrNull() ?: Protocol.DEFAULT_PORT,
                    password.text.toString().trim(),
                    existing?.unlock.orEmpty(),
                    existing?.geometry.orEmpty(),
                )
                store.save(device, existing)
                renderDevices()
                if (existing == null) RemoteActivity.start(this, device.name, device.host, device.port, device.password)
            }
            .setNegativeButton("Cancel", null)
        if (existing != null) {
            builder.setNeutralButton("Delete") { _, _ -> store.remove(existing); renderDevices() }
        }
        builder.show()
    }

    private fun padded(v: View): View = LinearLayout(this).apply {
        setPadding(dp(20), dp(8), dp(20), 0)
        addView(v, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    companion object {
        private const val REQ_CAPTURE = 1
        private const val REQ_NOTIFICATIONS = 2
        private const val REQ_NOTIFICATIONS_SETUP = 3
    }
}
