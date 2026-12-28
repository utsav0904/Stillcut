package dev.stillcut

import androidx.compose.ui.res.stringResource

import android.os.Build
import android.content.Intent
import android.net.Uri
import android.view.DragEvent
import androidx.activity.viewModels
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.unit.sp
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.annotation.DrawableRes
import androidx.compose.animation.*
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.*
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat

val Lime = Color(0xFFD7FF83)
val Night = Color(0xFF131219)
val Ink = Color(0xFF201F2C)
private val Light = lightColorScheme(
    primary = Color(0xFF6242D9), onPrimary = Color.White,
    primaryContainer = Color(0xFFEAE5FF), onPrimaryContainer = Color(0xFF4826A6),
    surface = Color(0xFFFAF9FF), background = Color(0xFFFAF9FF),
    onSurface = Ink, onBackground = Ink, onSurfaceVariant = Color(0xFF625F71),
    surfaceContainer = Color(0xFFF0EDF8), surfaceContainerHigh = Color(0xFFEAE7F4),
    surfaceContainerLowest = Color.White, outlineVariant = Color(0xFFDCD8E8)
)
private val Dark = darkColorScheme(
    primary = Color(0xFFC6B8FF), onPrimary = Color(0xFF321489),
    primaryContainer = Color(0xFF433379), onPrimaryContainer = Color(0xFFE8E1FF),
    surface = Night, background = Night, onSurface = Color(0xFFF6F2FC), onBackground = Color(0xFFF6F2FC),
    onSurfaceVariant = Color(0xFFC9C4D7), surfaceContainer = Color(0xFF25232E),
    surfaceContainerHigh = Color(0xFF312F3B), surfaceContainerLowest = Color(0xFF1C1B23)
)

@OptIn(ExperimentalTextApi::class)
val Manrope = FontFamily(listOf(400, 500, 600, 700, 800).map {
    Font(R.font.manrope, FontWeight(it), variationSettings = FontVariation.Settings(FontVariation.weight(it)))
})

val colors: ColorScheme @Composable get() = MaterialTheme.colorScheme

val LocalPreferences = staticCompositionLocalOf { Preferences() }

@Composable
fun rememberTick(): () -> Unit {
    val view = LocalView.current
    val enabled = LocalPreferences.current.haptics
    return remember(view, enabled) {
        {
            if (enabled) view.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
            Unit
        }
    }
}

private fun ColorScheme.withAccent(accent: Accent, dark: Boolean): ColorScheme {
    val primary = Color(if (dark) accent.night else accent.day)
    val foreground = if (dark) Ink else Color.White
    val container = lerp(surface, primary, if (dark) .24f else .14f)
    val onContainer = lerp(primary, onSurface, .32f)
    return copy(primary = primary, onPrimary = foreground, surfaceTint = primary,
        primaryContainer = container, onPrimaryContainer = onContainer,
        secondary = primary, onSecondary = foreground,
        secondaryContainer = container, onSecondaryContainer = onContainer)
}

class MainActivity : ComponentActivity() {
    private val studio by viewModels<Studio>()
    private var dropGrant: android.view.DragAndDropPermissions? = null

    @Suppress("DEPRECATION")
    private fun incoming(source: Intent?) {
        source ?: return
        val uri = when (source.action) {
            Intent.ACTION_VIEW -> source.data
            Intent.ACTION_SEND -> if (Build.VERSION.SDK_INT >= 33) source.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                else source.getParcelableExtra<android.os.Parcelable>(Intent.EXTRA_STREAM) as? Uri
            else -> null
        }
        if (uri?.scheme != "content") return
        if (studio.screen == Screen.HOME && !studio.loading) studio.open(uri)
        else studio.notifyUser("Return to Home before opening another video.")
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        incoming(intent)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) incoming(intent)
        window.decorView.setOnDragListener { _, event ->
            when (event.action) {
                DragEvent.ACTION_DRAG_STARTED -> studio.screen == Screen.HOME && !studio.loading &&
                    event.clipDescription?.hasMimeType("video/*") == true
                DragEvent.ACTION_DROP -> {
                    val uri = event.clipData?.getItemAt(0)?.uri
                    if (uri?.scheme != "content" || studio.screen != Screen.HOME || studio.loading) false else {
                        dropGrant?.release()
                        dropGrant = requestDragAndDropPermissions(event)
                        studio.open(uri)
                        true
                    }
                }
                else -> true
            }
        }
        if (Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(false)
        setContent {

            val prefs = studio.settings
            val dark = when (prefs.theme) {
                ThemeChoice.SYSTEM -> isSystemInDarkTheme()
                ThemeChoice.LIGHT -> false
                ThemeChoice.DARK, ThemeChoice.AMOLED -> true
            }
            val base = if (prefs.dynamic && Build.VERSION.SDK_INT >= 31) {
                if (dark) dynamicDarkColorScheme(this) else dynamicLightColorScheme(this)
            } else (if (dark) Dark else Light).withAccent(prefs.accent, dark)
            val scheme = if (prefs.theme == ThemeChoice.AMOLED) base.copy(
                surface = Color.Black, background = Color.Black, surfaceContainerLowest = Color.Black,
                surfaceContainerLow = Color(0xFF101010), surfaceContainer = Color(0xFF151515),
                surfaceContainerHigh = Color(0xFF222222), surfaceContainerHighest = Color(0xFF303030)
            ) else base
            MaterialTheme(colorScheme = scheme) {
                val view = LocalView.current
                val current = studio.screen
                val awake = prefs.keepAwake && current == Screen.WORKING
                val releaseDrop = current == Screen.HOME && !studio.loading
                val isLight = !dark && current != Screen.VIEWER
                SideEffect {
                    WindowCompat.getInsetsController(window, view).apply {
                        isAppearanceLightStatusBars = isLight
                        isAppearanceLightNavigationBars = isLight
                    }
                    view.keepScreenOn = awake
                    if (releaseDrop) {
                        dropGrant?.release()
                        dropGrant = null
                    }
                }
                CompositionLocalProvider(LocalPreferences provides prefs, LocalContentColor provides scheme.onSurface, LocalTextStyle provides TextStyle(
                    fontFamily = Manrope, fontSize = 16.sp, fontWeight = FontWeight.Medium
                )) {
                    Stillcut(studio)
                }
            }
        }
    }
}

