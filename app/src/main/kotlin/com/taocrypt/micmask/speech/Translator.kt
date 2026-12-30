package com.taocrypt.micmask.speech

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import java.io.Closeable
import java.io.File
import java.nio.FloatBuffer
import java.nio.LongBuffer

class TooSlow : Exception("translation took too long")

/** Translates one sentence in one direction; [TooSlow] when [until] (System.nanoTime) has passed */
interface Direction : Closeable { fun translate(sentence: String, until: Long): String }

/** A Mozilla (Firefox) translation model converted to ONNX: folder with enc.onnx, dec.onnx and vocab.spm. Always takes the likeliest next piece */
class MtModel(dir: File) : Direction {
    private val env = OrtEnvironment.getEnvironment()
    private val tok = SpmTokens(File(dir, "vocab.spm").readBytes())
    private val enc = open(File(dir, "enc.onnx"))
    private val dec = try { open(File(dir, "dec.onnx")) } catch (t: Throwable) { enc.close(); throw t }
    private val state = (dec.inputInfo.getValue("s").info as TensorInfo).shape

    private fun open(f: File): OrtSession = OrtSession.SessionOptions().use { o ->
        o.setIntraOpNumThreads(2); o.setInterOpNumThreads(1)
        o.addConfigEntry("session.x64quantprecision", "1")   // PC processors without VNNI calculate int8 models wrongly otherwise; no effect on phones
        env.createSession(f.path, o)
    }

    override fun translate(sentence: String, until: Long): String =
        tok.encode(sentence).let { if (it.isEmpty()) "" else tok.decode(run(LongArray(it.size + 1) { i -> if (i < it.size) it[i].toLong() else END.toLong() }, until)) }

    /** Piece numbers with the end sign → those of the translation, without it */
    internal fun run(ids: LongArray, until: Long): List<Int> {
        fun t(a: LongArray, vararg shape: Long) = OnnxTensor.createTensor(env, LongBuffer.wrap(a), shape)
        val out = ArrayList<Int>()
        t(ids, 1, ids.size.toLong()).use { src -> enc.run(mapOf("ids" to src)).use { r ->
            val memory = r.associate { it.key to it.value as OnnxTensor }
            var s = OnnxTensor.createTensor(env, FloatBuffer.allocate(state.fold(1L) { a, b -> a * b }.toInt()), state)
            var last: AutoCloseable = s   // owns s
            try {
                while (out.size < 2 * ids.size + 10) {   // a model that finds no end repeats itself
                    if (System.nanoTime() > until) throw TooSlow()
                    val step = t(longArrayOf(out.lastOrNull()?.toLong() ?: -1L), 1, 1).use { p -> t(longArrayOf(out.size.toLong()), 1).use { n -> dec.run(memory + mapOf("prev" to p, "pos" to n, "s" to s)) } }
                    last.close(); last = step; s = step.get("s2").get() as OnnxTensor
                    val l = (step.get("logits").get() as OnnxTensor).floatBuffer
                    var best = 0; for (i in 1 until l.limit()) if (l.get(i) > l.get(best)) best = i
                    if (best == END) break
                    out += best
                }
            } finally { last.close() }
        } }
        return out
    }

    override fun close() { runCatching { enc.close() }; runCatching { dec.close() } }
    private companion object { const val END = 0 }
}

/**
 * Speech mode's translation: English, French and Arabic into each other, Arabic ↔ French by way of English. [open] loads one direction ("fren" = French to English).
 * Whatever goes wrong, nothing is spoken instead of the translation: [say] returns the reason for the screen. Worker thread only.
 */
class Interpreter(private val log: (Char, String) -> Unit, private val open: (String) -> Direction) : Closeable {
    private val loaded = HashMap<String, Direction>()
    private fun direction(d: String) = loaded.getOrPut(d) { open(d) }

    /** Loads [dirs] before the first sentence and drops the others. One that doesn't load is tried again, and reported, by [say] */
    fun prepare(dirs: List<String>) {
        (loaded.keys - dirs.toSet()).forEach { loaded.remove(it)?.close() }
        for (d in dirs) runCatching { direction(d) }.onFailure { log('W', "translation model $d: ${it.javaClass.simpleName}") }
    }

