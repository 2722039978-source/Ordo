package com.ordo.app.core.shader

import android.content.Context
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RuntimeShader
import android.graphics.Shader
import androidx.annotation.RequiresApi
import com.ordo.app.core.designsystem.FieldOperator
import com.ordo.app.core.domain.WeatherVector

@RequiresApi(33)
internal class RuntimeFieldRenderer(context: Context, atlas: DigitAtlas) : FieldRenderer {
    private val shader = RuntimeShader(
        context.assets.open("AtmosphericMatrix.agsl").bufferedReader().use { it.readText() },
    )
    private val paint = Paint()
    private var colors: IntArray? = null
    private var formerWidth = -1f
    private var formerHeight = -1f
    private var formerCellPx = -1f
    private var formerOperator: FieldOperator? = null
    private var formerWeather: WeatherVector? = null
    private var formerPhase = -1f
    private var formerTiltX = 2f
    private var formerTiltY = 2f
    private var formerScrim = -1f
    private var formerTime = -1f
    private var formerRippleAge = -2f
    private var formerRippleX = Float.NaN
    private var formerRippleY = Float.NaN

    init {
        val atlasShader = BitmapShader(atlas.bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        atlasShader.setFilterMode(BitmapShader.FILTER_MODE_LINEAR)
        shader.setInputShader("uDigitAtlas", atlasShader)
        shader.setFloatUniform("uAtlasTile", atlas.tilePx.toFloat())
        paint.shader = shader
    }

    override fun draw(canvas: Canvas, frame: FieldFrame) {
        uploadSurface(frame)
        uploadMotion(frame)
        canvas.drawRect(0f, 0f, frame.width, frame.height, paint)
    }

    private fun uploadSurface(frame: FieldFrame) {
        if (colors !== frame.colors) {
            val palette = frame.colors
            shader.setColorUniform("uStop0", palette[0])
            shader.setColorUniform("uStop1", palette[1])
            shader.setColorUniform("uStop2", palette[2])
            shader.setColorUniform("uStop3", palette[3])
            shader.setColorUniform("uStop4", palette[4])
            colors = palette
        }
        if (formerWidth != frame.width || formerHeight != frame.height) {
            shader.setFloatUniform("uResolution", frame.width, frame.height)
            formerWidth = frame.width
            formerHeight = frame.height
        }
        if (formerCellPx != frame.cellPx) {
            shader.setFloatUniform("uCellSize", frame.cellPx)
            formerCellPx = frame.cellPx
        }
        if (formerOperator != frame.operator) {
            val mode = when (frame.operator) {
                FieldOperator.DIGITS -> 0f
                FieldOperator.DOTS -> 1f
                FieldOperator.LINES -> 2f
                FieldOperator.GRAIN -> 3f
            }
            shader.setFloatUniform("uOperatorMode", mode)
            formerOperator = frame.operator
        }
        if (formerWeather != frame.weather) {
            val mode = when (frame.weather) {
                WeatherVector.CLEAR -> 0f
                WeatherVector.RAIN -> 1f
                WeatherVector.DUSK -> 2f
                WeatherVector.FOG -> 3f
                WeatherVector.WIND -> 4f
            }
            shader.setFloatUniform("uWeatherMode", mode)
            formerWeather = frame.weather
        }
    }

    private fun uploadMotion(frame: FieldFrame) {
        if (formerPhase != frame.timePhase) {
            shader.setFloatUniform("uTimePhase", frame.timePhase)
            formerPhase = frame.timePhase
        }
        if (formerTiltX != frame.tiltX || formerTiltY != frame.tiltY) {
            shader.setFloatUniform("uTilt", frame.tiltX, frame.tiltY)
            formerTiltX = frame.tiltX
            formerTiltY = frame.tiltY
        }
        if (formerScrim != frame.scrim) {
            shader.setFloatUniform("uMatrixScrim", frame.scrim)
            formerScrim = frame.scrim
        }
        if (formerTime != frame.timeSeconds) {
            shader.setFloatUniform("uTime", frame.timeSeconds)
            formerTime = frame.timeSeconds
        }
        if (formerRippleAge != frame.rippleAge) {
            shader.setFloatUniform("uRippleAge", frame.rippleAge)
            formerRippleAge = frame.rippleAge
        }
        if (formerRippleX != frame.rippleX || formerRippleY != frame.rippleY) {
            shader.setFloatUniform("uRippleOrigin", frame.rippleX, frame.rippleY)
            formerRippleX = frame.rippleX
            formerRippleY = frame.rippleY
        }
    }
}
