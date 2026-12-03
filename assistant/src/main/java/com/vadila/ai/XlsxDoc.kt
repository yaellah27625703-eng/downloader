package com.vadila.ai

import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Turns a Markdown answer into an Excel (.xlsx) file, with no library: every table becomes a sheet; groups written
 * as headings with lists become columns side by side; other text goes one line per row.
 */
object XlsxDoc {
    const val MIME = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"

    private val ARABIC = Regex("[؀-ۿݐ-ݿﭐ-﷿ﹰ-﻿]")
    private val HEADING = Regex("""^#{1,6}\s+(.*)$""")
    private val BOLD_LINE = Regex("""^\*\*([^*]+)\*\*:?$""")
    private val ITEM = Regex("""^(?:[-*•+]|\d+[.)])\s+(.*)$""")
    private val SEP = Regex(""":?-{2,}:?""")
    private val NUMBER = Regex("""^-?\d{1,15}(\.\d+)?$""")
    private val BAD_XML = Regex("[\\x00-\\x08\\x0B\\x0C\\x0E-\\x1F]")

    private class Sheet(val name: String, val rows: List<List<String>>, val header: Boolean)

    fun write(md: String, out: File) {
        val sheets = sheetsOf(md).ifEmpty { listOf(Sheet("Sheet1", listOf(listOf("")), false)) }
        val names = LinkedHashSet<String>()
        val unique = sheets.mapIndexed { i, s ->
            var n = s.name.replace(Regex("""[\[\]:*?/\\]"""), " ").trim().take(28).ifBlank { "Sheet${i + 1}" }
            var k = 2
            val base = n
            while (!names.add(n.lowercase())) n = "$base ${k++}"
            n
        }
        ZipOutputStream(FileOutputStream(out)).use { z ->
            fun put(name: String, s: String) {
                z.putNextEntry(ZipEntry(name))
                z.write(s.toByteArray(Charsets.UTF_8))
                z.closeEntry()
            }
            put("[Content_Types].xml", types(sheets.size))
            put("_rels/.rels", RELS)
            put("xl/workbook.xml", workbook(unique))
            put("xl/_rels/workbook.xml.rels", workbookRels(sheets.size))
            put("xl/styles.xml", STYLES)
            sheets.forEachIndexed { i, s -> put("xl/worksheets/sheet${i + 1}.xml", sheet(s)) }
        }
    }

    private fun clean(s: String) = s.replace("**", "").replace("__", "").replace("`", "").trim()

    private fun sheetsOf(md: String): List<Sheet> {
        val lines = md.replace("\r", "").split('\n')
        // 1. tables: one sheet each, named after the heading above them
        val tables = ArrayList<Sheet>()
        var title = ""
        var i = 0
        while (i < lines.size) {
            val t = lines[i].trim()
            HEADING.find(t)?.let { title = clean(it.groupValues[1]) }
            BOLD_LINE.find(t)?.let { title = clean(it.groupValues[1]) }
            if (t.startsWith("|")) {
                val rows = ArrayList<List<String>>()
                var sep = false
                while (i < lines.size && lines[i].trim().startsWith("|")) {
                    val cells = lines[i].trim().trim('|').split('|').map { clean(it) }
                    if (cells.all { it.isEmpty() || SEP.matches(it) }) sep = true else rows.add(cells)
                    i++
                }
                if (rows.isNotEmpty()) tables.add(Sheet(title.ifBlank { "جدول ${tables.size + 1}" }, rows, sep || rows.size > 1))
                continue
            }
            i++
        }
        if (tables.isNotEmpty()) return tables.take(40)
        // 2. groups: headings (or bold lines) each followed by a list -> one column per group
        val groups = ArrayList<Pair<String, ArrayList<String>>>()
        for (raw in lines) {
            val t = raw.trim()
            val head = HEADING.find(t)?.groupValues?.get(1) ?: BOLD_LINE.find(t)?.groupValues?.get(1)
            val item = ITEM.find(t)?.groupValues?.get(1)
            when {
                head != null -> groups.add(clean(head) to ArrayList())
                item != null && groups.isNotEmpty() -> groups.last().second.add(clean(item))
            }
        }
        val filled = groups.filter { it.second.isNotEmpty() }
        if (filled.size >= 2) {
            val depth = filled.maxOf { it.second.size }
            val rows = ArrayList<List<String>>()
            rows.add(filled.map { it.first })
            for (r in 0 until depth) rows.add(filled.map { it.second.getOrElse(r) { "" } })
            return listOf(Sheet(if (ARABIC.containsMatchIn(md)) "المجموعات" else "Groupes", rows, true))
        }
        // 3. anything else: one line per row
        val rows = lines.map { it.trim() }.filter { it.isNotEmpty() && !it.matches(Regex("""^([-*_])\1{2,}$""")) && !it.startsWith("```") }
            .map { listOf(clean(it.replace(Regex("""^#{1,6}\s+"""), "").replace(ITEM) { m -> m.groupValues[1] })) }
        return if (rows.isEmpty()) emptyList() else listOf(Sheet(if (ARABIC.containsMatchIn(md)) "البيانات" else "Data", rows, false))
    }

