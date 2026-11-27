package com.androidremote.net

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.DataInputStream
import java.io.ByteArrayInputStream
import java.io.IOException
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit

class SecureChannelTest {

    private val creds = ServerCredentials.create("correct horse")

    private fun pair(clientPassword: String): Pair<Future<SecureChannel>, () -> SecureChannel> {
        val ss = ServerSocket(0)
        val pool = Executors.newSingleThreadExecutor()
        val server = pool.submit<SecureChannel> {
            ss.use { SecureChannel.serverHandshake(it.accept(), creds) }
        }
        return server to { SecureChannel.clientHandshake(Socket("127.0.0.1", ss.localPort), clientPassword) }
    }

    @Test
    fun handshakeAndMessagesBothWays() {
        val (serverF, connect) = pair("correct horse")
        val client = connect()
        val server = serverF.get(10, TimeUnit.SECONDS)

        val big = ByteArray(300_000) { (it * 31).toByte() }
        server.send(Protocol.MSG_VIDEO_FRAME, big)
        server.send(Protocol.MSG_PONG)
        client.send(Protocol.MSG_TEXT, "héllo".toByteArray())

        val m1 = client.receive()
        assertEquals(Protocol.MSG_VIDEO_FRAME, m1.type)
        assertArrayEquals(big, m1.payload())
        assertEquals(Protocol.MSG_PONG, client.receive().type)
        val m3 = server.receive()
        assertEquals(Protocol.MSG_TEXT, m3.type)
        assertEquals("héllo", String(m3.payload()))
        client.close(); server.close()
    }

    @Test
    fun wrongPasswordIsRejectedOnBothSides() {
        val (serverF, connect) = pair("wrong horse")
        try {
            connect()
            fail("client should fail")
        } catch (e: AuthException) {
            assertEquals("Wrong password", e.message)
        }
        try {
            serverF.get(10, TimeUnit.SECONDS)
            fail("server should fail")
        } catch (e: java.util.concurrent.ExecutionException) {
            assertTrue(e.cause is AuthException)
        }
    }

    @Test
    fun tamperedMessageIsRejected() {
        // Relay that flips one byte of the first encrypted message from server to client.
        val ss = ServerSocket(0)
        val relay = ServerSocket(0)
        val pool = Executors.newCachedThreadPool()
        val serverF = pool.submit<SecureChannel> { ss.use { SecureChannel.serverHandshake(it.accept(), creds) } }
        pool.submit {
            val a = relay.accept()
            val b = Socket("127.0.0.1", ss.localPort)
            pool.submit { a.getInputStream().copyTo(b.getOutputStream()) }
            val inp = b.getInputStream()
            val out = a.getOutputStream()
            // Server hello: magic(4)+salt(16)+nonce(16)+iterations(4), then status(1)+proof(32)
            for (n in intArrayOf(4 + 16 + 16 + 4, 1 + 32)) {
                val header = ByteArray(n)
                DataInputStream(inp).readFully(header)
                out.write(header)
            }
            val len = DataInputStream(inp).readInt()
            val body = ByteArray(len)
            DataInputStream(inp).readFully(body)
            body[5] = (body[5].toInt() xor 1).toByte()
            out.write(byteArrayOf((len ushr 24).toByte(), (len ushr 16).toByte(), (len ushr 8).toByte(), len.toByte()))
            out.write(body)
            out.flush()
            inp.copyTo(out)
        }
        val client = SecureChannel.clientHandshake(Socket("127.0.0.1", relay.localPort), "correct horse")
        val server = serverF.get(10, TimeUnit.SECONDS)
        server.send(Protocol.MSG_STATUS, "secret".toByteArray())
        try {
            client.receive()
            fail("tampered message accepted")
        } catch (e: IOException) {
            assertTrue(e.message!!.contains("authentication"))
        }
        client.close(); server.close()
    }

    @Test
    fun gestureRoundTrip() {
        val strokes = listOf(
            Stroke(0, listOf(TouchPoint(0.1f, 0.2f, 0), TouchPoint(0.5f, 0.6f, 120))),
            Stroke(30, listOf(TouchPoint(0.9f, 0.9f, 0))),
        )
        val decoded = Gesture.decode(DataInputStream(ByteArrayInputStream(Gesture.encode(strokes))))
        assertEquals(strokes, decoded)
        assertEquals(120, decoded[0].durationMs)
    }

    @Test
    fun longStrokesAreDecimated() {
        val pts = (0 until 2000).map { TouchPoint(it / 2000f, 0.5f, it) }
        val decoded = Gesture.decode(DataInputStream(ByteArrayInputStream(Gesture.encode(listOf(Stroke(0, pts))))))
        assertEquals(Gesture.MAX_POINTS_PER_STROKE, decoded[0].points.size)
        assertEquals(pts.first(), decoded[0].points.first())
        assertEquals(pts.last(), decoded[0].points.last())
    }
}
