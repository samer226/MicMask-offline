package com.taocrypt.micmask

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Decision of "bind inference to big cores" when there is no benchmark configuration (restoring alpha.27 behaviour) */
class DefaultPinTest {
    private val little = setOf(0xd03, 0xd04, 0xd05, 0xd46, 0xd80, 0xd01, 0x801, 0x803, 0x805)
    private val big = listOf(7, 4, 5, 6)

    private fun plan(mediaTek: Boolean = false, measured: Boolean = false, pinBig: Boolean = true,
                     shell: Boolean = true, jni: Boolean = true, cores: List<Int> = big) =
        RvcDefaultPin.plan(mediaTek, measured, pinBig, shell, jni) { cores }

    @Test fun snapdragonDefaultPinsBigCores() {
        val p = plan()
        assertTrue(p.pinned)
        assertEquals(listOf(4, 5, 6, 7), p.cores)
    }

    @Test fun otherPathsKeepSystemScheduling() {
        assertFalse(plan(pinBig = false).pinned)
        assertFalse(plan(mediaTek = true).pinned)
        assertFalse(plan(measured = true).pinned)
        assertFalse(plan(mediaTek = true, measured = true).pinned)
        assertFalse(plan(shell = false).pinned)
        assertFalse(plan(jni = false).pinned)
        assertFalse(plan(cores = listOf(7)).pinned)
        assertFalse(plan(cores = emptyList()).pinned)
    }

    @Test fun cpuListIsNotReadWhenNotNeeded() {
        var read = false
        RvcDefaultPin.plan(true, false, true, true, true) { read = true; big }
        RvcDefaultPin.plan(false, true, true, true, true) { read = true; big }
        RvcDefaultPin.plan(false, false, false, true, true) { read = true; big }
        assertFalse(read)
    }

    @Test fun legacyBigCoresMatchAlpha27() {
        // Snapdragon 8 Gen 2: 1×X3 + 2×A715 + 2×A710 + 3×A510
        val khz = mapOf(0 to 2_016_000L, 1 to 2_016_000L, 2 to 2_016_000L, 3 to 2_803_000L, 4 to 2_803_000L,
            5 to 2_803_000L, 6 to 2_803_000L, 7 to 3_187_000L)
        val parts = mapOf(0 to 0xd46, 1 to 0xd46, 2 to 0xd46, 3 to 0xd4d, 4 to 0xd4d, 5 to 0xd47, 6 to 0xd47, 7 to 0xd4e)
        assertEquals(listOf(3, 4, 5, 6, 7), RvcDefaultPin.legacyBig(khz, parts, little).sorted())
        // all performance cores (e.g. Snapdragon 8 Elite): no binding
        val elite = (0..7).associateWith { if (it < 6) 3_532_000L else 4_320_000L }
        assertTrue(RvcDefaultPin.legacyBig(elite, (0..7).associateWith { 0x001 }, little).isEmpty())
        // CPU part unreadable: go by frequency, below 1.8 GHz and below 70% of the top frequency counts as a little core
        assertEquals(listOf(3, 4, 5, 6, 7), RvcDefaultPin.legacyBig(khz.mapValues { if (it.key < 3) 1_800_000L - 1 else it.value }, emptyMap(), little).sorted())
        assertTrue(RvcDefaultPin.legacyBig((0..7).associateWith { 2_000_000L }, emptyMap(), little).isEmpty())
    }

    @Test fun threadsFollowAlpha27() {
        // default 3/4, 5 big cores: total 7 > 6 → serial 5/5
        assertEquals(RvcDefaultPin.Threads(5, 5, true), RvcDefaultPin.threads(3, 4, 3, 4, 5))
        // default 3/4, 6 big cores: total 7 ≤ 7 → parallel is still used
        assertEquals(RvcDefaultPin.Threads(3, 4, false), RvcDefaultPin.threads(3, 4, 3, 4, 6))
        // manual 4/4, 4 big cores: reduced to total 5, still parallel
        assertEquals(RvcDefaultPin.Threads(3, 2, false), RvcDefaultPin.threads(4, 4, 3, 4, 4))
        // manual 2/2: used as is
        assertEquals(RvcDefaultPin.Threads(2, 2, false), RvcDefaultPin.threads(2, 2, 3, 4, 4))
    }
}
