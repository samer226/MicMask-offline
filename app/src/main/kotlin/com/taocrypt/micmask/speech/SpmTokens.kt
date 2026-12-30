package com.taocrypt.micmask.speech

/**
 * SentencePiece unigram tokenizer for the translation models: text → piece numbers → text, read from the `.spm` file itself.
 * The file's own character table does the clean-up (NFKC, odd spaces, control characters), so the numbers are those the models were trained with.
 * Special pieces such as `__source__` are never produced from text.
 */
class SpmTokens(spm: ByteArray) {
    private val pieces = ArrayList<String>()
    private val ids = HashMap<String, Int>()
    private var scores = FloatArray(0)
    private val byteId = IntArray(256) { -1 }                       // <0x00>…<0xFF>; -1 = the vocabulary has no byte pieces
    private val byteOf = HashMap<Int, Int>()
    private val silent = HashSet<Int>()                              // </s> and other control pieces
    private var unk = 1
    private var trie = IntArray(0); private var table = ByteArray(0)   // double array (darts-clone), the texts it points to
    private val longest: Int

    init {
        val sc = ArrayList<Float>()
        fields(spm, 0, spm.size) { no, from, to, _ ->
            if (no == 1) {
                var p = ""; var s = 0f; var type = 1
                fields(spm, from, to) { n, a, b, v -> when (n) { 1 -> p = String(spm, a, b - a, Charsets.UTF_8); 2 -> s = Float.fromBits(v.toInt()); 3 -> type = v.toInt() } }
                val id = pieces.size; pieces += p; sc += s
                when (type) {
                    1 -> ids[p] = id
                    2 -> unk = id
                    3 -> silent += id
                    6 -> p.substring(3, 5).toInt(16).let { byteId[it] = id; byteOf[id] = it }
                }
            } else if (no == 3) fields(spm, from, to) { n, a, b, v -> when (n) {
                2 -> { val size = int(spm, a); trie = IntArray(size / 4) { int(spm, a + 4 + 4 * it) }; table = spm.copyOfRange(a + 4 + size, b) }
                3, 4, 5 -> require(v == 1L) { "vocabulary with other space rules" }
            } }
        }
        scores = sc.toFloatArray(); longest = ids.keys.maxOfOrNull { it.length } ?: error("not a SentencePiece vocabulary")
    }
    private val unkScore = ids.values.minOf { scores[it] } - 10f

    /** Best split into pieces (Viterbi), without an end sign */
    fun encode(text: String): IntArray {
        val t = normalize(text); if (t.isEmpty()) return IntArray(0)
        val best = FloatArray(t.length + 1); val start = IntArray(t.length + 1) { -1 }; val id = IntArray(t.length + 1)
        fun offer(from: Int, to: Int, piece: Int, score: Float) { val s = best[from] + score; if (start[to] < 0 || s > best[to]) { best[to] = s; start[to] = from; id[to] = piece } }
        var i = 0
        while (i < t.length) {
            val one = Character.charCount(t.codePointAt(i)); var single = false
            for (n in 1..minOf(longest, t.length - i)) ids[t.substring(i, i + n)]?.let { offer(i, i + n, it, scores[it]); if (n == one) single = true }
            if (!single) offer(i, i + one, unk, unkScore)
            i += one
        }
        val back = ArrayList<Int>(); var e = t.length; var wasUnk = false
        while (e > 0) {
            val s = start[e]
            if (id[e] != unk) back += id[e]
            else if (byteId[0] >= 0) t.substring(s, e).toByteArray().reversed().forEach { back += byteId[it.toInt() and 255] }
            else if (!wasUnk) back += unk   // neighbouring unknown characters count as one
            wasUnk = id[e] == unk; e = s
        }
        return back.reversed().toIntArray()
    }

    /** Unknown pieces leave nothing behind: a voice can't speak them */
    fun decode(out: List<Int>): String {
        val b = java.io.ByteArrayOutputStream()
        for (id in out) byteOf[id]?.let { b.write(it) } ?: if (id !in silent && id != unk) b.write(pieces.getOrElse(id) { "" }.replace(SPACE, ' ').toByteArray()) else Unit
        return b.toString("UTF-8").trimStart(' ')
    }

    /** Characters through the file's table (longest match), one space between words, each word marked with ▁ in front */
    internal fun normalize(text: String): String {
        val s = text.toByteArray(); val o = java.io.ByteArrayOutputStream(s.size + 16); var i = 0
        while (i < s.size) {
            var node = 0; var len = 0; var value = 0; var k = i
            if (trie.isNotEmpty()) {
                node = offset(trie[0])
                while (k < s.size) {
                    val c = s[k].toInt() and 255; node = node xor c
                    val u = trie.getOrElse(node) { break }; if (u and (Int.MIN_VALUE or 255) != c) break
                    node = node xor offset(u); k++
                    if (u ushr 8 and 1 == 1) { len = k - i; value = trie[node] and Int.MAX_VALUE }
                }
            }
            if (len > 0) { var p = value; while (table[p] != 0.toByte()) o.write(table[p++].toInt()); i += len }
            else { do o.write(s[i++].toInt()) while (i < s.size && s[i].toInt() and 0xC0 == 0x80) }   // one whole character
        }
        val words = o.toString("UTF-8").split(' ').filter { it.isNotEmpty() }
        return if (words.isEmpty()) "" else words.joinToString("$SPACE", "$SPACE").trimEnd(SPACE)
    }

    private companion object {
        const val SPACE = '\u2581'
        fun offset(u: Int) = (u ushr 10) shl ((u and (1 shl 9)) ushr 6)
        fun int(b: ByteArray, p: Int) = (b[p].toInt() and 255) or (b[p + 1].toInt() and 255 shl 8) or (b[p + 2].toInt() and 255 shl 16) or (b[p + 3].toInt() shl 24)
        /** The fields of a protobuf message: number, where its bytes start and end, and the value of a number field */
        fun fields(b: ByteArray, from: Int, to: Int, f: (Int, Int, Int, Long) -> Unit) {
            var p = from
            fun varint(): Long { var v = 0L; var s = 0; while (true) { val c = b[p++].toInt(); v = v or ((c and 127).toLong() shl s); if (c >= 0) return v; s += 7 } }
            while (p < to) {
                val key = varint().toInt(); val a: Int
                when (key and 7) {
                    0 -> { val v = varint(); f(key ushr 3, p, p, v) }
                    1 -> p += 8
                    2 -> { val n = varint().toInt(); require(n in 0..to - p) { "broken vocabulary" }; a = p; p += n; f(key ushr 3, a, p, 0) }
                    5 -> { p += 4; f(key ushr 3, p - 4, p, int(b, p - 4).toLong()) }
                    else -> error("broken vocabulary")
                }
            }
        }
    }
}
