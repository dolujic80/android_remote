package com.androidremote.client

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.MotionEvent
import android.view.View
import com.androidremote.net.Unlock
import kotlin.math.hypot
import kotlin.math.min

/** A 3×3 dot grid to draw an unlock pattern on. [pattern] is the cell numbers 1..9, e.g. "14789". */
class PatternPadView(context: Context) : View(context) {
    private val cells = ArrayList<Int>()
    private val dp = resources.displayMetrics.density
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.GRAY }
    private val selected = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF2E7D6B.toInt() }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF2E7D6B.toInt(); strokeWidth = 6 * dp; strokeCap = Paint.Cap.ROUND
    }
    private var fingerX = -1f
    private var fingerY = -1f

    val pattern: String get() = cells.joinToString("")

    fun clear() {
        cells.clear()
        fingerX = -1f
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val side = min(MeasureSpec.getSize(widthMeasureSpec), (280 * dp).toInt())
        setMeasuredDimension(side, side)
    }

    private fun cx(cell: Int) = ((cell - 1) % 3 + 0.5f) / 3f * width
    private fun cy(cell: Int) = ((cell - 1) / 3 + 0.5f) / 3f * height

    private fun hit(x: Float, y: Float) {
        for (cell in 1..9) {
            if (cell in cells || hypot(x - cx(cell), y - cy(cell)) > width / 3f * 0.3f) continue
            cells.lastOrNull()?.let { last -> Unlock.skippedBetween(last, cell)?.let { if (it !in cells) cells.add(it) } }
            cells.add(cell)
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                cells.clear()
                fingerX = e.x; fingerY = e.y
                hit(e.x, e.y)
            }
            MotionEvent.ACTION_MOVE -> { fingerX = e.x; fingerY = e.y; hit(e.x, e.y) }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { fingerX = -1f; performClick() }
        }
        invalidate()
        return true
    }

    override fun performClick(): Boolean = super.performClick()

    override fun onDraw(canvas: Canvas) {
        for (i in 1 until cells.size) canvas.drawLine(cx(cells[i - 1]), cy(cells[i - 1]), cx(cells[i]), cy(cells[i]), line)
        if (cells.isNotEmpty() && fingerX >= 0) canvas.drawLine(cx(cells.last()), cy(cells.last()), fingerX, fingerY, line)
        for (cell in 1..9) canvas.drawCircle(cx(cell), cy(cell), if (cell in cells) 9 * dp else 6 * dp, if (cell in cells) selected else dot)
    }
}
