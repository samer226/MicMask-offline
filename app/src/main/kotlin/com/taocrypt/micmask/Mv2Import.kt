package com.taocrypt.micmask

import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest

/**
 * The pure rules for importing MeanVC2 models by hand (no Android API, no tr(); JVM test Mv2ImportTest).
 *
 * The expected size + sha256 come from meanvc2/hashes.json of the official repository (the int8 set MeanVC2-ONNX@2db9743, uploaded 2026-12-12) and are fixed here.
 * When those files get a new version, this table has to follow, or the import refuses them.
 */
object Mv2Import {
    /** [name] = file name recognised on import; [path] = where it goes under MeanVc2Store.dir; [sr] = the high-frequency set it is (BweSr.SET_*) */
    data class Spec(val name: String, val path: String, val size: Long, val sha256: String, val speaker: Boolean, val sr: String? = null)

    val STREAM = listOf(
        Spec("fbank.onnx", "fbank.onnx", 908_339L, "ecbe193170abe98a8c0ba9299e8fe21b418145aca924e351c667b9257c3e28c8", false),
        Spec("asr.int8.onnx", "asr.int8.onnx", 28_655_587L, "553869e3159af4497582072e66f09c16032a3b98ac2bad5c195b7443627616be", false),
        Spec("dit.int8.onnx", "dit.int8.onnx", 13_849_138L, "52ac682ed1790b196333d1dbf99fa2806b6c52076c85e438c9dede968572675a", false),
        Spec("vocos.int8.onnx", "vocos.int8.onnx", 12_998_461L, "a0dbd4c83708f6e787ceebf1c1b0833398dbdea6af770887d27b19119bba2e16", false),
        Spec("gtm.onnx", "gtm.onnx", 17_441_893L, "f03ff1e9da3c373445f7518fa36fc99980fe4326447235fa89ea1923f57ee224", false),
    )
    val SPEAKER = Spec("speaker.int8.onnx", "speaker/speaker.int8.onnx", 387_106_790L, "ccd31b45eb2162937b94921d6e64fdd2cf5bf77193ad6f738e85f06a914a95ca", true)
    /** High-frequency models. MicMask converted them itself, so only its own repository has them */
    val SR = listOf(
        Spec("lavasr_v2.fp16.onnx", "sr/lavasr_v2.fp16.onnx", 28_011_439L, "a488a8fe6384a5253aef9c82a4fa988c02d359353d8cb55fa258ff40dfb22a03", false, "sr_lavasr_fp16"),
        Spec("lavasr_v2.int8.onnx", "sr/lavasr_v2.int8.onnx", 15_104_345L, "54accb501c9a03652f710ba8b22c4cf463bfea13936b6ad5e336343b59e9c684", false, "sr_lavasr_int8"),
        Spec("novasr.onnx", "sr/novasr.onnx", 176_384L, "cef10bb3f25f295d5bb119342f8d0f306f0a544dcff511421f5025f5242dda75", false, "sr_novasr"),
    )
    fun sr(set: String) = SR.first { it.sr == set }
    val ALL = STREAM + SPEAKER + SR

    /** Names that browsers / cloud drives give repeated downloads (same rule as canon in importModelFiles): " (1)", full-width brackets, "-1", "_1", " copy" */
    private val DUP = Regex("""(?:\s*[（(]\d{1,3}[)）]|[-_ ]\d{1,3}|\s+copy)$""", RegexOption.IGNORE_CASE)

    /** Which MeanVC2 file a name stands for (without folder, any case, without the repeated-download suffix); null = none */
    fun identify(displayName: String): Spec? {
        val n = displayName.substringAfterLast('/').substringAfterLast('\\').trim()
        ALL.firstOrNull { it.name.equals(n, ignoreCase = true) }?.let { return it }
        // the suffix sits before the last extension: asr.int8 (1).onnx
        val ext = n.substringAfterLast('.', "")
        val stem = n.substringBeforeLast('.')
        val cand = (stem.replace(DUP, "") + if (ext.isEmpty()) "" else ".$ext").trim()
        return ALL.firstOrNull { it.name.equals(cand, ignoreCase = true) }
    }

    /** Copy and compute the sha256 on the way (streaming, never the whole file in memory): returns (bytes, lower-case hex sha256); [tick] gets the bytes so far */
    fun copyHash(input: InputStream, out: OutputStream, tick: (Long) -> Unit = {}): Pair<Long, String> {
        val md = MessageDigest.getInstance("SHA-256")
        val b = ByteArray(1 shl 16); var n = 0L; var last = 0L
        while (true) {
            val k = input.read(b); if (k < 0) break
            out.write(b, 0, k); md.update(b, 0, k); n += k
            if (n - last >= (4L shl 20)) { last = n; tick(n) }
        }
        tick(n)
        return n to md.digest().joinToString("") { "%02x".format(it) }
    }

    /** Result of the check: null = passed; "size" = wrong size; "sha" = different content (sha256) */
    fun mismatch(spec: Spec, size: Long, sha: String): String? = when {
        size != spec.size -> "size"
        !sha.equals(spec.sha256, ignoreCase = true) -> "sha"
        else -> null
    }

    /** What the real-time kit still lacks (from the names [have] that passed the check) */
    fun missingStream(have: Collection<String>): List<String> = STREAM.map { it.name }.filter { it !in have }
}
