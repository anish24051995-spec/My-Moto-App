package com.personal.motoiphone

import android.graphics.Bitmap
import java.util.stream.IntStream
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Our own single-photo "look", written from scratch:
 *   1. Gray-world white balance, measured over the whole photo.
 *   2. Local tone mapping: brightness is split into a smooth base and fine detail
 *      (edge-preserving guided filter). The base is gamma-lifted so shadows open up.
 *   3. Noise reduction: detail smaller than a threshold is treated as noise and removed
 *      ("coring"), and colour-difference channels are smoothed (chroma denoise).
 *   4. Vibrance: boosts muted colours more than vivid ones, but eases off on skin tones.
 *   5. Sharpening: a fine-detail boost at full resolution, using the same coring as the noise
 *      reduction so noise is not sharpened.
 *   6. Highlight shoulder: bright areas roll off softly instead of clipping hard.
 *   Noise reduction is stronger in shadows, where sensor noise is worst.
 *
 * Works in horizontal strips, so a 50MP photo never needs the whole image in memory at once.
 * Row work is spread across all CPU cores.
 *
 * Limits: noise reduction is mild, and it can soften fine texture. For dark scenes use STACK.
 * It cannot recover highlights the sensor clipped; FUSE does that.
 */
object ImageLook {

    private const val SHADOW_GAMMA = 0.82f  // below 1 lifts shadows in the base layer
    private const val DETAIL_GAIN = 1.2f    // local contrast boost
    private const val CORING = 0.015f       // detail below this (0..1 scale) is treated as noise
    private const val VIBRANCE = 0.25f      // extra saturation for muted colours
    private const val SCALE = 2             // base and chroma maps are computed at half resolution
    private const val RADIUS = 8            // guided-filter window (half-res pixels)
    private const val EPS = 0.005f          // guided-filter edge sensitivity
    private const val CHROMA_RADIUS = 3     // chroma smoothing window (half-res pixels)
    private const val STRIP_ROWS = 128

    // Tunable strengths. Each one is small, so the photo changes gently.
    private const val SHARPEN = 0.35f           // fine-detail boost (0 = off)
    private const val FINE_RADIUS = 1           // fine-detail window (half-res pixels)
    private const val DARK_CORING_BOOST = 2f    // extra noise reduction in shadows (0 = off)
    private const val SKIN_VIBRANCE_FACTOR = 0.4f // vibrance on skin tones, relative to other colours
    private const val HIGHLIGHT_KNEE = 0.8f     // above this brightness the base rolls off
    private const val HIGHLIGHT_SLOPE = 0.6f    // how gently it rolls off (1 = no roll-off)

