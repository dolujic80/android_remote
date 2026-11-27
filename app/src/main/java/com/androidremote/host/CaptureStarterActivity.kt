package com.androidremote.host

import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.util.Log

/**
 * Invisible activity that asks for screen capture and starts sharing. With the ADB grant in place
 * the system answers immediately without showing anything, so this works with nobody at the device.
 */
class CaptureStarterActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) return // result is still on its way
        if (ScreenShareService.running) {
            finish()
            return
        }
        val mpm = getSystemService(MediaProjectionManager::class.java)
        val intent = if (Build.VERSION.SDK_INT >= 34) {
            mpm.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
        } else mpm.createScreenCaptureIntent()
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(intent, REQ_CAPTURE)
        } catch (e: Exception) {
            Log.w(TAG, "Capture request failed", e)
            finish()
        }
    }

    @Deprecated("Deprecated in Java")
    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_CAPTURE && resultCode == RESULT_OK && data != null) {
            Unattended.stoppedByUser = false
            ScreenShareService.start(this, resultCode, data)
        } else {
            Log.w(TAG, "Screen capture was not granted (result $resultCode)")
        }
        finish()
        overridePendingTransition(0, 0)
    }

    companion object {
        private const val TAG = "CaptureStarter"
        private const val REQ_CAPTURE = 1
    }
}
