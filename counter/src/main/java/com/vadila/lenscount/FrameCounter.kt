package com.vadila.lenscount

import kotlin.math.*

/**
 * Counts eyeglass frames hanging on display boards (columns of frames, one above the other), on the phone.
 * Frames are thin dark or coloured outlines on a light board: a black top-hat brings them out; the boards'
 * columns are found from where those outlines gather across the picture; in each column every frame is a bump
 * of outline along the column, one row apart; an empty slot (holes, a clear peg) has hardly any strong outline.
 */
object FrameCounter {

    /** px: ARGB pixels of the picture, w x h (about 1600 px on the long side works best). */
    fun count(px: IntArray, w: Int, h: Int): CountResult? {
        if (w < 50 || h < 50) return null
        // darkest channel: black and coloured rims both show
        val m = FloatArray(w * h) { val c = px[it]; min(min((c shr 16) and 255, (c shr 8) and 255), c and 255).toFloat() }
        val k = max(9, (min(w, h) / 57) or 1)
        val bg = minFilter(maxFilter(m, w, h, k), w, h, k)       // grey closing: the board without thin lines
        val b = FloatArray(w * h); val strong = FloatArray(w * h)
        for (i in m.indices) { val d = bg[i] - m[i]; if (d > 14f) b[i] = 1f; if (d > 32f) strong[i] = 1f }

        // row spacing of the frames
        val rows = FloatArray(h) { y -> var s = 0f; val r = y * w; for (x in 0 until w) s += b[r + x]; s / w }
        val Py = period(rows, max(8, h / 80), max(20, h / 8)).takeIf { it > 0 } ?: return null

        // columns: humps of outline across the picture, split at the low points between them
        val cols = FloatArray(w) { x -> var s = 0f; for (y in 0 until h) s += b[y * w + x]; s / h }
        val cs = smooth(cols, Py / 2)
        val humps = peaks(cs, (1.5f * Py).toInt(), 0.005f)
        if (humps.isEmpty()) return null
        val bounds = ArrayList<Int>()
        bounds += 0
        for (i in 0 until humps.size - 1) {
            var bi = humps[i]
            for (x in humps[i]..humps[i + 1]) if (cs[x] < cs[bi]) bi = x
            bounds += bi
        }
        bounds += w

        // in each column: one bump of outline per frame
        class Cand(val x0: Int, val x1: Int, val y: Int, val f: Float, val cx: Float)
        val cands = ArrayList<Cand>()
        for (i in 0 until bounds.size - 1) {
            val x0 = bounds[i]; val x1 = bounds[i + 1]
            if (x1 - x0 < 0.8f * Py) continue
            val py = FloatArray(h) { y -> var s = 0f; val r = y * w; for (x in x0 until x1) s += b[r + x]; s / (x1 - x0) }
            val sp = smooth(py, max(1, (0.15f * Py).toInt()))
            if (sp.max() < 0.04f) continue
            val pl = period(sp, (0.6f * Py).toInt(), (1.6f * Py).toInt()).takeIf { it > 0 } ?: Py
            val hw = (0.4f * Py).toInt()
            for (y in peaks(sp, (0.7f * pl).toInt(), max(0.02f, 0.1f * sp.max()))) {
                var s = 0f; var n = 0; var sx = 0f
                for (yy in max(0, y - hw) until min(h, y + hw)) {
                    val r = yy * w
                    for (x in x0 until x1) { val v = strong[r + x]; s += v; sx += v * x; n++ }
                }
                if (n == 0) continue
                cands += Cand(x0, x1, y, s / n, if (s > 0) sx / s else (x0 + x1) / 2f)
            }
        }
        if (cands.isEmpty()) return null
        // a frame has much more strong outline than an empty slot
        val fs = cands.map { it.f }.filter { it > 0.05f }.sorted()
        if (fs.isEmpty()) return null
        val thr = 0.62f * fs[fs.size / 2]
        val pts = cands.filter { it.f >= thr }.map { floatArrayOf(it.cx, it.y.toFloat()) }
        if (pts.isEmpty()) return null
        val xs = pts.map { it[0] }; val ys = pts.map { it[1] }
        val box = Box(max(0, (xs.min() - Py).toInt()), max(0, (ys.min() - Py / 2).toInt()),
            min(w, (xs.max() + Py).toInt()), min(h, (ys.max() + Py / 2).toInt()))
        val agree = cands.count { it.f >= thr && it.f >= 0.8f * fs[fs.size / 2] }.toFloat() / pts.size
        return CountResult(pts.size, pts, emptyList(), box, true, Py.toFloat(), (0.3f + 0.5f * agree).coerceIn(0f, 1f))
    }

