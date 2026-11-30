package com.androidremote.usbadb

import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Bundle
import android.widget.Button
import android.widget.TextView
import com.androidremote.R
import com.androidremote.host.AdbGrants
import com.androidremote.host.AdbInstall
import com.androidremote.host.AdbKeys
import java.io.File
import java.io.IOException
import java.net.SocketTimeoutException

/**
 * Sets up another phone (typically an older one without Wireless debugging) over a USB cable:
 * this phone is the ADB host, the other phone only needs USB debugging turned on.
 */
class UsbSetupActivity : Activity() {

    private lateinit var usb: UsbManager
    private lateinit var status: TextView
    private lateinit var button: Button
    @Volatile private var transport: UsbTransport? = null
    @Volatile private var running = false

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                ACTION_PERMISSION -> {
                    val device = device(intent)
                    if (device != null && intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)) {
                        start(device)
                    } else {
                        show("USB access was denied. Tap the button and choose Allow.")
                    }
                }
                UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                    transport?.close()
                    refresh()
                }
                UsbManager.ACTION_USB_DEVICE_ATTACHED -> refresh()
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun device(intent: Intent): UsbDevice? =
        if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
        else intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_usb_setup)
        usb = getSystemService(UsbManager::class.java)
        status = findViewById(R.id.usbStatus)
        button = findViewById(R.id.usbStart)
        button.setOnClickListener { onButton() }
        val filter = IntentFilter().apply {
            addAction(ACTION_PERMISSION)
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        }
        // The flags argument exists since API 26 (our minimum); only Android 13+ acts on it.
        @Suppress("InlinedApi")
        registerReceiver(receiver, filter, null, null, RECEIVER_NOT_EXPORTED)
        refresh()
    }

    override fun onDestroy() {
        unregisterReceiver(receiver)
        transport?.close()
        super.onDestroy()
    }

    private fun adbDevices(): List<UsbDevice> =
        usb.deviceList.values.filter { UsbTransport.findInterface(it) != null }

    private fun refresh() {
        if (running) return
        val devices = adbDevices()
        if (devices.isEmpty()) {
            button.isEnabled = false
            button.text = "Waiting for a phone…"
            show(
                "No phone found on the cable yet.\n\n" +
                "• Plug an OTG adapter into THIS phone, and the other phone's USB cable into the adapter.\n" +
                "• On the other phone, turn on USB debugging (Settings → Developer options).\n" +
                "• Android Remote is installed on the other phone automatically if it's missing."
            )
        } else {
            button.isEnabled = true
            button.text = "Set up ${devices[0].productName ?: devices[0].deviceName}"
            show("Phone found. Tap the button, allow USB access here, then tap Allow on the other phone.")
        }
    }

    private fun onButton() {
        val device = adbDevices().firstOrNull() ?: return refresh()
        if (usb.hasPermission(device)) {
            start(device)
        } else {
            val pi = PendingIntent.getBroadcast(
                this, 0, Intent(ACTION_PERMISSION).setPackage(packageName), PendingIntent.FLAG_MUTABLE
            )
            usb.requestPermission(device, pi)
        }
    }

    private fun show(text: String) = runOnUiThread { status.text = text }

    private fun start(device: UsbDevice) {
        if (running) return
        running = true
        runOnUiThread { button.isEnabled = false }
        Thread({
            try {
                show("Connecting…")
                val keys = AdbKeys.load(this)
                val t = UsbTransport.open(usb, device)
                transport = t
                val client = AdbClient(t, keys.privateKey, keys.publicKey)
                client.connect(onWaitingForUser = {
                    show("On the OTHER phone: tap Allow on “Allow USB debugging?” (tick “Always allow”).")
                })
                val shell: (String) -> String = { client.shell(it) }
                installIfNeeded(client, shell)
                show("Granting permissions…")
                AdbGrants.apply(packageName, launchApp = true, shell = shell)
                if (AdbGrants.isCaptureGranted(packageName, shell)) {
                    show(
                        "Done! The other phone now starts sharing by itself, with no prompt, " +
                        "and remote control is switched on.\n\nYou can unplug it and turn USB debugging off."
                    )
                } else {
                    show("Android didn't accept the grant on the other phone.")
                }
            } catch (e: SocketTimeoutException) {
                show("Timed out. Did you tap Allow on the other phone? Unplug, plug in again and retry.")
            } catch (e: Exception) {
                show("Failed: ${e.message ?: e.javaClass.simpleName}")
            } finally {
                transport?.close()
                transport = null
                running = false
                runOnUiThread { refresh() }
            }
        }, "UsbSetup").start()
    }

    /** Puts this app on the other phone if it is missing or older than the copy running here. */
    private fun installIfNeeded(client: AdbClient, shell: (String) -> String) {
        show("Connected. Checking the other phone…")
        @Suppress("DEPRECATION")
        val ours = packageManager.getPackageInfo(packageName, 0).versionCode.toLong()
        val theirs = AdbInstall.installedVersion(packageName, shell)
        if (theirs != null && theirs >= ours) return

        val apk = File(applicationInfo.sourceDir)
        val size = apk.length()
        val what = if (theirs == null) "Installing" else "Updating"
        show("$what Android Remote on the other phone… 0%")
        var lastPercent = -1
        val result = apk.inputStream().use {
            client.execWithInput("cmd package install -S $size -r", it) { sent ->
                val percent = (sent * 100 / size).toInt()
                if (percent != lastPercent) {
                    lastPercent = percent
                    show("$what Android Remote on the other phone… $percent%")
                }
            }
        }
        if (!AdbInstall.succeeded(result)) throw IOException("Install failed. " + AdbInstall.explain(result))
    }

    companion object {
        private const val ACTION_PERMISSION = "com.androidremote.USB_PERMISSION"
    }
}
