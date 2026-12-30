/*
 * `run.sh rhythm <folder> [condition,…]`: sends the sessions <folder>/in/<speaker>_<n>.wav (16 kHz, made by rhythm.py) through the app's voice
 * engine with only the rhythm settings on ("flow" = Settings > Speaking rhythm, longest delay 1.5 s), for rhythm.py to attack. Every file is its own session with its own secrets, as in the app.
 */
import com.taocrypt.micmask.inject.FxChain.Companion as F
import java.io.File

fun flow(p: FloatArray, y: FloatArray): FloatArray { val c = com.taocrypt.micmask.inject.FlowCfg.inside(p); if (c.rhythm <= 0f) return y
    val r = com.taocrypt.micmask.inject.Rhythm(SR, java.security.SecureRandom().nextLong()).also { it.set(c.rhythm, c.maxDelay, c.speed, c.stutter, c.air, c.airDb) }; val b = FloatArray(HOP)
    for (i in 0..y.size - HOP step HOP) { System.arraycopy(y, i, b, 0, HOP); r.process(b, HOP); System.arraycopy(b, 0, y, i, HOP) }; return y }

/** `run.sh voiceprint <folder> <condition,…>`: how often CAM++ names the speaker of the same sessions, whatever changed them: three sessions known (real ones, then changed ones), the other three each tested alone */
fun voiceMain(a: Array<String>) {
    val pool = java.util.concurrent.LinkedBlockingQueue<com.taocrypt.micmask.SpeakerEmbedder>().also { q -> repeat(3) { q += com.taocrypt.micmask.SpeakerEmbedder(File(a[0]), 1) } }
    fun load(c: String) = File(a[3], c).listFiles()!!.filter { it.extension == "wav" }.sortedBy { it.name }.let { fs -> java.util.concurrent.ForkJoinPool(3).submit(java.util.concurrent.Callable {
        fs.parallelStream().map { f -> val e = pool.take(); try { emb(e, up3(micmask.core.Wav.read(f).samples)) ?: error("no voice in $f") } finally { pool += e } }.toList() }).get().chunked(6) }
    fun mean(v: List<FloatArray>) = FloatArray(v[0].size) { i -> v.map { it[i] }.average().toFloat() }
    fun cos(x: FloatArray, y: FloatArray): Float { var s = 0f; var n = 0f; var m = 0f; for (i in x.indices) { s += x[i] * y[i]; n += x[i] * x[i]; m += y[i] * y[i] }; return s / kotlin.math.sqrt(n * m) }
    val real = load("in")
    for (c in a[4].split(",")) { val t = if (c == "in") real else load(c)
        println("%-20s".format(c) + listOf(real, t).joinToString(" | ") { known -> val k = known.map { mean(it.take(3)) }; var hit = 0; val gen = ArrayList<Float>(); val imp = ArrayList<Float>()
            t.forEachIndexed { s, v -> for (x in v.drop(3)) { val d = k.map { cos(it, x) }; if (d.indices.maxBy { d[it] } == s) hit++; d.forEachIndexed { j, q -> if (j == s) gen += q else imp += q } } }
            "named %3.0f %%, EER %4.1f %%".format(100f * hit / gen.size, 100 * eer(gen, imp)) }) }
}

fun rhythmMain(a: Array<String>) {
    val conds = linkedMapOf("timing25" to p(F.P_TIMING to 0.25f), "timing50" to p(F.P_TIMING to 0.5f), "timing100" to p(F.P_TIMING to 1f), "pause" to p(F.P_PAUSE_SHUF to 1f),
        "timing50+pause" to p(F.P_TIMING to 0.5f, F.P_PAUSE_SHUF to 1f), "timing100+pause" to p(F.P_TIMING to 1f, F.P_PAUSE_SHUF to 1f),
        "flow25" to p(F.P_FLOW to 0.25f), "flow50" to p(F.P_FLOW to 0.5f), "flow100" to p(F.P_FLOW to 1f), "timing100+flow100" to p(F.P_TIMING to 1f, F.P_FLOW to 1f))
    val only = a.getOrNull(4)?.split(","); val inn = File(a[3], "in").listFiles()!!.filter { it.extension == "wav" }.sortedBy { it.name }
    val pool = java.util.concurrent.ForkJoinPool(3)
    for ((c, p) in conds) { if (only != null && c !in only) continue
        val t0 = System.nanoTime(); val dir = File(a[3], c).also { it.mkdirs() }
        pool.submit { inn.parallelStream().forEach { f -> micmask.core.Wav.write(File(dir, f.name), down3(flow(p, run(p, 0f, up3(micmask.core.Wav.read(f).samples), 1L))), 16000, peak = 0.9f) } }.get()
        println("$c: ${inn.size} sessions, ${(System.nanoTime() - t0) / 1_000_000_000} s")
    }
}
