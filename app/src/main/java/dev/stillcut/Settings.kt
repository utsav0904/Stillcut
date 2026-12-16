package dev.stillcut

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private enum class Section(val title: String) {
    MAIN("Settings"), LOOK("Appearance"), EXTRACTION("Extraction"), EXPORT("Save photos"),
    AI("AI picks"), STORAGE("Storage"), ABOUT("About Stillcut")
}

@Composable
fun Settings(vm: Studio) {
    val prefs = vm.settings
    var section by rememberSaveable { mutableStateOf(Section.MAIN) }
    var reset by rememberSaveable { mutableStateOf(false) }
    val state = rememberSaveableStateHolder()
    fun back() {
        if (section == Section.MAIN) vm.back() else section = Section.MAIN
    }
    BackHandler(enabled = vm.screen == Screen.SETTINGS) { back() }
    Column(Modifier.widthIn(max = 680.dp).fillMaxSize().padding(horizontal = 18.dp)) {
        Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            RoundButton(R.drawable.ic_arrow_back, "Back", action = ::back)
            Spacer(Modifier.width(12.dp))
            Heading(section.title, Modifier.weight(1f))
        }
        AnimatedContent(section, transitionSpec = {
            val sign = if (targetState == Section.MAIN) -1 else 1
            when (prefs.motion) {
                Motion.FULL -> (fadeIn(tween(200)) + slideInHorizontally(tween(240)) { sign * it / 7 })
                    .togetherWith(fadeOut(tween(120)))
                Motion.REDUCED -> fadeIn(tween(90)).togetherWith(fadeOut(tween(70)))
                Motion.OFF -> EnterTransition.None.togetherWith(ExitTransition.None)
            }
        }, label = "Settings section") { current ->
            state.SaveableStateProvider(current.name) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 32.dp)) {
                    when (current) {
                        Section.MAIN -> {
                            Group("Personalize") {
                                Entry("Appearance", prefs.theme.title + "  ·  " + if (prefs.dynamic && Build.VERSION.SDK_INT >= 31)
                                    "Device colors" else prefs.accent.title, R.drawable.ic_palette) { section = Section.LOOK }
                            }
                            Group("Frames") {
                                Entry("Extraction", prefs.modeTitle + "  ·  " + durationLabel(prefs.duration),
                                    R.drawable.ic_content_cut) { section = Section.EXTRACTION }
                                Entry("Save photos", "${prefs.output.format.title}  ·  ${prefs.output.resolution.title}",
                                    R.drawable.ic_photo_library) { section = Section.EXPORT }
                                Entry("AI picks", if (prefs.ai.enabled) prefs.ai.sensitivity.title else "Off",
                                    R.drawable.ic_auto_awesome) { section = Section.AI }
                                Entry("Storage", vm.storage?.let { fileSize(it.free) + " available" } ?: "Temporary files",
                                    R.drawable.ic_storage) { section = Section.STORAGE }
                            }
                            Group("Stillcut") {
                                Entry("About Stillcut", "Version ${BuildConfig.VERSION_NAME}  ·  Help and licenses",
                                    R.drawable.ic_info) { section = Section.ABOUT }
                                Entry("Reset settings", icon = R.drawable.ic_reset) { reset = true }
                            }
                        }
                        Section.LOOK -> Appearance(prefs, vm::update)
                        Section.EXTRACTION -> ExtractionSettings(prefs, vm::update)
                        Section.EXPORT -> PhotoSettings(prefs.output) { vm.update(prefs.copy(output = it)) }
                        Section.AI -> AiSettings(prefs.ai) { vm.update(prefs.copy(ai = it)) }
                        Section.STORAGE -> StorageSettings(vm)
                        Section.ABOUT -> About(vm)
                    }
                }
            }
        }
    }
    if (reset) Confirm("Reset settings?", "Restore all defaults. Your videos and saved photos will stay untouched.",
        "Reset", { reset = false }) {
        vm.update(Preferences())
        reset = false
        vm.message = "Settings reset"
    }
}

@Composable
internal fun Group(title: String, body: @Composable ColumnScope.() -> Unit) {
    Text(title, Modifier.padding(start = 14.dp, top = 18.dp, bottom = 9.dp),
        fontSize = 14.sp, color = colors.primary, fontWeight = FontWeight.Bold)
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)),
        verticalArrangement = Arrangement.spacedBy(2.dp), content = body)
}

