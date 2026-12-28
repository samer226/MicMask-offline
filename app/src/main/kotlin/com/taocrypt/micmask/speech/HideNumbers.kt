package com.taocrypt.micmask.speech

/**
 * Speech mode: phone, card and account numbers, e-mail and web addresses are replaced by a neutral word before the voice says them.
 * A number is 6 or more digits in a row (written or spoken); amounts, dates and years stay.
 * One instance per session: it remembers the digits a sentence ended with, so a number said in parts is caught from the sixth digit on.
 */
class HideNumbers {
    private var carry = 0

    fun apply(text: String, lang: String): String {
        val kind = if (text.any { it in '\u0621'..'\u064A' } || lang == "ar" && text.none { it.isLetter() }) 2 else if (lang == "fr") 1 else 0
        var out = text
        for ((at, address) in find(text).asReversed()) out = out.replaceRange(at, (if (address) ADDRESS else NUMBER)[kind])
        return out
    }

    /** Where [apply] puts the neutral word, from left to right: true = an address, false = a number */
    fun find(text: String): List<Pair<IntRange, Boolean>> {
        val found = ArrayList<Pair<IntRange, Boolean>>()
        // same length as [text]: any digit (٠–٩ too) as 0–9, any space as ' '; what is found is blanked, so nothing is found twice
        var t = String(CharArray(text.length) { val c = text[it]; if (c.isDigit()) '0' + Character.digit(c, 10) else if (c.isWhitespace()) ' ' else c.lowercaseChar() })
        fun take(r: IntRange, address: Boolean) { found.add(r to address); t = t.replaceRange(r, "#".repeat(r.last - r.first + 1)) }
        for (a in ADDRESSES) a.findAll(t).toList().forEach { take(it.range, true) }
        IBAN.findAll(t).toList().forEach { m -> ibanIn(m.value)?.let { take(m.range.first until m.range.first + it, false) } }
        CARD.findAll(t).toList().forEach { m -> if (luhn(m.value.filter { it.isDigit() }) && !YEARS.matches(m.value)) take(m.range, false) }
        numbers(DATE.replace(t) { "#".repeat(it.value.length) }).forEach { found.add(it to false) }
        return found.sortedBy { it.first.first }
    }

    private class Tok(val s: String, val from: Int, val to: Int)
    /** [digits] = those since the last "hundred", "thousand" … ([since]): an amount never has six after it */
    private class Run(val from: Int, var to: Int) { var since = from; var digits = 0; var groups = 0; var amount = false; var dictated = false }

