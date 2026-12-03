package com.androidremote

import android.content.Context
import android.content.pm.PackageManager

/** The installed app's own versionName and versionCode, read from the system so they can't drift from the build. */
object AppVersion {
    fun format(name: String?, code: Long): String = "Version ${name?.ifBlank { null } ?: "?"} (build $code)"

    fun label(context: Context): String = try {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        @Suppress("DEPRECATION")
        val code = if (android.os.Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
        format(info.versionName, code)
    } catch (e: PackageManager.NameNotFoundException) {
        format(null, 0)
    }
}
