package com.personal.motoiphone

import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executor
import kotlin.math.max
import kotlin.math.min

/**
 * Software portrait mode.
 *
 * 1. ML Kit selfie segmentation gives a coarse person mask (about 256px).
 * 2. A guided filter snaps that mask to the photo's real edges (hair, shoulders),
 *    using the photo's brightness as the guide, at 1/3 resolution.
 * 3. The mask is smoothly resized to full resolution and the background is blurred.
 *
 * There is no depth sensor on this phone, so this is still weaker than Apple's
 * depth-based Portrait mode, but fine hair edges are much better than a raw mask.
 */
object PortraitProcessor {

    private const val SCALE = 3      // edge refinement runs at 1/3 resolution
    private const val RADIUS = 6     // guided-filter window, in low-res pixels
    private const val EPS = 0.01f    // edge sensitivity (smaller = follows edges more closely)

    /** BLUR: blurred background. COLOR_POP: person in colour, background in black and white. */
    enum class Mode { BLUR, COLOR_POP }

    /** Calls onDone(result, applied). If no person is found, result is the original photo. */
    fun apply(src: Bitmap, executor: Executor, mode: Mode = Mode.BLUR, onDone: (Bitmap, Boolean) -> Unit) {
        val segmenter = Segmentation.getClient(
            SelfieSegmenterOptions.Builder()
                .setDetectorMode(SelfieSegmenterOptions.SINGLE_IMAGE_MODE)
                .build()
        )
        segmenter.process(InputImage.fromBitmap(src, 0))
            .addOnSuccessListener(executor) { mask ->
                val result = compose(src, mask.width, mask.height, mask.buffer, mode)
                segmenter.close()
                onDone(result, true)
            }
            .addOnFailureListener(executor) {
                segmenter.close()
                onDone(src, false)
            }
    }

    private fun compose(src: Bitmap, maskW: Int, maskH: Int, maskBuffer: ByteBuffer, mode: Mode): Bitmap {
        val w = src.width
        val h = src.height
        val lw = max(1, w / SCALE)
        val lh = max(1, h / SCALE)

        // Guide image: low-res luminance of the photo.
        val small = Bitmap.createScaledBitmap(src, lw, lh, true)
        val smallPx = IntArray(lw * lh)
        small.getPixels(smallPx, 0, lw, 0, 0, lw, lh)
        val guide = FloatArray(lw * lh) { luminance(smallPx[it]) }

        // Coarse person mask (one float per pixel = confidence of being the person).
        maskBuffer.rewind()
        maskBuffer.order(ByteOrder.nativeOrder())
        val maskFloats = maskBuffer.asFloatBuffer()
        val rawMask = FloatArray(maskW * maskH)
        maskFloats.get(rawMask, 0, min(rawMask.size, maskFloats.remaining()))

        // Resample the mask to the guide's resolution.
        val coarse = FloatArray(lw * lh)
        for (y in 0 until lh) {
            val my = (y * maskH / lh).coerceIn(0, maskH - 1)
            for (x in 0 until lw) {
                val mx = (x * maskW / lw).coerceIn(0, maskW - 1)
                coarse[y * lw + x] = rawMask[my * maskW + mx].coerceIn(0f, 1f)
            }
        }

        // Snap the mask to the photo's edges.
        val refined = guidedFilter(guide, coarse, lw, lh, RADIUS, EPS)

        // Smooth alpha at full resolution, sampling the refined mask bilinearly.
        val alpha = FloatArray(w * h)
        for (y in 0 until h) {
            val fy = y.toFloat() / SCALE
            for (x in 0 until w) {
                alpha[y * w + x] = bilinear(refined, lw, lh, x.toFloat() / SCALE, fy).coerceIn(0f, 1f)
            }
        }

        // Background blur: shrink hard, then stretch back up.
        val tiny = Bitmap.createScaledBitmap(src, max(1, w / 16), max(1, h / 16), true)
        val blurred = Bitmap.createScaledBitmap(tiny, w, h, true)
        val srcPx = IntArray(w * h)
        val blurPx = IntArray(w * h)
        src.getPixels(srcPx, 0, w, 0, 0, w, h)
        blurred.getPixels(blurPx, 0, w, 0, 0, w, h)

        for (i in srcPx.indices) {
            val background = if (mode == Mode.COLOR_POP) grayOf(srcPx[i]) else blurPx[i]
            srcPx[i] = mixPixel(srcPx[i], background, alpha[i])
        }
        return Bitmap.createBitmap(srcPx, w, h, Bitmap.Config.ARGB_8888)
    }

    /** Black-and-white version of a pixel (same brightness on all three channels). */
    private fun grayOf(c: Int): Int {
        val y = (0.299f * ((c shr 16) and 0xFF) + 0.587f * ((c shr 8) and 0xFF) + 0.114f * (c and 0xFF)).toInt()
        return (0xFF shl 24) or (y shl 16) or (y shl 8) or y
    }

    private fun luminance(c: Int): Float {
        val r = (c shr 16) and 0xFF
        val g = (c shr 8) and 0xFF
        val b = c and 0xFF
        return (0.299f * r + 0.587f * g + 0.114f * b) / 255f
    }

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

    /** Edge-aware smoothing of p, guided by image I (He et al., guided filter). */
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

    /** Mean over a (2r+1)x(2r+1) window, clipped at the edges. Uses a summed-area table. */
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

    private fun mixPixel(sharp: Int, soft: Int, fg: Float): Int {
        val r = mix((sharp shr 16) and 0xFF, (soft shr 16) and 0xFF, fg)
        val g = mix((sharp shr 8) and 0xFF, (soft shr 8) and 0xFF, fg)
        val b = mix(sharp and 0xFF, soft and 0xFF, fg)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    private fun mix(sharpChannel: Int, softChannel: Int, fg: Float): Int =
        (sharpChannel * fg + softChannel * (1f - fg)).toInt()
}
