package com.yantja.app.feature.importer.dayone

import androidx.room.withTransaction
import com.yantja.app.core.data.PhotoFacts
import com.yantja.app.core.data.toEntity
import com.yantja.app.core.data.toModel
import com.yantja.app.core.database.AttachmentEntity
import com.yantja.app.core.database.EntryTagCrossRef
import com.yantja.app.core.database.ImportSessionEntity
import com.yantja.app.core.database.JournalEntity
import com.yantja.app.core.database.TagEntity
import com.yantja.app.core.database.YantjaDatabase
import com.yantja.app.core.media.MediaFiles
import com.yantja.app.core.model.Attachment
import com.yantja.app.core.model.AttachmentKind
import com.yantja.app.core.model.Ids
import com.yantja.app.core.model.JournalColors
import com.yantja.app.feature.importer.ImportCounts
import com.yantja.app.feature.importer.ImportPreview
import com.yantja.app.feature.importer.ImportProgress
import com.yantja.app.feature.importer.ImportReport
import com.yantja.app.feature.importer.ImportStatus
import com.yantja.app.feature.importer.ImportWarning
import com.yantja.app.feature.importer.JournalPreview
import com.yantja.app.feature.importer.JournalTarget
import com.yantja.app.feature.importer.MediaCounts
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.time.Clock
import java.time.Instant
import java.util.Locale
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Imports a Day One JSON export in two passes over the stream: entries first, then media (docs/DAY_ONE_IMPORT.md,
 * "Importer design"). Safe to run again on the same archive: entries keep their Day One IDs, so a repeat finds
 * them, and media fills only attachments still without a file.
 *
 * Blocking: call from a background thread.
 */
