package dev.stillcut

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln1p
import kotlin.math.sqrt

/** A single-threaded 18 → 16 → 8 → 1 MLP. See model/train.py for feature order and training. */
class FocusModel(weights: ByteArray) {
    private val data = ByteBuffer.wrap(weights).order(ByteOrder.LITTLE_ENDIAN)
    init { require(data.int == 0x31464353) }
    private fun floats(n: Int) = FloatArray(n) { data.float }
    private val mean = floats(18)
    private val scale = floats(18)
    private val hidden1 = Layer(18, 16)
    private val hidden2 = Layer(16, 8)
    private val output = Layer(8, 1)
    private val input = FloatArray(18)

    private inner class Layer(columns: Int, rows: Int) {
        private val w = floats(columns * rows)
        private val b = floats(rows)
        private val y = FloatArray(rows)
        fun forward(x: FloatArray): FloatArray {
            var k = 0
            for (i in y.indices) {
                var sum = b[i]
                for (v in x) sum += w[k++] * v
                y[i] = if (y.size == 1) sum else maxOf(0f, sum)
            }
            return y
        }
    }

    /** The pixels in a tile are contiguous, native-size luminance samples, 40 by 40. */
    fun predict(p: IntArray): Float {
        var i = 0
        for (d in STEPS) {
            var gs = 0; var ls = 0
            var gg = 0; var ll = 0
            var gm = 0; var lm = 0
            val dy = 40 * d
            for (row in 4..35) for (column in 4..35) {
                val j = row * 40 + column
                val c = p[j]
                val g = abs(c - p[j + d]) + abs(c - p[j + dy])
                val l = abs(c * 4 - p[j - d] - p[j + d] - p[j - dy] - p[j + dy])
                gs += g; gg += g * g; gm = maxOf(g, gm)
                ls += l; ll += l * l; lm = maxOf(l, lm)
            }
            input[i++] = gs / 1024f
            input[i++] = sqrt(gg / 1024f)
            input[i++] = gm.toFloat()
            input[i++] = ls / 1024f
            input[i++] = sqrt(ll / 1024f)
            input[i++] = lm.toFloat()
        }
        // Flat/empty patches are outside the classifier's training distribution.
        if (input[14] < 36 || input[13] < 7) return 0f
        for (n in input.indices) input[n] = (ln1p(input[n]) - mean[n]) / scale[n]
        val logit = output.forward(hidden2.forward(hidden1.forward(input)))[0]
        return 1f / (1f + exp(-logit))
    }

    companion object { private val STEPS = intArrayOf(1, 2, 4) }
}

/** Reuse buffers for the lifetime of an extraction. Never resize the video or exported image. */
internal class FocusSampler(private val model: FocusModel, private val center: Boolean = false) {
    private val patch = IntArray(40 * 40)
    private val row = ByteArray(80)
    private val next = ByteArray(80)
    private val scores = FloatArray(25)
    private val centerScores = FloatArray(9)

    fun score(y: ByteBuffer, base: Int, stride: Int, width: Int, height: Int): Float {
        val native = sample(y, base, stride, width, height, 1)
        // Large, clean edges can look soft to a classifier trained on 40-pixel crops.
        // Discount the second scale so native detail wins. Skip it if it cannot improve the score.
        if (native >= .90f || minOf(width, height) < 480) return native
        return maxOf(native, .90f * sample(y, base, stride, width, height, 2))
    }

    private fun sample(y: ByteBuffer, base: Int, stride: Int, w: Int, h: Int, step: Int): Float {
        val size = 40 * step
        for (i in scores.indices) {
            // Preserve the original 4×4 coverage and fill its blind spot around the subject.
            val cx = if (i < 16) (2 * (i % 4) + 1) * w / 8 else (7 + (i - 16) % 3) * w / 16
            val cy = if (i < 16) (2 * (i / 4) + 1) * h / 8 else (7 + (i - 16) / 3) * h / 16
            val x0 = (cx - size / 2).coerceIn(0, w - size)
            val y0 = (cy - size / 2).coerceIn(0, h - size)
            for (r in 0 until 40) {
                val offset = base + (y0 + r * step) * stride + x0
                y.position(offset)
                y.get(row, 0, size)
                if (step == 1) {
                    for (j in 0 until 40) patch[r * 40 + j] = row[j].toInt() and 255
                } else {
                    y.position(offset + stride)
                    y.get(next)
                    for (j in 0 until 40) {
                        val x = j * 2
                        patch[r * 40 + j] = ((row[x].toInt() and 255) + (row[x + 1].toInt() and 255) +
                            (next[x].toInt() and 255) + (next[x + 1].toInt() and 255)) / 4
                    }
                }
            }
            scores[i] = model.predict(patch)
        }
        val subject = if (center) {
            scores.copyInto(centerScores, startIndex = 16)
            centerScores.sort()
            (centerScores[6] + centerScores[7] + centerScores[8]) / 3
        } else 0f
        scores.sort()
        if (center) return .65f * subject + .35f * (scores[24] + scores[23] + scores[22] + scores[21]) / 4
        return (scores[24] + scores[23] + scores[22] + scores[21]) / 4
    }
}

