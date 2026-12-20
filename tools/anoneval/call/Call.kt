/*
 * Anonymity AND intelligibility over a 3G (UMTS) call. See call.sh and README.md.
 *   gen   <LibriSpeech> <out>        every profile × speaker × sentence → 8 kHz and 16 kHz raw PCM
 *   score <LibriSpeech> <coded> <campplus.onnx> <vosk model>
 * Scores after the AMR codec:  top1% = speaker named correctly (guessing 4 %), the recogniser having learned the speakers from
 * unchanged calls over the same codec; link% = two calls of one person matched; WER% = words misheard by the Vosk small recogniser.
 */
package call
import com.taocrypt.micmask.*
import com.taocrypt.micmask.inject.*
import com.taocrypt.micmask.inject.FxChain.Companion as F
import micmask.core.Resampler
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.*

const val SR = 48000; const val HOP = 480
fun p(vararg kv: Pair<Int, Float>) = FxChain.neutral().also { a -> kv.forEach { (k, v) -> a[k] = v } }
/** Keeps speech clear in the phone band: presence, steady level, crisper resonances */
fun clear(a: FloatArray) = a.copyOf().also { it[F.P_LOWCUT] = 200f; it[F.P_MID] = 4f; it[F.P_MID_HZ] = 2200f; it[F.P_COMP] = 0.4f }
val CAND: Map<String, FloatArray> = linkedMapOf(
    "unchanged" to p(),
    // shipped presets (V2App pitchPresets)
    "Light" to p(F.P_F0_MAP to 0.7f, F.P_MCADAMS to 0.88f),
    "Anonymous" to p(F.P_F0_MAP to 1f, F.P_F0_TGT to 135f, F.P_MCADAMS to 1.25f, F.P_FORMANT to -2f, F.P_RANDOM to 0.4f),
    "High" to p(F.P_F0_MAP to 1f, F.P_F0_TGT to 240f, F.P_F0_SPREAD to 3f, F.P_MCADAMS to 0.65f, F.P_FORMANT to 4f, F.P_RANDOM to 0.4f),
    "Phone" to p(F.P_F0_MAP to 1f, F.P_F0_TGT to 130f, F.P_MCADAMS to 1.25f, F.P_FORMANT to -2f, F.P_HICUT to 3400f, F.P_LOWCUT to 300f, F.P_RANDOM to 0.4f),
    "Machine" to p(F.P_F0_MAP to 1f, F.P_F0_TGT to 130f, F.P_F0_SPREAD to 0.5f, F.P_MCADAMS to 1.3f, F.P_FORMANT to -2f, F.P_RINGMOD to 0.3f, F.P_RINGMOD_HZ to 50f, F.P_RANDOM to 0.4f),
    "Deep" to p(F.P_F0_MAP to 1f, F.P_F0_TGT to 105f, F.P_MCADAMS to 1.3f, F.P_FORMANT to -3f, F.P_RANDOM to 0.4f),
    "Whisper" to p(F.P_WHISPER to 1f, F.P_MCADAMS to 1.3f, F.P_FORMANT to -2f, F.P_RANDOM to 0.5f),
    "Maximum" to p(F.P_F0_MAP to 1f, F.P_F0_TGT to 100f, F.P_F0_SPREAD to 0.8f, F.P_MCADAMS to 1.4f, F.P_FORMANT to -4f, F.P_WHISPER to 0.4f, F.P_RINGMOD to 0.25f, F.P_RINGMOD_HZ to 45f, F.P_HICUT to 5000f, F.P_RANDOM to 0.6f),
    "Unlinkable" to p(F.P_VOICE_SLOTS to 1f, F.P_EMO_MASK to 1f, F.P_LOWCUT to 300f, F.P_HICUT to 3400f),
    // candidates for a call profile
    "c Anonymous clear" to clear(p(F.P_F0_MAP to 1f, F.P_F0_TGT to 135f, F.P_MCADAMS to 1.25f, F.P_FORMANT to -2f, F.P_RANDOM to 0.4f)),
    "c Deep clear" to clear(p(F.P_F0_MAP to 1f, F.P_F0_TGT to 115f, F.P_MCADAMS to 1.3f, F.P_FORMANT to -2f, F.P_RANDOM to 0.4f)),
    "c High clear" to clear(p(F.P_F0_MAP to 1f, F.P_F0_TGT to 210f, F.P_F0_SPREAD to 2.5f, F.P_MCADAMS to 0.75f, F.P_FORMANT to 2f, F.P_RANDOM to 0.4f)),
    "c Unlinkable clear" to clear(p(F.P_VOICE_SLOTS to 1f, F.P_EMO_MASK to 1f)),
    "c Flat clear" to clear(p(F.P_F0_MAP to 1f, F.P_F0_TGT to 120f, F.P_F0_SPREAD to 1f, F.P_MCADAMS to 1.35f, F.P_FORMANT to -1f, F.P_EMO_MASK to 1f, F.P_RANDOM to 0.5f)),
)

