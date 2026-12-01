package com.yantja.app.feature.export.dayone

import com.yantja.app.core.archive.ExportItem
import com.yantja.app.core.archive.ExportProblem
import com.yantja.app.core.archive.ExportProgress
import com.yantja.app.core.archive.ExportResult
import com.yantja.app.core.archive.ExportScope
import com.yantja.app.core.archive.ExportSource
import com.yantja.app.core.archive.ZipWriting.writeEntry
import com.yantja.app.core.archive.ZipWriting.writeStored
import com.yantja.app.core.database.AttachmentEntity
import com.yantja.app.core.database.YantjaDatabase
import com.yantja.app.core.media.MediaFiles
import com.yantja.app.core.model.AttachmentKind
import com.yantja.app.core.model.MediaRef
import com.yantja.app.feature.export.markdown.MarkdownNames
import java.io.File
import java.io.OutputStream
import java.security.MessageDigest
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Writes a Day One JSON export (docs/EXPORT_AND_BACKUP.md, "Day One JSON"): the layout described in
 * docs/DAY_ONE_IMPORT.md, "Archive layout", so that Day One, or Yantja's own Day One importer, can read it.
 *
 * ```
 * Journal name.json
 * photos/<md5>.<ext>   videos/   audios/   pdfs/
 * ```
 *
 * Each journal file is streamed one entry at a time. Media files are named by MD5, which is worked out here, since
 * Yantja stores them by SHA-256. Fields kept from an earlier Day One import (`extrasJson`) are written back.
 * Drafts and trashed entries are left out.
 *
 * Blocking: call from a background thread.
 */
class DayOneExporter(database: YantjaDatabase, private val media: MediaFiles) {
    private val source = ExportSource(database)

    suspend fun write(out: OutputStream, scope: ExportScope, onProgress: (ExportProgress) -> Unit = {}): ExportResult {
        val readScope = scope.copy(includeHidden = false)
        val journals = source.journals(readScope)
        val entryTotal = journals.sumOf { it.second }
        val names = MarkdownNames.Deduper()
        val md5s = HashMap<String, String>()
        // Zip path to local file, in the order first needed.
        val files = LinkedHashMap<String, File>()
        val problems = mutableListOf<ExportProblem>()
        var written = 0

        ZipOutputStream(out.buffered(BUFFER)).use { zip ->
            for ((journal, _) in journals) {
                val name = names.claim(MarkdownNames.sanitize(journal.name).ifEmpty { MarkdownNames.UNTITLED_JOURNAL })
                zip.writeEntry("$name.json") { stream ->
                    val writer = stream.bufferedWriter(Charsets.UTF_8)
                    writer.write("{\"metadata\":{\"version\":\"1.0\"},\"entries\":[")
                    var first = true
                    source.forEachPage(readScope, journal.id) { page ->
                        currentCoroutineContext().ensureActive()
                        for (item in page) {
                            val md5Of = { attachment: AttachmentEntity ->
                                val sha = attachment.sha256
                                val file = sha?.let { media.fileFor(MediaRef(it, attachment.extension)) }
                                if (file == null || !file.isFile) {
                                    problems += ExportProblem(ExportProblem.Kind.MissingMedia, item.entry.id, sha)
                                    null
                                } else {
                                    val md5 = md5s.getOrPut(sha) { md5(file) }
                                    files.putIfAbsent(DayOneEntry.mediaPath(attachment, md5), file)
                                    md5
                                }
                            }
                            if (!first) writer.write(",")
                            first = false
                            writer.write(DayOneEntry.of(item, md5Of).toString())
                            onProgress(ExportProgress(++written, entryTotal))
                        }
                    }
                    writer.write("]}")
                    writer.flush()
                }
            }
            var done = 0
            for ((path, file) in files) {
                currentCoroutineContext().ensureActive()
                zip.writeStored(path, file)
                onProgress(ExportProgress(written + ++done, written + files.size))
            }
        }
        return ExportResult(journals.size, written, files.size, problems)
    }

