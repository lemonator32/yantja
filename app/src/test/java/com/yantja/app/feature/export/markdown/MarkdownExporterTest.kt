package com.yantja.app.feature.export.markdown

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.yantja.app.core.archive.ExportScope
import com.yantja.app.core.database.AttachmentEntity
import com.yantja.app.core.database.EntryEntity
import com.yantja.app.core.database.EntryTagCrossRef
import com.yantja.app.core.database.JournalEntity
import com.yantja.app.core.database.TagEntity
import com.yantja.app.core.database.YantjaDatabase
import com.yantja.app.core.markdown.MarkdownText
import com.yantja.app.core.media.MediaFiles
import com.yantja.app.testing.inMemoryDatabase
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipInputStream
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MarkdownExporterTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var dir: File
    private lateinit var database: YantjaDatabase
    private lateinit var media: MediaFiles

    @Before
    fun setUp() {
        dir = File(context.cacheDir, "md-test-${System.nanoTime()}").apply { mkdirs() }
        database = inMemoryDatabase()
        media = MediaFiles(dir)
    }

    @After
    fun tearDown() {
        database.close()
        dir.deleteRecursively()
    }

    private val journal = JournalEntity("J".repeat(32), "Travel: 2023", 0, 0, 0, 0)

    private fun entry(id: String, body: String, localDate: String = "2023-05-01", deletedAt: Long? = null) =
        EntryEntity(
            id = id, journalId = journal.id, body = body, preview = MarkdownText.preview(body),
            searchText = MarkdownText.plainText(body), entryAt = 1_682_900_000_000, timeZone = "Australia/Adelaide",
            isAllDay = false, localDate = localDate, isFavorite = true, isPinned = false, isDraft = body.isBlank(),
            latitude = -34.9, longitude = 138.6, placeName = "Central \"Market\"", locality = null, adminArea = null,
            country = null, weatherJson = null, source = null, extrasJson = null, createdAt = 0, modifiedAt = 0,
            deletedAt = deletedAt,
        )

    private fun export(scope: ExportScope = ExportScope()): Map<String, String> = runBlocking {
        val out = ByteArrayOutputStream()
        MarkdownExporter(database, media).write(out, scope)
        ZipInputStream(ByteArrayInputStream(out.toByteArray())).use { zip ->
            generateSequence { zip.nextEntry }.associate { it.name to zip.readBytes().toString(Charsets.UTF_8) }
        }
    }

    @Test
    fun writesFrontMatterRelativeMediaAndEntryLinks() = runBlocking {
        database.journalDao().upsert(journal)
        val photo = media.store(ByteArrayInputStream("jpeg".toByteArray()), "jpeg")
        val a = "A".repeat(32)
        val b = "B".repeat(32)
        database.entryDao().upsert(
            entry(a, "# Morning at the market\n\n![](yantja://attachment/P1)\n\nSee [later](yantja://entry/$b)."),
        )
        database.entryDao().upsert(entry(b, "Evening walk", localDate = "2024-01-02"))
        database.attachmentDao().insert(
            AttachmentEntity(
                "P1", a, "photo", photo.ref.sha256, "jpeg", "image/jpeg", 4, null, null, null, 0, null, null,
                null, null, null, null, 0,
            ),
        )
        database.tagDao().insert(TagEntity("T1", "food"))
        database.tagDao().insertEntryTags(listOf(EntryTagCrossRef(a, "T1")))

        val files = export()
        val first = files.getValue("Travel 2023/2023/2023-05-01 Morning at the market.md")
        assertTrue(first.startsWith("---\nid: $a\n"))
        assertTrue("date: 2023-05-01T" in first)
        assertTrue("timezone: \"Australia/Adelaide\"" in first)
        assertTrue("tags: [\"food\"]" in first)
        assertTrue("favorite: true" in first)
        assertTrue("  place: \"Central \\\"Market\\\"\"" in first)
        assertTrue("![](../media/${photo.ref.sha256}.jpeg)" in first)
        assertTrue("[later](../2024/2024-01-02%20Evening%20walk.md)" in first)
        assertTrue("Travel 2023/media/${photo.ref.sha256}.jpeg" in files)
    }

    @Test
    fun leavesOutDraftsAndTrashAndDeduplicatesNames() = runBlocking {
        database.journalDao().upsert(journal)
        database.entryDao().upsert(entry("1".repeat(32), "Same title"))
        database.entryDao().upsert(entry("2".repeat(32), "Same title"))
        database.entryDao().upsert(entry("3".repeat(32), ""))
        database.entryDao().upsert(entry("4".repeat(32), "Gone", deletedAt = 5))

        val names = export().keys
        assertEquals(
            setOf("Travel 2023/2023/2023-05-01 Same title.md", "Travel 2023/2023/2023-05-01 Same title 2.md"),
            names,
        )
        assertFalse(names.any { "Gone" in it })
    }

    @Test
    fun namesAreSafeAndShort() {
        assertEquals("a b c", MarkdownNames.sanitize("a/b:c"))
        assertEquals("hidden", MarkdownNames.sanitize("..hidden"))
        assertTrue(MarkdownNames.sanitize("word ".repeat(40)).length <= 60)
        assertEquals("2023-05-01", MarkdownNames.fileBase("2023-05-01", "![](yantja://attachment/X)"))
        assertEquals("2023-05-01 Title", MarkdownNames.fileBase("2023-05-01", "## *Title* ##\n\ntext"))
    }

    @Test
    fun relativePaths() {
        assertEquals("b.md", MarkdownDocument.relativePath("J/2023/a.md", "J/2023/b.md"))
        assertEquals("../2024/b.md", MarkdownDocument.relativePath("J/2023/a.md", "J/2024/b.md"))
        assertEquals("../../K/2023/b.md", MarkdownDocument.relativePath("J/2023/a.md", "K/2023/b.md"))
    }
}
