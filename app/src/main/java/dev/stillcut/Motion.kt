package dev.stillcut

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection

/** Shared timings for app-owned transitions. Direct manipulation follows the finger. */
internal enum class Timing(val ms: Int) {
    PRESS(80), PLAYHEAD(100), FADE(140), CONTROL(180), RESIZE(240), PAGE(280), INTRO(420)
}

private val settle = CubicBezierEasing(.2f, 0f, .2f, 1f)

internal fun <T> Motion.spec(timing: Timing, easing: Easing = settle): TweenSpec<T> =
    tween(duration(timing.ms), easing = easing)

// Match HorizontalPager's native swipe settle, including its one-pixel threshold.
internal val frameSnap = spring<Float>(
    dampingRatio = Spring.DampingRatioNoBouncy,
    stiffness = Spring.StiffnessMediumLow,
    visibilityThreshold = 1f
)

@Composable
internal fun navigationDirection() = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1 else 1

internal fun Motion.pageTransition(direction: Int, photo: Boolean = false): ContentTransform {
    val enter = fadeIn(spec(Timing.CONTROL))
    // Keep the outgoing surface behind the incoming one to avoid a flash of the window background.
    val exit = fadeOut(tween(duration(Timing.FADE.ms), delayMillis = duration(Timing.CONTROL.ms) -
        duration(Timing.FADE.ms), easing = FastOutLinearInEasing))
    return when {
        this == Motion.OFF -> EnterTransition.None.togetherWith(ExitTransition.None)
        this == Motion.REDUCED -> enter.togetherWith(exit)
        photo -> (enter + scaleIn(spec(Timing.PAGE), initialScale = .975f))
            .togetherWith(exit + scaleOut(spec(Timing.CONTROL), targetScale = .985f))
        else -> (enter + slideInHorizontally(spec(Timing.PAGE)) { direction * it / 12 })
            .togetherWith(exit + slideOutHorizontally(spec(Timing.CONTROL)) { -direction * it / 24 })
    }
}

/** Use one height and opacity transition for toolbars and conditional settings. */
@Composable
internal fun Reveal(visible: Boolean, fromTop: Boolean = true, content: @Composable () -> Unit) {
    val motion = LocalPreferences.current.motion
    if (motion == Motion.OFF) {
        if (visible) Column(horizontalAlignment = Alignment.CenterHorizontally) { content() }
        return
    }
    val edge = if (fromTop) Alignment.Top else Alignment.Bottom
    val expand = if (motion == Motion.FULL) expandVertically(motion.spec(Timing.RESIZE), edge) else EnterTransition.None
    val shrink = if (motion == Motion.FULL) shrinkVertically(motion.spec(Timing.RESIZE), edge) else ExitTransition.None
    AnimatedVisibility(visible, enter = expand + fadeIn(motion.spec(Timing.CONTROL)),
        exit = shrink + fadeOut(motion.spec(Timing.FADE)), label = "Controls") {
        Column(horizontalAlignment = Alignment.CenterHorizontally) { content() }
    }
}

@Composable
internal fun Modifier.pressFeedback(source: MutableInteractionSource, amount: Float = .96f): Modifier {
    val motion = LocalPreferences.current.motion
    if (motion != Motion.FULL) return this
    val pressed by source.collectIsPressedAsState()
    val scale = animateFloatAsState(if (pressed) amount else 1f,
        motion.spec(if (pressed) Timing.PRESS else Timing.CONTROL), label = "Press")
    return graphicsLayer {
        scaleX = scale.value
        scaleY = scale.value
    }
}

@Composable
internal fun rememberEntrance(): State<Float> {
    val motion = LocalPreferences.current.motion
    val entrance = remember { Animatable(if (motion == Motion.FULL) 0f else 1f) }
    LaunchedEffect(motion) {
        if (motion == Motion.FULL) entrance.animateTo(1f, motion.spec(Timing.INTRO))
        else entrance.snapTo(1f)
    }
    return entrance.asState()
}

@Composable
internal fun Modifier.dialogEntrance(): Modifier {
    val motion = LocalPreferences.current.motion
    if (motion == Motion.OFF) return this
    val shown = remember { Animatable(0f) }
    LaunchedEffect(motion) { shown.animateTo(1f, motion.spec(Timing.CONTROL)) }
    return graphicsLayer {
        alpha = shown.value
        scaleX = if (motion == Motion.FULL) .975f + .025f * shown.value else 1f
        scaleY = scaleX
    }
}
