package dev.stillcut

/** An edit may cross the other endpoint. Only a validated selection reaches the decoder. */
data class TimeRange(
    val startMs: Long = 0,
    val endMs: Long = 1000,
    val mode: Mode = Mode.ALL,
    val interval: Int = 1,
) {
    fun change(start: Boolean, time: Long) =
        if (start) copy(startMs = time) else copy(endMs = time)

    // The wheels can pass through the same instant while the user adjusts a range.
    fun editingError(duration: Long) = if (startMs == endMs) null else error(duration)

    fun error(duration: Long): String? = when {
        startMs == endMs -> "Start and end can’t be the same."
        startMs !in 0 until duration -> "Start is out of bounds."
        endMs !in 0..duration && !(duration < 1000 && endMs == 1000L) -> "End is out of bounds."
        startMs > endMs -> "Start must be before end."
        else -> null
    }

    fun selection(duration: Long): Selection? {
        if (error(duration) != null) return null
        // A wheel ending at the last whole second includes the fraction after it.
        // A subsecond clip fits entirely in the initial 00:00–00:01 window.
        val includeTail = endMs % 1000 == 0L && duration - endMs in 1..999L
        val actualEnd = if (includeTail) duration else minOf(endMs, duration)
        return Selection(startMs, actualEnd, mode, mergeTail = includeTail, interval = interval)
    }
}

/** Advance from the exclusive decoder boundary, including for millisecond selections. */
fun Selection.nextRange(duration: Long): TimeRange? {
    if (endMs >= duration) return null
    return TimeRange(endMs, endMs + minOf(length, duration - endMs), mode, interval)
}

enum class TimeUnitPart(val millis: Long, val label: String, val shortLabel: String) {
    HOUR(3_600_000, "hours", "hr"),
    MINUTE(60_000, "minutes", "min"),
    SECOND(1000, "seconds", "sec");

    val loops get() = this != HOUR

    fun digit(ms: Long): Int {
        val value = (ms / millis).toInt()
        return if (loops) value % 60 else value
    }

    fun replace(ms: Long, value: Int): Long {
        val base = if (this == SECOND) ms - ms % 1000 else ms
        return base + (value - digit(ms)) * millis
    }

    // Keep the list well away from its ends without allocating any repeated rows.
    fun row(value: Int) = if (loops) 60 * 5000 + value else value
    fun value(row: Int) = if (loops) row % 60 else row
}

/** Plain seconds or a clock value. Reject overflow and ambiguous clock components. */
internal fun parseTime(input: String): Long? {
    val parts = input.trim().replace(',', '.').split(':')
    if (parts.size !in 1..3) return null
    val tail = parts.last()
    if (tail.isEmpty() || tail.count { it == '.' } > 1 || tail.any { it !in '0'..'9' && it != '.' }) return null
    val seconds = tail.toDoubleOrNull()?.takeIf { it.isFinite() } ?: return null
    if (parts.size > 1 && seconds >= 60) return null
    val prefix = parts.dropLast(1).map { part ->
        if (part.isEmpty() || part.any { !it.isDigit() }) return null
        part.toIntOrNull() ?: return null
    }
    if (prefix.size == 2 && prefix.last() >= 60) return null
    val ms = (prefix.fold(0L) { total, n -> total * 60 + n } * 60 + seconds) * 1000
    return if (ms < Long.MAX_VALUE.toDouble()) kotlin.math.round(ms).toLong() else null
}
