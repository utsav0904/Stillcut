package dev.stillcut

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.core.graphics.createBitmap
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.OutputStream
import java.io.IOException
import kotlin.math.abs
import kotlin.math.roundToInt

data class Clip(val uri: Uri, val name: String, val duration: Long, val rotation: Int,
                val width: Int, val height: Int, val fps: Int, val colorStandard: Int, val fullRange: Boolean)

private inline fun <T> Context.videoTrack(uri: Uri, block: (MediaExtractor, MediaFormat) -> T): T {
    val source = MediaExtractor()
    try {
        source.setDataSource(this, uri, null)
        for (i in 0 until source.trackCount) {
            val format = source.getTrackFormat(i)
            if (format.getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true) {
                source.selectTrack(i)
                return block(source, format)
            }
        }
        throw IOException("No video track")
    } finally { source.release() }
}

fun Context.readClip(uri: Uri): Clip = videoTrack(uri) { _, format ->
    val name = if (uri.scheme == "file") uri.lastPathSegment ?: "Video" else {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: "Video"
    }
    val duration = if (format.containsKey(MediaFormat.KEY_DURATION)) {
        (format.getLong(MediaFormat.KEY_DURATION) + 999) / 1000
    } else MediaMetadataRetriever().use {
        it.setDataSource(this, uri)
        it.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
    }
    require(duration > 0)
    val rotation = format.getInteger(MediaFormat.KEY_ROTATION, 0)
    val w = format.getInteger(MediaFormat.KEY_WIDTH)
    val h = format.getInteger(MediaFormat.KEY_HEIGHT)
    val swap = rotation % 180 != 0
    val fps = runCatching { format.getInteger(MediaFormat.KEY_FRAME_RATE) }.getOrDefault(0)
    Clip(uri, name, duration, rotation, if (swap) h else w, if (swap) w else h, fps,
        format.getInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT601_NTSC),
        format.getInteger(MediaFormat.KEY_COLOR_RANGE, 0) == MediaFormat.COLOR_RANGE_FULL)
}

suspend fun Context.timeline(clip: Clip): List<Bitmap> = MediaMetadataRetriever().use { reader ->
    reader.setDataSource(this, clip.uri)
    List(8) { i ->
        currentCoroutineContext().ensureActive()
        reader.getScaledFrameAtTime(clip.duration * (2L*i+1) * 1000 / 16,
            MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 180, 180)
    }.filterNotNull()
}

/** Seek once, then consume presentation timestamps. Do not assume constant FPS or keyframe spacing. */
private suspend fun Context.decode(clip: Clip, startUs: Long, endUs: Long,
                                   visit: (Image, Long) -> Unit) {
    val context = currentCoroutineContext()
    videoTrack(clip.uri) { source, format ->
        source.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
        format.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
        val decoder = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
        try {
            decoder.configure(format, null, null, 0)
            decoder.start()
            val buffer = MediaCodec.BufferInfo()
            var exhausted = false
            var idle = 0
            while (true) {
                context.ensureActive()
                if (!exhausted) {
                    val input = decoder.dequeueInputBuffer(2000L)
                    if (input >= 0) {
                        idle = 0
                        val count = source.readSampleData(decoder.getInputBuffer(input)!!, 0)
                        if (count < 0) {
                            decoder.queueInputBuffer(input, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            exhausted = true
                        } else {
                            decoder.queueInputBuffer(input, 0, count, source.sampleTime, 0)
                            source.advance()
                        }
                    }
                }
                val output = decoder.dequeueOutputBuffer(buffer, if (exhausted) 10000L else 2000L)
                if (output < 0) {
                    if (++idle > 2000) throw IOException("Decoder stalled")
                    continue
                }
                idle = 0
                try {
                    val time = buffer.presentationTimeUs
                    if (buffer.size > 0 && buffer.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                        if (time >= endUs) break
                        if (time >= startUs) {
                            val image = decoder.getOutputImage(output) ?: throw IOException("No image output")
                            image.use { visit(it, time) }
                            if (time + 1 == endUs) break
                        }
                    }
                } finally { decoder.releaseOutputBuffer(output, false) }
                if (buffer.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
            }
        } finally { decoder.release() }
    }
}

private class Analyzer(model: FocusModel) {
    private val sampler = FocusSampler(model)

    fun analyze(image: Image, time: Long, rules: AiOptions): Frame {
        val crop = image.cropRect
        val plane = image.planes[0]
        val y = plane.buffer.duplicate()
        val stride = plane.rowStride
        val base = y.position() + crop.top * stride + crop.left
        val w = crop.width()
        val h = crop.height()
        require(w >= 40 && h >= 40 && plane.pixelStride == 1)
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
                brightness += v
                if (v < 23 || v > 231) clipped++
            }
        }
        val exposure = ((1 - abs(brightness / 72f - 125) / 140) * (1 - clipped / 72f)).coerceIn(0f, 1f)
        return Frame(time, confidence, exposure, signature, rules = rules)
    }
}

private fun allocateFrame(image: Image, clip: Clip): Bitmap {
    val crop = image.cropRect
    return if (clip.rotation % 180 == 0) createBitmap(crop.width(), crop.height())
        else createBitmap(crop.height(), crop.width())
}

private fun Bitmap.writeJpeg(output: OutputStream, quality: Int) {
    if (!compress(Bitmap.CompressFormat.JPEG, quality, output)) throw IOException("Write failed")
}

