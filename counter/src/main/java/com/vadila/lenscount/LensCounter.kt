package com.vadila.lenscount

import kotlin.math.*

/** Rectangle in working-image pixels (right/bottom exclusive). */
class Box(val l: Int, val t: Int, val r: Int, val b: Int) {
    val w get() = r - l
    val h get() = b - t
    fun clip(W: Int, H: Int) = Box(l.coerceIn(0, W - 1), t.coerceIn(0, H - 1), r.coerceIn(1, W), b.coerceIn(1, H))
}

class CountResult(
    val count: Int,
    /** one dot per packet: [x, y] in working-image pixels */
    val points: List<FloatArray>,
    /** separator lines between packets: [x1, y1, x2, y2] */
    val seps: List<FloatArray>,
    val box: Box,
    /** true = packets stand side by side (separators run vertically) */
    val vertical: Boolean,
    val period: Float,
    /** 0..1 */
    val confidence: Float,
    /** for choosing between the two directions: real-looking separators times how many packets they explain */
    val quality: Float = confidence
)

private class Band(
    var seps: FloatArray, val scol: FloatArray, val x0: Int, val yc: Float, val y0: Int, val y1: Int,
    val period: Float, val strength: Float,
    /** packet width at each column from x0 (packets standing and lying in one row look thin and wide); null = one width */
    val ploc: FloatArray? = null
) {
    /** packet width around column x */
    fun pAt(x: Float): Float {
        val pl = ploc ?: return period
        return pl[(x - x0).roundToInt().coerceIn(0, pl.size - 1)]
    }

    /** tilt (dx per dy) of the packet edges at column x: it changes along the row (perspective, packets leaning) */
    fun slope(x: Float) = scol[(x - x0).roundToInt().coerceIn(0, scol.size - 1)]
    fun xAt(sep: Float, y: Float) = sep + (y - yc) * slope(sep)
}

/**
 * Counts packets (lens envelopes) standing in a row, entirely on the phone.
 * The row is found as the band whose edge profile repeats most regularly; the tilt is found by
 * shearing the band until the packet edges line up; the packet width comes from the autocorrelation
 * of the edge profile, and every separator is then placed by dynamic programming (one separator per
 * packet width, tolerant to perspective and missing edges). Sub-bands vote on the final number.
 */
object LensCounter {

    private val pool = java.util.concurrent.Executors.newFixedThreadPool(max(2, Runtime.getRuntime().availableProcessors())) { r ->
        Thread(r, "lens-count").apply { isDaemon = true }
    }

    /** gray: luminance, row-major w*h. mode: 0 = auto, 1 = packets side by side, 2 = packets stacked. */
    /** hint: an expected number of packets (from the online reading), 0 = none. */
    fun count(gray: FloatArray, w: Int, h: Int, roi: Box?, mode: Int = 0, hint: Int = 0): CountResult? {
        val outer = java.util.concurrent.Executors.newFixedThreadPool(2)
        try {
            val jobs = ArrayList<java.util.concurrent.Future<CountResult?>>()
            if (mode != 2) jobs += outer.submit<CountResult?> { runOrient(gray, w, h, roi, false, hint) }
            if (mode != 1) jobs += outer.submit<CountResult?> {
                runOrient(transpose(gray, w, h), h, w, roi?.let { Box(it.t, it.l, it.b, it.r) }, true, hint)
            }
            val all = jobs.mapNotNull { it.get() }
            return if (hint > 0) all.minByOrNull { abs(it.count - hint) } else pick(all)
        } finally { outer.shutdown() }
    }

    /**
     * How sharp the photo is: strongest edges of the photo against the same photo blurred by 3 px.
     * About 3.5 to 6 for a sharp photo, under 1.8 for a blurred one.
     */
    fun sharpness(gray: FloatArray, w: Int, h: Int): Float {
        fun p99(a: FloatArray): Float {
            val hist = IntArray(512)
            var n = 0
            for (y in 0 until h - 1) for (x in 0 until w - 1) {
                val i = y * w + x
                val gx = a[i + 1] - a[i]; val gy = a[i + w] - a[i]
                hist[min(511, (sqrt(gx * gx + gy * gy) * 2f).toInt())]++; n++
            }
            var c = 0; val t = (n * 0.99f).toInt()
            for (k in 0 until 512) { c += hist[k]; if (c >= t) return k / 2f + 0.25f }
            return 255f
        }
        val b = gauss(gray, w, h, 3f)
        return p99(gray) / max(0.5f, p99(b))
    }

    /** Of the two directions, the one whose separators look most like real packet edges (a row has at least 3). */
    private fun pick(out: List<CountResult>): CountResult? {
        val rows = out.filter { it.count >= 3 }
        return (rows.ifEmpty { out }).maxByOrNull { it.quality }
    }

