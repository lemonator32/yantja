package com.yantja.app.core.backup

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.yantja.app.core.archive.YantjaArchiveReader
import com.yantja.app.core.database.AttachmentEntity
import com.yantja.app.core.database.EntryEntity
import com.yantja.app.core.database.JournalEntity
import com.yantja.app.core.database.YantjaDatabase
import com.yantja.app.core.markdown.MarkdownText
import com.yantja.app.core.media.MediaFiles
import com.yantja.app.core.settings.BackupFrequency
import com.yantja.app.core.settings.BackupSettings
import com.yantja.app.feature.importer.ImportStatus
import com.yantja.app.feature.importer.yantja.ExternalMedia
import com.yantja.app.feature.importer.yantja.YantjaArchiveImporter
import com.yantja.app.testing.MutableClock
import com.yantja.app.testing.inMemoryDatabase
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.time.Duration
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** A backup folder in memory. */
private class MemoryFolder : BackupFolder {
    val files = LinkedHashMap<String, ByteArray>()
    var writes = 0
    var failWritesOf: ((String) -> Boolean)? = null

    private fun key(dir: String?, name: String) = if (dir == null) name else "$dir/$name"

    override fun list(dir: String?): List<BackupFolder.FileInfo> = files.filterKeys { path ->
        if (dir == null) '/' !in path else path.startsWith("$dir/")
    }.map { (path, bytes) -> BackupFolder.FileInfo(path.substringAfterLast('/'), bytes.size.toLong()) }

    override fun write(dir: String?, name: String, mimeType: String): OutputStream {
        val key = key(dir, name)
        if (failWritesOf?.invoke(key) == true) {
            files[key] = ByteArray(0)
            return object : OutputStream() {
                override fun write(b: Int) = throw IOException("disk full")
            }
        }
        writes++
        return object : ByteArrayOutputStream() {
            override fun close() {
                files[key] = toByteArray()
            }
        }
    }

    override fun read(dir: String?, name: String): InputStream? = files[key(dir, name)]?.let(::ByteArrayInputStream)

    override fun delete(dir: String?, name: String): Boolean = files.remove(key(dir, name)) != null

    val archives get() = files.keys.filter { '/' !in it }.sorted()
    val media get() = files.keys.filter { it.startsWith("media/") }.map { it.removePrefix("media/") }.toSet()
}

