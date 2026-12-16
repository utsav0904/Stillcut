package dev.stillcut

import kotlin.math.abs

// LazyRow offsets include a negative viewport start when the first frame is centered.
// Compare doubled centers to keep half-pixel positions exact at every display density.
internal fun distanceFromCenter(offset: Int, width: Int, start: Int, end: Int): Int =
    abs(2 * offset + width - start - end)
