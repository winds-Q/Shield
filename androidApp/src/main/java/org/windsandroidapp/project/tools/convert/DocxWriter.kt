package org.windsandroidapp.project.tools.convert

import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.roundToLong

/** Pure-JVM minimal .docx writer (paragraphs, headings, images, page breaks). */
object DocxWriter {

    private const val MAX_IMAGE_WIDTH_EMU = 5_760_000L   // 16 cm
    private const val MAX_IMAGE_HEIGHT_EMU = 8_100_000L  // 22.5 cm

    fun write(blocks: List<DocBlock>, out: OutputStream) {
        val images = ArrayList<DocBlock.Image>()
        val body = StringBuilder()

        for (block in blocks) {
            when (block) {
                is DocBlock.Paragraph -> appendParagraph(body, block)
                is DocBlock.PageBreak -> body.append("<w:p><w:r><w:br w:type=\"page\"/></w:r></w:p>")
                is DocBlock.Image -> {
                    images += block
                    appendImage(body, block, images.size)
                }
                is DocBlock.Table -> block.rows.forEach { row ->
                    val text = row.joinToString("\t") { cell -> cell.joinToString(" ") { it.plainText } }
                    appendParagraph(body, DocBlock.Paragraph(listOf(DocRun(text))))
                }
            }
        }

        val documentXml = buildString {
            append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
            append("""<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main" """)
            append("""xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships" """)
            append("""xmlns:wp="http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing" """)
            append("""xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" """)
            append("""xmlns:pic="http://schemas.openxmlformats.org/drawingml/2006/picture"><w:body>""")
            append(body)
            append("""<w:sectPr><w:pgSz w:w="11906" w:h="16838"/>""")
            append("""<w:pgMar w:top="1440" w:right="1440" w:bottom="1440" w:left="1440" w:header="720" w:footer="720" w:gutter="0"/>""")
            append("</w:sectPr></w:body></w:document>")
        }

        ZipOutputStream(out).use { zip ->
            zip.put("[Content_Types].xml", contentTypes(images))
            zip.put("_rels/.rels", ROOT_RELS)
            zip.put("word/document.xml", documentXml)
            zip.put("word/styles.xml", STYLES)
            zip.put("word/_rels/document.xml.rels", documentRels(images))
            images.forEachIndexed { index, image ->
                zip.putNextEntry(ZipEntry("word/media/image${index + 1}.${extensionOf(image.bytes)}"))
                zip.write(image.bytes)
                zip.closeEntry()
            }
        }
    }

    private fun appendParagraph(sb: StringBuilder, p: DocBlock.Paragraph) {
        sb.append("<w:p><w:pPr>")
        if (p.headingLevel in 1..3) sb.append("<w:pStyle w:val=\"Heading${p.headingLevel}\"/>")
        when (p.align) {
            DocAlign.CENTER -> sb.append("<w:jc w:val=\"center\"/>")
            DocAlign.RIGHT -> sb.append("<w:jc w:val=\"right\"/>")
            DocAlign.LEFT -> Unit
        }
        sb.append("</w:pPr>")
        val runs = if (p.bullet) listOf(DocRun("• ")) + p.runs else p.runs
        for (run in runs) {
            sb.append("<w:r>")
            val props = buildString {
                if (run.bold) append("<w:b/>")
                if (run.italic) append("<w:i/>")
                if (run.underline) append("<w:u w:val=\"single\"/>")
                run.colorRgb?.let { append("<w:color w:val=\"%06X\"/>".format(it and 0xFFFFFF)) }
                run.sizePt?.let { append("<w:sz w:val=\"${(it * 2).roundToLong()}\"/>") }
            }
            if (props.isNotEmpty()) sb.append("<w:rPr>").append(props).append("</w:rPr>")
            val lines = run.text.split('\n')
            lines.forEachIndexed { i, line ->
                if (i > 0) sb.append("<w:br/>")
                sb.append("<w:t xml:space=\"preserve\">").append(escapeXml(line)).append("</w:t>")
            }
            sb.append("</w:r>")
        }
        sb.append("</w:p>")
    }

