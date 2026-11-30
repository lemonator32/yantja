package com.yantja.app.core.database

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/** Version 2 (M2): the `attachment` table. */
val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `attachment` (`id` TEXT NOT NULL, `entryId` TEXT NOT NULL, " +
                "`kind` TEXT NOT NULL, `sha256` TEXT, `extension` TEXT NOT NULL, `mimeType` TEXT NOT NULL, " +
                "`sizeBytes` INTEGER NOT NULL, `width` INTEGER, `height` INTEGER, `durationMs` INTEGER, " +
                "`sortOrder` INTEGER NOT NULL, `capturedAt` INTEGER, `latitude` REAL, `longitude` REAL, " +
                "`sourceId` TEXT, `sourceMd5` TEXT, `extrasJson` TEXT, `createdAt` INTEGER NOT NULL, " +
                "PRIMARY KEY(`id`), FOREIGN KEY(`entryId`) REFERENCES `entry`(`id`) " +
                "ON UPDATE NO ACTION ON DELETE CASCADE )",
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_attachment_entryId` ON `attachment` (`entryId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_attachment_sha256` ON `attachment` (`sha256`)")
    }
}

/** Version 3 (M3): the `import_session` table, and an index for matching imported media files to attachments. */
val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `import_session` (`id` TEXT NOT NULL, `source` TEXT NOT NULL, " +
                "`fileName` TEXT, `startedAt` INTEGER NOT NULL, `finishedAt` INTEGER, `status` TEXT NOT NULL, " +
                "`entriesCreated` INTEGER NOT NULL, `entriesUpdated` INTEGER NOT NULL, " +
                "`entriesSkipped` INTEGER NOT NULL, `entriesSkippedTrashed` INTEGER NOT NULL, " +
                "`mediaImported` INTEGER NOT NULL, `mediaMissing` INTEGER NOT NULL, " +
                "`warningsJson` TEXT NOT NULL, PRIMARY KEY(`id`))",
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_attachment_sourceMd5` ON `attachment` (`sourceMd5`)")
    }
}

/** Every migration, in order. The database builder and the migration test share this list. */
val ALL_MIGRATIONS = arrayOf(MIGRATION_1_2, MIGRATION_2_3)
