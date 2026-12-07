package com.vadila.lenscount

import android.graphics.Bitmap
import android.graphics.RectF
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** One online reading: a dot per packet, in pixels of the photo shown on screen. */
class AiResult(val count: Int, val points: List<FloatArray>, val box: RectF?, val source: String, val note: String = "")

class AiException(msg: String) : Exception(msg)

/**
 * Online counting with a vision model.
 * With a Gemini key (free from Google AI Studio): two looks, first the whole photo to find the packets,
 * then a close-up of just the packets at full resolution, where every packet gets its own dot.
 * Without a key: one look by the free keyless model (weaker).
 */
object AiCounter {

    private val GEMINI = listOf("gemini-3.8-flash", "gemini-3.6-flash", "gemini-flash-latest", "gemini-2.5-flash")

    private const val TASK = "You are doing a stock count in an optician's shop. The photo shows a carton holding lens envelopes " +
        "(thin flat sachets, one lens in each) packed side by side. They may be photographed at an angle, so each envelope can look like " +
        "a thin slice, a curved edge or a narrow strip. Count every single envelope, one by one, from one end of the row to the other, " +
        "including envelopes that are only partly visible at both ends. Do not count carton walls or flaps, stickers, printed text, " +
        "shadows or reflections, and never count one envelope twice (an envelope often shows two parallel bright lines: its front and back edge)."

    private const val FULL = "$TASK\nReturn JSON only, no other text: {\"box_2d\": [ymin, xmin, ymax, xmax], \"count\": N, " +
        "\"points\": [[y, x], ...]}. box_2d tightly encloses all the envelopes. points has exactly one point per envelope, placed on that " +
        "envelope, listed in order along the row. All coordinates are normalized to 0-1000."

    private const val CLOSE = "$TASK\nThis image is a close-up cropped to the envelopes. Look carefully at every edge before deciding.\n" +
        "Return JSON only, no other text: {\"count\": N, \"points\": [[y, x], ...]}. points has exactly one point per envelope, placed " +
        "on that envelope, listed in order along the row, coordinates normalized 0-1000 of this image. count must equal the number of points."

    fun count(bm: Bitmap, key: String, cachedModel: String, saveModel: (String) -> Unit): AiResult =
        if (key.isNotBlank()) gemini(bm, key.trim(), cachedModel, saveModel) else free(bm)

    // ---------------- Gemini ----------------

    private fun gemini(bm: Bitmap, key: String, cached: String, save: (String) -> Unit): AiResult {
        val first = parse(askGemini(scaled(bm, 1600), FULL, key, cached, save), 0f, 0f, bm.width.toFloat(), bm.height.toFloat(), "Gemini")
        val box = first.box ?: return first
        // second look: only the packets, as large as possible
        val m = 0.05f
        val l = max(0f, box.left - box.width() * m).toInt()
        val t = max(0f, box.top - box.height() * m).toInt()
        val r = min(bm.width.toFloat(), box.right + box.width() * m).toInt()
        val b = min(bm.height.toFloat(), box.bottom + box.height() * m).toInt()
        if (r - l < 40 || b - t < 40) return first
        val crop = Bitmap.createBitmap(bm, l, t, r - l, b - t)
        val second = try {
            parse(askGemini(scaled(crop, 1600), CLOSE, key, cached, save), l.toFloat(), t.toFloat(), (r - l).toFloat(), (b - t).toFloat(), "Gemini")
        } catch (e: Exception) { return first }
        if (second.count <= 0) return first
        val note = if (first.count > 0 && first.count != second.count) "القراءة الأولى للصورة كاملة: ${first.count}" else ""
        return AiResult(second.count, second.points, box, "Gemini", note)
    }

