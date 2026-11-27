package com.androidremote.net

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayInputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.Socket
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

class AuthException(message: String) : IOException(message)

/** A decrypted message: [type] plus payload bytes. */
class Message(val type: Int, private val data: ByteArray) {
    fun reader(): DataInputStream = DataInputStream(ByteArrayInputStream(data, 1, data.size - 1))
    fun payload(): ByteArray = data.copyOfRange(1, data.size)
    val payloadSize: Int get() = data.size - 1
    fun payloadByte(index: Int): Int = data[1 + index].toInt() and 0xff
    fun copyPayload(from: Int): ByteArray = data.copyOfRange(1 + from, data.size)
}

/** Password material the host prepares once per sharing session. */
class ServerCredentials(val salt: ByteArray, val iterations: Int, val master: ByteArray) {
    companion object {
        fun create(password: String): ServerCredentials {
            val salt = SecureChannel.randomBytes(16)
            val iterations = SecureChannel.PBKDF2_ITERATIONS
            return ServerCredentials(salt, iterations, SecureChannel.deriveMaster(password, salt, iterations))
        }
    }
}

/**
 * Authenticated, encrypted message channel.
 *
 * Handshake: both sides prove knowledge of the shared password (PBKDF2-HMAC-SHA256 with a
 * host-chosen salt) over fresh nonces, then derive one AES-256-GCM key per direction.
 * Every message after the handshake is `int length | AES-GCM(type byte + payload)`, with a
 * per-direction counter as nonce, so messages cannot be read, altered, replayed or reordered.
 */
