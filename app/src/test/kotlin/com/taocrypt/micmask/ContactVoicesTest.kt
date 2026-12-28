package com.taocrypt.micmask

import com.taocrypt.micmask.inject.FxChain
import com.taocrypt.micmask.inject.FxChain.Companion as F
import com.taocrypt.micmask.inject.MaskFinder
import com.taocrypt.micmask.inject.VoicePresets
import com.taocrypt.micmask.inject.VoiceShaper
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.log2
import kotlin.math.sin
import kotlin.math.sqrt

/** A fixed secret voice per contact: the same seed is always the same voice, two seeds are two people, and the list survives saving */
class ContactVoicesTest {
    private val SR = 48000
    private fun c(seed: Long, base: Int = 0, level: Int = 1) = Contact("x", seed, base, level)
    /** Voiced sound with a little melody and pauses: 40 harmonics, 1/k */
    private fun speech(f0: Float, sec: Float): FloatArray { var ph = 0.0; return FloatArray((SR * sec).toInt()) { i ->
        val t = i / SR.toDouble(); ph += 2 * PI * f0 * (1 + 0.06 * sin(2 * PI * 0.7 * t)) / SR
        if (t % 1.0 > 0.75) 0f else { var s = 0.0; for (k in 1..40) s += sin(ph * k) / k; (0.15 * s).toFloat() } } }
    private fun st(a: Float, b: Float) = 12 * abs(log2(a / b))
    /** Energy in 24 bands from 200 Hz to 6 kHz, dB: the colour of a voice */
    private fun colour(x: FloatArray): FloatArray {
        val n = 4096; val e = DoubleArray(24); val re = DoubleArray(n); val im = DoubleArray(n); var i = SR
        while (i + n <= x.size) { for (k in 0 until n) { re[k] = x[i + k] * (0.5 - 0.5 * kotlin.math.cos(2 * PI * k / n)); im[k] = 0.0 }; micmask.core.Fft.fft(re, im)
            for (k in 1 until n / 2) { val hz = k * SR / n.toDouble(); val b = (24 * Math.log(hz / 200) / Math.log(30.0)).toInt(); if (hz >= 200 && b < 24) e[b] += re[k] * re[k] + im[k] * im[k] }; i += n }
        return FloatArray(24) { (10 * log10(e[it] + 1e-9)).toFloat() }.let { a -> val m = a.average().toFloat(); FloatArray(24) { a[it] - m } }
    }
    private fun diff(a: FloatArray, b: FloatArray) = sqrt(a.indices.map { ((a[it] - b[it]) * (a[it] - b[it])).toDouble() }.average()).toFloat()

    @Test fun aSeedIsOneVoiceAndAnotherSeedAnother() {
        for (base in ContactVoices.BASES.indices) for (level in VoicePresets.LEVELS.indices) {
            assertArrayEquals(ContactVoices.fx(c(7, base, level)), ContactVoices.fx(c(7, base, level)), 0f)
            assertTrue(ContactVoices.distance(ContactVoices.fx(c(7, base, level)), ContactVoices.fx(c(8, base, level))) > 0f)
            val p = ContactVoices.fx(c(7, base, level))
            assertEquals("nothing is left to the session", 0f, p[F.P_RANDOM] + p[F.P_VOICE_SLOTS], 0f)
            assertEquals("own pitch replaced", if (base < 2) VoicePresets.k(level).coerceAtMost(1f) else 1f, p[F.P_F0_MAP], 1e-6f)
        }
    }

    @Test fun kindsKeepTheirPitch() {
        val r = java.util.Random(3)
        repeat(200) {
            assertTrue(ContactVoices.fx(c(r.nextLong(), 0))[F.P_F0_TGT] in 160f..215f)
            assertTrue(ContactVoices.fx(c(r.nextLong(), 1))[F.P_F0_TGT] in 130f..170f)
        }
        val any = List(200) { ContactVoices.fx(c(r.nextLong(), 2))[F.P_F0_TGT] }; assertTrue("${any.min()} ${any.max()}", any.min() < 115 && any.max() > 210)
    }

    /** Heard through the real voice changer: every call the same, another contact clearly not */
    @Test fun sameContactSoundsTheSameAndAnotherDoesNot() {
        val x = speech(120f, 5f)
        for (base in ContactVoices.BASES.indices) {
            val a = c(41, base); val b = c(ContactVoices.newSeed(base, 1, listOf(a), java.util.Random(9)::nextLong), base)
            fun call(who: Contact) = MaskFinder.render(x, ContactVoices.fx(who).also { it[F.P_IRREV] = 0f }, 0f, System.nanoTime(), own = who.seed)
            val a1 = call(a); val a2 = call(a); val b1 = call(b)
            val f = listOf(a1, a2, b1).map { MaskFinder.medianHz(it) }; val col = listOf(a1, a2, b1).map { colour(it) }
            val same = diff(col[0], col[1]); val other = diff(col[0], col[2])
            println("kind $base: pitch ${f.map { it.toInt() }} Hz, colour: same contact %.1f dB, another %.1f dB".format(same, other))
            assertTrue("same pitch: $f", st(f[0], f[1]) < 0.5f)
            assertTrue("same colour: $same", same < 1.5f)
            assertTrue("another voice: ${st(f[0], f[2])} st, $other dB", st(f[0], f[2]) > 1.5f || other > 3f)
        }
    }

