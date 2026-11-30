package com.yantja.app

import android.app.Application
import com.yantja.app.core.data.ApplicationScope
import com.yantja.app.core.data.AttachmentRepository
import com.yantja.app.core.data.TrashRepository
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

@HiltAndroidApp
class YantjaApp : Application() {
    @Inject lateinit var trashRepository: TrashRepository

    @Inject lateinit var attachmentRepository: AttachmentRepository

    @Inject @ApplicationScope
    lateinit var applicationScope: CoroutineScope

    override fun onCreate() {
        super.onCreate()
        // Trash auto-purge. Running once per process start is enough for a 30-day retention window;
        // it moves to a WorkManager job when scheduled backups bring WorkManager in (M7).
        applicationScope.launch {
            trashRepository.purgeExpired()
            // Media files whose attachment rows are gone (purged entries, removed photos). Runs after the purge so
            // that files freed by it go in the same pass.
            attachmentRepository.collectGarbage()
        }
    }
}
