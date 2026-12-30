/*
 * Offline anonymity evaluation (PC, not part of the app). See README.md next to this file.
 * For every profile, two recordings of each of 26 LibriSpeech speakers are processed as two separate sessions and
 * compared with the CAM++ speaker recogniser the app uses:
 *   meter  similarity of changed vs. original voice (what the in-app meter shows), p90 its 90th percentile
 *   top1%  how often the recogniser names the right speaker from the changed voice (guessing: 4 %)
 *   EER%   equal error rate of the same test (50 % = no better than chance)
 *   link%  how often session A of a speaker is matched to session B of the same speaker among all 26 (guessing: 4 %)
 *   f0     median / spread of the output pitch across speakers
 */
import com.taocrypt.micmask.*
import com.taocrypt.micmask.inject.*
import com.taocrypt.micmask.inject.FxChain.Companion as F
import micmask.core.PitchTracker
import java.io.File
import kotlin.math.*

const val SR = 48000; const val HOP = 480
fun fx(vararg kv: Pair<Int, Float>) = FxChain.neutral().also { a -> kv.forEach { (k, v) -> a[k] = v } }

fun flac(f: File): FloatArray {
    val dec = org.jflac.FLACDecoder(f.inputStream().buffered())
    val out = java.io.ByteArrayOutputStream()
    dec.addPCMProcessor(object : org.jflac.PCMProcessor {
        override fun processStreamInfo(i: org.jflac.metadata.StreamInfo) { check(i.sampleRate == 16000 && i.channels == 1 && i.bitsPerSample == 16) }
        override fun processPCM(b: org.jflac.util.ByteData) { out.write(b.data, 0, b.len) }
    })
    dec.decode()
    val b = out.toByteArray()
    return FloatArray(b.size / 2) { ((b[2 * it].toInt() and 0xff) or (b[2 * it + 1].toInt() shl 8)).toShort() / 32768f }
}
/** 16k → 48k, windowed sinc */
val taps = FloatArray(97) { i -> val t = (i - 48) / 3.0; val s = if (t == 0.0) 1.0 else sin(PI * t) / (PI * t); (s * (0.5 + 0.5 * cos(PI * (i - 48) / 49.0))).toFloat() }
fun up3(x: FloatArray) = FloatArray(x.size * 3) { n -> var s = 0f; var k = n - 48; while (k <= n + 48) { if (k >= 0 && k % 3 == 0 && k / 3 < x.size) s += x[k / 3] * taps[k - n + 48]; k++ }; s }

/** [perturb] draws this session's own variation of the settings (null = the app's own per-session random) */
fun run(p0: FloatArray, semis: Float, x: FloatArray, seed: Long, perturb: ((FloatArray, Long) -> FloatArray)? = null): FloatArray {
    val p = perturb?.invoke(p0.copyOf(), seed)?.let { FxSpec.sanitize(it) } ?: p0
    val sh = VoiceShaper(SR, seed).also { it.set(p) }; val chain = FxChain(SR).also { it.set(p) }; val outF = OutFilter(SR).also { it.set(p) }
    var grain = -1; var ps = PitchShifter(SR, 40); val base = 2f.pow(semis / 12f)
    val out = FloatArray(x.size); val buf = FloatArray(HOP); var i = 0
    while (i + HOP <= x.size) {
        System.arraycopy(x, i, buf, 0, HOP); sh.begin(buf, HOP, semis)
        if (sh.grainMs != grain) { grain = sh.grainMs; ps = PitchShifter(SR, grain) }
        if (sh.shifts(base)) for (k in 0 until HOP) buf[k] = ps.process(buf[k], sh.ratio(base))
        sh.process(buf, HOP); chain.process(buf, HOP); outF.expect(sh.formantHz); outF.process(buf, HOP)
        for (k in 0 until HOP) out[i + k] = buf[k].coerceIn(-1f, 1f); i += HOP
    }
    return out
}
fun f0(y: FloatArray): Float { val t = PitchTracker(SR); val f = ArrayList<Float>(); var i = SR * 2; while (i + HOP <= y.size) { t.push(y, i, HOP); if (t.voiced) f.add(t.f0); i += HOP }; return if (f.size < 5) 0f else f.sorted()[f.size / 2] }
fun eer(gen: List<Float>, imp: List<Float>): Float { var best = 1f; var r = 0.5f
    for (t in (gen + imp).sorted()) { val fr = gen.count { it < t }.toFloat() / gen.size; val fa = imp.count { it >= t }.toFloat() / imp.size; if (abs(fr - fa) < best) { best = abs(fr - fa); r = (fr + fa) / 2 } }; return r }