@Composable
private fun Stillcut(vm: Studio) {
    val motion = vm.settings.motion
    val direction = navigationDirection()
    val picker = rememberLauncherForActivityResult(PickVisualMedia()) { uri ->
        uri?.let { vm.open(it) }
    }
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(vm) {
        for (text in vm.notices) snackbar.showSnackbar(text, duration = SnackbarDuration.Short)
    }
    vm.confirmation?.let { (items, now) ->
        val video = vm.clip ?: return@let
        val output = vm.settings.output
        val (w,h) = output.resolution.fit(video.width, video.height)
        val name = output.nameFor(video.name, items.first().timeUs, vm.frames.indexOf(items.first()) + 1, now)
        Confirm("Save ${items.size}?", "$name · ${output.format.title} · $w × $h · ${output.path}", "Save",
            { vm.confirmation = null }) {
            vm.confirmation = null
            vm.saveBatch(items, output, now)
        }
    }
    vm.fallback?.let { frame ->
        Confirm(stringResource(R.string.ui_save_cached_jpeg), "The source is unavailable. Save the full-size cached JPEG instead?", "Save JPEG",
            { vm.fallback = null }) {
            vm.fallback = null
            vm.saveBatch(listOf(frame), vm.settings.output.copy(format = PhotoFormat.JPEG, quality = 100, resolution = Resolution.ORIGINAL))
        }
    }
    BackHandler(vm.screen != Screen.HOME || vm.loading) { vm.back() }
    Box(Modifier.fillMaxSize().background(colors.surface)) {
        AnimatedContent(vm.screen, transitionSpec = {
            val sign = when (targetState) {
                Screen.HOME -> -1
                Screen.PLAYER -> if (initialState == Screen.HOME) 1 else -1
                Screen.GRID -> if (initialState == Screen.VIEWER) -1 else 1
                else -> 1
            }
            motion.pageTransition(sign * direction,
                photo = initialState == Screen.VIEWER || targetState == Screen.VIEWER).using(null)
        }, label = "Page") { screen ->
            val bg = if (screen == Screen.VIEWER && vm.settings.theme != ThemeChoice.AMOLED) Night else colors.surface
            Box(Modifier.fillMaxSize().background(bg).safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
                when (screen) {
                    Screen.HOME -> Welcome(vm.loading, vm::openSettings, if (vm.settings.resume && vm.recent != null) vm::resumeClip else null) {
                        picker.launch(PickVisualMediaRequest(PickVisualMedia.VideoOnly))
                    }
                    Screen.SETTINGS -> Settings(vm)
                    Screen.PLAYER -> Editor(vm)
                    Screen.WORKING -> Analysis(vm)
                    Screen.GRID -> Results(vm)
                    Screen.VIEWER -> Viewer(vm)
                }
            }
        }
        if (vm.confirmDiscard) {
            val count = vm.frames.size - vm.savedCount
            AlertDialog(modifier = Modifier.dialogEntrance(), onDismissRequest = vm::keepReviewing, title = { Heading(stringResource(R.string.ui_discard_unsaved_frames)) },
                text = { Text("Leaving removes $count unsaved ${if (count == 1) "frame" else "frames"}. Photos saved to your gallery will stay there.") },
                dismissButton = { TextButton(onClick = vm::keepReviewing) { Text(stringResource(R.string.ui_keep_reviewing)) } },
                confirmButton = { TextButton(onClick = vm::discard) { Text(stringResource(R.string.ui_discard), color = colors.error) } })
        }
        SnackbarHost(snackbar, if (vm.screen == Screen.VIEWER) Modifier.align(Alignment.TopCenter).statusBarsPadding()
            .padding(top = 58.dp) else Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 12.dp))
    }
}

