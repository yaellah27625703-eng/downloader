package com.vadila.factures

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.app.Notification
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.ContactsContract
import android.provider.MediaStore
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Automatic WhatsApp replies on the phone:
 * a photo from the chosen contact -> read -> invoice PDF -> sent back in the same chat.
 * Unclear values -> a question in the chat (no invented numbers); the reply "OD +1.00 ..." completes it.
 */
object Auto {
    const val WA = "com.whatsapp"
    const val WAB = "com.whatsapp.w4b"
    private val pool = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    fun prefs(c: Context): SharedPreferences = c.getSharedPreferences("vadila", Context.MODE_PRIVATE)
    fun on(c: Context) = prefs(c).getBoolean("auto_on", false)
    fun number(c: Context) = (prefs(c).getString("auto_num", "") ?: "").filter { it.isDigit() }

    fun log(c: Context, s: String) {
        val t = SimpleDateFormat("dd/MM HH:mm", Locale.US).format(Date())
        val old = prefs(c).getString("auto_log", "") ?: ""
        prefs(c).edit().putString("auto_log", ("$t  $s\n" + old).lines().take(30).joinToString("\n")).apply()
    }

    /** Contact name saved on the phone for that number (what WhatsApp shows as the notification title). */
    fun contactName(c: Context): String? = try {
        val n = number(c); if (n.length < 8) null else
        c.contentResolver.query(Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode("+$n")),
            arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
    } catch (e: Exception) { null }

    fun isFriendTitle(c: Context, title: String): Boolean {
        val n = number(c); if (n.length < 8) return false
        val td = title.filter { it.isDigit() }
        if (td.length >= 8 && (n.endsWith(td) || td.endsWith(n.takeLast(8)))) return true
        val name = contactName(c) ?: (prefs(c).getString("auto_name", "") ?: "")
        return name.isNotBlank() && title.trim().equals(name.trim(), ignoreCase = true)
    }

    // ---------- replies by text (works with the screen locked: the notification's own reply button)
    @Volatile var replyAction: Notification.Action? = null

    fun replyText(c: Context, text: String): Boolean {
        val a = replyAction ?: return false
        val ri = a.remoteInputs?.firstOrNull() ?: return false
        val i = Intent(); val b = Bundle(); b.putCharSequence(ri.resultKey, text)
        RemoteInput.addResultsToIntent(arrayOf(ri), i, b)
        return try { a.actionIntent.send(c, 0, i); true } catch (e: PendingIntent.CanceledException) { false }
    }

    // ---------- the PDF: WhatsApp share screen opened on the right chat, the Send button pressed by the accessibility service
    @Volatile var sendUntil = 0L
    private val outbox = ArrayList<File>()

    fun sendPdf(c: Context, f: File) {
        synchronized(outbox) { outbox.add(f) }
        flush(c)
    }

