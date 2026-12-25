package com.taocrypt.micmask

/**
 * Audio buffered before live voice changing starts to play. LiveService used to ask for a fixed 380 ms and the engine took max(request, its own value).
 * On a cold start the engine's onConfig changes that to "block length + 80"; a warm start (engine still loaded) doesn't call it, so the 0.25 s tier kept 380 ms,
 * 50 ms more than its 330, and the start value of a speed profile (used only if livePrimeMs == tierPrimeMs) had no effect. Plain logic, JVM test.
 */
object LivePrime {
    /** Buffer = block length + [MARGIN_MS] (same rule as InjectorService.onConfig) */
    const val MARGIN_MS = 80
    /** Automatic tier: the block length isn't known until the engine has chosen, so ask for the standard 0.3 s tier (the same 380 ms as before) */
    const val AUTO_MS = 380

    /** Buffer to ask for per tier setting (0 automatic / 3 high 0.25 s / 1 standard 0.3 s / 2 power saving 0.5 s) */
    fun forTier(tier: Int): Int = when (tier) {
        3 -> 250 + MARGIN_MS
        1 -> 300 + MARGIN_MS
        2 -> 500 + MARGIN_MS
        else -> AUTO_MS
    }

    /**
     * Buffer the engine uses when live voice changing starts. Receiving over Link: as asked (remote audio, not our AI tier).
     * AI on this device (rvcHere) and tier already chosen (tierPrimeMs > 0): the tier's value (a warm start doesn't call onConfig again).
     * Otherwise the larger of request and tier value, as before.
     */
    fun start(linkRx: Boolean, rvcHere: Boolean, requestMs: Int, tierPrimeMs: Int): Int = when {
        linkRx -> requestMs
        rvcHere && tierPrimeMs > 0 -> tierPrimeMs
        else -> maxOf(requestMs, tierPrimeMs)
    }
}
