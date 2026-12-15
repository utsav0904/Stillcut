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

    fun render(image: Image, clip: Clip, bitmap: Bitmap) {
        val crop = image.cropRect
        val planes = image.planes
        val layout = IntArray(16)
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
        val matrix = when (clip.colorStandard) {
            MediaFormat.COLOR_STANDARD_BT709 -> if (clip.fullRange) intArrayOf(403,48,120,475)
                else intArrayOf(459,55,136,541)
            MediaFormat.COLOR_STANDARD_BT2020 -> if (clip.fullRange) intArrayOf(377,42,146,482)
                else intArrayOf(430,48,167,548)
            else -> if (clip.fullRange) intArrayOf(359,88,183,454) else intArrayOf(409,100,208,516)
        }
        matrix.copyInto(layout, 12)
        check(convert(bitmap, planes[0].buffer, planes[1].buffer, planes[2].buffer, layout)) {
            "Unsupported decoder layout"
        }
    }
}
