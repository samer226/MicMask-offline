/*
 * MicMask — state machine for choosing / falling back between backing track capture methods, and mix rule planning for the Quve method (pure logic, unit testable on the JVM).
 *
 * [planMixRules], [CAPTURED_USAGES] / [NON_CAPTURED_USAGES] / [MAX_CRITERIA_PER_MIX] are adapted from Quve
 * （https://github.com/nanbeimerco/Quve，app/src/main/java/com/superglobalpeq/app/service/AudioLoopbackUserService.kt，
 * v1.11.2 / 54d4720); Quve is released under the GNU General Public License v3.0; MicMask is also GPL-3.0.
 * Changes: removed Quve's 'this app / service uid must be excluded' merge logic (in MicMask the injector process supplies the must-exclude uids itself), added an include mode that captures only the given uids.
 *
 * This file is part of MicMask, free software under the GNU General Public License v3.0 (or later).
 * Portions adapted from Quve, licensed under the GNU General Public License v3.0.
 */
package com.taocrypt.micmask.inject

/** Backing track capture method (setting 'backing track capture method'; App → injector process, the int at the end of TX_MIX op 5) */
object AccCapMode {
    const val AUTO = 0
    const val SCRCPY = 1
    const val QUVE = 2
    fun clamp(m: Int) = if (m in AUTO..QUVE) m else AUTO
}

/** Capture path actually running (0 = not capturing) */
object AccCapPath {
    const val NONE = 0
    const val SCRCPY = 1
    const val QUVE = 2
    fun name(p: Int) = when (p) { SCRCPY -> "scrcpy"; QUVE -> "quve"; else -> "none" }
}

/**
 * Fallback state machine (a new one per op 5):
 * - Fixed method (SCRCPY / QUVE): try only that one; on failure / all zeros only report, never switch.
 * - Auto: try in [order]; registration failure tries the next at once; once running, 'media playing but all zeros for 3 s' also switches to the next (each is left only once);
 *   all tried: on registration failure go back to the one that could register before (all zeros still beats nothing); if none registers, report failure; on all zeros stay on the current one, no more switching back and forth.
 * - [prefer]: the path that actually captured sound last time in this injector process; auto mode tries it first.
 */
class AccCapSwitch(mode: Int, prefer: Int = AccCapPath.NONE) {
    val mode = AccCapMode.clamp(mode)
    val order: List<Int> = when (this.mode) {
        AccCapMode.SCRCPY -> listOf(AccCapPath.SCRCPY)
        AccCapMode.QUVE -> listOf(AccCapPath.QUVE)
        else -> if (prefer == AccCapPath.QUVE) listOf(AccCapPath.QUVE, AccCapPath.SCRCPY) else listOf(AccCapPath.SCRCPY, AccCapPath.QUVE)
    }
    private val tried = LinkedHashMap<Int, String>()
    private val registered = LinkedHashSet<Int>()
    var current = AccCapPath.NONE; private set
    /** The current path has captured non-zero sound */
    var heard = false; private set
    /** Reason for each switch / failure (for logs, also sent back to the app's status line) */
    val history = ArrayList<String>()

    fun first(): Int { current = order.first(); return current }

    fun onStarted(path: Int) { current = path; registered += path; heard = false }

    fun onSound(path: Int) { if (path == current) heard = true }

    /** Registration / sink creation failed: returns the next path to try, null = nothing left to try */
    fun onStartFail(path: Int, reason: String): Int? {
        tried[path] = "start: $reason"; history += "${AccCapPath.name(path)} start failed: $reason"
        registered -= path
        val next = nextUntried()
        if (next != null) { current = next; return next }
        // auto: the earlier one could register (just all zeros), go back to it
        val back = if (mode == AccCapMode.AUTO) registered.lastOrNull() else null
        current = back ?: AccCapPath.NONE
        if (back != null) history += "back to ${AccCapPath.name(back)}"
        return back
    }

    /** Running but 'media playing and all zeros for 3 s': returns the path to switch to, null = don't switch */
    fun onSilent(path: Int): Int? {
        if (mode != AccCapMode.AUTO || path != current || heard) return null
        if (tried.containsKey(path)) return null
        tried[path] = "silent"; history += "${AccCapPath.name(path)} silent 3s"
        val next = nextUntried() ?: return null
        current = next
        return next
    }

    /** read failed and stopped while running: auto mode switches to the next (same as registration failure) */
    fun onRunFail(path: Int, reason: String): Int? = if (path != current) null else onStartFail(path, "run: $reason")

    private fun nextUntried(): Int? = if (mode != AccCapMode.AUTO) null else order.firstOrNull { it !in tried && it != current }
}

// ---------------------------------------------------------------- rule planning for the Quve method (adapted from Quve, GPL-3.0)

/** AudioPolicy.h MAX_CRITERIA_PER_MIX: the JNI layer silently drops criteria beyond it (meaning of Quve's comment) */
const val MAX_CRITERIA_PER_MIX = 20

