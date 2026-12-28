package dev.stillcut

import androidx.compose.ui.res.stringResource

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException

private const val profile = "https://github.com/utsav0904"
private const val repository = "$profile/Stillcut"

private enum class Notice(val title: String, val asset: String? = null, val body: String = "") {
    GUIDE("Using Stillcut", body = """Select a video and swipe up to choose a time range. Scroll the wheels or tap a time heading to enter precise seconds or clock times. The last whole second includes any remaining fraction of the clip.

All frames keeps each decoded frame. Interval mode keeps the strongest candidate in each interval, or the first frame if AI picks are off.

A sparkle marks a recommendation. Long-press and drag to select photos. Select two to compare, or use More to save AI picks. Open a frame and swipe or tap either edge to browse. Tap the center to hide controls. Use the star to mark a favorite. Slide the filmstrip to preview frames as you drag. Pinch or double-tap to zoom, then drag to inspect details. Double-tap again to fit the frame. Save photos before leaving the grid."""),
    AI("How AI picks work", body = """A small model on your device checks 25 areas of each frame, including the center. It also checks a second scale when needed on larger frames. It compares focus and, if enabled, exposure. It can skip similar shots and mark the strongest pick.

A clip may have no picks. Texture, noise and low light can affect results. The model does not recognize people or know which moments matter to you."""),
    PRIVACY("Privacy", body = """Stillcut uses the Android picker to read the video you choose. Video decoding and AI analysis happen on this device. Stillcut has no internet permission and sends no video, usage data or analytics.

Optional resume remembers the last picker video and time range until disabled. Sharing creates a private temporary copy for the receiving app. Copies older than one hour are removed on startup. Custom folders may use a provider you choose.

Temporary previews use private storage only while the extraction is open. Leaving the grid or closing Stillcut releases them. Switching apps keeps the current session open. Saved photos remain in your Pictures folder.

Preferences are stored on this device. GitHub links open outside Stillcut. Tapping the version copies only the app version, build number and Android version."""),
    LICENSE("Stillcut · Apache 2.0", "LICENSE"),
    FONT("Manrope · SIL Open Font License", "Manrope-OFL.txt"),
    SYMBOLS("Material Symbols · Apache 2.0", "Material-Symbols-Apache.txt")
}

@Composable
internal fun About(vm: Studio) {
    val context = LocalContext.current
    val version = "Version ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})"
    var notice by rememberSaveable { mutableStateOf<Notice?>(null) }
    fun open(url: String) {
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: ActivityNotFoundException) {
            vm.notifyUser("No app is available to open GitHub.")
        } catch (_: SecurityException) {
            vm.notifyUser("This device blocked the GitHub link.")
        }
    }
    val entrance = rememberEntrance()
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(30.dp)).background(colors.primaryContainer)
        .padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(76.dp).graphicsLayer {
            scaleX = .9f + .1f * entrance.value
            scaleY = scaleX
            rotationZ = (entrance.value - 1f) * 7
        }.background(colors.primary, RoundedCornerShape(24.dp)), contentAlignment = Alignment.Center) {
            Image(painterResource(R.drawable.launcher_foreground), null, Modifier.requiredSize(116.dp),
                colorFilter = ColorFilter.tint(colors.onPrimary))
        }
        Text(stringResource(R.string.app_name), Modifier.padding(top = 12.dp), color = colors.onPrimaryContainer,
            fontSize = 27.sp, fontWeight = FontWeight.ExtraBold)
        Text(stringResource(R.string.ui_find_the_clearest_moment_in_a_video), color = colors.onPrimaryContainer,
            fontSize = 14.sp, textAlign = TextAlign.Center)
        Text(version, Modifier.clip(RoundedCornerShape(16.dp)).clickable(
            role = Role.Button, onClickLabel = "Copy version details") {
            val clipboard = context.getSystemService(ClipboardManager::class.java)
            clipboard?.setPrimaryClip(ClipData.newPlainText("Stillcut", "Stillcut $version · Android ${Build.VERSION.RELEASE}"))
            if (Build.VERSION.SDK_INT < 33) vm.notifyUser("Version details copied")
        }.heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 14.dp),
            color = colors.onPrimaryContainer, fontWeight = FontWeight.Bold, fontSize = 14.sp)
    }
    Group(stringResource(R.string.ui_developer)) {
        Entry(stringResource(R.string.ui_utsav), "GitHub · @utsav0904", R.drawable.ic_person, external = true) { open(profile) }
        Entry(stringResource(R.string.ui_source_code), "utsav0904/Stillcut", R.drawable.ic_code, external = true) { open(repository) }
        Entry(stringResource(R.string.ui_check_for_updates), "Open the latest release on GitHub", R.drawable.ic_download, external = true) {
            open("$repository/releases/latest")
        }
        Entry(stringResource(R.string.ui_what_s_new), "Release history", R.drawable.ic_book, external = true) { open("$repository/releases") }
        Entry(stringResource(R.string.ui_report_a_bug), icon = R.drawable.ic_feedback, external = true) { open("$repository/issues/new?title=Bug%20report%20-%20") }
        Entry(stringResource(R.string.ui_request_a_feature), icon = R.drawable.ic_auto_awesome, external = true) { open("$repository/issues/new?title=Feature%20request%20-%20") }
    }
    Group(stringResource(R.string.ui_help_and_privacy)) {
        Entry(Notice.GUIDE.title, icon = R.drawable.ic_book) { notice = Notice.GUIDE }
        Entry(Notice.AI.title, icon = R.drawable.ic_auto_awesome) { notice = Notice.AI }
        Entry(Notice.PRIVACY.title, "On-device processing", R.drawable.ic_lock) { notice = Notice.PRIVACY }
    }
    Group(stringResource(R.string.ui_open_source_licenses_and_credits)) {
        Notice.entries.filter { it.asset != null }.forEach { item ->
            Entry(item.title) { notice = item }
        }
    }
    Text(stringResource(R.string.ui_2026_utsav0904), Modifier.fillMaxWidth().padding(top = 24.dp), textAlign = TextAlign.Center,
        fontSize = 13.sp, color = colors.onSurfaceVariant)
    notice?.let { item ->
        val text by produceState(item.body, item) {
            val file = item.asset ?: return@produceState
            value = withContext(Dispatchers.IO) {
                try { context.assets.open("notices/$file").bufferedReader().use { it.readText() } }
                catch (_: IOException) { "Couldn’t open this notice. The license is also in the source repository." }
            }
        }
        AlertDialog(modifier = Modifier.dialogEntrance(), onDismissRequest = { notice = null }, title = { Heading(item.title) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    SelectionContainer { Text(text, lineHeight = 22.sp) }
                }
            }, confirmButton = { TextButton(onClick = { notice = null }) { Text(stringResource(R.string.ui_close)) } })
    }
}