fun flac(f: File): FloatArray {
    val dec = org.jflac.FLACDecoder(f.inputStream().buffered()); val out = java.io.ByteArrayOutputStream()
    dec.addPCMProcessor(object : org.jflac.PCMProcessor {
        override fun processStreamInfo(i: org.jflac.metadata.StreamInfo) {}
        override fun processPCM(b: org.jflac.util.ByteData) { out.write(b.data, 0, b.len) }
    }); dec.decode(); return s16(out.toByteArray())
}
fun s16(b: ByteArray) = FloatArray(b.size / 2) { ((b[2 * it].toInt() and 0xff) or (b[2 * it + 1].toInt() shl 8)).toShort() / 32768f }
fun raw(f: File, x: FloatArray) { val b = ByteArray(x.size * 2); for (i in x.indices) { val v = (x[i].coerceIn(-1f, 1f) * 32767).toInt(); b[2 * i] = v.toByte(); b[2 * i + 1] = (v shr 8).toByte() }; f.writeBytes(b) }
fun process(p: FloatArray, x: FloatArray, seed: Long): FloatArray {
    val sh = VoiceShaper(SR, seed).also { it.set(p) }; val chain = FxChain(SR).also { it.set(p) }; val ps = PitchShifter(SR, 40); val out = FloatArray(x.size); val buf = FloatArray(HOP); var i = 0
    while (i + HOP <= x.size) {
        System.arraycopy(x, i, buf, 0, HOP); sh.begin(buf, HOP, 0f)
        if (sh.shifts(1f)) for (k in 0 until HOP) buf[k] = ps.process(buf[k], sh.ratio(1f))
        sh.process(buf, HOP); chain.process(buf, HOP); System.arraycopy(buf, 0, out, i, HOP); i += HOP
    }
    val pk = out.maxOf { abs(it) }.coerceAtLeast(1e-3f); for (k in out.indices) out[k] *= 0.8f / pk
    return out
}
/** Five sentences of 5–14 s per speaker: three to learn the speaker from, two to test */
fun pick(root: File) = root.listFiles()!!.filter { it.isDirectory }.sortedBy { it.name }.map { s ->
    s.name to s.walk().filter { it.extension == "flac" && it.length() in 80_000..260_000 }.sortedBy { it.name }.toList().let { l -> List(5) { l[it * (l.size - 1) / 4] } } }

