package com.personal.motoiphone

import android.graphics.Bitmap
import kotlin.math.max
import kotlin.math.min

/**
 * Selfie skin smoothing. Only warm, skin-coloured pixels are softened, and an edge-preserving
 * guided filter keeps eyes, hair and outlines sharp. Strength is deliberately mild.
 */
object SkinSmooth {

    private const val SCALE = 2        // smoothing runs at half resolution
    private const val RADIUS = 4       // guided-filter window (half-res pixels)
    private const val EPS = 0.01f      // edge sensitivity
    private const val STRENGTH = 0.5f  // 0 = off, 1 = full smoothing on skin

    fun apply(input: Bitmap, strength: Float = STRENGTH): Bitmap {
        val w = input.width
        val h = input.height
        val px = IntArray(w * h)
        input.getPixels(px, 0, w, 0, 0, w, h)

        val lw = max(1, w / SCALE)
        val lh = max(1, h / SCALE)
        val small = Bitmap.createScaledBitmap(input, lw, lh, true)
        val sp = IntArray(lw * lh)
        small.getPixels(sp, 0, lw, 0, 0, lw, lh)
        val n = lw * lh
        val guide = FloatArray(n)
        val chR = FloatArray(n)
        val chG = FloatArray(n)
        val chB = FloatArray(n)
        for (i in 0 until n) {
            val c = sp[i]
            chR[i] = ((c shr 16) and 0xFF) / 255f
            chG[i] = ((c shr 8) and 0xFF) / 255f
            chB[i] = (c and 0xFF) / 255f
            guide[i] = 0.299f * chR[i] + 0.587f * chG[i] + 0.114f * chB[i]
        }
        val sR = guidedFilter(guide, chR, lw, lh)
        val sG = guidedFilter(guide, chG, lw, lh)
        val sB = guidedFilter(guide, chB, lw, lh)

        val out = IntArray(w * h)
        for (y in 0 until h) {
            val fy = y.toFloat() / SCALE
            for (x in 0 until w) {
                val i = y * w + x
                val c = px[i]
                val r = (c shr 16) and 0xFF
                val g = (c shr 8) and 0xFF
                val b = c and 0xFF
                val weight = strength * skinWeight(r, g, b)
                if (weight <= 0f) {
                    out[i] = c
                    continue
                }
                val fx = x.toFloat() / SCALE
                val sr = bilinear(sR, lw, lh, fx, fy) * 255f
                val sg = bilinear(sG, lw, lh, fx, fy) * 255f
                val sb = bilinear(sB, lw, lh, fx, fy) * 255f
                val nr = lerp(r.toFloat(), sr, weight).coerceIn(0f, 255f).toInt()
                val ng = lerp(g.toFloat(), sg, weight).coerceIn(0f, 255f).toInt()
                val nb = lerp(b.toFloat(), sb, weight).coerceIn(0f, 255f).toInt()
                out[i] = (0xFF shl 24) or (nr shl 16) or (ng shl 8) or nb
            }
        }
        val result = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        result.setPixels(out, 0, w, 0, 0, w, h)
        return result
    }

    /** 1 for skin-like colours (warm, mid-brightness, not too saturated), fading to 0 at the edges of that range. */
    private fun skinWeight(r: Int, g: Int, b: Int): Float {
        val mx = max(r, max(g, b))
        val mn = min(r, min(g, b))
        if (mx < 60 || mx == 0) return 0f
        val sat = (mx - mn).toFloat() / mx
        if (r <= g || g <= b) return 0f
        val warmth = (r - b).toFloat()
        val inWarmth = when {
            warmth < 15f -> 0f
            warmth < 40f -> (warmth - 15f) / 25f
            warmth <= 120f -> 1f
            else -> 0f
        }
        val inSat = when {
            sat < 0.1f -> 0f
            sat < 0.25f -> (sat - 0.1f) / 0.15f
            sat <= 0.6f -> 1f
            else -> 0f
        }
        return inWarmth * inSat
    }

    private fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t

    private fun guidedFilter(i: FloatArray, p: FloatArray, w: Int, h: Int): FloatArray {
        val n = w * h
        val ii = FloatArray(n) { i[it] * i[it] }
        val ip = FloatArray(n) { i[it] * p[it] }
        val meanI = boxFilter(i, w, h, RADIUS)
        val meanP = boxFilter(p, w, h, RADIUS)
        val corrI = boxFilter(ii, w, h, RADIUS)
        val corrIp = boxFilter(ip, w, h, RADIUS)
        val a = FloatArray(n)
        val b = FloatArray(n)
        for (k in 0 until n) {
            val varI = corrI[k] - meanI[k] * meanI[k]
            val covIp = corrIp[k] - meanI[k] * meanP[k]
            a[k] = covIp / (varI + EPS)
            b[k] = meanP[k] - a[k] * meanI[k]
        }
        val meanA = boxFilter(a, w, h, RADIUS)
        val meanB = boxFilter(b, w, h, RADIUS)
        return FloatArray(n) { meanA[it] * i[it] + meanB[it] }
    }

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
}
