package com.yantja.app.core.database

import androidx.room.Dao
import androidx.room.Query
import androidx.room.RawQuery
import androidx.sqlite.db.SupportSQLiteQuery

/** Reads for exports and backups, which walk whole tables in batches (docs/EXPORT_AND_BACKUP.md). */
@Dao
interface ExportDao {
    /** Every journal, including those in the trash. */
    @Query("SELECT * FROM journal ORDER BY sortOrder, createdAt, id")
    suspend fun allJournals(): List<JournalEntity>

    @Query("SELECT * FROM tag ORDER BY name, id")
    suspend fun allTags(): List<TagEntity>

    /** A page of entries; the query comes from core/export/ExportQuery.kt. */
    @RawQuery
    suspend fun entries(query: SupportSQLiteQuery): List<EntryEntity>

    @RawQuery
    suspend fun count(query: SupportSQLiteQuery): Int

    @RawQuery
    suspend fun tags(query: SupportSQLiteQuery): List<TagEntity>

    /** Callers keep [entryIds] under SQLite's variable limit. */
    @Query("SELECT * FROM entry_tag WHERE entryId IN (:entryIds)")
    suspend fun tagLinks(entryIds: List<String>): List<EntryTagCrossRef>

    /** Callers keep [entryIds] under SQLite's variable limit. */
    @Query("SELECT * FROM attachment WHERE entryId IN (:entryIds) ORDER BY entryId, sortOrder, createdAt, id")
    suspend fun attachments(entryIds: List<String>): List<AttachmentEntity>

    /** Every stored file some attachment refers to. */
    @Query("SELECT DISTINCT sha256, extension FROM attachment WHERE sha256 IS NOT NULL")
    suspend fun allMedia(): List<MediaRow>
}

/** A stored media file, by content hash and extension. */
data class MediaRow(val sha256: String, val extension: String)
