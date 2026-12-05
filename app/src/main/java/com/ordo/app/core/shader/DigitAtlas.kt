package com.ordo.app.core.shader

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.util.LruCache
import kotlin.math.ceil

/** Ten equal, padded tiles. Shader and software renderer use the same glyph outlines. */
internal class DigitAtlas private constructor(val tilePx: Int) {
    val bitmap: Bitmap = Bitmap.createBitmap(tilePx * Digits.length, tilePx, Bitmap.Config.ARGB_8888)
    val bounds = Array(Digits.length) { digit -> Rect(digit * tilePx, 0, (digit + 1) * tilePx, tilePx) }

    init {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            color = Color.WHITE
            textSize = tilePx * 0.66f
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
        val metrics = paint.fontMetrics
        val baseline = (tilePx - metrics.ascent - metrics.descent) / 2f
        val canvas = Canvas(bitmap)
        for (digit in Digits.indices) {
            canvas.drawText(Digits, digit, digit + 1, (digit + 0.5f) * tilePx, baseline, paint)
        }
    }

    companion object {
        private const val Digits = "0123456789"
        private val atlasCache = LruCache<Int, DigitAtlas>(4)

        @Synchronized
        fun forDensity(density: Float): DigitAtlas {
            val tilePx = ceil(32f * density).toInt().coerceIn(32, 256)
            return atlasCache.get(tilePx) ?: DigitAtlas(tilePx).also { atlasCache.put(tilePx, it) }
        }
    }
}