    private fun numbers(n: String): List<IntRange> {
        val toks = TOKEN.findAll(n).map { Tok(it.value, it.range.first, it.range.last + 1) }.toList()
        if (toks.isEmpty()) return emptyList()
        val runs = ArrayList<Run>()
        var run: Run? = null; var ten = 0; var unit = false; var times = 1; var first = -1; var last = -1; var word = ""
        fun close() { run?.let { runs.add(it) }; run = null; ten = 0; unit = false; times = 1 }
        for ((i, k) in toks.withIndex()) {
            val s = k.s
            val w = if (s.length > 2 && s[0] == 'و' && s.substring(1) in NUMBER_WORDS) s.substring(1) else s
            val digit = s.last() in '0'..'9'
            val r = run
            if (!digit && w !in NUMBER_WORDS) {
                if (r == null) { times = TIMES[s] ?: 1; continue }
                val spaced = k.to < n.length && n[k.to] == ' '
                when {
                    s in JOINS || s == "et" && ten > 0 || s == "و" && unit -> {}
                    // "06, 12, 34" and "four, one, two" go on; "20, 30, 40 chairs" does not, nor what follows a complete number
                    (s == "," || s == "،" || s == ".") && (!spaced || r.dictated && r.digits < 10 || s != "." && ten == 0 && unit) -> { ten = 0; unit = false }
                    s in TIMES -> times = TIMES.getValue(s)
                    else -> close()
                }
                continue
            }
            val v = if (digit) 0 else NUMBER_WORDS.getValue(w)
            // "06 12 34 56 78, mille mercis" ends before "mille"; "zero seven seven zero zero, nine hundred, one two three" goes on
            if (v < 0 && r != null && r.digits >= 6 && toks.drop(i + 1).firstOrNull { it.s !in JOINS && it.s != "," && it.s != "،" }?.s.let { it == null || it.last() !in '0'..'9' && it !in NUMBER_WORDS }) close()
            val c = run ?: Run(k.from, k.to).also { run = it; if (first < 0) first = i }
            c.to = k.to; c.groups++; last = i
            val zero = if (digit) (s[0] == '0' || s[0] == '+') && !(s == "0" && DECIMAL.find(n, k.from)?.range?.first == k.from) else v == 0
            if (zero && c.digits == 0 && !c.amount) c.dictated = true
            val add: Int
            when {
                digit -> { add = s.count { it != '+' }; unit = add == 1; ten = 0 }
                v < 0 -> { add = 0; if (c.digits < 6) { c.amount = true; c.digits = 0; c.since = k.to }; ten = 0; unit = false }
                v < 10 -> { add = if (ten > 0) 0 else 1; unit = ten == 0; ten = 0 }
                // "soixante-dix" and "خمسة عشر" are two digits in all
                v < 20 -> { add = if (ten == 60 || ten == 80) 0 else if (unit && w.startsWith("عشر")) 1 else 2; unit = false; ten = if (w == "dix") 10 else 0 }
                // "quatre-vingt" and "خمسة وثلاثين" too
                else -> { val four = word == "quatre" && w.startsWith("vingt"); add = if (unit && (four || w != s)) 1 else 2; ten = if (unit && four) 80 else v; unit = false }
            }
            c.digits += add * times; times = 1; word = w
        }
        close()

        val head = runs.firstOrNull()?.takeIf { first == 0 }
        val end = runs.lastOrNull()?.takeIf { toks.drop(last + 1).all { it.s in END } }
        val before = if (head != null) carry else 0
        val joined = head != null && before > 0 && before + head.digits >= 6 && (head.digits >= 3 || head === end)
        carry = if (end == null || end.amount) 0 else if (end === head && before > 0) before + end.digits
            else if (end.dictated && end.digits >= 2 || end.groups >= 2 && end.digits >= 3) end.digits else 0
        return runs.filter { joined && it === head || it.digits >= 6 && !keep(it, n, toks) }.map { (if (it.from > 0 && n[it.from - 1] == '(') it.from - 1 else it.from) until it.to }   // "(212) 555-0147"
    }

    /** An amount or years, although it has six digits */
    private fun keep(r: Run, n: String, toks: List<Tok>): Boolean {
        val w = n.substring(r.since, r.to).trim(); val d = w.filter { it.isDigit() }
        if (r.dictated || w.any { it.isLetter() } || d.length in 13..19 && luhn(d)) return false
        return THOUSANDS.matches(w) || DECIMAL.matches(w) || YEARS.matches(w) || w == d && d.endsWith("000") ||
            toks.lastOrNull { it.to <= r.from }?.s in UNITS || toks.firstOrNull { it.from >= r.to }?.s in UNITS
    }