@Composable
private fun Item(title: String, subtitle: String?, icon: Int?, modifier: Modifier,
                 trailing: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(5.dp)).background(colors.surfaceContainer)
        .then(modifier).heightIn(min = 60.dp).padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(13.dp)) {
        if (icon != null) {
            Box(Modifier.size(40.dp).background(colors.primaryContainer, CircleShape), contentAlignment = Alignment.Center) {
                Symbol(icon, size = 21.dp, tint = colors.onPrimaryContainer)
            }
        }
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold)
            if (subtitle != null) Text(subtitle, Modifier.padding(top = 3.dp), color = colors.onSurfaceVariant,
                fontSize = 13.sp, lineHeight = 19.sp)
        }
        trailing()
    }
}

@Composable
internal fun Entry(title: String, subtitle: String? = null, icon: Int? = null, external: Boolean = false,
                   enabled: Boolean = true, action: () -> Unit) {
    Item(title, subtitle, icon, Modifier.clickable(enabled = enabled, role = Role.Button, onClick = action)) {
        if (enabled) Symbol(if (external) R.drawable.ic_open_link else R.drawable.ic_chevron_right,
            size = 20.dp, tint = colors.onSurfaceVariant)
    }
}

@Composable
private fun Toggle(title: String, value: Boolean, subtitle: String? = null, change: (Boolean) -> Unit) {
    val tick = rememberTick()
    Item(title, subtitle, null, Modifier.toggleable(value, role = Role.Switch) {
        tick()
        change(it)
    }) { Switch(checked = value, onCheckedChange = null) }
}

@Composable
private fun <T> Choices(title: String, value: T, values: List<T>, label: (T) -> String,
                        selected: (T) -> Unit) {
    var show by rememberSaveable { mutableStateOf(false) }
    val tick = rememberTick()
    Entry(title, label(value)) { show = true }
    if (show) AlertDialog(onDismissRequest = { show = false }, title = { Heading(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()).selectableGroup()) {
                for (option in values) {
                    Row(Modifier.fillMaxWidth().selectable(option == value, role = Role.RadioButton, onClick = {
                        tick()
                        selected(option)
                        show = false
                    }).heightIn(min = 50.dp).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = option == value, onClick = null)
                        Spacer(Modifier.width(14.dp))
                        if (option is Accent) {
                            Box(Modifier.size(20.dp).background(Color(option.day), CircleShape))
                            Spacer(Modifier.width(10.dp))
                        }
                        Text(label(option), fontFamily = Manrope)
                    }
                }
            }
        }, confirmButton = { TextButton(onClick = { show = false }) { Text("Cancel") } })
}

@Composable
internal fun Confirm(title: String, description: String, label: String, dismiss: () -> Unit, apply: () -> Unit) {
    AlertDialog(onDismissRequest = dismiss, title = { Heading(title) }, text = { Text(description, lineHeight = 22.sp) },
        dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } },
        confirmButton = { TextButton(onClick = apply) { Text(label) } })
}

@Composable
private fun Appearance(p: Preferences, update: (Preferences) -> Unit) {
    Group("Color and contrast") {
        Choices("Theme", p.theme, ThemeChoice.entries, { it.title }) { update(p.copy(theme = it)) }
        if (Build.VERSION.SDK_INT >= 31) {
            Toggle("Device colors", p.dynamic, "Match your wallpaper and system palette.") { update(p.copy(dynamic = it)) }
        }
        if (!p.dynamic || Build.VERSION.SDK_INT < 31) {
            Choices("Accent color", p.accent, Accent.entries, { it.title }) { update(p.copy(accent = it)) }
        }
    }
    Group("Interaction") {
        Toggle("Enable zoom", p.zoomEnabled, "Pinch to zoom or double-tap for 2×. Turn off for instant edge taps.") {
            update(p.copy(zoomEnabled = it))
        }
        Toggle("Haptic feedback", p.haptics, "Feel time wheel ticks and selection changes.") { update(p.copy(haptics = it)) }
        Choices("App animations", p.motion, Motion.entries, { it.title }) { update(p.copy(motion = it)) }
    }
}

private fun durationLabel(seconds: Int) = when (seconds) {
    0 -> "Entire video"
    1 -> "1 second"
    else -> "$seconds seconds"
}

private val Preferences.modeTitle get() = when {
    mode == Mode.ALL -> "All frames"
    interval == 1 -> "Every second"
    else -> "Every ${interval}s"
}

