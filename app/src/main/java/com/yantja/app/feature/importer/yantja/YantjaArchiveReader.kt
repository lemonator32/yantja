package com.yantja.app.feature.importer.yantja

import com.yantja.app.core.archive.ArchiveEntry
import com.yantja.app.core.archive.ArchiveJournal
import com.yantja.app.core.archive.ArchiveManifest
import com.yantja.app.core.archive.ArchiveTag
import com.yantja.app.core.archive.YantjaArchiveFormat
import java.io.Closeable
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.io.Reader
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer

/**
 * Reads a Yantja archive as a stream, without extracting it, in two passes like the Day One importer: metadata, then
 * media. Nothing in it is trusted: zip entry names are only matched against patterns, a line of JSON is capped at
 * [maxLineChars], and a media file is checked against the hash in its name before anything points at it.
 */
class YantjaArchiveReader(
    private val open: () -> InputStream,
    private val maxLineChars: Int = MAX_LINE_CHARS,
) {
    /** The file is not a Yantja archive (or not a zip at all). */
    class NotAnArchiveException(message: String) : IOException(message)

    /** The archive was made by a newer Yantja, in a format this version cannot read safely. */
    class NewerFormatException(val formatVersion: Int) :
        IOException("Archive format $formatVersion is newer than ${YantjaArchiveFormat.VERSION}")

    sealed interface Item {
        data class Journals(val journals: List<ArchiveJournal>) : Item

        data class Tags(val tags: List<ArchiveTag>) : Item

        data class Entry(val entry: ArchiveEntry) : Item

        /** A line of an entries file that could not be read; [file] is the entries file's name. */
        data class BadLine(val file: String, val error: Exception) : Item
    }

    /** One media file. [stream] is valid only until the reader moves on, and must not be closed. */
    class MediaFile(val sha256: String, val extension: String, val size: Long?, val stream: InputStream)

    /** A one-pass read of the archive. Close it when done; it holds the archive open. */
    class Pass<T> internal constructor(
        private val zip: ZipInputStream,
        val manifest: ArchiveManifest,
        items: Sequence<T>,
    ) : Iterator<T> by items.iterator(),
        Closeable {
        override fun close() = zip.close()
    }

    /** Reads only the manifest. */
    fun manifest(): ArchiveManifest = metadata().use { it.manifest }

    /** Journals, tags and entries, in archive order. */
    fun metadata(onBytesRead: (Long) -> Unit = {}): Pass<Item> {
        val (zip, manifest) = openArchive(onBytesRead)
        return Pass(
            zip,
            manifest,
            sequence {
                for (entry in generateSequence { zip.nextEntry }) {
                    if (entry.isDirectory) continue
                    when {
                        entry.name == YantjaArchiveFormat.JOURNALS -> yield(
                            Item.Journals(decodeList(zip, ArchiveJournal.serializer(), entry)),
                        )
                        entry.name == YantjaArchiveFormat.TAGS -> yield(
                            Item.Tags(decodeList(zip, ArchiveTag.serializer(), entry)),
                        )
                        isEntriesFile(entry.name) -> readLines(entry.name, zip)
                    }
                }
            },
        )
    }

    /** Every media file in the archive. */
    fun media(onBytesRead: (Long) -> Unit = {}): Pass<MediaFile> {
        val (zip, manifest) = openArchive(onBytesRead)
        return Pass(
            zip,
            manifest,
            sequence {
                for (entry in generateSequence { zip.nextEntry }) {
                    if (entry.isDirectory || !entry.name.startsWith(YantjaArchiveFormat.MEDIA_DIR)) continue
                    val name = entry.name.removePrefix(YantjaArchiveFormat.MEDIA_DIR)
                    val (sha256, extension) = YantjaArchiveFormat.parseMediaName(name) ?: continue
                    yield(MediaFile(sha256, extension, entry.size.takeIf { it >= 0 }, NonClosing(zip)))
                }
            },
        )
    }

    /** Opens the zip and reads the manifest, which must be its first file. */
    private fun openArchive(onBytesRead: (Long) -> Unit): Pair<ZipInputStream, ArchiveManifest> {
        val input = open()
        val zip = try {
            ZipInputStream(Counting(input.buffered(BUFFER), onBytesRead))
        } catch (e: Exception) {
            input.close()
            throw e
        }
        try {
            val first = generateSequence { zip.nextEntry }.firstOrNull { !it.isDirectory }
            if (first?.name != YantjaArchiveFormat.MANIFEST) throw NotAnArchiveException("No manifest")
            val manifest = try {
                YantjaArchiveFormat.json.decodeFromString(ArchiveManifest.serializer(), readText(zip, MAX_FILE_CHARS))
            } catch (e: SerializationException) {
                throw NotAnArchiveException("Unreadable manifest")
            } catch (e: IllegalArgumentException) {
                throw NotAnArchiveException("Unreadable manifest")
            }
            if (manifest.format != YantjaArchiveFormat.FORMAT || manifest.formatVersion < 1) {
                throw NotAnArchiveException("Not a Yantja archive")
            }
            if (manifest.formatVersion > YantjaArchiveFormat.VERSION) throw NewerFormatException(manifest.formatVersion)
            return zip to manifest
        } catch (e: Exception) {
            zip.close()
            throw e
        }
    }

    private fun <T> decodeList(
        zip: ZipInputStream,
        serializer: kotlinx.serialization.KSerializer<T>,
        entry: ZipEntry,
    ): List<T> = try {
        YantjaArchiveFormat.json.decodeFromString(ListSerializer(serializer), readText(zip, MAX_FILE_CHARS))
    } catch (e: SerializationException) {
        throw IOException("Unreadable ${entry.name}", e)
    } catch (e: IllegalArgumentException) {
        throw IOException("Unreadable ${entry.name}", e)
    }

    private suspend fun SequenceScope<Item>.readLines(file: String, zip: ZipInputStream) {
        val lines = LineReader(InputStreamReader(NonClosing(zip), Charsets.UTF_8), maxLineChars)
        while (true) {
            val line = try {
                lines.next() ?: break
            } catch (e: LineTooLongException) {
                yield(Item.BadLine(file, e))
                continue
            }
            if (line.isBlank()) continue
            val item = try {
                Item.Entry(YantjaArchiveFormat.json.decodeFromString(ArchiveEntry.serializer(), line))
            } catch (e: SerializationException) {
                Item.BadLine(file, e)
            } catch (e: IllegalArgumentException) {
                Item.BadLine(file, e)
            }
            yield(item)
        }
    }

    /** Reads the current zip entry as text, refusing more than [maxChars]. */
    private fun readText(zip: ZipInputStream, maxChars: Int): String {
        val reader = InputStreamReader(NonClosing(zip), Charsets.UTF_8)
        val out = StringBuilder()
        val buffer = CharArray(BUFFER)
        while (true) {
            val read = reader.read(buffer)
            if (read < 0) break
            if (out.length + read > maxChars) throw IOException("A file in the archive is too large")
            out.append(buffer, 0, read)
        }
        return out.toString()
    }

    class LineTooLongException : IOException("A line in the archive is too long")

    /** Splits text into lines without ever holding more than [maxChars] of one; a longer line is skipped whole. */
    private class LineReader(private val reader: Reader, private val maxChars: Int) {
        private val buffer = CharArray(BUFFER)
        private var position = 0
        private var limit = 0

        fun next(): String? {
            val line = StringBuilder()
            var tooLong = false
            while (true) {
                if (position == limit) {
                    limit = reader.read(buffer)
                    position = 0
                    if (limit <= 0) {
                        limit = 0
                        if (tooLong) throw LineTooLongException()
                        return line.takeIf { it.isNotEmpty() }?.toString()
                    }
                }
                var end = position
                while (end < limit && buffer[end] != '\n') end++
                if (!tooLong) {
                    if (line.length + (end - position) > maxChars) {
                        tooLong = true
                        line.setLength(0)
                    } else {
                        line.append(buffer, position, end - position)
                    }
                }
                if (end < limit) {
                    position = end + 1
                    if (tooLong) throw LineTooLongException()
                    return line.toString()
                }
                position = limit
            }
        }
    }

    /** Streams that must survive the reader wrapped around them being closed. */
    private class NonClosing(input: InputStream) : FilterInputStream(input) {
        override fun close() = Unit
    }

    private class Counting(input: InputStream, private val onBytesRead: (Long) -> Unit) : FilterInputStream(input) {
        private var count = 0L
        private var reported = 0L

        override fun read(): Int = super.read().also { if (it >= 0) advance(1) }

        override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also {
            if (it > 0) advance(it.toLong())
        }

        override fun skip(n: Long): Long = super.skip(n).also { advance(it) }

        private fun advance(by: Long) {
            count += by
            if (count - reported >= REPORT_EVERY) {
                reported = count
                onBytesRead(count)
            }
        }
    }

    companion object {
        /** The same cap the Day One importer puts on one entry. */
        const val MAX_LINE_CHARS = 64 * 1024 * 1024

        /** For manifest.json, journals.json and tags.json, which are small. */
        private const val MAX_FILE_CHARS = 32 * 1024 * 1024
        private const val BUFFER = 64 * 1024
        private const val REPORT_EVERY = 256L * 1024
        private val entriesFile = Regex("""^entries/[^/]+\.jsonl$""")

        internal fun isEntriesFile(name: String) = entriesFile.matches(name)

        /** Whether [open] gives a Yantja archive: a zip whose first file is a Yantja manifest. */
        fun isYantjaArchive(open: () -> InputStream): Boolean = try {
            YantjaArchiveReader(open).manifest()
            true
        } catch (e: NewerFormatException) {
            true
        } catch (e: IOException) {
            false
        }
    }
}
