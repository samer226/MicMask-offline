package com.taocrypt.micmask

/**
 * Validation of the form before exporting logs (pure logic, easy to unit test): title and "the specific problem you ran into" are required; the specific problem needs at least [MIN_REASON] "effective characters" and must not be padded by repetition.
 * The optional QQ number is checked by [qqValid].
 *
 * Duplicate-detection rules (case-insensitive; only letters / digits / Han characters are counted, whitespace and punctuation are not):
 * 1. **Effective character count** >= 20: only characters satisfying [Character.isLetterOrDigit] are counted (Han characters, Latin letters, digits); spaces, punctuation and emoji are not.
 * 2. **Adjacent repeats are collapsed**: the same character repeated >= 3 times in a row ("a a a a"), or the same 2-10 character segment repeated >= 2 times in a row ("ka dun ka dun ka dun", "mei sheng yin mei sheng yin")
 *    counts only once. Reduplicated words such as "xie xie", "kan kan", "QQ" (a single character twice in a row) count normally and are not penalized.
 * 3. **Separated repeated segments**: after collapsing, a segment of >= 4 characters that has already appeared in full earlier ("bian sheng mei sheng yin, zhen de, bian sheng mei sheng yin") counts as just 1 character in total.
 *    Recurrences of 3 characters or fewer ("bian sheng", "yu yin" appearing repeatedly) are normal wording and count normally.
 * 4. **Too few distinct characters**: fewer than [MIN_DISTINCT] distinct characters after deduplication (things like 'yi er yi er……' (one two one two)) is judged as padding.
 * The "effective content" after rules 2 and 3 must still be >= 20 to pass.
 */
object LogExportCheck {
    const val MIN_REASON = 20
    const val MIN_TITLE = 2
    const val MIN_DISTINCT = 8

    /** Optional QQ number: empty passes; if filled in it must be 5-12 digits (surrounding spaces ignored) */
    fun qqValid(qq: String): Boolean = qq.trim().let { it.isEmpty() || Regex("[0-9]{5,12}").matches(it) }
    /** Validation looks only at this many leading effective characters: enough to decide, without a very long description slowing down the UI on every keystroke */
    private const val SCAN_LIMIT = 600

    enum class Issue { NONE, TITLE_EMPTY, REASON_SHORT, REASON_REPEAT }

    data class Result(val issue: Issue, val reasonCount: Int) {
        val ok get() = issue == Issue.NONE
    }

    /** Effective characters (lowercased code points): letters, digits, Han characters */
    internal fun effective(s: String): List<Int> {
        val out = ArrayList<Int>()
        var i = 0
        while (i < s.length && out.size < SCAN_LIMIT) {
            val cp = s.codePointAt(i)
            if (Character.isLetterOrDigit(cp)) out += Character.toLowerCase(cp)
            i += Character.charCount(cp)
        }
        return out
    }

    /** Rule 2: adjacent repeats keep only one copy (a single character needs >= 3 in a row, a 2-10 character segment >= 2 in a row) */
    internal fun collapse(s: List<Int>): List<Int> {
        val out = ArrayList<Int>(s.size)
        var i = 0
        while (i < s.size) {
            var bestUnit = 0; var bestSpan = 0
            for (u in 1..10) {
                if (i + 2 * u > s.size) break
                var k = 1
                while (i + (k + 1) * u <= s.size && (0 until u).all { s[i + k * u + it] == s[i + it] }) k++
                val need = if (u == 1) 3 else 2
                if (k >= need && u * k > bestSpan) { bestUnit = u; bestSpan = u * k }
            }
            if (bestUnit > 0) {
                for (t in 0 until bestUnit) out += s[i + t]
                i += bestSpan
            } else { out += s[i]; i++ }
        }
        return out
    }

    /** Rule 3: a >= 4 character segment that already appeared in full earlier counts as 1 in total; stop at [cap] (enough) */
    internal fun novelty(s: List<Int>, cap: Int = Int.MAX_VALUE): Int {
        val seen = HashMap<Long, MutableList<Int>>()
        fun gram(p: Int): Long = (s[p].toLong() shl 42) xor (s[p + 1].toLong() shl 28) xor (s[p + 2].toLong() shl 14) xor s[p + 3].toLong()
        var indexed = 0   // segment start positions of 4-character segments already registered are < indexed
        var score = 0; var i = 0
        while (i < s.size && score < cap) {
            // Only register segments that lie entirely before i (source does not overlap the current one)
            while (indexed + 4 <= i) { seen.getOrPut(gram(indexed)) { ArrayList(2) } += indexed; indexed++ }
            var best = 0
            if (i + 4 <= s.size) for (j in seen[gram(i)].orEmpty()) {
                var l = 0
                while (i + l < s.size && j + l < i && s[j + l] == s[i + l]) l++
                if (l > best) best = l
            }
            score++
            i += if (best >= 4) best else 1
        }
        return score
    }

    /** Number of "effective content" characters of "the specific problem" (padding already removed by rules 2 and 3); counted up to [cap] at most */
    fun reasonCount(reason: String, cap: Int = Int.MAX_VALUE): Int = novelty(collapse(effective(reason)), cap)

    fun check(title: String, reason: String): Result {
        val raw = effective(reason)
        if (effective(title).size < MIN_TITLE) return Result(Issue.TITLE_EMPTY, minOf(raw.size, MIN_REASON))
        if (raw.size < MIN_REASON) return Result(Issue.REASON_SHORT, raw.size)
        val n = novelty(collapse(raw), MIN_REASON)
        if (n < MIN_REASON || raw.toSet().size < MIN_DISTINCT) return Result(Issue.REASON_REPEAT, n)
        return Result(Issue.NONE, n)
    }

    /** Export file name cleanup: remove characters illegal in file systems and control characters, squeeze whitespace, limit length; returns null if empty after cleaning */
    fun safeExportName(title: String): String? {
        val t = title.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").replace(Regex("\\s+"), " ").trim().trim('.', ' ', '_')
        return t.take(60).trim().ifEmpty { null }
    }

    /** Export zip base name: when a problem type is chosen it is prefixed as "[type]" so logs can be classified at a glance on receipt; if the title is empty use micmask-logs-time */
    fun exportBaseName(title: String, kind: String, ts: String): String {
        val base = safeExportName(title) ?: "micmask-logs-$ts"
        val k = safeExportName(kind) ?: return base
        return "[$k] $base"
    }
}
