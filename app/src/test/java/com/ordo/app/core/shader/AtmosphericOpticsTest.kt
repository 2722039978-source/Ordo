package com.ordo.app.core.shader

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import com.ordo.app.core.designsystem.AtmosphericPalettes
import com.ordo.app.core.designsystem.ContrastPolarityEngine
import com.ordo.app.core.designsystem.FieldInk
import com.ordo.app.feature.shell.OrdoMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AtmosphericOpticsTest {
    @Test
    fun scrimKeepsSeventyEightPercentOfItsStrengthAtTheEdge() {
        val strength = 0.72f
        assertEquals(strength, AtmosphericOptics.scrimWeight(0.5f, 0.48f, 0.5f, strength), 0.0001f)
        assertEquals(strength * 0.89f, AtmosphericOptics.scrimWeight(0.5f, 0.88f, 0.5f, strength), 0.0001f)
        assertEquals(strength * 0.78f, AtmosphericOptics.scrimWeight(0f, 0.48f, 2f, strength), 0.0001f)
    }

    @Test
    fun matrixAndHubKeepLightInkAcrossTheSixPalettes() {
        for (mode in listOf(OrdoMode.MATRIX, OrdoMode.HUB)) {
            for (palette in AtmosphericPalettes.all) {
                for (phase in listOf(0f, 0.65f, 1f)) {
                    val field = FieldInk({ palette }, { phase }, { mode.scrim })
                    field.rootSize = IntSize(1080, 2376)
                    for (tilt in listOf(Offset(-1f, -1f), Offset.Zero, Offset(1f, 1f))) {
                        field.tilt = tilt
                        for (y in listOf(0.3f, 0.5f, 0.7f, 0.85f, 0.98f)) {
                            val ink = ContrastPolarityEngine.on(field.colorAt(0.06f, y)).color
                            assertEquals("${mode.name}, ${palette.name}, y=$y", ContrastPolarityEngine.lightInk, ink)
                        }
                    }
                }
            }
        }
    }

    @Test
    fun highlightInkBlendsSmoothlyAndRippleReachesTheBrightBandOpacityLimit() {
        assertEquals(0f, AtmosphericOptics.highlightInkMix(0.68f), 0.0001f)
        assertEquals(0.5f, AtmosphericOptics.highlightInkMix(0.73f), 0.0001f)
        val highlight = AtmosphericOptics.highlightInkMix(0.92f)
        assertEquals(1f, highlight, 0.0001f)
        assertTrue(AtmosphericOptics.markOpacity(0.92f, 1f, 0f, 0f, highlight) in 0.10f..0.22f)
        assertEquals(0.22f, AtmosphericOptics.markOpacity(0.92f, 1f, 0.27f, 0f, highlight), 0.0001f)
        assertEquals(0.36f, AtmosphericOptics.markOpacity(0.92f, 1f, 0f, 1f, highlight), 0.0001f)
    }
}
