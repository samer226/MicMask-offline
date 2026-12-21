/*
 * The output filter's bands, alone and on top of anonymity profiles: `run.sh bands [VoicePresets.ALL indices, -1 = unchanged voice]`.
 *   naive%     how often CAM++ names the right speaker from normal reference recordings (26 speakers, guessing 4 %)
 *   informed%  the attacker knows the band: reference recordings through the same filter, faint noise over the digital silence outside it
 *   undo+inf%  the same after running the profile's settings backwards (see Presets.kt)
 *   WER%       words Vosk gets wrong, as is and with the same noise added; dB = loudness lost to the filter
 */
import com.taocrypt.micmask.*
import com.taocrypt.micmask.inject.*
import java.io.File
import kotlin.math.*

fun filt(x: FloatArray, b: Triple<Float, Float, Boolean>?): FloatArray { if (b == null) return x
    return OutFilter(SR).also { it.set(FxChain.neutral().also { p -> OutFilter.put(p, b.first, b.second, false, b.third) }) }.offline(x) }

/** Attacker fills the digital silence around the band with faint white noise, 30 dB below the voice */
fun fill(x: FloatArray): FloatArray { val g = java.util.Random(3); val a = sqrt(x.sumOf { (it * it).toDouble() } / x.size) * 0.0316; return FloatArray(x.size) { (x[it] + a * g.nextGaussian()).toFloat() } }

