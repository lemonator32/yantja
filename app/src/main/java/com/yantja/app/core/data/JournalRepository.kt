package com.yantja.app.core.data

import androidx.room.withTransaction
import com.yantja.app.core.database.YantjaDatabase
import com.yantja.app.core.model.Ids
import com.yantja.app.core.model.Journal
import com.yantja.app.core.model.JournalColors
import java.time.Clock
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

@Singleton
class JournalRepository @Inject constructor(
    private val database: YantjaDatabase,
    private val clock: Clock,
) {
    private val journalDao = database.journalDao()
    private val entryDao = database.entryDao()

    /** Journals not in the trash, in the user's order. */
    fun observeJournals(): Flow<List<Journal>> = journalDao.observeActive().map { list -> list.map { it.toModel() } }

    suspend fun get(id: String): Journal? = journalDao.get(id)?.toModel()

    suspend fun create(name: String, color: Int): Journal = database.withTransaction {
        val now = clock.instant()
        val journal = Journal(
            id = Ids.newId(),
            name = name.trim(),
            color = color,
            sortOrder = journalDao.maxSortOrder() + 1,
            createdAt = now,
            modifiedAt = now,
        )
        journalDao.upsert(journal.toEntity())
        journal
    }

    suspend fun update(id: String, name: String, color: Int) {
        val existing = journalDao.get(id) ?: return
        val trimmed = name.trim()
        if (existing.name == trimmed && existing.color == color) return
        journalDao.upsert(existing.copy(name = trimmed, color = color, modifiedAt = clock.millis()))
    }

    /** Stores [orderedIds] as the new order; journals not listed keep their relative order after them. */
    suspend fun reorder(orderedIds: List<String>) = database.withTransaction {
        val now = clock.millis()
        val current = journalDao.getActive()
        val byId = current.associateBy { it.id }
        val listed = orderedIds.filter { it in byId }.distinct()
        val finalOrder = listed + current.map { it.id }.filterNot { it in listed }
        finalOrder.forEachIndexed { index, id ->
            if (byId.getValue(id).sortOrder != index) journalDao.setSortOrder(id, index, now)
        }
    }

    /**
     * Moves the journal and every entry in it to the trash with one shared timestamp, which is how a restore
     * tells the entries that went with the journal from ones the user had trashed before.
     */
    suspend fun trash(id: String) = database.withTransaction {
        val now = clock.millis()
        entryDao.trashAllInJournal(id, now)
        journalDao.trash(id, now)
    }

    /** Brings the journal back with the entries that were trashed together with it. */
    suspend fun restore(id: String) = database.withTransaction {
        val journal = journalDao.get(id) ?: return@withTransaction
        val deletedAt = journal.deletedAt ?: return@withTransaction
        val now = clock.millis()
        entryDao.restoreTrashedWith(id, deletedAt, now)
        journalDao.restore(id, now)
    }

    suspend fun countEntries(id: String): Int = entryDao.countActiveInJournal(id)

    /** The journal a new entry goes into when none is chosen; creates one on first use. */
    suspend fun defaultJournal(defaultName: String): Journal = database.withTransaction {
        journalDao.getActive().firstOrNull()?.toModel() ?: create(defaultName, JournalColors.default)
    }
}
