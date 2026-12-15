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
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

private val wheelRowHeight = 38.dp
private const val neighborsPerSide = 2

/** Values are absolute counts of this unit, displayed modulo 60 for minutes and seconds. */
internal data class WheelValues(val unit: Long, val current: Int, val first: Int, val last: Int) {
    fun time(index: Int, ms: Long, bounds: LongRange): Long {
        val start = (first + index) * unit
        val remainder = if (unit == 1000L) 0 else ms % unit
        return (start + remainder).coerceIn(bounds)
    }
}

internal fun wheelValues(ms: Long, unit: Long, bounds: LongRange): WheelValues {
    val current = (ms / unit).toInt()
    val base = if (unit == 3600000L) 0 else current / 60 * 60
    val max = if (unit == 3600000L) Int.MAX_VALUE else base + 59
    val low = if (unit == 1000L) (bounds.first + 999) / 1000 else bounds.first / unit
    return WheelValues(unit, current, maxOf(base, minOf(current, low.toInt())),
        minOf(max, (bounds.last / unit).toInt()))
}

@Composable
fun TimeWheels(start: Boolean, range: Selection, duration: Long, modifier: Modifier,
               edit: () -> Unit, changed: (Long) -> Unit) {
    val ms = if (start) range.startMs else range.endMs
    val bounds = if (start) 0L..(range.endMs - 1) else (range.startMs + 1)..duration
    val title = if (start) "Start" else "End"
    val hours = duration >= 3600000L
    val units = if (hours) listOf(3600000L, 60000L, 1000L) else listOf(60000L, 1000L)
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
                    Text(when (unit) { 1000L -> "sec"; 60000L -> "min"; else -> "hr" },
                        fontSize = 12.sp, color = colors.onSurfaceVariant)
                }
            }
        }
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Box(Modifier.fillMaxWidth().height(wheelRowHeight).background(colors.primaryContainer, RoundedCornerShape(12.dp)))
            Row {
                for (unit in units) {
                    val domain = wheelValues(ms, unit, bounds)
                    val label = when (unit) { 1000L -> "seconds"; 60000L -> "minutes"; else -> "hours" }
                    WheelColumn(domain, "$title $label", Modifier.weight(1f)) { index ->
                        changed(domain.time(index, ms, bounds))
                    }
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
private fun WheelColumn(domain: WheelValues, label: String, modifier: Modifier, choose: (Int) -> Unit) {
    val target = domain.current - domain.first
    val state = rememberLazyListState(target)
    val scope = rememberCoroutineScope()
    val callback by rememberUpdatedState(choose)
    val value by rememberUpdatedState(target)
    val count = domain.last - domain.first + 1
    LaunchedEffect(domain.first, domain.last, target) {
        if (state.firstVisibleItemIndex != target || state.firstVisibleItemScrollOffset != 0) {
            state.scrollToItem(target)
        }
    }
    LaunchedEffect(state, count, domain.first) {
        snapshotFlow { state.isScrollInProgress }.drop(1).collect { moving ->
            if (!moving) {
                val index = state.firstVisibleItemIndex.coerceIn(0, count - 1)
                if (index != value) callback(index)
            }
        }
    }
    val centered by remember { derivedStateOf {
        val row = state.layoutInfo.visibleItemsInfo.firstOrNull()?.size ?: 1
        state.firstVisibleItemIndex + if (state.firstVisibleItemScrollOffset * 2 >= row) 1 else 0
    } }
    LazyColumn(modifier.height(wheelRowHeight * (2 * neighborsPerSide + 1)).nestedScroll(WheelBoundary)
        .semantics { contentDescription = label }, state = state,
        flingBehavior = rememberSnapFlingBehavior(state),
        contentPadding = PaddingValues(vertical = wheelRowHeight * neighborsPerSide)) {
        items(count) { index ->
            val distance = abs(index - centered)
            val selected = distance == 0
            val number = domain.first + index
            val digits = if (domain.unit == 3600000L) number else number % 60
            Box(Modifier.fillMaxWidth().height(wheelRowHeight).clickable {
                scope.launch { state.animateScrollToItem(index) }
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
