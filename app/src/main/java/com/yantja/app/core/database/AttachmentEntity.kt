package com.yantja.app.core.database

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * The `attachment` table from docs/DATA_MODEL.md. Added in database version 2; version 3 indexes `sourceMd5`,
 * which an import looks up once per media file.
 */
@Entity(
    tableName = "attachment",
    foreignKeys = [
        ForeignKey(
            entity = EntryEntity::class,
            parentColumns = ["id"],
            childColumns = ["entryId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("entryId"), Index("sha256"), Index("sourceMd5")],
)
data class AttachmentEntity(
    @PrimaryKey val id: String,
    val entryId: String,
    /** `photo`, `video`, `audio` or `pdf`. */
    val kind: String,
    /** Content hash and file name; null when the file is missing. */
    val sha256: String?,
    val extension: String,
    val mimeType: String,
    val sizeBytes: Long,
    val width: Int?,
    val height: Int?,
    val durationMs: Long?,
    val sortOrder: Int,
    val capturedAt: Long?,
    val latitude: Double?,
    val longitude: Double?,
    val sourceId: String?,
    val sourceMd5: String?,
    val extrasJson: String?,
    val createdAt: Long,
)
