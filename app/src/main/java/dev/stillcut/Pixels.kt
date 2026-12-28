package dev.stillcut

import android.graphics.Bitmap
import android.media.Image
import android.media.MediaFormat
import androidx.annotation.Keep
import java.nio.ByteBuffer

@Keep
internal object Pixels {
    init { System.loadLibrary("pixels") }

    private external fun convert(out: Bitmap, y: ByteBuffer, u: ByteBuffer, v: ByteBuffer,
                                 args: IntArray): Boolean

    private val scratch = ThreadLocal.withInitial { IntArray(16) }

    fun layout(image: Image, clip: Clip, layout: IntArray) {
        val crop = image.cropRect
        val planes = image.planes
        for (i in 0..2) {
            val plane = planes[i]
            val sub = if (i == 0) 1 else 2
            layout[3*i] = plane.buffer.position() + (crop.top / sub) * plane.rowStride +
                (crop.left / sub) * plane.pixelStride
            layout[3*i+1] = plane.rowStride
            layout[3*i+2] = plane.pixelStride
        }
        layout[9] = clip.rotation
        layout[10] = if (clip.fullRange) 256 else 298
        layout[11] = if (clip.fullRange) 0 else 16
        fun matrix(r: Int, g: Int, a: Int, b: Int) {
            layout[12] = r
            layout[13] = g
            layout[14] = a
            layout[15] = b
        }
        when (clip.colorStandard) {
            MediaFormat.COLOR_STANDARD_BT709 -> if (clip.fullRange) matrix(403,48,120,475)
                else matrix(459,55,136,541)
            MediaFormat.COLOR_STANDARD_BT2020 -> if (clip.fullRange) matrix(377,42,146,482)
                else matrix(430,48,167,548)
            else -> if (clip.fullRange) matrix(359,88,183,454) else matrix(409,100,208,516)
        }
    }

    fun render(image: Image, clip: Clip, bitmap: Bitmap) {
        val layout = scratch.get()!!
        Pixels.layout(image, clip, layout)
        val planes = image.planes
        render(bitmap, planes[0].buffer, planes[1].buffer, planes[2].buffer, layout)
    }

    fun render(bitmap: Bitmap, y: ByteBuffer, u: ByteBuffer, v: ByteBuffer, args: IntArray) {
        if (!convert(bitmap, y, u, v, args)) throw ExtractionFailure.Layout()
    }
}

// Codec images expire on release. Keep the leading candidate as YUV until its interval closes.
internal class CandidatePixels {
    private val data = Array(3) { ByteBuffer.allocateDirect(0) }
    private val args = IntArray(16)
    var width = 0
        private set
    var height = 0
        private set

    fun capture(image: Image, clip: Clip) {
        Pixels.layout(image, clip, args)
        val crop = image.cropRect
        val swap = clip.rotation % 180 != 0
        width = if (swap) crop.height() else crop.width()
        height = if (swap) crop.width() else crop.height()
        for (i in 0..2) {
            val src = image.planes[i].buffer.duplicate()
            args[3*i] -= src.position()
            val size = src.remaining()
            if (data[i].capacity() < size) data[i] = ByteBuffer.allocateDirect(size)
            data[i].clear()
            data[i].put(src)
            data[i].flip()
            if (args[3*i] < 0) throw ExtractionFailure.Layout()
        }
    }

    fun render(bitmap: Bitmap) = Pixels.render(bitmap, data[0], data[1], data[2], args)
}
