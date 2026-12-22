package com.taocrypt.micmask.inject

/**
 * fb1840 (user log, nubia NX769J, QQ voice messages in a row): the pure rule for "how long after entering call mode before the injection is withdrawn" in the call takeover (no Android API, JVM unit tests).
 *
 * It used to be `if (opens the mic itself) 5 else if (just recorded) 8 else 2`; once QQ had been learned into the list of apps that open the mic themselves (self_open.txt) it only waited 5 s
 * and got around the 8 s added in alpha.14. Now the largest value counts if several conditions hold: at least [InjectorService.CALL_WAIT_RECENT_S] s if the target has just recorded;
 * with only one condition it is the same as before.
 */
object CallWait {
    /** [sec] = waiting limit in seconds; [why] = reason for the value (log only, not translated) */
    data class Need(val sec: Int, val why: String)

    /**
     * [selfOpener] = the foreground target is on the list of apps that open the mic themselves; [recent] = the target recorded within the last 10 s (counts once it was seen during this stretch of call mode).
     * The other parameters default to the constants of InjectorService; unit tests may change them.
     */
    fun need(
        selfOpener: Boolean, recent: Boolean,
        base: Int = InjectorService.CALL_WAIT_S,
        self: Int = InjectorService.CALL_WAIT_SELF_S,
        rec: Int = InjectorService.CALL_WAIT_RECENT_S,
    ): Need {
        var sec = base
        if (selfOpener) sec = maxOf(sec, self)
        if (recent) sec = maxOf(sec, rec)
        val why = when {
            selfOpener && recent -> "opens the microphone by itself after $self s, recorded $rec s ago, the larger value counts"
            selfOpener -> "the foreground app opens the microphone by itself"
            recent -> "the target has just recorded"
            else -> "default"
        }
        return Need(sec, why)
    }
}
