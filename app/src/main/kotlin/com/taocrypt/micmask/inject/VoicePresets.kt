package com.taocrypt.micmask.inject

import com.taocrypt.micmask.inject.FxChain.Companion as F
import kotlin.math.pow

/**
 * A built-in basic-mode voice. [name] is an i18n key; [anon] = listed with the anonymity profiles.
 * [shields]: measured anonymity at Light / Medium / Strong (0–4, see [VoicePresets.SHIELDS]); -1 = not measured.
 */
class VoicePreset(val name: String, val semis: Float, val fx: FloatArray, val anon: Boolean = false) {
    val shields: IntArray get() = VoicePresets.SHIELDS[name] ?: intArrayOf(-1, -1, -1)
    /** Settings at strength [level] (0 = Light, 1 = Medium = as defined, 2 = Strong) */
    fun at(level: Int): FloatArray = VoicePresets.scale(fx, VoicePresets.k(level))
    fun semisAt(level: Int): Float = semis * VoicePresets.k(level)
}

object VoicePresets {
    /** Light / Medium / Strong: how far each setting moves away from neutral */
    val LEVELS = floatArrayOf(0.6f, 1f, 1.4f)
    fun k(level: Int) = LEVELS[level.coerceIn(0, LEVELS.lastIndex)]

    /**
     * Settings → Privacy → Mask redundant voice traits. A voice carries the same trait in several places: mood in melody, loudness, brightness
     * and speed, the speaker in pulse shape, sound lengths and vowels. With one of them changed or filtered out, the others still tell; these
     * cover what a new voice colour leaves alone. Neutral melody at 100 % includes full pitch compression.
     */
    val REDUNDANT = mapOf(F.P_PROSODY to 1f, F.P_COMP to 1f, F.P_EMO_MASK to 1f, F.P_TIMING to 1f, F.P_PHASE to 1f, F.P_ROOM_TONE to 1f, F.P_VNORM to 0.4f, F.P_SIB_STD to 1f, F.P_STOP_STD to 1f,
        F.P_NASAL_STD to 1f, F.P_SOFT_STD to 1f)
    /** Settings → Privacy → Maximum privacy: the least each protection is turned up to, on top of whatever voice is in use */
    val MAX_PRIVACY = mapOf(F.P_IRREV to 1f, F.P_EMO_MASK to 1f, F.P_RANDOM to 0.4f, F.P_MICFP to 0.7f, F.P_DENOISE to 0.7f, F.P_DEREVERB to 1f, F.P_BREATH_GATE to 1f,
        F.P_HUM to 1f, F.P_PAUSE_SHUF to 1f) + REDUNDANT
    /** Settings → Privacy → Hide from speech analytics: everything programs that judge a speaker measure besides the words: mood, melody, stress, loudness, breathing, hesitation, rhythm */
    val SPEECH = mapOf(F.P_EMO_MASK to 1f, F.P_PROSODY to 1f, F.P_COMP to 1f, F.P_TIMING to 1f, F.P_PAUSE_SHUF to 1f, F.P_BREATH_GATE to 1f, F.P_NO_UM to 1f, F.P_ROOM_TONE to 1f, F.P_VNORM to 0.4f,
        F.P_OUT_NORM to 2f, F.P_FLOW to 0.5f)
    /** What the voice shaper runs on an AI voice: every protection the privacy switches know and a chosen lisp, nothing else that changes the voice itself
     *  (the AI model made that already, and its pitch habits ride in P_F0_*, which the AI engine handles) */
    private val PRIVACY = (MAX_PRIVACY.keys + SPEECH.keys + F.P_NO_UM + F.P_LISP + F.P_SLUSH).toIntArray()
    fun privacyOnly(a: FloatArray): FloatArray = FxChain.neutral().also { n -> for (i in PRIVACY) n[i] = a.getOrElse(i) { n[i] } }

    /** The privacy switches → [a]: turns protections up, never down */
    fun protect(a: FloatArray, max: Boolean, redundant: Boolean, speech: Boolean = false) =
        ((if (max) MAX_PRIVACY else if (redundant) REDUNDANT else emptyMap()).entries + (if (speech) SPEECH else emptyMap()).entries).forEach { (i, v) -> a[i] = maxOf(a[i], v) }

