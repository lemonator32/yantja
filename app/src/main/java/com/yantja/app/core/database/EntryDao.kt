package com.yantja.app.core.database

import androidx.paging.PagingSource
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.RawQuery
import androidx.room.Transaction
import androidx.room.Upsert
import androidx.sqlite.db.SupportSQLiteQuery
import kotlinx.coroutines.flow.Flow

// The first photo is looked up per row; the attachment index on entryId keeps that cheap for a page of 50.
private const val FIRST_PHOTO = """
    FROM attachment a WHERE a.entryId = e.id AND a.kind = 'photo' AND a.sha256 IS NOT NULL
    ORDER BY a.sortOrder, a.createdAt LIMIT 1
"""

/** Shared with the search query, which is built at runtime (core/data/SearchQuery.kt). */
internal const val SUMMARY_COLUMNS = """
    e.id, e.journalId, j.name AS journalName, j.color AS journalColor, e.preview, e.entryAt, e.timeZone,
    e.localDate, e.isAllDay, e.isFavorite, e.deletedAt,
    (SELECT a.sha256 $FIRST_PHOTO) AS photoSha256,
    (SELECT a.extension $FIRST_PHOTO) AS photoExtension
"""

@Dao
interface EntryDao {
    // Upsert updates in place. REPLACE would delete the row first and cascade to its tags.
    @Upsert
    suspend fun upsert(entry: EntryEntity)

    @Insert
    suspend fun insertAll(entries: List<EntryEntity>)

    @Query("SELECT * FROM entry WHERE id = :id")
    suspend fun get(id: String): EntryEntity?

    @Transaction
    @Query("SELECT * FROM entry WHERE id = :id")
    suspend fun getWithTags(id: String): EntryWithTags?

    /**
     * Timeline rows, newest first. Ordered by the entry's own calendar day so month groups stay contiguous
     * whatever time zones the entries were written in.
     */
    @Query(
        """
        SELECT $SUMMARY_COLUMNS
        FROM entry e INNER JOIN journal j ON j.id = e.journalId
        WHERE e.deletedAt IS NULL AND e.isDraft = 0 AND j.deletedAt IS NULL
            AND (:journalId IS NULL OR e.journalId = :journalId)
        ORDER BY e.localDate DESC, e.entryAt DESC, e.id DESC
        """,
    )
    fun timeline(journalId: String?): PagingSource<Int, EntrySummaryRow>

    /**
     * Entry counts per calendar day in `[from, to]` (inclusive `YYYY-MM-DD` strings, which sort as dates).
     * The calendar asks one month at a time, so this is a short range scan of the `localDate` index.
     */
    @Query(
        """
        SELECT e.localDate AS localDate, COUNT(*) AS count
        FROM entry e INNER JOIN journal j ON j.id = e.journalId
        WHERE e.deletedAt IS NULL AND e.isDraft = 0 AND j.deletedAt IS NULL
            AND e.localDate BETWEEN :from AND :to
            AND (:journalId IS NULL OR e.journalId = :journalId)
        GROUP BY e.localDate
        """,
    )
    fun observeDayCounts(from: String, to: String, journalId: String?): Flow<List<DayCountRow>>

    /** Entries on the given calendar days, newest day first, then by time within each day. */
    @Query(
        """
        SELECT $SUMMARY_COLUMNS
        FROM entry e INNER JOIN journal j ON j.id = e.journalId
        WHERE e.deletedAt IS NULL AND e.isDraft = 0 AND j.deletedAt IS NULL
            AND e.localDate IN (:dates)
            AND (:journalId IS NULL OR e.journalId = :journalId)
        ORDER BY e.localDate DESC, e.entryAt, e.id
        """,
    )
    fun observeOnDates(dates: List<String>, journalId: String?): Flow<List<EntrySummaryRow>>

