package com.taocrypt.micmask.inject

import com.taocrypt.micmask.inject.FxChain.Companion as F
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

/** Light / Medium / Strong scaling of the built-in voices */
class VoicePresetsTest {
    private val queen = VoicePresets.ALL.first { it.name == "女王" }
    private val monster = VoicePresets.ALL.first { it.name == "怪兽" }

    @Test fun mediumIsTheProfileAsDefined() {
        for (v in VoicePresets.ALL) { assertArrayEquals(v.name, FxSpec.sanitize(v.fx), v.at(1), 0f); assertEquals(v.semis, v.semisAt(1), 0f) }
    }

    @Test fun amountsScaleSelectionsStay() {
        val l = queen.at(0); val s = queen.at(2)
        assertEquals(2.5f * 0.6f, l[F.P_FORMANT], 1e-5f); assertEquals(2.5f * 1.4f, s[F.P_FORMANT], 1e-5f)
        assertEquals(1f + 0.45f * 0.6f, l[F.P_INTONATION], 1e-5f)                           // from neutral 1, not from 0
        assertEquals(165f * (205f / 165f).toDouble().pow(0.6).toFloat(), l[F.P_F0_TGT], 0.01f)   // target pitch: geometric
        for (a in listOf(l, s)) {
            assertEquals(60f, a[F.P_INTON_SPEED], 0f); assertEquals(110f, a[F.P_LOWCUT], 0f)   // speeds and filter edges as set
            assertEquals(1f, a[F.P_FMT_KEEP], 0f); assertEquals(3.8f, a[F.P_F0_SPREAD], 0f)
        }
        assertEquals(-12f * 0.6f, monster.semisAt(0), 1e-5f)
        assertEquals(1f, VoicePresets.ALL.first { it.name == "耳语" }.at(2)[F.P_WHISPER], 0f)   // clamped to its range
    }

    @Test fun theAiVoiceGetsTheProtectionsButNotTheBasicVoice() {
        val a = queen.fx.copyOf(); VoicePresets.protect(a, max = true, redundant = false, speech = true)
        val n = VoicePresets.privacyOnly(a); val neutral = FxChain.neutral()
        assertEquals(1f, n[F.P_IRREV], 0f); assertEquals(1f, n[F.P_PAUSE_SHUF], 0f); assertEquals(1f, n[F.P_NO_UM], 0f)
        for (i in listOf(F.P_FORMANT, F.P_INTONATION, F.P_F0_MAP, F.P_F0_TGT)) assertEquals("voice setting $i stays neutral", neutral[i], n[i], 0f)
        assertArrayEquals("nothing on: all neutral, so the AI voice passes untouched", neutral, VoicePresets.privacyOnly(FxChain.neutral().also { it[F.P_FORMANT] = 3f }), 0f)
    }

    @Test fun maxPrivacyOnlyTurnsProtectionsUp() {
        for (v in VoicePresets.ALL) for ((max, map) in listOf(true to VoicePresets.MAX_PRIVACY, false to VoicePresets.REDUNDANT)) {
            val a = v.at(1); val b = a.copyOf().also { VoicePresets.protect(it, max, !max) }
            assertArrayEquals("${v.name}: in range", FxSpec.sanitize(b), b, 0f)
            for (i in b.indices) assertEquals("${v.name} $i", maxOf(a[i], map[i] ?: a[i]), b[i], 0f)
            assertArrayEquals("off", a, a.copyOf().also { VoicePresets.protect(it, false, false) }, 0f) }
        assertEquals("maximum privacy includes the redundancy switch", emptySet<Int>(), VoicePresets.REDUNDANT.keys - VoicePresets.MAX_PRIVACY.keys)
    }

    @Test fun shieldScale() {
        assertEquals(listOf(4, 4, 3, 3, 2, 2, 1, 1, 0), listOf(4f, 15f, 15.1f, 25f, 26f, 40f, 41f, 70f, 71f).map { VoicePresets.shieldsFor(it) })
    }

    private fun Double.pow(e: Double) = Math.pow(this, e)
}
