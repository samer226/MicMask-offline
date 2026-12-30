package com.taocrypt.micmask.speech

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Base64
import java.util.zip.GZIPInputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Speech mode's translation: tokenizer against the real SentencePiece library, choice of the way, silence instead of the original, import of the file */
class TranslatorTest {
    /** src/test/data/spm: two small vocabularies trained on the app's own texts (B with byte pieces) and what sentencepiece 0.2.3 answers */
    @Test fun tokenizerAgreesWithSentencePiece() {
        val dir = File("src/test/data/spm")
        val v = listOf("A", "B").associateWith { m -> SpmTokens(GZIPInputStream(File(dir, "mini$m.spm.gz").inputStream()).use { it.readBytes() }) }
        fun text(s: String) = String(Base64.getDecoder().decode(s), Charsets.UTF_8)
        val cases = File(dir, "cases.tsv").readLines().map { it.split('\t') }
        assertEquals(90, cases.size)
        for ((m, src, ids, back) in cases) {
            val want = ids.split(' ').filter { it.isNotEmpty() }.map { it.toInt() }; val t = v.getValue(m)
            assertEquals("$m: ${text(src)}", want, t.encode(text(src)).toList())
            assertEquals("$m: ${text(src)}", text(back).replace(" \u2047 ", "").trimStart(), t.decode(want + 0))   // unknown pieces are left out
        }
    }

    @Test fun brokenVocabularyIsRefused() { for (b in listOf(ByteArray(0), ByteArray(50) { 10 }, "hello".toByteArray())) assertThrows(Exception::class.java) { SpmTokens(b) } }

    @Test fun wayFromLanguageToLanguage() {
        assertEquals(listOf("fren"), Interpreter.route("fr", "en")); assertEquals(listOf("enar"), Interpreter.route("en", "ar"))
        assertEquals(listOf("aren", "enfr"), Interpreter.route("ar", "fr")); assertEquals(listOf("fren", "enar"), Interpreter.route("fr", "ar"))
        assertEquals(emptyList<String>(), Interpreter.route("fr", "fr"))
        for ((a, b) in listOf("de" to "en", "" to "fr", "fr" to "de", "en" to "")) assertNull("$a $b", Interpreter.route(a, b))
        // only what the session needs is copied and loaded
        assertEquals(setOf("fren", "aren"), Interpreter.needed("", "en").toSet())
        assertEquals(setOf("enar", "fren"), Interpreter.needed("", "ar").toSet())
        assertEquals(setOf("aren", "enfr"), Interpreter.needed("ar", "fr").toSet())
        assertEquals(emptyList<String>(), Interpreter.needed("", "")); assertEquals(emptyList<String>(), Interpreter.needed("en", "en")); assertEquals(emptyList<String>(), Interpreter.needed("de", "en"))
    }

    @Test fun textIsCutBetweenSentences() {
        assertEquals(listOf("Bonjour ! Ça va ?", "Je vois M. Dupont à 3.30 heures.", "Merci bien"), Interpreter.split("Bonjour ! Ça va ? Je vois M. Dupont à 3.30 heures. Merci bien ...").let { listOf(it[0] + " " + it[1]) + it.drop(2).map { s -> s.removeSuffix(" ...") } })
        assertEquals(listOf("Où es-tu ?", "Je t'attends."), Interpreter.split("Où es-tu ? Je t'attends."))
        assertEquals(listOf("كيف حالك؟", "أنا بخير."), Interpreter.split("كيف حالك؟ أنا بخير."))
        assertEquals(emptyList<String>(), Interpreter.split(" ... \n !"))
        val long = (1..120).joinToString(" ") { "word$it" + if (it % 9 == 0) "," else "" }; val p = Interpreter.split(long)
        assertTrue(p.size > 2 && p.all { it.length <= 251 }); assertEquals(long, p.joinToString(" "))
        assertEquals(600, Interpreter.split("x".repeat(600)).sumOf { it.length })
    }

    @Test fun languageOfTypedText() {
        for ((t, l) in listOf("مرحبا" to "ar", "Bonjour" to "fr", "Où es-tu ?" to "fr", "Je ne sais pas" to "fr", "I don't know" to "en", "Hello" to "en", "Where are you?" to "en", "Taxi" to "", "12" to "")) assertEquals(t, l, Interpreter.guess(t))
    }

    private class Fake(val name: String, val seen: MutableList<String>, val act: (String) -> String) : Direction {
        var closed = false
        override fun translate(sentence: String, until: Long): String { seen += "$name:$sentence"; assertTrue(until - System.nanoTime() in 1..Interpreter.LIMIT_NS); return act(sentence) }
        override fun close() { closed = true }
    }

