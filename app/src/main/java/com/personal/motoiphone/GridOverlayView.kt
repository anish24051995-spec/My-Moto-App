package com.personal.motoiphone

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.util.AttributeSet
import android.view.View
import kotlin.math.abs
import kotlin.math.atan2

/**
 * Rule-of-thirds grid plus a level line. The line turns yellow when the phone is level.
 * Call start() in onResume and stop() in onPause.
 */
class GridOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs), SensorEventListener {

    private val gridPaint = Paint().apply {
        color = Color.argb(110, 255, 255, 255)
        strokeWidth = 2f
    }
    private val levelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = 4f
    }
    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val accelerometer: Sensor? = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private var rollDeg = 0f

    fun start() {
        accelerometer?.let { sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_UI) }
    }

    fun stop() {
        sensorManager.unregisterListener(this)
    }

    override fun onSensorChanged(event: SensorEvent) {
        rollDeg = Math.toDegrees(atan2(event.values[0].toDouble(), event.values[1].toDouble())).toFloat()
        invalidate()
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()

        for (i in 1..2) {
            val x = w * i / 3f
            canvas.drawLine(x, 0f, x, h, gridPaint)
            val y = h * i / 3f
            canvas.drawLine(0f, y, w, y, gridPaint)
        }

        // The level line rotates opposite the phone, so it stays horizontal to the world.
        val cx = w / 2f
        val cy = h / 2f
        levelPaint.color = if (abs(rollDeg) < 2f) Color.YELLOW else Color.WHITE
        canvas.save()
        canvas.rotate(-rollDeg, cx, cy)
        canvas.drawLine(cx - w * 0.3f, cy, cx + w * 0.3f, cy, levelPaint)
        canvas.restore()
    }
}
