import com.taocrypt.micmask.inject.FxChain
import com.taocrypt.micmask.inject.FxChain.Companion as F
import kotlin.math.pow

/** A profile to test: settings, base pitch slider, and optionally its own per-session variation */
class Cand(val name: String, val semis: Float, val p: FloatArray, val perturb: ((FloatArray, Long) -> FloatArray)? = null)

fun p(vararg kv: Pair<Int, Float>) = FxChain.neutral().also { a -> kv.forEach { (k, v) -> a[k] = v } }

/** Like the app's per-session random (VoiceShaper.randomized), with every spread scaled by [k] */
fun uniform(k: Float) = { q: FloatArray, seed: Long ->
    val r = java.util.Random(seed * 31 + 7); fun u() = r.nextFloat() * 2 - 1
    q[F.P_FORMANT] += u() * 2.5f * k; q[F.P_F1] += u() * 1.5f * k; q[F.P_F2] += u() * 1.5f * k; q[F.P_F3] += u() * 1.5f * k
    q[F.P_MCADAMS] += u() * 0.1f * k; q[F.P_TILT] += u() * 0.3f * k; q[F.P_NASAL] += u() * 0.25f * k
    if (q[F.P_F0_MAP] > 0f) q[F.P_F0_TGT] *= 2f.pow(u() * 2f * k / 12f) else q[F.P_EXPR_PITCH] += u() * 2f * k
    q
}

/** Well-separated voices (target pitch Hz, McAdams, formant st); a session picks one and adds a small uniform jitter */
val SLOTS5 = listOf(Triple(100f, 1.32f, -3f), Triple(125f, 1.2f, -2f), Triple(160f, 1.12f, -1f), Triple(195f, 0.82f, 2f), Triple(240f, 0.68f, 4f))
val SLOTS8 = listOf(Triple(100f, 1.32f, -3f), Triple(115f, 1.15f, -1f), Triple(135f, 1.28f, -2.5f), Triple(160f, 1.05f, 0f),
    Triple(175f, 0.85f, 1.5f), Triple(200f, 0.75f, 2.5f), Triple(230f, 0.9f, 1f), Triple(250f, 0.66f, 4f))
fun slots(jitter: Float = 0.5f, set: List<Triple<Float, Float, Float>> = SLOTS5) = { q: FloatArray, seed: Long ->
    val r = java.util.Random(seed * 131 + 3)
    val (f0, mc, fm) = set[r.nextInt(set.size)]
    q[F.P_F0_MAP] = 1f; q[F.P_F0_TGT] = f0; q[F.P_MCADAMS] = mc; q[F.P_FORMANT] = fm; q[F.P_F0_SPREAD] = 1.5f + 2f * r.nextFloat()
    uniform(jitter)(q, seed)
}

val BAL = p(F.P_F0_MAP to 1f, F.P_F0_TGT to 135f, F.P_MCADAMS to 1.25f, F.P_FORMANT to -2f)
fun with(base: FloatArray, vararg kv: Pair<Int, Float>) = base.copyOf().also { a -> kv.forEach { (k, v) -> a[k] = v } }

// The app's own per-session draw (VoiceShaper.randomized), no perturbation from this harness
val UNLINK = p(F.P_VOICE_SLOTS to 1f)

/** ASCII names for the console and the sample WAV file names (Windows passes neither Chinese arguments nor output intact) */
val PRESET_EN = mapOf("不可还原匿名" to "irreversible", "匿名女声" to "anonymous woman", "可爱匿名" to "cute", "软萌匿名" to "soft sweet",
    "温暖匿名" to "warm", "温柔匿名" to "gentle")

val CAND: List<Cand> = listOf(
    Cand("dry", 0f, p()),
    Cand("dry phone 300-3400", 0f, p(F.P_OUT_HP to 300f, F.P_OUT_LP to 3400f)),
    Cand("dry narrow 300-3000", 0f, p(F.P_OUT_HP to 300f, F.P_OUT_LP to 3000f)),
    Cand("dry narrowest 250-2600", 0f, p(F.P_OUT_HP to 250f, F.P_OUT_LP to 2600f)),
    Cand("dry emo mask", 0f, p(F.P_EMO_MASK to 1f)),
    Cand("anon preset (r.4)", 0f, with(BAL, F.P_RANDOM to 0.4f)),
    Cand("slots j.5 (harness draw)", 0f, BAL, slots(0.5f)),
    Cand("app unlinkable", 0f, UNLINK),
    // the shipped "Unlinkable" preset (VoicePresets)
    Cand("preset unlinkable", 0f, p(F.P_VOICE_SLOTS to 1f, F.P_EMO_MASK to 1f, F.P_LOWCUT to 300f, F.P_HICUT to 3400f)),
    // 2026-12-15: irreversible mode alone and the shipped profiles that use it (Medium strength)
    Cand("irreversible only", 0f, p(F.P_IRREV to 1f)),
    // 2026-12-15: the newer basic-mode controls, alone and on top of the Anonymous profile
    Cand("dry mic colouring", 0f, p(F.P_MICFP to 1f)),
    Cand("dry background removal", 0f, p(F.P_DENOISE to 1f)),
    Cand("dry breath gate", 0f, p(F.P_BREATH_GATE to 1f)),
    Cand("dry articulation .5", 0f, p(F.P_VNORM to 0.5f)),
    Cand("dry articulation 1", 0f, p(F.P_VNORM to 1f)),
    // 2026-12-23: room echo, voice quality, nasality, voiced consonants
    Cand("dry room echo", 0f, p(F.P_DEREVERB to 1f)),
    Cand("dry voice quality", 0f, p(F.P_CORDS_STD to 1f)),
    Cand("dry nasality", 0f, p(F.P_NASAL_STD to 1f)),
    Cand("dry voiced consonants", 0f, p(F.P_SOFT_STD to 1f)),
    Cand("anon preset + mic", 0f, with(BAL, F.P_RANDOM to 0.4f, F.P_MICFP to 1f)),
    Cand("anon preset + articulation .5", 0f, with(BAL, F.P_RANDOM to 0.4f, F.P_VNORM to 0.5f)),
    Cand("anon preset + all four", 0f, with(BAL, F.P_RANDOM to 0.4f, F.P_MICFP to 1f, F.P_DENOISE to 0.7f, F.P_BREATH_GATE to 1f, F.P_VNORM to 0.5f)),
) + com.taocrypt.micmask.inject.VoicePresets.ALL.filter { it.fx[F.P_IRREV] > 0f }.map { Cand("preset " + PRESET_EN.getOrDefault(it.name, it.name), it.semis, it.fx) }