    @Test fun arabicToFrenchGoesThroughEnglish() {
        val seen = ArrayList<String>(); val spoken = ArrayList<String>(); val i = Interpreter({ _, _ -> }) { d -> Fake(d, seen) { "$it>$d" } }
        assertNull(i.say("كيف حالك؟ أنا بخير.", "ar", "fr") { spoken += it })
        assertEquals(listOf("aren:كيف حالك؟", "enfr:كيف حالك؟>aren", "aren:أنا بخير.", "enfr:أنا بخير.>aren"), seen)
        assertEquals(listOf("كيف حالك؟>aren>enfr", "أنا بخير.>aren>enfr"), spoken)
        // some recognisers write capitals only
        seen.clear(); i.say("WHERE ARE YOU", "en", "fr") {}; assertEquals(listOf("enfr:where are you"), seen)
    }

    /** Whatever goes wrong: a reason, and the original is never spoken */
    @Test fun troubleMeansSilenceAndAReason() {
        val spoken = ArrayList<String>(); val log = ArrayList<String>(); val secret = "Samer habite ici."
        fun why(from: String, open: (String) -> Direction) = Interpreter({ _, m -> log += m }, open).say(secret, from, "en") { spoken += it }
        assertEquals("lang", why("de") { error("not needed") }); assertEquals("lang", why("") { error("not needed") })
        assertEquals("model", why("fr") { throw java.io.FileNotFoundException(secret) }); assertEquals("model", why("fr") { throw UnsatisfiedLinkError(secret) })
        assertEquals("model", why("fr") { d -> Fake(d, ArrayList()) { error(secret) } }); assertEquals("slow", why("fr") { d -> Fake(d, ArrayList()) { throw TooSlow() } })
        assertNull(why("fr") { d -> Fake(d, ArrayList()) { " . " } })   // nothing came out: nothing to say
        assertEquals(emptyList<String>(), spoken); assertTrue(log.isNotEmpty() && log.none { "Samer" in it || "habite" in it })
        // what was translated before the trouble is spoken, the rest is not
        var n = 0; assertEquals("slow", Interpreter({ _, _ -> }) { d -> Fake(d, ArrayList()) { if (n++ == 0) "One." else throw TooSlow() } }.say("Première phrase. Deuxième phrase.", "fr", "en") { spoken += it })
        assertEquals(listOf("One."), spoken)
    }

    @Test fun onlyTheDirectionsInUseStayLoaded() {
        val all = ArrayList<Fake>(); val i = Interpreter({ _, _ -> }) { d -> if (d == "enar") error("missing") else Fake(d, ArrayList()) { it }.also { all += it } }
        i.prepare(listOf("fren", "aren")); i.prepare(listOf("aren", "enar", "enfr"))
        assertEquals(listOf("fren" to true, "aren" to false, "enfr" to false), all.map { it.name to it.closed })
        i.prepare(emptyList()); assertTrue(all.all { it.closed })
    }

    private fun m(k: SpeechKind, n: String) = SpeechModel(k, n, SpeechModels.langOf(k, n))
    private val whisper = m(SpeechKind.ASR, "sherpa-onnx-whisper-tiny"); private val moon = m(SpeechKind.ASR, "sherpa-onnx-moonshine-tiny-en-int8")
    private val siwis = m(SpeechKind.VITS, "vits-piper-fr_FR-siwis-medium-int8"); private val amy = m(SpeechKind.VITS, "vits-piper-en_US-amy-medium"); private val kokoro = m(SpeechKind.KOKORO, "kokoro-int8-multi-lang-v1_0")

    @Test fun whatIsMissing() {
        fun need(into: String, lang: String, dirs: Set<String>, vararg l: SpeechModel) = MtModels.missing(l.toList(), SpeechPrefs(into = into, lang = lang), dirs)
        val all = MtModels.DIRS.toSet()
        assertEquals(emptyList<String>(), need("", "", emptySet()))
        assertEquals(emptyList<String>(), need("en", "", all, whisper, siwis, amy))
        assertEquals(emptyList<String>(), need("en", "", setOf("fren", "aren"), whisper, amy))
        assertEquals(listOf("file"), need("fr", "", setOf("aren", "fren"), whisper, siwis))
        assertEquals(listOf("voice"), need("fr", "", all, whisper, amy)); assertEquals(listOf("voice"), need("ar", "", all, whisper, siwis, amy))
        assertEquals(listOf("asr"), need("en", "", all, moon, amy)); assertEquals(listOf("asr"), need("fr", "ar", all, moon, siwis)); assertEquals(emptyList<String>(), need("fr", "", all, moon, siwis))
        assertEquals(emptyList<String>(), need("en", "", all, whisper, kokoro)); assertEquals(listOf("voice"), need("fr", "", all, whisper, kokoro))   // Kokoro reads French like English
        assertEquals(listOf("file", "voice", "asr"), need("ar", "", emptySet()))
    }

