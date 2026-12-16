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

enum class Screen { HOME, PLAYER, WORKING, GRID, VIEWER, SETTINGS }
enum class Filter { ALL, PICKS, SAVED }

class Studio(private val app: Application) : AndroidViewModel(app) {
    private val store = app.getSharedPreferences("display", Application.MODE_PRIVATE)
    var settings by mutableStateOf(store.preferences())
        private set
    var confirmDiscard by mutableStateOf(false)
        private set
    var storage by mutableStateOf<StorageInfo?>(null)
        private set
    var clearing by mutableStateOf(false)
        private set

    fun update(value: Preferences) {
        settings = value
        value.write(store)
    }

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
    var previews by mutableStateOf<PreviewStore?>(null)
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
    // Older versions used named JPEGs. Remove them even if startup cleanup used to be off.
    private var cleanupJob: Job = viewModelScope.launch(Dispatchers.IO) {
        cache.deleteRecursively()
    }

    fun openSettings() {
        if (loading || screen != Screen.HOME) return
        screen = Screen.SETTINGS
        refreshStorage()
    }

    fun refreshStorage() {
        viewModelScope.launch {
            cleanupJob.join()
            storage = withContext(Dispatchers.IO) { cache.previewStorage(app.cacheDir) }
        }
    }

    fun clearPreviews() {
        if (screen != Screen.SETTINGS || clearing) return
        clearing = true
        viewModelScope.launch {
            try {
                cleanupJob.join()
                // New extraction cannot start during this operation. Only remove preview files.
                val cleared = withContext(Dispatchers.IO) {
                    val success = !cache.exists() || cache.deleteRecursively()
                    success to cache.previewStorage(app.cacheDir)
                }
                storage = cleared.second
                message = if (cleared.first) "Temporary files cleared" else "Some temporary files couldn’t be removed."
            } finally { clearing = false }
        }
    }

    fun open(uri: Uri) {
        if (screen != Screen.HOME || loading || clearing) return
        loading = true
        work = viewModelScope.launch {
            try {
                val video = withContext(Dispatchers.IO) { app.readClip(uri) }
                clip = video
                saved.clear()
                draft = settings.initialRange(video.duration)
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
        if (screen != Screen.PLAYER || saving != null) return
        val video = clip ?: return
        val selection = draft.selection(video.duration) ?: return
        range = selection
        val previous = cleanupJob
        progress = 0f
        decoded = 0
        filter = Filter.ALL
        selected = 0
        screen = Screen.WORKING
        val rules = settings.ai
        work = viewModelScope.launch {
            var pending: PreviewStore? = null
            try {
                previous.join()
                val results = withContext(Dispatchers.Default) {
                    val session = PreviewStore(cache)
                    pending = session
                    app.extract(video, selection, session, rules) { fraction, count ->
                        ensureActive()
                        progress = fraction
                        decoded = count
                    }
                }
                previews = pending
                pending = null
                frames = results
                screen = Screen.GRID
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                screen = Screen.PLAYER
                Log.e("Stillcut", "Decode failed", e)
                message = when (e.message) {
                    "Low storage" -> "Free some storage or select a shorter range."
                    "No frames in range" -> "No frames here. Select a longer range."
                    else -> "Couldn’t decode this clip. Try another video or range."
                }
            } finally {
                // Also runs if cancellation wins the handoff back to the UI.
                pending?.close()
            }
        }
    }

    fun view(index: Int) {
        if (screen != Screen.GRID || opening != null || confirmDiscard) return
        val us = visible.getOrNull(index)?.timeUs ?: return
        val session = previews ?: return
        opening = us
        work = viewModelScope.launch {
            try {
                val bitmap = withContext(Dispatchers.IO) {
                    session.readFrame(us).also { it.prepareToDraw() }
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
        val session = previews ?: return
        saving = us
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { app.export(video, session, us, settings.output) }
                if (clip == video) {
                    saved[us] = true
                    message = "Saved to ${settings.output.path}"
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Log.e("Stillcut", "Save failed", e)
                if (clip == video) message = "Couldn’t save this frame. Check storage and try again."
            } finally { saving = null }
        }
    }

    private fun removePreviews() {
        val session = previews
        previews = null
        prepared = null
        opening = null
        frames = emptyList()
        selected = 0
        filter = Filter.ALL
        decoded = 0
        progress = 0f
        session?.close()
    }

    fun keepReviewing() { confirmDiscard = false }

    fun nextFrames() {
        if (screen != Screen.GRID || saving != null || opening != null || confirmDiscard) return
        val next = range.nextRange(clip?.duration ?: return) ?: return
        discard()
        draft = next
        playhead = next.startMs
        runExtraction()
    }

    fun discard() {
        if (screen != Screen.GRID || saving != null) return
        confirmDiscard = false
        work?.cancel()
        screen = Screen.PLAYER
        removePreviews()
    }

    fun back() {
        when (screen) {
            Screen.HOME -> { work?.cancel(); loading = false }
            Screen.SETTINGS -> if (!clearing) screen = Screen.HOME
            Screen.PLAYER -> {
                thumbnails?.cancel()
                timeline = emptyList()
                saved.clear()
                clip = null
                screen = Screen.HOME
            }
            Screen.WORKING -> {
                work?.let {
                    it.cancel()
                    cleanupJob = it
                }
                screen = Screen.PLAYER
            }
            Screen.GRID -> when {
                saving != null -> message = "Wait for the photo to finish saving."
                confirmDiscard -> keepReviewing()
                frames.any { saved[it.timeUs] != true } -> {
                    work?.cancel()
                    confirmDiscard = true
                }
                else -> discard()
            }
            Screen.VIEWER -> { prepared = null; screen = Screen.GRID }
        }
    }

    override fun onCleared() {
        work?.cancel()
        thumbnails?.cancel()
        removePreviews()
        timeline = emptyList()
        saved.clear()
        clip = null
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
