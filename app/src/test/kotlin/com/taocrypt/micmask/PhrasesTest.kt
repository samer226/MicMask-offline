package com.taocrypt.micmask

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The ready-made phrases (made by tools/phrases.py): every button has its recording in both voices, and its name survives being a file name */
class PhrasesTest {
    @Test fun everyPhraseIsThere() {
        val dir = File("src/main/assets/phrases"); val json = File(dir, "index.json").readText()
        fun all(key: String) = Regex("\"$key\": \"([^\"]*)\"").findAll(json).map { it.groupValues[1] }.toList()
        val files = all("file"); val names = all("name")
        assertTrue(files.size >= 50); assertEquals(files.size, names.size)
        for (v in listOf("f", "m")) { assertEquals(files.map { "$it.ogg" }.toSet(), File(dir, v).list()!!.toSet())
            files.forEach { assertTrue("$v/$it", File(dir, "$v/$it.ogg").length() > 2000) } }
        for (n in names + all("group").map { SoundBoard.PHRASE + it }) assertEquals(n, SoundBoard.safe(n))
        assertEquals("names are unique", names.size, names.toSet().size)
    }
}
