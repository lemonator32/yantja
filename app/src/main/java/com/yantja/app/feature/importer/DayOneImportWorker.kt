package com.yantja.app.feature.importer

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
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject

/**
 * Runs an import (a Day One export or a Yantja archive) as foreground work, so it survives the app going to the
 * background. If the process dies, WorkManager runs it again; the importer is idempotent, so the re-run finishes it.
 */
@HiltWorker
class DayOneImportWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val imports: ImportRepository,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val uri = inputData.getString(KEY_URI)?.let(Uri::parse) ?: return Result.failure()
        val sessionId = inputData.getString(KEY_SESSION) ?: return Result.failure()
        val plan = ImportRepository.decodePlan(inputData.getString(KEY_PLAN))
        val mediaFolder = inputData.getString(KEY_MEDIA_FOLDER)?.let(Uri::parse)
        runCatching { setForeground(foregroundInfo(null)) }

        var lastUpdate = 0L
        val onProgress: (ImportProgress) -> Unit = { progress ->
            // Media progress comes once per file; a few updates a second is plenty for a progress bar.
            val now = System.currentTimeMillis()
            if (now - lastUpdate >= UPDATE_INTERVAL_MILLIS) {
                lastUpdate = now
                setProgressAsync(progressData(progress))
                notificationManager().notify(NOTIFICATION_ID, notification(progress.fraction))
            }
        }
        // The same worker runs both kinds of import; the file says which it is.
        val report = when (imports.formatOf(uri)) {
            ImportFormat.Yantja -> imports.newArchiveImporter().import(
                open = imports.open(uri),
                fileName = imports.displayName(uri),
                sessionId = sessionId,
                totalBytes = imports.size(uri),
                externalMedia = mediaFolder?.let(imports::mediaIn),
                onProgress = onProgress,
            )
            ImportFormat.DayOne -> imports.newImporter().import(
                open = imports.open(uri),
                fileName = imports.displayName(uri),
                plan = plan,
                sessionId = sessionId,
                totalBytes = imports.size(uri),
                onProgress = onProgress,
            )
        }
        imports.release(uri)
        mediaFolder?.let { imports.releaseFolder(it) }
        return if (report.status == ImportStatus.Completed) Result.success() else Result.failure()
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
                    applicationContext.getString(R.string.import_channel_name),
                    NotificationManager.IMPORTANCE_LOW,
                ),
            )
        }
        return NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(applicationContext.getString(R.string.import_notification_title))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(PROGRESS_MAX, ((fraction ?: 0f) * PROGRESS_MAX).toInt(), fraction == null)
            .build()
    }

    companion object {
        const val KEY_URI = "uri"
        const val KEY_SESSION = "session"
        const val KEY_PLAN = "plan"
        const val KEY_MEDIA_FOLDER = "media_folder"
        private const val KEY_PHASE = "phase"
        private const val KEY_FRACTION = "fraction"
        private const val KEY_CREATED = "created"
        private const val KEY_UPDATED = "updated"
        private const val KEY_MEDIA = "media"
        private const val CHANNEL_ID = "import"
        private const val NOTIFICATION_ID = 3001
        private const val PROGRESS_MAX = 1000
        private const val UPDATE_INTERVAL_MILLIS = 300L

        fun progressData(progress: ImportProgress): Data = Data.Builder()
            .putString(KEY_PHASE, progress.phase.name)
            .putFloat(KEY_FRACTION, progress.fraction ?: -1f)
            .putInt(KEY_CREATED, progress.counts.entriesCreated)
            .putInt(KEY_UPDATED, progress.counts.entriesUpdated)
            .putInt(KEY_MEDIA, progress.counts.mediaImported)
            .build()

        fun progressOf(data: Data): ImportProgress? {
            val phase = data.getString(KEY_PHASE)
                ?.let { name -> ImportProgress.Phase.entries.firstOrNull { it.name == name } }
                ?: return null
            return ImportProgress(
                phase = phase,
                fraction = data.getFloat(KEY_FRACTION, -1f).takeIf { it >= 0f },
                counts = ImportCounts(
                    entriesCreated = data.getInt(KEY_CREATED, 0),
                    entriesUpdated = data.getInt(KEY_UPDATED, 0),
                    mediaImported = data.getInt(KEY_MEDIA, 0),
                ),
            )
        }
    }
}
