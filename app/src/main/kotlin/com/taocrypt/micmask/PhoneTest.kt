package com.taocrypt.micmask

import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.sqrt

/** Guided phone test: the steps, what was found, and the report. No Android here; the work itself is in PhoneTestRun */
object PhoneTest {
    /** A new step = one entry here, its branch in PhoneTestRun, and its texts below */
    class Step(val id: String, private val name: () -> String, private val will: () -> String) { val title get() = name(); val what get() = will() }

    val STEPS = listOf(
        Step("prep", { tr("准备工作") }, { tr("检查权限、运行方式和内存。最好戴上耳机。") }),
        Step("inject", { tr("声音进入其他应用") }, { tr("放一个测试音，看应用能不能收到。约 10 秒。") }),
        Step("basic", { tr("普通变声") }, { tr("屏幕上的句子读两遍：先用平常的声音，再用变过的声音。") }),
        Step("ai", { tr("AI 变声") }, { tr("用你的 AI 音色读一遍句子。启动可能要一分钟。") }),
        Step("card", { tr("虚拟声卡") }, { tr("开着声卡读一遍句子。") }),
        Step("speech", { tr("语音转写变声") }, { tr("读一句话，看手机能不能听懂并用合成声音说出来。") }),
        Step("sound", { tr("表情和音效") }, { tr("请保持安静。放一个表情声音，看应用能不能收到。") }),
        Step("mute", { tr("静音和停止") }, { tr("检查静音时应用是否真的听不到，停止后麦克风是否已放开。") }),
        Step("call", { tr("真实通话") }, { tr("在你常用的聊天软件里打个测试电话或发条语音，然后回答三个问题。") }),
    )

    enum class Verdict { OK, WARN, FAIL, SKIPPED }

    /** [code] says why; [nums] are the only values that reach the report, so it can't hold words, names or files */
    data class Result(val verdict: Verdict, val code: String, val nums: Map<String, Float> = emptyMap())

    fun next(done: Map<String, Result>) = STEPS.firstOrNull { it.id !in done }

    fun encode(done: Map<String, Result>) = done.entries.joinToString("\n") { (id, r) ->
        "$id|${r.verdict}|${r.code}|" + r.nums.entries.joinToString(",") { "${it.key}=${it.value}" } }

    fun decode(s: String): Map<String, Result> = s.lines().mapNotNull { line ->
        val p = line.split('|')
        if (p.size != 4 || STEPS.none { it.id == p[0] }) return@mapNotNull null
        val v = Verdict.values().firstOrNull { it.name == p[1] } ?: return@mapNotNull null
        p[0] to Result(v, p[2], p[3].split(',').mapNotNull { kv -> kv.split('=').takeIf { it.size == 2 }?.let { (k, x) -> x.toFloatOrNull()?.let { k to it } } }.toMap())
    }.toMap()

    // ---- measurements on 48 kHz mono PCM16
    private const val SR = 48000
    private const val FRAME = SR / 100

    private fun frameDb(x: ShortArray): FloatArray = FloatArray(x.size / FRAME) { f ->
        var e = 0.0
        for (i in f * FRAME until (f + 1) * FRAME) e += x[i].toDouble() * x[i]
        val r = sqrt(e / FRAME) / 32768.0
        if (r < 1e-6) -120f else (20 * log10(r)).toFloat()
    }

    /** The loudness that [share] of the time stays below: 0.9 = what the voice reached, not the pauses; 0.98 = also a short sound */
    fun loudDb(x: ShortArray, share: Float = 0.9f): Float = frameDb(x).sorted().let { if (it.isEmpty()) -120f else it[(it.size * share).toInt()] }

    /** Holes of 30..400 ms in the voice. A pause in speech fades out; a dropout is cut off, and the voice is back just as suddenly */
    fun gaps(x: ShortArray): Int {
        val db = frameDb(x)
        var n = 0; var from = -1
        for (i in db.indices) {
            if (db[i] < -75f) { if (from < 0) from = i; continue }
            if (from > 0 && i - from in 3..40 && db[from - 1] > -40f && db[i] > -40f) n++
            from = -1
        }
        return n
    }

    /** Milliseconds until the first clear sound, -1 = none */
    fun onsetMs(x: ShortArray): Int = frameDb(x).indexOfFirst { it > -40f }.let { if (it < 0) -1 else it * 10 }

