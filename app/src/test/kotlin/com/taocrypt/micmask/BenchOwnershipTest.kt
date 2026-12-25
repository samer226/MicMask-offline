package com.taocrypt.micmask

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BenchOwnershipTest {
    @Test fun normalResultIsWritten() {
        val owner = BenchOwnership()
        val t = owner.begin()
        var written = ""
        assertTrue(owner.publish(t) { written = "NEON synthesis 120ms" })
        assertEquals("NEON synthesis 120ms", written)
        assertTrue(owner.finish(t))
    }

    @Test fun lateResultAfterVoiceSwitchIsDropped() {
        val owner = BenchOwnership()
        val t = owner.begin()
        owner.selectionChanged()          // another voice chosen during the test
        var written = false
        assertFalse(owner.publish(t) { written = true })
        assertFalse(written)
        assertTrue(owner.finish(t))       // an expired ticket may still clear its own busy state
    }

    @Test fun lateResultAfterSessionChangeIsDropped() {
        val owner = BenchOwnership()
        val t = owner.begin()
        owner.sessionChanged()            // voice changing started / stopped
        var written = false
        assertFalse(owner.publish(t) { written = true })
        assertFalse(written)
    }

    @Test fun newerBenchSupersedesOlder() {
        val owner = BenchOwnership()
        val old = owner.begin()
        val now = owner.begin()
        var who = ""
        assertFalse(owner.publish(old) { who = "old" })
        assertTrue(owner.publish(now) { who = "new" })
        assertEquals("new", who)
        assertFalse(owner.finish(old))    // the old test's end doesn't clear the new one's busy state
        assertTrue(owner.finish(now))
    }

    @Test fun liveSummaryFollowsSessionNotSelection() {
        val owner = BenchOwnership()
        owner.sessionChanged()
        val s = owner.snapshot()
        owner.selectionChanged()          // voice switched live: the summary still belongs to this session
        var n = 0
        assertTrue(owner.publishSession(s) { n++ })
        owner.sessionChanged()            // after stopping, a late summary of the last session is dropped
        assertFalse(owner.publishSession(s) { n++ })
        assertEquals(1, n)
    }
}
