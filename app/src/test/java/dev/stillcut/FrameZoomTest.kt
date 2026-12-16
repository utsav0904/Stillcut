package dev.stillcut

import org.junit.Assert.assertEquals
import org.junit.Test

class FrameZoomTest {
    @Test fun keepsTappedDetailUnderFinger() {
        val zoom = FrameZoom().doubleTap(600, 600, 1200, 1200, 80f, -100f)
        assertEquals(FrameZoom(2f, -80f, 100f), zoom)
        assertEquals(FrameZoom(), zoom.doubleTap(600, 600, 1200, 1200, 0f, 0f))
        val pinch = zoom.transform(600, 600, 1200, 1200, 2f, 80f, -100f, 20f, -30f)
        assertEquals(FrameZoom(4f, -220f, 270f), pinch)
    }

    @Test fun clampsLandscapeFrameAndCentersLetterboxedAxis() {
        val zoom = FrameZoom().transform(400, 800, 1600, 900, 3f, 0f, 0f, 900f, -500f)
        assertEquals(FrameZoom(3f, 400f, 0f), zoom)
    }

    @Test fun clampsPortraitFrameAndCentersLetterboxedAxis() {
        val zoom = FrameZoom().transform(800, 400, 900, 1600, 3f, 0f, 0f, 900f, -500f)
        assertEquals(FrameZoom(3f, 0f, -400f), zoom)
    }

    @Test fun limitsMagnificationAndResetsPanAtFit() {
        val zoom = FrameZoom().transform(400, 800, 1600, 900, 16f, 0f, 0f, -2000f, 1500f)
        assertEquals(FrameZoom(8f, -1400f, 500f), zoom)
        assertEquals(FrameZoom(), zoom.transform(400, 800, 1600, 900, .05f, 10f, 50f))
    }
}
