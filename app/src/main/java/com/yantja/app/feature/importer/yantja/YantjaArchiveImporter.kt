package com.yantja.app.feature.importer.yantja

import androidx.room.withTransaction
import com.yantja.app.core.archive.ArchiveAttachment
import com.yantja.app.core.archive.ArchiveEntry
import com.yantja.app.core.archive.ArchiveJournal
import com.yantja.app.core.archive.ArchiveTag
import com.yantja.app.core.archive.YantjaArchiveFormat
import com.yantja.app.core.archive.YantjaArchiveReader
import com.yantja.app.core.archive.toEntity
import com.yantja.app.core.database.EntryTagCrossRef
import com.yantja.app.core.database.ImportSessionEntity
import com.yantja.app.core.database.JournalEntity
import com.yantja.app.core.database.TagEntity
import com.yantja.app.core.database.YantjaDatabase
import com.yantja.app.core.markdown.MarkdownText
import com.yantja.app.core.media.MediaFiles
import com.yantja.app.core.model.AttachmentKind
import com.yantja.app.core.model.Ids
import com.yantja.app.core.model.JournalColors
import com.yantja.app.core.model.MediaRef
import com.yantja.app.feature.importer.ImportCounts
import com.yantja.app.feature.importer.ImportFormat
import com.yantja.app.feature.importer.ImportPreview
import com.yantja.app.feature.importer.ImportProgress
import com.yantja.app.feature.importer.ImportReport
import com.yantja.app.feature.importer.ImportStatus
import com.yantja.app.feature.importer.ImportWarning
import com.yantja.app.feature.importer.JournalPreview
import com.yantja.app.feature.importer.MediaCounts
import com.yantja.app.feature.importer.dayone.DayOneImporter
import java.io.IOException
import java.io.InputStream
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Media that lives outside the archive: the shared `media/` folder beside a backup's metadata archives. */
fun interface ExternalMedia {
    /** The stored file `<sha256>.<extension>`, or null when there is none. */
    fun open(sha256: String, extension: String): InputStream?
}

/**
 * Restores a Yantja archive (docs/EXPORT_AND_BACKUP.md, "Yantja archive"). It follows the Day One importer's rules
 * (docs/DAY_ONE_IMPORT.md, "Idempotency"): rows keep their IDs; a row the archive has a newer version of is updated,
 * anything else is left alone, so edits made since the backup survive; entries in the trash here stay there. So a
 * restore can be run again, resumed after an interruption, or used to fill in missing media.
 *
 * Unlike a Day One import, nothing is remapped: journals, tags and entries come back with their own IDs, trashed
 * rows and drafts included, which is what makes export, wipe and import give back the same database.
 *
 * Blocking: call from a background thread.
 */
