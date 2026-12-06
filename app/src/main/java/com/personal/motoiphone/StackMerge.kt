package com.personal.motoiphone

import android.graphics.Bitmap

/**
 * Multi-frame "stack" merge for low light and dynamic range. This is the same basic idea
 * as Apple's and Google's night modes, but much simpler:
 *   1. Each frame is aligned to the first one by a small integer shift (handheld jitter).
 *   2. Frames are brightness-matched and averaged. Averaging N frames cuts noise by about sqrt(N).
 *   3. A gentle gamma lifts shadows.
 * It does not do motion-compensated merging, ghost removal, or highlight recovery,
 * so moving subjects will blur or ghost, and results won't match Apple's.
 */
object StackMerge {

    private const val SEARCH = 6        // max alignment shift in pixels (at merge resolution)
    private const val SAMPLE_STEP = 4   // compare every 4th pixel when aligning (speed)
    private const val SHADOW_GAMMA = 0.8

    fun merge(frames: List<Bitmap>): Bitmap {
        val w = frames[0].width
        val h = frames[0].height
        val px = IntArray(w * h)

        frames[0].getPixels(px, 0, w, 0, 0, w, h)
        val refLuma = FloatArray(w * h) { luma(px[it]) }
        val refMean = refLuma.average().toFloat()

        val acc = FloatArray(w * h * 3)
        addFrame(acc, px, 0, 0, 1f, w, h)

        for (k in 1 until frames.size) {
            frames[k].getPixels(px, 0, w, 0, 0, w, h)
            val curLuma = FloatArray(w * h) { luma(px[it]) }
            val (dx, dy) = bestShift(refLuma, curLuma, w, h)
            val curMean = curLuma.average().toFloat()
            val gain = if (curMean > 1f) refMean / curMean else 1f
            addFrame(acc, px, dx, dy, gain, w, h)
        }

        val n = frames.size.toFloat()
        val out = IntArray(w * h)
        for (i in out.indices) {
            val r = tone(acc[i * 3] / n)
            val g = tone(acc[i * 3 + 1] / n)
            val b = tone(acc[i * 3 + 2] / n)
            out[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
        return Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888)
    }

    /** Adds one frame, shifted by (dx, dy) and scaled by gain, into the accumulator. */
    private fun addFrame(acc: FloatArray, px: IntArray, dx: Int, dy: Int, gain: Float, w: Int, h: Int) {
        for (y in 0 until h) {
            val sy = (y + dy).coerceIn(0, h - 1)
            for (x in 0 until w) {
                val sx = (x + dx).coerceIn(0, w - 1)
                val c = px[sy * w + sx]
                val o = (y * w + x) * 3
                acc[o] += ((c shr 16) and 0xFF) * gain
                acc[o + 1] += ((c shr 8) and 0xFF) * gain
                acc[o + 2] += (c and 0xFF) * gain
            }
        }
    }

    private fun tone(channel255: Float): Int {
        val v = (channel255 / 255f).coerceIn(0f, 1f)
        val lifted = Math.pow(v.toDouble(), SHADOW_GAMMA).toFloat()
        return (lifted * 255f).toInt().coerceIn(0, 255)
    }

    private fun luma(c: Int): Float =
        0.299f * ((c shr 16) and 0xFF) + 0.587f * ((c shr 8) and 0xFF) + 0.114f * (c and 0xFF)

    /** Finds the shift that best lines up cur with ref (mean absolute difference over a sample grid). */
    private fun bestShift(ref: FloatArray, cur: FloatArray, w: Int, h: Int): Pair<Int, Int> {
        var bestCost = Float.MAX_VALUE
        var bestDx = 0
        var bestDy = 0
        for (dy in -SEARCH..SEARCH) {
            for (dx in -SEARCH..SEARCH) {
                var cost = 0f
                var count = 0
                var y = maxOf(0, -dy)
                val yEnd = minOf(h, h - dy)
                while (y < yEnd) {
                    var x = maxOf(0, -dx)
                    val xEnd = minOf(w, w - dx)
                    while (x < xEnd) {
                        cost += Math.abs(ref[y * w + x] - cur[(y + dy) * w + (x + dx)])
                        count++
                        x += SAMPLE_STEP
                    }
                    y += SAMPLE_STEP
                }
                if (count > 0) {
                    val avg = cost / count
                    if (avg < bestCost) {
                        bestCost = avg
                        bestDx = dx
                        bestDy = dy
                    }
                }
            }
        }
        return bestDx to bestDy
    }


    /**
     * FUSE: merges a normal and an underexposed frame. Each pixel takes mostly from whichever
     * frame is well exposed there, so highlights the normal frame clipped come back from the
     * underexposed frame. underGain undoes the exposure difference (-2 EV is about 4x).
     */
    fun fuse(normal: Bitmap, under: Bitmap, underGain: Float = 4f): Bitmap {
        val w = normal.width
        val h = normal.height
        val refPx = IntArray(w * h)
        normal.getPixels(refPx, 0, w, 0, 0, w, h)
        val underPx = IntArray(w * h)
        under.getPixels(underPx, 0, w, 0, 0, w, h)

        val refLuma = FloatArray(w * h) { luma(refPx[it]) / 255f }
        val underLuma = FloatArray(w * h) { luma(underPx[it]) / 255f }
        val (dx, dy) = bestShift(refLuma, FloatArray(w * h) { underLuma[it] * underGain }, w, h)

        val out = IntArray(w * h)
        for (y in 0 until h) {
            val sy = (y + dy).coerceIn(0, h - 1)
            for (x in 0 until w) {
                val sx = (x + dx).coerceIn(0, w - 1)
                val i = y * w + x
                val k = sy * w + sx
                val wRef = exposedness(refLuma[i])
                val wUnder = exposedness(underLuma[k])
                val total = wRef + wUnder + 1e-6f

                val u = underPx[k]
                val rc = refPx[i]
                val r = shoulder(((rc shr 16) and 0xFF) / 255f * wRef / total +
                        ((u shr 16) and 0xFF) / 255f * underGain * wUnder / total)
                val g = shoulder(((rc shr 8) and 0xFF) / 255f * wRef / total +
                        ((u shr 8) and 0xFF) / 255f * underGain * wUnder / total)
                val b = shoulder((rc and 0xFF) / 255f * wRef / total +
                        (u and 0xFF) / 255f * underGain * wUnder / total)

                out[i] = (0xFF shl 24) or
                        ((r * 255f).toInt().coerceIn(0, 255) shl 16) or
                        ((g * 255f).toInt().coerceIn(0, 255) shl 8) or
                        (b * 255f).toInt().coerceIn(0, 255)
            }
        }
        return Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888)
    }

    /** Well-exposed values (near mid-grey) get the highest weight. */
    private fun exposedness(v: Float): Float {
        val d = v - 0.5f
        return Math.exp((-(d * d) / 0.08f).toDouble()).toFloat()
    }

    /** Values up to 0.8 pass through; anything brighter rolls off smoothly toward 1.0. */
    private fun shoulder(v: Float): Float =
        if (v <= 0.8f) v.coerceAtLeast(0f)
        else 0.8f + 0.2f * (1f - Math.exp((-(v - 0.8f) / 0.2f).toDouble()).toFloat())
}
