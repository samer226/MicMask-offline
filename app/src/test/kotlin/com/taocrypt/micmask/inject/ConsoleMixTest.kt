package com.taocrypt.micmask.inject

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/** test13: mixer mix gain / mute, backing delay alignment, default parameters identical to test12 sample by sample */
class ConsoleMixTest {
    private val sr = 48000
    private val hop = sr / 100

    private fun legacy(voice: FloatArray, sfx: FloatArray?): FloatArray {
        // test12's mixSfx: buf + a·g, soft limit
        val out = voice.copyOf()
        if (sfx != null) for (i in out.indices) out[i] = ConsoleMix.soft(out[i] + sfx[i])
        return out
    }

    private fun tone(n: Int, f: Double, a: Float, ph: Int = 0) = FloatArray(n) { i -> (a * sin(2 * PI * f * (i + ph) / sr)).toFloat() }

    @Test fun defaultsBitExact() {
        val c = ConsoleMix(sr)
        val mon = FloatArray(hop); val sfx = FloatArray(hop)
        for (b in 0 until 20) {
            val v = tone(hop, 220.0, 0.7f, b * hop)
            val s = tone(hop, 880.0, 0.5f, b * hop)
            val withSfx = b % 2 == 0
            val want = legacy(v, if (withSfx) s else null)
            System.arraycopy(s, 0, sfx, 0, hop)
            c.accPrepare(null, false, false, hop)
            val buf = v.copyOf()
            c.mix(buf, sfx, withSfx, mon, hop)
            assertArrayEquals("发送 = test12（块 $b）", want, buf, 0f)
            assertArrayEquals("test20：音效默认送耳返 0 dB → 耳返 = 发送", want, mon, 0f)
        }
    }

    @Test fun gainsAndMute() {
        val c = ConsoleMix(sr)
        val p = ConsoleMix.defaults()
        p[ConsoleMix.idx(ConsoleMix.CH_VOICE, ConsoleMix.O_FADER)] = -6f
        p[ConsoleMix.idx(ConsoleMix.CH_VOICE, ConsoleMix.O_MON)] = ConsoleMix.OFF_DB    // no voice in the monitor
        p[ConsoleMix.idx(ConsoleMix.CH_SFX, ConsoleMix.O_MUTE)] = 1f
        p[ConsoleMix.P_SEND_MASTER] = -6f
        c.set(p)
        val mon = FloatArray(hop); val sfx = FloatArray(hop) { 0.3f }
        var buf = FloatArray(hop)
        // first parameter block goes from default to the new value (ramp within the block), stable from the second block
        repeat(3) { buf = FloatArray(hop) { 0.4f }; c.accPrepare(null, false, false, hop); c.mix(buf, sfx, true, mon, hop) }
        val g = ConsoleMix.gain(-6f) * ConsoleMix.gain(-6f)
        for (i in 0 until hop) { assertEquals(0.4f * g, buf[i], 1e-5f); assertEquals(0f, mon[i], 1e-7f) }
        assertEquals(0.5012f, ConsoleMix.gain(-6f), 1e-3f)
        assertEquals(0f, ConsoleMix.gain(ConsoleMix.OFF_DB), 0f)
        assertEquals(1f, ConsoleMix.gain(0f), 0f)
    }

    /** known chain delay D: voice = backing delayed by D (simulates "singing along to the monitor + voice chain delay"), in the send bus the backing and voice impulses land at the same place (error ≤ 1 block, should be 0 here) */
    @Test fun delayAlignment() {
        for (d in intArrayOf(0, 1, 479, 480, 4321, 24000, 60000)) {
            val c = ConsoleMix(sr)
            val p = ConsoleMix.defaults()
            p[ConsoleMix.idx(ConsoleMix.CH_VOICE, ConsoleMix.O_SEND)] = ConsoleMix.OFF_DB   // first look at the backing only
            c.set(p)
            c.targetDelay = d
            val t0 = 1000
            val total = t0 + d + 3 * hop
            val blocks = (total + hop - 1) / hop
            var hitAcc = -1
            val mon = FloatArray(hop); val sfx = FloatArray(hop)
            var monHit = -1
            for (b in 0 until blocks) {
                val acc = FloatArray(hop) { i -> if (b * hop + i == t0) 0.5f else 0f }
                c.accPrepare(acc, true, false, hop)
                val buf = FloatArray(hop)
                c.mix(buf, sfx, false, mon, hop)
                for (i in 0 until hop) { if (abs(buf[i]) > 0.1f && hitAcc < 0) hitAcc = b * hop + i; if (abs(mon[i]) > 0.1f && monHit < 0) monHit = b * hop + i }
            }
            val voiceAt = t0 + d   // position of the same beat in the voice
            assertTrue("D=$d：发送伴奏 $hitAcc vs 人声 $voiceAt", abs(hitAcc - voiceAt) <= hop)
            assertEquals("D=$d：样本级对齐", voiceAt, hitAcc)
            assertEquals("耳返里伴奏不延后", t0, monHit)
        }
    }

