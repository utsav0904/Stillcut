package dev.stillcut

import org.junit.Assert.*
import org.junit.Test

class PreferencesTest {
    @Test fun defaultsPreserveFullResolutionAllFrames() {
        val prefs = Preferences()
        assertEquals(TimeRange(), prefs.initialRange(7000))
        assertEquals(Resolution.ORIGINAL, prefs.output.resolution)
        assertTrue(prefs.output.canCopyOriginal)
        assertEquals("Pictures/Stillcut", prefs.output.path)
        assertEquals("Stillcut_123_456.jpg", prefs.output.fileName(123, 456))
        assertFalse(prefs.output.copy(quality = 90).canCopyOriginal)
        assertFalse(prefs.output.copy(format = PhotoFormat.PNG).canCopyOriginal)
        assertFalse(prefs.output.copy(resolution = Resolution.HD).canCopyOriginal)
    }

    @Test fun presetsStayInsideClipAndKeepTheFinalFraction() {
        for (seconds in rangePresets) {
            val settings = Preferences(duration = seconds)
            for (duration in listOf(350L, 1000L, 1750L, 3500L, 5300L, 12000L)) {
                val range = settings.initialRange(duration).selection(duration)!!
                assertEquals(0L, range.startMs)
                assertTrue(range.endMs in 1..duration)
                if (seconds == 0 || duration < seconds * 1000L + 1000) assertEquals(duration, range.endMs)
            }
        }
    }

    @Test fun customIntervalsRespectStartOffsetAndMergeTheLastFraction() {
        val range = TimeRange(1000, 5000, Mode.SECOND, interval = 2).selection(5500)!!
        assertEquals(2L, range.groups)
        assertEquals(0L, range.bucket(2_999_999))
        assertEquals(1L, range.bucket(3_000_000))
        assertEquals(1L, range.bucket(5_499_999))
        assertEquals(2L, range.estimatedFrames(60))
        assertEquals(270L, range.copy(mode = Mode.ALL).estimatedFrames(60))
        assertNull(range.copy(mode = Mode.ALL).estimatedFrames(0))
    }

    @Test fun downscaleFitsBothOrientationsAndNeverEnlarges() {
        assertEquals(1920 to 1080, Resolution.FHD.fit(3840, 2160))
        assertEquals(720 to 1280, Resolution.HD.fit(2160, 3840))
        assertEquals(720 to 720, Resolution.HD.fit(1536, 1536))
        assertEquals(800 to 600, Resolution.UHD.fit(800, 600))
        assertEquals(7680 to 4320, Resolution.ORIGINAL.fit(7680, 4320))
    }

    @Test fun namesStayWithinOnePicturesSubfolder() {
        for (invalid in listOf("", ".", "..", "../other", "Test/temp", "bad\\path", " bad", "a".repeat(41))) {
            assertFalse(invalid, validName(invalid))
        }
        assertTrue(validName("Trip 2026_India-2"))
        val output = ExportOptions(PhotoFormat.WEBP, prefix = "Trip", folder = "Travel")
        assertEquals("Pictures/Travel", output.path)
        assertEquals("Trip_123_456.webp", output.fileName(123, 456))
    }

    @Test fun recommendationControlsChangeOnlyTheIntendedLabels() {
        val range = Selection(0, 2000)
        val soft = Frame(0, .65f, .9f, 0)
        assertFalse(soft.clear)
        assertTrue(soft.copy(rules = AiOptions(sensitivity = Sensitivity.RELAXED)).clear)
        assertFalse(soft.copy(focus = .85f, rules = AiOptions(sensitivity = Sensitivity.STRICT)).clear)
        val dark = soft.copy(focus = .99f, exposure = .1f)
        assertFalse(dark.clear)
        assertTrue(dark.copy(rules = AiOptions(exposure = false)).clear)
        val rules = AiOptions(skipSimilar = false, highlightBest = false)
        val first = soft.copy(focus = .96f, rules = rules)
        val frames = markFrames(listOf(first, first.copy(timeUs = 1_000_000)), range)
        assertTrue(frames.all { it.pick && !it.best })
    }

    @Test fun warnsAboutUncertainLargeAndLowSpaceJobs() {
        val mb = 1024L * 1024
        assertTrue(needsStorageWarning(null, 2048 * mb))
        assertTrue(needsStorageWarning(512 * mb, 2048 * mb))
        assertTrue(needsStorageWarning(100 * mb, 150 * mb))
        assertFalse(needsStorageWarning(100 * mb, 2048 * mb))
    }
}
