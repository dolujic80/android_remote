package com.androidremote.usbadb

import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.PrivateKey
import java.security.Signature
import java.security.interfaces.RSAPublicKey
import java.util.Base64

/** The two ADB-specific crypto formats: the signed auth token and the public key blob. */
object AdbAuth {
    const val MODULUS_BYTES = 256

    // DER DigestInfo header for SHA-1: adbd treats the 20-byte token as an already-computed digest.
    private val SHA1_DIGEST_INFO = byteArrayOf(
        0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e, 0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14,
    )

    fun sign(privateKey: PrivateKey, token: ByteArray): ByteArray =
        Signature.getInstance("NONEwithRSA").run {
            initSign(privateKey)
            update(SHA1_DIGEST_INFO)
            update(token)
            sign()
        }

    /**
     * Android's RSAPublicKey struct (modulus_size_words, n0inv, modulus LE, rr LE, exponent),
     * base64 encoded and followed by " name\0", as sent in an AUTH(RSAPUBLICKEY) message.
     */
    fun encodePublicKey(key: RSAPublicKey, name: String): ByteArray {
        val n = key.modulus
        require(n.bitLength() == MODULUS_BYTES * 8) { "ADB needs a 2048-bit RSA key" }
        val r32 = BigInteger.ONE.shiftLeft(32)
        val n0inv = r32.subtract(n.mod(r32).modInverse(r32)) // -1 / n[0] mod 2^32
        val rr = BigInteger.ONE.shiftLeft(MODULUS_BYTES * 8 * 2).mod(n) // R^2 mod n
        val struct = ByteBuffer.allocate(4 + 4 + MODULUS_BYTES + MODULUS_BYTES + 4).order(ByteOrder.LITTLE_ENDIAN)
        struct.putInt(MODULUS_BYTES / 4)
        struct.putInt(n0inv.toInt())
        struct.put(littleEndian(n))
        struct.put(littleEndian(rr))
        struct.putInt(key.publicExponent.toInt())
        return Base64.getEncoder().encode(struct.array()) + " $name\u0000".toByteArray()
    }

    private fun littleEndian(v: BigInteger): ByteArray {
        val be = v.toByteArray() // may carry a leading sign byte
        val out = ByteArray(MODULUS_BYTES)
        for (i in 0 until MODULUS_BYTES) {
            val src = be.size - 1 - i
            if (src >= 0) out[i] = be[src]
        }
        return out
    }
}
