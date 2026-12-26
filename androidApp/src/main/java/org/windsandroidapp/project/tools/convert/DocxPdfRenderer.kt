package org.windsandroidapp.project.tools.convert

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.text.style.AbsoluteSizeSpan
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.text.style.UnderlineSpan
import java.io.OutputStream
import kotlin.math.max
import kotlin.math.min

/**
 * Renders a [DocBlock] list into an A4 PDF using the platform's PdfDocument + StaticLayout
 * (system CJK fonts supported). Handles paragraph pagination across pages, tables and images.
 */
class DocxPdfRenderer {

    companion object {
        private const val PAGE_W = 595
        private const val PAGE_H = 842
        private const val MARGIN_X = 56f
        private const val MARGIN_TOP = 60f
        private const val MARGIN_BOTTOM = 60f
        private const val DEFAULT_SIZE = 10.5f
        private const val PARAGRAPH_GAP = 5f
        private const val CELL_PAD = 4f

        fun headingSize(level: Int): Float = when (level) {
            1 -> 20f
            2 -> 16f
            3 -> 14f
            else -> 12f
        }
    }

    private val contentWidth = PAGE_W - 2 * MARGIN_X
    private val contentBottom = PAGE_H - MARGIN_BOTTOM

    private lateinit var document: PdfDocument
    private var page: PdfDocument.Page? = null
    private var canvas: Canvas? = null
    private var pageNumber = 0
    private var y = MARGIN_TOP

    fun render(blocks: List<DocBlock>, out: OutputStream): Int {
        document = PdfDocument()
        pageNumber = 0
        try {
            newPage()
            for (block in blocks) {
                when (block) {
                    is DocBlock.Paragraph -> drawParagraph(block)
                    is DocBlock.Table -> drawTable(block)
                    is DocBlock.Image -> drawImage(block)
                    is DocBlock.PageBreak -> if (y > MARGIN_TOP + 1f) newPage()
                }
            }
            finishPage()
            document.writeTo(out)
            return pageNumber
        } finally {
            if (page != null) runCatching { document.finishPage(page) }
            document.close()
        }
    }

    private fun newPage() {
        finishPage()
        pageNumber += 1
        page = document.startPage(PdfDocument.PageInfo.Builder(PAGE_W, PAGE_H, pageNumber).create())
        canvas = page!!.canvas
        y = MARGIN_TOP
    }

    private fun finishPage() {
        page?.let { document.finishPage(it) }
        page = null
        canvas = null
    }

