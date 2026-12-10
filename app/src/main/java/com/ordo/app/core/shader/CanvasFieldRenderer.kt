package com.ordo.app.core.shader

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.compose.ui.graphics.toArgb
import com.ordo.app.core.designsystem.FieldOperator
import com.ordo.app.core.designsystem.spectrumLerp
import com.ordo.app.core.domain.WeatherVector
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** Canvas field for Android 8–12, software surfaces, and launcher artwork. */
internal class CanvasFieldRenderer(private val atlas: DigitAtlas) : FieldRenderer {
    private val backgroundPaint = Paint(Paint.DITHER_FLAG)
    private val scrimPaint = Paint(Paint.DITHER_FLAG)
    private val coolDigitPaint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
        colorFilter = PorterDuffColorFilter(AtmosphericOptics.CoolInk, PorterDuff.Mode.SRC_IN)
    }
    private val coolPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = AtmosphericOptics.CoolInk }
    private val warmPaints = Array(InkToneSteps + 1) { Paint(Paint.ANTI_ALIAS_FLAG) }
    private val warmDigitPaints = Array(InkToneSteps + 1) { Paint(Paint.FILTER_BITMAP_FLAG) }
    private val digitDestination = RectF()
    private val transform = Matrix()
    private val inverse = Matrix()
    private val matrixValues = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)
    private val stopLuma = FloatArray(5)

    private var colors: IntArray? = null
    private lateinit var gradient: LinearGradient
    private lateinit var scrimGradient: RadialGradient
    private var width = -1f
    private var height = -1f
    private var cellPx = -1f
    private var phase = -1f
    private var tiltX = 2f
    private var tiltY = 2f
    private var rippleX = Float.NaN
    private var rippleY = Float.NaN
    private var columns = 0
    private var rows = 0

    private var cellLuma = FloatArray(0)
    private var cellSeed = FloatArray(0)
    private var rippleDistance = FloatArray(0)
    private var columnRainSpeed = IntArray(0)
    private var columnRainStart = FloatArray(0)
    private var columnTick = IntArray(0)
    private var columnYShift = IntArray(0)
    private var columnFall = FloatArray(0)
    private var rowFog = FloatArray(0)
    private var lastXShift = Int.MIN_VALUE

    override fun draw(canvas: Canvas, frame: FieldFrame) {
        val sizeChanged = width != frame.width || height != frame.height
        val gridChanged = resizeGrid(frame)
        val paletteChanged = replacePalette(frame.colors)
        setOptics(frame, sizeChanged, gridChanged, paletteChanged)
        setVectors(frame)
        setRippleOrigin(frame, gridChanged)

        val saved = canvas.save()
        canvas.clipRect(0f, 0f, frame.width, frame.height)
        canvas.drawRect(0f, 0f, frame.width, frame.height, backgroundPaint)
        drawCells(canvas, frame)
        if (frame.scrim > 0f) {
            scrimPaint.alpha = (frame.scrim.coerceAtMost(1f) * 255).roundToInt()
            canvas.drawRect(0f, 0f, frame.width, frame.height, scrimPaint)
        }
        canvas.restoreToCount(saved)
    }

    private fun resizeGrid(frame: FieldFrame): Boolean {
        val nextColumns = ceil(frame.width / frame.cellPx).toInt()
        val nextRows = ceil(frame.height / frame.cellPx).toInt()
        val countChanged = columns != nextColumns || rows != nextRows
        if (countChanged) {
            columns = nextColumns
            rows = nextRows
            val cells = columns * rows
            cellLuma = FloatArray(cells)
            cellSeed = FloatArray(cells)
            rippleDistance = FloatArray(cells)
            rowFog = FloatArray(rows)
            columnTick = IntArray(columns) { Int.MIN_VALUE }
            columnYShift = IntArray(columns)
            columnFall = FloatArray(columns)
            columnRainSpeed = IntArray(columns) { column ->
                val x = column.toFloat()
                if (hash21(x, 3f) < 0.38f) 0 else 4 + (hash21(x, 7.1f) * 6f).toInt()
            }
            columnRainStart = FloatArray(columns) { column -> hash21(column.toFloat(), 17.7f) * 19f }
        }
        val changed = countChanged || frame.cellPx != cellPx
        cellPx = frame.cellPx
        return changed
    }

    private fun replacePalette(palette: IntArray): Boolean {
        if (colors === palette) return false
        colors = palette
        gradient = LinearGradient(0f, 0f, 0f, 1f, palette, GradientStops, Shader.TileMode.CLAMP)
        backgroundPaint.shader = gradient
        for (index in palette.indices) {
            val stop = palette[index]
            stopLuma[index] = AtmosphericOptics.spectrumLuma(Color.red(stop) / 255f, Color.green(stop) / 255f, Color.blue(stop) / 255f)
        }

        val zenith = palette[0]
        val warm = ComposeColor(AtmosphericOptics.WarmInk)
        val dark = ComposeColor(zenith)
        // Cache the filters per palette so digit cells do not allocate them while drawing.
        for (index in warmPaints.indices) {
            val tone = spectrumLerp(warm, dark, index.toFloat() / InkToneSteps).toArgb()
            warmPaints[index].color = tone
            warmDigitPaints[index].colorFilter = PorterDuffColorFilter(tone, PorterDuff.Mode.SRC_IN)
        }
        val scale = AtmosphericOptics.ScrimInkScale
        val ink = Color.rgb(
            (Color.red(zenith) * scale).roundToInt(),
            (Color.green(zenith) * scale).roundToInt(),
            (Color.blue(zenith) * scale).roundToInt(),
        )
        val edgeAlpha = (AtmosphericOptics.ScrimEdgeWeight * 255).roundToInt()
        val edgeInk = (ink and 0x00ffffff) or (edgeAlpha shl 24)
        scrimGradient = RadialGradient(
            0f, 0f, 1f,
            intArrayOf(ink, ink, edgeInk),
            ScrimStops,
            Shader.TileMode.CLAMP,
        )
        scrimPaint.shader = scrimGradient
        return true
    }

    private fun setOptics(frame: FieldFrame, sizeChanged: Boolean, gridChanged: Boolean, paletteChanged: Boolean) {
        val shifted = sizeChanged || paletteChanged || phase != frame.timePhase ||
            tiltX != frame.tiltX || tiltY != frame.tiltY
        if (shifted) {
            // The inverse gradient transform computes t = y / height + shift + shear * (x / width - .5).
            val shear = frame.tiltX * AtmosphericOptics.TiltShear
            matrixValues[3] = shear / frame.width
            matrixValues[4] = 1f / frame.height
            matrixValues[5] = AtmosphericOptics.spectrumShift(frame.timePhase, frame.tiltY) - shear * 0.5f
            inverse.setValues(matrixValues)
            inverse.invert(transform)
            gradient.setLocalMatrix(transform)
        }
        if (sizeChanged || paletteChanged) {
            val radius = frame.height * AtmosphericOptics.ScrimOuterRadius
            transform.setScale(radius, radius)
            transform.postTranslate(frame.width * 0.5f, frame.height * AtmosphericOptics.ScrimCenterY)
            scrimGradient.setLocalMatrix(transform)
        }
        if (shifted || gridChanged) {
            for (column in 0 until columns) {
                val x = (column + 0.5f) * cellPx / frame.width
                for (row in 0 until rows) {
                    val y = (row + 0.5f) * cellPx / frame.height
                    val stop = AtmosphericOptics.spectrumPosition(x, y, frame.timePhase, frame.tiltX, frame.tiltY) * 4f
                    val lower = stop.toInt().coerceAtMost(3)
                    cellLuma[column * rows + row] = stopLuma[lower] +
                        (stopLuma[lower + 1] - stopLuma[lower]) * (stop - lower)
                }
            }
        }
        width = frame.width
        height = frame.height
        phase = frame.timePhase
        tiltX = frame.tiltX
        tiltY = frame.tiltY
    }

    private fun setVectors(frame: FieldFrame) {
        val time = frame.timeSeconds
        val ticksPerSecond = when (frame.weather) {
            WeatherVector.CLEAR -> 6.0f
            WeatherVector.RAIN -> 2.2f
            WeatherVector.DUSK -> 5.0f
            WeatherVector.FOG -> 2.0f
            WeatherVector.WIND -> 3.0f
        }
        val tick = floor(time * ticksPerSecond).toInt()
        val wind = frame.weather == WeatherVector.WIND
        val rain = frame.weather == WeatherVector.RAIN
        val fog = frame.weather == WeatherVector.FOG
        val xShift = if (wind) -floor(time * 6.5f).toInt() else 0
        val yWindShift = if (wind) -floor(time * 2f).toInt() else 0
        if (fog) {
            for (row in 0 until rows) {
                rowFog[row] = 0.74f + 0.13f * sin((row + 0.5f) * cellPx / height * 6f + time * 0.6f)
            }
        }
        for (column in 0 until columns) {
            val falling = rain && columnRainSpeed[column] > 0
            val fall = if (falling) time * columnRainSpeed[column] else 0f
            columnFall[column] = fall
            val yShift = when {
                falling -> -floor(fall).toInt()
                fog -> floor(sin(time * 0.8f + column * 0.3f) * 1.5f).toInt()
                else -> yWindShift
            }
            val seedTick = if (falling) 0 else tick
            if (lastXShift == xShift && columnTick[column] == seedTick && columnYShift[column] == yShift) {
                continue
            }
            columnTick[column] = seedTick
            columnYShift[column] = yShift
            val seedX = column + xShift + seedTick * 0.03f
            for (row in 0 until rows) {
                cellSeed[column * rows + row] = hash21(seedX, (row + yShift).toFloat())
            }
        }
        lastXShift = xShift
    }

    private fun setRippleOrigin(frame: FieldFrame, gridChanged: Boolean) {
        if (gridChanged) rippleX = Float.NaN
        if (frame.rippleAge < 0f || (rippleX == frame.rippleX && rippleY == frame.rippleY)) return
        rippleX = frame.rippleX
        rippleY = frame.rippleY
        for (column in 0 until columns) {
            val dx = (column + 0.5f) * cellPx - rippleX
            for (row in 0 until rows) {
                val dy = (row + 0.5f) * cellPx - rippleY
                rippleDistance[column * rows + row] = sqrt(dx * dx + dy * dy)
            }
        }
    }

    private fun drawCells(canvas: Canvas, frame: FieldFrame) {
        val front = frame.rippleAge * frame.width * 1.15f
        val rain = frame.weather == WeatherVector.RAIN
        val wind = frame.weather == WeatherVector.WIND
        val fog = frame.weather == WeatherVector.FOG
        val digits = frame.operator == FieldOperator.DIGITS
        val grain = frame.operator == FieldOperator.GRAIN
        val weatherFade = if (frame.weather == WeatherVector.DUSK) 0.90f else 1f
        for (column in 0 until columns) {
            val x = column * cellPx
            val centerX = x + cellPx * 0.5f
            val rainColumn = rain && columnRainSpeed[column] > 0
            val seedX = column + lastXShift + columnTick[column] * 0.03f
            for (row in 0 until rows) {
                val index = column * rows + row
                val y = row * cellPx
                val centerY = y + cellPx * 0.5f
                val light = cellLuma[index]
                val energy = AtmosphericOptics.rippleEnergy(rippleDistance[index], front, cellPx, frame.rippleAge)
                val seedY = row + columnYShift[column] + energy * 9f
                val seed = if (energy > 0f) hash21(seedX, seedY) else cellSeed[index]
                if (grain && seed <= 0.46f - energy * 0.32f) continue
                val rainHead = if (rainColumn) {
                    val streak = fract((row - columnFall[column] + columnRainStart[column]) / 19f)
                    val lead = ((streak - 0.62f) / 0.38f).coerceIn(0f, 1f)
                    lead * lead * 0.27f
                } else {
                    0f
                }
                val fade = if (fog) rowFog[row] else weatherFade
                val highlight = AtmosphericOptics.highlightInkMix(light)
                val opacity = AtmosphericOptics.markOpacity(light, fade, rainHead, energy, highlight)
                val tone = (highlight * InkToneSteps).roundToInt()
                val bright = light > 0.42f
                val paint = if (digits) {
                    if (bright) warmDigitPaints[tone] else coolDigitPaint
                } else {
                    if (bright) warmPaints[tone] else coolPaint
                }
                paint.alpha = (opacity * 255).roundToInt()
                when (frame.operator) {
                    FieldOperator.DIGITS -> {
                        val digit = (light * 7f + seed * 3f + energy * 5f).toInt().coerceIn(0, 9)
                        digitDestination.set(x, y, x + cellPx, y + cellPx)
                        canvas.drawBitmap(atlas.bitmap, atlas.bounds[digit], digitDestination, paint)
                    }
                    FieldOperator.DOTS -> {
                        val radius = cellPx * (0.12f + light * 0.22f + seed * 0.08f + energy * 0.16f)
                        canvas.drawCircle(centerX, centerY, radius, paint)
                    }
                    FieldOperator.LINES -> {
                        val halfStroke = cellPx * (0.09f + light * 0.22f + energy * 0.22f) * 0.5f
                        val scanY = centerY + if (wind) (seed - 0.5f) * cellPx * 0.20f else 0f
                        val inset = cellPx * 0.06f
                        canvas.drawRect(x + inset, scanY - halfStroke, x + cellPx - inset, scanY + halfStroke, paint)
                    }
                    FieldOperator.GRAIN -> {
                        val grainX = centerX + (seed - 0.5f) * cellPx * 0.6f
                        val grainY = centerY + (hash21(seedY + 19.19f, seedX + 71.71f) - 0.5f) * cellPx * 0.6f
                        val radius = cellPx * if (energy > 0.2f) 0.078f else 0.053f
                        canvas.drawRect(grainX - radius, grainY - radius, grainX + radius, grainY + radius, paint)
                    }
                }
            }
        }
    }

    private fun fract(value: Float): Float = value - floor(value)

    private fun hash21(x: Float, y: Float): Float {
        val xPart = fract(x * 123.34f)
        val yPart = fract(y * 456.21f)
        val delta = xPart * (xPart + 45.32f) + yPart * (yPart + 45.32f)
        return fract((xPart + delta) * (yPart + delta))
    }

    private companion object {
        const val InkToneSteps = 32
        val GradientStops = floatArrayOf(0f, 0.25f, 0.50f, 0.75f, 1f)
        val ScrimStops = floatArrayOf(0f, AtmosphericOptics.ScrimInnerRadius / AtmosphericOptics.ScrimOuterRadius, 1f)
    }
}
