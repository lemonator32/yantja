package com.yantja.app.core.database

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface JournalDao {
    /** Journals not in the trash, in the user's order. */
    @Query("SELECT * FROM journal WHERE deletedAt IS NULL ORDER BY sortOrder, createdAt")
    fun observeActive(): Flow<List<JournalEntity>>

    @Query("SELECT * FROM journal WHERE deletedAt IS NULL ORDER BY sortOrder, createdAt")
    suspend fun getActive(): List<JournalEntity>

    @Query("SELECT * FROM journal WHERE deletedAt IS NOT NULL ORDER BY deletedAt DESC")
    fun observeTrashed(): Flow<List<JournalEntity>>

    @Query("SELECT * FROM journal WHERE id = :id")
    suspend fun get(id: String): JournalEntity?

    /** The first active journal with this name, compared case-insensitively. */
    @Query(
        "SELECT * FROM journal WHERE deletedAt IS NULL AND name = :name COLLATE NOCASE " +
            "ORDER BY sortOrder, createdAt LIMIT 1",
    )
    suspend fun findActiveByName(name: String): JournalEntity?

    // Upsert updates in place. REPLACE would delete the row first and cascade to the journal's entries.
    @Upsert
    suspend fun upsert(journal: JournalEntity)

    @Query("SELECT COALESCE(MAX(sortOrder), -1) FROM journal")
    suspend fun maxSortOrder(): Int

    @Query("UPDATE journal SET sortOrder = :sortOrder, modifiedAt = :now WHERE id = :id")
    suspend fun setSortOrder(id: String, sortOrder: Int, now: Long)

    @Query("UPDATE journal SET deletedAt = :at, modifiedAt = :at WHERE id = :id")
    suspend fun trash(id: String, at: Long)

    @Query("UPDATE journal SET deletedAt = NULL, modifiedAt = :now WHERE id = :id")
    suspend fun restore(id: String, now: Long)

    @Query("DELETE FROM journal WHERE deletedAt IS NOT NULL AND deletedAt < :cutoff")
    suspend fun purgeTrashedBefore(cutoff: Long): Int

    @Query("DELETE FROM journal WHERE deletedAt IS NOT NULL")
    suspend fun deleteAllTrashed()
}