    fun flush(c: Context) {
        val km = c.getSystemService(KeyguardManager::class.java)
        if (km.isKeyguardLocked) { log(c, "🔒 الهاتف مقفل: ستُرسل الفاتورة عند فتحه"); return }
        val f = synchronized(outbox) { if (outbox.isEmpty()) null else outbox.removeAt(0) } ?: return
        val u = Files.uri(f)
        val pkg = prefs(c).getString("auto_pkg", WA) ?: WA
        val i = Intent(Intent.ACTION_SEND).setType("application/pdf").setPackage(pkg)
            .putExtra(Intent.EXTRA_STREAM, u).putExtra("jid", number(c) + "@s.whatsapp.net")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        i.clipData = ClipData.newRawUri("", u)
        c.grantUriPermission(pkg, u, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        sendUntil = System.currentTimeMillis() + 25000
        try { c.startActivity(i); log(c, "📤 إرسال ${f.name}") }
        catch (e: Exception) { log(c, "تعذّر فتح واتساب: ${e.message}"); sendUntil = 0 }
        synchronized(outbox) { if (outbox.isNotEmpty()) main.postDelayed({ flush(c) }, 12000) }
    }

    // ---------- the photo: newest received WhatsApp image (WhatsApp saves it there when auto-download is on)
    private fun findPhoto(c: Context, since: Long): Pair<Long, Uri>? {
        val col = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val sel = "${MediaStore.Images.Media.RELATIVE_PATH} LIKE ? AND ${MediaStore.Images.Media.RELATIVE_PATH} NOT LIKE ? AND ${MediaStore.Images.Media.DATE_ADDED} >= ?"
        val args = arrayOf("%WhatsApp%Images%", "%Sent%", (since / 1000).toString())
        c.contentResolver.query(col, arrayOf(MediaStore.Images.Media._ID), sel, args, "${MediaStore.Images.Media.DATE_ADDED} DESC")?.use {
            while (it.moveToNext()) {
                val id = it.getLong(0)
                if (!done(c).contains("m$id")) return id to ContentUris.withAppendedId(col, id)
            }
        }
        return null
    }

    private fun done(c: Context): Set<String> = prefs(c).getStringSet("auto_done", emptySet()) ?: emptySet()
    private fun mark(c: Context, vararg k: String) {
        val s = done(c).toMutableList(); s.addAll(k)
        prefs(c).edit().putStringSet("auto_done", s.takeLast(600).toSet()).apply()
    }

    private fun bitmap(c: Context, u: Uri): Bitmap {
        val bytes = c.contentResolver.openInputStream(u)!!.use { it.readBytes() }
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
        var s = 1; while (maxOf(o.outWidth, o.outHeight) / s > 2600) s *= 2
        var b = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = s })
        val rot = when (ExifInterface(bytes.inputStream()).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1)) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f; ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f; else -> 0f }
        if (rot != 0f) b = Bitmap.createBitmap(b, 0, 0, b.width, b.height, Matrix().apply { postRotate(rot) }, true)
        return b
    }

    private fun sha(c: Context, u: Uri): String {
        val md = MessageDigest.getInstance("SHA-256")
        c.contentResolver.openInputStream(u)!!.use { val buf = ByteArray(65536); while (true) { val n = it.read(buf); if (n < 0) break; md.update(buf, 0, n) } }
        return md.digest().take(12).joinToString("") { "%02x".format(it) }
    }

    /** Called when the contact sends a photo. */
    fun onPhoto(c: Context, postTime: Long, caption: String) = pool.execute {
        try {
            var p: Pair<Long, Uri>? = null
            for (i in 0 until 30) { p = findPhoto(c, postTime - 90_000); if (p != null) break; Thread.sleep(2000) }
            if (p == null) { log(c, "⚠️ لم أجد الصورة في ملفات واتساب (فعّل التنزيل التلقائي للصور)"); return@execute }
            val h = sha(c, p.second)
            if (done(c).contains("h$h")) { mark(c, "m${p.first}"); replyText(c, "هذه الصورة عولجت من قبل، فلم أُنشئ فاتورة ثانية."); log(c, "↩️ صورة مكررة"); return@execute }
            mark(c, "m${p.first}", "h$h")
            if ((prefs(c).getString("vkey", "") ?: "").isNotBlank()) { viaServer(c, p.second); return@execute }
            val key = prefs(c).getString("key", "") ?: ""
            val j = Ai.read(key, prefs(c).getString("model", "") ?: "", bitmap(c, p.second))
            val r = Rx(); Ai.fill(r, j)
            r.stamps = !Regex("بدون\\s*(ال)?(اختام|أختام|ختم|توقيع)|sans\\s*cachet", RegexOption.IGNORE_CASE).containsMatchIn(caption)
            val unclear = unclear(r)
            if (unclear.isNotEmpty()) {
                savePending(c, r, unclear)
                replyText(c, ask(r, unclear)); log(c, "❓ طُلب توضيح: ${r.name}")
            } else finish(c, r)
        } catch (e: Exception) {
            log(c, "❌ ${e.message}")
            replyText(c, "تعذّر إنشاء الفاتورة الآن. أعد إرسال الصورة بعد قليل.")
        }
    }

    const val SERVER = "https://vadila-bot.pages.dev/app/inv"
    const val SERVER_READ = "https://vadila-bot.pages.dev/app/read"

    /** Reading only (fields for the form), by the Vadila server. Big photos are reduced first. */
    fun serverRead(c: Context, src: Bitmap): JSONObject {
        var b = src; val m = maxOf(b.width, b.height)
        if (m > 2200) { val f = 2200f / m; b = Bitmap.createScaledBitmap(b, (b.width * f).toInt(), (b.height * f).toInt(), true) }
        val jpg = java.io.ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray()
        val h = (java.net.URL(SERVER_READ).openConnection() as java.net.HttpURLConnection).apply {
            requestMethod = "POST"; connectTimeout = 20000; readTimeout = 90000; doOutput = true
            setRequestProperty("content-type", "image/jpeg")
            setRequestProperty("x-vadila-key", prefs(c).getString("vkey", "") ?: "")
            setFixedLengthStreamingMode(jpg.size)
        }
        h.outputStream.use { it.write(jpg) }
        val code = h.responseCode
        val body = ((if (code in 200..299) h.inputStream else h.errorStream)?.use { it.readBytes() })?.let { String(it) } ?: ""
        h.disconnect()
        return when (code) {
            200 -> JSONObject(body)
            422 -> JSONObject(body).also { if (!it.has("od")) throw Exception("لم تُقرأ الوصفة، صوّرها بوضوح أكبر") }
            403 -> throw Exception("رمز الربط مرفوض: افتح رابط الربط من جديد")
            else -> throw Exception("خادم الفضيلة $code")
        }
    }

    /** Reading + invoice by the Vadila server (tested consensus of two models); the PDF comes back ready. */
    private fun viaServer(c: Context, u: Uri) {
        val t0 = System.currentTimeMillis()
        val b = bitmap(c, u)
        val jpg = java.io.ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.JPEG, 88, it) }.toByteArray()
        var code = 0; var body = ByteArray(0); var h: java.net.HttpURLConnection? = null
        for (tryN in 0 until 2) {
            try {
                h = (java.net.URL(SERVER).openConnection() as java.net.HttpURLConnection).apply {
                    requestMethod = "POST"; connectTimeout = 20000; readTimeout = 90000; doOutput = true
                    setRequestProperty("content-type", "image/jpeg")
                    setRequestProperty("x-vadila-key", prefs(c).getString("vkey", "") ?: "")
                    setFixedLengthStreamingMode(jpg.size)
                }
                h.outputStream.use { it.write(jpg) }
                code = h.responseCode
                body = ((if (code in 200..299) h.inputStream else h.errorStream)?.use { it.readBytes() }) ?: ByteArray(0)
                if (code in 200..499) break
            } catch (e: Exception) { if (tryN == 1) throw e; Thread.sleep(3000) }
        }
        when (code) {
            200 -> {
                val name = (h?.getHeaderField("x-file") ?: "Facture_A5.pdf").replace(Regex("[^A-Za-z0-9_.-]"), "_")
                val f = File(Files.dir(c), name); f.writeBytes(body)
                val sum = java.net.URLDecoder.decode(h?.getHeaderField("x-summary") ?: "", "UTF-8")
                replyText(c, (if (sum.isNotBlank()) sum + "\n" else "") + "الفاتورة في الرسالة التالية.")
                log(c, "✅ ${f.name} (${(System.currentTimeMillis() - t0) / 1000.0} ث)")
                main.post { sendPdf(c, f) }
            }
            422 -> {
                val un = try { JSONObject(String(body)).optJSONArray("unclear")?.let { a -> (0 until a.length()).map { a.getString(it) } } } catch (e: Exception) { null } ?: emptyList()
                replyText(c, "لم أتمكن من قراءة هذه القيم بوضوح، فلم أنشئ الفاتورة: " + un.joinToString("، ") { LABEL[it] ?: it } + ".\nأرسل صورة أوضح للوصفة.")
                log(c, "❓ غير واضح: " + un.joinToString(","))
            }
            403 -> { log(c, "⛔ رمز الربط مرفوض: أعد ربط التطبيق"); replyText(c, "تعذّر إنشاء الفاتورة الآن. أعد إرسال الصورة بعد قليل.") }
            else -> { log(c, "❌ الخادم $code"); replyText(c, "تعذّر إنشاء الفاتورة الآن. أعد إرسال الصورة بعد قليل.") }
        }
    }

    /** Called for a text message from the contact while a question is open. */
    fun onText(c: Context, text: String) = pool.execute {
        val (r, old) = loadPending(c) ?: return@execute
        val t = text.trim()
        if (Regex("^(الغاء|إلغاء|annuler|cancel)", RegexOption.IGNORE_CASE).containsMatchIn(t)) {
            clearPending(c); replyText(c, "أُلغيت هذه الفاتورة."); return@execute
        }
        val confirmed = Regex("^(صحيح|نعم|ok|oui|correct)", RegexOption.IGNORE_CASE).containsMatchIn(t)
        val got = apply(r, t)
        val hard = unclear(r) // r.uncertain is empty here: only missing or impossible values
        val left = if (confirmed) hard else old.filterNot { it in got }.toSet() + hard
        if (left.isNotEmpty()) { savePending(c, r, left); replyText(c, ask(r, left)); return@execute }
        clearPending(c); try { finish(c, r) } catch (e: Exception) { log(c, "❌ ${e.message}") }
    }

    private fun finish(c: Context, r: Rx) {
        r.lens = if (r.hasAdd) 4000 else 2000; r.frame = 1000
        val f = File(Files.dir(c), "Facture_${r.fileName()}_A5.pdf")
        Invoice.pdf(c, r, f)
        val eye = { e: Eye -> if (e.cyl.isEmpty()) e.sph.ifEmpty { "—" } else "${e.sph} (${e.cyl}) ${e.axis}°" }
        replyText(c, "✅ ${r.name}\nOD: ${eye(r.od)}\nOG: ${eye(r.og)}" + (if (r.hasAdd) "\nAdd: ${r.add}" else "") + "\nالمجموع: ${r.total} MRU\nالفاتورة في الرسالة التالية.")
        log(c, "✅ ${r.name}")
        main.post { sendPdf(c, f) }
    }

    /** Fields that block the invoice: unreadable or impossible values (never filled in by guess). */
    fun unclear(r: Rx): Set<String> {
        val u = r.uncertain.filter { it == "name" || it.startsWith("od.") || it.startsWith("og.") || it == "add" }.toMutableSet()
        fun q(v: String) = v.isEmpty() || Fmt.isPlan(v) || Fmt.num(v)?.let { Math.abs(it * 4 - Math.round(it * 4)) < 1e-6 && Math.abs(it) <= 20 } == true
        for ((k, e) in listOf("od" to r.od, "og" to r.og)) {
            if (e.sph.isEmpty() || !q(e.sph)) u.add("$k.sph")
            if (e.cyl.isNotEmpty() && (Fmt.isPlan(e.cyl) || !q(e.cyl))) u.add("$k.cyl")
            if (e.cyl.isNotEmpty() && (e.axis.toIntOrNull()?.let { it in 0..180 } != true)) u.add("$k.axis")
        }
        if (r.add.isNotEmpty() && (Fmt.num(r.add)?.let { it in 0.5..4.0 && q(r.add) } != true)) u.add("add")
        if (r.name.isBlank()) u.add("name")
        return u
    }

    private val LABEL = mapOf("name" to "اسم المريض", "od.sph" to "OD الكرة", "od.cyl" to "OD الأسطوانة", "od.axis" to "OD المحور",
        "og.sph" to "OG الكرة", "og.cyl" to "OG الأسطوانة", "og.axis" to "OG المحور", "add" to "الإضافة Add")

    fun ask(r: Rx, u: Set<String>): String {
        val eye = { e: Eye -> if (e.cyl.isEmpty()) e.sph.ifEmpty { "—" } else "${e.sph} (${e.cyl}) ${e.axis}°" }
        return "لم أتمكن من قراءة هذه القيم بوضوح، ولن أنشئ الفاتورة قبل تأكيدها:\n" +
            u.joinToString("\n") { "• " + (LABEL[it] ?: it) } +
            "\n\nما قرأته:\n${r.name}\nOD: ${eye(r.od)}\nOG: ${eye(r.og)}\nAdd: ${r.add.ifEmpty { "—" }}" +
            "\n\nأرسل القيم الصحيحة هكذا:\nOD +1.00 -0.50 90\nOG +1.25\nADD +2.00\nأو «صحيح» إن كانت القراءة سليمة، أو «إلغاء»."
    }

    /** Reads lines like "OD +1.00 -0.50 90", "OG plan", "add 2", "ODG +0.25", "الاسم ...". Returns the fields given. */
    fun apply(r: Rx, t: String): Set<String> {
        val got = HashSet<String>()
        for (line in t.lines()) {
            val l = line.trim().replace(',', '.').replace("°", " ")
            Regex("^(?:الاسم|nom|name)\\s*[:：]?\\s*(.+)$", RegexOption.IGNORE_CASE).find(l)?.let { r.name = it.groupValues[1].trim().uppercase(); got.add("name") }
            Regex("^add\\w*\\s*[:=]?\\s*([+-]?\\s*\\d+(?:\\.\\d+)?)", RegexOption.IGNORE_CASE).find(l)?.let { r.add = Fmt.tidyAdd(it.groupValues[1].replace(" ", "")); got.add("add") }
            val m = Regex("^(ODG|OD|OG|OS)\\s*[:=]?\\s*(plan\\w*|[+-]?\\s*\\d+(?:\\.\\d+)?)(?:\\s*\\(?\\s*([+-]\\s*\\d+(?:\\.\\d+)?)\\s*\\)?\\s*(?:à|a|x|@)?\\s*(\\d{1,3}))?", RegexOption.IGNORE_CASE).find(l) ?: continue
            val eyes = when (m.groupValues[1].uppercase()) { "ODG" -> listOf("od" to r.od, "og" to r.og); "OD" -> listOf("od" to r.od); else -> listOf("og" to r.og) }
            for ((k, e) in eyes) {
                e.sph = Fmt.tidySph(m.groupValues[2].replace(" ", "")); got.add("$k.sph")
                if (m.groupValues[3].isNotEmpty()) { e.cyl = Fmt.tidyCyl(m.groupValues[3].replace(" ", "")); e.axis = m.groupValues[4].toInt().toString() }
                else { e.cyl = ""; e.axis = "" }
                got.add("$k.cyl"); got.add("$k.axis")
            }
            Regex("add\\w*\\s*[:=]?\\s*([+-]?\\s*\\d+(?:\\.\\d+)?)", RegexOption.IGNORE_CASE).find(l.substring(m.range.last + 1))?.let { r.add = Fmt.tidyAdd(it.groupValues[1].replace(" ", "")); got.add("add") }
        }
        return got
    }

    private fun savePending(c: Context, r: Rx, u: Set<String>) {
        val e = { x: Eye -> JSONArray().put(x.sph).put(x.cyl).put(x.axis) }
        prefs(c).edit().putString("auto_pending", JSONObject().put("name", r.name).put("inam", r.inam).put("code", r.code)
            .put("date", r.date).put("od", e(r.od)).put("og", e(r.og)).put("add", r.add).put("stamps", r.stamps)
            .put("u", JSONArray(u.toList())).put("t", System.currentTimeMillis()).toString()).apply()
    }

    private fun loadPending(c: Context): Pair<Rx, Set<String>>? {
        val s = prefs(c).getString("auto_pending", null) ?: return null
        val j = JSONObject(s)
        if (System.currentTimeMillis() - j.optLong("t") > 86_400_000) { clearPending(c); return null }
        val r = Rx(); r.name = j.optString("name"); r.inam = j.optString("inam"); r.code = j.optString("code"); r.date = j.optString("date")
        for ((e, k) in listOf(r.od to "od", r.og to "og")) j.getJSONArray(k).let { e.sph = it.optString(0); e.cyl = it.optString(1); e.axis = it.optString(2) }
        r.add = j.optString("add"); r.stamps = j.optBoolean("stamps", true)
        val u = HashSet<String>(); j.getJSONArray("u").let { for (i in 0 until it.length()) u.add(it.getString(i)) }
        return r to u
    }

    fun hasPending(c: Context) = prefs(c).contains("auto_pending")
    private fun clearPending(c: Context) = prefs(c).edit().remove("auto_pending").apply()
}