    private fun md5(file: File): String {
        val digest = MessageDigest.getInstance("MD5")
        val buffer = ByteArray(BUFFER)
        file.inputStream().use { input ->
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private companion object {
        const val BUFFER = 64 * 1024
    }
}

/** One entry as Day One JSON. Pure. */
object DayOneEntry {
    private val yantjaUri = Regex("""yantja://(attachment|entry)/([0-9A-Za-z]+)""")

    /**
     * Kept from a Day One import but not written back: `richText` is Day One's own copy of the text, and once the
     * entry has been edited here it would be stale, and Day One would show it instead of the Markdown.
     */
    private val dropped = setOf("richText")

    private val json = Json { encodeDefaults = false }

    /** Where [attachment]'s file goes in the export, named by its [md5]. */
    fun mediaPath(attachment: AttachmentEntity, md5: String): String =
        "${folder(AttachmentKind.of(attachment.kind))}/$md5.${attachment.extension}"

    /** The Day One identifier for [attachment]: the one it was imported with, else its own ID. */
    fun identifier(attachment: AttachmentEntity): String = attachment.sourceId ?: attachment.id

    /**
     * [item] as a Day One entry. [md5Of] gives an attachment's MD5, or null when its file is missing (the item is
     * listed anyway, with no `md5`, so that its placeholder still resolves).
     */
    fun of(item: ExportItem, md5Of: (AttachmentEntity) -> String?): JsonObject {
        val entry = item.entry
        val extras = parseObject(entry.extrasJson)
        val fields = LinkedHashMap<String, JsonElement>()
        extras?.forEach { (key, value) -> if (key !in dropped && key != "location") fields[key] = value }

        fields["uuid"] = JsonPrimitive(entry.id)
        fields["creationDate"] = JsonPrimitive(date(entry.entryAt))
        fields["modifiedDate"] = JsonPrimitive(date(entry.modifiedAt))
        fields["timeZone"] = JsonPrimitive(entry.timeZone)
        fields["isAllDay"] = JsonPrimitive(entry.isAllDay)
        fields["starred"] = JsonPrimitive(entry.isFavorite)
        fields["isPinned"] = JsonPrimitive(entry.isPinned)
        fields["text"] = JsonPrimitive(text(entry.body, item.attachments))
        if (item.tags.isNotEmpty()) fields["tags"] = JsonArray(item.tags.map { JsonPrimitive(it.name) })

        val location = LinkedHashMap<String, JsonElement>()
        (extras?.get("location") as? JsonObject)?.let { location.putAll(it) }
        entry.latitude?.let { location["latitude"] = JsonPrimitive(it) }
        entry.longitude?.let { location["longitude"] = JsonPrimitive(it) }
        entry.placeName?.let { location["placeName"] = JsonPrimitive(it) }
        entry.locality?.let { location["localityName"] = JsonPrimitive(it) }
        entry.adminArea?.let { location["administrativeArea"] = JsonPrimitive(it) }
        entry.country?.let { location["country"] = JsonPrimitive(it) }
        if (location.isNotEmpty()) fields["location"] = JsonObject(location)
        parseObject(entry.weatherJson)?.let { fields["weather"] = it }

        val byArray = item.attachments.sortedBy { it.sortOrder }.groupBy { arrayKey(AttachmentKind.of(it.kind)) }
        for ((key, attachments) in byArray) {
            fields[key] = JsonArray(attachments.map { media(it, md5Of(it)) })
        }
        return JsonObject(fields)
    }

    private fun media(attachment: AttachmentEntity, md5: String?): JsonObject {
        val extras = parseObject(attachment.extrasJson)
        val fields = LinkedHashMap<String, JsonElement>()
        extras?.forEach { (key, value) -> if (key != "location") fields[key] = value }
        fields["identifier"] = JsonPrimitive(identifier(attachment))
        (md5 ?: attachment.sourceMd5)?.let { fields["md5"] = JsonPrimitive(it) }
        fields["type"] = JsonPrimitive(attachment.extension)
        fields["orderInEntry"] = JsonPrimitive(attachment.sortOrder)
        attachment.width?.let { fields["width"] = JsonPrimitive(it) }
        attachment.height?.let { fields["height"] = JsonPrimitive(it) }
        attachment.durationMs?.let { fields["duration"] = JsonPrimitive(it / 1000.0) }
        if (attachment.sizeBytes > 0) fields["fileSize"] = JsonPrimitive(attachment.sizeBytes)
        attachment.capturedAt?.let { fields["date"] = JsonPrimitive(date(it)) }
        val location = LinkedHashMap<String, JsonElement>()
        (extras?.get("location") as? JsonObject)?.let { location.putAll(it) }
        attachment.latitude?.let { location["latitude"] = JsonPrimitive(it) }
        attachment.longitude?.let { location["longitude"] = JsonPrimitive(it) }
        if (location.isNotEmpty()) fields["location"] = JsonObject(location)
        return JsonObject(fields)
    }

    /** Rewrites `yantja://` references into Day One's: `dayone-moment` placeholders and `dayone://view` links. */
    internal fun text(body: String, attachments: List<AttachmentEntity>): String {
        val byId = attachments.associateBy { it.id }
        return yantjaUri.replace(body) { match ->
            val id = match.groupValues[2]
            when (match.groupValues[1]) {
                "attachment" -> byId[id]?.let { moment(AttachmentKind.of(it.kind), identifier(it)) } ?: match.value
                else -> "dayone://view?entryId=$id"
            }
        }
    }

    private fun moment(kind: AttachmentKind, identifier: String) = when (kind) {
        AttachmentKind.Photo -> "dayone-moment://$identifier"
        AttachmentKind.Video -> "dayone-moment:/video/$identifier"
        AttachmentKind.Audio -> "dayone-moment:/audio/$identifier"
        AttachmentKind.Pdf -> "dayone-moment:/pdfAttachment/$identifier"
    }

    private fun arrayKey(kind: AttachmentKind) = when (kind) {
        AttachmentKind.Photo -> "photos"
        AttachmentKind.Video -> "videos"
        AttachmentKind.Audio -> "audios"
        AttachmentKind.Pdf -> "pdfAttachments"
    }

    private fun folder(kind: AttachmentKind) = when (kind) {
        AttachmentKind.Photo -> "photos"
        AttachmentKind.Video -> "videos"
        AttachmentKind.Audio -> "audios"
        AttachmentKind.Pdf -> "pdfs"
    }

    /** Day One's form: UTC, whole seconds, `Z`. */
    private fun date(millis: Long): String = Instant.ofEpochMilli(millis).truncatedTo(ChronoUnit.SECONDS).toString()

    private fun parseObject(text: String?): JsonObject? =
        text?.takeIf { it.isNotBlank() }?.let { runCatching { json.parseToJsonElement(it) as? JsonObject }.getOrNull() }
}
