package com.yantja.app.feature.importer.dayone

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.yantja.app.core.data.EntryRepository
import com.yantja.app.core.database.YantjaDatabase
import com.yantja.app.core.media.MediaFiles
import com.yantja.app.feature.importer.ImportStatus
import com.yantja.app.feature.importer.ImportWarning
import com.yantja.app.feature.importer.JournalTarget
import com.yantja.app.testing.MutableClock
import com.yantja.app.testing.inMemoryDatabase
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.time.Duration
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DayOneImporterTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var database: YantjaDatabase
    private lateinit var dir: File
    private lateinit var media: MediaFiles
    private val clock = MutableClock()
    private var freeSpace = Long.MAX_VALUE

    private lateinit var importer: DayOneImporter

    @Before
    fun setUp() {
        database = inMemoryDatabase()
        dir = File(context.cacheDir, "import-test-${System.nanoTime()}").apply { mkdirs() }
        media = MediaFiles(dir)
        importer = DayOneImporter(database, media, clock) { freeSpace }
    }

    @After
    fun tearDown() {
        database.close()
        dir.deleteRecursively()
    }

    // Fixture building

    private val photoBytes = "photo-bytes".toByteArray()
    private val videoBytes = "video-bytes".toByteArray()
    private val audioBytes = "audio-bytes".toByteArray()
    private val pdfBytes = "%PDF-1.4 pdf-bytes".toByteArray()

    private fun md5(bytes: ByteArray) = MessageDigest.getInstance("MD5").digest(bytes).joinToString("") {
        "%02x".format(it)
    }

    private fun zip(vararg files: Pair<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            for ((name, bytes) in files) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private fun journal(vararg entries: String) =
        """{"metadata": {"version": "1.0"}, "entries": [${entries.joinToString(
            ",",
        )}]}""".toByteArray()

    private fun entry(
        uuid: String,
        text: String = "Hello",
        modified: String = "2023-05-02T10:00:00Z",
        extra: String = "",
    ) = """{"uuid": "$uuid", "creationDate": "2023-05-01T08:15:30Z", "modifiedDate": "$modified",
           "timeZone": "Australia/Adelaide", "text": ${jsonString(text)}${if (extra.isEmpty()) "" else ", $extra"}}"""

    private fun jsonString(text: String) =
        "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\""

    private val entryA = "A0000000000000000000000000000001"
    private val entryB = "B0000000000000000000000000000002"
    private val entryC = "C0000000000000000000000000000003"

    /** One entry of every media kind, all referenced in the text except the PDF. */
    private fun everyMediaArchive(includeAudio: Boolean = true): ByteArray {
        val text = "Day\\.\n\n![](dayone-moment://PHOTO1)\n\n" +
            "![](dayone-moment:/video/VIDEO1)\n\n![](dayone-moment:/audio/AUDIO1)"
        val media = """
            "photos": [{"identifier": "PHOTO1", "md5": "${md5(photoBytes)}", "type": "jpeg", "orderInEntry": 0}],
            "videos": [{"identifier": "VIDEO1", "md5": "${md5(videoBytes)}", "type": "mov", "orderInEntry": 1}],
            "audios": [{"identifier": "AUDIO1", "md5": "${md5(audioBytes)}", "format": "m4a", "orderInEntry": 2}],
            "pdfAttachments": [{"identifier": "PDF1", "md5": "${md5(pdfBytes)}", "orderInEntry": 3}]
        """
        // Media first: zip order is arbitrary, and a journal's JSON may come after its media.
        return zip(
            *listOfNotNull(
                "photos/${md5(photoBytes)}.jpeg" to photoBytes,
                "videos/${md5(videoBytes)}.mov" to videoBytes,
                if (includeAudio) "audios/${md5(audioBytes)}.m4a" to audioBytes else null,
                "pdfs/${md5(pdfBytes)}.pdf" to pdfBytes,
                "Journal.json" to journal(entry(entryA, text, extra = media)),
            ).toTypedArray(),
        )
    }

    /** A `photos` array with one photo, identifier `P`, whose file is [photoBytes]. */
    private val photoJson get() = """"photos": [{"identifier": "P", "md5": "${md5(photoBytes)}"}]"""

    private fun open(bytes: ByteArray): () -> InputStream = { ByteArrayInputStream(bytes) }

    private suspend fun import(bytes: ByteArray, plan: Map<String, JournalTarget> = emptyMap()) =
        importer.import(open(bytes), "export.zip", plan)

    private suspend fun stored(id: String) = EntryRepository(database, clock).get(id)

    // Tests

    @Test
    fun preview_countsJournalsEntriesAndMedia_withoutWriting() = runBlocking {
        val bytes = zip(
            "Journal.json" to journal(entry(entryA), entry(entryB)),
            "Travel.json" to journal(entry(entryC, extra = """"photos": [{"identifier": "P"}, {"identifier": "Q"}]""")),
        )
        val preview = importer.preview(open(bytes), "export.zip")
        assertEquals(listOf("Journal", "Travel"), preview.journals.map { it.sourceName })
        assertEquals(listOf(2, 1), preview.journals.map { it.entries })
        assertEquals(2, preview.journals[1].media.photos)
        assertEquals(3, preview.entryCount)
        assertNull(database.entryDao().get(entryA))
        assertTrue(database.journalDao().getActive().isEmpty())
    }

    @Test
    fun multiJournalExport_createsJournalsAndEntries() = runBlocking {
        val report = import(
            zip(
                "Journal.json" to journal(entry(entryA, "# One"), entry(entryB, "Two")),
                "Travel.json" to journal(entry(entryC, "Three", extra = """"tags": ["trip", "Trip"]""")),
            ),
        )
        assertEquals(ImportStatus.Completed, report.status)
        assertEquals(3, report.counts.entriesCreated)
        val journals = database.journalDao().getActive().associateBy { it.name }
        assertEquals(setOf("Journal", "Travel"), journals.keys)
        assertEquals(journals.getValue("Travel").id, stored(entryC)!!.journalId)
        assertEquals(listOf("trip"), stored(entryC)!!.tags.map { it.name })
        assertEquals("# One", stored(entryA)!!.body)
        assertEquals("dayone", stored(entryA)!!.source)
    }

    @Test
    fun everyMediaKind_isStored_andReferenced() = runBlocking {
        val report = import(everyMediaArchive())
        assertEquals(4, report.counts.mediaImported)
        assertEquals(0, report.counts.mediaMissing)

        val body = stored(entryA)!!.body
        assertTrue(body.startsWith("Day.\n\n![](yantja://attachment/PHOTO1)"))
        // The PDF is not mentioned in the text, so it is listed after it.
        assertTrue(body.endsWith("![](yantja://attachment/PDF1)"))

        val attachments = database.attachmentDao().getForEntry(entryA).associateBy { it.id }
        assertEquals(setOf("PHOTO1", "VIDEO1", "AUDIO1", "PDF1"), attachments.keys)
        for (row in attachments.values) assertNotNull(row.sha256)
        assertEquals("video", attachments.getValue("VIDEO1").kind)
        assertEquals("pdf", attachments.getValue("PDF1").kind)
        val photoRow = attachments.getValue("PHOTO1")
        val stored = File(dir, "media/${photoRow.sha256!!.take(2)}/${photoRow.sha256}.jpeg")
        assertTrue(photoBytes.contentEquals(stored.readBytes()))
    }

    @Test
    fun missingMediaFile_isReported_andLeftAsMissingAttachment() = runBlocking {
        val report = import(everyMediaArchive(includeAudio = false))
        assertEquals(3, report.counts.mediaImported)
        assertEquals(1, report.counts.mediaMissing)
        val warning = report.warnings.single { it.kind == ImportWarning.Kind.MissingMedia }
        assertEquals(entryA, warning.entryId)
        assertNull(database.attachmentDao().get("AUDIO1")!!.sha256)
    }

    @Test
    fun reimportingWithTheFile_fillsInMissingMedia() = runBlocking {
        import(everyMediaArchive(includeAudio = false))
        val report = import(everyMediaArchive())
        assertEquals(0, report.counts.entriesCreated)
        assertEquals(1, report.counts.mediaImported)
        assertEquals(0, report.counts.mediaMissing)
        assertNotNull(database.attachmentDao().get("AUDIO1")!!.sha256)
    }

    @Test
    fun importingTwice_changesNothing() = runBlocking {
        val bytes = everyMediaArchive()
        import(bytes)
        val before = stored(entryA)
        val attachmentsBefore = database.attachmentDao().getForEntry(entryA).sortedBy { it.id }
        clock.advance(Duration.ofDays(1))

        val report = import(bytes)
        assertEquals(0, report.counts.entriesCreated)
        assertEquals(0, report.counts.entriesUpdated)
        assertEquals(1, report.counts.entriesSkipped)
        assertEquals(0, report.counts.mediaImported)
        assertEquals(before, stored(entryA))
        assertEquals(attachmentsBefore, database.attachmentDao().getForEntry(entryA).sortedBy { it.id })
        assertEquals(1, database.journalDao().getActive().size)
    }

    @Test
    fun editInYantja_survivesReimport() = runBlocking {
        val bytes = zip("Journal.json" to journal(entry(entryA, "Original")))
        import(bytes)
        clock.now = java.time.Instant.parse("2026-01-01T00:00:00Z")
        val repository = EntryRepository(database, clock)
        repository.save(stored(entryA)!!.copy(body = "Edited in Yantja"))

        val report = import(bytes)
        assertEquals(1, report.counts.entriesSkipped)
        assertEquals("Edited in Yantja", stored(entryA)!!.body)
    }

    @Test
    fun newerExport_updatesEntry_keepingItsJournal() = runBlocking {
        import(zip("Journal.json" to journal(entry(entryA, "Old", modified = "2023-05-02T10:00:00Z"))))
        val moved = database.journalDao().getActive().single()
        val other = com.yantja.app.core.data.JournalRepository(database, clock).create("Other", 0)
        // Move the entry without making the local copy newer than the export below.
        database.entryDao().upsert(database.entryDao().get(entryA)!!.copy(journalId = other.id))
        val report = import(zip("Journal.json" to journal(entry(entryA, "New", modified = "2024-01-01T00:00:00Z"))))
        assertEquals(1, report.counts.entriesUpdated)
        assertEquals("New", stored(entryA)!!.body)
        assertEquals(other.id, stored(entryA)!!.journalId)
        assertTrue(moved.id != other.id)
    }

    @Test
    fun trashedEntry_isSkipped_andCounted() = runBlocking {
        val bytes = zip("Journal.json" to journal(entry(entryA)))
        import(bytes)
        EntryRepository(database, clock).trash(entryA)
        val report = import(zip("Journal.json" to journal(entry(entryA, modified = "2030-01-01T00:00:00Z"))))
        assertEquals(1, report.counts.entriesSkippedTrashed)
        assertNotNull(database.entryDao().get(entryA)!!.deletedAt)
    }

    @Test
    fun malformedEntry_betweenGoodOnes_doesNotStopTheImport() = runBlocking {
        val report = import(
            zip(
                "Journal.json" to journal(
                    entry(entryA),
                    """{"uuid": "BAD", "creationDate": "not a date"}""",
                    "42",
                    entry(entryC),
                ),
            ),
        )
        assertEquals(ImportStatus.Completed, report.status)
        assertEquals(2, report.counts.entriesCreated)
        assertEquals(2, report.warnings.count { it.kind == ImportWarning.Kind.MalformedEntry })
        assertNotNull(stored(entryC))
    }

    @Test
    fun truncatedJournalFile_keepsEntriesBeforeTheBreak() = runBlocking {
        val good = journal(entry(entryA), entry(entryB))
        val truncated = good.copyOfRange(0, good.size - 40)
        val report = import(zip("Journal.json" to truncated, "Travel.json" to journal(entry(entryC))))
        assertNotNull(stored(entryA))
        assertNotNull(stored(entryC))
        assertTrue(report.warnings.any { it.kind == ImportWarning.Kind.UnreadableJournal })
    }

    @Test
    fun unknownFields_atEveryLevel_arePreserved() = runBlocking {
        import(
            zip(
                "Journal.json" to journal(
                    entry(
                        entryA,
                        extra = """"futureField": {"a": [1, 2]},
                            "photos": [{"identifier": "P", "futureMediaField": "x"}]""",
                    ),
                ),
            ),
        )
        assertTrue(stored(entryA)!!.extrasJson!!.contains("futureField"))
        assertTrue(database.attachmentDao().get("P")!!.extrasJson!!.contains("futureMediaField"))
    }

    @Test
    fun crossEntryLinks_pointAtImportedEntries() = runBlocking {
        import(
            zip(
                "Journal.json" to journal(
                    entry(entryA, "See [then](dayone://view?entryId=${entryB.lowercase()})"),
                    entry(entryB),
                ),
            ),
        )
        assertEquals("See [then](yantja://entry/$entryB)", stored(entryA)!!.body)
    }

    @Test
    fun mediaOnlyEntry_isNotADraft() = runBlocking {
        import(
            zip(
                "photos/${md5(photoBytes)}.jpeg" to photoBytes,
                "Journal.json" to journal(entry(entryA, "", extra = photoJson)),
            ),
        )
        val stored = database.entryDao().get(entryA)!!
        assertEquals("![](yantja://attachment/P)", stored.body)
        assertEquals(false, stored.isDraft)
    }

    @Test
    fun plan_canSkipOrRedirectJournals() = runBlocking {
        val target = com.yantja.app.core.data.JournalRepository(database, clock).create("Mine", 0)
        import(
            zip("Journal.json" to journal(entry(entryA)), "Travel.json" to journal(entry(entryB))),
            plan = mapOf("Journal" to JournalTarget.Existing(target.id), "Travel" to JournalTarget.Skip),
        )
        assertEquals(target.id, stored(entryA)!!.journalId)
        assertNull(database.entryDao().get(entryB))
        assertEquals(listOf("Mine"), database.journalDao().getActive().map { it.name })
    }

    @Test
    fun existingJournalWithSameName_isReused() = runBlocking {
        val existing = com.yantja.app.core.data.JournalRepository(database, clock).create("journal", 0)
        import(zip("Journal.json" to journal(entry(entryA))))
        assertEquals(existing.id, stored(entryA)!!.journalId)
    }

    @Test
    fun attachmentIdTakenByAnotherEntry_getsAFreshId() = runBlocking {
        import(
            zip(
                "Journal.json" to journal(
                    entry(entryA, "![](dayone-moment://SAME)", extra = """"photos": [{"identifier": "SAME"}]"""),
                    entry(entryB, "![](dayone-moment://SAME)", extra = """"photos": [{"identifier": "SAME"}]"""),
                ),
            ),
        )
        val a = database.attachmentDao().getForEntry(entryA).single()
        val b = database.attachmentDao().getForEntry(entryB).single()
        assertEquals("SAME", a.id)
        assertTrue(b.id != "SAME")
        assertEquals("![](yantja://attachment/${b.id})", stored(entryB)!!.body)
    }

    @Test
    fun interruptedMediaPass_completesOnRerun() = runBlocking {
        val bytes = everyMediaArchive()
        // A stream that dies after the journal pass, part-way through the media pass.
        var opens = 0
        val failing: () -> InputStream = {
            opens++
            if (opens == 1) {
                ByteArrayInputStream(bytes)
            } else {
                object : InputStream() {
                    val inner = ByteArrayInputStream(bytes)
                    var read = 0
                    override fun read(): Int {
                        if (++read > bytes.size / 3) throw IOException("Connection lost")
                        return inner.read()
                    }
                }
            }
        }
        val first = importer.import(failing, "export.zip")
        assertEquals(ImportStatus.Failed, first.status)

        val second = import(bytes)
        assertEquals(ImportStatus.Completed, second.status)
        assertEquals(0, second.counts.mediaMissing)
        assertTrue(database.attachmentDao().getForEntry(entryA).all { it.sha256 != null })
    }

    @Test
    fun outOfSpace_stopsCleanly_withReason() = runBlocking {
        freeSpace = 0
        val report = import(everyMediaArchive())
        assertEquals(ImportStatus.Failed, report.status)
        assertTrue(report.warnings.any { it.kind == ImportWarning.Kind.Fatal && it.detail == "out-of-space" })
        // Entries are in; media can follow on a later run.
        assertNotNull(stored(entryA))
        val session = database.importSessionDao().get(report.id)!!
        assertEquals("failed", session.status)
    }

    @Test
    fun zipEntryNames_neverBecomePaths() = runBlocking {
        val report = import(
            zip(
                "../../evil.json" to journal(entry(entryA)),
                "photos/../../../${md5(photoBytes)}.jpeg" to photoBytes,
                "Journal.json" to journal(entry(entryB, extra = photoJson)),
            ),
        )
        assertEquals(ImportStatus.Completed, report.status)
        assertTrue(File(dir.parentFile, "evil.json").exists().not())
        // The photo is only accepted from a media folder, and lands in the content-addressed store regardless.
        val row = database.attachmentDao().get("P")!!
        if (row.sha256 != null) assertTrue(File(dir, "media/${row.sha256!!.take(2)}/${row.sha256}.jpeg").exists())
    }

    @Test
    fun report_isStoredInImportSession() = runBlocking {
        val report = import(everyMediaArchive(includeAudio = false))
        val session = database.importSessionDao().get(report.id)!!
        assertEquals("completed", session.status)
        assertEquals(1, session.entriesCreated)
        assertEquals(1, session.mediaMissing)
        assertEquals(report.warnings, DayOneImporter.decodeWarnings(session.warningsJson))
    }
}
