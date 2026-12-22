package com.taocrypt.micmask

import com.taocrypt.micmask.inject.SlowAppTracker
import com.taocrypt.micmask.inject.TargetOpenRules
import com.taocrypt.micmask.inject.TargetWindow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 2.1.4-alpha.2: target muted right on mic open, aggressive criterion for trimming at mic open, on-demand occupation, target-window throttling hint, 27 version real-time rate correction (pure rules, no tr()) */
class A214OpenBtTest {
    private val sr = 48_000
    private fun ms(v: Int) = sr * v / 1000

    @Test fun fastSilenceOnlyRightAfterOpen() {
        // log 22:30:07.815 mic opened, 07.898 this device muted: 83 ms after mic open, last rebuild long ago → handle immediately
        assertTrue(TargetOpenRules.fastSilence(83, true, Long.MAX_VALUE))
        assertFalse("没被静音不处理", TargetOpenRules.fastSilence(83, false, Long.MAX_VALUE))
        assertFalse("超过 2 s 走原来的每秒计数", TargetOpenRules.fastSilence(2500, true, Long.MAX_VALUE))
        assertFalse("1 s 内刚重建过（看门狗 read=-3 等）不叠加", TargetOpenRules.fastSilence(300, true, 400))
        assertTrue(TargetOpenRules.fastSilence(2000, true, 1000))
    }

    @Test fun openKeepQuietIsMoreAggressiveButBounded() {
        val prime = ms(330); val jit = ms(120)
        // log 22:30:07.815: 290 ms left, valley 200 ms, pre-buffer 330 ms → the original criterion does not trim
        val ob = ms(290); val valley = ms(200)
        assertTrue(TargetOpenRules.openKeep(ob, valley, prime, jit, sr, quietOk = false) >= ob)
        // aggressive criterion: the valley is raised to max(150, 165) = 165 ms → trim 35 ms
        val k = TargetOpenRules.openKeep(ob, valley, prime, jit, sr, quietOk = true)
        assertEquals(ob - (valley - ms(165)), k)
        assertTrue(k >= ms(165))
        // small pre-buffer: lower limit 150 ms
        assertEquals(ms(150), TargetOpenRules.quietTarget(ms(220), sr))
        // valley already below the aggressive target: no trim
        assertTrue(TargetOpenRules.openKeep(ms(300), ms(140), prime, jit, sr, quietOk = true) >= ms(300))
        // no complete 1 s statistics: no trim
        assertEquals(ms(600), TargetOpenRules.openKeep(ms(600), -1, prime, jit, sr, quietOk = true))
        // with a large backlog the aggressive criterion never keeps more than the original criterion
        val n = TargetOpenRules.openKeep(ms(900), ms(700), prime, jit, sr, false)
        val q = TargetOpenRules.openKeep(ms(900), ms(700), prime, jit, sr, true)
        assertTrue(q <= n)
    }

    @Test fun btParkAndSwitch() {
        assertFalse("开关关着不释放", TargetOpenRules.btShouldPark(false, true, false, 0, 5000, false))
        assertFalse("目标在录不释放", TargetOpenRules.btShouldPark(true, true, false, 1, 5000, false))
        assertFalse("停录不足 3 s（防按住说话来回切）", TargetOpenRules.btShouldPark(true, true, false, 0, 2999, false))
        assertTrue(TargetOpenRules.btShouldPark(true, true, false, 0, 3000, false))
        assertFalse("已释放不重复", TargetOpenRules.btShouldPark(true, true, false, 0, 9000, true))
        assertFalse("已回退自动不管", TargetOpenRules.btShouldPark(true, true, true, 0, 9000, false))
        assertFalse("通信设备已是蓝牙也至少等 0.5 s", TargetOpenRules.btSwitchNow(200, true))
        assertTrue(TargetOpenRules.btSwitchNow(600, true))
        assertFalse(TargetOpenRules.btSwitchNow(1000, false))
        assertTrue("最多等 1.5 s", TargetOpenRules.btSwitchNow(1500, false))
    }

