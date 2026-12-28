package dev.stillcut

import android.graphics.Bitmap
import androidx.compose.ui.semantics.*
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animate
import androidx.compose.ui.graphics.graphicsLayer
import kotlinx.coroutines.launch
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.ui.draw.rotate
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RangeSheet(vm: Studio, clip: Clip, position: Long, preview: (Long) -> Unit,
               measured: (Int) -> Unit, close: () -> Unit, extract: () -> Unit) {
    val range = vm.draft
    val selection = range.selection(clip.duration)
    val prefs = vm.settings
    val tick = rememberTick()
    var warning by rememberSaveable { mutableStateOf(false) }
    val estimated = selection?.estimatedBytes(clip, prefs.lightweight)
    val free = freeSpace(clip)
    var magnify by rememberSaveable { mutableStateOf(false) }
    val moving = remember { mutableStateMapOf<String, Boolean>() }
    val settling = moving.values.any { it }
    var editingStart by rememberSaveable { mutableStateOf<Boolean?>(null) }
    fun change(start: Boolean, time: Long) {
        vm.draft = vm.draft.change(start, time)
    }
    fun finish(start: Boolean) {
        val draft = vm.draft
        val time = if (start) draft.startMs else (draft.selection(clip.duration)?.endMs ?: draft.endMs) - 1
        if (time in 0 until clip.duration) preview(time)
    }
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    fun collapse() {
        if (prefs.motion != Motion.FULL) close()
        else scope.launch {
            sheet.hide()
            if (!sheet.isVisible) close()
        }
    }
    ModalBottomSheet(onDismissRequest = close, sheetState = sheet,
        containerColor = colors.surface, scrimColor = Color.Black.copy(alpha = .19f),
        dragHandle = {
            Box(Modifier.fillMaxWidth().height(36.dp).clickable(onClick = ::collapse), contentAlignment = Alignment.Center) {
                Box(Modifier.rotate(180f)) { Symbol(R.drawable.ic_keyboard_arrow_up, "Collapse time range", 30.dp, colors.onSurfaceVariant) }
            }
        }) {
        Column(Modifier.fillMaxWidth().onSizeChanged { measured(it.height) }.verticalScroll(rememberScrollState())
            .padding(start = 22.dp, end = 22.dp, bottom = 22.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Heading(stringResource(R.string.ui_time_range), Modifier.weight(1f))
                TextButton(onClick = { magnify = !magnify }) { Text(if (magnify) "Fit clip" else "Magnify") }
                TextButton(enabled = !settling, onClick = {
                    vm.draft = prefs.initialRange(clip.duration)
                    tick()
                    magnify = false
                    preview(0L)
                }) { Text(stringResource(R.string.ui_reset), fontWeight = FontWeight.Bold, fontFamily = Manrope) }
            }
            Spacer(Modifier.height(8.dp))
            Filmstrip(vm.timeline, clip.duration, range, magnify, ::change, ::finish)
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                rangePresets.forEach { seconds ->
                    TextButton(enabled = !settling, onClick = {
                        val start = if (seconds == 0) 0L else range.startMs.coerceIn(0, clip.duration-1)
                        vm.draft = range.copy(startMs = start, endMs = if (seconds == 0) clip.duration
                            else minOf(clip.duration, start + seconds * 1000L))
                        magnify = false
                        finish(false)
                    }) { Text(if (seconds == 0) "Whole clip" else "${seconds}s") }
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                for (start in listOf(true, false)) {
                    if (!start) Box(Modifier.width(26.dp), contentAlignment = Alignment.Center) {
                        Symbol(R.drawable.ic_arrow_forward, size = 18.dp, tint = colors.onSurfaceVariant)
                    }
                    TimeWheels(
                        start, range, clip.duration, Modifier.weight(1f),
                        edit = { editingStart = start },
                        motion = { label, active -> moving[label] = active },
                        changed = { unit, digit ->
                            val current = if (start) vm.draft.startMs else vm.draft.endMs
                            change(start, unit.replace(current, digit))
                            finish(start)
                        }
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth().background(colors.surfaceContainer, CircleShape).padding(horizontal = 4.dp)) {
                Mode.entries.forEach { mode ->
                    val selected = range.mode == mode
                    val bg by animateColorAsState(if (selected) colors.primaryContainer else Color.Transparent,
                        animationSpec = prefs.motion.spec(Timing.CONTROL), label = "Mode")
                    Row(Modifier.weight(1f).clip(CircleShape)
                        .selectable(selected, role = Role.RadioButton) {
                            if (!selected) tick()
                            vm.draft = vm.draft.copy(mode = mode)
                        }
                        .padding(vertical = 4.dp).background(bg, CircleShape)
                        .heightIn(min = 40.dp), horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically) {
                        val color by animateColorAsState(if (selected) colors.onPrimaryContainer else colors.onSurfaceVariant,
                            prefs.motion.spec(Timing.CONTROL), label = "Mode label")
                        val check = animateFloatAsState(if (selected) 1f else 0f,
                            prefs.motion.spec(Timing.FADE), label = "Mode check")
                        Box(Modifier.graphicsLayer { alpha = check.value }) {
                            Symbol(R.drawable.ic_check, size = 16.dp, tint = color)
                        }
                        Spacer(Modifier.width(6.dp))
                        Text(when {
                            mode == Mode.ALL -> "All frames"
                            range.interval == 1 -> "Every second"
                            else -> "Every ${range.interval}s"
                        },
                            color = color, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    }
                }
            }
            Reveal(range.mode == Mode.SECOND) {
                NumberChoice(stringResource(R.string.ui_interval_seconds), range.interval, 1..60) {
                    vm.draft = vm.draft.copy(interval = it)
                }
            }
            val editingError = range.error(clip.duration)
            val hint = if (selection == null) editingError.orEmpty() else buildString {
                append(clock(selection.length, true))
                val count = selection.estimatedFrames(clip.fps)
                if (count != null) append(if (range.mode == Mode.SECOND) " · up to $count frames" else " · ~$count frames")
                if (estimated != null) append(" · ~${fileSize(estimated)} temporary")
                if (selection.endMs != range.endMs) append("\nIncludes clip end at ${clock(clip.duration, true)}.")
                if (range.mode == Mode.SECOND) append(if (prefs.ai.enabled) "\nSharpest per interval" else "\nFirst per interval")
            }
            Text(hint, Modifier.fillMaxWidth().animateContentSize(prefs.motion.spec(Timing.RESIZE)).padding(top = 8.dp, bottom = 12.dp),
                color = if (editingError != null) colors.error else colors.onSurfaceVariant, fontSize = 14.sp)
            Action(stringResource(R.string.extract), R.drawable.ic_auto_awesome_motion, compact = true,
                enabled = selection != null, settling = settling) {
                if (prefs.warnLarge && needsStorageWarning(estimated, free)) warning = true else extract()
            }
        }
    }
    if (warning) {
        val estimate = if (estimated == null) "This clip’s frame rate is unknown."
            else "This range may need about ${fileSize(estimated)} of temporary space."
        Confirm(stringResource(R.string.ui_check_available_space), "$estimate You have ${fileSize(free)} free. Shorten the range or use interval mode to save space.",
            "Extract anyway", { warning = false }) {
            warning = false
            extract()
        }
    }
    editingStart?.let { start ->
        val high = if (start) clip.duration - 1 else clip.duration
        EditTime(start, if (start) range.startMs else range.endMs, position, 0L..high,
            cancel = { editingStart = null }) { time ->
            change(start, time)
            finish(start)
            editingStart = null
        }
    }
}

@Composable
private fun Filmstrip(images: List<Bitmap>, duration: Long, range: TimeRange, magnify: Boolean,
                     change: (Boolean,Long) -> Unit, finished: (Boolean) -> Unit) {
    val latest by rememberUpdatedState(range)
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    var dragging by remember { mutableStateOf(false) }
    var window by remember(duration) { mutableStateOf(0L to duration) }
    val motion = LocalPreferences.current.motion
    LaunchedEffect(magnify, range, dragging, motion) {
        if (dragging) return@LaunchedEffect
        val length = (abs(range.endMs - range.startMs) * 3).coerceIn(minOf(2000L, duration), duration)
        val first = ((range.startMs + range.endMs - length) / 2).coerceIn(0L, duration-length)
        val target = if (magnify) first to first + length else 0L to duration
        val from = window
        if (from == target) return@LaunchedEffect
        if (motion == Motion.FULL) {
            animate(0f, 1f, animationSpec = motion.spec(Timing.RESIZE)) { t, _ ->
                fun between(a: Long, b: Long) = a + ((b - a) * t.toDouble()).roundToLong()
                window = between(from.first, target.first) to between(from.second, target.second)
            }
        }
        window = target
    }
    val origin = window.first
    val span = window.second - origin
    fun adjust(start: Boolean, delta: Long): Boolean {
        val at = if (start) latest.startMs else latest.endMs
        change(start, (at + delta).coerceIn(0, duration))
        finished(start)
        return true
    }
    BoxWithConstraints(Modifier.fillMaxWidth().height(62.dp)
        .semantics {
            contentDescription = "Range ${clock(range.startMs, true)} to ${clock(range.endMs, true)}"
            customActions = listOf(
                CustomAccessibilityAction("Start earlier") { adjust(true, -100) },
                CustomAccessibilityAction("Start later") { adjust(true, 100) },
                CustomAccessibilityAction("End earlier") { adjust(false, -100) },
                CustomAccessibilityAction("End later") { adjust(false, 100) })
        }
        .pointerInput(duration, rtl) {
            awaitEachGesture {
                val down = awaitFirstDown()
                dragging = true
                // Freeze the visible interval under the finger, even if a zoom was in progress.
                val origin = window.first
                val span = window.second - origin
                try {
                    val inset = 9.dp.toPx()
                    val width = (size.width - 2 * inset).coerceAtLeast(1f)
                    fun time(x: Float): Long {
                        val px = if (rtl) size.width - x else x
                        return (origin + ((px-inset)/width * span).roundToLong()).coerceIn(origin, origin + span)
                    }
                    val at = time(down.position.x)
                    val first = latest.startMs.coerceIn(0, duration)
                    val last = latest.endMs.coerceIn(0, duration)
                    val margin = (18.dp.toPx() / width * span).toLong()
                    val slide = at > first + margin && at < last - margin
                    val start = if (abs(last-first) < margin && abs(at-first) <= margin)
                        down.position.y < size.height/2 else abs(at-first) < abs(at-last)
                    down.consume()
                    do {
                        val finger = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                        finger.consume()
                        val current = time(finger.position.x)
                        if (slide) {
                            val shift = (current-at).coerceIn(-first, duration-last)
                            change(true, first+shift)
                            change(false, last+shift)
                        } else change(start, current)
                    } while (finger.pressed)
                    finished(slide || start)
                } finally { dragging = false }
            }
        }) {
        val first = range.startMs.coerceIn(origin, origin + span)
        val last = (range.selection(duration)?.endMs ?: range.endMs).coerceIn(origin, origin + span)
        val left = (maxWidth - 18.dp) * ((minOf(first, last)-origin).toFloat() / span)
        val right = (maxWidth - 18.dp) * ((maxOf(first, last)-origin).toFloat() / span)
        val overlap = right-left < 18.dp
        val shape = RoundedCornerShape(12.dp)
        Row(Modifier.padding(horizontal = 8.dp, vertical = 3.dp).fillMaxSize().clip(shape)
            .background(colors.surfaceContainerHigh), verticalAlignment = Alignment.CenterVertically) {
            val slots = images.size.coerceAtMost(10)
            repeat(slots) { i ->
                val time = origin + span * (2*i+1) / (2*slots)
                val image = images[(time * images.size / duration).toInt().coerceIn(images.indices)]
                Image(image.asImageBitmap(), null, Modifier.weight(1f).fillMaxHeight(), contentScale = ContentScale.Crop)
            }
        }
        val veil = Color.Black.copy(alpha = .55f)
        Box(Modifier.padding(vertical = 3.dp).offset(x = 8.dp).width(left).fillMaxHeight().background(veil, shape))
        Box(Modifier.padding(vertical = 3.dp).offset(x = right + 10.dp).width(maxWidth - right - 18.dp)
            .fillMaxHeight().background(veil, shape))
        Box(Modifier.offset(x = left).width(right - left + 18.dp).fillMaxHeight().border(3.dp, colors.primary, shape))
        listOf(left, right).forEachIndexed { i, x ->
            Box(Modifier.offset(x = x, y = if (overlap && i == 1) 32.dp else 0.dp).width(18.dp)
                .height(if (overlap) 30.dp else 62.dp).background(colors.primary, CircleShape),
                contentAlignment = Alignment.Center) {
                Box(Modifier.size(3.dp, 24.dp).background(colors.onPrimary, CircleShape))
            }
        }
    }
}

@Composable
private fun EditTime(start: Boolean, initial: Long, position: Long, bounds: LongRange,
                     cancel: () -> Unit, apply: (Long) -> Unit) {
    var value by rememberSaveable { mutableStateOf(secondsText(initial)) }
    val result = parseTime(value)
    val valid = result != null && result in bounds
    AlertDialog(modifier = Modifier.dialogEntrance(), onDismissRequest = cancel, title = { Heading(if (start) "Start time" else "End time") },
        text = {
            Column {
                OutlinedTextField(value, onValueChange = { if (it.length < 21) value = it },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text),
                    label = { Text(stringResource(R.string.ui_seconds_or_hh_mm_ss_sss)) }, singleLine = true, isError = !valid,
                    supportingText = { Text(if (valid) "${secondsText(bounds.first)} – ${secondsText(bounds.last)} s" else stringResource(R.string.invalid_time)) })
                TextButton(onClick = { value = secondsText(position) }, enabled = position in bounds) {
                    Text("Use playhead · ${clock(position, true)}")
                }
            }
        }, confirmButton = { Button(onClick = { result?.let(apply) }, enabled = valid) {
            Text(stringResource(R.string.ui_set_time))
        } }, dismissButton = { TextButton(onClick = cancel) { Text(stringResource(R.string.cancel)) } })
}

private fun secondsText(time: Long) = (time / 1000.0).toString().removeSuffix(".0")