    private fun runOrient(g: FloatArray, w: Int, h: Int, roi: Box?, transposed: Boolean, hint: Int = 0): CountResult? {
        val G = gradX(g, w, h)
        val E = edgeMap(G)
        val box0 = roi?.clip(w, h) ?: autoBox(E, G, w, h) ?: return null
        if (box0.w < 20 || box0.h < 4) return null
        var (best, conf) = vote(E, w, h, box0, G, g, hint) ?: return null
        var box = box0
        // keep only the rows where the separators really are edges, then count again on that band
        rows(G, w, h, best, box0)?.let { (t0, b0) ->
            // a box drawn by hand is a hard limit; the automatic one may grow to the packets' real top and bottom
            val t = if (roi != null) max(t0, box0.t) else t0
            val b = if (roi != null) min(b0, box0.b) else b0
            if (b - t >= 6 && (abs(t - box0.t) > 2 || abs(b - box0.b) > 2)) {
                val nb = Box(box0.l, t, box0.r, b)
                vote(E, w, h, nb, G, g, hint)?.let { box = nb; best = it.first; conf = it.second }
            }
        }
        val pts = ArrayList<FloatArray>()
        val segs = ArrayList<FloatArray>()
        val s = best.seps
        val P = best.period
        for (i in s.indices) {
            val x = s[i]
            segs += floatArrayOf(best.xAt(x, best.y0.toFloat()), best.y0.toFloat(), best.xAt(x, best.y1.toFloat()), best.y1.toFloat())
            if (i > 0) {
                val k = max(1, ((x - s[i - 1]) / best.pAt((x + s[i - 1]) / 2f)).roundToInt())
                for (j in 0 until k) pts += floatArrayOf(s[i - 1] + (x - s[i - 1]) * (j + 0.5f) / k, best.yc)
            }
        }
        val shown = Box(
            max(box.l, (s.first() - best.pAt(s.first()) / 2).toInt()), box.t,
            min(box.r, (s.last() + best.pAt(s.last()) / 2).toInt() + 1), box.b
        )
        // how much the separators look like real packet edges along their whole length (clutter does not)
        val coh = coherence(G, w, best)
        val quality = coh * ln(1f + pts.size) * sqrt(max(0f, conf))
        conf *= 0.4f + 0.6f * coh
        return if (!transposed) CountResult(pts.size, pts, segs, shown, true, P, conf, quality)
        else CountResult(
            pts.size,
            pts.map { floatArrayOf(it[1], it[0]) },
            segs.map { floatArrayOf(it[1], it[0], it[3], it[2]) },
            Box(shown.t, shown.l, shown.b, shown.r), false, P, conf, quality
        )
    }

    /** Sub-bands each count; the number most of them agree on wins. */
    private fun vote(G: FloatArray, w: Int, h: Int, box: Box, Graw: FloatArray, g: FloatArray, hint: Int = 0): Pair<Band, Float>? {
        val bh = box.h
        val spans = ArrayList<IntArray>()
        spans += intArrayOf(box.t, box.b)
        if (bh >= 30) {
            spans += intArrayOf(box.t, box.t + bh / 2)
            spans += intArrayOf(box.t + bh / 4, box.t + 3 * bh / 4)
            spans += intArrayOf(box.b - bh / 2, box.b)
        }
        // two independent readings per sub-band: how much of each line is edge, and the median edge strength along it
        val jobs = ArrayList<java.util.concurrent.Callable<Band?>>()
        for (sp in spans) for (raw in 0..1) jobs += java.util.concurrent.Callable {
            analyze(G, w, h, box.l, box.r, sp[0], sp[1], if (raw == 1) Graw else null, hint, g)?.takeIf { it.seps.size >= 2 }?.also {
                trimEnds(Graw, w, h, it); fixEnds(g, Graw, w, h, it)
            }
        }
        val res = pool.invokeAll(jobs).mapNotNull { it.get() }
        if (res.isEmpty()) return null
        val groups = res.groupBy { packets(it) }
        val win = if (hint > 0) groups.minWithOrNull(compareBy<Map.Entry<Int, List<Band>>> { abs(it.key - hint) }.thenByDescending { it.value.sumOf { b -> b.strength.toDouble() } })!!
        else groups.maxByOrNull { (_, v) -> v.sumOf { it.strength.toDouble() } }!!
        val best = win.value.maxByOrNull { it.strength }!!
        val agree = win.value.size.toFloat() / res.size
        return best to (best.strength * (0.55f + 0.45f * agree)).coerceIn(0f, 1f)
    }

    /**
     * Normalized cross-correlation of the profiles with the average look of the separators found so far
     * (edge strength and brightness in a window of about one packet width). 1 = looks exactly like a separator.
     */
    private fun selfMatch(p: FloatArray, pg: FloatArray, seps: FloatArray, P: Float): FloatArray? {
        val n = p.size
        val hw = max(3, (0.45f * P).roundToInt())
        val L = 2 * hw + 1
        fun std(a: FloatArray): Float { val m = a.average(); var v = 0.0; for (x in a) v += (x - m) * (x - m); return sqrt(v / a.size).toFloat() }
        val se = max(1e-6f, std(p)); val sg = max(1e-6f, std(pg))
        val te = FloatArray(L); val tg = FloatArray(L)
        var cnt = 0
        for (i in 1 until seps.size - 1) {
            val c = seps[i].roundToInt()
            if (c - hw < 0 || c + hw >= n) continue
            var me = 0f; var mg = 0f
            for (j in -hw..hw) { me += p[c + j]; mg += pg[c + j] }
            me /= L; mg /= L
            for (j in -hw..hw) { te[j + hw] += (p[c + j] - me) / se; tg[j + hw] += (pg[c + j] - mg) / sg }
            cnt++
        }
        if (cnt < 4) return null
        var tn = 0f
        for (j in 0 until L) { te[j] /= cnt; tg[j] /= cnt; tn += te[j] * te[j] + tg[j] * tg[j] }
        tn = sqrt(tn)
        if (tn < 1e-6f) return null
        val out = FloatArray(n)
        for (c in 0 until n) {
            var me = 0f; var mg = 0f; var k = 0
            for (j in -hw..hw) { val x = c + j; if (x in 0 until n) { me += p[x]; mg += pg[x]; k++ } }
            me /= k; mg /= k
            var dot = 0f; var nn = 0f
            for (j in -hw..hw) {
                val x = c + j
                if (x !in 0 until n) continue
                val a = (p[x] - me) / se; val b = (pg[x] - mg) / sg
                dot += a * te[j + hw] + b * tg[j + hw]; nn += a * a + b * b
            }
            out[c] = if (nn < 1e-9f) 0f else dot / (sqrt(nn) * tn)
        }
        return out
    }