enum class Mode { ALL, SECOND }

data class Selection(
    val startMs: Long, val endMs: Long, val mode: Mode = Mode.ALL,
    private val mergeTail: Boolean = false,
    val interval: Int = 1,
) {
    init { require(startMs >= 0 && endMs > startMs && interval in 1..60) }
    val length get() = endMs - startMs
    private val selectedLength get() = if (mergeTail) length - endMs % 1000 else length
    val seconds get() = (selectedLength + 999) / 1000
    private val step get() = if (mode == Mode.ALL) 1 else interval
    val groups get() = (seconds + step - 1) / step
    fun bucket(timeUs: Long) = ((timeUs - startMs * 1000) / (step * 1_000_000L)).coerceAtMost(groups - 1)

    fun estimatedFrames(fps: Int): Long? = when {
        mode == Mode.SECOND -> groups
        fps <= 0 -> null
        else -> (length * fps + 999) / 1000
    }
}

data class Frame(
    val timeUs: Long,
    val focus: Float,
    val exposure: Float,
    val signature: Long,
    val pick: Boolean = false,
    val best: Boolean = false,
    val rules: AiOptions = AiOptions(),
    val luminance: Float = .5f,
    val directionalBlur: Boolean = false,
) {
    val clear get() = rules.enabled && focus >= rules.sensitivity.threshold && (!rules.exposure || exposure >= .35f)
    val quality get() = if (rules.exposure) focus * (.78f + .22f * exposure) else focus
}

/** Rank one representative per interval, suppressing visually similar neighboring picks. */
fun markFrames(frames: List<Frame>, range: Selection): List<Frame> {
    if (frames.isEmpty()) return frames
    val all = range.mode == Mode.ALL
    val scenes = all && frames.first().rules.scenes
    val groups = LinkedHashMap<Long, MutableList<Frame>>()
    var scene = 0L
    var previous: Frame? = null
    for (frame in frames) {
        val last = previous
        if (scenes && last != null && (java.lang.Long.bitCount(last.signature xor frame.signature) > 25 ||
                    abs(last.luminance - frame.luminance) > .32f)) scene++
        val key = if (scenes) scene else range.bucket(frame.timeUs)
        val group = groups.getOrPut(key) { ArrayList() }
        if (!all || frame.clear) group.add(frame)
        previous = frame
    }
    val order = compareByDescending<Frame> { it.clear }.thenByDescending { it.quality }
    val winners = if (all) emptyList() else groups.values.mapNotNull { it.minWithOrNull(order) }
    val chosen = HashSet<Long>()
    var best: Long? = null
    val windows = HashMap<Long, MutableList<Frame>>()
    fun duplicate(f: Frame): Boolean {
        if (!f.rules.skipSimilar) return false
        val window = f.timeUs / 5_000_000
        return (window - 1..window + 1).any { slot ->
            windows[slot]?.any { other ->
                abs(other.timeUs - f.timeUs) < 5_000_000 &&
                    abs(other.luminance - f.luminance) < .25f &&
                    java.lang.Long.bitCount(other.signature xor f.signature) < 10
            } == true
        }
    }
    for (group in groups.values.filter { it.isNotEmpty() }.sortedByDescending { it.maxOf { f -> f.quality } }) {
        val f = group.asSequence().filter { it.clear && !duplicate(it) }.maxByOrNull { it.quality } ?: continue
        if (best == null) best = f.timeUs
        chosen.add(f.timeUs)
        windows.getOrPut(f.timeUs / 5_000_000) { ArrayList() }.add(f)
    }
    return (if (all) frames else winners).map {
        it.copy(pick = it.timeUs in chosen, best = it.rules.highlightBest && it.timeUs == best)
    }
}
