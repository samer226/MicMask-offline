package com.taocrypt.micmask

import android.content.Context
import com.taocrypt.micmask.speech.AlarmEar
import com.taocrypt.micmask.speech.CedTagger
import com.taocrypt.micmask.speech.Decim3
import com.taocrypt.micmask.speech.SpeechLine
import com.taocrypt.micmask.speech.SpeechModel
import com.taocrypt.micmask.speech.SpeechModels
import com.taocrypt.micmask.speech.Telling
import com.taocrypt.micmask.speech.Transcriber
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File

/**
 * A finished recording that others are about to get. [open] = its sound (48 kHz); [own] = the same words in the user's real voice, if the app still has them; [name] and [file] = what would be
 * shared, null = only the sound goes into the call; [text] = what is said in it, if known; [send] = it waits for the user, this sends it
 */
class Finished(val name: String? = null, val file: File? = null, val text: String = "", val own: (() -> ShortArray)? = null, val send: (() -> Unit)? = null, val open: () -> ShortArray)

enum class CheckItem { VOICE, PLACE, WORDS, FILE }
/** [good]: true = fine, false = look at it again, null = couldn't check */
class CheckAnswer(val good: Boolean?, val text: String)
data class CheckState(val of: Finished, val answers: Map<CheckItem, CheckAnswer> = emptyMap(), val said: List<String> = emptyList(), val marks: List<List<IntRange>> = emptyList(), val at: Float = 0f)
/** [text] = null while it is being written; [again] writes it anew */
data class TextState(val name: String, val text: String?, val at: Float = 0f, val error: String = "", val again: (() -> Unit)? = null)

/**
 * "Check before you send" and the written text of recordings, in the app process on a thread of their own, one after the other. Each model is in memory only while it is used.
 * What was said is in [check] and [text] until the dialog closes, and never in the log.
 */
class SendCheck(private val ctx: Context) {
    val check = MutableStateFlow<CheckState?>(null)
    val text = MutableStateFlow<TextState?>(null)
    /** The job that may still show something; any other stops at its next step */
    @Volatile private var job = Any()
    private val one = Any()

    fun close() { job = Any(); check.value = null; text.value = null }

    private fun later(what: (stop: () -> Boolean) -> Unit) {
        val me = Any(); job = me
        Thread({ synchronized(one) { if (job === me) what { job !== me } } }, "send-check").apply { priority = Thread.NORM_PRIORITY - 2; start() }
    }

    /** [asr] = the recogniser of Speech mode with its language setting; [done] gets the text. [again] starts this once more */
    fun write(name: String, asr: SpeechModel, lang: String, again: () -> Unit, open: () -> ShortArray, done: (String) -> Unit) {
        text.value = TextState(name, null)
        later { stop ->
            val r = runCatching { hear(open(), asr, lang, stop) { p -> if (!stop()) text.value = TextState(name, null, p) }.joinToString("\n") { it.text }.take(RecInfo.MAX_TEXT) }
            if (stop()) return@later
            r.onSuccess { if (it.isNotEmpty()) done(it) }.onFailure { L.w("Text of a recording failed: ${it.javaClass.simpleName}") }
            text.value = r.fold({ TextState(name, it, error = if (it.isEmpty()) tr("没听出有人说话") else "", again = again) }, { TextState(name, "", error = tr("没写成：{0}", it.message ?: it.javaClass.simpleName), again = again) })
        }
    }

    private fun hear(x48: ShortArray, asr: SpeechModel, lang: String, stop: () -> Boolean, at: (Float) -> Unit): List<SpeechLine> {
        SpeechModels.vadFile(ctx)
        return Transcriber(SpeechModels.root(ctx), asr, lang).use { it.text(to16k(x48), stop, at) }
    }
    internal fun to16k(x: ShortArray): FloatArray { val f = FloatArray(x.size / 3 + 2); return f.copyOf(Decim3().process(x, x.size, f)) }

