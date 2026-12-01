package com.yantja.app.core.backup

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import com.yantja.app.R
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import java.io.IOException

/**
 * Runs a backup, scheduled or asked for. Media copying is incremental, so if the system stops a long first run the
 * next one carries on where it left off.
 */
@HiltWorker
class BackupWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val backups: BackupRepository,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        // Not allowed from the background on newer Android versions; the run goes ahead without it.
        runCatching { setForeground(getForegroundInfo()) }
        return try {
            backups.run(manual = inputData.getBoolean(KEY_MANUAL, false))
            BackupNotifications.cancelOverdue(applicationContext)
            Result.success()
        } catch (e: IOException) {
            Result.failure()
        }
    }

    override suspend fun getForegroundInfo(): ForegroundInfo {
        val notification = BackupNotifications.progress(applicationContext)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(BackupNotifications.PROGRESS_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(BackupNotifications.PROGRESS_ID, notification)
        }
    }

    companion object {
        const val KEY_MANUAL = "manual"
    }
}

/** The backup's notifications: a quiet one while it runs, and a warning when backups have stopped working. */
object BackupNotifications {
    const val PROGRESS_ID = 3003
    private const val OVERDUE_ID = 3004
    private const val PROGRESS_CHANNEL = "backup"
    private const val ALERT_CHANNEL = "backup-alerts"

    fun progress(context: Context): android.app.Notification {
        channel(context, PROGRESS_CHANNEL, R.string.backup_channel_name, NotificationManager.IMPORTANCE_LOW)
        return NotificationCompat.Builder(context, PROGRESS_CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle(context.getString(R.string.backup_notification_title))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(0, 0, true)
            .build()
    }

    fun showOverdue(context: Context) {
        channel(context, ALERT_CHANNEL, R.string.backup_alert_channel_name, NotificationManager.IMPORTANCE_DEFAULT)
        val open = context.packageManager.getLaunchIntentForPackage(context.packageName)?.let {
            PendingIntent.getActivity(context, 0, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }
        val notification = NotificationCompat.Builder(context, ALERT_CHANNEL)
            .setSmallIcon(android.R.drawable.stat_notify_error)
            .setContentTitle(context.getString(R.string.backup_overdue_title))
            .setContentText(context.getString(R.string.backup_overdue_text))
            .setStyle(NotificationCompat.BigTextStyle().bigText(context.getString(R.string.backup_overdue_text)))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .build()
        // Without the notification permission this does nothing; the Backups screen still shows the failure.
        runCatching { manager(context).notify(OVERDUE_ID, notification) }
    }

    fun cancelOverdue(context: Context) = manager(context).cancel(OVERDUE_ID)

    private fun channel(context: Context, id: String, name: Int, importance: Int) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager(context).createNotificationChannel(NotificationChannel(id, context.getString(name), importance))
        }
    }

    private fun manager(context: Context) =
        context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
}
