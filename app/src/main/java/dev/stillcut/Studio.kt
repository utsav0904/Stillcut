package dev.stillcut

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import android.os.SystemClock
import android.content.Intent
import kotlinx.coroutines.channels.Channel
import androidx.compose.runtime.*
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import java.io.File
import java.util.Locale

enum class Screen { HOME, PLAYER, WORKING, GRID, VIEWER, SETTINGS }
enum class Filter { ALL, PICKS, SAVED, FAVORITES }
enum class Order(val title: String) { TIME("Time"), FOCUS("Sharpness"), QUALITY("Quality") }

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
        val oldTree = settings.output.tree
        if (oldTree != null && value.output.tree != oldTree) runCatching {
            app.contentResolver.releasePersistableUriPermission(Uri.parse(oldTree),
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        }
        settings = value
        value.write(store)
        if (!value.resume) forgetRecent()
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
    val notices = Channel<String>(Channel.BUFFERED)
    fun notifyUser(text: String) { notices.trySend(text) }
    var selected by mutableIntStateOf(0)
    internal var review = ReviewState()
        private set
    var order by mutableStateOf(Order.TIME)
    val favorites = mutableStateMapOf<Long, Boolean>()
    val checked = mutableStateMapOf<Long, Boolean>()
    val locations = mutableStateMapOf<Long, Uri>()
    var activeRange by mutableStateOf(range)
        private set
    var rate by mutableFloatStateOf(0f)
    var retained by mutableIntStateOf(0)
    var temporary by mutableLongStateOf(0)
    var elapsed by mutableLongStateOf(0)
    var fallback by mutableStateOf<Frame?>(null)
    var recent by mutableStateOf(store.getString("recent", null))
    @Volatile private var generation = 0
    private val history = ArrayDeque<TimeRange>()
    val previous get() = history.lastOrNull()
    val favoriteCount by derivedStateOf { frames.count { it.timeUs in favorites } }
    val savedCount by derivedStateOf { frames.count { saved[it.timeUs] == true } }
    val visible by derivedStateOf {
        val list = when (filter) {
            Filter.ALL -> frames
            Filter.PICKS -> frames.filter { it.pick }
            Filter.SAVED -> frames.filter { saved[it.timeUs] == true }
            Filter.FAVORITES -> frames.filter { favorites[it.timeUs] == true }
        }
        when (order) {
            Order.TIME -> list
            Order.FOCUS -> list.sortedByDescending { it.focus }
            Order.QUALITY -> list.sortedByDescending { it.quality }
        }
    }

    fun rememberClip() {
        val uri = clip?.uri ?: return
        if (!settings.resume || uri.scheme != "content") return
        if (recent != uri.toString()) {
            try { app.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            catch (_: SecurityException) { return }
            forgetRecent()
            recent = uri.toString()
        }
        store.edit().putString("recent", recent).putLong("start", draft.startMs).putLong("end", draft.endMs)
            .putLong("head", playhead).putInt("step", draft.interval).putBoolean("intervalMode", draft.mode == Mode.SECOND).apply()
    }

    private fun forgetRecent() {
        val uri = recent ?: return
        recent = null
        store.edit().remove("recent").remove("start").remove("end").remove("head").remove("step").remove("intervalMode").apply()
        runCatching { app.contentResolver.releasePersistableUriPermission(Uri.parse(uri), Intent.FLAG_GRANT_READ_URI_PERMISSION) }
    }

    fun resumeClip() { recent?.let { open(Uri.parse(it), true) } }
    fun toggleFavorite(us: Long) {
        if (favorites.remove(us) == null) favorites[us] = true
        if (filter == Filter.FAVORITES && favoriteCount == 0) screen = Screen.GRID
    }

    private var rankingVersion = 0
    fun rerank(options: AiOptions) {
        if (screen != Screen.GRID || range.mode != Mode.ALL || !settings.ai.enabled || saving != null) return
        val source = frames
        val selection = range
        val version = ++rankingVersion
        viewModelScope.launch {
            val ranked = withContext(Dispatchers.Default) {
                markFrames(source.map { it.copy(rules = options) }, selection)
            }
            if (frames === source && screen == Screen.GRID && version == rankingVersion) {
                update(settings.copy(ai = options))
                frames = ranked
            }
        }
    }

    private var work: Job? = null
    private var thumbnails: Job? = null
    private val cache = File(app.cacheDir, "previews")
    // Older versions used named JPEGs. Remove them even if startup cleanup used to be off.
    private var cleanupJob: Job = viewModelScope.launch(Dispatchers.IO) {
        cache.deleteRecursively()
        File(app.cacheDir, "shared").listFiles()?.filter {
            System.currentTimeMillis() - it.lastModified() > 60 * 60 * 1000
        }?.forEach { it.delete() }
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
                notifyUser(if (cleared.first) "Temporary files cleared" else "Some temporary files couldn’t be removed.")
            } finally { clearing = false }
        }
    }

    fun open(uri: Uri, resume: Boolean = false) {
        if (uri.scheme != "content" && uri.scheme != "file") return
        if (screen != Screen.HOME || loading || clearing) return
        val token = ++generation
        loading = true
        work = viewModelScope.launch {
            try {
                val video = withContext(Dispatchers.IO) { app.readClip(uri) }
                ensureActive()
                if (token != generation) return@launch
                clip = video
                saved.clear()
                locations.clear()
                favorites.clear()
                history.clear()
                draft = settings.initialRange(video.duration)
                playhead = 0L
                if (resume) {
                    val restored = TimeRange(store.getLong("start", 0), store.getLong("end", 1000),
                        if (store.getBoolean("intervalMode", false)) Mode.SECOND else Mode.ALL, store.getInt("step", 1).coerceIn(1, 60))
                    if (restored.error(video.duration) == null) draft = restored
                    playhead = store.getLong("head", 0).coerceIn(0, video.duration)
                }
                rememberClip()
                screen = Screen.PLAYER
                thumbnails = viewModelScope.launch(Dispatchers.IO) {
                    try {
                        val strip = app.timeline(video)
                        withContext(Dispatchers.Main) { timeline = strip }
                    } catch (e: Exception) {
                        if (e !is CancellationException) Log.w("Stillcut", "Filmstrip: ${e.javaClass.simpleName}")
                    }
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                if (token != generation) return@launch
                if (resume) forgetRecent()
                Log.e("Stillcut", "Open: ${e.javaClass.simpleName}")
                notifyUser("Couldn’t open this video. Try another clip.")
            } finally { if (generation == token) loading = false }
        }
    }

    fun runExtraction() {
        if (screen == Screen.PLAYER) extractRange(draft, 0)
    }

    private fun extractRange(target: TimeRange, direction: Int) {
        if (saving != null || confirmDiscard) return
        val video = clip ?: return
        val selection = target.selection(video.duration) ?: return
        val previousJob = cleanupJob
        val previousSession = previews
        val prefs = settings
        val token = ++generation
        activeRange = selection
        progress = 0f
        rate = 0f
        decoded = 0
        retained = 0
        elapsed = 0
        temporary = 0
        screen = Screen.WORKING
        rememberClip()
        if (prefs.background) ExtractionService.start(app, this)
        work = viewModelScope.launch {
            var pending: PreviewStore? = null
            try {
                previousJob.join()
                val started = SystemClock.elapsedRealtime()
                val results = withContext(Dispatchers.Default) {
                    val session = PreviewStore(cache, prefs.lightweight, prefs.budgetMb)
                    pending = session
                    app.extract(video, selection, session, prefs.ai) { fraction, count ->
                        ensureActive()
                        if (token == generation) {
                            val ms = (SystemClock.elapsedRealtime() - started).coerceAtLeast(1)
                            elapsed = ms
                            rate = count * 1000f / ms
                            temporary = session.bytes
                            retained = session.count
                            decoded = count
                            progress = fraction
                        }
                    }
                }
                ensureActive()
                if (token != generation) return@launch
                if (direction > 0) history.addLast(draft)
                if (direction < 0) history.removeLastOrNull()
                if (direction != 0) playhead = target.startMs
                draft = target
                range = selection
                review = ReviewState()
                checked.clear()
                filter = Filter.ALL
                selected = 0
                previews = pending
                pending = null
                frames = results
                retained = results.size
                screen = Screen.GRID
                rememberClip()
                runCatching { previousSession?.close() }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                if (token == generation) {
                    screen = if (previousSession != null) Screen.GRID else Screen.PLAYER
                    Log.e("Stillcut", "Extraction: ${e.javaClass.simpleName}")
                    notifyUser((e as? ExtractionFailure)?.message ?: "Couldn’t decode this clip. Try another video or range.")
                }
            } finally {
                runCatching { pending?.close() }
                if (token == generation) ExtractionService.finish(app, this@Studio)
            }
        }
    }

    fun view(index: Int) {
        if (screen != Screen.GRID || confirmDiscard || index !in visible.indices) return
        selected = index
        screen = Screen.VIEWER
    }

    var confirmation by mutableStateOf<Pair<List<Frame>, Long>?>(null)
    fun requestSave(items: List<Frame>) {
        val pending = items.filter { it.timeUs !in saved }
        if (pending.isEmpty()) { notifyUser("Already saved"); return }
        if (settings.output.confirm) confirmation = pending to System.currentTimeMillis()
        else saveBatch(pending)
    }

    fun saveBatch(items: List<Frame>, options: ExportOptions = settings.output, now: Long = System.currentTimeMillis()) {
        val video = clip ?: return
        val session = previews ?: return
        val queue = items.filter { saved[it.timeUs] != true }.distinctBy { it.timeUs }
        if (saving != null || queue.isEmpty()) return
        val source = frames
        saving = queue.first().timeUs
        viewModelScope.launch {
            var success = 0
            var error: String? = null
            try {
                for (frame in queue) {
                    val us = frame.timeUs
                    saving = us
                    try {
                        val name = options.nameFor(video.name, us, source.binarySearchBy(us) { it.timeUs }.coerceAtLeast(0) + 1, now)
                        val uri = withContext(Dispatchers.IO) { app.export(video, session, us, options, name) }
                        locations[us] = uri
                        saved[us] = true
                        checked.remove(us)
                        success++
                    } catch (e: Exception) {
                        if (e is CancellationException) throw e
                        if (e is ExtractionFailure.Source && !session.lightweight) fallback = frame
                        error = (e as? ExtractionFailure)?.message ?: "Check storage and folder permissions."
                        break
                    }
                }
                notifyUser(if (error == null) "Saved $success to ${options.path}" else "Saved $success of ${queue.size}. $error")
            } finally { saving = null }
        }
    }

    private fun removePreviews() {
        val session = previews
        previews = null
        checked.clear()
        confirmation = null
        history.clear()
        review = ReviewState()
        fallback = null
        frames = emptyList()
        selected = 0
        filter = Filter.ALL
        decoded = 0
        progress = 0f
        runCatching { session?.close() }
    }

    fun keepReviewing() { confirmDiscard = false }

    fun nextFrames() {
        if (screen != Screen.GRID) return
        range.nextRange(clip?.duration ?: return)?.let { extractRange(it, 1) }
    }

    fun previousFrames() {
        if (screen == Screen.GRID) previous?.let { extractRange(it, -1) }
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
            Screen.HOME -> { generation++; work?.cancel(); loading = false }
            Screen.SETTINGS -> if (!clearing) screen = Screen.HOME
            Screen.PLAYER -> {
                rememberClip()
                thumbnails?.cancel()
                timeline = emptyList()
                saved.clear()
                clip = null
                screen = Screen.HOME
            }
            Screen.WORKING -> {
                generation++
                ExtractionService.finish(app, this)
                work?.let {
                    it.cancel()
                    cleanupJob = it
                }
                screen = if (previews != null) Screen.GRID else Screen.PLAYER
            }
            Screen.GRID -> when {
                saving != null -> notifyUser("Wait for the photo to finish saving.")
                checked.isNotEmpty() -> checked.clear()
                confirmDiscard -> keepReviewing()
                frames.any { saved[it.timeUs] != true } -> {
                    work?.cancel()
                    confirmDiscard = true
                }
                else -> discard()
            }
            Screen.VIEWER -> screen = Screen.GRID
        }
    }

    override fun onCleared() {
        generation++
        work?.cancel()
        thumbnails?.cancel()
        removePreviews()
        timeline = emptyList()
        saved.clear()
        clip = null
        ExtractionService.finish(app, this)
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
