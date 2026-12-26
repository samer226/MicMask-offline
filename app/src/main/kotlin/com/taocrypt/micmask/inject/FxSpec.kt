package com.taocrypt.micmask.inject

import com.taocrypt.micmask.inject.FxChain.Companion as F

/**
 * One adjustable value of the voice/effect parameter array (the array the UI, presets, share codes and the
 * injector exchange). [min]..[max] is both the slider range and the clamp applied to untrusted input (share codes).
 * [label] is a Chinese i18n key (English in assets/i18n/en.json). [unit] controls display/entry:
 *  "%" stored 0..1 (or −1..1, 0..2) shown ×100 · "st" semitones · "dB" · "Hz" · "hz1" Hz with 0.1 steps ·
 *  "ms" · "x" ratio shown ×100 % · "q" filter Q · "gate"/"lowcut"/"hicut" show "off" at their off end.
 * [group]: which UI card; [adv]: shown under that card's "Advanced" expander.
 */
class Spec(val idx: Int, val label: String, val min: Float, val max: Float, val def: Float, val unit: String,
           val group: Int, val adv: Boolean = false)

object FxSpec {
    const val G_PITCH = 0
    const val G_SOURCE = 1
    const val G_RESONANCE = 2
    const val G_FORMANTS = 3
    const val G_DYNAMICS = 4
    const val G_TIMING = 5
    const val G_ENV = 6
    /** Shown only in the sound card's rack (output gain is the basic mode's own gain slider) */
    const val G_HIDDEN = 7
    const val G_PRIVACY = 8
    const val G_MUSIC = 9
    /** Each vowel's F1 / F2, shown inside the resonance card like [G_FORMANTS] */
    const val G_VOWELS = 10

    val SCALES = listOf(intArrayOf(0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11), intArrayOf(0, 2, 4, 5, 7, 9, 11), intArrayOf(0, 2, 3, 5, 7, 8, 10),
        intArrayOf(0, 2, 4, 7, 9), intArrayOf(0, 3, 5, 6, 7, 10))
    /** Semitones above the root of each chord choice of [F.P_VOC_CHORD] */
    val CHORDS = listOf(intArrayOf(0), intArrayOf(0, 12), intArrayOf(0, 7), intArrayOf(0, 4, 7), intArrayOf(0, 3, 7))

    /** Extra voices of each choice of [F.P_HARM_TYPE] after "your own intervals", as printed in the Roland E-4 manual (semitones above the root, major) */
    val HARMONIES = listOf(intArrayOf(12, -12, 7), intArrayOf(12, -12), intArrayOf(-12), intArrayOf(12), intArrayOf(7), intArrayOf(4), intArrayOf(4, 7),
        intArrayOf(4, -5), intArrayOf(4, 7, 11), intArrayOf(4, 7, -1))
    /** The voices of harmony [type] (1..) for someone singing [note]: steps of the key's major or minor scale, so they always fit it; chromatic = fixed intervals */
    fun harmony(type: Int, note: Int, key: Int, scale: Int): IntArray {
        val iv = HARMONIES[type - 1]; if (scale == 0) return iv
        val s = SCALES[if (scale == 2 || scale == 4) 2 else 1]   // pentatonic is part of major, blues goes with minor
        val deg = s.indexOfLast { it <= Math.floorMod(note - key, 12) }
        return IntArray(iv.size) { val up = deg + SCALES[1].indexOf(Math.floorMod(iv[it], 12)) + 7 * Math.floorDiv(iv[it], 12); s[Math.floorMod(up, 7)] + 12 * Math.floorDiv(up, 7) - s[deg] }
    }
    /** Echo time of each choice of [F.P_ECHO_SYNC] in beats, 0 = use the time in ms */
    val BEATS = floatArrayOf(0f, 0.25f, 0.5f, 0.75f, 1f, 2f)

