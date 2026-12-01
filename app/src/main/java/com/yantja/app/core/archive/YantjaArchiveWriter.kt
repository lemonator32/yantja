package com.yantja.app.core.archive

import com.yantja.app.core.archive.ZipWriting.writeEntry
import com.yantja.app.core.archive.ZipWriting.writeStored
import com.yantja.app.core.archive.ZipWriting.writeText
import com.yantja.app.core.database.YantjaDatabase
import com.yantja.app.core.media.MediaFiles
import com.yantja.app.core.model.MediaRef
import java.io.OutputStream
import java.time.Clock
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonArray

/**
 * Writes a Yantja archive (docs/EXPORT_AND_BACKUP.md, "Yantja archive"): lossless, and readable back by
 * `YantjaArchiveImporter`. Entries are written one line at a time, so memory use does not grow with the journal.
 *
 * Blocking: call from a background thread.
 */
class YantjaArchiveWriter(
    database: YantjaDatabase,
    private val media: MediaFiles,
    private val clock: Clock,
    private val appVersion: String,
) {
    private val source = ExportSource(database)
    private val json = YantjaArchiveFormat.json

    /**
     * Writes the entries in [scope] to [out], which is closed afterwards. With [includeMedia] false the archive holds
     * only metadata, and [onMedia] is told about each file the entries need instead; a backup copies them itself.
     */
    suspend fun write(
        out: OutputStream,
        scope: ExportScope,
        includeMedia: Boolean = true,
        onMedia: suspend (MediaRef) -> Unit = {},
        onProgress: (ExportProgress) -> Unit = {},
    ): ExportResult {
        val journals = source.journals(scope)
        val tags = source.tags(scope)
        val entryTotal = journals.sumOf { it.second }
        val manifest = ArchiveManifest(
            appVersion = appVersion,
            createdAt = clock.millis(),
            mediaIncluded = includeMedia,
            complete = scope.includeHidden && scope.isEverything,
            journals = journals.size,
            entries = entryTotal,
            tags = tags.size,
            entriesByJournal = journals.associate { (journal, count) -> journal.id to count },
        )

        val needed = LinkedHashSet<MediaRef>()
        val problems = mutableListOf<ExportProblem>()
        var written = 0
        ZipOutputStream(out.buffered(BUFFER)).use { zip ->
            zip.writeText(YantjaArchiveFormat.MANIFEST, json.encodeToString(ArchiveManifest.serializer(), manifest))
            zip.writeText(
                YantjaArchiveFormat.JOURNALS,
                json.encodeToString(ListSerializer(ArchiveJournal.serializer()), journals.map { it.first.toArchive() }),
            )
            zip.writeText(
                YantjaArchiveFormat.TAGS,
                json.encodeToString(ListSerializer(ArchiveTag.serializer()), tags.map { it.toArchive() }),
            )
            // Templates arrive in M9; the file is there so that readers never have to special-case its absence.
            zip.writeText(YantjaArchiveFormat.TEMPLATES, JsonArray(emptyList()).toString())

            for ((journal, _) in journals) {
                zip.writeEntry("${YantjaArchiveFormat.ENTRIES_DIR}${journal.id}.jsonl") { stream ->
                    val writer = stream.bufferedWriter(Charsets.UTF_8)
                    source.forEachPage(scope, journal.id) { page ->
                        currentCoroutineContext().ensureActive()
                        for (item in page) {
                            val line = item.entry.toArchive(item.tags, item.attachments)
                            writer.write(json.encodeToString(ArchiveEntry.serializer(), line))
                            writer.write("\n")
                            for (attachment in item.attachments) {
                                val sha = attachment.sha256 ?: continue
                                needed += MediaRef(sha, attachment.extension)
                            }
                        }
                        written += page.size
                        onProgress(ExportProgress(written, entryTotal + needed.size))
                    }
                    writer.flush()
                }
            }

            val total = written + needed.size
            var done = written
            for (ref in needed) {
                currentCoroutineContext().ensureActive()
                val file = media.fileFor(ref)
                if (!file.isFile) {
                    val name = "${ref.sha256}.${ref.extension}"
                    problems += ExportProblem(ExportProblem.Kind.MissingMedia, detail = name)
                } else if (includeMedia) {
                    zip.writeStored(YantjaArchiveFormat.mediaPath(ref.sha256, ref.extension), file)
                } else {
                    onMedia(ref)
                }
                onProgress(ExportProgress(++done, total))
            }
        }
        return ExportResult(journals.size, written, needed.size - problems.size, problems)
    }

    private companion object {
        const val BUFFER = 64 * 1024
    }
}