    /** With "Maximum privacy" the session's random variation and the hidden microphone come on top: for a contact they are the same every time, for everybody else new */
    @Test fun whatIsRandomPerSessionComesFromTheSeed() {
        val x = speech(120f, 3f); val p = FxChain.neutral().also { it[F.P_RANDOM] = 0.4f; it[F.P_MICFP] = 0.7f }
        fun call(own: Long?) = MaskFinder.render(x, p, 0f, System.nanoTime(), own = own)
        assertArrayEquals("same contact", call(5), call(5), 0f)
        assertFalse("another contact", call(5).contentEquals(call(6)))
        assertFalse("no contact: new every time", call(null).contentEquals(call(null)))
    }

    @Test fun choosingAndLeavingAContactDuringACallTakesEffect() {
        val p = FxChain.neutral().also { it[F.P_RANDOM] = 1f }; val x = speech(120f, 1f); val buf = FloatArray(480)
        val sh = VoiceShaper(SR, 1L)
        fun place(own: Long?): FloatArray { sh.set(p, own); x.copyInto(buf, 0, 4800, 5280); sh.begin(buf, 480, 0f); return sh.formantHz }
        val before = place(null); val a = place(5); val b = place(6); val a2 = place(5); val after = place(null)
        assertArrayEquals("back to the first contact", a, a2, 0f)
        assertFalse(a.contentEquals(b)); assertFalse(a.contentEquals(before)); assertFalse("no contact: not the contact's voice any more", a.contentEquals(after))
        sh.set(p, 5); sh.begin(buf, 480, 0f); sh.reset(); sh.begin(buf, 480, 0f); assertArrayEquals("a restart keeps it", a, sh.formantHz, 0f)
    }

    @Test fun newContactsKeepTheirDistance() {
        val r = java.util.Random(1); val l = ArrayList<Contact>()
        repeat(6) { l += c(ContactVoices.newSeed(it % 3, 1, l, r::nextLong), it % 3) }
        val d = l.indices.flatMap { i -> (0 until i).map { ContactVoices.distance(ContactVoices.fx(l[i]), ContactVoices.fx(l[it])) } }
        println("six contacts: closest two %.1f st apart".format(d.min())); assertTrue("${d.min()}", d.min() >= ContactVoices.APART)
        // more people than the space has room for: still an answer, and never somebody's own seed
        val many = ArrayList<Contact>(); repeat(40) { many += c(ContactVoices.newSeed(0, 1, many, r::nextLong)) }
        assertEquals(40, many.map { it.seed }.toSet().size)
    }

    @Test fun listSurvivesSavingWithOddNames() {
        val l = listOf("Anna", "أحمد", "👩‍👧 Mum", "a\"b\\c{0}", "陈 | x", "O'Neill; DROP").mapIndexed { i, n -> Contact(n, Long.MIN_VALUE + i, i % 3, i % 3) }
        assertEquals(l, ContactVoices.decode(ContactVoices.encode(l)))
        assertEquals("tabs and line breaks can't break the list", listOf("a b c d"), ContactVoices.decode(ContactVoices.encode(listOf(c(1).copy(name = "a\tb\nc\r\n d ")))).map { it.name })
        assertEquals(30, ContactVoices.clean("x".repeat(99)).length)
        assertFalse("no half emoji", ContactVoices.clean("x".repeat(29) + "👍").any { it.isSurrogate() })
        for (junk in listOf(null, "", "junk", "1\t9\t1\tx", "1\t0\t9\tx", "z\t0\t1\tx", "1\t0\t1\t ", "1\t0\t1")) assertEquals("$junk", emptyList<Contact>(), ContactVoices.decode(junk))
        assertEquals("a contact never shows up in a log", "Contact", l[0].toString())
    }

    @Test fun aChangedVoiceIsNobodysVoice() {
        val a = c(3); val st = UiState(contacts = listOf(a), contactSel = a, fxPreset = ContactVoices.VOICE)
        assertNotNull(st.contact); assertNull(st.copy(fxPreset = "自定义").contact); assertNull(st.copy(pitchSemis = 1f).contact); assertNull(st.copy(contactSel = null).contact)
    }
}
