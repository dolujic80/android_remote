package com.androidremote.host

import android.content.Context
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
import java.security.interfaces.RSAPublicKey
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Date

/**
 * The RSA identity this app shows to other phones' adbd. It is created once and kept in private
 * storage, so a phone that tapped "Always allow" keeps trusting this one.
 */
class AdbKeys(val privateKey: PrivateKey, val certificate: Certificate) {
    val publicKey: RSAPublicKey get() = certificate.publicKey as RSAPublicKey

    companion object {
        fun load(context: Context): AdbKeys {
            val keyFile = File(context.filesDir, "adb_key.pk8")
            val certFile = File(context.filesDir, "adb_cert.der")
            if (keyFile.exists() && certFile.exists()) {
                try {
                    val key = KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(keyFile.readBytes()))
                    val cert = certFile.inputStream().use { CertificateFactory.getInstance("X.509").generateCertificate(it) }
                    return AdbKeys(key, cert)
                } catch (_: Exception) {
                    // Unreadable: fall through and make a new one.
                }
            }
            val keys = generate()
            keyFile.writeBytes(keys.privateKey.encoded)
            certFile.writeBytes(keys.certificate.encoded)
            return keys
        }

        fun generate(): AdbKeys {
            val kpg = KeyPairGenerator.getInstance("RSA")
            kpg.initialize(2048)
            val pair = kpg.generateKeyPair()
            val name = X500Name("CN=Android Remote")
            val now = Date()
            val until = Date(now.time + 20L * 365 * 24 * 3600 * 1000)
            val holder = JcaX509v3CertificateBuilder(name, BigInteger.valueOf(now.time), now, until, name, pair.public)
                .build(JcaContentSignerBuilder("SHA256withRSA").build(pair.private))
            return AdbKeys(pair.private, JcaX509CertificateConverter().getCertificate(holder))
        }
    }
}
