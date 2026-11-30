package com.yantja.app.core.data

import androidx.paging.PagingSource
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.yantja.app.core.database.EntrySummaryRow
import com.yantja.app.core.database.YantjaDatabase
import com.yantja.app.core.model.Entry
import com.yantja.app.core.model.EntryPoint
import com.yantja.app.core.model.Ids
import com.yantja.app.core.model.Journal
import com.yantja.app.core.model.Location
import com.yantja.app.core.model.Tag
import com.yantja.app.testing.MutableClock
import com.yantja.app.testing.inMemoryDatabase
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RepositoryTest {
    private lateinit var database: YantjaDatabase
    private val clock = MutableClock()
    private lateinit var journals: JournalRepository
    private lateinit var entries: EntryRepository
    private lateinit var trash: TrashRepository

    @Before
    fun setUp() {
        database = inMemoryDatabase()
        journals = JournalRepository(database, clock)
        entries = EntryRepository(database, clock)
        trash = TrashRepository(database, clock)
    }

    @After
    fun tearDown() = database.close()

    @Test
    fun save_derivesPreviewLocalDateAndDraftFlag() = runTest {
        val journal = journals.create("Personal", 0)
        // 15:30 UTC on the 14th is 00:30 on the 15th in Tokyo: the entry belongs to the Tokyo date.
        val entry = entry(journal, body = "# Late\n\nNight **walk**", at = "2026-02-14T15:30:00Z", zone = "Asia/Tokyo")
        entries.save(entry)

        val row = database.entryDao().get(entry.id)!!
        assertEquals("Late Night walk", row.preview)
        assertEquals("2026-02-15", row.localDate)
        assertEquals(false, row.isDraft)

        entries.save(entry.copy(body = "   "))
        assertEquals(true, database.entryDao().get(entry.id)!!.isDraft)
    }

    @Test
    fun save_matchesTagsCaseInsensitively_andRoundTrips() = runTest {
        val journal = journals.create("Personal", 0)
        val first = entries.save(entry(journal).copy(tags = listOf(Tag("", "Travel"), Tag("", "food"))))
        val second = entries.save(entry(journal).copy(tags = listOf(Tag("", "travel"), Tag("", "  "))))

        assertEquals(2, entries.observeTags().first().size)
        assertEquals(first.tags.first { it.name == "Travel" }.id, second.tags.single().id)
        assertEquals(listOf("food", "Travel"), entries.get(first.id)!!.tags.map { it.name })

        entries.save(first.copy(tags = emptyList()))
        assertEquals(emptyList<Tag>(), entries.get(first.id)!!.tags)
    }

    @Test
    fun save_keepsFieldsTheModelDoesNotEdit() = runTest {
        val journal = journals.create("Imported", 0)
        val imported = entry(journal).copy(source = "dayone", extrasJson = """{"creationDevice":"iPhone"}""")
        entries.save(imported)
        entries.save(entries.get(imported.id)!!.copy(body = "edited"))

        val reloaded = entries.get(imported.id)!!
        assertEquals("dayone", reloaded.source)
        assertEquals("""{"creationDevice":"iPhone"}""", reloaded.extrasJson)
    }

    @Test
    fun timeline_isNewestFirst_hidesDraftsAndTrash_andFiltersByJournal() = runTest {
        val personal = journals.create("Personal", 0)
        val travel = journals.create("Travel", 0)
        val old = entries.save(entry(personal, body = "old", at = "2025-01-01T09:00:00Z"))
        val recent = entries.save(entry(travel, body = "recent", at = "2026-02-01T09:00:00Z"))
        val trashed = entries.save(entry(personal, body = "trashed", at = "2026-01-01T09:00:00Z"))
        entries.save(entry(personal, body = "", at = "2026-02-20T09:00:00Z"))
        entries.trash(trashed.id)

        assertEquals(listOf(recent.id, old.id), timelineIds(null))
        assertEquals(listOf(old.id), timelineIds(personal.id))
    }

    @Test
    fun reorder_storesTheNewOrder() = runTest {
        val a = journals.create("A", 0)
        val b = journals.create("B", 0)
        val c = journals.create("C", 0)

        journals.reorder(listOf(c.id, a.id))

        assertEquals(listOf("C", "A", "B"), journals.observeJournals().first().map { it.name })
    }

    @Test
    fun update_renamesAndRecolours() = runTest {
        val journal = journals.create("Old", 1)
        clock.advance(Duration.ofMinutes(1))
        journals.update(journal.id, "  New ", 2)

        val stored = journals.get(journal.id)!!
        assertEquals("New", stored.name)
        assertEquals(2, stored.color)
        assertEquals(clock.now, stored.modifiedAt)
    }

    @Test
    fun trashingJournal_takesItsEntries_andRestoreBringsBackOnlyThose() = runTest {
        val journal = journals.create("Trip", 0)
        val trashedEarlier = entries.save(entry(journal, body = "trashed earlier"))
        entries.trash(trashedEarlier.id)
        clock.advance(Duration.ofHours(1))
        val kept = entries.save(entry(journal, body = "kept"))

        clock.advance(Duration.ofHours(1))
        journals.trash(journal.id)

        assertEquals(emptyList<Journal>(), journals.observeJournals().first())
        assertEquals(listOf("Trip"), trash.observeJournals().first().map { it.name })
        // Entries that went with the journal are represented by it, not listed one by one.
        assertEquals(listOf(trashedEarlier.id), trash.observeEntries().first().map { it.id })

        journals.restore(journal.id)

        assertEquals(listOf(kept.id), timelineIds(null))
        assertEquals(listOf(trashedEarlier.id), trash.observeEntries().first().map { it.id })
    }

    @Test
    fun restoringEntry_restoresItsTrashedJournal() = runTest {
        val journal = journals.create("Trip", 0)
        val entry = entries.save(entry(journal, body = "hello"))
        entries.trash(entry.id)
        clock.advance(Duration.ofMinutes(5))
        journals.trash(journal.id)

        entries.restore(entry.id)

        assertEquals(listOf("Trip"), journals.observeJournals().first().map { it.name })
        assertEquals(listOf(entry.id), timelineIds(null))
    }

    @Test
    fun purgeExpired_deletesOnlyItemsOlderThanThirtyDays() = runTest {
        val journal = journals.create("Personal", 0)
        val expired = entries.save(entry(journal, body = "expired"))
        entries.trash(expired.id)
        clock.advance(Duration.ofDays(20))
        val recent = entries.save(entry(journal, body = "recent"))
        entries.trash(recent.id)
        clock.advance(Duration.ofDays(11))

        assertEquals(1, trash.purgeExpired())

        assertNull(database.entryDao().get(expired.id))
        assertEquals(listOf(recent.id), trash.observeEntries().first().map { it.id })
    }

    @Test
    fun empty_deletesEverythingInTrash_andNothingElse() = runTest {
        val personal = journals.create("Personal", 0)
        val doomed = journals.create("Doomed", 0)
        val kept = entries.save(entry(personal, body = "kept"))
        val trashed = entries.save(entry(personal, body = "trashed").copy(tags = listOf(Tag("", "x"))))
        entries.save(entry(doomed, body = "goes with journal"))
        entries.trash(trashed.id)
        journals.trash(doomed.id)

        trash.empty()

        assertTrue(trash.observeJournals().first().isEmpty())
        assertTrue(trash.observeEntries().first().isEmpty())
        assertEquals(listOf(kept.id), timelineIds(null))
        assertEquals(listOf("Personal"), journals.observeJournals().first().map { it.name })
    }

    @Test
    fun deleteDraft_neverDeletesAnEntryWithContent() = runTest {
        val journal = journals.create("Personal", 0)
        val draft = entries.save(entry(journal, body = ""))
        val written = entries.save(entry(journal, body = "words"))

        entries.deleteDraft(draft.id)
        entries.deleteDraft(written.id)

        assertNull(entries.get(draft.id))
        assertEquals("words", entries.get(written.id)!!.body)
    }

    @Test
    fun defaultJournal_createsOneOnlyWhenNoneExist() = runTest {
        val created = journals.defaultJournal("Journal")
        val again = journals.defaultJournal("Journal")

        assertEquals(created.id, again.id)
        assertEquals(1, journals.observeJournals().first().size)
    }

    private suspend fun timelineIds(journalId: String?): List<String> {
        val result = database.entryDao().timeline(journalId).load(
            PagingSource.LoadParams.Refresh(key = null, loadSize = 100, placeholdersEnabled = false),
        )
        return (result as PagingSource.LoadResult.Page<Int, EntrySummaryRow>).data.map { it.id }
    }

    @Test
    fun dayCounts_countsVisibleEntriesPerDayInTheMonth() = runTest {
        val personal = journals.create("Personal", 0)
        val work = journals.create("Work", 0)
        entries.save(entry(personal, at = "2026-03-01T01:00:00Z", zone = "UTC"))
        entries.save(entry(personal, at = "2026-03-01T05:00:00Z", zone = "UTC"))
        entries.save(entry(work, at = "2026-03-31T05:00:00Z", zone = "UTC"))
        entries.save(entry(personal, at = "2026-04-01T05:00:00Z", zone = "UTC"))
        entries.save(entry(personal, body = "", at = "2026-03-02T05:00:00Z", zone = "UTC"))
        val trashed = entries.save(entry(personal, at = "2026-03-03T05:00:00Z", zone = "UTC"))
        entries.trash(trashed.id)

        val march = YearMonth.of(2026, 3)
        assertEquals(
            mapOf(LocalDate.of(2026, 3, 1) to 2, LocalDate.of(2026, 3, 31) to 1),
            entries.dayCounts(march, journalId = null).first(),
        )
        assertEquals(mapOf(LocalDate.of(2026, 3, 31) to 1), entries.dayCounts(march, work.id).first())
    }

    @Test
    fun onDate_listsTheDaysEntriesOldestFirst() = runTest {
        val journal = journals.create("Personal", 0)
        val evening = entries.save(entry(journal, at = "2026-03-01T20:00:00Z", zone = "UTC"))
        val morning = entries.save(entry(journal, at = "2026-03-01T08:00:00Z", zone = "UTC"))
        entries.save(entry(journal, at = "2026-03-02T08:00:00Z", zone = "UTC"))

        assertEquals(
            listOf(morning.id, evening.id),
            entries.onDate(LocalDate.of(2026, 3, 1), null).first().map { it.id },
        )
    }

    @Test
    fun onThisDay_findsEarlierYearsMostRecentFirst() = runTest {
        val journal = journals.create("Personal", 0)
        val old = entries.save(entry(journal, at = "2019-06-15T08:00:00Z", zone = "UTC"))
        val recent = entries.save(entry(journal, at = "2025-06-15T08:00:00Z", zone = "UTC"))
        entries.save(entry(journal, at = "2026-06-15T08:00:00Z", zone = "UTC"))
        entries.save(entry(journal, at = "2025-06-16T08:00:00Z", zone = "UTC"))

        val found = entries.onThisDay(LocalDate.of(2026, 6, 15)).first()
        assertEquals(listOf(recent.id, old.id), found.map { it.id })
    }

    @Test
    fun locatedEntries_returnsOnlyVisibleEntriesWithCoordinates() = runTest {
        val journal = journals.create("Travel", 0)
        val here = Location(latitude = 48.2, longitude = 16.37, placeName = "Vienna")
        val located = entries.save(entry(journal).copy(location = here))
        entries.save(entry(journal).copy(location = Location(placeName = "Name only")))
        entries.save(entry(journal))
        entries.save(entry(journal, body = " ").copy(location = here))
        val trashed = entries.save(entry(journal).copy(location = here))
        entries.trash(trashed.id)

        assertEquals(listOf(EntryPoint(located.id, 48.2, 16.37)), entries.locatedEntries().first())
        assertEquals(here, entries.get(located.id)!!.location)
    }

    @Test
    fun summaries_returnsRequestedEntriesNewestFirst_acrossChunks() = runTest {
        val journal = journals.create("Travel", 0)
        val saved = (0 until 600).map { day ->
            entries.save(
                entry(
                    journal,
                    at = Instant.parse("2020-01-01T09:00:00Z").plus(Duration.ofDays(day.toLong())).toString(),
                ),
            )
        }
        val trashed = saved[5]
        entries.trash(trashed.id)

        val found = entries.summaries(saved.map { it.id } + "missing")

        assertEquals(599, found.size)
        assertEquals(saved.last().id, found.first().id)
        assertEquals(saved.first().id, found.last().id)
        assertTrue(found.none { it.id == trashed.id })
    }

    @Test
    fun onThisDayDates_includesLeapDayOnTheTwentyEighthOfNonLeapYears() {
        assertEquals(
            listOf(LocalDate.of(2025, 2, 28), LocalDate.of(2024, 2, 28), LocalDate.of(2024, 2, 29)),
            onThisDayDates(LocalDate.of(2026, 2, 28), firstYear = 2024),
        )
        // On a leap day, years without one are skipped rather than shifted.
        assertEquals(listOf(LocalDate.of(2024, 2, 29)), onThisDayDates(LocalDate.of(2028, 2, 29), firstYear = 2024))
        assertEquals(emptyList<LocalDate>(), onThisDayDates(LocalDate.of(2026, 1, 1), firstYear = 2026))
    }

    private fun entry(
        journal: Journal,
        body: String = "Some text",
        at: String = "2026-02-01T09:00:00Z",
        zone: String = "Australia/Adelaide",
    ) = Entry(
        id = Ids.newId(),
        journalId = journal.id,
        body = body,
        entryAt = Instant.parse(at),
        timeZone = ZoneId.of(zone),
        createdAt = clock.instant(),
        modifiedAt = clock.instant(),
    )
}