/** AudioAttributes.USAGE_* (constants written as numbers so unit tests don't depend on android.jar) */
object AccUsage {
    const val UNKNOWN = 0; const val MEDIA = 1; const val VOICE_COMMUNICATION = 2; const val VOICE_COMMUNICATION_SIGNALLING = 3
    const val ALARM = 4; const val NOTIFICATION = 5; const val NOTIFICATION_RINGTONE = 6; const val NOTIFICATION_COMMUNICATION_REQUEST = 7
    const val NOTIFICATION_COMMUNICATION_INSTANT = 8; const val NOTIFICATION_COMMUNICATION_DELAYED = 9; const val NOTIFICATION_EVENT = 10
    const val ASSISTANCE_ACCESSIBILITY = 11; const val ASSISTANCE_NAVIGATION_GUIDANCE = 12; const val ASSISTANCE_SONIFICATION = 13
    const val GAME = 14; const val ASSISTANT = 16
}

/** Usages to capture: media / game / unknown */
val CAPTURED_USAGES = listOf(AccUsage.MEDIA, AccUsage.GAME, AccUsage.UNKNOWN)

/** The other usages an app can set in the SDK (excludeRule one by one in 'exclude usages' mode) */
val NON_CAPTURED_USAGES = listOf(
    AccUsage.VOICE_COMMUNICATION, AccUsage.VOICE_COMMUNICATION_SIGNALLING, AccUsage.ALARM, AccUsage.NOTIFICATION,
    AccUsage.NOTIFICATION_RINGTONE, AccUsage.NOTIFICATION_COMMUNICATION_REQUEST, AccUsage.NOTIFICATION_COMMUNICATION_INSTANT,
    AccUsage.NOTIFICATION_COMMUNICATION_DELAYED, AccUsage.NOTIFICATION_EVENT, AccUsage.ASSISTANCE_ACCESSIBILITY,
    AccUsage.ASSISTANCE_NAVIGATION_GUIDANCE, AccUsage.ASSISTANCE_SONIFICATION, AccUsage.ASSISTANT,
)

/**
 * Criteria of one loopback mix:
 * - [excludeUsages] = true: [usages] are the usages NOT captured (excludeRule), capture everything else; false: [usages] are the ones to capture (addRule).
 * - [includeUids] non-empty: capture only these uids (addMixRule RULE_MATCH_UID); otherwise excludeMixRule each of [excludedUids].
 * - [droppedUids]: uids that exceeded the limit of 20 and couldn't be excluded (reported in the log).
 */
class MixRulePlan(val excludeUsages: Boolean, val usages: List<Int>, val includeUids: List<Int>, val excludedUids: List<Int>, val droppedUids: List<Int>) {
    val criteria get() = usages.size + includeUids.size + excludedUids.size
    override fun toString() = "excludeUsages=$excludeUsages usages=${usages.size} include=${includeUids} exclude=${excludedUids}" +
        if (droppedUids.isNotEmpty()) " dropped=$droppedUids" else ""
}

/**
 * Quve: AudioService skips ACTION_AUDIO_BECOMING_NOISY when a loopback policy 'names USAGE_MEDIA' (unplugging earphones doesn't pause, it plays through the speaker);
 * 'excluding the other usages' captures the same sound without naming MEDIA, so the system pauses players as usual. The cost is many criteria; when [excludedUids] don't fit,
 * fall back to 'naming the usages to capture'. [excludedUids] must put the must-exclude uids (this process / this app / target chat app) first: overflow is dropped from the end.
 * [nonCapturedUsages] are the values after this device's AudioAttributes normalization (newer systems merge deprecated notification usages, so a few more uids fit).
 * Added by MicMask: with [includeUids] non-empty only these apps are captured (named usages + uid inclusion), no uid exclusion.
 */
fun planMixRules(excludedUids: IntArray, nonCapturedUsages: List<Int> = NON_CAPTURED_USAGES, includeUids: IntArray = IntArray(0)): MixRulePlan {
    if (includeUids.isNotEmpty()) {
        val cap = MAX_CRITERIA_PER_MIX - CAPTURED_USAGES.size
        val inc = includeUids.distinct()
        return MixRulePlan(false, CAPTURED_USAGES, inc.take(cap), emptyList(), inc.drop(cap))
    }
    val ex = excludedUids.distinct()
    val distinctUsages = nonCapturedUsages.distinct()
    val excludeUsages = distinctUsages.size + ex.size <= MAX_CRITERIA_PER_MIX
    val usages = if (excludeUsages) distinctUsages else CAPTURED_USAGES
    val uidCapacity = MAX_CRITERIA_PER_MIX - usages.size
    return MixRulePlan(excludeUsages, usages, emptyList(), ex.take(uidCapacity), ex.drop(uidCapacity))
}

/** Fallback when the 'exclude usages' rules are rejected by the system: name the usages to capture + the same uid exclusions */
fun planMixRulesInclusive(excludedUids: IntArray): MixRulePlan {
    val ex = excludedUids.distinct()
    val cap = MAX_CRITERIA_PER_MIX - CAPTURED_USAGES.size
    return MixRulePlan(false, CAPTURED_USAGES, emptyList(), ex.take(cap), ex.drop(cap))
}

/** Must-exclude uids first (this process, the real mic recording uid, the MicMask app), then the target chat apps; deduplicated, negatives removed */
fun accExcludeUids(mandatory: List<Int>, targets: List<Int>): IntArray =
    (mandatory + targets).filter { it >= 0 }.distinct().toIntArray()