    /** Median over separators of the share of rows where the separator is a sharper edge than half a packet away. */
    private fun coherence(G: FloatArray, w: Int, band: Band): Float {
        val s = band.seps
        if (s.size < 2) return 0f
        val fr = FloatArray(s.size) { i ->
            val hp = band.pAt(s[i]) / 2
            var hit = 0; var tot = 0
            var y = band.y0
            while (y < band.y1) {
                val yf = y.toFloat()
                val e = gAt(G, w, band.xAt(s[i], yf), y)
                val n1 = gAt(G, w, band.xAt(s[i] - hp, yf), y); val n2 = gAt(G, w, band.xAt(s[i] + hp, yf), y)
                if (e >= 2f + 1.3f * max(n1, n2)) hit++
                tot++; y += 2
            }
            if (tot == 0) 0f else hit.toFloat() / tot
        }
        fr.sort()
        return fr[fr.size / 2]
    }

    private fun packets(b: Band): Int {
        val s = b.seps
        var c = 0
        for (i in 1 until s.size) c += max(1, ((s[i] - s[i - 1]) / b.pAt((s[i] + s[i - 1]) / 2f)).roundToInt())
        return c
    }

    private fun packets(s: FloatArray, P: Float, pl: FloatArray?): Int {
        var c = 0
        for (i in 1 until s.size) {
            val w = if (pl == null) P else pl[((s[i] + s[i - 1]) / 2f).roundToInt().coerceIn(0, pl.size - 1)]
            c += max(1, ((s[i] - s[i - 1]) / w).roundToInt())
        }
        return c
    }

    private fun gAt(G: FloatArray, w: Int, x: Float, y: Int): Float {
        val xi = x.roundToInt()
        if (xi < 1 || xi >= w - 1) return 0f
        val r = y * w
        return max(G[r + xi], max(G[r + xi - 1], G[r + xi + 1]))
    }

    /**
     * Rows where the separators are clearly stronger edges than the packet middles, followed up and down
     * from the band through the whole picture: this gives the true top and bottom of the row of packets.
     */
    private fun rows(G: FloatArray, w: Int, h: Int, band: Band, box: Box): Pair<Int, Int>? {
        val s = band.seps
        if (s.size < 3) return null
        val ratio = FloatArray(h)
        for (y in 0 until h) {
            val yf = y.toFloat()
            var se = 0f; var mi = 0f
            for (i in s.indices) {
                se += gAt(G, w, band.xAt(s[i], yf), y)
                if (i > 0) mi += gAt(G, w, band.xAt((s[i - 1] + s[i]) / 2f, yf), y)
            }
            se /= s.size; mi /= (s.size - 1)
            ratio[y] = (se + 1f) / (mi + 1f) * if (se < 4f) 0.5f else 1f
        }
        val r = smooth(ratio, 3)
        val ok = BooleanArray(h) { r[it] > 1.12f }
        val gap = max(3, (band.period / 3).toInt())  // along the separators, not across
        // close short gaps
        var i = 0
        while (i < h) {
            if (!ok[i]) {
                var j = i
                while (j < h && !ok[j]) j++
                if (i > 0 && j < h && j - i <= gap) for (k in i until j) ok[k] = true
                i = j
            } else i++
        }
        var bs = -1; var bl = 0; var st = -1
        for (k in 0..h) {
            if (k < h && ok[k]) { if (st < 0) st = k }
            else if (st >= 0) {
                val overlap = min(k, box.b) - max(st, box.t)
                if (overlap > 0 && k - st > bl) { bl = k - st; bs = st }
                st = -1
            }
        }
        if (bs < 0) return null
        return bs to (bs + bl)
    }

    private fun trimEnds(G: FloatArray, w: Int, h: Int, band: Band) {
        val s = band.seps
        if (s.size < 4) return
        val c = FloatArray(s.size) { i ->
            val hp = band.pAt(s[i]) / 2
            lineStrength(G, w, band, s[i]) - 0.5f * (lineStrength(G, w, band, s[i] - hp) + lineStrength(G, w, band, s[i] + hp))
        }
        val med = c.sorted()[c.size / 2]
        var a = 0; var b = s.size - 1
        while (b - a >= 3 && c[a] < 0.3f * med) a++
        while (b - a >= 3 && c[b] < 0.3f * med) b--
        if (a > 0 || b < s.size - 1) band.seps = s.copyOfRange(a, b + 1)
    }

    private fun lineStrength(G: FloatArray, w: Int, band: Band, x: Float): Float {
        var t = 0f
        for (y in band.y0 until band.y1) t += gAt(G, w, band.xAt(x, y.toFloat()), y)
        return t / max(1, band.y1 - band.y0)
    }

    /** Mean brightness and texture of the strip between two separators. */
    private fun stripLook(g: FloatArray, G: FloatArray, w: Int, band: Band, a: Float, b: Float): FloatArray {
        var sg = 0.0; var sG = 0.0; var c = 0
        val n = max(5, (b - a).toInt())
        for (j in (n / 5)..(n - n / 5)) {
            val x = a + (b - a) * j / n
            var y = band.y0
            while (y < band.y1) {
                val xi = band.xAt(x, y.toFloat()).roundToInt()
                if (xi in 1 until w - 1) { sg += g[y * w + xi]; sG += G[y * w + xi]; c++ }
                y += 2
            }
        }
        return if (c == 0) floatArrayOf(0f, 0f) else floatArrayOf((sg / c).toFloat(), (sG / c).toFloat())
    }

