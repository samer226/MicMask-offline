package com.taocrypt.micmask

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** mtknpu8: when the automatic tier uses 0.25s right away because of the NPU headroom */
class AutoCutTest {
    /** MT6991, measured with mtknpu4: features p50 ~75 ms, synthesis ~60 ms (parallel) → use 0.25s */
    @Test fun npuParallelFits() = assertTrue(RvcAutoCut.fits(75, 60, serial = false))

    /** 8 Gen3 with HuBERT still on the CPU: features of ~118 ms still pass the limit for parallel; no change beyond half a block */
    @Test fun parallelLimit() {
        assertTrue(RvcAutoCut.fits(125, 60, serial = false))
        assertFalse(RvcAutoCut.fits(126, 60, serial = false))
        assertFalse(RvcAutoCut.fits(60, 140, serial = false))
    }

    @Test fun serialUsesSum() {
        assertTrue(RvcAutoCut.fits(75, 100, serial = true))
        assertFalse(RvcAutoCut.fits(100, 80, serial = true))
    }

    @Test fun missingBenchKeepsStandard() {
        assertFalse(RvcAutoCut.fits(0, 60, serial = false))
        assertFalse(RvcAutoCut.fits(60, -1, serial = false))
    }
}
