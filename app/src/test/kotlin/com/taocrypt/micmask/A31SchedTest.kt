package com.taocrypt.micmask

import com.taocrypt.micmask.inject.ShortRing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** alpha.31: default values of the scheduling-mode split, input backlog handling (silence first), in-flight cap of the 27 version */
class A31SchedTest {
    private val sr = 48_000
    private val block = 14_400   // 300 ms

    @Test fun platformDefaults() {
        // auto: Dimensity → PR #3, Snapdragon etc. → 27 version; forced options ignore the platform
        assertTrue(RvcSched.usePr3(RvcSched.AUTO, mediaTek = true))
        assertFalse(RvcSched.usePr3(RvcSched.AUTO, mediaTek = false))
        assertFalse(RvcSched.usePr3(RvcSched.A27, mediaTek = true))
        assertTrue(RvcSched.usePr3(RvcSched.PR3, mediaTek = false))
        // defaults follow the path: 27 version (Snapdragon) backlog off, ADPF whole block, NPU does not fall back to NEON; PR #3 (Dimensity) 3 blocks silence first, ADPF 60%, falls back to NEON
        assertEquals(RvcBacklog.OFF, RvcSched.defaultBacklog(false))
        assertEquals(RvcBacklog.CAP_3, RvcSched.defaultBacklog(true))
        assertFalse(RvcSched.defaultAdpfTight(false)); assertTrue(RvcSched.defaultAdpfTight(true))
        assertFalse(RvcSched.defaultNpuGrey(false)); assertTrue(RvcSched.defaultNpuGrey(true))
    }

    @Test fun packRoundTrip() {
        for (m in 0..2) for (b in 0..2) for (g in listOf(true, false)) {
            assertEquals(Triple(m, b, g), RvcSched.unpack(RvcSched.pack(m, b, g)))
        }
        assertNull(RvcSched.unpack(0))            // old app versions do not pass it
        assertNull(RvcSched.unpack(1))            // not this format
        assertNull(RvcSched.unpack(RvcSched.pack(3, 0, false)))
        assertNull(RvcSched.unpack(RvcSched.pack(0, 3, false)))
    }

    private fun speech(n: Int, amp: Int = 8000) = ShortArray(n) { i -> (amp * kotlin.math.sin(i * 0.07)).toInt().toShort() }
    private fun quiet(n: Int) = ShortArray(n) { i -> if (i % 7 == 0) 3 else 0 }   // about -80 dBFS noise floor

    @Test fun planCutsOnlySilence() {
        val frame = sr / 100
        val pcm = speech(sr / 2) + quiet(sr) + speech(sr / 2) + quiet(sr / 10)   // 0.5 s speech + 1 s pause + 0.5 s speech + 0.1 s short pause
        val cuts = RvcBacklog.planSilence(pcm, 480, Int.MAX_VALUE, frame, -60f, sr * RvcBacklog.MIN_RUN_MS / 1000, sr * RvcBacklog.KEEP_MS / 1000)
        assertEquals(1, cuts.size)                                // the 0.1 s short pause is not trimmed
        val c = cuts[0]
        val keep = sr * RvcBacklog.KEEP_MS / 1000
        assertTrue(c.first >= sr / 2 + keep - frame && c.last < sr / 2 + sr - keep)   // 60 ms kept at both ends of the pause
        for (i in c) assertTrue(kotlin.math.abs(pcm[i].toInt()) <= 3)               // only silence is deleted
        // want cap: delete only until enough
        val part = RvcBacklog.planSilence(pcm, 480, 4800, frame, -60f, sr / 5, keep)
        assertEquals(4800, part.sumOf { it.last - it.first + 1 })
        // everything above the threshold is speech: delete nothing
        assertTrue(RvcBacklog.planSilence(speech(sr * 2), 0, Int.MAX_VALUE, frame, -60f, sr / 5, keep).isEmpty())
    }

