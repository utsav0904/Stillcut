package dev.stillcut

import android.graphics.Bitmap
import android.widget.Toast
import androidx.compose.ui.platform.LocalContext
import androidx.compose.animation.animateColorAsState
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
import androidx.compose.ui.semantics.Role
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
    val context = LocalContext.current
    val prefs = vm.settings
    val tick = rememberTick()
    var warning by rememberSaveable { mutableStateOf(false) }
    val estimated = selection?.estimatedBytes(clip)
    val free = remember(clip) { context.cacheDir.usableSpace }
    var toast by remember { mutableStateOf<Toast?>(null) }
    val moving = remember { mutableStateMapOf<String, Boolean>() }
    val settling = moving.values.any { it }
    var editingStart by rememberSaveable { mutableStateOf<Boolean?>(null) }
    fun warn(message: String?) {
        toast?.cancel()
        toast = message?.let { Toast.makeText(context, it, Toast.LENGTH_SHORT).also(Toast::show) }
    }
    DisposableEffect(Unit) { onDispose { toast?.cancel() } }
    fun change(start: Boolean, time: Long) {
        vm.draft = vm.draft.change(start, time)
    }
    fun finish(start: Boolean) {
        val draft = vm.draft
        warn(draft.editingError(clip.duration))
        val time = if (start) draft.startMs else (draft.selection(clip.duration)?.endMs ?: draft.endMs) - 1
        if (time in 0 until clip.duration) preview(time)
    }
    ModalBottomSheet(onDismissRequest = close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.surface, scrimColor = Color.Black.copy(alpha = .19f),
        dragHandle = {
            Box(Modifier.fillMaxWidth().height(36.dp).clickable(onClick = close), contentAlignment = Alignment.Center) {
                Box(Modifier.rotate(180f)) { Symbol(R.drawable.ic_keyboard_arrow_up, "Collapse time range", 30.dp, colors.onSurfaceVariant) }
            }
        }) {
        Column(Modifier.fillMaxWidth().onSizeChanged { measured(it.height) }.verticalScroll(rememberScrollState())
            .padding(start = 22.dp, end = 22.dp, bottom = 22.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Heading("Time range", Modifier.weight(1f))
                TextButton(enabled = !settling, onClick = {
                    warn(null)
                    vm.draft = prefs.initialRange(clip.duration)
                    tick()
                    preview(0L)
                }) { Text("Reset", fontWeight = FontWeight.Bold, fontFamily = Manrope) }
            }
            Spacer(Modifier.height(8.dp))
            Filmstrip(vm.timeline, clip.duration, range, ::change, ::finish)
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
                        animationSpec = androidx.compose.animation.core.tween(prefs.motion.duration(180)), label = "Mode")
                    Row(Modifier.weight(1f).clip(CircleShape)
                        .selectable(selected, role = Role.RadioButton) {
                            if (!selected) tick()
                            vm.draft = vm.draft.copy(mode = mode)
                        }
                        .padding(vertical = 4.dp).background(bg, CircleShape)
                        .heightIn(min = 40.dp), horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically) {
                        val color = if (selected) colors.onPrimaryContainer else colors.onSurfaceVariant
                        if (selected) {
                            Symbol(R.drawable.ic_check, size = 16.dp, tint = color)
                            Spacer(Modifier.width(6.dp))
                        }
                        Text(when {
                            mode == Mode.ALL -> "All frames"
                            range.interval == 1 -> "Every second"
                            else -> "Every ${range.interval}s"
                        },
                            color = color, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    }
                }
            }
            val editingError = range.editingError(clip.duration)
            val hint = when {
                editingError != null -> editingError
                selection == null -> "Selected duration · 0 seconds"
                selection.endMs != range.endMs -> "Includes the clip’s end at ${clock(clip.duration, true)}."
                range.mode == Mode.SECOND -> {
                    val pick = if (prefs.ai.enabled) "Sharpest" else "First"
                    "$pick frame per interval · up to ${selection.groups}"
                }
                estimated != null -> "About ${selection.estimatedFrames(clip.fps)} frames · ~${fileSize(estimated)} temporary"
                else -> "Keep every frame in this range."
            }
            Text(hint, Modifier.padding(top = 8.dp, bottom = 12.dp),
                color = if (editingError != null) colors.error else colors.onSurfaceVariant, fontSize = 14.sp)
            Action("Extract frames", R.drawable.ic_auto_awesome_motion, compact = true, enabled = !settling) {
                val error = vm.draft.error(clip.duration)
                when {
                    error != null -> warn(error)
                    prefs.warnLarge && needsStorageWarning(estimated, free) -> warning = true
                    else -> extract()
                }
            }
        }
    }
    if (warning) {
        val estimate = if (estimated == null) "This clip’s frame rate is unknown."
            else "This range may need about ${fileSize(estimated)} of temporary space."
        Confirm("Check available space", "$estimate You have ${fileSize(free)} free. Shorten the range or use interval mode to save space.",
            "Extract anyway", { warning = false }) {
            warning = false
            extract()
        }
    }
    editingStart?.let { start ->
        val high = if (start) clip.duration - 1 else clip.duration
        EditTime(start, if (start) range.startMs else range.endMs, position, 0L..high,
            cancel = { editingStart = null }) { time ->
            if (time !in 0L..high) {
                warn(if (start) "Start is out of bounds." else "End is out of bounds.")
            } else {
                change(start, time)
                finish(start)
                editingStart = null
            }
        }
    }
}

