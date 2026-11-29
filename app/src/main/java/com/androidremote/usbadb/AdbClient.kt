package com.androidremote.usbadb

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.PrivateKey
import java.security.interfaces.RSAPublicKey

class AdbAuthException(message: String) : IOException(message)

/**
 * Minimal ADB host speaking the wire protocol over any [AdbTransport]: connect and authenticate
 * (RSA key, with the "Allow USB debugging?" prompt on first use), then run shell commands.
 * Not thread-safe: use from one thread.
 */
class AdbClient(
    private val transport: AdbTransport,
    private val privateKey: PrivateKey,
    private val publicKey: RSAPublicKey,
    private val keyName: String = "AndroidRemote",
) : Closeable {

    private class Msg(val command: Int, val arg0: Int, val arg1: Int, val payload: ByteArray)

    private var nextLocalId = 1
    // Largest message the device accepts from us (it states this in its CNXN reply).
    private var deviceMaxData = 4096

    /**
     * @param onWaitingForUser called when the other phone is showing its "Allow USB debugging?"
     * dialog and the user has to tap Allow.
     */
    fun connect(timeoutMs: Long = 90_000, onWaitingForUser: () -> Unit = {}) {
        send(A_CNXN, VERSION, MAX_DATA, HOST_BANNER)
        val deadline = System.currentTimeMillis() + timeoutMs
        var signed = false
        var keySent = false
        while (true) {
            val m = read(deadline)
            when (m.command) {
                A_CNXN -> {
                    deviceMaxData = m.arg1.coerceIn(256, MAX_CHUNK)
                    return
                }
                A_AUTH -> if (m.arg0 == AUTH_TOKEN) {
                    when {
                        !signed -> {
                            signed = true
                            send(A_AUTH, AUTH_SIGNATURE, 0, AdbAuth.sign(privateKey, m.payload))
                        }
                        !keySent -> {
                            keySent = true
                            send(A_AUTH, AUTH_RSAPUBLICKEY, 0, AdbAuth.encodePublicKey(publicKey, keyName))
                            onWaitingForUser()
                        }
                        else -> throw AdbAuthException("The other phone refused this connection.")
                    }
                }
            }
        }
    }

    /** Runs `shell:<command>` on the device and returns its combined stdout/stderr. */
    fun shell(command: String, timeoutMs: Long = 30_000): String {
        val local = nextLocalId++
        send(A_OPEN, local, 0, "shell:$command\u0000".toByteArray())
        val out = ByteArrayOutputStream()
        val deadline = System.currentTimeMillis() + timeoutMs
        while (true) {
            val m = read(deadline)
            if (m.arg1 != local) continue // some other stream, or a stray ack
            when (m.command) {
                A_WRTE -> {
                    out.write(m.payload)
                    send(A_OKAY, local, m.arg0)
                }
                A_CLSE -> {
                    try { send(A_CLSE, local, m.arg0) } catch (_: IOException) {}
                    return out.toString(Charsets.UTF_8.name()).trim()
                }
            }
        }
    }

    /**
     * Runs `exec:<command>` (raw streams, no terminal) with [input] piped to its stdin, and returns
     * what it prints. Used for `cmd package install -S <size>`, which stops reading after <size> bytes.
     * Every chunk is acknowledged by the device before the next one is sent.
     * [timeoutMs] is the longest we wait for any single message from the device.
     */
    fun execWithInput(
        command: String,
        input: InputStream,
        timeoutMs: Long = 60_000,
        onProgress: (bytesSent: Long) -> Unit = {},
    ): String {
        val local = nextLocalId++
        send(A_OPEN, local, 0, "exec:$command\u0000".toByteArray())
        val out = ByteArrayOutputStream()
        var remote = -1
        var closed = false

        /** Handles one message for our stream; returns true if it was an OKAY (an acknowledgement). */
        fun step(): Boolean {
            val m = read(System.currentTimeMillis() + timeoutMs)
            if (m.arg1 != local) return false
            when (m.command) {
                A_OKAY -> {
                    if (remote < 0) remote = m.arg0
                    return true
                }
                A_WRTE -> {
                    out.write(m.payload)
                    send(A_OKAY, local, m.arg0)
                }
                A_CLSE -> {
                    closed = true
                    try { send(A_CLSE, local, m.arg0) } catch (_: IOException) {}
                }
            }
            return false
        }

        while (remote < 0 && !closed) step()
        val buffer = ByteArray(deviceMaxData)
        var sent = 0L
        while (!closed) {
            val n = input.read(buffer)
            if (n < 0) break
            send(A_WRTE, local, remote, buffer.copyOf(n))
            while (!closed && !step()) { /* wait for the device to acknowledge this chunk */ }
            sent += n
            onProgress(sent)
        }
        while (!closed) step()
        return out.toString(Charsets.UTF_8.name()).trim()
    }

    private fun send(command: Int, arg0: Int, arg1: Int, payload: ByteArray = ByteArray(0)) {
        var sum = 0
        for (b in payload) sum += b.toInt() and 0xff
        val header = ByteBuffer.allocate(HEADER_SIZE).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(command).putInt(arg0).putInt(arg1).putInt(payload.size).putInt(sum).putInt(command.inv())
            .array()
        transport.write(header, HEADER_SIZE)
        if (payload.isNotEmpty()) transport.write(payload, payload.size)
    }

    private fun read(deadlineMs: Long): Msg {
        val header = ByteArray(HEADER_SIZE)
        transport.readFully(header, HEADER_SIZE, remaining(deadlineMs))
        val bb = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
        val command = bb.getInt()
        val arg0 = bb.getInt()
        val arg1 = bb.getInt()
        val length = bb.getInt()
        bb.getInt() // checksum: not verified, adbd only requires it from very old peers
        val magic = bb.getInt()
        if (command != magic.inv()) throw IOException("Corrupt message from the other phone")
        if (length < 0 || length > MAX_ACCEPTED) throw IOException("Unexpected message size $length")
        val payload = ByteArray(length)
        if (length > 0) transport.readFully(payload, length, remaining(deadlineMs))
        return Msg(command, arg0, arg1, payload)
    }

    private fun remaining(deadlineMs: Long): Int {
        val left = deadlineMs - System.currentTimeMillis()
        if (left <= 0) throw SocketTimeoutException("Timed out waiting for the other phone")
        return left.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    }

    override fun close() = transport.close()

    companion object {
        const val A_CNXN = 0x4e584e43
        const val A_AUTH = 0x48545541
        const val A_OPEN = 0x4e45504f
        const val A_OKAY = 0x59414b4f
        const val A_CLSE = 0x45534c43
        const val A_WRTE = 0x45545257
        const val AUTH_TOKEN = 1
        const val AUTH_SIGNATURE = 2
        const val AUTH_RSAPUBLICKEY = 3
        const val HEADER_SIZE = 24
        private const val VERSION = 0x01000001
        // Ask the device to keep messages small; every phone's adbd accepts at least this.
        private const val MAX_DATA = 4096
        private const val MAX_ACCEPTED = 1 shl 20
        // USB bulk transfers are only reliable up to 16 KiB on older Android versions.
        private const val MAX_CHUNK = 16 * 1024
        private val HOST_BANNER = "host::\u0000".toByteArray()
    }
}
