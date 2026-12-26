package org.windsandroidapp.project.tools.convert

enum class DocAlign { LEFT, CENTER, RIGHT }

data class DocRun(
    val text: String,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val sizePt: Float? = null,
    val colorRgb: Int? = null
)

/** Lightweight format-neutral document model shared by the docx reader/writer and the PDF renderer. */
sealed class DocBlock {
    data class Paragraph(
        val runs: List<DocRun>,
        val align: DocAlign = DocAlign.LEFT,
        val headingLevel: Int = 0,
        val bullet: Boolean = false
    ) : DocBlock() {
        val plainText: String get() = runs.joinToString("") { it.text }
    }

    /** rows -> cells -> paragraphs */
    data class Table(val rows: List<List<List<Paragraph>>>) : DocBlock()

    class Image(val bytes: ByteArray, val widthPx: Int = 0, val heightPx: Int = 0) : DocBlock()

    data object PageBreak : DocBlock()
}
