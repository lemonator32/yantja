package com.yantja.app.core.backup

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.work.Constraints
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.yantja.app.BuildConfig
import com.yantja.app.core.data.AttachmentRepository
import com.yantja.app.core.database.YantjaDatabase
import com.yantja.app.core.settings.BackupFrequency
import com.yantja.app.core.settings.BackupSettings
import com.yantja.app.core.settings.BackupSettingsStore
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import java.time.Clock
import java.time.Duration
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Automatic backups: the settings, the schedule, and the runs themselves. */
@Singleton
class BackupRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val database: YantjaDatabase,
    private val attachments: AttachmentRepository,
    private val store: BackupSettingsStore,
    private val clock: Clock,
) {
    private val workManager: WorkManager get() = WorkManager.getInstance(context)

    // A scheduled run and a "Back up now" must not write to the folder at the same time.
    private val running = Mutex()

    val settings: Flow<BackupSettings> = store.settings

    /** Whether a backup is running or about to. */
    fun observeRunning(): Flow<Boolean> = combine(
        workManager.getWorkInfosForUniqueWorkFlow(NOW_WORK),
        workManager.getWorkInfosForUniqueWorkFlow(PERIODIC_WORK),
    ) { now, periodic ->
        now.any { it.state == WorkInfo.State.RUNNING || it.state == WorkInfo.State.ENQUEUED } ||
            periodic.any { it.state == WorkInfo.State.RUNNING }
    }

    /** Takes a lasting permission for [uri] (a folder picker result), backs up there, and turns backups on. */
    suspend fun chooseFolder(uri: Uri) {
        context.contentResolver.takePersistableUriPermission(uri, FOLDER_FLAGS)
        val previous = store.current().folder
        store.setFolder(uri.toString(), clock.millis())
        if (previous != null && previous != uri.toString()) {
            runCatching { context.contentResolver.releasePersistableUriPermission(Uri.parse(previous), FOLDER_FLAGS) }
        }
        reschedule()
    }

    suspend fun setEnabled(enabled: Boolean) {
        store.setEnabled(enabled, clock.millis())
        reschedule()
    }

    suspend fun setFrequency(frequency: BackupFrequency) {
        store.setFrequency(frequency)
        reschedule()
    }

    suspend fun setChargingOnly(chargingOnly: Boolean) {
        store.setChargingOnly(chargingOnly)
        reschedule()
    }

    suspend fun setKeep(keep: Int) = store.setKeep(keep)

    /** Brings the periodic work in line with the settings. */
    suspend fun reschedule() {
        val settings = store.current()
        if (!settings.isOn) {
            workManager.cancelUniqueWork(PERIODIC_WORK)
            return
        }
        val constraints = Constraints.Builder()
            .setRequiresCharging(settings.chargingOnly)
            .setRequiresBatteryNotLow(true)
            .setRequiresStorageNotLow(true)
            .build()
        val request = PeriodicWorkRequestBuilder<BackupWorker>(settings.frequency.days, TimeUnit.DAYS)
            .setConstraints(constraints)
            .build()
        workManager.enqueueUniquePeriodicWork(PERIODIC_WORK, ExistingPeriodicWorkPolicy.UPDATE, request)
    }

    fun backUpNow() {
        val request = OneTimeWorkRequestBuilder<BackupWorker>()
            .setInputData(Data.Builder().putBoolean(BackupWorker.KEY_MANUAL, true).build())
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .build()
        workManager.enqueueUniqueWork(NOW_WORK, ExistingWorkPolicy.KEEP, request)
    }

    /** Runs one backup and records how it went. [manual] runs go ahead even while automatic backups are off. */
    suspend fun run(manual: Boolean): BackupOutcome? = running.withLock {
        val settings = store.current()
        if (!manual && !settings.isOn) return null
        val folder = settings.folder?.let(Uri::parse) ?: return null
        try {
            val outcome = withContext(Dispatchers.IO) {
                BackupRunner(
                    database = database,
                    media = attachments.media,
                    clock = clock,
                    appVersion = BuildConfig.VERSION_NAME,
                    tempDir = File(context.cacheDir, "backup"),
                ).run(SafBackupFolder(context.contentResolver, folder), settings.keep)
            }
            store.recordSuccess(clock.millis())
            outcome
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Besides IOException: SecurityException when the permission was revoked, IllegalArgumentException
            // when the folder was deleted. Either way the run failed and the user should hear about it.
            store.recordFailure(clock.millis())
            throw IOException("Backup failed", e)
        }
    }

    /**
     * Whether backups are on but none has succeeded for a week past when one was due: the user should be told
     * (docs/EXPORT_AND_BACKUP.md, "Automatic backups").
     */
    suspend fun isOverdue(): Boolean = isOverdue(store.current(), clock.millis())

    /** The backup folder's name, for display. */
    fun folderName(tree: String): String? = runCatching {
        val uri = Uri.parse(tree)
        val document = DocumentsContract.buildDocumentUriUsingTree(uri, DocumentsContract.getTreeDocumentId(uri))
        context.contentResolver.query(document, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
    }.getOrNull()

    /** Media for restoring a backup's metadata archive: the `media/` folder inside the folder at [tree]. */
    fun mediaIn(tree: Uri): (String) -> java.io.InputStream? {
        val folder = SafBackupFolder(context.contentResolver, tree)
        return { name -> runCatching { folder.read(BackupFolder.MEDIA, name) }.getOrNull() }
    }

    suspend fun isBackupFolder(tree: Uri): Boolean = store.current().folder == tree.toString()

    companion object {
        const val PERIODIC_WORK = "backup"
        const val NOW_WORK = "backup-now"
        private const val FOLDER_FLAGS = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        private val GRACE: Duration = Duration.ofDays(7)

        internal fun isOverdue(settings: BackupSettings, now: Long): Boolean {
            if (!settings.isOn) return false
            val since = settings.lastSuccessAt ?: settings.enabledAt ?: return false
            val due = Duration.ofDays(settings.frequency.days) + GRACE
            return now - since > due.toMillis()
        }
    }
}
