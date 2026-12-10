package com.ordo.app.feature.shell

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import com.ordo.app.core.designsystem.AtmosphericPalettes
import com.ordo.app.core.designsystem.ContrastPolarityEngine
import org.junit.Assert.assertTrue
import org.junit.Test

class ModeNavigationContrastTest {
    @Test
    fun tabsMeetTextContrastDuringTheCapsuleTintAnimation() {
        for (palette in AtmosphericPalettes.all) {
            val darkSurface = palette.stops.first().copy(alpha = 0.74f)
            val lightSurface = Color.White.copy(alpha = 0.68f)
            for (frame in 0..20) {
                val surface = lerp(darkSurface, lightSurface, frame / 20f)
                val (ink, inactiveFill) = modeNavigationColors(surface)
                val selectedText = ContrastPolarityEngine.on(ink).color
                assertTrue("Selected tab in ${palette.name} at step $frame", contrast(selectedText, ink) >= 4.5f)
                for (backdrop in palette.stops + listOf(Color.Black, Color.White)) {
                    val tabBackground = inactiveFill.compositeOver(surface.compositeOver(backdrop))
                    assertTrue(
                        "Unselected tab in ${palette.name} at step $frame over $backdrop",
                        contrast(ink, tabBackground) >= 4.5f
                    )
                }
            }
        }
    }

    private fun contrast(ink: Color, background: Color): Float {
        val inkLuminance = ink.luminance()
        val backgroundLuminance = background.luminance()
        return (maxOf(inkLuminance, backgroundLuminance) + 0.05f) /
            (minOf(inkLuminance, backgroundLuminance) + 0.05f)
    }
}
