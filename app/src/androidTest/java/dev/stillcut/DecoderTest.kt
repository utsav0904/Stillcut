package dev.stillcut

import android.app.Application
import android.net.Uri
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class DecoderTest {
    private val runner = InstrumentationRegistry.getInstrumentation()
    private val app = runner.targetContext
    private val scratch = File(app.cacheDir, "decoder-test")
    private lateinit var session: PreviewStore
    @Before fun setup() {
        scratch.mkdirs()
        session = PreviewStore(scratch)
    }
    @After fun cleanup() {
        session.close()
        scratch.deleteRecursively()
    }

    private fun fixture(name: String): Clip {
        val file = File(scratch, name)
        runner.context.assets.open(name).use { input ->
            file.outputStream().use { output -> input.copyTo(output) }
        }
        return app.readClip(Uri.fromFile(file))
    }

    @Test fun leavingResultsAndClearingStudioReleaseTheActiveInterval() = runBlocking {
        val video = fixture("focus.mp4")
        withContext(Dispatchers.Main) {
            val owner = object : ViewModelStoreOwner { override val viewModelStore = ViewModelStore() }
            val factory = ViewModelProvider.AndroidViewModelFactory(app.applicationContext as Application)
            val studio = ViewModelProvider(owner, factory)[Studio::class.java]
            suspend fun awaitScreen(target: Screen) {
                withTimeout(30_000) {
                    while (studio.screen != target) delay(20)
                }
            }
            try {
                studio.open(video.uri)
                awaitScreen(Screen.PLAYER)
                studio.runExtraction()
                awaitScreen(Screen.GRID)
                val first = checkNotNull(studio.previews)
                studio.back()
                assertTrue(studio.confirmDiscard)
                assertTrue(first.isOpen)
                studio.discard()
                assertFalse(first.isOpen)
                assertNull(studio.previews)
                assertTrue(studio.frames.isEmpty())
                studio.runExtraction()
                awaitScreen(Screen.GRID)
                val second = checkNotNull(studio.previews)
                studio.nextFrames()
                studio.back()
                assertEquals(Screen.GRID, studio.screen)
                assertSame(second, studio.previews)
                assertTrue(second.isOpen)
                studio.nextFrames()
                assertTrue(second.isOpen)
                awaitScreen(Screen.GRID)
                assertFalse(second.isOpen)
                val last = checkNotNull(studio.previews)
                owner.viewModelStore.clear()
                assertFalse(last.isOpen)
                assertNull(studio.previews)
                assertTrue(studio.frames.isEmpty())
                assertTrue(studio.timeline.isEmpty())
            } finally { owner.viewModelStore.clear() }
        }
    }

    @Test fun exactTimestampsRespectHalfOpenRange() = runBlocking {
        val video = fixture("focus.mp4")
        val frames = app.extract(video, Selection(250, 2250, Mode.ALL), session) { _, _ -> }
        assertEquals(24, frames.size)
        assertEquals(250000L, frames.first().timeUs)
        assertTrue(frames.last().timeUs < 2250000L)
        assertEquals(24, frames.map { it.timeUs }.toSet().size)
        assertTrue(frames.all { session.open(it.timeUs, thumbnail = true).use { stream -> stream.available() > 0 } })
        assertTrue(frames.any { it.pick })
        assertTrue(frames.filter { it.timeUs in 500000L until 2_000_000L }.none { it.pick })
        val preview = session.readFrame(frames[9].timeUs)
        assertEquals(320, preview.width)
        assertEquals(180, preview.height)
    }

    @Test fun partialLastSecondIsDecodedThroughTheActualEnd() = runBlocking {
        val clip = fixture("focus.mp4").copy(duration = 2500)
        val selection = TimeRange(1000, 2000).selection(clip.duration)!!
        val frames = app.extract(clip, selection, session) { _, _ -> }
        assertEquals(18, frames.size)
        assertEquals(6, frames.count { it.timeUs >= 2_000_000L })
        assertTrue(frames.all { it.timeUs in 1_000_000L until 2_500_000L })
        session.close()
        session = PreviewStore(scratch)
        val picks = app.extract(clip, selection.copy(mode = Mode.SECOND), session) { _, _ -> }
        assertEquals(1, picks.size)
    }

    @Test fun intervalWithoutAiKeepsTheFirstFrameOfEachWindow() = runBlocking {
        val clip = fixture("focus.mp4")
        val range = Selection(0, 3000, Mode.SECOND, interval = 2)
        val frames = app.extract(clip, range, session, AiOptions(enabled = false)) { _, _ -> }
        assertEquals(listOf(0L, 2_000_000L), frames.map { it.timeUs })
        assertTrue(frames.none { it.pick || it.best || it.clear })
    }

    @Test fun rotationAndPerSecondFocus() = runBlocking {
        val video = fixture("rotated.mp4")
        val frames = app.extract(video, Selection(0, video.duration, Mode.SECOND), session) { _, _ -> }
        assertEquals(3, frames.size)
        assertFalse(frames[1].clear)
        assertFalse(frames[1].pick)
        assertTrue("No sharp pick in $frames", frames.any { it.best })
        assertTrue(frames.first().timeUs < 500000L)
        assertTrue(frames.last().timeUs >= 2500000L)
        val bitmap = session.readFrame(frames.last().timeUs)
        assertEquals(180, bitmap.width)
        assertEquals(320, bitmap.height)
    }

    private fun checkUhd(fps: Int) = runBlocking {
        val clip = fixture("uhd$fps.mp4")
        val range = Selection(0, 1000)
        assertEquals(Mode.ALL, range.mode)
        val frames = app.extract(clip, range, session) { _, _ -> }
        assertEquals(fps, frames.size)
        assertEquals(fps, frames.distinctBy { it.timeUs }.size)
        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        for (frame in frames) {
            session.open(frame.timeUs).use { android.graphics.BitmapFactory.decodeStream(it, null, bounds) }
            assertEquals(3840, bounds.outWidth)
            assertEquals(2160, bounds.outHeight)
        }
        // The viewer must obtain a full frame without the clip or the thumbnail.
        File(clip.uri.path!!).delete()
        val us = frames[fps / 2].timeUs
        assertTrue(scratch.listFiles()!!.isEmpty())
        val bitmap = session.readFrame(us)
        assertEquals(3840, bitmap.width)
        assertEquals(2160, bitmap.height)
        bitmap.recycle()
    }

    @Test fun uhd30() = checkUhd(30)
    @Test fun uhd60() = checkUhd(60)

    @Test fun lightweightStorageRetainsOriginalExportAndCompletesProgress() = runBlocking {
        val clip = fixture("uhd30.mp4")
        session.close()
        session = PreviewStore(scratch, lightweight = true)
        var progress = 0f
        val results = app.extract(clip, Selection(0, 100), session) { fraction, _ ->
            assertTrue(fraction >= progress)
            progress = fraction
        }
        assertEquals(1f, progress, 0f)
        assertEquals(results.size, session.count)
        val us = results.first().timeUs
        val preview = session.readFrame(us)
        assertEquals(1280, preview.width)
        preview.recycle()
        val output = java.io.ByteArrayOutputStream()
        app.writeExport(clip, session, us, ExportOptions(), output)
        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeByteArray(output.toByteArray(), 0, output.size(), bounds)
        assertEquals(3840, bounds.outWidth)
        assertEquals(2160, bounds.outHeight)
    }

    @Test fun hdrTransferDetectionDistinguishesSdrHlgAndPq() {
        val format = android.media.MediaFormat()
        assertFalse(format.hdrTransfer())
        for (transfer in listOf(android.media.MediaFormat.COLOR_TRANSFER_HLG,
            android.media.MediaFormat.COLOR_TRANSFER_ST2084)) {
            format.setInteger(android.media.MediaFormat.KEY_COLOR_TRANSFER, transfer)
            assertTrue(format.hdrTransfer())
        }
        format.setInteger(android.media.MediaFormat.KEY_COLOR_TRANSFER, android.media.MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
        assertFalse(format.hdrTransfer())
    }

    @Test fun missingSourceFallsBackOnlyWhenCachedPhotoExists() = runBlocking {
        val video = fixture("focus.mp4")
        val frame = app.extract(video, Selection(0, 120), session) { _, _ -> }.first()
        File(video.uri.path!!).delete()
        val output = java.io.ByteArrayOutputStream()
        try {
            app.writeExport(video, session, frame.timeUs, ExportOptions(format = PhotoFormat.PNG), output)
            fail("Expected a missing source")
        } catch (_: ExtractionFailure.Source) {
            assertEquals(0, output.size())
        }
        app.writeExport(video, session, frame.timeUs, ExportOptions(), output)
        assertTrue(output.size() > 0)
    }

    @Test fun corruptSourceDoesNotCreateAPreview() {
        val bad = File(scratch, "bad.mp4").apply { writeBytes(ByteArray(256)) }
        assertThrows(Exception::class.java) { app.readClip(Uri.fromFile(bad)) }
        assertEquals(0, session.count)
    }

    @Test fun repeatedVideoOpenAfterCancellationKeepsLatestClip() = runBlocking {
        val first = fixture("focus.mp4")
        val second = fixture("rotated.mp4")
        withContext(Dispatchers.Main) {
            val studio = Studio(app.applicationContext as Application)
            try {
                studio.open(first.uri)
                studio.back()
                studio.open(second.uri)
                withTimeout(15000) { while (studio.loading) delay(10) }
                assertEquals(second.uri, studio.clip?.uri)
                assertEquals(Screen.PLAYER, studio.screen)
            } finally { studio.back() }
        }
    }

    // Device-specific diagnostic measurements. No fixed timing thresholds across devices.
    @Test fun measureUhdExtractionAndBrowsing() = runBlocking {
        val clip = fixture("uhd30.mp4")
        for (light in listOf(false, true)) {
            session.close()
            session = PreviewStore(scratch, light)
            val before = android.os.Debug.getNativeHeapAllocatedSize()
            var peak = before
            val start = System.nanoTime()
            val photos = app.extract(clip, Selection(0, 1000), session) { _, _ ->
                peak = maxOf(peak, android.os.Debug.getNativeHeapAllocatedSize())
            }
            val grid = System.nanoTime()
            assertEquals(30, photos.size)
            assertEquals(photos.size, photos.distinctBy { it.timeUs }.size)
            assertEquals(photos.size, session.count)
            for (frame in photos) session.thumbnails.load(session, frame.timeUs)
            val viewer = System.nanoTime()
            photos.take(5).forEach { session.readFrame(it.timeUs).recycle() }
            val end = System.nanoTime()
            android.util.Log.i("StillcutBench", "light=$light extractMs=${(grid-start)/1000000} " +
                "gridMs=${(viewer-grid)/1000000} viewerMs=${(end-viewer)/1000000} " +
                "previewBytes=${session.bytes} nativeGrowth=${peak-before}")
        }
    }
}
