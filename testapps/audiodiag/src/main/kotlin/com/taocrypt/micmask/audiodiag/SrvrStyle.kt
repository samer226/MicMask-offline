/*
 * The ideas and part of the code of this file are adapted from the SR-Voiceover-Roulette (SRVR) project:
 *   https://github.com/assdazz/SR-Voiceover-Roulette--
 *   app/src/main/java/com/srvr/mobile/ShizukuVirtualMicService.java
 *   (resolvePrivilegedContext, ShellIdentityContext, registerInjectorPolicy / applyUidExclusion,
 *     createManualInjectionTrack; originally Java, here rewritten in Kotlin and split into parameterizable diagnostic variants)
 *
 * The original project's license is as follows (MIT):
 *
 * MIT License
 *
 * Copyright (c) 2026 ChiZhou (迟昼)
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
 */
package com.taocrypt.micmask.audiodiag

import android.content.AttributionSource
import android.content.Context
import android.content.ContextWrapper
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.Build
import android.os.Process

/** SRVR-style identity, rule and hand-built track tools */
object SrvrStyle {
    const val USAGE_VIRTUAL_SOURCE = 15

    /** SRVR's CAPTURE_PRESET list */
    val CAPTURE_PRESETS = intArrayOf(
        MediaRecorder.AudioSource.DEFAULT,
        MediaRecorder.AudioSource.MIC,
        MediaRecorder.AudioSource.CAMCORDER,
        MediaRecorder.AudioSource.VOICE_RECOGNITION,
        MediaRecorder.AudioSource.VOICE_COMMUNICATION,
        MediaRecorder.AudioSource.UNPROCESSED,
        MediaRecorder.AudioSource.VOICE_PERFORMANCE,
    )

    /**
     * SRVR resolvePrivilegedContext: use systemContext.createPackageContext("com.android.shell", CONTEXT_IGNORE_SECURITY)
     * as the base (fall back to systemContext on failure), wrapped by a [ShellIdentityContext].
     * Returns (context, base description).
     */
    fun shellIdentityContext(sys: Context): Pair<Context, String> {
        val base = runCatching { sys.createPackageContext("com.android.shell", Context.CONTEXT_IGNORE_SECURITY) }
        val note = base.fold({ "createPackageContext(com.android.shell) succeeded" }, { "createPackageContext(com.android.shell) failed, falling back to systemContext: ${it.javaClass.simpleName}: ${it.message}" })
        return ShellIdentityContext(base.getOrElse { sys }, Process.myUid(), "com.android.shell") to note
    }

    /** SRVR ShellIdentityContext: AttributionSource.Builder(uid).setPackageName(shell), and on API 34+ also setPid(myPid) */
    class ShellIdentityContext(base: Context, private val uid: Int, private val shellPkg: String) : ContextWrapper(base) {
        override fun getPackageName(): String = shellPkg
        override fun getOpPackageName(): String = shellPkg
        override fun getAttributionSource(): AttributionSource {
            if (Build.VERSION.SDK_INT < 31) return super.getAttributionSource()
            val b = AttributionSource.Builder(uid).setPackageName(shellPkg)
            if (Build.VERSION.SDK_INT >= 34) {
                // call via reflection to avoid visibility inconsistencies across different SDK stubs
                runCatching { AttributionSource.Builder::class.java.getMethod("setPid", Integer.TYPE).invoke(b, Process.myPid()) }
            }
            return b.build()
        }
        override fun getApplicationContext(): Context = this
    }

    /**
     * SRVR applyUidExclusion: prefer excludeMixRule(RULE_MATCH_UID, uid), otherwise addMixRule(RULE_EXCLUDE_UID, uid).
     * Returns a description text (success / fallback / failure) and never throws (consistent with SRVR: continue even if exclusion fails).
     */
    fun applyUidExclusion(ruleB: Class<*>, rb: Any, ruleCls: Class<*>, uids: List<Int>): String {
        val I = Integer.TYPE
        val matchUid = runCatching { ruleCls.getField("RULE_MATCH_UID").getInt(null) }.getOrDefault(0x4)
        val excludeUid = runCatching { ruleCls.getField("RULE_EXCLUDE_UID").getInt(null) }.getOrDefault(0x8004)
        val ex = runCatching { ruleB.getMethod("excludeMixRule", I, Any::class.java) }.getOrNull()
        if (ex != null) {
            val r = runCatching { uids.forEach { ex.invoke(rb, matchUid, Integer.valueOf(it)) } }
            if (r.isSuccess) return "excludeMixRule(RULE_MATCH_UID, $uids) succeeded"
            val e1 = r.exceptionOrNull()!!.let { (it as? java.lang.reflect.InvocationTargetException)?.targetException ?: it }
            // keep trying the fallback
            val add = runCatching { ruleB.getMethod("addMixRule", I, Any::class.java) }.getOrNull()
                ?: return "excludeMixRule failed (${e1.javaClass.simpleName}: ${e1.message}) and there is no addMixRule, not excluded"
            val r2 = runCatching { uids.forEach { add.invoke(rb, excludeUid, Integer.valueOf(it)) } }
            return if (r2.isSuccess) "excludeMixRule failed (${e1.javaClass.simpleName}: ${e1.message}), addMixRule(RULE_EXCLUDE_UID, $uids) used instead, succeeded"
            else "excludeMixRule and addMixRule(RULE_EXCLUDE_UID) both failed, not excluded: ${r2.exceptionOrNull()}"
        }
        val add = runCatching { ruleB.getMethod("addMixRule", I, Any::class.java) }.getOrNull() ?: return "no excludeMixRule / addMixRule, not excluded"
        val r2 = runCatching { uids.forEach { add.invoke(rb, excludeUid, Integer.valueOf(it)) } }
        return if (r2.isSuccess) "no excludeMixRule, addMixRule(RULE_EXCLUDE_UID, $uids) succeeded"
        else "addMixRule(RULE_EXCLUDE_UID) failed, not excluded: ${r2.exceptionOrNull()}"
    }

