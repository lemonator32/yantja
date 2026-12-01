package com.yantja.app.feature.export.share

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import com.yantja.app.R
import com.yantja.app.core.archive.ExportItem
import com.yantja.app.core.archive.ExportScope
import com.yantja.app.core.archive.ExportSource
import com.yantja.app.core.data.AttachmentRepository
import com.yantja.app.core.database.YantjaDatabase
import com.yantja.app.core.model.AttachmentKind
import com.yantja.app.core.model.MediaRef
import com.yantja.app.feature.export.markdown.MarkdownNames
import com.yantja.app.feature.export.pdf.PdfExporter
import com.yantja.app.feature.export.pdf.PdfLabels
import com.yantja.app.feature.export.pdf.PdfOptions
import com.yantja.app.feature.export.pdf.PdfPageSize
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** How an entry is shared. */
enum class ShareFormat {
    /** The text, with the photos as files. */
    Text,

    /** A one-entry PDF. */
    Pdf,
}

data class ShareOptions(
    val format: ShareFormat = ShareFormat.Text,
    /** Leave out the entry's place and the GPS position in its photos. */
    val removeLocation: Boolean = true,
)

/**
 * Shares one entry with another app through the system share sheet (docs/EXPORT_AND_BACKUP.md, "Implementation
 * notes"). Files are copied into the cache's `share/` folder and handed over with a temporary read grant from the
 * FileProvider; the media store itself is never exposed. Each share replaces the previous one's files.
 */
@Singleton
class ShareRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val database: YantjaDatabase,
    private val attachments: AttachmentRepository,
) {
    private val dir get() = File(context.cacheDir, SHARE_DIR)

    /** The content URI handed out for a shared file; replaceable in tests. */
    internal var uriFor: (File) -> Uri = { FileProvider.getUriForFile(context, "${context.packageName}.files", it) }

    /** Builds the share intent for [entryId], or null when the entry is gone. */
    suspend fun intentFor(entryId: String, options: ShareOptions): Intent? = withContext(Dispatchers.IO) {
        val item = load(entryId) ?: return@withContext null
        dir.deleteRecursively()
        dir.mkdirs()
        val locale = context.resources.configuration.locales[0]
        val text = ShareText.of(item, includePlace = !options.removeLocation, locale = locale)
        val files = when (options.format) {
            ShareFormat.Text -> photos(item, options.removeLocation)
            ShareFormat.Pdf -> listOf(pdf(item, options, locale))
        }
        val uris = files.map(uriFor)
        build(text, uris, options.format)
    }

    private suspend fun load(entryId: String): ExportItem? {
        val source = ExportSource(database)
        val scope = ExportScope(entryId = entryId)
        var found: ExportItem? = null
        for ((journal, _) in source.journals(scope)) {
            source.forEachPage(scope, journal.id) { page -> found = found ?: page.firstOrNull() }
        }
        return found
    }

    /** Copies of the entry's photos, named for the order they appear in. */
    private fun photos(item: ExportItem, removeLocation: Boolean): List<File> = item.attachments
        .filter { AttachmentKind.of(it.kind) == AttachmentKind.Photo && it.sha256 != null }
        .sortedBy { it.sortOrder }
        .mapIndexedNotNull { index, attachment ->
            val source = attachments.media.fileFor(MediaRef(attachment.sha256!!, attachment.extension))
            if (!source.isFile) return@mapIndexedNotNull null
            val copy = File(dir, "${base(item)}-${index + 1}.${attachment.extension}")
            source.copyTo(copy, overwrite = true)
            if (removeLocation) runCatching { PhotoLocation.strip(copy) }.getOrNull() else copy
        }

    private suspend fun pdf(item: ExportItem, options: ShareOptions, locale: java.util.Locale): File {
        val file = File(dir, "${base(item)}.pdf")
        val pdfOptions = PdfOptions(
            pageSize = PdfPageSize.defaultFor(locale),
            includePlace = !options.removeLocation,
        )
        // Photos are re-encoded into the PDF from their pixels, so no location inside them goes along.
        PdfExporter(database, attachments.media, labels(), locale)
            .write(file.outputStream(), ExportScope(entryId = item.entry.id), pdfOptions)
        return file
    }

    private fun labels() = PdfLabels(
        video = context.getString(R.string.export_pdf_video),
        audio = context.getString(R.string.export_pdf_audio),
        pdf = context.getString(R.string.export_pdf_document),
    )

    private fun base(item: ExportItem) = MarkdownNames.fileBase(item.entry.localDate, item.entry.body)

    private fun build(text: String, uris: List<Uri>, format: ShareFormat): Intent {
        val send = when {
            uris.isEmpty() -> Intent(Intent.ACTION_SEND).setType("text/plain")
            uris.size == 1 -> Intent(Intent.ACTION_SEND)
                .setType(if (format == ShareFormat.Pdf) "application/pdf" else "image/*")
                .putExtra(Intent.EXTRA_STREAM, uris.single())
            else -> Intent(Intent.ACTION_SEND_MULTIPLE)
                .setType("image/*")
                .putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
        }
        send.putExtra(Intent.EXTRA_TEXT, text)
        if (uris.isNotEmpty()) {
            // The grant rides on the clip data, which the chooser passes on to the app picked.
            val clip = ClipData.newRawUri(null, uris.first())
            uris.drop(1).forEach { clip.addItem(ClipData.Item(it)) }
            send.clipData = clip
            send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(send, null)
    }

    private companion object {
        const val SHARE_DIR = "share"
    }
}
