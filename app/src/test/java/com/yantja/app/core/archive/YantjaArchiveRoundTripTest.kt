package com.yantja.app.core.archive

import android.content.Context
import androidx.sqlite.db.SimpleSQLiteQuery
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.yantja.app.core.database.AttachmentEntity
import com.yantja.app.core.database.EntryEntity
import com.yantja.app.core.database.EntryTagCrossRef
import com.yantja.app.core.database.JournalEntity
import com.yantja.app.core.database.TagEntity
import com.yantja.app.core.database.YantjaDatabase
import com.yantja.app.core.markdown.MarkdownText
import com.yantja.app.core.media.MediaFiles
import com.yantja.app.feature.importer.ImportStatus
import com.yantja.app.feature.importer.ImportWarning
import com.yantja.app.feature.importer.yantja.YantjaArchiveImporter
import com.yantja.app.feature.importer.yantja.YantjaArchiveReader
import com.yantja.app.testing.MutableClock
import com.yantja.app.testing.inMemoryDatabase
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The M7 acceptance test (docs/EXPORT_AND_BACKUP.md, "Implementation notes"): generate a database, export a Yantja
 * archive, import it into an empty database, and require every table to match.
 */
@RunWith(AndroidJUnit4::class)
class YantjaArchiveRoundTripTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val clock = MutableClock()
    private lateinit var dir: File
    private lateinit var source: YantjaDatabase
    private lateinit var target: YantjaDatabase
    private lateinit var sourceMedia: MediaFiles
    private lateinit var targetMedia: MediaFiles

    @Before
    fun setUp() {
        dir = File(context.cacheDir, "archive-test-${System.nanoTime()}").apply { mkdirs() }
        source = inMemoryDatabase()
        target = inMemoryDatabase()
        sourceMedia = MediaFiles(File(dir, "source"))
        targetMedia = MediaFiles(File(dir, "target"))
    }

    @After
    fun tearDown() {
        source.close()
        target.close()
        dir.deleteRecursively()
    }

    private fun writer(db: YantjaDatabase = source, media: MediaFiles = sourceMedia) =
        YantjaArchiveWriter(db, media, clock, "test")

    private fun importer(db: YantjaDatabase = target, media: MediaFiles = targetMedia) =
        YantjaArchiveImporter(db, media, clock) { Long.MAX_VALUE }

    private fun export(scope: ExportScope = ExportScope.Everything): ByteArray = runBlocking {
        ByteArrayOutputStream().also { writer().write(it, scope) }.toByteArray()
    }

    private fun restore(bytes: ByteArray, db: YantjaDatabase = target, media: MediaFiles = targetMedia) =
        runBlocking { importer(db, media).import({ ByteArrayInputStream(bytes) }, "backup.yantja.zip") }

    /** A database with every column and every awkward case filled in. */
    private fun generate(entries: Int = 450, seed: Int = 7) = runBlocking {
        val random = Random(seed)
        val journals = listOf(
            JournalEntity("A".repeat(32), "Daily", 0xFF6B4F2A.toInt(), 0, 1_000, 2_000),
            JournalEntity("B".repeat(32), "Travel — ✈️ \"quotes\"", 0xFF2A5DB0.toInt(), 1, 1_100, 2_100),
            // A trashed journal, and the entries trashed with it.
            JournalEntity("C".repeat(32), "Old", 0xFF5F6368.toInt(), 2, 1_200, 9_000, deletedAt = 9_000),
            // An empty journal still belongs in a backup.
            JournalEntity("D".repeat(32), "Empty", 0xFF4F7A28.toInt(), 3, 1_300, 1_300),
        )
        journals.forEach { source.journalDao().upsert(it) }
        val tags = listOf(
            TagEntity("T1".padEnd(32, '0'), "food"),
            TagEntity("T2".padEnd(32, '0'), "Weekend"),
            TagEntity("T3".padEnd(32, '0'), "unused"),
            TagEntity("T4".padEnd(32, '0'), "日本"),
        )
        tags.forEach { source.tagDao().insert(it) }

        val photos = (0 until 5).map { i ->
            sourceMedia.store(ByteArrayInputStream("photo-$i".toByteArray() + random.nextBytes(64)), "jpeg")
        }
        val pdf = sourceMedia.store(ByteArrayInputStream("%PDF-1.4".toByteArray()), "pdf")

        repeat(entries) { i ->
            val id = "%032X".format(i + 1)
            val journal = journals[i % 3]
            val trashed = journal.deletedAt != null || i % 17 == 0
            val body = when (i % 6) {
                0 -> "# Title $i\n\nSome *text* with a [link](yantja://entry/${"%032X".format(i)}).\n\n" +
                    "![caption](yantja://attachment/P${id.drop(1)})"
                1 -> "Plain line $i\n\n- [ ] task\n- [x] done\n\n```\ncode \\ block\n```"
                2 -> "" // a draft
                3 -> "Unicode: café 🍎 \u0000-free, tabs\tand\r\nCRLF $i"
                4 -> "A very long entry. ".repeat(500)
                else -> "> quote $i\n\n| a | b |\n|---|---|\n| 1 | 2 |"
            }
            val entry = EntryEntity(
                id = id,
                journalId = journal.id,
                body = body,
                preview = MarkdownText.preview(body),
                searchText = MarkdownText.plainText(body),
                entryAt = 1_600_000_000_000 + i * 3_600_000L * 7,
                timeZone = listOf("Australia/Adelaide", "UTC", "Pacific/Kiritimati", "America/St_Johns")[i % 4],
                isAllDay = i % 9 == 0,
                localDate = "2020-%02d-%02d".format(i % 12 + 1, i % 28 + 1),
                isFavorite = i % 3 == 0,
                isPinned = i % 11 == 0,
                isDraft = body.isBlank(),
                latitude = if (i % 4 == 0) -34.9285 + i / 1000.0 else null,
                longitude = if (i % 4 == 0) 138.6007 else null,
                placeName = if (i % 4 == 0) "Central Market" else null,
                locality = if (i % 8 == 0) "Adelaide" else null,
                adminArea = if (i % 8 == 0) "SA" else null,
                country = if (i % 8 == 0) "Australia" else null,
                weatherJson = if (i % 5 == 0) WEATHER else null,
                source = if (i % 2 == 0) "dayone" else null,
                extrasJson = if (i % 7 == 0) """{"creationDevice":"iPhone","music":{"track":"x"}}""" else null,
                createdAt = 1_600_000_000_000 + i,
                modifiedAt = 1_600_000_100_000 + i,
                deletedAt = if (trashed) journal.deletedAt ?: (1_700_000_000_000 + i) else null,
            )
            source.entryDao().upsert(entry)
            source.tagDao().insertEntryTags(
                tags.take(i % 4).map { EntryTagCrossRef(id, it.id) },
            )
            if (i % 6 == 0) {
                val photo = photos[i % photos.size]
                source.attachmentDao().insert(
                    AttachmentEntity(
                        id = "P${id.drop(1)}", entryId = id, kind = "photo", sha256 = photo.ref.sha256,
                        extension = photo.ref.extension, mimeType = "image/jpeg", sizeBytes = photo.sizeBytes,
                        width = 4032, height = 3024, durationMs = null, sortOrder = 0, capturedAt = 1_599_999_000_000,
                        latitude = -34.9, longitude = 138.6, sourceId = "SRC$i", sourceMd5 = "md5$i",
                        extrasJson = """{"camera":"x"}""", createdAt = 5,
                    ),
                )
            }
            if (i % 10 == 0) {
                // A missing attachment: no file, so no sha256.
                source.attachmentDao().insert(
                    AttachmentEntity(
                        id = "M${id.drop(1)}", entryId = id, kind = "video", sha256 = null, extension = "mov",
                        mimeType = "video/quicktime", sizeBytes = 0, width = null, height = null, durationMs = 12_000,
                        sortOrder = 1, capturedAt = null, latitude = null, longitude = null, sourceId = "V$i",
                        sourceMd5 = "vmd5$i", extrasJson = null, createdAt = 6,
                    ),
                )
            }
            if (i % 25 == 0) {
                source.attachmentDao().insert(
                    AttachmentEntity(
                        id = "F${id.drop(1)}", entryId = id, kind = "pdf", sha256 = pdf.ref.sha256,
                        extension = "pdf", mimeType = "application/pdf", sizeBytes = pdf.sizeBytes, width = null,
                        height = null, durationMs = null, sortOrder = 2, capturedAt = null, latitude = null,
                        longitude = null, sourceId = null, sourceMd5 = null, extrasJson = null, createdAt = 7,
                    ),
                )
            }
        }
    }

    /** Every table as sorted rows of text, so two databases compare with one equals. */
    private fun dump(db: YantjaDatabase): Map<String, List<String>> {
        val tables = mapOf(
            "journal" to "SELECT * FROM journal ORDER BY id",
            "entry" to "SELECT * FROM entry ORDER BY id",
            "tag" to "SELECT * FROM tag ORDER BY id",
            "entry_tag" to "SELECT * FROM entry_tag ORDER BY entryId, tagId",
            "attachment" to "SELECT * FROM attachment ORDER BY id",
        )
        return tables.mapValues { (_, sql) ->
            db.openHelper.readableDatabase.query(SimpleSQLiteQuery(sql)).use { cursor ->
                buildList {
                    while (cursor.moveToNext()) {
                        add(
                            (0 until cursor.columnCount).joinToString("|") { c ->
                                "${cursor.getColumnName(c)}=${if (cursor.isNull(c)) "NULL" else cursor.getString(c)}"
                            },
                        )
                    }
                }
            }
        }
    }

    private fun ftsMatches(db: YantjaDatabase, word: String): Int {
        val query = SimpleSQLiteQuery("SELECT COUNT(*) FROM entry_fts WHERE entry_fts MATCH ?", arrayOf(word))
        return db.openHelper.readableDatabase.query(query).use { cursor ->
            cursor.moveToFirst()
            cursor.getInt(0)
        }
    }

    @Test
    fun exportThenImportIntoEmptyDatabaseRestoresEveryTable() {
        generate()
        val report = restore(export())

        assertEquals(ImportStatus.Completed, report.status)
        val expected = dump(source)
        val actual = dump(target)
        for (table in expected.keys) assertEquals("table $table", expected[table], actual[table])
        // The search index is rebuilt by Room's triggers as rows go in.
        assertEquals(ftsMatches(source, "café"), ftsMatches(target, "café"))
        assertTrue(ftsMatches(target, "café") > 0)
    }

    @Test
    fun mediaFilesComeAcrossByteForByte() {
        generate(entries = 60)
        restore(export())
        val files = runBlocking { source.exportDao().allMedia() }
        assertTrue(files.isNotEmpty())
        for (file in files) {
            val ref = com.yantja.app.core.model.MediaRef(file.sha256, file.extension)
            assertTrue(sourceMedia.fileFor(ref).readBytes().contentEquals(targetMedia.fileFor(ref).readBytes()))
        }
    }

    @Test
    fun importingTwiceChangesNothing() {
        generate(entries = 120)
        val bytes = export()
        restore(bytes)
        val once = dump(target)
        val second = restore(bytes)
        assertEquals(once, dump(target))
        assertEquals(0, second.counts.entriesCreated)
        assertEquals(0, second.counts.entriesUpdated)
        assertEquals(0, second.counts.mediaImported)
    }

    @Test
    fun editsMadeAfterTheBackupSurviveARestore() = runBlocking {
        generate(entries = 30)
        val bytes = export()
        restore(bytes)
        val id = "%032X".format(2)
        val edited = target.entryDao().get(id)!!.copy(body = "Edited later", modifiedAt = Long.MAX_VALUE / 2)
        target.entryDao().upsert(edited)

        restore(bytes)
        assertEquals("Edited later", target.entryDao().get(id)!!.body)
    }

    @Test
    fun aNewerArchiveUpdatesOlderRows() = runBlocking {
        generate(entries = 30)
        restore(export())
        val id = "%032X".format(2)
        val newer = source.entryDao().get(id)!!
            .copy(body = "Changed in the newer backup", modifiedAt = 1_800_000_000_000)
        source.entryDao().upsert(newer)

        val report = restore(export())
        assertEquals(1, report.counts.entriesUpdated)
        assertEquals("Changed in the newer backup", target.entryDao().get(id)!!.body)
    }

    @Test
    fun entriesTrashedHereStayInTheTrash() = runBlocking {
        generate(entries = 30)
        val bytes = export()
        restore(bytes)
        val id = "%032X".format(2)
        target.entryDao().trash(id, 1)
        val report = restore(bytes)
        assertTrue(report.counts.entriesSkippedTrashed >= 1)
        assertEquals(1L, target.entryDao().get(id)!!.deletedAt)
    }

    @Test
    fun missingAttachmentsAreReportedAndKeptMissing() {
        generate(entries = 30)
        val report = restore(export())
        val missing = report.warnings.filter { it.kind == ImportWarning.Kind.MissingMedia }
        // Entries 0, 10 and 20 each have a video row with no file.
        assertEquals(3, missing.size)
        assertEquals(3, report.counts.mediaMissing)
    }

    @Test
    fun aScopedExportHoldsOnlyItsEntriesAndNoHiddenOnes() = runBlocking {
        generate(entries = 60)
        val daily = "A".repeat(32)
        val bytes = export(ExportScope(journalIds = setOf(daily)))
        val manifest = YantjaArchiveReader({ ByteArrayInputStream(bytes) }).manifest()
        assertFalse(manifest.complete)
        restore(bytes)
        val restored = dump(target).getValue("entry")
        assertTrue(restored.isNotEmpty())
        assertTrue(restored.all { "journalId=$daily" in it && "deletedAt=NULL" in it && "isDraft=0" in it })
    }

    @Test
    fun metadataOnlyArchiveHandsMediaToTheCallerAndRestoresFromOutside() = runBlocking {
        generate(entries = 30)
        val handed = mutableListOf<com.yantja.app.core.model.MediaRef>()
        val out = ByteArrayOutputStream()
        writer().write(out, ExportScope.Everything, includeMedia = false, onMedia = { handed += it })
        val bytes = out.toByteArray()
        assertTrue(zipNames(bytes).none { it.startsWith("media/") })
        assertTrue(handed.isNotEmpty())

        val report = importer().import(
            { ByteArrayInputStream(bytes) },
            "backup",
            externalMedia = { sha, ext ->
                sourceMedia.fileFor(com.yantja.app.core.model.MediaRef(sha, ext)).takeIf { it.isFile }?.inputStream()
            },
        )
        assertEquals(ImportStatus.Completed, report.status)
        assertEquals(dump(source), dump(target))
    }

    @Test
    fun aNewerFormatIsRefusedWithoutWritingAnything() = runBlocking {
        val bytes = zip(
            "manifest.json" to """{"format":"yantja-archive","formatVersion":99}""",
            "journals.json" to """[{"id":"AAAA","name":"x","color":0,"sortOrder":0,"createdAt":0,"modifiedAt":0}]""",
        )
        val report = restore(bytes)
        assertEquals(ImportStatus.Failed, report.status)
        assertEquals(YantjaArchiveImporter.NEWER_FORMAT, report.warnings.single().detail)
        assertNull(target.journalDao().get("AAAA"))
    }

    @Test
    fun aDayOneExportIsNotMistakenForAnArchive() {
        val dayOne = zip("Journal.json" to """{"metadata":{},"entries":[]}""")
        assertFalse(YantjaArchiveReader.isYantjaArchive { ByteArrayInputStream(dayOne) })
        assertTrue(YantjaArchiveReader.isYantjaArchive { ByteArrayInputStream(export()) })
    }

    @Test
    fun aBadLineIsReportedAndTheRestImported() = runBlocking {
        val good = """{"id":"E1","journalId":"J1","body":"ok","entryAt":0,"timeZone":"UTC",""" +
            """"localDate":"1970-01-01","createdAt":0,"modifiedAt":0}"""
        val bytes = zip(
            "manifest.json" to """{"format":"yantja-archive","formatVersion":1}""",
            "journals.json" to """[{"id":"J1","name":"J","color":0,"sortOrder":0,"createdAt":0,"modifiedAt":0}]""",
            "tags.json" to "[]",
            "entries/J1.jsonl" to "{not json\n$good\n" + good.replace("E1", "E2").replace("\"J1\"", "\"../x\"") + "\n",
        )
        val report = restore(bytes)
        assertEquals(ImportStatus.Completed, report.status)
        assertEquals(1, report.counts.entriesCreated)
        assertEquals(2, report.warnings.count { it.kind == ImportWarning.Kind.MalformedEntry })
        assertEquals("ok", target.entryDao().get("E1")!!.body)
    }

    @Test
    fun aMediaFileWhoseContentDoesNotMatchItsNameIsNotUsed() = runBlocking {
        val sha = "a".repeat(64)
        val bytes = zip(
            "manifest.json" to """{"format":"yantja-archive","formatVersion":1}""",
            "journals.json" to """[{"id":"J1","name":"J","color":0,"sortOrder":0,"createdAt":0,"modifiedAt":0}]""",
            "entries/J1.jsonl" to """{"id":"E1","journalId":"J1","body":"x","entryAt":0,"timeZone":"UTC",""" +
                """"localDate":"1970-01-01","createdAt":0,"modifiedAt":0,"attachments":[{"id":"A1","kind":"photo",""" +
                """"sha256":"$sha","extension":"jpeg","mimeType":"image/jpeg","createdAt":0}]}""" + "\n",
            "media/$sha.jpeg" to "not what the name says",
        )
        val report = restore(bytes)
        assertEquals(0, report.counts.mediaImported)
        assertNull(target.attachmentDao().get("A1")!!.sha256)
    }

    private fun zip(vararg files: Pair<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            for ((name, text) in files) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(text.toByteArray())
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private companion object {
        const val WEATHER = """{"conditionsDescription":"Sunny","temperatureCelsius":18.5}"""
    }

    private fun zipNames(bytes: ByteArray): List<String> = ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
        generateSequence { zip.nextEntry }.map { it.name }.toList()
    }
}