    @Test fun compressKeepsSpeechIntact() {
        val a = speech(sr / 2, 9000); val b = speech(sr / 2, 7000)
        val ring = ShortRing(sr * 3)
        val all = a + quiet(sr) + b
        ring.write(all, 0, all.size)
        val removed = ring.compressSilence(480, Int.MAX_VALUE, sr / 100, -60f, sr / 5, sr * 60 / 1000, 480)
        assertTrue(removed > sr / 2)
        assertEquals(all.size - removed, ring.size())
        assertEquals(removed.toLong(), ring.trimmedSamples)
        val out = ShortArray(ring.size()); ring.read(out, 0, out.size)
        // not a single sample of the speech segments is lost or changed
        for (i in a.indices) assertEquals(a[i], out[i])
        for (i in b.indices) assertEquals(b[i], out[out.size - b.size + i])
    }

    @Test fun speechDropHoldNearTargetOpen() {
        val hold = RvcBacklog.holdSamples(sr)
        assertEquals(sr * 4, hold)                                                                            // was 2.5 s
        assertEquals(0, RvcBacklog.speechDrop(RvcBacklog.CAP_3, hold, block, sr, 5_000, hold = true))        // nothing dropped within the wider 4 s
        assertEquals(block, RvcBacklog.speechDrop(RvcBacklog.CAP_3, hold + 1, block, sr, 5_000, hold = true)) // beyond it, it is still dropped
        assertEquals(true, RvcBacklog.hold(0, Long.MAX_VALUE))      // target isn't recording
        assertEquals(true, RvcBacklog.hold(1, 1_999))               // the mic was just opened
        assertEquals(false, RvcBacklog.hold(1, 2_000))
        assertEquals(false, RvcBacklog.hold(-1, 0))                 // unknown: as before
    }

    @Test fun speechDropOnlyBeyondLimit() {
        val lim3 = RvcBacklog.limitSamples(RvcBacklog.CAP_3, block)
        assertEquals(block * 3, lim3)
        assertEquals(block * 3 / 2, RvcBacklog.limitSamples(RvcBacklog.CAP_1_5, block))
        assertEquals(0, RvcBacklog.speechDrop(RvcBacklog.CAP_3, lim3, block, sr, 5_000))            // exactly at the limit: no drop
        assertEquals(block, RvcBacklog.speechDrop(RvcBacklog.CAP_3, lim3 + 1, block, sr, 5_000))    // slightly over: drop 1 block
        assertEquals(0, RvcBacklog.speechDrop(RvcBacklog.OFF, block * 20, block, sr, 5_000))        // off: never drop
        assertEquals(0, RvcBacklog.speechDrop(RvcBacklog.CAP_3, block * 20, block, sr, 1_999))      // grace period at the start
        assertEquals(0, RvcBacklog.silenceWant(RvcBacklog.CAP_3, block * 3 / 2, block, 5_000))      // within 1.5 blocks no silence trimming
        assertEquals(block * 3 / 2 + 1 - block, RvcBacklog.silenceWant(RvcBacklog.CAP_3, block * 3 / 2 + 1, block, 5_000))  // over 1.5 blocks: catch up to 1 block
        assertEquals(lim3 + 1 - block, RvcBacklog.silenceWant(RvcBacklog.CAP_3, lim3 + 1, block, 5_000))
        assertEquals(0, RvcBacklog.silenceWant(RvcBacklog.OFF, block * 20, block, 5_000))
    }

