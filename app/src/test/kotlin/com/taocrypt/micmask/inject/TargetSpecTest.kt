package com.taocrypt.micmask.inject

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** "Chosen apps" ticked per user: format of the entries, lazy migration of old settings, allowlist of the module (same rules as listedIn in loader.cpp) */
class TargetSpecTest {
    private val mm = "com.tencent.mm"
    private val qq = "com.tencent.mobileqq"

    @Test fun parseTokens() {
        assertEquals(TargetSpec.Entry(mm, null), TargetSpec.parseToken(mm))
        assertEquals(TargetSpec.Entry(mm, 999), TargetSpec.parseToken("$mm@999"))
        assertNull(TargetSpec.parseToken("$mm@x"))
        assertNull(TargetSpec.parseToken("$mm@-1"))
        assertEquals(listOf(TargetSpec.Entry(mm, 0), TargetSpec.Entry(qq, null)), TargetSpec.parse("$mm@0, $qq;$mm@0"))
        assertEquals(setOf(mm, qq), TargetSpec.pkgs(listOf("$mm@0", "$mm@999", qq)))
        assertEquals(mm, TargetSpec.pkgOf("$mm@999"))
    }

    @Test fun legacyBareMeansAllUsers() {
        val sel = setOf(mm)
        assertTrue(TargetSpec.isOn(sel, mm, 0))
        assertTrue(TargetSpec.isOn(sel, mm, 999))
        assertEquals(mapOf<String, Set<Int>?>(mm to null), TargetSpec.userFilter(sel))
    }

    @Test fun toggleMigratesLegacyLazily() {
        // old setting with a bare package name, the screen lists main space 0 and clone 999: untick the clone → only the main space is left
        val a = TargetSpec.toggle(setOf(mm, qq), mm, 999, listOf(0, 999))
        assertEquals(setOf("$mm@0", qq), a)
        assertTrue(TargetSpec.isOn(a, mm, 0)); assertFalse(TargetSpec.isOn(a, mm, 999))
        // tick the clone again
        val b = TargetSpec.toggle(a, mm, 999, listOf(0, 999))
        assertEquals(setOf("$mm@0", "$mm@999", qq), b)
        // an app that is only installed in the clone: only the clone ticked
        val c = TargetSpec.toggle(emptySet(), "com.x.only", 999, listOf(999))
        assertEquals(setOf("com.x.only@999"), c)
        assertEquals(mapOf<String, Set<Int>?>("com.x.only" to setOf(999)), TargetSpec.userFilter(c))
    }

    @Test fun formatSorted() {
        assertEquals("$mm,$mm@0,$mm@999,$qq@10", TargetSpec.format(listOf("$qq@10", "$mm@999", mm, "$mm@0", "$mm@999")))
    }

    @Test fun zygTextAndModuleRules() {
        val text = TargetSpec.zygText(listOf("$mm@999", qq, "bad pkg", "x"))
        assertEquals("$qq\n$mm\n$mm@999\n".lines().sorted(), text.lines().sorted())
        // new module: mm is loaded only for 999; qq (old form) for every user
        assertFalse(TargetSpec.moduleHit(text, mm, 0))
        assertTrue(TargetSpec.moduleHit(text, mm, 999))
        assertTrue(TargetSpec.moduleHit(text, qq, 0))
        assertTrue(TargetSpec.moduleHit(text, qq, 999))
        assertFalse(TargetSpec.moduleHit(text, "com.tencent.mmx", 0))
        // old module only knows bare package names: mm is loaded for every user (compatible, a superset)
        assertTrue(TargetSpec.oldModuleHit(text, mm))
        assertEquals("", TargetSpec.zygText(emptyList()))
    }
}
