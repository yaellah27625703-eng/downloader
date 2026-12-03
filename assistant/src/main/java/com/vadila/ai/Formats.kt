package com.vadila.ai

/** Finds which file (Word, PDF, Excel) the person wants an answer turned into. Pure Kotlin, so it is easy to test. */
object Formats {
    private const val B = """(?<![\p{L}\p{N}_])"""
    private const val E = """(?![\p{L}\p{N}_])"""
    private const val WORD = """(?:word|docx|وورد|ورد)"""
    private const val PDF = """(?:pdf|بي\s?دي\s?[اإ]ف|بى\s?دى\s?[اإ]ف)"""
    private const val XLSX = """(?:excel|xlsx|xls|[اإأ]كسي?ل|tableur|spreadsheet|جدول\s+بيانات)"""
    private const val ANY = "(?:$WORD|$PDF|$XLSX)"

    /** "to Word", "en PDF", "إلى ملف إكسل", "بصيغة pdf"… : the format the answer should become. */
    private val STRONG = Regex(
        "(?:$B(?:to|into|in|as|en|vers)\\s+(?:an?\\s+|un\\s+|une\\s+)?(?:fichier\\s+|file\\s+|ms\\s+|microsoft\\s+)?" +
            "|${B}sous\\s+forme\\s+d[e']\\s*" +
            "|$B(?:[اإ]لى|الي|ل|كـ?|بصيغة|صيغة|بشكل|على\\s+شكل)\\s*(?:ملف\\s*)?(?:ال)?)" +
            "$ANY$E(?!\\s+at$E)",
        RegexOption.IGNORE_CASE,
    )

    /** "fichier Word", "ملف اكسل", "PDF file"… : weaker, since it may name the file the person sent. */
    private val WEAK = Regex(
        "(?:$B(?:fichier|file|document|doc|format)\\s*(?:de\\s+|du\\s+|en\\s+|a\\s+|an\\s+)?(?:ms\\s+|microsoft\\s+)?" +
            "|$B(?:ملف|مستند)\\s*(?:ال)?)$ANY$E|$B$ANY\\s+(?:file|document)$E",
        RegexOption.IGNORE_CASE,
    )

    private val IS_PDF = Regex(PDF, RegexOption.IGNORE_CASE)
    private val IS_XLSX = Regex(XLSX, RegexOption.IGNORE_CASE)

    private fun kindOf(s: String) = when {
        IS_PDF.containsMatchIn(s) -> "pdf"
        IS_XLSX.containsMatchIn(s) -> "xlsx"
        else -> "docx"
    }

    /** "docx", "pdf", "xlsx" or null. [sentNames] are the names of the files sent with the message. */
    fun wanted(text: String, sentNames: List<String> = emptyList()): String? {
        STRONG.findAll(text).lastOrNull()?.let { return kindOf(it.value) }
        val k = kindOf(WEAK.findAll(text).lastOrNull()?.value ?: return null)
        // "summarise this PDF file" names the attachment, not the result
        val ext = when (k) {
            "pdf" -> listOf(".pdf")
            "xlsx" -> listOf(".xlsx", ".xls", ".csv")
            else -> listOf(".docx", ".doc")
        }
        return if (sentNames.any { n -> ext.any { n.endsWith(it, ignoreCase = true) } }) null else k
    }
}