    /** Ends of the row: merge a sliver, and add an end packet whose outer edge the chain missed. */
    private fun fixEnds(g: FloatArray, G: FloatArray, w: Int, h: Int, band: Band) {
        var s = band.seps.toMutableList()
        if (s.size < 4) return
        fun str(x: Float) = lineStrength(G, w, band, x)
        // what a packet looks like here
        val looks = (1 until s.size).map { stripLook(g, G, w, band, s[it - 1], s[it]) }
        val br = looks.map { it[0] }.sorted(); val tx = looks.map { it[1] }.sorted()
        val q = { l: List<Float>, f: Float -> l[((l.size - 1) * f).roundToInt()] }
        val bLo = q(br, 0.1f); val bHi = q(br, 0.9f); val tLo = q(tx, 0.1f)
        val spread = max(12f, (bHi - bLo))
        val med = s.map { str(it) }.sorted()[s.size / 2]
        fun likePacket(a: Float, b: Float): Boolean {
            val l = stripLook(g, G, w, band, a, b)
            return l[0] >= bLo - 0.35f * spread && l[0] <= bHi + 0.35f * spread && l[1] >= 0.6f * tLo
        }
        val pm = q(br, 0.5f)
        // robust spread (median deviation): a few odd strips at the ends must not widen it
        val mad = br.map { abs(it - pm) }.sorted()[br.size / 2]
        val sr = max(12f, 2.2f * mad)
        fun alien(a: Float, b: Float): Boolean {
            val l = stripLook(g, G, w, band, a, b)
            val off = abs(l[0] - pm)
            return off > 1.5f * sr + 12f || (l[1] < 0.3f * tLo && off > sr)
        }
        // an end "packet" that is really carton margin or background
        while (s.size > 3 && alien(s[0], s[1])) s.removeAt(0)
        while (s.size > 3 && alien(s[s.size - 2], s[s.size - 1])) s.removeAt(s.size - 1)
        // slivers at the ends
        val pa = band.pAt(s[0]); val pb = band.pAt(s.last())
        if (s[1] - s[0] < 0.72f * pa && s.size > 3) { if (str(s[0]) >= str(s[1]) && s[2] - s[0] <= 1.45f * pa) s.removeAt(1) else s.removeAt(0) }
        val m = s.size
        if (m > 3 && s[m - 1] - s[m - 2] < 0.72f * pb) { if (str(s[m - 1]) >= str(s[m - 2]) && s[m - 1] - s[m - 3] <= 1.45f * pb) s.removeAt(m - 2) else s.removeAt(m - 1) }
        while (s.size > 3 && s[1] - s[0] > 1.55f * band.pAt(s[0]) && !likePacket(s[0], s[1])) s.removeAt(0)
        while (s.size > 3 && s[s.size - 1] - s[s.size - 2] > 1.55f * band.pAt(s.last()) && !likePacket(s[s.size - 2], s[s.size - 1])) s.removeAt(s.size - 1)
        for (side in 0..1) {
            var softUsed = false
            repeat(2) {
                val e = if (side == 0) s.first() else s.last()
                val P = band.pAt(e)
                var bx = -1f; var bs = 0f; var bd = 0f
                var d = 0.7f * P
                while (d <= 1.5f * P) {
                    val x = if (side == 0) e - d else e + d
                    if (x > 2 && x < w - 3) { val v = str(x); if (v > bs) { bs = v; bx = x; bd = d } }
                    d += 0.5f
                }
                // the best edge must be a real peak inside the window, not the window's border
                if (bd < 0.78f * P) { bx = -1f; bs = 0f }
                val sgn = if (side == 0) -1f else 1f
                val strong = bx > 0 && bs >= 0.6f * med && (if (side == 0) likePacket(bx, e) else likePacket(e, bx))
                // soft outer edge (last packet seen at an angle): the strip looks like a packet, not like what lies beyond
                var soft = false
                val o1 = e + sgn * 1.6f * P; val o2 = e + sgn * 2.6f * P
                if (!strong && min(o1, o2) > 2 && max(o1, o2) < w - 3) {
                    val i1 = e + sgn * 0.15f * P; val i2 = e + sgn * P
                    val strip = stripLook(g, G, w, band, min(i1, i2), max(i1, i2))
                    val out = stripLook(g, G, w, band, min(o1, o2), max(o1, o2))
                    soft = out[1] < 0.35f * tLo && strip[1] >= 0.33f * tLo && strip[1] >= 2.2f * out[1] &&
                        abs(out[0] - pm) > 0.8f * sr + 15f && abs(strip[0] - pm) < abs(out[0] - pm) &&
                        abs(strip[0] - pm) < sr + 45f
                }
                        if (!strong && (!soft || softUsed)) return@repeat
                if (!strong) softUsed = true
                if (bx < 0 || bs < 0.3f * med) bx = e + sgn * P
                if (strong && alien(min(e, bx), max(e, bx))) return@repeat
                if (side == 0) s.add(0, bx) else s.add(bx)
            }
        }
        band.seps = s.toFloatArray()
    }

    /**
     * Finds the band that holds the row of packets: every horizontal band is counted quickly (tilt, packet width,
     * chain of separators) and judged by how much its separators look like real edges along their whole length;
     * the row is the tallest run of good bands with the same packet width.
     */
    private fun autoBox(E: FloatArray, G: FloatArray, w: Int, h: Int): Box? {
        val hb = max(12, h / 8)
        val step = max(4, hb / 3)
        val ys = ArrayList<Int>()
        var y = 0
        while (y + hb <= h) { ys += y; y += step }
        if (ys.isEmpty()) return null
        val per = FloatArray(ys.size)
        val qual = FloatArray(ys.size)
        val ex0 = FloatArray(ys.size); val ex1 = FloatArray(ys.size)
        val jobs = ys.map { y0 -> java.util.concurrent.Callable { bandQuality(E, G, w, h, y0, y0 + hb) } }
        for ((k, f) in pool.invokeAll(jobs).withIndex()) {
            val r = f.get() ?: continue
            per[k] = r[0]; qual[k] = r[1]; ex0[k] = r[2]; ex1[k] = r[3]
        }
        // the row of packets = the run of bands with the same packet width and the most quality behind it
        var bestLo = -1; var bestHi = -1; var bestSum = 0f
        for (k in ys.indices) {
            if (qual[k] <= 0f) continue
            var hi = k; var sum = qual[k]
            val P = per[k]
            while (hi + 1 < ys.size && qual[hi + 1] > 0f && abs(per[hi + 1] - P) < 0.2f * P) { hi++; sum += qual[hi] }
            if (sum > bestSum) { bestSum = sum; bestLo = k; bestHi = hi }
        }
        if (bestLo < 0) return null
        var l = Float.MAX_VALUE; var r = 0f; var pm = 0f
        for (k in bestLo..bestHi) { l = min(l, ex0[k]); r = max(r, ex1[k]); pm = max(pm, per[k]) }
        val x0 = max(0, (l - 2f * pm).toInt()); val x1 = min(w, (r + 2f * pm).toInt() + 1)
        return Box(if (x1 - x0 >= 20) x0 else 0, ys[bestLo], if (x1 - x0 >= 20) x1 else w, min(h, ys[bestHi] + hb))
    }

