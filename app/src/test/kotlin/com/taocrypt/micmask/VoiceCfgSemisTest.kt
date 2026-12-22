package com.taocrypt.micmask

import org.junit.Test

/** Pitch shift per engine (feat/meanvc2 P3): RVC and voiceprint voices each remember their last pitch shift (pure logic, no tr()) */
class VoiceCfgSemisTest {
    @Test
    fun sameEngineUntouched() {
        check(VoiceCfg.semisSwitch(false, false, false, 5f) { 1f } == null)
        check(VoiceCfg.semisSwitch(true, true, false, 2f) { 1f } == null)
    }

    @Test
    fun targetConfigWins() {
        check(VoiceCfg.semisSwitch(false, true, true, 5f) { error("not read if the voice has its own settings") } == null)
    }

    @Test
    fun rvcToMv2DefaultsToZero() {
        val r = VoiceCfg.semisSwitch(false, true, false, 7f) { null }!!
        check(r.saveKey == VoiceCfg.KEY_SEMIS_RVC && r.save == 7f && r.restore == 0f) { r }
    }

    @Test
    fun roundTripRestoresEachEngine() {
        val p = HashMap<String, Float>()
        // RVC +7 → voiceprint (0 by default)
        var r = VoiceCfg.semisSwitch(false, true, false, 7f) { p[it] }!!
        p[r.saveKey] = r.save; var cur = r.restore
        check(cur == 0f)
        // set to -2 with the voiceprint → back to RVC, +7 is restored
        cur = -2f
        r = VoiceCfg.semisSwitch(true, false, false, cur) { p[it] }!!
        p[r.saveKey] = r.save; cur = r.restore
        check(cur == 7f && p[VoiceCfg.KEY_SEMIS_MV2] == -2f)
        // voiceprint again, -2 is restored
        r = VoiceCfg.semisSwitch(false, true, false, cur) { p[it] }!!
        check(r.restore == -2f)
    }

    @Test
    fun badStoredValueSanitized() {
        check(VoiceCfg.semisSwitch(false, true, false, 0f) { Float.NaN }!!.restore == 0f)
        check(VoiceCfg.semisSwitch(true, false, false, 0f) { 99f }!!.restore == 24f)
    }
}
