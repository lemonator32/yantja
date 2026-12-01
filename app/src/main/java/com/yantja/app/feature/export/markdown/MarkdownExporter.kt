package com.yantja.app.feature.export.markdown

import com.yantja.app.core.archive.ExportItem
import com.yantja.app.core.archive.ExportProblem
import com.yantja.app.core.archive.ExportProgress
import com.yantja.app.core.archive.ExportResult
import com.yantja.app.core.archive.ExportScope
import com.yantja.app.core.archive.ExportSource
import com.yantja.app.core.archive.ZipWriting.writeStored
import com.yantja.app.core.archive.ZipWriting.writeText
import com.yantja.app.core.database.YantjaDatabase
import com.yantja.app.core.media.MediaFiles
import com.yantja.app.core.model.MediaRef
import java.io.OutputStream
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Writes a Markdown folder as a zip (docs/EXPORT_AND_BACKUP.md, "Markdown folder"):
 *
 * ```
 * Journal name/
 * ├── 2023/
 * │   └── 2023-05-01 Morning at the market.md
 * └── media/
 *     └── <sha256>.jpeg
 * ```
 *
 * Each file is YAML front matter plus the body, with `yantja://` references rewritten to relative paths. Drafts and
 * trashed entries are left out: this format is for reading.
 *
 * Blocking: call from a background thread.
 */
class MarkdownExporter(database: YantjaDatabase, private val media: MediaFiles) {
    private val source = ExportSource(database)

    /** Writes the entries in [scope] to [out], which is closed afterwards. */
    suspend fun write(out: OutputStream, scope: ExportScope, onProgress: (ExportProgress) -> Unit = {}): ExportResult {
        val readScope = scope.copy(includeHidden = false)
        val journals = source.journals(readScope)
        val total = journals.sumOf { it.second }

        // Pass 1: every entry's path, so that links between entries can point at files written later.
        val folders = MarkdownNames.Deduper()
        val journalFolders = HashMap<String, String>()
        val paths = HashMap<String, String>()
        for ((journal, _) in journals) {
            val folder = folders.claim(MarkdownNames.sanitize(journal.name).ifEmpty { MarkdownNames.UNTITLED_JOURNAL })
            journalFolders[journal.id] = folder
            val files = MarkdownNames.Deduper()
            source.forEachPage(readScope, journal.id) { page ->
                for (item in page) {
                    val year = item.entry.localDate.take(4)
                    val name = files.claim("$year/${MarkdownNames.fileBase(item.entry.localDate, item.entry.body)}")
                    paths[item.entry.id] = "$folder/$name.md"
                }
            }
        }

        // Pass 2: the files.
        val problems = mutableListOf<ExportProblem>()
        var written = 0
        var mediaFiles = 0
        ZipOutputStream(out.buffered(BUFFER)).use { zip ->
            for ((journal, _) in journals) {
                val folder = journalFolders.getValue(journal.id)
                val journalMedia = HashSet<MediaRef>()
                source.forEachPage(readScope, journal.id) { page ->
                    currentCoroutineContext().ensureActive()
                    for (item in page) {
                        val path = paths[item.entry.id] ?: continue
                        zip.writeText(path, MarkdownDocument.render(item, path, paths))
                        for (attachment in item.attachments) {
                            val sha = attachment.sha256 ?: continue
                            val ref = MediaRef(sha, attachment.extension)
                            if (!journalMedia.add(ref)) continue
                            val file = media.fileFor(ref)
                            if (file.isFile) {
                                zip.writeStored("$folder/${MarkdownDocument.mediaName(ref)}", file)
                                mediaFiles++
                            } else {
                                problems += ExportProblem(ExportProblem.Kind.MissingMedia, item.entry.id, sha)
                            }
                        }
                        onProgress(ExportProgress(++written, total))
                    }
                }
            }
        }
        return ExportResult(journals.size, written, mediaFiles, problems)
    }

    private companion object {
        const val BUFFER = 64 * 1024
    }
}

/** One entry as a Markdown file. Pure. */
object MarkdownDocument {
    private val yantjaUri = Regex("""yantja://(attachment|entry)/([0-9A-Za-z]+)""")

    /** Where a media file sits, relative to its journal folder. */
    fun mediaName(ref: MediaRef) = "media/${ref.sha256}.${ref.extension}"

    /**
     * Front matter and body for [item], which is written at [path]. [paths] gives every exported entry's path, for
     * rewriting links; a link to an entry outside the export is left as it was.
     */
    fun render(item: ExportItem, path: String, paths: Map<String, String>): String {
        val entry = item.entry
        val files = item.attachments.filter { it.sha256 != null }.associateBy { it.id }
        val referenced = HashSet<String>()
        var body = yantjaUri.replace(entry.body) { match ->
            val id = match.groupValues[2]
            when (match.groupValues[1]) {
                "attachment" -> files[id]?.let { attachment ->
                    referenced += id
                    "../" + encodePath(mediaName(MediaRef(attachment.sha256!!, attachment.extension)))
                }
                else -> paths[id]?.let { relativePath(path, it) }
            } ?: match.value
        }
        // Attachments the text never mentions still belong to the entry; list them after it, as the app shows them.
        val unreferenced = item.attachments.filter { it.sha256 != null && it.id !in referenced }
        if (unreferenced.isNotEmpty()) {
            val images = unreferenced.joinToString("\n\n") {
                "![](../${encodePath(mediaName(MediaRef(it.sha256!!, it.extension)))})"
            }
            body = body.trimEnd().let { if (it.isEmpty()) images else "$it\n\n$images" }
        }
        return FrontMatter.of(item) + "\n" + body.trimEnd() + "\n"
    }

    /** The path from the file at [from] to the file at [to]; both are `journal/year/name.md`. */
    internal fun relativePath(from: String, to: String): String {
        val a = from.split('/')
        val b = to.split('/')
        val relative = when {
            a[0] != b[0] -> "../../$to"
            a[1] != b[1] -> "../" + b.drop(1).joinToString("/")
            else -> b.last()
        }
        return encodePath(relative)
    }

    /** Percent-encodes each segment, so that names with spaces stay valid link destinations. */
    internal fun encodePath(path: String): String = path.split('/').joinToString("/") { segment ->
        if (segment == "..") {
            segment
        } else {
            buildString {
                for (byte in segment.toByteArray(Charsets.UTF_8)) {
                    val c = byte.toInt() and 0xFF
                    if (c < 0x80 && (c.toChar().isLetterOrDigit() || c.toChar() in "-._~")) {
                        append(c.toChar())
                    } else {
                        append('%').append("%02X".format(c))
                    }
                }
            }
        }
    }
}
