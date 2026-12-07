package com.vadila.lenscount

import android.graphics.Bitmap
import android.graphics.RectF
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** One reading of the carton: a dot per packet, in pixels of the photo shown on screen. */
class Reading(val name: String, val weight: Float, val count: Int, val points: List<FloatArray>, val box: RectF? = null)

class AiResult(
    val count: Int,
    val points: List<FloatArray>,
    val box: RectF?,
    /** who gave the winning number */
    val source: String,
    val readings: List<Reading>,
    /** true when the strong readers all gave the same number */
    val agree: Boolean
)

class AiException(msg: String) : Exception(msg)

/**
 * Online counting, as strong as the keys allow:
 * 1. one quick look at the whole photo finds the packets (box, direction, rough number);
 * 2. the packets are cropped, sharpened and, when there are many, cut into overlapping slices so every packet is big;
 * 3. several readers count them independently (Gemini Pro, Gemini Flash, Claude), each placing a dot on every packet;
 * 4. the number most readers (and the on-phone counter) agree on wins; when the strong readers disagree, one more reading decides.
 */
object AiCounter {

    interface Store { fun get(k: String): String; fun put(k: String, v: String) }

    private const val TASK = "You are doing a precise stock count in an optician's shop. The photo shows a carton of lens envelopes " +
        "(thin flat sachets, one lens in each). Count EVERY envelope in the carton, whatever its position: some stand upright packed side by side " +
        "(you only see their thin top edge or a curved bright rim), others lean or lie on their side (you see part of their face, often with a " +
        "white label and green text), and there may be a separate group lying in another direction. The photo may be taken at an angle or be " +
        "slightly blurred. Go one by one along each row or stack, including envelopes only partly visible at the ends. Do not count carton walls " +
        "or flaps, labels, printed text, shadows or reflections. An envelope often shows two close parallel lines (its front and back edge): that " +
        "is ONE envelope. Be exhaustive and careful: a gap twice as wide as its neighbours usually hides an envelope you must still count."

    private const val FIND = "$TASK\nReturn JSON only: {\"box_2d\": [ymin, xmin, ymax, xmax], \"count\": N, \"points\": [[y, x], ...]}. " +
        "box_2d tightly encloses all the envelopes. points has exactly one point per envelope, on the middle of its visible part, " +
        "listed in order along the row. Coordinates are normalized to 0-1000."

    private fun slicePrompt(part: Int, parts: Int) = TASK +
        (if (parts > 1) "\nThis image is slice $part of $parts of the row (the slices overlap a little): count every envelope visible in THIS image, " +
            "including envelopes cut by the image border." else "\nThis image is a close-up cropped to the envelopes.") +
        "\nReturn JSON only: {\"count\": N, \"points\": [[y, x], ...]}. points has exactly one point per envelope, on the middle of its " +
        "visible part, in order along the row, coordinates normalized 0-1000 of this image. count must equal the number of points."

    private val pool = Executors.newFixedThreadPool(4)

