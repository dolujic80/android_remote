package com.androidremote.host

import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.provider.Settings
import io.github.muntashirakon.adb.AbsAdbConnectionManager
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.io.File
import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.cert.Certificate
import java.security.cert.CertificateFactory
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Date

/**
 * ADB client that talks to this phone's own adbd over Wireless debugging (Android 11+).
 * Used once, to give the app the permissions that otherwise need a PC.
 */
class LocalAdb(context: Context) : AbsAdbConnectionManager() {
    private val key: PrivateKey
    private val cert: Certificate

    init {
        setApi(Build.VERSION.SDK_INT)
        val keyFile = File(context.filesDir, "adb_key.pk8")
        val certFile = File(context.filesDir, "adb_cert.der")
        var k: PrivateKey? = null
        var c: Certificate? = null
        if (keyFile.exists() && certFile.exists()) {
            try {
                k = KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(keyFile.readBytes()))
                c = certFile.inputStream().use { CertificateFactory.getInstance("X.509").generateCertificate(it) }
            } catch (_: Exception) {
                k = null
            }
        }
        if (k == null || c == null) {
            val kpg = KeyPairGenerator.getInstance("RSA")
            kpg.initialize(2048)
            val pair = kpg.generateKeyPair()
            val name = X500Name("CN=Android Remote")
            val now = Date()
            val until = Date(now.time + 20L * 365 * 24 * 3600 * 1000)
            val holder = JcaX509v3CertificateBuilder(name, BigInteger.valueOf(now.time), now, until, name, pair.public)
                .build(JcaContentSignerBuilder("SHA256withRSA").build(pair.private))
            k = pair.private
            c = JcaX509CertificateConverter().getCertificate(holder)
            keyFile.writeBytes(k.encoded)
            certFile.writeBytes(c.encoded)
        }
        key = k
        cert = c!!
    }

    override fun getPrivateKey(): PrivateKey = key
    override fun getCertificate(): Certificate = cert
    override fun getDeviceName(): String = "AndroidRemote"

    /** Runs a shell command as the ADB shell user and returns its output. */
    fun shell(command: String): String =
        openStream("shell:$command").use { it.openInputStream().readBytes().toString(Charsets.UTF_8).trim() }

    /**
     * Grants everything unattended mode needs: screen capture without the prompt, the accessibility
     * service (sidestepping Android 13's "restricted setting" block), and no battery restrictions.
     */
    fun grantUnattendedPermissions(context: Context): String {
        val pkg = context.packageName
        val log = StringBuilder()
        log.appendLine(shell("appops set $pkg PROJECT_MEDIA allow"))

        if (!RemoteInputService.isEnabled(context)) {
            val me = ComponentName(context, RemoteInputService::class.java).flattenToString()
            val current = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
                ?.split(':')?.filter { it.isNotBlank() }.orEmpty()
            val updated = (current + me).distinct().joinToString(":")
            log.appendLine(shell("settings put secure enabled_accessibility_services '$updated'"))
            log.appendLine(shell("settings put secure accessibility_enabled 1"))
        }
        log.appendLine(shell("dumpsys deviceidle whitelist +$pkg"))
        return log.toString().trim()
    }
}
