package com.androidremote.host

import android.content.Context
import com.androidremote.net.Protocol
import java.security.SecureRandom

class HostSettings(context: Context) {
    private val prefs = context.getSharedPreferences("host", Context.MODE_PRIVATE)

    var password: String
        get() = prefs.getString("password", null) ?: generatePassword().also { password = it }
        set(value) = prefs.edit().putString("password", value).apply()

    var port: Int
        get() = prefs.getInt("port", Protocol.DEFAULT_PORT)
        set(value) = prefs.edit().putInt("port", value).apply()

    /** Longest side of the streamed video in pixels, 0 = native resolution. */
    var maxSize: Int
        get() = prefs.getInt("maxSize", 1280)
        set(value) = prefs.edit().putInt("maxSize", value).apply()

    var bitrateMbps: Int
        get() = prefs.getInt("bitrate", 6)
        set(value) = prefs.edit().putInt("bitrate", value).apply()

    var fps: Int
        get() = prefs.getInt("fps", 30)
        set(value) = prefs.edit().putInt("fps", value).apply()

    /** Start sharing automatically (needs the one-time ADB grant, see [Unattended]). */
    var unattended: Boolean
        get() = prefs.getBoolean("unattended", false)
        set(value) = prefs.edit().putBoolean("unattended", value).apply()

    /** The owner accepted the in-app Accessibility notice (Google Play requires it). Remote control is off without it. */
    var accessibilityConsent: Boolean
        get() = prefs.getBoolean("accessibilityConsent", false)
        set(value) = prefs.edit().putBoolean("accessibilityConsent", value).apply()

    var keepAwake: Boolean
        get() = prefs.getBoolean("keepAwake", true)
        set(value) = prefs.edit().putBoolean("keepAwake", value).apply()

    companion object {
        private const val ALPHABET = "abcdefghjkmnpqrstuvwxyz23456789"

        fun generatePassword(length: Int = 10): String {
            val r = SecureRandom()
            return (1..length).map { ALPHABET[r.nextInt(ALPHABET.length)] }.joinToString("")
        }

        val SIZE_OPTIONS = listOf(720, 1080, 1280, 1600, 1920, 0)
        val BITRATE_OPTIONS = listOf(2, 4, 6, 8, 12, 16)
        val FPS_OPTIONS = listOf(15, 30, 60)
    }
}
