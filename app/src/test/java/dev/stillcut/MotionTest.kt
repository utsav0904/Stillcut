package dev.stillcut

import org.junit.Assert.*
import org.junit.Test

class MotionTest {
    @Test fun reducedAndOffApplyToEveryTiming() {
        Timing.entries.forEach { timing ->
            assertEquals(timing.ms, Motion.FULL.spec<Float>(timing).durationMillis)
            assertTrue(Motion.REDUCED.spec<Float>(timing).durationMillis in 1..100)
            assertEquals(0, Motion.OFF.spec<Float>(timing).durationMillis)
        }
    }

    @Test fun frameSnapMatchesPagerDefaults() {
        assertEquals(1f, frameSnap.dampingRatio, 0f)
        assertEquals(400f, frameSnap.stiffness, 0f)
        assertEquals(1f, frameSnap.visibilityThreshold)
    }
}
