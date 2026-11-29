package com.androidremote.usbadb

import java.math.BigInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.SecureRandom
import java.security.Signature
import java.security.interfaces.RSAPublicKey
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

private class QueueTransport(
    private val incoming: LinkedBlockingQueue<ByteArray>,
    private val outgoing: LinkedBlockingQueue<ByteArray>,
) : AdbTransport {
    private var pending = ByteArray(0)

    override fun write(data: ByteArray, length: Int) {
        outgoing.put(data.copyOf(length))
    }

    override fun readFully(buffer: ByteArray, length: Int, timeoutMs: Int) {
        val end = System.currentTimeMillis() + timeoutMs
        while (pending.size < length) {
            val left = end - System.currentTimeMillis()
            val chunk = (if (left > 0) incoming.poll(left, TimeUnit.MILLISECONDS) else null)
                ?: throw SocketTimeoutException("test transport timeout")
            pending += chunk
        }
        System.arraycopy(pending, 0, buffer, 0, length)
        pending = pending.copyOfRange(length, pending.size)
    }

    override fun close() {}
}

/** A stand-in adbd: authenticates, then answers `shell:` services with canned output. */
private class FakeDevice(
    private val transport: AdbTransport,
    private val trustedKey: RSAPublicKey?,
    private val acceptNewKey: Boolean,
    private val shellOutput: Map<String, List<ByteArray>>,
) : Thread() {
    var receivedKey: ByteArray? = null
    val problems = mutableListOf<String>()
    val acks = AtomicInteger()
    val failed = AtomicBoolean()

    private class M(val cmd: Int, val a0: Int, val a1: Int, val payload: ByteArray)

    private fun read(timeoutMs: Int = 5000): M {
        val h = ByteArray(24)
        transport.readFully(h, 24, timeoutMs)
        val b = ByteBuffer.wrap(h).order(ByteOrder.LITTLE_ENDIAN)
        val cmd = b.getInt(); val a0 = b.getInt(); val a1 = b.getInt(); val len = b.getInt(); val sum = b.getInt(); val magic = b.getInt()
        if (cmd != magic.inv()) problems += "bad magic"
        val p = ByteArray(len)
        if (len > 0) transport.readFully(p, len, timeoutMs)
        if (sum != p.sumOf { it.toInt() and 0xff }) problems += "bad checksum on ${Integer.toHexString(cmd)}"
        return M(cmd, a0, a1, p)
    }

    private fun send(cmd: Int, a0: Int, a1: Int, payload: ByteArray = ByteArray(0)) {
        val h = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(cmd).putInt(a0).putInt(a1).putInt(payload.size)
            .putInt(payload.sumOf { it.toInt() and 0xff }).putInt(cmd.inv()).array()
        transport.write(h, 24)
        if (payload.isNotEmpty()) transport.write(payload, payload.size)
    }

    private fun verify(key: RSAPublicKey, token: ByteArray, sig: ByteArray): Boolean {
        // adbd checks an RSA/SHA-1 PKCS#1 signature where the 20-byte token is used as the digest.
        val prefix = byteArrayOf(0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e, 0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14)
        return Signature.getInstance("NONEwithRSA").run {
            initVerify(key); update(prefix + token); verify(sig)
        }
    }

    override fun run() {
        try {
            val cnxn = read()
            assertEquals(AdbClient.A_CNXN, cnxn.cmd)
            var token = ByteArray(20).also { SecureRandom().nextBytes(it) }
            send(AdbClient.A_AUTH, AdbClient.AUTH_TOKEN, 0, token)
            while (true) {
                val m = read()
                if (m.cmd != AdbClient.A_AUTH) { problems += "unexpected ${Integer.toHexString(m.cmd)}"; return }
                if (m.a0 == AdbClient.AUTH_SIGNATURE) {
                    if (trustedKey != null && verify(trustedKey, token, m.payload)) break
                    token = ByteArray(20).also { SecureRandom().nextBytes(it) }
                    send(AdbClient.A_AUTH, AdbClient.AUTH_TOKEN, 0, token)
                } else if (m.a0 == AdbClient.AUTH_RSAPUBLICKEY) {
                    val text = String(m.payload)
                    if (!text.endsWith("\u0000")) problems += "public key not NUL-terminated"
                    val b64 = text.substringBefore(' ')
                    receivedKey = java.util.Base64.getDecoder().decode(b64)
                    if (acceptNewKey) break
                    token = ByteArray(20).also { SecureRandom().nextBytes(it) }
                    send(AdbClient.A_AUTH, AdbClient.AUTH_TOKEN, 0, token)
                }
            }
            send(AdbClient.A_CNXN, 0x01000001, 4096, "device::\u0000".toByteArray())
            serve()
        } catch (e: Exception) {
            failed.set(true)
        }
    }

    private fun serve() {
        while (true) {
            val m = try { read(1500) } catch (e: SocketTimeoutException) { return }
            if (m.cmd == AdbClient.A_OPEN) {
                val service = String(m.payload).trimEnd('\u0000').removePrefix("shell:")
                val remote = 77
                send(AdbClient.A_OKAY, remote, m.a0)
                for (chunk in shellOutput[service] ?: listOf("unknown service".toByteArray())) {
                    send(AdbClient.A_WRTE, remote, m.a0, chunk)
                    val ack = read()
                    if (ack.cmd == AdbClient.A_OKAY) acks.incrementAndGet() else problems += "chunk not acked"
                }
                send(AdbClient.A_CLSE, remote, m.a0)
                read() // client's CLSE
            }
        }
    }
}

