package com.androidremote.host

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import android.annotation.TargetApi
import com.androidremote.MainActivity
import com.androidremote.R
import io.github.muntashirakon.adb.android.AdbMdns
import java.net.InetAddress
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * One-time setup without a PC (Android 11+): the user opens "Wireless debugging → Pair device with
 * pairing code" and types the code into this service's notification, so they never leave Settings
 * (leaving would close the pairing dialog). We pair with our own adbd, connect, and grant ourselves
 * the unattended-mode permissions.
 */
@TargetApi(30)
class AdbSetupService : Service() {

    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private var pairingMdns: AdbMdns? = null
    private var connectMdns: AdbMdns? = null
    @Volatile private var pairingHost: String? = null
    @Volatile private var pairingPort = -1
    @Volatile private var connectHost: String? = null
    @Volatile private var connectPort = -1
    @Volatile private var busy = false
    @Volatile private var done = false
    /** Probe mode: instead of granting permissions, test whether a shell-level screenshot shows protected screens. */
    @Volatile private var probeMode = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> { probeMode = false; start() }
            ACTION_PROBE -> { probeMode = true; start() }
            ACTION_CODE -> {
                val code = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(KEY_CODE)?.toString()
                    ?.filter { it.isDigit() }.orEmpty()
                if (code.length != 6) {
                    update("That wasn't a 6-digit code. Try again.", askCode = true)
                } else if (!done) {
                    if (pairingMdns == null) start() // service was restarted; resume discovery
                    worker.execute { if (!done) pairAndGrant(code) }
                }
            }
            ACTION_CANCEL -> stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun start() {
        val n = buildNotification(
            if (probeMode) "Turn on Wireless debugging. If this phone is already paired, nothing else is needed." +
                " Otherwise choose “Pair device with pairing code” and enter the code here."
            else "Turn on Wireless debugging, tap it, choose “Pair device with pairing code”, then enter the code here.",
            askCode = true,
        )
        startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        if (pairingMdns != null) return
        pairingMdns = AdbMdns(this, AdbMdns.SERVICE_TYPE_TLS_PAIRING) { host: InetAddress?, port: Int ->
            pairingHost = host?.hostAddress
            pairingPort = if (host != null) port else -1
        }.also { it.start() }
        connectMdns = AdbMdns(this, AdbMdns.SERVICE_TYPE_TLS_CONNECT) { host: InetAddress?, port: Int ->
            connectHost = host?.hostAddress
            connectPort = if (host != null) port else -1
            // Already paired in an earlier run? Then no code is needed.
            if (host != null && !busy && !done) worker.execute { tryExistingPairing() }
        }.also { it.start() }
        main.postDelayed({ if (!done) { update("Setup timed out. Start it again from the app.", false); finishLater() } },
            TIMEOUT_MS)
    }

    private fun tryExistingPairing() {
        if (busy || done) return
        val host = connectHost ?: return
        busy = true
        try {
            val adb = try {
                LocalAdb(this).apply { setTimeout(8, TimeUnit.SECONDS) }.takeIf { it.connect(host, connectPort) }
            } catch (e: Exception) {
                Log.i(TAG, "Not paired yet: ${e.message}")
                null
            }
            // Connected means a key was paired earlier. From here on, failures are real: show them.
            if (adb != null) {
                try {
                    afterConnected(adb)
                } catch (e: Exception) {
                    Log.w(TAG, "Granting failed", e)
                    update("Connected, but granting failed: ${e.message ?: e.javaClass.simpleName}", askCode = false)
                    finishLater()
                }
            }
        } finally {
            busy = false
        }
    }

    private fun pairAndGrant(code: String) {
        busy = true
        var stage = "Pairing"
        try {
            update("Pairing…", askCode = false)
            val host = waitFor { pairingHost?.takeIf { pairingPort > 0 } }
                ?: throw IllegalStateException("Couldn't find the pairing dialog. Keep “Pair device with pairing code” open and try again.")
            val adb = LocalAdb(this).apply { setTimeout(10, TimeUnit.SECONDS) }
            adb.pair(host, pairingPort, code)
            stage = "Connecting"
            update("Paired. Connecting…", askCode = false)
            val cHost = waitFor { connectHost?.takeIf { connectPort > 0 } }
                ?: throw IllegalStateException("Paired, but Wireless debugging isn't reachable. Is it still on?")
            if (!adb.connect(cHost, connectPort)) throw IllegalStateException("ADB connection was refused.")
            stage = "Granting"
            afterConnected(adb)
        } catch (e: Exception) {
            Log.w(TAG, "Setup failed at: $stage", e)
            val reason = e.message ?: e.javaClass.simpleName
            if (stage == "Pairing") {
                update("Pairing failed: $reason\nCheck the code (a new one appears each time) and try again.", askCode = true)
            } else {
                // The phone is paired by now, so a retry needs no new code.
                update("$stage failed: $reason\nTap Start setup again from the app; no new code is needed.", askCode = false)
                finishLater()
            }
        } finally {
            busy = false
        }
    }

    private fun afterConnected(adb: LocalAdb) = if (probeMode) probe(adb) else grant(adb)

