/*
 * Makes core/…/VoiceShapes.kt, the sound shapes "Rebuild the voice" puts a voice together from: `run.sh codebook <output file> [number of shapes]`.
 * k-means, for each of VoiceRebuilder.PARTS on its own, over the band levels of all loud frames of the LibriSpeech speakers (CC BY 4.0, credited in NOTICE.md).
 */
import micmask.core.FormantEnvShifter
import micmask.core.VoiceRebuilder
import java.io.File

fun codebookMain(a: Array<String>) {
    val dim = VoiceRebuilder.BANDS; val k = a.getOrNull(4)?.toInt() ?: 256; val r = java.util.Random(7)
    val files = File(a[1]).listFiles()!!.filter { it.isDirectory }.sortedBy { it.name }.flatMap { s -> s.walk().filter { it.extension == "flac" }.sortedBy { it.name }.toList().let { l -> List(6) { l[it * l.size / 6] } } }
    val x = files.parallelStream().map { f ->
        val w = up3(flac(f)).let { it.copyOf(minOf(it.size, SR * 8)) }; val out = ArrayList<FloatArray>()
            val e = FormantEnvShifter(SR, iters = 6, smooth = 0.3, lifterMax = SR / 400); e.setShape(FloatArray(4), FloatArray(4), rebuild = true)
            var top = -200.0; val b = FloatArray(HOP); var i = 0
            while (i + HOP <= w.size) { System.arraycopy(w, i, b, 0, HOP); e.process(b); top = maxOf(top, e.rebuilder.level)
                if (e.rebuilder.level > top - 38) out += FloatArray(dim) { e.rebuilder.shape[it].toFloat() }; i += HOP }
        out
    }.toList().flatten().shuffled(r).take(100_000)
    val c = Array(k) { x[it].copyOf() }
    for ((lo, hi) in VoiceRebuilder.PARTS.toList().zipWithNext()) {
    fun dist(p: FloatArray, q: FloatArray): Float { var d = 0f; for (i in lo until hi) { val v = p[i] - q[i]; d += v * v }; return d }
    repeat(15) { round ->
        val at = IntArray(x.size); val err = java.util.concurrent.atomic.DoubleAdder()
        java.util.stream.IntStream.range(0, x.size).parallel().forEach { i -> val j = c.indices.minBy { dist(c[it], x[i]) }; at[i] = j; err.add(dist(c[j], x[i]).toDouble()) }
        val n = IntArray(k); for (q in c) q.fill(0f, lo, hi); for (i in x.indices) { n[at[i]]++; for (d in lo until hi) c[at[i]][d] += x[i][d] }
        for (j in 0 until k) if (n[j] == 0) x[r.nextInt(x.size)].copyInto(c[j], lo, lo, hi) else for (d in lo until hi) c[j][d] /= n[j]
        if (round == 14) println("bands $lo until $hi: ${x.size} frames, ${"%.2f".format(kotlin.math.sqrt(err.sum() / x.size / (hi - lo)))} dB off per band")
    }
    }
    // 1 dB steps from −48 as one character each; '\' would need escaping
    val text = c.joinToString("") { q -> q.joinToString("") { v -> ('0' + (Math.round(v) + 48).coerceIn(0, 78)).let { ch -> if (ch == '\\') "]" else ch.toString() } } }
    File(a[3]).writeText("package micmask.core\n\n/**\n * $k sound shapes for [VoiceRebuilder], ${VoiceRebuilder.BANDS} band levels each in dB, learned from 26 LibriSpeech speakers\n * (CC BY 4.0, see NOTICE.md) by tools/anoneval/Codebook.kt. Generated: don't edit.\n */\ninternal object VoiceShapes {\n    val ALL: IntArray by lazy { TEXT.map { it - '0' - 48 }.toIntArray() }\n    private const val TEXT =\n" +
        text.chunked(dim * 7).joinToString(" +\n") { "        \"$it\"" } + "\n}\n")
}