@Composable
fun Symbol(@DrawableRes icon: Int, label: String? = null, size: Dp = 24.dp,
           tint: Color = LocalContentColor.current) {
    Icon(painterResource(icon), label, Modifier.size(size), tint)
}

@Composable
fun RoundButton(@DrawableRes icon: Int, text: String, background: Color = colors.surfaceContainer,
                tint: Color = colors.onSurface, enabled: Boolean = true, action: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    IconButton(onClick = action, enabled = enabled, interactionSource = interaction,
        modifier = Modifier.size(48.dp).pressFeedback(interaction, .92f)) {
        Box(Modifier.size(42.dp).background(background, CircleShape), contentAlignment = Alignment.Center) {
            Symbol(icon, text, 23.dp, if (enabled) tint else tint.copy(alpha = .32f))
        }
    }
}

@Composable
fun Action(text: String, icon: Int, modifier: Modifier = Modifier, enabled: Boolean = true,
           busy: Boolean = false, compact: Boolean = false, settling: Boolean = false, action: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val motion = LocalPreferences.current.motion
    val temporarilyBlocked = enabled && (busy || settling)
    Button(onClick = action, enabled = enabled && !temporarilyBlocked, interactionSource = interaction,
        colors = if (temporarilyBlocked) ButtonDefaults.buttonColors(disabledContainerColor = colors.primary,
            disabledContentColor = colors.onPrimary) else ButtonDefaults.buttonColors(),
        modifier = modifier.fillMaxWidth().pressFeedback(interaction, .98f).heightIn(min = if (compact) 52.dp else 62.dp),
        shape = CircleShape, contentPadding = PaddingValues(horizontal = 14.dp, vertical = if (compact) 10.dp else 14.dp)) {
        Crossfade(busy to text, animationSpec = motion.spec(Timing.FADE), label = "Action") { (waiting, label) ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                if (waiting) CircularProgressIndicator(Modifier.size(22.dp), color = colors.onPrimary, strokeWidth = 2.dp)
                else Symbol(icon, size = if (compact) 20.dp else 23.dp)
                Spacer(Modifier.width(11.dp))
                Text(label, fontFamily = Manrope, fontSize = if (compact) 16.sp else 17.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
fun Heading(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier, color = colors.onSurface, fontFamily = Manrope, fontWeight = FontWeight.ExtraBold,
        fontSize = 26.sp, letterSpacing = (-.85).sp, lineHeight = 33.sp)
}

@Composable
fun Analysis(vm: Studio) {
    val motion = vm.settings.motion
    // The decoder reports about every 120 ms. Avoid restarting an ease-in on each report.
    val progress = animateFloatAsState(vm.progress, motion.spec(Timing.FADE, LinearEasing), label = "Progress")
    val percent by remember(progress) { derivedStateOf { (progress.value * 100).toInt() } }
    Column(Modifier.fillMaxSize().padding(32.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(144.dp), contentAlignment = Alignment.Center) {
            CircularProgressIndicator({ progress.value }, Modifier.fillMaxSize(), strokeWidth = 9.dp,
                trackColor = colors.primaryContainer)
            Symbol(R.drawable.ic_auto_awesome, size = 47.dp, tint = colors.primary)
        }
        Spacer(Modifier.height(36.dp))
        Heading(if (vm.progress >= 1f) "Finishing…" else if (vm.settings.ai.enabled) "Finding sharp frames" else "Extracting frames")
        Spacer(Modifier.height(10.dp))
        Text(pluralStringResource(R.plurals.processed, vm.decoded, vm.decoded) + "  ·  $percent%",
            color = colors.onSurfaceVariant)
        Text("${vm.retained} retained  ·  ${fileSize(vm.temporary)}", color = colors.onSurfaceVariant)
        val showEstimate = vm.elapsed > 1000 && vm.progress in 0.01f..0.99f
        val estimateAlpha = animateFloatAsState(if (showEstimate) 1f else 0f,
            motion.spec(Timing.FADE), label = "Estimate")
        val remaining = (vm.elapsed * (1.0 / vm.progress.coerceAtLeast(.01f) - 1)).toLong()
        Text(if (showEstimate) "${vm.rate.toInt()} fps  ·  ~${clock(remaining)} left" else " ",
            Modifier.graphicsLayer { alpha = estimateAlpha.value }, color = colors.onSurfaceVariant)
        vm.clip?.let { video ->
            Spacer(Modifier.height(8.dp))
            Text("${video.width} × ${video.height}  ·  ${vm.activeRange.label}",
                fontSize = 13.sp, color = colors.onSurfaceVariant)
        }
        Spacer(Modifier.height(36.dp))
        OutlinedButton(onClick = vm::back) { Text(stringResource(R.string.cancel), fontFamily = Manrope) }
    }
}
