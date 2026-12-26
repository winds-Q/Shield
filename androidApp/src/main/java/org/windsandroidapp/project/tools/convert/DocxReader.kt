package org.windsandroidapp.project.tools.convert

import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Pure-JVM .docx (OOXML) reader. Extracts paragraphs (with run styles, headings, bullets,
 * alignment), tables, inline images and explicit page breaks into [DocBlock]s.
 */
object DocxReader {
    private const val W = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"
    private const val R = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
    private const val MAX_ENTRY_BYTES = 60 * 1024 * 1024

    fun read(input: InputStream): List<DocBlock> {
        val entries = HashMap<String, ByteArray>()
        ZipInputStream(input).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                val name = entry.name
                if (!entry.isDirectory &&
                    (name == "word/document.xml" || name == "word/_rels/document.xml.rels" ||
                        name.startsWith("word/media/"))
                ) {
                    entries[name] = readLimited(zis)
                }
                entry = zis.nextEntry
            }
        }

        val documentXml = entries["word/document.xml"]
            ?: throw IllegalArgumentException(
                "不是有效的 .docx 文件（旧版 .doc 暂不支持，请先在 Word 中另存为 .docx）"
            )
        val rels = parseRelationships(entries["word/_rels/document.xml.rels"])

        val doc = newBuilderFactory().newDocumentBuilder().parse(ByteArrayInputStream(documentXml))
        val body = doc.getElementsByTagNameNS(W, "body").item(0) as? Element
            ?: throw IllegalArgumentException("文档内容为空或已损坏")

        val out = ArrayList<DocBlock>()
        processContainer(body, rels, entries, out)
        return out
    }

    private fun newBuilderFactory(): DocumentBuilderFactory =
        DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            isExpandEntityReferences = false
        }

    private fun readLimited(zis: ZipInputStream): ByteArray {
        val bos = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val n = zis.read(buf)
            if (n < 0) break
            total += n
            if (total > MAX_ENTRY_BYTES) throw IllegalArgumentException("文档内部文件过大，已拒绝处理")
            bos.write(buf, 0, n)
        }
        return bos.toByteArray()
    }

    private fun parseRelationships(xml: ByteArray?): Map<String, String> {
        if (xml == null) return emptyMap()
        val doc = newBuilderFactory().newDocumentBuilder().parse(ByteArrayInputStream(xml))
        val nodes = doc.getElementsByTagNameNS("*", "Relationship")
        val map = HashMap<String, String>()
        for (i in 0 until nodes.length) {
            val e = nodes.item(i) as Element
            map[e.getAttribute("Id")] = e.getAttribute("Target")
        }
        return map
    }

    private fun processContainer(
        container: Element,
        rels: Map<String, String>,
        media: Map<String, ByteArray>,
        out: MutableList<DocBlock>
    ) {
        for (child in container.childElements()) {
            when (child.localName) {
                "p" -> out += parseParagraph(child, rels, media)
                "tbl" -> out += parseTable(child, rels, media)
                "sdt" -> child.childElements().firstOrNull { it.localName == "sdtContent" }
                    ?.let { processContainer(it, rels, media, out) }
            }
        }
    }

    private fun parseTable(
        tbl: Element,
        rels: Map<String, String>,
        media: Map<String, ByteArray>
    ): DocBlock {
        val rows = ArrayList<List<List<DocBlock.Paragraph>>>()
        for (tr in tbl.childElements().filter { it.localName == "tr" }) {
            val cells = ArrayList<List<DocBlock.Paragraph>>()
            for (tc in tr.childElements().filter { it.localName == "tc" }) {
                val paragraphs = ArrayList<DocBlock.Paragraph>()
                for (p in tc.childElements().filter { it.localName == "p" }) {
                    parseParagraph(p, rels, media).filterIsInstance<DocBlock.Paragraph>()
                        .forEach { paragraphs += it }
                }
                cells += paragraphs
            }
            rows += cells
        }
        return DocBlock.Table(rows)
    }

    private fun parseParagraph(
        p: Element,
        rels: Map<String, String>,
        media: Map<String, ByteArray>
    ): List<DocBlock> {
        val blocks = ArrayList<DocBlock>()
        val runs = ArrayList<DocRun>()
        val images = ArrayList<DocBlock>()

        var align = DocAlign.LEFT
        var heading = 0
        var bullet = false
        var pageBreakBefore = false

        p.childElements().firstOrNull { it.localName == "pPr" }?.let { pPr ->
            for (e in pPr.childElements()) {
                when (e.localName) {
                    "jc" -> align = when (e.attr("val")) {
                        "center" -> DocAlign.CENTER
                        "right", "end" -> DocAlign.RIGHT
                        else -> DocAlign.LEFT
                    }
                    "pStyle" -> heading = headingLevelOf(e.attr("val"))
                    "outlineLvl" -> e.attr("val").toIntOrNull()?.let { if (it in 0..8 && heading == 0) heading = it + 1 }
                    "numPr" -> bullet = true
                    "pageBreakBefore" -> pageBreakBefore = e.attr("val") != "0" && e.attr("val") != "false"
                }
            }
        }

        fun flushFragment() {
            if (runs.isNotEmpty()) {
                blocks += DocBlock.Paragraph(runs.toList(), align, heading, bullet)
                runs.clear()
            }
        }

        fun collect(node: Element) {
            for (child in node.childElements()) {
                when (child.localName) {
                    "r" -> parseRun(child, runs, images, rels, media) {
                        flushFragment()
                        blocks += DocBlock.PageBreak
                    }
                    "hyperlink", "ins", "smartTag", "fldSimple", "sdtContent", "sdt", "customXml" -> collect(child)
                }
            }
        }
        collect(p)

        if (pageBreakBefore) blocks.add(0, DocBlock.PageBreak)
        if (runs.isNotEmpty() || blocks.isEmpty() || (blocks.size == 1 && pageBreakBefore)) {
            blocks += DocBlock.Paragraph(runs.toList(), align, heading, bullet)
        }
        blocks += images
        return blocks
    }

    private fun parseRun(
        r: Element,
        runs: MutableList<DocRun>,
        images: MutableList<DocBlock>,
        rels: Map<String, String>,
        media: Map<String, ByteArray>,
        onPageBreak: () -> Unit
    ) {
        var bold = false
        var italic = false
        var underline = false
        var size: Float? = null
        var color: Int? = null

        r.childElements().firstOrNull { it.localName == "rPr" }?.let { rPr ->
            for (e in rPr.childElements()) {
                when (e.localName) {
                    "b" -> bold = isOn(e)
                    "i" -> italic = isOn(e)
                    "u" -> underline = e.attr("val").let { it.isNotEmpty() && it != "none" }
                    "sz" -> size = e.attr("val").toFloatOrNull()?.div(2f)
                    "color" -> color = e.attr("val").takeIf { it.length == 6 }
                        ?.toIntOrNull(16)?.takeIf { true }
                }
            }
        }

        val text = StringBuilder()
        fun flushText() {
            if (text.isNotEmpty()) {
                runs += DocRun(text.toString(), bold, italic, underline, size, color)
                text.setLength(0)
            }
        }

        for (e in r.childElements()) {
            when (e.localName) {
                "t" -> text.append(e.textContent)
                "tab" -> text.append("    ")
                "br" -> if (e.attr("type") == "page") {
                    flushText()
                    onPageBreak()
                } else {
                    text.append('\n')
                }
                "cr" -> text.append('\n')
                "drawing", "pict" -> {
                    flushText()
                    val blips = e.getElementsByTagNameNS("*", "blip")
                    for (i in 0 until blips.length) {
                        val id = (blips.item(i) as Element).getAttributeNS(R, "embed")
                        val target = rels[id] ?: continue
                        val path = if (target.startsWith("/")) target.trimStart('/') else "word/$target"
                        media[path]?.let { images += DocBlock.Image(it) }
                    }
                }
            }
        }
        flushText()
    }

    private fun headingLevelOf(styleId: String): Int {
        val s = styleId.lowercase()
        return when {
            s == "title" -> 1
            s.startsWith("heading") -> s.filter { it.isDigit() }.toIntOrNull()?.coerceIn(1, 6) ?: 1
            else -> 0
        }
    }

    private fun isOn(e: Element): Boolean {
        val v = e.attr("val")
        return v != "0" && v != "false" && v != "off"
    }

    private fun Element.attr(name: String): String = getAttributeNS(W, name)

    private fun Element.childElements(): List<Element> {
        val result = ArrayList<Element>()
        var n: Node? = firstChild
        while (n != null) {
            if (n.nodeType == Node.ELEMENT_NODE) result += n as Element
            n = n.nextSibling
        }
        return result
    }
}