    /** Quick count of one band: [width, quality, first separator, last separator] or null. */
    private fun bandQuality(E: FloatArray, G: FloatArray, w: Int, h: Int, y0: Int, y1: Int): FloatArray? {
        val (sl, p, _) = shear(E, w, h, 0, w, y0, y1, coarse = true)
        val d = detrend(p, max(9, w / 3))
        val cands = periods(d)?.take(3) ?: return null
        val yc = (y0 + y1) / 2f
        var best: FloatArray? = null
        for ((Pc, rc) in cands) {
            val z = prominence(smooth(p, max(1, (Pc / 10f).roundToInt())), Pc) ?: continue
            val sp = place(z, Pc) ?: continue
            val c = packets(sp, Pc, null)
            if (c < 3) continue
            // share of rows where each separator is a sharper edge than half a packet away (median over separators)
            val hp = Pc / 2
            val fr = FloatArray(sp.size) { i ->
                var hit = 0; var tot = 0; var yy = y0
                while (yy < y1) {
                    val x = sp[i] + (yy - yc) * sl
                    val e = gAt(G, w, x, yy); val n1 = gAt(G, w, x - hp, yy); val n2 = gAt(G, w, x + hp, yy)
                    if (e >= 2f + 1.3f * max(n1, n2)) hit++
                    tot++; yy += 2
                }
                if (tot == 0) 0f else hit.toFloat() / tot
            }
            fr.sort()
            val coh = fr[fr.size / 2]
            val q = rc * coh * ln(1f + c)
            if (best == null || q > best[1]) best = floatArrayOf(Pc, q, sp.first(), sp.last())
        }
        return best
    }

    /** G: edge map used for tilt and (when Gm is null) the profile; Gm: raw gradient, profiled by its median along each line. */
    private fun analyze(G: FloatArray, w: Int, h: Int, x0: Int, x1: Int, y0: Int, y1: Int, Gm: FloatArray? = null, hint: Int = 0,
                        gray: FloatArray? = null): Band? {
        val W = x1 - x0
        if (W < 20 || y1 - y0 < 3) return null
        val yc = (y0 + y1) / 2f
        // tilt per segment along the row, joined smoothly (perspective and leaning packets make it vary)
        val nseg = max(1, min(10, W / 110))
        val sw = W / nseg
        val segS = FloatArray(nseg); val segV = FloatArray(nseg); val segC = FloatArray(nseg)
        for (k in 0 until nseg) {
            val a = x0 + k * sw
            val b = if (k == nseg - 1) x1 else a + sw
            val (sl, v) = bestShear(G, w, h, a, b, y0, y1, coarse = false)
            segS[k] = sl; segV[k] = v; segC[k] = (a + b) / 2f - x0
        }
        // a segment without clear edges takes its tilt from its neighbours
        val vMed = segV.sorted()[nseg / 2]
        val ok = BooleanArray(nseg) { segV[it] >= 0.2f * vMed }
        if (ok.any { it }) for (k in 0 until nseg) if (!ok[k]) {
            var l = k - 1; while (l >= 0 && !ok[l]) l--
            var r = k + 1; while (r < nseg && !ok[r]) r++
            segS[k] = when { l < 0 -> segS[r]; r >= nseg -> segS[l]; else -> segS[l] + (segS[r] - segS[l]) * (k - l) / (r - l).toFloat() }
        }
        // light smoothing against one odd segment
        val ss = FloatArray(nseg) { k ->
            if (nseg < 3) segS[k] else floatArrayOf(segS[max(0, k - 1)], segS[k], segS[min(nseg - 1, k + 1)]).sorted()[1]
        }
        val lim = 0.75f
        val scol = FloatArray(W) { i ->
            val x = i.toFloat()
            val v = when {
                nseg == 1 || x <= segC[0] -> ss[0]
                x >= segC[nseg - 1] -> ss[nseg - 1]
                else -> { var k = 0; while (segC[k + 1] < x) k++; val f = (x - segC[k]) / (segC[k + 1] - segC[k]); ss[k] + (ss[k + 1] - ss[k]) * f }
            }
            v.coerceIn(-lim, lim)
        }
        // median along each candidate line: only edges that run through most of the band count
        val p = if (Gm != null) profile(Gm, w, x0, x1, y0, y1, yc, scol, robust = true) else profile(G, w, x0, x1, y0, y1, yc, scol)
        val d = detrend(p, max(9, W / 3))
        // a carton row holds at most ~120 packets: narrower repeats are texture or noise
        val minP = max(6f, W / 125f)
        val cands = (periods(d) ?: emptyList()).filter { it.first >= minP }.toMutableList()
        // the expected number of packets gives one more candidate width
        if (hint > 1) cands += (W * 0.95f / hint) to 0.3f
        if (cands.isEmpty()) return null
        var P = 0f; var r = 0f; var seps: FloatArray? = null; var bestScore = -1e9f
        val sm0 = HashMap<Int, FloatArray>()
        // one common yardstick for judging every candidate width: the most repeating width (not the narrowest,
        // which on a blurred photo measures only small bumps)
        val pRef = cands.maxByOrNull { it.second }!!.first.let { pr -> min(pr, cands.filter { it.second >= 0.6f * cands.maxOf { c -> c.second } }.minOf { it.first }) }
        val zc = prominence(smooth(p, max(1, (pRef / 10f).roundToInt())), pRef)
        for ((Pc, rc) in cands) {
            val hw = max(1, (Pc / 10f).roundToInt())
            val z = prominence(sm0.getOrPut(hw) { smooth(p, hw) }, Pc) ?: continue
            val sp = place(z, Pc) ?: continue
            // how well a regular chain at this width explains the profile: only clearly strong edges pay off
            var sc = 0f
            val zz = zc ?: z
            for (x in sp) sc += zz[x.roundToInt().coerceIn(0, zz.size - 1)] - 0.8f
            // with an expected number, being close to it matters most
            if (hint > 0) sc -= 4f * abs(packets(sp, Pc, null) - hint)
            if (sc > bestScore) { bestScore = sc; P = Pc; r = rc; seps = sp }
        }
        if (seps == null) return null
        // learn what a separator looks like in THIS photo (edge and brightness around it, blurred or not),
        // then keep the separators that look like it: walls, margins and sticker edges do not
        if (gray != null && seps!!.size >= 6) {
            val pg = profile(gray, w, x0, x1, y0, y1, yc, scol)
            val ncc = selfMatch(p, pg, seps!!, P)
            if (ncc != null) {
                val hw = max(1, (P / 10f).roundToInt())
                val z = prominence(sm0.getOrPut(hw) { smooth(p, hw) }, P)
                if (z != null) {
                    val z2 = FloatArray(z.size) { z[it] * (0.25f + 0.75f * max(0f, ncc[it])) }
                    val at = { a: FloatArray -> seps!!.map { a[it.roundToInt().coerceIn(0, a.size - 1)] }.sorted()[seps!!.size / 2] }
                    val k = at(z) / max(1e-6f, at(z2))
                    for (i in z2.indices) z2[i] *= k
                    place(z2, P)?.takeIf { it.size >= 2 }?.let { seps = it }
                }
            }
        }
        val all = seps!!
        for (i in all.indices) all[i] += x0.toFloat()
        return Band(all, scol, x0, yc, y0, y1, P, r)
    }

