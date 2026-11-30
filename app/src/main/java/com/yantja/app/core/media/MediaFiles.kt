package com.yantja.app.core.media

import com.yantja.app.core.model.MediaRef
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID

/**
 * Content-addressed attachment files in app-internal storage (docs/DATA_MODEL.md, "Media storage"):
 * `files/media/<first two hex chars>/<sha256>.<extension>`. Identical files are stored once.
 *
 * Files are never deleted inline, because several attachment rows may share one; [collectGarbage] removes the
 * ones no row refers to.
 */
class MediaFiles(filesDir: File) {
    private val root = File(filesDir, "media")
    private val tmp = File(root, "tmp")

    fun fileFor(ref: MediaRef): File = File(File(root, ref.sha256.take(2)), "${ref.sha256}.${ref.extension}")

    /** Streams [input] into the store while hashing it. Returns where it lives and how big it is. */
    fun store(input: InputStream, extension: String): Stored {
        tmp.mkdirs()
        val temp = File(tmp, UUID.randomUUID().toString())
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            val size = DigestInputStream(input, digest).use { hashing ->
                temp.outputStream().use { out -> hashing.copyTo(out) }
            }
            val ref = MediaRef(digest.digest().toHex(), normalizeExtension(extension))
            val target = fileFor(ref)
            if (target.exists()) {
                temp.delete()
            } else {
                target.parentFile!!.mkdirs()
                // Same directory tree and file system, so the rename is atomic: a half-written file is never visible.
                if (!temp.renameTo(target) && !target.exists()) throw IOException("Could not move media into place")
                temp.delete()
            }
            return Stored(ref, size)
        } catch (e: Exception) {
            temp.delete()
            throw e
        }
    }

    /**
     * Deletes stored files whose hash is not in [referenced], and leftovers from interrupted writes. Files newer
     * than [graceMillis] are kept, because a file is written before the row that refers to it.
     */
    fun collectGarbage(referenced: Set<String>, nowMillis: Long, graceMillis: Long = GRACE_MILLIS): Int {
        var deleted = 0
        root.listFiles()?.forEach { dir ->
            dir.listFiles()?.forEach { file ->
                val old = nowMillis - file.lastModified() > graceMillis
                val orphan = dir == tmp || file.nameWithoutExtension !in referenced
                if (old && orphan && file.delete()) deleted++
            }
        }
        return deleted
    }

    data class Stored(val ref: MediaRef, val sizeBytes: Long)

    companion object {
        const val GRACE_MILLIS = 60 * 60 * 1000L

        fun normalizeExtension(extension: String): String =
            extension.lowercase(Locale.ROOT).trimStart('.').filter { it.isLetterOrDigit() }.ifEmpty { "bin" }

        private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
    }
}