fun bandsMain(a: Array<String>) {
    val pool = java.util.concurrent.LinkedBlockingQueue<SpeakerEmbedder>().also { q -> repeat(6) { q += SpeakerEmbedder(File(a[0]), 1) } }
    fun emb(x: FloatArray): FloatArray? { val e = pool.take(); try { return emb(e, x) } finally { pool += e } }
    val spk = File(a[1]).listFiles()!!.filter { it.isDirectory }.sortedBy { it.name }
    val files = spk.map { s -> s.walk().filter { it.extension == "flac" && it.length() > 110_000 }.sortedBy { it.name }.toList().let { l -> listOf(l.first(), l[l.size / 4], l[l.size / 2], l[l.size * 3 / 4], l.last()) } }
    val utts = files.map { l -> l.map { up3(flac(it)).let { x -> x.copyOf(min(x.size, SR * 8)) } } }
    val test = files.map { l -> up3(flac(l[3])).let { x -> x.copyOf(min(x.size, SR * 16)) } }
    val text = File(a[1]).walk().filter { it.name.endsWith(".trans.txt") }.flatMap { it.readLines() }.associate { it.substringBefore(' ') to it.substringAfter(' ').lowercase().split(' ') }
    val ref = files.map { l -> text[l[3].nameWithoutExtension]!! }
    val vosk = org.vosk.Model("dl/vosk/vosk-model-small-en-us-0.15")
    fun wer(y48: FloatArray, words: List<String>): Pair<Int, Int> {
        val y = FloatArray(y48.size / 3) { (y48[3 * it] + y48[3 * it + 1] + y48[3 * it + 2]) / 3f }
        val pk = y.maxOf { abs(it) }.coerceAtLeast(1e-3f)
        val b = ByteArray(y.size * 2); for (k in y.indices) { val v = (y[k] / pk * 0.8f * 32767).toInt(); b[2 * k] = v.toByte(); b[2 * k + 1] = (v shr 8).toByte() }
        val rec = org.vosk.Recognizer(vosk, 16000f); val got = StringBuilder(); var o = 0
        while (o < b.size) { val c = b.copyOfRange(o, min(o + 8000, b.size)); if (rec.acceptWaveForm(c, c.size)) got.append(voskText(rec.result)).append(' '); o += 8000 }
        got.append(voskText(rec.finalResult)); rec.close()
        return editDistance(words, got.toString().trim().split(Regex(" +")).filter { it.isNotEmpty() }) to words.size
    }
    fun rms(x: FloatArray) = 10 * log10(x.sumOf { (it * it).toDouble() } / x.size)
    val enr0 = utts.parallelStream().map { u -> SpeakerGate.meanRef(u.take(3).map { emb(it)!! }).first }.toList()
    val srcHz = utts.map { u -> u.take(3).map { f0(it) }.filter { it > 0 }.sorted().let { it[it.size / 2] } }
    fun top1(es: List<FloatArray?>, enr: List<FloatArray>): Float { var hit = 0; var tot = 0
        es.forEachIndexed { i, t -> if (t != null) { tot++; val s = enr.map { SpeakerFbank.cosine(it, t) }; if (s.indices.maxBy { s[it] } == i) hit++ } }; return 100f * hit / max(1, tot) }
    val bands = linkedMapOf<String, Triple<Float, Float, Boolean>?>("full" to null, "300-3400 cut" to Triple(300f, 3400f, true), "700-1900 soft" to Triple(700f, 1900f, false),
        "700-1900 cut" to Triple(700f, 1900f, true), "800-1900 cut" to Triple(800f, 1900f, true), "700-1500 cut" to Triple(700f, 1500f, true),
        "1000-2000 cut" to Triple(1000f, 2000f, true), "1000-1800 cut" to Triple(1000f, 1800f, true), "1200-1800 cut" to Triple(1200f, 1800f, true))
    // per band: reference recordings sent through the same band = attacker who knows the band
    val enrB = bands.mapValues { (_, b) -> utts.parallelStream().map { u -> SpeakerGate.meanRef(u.take(3).map { emb(fill(filt(it, b)))!! }).first }.toList() }
    val ids = (a.getOrNull(3) ?: "-1,50,51").split(",").map { it.toInt() }
    println("%-10s %-15s %7s %9s %9s %6s %9s %7s".format("profile", "band", "naive%", "informed%", "undo+inf%", "WER%", "WERfill%", "dB"))
    for (id in ids) {
        val v = if (id < 0) null else VoicePresets.ALL[id]
        val p = v?.at(1) ?: FxChain.neutral(); val s = v?.semisAt(1) ?: 0f
        val wet = spk.indices.toList().parallelStream().map { i -> if (v == null) test[i] else run(p, s, test[i], 1000L + i * 7919) }.toList()
        for ((bn, b) in bands) { if (id >= 0 && bn !in setOf("full", "300-3400 cut", "700-1900 cut", "1000-2000 cut", "1200-1800 cut")) continue
            val r = spk.indices.toList().parallelStream().map { i -> val y = filt(wet[i], b)
                val (q, qs) = MaskFinder.undo(p, s, srcHz[i])
                listOf<Any?>(emb(y), if (v == null) null else emb(fill(filt(run(q, qs, y, 5L + i), b))), wer(y, ref[i]), rms(y) - rms(wet[i]), emb(fill(y)), wer(fill(y), ref[i])) }.toList()
            @Suppress("UNCHECKED_CAST") val e = r.map { it[0] as FloatArray? }
            @Suppress("UNCHECKED_CAST") val u = r.map { it[1] as FloatArray? }
            @Suppress("UNCHECKED_CAST") val w = r.map { it[2] as Pair<Int, Int> }
            @Suppress("UNCHECKED_CAST") val w2 = r.map { it[5] as Pair<Int, Int> }
            @Suppress("UNCHECKED_CAST") val ef = r.map { it[4] as FloatArray? }
            println("%-10s %-15s %7.0f %9.0f %9.0f %6.0f %9.0f %7.1f".format(if (v == null) "dry" else "#$id", bn, top1(e, enr0), top1(ef, enrB[bn]!!), if (v == null) -1f else top1(u, enrB[bn]!!), 100f * w.sumOf { it.first } / w.sumOf { it.second }, 100f * w2.sumOf { it.first } / w2.sumOf { it.second }, r.map { it[3] as Double }.average()))
        }
    }
}
