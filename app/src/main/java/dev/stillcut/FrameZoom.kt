package dev.stillcut

/** Translation and gesture anchors use pixels relative to the center of the viewer. */
internal data class FrameZoom(val scale: Float = 1f, val x: Float = 0f, val y: Float = 0f) {
    fun doubleTap(viewportWidth: Int, viewportHeight: Int, imageWidth: Int, imageHeight: Int,
                  anchorX: Float, anchorY: Float): FrameZoom =
        if (scale > 1f) FrameZoom()
        else transform(viewportWidth, viewportHeight, imageWidth, imageHeight, 2f, anchorX, anchorY)

    fun transform(
        viewportWidth: Int, viewportHeight: Int, imageWidth: Int, imageHeight: Int,
        factor: Float, anchorX: Float, anchorY: Float, panX: Float = 0f, panY: Float = 0f,
    ): FrameZoom {
        val next = (scale * factor).coerceIn(1f, maxOf(8f, scale))
        if (next == 1f || viewportWidth <= 0 || viewportHeight <= 0) return FrameZoom()
        val fit = minOf(viewportWidth.toFloat() / imageWidth, viewportHeight.toFloat() / imageHeight)
        val limitX = ((imageWidth * fit * next - viewportWidth) / 2).coerceAtLeast(0f)
        val limitY = ((imageHeight * fit * next - viewportHeight) / 2).coerceAtLeast(0f)
        val ratio = next / scale
        return FrameZoom(next,
            if (limitX == 0f) 0f else (anchorX + (x - anchorX) * ratio + panX).coerceIn(-limitX, limitX),
            if (limitY == 0f) 0f else (anchorY + (y - anchorY) * ratio + panY).coerceIn(-limitY, limitY))
    }
}