    /** crossfade when the delay changes, no big jumps; aligns to the new delay once stable */
    @Test fun delayChangeSmooth() {
        val c = ConsoleMix(sr)
        c.targetDelay = 4800
        val mon = FloatArray(hop); val sfx = FloatArray(hop)
        var ph = 0
        var prev = 0f; var maxJump = 0f
        for (b in 0 until 200) {
            if (b == 100) c.targetDelay = 5000
            val acc = FloatArray(hop) { i -> (0.5 * sin(2 * PI * 100.0 * (ph + i) / sr)).toFloat() }; ph += hop
            c.accPrepare(acc, true, false, hop)
            val buf = FloatArray(hop)
            c.mix(buf, sfx, false, mon, hop)
            if (b > 20) for (i in 0 until hop) { maxJump = maxOf(maxJump, abs(buf[i] - prev)); prev = buf[i] } else prev = buf[hop - 1]
        }
        assertEquals(5000, c.appliedDelay)
        assertTrue("最大单样本跳变 $maxJump", maxJump < 0.05f)
    }

    @Test fun captureNotInMonitorByDefault() {
        val c = ConsoleMix(sr)
        val mon = FloatArray(hop); val sfx = FloatArray(hop)
        val acc = FloatArray(hop) { 0.25f }
        repeat(2) { c.accPrepare(acc, true, true, hop); c.mix(FloatArray(hop), sfx, false, mon, hop) }
        assertTrue(mon.all { it == 0f })
        c.capMonForce = true
        repeat(2) { c.accPrepare(acc, true, true, hop); c.mix(FloatArray(hop), sfx, false, mon, hop) }
        assertTrue(mon.all { abs(it - 0.25f) < 1e-5f })
    }

    @Test fun padAndDefault() {
        assertTrue(ConsoleMix.isDefault(FloatArray(0)))
        assertEquals(ConsoleMix.N, ConsoleMix.pad(floatArrayOf(1f)).size)
        assertEquals(0f, ConsoleMix.defaults()[ConsoleMix.idx(ConsoleMix.CH_SFX, ConsoleMix.O_MON)], 0f)   // 0 dB since test20
        // test20: SFX monitor gain = muted ? 0 : fader × send to monitor × monitor master fader
        val d = ConsoleMix.defaults()
        assertEquals(1f, ConsoleMix.SfxMon.gain(d), 0f)
        assertEquals(0f, ConsoleMix.SfxMon.gain(d.copyOf().also { it[ConsoleMix.P_MON_MASTER] = ConsoleMix.OFF_DB }), 0f)
        assertEquals(0f, ConsoleMix.SfxMon.gain(d.copyOf().also { it[ConsoleMix.idx(ConsoleMix.CH_SFX, ConsoleMix.O_MON)] = ConsoleMix.OFF_DB }), 0f)
        assertEquals(0f, ConsoleMix.SfxMon.gain(d.copyOf().also { it[ConsoleMix.idx(ConsoleMix.CH_SFX, ConsoleMix.O_MUTE)] = 1f }), 0f)
        assertEquals(0.5f, ConsoleMix.SfxMon.gain(d.copyOf().also { it[ConsoleMix.P_MON_MASTER] = -6.0206f }), 1e-4f)
    }

    @Test fun accPlayerLoopSeekPause() {
        val n = 2000
        val bb = java.nio.ByteBuffer.allocate(n * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until n) bb.putShort((i % 100 * 100).toShort())
        bb.flip()
        val pl = AccPlayer(sr)
        pl.load(bb.asShortBuffer())
        val dst = FloatArray(hop)
        assertTrue(!pl.read(dst, hop))       // play not pressed
        pl.play()
        assertTrue(pl.read(dst, hop))
        assertEquals(hop, pl.position)
        pl.looping = true
        repeat(10) { pl.read(dst, hop) }
        assertTrue(pl.position < n)           // loop wraps around
        pl.seek(100)
        repeat(3) { pl.read(dst, hop) }       // fade out → jump → fade in
        pl.pause()
        repeat(3) { pl.read(dst, hop) }
        assertTrue(!pl.read(dst, hop))
    }

    @Test fun spscKeepsFill() {
        val q = FloatSpsc(4800)
        val a = FloatArray(480) { 1f }
        repeat(8) { q.write(a, 480) }
        val d = FloatArray(480)
        q.read(d, 480, maxFill = 2400, keepFill = 960)
        assertEquals(480, q.available())
        assertEquals(480, q.read(d, 480, 2400, 960))
        assertEquals(0, q.read(d, 480, 2400, 960))
        assertTrue(d.all { it == 0f })
    }
}
