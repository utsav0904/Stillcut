package dev.stillcut

import org.junit.Assert.*
import org.junit.Test

class TimeWheelTest {
    @Test fun matchingTimesStayQuietUntilExtraction() {
        for (time in listOf(0L, 1250L)) {
            val range = TimeRange(time, time)
            assertNull(range.editingError(5000))
            assertEquals("Start and end can’t be the same.", range.error(5000))
            assertNull(range.selection(5000))
        }
        assertEquals("End is out of bounds.", TimeRange(0, 6000).editingError(5000))
    }

    @Test fun nextFramesRepeatTheDurationAndStopAtTheClipEnd() {
        assertEquals(TimeRange(2000, 3000), Selection(1000, 2000).nextRange(8000))
        val next = Selection(0, 2000, Mode.SECOND, interval = 2).nextRange(6500)!!
        assertEquals(TimeRange(2000, 4000, Mode.SECOND, interval = 2), next)
        val last = next.selection(6500)!!.nextRange(6500)!!
        assertEquals(TimeRange(4000, 6000, Mode.SECOND, interval = 2), last)
        assertEquals(6500L, last.selection(6500)!!.endMs)
        assertNull(last.selection(6500)!!.nextRange(6500))
        assertEquals(TimeRange(3750, 4100), Selection(1250, 3750).nextRange(4100))
        assertNull(Selection(0, 1000).nextRange(1000))
    }

    @Test fun allFramesIsTheDefaultEvenWithNearDuplicates() {
        val range = Selection(0, 1000)
        val repeated = List(60) { Frame(it * 1_000_000L / 60, .95f, .80f, 3L) }
        val displayed = markFrames(repeated, range)
        assertEquals(60, displayed.size)
        assertEquals(1, displayed.count { it.pick && it.best })
    }

    @Test fun minuteAndSecondWheelsRepeatInBothDirections() {
        for (unit in listOf(TimeUnitPart.MINUTE, TimeUnitPart.SECOND)) {
            val zero = unit.row(0)
            assertEquals(59, unit.value(zero - 1))
            assertEquals(0, unit.value(zero + 60))
            assertEquals(0, unit.value(unit.row(59) + 1))
            assertEquals(59, unit.value(zero + 60 * 300 + 59))
        }
    }

    @Test fun changingOneWheelPreservesOtherDigits() {
        val time = 3_723_500L
        assertEquals(1, TimeUnitPart.HOUR.digit(time))
        assertEquals(2, TimeUnitPart.MINUTE.digit(time))
        assertEquals(3, TimeUnitPart.SECOND.digit(time))
        assertEquals(3_725_000L, TimeUnitPart.SECOND.replace(time, 5))
        assertEquals(3_903_500L, TimeUnitPart.MINUTE.replace(time, 5))
        assertEquals(7_323_500L, TimeUnitPart.HOUR.replace(time, 2))
        assertEquals(60_000L, TimeUnitPart.SECOND.replace(119_000L, 0))
        assertEquals(3_601_000L, TimeUnitPart.MINUTE.replace(7_141_000L, 0))
    }

    @Test fun newRangeUsesOneSecondAndClipsShorterVideos() {
        val range = TimeRange()
        assertEquals(0L, range.startMs)
        assertEquals(1000L, range.endMs)
        assertEquals(1000L, range.selection(60000)!!.endMs)
        assertEquals(400L, range.selection(400)!!.endMs)
        assertEquals(1000L, range.selection(1000)!!.endMs)
        assertEquals(1300L, range.selection(1300)!!.endMs)
    }

    @Test fun invalidInputCannotReachTheDecoder() {
        val invalid = listOf(
            TimeRange(0, 0) to "same",
            TimeRange(1000, 1000) to "same",
            TimeRange(4000, 2000) to "before",
            TimeRange(5500, 2000) to "Start is out",
            TimeRange(7000, 2000) to "Start is out",
            TimeRange(0, 6000) to "End is out",
            TimeRange(0, 5501) to "End is out",
            TimeRange(-1, 5000) to "Start is out"
        )
        for ((range, message) in invalid) {
            assertTrue(range.error(5500)!!.contains(message))
            assertNull(range.selection(5500))
        }
        val editing = TimeRange().change(true, 3000)
        assertEquals(1000L, editing.endMs)
        assertEquals(Selection(3000, 4000), editing.change(false, 4000).selection(5500))
    }

    @Test fun lastFractionIsIncludedInLastSelectedSecondOnly() {
        val tail = TimeRange(4000, 5000).selection(5500)!!
        assertEquals(5500L, tail.endMs)
        assertEquals(0L, tail.bucket(5_499_999))
        assertEquals(1L, tail.seconds)
        assertEquals(2L, TimeRange(3000, 5000).selection(5500)!!.seconds)
        assertEquals(4000L, TimeRange(3000, 4000).selection(5500)!!.endMs)
        assertEquals(5250L, TimeRange(3000, 5250).selection(5500)!!.endMs)
        assertEquals(5000L, TimeRange(4000, 5000).selection(6000)!!.endMs)
        assertEquals(60_320L, TimeRange(59000, 60000).selection(60320)!!.endMs)
    }
}
