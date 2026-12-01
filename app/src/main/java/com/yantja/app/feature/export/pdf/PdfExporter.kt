package com.yantja.app.feature.export.pdf

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Typeface
import android.text.Layout
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextPaint
import android.text.style.ForegroundColorSpan
import android.text.style.LeadingMarginSpan
import android.text.style.StrikethroughSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import android.text.style.UnderlineSpan
import androidx.exifinterface.media.ExifInterface
import com.yantja.app.core.archive.ExportItem
import com.yantja.app.core.archive.ExportProblem
import com.yantja.app.core.archive.ExportProgress
import com.yantja.app.core.archive.ExportResult
import com.yantja.app.core.archive.ExportScope
import com.yantja.app.core.archive.ExportSource
import com.yantja.app.core.database.AttachmentEntity
import com.yantja.app.core.database.YantjaDatabase
import com.yantja.app.core.markdown.AttachmentBlock
import com.yantja.app.core.markdown.BlockStyle
import com.yantja.app.core.markdown.CodeBlock
import com.yantja.app.core.markdown.DividerBlock
import com.yantja.app.core.markdown.InlineStyle
import com.yantja.app.core.markdown.MarkdownParser
import com.yantja.app.core.markdown.MarkdownText
import com.yantja.app.core.markdown.RawBlock
import com.yantja.app.core.markdown.RichText
import com.yantja.app.core.markdown.TextBlock
import com.yantja.app.core.media.MediaFiles
import com.yantja.app.core.model.AttachmentKind
import com.yantja.app.core.model.MediaRef
import java.io.File
import java.io.OutputStream
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Writes entries as a PDF for reading and printing (docs/EXPORT_AND_BACKUP.md, "PDF"), with the platform's
 * [android.graphics.pdf.PdfDocument]. Each journal starts on a new page; each entry is its date, optionally its
 * place and tags, then its text, laid out from the same blocks the editor shows. Drafts and trash are left out.
 *
 * Blocking: call from a background thread. The document is held until it is written, so memory grows with the
 * number of pages; photos are scaled down to print resolution to keep that in check.
 */
