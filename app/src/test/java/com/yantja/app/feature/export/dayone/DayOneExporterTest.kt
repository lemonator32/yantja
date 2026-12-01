package com.yantja.app.feature.export.dayone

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
import com.yantja.app.feature.importer.ImportStatus
import com.yantja.app.feature.importer.dayone.DayOneImporter
import com.yantja.app.testing.MutableClock
import com.yantja.app.testing.inMemoryDatabase
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipInputStream
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DayOneExporterTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val clock = MutableClock()
    private lateinit var dir: File
    private lateinit var source: YantjaDatabase
    private lateinit var media: MediaFiles

    private val journal = JournalEntity("J".repeat(32), "Travel", 0, 0, 0, 0)
    private val a = "A".repeat(32)
    private val b = "B".repeat(32)
    private val photoBytes = "jpeg bytes".toByteArray()

    @Before
    fun setUp() {
        dir = File(context.cacheDir, "dayone-export-${System.nanoTime()}").apply { mkdirs() }
        source = inMemoryDatabase()
        media = MediaFiles(File(dir, "source"))
    }

    @After
    fun tearDown() {
        source.close()
        dir.deleteRecursively()
    }

    private fun entry(id: String, body: String, extras: String? = null, deletedAt: Long? = null) = EntryEntity(
        id = id, journalId = journal.id, body = body, preview = MarkdownText.preview(body),
        searchText = MarkdownText.plainText(body), entryAt = 1_682_928_930_000, timeZone = "Australia/Adelaide",
        isAllDay = false, localDate = "2023-05-01", isFavorite = true, isPinned = true, isDraft = body.isBlank(),
        latitude = -34.9285, longitude = 138.6007, placeName = "Central Market", locality = "Adelaide",
        adminArea = "SA", country = "Australia", weatherJson = """{"conditionsDescription":"Sunny"}""",
        source = "dayone", extrasJson = extras, createdAt = 1_682_928_930_000, modifiedAt = 1_683_000_000_000,
        deletedAt = deletedAt,
    )

    private fun populate() = runBlocking {
        source.journalDao().upsert(journal)
        val photo = media.store(ByteArrayInputStream(photoBytes), "jpeg")
        source.entryDao().upsert(
            entry(
                a,
                "# Market\n\n![caption](yantja://attachment/P1)\n\nSee [later](yantja://entry/$b).",
                extras = """{"creationDevice":"iPhone","richText":"{}","location":{"region":{"radius":75}}}""",
            ),
        )
        source.entryDao().upsert(entry(b, "Evening walk"))
        source.entryDao().upsert(entry("C".repeat(32), "Trashed", deletedAt = 5))
        source.attachmentDao().insert(
            AttachmentEntity(
                "P1", a, "photo", photo.ref.sha256, "jpeg", "image/jpeg", photoBytes.size.toLong(), 4032, 3024,
                null, 0, null, null, null, "0F3C2A9E5B7D4E1A9C8B7A6D5E4F3A2B", null, """{"cameraMake":"Apple"}""",
                0,
            ),
        )
        source.tagDao().insert(TagEntity("T1", "food"))
        source.tagDao().insertEntryTags(listOf(EntryTagCrossRef(a, "T1")))
    }

    private fun export(): ByteArray = runBlocking {
        ByteArrayOutputStream().also { DayOneExporter(source, media).write(it, ExportScope()) }.toByteArray()
    }

    private fun files(bytes: ByteArray): Map<String, ByteArray> =
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            generateSequence { zip.nextEntry }.associate { it.name to zip.readBytes() }
        }

    @Test
    fun writesDayOneLayout() {
        populate()
        val files = files(export())
        val md5 = MessageDigest.getInstance("MD5").digest(photoBytes).joinToString("") { "%02x".format(it) }
        assertTrue("photos/$md5.jpeg" in files)

        val root = Json.parseToJsonElement(files.getValue("Travel.json").toString(Charsets.UTF_8)).jsonObject
        val entries = root.getValue("entries").jsonArray.map { it.jsonObject }
        assertEquals(listOf(a, b).toSet(), entries.map { it.getValue("uuid").jsonPrimitive.content }.toSet())
        val first = entries.first { it.getValue("uuid").jsonPrimitive.content == a }
        assertEquals("2023-05-01T08:15:30Z", first.getValue("creationDate").jsonPrimitive.content)
        val text = first.getValue("text").jsonPrimitive.content
        assertTrue("![caption](dayone-moment://0F3C2A9E5B7D4E1A9C8B7A6D5E4F3A2B)" in text)
        assertTrue("[later](dayone://view?entryId=$b)" in text)
        assertEquals("iPhone", first.getValue("creationDevice").jsonPrimitive.content)
        assertFalse("richText" in first)
        val location = first.getValue("location").jsonObject
        assertEquals("Central Market", location.getValue("placeName").jsonPrimitive.content)
        assertNotNull(location["region"])
        val photo = (first.getValue("photos") as JsonArray).single().jsonObject
        assertEquals(md5, photo.getValue("md5").jsonPrimitive.content)
        assertEquals("Apple", photo.getValue("cameraMake").jsonPrimitive.content)
        assertEquals(listOf("food"), first.getValue("tags").jsonArray.map { it.jsonPrimitive.content })
        assertTrue(first["weather"] is JsonObject)
    }

    @Test
    fun importsBackThroughTheDayOneImporter() {
        populate()
        val bytes = export()
        val target = inMemoryDatabase()
        val targetMedia = MediaFiles(File(dir, "target"))
        try {
            val report = runBlocking {
                DayOneImporter(target, targetMedia, clock) { Long.MAX_VALUE }
                    .import({ ByteArrayInputStream(bytes) }, "export-dayone.zip")
            }
            assertEquals(ImportStatus.Completed, report.status)
            assertEquals(2, report.counts.entriesCreated)
            assertEquals(1, report.counts.mediaImported)
            assertTrue(report.warnings.isEmpty())

            runBlocking {
                val original = source.entryDao().get(a)!!
                val restored = target.entryDao().get(a)!!
                // The attachment comes back under its Day One identifier.
                assertEquals(original.body.replace("/P1)", "/0F3C2A9E5B7D4E1A9C8B7A6D5E4F3A2B)"), restored.body)
                assertEquals(original.entryAt, restored.entryAt)
                assertEquals(original.modifiedAt, restored.modifiedAt)
                assertEquals(original.timeZone, restored.timeZone)
                assertEquals(original.isFavorite, restored.isFavorite)
                assertEquals(original.isPinned, restored.isPinned)
                assertEquals(original.placeName, restored.placeName)
                assertEquals(original.latitude, restored.latitude)
                assertEquals(original.weatherJson, restored.weatherJson)
                val attachment = target.attachmentDao().getForEntry(a).single()
                assertEquals("0F3C2A9E5B7D4E1A9C8B7A6D5E4F3A2B", attachment.id)
                assertNotNull(attachment.sha256)
                assertEquals(source.attachmentDao().getForEntry(a).single().sha256, attachment.sha256)
            }
        } finally {
            target.close()
        }
    }
}
