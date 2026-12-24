package com.taocrypt.micmask

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeedReportTest {
    private fun report(listen: Long, speak: Long, block: Int, serial: Boolean = false) =
        SpeedReport.parse("GPU;1;beside" + SpeedReport.tail(listen, speak, block, serial, listOf("ORT" to 210L, "GPU" to speak)))!!

    @Test fun theEnginesNumbersArriveUnchanged() {
        val r = report(120, 80, 300)
        assertEquals(listOf("GPU", true, true, 120L, 80L, 300, false), listOf(r.kind, r.hubNpu, r.beside, r.listen, r.speak, r.blockMs, r.serial))
        assertEquals(listOf("ORT" to 210L, "GPU" to 80L), r.ways)
        assertNull("no times: config of a normal start", SpeedReport.parse("NEON;0")); assertNull(SpeedReport.parse("")); assertNull(SpeedReport.parse("GPU;1;t=1,2"))
    }

    @Test fun theLighterPitchMethodAndClonedVoicesTravelToo() {
        val r = SpeedReport.parse("NEON;0" + SpeedReport.tail(260, 200, 300, false, listOf("NEON" to 200L), longArrayOf(120, 190)))!!
        assertEquals(500, r.best()!!.blockMs); assertEquals(listOf<Any>(120L, 190L, 300), r.withLight()!!.let { listOf(it.listen, it.speak, it.blockMs) }); assertEquals(250, r.withLight()!!.best()!!.blockMs)
        assertEquals(listOf("NEON" to 200L), r.ways); assertNull("FCPE wasn't there", report(120, 80, 300).withLight())
        assertEquals(listOf(88L, 63L, 40L), SpeedReport.parseClone(SpeedReport.clone(longArrayOf(88, 63, 40)))!!.toList())
        assertNull("not taken for each other", SpeedReport.parse(SpeedReport.clone(longArrayOf(88, 63, 40)))); assertNull(SpeedReport.parseClone("GPU;1;t=1,2,300,0")); assertNull(SpeedReport.parseClone("MV2;0;m=1,x"))
    }

    @Test fun theVerdictIsHonest() {
        assertEquals(listOf(Fit.SMOOTH, Fit.TIGHT, Fit.TIGHT, Fit.NO), listOf(80, 81, 100, 101).map { Fit.of(it) })
        assertEquals(Fit.SMOOTH, report(120, 80, 300).fit()); assertEquals("only 0.5 s nearly fits", Fit.TIGHT, report(450, 200, 300).fit()); assertEquals(Fit.NO, report(700, 900, 500).fit())
    }

    @Test fun blockLengthsAreJudgedByTheSlowerStage() {
        // Both at once: 120 ms of work fit a 0.15 s piece exactly at 80 %
        assertEquals(listOf(80, 60, 48, 40, 25), report(120, 80, 300).possible().map { it.loadPct })
        assertEquals(150, report(120, 80, 300).best()!!.blockMs); assertEquals(350, report(120, 80, 300).best()!!.delayMs)
        // One after the other the times add up; the 0.5 s model has 55 instead of 35 frames to make
        assertEquals(listOf(133, 100, 80, 66, 49), report(120, 80, 300, serial = true).possible().map { it.loadPct })
        assertEquals("measured with the 0.5 s model", 70, report(10, 110, 500).possible()[1].let { it.delayMs - 200 - 10 })
        assertNull("a phone that is too slow", report(700, 900, 500).best())
    }

    @Test fun keepingUpComesBeforeDelay() {
        fun c(listen: Long, speak: Long, serial: Boolean = false) = rvcTogetherCost(listen, speak, 300, serial)
        assertTrue("both keep up: the shorter delay wins", c(100, 60) < c(90, 90))
        assertTrue("only one keeps up", c(230, 230) < c(60, 250)); assertTrue("neither keeps up: the smaller load wins", c(290, 290) < c(100, 310))
        assertTrue("one after the other needs the time of both", c(150, 150) < c(150, 150, serial = true))
    }

    @Test fun aChosenGpuStaysWhileItKeepsUp() {
        assertTrue("slower than the CPU alone is fine", rvcGpuKeepsUp(240, 300)); assertTrue(rvcGpuKeepsUp(400, 500))
        assertTrue("no time left for the rest", !rvcGpuKeepsUp(241, 300) && !rvcGpuKeepsUp(900, 500))
    }

    @Test fun switchedOffProcessorsAreReplaced() {
        for (v in 0..4) assertEquals("with the CPU on every choice stays", v, rvcWay(v, true, true, true))
        assertEquals("NPU first", 3, rvcWay(0, false, true, true)); assertEquals(4, rvcWay(0, false, true, false))
        assertEquals("nothing else there: the CPU has to do it", 0, rvcWay(0, false, false, false))
        for (f in listOf(LiveRvc.NO_CPU_FLAG, LiveRvc.NO_GPU_FLAG, LiveRvc.NO_NPU_FLAG, LiveRvc.BESIDE_FLAG)) assertEquals("the MediaTek test's result stays valid", RvcCalSettings.of(0, 3, 4, true, 0.3f, 0), RvcCalSettings.of(0, 3, 4, true, 0.3f, f))
        val flags = listOf(3, 4, LiveRvc.FCPE_FLAG, LiveRvc.FUSED_NEON_FLAG, LiveRvc.GPU_FLAG, LiveRvc.BESIDE_FLAG, LiveRvc.NO_CPU_FLAG, LiveRvc.NO_GPU_FLAG, LiveRvc.NO_NPU_FLAG)
        assertEquals("every flag has its own bit", flags.sum(), flags.fold(0) { a, b -> a or b })
    }

    @Test fun wrongGpuSoundIsNoticed() {
        val good = FloatArray(1000) { Math.sin(it * 0.1).toFloat() }; fun m(f: (Float) -> Float) = GpuVocoder.match(listOf(good, good), listOf(good, FloatArray(1000) { f(good[it]) }))
        assertTrue(m { it } > 100); assertTrue(m { it * 1.001f } > GpuVocoder.CHECK_SNR_DB); assertTrue(m { -it } < 0)
        assertTrue("a broken driver can return NaN", m { Float.NaN } < GpuVocoder.CHECK_SNR_DB)
    }

    @Test fun phoneValuesAreReadSafely() {
        assertEquals(listOf(45, 12, 0, 7), listOf("45 %\n", "12 0 88", "0", " 7%").map(PhoneInfo::percent))
        assertNull(PhoneInfo.percent("")); assertNull(PhoneInfo.percent("n/a")); assertNull("not a percentage", PhoneInfo.percent("1843200 0"))
        assertEquals("4 × 2.0 GHz + 3 × 2.6 GHz + 1 × 3.3 GHz", PhoneInfo.clusters(listOf(3_302_400L) + List(4) { 2_016_000L } + List(3) { 2_630_400L })); assertEquals("", PhoneInfo.clusters(emptyList()))
    }
}
