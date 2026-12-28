package dev.stillcut

import androidx.compose.ui.res.stringResource

import android.os.Build
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import kotlin.math.roundToInt
import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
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
import androidx.compose.ui.graphics.luminance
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
    val direction = navigationDirection()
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
            Crossfade(section, Modifier.weight(1f), prefs.motion.spec(Timing.FADE), label = "Settings title") {
                Heading(it.title)
            }
        }
        AnimatedContent(section, transitionSpec = {
            val sign = if (targetState == Section.MAIN) -1 else 1
            prefs.motion.pageTransition(sign * direction).using(null)
        }, label = "Settings section") { current ->
            state.SaveableStateProvider(current.name) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 32.dp)) {
                    when (current) {
                        Section.MAIN -> {
                            Group(stringResource(R.string.ui_personalize)) {
                                Entry(stringResource(R.string.ui_appearance), prefs.theme.title + "  ·  " + if (prefs.dynamic && Build.VERSION.SDK_INT >= 31)
                                    "Device colors" else prefs.accent.title, R.drawable.ic_palette) { section = Section.LOOK }
                            }
                            Group(stringResource(R.string.ui_frames)) {
                                Entry(stringResource(R.string.ui_extraction), prefs.modeTitle + "  ·  " + durationLabel(prefs.duration),
                                    R.drawable.ic_content_cut) { section = Section.EXTRACTION }
                                Entry(stringResource(R.string.ui_save_photos), "${prefs.output.format.title}  ·  ${prefs.output.resolution.title}",
                                    R.drawable.ic_photo_library) { section = Section.EXPORT }
                                Entry(stringResource(R.string.ui_ai_picks), if (prefs.ai.enabled) prefs.ai.sensitivity.title else "Off",
                                    R.drawable.ic_auto_awesome) { section = Section.AI }
                                Entry(stringResource(R.string.ui_storage), vm.storage?.let { fileSize(it.free) + " available" } ?: "Temporary files",
                                    R.drawable.ic_storage) { section = Section.STORAGE }
                            }
                            Group(stringResource(R.string.app_name)) {
                                Entry(stringResource(R.string.ui_about_stillcut), "Version ${BuildConfig.VERSION_NAME}  ·  Help and licenses",
                                    R.drawable.ic_info) { section = Section.ABOUT }
                                Entry(stringResource(R.string.ui_reset_settings), icon = R.drawable.ic_reset) { reset = true }
                            }
                        }
                        Section.LOOK -> Appearance(prefs, vm::update)
                        Section.EXTRACTION -> ExtractionSettings(prefs, vm::update)
                        Section.EXPORT -> PhotoSettings(prefs.output) { vm.update(prefs.copy(output = it)) }
                        Section.AI -> AiSettings(prefs.ai) { vm.update(prefs.copy(ai = it)) }
                        Section.STORAGE -> StorageSettings(vm)
                        Section.ABOUT -> About(vm)
                    }
                    if (current in listOf(Section.LOOK, Section.AI, Section.EXPORT, Section.EXTRACTION)) {
                        TextButton(onClick = {
                            val d = Preferences()
                            vm.update(when (current) {
                                Section.LOOK -> prefs.copy(theme = d.theme, dynamic = d.dynamic, accent = d.accent,
                                    haptics = d.haptics, motion = d.motion, zoomEnabled = d.zoomEnabled, doubleFavorite = false)
                                Section.AI -> prefs.copy(ai = d.ai)
                                Section.EXPORT -> prefs.copy(output = d.output)
                                else -> prefs.copy(mode = d.mode, interval = d.interval, duration = d.duration,
                                    keepAwake = d.keepAwake, warnLarge = d.warnLarge, lightweight = false, budgetMb = 0,
                                    resume = false, background = false)
                            })
                        }) { Text("Reset ${current.title.lowercase()}") }
                    }
                }
            }
        }
    }
    if (reset) Confirm(stringResource(R.string.ui_reset_settings_more), "Restore all defaults. Your videos and saved photos will stay untouched.",
        "Reset", { reset = false }) {
        vm.update(Preferences())
        reset = false
        vm.notifyUser("Settings reset")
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
private fun <T> Choices(title: String, value: T, values: List<T>, label: @Composable (T) -> String,
                        selected: (T) -> Unit) {
    var show by rememberSaveable { mutableStateOf(false) }
    val tick = rememberTick()
    Entry(title, label(value)) { show = true }
    if (show) AlertDialog(modifier = Modifier.dialogEntrance(), onDismissRequest = { show = false }, title = { Heading(title) },
        text = {
            val state = rememberLazyListState((values.indexOf(value) - 2).coerceAtLeast(0))
            LazyColumn(Modifier.heightIn(max = 420.dp).selectableGroup(), state = state) {
                items(values) { option ->
                    Row(Modifier.fillMaxWidth().selectable(option == value, role = Role.RadioButton, onClick = {
                        tick()
                        selected(option)
                        show = false
                    }).heightIn(min = 50.dp).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = option == value, onClick = null)
                        Spacer(Modifier.width(14.dp))
                        if (option is Accent) {
                            Box(Modifier.size(20.dp).background(Color(if (colors.surface.luminance() < .5f) option.night else option.day), CircleShape))
                            Spacer(Modifier.width(10.dp))
                        }
                        Text(label(option), fontFamily = Manrope)
                    }
                }
            }
        }, confirmButton = { TextButton(onClick = { show = false }) { Text(stringResource(R.string.cancel)) } })
}

