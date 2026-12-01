package com.yantja.app.core.data

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.yantja.app.core.backup.BackupNotifications
import com.yantja.app.core.backup.BackupRepository
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import java.util.concurrent.TimeUnit

/**
 * Daily housekeeping (docs/ARCHITECTURE.md, "Trash"): purges trash older than 30 days, deletes media files nothing
 * refers to any more, and warns when automatic backups have stopped working.
 */
@HiltWorker
class MaintenanceWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val trash: TrashRepository,
    private val attachments: AttachmentRepository,
    private val backups: BackupRepository,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        trash.purgeExpired()
        // After the purge, so that the files it frees go in the same pass.
        attachments.collectGarbage()
        if (backups.isOverdue()) BackupNotifications.showOverdue(applicationContext)
        return Result.success()
    }

    companion object {
        private const val WORK_NAME = "maintenance"

        /** Idempotent: an already scheduled job keeps its timing. */
        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<MaintenanceWorker>(1, TimeUnit.DAYS).build()
            WorkManager.getInstance(context)
                .enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}