class AdbClientTest {
    private val clientKeys: KeyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()

    private fun setup(trusted: Boolean, accept: Boolean, outputs: Map<String, List<ByteArray>> = emptyMap()): Pair<AdbClient, FakeDevice> {
        val toDevice = LinkedBlockingQueue<ByteArray>()
        val toHost = LinkedBlockingQueue<ByteArray>()
        val device = FakeDevice(
            QueueTransport(toDevice, toHost),
            if (trusted) clientKeys.public as RSAPublicKey else null,
            accept, outputs,
        )
        device.isDaemon = true
        device.start()
        val client = AdbClient(QueueTransport(toHost, toDevice), clientKeys.private, clientKeys.public as RSAPublicKey)
        return client to device
    }

    @Test
    fun knownKeyConnectsWithoutPrompt() {
        val (client, device) = setup(trusted = true, accept = false, outputs = mapOf("echo hi" to listOf("hi\n".toByteArray())))
        var prompted = false
        client.connect(5000) { prompted = true }
        assertTrue(!prompted)
        assertNull(device.receivedKey)
        assertEquals("hi", client.shell("echo hi"))
        assertTrue(device.problems.toString(), device.problems.isEmpty())
    }

    @Test
    fun unknownKeyIsOfferedAndUserIsToldToAllow() {
        val (client, device) = setup(trusted = false, accept = true)
        var prompted = false
        client.connect(5000) { prompted = true }
        assertTrue(prompted)
        assertKeyStruct(device.receivedKey!!, clientKeys.public as RSAPublicKey)
        assertTrue(device.problems.toString(), device.problems.isEmpty())
    }

    @Test
    fun refusedKeyFailsWithAuthException() {
        val (client, _) = setup(trusted = false, accept = false)
        try {
            client.connect(5000)
            fail("should have been refused")
        } catch (e: AdbAuthException) {
            assertTrue(e.message!!.contains("refused"))
        }
    }

    @Test
    fun noAnswerTimesOut() {
        val (client, _) = setup(trusted = false, accept = true)
        // Nobody on the other end of this one.
        val dead = AdbClient(QueueTransport(LinkedBlockingQueue(), LinkedBlockingQueue()),
            clientKeys.private, clientKeys.public as RSAPublicKey)
        try {
            dead.connect(300)
            fail("should time out")
        } catch (_: SocketTimeoutException) {
        }
        client.close()
    }

    @Test
    fun multiPartOutputIsAssembledAndEveryChunkAcknowledged() {
        val parts = listOf("one ", "two ", "three\n").map { it.toByteArray() }
        val (client, device) = setup(trusted = true, accept = false, outputs = mapOf("cmd" to parts))
        client.connect(5000)
        assertEquals("one two three", client.shell("cmd"))
        assertEquals(3, device.acks.get())
        assertTrue(device.problems.toString(), device.problems.isEmpty())
    }

    @Test
    fun severalCommandsOnOneConnection() {
        val (client, device) = setup(
            trusted = true, accept = false,
            outputs = mapOf("a" to listOf("A".toByteArray()), "b" to listOf("B".toByteArray())),
        )
        client.connect(5000)
        assertEquals("A", client.shell("a"))
        assertEquals("B", client.shell("b"))
        assertEquals("A", client.shell("a"))
        assertTrue(device.problems.toString(), device.problems.isEmpty())
    }

    /** Checks the blob against the documented layout of Android's RSAPublicKey struct. */
    private fun assertKeyStruct(blob: ByteArray, key: RSAPublicKey) {
        assertEquals(4 + 4 + 256 + 256 + 4, blob.size)
        val b = ByteBuffer.wrap(blob).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(64, b.getInt())
        val n0inv = b.getInt().toLong() and 0xffffffffL
        fun le(bytes: Int): BigInteger = ByteArray(bytes).also { b.get(it) }.reversedArray().let { BigInteger(1, it) }
        val n = le(256)
        val rr = le(256)
        assertEquals(65537, b.getInt())
        assertEquals(key.modulus, n)
        // n0inv * n[0] == -1 (mod 2^32)
        val two32 = BigInteger.ONE.shiftLeft(32)
        assertEquals(two32.subtract(BigInteger.ONE), BigInteger.valueOf(n0inv).multiply(n.mod(two32)).mod(two32))
        assertEquals(BigInteger.ONE.shiftLeft(4096).mod(n), rr)
    }
}
