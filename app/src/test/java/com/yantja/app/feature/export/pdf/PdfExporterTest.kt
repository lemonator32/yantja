package com.yantja.app.feature.export.pdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.yantja.app.core.archive.ExportScope
import com.yantja.app.core.database.AttachmentEntity
import com.yantja.app.core.database.EntryEntity
import com.yantja.app.core.database.JournalEntity
import com.yantja.app.core.database.YantjaDatabase
import com.yantja.app.core.markdown.MarkdownText
import com.yantja.app.core.media.MediaFiles
import com.yantja.app.testing.inMemoryDatabase
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode

/** Pages drawn onto small bitmaps, counted. */
private class CountingSink : PageSink {
    var started = 0
    var finished = 0

    override fun startPage(number: Int, width: Int, height: Int): Canvas {
        started++
        return Canvas(Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888))
    }

    override fun finishPage() {
        finished++
    }
}

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PdfExporterTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var dir: File
    private lateinit var database: YantjaDatabase
    private lateinit var media: MediaFiles
    private val journal = JournalEntity("J".repeat(32), "Daily", 0, 0, 0, 0)
    private val labels = PdfLabels("Video", "Audio", "PDF")

    @Before
    fun setUp() {
        dir = File(context.cacheDir, "pdf-test-${System.nanoTime()}").apply { mkdirs() }
        database = inMemoryDatabase()
        media = MediaFiles(File(dir, "files"))
        runBlocking { database.journalDao().upsert(journal) }
    }

    @After
    fun tearDown() {
        database.close()
        dir.deleteRecursively()
    }

    private fun entry(n: Int, body: String, deletedAt: Long? = null) = runBlocking {
        database.entryDao().upsert(
            EntryEntity(
                id = "%032d".format(n), journalId = journal.id, body = body, preview = MarkdownText.preview(body),
                searchText = MarkdownText.plainText(body), entryAt = 1_682_900_000_000 + n, timeZone = "UTC",
                isAllDay = false, localDate = "2023-05-01", isFavorite = true, isPinned = false,
                isDraft = body.isBlank(), latitude = null, longitude = null, placeName = "Adelaide", locality = null,
                adminArea = null, country = null, weatherJson = null, source = null, extrasJson = null, createdAt = 0,
                modifiedAt = 0, deletedAt = deletedAt,
            ),
        )
    }

    private fun photo(entry: Int, id: String) = runBlocking {
        val bitmap = Bitmap.createBitmap(400, 300, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }
        val png = ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        val stored = media.store(ByteArrayInputStream(png), "png")
        database.attachmentDao().insert(
            AttachmentEntity(
                id, "%032d".format(entry), "photo", stored.ref.sha256, "png", "image/png", png.size.toLong(), 400,
                300, null, 0, null, null, null, null, null, null, 0,
            ),
        )
    }

    private fun exporter() = PdfExporter(database, media, labels, Locale.UK)

    private fun render(options: PdfOptions = PdfOptions()) = runBlocking {
        val sink = CountingSink()
        val result = exporter().render(sink, ExportScope(), options)
        Triple(sink, result, sink.started)
    }

    @Test
    fun rendersEveryBlockKindAndLeavesOutDraftsAndTrash() {
        entry(
            1,
            "# Heading\n\nSome **bold**, *italic*, `code` and a [link](https://example.org).\n\n" +
                "> A quote\n\n- one\n- two\n  - nested\n\n1. first\n2. second\n\n- [x] done\n- [ ] todo\n\n" +
                "```\nval x = 1\n```\n\n---\n\n![A caption](yantja://attachment/P1)\n\n<b>raw html</b>",
        )
        photo(1, "P1")
        entry(2, "")
        entry(3, "Trashed", deletedAt = 5)

        val (sink, result, _) = render()
        assertEquals(1, result.entries)
        assertEquals(1, result.mediaFiles)
        assertTrue(result.problems.isEmpty())
        assertEquals(sink.started, sink.finished)
    }

    @Test
    fun longTextFlowsOntoMorePages() {
        entry(1, (1..400).joinToString("\n\n") { "Paragraph $it with enough words to take up a line or two of text." })
        val (sink, _, _) = render()
        assertTrue("pages: ${sink.started}", sink.started > 5)
        assertEquals(sink.started, sink.finished)
    }

    @Test
    fun photosCanBeLeftOut() {
        entry(1, "Text\n\n![](yantja://attachment/P1)")
        photo(1, "P1")
        assertEquals(0, render(PdfOptions(includePhotos = false)).second.mediaFiles)
    }

    @Test
    fun aMissingPhotoIsReported() {
        entry(1, "Text\n\n![](yantja://attachment/P1)")
        runBlocking {
            database.attachmentDao().insert(
                AttachmentEntity(
                    "P1", "%032d".format(1), "photo", "0".repeat(64), "jpeg", "image/jpeg", 1, null, null, null, 0,
                    null, null, null, null, null, null, 0,
                ),
            )
        }
        assertEquals(1, render().second.problems.size)
    }

    @Test
    fun anEmptyExportIsStillAOnePageDocument() {
        val (sink, result, _) = render()
        assertEquals(0, result.entries)
        assertEquals(1, sink.started)
    }

    /** Robolectric's PdfDocument cannot make pages; this runs only where it can (it is checked on devices). */
    @Test
    fun writesAPdfFile() {
        val works = runCatching {
            android.graphics.pdf.PdfDocument().run {
                finishPage(startPage(android.graphics.pdf.PdfDocument.PageInfo.Builder(10, 10, 1).create()))
                close()
            }
        }.isSuccess
        assumeTrue("PdfDocument is not functional here", works)
        entry(1, "Hello\n\n![](yantja://attachment/P1)")
        photo(1, "P1")
        val out = ByteArrayOutputStream()
        runBlocking { exporter().write(out, ExportScope(), PdfOptions(pageSize = PdfPageSize.Letter)) }
        val bytes = out.toByteArray()
        assertTrue(bytes.size > 100)
        assertEquals("%PDF", bytes.copyOfRange(0, 4).toString(Charsets.US_ASCII))
    }

    @Test
    fun pageSizeFollowsTheCountry() {
        assertEquals(PdfPageSize.Letter, PdfPageSize.defaultFor(Locale.US))
        assertEquals(PdfPageSize.A4, PdfPageSize.defaultFor(Locale.UK))
    }
}
