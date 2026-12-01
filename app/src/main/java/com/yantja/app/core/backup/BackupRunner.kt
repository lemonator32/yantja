package com.yantja.app.core.backup

import com.yantja.app.core.archive.ExportScope
import com.yantja.app.core.archive.YantjaArchiveFormat
import com.yantja.app.core.archive.YantjaArchiveReader
import com.yantja.app.core.archive.YantjaArchiveWriter
import com.yantja.app.core.database.YantjaDatabase
import com.yantja.app.core.media.MediaFiles
import java.io.File
import java.io.IOException
import java.time.Clock
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** What one backup run did. */
data class BackupOutcome(
    val archiveName: String,
    val entries: Int,
    val mediaCopied: Int,
    val mediaMissing: Int,
    val archivesDeleted: Int,
    val mediaDeleted: Int,
)

/**
 * One backup run (docs/EXPORT_AND_BACKUP.md, "Automatic backups"):
 *
 * 1. Copies each media file the journal needs into the folder's `media/`, unless a file of the same name and size is
 *    already there. A run that is stopped part-way leaves the files it copied, so the next run carries on from there.
 * 2. Writes a metadata-only archive of everything, drafts and trash included, as `backup-<date>-<time>.yantja.zip`.
 *    It is built in [tempDir] first, so a run that fails while writing it leaves no half-written archive behind.
 * 3. Keeps the newest [keep] archives and deletes the rest, then deletes media that no kept archive refers to. If a
 *    kept archive cannot be read, no media is deleted.
 *
 * Blocking: call from a background thread.
 */
class BackupRunner(
    private val database: YantjaDatabase,
    private val media: MediaFiles,
    private val clock: Clock,
    private val appVersion: String,
    private val tempDir: File,
) {
    suspend fun run(folder: BackupFolder, keep: Int): BackupOutcome {
        require(keep >= 1)
        val present = folder.list(BackupFolder.MEDIA).associate { it.name to it.size }
        var copied = 0
        val name = archiveName()
        tempDir.mkdirs()
        val temp = File.createTempFile("backup", ".zip", tempDir)
        try {
            val result = YantjaArchiveWriter(database, media, clock, appVersion).write(
                out = temp.outputStream(),
                scope = ExportScope.Everything,
                includeMedia = false,
                onMedia = { ref ->
                    currentCoroutineContext().ensureActive()
                    val fileName = "${ref.sha256}.${ref.extension}"
                    val local = media.fileFor(ref)
                    // A size the folder does not report is taken on trust; a different one is a broken copy.
                    val there = fileName in present && present[fileName].let { it == null || it == local.length() }
                    if (!there) {
                        folder.write(BackupFolder.MEDIA, fileName, MEDIA_MIME).use { out ->
                            local.inputStream().use { it.copyTo(out) }
                        }
                        copied++
                    }
                },
            )
            try {
                folder.write(null, name, ARCHIVE_MIME).use { out -> temp.inputStream().use { it.copyTo(out) } }
            } catch (e: Exception) {
                runCatching { folder.delete(null, name) }
                throw e
            }
            val pruned = prune(folder, keep)
            return BackupOutcome(
                archiveName = name,
                entries = result.entries,
                mediaCopied = copied,
                mediaMissing = result.problems.size,
                archivesDeleted = pruned.first,
                mediaDeleted = pruned.second,
            )
        } finally {
            temp.delete()
        }
    }

    /** Deletes all but the newest [keep] archives, then the media none of the kept ones refers to. */
    private suspend fun prune(folder: BackupFolder, keep: Int): Pair<Int, Int> {
        val archives = folder.list(null).map { it.name }.filter { isBackupArchive(it) }.sortedDescending()
        var archivesDeleted = 0
        for (old in archives.drop(keep)) if (folder.delete(null, old)) archivesDeleted++

        val referenced = HashSet<String>()
        for (archive in archives.take(keep)) {
            currentCoroutineContext().ensureActive()
            referenced += mediaOf(folder, archive) ?: return archivesDeleted to 0
        }
        var mediaDeleted = 0
        for (file in folder.list(BackupFolder.MEDIA)) {
            if (YantjaArchiveFormat.parseMediaName(file.name) == null || file.name in referenced) continue
            if (folder.delete(BackupFolder.MEDIA, file.name)) mediaDeleted++
        }
        return archivesDeleted to mediaDeleted
    }

    /** The media file names [archive] refers to, or null when it cannot be read in full. */
    private fun mediaOf(folder: BackupFolder, archive: String): Set<String>? {
        val names = HashSet<String>()
        val reader = YantjaArchiveReader({ folder.read(null, archive) ?: throw IOException("$archive is gone") })
        return try {
            reader.metadata().use { items ->
                for (item in items) {
                    when (item) {
                        is YantjaArchiveReader.Item.Entry -> item.entry.attachments.forEach { attachment ->
                            attachment.sha256?.let { names += "$it.${attachment.extension}" }
                        }
                        // A line that could not be read may have referred to anything.
                        is YantjaArchiveReader.Item.BadLine -> return null
                        else -> Unit
                    }
                }
            }
            names
        } catch (e: IOException) {
            null
        }
    }

    private fun archiveName(): String =
        "$PREFIX${nameFormat.format(clock.instant().atZone(ZoneId.systemDefault()))}${YantjaArchiveFormat.EXTENSION}"

    companion object {
        const val PREFIX = "backup-"
        const val ARCHIVE_MIME = "application/zip"
        const val MEDIA_MIME = "application/octet-stream"
        private val nameFormat = DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmmss")

        fun isBackupArchive(name: String) = name.startsWith(PREFIX) && name.endsWith(YantjaArchiveFormat.EXTENSION)
    }
}
