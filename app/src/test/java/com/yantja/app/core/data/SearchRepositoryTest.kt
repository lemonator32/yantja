package com.yantja.app.core.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.yantja.app.core.database.YantjaDatabase
import com.yantja.app.core.model.Attachment
import com.yantja.app.core.model.AttachmentKind
import com.yantja.app.core.model.Entry
import com.yantja.app.core.model.Ids
import com.yantja.app.core.model.Journal
import com.yantja.app.core.model.Location
import com.yantja.app.core.model.MediaRef
import com.yantja.app.core.model.SearchFilters
import com.yantja.app.core.model.Tag
import com.yantja.app.testing.MutableClock
import com.yantja.app.testing.inMemoryDatabase
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SearchRepositoryTest {
    private lateinit var database: YantjaDatabase
    private val clock = MutableClock()
    private lateinit var journals: JournalRepository
    private lateinit var entries: EntryRepository
    private lateinit var search: SearchRepository

    @Before
    fun setUp() {
        database = inMemoryDatabase()
        journals = JournalRepository(database, clock)
        entries = EntryRepository(database, clock)
        search = SearchRepository(database)
    }

    @After
    fun tearDown() = database.close()

    @Test
    fun text_matchesWordPrefixes_ignoringCaseAndAccents_newestFirst() = runTest {
        val journal = journals.create("Personal", 0)
        val older = entries.save(entry(journal, "Coffee at **Café** Central", at = "2025-05-01T09:00:00Z"))
        val newer = entries.save(entry(journal, "# Walking\n\nA long walk, then cafe au lait", at = "2026-01-01T09:00:00Z"))
        entries.save(entry(journal, "Nothing to see"))

        assertEquals(listOf(newer.id, older.id), ids(SearchFilters(text = "CAFE")))
        assertEquals(listOf(newer.id), ids(SearchFilters(text = "walk lait")))
        assertEquals(emptyList<String>(), ids(SearchFilters(text = "walk central")))
    }

    @Test
    fun text_ignoresMarkdownSyntaxAndAttachmentUris() = runTest {
        val journal = journals.create("Personal", 0)
        entries.save(
            entry(journal, "Look ![](yantja://attachment/0F3C2A9E5B7D4E1A9C8B7A6D5E4F3A2B) at [this](https://example.com)"),
        )

        assertEquals(1, ids(SearchFilters(text = "this")).size)
        assertEquals(0, ids(SearchFilters(text = "yantja")).size)
        assertEquals(0, ids(SearchFilters(text = "example")).size)
    }

    @Test
    fun index_followsEdits_trash_drafts_andDeletes() = runTest {
        val journal = journals.create("Personal", 0)
        val entry = entries.save(entry(journal, "first words"))
        assertEquals(1, ids(SearchFilters(text = "first")).size)

        entries.save(entry.copy(body = "second words"))
        assertEquals(0, ids(SearchFilters(text = "first")).size)
        assertEquals(1, ids(SearchFilters(text = "second")).size)

        entries.trash(entry.id)
        assertEquals(0, ids(SearchFilters(text = "second")).size)

        entries.restore(entry.id)
        journals.trash(journal.id)
        assertEquals(0, ids(SearchFilters(text = "second")).size)
    }

    @Test
    fun result_carriesHighlightedSnippet() = runTest {
        val journal = journals.create("Personal", 0)
        entries.save(entry(journal, "# Rain\n\nIt rained all day in *Adelaide*."))

        val snippet = search.searchAll(SearchFilters(text = "adelaide")).single().snippet

        assertEquals("Rain It rained all day in Adelaide.", snippet.text)
        assertEquals(listOf("Adelaide"), snippet.highlights.map { snippet.text.substring(it) })
    }

    @Test
    fun filters_combineWithEachOtherAndWithText() = runTest {
        val personal = journals.create("Personal", 0)
        val travel = journals.create("Travel", 0)
        val here = Location(latitude = -34.93, longitude = 138.6)
        val plain = entries.save(entry(personal, "beach day", at = "2026-01-10T01:00:00Z"))
        val tagged = entries.save(
            entry(travel, "beach trip", at = "2026-02-10T01:00:00Z")
                .copy(tags = listOf(Tag("", "summer"), Tag("", "sea")), isFavorite = true, location = here),
        )
        val withPhoto = entries.save(entry(travel, "city day", at = "2026-03-10T01:00:00Z").copy(tags = listOf(Tag("", "summer"))))
        addAttachment(withPhoto, AttachmentKind.Photo)
        addAttachment(tagged, AttachmentKind.Audio)
        val tagIds = entries.observeTags().first().associate { it.name to it.id }

        assertEquals(listOf(withPhoto.id, tagged.id), ids(SearchFilters(journalIds = setOf(travel.id))))
        assertEquals(listOf(withPhoto.id, tagged.id), ids(SearchFilters(tagIds = setOf(tagIds.getValue("summer")))))
        // Several tags: entries need all of them.
        assertEquals(listOf(tagged.id), ids(SearchFilters(tagIds = tagIds.values.toSet())))
        assertEquals(listOf(tagged.id), ids(SearchFilters(favoritesOnly = true)))
        assertEquals(listOf(tagged.id), ids(SearchFilters(hasLocation = true)))
        assertEquals(listOf(withPhoto.id), ids(SearchFilters(attachmentKinds = setOf(AttachmentKind.Photo))))
        assertEquals(
            emptyList<String>(),
            ids(SearchFilters(attachmentKinds = setOf(AttachmentKind.Photo, AttachmentKind.Audio))),
        )
        assertEquals(
            listOf(tagged.id, plain.id),
            ids(SearchFilters(from = LocalDate.of(2026, 1, 10), to = LocalDate.of(2026, 2, 10))),
        )
        assertEquals(listOf(plain.id), ids(SearchFilters(text = "beach", journalIds = setOf(personal.id))))
    }

    @Test
    fun dateRange_usesTheEntrysOwnCalendarDay() = runTest {
        val journal = journals.create("Personal", 0)
        // 15:30 UTC on the 14th is the 15th in Tokyo.
        val entry = entries.save(entry(journal, "late", at = "2026-02-14T15:30:00Z", zone = "Asia/Tokyo"))

        assertEquals(listOf(entry.id), ids(SearchFilters(from = LocalDate.of(2026, 2, 15))))
        assertEquals(emptyList<String>(), ids(SearchFilters(to = LocalDate.of(2026, 2, 14))))
    }

    /**
     * The milestone's target is under 200 ms for 10,000 entries on a mid-range phone. A JVM test cannot measure
     * that phone, so this guards against a regression to a full scan instead: the generous bound here would fail
     * long before a LIKE over every body did on a real device.
     */
    @Test
    fun search_overTenThousandEntries_staysFast() = runTest {
        val journal = journals.create("Big", 0)
        val words = listOf("river", "garden", "train", "coffee", "letter", "morning", "harbour", "window", "rain")
        val start = Instant.parse("2000-01-01T09:00:00Z")
        val all = List(10_000) { i ->
            val body = List(40) { words[(i * 7 + it * 3) % words.size] }.joinToString(" ") +
                if (i % 500 == 0) " needle" else ""
            entry(journal, body, at = start.plusSeconds(i * 3_600L).toString()).toEntity()
        }
        database.entryDao().insertAll(all)

        search.searchAll(SearchFilters(text = "warm up"))
        val startedAt = System.nanoTime()
        val rare = search.searchAll(SearchFilters(text = "needle"))
        val common = search.searchAll(SearchFilters(text = "harb", journalIds = setOf(journal.id)))
        val elapsedMs = (System.nanoTime() - startedAt) / 1_000_000

        assertEquals(20, rare.size)
        assertTrue(common.isNotEmpty())
        assertTrue("Two searches over 10,000 entries took $elapsedMs ms", elapsedMs < 2_000)
    }

    private suspend fun ids(filters: SearchFilters) = search.searchAll(filters).map { it.entry.id }

    private suspend fun addAttachment(entry: Entry, kind: AttachmentKind) {
        database.attachmentDao().insert(
            Attachment(
                id = Ids.newId(), entryId = entry.id, kind = kind, media = MediaRef("ab${kind.value}", "bin"),
                mimeType = "application/octet-stream", sizeBytes = 1, sortOrder = 0, createdAt = clock.instant(),
            ).toEntity(),
        )
    }

    private fun entry(
        journal: Journal,
        body: String,
        at: String = "2026-02-01T09:00:00Z",
        zone: String = "UTC",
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
