package com.vadila.factures

import android.graphics.Bitmap
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * Reads the photo of a CNAM "Feuille de Soins" (or a handwritten ordonnance) with a vision model:
 * Claude (key "sk-ant-...") or Gemini (key "AIza...").
 */
object Ai {
    const val CLAUDE_MODEL = "claude-sonnet-5-5"
    const val GEMINI_MODEL = "gemini-2.5-flash"

    val SYSTEM = """
You read photos for El Vadila Optique, an optician in Nouakchott, Mauritania.
The photo is usually a CNAM "Feuille de Soins" (Caisse Nationale d'Assurance Maladie) with a
handwritten eyeglass prescription by an ophthalmologist, sometimes a plain handwritten ordonnance.
Return ONLY one JSON object, no text around it:
{
 "name": "Nom de l'assuré, in UPPERCASE, exactly as printed",
 "inam": "Identifiant National d'Assurance Maladie, exactly as printed (digits, keep a suffix like -R)",
 "code": "Feuille de Soins number, only the first two parts: '003930/2026' from '003930/2026/PH13003'",
 "date": "Date des soins as DD.MM.YYYY",
 "od": {"sph": "", "cyl": "", "axis": ""},
 "og": {"sph": "", "cyl": "", "axis": ""},
 "add": "",
 "extras": "lens options written (progressifs, photochromique, antireflet, blue cut...), short, or empty",
 "uncertain": ["list of fields you are not sure of, e.g. od.sph, og.cyl, add, inam"],
 "note": "one short sentence in Arabic about anything doubtful, or empty"
}
Rules for the prescription (handwriting, read it very carefully, zoom mentally on every digit):
- OD = right eye, OG (or OS) = left eye. "ODG" or "OD+OG" means both eyes have the same values.
- Write sph, cyl and add with a sign and two decimals: "+1.00", "-0.75", "+2.50". The comma is the decimal separator.
- A sphere of zero is written "Plan" (also written plan, pl, plano, 0). Then put "Plan".
- Notations: "+0,25 (-0,25) 105°" = sph +0.25, cyl -0.25, axis 105. "plan (-0,25 à 164°)" = sph Plan, cyl -0.25, axis 164.
  "(-0,25 - 60°)" or "(-0,25 à 60°)" = cyl -0.25 axis 60. Sometimes "(40 - 1,00)" = axis 40, cyl -1.00 (the axis is the whole number 0-180).
- Axis is a whole number 0..180 without the degree sign. Leave cyl and axis empty when there is no cylinder.
- "1) vision de loin" (VL) gives sph/cyl/axis. "2) vision de près" (VP) with "add" or "addition" gives "add".
  If only near-vision values are written with no distance values and no add, put them as sph and leave add empty.
- Values are multiples of 0.25 (0.25, 0.50, 0.75, 1.00, ... 2.50). Round any odd reading (2,10 -> +2.00 or +2.25 by the look) and list the field in "uncertain".
- A "0" followed by a loop is usually "0,50", not "150". "+0,75" may look like "+0,7r" or "0175".
- Do not invent values that are not written: leave them empty ("").
- Ignore the doctor's stamp, signature and the pharmacy boxes. The prescription may be in the "Médicament" box or in the "Analyses, Examens et Radio" box.
- The date: use "Date des soins" printed on the form; if it is missing use the handwritten date; else empty.
""".trimIndent()

    private const val ASK = "Read this paper and return the JSON."

    fun jpeg(b: Bitmap): String {
        val out = ByteArrayOutputStream()
        b.compress(Bitmap.CompressFormat.JPEG, 85, out)
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    fun read(key: String, modelSetting: String, photo: Bitmap, wait: (String) -> Unit = {}): JSONObject {
        val k = key.trim()
        val text = when {
            k.startsWith("AIza") -> gemini(k, modelSetting.ifBlank { GEMINI_MODEL }, jpeg(photo))
            k.startsWith("sk-ant") -> claude(k, modelSetting.ifBlank { CLAUDE_MODEL }, jpeg(photo))
            else -> free(photo, wait)
        }
        val s = text.indexOf('{')
        val e = text.lastIndexOf('}')
        if (s < 0 || e <= s) throw Exception("لم يُرجع النموذج بيانات صالحة")
        return JSONObject(text.substring(s, e + 1))
    }

    // ------------------------------------------------ free reading, no key (Pollinations)

    private const val FREE = "https://text.pollinations.ai/openai"
    @Volatile private var freeModels: List<String>? = null
    @Volatile private var freeBest: String? = null

    /** Vision models open without a key, best first for handwriting. */
    private fun visionModels(): List<String> {
        freeModels?.let { return it }
        val found = mutableListOf<Pair<String, Int>>()
        try {
            val c = URL("https://text.pollinations.ai/models").openConnection() as HttpURLConnection
            c.connectTimeout = 10000; c.readTimeout = 15000
            val arr = JSONArray(c.inputStream.bufferedReader().use { it.readText() })
            c.disconnect()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val name = o.optString("name")
                if (name.isBlank()) continue
                val tier = o.optString("tier", "anonymous").lowercase()
                if (tier.isNotEmpty() && tier != "anonymous" && tier != "free") continue
                val mods = o.optJSONArray("input_modalities")?.toString() ?: ""
                val vision = o.optBoolean("vision", false) || mods.contains("image")
                if (!vision) continue
                val n = name.lowercase()
                val rank = when {
                    n.contains("gemini") -> 0
                    n.contains("claude") -> 1
                    n.contains("large") || n.contains("gpt-5") || n.contains("gpt-4.1") || n.contains("4o") -> 2
                    n == "openai" -> 3
                    else -> 4
                }
                found.add(name to rank)
            }
        } catch (e: Exception) { }
        val list = found.sortedBy { it.second }.map { it.first }.toMutableList()
        if ("openai" !in list) list.add("openai")
        freeModels = list
        return list
    }