class PdfExporter(
    database: YantjaDatabase,
    private val media: MediaFiles,
    private val labels: PdfLabels,
    private val locale: Locale = Locale.getDefault(),
) {
    private val source = ExportSource(database)

    suspend fun write(
        out: OutputStream,
        scope: ExportScope,
        options: PdfOptions = PdfOptions(),
        onProgress: (ExportProgress) -> Unit = {},
    ): ExportResult {
        val sink = PdfDocumentSink()
        try {
            val result = render(sink, scope, options, onProgress)
            out.use { sink.document.writeTo(it) }
            return result
        } finally {
            sink.document.close()
        }
    }

    /** Lays every entry in [scope] out onto [sink]'s pages. */
    internal suspend fun render(
        sink: PageSink,
        scope: ExportScope,
        options: PdfOptions,
        onProgress: (ExportProgress) -> Unit = {},
    ): ExportResult {
        val readScope = scope.copy(includeHidden = false)
        val journals = source.journals(readScope).filter { it.second > 0 }
        val total = journals.sumOf { it.second }
        val paints = Paints()
        val pager = PdfPager(sink, options.pageSize, paints.footer)
        val renderer = EntryRenderer(pager, paints, options)
        var written = 0
        for ((journal, _) in journals) {
            pager.breakPage()
            if (scope.entryId == null) {
                pager.text(PdfPager.layout(journal.name, paints.journal, pager.contentWidth))
                pager.space(JOURNAL_GAP)
            }
            source.forEachPage(readScope, journal.id) { page ->
                for (item in page) {
                    currentCoroutineContext().ensureActive()
                    renderer.entry(item)
                    onProgress(ExportProgress(++written, total))
                }
            }
        }
        pager.finish()
        return ExportResult(journals.size, written, renderer.photos, renderer.problems)
    }

    private class Paints {
        val body = text(BODY_SIZE)
        val quote = text(BODY_SIZE, color = GREY)
        val code = text(CODE_SIZE, Typeface.MONOSPACE)
        val meta = text(META_SIZE, color = GREY)
        val caption = text(META_SIZE, Typeface.create(Typeface.DEFAULT, Typeface.ITALIC), GREY)
        val date = text(DATE_SIZE, Typeface.DEFAULT_BOLD)
        val journal = text(JOURNAL_SIZE, Typeface.DEFAULT_BOLD)
        val footer = text(META_SIZE, color = GREY)
        val headings = HEADING_SIZES.map { text(it, Typeface.DEFAULT_BOLD) }
        val rule = Paint().apply {
            color = RULE
            strokeWidth = 0.5f
        }
        val fill = Paint().apply { color = CODE_BACKGROUND }
        val bar = Paint().apply { color = RULE }

        private fun text(size: Float, typeface: Typeface = Typeface.DEFAULT, color: Int = Color.BLACK) =
            TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = size
                this.typeface = typeface
                this.color = color
            }
    }

    private inner class EntryRenderer(
        private val pager: PdfPager,
        private val paints: Paints,
        private val options: PdfOptions,
    ) {
        val problems = mutableListOf<ExportProblem>()
        var photos = 0
            private set
        private val width = pager.contentWidth
        private val dateFormat = DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL).withLocale(locale)
        private val timeFormat = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale)
        private var first = true

        fun entry(item: ExportItem) {
            if (!first) {
                pager.space(ENTRY_GAP / 2)
                pager.rule(paints.rule)
                pager.space(ENTRY_GAP / 2)
            }
            first = false
            pager.keepRoom(KEEP_WITH_NEXT)
            header(item)

            val attachments = item.attachments.associateBy { it.id }
            val shown = HashSet<String>()
            var previousWasList = false
            for (block in MarkdownParser().parse(item.entry.body).blocks) {
                val isList = block is TextBlock && block.style is BlockStyle.ListItem
                pager.space(if (isList && previousWasList) LIST_GAP else BLOCK_GAP)
                previousWasList = isList
                when (block) {
                    is TextBlock -> text(block)
                    is CodeBlock -> code(block.code)
                    is DividerBlock -> pager.rule(paints.rule)
                    is RawBlock -> plain(MarkdownText.plainText(block.markdown), paints.body)
                    is AttachmentBlock -> {
                        val attachment = attachments[block.attachmentId]
                        if (attachment == null) {
                            plain(block.caption, paints.caption)
                        } else {
                            shown += attachment.id
                            attachment(item, attachment, block.caption)
                        }
                    }
                }
            }
            // Attachments the text does not place are still the entry's; they go after it.
            item.attachments.filter { it.id !in shown }.sortedBy { it.sortOrder }.forEach {
                pager.space(BLOCK_GAP)
                attachment(item, it, "")
            }
        }

        private fun header(item: ExportItem) {
            val entry = item.entry
            val zone = runCatching { ZoneId.of(entry.timeZone) }.getOrDefault(ZoneId.of("UTC"))
            val at = Instant.ofEpochMilli(entry.entryAt).atZone(zone)
            val date = dateFormat.format(at).let { if (entry.isAllDay) it else "$it, ${timeFormat.format(at)}" }
            plain(date, paints.date)
            if (options.includeMetadata) {
                val place = listOfNotNull(entry.placeName, entry.locality, entry.country)
                    .filter { it.isNotBlank() }
                    .distinct()
                    .joinToString(", ")
                val parts = listOfNotNull(
                    "★".takeIf { entry.isFavorite },
                    place.takeIf { options.includePlace && it.isNotBlank() },
                    item.tags.joinToString(" ") { "#${it.name}" }.ifBlank { null },
                )
                if (parts.isNotEmpty()) plain(parts.joinToString("  ·  "), paints.meta)
            }
        }

        private fun text(block: TextBlock) {
            val style = block.style
            when (style) {
                is BlockStyle.Heading -> {
                    val paint = paints.headings[(style.level - 1).coerceIn(0, paints.headings.lastIndex)]
                    pager.keepRoom(paint.textSize * 2 + KEEP_WITH_NEXT / 2)
                    pager.text(PdfPager.layout(spannable(block.text), paint, width))
                }
                BlockStyle.Quote -> pager.text(
                    PdfPager.layout(spannable(block.text), paints.quote, width - QUOTE_INDENT.toInt()),
                    indent = QUOTE_INDENT,
                ) { canvas, top, bottom ->
                    val x = pager.margin + QUOTE_BAR / 2
                    canvas.drawRect(x - QUOTE_BAR / 2, top, x + QUOTE_BAR / 2, bottom, paints.bar)
                }
                is BlockStyle.ListItem -> {
                    val prefix = when (style) {
                        is BlockStyle.Bullet -> "•  "
                        is BlockStyle.Numbered -> "${style.number}${style.delimiter}  "
                        is BlockStyle.Check -> if (style.checked) "☑  " else "☐  "
                    }
                    val indent = (block.indent * LIST_INDENT).toInt()
                    val text = SpannableStringBuilder(prefix).append(spannable(block.text))
                    val hang = indent + paints.body.measureText(prefix).toInt()
                    val margin = LeadingMarginSpan.Standard(indent, hang)
                    text.setSpan(margin, 0, text.length, Spanned.SPAN_INCLUSIVE_INCLUSIVE)
                    pager.text(PdfPager.layout(text, paints.body, width))
                }
                BlockStyle.Paragraph -> pager.text(PdfPager.layout(spannable(block.text), paints.body, width))
            }
        }

        private fun code(code: String) {
            val layout = PdfPager.layout(code.ifEmpty { " " }, paints.code, width - 2 * CODE_PADDING.toInt())
            pager.space(CODE_PADDING)
            pager.text(layout, indent = CODE_PADDING) { canvas, top, bottom ->
                val pad = CODE_PADDING / 2
                canvas.drawRect(pager.margin, top - pad, pager.margin + width, bottom + pad, paints.fill)
            }
            pager.space(CODE_PADDING)
        }

        private fun plain(text: String, paint: TextPaint, align: Layout.Alignment = Layout.Alignment.ALIGN_NORMAL) {
            if (text.isBlank()) return
            pager.text(PdfPager.layout(text, paint, width, align))
        }

        private fun attachment(item: ExportItem, attachment: AttachmentEntity, caption: String) {
            val kind = AttachmentKind.of(attachment.kind)
            if (kind != AttachmentKind.Photo) {
                val label = when (kind) {
                    AttachmentKind.Video -> labels.video
                    AttachmentKind.Audio -> labels.audio
                    else -> labels.pdf
                }
                plain(if (caption.isBlank()) "[$label]" else "[$label] $caption", paints.meta)
                return
            }
            if (!options.includePhotos) return
            val sha = attachment.sha256
            val file = sha?.let { media.fileFor(MediaRef(it, attachment.extension)) }
            val image = file?.takeIf { it.isFile }?.let { PdfImages.load(it, MAX_IMAGE_PX) }
            if (image == null) {
                if (file == null || !file.isFile) {
                    problems += ExportProblem(ExportProblem.Kind.MissingMedia, item.entry.id, sha)
                }
                plain(caption, paints.caption, Layout.Alignment.ALIGN_CENTER)
                return
            }
            // At most the page width, a little over half its height, and no bigger than the photo at 96 dpi.
            val natural = POINTS_PER_PIXEL
            val scale = minOf(
                width / image.naturalWidth.toFloat(),
                pager.contentHeight * MAX_IMAGE_HEIGHT / image.naturalHeight,
                natural,
            )
            pager.image(image.bitmap, image.naturalWidth * scale, image.naturalHeight * scale)
            photos++
            if (caption.isNotBlank()) {
                pager.space(CAPTION_GAP)
                plain(caption, paints.caption, Layout.Alignment.ALIGN_CENTER)
            }
        }

        private fun spannable(text: RichText): CharSequence {
            val out = SpannableStringBuilder(text.text)
            for (span in text.spans) {
                val styles: List<Any> = when (val style = span.style) {
                    InlineStyle.Bold -> listOf(StyleSpan(Typeface.BOLD))
                    InlineStyle.Italic -> listOf(StyleSpan(Typeface.ITALIC))
                    InlineStyle.Strikethrough -> listOf(StrikethroughSpan())
                    InlineStyle.Code -> listOf(TypefaceSpan("monospace"))
                    is InlineStyle.Link -> listOf(ForegroundColorSpan(LINK), UnderlineSpan()).takeIf {
                        !style.destination.startsWith("yantja:")
                    }.orEmpty()
                    InlineStyle.Raw -> emptyList()
                }
                styles.forEach { out.setSpan(it, span.start, span.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
            }
            return out
        }
    }

    private companion object {
        const val BODY_SIZE = 11f
        const val CODE_SIZE = 9.5f
        const val META_SIZE = 9f
        const val DATE_SIZE = 13f
        const val JOURNAL_SIZE = 24f
        val HEADING_SIZES = listOf(18f, 16f, 14f, 12.5f, 12f, 11.5f)
        const val BLOCK_GAP = 7f
        const val LIST_GAP = 2f
        const val ENTRY_GAP = 28f
        const val JOURNAL_GAP = 18f
        const val CAPTION_GAP = 3f
        const val KEEP_WITH_NEXT = 72f
        const val QUOTE_INDENT = 14f
        const val QUOTE_BAR = 2f
        const val LIST_INDENT = 16f
        const val CODE_PADDING = 6f
        const val MAX_IMAGE_HEIGHT = 0.6f
        const val POINTS_PER_PIXEL = 0.75f

        // About 150 dpi across the page width.
        const val MAX_IMAGE_PX = 1200
        const val GREY = 0xFF5F6368.toInt()
        const val RULE = 0xFFC4C7C5.toInt()
        const val CODE_BACKGROUND = 0xFFF1F3F4.toInt()
        const val LINK = 0xFF1A5FB4.toInt()
    }
}

/** Loads photos for the PDF: scaled down on decode, and turned the right way up. */
internal object PdfImages {
    class Loaded(val bitmap: Bitmap, val naturalWidth: Int, val naturalHeight: Int)

    fun load(file: File, maxPx: Int): Loaded? = try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            null
        } else {
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxPx) sample *= 2
            BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
                ?.let { orient(file, it, bounds.outWidth, bounds.outHeight) }
        }
    } catch (e: OutOfMemoryError) {
        null
    }

    private fun orient(file: File, bitmap: Bitmap, width: Int, height: Int): Loaded {
        val exif = runCatching { ExifInterface(file) }.getOrNull()
        val rotation = exif?.rotationDegrees ?: 0
        val flipped = exif?.isFlipped ?: false
        val turned = rotation == 90 || rotation == 270
        val natural = if (turned) height to width else width to height
        if (rotation == 0 && !flipped) return Loaded(bitmap, natural.first, natural.second)
        val matrix = Matrix().apply {
            if (flipped) postScale(-1f, 1f)
            postRotate(rotation.toFloat())
        }
        val oriented = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        if (oriented !== bitmap) bitmap.recycle()
        return Loaded(oriented, natural.first, natural.second)
    }
}