    /** [words] = the names and words the user wants to hear bleeped, [asr] = null: no recogniser imported */
    fun start(f: Finished, words: List<String>, asr: SpeechModel?, lang: String) {
        check.value = CheckState(f)
        later { stop ->
            fun show(s: (CheckState) -> CheckState) { val c = check.value; if (c != null && !stop()) check.value = s(c) }
            fun ask(q: CheckItem, a: () -> CheckAnswer) { if (stop()) return
                val r = runCatching(a).getOrElse { L.w("Check of a recording: ${q.name} failed: ${it.javaClass.simpleName}"); CheckAnswer(null, tr("出错了：{0}", it.message ?: it.javaClass.simpleName)) }
                show { it.copy(answers = it.answers + (q to r)) } }
            ask(CheckItem.FILE) { file(f) }
            val x = runCatching(f.open).getOrElse { e -> listOf(CheckItem.VOICE, CheckItem.PLACE, CheckItem.WORDS).forEach { q -> ask(q) { throw e } }; return@later }
            ask(CheckItem.VOICE) { voice(f, x) }
            ask(CheckItem.PLACE) { place(x, stop) }
            ask(CheckItem.WORDS) {
                val said = if (f.text.isNotBlank()) f.text.lines().filter { it.isNotBlank() }.map { SpeechLine(0, "", it) }
                    else if (asr == null) return@ask CheckAnswer(null, noAsr()) else hear(x, asr, lang, stop) { p -> show { it.copy(at = p) } }
                if (said.isEmpty()) return@ask CheckAnswer(null, tr("没听出有人说话"))
                val marks = Telling.find(said, words); val n = marks.sumOf { it.size }
                show { it.copy(said = said.map { l -> l.text }, marks = marks) }
                if (n == 0) CheckAnswer(true, tr("没发现号码、地址或名字。自己再看一遍下面的文字")) else CheckAnswer(false, tr("有 {0} 处要再看看，下面标出来了", n))
            }
        }
    }

    private fun voice(f: Finished, x: ShortArray): CheckAnswer {
        val mf = Voiceprint.modelFile(ctx) ?: return CheckAnswer(null, tr("缺声纹模型 {0}，在「模型下载链接」页下载后导入", SpeakerEmbedder.MODEL))
        val print = if (f.own == null) Voiceprint.load(ctx) ?: return CheckAnswer(null, tr("原来的录音没有了，也还没有录入你的声纹")) else null
        fun head(p: ShortArray) = FloatArray(minOf(p.size, SoundBoard.SR * 30)) { p[it] / 32768f }
        val sim = SpeakerEmbedder(mf, 2).use { e -> if (print != null) AnonMeter.like(e, print.emb, head(x)) else AnonMeter.compare(e, head(f.own!!()), head(x)) }
            ?: return CheckAnswer(null, tr("说话太短，比不出来"))
        return CheckAnswer(sim < AnonMeter.UNSURE, (if (print != null) tr("和你录入的声纹比") else tr("和你原来的录音比")) + ": " + AnonMeter.verdict(sim) + " (" + "%.2f".format(sim) + ")")
    }

    private fun place(x: ShortArray, stop: () -> Boolean): CheckAnswer {
        SpeechModels.earFiles(ctx, words = false, sounds = true)
        val t = CedTagger(File(SpeechModels.root(ctx), "tag"))
        val found = try { AlarmEar.scan(to16k(x), t, stop) } finally { t.close() }
        return if (found.isEmpty()) CheckAnswer(true, tr("没听到会暴露你在哪里的声音"))
            else CheckAnswer(false, tr("听到了：{0}", found.entries.joinToString(", ") { (k, s) -> tr(k.label) + " (%d:%02d)".format(s / 60, s % 60) }))
    }

    private fun file(f: Finished): CheckAnswer {
        if (f.name == null) return CheckAnswer(true, tr("没有文件，只有声音进入通话"))
        val bad = listOfNotNull(tr("名字里有日期或时间").takeIf { FileTraces.dated(f.name) }, tr("名字里写着 MicMask").takeIf { f.name.contains("micmask", true) },
            tr("文件里记着制作时间").takeIf { f.file != null && !FileTraces.onlySound(f.file) })
        return if (bad.isEmpty()) CheckAnswer(true, tr("名字和文件里都没有日期")) else CheckAnswer(false, bad.joinToString(", ") + ". " + tr("从 MicMask 里分享会换成随机名字"))
    }

    fun noAsr() = tr("还没有识别模型。在「模型下载链接」页的「语音转写变声」一节下载一个，解压后到 变声 → 语音转写变声 → 导入模型文件夹 导入")
}
