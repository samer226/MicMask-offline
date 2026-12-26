package com.taocrypt.micmask.inject

import com.taocrypt.micmask.inject.FxChain.Companion as F

/**
 * Emotion / speaking-style / condition layers for basic mode.
 * Each entry is a set of offsets added on top of the user's own sliders (scaled by the layer's intensity), so the
 * sliders keep their values and turning a layer off restores them exactly. Pitch changes go to P_EXPR_PITCH, which
 * the "keep natural timbre" slider also compensates in the formants (an emotional voice gets higher, the throat doesn't
 * get shorter); at the default 0 that costs nothing extra.
 * Values are starting points from speech-prosody literature (pitch level/range, effort, breathiness, tempo), not tuned by ear.
 */
class Expr(val key: String, val emoji: String, vararg d: Pair<Int, Float>) { val delta: Map<Int, Float> = d.toMap() }

/** Current layer choice. key "" = off. Conditions can be combined. */
data class ExprSel(
    val emo: String = "", val emoAmt: Float = 1f,
    val style: String = "", val styleAmt: Float = 1f,
    val cond: Set<String> = emptySet(), val condAmt: Float = 1f,
    val accent: String = "", val accentAmt: Float = 1f,
) {
    val active get() = emo.isNotEmpty() || style.isNotEmpty() || cond.isNotEmpty() || accent.isNotEmpty()
    fun encode(): String = listOf(emo, emoAmt, style, styleAmt, cond.joinToString(","), condAmt, accent, accentAmt).joinToString("|")
    companion object {
        fun decode(s: String?): ExprSel {
            val p = s?.split('|') ?: return ExprSel()
            if (p.size != 6 && p.size != 8) return ExprSel()   // 6 = saved before accents existed
            fun amt(v: String) = (v.toFloatOrNull() ?: 1f).coerceIn(0f, Expression.MAX_AMT)
            fun known(k: String, l: List<Expr>) = if (l.any { it.key == k }) k else ""
            return ExprSel(known(p[0], Expression.EMOTIONS), amt(p[1]), known(p[2], Expression.STYLES), amt(p[3]),
                p[4].split(',').filter { k -> Expression.CONDITIONS.any { it.key == k } }.toSet(), amt(p[5]),
                known(p.getOrElse(6) { "" }, Expression.ACCENTS), amt(p.getOrElse(7) { "1" }))
        }
    }
}

object Expression {
    const val MAX_AMT = 1.5f

    // Shorthands for readability of the tables below
    private const val PITCH = F.P_EXPR_PITCH; private const val RANGE = F.P_INTONATION; private const val INFL = F.P_INFLECT
    private const val EMPH = F.P_EMPHASIS; private const val DYN = F.P_DYN_EXPR; private const val EFFORT = F.P_TILT
    private const val BREATH = F.P_BREATH; private const val RATE = F.P_RATE; private const val PAUSE = F.P_PAUSE

