package com.taocrypt.micmask.speech

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs

class BleeperTest {
    private val sr = 48000; private val hop = 480
    /** Finds one "word" from 2.0 to 2.5 s, as soon as 2.8 s have been heard */
    private class Ear(var fail: Boolean = false) : WordEar { private var n = 0L; private var done = false
        override fun hear(x: FloatArray): List<Found> { n += x.size; if (fail && n > 16000) error("broken")
            return if (!done && n >= 2.8 * 16000) { done = true; listOf(Found(2.0f, 2.5f)) } else emptyList() } }

    /** Live speed doesn't matter, only that the spotter keeps up: wait for it after every block */
    private fun live(tone: Boolean, sec: Int, ear: WordEar): ShortArray {
        val b = Bleeper(tone) { ear }; val out = ShortArray(sr * sec); val mic = ShortArray(hop) { 5000 }
        val t = System.currentTimeMillis(); while (b.state == "loading" && System.currentTimeMillis() - t < 5000) Thread.sleep(1)
        for (i in 0 until out.size / hop) { b.process(mic, hop).copyInto(out, i * hop, 0, hop); if (i % 10 == 9) Thread.sleep(16) }
        b.stop(); return out
    }
    private fun at(x: ShortArray, s: Double) = x[(s * sr).toInt()].toInt()

    @Test fun theWordIsGoneAndEverythingElseComesOutLater() {
        val d = Bleeper.DELAY_S.toDouble(); val y = live(false, 6, Ear())
        assertEquals("not heard yet", 0, at(y, d - 0.1)); assertEquals(5000, at(y, d + 1.5)); assertEquals(5000, at(y, d + 3.2))
        for (s in listOf(1.9, 2.0, 2.25, 2.5, 2.7)) assertEquals("at $s s", 0, at(y, d + s))
        val z = live(true, 5, Ear()); val word = z.copyOfRange(((d + 2.0) * sr).toInt(), ((d + 2.5) * sr).toInt())
        assertTrue("a tone instead", word.maxOf { abs(it.toInt()) } in 2900..3100); assertTrue(word.zip(word.drop(1)).count { (a, b) -> a < 0 && b >= 0 } in 495..505)
    }

    @Test fun aBrokenSpotterMeansSilenceNotAnOpenMicrophone() {
        val y = live(true, 6, Ear(fail = true)); assertTrue(y.drop((3.2 * sr).toInt()).all { it.toInt() == 0 })
    }

    @Test fun aRecordingKeepsItsLength() {
        val x = ShortArray(sr * 4) { 5000 }; val y = Bleeper.offline(x, Ear(), false)
        assertEquals(x.size, y.size); assertEquals(0, at(y, 2.2)); assertEquals(5000, at(y, 1.5)); assertEquals(5000, at(y, 3.2)); assertEquals("the recording itself stays", 5000, at(x, 2.2))
    }

    @Test fun laughsAndCoughsGoSilentlyAndSpeechStays() {
        // a "laugh" changes its sign with every sample, "speech" every second one on average
        val r = java.util.Random(1)
        fun speech(s: Int) = FloatArray(16000 * s) { (r.nextFloat() - 0.5f) * 0.2f }
        val laugh = FloatArray(32000) { if (it % 2 == 0) 0.06f else -0.06f }
        val ear = SoundEar({ x -> val flips = x.indices.count { it > 0 && x[it] * x[it - 1] < 0f }; if (flips > x.size * 8 / 10) Pair(0.01f, 0.02f) else Pair(0.8f, 0f) })
        val x = speech(3) + laugh + speech(3); val y = Bleeper.silence16(x, ear)
        assertEquals(x.size, y.size); assertTrue("the laugh is gone", (16000 * 31 / 10 until 16000 * 49 / 10).all { y[it] == 0f })
        for (s in listOf(1.0, 2.5, 5.2, 6.0, 7.5)) (s * 16000).toInt().let { a -> assertTrue("speech at $s s", (a until a + 1600).all { y[it] == x[it] }) }
        val quiet = SoundEar({ _ -> 0f to 0f }); assertTrue("silence isn't judged", quiet.hear(FloatArray(48000)).isEmpty())
        assertTrue("no tone for a sound", Bleeper.offline(ShortArray(48000 * 4) { 5000 }, object : WordEar { var n = 0
            override fun hear(x: FloatArray) = if (n++ == 0) listOf(Found(1f, 2f, true)) else emptyList() }, true).let { z -> (60000 until 90000).all { z[it].toInt() == 0 } })
    }

    @Test fun wordsAreSplitTheWayTheSpotterLearnedThem() {
        val p = WordPieces(File("src/main/assets/speech/kws/scores.txt").readText())
        for ((w, s) in mapOf("hello world" to "▁HE LL O ▁WORLD", "Hi Google" to "▁HI ▁GO O G LE", "hey siri" to "▁HE Y ▁S I RI", "Alexa" to "▁A LE X A", "love and peace" to "▁LOVE ▁AND ▁P E A CE"))
            assertEquals(s, p.split(w, 1).single().joinToString(" "))
        assertEquals(3, p.split("Samer", 3).distinct().size); assertTrue(p.split("Samer", 3).all { it.joinToString("") == "▁SAMER" })
        assertEquals(p.split("rene", 2), p.split("René", 2)); assertTrue(p.split("42", 1).isEmpty())
        val known = File("src/main/assets/speech/kws/tokens.txt").readLines().map { it.substringBeforeLast(' ') }.toSet()
        assertTrue(p.split("Quentin", 3).flatten().all { it in known })
    }

    @Test fun whatCannotBeListenedForIsSaid() {
        assertEquals(listOf("Anna", "New York", "سامر", "42", "a"), WordPieces.words("Anna\nNew York, سامر;42\n\na\nAnna"))
        assertEquals(listOf("سامر", "42", "a"), WordPieces.unknown("Anna\nNew York, سامر;42\n\na\nRené"))
    }
}
