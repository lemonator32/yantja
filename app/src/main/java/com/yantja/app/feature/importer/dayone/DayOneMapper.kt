package com.yantja.app.feature.importer.dayone

import com.yantja.app.core.model.Attachment
import com.yantja.app.core.model.AttachmentKind
import com.yantja.app.core.model.Entry
import com.yantja.app.core.model.Location
import com.yantja.app.core.model.Tag
import com.yantja.app.feature.importer.ImportWarning
import com.yantja.app.feature.importer.MediaCounts
import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Locale
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull

/** Thrown for an entry that cannot be imported at all; the importer records it and moves on. */
class MalformedEntryException(message: String) : Exception(message)

/**
 * Pure functions from one Day One entry, as JSON, to Yantja's domain models (docs/DAY_ONE_IMPORT.md, "Field
 * reference"). Every field the models do not consume is kept verbatim in `extrasJson`.
 */
object DayOneMapper {
    const val SOURCE = "dayone"

    /** The Day One media arrays, in the order their items are laid out when nothing says otherwise. */
    private val mediaArrays = listOf(
        "photos" to AttachmentKind.Photo,
        "videos" to AttachmentKind.Video,
        "audios" to AttachmentKind.Audio,
        "pdfAttachments" to AttachmentKind.Pdf,
    )

    private val entryKeys = setOf(
        "uuid", "creationDate", "modifiedDate", "timeZone", "isAllDay", "starred", "isPinned", "text", "tags",
        "weather",
    ) + mediaArrays.map { it.first }

    private val mediaKeys = setOf(
        "identifier", "md5", "type", "format", "orderInEntry", "width", "height", "duration", "fileSize", "date",
    )

    private val locationKeys = setOf(
        "latitude",
        "longitude",
        "placeName",
        "localityName",
        "administrativeArea",
        "country",
    )

    private val coordinateKeys = setOf("latitude", "longitude")

    data class Mapped(
        /** Tags carry blank IDs; the importer matches them to stored tags by name. */
        val entry: Entry,
        val attachments: List<Attachment>,
        val warnings: List<ImportWarning>,
    )

    /** The entry's ID, as Yantja stores it. */
    fun entryId(json: JsonObject): String {
        val raw = json.string("uuid") ?: throw MalformedEntryException("No uuid")
        val id = raw.replace("-", "").uppercase(Locale.ROOT)
        if (id.isEmpty() || !id.all { it.isLetterOrDigit() }) throw MalformedEntryException("Bad uuid")
        return id
    }

    /** The identifiers of every media item the entry lists, in no particular order. */
    fun mediaIdentifiers(json: JsonObject): List<String> = mediaArrays.flatMap { (key, _) ->
        json.array(key).mapNotNull { (it as? JsonObject)?.string("identifier") }
    }

    fun countMedia(json: JsonObject) = MediaCounts(
        photos = json.array("photos").size,
        videos = json.array("videos").size,
        audios = json.array("audios").size,
        pdfs = json.array("pdfAttachments").size,
    )

    /**
     * Maps [json] into an entry of [journalId]. [attachmentIdFor] gives the attachment ID to use for a Day One media
     * identifier (normally the identifier itself; the importer picks another if that ID is taken by another entry).
     */
    fun map(json: JsonObject, journalId: String, now: Instant, attachmentIdFor: (String) -> String): Mapped {
        val id = entryId(json)
        val created = json.string("creationDate")?.let(::parseInstant)
            ?: throw MalformedEntryException("No readable creationDate")
        val modified = json.string("modifiedDate")?.let(::parseInstant) ?: created
        val warnings = mutableListOf<ImportWarning>()
        val zoneId = json.string("timeZone")
        val parsedZone = zoneId?.let(::parseZone)
        val zone = parsedZone ?: ZoneId.of("UTC")
        if (zoneId != null && parsedZone == null) {
            warnings += ImportWarning(ImportWarning.Kind.UnknownTimeZone, id, json.string("creationDate"), zoneId)
        }

        val attachments = mapMedia(json, id, now, attachmentIdFor)
        val converted = DayOneTextConverter.convert(
            json.string("text").orEmpty(),
            attachments.associate { it.sourceId!! to it.id },
        )
        converted.unresolvedPlaceholders.forEach {
            warnings += ImportWarning(ImportWarning.Kind.UnresolvedPlaceholder, id, json.string("creationDate"), it)
        }

        val locationJson = json["location"] as? JsonObject
        val extras = buildMap<String, JsonElement> {
            json.forEach { (key, value) -> if (key !in entryKeys && key != "location") put(key, value) }
            // A location with more than Yantja models is kept whole, so nothing in it is lost.
            if (locationJson != null && locationJson.keys.any { it !in locationKeys }) put("location", locationJson)
        }

        val entry = Entry(
            id = id,
            journalId = journalId,
            body = converted.markdown,
            entryAt = created,
            timeZone = zone,
            createdAt = created,
            modifiedAt = modified,
            isAllDay = json.boolean("isAllDay") ?: false,
            isFavorite = json.boolean("starred") ?: false,
            isPinned = json.boolean("isPinned") ?: false,
            location = locationJson?.let(::mapLocation),
            tags = json.array("tags").mapNotNull { (it as? JsonPrimitive)?.contentOrNullIfJsonNull() }
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .distinctBy { it.lowercase(Locale.ROOT) }
                .map { Tag(id = "", name = it) },
            weatherJson = (json["weather"] as? JsonObject)?.toString(),
            source = SOURCE,
            extrasJson = extras.takeIf { it.isNotEmpty() }?.let { JsonObject(it).toString() },
        )
        return Mapped(entry, attachments, warnings)
    }

