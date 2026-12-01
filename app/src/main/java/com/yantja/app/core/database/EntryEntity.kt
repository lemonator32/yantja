package com.yantja.app.core.database

import androidx.room.ColumnInfo
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Fts4
import androidx.room.FtsOptions
import androidx.room.Index
import androidx.room.Junction
import androidx.room.PrimaryKey
import androidx.room.Relation

/** The `entry` table from docs/DATA_MODEL.md. */
@Entity(
    tableName = "entry",
    foreignKeys = [
        ForeignKey(
            entity = JournalEntity::class,
            parentColumns = ["id"],
            childColumns = ["journalId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("journalId"), Index("entryAt"), Index("localDate")],
)
data class EntryEntity(
    @PrimaryKey val id: String,
    val journalId: String,
    val body: String,
    val preview: String,
    /** [body] as plain text, for full-text search (`entry_fts`). Added in version 4. */
    @ColumnInfo(defaultValue = "") val searchText: String,
    val entryAt: Long,
    val timeZone: String,
    val isAllDay: Boolean,
    /** `YYYY-MM-DD` of [entryAt] in [timeZone]. */
    val localDate: String,
    val isFavorite: Boolean,
    val isPinned: Boolean,
    val isDraft: Boolean,
    val latitude: Double?,
    val longitude: Double?,
    val placeName: String?,
    val locality: String?,
    val adminArea: String?,
    val country: String?,
    val weatherJson: String?,
    val source: String?,
    val extrasJson: String?,
    val createdAt: Long,
    val modifiedAt: Long,
    val deletedAt: Long?,
)

/**
 * The `entry_fts` table: an FTS4 index over [EntryEntity.searchText] that stores no text of its own. Room keeps it in
 * step with `entry` through triggers. Its rows are keyed by `entry`'s implicit rowid, which a `VACUUM` may renumber,
 * so anything that vacuums the database must rebuild this index afterwards (`INSERT INTO entry_fts(entry_fts)
 * VALUES('rebuild')`).
 *
 * The unicode61 tokenizer folds case and, by default, removes diacritics, so "cafe" finds "Café". The
 * `remove_diacritics=2` option is not used: it needs SQLite 3.27, newer than Android 8's.
 */
@Fts4(contentEntity = EntryEntity::class, tokenizer = FtsOptions.TOKENIZER_UNICODE61)
@Entity(tableName = "entry_fts")
data class EntryFtsEntity(
    @PrimaryKey @ColumnInfo(name = "rowid") val rowId: Long,
    val searchText: String,
)

/** The `tag` table. Names are unique, compared case-insensitively. */
@Entity(tableName = "tag", indices = [Index(value = ["name"], unique = true)])
data class TagEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(collate = ColumnInfo.NOCASE) val name: String,
)

/** The `entry_tag` join table. */
@Entity(
    tableName = "entry_tag",
    primaryKeys = ["entryId", "tagId"],
    foreignKeys = [
        ForeignKey(
            entity = EntryEntity::class,
            parentColumns = ["id"],
            childColumns = ["entryId"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = TagEntity::class,
            parentColumns = ["id"],
            childColumns = ["tagId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("tagId")],
)
data class EntryTagCrossRef(val entryId: String, val tagId: String)

data class EntryWithTags(
    @Embedded val entry: EntryEntity,
    @Relation(
        parentColumn = "id",
        entityColumn = "id",
        associateBy = Junction(EntryTagCrossRef::class, parentColumn = "entryId", entityColumn = "tagId"),
    )
    val tags: List<TagEntity>,
)

/** How many entries fall on one calendar day. */
data class DayCountRow(val localDate: String, val count: Int)

/** An entry's ID and coordinates, for the map. */
data class EntryPointRow(val id: String, val latitude: Double, val longitude: Double)

/** First and last `YYYY-MM-DD` with an entry; both null when there are none. */
data class DateRangeRow(val firstDate: String?, val lastDate: String?)

/** A tag with the number of visible entries that carry it. */
data class TagCountRow(val id: String, val name: String, val count: Int)

/** A search result: the summary row plus the entry's plain text, which the highlighted snippet is cut from. */
data class SearchResultRow(
    @Embedded val summary: EntrySummaryRow,
    val searchText: String,
)

/** The lightweight row the timeline and trash read. */
data class EntrySummaryRow(
    val id: String,
    val journalId: String,
    val journalName: String,
    val journalColor: Int,
    val preview: String,
    val entryAt: Long,
    val timeZone: String,
    val localDate: String,
    val isAllDay: Boolean,
    val isFavorite: Boolean,
    val deletedAt: Long?,
    val photoSha256: String?,
    val photoExtension: String?,
)