    /** Labels of [F.P_VOWEL]..: F1, F2 of each vowel in [F.VOWELS] order (one line: tools/i18n_check.py reads it) */
    private val VOWEL_NAMES = listOf("元音 a：张嘴（F1）", "元音 a：舌位前后（F2）", "元音 e：张嘴（F1）", "元音 e：舌位前后（F2）", "元音 i：张嘴（F1）", "元音 i：舌位前后（F2）", "元音 o：张嘴（F1）", "元音 o：舌位前后（F2）", "元音 u：张嘴（F1）", "元音 u：舌位前后（F2）")

    val ALL: List<Spec> = listOf(
        // ---- original 17 (ranges = what the UI could produce; P_OUT also carries the user gain) ----
        Spec(F.P_GATE, "噪声门", -80f, -30f, -80f, "gate", G_ENV),
        Spec(F.P_LOWCUT, "低切", 20f, 400f, 20f, "lowcut", G_ENV),
        Spec(F.P_LOW, "胸腔共鸣（低频）", -12f, 12f, 0f, "dB", G_RESONANCE),
        Spec(F.P_MID, "清晰度（中频）", -12f, 12f, 0f, "dB", G_RESONANCE),
        Spec(F.P_HIGH, "明亮度（高频）", -12f, 12f, 0f, "dB", G_RESONANCE),
        Spec(F.P_DRIVE, "嘶吼 / 失真", 0f, 1f, 0f, "%", G_SOURCE),
        Spec(F.P_COMP, "压缩（动态范围）", 0f, 1f, 0f, "%", G_DYNAMICS),
        Spec(F.P_CHORUS, "合唱", 0f, 1f, 0f, "%", G_ENV),
        Spec(F.P_ECHO, "回声", 0f, 1f, 0f, "%", G_ENV),
        Spec(F.P_ECHO_MS, "延时", 60f, 600f, 250f, "ms", G_ENV),
        Spec(F.P_ECHO_FB, "反馈", 0f, 0.85f, 0.35f, "%", G_ENV),
        Spec(F.P_REVERB, "混响", 0f, 1f, 0f, "%", G_ENV),
        Spec(F.P_ROOM, "房间", 0f, 1f, 0.5f, "%", G_ENV),
        Spec(F.P_OUT, "总输出", -24f, 24f, 0f, "dB", G_HIDDEN),
        Spec(F.P_DUCK, "低音炮", 0f, 1f, 0f, "%", G_RESONANCE),
        Spec(F.P_CRUSH, "全损", 0f, 1f, 0f, "%", G_ENV),
        Spec(F.P_PREAMP, "爆音", 0f, 36f, 0f, "dB", G_SOURCE),
        // ---- pitch ----
        Spec(F.P_INTONATION, "语调起伏", 0f, 2f, 1f, "%", G_PITCH),
        Spec(F.P_VIB_DEPTH, "颤音深度", 0f, 1f, 0f, "st", G_PITCH),
        Spec(F.P_VIB_RATE, "颤音速度", 2f, 9f, 5.5f, "hz1", G_PITCH),
        Spec(F.P_JITTER, "音高抖动", 0f, 1f, 0f, "%", G_PITCH),
        // ---- voice source ----
        Spec(F.P_BREATH, "气声", 0f, 1f, 0f, "%", G_SOURCE),
        Spec(F.P_WHISPER, "耳语", 0f, 1f, 0f, "%", G_SOURCE),
        Spec(F.P_RASP, "粗糙度（振幅抖动）", 0f, 1f, 0f, "%", G_SOURCE),
        Spec(F.P_FRY, "气泡音（嘎吱声）", 0f, 1f, 0f, "%", G_SOURCE),
        Spec(F.P_TILT, "发声力度（柔和 ↔ 用力）", -1f, 1f, 0f, "%", G_SOURCE),
        Spec(F.P_HARMONICS, "泛音丰富度", 0f, 1f, 0f, "%", G_SOURCE),
        // ---- resonance ----
        Spec(F.P_FORMANT, "共振峰（声道长度）", -12f, 12f, 0f, "st", G_RESONANCE),
        Spec(F.P_FMT_KEEP, "保留原声音色", 0f, 1f, 0f, "%", G_RESONANCE),
        Spec(F.P_F1, "F1 频率（张嘴程度）", -12f, 12f, 0f, "st", G_FORMANTS),
        Spec(F.P_F2, "F2 频率（舌位）", -12f, 12f, 0f, "st", G_FORMANTS),
        Spec(F.P_F3, "F3 频率（唇形 / 喉部）", -12f, 12f, 0f, "st", G_FORMANTS),
        Spec(F.P_F4, "F4+ 频率（高频共振）", -12f, 12f, 0f, "st", G_FORMANTS),
        Spec(F.P_F1_DB, "F1 强度", -12f, 12f, 0f, "dB", G_FORMANTS),
        Spec(F.P_F2_DB, "F2 强度", -12f, 12f, 0f, "dB", G_FORMANTS),
        Spec(F.P_F3_DB, "F3 强度", -12f, 12f, 0f, "dB", G_FORMANTS),
        Spec(F.P_F4_DB, "F4+ 强度", -12f, 12f, 0f, "dB", G_FORMANTS),
        Spec(F.P_FMT_SHARP, "共振峰清晰度", 0f, 2f, 1f, "%", G_FORMANTS),
        Spec(F.P_NASAL, "鼻音（鼻塞 ↔ 鼻音重）", -1f, 1f, 0f, "%", G_RESONANCE),
        Spec(F.P_RING, "穿透力（约 3 kHz）", -1f, 1f, 0f, "%", G_RESONANCE),
        // ---- dynamics ----
        Spec(F.P_TREMOLO, "颤抖（音量起伏）", 0f, 1f, 0f, "%", G_DYNAMICS),
        Spec(F.P_SIBILANCE, "齿音（去齿音 ↔ 加强）", -1f, 1f, 0f, "%", G_DYNAMICS),
        // ---- timing (record-then-play only) ----
        Spec(F.P_RATE, "语速", 0.5f, 2f, 1f, "x", G_TIMING),
        Spec(F.P_PAUSE, "停顿长度", 0.25f, 2f, 1f, "x", G_TIMING),
        // ---- environment ----
        Spec(F.P_RINGMOD, "金属感（环形调制）", 0f, 1f, 0f, "%", G_ENV),
        Spec(F.P_RINGMOD_HZ, "环形调制频率", 20f, 400f, 80f, "Hz", G_ENV, adv = true),
        Spec(F.P_HICUT, "高切（电话 / 收音机）", 500f, 20000f, 20000f, "hicut", G_ENV),
        // ---- granular: existing effects (also used by the sound card) ----
        Spec(F.P_LOW_HZ, "低频频点", 40f, 500f, 120f, "Hz", G_RESONANCE, adv = true),
        Spec(F.P_MID_HZ, "中频频点", 300f, 5000f, 1500f, "Hz", G_RESONANCE, adv = true),
        Spec(F.P_MID_Q, "中频 Q 值", 0.3f, 4f, 0.9f, "q", G_RESONANCE, adv = true),
        Spec(F.P_HIGH_HZ, "高频频点", 2000f, 12000f, 6000f, "Hz", G_RESONANCE, adv = true),
        Spec(F.P_GATE_REL, "噪声门释放", 5f, 500f, 26f, "ms", G_ENV, adv = true),
        Spec(F.P_COMP_ATK, "压缩起音", 0.5f, 50f, 3f, "ms1", G_DYNAMICS, adv = true),
        Spec(F.P_COMP_REL, "压缩释放", 20f, 1000f, 120f, "ms", G_DYNAMICS, adv = true),
        Spec(F.P_CHORUS_RATE, "合唱速度", 0.1f, 5f, 0.8f, "hz1", G_ENV, adv = true),
        Spec(F.P_CHORUS_DEPTH, "合唱深度", 0f, 2f, 1f, "%", G_ENV, adv = true),
        Spec(F.P_REV_PRE, "混响预延迟", 0f, 100f, 20f, "ms", G_ENV, adv = true),
        Spec(F.P_REV_TONE, "混响音色（暗 ↔ 亮）", -1f, 1f, 0f, "%", G_ENV, adv = true),
        Spec(F.P_SUB_HZ, "低音炮频点", 40f, 200f, 110f, "Hz", G_RESONANCE, adv = true),
        // ---- granular: voice characteristics ----
        Spec(F.P_TRK_MIN, "音高检测下限", 40f, 300f, 60f, "Hz", G_PITCH, adv = true),
        Spec(F.P_TRK_MAX, "音高检测上限", 200f, 1000f, 500f, "Hz", G_PITCH, adv = true),
        Spec(F.P_INTON_SPEED, "语调跟随平滑", 5f, 300f, 40f, "ms", G_PITCH, adv = true),
        Spec(F.P_JIT_RATE, "抖动速度", 2f, 40f, 12f, "hz1", G_PITCH, adv = true),
        Spec(F.P_GRAIN, "变调颗粒（越小延迟越低）", 20f, 80f, 40f, "ms", G_PITCH, adv = true),
        Spec(F.P_BREATH_HZ, "气声频段", 800f, 8000f, 3500f, "Hz", G_SOURCE, adv = true),
        Spec(F.P_RASP_HZ, "粗糙速度", 20f, 150f, 60f, "Hz", G_SOURCE, adv = true),
        Spec(F.P_TILT_HZ, "力度转折频率", 300f, 3000f, 1000f, "Hz", G_SOURCE, adv = true),
        Spec(F.P_HARM_HZ, "泛音起始频率", 1000f, 8000f, 2500f, "Hz", G_SOURCE, adv = true),
        Spec(F.P_F1_HZ, "F1 位置", 250f, 1000f, 500f, "Hz", G_FORMANTS, adv = true),
        Spec(F.P_F2_HZ, "F2 位置", 800f, 2500f, 1500f, "Hz", G_FORMANTS, adv = true),
        Spec(F.P_F3_HZ, "F3 位置", 1800f, 3500f, 2600f, "Hz", G_FORMANTS, adv = true),
        Spec(F.P_F4_HZ, "F4 位置", 3000f, 6000f, 3800f, "Hz", G_FORMANTS, adv = true),
        Spec(F.P_NASAL_HZ, "鼻音频点", 500f, 2000f, 1000f, "Hz", G_RESONANCE, adv = true),
        Spec(F.P_RING_HZ, "穿透力频点", 2000f, 4500f, 3000f, "Hz", G_RESONANCE, adv = true),
        Spec(F.P_TREM_RATE, "颤抖速度", 1f, 12f, 5f, "hz1", G_DYNAMICS, adv = true),
        Spec(F.P_SIB_HZ, "齿音频点", 4000f, 10000f, 6500f, "Hz", G_DYNAMICS, adv = true),
        Spec(F.P_PAUSE_MIN, "最短停顿", 50f, 1000f, 150f, "ms", G_TIMING, adv = true),
        // ---- prosody / expression ----
        Spec(F.P_INFLECT, "语尾升降（下降 ↔ 上扬 / 疑问）", -1f, 1f, 0f, "%", G_PITCH),
        Spec(F.P_EMPHASIS, "重音强调（越响音越高）", 0f, 1f, 0f, "%", G_PITCH),
        Spec(F.P_DYN_EXPR, "音量起伏（平淡 ↔ 夸张）", 0f, 2f, 1f, "%", G_DYNAMICS),
        Spec(F.P_CRACK, "破音（声音断裂）", 0f, 1f, 0f, "%", G_SOURCE),
        Spec(F.P_EXPR_PITCH, "情绪音高偏移", -8f, 8f, 0f, "st", G_HIDDEN),
        // ---- voiceprint protection ----
        Spec(F.P_MCADAMS, "McAdams 变形（100% = 关）", 0.5f, 1.5f, 1f, "x", G_PRIVACY),
        Spec(F.P_MORPH, "通用嗓音（抹去个人音色）", 0f, 1f, 0f, "%", G_PRIVACY),
        Spec(F.P_F0_MAP, "替换音高习惯（平均音高与起伏）", 0f, 1f, 0f, "%", G_PRIVACY),
        Spec(F.P_F0_TGT, "目标平均音高", 70f, 400f, 165f, "Hz", G_PRIVACY, adv = true),
        Spec(F.P_F0_SPREAD, "目标音高起伏", 0.5f, 6f, 2.5f, "st", G_PRIVACY, adv = true),
        Spec(F.P_RANDOM, "每次随机嗓音", 0f, 1f, 0f, "%", G_PRIVACY),
        // ---- music effects ----
        Spec(F.P_TUNE, "音准修正（自动修音）", 0f, 1f, 0f, "%", G_MUSIC),
        Spec(F.P_TUNE_KEY, "调", 0f, 11f, 0f, "key", G_MUSIC),
        Spec(F.P_TUNE_SCALE, "音阶", 0f, 4f, 1f, "scale", G_MUSIC),
        Spec(F.P_TUNE_SPEED, "修音速度（0 = 机械感）", 0f, 200f, 20f, "ms", G_MUSIC),
        Spec(F.P_HARMONY, "和声", 0f, 1f, 0f, "%", G_MUSIC),
        Spec(F.P_HARM_V1, "和声声部 1", -24f, 24f, 4f, "st", G_MUSIC, adv = true),
        Spec(F.P_HARM_V2, "和声声部 2", -24f, 24f, 7f, "st", G_MUSIC, adv = true),
        Spec(F.P_HARM_V3, "和声声部 3", -24f, 24f, 0f, "st", G_MUSIC, adv = true),
        Spec(F.P_VOCODER, "声码器（机器人和弦）", 0f, 1f, 0f, "%", G_MUSIC),
        Spec(F.P_VOC_NOTE, "声码器音高", 0f, 72f, 0f, "note", G_MUSIC, adv = true),
        Spec(F.P_VOC_CHORD, "声码器和弦", 0f, 4f, 0f, "chord", G_MUSIC, adv = true),
        Spec(F.P_ROGER, "对讲机提示音", 0f, 1f, 0f, "%", G_ENV),
        Spec(F.P_BEND_PITCH, "触控板音高", -12f, 12f, 0f, "st", G_HIDDEN),
        Spec(F.P_BEND_FMT, "触控板声音大小", -12f, 12f, 0f, "st", G_HIDDEN),
        Spec(F.P_EMO_MASK, "情绪遮蔽（隐藏情绪起伏）", 0f, 1f, 0f, "%", G_PRIVACY),
        Spec(F.P_OUT_HP, "输出低切（高通）", 20f, 2000f, 20f, "lowcut", G_HIDDEN),
        Spec(F.P_OUT_LP, "输出高切（低通）", 1000f, 20000f, 20000f, "hicut", G_HIDDEN),
        Spec(F.P_VOICE_SLOTS, "每次换一个完全不同的嗓音", 0f, 1f, 0f, "onoff", G_PRIVACY),
        Spec(F.P_IRREV, "不可还原（无法反推出真实声音）", 0f, 1f, 0f, "%", G_PRIVACY),
        Spec(F.P_HUM, "去除电源嗡声", 0f, 1f, 0f, "onoff", G_HIDDEN),
        Spec(F.P_MICFP, "隐藏麦克风特征（每次随机音色）", 0f, 1f, 0f, "%", G_PRIVACY),
        Spec(F.P_DENOISE, "去除背景声（隐藏你在哪里）", 0f, 1f, 0f, "%", G_PRIVACY),
        Spec(F.P_BREATH_GATE, "去除呼吸声和口腔杂音", 0f, 1f, 0f, "%", G_PRIVACY),
        Spec(F.P_VNORM, "统一发音方式（隐藏元音习惯）", 0f, 1f, 0f, "%", G_PRIVACY),
        Spec(F.P_PAUSE_SHUF, "打乱停顿节奏", 0f, 1f, 0f, "onoff", G_HIDDEN),
        Spec(F.P_OUT_CUT, "彻底去除频带外的声音", 0f, 1f, 0f, "onoff", G_HIDDEN),
        Spec(F.P_MIC_OFF, "只发送常用语和音效", 0f, 1f, 0f, "onoff", G_HIDDEN),
        Spec(F.P_TIMING, "打乱发音时长（隐藏说话节奏）", 0f, 1f, 0f, "%", G_PRIVACY),
        Spec(F.P_PROSODY, "中性语调和音量（隐藏旋律与重音）", 0f, 1f, 0f, "%", G_PRIVACY),
        Spec(F.P_PHASE, "隐藏声带特征", 0f, 1f, 0f, "onoff", G_PRIVACY),
        Spec(F.P_ROOM_TONE, "人工静音（停顿里只有同样的轻微噪声）", 0f, 1f, 0f, "onoff", G_PRIVACY),
        Spec(F.P_NO_UM, "去除“嗯”“呃”", 0f, 1f, 0f, "onoff", G_PRIVACY),
        Spec(F.P_PITCH_COMP, "音高压缩（隐藏音高突变）", 0f, 1f, 0f, "%", G_PRIVACY),
        // ---- after the Roland E-4 ----
        Spec(F.P_ROBOT, "固定音高（机器人）", 0f, 4f, 0f, "robot", G_MUSIC),
        Spec(F.P_HARM_TYPE, "和声类型", 0f, 10f, 0f, "harm", G_MUSIC),
        Spec(F.P_VOC_WAVE, "声码器波形", 0f, 4f, 1f, "wave", G_MUSIC, adv = true),
        Spec(F.P_BPM, "速度（BPM）", 60f, 200f, 120f, "bpm", G_ENV, adv = true),
        Spec(F.P_ECHO_SYNC, "延时跟随速度", 0f, 5f, 0f, "beat", G_ENV, adv = true),
        Spec(F.P_OUT_MAX, "最大输出音量", -40f, 0f, 0f, "dB", G_HIDDEN),
        Spec(F.P_OUT_NORM, "音量标准化", 0f, 2f, 0f, "onoff", G_HIDDEN),
        Spec(F.P_OUT_COMP, "输出压缩", 0f, 1f, 0f, "%", G_HIDDEN),
        Spec(F.P_FMT, "只保留选中的共振峰", 0f, 15f, 0f, "onoff", G_HIDDEN),
    ).plus(List(8) { Spec(F.P_FMT + 1 + it, "共振峰范围", 0f, 20000f, 0f, "Hz", G_HIDDEN) }).plus(List(2 * F.NOTCHES) { Spec(F.P_NOTCH + it, "陷波", 0f, 20000f, 0f, "Hz", G_HIDDEN) })
        .plus(micSpecs()).plus(flowSpecs())
        .plus(listOf(Spec(F.P_OUT_BITS, "实时输出位深", 8f, 16f, 16f, "onoff", G_HIDDEN), Spec(F.P_SHUT, "按住说话", 0f, 1f, 0f, "onoff", G_HIDDEN),
            Spec(F.P_SIB_STD, "统一“s”“sh”音（隐藏齿音特征）", 0f, 1f, 0f, "%", G_PRIVACY), Spec(F.P_STOP_STD, "统一“p”“t”“k”力度（隐藏辅音习惯）", 0f, 1f, 0f, "%", G_PRIVACY), Spec(F.P_REBUILD, "重建声音（全部重新合成）", 0f, 1f, 0f, "onoff", G_PRIVACY),
            Spec(F.P_VIB_NAT, "自然颤音（只在拉长的音上、速度会变）", 0f, 1f, 0f, "%", G_PITCH), Spec(F.P_VIB_DELAY, "颤音出现前的时间", 0f, 800f, 250f, "ms", G_PITCH, adv = true),
            Spec(F.P_FALSETTO, "假声", 0f, 1f, 0f, "%", G_SOURCE), Spec(F.P_FALS_ST, "假声音高跳跃", 0f, 12f, 9f, "st", G_SOURCE, adv = true),
            Spec(F.P_ONSET, "发音开头（气声 ↔ 硬起音）", -1f, 1f, 0f, "%", G_SOURCE), Spec(F.P_OFFSET, "发音结尾（气声 ↔ 嘎吱声）", -1f, 1f, 0f, "%", G_SOURCE),
            Spec(F.P_EDGE_STD, "统一发音的开头和结尾（隐藏起音习惯）", 0f, 1f, 0f, "%", G_PRIVACY),
            Spec(F.P_VOWEL_LEN, "元音长度", 0.5f, 2f, 1f, "x", G_TIMING), Spec(F.P_CONS_LEN, "辅音长度", 0.5f, 2f, 1f, "x", G_TIMING)))
        .plus(VOWEL_NAMES.mapIndexed { k, l -> Spec(F.P_VOWEL + k, l, -6f, 6f, 0f, "st", G_VOWELS) })
        .plus(listOf(Spec(F.P_DEREVERB, "去除房间回声（隐藏你所在的房间）", 0f, 1f, 0f, "%", G_PRIVACY), Spec(F.P_CORDS_STD, "统一嗓音质感（隐藏气声和嘎吱声）", 0f, 1f, 0f, "onoff", G_PRIVACY),
            Spec(F.P_NASAL_STD, "统一鼻音程度（隐藏鼻音习惯）", 0f, 1f, 0f, "%", G_PRIVACY), Spec(F.P_SOFT_STD, "统一“m”“n”“l”“r”“z”力度（隐藏浊辅音习惯）", 0f, 1f, 0f, "%", G_PRIVACY),
            Spec(F.P_STUTTER, "口吃", 0f, 1f, 0f, "%", G_HIDDEN), Spec(F.P_LISP, "咬舌", 0f, 1f, 0f, "%", G_HIDDEN), Spec(F.P_SLUSH, "漏风", 0f, 1f, 0f, "%", G_HIDDEN),
            Spec(F.P_SPEED, "实时语速", 0.8f, 1.2f, 1f, "x", G_HIDDEN), Spec(F.P_AIR, "自动换气", 0f, 1f, 0f, "%", G_HIDDEN), Spec(F.P_AIR_DB, "换气音量", -36f, -18f, -24f, "dB", G_HIDDEN)))
        .plus(cardSpecs()).sortedBy { it.idx }

