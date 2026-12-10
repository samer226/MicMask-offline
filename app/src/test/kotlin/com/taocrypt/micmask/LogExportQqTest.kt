package com.taocrypt.micmask

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Optional QQ number in log export: empty passes, if filled it must be 5–12 digits */
class LogExportQqTest {
    @Test fun emptyPasses() { assertTrue(LogExportCheck.qqValid("")); assertTrue(LogExportCheck.qqValid("   ")) }
    @Test fun digits5to12() {
        assertTrue(LogExportCheck.qqValid("10001"))
        assertTrue(LogExportCheck.qqValid("780988679"))
        assertTrue(LogExportCheck.qqValid("123456789012"))
        assertTrue(LogExportCheck.qqValid(" 780988679 "))
    }
    @Test fun rejectsBad() {
        assertFalse(LogExportCheck.qqValid("1234"))
        assertFalse(LogExportCheck.qqValid("1234567890123"))
        assertFalse(LogExportCheck.qqValid("12345a"))
        assertFalse(LogExportCheck.qqValid("７８０９８８６７９"))   // full-width digits do not count
        assertFalse(LogExportCheck.qqValid("780 988 679"))
    }
}
