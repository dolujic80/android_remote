package com.androidremote.host

import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Point
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.AudioManager
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import android.view.Display
import com.androidremote.MainActivity
import com.androidremote.R
import com.androidremote.net.Gesture
import com.androidremote.net.Message
import com.androidremote.net.Protocol
import com.androidremote.net.ServerCredentials
import com.androidremote.net.Unlock

/** Foreground service that captures the screen and serves it to controllers. */
class ScreenShareService : Service(), ScreenEncoder.Listener, StreamServer.Callbacks {

    private lateinit var handlerThread: HandlerThread
    private lateinit var handler: Handler
    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var encoder: ScreenEncoder? = null
    private var server: StreamServer? = null
    private var nsdListener: NsdManager.RegistrationListener? = null
    private var awakeLock: PowerManager.WakeLock? = null
    private lateinit var settings: HostSettings
    private var captureSize = Point()
    private var effectiveMaxSize = 0

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) {}
        override fun onDisplayRemoved(displayId: Int) {}
        override fun onDisplayChanged(displayId: Int) {
            if (displayId == Display.DEFAULT_DISPLAY) handler.post { restartEncoderIfRotated() }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        settings = HostSettings(this)
        handlerThread = HandlerThread("ScreenShare").also { it.start() }
        handler = Handler(handlerThread.looper)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            Unattended.stoppedByUser = true
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action != ACTION_START || projection != null) return START_NOT_STICKY

        val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, 0)
        @Suppress("DEPRECATION")
        val data: Intent? = if (Build.VERSION.SDK_INT >= 33) {
            intent.getParcelableExtra(EXTRA_DATA, Intent::class.java)
        } else intent.getParcelableExtra(EXTRA_DATA)
        if (data == null) {
            stopSelf()
            return START_NOT_STICKY
        }

        val notification = buildNotification(0)
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        try {
            val mpm = getSystemService(MediaProjectionManager::class.java)
            val proj = mpm.getMediaProjection(resultCode, data) ?: throw IllegalStateException("No projection")
            proj.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() {
                    stopSelf()
                }
            }, handler)
            projection = proj
            instance = this
            handler.post { startCapture() }
        } catch (e: Exception) {
            Log.e(TAG, "Could not start screen capture", e)
            lastError = "Could not start screen capture: ${e.message}"
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun realSize(): Point {
        val display = getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        val p = Point()
        @Suppress("DEPRECATION")
        display.getRealSize(p)
        return p
    }

    private fun videoSize(real: Point, maxSize: Int): Point {
        val longSide = maxOf(real.x, real.y)
        val scale = if (maxSize in 1 until longSide) maxSize.toDouble() / longSide else 1.0
        fun align(v: Double) = maxOf(16, (v.toInt() / 16) * 16)
        return Point(align(real.x * scale), align(real.y * scale))
    }

    private fun createEncoder(real: Point): ScreenEncoder {
        // Try the requested size first, then smaller ones if the hardware encoder refuses it.
        val candidates = listOf(effectiveMaxSize, 1920, 1600, 1280, 1024, 720)
            .filter { it == effectiveMaxSize || effectiveMaxSize == 0 || it < effectiveMaxSize }
            .distinct()
        var lastError: Exception? = null
        for (max in candidates) {
            val size = videoSize(real, max)
            try {
                val enc = ScreenEncoder(size.x, size.y, settings.bitrateMbps * 1_000_000, settings.fps, this)
                enc.start()
                effectiveMaxSize = max
                return enc
            } catch (e: Exception) {
                Log.w(TAG, "Encoder rejected ${size.x}x${size.y}", e)
                lastError = e
            }
        }
        throw lastError ?: IllegalStateException("No encoder")
    }

    private fun startCapture() {
        val proj = projection ?: return
        try {
            // Server first, so it is ready for the codec config the encoder emits on its first frame.
            val srv = StreamServer(settings.port, ServerCredentials.create(settings.password), this)
            srv.start()
            server = srv

            effectiveMaxSize = settings.maxSize
            captureSize = realSize()
            val enc = createEncoder(captureSize)
            encoder = enc
            virtualDisplay = proj.createVirtualDisplay(
                "AndroidRemote", enc.width, enc.height, resources.displayMetrics.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, enc.inputSurface, null, null
            )
            getSystemService(DisplayManager::class.java).registerDisplayListener(displayListener, handler)

            registerNsd()
            running = true
            lastError = null
            notifyState()
        } catch (e: Exception) {
            Log.e(TAG, "Capture failed", e)
            lastError = "Sharing failed: ${e.message}"
            stopSelf()
        }
    }

    /** VirtualDisplay can't be recreated on Android 14+, so resize it and swap in a new encoder. */
    private fun restartEncoderIfRotated() {
        val vd = virtualDisplay ?: return
        val real = realSize()
        if (real == captureSize) return
        captureSize = real
        vd.surface = null
        encoder?.stop()
        try {
            val enc = createEncoder(real)
            encoder = enc
            vd.resize(enc.width, enc.height, resources.displayMetrics.densityDpi)
            vd.surface = enc.inputSurface
        } catch (e: Exception) {
            Log.e(TAG, "Encoder restart failed", e)
            lastError = "Encoder failed after rotation: ${e.message}"
            stopSelf()
        }
    }

    private fun registerNsd() {
        val info = NsdServiceInfo().apply {
            serviceName = deviceName()
            serviceType = Protocol.NSD_SERVICE_TYPE
            port = settings.port
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(serviceInfo: NsdServiceInfo) {}
            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                Log.w(TAG, "NSD registration failed: $errorCode")
            }
            override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) {}
            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
        }
        try {
            getSystemService(NsdManager::class.java).registerService(info, NsdManager.PROTOCOL_DNS_SD, listener)
            nsdListener = listener
        } catch (e: Exception) {
            Log.w(TAG, "NSD unavailable", e)
        }
    }

    override fun onDestroy() {
        running = false
        instance = null
        clientCount = 0
        try { getSystemService(DisplayManager::class.java).unregisterDisplayListener(displayListener) } catch (_: Exception) {}
        nsdListener?.let {
            try { getSystemService(NsdManager::class.java).unregisterService(it) } catch (_: Exception) {}
        }
        server?.stop()
        virtualDisplay?.release()
        encoder?.stop()
        projection?.stop()
        releaseAwakeLock()
        handlerThread.quitSafely()
        notifyState()
        // Sharing ended without the user asking (system stop, crash, rotation failure): restart it.
        if (settings.unattended && !Unattended.stoppedByUser) RemoteInputService.instance?.scheduleCheck(5_000)
        super.onDestroy()
    }

    // ---- ScreenEncoder.Listener ----

    override fun onVideoConfig(width: Int, height: Int, csd: ByteArray) {
        server?.broadcastConfig(width, height, csd)
    }

    override fun onVideoFrame(data: ByteArray, ptsUs: Long, keyFrame: Boolean) {
        server?.broadcastFrame(data, ptsUs, keyFrame)
    }

    // ---- StreamServer.Callbacks ----

    override fun deviceName(): String {
        val name = Settings.Global.getString(contentResolver, Settings.Global.DEVICE_NAME)
        return if (name.isNullOrBlank()) "${Build.MANUFACTURER} ${Build.MODEL}" else name
    }

    override fun isControlEnabled(): Boolean = RemoteInputService.instance != null

    override fun requestKeyFrame() {
        encoder?.requestKeyFrame()
    }

    override fun onClientsChanged(count: Int) {
        clientCount = count
        handler.post {
            if (count > 0 && settings.keepAwake) acquireAwakeLock() else if (count == 0) releaseAwakeLock()
            getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification(count))
        }
        notifyState()
    }

    fun onControlAvailabilityChanged() {
        server?.broadcastHello()
        notifyState()
    }

    override fun onControlMessage(message: Message): String? {
        val input = RemoteInputService.instance
        val noControl = "Remote control is off on this device: enable the Android Remote accessibility service."
        // Everything that works through the Accessibility service needs the owner's consent on this phone.
        val actionId = if (message.type == Protocol.MSG_ACTION) message.reader().readInt() else -1
        val usesAccessibility = when (message.type) {
            Protocol.MSG_GESTURE, Protocol.MSG_TEXT, Protocol.MSG_KEY, Protocol.MSG_UNLOCK -> true
            Protocol.MSG_ACTION -> actionId !in listOf(Protocol.ACTION_VOLUME_UP, Protocol.ACTION_VOLUME_DOWN, Protocol.ACTION_WAKE)
            else -> false
        }
        if (usesAccessibility && !settings.accessibilityConsent) {
            return "Remote control is off on this phone until its owner accepts the Accessibility notice in Android Remote."
        }
        when (message.type) {
            Protocol.MSG_GESTURE -> {
                input ?: return noControl
                input.performGesture(Gesture.decode(message.reader()))
            }
            Protocol.MSG_ACTION -> {
                when (val action = message.reader().readInt()) {
                    Protocol.ACTION_VOLUME_UP, Protocol.ACTION_VOLUME_DOWN -> {
                        getSystemService(AudioManager::class.java).adjustStreamVolume(
                            AudioManager.STREAM_MUSIC,
                            if (action == Protocol.ACTION_VOLUME_UP) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER,
                            AudioManager.FLAG_SHOW_UI
                        )
                    }
                    Protocol.ACTION_WAKE -> {
                        Waker.wake(this)
                        // Say what happened a moment later: the screen may refuse to turn on, or it may turn on to a
                        // lock screen that is hidden from screen capture and so looks black.
                        handler.postDelayed({
                            when {
                                !Waker.isScreenOn(this) -> server?.broadcastStatus(
                                    "The screen did not turn on. If the phone is in a closed flip cover, open it."
                                )
                                getSystemService(KeyguardManager::class.java).isDeviceLocked -> server?.broadcastStatus(
                                    "This phone is locked with a PIN/pattern. Android hides that screen from sharing; " +
                                        "use ⋮ → Unlock phone."
                                )
                            }
                        }, 2000)
                    }
                    else -> {
                        input ?: return noControl
                        if (!input.performAction(action)) return "That action isn't supported on this Android version."
                    }
                }
            }
            Protocol.MSG_UNLOCK -> {
                input ?: return noControl
                val request = Unlock.decode(message.reader())
                if (!Unlock.isValid(request.kind, request.secret)) return "That pattern or PIN isn't valid."
                input.unlock(request.kind, request.secret, request.geometry) { text -> server?.broadcastStatus(text) }
            }
            Protocol.MSG_TEXT -> {
                input ?: return noControl
                if (!input.typeText(message.reader().readUTF())) return "Tap a text field on the remote screen first."
            }
            Protocol.MSG_KEY -> {
                input ?: return noControl
                if (!input.pressKey(message.reader().readInt())) return "Tap a text field on the remote screen first."
            }
        }
        return null
    }

    // ---- Power ----

    @Suppress("DEPRECATION")
    private fun acquireAwakeLock() {
        if (awakeLock?.isHeld == true) return
        awakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.SCREEN_DIM_WAKE_LOCK, "AndroidRemote:viewer")
            .also { it.acquire(4 * 60 * 60 * 1000L) }
    }

    private fun releaseAwakeLock() {
        awakeLock?.let { if (it.isHeld) it.release() }
        awakeLock = null
    }

    // ---- Notification ----

    private fun buildNotification(clients: Int): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Screen sharing", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val openApp = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, ScreenShareService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE
        )
        val text = if (clients == 0) "Waiting for a controller on port ${settings.port}"
        else "$clients controller(s) connected"
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_share)
            .setContentTitle("Sharing this screen")
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(openApp)
            .addAction(Notification.Action.Builder(null, "Stop", stop).build())
            .build()
    }

    companion object {
        private const val TAG = "ScreenShareService"
        private const val CHANNEL_ID = "sharing"
        private const val NOTIFICATION_ID = 1
        const val ACTION_START = "com.androidremote.START"
        const val ACTION_STOP = "com.androidremote.STOP"
        const val EXTRA_RESULT_CODE = "resultCode"
        const val EXTRA_DATA = "data"

        @Volatile var instance: ScreenShareService? = null
            private set
        @Volatile var running = false
            private set
        @Volatile var clientCount = 0
            private set
        @Volatile var lastError: String? = null

        /** Called on any thread when sharing state changes; MainActivity sets it while visible. */
        @Volatile var stateListener: (() -> Unit)? = null

        private fun notifyState() {
            stateListener?.invoke()
        }

        fun start(context: Context, resultCode: Int, data: Intent) {
            val intent = Intent(context, ScreenShareService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_RESULT_CODE, resultCode)
                .putExtra(EXTRA_DATA, data)
            context.startForegroundService(intent)
        }

        fun stop(context: Context) {
            context.startService(Intent(context, ScreenShareService::class.java).setAction(ACTION_STOP))
        }
    }
}
