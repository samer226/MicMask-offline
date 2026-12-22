package com.taocrypt.micmask

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** fb1840: the iQOO Pad5 Pro (MT8799 = tablet version of the Dimensity 9400+) used to count as an ordinary Dimensity, and "Latency too high?" treated it as a restricted model */
class ChipTabletTest {
    @Test fun mt8799Is9400Plus() {
        assertEquals(ChipTier.MTK_9400_PLUS, ChipRule.classify("Mediatek", "MT8799", null, null))
        assertEquals(ChipTier.MTK_9400_PLUS, ChipRule.classify(null, null, "mt8799", null))       // API<31 only has hardware
        assertEquals(ChipTier.MTK_9400_PLUS, ChipRule.classify("MediaTek", " mt8799 ", "mt8799", "k8799v1_64"))
        assertFalse(ChipRule.limited(ChipRule.classify("Mediatek", "MT8799", null, null), 0.7f))
        // Dimensity 9300 (MT6989) is still an ordinary Dimensity
        assertEquals(ChipTier.MEDIATEK, ChipRule.classify("Mediatek", "MT6989", null, null))
    }

    @Test fun mt8799AdvisorChipOk() {
        val r = LatencyAdvisor.evaluate(LatencySnapshot(socManufacturer = "Mediatek", socModel = "MT8799", live = true, rtf = 0.69f, latencyMs = 1073, tierSetting = 1, blockMs = 300))
        val chip = r.findings.first { it.item == LatItem.CHIP }
        assertEquals(LatLevel.OK, chip.level)
        assertEquals(listOf(LatReason.CHIP_MTK_HIGH), chip.reasons)
    }

    /** everything else that depends on the platform (core pinning, scheduling, the Dimensity NPU entry) only asks "is it a Dimensity", which was always true for MT8799 */
    @Test fun mt8799IsMediaTekPlatform() {
        assertTrue(micmask.core.isMediaTekPlatform("Mediatek", "MT8799", "mt8799", null))
    }

    /** The Phone tab offers the NPU only on chips MediaTek's runtime is made for */
    @Test fun npuChipsOfTheRuntime() {
        for (soc in listOf("MT6991Z/TCZB", "mt6897", "MT6993")) org.junit.Assert.assertTrue(soc, MtkVocoder.listed(soc))
        for (soc in listOf("MT6789V/CD", "MT6769Z", "SM8650", "")) org.junit.Assert.assertFalse(soc, MtkVocoder.listed(soc))   // Helio, Helio, Snapdragon, unknown
    }
}
