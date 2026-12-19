package com.taocrypt.micmask

import org.junit.Assert.assertEquals
import org.junit.Test

class SpeedProfileTest {
    @Test fun chipsOfEveryFamilyGetAFittingProfile() {
        fun p(mhz: Int, big: Int, fp16: Boolean = true) = SpeedProfile.suggest(mhz * 1000L, big, fp16)
        for ((name, got) in mapOf("Helio G85" to p(2000, 2), "Helio G99" to p(2200, 2), "Helio P35" to p(2300, 0, false), "Unisoc T606" to p(1612, 2), "Exynos 850" to p(2002, 0), "Kirin 710" to p(2189, 4, false), "Snapdragon 680" to p(2400, 4, false)))
            assertEquals(name, SpeedProfile.BUDGET, got)
        for ((name, got) in mapOf("Dimensity 7050" to p(2600, 2), "Exynos 1380" to p(2400, 4), "Snapdragon 778G" to p(2400, 4), "Kirin 9010" to p(2300, 4))) assertEquals(name, SpeedProfile.MID, got)
        for ((name, got) in mapOf("Dimensity 8100" to p(2850, 4), "Dimensity 9300" to p(3250, 0), "Exynos 2100" to p(2912, 4), "Kirin 9000" to p(3130, 4), "Snapdragon 8 Elite" to p(4320, 0))) assertEquals(name, SpeedProfile.HIGH, got)
    }

    @Test fun aProfileIsRecognisedFromItsSettings() {
        for (ready in listOf(true, false)) for (p in SpeedProfile.entries) assertEquals(p, SpeedProfile.of(p.tier, SpeedProfile.FEAT, SpeedProfile.SYN, p.fcpe && ready, ready))
        assertEquals(null, SpeedProfile.of(0, 3, 4, false, true)); assertEquals(null, SpeedProfile.of(SpeedProfile.MID.tier, 2, 4, false, true))
    }

    @Test fun gpuIsItsOwnBackend() {
        assertEquals("GPU", RvcGraphScreen.liveBackend(4, null, 300)); assertEquals("GPU", rvcBackendLabel("GPU", false, "a_stream_qdq.onnx"))
        assertEquals("GPU", RvcGraphScreen.fromCache("a", "90|GPU", 300)?.preparedBackend)
    }
}
