package com.yantja.app.core.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.yantja.app.core.database.YantjaDatabase
import com.yantja.app.core.model.Entry
import com.yantja.app.core.model.Ids
import com.yantja.app.core.model.Journal
import com.yantja.app.core.model.Tag
import com.yantja.app.testing.MutableClock
import com.yantja.app.testing.inMemoryDatabase
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TagRepositoryTest {
    private lateinit var database: YantjaDatabase
    private val clock = MutableClock()
    private lateinit var journals: JournalRepository
    private lateinit var entries: EntryRepository
    private lateinit var tags: TagRepository
    private lateinit var journal: Journal

    @Before
    fun setUp() = runTest {
        database = inMemoryDatabase()
        journals = JournalRepository(database, clock)
        entries = EntryRepository(database, clock)
        tags = TagRepository(database, clock)
        journal = journals.create("Personal", 0)
    }

    @After
    fun tearDown() = database.close()

    @Test
    fun counts_includeOnlyVisibleEntries() = runTest {
        entries.save(entry("Travel", "Food"))
        entries.save(entry("travel"))
        entries.save(entry("Food").copy(body = ""))
        entries.trash(entries.save(entry("Food")).id)
        entries.save(entry("Unused")).let { entries.save(it.copy(tags = emptyList())) }

        assertEquals(mapOf("Food" to 1, "Travel" to 2, "Unused" to 0), counts())
    }

    @Test
    fun rename_changesTheName_andStampsItsEntries() = runTest {
        val entry = entries.save(entry("travel"))
        clock.advance(Duration.ofMinutes(1))
        val id = tagId("travel")

        val renamed = tags.rename(id, "  Travel  ")

        assertEquals(Tag(id, "Travel"), renamed)
        assertEquals(listOf("Travel"), entries.get(entry.id)!!.tags.map { it.name })
        assertEquals(clock.now, entries.get(entry.id)!!.modifiedAt)
    }

    @Test
    fun rename_toAnExistingName_mergesIntoThatTag() = runTest {
        val both = entries.save(entry("trip", "Travel"))
        val onlyTrip = entries.save(entry("trip"))
        val travelId = tagId("Travel")

        val result = tags.rename(tagId("trip"), "TRAVEL")

        assertEquals(Tag(travelId, "Travel"), result)
        assertEquals(mapOf("Travel" to 2), counts())
        assertEquals(listOf("Travel"), entries.get(both.id)!!.tags.map { it.name })
        assertEquals(listOf("Travel"), entries.get(onlyTrip.id)!!.tags.map { it.name })
    }

    @Test
    fun rename_toBlank_doesNothing() = runTest {
        entries.save(entry("travel"))

        assertNull(tags.rename(tagId("travel"), "   "))
        assertEquals(mapOf("travel" to 1), counts())
    }

    @Test
    fun merge_movesEntriesAndRemovesSources() = runTest {
        val a = entries.save(entry("hike"))
        val b = entries.save(entry("walk", "outdoors"))
        val c = entries.save(entry("walk", "hike"))

        tags.merge(listOf(tagId("hike"), tagId("walk")), tagId("outdoors"))

        assertEquals(mapOf("outdoors" to 3), counts())
        listOf(a, b, c).forEach { assertEquals(listOf("outdoors"), entries.get(it.id)!!.tags.map { t -> t.name }) }
    }

    private suspend fun counts() = tags.observeWithCounts().first().associate { it.tag.name to it.count }

    private suspend fun tagId(name: String) = entries.observeTags().first().single { it.name == name }.id

    private fun entry(vararg tagNames: String) = Entry(
        id = Ids.newId(),
        journalId = journal.id,
        body = "Some text",
        entryAt = Instant.parse("2026-02-01T09:00:00Z"),
        timeZone = ZoneId.of("UTC"),
        createdAt = clock.instant(),
        modifiedAt = clock.instant(),
        tags = tagNames.map { Tag("", it) },
    )
}
