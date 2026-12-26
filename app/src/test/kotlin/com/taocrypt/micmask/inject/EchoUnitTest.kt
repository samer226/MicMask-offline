package com.taocrypt.micmask.inject

import com.taocrypt.micmask.ConsoleEcho
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/** test20: separate reverb unit: after turning off the tail continues and decays monotonically to the threshold, then zeroed / bypassed; turning on again is seamless; no large jumps when moving position */
class EchoUnitTest {
    private val sr = 48000
    private val blk = 480

    private fun noise(seed: Int, n: Int, amp: Float): FloatArray { var s = seed; return FloatArray(n) { s = s * 1103515245 + 12345; ((s ushr 8) % 2001 - 1000) / 1000f * amp } }

    @Test fun offTailDecaysThenBypass() {
        val u = EchoUnit(sr, blk)
        u.amt = 0.5f; u.enabled = true
        val src = noise(7, sr / 2, 0.5f)   // 0.5 s of voice
        val b = FloatArray(blk)
        var p = 0
        while (p < src.size) { System.arraycopy(src, p, b, 0, blk); u.process(b, blk); p += blk }
        u.enabled = false
        // input is all 0 afterwards, output = pure tail
        val out = ArrayList<Float>()
        var blocks = 0
        while (u.live && blocks < 10 * sr / blk) { java.util.Arrays.fill(b, 0f); u.process(b, blk); b.forEach { out += it }; blocks++ }
        assertFalse("尾音最长约 3 s 后旁路", u.live)
        assertTrue("最长约 3 s（+ 淡出）", out.size <= ((EchoUnit.TAIL_MAX_S + 0.1f) * sr).toInt())
        // still output after turning off
        var head = 0f; for (i in 0 until sr / 4) head = maxOf(head, abs(out[i]))
        assertTrue("关闭后马上还有回声尾巴：$head", head > 0.05f)
        // take the envelope per delay period (skip the first 20 ms of input fade out + one period), should not increase
        val d = (ConsoleEcho.ms(0.5f) * sr / 1000f).toInt()
        val start = (EchoUnit.FADE_S * sr).toInt() + d
        val env = ArrayList<Float>()
        var s = start
        while (s + d <= out.size) { var m = 0f; for (i in s until s + d) m = maxOf(m, abs(out[i])); env += m; s += d }
        assertTrue(env.size >= 5)
        for (i in 1 until env.size) assertTrue("包络第 $i 段 ${env[i]} > ${env[i - 1]}", env[i] <= env[i - 1] * 1.0001f + 1e-7f)
        // the tail before the end is already around -60 dBFS or at the 3 s limit; after bypass the output is strictly 0
        for (k in 0 until 20) { java.util.Arrays.fill(b, 0f); u.process(b, blk); for (v in b) assertEquals(0f, v, 0f) }
        // input non-zero but off: passes through as is
        val x = noise(3, blk, 0.3f); val y = x.copyOf(); u.process(y, blk)
        for (i in 0 until blk) assertEquals(x[i], y[i], 0f)
    }

    @Test fun tailEndsByThresholdWhenQuiet() {
        val u = EchoUnit(sr, blk)
        u.amt = 0f; u.enabled = true    // minimum feedback 0.1: decays to -60 dBFS quickly, should end earlier than 3 s
        val b = FloatArray(blk)
        for (k in 0 until 20) { val x = noise(k + 1, blk, 0.5f); System.arraycopy(x, 0, b, 0, blk); u.process(b, blk) }
        u.enabled = false
        var blocks = 0
        while (u.live && blocks < 1000) { java.util.Arrays.fill(b, 0f); u.process(b, blk); blocks++ }
        assertTrue("阈值触发应早于 3 s：${blocks * blk / sr.toFloat()} s", blocks * blk < (1.5f * sr).toInt())
    }

    @Test fun reEnableDuringTailIsSeamless() {
        val u = EchoUnit(sr, blk)
        u.amt = 0.6f; u.enabled = true
        val total = sr * 2
        var maxJump = 0f; var prev = 0f; var ph = 0.0
        val b = FloatArray(blk)
        var t = 0
        while (t < total) {
            if (t == sr / 2) u.enabled = false
            if (t == sr / 2 + sr / 5) { assertTrue("关了 200 ms 尾音还在", u.live); u.enabled = true }
            for (i in 0 until blk) { b[i] = (0.4 * sin(ph)).toFloat(); ph += 2 * PI * 300 / sr }
            u.process(b, blk)
            for (v in b) { if (t > 0) maxJump = maxOf(maxJump, abs(v - prev)); prev = v }
            t += blk
        }
        assertTrue(u.live)
        assertTrue("相邻样本跳变 $maxJump", maxJump < 0.2f)
    }

