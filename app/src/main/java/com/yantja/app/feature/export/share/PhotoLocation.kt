package com.yantja.app.feature.export.share

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.io.IOException
import java.util.Locale

/**
 * Removes location from a copy of a photo before it is shared (docs/EXPORT_AND_BACKUP.md, "Implementation notes").
 *
 * JPEG, PNG and WebP have their GPS tags cleared in place, which keeps everything else (camera, orientation). Any
 * other format, or a file whose location is still there afterwards, is re-encoded as a JPEG from its pixels, which
 * drops all metadata; the photo is turned upright first, since the orientation tag goes too.
 */
object PhotoLocation {
    /** Every GPS tag ExifInterface knows, found once by name so that none is missed. */
    private val gpsTags: List<String> by lazy {
        ExifInterface::class.java.fields
            .filter { it.name.startsWith("TAG_GPS_") && it.type == String::class.java }
            .mapNotNull { it.get(null) as? String }
            .distinct()
    }

    private val editable = setOf("jpg", "jpeg", "png", "webp")

    /** Strips location from [file] and returns the file to share: [file] itself, or a JPEG beside it. */
    fun strip(file: File): File {
        if (file.extension.lowercase(Locale.ROOT) in editable) {
            val cleared = runCatching {
                val exif = ExifInterface(file)
                gpsTags.forEach { exif.setAttribute(it, null) }
                exif.saveAttributes()
                !hasLocation(file)
            }.getOrDefault(false)
            if (cleared) return file
        }
        return reencode(file)
    }

    fun hasLocation(file: File): Boolean = runCatching {
        val exif = ExifInterface(file)
        exif.latLong != null || gpsTags.any { exif.getAttribute(it) != null && it != ExifInterface.TAG_GPS_VERSION_ID }
    }.getOrDefault(false)

    private fun reencode(file: File): File {
        val bitmap = BitmapFactory.decodeFile(file.path) ?: throw IOException("Cannot read ${file.name}")
        val exif = runCatching { ExifInterface(file) }.getOrNull()
        val matrix = Matrix().apply {
            if (exif?.isFlipped == true) postScale(-1f, 1f)
            postRotate((exif?.rotationDegrees ?: 0).toFloat())
        }
        val upright = if (matrix.isIdentity) {
            bitmap
        } else {
            Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        }
        val out = File(file.parentFile, file.nameWithoutExtension + ".jpg")
        try {
            out.outputStream().use { upright.compress(Bitmap.CompressFormat.JPEG, QUALITY, it) }
        } finally {
            if (upright !== bitmap) upright.recycle()
            bitmap.recycle()
        }
        if (out != file) file.delete()
        return out
    }

    private const val QUALITY = 92
}
