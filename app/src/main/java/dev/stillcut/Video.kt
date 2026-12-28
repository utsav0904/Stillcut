package dev.stillcut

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
import android.provider.OpenableColumns
import androidx.core.graphics.createBitmap
import kotlinx.coroutines.*
import android.os.SystemClock

import java.io.OutputStream
import java.io.IOException
import kotlin.math.roundToInt

data class Clip(val uri: Uri, val name: String, val duration: Long, val rotation: Int,
                val width: Int, val height: Int, val fps: Int, val colorStandard: Int, val fullRange: Boolean,
                val codec: String = "", val hdr: Boolean = false)

sealed class ExtractionFailure(message: String) : IOException(message) {
    class Space : ExtractionFailure("Free some storage or select a shorter range.")
    class Budget : ExtractionFailure("Preview budget reached. Choose a shorter range or raise the storage limit.")
    class Empty : ExtractionFailure("No frames here. Select a longer range.")
    class Hdr : ExtractionFailure("This decoder cannot convert HDR to SDR. Try an SDR video.")
    class Layout : ExtractionFailure("Unsupported decoder pixel format. Try an 8-bit video.")
    class Source : ExtractionFailure("Original video unavailable. Reopen the source or save a cached JPEG.")
}

internal fun MediaFormat.hdrTransfer() = getInteger(MediaFormat.KEY_COLOR_TRANSFER, 0) in
    listOf(MediaFormat.COLOR_TRANSFER_ST2084, MediaFormat.COLOR_TRANSFER_HLG)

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

/** Step by presentation timestamp, including variable-rate and reordered samples. */
internal suspend fun Context.adjacentFrame(clip: Clip, head: Long, forward: Boolean): Long {
    val job = currentCoroutineContext()
    return videoTrack(clip.uri) { source, _ ->
        val us = head * 1000
        source.seekTo((us - 1000).coerceAtLeast(0), MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
        var previous = -1L
        var next = Long.MAX_VALUE
        while (source.sampleTime >= 0) {
            job.ensureActive()
            val t = (source.sampleTime + 500) / 1000
            if (t < head) previous = maxOf(previous, t)
            if (t > head) next = minOf(next, t)
            if (t > head && source.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) break
            if (!source.advance()) break
        }
        if (forward) next.takeUnless { it == Long.MAX_VALUE } ?: head else previous.coerceAtLeast(0)
    }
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
    if (w <= 0 || h <= 0 || rotation !in listOf(0, 90, 180, 270)) throw ExtractionFailure.Layout()
    val swap = rotation % 180 != 0
    val fps = runCatching { format.getInteger(MediaFormat.KEY_FRAME_RATE) }.getOrDefault(0)
    Clip(uri, name, duration, rotation, if (swap) h else w, if (swap) w else h, fps,
        format.getInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT601_NTSC),
        format.getInteger(MediaFormat.KEY_COLOR_RANGE, 0) == MediaFormat.COLOR_RANGE_FULL,
        format.getString(MediaFormat.KEY_MIME).orEmpty().removePrefix("video/"), format.hdrTransfer())
}

suspend fun Context.timeline(clip: Clip): List<Bitmap> = MediaMetadataRetriever().use { reader ->
    reader.setDataSource(this, clip.uri)
    val count = (clip.duration / 15000).toInt().coerceIn(8, 24)
    List(count) { i ->
        currentCoroutineContext().ensureActive()
        reader.getScaledFrameAtTime(clip.duration * (2L*i+1) * 500 / count,
            MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 180, 180)
    }.filterNotNull()
}

/** Seek once, then consume presentation timestamps. Do not assume constant FPS or keyframe spacing. */
private suspend fun Context.decode(clip: Clip, startUs: Long, endUs: Long,
                                   visit: suspend (Image, Long, Clip) -> Unit) {
    // A failed input transfer can leave the codec unusable. Reopen once, after
    // releasing both resources, and skip frames already delivered to the caller.
    var resumeUs = startUs
    try {
        decodeOnce(clip, startUs, endUs) { image, time, color ->
            visit(image, time, color)
            resumeUs = maxOf(resumeUs, time + 1)
        }
    } catch (failure: MediaCodec.CodecException) {
        currentCoroutineContext().ensureActive()
        if (resumeUs >= endUs) throw failure
        android.util.Log.w("Stillcut", "Restarting decoder at $resumeUs us", failure)
        decodeOnce(clip, resumeUs, endUs, visit)
    }
}