    private fun profile(G: FloatArray, w: Int, x0: Int, x1: Int, y0: Int, y1: Int, yc: Float, scol: FloatArray, robust: Boolean = false): FloatArray {
        val W = x1 - x0
        if (robust) {
            val buf = FloatArray(y1 - y0)
            return FloatArray(W) { i ->
                val s = scol[i]
                var c = 0
                for (y in y0 until y1) {
                    val xx = x0 + i + ((y - yc) * s).roundToInt()
                    if (xx in 1 until w - 1) { val r = y * w + xx; buf[c++] = max(G[r], max(G[r - 1], G[r + 1])) }
                }
                if (c == 0) 0f else { java.util.Arrays.sort(buf, 0, c); buf[c / 2] }
            }
        }
        return FloatArray(W) { i ->
            val s = scol[i]
            var t = 0f; var c = 0
            for (y in y0 until y1) {
                val xx = x0 + i + ((y - yc) * s).roundToInt()
                if (xx in 0 until w) { t += G[y * w + xx]; c++ }
            }
            if (c > 0) t / c else 0f
        }
    }

    /** Column profile of edge strength, sheared by every candidate tilt; keeps the sharpest. */
    private fun bestShear(G: FloatArray, w: Int, h: Int, x0: Int, x1: Int, y0: Int, y1: Int, coarse: Boolean): Pair<Float, Float> =
        shear(G, w, h, x0, x1, y0, y1, coarse).let { it.first to it.third }

    private fun shear(G: FloatArray, w: Int, h: Int, x0: Int, x1: Int, y0: Int, y1: Int, coarse: Boolean): Triple<Float, FloatArray, Float> {
        val W = x1 - x0
        val yc = (y0 + y1) / 2f
        var bestV = -1.0
        var bestS = 0f
        var bestP = FloatArray(W)
        val sum = FloatArray(W)
        val cnt = IntArray(W)
        // packets may lean a lot (up to ~36 degrees): coarse steps first, then refine around the best
        val angles = ArrayList<Double>()
        if (coarse) { var a = -12.0; while (a <= 12.0) { angles += a; a += 6.0 } }
        else { var a = -36.0; while (a <= 36.0) { angles += a; a += 3.0 } }
        var bestDeg = 0.0
        var idx = 0
        while (idx < angles.size) {
            val deg = angles[idx++]
            val s = tan(Math.toRadians(deg)).toFloat()
            java.util.Arrays.fill(sum, 0f); java.util.Arrays.fill(cnt, 0)
            for (yy in y0 until y1) {
                val off = ((yy - yc) * s).roundToInt()
                val row = yy * w
                val lo = max(0, -off - x0)
                val hi = min(W, w - off - x0)
                var i = lo
                while (i < hi) { sum[i] += G[row + x0 + i + off]; cnt[i]++; i++ }
            }
            val p = FloatArray(W) { if (cnt[it] > 0) sum[it] / cnt[it] else 0f }
            val d = detrend(p, max(9, W / 3))
            var v = 0.0
            for (q in d) v += q * q
            if (v > bestV) { bestV = v; bestS = s; bestP = p; bestDeg = deg }
            if (!coarse && idx == 25) { angles += bestDeg - 1.5; angles += bestDeg - 0.75; angles += bestDeg + 0.75; angles += bestDeg + 1.5 }
        }
        return Triple(bestS, bestP, (bestV / W).toFloat())
    }

