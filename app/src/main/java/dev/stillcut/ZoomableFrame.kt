package dev.stillcut

import android.graphics.Bitmap
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

@Composable
internal fun ZoomableFrame(
    bitmap: Bitmap, page: Int, count: Int, state: MutableState<FrameZoom>, navigate: (Int) -> Unit
) {
    val scope = rememberCoroutineScope()
    val motion = LocalPreferences.current.motion
    val go by rememberUpdatedState(navigate)
    var size by remember { mutableStateOf(IntSize.Zero) }
    var animation by remember { mutableStateOf<Job?>(null) }
    var zoom by state
    val enlarged by remember(state) { derivedStateOf { zoom.scale > 1f } }

    fun toggle(point: Offset) {
        animation?.cancel()
        val from = zoom
        val to = from.doubleTap(
            size.width, size.height, bitmap.width, bitmap.height,
            point.x - size.width / 2f, point.y - size.height / 2f
        )
        if (motion == Motion.OFF) zoom = to
        else animation = scope.launch {
            animate(0f, 1f, animationSpec = tween(motion.duration(220))) { fraction, _ ->
                zoom = FrameZoom(
                    from.scale + (to.scale - from.scale) * fraction,
                    from.x + (to.x - from.x) * fraction,
                    from.y + (to.y - from.y) * fraction
                )
            }
            zoom = to
        }
    }

    DisposableEffect(state) { onDispose { animation?.cancel() } }
    Box(Modifier.fillMaxSize().clipToBounds()
        .onSizeChanged {
            animation?.cancel()
            size = it
            zoom = FrameZoom()
        }
        .semantics {
            customActions = buildList {
                add(CustomAccessibilityAction(if (enlarged) "Reset zoom" else "Zoom in") {
                    toggle(Offset(size.width / 2f, size.height / 2f))
                    true
                })
                if (page > 0) add(CustomAccessibilityAction("Previous frame") { go(page - 1); true })
                if (page + 1 < count) add(CustomAccessibilityAction("Next frame") { go(page + 1); true })
            }
        }
        .pointerInput(state, bitmap) {
            detectTapGestures(onDoubleTap = { toggle(it) }, onTap = { tap ->
                if (!enlarged) {
                    if (tap.x < size.width * .25f) go(page - 1)
                    else if (tap.x > size.width * .75f) go(page + 1)
                }
            })
        }
        .pointerInput(state, bitmap) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                var transforming = false
                var distance = Offset.Zero
                do {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val pressed = event.changes.count { it.pressed }
                    if (pressed == 0) break
                    val pan = event.calculatePan()
                    distance += pan
                    // Let the pager handle one-finger swipes at fit. Keep the rest of a
                    // pinch here even if one finger lifts or the scale reaches 1x.
                    if (!transforming && (pressed > 1 || (enlarged && distance.getDistance() > viewConfiguration.touchSlop))) {
                        transforming = true
                        animation?.cancel()
                    }
                    if (transforming) {
                        if (event.changes.any { it.pressed && it.previousPressed }) {
                            val anchor = event.calculateCentroid(useCurrent = false)
                            zoom = zoom.transform(size.width, size.height, bitmap.width, bitmap.height,
                                event.calculateZoom(), anchor.x - size.width / 2f, anchor.y - size.height / 2f,
                                pan.x, pan.y)
                        }
                        event.changes.forEach { it.consume() }
                    }
                } while (true)
            }
        }) {
        Image(bitmap.asImageBitmap(), "Frame ${page + 1}", Modifier.fillMaxSize().graphicsLayer {
            val current = zoom
            scaleX = current.scale
            scaleY = current.scale
            translationX = current.x
            translationY = current.y
        }, contentScale = ContentScale.Fit, filterQuality = FilterQuality.High)
    }
}
