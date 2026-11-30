package com.yantja.app.core.database

import androidx.room.Database
import androidx.room.RoomDatabase

/**
 * The app's single database. Schema: docs/DATA_MODEL.md.
 *
 * Version 1 has not shipped yet, so M1 may still add its tables to version 1. Once a build is
 * released, every schema change needs a version bump, a Migration and a migration test.
 */
@Database(
    entities = [JournalEntity::class],
    version = 1,
    exportSchema = true,
)
abstract class YantjaDatabase : RoomDatabase() {
    abstract fun journalDao(): JournalDao

    companion object {
        const val NAME = "yantja.db"
    }
}
