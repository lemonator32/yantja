package com.yantja.app.core.database

import androidx.room.Entity
import androidx.room.PrimaryKey

/** The `journal` table from docs/DATA_MODEL.md. */
@Entity(tableName = "journal")
data class JournalEntity(
    /** UUID as 32 uppercase hex characters, no hyphens. */
    @PrimaryKey val id: String,
    val name: String,
    /** ARGB. */
    val color: Int,
    val sortOrder: Int,
    /** UTC epoch milliseconds. */
    val createdAt: Long,
    val modifiedAt: Long,
    val deletedAt: Long? = null,
)
