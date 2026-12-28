package com.taocrypt.micmask

import com.taocrypt.micmask.PhoneTest.Result
import com.taocrypt.micmask.PhoneTest.Verdict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class PhoneTestTest {
    private val sr = 48000
    /** A voice at [hz]: harmonics that fall off, words of 0.5 s that fade in and out with pauses of 0.15 s, over the [noise] of a quiet room */
    private fun voice(hz: Double, sec: Double, loud: Double = 0.2, noise: Double = 0.0003) = java.util.Random(7).let { rnd -> ShortArray((sr * sec).toInt()) { i ->
        val t = i.toDouble() / sr; val w = t % 0.65; val env = (w / 0.05).coerceIn(0.0, 1.0) * ((0.5 - w) / 0.08).coerceIn(0.0, 1.0)
        ((((1..12).sumOf { sin(2 * PI * hz * it * t) / it } / 2 * env * loud) + rnd.nextGaussian() * noise) * 32767).toInt().coerceIn(-32768, 32767).toShort() } }
    private val changed = voice(240.0, 8.0); private val own = voice(120.0, 5.0)

    @Test fun stepsComeInOrderAndSkippedOnesAreNotAskedAgain() {
        assertEquals(listOf("prep", "inject", "basic", "ai", "card", "speech", "sound", "mute", "call"), PhoneTest.STEPS.map { it.id })
        var done = emptyMap<String, Result>(); val seen = ArrayList<String>()
        while (true) { val s = PhoneTest.next(done) ?: break; seen += s.id; done = done + (s.id to Result(Verdict.SKIPPED, "skipped")) }
        assertEquals(PhoneTest.STEPS.map { it.id }, seen)
        assertEquals("ai", PhoneTest.next(done - "ai")?.id)
    }

    @Test fun resultsSurviveARestart() {
        val done = mapOf("prep" to Result(Verdict.WARN, "battery", mapOf("freeMb" to 2100.5f, "mic" to 1f)), "ai" to Result(Verdict.SKIPPED, "noVoice"))
        assertEquals(done, PhoneTest.decode(PhoneTest.encode(done)))
        assertEquals(emptyMap<String, Result>(), PhoneTest.decode(""))
        // what an older or damaged file may hold is left out, the rest stays
        assertEquals(setOf("prep"), PhoneTest.decode("prep|OK|good|a=1,b=x\nold|OK|good|\nai|GREAT|good|\nnonsense").keys)
    }

    @Test fun aChangedVoicePasses() {
        val r = PhoneTest.live(changed, own, mapOf("anon" to 0.1f, "underruns" to 0f))
        assertEquals(r.toString(), Verdict.OK, r.verdict)
        assertEquals(120f, r.nums.getValue("pitchRawHz"), 4f); assertEquals(240f, r.nums.getValue("pitchOutHz"), 8f)
        assertEquals(0f, r.nums["gaps"])
    }

    @Test fun whatIsWrongIsNamed() {
        fun code(out: ShortArray, raw: ShortArray? = own, vararg extra: Pair<String, Float>) = PhoneTest.live(out, raw, mapOf(*extra)).let { it.code to it.verdict }
        assertEquals("silent" to Verdict.FAIL, code(ShortArray(sr * 8)))
        assertEquals("silent" to Verdict.FAIL, code(ShortArray(0)))
        // the most dangerous case: apps get the plain voice
        assertEquals("unchanged" to Verdict.FAIL, code(voice(122.0, 8.0)))
        assertEquals("unchanged" to Verdict.FAIL, code(voice(122.0, 8.0, 0.01)))
        assertEquals("quiet" to Verdict.WARN, code(voice(240.0, 8.0, 0.01)))
        assertEquals("unclear" to Verdict.WARN, code(changed, ShortArray(sr * 5)))
        assertEquals("recognisable" to Verdict.WARN, code(changed, own, "anon" to AnonMeter.MATCH))
        assertEquals("gaps" to Verdict.WARN, code(changed, own, "underruns" to 11f))
        assertEquals("slow" to Verdict.WARN, code(changed, null, "rtf" to 1.1f))
        // an AI voice may well have the speaker's own pitch
        assertEquals("good" to Verdict.OK, code(voice(120.0, 8.0), null, "rtf" to 0.5f))
    }

    @Test fun dropoutsAreCountedPausesAreNot() {
        assertEquals(0, PhoneTest.gaps(changed))
        val gated = voice(240.0, 8.0, noise = 0.0)   // a noise gate makes every pause perfectly silent
        assertEquals(0, PhoneTest.gaps(gated))
        val cut = gated.copyOf()
        for (i in 0 until 7) { val a = ((i * 0.65 + 0.2) * sr).toInt() + 137; cut.fill(0, a, a + sr / 20) }
        assertEquals(7, PhoneTest.gaps(cut))
        assertEquals("gaps", PhoneTest.live(cut, own, emptyMap()).code)
    }

    @Test fun pitchIsFoundForLowAndHighVoices() {
        for (hz in listOf(85.0, 105.0, 130.0, 200.0, 260.0, 330.0)) PhoneTest.pitchHz(voice(hz, 3.0)).let { assertTrue("$hz → $it", abs(it / hz - 1) < 0.04) }
        assertEquals(0f, PhoneTest.pitchHz(ShortArray(sr)))
    }

    /** The preset has to be far from the speaker's own pitch, or "unchanged" would be raised for a voice that did change */
    @Test fun theTestVoiceIsFarFromTheSpeakersOwn() {
        for (hz in listOf(0f, 85f, 120f, 165f, 166f, 220f, 300f)) { val p = testPreset(hz); assertTrue(p.anon)
            val to = p.at(1)[com.taocrypt.micmask.inject.FxChain.P_F0_TGT]
            if (hz > 0f) assertTrue("$hz → $to", abs(12 * kotlin.math.log2(to / hz)) > 6f) }
    }

    @Test fun soundingLikeYouIsAWarning() {
        val good = PhoneTest.live(changed, own, emptyMap())
        assertEquals("recognisable", PhoneTest.heard(good, 1).code); assertEquals(Verdict.WARN, PhoneTest.heard(good, 1).verdict)
        assertEquals("good", PhoneTest.heard(good, 0).code); assertEquals("good", PhoneTest.heard(good, -1).code)
        assertEquals("silent", PhoneTest.heard(Result(Verdict.FAIL, "silent"), 1).code)
    }

    @Test fun otherVerdicts() {
        assertEquals(listOf(Verdict.FAIL, Verdict.WARN, Verdict.OK), (0..2).map { PhoneTest.inject(it).verdict })
        assertEquals(listOf("notRecognised", "late", "good"), listOf(PhoneTest.speech(false, 900), PhoneTest.speech(true, -1), PhoneTest.speech(true, 6000)).map { it.code })
        assertEquals(listOf("good", "soundLost", "soundLost"), listOf(PhoneTest.sound(-70f, -30f), PhoneTest.sound(-32f, -30f), PhoneTest.sound(-120f, -60f)).map { it.code })
        assertEquals(listOf("good", "muteLeak", "notStopped", "stillRecording"),
            listOf(PhoneTest.mute(-120f, 0, false), PhoneTest.mute(-60f, 0, false), PhoneTest.mute(-120f, 1, true), PhoneTest.mute(-120f, 1, false)).map { it.code })
        assertEquals(listOf("good", "callReal", "callUnclear", "callEcho"),
            listOf(PhoneTest.call(true, true, false), PhoneTest.call(false, true, false), PhoneTest.call(true, false, true), PhoneTest.call(true, true, true)).map { it.code })
        assertEquals(-1, PhoneTest.onsetMs(ShortArray(sr))); assertEquals(1000f, PhoneTest.onsetMs(ShortArray(sr) + voice(200.0, 1.0)).toFloat(), 60f)
    }

    /** Every reason the code can give has its own sentence, and something to try unless all is well */
    @Test fun everyReasonIsExplained() {
        val src = listOf("PhoneTest.kt", "PhoneTestRun.kt").joinToString("\n") { File("src/main/kotlin/com/taocrypt/micmask/$it").readText() }
        val given = Regex("""(?:fail|skipped)\("(\w+)"\)|(?:->|else|\)) "(\w+)"""").findAll(src).map { m -> m.groupValues.drop(1).first { it.isNotEmpty() } }.toSet() - "error"
        val told = Regex("""^\s+"(\w+)" -> tr\(""", RegexOption.MULTILINE).findAll(src).map { it.groupValues[1] }.toSet()
        assertTrue("found only $given", given.size > 25)
        assertEquals(emptySet<String>(), given - told); assertEquals(emptySet<String>(), told - given)
        told.forEach { assertEquals(it, it in setOf("good", "skipped"), PhoneTest.words(it).second.isEmpty()) }
        val texts = File("src/main/assets/i18n/en.json").readText()
        Regex("""tr\("([^"]+)"""").findAll(src).map { it.groupValues[1] }.forEach { assertTrue(it, "\"$it\":" in texts) }
    }

    @Test fun theReportHoldsNumbersOnly() {
        val done = mapOf("speech" to PhoneTest.speech(true, 5200), "basic" to PhoneTest.live(changed, own, mapOf("anon" to 0.12f)))
        val r = PhoneTest.report(listOf("app 3.0.0 (300)", "phone Maker Model"), done, listOf(
            "java.io.FileNotFoundException: /storage/emulated/0/Android/data/com.taocrypt.micmask/files/voices/Samira.onnx: open failed",
            "speech: IllegalStateException: heard \"meet me at the station\"", "speech: IllegalStateException"), 3)
        for (bad in listOf("/", "Samira", ".onnx", "station", "heard")) assertFalse("$bad in\n$r", bad in r)
        for (good in listOf("app 3.0.0 (300)", "1. prep: not run", "3. basic: OK (good)", "anon=0.12", "6. speech: OK (good) recognised=1 voiceAfterMs=5200", "errors logged: 3", "IllegalStateException x2", "FileNotFoundException x1"))
            assertTrue("$good in\n$r", good in r)
        // the runner never looks at what was recognised
        val run = File("src/main/kotlin/com/taocrypt/micmask/PhoneTestRun.kt").readText()
        for (bad in listOf("speechText", "speechLines", "\"spT\"")) assertFalse(bad, bad in run)
        assertNull(PhoneTest.next(PhoneTest.STEPS.associate { it.id to Result(Verdict.OK, "good") }))
    }
}
