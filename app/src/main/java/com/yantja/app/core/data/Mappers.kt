package com.yantja.app.core.data

import com.yantja.app.core.database.AttachmentEntity
import com.yantja.app.core.database.EntryEntity
import com.yantja.app.core.database.EntrySummaryRow
import com.yantja.app.core.database.EntryWithTags
import com.yantja.app.core.database.JournalEntity
import com.yantja.app.core.database.TagEntity
import com.yantja.app.core.markdown.MarkdownText
import com.yantja.app.core.model.Attachment
import com.yantja.app.core.model.AttachmentKind
import com.yantja.app.core.model.Entry
import com.yantja.app.core.model.EntrySummary
import com.yantja.app.core.model.Journal
import com.yantja.app.core.model.Location
import com.yantja.app.core.model.MediaRef
import com.yantja.app.core.model.Tag
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

internal fun JournalEntity.toModel() = Journal(
    id = id,
    name = name,
    color = color,
    sortOrder = sortOrder,
    createdAt = Instant.ofEpochMilli(createdAt),
    modifiedAt = Instant.ofEpochMilli(modifiedAt),
    deletedAt = deletedAt?.let(Instant::ofEpochMilli),
)

internal fun Journal.toEntity() = JournalEntity(
    id = id,
    name = name,
    color = color,
    sortOrder = sortOrder,
    createdAt = createdAt.toEpochMilli(),
    modifiedAt = modifiedAt.toEpochMilli(),
    deletedAt = deletedAt?.toEpochMilli(),
)

internal fun TagEntity.toModel() = Tag(id = id, name = name)

internal fun EntryWithTags.toModel(): Entry = with(entry) {
    Entry(
        id = id,
        journalId = journalId,
        body = body,
        entryAt = Instant.ofEpochMilli(entryAt),
        timeZone = zoneOrUtc(timeZone),
        createdAt = Instant.ofEpochMilli(createdAt),
        modifiedAt = Instant.ofEpochMilli(modifiedAt),
        isAllDay = isAllDay,
        isFavorite = isFavorite,
        isPinned = isPinned,
        location = if (listOf(latitude, longitude, placeName, locality, adminArea, country).all { it == null }) {
            null
        } else {
            Location(latitude, longitude, placeName, locality, adminArea, country)
        },
        tags = tags.map { it.toModel() }.sortedBy { it.name.lowercase() },
        weatherJson = weatherJson,
        source = source,
        extrasJson = extrasJson,
        deletedAt = deletedAt?.let(Instant::ofEpochMilli),
    )
}

/** The derived columns (preview, searchText, localDate, isDraft) are computed here, so they can never drift from the body. */
internal fun Entry.toEntity() = EntryEntity(
    id = id,
    journalId = journalId,
    body = body,
    preview = MarkdownText.preview(body),
    searchText = MarkdownText.plainText(body),
    entryAt = entryAt.toEpochMilli(),
    timeZone = timeZone.id,
    isAllDay = isAllDay,
    localDate = localDate.toString(),
    isFavorite = isFavorite,
    isPinned = isPinned,
    isDraft = isDraft,
    latitude = location?.latitude,
    longitude = location?.longitude,
    placeName = location?.placeName,
    locality = location?.locality,
    adminArea = location?.adminArea,
    country = location?.country,
    weatherJson = weatherJson,
    source = source,
    extrasJson = extrasJson,
    createdAt = createdAt.toEpochMilli(),
    modifiedAt = modifiedAt.toEpochMilli(),
    deletedAt = deletedAt?.toEpochMilli(),
)

internal fun EntrySummaryRow.toModel() = EntrySummary(
    id = id,
    journalId = journalId,
    journalName = journalName,
    journalColor = journalColor,
    preview = preview,
    entryAt = Instant.ofEpochMilli(entryAt),
    timeZone = zoneOrUtc(timeZone),
    localDate = LocalDate.parse(localDate),
    isAllDay = isAllDay,
    isFavorite = isFavorite,
    deletedAt = deletedAt?.let(Instant::ofEpochMilli),
    firstPhoto = if (photoSha256 != null && photoExtension != null) MediaRef(photoSha256, photoExtension) else null,
)

internal fun AttachmentEntity.toModel() = Attachment(
    id = id,
    entryId = entryId,
    kind = AttachmentKind.of(kind),
    media = sha256?.let { MediaRef(it, extension) },
    mimeType = mimeType,
    sizeBytes = sizeBytes,
    sortOrder = sortOrder,
    createdAt = Instant.ofEpochMilli(createdAt),
    width = width,
    height = height,
    durationMs = durationMs,
    capturedAt = capturedAt?.let(Instant::ofEpochMilli),
    latitude = latitude,
    longitude = longitude,
    sourceId = sourceId,
    sourceMd5 = sourceMd5,
    extrasJson = extrasJson,
)

internal fun Attachment.toEntity() = AttachmentEntity(
    id = id,
    entryId = entryId,
    kind = kind.value,
    sha256 = media?.sha256,
    extension = media?.extension ?: "",
    mimeType = mimeType,
    sizeBytes = sizeBytes,
    width = width,
    height = height,
    durationMs = durationMs,
    sortOrder = sortOrder,
    capturedAt = capturedAt?.toEpochMilli(),
    latitude = latitude,
    longitude = longitude,
    sourceId = sourceId,
    sourceMd5 = sourceMd5,
    extrasJson = extrasJson,
    createdAt = createdAt.toEpochMilli(),
)

/** An imported or hand-edited zone ID the device does not know must not make the entry unreadable. */
private fun zoneOrUtc(id: String): ZoneId = runCatching { ZoneId.of(id) }.getOrDefault(ZoneId.of("UTC"))