    /** Values that pick something (a note, a frequency, a speed, a filter edge, a switch) rather than say "how much": kept as the profile sets them */
    private val KEEP_UNITS = setOf("Hz", "hz1", "ms", "ms1", "q", "key", "scale", "note", "chord", "onoff", "robot", "harm", "wave", "bpm", "beat", "lowcut", "hicut", "gate")
    private val KEEP_IDX = setOf(F.P_FMT_KEEP, F.P_ROOM, F.P_ECHO_FB, F.P_CHORUS_DEPTH, F.P_REV_TONE, F.P_F0_SPREAD, F.P_HARM_V1, F.P_HARM_V2, F.P_HARM_V3)

    /** [fx] with every "amount" moved [k] times as far from its neutral value (the target pitch geometrically), clamped to range */
    fun scale(fx: FloatArray, k: Float): FloatArray {
        if (k == 1f) return FxSpec.sanitize(fx)
        return FxSpec.sanitize(FloatArray(F.N) { i ->
            val s = FxSpec.ALL[i]; val v = fx.getOrElse(i) { s.def }
            when {
                i == F.P_F0_TGT -> s.def * (v / s.def).pow(k)
                i in KEEP_IDX || s.unit in KEEP_UNITS -> v
                else -> s.def + k * (v - s.def)
            }
        })
    }

    private fun p(vararg kv: Pair<Int, Float>): FloatArray = FxChain.neutral().also { a -> kv.forEach { (k, v) -> a[k] = v } }

    /** Male → female base used by the natural and queen voices: the average pitch is moved to [hz] whatever the speaker's own,
     *  the pitch shifter's formant shift is fully undone (keep timbre 100 %) and the formants then move by [fmt] st only
     *  (a shorter vocal tract: about +15–20 % ≈ +2.5 st), less chest resonance */
    private fun mtf(hz: Float, spread: Float, fmt: Float, vararg kv: Pair<Int, Float>) = p(F.P_F0_MAP to 1f, F.P_F0_TGT to hz, F.P_F0_SPREAD to spread,
        F.P_FMT_KEEP to 1f, F.P_FORMANT to fmt, F.P_LOWCUT to 100f, F.P_LOW to -2f, *kv)