    /** SRVR normalizeOutChannelMask: turn masks such as the mix's IN_MONO into the OUT mask usable by the playback side */
    fun normalizeOutMask(mask: Int): Int = when (mask) {
        AudioFormat.CHANNEL_IN_MONO -> AudioFormat.CHANNEL_OUT_MONO
        AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.CHANNEL_OUT_MONO -> mask
        else -> AudioFormat.CHANNEL_OUT_STEREO
    }

    /** Derive the playback-side format from mix.getFormat() (same as SRVR: fall back to PCM16/48k when encoding/sample rate is missing) */
    fun trackFormatFromMix(mixFmt: AudioFormat): AudioFormat = AudioFormat.Builder()
        .setEncoding(if (mixFmt.encoding != 0) mixFmt.encoding else AudioFormat.ENCODING_PCM_16BIT)
        .setSampleRate(if (mixFmt.sampleRate > 0) mixFmt.sampleRate else 48000)
        .setChannelMask(normalizeOutMask(mixFmt.channelMask))
        .build()

    /** Compact buffer: max(minBuf, 2×10ms of frames) (the size SRVR uses to reduce r_submix start-up latency) */
    fun compactBuffer(f: AudioFormat, minBuf: Int): Int {
        val ch = if (f.channelMask == AudioFormat.CHANNEL_OUT_STEREO) 2 else 1
        val bps = when (f.encoding) { AudioFormat.ENCODING_PCM_FLOAT -> 4; AudioFormat.ENCODING_PCM_8BIT -> 1; else -> 2 }
        val frame10ms = f.sampleRate / 100 * ch * bps
        return maxOf(minBuf, frame10ms * 2)
    }

    /**
     * AudioAttributes of the injection track: usage = USAGE_VIRTUAL_SOURCE, tag = "addr=<mix registration>".
     * system=true reflects setSystemUsage (SRVR's sysUsage branch), otherwise uses the public setUsage.
     * Exceptions thrown are rethrown as is, for the caller to record.
     */
    fun injectionAttributes(reg: String, system: Boolean): AudioAttributes {
        val ab = AudioAttributes.Builder()
        if (system) {
            val m = runCatching { AudioAttributes.Builder::class.java.getMethod("setSystemUsage", Integer.TYPE) }.getOrNull()
                ?: runCatching { AudioAttributes.Builder::class.java.getDeclaredMethod("setSystemUsage", Integer.TYPE).also { it.isAccessible = true } }.getOrNull()
                ?: throw IllegalStateException("AudioAttributes.Builder has no setSystemUsage on this system")
            m.invoke(ab, USAGE_VIRTUAL_SOURCE)
        } else {
            ab.setUsage(USAGE_VIRTUAL_SOURCE)
        }
        AudioAttributes.Builder::class.java.getMethod("addTag", String::class.java)
            .invoke(ab, if (reg.startsWith("addr=")) reg else "addr=$reg")
        return ab.build()
    }

    /** Read usage / systemUsage of AudioAttributes, for comparison in reports */
    fun describeAttrs(a: AudioAttributes): String {
        val sys = runCatching { AudioAttributes::class.java.getMethod("getSystemUsage").invoke(a) }.getOrElse { "?" }
        val tags = runCatching { AudioAttributes::class.java.getMethod("getTags").invoke(a) }.getOrElse { "?" }
        return "usage=${a.usage} systemUsage=$sys tags=$tags"
    }

    fun perfName(p: Int?): String = when (p) {
        null -> "not set"
        AudioTrack.PERFORMANCE_MODE_LOW_LATENCY -> "LOW_LATENCY"
        AudioTrack.PERFORMANCE_MODE_NONE -> "NONE"
        AudioTrack.PERFORMANCE_MODE_POWER_SAVING -> "POWER_SAVING"
        else -> "$p"
    }
}
