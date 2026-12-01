package com.yantja.app.feature.export.markdown

import com.yantja.app.core.archive.ExportItem
import com.yantja.app.core.markdown.MarkdownText
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlinx.serialization.json.JsonPrimitive

/** File and folder names for the Markdown export. Pure. */
object MarkdownNames {
    const val UNTITLED_JOURNAL = "Journal"
    private const val MAX_TITLE = 60
    private const val TITLE_WORDS = 8

    // Characters no common file system accepts, plus controls.
    private val forbidden = Regex("""[\\/:*?"<>|\p{Cntrl}]""")
    private val spaces = Regex("""\s+""")
    private val heading = Regex("""^\s{0,3}#{1,6}\s+(.*?)(?:\s+#+)?\s*$""")

    /** A name safe on any file system: forbidden characters become spaces, no leading dots, at most 60 chars. */
    fun sanitize(name: String): String {
        val cleaned = name.replace(forbidden, " ").replace(spaces, " ").trim().trimStart('.').trim()
        if (cleaned.length <= MAX_TITLE) return cleaned
        val cut = cleaned.lastIndexOf(' ', MAX_TITLE).takeIf { it > MAX_TITLE / 2 } ?: MAX_TITLE
        return cleaned.take(cut).trim()
    }

    /** `2023-05-01 Title`: the entry's day plus its heading, or its first words; the day alone when it has none. */
    fun fileBase(localDate: String, body: String): String {
        val title = title(body)?.let(::sanitize).orEmpty()
        return if (title.isEmpty()) localDate else "$localDate $title"
    }

    /** The heading on the first line, as plain text; else the first few words of the text. */
    internal fun title(body: String): String? {
        val firstLine = body.lineSequence().firstOrNull { it.isNotBlank() } ?: return null
        heading.matchEntire(firstLine)?.let { return MarkdownText.plainText(it.groupValues[1]).ifBlank { null } }
        return MarkdownText.plainText(body).split(' ').filter { it.isNotEmpty() }.take(TITLE_WORDS)
            .joinToString(" ").ifBlank { null }
    }

    /** Hands out names, adding " 2", " 3"… to repeats. Case-insensitive, as many file systems are. */
    class Deduper {
        private val taken = HashSet<String>()

        fun claim(name: String): String {
            if (taken.add(name.lowercase(Locale.ROOT))) return name
            var n = 2
            while (!taken.add("$name $n".lowercase(Locale.ROOT))) n++
            return "$name $n"
        }
    }
}

/** YAML front matter for one entry. Strings are written as JSON strings, which are valid YAML double-quoted scalars. */
object FrontMatter {
    private val dateTime = DateTimeFormatter.ISO_OFFSET_DATE_TIME

    fun of(item: ExportItem): String {
        val entry = item.entry
        val zone = runCatching { ZoneId.of(entry.timeZone) }.getOrDefault(ZoneId.of("UTC"))
        val lines = mutableListOf("---")
        lines += "id: ${entry.id}"
        val at = Instant.ofEpochMilli(entry.entryAt).truncatedTo(ChronoUnit.SECONDS).atZone(zone)
        lines += "date: ${dateTime.format(at)}"
        lines += "timezone: ${quote(entry.timeZone)}"
        if (entry.isAllDay) lines += "all_day: true"
        if (item.tags.isNotEmpty()) lines += "tags: [${item.tags.joinToString(", ") { quote(it.name) }}]"
        if (entry.isFavorite) lines += "favorite: true"
        if (entry.isPinned) lines += "pinned: true"
        val place = listOf(
            "latitude" to entry.latitude?.toString(),
            "longitude" to entry.longitude?.toString(),
            "place" to entry.placeName?.let(::quote),
            "locality" to entry.locality?.let(::quote),
            "admin_area" to entry.adminArea?.let(::quote),
            "country" to entry.country?.let(::quote),
        ).filter { it.second != null }
        if (place.isNotEmpty()) {
            lines += "location:"
            place.forEach { (key, value) -> lines += "  $key: $value" }
        }
        // Stored weather is a JSON object, and JSON is YAML; it goes in on one line.
        entry.weatherJson?.takeIf { it.isNotBlank() && '\n' !in it }?.let { lines += "weather: $it" }
        lines += "---"
        return lines.joinToString("\n")
    }

    private fun quote(text: String) = JsonPrimitive(text).toString()
}