private suspend fun Context.decodeOnce(clip: Clip, startUs: Long, endUs: Long,
                                       visit: suspend (Image, Long, Clip) -> Unit) {
    val context = currentCoroutineContext()
    videoTrack(clip.uri) { source, format ->
        source.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
        format.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
        if (clip.hdr) {
            if (Build.VERSION.SDK_INT < 31) throw ExtractionFailure.Hdr()
            format.setInteger(MediaFormat.KEY_COLOR_TRANSFER_REQUEST, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
        }
        var outputClip = clip
        val decoder = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
        try {
            decoder.configure(format, null, null, 0)
            if (clip.hdr && Build.VERSION.SDK_INT >= 31 &&
                decoder.inputFormat.getInteger(MediaFormat.KEY_COLOR_TRANSFER_REQUEST, 0) != MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
                throw ExtractionFailure.Hdr()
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
                if (output == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val f = decoder.outputFormat
                    if (f.hdrTransfer()) throw ExtractionFailure.Hdr()
                    outputClip = clip.copy(colorStandard = f.getInteger(MediaFormat.KEY_COLOR_STANDARD, clip.colorStandard),
                        fullRange = f.getInteger(MediaFormat.KEY_COLOR_RANGE, if (clip.fullRange) 1 else 2) == MediaFormat.COLOR_RANGE_FULL)
                    continue
                }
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
                            image.use {
                                if (it.format != android.graphics.ImageFormat.YUV_420_888 || it.planes.size != 3)
                                    throw ExtractionFailure.Layout()
                                visit(it, time, outputClip)
                            }
                            if (time + 1 == endUs) break
                        }
                    }
                } finally { decoder.releaseOutputBuffer(output, false) }
                if (buffer.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
            }
        } finally { decoder.release() }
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
    val analyzer = if (rules.enabled) Analyzer(focusModel(), rules.center) else null
    val frames = ArrayList<Frame>()
    val pool = ArrayList<Bitmap>(2)
    val volume = cacheDir
    var available = 0L
    var checkedAt = -64 * MIB
    var seen = 0
    var lastProgress = -100L
    var lastTime = Long.MIN_VALUE
    var best: Frame? = null
    val candidate by lazy { CandidatePixels() }
    // Keep the second bitmap only when two buffers fit comfortably in the memory budget.
    val overlap = clip.width.toLong() * clip.height * 8 < Runtime.getRuntime().maxMemory() / 3
    try {
        coroutineScope {
            var writer: Deferred<Unit>? = null
            suspend fun enqueue(frame: Frame, width: Int, height: Int, render: (Bitmap) -> Unit) {
                val slot = if (overlap) frames.size % 2 else 0
                if (!overlap) writer?.await()
                if (pool.size <= slot) pool.add(createBitmap(width, height))
                if (pool[slot].width != width || pool[slot].height != height) {
                    pool[slot].recycle()
                    pool[slot] = createBitmap(width, height)
                }
                val pixels = pool[slot]
                render(pixels)
                writer?.await()
                frames.add(frame)
                writer = async(Dispatchers.IO) {
                    val reserve = requiredHeadroom(pixels.byteCount, previews.lightweight)
                    if (previews.bytes - checkedAt >= 32 * MIB || available - (previews.bytes - checkedAt) < reserve) {
                        available = volume.usableSpace
                        checkedAt = previews.bytes
                    }
                    if (available < reserve) throw ExtractionFailure.Space()
                    val photo = if (previews.lightweight) pixels.fitEdge(PREVIEW_EDGE) else pixels
                    val thumb = photo.fitEdge(THUMB_EDGE)
                    try {
                        previews.write(frame.timeUs, { photo.writeJpeg(it, if (previews.lightweight) 88 else 100) },
                            { thumb.writeJpeg(it, 89) })
                    } finally {
                        if (thumb !== photo) thumb.recycle()
                        if (photo !== pixels) photo.recycle()
                    }
                }
            }
            suspend fun flushCandidate() {
                best?.let { enqueue(it, candidate.width, candidate.height, candidate::render) }
                best = null
            }
            decode(clip, range.startMs * 1000, range.endMs * 1000) { image, us, color ->
                // The cache and exact source seeks identify a photo by presentation time.
                if (us <= lastTime) return@decode
                lastTime = us
                val frame = analyzer?.analyze(image, us, rules, color.fullRange) ?: Frame(us, 0f, 0f, 0L, rules = rules)
                if (range.mode == Mode.ALL) {
                    val crop = image.cropRect
                    val swap = clip.rotation % 180 != 0
                    enqueue(frame, if (swap) crop.height() else crop.width(), if (swap) crop.width() else crop.height()) {
                        Pixels.render(image, color, it)
                    }
                } else {
                    if (best?.let { range.bucket(us) != range.bucket(it.timeUs) } == true) flushCandidate()
                    val lead = best
                    if (lead == null || (frame.clear && !lead.clear) ||
                        (frame.clear == lead.clear && frame.quality > lead.quality)) {
                        candidate.capture(image, color)
                        best = frame
                    }
                }
                seen++
                val now = SystemClock.elapsedRealtime()
                if (now - lastProgress >= 120) {
                    lastProgress = now
                    progress(((us / 1000.0 - range.startMs) / range.length).toFloat().coerceIn(0f, .999f), seen)
                }
            }
            flushCandidate()
            writer?.await()
        }
    } finally { pool.forEach { it.recycle() } }
    if (frames.isEmpty()) throw ExtractionFailure.Empty()
    progress(1f, seen)
    return if (rules.enabled) markFrames(frames, range) else frames
}

private fun Bitmap.fitEdge(edge: Int): Bitmap {
    val scale = edge.toFloat() / maxOf(width, height)
    if (scale >= 1) return this
    return Bitmap.createScaledBitmap(this, (width * scale).roundToInt().coerceAtLeast(1),
        (height * scale).roundToInt().coerceAtLeast(1), true)
}

fun PreviewStore.readFrame(timeUs: Long, thumbnail: Boolean = false, sample: Int = 1): Bitmap =
    open(timeUs, thumbnail).use { android.graphics.BitmapFactory.decodeStream(it, null,
        android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }) }
        ?: throw IOException("Frame unavailable")

internal suspend fun Context.decodeOriginal(clip: Clip, timeUs: Long): Bitmap {
    var result: Bitmap? = null
    decode(clip, timeUs, timeUs + 1) { image, _, color ->
        result = allocateFrame(image, clip).also { Pixels.render(image, color, it) }
    }
    return result ?: throw IOException("Frame unavailable")
}
