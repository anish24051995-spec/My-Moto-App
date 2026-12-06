package com.personal.motoiphone

import android.graphics.Bitmap
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Photographic styles, similar to Apple's. Applied last, to every photo:
 *   STANDARD  no change
 *   SOFT SKIN gentle skin smoothing (works up to 12MP, to save memory)
 *   GLOW      soft halation around bright areas
 *   FILM      lifted blacks, warm highlights and fine film grain
 * GLOW and FILM work in strips at full resolution.
 */
object PhotoStyle {
    const val STANDARD = 0
    const val SOFT_SKIN = 1
    const val GLOW = 2
    const val FILM = 3
    val labels = listOf("STYLE OFF", "SOFT SKIN", "GLOW", "FILM")

    private const val STRIP_ROWS = 128
    private const val SMALL = 8          // glow is taken from a 1/8 size copy (a blur)
    private const val GLOW_AMOUNT = 0.35f
    private const val GLOW_KNEE = 0.45f  // only brightness above this glows
    private const val FILM_LIFT = 0.04f  // blacks lifted slightly
    private const val FILM_WARM = 0.03f  // warm tint in highlights
    private const val GRAIN = 0.04f      // film grain strength

    fun apply(input: Bitmap, style: Int): Bitmap = when (style) {
        SOFT_SKIN -> SkinSmooth.apply(capped(input, 12_000_000L), 0.4f)
        GLOW, FILM -> strips(input, style)
        else -> input
    }

    private fun capped(bitmap: Bitmap, maxPixels: Long): Bitmap {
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

    private fun strips(input: Bitmap, style: Int): Bitmap {
        val w = input.width
        val h = input.height
        val sw = max(1, w / SMALL)
        val sh = max(1, h / SMALL)
        val small = Bitmap.createScaledBitmap(input, sw, sh, true)
        val sp = IntArray(sw * sh)
        small.getPixels(sp, 0, sw, 0, 0, sw, sh)
        val sR = FloatArray(sw * sh) { ((sp[it] shr 16) and 0xFF) / 255f }
        val sG = FloatArray(sw * sh) { ((sp[it] shr 8) and 0xFF) / 255f }
        val sB = FloatArray(sw * sh) { (sp[it] and 0xFF) / 255f }

        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val strip = IntArray(w * STRIP_ROWS)
        val result = IntArray(w * STRIP_ROWS)
        var y0 = 0
        while (y0 < h) {
            val rows = min(STRIP_ROWS, h - y0)
            input.getPixels(strip, 0, w, 0, y0, w, rows)
            for (ry in 0 until rows) {
                val y = y0 + ry
                for (x in 0 until w) {
                    val c = strip[ry * w + x]
                    var r = ((c shr 16) and 0xFF) / 255f
                    var g = ((c shr 8) and 0xFF) / 255f
                    var b = (c and 0xFF) / 255f
                    if (style == GLOW) {
                        val fx = x.toFloat() / SMALL
                        val fy = y.toFloat() / SMALL
                        val br = glowAbove(sample(sR, sw, sh, fx, fy))
                        val bg = glowAbove(sample(sG, sw, sh, fx, fy))
                        val bb = glowAbove(sample(sB, sw, sh, fx, fy))
                        r = screen(r, GLOW_AMOUNT * br)
                        g = screen(g, GLOW_AMOUNT * bg)
                        b = screen(b, GLOW_AMOUNT * bb)
                    } else {
                        val lum = 0.299f * r + 0.587f * g + 0.114f * b
                        r = FILM_LIFT + (1f - FILM_LIFT) * r + FILM_WARM * lum
                        g = FILM_LIFT + (1f - FILM_LIFT) * g
                        b = FILM_LIFT + (1f - FILM_LIFT) * b - FILM_WARM * lum
                        val grain = (hash(x, y) * 2f - 1f) * GRAIN
                        r += grain
                        g += grain
                        b += grain
                    }
                    result[ry * w + x] = (0xFF shl 24) or (toByte(r) shl 16) or (toByte(g) shl 8) or toByte(b)
                }
            }
            out.setPixels(result, 0, w, 0, y0, w, rows)
            y0 += rows
        }
        return out
    }

    private fun glowAbove(v: Float): Float = max(0f, v - GLOW_KNEE) / (1f - GLOW_KNEE)

    private fun screen(base: Float, add: Float): Float = 1f - (1f - base) * (1f - add.coerceIn(0f, 1f))

    private fun toByte(v: Float): Int = (v.coerceIn(0f, 1f) * 255f).toInt()

    /** Repeatable pseudo-random value in 0..1 for each pixel, used for film grain. */
    private fun hash(x: Int, y: Int): Float {
        var h = x * 374761393 + y * 668265263
        h = (h xor (h ushr 13)) * 1274126177
        h = h xor (h ushr 16)
        return (h and 0xFFFF) / 65535f
    }

    private fun sample(arr: FloatArray, w: Int, h: Int, fx: Float, fy: Float): Float {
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