    private fun mapLocation(json: JsonObject): Location? = Location(
        latitude = json.double("latitude"),
        longitude = json.double("longitude"),
        placeName = json.string("placeName"),
        locality = json.string("localityName"),
        adminArea = json.string("administrativeArea"),
        country = json.string("country"),
    ).takeIf { it != Location() }

    private fun mapMedia(
        json: JsonObject,
        entryId: String,
        now: Instant,
        attachmentIdFor: (String) -> String,
    ): List<Attachment> {
        data class Item(val kind: AttachmentKind, val json: JsonObject, val order: Long, val position: Int)

        var position = 0
        val items = mediaArrays.flatMap { (key, kind) ->
            json.array(key).mapNotNull { element ->
                val item = element as? JsonObject ?: return@mapNotNull null
                if (item.string("identifier") == null) return@mapNotNull null
                Item(kind, item, item.long("orderInEntry") ?: Long.MAX_VALUE, position++)
            }
        }.sortedWith(compareBy({ it.order }, { it.position }))

        val seen = mutableSetOf<String>()
        return items.mapIndexedNotNull { index, item ->
            val identifier = item.json.string("identifier")!!
            if (!seen.add(identifier.uppercase(Locale.ROOT))) return@mapIndexedNotNull null
            val extension = (item.json.string("type") ?: item.json.string("format"))
                ?.lowercase(Locale.ROOT)
                ?.trimStart('.')
            val location = item.json["location"] as? JsonObject
            val extras = buildMap<String, JsonElement> {
                item.json.forEach { (key, value) -> if (key !in mediaKeys && key != "location") put(key, value) }
                if (location != null && location.keys.any { it !in coordinateKeys }) put("location", location)
            }
            Attachment(
                id = attachmentIdFor(identifier),
                entryId = entryId,
                kind = item.kind,
                media = null,
                mimeType = MediaTypes.mimeType(item.kind, extension),
                sizeBytes = item.json.long("fileSize") ?: 0,
                sortOrder = index,
                createdAt = now,
                width = item.json.long("width")?.toInt(),
                height = item.json.long("height")?.toInt(),
                durationMs = item.json.double("duration")?.let { (it * 1000).toLong() },
                capturedAt = item.json.string("date")?.let(::parseInstant),
                latitude = location?.double("latitude"),
                longitude = location?.double("longitude"),
                sourceId = identifier,
                sourceMd5 = item.json.string("md5")?.lowercase(Locale.ROOT),
                extrasJson = extras.takeIf { it.isNotEmpty() }?.let { JsonObject(it).toString() },
            )
        }
    }

    /** Day One writes UTC instants with a `Z`; offsets and bare local times are accepted too (as UTC). */
    internal fun parseInstant(text: String): Instant? = runCatching { Instant.parse(text) }.getOrNull()
        ?: runCatching { OffsetDateTime.parse(text).toInstant() }.getOrNull()
        ?: runCatching { LocalDateTime.parse(text).toInstant(ZoneOffset.UTC) }.getOrNull()

    internal fun parseZone(id: String): ZoneId? = runCatching { ZoneId.of(id.trim()) }.getOrNull()

    private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNullIfJsonNull()

    private fun JsonObject.boolean(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull

    private fun JsonObject.long(key: String): Long? = (this[key] as? JsonPrimitive)?.let {
        it.longOrNull ?: it.doubleOrNull?.toLong()
    }

    private fun JsonObject.double(key: String): Double? = (this[key] as? JsonPrimitive)?.doubleOrNull

    private fun JsonObject.array(key: String): List<JsonElement> = (this[key] as? JsonArray).orEmpty()

    private fun JsonPrimitive.contentOrNullIfJsonNull(): String? = if (this is JsonNull) null else content
}

/** MIME types for the extensions Day One uses. Pure, so the mapper needs no Android. */
object MediaTypes {
    private val byExtension = mapOf(
        "jpg" to "image/jpeg", "jpeg" to "image/jpeg", "png" to "image/png", "gif" to "image/gif",
        "heic" to "image/heic", "heif" to "image/heif", "webp" to "image/webp", "tif" to "image/tiff",
        "tiff" to "image/tiff",
        "mov" to "video/quicktime", "mp4" to "video/mp4", "m4v" to "video/x-m4v", "3gp" to "video/3gpp",
        "webm" to "video/webm",
        "m4a" to "audio/mp4", "aac" to "audio/aac", "mp3" to "audio/mpeg", "wav" to "audio/wav",
        "caf" to "audio/x-caf", "ogg" to "audio/ogg", "opus" to "audio/opus",
        "pdf" to "application/pdf",
    )

    fun mimeType(kind: AttachmentKind, extension: String?): String = extension?.let { byExtension[it] }
        ?: when (kind) {
            AttachmentKind.Pdf -> "application/pdf"
            else -> "application/octet-stream"
        }
}
