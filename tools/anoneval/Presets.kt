/*
 * Every built-in voice (VoicePresets.ALL) at Light / Medium / Strong: `run.sh presets [name filter]`.
 *   top1%  how often CAM++ names the right speaker from the changed voice (26 speakers, guessing 4 %)
 *   undo%  the same after an undo attack: the attacker knows the profile and its settings and the suspect's real average
 *          pitch (from the suspect's own recordings) and runs the exact inverse through the same engine: pitch shift back,
 *          formants back, McAdams 1/α, per-formant shifts back. What it cannot know (per-session random draws, the
 *          irreversible mode's secret per-phrase changes, whisper / replaced fine structure) stays as it is.
 *   shields = from the worse of the two (see VoicePresets.shieldsFor)
 * Prints a Kotlin map ready for VoicePresets.SHIELDS at the end.
 */
import com.taocrypt.micmask.SpeakerEmbedder
import com.taocrypt.micmask.SpeakerFbank
import com.taocrypt.micmask.SpeakerGate
import com.taocrypt.micmask.inject.*
import com.taocrypt.micmask.inject.FxChain.Companion as F
import java.io.File
import kotlin.math.*

/** Inverse settings an informed attacker would use; [srcHz] = the suspect's real average pitch */
fun undo(p: FloatArray, semis: Float, srcHz: Float): Pair<FloatArray, Float> {
    val q = FxChain.neutral()
    q[F.P_FMT_KEEP] = p[F.P_FMT_KEEP]
    q[F.P_FORMANT] = -p[F.P_FORMANT]
    for (i in listOf(F.P_F1, F.P_F2, F.P_F3, F.P_F4)) q[i] = -p[i]
    q[F.P_MCADAMS] = 1f / p[F.P_MCADAMS]
    // pitch back: a mapped average goes back to the suspect's own; a plain shift is undone (the emotion pitch too)
    if (p[F.P_F0_MAP] > 0f || p[F.P_VOICE_SLOTS] >= 0.5f) { q[F.P_F0_MAP] = 1f; q[F.P_F0_TGT] = srcHz; return q to 0f }
    return q to -(semis + p[F.P_EXPR_PITCH])
}