    /** The sound card's modules, in the order of [F.P_CARD] */
    private fun cardSpecs() = listOf(Spec(F.P_RN, "降噪", 0f, 1f, 0f, "%", G_HIDDEN), Spec(F.P_DEHUM, "去嗡", 0f, 2f, 0f, "onoff", G_HIDDEN),
        Spec(F.P_TUBE, "电子管", 0f, 1f, 0f, "%", G_HIDDEN), Spec(F.P_BASS, "动态低音", 0f, 1f, 0f, "%", G_HIDDEN),
        Spec(F.P_LIM_TH, "限幅", -24f, -0.5f, -1f, "dB", G_HIDDEN), Spec(F.P_LIM_REL, "释放", 10f, 500f, 80f, "ms", G_HIDDEN),
        Spec(F.P_DES_AMT, "去齿音", 0f, 1f, 0f, "%", G_HIDDEN), Spec(F.P_DES_TH, "齿音阈值", -50f, 0f, -30f, "dB", G_HIDDEN), Spec(F.P_DES_F, "齿音频率", 3000f, 10000f, 6000f, "Hz", G_HIDDEN),
        Spec(F.P_AGC, "自动增益（AGC）", 0f, 1f, 0f, "onoff", G_HIDDEN), Spec(F.P_AGC_TGT, "目标电平", -30f, -6f, -18f, "dB", G_HIDDEN),
        Spec(F.P_AGC_MAX, "最大增益", 0f, 30f, 12f, "dB", G_HIDDEN), Spec(F.P_AGC_SPD, "调整速度", 0f, 1f, 0.5f, "%", G_HIDDEN),
        Spec(F.P_GATE_HP, "门侧链高通", 20f, 500f, 20f, "lowcut", G_HIDDEN), Spec(F.P_GATE_VAD, "门语音阈值", 0f, 1f, 0f, "%", G_HIDDEN)) +
        List(F.EQ_N) { Spec(F.P_EQ0 + it, "15 段均衡", -12f, 12f, 0f, "dB", G_HIDDEN) } + Spec(F.P_SOFTCLIP, "软削波", 0f, 1f, 0f, "%", G_HIDDEN)

