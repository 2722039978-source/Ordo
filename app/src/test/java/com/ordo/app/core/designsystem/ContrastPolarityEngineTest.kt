package com.ordo.app.core.designsystem

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Test

class ContrastPolarityEngineTest {
    @Test fun exactStopsAndClamping() {
        val palette = AtmosphericPalettes.KyotoDusk
        palette.stops.forEachIndexed { index, stop ->
            assertEquals(stop, ContrastPolarityEngine.sample(palette, index / 4f))
        }
        assertEquals(palette.stops.first(), ContrastPolarityEngine.sample(palette, -1f))
        assertEquals(palette.stops.last(), ContrastPolarityEngine.sample(palette, 2f))
    }

    @Test fun relativeLuminanceAndStrictBoundary() {
        assertEquals(ContrastPolarityEngine.lightInk, ContrastPolarityEngine.on(Color(0xFFA1A1A1)).color)
        assertEquals(ContrastPolarityEngine.darkInk, ContrastPolarityEngine.on(Color(0xFFA3A3A3)).color)
        assertEquals(0.24f, ContrastPolarityEngine.fromLuminance(0.36f).hairline, 0f)
        assertEquals(0.22f, ContrastPolarityEngine.fromLuminance(0.36001f).hairline, 0f)
    }

    @Test fun positionsStayInOneBucketUntilTheyCrossTheScreenFractionBoundary() {
        assertEquals(0.52f, inkPositionBucket(519.9f, 1000), 0f)
        assertEquals(0.52f, inkPositionBucket(520.1f, 1000), 0f)
        assertEquals(0.48f, inkPositionBucket(499f, 1000), 0f)
        assertEquals(0f, inkPositionBucket(-10f, 1000), 0f)
        assertEquals(1f, inkPositionBucket(1010f, 1000), 0f)
    }
}
