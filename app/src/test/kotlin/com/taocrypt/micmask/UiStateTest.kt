package com.taocrypt.micmask

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Java and Android allow at most 255 values per call. The compiler says nothing about more, but the app then crashes at its start, as version 3.0.0 did */
class UiStateTest {
    @Test fun theScreenStateCanBeMadeAndCopied() {
        val s = UiState().copy(busy = true).let { it.copy(tts = it.tts.copy(ttsText = "a"), card = it.card.copy(kxOn = true)) }
        assertTrue(s.busy && s.kxOn); assertEquals("a", s.ttsText)
    }

    @Test fun thereIsRoomForMore() {
        for (c in listOf(UiState::class.java, TtsState::class.java, CardState::class.java)) {
            val n = (c.declaredMethods.map { it.parameterTypes.toList() } + c.declaredConstructors.map { it.parameterTypes.toList() }).maxOf { l -> l.sumOf { t -> (if (t == Long::class.java || t == Double::class.java) 2 else 1).toInt() } }
            assertTrue("${c.simpleName}: $n values in one call, put new ones into a part of their own", n <= 250)
        }
    }
}
