package com.vadila.factures

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.ExifInterface
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max

class MainActivity : Activity() {

    private val BG = Color.rgb(18, 18, 18)
    private val CARD = Color.rgb(32, 32, 32)
    private val GREEN = Color.rgb(62, 138, 99)
    private val GRAY = Color.rgb(160, 160, 160)
    private val ORANGE = Color.rgb(255, 167, 38)
    private val FIELD = Color.rgb(44, 44, 44)

    private val prefs by lazy { getSharedPreferences("vadila", Context.MODE_PRIVATE) }

    private lateinit var status: TextView
    private lateinit var progress: ProgressBar
    private lateinit var thumb: ImageView
    private lateinit var form: LinearLayout
    private lateinit var preview: ImageView
    private lateinit var previewBar: LinearLayout
    private lateinit var notes: TextView
    private lateinit var total: TextView
    private lateinit var noStamp: CheckBox

    private lateinit var fName: EditText
    private lateinit var fInam: EditText
    private lateinit var fCode: EditText
    private lateinit var fDate: EditText
    private lateinit var odSph: EditText
    private lateinit var odCyl: EditText
    private lateinit var odAxe: EditText
    private lateinit var ogSph: EditText
    private lateinit var ogCyl: EditText
    private lateinit var ogAxe: EditText
    private lateinit var fAdd: EditText
    private lateinit var fLens: EditText
    private lateinit var fFrame: EditText

