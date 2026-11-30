package com.yantja.app.core.data

import androidx.room.withTransaction
import com.yantja.app.core.database.EntryTagCrossRef
import com.yantja.app.core.database.TagEntity
import com.yantja.app.core.database.YantjaDatabase
import com.yantja.app.core.model.Entry
import com.yantja.app.core.model.Ids
import com.yantja.app.core.model.JournalColors
import java.time.Clock
import java.time.Duration
import java.time.ZoneId
import javax.inject.Inject
import kotlin.random.Random

/**
 * Debug-only: fills the database with generated entries spread over several years, so the timeline (and later
 * the calendar and search) can be exercised without importing a real journal. Never writes real data.
 */
class SampleData @Inject constructor(
    private val database: YantjaDatabase,
    private val journals: JournalRepository,
    private val clock: Clock,
) {
    suspend fun generate(count: Int = 1_000, years: Int = 5, seed: Int = 42) {
        val random = Random(seed)
        val journalIds = SAMPLE_JOURNALS.mapIndexed { index, name ->
            journals.create(name, JournalColors.palette[(index * 3) % JournalColors.palette.size]).id
        }
        val tags = SAMPLE_TAGS.map { TagEntity(Ids.newId(), it) }
        val now = clock.instant()
        val span = Duration.ofDays(365L * years).seconds

        val entries = List(count) {
            val entryAt = now.minusSeconds(random.nextLong(span))
            Entry(
                id = Ids.newId(),
                journalId = journalIds.random(random),
                body = sampleBody(random),
                entryAt = entryAt,
                timeZone = ZoneId.of(SAMPLE_ZONES.random(random)),
                createdAt = entryAt,
                modifiedAt = entryAt,
                isFavorite = random.nextInt(10) == 0,
            )
        }

        database.withTransaction {
            val tagDao = database.tagDao()
            tags.forEach { tag -> if (tagDao.findByName(tag.name) == null) tagDao.insert(tag) }
            val storedTags = tags.mapNotNull { tagDao.findByName(it.name) }
            database.entryDao().insertAll(entries.map { it.toEntity() })
            tagDao.insertEntryTags(
                entries.flatMap { entry ->
                    storedTags.shuffled(random).take(random.nextInt(3)).map { EntryTagCrossRef(entry.id, it.id) }
                },
            )
        }
    }

    private fun sampleBody(random: Random): String {
        val title = if (random.nextBoolean()) "# ${SAMPLE_TITLES.random(random)}\n\n" else ""
        val paragraphs = List(1 + random.nextInt(3)) {
            List(2 + random.nextInt(4)) { SAMPLE_SENTENCES.random(random) }.joinToString(" ")
        }
        return title + paragraphs.joinToString("\n\n")
    }

    private companion object {
        val SAMPLE_JOURNALS = listOf("Sample: Daily", "Sample: Travel", "Sample: Work")
        val SAMPLE_TAGS = listOf("sample", "family", "walk", "reading", "food", "idea")
        val SAMPLE_ZONES = listOf("Australia/Adelaide", "Australia/Sydney", "Asia/Tokyo", "Europe/London", "UTC")
        val SAMPLE_TITLES = listOf("A quiet morning", "On the road", "Notes from the week", "Rain again", "Small wins")
        val SAMPLE_SENTENCES = listOf(
            "The light came in low over the hills.",
            "We walked further than planned and did not mind.",
            "**Coffee** at the usual place, the window seat free for once.",
            "Finished the chapter I had been putting off.",
            "Too much to do, and somehow most of it got done.",
            "A long call with an old friend.",
            "The garden needs work; the lemon tree is flowering anyway.",
            "Tried a new recipe. *Mostly* a success.",
            "Wrote three pages before anyone else was up.",
            "The train was late, so I read.",
        )
    }
}
