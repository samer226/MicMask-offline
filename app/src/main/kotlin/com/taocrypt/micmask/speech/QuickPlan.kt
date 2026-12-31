package com.taocrypt.micmask.speech

/** One thing that is said: [rec] = a recording in place of its words, else [text] read by [voice] ([marked] = it is Lebanese, its words with marks are final) */
data class Utter(val voice: SpeechModel?, val text: String, val marked: Boolean = false, val rec: String? = null)

/** What to do with typed text: recordings for the words they stand for, a voice for every language, short pieces so that the first one is heard soon */
object QuickPlan {
    class NoVoice(val lang: String) : Exception(lang)

    /** [chosen] = the voice for everything, null = one for each language; [lang] = language of the text, "" = guess; [cues] = words to recording */
    fun of(text: String, q: QuickText, voices: List<SpeechModel>, chosen: SpeechModel?, lang: String, cues: List<Pair<String, String>>): List<Utter> =
        cut(text, cues).flatMap { (t, rec) -> if (rec != null) listOf(Utter(null, t, rec = rec)) else read(t, q, voices, chosen, lang) }

    /** The text around the words that a recording stands for; the longest one wins, whole words only */
    internal fun cut(text: String, cues: List<Pair<String, String>>): List<Pair<String, String?>> {
        val c = cues.filter { it.first.isNotBlank() }.sortedByDescending { it.first.length }; if (c.isEmpty()) return listOf(text to null)
        val re = Regex("(?<![\\p{L}\\p{M}\\p{N}])(" + c.joinToString("|") { Regex.escape(it.first.trim()) } + ")(?![\\p{L}\\p{M}\\p{N}])", RegexOption.IGNORE_CASE)
        val out = ArrayList<Pair<String, String?>>(); var at = 0
        for (m in re.findAll(text)) { out += text.substring(at, m.range.first) to null; out += m.value to c.first { it.first.trim().equals(m.value, true) }.second; at = m.range.last + 1 }
        out += text.substring(at) to null
        return out.filter { (t, r) -> r != null || t.any { it.isLetterOrDigit() } }
    }

    private fun read(text: String, q: QuickText, voices: List<SpeechModel>, chosen: SpeechModel?, lang: String): List<Utter> {
        // a voice chosen for everything: only an Arabic one gets Lebanese in Latin letters as Arabic, and only an Arabic one can read Arabic letters
        if (chosen != null && chosen.lang != "ar") return sentences(text).map { Utter(SpeechModels.voiceFor(it, chosen, voices) ?: throw NoVoice("ar"), it) }
        return q.pieces(text, lang).flatMap { p -> val v = chosen ?: voiceOf(p.lang, voices) ?: throw NoVoice(p.lang); sentences(p.say).map { Utter(v, it, p.local) } }
    }

    /** A voice of the language; for English and French else one that reads Latin letters */
    internal fun voiceOf(lang: String, voices: List<SpeechModel>): SpeechModel? = voices.firstOrNull { it.lang == lang }
        ?: if (lang == "ar") null else voices.firstOrNull { it.lang.isEmpty() } ?: voices.firstOrNull { it.lang == "en" || it.lang == "fr" } ?: voices.firstOrNull { it.lang != "ar" }

    /** Cut at sentence ends, and long ones at commas: a slow phone needs about as long to make a piece as it lasts */
    internal fun sentences(t: String): List<String> = t.split(Regex("(?<=[.!?؟…])\\s+|\\n+")).flatMap { s -> if (s.length <= 80) listOf(s) else {
        val o = ArrayList<StringBuilder>(); for (p in s.split(Regex("(?<=[,;:،؛])\\s+"))) if (o.isNotEmpty() && o.last().length + p.length < 80) o.last().append(' ').append(p) else o += StringBuilder(p); o.map { it.toString() } } }
        .map { s -> s.trim().dropWhile { it in ",،.!?؟;؛: " } }.filter { s -> s.any { it.isLetterOrDigit() } }

    /** A change that makes voices of different makers equally loud ([db] = [com.taocrypt.micmask.RecInfo.loudness]) */
    fun gain(db: Float) = if (db < -60f) 1f else Math.pow(10.0, ((-19f - db) / 20f).toDouble()).toFloat().coerceIn(0.5f, 2f)
}
