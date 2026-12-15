package dev.stillcut

import android.graphics.Bitmap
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
    val range = vm.range
    var editingStart by rememberSaveable { mutableStateOf<Boolean?>(null) }
    fun change(start: Boolean, time: Long) {
        val current = vm.range
        vm.range = if (start) current.copy(startMs = time.coerceIn(0, current.endMs - 1))
            else current.copy(endMs = time.coerceIn(current.startMs + 1, clip.duration))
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
                TextButton(onClick = {
                    vm.range = Selection(0L, clip.duration, range.mode)
                    preview(0L)
                }) { Text("Reset", fontWeight = FontWeight.Bold, fontFamily = Manrope) }
            }
            Spacer(Modifier.height(8.dp))
            Filmstrip(vm.timeline, clip.duration, range, ::change) { start ->
                preview(if (start) vm.range.startMs else vm.range.endMs - 1)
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
                        changed = {
                            change(start, it)
                            preview(if (start) vm.range.startMs else vm.range.endMs - 1)
                        }
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth().background(colors.surfaceContainer, CircleShape).padding(horizontal = 4.dp)) {
                Mode.entries.forEach { mode ->
                    val selected = range.mode == mode
                    val bg by animateColorAsState(if (selected) colors.primaryContainer else Color.Transparent, label = "Mode")
                    Row(Modifier.weight(1f).clip(CircleShape)
                        .selectable(selected, role = Role.RadioButton) { vm.range = range.copy(mode = mode) }
                        .padding(vertical = 4.dp).background(bg, CircleShape)
                        .heightIn(min = 40.dp), horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically) {
                        val color = if (selected) colors.onPrimaryContainer else colors.onSurfaceVariant
                        if (selected) {
                            Symbol(R.drawable.ic_check, size = 16.dp, tint = color)
                            Spacer(Modifier.width(6.dp))
                        }
                        Text(if (mode == Mode.SECOND) "Every second" else "All frames",
                            color = color, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    }
                }
            }
            val estimate = (range.length * clip.fps / 1000f).roundToInt().coerceAtLeast(1)
            val hint = when {
                range.mode == Mode.SECOND -> "Keep the sharpest frame in each second."
                clip.fps > 0 -> "Keep every frame in this range (about $estimate)."
                else -> "Keep every frame in this range."
            }
            Text(hint, Modifier.padding(top = 8.dp, bottom = 12.dp), color = colors.onSurfaceVariant, fontSize = 14.sp)
            Action("Extract frames", R.drawable.ic_auto_awesome_motion, compact = true, action = extract)
        }
    }
    editingStart?.let { start ->
        val low = if (start) 0L else range.startMs + 1
        val high = if (start) range.endMs - 1 else clip.duration
        EditTime(start, if (start) range.startMs else range.endMs, position, low..high,
            cancel = { editingStart = null }) {
            change(start, it)
            preview(if (start) it else it - 1)
            editingStart = null
        }
    }
}

@Composable
private fun Filmstrip(images: List<Bitmap>, duration: Long, range: Selection,
                     change: (Boolean,Long) -> Unit, finished: (Boolean) -> Unit) {
    val latest by rememberUpdatedState(range)
    BoxWithConstraints(Modifier.fillMaxWidth().height(54.dp)
        .pointerInput(duration) {
            awaitEachGesture {
                val down = awaitFirstDown()
                val inset = 9.dp.toPx()
                val width = size.width - 2 * inset
                fun time(x: Float) = ((x - inset) / width * duration).roundToLong()
                val at = time(down.position.x)
                val start = abs(at - latest.startMs) < abs(at - latest.endMs)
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
        val left = (maxWidth - 18.dp) * (range.startMs.toFloat() / duration)
        val right = (maxWidth - 18.dp) * (range.endMs.toFloat() / duration)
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
        }, confirmButton = { Button(onClick = { result?.let(apply) }, enabled = result != null && result in bounds) {
            Text("Set time")
        } }, dismissButton = { TextButton(onClick = cancel) { Text("Cancel") } })
}

private fun secondsText(time: Long) = (time / 1000.0).toString().removeSuffix(".0")
