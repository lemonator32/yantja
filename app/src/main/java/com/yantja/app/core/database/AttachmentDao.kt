package com.yantja.app.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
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

    @Query("SELECT * FROM attachment WHERE entryId = :entryId")
    suspend fun getForEntry(entryId: String): List<AttachmentEntity>

    @Query("SELECT * FROM attachment WHERE id IN (:ids)")
    suspend fun getAll(ids: List<String>): List<AttachmentEntity>

    /** Missing attachments an import is waiting to fill with the file whose MD5 is [md5]. */
    @Query("SELECT * FROM attachment WHERE sourceMd5 = :md5 AND sha256 IS NULL")
    suspend fun missingWithMd5(md5: String): List<AttachmentEntity>

    @Query("UPDATE attachment SET sha256 = :sha256, extension = :extension, sizeBytes = :sizeBytes WHERE id = :id")
    suspend fun fillMedia(id: String, sha256: String, extension: String, sizeBytes: Long)

    /** Updates everything about an imported attachment except its file. */
    @Query(
        """
        UPDATE attachment SET kind = :kind, mimeType = :mimeType, width = :width, height = :height,
            durationMs = :durationMs, sortOrder = :sortOrder, capturedAt = :capturedAt, latitude = :latitude,
            longitude = :longitude, sourceMd5 = :sourceMd5, extrasJson = :extrasJson
        WHERE id = :id
        """,
    )
    suspend fun updateImported(
        id: String,
        kind: String,
        mimeType: String,
        width: Int?,
        height: Int?,
        durationMs: Long?,
        sortOrder: Int,
        capturedAt: Long?,
        latitude: Double?,
        longitude: Double?,
        sourceMd5: String?,
        extrasJson: String?,
    )

    /** Attachment rows of [entryIds] still without a file. Callers keep [entryIds] under SQLite's variable limit. */
    @Query("SELECT * FROM attachment WHERE entryId IN (:entryIds) AND sha256 IS NULL ORDER BY entryId, sortOrder")
    suspend fun missingIn(entryIds: List<String>): List<AttachmentEntity>

    /** Inserts or replaces in place; for restoring an archive, whose rows are complete. */
    @Upsert
    suspend fun upsert(attachment: AttachmentEntity)

    /** Points a missing attachment at a file again; rows that have a file are left alone. */
    @Query("UPDATE attachment SET sha256 = :sha256, extension = :extension WHERE id = :id AND sha256 IS NULL")
    suspend fun restoreMedia(id: String, sha256: String, extension: String)

    /** Used when an attachment is added to an entry that has no row yet; never overwrites one. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertEntryIfAbsent(entry: EntryEntity)
}
