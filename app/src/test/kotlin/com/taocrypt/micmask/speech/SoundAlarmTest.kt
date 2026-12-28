package com.taocrypt.micmask.speech

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SoundAlarmTest {
    private val sr = 48000; private val hop = 480
    private val siren = Telltale.SIREN.ids[0]; private val dog = Telltale.DOG.ids[0]
    /** "Speech" is a steady value, a "siren" jumps up and down: heard once it fills a fifth of the window. Always very sure of the speech as well */
    private class Ear(var fail: Boolean = false, val slow: Long = 0) : SoundTagger { var looks = 0
        override fun tag(x: FloatArray): FloatArray { looks++; if (fail) error("broken"); if (slow > 0) Thread.sleep(slow)
            val loud = x.toList().chunked(160).count { b -> b.any { it > 0.01f } && b.any { it < -0.01f } }
            return FloatArray(527).also { it[0] = 0.99f; if (loud > x.size / 160 / 5) it[Telltale.SIREN.ids[0]] = 0.9f } } }
    private fun mic(sec: Int, from: Double, to: Double) = ShortArray(sr * sec) { i -> if (i >= from * sr && i < to * sr && i / 48 % 2 == 0) -5000 else 5000 }

    /** Live speed doesn't matter, only that the recogniser keeps up: wait for each of its looks, unless [ear] is slow on purpose */
    private fun live(x: ShortArray, mute: Boolean, ear: Ear, held: ShortArray? = null, seen: (SoundAlarm) -> Unit = {}): ShortArray {
        val a = SoundAlarm(mute, Telltale.entries.toSet()) { ear }; val out = ShortArray(x.size); val look = if (mute) sr / 2 else sr
        fun until(done: () -> Boolean) { val t = System.currentTimeMillis(); while (!done() && System.currentTimeMillis() - t < 20_000) Thread.sleep(1) }
        until { a.state != "loading" }
        for (i in 0 until x.size / hop) { a.process(x.copyOfRange(i * hop, (i + 1) * hop), held?.copyOfRange(i * hop, (i + 1) * hop), hop).copyInto(out, i * hop, 0, hop)
            if (i % 10 == 9) { if (ear.slow > 0) Thread.sleep(30) else until { a.state == "error" || a.judged >= (i + 1) * hop / look * look }; seen(a) } }
        a.stop(); return out
    }
    private fun at(x: ShortArray, s: Double) = x[(s * sr).toInt()].toInt()

    @Test fun theSoundAndTwoSecondsAfterItStaySilent() {
        val d = SoundAlarm.DELAY_S.toDouble(); val news = LinkedHashSet<String>(); var quiet = false
        val y = live(mic(14, 4.0, 6.0), true, Ear()) { news += it.news; quiet = quiet || it.quiet }
        assertEquals("not judged yet", 0, at(y, d - 0.1)); assertEquals("speech before it", 5000, at(y, d + 2.5))
        for (i in 0..19) assertEquals("at ${4 + i * 0.1} s", 0, at(y, d + 4 + i * 0.1)); assertEquals("a moment longer", 0, at(y, d + 7.5))
        assertEquals("over", 5000, at(y, d + 11.0)); assertTrue(quiet); assertEquals(setOf("", "1:SIREN"), news)
    }

    @Test fun aWarningLeavesTheMicrophoneAlone() {
        val x = mic(8, 3.0, 5.0); var news = ""; val y = live(x, false, Ear()) { news = it.news }
        assertTrue("no delay, no silence", x.contentEquals(y)); assertEquals("1:SIREN", news)
    }

    @Test fun aBrokenRecogniserMeansSilenceOnlyWithMute() {
        val x = mic(5, 9.0, 9.0); var state = ""
        assertTrue(live(x, true, Ear(fail = true)) { state = it.state }.all { it.toInt() == 0 }); assertEquals("error", state)
        assertTrue(x.contentEquals(live(x, false, Ear(fail = true))))
    }

    @Test fun nothingUnjudgedGoesOutWhenItIsTooSlow() {
        val states = LinkedHashSet<String>(); val y = live(mic(6, 9.0, 9.0), true, Ear(slow = 1500)) { states += it.state }
        assertTrue(y.count { it.toInt() != 0 } < sr); assertTrue("said so: $states", "slow" in states || "error" in states)
    }

    @Test fun togetherWithTheBleeperTheDelayStaysTheSame() {
        assertEquals(Bleeper.DELAY_S, SoundAlarm.DELAY_S)
        val d = (Bleeper.DELAY_S * sr).toInt(); val x = mic(6, 9.0, 9.0); val held = ShortArray(x.size) { if (it < d) 0 else if (it - d in 2 * sr until 3 * sr) 77 else x[it - d] }   // 77 = what the bleeper made of a word
        val y = live(x, true, Ear(), held); assertEquals(5000, y[d + sr].toInt()); assertEquals(77, y[d + 5 * sr / 2].toInt()); assertEquals(5000, y[d + 4 * sr].toInt())
    }

    @Test fun oneSureLookOrTwoOfThree() {
        val p = ArrayDeque<Pair<Int, Float>>(); val t = object : SoundTagger { override fun tag(x: FloatArray) = FloatArray(527).also { a -> p.removeFirstOrNull()?.let { (i, v) -> a[i] = v } } }
        fun looks(kinds: Set<Telltale>, vararg v: Pair<Int, Float>): List<Set<Telltale>> { p.clear(); p.addAll(v); val out = ArrayList<Set<Telltale>>()
            AlarmEar(kinds, t).let { e -> repeat(v.size) { e.hear(FloatArray(16000) { 0.1f }, 16000) { _, s -> out += s } } }; return out }
        val all = Telltale.entries.toSet(); val s = Telltale.SIREN; val weak = (s.min + s.sure) / 2; val hit = setOf(s); val no = emptySet<Telltale>()
        assertEquals(listOf(hit, no), looks(all, siren to s.sure, siren to 0f))
        assertEquals("once could be a mistake", listOf(no, no, no, no), looks(all, siren to weak, siren to 0f, siren to 0f, siren to weak))
        assertEquals(listOf(no, no, hit, hit), looks(all, siren to weak, siren to 0f, siren to weak, siren to weak))
        assertEquals("two different sounds aren't one", listOf(no, no), looks(all, siren to weak, dog to (Telltale.DOG.min + Telltale.DOG.sure) / 2))
        assertEquals("not chosen", listOf(no), looks(all - s, siren to 1f))
    }

    @Test fun silenceIsNotJudged() { val e = Ear(); AlarmEar(Telltale.entries.toSet(), e).hear(FloatArray(80000), 80000) { _, s -> assertTrue(s.isEmpty()) }; assertEquals(0, e.looks) }

    @Test fun aRecordingIsSearchedAndASentenceIsMutedLikeLive() {
        val x = mic(12, 5.0, 7.0); val f = FloatArray(12 * 16000) { x[it * 3] / 32768f }
        val found = AlarmEar.scan(f, Ear()); assertEquals(setOf(Telltale.SIREN), found.keys); assertTrue("from ${found.values}", found.getValue(Telltale.SIREN) in 3..5)
        assertTrue("stopped at once", AlarmEar.scan(f, Ear()) { true }.isEmpty()); assertTrue("shorter than one look", AlarmEar.scan(FloatArray(4000) { 0.1f }, Ear()).isEmpty())
        val y = SoundAlarm.offline(x, setOf(Telltale.SIREN), Ear()); assertEquals(x.size, y.size); assertEquals(5000, at(y, 2.0)); assertEquals(5000, at(y, 11.5))
        for (s in listOf(5.0, 5.5, 6.0, 6.9, 7.5)) assertEquals("at $s s", 0, at(y, s))
        assertTrue("not chosen", x.contentEquals(SoundAlarm.offline(x, setOf(Telltale.DOG), Ear())))
    }

    @Test fun theNumbersMeanTheRightSounds() {
        val names = File("src/main/assets/speech/tag/labels.csv").readLines().drop(1).associate { l -> l.substringBefore(',').toInt() to l.substringAfter(',').substringAfter(',').trim('"') }
        val want = mapOf(Telltale.TRAIN to "Train", Telltale.SIREN to "Siren", Telltale.DOG to "Bark", Telltale.BELL to "Church bell", Telltale.MEDIA to "Music", Telltale.AIRCRAFT to "Helicopter",
            Telltale.CHILD to "Baby cry, infant cry", Telltale.PHONE to "Doorbell", Telltale.TRAFFIC to "Car")
        for (t in Telltale.entries) { assertTrue(t.name, want.getValue(t) in t.ids.map { names[it] }); assertTrue(t.name, t.min < t.sure) }
        val ids = Telltale.entries.flatMap { it.ids.toList() }; assertEquals("each class counts once", ids.size, ids.toSet().size); assertTrue("never speech", ids.none { it < 9 })
    }
}
