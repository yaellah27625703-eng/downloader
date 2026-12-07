package com.vadila.lenscount

import android.app.Activity
import android.content.Intent
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.media.ExifInterface
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.*
import androidx.core.content.FileProvider
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

class MainActivity : Activity() {

    private val bg = 0xFF0F1715.toInt()
    private val card = 0xFF1A2623.toInt()
    private val mint = 0xFF8FE3C0.toInt()
    private val ink = 0xFF0E1A17.toInt()
    private val soft = 0xFF9DB0AA.toInt()

    private lateinit var view: CountView
    private lateinit var bigNum: TextView
    private lateinit var subTxt: TextView
    private lateinit var confTxt: TextView
    private lateinit var totalTxt: TextView
    private lateinit var busy: ProgressBar
    private lateinit var pairBox: CheckBox
    private lateinit var resLabel: TextView
    private lateinit var modeLens: TextView
    private lateinit var modeFrames: TextView
    private lateinit var flipBtn: View
    private lateinit var netCard: View
    /** counting eyeglass frames on display boards instead of lens envelopes */
    private var frames = false
    private var rgb: IntArray? = null

    private val work = Executors.newSingleThreadExecutor()
    private val net = Executors.newSingleThreadExecutor()
    private var localRes: CountResult? = null
    private var ai: AiResult? = null
    private lateinit var chips: LinearLayout
    private lateinit var chipAi: TextView
    private lateinit var chipLocal: TextView
    private lateinit var keyTxt: TextView
    private lateinit var onlineBox: CheckBox
    private val ui = Handler(Looper.getMainLooper())
    private var gray: FloatArray? = null
    private var gw = 0
    private var gh = 0
    /** display pixels per working pixel */
    private var k = 1f
    private var roi: Box? = null
    private var shotUri: Uri? = null
    /** photos still to take in the 3-photo count, and those taken */
    private var multiLeft = 0
    private val multiUris = ArrayList<Uri>()
    /** lines added under the confidence: photo clarity, the 3-photo vote */
    private var blurNote = ""
    private var multiNote = ""
    private var multiAgree = false
    private var job = 0
    private var manual = false
    private var lastConf = 0f
    private val prefs by lazy { getSharedPreferences("lens", MODE_PRIVATE) }

