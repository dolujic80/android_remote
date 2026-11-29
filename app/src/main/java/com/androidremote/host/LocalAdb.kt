package com.androidremote.host

import android.content.Context
import android.os.Build
import io.github.muntashirakon.adb.AbsAdbConnectionManager
import java.security.PrivateKey
import java.security.cert.Certificate

/**
 * ADB client that talks to this phone's own adbd over Wireless debugging (Android 11+).
 * Used once, to give the app the permissions that otherwise need a PC.
 */
class LocalAdb(context: Context) : AbsAdbConnectionManager() {
    private val keys = AdbKeys.load(context)

    init {
        setApi(Build.VERSION.SDK_INT)
    }

    override fun getPrivateKey(): PrivateKey = keys.privateKey
    override fun getCertificate(): Certificate = keys.certificate
    override fun getDeviceName(): String = "AndroidRemote"

    /** Runs a shell command as the ADB shell user and returns its output. */
    fun shell(command: String): String =
        openStream("shell:$command").use { stream ->
            ShellOutput.readAll(stream.openInputStream()) { stream.isClosed }
        }

    /** Runs a command through the raw `exec:` service (no terminal) and returns its stdout bytes. */
    fun execBytes(command: String): ByteArray =
        openStream("exec:$command").use { stream ->
            ShellOutput.readAllBytes(stream.openInputStream()) { stream.isClosed }
        }

    /** Grants everything unattended mode needs (see [AdbGrants]). */
    fun grantUnattendedPermissions(context: Context): String =
        AdbGrants.apply(context.packageName, launchApp = false, shell = ::shell)
}
