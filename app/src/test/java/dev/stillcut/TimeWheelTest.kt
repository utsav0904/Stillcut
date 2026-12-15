package dev.stillcut

import org.junit.Assert.*
import org.junit.Test

class TimeWheelTest {
    @Test fun allFramesIsTheDefaultEvenWithNearDuplicates() {
        val range = Selection(0, 1000)
        val repeated = List(60) { Frame(it * 1_000_000L / 60, .95f, .80f, 3L) }
        val displayed = markFrames(repeated, range)
        assertEquals(60, displayed.size)
        assertEquals(1, displayed.count { it.pick && it.best })
    }

    @Test fun wheelsRespectTheMinuteAndHourBoundaries() {
        val bounds = 0L..7_260_000L
        val time = 3_723_500L
        val hours = wheelValues(time, 3_600_000, bounds)
        val minutes = wheelValues(time, 60_000, bounds)
        val seconds = wheelValues(time, 1_000, bounds)
        assertEquals(1, hours.current)
        assertEquals(2, minutes.current % 60)
        assertEquals(3, seconds.current % 60)
        assertEquals(3_725_000L, seconds.time(5, time, bounds))
        assertEquals(3_903_500L, minutes.time(5, time, bounds))
        assertEquals(bounds.last, hours.time(2, time, bounds))
    }

    @Test fun endCannotCrossStartAndStartCannotCrossEnd() {
        val end = wheelValues(6000, 1000, 2001L..6000L)
        assertEquals(3, end.first)
        assertEquals(6, end.last)
        val start = wheelValues(0, 1000, 0L..5999L)
        assertEquals(0, start.first)
        assertEquals(5, start.last)
    }

    @Test fun subsecondSelectionsRemainRepresentable() {
        val end = wheelValues(400, 1000, 1L..400L)
        assertEquals(0, end.current)
        assertEquals(0, end.first)
        assertEquals(0, end.last)
    }
}
