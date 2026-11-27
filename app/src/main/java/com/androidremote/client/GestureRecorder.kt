package com.androidremote.client

import android.view.MotionEvent
import android.view.View
import com.androidremote.net.Stroke
import com.androidremote.net.TouchPoint

/**
 * Records a complete multi-touch gesture on the video view (first finger down to last finger up)
 * and hands it over normalised to 0..1, ready to be replayed on the remote device.
 */
class GestureRecorder(private val onGesture: (List<Stroke>) -> Unit) : View.OnTouchListener {

    private class Builder(val startMs: Int, val startTime: Long) {
        val points = ArrayList<TouchPoint>()
        fun add(x: Float, y: Float, time: Long) {
            val t = (time - startTime).toInt()
            val last = points.lastOrNull()
            if (last != null && t <= last.timeMs) {
                points[points.size - 1] = TouchPoint(x, y, last.timeMs)
            } else {
                points.add(TouchPoint(x, y, t))
            }
        }
        fun finish(time: Long): Stroke {
            val t = (time - startTime).toInt()
            val last = points.last()
            if (t > last.timeMs) points.add(TouchPoint(last.x, last.y, t))
            return Stroke(startMs, points)
        }
    }

    private var gestureStart = 0L
    private val active = HashMap<Int, Builder>()
    private val finished = ArrayList<Stroke>()

    override fun onTouch(v: View, e: MotionEvent): Boolean {
        val w = v.width.toFloat().coerceAtLeast(1f)
        val h = v.height.toFloat().coerceAtLeast(1f)
        fun nx(x: Float) = (x / w).coerceIn(0f, 1f)
        fun ny(y: Float) = (y / h).coerceIn(0f, 1f)

        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                active.clear()
                finished.clear()
                gestureStart = e.eventTime
                startPointer(e, 0, ::nx, ::ny)
            }
            MotionEvent.ACTION_POINTER_DOWN -> startPointer(e, e.actionIndex, ::nx, ::ny)
            MotionEvent.ACTION_MOVE -> {
                for (h in 0 until e.historySize) {
                    for (i in 0 until e.pointerCount) {
                        active[e.getPointerId(i)]?.add(
                            nx(e.getHistoricalX(i, h)), ny(e.getHistoricalY(i, h)), e.getHistoricalEventTime(h)
                        )
                    }
                }
                for (i in 0 until e.pointerCount) {
                    active[e.getPointerId(i)]?.add(nx(e.getX(i)), ny(e.getY(i)), e.eventTime)
                }
            }
            MotionEvent.ACTION_POINTER_UP -> endPointer(e, e.actionIndex, ::nx, ::ny)
            MotionEvent.ACTION_UP -> {
                endPointer(e, e.actionIndex, ::nx, ::ny)
                active.values.forEach { finished.add(it.finish(e.eventTime)) }
                active.clear()
                if (finished.isNotEmpty()) onGesture(finished.toList())
                finished.clear()
            }
            MotionEvent.ACTION_CANCEL -> {
                active.clear()
                finished.clear()
            }
        }
        return true
    }

    private fun startPointer(e: MotionEvent, index: Int, nx: (Float) -> Float, ny: (Float) -> Float) {
        val b = Builder((e.eventTime - gestureStart).toInt(), e.eventTime)
        b.add(nx(e.getX(index)), ny(e.getY(index)), e.eventTime)
        active[e.getPointerId(index)] = b
    }

    private fun endPointer(e: MotionEvent, index: Int, nx: (Float) -> Float, ny: (Float) -> Float) {
        val b = active.remove(e.getPointerId(index)) ?: return
        b.add(nx(e.getX(index)), ny(e.getY(index)), e.eventTime)
        finished.add(b.finish(e.eventTime))
    }

    /** Mouse wheel: turn one notch into a short swipe at the cursor. */
    fun scroll(v: View, e: MotionEvent): Boolean {
        if (e.actionMasked != MotionEvent.ACTION_SCROLL) return false
        val dy = e.getAxisValue(MotionEvent.AXIS_VSCROLL)
        if (dy == 0f) return false
        val x = (e.x / v.width).coerceIn(0f, 1f)
        val y = (e.y / v.height).coerceIn(0f, 1f)
        val distance = 0.15f * if (dy > 0) 1 else -1
        val endY = (y + distance).coerceIn(0f, 1f)
        onGesture(listOf(Stroke(0, listOf(TouchPoint(x, y, 0), TouchPoint(x, endY, 120)))))
        return true
    }
}
