package com.vadila.ai

import android.app.Activity
import android.content.Intent
import java.io.File

/** Saves an answer (Markdown) as a Word, PDF or Excel file in Downloads/Vadila AI, then opens it. */
object Export {
    val KINDS = listOf("docx", "pdf", "xlsx")
    val LABELS = listOf("ملف Word", "ملف PDF", "ملف Excel")

    /** The file the person asked the answer to become ("docx", "pdf", "xlsx"), or null. */
    fun wanted(text: String, atts: List<Att> = emptyList()): String? =
        Formats.wanted(text, atts.map { it.name + if (it.isPdf) ".pdf" else "" })

    /** What the model should know so its answer makes a good file. */
    fun help(kind: String): String = when (kind) {
        "xlsx" -> """

## ملف Excel
طلب المستخدم ملف Excel: سيحوّل التطبيق إجابتك تلقائيًا إلى ملف xlsx يُحفظ في هاتفه. ضع البيانات كلها في جداول Markdown (صف عناوين ثم الصفوف)، وكل جدول يصبح ورقة؛ وإن كانت مجموعات فاكتب كل مجموعة عنوانًا تحته قائمة، فتصبح كل مجموعة عمودًا. لا تقل إنك لا تستطيع إنشاء الملفات."""
        "pdf" -> """

## ملف PDF
طلب المستخدم ملف PDF: سيحوّل التطبيق إجابتك تلقائيًا إلى ملف PDF يُحفظ في هاتفه. اكتب محتوى الملف كاملًا ومنسقًا (عناوين # وقوائم وجداول Markdown) دون مقدمات طويلة، ولا تقل إنك لا تستطيع إنشاء الملفات."""
        else -> WordDoc.HELP
    }

    fun mime(kind: String) = when (kind) {
        "pdf" -> "application/pdf"
        "xlsx" -> XlsxDoc.MIME
        else -> WordDoc.MIME
    }

    fun write(kind: String, md: String, out: File) = when (kind) {
        "pdf" -> PdfDoc.write(md, out)
        "xlsx" -> XlsxDoc.write(md, out)
        else -> WordDoc.write(md, out)
    }

    /** Builds the file in the background, saves it in Downloads/Vadila AI and opens it (or offers to share it). */
    fun saveAndOpen(a: Activity, kind: String, md: String) {
        val name = "VadilaAI_${System.currentTimeMillis()}.$kind"
        Thread {
            val uri = try {
                val tmp = File(a.cacheDir, name)
                write(kind, md, tmp)
                Media.saveToDownloads(a, tmp, mime(kind), name)
            } catch (e: Exception) {
                null
            }
            a.runOnUiThread {
                if (uri == null) return@runOnUiThread Ui.toast(a, "تعذّر إنشاء الملف")
                Ui.toast(a, "حُفظ في التنزيلات/Vadila AI/$name")
                try {
                    a.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime(kind)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                } catch (e: Exception) {
                    val i = Intent(Intent.ACTION_SEND).setType(mime(kind)).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    try {
                        a.startActivity(Intent.createChooser(i, "مشاركة الملف"))
                    } catch (e2: Exception) {
                    }
                }
            }
        }.start()
    }
}
