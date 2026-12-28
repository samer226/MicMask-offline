package com.taocrypt.micmask.speech

import java.text.Normalizer

/**
 * What in a transcript says who or where somebody is: numbers, e-mail and web addresses ([HideNumbers]), the user's own words, and what follows "my name is", "I live in" and the like
 * or looks like a street, in English, French and Arabic. A name that comes up in any other way isn't found.
 */
object Telling {
    // both on folded text: small letters without accents
    private val NAME = Regex("""(?<![\p{L}\p{N}])(?:my (?:(?:first|last|full) )?name is|my name's|je m'appelle|je me nomme|mon (?:pre)?nom(?: de famille)? (?:est|c'est)|(?:اسمي|سميتي)(?: هو| هي)?|ادعى)(?![\p{L}\p{N}])""")
    private val PLACE = Regex("""(?<![\p{L}\p{N}])(?:my address is|i live (?:in|at|on|near)|mon adresse (?:est|c'est)|j'habite(?: (?:a|au|aux|en|dans|sur|pres de))?|عنواني(?: هو)?|(?:اسكن|ساكن|ساكنة|نسكن|اعيش)(?: في)?|شارع|\d{1,4}(?: ?(?:bis|ter))?,? (?:rue|avenue|boulevard|place|chemin|allee|impasse|quai|route))(?![\p{L}\p{N}])""")
    // with their capitals: "I'm Anna", but not "I'm tired"
    private val CALLED = Regex("""(?<![\p{L}\p{N}])(?:[Ii]['’]m|I am|[Tt]his is|[Jj]e suis|[Cc]['’]est)(?= \p{Lu}\p{Ll})""")
    private val STREET = Regex("""(?<![\p{L}\p{N}])\d{1,5} (?:\p{Lu}[\p{L}'’-]* ){1,3}(?:Street|St|Road|Rd|Avenue|Ave|Lane|Drive|Square|Boulevard)(?![\p{L}\p{N}])""")
    private val WORD = Regex("""[\p{L}\p{M}\p{N}'’-]+""")

    /** For each of [lines] the parts to look at again. [own] = names and words of the user's list */
    fun find(lines: List<SpeechLine>, own: List<String> = emptyList()): List<List<IntRange>> {
        val hide = HideNumbers()   // one for all lines: it remembers a number that goes on in the next one
        val mine = own.map { Regex("(?<![\\p{L}\\p{N}])" + (if (it.any { c -> c in '\u0621'..'\u064A' }) "[وفبلك]{0,2}(?:ال)?" else "") + Regex.escape(fold(it)) + "(?![\\p{L}\\p{N}])") }
        return lines.map { l ->
            val t = l.text; val f = fold(t); val on = BooleanArray(t.length)
            fun mark(r: IntRange) { for (i in r) on[i] = true }
            hide.find(t).forEach { mark(it.first) }
            mine.forEach { r -> r.findAll(f).forEach { mark(it.range) } }
            NAME.findAll(f).forEach { mark(next(t, it.range.last + 1, 3, true)) }
            CALLED.findAll(t).forEach { mark(next(t, it.range.last + 1, 3, true)) }
            PLACE.findAll(f).forEach { m -> next(t, m.range.last + 1, 5, false).let { r -> if (!r.isEmpty()) mark(if (m.value[0].isDigit() || m.value == "شارع") m.range.first..r.last else r) } }
            STREET.findAll(t).forEach { mark(it.range) }
            for (i in 1 until t.length) if (t[i] == ' ' && on[i - 1] && on.getOrElse(i + 1) { false }) on[i] = true
            t.indices.filter { on[it] && (it == 0 || !on[it - 1]) }.map { a -> a..(a until t.length).first { it == t.lastIndex || !on[it + 1] } }
        }
    }

    /** The words after [from], up to [max] and to the next punctuation. A [name] goes on only with a capital letter, or in Arabic with one more word that isn't "and…" */
    private fun next(t: String, from: Int, max: Int, name: Boolean): IntRange {
        var first = -1; var end = from; var n = 0
        for (m in WORD.findAll(t, from)) {
            if (n == max || t.substring(end, m.range.first).any { !it.isWhitespace() }) break
            val c = m.value[0]
            if (name && n > 0 && !c.isUpperCase() && !(n == 1 && c in '\u0621'..'\u064A' && c != 'و')) break
            if (n++ == 0) first = m.range.first; end = m.range.last + 1
        }
        return if (n == 0) IntRange.EMPTY else first until end
    }

    /** Small letters without accents, أ إ آ = ا, straight apostrophes; as long as [s], so places in it fit */
    private fun fold(s: String) = String(CharArray(s.length) { i -> if (s[i] == '’') '\'' else Normalizer.normalize(s[i].toString(), Normalizer.Form.NFD)[0].lowercaseChar() })
}