    @Test fun aVoiceThatReallySpeaksTheLanguage() {
        val v = listOf("vits" to "en", "vits" to "fr", "kokoro" to "", "vits" to "")
        assertTrue(SpeechModels.speaks(v, "fr", 0)); assertTrue(SpeechModels.speaks(v, "en", 1)); assertFalse(SpeechModels.speaks(v, "ar", 0))
        assertFalse(SpeechModels.speaks(v, "ar", 2)); assertTrue(SpeechModels.speaks(v, "ar", 3)); assertFalse(SpeechModels.speaks(emptyList(), "en", 0))
    }

    // ---------------------------------------------------------------- MicMask-translation-1.zip
    private fun sha(b: ByteArray) = java.security.MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
    private fun direction(d: String, bad: Boolean = false, info: Boolean = true) = listOf("enc.onnx", "dec.onnx", "vocab.spm").associate { "$d/$it" to ByteArray(3000) { i -> (i * d.hashCode()).toByte() } + it.toByteArray() }.let { f ->
        if (info) f + ("$d/info.json" to ("{\n \"from\": \"${d.take(2)}\", \"sha256\": {" + f.entries.joinToString { (k, v) -> "\"${k.substringAfter('/')}\": \"${sha(if (bad) v + 1 else v)}\"" } + "}\n}").toByteArray()) else f }
    private fun zip(f: Map<String, ByteArray>) = ByteArrayOutputStream().also { o -> ZipOutputStream(o).use { z -> f.forEach { (n, b) -> z.putNextEntry(ZipEntry(n)); z.write(b) } } }.toByteArray()
    private fun home(f: (File) -> Unit) { val h = java.nio.file.Files.createTempDirectory("mt").toFile(); try { f(File(h, "mt").apply { mkdirs() }) } finally { h.deleteRecursively() } }
    private fun unzip(h: File, b: ByteArray, free: Long = 1L shl 40) = MtModels.unzip(b.inputStream(), h) { free }

    @Test fun importsTheFile() = home { h ->
        assertEquals(listOf("fren", "enar"), unzip(h, zip(mapOf("README.txt" to ByteArray(9), "LICENSE-MPL-2.0.txt" to ByteArray(9)) + direction("enar") + direction("fren"))))
        assertEquals(listOf("enar", "fren"), h.list()!!.sorted()); assertEquals(3008L, File(h, "fren/enc.onnx").length())
        assertEquals(listOf("fren"), unzip(h, zip(direction("fren").mapKeys { "MicMask-translation-1/" + it.key })))   // again, packed inside a folder: replaces the old one
        assertEquals(setOf("enar", "fren"), h.list()!!.toSet())
    }

    @Test fun otherFilesAreRefusedAndLeaveNothingBehind() = home { h ->
        unzip(h, zip(direction("aren"))); val good = zip(direction("fren") + direction("enfr"))
        val wrong = mapOf("no zip" to ByteArray(5000) { 7 }, "empty" to ByteArray(0), "other zip" to zip(mapOf("model.onnx" to ByteArray(99), "a/enc.onnx" to ByteArray(9))), "cut off" to good.copyOf(good.size / 2),
            "changed" to zip(direction("fren", bad = true)), "one of two changed" to zip(direction("enfr") + direction("fren", bad = true)), "no info" to zip(direction("fren", info = false)), "part missing" to zip(direction("fren") - "fren/dec.onnx"))
        for ((n, b) in wrong) { assertThrows(n, IllegalStateException::class.java) { unzip(h, b) }; assertEquals(n, listOf("aren"), h.list()!!.toList()) }
        assertThrows("storage", IllegalStateException::class.java) { unzip(h, good, 1000) }; assertEquals(listOf("aren"), h.list()!!.toList())
    }

    @Test fun namesInTheZipCantLeaveTheFolder() = home { h ->
        val evil = listOf("../evil.txt", "../../fren/../enc.onnx", "/abs/enc.onnx", "fren/../../enc.onnx", "fren/x/../../../enc.onnx", "..\\fren\\enc.onnx", "fren/enc.onnx/../../../x").associateWith { ByteArray(5) }
        assertEquals(listOf("fren"), unzip(h, zip(evil + direction("fren"))))
        assertEquals(listOf("mt"), h.parentFile!!.list()!!.toList()); assertEquals(listOf("fren"), h.list()!!.toList()); assertEquals(4, File(h, "fren").list()!!.size)
    }
}
