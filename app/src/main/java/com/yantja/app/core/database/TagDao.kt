package com.yantja.app.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface TagDao {
    /** Case-insensitive, through the column's NOCASE collation. */
    @Query("SELECT * FROM tag WHERE name = :name LIMIT 1")
    suspend fun findByName(name: String): TagEntity?

    @Query("SELECT * FROM tag WHERE id = :id")
    suspend fun get(id: String): TagEntity?

    @Insert
    suspend fun insert(tag: TagEntity)

    @Query("SELECT * FROM tag ORDER BY name")
    fun observeAll(): Flow<List<TagEntity>>

    /** Every tag with how many visible entries (not drafts, not in the trash) carry it, by name. */
    @Query(
        """
        SELECT t.id AS id, t.name AS name, (
            SELECT COUNT(*) FROM entry_tag et
            INNER JOIN entry e ON e.id = et.entryId
            INNER JOIN journal j ON j.id = e.journalId
            WHERE et.tagId = t.id AND e.deletedAt IS NULL AND e.isDraft = 0 AND j.deletedAt IS NULL
        ) AS count
        FROM tag t
        ORDER BY t.name
        """,
    )
    fun observeWithCounts(): Flow<List<TagCountRow>>

    @Query("UPDATE tag SET name = :name WHERE id = :id")
    suspend fun rename(id: String, name: String)

    /** Stamps every entry carrying any of [tagIds] as modified, since its visible tags are about to change. */
    @Query("UPDATE entry SET modifiedAt = :at WHERE id IN (SELECT entryId FROM entry_tag WHERE tagId IN (:tagIds))")
    suspend fun touchEntriesWith(tagIds: List<String>, at: Long)

    /** Gives [targetId] to every entry that has one of [sourceIds]. An entry that already has it keeps one link. */
    @Query(
        """
        INSERT OR IGNORE INTO entry_tag (entryId, tagId)
        SELECT entryId, :targetId FROM entry_tag WHERE tagId IN (:sourceIds)
        """,
    )
    suspend fun copyLinks(sourceIds: List<String>, targetId: String)

    /** Deletes tags; their entry links go with them through the foreign key. */
    @Query("DELETE FROM tag WHERE id IN (:ids)")
    suspend fun delete(ids: List<String>)

    @Query("DELETE FROM entry_tag WHERE entryId = :entryId")
    suspend fun clearEntryTags(entryId: String)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertEntryTags(refs: List<EntryTagCrossRef>)
}
