package dev.stillcut

import android.content.SharedPreferences
import androidx.core.content.edit
import kotlin.math.roundToInt

enum class ThemeChoice(val title: String) {
    SYSTEM("System"), LIGHT("Light"), DARK("Dark"), AMOLED("AMOLED black")
}

enum class Accent(val title: String, val day: Long, val night: Long) {
    PURPLE("Purple", 0xFF6242D9, 0xFFC6B8FF),
    BLUE("Blue", 0xFF1859C2, 0xFFABC8FF),
    GREEN("Green", 0xFF006C51, 0xFF72DDB9),
    ORANGE("Orange", 0xFF994600, 0xFFFFB786),
    PINK("Pink", 0xFFAD245F, 0xFFFFB1CE)
}

enum class Motion(val title: String) {
    FULL("Full"), REDUCED("Reduced"), OFF("Off");

    fun duration(ms: Int) = when (this) {
        FULL -> ms
        REDUCED -> minOf(ms, 100)
        OFF -> 0
    }
}

enum class PhotoFormat(val title: String, val extension: String, val mime: String) {
    JPEG("JPEG", "jpg", "image/jpeg"), PNG("PNG", "png", "image/png"), WEBP("WebP", "webp", "image/webp")
}

enum class Resolution(val title: String, val longEdge: Int, val shortEdge: Int) {
    ORIGINAL("Original", 0, 0), UHD("4K", 3840, 2160), FHD("1080p", 1920, 1080), HD("720p", 1280, 720);

    fun fit(width: Int, height: Int): Pair<Int, Int> {
        if (this == ORIGINAL) return width to height
        val ratio = minOf(1.0, longEdge.toDouble() / maxOf(width, height),
            shortEdge.toDouble() / minOf(width, height))
        return (width * ratio).roundToInt().coerceAtLeast(1) to (height * ratio).roundToInt().coerceAtLeast(1)
    }
}

enum class Naming(val title: String) { DEFAULT("Prefix and date"), SOURCE("Video and timestamp"), NUMBER("Prefix and frame number") }

data class ExportOptions(
    val format: PhotoFormat = PhotoFormat.JPEG,
    val quality: Int = 100,
    val resolution: Resolution = Resolution.ORIGINAL,
    val folder: String = "Stillcut",
    val prefix: String = "Stillcut",
    val naming: Naming = Naming.DEFAULT,
    val tree: String? = null,
    val confirm: Boolean = false,
) {
    val path get() = if (tree == null) "Pictures/$folder" else "selected folder"
    fun nameFor(source: String, us: Long, number: Int, now: Long): String {
        val stem = source.substringBeforeLast('.').filter { it.isLetterOrDigit() || it in " _-" }.trim().take(40).ifEmpty { prefix }
        return when (naming) {
            Naming.DEFAULT -> fileName(now, us)
            Naming.SOURCE -> "${stem}_${us}us.${format.extension}"
            Naming.NUMBER -> "${prefix}_${number.toString().padStart(5, '0')}_$now.${format.extension}"
        }
    }
    fun fileName(now: Long, us: Long) = "${prefix}_${now}_${us}.${format.extension}"
    val canCopyOriginal get() = format == PhotoFormat.JPEG && quality == 100 && resolution == Resolution.ORIGINAL
}

// Single path components only. Never interpret a user-supplied directory path.
fun validName(name: String) = name.length in 1..40 && name == name.trim() &&
    name.all { it.isLetterOrDigit() || it in " _-" }

enum class Sensitivity(val title: String, val threshold: Float) {
    RELAXED("Relaxed", .60f), BALANCED("Balanced", .75f), STRICT("Strict", .90f)
}

data class AiOptions(
    val enabled: Boolean = true,
    val sensitivity: Sensitivity = Sensitivity.BALANCED,
    val skipSimilar: Boolean = true,
    val exposure: Boolean = true,
    val highlightBest: Boolean = true,
    val details: Boolean = false,
    val center: Boolean = false,
    val scenes: Boolean = false,
)

val rangePresets = listOf(1, 3, 5, 10, 0)

