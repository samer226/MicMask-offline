package com.taocrypt.micmask.inject

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** test19: keep backing track from being interrupted: appops output parsing, exclude list, set / restore bookkeeping, saving to disk and recovery */
class FocusGuardTest {
    @Test fun parseMode() {
        assertEquals("ignore", FocusRules.parseMode("TAKE_AUDIO_FOCUS: ignore; time=+3m2s ago"))
        assertEquals("allow", FocusRules.parseMode("Uid mode: TAKE_AUDIO_FOCUS: allow\nTAKE_AUDIO_FOCUS: allow"))
        assertEquals("default", FocusRules.parseMode("No operations."))
        assertNull(FocusRules.parseMode(""))
        assertNull(FocusRules.parseMode("ERR IOException: x"))
        assertNull(FocusRules.parseMode("Error: Unknown package: com.x"))
        assertNull(FocusRules.parseMode("something else"))
    }

    @Test fun commands() {
        assertEquals("cmd appops set com.tencent.mobileqq TAKE_AUDIO_FOCUS ignore 2>&1", FocusRules.setCmd("com.tencent.mobileqq", "ignore"))
        // original value default → set back to default (not appops reset, that would reset the whole package)
        assertEquals("cmd appops set com.tencent.mm TAKE_AUDIO_FOCUS default 2>&1", FocusRules.setCmd("com.tencent.mm", "default"))
    }

    @Test fun excluded() {
        for (p in listOf("com.android.phone", "com.google.android.dialer", "com.android.server.telecom", "com.android.incallui", "com.vivo.dialer", "android", "com.taocrypt.micmask", "bad pkg;rm", ""))
            assertTrue(p, FocusRules.excluded(p))
        for (p in listOf("com.tencent.mobileqq", "com.tencent.mm", "com.tencent.tmgp.sgame")) assertFalse(p, FocusRules.excluded(p))
    }

    @Test fun setAndRestoreBookkeeping() {
        val l = FocusLedger()
        // on: two targets recording (including a phone app, excluded)
        var p = l.plan(true, listOf("com.tencent.mobileqq", "com.android.phone"), 0)
        assertEquals(listOf("com.tencent.mobileqq"), p.set); assertTrue(p.restore.isEmpty())
        l.applied("com.tencent.mobileqq", "default", 0)
        // seeing them again does not change twice; new targets are added incrementally
        p = l.plan(true, listOf("com.tencent.mobileqq", "com.tencent.mm"), 1000)
        assertEquals(listOf("com.tencent.mm"), p.set)
        l.applied("com.tencent.mm", "allow", 1000)
        // QQ stops recording: not restored within the grace period, restored only after it (to its original value)
        p = l.plan(true, listOf("com.tencent.mm"), 1000 + FocusRules.GRACE_MS)
        assertTrue(p.restore.isEmpty())
        p = l.plan(true, listOf("com.tencent.mm"), 1000 + FocusRules.GRACE_MS + 1)
        assertEquals(listOf("com.tencent.mobileqq" to "default"), p.restore)
        l.restored("com.tencent.mobileqq")
        // switch off / capture switched away / voice changer stopped: restore all
        p = l.plan(false, listOf("com.tencent.mm"), 99_999)
        assertEquals(listOf("com.tencent.mm" to "allow"), p.restore); assertTrue(p.set.isEmpty())
        l.restored("com.tencent.mm")
        assertTrue(l.orig.isEmpty())
        assertTrue(l.plan(false, emptyList(), 100_000).empty)
    }

    @Test fun persistAndRecover() {
        val l = FocusLedger()
        l.applied("com.tencent.mobileqq", "default", 0); l.applied("com.tencent.mm", "allow", 0)
        val txt = l.serialize()
        assertEquals(listOf("com.tencent.mobileqq" to "default", "com.tencent.mm" to "allow"), FocusLedger.parse(txt))
        // skip bad lines
        assertEquals(listOf("com.a.b" to "ignore"), FocusLedger.parse("com.a.b\tignore\nbad line\ncom.c.d\twhat\n;rm -rf\tallow"))
        // a new injected process merges the saved record: not changing voice → restore all to original values
        val n = FocusLedger()
        assertEquals(2, n.merge(txt))
        assertEquals(0, n.merge(txt))
        val p = n.plan(false, emptyList(), 0)
        assertEquals(setOf("com.tencent.mobileqq" to "default", "com.tencent.mm" to "allow"), p.restore.toSet())
        // for entries already on the books the original value on the books wins
        val k = FocusLedger(); k.applied("com.tencent.mm", "deny", 0); k.merge(txt)
        assertEquals("deny", k.orig["com.tencent.mm"])
        assertEquals("", FocusLedger().serialize())
    }
}