    val ALL: List<VoicePreset> = listOf(
        VoicePreset("原声", 0f, p()),
        VoicePreset("男变女", 5f, p(F.P_HIGH to 3f, F.P_LOW to -3f, F.P_LOWCUT to 120f)),
        VoicePreset("萝莉", 9f, p(F.P_HIGH to 5f, F.P_LOW to -6f, F.P_LOWCUT to 180f)),
        VoicePreset("御姐", 3f, p(F.P_MID to 2f, F.P_REVERB to 0.12f, F.P_COMP to 0.3f)),
        VoicePreset("女变男", -5f, p(F.P_LOW to 4f, F.P_HIGH to -2f)),
        VoicePreset("大叔", -7f, p(F.P_LOW to 5f, F.P_HIGH to -4f, F.P_COMP to 0.4f)),
        VoicePreset("怪兽", -12f, p(F.P_LOW to 6f, F.P_DRIVE to 0.35f, F.P_REVERB to 0.25f, F.P_ROOM to 0.8f)),
        VoicePreset("机器人", 0f, p(F.P_CHORUS to 1f, F.P_DRIVE to 0.25f, F.P_ECHO to 0.3f, F.P_ECHO_MS to 60f, F.P_ECHO_FB to 0.6f)),
        VoicePreset("电话音", 0f, p(F.P_LOWCUT to 400f, F.P_HIGH to -12f, F.P_MID to 6f, F.P_DRIVE to 0.2f)),
        // Gender / age / emotion / style built from the individual characteristics (starting points, all editable)
        VoicePreset("自然女声", 7f, p(F.P_FMT_KEEP to 0.65f, F.P_BREATH to 0.15f, F.P_TILT to -0.2f, F.P_HIGH to 2f, F.P_LOWCUT to 100f, F.P_INTONATION to 1.2f)),
        // Natural male → female: target pitch instead of a fixed shift, so low and high male voices both land in the female range;
        // breathier, a little softer, wider melody (female speech is not only higher). Starting points from the voice literature, not tuned by ear.
        VoicePreset("自然女声（柔和）", 0f, mtf(195f, 3f, 2.3f, F.P_BREATH to 0.15f, F.P_TILT to -0.25f, F.P_HIGH to 1f, F.P_INTONATION to 1.15f)),
        VoicePreset("自然女声（明亮）", 0f, mtf(215f, 3.2f, 2.8f, F.P_BREATH to 0.08f, F.P_RING to 0.15f, F.P_HIGH to 2f, F.P_LOWCUT to 110f, F.P_INTONATION to 1.25f)),
        VoicePreset("自然女声（低沉）", 0f, mtf(175f, 2.8f, 1.8f, F.P_BREATH to 0.12f, F.P_TILT to -0.15f, F.P_LOWCUT to 90f, F.P_LOW to -1f, F.P_INTONATION to 1.1f)),
        VoicePreset("年轻女声", 0f, mtf(230f, 3.5f, 3.2f, F.P_BREATH to 0.12f, F.P_HIGH to 2f, F.P_LOWCUT to 120f, F.P_LOW to -3f, F.P_INTONATION to 1.3f, F.P_INFLECT to 0.1f)),
        // Queens: the male → female base with a character on top
        VoicePreset("女王", 0f, mtf(205f, 3.8f, 2.5f, F.P_INTONATION to 1.45f, F.P_INTON_SPEED to 60f, F.P_EMPHASIS to 0.4f, F.P_RING to 0.3f, F.P_TILT to 0.15f,
            F.P_HIGH to 2f, F.P_LOWCUT to 110f, F.P_DYN_EXPR to 1.3f)),
        VoicePreset("戏精女王", 0f, mtf(215f, 4.5f, 2.6f, F.P_INTONATION to 1.8f, F.P_INTON_SPEED to 80f, F.P_EMPHASIS to 0.6f, F.P_DYN_EXPR to 1.6f,
            F.P_VIB_DEPTH to 0.15f, F.P_VIB_RATE to 5f, F.P_BREATH to 0.15f, F.P_REVERB to 0.08f, F.P_LOWCUT to 110f)),
        VoicePreset("冰山女王", 0f, mtf(180f, 1.8f, 2.2f, F.P_INTONATION to 0.75f, F.P_INFLECT to -0.3f, F.P_RING to 0.25f, F.P_TILT to 0.1f, F.P_BREATH to 0.05f,
            F.P_HIGH to 2.5f, F.P_REVERB to 0.12f, F.P_ROOM to 0.7f, F.P_REV_TONE to 0.3f, F.P_DYN_EXPR to 0.8f)),
        VoicePreset("皇室女王", 0f, mtf(190f, 2.6f, 2f, F.P_INTONATION to 1.1f, F.P_INFLECT to -0.2f, F.P_INTON_SPEED to 90f, F.P_RING to 0.2f, F.P_LOW to 1f,
            F.P_REVERB to 0.2f, F.P_ROOM to 0.9f, F.P_COMP to 0.2f, F.P_LOWCUT to 90f)),
        VoicePreset("邪恶女王", 0f, mtf(170f, 3f, 1.6f, F.P_FRY to 0.2f, F.P_BREATH to 0.2f, F.P_INTONATION to 1.35f, F.P_INTON_SPEED to 100f, F.P_LOW to 2f,
            F.P_REVERB to 0.25f, F.P_ROOM to 0.8f, F.P_REV_TONE to -0.3f, F.P_TILT to -0.1f, F.P_LOWCUT to 80f)),
        VoicePreset("甜心女王", 0f, mtf(240f, 3.5f, 3f, F.P_INTONATION to 1.4f, F.P_INFLECT to 0.3f, F.P_BREATH to 0.15f, F.P_HIGH to 2f, F.P_RING to 0.15f,
            F.P_LOWCUT to 120f, F.P_LOW to -3f)),
        VoicePreset("烟嗓女王", 0f, mtf(175f, 2.6f, 1.8f, F.P_BREATH to 0.35f, F.P_FRY to 0.15f, F.P_RASP to 0.1f, F.P_TILT to -0.35f, F.P_INTON_SPEED to 90f,
            F.P_LOW to 1.5f, F.P_HIGH to -1f, F.P_LOWCUT to 80f)),
        VoicePreset("自然男声", -6f, p(F.P_FMT_KEEP to 0.65f, F.P_LOW to 3f, F.P_TILT to 0.1f, F.P_RING to 0.2f, F.P_INTONATION to 0.85f)),
        VoicePreset("儿童", 9f, p(F.P_FMT_KEEP to 0.45f, F.P_FORMANT to 1f, F.P_LOW to -4f, F.P_HIGH to 2f, F.P_INTONATION to 1.3f)),
        VoicePreset("老人", -2f, p(F.P_JITTER to 0.5f, F.P_TREMOLO to 0.25f, F.P_TREM_RATE to 6f, F.P_BREATH to 0.35f, F.P_RASP to 0.25f, F.P_TILT to -0.3f, F.P_VIB_DEPTH to 0.15f)),
        VoicePreset("开心", 2f, p(F.P_INTONATION to 1.5f, F.P_TILT to 0.2f, F.P_RING to 0.2f, F.P_HIGH to 2f)),
        VoicePreset("悲伤", -2f, p(F.P_INTONATION to 0.6f, F.P_BREATH to 0.25f, F.P_TILT to -0.4f, F.P_TREMOLO to 0.1f, F.P_HIGH to -3f)),
        VoicePreset("愤怒", -1f, p(F.P_INTONATION to 1.3f, F.P_TILT to 0.7f, F.P_DRIVE to 0.25f, F.P_RING to 0.4f, F.P_COMP to 0.5f)),
        VoicePreset("耳语", 0f, p(F.P_WHISPER to 1f, F.P_BREATH to 0.3f, F.P_HIGH to 3f, F.P_LOWCUT to 150f)),
        VoicePreset("金属机器人", 0f, p(F.P_INTONATION to 0f, F.P_RINGMOD to 0.7f, F.P_RINGMOD_HZ to 60f, F.P_CHORUS to 0.3f, F.P_ECHO to 0.2f, F.P_ECHO_MS to 60f)),
        VoicePreset("收音机", 0f, p(F.P_LOWCUT to 300f, F.P_HICUT to 3400f, F.P_MID to 5f, F.P_DRIVE to 0.15f, F.P_COMP to 0.5f)),
        // Characters and places (starting points from the existing controls and the music effects, not tuned by ear).
        // P_OUT cancels what drive, big rooms and ring modulation do to the level, so switching voices mid-call does not jump in volume
        VoicePreset("外星人", 3f, p(F.P_FORMANT to 3f, F.P_RINGMOD to 0.35f, F.P_RINGMOD_HZ to 35f, F.P_VIB_DEPTH to 0.3f, F.P_VIB_RATE to 7f, F.P_CHORUS to 0.3f, F.P_OUT to 8f)),
        VoicePreset("恶魔", -6f, p(F.P_FORMANT to -5f, F.P_HARMONY to 0.6f, F.P_HARM_V1 to -12f, F.P_HARM_V2 to 0f, F.P_DRIVE to 0.25f,
            F.P_REVERB to 0.3f, F.P_ROOM to 0.8f, F.P_LOW to 4f, F.P_OUT to -12f)),
        VoicePreset("花栗鼠", 9f, p(F.P_HIGH to 2f, F.P_LOWCUT to 150f, F.P_INTONATION to 1.3f)),
        VoicePreset("巨人", -9f, p(F.P_FORMANT to -3f, F.P_REVERB to 0.4f, F.P_ROOM to 1f, F.P_LOW to 4f, F.P_INTONATION to 0.8f, F.P_OUT to -5f)),
        VoicePreset("水下", 0f, p(F.P_HICUT to 900f, F.P_VIB_DEPTH to 0.5f, F.P_VIB_RATE to 2.5f, F.P_CHORUS to 0.7f, F.P_CHORUS_DEPTH to 2f,
            F.P_CHORUS_RATE to 0.4f, F.P_REVERB to 0.3f, F.P_LOW to 3f)),
        VoicePreset("扩音喇叭", 0f, p(F.P_LOWCUT to 400f, F.P_HICUT to 3500f, F.P_DRIVE to 0.45f, F.P_MID to 8f, F.P_MID_HZ to 1800f,
            F.P_MID_Q to 1.2f, F.P_RING to 0.5f, F.P_COMP to 0.5f, F.P_OUT to -6f)),
        VoicePreset("山洞", 0f, p(F.P_REVERB to 0.6f, F.P_ROOM to 1f, F.P_ECHO to 0.35f, F.P_ECHO_MS to 380f, F.P_ECHO_FB to 0.45f, F.P_REV_TONE to -0.3f, F.P_OUT to -10f)),
        VoicePreset("太空头盔", 0f, p(F.P_LOWCUT to 250f, F.P_HICUT to 5000f, F.P_REVERB to 0.25f, F.P_ROOM to 0.05f, F.P_REV_PRE to 2f,
            F.P_RING to 0.4f, F.P_CRUSH to 0.1f, F.P_ROGER to 0.6f)),
        VoicePreset("对讲机", 0f, p(F.P_LOWCUT to 400f, F.P_HICUT to 2800f, F.P_DRIVE to 0.35f, F.P_CRUSH to 0.25f, F.P_COMP to 0.6f,
            F.P_ROGER to 1f, F.P_GATE to -45f, F.P_OUT to -4f)),
        VoicePreset("合唱团", 0f, p(F.P_HARMONY to 0.7f, F.P_HARM_V1 to 4f, F.P_HARM_V2 to 7f, F.P_HARM_V3 to -12f, F.P_CHORUS to 0.4f,
            F.P_REVERB to 0.3f, F.P_ROOM to 0.7f)),
        VoicePreset("机器人歌手", 0f, p(F.P_VOCODER to 1f, F.P_VOC_NOTE to 0f, F.P_VOC_CHORD to 3f, F.P_TUNE to 1f, F.P_TUNE_SPEED to 0f, F.P_REVERB to 0.15f)),
        VoicePreset("电音修音", 0f, p(F.P_TUNE to 1f, F.P_TUNE_SPEED to 0f, F.P_TUNE_SCALE to 1f, F.P_CHORUS to 0.2f, F.P_REVERB to 0.15f)),
        // Anonymity profiles
        VoicePreset("轻度匿名", 0f, p(F.P_F0_MAP to 0.7f, F.P_MCADAMS to 0.88f), true),
        VoicePreset("匿名（防声纹识别）", 0f, p(F.P_F0_MAP to 1f, F.P_F0_TGT to 135f, F.P_MCADAMS to 1.25f, F.P_FORMANT to -2f, F.P_RANDOM to 0.4f), true),
        VoicePreset("高音匿名", 0f, p(F.P_F0_MAP to 1f, F.P_F0_TGT to 240f, F.P_F0_SPREAD to 3f, F.P_MCADAMS to 0.65f, F.P_FORMANT to 4f, F.P_RANDOM to 0.4f), true),
        VoicePreset("电话匿名", 0f, p(F.P_F0_MAP to 1f, F.P_F0_TGT to 130f, F.P_MCADAMS to 1.25f, F.P_FORMANT to -2f,
            F.P_HICUT to 3400f, F.P_LOWCUT to 300f, F.P_RANDOM to 0.4f), true),
        VoicePreset("机器匿名", 0f, p(F.P_F0_MAP to 1f, F.P_F0_TGT to 130f, F.P_F0_SPREAD to 0.5f, F.P_MCADAMS to 1.3f,
            F.P_FORMANT to -2f, F.P_RINGMOD to 0.3f, F.P_RINGMOD_HZ to 50f, F.P_RANDOM to 0.4f), true),
        VoicePreset("低沉匿名", 0f, p(F.P_F0_MAP to 1f, F.P_F0_TGT to 105f, F.P_MCADAMS to 1.3f, F.P_FORMANT to -3f, F.P_RANDOM to 0.4f), true),
        VoicePreset("耳语匿名", 0f, p(F.P_WHISPER to 1f, F.P_MCADAMS to 1.3f, F.P_FORMANT to -2f, F.P_RANDOM to 0.5f), true),
        VoicePreset("最强匿名", 0f, p(F.P_F0_MAP to 1f, F.P_F0_TGT to 100f, F.P_F0_SPREAD to 0.8f, F.P_MCADAMS to 1.4f,
            F.P_FORMANT to -4f, F.P_WHISPER to 0.4f, F.P_RINGMOD to 0.25f, F.P_RINGMOD_HZ to 45f, F.P_HICUT to 5000f, F.P_RANDOM to 0.6f), true),
        VoicePreset("防关联匿名", 0f, p(F.P_VOICE_SLOTS to 1f, F.P_EMO_MASK to 1f, F.P_LOWCUT to 300f, F.P_HICUT to 3400f), true),
        // Cannot be undone: knowing these settings does not give the real voice back (secret per-phrase changes, replaced fine structure)
        VoicePreset("不可还原匿名", 0f, p(F.P_F0_MAP to 1f, F.P_F0_TGT to 130f, F.P_MCADAMS to 1.25f, F.P_FORMANT to -2f, F.P_RANDOM to 0.4f, F.P_IRREV to 1f), true),
        // Made from scratch, so there is nothing to undo; the resonances stay where they are, because moving them costs a rebuilt voice half its words
        VoicePreset("重建匿名", 0f, p(F.P_REBUILD to 1f, F.P_F0_MAP to 1f, F.P_F0_TGT to 165f, F.P_FMT_KEEP to 1f, F.P_SIB_STD to 1f, F.P_STOP_STD to 1f, F.P_RANDOM to 0.4f, F.P_IRREV to 0.25f), true),
        VoicePreset("匿名女声", 0f, mtf(205f, 3f, 2.5f, F.P_MCADAMS to 0.85f, F.P_IRREV to 0.7f, F.P_BREATH to 0.1f, F.P_LOWCUT to 110f), true),
        // Warm and cute, still built to hide you: pitch habits replaced, resonances warped (McAdams), secret per-phrase changes and
        // replaced fine structure (irreversible), a random voice per session. Keep timbre 100 % so a low voice going up does not turn chipmunk.
        VoicePreset("可爱匿名", 0f, p(F.P_F0_MAP to 1f, F.P_F0_TGT to 250f, F.P_F0_SPREAD to 3.5f, F.P_FMT_KEEP to 1f, F.P_FORMANT to 3f, F.P_MCADAMS to 0.75f,
            F.P_IRREV to 1f, F.P_RANDOM to 0.4f, F.P_BREATH to 0.12f, F.P_HIGH to 2f, F.P_RING to 0.1f, F.P_INFLECT to 0.2f, F.P_INTONATION to 1.3f,
            F.P_LOWCUT to 140f, F.P_LOW to -3f), true),
        VoicePreset("软萌匿名", 0f, p(F.P_F0_MAP to 1f, F.P_F0_TGT to 215f, F.P_F0_SPREAD to 3f, F.P_FMT_KEEP to 1f, F.P_FORMANT to 2f, F.P_MCADAMS to 0.8f,
            F.P_IRREV to 1f, F.P_RANDOM to 0.4f, F.P_BREATH to 0.25f, F.P_TILT to -0.3f, F.P_LOW to 1f, F.P_INTONATION to 1.25f, F.P_INFLECT to 0.15f,
            F.P_LOWCUT to 110f), true),
        VoicePreset("温暖匿名", 0f, p(F.P_F0_MAP to 1f, F.P_F0_TGT to 150f, F.P_F0_SPREAD to 2.5f, F.P_MCADAMS to 1.25f, F.P_FORMANT to -1.5f,
            F.P_IRREV to 1f, F.P_RANDOM to 0.4f, F.P_BREATH to 0.2f, F.P_TILT to -0.3f, F.P_LOW to 2f, F.P_HIGH to -1.5f, F.P_INTON_SPEED to 70f), true),
        VoicePreset("温柔匿名", 0f, mtf(185f, 2.8f, 2f, F.P_MCADAMS to 0.85f, F.P_IRREV to 1f, F.P_RANDOM to 0.4f, F.P_BREATH to 0.2f, F.P_TILT to -0.35f,
            F.P_INTONATION to 1.15f, F.P_INTON_SPEED to 70f, F.P_LOW to 0f), true),
    )