class SecureChannel private constructor(
    private val socket: Socket,
    private val input: DataInputStream,
    private val output: DataOutputStream,
    sendKey: ByteArray,
    recvKey: ByteArray,
) : Closeable {

    private val sendKeySpec = SecretKeySpec(sendKey, "AES")
    private val recvKeySpec = SecretKeySpec(recvKey, "AES")
    private val sendCipher = Cipher.getInstance("AES/GCM/NoPadding")
    private val recvCipher = Cipher.getInstance("AES/GCM/NoPadding")
    private var sendCounter = 0L
    private var recvCounter = 0L

    fun send(type: Int, payload: ByteArray = EMPTY) = send(type, payload, 0, payload.size)

    @Synchronized
    fun send(type: Int, payload: ByteArray, offset: Int, length: Int) {
        val plain = ByteArray(1 + length)
        plain[0] = type.toByte()
        System.arraycopy(payload, offset, plain, 1, length)
        sendCipher.init(Cipher.ENCRYPT_MODE, sendKeySpec, GCMParameterSpec(128, nonce(sendCounter++)))
        val sealed = sendCipher.doFinal(plain)
        output.writeInt(sealed.size)
        output.write(sealed)
        output.flush()
    }

    /** Blocks until the next message arrives. Not thread-safe: use from one reader thread. */
    fun receive(): Message {
        val len = input.readInt()
        if (len < 17 || len > MAX_MESSAGE) throw IOException("Bad message length $len")
        val sealed = ByteArray(len)
        input.readFully(sealed)
        recvCipher.init(Cipher.DECRYPT_MODE, recvKeySpec, GCMParameterSpec(128, nonce(recvCounter++)))
        val plain = try {
            recvCipher.doFinal(sealed)
        } catch (e: Exception) {
            throw IOException("Message failed authentication", e)
        }
        if (plain.isEmpty()) throw IOException("Empty message")
        return Message(plain[0].toInt() and 0xff, plain)
    }

    var readTimeoutMs: Int
        get() = socket.soTimeout
        set(value) { socket.soTimeout = value }

    override fun close() {
        try { socket.close() } catch (_: IOException) {}
    }

    companion object {
        const val PBKDF2_ITERATIONS = 50_000
        private const val MAX_MESSAGE = 16 * 1024 * 1024
        private val EMPTY = ByteArray(0)
        private val CLIENT_MAGIC = "ARC1".toByteArray()
        private val SERVER_MAGIC = "ARS1".toByteArray()
        private val random = SecureRandom()

        fun randomBytes(n: Int) = ByteArray(n).also { random.nextBytes(it) }

        fun deriveMaster(password: String, salt: ByteArray, iterations: Int): ByteArray {
            val spec = PBEKeySpec(password.toCharArray(), salt, iterations, 256)
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        }

        private fun hmac(key: ByteArray, label: String, a: ByteArray, b: ByteArray): ByteArray {
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(key, "HmacSHA256"))
            mac.update(label.toByteArray())
            mac.update(a)
            mac.update(b)
            return mac.doFinal()
        }

        private fun nonce(counter: Long): ByteArray =
            ByteBuffer.allocate(12).putInt(0).putLong(counter).array()

        private fun streams(socket: Socket) = Pair(
            DataInputStream(BufferedInputStream(socket.getInputStream(), 64 * 1024)),
            DataOutputStream(BufferedOutputStream(socket.getOutputStream(), 64 * 1024)),
        )

        fun serverHandshake(socket: Socket, creds: ServerCredentials): SecureChannel {
            socket.soTimeout = 10_000
            val (input, output) = streams(socket)
            val magic = ByteArray(4).also { input.readFully(it) }
            if (!magic.contentEquals(CLIENT_MAGIC)) throw IOException("Not an Android Remote client")
            val clientNonce = ByteArray(16).also { input.readFully(it) }
            val serverNonce = randomBytes(16)
            output.write(SERVER_MAGIC)
            output.write(creds.salt)
            output.write(serverNonce)
            output.writeInt(creds.iterations)
            output.flush()

            val proof = ByteArray(32).also { input.readFully(it) }
            val expected = hmac(creds.master, "client-proof", clientNonce, serverNonce)
            if (!MessageDigest.isEqual(proof, expected)) {
                Thread.sleep(1500) // slow down online guessing
                output.writeByte(0)
                output.flush()
                throw AuthException("Wrong password from ${socket.inetAddress?.hostAddress}")
            }
            output.writeByte(1)
            output.write(hmac(creds.master, "server-proof", clientNonce, serverNonce))
            output.flush()
            socket.soTimeout = 0
            return SecureChannel(
                socket, input, output,
                sendKey = hmac(creds.master, "key-s2c", clientNonce, serverNonce),
                recvKey = hmac(creds.master, "key-c2s", clientNonce, serverNonce),
            )
        }

        fun clientHandshake(socket: Socket, password: String): SecureChannel {
            socket.soTimeout = 15_000
            val (input, output) = streams(socket)
            val clientNonce = randomBytes(16)
            output.write(CLIENT_MAGIC)
            output.write(clientNonce)
            output.flush()

            val magic = ByteArray(4).also { input.readFully(it) }
            if (!magic.contentEquals(SERVER_MAGIC)) throw IOException("Not an Android Remote host")
            val salt = ByteArray(16).also { input.readFully(it) }
            val serverNonce = ByteArray(16).also { input.readFully(it) }
            val iterations = input.readInt()
            if (iterations < 10_000 || iterations > 2_000_000) throw IOException("Unexpected key parameters")
            val master = deriveMaster(password, salt, iterations)
            output.write(hmac(master, "client-proof", clientNonce, serverNonce))
            output.flush()

            if (input.readUnsignedByte() != 1) throw AuthException("Wrong password")
            val serverProof = ByteArray(32).also { input.readFully(it) }
            if (!MessageDigest.isEqual(serverProof, hmac(master, "server-proof", clientNonce, serverNonce))) {
                throw AuthException("Host failed to prove it knows the password")
            }
            socket.soTimeout = 0
            return SecureChannel(
                socket, input, output,
                sendKey = hmac(master, "key-c2s", clientNonce, serverNonce),
                recvKey = hmac(master, "key-s2c", clientNonce, serverNonce),
            )
        }
    }
}