    val EMOTIONS = listOf(
        Expr("开心", "😊", PITCH to 2f, RANGE to 0.5f, INFL to 0.2f, EFFORT to 0.2f, F.P_RING to 0.2f, F.P_HIGH to 2f, DYN to 0.3f, RATE to 0.08f),
        Expr("兴奋", "🤩", PITCH to 3.5f, RANGE to 0.8f, EMPH to 0.5f, EFFORT to 0.4f, DYN to 0.6f, F.P_RING to 0.3f, F.P_OUT to 2f, RATE to 0.2f, PAUSE to -0.3f),
        Expr("大笑", "😂", PITCH to 3f, RANGE to 0.6f, F.P_TREMOLO to 0.6f, BREATH to 0.35f, F.P_VIB_DEPTH to 0.3f, EFFORT to 0.2f),
        Expr("温柔", "🥰", PITCH to 1f, RANGE to 0.2f, EFFORT to -0.4f, BREATH to 0.2f, DYN to -0.3f, F.P_HIGH to -1f, RATE to -0.08f),
        Expr("调情", "😘", PITCH to -0.5f, RANGE to 0.3f, F.P_INTON_SPEED to 50f, BREATH to 0.35f, F.P_FRY to 0.15f, EFFORT to -0.3f, F.P_LOW to 2f, RATE to -0.15f),
        Expr("感激", "🙏", PITCH to 1f, RANGE to 0.2f, INFL to -0.1f, EFFORT to -0.2f, BREATH to 0.15f, RATE to -0.05f),
        Expr("感动", "🥹", PITCH to 1f, F.P_VIB_DEPTH to 0.15f, BREATH to 0.25f, F.P_CRACK to 0.15f, F.P_JITTER to 0.2f, EFFORT to -0.3f, RATE to -0.1f),
        Expr("平静", "😌", PITCH to -0.5f, RANGE to -0.3f, EFFORT to -0.2f, DYN to -0.3f, RATE to -0.1f, PAUSE to 0.2f),
        Expr("释然", "😮‍💨", PITCH to -1f, INFL to -0.4f, BREATH to 0.35f, EFFORT to -0.3f, RATE to -0.1f),
        Expr("自信", "😎", PITCH to -1f, INFL to -0.4f, EFFORT to 0.2f, F.P_RING to 0.4f, F.P_LOW to 2f, EMPH to 0.3f),
        Expr("坚定", "💪", INFL to -0.4f, EFFORT to 0.4f, EMPH to 0.5f, F.P_RING to 0.3f, F.P_LOW to 1f, RANGE to -0.1f),
        Expr("得意", "😏", RANGE to 0.6f, F.P_INTON_SPEED to 60f, INFL to -0.2f, F.P_NASAL to 0.25f, EMPH to 0.4f, RATE to -0.1f),
        Expr("调皮", "😜", PITCH to 2f, RANGE to 0.7f, INFL to 0.3f, EMPH to 0.3f, F.P_NASAL to 0.1f, RATE to 0.1f),
        Expr("好奇", "🤔", PITCH to 1f, RANGE to 0.3f, INFL to 0.6f),
        Expr("困惑", "😕", RANGE to 0.2f, INFL to 0.4f, F.P_JITTER to 0.1f, RATE to -0.1f, PAUSE to 0.4f),
        Expr("惊讶", "😲", PITCH to 4f, RANGE to 0.8f, INFL to 0.5f, BREATH to 0.2f, EMPH to 0.5f, DYN to 0.4f),
        Expr("惊叹", "😮", PITCH to 1f, RANGE to 0.3f, BREATH to 0.35f, EFFORT to -0.3f, RATE to -0.15f, PAUSE to 0.4f),
        Expr("害怕", "😨", PITCH to 3f, F.P_JITTER to 0.5f, F.P_VIB_DEPTH to 0.15f, F.P_VIB_RATE to 2f, F.P_TREMOLO to 0.3f, F.P_TREM_RATE to 3f,
            BREATH to 0.4f, EFFORT to -0.2f, F.P_CRACK to 0.2f, RATE to 0.15f),
        Expr("焦虑", "😰", PITCH to 1.5f, RANGE to -0.2f, F.P_JITTER to 0.4f, F.P_TREMOLO to 0.2f, F.P_TREM_RATE to 2f, BREATH to 0.2f, RATE to 0.15f, PAUSE to -0.2f),
        Expr("担心", "😟", PITCH to 1f, RANGE to -0.1f, INFL to 0.2f, BREATH to 0.15f, EFFORT to -0.2f, F.P_JITTER to 0.2f),
        Expr("悲伤", "😢", PITCH to -2f, RANGE to -0.5f, INFL to -0.4f, EFFORT to -0.5f, BREATH to 0.25f, DYN to -0.4f, F.P_HIGH to -3f,
            F.P_JITTER to 0.15f, RATE to -0.15f, PAUSE to 0.5f),
        Expr("哭腔", "😭", PITCH to 2f, F.P_JITTER to 0.6f, F.P_VIB_DEPTH to 0.35f, F.P_VIB_RATE to 1f, F.P_TREMOLO to 0.4f, F.P_TREM_RATE to 1f,
            F.P_CRACK to 0.5f, BREATH to 0.4f, F.P_NASAL to -0.4f, RATE to -0.1f),
        Expr("失望", "😞", PITCH to -1.5f, RANGE to -0.3f, INFL to -0.6f, EFFORT to -0.3f, BREATH to 0.15f, DYN to -0.2f, RATE to -0.1f, PAUSE to 0.3f),
        Expr("内疚", "😣", PITCH to -1f, RANGE to -0.4f, EFFORT to -0.4f, BREATH to 0.2f, F.P_JITTER to 0.1f, F.P_OUT to -2f, PAUSE to 0.4f),
        Expr("委屈", "🥺", PITCH to 2.5f, INFL to 0.4f, BREATH to 0.3f, F.P_VIB_DEPTH to 0.15f, EFFORT to -0.3f, F.P_NASAL to 0.2f, F.P_CRACK to 0.15f),
        Expr("害羞", "😳", PITCH to 1.5f, RANGE to -0.2f, EFFORT to -0.4f, BREATH to 0.3f, DYN to -0.4f, F.P_JITTER to 0.15f, F.P_OUT to -3f),
        Expr("生气", "😠", PITCH to 1f, INFL to -0.3f, EFFORT to 0.7f, EMPH to 0.6f, F.P_RING to 0.5f, F.P_DRIVE to 0.15f, F.P_HARMONICS to 0.3f, DYN to 0.5f, F.P_OUT to 2f),
        Expr("暴怒", "🤬", PITCH to 2f, EFFORT to 1f, EMPH to 0.8f, F.P_RING to 0.7f, F.P_DRIVE to 0.35f, F.P_RASP to 0.3f, F.P_HARMONICS to 0.5f,
            DYN to 0.8f, F.P_COMP to 0.4f, F.P_OUT to 4f, RATE to 0.15f),
        Expr("烦躁", "😤", RANGE to -0.2f, INFL to -0.3f, EFFORT to 0.4f, EMPH to 0.4f, F.P_NASAL to 0.15f, BREATH to 0.1f, RATE to 0.1f),
        Expr("厌恶", "🤢", PITCH to -1f, RANGE to 0.2f, INFL to -0.3f, F.P_NASAL to 0.5f, F.P_FRY to 0.2f, RATE to -0.1f),
        Expr("不屑", "😒", PITCH to -1f, RANGE to -0.3f, INFL to -0.5f, F.P_FRY to 0.3f, F.P_NASAL to 0.2f, RATE to -0.15f),
        Expr("无聊", "😑", PITCH to -1.5f, RANGE to -0.7f, INFL to -0.3f, EFFORT to -0.4f, F.P_FRY to 0.3f, DYN to -0.5f, RATE to -0.15f, PAUSE to 0.3f),
        Expr("严肃", "😐", PITCH to -1.5f, RANGE to -0.4f, INFL to -0.3f, EFFORT to 0.1f, F.P_LOW to 2f, DYN to -0.2f, RATE to -0.1f),
        Expr("阴险", "😈", PITCH to -3f, RANGE to 0.3f, F.P_INTON_SPEED to 80f, BREATH to 0.2f, F.P_FRY to 0.25f, EFFORT to -0.2f, F.P_LOW to 3f,
            F.P_REVERB to 0.1f, RATE to -0.2f, PAUSE to 0.5f),
    )

