package dev.stillcut

import android.content.Context
import android.media.Image
import kotlin.math.abs

private var weights: ByteArray? = null
@Synchronized internal fun Context.focusModel() =
    FocusModel(weights ?: assets.open("focus.bin").use { it.readBytes() }.also { weights = it })

internal class Analyzer(model: FocusModel, center: Boolean) {
    private val sampler = FocusSampler(model, center)

    fun analyze(image: Image, time: Long, rules: AiOptions, full: Boolean): Frame {
        val crop = image.cropRect
        val plane = image.planes[0]
        val y = plane.buffer.duplicate()
        val stride = plane.rowStride
        val base = y.position() + crop.top * stride + crop.left
        val w = crop.width()
        val h = crop.height()
        if (w < 40 || h < 40 || plane.pixelStride != 1) return Frame(time, 0f, 0f, 0L, rules = rules)
        val confidence = sampler.score(y, base, stride, w, h)
        var signature = 0L
        var brightness = 0
        var clipped = 0
        for (r in 0..7) {
            var last = 0
            for (c in 0..8) {
                val v = y.get(base + ((2*r+1)*h/16)*stride + (2*c+1)*w/18).toInt() and 255
                if (c > 0) signature = (signature shl 1) or (if (last > v) 1L else 0L)
                last = v
            }
        }
        var horizontal = 0
        var vertical = 0
        for (r in 0 until 24) for (c in 0 until 32) {
            val offset = base + ((2*r+1)*h/48).coerceAtMost(h-2)*stride + ((2*c+1)*w/64).coerceAtMost(w-2)
            val raw = y.get(offset).toInt() and 255
            horizontal += abs(raw - (y.get(offset+1).toInt() and 255))
            vertical += abs(raw - (y.get(offset+stride).toInt() and 255))
            val v = if (full) raw else ((raw - 16) * 255 / 219).coerceIn(0, 255)
            brightness += v
            if (v < 8 || v > 247) clipped++
        }
        val mean = brightness / 768f
        val exposure = ((1 - abs(mean - 127) / 145) * (1 - clipped / 768f)).coerceIn(0f, 1f)
        val directional = confidence < rules.sensitivity.threshold &&
            maxOf(horizontal, vertical) > 4 * minOf(horizontal, vertical) + 768
        return Frame(time, confidence, exposure, signature, rules = rules, luminance = mean / 255,
            directionalBlur = directional)
    }
}
