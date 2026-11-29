package com.androidremote.net

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream

object Protocol {
    const val DEFAULT_PORT = 27183
    const val NSD_SERVICE_TYPE = "_androidremote._tcp."

    // Server -> client
    const val MSG_HELLO = 1          // utf name, bool controlEnabled
    const val MSG_VIDEO_CONFIG = 2   // int width, int height, int csdLen, csd bytes
    const val MSG_VIDEO_FRAME = 3    // byte flags, long ptsUs, frame bytes
    const val MSG_STATUS = 4         // utf message
    const val MSG_PONG = 5

    // Client -> server
    const val MSG_GESTURE = 20       // see Gesture.encode
    const val MSG_ACTION = 21        // int action
    const val MSG_TEXT = 22          // utf text
    const val MSG_KEY = 23           // int key
    const val MSG_REQUEST_KEYFRAME = 24
    const val MSG_PING = 25
    const val MSG_UNLOCK = 26        // see Unlock.encode

    const val FRAME_FLAG_KEY = 1

    // Remote actions
    const val ACTION_BACK = 1
    const val ACTION_HOME = 2
    const val ACTION_RECENTS = 3
    const val ACTION_NOTIFICATIONS = 4
    const val ACTION_QUICK_SETTINGS = 5
    const val ACTION_POWER_DIALOG = 6
    const val ACTION_LOCK_SCREEN = 7
    const val ACTION_SCREENSHOT = 8
    const val ACTION_VOLUME_UP = 9
    const val ACTION_VOLUME_DOWN = 10
    const val ACTION_WAKE = 11

    // Keys
    const val KEY_BACKSPACE = 1
    const val KEY_ENTER = 2
}

/** One touch point, coordinates normalised to 0..1 of the remote screen. */
data class TouchPoint(val x: Float, val y: Float, val timeMs: Int)

/** One finger: starts [startMs] after the gesture began; point times are relative to the stroke start. */
data class Stroke(val startMs: Int, val points: List<TouchPoint>) {
    val durationMs: Int get() = points.lastOrNull()?.timeMs ?: 0
}

object Gesture {
    const val MAX_POINTS_PER_STROKE = 400

    fun encode(strokes: List<Stroke>): ByteArray {
        val bos = ByteArrayOutputStream()
        DataOutputStream(bos).use { out ->
            out.writeByte(strokes.size)
            for (s in strokes) {
                val pts = decimate(s.points, MAX_POINTS_PER_STROKE)
                out.writeInt(s.startMs)
                out.writeShort(pts.size)
                for (p in pts) {
                    out.writeFloat(p.x)
                    out.writeFloat(p.y)
                    out.writeInt(p.timeMs)
                }
            }
        }
        return bos.toByteArray()
    }

    fun decode(input: DataInputStream): List<Stroke> {
        val count = input.readUnsignedByte()
        val strokes = ArrayList<Stroke>(count)
        repeat(count) {
            val start = input.readInt()
            val n = input.readUnsignedShort()
            val pts = ArrayList<TouchPoint>(n)
            repeat(n) {
                pts.add(TouchPoint(input.readFloat(), input.readFloat(), input.readInt()))
            }
            if (pts.isNotEmpty()) strokes.add(Stroke(start, pts))
        }
        return strokes
    }

    private fun decimate(points: List<TouchPoint>, max: Int): List<TouchPoint> {
        if (points.size <= max) return points
        val result = ArrayList<TouchPoint>(max)
        val step = (points.size - 1).toDouble() / (max - 1)
        for (i in 0 until max) result.add(points[Math.round(i * step).toInt()])
        return result
    }
}