fun main(a: Array<String>) {
    val spk = pick(File(a[1]))
    if (a[0] == "gen") {
        val d8 = File(a[2], "in8").also { it.mkdirs() }; val d16 = File(a[2], "in16").also { it.mkdirs() }
        spk.parallelStream().forEach { (s, us) ->
            val xs = us.map { Resampler(16000, SR).resample(flac(it)) }
            fun put(name: String, y: FloatArray) { raw(File(d8, name), Resampler(SR, 8000).resample(y)); raw(File(d16, name), Resampler(SR, 16000).resample(y)) }
            for (u in 0..2) put("enrol__${s}__$u", process(CAND["unchanged"]!!, xs[u], 1))
            CAND.entries.forEachIndexed { ci, (n, q) -> for (u in 3..4) put("${n.replace(' ', '_')}__${s}__$u", process(q, xs[u], s.hashCode() * 31L + u * 7919 + ci)) }
        }
        println("${spk.size} speakers, ${CAND.size} profiles"); return
    }
    val e = SpeakerEmbedder(File(a[3]), 4); val model = org.vosk.Model(a[4])
    val text = File(a[1]).walk().filter { it.name.endsWith(".trans.txt") }.flatMap { it.readLines() }.associate { it.substringBefore(' ') to it.substringAfter(' ').lowercase().split(' ') }
    for (dir in File(a[2]).listFiles()!!.filter { it.isDirectory && it.name.startsWith("amr") }.sortedBy { it.name }) {
        val sr = if ("wb" in dir.name) 16000 else 8000
        fun load(n: String) = s16(File(dir, n).readBytes())
        fun emb(x: FloatArray) = SpeakerGate.enrollEmbeddings(e, Resampler(sr, SR).resample(x), -50f).let { if (it.isEmpty()) null else SpeakerGate.meanRef(it).first }
        val enr = spk.map { (s, _) -> SpeakerGate.meanRef((0..2).mapNotNull { emb(load("enrol__${s}__$it")) }).first }
        println("\n${dir.name}\n%-20s %6s %6s %6s".format("profile", "top1%", "link%", "WER%"))
        for (n in CAND.keys) {
            val hit = AtomicInteger(); val tot = AtomicInteger(); val err = AtomicInteger(); val words = AtomicInteger(); val sess = Array(2) { arrayOfNulls<FloatArray>(spk.size) }
            (0 until spk.size * 2).toList().parallelStream().forEach { job ->
                val i = job / 2; val u = 3 + job % 2; val sp = spk[i]
                val x = load("${n.replace(' ', '_')}__${sp.first}__$u")
                synchronized(e) { emb(x) }?.let { v -> sess[u - 3][i] = v; tot.incrementAndGet(); if (enr.indices.maxBy { SpeakerFbank.cosine(enr[it], v) } == i) hit.incrementAndGet() }
                val y = if (sr == 16000) x else Resampler(sr, 16000).resample(x)
                val rec = org.vosk.Recognizer(model, 16000f); val b = ByteArray(y.size * 2); for (k in y.indices) { val v = (y[k].coerceIn(-1f, 1f) * 32767).toInt(); b[2 * k] = v.toByte(); b[2 * k + 1] = (v shr 8).toByte() }
                val got = StringBuilder(); var o = 0
                while (o < b.size) { val c = b.copyOfRange(o, min(o + 8000, b.size)); if (rec.acceptWaveForm(c, c.size)) got.append(txt(rec.result)).append(' '); o += 8000 }
                got.append(txt(rec.finalResult)); rec.close()
                val ref = text[sp.second[u].nameWithoutExtension]!!; words.addAndGet(ref.size); err.addAndGet(edits(ref, got.toString().trim().split(Regex(" +"))))
            }
            var lh = 0; for (i in spk.indices) sess[0][i]?.let { v -> if (spk.indices.maxBy { j -> sess[1][j]?.let { SpeakerFbank.cosine(it, v) } ?: -1f } == i) lh++ }
            println("%-20s %6.0f %6.0f %6.0f".format(n, 100f * hit.get() / tot.get(), 100f * lh / spk.size, 100f * err.get() / words.get()))
        }
    }
}
fun txt(json: String) = Regex("\"text\"\\s*:\\s*\"(.*?)\"").find(json)?.groupValues?.get(1).orEmpty()
fun edits(a: List<String>, b: List<String>): Int { var p = IntArray(b.size + 1) { it }; for (i in a.indices) { val q = IntArray(b.size + 1); q[0] = i + 1; for (j in b.indices) q[j + 1] = minOf(p[j + 1] + 1, q[j] + 1, p[j] + if (a[i] == b[j]) 0 else 1); p = q }; return p[b.size] }