    /** Same order as [FlowCfg.toArray] */
    private fun flowSpecs() = listOf(0f to 1f to 0f, 0.2f to 5f to 1.5f, 0f to 3f to 0f, -40f to -6f to -20f, 0.5f to 10f to 2f, 1f to 60f to 10f, 0f to 5000f to 600f)
        .mapIndexed { i, (r, def) -> Spec(F.P_FLOW + i, "说话节奏", r.first, r.second, def, if (i == 2) "onoff" else "", G_HIDDEN) }

    /** Same order as [MicIn.toArray] and [MicSim.toArray] */
    private fun micSpecs(): List<Spec> {
        fun s(i: Int, min: Float, max: Float, def: Float, unit: String) = Spec(i, if (i < F.P_SIM) "麦克风" else "模拟麦克风", min, max, def, unit, G_HIDDEN)
        var i = F.P_IN
        return listOf(s(i++, -24f, 24f, 0f, "dB"), s(i++, -80f, -20f, -80f, "gate"), s(i++, 20f, 2000f, 20f, "lowcut"), s(i++, 1000f, 20000f, 20000f, "hicut"),
            s(i++, 0f, 1f, 0f, "onoff"), s(i++, 0f, 1f, 0f, "onoff"), s(i++, -40f, 0f, 0f, "dB"), s(i++, 0f, 2f, 0f, "onoff"), s(i++, 0f, 1f, 0f, "%")) +
            List(2 * F.NOTCHES) { s(i++, 0f, 20000f, 0f, "Hz") } + s(i++, 0f, 1f, 0f, "onoff") + List(MicSim.BANDS.size) { s(i++, -MicSim.MAX_DB, MicSim.MAX_DB, 0f, "dB") } +
            listOf(s(i++, 20f, 2000f, 20f, "lowcut"), s(i++, 1000f, 20000f, 20000f, "hicut"), s(i++, -90f, -30f, -90f, "dB"), s(i++, 0f, 1f, 0f, "%"),
                s(i++, 0f, 1f, 0f, "%"), s(i++, 0f, MicSim.RATES.size - 1f, 0f, "onoff"), s(i, 0f, 1f, 0f, "%"))
    }

    init {
        check(ALL.size == F.N && ALL.withIndex().all { (i, s) -> s.idx == i }) { "FxSpec must list every index 0 until N exactly once" }
    }

    fun neutral(): FloatArray = FloatArray(F.N) { ALL[it].def }

    /**
     * Any length → exactly N values: missing entries get defaults (older presets / older app), extras are dropped,
     * NaN becomes the default and everything is clamped to its range (share codes are untrusted input).
     */
    fun sanitize(a: FloatArray): FloatArray = FloatArray(F.N) { i ->
        val s = ALL[i]
        val v = if (i < a.size) a[i] else s.def
        if (v.isNaN()) s.def else v.coerceIn(s.min, s.max)
    }

    fun sanitize(a: List<Float>): FloatArray = sanitize(a.toFloatArray())
}
