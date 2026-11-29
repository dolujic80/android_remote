package com.androidremote.host

/** Helpers for putting this app on another phone through its ADB shell. */
object AdbInstall {
    /** versionCode of [pkg] on the target, or null if it isn't installed. */
    fun installedVersion(pkg: String = AdbGrants.PACKAGE, shell: (String) -> String): Long? =
        Regex("versionCode=(\\d+)").find(shell("dumpsys package $pkg"))?.groupValues?.get(1)?.toLongOrNull()

    /** True when `cmd package install` reported success. */
    fun succeeded(output: String) = output.lineSequence().any { it.trim() == "Success" }

    /** A plain-language reason for the most common refusals. */
    fun explain(output: String): String = when {
        "USER_RESTRICTED" in output || "INSTALL_FAILED_USER_RESTRICTED" in output ->
            "The other phone blocks installs over USB. On Xiaomi/Oppo/Vivo turn on “Install via USB” in " +
            "Developer options; on Samsung turn off Auto Blocker."
        "OLDER_SDK" in output -> "The other phone's Android is too old (Android Remote needs Android 8.0 or newer)."
        "VERSION_DOWNGRADE" in output -> "The other phone already has a newer version of Android Remote."
        "UPDATE_INCOMPATIBLE" in output || "SIGNATURES_DO_NOT_MATCH" in output ->
            "The other phone has a copy signed with a different key. Uninstall it there first."
        "INSUFFICIENT_STORAGE" in output -> "The other phone is out of storage space."
        else -> output.ifBlank { "No answer from the installer." }
    }
}