    private fun dp(v: Float) = (v * resources.displayMetrics.density).roundToInt()

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        shotUri = state?.getParcelable("shot")
        window.statusBarColor = bg
        window.navigationBarColor = bg

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(16f), dp(14f), dp(16f), dp(24f))
        }

        // header
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(TextView(this).apply {
            text = "◉"; textSize = 24f; setTextColor(ink); gravity = Gravity.CENTER
            background = round(mint, 14f)
        }, LinearLayout.LayoutParams(dp(52f), dp(52f)))
        val titles = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12f), 0, dp(12f), 0) }
        titles.addView(text("الفضيلة | عدّاد العدسات والإطارات", 19f, Color.WHITE, bold = true))
        titles.addView(text("عدّ ذكي بالتصوير • سريع • يعمل دون إنترنت", 13f, soft))
        head.addView(titles)
        col.addView(head)
        frames = prefs.getBoolean("frames", false)
        val modes = row(
            button("🔍  أغلفة العدسات") { setMode(false) },
            button("👓  الإطارات") { setMode(true) }
        )
        modeLens = modes.getChildAt(0) as TextView
        modeFrames = modes.getChildAt(1) as TextView
        col.addView(modes, lp(top = 12f))

        // result card
        val res = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            background = round(card, 18f); setPadding(dp(12f), dp(14f), dp(12f), dp(14f))
        }
        resLabel = text("عدد الأغلفة (العدسات)", 14f, soft).apply { gravity = Gravity.CENTER }
        res.addView(resLabel)
        bigNum = text("—", 60f, mint, bold = true).apply { gravity = Gravity.CENTER }
        res.addView(bigNum)
        subTxt = text("صوّر الكرتون كاملًا من الأعلى: تُعدّ الأغلفة الواقفة والمائلة معًا", 14f, Color.WHITE).apply { gravity = Gravity.CENTER }
        res.addView(subTxt)
        confTxt = text("", 13f, soft).apply { gravity = Gravity.CENTER; setPadding(0, dp(4f), 0, 0) }
        res.addView(confTxt)
        chips = row(
            button("🌐 الذكي") { ai?.let { showAi(it) } },
            button("📐 المحلي") { localRes?.let { show(it, local = true) } }
        ).apply { visibility = View.GONE }
        chipAi = chips.getChildAt(0) as TextView
        chipLocal = chips.getChildAt(1) as TextView
        res.addView(chips, lp(top = 10f))
        col.addView(res, lp(top = 14f))

        // actions
        col.addView(row(
            button("📷  تصوير", primary = true) { multiLeft = 0; multiUris.clear(); takePhoto() },
            button("🖼️  اختيار صورة") { pickImage() }
        ), lp(top = 12f))
        col.addView(button("📸  عدّ أدق بثلاث صور للمكان نفسه") {
            multiUris.clear(); multiLeft = 3
            toast("الصورة 1 من 3")
            takePhoto()
        }, lp(top = 8f))

        // photo
        val frame = FrameLayout(this).apply { background = round(card, 18f); setPadding(dp(6f), dp(6f), dp(6f), dp(6f)) }
        view = CountView(this)
        frame.addView(view, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        busy = ProgressBar(this).apply { visibility = View.GONE; isIndeterminate = true }
        frame.addView(busy, FrameLayout.LayoutParams(dp(48f), dp(48f), Gravity.CENTER))
        col.addView(frame, lp(top = 12f))
        col.addView(text("• اسحب بإصبعك مستطيلًا حول ما تريد عدّه فقط لدقة أكبر\n• المس رقمًا لحذفه، أو المس غلافًا/إطارًا بلا رقم لإضافته\n• بإصبعين: تكبير الصورة للتحقق", 13f, soft).apply { setLineSpacing(0f, 1.25f) }, lp(top = 8f))

        val tools = row(
            button("↻  تبديل الاتجاه") { recount(flip = true) },
            button("🔄  أعد العدّ") { roi = null; view.resetZoom(); recount(); startAi(force = true) }
        )
        flipBtn = tools.getChildAt(0)
        col.addView(tools, lp(top = 10f))
        col.addView(row(
            button("🔍  الحجم الأصلي") { view.resetZoom() },
            button("📤  مشاركة النتيجة") { shareResult() }
        ), lp(top = 8f))

        // running total for a stock count across several cartons
        val tot = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; background = round(card, 18f); setPadding(dp(14f), dp(12f), dp(14f), dp(12f))
        }
        totalTxt = text("", 16f, Color.WHITE, bold = true)
        tot.addView(totalTxt)
        pairBox = CheckBox(this).apply {
            text = "كل غلاف يحتوي زوجًا كاملًا (عدستين)"
            setTextColor(soft); textSize = 13f
            buttonTintList = android.content.res.ColorStateList.valueOf(mint)
            isChecked = prefs.getBoolean("pairPerPacket", false)
            setOnCheckedChangeListener { _, v -> prefs.edit().putBoolean("pairPerPacket", v).apply(); showCount(); showTotal() }
        }
        tot.addView(pairBox, lp(top = 4f))
        tot.addView(row(
            button("➕  أضف للمجموع", primary = true) { addToTotal() },
            button("تصفير المجموع") { prefs.edit().putInt(tk(), 0).putInt(ck(), 0).apply(); showTotal() }
        ), lp(top = 6f))
        col.addView(tot, lp(top = 14f))

        // online counting settings
        netCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; background = round(card, 18f); setPadding(dp(14f), dp(12f), dp(14f), dp(12f))
        }
        onlineBox = CheckBox(this).apply {
            text = "تحقّق إضافي عبر الإنترنت (اختياري)"
            setTextColor(Color.WHITE); textSize = 15f
            buttonTintList = android.content.res.ColorStateList.valueOf(mint)
            isChecked = prefs.getBoolean("online2", false)
            setOnCheckedChangeListener { _, v -> prefs.edit().putBoolean("online2", v).apply(); if (v) startAi() }
        }
        (netCard as LinearLayout).addView(onlineBox)
        keyTxt = text("", 13f, soft).apply { setLineSpacing(0f, 1.2f) }
        (netCard as LinearLayout).addView(keyTxt, lp(top = 4f))
        (netCard as LinearLayout).addView(row(
            button("🔑  مفتاح Gemini") { keyDialog("geminiKey", "مفتاح Gemini المجاني",
                "بالمفتاح يعدّ Gemini Pro وGemini Flash الأغلفة كلٌّ على حدة، ويُعتمد العدد الذي يتفقان عليه. احصل عليه مجانًا من Google AI Studio ثم الصقه هنا.", "AIza") },
            button("🔑  مفتاح Claude") { keyDialog("claudeKey", "مفتاح Claude API (اختياري)",
                "يضيف Claude قارئًا ثالثًا قويًا. يحتاج مفتاحًا مدفوعًا من console.anthropic.com (منفصل عن اشتراك Claude).", "sk-ant-") }
        ), lp(top = 8f))
        (netCard as LinearLayout).addView(row(
            button("🌐  عدّ ذكي الآن") { startAi(force = true) },
            button("احصل على مفتاح مجاني") {
                try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://aistudio.google.com/apikey"))) } catch (e: Exception) { toast("تعذّر فتح المتصفح") }
            }
        ), lp(top = 8f))
        col.addView(netCard, lp(top = 14f))
        showKey()

        setContentView(ScrollView(this).apply { setBackgroundColor(bg); isFillViewport = true; addView(col) })

        view.onRegion = { r -> roi = Box((r.left / k).toInt(), (r.top / k).toInt(), (r.right / k).toInt() + 1, (r.bottom / k).toInt() + 1); recount() }
        view.onEdit = { manual = true; showCount() }
        applyMode()

        if (intent?.action == Intent.ACTION_SEND) {
            (intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))?.let { load(it) }
        }
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        shotUri?.let { out.putParcelable("shot", it) }
    }

    // ---------- picture in ----------

    private fun takePhoto() {
        val dir = File(cacheDir, "shots").apply { mkdirs() }
        if (multiUris.isEmpty()) dir.listFiles()?.forEach { it.delete() }
        val f = File(dir, "shot_${System.currentTimeMillis()}.jpg")
        val uri = FileProvider.getUriForFile(this, "$packageName.files", f)
        shotUri = uri
        val i = Intent(MediaStore.ACTION_IMAGE_CAPTURE).putExtra(MediaStore.EXTRA_OUTPUT, uri)
            .addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try { startActivityForResult(i, 1) } catch (e: Exception) { toast("لا يوجد تطبيق كاميرا على الهاتف") }
    }

    private fun pickImage() {
        val i = Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE)
            .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        try { startActivityForResult(Intent.createChooser(i, "اختر صورة الكرتون (أو عدة صور للكرتون نفسه)"), 2) } catch (e: Exception) { toast("تعذّر فتح المعرض") }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(req: Int, code: Int, data: Intent?) {
        super.onActivityResult(req, code, data)
        if (req == 1 && multiLeft > 0) {
            if (code == RESULT_OK) shotUri?.let { multiUris += it }
            multiLeft = if (code == RESULT_OK) multiLeft - 1 else 0
            if (multiLeft > 0) { toast("الصورة ${multiUris.size + 1} من 3 — الكرتون نفسه"); takePhoto(); return }
            val got = ArrayList(multiUris)
            multiUris.clear()
            when {
                got.size >= 2 -> processMulti(got)
                got.size == 1 -> load(got[0])
            }
            return
        }
        if (code != RESULT_OK) return
        when (req) {
            1 -> shotUri?.let { load(it) }
            2 -> {
                val clip = data?.clipData
                if (clip != null && clip.itemCount >= 2) processMulti((0 until min(5, clip.itemCount)).map { clip.getItemAt(it).uri })
                else (data?.data ?: clip?.getItemAt(0)?.uri)?.let { load(it) }
            }
        }
    }

    private fun load(uri: Uri) {
        val my = ++job
        busy.visibility = View.VISIBLE
        bigNum.text = "…"; subTxt.text = "جارٍ العدّ…"; confTxt.text = ""
        work.execute {
            val b = try { decode(uri) } catch (e: Throwable) { null }
            if (b == null) { ui.post { if (my == job) { busy.visibility = View.GONE; bigNum.text = "—"; subTxt.text = "تعذّر فتح الصورة" } }; return@execute }
            val shot = prepare(b)
            val r = countOn(shot.g, shot.px, shot.w, shot.h, null, 0)
            ui.post {
                if (my != job) return@post
                useShot(shot)
                multiNote = ""; multiAgree = false
                show(r, local = true)
                startAi()
            }
        }
    }

    private fun decode(uri: Uri): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o) }
        if (o.outWidth <= 0) return null
        var s = 1
        while (max(o.outWidth, o.outHeight) / (s * 2) >= 1800) s *= 2
        var b = contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = s })
        } ?: return null
        val rot = try {
            contentResolver.openInputStream(uri)?.use {
                when (ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270
                    else -> 0
                }
            } ?: 0
        } catch (e: Exception) { 0 }
        if (rot != 0) b = Bitmap.createBitmap(b, 0, 0, b.width, b.height, Matrix().apply { postRotate(rot.toFloat()) }, true)
        val m = max(b.width, b.height)
        if (m > 2000) b = Bitmap.createScaledBitmap(b, b.width * 2000 / m, b.height * 2000 / m, true)
        return b
    }

    /** A photo ready for counting: shown bitmap, gray working copy (at most 1200 px) and its clarity. */
    private class Shot(val bmp: Bitmap, val g: FloatArray, val px: IntArray, val w: Int, val h: Int, val k: Float, val sharp: Float)

    private fun prepare(b: Bitmap): Shot {
        val sc = min(1f, 1200f / max(b.width, b.height))
        val ww = max(1, (b.width * sc).roundToInt()); val hh = max(1, (b.height * sc).roundToInt())
        val small = if (sc < 1f) Bitmap.createScaledBitmap(b, ww, hh, true) else b
        val px = IntArray(ww * hh)
        small.getPixels(px, 0, ww, 0, 0, ww, hh)
        val g = FloatArray(ww * hh) {
            val c = px[it]
            0.299f * ((c shr 16) and 255) + 0.587f * ((c shr 8) and 255) + 0.114f * (c and 255)
        }
        val sharp = try { LensCounter.sharpness(g, ww, hh) } catch (e: Throwable) { 4f }
        return Shot(b, g, px, ww, hh, b.width / ww.toFloat(), sharp)
    }

    private fun useShot(s: Shot) {
        gray = s.g; rgb = s.px; gw = s.w; gh = s.h; k = s.k; roi = null
        view.bitmap = s.bmp
        ai = null; chips.visibility = View.GONE
        blurNote = when {
            s.sharp < 1.9f -> "\n📷 الصورة غير واضحة (مهتزة أو خارج التركيز): أعد التصوير بثبات وإضاءة جيدة، أو استعمل «عدّ أدق بثلاث صور»"
            s.sharp < 2.6f -> "\n📷 وضوح الصورة متوسط: للتأكد استعمل «عدّ أدق بثلاث صور»"
            else -> ""
        }
    }

    /** Several photos of the same carton: each is counted, the number most of them give wins. */
    private fun processMulti(uris: List<Uri>) {
        val my = ++job
        busy.visibility = View.VISIBLE
        bigNum.text = "…"; subTxt.text = "جارٍ عدّ ${uris.size} صور…"; confTxt.text = ""
        work.execute {
            val shots = uris.mapNotNull { u -> try { decode(u)?.let { prepare(it) } } catch (e: Throwable) { null } }
            if (shots.isEmpty()) { ui.post { if (my == job) { busy.visibility = View.GONE; bigNum.text = "—"; subTxt.text = "تعذّر فتح الصور" } }; return@execute }
            val res = shots.map { s -> s to countOn(s.g, s.px, s.w, s.h, null, 0) }
            fun weight(s: Shot, r: CountResult) = r.quality * min(1f, s.sharp / 3f) + 1e-4f
            val votes = res.filter { (it.second?.count ?: 0) > 0 }
            val win = votes.groupBy { it.second!!.count }.maxByOrNull { (_, v) -> v.sumOf { (s, r) -> weight(s, r!!).toDouble() } }
            val best = win?.value?.maxByOrNull { (s, r) -> weight(s, r!!) } ?: res.maxByOrNull { it.first.sharp }!!
            val list = res.joinToString("، ") { it.second?.count?.toString() ?: "—" }
            val agree = win != null && win.value.size >= 2
            ui.post {
                if (my != job) return@post
                useShot(best.first)
                multiAgree = agree
                multiNote = "\n📸 ${shots.size} صور: $list ← المعتمد ${win?.key ?: "—"}" +
                    if (agree) " (اتفقت ${win!!.value.size} صور) ✅" else " ⚠️ كل صورة أعطت عددًا مختلفًا، راجع الأرقام"
                show(best.second, local = true)
                startAi()
            }
        }
    }

    // ---------- counting ----------

    private fun recount(flip: Boolean = false) {
        val g = gray ?: run { toast("صوّر أولًا"); return }
        val px = rgb ?: return
        val mode = if (flip) (if (view.vertical) 2 else 1) else 0
        val box = roi
        val my = ++job
        busy.visibility = View.VISIBLE
        work.execute {
            val r = countOn(g, px, gw, gh, box, mode)
            ui.post { if (my == job) show(r, local = true) }
        }
    }

    /** The on-phone count in the current mode; [box] limits it to the region the user drew. */
    private fun countOn(g: FloatArray, px: IntArray, w: Int, h: Int, box: Box?, mode: Int): CountResult? = try {
        if (!frames) LensCounter.count(g, w, h, box, mode)
        else {
            val full = FrameCounter.count(px, w, h)
            val b = box?.clip(w, h)
            if (b == null) full
            else {
                val inside = full?.points?.filter { it[0] >= b.l && it[0] < b.r && it[1] >= b.t && it[1] < b.b }.orEmpty()
                if (inside.isNotEmpty()) CountResult(inside.size, inside, emptyList(), b, true, full!!.period, full.confidence)
                else if (b.w < 60 || b.h < 60) null
                else {
                    val sub = IntArray(b.w * b.h) { px[(b.t + it / b.w) * w + b.l + it % b.w] }
                    FrameCounter.count(sub, b.w, b.h)?.let { r ->
                        CountResult(r.count, r.points.map { floatArrayOf(it[0] + b.l, it[1] + b.t) }, emptyList(), b, true, r.period, r.confidence)
                    }
                }
            }
        }
    } catch (e: Throwable) { null }

    private fun setMode(f: Boolean) {
        if (f == frames) return
        frames = f
        prefs.edit().putBoolean("frames", f).apply()
        applyMode()
        if (gray != null) { roi = null; view.resetZoom(); ai = null; chips.visibility = View.GONE; recount() }
    }

    private fun applyMode() {
        modeLens.background = round(if (!frames) mint else 0xFF2C3B37.toInt(), 16f)
        modeLens.setTextColor(if (!frames) ink else Color.WHITE)
        modeFrames.background = round(if (frames) mint else 0xFF2C3B37.toInt(), 16f)
        modeFrames.setTextColor(if (frames) ink else Color.WHITE)
        resLabel.text = if (frames) "عدد الإطارات" else "عدد الأغلفة (العدسات)"
        val hide = if (frames) View.GONE else View.VISIBLE
        flipBtn.visibility = hide; pairBox.visibility = hide; netCard.visibility = hide
        view.grid = frames
        if (gray == null) subTxt.text = if (frames) "صوّر لوحة العرض كاملة من الأمام: يُعدّ كل إطار معلّق"
            else "صوّر الكرتون كاملًا من الأعلى: تُعدّ الأغلفة الواقفة والمائلة معًا"
        showTotal()
    }

    private fun tk() = if (frames) "total_f" else "total"
    private fun ck() = if (frames) "cartons_f" else "cartons"

    private fun show(r: CountResult?, local: Boolean) {
        busy.visibility = View.GONE
        manual = false
        if (local) localRes = r
        showingAi = false
        if (chips.visibility == View.VISIBLE) chipLocal.text = "📐 المحلي: ${r?.count ?: 0}"
        view.points.clear()
        if (r == null) {
            view.seps = emptyList(); view.box = null
            lastConf = 0f
            view.invalidate()
            bigNum.text = "0"
            subTxt.text = if (frames) "لم أجد إطارات واضحة" else "لم أجد صفًا واضحًا من الأغلفة"
            confTxt.text = if (frames) "اسحب مستطيلًا حول الإطارات، أو المس كل إطار لعدّه يدويًا" else "اسحب مستطيلًا حول صف الأغلفة، أو المس كل غلاف لعدّه يدويًا"
            confTxt.setTextColor(0xFFFFB74D.toInt())
            return
        }
        fill(r)
        view.invalidate()
        lastConf = r.confidence
        showCount()
    }

    private fun fill(r: CountResult) {
        view.points.clear()
        for (p in r.points) view.points += PointF(p[0] * k, p[1] * k)
        view.seps = r.seps.map { floatArrayOf(it[0] * k, it[1] * k, it[2] * k, it[3] * k) }
        view.box = RectF(r.box.l * k, r.box.t * k, r.box.r * k, r.box.b * k)
        view.vertical = r.vertical
        view.pitch = r.period * k
        view.sortPoints()
    }

    private var showingAi = false
    private var aiJob = 0

    // ---------- online counting ----------

    private fun startAi(force: Boolean = false) {
        val bm = view.bitmap ?: return
        if (!onlineBox.isChecked || frames) return
        if (ai != null && !force) return
        val my = job
        val mine = ++aiJob
        val gKey = prefs.getString("geminiKey", "") ?: ""
        val cKey = prefs.getString("claudeKey", "") ?: ""
        val loc = if (manual) 0 else (localRes?.count ?: 0)
        val locW = when { multiAgree -> 2.5f; lastConf >= 0.45f -> 1.5f; lastConf >= 0.28f -> 1.0f; else -> 0.6f }
        val store = object : AiCounter.Store {
            override fun get(k: String) = prefs.getString(k, "") ?: ""
            override fun put(k: String, v: String) { prefs.edit().putString(k, v).apply() }
        }
        if (!showingAi) { confTxt.text = "🌐 جارٍ العدّ الذكي عبر الإنترنت…"; confTxt.setTextColor(soft) }
        net.execute {
            val res = try {
                AiCounter.run(bm, gKey, cKey, store, loc, locW) { msg ->
                    ui.post { if (my == job && mine == aiJob && !showingAi) { confTxt.text = "🌐 $msg"; confTxt.setTextColor(soft) } }
                }
            } catch (e: AiException) { ui.post { if (my == job && mine == aiJob) aiFailed(e.message ?: "") }; return@execute
            } catch (e: Throwable) { ui.post { if (my == job && mine == aiJob) aiFailed("تعذّر العدّ الذكي") }; return@execute }
            // independent check: the on-phone counter, inside the box the online reading found
            val g = gray
            val check = if (g != null && res.box != null) {
                val bx = res.box
                try {
                    LensCounter.count(g, gw, gh, Box((bx.left / k).toInt(), (bx.top / k).toInt(), (bx.right / k).toInt() + 1, (bx.bottom / k).toInt() + 1), 0)
                } catch (e: Throwable) { null }
            } else null
            ui.post {
                if (my != job || mine != aiJob) return@post
                if (res.count <= 0) { aiFailed("لم يجد الذكاء الاصطناعي أغلفة في الصورة"); return@post }
                ai = res
                if (check != null && !manual) localRes = check
                showAi(res)
            }
        }
    }

    private fun aiFailed(msg: String) {
        if (showingAi) return
        confTxt.text = "🌐 $msg — المعروض هو العدّ المحلي"
        confTxt.setTextColor(0xFFFFB74D.toInt())
    }

    private fun showAi(r: AiResult) {
        manual = false
        showingAi = true
        view.points.clear()
        for (p in r.points) view.points += PointF(p[0], p[1])
        val xs = r.points.map { it[0] }; val ys = r.points.map { it[1] }
        val stacked = r.points.size > 1 && (ys.max() - ys.min()) > (xs.max() - xs.min())
        view.vertical = !stacked
        view.sortPoints()
        val gaps = (1 until view.points.size).map {
            val a = view.points[it - 1]; val b = view.points[it]
            kotlin.math.hypot(a.x - b.x, a.y - b.y)
        }.sorted()
        if (gaps.isNotEmpty()) view.pitch = gaps[gaps.size / 2]
        view.seps = emptyList()
        view.box = r.box
        view.invalidate()
        showCount()
        val loc = localRes?.count
        chips.visibility = View.VISIBLE
        chipAi.text = "🌐 الذكي: ${r.count}"
        chipLocal.text = "📐 المحلي: ${loc ?: "—"}"
        val all = r.readings.joinToString(" • ") { "${it.name}: ${it.count}" }
        val strongKey = !prefs.getString("geminiKey", "").isNullOrBlank() || !prefs.getString("claudeKey", "").isNullOrBlank()
        when {
            r.agree -> { confTxt.text = "✅ تطابقت القراءات القوية على ${r.count}\n$all"; confTxt.setTextColor(mint) }
            !strongKey -> { confTxt.text = "⚠️ $all\nبلا مفتاح الدقة محدودة: أضف مفتاح Gemini المجاني في الأسفل"; confTxt.setTextColor(0xFFFFB74D.toInt()) }
            else -> { confTxt.text = "⚠️ القراءات مختلفة، المعتمد ${r.count} (${r.source})\n$all\nراجع الأرقام وصحّحها باللمس"; confTxt.setTextColor(0xFFFFD54F.toInt()) }
        }
        confTxt.append(multiNote + blurNote)
        // the on-phone count won the vote: show its dots
        val lr = localRes
        if (r.points.isEmpty() && lr != null && lr.count == r.count) { fill(lr); view.invalidate() }
    }

    private fun keyDialog(pref: String, title: String, msg: String, prefix: String) {
        val e = EditText(this).apply {
            hint = "الصق المفتاح هنا (يبدأ بـ $prefix)"
            setText(prefs.getString(pref, ""))
            setSingleLine(); textDirection = View.TEXT_DIRECTION_LTR
        }
        android.app.AlertDialog.Builder(this)
            .setTitle(title).setMessage(msg).setView(e)
            .setPositiveButton("حفظ") { _, _ ->
                prefs.edit().putString(pref, e.text.toString().trim()).putString("gmDay", "").apply()
                showKey(); startAi(force = true)
            }
            .setNeutralButton("حذف") { _, _ -> prefs.edit().remove(pref).apply(); showKey() }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun showKey() {
        val g = !prefs.getString("geminiKey", "").isNullOrBlank()
        val c = !prefs.getString("claudeKey", "").isNullOrBlank()
        keyTxt.text = when {
            g && c -> "✅ Gemini وClaude: ثلاث قراءات مستقلة على الأقل لكل كرتون، ويُعتمد العدد المتفق عليه"
            g -> "✅ Gemini: قراءتان مستقلتان (Pro وFlash) على صورة مكبّرة ومحسّنة، وقراءة حاسمة عند الاختلاف"
            c -> "✅ Claude: قراءة قوية على صورة مكبّرة ومحسّنة. أضف Gemini المجاني لقراءة ثانية"
            else -> "⚠️ بلا مفتاح: نموذج مجاني ضعيف. أضف مفتاح Gemini المجاني لدقة أعلى بكثير."
        }
    }

    private fun packets() = view.points.size

    private fun lenses() = packets() * if (pairBox.isChecked) 2 else 1

    private fun showCount() {
        val n = packets()
        val l = lenses()
        bigNum.text = n.toString()
        subTxt.text = if (frames) "$n إطار" else if (pairBox.isChecked) "$l عدسة • $n زوج" else {
            val pairs = n / 2
            if (n % 2 == 0) "$l عدسة • $pairs زوج" else "$l عدسة • $pairs زوج + عدسة مفردة"
        }
        if (showingAi && !manual) return
        when {
            manual -> { confTxt.text = "✍️ عدد معدَّل يدويًا"; confTxt.setTextColor(mint) }
            multiAgree || (lastConf >= 0.45f && blurNote.isEmpty()) -> { confTxt.text = "✅ ثقة عالية — راجع الأرقام بنظرة سريعة"; confTxt.setTextColor(mint) }
            lastConf >= 0.28f -> { confTxt.text = "⚠️ ثقة متوسطة — كبّر الصورة وتحقق من الطرفين"; confTxt.setTextColor(0xFFFFD54F.toInt()) }
            else -> { confTxt.text = if (frames) "❗ ثقة منخفضة — اسحب مستطيلًا حول الإطارات فقط" else "❗ ثقة منخفضة — اسحب مستطيلًا حول صف الأغلفة فقط"; confTxt.setTextColor(0xFFFFB74D.toInt()) }
        }
        if (!manual) confTxt.append(multiNote + blurNote)
    }

    // ---------- totals & sharing ----------

    private fun addToTotal() {
        if (view.points.isEmpty()) { toast("لا يوجد عدد لإضافته"); return }
        val add = if (frames) packets() else lenses()
        val t = prefs.getInt(tk(), 0) + add
        val c = prefs.getInt(ck(), 0) + 1
        prefs.edit().putInt(tk(), t).putInt(ck(), c).apply()
        showTotal()
        toast("أُضيف $add إلى المجموع")
    }

    private fun showTotal() {
        val t = prefs.getInt(tk(), 0)
        val c = prefs.getInt(ck(), 0)
        totalTxt.text = if (frames) "مجموع الإطارات: $t — من $c صورة" else "المجموع: $t عدسة (${t / 2} زوج) — من $c كرتون"
    }

    private fun shareResult() {
        val title = if (frames) "${packets()} إطار" else "${packets()} غلاف • ${lenses()} عدسة"
        val bm = view.renderResult(title) ?: run { toast("صوّر أولًا"); return }
        work.execute {
            val dir = File(cacheDir, "out").apply { mkdirs() }
            val f = File(dir, "lens_count.jpg")
            f.outputStream().use { bm.compress(Bitmap.CompressFormat.JPEG, 88, it) }
            val uri = FileProvider.getUriForFile(this, "$packageName.files", f)
            ui.post {
                val i = Intent(Intent.ACTION_SEND).setType("image/jpeg").putExtra(Intent.EXTRA_STREAM, uri)
                    .putExtra(Intent.EXTRA_TEXT, "عدّاد الفضيلة: $title").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                startActivity(Intent.createChooser(i, "مشاركة النتيجة"))
            }
        }
    }

    // ---------- small UI helpers ----------

    private fun round(color: Int, r: Float) = GradientDrawable().apply { setColor(color); cornerRadius = dp(r).toFloat() }

    private fun text(s: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = s; textSize = size; setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun button(s: String, primary: Boolean = false, onClick: () -> Unit) = TextView(this).apply {
        text = s; textSize = 15f; gravity = Gravity.CENTER; typeface = Typeface.DEFAULT_BOLD
        setTextColor(if (primary) ink else Color.WHITE)
        background = round(if (primary) mint else 0xFF2C3B37.toInt(), 16f)
        setPadding(dp(8f), dp(14f), dp(8f), dp(14f))
        isClickable = true
        setOnClickListener { onClick() }
    }

    private fun row(a: View, b: View) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        addView(a, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = dp(5f) })
        addView(b, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginStart = dp(5f) })
    }

    private fun lp(top: Float = 0f) = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(top) }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
}