    /**
     * Anonymity per profile at Light / Medium / Strong, measured with tools/anoneval (CAM++ on 26 LibriSpeech speakers, 2 × 8 s each):
     * how often the recogniser still names the right person from the changed voice (unchanged 100 %, guessing 4 %).
     * 4 = ≤ 15 %, 3 = ≤ 25 %, 2 = ≤ 40 %, 1 = ≤ 70 %, 0 = more (still recognisable). Not listened to.
     * Measured twice (2026-12-15 and 2026-12-17): 防关联匿名, 不可还原匿名, 可爱匿名, 重建匿名 (2026-12-20, again 2026-12-23); the lower rating counts.
     */
    val SHIELDS: Map<String, IntArray> = mapOf(
        "原声" to intArrayOf(0, 0, 0),
        "男变女" to intArrayOf(0, 0, 0),
        "萝莉" to intArrayOf(0, 0, 0),
        "御姐" to intArrayOf(0, 0, 0),
        "女变男" to intArrayOf(0, 0, 0),
        "大叔" to intArrayOf(0, 0, 0),
        "怪兽" to intArrayOf(0, 1, 3),
        "机器人" to intArrayOf(0, 0, 0),
        "电话音" to intArrayOf(0, 0, 0),
        "自然女声" to intArrayOf(0, 0, 1),
        "自然女声（柔和）" to intArrayOf(0, 1, 2),
        "自然女声（明亮）" to intArrayOf(0, 1, 1),
        "自然女声（低沉）" to intArrayOf(0, 1, 1),
        "年轻女声" to intArrayOf(1, 1, 1),
        "女王" to intArrayOf(0, 1, 1),
        "戏精女王" to intArrayOf(1, 2, 2),
        "冰山女王" to intArrayOf(1, 1, 1),
        "皇室女王" to intArrayOf(0, 1, 2),
        "邪恶女王" to intArrayOf(1, 3, 3),
        "甜心女王" to intArrayOf(1, 1, 2),
        "烟嗓女王" to intArrayOf(1, 2, 2),
        "自然男声" to intArrayOf(0, 0, 0),
        "儿童" to intArrayOf(0, 0, 0),
        "老人" to intArrayOf(0, 0, 0),
        "开心" to intArrayOf(0, 0, 0),
        "悲伤" to intArrayOf(0, 0, 0),
        "愤怒" to intArrayOf(0, 0, 0),
        "耳语" to intArrayOf(0, 2, 2),
        "金属机器人" to intArrayOf(0, 0, 0),
        "收音机" to intArrayOf(0, 0, 0),
        "外星人" to intArrayOf(0, 0, 0),
        "恶魔" to intArrayOf(0, 1, 2),
        "花栗鼠" to intArrayOf(0, 0, 0),
        "巨人" to intArrayOf(2, 2, 4),
        "水下" to intArrayOf(0, 0, 0),
        "扩音喇叭" to intArrayOf(0, 0, 0),
        "山洞" to intArrayOf(0, 1, 1),
        "太空头盔" to intArrayOf(0, 0, 0),
        "对讲机" to intArrayOf(0, 0, 1),
        "合唱团" to intArrayOf(0, 0, 2),
        "机器人歌手" to intArrayOf(1, 4, 4),
        "电音修音" to intArrayOf(0, 0, 0),
        "轻度匿名" to intArrayOf(1, 1, 1),
        "匿名（防声纹识别）" to intArrayOf(1, 1, 1),
        "高音匿名" to intArrayOf(0, 2, 3),
        "电话匿名" to intArrayOf(1, 2, 2),
        "机器匿名" to intArrayOf(1, 2, 3),
        "低沉匿名" to intArrayOf(1, 1, 2),
        "耳语匿名" to intArrayOf(0, 1, 1),
        "最强匿名" to intArrayOf(1, 3, 3),
        "防关联匿名" to intArrayOf(3, 2, 2),
        "不可还原匿名" to intArrayOf(1, 2, 2),
        "重建匿名" to intArrayOf(3, 4, 4),
        "匿名女声" to intArrayOf(1, 2, 2),
        "可爱匿名" to intArrayOf(1, 3, 3),
        "软萌匿名" to intArrayOf(2, 3, 3),
        "温暖匿名" to intArrayOf(3, 3, 4),
        "温柔匿名" to intArrayOf(2, 3, 3),
    )

    fun shieldsFor(top1Percent: Float): Int = when {
        top1Percent <= 15f -> 4; top1Percent <= 25f -> 3; top1Percent <= 40f -> 2; top1Percent <= 70f -> 1; else -> 0
    }
}