    private class TooLarge : Exception("الصورة أكبر مما تقبله خدمة القراءة")

    /** Photo, smaller, in gray (smaller file, same handwriting). */
    private fun shrink(b: Bitmap, maxSide: Int, gray: Boolean): Bitmap {
        val sc = minOf(1f, maxSide.toFloat() / maxOf(b.width, b.height))
        val w = (b.width * sc).toInt().coerceAtLeast(1)
        val h = (b.height * sc).toInt().coerceAtLeast(1)
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(out)
        val p = android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG)
        if (gray) p.colorFilter = android.graphics.ColorMatrixColorFilter(android.graphics.ColorMatrix().apply { setSaturation(0f) })
        c.drawBitmap(b, null, android.graphics.Rect(0, 0, w, h), p)
        return out
    }

    private fun jpegBytes(b: Bitmap, q: Int): ByteArray =
        ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.JPEG, q, it) }.toByteArray()

    /** Puts the photo on a temporary private link (ntfy.sh, deleted after a few hours) so the request stays small. */
    private fun hostPhoto(b: Bitmap): String {
        val bytes = jpegBytes(shrink(b, 1600, false), 85)
        val rnd = ByteArray(12).also { java.security.SecureRandom().nextBytes(it) }
            .joinToString("") { String.format(java.util.Locale.US, "%02x", it.toInt() and 0xff) }
        val c = URL("https://ntfy.sh/vimg_$rnd").openConnection() as HttpURLConnection
        c.requestMethod = "PUT"
        c.connectTimeout = 15000
        c.readTimeout = 60000
        c.doOutput = true
        c.setFixedLengthStreamingMode(bytes.size)
        c.setRequestProperty("Filename", "p.jpg")
        c.outputStream.use { it.write(bytes) }
        val code = c.responseCode
        val txt = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
        c.disconnect()
        if (code !in 200..299) throw Exception("رفع الصورة $code")
        return JSONObject(txt).getJSONObject("attachment").getString("url")
    }

    private fun free(photo: Bitmap, wait: (String) -> Unit): String {
        val sources: List<() -> String> = listOf(
            { hostPhoto(photo) },
            { "data:image/jpeg;base64," + Base64.encodeToString(jpegBytes(shrink(photo, 1100, true), 70), Base64.NO_WRAP) },
            { "data:image/jpeg;base64," + Base64.encodeToString(jpegBytes(shrink(photo, 850, true), 62), Base64.NO_WRAP) },
        )
        val models = (listOfNotNull(freeBest) + visionModels()).distinct().take(4)
        var last: Exception? = null
        src@ for ((i, src) in sources.withIndex()) {
            if (i > 0) wait("تصغير الصورة وإعادة المحاولة…")
            val img = try { src() } catch (e: Exception) { last = e; continue@src }
            var tooLarge = false
            mdl@ for (m in models) {
                for (attempt in 0..2) {
                    try {
                        val out = freeOnce(m, img)
                        if (out.contains('{')) { freeBest = m; return out }
                        last = Exception("ردّ غير مفهوم"); continue@mdl
                    } catch (e: Busy) {
                        last = e
                        wait("الخدمة المجانية مشغولة، انتظار ثوانٍ…")
                        Thread.sleep(16000L)
                    } catch (e: TooLarge) {
                        last = e; tooLarge = true; break@mdl
                    } catch (e: Exception) {
                        last = e; continue@mdl
                    }
                }
            }
            if (!tooLarge && i > 0) break@src
        }
        throw last ?: Exception("تعذّرت القراءة")
    }

    private class Busy : Exception("ضغط على الخدمة")

    private fun freeOnce(model: String, img: String): String {
        val content = JSONArray()
            .put(JSONObject().put("type", "text").put("text", ASK))
            .put(JSONObject().put("type", "image_url").put("image_url",
                JSONObject().put("url", img)))
        val body = JSONObject()
            .put("model", model)
            .put("private", true)
            .put("referrer", "vadila-factures")
            .put("temperature", 0)
            .put("messages", JSONArray()
                .put(JSONObject().put("role", "system").put("content", SYSTEM))
                .put(JSONObject().put("role", "user").put("content", content)))
        val c = URL(FREE).openConnection() as HttpURLConnection
        c.requestMethod = "POST"
        c.connectTimeout = 20000
        c.readTimeout = 120000
        c.doOutput = true
        c.setRequestProperty("content-type", "application/json")
        c.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
        val code = c.responseCode
        val txt = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
        c.disconnect()
        if (code == 429) throw Busy()
        if (code == 413) throw TooLarge()
        if (code !in 200..299) throw Exception("خطأ $code من خدمة القراءة")
        return try {
            JSONObject(txt).getJSONArray("choices").getJSONObject(0).getJSONObject("message").optString("content")
        } catch (e: Exception) { txt }
    }

    private fun post(url: String, headers: Map<String, String>, body: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.requestMethod = "POST"
        c.connectTimeout = 20000
        c.readTimeout = 90000
        c.doOutput = true
        c.setRequestProperty("content-type", "application/json")
        headers.forEach { (a, b) -> c.setRequestProperty(a, b) }
        c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        val code = c.responseCode
        val stream = if (code in 200..299) c.inputStream else c.errorStream
        val txt = stream?.bufferedReader()?.use { it.readText() } ?: ""
        c.disconnect()
        if (code !in 200..299) {
            val msg = try {
                val j = JSONObject(txt)
                j.optJSONObject("error")?.optString("message") ?: txt
            } catch (e: Exception) { txt }
            throw Exception(when (code) {
                401, 403 -> "المفتاح غير صحيح أو بلا رصيد ($code)"
                429 -> "ضغط كبير على الخدمة، أعد المحاولة بعد لحظات (429)"
                else -> "خطأ $code: ${msg.take(200)}"
            })
        }
        return txt
    }

    private fun claude(key: String, model: String, img: String): String {
        val content = JSONArray()
            .put(JSONObject().put("type", "image").put("source", JSONObject()
                .put("type", "base64").put("media_type", "image/jpeg").put("data", img)))
            .put(JSONObject().put("type", "text").put("text", ASK))
        val body = JSONObject()
            .put("model", model)
            .put("max_tokens", 1200)
            .put("system", SYSTEM)
            .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", content)))
        val res = post("https://api.anthropic.com/v1/messages",
            mapOf("x-api-key" to key, "anthropic-version" to "2023-06-01"), body.toString())
        val arr = JSONObject(res).getJSONArray("content")
        val sb = StringBuilder()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            if (o.optString("type") == "text") sb.append(o.optString("text"))
        }
        return sb.toString()
    }

    private fun gemini(key: String, model: String, img: String): String {
        val body = JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", SYSTEM))))
            .put("contents", JSONArray().put(JSONObject().put("parts", JSONArray()
                .put(JSONObject().put("inline_data", JSONObject().put("mime_type", "image/jpeg").put("data", img)))
                .put(JSONObject().put("text", ASK)))))
            .put("generationConfig", JSONObject().put("temperature", 0).put("responseMimeType", "application/json"))
        val res = post("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=$key",
            emptyMap(), body.toString())
        val parts = JSONObject(res).getJSONArray("candidates").getJSONObject(0)
            .getJSONObject("content").getJSONArray("parts")
        val sb = StringBuilder()
        for (i in 0 until parts.length()) sb.append(parts.getJSONObject(i).optString("text"))
        return sb.toString()
    }

    /** Copies the model's answer into the form data. */
    fun fill(r: Rx, j: JSONObject) {
        r.name = j.optString("name").trim().uppercase()
        r.inam = j.optString("inam").trim()
        r.code = j.optString("code").trim().split("/").take(2).joinToString("/")
        val d = j.optString("date").trim().split(' ', 'T').first().replace('/', '.').replace('-', '.')
        r.date = normDate(d) ?: Rx.today()
        fun eye(e: Eye, o: JSONObject?) {
            e.sph = Fmt.tidySph(o?.optString("sph") ?: "")
            e.cyl = Fmt.tidyCyl(o?.optString("cyl") ?: "")
            e.axis = if (e.cyl.isEmpty()) "" else Fmt.tidyAxis(o?.optString("axis") ?: "")
        }
        eye(r.od, j.optJSONObject("od"))
        eye(r.og, j.optJSONObject("og"))
        r.add = Fmt.tidyAdd(j.optString("add"))
        r.extras = j.optString("extras").trim()
        r.note = j.optString("note").trim()
        val u = mutableSetOf<String>()
        j.optJSONArray("uncertain")?.let { for (i in 0 until it.length()) u.add(it.optString(i).lowercase()) }
        r.uncertain = u
        r.lens = if (r.hasAdd) 4000 else 2000
        r.frame = 1000
    }

    /** "2026-12-04" or "4.12.2026" -> "04.12.2026". */
    fun normDate(s: String): String? {
        val p = s.split('.').map { it.trim() }.filter { it.isNotEmpty() }
        if (p.size != 3) return null
        val (a, b, c) = p
        return try {
            if (a.length == 4) String.format(java.util.Locale.US, "%02d.%02d.%s", c.toInt(), b.toInt(), a)
            else String.format(java.util.Locale.US, "%02d.%02d.%s", a.toInt(), b.toInt(), if (c.length == 2) "20$c" else c)
        } catch (e: Exception) { null }
    }
}
