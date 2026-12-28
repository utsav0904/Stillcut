package dev.stillcut

import androidx.compose.ui.res.stringResource

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.*
import java.io.IOException
import kotlin.math.abs

@Composable
internal fun freeSpace(key: Any): Long {
    val context = LocalContext.current
    val free by produceState(0L, key) {
        value = withContext(Dispatchers.IO) { context.cacheDir.usableSpace }
    }
    return free
}

@Composable
internal fun JumpDialog(items: List<Frame>, close: () -> Unit, jump: (Int) -> Unit) {
    var input by remember { mutableStateOf("") }
    val index = if (':' in input || '.' in input) parseTime(input)?.let { time ->
        items.indices.minByOrNull { abs(items[it].timeUs / 1000 - time) }
    } else input.toIntOrNull()?.minus(1)
    AlertDialog(modifier = Modifier.dialogEntrance(), onDismissRequest = close, title = { Heading(stringResource(R.string.ui_jump_to_frame)) }, text = {
        OutlinedTextField(input, { input = it }, label = { Text(stringResource(R.string.ui_frame_number_or_mm_ss_sss)) }, singleLine = true)
    }, confirmButton = { TextButton(enabled = index != null && index in items.indices,
        onClick = { index?.let(jump) }) { Text(stringResource(R.string.ui_jump)) } },
        dismissButton = { TextButton(onClick = close) { Text(stringResource(R.string.cancel)) } })
}

@Composable
internal fun CompareDialog(session: PreviewStore, pair: List<Frame>, close: () -> Unit) {
    Dialog(onDismissRequest = close) {
        Surface(modifier = Modifier.dialogEntrance(), shape = MaterialTheme.shapes.large) {
            Column(Modifier.animateContentSize(LocalPreferences.current.motion.spec(Timing.RESIZE)).padding(12.dp)) {
                Row {
                    pair.take(2).forEach { f ->
                        val photo by produceState<android.graphics.Bitmap?>(null, f.timeUs) {
                            value = withContext(Dispatchers.IO) {
                                try { session.readFrame(f.timeUs, sample = if (session.lightweight) 1 else 2) }
                                catch (_: IOException) { null }
                            }
                        }
                        Column(Modifier.weight(1f)) {
                            photo?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxWidth().heightIn(max = 340.dp)) }
                            Text(clock(f.timeUs / 1000, true))
                        }
                    }
                }
                TextButton(onClick = close) { Text(stringResource(R.string.ui_close)) }
            }
        }
    }
}

@Composable
internal fun ExportDialog(vm: Studio, close: () -> Unit) {
    val clip = vm.clip ?: return
    Dialog(onDismissRequest = close) {
        Surface(modifier = Modifier.dialogEntrance(), shape = MaterialTheme.shapes.large) {
            Column(Modifier.padding(16.dp).verticalScroll(rememberScrollState())) {
                Heading(stringResource(R.string.ui_save_photos))
                PhotoSettings(vm.settings.output) { vm.update(vm.settings.copy(output = it)) }
                val (w,h) = vm.settings.output.resolution.fit(clip.width, clip.height)
                Text("Output · $w × $h")
                TextButton(onClick = close) { Text(stringResource(R.string.ui_done)) }
            }
        }
    }
}
