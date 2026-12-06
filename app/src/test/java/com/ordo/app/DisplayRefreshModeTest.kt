package com.ordo.app

import org.junit.Assert.assertEquals
import org.junit.Test

class DisplayRefreshModeTest {
    private val active = DisplayRefreshMode(1, 1080, 2400, 60f)

    @Test fun selectsHighestModeUpTo144AtCurrentPhysicalResolution() {
        val high = active.copy(id = 3, refreshRate = 144.00002f)
        val modes = listOf(
            active,
            active.copy(id = 2, refreshRate = 120f),
            high,
            active.copy(id = 4, refreshRate = 165f),
            DisplayRefreshMode(5, 1440, 3200, 144f)
        )
        assertEquals(high, preferredDisplayRefreshMode(active, modes))
    }

    @Test fun keepsActiveModeWhenThereIsNoFasterMatchingMode() {
        assertEquals(active, preferredDisplayRefreshMode(active, listOf(active.copy(width = 720))))
        assertEquals(active, preferredDisplayRefreshMode(active, listOf(active.copy(id = 2))))
    }

    @Test fun usesHighestAvailableModeIfTheDisplayHasNoModeWithinTheCap() {
        val current = active.copy(refreshRate = 165f)
        val fastest = current.copy(id = 2, refreshRate = 180f)
        assertEquals(fastest, preferredDisplayRefreshMode(current, listOf(fastest)))
    }
}