    /**
     * Takes a screenshot as the ADB shell user while the user shows a protected screen (their pattern
     * entry, say) and reports whether it came out black. This tells us whether a scrcpy-style capture
     * could ever see such screens on this phone, before we build one.
     */
    private fun probe(adb: LocalAdb) {
        update(
            "Connected. In the next 20 seconds, open the screen you want to test, for example " +
                "Settings → Lock screen → Screen lock type, so your pattern screen is showing. Capturing…",
            askCode = false,
        )
        Thread.sleep(20_000)
        val bytes = adb.execBytes("screencap -p")
        try { adb.close() } catch (_: Exception) {}
        val options = android.graphics.BitmapFactory.Options().apply { inSampleSize = 4 }
        val bitmap = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        done = true
        if (bitmap == null) {
            update("No picture came back: " + String(bytes.copyOf(minOf(bytes.size, 160))).trim().ifEmpty { "(nothing)" }, askCode = false)
            finishLater()
            return
        }
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        val fraction = CaptureProbe.nonBlackFraction(pixels)
        val saved = savePicture(bytes)
        val percent = "%.1f".format(java.util.Locale.US, fraction * 100)
        update(
            (if (CaptureProbe.isBlackedOut(fraction)) "BLACK: the shell-level capture shows nothing ($percent% lit). " +
                "Either this screen is blocked even for ADB, or it wasn't showing. "
            else "VISIBLE: the capture has content ($percent% lit). ") +
                (if (saved) "The picture is in Gallery → Pictures/AndroidRemote." else ""),
            askCode = false,
        )
        finishLater()
    }

    private fun savePicture(png: ByteArray): Boolean = try {
        val values = android.content.ContentValues().apply {
            put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, "androidremote-probe-${System.currentTimeMillis()}.png")
            put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, "Pictures/AndroidRemote")
        }
        val uri = contentResolver.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        uri != null && contentResolver.openOutputStream(uri)?.use { it.write(png); true } == true
    } catch (e: Exception) {
        Log.w(TAG, "Couldn't save the picture", e)
        false
    }

    private fun grant(adb: LocalAdb) {
        update("Granting permissions…", askCode = false)
        val output = adb.grantUnattendedPermissions(this)
        Log.i(TAG, "Grant output: $output")
        try { adb.close() } catch (_: Exception) {}
        if (!Unattended.isCaptureGranted(this)) {
            update("Android didn't accept the screen-capture grant on this device. Output: $output", askCode = false)
            finishLater()
            return
        }
        done = true
        HostSettings(this).unattended = true
        Unattended.stoppedByUser = false
        update("Done! Unattended access is set up. You can turn Wireless debugging off now.", askCode = false)
        main.postDelayed({ Unattended.ensureRunning(this) }, 3_000)
        finishLater()
    }

    private fun <T> waitFor(timeoutMs: Long = 15_000, value: () -> T?): T? {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            value()?.let { return it }
            Thread.sleep(250)
        }
        return value()
    }

    private fun finishLater() = main.post {
        // Leave the final message on screen after the service stops.
        stopForeground(STOP_FOREGROUND_DETACH)
        stopSelf()
    }

    override fun onDestroy() {
        pairingMdns?.stop()
        connectMdns?.stop()
        main.removeCallbacksAndMessages(null)
        worker.shutdownNow()
        super.onDestroy()
    }

    private fun update(text: String, askCode: Boolean) {
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification(text, askCode))
    }

    private fun buildNotification(text: String, askCode: Boolean): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL_ID, "Setup", NotificationManager.IMPORTANCE_HIGH))
        }
        val builder = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_share)
            .setContentTitle("Android Remote setup")
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setOnlyAlertOnce(true)
            .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE))
        if (askCode) {
            val reply = PendingIntent.getService(
                this, 1, Intent(this, AdbSetupService::class.java).setAction(ACTION_CODE),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
            )
            builder.addAction(
                Notification.Action.Builder(null, "Enter pairing code", reply)
                    .addRemoteInput(RemoteInput.Builder(KEY_CODE).setLabel("6-digit pairing code").build())
                    .build()
            )
            val cancel = PendingIntent.getService(
                this, 2, Intent(this, AdbSetupService::class.java).setAction(ACTION_CANCEL), PendingIntent.FLAG_IMMUTABLE
            )
            builder.addAction(Notification.Action.Builder(null, "Cancel", cancel).build())
        }
        return builder.build()
    }

    companion object {
        private const val TAG = "AdbSetup"
        private const val CHANNEL_ID = "setup"
        private const val NOTIFICATION_ID = 2
        private const val KEY_CODE = "code"
        private const val TIMEOUT_MS = 10 * 60 * 1000L
        private const val ACTION_START = "com.androidremote.adbsetup.START"
        private const val ACTION_CODE = "com.androidremote.adbsetup.CODE"
        private const val ACTION_CANCEL = "com.androidremote.adbsetup.CANCEL"
        private const val ACTION_PROBE = "com.androidremote.adbsetup.PROBE"

        fun startProbe(context: Context) {
            context.startForegroundService(Intent(context, AdbSetupService::class.java).setAction(ACTION_PROBE))
        }

        fun start(context: Context) {
            context.startForegroundService(Intent(context, AdbSetupService::class.java).setAction(ACTION_START))
        }
    }
}
