package com.androidremote.host

/**
 * The permissions unattended mode needs, granted through any ADB shell (this phone's own Wireless
 * debugging, or another phone's adbd over a USB cable). Everything runs as the ADB shell user.
 */
object AdbGrants {
    private const val SERVICE_CLASS = "com.androidremote.host.RemoteInputService"
    private const val MAIN_ACTIVITY = "com.androidremote.MainActivity"

    /**
     * @param launchApp start the app on the target afterwards, which also switches its
     * "share automatically" setting on (it only does that if the capture grant really took).
     */
    fun apply(pkg: String, launchApp: Boolean, shell: (String) -> String): String {
        val log = StringBuilder()
        fun run(command: String) {
            val out = try {
                shell(command).trim()
            } catch (e: Exception) {
                throw java.io.IOException("“$command” failed: ${e.message ?: e.javaClass.simpleName}", e)
            }
            if (out.isNotEmpty()) log.appendLine(out)
        }

        run("appops set $pkg PROJECT_MEDIA allow")

        // Android stores the short form (pkg/.host.X), but accept either spelling.
        val full = "$pkg/$SERVICE_CLASS"
        // The short form only exists when the class lives under the app id; otherwise it is the full form.
        val short = if (SERVICE_CLASS.startsWith("$pkg.")) "$pkg/${SERVICE_CLASS.removePrefix(pkg)}" else full
        val current = shell("settings get secure enabled_accessibility_services").trim()
            .takeIf { it != "null" }?.split(':')?.filter { it.isNotBlank() }.orEmpty()
        if (current.none { it == full || it == short }) {
            run("settings put secure enabled_accessibility_services '${(current + short).joinToString(":")}'")
        }
        run("settings put secure accessibility_enabled 1")
        run("dumpsys deviceidle whitelist +$pkg")

        if (launchApp) {
            run("am start -n $pkg/$MAIN_ACTIVITY --ez ${Unattended.EXTRA_ENABLE} true")
        }
        return log.toString().trim()
    }

    /** True if the capture grant is active on the target. */
    fun isCaptureGranted(pkg: String, shell: (String) -> String): Boolean =
        shell("appops get $pkg PROJECT_MEDIA").contains("allow", ignoreCase = true)
}
