package com.yantja.app.core.database

import androidx.room.Database
import androidx.room.RoomDatabase

/**
 * The app's single database. Schema: docs/DATA_MODEL.md.
 *
 * Version 1 shipped with M1; version 2 (M2) adds attachments. Every schema change needs a version bump, a
 * Migration in Migrations.kt and a migration test; destructive fallback is never enabled.
 */
@Database(
    entities = [
        JournalEntity::class,
        EntryEntity::class,
        TagEntity::class,
        EntryTagCrossRef::class,
        AttachmentEntity::class,
    ],
    version = 2,
    exportSchema = true,
)
abstract class YantjaDatabase : RoomDatabase() {
    abstract fun journalDao(): JournalDao

    abstract fun entryDao(): EntryDao

    abstract fun tagDao(): TagDao

    abstract fun attachmentDao(): AttachmentDao

    companion object {
        const val NAME = "yantja.db"
    }
}
