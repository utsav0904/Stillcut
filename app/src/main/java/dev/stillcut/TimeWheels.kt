package dev.stillcut

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.*
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlinx.coroutines.launch

private val wheelRowHeight = 38.dp
private const val neighborsPerSide = 2

@Composable
fun TimeWheels(start: Boolean, range: TimeRange, duration: Long, modifier: Modifier,
               edit: () -> Unit, motion: (String, Boolean) -> Unit,
               changed: (TimeUnitPart, Int) -> Unit) {
    val ms = if (start) range.startMs else range.endMs
    val title = if (start) "Start" else "End"
    val hours = duration >= TimeUnitPart.HOUR.millis
    val units = if (hours) TimeUnitPart.entries else TimeUnitPart.entries.drop(1)
    Column(modifier.clip(RoundedCornerShape(20.dp)).background(colors.surfaceContainer)
        .padding(horizontal = 6.dp).padding(bottom = 5.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth().clickable(onClickLabel = "Enter exact time", onClick = edit)
            .heightIn(min = 38.dp), horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically) {
            Text(title, color = colors.onSurface, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.width(6.dp))
            Text(clock(ms, ms % 1000 != 0L), fontSize = if (hours) 11.sp else 12.sp,
                color = colors.primary, fontWeight = FontWeight.Bold)
        }
        Row(Modifier.fillMaxWidth()) {
            for (unit in units) {
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    Text(unit.shortLabel,
                        fontSize = 12.sp, color = colors.onSurfaceVariant)
                }
            }
        }
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Box(Modifier.fillMaxWidth().height(wheelRowHeight).background(colors.primaryContainer, RoundedCornerShape(12.dp)))
            Row {
                for (unit in units) {
                    WheelColumn(unit, unit.digit(ms), duration, "$title ${unit.label}",
                        Modifier.weight(1f), motion) { value -> changed(unit, value) }
                }
            }
        }
    }
}

// A fling at the end of the wheel should not dismiss or scroll the enclosing bottom sheet.
private val WheelBoundary = object : NestedScrollConnection {
    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource) =
        Offset(0f, available.y)
    override suspend fun onPostFling(consumed: Velocity, available: Velocity) = Velocity(0f, available.y)
}

@Composable
private fun WheelColumn(unit: TimeUnitPart, target: Int, duration: Long, label: String,
                        modifier: Modifier, motion: (String, Boolean) -> Unit, choose: (Int) -> Unit) {
    val state = rememberLazyListState(unit.row(target))
    val tick = rememberTick()
    val animate = LocalPreferences.current.motion == Motion.FULL
    val scope = rememberCoroutineScope()
    val callback by rememberUpdatedState(choose)
    val value by rememberUpdatedState(target)
    val count = if (unit.loops) 60 * 10001 else unit.digit(duration) + 1
    val centered by remember { derivedStateOf {
        val row = state.layoutInfo.visibleItemsInfo.firstOrNull()?.size ?: 1
        state.firstVisibleItemIndex + if (state.firstVisibleItemScrollOffset * 2 >= row) 1 else 0
    } }
    LaunchedEffect(state, tick) {
        var previous = centered
        snapshotFlow { centered }.collect { row ->
            if (state.isScrollInProgress && row != previous) tick()
            previous = row
        }
    }
    // Only external edits (filmstrip, exact input or reset) should reposition a wheel.
    // Returning to the middle of the repeating list is invisible once the wheel has snapped.
    LaunchedEffect(target) {
        if (unit.value(centered) != target) state.scrollToItem(unit.row(target))
    }
    LaunchedEffect(state) {
        var moving = false
        snapshotFlow { state.isScrollInProgress }.collect { scrolling ->
            if (moving && !scrolling) {
                val selected = unit.value(centered)
                if (selected != value) callback(selected)
                if (unit.loops && (centered < 60 || centered >= count - 60)) {
                    state.scrollToItem(unit.row(selected))
                }
            }
            moving = scrolling
            motion(label, scrolling)
        }
    }
    LazyColumn(modifier.height(wheelRowHeight * (2 * neighborsPerSide + 1)).nestedScroll(WheelBoundary)
        .semantics { contentDescription = label }, state = state,
        flingBehavior = rememberSnapFlingBehavior(state),
        contentPadding = PaddingValues(vertical = wheelRowHeight * neighborsPerSide)) {
        items(count) { index ->
            val distance = abs(index - centered)
            val selected = distance == 0
            val digits = unit.value(index)
            Box(Modifier.fillMaxWidth().height(wheelRowHeight).clickable {
                scope.launch {
                    if (animate) state.animateScrollToItem(index)
                    else {
                        state.scrollToItem(index)
                        if (digits != value) {
                            tick()
                            callback(digits)
                        }
                    }
                }
            }, contentAlignment = Alignment.Center) {
                Text(digits.toString().padStart(2, '0'),
                    color = when (distance) {
                        0 -> colors.onPrimaryContainer
                        1 -> colors.onSurfaceVariant.copy(alpha = .80f)
                        else -> colors.onSurfaceVariant.copy(alpha = .46f)
                    },
                    fontSize = if (selected) 21.sp else 16.sp,
                    fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.Medium)
            }
        }
    }
}
