package com.yantja.app.feature.export

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.yantja.app.BuildConfig
import com.yantja.app.R
import com.yantja.app.core.archive.ExportProgress
import com.yantja.app.core.archive.ExportResult
import com.yantja.app.core.archive.ExportScope
import com.yantja.app.core.archive.YantjaArchiveWriter
import com.yantja.app.core.data.AttachmentRepository
import com.yantja.app.core.database.YantjaDatabase
import com.yantja.app.feature.export.dayone.DayOneExporter
import com.yantja.app.feature.export.markdown.MarkdownExporter
import com.yantja.app.feature.export.pdf.PdfExporter
import com.yantja.app.feature.export.pdf.PdfLabels
import com.yantja.app.feature.export.pdf.PdfOptions
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json

/** The export formats (docs/EXPORT_AND_BACKUP.md, "Formats"). */
enum class ExportFormat(val fileSuffix: String, val mimeType: String) {
    /** Lossless; restores through Import. */
    Archive(".yantja.zip", "application/zip"),

    /** A folder of Markdown files with YAML front matter, zipped. */
    Markdown("-markdown.zip", "application/zip"),

    /** Day One's JSON export layout, for moving to Day One. */
    DayOne("-dayone.zip", "application/zip"),

    /** For reading and printing. */
    Pdf(".pdf", "application/pdf"),
}

/** What the export screen shows of the background work. */
sealed interface ExportState {
    data object Idle : ExportState

    data class Running(val progress: ExportProgress?) : ExportState

    data class Finished(val result: ExportResult, val missingMedia: Int) : ExportState

    data object Failed : ExportState
}

/** Runs exports as foreground work and reports their progress. */
@Singleton
class ExportRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val database: YantjaDatabase,
    private val attachments: AttachmentRepository,
    private val clock: Clock,
) {
    private val workManager: WorkManager get() = WorkManager.getInstance(context)

    /** A file name to suggest in the system's save dialog. */
    fun suggestedName(format: ExportFormat): String =
        "yantja-${LocalDate.now(clock.withZone(ZoneId.systemDefault()))}${format.fileSuffix}"

    fun start(format: ExportFormat, scope: ExportScope, destination: Uri, pdf: PdfOptions = PdfOptions()) {
        // The worker may run after the process restarts, so it needs to keep the right to write the file.
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                destination,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        }
        val request = OneTimeWorkRequestBuilder<ExportWorker>()
            .setInputData(
                Data.Builder()
                    .putString(ExportWorker.KEY_FORMAT, format.name)
                    .putString(ExportWorker.KEY_SCOPE, Json.encodeToString(ExportScope.serializer(), scope))
                    .putString(ExportWorker.KEY_URI, destination.toString())
                    .putString(ExportWorker.KEY_PDF, Json.encodeToString(PdfOptions.serializer(), pdf))
                    .build(),
            )
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .build()
        workManager.enqueueUniqueWork(WORK_NAME, ExistingWorkPolicy.REPLACE, request)
    }

    fun cancel() = workManager.cancelUniqueWork(WORK_NAME)

    fun observeState(): Flow<ExportState> = workManager.getWorkInfosForUniqueWorkFlow(WORK_NAME).map { infos ->
        val info = infos.lastOrNull() ?: return@map ExportState.Idle
        when (info.state) {
            WorkInfo.State.ENQUEUED, WorkInfo.State.RUNNING, WorkInfo.State.BLOCKED ->
                ExportState.Running(ExportWorker.progressOf(info.progress))
            WorkInfo.State.SUCCEEDED -> ExportWorker.resultOf(info.outputData)
            WorkInfo.State.FAILED -> ExportState.Failed
            WorkInfo.State.CANCELLED -> ExportState.Idle
        }
    }

    /** Writes the export. On failure the partly written file is deleted, so nothing half-done is left behind. */
    suspend fun run(
        format: ExportFormat,
        scope: ExportScope,
        destination: Uri,
        pdf: PdfOptions,
        onProgress: (ExportProgress) -> Unit,
    ): ExportResult {
        try {
            val out = context.contentResolver.openOutputStream(destination, "wt")
                ?: throw IOException("Cannot write $destination")
            return when (format) {
                ExportFormat.Archive ->
                    YantjaArchiveWriter(database, attachments.media, clock, BuildConfig.VERSION_NAME)
                        .write(out, scope, onProgress = onProgress)
                ExportFormat.Markdown -> MarkdownExporter(database, attachments.media).write(out, scope, onProgress)
                ExportFormat.DayOne -> DayOneExporter(database, attachments.media).write(out, scope, onProgress)
                ExportFormat.Pdf -> PdfExporter(
                    database,
                    attachments.media,
                    PdfLabels(
                        video = context.getString(R.string.export_pdf_video),
                        audio = context.getString(R.string.export_pdf_audio),
                        pdf = context.getString(R.string.export_pdf_document),
                    ),
                    context.resources.configuration.locales[0],
                ).write(out, scope, pdf, onProgress)
            }
        } catch (e: Exception) {
            runCatching { DocumentsContract.deleteDocument(context.contentResolver, destination) }
            throw e
        } finally {
            runCatching {
                context.contentResolver.releasePersistableUriPermission(
                    destination,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            }
        }
    }

    companion object {
        const val WORK_NAME = "export"
    }
}
