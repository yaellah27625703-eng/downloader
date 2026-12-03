package com.vadila.ai

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import java.io.File
import java.io.FileOutputStream

/**
 * File conversions: PDF to Word, Excel and pictures, and back. Pictures and Word/Excel to PDF run on the phone;
 * reading a PDF or a photo into Word or Excel is done by the AI, so tables and Arabic come out right.
 */
class ConvertActivity : Activity() {
    private class Job(val id: String, val label: String, val pick: String, val multi: Boolean = false)

    companion object {
        private const val PICK = 61
        private val JOBS = listOf(
            Job("pdf2docx", "PDF إلى Word", "application/pdf"),
            Job("pdf2xlsx", "PDF إلى Excel", "application/pdf"),
            Job("pdf2img", "PDF إلى صور", "application/pdf"),
            Job("docx2pdf", "Word إلى PDF", "*/*"),
            Job("xlsx2pdf", "Excel إلى PDF", "*/*"),
            Job("img2pdf", "صور إلى PDF", "image/*", multi = true),
            Job("img2docx", "صورة إلى Word (قراءة النص)", "image/*"),
            Job("img2xlsx", "صورة إلى Excel (قراءة الجدول)", "image/*"),
        )

        fun open(ctx: Context) = ctx.startActivity(Intent(ctx, ConvertActivity::class.java))
    }

    private val ui = Handler(Looper.getMainLooper())
    private lateinit var statusTv: TextView
    private lateinit var busy: ProgressBar
    private lateinit var results: LinearLayout
    private var job: Job? = null
    private var cancel: Cancel? = null

