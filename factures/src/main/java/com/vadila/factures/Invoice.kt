package com.vadila.factures

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import java.io.File
import java.io.FileOutputStream

/**
 * The El Vadila A5 invoice, drawn exactly like the saved Excel template:
 * the empty template (rendered once) is the background, and every value is written
 * at the place, font and size LibreOffice gave it. Coordinates are PDF points of the
 * A5 page (419.56 x 595.30), measured from the template.
 */
object Invoice {
    private const val PAGE_W = 419.5559f
    private const val PAGE_H = 595.3039f

    // the green fill the template's conditional format gives a filled prescription cell
    private val CELL_GREEN = Color.rgb(183, 225, 205)

    private val rD = RectF(122.16f, 308.16f, 168.96f, 331.44f)
    private val rF = RectF(169.44f, 308.16f, 208.32f, 331.44f)
    private val rG = RectF(208.56f, 308.16f, 235.44f, 331.44f)
    private val rI = RectF(238.8f, 308.16f, 278.4f, 331.44f)
    private val rJ = RectF(278.64f, 308.16f, 321.84f, 331.44f)
    private val rK = RectF(322.08f, 308.16f, 368.4f, 331.44f)
    private val rAdd = RectF(278.64f, 334.08f, 368.4f, 350.16f)
    private val rSig = RectF(35.52f, 506.16f, 227.28f, 553.68f)
    private val rPaye = RectF(208.32f, 420.96f, 321.12f, 541.92f)

    private var bg: Bitmap? = null
    private var sig: Bitmap? = null
    private var paye: Bitmap? = null
    lateinit var lora: Typeface
    lateinit var roboto: Typeface
    lateinit var inter: Typeface

    fun load(ctx: Context) {
        if (bg != null) return
        val a = ctx.assets
        bg = a.open("bg.png").use { BitmapFactory.decodeStream(it) }
        sig = a.open("sig.png").use { BitmapFactory.decodeStream(it) }
        paye = a.open("paye.png").use { BitmapFactory.decodeStream(it) }
        lora = Typeface.createFromAsset(a, "lora_bold.ttf")
        roboto = Typeface.createFromAsset(a, "roboto_bold.ttf")
        inter = Typeface.createFromAsset(a, "inter_bold.otf")
    }

    private const val LEFT = 0
    private const val CENTER = 1
    private const val RIGHT = 2

    private fun text(c: Canvas, s: String, tf: Typeface, size: Float, x: Float, base: Float,
                     align: Int = LEFT, pad: Boolean = false, maxW: Float = 0f) {
        if (s.isEmpty()) return
        val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG or Paint.LINEAR_TEXT_FLAG)
        p.typeface = tf
        p.textSize = size
        p.color = Color.BLACK
        var w = p.measureText(s)
        if (maxW > 0 && w > maxW) {           // Excel "shrink to fit" for long names
            p.textSize = size * maxW / w
            w = p.measureText(s)
        }
        val padW = if (pad) p.measureText(")") else 0f
        val x0 = when (align) {
            CENTER -> x - (w + padW) / 2f
            RIGHT -> x - w - padW
            else -> x
        }
        c.drawText(s, x0, base, p)
    }

    private fun cell(c: Canvas, r: RectF, v: Pair<String, Boolean>?, base: Float) {
        if (v == null) return
        val p = Paint()
        p.color = CELL_GREEN
        c.drawRect(r, p)
        text(c, v.first, inter, 8.2f, r.centerX(), base, CENTER, v.second)
    }

    /** Draws the whole invoice on a canvas whose units are PDF points of the page. */
    fun draw(c: Canvas, r: Rx) {
        val bmp = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        c.drawColor(Color.WHITE)
        c.drawBitmap(bg!!, null, RectF(0f, 0f, PAGE_W, PAGE_H), bmp)

        text(c, r.name.trim().uppercase(), lora, 9.4f, 65.77f, 216.38f, LEFT, maxW = 211.4f)
        text(c, r.inam.trim(), roboto, 9.4f, 65.77f, 256.05f)
        text(c, r.code.trim(), roboto, 9.4f, 303.65f, 256.05f, CENTER)

        val b = 322.75f
        cell(c, rD, Fmt.sphInvoice(r.od.sph), b)
        cell(c, rF, Fmt.cylInvoice(r.od.cyl), b)
        cell(c, rG, Fmt.axisInvoice(r.od.axis)?.let { it to false }, b)
        cell(c, rI, Fmt.sphInvoice(r.og.sph), b)
        cell(c, rJ, Fmt.cylInvoice(r.og.cyl), b)
        cell(c, rK, Fmt.axisInvoice(r.og.axis)?.let { it to false }, b)
        cell(c, rAdd, Fmt.addInvoice(r.add), 344.96f)

        text(c, Fmt.mru(r.lens), inter, 9.4f, 208.86f, 467.93f)
        text(c, Fmt.mru(r.lens), inter, 9.4f, 368.17f, 467.93f, RIGHT)
        text(c, Fmt.mru(r.frame), inter, 9.4f, 208.86f, 483.41f)
        text(c, Fmt.mru(r.frame), inter, 9.4f, 368.17f, 483.41f, RIGHT)
        text(c, Fmt.mru(r.total), inter, 14f, 368.12f, 506.63f, RIGHT)
        text(c, r.date.trim(), inter, 9.4f, 323.57f, 560.66f, CENTER)

        if (r.stamps) {
            c.drawBitmap(sig!!, null, rSig, bmp)
            c.drawBitmap(paye!!, null, rPaye, bmp)
        }
    }

    /** Writes the A5 PDF (420 x 595 pt). */
    fun pdf(ctx: Context, r: Rx, out: File) {
        load(ctx)
        val doc = PdfDocument()
        val page = doc.startPage(PdfDocument.PageInfo.Builder(420, 595, 1).create())
        val c = page.canvas
        c.scale(420f / PAGE_W, 595f / PAGE_H)
        draw(c, r)
        doc.finishPage(page)
        FileOutputStream(out).use { doc.writeTo(it) }
        doc.close()
    }

    /** Picture of the first page of a PDF, for the preview on screen. */
    fun preview(pdf: File, width: Int): Bitmap {
        ParcelFileDescriptor.open(pdf, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            PdfRenderer(fd).use { pr ->
                pr.openPage(0).use { pg ->
                    val h = (width.toFloat() * pg.height / pg.width).toInt()
                    val bm = Bitmap.createBitmap(width, h, Bitmap.Config.ARGB_8888)
                    bm.eraseColor(Color.WHITE)
                    pg.render(bm, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    return bm
                }
            }
        }
    }
}