@Composable
internal fun Confirm(title: String, description: String, label: String, dismiss: () -> Unit, apply: () -> Unit) {
    AlertDialog(modifier = Modifier.dialogEntrance(), onDismissRequest = dismiss, title = { Heading(title) }, text = { Text(description, lineHeight = 22.sp) },
        dismissButton = { TextButton(onClick = dismiss) { Text(stringResource(R.string.cancel)) } },
        confirmButton = { TextButton(onClick = apply) { Text(label) } })
}

@Composable
private fun Appearance(p: Preferences, update: (Preferences) -> Unit) {
    Group(stringResource(R.string.ui_color_and_contrast)) {
        Choices(stringResource(R.string.ui_theme), p.theme, ThemeChoice.entries, { it.title }) { update(p.copy(theme = it)) }
        if (Build.VERSION.SDK_INT >= 31) {
            Toggle(stringResource(R.string.ui_device_colors), p.dynamic, "Match your wallpaper and system palette.") { update(p.copy(dynamic = it)) }
        }
        Reveal(!p.dynamic || Build.VERSION.SDK_INT < 31) {
            Choices(stringResource(R.string.ui_accent_color), p.accent, Accent.entries, { it.title }) { update(p.copy(accent = it)) }
        }
    }
    Group(stringResource(R.string.ui_interaction)) {
        Toggle(stringResource(R.string.ui_enable_zoom), p.zoomEnabled, "Pinch to zoom or double-tap for 2×. Turn off for instant edge taps.") {
            update(p.copy(zoomEnabled = it))
        }
        Toggle(stringResource(R.string.ui_double_tap_to_favorite), p.doubleFavorite, "Use pinch to zoom when enabled.") { update(p.copy(doubleFavorite = it)) }
        Toggle(stringResource(R.string.ui_haptic_feedback), p.haptics, "Feel time wheel ticks and selection changes.") { update(p.copy(haptics = it)) }
        Choices(stringResource(R.string.ui_app_animations), p.motion, Motion.entries, { it.title }) { update(p.copy(motion = it)) }
    }
}

@Composable
private fun durationLabel(seconds: Int) = if (seconds == 0) stringResource(R.string.ui_entire_video)
    else androidx.compose.ui.res.pluralStringResource(R.plurals.seconds, seconds, seconds)

private val Preferences.modeTitle get() = when {
    mode == Mode.ALL -> "All frames"
    interval == 1 -> "Every second"
    else -> "Every ${interval}s"
}

