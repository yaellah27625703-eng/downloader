package com.vadila.ai

import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Turns a Markdown answer into a Word (.docx) file, with no library. Arabic paragraphs are right-to-left. */
object WordDoc {
    const val MIME = "application/vnd.openxmlformats-officedocument.wordprocessingml.document"

    private val ASK = Regex(
        """(fichier|file|document|doc|format|ملف|مستند|صيغة)\s*(de\s+|du\s+|en\s+|a\s+|an\s+|in\s+)?(ms\s+|microsoft\s+)?word\b|microsoft\s+word|\bdocx\b|وورد""",
        RegexOption.IGNORE_CASE,
    )

    /** True when the person asked for the answer as a Word file. */
    fun wanted(text: String): Boolean = ASK.containsMatchIn(text)

    const val HELP = """

## ملف Word
طلب المستخدم ملف Word: سيحوّل التطبيق إجابتك تلقائيًا إلى ملف docx يُحفظ في هاتفه. اكتب محتوى الملف كاملًا ومنسقًا (عناوين # وقوائم وجداول Markdown) دون مقدمات طويلة، ولا تقل إنك لا تستطيع إنشاء الملفات."""

    private val ARABIC = Regex("[؀-ۿݐ-ݿﭐ-﷿ﹰ-﻿]")
    private val HEADING = Regex("""^(#{1,6})\s+(.*)$""")
    private val BULLET = Regex("""^[-*•+]\s+(.*)$""")
    private val NUMBER = Regex("""^(\d+[.)])\s+(.*)$""")
    private val RULE = Regex("""^([-*_])\1{2,}$""")
    private val SEP = Regex(""":?-{2,}:?""")
    private val INLINE = Regex("""\*\*(.+?)\*\*|__(.+?)__|`([^`]+)`""")
    private val ITALIC = Regex("""(?<![*\w])[*_]([^*_\n]+)[*_](?![*\w])""")
    private val BAD_XML = Regex("[\\x00-\\x08\\x0B\\x0C\\x0E-\\x1F]")

    fun write(md: String, out: File) {
        ZipOutputStream(FileOutputStream(out)).use { z ->
            for ((name, s) in listOf(
                "[Content_Types].xml" to TYPES,
                "_rels/.rels" to RELS,
                "word/document.xml" to document(md),
            )) {
                z.putNextEntry(ZipEntry(name))
                z.write(s.toByteArray(Charsets.UTF_8))
                z.closeEntry()
            }
        }
    }

    private fun document(md: String): String {
        val body = StringBuilder()
        val lines = md.replace("\r", "").split('\n')
        var i = 0
        while (i < lines.size) {
            val raw = lines[i]
            val t = raw.trim()
            val indent = 360 * (1 + (raw.length - raw.trimStart().length) / 2)
            when {
                t.startsWith("```") -> {
                    i++
                    while (i < lines.size && !lines[i].trim().startsWith("```")) {
                        body.append(para(lines[i], code = true, after = 0))
                        i++
                    }
                }
                t.startsWith("|") -> {
                    val rows = ArrayList<List<String>>()
                    while (i < lines.size && lines[i].trim().startsWith("|")) {
                        val cells = lines[i].trim().trim('|').split('|').map { it.trim() }
                        if (!cells.all { it.isEmpty() || SEP.matches(it) }) rows.add(cells)
                        i++
                    }
                    if (rows.isNotEmpty()) body.append(table(rows))
                    continue
                }
                t.isEmpty() || RULE.matches(t) -> {}
                HEADING.matches(t) -> {
                    val m = HEADING.find(t)!!
                    val size = when (m.groupValues[1].length) { 1 -> 36; 2 -> 30; 3 -> 26; else -> 24 }
                    body.append(para(m.groupValues[2].trim('#', ' '), size = size, bold = true, after = 160))
                }
                BULLET.matches(t) -> body.append(para("• " + BULLET.find(t)!!.groupValues[1], indent = indent, after = 60))
                NUMBER.matches(t) -> NUMBER.find(t)!!.let { body.append(para(it.groupValues[1] + " " + it.groupValues[2], indent = indent, after = 60)) }
                t.startsWith(">") -> body.append(para(t.trimStart('>', ' '), indent = 360))
                else -> body.append(para(t))
            }
            i++
        }
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
            "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body>" + body +
            "<w:p/><w:sectPr><w:pgSz w:w=\"11906\" w:h=\"16838\"/>" +
            "<w:pgMar w:top=\"1134\" w:right=\"1134\" w:bottom=\"1134\" w:left=\"1134\" w:header=\"708\" w:footer=\"708\" w:gutter=\"0\"/>" +
            "</w:sectPr></w:body></w:document>"
    }

