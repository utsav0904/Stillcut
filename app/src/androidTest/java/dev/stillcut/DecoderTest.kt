package dev.stillcut

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class DecoderTest {
    private val runner = InstrumentationRegistry.getInstrumentation()
    private val app = runner.targetContext
    private val scratch = File(app.cacheDir, "decoder-test")
    @Before fun setup() { scratch.mkdirs() }
    @After fun cleanup() { scratch.deleteRecursively() }

    private fun fixture(name: String): Clip {
        val file = File(scratch, name)
        runner.context.assets.open(name).use { input ->
            file.outputStream().use { output -> input.copyTo(output) }
        }
        return app.readClip(Uri.fromFile(file))
    }

    @Test fun exactTimestampsRespectHalfOpenRange() = runBlocking {
        val video = fixture("focus.mp4")
        val frames = app.extract(video, Selection(250, 2250, Mode.ALL), scratch) { _, _ -> }
        assertEquals(24, frames.size)
        assertEquals(250000L, frames.first().timeUs)
        assertTrue(frames.last().timeUs < 2250000L)
        assertEquals(24, frames.map { it.timeUs }.toSet().size)
        assertTrue(frames.all { scratch.thumb(it.timeUs).length() > 0 })
        val preview = app.readFrame(video, scratch, frames[9].timeUs)
        assertEquals(320, preview.width)
        assertEquals(180, preview.height)
    }

    @Test fun partialLastSecondIsDecodedThroughTheActualEnd() = runBlocking {
        val clip = fixture("focus.mp4").copy(duration = 2500)
        val selection = TimeRange(1000, 2000).selection(clip.duration)!!
        val frames = app.extract(clip, selection, scratch) { _, _ -> }
        assertEquals(18, frames.size)
        assertEquals(6, frames.count { it.timeUs >= 2_000_000L })
        assertTrue(frames.all { it.timeUs in 1_000_000L until 2_500_000L })
        val picks = app.extract(clip, selection.copy(mode = Mode.SECOND), scratch) { _, _ -> }
        assertEquals(1, picks.size)
    }

    @Test fun intervalWithoutAiKeepsTheFirstFrameOfEachWindow() = runBlocking {
        val clip = fixture("focus.mp4")
        val range = Selection(0, 3000, Mode.SECOND, interval = 2)
        val frames = app.extract(clip, range, scratch, AiOptions(enabled = false)) { _, _ -> }
        assertEquals(listOf(0L, 2_000_000L), frames.map { it.timeUs })
        assertTrue(frames.none { it.pick || it.best || it.clear })
    }

    @Test fun rotationAndPerSecondFocus() = runBlocking {
        val video = fixture("rotated.mp4")
        val frames = app.extract(video, Selection(0, video.duration, Mode.SECOND), scratch) { _, _ -> }
        assertEquals(3, frames.size)
        assertFalse(frames[1].clear)
        assertFalse(frames[1].pick)
        assertTrue("No sharp pick in $frames", frames.any { it.best })
        assertTrue(frames.first().timeUs < 500000L)
        assertTrue(frames.last().timeUs >= 2500000L)
        val bitmap = app.readFrame(video, scratch, frames.last().timeUs)
        assertEquals(180, bitmap.width)
        assertEquals(320, bitmap.height)
    }

    private fun checkUhd(fps: Int) = runBlocking {
        val clip = fixture("uhd$fps.mp4")
        val range = Selection(0, 1000)
        assertEquals(Mode.ALL, range.mode)
        val frames = app.extract(clip, range, scratch) { _, _ -> }
        assertEquals(fps, frames.size)
        assertEquals(fps, frames.distinctBy { it.timeUs }.size)
        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        for (frame in frames) {
            android.graphics.BitmapFactory.decodeFile(scratch.full(frame.timeUs).absolutePath, bounds)
            assertEquals(3840, bounds.outWidth)
            assertEquals(2160, bounds.outHeight)
        }
        // The viewer must obtain a full frame without the clip or the thumbnail.
        File(clip.uri.path!!).delete()
        val us = frames[fps / 2].timeUs
        scratch.thumb(us).delete()
        val bitmap = app.readFrame(clip, scratch, us)
        assertEquals(3840, bitmap.width)
        assertEquals(2160, bitmap.height)
        bitmap.recycle()
    }

    @Test fun uhd30() = checkUhd(30)
    @Test fun uhd60() = checkUhd(60)
}