/** Watches WhatsApp notifications from the chosen contact. */
class WaListener : NotificationListenerService() {
    private val seen = LinkedHashSet<String>()
    private var unlock: BroadcastReceiver? = null

    override fun onListenerConnected() {
        unlock = object : BroadcastReceiver() { override fun onReceive(c: Context, i: Intent) { Auto.flush(c) } }
        registerReceiver(unlock, IntentFilter(Intent.ACTION_USER_PRESENT))
    }

    override fun onListenerDisconnected() { unlock?.let { try { unregisterReceiver(it) } catch (_: Exception) {} }; unlock = null }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName != Auto.WA && sbn.packageName != Auto.WAB) return
        if (!Auto.on(this)) return
        val n = sbn.notification; val x = n.extras
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        if (x.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION)) return
        val title = (x.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE) ?: x.getCharSequence(Notification.EXTRA_TITLE))?.toString() ?: return
        if (!Auto.isFriendTitle(this, title)) return
        n.actions?.firstOrNull { a -> a.remoteInputs?.isNotEmpty() == true }?.let { Auto.replyAction = it }
        Auto.prefs(this).edit().putString("auto_pkg", sbn.packageName).apply()
        // newest messages of this notification (MessagingStyle), each handled once
        val msgs = ArrayList<Pair<Long, String>>()
        x.getParcelableArray(Notification.EXTRA_MESSAGES)?.forEach { b ->
            (b as? Bundle)?.let { msgs.add(it.getLong("time") to (it.getCharSequence("text")?.toString() ?: "")) }
        }
        if (msgs.isEmpty()) msgs.add(sbn.postTime to (x.getCharSequence(Notification.EXTRA_TEXT)?.toString() ?: ""))
        for ((t, text) in msgs) {
            val k = "$t|$text"
            if (!seen.add(k)) continue
            if (System.currentTimeMillis() - t > 10 * 60_000) continue // old messages re-shown by WhatsApp
            while (seen.size > 300) seen.remove(seen.first())
            if (text.contains("📷") || text.contains("🖼")) {
                Auto.log(this, "📩 صورة من $title"); Auto.onPhoto(this, t, text)
            } else if (Auto.hasPending(this) && text.isNotBlank()) Auto.onText(this, text)
        }
    }
}

