package dev.stillcut

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import androidx.compose.runtime.*
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import java.io.File
import java.util.Locale
import java.util.UUID

enum class Screen { HOME, PLAYER, WORKING, GRID, VIEWER }
enum class Filter { ALL, PICKS, SAVED }

class Studio(private val app: Application) : AndroidViewModel(app) {
    var screen by mutableStateOf(Screen.HOME)
        private set
    var clip by mutableStateOf<Clip?>(null)
        private set
    var timeline by mutableStateOf<List<Bitmap>>(emptyList())
        private set
    var loading by mutableStateOf(false)
        private set
    var draft by mutableStateOf(TimeRange())
    var range by mutableStateOf(Selection(0, 1000))
        private set
    var playhead = 0L
    var frames by mutableStateOf<List<Frame>>(emptyList())
        private set
    var dir: File = app.cacheDir
        private set
    var progress by mutableFloatStateOf(0f)
        private set
    var decoded by mutableIntStateOf(0)
        private set
    var filter by mutableStateOf(Filter.ALL)
    val saved = mutableStateMapOf<Long, Boolean>()
    var saving by mutableStateOf<Long?>(null)
        private set
    var message by mutableStateOf<String?>(null)
    var selected by mutableIntStateOf(0)
    var opening by mutableStateOf<Long?>(null)
        private set
    private var prepared: Pair<Long, Bitmap>? = null
    fun preparedFrame(us: Long): Bitmap? = prepared?.takeIf { it.first == us }?.second
    fun releasePrepared() { prepared = null }
    val visible by derivedStateOf {
        when (filter) {
            Filter.ALL -> frames
            Filter.PICKS -> frames.filter { it.pick }
            Filter.SAVED -> frames.filter { saved[it.timeUs] == true }
        }
    }

    private var work: Job? = null
    private var thumbnails: Job? = null
    private val cache = File(app.cacheDir, "previews")
    private val clean = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    init {
        val previous = cache.listFiles()
        clean.launch { previous?.forEach { it.deleteRecursively() } }
    }

    fun open(uri: Uri) {
        loading = true
        work = viewModelScope.launch {
            try {
                val video = withContext(Dispatchers.IO) { app.readClip(uri) }
                clip = video
                saved.clear()
                draft = TimeRange()
                playhead = 0L
                screen = Screen.PLAYER
                thumbnails = viewModelScope.launch(Dispatchers.IO) {
                    try {
                        val strip = app.timeline(video)
                        withContext(Dispatchers.Main) { timeline = strip }
                    } catch (e: Exception) {
                        if (e !is CancellationException) Log.w("Stillcut", "No filmstrip", e)
                    }
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Log.e("Stillcut", "Open failed", e)
                message = "Couldn’t open this video. Try another clip."
            } finally { loading = false }
        }
    }

    fun runExtraction() {
        val video = clip ?: return
        val selection = draft.selection(video.duration) ?: return
        range = selection
        val folder = File(cache, UUID.randomUUID().toString())
        progress = 0f
        decoded = 0
        filter = Filter.ALL
        selected = 0
        screen = Screen.WORKING
        work = viewModelScope.launch {
            try {
                frames = withContext(Dispatchers.Default) {
                    check(folder.mkdirs())
                    app.extract(video, selection, folder) { fraction, count ->
                        ensureActive()
                        progress = fraction
                        decoded = count
                    }
                }
                dir = folder
                screen = Screen.GRID
            } catch (e: Exception) {
                clean.launch { folder.deleteRecursively() }
                if (e is CancellationException) throw e
                screen = Screen.PLAYER
                Log.e("Stillcut", "Decode failed", e)
                message = when (e.message) {
                    "Low storage" -> "Free some storage or select a shorter range."
                    "No frames in range" -> "No frames here. Select a longer range."
                    else -> "Couldn’t decode this clip. Try another video or range."
                }
            }
        }
    }

    fun view(index: Int) {
        if (screen != Screen.GRID || opening != null) return
        val video = clip ?: return
        val us = visible.getOrNull(index)?.timeUs ?: return
        val folder = dir
        opening = us
        work = viewModelScope.launch {
            try {
                val bitmap = withContext(Dispatchers.IO) {
                    app.readFrame(video, folder, us).also { it.prepareToDraw() }
                }
                if (screen == Screen.GRID && visible.getOrNull(index)?.timeUs == us) {
                    prepared = us to bitmap
                    selected = index
                    screen = Screen.VIEWER
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                message = "Couldn’t open this frame. Try extracting again."
            } finally { opening = null }
        }
    }

    fun save(frame: Frame) {
        val video = clip ?: return
        val us = frame.timeUs
        if (saving != null || saved[us] == true) return
        val folder = dir
        saving = us
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { app.export(video, folder, us) }
                if (clip == video) {
                    saved[us] = true
                    message = "Saved to Pictures/Stillcut"
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Log.e("Stillcut", "Save failed", e)
                if (clip == video) message = "Couldn’t save this frame. Check storage and try again."
            } finally { saving = null }
        }
    }

    private fun removePreviews() {
        val folder = dir
        if (folder.parentFile == cache) clean.launch { folder.deleteRecursively() }
    }

    fun back() {
        when (screen) {
            Screen.HOME -> { work?.cancel(); loading = false }
            Screen.PLAYER -> {
                thumbnails?.cancel()
                timeline = emptyList()
                screen = Screen.HOME
            }
            Screen.WORKING -> {
                work?.cancel()
                screen = Screen.PLAYER
            }
            Screen.GRID -> {
                work?.cancel()
                screen = Screen.PLAYER
                removePreviews()
            }
            Screen.VIEWER -> { prepared = null; screen = Screen.GRID }
        }
    }

    override fun onCleared() {
        removePreviews()
        super.onCleared()
    }
}

val Selection.label: String get() =
    "${clock(startMs, startMs % 1000 != 0L)} – ${clock(endMs, endMs % 1000 != 0L)}"

fun clock(ms: Long, precise: Boolean = false): String {
    val t = ms / 1000
    val time = if (t >= 3600) String.format(Locale.US, "%d:%02d:%02d", t/3600, t/60%60, t%60)
        else String.format(Locale.US, "%02d:%02d", t/60, t%60)
    return if (precise) time + String.format(Locale.US, ".%03d", ms%1000) else time
}
