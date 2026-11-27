package com.androidremote.client

import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Build
import android.util.Log
import android.view.Surface
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * H.264 decoder rendering straight to a Surface. Recreated whenever the stream config or the
 * surface changes. [onNeedKeyFrame] is invoked when the decoder must restart from a key frame.
 */
class VideoDecoder(private val onNeedKeyFrame: () -> Unit) {

    private class Frame(val data: ByteArray, val ptsUs: Long, val flags: Int)

    private class Session(val codec: MediaCodec) {
        val queue = LinkedBlockingQueue<Frame>()
        @Volatile var running = true
        @Volatile var failed = false
        val threads = ArrayList<Thread>()
    }

    private var surface: Surface? = null
    private var width = 0
    private var height = 0
    private var csd: ByteArray? = null
    private var session: Session? = null
    private var waitingForKey = true

    @Synchronized
    fun setSurface(s: Surface?) {
        if (s != null && s === surface && session != null) return // only resized; output scales
        surface = s
        restart()
    }

    @Synchronized
    fun setConfig(w: Int, h: Int, config: ByteArray) {
        width = w
        height = h
        csd = config
        restart()
    }

    @Synchronized
    fun feed(data: ByteArray, ptsUs: Long, keyFrame: Boolean) {
        var s = session
        if (s != null && s.failed) {
            Log.w(TAG, "Decoder failed, restarting")
            restart()
            s = session
        }
        if (s == null) return
        if (waitingForKey) {
            if (!keyFrame) return
            waitingForKey = false
        }
        if (s.queue.size > MAX_BACKLOG) {
            s.queue.clear()
            waitingForKey = true
            onNeedKeyFrame()
            return
        }
        s.queue.offer(Frame(data, ptsUs, 0))
    }

    @Synchronized
    fun release() {
        stopSession()
        surface = null
    }

    private fun stopSession() {
        val s = session ?: return
        session = null
        s.running = false
        s.threads.forEach { it.join(300) }
        try { s.codec.stop() } catch (_: Exception) {}
        s.codec.release()
    }

    private fun restart() {
        stopSession()
        waitingForKey = true
        val surf = surface ?: return
        val config = csd ?: return
        if (!surf.isValid) return
        try {
            val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height)
            if (Build.VERSION.SDK_INT >= 30) format.setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
            format.setInteger(MediaFormat.KEY_PRIORITY, 0)
            val codec = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            codec.configure(format, surf, null, 0)
            codec.start()
            val s = Session(codec)
            s.queue.offer(Frame(config, 0, MediaCodec.BUFFER_FLAG_CODEC_CONFIG))
            s.threads.add(Thread({ inputLoop(s) }, "Decoder-in"))
            s.threads.add(Thread({ outputLoop(s) }, "Decoder-out"))
            s.threads.forEach { it.start() }
            session = s
            onNeedKeyFrame()
        } catch (e: Exception) {
            Log.e(TAG, "Decoder start failed", e)
        }
    }

    private fun inputLoop(s: Session) {
        try {
            while (s.running) {
                val frame = s.queue.poll(100, TimeUnit.MILLISECONDS) ?: continue
                var index = -1
                while (s.running && index < 0) index = s.codec.dequeueInputBuffer(10_000)
                if (index < 0) break
                val buf = s.codec.getInputBuffer(index) ?: continue
                buf.clear()
                buf.put(frame.data)
                s.codec.queueInputBuffer(index, 0, frame.data.size, frame.ptsUs, frame.flags)
            }
        } catch (e: Exception) {
            if (s.running) { Log.w(TAG, "Decoder input error", e); s.failed = true }
        }
    }

    private fun outputLoop(s: Session) {
        val info = MediaCodec.BufferInfo()
        try {
            while (s.running) {
                val index = s.codec.dequeueOutputBuffer(info, 20_000)
                if (index >= 0) s.codec.releaseOutputBuffer(index, info.size > 0)
            }
        } catch (e: Exception) {
            if (s.running) { Log.w(TAG, "Decoder output error", e); s.failed = true }
        }
    }

    companion object {
        private const val TAG = "VideoDecoder"
        private const val MAX_BACKLOG = 12
    }
}
