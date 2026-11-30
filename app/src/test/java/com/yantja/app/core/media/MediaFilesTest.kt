package com.yantja.app.core.media

import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class MediaFilesTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val media by lazy { MediaFiles(folder.root) }

    @Test
    fun store_namesTheFileByItsHash_inATwoCharacterDirectory() {
        val stored = media.store(ByteArrayInputStream("abc".toByteArray()), ".JPG")
        // SHA-256 of "abc".
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", stored.ref.sha256)
        assertEquals("jpg", stored.ref.extension)
        assertEquals(3, stored.sizeBytes)
        val file = media.fileFor(stored.ref)
        assertEquals(File(folder.root, "media/ba/${stored.ref.sha256}.jpg"), file)
        assertEquals("abc", file.readText())
    }

    @Test
    fun identicalContent_isStoredOnce() {
        val a = media.store(ByteArrayInputStream("same".toByteArray()), "png")
        val b = media.store(ByteArrayInputStream("same".toByteArray()), "png")
        assertEquals(a, b)
        assertEquals(1, media.fileFor(a.ref).parentFile!!.listFiles()!!.size)
    }

    @Test
    fun failedCopy_leavesNothingBehind() {
        val broken = object : InputStream() {
            var n = 0

            override fun read(): Int = if (n++ < 10) 1 else throw IOException("gone")
        }
        try {
            media.store(broken, "jpg")
            fail("expected the copy to fail")
        } catch (_: IOException) {
        }
        val leftovers = File(folder.root, "media").walk().filter { it.isFile }.toList()
        assertEquals(emptyList<File>(), leftovers)
    }

    @Test
    fun collectGarbage_deletesOnlyOldUnreferencedFiles() {
        val kept = media.store(ByteArrayInputStream("kept".toByteArray()), "jpg")
        val orphan = media.store(ByteArrayInputStream("orphan".toByteArray()), "jpg")
        val fresh = media.store(ByteArrayInputStream("fresh".toByteArray()), "jpg")
        val now = System.currentTimeMillis()
        val old = now - 2 * MediaFiles.GRACE_MILLIS
        media.fileFor(kept.ref).setLastModified(old)
        media.fileFor(orphan.ref).setLastModified(old)

        val deleted = media.collectGarbage(referenced = setOf(kept.ref.sha256), nowMillis = now)

        assertEquals(1, deleted)
        assertTrue(media.fileFor(kept.ref).exists())
        assertFalse(media.fileFor(orphan.ref).exists())
        // Written moments ago, possibly before its row: left alone.
        assertTrue(media.fileFor(fresh.ref).exists())
    }
}
