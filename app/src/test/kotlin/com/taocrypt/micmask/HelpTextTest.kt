package com.taocrypt.micmask

import com.taocrypt.micmask.inject.Expression
import com.taocrypt.micmask.inject.FxSpec
import com.taocrypt.micmask.ui2.CARD_ABOUT
import com.taocrypt.micmask.ui2.EXPR_ABOUT
import com.taocrypt.micmask.ui2.HELP
import com.taocrypt.micmask.ui2.PRESET_ABOUT
import com.taocrypt.micmask.ui2.cardPresets
import com.taocrypt.micmask.ui2.pitchPresets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Every slider, switch, preset and feature has a help text, and no help text is left over */
class HelpTextTest {
    private val src = File("src/main/kotlin/com/taocrypt/micmask").walk().filter { it.extension == "kt" && it.name != "HelpText.kt" }.associate { it.name to it.readText() }

    @Test fun everyParameterHasHelp() = assertEquals(emptyList<String>(), FxSpec.ALL.map { it.label }.filter { it !in HELP })

    @Test fun everyHelpButtonHasText() {
        val call = Regex("""(?:\b(?:ControlHead|HelpIcon|HelpTitle|SectionHead|LabeledSlider|Head)\(|\bhelp = |\b(?:specSection|SpecExpander)\([^"\n]*)"([^"]+)"""")
        val used = src.values.flatMap { s -> call.findAll(s).map { it.groupValues[1] } }.toSet()
        assertTrue("found only ${used.size} help buttons: did the call pattern change?", used.size > 100)
        assertEquals(emptyList<String>(), used.filter { it !in HELP })
    }

    @Test fun noOrphanedHelp() = assertEquals(emptyList<String>(), HELP.keys.filter { k -> src.values.none { "\"$k\"" in it } })

    @Test fun everyChoiceIsDescribed() {
        assertEquals((Expression.EMOTIONS + Expression.STYLES + Expression.CONDITIONS).map { it.key }.toSet(), EXPR_ABOUT.keys)
        assertEquals(pitchPresets.map { it.name }.toSet(), PRESET_ABOUT.keys)
        assertEquals(cardPresets.map { it.first }.toSet(), CARD_ABOUT.keys)
    }

    @Test fun anonymityProfilesAreValid() {
        val anon = pitchPresets.filter { it.shields > 0 }
        assertTrue(anon.size >= 8 && anon.all { it.shields in 1..4 })
        pitchPresets.forEach { p -> FxSpec.ALL.forEach { assertTrue("${p.name}: ${it.label} = ${p.fx[it.idx]}", p.fx[it.idx] in it.min..it.max) } }
        assertEquals("names are the selection key", pitchPresets.size, pitchPresets.map { it.name }.toSet().size)
    }
}