class DayOneImporter(
    private val database: YantjaDatabase,
    private val media: MediaFiles,
    private val clock: Clock,
    /** Free space in the media store, for the check before each file. */
    private val freeSpace: () -> Long,
) {
    private val entryDao = database.entryDao()
    private val journalDao = database.journalDao()
    private val tagDao = database.tagDao()
    private val attachmentDao = database.attachmentDao()
    private val sessionDao = database.importSessionDao()

    /** Pass 1 in counting-only mode: what the archive holds, without writing anything. */
    fun preview(open: () -> InputStream, fileName: String): ImportPreview {
        val counts = LinkedHashMap<String, Pair<Int, MediaCounts>>()
        val warnings = mutableListOf<ImportWarning>()
        DayOneArchive(open).journals().use { items ->
            for (item in items) {
                when (item) {
                    is DayOneArchive.JournalItem.Start -> counts.getOrPut(item.name) { 0 to MediaCounts() }
                    is DayOneArchive.JournalItem.Entry -> {
                        val (entries, mediaCounts) = counts.getValue(item.journal)
                        counts[item.journal] = (entries + 1) to (mediaCounts + DayOneMapper.countMedia(item.json))
                    }
                    is DayOneArchive.JournalItem.NotAnEntry ->
                        warnings += ImportWarning(ImportWarning.Kind.MalformedEntry, detail = item.journal)
                    is DayOneArchive.JournalItem.Failed ->
                        warnings += ImportWarning(ImportWarning.Kind.UnreadableJournal, detail = item.journal)
                }
            }
        }
        return ImportPreview(
            fileName = fileName,
            journals = counts.map { (name, value) -> JournalPreview(name, value.first, value.second) },
            warnings = warnings,
        )
    }

    /**
     * Runs the import. [plan] says where each journal file (by [JournalPreview.sourceName]) goes; one not in the
     * plan goes into the journal with its own name. [totalBytes] is the archive's size, when known, for progress.
     */
    suspend fun import(
        open: () -> InputStream,
        fileName: String?,
        plan: Map<String, JournalTarget> = emptyMap(),
        sessionId: String = Ids.newId(),
        totalBytes: Long? = null,
        onProgress: (ImportProgress) -> Unit = {},
    ): ImportReport {
        val run = Run(sessionId, fileName, clock.instant(), plan)
        sessionDao.upsert(run.toEntity(ImportStatus.Running))
        val archive = DayOneArchive(open)
        try {
            fun fraction(pass: Int, bytes: Long): Float? =
                totalBytes?.takeIf { it > 0 }?.let { ((pass * it + bytes.coerceAtMost(it)).toFloat() / (2 * it)) }

            onProgress(ImportProgress(ImportProgress.Phase.Entries, fraction(0, 0)))
            var bytes = 0L
            archive.journals(onBytesRead = { bytes = it }).use { items ->
                for (item in items) {
                    currentCoroutineContext().ensureActive()
                    run.handle(item)
                    if (item is DayOneArchive.JournalItem.Entry && run.processed % PROGRESS_EVERY == 0) {
                        onProgress(ImportProgress(ImportProgress.Phase.Entries, fraction(0, bytes), run.counts))
                        if (run.processed % SAVE_EVERY == 0) sessionDao.upsert(run.toEntity(ImportStatus.Running))
                    }
                }
            }
            sessionDao.upsert(run.toEntity(ImportStatus.Running))

            bytes = 0
            onProgress(ImportProgress(ImportProgress.Phase.Media, fraction(1, 0), run.counts))
            archive.media(onBytesRead = { bytes = it }).use { files ->
                for (file in files) {
                    currentCoroutineContext().ensureActive()
                    if (run.store(file)) {
                        onProgress(ImportProgress(ImportProgress.Phase.Media, fraction(1, bytes), run.counts))
                    }
                }
            }

            run.reportMissing()
            return run.finish(ImportStatus.Completed)
        } catch (e: CancellationException) {
            withContext(NonCancellable) { run.finish(ImportStatus.Cancelled) }
            throw e
        } catch (e: OutOfSpaceException) {
            run.warnings += ImportWarning(ImportWarning.Kind.Fatal, detail = "out-of-space")
            return run.finish(ImportStatus.Failed)
        } catch (e: IOException) {
            run.warnings += ImportWarning(ImportWarning.Kind.Fatal, detail = e.message ?: e.javaClass.simpleName)
            return run.finish(ImportStatus.Failed)
        }
    }

    class OutOfSpaceException : IOException("Not enough storage space")

    /** The state of one import as it goes. */
    private inner class Run(
        val id: String,
        val fileName: String?,
        val startedAt: Instant,
        val plan: Map<String, JournalTarget>,
    ) {
        var counts = ImportCounts()
        val warnings = mutableListOf<ImportWarning>()
        var processed = 0

        /** Journal file name → target journal ID, or null when the journal is skipped. */
        private val journals = HashMap<String, String?>()

        /** Every entry ID the archive holds that is now in the database, for the missing-media report. */
        private val touchedEntries = LinkedHashSet<String>()

        suspend fun handle(item: DayOneArchive.JournalItem) {
            when (item) {
                is DayOneArchive.JournalItem.Start -> journals.getOrPut(item.name) { resolveJournal(item.name) }
                is DayOneArchive.JournalItem.Entry -> {
                    processed++
                    val journalId = journals[item.journal] ?: return
                    try {
                        importEntry(item.json, journalId)
                    } catch (e: MalformedEntryException) {
                        warnMalformed(item, e)
                    } catch (e: IllegalArgumentException) {
                        warnMalformed(item, e)
                    } catch (e: java.time.DateTimeException) {
                        warnMalformed(item, e)
                    }
                }
                is DayOneArchive.JournalItem.NotAnEntry ->
                    warnings += ImportWarning(ImportWarning.Kind.MalformedEntry, detail = item.journal)
                is DayOneArchive.JournalItem.Failed ->
                    warnings += ImportWarning(
                        ImportWarning.Kind.UnreadableJournal,
                        detail = "${item.journal}: ${item.error.message ?: item.error.javaClass.simpleName}",
                    )
            }
        }

        private fun warnMalformed(item: DayOneArchive.JournalItem.Entry, e: Exception) {
            val id = runCatching { DayOneMapper.entryId(item.json) }.getOrNull()
            warnings += ImportWarning(
                ImportWarning.Kind.MalformedEntry,
                entryId = null,
                entryDate = (item.json["creationDate"] as? JsonPrimitive)?.content,
                detail = listOfNotNull(id, e.message).joinToString(": "),
            )
        }

        private suspend fun resolveJournal(name: String): String? =
            when (val target = plan[name] ?: JournalTarget.Named(name)) {
                JournalTarget.Skip -> null
                is JournalTarget.Existing -> journalDao.get(target.journalId)?.takeIf { it.deletedAt == null }?.id
                    ?: findOrCreateJournal(name)
                is JournalTarget.Named -> findOrCreateJournal(target.name)
            }

        private suspend fun findOrCreateJournal(name: String): String = database.withTransaction {
            val trimmed = name.trim().ifEmpty { "Day One" }
            journalDao.findActiveByName(trimmed)?.id ?: run {
                val now = clock.millis()
                val sortOrder = journalDao.maxSortOrder() + 1
                val journal = JournalEntity(
                    id = Ids.newId(),
                    name = trimmed,
                    color = JournalColors.palette[sortOrder.mod(JournalColors.palette.size)],
                    sortOrder = sortOrder,
                    createdAt = now,
                    modifiedAt = now,
                    deletedAt = null,
                )
                journalDao.upsert(journal)
                journal.id
            }
        }

        private suspend fun importEntry(json: JsonObject, journalId: String) {
            val id = DayOneMapper.entryId(json)
            database.withTransaction {
                val existing = entryDao.get(id)
                if (existing?.deletedAt != null) {
                    counts = counts.copy(entriesSkippedTrashed = counts.entriesSkippedTrashed + 1)
                    return@withTransaction
                }
                val attachmentIds = attachmentIdsFor(id, DayOneMapper.mediaIdentifiers(json))
                val mapped = DayOneMapper.map(
                    json,
                    journalId,
                    clock.instant(),
                ) { attachmentIds.getValue(it.upperKey()) }
                touchedEntries += id
                if (existing != null && !mapped.entry.modifiedAt.isAfter(Instant.ofEpochMilli(existing.modifiedAt))) {
                    counts = counts.copy(entriesSkipped = counts.entriesSkipped + 1)
                    return@withTransaction
                }
                warnings += mapped.warnings

                val tags = mapped.entry.tags.map { tag ->
                    tagDao.findByName(tag.name)?.toModel()
                        ?: tag.copy(id = Ids.newId()).also { tagDao.insert(TagEntity(it.id, it.name)) }
                }
                // Media-only entries would otherwise have a blank body and be hidden as drafts; and media the text
                // never mentions would have nowhere to show. Both are listed after the text.
                val body = withUnreferencedMedia(mapped.entry.body, mapped.attachments)
                val entry = mapped.entry.copy(
                    body = body,
                    tags = tags,
                    // An update keeps the entry's place: Yantja's journal choice wins over the archive's.
                    journalId = existing?.journalId ?: journalId,
                    createdAt = existing?.let { Instant.ofEpochMilli(it.createdAt) } ?: mapped.entry.createdAt,
                )
                entryDao.upsert(entry.toEntity())
                tagDao.clearEntryTags(id)
                tagDao.insertEntryTags(tags.map { EntryTagCrossRef(id, it.id) })
                upsertAttachments(mapped.attachments)
                counts = if (existing == null) {
                    counts.copy(entriesCreated = counts.entriesCreated + 1)
                } else {
                    counts.copy(entriesUpdated = counts.entriesUpdated + 1)
                }
            }
        }

        /**
         * The attachment ID each media identifier gets: the one it already has on this entry from an earlier import,
         * else the identifier itself, unless another entry has taken that ID.
         */
        private suspend fun attachmentIdsFor(entryId: String, identifiers: List<String>): Map<String, String> {
            if (identifiers.isEmpty()) return emptyMap()
            val bySource = attachmentDao.getForEntry(entryId)
                .filter { it.sourceId != null }
                .associateBy { it.sourceId!!.upperKey() }
            val candidates = identifiers.associateWith { normalizedId(it) }
            val taken = attachmentDao.getAll(candidates.values.distinct()).associateBy { it.id }
            return identifiers.associate { identifier ->
                val key = identifier.upperKey()
                val candidate = candidates.getValue(identifier)
                val id = bySource[key]?.id
                    ?: candidate.takeIf { it.isNotEmpty() && (taken[it] == null || taken[it]!!.entryId == entryId) }
                    ?: Ids.newId()
                key to id
            }
        }

        private suspend fun upsertAttachments(attachments: List<Attachment>) {
            if (attachments.isEmpty()) return
            val existing = attachmentDao.getAll(attachments.map { it.id }).associateBy { it.id }
            for (attachment in attachments) {
                val row = existing[attachment.id]
                if (row == null) {
                    attachmentDao.insert(attachment.toEntity())
                } else {
                    attachmentDao.updateImported(
                        id = row.id,
                        kind = attachment.kind.value,
                        mimeType = attachment.mimeType,
                        width = attachment.width ?: row.width,
                        height = attachment.height ?: row.height,
                        durationMs = attachment.durationMs ?: row.durationMs,
                        sortOrder = attachment.sortOrder,
                        capturedAt = attachment.capturedAt?.toEpochMilli() ?: row.capturedAt,
                        latitude = attachment.latitude ?: row.latitude,
                        longitude = attachment.longitude ?: row.longitude,
                        sourceMd5 = attachment.sourceMd5 ?: row.sourceMd5,
                        extrasJson = attachment.extrasJson ?: row.extrasJson,
                    )
                }
            }
        }

        /** Stores one media file if some attachment is waiting for it. Returns whether it was stored. */
        suspend fun store(file: DayOneArchive.MediaFile): Boolean {
            val waiting = attachmentDao.missingWithMd5(file.md5)
            if (waiting.isEmpty()) return false
            val needed = (file.size ?: waiting.maxOf { it.sizeBytes }) + SPACE_MARGIN
            if (freeSpace() < needed) throw OutOfSpaceException()
            val extension = file.extension.ifEmpty { waiting.first().extension }.ifEmpty {
                defaultExtension(
                    file.folder,
                )
            }
            val stored = try {
                media.store(file.stream, extension)
            } catch (e: IOException) {
                if (freeSpace() < SPACE_MARGIN) throw OutOfSpaceException()
                throw e
            }
            val facts = if (waiting.any { it.kind == AttachmentKind.Photo.value && it.width == null }) {
                runCatching { PhotoFacts.read(media.fileFor(stored.ref)) }.getOrNull()
            } else {
                null
            }
            database.withTransaction {
                for (row in waiting) {
                    attachmentDao.fillMedia(row.id, stored.ref.sha256, stored.ref.extension, stored.sizeBytes)
                    if (facts != null && row.kind == AttachmentKind.Photo.value && row.width == null) {
                        attachmentDao.updateImported(
                            id = row.id, kind = row.kind, mimeType = row.mimeType, width = facts.width,
                            height = facts.height, durationMs = row.durationMs, sortOrder = row.sortOrder,
                            capturedAt = row.capturedAt, latitude = row.latitude ?: facts.latitude,
                            longitude = row.longitude ?: facts.longitude, sourceMd5 = row.sourceMd5,
                            extrasJson = row.extrasJson,
                        )
                    }
                }
            }
            counts = counts.copy(mediaImported = counts.mediaImported + waiting.size)
            return true
        }

        suspend fun reportMissing() {
            var missing = 0
            for (chunk in touchedEntries.chunked(QUERY_CHUNK)) {
                for (row in attachmentDao.missingIn(chunk)) {
                    missing++
                    warnings += ImportWarning(ImportWarning.Kind.MissingMedia, row.entryId, detail = row.describe())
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
            source = DayOneMapper.SOURCE,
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
            warningsJson = encodeWarnings(warnings),
        )
    }

    companion object {
        private const val PROGRESS_EVERY = 25
        private const val SAVE_EVERY = 500
        private const val QUERY_CHUNK = 500

        /** Kept free beyond each file, so the database and the rest of the system still have room. */
        const val SPACE_MARGIN = 50L * 1024 * 1024

        /** Stored warnings are capped; the counts still say how much went wrong. */
        const val MAX_STORED_WARNINGS = 2000

        private val json = Json { ignoreUnknownKeys = true }

        fun encodeWarnings(warnings: List<ImportWarning>): String =
            json.encodeToString(ListSerializer(ImportWarning.serializer()), warnings.take(MAX_STORED_WARNINGS))

        fun decodeWarnings(text: String): List<ImportWarning> =
            runCatching { json.decodeFromString(ListSerializer(ImportWarning.serializer()), text) }
                .getOrDefault(emptyList())

        /** A Day One identifier as a Yantja ID: uppercase letters and digits only. */
        internal fun normalizedId(identifier: String) =
            identifier.uppercase(Locale.ROOT).filter { it in '0'..'9' || it in 'A'..'Z' }

        private fun String.upperKey() = uppercase(Locale.ROOT)

        private fun defaultExtension(folder: String) = when (folder) {
            "videos" -> "mov"
            "audios" -> "m4a"
            "pdfs" -> "pdf"
            else -> "jpeg"
        }

        private fun AttachmentEntity.describe() = listOfNotNull(kind, sourceId).joinToString(" ")

        /** Appends a reference, after the text, for each attachment the text does not mention. */
        internal fun withUnreferencedMedia(body: String, attachments: List<Attachment>): String {
            val unreferenced = attachments.filter { "yantja://attachment/${it.id})" !in body }
            if (unreferenced.isEmpty()) return body
            val references = unreferenced.joinToString("\n\n") { "![](yantja://attachment/${it.id})" }
            val trimmed = body.trimEnd()
            return if (trimmed.isEmpty()) references else "$trimmed\n\n$references"
        }
    }
}

/** Free space where the media store lives. */
fun freeSpaceIn(dir: File): () -> Long = { dir.usableSpace }