@Composable
private fun Filmstrip(images: List<Bitmap>, duration: Long, range: TimeRange,
                     change: (Boolean,Long) -> Unit, finished: (Boolean) -> Unit) {
    val latest by rememberUpdatedState(range)
    BoxWithConstraints(Modifier.fillMaxWidth().height(54.dp)
        .pointerInput(duration) {
            awaitEachGesture {
                val down = awaitFirstDown()
                val inset = 9.dp.toPx()
                val width = size.width - 2 * inset
                fun time(x: Float) = ((x - inset) / width * duration).roundToLong().coerceIn(0L, duration)
                val at = time(down.position.x)
                val startPos = latest.startMs.coerceIn(0L, duration)
                val endPos = latest.endMs.coerceIn(0L, duration)
                val start = if (startPos == endPos) at < startPos else abs(at - startPos) < abs(at - endPos)
                down.consume()
                change(start, at)
                do {
                    val event = awaitPointerEvent()
                    val finger = event.changes.firstOrNull { it.id == down.id } ?: break
                    finger.consume()
                    change(start, time(finger.position.x))
                } while (finger.pressed)
                finished(start)
            }
        }) {
        // Keep the preview drawable while either wheel is temporarily past the other or the clip.
        val first = range.startMs.coerceIn(0L, duration)
        val last = (range.selection(duration)?.endMs ?: range.endMs).coerceIn(0L, duration)
        val left = (maxWidth - 18.dp) * (minOf(first, last).toFloat() / duration)
        val right = (maxWidth - 18.dp) * (maxOf(first, last).toFloat() / duration)
        val shape = RoundedCornerShape(12.dp)
        Row(Modifier.padding(horizontal = 8.dp, vertical = 3.dp).fillMaxSize().clip(shape)
            .background(colors.surfaceContainerHigh), verticalAlignment = Alignment.CenterVertically) {
            images.forEach { image ->
                Image(image.asImageBitmap(), null, Modifier.weight(1f).fillMaxHeight(), contentScale = ContentScale.Crop)
            }
        }
        val veil = Color.Black.copy(alpha = .55f)
        Box(Modifier.padding(vertical = 3.dp).offset(x = 8.dp).width(left).fillMaxHeight().background(veil, shape))
        Box(Modifier.padding(vertical = 3.dp).offset(x = right + 10.dp).width(maxWidth - right - 18.dp)
            .fillMaxHeight().background(veil, shape))
        Box(Modifier.offset(x = left).width(right - left + 18.dp).fillMaxHeight().border(3.dp, colors.primary, shape))
        listOf(left, right).forEach { x ->
            Box(Modifier.offset(x = x).width(18.dp).fillMaxHeight().background(colors.primary, CircleShape),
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
    val result = value.replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() }?.let { (it*1000).roundToLong() }
    AlertDialog(onDismissRequest = cancel, title = { Heading(if (start) "Start time" else "End time") },
        text = {
            Column {
                OutlinedTextField(value, onValueChange = { if (it.length < 15) value = it },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    label = { Text("Seconds") }, singleLine = true, isError = result == null || result !in bounds,
                    supportingText = { Text("${secondsText(bounds.first)} – ${secondsText(bounds.last)} s") })
                TextButton(onClick = { value = secondsText(position) }, enabled = position in bounds) {
                    Text("Use playhead · ${clock(position, true)}")
                }
            }
        }, confirmButton = { Button(onClick = { result?.let(apply) }, enabled = result != null) {
            Text("Set time")
        } }, dismissButton = { TextButton(onClick = cancel) { Text("Cancel") } })
}

private fun secondsText(time: Long) = (time / 1000.0).toString().removeSuffix(".0")