    private fun col(i: Int): String {
        var n = i + 1
        val sb = StringBuilder()
        while (n > 0) {
            val r = (n - 1) % 26
            sb.insert(0, ('A' + r))
            n = (n - 1) / 26
        }
        return sb.toString()
    }

    private fun sheet(s: Sheet): String {
        val cols = s.rows.maxOf { it.size }
        val rtl = s.rows.any { r -> r.any { ARABIC.containsMatchIn(it) } }
        val sb = StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>")
        sb.append("<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">")
        sb.append("<sheetViews><sheetView ")
        if (rtl) sb.append("rightToLeft=\"1\" ")
        sb.append("workbookViewId=\"0\"")
        if (s.header) sb.append("><pane ySplit=\"1\" topLeftCell=\"A2\" activePane=\"bottomLeft\" state=\"frozen\"/></sheetView>") else sb.append("/>")
        sb.append("</sheetViews><cols>")
        for (c in 0 until cols) {
            val w = s.rows.maxOf { (it.getOrNull(c) ?: "").length }.coerceIn(6, 60) + 2
            sb.append("<col min=\"${c + 1}\" max=\"${c + 1}\" width=\"$w\" customWidth=\"1\"/>")
        }
        sb.append("</cols><sheetData>")
        s.rows.forEachIndexed { r, row ->
            sb.append("<row r=\"${r + 1}\">")
            row.forEachIndexed { c, v ->
                if (v.isEmpty()) return@forEachIndexed
                val ref = col(c) + (r + 1)
                val style = if (s.header && r == 0) " s=\"1\"" else ""
                if (!(s.header && r == 0) && NUMBER.matches(v) && !(v.length > 1 && v.startsWith("0") && !v.startsWith("0."))) {
                    sb.append("<c r=\"$ref\"$style><v>$v</v></c>")
                } else {
                    sb.append("<c r=\"$ref\"$style t=\"inlineStr\"><is><t xml:space=\"preserve\">${esc(v)}</t></is></c>")
                }
            }
            sb.append("</row>")
        }
        return sb.append("</sheetData></worksheet>").toString()
    }

    private fun esc(s: String) = BAD_XML.replace(s, "").replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    private fun workbook(names: List<String>): String {
        val sb = StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>")
        sb.append("<workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\"><sheets>")
        names.forEachIndexed { i, n -> sb.append("<sheet name=\"${esc(n)}\" sheetId=\"${i + 1}\" r:id=\"rId${i + 1}\"/>") }
        return sb.append("</sheets></workbook>").toString()
    }

    private fun workbookRels(n: Int): String {
        val sb = StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>")
        sb.append("<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">")
        for (i in 1..n) sb.append("<Relationship Id=\"rId$i\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" Target=\"worksheets/sheet$i.xml\"/>")
        sb.append("<Relationship Id=\"rId${n + 1}\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles\" Target=\"styles.xml\"/>")
        return sb.append("</Relationships>").toString()
    }

    private fun types(n: Int): String {
        val sb = StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>")
        sb.append("<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">")
        sb.append("<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>")
        sb.append("<Default Extension=\"xml\" ContentType=\"application/xml\"/>")
        sb.append("<Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/>")
        sb.append("<Override PartName=\"/xl/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml\"/>")
        for (i in 1..n) sb.append("<Override PartName=\"/xl/worksheets/sheet$i.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>")
        return sb.append("</Types>").toString()
    }

    private const val RELS = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
        "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
        "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"xl/workbook.xml\"/>" +
        "</Relationships>"

    private const val STYLES = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
        "<styleSheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">" +
        "<fonts count=\"2\"><font><sz val=\"11\"/><name val=\"Arial\"/></font><font><b/><sz val=\"11\"/><name val=\"Arial\"/></font></fonts>" +
        "<fills count=\"3\"><fill><patternFill patternType=\"none\"/></fill><fill><patternFill patternType=\"gray125\"/></fill>" +
        "<fill><patternFill patternType=\"solid\"><fgColor rgb=\"FFE8EEF7\"/><bgColor indexed=\"64\"/></patternFill></fill></fills>" +
        "<borders count=\"1\"><border><left/><right/><top/><bottom/><diagonal/></border></borders>" +
        "<cellStyleXfs count=\"1\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\"/></cellStyleXfs>" +
        "<cellXfs count=\"2\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\"/>" +
        "<xf numFmtId=\"0\" fontId=\"1\" fillId=\"2\" borderId=\"0\" xfId=\"0\" applyFont=\"1\" applyFill=\"1\"/></cellXfs>" +
        "<cellStyles count=\"1\"><cellStyle name=\"Normal\" xfId=\"0\" builtinId=\"0\"/></cellStyles>" +
        "</styleSheet>"
}