@RunWith(AndroidJUnit4::class)
class BackupRunnerTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val clock = MutableClock()
    private lateinit var dir: File
    private lateinit var database: YantjaDatabase
    private lateinit var media: MediaFiles
    private val journal = JournalEntity("J".repeat(32), "Daily", 0, 0, 0, 0)

    @Before
    fun setUp() {
        dir = File(context.cacheDir, "backup-test-${System.nanoTime()}").apply { mkdirs() }
        database = inMemoryDatabase()
        media = MediaFiles(File(dir, "files"))
        runBlocking { database.journalDao().upsert(journal) }
    }

    @After
    fun tearDown() {
        database.close()
        dir.deleteRecursively()
    }

    private fun runner() = BackupRunner(database, media, clock, "test", File(dir, "tmp"))

    private fun backUp(folder: BackupFolder, keep: Int = 7) = runBlocking {
        runner().run(folder, keep).also { clock.advance(Duration.ofDays(1)) }
    }

    /** An entry with one photo; returns the photo's file name. */
    private fun entryWithPhoto(n: Int, deleted: Boolean = false): String = runBlocking {
        val id = "%032d".format(n)
        val photo = media.store(ByteArrayInputStream("photo $n".toByteArray()), "jpeg")
        val body = "Entry $n\n\n![](yantja://attachment/P$n)"
        database.entryDao().upsert(
            EntryEntity(
                id = id, journalId = journal.id, body = body, preview = MarkdownText.preview(body),
                searchText = MarkdownText.plainText(body), entryAt = 1_000L * n, timeZone = "UTC", isAllDay = false,
                localDate = "2026-01-01", isFavorite = false, isPinned = false, isDraft = false, latitude = null,
                longitude = null, placeName = null, locality = null, adminArea = null, country = null,
                weatherJson = null, source = null, extrasJson = null, createdAt = 0, modifiedAt = 0, deletedAt = null,
            ),
        )
        database.attachmentDao().insert(
            AttachmentEntity(
                "P$n", id, "photo", photo.ref.sha256, "jpeg", "image/jpeg", 7, null, null, null, 0, null, null,
                null, null, null, null, 0,
            ),
        )
        "${photo.ref.sha256}.jpeg"
    }

    /** Gone for good, as after the trash is purged. */
    private fun removeEntry(n: Int) = runBlocking {
        database.attachmentDao().delete("%032d".format(n), listOf("P$n"))
        database.entryDao().upsert(database.entryDao().get("%032d".format(n))!!.copy(deletedAt = 1))
        database.entryDao().deleteAllTrashed()
    }

    @Test
    fun writesMetadataArchiveAndCopiesMediaOnlyOnce() {
        val first = entryWithPhoto(1)
        val folder = MemoryFolder()

        val outcome = backUp(folder)
        assertEquals(1, outcome.entries)
        assertEquals(1, outcome.mediaCopied)
        assertEquals(setOf(first), folder.media)
        assertEquals(listOf(outcome.archiveName), folder.archives)
        assertTrue(BackupRunner.isBackupArchive(outcome.archiveName))
        val manifest = YantjaArchiveReader({ folder.read(null, outcome.archiveName)!! }).manifest()
        assertFalse(manifest.mediaIncluded)
        assertTrue(manifest.complete)

        val second = entryWithPhoto(2)
        val again = backUp(folder)
        assertEquals(1, again.mediaCopied)
        assertEquals(setOf(first, second), folder.media)
        assertEquals(2, folder.archives.size)
    }

    @Test
    fun recopiesAMediaFileWhoseSizeIsWrong() {
        val photo = entryWithPhoto(1)
        val folder = MemoryFolder()
        folder.files["media/$photo"] = ByteArray(2)

        assertEquals(1, backUp(folder).mediaCopied)
        assertEquals("photo 1", folder.files.getValue("media/$photo").toString(Charsets.UTF_8))
    }

    @Test
    fun keepsTheNewestArchivesAndPrunesMediaNoneOfThemUse() {
        val folder = MemoryFolder()
        val old = entryWithPhoto(1)
        backUp(folder, keep = 2)
        removeEntry(1)
        val kept = entryWithPhoto(2)
        backUp(folder, keep = 2)
        // Two archives kept; the first still refers to the old photo.
        assertEquals(setOf(old, kept), folder.media)

        val outcome = backUp(folder, keep = 2)
        assertEquals(1, outcome.archivesDeleted)
        assertEquals(1, outcome.mediaDeleted)
        assertEquals(2, folder.archives.size)
        assertEquals(setOf(kept), folder.media)
    }

    @Test
    fun leavesOtherFilesAlone() {
        val folder = MemoryFolder()
        folder.files["notes.txt"] = "mine".toByteArray()
        folder.files["media/readme.txt"] = "mine".toByteArray()
        entryWithPhoto(1)
        repeat(3) { backUp(folder, keep = 1) }
        assertTrue("notes.txt" in folder.files)
        assertTrue("media/readme.txt" in folder.files)
        assertEquals(1, folder.archives.count { BackupRunner.isBackupArchive(it) })
    }

    @Test
    fun keepsAllMediaWhenAKeptArchiveIsUnreadable() {
        val folder = MemoryFolder()
        val photo = entryWithPhoto(1)
        backUp(folder)
        removeEntry(1)
        folder.files["backup-2000-01-01-000000.yantja.zip"] = "not a zip".toByteArray()

        val outcome = backUp(folder)
        assertEquals(0, outcome.mediaDeleted)
        assertTrue(photo in folder.media)
    }

    @Test
    fun aFailedArchiveWriteLeavesNoArchiveButKeepsCopiedMedia() {
        val folder = MemoryFolder()
        val photo = entryWithPhoto(1)
        folder.failWritesOf = { '/' !in it }

        val failed = runCatching { runBlocking { runner().run(folder, 7) } }
        assertTrue(failed.isFailure)
        assertTrue(folder.archives.isEmpty())
        assertEquals(setOf(photo), folder.media)
    }

    @Test
    fun aBackupRestoresWithItsPhotos() {
        val folder = MemoryFolder()
        val photo = entryWithPhoto(1)
        val outcome = backUp(folder)

        val target = inMemoryDatabase()
        val targetMedia = MediaFiles(File(dir, "restored"))
        try {
            val report = runBlocking {
                YantjaArchiveImporter(target, targetMedia, clock) { Long.MAX_VALUE }.import(
                    open = { folder.read(null, outcome.archiveName)!! },
                    fileName = outcome.archiveName,
                    externalMedia = ExternalMedia { sha, ext -> folder.read(BackupFolder.MEDIA, "$sha.$ext") },
                )
            }
            assertEquals(ImportStatus.Completed, report.status)
            assertEquals(1, report.counts.entriesCreated)
            assertEquals(1, report.counts.mediaImported)
            val sha = photo.substringBefore('.')
            assertTrue(targetMedia.fileFor(com.yantja.app.core.model.MediaRef(sha, "jpeg")).isFile)
        } finally {
            target.close()
        }
    }

    @Test
    fun overdueAfterAWeekPastTheSchedule() {
        val day = Duration.ofDays(1).toMillis()
        val on = BackupSettings(folder = "content://x", enabled = true, enabledAt = 0)
        assertFalse(BackupRepository.isOverdue(on, 7 * day))
        assertTrue(BackupRepository.isOverdue(on, 9 * day))
        assertFalse(BackupRepository.isOverdue(on.copy(lastSuccessAt = 5 * day), 9 * day))
        assertFalse(BackupRepository.isOverdue(on.copy(frequency = BackupFrequency.Weekly), 13 * day))
        assertTrue(BackupRepository.isOverdue(on.copy(frequency = BackupFrequency.Weekly), 15 * day))
        assertFalse(BackupRepository.isOverdue(on.copy(enabled = false), 100 * day))
    }
}
