package com.yantja.app.feature.export.share

import com.yantja.app.core.archive.ExportItem
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/** An entry as text for another app: a message, a note, an email. Pure. */
object ShareText {
    // `![caption](yantja://attachment/<id>)`, alone on its line or inline.
    private val attachment = Regex("""!\[([^\]\n]*)]\(yantja://attachment/[0-9A-Za-z]+\)""")

    // `[label](yantja://entry/<id>)`: the other entry is not shared, so only its label is kept.
    private val entryLink = Regex("""\[([^\]\n]*)]\(yantja://entry/[0-9A-Za-z]+\)""")
    private val blankLines = Regex("""\n{3,}""")

    /**
     * The date, the place unless [includePlace] is false, the text, then the tags. The text stays Markdown, which
     * reads well as it is; attachments go along as files, so their placeholders are taken out.
     */
    fun of(item: ExportItem, includePlace: Boolean, locale: Locale): String {
        val entry = item.entry
        val zone = runCatching { ZoneId.of(entry.timeZone) }.getOrDefault(ZoneId.of("UTC"))
        val at = Instant.ofEpochMilli(entry.entryAt).atZone(zone)
        val date = DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL).withLocale(locale).format(at)
        val time = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale).format(at)
        val header = buildList {
            add(if (entry.isAllDay) date else "$date, $time")
            if (includePlace) {
                listOfNotNull(entry.placeName, entry.locality, entry.country)
                    .filter { it.isNotBlank() }
                    .distinct()
                    .joinToString(", ")
                    .takeIf { it.isNotEmpty() }
                    ?.let(::add)
            }
        }
        val body = body(entry.body)
        val tags = item.tags.joinToString(" ") { "#${it.name.replace(' ', '_')}" }
        return listOf(header.joinToString("\n"), body, tags).filter { it.isNotBlank() }.joinToString("\n\n")
    }

    internal fun body(markdown: String): String = markdown
        .replace(attachment, "")
        .replace(entryLink) { it.groupValues[1] }
        .lines()
        .joinToString("\n") { it.trimEnd() }
        .replace(blankLines, "\n\n")
        .trim()
}
