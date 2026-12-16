package dev.stillcut

import android.os.Build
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
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.*
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.lifecycle.viewmodel.compose.viewModel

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
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(false)
        setContent {
            val studio: Studio = viewModel()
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
                val isLight = !dark && studio.screen != Screen.VIEWER
                SideEffect {
                    WindowCompat.getInsetsController(window, view).apply {
                        isAppearanceLightStatusBars = isLight
                        isAppearanceLightNavigationBars = isLight
                    }
                    view.keepScreenOn = prefs.keepAwake && studio.screen == Screen.WORKING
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
    val picker = rememberLauncherForActivityResult(PickVisualMedia()) { uri ->
        uri?.let(vm::open)
    }
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(vm.message) {
        val text = vm.message ?: return@LaunchedEffect
        snackbar.currentSnackbarData?.dismiss()
        snackbar.showSnackbar(text, duration = SnackbarDuration.Short)
        vm.message = null
    }
    BackHandler(vm.screen != Screen.HOME || vm.loading) { vm.back() }
    Box(Modifier.fillMaxSize().background(colors.surface)) {
        AnimatedContent(vm.screen, transitionSpec = {
            val sign = if (targetState.ordinal >= initialState.ordinal) 1 else -1
            when (motion) {
                Motion.OFF -> EnterTransition.None.togetherWith(ExitTransition.None)
                Motion.REDUCED -> fadeIn(tween(100)).togetherWith(fadeOut(tween(80)))
                Motion.FULL -> (fadeIn(tween(220)) + slideInHorizontally(tween(300)) { sign * it / 8 })
                    .togetherWith(fadeOut(tween(160)) + slideOutHorizontally(tween(200)) { -sign * it / 10 })
            }
        }, label = "Page") { screen ->
            val bg = if (screen == Screen.VIEWER && vm.settings.theme != ThemeChoice.AMOLED) Night else colors.surface
            Box(Modifier.fillMaxSize().background(bg).safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
                when (screen) {
                    Screen.HOME -> Welcome(vm.loading, vm::openSettings) {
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
            val count = vm.frames.count { vm.saved[it.timeUs] != true }
            AlertDialog(onDismissRequest = vm::keepReviewing, title = { Heading("Discard unsaved frames?") },
                text = { Text("Leaving removes $count unsaved ${if (count == 1) "frame" else "frames"}. Photos saved to your gallery will stay there.") },
                dismissButton = { TextButton(onClick = vm::keepReviewing) { Text("Keep reviewing") } },
                confirmButton = { TextButton(onClick = vm::discard) { Text("Discard", color = colors.error) } })
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding()
            .padding(bottom = if (vm.screen == Screen.VIEWER) 88.dp else 12.dp))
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
    IconButton(onClick = action, enabled = enabled, modifier = Modifier.size(48.dp)) {
        Box(Modifier.size(42.dp).background(background, CircleShape), contentAlignment = Alignment.Center) {
            Symbol(icon, text, 23.dp, if (enabled) tint else tint.copy(alpha = .32f))
        }
    }
}

@Composable
fun Action(text: String, icon: Int, modifier: Modifier = Modifier, enabled: Boolean = true,
           busy: Boolean = false, compact: Boolean = false, action: () -> Unit) {
    Button(onClick = action, enabled = enabled && !busy,
        modifier = modifier.fillMaxWidth().heightIn(min = if (compact) 52.dp else 62.dp),
        shape = CircleShape, contentPadding = PaddingValues(horizontal = 14.dp, vertical = if (compact) 10.dp else 14.dp)) {
        if (busy) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
        else Symbol(icon, size = if (compact) 20.dp else 23.dp)
        Spacer(Modifier.width(11.dp))
        Text(text, fontFamily = Manrope, fontSize = if (compact) 16.sp else 17.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
fun Heading(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier, color = colors.onSurface, fontFamily = Manrope, fontWeight = FontWeight.ExtraBold,
        fontSize = 26.sp, letterSpacing = (-.85).sp, lineHeight = 33.sp)
}

@Composable
fun Analysis(vm: Studio) {
    val progress by androidx.compose.animation.core.animateFloatAsState(vm.progress, tween(vm.settings.motion.duration(200)), label = "Progress")
    Column(Modifier.fillMaxSize().padding(32.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(144.dp), contentAlignment = Alignment.Center) {
            CircularProgressIndicator({ progress }, Modifier.fillMaxSize(), strokeWidth = 9.dp,
                trackColor = colors.primaryContainer)
            Symbol(R.drawable.ic_auto_awesome, size = 47.dp, tint = colors.primary)
        }
        Spacer(Modifier.height(36.dp))
        Heading(if (vm.settings.ai.enabled) "Finding sharp frames" else "Extracting frames")
        Spacer(Modifier.height(10.dp))
        Text("${vm.decoded} processed  ·  ${(100 * progress).toInt()}%", color = colors.onSurfaceVariant)
        vm.clip?.let { video ->
            Spacer(Modifier.height(8.dp))
            Text("${video.width} × ${video.height}  ·  ${vm.range.label}",
                fontSize = 13.sp, color = colors.onSurfaceVariant)
        }
        Spacer(Modifier.height(36.dp))
        OutlinedButton(onClick = vm::back) { Text("Cancel", fontFamily = Manrope) }
    }
}
