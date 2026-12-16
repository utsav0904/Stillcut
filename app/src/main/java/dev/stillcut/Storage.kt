package dev.stillcut

import android.text.format.Formatter
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import java.io.File

data class StorageInfo(val temporary: Long, val free: Long)

fun File.previewStorage(volume: File) = StorageInfo(
    walkTopDown().filter { it.isFile }.sumOf { it.length() }, volume.usableSpace
)

@Composable
fun fileSize(bytes: Long): String = Formatter.formatShortFileSize(LocalContext.current, bytes)

// Full-resolution JPEGs vary with image detail. This estimate is a warning, never a hard limit.
fun Selection.estimatedBytes(clip: Clip): Long? {
    val count = estimatedFrames(clip.fps) ?: return null
    val perFrame = clip.width.toLong() * clip.height * 2 / 3 + 32_768L
    return count.coerceAtMost(Long.MAX_VALUE / perFrame) * perFrame
}

fun needsStorageWarning(bytes: Long?, free: Long) =
    bytes == null || bytes > free - 64L * 1024 * 1024 || bytes >= 512L * 1024 * 1024