    /** simulates chainAndMix: voice positions 0..2 are passthrough processing, after mix is send / monitor; the position changes midway during continuous sine input */
    @Test fun positionSwitchNoBigJump() {
        val r = EchoRack(sr, blk)
        val cm = ConsoleMix(sr)
        cm.set(ConsoleMix.defaults().also { it[ConsoleMix.P_ECHO_ON] = 1f; it[ConsoleMix.P_ECHO_POS] = EchoRack.POS_FX.toFloat() })
        val buf = FloatArray(blk); val sfx = FloatArray(blk); val mon = FloatArray(blk)
        var ph = 0.0
        var prevS = 0f; var prevM = 0f
        val jumpsS = ArrayList<Float>(); val jumpsM = ArrayList<Float>()
        val switchAt = listOf(sr / 2 to EchoRack.POS_KX, sr to EchoRack.POS_BUS, sr * 3 / 2 to EchoRack.POS_JDSP, sr * 2 to EchoRack.POS_FX)
        var t = 0
        var tailsSeen = false
        while (t < sr * 3) {
            switchAt.firstOrNull { it.first == t }?.let { (_, p) -> cm.set(ConsoleMix.defaults().also { it[ConsoleMix.P_ECHO_ON] = 1f; it[ConsoleMix.P_ECHO_POS] = p.toFloat() }) }
            for (i in 0 until blk) { buf[i] = (0.35 * sin(ph)).toFloat(); ph += 2 * PI * 220 / sr }
            cm.accPrepare(null, false, false, blk)
            cm.echoStage(EchoRack.POS_FX, buf, blk)
            cm.echoStage(EchoRack.POS_KX, buf, blk)
            cm.echoStage(EchoRack.POS_JDSP, buf, blk)
            cm.mix(buf, sfx, false, mon, blk)
            if (t == sr / 2 + 4800) tailsSeen = cm.echo.units[EchoRack.POS_FX].live && cm.echo.units[EchoRack.POS_KX].live
            for (i in 0 until blk) {
                if (t + i > 0) { jumpsS += abs(buf[i] - prevS); jumpsM += abs(mon[i] - prevM) }
                prevS = buf[i]; prevM = mon[i]
            }
            t += blk
        }
        assertTrue("换位置后旧位置尾音仍在放、新位置已开", tailsSeen)
        // steady state (no switching) reference: before the first switch point
        val ref = jumpsS.subList(sr / 4, sr / 2 - 1).maxOrNull()!!
        val all = jumpsS.maxOrNull()!!
        assertTrue("发送最大跳变 $all vs 稳态 $ref", all < ref * 2.5f + 0.02f)
        assertTrue("耳返最大跳变 ${jumpsM.maxOrNull()}", jumpsM.maxOrNull()!! < ref * 2.5f + 0.02f)
        assertTrue(r.units.none { it.live })   // unused racks do nothing
    }

    @Test fun busMonSwitch() {
        val cm = ConsoleMix(sr)
        cm.set(ConsoleMix.defaults().also { it[ConsoleMix.P_ECHO_ON] = 1f; it[ConsoleMix.P_ECHO_POS] = 3f; it[ConsoleMix.P_ECHO_MON] = 0f })
        val buf = FloatArray(blk); val sfx = FloatArray(blk); val mon = FloatArray(blk)
        for (k in 0 until 60) {
            val x = noise(k + 11, blk, 0.3f); System.arraycopy(x, 0, buf, 0, blk)
            cm.accPrepare(null, false, false, blk)
            cm.mix(buf, sfx, false, mon, blk)
            // not added to monitor: monitor = original voice; send carries echo
            for (i in 0 until blk) assertEquals(x[i], mon[i], 0f)
        }
        assertTrue(cm.echo.units[3].live); assertFalse(cm.echo.units[4].live)
        assertFalse(cm.echo.units[EchoRack.POS_JDSP].live)
    }

    @Test fun defaultsUntouched() {
        // reverb off by default: mixer output identical sample by sample to without reverb
        val cm = ConsoleMix(sr)
        val buf = FloatArray(blk); val sfx = FloatArray(blk); val mon = FloatArray(blk)
        for (k in 0 until 10) {
            val x = noise(k + 5, blk, 0.4f); System.arraycopy(x, 0, buf, 0, blk)
            cm.accPrepare(null, false, false, blk)
            for (p in 0..2) cm.echoStage(p, buf, blk)
            cm.mix(buf, sfx, false, mon, blk)
            for (i in 0 until blk) { assertEquals(x[i], buf[i], 0f); assertEquals(x[i], mon[i], 0f) }
        }
        assertTrue(cm.echo.units.none { it.live })
    }
}
