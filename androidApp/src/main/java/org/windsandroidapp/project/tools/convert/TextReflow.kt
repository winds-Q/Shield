package org.windsandroidapp.project.tools.convert

/**
 * Re-flows hard-wrapped PDF text lines back into natural paragraphs.
 *
 * PDF text extraction yields one string per visual line. A line is treated as "wrapped"
 * (and merged with the following line) when it nearly fills the page's maximum line length,
 * does not end with sentence punctuation, and the next line does not start a list item.
 */
object TextReflow {

    private val TERMINAL = "。！？.!?：:；;”\"」』）)".toSet()
    private val LIST_START = Regex("""^(\d+[.、)）]|[•·\-\*●■▪◆]|[（(]\d+[)）]|第.{1,3}[章节条款])""")

    fun toParagraphs(pageText: String): List<String> {
        val lines = pageText.replace("\r\n", "\n").replace('\r', '\n')
            .split('\n').map { sanitize(it).trim() }
        val maxLen = lines.maxOfOrNull { it.length } ?: 0

        val result = ArrayList<String>()
        val group = ArrayList<String>()
        fun flushGroup() {
            if (group.isNotEmpty()) {
                result += mergeWrapped(group, maxLen)
                group.clear()
            }
        }
        for (line in lines) {
            if (line.isEmpty()) flushGroup() else group += line
        }
        flushGroup()
        return result
    }

    internal fun mergeWrapped(lines: List<String>, maxLen: Int): List<String> {
        if (lines.isEmpty()) return emptyList()
        val out = ArrayList<String>()
        var current = StringBuilder(lines[0])
        var currentLineLen = lines[0].length
        for (i in 1 until lines.size) {
            val next = lines[i]
            val wrapped = currentLineLen >= maxLen * 0.85 &&
                current.lastOrNull()?.let { it !in TERMINAL } == true &&
                !LIST_START.containsMatchIn(next)
            if (wrapped) {
                val a = current.last()
                val b = next.first()
                if (!(isCjk(a) || isCjk(b))) current.append(' ')
                current.append(next)
            } else {
                out += current.toString()
                current = StringBuilder(next)
            }
            currentLineLen = next.length
        }
        out += current.toString()
        return out
    }

    private fun isCjk(c: Char): Boolean {
        val block = Character.UnicodeBlock.of(c)
        return block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS ||
            block == Character.UnicodeBlock.CJK_SYMBOLS_AND_PUNCTUATION ||
            block == Character.UnicodeBlock.HALFWIDTH_AND_FULLWIDTH_FORMS ||
            block == Character.UnicodeBlock.HIRAGANA || block == Character.UnicodeBlock.KATAKANA
    }

    private fun sanitize(s: String): String =
        s.filter { it == '\t' || it >= ' ' }.replace('\u00A0', ' ')
}
