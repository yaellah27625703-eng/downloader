package com.vadila.lenscount

import android.content.Context
import android.graphics.*
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import kotlin.math.*

/**
 * The photo with one numbered dot per packet.
 * One finger: draw a box around the row (at normal size) or move the picture (when zoomed).
 * Tap a dot to remove it, tap an empty spot to add one. Two fingers: zoom.
 */
class CountView(ctx: Context) : View(ctx) {

    var bitmap: Bitmap? = null
        set(v) { field = v; zoom = 1f; panX = 0f; panY = 0f; requestLayout(); invalidate() }

    /** dots in bitmap pixels */
    val points = ArrayList<PointF>()
    /** separators [x1,y1,x2,y2] in bitmap pixels */
    var seps: List<FloatArray> = emptyList()
    var box: RectF? = null
    var vertical = true
    /** frames on a display wall: number column by column, top to bottom */
    var grid = false
    /** packet width in bitmap pixels (sizes the dots) */
    var pitch = 30f

    var onRegion: ((RectF) -> Unit)? = null
    var onEdit: (() -> Unit)? = null

    private val dp = resources.displayMetrics.density
    private var base = 1f
    private var ox = 0f
    private var oy = 0f
    private var zoom = 1f
    private var panX = 0f
    private var panY = 0f

