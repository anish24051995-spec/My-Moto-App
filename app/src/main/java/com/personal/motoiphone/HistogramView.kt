package com.personal.motoiphone

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View

/** Live brightness histogram: 64 bars from shadows (left) to highlights (right). */
class HistogramView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    private var bins = IntArray(64)
    private val barPaint = Paint().apply { color = Color.argb(220, 255, 255, 255) }
    private val backPaint = Paint().apply { color = Color.argb(90, 0, 0, 0) }

    fun update(newBins: IntArray) {
        bins = newBins
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), backPaint)
        val peak = bins.maxOrNull()?.coerceAtLeast(1) ?: return
        val barWidth = width.toFloat() / bins.size
        for (i in bins.indices) {
            val barHeight = height * (bins[i].toFloat() / peak)
            canvas.drawRect(i * barWidth, height - barHeight, (i + 1) * barWidth - 1f, height.toFloat(), barPaint)
        }
    }
}