    /**
     * Sustained overload (inference 330 ms per block, block length 300 ms, about 110%, the same order as the log-1656 Dimensity measurement), looping 2 s of speech + a pause of [pauseMs] for 120 s:
     * in 3-block mode the backlog is contained; with enough pauses not a bit of speech is dropped, and only with too few pauses are speech segments dropped when the backlog exceeds the limit
     */
    private fun overload(mode: Int, pauseMs: Int): Triple<Int, Long, Long> {
        val ring = ShortRing(sr * 3)
        val hop = 480
        var procFreeAt = 0L; var pending = 0; var t = 0L; var maxQueued = 0
        var speechDropped = 0L; var silenceCut = 0L
        val cycle = 2000 + pauseMs
        val tone = speech(hop)
        while (t < 120_000) {
            val inSpeech = (t % cycle) < 2000
            ring.write(if (inSpeech) tone else quiet(hop), 0, hop)
            t += 10
            if (t >= procFreeAt) {
                val need = block - pending
                pending += ring.read(ShortArray(need), 0, need)
                if (pending == block) {
                    pending = 0
                    val q = ring.size()
                    val want = RvcBacklog.silenceWant(mode, q, block, t)
                    val cut = if (want > 0) ring.compressSilence(480, want, sr / 100, -60f, sr / 5, sr * 60 / 1000, 480) else 0
                    silenceCut += cut
                    val d = RvcBacklog.speechDrop(mode, q - cut, block, sr, t)
                    if (d > 0) speechDropped += ring.spliceOut(480, d, 480)
                    procFreeAt = t + 330
                }
            }
            if (t > 10_000) maxQueued = maxOf(maxQueued, ring.size())
        }
        assertEquals("录音环不应被覆盖", 0L, if (mode == RvcBacklog.OFF) 0L else ring.overwrittenSamples)
        return Triple(maxQueued, speechDropped, silenceCut)
    }

    @Test fun sustainedOverloadBounded() {
        val lim = RvcBacklog.limitSamples(RvcBacklog.CAP_3, block)
        // pause 600 ms (23%) > overload about 13%: only silence is trimmed (from 1.5 blocks), 0 speech segments dropped, backlog does not exceed the limit + the audio that arrives during one inference
        val (q1, sp1, si1) = overload(RvcBacklog.CAP_3, 600)
        assertEquals(0L, sp1)
        assertTrue(si1 > 0)
        assertTrue("积压 ${q1 * 1000 / sr}ms", q1 <= lim + sr * 330 / 1000 + 480)
        // no pauses: speech segments can only be dropped when the backlog exceeds the limit, and the backlog is likewise contained
        val (q2, sp2, si2) = overload(RvcBacklog.CAP_3, 0)
        assertEquals(0L, si2)
        assertTrue(sp2 > 0 && sp2 % block == 0L)
        assertTrue("积压 ${q2 * 1000 / sr}ms", q2 <= lim + sr * 330 / 1000 + 480)
        // 1.5 blocks: likewise contained, with a lower limit
        val (q3, _, _) = overload(RvcBacklog.CAP_1_5, 0)
        assertTrue(q3 <= RvcBacklog.limitSamples(RvcBacklog.CAP_1_5, block) + sr * 330 / 1000 + 480)
    }

    @Test fun legacyAdmission() {
        // alpha.27: within the first 2 s or with steady-state headroom allow 3 blocks in flight, otherwise 2
        assertEquals(3, Rvc27Admit.cap(1_000_000_000L, false))
        assertEquals(2, Rvc27Admit.cap(3_000_000_000L, false))
        assertEquals(3, Rvc27Admit.cap(3_000_000_000L, true))
        assertTrue(Rvc27Admit.headroom(200, 220, 8, 300))
        assertFalse(Rvc27Admit.headroom(200, 230, 8, 300))   // over 75%
        assertFalse(Rvc27Admit.headroom(100, 100, 7, 300))   // fewer than 8 block samples
        val order = RvcBlockOrder()
        assertTrue(order.tryAcquire(block, 2) != null)
        assertTrue(order.tryAcquire(block, 2) != null)
        assertNull(order.tryAcquire(block, 2))                // in flight full: do not wait, return directly (the caller drops the block and fills silence)
        assertTrue(order.tryAcquire(block, 3) != null)
        order.finish(); order.finish(); order.finish()
        assertEquals(0, order.pending)
    }
}