    // ---------- helpers ----------

    /** Strongest repeat length of a profile between lo and hi (autocorrelation), or 0. */
    private fun period(p: FloatArray, lo: Int, hi: Int): Int {
        val n = p.size
        val win = max(9, n / 6)
        val d = FloatArray(n)
        val pre = DoubleArray(n + 1)
        for (i in 0 until n) pre[i + 1] = pre[i] + p[i]
        for (i in 0 until n) { val a = max(0, i - win / 2); val b = min(n, i + win / 2 + 1); d[i] = (p[i] - (pre[b] - pre[a]) / (b - a)).toFloat() }
        var best = 0; var bv = 0.0
        for (L in max(1, lo) until min(hi, n / 2)) {
            var s = 0.0
            for (i in 0 until n - L) s += d[i] * d[i + L]
            s /= (n - L)
            if (s > bv) { bv = s; best = L }
        }
        return best
    }

    /** Local maxima at least `dist` apart (higher first) with at least `prom` prominence. */
    private fun peaks(p: FloatArray, dist: Int, prom: Float): List<Int> {
        val n = p.size
        val cand = ArrayList<Int>()
        var i = 1
        while (i < n - 1) {
            if (p[i] > p[i - 1]) {
                var j = i
                while (j + 1 < n && p[j + 1] == p[i]) j++
                if (j + 1 < n && p[j + 1] < p[i]) { cand += (i + j) / 2 }
                i = j + 1
            } else i++
        }
        val ok = cand.filter { c ->
            var l = c; var lm = p[c]
            while (l > 0 && p[l - 1] <= p[c]) { l--; lm = min(lm, p[l]) }
            var r = c; var rm = p[c]
            while (r < n - 1 && p[r + 1] <= p[c]) { r++; rm = min(rm, p[r]) }
            p[c] - max(lm, rm) >= prom
        }.sortedByDescending { p[it] }
        val kept = ArrayList<Int>()
        for (c in ok) if (kept.none { abs(it - c) < dist }) kept += c
        return kept.sorted()
    }

    private fun smooth(p: FloatArray, hw: Int): FloatArray {
        val n = p.size
        val pre = DoubleArray(n + 1)
        for (i in 0 until n) pre[i + 1] = pre[i] + p[i]
        return FloatArray(n) { val a = max(0, it - hw); val b = min(n, it + hw + 1); ((pre[b] - pre[a]) / (b - a)).toFloat() }
    }

    private fun maxFilter(a: FloatArray, w: Int, h: Int, k: Int) = filter(a, w, h, k, true)
    private fun minFilter(a: FloatArray, w: Int, h: Int, k: Int) = filter(a, w, h, k, false)

    /** Separable k x k running max (or min) with a monotonic queue: linear time. */
    private fun filter(a: FloatArray, w: Int, h: Int, k: Int, isMax: Boolean): FloatArray {
        val r = k / 2
        val tmp = FloatArray(w * h); val out = FloatArray(w * h)
        val q = IntArray(max(w, h) + k)
        fun better(x: Float, y: Float) = if (isMax) x >= y else x <= y
        fun pass(src: FloatArray, dst: FloatArray, len: Int, lines: Int, idx: (Int, Int) -> Int) {
            for (line in 0 until lines) {
                var head = 0; var tail = 0
                var j = 0
                for (i in 0 until len + r) {
                    if (i < len) {
                        val v = src[idx(line, i)]
                        while (tail > head && better(v, src[idx(line, q[tail - 1])])) tail--
                        q[tail++] = i
                    }
                    val c = i - r
                    if (c >= 0) {
                        while (q[head] < c - r) head++
                        dst[idx(line, c)] = src[idx(line, q[head])]
                        j++
                    }
                }
            }
        }
        pass(a, tmp, w, h) { line, i -> line * w + i }
        pass(tmp, out, h, w) { line, i -> i * w + line }
        return out
    }
}
