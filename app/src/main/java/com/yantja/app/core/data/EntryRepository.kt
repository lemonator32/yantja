package com.yantja.app.core.data

import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.map
import androidx.room.withTransaction
import com.yantja.app.core.database.EntryTagCrossRef
import com.yantja.app.core.database.TagEntity
import com.yantja.app.core.database.YantjaDatabase
import com.yantja.app.core.model.Entry
import com.yantja.app.core.model.EntrySummary
import com.yantja.app.core.model.Ids
import com.yantja.app.core.model.Tag
import java.time.Clock
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

@Singleton
class EntryRepository @Inject constructor(
    private val database: YantjaDatabase,
    private val clock: Clock,
) {
    private val entryDao = database.entryDao()
    private val journalDao = database.journalDao()
    private val tagDao = database.tagDao()

    /** Non-draft entries not in the trash, newest first; all journals when [journalId] is null. */
    fun timeline(journalId: String?): Flow<PagingData<EntrySummary>> =
        Pager(PagingConfig(pageSize = 50, enablePlaceholders = false)) { entryDao.timeline(journalId) }
            .flow
            .map { page -> page.map { it.toModel() } }

    suspend fun get(id: String): Entry? = entryDao.getWithTags(id)?.toModel()

    fun observeTags(): Flow<List<Tag>> = tagDao.observeAll().map { list -> list.map { it.toModel() } }

    /**
     * Writes [entry] and its tags, stamping `modifiedAt`. Tags are matched to existing ones by name,
     * case-insensitively, and created when new. Returns the entry as stored.
     */
    suspend fun save(entry: Entry): Entry = database.withTransaction {
        val tags = entry.tags
            .distinctBy { it.name.trim().lowercase() }
            .filter { it.name.isNotBlank() }
            .map { tag ->
                val name = tag.name.trim()
                tagDao.findByName(name)?.toModel()
                    ?: Tag(tag.id.ifBlank { Ids.newId() }, name).also { tagDao.insert(TagEntity(it.id, it.name)) }
            }
        val stored = entry.copy(tags = tags.sortedBy { it.name.lowercase() }, modifiedAt = clock.instant())
        entryDao.upsert(stored.toEntity())
        tagDao.clearEntryTags(stored.id)
        tagDao.insertEntryTags(tags.map { EntryTagCrossRef(stored.id, it.id) })
        stored
    }

    suspend fun trash(id: String) = entryDao.trash(id, clock.millis())

    /** Restores the entry, and its journal too if that is in the trash, so the entry has somewhere to appear. */
    suspend fun restore(id: String) = database.withTransaction {
        val entry = entryDao.get(id) ?: return@withTransaction
        val now = clock.millis()
        val journal = journalDao.get(entry.journalId)
        if (journal?.deletedAt != null) journalDao.restore(journal.id, now)
        entryDao.restore(id, now)
    }

    /** Hard delete. Only for drafts that never had content; everything else goes through the trash. */
    suspend fun deleteDraft(id: String) = entryDao.deleteDraft(id)
}
