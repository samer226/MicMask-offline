/*
 * MicMask — GPL-3.0-or-later
 *
 * Fallback path for creating an AudioRecord inside the shell process.
 *
 * Some Chinese ROMs (known: vivo FuntouchOS/OriginOS) changed the AudioRecord constructor/Builder
 * to require a Context from a real App environment; calling build() directly inside app_process(shell) throws an NPE or fails to initialize.
 * Fallback: create an empty object with the private constructor AudioRecord(long), fill its fields by reflection following the original constructor's steps,
 * and finally call the JNI method native_setup directly, skipping the ROM-modified Java-layer logic.
 *
 * Approach based on (no code copied):
 *  - scrcpy Workarounds.createAudioRecord (Apache-2.0, https://github.com/Genymobile/scrcpy)
 *  - ShizuCallRecorder ShellWorkarounds (GPL-3.0, https://github.com/kitsumed/ShizuCallRecorder)
 * The native_setup signature varies by version (AOSP AudioRecord.java):
 *  - API 30: …, int[] session, String opPackageName, long
 *  - API 31–33: …, int[] session, Parcel attributionSource, long, int maxSharedAudioHistoryMs
 *  - API 34–36: one more int halInputFlags
 *  - API 37: channelMask/channelIndexMask merged into an AudioFormat.ChannelMasks object (not verified on a real device)
 * Rather than hardcoding per SDK, this reads the actual native_setup parameter list on the device and fills it by type, so it still matches (or fails with a clear error) when the ROM has more/fewer parameters.
 */
package com.taocrypt.micmask.inject

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.os.Build
import android.os.Looper
import android.os.Parcel
import java.lang.ref.WeakReference

object ShellAudioRecord {
    /** Recording identity uid: under root (uid 0) it defaults to posing as shell (2000). Recording as uid 0 is treated by the system as system-level priority,
     *  measured on realme/Dimensity: the target app (TT) was muted all the time because of it. Set MICMASK_ROOT_ID=root to keep uid 0 for comparison. */
    @JvmField val REC_UID: Int = android.os.Process.myUid().let { u ->
        if (u == 0 && System.getenv("MICMASK_ROOT_ID") != "root") 2000 else u
    }

    /** System-permission mode (injection service inside the App process): recording is attributed to the App's own package name; null in shell/root processes, which still use com.android.shell */
    @Volatile @JvmField var pkgOverride: String? = null

    /** In-process audio feed (2.1.1-alpha.16) + priv-app host: the real mic is first recorded as privacy-sensitive (not muted by the target app's recording); when muted, the injection service switches back to false and rebuilds */
    @Volatile @JvmField var privacySensitive: Boolean = false

    /** Path taken by the most recent creation: builder / builder-mic / native_setup/apiNN/Np / failure */
    @Volatile var lastPath: String = ""
        private set

    class Result(val rec: AudioRecord?, val path: String, val error: String)

    /**
     * Tries the regular Builder first; on failure (exception or not initialized) or force=true falls back to native_setup.
     * A null rec means both paths failed; error carries the reasons from both.
     */
    @Suppress("MissingPermission")
    fun create(source: Int, sampleRate: Int, bufBytes: Int, ctx: Context?, force: Boolean, log: (Char, String) -> Unit): Result {
        var builderErr = ""
        if (!force) {
            val r = runCatching {
                val fmt = AudioFormat.Builder().setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build()
                val b = AudioRecord.Builder().setAudioSource(source).setAudioFormat(fmt).setBufferSizeInBytes(bufBytes)
                if (Build.VERSION.SDK_INT >= 31 && ctx != null) runCatching { b.setContext(ctx) }
                // VOICE_COMMUNICATION / CAMCORDER are "privacy-sensitive" recordings by default: when two privacy-sensitive recordings coexist the system serves only the most recently started one,
                // so a WeChat/QQ call mutes us as soon as it starts (observed in 2.0.0 Xiaomi Android 16 user logs). Declare it non-privacy-sensitive to allow concurrent recording.
                if (Build.VERSION.SDK_INT >= 30) runCatching { b.setPrivacySensitive(privacySensitive) }
                b.build()
            }
            val rec = r.getOrNull()
            if (rec != null && rec.state == AudioRecord.STATE_INITIALIZED) {
                lastPath = "builder"
                return Result(rec, lastPath, "")
            }
            runCatching { rec?.release() }
            builderErr = r.exceptionOrNull()?.let { "${it.javaClass.simpleName}: ${it.message}" } ?: "state=${rec?.state}"
            log('W', "Regular AudioRecord failed (src=$source): $builderErr, falling back to native_setup")
        } else {
            log('I', "'Compatibility recording' is on, skipping regular AudioRecord and going straight to native_setup")
        }
        return try {
            val (rec, path) = viaNativeSetup(source, sampleRate, bufBytes)
            lastPath = path
            log('I', "AudioRecord fallback succeeded: $path session=${rec.audioSessionId}")
            Result(rec, path, "")
        } catch (t: Throwable) {
            val e = (t as? java.lang.reflect.InvocationTargetException)?.targetException ?: t
            val msg = "${e.javaClass.simpleName}: ${e.message}"
            lastPath = "失败"
            log('E', "native_setup fallback also failed: $msg")
            Result(null, lastPath, listOf(builderErr.takeIf { it.isNotEmpty() }?.let { "builder=$it" }, "native=$msg").filterNotNull().joinToString("; "))
        }
    }