    /**
     * bm: photo on screen. local: the on-phone count and how much to trust it (0 = none).
     * Saves the free quota: one look at the whole photo; a close-up only when it disagrees with the on-phone
     * count; a third look only when those still disagree. progress: short status lines for the screen.
     */
    fun run(bm: Bitmap, geminiKey: String, claudeKey: String, store: Store, local: Int, localWeight: Float, progress: (String) -> Unit): AiResult {
        val gk = geminiKey.trim(); val ck = claudeKey.trim()
        val img = Enhance.sharpen(bm)
        val readings = ArrayList<Reading>()
        if (local > 0 && localWeight > 0f) readings += Reading("المحلي", localWeight, local, emptyList())
        if (gk.isEmpty() && ck.isEmpty()) { readings += free(img); return decide(readings, null) }
        val (pro, flash, lite) = if (gk.isNotEmpty()) geminiModels(gk, store) else Triple("", "", "")
        val quick = listOf(flash, lite, pro).filter { it.isNotEmpty() }
        val strong = listOf(pro, flash, lite).filter { it.isNotEmpty() }
        val W = img.width.toFloat(); val H = img.height.toFloat()

        // 1. one look at the whole photo
        progress("قراءة الصورة…")
        val first = if (gk.isNotEmpty()) gemini(img, FIND, gk, quick, store, 0f, 0f, W, H, "Gemini", 2f)
            else claude(img, FIND, ck, store, 0f, 0f, W, H, "Claude", 2.5f)
        readings += first
        val box = first.box
        if (box == null || first.count <= 0 || (local > 0 && first.count == local)) return decide(readings, box)

        // 2. it disagrees with the on-phone count: a close-up of just the packets
        val m = 0.04f
        val crop = RectF(max(0f, box.left - box.width() * m), max(0f, box.top - box.height() * m),
            min(W, box.right + box.width() * m), min(H, box.bottom + box.height() * m))
        val alongY = axisIsY(first, crop)
        val n0 = max(first.count, local)
        val slices = when { n0 > 80 -> 3; n0 > 45 -> 2; else -> 1 }
        progress("نظرة ثانية عن قرب…")
        var lastError: AiException? = null
        fun closeUp(name: String, weight: Float, parts: Int, models: List<String>, useClaude: Boolean): Reading? = try {
            tiled(name, weight, img, crop, alongY, parts, n0) { im, pr, ox, oy, w, h, nm, wt ->
                if (useClaude) claude(im, pr, ck, store, ox, oy, w, h, nm, wt) else gemini(im, pr, gk, models, store, ox, oy, w, h, nm, wt)
            }
        } catch (e: AiException) { lastError = e; null }
        if (gk.isNotEmpty()) closeUp("Gemini عن قرب", 3f, slices, strong, false)?.let { readings += it }
        if (ck.isNotEmpty()) closeUp("Claude عن قرب", 3f, slices, emptyList(), true)?.let { readings += it }

        // 3. still no majority: one more close-up, cut differently
        val counts = readings.filter { it.count > 0 }.groupBy { it.count }
        val agreed = counts.values.any { it.size >= 2 }
        if (!agreed && gk.isNotEmpty()) {
            progress("القراءات مختلفة، قراءة حاسمة…")
            closeUp("Gemini (حاسمة)", 3f, slices + 1, quick, false)?.let { readings += it }
        }
        if (readings.none { it.weight >= 2f && it.count > 0 } && lastError != null) throw lastError!!
        return decide(readings, box)
    }

    /** The number with the most weight behind it wins; its best reader supplies the dots. */
    private fun decide(readings: List<Reading>, box: RectF?): AiResult {
        val votes = readings.filter { it.count > 0 }
        if (votes.isEmpty()) throw AiException("لم يجد الذكاء الاصطناعي أغلفة في الصورة")
        val byCount = votes.groupBy { it.count }
        val win = byCount.maxWithOrNull(compareBy<Map.Entry<Int, List<Reading>>> { e -> e.value.sumOf { it.weight.toDouble() } }
            .thenBy { e -> e.value.maxOf { it.weight } })!!
        val best = win.value.filter { it.points.isNotEmpty() }.maxByOrNull { it.weight } ?: win.value.maxByOrNull { it.weight }!!
        val agree = win.value.size >= 2 && win.value.any { it.weight >= 2f }
        return AiResult(win.key, best.points, box, best.name, readings, agree)
    }

    private fun axisIsY(first: Reading, crop: RectF): Boolean {
        val p = first.points
        if (p.size >= 3) {
            val xs = p.map { it[0] }; val ys = p.map { it[1] }
            return (ys.max() - ys.min()) > (xs.max() - xs.min())
        }
        return crop.height() > crop.width()
    }

    private fun interface Reader {
        fun read(img: Bitmap, prompt: String, ox: Float, oy: Float, w: Float, h: Float, name: String, weight: Float): Reading
    }

    /** Counts the crop in `parts` overlapping slices along the row and joins them without double counting. */
    private fun tiled(name: String, weight: Float, img: Bitmap, crop: RectF, alongY: Boolean, parts: Int, approx: Int, reader: Reader): Reading {
        val len = if (alongY) crop.height() else crop.width()
        val core = len / parts
        val pitch = len / max(1, approx)
        val ov = max(0.12f * core, 2.5f * pitch)
        val pts = ArrayList<FloatArray>()
        for (i in 0 until parts) {
            val a = if (alongY) crop.top else crop.left
            val s = max(a, a + i * core - ov); val e = min(a + len, a + (i + 1) * core + ov)
            val tile = if (alongY) RectF(crop.left, s, crop.right, e) else RectF(s, crop.top, e, crop.bottom)
            val bmp = Bitmap.createBitmap(img, tile.left.toInt(), tile.top.toInt(),
                max(1, (tile.right - tile.left).toInt()), max(1, (tile.bottom - tile.top).toInt()))
            val rd = reader.read(bmp, slicePrompt(i + 1, parts), tile.left, tile.top, tile.width(), tile.height(), name, weight)
            // keep only the dots in this slice's own share of the row
            val c0 = a + i * core; val c1 = if (i == parts - 1) Float.MAX_VALUE else a + (i + 1) * core
            for (p in rd.points) {
                val v = if (alongY) p[1] else p[0]
                if ((i == 0 || v >= c0) && v < c1) pts += p
            }
            if (rd.points.isEmpty() && parts == 1) return rd
        }
        return Reading(name, weight, pts.size, pts)
    }