    /** Dominant repeat length (packet width) and its strength 0..1. */
    private fun period(d: FloatArray): Pair<Float, Float>? = periods(d)?.first()

    /** Candidate packet widths, most likely first: (width, autocorrelation 0..1). */
    private fun periods(d: FloatArray): List<Pair<Float, Float>>? {
        val n = d.size
        val minL = 4
        val maxL = min(n / 2, 500)
        if (maxL <= minL + 2) return null
        var e0 = 0.0
        for (v in d) e0 += v * v
        if (e0 <= 1e-9) return null
        val m = e0 / n
        val ac = FloatArray(maxL + 2)
        for (L in (minL - 1)..(maxL + 1)) {
            var s = 0.0
            var i = 0
            val lim = n - L
            while (i < lim) { s += d[i] * d[i + L]; i++ }
            ac[L] = (s / lim / m).toFloat()
        }
        val peaks = (minL..maxL).filter { ac[it] > ac[it - 1] && ac[it] >= ac[it + 1] && ac[it] > 0.08f }
        if (peaks.isEmpty()) return null
        var best = peaks.maxByOrNull { ac[it] }!!
        var anchor = -1
        // sanity anchor: typical spacing between the strong maxima of the profile itself
        val mx = ArrayList<Int>()
        var top = 0f
        for (v in d) if (v > top) top = v
        for (i in 1 until n - 1) if (d[i] > 0.3f * top && d[i] >= d[i - 1] && d[i] > d[i + 1]) {
            if (mx.isNotEmpty() && i - mx.last() < minL) { if (d[i] > d[mx.last()]) mx[mx.size - 1] = i } else mx += i
        }
        if (mx.size >= 4) {
            val sp = (1 until mx.size).map { mx[it] - mx[it - 1] }.sorted()
            val ps = sp[sp.size / 2].toFloat()
            if (best > 1.6f * ps) {
                val c = peaks.filter { abs(it - ps) <= max(2f, 0.25f * ps) && ac[it] >= 0.3f * ac[best] }.maxByOrNull { ac[it] }
                if (c != null) best = c
            }
            anchor = peaks.filter { abs(it - ps) <= max(2f, 0.25f * ps) }.maxByOrNull { ac[it] } ?: -1
        }
        var changed = true
        while (changed) {
            changed = false
            for (k in 2..4) {
                val t = best / k.toFloat()
                val tol = max(2f, t * 0.12f)
                val c = peaks.filter { abs(it - t) <= tol && ac[it] >= 0.85f * ac[best] }.maxByOrNull { ac[it] }
                if (c != null && c != best) { best = c; changed = true; break }
            }
        }
        fun refine(L: Int): Pair<Float, Float> {
            val y1 = ac[L - 1]; val y2 = ac[L]; val y3 = ac[L + 1]
            val den = y1 - 2 * y2 + y3
            val off = if (abs(den) > 1e-6f) (0.5f * (y1 - y3) / den).coerceIn(-0.5f, 0.5f) else 0f
            return (L + off) to y2.coerceIn(0f, 1f)
        }
        val out = ArrayList<Int>()
        fun add(L: Int) { if (L > 0 && out.none { abs(it - L) <= max(2f, 0.1f * L) }) out += L }
        add(best); add(anchor)
        for (L in peaks.sortedByDescending { ac[it] }.take(4)) if (ac[L] >= 0.5f * ac[best]) add(L)
        return out.map { refine(it) }
    }

    /** Longest stretch where the profile keeps repeating at the packet width. */
    private fun activeRange(d: FloatArray, P: Float): Pair<Int, Int> {
        val n = d.size
        val L = max(2, P.roundToInt())
        val q = DoubleArray(n + 1)   // prefix of d[i]*d[i+L]
        val e = DoubleArray(n + 1)   // prefix of d[i]^2
        for (i in 0 until n) {
            q[i + 1] = q[i] + if (i + L < n) d[i] * d[i + L].toDouble() else 0.0
            e[i + 1] = e[i] + d[i] * d[i].toDouble()
        }
        val tot = e[n] / n
        val act = BooleanArray(n)
        for (x in 0 until n) {
            val a = max(0, x - L); val b = min(n, x + L + 1)
            val a2 = max(0, x - 2 * L); val b2 = max(0, b - L)
            val num = (q[b] - q[a]) + (q[b2] - q[a2])
            val en = (e[b] - e[a])
            val den = 2 * en
            act[x] = den > 1e-9 && num / den > 0.18 && en / (b - a) > 0.12 * tot
        }
        // close small gaps
        var i = 0
        while (i < n) {
            if (!act[i]) {
                var j = i
                while (j < n && !act[j]) j++
                if (i > 0 && j < n && j - i <= L) for (k in i until j) act[k] = true
                i = j
            } else i++
        }
        var bs = 0; var bl = 0; var s = -1
        for (x in 0..n) {
            if (x < n && act[x]) { if (s < 0) s = x }
            else if (s >= 0) { if (x - s > bl) { bl = x - s; bs = s }; s = -1 }
        }
        return if (bl < 1.5f * P) 0 to n - 1 else bs to (bs + bl - 1)
    }

