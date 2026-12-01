package com.yantja.app.feature.importer

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.yantja.app.R
import com.yantja.app.core.archive.YantjaArchiveReader
import com.yantja.app.core.backup.BackupRepository
import com.yantja.app.core.data.AttachmentRepository
import com.yantja.app.core.database.ImportSessionEntity
import com.yantja.app.core.database.YantjaDatabase
import com.yantja.app.core.model.Ids
import com.yantja.app.feature.importer.dayone.DayOneImporter
import com.yantja.app.feature.importer.dayone.freeSpaceIn
import com.yantja.app.feature.importer.yantja.ExternalMedia
import com.yantja.app.feature.importer.yantja.YantjaArchiveImporter
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import java.io.InputStream
import java.time.Clock
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/** Running imports: the preview, the background work, and the stored reports. */
@Singleton
class ImportRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val database: YantjaDatabase,
    private val attachments: AttachmentRepository,
    private val clock: Clock,
    private val backups: BackupRepository,
) {
    private val sessionDao = database.importSessionDao()
    private val workManager: WorkManager get() = WorkManager.getInstance(context)

    fun newImporter() = DayOneImporter(database, attachments.media, clock, freeSpaceIn(context.filesDir))

    fun newArchiveImporter() = YantjaArchiveImporter(
        database,
        attachments.media,
        clock,
        context.getString(R.string.import_restored_journal),
        freeSpaceIn(context.filesDir),
    )

    /** A Yantja archive starts with its manifest; anything else is treated as a Day One export. */
    fun formatOf(uri: Uri): ImportFormat =
        if (YantjaArchiveReader.isYantjaArchive(open(uri))) ImportFormat.Yantja else ImportFormat.DayOne

    fun open(uri: Uri): () -> InputStream = {
        context.contentResolver.openInputStream(uri) ?: throw IOException("Cannot open $uri")
    }

    fun displayName(uri: Uri): String = queryColumn(uri, OpenableColumns.DISPLAY_NAME)
        ?: uri.lastPathSegment?.substringAfterLast('/')
        ?: "Day One export"

    fun size(uri: Uri): Long? = queryColumn(uri, OpenableColumns.SIZE)?.toLongOrNull()?.takeIf { it > 0 }

    suspend fun preview(uri: Uri): ImportPreview = withContext(Dispatchers.IO) {
        when (formatOf(uri)) {
            ImportFormat.Yantja -> newArchiveImporter().preview(open(uri), displayName(uri))
            ImportFormat.DayOne -> newImporter().preview(open(uri), displayName(uri))
        }
    }

    /**
     * Starts the import in the background. The URI permission is made persistent so that the work can reopen the
     * file after the app is killed and the work restarted.
     */
    fun start(uri: Uri, plan: Map<String, JournalTarget>, mediaFolder: Uri? = null): String {
        runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        val sessionId = Ids.newId()
        val request = OneTimeWorkRequestBuilder<DayOneImportWorker>()
            .setInputData(
                Data.Builder()
                    .putString(DayOneImportWorker.KEY_URI, uri.toString())
                    .putString(DayOneImportWorker.KEY_SESSION, sessionId)
                    .putString(DayOneImportWorker.KEY_PLAN, encodePlan(plan))
                    .putString(DayOneImportWorker.KEY_MEDIA_FOLDER, mediaFolder?.toString())
                    .build(),
            )
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .addTag(WORK_TAG)
            .build()
        workManager.enqueueUniqueWork(WORK_NAME, ExistingWorkPolicy.KEEP, request)
        return sessionId
    }

    fun cancel() {
        workManager.cancelUniqueWork(WORK_NAME)
    }

    /** The running import's progress, or null when none is running. */
    fun observeProgress(): Flow<ImportProgress?> = workManager.getWorkInfosForUniqueWorkFlow(WORK_NAME).map { infos ->
        infos.firstOrNull { it.state == WorkInfo.State.RUNNING || it.state == WorkInfo.State.ENQUEUED }
            ?.let { DayOneImportWorker.progressOf(it.progress) ?: ImportProgress(ImportProgress.Phase.Reading, null) }
    }

    fun observeLatestReport(): Flow<ImportReport?> = sessionDao.observeLatest().map { it?.toReport() }

    suspend fun report(id: String): ImportReport? = sessionDao.get(id)?.toReport()

    /** Lets go of the file once nothing needs to reopen it. */
    fun release(uri: Uri) {
        runCatching {
            context.contentResolver.releasePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
        }
    }

    /** For a backup's metadata archive: the backup folder, whose `media/` holds its photos, if one is set up. */
    suspend fun backupFolder(): Uri? = backups.settings.first().folder?.let(Uri::parse)

    fun folderName(tree: Uri): String =
        backups.folderName(tree.toString()) ?: tree.lastPathSegment?.substringAfterLast(':').orEmpty()

    /** Keeps the right to read a folder the user picked, so that the import can read it after a restart. */
    fun holdFolder(tree: Uri) {
        val resolver = context.contentResolver
        runCatching { resolver.takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
    }

    /** Lets go of [tree] after an import, unless it is the backup folder, which backups still need. */
    suspend fun releaseFolder(tree: Uri) {
        if (!backups.isBackupFolder(tree)) release(tree)
    }

    /** The media files in [tree]'s `media/` folder. */
    fun mediaIn(tree: Uri): ExternalMedia {
        val read = backups.mediaIn(tree)
        return ExternalMedia { sha256, extension -> read("$sha256.$extension") }
    }

    /** Sessions a dead process left `running`. Called at startup; a restarted import marks itself running again. */
    suspend fun markInterrupted() = sessionDao.markRunningInterrupted()

    private fun queryColumn(uri: Uri, column: String): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(column), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getString(0) else null
        }
    }.getOrNull()

    companion object {
        const val WORK_NAME = "dayone-import"
        const val WORK_TAG = "import"

        private val planSerializer = MapSerializer(String.serializer(), JournalTarget.serializer())

        fun encodePlan(plan: Map<String, JournalTarget>): String = Json.encodeToString(planSerializer, plan)

        fun decodePlan(text: String?): Map<String, JournalTarget> =
            text?.let { runCatching { Json.decodeFromString(planSerializer, it) }.getOrNull() }.orEmpty()
    }
}

internal fun ImportSessionEntity.toReport() = ImportReport(
    id = id,
    fileName = fileName,
    status = ImportStatus.of(status),
    startedAt = Instant.ofEpochMilli(startedAt),
    finishedAt = finishedAt?.let(Instant::ofEpochMilli),
    counts = ImportCounts(
        entriesCreated = entriesCreated,
        entriesUpdated = entriesUpdated,
        entriesSkipped = entriesSkipped,
        entriesSkippedTrashed = entriesSkippedTrashed,
        mediaImported = mediaImported,
        mediaMissing = mediaMissing,
    ),
    warnings = DayOneImporter.decodeWarnings(warningsJson),
)