data class Preferences(
    val theme: ThemeChoice = ThemeChoice.SYSTEM,
    val dynamic: Boolean = true,
    val accent: Accent = Accent.PURPLE,
    val haptics: Boolean = true,
    val motion: Motion = Motion.FULL,
    val mode: Mode = Mode.ALL,
    val interval: Int = 1,
    val duration: Int = 1,
    val keepAwake: Boolean = true,
    val output: ExportOptions = ExportOptions(),
    val ai: AiOptions = AiOptions(),
    val warnLarge: Boolean = true,
    val zoomEnabled: Boolean = true,
    val lightweight: Boolean = false,
    val budgetMb: Int = 0,
    val resume: Boolean = false,
    val background: Boolean = false,
    val doubleFavorite: Boolean = false,
) {
    fun initialRange(clipMs: Long) = TimeRange(
        endMs = when {
            duration == 0 -> clipMs
            clipMs < 1000L -> 1000L
            else -> minOf(clipMs, duration * 1000L)
        },
        mode = mode, interval = interval
    )

    fun write(prefs: SharedPreferences) = prefs.edit {
        putString("theme", theme.name)
        putBoolean("dynamic", dynamic)
        putString("accent", accent.name)
        putBoolean("haptics", haptics)
        putString("motion", motion.name)
        putString("mode", mode.name)
        putInt("interval", interval)
        putInt("duration", duration)
        putBoolean("awake", keepAwake)
        putString("format", output.format.name)
        putInt("quality", output.quality)
        putString("resolution", output.resolution.name)
        putString("folder", output.folder)
        putString("prefix", output.prefix)
        putBoolean("ai", ai.enabled)
        putString("sensitivity", ai.sensitivity.name)
        putBoolean("similar", ai.skipSimilar)
        putBoolean("exposure", ai.exposure)
        putBoolean("best", ai.highlightBest)
        putBoolean("details", ai.details)
        putBoolean("warn", warnLarge)
        putBoolean("zoom", zoomEnabled)
        putBoolean("light", lightweight)
        putInt("budget", budgetMb)
        putBoolean("resume", resume)
        putBoolean("background", background)
        putBoolean("doubleFavorite", doubleFavorite)
        putString("naming", output.naming.name)
        putString("tree", output.tree)
        putBoolean("confirm", output.confirm)
        putBoolean("center", ai.center)
        putBoolean("scenes", ai.scenes)
    }
}

private inline fun <reified T : Enum<T>> SharedPreferences.choice(key: String, default: T): T {
    val value = getString(key, null)
    return enumValues<T>().firstOrNull { it.name == value } ?: default
}

fun SharedPreferences.preferences(): Preferences {
    fun name(key: String) = getString(key, null)?.takeIf(::validName) ?: "Stillcut"
    return Preferences(
        theme = choice("theme", ThemeChoice.SYSTEM),
        dynamic = getBoolean("dynamic", true),
        accent = choice("accent", Accent.PURPLE),
        haptics = getBoolean("haptics", true),
        motion = choice("motion", Motion.FULL),
        mode = choice("mode", Mode.ALL),
        interval = getInt("interval", 1).coerceIn(1, 60),
        duration = getInt("duration", 1).takeIf { it in rangePresets } ?: 1,
        keepAwake = getBoolean("awake", true),
        output = ExportOptions(choice("format", PhotoFormat.JPEG), getInt("quality", 100).coerceIn(80, 100),
            choice("resolution", Resolution.ORIGINAL), name("folder"), name("prefix"), choice("naming", Naming.DEFAULT),
            getString("tree", null), getBoolean("confirm", false)),
        ai = AiOptions(getBoolean("ai", true), choice("sensitivity", Sensitivity.BALANCED),
            getBoolean("similar", true), getBoolean("exposure", true), getBoolean("best", true),
            getBoolean("details", false), getBoolean("center", false), getBoolean("scenes", false)),
        warnLarge = getBoolean("warn", true),
        zoomEnabled = getBoolean("zoom", true),
        lightweight = getBoolean("light", false),
        budgetMb = getInt("budget", 0).coerceIn(0, 16384),
        resume = getBoolean("resume", false),
        background = getBoolean("background", false),
        doubleFavorite = getBoolean("doubleFavorite", false),
    )
}
