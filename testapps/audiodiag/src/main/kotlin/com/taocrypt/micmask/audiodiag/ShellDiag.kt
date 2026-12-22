package com.taocrypt.micmask.audiodiag

import android.content.AttributionSource
import android.content.Context
import android.content.ContextWrapper
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import android.os.Looper
import android.os.Process
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Shell-side diagnostic process (uid 2000), started by the app via Shizuku.newProcess using app_process (the same way as MicMask's auto-started injection process):
 *   CLASSPATH=<apk> app_process -Djava.class.path=<apk> /system/bin --nice-name=micmask-audiodiag \
 *       com.taocrypt.micmask.audiodiag.ShellDiag <target uid> <this app package name> <round label> <this app uid>
 * Results are printed line by line to stdout; the "DESC|id|group｜description" and "RESULT|id|OK/PART/FAIL/TIMEOUT|description" lines are for the app to aggregate.
 *
 * The SH identity, SRVR-style mix, and the hand-built track variants of setSystemUsage / performance mode / compact buffer newly added in audiodiag-2,
 * are inspired by SR-Voiceover-Roulette (https://github.com/assdazz/SR-Voiceover-Roulette--, MIT,
 * Copyright (c) 2026 ChiZhou (迟昼)); the rewritten code is concentrated in SrvrStyle.kt (the file header carries the full MIT license text).
 */
object ShellDiag {
    private val out: (String) -> Unit = { synchronized(this) { println(it); System.out.flush() } }
    /** PKG identity: this package's context + ShellContext (audiodiag-1 / currently used by MicMask) */
    private lateinit var ctxPkg: Context
    /** SH identity: SRVR-style com.android.shell package context + ShellIdentityContext */
    private lateinit var ctxSh: Context
    private var amPkg: AudioManager? = null
    private var amSh: AudioManager? = null
    private var shBaseNote = ""
    private var appUid = -1
    private val logRe = Regex("AudioFlinger|AudioPolicy|APM_|AudioTrack|AudioHardening|audio_hw|AudioSystem|AudioAttributes")

    @JvmStatic
    fun main(args: Array<String>) {
        val targetUid = args.getOrNull(0)?.toIntOrNull() ?: -1
        val pkg = args.getOrNull(1) ?: "com.taocrypt.micmask.audiodiag"
        val label = args.getOrNull(2) ?: "normal"
        appUid = args.getOrNull(3)?.toIntOrNull() ?: -1
        Thread.setDefaultUncaughtExceptionHandler { _, e ->
            out("shell process crashed:\n" + stack(e)); out("RESULT|SHELL-CRASH|FAIL|${oneLine(e)}"); System.exit(3)
        }
        out("== shell process ($label) uid=${Process.myUid()} pid=${Process.myPid()} target uid=$targetUid this app uid=$appUid ==")
        // app_process does not restrict hidden APIs by default; open them up once more to be safe
        runCatching {
            val vm = Class.forName("dalvik.system.VMRuntime")
            val rt = vm.getMethod("getRuntime").invoke(null)
            vm.getMethod("setHiddenApiExemptions", Array<String>::class.java).invoke(rt, arrayOf("L"))
        }
        Looper.prepareMainLooper()
        try {
            val at = Class.forName("android.app.ActivityThread")
            val thread = at.getMethod("systemMain").invoke(null)
            val sys = at.getMethod("getSystemContext").invoke(thread) as Context
            val base = runCatching { sys.createPackageContext(pkg, Context.CONTEXT_INCLUDE_CODE or Context.CONTEXT_IGNORE_SECURITY) }.getOrElse { sys }
            ctxPkg = ShellContext(base)
            val (sh, note) = SrvrStyle.shellIdentityContext(sys)
            ctxSh = sh; shBaseNote = note
            amPkg = newAm(ctxPkg)
            amSh = newAm(ctxSh)
        } catch (t: Throwable) {
            out("cannot get the system Context:\n" + stack(t)); out("RESULT|SHELL-CTX|FAIL|${oneLine(t)}"); System.exit(2)
        }
        Thread({
            try { runAll(targetUid) } catch (t: Throwable) { out("diagnostic thread exception:\n" + stack(t)) }
            out("== shell process ($label) ended ==")
            System.exit(0)
        }, "audiodiag").start()
        Looper.loop()
    }

    private fun newAm(c: Context): AudioManager? =
        runCatching { AudioManager::class.java.getConstructor(Context::class.java).newInstance(c) }
            .getOrElse { c.getSystemService(Context.AUDIO_SERVICE) as? AudioManager }

    private fun ctxOf(id: String) = if (id == "SH") ctxSh else ctxPkg
    private fun amOf(id: String) = if (id == "SH") amSh else amPkg

    // ------------------------------------------------------------------ test item definitions

    private class Fmt(val id: String, val name: String, val sr: Int, val mask: Int, val enc: Int)
    private val F48S = Fmt("48s16", "48k stereo 16bit", 48000, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT)
    private val F48M = Fmt("48m16", "48k mono 16bit", 48000, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
    private val F48IM = Fmt("48mi16", "48k IN_MONO 16bit (input mask for the mix, OUT_MONO for the track)", 48000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
    private val F16M = Fmt("16m16", "16k mono 16bit", 16000, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
    private val F48F = Fmt("48sF", "48k stereo float", 48000, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_FLOAT)

    private val MIX_NAMES = mapOf(
        "UID" to "MIX_ROLE_INJECTOR + RULE_MATCH_UID(target uid)",
        "PRE5" to "MIX_ROLE_INJECTOR + CAPTURE_PRESET(1,5,6,7,9)",
        "TUID" to "setTargetMixType(MIX_TYPE_RECORDERS) + RULE_MATCH_UID(target uid)",
        "TPRE5" to "setTargetMixType(MIX_TYPE_RECORDERS) + CAPTURE_PRESET(1,5,6,7,9)",
        "SRVR" to "SRVR style: MIX_ROLE_INJECTOR + CAPTURE_PRESET(0,1,5,6,7,9,10) + own / app uid excluded",
    )
    private val ID_NAMES = mapOf("PKG" to "PKG identity (this package's context)", "SH" to "SH identity (SRVR style, com.android.shell)")
    private val PATH_NAMES = mapOf(
        "SRC" to "createAudioTrackSource",
        "CTOR" to "hand-built with the AudioTrack constructor (no Context / no performance mode)",
        "BLD" to "hand-built with AudioTrack.Builder (no Context set)",
        "BLDCTX" to "hand-built with AudioTrack.Builder + setContext",
    )

    /**
     * pol = identity used by AudioPolicy.Builder / AudioManager; trk = identity of AudioTrack.Builder.setContext (BLDCTX only);
     * sys = true reflects setSystemUsage / false uses the public setUsage; perf = null leaves it unset; compact = compact buffer, otherwise minBuf
     */
    private class Spec(
        val group: String, val path: String, val pol: String, val trk: String?, val mix: String,
        val sys: Boolean, val perf: Int?, val compact: Boolean, val fmt: Fmt,
    ) {
        val idTok get() = if (path == "BLDCTX" && trk != null && trk != pol) "${pol}x$trk" else pol
        val id: String get() = if (path == "SRC") "SRC-$idTok-$mix-${fmt.id}" else
            "MAN-$idTok-$mix-$path-${if (sys) "SYS" else "USG"}-${perfTok()}-${if (compact) "CB" else "MIN"}-${fmt.id}"
        fun perfTok() = when (perf) { null -> "DEF"; AudioTrack.PERFORMANCE_MODE_LOW_LATENCY -> "LL"; else -> "NO" }
    }

    private fun title(s: Spec): String {
        val idn = if (s.path == "BLDCTX" && s.trk != null && s.trk != s.pol) "policy ${ID_NAMES[s.pol]}, track ${ID_NAMES[s.trk]}" else ID_NAMES[s.pol]!!
        val base = "${PATH_NAMES[s.path]} · $idn · ${MIX_NAMES[s.mix]} · mix format ${s.fmt.name}"
        if (s.path == "SRC") return base
        val usage = if (s.sys) "setSystemUsage(VIRTUAL_SOURCE) (reflection)" else "setUsage(VIRTUAL_SOURCE) (public API)"
        val perf = if (s.path == "CTOR") "" else " · performance mode ${SrvrStyle.perfName(s.perf)}"
        return "$base · $usage$perf · buffer ${if (s.compact) "compact max(minBuf, 2×10ms)" else "minBuf"} · track format from mix.getFormat()"
    }

    private fun specs(): List<Spec> {
        val LL = AudioTrack.PERFORMANCE_MODE_LOW_LATENCY
        val NO = AudioTrack.PERFORMANCE_MODE_NONE
        val l = ArrayList<Spec>()
        // createAudioTrackSource (fallback path): identity × mix, 48k stereo
        for (id in listOf("PKG", "SH")) for (m in listOf("UID", "PRE5", "SRVR")) l += Spec("A system API", "SRC", id, null, m, false, null, false, F48S)
        l += Spec("A system API", "SRC", "PKG", null, "TUID", false, null, false, F48S)
        l += Spec("A system API", "SRC", "PKG", null, "TPRE5", false, null, false, F48S)
        for (f in listOf(F48M, F16M, F48F)) l += Spec("A system API", "SRC", "SH", null, "SRVR", false, null, false, f)
        // G1 SRVR replica: SH identity (policy + track Context), SRVR mix, compact buffer
        for (sys in listOf(true, false)) for (p in listOf(LL, NO)) l += Spec("B SRVR replica", "BLDCTX", "SH", "SH", "SRVR", sys, p, true, F48S)
        // G2 same as above but with the PKG identity
        for (sys in listOf(true, false)) for (p in listOf(LL, NO)) l += Spec("C PKG identity", "BLDCTX", "PKG", "PKG", "SRVR", sys, p, true, F48S)
        // G3 same as above but the mix uses the UID rule (the rule MicMask currently uses)
        for (sys in listOf(true, false)) for (p in listOf(LL, NO)) l += Spec("D UID rule", "BLDCTX", "SH", "SH", "UID", sys, p, true, F48S)
        // G4 crossed identities
        l += Spec("E mixed identities", "BLDCTX", "SH", "PKG", "SRVR", true, LL, true, F48S)
        l += Spec("E mixed identities", "BLDCTX", "PKG", "SH", "SRVR", true, LL, true, F48S)
        // G5 track creation path
        l += Spec("F ways to build the track", "CTOR", "SH", null, "SRVR", true, null, true, F48S)
        l += Spec("F ways to build the track", "CTOR", "SH", null, "SRVR", false, null, true, F48S)
        l += Spec("F ways to build the track", "BLD", "SH", null, "SRVR", true, LL, true, F48S)
        l += Spec("F ways to build the track", "BLD", "SH", null, "SRVR", true, NO, true, F48S)
        // G6 buffer / performance mode
        l += Spec("G buffer/performance", "BLDCTX", "SH", "SH", "SRVR", true, LL, false, F48S)
        l += Spec("G buffer/performance", "BLDCTX", "SH", "SH", "SRVR", true, NO, false, F48S)
        l += Spec("G buffer/performance", "BLDCTX", "SH", "SH", "SRVR", true, null, true, F48S)
        // G7 format
        for (f in listOf(F48M, F48IM, F16M, F48F)) l += Spec("H formats", "BLDCTX", "SH", "SH", "SRVR", true, LL, true, f)
        // G8 the MAN items of audiodiag-1 (PKG identity + UID rule + minBuf + no performance mode), compared against setUsage after fixing usage
        for (p in listOf("CTOR", "BLD", "BLDCTX")) for (sys in listOf(true, false))
            l += Spec("I comparison with old versions", p, "PKG", if (p == "BLDCTX") "PKG" else null, "UID", sys, null, false, F48S)
        return l
    }

    // ------------------------------------------------------------------ overall flow

    private fun runAll(targetUid: Int) {
        shellHeader()
        // 0) usage comparison: build only AudioAttributes and see which of setSystemUsage / setUsage is rejected
        runItem("ATTR-SYS", "0 usage comparison", "AudioAttributes only: setSystemUsage(USAGE_VIRTUAL_SOURCE) by reflection + addTag") {
            val a = SrvrStyle.injectionAttributes("addr=diag-probe", true); Res("OK", SrvrStyle.describeAttrs(a))
        }
        runItem("ATTR-USG", "0 usage comparison", "AudioAttributes only: public setUsage(USAGE_VIRTUAL_SOURCE) + addTag") {
            val a = SrvrStyle.injectionAttributes("addr=diag-probe", false); Res("OK", SrvrStyle.describeAttrs(a))
        }
        // 1) baseline: an ordinary USAGE_MEDIA playback track in the shell
        runItem("S-MEDIA", "1 comparison", "ordinary USAGE_MEDIA AudioTrack from the shell (Builder, no Context set)") { mediaTrack(null) }
        runItem("S-MEDIA-PKG", "1 comparison", "ordinary USAGE_MEDIA AudioTrack from the shell (Builder + setContext(PKG identity))") { mediaTrack(ctxPkg) }
        runItem("S-MEDIA-SH", "1 comparison", "ordinary USAGE_MEDIA AudioTrack from the shell (Builder + setContext(SH identity))") { mediaTrack(ctxSh) }
        // 2) injection track combinations
        for (s in specs()) runItem(s.id, s.group, title(s)) { policyTrack(s, targetUid) }
    }

    private fun shellHeader() {
        out("-- shell environment --")
        out("Build: ${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE}) Android ${Build.VERSION.RELEASE} / SDK ${Build.VERSION.SDK_INT}")
        for (k in listOf("ro.product.model", "ro.product.marketname", "ro.soc.manufacturer", "ro.soc.model", "ro.board.platform",
            "ro.build.version.release", "ro.build.version.sdk", "ro.build.fingerprint", "ro.build.display.id",
            "ro.build.version.ota", "ro.build.version.oplusrom", "ro.build.version.security_patch")) {
            out("  $k = ${sh("getprop $k").joinToString(" ").trim()}")
        }
        out("myAttributionSource(): " + runCatching { AttributionSource::class.java.getMethod("myAttributionSource").invoke(null).toString() }.getOrElse { "not available: ${oneLine(it)}" })
        out("PKG identity AttributionSource: " + runCatching { ctxPkg.attributionSource.toString() }.getOrElse { "not available: ${oneLine(it)}" })
        out("SH identity base: $shBaseNote")
        out("SH identity AttributionSource: " + runCatching { ctxSh.attributionSource.toString() }.getOrElse { "not available: ${oneLine(it)}" })
        out("Permission check (Context.checkPermission, pid/uid = current process, PKG identity):")
        for (p in listOf("MODIFY_AUDIO_ROUTING", "CAPTURE_AUDIO_OUTPUT", "MODIFY_AUDIO_SETTINGS", "RECORD_AUDIO", "MODIFY_PHONE_STATE")) {
            val r = runCatching { ctxPkg.checkPermission("android.permission.$p", Process.myPid(), Process.myUid()) }.getOrDefault(-99)
            out("  $p = ${if (r == 0) "granted" else "not granted($r)"}")
        }
        out("AudioManager: PKG=${amPkg?.javaClass?.name ?: "null"} SH=${amSh?.javaClass?.name ?: "null"}")
        out("AudioAttributes.Builder.setSystemUsage: " + (runCatching { AudioAttributes.Builder::class.java.getMethod("setSystemUsage", Integer.TYPE); "exists" }.getOrElse { "doesn't exist (${oneLine(it)})" }))
        out("AudioMixingRule.Builder.excludeMixRule: " + (runCatching { Class.forName("android.media.audiopolicy.AudioMixingRule\$Builder").getMethod("excludeMixRule", Integer.TYPE, Any::class.java); "exists" }.getOrElse { "doesn't exist (${oneLine(it)})" }))
        out("-- audio hardening related --")
        out("hardening in cmd audio help:")
        sh("cmd audio help 2>&1 | grep -i -E 'harden' | head -n 10").ifEmpty { listOf("(no match)") }.forEach { out("  $it") }
        out("hardening in dumpsys audio:")
        sh("dumpsys audio 2>&1 | grep -i -E 'harden' | head -n 30").ifEmpty { listOf("(no match)") }.forEach { out("  $it") }
    }

    // ------------------------------------------------------------------ single item execution

    private class Fail(msg: String, cause: Throwable? = null) : Exception(msg, cause)
    private class Res(val status: String, val text: String)

    /** Each item runs in its own thread; if there is no reply in 15 s it is recorded as a timeout and we move on (prevents one stuck binder call from hanging the whole diagnosis) */
    private fun runItem(id: String, group: String, title: String, body: (MutableList<String>) -> Res) {
        out("")
        out("DESC|$id|$group｜$title")
        out("### [$id] $title")
        val start = logTime()
        val lines = java.util.Collections.synchronizedList(ArrayList<String>())
        var result: Res? = null
        var err: Throwable? = null
        val t = Thread({
            tl.set(lines)
            try { result = body(lines) } catch (e: Throwable) { err = unwrap(e) }
        }, "item-$id")
        t.isDaemon = true
        t.start(); t.join(15_000)
        synchronized(lines) { lines.forEach { out("  $it") } }
        when {
            t.isAlive -> {
                out("  result: timeout (no return in 15 s, thread still stuck)")
                out("RESULT|$id|TIMEOUT|no return in 15 s")
                dumpLogcat(start)
            }
            err != null -> {
                val e = err!!
                out("  result: failed")
                out("  full exception:")
                stack(e).lines().forEach { out("    $it") }
                out("RESULT|$id|FAIL|${oneLine(e)}")
                dumpLogcat(start)
            }
            else -> {
                val r = result!!
                out("  result: ${if (r.status == "OK") "success" else "partial success"}｜${r.text}")
                out("RESULT|$id|${r.status}|${r.text.replace('|', '/')}")
                if (r.status != "OK") dumpLogcat(start)
            }
        }
    }

    // ------------------------------------------------------------------ test bodies

    private fun mediaTrack(c: Context?): Res {
        val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
        val fmt = AudioFormat.Builder().setSampleRate(48000).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build()
        val b = AudioTrack.Builder().setAudioAttributes(attrs).setAudioFormat(fmt).setTransferMode(AudioTrack.MODE_STREAM)
            .setBufferSizeInBytes(AudioTrack.getMinBufferSize(48000, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT).coerceAtLeast(3840))
        if (c != null) setContext(b, c)
        return exercise(b.build(), AudioFormat.ENCODING_PCM_16BIT, 2)
    }

    /** Build rule → build mix (LOOP_BACK) → register the policy with the pol identity → build the injection track per path → play / write 20 ms of silence → release → unregister the policy */
    private fun policyTrack(s: Spec, targetUid: Int): Res {
        val I = Integer.TYPE
        val ruleCls = Class.forName("android.media.audiopolicy.AudioMixingRule")
        val ruleB = Class.forName("android.media.audiopolicy.AudioMixingRule\$Builder")
        val mixCls = Class.forName("android.media.audiopolicy.AudioMix")
        val mixB = Class.forName("android.media.audiopolicy.AudioMix\$Builder")
        val polCls = Class.forName("android.media.audiopolicy.AudioPolicy")
        val polB = Class.forName("android.media.audiopolicy.AudioPolicy\$Builder")
        val log = currentLines()

        // ---- rule
        val rb = ruleB.getConstructor().newInstance()
        val addMixRule = ruleB.getMethod("addMixRule", I, Any::class.java)
        if (s.mix.startsWith("T")) {
            val m = runCatching { ruleB.getMethod("setTargetMixType", I) }.getOrNull()
                ?: runCatching { ruleB.getDeclaredMethod("setTargetMixType", I).also { it.isAccessible = true } }.getOrNull()
                ?: throw Fail("AudioMixingRule.Builder has no setTargetMixType method on this system")
            m.invoke(rb, mixCls.getField("MIX_TYPE_RECORDERS").getInt(null))
        } else {
            ruleB.getMethod("setTargetMixRole", I).invoke(rb, ruleCls.getField("MIX_ROLE_INJECTOR").getInt(null))
        }
        var exclNote: String? = null
        when (s.mix) {
            "UID", "TUID" -> {
                if (targetUid < 0) throw Fail("no target uid")
                addMixRule.invoke(rb, ruleCls.getField("RULE_MATCH_UID").getInt(null), Integer.valueOf(targetUid))
            }
            else -> {
                val preset = ruleCls.getField("RULE_MATCH_ATTRIBUTE_CAPTURE_PRESET").getInt(null)
                val presets = if (s.mix == "SRVR") SrvrStyle.CAPTURE_PRESETS else intArrayOf(1, 5, 6, 7, 9)
                val skipped = ArrayList<Int>()
                for (p in presets) {
                    val r = runCatching {
                        val b = AudioAttributes.Builder()
                        AudioAttributes.Builder::class.java.getMethod("setCapturePreset", I).invoke(b, p)
                        addMixRule.invoke(rb, preset, b.build())
                    }
                    if (r.isFailure) skipped += p
                }
                if (skipped.isNotEmpty()) log.add("these CAPTURE_PRESET values can't be added to the rule, skipped: $skipped")
                if (s.mix == "SRVR") {
                    val uids = listOf(Process.myUid(), appUid).filter { it > 0 }.distinct()
                    exclNote = SrvrStyle.applyUidExclusion(ruleB, rb, ruleCls, uids)
                    log.add("excluding uids: $exclNote")
                }
            }
        }
        val rule = ruleB.getMethod("build").invoke(rb)

        // ---- mix
        val fmt = AudioFormat.Builder().setSampleRate(s.fmt.sr).setChannelMask(s.fmt.mask).setEncoding(s.fmt.enc).build()
        val mb = mixB.getConstructor(ruleCls).newInstance(rule)
        mixB.getMethod("setFormat", AudioFormat::class.java).invoke(mb, fmt)
        mixB.getMethod("setRouteFlags", I).invoke(mb, mixCls.getField("ROUTE_FLAG_LOOP_BACK").getInt(null))
        val mix = mixB.getMethod("build").invoke(mb)
        val mixType = runCatching { mixCls.getMethod("getMixType").invoke(mix) }.getOrNull()
        val mixRole = runCatching { ruleCls.getMethod("getTargetMixRole").invoke(mixCls.getMethod("getRule").invoke(mix)) }.getOrNull()
        val mixFmt = runCatching { mixCls.getMethod("getFormat").invoke(mix) as AudioFormat? }.getOrNull() ?: fmt
        log.add("mix: mixType=$mixType targetMixRole=$mixRole getFormat()=$mixFmt")

        // ---- policy (pol identity)
        val pctx = ctxOf(s.pol)
        val pb = polB.getConstructor(Context::class.java).newInstance(pctx)
        polB.getMethod("addMix", mixCls).invoke(pb, mix)
        runCatching { polB.getMethod("setLooper", Looper::class.java).invoke(pb, Looper.getMainLooper()) }
        val pol = polB.getMethod("build").invoke(pb)
        val amgr = amOf(s.pol) ?: throw Fail("AudioManager (${s.pol}) not available")
        val rc = AudioManager::class.java.getMethod("registerAudioPolicy", polCls).invoke(amgr, pol) as Int
        log.add("registerAudioPolicy (${s.pol} identity) = $rc")
        if (rc != 0) throw Fail("registerAudioPolicy returned $rc")
        try {
            val reg = runCatching { mixCls.getMethod("getRegistration").invoke(mix) as String? }.getOrNull()
            log.add("mix registration = $reg")
            val (track, ch, enc) = when (s.path) {
                "SRC" -> {
                    val t = polCls.getMethod("createAudioTrackSource", mixCls).invoke(pol, mix) as AudioTrack?
                        ?: throw Fail("createAudioTrackSource returned null (policy not ready or permission check failed, see logcat)")
                    Triple(t, if (s.fmt.mask == AudioFormat.CHANNEL_OUT_STEREO) 2 else 1, s.fmt.enc)
                }
                else -> {
                    if (reg.isNullOrEmpty()) throw Fail("can't get the mix registration, can't build by hand")
                    val attrs = try { SrvrStyle.injectionAttributes(reg, s.sys) } catch (e: Throwable) {
                        val u = unwrap(e)
                        throw Fail("building AudioAttributes failed (${if (s.sys) "setSystemUsage by reflection" else "public setUsage"} refused): ${u.javaClass.name}: ${u.message}", u)
                    }
                    val tf = SrvrStyle.trackFormatFromMix(mixFmt)
                    val minBuf = AudioTrack.getMinBufferSize(tf.sampleRate, tf.channelMask, tf.encoding)
                    val buf = if (s.compact) SrvrStyle.compactBuffer(tf, minBuf) else if (minBuf > 0) minBuf else 3840
                    log.add("attrs: ${SrvrStyle.describeAttrs(attrs)}")
                    log.add("track format=$tf minBuf=$minBuf actual buffer=$buf performance mode=${if (s.path == "CTOR") "(can't be set in the constructor)" else SrvrStyle.perfName(s.perf)}")
                    val t = if (s.path == "CTOR") {
                        @Suppress("DEPRECATION")
                        AudioTrack(attrs, tf, buf, AudioTrack.MODE_STREAM, AudioManager.AUDIO_SESSION_ID_GENERATE)
                    } else {
                        val b = AudioTrack.Builder().setAudioAttributes(attrs).setAudioFormat(tf)
                            .setBufferSizeInBytes(buf).setTransferMode(AudioTrack.MODE_STREAM)
                        if (s.perf != null) b.setPerformanceMode(s.perf)
                        if (s.path == "BLDCTX") setContext(b, ctxOf(s.trk ?: s.pol))
                        b.build()
                    }
                    Triple(t, if (tf.channelMask == AudioFormat.CHANNEL_OUT_STEREO) 2 else 1, tf.encoding)
                }
            }
            val r = exercise(track, enc, ch)
            return if (exclNote != null && !exclNote.contains("succeeded")) Res(r.status, r.text + " (uid not excluded)") else r
        } finally {
            runCatching { AudioManager::class.java.getMethod("unregisterAudioPolicy", polCls).invoke(amgr, pol) }
                .onFailure { log.add("unregisterAudioPolicy failed: ${oneLine(it)}") }
        }
    }

    /**
     * Records the track state; if initialized, play + write 20 ms of silence, record playState / write return value / routing, then release.
     * OK = initialization succeeded and write returned >0 and playState=PLAYING; initialization succeeded but write/playback abnormal is recorded as PART.
     */
    private fun exercise(t: AudioTrack, enc: Int, ch: Int): Res {
        val log = currentLines()
        try {
            val st = t.state
            log.add("track state=$st (${if (st == AudioTrack.STATE_INITIALIZED) "INITIALIZED" else "not initialized"}) sr=${t.sampleRate} ch=${t.channelCount} session=${t.audioSessionId} buf=${runCatching { t.bufferSizeInFrames }.getOrNull()} perf=${runCatching { SrvrStyle.perfName(t.performanceMode) }.getOrNull()}")
            runCatching { log.add("track attrs: ${SrvrStyle.describeAttrs(t.audioAttributes)}") }
            if (st != AudioTrack.STATE_INITIALIZED) throw Fail("AudioTrack state=$st, not initialized")
            t.play()
            val frames = t.sampleRate / 50
            val w = if (enc == AudioFormat.ENCODING_PCM_FLOAT) t.write(FloatArray(frames * ch), 0, frames * ch, AudioTrack.WRITE_BLOCKING)
                    else t.write(ShortArray(frames * ch), 0, frames * ch)
            Thread.sleep(60)
            val ps = t.playState
            val dev = runCatching { t.routedDevice?.let { "${it.type}/${it.productName}" } }.getOrNull()
            log.add("after play playState=$ps write(20ms, expected ${frames * ch})=$w routed=$dev underruns=${runCatching { t.underrunCount }.getOrNull()}")
            runCatching { t.stop() }
            val text = "state=$st playState=$ps write=$w/${frames * ch}"
            return if (w > 0 && ps == AudioTrack.PLAYSTATE_PLAYING) Res("OK", text) else Res("PART", "initialized, but writing/playing failed: $text")
        } finally {
            runCatching { t.release() }
        }
    }

    private fun setContext(b: AudioTrack.Builder, c: Context) {
        val m = runCatching { AudioTrack.Builder::class.java.getMethod("setContext", Context::class.java) }.getOrNull()
            ?: throw Fail("AudioTrack.Builder has no setContext on this system (only API 34+)")
        m.invoke(b, c)
    }

    // Extra lines of the current test item (one thread per item, passed via ThreadLocal)
    private val tl = ThreadLocal<MutableList<String>>()
    private fun currentLines(): MutableList<String> = tl.get() ?: ArrayList<String>().also { tl.set(it) }

    // ------------------------------------------------------------------ logcat / shell tools

    private fun logTime(): String = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US).format(Date(System.currentTimeMillis() - 500))

    /** Relevant logcat lines after this item started; if none in the time window, fall back to the last 30 relevant log lines */
    private fun dumpLogcat(start: String) {
        Thread.sleep(300)
        val all = sh("logcat -d -v threadtime -t 2000").filter { logRe.containsMatchIn(it) }
        val win = all.filter { it.length >= 18 && it.substring(0, 18) >= start }
        val pick = if (win.isNotEmpty()) win.takeLast(80) else all.takeLast(30)
        out("  relevant logcat (${if (win.isNotEmpty()) "${win.size} lines since this item started, showing the last ${pick.size}" else "no match in this item's time window, showing the latest ${pick.size}"}):")
        if (pick.isEmpty()) out("    (no matching lines; if all empty, logcat may be unreadable)")
        pick.forEach { out("    $it") }
    }

    private fun sh(cmd: String): List<String> = runCatching {
        val p = ProcessBuilder("sh", "-c", cmd).redirectErrorStream(true).start()
        val r = p.inputStream.bufferedReader().readLines(); p.waitFor(); r
    }.getOrElse { listOf("($cmd failed: ${oneLine(it)})") }

    private fun unwrap(e: Throwable): Throwable =
        if (e is java.lang.reflect.InvocationTargetException && e.targetException != null) unwrap(e.targetException) else e

    private fun stack(e: Throwable): String {
        val sw = java.io.StringWriter(); e.printStackTrace(java.io.PrintWriter(sw)); return sw.toString().trimEnd()
    }

    private fun oneLine(e: Throwable): String = "${e.javaClass.name}: ${e.message ?: ""}".replace('\n', ' ').replace('|', '/')

    /** The package name is disguised as com.android.shell to match uid 2000 (same as MicMask InjectorService.ShellContext) */
    private class ShellContext(base: Context) : ContextWrapper(base) {
        private val isShell = Process.myUid() == 2000
        override fun getPackageName(): String = if (isShell) "com.android.shell" else super.getPackageName()
        override fun getOpPackageName(): String = if (isShell) "com.android.shell" else super.getOpPackageName()
        override fun getAttributionSource(): AttributionSource {
            if (!isShell || Build.VERSION.SDK_INT < 31) return super.getAttributionSource()
            return AttributionSource.Builder(Process.myUid()).setPackageName("com.android.shell").build()
        }
        override fun getApplicationContext(): Context = this
    }
}