    private val pBox = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; color = 0xFF8FE3C0.toInt(); strokeWidth = 2f * dp
        pathEffect = DashPathEffect(floatArrayOf(10f * dp, 6f * dp), 0f)
    }
    private val pSep = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = 0x99FFD54F.toInt(); strokeWidth = 1.5f * dp }
    private val pDot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF8FE3C0.toInt() }
    private val pRing = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = 0xFF0E1A17.toInt(); strokeWidth = 1.5f * dp }
    private val pNum = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF0E1A17.toInt(); textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD }
    private val pDrag = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = Color.WHITE; strokeWidth = 2f * dp }
    private val pDragFill = Paint().apply { color = 0x338FE3C0 }
    private val pEmpty = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF7F8C88.toInt(); textAlign = Paint.Align.CENTER; textSize = 15f * dp }

    private val scaler = ScaleGestureDetector(ctx, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean {
            val nz = (zoom * d.scaleFactor).coerceIn(1f, 8f)
            val f = nz / zoom
            panX = d.focusX - (d.focusX - panX) * f
            panY = d.focusY - (d.focusY - panY) * f
            zoom = nz
            clampPan(); invalidate()
            return true
        }
    })

    fun resetZoom() { zoom = 1f; panX = 0f; panY = 0f; invalidate() }
    val zoomed get() = zoom > 1.01f

    override fun onMeasure(wSpec: Int, hSpec: Int) {
        val w = MeasureSpec.getSize(wSpec)
        val b = bitmap
        val h = if (b == null) (w * 0.75f).toInt() else min((w * b.height / b.width.toFloat()).toInt(), (w * 1.6f).toInt())
        setMeasuredDimension(w, h)
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { layoutBitmap() }

    private fun layoutBitmap() {
        val b = bitmap ?: return
        base = min(width / b.width.toFloat(), height / b.height.toFloat())
        ox = (width - b.width * base) / 2f
        oy = (height - b.height * base) / 2f
    }

    private fun clampPan() {
        val w = width.toFloat(); val h = height.toFloat()
        panX = panX.coerceIn(w - w * zoom, 0f)
        panY = panY.coerceIn(h - h * zoom, 0f)
    }

    // screen <-> bitmap
    private fun toScreen(x: Float, y: Float) = PointF((x * base + ox) * zoom + panX, (y * base + oy) * zoom + panY)
    private fun toBitmap(x: Float, y: Float) = PointF(((x - panX) / zoom - ox) / base, ((y - panY) / zoom - oy) / base)

    private fun dotRadiusScreen() = (pitch * 0.30f * base * zoom).coerceIn(7f * dp, 16f * dp)

    override fun onDraw(c: Canvas) {
        val b = bitmap
        if (b == null) {
            c.drawText("صوّر صف الأغلفة أو اختر صورة", width / 2f, height / 2f, pEmpty)
            return
        }
        layoutBitmap()
        c.save()
        c.translate(panX, panY); c.scale(zoom, zoom); c.translate(ox, oy); c.scale(base, base)
        c.drawBitmap(b, 0f, 0f, null)
        val k = 1f / (base * zoom)
        pSep.strokeWidth = 1.5f * dp * k
        for (s in seps) c.drawLine(s[0], s[1], s[2], s[3], pSep)
        box?.let { pBox.strokeWidth = 2f * dp * k; pBox.pathEffect = DashPathEffect(floatArrayOf(10f * dp * k, 6f * dp * k), 0f); c.drawRect(it, pBox) }
        c.restore()

        val r = dotRadiusScreen()
        pNum.textSize = r * (if (points.size >= 100) 0.85f else 1.05f)
        pRing.strokeWidth = max(1f, r * 0.12f)
        for ((i, p) in points.withIndex()) {
            val s = toScreen(p.x, p.y)
            if (s.x < -r || s.y < -r || s.x > width + r || s.y > height + r) continue
            c.drawCircle(s.x, s.y, r, pDot)
            c.drawCircle(s.x, s.y, r, pRing)
            c.drawText((i + 1).toString(), s.x, s.y + pNum.textSize * 0.36f, pNum)
        }
        drag?.let { c.drawRect(it, pDragFill); c.drawRect(it, pDrag) }
    }

    // ---- touch ----
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var moved = false
    private var multi = false
    private var drag: RectF? = null

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (bitmap == null) return false
        scaler.onTouchEvent(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                downX = e.x; downY = e.y; lastX = e.x; lastY = e.y
                moved = false; multi = false; drag = null
            }
            MotionEvent.ACTION_POINTER_DOWN -> { multi = true; drag = null; invalidate() }
            MotionEvent.ACTION_MOVE -> {
                if (multi || e.pointerCount > 1) {
                    multi = true
                } else {
                    if (!moved && hypot(e.x - downX, e.y - downY) > 10f * dp) moved = true
                    if (moved) {
                        if (zoomed) {
                            panX += e.x - lastX; panY += e.y - lastY; clampPan()
                        } else {
                            drag = RectF(min(downX, e.x), min(downY, e.y), max(downX, e.x), max(downY, e.y))
                        }
                        invalidate()
                    }
                }
                lastX = e.x; lastY = e.y
            }
            MotionEvent.ACTION_UP -> {
                val d = drag
                drag = null
                if (!multi) {
                    if (d != null && d.width() > 24 * dp && d.height() > 16 * dp) {
                        val a = toBitmap(d.left, d.top); val b = toBitmap(d.right, d.bottom)
                        val bm = bitmap!!
                        onRegion?.invoke(RectF(a.x.coerceIn(0f, bm.width.toFloat()), a.y.coerceIn(0f, bm.height.toFloat()),
                            b.x.coerceIn(0f, bm.width.toFloat()), b.y.coerceIn(0f, bm.height.toFloat())))
                    } else if (!moved) tap(e.x, e.y)
                }
                invalidate()
                parent?.requestDisallowInterceptTouchEvent(false)
            }
            MotionEvent.ACTION_CANCEL -> { drag = null; invalidate() }
        }
        return true
    }

    private fun tap(x: Float, y: Float) {
        val bm = bitmap ?: return
        val r = dotRadiusScreen() * 1.35f
        var hit = -1
        var bestD = Float.MAX_VALUE
        for ((i, p) in points.withIndex()) {
            val s = toScreen(p.x, p.y)
            val dd = hypot(s.x - x, s.y - y)
            if (dd < r && dd < bestD) { bestD = dd; hit = i }
        }
        if (hit >= 0) points.removeAt(hit)
        else {
            val b = toBitmap(x, y)
            if (b.x < 0 || b.y < 0 || b.x > bm.width || b.y > bm.height) return
            points += b
            sortPoints()
        }
        performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        invalidate()
        onEdit?.invoke()
    }

    fun sortPoints() {
        if (grid) {
            points.sortBy { it.x }
            val out = ArrayList<PointF>(); var cur = ArrayList<PointF>()
            for (p in points) {
                if (cur.isNotEmpty() && p.x - cur.last().x > pitch * 0.8f) { out += cur.sortedBy { it.y }; cur = ArrayList() }
                cur += p
            }
            out += cur.sortedBy { it.y }
            points.clear(); points.addAll(out); return
        }
        if (vertical) points.sortBy { it.x } else points.sortBy { it.y }
    }

    /** The photo with the numbered dots, for sharing. */
    fun renderResult(title: String): Bitmap? {
        val b = bitmap ?: return null
        val pad = (b.width * 0.06f).toInt()
        val out = Bitmap.createBitmap(b.width, b.height + pad, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        c.drawColor(0xFF12201C.toInt())
        c.drawBitmap(b, 0f, pad.toFloat(), null)
        val r = (pitch * 0.30f).coerceIn(b.width / 140f, b.width / 45f)
        val num = Paint(pNum).apply { textSize = r * 1.05f }
        val ring = Paint(pRing).apply { strokeWidth = max(1f, r * 0.12f) }
        for ((i, p) in points.withIndex()) {
            c.drawCircle(p.x, p.y + pad, r, pDot); c.drawCircle(p.x, p.y + pad, r, ring)
            c.drawText((i + 1).toString(), p.x, p.y + pad + num.textSize * 0.36f, num)
        }
        val t = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF8FE3C0.toInt(); textSize = pad * 0.5f; typeface = Typeface.DEFAULT_BOLD; textAlign = Paint.Align.CENTER }
        c.drawText(title, b.width / 2f, pad * 0.68f, t)
        return out
    }
}
