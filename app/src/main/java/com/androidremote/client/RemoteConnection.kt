package com.androidremote.client

import com.androidremote.net.Gesture
import com.androidremote.net.Protocol
import com.androidremote.net.SecureChannel
import com.androidremote.net.Stroke
import com.androidremote.net.Unlock
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Controller-side connection. Listener methods run on a background thread. */
class RemoteConnection(
    private val host: String,
    private val port: Int,
    private val password: String,
    private val listener: Listener,
) {
    interface Listener {
        fun onConnected(deviceName: String, controlEnabled: Boolean)
        fun onVideoConfig(width: Int, height: Int, csd: ByteArray)
        fun onVideoFrame(data: ByteArray, ptsUs: Long, keyFrame: Boolean)
        fun onStatus(message: String)
        fun onDisconnected(error: String?)
    }

    @Volatile private var channel: SecureChannel? = null
    @Volatile private var closed = false
    private val sender = Executors.newSingleThreadScheduledExecutor()

    fun connect() {
        Thread({ run() }, "RemoteConnection").start()
    }

    private fun run() {
        var error: String? = null
        try {
            val socket = Socket()
            socket.tcpNoDelay = true
            socket.keepAlive = true
            socket.connect(InetSocketAddress(host, port), 8000)
            val ch = SecureChannel.clientHandshake(socket, password)
            channel = ch
            if (closed) { ch.close(); return }
            ch.readTimeoutMs = 20_000
            sender.scheduleWithFixedDelay({ send(Protocol.MSG_PING) }, 3, 3, TimeUnit.SECONDS)
            while (!closed) {
                val msg = ch.receive()
                when (msg.type) {
                    Protocol.MSG_HELLO -> {
                        val r = msg.reader()
                        listener.onConnected(r.readUTF(), r.readBoolean())
                    }
                    Protocol.MSG_VIDEO_CONFIG -> {
                        val r = msg.reader()
                        val w = r.readInt()
                        val h = r.readInt()
                        val csd = ByteArray(r.readInt()).also { r.readFully(it) }
                        listener.onVideoConfig(w, h, csd)
                    }
                    Protocol.MSG_VIDEO_FRAME -> {
                        val r = msg.reader()
                        val flags = r.readUnsignedByte()
                        val pts = r.readLong()
                        listener.onVideoFrame(msg.copyPayload(9), pts, flags and Protocol.FRAME_FLAG_KEY != 0)
                    }
                    Protocol.MSG_STATUS -> listener.onStatus(msg.reader().readUTF())
                    Protocol.MSG_PONG -> {}
                }
            }
        } catch (e: java.net.ConnectException) {
            error = "Couldn't reach $host:$port. Is sharing started on that device?"
        } catch (e: java.net.SocketTimeoutException) {
            error = "Connection timed out."
        } catch (e: com.androidremote.net.AuthException) {
            error = e.message
        } catch (e: Exception) {
            if (!closed) error = e.message ?: e.javaClass.simpleName
        } finally {
            channel?.close()
            sender.shutdownNow()
            if (!closed) listener.onDisconnected(error ?: "Connection closed by the device.")
        }
    }

    private fun send(type: Int, payload: ByteArray = ByteArray(0)) {
        if (sender.isShutdown) return
        try {
            sender.execute {
                try {
                    channel?.send(type, payload)
                } catch (_: Exception) {
                    channel?.close() // reader thread will report the disconnect
                }
            }
        } catch (_: java.util.concurrent.RejectedExecutionException) {}
    }

    private fun payload(block: DataOutputStream.() -> Unit): ByteArray {
        val bos = ByteArrayOutputStream()
        DataOutputStream(bos).use(block)
        return bos.toByteArray()
    }

    fun sendGesture(strokes: List<Stroke>) = send(Protocol.MSG_GESTURE, Gesture.encode(strokes))
    fun sendAction(action: Int) = send(Protocol.MSG_ACTION, payload { writeInt(action) })
    fun sendText(text: String) = send(Protocol.MSG_TEXT, payload { writeUTF(text) })
    fun sendUnlock(kind: Int, secret: String, geometry: FloatArray) =
        send(Protocol.MSG_UNLOCK, Unlock.encode(kind, secret, geometry))
    fun sendKey(key: Int) = send(Protocol.MSG_KEY, payload { writeInt(key) })
    fun requestKeyFrame() = send(Protocol.MSG_REQUEST_KEYFRAME)

    fun close() {
        closed = true
        channel?.close()
        sender.shutdownNow()
    }
}
