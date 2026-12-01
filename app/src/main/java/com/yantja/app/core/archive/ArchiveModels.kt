package com.yantja.app.core.archive

import com.yantja.app.core.database.AttachmentEntity
import com.yantja.app.core.database.EntryEntity
import com.yantja.app.core.database.JournalEntity
import com.yantja.app.core.database.TagEntity
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The Yantja archive format (docs/EXPORT_AND_BACKUP.md, "Yantja archive"). These classes are the format, kept apart
 * from the Room entities so that a schema change is a deliberate format change, never an accident.
 *
 * ```
 * manifest.json            always the first file
 * journals.json
 * tags.json
 * templates.json
 * entries/<journalId>.jsonl
 * media/<sha256>.<ext>     absent from a backup's metadata archive, whose media sits in the folder beside it
 * ```
 */
object YantjaArchiveFormat {
    const val FORMAT = "yantja-archive"

    /** Bumped on any change an older reader would get wrong. Readers refuse newer versions. */
    const val VERSION = 1

    const val MANIFEST = "manifest.json"
    const val JOURNALS = "journals.json"
    const val TAGS = "tags.json"
    const val TEMPLATES = "templates.json"
    const val ENTRIES_DIR = "entries/"
    const val MEDIA_DIR = "media/"
    const val EXTENSION = ".yantja.zip"

    /** Nulls are left out, so the files stay small; on reading, an absent field is null. */
    val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        encodeDefaults = true
    }

    /** `media/<sha256>.<ext>`, or null for any other name. */
    private val mediaName = Regex("""^[0-9a-f]{64}\.[a-z0-9]{1,10}$""")

    private val sha256Pattern = Regex("""^[0-9a-f]{64}$""")

    fun isSha256(text: String) = sha256Pattern.matches(text)

    fun mediaPath(sha256: String, extension: String) = "$MEDIA_DIR$sha256.$extension"

    /** The hash and extension of a media file's name (without its folder), or null if it is not one. */
    fun parseMediaName(name: String): Pair<String, String>? =
        name.takeIf { mediaName.matches(it) }?.let { it.substringBefore('.') to it.substringAfter('.') }
}

@Serializable
data class ArchiveManifest(
    val format: String = YantjaArchiveFormat.FORMAT,
    val formatVersion: Int = YantjaArchiveFormat.VERSION,
    val appVersion: String? = null,
    /** UTC epoch milliseconds. */
    val createdAt: Long = 0,
    /** False for a backup's metadata archive: its media lives in the backup folder's shared `media/`. */
    val mediaIncluded: Boolean = true,
    /** Whether the archive is a full backup, or a chosen part of the journal. */
    val complete: Boolean = true,
    val journals: Int = 0,
    val entries: Int = 0,
    val tags: Int = 0,
    /** Entry counts by journal ID, for the import preview. */
    val entriesByJournal: Map<String, Int> = emptyMap(),
)

@Serializable
data class ArchiveJournal(
    val id: String,
    val name: String,
    val color: Int,
    val sortOrder: Int,
    val createdAt: Long,
    val modifiedAt: Long,
    val deletedAt: Long? = null,
)

@Serializable
data class ArchiveTag(val id: String, val name: String)

/** One line of `entries/<journalId>.jsonl`: every column of `entry`, its tags and its attachments. */
@Serializable
data class ArchiveEntry(
    val id: String,
    val journalId: String,
    val body: String,
    val entryAt: Long,
    val timeZone: String,
    val isAllDay: Boolean = false,
    val localDate: String,
    val isFavorite: Boolean = false,
    val isPinned: Boolean = false,
    val isDraft: Boolean = false,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val placeName: String? = null,
    val locality: String? = null,
    val adminArea: String? = null,
    val country: String? = null,
    val weatherJson: String? = null,
    val source: String? = null,
    val extrasJson: String? = null,
    val createdAt: Long,
    val modifiedAt: Long,
    val deletedAt: Long? = null,
    /** With names, so that an entry line is complete without `tags.json`. */
    val tags: List<ArchiveTag> = emptyList(),
    val attachments: List<ArchiveAttachment> = emptyList(),
)

@Serializable
data class ArchiveAttachment(
    val id: String,
    val kind: String,
    val sha256: String? = null,
    val extension: String,
    val mimeType: String,
    val sizeBytes: Long = 0,
    val width: Int? = null,
    val height: Int? = null,
    val durationMs: Long? = null,
    val sortOrder: Int = 0,
    val capturedAt: Long? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val sourceId: String? = null,
    val sourceMd5: String? = null,
    val extrasJson: String? = null,
    val createdAt: Long,
)

internal fun JournalEntity.toArchive() = ArchiveJournal(id, name, color, sortOrder, createdAt, modifiedAt, deletedAt)

internal fun ArchiveJournal.toEntity() = JournalEntity(id, name, color, sortOrder, createdAt, modifiedAt, deletedAt)

internal fun TagEntity.toArchive() = ArchiveTag(id, name)

internal fun EntryEntity.toArchive(tags: List<TagEntity>, attachments: List<AttachmentEntity>) = ArchiveEntry(
    id = id, journalId = journalId, body = body, entryAt = entryAt, timeZone = timeZone, isAllDay = isAllDay,
    localDate = localDate, isFavorite = isFavorite, isPinned = isPinned, isDraft = isDraft, latitude = latitude,
    longitude = longitude, placeName = placeName, locality = locality, adminArea = adminArea, country = country,
    weatherJson = weatherJson, source = source, extrasJson = extrasJson, createdAt = createdAt,
    modifiedAt = modifiedAt, deletedAt = deletedAt,
    tags = tags.map { it.toArchive() },
    attachments = attachments.map { it.toArchive() },
)

/** [preview] and [searchText] are derived from the body here, as on every save, rather than trusted from the file. */
internal fun ArchiveEntry.toEntity(preview: String, searchText: String) = EntryEntity(
    id = id, journalId = journalId, body = body, preview = preview, searchText = searchText, entryAt = entryAt,
    timeZone = timeZone, isAllDay = isAllDay, localDate = localDate, isFavorite = isFavorite, isPinned = isPinned,
    isDraft = isDraft, latitude = latitude, longitude = longitude, placeName = placeName, locality = locality,
    adminArea = adminArea, country = country, weatherJson = weatherJson, source = source, extrasJson = extrasJson,
    createdAt = createdAt, modifiedAt = modifiedAt, deletedAt = deletedAt,
)

internal fun AttachmentEntity.toArchive() = ArchiveAttachment(
    id = id, kind = kind, sha256 = sha256, extension = extension, mimeType = mimeType, sizeBytes = sizeBytes,
    width = width, height = height, durationMs = durationMs, sortOrder = sortOrder, capturedAt = capturedAt,
    latitude = latitude, longitude = longitude, sourceId = sourceId, sourceMd5 = sourceMd5,
    extrasJson = extrasJson, createdAt = createdAt,
)

internal fun ArchiveAttachment.toEntity(entryId: String) = AttachmentEntity(
    id = id, entryId = entryId, kind = kind, sha256 = sha256, extension = extension, mimeType = mimeType,
    sizeBytes = sizeBytes, width = width, height = height, durationMs = durationMs, sortOrder = sortOrder,
    capturedAt = capturedAt, latitude = latitude, longitude = longitude, sourceId = sourceId,
    sourceMd5 = sourceMd5, extrasJson = extrasJson, createdAt = createdAt,
)
