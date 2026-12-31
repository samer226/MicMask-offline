package com.taocrypt.micmask.speech

import android.content.Context
import kotlin.math.ln

/**
 * What somebody types in a hurry, cut into pieces for the voices: "Hi, kifak, ça va?" = English, Lebanese, French. The language is guessed word by word; the neighbours count, because "ana" or "men"
 * exist in more than one. [words] = the most frequent words of English and French, best first.
 */
class QuickText(english: List<String>, french: List<String>, private val lebanese: Arabizi) {
    /** [text] as it was typed, [say] what the voice reads (Lebanese in Arabic letters with vowel marks); [local] = it is Lebanese and not formal Arabic */
    data class Piece(val lang: String, val text: String, val say: String, val local: Boolean = false)

    private val rank = listOf(english, french).map { l -> HashMap<String, Int>(l.size * 2).also { m -> l.forEachIndexed { i, w -> m.putIfAbsent(w, i) } } }

    /** How badly a word fits English, French and Arabic; lower = better */
    private fun cost(w: String): FloatArray {
        val l = w.lowercase().replace('’', '\'').trim('\'', '-')
        if (l == "3am") return floatArrayOf(2f, 5f, 1f)   // "at 3am" or "3am ta3mel": the neighbours decide
        if (Arabizi.hasDigits(l)) return floatArrayOf(9f, 9f, 0f)
        if (l.none { it.isLetter() }) return floatArrayOf(0f, 0f, 0f)
        if (l.any { it in '\u0620'..'\u06FF' }) return floatArrayOf(99f, 99f, 0f)
        val c = FloatArray(3)
        for (k in 0..1) c[k] = rank[k][l]?.let { ln(it + 3f) * W[0] } ?: l.split('\'', '-').takeIf { it.size > 1 }?.let { ps -> ps.mapNotNull { p -> rank[k][p] ?: rank[k]["$p'"] ?: rank[k]["'$p"] }.takeIf { it.size == ps.size }?.max()?.let { ln(it + 3f) * W[0] } } ?: W[1]
        if (l.any { it in "éèêëàâçùûîïôœ" }) { c[0] += 4f; c[2] += 1.5f }
        if (EN.matches(l)) { c[1] += 4f; c[2] += 4f } else if (FR.matches(l)) { c[0] += 4f; c[2] += 4f }
        c[2] += lebanese.find(l)?.let { if (it.mixed) minOf(c[0], c[1]) + 0.7f else minOf(W[2] + W[3] * it.far, W[4]) } ?: W[4]
        if (l.length == 1 && !Arabizi.isFront(l)) c.fill(2f)   // "p.m."
        return c
    }

    /** [only] = the language is known ("en", "fr", "ar"), "" = guess */
    fun pieces(text: String, only: String = ""): List<Piece> {
        val tok = TOKEN.findAll(text).map { it.value }.toList(); if (tok.isEmpty()) return emptyList()
        val idx = tok.indices.filter { i -> tok[i].any { it.isLetterOrDigit() } }
        if (idx.isEmpty()) return emptyList()
        val lang = arrayOfNulls<Int>(tok.size)
        if (only.isNotEmpty()) idx.forEach { lang[it] = LANGS.indexOf(only).coerceAtLeast(0) } else {
            // the cheapest way through the sentence, a change of language costs extra (less after a comma)
            var best = FloatArray(3); val from = ArrayList<IntArray>()
            idx.forEachIndexed { n, i ->
                val c = cost(tok[i]); val sw = if (n > 0 && (idx[n - 1] + 1 until i).any { j -> tok[j].any { it in ",.!?؟،;:\n" } }) W[5] else W[6]
                val b = IntArray(3); val next = FloatArray(3) { l -> val p = (0..2).minBy { best[it] + if (it == l) 0f else sw }; b[l] = p; best[p] + (if (p == l) 0f else sw) + c[l] }
                from += b; best = next
            }
            var l = (0..2).minBy { best[it] }
            for (n in idx.indices.reversed()) { lang[idx[n]] = l; l = from[n][l] }
        }
        val out = ArrayList<Piece>(); var at = 0
        while (at < tok.size) {
            val l = (at until tok.size).firstNotNullOfOrNull { lang[it] } ?: lang.last { it != null } ?: 0
            var end = at; while (end < tok.size && (lang[end] ?: l) == l) end++
            val t = tok.subList(at, end); val raw = t.joinToString("")
            if (raw.any { it.isLetterOrDigit() }) out += (l == 2 && (raw.any { it.isLetter() && it < '\u0250' } || Arabizi.isLebanese(raw))).let { local -> Piece(LANGS[l], raw.trim(), if (l == 2) arabic(t, local).trim() else raw.trim(), local) }
            else if (out.isNotEmpty()) out[out.size - 1] = out.last().let { it.copy(text = it.text + raw, say = it.say + raw) }
            at = end
        }
        return out
    }

    private fun arabic(t: List<String>, here: Boolean) = buildString { var glue = false; for ((n, w) in t.withIndex()) {
        val latin = w.any { it.isLetter() && it < '\u0250' }
        if (!(glue && w.isBlank() && t.getOrNull(n + 1)?.let { it[0].isLetter() || Arabizi.hasDigits(it) } == true)) append(if (latin) lebanese.toArabic(w, rank.any { r -> (r[w.lowercase()] ?: 99_999) < 12_000 }) else if (here && w[0] in '\u0621'..'\u064A' && w.none { it in '\u064B'..'\u0650' || it == '\u0652' }) lebanese.marks(w) ?: w.replace("\u0651", "") else w.replace(',', '،').replace('?', '؟').replace(';', '؛'))
        glue = latin && Arabizi.isFront(w) || glue && w.isBlank() } }

    companion object {
        /** Costs: word in the list (times ln of its place) or not in it, Lebanese word plus its distance, at most; change of language after a comma or without.
         *  The best of 324 combinations on 800 English and French sentences and 511 Lebanese ones in Latin letters: 99.5 % of them come out in one piece */
        private val W = floatArrayOf(0.5f, 5.5f, 2f, 7f, 4.5f, 2.2f, 3.4f)
        /** What only English or only French does with an apostrophe */
        private val EN = Regex("[a-z]+('(m|s|re|ve|ll|d)|n't|s')"); private val FR = Regex("(j|l|d|c|n|s|m|t|qu|jusqu|lorsqu|puisqu|aujourd)'\\p{L}{2,}.*|[cjnstm]'[aàyê]|\\p{L}+-(moi|toi|vous|nous|le|la|les|lui|leur|ci|là|tu|il|elle|on|je|y|en|t)(-.*)?")
        val LANGS = listOf("en", "fr", "ar")
        /** Words with their digits and apostrophes, everything between them */
        private val TOKEN = Regex("[\\p{L}\\p{M}\\p{Nd}]+(?:['’-][\\p{L}\\p{M}\\p{Nd}]+)*'?|[^\\p{L}\\p{M}\\p{Nd}]+")
        @Volatile private var one: QuickText? = null
        fun of(enFr: String, lebanese: String) = enFr.split('\n').let { QuickText(it[0].split(' '), it[1].split(' '), Arabizi(lebanese.split('\n'))) }
        /** Reads two word lists the first time: not on the main thread */
        @Synchronized fun get(ctx: Context): QuickText = one ?: of(asset(ctx, "words_en_fr.txt"), asset(ctx, "lebanese.txt")).also { one = it }
        private fun asset(ctx: Context, f: String) = ctx.assets.open("speech/" + f).use { it.reader().readText() }
    }
}
