package com.androidremote.host

import android.app.AppOpsManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.util.Log

/**
 * Unattended mode: once `adb shell appops set <pkg> PROJECT_MEDIA allow` has been run, Android
 * approves screen capture without showing the consent dialog. We then start sharing on our own
 * (at boot, and again whenever it stops) from the accessibility service, which also exempts the
 * app from Android's background-activity-start restrictions.
 */
object Unattended {
    private const val TAG = "Unattended"
    private const val OP_PROJECT_MEDIA = "android:project_media"

    /** Intent extra a setup tool uses to switch unattended mode on once the capture grant is in place. */
    const val EXTRA_ENABLE = "enable_unattended"

    /** Set when the user explicitly stops sharing; cleared when they start it again or reboot. */
    @Volatile var stoppedByUser = false

    @Volatile private var lastLaunchAt = 0L

    fun adbCommand(context: Context) = "adb shell appops set ${context.packageName} PROJECT_MEDIA allow"

    fun isCaptureGranted(context: Context): Boolean {
        val ops = context.getSystemService(AppOpsManager::class.java)
        return try {
            val mode = if (Build.VERSION.SDK_INT >= 29) {
                ops.unsafeCheckOpNoThrow(OP_PROJECT_MEDIA, Process.myUid(), context.packageName)
            } else {
                @Suppress("DEPRECATION")
                ops.checkOpNoThrow(OP_PROJECT_MEDIA, Process.myUid(), context.packageName)
            }
            mode == AppOpsManager.MODE_ALLOWED
        } catch (e: Exception) {
            Log.w(TAG, "Can't read capture permission", e)
            false
        }
    }

    fun isIgnoringBatteryOptimizations(context: Context): Boolean =
        context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)

    /** Starts sharing if unattended mode wants it running and it isn't. Safe to call often. */
    fun ensureRunning(context: Context) {
        if (!HostSettings(context).unattended || stoppedByUser || ScreenShareService.running) return
        if (!isCaptureGranted(context)) {
            Log.i(TAG, "Unattended mode is on but the ADB capture grant is missing")
            return
        }
        val now = SystemClock.elapsedRealtime()
        if (now - lastLaunchAt < 20_000 && lastLaunchAt != 0L) return // a start is probably in flight
        lastLaunchAt = now
        try {
            context.startActivity(
                Intent(context, CaptureStarterActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
            )
        } catch (e: Exception) {
            Log.w(TAG, "Could not start capture", e)
        }
    }
}

/** Kicks unattended mode at boot and after app updates. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> Unattended.ensureRunning(context)
        }
    }
}