    private var lensTouched = false
    private var settingPrice = false
    private var lastFile: File? = null
    private var busy = false

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    // ------------------------------------------------------------------ UI

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = BG
        window.navigationBarColor = BG

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(32))
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        val scroll = ScrollView(this).apply { setBackgroundColor(BG); isFillViewport = true; addView(root) }
        setContentView(scroll)

        // header
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val titles = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titles.addView(tv("EL VADILA OPTIQUE", 24f, Color.WHITE, true))
        titles.addView(tv("منظومة الفضيلة للنظارات", 15f, GRAY))
        head.addView(titles, LinearLayout.LayoutParams(0, -2, 1f))
        head.addView(Button(this).apply {
            text = "⚙"; textSize = 22f; setTextColor(Color.WHITE)
            background = round(CARD, 30)
            setOnClickListener { settings() }
        }, LinearLayout.LayoutParams(dp(52), dp(52)))
        root.addView(head)

        root.addView(bigButton("📷   تصوير وصفة المريض", GREEN) { camera() }, lp(top = 18, h = 88))
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(smallButton("🖼  من المعرض") { pick() }, LinearLayout.LayoutParams(0, dp(50), 1f).apply { marginEnd = dp(8) })
        row.addView(smallButton("✍  إدخال يدوي") { showForm(Rx()) }, LinearLayout.LayoutParams(0, dp(50), 1f))
        root.addView(row, lp(top = 10))

        progress = ProgressBar(this).apply { isIndeterminate = true; visibility = View.GONE }
        root.addView(progress, lp(top = 14, h = 40))
        status = tv("", 15f, GRAY).apply { gravity = Gravity.CENTER }
        root.addView(status, lp(top = 6))

        thumb = ImageView(this).apply {
            adjustViewBounds = true; visibility = View.GONE
            scaleType = ImageView.ScaleType.FIT_CENTER
            setOnClickListener { openPhoto() }
        }
        root.addView(thumb, LinearLayout.LayoutParams(-1, dp(190)).apply { topMargin = dp(10) })

        form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; visibility = View.GONE
            background = round(CARD, 18); setPadding(dp(14), dp(14), dp(14), dp(14))
        }
        root.addView(form, lp(top = 12))
        buildForm()

        root.addView(tv("الأوامر", 15f, GRAY), lp(top = 18))
        val acts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; background = round(CARD, 18)
            setPadding(dp(6), dp(6), dp(6), dp(6))
        }
        acts.addView(action("📄", "بدون أمر", "إنشاء الفاتورة فقط (للإرسال)") { make(false) })
        acts.addView(divider())
        acts.addView(action("🖨", "الحاسوب", "إنشاء الفاتورة وطباعتها على HP بحجم A5") { make(true) })
        acts.addView(divider())
        acts.addView(action("💳", "البطاقة", "إنشاء بطاقة العدسات وطباعتها على Gudecard") { card() })
        root.addView(acts, lp(top = 6))

        preview = ImageView(this).apply { adjustViewBounds = true; visibility = View.GONE; setBackgroundColor(Color.WHITE) }
        root.addView(preview, lp(top = 16))
        previewBar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; visibility = View.GONE }
        previewBar.addView(smallButton("📤  مشاركة") { share() }, LinearLayout.LayoutParams(0, dp(52), 1f).apply { marginEnd = dp(8) })
        previewBar.addView(smallButton("🖨  الحاسوب") { lastFile?.let { f -> sendToPc(f, if (f.name.endsWith(".png")) "carte" else "facture") } },
            LinearLayout.LayoutParams(0, dp(52), 1f))
        root.addView(previewBar, lp(top = 8))

        handleShare(intent)
        autoPair()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleShare(intent)
    }

    private fun lp(top: Int = 0, h: Int = -2) =
        LinearLayout.LayoutParams(-1, if (h > 0) dp(h) else -2).apply { topMargin = dp(top) }

    private fun round(color: Int, r: Int, stroke: Int = 0) = GradientDrawable().apply {
        setColor(color); cornerRadius = dp(r).toFloat()
        if (stroke != 0) setStroke(dp(1), stroke)
    }

    private fun tv(s: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = s; textSize = size; setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun bigButton(s: String, color: Int, on: () -> Unit) = Button(this).apply {
        text = s; textSize = 20f; setTextColor(Color.WHITE); isAllCaps = false
        background = round(color, 22); setOnClickListener { on() }
    }

    private fun smallButton(s: String, on: () -> Unit) = Button(this).apply {
        text = s; textSize = 15f; setTextColor(Color.WHITE); isAllCaps = false
        background = round(CARD, 14, Color.rgb(70, 70, 70)); setOnClickListener { on() }
    }

    private fun divider() = View(this).apply {
        setBackgroundColor(Color.rgb(55, 55, 55))
        layoutParams = LinearLayout.LayoutParams(-1, dp(1)).apply { marginStart = dp(12); marginEnd = dp(12) }
    }

    private fun action(icon: String, title: String, sub: String, on: () -> Unit): View {
        val l = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(14), dp(12), dp(14))
            isClickable = true
            background = android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(Color.rgb(70, 70, 70)), null, round(Color.WHITE, 14))
            setOnClickListener { on() }
        }
        l.addView(tv(icon, 26f, Color.WHITE), LinearLayout.LayoutParams(dp(48), -2))
        val t = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        t.addView(tv(title, 20f, Color.WHITE, true))
        t.addView(tv(sub, 14f, GRAY))
        l.addView(t, LinearLayout.LayoutParams(0, -2, 1f))
        return l
    }

    private fun field(hint: String, ltr: Boolean = true, number: Boolean = false) = EditText(this).apply {
        this.hint = hint; textSize = 17f; setTextColor(Color.WHITE); setHintTextColor(Color.rgb(110, 110, 110))
        background = round(FIELD, 10); setPadding(dp(10), dp(8), dp(10), dp(8)); isSingleLine = true
        if (ltr) { textDirection = View.TEXT_DIRECTION_LTR; layoutDirection = View.LAYOUT_DIRECTION_LTR }
        gravity = Gravity.CENTER
        inputType = if (number) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
    }

    private fun labeled(label: String, f: EditText): LinearLayout {
        val l = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        l.addView(tv(label, 15f, GRAY), LinearLayout.LayoutParams(dp(96), -2))
        l.addView(f, LinearLayout.LayoutParams(0, dp(48), 1f))
        l.layoutParams = lp(top = 8)
        return l
    }

    private fun buildForm() {
        fName = field("NOM", ltr = true)
        fInam = field("INAM", number = true)
        fCode = field("000000/2026", number = true)
        fDate = field("DD.MM.YYYY", number = true)
        form.addView(labeled("الاسم", fName))
        form.addView(labeled("INAM", fInam))
        form.addView(labeled("رمز الورقة", fCode))
        form.addView(labeled("التاريخ", fDate))

        odSph = field("Sph", number = true); odCyl = field("Cyl", number = true); odAxe = field("Axe", number = true)
        ogSph = field("Sph", number = true); ogCyl = field("Cyl", number = true); ogAxe = field("Axe", number = true)
        fAdd = field("Add", number = true)

        val table = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; layoutDirection = View.LAYOUT_DIRECTION_LTR }
        fun row(label: String, a: View?, b: View?, c: View?): LinearLayout {
            val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            r.addView(tv(label, 16f, Color.WHITE, true).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(dp(46), -2))
            for (v in listOf(a, b, c)) {
                val p = LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginStart = dp(4) }
                r.addView(v ?: View(this), p)
            }
            r.layoutParams = lp(top = 6)
            return r
        }
        fun head(s: String) = tv(s, 14f, GRAY).apply { gravity = Gravity.CENTER }
        table.addView(row("", head("Sphère"), head("Cylindre"), head("Axe")).apply { layoutParams = lp(top = 14) })
        table.addView(row("OD", odSph, odCyl, odAxe))
        table.addView(row("OG", ogSph, ogCyl, ogAxe))
        table.addView(row("Add", fAdd, null, null))
        form.addView(table)

        fLens = field("2000", number = true).apply { inputType = InputType.TYPE_CLASS_NUMBER }
        fFrame = field("1000", number = true).apply { inputType = InputType.TYPE_CLASS_NUMBER }
        form.addView(labeled("العدسات", fLens).apply { (layoutParams as ViewGroup.MarginLayoutParams).topMargin = dp(14) })
        form.addView(labeled("الإطار", fFrame))
        total = tv("", 20f, Color.WHITE, true).apply { gravity = Gravity.CENTER }
        form.addView(total, lp(top = 10))

        notes = tv("", 14f, ORANGE)
        form.addView(notes, lp(top = 8))

        noStamp = CheckBox(this).apply {
            text = "بدون ختم وتوقيع"; textSize = 16f; setTextColor(Color.WHITE)
            buttonTintList = android.content.res.ColorStateList.valueOf(GREEN)
        }
        form.addView(noStamp, lp(top = 6))

        fAdd.addTextChangedListener(watch {
            if (!lensTouched) {
                settingPrice = true
                fLens.setText(if ((Fmt.num(fAdd.text.toString()) ?: 0.0) != 0.0) "4000" else "2000")
                settingPrice = false
            }
            updateTotal()
        })
        fLens.addTextChangedListener(watch { if (!settingPrice) lensTouched = true; updateTotal() })
        fFrame.addTextChangedListener(watch { updateTotal() })
    }

    private fun watch(f: () -> Unit) = object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        override fun afterTextChanged(s: Editable?) { f() }
    }

    private fun updateTotal() {
        val t = (fLens.text.toString().toIntOrNull() ?: 0) + (fFrame.text.toString().toIntOrNull() ?: 0)
        total.text = "المجموع: " + Fmt.mru(t)
    }

    private fun showForm(r: Rx) {
        form.visibility = View.VISIBLE
        lensTouched = false
        fName.setText(r.name); fInam.setText(r.inam); fCode.setText(r.code); fDate.setText(r.date)
        odSph.setText(r.od.sph); odCyl.setText(r.od.cyl); odAxe.setText(r.od.axis)
        ogSph.setText(r.og.sph); ogCyl.setText(r.og.cyl); ogAxe.setText(r.og.axis)
        fAdd.setText(r.add)
        settingPrice = true
        fLens.setText(r.lens.toString()); fFrame.setText(r.frame.toString())
        settingPrice = false
        updateTotal()
        val map = mapOf("name" to fName, "inam" to fInam, "code" to fCode, "date" to fDate,
            "od.sph" to odSph, "od.cyl" to odCyl, "od.axis" to odAxe,
            "og.sph" to ogSph, "og.cyl" to ogCyl, "og.axis" to ogAxe, "add" to fAdd)
        for ((k, v) in map) {
            val doubt = r.uncertain.any { it == k || (k.startsWith(it) && it.length >= 2 && !it.contains('.')) }
            v.background = if (doubt) round(FIELD, 10, ORANGE).apply { setStroke(dp(2), ORANGE) } else round(FIELD, 10)
        }
        val n = mutableListOf<String>()
        if (r.uncertain.isNotEmpty()) n.add("⚠ راجع الخانات المؤطّرة بالبرتقالي")
        if (r.note.isNotBlank()) n.add(r.note)
        if (r.extras.isNotBlank()) n.add("في الوصفة: " + r.extras)
        notes.text = n.joinToString("\n")
        notes.visibility = if (n.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun collect(): Rx {
        val r = Rx()
        r.name = fName.text.toString().trim().uppercase()
        r.inam = fInam.text.toString().trim()
        r.code = fCode.text.toString().trim()
        r.date = fDate.text.toString().trim().ifEmpty { Rx.today() }
        r.od.sph = odSph.text.toString(); r.od.cyl = odCyl.text.toString(); r.od.axis = odAxe.text.toString()
        r.og.sph = ogSph.text.toString(); r.og.cyl = ogCyl.text.toString(); r.og.axis = ogAxe.text.toString()
        r.add = fAdd.text.toString()
        r.lens = fLens.text.toString().toIntOrNull() ?: 0
        r.frame = fFrame.text.toString().toIntOrNull() ?: 0
        r.stamps = !noStamp.isChecked
        return r
    }

    private fun busy(on: Boolean, msg: String = "") {
        busy = on
        progress.visibility = if (on) View.VISIBLE else View.GONE
        status.setTextColor(GRAY)
        status.text = msg
    }

    private fun error(msg: String) {
        busy(false)
        status.setTextColor(ORANGE)
        status.text = msg
    }

    private fun ok(msg: String) {
        busy(false)
        status.setTextColor(Color.rgb(102, 187, 106))
        status.text = msg
    }

    // ------------------------------------------------------------------ photo

    private val camFile get() = File(Files.dir(this), "camera.jpg")
    private val photoFile get() = File(Files.dir(this), "photo.jpg")

    private fun camera() {
        if (busy) return
        camFile.delete()
        val u = Files.uri(camFile)
        val i = Intent(MediaStore.ACTION_IMAGE_CAPTURE)
        i.putExtra(MediaStore.EXTRA_OUTPUT, u)
        i.clipData = ClipData.newRawUri("photo", u)
        i.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try { startActivityForResult(i, 1) } catch (e: Exception) { error("لا يوجد تطبيق كاميرا") }
    }

    private fun pick() {
        if (busy) return
        val i = Intent(Intent.ACTION_GET_CONTENT).apply { type = "image/*"; addCategory(Intent.CATEGORY_OPENABLE) }
        startActivityForResult(Intent.createChooser(i, "اختر صورة الوصفة"), 2)
    }

    private fun handleShare(i: Intent?) {
        val d = i?.data
        if (i?.action == Intent.ACTION_VIEW && d?.scheme == "vadila" && d.host == "pair") {
            val k = d.getQueryParameter("k") ?: ""
            if (k.length >= 20) {
                Auto.prefs(this).edit().putString("vkey", k).apply()
                Toast.makeText(this, "✅ رُبط التطبيق بخادم الفضيلة", Toast.LENGTH_LONG).show()
            }
            i.data = null; return
        }
        if (i?.action != Intent.ACTION_SEND) return
        @Suppress("DEPRECATION")
        val u = i.getParcelableExtra<Uri>(Intent.EXTRA_STREAM) ?: return
        i.action = null
        readPhoto(u)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        when (requestCode) {
            1 -> if (camFile.length() > 0) readPhoto(Uri.fromFile(camFile)) else error("لم تُلتقط صورة")
            2 -> data?.data?.let { readPhoto(it) }
        }
    }

    /** Loads the photo upright, at most 1600 px on its long side. */
    private fun load(u: Uri): Bitmap {
        fun open() = if (u.scheme == "file") File(u.path!!).inputStream() else contentResolver.openInputStream(u)!!
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open().use { BitmapFactory.decodeStream(it, null, o) }
        var sample = 1
        while (max(o.outWidth, o.outHeight) / (sample * 2) >= 1600) sample *= 2
        var b = open().use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) }
            ?: throw Exception("تعذّر فتح الصورة")
        val rot = try {
            open().use {
                when (ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1)) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                    else -> 0f
                }
            }
        } catch (e: Exception) { 0f }
        val long = max(b.width, b.height)
        val scale = if (long > 1600) 1600f / long else 1f
        if (rot != 0f || scale != 1f) {
            val m = Matrix(); m.postScale(scale, scale); m.postRotate(rot)
            b = Bitmap.createBitmap(b, 0, 0, b.width, b.height, m, true)
        }
        return b
    }

    private fun readPhoto(u: Uri) {
        val key = prefs.getString("key", "") ?: ""
        busy(true, "جارٍ قراءة الوصفة…")
        preview.visibility = View.GONE; previewBar.visibility = View.GONE
        Thread {
            try {
                val b = load(u)
                FileOutputStream(photoFile).use { b.compress(Bitmap.CompressFormat.JPEG, 92, it) }
                runOnUiThread { thumb.setImageBitmap(b); thumb.visibility = View.VISIBLE }
                val t0 = System.currentTimeMillis()
                val j = if ((prefs.getString("vkey", "") ?: "").isNotBlank()) Auto.serverRead(this, b)
                    else Ai.read(key, prefs.getString("model", "") ?: "", b) { m -> runOnUiThread { status.text = m } }
                val r = Rx(); Ai.fill(r, j)
                val sec = (System.currentTimeMillis() - t0) / 100 / 10.0
                runOnUiThread { showForm(r); ok("✓ قُرئت الوصفة في $sec ث — راجع القيم ثم اختر الأمر") }
            } catch (e: Exception) {
                runOnUiThread { if (form.visibility != View.VISIBLE) showForm(Rx()); error("تعذّرت القراءة: ${e.message}") }
            }
        }.start()
    }

    private fun openPhoto() {
        if (!photoFile.exists()) return
        val i = Intent(Intent.ACTION_VIEW).setDataAndType(Files.uri(photoFile), "image/jpeg")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try { startActivity(i) } catch (e: Exception) { }
    }

    // ------------------------------------------------------------------ outputs

    private fun ready(): Boolean {
        if (busy) return false
        if (form.visibility != View.VISIBLE) { error("صوّر الوصفة أولاً"); return false }
        return true
    }

    private fun make(print: Boolean) {
        if (!ready()) return
        val r = collect()
        busy(true, if (print) "جارٍ إنشاء الفاتورة وإرسالها للطابعة…" else "جارٍ إنشاء الفاتورة…")
        Thread {
            try {
                val f = File(Files.dir(this), "Facture_${r.fileName()}_A5.pdf")
                Invoice.pdf(this, r, f)
                saveDownload(f, "application/pdf")
                val pv = Invoice.preview(f, 1000)
                runOnUiThread { showPreview(f, pv) }
                if (print) {
                    val how = Pc.send(this, "facture", f) { m -> runOnUiThread { status.text = m } }
                    runOnUiThread { done(how, "الفاتورة", "طابعة HP (A5)") }
                } else runOnUiThread { ok("✓ الفاتورة جاهزة — اضغط مشاركة لإرسالها"); share() }
            } catch (e: Exception) {
                runOnUiThread { error((if (print) "لم تصل للحاسوب: " else "خطأ: ") + e.message) }
            }
        }.start()
    }

    private fun card() {
        if (!ready()) return
        val r = collect()
        busy(true, "جارٍ إنشاء البطاقة وطباعتها…")
        Thread {
            try {
                val f = File(Files.dir(this), "Carte_${r.fileName().uppercase()}_8.54x5.47cm.png")
                val bm = Card.png(this, r, f)
                saveDownload(f, "image/png")
                runOnUiThread { showPreview(f, bm) }
                val how = Pc.send(this, "carte", f) { m -> runOnUiThread { status.text = m } }
                runOnUiThread { done(how, "البطاقة", "طابعة Gudecard") }
            } catch (e: Exception) {
                runOnUiThread { error("لم تصل للحاسوب: ${e.message}") }
            }
        }.start()
    }

    private fun done(how: String, what: String, printer: String) = when (how) {
        "wifi" -> ok("✓ أُرسل $what إلى $printer (عبر Wi-Fi المحل)")
        "internet" -> ok("✓ أُرسل $what عبر الإنترنت ووصل الحاسوب — يُطبع الآن على $printer")
        else -> error("أُرسل $what عبر الإنترنت لكن الحاسوب لم يؤكّد الاستلام بعد.\nتأكد أن الحاسوب يعمل ومتصل بالإنترنت؛ سيُطبع فور اتصاله (خلال ساعتين).")
    }

    /** Learns the computer's address and code the first time the phone is on the shop Wi-Fi. */
    private fun autoPair() {
        if (!(prefs.getString("pc_code", "") ?: "").isBlank()) return
        if (Pc.myIp(this) == null) return
        Thread {
            val f = Pc.find(this) ?: return@Thread
            prefs.edit().putString("pc", f.ip).putString("pc_code", f.code).apply()
            runOnUiThread { Toast.makeText(this, "✓ رُبط التطبيق بحاسوب المحل", Toast.LENGTH_SHORT).show() }
        }.start()
    }

    private fun showPreview(f: File, b: Bitmap) {
        lastFile = f
        preview.setImageBitmap(b)
        preview.visibility = View.VISIBLE
        previewBar.visibility = View.VISIBLE
    }

    private fun sendToPc(f: File, type: String) {
        if (busy) return
        busy(true, "جارٍ الإرسال للحاسوب…")
        Thread {
            try {
                val how = Pc.send(this, type, f) { m -> runOnUiThread { status.text = m } }
                runOnUiThread { done(how, "الملف", if (type == "carte") "طابعة Gudecard" else "طابعة HP (A5)") }
            } catch (e: Exception) { runOnUiThread { error("لم يصل للحاسوب: ${e.message}") } }
        }.start()
    }

    private fun share() {
        val f = lastFile ?: return
        val mime = if (f.name.endsWith(".png")) "image/png" else "application/pdf"
        val u = Files.uri(f)
        val i = Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, u)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        i.clipData = ClipData.newRawUri(f.name, u)
        startActivity(Intent.createChooser(i, f.name))
    }

    /** Keeps a copy in Download/ElVadila. */
    private fun saveDownload(f: File, mime: String) {
        try {
            val v = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, f.name)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/ElVadila")
            }
            val u = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v) ?: return
            contentResolver.openOutputStream(u)?.use { o -> f.inputStream().use { it.copyTo(o) } }
        } catch (e: Exception) { }
    }

    // ------------------------------------------------------------------ settings

    private fun pcIp() = prefs.getString("pc", "") ?: ""

    private fun settings() {
        val l = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(10), dp(20), dp(4))
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        fun label(s: String) = TextView(this).apply { text = s; textSize = 14f; setPadding(0, dp(12), 0, dp(4)) }
        fun edit(v: String, hint: String) = EditText(this).apply {
            setText(v); this.hint = hint; isSingleLine = true; textSize = 15f
            textDirection = View.TEXT_DIRECTION_LTR
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        }
        l.addView(label("القراءة تعمل مجاناً بلا مفتاح. (اختياري لدقة أعلى: مفتاح Claude أو Gemini)"))
        val key = edit(prefs.getString("key", "") ?: "", "اتركه فارغاً").apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
        }
        l.addView(key)
        val model = edit(prefs.getString("model", "") ?: "", "")
        l.addView(label("حاسوب المحل (يُربط تلقائياً على شبكة Wi-Fi المحل)"))
        val pc = edit(pcIp(), "192.168.1.10").apply { inputType = InputType.TYPE_CLASS_PHONE }
        l.addView(pc)
        l.addView(label("رمز الحاسوب (للطباعة من أي مكان عبر الإنترنت)"))
        val code = edit(prefs.getString("pc_code", "") ?: "", "يظهر عند تثبيت برنامج الحاسوب")
        l.addView(code)
        val info = TextView(this).apply { textSize = 13f; setPadding(0, dp(6), 0, 0) }
        val find = Button(this).apply { text = "🔍 البحث عن الحاسوب تلقائياً"; isAllCaps = false }
        l.addView(find); l.addView(info)
        l.addView(Button(this).apply { text = "🤖 الرد التلقائي على واتساب"; isAllCaps = false; setOnClickListener { AutoSetup.show(this@MainActivity) } })
        find.setOnClickListener {
            info.text = "جارٍ البحث في شبكة Wi-Fi…"
            Thread {
                val f = Pc.find(this)
                runOnUiThread {
                    if (f != null) { pc.setText(f.ip); code.setText(f.code); info.text = "✓ وُجد الحاسوب: ${f.ip}" }
                    else info.text = "لم يُعثر عليه. تأكد أن برنامج الاستقبال يعمل على الحاسوب وأن الهاتف على نفس الشبكة."
                }
            }.start()
        }
        AlertDialog.Builder(this)
            .setTitle("الإعدادات")
            .setView(ScrollView(this).apply { addView(l) })
            .setPositiveButton("حفظ") { _, _ ->
                prefs.edit().putString("key", key.text.toString().trim())
                    .putString("model", model.text.toString().trim())
                    .putString("pc", pc.text.toString().trim())
                    .putString("pc_code", code.text.toString().trim()).apply()
                Toast.makeText(this, "حُفظت الإعدادات", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }
}
