package com.taocrypt.micmask

import com.taocrypt.micmask.inject.ExprSel
import com.taocrypt.micmask.inject.Expression
import com.taocrypt.micmask.inject.FxSpec
import com.taocrypt.micmask.speech.SpeechModels
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AccentTest {
    @Test fun oldSavedTextStillReads() {
        val s = ExprSel.decode("开心|0.5|喊叫|1.2|口吃|0.8")
        assertEquals(ExprSel("开心", 0.5f, "喊叫", 1.2f, setOf("口吃"), 0.8f), s)
    }

    @Test fun roundTrip() {
        val s = ExprSel(accent = "法国口音", accentAmt = 0.7f)
        assertTrue(s.active)
        assertEquals(s, ExprSel.decode(s.encode()))
        assertEquals("", Expression.forAi(s).accent)
    }

    @Test fun applyAddsAndStaysInRange() {
        val base = FxSpec.neutral()
        for (a in Expression.ACCENTS) {
            val out = Expression.apply(base, ExprSel(accent = a.key))
            for ((i, d) in a.delta) assertEquals(a.key, base[i] + d, out[i], 1e-4f)
            val max = Expression.apply(base, ExprSel(accent = a.key, accentAmt = Expression.MAX_AMT))
            FxSpec.ALL.forEach { assertTrue(a.key, max[it.idx] in it.min..it.max) }
            a.delta.forEach { (i, d) -> if (i in FxSpec.neutral().indices && i >= com.taocrypt.micmask.inject.FxChain.P_VOWEL && i < com.taocrypt.micmask.inject.FxChain.P_VOWEL + 10) assertTrue(a.key, kotlin.math.abs(d) <= 2.5f) }
        }
    }

    @Test fun accentFromFolderName() {
        assertEquals(listOf("英式口音", "美式口音", "苏格兰口音", "北英格兰口音", "", ""),
            listOf("vits-piper-en_GB-alan-medium", "vits-piper-en_US-amy-low", "vits-piper-en_GB-alba-medium",
                "vits-piper-en_GB-northern_english_male-medium", "vits-piper-de_DE-thorsten-medium", "kokoro-multi-lang-v1_0").map(SpeechModels::accentOf))
    }

    @Test fun theChosenVoiceWinsAmongItsLanguage() {
        assertEquals(1, SpeechModels.pickVoice(listOf("en", "en", "de"), "en", 1))
        assertEquals(2, SpeechModels.pickVoice(listOf("en", "en", "de"), "de", 1))
    }
}