    val STYLES = listOf(
        Expr("喊叫", "📢", PITCH to 3f, RANGE to -0.2f, EFFORT to 0.8f, EMPH to 0.3f, F.P_RING to 0.6f, F.P_HARMONICS to 0.3f, F.P_DRIVE to 0.1f, F.P_COMP to 0.5f, F.P_OUT to 5f),
        Expr("尖叫", "😱", PITCH to 7f, EFFORT to 1f, F.P_DRIVE to 0.4f, F.P_RASP to 0.3f, F.P_RING to 0.8f, F.P_CRACK to 0.3f, F.P_COMP to 0.6f, F.P_OUT to 6f),
        Expr("耳语", "🤫", F.P_WHISPER to 1f, BREATH to 0.3f, DYN to -0.3f, F.P_HIGH to 3f, F.P_LOWCUT to 130f, F.P_OUT to -4f),
        Expr("轻声细语", "🤐", EFFORT to -0.6f, BREATH to 0.3f, DYN to -0.3f, F.P_HIGH to -1f, F.P_OUT to -4f),
        Expr("ASMR", "🎧", F.P_WHISPER to 0.6f, BREATH to 0.4f, EFFORT to -0.5f, F.P_SIBILANCE to 0.5f, F.P_LOW to 3f, DYN to -0.4f, F.P_OUT to -2f, RATE to -0.2f, PAUSE to 0.5f),
        Expr("演讲", "🎤", RANGE to 0.4f, INFL to -0.2f, EMPH to 0.5f, EFFORT to 0.3f, F.P_RING to 0.4f, F.P_REVERB to 0.2f, F.P_ROOM to 0.3f, RATE to -0.1f, PAUSE to 0.5f),
        Expr("新闻播音", "📰", RANGE to -0.2f, EMPH to 0.3f, F.P_RING to 0.3f, F.P_LOW to 2f, F.P_COMP to 0.4f, F.P_LOWCUT to 60f, RATE to 0.05f, PAUSE to -0.1f),
        Expr("电台主播", "📻", RANGE to 0.3f, F.P_LOW to 4f, F.P_HIGH to 3f, F.P_RING to 0.2f, F.P_FRY to 0.1f, F.P_COMP to 0.6f),
        Expr("体育解说", "🏟️", PITCH to 3f, RANGE to 0.8f, EMPH to 0.6f, EFFORT to 0.6f, F.P_RING to 0.5f, F.P_COMP to 0.5f, F.P_OUT to 3f, RATE to 0.25f, PAUSE to -0.4f),
        Expr("客服腔", "📞", PITCH to 2f, RANGE to 0.4f, INFL to 0.3f, F.P_RING to 0.2f, F.P_HIGH to 2f, F.P_COMP to 0.3f, RATE to 0.05f),
        Expr("讲故事", "📖", RANGE to 0.6f, F.P_INTON_SPEED to 30f, EMPH to 0.3f, DYN to 0.4f, EFFORT to -0.1f, RATE to -0.1f, PAUSE to 0.5f),
        Expr("鬼故事", "👻", PITCH to -2f, RANGE to 0.4f, F.P_INTON_SPEED to 80f, BREATH to 0.4f, F.P_WHISPER to 0.3f, F.P_VIB_DEPTH to 0.1f, F.P_VIB_RATE to -2f,
            F.P_REVERB to 0.3f, F.P_ROOM to 0.3f, RATE to -0.25f, PAUSE to 0.8f),
        Expr("戏剧腔", "🎭", RANGE to 0.9f, EMPH to 0.6f, DYN to 0.7f, F.P_VIB_DEPTH to 0.15f, F.P_RING to 0.4f, F.P_REVERB to 0.15f, RATE to -0.1f, PAUSE to 0.4f),
        Expr("唱歌腔", "🎵", RANGE to 0.8f, F.P_INTON_SPEED to 60f, F.P_VIB_DEPTH to 0.35f, F.P_HARMONICS to 0.2f, RATE to -0.1f),
        Expr("哄小孩", "👶", PITCH to 4f, RANGE to 1f, INFL to 0.3f, EFFORT to -0.3f, BREATH to 0.15f, F.P_NASAL to 0.1f, RATE to -0.15f),
        Expr("发号施令", "🫡", PITCH to -1f, INFL to -0.6f, EFFORT to 0.6f, EMPH to 0.6f, F.P_RING to 0.5f, F.P_LOW to 2f, F.P_OUT to 2f, RATE to -0.05f, PAUSE to -0.1f),
        Expr("说教", "🧐", PITCH to -0.5f, RANGE to -0.1f, EMPH to 0.4f, F.P_NASAL to 0.2f, RATE to -0.1f, PAUSE to 0.3f),
        Expr("正式", "💼", RANGE to -0.2f, EFFORT to 0.1f, F.P_RING to 0.2f, F.P_COMP to 0.2f, RATE to -0.05f, PAUSE to 0.2f),
        Expr("随意聊天", "💬", RANGE to 0.2f, EFFORT to -0.1f, F.P_FRY to 0.1f, RATE to 0.1f, PAUSE to -0.2f),
        Expr("疑问上扬", "❓", RANGE to 0.2f, INFL to 0.8f),
        Expr("单调朗读", "🤖", RANGE to -1f, DYN to -0.7f, F.P_COMP to 0.3f),
        Expr("慵懒拖腔", "🦥", PITCH to -1.5f, RANGE to -0.2f, INFL to -0.3f, F.P_INTON_SPEED to 80f, F.P_FRY to 0.3f, BREATH to 0.2f, EFFORT to -0.4f, RATE to -0.3f, PAUSE to 0.4f),
        Expr("急促", "⏩", PITCH to 1f, RANGE to -0.1f, EFFORT to 0.2f, BREATH to 0.1f, RATE to 0.4f, PAUSE to -0.6f),
        Expr("慢条斯理", "🐢", RANGE to -0.1f, F.P_INTON_SPEED to 40f, RATE to -0.3f, PAUSE to 0.6f),
    )