    private fun dp(v: Int) = Ui.dp(this, v)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.apply(this)
        val p = Ui.p
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(p.bg)
            layoutDirection = Lang.dir
        }
        val top = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(p.surface)
            setPadding(dp(6), dp(8), dp(12), dp(8))
        }
        top.addView(Ui.iconButton(this, R.drawable.ic_forward, p.text, "رجوع") { finish() })
        top.addView(Ui.text(this, 19f, p.text, true).apply { text = "تحويل الملفات" }, Ui.lp(0, Ui.WRAP, 1f))
        root.addView(top)
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(24))
        }
        content.addView(Ui.text(this, 13.5f, p.sub).apply {
            text = "يُحفظ الناتج في التنزيلات/Vadila AI. التحويل إلى PDF وإلى صور يعمل على الهاتف؛ وقراءة PDF أو صورة إلى Word أو Excel يقوم بها الذكاء الاصطناعي."
            setPadding(dp(4), 0, dp(4), dp(10))
        })
        for (j in JOBS) {
            content.addView(Ui.button(this, j.label, false, if (j.id.endsWith("pdf")) R.drawable.ic_file else R.drawable.ic_image) { start(j) },
                Ui.lp(Ui.MATCH, Ui.WRAP).apply { bottomMargin = dp(8) })
        }
        busy = Ui.progress(this, horizontal = false).apply { visibility = View.GONE }
        content.addView(busy, Ui.lp(dp(40), dp(40)).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = dp(6) })
        statusTv = Ui.text(this, 14f, p.accent).apply { gravity = Gravity.CENTER; setPadding(dp(4), dp(6), dp(4), dp(6)) }
        content.addView(statusTv, Ui.lp(Ui.MATCH, Ui.WRAP))
        results = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(results, Ui.lp(Ui.MATCH, Ui.WRAP))
        root.addView(ScrollView(this).apply { addView(content) }, Ui.lp(Ui.MATCH, 0, 1f))
        setContentView(root)
    }

    private fun start(j: Job) {
        if (cancel != null) return Ui.toast(this, "انتظر حتى ينتهي التحويل الحالي")
        if (j.id == "pdf2docx" || j.id == "pdf2xlsx" || j.id == "img2docx" || j.id == "img2xlsx") {
            val need = if (j.id.startsWith("pdf")) Catalog.PDF else Catalog.VISION
            if (Router.autoChain().none { it.has(need) }) return Ui.toast(this, "هذا التحويل يحتاج مفتاح Gemini المجاني — أضفه من الإعدادات.")
        }
        job = j
        val i = Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE).setType(j.pick)
            .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, j.multi)
        if (j.id == "docx2pdf") i.putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/vnd.openxmlformats-officedocument.wordprocessingml.document", "application/msword"))
        if (j.id == "xlsx2pdf") i.putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "application/vnd.ms-excel", "text/csv"))
        try {
            startActivityForResult(Intent.createChooser(i, Lang.s("اختر ملفًا")), PICK)
        } catch (e: Exception) {
            Ui.toast(this, "تعذّر فتح الملف")
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val j = job ?: return
        if (requestCode != PICK || resultCode != RESULT_OK || data == null) return
        val uris = ArrayList<Uri>()
        data.clipData?.let { c -> for (k in 0 until c.itemCount) uris.add(c.getItemAt(k).uri) }
        if (uris.isEmpty()) data.data?.let { uris.add(it) }
        if (uris.isEmpty()) return
        val c = Cancel()
        cancel = c
        busy.visibility = View.VISIBLE
        results.removeAllViews()
        status("يحوّل…")
        Thread {
            val out = try {
                val atts = uris.map { Media.import(this, it) }
                convert(j, atts, c)
            } catch (e: ApiError) {
                ui.post { status(if (e.kind == Kind.CANCELLED) "أُوقف" else Errors.friendly(e)) }
                null
            } catch (e: Exception) {
                ui.post { status("تعذّر التحويل: " + (e.message ?: "")) }
                null
            }
            ui.post {
                cancel = null
                busy.visibility = View.GONE
                if (out != null) done(out)
            }
        }.start()
    }

    private fun status(s: String) {
        statusTv.text = s
    }

    private fun base(a: Att) = a.name.substringBeforeLast('.').replace(Regex("""[\\/:*?"<>|]"""), "_").take(60).ifBlank { "file" }

    private fun save(f: File, mime: String): Pair<Uri, String>? = Media.saveToDownloads(this, f, mime, f.name)?.let { it to mime }

    /** Runs one conversion and returns the saved files (address and type). */
    private fun convert(j: Job, atts: List<Att>, c: Cancel): List<Pair<Uri, String>> {
        val a = atts.first()
        val stamp = System.currentTimeMillis() % 100000
        return when (j.id) {
            "pdf2img" -> pdfToImages(a, c)
            "img2pdf" -> listOfNotNull(imagesToPdf(atts, File(cacheDir, "${base(a)}_$stamp.pdf"), c))
            "docx2pdf", "xlsx2pdf" -> {
                ui.post { status("يقرأ الملف…") }
                var text = Docs.extract(File(a.path), a.name) ?: throw Exception(Lang.s("تعذّرت قراءة الملف"))
                if (j.id == "xlsx2pdf" || a.name.endsWith(".csv", true)) text = tabsToTables(text)
                val f = File(cacheDir, "${base(a)}_$stamp.pdf")
                PdfDoc.write(text, f)
                listOfNotNull(save(f, "application/pdf"))
            }
            else -> {
                val kind = if (j.id.endsWith("xlsx")) "xlsx" else "docx"
                val prompt = if (kind == "xlsx") {
                    "استخرج كل الجداول والبيانات من هذا الملف كما هي إلى جداول Markdown (صف عناوين ثم الصفوف)، بلغتها الأصلية دون تلخيص أو ترجمة أو حذف. " +
                        "إن لم توجد جداول فرتّب البيانات في جدول مناسب. اكتب الجداول فقط دون أي تعليق."
                } else {
                    "انقل محتوى هذا الملف إلى Markdown بأمانة تامة: كل النص كما هو بلغته الأصلية، دون تلخيص أو ترجمة أو حذف، " +
                        "مع العناوين (#) والقوائم والجداول (Markdown) كما في الأصل. اكتب Markdown فقط دون أي تعليق."
                }
                val r = Router.run(Router.autoChain(), Req(listOf(Turn("user", prompt, listOf(a))), "أنت محوّل ملفات دقيق يحافظ على كل كلمة ورقم."),
                    c, { s -> ui.post { status(s) } }, { _, _ -> })
                val md = r.text.trim().removePrefix("```markdown").removePrefix("```md").removePrefix("```").removeSuffix("```").trim()
                val f = File(cacheDir, "${base(a)}_$stamp.$kind")
                Export.write(kind, md, f)
                listOfNotNull(save(f, Export.mime(kind)))
            }
        }
    }

    private fun pdfToImages(a: Att, c: Cancel): List<Pair<Uri, String>> {
        val out = ArrayList<Pair<Uri, String>>()
        val pfd = ParcelFileDescriptor.open(File(a.path), ParcelFileDescriptor.MODE_READ_ONLY)
        val r = PdfRenderer(pfd)
        try {
            val n = r.pageCount.coerceAtMost(300)
            for (i in 0 until n) {
                c.check()
                ui.post { status("صفحة ${i + 1} / $n") }
                val page = r.openPage(i)
                val bmp = Bitmap.createBitmap(page.width * 2, page.height * 2, Bitmap.Config.ARGB_8888)
                bmp.eraseColor(Color.WHITE)
                page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                page.close()
                val f = File(cacheDir, "${base(a)}_${i + 1}.jpg")
                FileOutputStream(f).use { bmp.compress(Bitmap.CompressFormat.JPEG, 92, it) }
                bmp.recycle()
                save(f, "image/jpeg")?.let { out.add(it) }
            }
        } finally {
            r.close()
            pfd.close()
        }
        return out
    }

    private fun imagesToPdf(atts: List<Att>, f: File, c: Cancel): Pair<Uri, String>? {
        val doc = PdfDocument()
        try {
            for ((i, a) in atts.withIndex()) {
                c.check()
                ui.post { status("صورة ${i + 1} / ${atts.size}") }
                val bmp = Media.decodeFile(a.path, 2400) ?: continue
                val land = bmp.width > bmp.height
                val pw = if (land) 842 else 595
                val ph = if (land) 595 else 842
                val page = doc.startPage(PdfDocument.PageInfo.Builder(pw, ph, i + 1).create())
                val m = 18f
                val s = minOf((pw - 2 * m) / bmp.width, (ph - 2 * m) / bmp.height)
                val w = bmp.width * s
                val h = bmp.height * s
                val left = (pw - w) / 2
                val top = (ph - h) / 2
                page.canvas.drawBitmap(bmp, null, RectF(left, top, left + w, top + h), Paint(Paint.FILTER_BITMAP_FLAG))
                doc.finishPage(page)
                bmp.recycle()
            }
            FileOutputStream(f).use { doc.writeTo(it) }
        } finally {
            doc.close()
        }
        return save(f, "application/pdf")
    }

    /** Tab-separated rows (as read from Excel) become Markdown tables, so the PDF shows real tables. */
    private fun tabsToTables(text: String): String {
        val sb = StringBuilder()
        var inTable = false
        for (line in text.lines()) {
            if (line.contains('\t') || (inTable && line.isNotBlank() && !line.startsWith("#"))) {
                val cells = line.split('\t')
                sb.append("| ").append(cells.joinToString(" | ") { it.replace("|", "/") }).append(" |\n")
                if (!inTable) sb.append("|").append(" --- |".repeat(cells.size)).append('\n')
                inTable = true
            } else {
                inTable = false
                sb.append(line).append('\n')
            }
        }
        return sb.toString()
    }

    private fun done(files: List<Pair<Uri, String>>) {
        if (files.isEmpty()) return status("تعذّر التحويل")
        status("✓ تم التحويل: ${files.size} ملف في التنزيلات/Vadila AI")
        val row = LinearLayout(this)
        row.addView(Ui.button(this, "فتح", true, R.drawable.ic_open) {
            val (u, m) = files.first()
            try {
                startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(u, m).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
            } catch (e: Exception) {
                Ui.toast(this, "لا يوجد تطبيق لفتح هذا الملف")
            }
        }, Ui.lp(0, Ui.WRAP, 1f).apply { marginEnd = dp(8) })
        row.addView(Ui.button(this, "مشاركة", false, R.drawable.ic_share) {
            val i = if (files.size == 1) Intent(Intent.ACTION_SEND).setType(files[0].second).putExtra(Intent.EXTRA_STREAM, files[0].first)
            else Intent(Intent.ACTION_SEND_MULTIPLE).setType(files[0].second).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(files.map { it.first }))
            try {
                startActivity(Intent.createChooser(i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), Lang.s("مشاركة")))
            } catch (e: Exception) {
                Ui.toast(this, "تعذّرت المشاركة")
            }
        }, Ui.lp(0, Ui.WRAP, 1f))
        results.addView(row, Ui.lp(Ui.MATCH, Ui.WRAP).apply { topMargin = dp(6) })
    }

    override fun onDestroy() {
        cancel?.stop()
        super.onDestroy()
    }
}
