package com.yantja.app.core.database

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/** The `import_session` table from docs/DATA_MODEL.md. Added in database version 3 (M3). */
@Entity(tableName = "import_session")
data class ImportSessionEntity(
    @PrimaryKey val id: String,
    /** `dayone`. */
    val source: String,
    /** The display name of the imported file, for the report. */
    val fileName: String?,
    val startedAt: Long,
    val finishedAt: Long?,
    /** `running`, `completed`, `failed`, `cancelled` or `interrupted`. */
    val status: String,
    val entriesCreated: Int,
    val entriesUpdated: Int,
    val entriesSkipped: Int,
    val entriesSkippedTrashed: Int,
    val mediaImported: Int,
    val mediaMissing: Int,
    /** A JSON array of warnings. */
    val warningsJson: String,
)

@Dao
interface ImportSessionDao {
    @Upsert
    suspend fun upsert(session: ImportSessionEntity)

    @Query("SELECT * FROM import_session WHERE id = :id")
    suspend fun get(id: String): ImportSessionEntity?

    @Query("SELECT * FROM import_session ORDER BY startedAt DESC LIMIT 1")
    fun observeLatest(): Flow<ImportSessionEntity?>

    /** Sessions left `running` by a process that died; called at startup, before any import can begin. */
    @Query("UPDATE import_session SET status = 'interrupted' WHERE status = 'running'")
    suspend fun markRunningInterrupted()
}