    private fun askGemini(img: Bitmap, prompt: String, key: String, cached: String, save: (String) -> Unit): String {
        val body = JSONObject()
            .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", JSONArray()
                .put(JSONObject().put("inline_data", JSONObject().put("mime_type", "image/jpeg").put("data", b64(img))))
                .put(JSONObject().put("text", prompt)))))
            .put("generationConfig", JSONObject().put("temperature", 0).put("responseMimeType", "application/json"))
            .toString()
        val models = (listOf(cached) + GEMINI).filter { it.isNotBlank() }.distinct()
        var last = "تعذّر الوصول إلى Gemini"
        for (m in models) {
            val (code, text) = post("https://generativelanguage.googleapis.com/v1beta/models/$m:generateContent",
                mapOf("x-goog-api-key" to key), body)
            when {
                code == 200 -> {
                    save(m)
                    val parts = JSONObject(text).optJSONArray("candidates")?.optJSONObject(0)
                        ?.optJSONObject("content")?.optJSONArray("parts") ?: throw AiException("لم يُرجع Gemini جوابًا")
                    val sb = StringBuilder()
                    for (i in 0 until parts.length()) {
                        val p = parts.optJSONObject(i) ?: continue
                        if (!p.optBoolean("thought")) sb.append(p.optString("text"))
                    }
                    return sb.toString()
                }
                code == 404 -> { last = "النموذج $m غير متاح"; continue }
                code == 429 -> throw AiException("تجاوزت الحدّ المجاني لـ Gemini مؤقتًا، أعد المحاولة بعد دقيقة")
                code == 400 && text.contains("API_KEY", true) || code == 401 || code == 403 ->
                    throw AiException("مفتاح Gemini غير صالح، تحقّق منه في الإعدادات")
                code == 400 && (text.contains("not found", true) || text.contains("not supported", true)) -> { last = "النموذج $m غير متاح"; continue }
                code < 0 -> throw AiException("لا يوجد اتصال بالإنترنت")
                else -> { last = "خطأ من Gemini ($code)"; continue }
            }
        }
        throw AiException(last)
    }

    // ---------------- free, no key ----------------

    private fun free(bm: Bitmap): AiResult {
        val body = JSONObject()
            .put("model", "openai")
            .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", JSONArray()
                .put(JSONObject().put("type", "text").put("text", FULL))
                .put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", "data:image/jpeg;base64," + b64(scaled(bm, 1280))))))))
            .toString()
        val (code, text) = post("https://text.pollinations.ai/openai", emptyMap(), body)
        if (code < 0) throw AiException("لا يوجد اتصال بالإنترنت")
        if (code != 200) throw AiException("الخدمة المجانية مشغولة ($code)، أضف مفتاح Gemini المجاني لعدّ أدق وأثبت")
        val content = try {
            JSONObject(text).getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content")
        } catch (e: Exception) { text }
        return parse(content, 0f, 0f, bm.width.toFloat(), bm.height.toFloat(), "المجاني")
    }

    // ---------------- helpers ----------------

    /** Reads the model's JSON; (ox, oy, w, h) is the part of the photo that was sent. */
    private fun parse(raw: String, ox: Float, oy: Float, w: Float, h: Float, src: String): AiResult {
        val a = raw.indexOf('{'); val b = raw.lastIndexOf('}')
        if (a < 0 || b <= a) throw AiException("جواب غير مفهوم من الذكاء الاصطناعي")
        val j = try { JSONObject(raw.substring(a, b + 1)) } catch (e: Exception) { throw AiException("جواب غير مفهوم من الذكاء الاصطناعي") }
        val pts = ArrayList<FloatArray>()
        j.optJSONArray("points")?.let { arr ->
            for (i in 0 until arr.length()) {
                val p = arr.optJSONArray(i) ?: continue
                if (p.length() < 2) continue
                val y = p.optDouble(0, -1.0); val x = p.optDouble(1, -1.0)
                if (x < 0 || y < 0) continue
                pts += floatArrayOf(ox + (x / 1000.0 * w).toFloat(), oy + (y / 1000.0 * h).toFloat())
            }
        }
        val box = j.optJSONArray("box_2d")?.takeIf { it.length() == 4 }?.let {
            RectF(ox + (it.optDouble(1) / 1000.0 * w).toFloat(), oy + (it.optDouble(0) / 1000.0 * h).toFloat(),
                ox + (it.optDouble(3) / 1000.0 * w).toFloat(), oy + (it.optDouble(2) / 1000.0 * h).toFloat())
        }?.takeIf { it.width() > 4 && it.height() > 4 }
        val n = if (pts.isNotEmpty()) pts.size else j.optInt("count", 0)
        val stated = j.optInt("count", n)
        val note = if (pts.isNotEmpty() && stated != pts.size) "ذكر $stated ووضع ${pts.size} نقطة" else ""
        return AiResult(n, pts, box, src, note)
    }

    private fun scaled(b: Bitmap, maxSide: Int): Bitmap {
        val m = max(b.width, b.height)
        if (m <= maxSide) return b
        val k = maxSide / m.toFloat()
        return Bitmap.createScaledBitmap(b, (b.width * k).roundToInt(), (b.height * k).roundToInt(), true)
    }

    private fun b64(b: Bitmap): String {
        val out = ByteArrayOutputStream()
        b.compress(Bitmap.CompressFormat.JPEG, 90, out)
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    /** (HTTP code or -1 when offline, body) */
    private fun post(url: String, headers: Map<String, String>, body: String): Pair<Int, String> {
        return try {
            val c = URL(url).openConnection() as HttpURLConnection
            c.requestMethod = "POST"
            c.connectTimeout = 20_000
            c.readTimeout = 150_000
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            for ((k, v) in headers) c.setRequestProperty(k, v)
            c.outputStream.use { it.write(body.toByteArray()) }
            val code = c.responseCode
            val text = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
            c.disconnect()
            code to text
        } catch (e: java.net.UnknownHostException) {
            -1 to ""
        } catch (e: java.net.SocketTimeoutException) {
            throw AiException("انتهت مهلة الاتصال، أعد المحاولة")
        } catch (e: java.io.IOException) {
            -1 to ""
        }
    }
}
