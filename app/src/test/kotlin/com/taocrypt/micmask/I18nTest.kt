package com.taocrypt.micmask

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class I18nTest {
    /** Keys and texts as written in the file, escapes included */
    private fun read(code: String): Map<String, String> = Regex(""""((?:[^"\\]|\\.)*)"\s*:\s*"((?:[^"\\]|\\.)*)"""").findAll(File("src/main/assets/i18n/$code.json").readText()).associate { it.groupValues[1] to it.groupValues[2] }

    @Test fun theLanguageIsTheChosenOneOrThePhones() {
        assertEquals(listOf("zh", "en", "fr", "ar"), (1..4).map { I18n.pick(it, "de") })
        assertEquals(listOf("zh", "en", "fr", "ar", "en"), listOf("zh", "en", "fr", "ar", "de").map { I18n.pick(0, it) })
    }

    /** A lost {0} or %.1f shows nonsense or crashes */
    @Test fun frenchAndArabicKeepEveryPlaceholder() {
        val en = read("en"); val slot = Regex("""\{\d+}"""); val number = Regex("""%[0-9.]*[dfs]""")
        for (code in listOf("fr", "ar")) {
            val t = read(code); assertTrue("$code has ${t.size} texts", t.size > 1800)
            for ((k, v) in t) { val e = checkNotNull(en[k]) { "$code: unknown key $k" }
                assertEquals("$code: $e", slot.findAll(e).map { it.value }.sorted().toList(), slot.findAll(v).map { it.value }.sorted().toList())
                assertEquals("$code: $e", number.findAll(e).map { it.value }.toList(), number.findAll(v).map { it.value }.toList()) }
        }
    }
}
