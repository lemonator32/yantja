package com.yantja.app.feature.export.pdf

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint

/** Where pages come from: a [PdfDocument] in the app, anything with a canvas in tests. */
interface PageSink {
    fun startPage(number: Int, width: Int, height: Int): Canvas

    fun finishPage()
}

class PdfDocumentSink : PageSink {
    val document = PdfDocument()
    private var page: PdfDocument.Page? = null

    override fun startPage(number: Int, width: Int, height: Int): Canvas {
        val started = document.startPage(PdfDocument.PageInfo.Builder(width, height, number).create())
        page = started
        return started.canvas
    }

    override fun finishPage() {
        page?.let(document::finishPage)
        page = null
    }
}

/**
 * Lays content down a page and starts a new one when it runs out. Text is split between pages at line boundaries;
 * a picture moves to the next page whole. Coordinates are PDF points.
 */
internal class PdfPager(private val sink: PageSink, val size: PdfPageSize, private val footerPaint: TextPaint) {
    val margin = MARGIN
    val contentWidth: Int = (size.widthPt - 2 * MARGIN).toInt()
    val contentHeight: Float = size.heightPt - 2 * MARGIN - FOOTER
    private val top = MARGIN
    private val bottom = size.heightPt - MARGIN - FOOTER

    var pages = 0
        private set
    private var canvas: Canvas? = null
    private var y = top
    private val pageBitmaps = mutableListOf<Bitmap>()

    private val remaining: Float get() = bottom - y

    /** Nothing has been drawn on the current page yet (or there is none). */
    private val atTop: Boolean get() = canvas == null || y <= top

    private fun page(): Canvas = canvas ?: sink.startPage(++pages, size.widthPt, size.heightPt).also {
        canvas = it
        y = top
    }

    /** Ends the current page; the next thing drawn starts a new one. */
    fun breakPage() {
        val c = canvas ?: return
        val number = pages.toString()
        c.drawText(number, size.widthPt / 2f - footerPaint.measureText(number) / 2, size.heightPt - MARGIN, footerPaint)
        sink.finishPage()
        canvas = null
        // The page has been written; the pictures on it are no longer needed.
        pageBitmaps.forEach(Bitmap::recycle)
        pageBitmaps.clear()
    }

    /** Ensures a document has at least one page, and ends the last. */
    fun finish() {
        if (pages == 0) page()
        breakPage()
    }

    fun space(points: Float) {
        if (!atTop) y = minOf(y + points, bottom)
    }

    /** Starts a new page unless [points] are left on this one, so that a heading is not left alone at the foot. */
    fun keepRoom(points: Float) {
        if (!atTop && remaining < points) breakPage()
    }

    /**
     * Draws [layout] at [indent] from the left margin, across pages as needed. [decorate] draws behind each piece
     * (a quote's bar, a code block's background), given the piece's top and bottom.
     */
    fun text(layout: StaticLayout, indent: Float = 0f, decorate: ((Canvas, Float, Float) -> Unit)? = null) {
        var line = 0
        while (line < layout.lineCount) {
            val c = page()
            val startTop = layout.getLineTop(line)
            var end = line
            while (end < layout.lineCount && layout.getLineBottom(end) - startTop <= remaining) end++
            if (end == line) {
                if (!atTop) {
                    breakPage()
                    continue
                }
                end = line + 1 // a line taller than a page: draw it clipped
            }
            val height = (layout.getLineBottom(end - 1) - startTop).toFloat().coerceAtMost(remaining)
            decorate?.invoke(c, y, y + height)
            c.save()
            c.translate(margin + indent, y - startTop)
            c.clipRect(0f, startTop.toFloat(), layout.width.toFloat(), startTop + height)
            layout.draw(c)
            c.restore()
            y += height
            line = end
        }
    }

    /** Draws [bitmap] centred, [width] by [height] points, on this page if it fits and else on the next. */
    fun image(bitmap: Bitmap, width: Float, height: Float) {
        if (remaining < height) breakPage()
        val c = page()
        val left = margin + (contentWidth - width) / 2
        c.drawBitmap(bitmap, null, RectF(left, y, left + width, y + height), imagePaint)
        y += height
        pageBitmaps += bitmap
    }

    /** A thin horizontal line across the content width. */
    fun rule(paint: Paint) {
        if (remaining < 1f) return
        val c = page()
        c.drawLine(margin, y, margin + contentWidth, y, paint)
        y += 1f
    }

    companion object {
        const val MARGIN = 54f
        const val FOOTER = 18f
        private val imagePaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)

        fun layout(
            text: CharSequence,
            paint: TextPaint,
            width: Int,
            align: Layout.Alignment = Layout.Alignment.ALIGN_NORMAL,
        ) = StaticLayout.Builder.obtain(text, 0, text.length, paint, width.coerceAtLeast(1))
            .setAlignment(align)
            .setLineSpacing(0f, LINE_SPACING)
            .setIncludePad(false)
            .build()

        private const val LINE_SPACING = 1.2f
    }
}
