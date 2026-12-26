package org.windsandroidapp.project.tools.convert

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

data class ConvertReport(
    val file: File,
    val pages: Int,
    val note: String
)

/** Offline PDF -> .docx converter (text PDFs: re-flowed text; scanned PDFs: page images). */
class PdfToDocxConverter(private val context: Context) {

    companion object {
        private const val MIN_TEXT_CHARS = 20
        private const val MAX_IMAGE_PAGES = 120
        private const val RENDER_WIDTH_PX = 1240
    }

    fun convert(source: Uri, output: File, onProgress: (done: Int, total: Int) -> Unit): ConvertReport {
        val work = File(context.cacheDir, "convert").apply { mkdirs() }
        val input = File(work, "input_${System.nanoTime()}.pdf")
        try {
            context.contentResolver.openInputStream(source)?.use { ins ->
                FileOutputStream(input).use { ins.copyTo(it) }
            } ?: throw IOException("无法读取所选 PDF 文件")

            PDFBoxResourceLoader.init(context.applicationContext)

            val blocks = ArrayList<DocBlock>()
            var pages = 0
            var textChars = 0

            val doc = try {
                PDDocument.load(input)
            } catch (e: IOException) {
                if (e.javaClass.simpleName.contains("InvalidPassword")) {
                    throw IllegalStateException("该 PDF 已设置打开密码，暂不支持转换")
                }
                throw IllegalStateException("无法解析该 PDF：${e.message}")
            }
            doc.use { d ->
                if (d.isEncrypted) throw IllegalStateException("该 PDF 已加密，暂不支持转换")
                pages = d.numberOfPages
                val stripper = PDFTextStripper().apply { sortByPosition = true }
                for (i in 1..pages) {
                    stripper.startPage = i
                    stripper.endPage = i
                    val paragraphs = TextReflow.toParagraphs(stripper.getText(d))
                    textChars += paragraphs.sumOf { it.count { ch -> !ch.isWhitespace() } }
                    paragraphs.forEach { blocks += DocBlock.Paragraph(listOf(DocRun(it))) }
                    if (i < pages) blocks += DocBlock.PageBreak
                    onProgress(i, pages)
                }
            }

            val note: String
            val finalBlocks: List<DocBlock>
            if (textChars < MIN_TEXT_CHARS) {
                finalBlocks = renderPagesAsImages(input, onProgress)
                note = "未检测到可提取的文字（疑似扫描件），已按整页图片生成 Word"
            } else {
                finalBlocks = blocks
                note = "已提取文字并重新分段；版式、表格与图片不会保留"
            }

            FileOutputStream(output).use { DocxWriter.write(finalBlocks, it) }
            return ConvertReport(output, pages, note)
        } finally {
            input.delete()
        }
    }

    private fun renderPagesAsImages(pdf: File, onProgress: (Int, Int) -> Unit): List<DocBlock> {
        val blocks = ArrayList<DocBlock>()
        ParcelFileDescriptor.open(pdf, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
            PdfRenderer(pfd).use { renderer ->
                val total = renderer.pageCount
                if (total > MAX_IMAGE_PAGES) {
                    throw IllegalStateException("扫描件页数过多（$total 页），请拆分后再转换（上限 $MAX_IMAGE_PAGES 页）")
                }
                for (i in 0 until total) {
                    renderer.openPage(i).use { p ->
                        val scale = RENDER_WIDTH_PX.toFloat() / p.width
                        val bmp = Bitmap.createBitmap(
                            RENDER_WIDTH_PX, (p.height * scale).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888
                        )
                        bmp.eraseColor(Color.WHITE)
                        p.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        val bos = ByteArrayOutputStream()
                        bmp.compress(Bitmap.CompressFormat.JPEG, 85, bos)
                        blocks += DocBlock.Image(bos.toByteArray(), bmp.width, bmp.height)
                        bmp.recycle()
                    }
                    if (i < total - 1) blocks += DocBlock.PageBreak
                    onProgress(i + 1, total)
                }
            }
        }
        return blocks
    }
}
