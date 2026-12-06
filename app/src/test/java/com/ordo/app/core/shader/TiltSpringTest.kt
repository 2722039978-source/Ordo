package com.ordo.app.core.shader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TiltSpringTest {
    @Test fun visuallySmallMovementAdvancesOnSuccessive144HzFrames() {
        val spring = TiltSpring()
        val delta = 1f / 144f
        val first = spring.advance(0.02f, delta)
        val second = spring.advance(0.02f, delta)
        assertTrue(first > 0f)
        assertTrue(second > first)
        assertTrue(second < 0.015f)
        assertFalse(spring.isSettled(0.02f))

        repeat(144) { spring.advance(0.02f, delta) }
        assertTrue(spring.isSettled(0.02f))
        spring.snapTo(0.02f)
        assertEquals(0.02f, spring.advance(0.02f, delta), 0f)
    }
}
