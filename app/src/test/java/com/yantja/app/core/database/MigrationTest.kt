package com.yantja.app.core.database

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Builds a database exactly as each exported schema in `app/schemas` describes it, fills it, then opens it with
 * the current Room database. Room validates the migrated schema against the current entities and fails the open
 * if they differ, so this catches a migration that leaves out a column, an index or a foreign key.
 */
@RunWith(AndroidJUnit4::class)
class MigrationTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val name = "migration-test.db"

    @After
    fun tearDown() {
        context.deleteDatabase(name)
    }

    @Test
    fun migrate1To2_keepsEntries_andAddsAttachments() = runBlocking {
        createFromSchema(version = 1) { db ->
            db.execSQL(
                "INSERT INTO journal (id, name, color, sortOrder, createdAt, modifiedAt) " +
                    "VALUES ('J1', 'Journal', 0, 0, 1, 1)",
            )
            db.execSQL(
                "INSERT INTO entry (id, journalId, body, preview, entryAt, timeZone, isAllDay, localDate, " +
                    "isFavorite, isPinned, isDraft, createdAt, modifiedAt) " +
                    "VALUES ('E1', 'J1', '# Kept', 'Kept', 1, 'UTC', 0, '1970-01-01', 0, 0, 0, 1, 1)",
            )
        }

        val database = Room.databaseBuilder(context, YantjaDatabase::class.java, name)
            .addMigrations(*ALL_MIGRATIONS)
            .allowMainThreadQueries()
            .build()
        try {
            assertEquals("# Kept", database.entryDao().get("E1")?.body)
            database.attachmentDao().insert(
                AttachmentEntity(
                    id = "A1", entryId = "E1", kind = "photo", sha256 = "ab", extension = "jpg",
                    mimeType = "image/jpeg", sizeBytes = 1, width = null, height = null, durationMs = null,
                    sortOrder = 0, capturedAt = null, latitude = null, longitude = null, sourceId = null,
                    sourceMd5 = null, extrasJson = null, createdAt = 1,
                ),
            )
            assertNotNull(database.attachmentDao().get("A1"))
        } finally {
            database.close()
        }
    }

    @Test
    fun migrate2To3_keepsAttachments_andAddsImportSessions() = runBlocking {
        createFromSchema(version = 2) { db ->
            db.execSQL(
                "INSERT INTO journal (id, name, color, sortOrder, createdAt, modifiedAt) " +
                    "VALUES ('J1', 'Journal', 0, 0, 1, 1)",
            )
            db.execSQL(
                "INSERT INTO entry (id, journalId, body, preview, entryAt, timeZone, isAllDay, localDate, " +
                    "isFavorite, isPinned, isDraft, createdAt, modifiedAt) " +
                    "VALUES ('E1', 'J1', 'x', 'x', 1, 'UTC', 0, '1970-01-01', 0, 0, 0, 1, 1)",
            )
            db.execSQL(
                "INSERT INTO attachment (id, entryId, kind, sha256, extension, mimeType, sizeBytes, sortOrder, " +
                    "sourceMd5, createdAt) VALUES ('A1', 'E1', 'photo', NULL, 'jpeg', 'image/jpeg', 0, 0, 'abc', 1)",
            )
        }

        val database = Room.databaseBuilder(context, YantjaDatabase::class.java, name)
            .addMigrations(*ALL_MIGRATIONS)
            .allowMainThreadQueries()
            .build()
        try {
            assertEquals("A1", database.attachmentDao().missingWithMd5("abc").single().id)
            database.importSessionDao().upsert(
                ImportSessionEntity(
                    id = "S1", source = "dayone", fileName = "export.zip", startedAt = 1, finishedAt = null,
                    status = "running", entriesCreated = 0, entriesUpdated = 0, entriesSkipped = 0,
                    entriesSkippedTrashed = 0, mediaImported = 0, mediaMissing = 0, warningsJson = "[]",
                ),
            )
            database.importSessionDao().markRunningInterrupted()
            assertEquals("interrupted", database.importSessionDao().get("S1")?.status)
        } finally {
            database.close()
        }
    }

    @Test
    fun migrate3To4_fillsSearchText_andIndexesExistingEntries() = runBlocking {
        createFromSchema(version = 3) { db ->
            db.execSQL(
                "INSERT INTO journal (id, name, color, sortOrder, createdAt, modifiedAt) " +
                    "VALUES ('J1', 'Journal', 0, 0, 1, 1)",
            )
            db.execSQL(
                "INSERT INTO entry (id, journalId, body, preview, entryAt, timeZone, isAllDay, localDate, " +
                    "isFavorite, isPinned, isDraft, createdAt, modifiedAt) " +
                    "VALUES ('E1', 'J1', '# Café\n\n![](yantja://attachment/AB) **Morning** walk', 'x', 1, 'UTC', 0, " +
                    "'1970-01-01', 0, 0, 0, 1, 1)",
            )
        }

        val database = Room.databaseBuilder(context, YantjaDatabase::class.java, name)
            .addMigrations(*ALL_MIGRATIONS)
            .allowMainThreadQueries()
            .build()
        try {
            assertEquals("Café Morning walk", database.entryDao().get("E1")?.searchText)
            val search = com.yantja.app.core.data.SearchRepository(database)
            val filters = com.yantja.app.core.model.SearchFilters(text = "cafe morn")
            assertEquals(listOf("E1"), search.searchAll(filters).map { it.entry.id })

            // The triggers keep the index in step with later writes.
            database.openHelper.writableDatabase.execSQL("UPDATE entry SET searchText = 'evening' WHERE id = 'E1'")
            assertEquals(emptyList<String>(), search.searchAll(filters).map { it.entry.id })
        } finally {
            database.close()
        }
    }

    private fun createFromSchema(version: Int, fill: (SQLiteDatabase) -> Unit) {
        val schemaFile = File("schemas/${YantjaDatabase::class.java.name}/$version.json")
        val schema = Json.parseToJsonElement(schemaFile.readText()).jsonObject["database"]!!.jsonObject
        check(schema["version"]!!.jsonPrimitive.int == version)
        context.deleteDatabase(name)
        val db = SQLiteDatabase.openOrCreateDatabase(context.getDatabasePath(name).apply { parentFile?.mkdirs() }, null)
        try {
            for (entity in schema["entities"]!!.jsonArray.map { it.jsonObject }) {
                val table = entity.string("tableName")
                db.execSQL(entity.string("createSql").replace("\${TABLE_NAME}", table))
                entity["indices"]?.jsonArray?.forEach {
                    db.execSQL(it.jsonObject.string("createSql").replace("\${TABLE_NAME}", table))
                }
            }
            schema["setupQueries"]!!.jsonArray.forEach { db.execSQL(it.jsonPrimitive.content) }
            db.version = version
            fill(db)
        } finally {
            db.close()
        }
    }

    private fun JsonObject.string(key: String) = this[key]!!.jsonPrimitive.content
}
