package com.vadila.ai

import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import java.io.File
import java.io.FileOutputStream

/** Turns a Markdown answer into an A4 PDF with Android's own PDF engine (Arabic is shaped and right-to-left). */
object PdfDoc {
    private const val W = 595
    private const val H = 842
    private const val M = 44f
    private const val CW = W - 2 * M

    private val ARABIC = Regex("[؀-ۿݐ-ݿﭐ-﷿ﹰ-﻿]")
    private val HEADING = Regex("""^(#{1,6})\s+(.*)$""")
    private val BULLET = Regex("""^[-*•+]\s+(.*)$""")
    private val NUMBER = Regex("""^(\d+[.)])\s+(.*)$""")
    private val RULE = Regex("""^([-*_])\1{2,}$""")
    private val SEP = Regex(""":?-{2,}:?""")
    private val INLINE = Regex("""\*\*(.+?)\*\*|__(.+?)__|`([^`]+)`""")

    private class Writer {
        val doc = PdfDocument()
        var page: PdfDocument.Page? = null
        var n = 0
        var y = M

        fun newPage() {
            page?.let { doc.finishPage(it) }
            n++
            page = doc.startPage(PdfDocument.PageInfo.Builder(W, H, n).create())
            y = M
        }

        val canvas get() = page!!.canvas

        /** Draws a block line by line, moving to a new page whenever the next line does not fit. */
        fun place(l: StaticLayout, x: Float, after: Float) {
            for (i in 0 until l.lineCount) {
                val top = l.getLineTop(i)
                val bottom = l.getLineBottom(i)
                if (y + (bottom - top) > H - M) newPage()
                canvas.save()
                canvas.translate(x, y - top)
                canvas.clipRect(0f, top.toFloat(), l.width.toFloat(), bottom.toFloat())
                l.draw(canvas)
                canvas.restore()
                y += bottom - top
            }
            y += after
        }
    }

    private fun paint(size: Float, bold: Boolean = false, mono: Boolean = false) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = size
        color = Color.rgb(20, 20, 28)
        typeface = when {
            mono -> Typeface.MONOSPACE
            bold -> Typeface.DEFAULT_BOLD
            else -> Typeface.DEFAULT
        }
    }

    private fun styled(text: String): CharSequence {
        val sb = SpannableStringBuilder()
        var pos = 0
        for (m in INLINE.findAll(text)) {
            if (m.range.first > pos) sb.append(text.substring(pos, m.range.first))
            val g = m.groupValues
            val start = sb.length
            when {
                g[1].isNotEmpty() -> { sb.append(g[1]); sb.setSpan(StyleSpan(Typeface.BOLD), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
                g[2].isNotEmpty() -> { sb.append(g[2]); sb.setSpan(StyleSpan(Typeface.BOLD), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
                else -> { sb.append(g[3]); sb.setSpan(TypefaceSpan("monospace"), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
            }
            pos = m.range.last + 1
        }
        if (pos < text.length) sb.append(text.substring(pos))
        return sb
    }

    private fun layout(text: CharSequence, p: TextPaint, width: Float): StaticLayout =
        StaticLayout.Builder.obtain(text, 0, text.length, p, width.toInt().coerceAtLeast(20))
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setTextDirection(TextDirectionHeuristics.FIRSTSTRONG_LTR)
            .setLineSpacing(0f, 1.2f)
            .setIncludePad(true)
            .build()

    fun write(md: String, out: File) {
        val w = Writer()
        w.newPage()
        val lines = md.replace("\r", "").split('\n')
        val body = paint(11.5f)
        var i = 0
        while (i < lines.size) {
            val raw = lines[i]
            val t = raw.trim()
            val rtl = ARABIC.containsMatchIn(t)
            val indent = 14f * (1 + (raw.length - raw.trimStart().length) / 2)
            when {
                t.startsWith("```") -> {
                    i++
                    val code = StringBuilder()
                    while (i < lines.size && !lines[i].trim().startsWith("```")) code.append(lines[i]).append('\n').also { i++ }
                    w.place(layout(code.toString().trimEnd(), paint(9.5f, mono = true), CW), M, 8f)
                }
                t.startsWith("|") -> {
                    val rows = ArrayList<List<String>>()
                    while (i < lines.size && lines[i].trim().startsWith("|")) {
                        val cells = lines[i].trim().trim('|').split('|').map { it.trim() }
                        if (!cells.all { it.isEmpty() || SEP.matches(it) }) rows.add(cells)
                        i++
                    }
                    if (rows.isNotEmpty()) table(w, rows)
                    continue
                }
                t.isEmpty() -> w.y += 4f
                RULE.matches(t) -> {
                    if (w.y + 10 > H - M) w.newPage()
                    w.canvas.drawLine(M, w.y + 4, W - M, w.y + 4, Paint().apply { color = Color.LTGRAY; strokeWidth = 1f })
                    w.y += 10f
                }
                HEADING.matches(t) -> {
                    val m = HEADING.find(t)!!
                    val size = when (m.groupValues[1].length) { 1 -> 19f; 2 -> 16f; 3 -> 14f; else -> 12.5f }
                    w.y += 6f
                    w.place(layout(styled(m.groupValues[2].trim('#', ' ')), paint(size, bold = true), CW), M, 6f)
                }
                BULLET.matches(t) -> {
                    val text = "• " + BULLET.find(t)!!.groupValues[1]
                    w.place(layout(styled(text), body, CW - indent), if (rtl) M else M + indent, 3f)
                }
                NUMBER.matches(t) -> {
                    val m = NUMBER.find(t)!!
                    w.place(layout(styled(m.groupValues[1] + " " + m.groupValues[2]), body, CW - indent), if (rtl) M else M + indent, 3f)
                }
                t.startsWith(">") -> w.place(layout(styled(t.trimStart('>', ' ')), paint(11.5f).apply { color = Color.DKGRAY }, CW - 16f), if (rtl) M else M + 16f, 6f)
                else -> w.place(layout(styled(t), body, CW), M, 6f)
            }
            i++
        }
        w.page?.let { w.doc.finishPage(it) }
        FileOutputStream(out).use { w.doc.writeTo(it) }
        w.doc.close()
    }

    private fun table(w: Writer, rows: List<List<String>>) {
        val cols = rows.maxOf { it.size }
        val colW = CW / cols
        val pad = 4f
        val rtl = rows.any { r -> r.any { ARABIC.containsMatchIn(it) } }
        val border = Paint().apply { color = Color.GRAY; style = Paint.Style.STROKE; strokeWidth = 0.7f }
        val shade = Paint().apply { color = Color.rgb(232, 238, 247); style = Paint.Style.FILL }
        for ((k, r) in rows.withIndex()) {
            val p = paint(10f, bold = k == 0)
            val cells = (0 until cols).map { c -> layout(styled(r.getOrElse(c) { "" }), p, colW - 2 * pad) }
            val h = cells.maxOf { it.height } + 2 * pad
            if (w.y + h > H - M) w.newPage()
            for (c in 0 until cols) {
                val x = if (rtl) W - M - (c + 1) * colW else M + c * colW
                if (k == 0) w.canvas.drawRect(x, w.y, x + colW, w.y + h, shade)
                w.canvas.drawRect(x, w.y, x + colW, w.y + h, border)
                w.canvas.save()
                w.canvas.translate(x + pad, w.y + pad)
                cells[c].draw(w.canvas)
                w.canvas.restore()
            }
            w.y += h
        }
        w.y += 8f
    }
}
