package com.taocrypt.micmask

import com.taocrypt.micmask.inject.ShellRouteGate
import com.taocrypt.micmask.inject.ShizukuCompatGate
import com.taocrypt.micmask.skin.J
import com.taocrypt.micmask.skin.SkinJson
import com.taocrypt.micmask.ui2.CARD_ABOUT
import com.taocrypt.micmask.ui2.EXPR_ABOUT
import com.taocrypt.micmask.ui2.HELP
import com.taocrypt.micmask.ui2.Md
import com.taocrypt.micmask.ui2.PRESET_ABOUT
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The explanations and the pages (manual, voice guide, addresses) are complete in French and Arabic. When one of these fails: python tools/translations.py */
class TranslationsTest {
    /** English page to its translations */
    private val pages = listOf("../docs/manual.en.md" to "../docs/manual", "src/main/assets/voice-guide.md" to "src/main/assets/voice-guide", "src/main/assets/model-links.md" to "src/main/assets/model-links")
        .map { (en, name) -> File(en) to listOf("fr", "ar").map { File("$name.$it.md") } }
    private fun headings(f: File) = Md.parse(f.readText()).filterIsInstance<Md.Block.Heading>()
    /** Which heading each link inside the page leads to, -1 = none */
    private fun targets(f: File): List<Int> { val h = headings(f).map { it.anchor }
        return Regex("""]\(#([^)]*)\)""").findAll(f.readText()).map { h.indexOf(it.groupValues[1].lowercase()) }.toList() }

    @Test fun everyExplanationIsInFrenchAndArabic() {
        val en = (HELP.values.flatMap { listOf(it.what, it.does, it.tip) } + EXPR_ABOUT.values + PRESET_ABOUT.values + CARD_ABOUT.values).filter { it.isNotEmpty() }.toSet()
        for (l in listOf("fr", "ar")) {
            val t = J.obj(SkinJson.parse(File("src/main/assets/i18n/help.$l.json").readText(), maxChars = Int.MAX_VALUE))!!
            assertEquals("$l: no translation", emptyList<String>(), en.filter { (t[it] as? String).isNullOrBlank() }.map { it.take(80) })
            assertEquals("$l: left over", emptyList<String>(), (t.keys - en).map { it.take(80) })
        }
    }

    @Test fun everyPageHasTheSameSections() = pages.forEach { (en, all) -> all.forEach { assertEquals(it.name, headings(en).map { h -> h.level }, headings(it).map { h -> h.level }) } }

    @Test fun everyLinkLeadsToTheSameSection() {
        for (f in pages.flatMap { it.second + it.first } + File("../docs/manual.md")) assertTrue("${f.name}: link number ${targets(f).indexOf(-1) + 1} leads nowhere", -1 !in targets(f))
        pages.forEach { (en, all) -> all.forEach { assertEquals(it.name, targets(en).sorted(), targets(it).sorted()) } }
    }

    /** A mistyped address would send people to the wrong download */
    @Test fun addressesAreTheSame() = pages.forEach { (en, all) -> val url = Regex("""https?://[^\s)>`|،,]+"""); fun urls(f: File) = url.findAll(f.readText()).map { it.value }.toList().sorted()
        all.forEach { assertEquals(it.name, urls(en), urls(it)) } }

    @Test fun jumpsFromTheAppFindTheirSection() {
        val (en, all) = pages.first(); val e = Md.parse(en.readText())
        for (h in listOf(ShellRouteGate.MANUAL_HEADING_EN, ShizukuCompatGate.MANUAL_HEADING_EN)) for (f in all) {
            val t = Md.parse(f.readText()); val at = t[Md.sameHeading(Md.slug(h), e, t)!!] as Md.Block.Heading
            assertTrue("${f.name}: ${at.text}", "Shizuku" in at.text)
        }
    }
}