    /**
     * Processes the photo. maxPixels caps the working size; pass Long.MAX_VALUE for full resolution.
     * Returns a new bitmap (or the input's copy), never modifies the input.
     */
    fun apply(input: Bitmap, maxPixels: Long = 12_000_000L): Bitmap {
        val src = capResolution(input, maxPixels)
        val w = src.width
        val h = src.height
        val out = if (src.isMutable) src else src.copy(Bitmap.Config.ARGB_8888, true)
        val lw = max(1, w / SCALE)
        val lh = max(1, h / SCALE)
        val strip = IntArray(w * STRIP_ROWS)

        // Pass 1: gray-world sums over the whole image.
        var sumR = 0.0
        var sumG = 0.0
        var sumB = 0.0
        forEachStrip(src, strip, w, h) { rows ->
            for (k in 0 until w * rows) {
                val c = strip[k]
                sumR += (c shr 16) and 0xFF
                sumG += (c shr 8) and 0xFF
                sumB += c and 0xFF
            }
        }
        val mean = (sumR + sumG + sumB) / 3.0
        val gainR = gain(mean, sumR)
        val gainG = gain(mean, sumG)
        val gainB = gain(mean, sumB)

        // Pass 2: half-resolution luminance and colour-difference maps, after white balance.
        val halfLuma = FloatArray(lw * lh)
        val halfDR = FloatArray(lw * lh)
        val halfDB = FloatArray(lw * lh)
        var y0 = 0
        forEachStrip(src, strip, w, h) { rows ->
            for (ry in 0 until rows) {
                val y = y0 + ry
                if (y % SCALE != 0) continue
                val ly = y / SCALE
                if (ly >= lh) continue
                for (lx in 0 until lw) {
                    val c = strip[ry * w + lx * SCALE]
                    val r = min(1f, ((c shr 16) and 0xFF) * gainR / 255f)
                    val g = min(1f, ((c shr 8) and 0xFF) * gainG / 255f)
                    val b = min(1f, (c and 0xFF) * gainB / 255f)
                    val l = luma(r, g, b)
                    halfLuma[ly * lw + lx] = l
                    halfDR[ly * lw + lx] = r - l
                    halfDB[ly * lw + lx] = b - l
                }
            }
            y0 += rows
        }

        // Smooth maps: edge-preserving base for brightness, plain smoothing for colour.
        val base = guidedFilter(halfLuma, halfLuma, lw, lh, RADIUS, EPS)
        val fine = boxFilter(halfLuma, lw, lh, FINE_RADIUS)
        val smoothDR = boxFilter(halfDR, lw, lh, CHROMA_RADIUS)
        val smoothDB = boxFilter(halfDB, lw, lh, CHROMA_RADIUS)

        // Pass 3: per pixel, in parallel within each strip.
        y0 = 0
        var outY = 0
        while (outY < h) {
            val rows = min(STRIP_ROWS, h - outY)
            src.getPixels(strip, 0, w, 0, outY, w, rows)
            val startRow = outY
            IntStream.range(0, rows).parallel().forEach { ry ->
                val y = startRow + ry
                for (x in 0 until w) {
                    val c = strip[ry * w + x]
                    val r = min(1f, ((c shr 16) and 0xFF) * gainR / 255f)
                    val g = min(1f, ((c shr 8) and 0xFF) * gainG / 255f)
                    val b = min(1f, (c and 0xFF) * gainB / 255f)
                    val lum = luma(r, g, b)

                    val fx = x.toFloat() / SCALE
                    val fy = y.toFloat() / SCALE
                    val baseL = bilinear(base, lw, lh, fx, fy).coerceIn(0f, 1f)
                    val fineL = bilinear(fine, lw, lh, fx, fy)
                    // Noise threshold grows in shadows, where sensor noise is strongest.
                    val coring = CORING * (1f + DARK_CORING_BOOST * (1f - baseL))
                    val detail = core(lum - baseL, coring)
                    val fineDetail = core(lum - fineL, coring)
                    val lifted = highlightShoulder(Math.pow(baseL.toDouble(), SHADOW_GAMMA.toDouble()).toFloat())
                    val y1 = (lifted + detail * DETAIL_GAIN + fineDetail * SHARPEN).coerceIn(0f, 1f)

                    val dR = bilinear(smoothDR, lw, lh, fx, fy)
                    val dB = bilinear(smoothDB, lw, lh, fx, fy)
                    val r2 = (y1 + dR).coerceIn(0f, 1f)
                    val b2 = (y1 + dB).coerceIn(0f, 1f)
                    val g2 = (y1 - (0.299f * dR + 0.114f * dB) / 0.587f).coerceIn(0f, 1f)

                    // Vibrance: muted pixels get more boost than already-saturated ones.
                    val mx = max(r2, max(g2, b2))
                    val mn = min(r2, min(g2, b2))
                    val sat = if (mx > 0f) (mx - mn) / mx else 0f
                    // Skin tones (warm, mid-saturation) get less vibrance, so faces stay natural.
                    val skin = r2 > g2 && g2 > b2 && (r2 - b2) in 0.05f..0.4f && sat in 0.1f..0.6f
                    val skinFactor = if (skin) SKIN_VIBRANCE_FACTOR else 1f
                    val k = 1f + VIBRANCE * (1f - sat) * skinFactor
                    val avg = (r2 + g2 + b2) / 3f
                    val r3 = (avg + (r2 - avg) * k).coerceIn(0f, 1f)
                    val g3 = (avg + (g2 - avg) * k).coerceIn(0f, 1f)
                    val b3 = (avg + (b2 - avg) * k).coerceIn(0f, 1f)

                    strip[ry * w + x] = (0xFF shl 24) or
                            ((r3 * 255f).toInt() shl 16) or
                            ((g3 * 255f).toInt() shl 8) or
                            (b3 * 255f).toInt()
                }
            }
            out.setPixels(strip, 0, w, 0, outY, w, rows)
            outY += rows
        }
        return out
    }

    /** Reads the image in horizontal strips; block gets the number of rows in the strip. */
    private inline fun forEachStrip(src: Bitmap, strip: IntArray, w: Int, h: Int, block: (Int) -> Unit) {
        var y = 0
        while (y < h) {
            val rows = min(STRIP_ROWS, h - y)
            src.getPixels(strip, 0, w, 0, y, w, rows)
            block(rows)
            y += rows
        }
    }

