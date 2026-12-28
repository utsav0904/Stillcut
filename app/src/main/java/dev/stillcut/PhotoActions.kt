package dev.stillcut

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import kotlinx.coroutines.*
import java.io.File

internal fun Context.openPhoto(uri: Uri, vm: Studio) {
    try {
        startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "image/*")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
    } catch (_: RuntimeException) { vm.notifyUser("No viewer could open this photo.") }
}

internal suspend fun Context.sharePhoto(vm: Studio, frame: Frame) {
    val clip = vm.clip ?: return
    val session = vm.previews ?: return
    val options = vm.settings.output
    try {
        val uri = withContext(Dispatchers.IO) {
            val dir = File(cacheDir, "shared").apply { mkdirs() }
            val file = File.createTempFile("Stillcut-", ".${options.format.extension}", dir)
            try {
                file.outputStream().use { writeExport(clip, session, frame.timeUs, options, it) }
                FileProvider.getUriForFile(this@sharePhoto, "$packageName.share", file)
            } catch (e: Exception) {
                file.delete()
                throw e
            }
        }
        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType(options.format.mime)
            .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Share photo"))
    } catch (e: Exception) {
        if (e is CancellationException) throw e
        vm.notifyUser("Couldn’t share this photo. Check the source and try again.")
    }
}
