package com.taocrypt.micmask

import com.taocrypt.micmask.inject.FxChain.Companion as F
import com.taocrypt.micmask.inject.FxSpec
import com.taocrypt.micmask.inject.VoicePresets
import com.taocrypt.micmask.inject.VoiceShaper
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.sqrt

/** Somebody who always hears the same voice. The secret [seed] decides everything about that voice that [base] ([ContactVoices.BASES]) and [level] (as [VoicePresets.LEVELS]) leave open */
data class Contact(val name: String, val seed: Long, val base: Int, val level: Int) {
    /** Neither the name nor the seed may end up in a log */
    override fun toString() = "Contact"
}

/** The contact whose voice is in use, exactly as it always is */
val UiState.contact: Contact? get() = contactSel?.takeIf { fxPreset == ContactVoices.VOICE && pitchSemis == 0f }

/** A fixed secret voice per contact (Basic voice). Names are typed in the app, never read from the address book */
object ContactVoices {
    /** What the voice in use is called while it is a contact's: names stay out of logs and recordings */
    const val VOICE = "联系人的声音"
    /** Woman, man, any: the anonymity profile a contact's voice starts from */
    val BASES = listOf("温柔匿名", "温暖匿名", "防关联匿名")
    const val NAME_MAX = 30
    /** Two contacts' voices are at least this far apart ([distance]) */
    const val APART = 3f

    /** The profile's random part, turned up fully and drawn from the seed instead of per session, written into ordinary settings: an old injection process gets the voice right too */
    fun fx(c: Contact): FloatArray {
        val p = VoicePresets.ALL.first { it.name == BASES[c.base] }.at(c.level); p[F.P_RANDOM] = 1f
        val (q, st) = VoiceShaper.personal(p, VoiceShaper.draws(c.seed))
        q[F.P_F0_TGT] *= 2f.pow(st / 12f); q[F.P_RANDOM] = 0f; q[F.P_VOICE_SLOTS] = 0f
        return FxSpec.sanitize(q)
    }

    /** Where a voice's pitch and an average speaker's F1–F3 end up, in semitones */
    private fun places(p: FloatArray) = FloatArray(4) { i ->
        12f * log2(if (i == 0) p[F.P_F0_TGT] else 8000f * (micmask.core.FormantEnvShifter.DEF_HZ[i - 1] * 2f.pow((p[F.P_FORMANT] + p[F.P_F1 + i - 1]) / 12f) / 8000f).pow(p[F.P_MCADAMS])) }
    /** How different two voices are: pitch and resonances, in semitones */
    fun distance(a: FloatArray, b: FloatArray): Float { val x = places(a); val y = places(b); return sqrt(x.indices.map { (x[it] - y[it]).pow(2) }.average().toFloat()) }

    /** A new secret whose voice nobody in [others] would take for theirs. Not the farthest one possible: that could be worked out from the others' voices */
    fun newSeed(base: Int, level: Int, others: List<Contact>, rnd: () -> Long = java.security.SecureRandom()::nextLong): Long {
        val taken = others.map { fx(it) }; var best = 0L; var far = -1f
        repeat(200) {
            val s = rnd(); val v = fx(Contact("", s, base, level)); val d = taken.minOfOrNull { distance(v, it) } ?: return s
            if (d >= APART) return s
            if (d > far) { far = d; best = s }
        }
        return best
    }

    /** One line, without control characters, and not cut through the middle of an emoji */
    fun clean(name: String) = name.replace(Regex("[\\p{Cntrl}\\s]+"), " ").trim().take(NAME_MAX).let { if (it.lastOrNull()?.isHighSurrogate() == true) it.dropLast(1) else it }.trim()

    /** One "seed<TAB>base<TAB>level<TAB>name" per line */
    fun encode(l: List<Contact>): String = l.joinToString("\n") { "${it.seed}\t${it.base}\t${it.level}\t${clean(it.name)}" }
    fun decode(s: String?): List<Contact> = s.orEmpty().split('\n').mapNotNull { l ->
        val f = l.split('\t', limit = 4); if (f.size < 4) return@mapNotNull null
        Contact(clean(f[3]).ifEmpty { return@mapNotNull null }, f[0].toLongOrNull() ?: return@mapNotNull null,
            f[1].toIntOrNull()?.takeIf { it in BASES.indices } ?: return@mapNotNull null, f[2].toIntOrNull()?.takeIf { it in VoicePresets.LEVELS.indices } ?: return@mapNotNull null)
    }.distinctBy { it.seed }
}