    private fun para(text: String, size: Int = 24, bold: Boolean = false, indent: Int = 0, code: Boolean = false, after: Int = 120): String {
        val rtl = !code && ARABIC.containsMatchIn(text)
        val sb = StringBuilder("<w:p><w:pPr>")
        if (rtl) sb.append("<w:bidi/>")
        sb.append("<w:spacing w:after=\"$after\"/>")
        if (indent > 0) sb.append("<w:ind w:left=\"$indent\"/>")
        sb.append("</w:pPr>")
        if (code) sb.append(run(text, 20, false, true))
        else {
            var pos = 0
            for (m in INLINE.findAll(text)) {
                if (m.range.first > pos) sb.append(run(plain(text.substring(pos, m.range.first)), size, bold, false))
                val g = m.groupValues
                sb.append(
                    when {
                        g[1].isNotEmpty() -> run(plain(g[1]), size, true, false)
                        g[2].isNotEmpty() -> run(plain(g[2]), size, true, false)
                        else -> run(g[3], size, bold, true)
                    }
                )
                pos = m.range.last + 1
            }
            if (pos < text.length) sb.append(run(plain(text.substring(pos)), size, bold, false))
        }
        return sb.append("</w:p>").toString()
    }

    private fun plain(s: String) = ITALIC.replace(s, "$1")

    private fun run(s: String, size: Int, bold: Boolean, code: Boolean): String {
        if (s.isEmpty()) return ""
        val font = if (code) "Courier New" else "Arial"
        val rpr = StringBuilder("<w:rPr><w:rFonts w:ascii=\"$font\" w:hAnsi=\"$font\" w:cs=\"$font\"/>")
        if (bold) rpr.append("<w:b/><w:bCs/>")
        rpr.append("<w:sz w:val=\"$size\"/><w:szCs w:val=\"$size\"/>")
        if (!code && ARABIC.containsMatchIn(s)) rpr.append("<w:rtl/>")
        rpr.append("</w:rPr>")
        return "<w:r>$rpr<w:t xml:space=\"preserve\">${esc(s)}</w:t></w:r>"
    }

    private fun table(rows: List<List<String>>): String {
        val cols = rows.maxOf { it.size }
        val w = 9638 / cols
        val rtl = rows.any { r -> r.any { ARABIC.containsMatchIn(it) } }
        val sb = StringBuilder("<w:tbl><w:tblPr>")
        if (rtl) sb.append("<w:bidiVisual/>")
        sb.append("<w:tblW w:w=\"5000\" w:type=\"pct\"/><w:tblBorders>")
        for (e in listOf("top", "left", "bottom", "right", "insideH", "insideV")) {
            sb.append("<w:$e w:val=\"single\" w:sz=\"4\" w:space=\"0\" w:color=\"999999\"/>")
        }
        sb.append("</w:tblBorders></w:tblPr><w:tblGrid>")
        repeat(cols) { sb.append("<w:gridCol w:w=\"$w\"/>") }
        sb.append("</w:tblGrid>")
        for ((k, r) in rows.withIndex()) {
            sb.append("<w:tr>")
            for (c in 0 until cols) {
                sb.append("<w:tc><w:tcPr><w:tcW w:w=\"$w\" w:type=\"dxa\"/>")
                if (k == 0) sb.append("<w:shd w:val=\"clear\" w:color=\"auto\" w:fill=\"E8EEF7\"/>")
                sb.append("</w:tcPr>").append(para(r.getOrElse(c) { "" }, size = 22, bold = k == 0, after = 0)).append("</w:tc>")
            }
            sb.append("</w:tr>")
        }
        return sb.append("</w:tbl>").toString()
    }

    private fun esc(s: String) = BAD_XML.replace(s, "").replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

    private const val TYPES = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
        "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">" +
        "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>" +
        "<Default Extension=\"xml\" ContentType=\"application/xml\"/>" +
        "<Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/>" +
        "</Types>"

    private const val RELS = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
        "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
        "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"word/document.xml\"/>" +
        "</Relationships>"
}
