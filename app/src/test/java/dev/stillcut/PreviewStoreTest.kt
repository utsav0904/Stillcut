package dev.stillcut

import java.io.IOException
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class PreviewStoreTest {
    @Test fun previewsAreUnlinkedBeforeWritingAndReleasedOnClose() {
        val dir = Files.createTempDirectory("stillcut-preview").toFile()
        try {
            val store = PreviewStore(dir)
            val full = ByteArray(131073) { it.toByte() }
            val small = byteArrayOf(7, 8, 9)
            store.use {
                assertTrue(dir.listFiles()!!.isEmpty())
                store.write(12, { it.write(full) }, { it.write(small) })
                store.write(34, { it.write(small) }, { it.write(full) })
                assertTrue(dir.listFiles()!!.isEmpty())
                val first = store.open(12)
                assertEquals(0, first.read())
                assertArrayEquals(small, store.open(12, thumbnail = true).readBytes())
                assertArrayEquals(small, store.open(34).readBytes())
                assertArrayEquals(full, store.open(34, thumbnail = true).readBytes())
                assertArrayEquals(full.copyOfRange(1, full.size), first.readBytes())
                assertEquals(-1, first.read())
            }
            assertFalse(store.isOpen)
            assertThrows(IOException::class.java) { store.open(12) }
            store.close()
            assertTrue(dir.listFiles()!!.isEmpty())
        } finally { dir.deleteRecursively() }
    }

    @Test fun failedWritesDoNotLeaveFilesOrAReadableEntry() {
        val dir = Files.createTempDirectory("stillcut-preview").toFile()
        try {
            val store = PreviewStore(dir)
            assertThrows(IOException::class.java) {
                store.use { it.write(77, { out -> out.write(1) }, { throw IOException("Full") }) }
            }
            assertFalse(store.isOpen)
            assertTrue(dir.listFiles()!!.isEmpty())
        } finally { dir.deleteRecursively() }
    }
}
