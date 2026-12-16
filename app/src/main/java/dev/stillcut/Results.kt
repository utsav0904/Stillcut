package dev.stillcut

import androidx.compose.animation.*
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.pager.HorizontalPager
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest
import java.io.IOException

private fun noPicksMessage(frames: List<Frame>, ai: AiOptions): String = when {
    ai.exposure && frames.any { it.focus >= ai.sensitivity.threshold } ->
        "Sharp detail was detected, but exposure was too low or high. Try a different range or turn off Prioritize exposure in Settings → AI picks."
    ai.sensitivity != Sensitivity.RELAXED && frames.any {
        it.focus >= Sensitivity.RELAXED.threshold && (!ai.exposure || it.exposure >= .35f)
    } -> "Try Relaxed sensitivity in Settings → AI picks and extract this range again."
    else -> "There wasn’t enough sharp detail in this range. Try a steadier moment or a longer interval."
}

@Composable
fun Results(vm: Studio) {
    val session = vm.previews ?: return
    val displayed = vm.visible
    val motion = vm.settings.motion
    val tick = rememberTick()
    val ai = vm.settings.ai
    val picks = remember(vm.frames) { vm.frames.count { it.pick } }
    val grid = rememberLazyGridState()
    var detail by rememberSaveable { mutableStateOf(false) }
    val video = vm.clip ?: return
    val next = vm.range.nextRange(video.duration)?.selection(video.duration)
    var confirmNext by rememberSaveable(vm.range.startMs) { mutableStateOf(false) }
    val unsaved = vm.frames.size - vm.frames.count { vm.saved[it.timeUs] == true }
    val estimated = next?.estimatedBytes(video)
    val context = LocalContext.current
    val free = remember(vm.range) { context.cacheDir.usableSpace }
    val warnStorage = vm.settings.warnLarge && needsStorageWarning(estimated, free)
    if (confirmNext && next != null) {
        val prompt = buildString {
            append("Extract ${next.label}?")
            if (unsaved > 0) {
                append("\n\nThis replaces $unsaved unsaved ${if (unsaved == 1) "frame" else "frames"}. Saved photos will stay in your gallery.")
            }
            if (warnStorage) {
                append("\n\n")
                append(if (estimated == null) "Temporary space is unknown." else "Estimated temporary space is ${fileSize(estimated)}.")
            }
        }
        Confirm("Next frames", prompt, "Extract next", { confirmNext = false }) {
            confirmNext = false
            vm.nextFrames()
        }
    }
    LaunchedEffect(vm.filter) { if (displayed.isNotEmpty()) grid.scrollToItem(0) }
    LaunchedEffect(vm.screen) {
        if (vm.screen == Screen.GRID && vm.selected in displayed.indices &&
            grid.layoutInfo.visibleItemsInfo.none { it.index == vm.selected }) {
            grid.scrollToItem(vm.selected)
        }
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 14.dp, bottom = 16.dp),
            verticalAlignment = Alignment.CenterVertically) {
            RoundButton(R.drawable.ic_arrow_back, "Back to preview", action = vm::back)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Heading("Frames")
                Text(vm.range.label,
                    fontSize = 13.sp, color = colors.onSurfaceVariant)
            }
            if (next != null) {
                FilledTonalButton(
                    enabled = vm.saving == null && vm.opening == null && vm.screen == Screen.GRID,
                    contentPadding = PaddingValues(horizontal = 12.dp),
                    onClick = {
                        tick()
                        if (unsaved > 0 || warnStorage) confirmNext = true else vm.nextFrames()
                    }
                ) { Text("Next frames", fontFamily = Manrope, fontWeight = FontWeight.Bold, fontSize = 13.sp) }
            }
            if (ai.enabled) RoundButton(R.drawable.ic_info, "How AI picks work") { detail = true }
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (f in Filter.entries) {
                if (f == Filter.PICKS && !ai.enabled) continue
                val selected = vm.filter == f
                val label = when (f) {
                    Filter.ALL -> "All  ${vm.frames.size}"
                    Filter.PICKS -> "AI picks  $picks"
                    Filter.SAVED -> "Saved  ${vm.frames.size - unsaved}"
                }
                val bg by animateColorAsState(if (selected) colors.primary else colors.surfaceContainer,
                    animationSpec = tween(motion.duration(180)), label = "Filter")
                val fg = if (selected) colors.onPrimary else colors.onSurfaceVariant
                Row(Modifier.clip(CircleShape).background(bg).clickable { if (!selected) tick(); vm.filter = f; vm.selected = 0 }
                    .padding(horizontal = 16.dp).heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (f == Filter.PICKS) {
                        Symbol(R.drawable.ic_auto_awesome, size = 17.dp, tint = fg)
                        Spacer(Modifier.width(6.dp))
                    }
                    Text(label, color = fg, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        if (displayed.isEmpty()) {
            Column(Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally) {
                val emptyPicks = vm.filter == Filter.PICKS
                Symbol(if (emptyPicks) R.drawable.ic_auto_awesome else R.drawable.ic_photo_library,
                    size = 44.dp, tint = colors.primary)
                Spacer(Modifier.height(15.dp))
                Heading(if (emptyPicks) "No clear picks" else "No saved frames")
                Spacer(Modifier.height(8.dp))
                Text(if (emptyPicks) noPicksMessage(vm.frames, ai)
                    else "Open a frame and tap Save to gallery to keep it.",
                    color = colors.onSurfaceVariant, textAlign = TextAlign.Center, lineHeight = 23.sp)
                TextButton(onClick = { vm.filter = Filter.ALL }) { Text("View all frames") }
            }
        } else {
            LazyVerticalGrid(GridCells.Adaptive(111.dp), state = grid,
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                itemsIndexed(displayed, key = { _, frame -> frame.timeUs }) { index, frame ->
                    Box((if (motion == Motion.FULL) Modifier.animateItem() else Modifier).aspectRatio(.94f).clip(RoundedCornerShape(16.dp))
                        .background(colors.surfaceContainer).clickable { vm.view(index) }) {
                        Thumbnail(session, frame, Modifier.fillMaxSize())
                        if (vm.opening == frame.timeUs) {
                            CircularProgressIndicator(Modifier.align(Alignment.Center).size(24.dp), color = Color.White, strokeWidth = 2.dp)
                        }
                        if (frame.pick) {
                            Row(Modifier.align(Alignment.TopStart).padding(7.dp)
                                .background(Lime, CircleShape).padding(5.dp), verticalAlignment = Alignment.CenterVertically) {
                                Symbol(R.drawable.ic_auto_awesome, if (frame.best) "Best frame" else "AI pick", 18.dp, Ink)
                                if (frame.best) Text(" Best ", color = Ink, fontWeight = FontWeight.ExtraBold, fontSize = 11.sp)
                            }
                        }
                        if (vm.saved[frame.timeUs] == true) {
                            Box(Modifier.align(Alignment.TopEnd).padding(7.dp).background(Ink, CircleShape).padding(4.dp)) {
                                Symbol(R.drawable.ic_check, "Saved", 16.dp, Color.White)
                            }
                        }
                        Text(clock(frame.timeUs / 1000, vm.range.mode == Mode.ALL),
                            Modifier.align(Alignment.BottomStart).padding(7.dp)
                                .background(Color.Black.copy(.60f), CircleShape).padding(horizontal = 8.dp, vertical = 3.dp),
                            fontWeight = FontWeight.Bold, fontSize = 11.sp, color = Color.White)
                    }
                }
            }
        }
    }
    if (detail) AlertDialog(onDismissRequest = { detail = false }, title = { Heading("AI picks") },
        text = { Text(buildString {
            append("The on-device model looks for sharp detail")
            append(if (ai.exposure) " and good exposure. " else ". ")
            append("A sparkle marks a recommended frame. ")
            if (ai.skipSimilar) append("Similar nearby shots are skipped. ")
            if (ai.highlightBest) append("Best marks the highest-scoring pick. ")
            append("\n\nTap a frame to see it in full. Swipe or tap either edge to move between frames.")
        }, fontFamily = Manrope, lineHeight = 22.sp) },
        confirmButton = { TextButton(onClick = { detail = false }) { Text("Got it") } })
}

@Composable
private fun Thumbnail(session: PreviewStore, frame: Frame, modifier: Modifier, scale: ContentScale = ContentScale.Crop) {
    val image by produceState<android.graphics.Bitmap?>(null, session, frame.timeUs) {
        value = withContext(Dispatchers.IO) {
            // A grid can leave composition while its final thumbnail is being read.
            try { session.readFrame(frame.timeUs, thumbnail = true) } catch (_: IOException) { null }
        }
    }
    image?.let { Image(it.asImageBitmap(), null, modifier, contentScale = scale) }
}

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
    val zoomEnabled = vm.settings.zoomEnabled
    val zoom = remember(frame.timeUs, zoomEnabled) { mutableStateOf(FrameZoom()) }
    val enlarged by remember(zoom) { derivedStateOf { zoom.value.scale > 1f } }
    val strip = rememberLazyListState(initialFirstVisibleItemIndex = index)
    var scrubbing by remember { mutableStateOf(false) }
    val latestTick by rememberUpdatedState(tick)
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
                    latestTick()
                }
                if (!moving) {
                    // A drag can briefly report idle before the snap fling starts.
                    withFrameNanos { }
                    if (!strip.isScrollInProgress) scrubbing = false
                }
            }
        }
    }
    // Bound concurrent full-size decodes during a fast fling.
    val decoder = remember { Dispatchers.IO.limitedParallelism(2) }
    var lastShown by remember(session) { mutableStateOf<android.graphics.Bitmap?>(null) }
    val saved = vm.saved[frame.timeUs] == true
    fun go(i: Int) {
        if (i in frames.indices) scope.launch {
            if (motion == Motion.FULL) pager.animateScrollToPage(i) else pager.scrollToPage(i)
        }
    }
    LaunchedEffect(index) { vm.selected = index }
    LaunchedEffect(pager.settledPage) {
        if (vm.preparedFrame(frames[pager.settledPage].timeUs) == null) vm.releasePrepared()
    }
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val short = maxHeight < 530.dp
        Column(Modifier.widthIn(max = 1000.dp).fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = if (short) 0.dp else 10.dp),
                verticalAlignment = Alignment.CenterVertically) {
                RoundButton(R.drawable.ic_close, "Close viewer", Color.White.copy(.10f), Color.White, action = vm::back)
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Frame ${index+1} of ${frames.size}", fontWeight = FontWeight.Bold, fontSize = 17.sp,
                        color = Color.White)
                    Text(clock(frame.timeUs / 1000, true), color = Color.White.copy(.7f), fontSize = 13.sp)
                }
                Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                    if (frame.pick) Box(Modifier.size(38.dp).background(Lime, CircleShape),
                        contentAlignment = Alignment.Center) {
                        Symbol(R.drawable.ic_auto_awesome, if (frame.best) "Best frame" else "AI pick", 21.dp, Ink)
                    }
                }
            }
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                HorizontalPager(state = pager, userScrollEnabled = !enlarged && !scrubbing,
                    beyondViewportPageCount = if (scrubbing) 0 else 1,
                    modifier = Modifier.fillMaxSize(), key = { frames[it].timeUs }) { page ->
                    val item = frames[page]
                    var failed by remember(item.timeUs) { mutableStateOf(false) }
                    val image by produceState(vm.preparedFrame(item.timeUs), session, item.timeUs) {
                        if (value == null) {
                            try {
                                value = withContext(decoder) {
                                    session.readFrame(item.timeUs).also { it.prepareToDraw() }
                                }
                            } catch (e: Exception) {
                                if (e is CancellationException) throw e
                                failed = true
                            }
                        }
                    }
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        val full = image
                        // Keep the last decoded photo on screen between 4K frames while dragging.
                        if (page == index && full != null) SideEffect { lastShown = full }
                        if (full != null && zoomEnabled && page == index) {
                            ZoomableFrame(full, page, frames.size, zoom, ::go)
                        } else if (full != null) {
                            Image(full.asImageBitmap(), "Frame ${page+1}", Modifier.fillMaxSize(),
                                contentScale = ContentScale.Fit, filterQuality = androidx.compose.ui.graphics.FilterQuality.High)
                        } else if (scrubbing && page == index && lastShown != null) {
                            lastShown?.let {
                                Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                            }
                        } else if (failed) {
                            Text("Couldn’t open frame", color = Color.White)
                        } else CircularProgressIndicator(Modifier.size(26.dp), color = Color.White, strokeWidth = 2.dp)
                        if (!zoomEnabled || full == null) Row(Modifier.fillMaxSize()) {
                            Box(Modifier.fillMaxHeight().weight(.25f).clickable(enabled = page > 0,
                                onClickLabel = "Previous frame") { go(page - 1) })
                            Spacer(Modifier.weight(.5f))
                            Box(Modifier.fillMaxHeight().weight(.25f).clickable(enabled = page < frames.lastIndex,
                                onClickLabel = "Next frame") { go(page + 1) })
                        }
                    }
                }
            }
            if (!short) {
                if (frame.rules.enabled) Crossfade(frame.best to (frame.pick to frame.clear),
                    animationSpec = tween(motion.duration(180)), label = "Pick label") { (best, detail) ->
                    val (pick, clear) = detail
                    val label = when {
                        best -> "Best frame"
                        pick -> "AI pick"
                        clear -> "Clear frame"
                        else -> "Unmarked"
                    }
                    Row(Modifier.padding(vertical = 14.dp)
                        .background(if (pick) Lime else Color.White.copy(.12f), CircleShape)
                        .padding(horizontal = 14.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (pick) {
                            Symbol(R.drawable.ic_auto_awesome, size = 17.dp, tint = Ink)
                            Spacer(Modifier.width(6.dp))
                        }
                        Text(label, color = if (pick) Ink else Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    }
                }
                if (frame.rules.enabled && frame.rules.details) {
                    val focus = if (frame.focus >= frame.rules.sensitivity.threshold) "Sharp" else "Soft"
                    val exposure = if (frame.exposure >= .35f) "Balanced" else "Low detail"
                    Text("Focus · $focus     Exposure · $exposure", color = Color.White.copy(.8f),
                        fontSize = 13.sp, modifier = Modifier.padding(bottom = 12.dp))
                }
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val pad = ((maxWidth - 51.dp) / 2).coerceAtLeast(0.dp)
                    LaunchedEffect(index, scrubbing) {
                        if (!scrubbing) {
                            if (motion == Motion.FULL) strip.animateScrollToItem(index) else strip.scrollToItem(index)
                        }
                    }
                    LazyRow(state = strip, modifier = Modifier.nestedScroll(scrubInput),
                        flingBehavior = rememberSnapFlingBehavior(strip),
                        contentPadding = PaddingValues(horizontal = pad),
                        horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        itemsIndexed(frames, key = { _, f -> f.timeUs }) { n, f ->
                            val shape = RoundedCornerShape(11.dp)
                            val selected = n == index
                            val scale by animateFloatAsState(
                                targetValue = if (selected) 1f else .86f,
                                animationSpec = tween(motion.duration(140)),
                                label = "Filmstrip thumbnail scale"
                            )
                            // Keep each slot the same size so highlighting never shifts the snap point.
                            Box(Modifier.size(51.dp, 60.dp).clickable { go(n) }
                                .graphicsLayer {
                                    scaleX = scale
                                    scaleY = scale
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
                val saving = vm.saving == frame.timeUs
                Button(onClick = { tick(); vm.save(frame) }, enabled = !scrubbing && !saved && vm.saving == null,
                    modifier = Modifier.weight(1f).heightIn(min = if (short) 46.dp else 56.dp),
                    contentPadding = PaddingValues(6.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = colors.primary, contentColor = colors.onPrimary,
                        disabledContainerColor = Color.White.copy(.14f), disabledContentColor = Color.White)) {
                    if (saving) CircularProgressIndicator(Modifier.size(20.dp), color = Color.White, strokeWidth = 2.dp)
                    else Crossfade(saved, animationSpec = tween(motion.duration(170)), label = "Saved state") {
                        Symbol(if (it) R.drawable.ic_check else R.drawable.ic_download, size = 22.dp)
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(when { saved -> "Saved"; saving -> "Saving…"; else -> "Save to gallery" },
                        fontFamily = Manrope, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                }
            }
        }
    }
}