    private fun appendImage(sb: StringBuilder, image: DocBlock.Image, index: Int) {
        var cx = MAX_IMAGE_WIDTH_EMU
        var cy = MAX_IMAGE_WIDTH_EMU * 3 / 4
        if (image.widthPx > 0 && image.heightPx > 0) {
            cy = (cx.toDouble() * image.heightPx / image.widthPx).roundToLong()
            if (cy > MAX_IMAGE_HEIGHT_EMU) {
                cx = (cx.toDouble() * MAX_IMAGE_HEIGHT_EMU / cy).roundToLong()
                cy = MAX_IMAGE_HEIGHT_EMU
            }
        }
        sb.append("<w:p><w:r><w:drawing><wp:inline distT=\"0\" distB=\"0\" distL=\"0\" distR=\"0\">")
        sb.append("<wp:extent cx=\"$cx\" cy=\"$cy\"/>")
        sb.append("<wp:docPr id=\"$index\" name=\"Picture $index\"/>")
        sb.append("<a:graphic><a:graphicData uri=\"http://schemas.openxmlformats.org/drawingml/2006/picture\">")
        sb.append("<pic:pic><pic:nvPicPr><pic:cNvPr id=\"$index\" name=\"image$index\"/><pic:cNvPicPr/></pic:nvPicPr>")
        sb.append("<pic:blipFill><a:blip r:embed=\"rIdImg$index\"/><a:stretch><a:fillRect/></a:stretch></pic:blipFill>")
        sb.append("<pic:spPr><a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"$cx\" cy=\"$cy\"/></a:xfrm>")
        sb.append("<a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom></pic:spPr></pic:pic>")
        sb.append("</a:graphicData></a:graphic></wp:inline></w:drawing></w:r></w:p>")
    }

    private fun contentTypes(images: List<DocBlock.Image>): String = buildString {
        append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
        append("""<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">""")
        append("""<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>""")
        append("""<Default Extension="xml" ContentType="application/xml"/>""")
        append("""<Default Extension="jpg" ContentType="image/jpeg"/>""")
        append("""<Default Extension="png" ContentType="image/png"/>""")
        append("""<Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>""")
        append("""<Override PartName="/word/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml"/>""")
        append("</Types>")
    }

    private fun documentRels(images: List<DocBlock.Image>): String = buildString {
        append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
        append("""<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">""")
        append("""<Relationship Id="rIdStyles" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>""")
        images.forEachIndexed { i, image ->
            append("""<Relationship Id="rIdImg${i + 1}" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/image" Target="media/image${i + 1}.${extensionOf(image.bytes)}"/>""")
        }
        append("</Relationships>")
    }

    private fun extensionOf(bytes: ByteArray): String =
        if (bytes.size > 4 && bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte()) "png" else "jpg"

    private fun ZipOutputStream.put(name: String, content: String) {
        putNextEntry(ZipEntry(name))
        write(content.toByteArray(Charsets.UTF_8))
        closeEntry()
    }

    /** Escapes XML special characters and drops characters that are illegal in XML 1.0. */
    fun escapeXml(text: String): String {
        val sb = StringBuilder(text.length + 16)
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            i += Character.charCount(cp)
            val valid = cp == 0x9 || cp == 0xA || cp == 0xD ||
                cp in 0x20..0xD7FF || cp in 0xE000..0xFFFD || cp in 0x10000..0x10FFFF
            if (!valid) continue
            when (cp) {
                '&'.code -> sb.append("&amp;")
                '<'.code -> sb.append("&lt;")
                '>'.code -> sb.append("&gt;")
                '"'.code -> sb.append("&quot;")
                else -> sb.appendCodePoint(cp)
            }
        }
        return sb.toString()
    }

    private const val ROOT_RELS = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/></Relationships>"""

    private const val STYLES = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><w:styles xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:docDefaults><w:rPrDefault><w:rPr><w:rFonts w:ascii="Calibri" w:hAnsi="Calibri" w:eastAsia="微软雅黑" w:cs="Calibri"/><w:sz w:val="21"/></w:rPr></w:rPrDefault><w:pPrDefault><w:pPr><w:spacing w:after="120" w:line="300" w:lineRule="auto"/></w:pPr></w:pPrDefault></w:docDefaults><w:style w:type="paragraph" w:default="1" w:styleId="Normal"><w:name w:val="Normal"/></w:style><w:style w:type="paragraph" w:styleId="Heading1"><w:name w:val="heading 1"/><w:basedOn w:val="Normal"/><w:pPr><w:keepNext/><w:spacing w:before="240" w:after="120"/></w:pPr><w:rPr><w:b/><w:sz w:val="40"/></w:rPr></w:style><w:style w:type="paragraph" w:styleId="Heading2"><w:name w:val="heading 2"/><w:basedOn w:val="Normal"/><w:pPr><w:keepNext/><w:spacing w:before="200" w:after="100"/></w:pPr><w:rPr><w:b/><w:sz w:val="32"/></w:rPr></w:style><w:style w:type="paragraph" w:styleId="Heading3"><w:name w:val="heading 3"/><w:basedOn w:val="Normal"/><w:pPr><w:keepNext/><w:spacing w:before="160" w:after="80"/></w:pPr><w:rPr><w:b/><w:sz w:val="28"/></w:rPr></w:style></w:styles>"""
}