    private fun buildText(p: DocBlock.Paragraph): SpannableStringBuilder {
        val sb = SpannableStringBuilder()
        if (p.bullet) sb.append("•  ")
        for (run in p.runs) {
            if (run.text.isEmpty()) continue
            val start = sb.length
            sb.append(run.text)
            val end = sb.length
            val size = run.sizePt ?: if (p.headingLevel > 0) headingSize(p.headingLevel) else DEFAULT_SIZE
            sb.setSpan(AbsoluteSizeSpan(size.toInt().coerceAtLeast(6), false), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            val bold = run.bold || p.headingLevel > 0
            val style = when {
                bold && run.italic -> Typeface.BOLD_ITALIC
                bold -> Typeface.BOLD
                run.italic -> Typeface.ITALIC
                else -> Typeface.NORMAL
            }
            if (style != Typeface.NORMAL) sb.setSpan(StyleSpan(style), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (run.underline) sb.setSpan(UnderlineSpan(), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            run.colorRgb?.let {
                sb.setSpan(ForegroundColorSpan(Color.rgb((it shr 16) and 0xFF, (it shr 8) and 0xFF, it and 0xFF)),
                    start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
        if (sb.isEmpty()) sb.append(" ")
        return sb
    }

    private fun layoutFor(text: CharSequence, width: Int, align: DocAlign, defaultSize: Float): StaticLayout {
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = defaultSize
        }
        val alignment = when (align) {
            DocAlign.CENTER -> Layout.Alignment.ALIGN_CENTER
            DocAlign.RIGHT -> Layout.Alignment.ALIGN_OPPOSITE
            DocAlign.LEFT -> Layout.Alignment.ALIGN_NORMAL
        }
        return StaticLayout.Builder.obtain(text, 0, text.length, paint, max(width, 10))
            .setAlignment(alignment)
            .setLineSpacing(3f, 1f)
            .setIncludePad(false)
            .build()
    }

    private fun drawParagraph(p: DocBlock.Paragraph) {
        val defaultSize = if (p.headingLevel > 0) headingSize(p.headingLevel) else DEFAULT_SIZE
        val layout = layoutFor(buildText(p), contentWidth.toInt(), p.align, defaultSize)
        drawLayoutPaginated(layout, MARGIN_X)
        y += PARAGRAPH_GAP + if (p.headingLevel > 0) 3f else 0f
    }

    private fun drawLayoutPaginated(layout: StaticLayout, x: Float) {
        var start = 0
        val lineCount = layout.lineCount
        while (start < lineCount) {
            val available = contentBottom - y
            var end = start
            while (end < lineCount && layout.getLineBottom(end) - layout.getLineTop(start) <= available) end++
            if (end == start) {
                if (y > MARGIN_TOP + 1f) {
                    newPage()
                    continue
                }
                end = start + 1
            }
            val h = (layout.getLineBottom(end - 1) - layout.getLineTop(start)).toFloat()
            val c = canvas!!
            c.save()
            c.translate(x, y)
            c.clipRect(0f, 0f, layout.width.toFloat(), h)
            c.translate(0f, -layout.getLineTop(start).toFloat())
            layout.draw(c)
            c.restore()
            y += h
            start = end
            if (start < lineCount) newPage()
        }
    }

    private fun drawTable(table: DocBlock.Table) {
        val columns = table.rows.maxOfOrNull { it.size } ?: return
        if (columns == 0) return
        val colWidth = contentWidth / columns
        val border = Paint().apply {
            style = Paint.Style.STROKE
            color = Color.DKGRAY
            strokeWidth = 0.6f
        }
        val maxRowHeight = contentBottom - MARGIN_TOP

        for (row in table.rows) {
            val layouts = (0 until columns).map { col ->
                val cell = row.getOrNull(col).orEmpty()
                val text = SpannableStringBuilder()
                cell.forEachIndexed { i, p ->
                    if (i > 0) text.append('\n')
                    text.append(buildText(p))
                }
                if (text.isEmpty()) text.append(" ")
                layoutFor(text, (colWidth - 2 * CELL_PAD).toInt(), cell.firstOrNull()?.align ?: DocAlign.LEFT, DEFAULT_SIZE)
            }
            val rowHeight = min(layouts.maxOf { it.height } + 2 * CELL_PAD, maxRowHeight)
            if (y + rowHeight > contentBottom) newPage()

            val c = canvas!!
            layouts.forEachIndexed { col, layout ->
                val left = MARGIN_X + col * colWidth
                c.drawRect(left, y, left + colWidth, y + rowHeight, border)
                c.save()
                c.clipRect(left, y, left + colWidth, y + rowHeight)
                c.translate(left + CELL_PAD, y + CELL_PAD)
                layout.draw(c)
                c.restore()
            }
            y += rowHeight
        }
        y += PARAGRAPH_GAP
    }

    private fun drawImage(image: DocBlock.Image) {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(image.bytes, 0, image.bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return

        var sample = 1
        while (bounds.outWidth / sample > 2400) sample *= 2
        val bitmap = BitmapFactory.decodeByteArray(
            image.bytes, 0, image.bytes.size,
            BitmapFactory.Options().apply { inSampleSize = sample }
        ) ?: return

        try {
            val maxH = contentBottom - MARGIN_TOP
            var w = min(contentWidth, bitmap.width.toFloat())
            var h = w * bitmap.height / bitmap.width
            if (h > maxH) {
                h = maxH
                w = h * bitmap.width / bitmap.height
            }
            if (y + h > contentBottom) newPage()
            val left = MARGIN_X + (contentWidth - w) / 2f
            canvas!!.drawBitmap(
                bitmap, null,
                android.graphics.RectF(left, y, left + w, y + h),
                Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
            )
            y += h + PARAGRAPH_GAP
        } finally {
            bitmap.recycle()
        }
    }
}
