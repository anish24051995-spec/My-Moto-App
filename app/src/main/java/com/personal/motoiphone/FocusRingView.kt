package com.personal.motoiphone

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs

/**
 * Apple-style focus square. Tap the preview and a yellow box appears. Drag the sun
 * beside it up or down to brighten or darken the exposure. It hides after a few seconds.
 * Touches outside the sun slider pass through to the preview, so tapping still focuses.
 */
class FocusRingView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    private val density = resources.displayMetrics.density
    private val yellow = Color.parseColor("#FFFFD60A")
    private val boxHalf = 36f * density
    private val touchSlop = 28f * density
    private val hideDelay = 2500L

    private val boxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 1.5f * density; color = yellow
    }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 1.2f * density; color = yellow
    }
    private val sunPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL; color = yellow
    }

    private var cx = 0f
    private var cy = 0f
    private var dragging = false
    private val hideRunnable = Runnable { visibility = View.GONE }

    /** 0 = darkest, 0.5 = neutral, 1 = brightest. */
    var fraction = 0.5f
    var onExposureChanged: ((Float) -> Unit)? = null

    fun showAt(x: Float, y: Float) {
        cx = x
        cy = y
        visibility = View.VISIBLE
        scheduleHide()
        invalidate()
    }

    private fun scheduleHide() {
        removeCallbacks(hideRunnable)
        if (!dragging) postDelayed(hideRunnable, hideDelay)
    }

    private fun lineX() = cx + boxHalf + 22f * density
    private fun sliderTop() = cy - boxHalf * 1.5f
    private fun sliderBottom() = cy + boxHalf * 1.5f

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (visibility != View.VISIBLE) return
        canvas.drawRect(cx - boxHalf, cy - boxHalf, cx + boxHalf, cy + boxHalf, boxPaint)
        val x = lineX()
        val top = sliderTop()
        val bottom = sliderBottom()
        canvas.drawLine(x, top, x, bottom, linePaint)
        val handleY = bottom - fraction * (bottom - top)
        canvas.drawCircle(x, handleY, 6f * density, sunPaint)
    }

    private fun onSlider(x: Float, y: Float): Boolean =
        abs(x - lineX()) <= touchSlop &&
            y >= sliderTop() - 24f * density && y <= sliderBottom() + 24f * density

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (visibility != View.VISIBLE) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (!onSlider(event.x, event.y)) return false
                dragging = true
                removeCallbacks(hideRunnable)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (!dragging) return false
                val span = sliderBottom() - sliderTop()
                fraction = ((sliderBottom() - event.y) / span).coerceIn(0f, 1f)
                onExposureChanged?.invoke(fraction)
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (!dragging) return false
                dragging = false
                scheduleHide()
                return true
            }
        }
        return dragging
    }
}
