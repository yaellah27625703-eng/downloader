package com.vadila.factures

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** One eye of the prescription, as typed or read (text, so "Plan" and blanks stay possible). */
class Eye(var sph: String = "", var cyl: String = "", var axis: String = "")

/** Everything on one invoice / lens card. */
class Rx {
    var name = ""
    var inam = ""
    var code = ""
    var date = today()
    val od = Eye()
    val og = Eye()
    var add = ""
    var lens = 2000
    var frame = 1000
    var stamps = true
    var extras = ""
    var note = ""
    var uncertain: Set<String> = emptySet()

    val hasAdd get() = Fmt.num(add)?.let { it != 0.0 } ?: false
    val total get() = lens + frame

    /** File-name friendly patient name. */
    fun fileName(): String {
        val n = name.trim().replace(Regex("[^A-Za-z0-9]+"), "_").trim('_')
        return n.ifEmpty { "Patient" }
    }

    companion object {
        fun today(): String = SimpleDateFormat("dd.MM.yyyy", Locale.US).format(Date())
    }
}

/** Number formats copied from the Excel template, so the invoice looks exactly the same. */
object Fmt {
    /** "+0,75" / "- 1.25" / "1" -> number; blank -> null. */
    fun num(s: String): Double? {
        val t = s.trim().replace(',', '.').replace(" ", "").replace("°", "")
            .replace("−", "-").replace("–", "-")
        if (t.isEmpty()) return null
        return t.toDoubleOrNull()
    }

    fun isPlan(s: String): Boolean {
        val t = s.trim().lowercase(Locale.ROOT)
        if (t.startsWith("pl")) return true
        val v = num(s) ?: return false
        return v == 0.0
    }

    private fun two(v: Double) = String.format(Locale.US, "%.2f", abs(v))

    /** Sphere / Add cell (template format  \+\ 0.00_);\-0.00 ). Returns text and whether the ")" padding applies. */
    fun sphInvoice(s: String): Pair<String, Boolean>? {
        if (s.isBlank()) return null
        if (isPlan(s)) return "Plan" to false
        val v = num(s) ?: return s.trim() to false
        return if (v >= 0) "+ ${two(v)}" to true else "-${two(v)}" to false
    }

    fun addInvoice(s: String): Pair<String, Boolean>? {
        val v = num(s) ?: return null
        if (v == 0.0) return null
        return if (v > 0) "+ ${two(v)}" to true else "-${two(v)}" to false
    }

    /** Cylinder cell ( \+\ 0.00_);\-\ 0.00 ). */
    fun cylInvoice(s: String): Pair<String, Boolean>? {
        val v = num(s) ?: return null
        if (v == 0.0) return null
        return if (v > 0) "+ ${two(v)}" to true else "- ${two(v)}" to false
    }

    /** Axis cell ( 0"°" ). */
    fun axisInvoice(s: String): String? {
        val v = num(s) ?: return null
        return "${v.roundToInt()}°"
    }

    /** "4,000  MRU" like the template's  #,##0[$  MRU]  format. */
    fun mru(v: Int): String = String.format(Locale.US, "%,d", v) + "  MRU"

    // ---- lens card formats ----
    fun sphCard(s: String): String {
        if (s.isBlank()) return ""
        if (isPlan(s)) return "Plan"
        val v = num(s) ?: return s.trim()
        return String.format(Locale.US, "%+.2f", v)
    }

    fun cylCard(s: String): String {
        val v = num(s) ?: return ""
        if (v == 0.0) return ""
        return String.format(Locale.US, "%+.2f", v)
    }

    fun axisCard(s: String): String {
        val v = num(s) ?: return ""
        return String.format(Locale.US, "%03d", v.roundToInt())
    }

    fun addCard(s: String): String {
        val v = num(s) ?: return ""
        if (v == 0.0) return ""
        return String.format(Locale.US, "%+.2f", v)
    }

    /** Tidy a value typed by hand: "0,5" -> "+0.50", "plan" -> "Plan". */
    fun tidySph(s: String): String = sphCard(s)
    fun tidyCyl(s: String): String = cylCard(s)
    fun tidyAxis(s: String): String = num(s)?.roundToInt()?.toString() ?: s.trim()
    fun tidyAdd(s: String): String = addCard(s)
}
