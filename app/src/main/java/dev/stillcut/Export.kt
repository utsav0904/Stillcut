package dev.stillcut

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.MediaStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.IOException
import java.io.OutputStream

@Suppress("DEPRECATION")
internal fun Bitmap.writePhoto(options: ExportOptions, stream: java.io.OutputStream) {
    val (w, h) = options.resolution.fit(width, height)
    val image = if (w == width && h == height) this else Bitmap.createScaledBitmap(this, w, h, true)
    try {
        val encoder = when (options.format) {
            PhotoFormat.JPEG -> Bitmap.CompressFormat.JPEG
            PhotoFormat.PNG -> Bitmap.CompressFormat.PNG
            PhotoFormat.WEBP -> if (Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSLESS
                else Bitmap.CompressFormat.WEBP
        }
        val quality = if (options.format == PhotoFormat.JPEG) options.quality else 100
        if (!image.compress(encoder, quality, stream)) throw IOException("Write failed")
    } finally {
        if (image !== this) image.recycle()
    }
}

internal suspend fun Context.writeExport(clip: Clip, previews: PreviewStore, us: Long, options: ExportOptions, output: OutputStream) {
    if (options.canCopyOriginal && !previews.lightweight) {
        val context = currentCoroutineContext()
        previews.open(us).use { input ->
            val buffer = ByteArray(65536)
            while (true) {
                context.ensureActive()
                val count = input.read(buffer)
                if (count < 0) break
                output.write(buffer, 0, count)
            }
        }
    } else {
        val bitmap = try { decodeOriginal(clip, us) } catch (e: Exception) {
            if (e is CancellationException || e is ExtractionFailure) throw e
            throw ExtractionFailure.Source()
        }
        try { bitmap.writePhoto(options, output) } finally { bitmap.recycle() }
    }
}

suspend fun Context.export(clip: Clip, previews: PreviewStore, us: Long, options: ExportOptions,
                           name: String = options.fileName(System.currentTimeMillis(), us)): Uri {
    require(validName(options.folder) && validName(options.prefix))
    currentCoroutineContext().ensureActive()
    val tree = options.tree?.let(Uri::parse)
    val values = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, name)
        put(MediaStore.Images.Media.MIME_TYPE, options.format.mime)
        put(MediaStore.Images.Media.RELATIVE_PATH, options.path)
        put(MediaStore.Images.Media.IS_PENDING, 1)
    }
    val uri = (if (tree != null) {
        val parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        DocumentsContract.createDocument(contentResolver, parent, options.format.mime, name)
    } else contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values))
        ?: throw IOException("Could not create photo")
    try {
        val stream = contentResolver.openOutputStream(uri) ?: throw IOException("No output")
        stream.use { writeExport(clip, previews, us, options, it) }
        currentCoroutineContext().ensureActive()
        if (tree == null) {
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            if (contentResolver.update(uri, values, null, null) < 1) throw IOException("Could not publish")
        }
        return uri
    } catch (e: Exception) {
        runCatching {
            if (tree == null) contentResolver.delete(uri, null, null)
            else DocumentsContract.deleteDocument(contentResolver, uri)
        }
        throw e
    }
}