    private fun field(name: String) = AudioRecord::class.java.getDeclaredField(name).apply { isAccessible = true }

    private fun viaNativeSetup(source: Int, sampleRate: Int, bufBytes: Int): Pair<AudioRecord, String> {
        val cls = AudioRecord::class.java
        val rec = cls.getDeclaredConstructor(Long::class.javaPrimitiveType).apply { isAccessible = true }.newInstance(0L)
        field("mRecordingState").setInt(rec, AudioRecord.RECORDSTATE_STOPPED)
        field("mInitializationLooper").set(rec, Looper.myLooper() ?: Looper.getMainLooper())

        val ab = AudioAttributes.Builder()
        AudioAttributes.Builder::class.java.getMethod("setInternalCapturePreset", Int::class.javaPrimitiveType).invoke(ab, source)
        val attrs = ab.build()
        field("mAudioAttributes").set(rec, attrs)

        val encoding = AudioFormat.ENCODING_PCM_16BIT
        val chMask = AudioFormat.CHANNEL_IN_MONO
        cls.getDeclaredMethod("audioParamCheck", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
            .apply { isAccessible = true }.invoke(rec, source, sampleRate, encoding)

        val setup = cls.declaredMethods.filter { it.name == "native_setup" }.maxByOrNull { it.parameterTypes.size }
            ?: throw NoSuchMethodException("native_setup")
        setup.isAccessible = true
        val pt = setup.parameterTypes

        // mChannelMask is a ChannelMasks object from API 37; older versions use an int, plus a separate mChannelCount
        var channelMasksObj: Any? = null
        val cmType = pt.firstOrNull { !it.isPrimitive && it.name.endsWith("ChannelMasks") }
        if (cmType != null) {
            channelMasksObj = cmType.getDeclaredConstructor(Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
                .apply { isAccessible = true }.newInstance(chMask, AudioFormat.CHANNEL_INVALID, AudioFormat.CHANNEL_INVALID)
            runCatching { field("mChannelMask").set(rec, channelMasksObj) }
        } else {
            runCatching { field("mChannelCount").setInt(rec, 1) }
            runCatching { field("mChannelMask").setInt(rec, chMask) }
        }
        cls.getDeclaredMethod("audioBuffSizeCheck", Int::class.javaPrimitiveType).apply { isAccessible = true }.invoke(rec, bufBytes)

        val srArr = intArrayOf(sampleRate)
        val session = intArrayOf(AudioManager.AUDIO_SESSION_ID_GENERATE)
        val fmt = runCatching { rec.audioFormat }.getOrDefault(encoding)
        // ints before session: older versions are channelMask, channelIndexMask, audioFormat, bufSize in order; the ChannelMasks version has only audioFormat, bufSize
        val preInts = ArrayDeque(if (cmType != null) listOf(fmt, bufBytes) else listOf(chMask, 0, fmt, bufBytes))

        var scoped: AutoCloseable? = null
        try {
            val args = arrayOfNulls<Any>(pt.size)
            var intArrays = 0
            for (i in pt.indices) {
                val t = pt[i]
                args[i] = when {
                    i == 0 -> WeakReference(rec)
                    i == 1 -> attrs
                    t == IntArray::class.java -> if (intArrays++ == 0) srArr else session
                    t == Int::class.javaPrimitiveType -> if (intArrays < 2) (preInts.removeFirstOrNull()
                        ?: throw IllegalStateException("native_setup parameters don't match: ${sig(pt)}")) else 0
                    t == Long::class.javaPrimitiveType -> 0L
                    t == String::class.java -> pkgOverride ?: SHELL_PKG
                    t == Parcel::class.java -> {
                        val st = attributionParcelState()
                        scoped = st
                        st.javaClass.getDeclaredMethod("getParcel").apply { isAccessible = true }.invoke(st) as Parcel
                    }
                    t == cmType -> channelMasksObj
                    t == Boolean::class.javaPrimitiveType -> false
                    else -> throw IllegalStateException("native_setup has an unknown parameter type ${t.name}: ${sig(pt)}")
                }
            }
            if (preInts.isNotEmpty()) throw IllegalStateException("native_setup parameters don't match: ${sig(pt)}")
            val r = setup.invoke(rec, *args) as Int
            if (r != AudioRecord.SUCCESS) throw IllegalStateException("native_setup returned $r (${sig(pt)})")
        } finally {
            runCatching { scoped?.close() }
        }
        field("mSampleRate").setInt(rec, srArr[0])
        field("mSessionId").setInt(rec, session[0])
        field("mState").setInt(rec, AudioRecord.STATE_INITIALIZED)
        return rec to "native_setup/api${Build.VERSION.SDK_INT}/${pt.size}p"
    }

    private const val SHELL_PKG = "com.android.shell"

    @android.annotation.SuppressLint("NewApi")
    /** AttributionSource(uid=2000, com.android.shell).asScopedParcelState(); the caller is responsible for close */
    private fun attributionParcelState(): AutoCloseable {
        val src = android.content.AttributionSource.Builder(REC_UID).setPackageName(pkgOverride ?: SHELL_PKG).build()
        return android.content.AttributionSource::class.java.getDeclaredMethod("asScopedParcelState")
            .apply { isAccessible = true }.invoke(src) as AutoCloseable
    }

    private fun sig(pt: Array<Class<*>>) = pt.joinToString(",", "(", ")") { it.simpleName }
}
