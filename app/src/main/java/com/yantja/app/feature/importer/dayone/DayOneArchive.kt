package com.yantja.app.feature.importer.dayone

import android.util.JsonReader
import android.util.JsonToken
import java.io.Closeable
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Reads a Day One JSON export as a stream, without extracting it (docs/DAY_ONE_IMPORT.md, "Two passes over the
 * stream"). Each read opens the archive afresh through [open], since the source is a stream with no random access.
 *
 * Nothing in the archive is trusted: zip entry names are only matched against patterns, never used as paths, and
 * a single entry's JSON is capped at [maxEntryChars].
 */
class DayOneArchive(
    private val open: () -> InputStream,
    private val maxEntryChars: Long = MAX_ENTRY_CHARS,
) {
    sealed interface JournalItem {
        /** A journal file begins. [name] is the file name without `.json`. */
        data class Start(val name: String) : JournalItem

        data class Entry(val journal: String, val json: JsonObject) : JournalItem

        /** An element of `entries` that is not an object. */
        data class NotAnEntry(val journal: String) : JournalItem

        /** The journal file could not be read past this point. Entries before it were delivered. */
        data class Failed(val journal: String, val error: Exception) : JournalItem
    }

    /**
     * One media file. [stream] is valid only until the sequence moves on, and must not be closed. [md5] is
     * lowercase, taken from the file name.
     */
    class MediaFile(
        val md5: String,
        val extension: String,
        val folder: String,
        val size: Long?,
        val stream: InputStream,
    )

    /** A one-pass read of the archive. Close it when done; it holds the archive open. */
    class Reader<T> internal constructor(private val zip: ZipInputStream, items: Sequence<T>) :
        Iterator<T> by items.iterator(),
        Closeable {
        override fun close() = zip.close()
    }

    /**
     * Reads every journal file, delivering entries one at a time. [onBytesRead] reports how far through the archive
     * the read is.
     */
    fun journals(onBytesRead: (Long) -> Unit = {}): Reader<JournalItem> {
        val zip = openZip(onBytesRead)
        return Reader(
            zip,
            sequence {
                for (entry in zip.entries()) {
                    val name = journalName(entry) ?: continue
                    yield(JournalItem.Start(name))
                    val reader = JsonReader(InputStreamReader(NonClosing(zip), Charsets.UTF_8))
                    reader.isLenient = true
                    // A broken journal file ends that journal, not the read: the zip moves on to its next entry.
                    val failure = try {
                        readEntries(reader, name)
                        null
                    } catch (e: java.util.zip.ZipException) {
                        throw e
                    } catch (e: IOException) {
                        e
                    } catch (e: IllegalStateException) {
                        e
                    } catch (e: NumberFormatException) {
                        e
                    } catch (e: EntryTooLargeException) {
                        e
                    }
                    if (failure != null) yield(JournalItem.Failed(name, failure))
                }
            },
        )
    }

    /** Every media file in the archive. Each file's stream is valid until the reader moves on. */
    fun media(onBytesRead: (Long) -> Unit = {}): Reader<MediaFile> {
        val zip = openZip(onBytesRead)
        return Reader(
            zip,
            sequence {
                for (entry in zip.entries()) {
                    val file = mediaFile(entry, zip) ?: continue
                    yield(file)
                }
            },
        )
    }

    private fun openZip(onBytesRead: (Long) -> Unit): ZipInputStream {
        val input = open()
        return try {
            ZipInputStream(Counting(input.buffered(BUFFER), onBytesRead))
        } catch (e: Exception) {
            input.close()
            throw e
        }
    }

    private fun ZipInputStream.entries(): Sequence<ZipEntry> = generateSequence { nextEntry }

    private suspend fun SequenceScope<JournalItem>.readEntries(reader: JsonReader, journal: String) {
        if (reader.peek() != JsonToken.BEGIN_OBJECT) throw IllegalStateException("Not a Day One journal")
        reader.beginObject()
        while (reader.hasNext()) {
            if (reader.nextName() != "entries" || reader.peek() != JsonToken.BEGIN_ARRAY) {
                reader.skipValue()
                continue
            }
            reader.beginArray()
            while (reader.hasNext()) {
                if (reader.peek() == JsonToken.BEGIN_OBJECT) {
                    yield(JournalItem.Entry(journal, readElement(reader, Budget(maxEntryChars)) as JsonObject))
                } else {
                    reader.skipValue()
                    yield(JournalItem.NotAnEntry(journal))
                }
            }
            reader.endArray()
        }
        reader.endObject()
    }

    private class Budget(var remaining: Long) {
        fun spend(chars: Int) {
            remaining -= chars
            if (remaining < 0) throw EntryTooLargeException()
        }
    }

    private fun readElement(reader: JsonReader, budget: Budget): JsonElement = when (reader.peek()) {
        JsonToken.BEGIN_OBJECT -> {
            val map = LinkedHashMap<String, JsonElement>()
            reader.beginObject()
            while (reader.hasNext()) {
                val key = reader.nextName()
                budget.spend(key.length)
                map[key] = readElement(reader, budget)
            }
            reader.endObject()
            JsonObject(map)
        }
        JsonToken.BEGIN_ARRAY -> {
            val list = ArrayList<JsonElement>()
            reader.beginArray()
            while (reader.hasNext()) list += readElement(reader, budget)
            reader.endArray()
            JsonArray(list)
        }
        JsonToken.STRING -> JsonPrimitive(reader.nextString().also { budget.spend(it.length) })
        JsonToken.NUMBER -> {
            val text = reader.nextString()
            budget.spend(text.length)
            JsonPrimitive(text.toLongOrNull() ?: text.toBigDecimal())
        }
        JsonToken.BOOLEAN -> JsonPrimitive(reader.nextBoolean())
        JsonToken.NULL -> {
            reader.nextNull()
            JsonNull
        }
        else -> throw IllegalStateException("Unexpected ${reader.peek()}")
    }

    class EntryTooLargeException : Exception("An entry is too large to import")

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
        const val MAX_ENTRY_CHARS = 64L * 1024 * 1024
        private const val BUFFER = 64 * 1024
        private const val REPORT_EVERY = 256L * 1024
        private val mediaFolders = setOf("photos", "videos", "audios", "pdfs")
        private val md5Name = Regex("""^([0-9a-fA-F]{32})(?:\.([A-Za-z0-9]{1,10}))?$""")

        /** The journal name for a `.json` entry outside the media folders, or null for anything else. */
        internal fun journalName(entry: ZipEntry): String? {
            if (entry.isDirectory) return null
            val segments = entry.name.split('/').filter { it.isNotEmpty() }
            val file = segments.lastOrNull() ?: return null
            if (!file.lowercase(Locale.ROOT).endsWith(".json") || file.startsWith("._")) return null
            if (segments.dropLast(1).any { it.lowercase(Locale.ROOT) in mediaFolders || it == "__MACOSX" }) return null
            return file.dropLast(".json".length).takeIf { it.isNotBlank() }
        }

        private fun mediaFile(entry: ZipEntry, zip: ZipInputStream): MediaFile? {
            if (entry.isDirectory) return null
            val segments = entry.name.split('/').filter { it.isNotEmpty() }
            if (segments.size < 2 || "__MACOSX" in segments) return null
            val folder = segments[segments.size - 2].lowercase(Locale.ROOT)
            if (folder !in mediaFolders) return null
            val match = md5Name.matchEntire(segments.last()) ?: return null
            return MediaFile(
                md5 = match.groupValues[1].lowercase(Locale.ROOT),
                extension = match.groupValues[2].lowercase(Locale.ROOT),
                folder = folder,
                size = entry.size.takeIf { it >= 0 },
                stream = NonClosing(zip),
            )
        }
    }
}