    /** Median pitch in Hz of the voiced parts, 0 = none found. Autocorrelation at 8 kHz, 70..400 Hz */
    fun pitchHz(x: ShortArray): Float {
        val y = FloatArray(x.size / 6) { i -> var s = 0f; for (j in 0 until 6) s += x[i * 6 + j]; s / 6 / 32768f }
        val win = 320; val lo = 20; val hi = 114
        val floor = maxOf(1e-6f, 10f.pow((loudDb(x) - 17f) / 10f))   // pauses may hum
        val found = ArrayList<Float>()
        var at = 0
        while (at + win + hi < y.size) {
            var e = 0f
            for (i in at until at + win) e += y[i] * y[i]
            if (e / win > floor) {
                val c = FloatArray(hi + 1)
                for (lag in lo..hi) { var p = 0f; var q = 0f
                    for (i in at until at + win) { p += y[i] * y[i + lag]; q += y[i + lag] * y[i + lag] }
                    c[lag] = if (q > 0f) p / sqrt(e * q) else 0f }
                var best = 0f
                for (lag in lo..hi) if (c[lag] > best) best = c[lag]
                // the first peak near the best one: a double period scores as high
                if (best > 0.6f) (lo + 1 until hi).firstOrNull { c[it] >= best * 0.9f && c[it] >= c[it - 1] && c[it] >= c[it + 1] }?.let { found.add(8000f / it) }
            }
            at += win
        }
        return if (found.size < 3) 0f else found.sorted()[found.size / 2]
    }

    // ---- verdicts
    /** [out] what an app heard, [raw] the plain voice if recorded (then the pitch has to differ), [extra] numbers from the running voice changer: rtf, anon, underruns… */
    fun live(out: ShortArray, raw: ShortArray?, extra: Map<String, Float>): Result {
        val db = loudDb(out); val gaps = gaps(out)
        val n = LinkedHashMap(extra)
        n["loudDb"] = db; n["gaps"] = gaps.toFloat()
        val a = raw?.let { pitchHz(it) } ?: 0f; val b = pitchHz(out)
        if (a > 0f) n["pitchRawHz"] = a
        if (b > 0f) n["pitchOutHz"] = b
        val code = when {
            db < -55f -> "silent"
            // the preset was chosen to be at least 6 semitones away from the plain voice
            a > 0f && b > 0f && abs(12 * log2(b / a)) < 2f -> "unchanged"
            db < -38f -> "quiet"
            raw != null && (a == 0f || b == 0f) -> "unclear"
            (n["rtf"] ?: 0f) > 1f -> "slow"
            (n["anon"] ?: 0f) >= AnonMeter.MATCH -> "recognisable"
            gaps > 5 || (n["underruns"] ?: 0f) > 10f -> "gaps"
            else -> "good"
        }
        return Result(when (code) { "good" -> Verdict.OK; "silent", "unchanged" -> Verdict.FAIL; else -> Verdict.WARN }, code, n)
    }

    /** The answer to "did that sound like you?": 1 yes, 0 no, -1 unsure */
    fun heard(r: Result, yes: Int): Result {
        val n = r.nums + ("soundedLikeYou" to yes.toFloat())
        return if (yes == 1 && r.verdict == Verdict.OK) Result(Verdict.WARN, "recognisable", n) else r.copy(nums = n)
    }

    /** [ok] audio sources (of 2) that received the test tone */
    fun inject(ok: Int) = Result(if (ok >= 2) Verdict.OK else if (ok == 1) Verdict.WARN else Verdict.FAIL,
        if (ok >= 2) "good" else if (ok == 1) "oneSource" else "noInject", mapOf("sources" to ok.toFloat()))

    /** [known] something was recognised (never what), [onsetMs] when the synthetic voice began, -1 = not at all */
    fun speech(known: Boolean, onsetMs: Int): Result {
        val code = if (!known) "notRecognised" else if (onsetMs < 0) "late" else "good"
        return Result(if (code == "good") Verdict.OK else if (code == "late") Verdict.WARN else Verdict.FAIL, code,
            mapOf("recognised" to if (known) 1f else 0f) + if (onsetMs >= 0) mapOf("voiceAfterMs" to onsetMs.toFloat()) else emptyMap())
    }

    /** Loudness before and while the sound was played */
    fun sound(quietDb: Float, soundDb: Float) = (soundDb > -50f && soundDb > quietDb + 6f).let { ok ->
        Result(if (ok) Verdict.OK else Verdict.FAIL, if (ok) "good" else "soundLost", mapOf("quietDb" to quietDb, "soundDb" to soundDb)) }

    /** [mutedDb] what an app heard while muted; after the stop: how many recordings run on the phone, and whether ours still does */
    fun mute(mutedDb: Float, recordings: Int, stillLive: Boolean): Result {
        val code = if (mutedDb > -70f) "muteLeak" else if (stillLive) "notStopped" else if (recordings > 0) "stillRecording" else "good"
        return Result(when (code) { "good" -> Verdict.OK; "stillRecording" -> Verdict.WARN; else -> Verdict.FAIL }, code,
            mapOf("mutedDb" to mutedDb, "recordingsAfterStop" to recordings.toFloat(), "stillLive" to if (stillLive) 1f else 0f))
    }

    fun call(heardChanged: Boolean, clear: Boolean, echo: Boolean): Result {
        val code = if (!heardChanged) "callReal" else if (!clear) "callUnclear" else if (echo) "callEcho" else "good"
        return Result(if (code == "good") Verdict.OK else if (code == "callReal") Verdict.FAIL else Verdict.WARN, code,
            mapOf("changed" to if (heardChanged) 1f else 0f, "clear" to if (clear) 1f else 0f, "echo" to if (echo) 1f else 0f))
    }