    private const val VOW = F.P_VOWEL   // + 2 * vowel (a e i o u) = F1 (more open), + 1 = F2 (more front)
    // Rough values from descriptive phonetics, not tuned by ear.
    val ACCENTS = listOf(
        Expr("英式口音", "🇬🇧", VOW + 1 to -1.5f, VOW + 6 to -1f, VOW + 9 to 1.5f, RANGE to 0.15f, F.P_CONS_LEN to 0.05f),
        Expr("美式口音", "🇺🇸", VOW + 1 to 1f, VOW + 6 to 1.5f, VOW + 7 to 1f, RANGE to -0.1f, F.P_NASAL to 0.15f, F.P_VOWEL_LEN to 0.05f),
        Expr("苏格兰口音", "🏴󠁧󠁢󠁳󠁣󠁴󠁿", VOW + 2 to -1f, VOW + 6 to -1f, VOW + 9 to 2f, INFL to -0.1f, F.P_VOWEL_LEN to -0.15f),
        Expr("爱尔兰口音", "🇮🇪", VOW + 1 to 1f, VOW + 2 to -0.5f, VOW + 6 to -1f, RANGE to 0.3f, INFL to 0.15f),
        Expr("澳洲口音", "🇦🇺", VOW + 1 to 1.5f, VOW + 2 to -1.5f, VOW + 4 to 1f, VOW + 9 to 2f, INFL to 0.5f, F.P_NASAL to 0.1f),
        Expr("印度口音", "🇮🇳", VOW + 2 to -1f, VOW + 6 to -1f, RANGE to 0.25f, F.P_INTON_SPEED to -15f, EMPH to 0.2f, F.P_VOWEL_LEN to -0.1f, F.P_CONS_LEN to 0.1f),
        Expr("法国口音", "🇫🇷", VOW + 2 to -1f, VOW + 5 to 1f, VOW + 6 to -1f, VOW + 7 to -1f, RANGE to -0.1f, INFL to 0.2f, F.P_NASAL to 0.3f),
        Expr("德国口音", "🇩🇪", VOW + 2 to -1f, VOW + 6 to -1f, VOW + 9 to -1f, INFL to -0.3f, EMPH to 0.2f, F.P_CONS_LEN to 0.15f),
    )

