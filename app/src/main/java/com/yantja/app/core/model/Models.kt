package com.yantja.app.core.model

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import java.util.UUID

/** IDs are UUIDs as 32 uppercase hex characters without hyphens (docs/DATA_MODEL.md). */
object Ids {
    fun newId(): String = UUID.randomUUID().toString().replace("-", "").uppercase(Locale.ROOT)
}

data class Journal(
    val id: String,
    val name: String,
    /** ARGB. */
    val color: Int,
    val sortOrder: Int,
    val createdAt: Instant,
    val modifiedAt: Instant,
    val deletedAt: Instant? = null,
)

data class Tag(val id: String, val name: String)

/** Groups the coordinate and place columns of an entry. Every field is optional: imports may carry only some. */
data class Location(
    val latitude: Double? = null,
    val longitude: Double? = null,
    val placeName: String? = null,
    val locality: String? = null,
    val adminArea: String? = null,
    val country: String? = null,
) {
    val hasCoordinates: Boolean get() = latitude != null && longitude != null

    /** True when nothing names the place, so a lookup may fill it in. */
    val isUnnamed: Boolean get() = placeName == null && locality == null && adminArea == null && country == null

    /** Null when every field is empty, so an entry never stores an all-null location. */
    fun orNull(): Location? = takeUnless { it == Location() }
}

/** An entry's position on the map; all the map's clustering needs. */
data class EntryPoint(val id: String, val latitude: Double, val longitude: Double)

data class Entry(
    val id: String,
    val journalId: String,
    /** Markdown; see docs/DATA_MODEL.md. */
    val body: String,
    /** The moment the entry is about. */
    val entryAt: Instant,
    /** The zone in effect when the entry was written; decides its calendar day. */
    val timeZone: ZoneId,
    val createdAt: Instant,
    val modifiedAt: Instant,
    val isAllDay: Boolean = false,
    val isFavorite: Boolean = false,
    val isPinned: Boolean = false,
    val location: Location? = null,
    val tags: List<Tag> = emptyList(),
    val weatherJson: String? = null,
    val source: String? = null,
    /** Imported fields Yantja does not model yet, kept verbatim so that a save never drops them. */
    val extrasJson: String? = null,
    val deletedAt: Instant? = null,
) {
    val localDate: LocalDate get() = entryAt.atZone(timeZone).toLocalDate()

    /** An entry stays a draft, hidden from the timeline, until it has content. */
    val isDraft: Boolean get() = body.isBlank()
}

/** The lightweight projection lists use: no body, no tags. */
data class EntrySummary(
    val id: String,
    val journalId: String,
    val journalName: String,
    val journalColor: Int,
    val preview: String,
    val entryAt: Instant,
    val timeZone: ZoneId,
    val localDate: LocalDate,
    val isAllDay: Boolean,
    val isFavorite: Boolean,
    val deletedAt: Instant? = null,
    /** The entry's first photo, for list thumbnails; null when it has none. */
    val firstPhoto: MediaRef? = null,
)

/** Identifies a stored media file: content hash plus extension (docs/DATA_MODEL.md, "Media storage"). */
data class MediaRef(val sha256: String, val extension: String)

enum class AttachmentKind(val value: String) {
    Photo("photo"),
    Video("video"),
    Audio("audio"),
    Pdf("pdf"),
    ;

    companion object {
        fun of(value: String): AttachmentKind = entries.firstOrNull { it.value == value } ?: Photo
    }
}

/** A file belonging to an entry, referenced from its Markdown as `yantja://attachment/<id>`. */
data class Attachment(
    val id: String,
    val entryId: String,
    val kind: AttachmentKind,
    /** Null for a missing attachment: the entry refers to a file that was never imported. */
    val media: MediaRef?,
    val mimeType: String,
    val sizeBytes: Long,
    val sortOrder: Int,
    val createdAt: Instant,
    val width: Int? = null,
    val height: Int? = null,
    val durationMs: Long? = null,
    val capturedAt: Instant? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val sourceId: String? = null,
    val sourceMd5: String? = null,
    val extrasJson: String? = null,
) {
    val isMissing: Boolean get() = media == null

    /** Width over height, when known. */
    val aspectRatio: Float? get() = if (width != null && height != null && width > 0 && height > 0) {
        width.toFloat() / height
    } else {
        null
    }
}

/** The colours offered when creating or recolouring a journal. ARGB. */
object JournalColors {
    // Ink brown, red, orange, ochre, green, teal, blue, indigo, plum, slate.
    val palette: List<Int> = listOf(
        0xFF6B4F2A,
        0xFFB3261E,
        0xFFD9822B,
        0xFFC9A227,
        0xFF4F7A28,
        0xFF1E7F78,
        0xFF2A5DB0,
        0xFF5B4BB7,
        0xFF9C3D8F,
        0xFF5F6368,
    ).map { it.toInt() }

    val default: Int = palette.first()
}
