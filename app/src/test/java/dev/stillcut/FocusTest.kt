package dev.stillcut

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer

class FocusTest {
    private val model = FocusModel(File("src/main/assets/focus.bin").readBytes())

    @Test fun flatTilesAreRejected() {
        for (level in listOf(0, 16, 80, 128, 200, 255))
            assertEquals(0f, model.predict(IntArray(1600) { level }), .001f)
    }

    @Test fun sharpCenteredSubjectIsDetectedEvenWithPaddedRowsAndCropOffset() {
        val width = 960
        val height = 540
        val stride = 1008
        val base = 3 * stride + 7
        val bytes = ByteArray(base + stride * height) { 125 }
        val sampler = FocusSampler(model)
        val plane = ByteBuffer.wrap(bytes)
        assertEquals(0f, sampler.score(plane, base, stride, width, height), .0001f)
        // The old 4×4 grid missed this entire subject.
        for (y in 215 until 325) for (x in 390 until 570) {
            bytes[base + y * stride + x] = (if ((x / 8 + y / 8) % 2 == 0) 48 else 208).toByte()
        }
        val focus = sampler.score(plane, base, stride, width, height)
        val result = markFrames(listOf(Frame(0, focus, .9f, 0)), Selection(0, 1000))
        assertTrue("Center detail scored $focus", result.single().best)
    }

    @Test fun everySecondUsesRelativeBucketsAndIncludesPartialLastSecond() {
        val samples = listOf(
            Frame(500_000, .81f, .60f, 0), Frame(1_499_999, .94f, .92f, -1),
            Frame(1_500_000, .2f, 1f, 2), Frame(2_500_000, .99f, .99f, 0)
        )
        val result = markFrames(samples, Selection(500, 2600, Mode.SECOND))
        assertEquals(listOf(1_499_999L, 1_500_000L, 2_500_000L), result.map { it.timeUs })
        assertEquals(listOf(true, false, true), result.map { it.pick })
        assertTrue(result.last().best)
        assertEquals(1, result.count { it.best })
    }

    @Test fun duplicatesStayBrowsableAndOnlyTheBetterCopyGetsAnAiPick() {
        val samples = listOf(Frame(0, .85f, .99f, 5), Frame(200_000, .1f, .9f, 5),
            Frame(1_000_000, .95f, .99f, 7))
        val result = markFrames(samples, Selection(0, 2000, Mode.ALL))
        assertEquals(samples.map { it.timeUs }, result.map { it.timeUs })
        assertEquals(listOf(false, false, true), result.map { it.pick })
        assertTrue(result.last().best)
    }

    @Test fun noForcedWinnerOnBlurryOrUnderexposedClips() {
        val frames = listOf(Frame(0, .40f, .90f, 0), Frame(1_000_000, .99f, .10f, 0))
        assertTrue(markFrames(frames, Selection(0, 2000)).none { it.pick || it.best })
    }

    @Test fun readableTimeAtHourBoundary() {
        assertEquals("59:59.999", clock(3599999, true))
        assertEquals("1:00:00.001", clock(3600001, true))
    }
}
