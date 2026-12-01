package com.yantja.app.core.database

import androidx.room.Database
import androidx.room.RoomDatabase

/**
 * The app's single database. Schema: docs/DATA_MODEL.md.
 *
 * Version 1 shipped with M1; version 2 (M2) adds attachments; version 3 (M3) adds import sessions; version 4 (M6)
 * adds full-text search (`entry.searchText` and `entry_fts`). Every schema
 * change needs a version bump, a Migration in Migrations.kt and a migration test; destructive fallback is never
 * enabled.
 */
@Database(
    entities = [
        JournalEntity::class,
        EntryEntity::class,
        EntryFtsEntity::class,
        TagEntity::class,
        EntryTagCrossRef::class,
        AttachmentEntity::class,
        ImportSessionEntity::class,
    ],
    version = 4,
    exportSchema = true,
)
abstract class YantjaDatabase : RoomDatabase() {
    abstract fun journalDao(): JournalDao

    abstract fun entryDao(): EntryDao

    abstract fun tagDao(): TagDao

    abstract fun attachmentDao(): AttachmentDao

    abstract fun importSessionDao(): ImportSessionDao

    abstract fun exportDao(): ExportDao

    companion object {
        const val NAME = "yantja.db"
    }
}
