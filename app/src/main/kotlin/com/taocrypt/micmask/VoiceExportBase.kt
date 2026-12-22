package com.taocrypt.micmask

/**
 * round7 (item 5): which base models are packed when a voice is exported with "Include the base models" (pure logic, no tr(), unit tests in VoiceExportBaseTest).
 * Pitch algorithm RMVPE: HuBERT + RMVPE. FCPE: HuBERT + FCPE + RMVPE; RMVPE stays because the importing side still needs it for "base models missing",
 * and the engine falls back to RMVPE if FCPE is missing / fails to load; with FCPE only, the other side would be told that base models are missing. Without an FCPE file on this phone only HuBERT + RMVPE are packed ([Pick.fcpeMissing] = true, the caller logs it).
 * The caller passes the file names (ModelStore.HUBERT / RMVPE / FCPE); base files that aren't on this phone are left out (as before).
 */
object VoiceExportBase {
    data class Pick(val names: List<String>, val fcpeMissing: Boolean)

    fun pick(fcpe: Boolean, have: (String) -> Boolean, hubert: String, rmvpe: String, fcpeFile: String): Pick {
        val fcpeHave = fcpe && have(fcpeFile)
        val want = if (fcpeHave) listOf(hubert, fcpeFile, rmvpe) else listOf(hubert, rmvpe)
        return Pick(want.filter(have), fcpe && !fcpeHave)
    }
}
