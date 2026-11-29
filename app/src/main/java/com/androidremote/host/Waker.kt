package com.androidremote.host

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.PowerManager

/**
 * Turns the screen on. The wake lock is the usual way, but some phones (Samsung especially) ignore it
 * in some states, so if the screen is still off a moment later a transparent activity that asks for the
 * screen to be turned on is started as well.
 */
object Waker {
    private val main = Handler(Looper.getMainLooper())

    @Suppress("DEPRECATION")
    fun wake(context: Context) {
        val pm = context.getSystemService(PowerManager::class.java)
        pm.newWakeLock(
            PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP, "AndroidRemote:wake"
        ).acquire(8_000)
        main.postDelayed({
            if (!pm.isInteractive) {
                // The accessibility service may start activities from the background; a plain service may not.
                val starter: Context = RemoteInputService.instance ?: context
                try {
                    starter.startActivity(Intent(starter, WakeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch (_: Exception) {
                }
            }
        }, 700)
    }

    fun isScreenOn(context: Context) = context.getSystemService(PowerManager::class.java).isInteractive
}
