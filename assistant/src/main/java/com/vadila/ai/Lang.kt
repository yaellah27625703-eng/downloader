package com.vadila.ai

import android.app.AlertDialog
import android.content.Context
import android.content.DialogInterface
import android.view.View
import android.widget.TextView

/**
 * The app speaks Arabic, French and English. Texts are written in Arabic in the code and translated when they are
 * shown, from assets/i18n.tsv ("arabic<TAB>french<TAB>english"; "{}" stands for a part that changes).
 */
object Lang {
    @Volatile
    var code = "ar"
        private set
    val rtl get() = code == "ar"
    val dir get() = if (rtl) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR

    private val exact = HashMap<String, Array<String>>()
    private val patterns = ArrayList<Pair<Regex, Array<String>>>()
    private var loaded = false
    private val ARABIC = Regex("[؀-ۿ]")

    fun init(ctx: Context) {
        code = Prefs.get("lang", "ar").ifBlank { "ar" }
        if (code != "ar") load(ctx)
    }

    @Synchronized
    private fun load(ctx: Context) {
        if (loaded) return
        loaded = true
        try {
            ctx.assets.open("i18n.tsv").bufferedReader().useLines { lines ->
                for (line in lines) {
                    val parts = line.split('\t')
                    if (parts.size < 3) continue
                    val ar = unesc(parts[0])
                    val t = arrayOf(unesc(parts[1]), unesc(parts[2]))
                    if (ar.contains("{}")) {
                        val re = Regex("^" + ar.split("{}").joinToString("(.+?)") { Regex.escape(it) } + "$", RegexOption.DOT_MATCHES_ALL)
                        patterns.add(re to t)
                    } else exact[ar] = t
                }
            }
            // the most specific (longest) pattern wins
            patterns.sortByDescending { it.first.pattern.length }
        } catch (e: Exception) {
        }
    }

    private fun unesc(s: String) = s.replace("\\n", "\n").replace("\\t", "\t")

    /** [text] in the chosen language; anything not in the dictionary stays as it is. */
    fun s(text: String): String {
        if (code == "ar" || text.isEmpty() || text.length > 2000 || !ARABIC.containsMatchIn(text)) return text
        val i = if (code == "fr") 0 else 1
        exact[text]?.let { return it[i] }
        val trimmed = text.trim()
        if (trimmed != text) exact[trimmed]?.let { return text.replace(trimmed, it[i]) }
        for ((re, t) in patterns) {
            val m = re.matchEntire(text) ?: continue
            var out = t[i]
            for (g in m.groupValues.drop(1)) out = out.replaceFirst("{}", s(g))
            return out
        }
        // "label: details" and "part • part"
        val colon = text.indexOf(':')
        if (colon > 0) exact[text.substring(0, colon + 1).trim()]?.let { return it[i].trimEnd() + text.substring(colon + 1) }
        if (text.contains(" • ")) return text.split(" • ").joinToString(" • ") { s(it) }
        return text
    }

    fun cs(text: CharSequence?): CharSequence? = if (text is String) s(text) else text
}

/** A TextView that shows its Arabic texts in the chosen language. */
class LText(ctx: Context) : TextView(ctx) {
    override fun setText(text: CharSequence?, type: TextView.BufferType?) {
        super.setText(Lang.cs(text), type)
    }
}

/** An AlertDialog.Builder whose texts appear in the chosen language. */
class LDialog(ctx: Context) : AlertDialog.Builder(ctx) {
    private fun tr(items: Array<out CharSequence>?): Array<CharSequence>? = items?.map { Lang.cs(it) ?: "" }?.toTypedArray()

    override fun setTitle(title: CharSequence?): AlertDialog.Builder = super.setTitle(Lang.cs(title))
    override fun setMessage(message: CharSequence?): AlertDialog.Builder = super.setMessage(Lang.cs(message))
    override fun setPositiveButton(text: CharSequence?, listener: DialogInterface.OnClickListener?): AlertDialog.Builder =
        super.setPositiveButton(Lang.cs(text), listener)
    override fun setNegativeButton(text: CharSequence?, listener: DialogInterface.OnClickListener?): AlertDialog.Builder =
        super.setNegativeButton(Lang.cs(text), listener)
    override fun setNeutralButton(text: CharSequence?, listener: DialogInterface.OnClickListener?): AlertDialog.Builder =
        super.setNeutralButton(Lang.cs(text), listener)
    override fun setItems(items: Array<out CharSequence>?, listener: DialogInterface.OnClickListener?): AlertDialog.Builder =
        super.setItems(tr(items), listener)
    override fun setSingleChoiceItems(items: Array<out CharSequence>?, checkedItem: Int, listener: DialogInterface.OnClickListener?): AlertDialog.Builder =
        super.setSingleChoiceItems(tr(items), checkedItem, listener)
}
