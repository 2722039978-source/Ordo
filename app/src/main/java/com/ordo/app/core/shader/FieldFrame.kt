package com.ordo.app.core.shader

import android.graphics.Canvas
import com.ordo.app.core.designsystem.FieldOperator
import com.ordo.app.core.domain.WeatherVector

/** Reused draw inputs. The Canvas path reads this object without constructing a frame snapshot. */
internal class FieldFrame {
    lateinit var colors: IntArray
    var operator = FieldOperator.DIGITS
    var weather = WeatherVector.CLEAR
    var width = 0f
    var height = 0f
    var cellPx = 16f
    var timeSeconds = 0f
    var timePhase = AtmosphericOptics.NeutralTimePhase
    var tiltX = 0f
    var tiltY = 0f
    var scrim = 0f
    var rippleX = 0f
    var rippleY = 0f
    var rippleAge = -1f
}

internal interface FieldRenderer {
    fun draw(canvas: Canvas, frame: FieldFrame)
}
