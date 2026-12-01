package com.yantja.app.feature.export.share

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.yantja.app.core.archive.ExportItem
import com.yantja.app.core.data.AttachmentRepository
import com.yantja.app.core.database.AttachmentEntity
import com.yantja.app.core.database.EntryEntity
import com.yantja.app.core.database.EntryTagCrossRef
import com.yantja.app.core.database.JournalEntity
import com.yantja.app.core.database.TagEntity
import com.yantja.app.core.database.YantjaDatabase
import com.yantja.app.core.markdown.MarkdownText
import com.yantja.app.testing.MutableClock
import com.yantja.app.testing.inMemoryDatabase
import java.io.File
import java.util.Locale
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ShareTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var dir: File
    private lateinit var database: YantjaDatabase
    private val journal = JournalEntity("J".repeat(32), "Daily", 0, 0, 0, 0)
    private val id = "A".repeat(32)

    @Before
    fun setUp() {
        dir = File(context.cacheDir, "share-test-${System.nanoTime()}").apply { mkdirs() }
        database = inMemoryDatabase()
    }

    @After
    fun tearDown() {
        database.close()
        dir.deleteRecursively()
        File(context.cacheDir, "share").deleteRecursively()
    }

    private fun entry(body: String) = EntryEntity(
        id = id, journalId = journal.id, body = body, preview = MarkdownText.preview(body),
        searchText = MarkdownText.plainText(body), entryAt = 1_682_928_930_000, timeZone = "UTC", isAllDay = false,
        localDate = "2023-05-01", isFavorite = false, isPinned = false, isDraft = false, latitude = -34.9,
        longitude = 138.6, placeName = "Central Market", locality = "Adelaide", adminArea = null, country = null,
        weatherJson = null, source = null, extrasJson = null, createdAt = 0, modifiedAt = 0, deletedAt = null,
    )

    // FileProvider matches canonical paths, which on a Windows build machine differ from the 8.3 temp path\n    // Robolectric hands out; the real provider is used on devices.\n    private fun repository(attachments: AttachmentRepository) = ShareRepository(context, database, attachments)\n        .apply { uriFor = { Uri.fromFile(it) } }\n\n    // FileProvider matches canonical paths, which on a Windows build machine differ from the short temp path
    // Robolectric hands out; the real provider is used on devices.
    private fun repository(attachments: AttachmentRepository) =
        ShareRepository(context, database, attachments).apply { uriFor = { Uri.fromFile(it) } }

    /** A JPEG with a GPS position in its EXIF. */
    private fun jpegWithLocation(file: File): File {
        val bitmap = Bitmap.createBitmap(64, 48, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLUE) }
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        ExifInterface(file).apply {
            setLatLong(-34.9285, 138.6007)
            setAttribute(ExifInterface.TAG_MAKE, "Camera Co")
            saveAttributes()
        }
        assertTrue(PhotoLocation.hasLocation(file))
        return file
    }

    @Test
    fun textHasDateBodyAndTagsWithoutPlaceholders() {
        val item = ExportItem(
            entry(
                "# Market\n\n![](yantja://attachment/P1)\n\n\n\nSee [the walk](yantja://entry/${"B".repeat(32)}).",
            ),
            listOf(TagEntity("T1", "food"), TagEntity("T2", "long weekend")),
            emptyList(),
        )
        val withPlace = ShareText.of(item, includePlace = true, locale = Locale.UK)
        assertEquals(
            "Monday, 1 May 2023, 08:15\nCentral Market, Adelaide\n\n# Market\n\nSee the walk.\n\n#food #long_weekend",
            withPlace,
        )
        assertFalse("Central Market" in ShareText.of(item, includePlace = false, locale = Locale.UK))
    }

    @Test
    fun stripsGpsButKeepsOtherExif() {
        val file = jpegWithLocation(File(dir, "photo.jpeg"))
        val shared = PhotoLocation.strip(file)
        assertEquals(file, shared)
        assertFalse(PhotoLocation.hasLocation(shared))
        assertEquals("Camera Co", ExifInterface(shared).getAttribute(ExifInterface.TAG_MAKE))
    }

    @Test
    fun reencodesFormatsItCannotEdit() {
        val heic = jpegWithLocation(File(dir, "photo.jpeg")).let { File(dir, "photo.heic").also(it::renameTo) }
        val shared = PhotoLocation.strip(heic)
        assertEquals("jpg", shared.extension)
        assertFalse(PhotoLocation.hasLocation(shared))
        assertFalse(heic.exists())
    }

    @Test
    fun sharesTextWithLocationFreePhotoCopies() = runBlocking {
        val attachments = AttachmentRepository(context, database, MutableClock())
        database.journalDao().upsert(journal)
        database.entryDao().upsert(entry("Hello\n\n![](yantja://attachment/P1)"))
        val stored = jpegWithLocation(File(dir, "source.jpeg")).inputStream().use {
            attachments.media.store(it, "jpeg")
        }
        database.attachmentDao().insert(
            AttachmentEntity(
                "P1", id, "photo", stored.ref.sha256, "jpeg", "image/jpeg", stored.sizeBytes, 64, 48, null, 0, null,
                null, null, null, null, null, 0,
            ),
        )
        database.tagDao().insert(TagEntity("T1", "food"))
        database.tagDao().insertEntryTags(listOf(EntryTagCrossRef(id, "T1")))

        val chooser = repository(attachments).intentFor(id, ShareOptions())
        val send = chooser!!.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)!!
        assertEquals(Intent.ACTION_SEND, send.action)
        assertTrue(send.getStringExtra(Intent.EXTRA_TEXT)!!.contains("Hello"))
        assertFalse(send.getStringExtra(Intent.EXTRA_TEXT)!!.contains("Central Market"))
        val uri = send.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        assertNotNull(uri)
        assertTrue(send.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)

        val copy = File(context.cacheDir, "share").listFiles()!!.single()
        assertEquals("2023-05-01 Hello-1.jpeg", copy.name)
        assertFalse(PhotoLocation.hasLocation(copy))
        // The media store's own file keeps its location: only the copy is changed.
        assertTrue(PhotoLocation.hasLocation(attachments.media.fileFor(stored.ref)))
    }

    @Test
    fun anEntryWithoutPhotosSharesPlainText() = runBlocking {
        val attachments = AttachmentRepository(context, database, MutableClock())
        database.journalDao().upsert(journal)
        database.entryDao().upsert(entry("Just words"))
        val chooser = repository(attachments).intentFor(id, ShareOptions(removeLocation = false))
        val send = chooser!!.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)!!
        assertEquals("text/plain", send.type)
        assertTrue(send.getStringExtra(Intent.EXTRA_TEXT)!!.contains("Central Market"))
    }
}
