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

    @Query("SELECT * FROM journal WHERE id = :id")
    suspend fun get(id: String): JournalEntity?

    @Upsert
    suspend fun upsert(journal: JournalEntity)
}