fun emb(e: SpeakerEmbedder, x: FloatArray): FloatArray? = SpeakerGate.enrollEmbeddings(e, x, -50f).let { if (it.isEmpty()) null else SpeakerGate.meanRef(it).first }
fun wav(f: File, y: FloatArray) = micmask.core.Wav.write(f, y, SR, peak = 0.9f)

fun main(a: Array<String>) {
    if (a.getOrNull(2) == "presets") { presetsMain(a); return }
    if (a.getOrNull(2) == "bands") { bandsMain(a); return }
    if (a.getOrNull(2) == "dump") { dumpMain(a); return }
    if (a.getOrNull(2) == "codebook") { codebookMain(a); return }
    if (a.getOrNull(2) == "rhythm") { rhythmMain(a); return }
    if (a.getOrNull(2) == "voiceprint") { voiceMain(a); return }
    val pool = java.util.concurrent.LinkedBlockingQueue<SpeakerEmbedder>().also { q -> repeat(6) { q += SpeakerEmbedder(File(a[0]), 1) } }
    fun emb(x: FloatArray): FloatArray? { val e = pool.take(); try { return emb(e, x) } finally { pool += e } }
    val spk = File(a[1]).listFiles()!!.filter { it.isDirectory }.sortedBy { it.name }
    val utts = spk.map { s -> s.walk().filter { it.extension == "flac" && it.length() > 110_000 }.sortedBy { it.name }.toList().let { l -> listOf(l.first(), l[l.size / 4], l[l.size / 2], l[l.size * 3 / 4], l.last()).map { up3(flac(it)).let { x -> x.copyOf(min(x.size, SR * 8)) } } } }
    val enr = utts.parallelStream().map { u -> SpeakerGate.meanRef(u.take(3).map { emb(it)!! }).first }.toList()
    val dry3 = utts.parallelStream().map { emb(it[3])!! }.toList()
    val dryF0 = utts.map { f0(it[3]) }
    System.err.println("${spk.size} speakers, f0 ${dryF0.map { it.toInt() }}")
    val only = a.getOrNull(2)?.split(",")
    println("%-26s %6s %6s | %6s %6s | %6s | %5s %5s".format("profile", "meter", "p90", "top1%", "EER%", "link%", "f0med", "f0sd"))
    for (c in CAND) {
        val name = c.name; val semis = c.semis; val p = c.p
        if (only != null && only.none { it in name }) continue
        val res = spk.indices.toList().parallelStream().map { i ->
            val w1 = run(p, semis, utts[i][3], 1000L + i * 7919, c.perturb); val w2 = run(p, semis, utts[i][4], 900001L + i * 104729, c.perturb)
            if (i == 0 || i == 5) wav(File("out/${name.replace(' ', '_')}_$i.wav"), w1)
            Triple(emb(w1), emb(w2), f0(w1))
        }.toList()
        val m = ArrayList<Float>(); val e1 = ArrayList<FloatArray?>(); val e2 = ArrayList<FloatArray?>()
        for (i in spk.indices) { e1 += res[i].first; e2 += res[i].second; res[i].first?.let { m += SpeakerFbank.cosine(dry3[i], it) } }
        val gen = ArrayList<Float>(); val imp = ArrayList<Float>(); var hit = 0; var tot = 0; var lh = 0; var lt = 0
        for (i in spk.indices) {
            for (t in listOfNotNull(e1[i], e2[i])) { val s = enr.map { SpeakerFbank.cosine(it, t) }; tot++; if (s.indices.maxBy { s[it] } == i) hit++; s.forEachIndexed { j, v -> if (j == i) gen += v else imp += v } }
            val t = e1[i]; if (t != null) { lt++; val s = e2.map { if (it == null) -1f else SpeakerFbank.cosine(it, t) }; if (s.indices.maxBy { s[it] } == i) lh++ }
        }
        val fs = res.map { it.third }.filter { it > 0 }; val mu = fs.average()
        println("%-26s %6.2f %6.2f | %6.0f %6.0f | %6.0f | %5.0f %5.0f".format(name, m.average(), m.sorted()[(m.size * 9) / 10], 100f * hit / tot, 100 * eer(gen, imp), 100f * lh / lt, mu, sqrt(fs.map { (it - mu).pow(2) }.average())))
    }
}
