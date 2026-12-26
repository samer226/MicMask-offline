package com.taocrypt.micmask.inject

import android.media.audiofx.AudioEffect
import java.util.UUID

/**
 * test19 experiment 'turn off system noise reduction / echo cancellation of the other side's recording': in the injected process (shell), create AudioEffect handles of AEC / NS / AGC
 * for the recording session of the target recording app (built with high priority through reflection, falling back to AcousticEchoCanceler.create etc. on failure), and setEnabled(false) once control is obtained.
 * When control is taken back / the effect is turned on again, retry from the listener (at most [MAX_RETRY] times per effect). Release when the switch is turned off, voice changing stops, the session ends or the injected process cleans up
 * (releasing hands control back, the original system / app settings are restored, nothing is left behind). Noise reduction done by the app inside its own process cannot be turned off.
 * All calls run on the thread given at construction (the caller of [sync] / [releaseAll], which needs a Looper to receive effect callbacks), exceptions are only logged.
 */
class PreprocOff(private val log: (Char, String) -> Unit) {
    companion object {
        const val MAX_RETRY = 5
        private val TYPE_NULL = UUID.fromString("ec7178ec-e5e1-4432-a3f4-4657e6795210")
        val KINDS = listOf("AEC", "NS", "AGC")
    }
    private class H(val kind: String, val fx: AudioEffect, var retries: Int = 0)
    private val held = LinkedHashMap<Int, MutableList<H>>()

    private fun typeOf(kind: String): UUID = when (kind) { "AEC" -> AudioEffect.EFFECT_TYPE_AEC; "NS" -> AudioEffect.EFFECT_TYPE_NS; else -> AudioEffect.EFFECT_TYPE_AGC }

    /** High-priority handle: hidden constructor AudioEffect(type, uuid, priority, session); otherwise the public create(session) (default priority) */
    private fun create(kind: String, session: Int): Pair<AudioEffect?, String> {
        val viaReflect = runCatching {
            val c = AudioEffect::class.java.getDeclaredConstructor(UUID::class.java, UUID::class.java, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
            c.isAccessible = true
            c.newInstance(typeOf(kind), TYPE_NULL, Int.MAX_VALUE, session) as AudioEffect
        }
        viaReflect.getOrNull()?.let { return it to "high priority" }
        val e1 = viaReflect.exceptionOrNull()?.let { (it.cause ?: it).javaClass.simpleName + ":" + (it.cause ?: it).message }
        val pub = runCatching {
            when (kind) {
                "AEC" -> android.media.audiofx.AcousticEchoCanceler.create(session)
                "NS" -> android.media.audiofx.NoiseSuppressor.create(session)
                else -> android.media.audiofx.AutomaticGainControl.create(session)
            }
        }
        return pub.getOrNull() to "default priority (high priority failed: $e1)${pub.exceptionOrNull()?.let { "; public interface failed too: ${it.message}" } ?: ""}"
    }

    /**
     * Make the held handles match the current target session: [on] false → release all; new session → create for [kinds] (those seen attached in dumpsys, empty = try all three) and turn them off;
     * ended session → release. [label] is for logs (session → package name).
     */
    fun sync(on: Boolean, sessions: Map<Int, String>, kinds: Map<Int, Set<String>>) {
        if (!on) { releaseAll("switched off or not capturing a backing track"); return }
        for (s in held.keys.toList()) if (s !in sessions) release(s, "recording session ended")
        for ((s, pkg) in sessions) {
            if (s <= 0 || s in held) continue
            val ks = kinds[s]?.filter { it in KINDS }?.ifEmpty { null } ?: KINDS
            val list = ArrayList<H>()
            for (k in ks) runCatching {
                val (fx, how) = create(k, s)
                if (fx == null) { log('W', "System preprocessing off: $pkg session=$s $k could not be created ($how)"); return@runCatching }
                val h = H(k, fx)
                val was = runCatching { fx.enabled }.getOrNull()
                val ctl = runCatching { fx.hasControl() }.getOrDefault(false)
                val r = if (ctl) runCatching { fx.setEnabled(false) }.getOrElse { -999 } else null
                val now = runCatching { fx.enabled }.getOrNull()
                log('I', "System preprocessing off: $pkg session=$s $k created ($how) hasControl=$ctl enabled before=$was after=$now${if (r != null && r != 0) " setEnabled returned $r" else ""}")
                runCatching {
                    fx.setControlStatusListener { e, granted ->
                        if (granted && h.retries < MAX_RETRY) { h.retries++; val rr = runCatching { e.setEnabled(false) }.getOrElse { -999 }; log('I', "System preprocessing off: $pkg session=$s $k control regained, switching off again (try ${h.retries}, returned $rr)") }
                        else if (!granted) log('W', "System preprocessing off: $pkg session=$s $k control was taken away")
                    }
                    fx.setEnableStatusListener { e, en ->
                        if (en && h.retries < MAX_RETRY && runCatching { e.hasControl() }.getOrDefault(false)) { h.retries++; val rr = runCatching { e.setEnabled(false) }.getOrElse { -999 }; log('I', "System preprocessing off: $pkg session=$s $k was switched on again, switching off (try ${h.retries}, returned $rr)") }
                    }
                }
                list += h
            }.onFailure { log('W', "System preprocessing off: $pkg session=$s $k failed: ${it.message}") }
            held[s] = list
        }
    }

    private fun release(s: Int, why: String) {
        val l = held.remove(s) ?: return
        for (h in l) runCatching { h.fx.release() }
        if (l.isNotEmpty()) log('I', "System preprocessing off: released ${l.joinToString("/") { it.kind }} of session=$s ($why), control handed back")
    }

    fun releaseAll(why: String) { for (s in held.keys.toList()) release(s, why) }
    val holding: Boolean get() = held.isNotEmpty()
}