@Composable
private fun ExtractionSettings(p: Preferences, update: (Preferences) -> Unit) {
    Group(stringResource(R.string.ui_new_clips_and_reset)) {
        Choices(stringResource(R.string.ui_extraction_mode), p.mode, Mode.entries,
            { if (it == Mode.ALL) "All frames" else "One per interval" }) { update(p.copy(mode = it)) }
        NumberChoice(stringResource(R.string.ui_interval_seconds), p.interval, 1..60) { update(p.copy(interval = it)) }
        Choices(stringResource(R.string.ui_default_range), p.duration, rangePresets, { durationLabel(it) }) { update(p.copy(duration = it)) }
    }
    Group(stringResource(R.string.ui_during_extraction)) {
        val notification = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            update(p.copy(background = granted))
        }
        Toggle(stringResource(R.string.ui_background_extraction), p.background, "Keep working with a cancellable notification while you switch apps.") {
            if (it && Build.VERSION.SDK_INT >= 33) notification.launch(android.Manifest.permission.POST_NOTIFICATIONS)
            else update(p.copy(background = it))
        }
        Toggle(stringResource(R.string.ui_resume_last_selection), p.resume, "Keep access to the last picker video and remember its time range on this device.") {
            update(p.copy(resume = it))
        }
        Toggle(stringResource(R.string.ui_lightweight_previews), p.lightweight, "Smaller previews up to 1280 px. Saving and 1:1 inspection need the original video.") {
            update(p.copy(lightweight = it))
        }
        Choices(stringResource(R.string.ui_preview_storage_limit), p.budgetMb, listOf(0, 128, 256, 512, 1024, 2048, 4096, 8192),
            { if (it == 0) "No fixed limit" else "$it MB" }) { update(p.copy(budgetMb = it)) }
        Toggle(stringResource(R.string.ui_keep_screen_awake), p.keepAwake) { update(p.copy(keepAwake = it)) }
        Toggle(stringResource(R.string.ui_warn_before_large_extractions), p.warnLarge,
            "Ask before using an estimated 512 MB or more, or when storage may run low.") {
            update(p.copy(warnLarge = it))
        }
    }
}

@Composable
internal fun NumberChoice(title: String, value: Int, range: IntRange, change: (Int) -> Unit) {
    var editing by remember { mutableStateOf(false) }
    Entry(title, value.toString()) { editing = true }
    if (editing) {
        var number by remember { mutableIntStateOf(value) }
        AlertDialog(modifier = Modifier.dialogEntrance(), onDismissRequest = { editing = false }, title = { Heading(title) }, text = {
            Column {
                Text(number.toString(), fontSize = 24.sp)
                Slider(number.toFloat(), { number = it.roundToInt() }, valueRange = range.first.toFloat()..range.last.toFloat(),
                    steps = range.last - range.first - 1)
                Row {
                    TextButton(enabled = number > range.first, onClick = { number-- }) { Text(stringResource(R.string.ui_1)) }
                    TextButton(enabled = number < range.last, onClick = { number++ }) { Text(stringResource(R.string.ui_1_more)) }
                }
            }
        }, confirmButton = { TextButton(onClick = { change(number); editing = false }) { Text(stringResource(R.string.ui_apply)) } },
            dismissButton = { TextButton(onClick = { editing = false }) { Text(stringResource(R.string.cancel)) } })
    }
}

@Composable
internal fun PhotoSettings(o: ExportOptions, update: (ExportOptions) -> Unit) {
    val context = LocalContext.current
    var problem by remember { mutableStateOf(false) }
    val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(uri,
                    Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                update(o.copy(tree = uri.toString()))
                problem = false
            } catch (_: SecurityException) { problem = true }
        }
    }
    Group(stringResource(R.string.ui_gallery_output)) {
        Choices(stringResource(R.string.ui_image_format), o.format, PhotoFormat.entries, { it.title }) { update(o.copy(format = it)) }
        Reveal(o.format == PhotoFormat.JPEG) {
            NumberChoice("JPEG quality (%)", o.quality, 80..100) { update(o.copy(quality = it)) }
        }
        Choices(stringResource(R.string.ui_maximum_resolution), o.resolution, Resolution.entries, { it.title }) { update(o.copy(resolution = it)) }
    }
    Text(stringResource(R.string.ui_saved_photos_keep_the_video_s_proportions),
        Modifier.padding(14.dp), color = colors.onSurfaceVariant, fontSize = 14.sp, lineHeight = 20.sp)
    Group(stringResource(R.string.ui_location_and_naming)) {
        Toggle(stringResource(R.string.ui_confirm_before_saving), o.confirm) { update(o.copy(confirm = it)) }
        Choices(stringResource(R.string.ui_filename_style), o.naming, Naming.entries, { it.title }) { update(o.copy(naming = it)) }
        Entry(stringResource(R.string.ui_choose_output_folder), o.tree?.let { android.net.Uri.parse(it).lastPathSegment } ?: o.path) { folder.launch(null) }
        if (problem) Text(stringResource(R.string.ui_couldn_t_keep_access_to_that_folder), color = colors.error)
        if (o.tree != null) Entry(stringResource(R.string.ui_use_pictures_folder)) { update(o.copy(tree = null)) }
        else NameField(stringResource(R.string.ui_folder_in_pictures), o.folder, o.path) { update(o.copy(folder = it)) }
        NameField(stringResource(R.string.ui_filename_prefix), o.prefix, o.nameFor("Video.mp4", 625000, 1, remember { System.currentTimeMillis() })) { update(o.copy(prefix = it)) }
    }
}

