package com.yantja.app.core.data

import androidx.room.withTransaction
import com.yantja.app.core.database.YantjaDatabase
import com.yantja.app.core.model.EntrySummary
import com.yantja.app.core.model.Journal
import java.time.Clock
import java.time.Duration
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

@Singleton
class TrashRepository @Inject constructor(
    private val database: YantjaDatabase,
    private val clock: Clock,
) {
    private val entryDao = database.entryDao()
    private val journalDao = database.journalDao()

    fun observeJournals(): Flow<List<Journal>> = journalDao.observeTrashed().map { list -> list.map { it.toModel() } }

    /** Trashed entries, leaving out those that went to the trash with their journal. */
    fun observeEntries(): Flow<List<EntrySummary>> = entryDao.observeTrashed().map { list -> list.map { it.toModel() } }

    /** Permanently deletes everything in the trash. */
    suspend fun empty() = database.withTransaction {
        entryDao.deleteAllTrashed()
        journalDao.deleteAllTrashed()
    }

    /** Permanently deletes what has been in the trash longer than [RETENTION]. Returns how many rows went. */
    suspend fun purgeExpired(): Int = database.withTransaction {
        val cutoff = clock.instant().minus(RETENTION).toEpochMilli()
        entryDao.purgeTrashedBefore(cutoff) + journalDao.purgeTrashedBefore(cutoff)
    }

    companion object {
        val RETENTION: Duration = Duration.ofDays(30)
    }
}
