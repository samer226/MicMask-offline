package com.taocrypt.micmask

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The vocal expressions (made by tools/expressions.py): every button has recordings by women and by men, and its name is translated and survives being a file name */
class ExpressionsTest {
    @Test fun everyExpressionIsThere() {
        val dir = File("src/main/assets/expressions"); val json = File(dir, "index.json").readText()
        val items = Regex("\\{\"file\": \"(\\d+)\", \"name\": \"([^\"]+)\", \"f\": (\\d), \"m\": (\\d)(?:, \"(?:noise|word)\": true)?\\}").findAll(json).map { it.groupValues }.toList()
        val groups = Regex("\"group\": \"([^\"]*)\"").findAll(json).map { it.groupValues[1] }.toList()
        assertTrue("${items.size}", items.size >= 100); assertEquals("every line was understood", json.split("\"file\"").size - 1, items.size)
        for ((v, column) in listOf("f" to 3, "m" to 4)) {
            assertTrue(items.all { it[column].toInt() > 0 })
            assertEquals(items.flatMap { i -> (1..i[column].toInt()).map { "${i[1]}-$it.ogg" } }.toSet(), File(dir, v).list()!!.toSet())
            File(dir, v).listFiles()!!.forEach { assertTrue(it.name, it.length() > 1000) }
        }
        assertTrue("a cloned voice gets the spoken ones", json.split("\"word\": true").size > 20)
        val names = items.map { it[2] }
        assertEquals("names are unique", names.size, names.toSet().size)
        for (n in names + groups.map { SoundBoard.EXPR + it }) assertEquals(n, SoundBoard.safe(n))
        for (l in listOf("en", "fr", "ar")) { val t = File("src/main/assets/i18n/$l.json").readText(); for (n in names + groups) assertTrue("$l: $n", "\"$n\": \"" in t) }
    }
}