@Composable
private fun NameField(title: String, initial: String, example: String, apply: (String) -> Unit) {
    var editing by rememberSaveable { mutableStateOf(false) }
    Entry(title, example, R.drawable.ic_folder) { editing = true }
    if (editing) {
        var text by rememberSaveable(initial) { mutableStateOf(initial) }
        AlertDialog(modifier = Modifier.dialogEntrance(), onDismissRequest = { editing = false }, title = { Heading(title) },
            text = {
                OutlinedTextField(value = text, onValueChange = { if (it.length <= 40) text = it },
                    singleLine = true, isError = !validName(text), supportingText = {
                        Text(stringResource(R.string.ui_use_letters_numbers_spaces_underscores_or_hyphens))
                    })
            }, dismissButton = { TextButton(onClick = { editing = false }) { Text(stringResource(R.string.cancel)) } },
            confirmButton = { TextButton(enabled = validName(text), onClick = {
                apply(text)
                editing = false
            }) { Text(stringResource(R.string.ui_save)) } })
    }
}

@Composable
private fun AiSettings(a: AiOptions, update: (AiOptions) -> Unit) {
    Group(stringResource(R.string.ui_on_device_analysis)) {
        Toggle(stringResource(R.string.ui_ai_picks), a.enabled, "When off, interval mode keeps the first frame in each interval.") {
            update(a.copy(enabled = it))
        }
        Reveal(a.enabled) {
            Choices(stringResource(R.string.ui_sharpness_sensitivity), a.sensitivity, Sensitivity.entries, { it.title }) { update(a.copy(sensitivity = it)) }
            Toggle(stringResource(R.string.ui_prefer_center_detail), a.center, "Give extra weight to subjects near the center.") { update(a.copy(center = it)) }
            Toggle(stringResource(R.string.ui_pick_by_scene), a.scenes, "In All frames, recommend one photo per detected scene.") { update(a.copy(scenes = it)) }
            Toggle(stringResource(R.string.ui_skip_similar_picks), a.skipSimilar, "Reduce repeated recommendations within five seconds.") {
                update(a.copy(skipSimilar = it))
            }
            Toggle(stringResource(R.string.ui_prioritize_exposure), a.exposure, "Favor well-lit frames with detail in shadows and highlights.") {
                update(a.copy(exposure = it))
            }
            Toggle(stringResource(R.string.ui_mark_the_best_frame), a.highlightBest) { update(a.copy(highlightBest = it)) }
            Toggle(stringResource(R.string.ui_show_quality_details), a.details, "Show focus and exposure assessments in the viewer.") {
                update(a.copy(details = it))
            }
        }
    }
}

@Composable
private fun StorageSettings(vm: Studio) {
    val info = vm.storage
    var confirm by rememberSaveable { mutableStateOf(false) }
    Group(stringResource(R.string.ui_on_this_device)) {
        Item("Available space", info?.let { fileSize(it.free) } ?: "Checking…",
            R.drawable.ic_storage, Modifier) {}
        if (info != null && info.temporary > 0) Entry(if (vm.clearing) "Clearing…" else "Clear temporary files",
            fileSize(info.temporary) + " in previews",
            R.drawable.ic_folder, enabled = !vm.clearing) { confirm = true }
    }
    Text(stringResource(R.string.ui_temporary_frames_are_removed_when_you_leave),
        Modifier.padding(14.dp), color = colors.onSurfaceVariant, lineHeight = 20.sp, fontSize = 14.sp)
    if (confirm) Confirm(stringResource(R.string.ui_clear_temporary_files), "Only temporary Stillcut previews will be deleted.", "Clear",
        { confirm = false }) {
        confirm = false
        vm.clearPreviews()
    }
}
