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

    @Insert
    suspend fun insert(tag: TagEntity)

    @Query("SELECT * FROM tag ORDER BY name")
    fun observeAll(): Flow<List<TagEntity>>

    @Query("DELETE FROM entry_tag WHERE entryId = :entryId")
    suspend fun clearEntryTags(entryId: String)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertEntryTags(refs: List<EntryTagCrossRef>)
}