    /**
     * Dynamic programming over the whole profile: a chain of separators about one packet width apart.
     * Each separator must beat a threshold, so the chain starts and stops by itself at the row ends.
     * A gap of about k packet widths (an edge that did not show) counts as k packets.
     */
    private fun place(z: FloatArray, P: Float, pl: FloatArray? = null): FloatArray? {
        val n = z.size
        val gmin = max(2, floor(0.65 * (pl?.min() ?: P)).toInt())
        val gmax = max(gmin + 1, ceil(3.4 * (pl?.max() ?: P)).toInt())
        val tau = 0.35f
        val lam = 3f
        val miss = 1.6f
        val f = FloatArray(n)
        val prev = IntArray(n) { -1 }
        for (x in 0 until n) {
            var best = 0f
            var bp = -1
            for (g in gmin..gmax) {
                val y = x - g
                if (y < 0) break
                val q = if (pl == null) g / P else g / (0.5f * (pl[x] + pl[y]))
                if (pl != null && (q < 0.65f || q > 3.4f)) continue
                val k = max(1, q.roundToInt())
                val dd = q - k
                val c = f[y] - lam * dd * dd - miss * (k - 1)
                if (c > best) { best = c; bp = y }
            }
            // a separator with no edge under it is expensive: the chain must not walk across empty space
            f[x] = best + if (z[x] < 0.25f) -1.5f else z[x] - tau
            prev[x] = bp
        }
        var end = 0
        for (x in 1 until n) if (f[x] > f[end]) end = x
        val out = ArrayList<Float>()
        var x = end
        while (x >= 0) {
            val xm = if (x in 1 until n - 1) {
                val den = z[x - 1] - 2 * z[x] + z[x + 1]
                x + if (abs(den) > 1e-6f) (0.5f * (z[x - 1] - z[x + 1]) / den).coerceIn(-0.5f, 0.5f) else 0f
            } else x.toFloat()
            out += xm
            x = prev[x]
        }
        if (out.size < 2) return null
        out.reverse()
        return out.toFloatArray()
    }

    /** Height of each point above the floor around it, in units of a typical packet edge. */
    private fun prominence(sm: FloatArray, P: Float, pl: FloatArray? = null): FloatArray? {
        val n = sm.size
        val r = max(1, (P * 0.5f).roundToInt())
        // running minimum over half a packet width around each point
        val lo = FloatArray(n)
        for (x in 0 until n) {
            var m = Float.MAX_VALUE
            val rr = if (pl == null) r else max(1, (pl[x] * 0.5f).roundToInt())
            val a = max(0, x - rr); val b = min(n - 1, x + rr)
            var i = a
            while (i <= b) { if (sm[i] < m) m = sm[i]; i++ }
            lo[x] = m
        }
        val base = smooth(lo, r)
        val pr = FloatArray(n) { max(0f, sm[it] - base[it]) }
        val peaks = ArrayList<Float>()
        for (x in 1 until n - 1) if (pr[x] > 0f && pr[x] >= pr[x - 1] && pr[x] >= pr[x + 1]) peaks += pr[x]
        if (peaks.size < 3) return null
        peaks.sort()
        val top = peaks.subList((peaks.size * 0.6f).toInt(), peaks.size)
        val sc = top.average().toFloat()
        if (sc <= 1e-6f) return null
        return FloatArray(n) { pr[it] / sc }
    }

    // ---- helpers ----

    /** Soft edge map 0..1: a line profile then measures how much of a line is real edge, so short marks (labels, clutter) weigh little. */
    private fun edgeMap(G: FloatArray): FloatArray {
        val hist = IntArray(256)
        for (v in G) hist[min(255, v.toInt())]++
        fun pct(f: Float): Float { var c = 0; val t = (G.size * f).toInt(); for (i in 0 until 256) { c += hist[i]; if (c >= t) return i.toFloat() }; return 255f }
        val t0 = max(3f, pct(0.70f)); val t1 = max(t0 + 4f, pct(0.92f))
        val k = 1f / (t1 - t0)
        return FloatArray(G.size) { ((G[it] - t0) * k).coerceIn(0f, 1f) }
    }

    private fun gauss(g: FloatArray, w: Int, h: Int, sigma: Float): FloatArray {
        if (sigma < 0.3f) return g
        val r = max(1, ceil(2.5f * sigma).toInt())
        val k = FloatArray(2 * r + 1) { exp(-((it - r) * (it - r)) / (2f * sigma * sigma)) }
        val ks = k.sum(); for (j in k.indices) k[j] /= ks
        val tmp = FloatArray(w * h); val out = FloatArray(w * h)
        for (y in 0 until h) { val row = y * w
            for (x in 0 until w) { var acc = 0f; for (j in -r..r) { val xx = (x + j).coerceIn(0, w - 1); acc += g[row + xx] * k[j + r] }; tmp[row + x] = acc } }
        for (y in 0 until h) for (x in 0 until w) {
            var acc = 0f; for (j in -r..r) { val yy = (y + j).coerceIn(0, h - 1); acc += tmp[yy * w + x] * k[j + r] }; out[y * w + x] = acc }
        return out
    }


    private fun gradX(g: FloatArray, w: Int, h: Int): FloatArray {
        val o = FloatArray(w * h)
        for (y in 0 until h) {
            val r = y * w
            for (x in 1 until w - 1) o[r + x] = abs(g[r + x + 1] - g[r + x - 1])
        }
        return o
    }

    private fun transpose(g: FloatArray, w: Int, h: Int): FloatArray {
        val o = FloatArray(w * h)
        for (y in 0 until h) for (x in 0 until w) o[x * h + y] = g[y * w + x]
        return o
    }

    private fun detrend(p: FloatArray, win: Int): FloatArray {
        val n = p.size
        val pre = DoubleArray(n + 1)
        for (i in 0 until n) pre[i + 1] = pre[i] + p[i]
        val hw = win / 2
        return FloatArray(n) {
            val a = max(0, it - hw); val b = min(n, it + hw + 1)
            (p[it] - (pre[b] - pre[a]) / (b - a)).toFloat()
        }
    }

    private fun smooth(p: FloatArray, hw: Int): FloatArray {
        val n = p.size
        val pre = DoubleArray(n + 1)
        for (i in 0 until n) pre[i + 1] = pre[i] + p[i]
        return FloatArray(n) {
            val a = max(0, it - hw); val b = min(n, it + hw + 1)
            ((pre[b] - pre[a]) / (b - a)).toFloat()
        }
    }
}
