package com.yantja.app.core.archive

import java.io.File
import java.io.FilterOutputStream
import java.io.OutputStream
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Helpers every zip-writing export shares. */
object ZipWriting {
    /** Writes [text] as a compressed entry. */
    fun ZipOutputStream.writeText(name: String, text: String) {
        putNextEntry(ZipEntry(name))
        write(text.toByteArray(Charsets.UTF_8))
        closeEntry()
    }

    /** Opens a compressed entry and hands [block] a stream that does not close the zip. */
    inline fun ZipOutputStream.writeEntry(name: String, block: (OutputStream) -> Unit) {
        putNextEntry(ZipEntry(name))
        block(NonClosing(this))
        closeEntry()
    }

    /**
     * Writes [file] uncompressed. Photos and videos are already compressed; deflating them costs time for nothing.
     * A stored entry needs its size and CRC up front, so the file is read twice; it is local, so that is cheap.
     */
    fun ZipOutputStream.writeStored(name: String, file: File) {
        val crc = CRC32()
        val buffer = ByteArray(BUFFER)
        file.inputStream().use { input ->
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                crc.update(buffer, 0, read)
            }
        }
        val entry = ZipEntry(name).apply {
            method = ZipEntry.STORED
            size = file.length()
            compressedSize = file.length()
            this.crc = crc.value
        }
        putNextEntry(entry)
        file.inputStream().use { it.copyTo(this, BUFFER) }
        closeEntry()
    }

    @PublishedApi
    internal class NonClosing(out: OutputStream) : FilterOutputStream(out) {
        override fun write(b: ByteArray, off: Int, len: Int) = out.write(b, off, len)

        override fun close() = flush()
    }

    private const val BUFFER = 64 * 1024
}

/** Something an export could not include. */
data class ExportProblem(val kind: Kind, val entryId: String? = null, val detail: String? = null) {
    enum class Kind {
        /** An attachment's file is not in the media store. */
        MissingMedia,
    }
}

/** What an export wrote. */
data class ExportResult(
    val journals: Int,
    val entries: Int,
    val mediaFiles: Int,
    val problems: List<ExportProblem> = emptyList(),
)

/** Progress through an export: [done] of [total] steps (entries, then media files). */
data class ExportProgress(val done: Int, val total: Int) {
    val fraction: Float? get() = if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else null
}
