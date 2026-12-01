package com.yantja.app.core.data

import androidx.room.withTransaction
import com.yantja.app.core.database.YantjaDatabase
import com.yantja.app.core.model.Tag
import com.yantja.app.core.model.TagCount
import java.time.Clock
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

@Singleton
class TagRepository @Inject constructor(
    private val database: YantjaDatabase,
    private val clock: Clock,
) {
    private val tagDao = database.tagDao()

    /** Every tag with its count of visible entries, by name. Tags used only in the trash or drafts count 0. */
    fun observeWithCounts(): Flow<List<TagCount>> = tagDao.observeWithCounts()
        .map { rows -> rows.map { TagCount(Tag(it.id, it.name), it.count) } }

    /**
     * Renames the tag. When another tag already has [newName] (compared case-insensitively, as tag names are),
     * the two are merged into that one, since names must stay unique. Returns the tag that now holds the entries,
     * or null when the tag no longer exists or [newName] is blank.
     */
    suspend fun rename(id: String, newName: String): Tag? = database.withTransaction {
        val name = newName.trim()
        val tag = tagDao.get(id)
        if (name.isEmpty() || tag == null) return@withTransaction null
        if (tag.name == name) return@withTransaction tag.toModel()

        val existing = tagDao.findByName(name)
        if (existing != null && existing.id != id) {
            mergeLocked(listOf(id), existing.id)
            existing.toModel()
        } else {
            tagDao.touchEntriesWith(listOf(id), clock.millis())
            tagDao.rename(id, name)
            Tag(id, name)
        }
    }

    /** Moves every entry from the [sourceIds] tags to [targetId], then deletes the sources. */
    suspend fun merge(sourceIds: Collection<String>, targetId: String) = database.withTransaction {
        mergeLocked(sourceIds.filter { it != targetId }.distinct(), targetId)
    }

    private suspend fun mergeLocked(sourceIds: List<String>, targetId: String) {
        if (sourceIds.isEmpty() || tagDao.get(targetId) == null) return
        tagDao.touchEntriesWith(sourceIds, clock.millis())
        tagDao.copyLinks(sourceIds, targetId)
        tagDao.delete(sourceIds)
    }
}
