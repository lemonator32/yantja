package com.yantja.app.core.database

import androidx.room.Database
import androidx.room.RoomDatabase

/**
 * The app's single database. Schema: docs/DATA_MODEL.md.
 *
 * Version 1 ships with M1. From here on every schema change needs a version bump, a Migration and a
 * migration test; destructive fallback is never enabled.
 */
@Database(
    entities = [JournalEntity::class, EntryEntity::class, TagEntity::class, EntryTagCrossRef::class],
    version = 1,
    exportSchema = true,
)
abstract class YantjaDatabase : RoomDatabase() {
    abstract fun journalDao(): JournalDao

    abstract fun entryDao(): EntryDao

    abstract fun tagDao(): TagDao

    companion object {
        const val NAME = "yantja.db"
    }
}
