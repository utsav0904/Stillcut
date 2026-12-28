package dev.stillcut

import android.text.format.Formatter
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import java.io.File

const val MIB = 1024L * 1024
const val RESERVE = 64 * MIB
const val LARGE_JOB = 512 * MIB
const val THUMB_EDGE = 360
const val PREVIEW_EDGE = 1280

data class StorageInfo(val temporary: Long, val free: Long)

fun File.previewStorage(volume: File) = StorageInfo(
    walkTopDown().filter { it.isFile }.sumOf { it.length() }, volume.usableSpace
)

@Composable
fun fileSize(bytes: Long): String = Formatter.formatShortFileSize(LocalContext.current, bytes)

// Full-resolution JPEGs vary with image detail. This estimate is a warning, never a hard limit.
fun Selection.estimatedBytes(clip: Clip, lightweight: Boolean = false): Long? {
    val count = estimatedFrames(clip.fps) ?: return null
    val scale = if (lightweight) minOf(1.0, PREVIEW_EDGE.toDouble() / maxOf(clip.width, clip.height)) else 1.0
    val perFrame = (clip.width.toLong() * clip.height * scale * scale * 2 / 3).toLong() + 32_768L
    return count.coerceAtMost(Long.MAX_VALUE / perFrame) * perFrame
}

internal fun requiredHeadroom(byteCount: Int, lightweight: Boolean): Long {
    val footprint = if (lightweight) minOf(byteCount, PREVIEW_EDGE * PREVIEW_EDGE * 4) else byteCount
    return RESERVE + footprint
}

fun needsStorageWarning(bytes: Long?, free: Long) =
    bytes == null || bytes > free - RESERVE || bytes >= LARGE_JOB