class YantjaArchiveImporter(
    private val database: YantjaDatabase,
    private val media: MediaFiles,
    private val clock: Clock,
    /** The name of the journal made for entries whose journal the archive does not list. */
    private val fallbackJournalName: String = "Restored",
    /** Free space in the media store, for the check before each file. */
    private val freeSpace: () -> Long,
) {
    private val entryDao = database.entryDao()
    private val journalDao = database.journalDao()
    private val tagDao = database.tagDao()
    private val attachmentDao = database.attachmentDao()
    private val sessionDao = database.importSessionDao()

    /**
     * What the archive holds, without writing anything. Throws [YantjaArchiveReader.NotAnArchiveException] or
     * [YantjaArchiveReader.NewerFormatException] when it cannot be imported.
     */
    fun preview(open: () -> InputStream, fileName: String): ImportPreview {
        val names = LinkedHashMap<String, String>()
        val entries = HashMap<String, Int>()
        val mediaCounts = HashMap<String, MediaCounts>()
        val warnings = mutableListOf<ImportWarning>()
        val reader = YantjaArchiveReader(open)
        val manifest = reader.metadata().use { items ->
            for (item in items) {
                when (item) {
                    is YantjaArchiveReader.Item.Journals -> item.journals.forEach { names[it.id] = it.name }
                    is YantjaArchiveReader.Item.Tags -> Unit
                    is YantjaArchiveReader.Item.Entry -> {
                        val journalId = item.entry.journalId
                        entries[journalId] = (entries[journalId] ?: 0) + 1
                        val counted = count(item.entry.attachments)
                        mediaCounts[journalId] = (mediaCounts[journalId] ?: MediaCounts()) + counted
                    }
                    is YantjaArchiveReader.Item.BadLine ->
                        warnings += ImportWarning(ImportWarning.Kind.MalformedEntry, detail = item.file)
                }
            }
            items.manifest
        }
        val journalIds = (names.keys + entries.keys).distinct()
        return ImportPreview(
            fileName = fileName,
            journals = journalIds.map { id ->
                JournalPreview(id, entries[id] ?: 0, mediaCounts[id] ?: MediaCounts(), names[id] ?: id)
            },
            warnings = warnings,
            format = ImportFormat.Yantja,
            createdAt = manifest.createdAt.takeIf { it > 0 }?.let(Instant::ofEpochMilli),
            mediaIncluded = manifest.mediaIncluded,
        )
    }

    /**
     * Runs the restore. [externalMedia] supplies files the archive does not hold itself (a backup's metadata
     * archive). [totalBytes] is the archive's size, when known, for progress.
     */
    suspend fun import(
        open: () -> InputStream,
        fileName: String?,
        sessionId: String = Ids.newId(),
        totalBytes: Long? = null,
        externalMedia: ExternalMedia? = null,
        onProgress: (ImportProgress) -> Unit = {},
    ): ImportReport {
        val run = Run(sessionId, fileName, clock.instant())
        sessionDao.upsert(run.toEntity(ImportStatus.Running))
        val reader = YantjaArchiveReader(open)
        try {
            fun fraction(pass: Int, bytes: Long): Float? =
                totalBytes?.takeIf { it > 0 }?.let { ((pass * it + bytes.coerceAtMost(it)).toFloat() / (2 * it)) }

            onProgress(ImportProgress(ImportProgress.Phase.Entries, fraction(0, 0)))
            var bytes = 0L
            val mediaIncluded = reader.metadata(onBytesRead = { bytes = it }).use { items ->
                for (item in items) {
                    currentCoroutineContext().ensureActive()
                    run.handle(item)
                    if (item is YantjaArchiveReader.Item.Entry && run.processed % PROGRESS_EVERY == 0) {
                        onProgress(ImportProgress(ImportProgress.Phase.Entries, fraction(0, bytes), run.counts))
                        if (run.processed % SAVE_EVERY == 0) sessionDao.upsert(run.toEntity(ImportStatus.Running))
                    }
                }
                items.manifest.mediaIncluded
            }
            sessionDao.upsert(run.toEntity(ImportStatus.Running))

            bytes = 0
            onProgress(ImportProgress(ImportProgress.Phase.Media, fraction(1, 0), run.counts))
            if (mediaIncluded && run.hasPending) {
                reader.media(onBytesRead = { bytes = it }).use { files ->
                    for (file in files) {
                        currentCoroutineContext().ensureActive()
                        if (run.store(file.sha256, file.extension, file.size, file.stream)) {
                            onProgress(ImportProgress(ImportProgress.Phase.Media, fraction(1, bytes), run.counts))
                        }
                    }
                }
            }
            if (externalMedia != null) {
                for ((sha256, extension) in run.pendingFiles()) {
                    currentCoroutineContext().ensureActive()
                    val stream = try {
                        externalMedia.open(sha256, extension)
                    } catch (e: IOException) {
                        null
                    } ?: continue
                    stream.use { run.store(sha256, extension, null, it) }
                    onProgress(ImportProgress(ImportProgress.Phase.Media, null, run.counts))
                }
            }

            run.reportMissing()
            return run.finish(ImportStatus.Completed)
        } catch (e: CancellationException) {
            withContext(NonCancellable) { run.finish(ImportStatus.Cancelled) }
            throw e
        } catch (e: DayOneImporter.OutOfSpaceException) {
            run.warnings += ImportWarning(ImportWarning.Kind.Fatal, detail = OUT_OF_SPACE)
            return run.finish(ImportStatus.Failed)
        } catch (e: YantjaArchiveReader.NewerFormatException) {
            run.warnings += ImportWarning(ImportWarning.Kind.Fatal, detail = NEWER_FORMAT)
            return run.finish(ImportStatus.Failed)
        } catch (e: IOException) {
            run.warnings += ImportWarning(ImportWarning.Kind.Fatal, detail = e.message ?: e.javaClass.simpleName)
            return run.finish(ImportStatus.Failed)
        }
    }

    /** An attachment row waiting for its file. */
    private data class Waiting(val attachmentId: String, val extension: String)

    /** The state of one restore as it goes. */
    private inner class Run(val id: String, val fileName: String?, val startedAt: Instant) {
        var counts = ImportCounts()
        val warnings = mutableListOf<ImportWarning>()
        var processed = 0

        /** Archive tag ID → the ID of the same tag here. */
        private val tagIds = HashMap<String, String>()

        /** Journals known to exist here, so each is looked up once. */
        private val journals = HashSet<String>()

        /** Content hash → attachment rows waiting for that file. */
        private val pending = LinkedHashMap<String, MutableList<Waiting>>()

        /** Every entry the archive holds that is now in the database, for the missing-media report. */
        private val touchedEntries = LinkedHashSet<String>()

        val hasPending: Boolean get() = pending.isNotEmpty()

        fun pendingFiles(): List<Pair<String, String>> = pending.map { (sha, rows) -> sha to rows.first().extension }

        suspend fun handle(item: YantjaArchiveReader.Item) {
            when (item) {
                is YantjaArchiveReader.Item.Journals -> item.journals.forEach { restoreJournal(it) }
                is YantjaArchiveReader.Item.Tags -> database.withTransaction { item.tags.forEach { resolveTag(it) } }
                is YantjaArchiveReader.Item.Entry -> {
                    processed++
                    try {
                        restoreEntry(item.entry)
                    } catch (e: IllegalArgumentException) {
                        warnMalformed(item.entry, e)
                    } catch (e: java.time.DateTimeException) {
                        warnMalformed(item.entry, e)
                    }
                }
                is YantjaArchiveReader.Item.BadLine -> warnings += ImportWarning(
                    ImportWarning.Kind.MalformedEntry,
                    detail = listOfNotNull(item.file, item.error.message).joinToString(": "),
                )
            }
        }

        private fun warnMalformed(entry: ArchiveEntry, e: Exception) {
            warnings += ImportWarning(
                ImportWarning.Kind.MalformedEntry,
                entryDate = entry.localDate,
                detail = listOfNotNull(entry.id, e.message).joinToString(": "),
            )
        }

        /** Inserts the journal, or updates it when the archive's copy is newer. */
        private suspend fun restoreJournal(journal: ArchiveJournal) {
            // Its entries would fail the same check, and are reported one by one.
            if (!isId(journal.id)) return
            database.withTransaction {
                val existing = journalDao.get(journal.id)
                if (existing == null || journal.modifiedAt > existing.modifiedAt) journalDao.upsert(journal.toEntity())
            }
            journals += journal.id
        }

        /** An entry whose journal the archive did not list still needs one to belong to. */
        private suspend fun ensureJournal(journalId: String) {
            if (journalId in journals) return
            if (journalDao.get(journalId) == null) {
                val now = clock.millis()
                val sortOrder = journalDao.maxSortOrder() + 1
                journalDao.upsert(
                    JournalEntity(
                        id = journalId,
                        name = fallbackJournalName,
                        color = JournalColors.palette[sortOrder.mod(JournalColors.palette.size)],
                        sortOrder = sortOrder,
                        createdAt = now,
                        modifiedAt = now,
                    ),
                )
            }
            journals += journalId
        }

        /** The ID here of the archive's tag: the same ID if it exists, else a tag with the same name, else new. */
        private suspend fun resolveTag(tag: ArchiveTag): String? {
            tagIds[tag.id]?.let { return it }
            val name = tag.name.trim()
            if (name.isEmpty() || tag.id.isEmpty()) return null
            val id = tagDao.get(tag.id)?.id
                ?: tagDao.findByName(name)?.id
                ?: tag.id.also { tagDao.insert(TagEntity(it, name)) }
            tagIds[tag.id] = id
            return id
        }

        private suspend fun restoreEntry(entry: ArchiveEntry) {
            require(isId(entry.id)) { "Bad entry ID" }
            require(isId(entry.journalId)) { "Bad journal ID" }
            val localDate = runCatching { LocalDate.parse(entry.localDate).toString() }.getOrNull()
                ?: Instant.ofEpochMilli(entry.entryAt).atZone(zoneOrUtc(entry.timeZone)).toLocalDate().toString()

            database.withTransaction {
                val existing = entryDao.get(entry.id)
                if (existing?.deletedAt != null) {
                    counts = counts.copy(entriesSkippedTrashed = counts.entriesSkippedTrashed + 1)
                    return@withTransaction
                }
                touchedEntries += entry.id
                if (existing != null && entry.modifiedAt <= existing.modifiedAt) {
                    counts = counts.copy(entriesSkipped = counts.entriesSkipped + 1)
                    // The entry is current, but files it lost (a previous run stopped short) can still come back.
                    repairMedia(entry)
                    return@withTransaction
                }

                ensureJournal(entry.journalId)
                entryDao.upsert(
                    entry.copy(localDate = localDate).toEntity(
                        preview = MarkdownText.preview(entry.body),
                        searchText = MarkdownText.plainText(entry.body),
                    ),
                )
                val tagIds = entry.tags.mapNotNull { resolveTag(it) }.distinct()
                tagDao.clearEntryTags(entry.id)
                tagDao.insertEntryTags(tagIds.map { EntryTagCrossRef(entry.id, it) })
                restoreAttachments(entry)

                counts = if (existing == null) {
                    counts.copy(entriesCreated = counts.entriesCreated + 1)
                } else {
                    counts.copy(entriesUpdated = counts.entriesUpdated + 1)
                }
            }
        }

        /** Writes the entry's attachment rows as the archive has them, and drops rows the archive no longer lists. */
        private suspend fun restoreAttachments(entry: ArchiveEntry) {
            val kept = mutableSetOf<String>()
            val taken = attachmentDao.getAll(entry.attachments.map { it.id }).associateBy { it.id }
            for (attachment in entry.attachments) {
                if (!isId(attachment.id)) continue
                val other = taken[attachment.id]
                if (other != null && other.entryId != entry.id) {
                    warnings += ImportWarning(
                        ImportWarning.Kind.ConflictingAttachment,
                        entry.id,
                        entry.localDate,
                        attachment.id,
                    )
                    continue
                }
                val ref = attachment.ref()
                val present = ref != null && media.fileFor(ref).isFile
                attachmentDao.upsert(attachment.toEntity(entry.id).copy(sha256 = ref?.sha256?.takeIf { present }))
                if (ref != null && !present) wait(ref, attachment.id)
                kept += attachment.id
            }
            val stale = attachmentDao.getForEntry(entry.id).map { it.id }.filter { it !in kept }
            if (stale.isNotEmpty()) attachmentDao.delete(entry.id, stale)
        }

        /** Queues the archive's files for rows of this entry that are here but have lost theirs. */
        private suspend fun repairMedia(entry: ArchiveEntry) {
            val rows = attachmentDao.getForEntry(entry.id).associateBy { it.id }
            for (attachment in entry.attachments) {
                val ref = attachment.ref() ?: continue
                val row = rows[attachment.id] ?: continue
                if (row.sha256 != null) continue
                if (media.fileFor(ref).isFile) {
                    attachmentDao.restoreMedia(row.id, ref.sha256, ref.extension)
                } else {
                    wait(ref, attachment.id)
                }
            }
        }

        private fun wait(ref: MediaRef, attachmentId: String) {
            pending.getOrPut(ref.sha256) { mutableListOf() } += Waiting(attachmentId, ref.extension)
        }

        /** Stores one file if some row is waiting for it. Returns whether it was stored. */
        suspend fun store(sha256: String, extension: String, size: Long?, stream: InputStream): Boolean {
            val waiting = pending[sha256] ?: return false
            if (freeSpace() < (size ?: 0) + DayOneImporter.SPACE_MARGIN) throw DayOneImporter.OutOfSpaceException()
            val stored = try {
                media.store(stream, extension)
            } catch (e: IOException) {
                if (freeSpace() < DayOneImporter.SPACE_MARGIN) throw DayOneImporter.OutOfSpaceException()
                throw e
            }
            // The name promised this content. A file that does not match it is left for garbage collection.
            if (stored.ref.sha256 != sha256) return false
            pending.remove(sha256)
            database.withTransaction {
                for (row in waiting) attachmentDao.restoreMedia(row.attachmentId, sha256, stored.ref.extension)
            }
            counts = counts.copy(mediaImported = counts.mediaImported + waiting.size)
            return true
        }

        suspend fun reportMissing() {
            var missing = 0
            for (chunk in touchedEntries.chunked(QUERY_CHUNK)) {
                for (row in attachmentDao.missingIn(chunk)) {
                    missing++
                    warnings += ImportWarning(ImportWarning.Kind.MissingMedia, row.entryId, detail = row.kind)
                }
            }
            counts = counts.copy(mediaMissing = missing)
        }

        suspend fun finish(status: ImportStatus): ImportReport {
            val finishedAt = clock.instant()
            sessionDao.upsert(toEntity(status, finishedAt))
            return ImportReport(id, fileName, status, startedAt, finishedAt, counts, warnings.toList())
        }

        fun toEntity(status: ImportStatus, finishedAt: Instant? = null) = ImportSessionEntity(
            id = id,
            source = SOURCE,
            fileName = fileName,
            startedAt = startedAt.toEpochMilli(),
            finishedAt = finishedAt?.toEpochMilli(),
            status = status.value,
            entriesCreated = counts.entriesCreated,
            entriesUpdated = counts.entriesUpdated,
            entriesSkipped = counts.entriesSkipped,
            entriesSkippedTrashed = counts.entriesSkippedTrashed,
            mediaImported = counts.mediaImported,
            mediaMissing = counts.mediaMissing,
            warningsJson = DayOneImporter.encodeWarnings(warnings),
        )
    }

    companion object {
        const val SOURCE = "yantja"

        /** Fatal warning details the report screen explains. */
        const val OUT_OF_SPACE = "out-of-space"
        const val NEWER_FORMAT = "newer-format"

        /** For entries whose journal the archive did not list; the user can rename it. */
        private const val PROGRESS_EVERY = 25
        private const val SAVE_EVERY = 500
        private const val QUERY_CHUNK = 500

        /** IDs are used as keys and in file names elsewhere: letters and digits only. */
        private fun isId(id: String) = id.isNotEmpty() && id.length <= 64 && id.all { it.isLetterOrDigit() }

        private fun ArchiveAttachment.ref(): MediaRef? {
            val sha = sha256?.takeIf { YantjaArchiveFormat.isSha256(it) } ?: return null
            return MediaRef(sha, MediaFiles.normalizeExtension(extension))
        }

        private fun count(attachments: List<ArchiveAttachment>) = MediaCounts(
            photos = attachments.count { it.kind == AttachmentKind.Photo.value },
            videos = attachments.count { it.kind == AttachmentKind.Video.value },
            audios = attachments.count { it.kind == AttachmentKind.Audio.value },
            pdfs = attachments.count { it.kind == AttachmentKind.Pdf.value },
        )

        private fun zoneOrUtc(id: String): ZoneId = runCatching { ZoneId.of(id) }.getOrDefault(ZoneId.of("UTC"))
    }
}