    /** Sentence by sentence, [speak] gets each translation as soon as it is there. null = all spoken, otherwise why the rest isn't: lang, model, slow */
    fun say(text: String, from: String, to: String, speak: (String) -> Unit): String? {
        val route = route(from, to) ?: return "lang"
        for (part in split(text)) {
            val t0 = System.nanoTime()
            // some recognisers write capitals only, the models never saw such text
            val t = try { val m = route.map { direction(it) }; val until = System.nanoTime() + LIMIT_NS
                m.fold(if (part.none { it.isLowerCase() } && ' ' in part) part.lowercase() else part) { s, d -> d.translate(s, until) }
            } catch (_: TooSlow) { return "slow" } catch (e: Throwable) { log('W', "translation $from>$to failed: ${e.javaClass.simpleName}"); return "model" }
            log('I', "translation $from>$to: ${(System.nanoTime() - t0) / 1_000_000} ms, ${part.length} chars -> ${t.length}")   // never the text
            if (t.any { it.isLetterOrDigit() }) speak(t)
        }
        return null
    }

    override fun close() { loaded.values.forEach { it.close() }; loaded.clear() }

    companion object {
        val LANGS = listOf("en", "fr", "ar")
        /** Per sentence, both steps of Arabic ↔ French together */
        internal const val LIMIT_NS = 5_000_000_000L
        private const val LONG = 250

        /** Directions one after the other, empty for the same language, null if it can't be done */
        fun route(from: String, to: String): List<String>? = when {
            from !in LANGS || to !in LANGS -> null
            from == to -> emptyList()
            from == "en" || to == "en" -> listOf(from + to)
            else -> listOf(from + "en", "en$to")
        }

        /** The directions a session needs when the recogniser hears [heard] ("" = it detects the language); none without a target */
        fun needed(heard: String, to: String): List<String> = (if (heard.isEmpty()) LANGS else listOf(heard)).flatMap { route(it, to).orEmpty() }.distinct()

        // After ! and ?, after . and … only behind a word of three letters or more ("M. Dupont" and "3.5" stay whole); with closing quotes. The models tend to skip a short question in front of a longer sentence
        private val STOP = Regex("(?<=(?:[\\p{L}\\p{N}]{3}[ \u00A0\u202F]?[.\u2026]|[!?\u061F\u061B])[\"\u00BB\u201D)]{0,2})\\s+|\\n+")
        internal fun split(text: String): List<String> = text.split(STOP).flatMap { s ->
            val out = ArrayList<String>(); var rest = s.trim()
            while (rest.length > LONG) {
                val cut = rest.lastIndexOfAny(charArrayOf(',', ';', ':', '\u060C'), LONG).takeIf { it > LONG / 3 } ?: rest.lastIndexOf(' ', LONG).takeIf { it > 0 } ?: LONG
                out += rest.substring(0, cut + 1).trim(); rest = rest.substring(cut + 1).trim()
            }
            out + rest
        }.filter { p -> p.any { it.isLetterOrDigit() } }

        private val FR = "je j tu il elle nous vous ils elles le la les l un une des du de et est es c ce cette suis sont ai ne n pas que qu qui quoi dans pour sur avec mon ma ton ta ça oui non bonjour bonsoir salut merci bien très".split(' ').toSet()
        private val EN = "i you he she it we they the an of to and is am are was do don not that this in for with my your hello hi yes no thanks thank what how where can will ll ve re ok okay please".split(' ').toSet()
        /** The language of typed text: Arabic letters, or whose small words it has more of; "" = can't tell */
        fun guess(text: String): String {
            if (VowelMarks.isArabic(text)) return "ar"
            val w = text.lowercase().split(Regex("[^\\p{L}]+"))
            val fr = w.count { it in FR || it.any { c -> c in "éèêëàâçùûîïôœ" } }; val en = w.count { it in EN }
            return if (fr > en) "fr" else if (en > fr) "en" else ""
        }
    }
}
