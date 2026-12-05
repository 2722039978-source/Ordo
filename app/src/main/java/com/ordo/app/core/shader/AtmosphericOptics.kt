package com.ordo.app.core.shader

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sqrt

/** Shared optical coordinates for the atmospheric field and its foreground ink. */
object AtmosphericOptics {
    const val NeutralTimePhase = 0.65f
    const val ScrimInkScale = 0.65f
    internal const val TiltShear = 0.05f
    internal const val ScrimCenterY = 0.48f
    internal const val ScrimInnerRadius = 0.08f
    internal const val ScrimOuterRadius = 0.72f
    internal const val ScrimEdgeWeight = 0.58f
    internal const val RippleDurationSeconds = 1.55f

    internal fun spectrumShift(timePhase: Float, tiltY: Float): Float =
        (timePhase.coerceIn(0f, 1f) - NeutralTimePhase) * 0.18f + tiltY * 0.06f

    fun spectrumPosition(
        xFraction: Float,
        yFraction: Float,
        timePhase: Float,
        tiltX: Float = 0f,
        tiltY: Float = 0f,
    ): Float = (yFraction + spectrumShift(timePhase, tiltY) + tiltX * (xFraction - 0.5f) * TiltShear)
        .coerceIn(0f, 1f)

    fun scrimWeight(
        xFraction: Float,
        yFraction: Float,
        aspectRatio: Float,
        strength: Float,
    ): Float {
        val x = (xFraction - 0.5f) * aspectRatio
        val y = yFraction - ScrimCenterY
        val radius = sqrt(x * x + y * y)
        val edge = ((radius - ScrimInnerRadius) / (ScrimOuterRadius - ScrimInnerRadius))
            .coerceIn(0f, 1f)
        return strength.coerceIn(0f, 1f) * (1f - (1f - ScrimEdgeWeight) * edge)
    }

    internal fun rippleAge(launchedMillis: Long, frameMillis: Long): Float {
        val seconds = (frameMillis - launchedMillis) / 1000f
        return if (seconds >= 0f && seconds < RippleDurationSeconds) seconds else -1f
    }

    internal fun rippleEnergy(distance: Float, waveFront: Float, cellPx: Float, age: Float): Float {
        if (age < 0f || age >= RippleDurationSeconds) return 0f
        val band = (distance - waveFront) / (cellPx * 3.2f)
        if (abs(band) > 3f) return 0f
        val t = age / RippleDurationSeconds
        val fade = 1f - t * t * (3f - 2f * t)
        return exp(-band * band) * fade
    }
}