    /** The earliest and latest days with an entry, for the calendar's year picker. */
    @Query(
        """
        SELECT MIN(e.localDate) AS firstDate, MAX(e.localDate) AS lastDate
        FROM entry e INNER JOIN journal j ON j.id = e.journalId
        WHERE e.deletedAt IS NULL AND e.isDraft = 0 AND j.deletedAt IS NULL
        """,
    )
    fun observeDateRange(): Flow<DateRangeRow>

    /** Every visible entry that has coordinates: only ID and position, so the map can load thousands cheaply. */
    @Query(
        """
        SELECT e.id AS id, e.latitude AS latitude, e.longitude AS longitude
        FROM entry e INNER JOIN journal j ON j.id = e.journalId
        WHERE e.deletedAt IS NULL AND e.isDraft = 0 AND j.deletedAt IS NULL
            AND e.latitude IS NOT NULL AND e.longitude IS NOT NULL
        """,
    )
    fun observeLocated(): Flow<List<EntryPointRow>>

    /** Summaries of the visible entries among [ids], newest first. Callers keep [ids] under SQLite's variable limit. */
    @Query(
        """
        SELECT $SUMMARY_COLUMNS
        FROM entry e INNER JOIN journal j ON j.id = e.journalId
        WHERE e.deletedAt IS NULL AND e.isDraft = 0 AND j.deletedAt IS NULL AND e.id IN (:ids)
        ORDER BY e.entryAt DESC, e.id DESC
        """,
    )
    suspend fun summaries(ids: List<String>): List<EntrySummaryRow>

    /**
     * Search results. The query is assembled at runtime because the filters combine freely (core/data/SearchQuery.kt);
     * the observed tables are every table it can read, so results refresh after any edit.
     */
    @RawQuery(
        observedEntities = [
            EntryEntity::class, JournalEntity::class, TagEntity::class, EntryTagCrossRef::class, AttachmentEntity::class,
        ],
    )
    fun search(query: SupportSQLiteQuery): PagingSource<Int, SearchResultRow>

    /** The same query, read in one go; for tests and timing. */
    @RawQuery
    suspend fun searchOnce(query: SupportSQLiteQuery): List<SearchResultRow>

    /** Trashed entries, except those trashed together with their journal: the journal stands for them. */
    @Query(
        """
        SELECT $SUMMARY_COLUMNS
        FROM entry e INNER JOIN journal j ON j.id = e.journalId
        WHERE e.deletedAt IS NOT NULL AND (j.deletedAt IS NULL OR j.deletedAt != e.deletedAt)
        ORDER BY e.deletedAt DESC, e.entryAt DESC
        """,
    )
    fun observeTrashed(): Flow<List<EntrySummaryRow>>

    @Query("SELECT COUNT(*) FROM entry WHERE journalId = :journalId AND deletedAt IS NULL AND isDraft = 0")
    suspend fun countActiveInJournal(journalId: String): Int

    @Query("UPDATE entry SET deletedAt = :at, modifiedAt = :at WHERE id = :id")
    suspend fun trash(id: String, at: Long)

    @Query("UPDATE entry SET deletedAt = :at, modifiedAt = :at WHERE journalId = :journalId AND deletedAt IS NULL")
    suspend fun trashAllInJournal(journalId: String, at: Long)

    @Query("UPDATE entry SET deletedAt = NULL, modifiedAt = :now WHERE id = :id")
    suspend fun restore(id: String, now: Long)

    @Query(
        "UPDATE entry SET deletedAt = NULL, modifiedAt = :now WHERE journalId = :journalId AND deletedAt = :deletedAt",
    )
    suspend fun restoreTrashedWith(journalId: String, deletedAt: Long, now: Long)

    @Query("DELETE FROM entry WHERE deletedAt IS NOT NULL AND deletedAt < :cutoff")
    suspend fun purgeTrashedBefore(cutoff: Long): Int

    @Query("DELETE FROM entry WHERE deletedAt IS NOT NULL")
    suspend fun deleteAllTrashed()

    @Query("DELETE FROM entry WHERE id = :id AND isDraft = 1")
    suspend fun deleteDraft(id: String)
}