@Composable
private fun ExtractionSettings(p: Preferences, update: (Preferences) -> Unit) {
    Group("New clips and Reset") {
        Choices("Extraction mode", p.mode, Mode.entries,
            { if (it == Mode.ALL) "All frames" else "One per interval" }) { update(p.copy(mode = it)) }
        Choices("Interval", p.interval, (1..60).toList(), ::durationLabel) { update(p.copy(interval = it)) }
        Choices("Default range", p.duration, rangePresets, ::durationLabel) { update(p.copy(duration = it)) }
    }
    Group("During extraction") {
        Toggle("Keep screen awake", p.keepAwake) { update(p.copy(keepAwake = it)) }
        Toggle("Warn before large extractions", p.warnLarge,
            "Ask before using an estimated 512 MB or more, or when storage may run low.") {
            update(p.copy(warnLarge = it))
        }
    }
}

@Composable
private fun PhotoSettings(o: ExportOptions, update: (ExportOptions) -> Unit) {
    Group("Gallery output") {
        Choices("Image format", o.format, PhotoFormat.entries, { it.title }) { update(o.copy(format = it)) }
        if (o.format == PhotoFormat.JPEG) {
            Choices("JPEG quality", o.quality, (100 downTo 80).toList(), { "$it%" }) { update(o.copy(quality = it)) }
        }
        Choices("Maximum resolution", o.resolution, Resolution.entries, { it.title }) { update(o.copy(resolution = it)) }
    }
    Text("Previews stay at the original resolution. Saved photos keep the video’s proportions and are never enlarged.",
        Modifier.padding(14.dp), color = colors.onSurfaceVariant, fontSize = 14.sp, lineHeight = 20.sp)
    Group("Location and naming") {
        NameField("Folder in Pictures", o.folder, o.path) { update(o.copy(folder = it)) }
        NameField("Filename prefix", o.prefix, o.fileName(1700000000000, 625000)) { update(o.copy(prefix = it)) }
    }
}

@Composable
private fun NameField(title: String, initial: String, example: String, apply: (String) -> Unit) {
    var editing by rememberSaveable { mutableStateOf(false) }
    Entry(title, example, R.drawable.ic_folder) { editing = true }
    if (editing) {
        var text by rememberSaveable(initial) { mutableStateOf(initial) }
        AlertDialog(onDismissRequest = { editing = false }, title = { Heading(title) },
            text = {
                OutlinedTextField(value = text, onValueChange = { if (it.length <= 40) text = it },
                    singleLine = true, isError = !validName(text), supportingText = {
                        Text("Use letters, numbers, spaces, underscores or hyphens. Up to 40 characters.")
                    })
            }, dismissButton = { TextButton(onClick = { editing = false }) { Text("Cancel") } },
            confirmButton = { TextButton(enabled = validName(text), onClick = {
                apply(text)
                editing = false
            }) { Text("Save") } })
    }
}

@Composable
private fun AiSettings(a: AiOptions, update: (AiOptions) -> Unit) {
    Group("On-device analysis") {
        Toggle("AI picks", a.enabled, "When off, interval mode keeps the first frame in each interval.") {
            update(a.copy(enabled = it))
        }
        if (a.enabled) {
            Choices("Sharpness sensitivity", a.sensitivity, Sensitivity.entries, { it.title }) { update(a.copy(sensitivity = it)) }
            Toggle("Skip similar picks", a.skipSimilar, "Reduce repeated recommendations within five seconds.") {
                update(a.copy(skipSimilar = it))
            }
            Toggle("Prioritize exposure", a.exposure, "Favor well-lit frames with detail in shadows and highlights.") {
                update(a.copy(exposure = it))
            }
            Toggle("Mark the best frame", a.highlightBest) { update(a.copy(highlightBest = it)) }
            Toggle("Show quality details", a.details, "Show focus and exposure assessments in the viewer.") {
                update(a.copy(details = it))
            }
        }
    }
}

@Composable
private fun StorageSettings(vm: Studio) {
    val info = vm.storage
    var confirm by rememberSaveable { mutableStateOf(false) }
    Group("On this device") {
        Item("Available space", info?.let { fileSize(it.free) } ?: "Checking…",
            R.drawable.ic_storage, Modifier) {}
        Entry(if (vm.clearing) "Clearing…" else "Clear temporary files",
            info?.let { fileSize(it.temporary) + " in previews" } ?: "Checking…",
            R.drawable.ic_folder, enabled = !vm.clearing && info != null && info.temporary > 0) { confirm = true }
    }
    Text("Temporary frames are removed when you leave the grid, switch intervals or close Stillcut. Returning to the Home screen of your phone keeps the session open. Saved photos and videos are never removed.",
        Modifier.padding(14.dp), color = colors.onSurfaceVariant, lineHeight = 20.sp, fontSize = 14.sp)
    if (confirm) Confirm("Clear temporary files?", "Only temporary Stillcut previews will be deleted.", "Clear",
        { confirm = false }) {
        confirm = false
        vm.clearPreviews()
    }
}
