package dev.stillcut

import android.view.TextureView
import androidx.compose.animation.*
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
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
import kotlinx.coroutines.delay
import kotlin.math.roundToLong

@Composable
fun Editor(vm: Studio) {
    val video = vm.clip ?: return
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
    var showSheet by rememberSaveable { mutableStateOf(false) }
    var sheetContent by remember { mutableStateOf(465.dp) }
    val density = LocalDensity.current
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) { playing = isPlaying }
            override fun onPlayerError(e: PlaybackException) { error = true }
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY) ready = true
            }
        }
        player.addListener(listener)
        onDispose {
            vm.playhead = player.currentPosition
            player.removeListener(listener)
            player.release()
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { player.pause() }
    LaunchedEffect(player) {
        while (true) {
            if (!dragging) head = player.currentPosition.coerceIn(0, video.duration)
            delay(90)
        }
    }
    fun seek(ms: Long) {
        head = ms.coerceIn(0, video.duration)
        player.seekTo(head)
    }
    fun toggle() {
        if (playing) player.pause() else {
            if (player.playbackState == Player.STATE_ENDED) seek(0L)
            player.play()
        }
    }
    fun openSheet() {
        player.pause()
        showSheet = true
    }
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val short = maxHeight < 520.dp
        val editorHeight = maxHeight
        val extraBottom by animateDpAsState(
            if (showSheet && !short) (sheetContent + 48.dp - 224.dp)
                .coerceIn(0.dp, (editorHeight - 390.dp).coerceAtLeast(0.dp))
            else 0.dp, animationSpec = tween(vm.settings.motion.duration(260)), label = "Preview position"
        )
        Column(Modifier.widthIn(max = 780.dp).fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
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
            }
            Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 14.dp).padding(bottom = extraBottom),
                contentAlignment = Alignment.Center) {
                Box(Modifier.aspectRatio(video.width.toFloat() / video.height)
                    .clip(RoundedCornerShape(20.dp)).background(Color.Black)
                    .clickable(enabled = !error, onClickLabel = if (playing) "Pause" else "Play") { toggle() },
                    contentAlignment = Alignment.Center) {
                    AndroidView(factory = { TextureView(it).also(player::setVideoTextureView) },
                        modifier = Modifier.fillMaxSize())
                    if (!ready && !error) CircularProgressIndicator(color = Color.White)
                    if (error) Text("Preview unavailable", color = Color.White)
                }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(clock(head), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = colors.onSurface)
                Slider(value = head.toFloat(), valueRange = 0f..video.duration.toFloat(),
                    onValueChange = { dragging = true; head = it.roundToLong() },
                    onValueChangeFinished = { seek(head); dragging = false },
                    modifier = Modifier.padding(horizontal = 14.dp).weight(1f))
                Text(clock(video.duration), fontSize = 13.sp, color = colors.onSurfaceVariant)
            }
            Row(Modifier.padding(bottom = if (short) 2.dp else 26.dp, top = if (short) 0.dp else 8.dp),
                horizontalArrangement = Arrangement.spacedBy(26.dp), verticalAlignment = Alignment.CenterVertically) {
                RoundButton(R.drawable.ic_replay_5, "Back 5 seconds", Color.Transparent) { seek(head - 5000) }
                FilledIconButton(onClick = ::toggle, enabled = !error,
                    modifier = Modifier.size(if (short) 46.dp else 66.dp)) {
                    Crossfade(playing, animationSpec = tween(vm.settings.motion.duration(170)), label = "Playback") {
                        Symbol(if (it) R.drawable.ic_pause else R.drawable.ic_play_arrow,
                            if (it) "Pause" else "Play", 33.dp)
                    }
                }
                RoundButton(R.drawable.ic_forward_5, "Forward 5 seconds", Color.Transparent) { seek(head + 5000) }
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
                        Text("Choose time range", color = colors.onSurface, fontWeight = FontWeight.Bold, fontSize = 18.sp)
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
    }
    if (showSheet) {
        RangeSheet(vm, video, position = head, preview = ::seek,
            measured = { sheetContent = with(density) { it.toDp() } }, close = { showSheet = false }) {
            showSheet = false
            vm.runExtraction()
        }
    }
}
