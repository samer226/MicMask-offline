package com.taocrypt.micmask.speech

/**
 * Lebanese the way people type it, "kifak, shu 3am ta3mel" or "كيفك شو عم تعمل" → Arabic letters with all vowel marks, so that a synthetic voice says it right without guessing.
 * [words] = assets/speech/lebanese.txt (tools/lebanese_words.py): how each word sounds, most frequent first, and behind the hand-written ones how it is typed.
 * A typed word is compared by sound with all that have the same consonants; what isn't found is spelled out letter by letter.
 */
class Arabizi(words: List<String>) {
    private val sounds = ArrayList<String>(words.size)
    private val typed = HashMap<String, Int>(); private var own = 0
    /** Which words have which consonants: hash of [bones] and number of the word, sorted. No strings, so that a slow phone reads 32,000 words in a moment */
    private val byBones: LongArray
    private val mixed = java.util.BitSet()
    private val memo = HashMap<String, Hit?>()

    init {
        val b = LongArray(words.size + 4000); var m = 0
        for (l in words) if (l.isNotEmpty()) {
            val n = sounds.size; val e = l.indexOf(' ')
            if (l[0] == '+') mixed.set(n); sounds += l.substring(if (l[0] == '+') 1 else 0, if (e < 0) l.length else e)
            b[m++] = bones(sounds[n]).toLong() shl 32 or n.toLong()
            if (e > 0) own = n + 1
            if (e > 0) for (t in l.substring(e + 1).split(' ')) { typed.putIfAbsent(t, n); if (m < b.size) b[m++] = bones(key(t)).toLong() shl 32 or n.toLong() }
        }
        byBones = b.copyOf(m).also { it.sort() }
    }
    /** The hand-written words in Arabic letters. Not the rest: without vowels too many look the same ("سوق" = market or drive), there [VowelMarks] goes by the sentence */
    private val byScript by lazy { HashMap<String, Int>(own * 2).also { h -> typed.forEach { (t, n) -> if (t[0] > '\u0600') h[bare(t)] = n }; for (n in 0 until own) { val r = sounds[n]; val a = bare(arabic(r) + if (r.last() == 'e') "ا" else ""); h.putIfAbsent(a, n); if (a.startsWith('ا')) h.putIfAbsent("ء" + a.drop(1), n) } } }

    /** A word found: how it sounds in our notation, and how far that is from the typing (0 = the same); [mixed] = an English or French word that Lebanese people use */
    class Hit(val say: String, val far: Float, val mixed: Boolean = false)

    /** The best word for Latin typing, null = none sounds like it */
    @Synchronized fun find(w: String): Hit? = w.lowercase().replace('’', '\'').let { l -> memo.getOrPut(l) { if (memo.size > 2000) memo.clear(); search(l) } }
    private fun search(l: String): Hit? {
        typed[l]?.let { return Hit(sounds[it], 0f, mixed[it]) }
        val k = key(l); val twice = DOUBLE.containsMatchIn(l); var best = whole(k, twice); if (best != null && best.far < 0.2f) return best
        // "beit" + "ak", "siyyar(a)" + "t" + "e": the ending of a possession or an object
        for ((e, a) in ENDINGS) if (k.length > e.length + 2 && k.endsWith(e)) {
            val stem = k.dropLast(e.length); val h = whole(stem, twice) ?: continue; val f = h.far + 0.15f
            if (h.far < 0.35f && f < (best?.far ?: 9f) && h.say.last() !in "aeiuāīū") best = Hit(h.say + a, f)
        }
        for ((e, a) in ENDINGS) if (k.length > e.length + 3 && k.endsWith("t$e")) for (v in "ia") {
            val h = whole(k.dropLast(e.length + 1) + v, twice) ?: continue; if (h.far < 0.2f && h.say.last() in "ae" && h.far + 0.3f < (best?.far ?: 9f)) best = Hit(h.say.dropLast(1) + (if (a[0] in VOWELS) "t" else "it") + a, h.far + 0.3f) }
        return best
    }
    private fun whole(k: String, twice: Boolean): Hit? {
        val bare = k.none { it in "aiuEO" }; var at = -1; var far = 9f
        val h = bones(k).toLong() shl 32; var i = byBones.binarySearch(h).let { if (it < 0) -it - 1 else it }
        while (i < byBones.size && byBones[i] shr 32 == h shr 32) { val n = byBones[i++].toInt(); val f = far(k, sound(sounds[n]), bare) + 0.2f * n / sounds.size + if (DOUBLE.containsMatchIn(sounds[n]) == twice) 0f else 0.12f; if (f < far) { far = f; at = n } }
        return if (at >= 0 && far <= if (bare) 0.35f + 0.13f * k.length else 0.3f + 0.05f * k.length) Hit(sounds[at], far, mixed[at]) else null
    }

