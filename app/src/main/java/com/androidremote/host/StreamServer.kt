package com.androidremote.host

import android.util.Log
import com.androidremote.net.AuthException
import com.androidremote.net.Message
import com.androidremote.net.Protocol
import com.androidremote.net.SecureChannel
import com.androidremote.net.ServerCredentials
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingDeque
import java.util.concurrent.TimeUnit

/** Accepts controllers, fans video out to them and hands their input to [callbacks]. */
class StreamServer(
    private val port: Int,
    private val credentials: ServerCredentials,
    private val callbacks: Callbacks,
) {
    interface Callbacks {
        fun deviceName(): String
        fun isControlEnabled(): Boolean
        fun requestKeyFrame()
        fun onClientsChanged(count: Int)
        /** Handle a control message; return a status text to send back, or null. */
        fun onControlMessage(message: Message): String?
    }

    private class VideoConfig(val payload: ByteArray)

    private val clients = CopyOnWriteArrayList<ClientSession>()
    @Volatile private var config: VideoConfig? = null
    @Volatile private var running = false
    private var serverSocket: ServerSocket? = null

    val clientCount: Int get() = clients.size

    fun start() {
        val ss = ServerSocket()
        ss.reuseAddress = true
        ss.bind(InetSocketAddress(port))
        serverSocket = ss
        running = true
        Thread({ acceptLoop(ss) }, "StreamServer-accept").start()
    }

    fun stop() {
        running = false
        try { serverSocket?.close() } catch (_: IOException) {}
        clients.forEach { it.close() }
        clients.clear()
    }

    private fun acceptLoop(ss: ServerSocket) {
        while (running) {
            val socket = try { ss.accept() } catch (e: IOException) { break }
            socket.tcpNoDelay = true
            socket.keepAlive = true
            Thread({ handleClient(socket) }, "StreamServer-client").start()
        }
    }

    private fun handleClient(socket: Socket) {
        val channel = try {
            SecureChannel.serverHandshake(socket, credentials)
        } catch (e: AuthException) {
            Log.w(TAG, e.message ?: "auth failed")
            try { socket.close() } catch (_: IOException) {}
            return
        } catch (e: Exception) {
            Log.w(TAG, "Handshake failed", e)
            try { socket.close() } catch (_: IOException) {}
            return
        }
        val session = ClientSession(channel)
        clients.add(session)
        callbacks.onClientsChanged(clients.size)
        try {
            session.sendHello()
            config?.let { session.enqueueConfig(it.payload) }
            callbacks.requestKeyFrame()
            session.startWriter()
            session.readLoop()
        } catch (e: Exception) {
            Log.i(TAG, "Client disconnected: ${e.message}")
        } finally {
            session.close()
            clients.remove(session)
            callbacks.onClientsChanged(clients.size)
        }
    }

    fun broadcastConfig(width: Int, height: Int, csd: ByteArray) {
        val bos = ByteArrayOutputStream()
        DataOutputStream(bos).use {
            it.writeInt(width); it.writeInt(height); it.writeInt(csd.size); it.write(csd)
        }
        val cfg = VideoConfig(bos.toByteArray())
        config = cfg
        clients.forEach { it.enqueueConfig(cfg.payload) }
    }

    fun broadcastFrame(data: ByteArray, ptsUs: Long, keyFrame: Boolean) {
        if (clients.isEmpty()) return
        val payload = ByteBuffer.allocate(9 + data.size)
            .put((if (keyFrame) Protocol.FRAME_FLAG_KEY else 0).toByte())
            .putLong(ptsUs)
            .put(data)
            .array()
        clients.forEach { it.offerFrame(payload, keyFrame) }
    }

    fun broadcastHello() = clients.forEach { it.sendHelloAsync() }

    /** Pushes a message to every controller's screen (used for results that arrive after a request). */
    fun broadcastStatus(text: String) {
        val bos = ByteArrayOutputStream()
        DataOutputStream(bos).use { it.writeUTF(text) }
        val payload = bos.toByteArray()
        clients.forEach { it.sendStatusAsync(payload) }
    }

    private inner class ClientSession(private val channel: SecureChannel) {
        private val queue = LinkedBlockingDeque<Pair<Int, ByteArray>>()
        @Volatile private var waitingForKey = true
        @Volatile private var open = true
        private var lastStatusAt = 0L

        fun helloPayload(): ByteArray {
            val bos = ByteArrayOutputStream()
            DataOutputStream(bos).use {
                it.writeUTF(callbacks.deviceName())
                it.writeBoolean(callbacks.isControlEnabled())
            }
            return bos.toByteArray()
        }

        fun sendHello() = channel.send(Protocol.MSG_HELLO, helloPayload())
        fun sendHelloAsync() = queue.offerFirst(Protocol.MSG_HELLO to helloPayload())
        fun sendStatusAsync(payload: ByteArray) = queue.offerFirst(Protocol.MSG_STATUS to payload)

        fun enqueueConfig(payload: ByteArray) {
            queue.removeIf { it.first == Protocol.MSG_VIDEO_FRAME }
            queue.offer(Protocol.MSG_VIDEO_CONFIG to payload)
            waitingForKey = true
        }

        fun offerFrame(payload: ByteArray, keyFrame: Boolean) {
            if (waitingForKey) {
                if (!keyFrame) return
                waitingForKey = false
            }
            if (queue.size > MAX_QUEUED_FRAMES) {
                // Viewer can't keep up: drop the backlog and restart from the next key frame.
                queue.removeIf { it.first == Protocol.MSG_VIDEO_FRAME }
                waitingForKey = true
                callbacks.requestKeyFrame()
                return
            }
            queue.offer(Protocol.MSG_VIDEO_FRAME to payload)
        }

        fun startWriter() {
            Thread({
                try {
                    while (open) {
                        val (type, payload) = queue.poll(1, TimeUnit.SECONDS) ?: continue
                        channel.send(type, payload)
                    }
                } catch (e: Exception) {
                    close()
                }
            }, "StreamServer-writer").start()
        }

        fun readLoop() {
            channel.readTimeoutMs = 20_000
            while (open) {
                val msg = channel.receive()
                when (msg.type) {
                    Protocol.MSG_PING -> queue.offerFirst(Protocol.MSG_PONG to ByteArray(0))
                    Protocol.MSG_REQUEST_KEYFRAME -> {
                        waitingForKey = true
                        callbacks.requestKeyFrame()
                    }
                    else -> {
                        val status = callbacks.onControlMessage(msg)
                        val now = System.currentTimeMillis()
                        if (status != null && now - lastStatusAt > 4000) {
                            lastStatusAt = now
                            val bos = ByteArrayOutputStream()
                            DataOutputStream(bos).use { it.writeUTF(status) }
                            queue.offerFirst(Protocol.MSG_STATUS to bos.toByteArray())
                        }
                    }
                }
            }
        }

        fun close() {
            open = false
            channel.close()
        }
    }

    companion object {
        private const val TAG = "StreamServer"
        private const val MAX_QUEUED_FRAMES = 20
    }
}
