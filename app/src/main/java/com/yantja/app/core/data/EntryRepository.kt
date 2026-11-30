package com.yantja.app.core.data

import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.map
import androidx.room.withTransaction
import com.yantja.app.core.database.EntrySummaryRow
import com.yantja.app.core.database.EntryTagCrossRef
import com.yantja.app.core.database.TagEntity
import com.yantja.app.core.database.YantjaDatabase
import com.yantja.app.core.model.Entry
import com.yantja.app.core.model.EntryPoint
import com.yantja.app.core.model.EntrySummary
import com.yantja.app.core.model.Ids
import com.yantja.app.core.model.Tag
import java.time.Clock
import java.time.LocalDate
import java.time.YearMonth
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

@OptIn(ExperimentalCoroutinesApi::class)
@Singleton
class EntryRepository @Inject constructor(
    private val database: YantjaDatabase,
    private val clock: Clock,
) {
    private val entryDao = database.entryDao()
    private val journalDao = database.journalDao()
    private val tagDao = database.tagDao()

    /** Non-draft entries not in the trash, newest first; all journals when [journalId] is null. */
    fun timeline(journalId: String?): Flow<PagingData<EntrySummary>> =
        Pager(PagingConfig(pageSize = 50, enablePlaceholders = false)) { entryDao.timeline(journalId) }
            .flow
            .map { page -> page.map { it.toModel() } }

    /** Entry counts for each day in [month] that has any; all journals when [journalId] is null. */
    fun dayCounts(month: YearMonth, journalId: String?): Flow<Map<LocalDate, Int>> =
        entryDao.observeDayCounts(month.atDay(1).toString(), month.atEndOfMonth().toString(), journalId)
            .map { rows -> rows.associate { LocalDate.parse(it.localDate) to it.count } }
            .distinctUntilChanged()

    /** Entries written on [date], oldest first. */
    fun onDate(date: LocalDate, journalId: String?): Flow<List<EntrySummary>> =
        entryDao.observeOnDates(listOf(date.toString()), journalId).map { rows -> rows.map { it.toModel() } }

    /**
     * On This Day: entries from [today]'s month and day in earlier years, most recent year first. On 28 February
     * of a non-leap year, 29 February entries are included so they still come round.
     */
    fun onThisDay(today: LocalDate, journalId: String? = null): Flow<List<EntrySummary>> = entryDao.observeDateRange()
        .map { range -> range.firstDate?.let { LocalDate.parse(it).year } }
        .distinctUntilChanged()
        .flatMapLatest { firstYear ->
            val dates = onThisDayDates(today, firstYear ?: today.year).map { it.toString() }
            if (dates.isEmpty()) flowOf(emptyList()) else entryDao.observeOnDates(dates, journalId)
        }
        .map { rows -> rows.map { it.toModel() } }

    /** The first and last days with an entry, or null when there are no entries. */
    fun dateRange(): Flow<ClosedRange<LocalDate>?> = entryDao.observeDateRange().map { range ->
        val first = range.firstDate ?: return@map null
        val last = range.lastDate ?: return@map null
        LocalDate.parse(first)..LocalDate.parse(last)
    }.distinctUntilChanged()

    /** Every visible entry with coordinates, for the map. */
    fun locatedEntries(): Flow<List<EntryPoint>> = entryDao.observeLocated()
        .map { rows -> rows.map { EntryPoint(it.id, it.latitude, it.longitude) } }
        .distinctUntilChanged()

    /** Summaries of the entries with [ids], newest first. A map cluster can hold thousands, so this asks in chunks. */
    suspend fun summaries(ids: Collection<String>): List<EntrySummary> = ids.distinct()
        .chunked(SQL_VARIABLE_CHUNK)
        .flatMap { entryDao.summaries(it) }
        .sortedWith(compareByDescending<EntrySummaryRow> { it.entryAt }.thenByDescending { it.id })
        .map { it.toModel() }

    suspend fun get(id: String): Entry? = entryDao.getWithTags(id)?.toModel()

    fun observeTags(): Flow<List<Tag>> = tagDao.observeAll().map { list -> list.map { it.toModel() } }

    /**
     * Writes [entry] and its tags, stamping `modifiedAt`. Tags are matched to existing ones by name,
     * case-insensitively, and created when new. Returns the entry as stored.
     */
    suspend fun save(entry: Entry): Entry = database.withTransaction {
        val tags = entry.tags
            .distinctBy { it.name.trim().lowercase() }
            .filter { it.name.isNotBlank() }
            .map { tag ->
                val name = tag.name.trim()
                tagDao.findByName(name)?.toModel()
                    ?: Tag(tag.id.ifBlank { Ids.newId() }, name).also { tagDao.insert(TagEntity(it.id, it.name)) }
            }
        val stored = entry.copy(tags = tags.sortedBy { it.name.lowercase() }, modifiedAt = clock.instant())
        entryDao.upsert(stored.toEntity())
        tagDao.clearEntryTags(stored.id)
        tagDao.insertEntryTags(tags.map { EntryTagCrossRef(stored.id, it.id) })
        stored
    }

    suspend fun trash(id: String) = entryDao.trash(id, clock.millis())

    /** Restores the entry, and its journal too if that is in the trash, so the entry has somewhere to appear. */
    suspend fun restore(id: String) = database.withTransaction {
        val entry = entryDao.get(id) ?: return@withTransaction
        val now = clock.millis()
        val journal = journalDao.get(entry.journalId)
        if (journal?.deletedAt != null) journalDao.restore(journal.id, now)
        entryDao.restore(id, now)
    }

    /** Hard delete. Only for drafts that never had content; everything else goes through the trash. */
    suspend fun deleteDraft(id: String) = entryDao.deleteDraft(id)
}

/** Below SQLite's oldest bound-variable limit (999), which older Android versions still have. */
private const val SQL_VARIABLE_CHUNK = 500

/** The days in years [firstYear] until [today]'s year (exclusive) that share [today]'s month and day. */
internal fun onThisDayDates(today: LocalDate, firstYear: Int): List<LocalDate> {
    val alsoLeapDay = today.monthValue == 2 && today.dayOfMonth == 28 && !today.isLeapYear
    return (today.year - 1 downTo firstYear).flatMap { year ->
        val yearMonth = YearMonth.of(year, today.month)
        buildList {
            if (today.dayOfMonth <= yearMonth.lengthOfMonth()) add(yearMonth.atDay(today.dayOfMonth))
            if (alsoLeapDay && yearMonth.isLeapYear) add(yearMonth.atDay(29))
        }
    }
}