    /** Coring: shrinks detail toward zero by the noise threshold, so tiny wiggles vanish but edges survive. */
    private fun core(d: Float, threshold: Float): Float = when {
        d > threshold -> d - threshold
        d < -threshold -> d + threshold
        else -> 0f
    }

    /** Above the knee, brightness rises more slowly, so highlights roll off instead of clipping. */
    private fun highlightShoulder(v: Float): Float =
        if (v <= HIGHLIGHT_KNEE) v else HIGHLIGHT_KNEE + (v - HIGHLIGHT_KNEE) * HIGHLIGHT_SLOPE

    private fun capResolution(bitmap: Bitmap, maxPixels: Long): Bitmap {
        val pixels = bitmap.width.toLong() * bitmap.height
        if (pixels <= maxPixels) return bitmap
        val scale = sqrt(maxPixels.toDouble() / pixels)
        return Bitmap.createScaledBitmap(
            bitmap,
            (bitmap.width * scale).toInt().coerceAtLeast(1),
            (bitmap.height * scale).toInt().coerceAtLeast(1),
            true
        )
    }

    /** Channel gain that moves a channel's average to the overall average, clamped to a sane range. */
    private fun gain(mean: Double, channelSum: Double): Float {
        if (channelSum <= 1.0) return 1f
        return (mean / channelSum).toFloat().coerceIn(0.7f, 1.4f)
    }

    private fun luma(r: Float, g: Float, b: Float): Float = 0.299f * r + 0.587f * g + 0.114f * b

    private fun bilinear(arr: FloatArray, w: Int, h: Int, fx: Float, fy: Float): Float {
        val x0 = fx.toInt().coerceIn(0, w - 1)
        val y0 = fy.toInt().coerceIn(0, h - 1)
        val x1 = min(x0 + 1, w - 1)
        val y1 = min(y0 + 1, h - 1)
        val tx = (fx - x0).coerceIn(0f, 1f)
        val ty = (fy - y0).coerceIn(0f, 1f)
        val top = arr[y0 * w + x0] * (1 - tx) + arr[y0 * w + x1] * tx
        val bottom = arr[y1 * w + x0] * (1 - tx) + arr[y1 * w + x1] * tx
        return top * (1 - ty) + bottom * ty
    }

    /** Edge-aware smoothing of p, guided by image i (guided filter, He et al.). */
    private fun guidedFilter(i: FloatArray, p: FloatArray, w: Int, h: Int, r: Int, eps: Float): FloatArray {
        val n = w * h
        val ii = FloatArray(n) { i[it] * i[it] }
        val ip = FloatArray(n) { i[it] * p[it] }
        val meanI = boxFilter(i, w, h, r)
        val meanP = boxFilter(p, w, h, r)
        val corrI = boxFilter(ii, w, h, r)
        val corrIp = boxFilter(ip, w, h, r)

        val a = FloatArray(n)
        val b = FloatArray(n)
        for (k in 0 until n) {
            val varI = corrI[k] - meanI[k] * meanI[k]
            val covIp = corrIp[k] - meanI[k] * meanP[k]
            a[k] = covIp / (varI + eps)
            b[k] = meanP[k] - a[k] * meanI[k]
        }
        val meanA = boxFilter(a, w, h, r)
        val meanB = boxFilter(b, w, h, r)
        return FloatArray(n) { meanA[it] * i[it] + meanB[it] }
    }

    /** Mean over a (2r+1)x(2r+1) window, clipped at the edges, using a summed-area table. */
    private fun boxFilter(src: FloatArray, w: Int, h: Int, r: Int): FloatArray {
        val stride = w + 1
        val sat = DoubleArray(stride * (h + 1))
        for (y in 0 until h) {
            var rowSum = 0.0
            for (x in 0 until w) {
                rowSum += src[y * w + x]
                sat[(y + 1) * stride + (x + 1)] = sat[y * stride + (x + 1)] + rowSum
            }
        }
        val out = FloatArray(w * h)
        for (y in 0 until h) {
            val y0 = max(0, y - r)
            val y1 = min(h - 1, y + r)
            for (x in 0 until w) {
                val x0 = max(0, x - r)
                val x1 = min(w - 1, x + r)
                val sum = sat[(y1 + 1) * stride + (x1 + 1)] - sat[y0 * stride + (x1 + 1)] -
                        sat[(y1 + 1) * stride + x0] + sat[y0 * stride + x0]
                val count = (x1 - x0 + 1) * (y1 - y0 + 1)
                out[y * w + x] = (sum / count).toFloat()
            }
        }
        return out
    }
}
