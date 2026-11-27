package com.androidremote.host

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.Surface
import java.io.ByteArrayOutputStream

/** H.264 encoder fed through an input Surface; emits codec config and frames on its own thread. */
class ScreenEncoder(
    val width: Int,
    val height: Int,
    private val bitrate: Int,
    private val fps: Int,
    private val listener: Listener,
) {
    interface Listener {
        fun onVideoConfig(width: Int, height: Int, csd: ByteArray)
        fun onVideoFrame(data: ByteArray, ptsUs: Long, keyFrame: Boolean)
    }

    private val codec: MediaCodec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
    lateinit var inputSurface: Surface
        private set
    @Volatile private var running = false
    private var thread: Thread? = null
    private var lastCsd: ByteArray? = null

    /** Throws if the codec rejects the configuration (e.g. unsupported size). */
    fun start() {
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 5)
            // Keep frames flowing when the screen is static so new viewers and lost frames recover quickly.
            setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 1_000_000L / fps * 3)
            setInteger(MediaFormat.KEY_PRIORITY, 0)
            if (Build.VERSION.SDK_INT >= 29) setFloat(MediaFormat.KEY_MAX_FPS_TO_ENCODER, fps.toFloat())
        }
        try {
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            inputSurface = codec.createInputSurface()
            codec.start()
        } catch (e: Exception) {
            codec.release()
            throw e
        }
        running = true
        thread = Thread(::drain, "ScreenEncoder").also { it.start() }
    }

    private fun drain() {
        val info = MediaCodec.BufferInfo()
        while (running) {
            val index = try {
                codec.dequeueOutputBuffer(info, 100_000)
            } catch (e: IllegalStateException) {
                Log.w(TAG, "Encoder stopped", e)
                break
            }
            if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                val fmt = codec.outputFormat
                val bos = ByteArrayOutputStream()
                fmt.getByteBuffer("csd-0")?.let { bos.write(it.toBytes()) }
                fmt.getByteBuffer("csd-1")?.let { bos.write(it.toBytes()) }
                if (bos.size() > 0) emitConfig(bos.toByteArray())
                continue
            }
            if (index < 0) continue
            val buffer = codec.getOutputBuffer(index)
            if (buffer != null && info.size > 0) {
                buffer.position(info.offset)
                buffer.limit(info.offset + info.size)
                val data = ByteArray(info.size)
                buffer.get(data)
                if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) {
                    emitConfig(data)
                } else {
                    listener.onVideoFrame(data, info.presentationTimeUs,
                        info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0)
                }
            }
            codec.releaseOutputBuffer(index, false)
            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
        }
    }

    private fun emitConfig(csd: ByteArray) {
        if (lastCsd?.contentEquals(csd) == true) return
        lastCsd = csd
        listener.onVideoConfig(width, height, csd)
    }

    fun requestKeyFrame() {
        if (!running) return
        try {
            codec.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) })
        } catch (e: IllegalStateException) {
            Log.w(TAG, "Key frame request failed", e)
        }
    }

    fun stop() {
        running = false
        thread?.join(500)
        try { codec.stop() } catch (_: Exception) {}
        codec.release()
        inputSurface.release()
    }

    private fun java.nio.ByteBuffer.toBytes(): ByteArray {
        val dup = duplicate()
        dup.rewind()
        return ByteArray(dup.remaining()).also { dup.get(it) }
    }

    companion object {
        private const val TAG = "ScreenEncoder"
    }
}
