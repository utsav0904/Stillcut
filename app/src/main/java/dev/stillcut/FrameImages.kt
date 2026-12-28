package dev.stillcut

import androidx.compose.ui.res.stringResource

import android.graphics.Bitmap
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.graphics.graphicsLayer
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import java.io.IOException

internal class ThumbnailCache {
    private val cached = object : LruCache<Long, Bitmap>((Runtime.getRuntime().maxMemory() / 16)
        .coerceIn(2 * MIB, 20 * MIB).toInt()) {
        override fun sizeOf(key: Long, value: Bitmap) = value.allocationByteCount
    }
    private val workers = Dispatchers.IO.limitedParallelism(3)
    fun get(us: Long): Bitmap? = cached.get(us)
    suspend fun load(session: PreviewStore, us: Long) = withContext(workers) {
        get(us) ?: session.readFrame(us, thumbnail = true).also {
            it.prepareToDraw()
            if (session.isOpen) cached.put(us, it)
        }
    }
    fun clear() = cached.evictAll()
}

@Composable
internal fun Thumbnail(session: PreviewStore, frame: Frame, modifier: Modifier, scale: ContentScale = ContentScale.Crop,
                       showSpinner: Boolean = true) {
    val us = frame.timeUs
    key(session, us) {
        var retry by remember { mutableIntStateOf(0) }
        var failed by remember { mutableStateOf(false) }
        val cached = remember { session.thumbnails.get(us) }
        var waiting by remember { mutableStateOf(false) }
        val image by produceState(cached, retry) {
            if (value == null) try {
                value = session.thumbnails.load(session, us)
            } catch (_: IOException) { failed = true }
        }
        val current = image
        val opacity = animateFloatAsState(if (current == null) 0f else 1f,
            LocalPreferences.current.motion.spec(Timing.FADE), label = "Thumbnail")
        if (showSpinner && current == null && !failed) LaunchedEffect(retry) {
            waiting = false
            delay(180)
            waiting = true
        }
        Box(modifier, contentAlignment = Alignment.Center) {
            if (current != null) Image(current.asImageBitmap(), null, Modifier.fillMaxSize().graphicsLayer {
                alpha = if (showSpinner) opacity.value else 1f
            }, contentScale = scale)
            else if (failed) TextButton(onClick = { failed = false; retry++ }) { Text(stringResource(R.string.ui_retry)) }
            else if (showSpinner && waiting) CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 1.dp)
        }
    }
}
