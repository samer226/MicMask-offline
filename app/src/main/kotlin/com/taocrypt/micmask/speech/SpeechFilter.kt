package com.taocrypt.micmask.speech

/**
 * Speech mode: what the recogniser heard is cleaned before the synthetic voice says it.
 * Fillers (um, uh, äh, euh, mm …) go when [fillers] is on; the user's own "old = new" lines replace words
 * (whole words, any case, for letters; plain text for CJK, which has no spaces). "old =" deletes the word.
 */
object SpeechFilter {
    private val FILLER = Regex("""(?iu)(?<![\p{L}\p{N}'-])(?:u+m+|u+h+|e+r+m*|a+h+|h+m+|m+h*m+|äh+m*|ähm|euh+)(?![\p{L}\p{N}'-])[,.…]*""")
    private val CJK_FILLER = Regex("""(?<=^|[\s，。、！？,.!?])[嗯呃额]+[，、,]?""")

    /** "old = new" per line; blank lines, lines without "=" and empty "old" are ignored */
    fun rules(text: String): List<Pair<String, String>> = text.lines().mapNotNull { l ->
        val i = l.indexOf('='); if (i < 0) return@mapNotNull null
        val old = l.substring(0, i).trim(); if (old.isEmpty()) null else old to l.substring(i + 1).trim()
    }

    fun clean(text: String, fillers: Boolean, rules: List<Pair<String, String>>, hide: HideNumbers? = null, lang: String = ""): String {
        var t = text
        if (fillers) { t = FILLER.replace(t, " "); t = CJK_FILLER.replace(t, "") }
        if (hide != null) t = hide.apply(t, lang)
        for ((old, new) in rules) {
            t = if (old.any { Character.isIdeographic(it.code) }) t.replace(old, new)
            else Regex("(?iu)(?<![\\p{L}\\p{N}])" + Regex.escape(old) + "(?![\\p{L}\\p{N}])").replace(t, Regex.escapeReplacement(new))
        }
        // tidy: no space before punctuation, no doubled spaces or commas, no leading punctuation
        val out = t.replace(Regex("""\s+([,.!?;:])"""), "$1").replace(Regex(",(\\s*,)+"), ",").replace(Regex("\\s{2,}"), " ")
            .trim().trimStart(',', '.', ';', ':', '，', '、').trim()
        // "Um, so…" → "So…": keep a capital start when a removed word had it
        return if (text.firstOrNull()?.isUpperCase() == true && out.firstOrNull()?.isLowerCase() == true) out.replaceFirstChar { it.uppercaseChar() } else out
    }
}
