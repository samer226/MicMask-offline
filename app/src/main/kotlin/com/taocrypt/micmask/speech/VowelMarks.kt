package com.taocrypt.micmask.speech

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.Closeable
import java.io.File
import java.nio.LongBuffer

/**
 * Adds the vowel marks that Arabic is normally written without; a synthetic voice guesses wrong without them (measured with the Kareem voice: 52 % of the words wrong, with marks 5 %).
 * Model: libtashkeel by Musharraf Omer (MIT), bundled with the app; some milliseconds per sentence.
 */
class VowelMarks(model: File) : Closeable {
    private val env = OrtEnvironment.getEnvironment()
    private val sess: OrtSession = env.createSession(model.path, OrtSession.SessionOptions().apply { setIntraOpNumThreads(1); setInterOpNumThreads(1) })

    /** [keep] = Lebanese: words that already have marks stay as they are (else they are only a hint), and the others lose the endings of formal Arabic */
    fun add(text: String, keep: Boolean = false): String = sentences(text).joinToString("") { s ->
        val (chars, hints) = encode(s)
        if (chars.isEmpty() || !isArabic(s)) s else annotate(s, run(chars, hints)).let { if (keep) keep(s, it) else it }
    }

    private fun run(chars: LongArray, hints: LongArray): IntArray {
        fun t(a: LongArray, vararg shape: Long) = OnnxTensor.createTensor(env, LongBuffer.wrap(a), shape)
        t(chars, 1, chars.size.toLong()).use { c -> t(hints, 1, hints.size.toLong()).use { h -> t(longArrayOf(chars.size.toLong()), 1).use { l ->
            sess.run(mapOf("char_inputs" to c, "diac_inputs" to h, "input_lengths" to l)).use { r ->
                val b = (r.get("predictions").get() as OnnxTensor).byteBuffer; return IntArray(chars.size) { b.get(it).toInt() }
            } } } }
    }
    override fun close() { runCatching { sess.close() } }

    companion object {
        /** Position = the model's number for the letter; 0 pads, 2 stands for any digit */
        private const val LETTERS = "_ #!\"()-./:[]\u00AB\u00BB\u060C\u061B\u061F\u0621\u0622\u0623\u0624\u0625\u0626\u0627\u0628\u0629\u062A\u062B\u062C\u062D\u062E\u062F\u0630\u0631\u0632\u0633\u0634\u0635\u0636\u0637\u0638\u0639\u063A\u0641\u0642\u0643\u0644\u0645\u0646\u0647\u0648\u0649\u064A"
        private const val SH = "\u0651"
        private val MARKS = listOf("", "", "\u064B", "\u064C", "\u064D", "\u064E", "\u064F", "\u0650", SH + "\u064B", SH + "\u064C", SH + "\u064D", SH + "\u064E", SH + "\u064F", SH + "\u0650", "\u0652")
        private fun isMark(c: Char) = c in '\u064B'..'\u0652'
        private fun number(c: Char): Int = if (c.isDigit()) 2 else if (c == '_') -1 else LETTERS.indexOf(c)
        fun isArabic(s: String) = s.any { it in '\u0621'..'\u064A' }
        /** Every Arabic word has marks */
        internal fun complete(s: String) = s.split(' ', '\n').all { w -> !isArabic(w) || w.any(::isMark) }
        internal fun keep(typed: String, made: String): String { val a = typed.split(' '); val b = made.split(' '); return if (a.size != b.size) made else a.indices.joinToString(" ") { if (a[it].any(::isMark)) a[it] else spoken(b[it]) } }
        private val END = Regex("[\u064B-\u0650]+(?=[^\\p{L}\\p{M}]*$)"); private val TA = Regex("([\\p{L}])[\\p{M}]*\u0629[\\p{M}]*(?=[^\\p{L}\\p{M}]*$)")
        /** "al-madinati" → "al-madine", "al-akli" → "al-akl" */
        internal fun spoken(w: String) = if ('\u0629' in w) TA.replace(w) { m -> m.groupValues[1] + if (m.groupValues[1][0] in "حخعغصضطظقر") "\u064Eا" else "\u0650" } else END.replace(w, "\u0652")

        /** Cut after sentence ends and line breaks, so that one run stays short; joined they are the text again */
        internal fun sentences(t: String): List<String> = t.split(Regex("(?<=[.!?\u061F\u061B\n])")).filter { it.isNotEmpty() }.flatMap { it.chunked(1000) }

        /** The letters the model knows, and the marks the user typed behind each of them */
        internal fun encode(s: String): Pair<LongArray, LongArray> {
            val c = ArrayList<Long>(); val h = ArrayList<Long>(); var i = 0
            while (i < s.length) {
                val n = number(s[i]); var j = i + 1; while (j < s.length && isMark(s[j])) j++
                if (n >= 0) {
                    val h0 = s.substring(i + 1, j); val m = (if (SH in h0) SH else "") + h0.filter { it != SH[0] }
                    c += n.toLong(); h += if (m == SH) 15L else maxOf(1, MARKS.lastIndexOf(m)).toLong() }
                i = j
            }
            return c.toLongArray() to h.toLongArray()
        }

        internal fun annotate(s: String, marks: IntArray): String = buildString {
            var k = 0
            for (c in s) if (!isMark(c)) { append(c); if (number(c) >= 0) append(MARKS.getOrElse(marks.getOrElse(k++) { 1 }) { "" }) }
        }
    }
}
