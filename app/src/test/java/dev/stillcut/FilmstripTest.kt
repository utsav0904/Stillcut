package dev.stillcut

import org.junit.Assert.assertEquals
import org.junit.Test

class FilmstripTest {
    private fun nearest(scroll: Int, count: Int = 20, width: Int = 51, gap: Int = 5, padding: Int = 160): Int =
        (0 until count).minBy { index ->
            distanceFromCenter(index * (width + gap) - scroll, width, -padding, width + padding)
        }

    @Test fun firstLastAndSingleFrame() {
        assertEquals(0, nearest(0))
        assertEquals(19, nearest(19 * 56))
        assertEquals(0, nearest(0, count = 1))
    }

    @Test fun changesAtMidpointInEitherDirection() {
        val offsets = listOf(0, 27, 28, 29, 56, 85, 29, 27, 0)
        assertEquals(listOf(0, 0, 0, 1, 1, 2, 1, 0, 0), offsets.map { nearest(it) })
    }

    @Test fun respectsPaddingAndRoundedPixelSizes() {
        for (padding in listOf(0, 1, 251, 600)) {
            assertEquals(7, nearest(7 * 98, width = 89, gap = 9, padding = padding))
            assertEquals(8, nearest(7 * 98 + 50, width = 89, gap = 9, padding = padding))
        }
        assertEquals(1, distanceFromCenter(0, 89, -100, 190))
    }
}
