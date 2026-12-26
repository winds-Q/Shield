package org.windsandroidapp.project.tools.convert

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.windsandroidapp.project.ui.convert.FileConvertViewModel
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class FileConvertTest {

    @Test
    fun docxWriterAndReaderRoundTripPreservesHeadingsStylesAndBreaks() {
        val blocks = listOf(
            DocBlock.Paragraph(
                runs = listOf(DocRun("标题一", bold = true)),
                align = DocAlign.CENTER,
                headingLevel = 1
            ),
            DocBlock.Paragraph(
                runs = listOf(
                    DocRun("正文内容 "),
                    DocRun("加粗斜体", bold = true, italic = true, underline = true)
                )
            ),
            DocBlock.PageBreak,
            DocBlock.Paragraph(runs = listOf(DocRun("第二页内容")))
        )

        val out = ByteArrayOutputStream()
        DocxWriter.write(blocks, out)

        val parsed = DocxReader.read(ByteArrayInputStream(out.toByteArray()))
        val paragraphs = parsed.filterIsInstance<DocBlock.Paragraph>()
        assertTrue(paragraphs.any { it.headingLevel == 1 && it.plainText == "标题一" && it.align == DocAlign.CENTER })
        assertTrue(paragraphs.any { p -> p.runs.any { it.text == "加粗斜体" && it.bold && it.italic && it.underline } })
        assertTrue(parsed.any { it is DocBlock.PageBreak })
        assertTrue(paragraphs.any { it.plainText == "第二页内容" })
    }

    @Test
    fun xmlEscapeStripsControlCharsAndEscapesEntities() {
        val dirty = "A & B < C > \"D\"\u0000\u0008"
        assertEquals("A &amp; B &lt; C &gt; &quot;D&quot;", DocxWriter.escapeXml(dirty))
    }

    @Test
    fun textReflowMergesWrappedCjkLinesAndPreservesLists() {
        val raw = """
            这是一段非常长的中文测试文本用来模拟PDF中的自动换行情况
            第二行紧接着前面继续没有句号结束。
            1. 第一条列表项
            2. 第二条列表项
        """.trimIndent()

        val paragraphs = TextReflow.toParagraphs(raw)
        assertEquals(3, paragraphs.size)
        assertEquals("这是一段非常长的中文测试文本用来模拟PDF中的自动换行情况第二行紧接着前面继续没有句号结束。", paragraphs[0])
        assertEquals("1. 第一条列表项", paragraphs[1])
        assertEquals("2. 第二条列表项", paragraphs[2])
    }

    @Test
    fun outputNameReplacesExtensionAndSanitizesPathChars() {
        assertEquals("report.pdf", FileConvertViewModel.outputName("report.docx", "pdf"))
        assertEquals("a_b.docx", FileConvertViewModel.outputName("a:b.pdf", "docx"))
    }
}