    val CONDITIONS = listOf(
        Expr("感冒鼻塞", "🤧", PITCH to -0.5f, F.P_NASAL to -0.9f, F.P_HIGH to -3f, F.P_RASP to 0.15f, BREATH to 0.1f),
        Expr("喉咙痛", "😖", PITCH to -1f, F.P_RASP to 0.4f, BREATH to 0.3f, F.P_JITTER to 0.3f, EFFORT to -0.4f, F.P_CRACK to 0.15f, F.P_OUT to -2f),
        Expr("声音嘶哑", "🗣️", F.P_RASP to 0.6f, BREATH to 0.5f, F.P_WHISPER to 0.3f, F.P_JITTER to 0.4f, F.P_CRACK to 0.3f, F.P_FRY to 0.2f, EFFORT to -0.3f),
        Expr("失声", "🙊", F.P_WHISPER to 0.8f, BREATH to 0.4f, F.P_RASP to 0.3f, F.P_CRACK to 0.2f, F.P_OUT to -4f),
        Expr("喊哑了", "📣", F.P_RASP to 0.5f, F.P_CRACK to 0.4f, EFFORT to 0.3f, BREATH to 0.3f, F.P_JITTER to 0.3f, F.P_HIGH to -1f),
        Expr("发烧虚弱", "🤒", PITCH to -1f, RANGE to -0.4f, EFFORT to -0.6f, BREATH to 0.35f, F.P_TREMOLO to 0.15f, DYN to -0.4f, F.P_OUT to -3f, RATE to -0.15f, PAUSE to 0.4f),
        Expr("恶心反胃", "🤮", PITCH to -1f, RANGE to -0.4f, EFFORT to -0.4f, BREATH to 0.25f, F.P_JITTER to 0.15f, F.P_OUT to -2f, PAUSE to 0.5f),
        Expr("冷得发抖", "🥶", EFFORT to 0.1f, F.P_TREMOLO to 0.6f, F.P_TREM_RATE to 4f, F.P_VIB_DEPTH to 0.4f, F.P_VIB_RATE to 3f, F.P_JITTER to 0.4f),
        Expr("气喘吁吁", "🥵", PITCH to 1f, BREATH to 0.6f, F.P_TREMOLO to 0.3f, F.P_TREM_RATE to -3.5f, F.P_CRACK to 0.1f, F.P_OUT to -1f, RATE to 0.1f, PAUSE to 0.3f),
        Expr("边跑边说", "🏃", BREATH to 0.4f, F.P_TREMOLO to 0.4f, F.P_TREM_RATE to -2.5f, F.P_VIB_DEPTH to 0.2f, F.P_VIB_RATE to -3f, F.P_JITTER to 0.2f),
        Expr("喘鸣", "🫁", BREATH to 0.5f, F.P_BREATH_HZ to -2000f, F.P_TREMOLO to 0.2f, F.P_TREM_RATE to -3f, F.P_RASP to 0.2f, F.P_JITTER to 0.2f),
        Expr("疲惫困倦", "😴", PITCH to -2f, RANGE to -0.6f, INFL to -0.5f, EFFORT to -0.6f, F.P_FRY to 0.4f, BREATH to 0.25f, DYN to -0.5f, RATE to -0.25f, PAUSE to 0.6f),
        Expr("刚睡醒", "🛌", PITCH to -2.5f, RANGE to -0.3f, F.P_FRY to 0.5f, F.P_RASP to 0.25f, BREATH to 0.2f, EFFORT to -0.3f, F.P_HIGH to -2f),
        Expr("刚哭过", "🥲", PITCH to 0.5f, F.P_NASAL to -0.6f, F.P_JITTER to 0.3f, BREATH to 0.25f, F.P_CRACK to 0.2f, F.P_VIB_DEPTH to 0.1f),
        Expr("醉酒", "🥴", RANGE to 0.6f, F.P_INTON_SPEED to 120f, F.P_JITTER to 0.4f, F.P_JIT_RATE to -8f, F.P_VIB_DEPTH to 0.25f, F.P_VIB_RATE to -3f,
            DYN to 0.5f, EMPH to 0.3f, F.P_F2 to -1f, F.P_HIGH to -2f, F.P_NASAL to 0.1f, RATE to -0.2f, PAUSE to 0.4f),
        Expr("烟嗓", "🚬", PITCH to -2f, F.P_FRY to 0.3f, F.P_RASP to 0.35f, BREATH to 0.2f, F.P_HARMONICS to 0.2f, F.P_LOW to 2f, F.P_HIGH to -2f),
        Expr("变声期", "🧑", PITCH to 1f, F.P_CRACK to 0.7f, F.P_JITTER to 0.3f, F.P_RASP to 0.1f),
        Expr("老年声颤", "👴", F.P_TREMOLO to 0.35f, F.P_TREM_RATE to 0.5f, F.P_VIB_DEPTH to 0.2f, F.P_VIB_RATE to -0.5f, F.P_JITTER to 0.5f, BREATH to 0.3f,
            F.P_RASP to 0.2f, EFFORT to -0.3f, F.P_HIGH to -2f, RATE to -0.15f),
        Expr("鼻音过重", "👃", F.P_NASAL to 0.9f, F.P_F1_DB to -3f, F.P_FMT_SHARP to -0.2f),
        Expr("嘴里含东西", "🍬", F.P_F1 to -3f, F.P_F2 to -2f, F.P_F2_DB to -4f, F.P_F3_DB to -4f, F.P_FMT_SHARP to -0.4f, F.P_HIGH to -6f, F.P_HICUT to -14000f, F.P_NASAL to 0.2f),
        Expr("戴口罩", "😷", F.P_HICUT to -14000f, F.P_HIGH to -5f, F.P_F3_DB to -3f, F.P_F4_DB to -5f, F.P_SIBILANCE to -0.4f),
        Expr("口吃", "🔂", F.P_STUTTER to 0.6f),
        Expr("咬舌", "😛", F.P_LISP to 0.9f),
        Expr("漏风", "👅", F.P_SLUSH to 0.9f),
    )
    /** What an AI voice can have too: the AI makes the voice, but not when and how clearly it speaks */
    private val FOR_AI = listOf(F.P_STUTTER, F.P_LISP, F.P_SLUSH)
    val AI_CONDITIONS = CONDITIONS.filter { it.delta.keys.all { i -> i in FOR_AI } }
    fun forAi(sel: ExprSel) = sel.copy(emo = "", style = "", accent = "", cond = AI_CONDITIONS.map { it.key }.filter { it in sel.cond }.toSet())
    fun applyAi(a: FloatArray, sel: ExprSel) { val b = apply(FxSpec.neutral(), forAi(sel)); for (i in FOR_AI) a[i] = b[i] }

    /** The user's slider values with the chosen layers added on top, clamped to every parameter's range */
    fun apply(base: FloatArray, sel: ExprSel): FloatArray {
        if (!sel.active) return base
        val out = FxSpec.sanitize(base)
        fun add(e: Expr?, amt: Float) { e?.delta?.forEach { (i, v) -> out[i] += v * amt } }
        add(EMOTIONS.firstOrNull { it.key == sel.emo }, sel.emoAmt)
        add(STYLES.firstOrNull { it.key == sel.style }, sel.styleAmt)
        add(ACCENTS.firstOrNull { it.key == sel.accent }, sel.accentAmt)
        CONDITIONS.filter { it.key in sel.cond }.forEach { add(it, sel.condAmt) }
        return FxSpec.sanitize(out)
    }
}