    /** One Latin word → Arabic letters with marks. [foreign] = it is an English or French word: then only a close match counts */
    fun toArabic(w: String, foreign: Boolean = false): String {
        val l = w.lowercase().replace('’', '\''); if (l in ALONE) return FRONT.first { it.first == if (l == "wa") "w" else if (l == "bi") "b" else l }.second
        val h = find(l)?.takeIf { !foreign || it.far < 0.25f }; if (h != null && h.far < 0.3f) return arabic(h.say)
        // el-, b-, w- … written together with the word
        for ((p, a) in FRONT) if (l.startsWith(p) && l.length > p.length + 1) { val r = l.substring(p.length).trimStart('-'); val f = find(r)
            if (r.length > 1 && (p.endsWith("-") || f != null && f.far < (if (a.endsWith("ل")) 0.5f else 0.3f) && r.length > 2)) return a + (f?.let { arabic(it.say) } ?: spell(r)) }
        return h?.let { arabic(it.say) } ?: spell(l)
    }

    /** An everyday word in Arabic letters without marks → with marks as it is said in Lebanon; null = not known */
    fun marks(w: String): String? {
        val b = bare(w); byScript[b]?.let { return arabic(sounds[it]) }
        for ((p, a) in SCRIPT_FRONT) if (b.startsWith(p) && b.length > p.length + 1) byScript[b.substring(p.length)]?.let { return a + arabic(sounds[it]) }
        return null
    }