    companion object {
        private val NUMBER = listOf("number", "numéro", "رقم")
        private val ADDRESS = listOf("address", "adresse", "عنوان")
        private const val TLD = "com|net|org|fr|de|uk|io|ma|dz|tn|eg|sa|ae|ch|be|ca|edu|gov|info"
        // START, ++ and the limits like {0,8}: odd typed text must not take seconds or overflow the stack
        private const val PART = """[\p{L}\p{M}\p{N}_'’-]++"""
        private const val START = """(?iu)(?<![\p{L}\p{M}\p{N}_'’-])"""
        /** An e-mail address with a spoken "at" or "dot". English says "at some point be…", so "at" with "point" needs one of the common endings */
        private fun mail(at: String, dot: String, ends: String) = Regex("""$START$PART(?:(?:[.+]|\s+(?:$dot|underscore|dash|hyphen|tiret(?: (?:du )?bas)?)\s+)$PART){0,8}+""" +
            """(?:\s*@\s*|\s+(?:$at)\s+)$PART(?:(?:\.|\s+(?:$dot)\s+)$PART){0,8}(?:\.|\s+(?:$dot)\s+)(?:$ends|كوم|نت)(?![\p{L}\p{N}])""")
        private val ADDRESSES = listOf(
            mail("at", "dot", "$TLD|me|co"), mail("arobase|آت|أت", "point|dot|نقطة", "$TLD|me|co"), mail("at", "point", "com|net|org|fr"),
            Regex("""$START$PART(?:[.+]$PART){0,8}+@$PART(?:\.$PART)++"""),
            Regex("""(?iu)(?:https?://|www\.)[^\s,]*[^\s,.!?]"""),
            Regex("""$START(?:$PART(?:\.|\s+dot\s+)){1,8}(?:$TLD)(?![\p{L}\p{N}])(?:/[^\s,]*[^\s,.!?])?"""),
            Regex("""$START(?:$PART(?:\.|\s+(?:dot|point|نقطة)\s+)){1,8}(?:com|net|org|fr|كوم)(?![\p{L}\p{N}])"""))
        private val IBAN = Regex("""(?<![\p{L}\p{N}])[a-z]{2}\d{2}(?: ?[a-z0-9]){11,30}""")
        /** Said in groups of four, whatever stands between them */
        private val CARD = Regex("""(?<!\d)\d{4}(?:[ ,.-]{1,2}\d{4}){3}(?!\d)""")
        /** Not the start of "06.12.34.56.78" */
        private val DATE = Regex("""(?<!\d)(?<!\d[./-])(?:\d{1,2}([./-])\d{1,2}\1(?:19|20)?\d\d|(?:19|20)\d\d([./-])\d\d?\2\d\d?)(?![./-]?\d)""")
        private val TOKEN = Regex("""\+?\d+|[\p{L}\p{M}]+|[^\s]""")
        private val THOUSANDS = Regex("""\d{1,3}(?:(?:,\d{3})++(?:\.\d+)?|(?:\.\d{3})++(?:,\d+)?|(?: \d{3})++(?<=000))""")
        private val DECIMAL = Regex("""\d+[.,]\d{1,2}""")
        private val YEARS = Regex("""(?:19|20)\d\d(?:\D++(?:19|20)\d\d)++""")
        private val END = setOf(".", "!", "?", "…", "؟", ",", "،", "-")
        /** May stand inside a number: signs and hesitation */
        private val JOINS = setOf("-", "‑", "–", "(", ")", "/", "um", "uh", "er", "euh")
        private val UNITS = setOf("€", "$", "£", "euro", "euros", "dollar", "dollars", "pound", "pounds", "dirham", "dirhams", "dinar", "dinars", "franc", "francs", "yen", "usd", "eur",
            "people", "personnes", "habitants", "inhabitants", "km", "steps", "دولار", "يورو", "درهم", "ريال", "دينار", "جنيه", "شخص", "نسمة")
        private val TIMES = mapOf("double" to 2, "triple" to 3)
        /** Word → its value as far as counting digits needs it; -1 = hundred, thousand…: then it is an amount */
        private val NUMBER_WORDS: Map<String, Int> = HashMap<String, Int>().apply {
            fun add(v: Int, words: String) = words.split(' ').forEach { put(it, v) }
            add(0, "zero oh zéro صفر")
            add(1, "one two three four five six seven eight nine un une deux trois quatre cinq sept huit neuf واحد واحدة اثنين إثنين اثنان اثنا اثني إثنا اتنين تنين جوج ثلاثة ثلاث تلاتة أربعة اربعة أربع ربعة خمسة خمس ستة ست سبعة سبع ثمانية ثماني تمانية تمنية تسعة تسع")
            add(10, "ten eleven twelve thirteen fourteen fifteen sixteen seventeen eighteen nineteen dix onze douze treize quatorze quinze seize عشرة عشر")
            add(20, "twenty vingt vingts عشرين عشرون"); add(30, "thirty trente ثلاثين ثلاثون تلاتين"); add(40, "forty quarante أربعين اربعين أربعون ربعين"); add(50, "fifty cinquante خمسين خمسون")
            add(60, "sixty soixante ستين ستون"); add(70, "seventy septante سبعين سبعون"); add(80, "eighty huitante octante ثمانين ثمانون تمانين"); add(90, "ninety nonante تسعين تسعون")
            add(-1, "hundred thousand million billion cent cents mille million millions milliard milliards مئة مائة مية ميتين مئتين مئتان ألف الف ألفين ألفان آلاف مليون مليار")
        }

        private fun luhn(d: String) = d.reversed().mapIndexed { i, c -> val v = c - '0'; if (i % 2 == 0) v else if (v > 4) v * 2 - 9 else v * 2 }.sum() % 10 == 0

        /** Length of the IBAN at the start of [s] (it may be followed by ordinary words), null if the check sum fits nowhere */
        private fun ibanIn(s: String): Int? {
            for (end in s.length downTo 15) {
                if (end < s.length && s[end] != ' ') continue
                val c = s.substring(0, end).filter { it != ' ' }
                if (c.length !in 15..34) continue
                var m = 0
                for (ch in c.drop(4) + c.take(4)) { val v = Character.digit(ch, 36); m = (m * (if (v > 9) 100 else 10) + v) % 97 }
                if (m == 1) return end
            }
            return null
        }
    }
}