    // ---------------- Gemini ----------------

    /** Best Pro and Flash models this key can use (looked up once a day). */
    private fun geminiModels(key: String, store: Store): Triple<String, String, String> {
        val day = (System.currentTimeMillis() / 86_400_000L).toString()
        if (store.get("gmDay") == day && store.get("gmFlash").isNotEmpty()) return Triple(store.get("gmPro"), store.get("gmFlash"), store.get("gmLite"))
        var pro = "gemini-2.5-pro"; var flash = "gemini-2.5-flash"; var lite = "gemini-2.5-flash-lite"
        try {
            val (code, text) = http("https://generativelanguage.googleapis.com/v1beta/models?pageSize=300", mapOf("x-goog-api-key" to key), null)
            if (code == 200) {
                val re = Regex("^gemini-(\\d+(?:\\.\\d+)?)-(pro|flash|flash-lite)(-preview(?:-[0-9-]+)?)?$")
                var bp = -1.0; var bf = -1.0; var bl = -1.0
                val arr = JSONObject(text).optJSONArray("models") ?: JSONArray()
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val nm = o.optString("name").removePrefix("models/")
                    val ms = o.optJSONArray("supportedGenerationMethods")?.toString() ?: ""
                    if (!ms.contains("generateContent")) continue
                    val mt = re.find(nm) ?: continue
                    // a stable model beats a preview of the same version
                    val v = mt.groupValues[1].toDouble() - if (mt.groupValues[3].isNotEmpty()) 0.001 else 0.0
                    if (mt.groupValues[2] == "pro" && v > bp) { bp = v; pro = nm }
                    if (mt.groupValues[2] == "flash" && v > bf) { bf = v; flash = nm }
                    if (mt.groupValues[2] == "flash-lite" && v > bl) { bl = v; lite = nm }
                }
            } else if (code == 400 || code == 401 || code == 403) throw AiException("مفتاح Gemini غير صالح، تحقّق منه في الإعدادات")
        } catch (e: AiException) { throw e } catch (e: Exception) { }
        store.put("gmDay", day); store.put("gmPro", pro); store.put("gmFlash", flash); store.put("gmLite", lite)
        return Triple(pro, flash, lite)
    }

    /**
     * One Gemini reading with the first model of [models] that still has free quota. A model that answers
     * "quota exceeded" rests (a minute, or until tomorrow for the daily quota) and the next one is tried.
     */
    private fun gemini(img: Bitmap, prompt: String, key: String, models: List<String>, store: Store,
                       ox: Float, oy: Float, w: Float, h: Float, name: String, weight: Float): Reading {
        val data = b64(scaled(img, 1600))
        fun body(hiRes: Boolean): String {
            val cfg = JSONObject().put("responseMimeType", "application/json")
            if (hiRes) cfg.put("mediaResolution", "MEDIA_RESOLUTION_HIGH")
            return JSONObject()
                .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", JSONArray()
                    .put(JSONObject().put("inline_data", JSONObject().put("mime_type", "image/jpeg").put("data", data)))
                    .put(JSONObject().put("text", prompt)))))
                .put("generationConfig", cfg).toString()
        }
        val now = System.currentTimeMillis()
        var soonest = Long.MAX_VALUE
        var lastErr = "تعذّر الوصول إلى Gemini"
        for (model in models.distinct()) {
            val until = store.get("rest_$model").toLongOrNull() ?: 0L
            if (until > now) { soonest = min(soonest, until); continue }
            val url = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent"
            var (code, text) = http(url, mapOf("x-goog-api-key" to key), body(true))
            if (code == 400 && !text.contains("API_KEY", true)) { val r = http(url, mapOf("x-goog-api-key" to key), body(false)); code = r.first; text = r.second }
            when {
                code == 200 -> {
                    val parts = JSONObject(text).optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts")
                    if (parts == null) { lastErr = "لم يُرجع Gemini جوابًا"; continue }
                    val sb = StringBuilder()
                    for (i in 0 until parts.length()) { val p = parts.optJSONObject(i) ?: continue; if (!p.optBoolean("thought")) sb.append(p.optString("text")) }
                    return parse(sb.toString(), ox, oy, w, h, name, weight)
                }
                code < 0 -> throw AiException("لا يوجد اتصال بالإنترنت")
                code == 401 || code == 403 || text.contains("API_KEY_INVALID", true) -> throw AiException("مفتاح Gemini غير صالح، تحقّق منه في الإعدادات")
                code == 429 -> {
                    val daily = text.contains("PerDay", true) || text.contains("per day", true)
                    val secs = Regex("\"retryDelay\"\\s*:\\s*\"(\\d+)").find(text)?.groupValues?.get(1)?.toLongOrNull() ?: 60L
                    val rest = if (daily) now + 6 * 3_600_000L else now + max(20L, secs + 2) * 1000L
                    store.put("rest_$model", rest.toString())
                    soonest = min(soonest, rest)
                    lastErr = if (daily) "نفدت الحصة اليومية المجانية لـ Gemini" else "تجاوزت الحدّ المجاني لـ Gemini مؤقتًا"
                }
                code == 404 || code == 400 -> { lastErr = "النموذج $model غير متاح"; continue }
                else -> { lastErr = "خطأ من Gemini ($code)"; continue }
            }
        }
        if (soonest != Long.MAX_VALUE) {
            val mins = max(1L, (soonest - System.currentTimeMillis() + 59_999) / 60_000)
            val wait = if (mins >= 60) "بعد نحو ${mins / 60} ساعة" else "بعد $mins دقيقة"
            throw AiException("$lastErr، أعد المحاولة $wait")
        }
        throw AiException(lastErr)
    }

    // ---------------- Claude ----------------

    private fun claude(img: Bitmap, prompt: String, key: String, store: Store, ox: Float, oy: Float, w: Float, h: Float, name: String, weight: Float): Reading {
        val small = scaled(img, 1568)
        val body = { model: String ->
            JSONObject().put("model", model).put("max_tokens", 8000)
                .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", JSONArray()
                    .put(JSONObject().put("type", "image").put("source", JSONObject().put("type", "base64").put("media_type", "image/jpeg").put("data", b64(small))))
                    .put(JSONObject().put("type", "text").put("text", prompt +
                        "\nThe image is ${small.width}x${small.height} pixels. First go along the row and number the envelopes one by one, " +
                        "then end your answer with the JSON on its own line.")))))
                .toString()
        }
        val models = listOf(store.get("claudeModel"), "claude-opus-5-5", "claude-sonnet-5-5", "claude-opus-4-1").filter { it.isNotBlank() }.distinct()
        for (m in models) {
            val (code, text) = http("https://api.anthropic.com/v1/messages",
                mapOf("x-api-key" to key, "anthropic-version" to "2023-06-01"), body(m))
            when {
                code == 200 -> {
                    store.put("claudeModel", m)
                    val arr = JSONObject(text).optJSONArray("content") ?: JSONArray()
                    val sb = StringBuilder()
                    for (i in 0 until arr.length()) { val o = arr.optJSONObject(i) ?: continue; if (o.optString("type") == "text") sb.append(o.optString("text")) }
                    return parse(sb.toString(), ox, oy, w, h, name, weight)
                }
                code == 404 -> continue
                code < 0 -> throw AiException("لا يوجد اتصال بالإنترنت")
                code == 401 || code == 403 -> throw AiException("مفتاح Claude غير صالح، تحقّق منه في الإعدادات")
                code == 429 || code == 529 -> throw AiException("خدمة Claude مشغولة الآن، أعد المحاولة بعد قليل")
                code == 400 && text.contains("credit", true) -> throw AiException("رصيد حساب Claude API غير كافٍ")
                else -> continue
            }
        }
        throw AiException("تعذّر الوصول إلى Claude")
    }

    // ---------------- free, no key (weak) ----------------

    private fun free(img: Bitmap): Reading {
        val body = JSONObject().put("model", "openai")
            .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", JSONArray()
                .put(JSONObject().put("type", "text").put("text", FIND))
                .put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", "data:image/jpeg;base64," + b64(scaled(img, 1280))))))))
            .toString()
        val (code, text) = http("https://text.pollinations.ai/openai", emptyMap(), body)
        if (code < 0) throw AiException("لا يوجد اتصال بالإنترنت")
        if (code != 200) throw AiException("الخدمة المجانية مشغولة ($code)")
        val content = try { JSONObject(text).getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content") } catch (e: Exception) { text }
        return parse(content, 0f, 0f, img.width.toFloat(), img.height.toFloat(), "النموذج المجاني", 0.4f)
    }

    // ---------------- helpers ----------------

    private fun parse(raw: String, ox: Float, oy: Float, w: Float, h: Float, name: String, weight: Float): Reading {
        // the answer's JSON is the last {...} (points are arrays, so the object has no inner braces)
        val b = raw.lastIndexOf('}')
        val a = if (b > 0) raw.lastIndexOf('{', b) else -1
        if (a < 0) throw AiException("جواب غير مفهوم من $name")
        val j = try { JSONObject(raw.substring(a, b + 1)) } catch (e: Exception) { throw AiException("جواب غير مفهوم من $name") }
        val pts = ArrayList<FloatArray>()
        j.optJSONArray("points")?.let { arr ->
            for (i in 0 until arr.length()) {
                val p = arr.optJSONArray(i) ?: continue
                if (p.length() < 2) continue
                val y = p.optDouble(0, -1.0); val x = p.optDouble(1, -1.0)
                if (x < 0 || y < 0 || x > 1000 || y > 1000) continue
                pts += floatArrayOf(ox + (x / 1000.0 * w).toFloat(), oy + (y / 1000.0 * h).toFloat())
            }
        }
        val box = j.optJSONArray("box_2d")?.takeIf { it.length() == 4 }?.let {
            RectF(ox + (it.optDouble(1) / 1000.0 * w).toFloat(), oy + (it.optDouble(0) / 1000.0 * h).toFloat(),
                ox + (it.optDouble(3) / 1000.0 * w).toFloat(), oy + (it.optDouble(2) / 1000.0 * h).toFloat())
        }?.takeIf { it.width() > 4 && it.height() > 4 }
        val n = if (pts.isNotEmpty()) pts.size else j.optInt("count", 0)
        return Reading(name, weight, n, pts, box)
    }

    private fun scaled(b: Bitmap, maxSide: Int): Bitmap {
        val m = max(b.width, b.height)
        if (m <= maxSide) return b
        val k = maxSide / m.toFloat()
        return Bitmap.createScaledBitmap(b, max(1, (b.width * k).roundToInt()), max(1, (b.height * k).roundToInt()), true)
    }

    private fun b64(b: Bitmap): String {
        val out = ByteArrayOutputStream()
        b.compress(Bitmap.CompressFormat.JPEG, 92, out)
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    /** (HTTP code, or -1 when offline; body). body null = GET. */
    private fun http(url: String, headers: Map<String, String>, body: String?): Pair<Int, String> {
        return try {
            val c = URL(url).openConnection() as HttpURLConnection
            c.connectTimeout = 20_000
            c.readTimeout = 240_000
            for ((k, v) in headers) c.setRequestProperty(k, v)
            if (body != null) {
                c.requestMethod = "POST"; c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                c.outputStream.use { it.write(body.toByteArray()) }
            }
            val code = c.responseCode
            val text = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
            c.disconnect()
            code to text
        } catch (e: java.net.SocketTimeoutException) {
            throw AiException("انتهت مهلة الاتصال، أعد المحاولة")
        } catch (e: java.io.IOException) {
            -1 to ""
        }
    }
}

/** Light clean-up before sending: stretch the contrast and sharpen, which helps on blurred photos. */
object Enhance {
    fun sharpen(src: Bitmap): Bitmap {
        val w = src.width; val h = src.height
        val px = IntArray(w * h)
        src.getPixels(px, 0, w, 0, 0, w, h)
        val hist = IntArray(256)
        for (c in px) hist[((c shr 16 and 255) * 77 + (c shr 8 and 255) * 150 + (c and 255) * 29) shr 8]++
        fun pct(f: Float): Int { var s = 0; val t = (px.size * f).toInt(); for (i in 0 until 256) { s += hist[i]; if (s >= t) return i }; return 255 }
        val lo = pct(0.01f); val hi = max(lo + 30, pct(0.99f))
        val k = 255f / (hi - lo)
        val lut = IntArray(256) { ((it - lo) * k).roundToInt().coerceIn(0, 255) }
        val st = IntArray(w * h) { val c = px[it]; (lut[c shr 16 and 255] shl 16) or (lut[c shr 8 and 255] shl 8) or lut[c and 255] }
        // unsharp mask: x + 0.8 * (x - blur3x3(x))
        val out = IntArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            val i = y * w + x
            if (x == 0 || y == 0 || x == w - 1 || y == h - 1) { out[i] = st[i] or (0xFF shl 24); continue }
            var r = 0; var g = 0; var b = 0
            for (dy in -1..1) for (dx in -1..1) { val c = st[i + dy * w + dx]; r += c shr 16 and 255; g += c shr 8 and 255; b += c and 255 }
            val c = st[i]
            fun sh(v: Int, s: Int) = (v + 0.8f * (v - s / 9f)).roundToInt().coerceIn(0, 255)
            out[i] = (0xFF shl 24) or (sh(c shr 16 and 255, r) shl 16) or (sh(c shr 8 and 255, g) shl 8) or sh(c and 255, b)
        }
        return Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888)
    }
}
