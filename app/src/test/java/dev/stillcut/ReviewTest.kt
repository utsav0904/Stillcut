package dev.stillcut

import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class ReviewTest {
    @Test fun lightweightHeadroomIsBoundedByPreviewDimensions() {
        val uhd = 3840 * 2160 * 4
        assertEquals(RESERVE + uhd, requiredHeadroom(uhd, false))
        assertEquals(RESERVE + 1280 * 1280 * 4, requiredHeadroom(uhd, true))
    }

    @Test fun exactTimeAcceptsClockAndDecimalFormats() {
        assertEquals(3_723_045L, parseTime("1:02:03.045"))
        assertEquals(62_500L, parseTime("01:02,5"))
        assertEquals(62_500L, parseTime("62.5"))
        assertEquals(0L, parseTime("00:00"))
        for (bad in listOf("1:60", "1:60:00", "-1", "1::1", "NaN", "1e8", ".", ""))
            assertNull(bad, parseTime(bad))
    }

    @Test fun repeatedTimestampsCannotOverwriteExistingFrames() {
        val dir = Files.createTempDirectory("stillcut-pts").toFile()
        try {
            PreviewStore(dir).use { store ->
                store.write(42, { it.write(3) }, { it.write(4) })
                assertThrows(java.io.IOException::class.java) {
                    store.write(42, { it.write(5) }, { it.write(6) })
                }
                assertEquals(3, store.open(42).read())
            }
        } finally { dir.deleteRecursively() }
    }

    @Test fun irregularPresentationTimesStayInRelativeIntervals() {
        val range = Selection(100, 2600, Mode.SECOND)
        val times = listOf(100000L, 120000L, 1099999L, 1100000L, 2099000L, 2500000L)
        assertEquals(listOf(0L, 0L, 0L, 1L, 1L, 2L), times.map(range::bucket))
    }

    @Test fun budgetFailureDoesNotPublishAnIncompleteEntry() {
        val dir = Files.createTempDirectory("stillcut-budget").toFile()
        try {
            PreviewStore(dir, budgetMb = 1).use { store ->
                store.write(1, { it.write(1) }, { it.write(2) })
                assertThrows(ExtractionFailure.Budget::class.java) {
                    store.write(2, { it.write(ByteArray(1024 * 1024)) }, { it.write(1) })
                }
                assertEquals(1, store.count)
                assertEquals(2L, store.bytes)
                assertEquals(1, store.open(1).read())
            }
        } finally { dir.deleteRecursively() }
    }

    @Test fun chooseDistinctRunnerUpWhileKeepingOtherFrames() {
        val winner = Frame(0, .99f, .95f, 0L)
        val similar = winner.copy(timeUs = 1_000_000, focus = .95f)
        val alternate = winner.copy(timeUs = 1_500_000, focus = .85f, signature = -1L)
        val ranked = markFrames(listOf(winner, similar, alternate), Selection(0, 2000))
        assertEquals(listOf(true, false, true), ranked.map { it.pick })
        assertTrue(ranked.first().best)
    }

    @Test fun sceneDetectionCanSeparateTwoShotsWithinOneSecond() {
        val a = Frame(0, .95f, .9f, 0, rules = AiOptions(scenes = true))
        val b = a.copy(timeUs = 300_000, signature = -1L)
        assertEquals(2, markFrames(listOf(a,b), Selection(0, 1000)).count { it.pick })
    }

    @Test fun sourceNamesCannotIntroduceFolderComponents() {
        val o = ExportOptions(naming = Naming.SOURCE)
        assertEquals("Trip_42us.jpg", o.nameFor("../Trip.mp4", 42, 1, 111))
        assertEquals("Stillcut_00007_111.jpg", o.copy(naming = Naming.NUMBER).nameFor("x", 42, 7, 111))
    }
}