suspend fun Context.extract(clip: Clip, range: Selection, previews: PreviewStore,
                            rules: AiOptions = AiOptions(), progress: (Float, Int) -> Unit): List<Frame> {
    val volume = cacheDir
    val analyzer = if (rules.enabled) Analyzer(FocusModel(assets.open("focus.bin").use { it.readBytes() })) else null
    val frames = ArrayList<Frame>()
    var seen = 0
    var best: Frame? = null
    var buffer: Bitmap? = null
    fun render(image: Image) {
        val crop = image.cropRect
        val old = buffer
        val rotated = clip.rotation % 180 != 0
        val width = if (rotated) crop.height() else crop.width()
        val height = if (rotated) crop.width() else crop.height()
        if (old == null || old.width != width || old.height != height) {
            old?.recycle()
            buffer = allocateFrame(image, clip)
        }
        Pixels.render(image, clip, buffer!!)
    }
    fun store(frame: Frame) {
        val image = checkNotNull(buffer)
        if (volume.usableSpace < 64L * 1024 * 1024 + image.byteCount) throw IOException("Low storage")
        val scale = minOf(1f, 360f / maxOf(image.width, image.height))
        val thumb = Bitmap.createScaledBitmap(image, (image.width * scale).roundToInt().coerceAtLeast(1),
            (image.height * scale).roundToInt().coerceAtLeast(1), true)
        try {
            previews.write(frame.timeUs, { image.writeJpeg(it, 100) }, { thumb.writeJpeg(it, 89) })
        } finally {
            if (thumb !== image) thumb.recycle()
        }
        frames.add(frame)
    }
    try {
        decode(clip, range.startMs * 1000, range.endMs * 1000) { image, us ->
            val frame = analyzer?.analyze(image, us, rules) ?: Frame(us, 0f, 0f, 0L, rules = rules)
            if (range.mode == Mode.ALL) {
                render(image)
                store(frame)
            } else {
                val previous = best
                if (previous != null && range.bucket(us) != range.bucket(previous.timeUs)) {
                    store(previous)
                    best = null
                }
                val lead = best
                if (lead == null || (frame.clear && !lead.clear) ||
                    (frame.clear == lead.clear && frame.quality > lead.quality)) {
                    best = frame
                    render(image)
                }
            }
            seen++
            progress(((us / 1000f - range.startMs) / range.length).coerceIn(0f,1f), seen)
        }
        best?.let { store(it) }
    } finally { buffer?.recycle() }
    if (frames.isEmpty()) throw IOException("No frames in range")
    return if (rules.enabled) markFrames(frames, range) else frames
}

fun PreviewStore.readFrame(timeUs: Long, thumbnail: Boolean = false): Bitmap =
    open(timeUs, thumbnail).use { android.graphics.BitmapFactory.decodeStream(it) }
        ?: throw IOException("Frame unavailable")

private suspend fun Context.decodeOriginal(clip: Clip, timeUs: Long): Bitmap {
    var result: Bitmap? = null
    decode(clip, timeUs, timeUs + 1) { image, _ ->
        result = allocateFrame(image, clip).also { Pixels.render(image, clip, it) }
    }
    return result ?: throw IOException("Frame unavailable")
}

@Suppress("DEPRECATION")
internal fun Bitmap.writePhoto(options: ExportOptions, stream: java.io.OutputStream) {
    val (w, h) = options.resolution.fit(width, height)
    val image = if (w == width && h == height) this else Bitmap.createScaledBitmap(this, w, h, true)
    try {
        val encoder = when (options.format) {
            PhotoFormat.JPEG -> Bitmap.CompressFormat.JPEG
            PhotoFormat.PNG -> Bitmap.CompressFormat.PNG
            PhotoFormat.WEBP -> if (Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSLESS
                else Bitmap.CompressFormat.WEBP
        }
        val quality = if (options.format == PhotoFormat.JPEG) options.quality else 100
        if (!image.compress(encoder, quality, stream)) throw IOException("Write failed")
    } finally {
        if (image !== this) image.recycle()
    }
}

suspend fun Context.export(clip: Clip, previews: PreviewStore, us: Long, options: ExportOptions) {
    require(validName(options.folder) && validName(options.prefix))
    val values = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, options.fileName(System.currentTimeMillis(), us))
        put(MediaStore.Images.Media.MIME_TYPE, options.format.mime)
        put(MediaStore.Images.Media.RELATIVE_PATH, options.path)
        put(MediaStore.Images.Media.IS_PENDING, 1)
    }
    val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        ?: throw IOException("Could not create photo")
    try {
        val stream = contentResolver.openOutputStream(uri) ?: throw IOException("No output")
        stream.use { output ->
            if (options.canCopyOriginal) {
                previews.open(us).use { it.copyTo(output, 65536) }
            } else {
                // Encode custom exports directly from the decoded pixels to avoid JPEG generation loss.
                val bitmap = decodeOriginal(clip, us)
                try {
                    bitmap.writePhoto(options, output)
                } finally { bitmap.recycle() }
            }
        }
        values.clear()
        values.put(MediaStore.Images.Media.IS_PENDING, 0)
        if (contentResolver.update(uri, values, null, null) < 1) throw IOException("Could not publish")
    } catch (e: Exception) {
        contentResolver.delete(uri, null, null)
        throw e
    }
}