fun presetsMain(a: Array<String>) {
    val pool = java.util.concurrent.LinkedBlockingQueue<SpeakerEmbedder>().also { q -> repeat(6) { q += SpeakerEmbedder(File(a[0]), 1) } }
    fun emb(x: FloatArray): FloatArray? { val e = pool.take(); try { return emb(e, x) } finally { pool += e } }
    val spk = File(a[1]).listFiles()!!.filter { it.isDirectory }.sortedBy { it.name }
    val files = spk.map { s -> s.walk().filter { it.extension == "flac" && it.length() > 110_000 }.sortedBy { it.name }.toList().let { l -> listOf(l.first(), l[l.size / 4], l[l.size / 2], l[l.size * 3 / 4], l.last()) } }
    val utts = files.map { l -> l.map { up3(flac(it)).let { x -> x.copyOf(min(x.size, SR * 8)) } } }
    // the test sentence whole (up to 16 s), so its transcript fits the audio for the misheard-words score
    val test = files.map { l -> up3(flac(l[3])).let { x -> x.copyOf(min(x.size, SR * 16)) } }
    val text = File(a[1]).walk().filter { it.name.endsWith(".trans.txt") }.flatMap { it.readLines() }.associate { it.substringBefore(' ') to it.substringAfter(' ').lowercase().split(' ') }
    val ref = files.map { l -> text[l[3].nameWithoutExtension]!! }
    val vosk = org.vosk.Model("dl/vosk/vosk-model-small-en-us-0.15")
    fun wer(y48: FloatArray, words: List<String>): Pair<Int, Int> {
        val y = FloatArray(y48.size / 3) { (y48[3 * it] + y48[3 * it + 1] + y48[3 * it + 2]) / 3f }   // box filter + /3: fine for an 8 kHz-band recogniser
        val pk = y.maxOf { abs(it) }.coerceAtLeast(1e-3f)
        val b = ByteArray(y.size * 2); for (k in y.indices) { val v = (y[k] / pk * 0.8f * 32767).toInt(); b[2 * k] = v.toByte(); b[2 * k + 1] = (v shr 8).toByte() }
        val rec = org.vosk.Recognizer(vosk, 16000f); val got = StringBuilder(); var o = 0
        while (o < b.size) { val c = b.copyOfRange(o, min(o + 8000, b.size)); if (rec.acceptWaveForm(c, c.size)) got.append(voskText(rec.result)).append(' '); o += 8000 }
        got.append(voskText(rec.finalResult)); rec.close()
        return editDistance(words, got.toString().trim().split(Regex(" +")).filter { it.isNotEmpty() }) to words.size
    }
    val enr = utts.parallelStream().map { u -> SpeakerGate.meanRef(u.take(3).map { emb(it)!! }).first }.toList()
    val srcHz = utts.map { u -> u.take(3).map { f0(it) }.filter { it > 0 }.sorted().let { it[it.size / 2] } }
    // filter: indices into VoicePresets.ALL ("0-3,52"); Windows does not pass Chinese names to Java intact
    val only = a.getOrNull(3)?.split(",")?.flatMap { t -> t.split("-").map { it.trim().toInt() }.let { r -> (r.first()..r.last()).toList() } }?.toSet()
    fun top1(es: List<FloatArray?>): Float {
        var hit = 0; var tot = 0
        es.forEachIndexed { i, t -> if (t != null) { tot++; val s = enr.map { SpeakerFbank.cosine(it, t) }; if (s.indices.maxBy { s[it] } == i) hit++ } }
        return 100f * hit / max(1, tot)
    }
    val out = StringBuilder()
    val o = java.io.PrintStream(java.io.FileOutputStream(java.io.FileDescriptor.out), true, "UTF-8")
    fun println(s: String) = o.println(s)
    println("%-4s %-22s %-6s %6s %6s %3s %6s".format("#", "profile", "level", "top1%", "undo%", "sh", "WER%"))
    for ((idx, v) in VoicePresets.ALL.withIndex()) {
        if (only != null && idx !in only) continue
        val sh = IntArray(3)
        for (lv in 0..2) {
            val p = v.at(lv); val semis = v.semisAt(lv)
            val res = spk.indices.toList().parallelStream().map { i ->
                val w = run(p, semis, test[i], 1000L + i * 7919)
                val (q, qs) = undo(p, semis, srcHz[i])
                Triple(emb(w), emb(run(q, qs, w, 5L + i)), wer(w, ref[i]))
            }.toList()
            val t = top1(res.map { it.first }); val u = top1(res.map { it.second })
            sh[lv] = VoicePresets.shieldsFor(max(t, u))
            val we = 100f * res.sumOf { it.third.first } / res.sumOf { it.third.second }
            println("%-4d %-22s %-6s %6.0f %6.0f %3d %6.0f".format(idx, v.name, listOf("light", "medium", "strong")[lv], t, u, sh[lv], we))
        }
        out.append("        \"${v.name}\" to intArrayOf(${sh.joinToString()}),\n")
    }
    println("\n// VoicePresets.SHIELDS\n$out")
}

fun voskText(json: String) = Regex("\"text\"\\s*:\\s*\"(.*?)\"").find(json)?.groupValues?.get(1).orEmpty()
fun editDistance(a: List<String>, b: List<String>): Int { var p = IntArray(b.size + 1) { it }
    for (i in a.indices) { val q = IntArray(b.size + 1); q[0] = i + 1; for (j in b.indices) q[j + 1] = minOf(p[j + 1] + 1, q[j] + 1, p[j] + if (a[i] == b[j]) 0 else 1); p = q }
    return p[b.size] }
