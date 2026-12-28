package dev.stillcut

import java.io.Closeable
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.Channels
import java.util.concurrent.ConcurrentHashMap

/**
 * One open file per extraction. Remove the directory entry BEFORE writing pixels.
 * Closing the handle (including on process death) releases all the interval's data.
 * One writer during extraction, then independent positional reads from the grid and viewer.
 */
class PreviewStore(directory: File, val lightweight: Boolean = false, val budgetMb: Int = 0) : Closeable {
    private data class Entry(val start: Long, val thumb: Long, val end: Long)
    private val entries = ConcurrentHashMap<Long, Entry>()
    private val file = openAnonymous(directory)
    private val channel = file.channel
    private val stream = Channels.newOutputStream(channel)
    private val output = object : OutputStream() {
        private fun checkLimit(count: Int) {
            if (budgetMb > 0 && channel.position() + count > budgetMb * MIB) throw ExtractionFailure.Budget()
        }
        override fun write(value: Int) {
            checkLimit(1)
            stream.write(value)
        }
        override fun write(bytes: ByteArray, offset: Int, length: Int) {
            checkLimit(length)
            stream.write(bytes, offset, length)
        }
    }
    @Volatile var bytes = 0L
        private set
    private val cache = lazy { ThumbnailCache() }
    internal val thumbnails get() = cache.value
    val count get() = entries.size
    val isOpen get() = channel.isOpen

    fun write(us: Long, full: (OutputStream) -> Unit, thumbnail: (OutputStream) -> Unit) {
        if (entries.containsKey(us)) throw IOException("Duplicate presentation timestamp")
        val start = channel.position()
        full(output)
        val thumb = channel.position()
        thumbnail(output)
        val end = channel.position()
        if (start >= thumb || thumb >= end) throw IOException("Incomplete preview")
        bytes = end
        entries[us] = Entry(start, thumb, end)
    }

    fun open(us: Long, thumbnail: Boolean = false): InputStream {
        val entry = entries[us] ?: throw IOException("Preview unavailable")
        val end = if (thumbnail) entry.end else entry.thumb
        return object : InputStream() {
            private var offset = if (thumbnail) entry.thumb else entry.start
            private val one = ByteArray(1)

            override fun read(): Int = if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 255

            override fun read(bytes: ByteArray, off: Int, len: Int): Int {
                if (len == 0) return 0
                if (offset >= end) return -1
                val count = minOf(len.toLong(), end - offset).toInt()
                val n = channel.read(ByteBuffer.wrap(bytes, off, count), offset)
                if (n < 0) throw EOFException("Incomplete preview")
                offset += n
                return n
            }

            override fun available(): Int = (end - offset).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        }
    }

    override fun close() {
        try { file.close() } finally { entries.clear(); if (cache.isInitialized()) thumbnails.clear() }
    }

    private fun openAnonymous(directory: File): RandomAccessFile {
        if (!directory.isDirectory && !directory.mkdirs() && !directory.isDirectory) {
            throw IOException("Couldn’t open preview cache")
        }
        val temp = File.createTempFile("interval-", ".tmp", directory)
        try {
            val handle = RandomAccessFile(temp, "rw")
            if (temp.delete()) return handle
            handle.close()
            throw IOException("Couldn’t unlink preview cache")
        } finally {
            if (temp.exists()) temp.delete()
        }
    }
}
