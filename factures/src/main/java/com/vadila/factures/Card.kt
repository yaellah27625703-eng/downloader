package com.vadila.factures

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import java.io.File
import java.io.FileOutputStream
import kotlin.math.roundToInt

/**
 * The lens card (8.54 x 5.47 cm, Gudecard GS200PRO): name, shop, date and the lens numbers
 * only, at the positions of the Photoshop card (El_-Recovered.psd, 723 x 468 px).
 * Each text's ink starts exactly at (left, top) of that frame, like the saved workflow.
 */
object Card {
    private const val DPI = 600
    val W = (8.54 / 2.54 * DPI).roundToInt()   // 2017 px
    val H = (5.47 / 2.54 * DPI).roundToInt()   // 1292 px
    private const val S = 4f                    // work at 4x the PSD frame, like the original

    private var font: Typeface? = null

    private fun put(c: Canvas, p: Paint, text: String, size: Int, left: Int, top: Int) {
        if (text.isEmpty()) return
        p.textSize = size * S
        val b = Rect()
        p.getTextBounds(text, 0, text.length, b)
        c.drawText(text, left * S - b.left, top * S - b.top, p)
    }

    fun bitmap(ctx: Context, r: Rx): Bitmap {
        if (font == null) font = Typeface.createFromAsset(ctx.assets, "narrow_bold.ttf")
        val bm = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        bm.eraseColor(Color.WHITE)
        val c = Canvas(bm)
        c.scale(W / (723f * S), H / (468f * S))
        val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
        p.typeface = font
        p.color = Color.BLACK
        put(c, p, r.name.trim().uppercase(), 26, 267, 118)
        put(c, p, "ELVADILA OPTIQUE", 26, 266, 166)
        put(c, p, r.date.trim(), 25, 264, 217)
        val add = Fmt.addCard(r.add)
        val od = listOf(Fmt.sphCard(r.od.sph), Fmt.cylCard(r.od.cyl), Fmt.axisCard(r.od.axis), add)
        val og = listOf(Fmt.sphCard(r.og.sph), Fmt.cylCard(r.og.cyl), Fmt.axisCard(r.og.axis), add)
        // an axis means nothing without its cylinder
        val odAxis = if (od[1].isEmpty()) "" else od[2]
        val ogAxis = if (og[1].isEmpty()) "" else og[2]
        put(c, p, od[0], 31, 285, 327); put(c, p, od[1], 31, 364, 327)
        put(c, p, odAxis, 31, 456, 327); put(c, p, od[3], 31, 528, 327)
        put(c, p, og[0], 31, 283, 386); put(c, p, og[1], 31, 362, 386)
        put(c, p, ogAxis, 31, 455, 386); put(c, p, og[3], 31, 527, 386)
        return bm
    }

    fun png(ctx: Context, r: Rx, out: File): Bitmap {
        val bm = bitmap(ctx, r)
        FileOutputStream(out).use { bm.compress(Bitmap.CompressFormat.PNG, 100, it) }
        Png.setDpi(out, DPI)
        return bm
    }
}

/** Writes the pHYs chunk so the card prints at its real size (8.54 x 5.47 cm). */
object Png {
    fun setDpi(f: File, dpi: Int) {
        val data = f.readBytes()
        if (data.size < 33) return
        val ppm = (dpi / 0.0254).roundToInt()
        val chunk = java.io.ByteArrayOutputStream()
        val body = java.io.ByteArrayOutputStream()
        val d = java.io.DataOutputStream(body)
        d.writeBytes("pHYs"); d.writeInt(ppm); d.writeInt(ppm); d.writeByte(1)
        val bytes = body.toByteArray()
        val crc = java.util.zip.CRC32(); crc.update(bytes)
        val o = java.io.DataOutputStream(chunk)
        o.writeInt(9); o.write(bytes); o.writeInt(crc.value.toInt())
        // insert right after IHDR (8 byte signature + 25 byte IHDR chunk)
        val out = java.io.ByteArrayOutputStream()
        out.write(data, 0, 33)
        out.write(chunk.toByteArray())
        out.write(data, 33, data.size - 33)
        f.writeBytes(out.toByteArray())
    }
}
