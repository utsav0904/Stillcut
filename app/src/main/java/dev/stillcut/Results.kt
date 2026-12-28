package dev.stillcut

import androidx.compose.animation.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.selection.selectable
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.*

internal class ReviewState {
    val grids = mutableMapOf<Pair<Filter, Order>, LazyGridState>()
    val columns = mutableIntStateOf(0)
    val crop = mutableStateOf(true)
}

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
    val activeGrid = remember(session, vm.filter, vm.order) {
        vm.review.grids.getOrPut(vm.filter to vm.order) { LazyGridState() }
    }
    var columns by vm.review.columns
    var crop by vm.review.crop
    var tools by remember { mutableStateOf(false) }
    var compare by remember { mutableStateOf(false) }
    var jump by remember { mutableStateOf(false) }
    var previous by remember { mutableStateOf(false) }
    var rank by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val selection = vm.checked
    fun toggle(us: Long) { if (selection.remove(us) == null) selection[us] = true }
    var detail by rememberSaveable { mutableStateOf(false) }
    val video = vm.clip ?: return
    val next = vm.range.nextRange(video.duration)?.selection(video.duration)
    var confirmNext by rememberSaveable(vm.range.startMs) { mutableStateOf(false) }
    val unsaved = vm.frames.size - vm.savedCount
    val estimated = next?.estimatedBytes(video, vm.settings.lightweight)
    val free = freeSpace(session)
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
        Confirm(stringResource(R.string.ui_next_frames), prompt, "Extract next", { confirmNext = false }) {
            confirmNext = false
            vm.nextFrames()
        }
    }
    LaunchedEffect(vm.screen) {
        if (vm.screen == Screen.GRID && vm.selected in displayed.indices && vm.selected > 0 &&
            activeGrid.layoutInfo.visibleItemsInfo.none { it.index == vm.selected }) {
            activeGrid.scrollToItem(vm.selected)
        }
    }
    if (previous) Confirm(stringResource(R.string.ui_previous_frames), "Re-extract the previous range? This replaces the current previews.", "Extract",
        { previous = false }) { previous = false; vm.previousFrames() }
    if (jump) JumpDialog(displayed, { jump = false }) { index ->
        jump = false
        scope.launch {
            if (motion == Motion.FULL && kotlin.math.abs(index - activeGrid.firstVisibleItemIndex) < 40)
                activeGrid.animateScrollToItem(index)
            else activeGrid.scrollToItem(index)
        }
    }
    if (compare) CompareDialog(session, vm.frames.filter { selection.containsKey(it.timeUs) }) { compare = false }
    if (rank) AlertDialog(modifier = Modifier.dialogEntrance(), onDismissRequest = { rank = false }, title = { Heading(stringResource(R.string.ui_re_rank_frames)) }, text = {
        Column {
            Sensitivity.entries.forEach { level ->
                TextButton(onClick = { vm.rerank(ai.copy(sensitivity = level)); rank = false }) { Text(level.title) }
            }
            TextButton(onClick = { vm.rerank(ai.copy(scenes = !ai.scenes)); rank = false }) {
                Text(if (ai.scenes) "Pick per second" else "Pick per scene")
            }
        }
    }, confirmButton = { TextButton(onClick = { rank = false }) { Text(stringResource(R.string.ui_close)) } })
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 14.dp, bottom = 16.dp),
            verticalAlignment = Alignment.CenterVertically) {
            RoundButton(R.drawable.ic_arrow_back, "Back to preview", action = vm::back)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Heading(stringResource(R.string.ui_frames))
                Text(vm.range.label,
                    fontSize = 13.sp, color = colors.onSurfaceVariant)
            }
            if (next != null) {
                FilledTonalButton(
                    enabled = vm.saving == null && vm.screen == Screen.GRID,
                    contentPadding = PaddingValues(horizontal = 12.dp),
                    onClick = {
                        tick()
                        if (unsaved > 0 || warnStorage) confirmNext = true else vm.nextFrames()
                    }
                ) { Text(stringResource(R.string.ui_next_frames), fontFamily = Manrope, fontWeight = FontWeight.Bold, fontSize = 13.sp) }
            }
            Box {
                TextButton(onClick = { tools = true }) { Text(stringResource(R.string.ui_more)) }
                DropdownMenu(expanded = tools, onDismissRequest = { tools = false }) {
                    @Composable fun option(label: String, action: () -> Unit) {
                        DropdownMenuItem(text = { Text(label) }, onClick = { tools = false; action() })
                    }
                    if (vm.previous != null && vm.saving == null) option(stringResource(R.string.ui_previous_frames_more)) { previous = true }
                    if (displayed.isNotEmpty()) {
                        option(stringResource(R.string.ui_jump_to_frame_or_time)) { jump = true }
                        option(stringResource(R.string.ui_select_all_visible)) { displayed.forEach { selection[it.timeUs] = true } }
                    }
                    if (picks > 0) {
                        if (vm.saving == null) option(stringResource(R.string.ui_save_all_ai_picks)) { vm.requestSave(vm.frames.filter { it.pick }) }
                        option(stringResource(R.string.ui_best_pick)) {
                            vm.filter = Filter.PICKS
                            vm.view(vm.visible.indexOfFirst { it.best }.takeIf { it >= 0 }
                                ?: vm.visible.indices.maxBy { vm.visible[it].quality })
                        }
                    }
                    if (ai.enabled) {
                        if (vm.range.mode == Mode.ALL) option(stringResource(R.string.ui_re_rank_frames)) { rank = true }
                        option(stringResource(R.string.ui_how_ai_picks_work)) { detail = true }
                        Order.entries.forEach { o -> option("Sort by ${o.title.lowercase()}") { vm.order = o; vm.selected = 0 } }
                    }
                    option(if (crop) "Show entire photos" else "Crop thumbnails") { crop = !crop }
                    for (n in listOf(2, 3, 4, 0)) option(if (n == 0) "Automatic columns" else "$n columns") { columns = n }
                }
            }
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
                    Filter.FAVORITES -> "Favorites  ${vm.favoriteCount}"
                    Filter.SAVED -> "Saved  ${vm.frames.size - unsaved}"
                }
                val bg by animateColorAsState(if (selected) colors.primary else colors.surfaceContainer,
                    animationSpec = motion.spec(Timing.CONTROL), label = "Filter")
                val fg by animateColorAsState(if (selected) colors.onPrimary else colors.onSurfaceVariant,
                    motion.spec(Timing.CONTROL), label = "Filter text")
                Row(Modifier.clip(CircleShape).background(bg).selectable(selected, role = Role.Tab) { if (!selected) tick(); vm.filter = f; vm.selected = 0 }
                    .padding(horizontal = 16.dp).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (f == Filter.PICKS) {
                        Symbol(R.drawable.ic_auto_awesome, size = 17.dp, tint = fg)
                        Spacer(Modifier.width(6.dp))
                    }
                    Text(label, color = fg, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        Reveal(selection.isNotEmpty()) {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp)) {
                TextButton(onClick = { selection.clear() }) { Text("Clear (${selection.size})") }
                TextButton(enabled = vm.saving == null, onClick = {
                    vm.requestSave(vm.frames.filter { selection.containsKey(it.timeUs) })
                }) { Text(stringResource(R.string.ui_save_selected)) }
                if (selection.size == 2) TextButton(onClick = { compare = true }) { Text(stringResource(R.string.ui_compare)) }
            }
        }
        if (displayed.isEmpty()) {
            Column(Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally) {
                val emptyPicks = vm.filter == Filter.PICKS
                Symbol(if (emptyPicks) R.drawable.ic_auto_awesome else R.drawable.ic_photo_library,
                    size = 44.dp, tint = colors.primary)
                Spacer(Modifier.height(15.dp))
                Heading(if (emptyPicks) "No clear picks" else if (vm.filter == Filter.FAVORITES) "No favorites" else "No saved frames")
                Spacer(Modifier.height(8.dp))
                Text(if (emptyPicks) noPicksMessage(vm.frames, ai)
                    else if (vm.filter == Filter.FAVORITES) "Open a frame and tap Favorite." else "Open a frame and tap Save to gallery to keep it.",
                    color = colors.onSurfaceVariant, textAlign = TextAlign.Center, lineHeight = 23.sp)
                TextButton(onClick = { vm.filter = Filter.ALL }) { Text(stringResource(R.string.ui_view_all_frames)) }
            }
        } else {
            Box(Modifier.weight(1f)) {
                LazyVerticalGrid(if (columns == 0) GridCells.Adaptive(111.dp) else GridCells.Fixed(columns), state = activeGrid,
                    modifier = Modifier.fillMaxSize().pointerInput(activeGrid, displayed) {
                        var previousIndex = -1
                        var adding = true
                        fun selectAt(point: Offset) {
                            val index = activeGrid.layoutInfo.visibleItemsInfo.firstOrNull {
                                point.x >= it.offset.x && point.x < it.offset.x + it.size.width &&
                                    point.y >= it.offset.y && point.y < it.offset.y + it.size.height
                            }?.index ?: return
                            if (previousIndex == index || index !in displayed.indices) return
                            val us = displayed[index].timeUs
                            if (previousIndex == -1) { adding = us !in selection; tick() }
                            if (adding) selection[us] = true else selection.remove(us)
                            previousIndex = index
                        }
                        detectDragGesturesAfterLongPress(onDragStart = { previousIndex = -1; selectAt(it) }) { change, _ ->
                            change.consume()
                            selectAt(change.position)
                        }
                    },
                    contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    itemsIndexed(displayed, key = { _, frame -> frame.timeUs }) { index, frame ->
                        Box((if (motion == Motion.FULL) Modifier.animateItem(
                            fadeInSpec = motion.spec(Timing.FADE), placementSpec = motion.spec(Timing.RESIZE),
                            fadeOutSpec = motion.spec(Timing.FADE)) else Modifier).aspectRatio(.94f).clip(RoundedCornerShape(16.dp))
                            .background(colors.surfaceContainer)
                            .then(if (frame.timeUs in selection) Modifier.border(4.dp, colors.primary, RoundedCornerShape(16.dp)) else Modifier)
                            .semantics {
                                this.selected = frame.timeUs in selection
                                customActions = listOf(CustomAccessibilityAction("Toggle selection") { toggle(frame.timeUs); true })
                            }.clickable { if (selection.isEmpty()) vm.view(index) else toggle(frame.timeUs) }) {
                            Thumbnail(session, frame, Modifier.fillMaxSize(), if (crop) ContentScale.Crop else ContentScale.Fit)
                            androidx.compose.animation.AnimatedVisibility(frame.timeUs in selection,
                                Modifier.align(Alignment.Center), enter = fadeIn(motion.spec(Timing.FADE)),
                                exit = fadeOut(motion.spec(Timing.FADE))) {
                                Box(Modifier.background(Ink, CircleShape).padding(4.dp)) {
                                    Symbol(R.drawable.ic_check, "Selected", 22.dp, Lime)
                                }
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
                            Text(clock(frame.timeUs / 1000, true),
                                Modifier.align(Alignment.BottomStart).padding(7.dp)
                                    .background(Color.Black.copy(.60f), CircleShape).padding(horizontal = 8.dp, vertical = 3.dp),
                                fontWeight = FontWeight.Bold, fontSize = 11.sp, color = Color.White)
                        }
                    }
                }
                if (displayed.size > 100) {
                    val first by remember(activeGrid) { derivedStateOf { activeGrid.firstVisibleItemIndex } }
                    if (activeGrid.isScrollInProgress) Text("${first + 1} / ${displayed.size}",
                        Modifier.align(Alignment.CenterEnd).background(Ink, CircleShape).padding(10.dp), color = Color.White)
                }
            }
        }
    }
    if (detail) AlertDialog(modifier = Modifier.dialogEntrance(), onDismissRequest = { detail = false }, title = { Heading(stringResource(R.string.ui_ai_picks)) },
        text = { Text(buildString {
            append("The on-device model looks for sharp detail")
            append(if (ai.exposure) " and good exposure. " else ". ")
            append("A sparkle marks a recommended frame. ")
            if (ai.skipSimilar) append("Similar nearby shots are skipped. ")
            if (ai.highlightBest) append("Best marks the highest-scoring pick. ")
            append("\n\nTap a frame to see it in full. Swipe or tap either edge to move between frames.")
        }, fontFamily = Manrope, lineHeight = 22.sp) },
        confirmButton = { TextButton(onClick = { detail = false }) { Text(stringResource(R.string.ui_got_it)) } })
}
