package com.yantja.app.core.data

import android.content.ContentResolver
import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.webkit.MimeTypeMap
import androidx.exifinterface.media.ExifInterface
import androidx.room.withTransaction
import com.yantja.app.core.database.YantjaDatabase
import com.yantja.app.core.media.MediaFiles
import com.yantja.app.core.model.Attachment
import com.yantja.app.core.model.AttachmentKind
import com.yantja.app.core.model.Entry
import com.yantja.app.core.model.Ids
import com.yantja.app.core.model.MediaRef
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import java.time.Clock
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

@Singleton
class AttachmentRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val database: YantjaDatabase,
    private val clock: Clock,
) {
    private val dao = database.attachmentDao()
    private val resolver: ContentResolver get() = context.contentResolver
    val media = MediaFiles(context.filesDir)

    fun observeForEntry(entryId: String): Flow<List<Attachment>> =
        dao.observeForEntry(entryId).map { list -> list.map { it.toModel() } }

    suspend fun get(id: String): Attachment? = dao.get(id)?.toModel()

    fun fileFor(ref: MediaRef): File = media.fileFor(ref)

    /**
     * Copies the photo at [uri] into the media store and attaches it to [entry]. The original bytes are kept
     * untouched: no re-encoding and no EXIF stripping (docs/DATA_MODEL.md). If [entry] has no row yet, one is
     * created first, since an attachment needs an entry to belong to.
     */
    suspend fun addPhoto(entry: Entry, uri: Uri): Attachment = withContext(Dispatchers.IO) {
        val mimeType = resolver.getType(uri) ?: "image/jpeg"
        val extension = MimeTypeMap.getSingleton().getExtensionFromMimeType(mimeType)
            ?: uri.lastPathSegment?.substringAfterLast('.', "")?.takeIf { it.length in 1..5 }
            ?: "jpg"
        val stored = resolver.openInputStream(uri)?.use { media.store(it, extension) }
            ?: throw IOException("Cannot read $uri")
        val file = media.fileFor(stored.ref)
        val facts = PhotoFacts.read(file)
        val now = clock.instant()
        database.withTransaction {
            dao.insertEntryIfAbsent(entry.toEntity())
            val attachment = Attachment(
                id = Ids.newId(),
                entryId = entry.id,
                kind = AttachmentKind.Photo,
                media = stored.ref,
                mimeType = mimeType,
                sizeBytes = stored.sizeBytes,
                sortOrder = dao.nextSortOrder(entry.id),
                createdAt = now,
                width = facts.width,
                height = facts.height,
                capturedAt = facts.capturedAt?.atZone(entry.timeZone)?.toInstant(),
                latitude = facts.latitude,
                longitude = facts.longitude,
            )
            dao.insert(attachment.toEntity())
            attachment
        }
    }

    /** Removes the rows for [ids]; their files go later, in [collectGarbage], since other rows may share them. */
    suspend fun delete(entryId: String, ids: Collection<String>) {
        if (ids.isNotEmpty()) dao.delete(entryId, ids.toList())
    }

    /** Deletes media files no attachment row refers to any more. */
    suspend fun collectGarbage(): Int {
        val referenced = dao.referencedHashes().toSet()
        return withContext(Dispatchers.IO) { media.collectGarbage(referenced, clock.millis()) }
    }
}

/** What a photo file says about itself. Dimensions are as displayed, after EXIF rotation. */
internal data class PhotoFacts(
    val width: Int?,
    val height: Int?,
    val capturedAt: LocalDateTime?,
    val latitude: Double?,
    val longitude: Double?,
) {
    companion object {
        private val exifDate = DateTimeFormatter.ofPattern("yyyy:MM:dd HH:mm:ss")

        fun read(file: File): PhotoFacts {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, bounds)
            val exif = runCatching { ExifInterface(file) }.getOrNull()
            val rotated = exif?.rotationDegrees.let { it == 90 || it == 270 }
            val w = bounds.outWidth.takeIf { it > 0 }
            val h = bounds.outHeight.takeIf { it > 0 }
            val latLong = exif?.latLong
            val original = exif?.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)
            val captured = (original ?: exif?.getAttribute(ExifInterface.TAG_DATETIME))
                ?.let { runCatching { LocalDateTime.parse(it.trim(), exifDate) }.getOrNull() }
            return PhotoFacts(
                width = if (rotated) h else w,
                height = if (rotated) w else h,
                capturedAt = captured,
                latitude = latLong?.getOrNull(0),
                longitude = latLong?.getOrNull(1),
            )
        }
    }
}