    /** One plain sentence, and what to try (empty when nothing is wrong) */
    fun words(code: String): Pair<String, String> = when (code) {
        "good" -> tr("一切正常。") to ""
        "skipped" -> tr("已跳过。") to ""
        "notReady" -> tr("还不能开始变声。") to tr("打开「设置」，按提示启动 Shizuku 或授权 root。")
        "noMic" -> tr("没有麦克风权限。") to tr("在「变声」页录一次音，允许使用麦克风。")
        "muted" -> tr("「静音」开着。") to tr("先关掉静音，再测一次。")
        "inUse" -> tr("有应用正在用麦克风。测试会停下变声，对方就会听到你的真声，所以没有开始。") to tr("先结束通话或录音，再测一次。")
        "battery" -> tr("系统可能在后台关掉 MicMask。") to tr("在「设置」里点「电池白名单」。")
        "memory" -> tr("空闲内存很少。") to tr("关掉几个应用再测。")
        "cantMeasure" -> tr("这种运行方式下，手机没法自己听自己。") to tr("用最后一步的真实通话来检查。")
        "oneSource" -> tr("只有一种录音方式收到了声音，有些应用可能听不到变声。") to tr("用最后一步在你的聊天软件里试试。")
        "noInject" -> tr("声音没有进到麦克风里。") to tr("重启 Shizuku 或手机后再测一次。")
        "noStart" -> tr("变声没能启动。") to tr("回「变声」页看提示，或重启手机后再试。")
        "noRecord" -> tr("没法录音。") to tr("关掉正在用麦克风的应用再试。")
        "silent" -> tr("应用什么也听不到。") to tr("靠近麦克风大声读，再测一次。")
        "unclear" -> tr("两次朗读没法比较。") to tr("靠近麦克风大声读，再测一次。")
        "quiet" -> tr("声音太小。") to tr("在「变声」页把音量调大。")
        "slow" -> tr("手机算得比你说得慢，声音会断。") to tr("在「手机」页点「为这台手机测速并优化」。")
        "recognisable" -> tr("别人可能还认得出是你。") to tr("换一个变化更大的音色或预设，并打开更多声纹保护。")
        "gaps" -> tr("声音有断续。") to tr("关掉其他应用和省电模式，再测一次。")
        "unchanged" -> tr("应用听到的好像还是你的真声。") to tr("重启 Shizuku 或手机后再测。在那之前别依赖变声。")
        "noVoice" -> tr("还没有安装音色。") to tr("在「变声」页的 AI 里导入一个。")
        "noSpeech" -> tr("还没有装语音识别模型和语音。") to tr("在「变声」页的语音转写里导入。")
        "late" -> tr("听懂了，但合成声音来得太慢。") to tr("在「变声」页的语音转写里换一个更小的识别模型。")
        "notRecognised" -> tr("没有听懂任何话。") to tr("靠近麦克风，慢一点清楚地读。看看语音转写里选的语言对不对。")
        "noSound" -> tr("没有可用的表情声音。") to tr("打开一次「音效」页再测。")
        "soundLost" -> tr("声音没有到达应用。") to tr("先做第 2 步。通过后，戴上耳机在安静的地方再测。")
        "muteLeak" -> tr("静音时应用还能听到声音。") to tr("别依赖它：用通话软件自己的静音，或挂断。")
        "notStopped" -> tr("停止后变声还在运行。") to tr("重启手机后再测一次。")
        "stillRecording" -> tr("停止后仍有录音在进行，可能是别的应用。") to tr("关掉录音和通话应用后再测。")
        "callReal" -> tr("对方听到的是你的原声。") to tr("先开始变声，再打电话。仍不行就换一个聊天软件试。")
        "callUnclear" -> tr("对方听不清。") to tr("换一个变化小一点的预设，并戴上耳机。")
        "callEcho" -> tr("对方听到回声。") to tr("戴耳机。")
        else -> tr("出错了。") to tr("再测一次。还是这样就把报告发给帮你的人。")
    }

    private val CLASSES = Regex("\\b[A-Z][A-Za-z]{2,40}(?:Exception|Error)\\b")
    /** Only the kind of each error: a message may hold a path, a name or words that were said */
    fun errorKinds(lines: List<String>): List<String> =
        lines.flatMap { l -> CLASSES.findAll(l).map { it.value }.toList() }.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.take(8).map { "${it.key} x${it.value}" }

    /** In English: it is sent to whoever helps. [device] = app, Android, model, processor */
    fun report(device: List<String>, done: Map<String, Result>, errors: List<String>, errorCount: Int): String = buildString {
        appendLine("MicMask phone test")
        device.forEach { appendLine(it) }
        STEPS.forEachIndexed { i, s ->
            val r = done[s.id]
            append("${i + 1}. ${s.id}: ")
            if (r == null) appendLine("not run") else appendLine("${r.verdict} (${r.code})" + r.nums.entries.joinToString("") { " ${it.key}=" + "%.2f".format(java.util.Locale.ROOT, it.value).removeSuffix(".00") })
        }
        appendLine("errors logged: $errorCount")
        errorKinds(errors).forEach { appendLine("  $it") }
    }
}