    private fun win(pkg: String, blocks: Long, drops: Long, ratio: Float, mhz: Int = (ratio * 3300).toInt()) =
        TargetWindow(pkg, 8000, blocks, drops, 3, 0, 500, 700, 500, mhz, ratio, pkg, true)

    @Test fun slowAppTracker() {
        val t = SlowAppTracker()
        // Kuaishou 21:45:59: 16 blocks inferred, 12 dropped, big cores 1200/3350 → hint
        val ks = win("com.smile.gifmaker", 16, 12, 0.36f)
        assertEquals(42, ks.dropPct)
        assertTrue(t.update(ks))
        assertEquals("com.smile.gifmaker", t.latest()?.pkg)
        assertTrue(t.statusValue().startsWith("com.smile.gifmaker,42,"))
        assertTrue(t.statusValue().endsWith(",36,1"))
        // QQ: 0 dropped blocks, 2200 MHz → no hint, and Kuaishou's is not withdrawn either
        assertFalse(t.update(win("com.tencent.mobileqq", 19, 0, 0.66f)))
        assertEquals("com.smile.gifmaker", t.latest()?.pkg)
        // many dropped blocks but the frequency was not capped (≥50%) → not counted as throttling
        assertFalse(SlowAppTracker.slow(win("x", 10, 5, 0.8f)))
        // frequency unreadable → no hint
        assertFalse(SlowAppTracker.slow(win("x", 10, 5, -1f, -1)))
        // too few dropped blocks (<3) → no hint
        assertFalse(SlowAppTracker.slow(win("x", 2, 2, 0.3f)))
        // one normal run after Kuaishou (dropped blocks <10%, enough inferred blocks) → withdraw it
        assertFalse(t.update(win("com.smile.gifmaker", 20, 1, 0.4f)))
        assertNull(t.latest())
        assertEquals("", t.statusValue())
        assertEquals(2, SlowAppTracker.median(listOf(3, 1, 2)))
        assertEquals("a", SlowAppTracker.mode(listOf("a", "b", "a")))
    }

    @Test fun slowAppInfoParseAndTip() {
        val si = SlowAppInfo.parse("com.smile.gifmaker,42,1200,36,1")!!
        assertEquals("com.smile.gifmaker", si.pkg); assertEquals(42, si.dropPct); assertEquals(1200, si.bigMhz); assertTrue(si.sched27)
        assertNull(SlowAppInfo.parse("")); assertNull(SlowAppInfo.parse(null)); assertNull(SlowAppInfo.parse("a,1"))
        val r = LatencyAdvisor.evaluate(LatencySnapshot(live = true, rtf = 0.8f, blockMs = 500, slowApp = si))
        assertEquals(LatTip.APP_THROTTLED, r.tips.first())
        val r2 = LatencyAdvisor.evaluate(LatencySnapshot(live = true, rtf = 0.8f, blockMs = 500))
        assertFalse(LatTip.APP_THROTTLED in r2.tips)
        assertTrue(LatencyAdvisor.logLine(LatencySnapshot(slowApp = si), r).contains("throttled app=com.smile.gifmaker"))
    }

    @Test fun effectiveRtfCountsAdmitDrops() {
        // no dropped blocks: original criterion
        assertEquals(0.85f, LatencyAdvisor.effectiveRtf(425, 500, 30, 0), 1e-4f)
        // 30 pass-throughs with 12 dropped blocks (18 processed): at least 30/18 = 1.67
        assertEquals(30f / 18f, LatencyAdvisor.effectiveRtf(425, 500, 18, 12), 1e-4f)
        // the stage load is higher to begin with: take the larger
        assertEquals(1.8f, LatencyAdvisor.effectiveRtf(900, 500, 28, 2), 1e-4f)
        // old service does not report / no processed blocks
        assertEquals(0.5f, LatencyAdvisor.effectiveRtf(250, 500, 0, 3), 1e-4f)
        assertEquals(0f, LatencyAdvisor.effectiveRtf(250, 0, 10, 3), 1e-4f)
    }
}
