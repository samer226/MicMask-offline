/*
 * `run.sh dump`: writes the masked recordings that attack.py tests with other software (two more speaker recognisers, Whisper, emotion detection).
 * out/dump/<condition>/spk_<speaker>_<n>.wav: n 0-2 = references, 3 = the test sentence (words in spk_<speaker>.txt); emo_<EmoDB name>.wav
 * Every file is its own session: the profile draws new random values, as it does in the app.
 */
import com.taocrypt.micmask.*
import com.taocrypt.micmask.inject.*
import java.io.File
import kotlin.math.*

fun down3(y: FloatArray) = FloatArray(y.size / 3) { n -> var s = 0f; for (k in -48..48) { val j = 3 * n + k; if (j in y.indices) s += y[j] * taps[k + 48] }; s / 3f }

fun dumpMain(a: Array<String>) {
    fun max(p: FloatArray) = p.copyOf().also { VoicePresets.protect(it, true, false) }
    fun at(i: Int) = VoicePresets.ALL[i].let { it.at(1) to it.semisAt(1) }
    val cut = Triple(700f, 1900f, true)
    val conds = linkedMapOf<String, Triple<FloatArray, Float, Triple<Float, Float, Boolean>?>>("plain" to Triple(FxChain.neutral(), 0f, null), "plain+max" to Triple(max(FxChain.neutral()), 0f, null))
    for ((n, i) in listOf("natural-woman" to 9, "irreversible" to 51, "unlinkable" to 50, "warm" to 56)) { val (p, s) = at(i); conds[n] = Triple(p, s, null); conds["$n+max"] = Triple(max(p), s, null) }
    at(50).let { (p, s) -> conds["unlinkable+max+700-1900"] = Triple(max(p), s, cut) }
    val only = a.getOrNull(3)?.split(",")
    val spk = File(a[1]).listFiles()!!.filter { it.isDirectory }.sortedBy { it.name }
    val text = File(a[1]).walk().filter { it.name.endsWith(".trans.txt") }.flatMap { it.readLines() }.associate { it.substringBefore(' ') to it.substringAfter(' ') }
    val jobs = spk.flatMap { s -> val l = s.walk().filter { it.extension == "flac" && it.length() > 110_000 }.sortedBy { it.name }.toList()
        listOf(l.first(), l[l.size / 4], l[l.size / 2], l[l.size * 3 / 4]).mapIndexed { n, f -> Triple("spk_${s.name}_$n", f, if (n == 3) text[f.nameWithoutExtension] else null) } } +
        File("dl2/x_emodb/wav").listFiles()!!.sortedBy { it.name }.map { Triple("emo_" + it.nameWithoutExtension, it, null) }
    for ((c, v) in conds) { if (only != null && c !in only) continue
        val dir = File("out/dump/$c").also { it.mkdirs() }; val (p, semis, band) = v
        jobs.withIndex().toList().parallelStream().forEach { (k, j) -> val (name, f, words) = j
            val x = up3(if (f.extension == "flac") flac(f) else micmask.core.Wav.read(f).let { check(it.sampleRate == 16000); it.samples }).let { it.copyOf(min(it.size, SR * 16)) }
            val y = if (c == "plain") x else filt(run(p, semis, x, 77L + k * 7919), band)
            micmask.core.Wav.write(File(dir, "$name.wav"), down3(y), 16000, peak = 0.9f)
            if (words != null) File(dir, "$name.txt").writeText(words) }
        println("$c: ${jobs.size} files")
    }
}
