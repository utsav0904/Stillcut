package dev.stillcut

import androidx.compose.ui.res.stringResource

import android.view.TextureView
import androidx.compose.animation.*
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.media3.common.*
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.*
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.activity.compose.BackHandler
import kotlin.math.roundToLong

@Composable
fun Editor(vm: Studio) {
    // Keep the texture attached until this screen's exit transition is finished.
    val video = remember { vm.clip } ?: return
    val motion = vm.settings.motion
    val playInteraction = remember { MutableInteractionSource() }
    val context = LocalContext.current
    val player = remember(video.uri) {
        ExoPlayer.Builder(context).build().apply {
            setAudioAttributes(AudioAttributes.DEFAULT, true)
            setHandleAudioBecomingNoisy(true)
            setMediaItem(MediaItem.fromUri(video.uri))
            seekTo(vm.playhead)
            prepare()
        }
    }
    var playing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    var ready by remember { mutableStateOf(false) }
    var head by remember { mutableLongStateOf(vm.playhead) }
    var dragging by remember { mutableStateOf(false) }
    var fullscreen by rememberSaveable { mutableStateOf(false) }
    var controls by remember { mutableStateOf(false) }
    var info by remember { mutableStateOf(false) }
    var loop by remember { mutableStateOf(false) }
    var muted by rememberSaveable { mutableStateOf(false) }
    var speed by rememberSaveable { mutableFloatStateOf(1f) }
    val scope = rememberCoroutineScope()
    var stepJob by remember { mutableStateOf<Job?>(null) }
    BackHandler(fullscreen) { fullscreen = false }
    LaunchedEffect(speed, muted, player) {
        player.volume = if (muted) 0f else 1f
        player.setPlaybackSpeed(speed)
    }
    var showSheet by rememberSaveable { mutableStateOf(false) }
    var sheetContent by remember { mutableStateOf(0.dp) }
    val density = LocalDensity.current
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                playing = isPlaying
                if (!dragging) head = player.currentPosition.coerceIn(0, video.duration)
            }
            override fun onPlayerError(e: PlaybackException) { error = true }
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY) { ready = true; error = false }
                if (state == Player.STATE_ENDED && loop) {
                    player.seekTo(vm.draft.startMs)
                    player.play()
                }
            }
        }
        player.addListener(listener)
        onDispose {
            if (vm.clip == video) vm.playhead = player.currentPosition
            player.removeListener(listener)
            player.release()
        }
    }
    LaunchedEffect(vm.screen) {
        if (vm.screen != Screen.PLAYER) player.pause()
    }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
        player.pause()
        vm.playhead = player.currentPosition
        vm.rememberClip()
    }
    LaunchedEffect(player, playing, loop) {
        while (playing) {
            if (loop && player.currentPosition >= (vm.draft.selection(video.duration)?.endMs ?: video.duration)) {
                player.seekTo(vm.draft.startMs)
            }
            if (!dragging) head = player.currentPosition.coerceIn(0, video.duration)
            delay(if (loop) 25 else 100)
        }
    }
    fun seek(ms: Long) {
        head = ms.coerceIn(0, video.duration)
        player.seekTo(head)
    }
    fun step(forward: Boolean) {
        player.pause()
        loop = false
        stepJob?.cancel()
        stepJob = scope.launch {
            val from = head
            try {
                val time = withContext(Dispatchers.IO) { context.adjacentFrame(video, from, forward) }
                seek(time)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                vm.notifyUser("Frame step unavailable for this video.")
            }
        }
    }
    fun toggle() {
        if (playing) player.pause() else {
            if (player.playbackState == Player.STATE_ENDED) seek(0L)
            player.play()
        }
    }
    fun openSheet() {
        player.pause()
        loop = false
        showSheet = true
    }
    if (info) AlertDialog(modifier = Modifier.dialogEntrance(), onDismissRequest = { info = false }, title = { Heading(stringResource(R.string.ui_video_details)) },
        text = { Text(listOf(video.name, "${video.width} × ${video.height}", video.codec.uppercase(),
            if (video.hdr) "HDR" else "SDR", if (video.fps > 0) "${video.fps} fps" else "Unknown frame rate",
            clock(video.duration, true)).joinToString("\n")) },
        confirmButton = { TextButton(onClick = { info = false }) { Text(stringResource(R.string.ui_close)) } })
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val short = maxHeight < 520.dp
        val editorHeight = maxHeight
        val editorWidth = maxWidth
        val extraBottom = animateDpAsState(
            if (showSheet && !short) (sheetContent + 48.dp - 224.dp)
                .coerceIn(0.dp, (editorHeight - 390.dp).coerceAtLeast(0.dp))
            else 0.dp, animationSpec = motion.spec(Timing.RESIZE), label = "Preview position"
        )
        Column(Modifier.widthIn(max = if (fullscreen) maxWidth else 960.dp).fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            Reveal(!fullscreen) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = if (short) 0.dp else 12.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    RoundButton(R.drawable.ic_arrow_back, "Back", action = vm::back)
                    Spacer(Modifier.width(13.dp))
                    Column(Modifier.weight(1f)) {
                        Text(video.name, maxLines = 1, overflow = TextOverflow.Ellipsis, color = colors.onSurface,
                            fontWeight = FontWeight.Bold, fontSize = 18.sp)
                        Text("${video.width} × ${video.height}" + if (video.fps > 0) "  ·  ${video.fps} fps" else "",
                            color = colors.onSurfaceVariant, fontSize = 13.sp)
                    }
                    Box {
                        TextButton(onClick = { controls = true }) { Text(stringResource(R.string.ui_tools)) }
                        DropdownMenu(expanded = controls, onDismissRequest = { controls = false }) {
                            @Composable fun item(label: String, action: () -> Unit) {
                                DropdownMenuItem(text = { Text(label) }, onClick = { controls = false; action() })
                            }
                            item(stringResource(R.string.ui_fullscreen)) { fullscreen = true }
                            item(if (muted) "Unmute" else "Mute") { muted = !muted }
                            item("Set start · ${clock(head, true)}") { vm.draft = vm.draft.change(true, head.coerceAtMost(video.duration-1)) }
                            item("Set end · ${clock(head, true)}") { vm.draft = vm.draft.change(false, head) }
                            if (vm.draft.selection(video.duration) != null) item(if (loop) "Stop loop" else "Loop selected range") {
                                loop = !loop
                                if (loop) { seek(vm.draft.startMs); player.play() } else player.pause()
                            }
                            for (v in listOf(.25f, .5f, 1f, 2f)) item("Speed · ${v}×" + if (speed == v) " ✓" else "") { speed = v }
                            item(stringResource(R.string.ui_video_details)) { info = true }
                        }
                    }
                }
            }
            val landscape = editorWidth >= 700.dp && editorWidth > editorHeight
            val preview: @Composable (Modifier) -> Unit = { modifier ->
                Box(modifier.padding(horizontal = 14.dp).graphicsLayer {
                    // Transform the preview instead of resizing the video surface on every sheet frame.
                    val lift = extraBottom.value.toPx().coerceIn(0f, size.height * .8f)
                    val height = minOf(size.height, size.width * video.height / video.width).coerceAtLeast(1f)
                    val scale = ((size.height - lift) / height).coerceIn(.2f, 1f)
                    scaleX = scale
                    scaleY = scale
                    translationY = -lift / 2f
                },
                    contentAlignment = Alignment.Center) {
                    Box(Modifier.aspectRatio(video.width.toFloat() / video.height)
                        .clip(RoundedCornerShape(20.dp)).background(Color.Black)
                        .clickable(enabled = !error, onClickLabel = if (playing) "Pause" else "Play") { toggle() },
                        contentAlignment = Alignment.Center) {
                        AndroidView(factory = { TextureView(it).also(player::setVideoTextureView) },
                            modifier = Modifier.fillMaxSize())
                        if (!ready && !error) CircularProgressIndicator(color = Color.White)
                        if (error) Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(stringResource(R.string.ui_preview_unavailable_extraction_may_still_work), color = Color.White)
                            Row {
                                TextButton(onClick = { error = false; ready = false; player.prepare() }) { Text(stringResource(R.string.ui_retry), color = Lime) }
                                TextButton(onClick = vm::back) { Text(stringResource(R.string.ui_choose_another), color = Lime) }
                            }
                        }
                        if (fullscreen) TextButton(onClick = { fullscreen = false }, modifier = Modifier.align(Alignment.TopEnd)
                            .background(Ink.copy(.7f), CircleShape)) { Text(stringResource(R.string.ui_exit), color = Color.White) }
                        val timeline = vm.timeline
                        if (timeline.isNotEmpty()) {
                            androidx.compose.animation.AnimatedVisibility(dragging, Modifier.align(Alignment.BottomCenter),
                                enter = fadeIn(motion.spec(Timing.FADE)), exit = fadeOut(motion.spec(Timing.FADE))) {
                                val i = (head.toDouble() / video.duration * timeline.size).toInt().coerceIn(timeline.indices)
                                Image(timeline[i].asImageBitmap(), "Seek preview", Modifier.size(120.dp)
                                    .clip(RoundedCornerShape(10.dp)), contentScale = ContentScale.Fit)
                            }
                        }
                    }
                }
            }
            val seekBar: @Composable () -> Unit = {
                val position = animateFloatAsState(head.toFloat(),
                    if (playing && !dragging && motion == Motion.FULL && !loop) motion.spec(Timing.PLAYHEAD, LinearEasing)
                    else androidx.compose.animation.core.snap(), label = "Playhead")
                Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(clock(head, dragging), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = colors.onSurface)
                    Slider(value = if (dragging || !playing) head.toFloat() else position.value, valueRange = 0f..video.duration.toFloat(),
                        onValueChange = { stepJob?.cancel(); dragging = true; head = it.roundToLong() },
                        onValueChangeFinished = { seek(head); dragging = false },
                        modifier = Modifier.padding(horizontal = 14.dp).weight(1f))
                    Text(clock(video.duration), fontSize = 13.sp, color = colors.onSurfaceVariant)
                }
            }
            val transport: @Composable () -> Unit = {
                Row(Modifier.padding(bottom = if (short) 2.dp else 26.dp, top = if (short) 0.dp else 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { step(false) }, modifier = Modifier.width(48.dp), contentPadding = PaddingValues(0.dp)) { Text(stringResource(R.string.ui_1f)) }
                    RoundButton(R.drawable.ic_replay_5, "Back 5 seconds", Color.Transparent) { seek(head - 5000) }
                    FilledIconButton(onClick = ::toggle, enabled = !error, interactionSource = playInteraction,
                        modifier = Modifier.size(if (short) 46.dp else 66.dp).pressFeedback(playInteraction, .92f)) {
                        Crossfade(playing, animationSpec = motion.spec(Timing.FADE), label = "Playback") {
                            Symbol(if (it) R.drawable.ic_pause else R.drawable.ic_play_arrow,
                                if (it) "Pause" else "Play", 33.dp)
                        }
                    }
                    RoundButton(R.drawable.ic_forward_5, "Forward 5 seconds", Color.Transparent) { seek(head + 5000) }
                    TextButton(onClick = { step(true) }, modifier = Modifier.width(48.dp), contentPadding = PaddingValues(0.dp)) { Text(stringResource(R.string.ui_1f_more)) }
                }
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp))
                    .background(colors.surfaceContainer).pointerInput(Unit) {
                        var distance = 0f
                        detectVerticalDragGestures(onDragStart = { distance = 0f }, onDragEnd = {
                            if (distance < -16.dp.toPx()) openSheet()
                        }) { change, amount -> change.consume(); distance += amount }
                    }.clickable(onClick = ::openSheet)
                    .padding(start = 24.dp, end = 22.dp, bottom = if (short) 6.dp else 22.dp),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    Symbol(R.drawable.ic_keyboard_arrow_up, "Expand time range",
                        if (short) 20.dp else 30.dp, colors.onSurfaceVariant)
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(46.dp).background(colors.primaryContainer, CircleShape),
                            contentAlignment = Alignment.Center) {
                            Symbol(R.drawable.ic_content_cut, tint = colors.onPrimaryContainer)
                        }
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.ui_choose_time_range), color = colors.onSurface, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                            val draft = vm.draft
                            val label = if (draft.startMs == draft.endMs) {
                                val time = clock(draft.startMs, draft.startMs % 1000 != 0L)
                                "$time – $time"
                            } else draft.selection(video.duration)?.label ?: "Check time range"
                            Text(label, color = colors.onSurfaceVariant,
                                fontSize = 14.sp)
                        }
                    }
                }
            }
            if (landscape) {
                Row(Modifier.weight(1f).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    preview(Modifier.weight(1f).fillMaxHeight())
                    androidx.compose.animation.AnimatedVisibility(!fullscreen,
                        enter = if (motion == Motion.FULL) expandHorizontally(motion.spec(Timing.RESIZE)) else fadeIn(motion.spec(Timing.FADE)),
                        exit = if (motion == Motion.FULL) shrinkHorizontally(motion.spec(Timing.RESIZE)) else fadeOut(motion.spec(Timing.FADE))) {
                        Column(Modifier.width(340.dp).verticalScroll(rememberScrollState()),
                            horizontalAlignment = Alignment.CenterHorizontally) { seekBar(); transport() }
                    }
                }
                Reveal(fullscreen, fromTop = false) { seekBar() }
            } else {
                preview(Modifier.weight(1f).fillMaxWidth())
                seekBar()
                Reveal(!fullscreen, fromTop = false) { transport() }
            }
        }
    }
    if (showSheet) {
        RangeSheet(vm, video, position = head, preview = ::seek,
            measured = { sheetContent = with(density) { it.toDp() } }, close = { showSheet = false }) {
            showSheet = false
            vm.playhead = head
            vm.runExtraction()
        }
    }
}
