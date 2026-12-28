package dev.stillcut

import androidx.compose.animation.*
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.platform.LocalDensity
import kotlin.math.abs
import kotlin.math.roundToInt
import android.graphics.Bitmap
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest

@Composable
fun Viewer(vm: Studio) {
    val frames = vm.visible
    val motion = vm.settings.motion
    val tick = rememberTick()
    val session = vm.previews ?: return
    if (frames.isEmpty()) return
    val pager = rememberPagerState(vm.selected.coerceIn(frames.indices)) { frames.size }
    val scope = rememberCoroutineScope()
    val index = pager.currentPage.coerceIn(frames.indices)
    val frame = frames[index]
    val context = LocalContext.current
    val video = vm.clip ?: return
    var immersive by rememberSaveable { mutableStateOf(false) }
    var more by remember { mutableStateOf(false) }
    var options by remember { mutableStateOf(false) }
    var showStrip by rememberSaveable { mutableStateOf(false) }
    var actual by remember(frame.timeUs) { mutableStateOf(false) }
    var inspection by remember(frame.timeUs) { mutableIntStateOf(0) }
    var loaded by remember(session) { mutableStateOf<Pair<Long, Bitmap>?>(null) }
    var failed by remember(frame.timeUs) { mutableStateOf(false) }
    var retry by remember(frame.timeUs) { mutableIntStateOf(0) }
    var sharing by remember { mutableStateOf(false) }
    val favorite = frame.timeUs in vm.favorites
    if (options) ExportDialog(vm) { options = false }
    androidx.activity.compose.BackHandler(immersive) { immersive = false }
    val zoomEnabled = vm.settings.zoomEnabled
    val zoom = remember(frame.timeUs, zoomEnabled) { mutableStateOf(FrameZoom()) }
    val enlarged by remember(zoom) { derivedStateOf { zoom.value.scale > 1f } }
    val strip = rememberLazyListState(initialFirstVisibleItemIndex = index)
    var scrubbing by remember { mutableStateOf(false) }
    val latestTick by rememberUpdatedState(tick)
    var lastTick by remember { mutableLongStateOf(0L) }
    val lastScrubbedFrame = remember(pager) { mutableIntStateOf(index) }
    // Let the filmstrip drive until its fling has snapped. Scrolling it to follow
    // a pager swipe or thumbnail tap must never feed back into the pager.
    val scrubInput = remember(pager) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && available.x != 0f && !scrubbing) {
                    lastScrubbedFrame.intValue = pager.currentPage
                    scrubbing = true
                }
                return Offset.Zero
            }
        }
    }
    LaunchedEffect(strip, pager) {
        snapshotFlow {
            if (!scrubbing) return@snapshotFlow null
            val layout = strip.layoutInfo
            val nearest = layout.visibleItemsInfo.minByOrNull {
                distanceFromCenter(it.offset, it.size, layout.viewportStartOffset, layout.viewportEndOffset)
            }
            nearest?.index to strip.isScrollInProgress
        }.collectLatest { position ->
            if (position != null) {
                val (target, moving) = position
                if (target != null && target in 0 until pager.pageCount &&
                    target != lastScrubbedFrame.intValue) {
                    lastScrubbedFrame.intValue = target
                    pager.requestScrollToPage(target)
                    val now = android.os.SystemClock.elapsedRealtime()
                    if (now - lastTick > 60) { latestTick(); lastTick = now }
                }
                if (!moving) {
                    // A drag can briefly report idle before the snap fling starts.
                    withFrameNanos { }
                    if (!strip.isScrollInProgress) scrubbing = false
                }
            }
        }
    }
    val decoder = remember { Dispatchers.IO.limitedParallelism(1) }
    // Keep the outgoing bitmap through the slide. Only decode the page that settles.
    val settled = !scrubbing && !pager.isScrollInProgress && pager.settledPage == index
    val original = session.lightweight && actual
    var loadedOriginal by remember(session) { mutableStateOf(false) }
    val ready = settled && loaded?.first == frame.timeUs && (!original || loadedOriginal)
    var showLoading by remember { mutableStateOf(false) }
    LaunchedEffect(session, frame.timeUs, settled, original, retry) {
        if (!settled || ready || failed) return@LaunchedEffect
        val us = frame.timeUs
        loaded = null
        try {
            val bitmap = withContext(decoder) {
                (if (original) context.decodeOriginal(video, us) else session.readFrame(us))
                    .also { it.prepareToDraw() }
            }
            loadedOriginal = original
            loaded = us to bitmap
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            failed = true
        }
    }
    LaunchedEffect(frame.timeUs, settled, ready, failed) {
        showLoading = false
        if (settled && !ready && !failed) {
            delay(180)
            showLoading = true
        }
    }
    var showZoom by remember { mutableStateOf(false) }
    LaunchedEffect(zoom) {
        snapshotFlow { zoom.value.scale }.collectLatest { scale ->
            showZoom = scale > 1f
            delay(850)
            showZoom = false
        }
    }
    // Navigation temporarily blocks taps without toggling the button's visual state.
    var buttonTime by remember(session) { mutableLongStateOf(frame.timeUs) }
    if (settled) SideEffect { buttonTime = frame.timeUs }
    val saved = vm.saved[buttonTime] == true
    val swipe = PagerDefaults.flingBehavior(state = pager, snapAnimationSpec = frameSnap)
    val saveInteraction = remember { MutableInteractionSource() }
    fun navigateEdge(i: Int) {
        if (i !in frames.indices || pager.isScrollInProgress) return
        scope.launch {
            if (motion == Motion.FULL) pager.animateScrollToPage(i, animationSpec = frameSnap)
            else pager.scrollToPage(i)
        }
    }
    LaunchedEffect(index) { vm.selected = index }
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val short = maxHeight < 530.dp
        val wide = maxWidth > 400.dp
        Column(Modifier.widthIn(max = 1000.dp).fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            Reveal(!immersive) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = if (short) 0.dp else 10.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    RoundButton(R.drawable.ic_close, "Close viewer", Color.White.copy(.10f), Color.White, action = vm::back)
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("Frame ${index+1} of ${frames.size}", fontWeight = FontWeight.Bold, fontSize = 17.sp,
                            color = Color.White)
                        Text(clock(frame.timeUs / 1000, true), color = Color.White.copy(.7f), fontSize = 13.sp)
                    }
                    TextButton(onClick = { vm.toggleFavorite(frame.timeUs) }) {
                        Crossfade(favorite, Modifier.semantics {
                            contentDescription = if (favorite) "Remove favorite" else "Favorite"
                        }, motion.spec(Timing.FADE), label = "Favorite") { marked ->
                            Text(if (marked) "★" else "☆", color = Lime, fontSize = 24.sp)
                        }
                    }
                    Box {
                        TextButton(onClick = { more = true }) { Text(stringResource(R.string.ui_more), color = Color.White) }
                        DropdownMenu(expanded = more, onDismissRequest = { more = false }) {
                            val output = vm.settings.output
                            val (w,h) = output.resolution.fit(video.width, video.height)
                            DropdownMenuItem(enabled = vm.saving == null, text = { Text("${output.format.title} · $w × $h") },
                                onClick = { more = false; options = true })
                            if (zoomEnabled) DropdownMenuItem(text = { Text(stringResource(R.string.ui_inspect_at_1_1)) },
                                onClick = { more = false; actual = true; inspection++; immersive = true })
                            if (short) DropdownMenuItem(text = { Text(if (showStrip) "Hide filmstrip" else "Show filmstrip") },
                                onClick = { more = false; showStrip = !showStrip })
                            DropdownMenuItem(text = { Text(stringResource(R.string.ui_share_photo)) }, enabled = !sharing && ready,
                                onClick = { more = false; sharing = true; scope.launch {
                                    try { context.sharePhoto(vm, frame) } finally { sharing = false }
                                } })
                            vm.locations[frame.timeUs]?.let { uri ->
                                DropdownMenuItem(text = { Text(stringResource(R.string.ui_open_saved_photo)) }, onClick = { more = false; context.openPhoto(uri, vm) })
                            }
                        }
                    }
                    if (!short && wide) Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                        if (frame.best) Text(stringResource(R.string.ui_best), color = Lime) else if (frame.pick) Box(Modifier.size(38.dp).background(Lime, CircleShape),
                            contentAlignment = Alignment.Center) {
                            Symbol(R.drawable.ic_auto_awesome, if (frame.best) "Best frame" else "AI pick", 21.dp, Ink)
                        }
                    }
                }
            }
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                HorizontalPager(state = pager, userScrollEnabled = !enlarged && !scrubbing,
                    flingBehavior = swipe, beyondViewportPageCount = 0,
                    modifier = Modifier.fillMaxSize(), key = { frames[it].timeUs }) { page ->
                    val item = frames[page]
                    val full = loaded?.takeIf { it.first == item.timeUs }?.second
                    // Blend the preview into the decoded photo without retaining a second full bitmap.
                    val clarity = remember(item.timeUs) { Animatable(if (full == null) 0f else 1f) }
                    LaunchedEffect(full, motion) {
                        if (full == null) clarity.snapTo(0f)
                        else if (motion == Motion.OFF || actual || session.thumbnails.get(item.timeUs) == null)
                            clarity.snapTo(1f)
                        else clarity.animateTo(1f, motion.spec(Timing.FADE))
                    }
                    val drawPreview by remember(clarity) { derivedStateOf { clarity.value < 1f } }
                    Box(Modifier.fillMaxSize().graphicsLayer {
                        val distance = abs((pager.currentPage - page) + pager.currentPageOffsetFraction).coerceIn(0f, 1f)
                        val scale = if (motion == Motion.FULL) 1f - .018f * distance else 1f
                        scaleX = scale
                        scaleY = scale
                    }, contentAlignment = Alignment.Center) {
                        if (full == null || drawPreview) Thumbnail(session, item, Modifier.fillMaxSize(), ContentScale.Fit, showSpinner = false)
                        if (page != index || !settled) {
                            if (full != null) Image(full.asImageBitmap(), null, Modifier.fillMaxSize(),
                                contentScale = ContentScale.Fit, filterQuality = androidx.compose.ui.graphics.FilterQuality.High)
                        } else {
                            if (full != null) Box(Modifier.fillMaxSize().graphicsLayer { alpha = clarity.value }) {
                                if (zoomEnabled) ZoomableFrame(full, page, frames.size, zoom, ::navigateEdge,
                                    actual, inspection, { immersive = !immersive },
                                    { vm.toggleFavorite(item.timeUs) })
                                else Image(full.asImageBitmap(), "Frame ${page+1}", Modifier.fillMaxSize(),
                                    contentScale = ContentScale.Fit)
                            } else if (failed) {
                                Button(onClick = { failed = false; retry++ }) { Text(stringResource(R.string.ui_retry_frame)) }
                            } else if (showLoading) CircularProgressIndicator(Modifier.size(24.dp), color = Color.White)
                            if ((!zoomEnabled || full == null) && !failed) Row(Modifier.fillMaxSize()) {
                                Box(Modifier.fillMaxHeight().weight(.25f).clickable(enabled = page > 0,
                                    onClickLabel = "Previous frame") { navigateEdge(page - 1) })
                                Box(Modifier.fillMaxHeight().weight(.5f).clickable { immersive = !immersive })
                                Box(Modifier.fillMaxHeight().weight(.25f).clickable(enabled = page < frames.lastIndex,
                                    onClickLabel = "Next frame") { navigateEdge(page + 1) })
                            }
                        }
                    }
                }
                androidx.compose.animation.AnimatedVisibility(showZoom, Modifier.align(Alignment.TopCenter),
                    enter = fadeIn(motion.spec(Timing.FADE)), exit = fadeOut(motion.spec(Timing.FADE))) {
                    Text("${(zoom.value.scale * 100).toInt()}%", Modifier.background(Ink, CircleShape).padding(8.dp),
                        color = Color.White)
                }
                if (!immersive && (index == 0 || index == frames.lastIndex)) Text(if (index == 0) "First" else "Last",
                    Modifier.align(Alignment.BottomEnd).background(Ink, CircleShape).padding(6.dp), color = Color.White, fontSize = 11.sp)
            }
            Reveal(!immersive, fromTop = false) {
                if (!short) {
                    if (frame.rules.enabled) Crossfade(frame.best to (frame.pick to frame.clear),
                        animationSpec = motion.spec(Timing.CONTROL), label = "Pick label") { (best, detail) ->
                        val (pick, clear) = detail
                        val label = when {
                            best -> "Best frame"
                            pick -> "AI pick"
                            clear -> "Clear frame"
                            else -> "Unmarked"
                        }
                        Box(Modifier.fillMaxWidth().padding(vertical = 14.dp), contentAlignment = Alignment.Center) {
                            Row(Modifier.background(if (pick) Lime else Color.White.copy(.12f), CircleShape)
                                .padding(horizontal = 14.dp, vertical = 7.dp).heightIn(min = 18.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                if (pick) {
                                    Symbol(R.drawable.ic_auto_awesome, size = 17.dp, tint = Ink)
                                    Spacer(Modifier.width(6.dp))
                                }
                                Text(label, color = if (pick) Ink else Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            }
                        }
                    }
                    if (frame.rules.enabled && frame.rules.details) {
                        val focus = if (frame.directionalBlur) "Possible motion blur" else if (frame.focus >= frame.rules.sensitivity.threshold) "Sharp" else "Soft"
                        val exposure = if (frame.exposure >= .35f) "Balanced" else if (frame.luminance < .4f) "Underexposed" else if (frame.luminance > .6f) "Overexposed" else "Clipped"
                        Text("Focus · $focus     Exposure · $exposure", color = Color.White.copy(.8f),
                            fontSize = 13.sp, modifier = Modifier.padding(bottom = 12.dp))
                    }
                }
                Reveal(!short || showStrip, fromTop = false) {
                    BoxWithConstraints(Modifier.fillMaxWidth()) {
                        val pad = ((maxWidth - 51.dp) / 2).coerceAtLeast(0.dp)
                        val stride = with(LocalDensity.current) { 51.dp.roundToPx() + 5.dp.roundToPx() }
                        // The pager is the clock for the strip, except during a direct strip gesture.
                        LaunchedEffect(pager, strip, scrubbing, stride, motion, frames.size) {
                            if (scrubbing) return@LaunchedEffect
                            snapshotFlow {
                                val fraction = if (motion == Motion.FULL) pager.currentPageOffsetFraction else 0f
                                ((pager.currentPage + fraction) * stride).roundToInt().coerceAtLeast(0)
                            }.collect { pixels ->
                                if (scrubbing) return@collect
                                val delta = pixels - strip.firstVisibleItemIndex * stride - strip.firstVisibleItemScrollOffset
                                if (abs(delta) > 2 * stride || strip.layoutInfo.totalItemsCount == 0)
                                    strip.scrollToItem((pixels / stride).coerceAtMost(frames.lastIndex), pixels % stride)
                                else if (delta != 0) strip.dispatchRawDelta(delta.toFloat())
                            }
                        }
                        LazyRow(state = strip, modifier = Modifier.nestedScroll(scrubInput),
                            flingBehavior = rememberSnapFlingBehavior(strip),
                            contentPadding = PaddingValues(horizontal = pad),
                            horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            itemsIndexed(frames, key = { _, f -> f.timeUs }) { n, f ->
                                val shape = RoundedCornerShape(11.dp)
                                val selected = n == index
                                // Keep each slot the same size so highlighting never shifts the snap point.
                                Box(Modifier.size(51.dp, 60.dp).semantics {
                                    contentDescription = "Frame ${n+1}, ${clock(f.timeUs / 1000, true)}" + if (f.pick) ", AI pick" else ""
                                    this.selected = selected
                                }.clickable {
                                    scope.launch {
                                        if (motion == Motion.FULL && abs(n - index) <= 3) pager.animateScrollToPage(n, animationSpec = frameSnap)
                                        else pager.scrollToPage(n)
                                    }
                                }
                                    .graphicsLayer {
                                        val distance = if (motion == Motion.FULL)
                                            abs((pager.currentPage - n) + pager.currentPageOffsetFraction).coerceAtMost(1f)
                                        else if (selected) 0f else 1f
                                        scaleX = 1f - .14f * distance
                                        scaleY = scaleX
                                    }
                                    .clip(shape)
                                    .then(if (selected) Modifier.border(2.dp, Lime, shape) else Modifier)) {
                                    Thumbnail(session, f, Modifier.fillMaxSize())
                                    if (f.pick) Box(Modifier.align(Alignment.BottomCenter).padding(4.dp)
                                        .size(6.dp).background(Lime, CircleShape))
                                }
                            }
                        }
                    }
                }
                Row(Modifier.widthIn(max = 400.dp).fillMaxWidth().padding(horizontal = 18.dp,
                    vertical = if (short) 2.dp else 20.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    val saving = vm.saving == buttonTime
                    val unavailable = saved || vm.saving != null || (settled && failed)
                    val fill by animateColorAsState(if (unavailable) Color.White.copy(.14f) else colors.primary,
                        motion.spec(Timing.CONTROL), label = "Save background")
                    val ink by animateColorAsState(if (unavailable) Color.White else colors.onPrimary,
                        motion.spec(Timing.CONTROL), label = "Save content")
                    Button(onClick = { tick(); vm.requestSave(listOf(frame)) }, enabled = ready && buttonTime == frame.timeUs && !unavailable,
                        interactionSource = saveInteraction,
                        modifier = Modifier.weight(1f).pressFeedback(saveInteraction, .98f).heightIn(min = if (short) 46.dp else 56.dp),
                        contentPadding = PaddingValues(6.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = fill, contentColor = ink,
                            disabledContainerColor = fill, disabledContentColor = ink)) {
                        Crossfade(saved to saving, animationSpec = motion.spec(Timing.FADE),
                            label = "Save status") { (done, busy) ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                                if (busy) CircularProgressIndicator(Modifier.size(22.dp), color = ink, strokeWidth = 2.dp)
                                else Symbol(if (done) R.drawable.ic_check else R.drawable.ic_download, size = 22.dp)
                                Spacer(Modifier.width(8.dp))
                                Text(when { done -> "Saved"; busy -> "Saving…"; else -> stringResource(R.string.save_photo) },
                                    fontFamily = Manrope, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}
