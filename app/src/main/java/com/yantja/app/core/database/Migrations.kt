package com.yantja.app.core.database

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.yantja.app.core.markdown.MarkdownText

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

/**
 * Version 4 (M6): full-text search. Adds `entry.searchText`, fills it from each body, and creates the `entry_fts`
 * index with the triggers Room uses to keep an external-content FTS table in step with its content table.
 */
val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `entry` ADD COLUMN `searchText` TEXT NOT NULL DEFAULT ''")
        db.compileStatement("UPDATE `entry` SET `searchText` = ? WHERE `rowid` = ?").use { update ->
            db.query("SELECT `rowid`, `body` FROM `entry`").use { cursor ->
                while (cursor.moveToNext()) {
                    update.bindString(1, MarkdownText.plainText(cursor.getString(1)))
                    update.bindLong(2, cursor.getLong(0))
                    update.executeUpdateDelete()
                    update.clearBindings()
                }
            }
        }
        db.execSQL(
            "CREATE VIRTUAL TABLE IF NOT EXISTS `entry_fts` USING FTS4(`searchText` TEXT NOT NULL, " +
                "tokenize=unicode61, content=`entry`)",
        )
        db.execSQL("INSERT INTO `entry_fts`(`entry_fts`) VALUES('rebuild')")
        FTS_TRIGGERS.forEach(db::execSQL)
    }
}

/** The content-sync triggers Room generates for `entry_fts`; they must match the exported schema exactly. */
private val FTS_TRIGGERS = listOf(
    "CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_entry_fts_BEFORE_UPDATE BEFORE UPDATE ON `entry` " +
        "BEGIN DELETE FROM `entry_fts` WHERE `docid`=OLD.`rowid`; END",
    "CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_entry_fts_BEFORE_DELETE BEFORE DELETE ON `entry` " +
        "BEGIN DELETE FROM `entry_fts` WHERE `docid`=OLD.`rowid`; END",
    "CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_entry_fts_AFTER_UPDATE AFTER UPDATE ON `entry` " +
        "BEGIN INSERT INTO `entry_fts`(`docid`, `searchText`) VALUES (NEW.`rowid`, NEW.`searchText`); END",
    "CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_entry_fts_AFTER_INSERT AFTER INSERT ON `entry` " +
        "BEGIN INSERT INTO `entry_fts`(`docid`, `searchText`) VALUES (NEW.`rowid`, NEW.`searchText`); END",
)

/** Every migration, in order. The database builder and the migration test share this list. */
val ALL_MIGRATIONS = arrayOf(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
