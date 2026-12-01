package com.yantja.app.feature.export

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import com.yantja.app.R
import com.yantja.app.core.archive.ExportProblem
import com.yantja.app.core.archive.ExportProgress
import com.yantja.app.core.archive.ExportResult
import com.yantja.app.core.archive.ExportScope
import com.yantja.app.feature.export.pdf.PdfOptions
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import java.io.IOException
import kotlinx.serialization.json.Json

/**
 * Runs an export as foreground work, so it survives the app going to the background. An export is not resumable:
 * if it fails, the partly written file is deleted and the user starts again.
 */
@HiltWorker
class ExportWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val exports: ExportRepository,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val format = inputData.getString(KEY_FORMAT)
            ?.let { name -> ExportFormat.entries.firstOrNull { it.name == name } }
            ?: return Result.failure()
        val scope = inputData.getString(KEY_SCOPE)
            ?.let { runCatching { Json.decodeFromString(ExportScope.serializer(), it) }.getOrNull() }
            ?: return Result.failure()
        val destination = inputData.getString(KEY_URI)?.let(Uri::parse) ?: return Result.failure()
        val pdf = inputData.getString(KEY_PDF)
            ?.let { runCatching { Json.decodeFromString(PdfOptions.serializer(), it) }.getOrNull() }
            ?: PdfOptions()
        runCatching { setForeground(foregroundInfo(null)) }

        var lastUpdate = 0L
        val result = try {
            exports.run(format, scope, destination, pdf) { progress ->
                val now = System.currentTimeMillis()
                if (now - lastUpdate >= UPDATE_INTERVAL_MILLIS) {
                    lastUpdate = now
                    setProgressAsync(progressData(progress))
                    notificationManager().notify(NOTIFICATION_ID, notification(progress.fraction))
                }
            }
        } catch (e: IOException) {
            return Result.failure()
        }
        return Result.success(resultData(result))
    }

    override suspend fun getForegroundInfo(): ForegroundInfo = foregroundInfo(null)

    private fun foregroundInfo(fraction: Float?): ForegroundInfo {
        val notification = notification(fraction)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(NOTIFICATION_ID, notification)
        }
    }

    private fun notificationManager() =
        applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    private fun notification(fraction: Float?): android.app.Notification {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            notificationManager().createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    applicationContext.getString(R.string.export_channel_name),
                    NotificationManager.IMPORTANCE_LOW,
                ),
            )
        }
        return NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle(applicationContext.getString(R.string.export_notification_title))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(PROGRESS_MAX, ((fraction ?: 0f) * PROGRESS_MAX).toInt(), fraction == null)
            .build()
    }

    companion object {
        const val KEY_FORMAT = "format"
        const val KEY_SCOPE = "scope"
        const val KEY_URI = "uri"
        const val KEY_PDF = "pdf"
        private const val KEY_DONE = "done"
        private const val KEY_TOTAL = "total"
        private const val KEY_JOURNALS = "journals"
        private const val KEY_ENTRIES = "entries"
        private const val KEY_MEDIA = "media"
        private const val KEY_MISSING = "missing"
        private const val CHANNEL_ID = "export"
        private const val NOTIFICATION_ID = 3002
        private const val PROGRESS_MAX = 1000
        private const val UPDATE_INTERVAL_MILLIS = 300L

        fun progressData(progress: ExportProgress): Data =
            Data.Builder().putInt(KEY_DONE, progress.done).putInt(KEY_TOTAL, progress.total).build()

        fun progressOf(data: Data): ExportProgress? =
            data.getInt(KEY_TOTAL, -1).takeIf { it >= 0 }?.let { ExportProgress(data.getInt(KEY_DONE, 0), it) }

        fun resultData(result: ExportResult): Data = Data.Builder()
            .putInt(KEY_JOURNALS, result.journals)
            .putInt(KEY_ENTRIES, result.entries)
            .putInt(KEY_MEDIA, result.mediaFiles)
            .putInt(KEY_MISSING, result.problems.count { it.kind == ExportProblem.Kind.MissingMedia })
            .build()

        fun resultOf(data: Data) = ExportState.Finished(
            ExportResult(
                journals = data.getInt(KEY_JOURNALS, 0),
                entries = data.getInt(KEY_ENTRIES, 0),
                mediaFiles = data.getInt(KEY_MEDIA, 0),
            ),
            missingMedia = data.getInt(KEY_MISSING, 0),
        )
    }
}