/** Presses WhatsApp's Send button for the invoice the app just opened (only within 25 s of opening it). */
class WaSender : AccessibilityService() {
    override fun onAccessibilityEvent(e: AccessibilityEvent?) {
        if (System.currentTimeMillis() > Auto.sendUntil) return
        val pkg = e?.packageName?.toString() ?: return
        if (pkg != Auto.WA && pkg != Auto.WAB) return
        val root = rootInActiveWindow ?: return
        val ids = listOf("$pkg:id/send", "$pkg:id/send_media_btn", "$pkg:id/send_btn")
        var btn: AccessibilityNodeInfo? = ids.firstNotNullOfOrNull { root.findAccessibilityNodeInfosByViewId(it).firstOrNull { n -> n.isVisibleToUser } }
        if (btn == null) btn = listOf("إرسال", "Send", "Envoyer").firstNotNullOfOrNull { t ->
            root.findAccessibilityNodeInfosByText(t).firstOrNull { n -> n.isVisibleToUser && (n.isClickable || n.parent?.isClickable == true) && n.text?.toString()?.trim()?.length?.let { it <= 8 } != false }
        }
        val b = btn ?: return
        val target = if (b.isClickable) b else b.parent
        if (target?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) {
            Auto.sendUntil = 0
            Handler(Looper.getMainLooper()).postDelayed({ performGlobalAction(GLOBAL_ACTION_HOME) }, 1500)
            Auto.log(this, "✔️ أُرسلت الفاتورة")
        }
    }
    override fun onInterrupt() {}
}
