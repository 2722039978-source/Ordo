package com.ordo.app.core.motion

import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.spring

data class OrdoSpring(val damping: Float, val stiffness: Float) {
    fun <T> spec(): SpringSpec<T> = spring(dampingRatio = damping, stiffness = stiffness)
}

object OrdoSprings {
    val MorphContainer = OrdoSpring(0.84f, 380f)
    val TactilePill = OrdoSpring(0.72f, 620f)
    val TimeScrubber = OrdoSpring(0.90f, 520f)
    val SheetDetent = OrdoSpring(0.90f, 440f)
    val MatrixRipple = OrdoSpring(0.95f, 180f)
    val ParallaxTilt = OrdoSpring(1.00f, 120f)
}

object PinchToMorph {
    const val Threshold = 0.38f

    fun progress(scale: Float, contract: Boolean): Float {
        val directed = if (contract) scale else 1f / scale.coerceAtLeast(0.01f)
        return ((1f - directed) / 0.55f).coerceIn(0f, 1f)
    }

    fun canCommit(progress: Float): Boolean = progress >= Threshold
}
