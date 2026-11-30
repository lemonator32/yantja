package com.yantja.app.core.database

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.cash.turbine.test
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class JournalDaoTest {
    private lateinit var database: YantjaDatabase
    private lateinit var dao: JournalDao

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, YantjaDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        dao = database.journalDao()
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun observeActive_ordersBySortOrderAndHidesTrashed() = runTest {
        dao.observeActive().test {
            assertEquals(emptyList<JournalEntity>(), awaitItem())

            val travel = journal("A".repeat(32), "Travel", sortOrder = 1)
            val personal = journal("B".repeat(32), "Personal", sortOrder = 0)
            dao.upsert(travel)
            awaitItem()
            dao.upsert(personal)
            assertEquals(listOf(personal, travel), awaitItem())

            dao.upsert(travel.copy(deletedAt = 2_000L))
            assertEquals(listOf(personal), awaitItem())
        }
    }

    private fun journal(id: String, name: String, sortOrder: Int) = JournalEntity(
        id = id,
        name = name,
        color = 0xFF6B4F2A.toInt(),
        sortOrder = sortOrder,
        createdAt = 1_000L,
        modifiedAt = 1_000L,
    )
}