    companion object {
        private const val VOWELS = "aiueoāīūēō"; private const val SH = "\u0651"
        /** Words that only the dialect has: then the whole text is said the Lebanese way */
        private val DIALECT = ("شو بدي بدك بدو بدها بدنا بدكن بدن عم هون هونيك هلق هلأ ليش وين كيفك كيفكن منيح منيحة كتير مش مو هيدا هيدي هيدول هيك شوي شوية لسا لسه ليك تعا تعي بكرا مبارح امتى إيمتى أيمتى قديش أديش شلونك يلا عنجد حدا " +
            "هاد هاي هاد هدول إلي إلك معليش ماشي خلص بس نحنا انتو إنتو مين كمان بعدين ايه إيه لهلق رح راح بحبك جايي عندي عندك فيي فيك مافي متل مشان منشان عشان").split(' ').toSet()
        fun isLebanese(text: String) = WORD.findAll(text).any { it.value in DIALECT }
        private val WORD = Regex("[\\p{L}\\p{M}]+")

        /** Letters without marks; the ways to write hamza, ق (said like a hamza) and the ending ة become one */
        internal fun bare(w: String): String {
            val s = buildString { for (c in w) when (c) { in '\u064B'..'\u0652', 'ـ' -> {}; 'أ', 'إ', 'آ', 'ا' -> append(if (c == 'ا' || isEmpty()) 'ا' else 'ء'); 'ؤ', 'ئ', 'ق' -> append('ء'); 'ى', 'ة' -> append('ا'); else -> append(c) } }
            return if (s.length > 2 && s.last() == 'ه') s.dropLast(1) + 'ا' else s
        }

        /** The article and the one-letter words, which Arabic writes together with the next word: "el bank", "3al beit" */
        fun isFront(w: String) = w.lowercase() in ALONE
        private val ALONE = setOf("el", "il", "al", "l", "bel", "bil", "lal", "3al", "w", "wa", "b", "bi", "3a", "ha", "ta", "hal")
        private val FRONT = listOf("bel" to "بِلْ", "bil" to "بِلْ", "lal" to "لَلْ", "3al" to "عَلْ", "wel" to "وِلْ", "hal" to "هَلْ", "el" to "ال", "il" to "ال", "al" to "ال", "l" to "لْ", "w" to "وْ", "b" to "بِ", "3a" to "عَ", "ha" to "حَ", "ta" to "تَ")
            .let { f -> f.map { it.first + "-" to it.second } + f }
        private val SCRIPT_FRONT = listOf("وال" to "وِلْ", "بال" to "بِلْ", "عال" to "عَلْ", "هال" to "هَلْ", "لل" to "لَلْ", "ال" to "ال", "و" to "وْ", "ع" to "عَ", "ل" to "لَ", "ب" to "بِ", "ف" to "فَ")
        private val DOUBLE = Regex("([^aeiou])\\1")
        private val ENDINGS = listOf("ak" to "ak", "ik" to "ik", "kun" to "kun", "u" to "u", "na" to "na", "un" to "un", "a" to "a", "ni" to "ni", "i" to "i", "lak" to "lak", "lik" to "lik", "li" to "li", "lu" to "lu", "la" to "la", "lna" to "lna")

        // ---- sounds, one letter each: H ح, x خ, S ش, 3 ع, G غ, 2 ء; E = ē/ay, O = ō/aw. Length and emphasis don't count, few people type them
        private val ROMAN = mapOf('ḥ' to 'H', 'ḵ' to 'x', 'š' to 'S', 'ʕ' to '3', 'ḡ' to 'G', 'ʔ' to '2', 'ṭ' to 't', 'ṯ' to 't', 'ḍ' to 'd', 'ḏ' to 'd', 'ẓ' to 'z', 'ṣ' to 's', 'v' to 'f', 'p' to 'b', 'c' to 'k',
            'ā' to 'a', 'ī' to 'i', 'e' to 'i', 'ū' to 'u', 'o' to 'u', 'ē' to 'E', 'ō' to 'O')
        /** Of a word in the dictionary */
        internal fun sound(r: String) = tidy(CharArray(r.length) { ROMAN[r[it]] ?: r[it] }.concatToString())
        private val LATIN = listOf("x" to "ks", "7'" to "x", "3'" to "G", "6'" to "z", "9'" to "d", "gh" to "G", "kh" to "x", "tch" to "S", "ch" to "S", "sh" to "S", "th" to "t", "dh" to "d", "ou" to "u", "oo" to "u", "ee" to "i", "ei" to "E", "ey" to "E", "ai" to "ay", "au" to "aw",
            "8" to "G", "5" to "x", "7" to "H", "9" to "s", "6" to "t", "c" to "k", "p" to "b", "v" to "f", "e" to "i", "o" to "u", "é" to "i", "è" to "i", "ê" to "i", "ç" to "s", "â" to "a", "à" to "a", "î" to "i", "ï" to "i", "ô" to "u", "û" to "u", "ù" to "u")
        /** Of a word as it was typed */
        internal fun key(w: String): String { var s = w.lowercase().replace('’', '\''); for ((a, b) in LATIN) if (a[0] in s) s = s.replace(a, b); return tidy(s.filter { it in 'a'..'z' || it in "HxSG32EO" }) }
        /** Doubled letters once, ay / aw as one sound, no hamza at the start */
        private fun tidy(s: String): String {
            val o = StringBuilder(s.length); var i = 0
            while (i < s.length) { val c = s[i]; val n = s.getOrNull(i + 1)
                if (c == 'a' && (n == 'y' || n == 'w')) { var j = i + 1; while (s.getOrNull(j) == n) j++; if (j == s.length || s[j] !in "aiuEO") { o.append(if (n == 'y') 'E' else 'O'); i = j; continue } }
                if (o.isEmpty() || o.last() != c) o.append(c); i++ }
            return if (o.length > 1 && o[0] == '2') o.substring(1) else o.toString()
        }
        private val TABLE = CharArray(0x2000) { ROMAN[it.toChar()] ?: it.toChar() }
        /** A number for the consonants everybody types; [w] = a sound or a word of the dictionary */
        private fun bones(w: String): Int { var h = 7; var last = ' '
            for (x in w) { val c = if (x.code < 0x2000) TABLE[x.code] else x; if (c != last && c !in "aiuEO23ywqhH_") h = h * 31 + (if (c == 'G') 'g' else c).code; last = c }
            return h }

        /** How different two words with the same bones sound; [noVowels] = typed without any ("t3ml"), which is no mistake then */
        internal fun far(t: String, d: String, noVowels: Boolean): Float {
            val n = d.length; var a = FloatArray(n + 1); val drop = if (noVowels) 0.15f else 0.45f
            fun miss(j: Int): Float = when (d[j]) { 'a', 'i', 'u' -> drop; 'E', 'O' -> drop + 0.3f; '2' -> 0.2f; '3' -> 0.6f; 'h' -> if (j == n - 1) 0.1f else 1.5f; 'H' -> 2f; 'y', 'w' -> 0.8f; else -> 3f }
            for (j in 0 until n) a[j + 1] = a[j] + miss(j)
            for (i in t.indices) { val b = FloatArray(n + 1); val x = t[i]; val extra = when (x) { 'a', 'i', 'u' -> 0.4f; 'h' -> if (i == t.length - 1) 0.1f else 1.5f; '2' -> 0.6f; '3' -> 2f; 'E', 'O', 'y', 'w' -> 0.8f; else -> 3f }
                b[0] = a[0] + extra
                for (j in 0 until n) b[j + 1] = minOf(a[j] + swap(x, d[j]), a[j + 1] + extra, b[j] + miss(j)); a = b }
            return a[n]
        }
        private fun swap(t: Char, d: Char): Float = if (t == d) 0f else when ("$t$d") { "hH" -> 0.15f; "iE", "uO" -> 0.1f; "ia" -> 0.3f; "ai" -> 0.35f; "aE", "Ea", "Oa" -> 0.4f; "aO", "Ei", "Ou" -> 0.35f; "ui", "iu" -> 0.45f; "ua", "au" -> 0.7f
            "yi", "wu", "yE", "wO" -> 0.15f; "gG" -> 0.2f; "2q", "q2" -> 0.15f; "Hh" -> 1f; else -> 3f }

        // ---- how it sounds → Arabic letters with a mark on every one, which the voice reads as they are
        private val LETTER = mapOf('b' to "ب", 't' to "ت", 'j' to "ج", 'ḥ' to "ح", 'ḵ' to "خ", 'd' to "د", 'ḏ' to "ذ", 'r' to "ر", 'z' to "ز", 's' to "س", 'š' to "ش", 'ṣ' to "ص", 'ḍ' to "ض", 'ṭ' to "ط", 'ẓ' to "ظ", 'ʕ' to "ع", 'ḡ' to "غ",
            'f' to "ف", 'q' to "ق", 'k' to "ك", 'l' to "ل", 'm' to "م", 'n' to "ن", 'h' to "ه", 'w' to "و", 'y' to "ي", 'ʔ' to "ء", 'ṯ' to "ث", 'g' to "ك", 'v' to "ف", 'p' to "ب", 'c' to "ك")
        private val MARK = mapOf('a' to "\u064E", 'i' to "\u0650", 'e' to "\u0650", 'u' to "\u064F", 'o' to "\u064F", 'ā' to "\u064Eا", 'ī' to "\u0650ي", 'ū' to "\u064Fو", 'ē' to "\u064Eي\u0652", 'ō' to "\u064Eو\u0652")
        fun arabic(r: String): String = r.split('_').joinToString(" ") { w -> buildString {
            var i = 0
            while (i < w.length) { val c = w[i]
                if (c in VOWELS) { append(if (i > 0) "ء" else if (c in "ieī") "إ" else "أ"); append(vowel(c, i == w.length - 1)); i++; continue }
                val l = LETTER[c]; if (l == null) { i++; continue }
                val twice = w.getOrNull(i + 1) == c; if (twice) i++; val v = w.getOrNull(i + 1)?.takeIf { it in VOWELS }
                append(if (c == 'ʔ' && isEmpty()) (if (v != null && v in "ieī") "إ" else "أ") else l)
                if (twice) append(SH); append(if (v == null) "\u0652" else vowel(v, i + 1 == w.length - 1)); i += if (v == null) 1 else 2 }
        } }
        /** The short vowel at the end of a word is written long, except the "e" of "shaghle" */
        private fun vowel(v: Char, last: Boolean) = MARK.getValue(if (!last) v else when (v) { 'a' -> 'ā'; 'i' -> 'ī'; 'u', 'o' -> 'ū'; else -> v })

        /** A word that isn't in the dictionary, letter by letter. Long vowels: written double, and before a last single consonant when all are short ("ktir", "sabah", "ta3ban", but not "maktab") */
        internal fun spell(w: String): String {
            var s = w.lowercase().replace('’', '\''); for ((a, b) in SPELL) if (a[0] in s) s = s.replace(a, b); s = s.filter { it in LETTER || it in VOWELS }
            val n = s.length; val short = "aieuo"
            if (n >= 3 && s.none { it in "āīūēō" } && s[n - 1] !in VOWELS && s[n - 2] in short) { val many = s.count { it in short }; val v = s[n - 2]
                if (many == 1 && s[1] !in short && s[0] !in short || many > 1 && v == 'a' && (s[n - 1] == 'n' || s.getOrNull(n - 4)?.let { it in short } == true)) s = s.substring(0, n - 2) + (when (v) { 'a' -> 'ā'; 'u', 'o' -> 'ū'; else -> 'ī' }) + s[n - 1] }
            val a = arabic(s); return if (CROWD.containsMatchIn(s)) a.filter { it !in '\u064B'..'\u0652' } else a   // typed without vowels: VowelMarks guesses them
        }
        private val CROWD = Regex("[^aieuoāīūēō]{4}|^[^aieuoāīūēō]{3}|^[^aieuoāīūēō]+$")
        private val SPELL = listOf("x" to "ks", "7'" to "ḵ", "3'" to "ḡ", "6'" to "ẓ", "9'" to "ḍ", "gh" to "ḡ", "kh" to "ḵ", "tch" to "tš", "ch" to "š", "sh" to "š", "th" to "ṯ", "dh" to "ḏ", "ou" to "ū", "oo" to "ū", "ee" to "ī", "ii" to "ī", "aa" to "ā", "ei" to "ē", "ey" to "ē",
            "8" to "ḡ", "5" to "ḵ", "7" to "ḥ", "9" to "ṣ", "6" to "ṭ", "3" to "ʕ", "2" to "ʔ", "é" to "e", "è" to "e", "ê" to "ē", "ç" to "s", "â" to "ā", "à" to "a", "î" to "ī", "ï" to "i", "ô" to "ō", "û" to "ū", "ù" to "u")

        /** Digits that stand for Arabic letters inside a word: "3am", "la2", "7abibi", but not "mp3", "2nd", "5km" */
        fun hasDigits(w: String): Boolean = w.any { it.isLetter() } && w.any { it in "2356789" } && !NUMBER.matches(w.lowercase())
        private val NUMBER = Regex("\\d+h\\d+|(?!3am$)\\d+([.,:h]\\d+)*(st|nd|rd|th|am|pm|k|g|h|m|s|x|d|km|cm|mm|kg|mb|gb|tb|min|sec|up|e|er|re|eme|ème|euro|usd|ans|l|ll|p)|(mp|co|h|b|g|a|c|f|s|r|v|x|ps|covid|wifi|usb|win|ios|top)\\d+[a-z]?|[a-z]?\\d{2,}[a-z]?|b2b|b2c|p2p|k2")
    }
}
