package com.yantja.app

import android.app.Application
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import com.yantja.app.core.data.ApplicationScope
import com.yantja.app.core.data.AttachmentRepository
import com.yantja.app.core.data.TrashRepository
import com.yantja.app.feature.importer.ImportRepository
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

@HiltAndroidApp
class YantjaApp :
    Application(),
    Configuration.Provider {
    @Inject lateinit var trashRepository: TrashRepository

    @Inject lateinit var attachmentRepository: AttachmentRepository

    @Inject lateinit var importRepository: ImportRepository

    @Inject lateinit var workerFactory: HiltWorkerFactory

    @Inject @ApplicationScope
    lateinit var applicationScope: CoroutineScope

    // WorkManager's default initializer is removed in the manifest so that workers get Hilt injection.
    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().setWorkerFactory(workerFactory).build()

    override fun onCreate() {
        super.onCreate()
        // Trash auto-purge. Running once per process start is enough for a 30-day retention window;
        // it moves to a WorkManager job when scheduled backups bring WorkManager in (M7).
        applicationScope.launch {
            // Before WorkManager can restart an interrupted import, which marks its session running again.
            importRepository.markInterrupted()
            trashRepository.purgeExpired()
            // Media files whose attachment rows are gone (purged entries, removed photos). Runs after the purge so
            // that files freed by it go in the same pass.
            attachmentRepository.collectGarbage()
        }
    }
}
