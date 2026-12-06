package com.personal.motoiphone

import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy

/** Counts brightness levels from the preview's Y (luma) plane, every third frame, sampling every 4th pixel. */
class LumaHistogram(private val onBins: (IntArray) -> Unit) : ImageAnalysis.Analyzer {

    private var frame = 0

    override fun analyze(image: ImageProxy) {
        try {
            frame++
            if (frame % 3 != 0) return
            val plane = image.planes[0]
            val buffer = plane.buffer
            val rowStride = plane.rowStride
            val pixelStride = plane.pixelStride
            val bins = IntArray(64)
            var y = 0
            while (y < image.height) {
                var x = 0
                while (x < image.width) {
                    val index = y * rowStride + x * pixelStride
                    if (index < buffer.limit()) {
                        val level = buffer.get(index).toInt() and 0xFF
                        bins[level shr 2]++
                    }
                    x += 4
                }
                y += 4
            }
            onBins(bins)
        } finally {
            image.close()
        }
    }
}
