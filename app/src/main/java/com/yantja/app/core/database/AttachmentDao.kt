package com.yantja.app.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface AttachmentDao {
    @Insert
    suspend fun insert(attachment: AttachmentEntity)

    @Query("SELECT * FROM attachment WHERE id = :id")
    suspend fun get(id: String): AttachmentEntity?

    @Query("SELECT * FROM attachment WHERE entryId = :entryId ORDER BY sortOrder, createdAt")
    fun observeForEntry(entryId: String): Flow<List<AttachmentEntity>>

    @Query("SELECT COALESCE(MAX(sortOrder) + 1, 0) FROM attachment WHERE entryId = :entryId")
    suspend fun nextSortOrder(entryId: String): Int

    @Query("UPDATE attachment SET sortOrder = :sortOrder WHERE id = :id AND entryId = :entryId")
    suspend fun setSortOrder(entryId: String, id: String, sortOrder: Int)

    @Query("DELETE FROM attachment WHERE entryId = :entryId AND id IN (:ids)")
    suspend fun delete(entryId: String, ids: List<String>)

    /** Every content hash some row still refers to, for removing unreferenced media files. */
    @Query("SELECT DISTINCT sha256 FROM attachment WHERE sha256 IS NOT NULL")
    suspend fun referencedHashes(): List<String>

    /** Used when an attachment is added to an entry that has no row yet; never overwrites one. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertEntryIfAbsent(entry: EntryEntity)
}
