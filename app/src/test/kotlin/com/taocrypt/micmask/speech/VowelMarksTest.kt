package com.taocrypt.micmask.speech

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

/** The numbers are the bundled model's real answer on the PC for this sentence */
class VowelMarksTest {
    private val plain = "مرحبا، كيف حالك اليوم؟"
    private val marked = "مَرْحَبًا، كَيْفَ حَالَكَ الْيَوْمَ؟"
    private val letters = longArrayOf(48, 34, 30, 25, 24, 15, 1, 46, 53, 44, 1, 30, 24, 47, 46, 1, 24, 47, 53, 51, 48, 17)
    private val answer = intArrayOf(5, 14, 5, 2, 1, 1, 1, 5, 14, 5, 1, 5, 1, 5, 5, 1, 1, 14, 5, 14, 5, 1)

    @Test fun lettersAndMarks() {
        val (c, h) = VowelMarks.encode(plain)
        assertArrayEquals(letters, c); assertArrayEquals(LongArray(c.size) { 1 }, h)
        assertEquals(marked, VowelMarks.annotate(plain, answer))
        // marks typed by the user reach the model as hints, in either order
        val (c2, h2) = VowelMarks.encode(marked)
        assertArrayEquals(letters, c2); assertArrayEquals(LongArray(answer.size) { answer[it].toLong() }, h2)
        assertEquals(11L, VowelMarks.encode("\u0628\u064E\u0651").second[0]); assertEquals(11L, VowelMarks.encode("\u0628\u0651\u064E").second[0])
    }

    @Test fun otherTextStays() {
        val t = "Hello 12, ab!\nمرحبا ٣ ok. x"
        assertEquals(t, VowelMarks.sentences(t).joinToString(""))
        val (c, _) = VowelMarks.encode(t); assertEquals(t, VowelMarks.annotate(t, IntArray(c.size) { 1 }))
        assertEquals(false, VowelMarks.isArabic("Bonjour, ça va ?"))
    }
}
