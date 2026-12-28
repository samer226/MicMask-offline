package com.taocrypt.micmask

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewModelScope
import com.taocrypt.micmask.PhoneTest.Result
import com.taocrypt.micmask.PhoneTest.Verdict
import com.taocrypt.micmask.inject.MicInjector
import com.taocrypt.micmask.inject.VoicePreset
import com.taocrypt.micmask.inject.VoicePresets
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Runs the steps of [PhoneTest] with what the app already does. Recordings stay in memory and go when the page closes */
class PhoneTestRun(private val vm: MainViewModel) {
    private val ctx: Context = vm.getApplication()
    private val store = ctx.getSharedPreferences("phonetest", 0)

    var done by mutableStateOf(PhoneTest.decode(store.getString("done", "").orEmpty())); private set
    var running by mutableStateOf<String?>(null); private set
    var now by mutableStateOf(""); private set
    var progress by mutableStateOf(0f); private set
    var heard by mutableStateOf<ShortArray?>(null); private set
    var heardOf by mutableStateOf(""); private set
    var asking by mutableStateOf(false); private set
    private var track: AudioTrack? = null

    fun set(id: String, r: Result) { done = done + (id to r); store.edit().putString("done", PhoneTest.encode(done)).apply() }
    fun skip(id: String) = set(id, skipped("skipped"))
    fun restart() { stop(); close(); done = emptyMap(); store.edit().clear().apply() }
    fun answer(yes: Int) { done[heardOf]?.let { set(heardOf, PhoneTest.heard(it, yes)) }; asking = false }

    fun start(id: String) {
        if (running != null) return
        close(); running = id; progress = 0f; now = ""
        val before = job
        job = vm.viewModelScope.launch {
            try {
                before?.join(); restoring?.join()   // or the settings of the last test would be taken for the user's own
                val own = vm.testSnapshot()
                try {
                    set(id, step(id))
                    if (heard != null) play()
                } catch (e: CancellationException) { throw e
                } catch (e: Exception) { L.e("Phone test step $id failed", e); set(id, fail("error"))
                } finally { restoring = vm.testRestore(own) }
            } finally { running = null }
        }
    }

    fun stop() { if (running != null) job?.cancel() }

    fun play() {
        val x = heard ?: return
        silence()
        runCatching {
            track = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
                .setAudioFormat(AudioFormat.Builder().setSampleRate(SR).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(x.size * 2).build()
                .also { it.write(x, 0, x.size); it.play() }
        }.onFailure { L.w("Phone test playback failed: ${it.javaClass.simpleName}") }
    }

    private fun silence() { runCatching { track?.release() }; track = null }

    /** The page is gone: no sound, no recording kept */
    fun close() { silence(); heard = null; asking = false }

    fun report(): String {
        val errors = L.entries().filter { it.level == 'E' }
        return PhoneTest.report(vm.testDevice(), done, errors.takeLast(100).map { it.msg }, errors.size)
    }

    // ------------------------------------------------------------ steps

    private fun fail(code: String) = Result(Verdict.FAIL, code)
    private fun skipped(code: String) = Result(Verdict.SKIPPED, code)

    private suspend fun step(id: String): Result = if (id != "prep" && inUse()) skipped("inUse") else when (id) {
        "prep" -> prep()
        "inject" -> injection()
        "basic" -> live(1)
        "ai" -> if (!vm.aiModelReady()) skipped("noVoice") else live(0)
        "card" -> live(2)
        "speech" -> speech()
        "sound" -> sound()
        "mute" -> mute()
        else -> skipped("skipped")
    }

    /** A step stops the voice changer for a while, so never while someone may be listening */
    private suspend fun inUse() = ctx.getSystemService(AudioManager::class.java).mode != AudioManager.MODE_NORMAL ||
        MicInjector.liveOn && (status()["recs"]?.toIntOrNull() ?: 0) > 0

    private fun prep(): Result {
        val mem = android.app.ActivityManager.MemoryInfo().also { ctx.getSystemService(android.app.ActivityManager::class.java).getMemoryInfo(it) }
        val free = mem.availMem / 1_000_000f
        val ready = !vm.speakerMode(); val mic = vm.hasMicPermission(); val battery = vm.batteryWhitelisted()
        val code = when { !mic -> "noMic"; !ready -> "notReady"; MicInjector.muted -> "muted"; !battery -> "battery"; free < 800f -> "memory"; else -> "good" }
        fun b(v: Boolean) = if (v) 1f else 0f
        return Result(when (code) { "good" -> Verdict.OK; "noMic" -> Verdict.FAIL; else -> Verdict.WARN }, code,
            mapOf("ready" to b(ready), "mic" to b(mic), "battery" to b(battery), "muted" to b(MicInjector.muted), "freeMb" to free,
                "root" to b(MicInjector.rootMode), "systemMode" to b(MicInjector.local)))
    }

    private suspend fun injection(): Result {
        blocked()?.let { return it }
        stopLive()
        now = tr("自检中，约 10 秒，别动手机…")
        vm.injectSelfTest()
        val r = withTimeoutOrNull(30_000) { while (vm.state.value.qqSelfTesting) { progress = (progress + 0.02f).coerceAtMost(0.95f); delay(200) }; vm.state.value.qqSelfTest }
        return PhoneTest.inject(r.orEmpty().count { it == '✅' })
    }

    /** Why nothing can be measured here, null = it can */
    private fun blocked(): Result? = when {
        !vm.hasMicPermission() -> fail("noMic")
        vm.speakerMode() -> skipped("notReady")
        MicInjector.local -> skipped("cantMeasure")
        MicInjector.muted -> skipped("muted")
        else -> null
    }

    private suspend fun stopLive() {
        if (MicInjector.liveOn || vm.state.value.liveOn) { vm.toggleLive(); delay(1500) }
    }

    /** Voice changing with this app as the only target, so that what it records is what another app would hear. Returns why that isn't possible, null = it runs */
    private suspend fun startLive(mode: Int, preset: VoicePreset = testPreset(0f)): Result? {
        stopLive()
        progress = 0f; now = tr("正在启动变声…")
        vm.testUse(mode, preset)
        vm.toggleLive()
        // the first start of the speech mode hands its models over, which may take minutes
        val runs = withTimeoutOrNull(if (mode == 3) 600_000L else 120_000L) {
            var r: Boolean? = null
            while (r == null) {
                delay(500)
                val kv = status()
                r = when {
                    !vm.state.value.liveOn && !MicInjector.liveOn || kv["phase"] == "HOLD" || kv["sp"].orEmpty().startsWith("error") -> false
                    !MicInjector.liveOn || mode == 0 && kv["proc"].isNullOrEmpty() || mode == 3 && kv["sp"] != "listening" -> null
                    else -> true
                }
            }
            r
        } == true
        if (!runs) return fail("noStart")
        delay(1500)
        return if (status()["sink"] == "policy") null else skipped("cantMeasure")   // the module feeds the chosen apps from inside, which this app isn't
    }

    private suspend fun status() = withContext(Dispatchers.IO) { MicInjector.status() }.split('|').mapNotNull { p -> p.split('=', limit = 2).takeIf { it.size == 2 } }.associate { it[0] to it[1] }

    private suspend fun read(prompt: String, seconds: Int): ShortArray? {
        val text = "\n\n" + tr("「今天天气很好，我想和你一起去公园走走。」")
        progress = 0f; now = tr("准备好，马上要读这句：") + text
        return record(seconds, 4) { now = prompt + text }
    }

    /** The microphone opens [lead] seconds before [begin], like in a call: when an app starts to record, the voice changer may need 2-3 s to get its own recording back */
    private suspend fun record(seconds: Int, lead: Int, begin: () -> Unit): ShortArray? {
        val buf = ShortArray(SR * seconds)
        var got = 0
        val min = AudioRecord.getMinBufferSize(SR, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        @Suppress("MissingPermission")
        val rec = AudioRecord(MediaRecorder.AudioSource.MIC, SR, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, SR / 5 * 2))
        try {
            if (rec.state != AudioRecord.STATE_INITIALIZED) return null
            rec.startRecording()
            repeat(lead * 10) { if (withContext(Dispatchers.IO) { rec.read(buf, 0, SR / 10) } <= 0) return null }
            begin()
            while (got < buf.size) {
                val n = withContext(Dispatchers.IO) { rec.read(buf, got, minOf(SR / 10, buf.size - got)) }
                if (n <= 0) return null
                got += n
                progress = got.toFloat() / buf.size
            }
            return buf
        } finally { runCatching { rec.stop() }; rec.release() }
    }

    /** Basic voice is read twice: the plain voice picks a preset that is far from it, and its pitch is what the changed one is compared with */
    private suspend fun live(mode: Int): Result {
        blocked()?.let { return it }
        stopLive()
        val plain = if (mode == 1) read(tr("现在读，用平常的声音："), 5) ?: return fail("noRecord") else null
        startLive(mode, testPreset(plain?.let { withContext(Dispatchers.Default) { PhoneTest.pitchHz(it) } } ?: 0f))?.let { return it }
        val under = status()["under"]?.toFloatOrNull() ?: 0f
        val out = read(tr("现在读，声音会被改变："), 8) ?: return fail("noRecord")
        val kv = status(); val extra = LinkedHashMap<String, Float>()
        kv["under"]?.toFloatOrNull()?.let { extra["underruns"] = it - under }
        MicInjector.anonNow?.let { extra["anon"] = it }
        if (mode != 0) kv["outBuf"]?.toFloatOrNull()?.let { extra["delayMs"] = it * 1000 / SR }
        else {
            if (MicInjector.perfRtf >= 0f) { extra["rtf"] = MicInjector.perfRtf; extra["delayMs"] = MicInjector.perfEst.toFloat() }
            vm.speedReport()?.first?.best()?.let { extra["bestBlockMs"] = it.blockMs.toFloat() }
        }
        stopLive()
        val r = withContext(Dispatchers.Default) { PhoneTest.live(out, plain, extra) }
        heard = out; heardOf = running.orEmpty(); asking = mode != 2 && r.verdict != Verdict.FAIL   // the sound card isn't meant to hide anyone
        return r
    }

    private suspend fun speech(): Result {
        val models = com.taocrypt.micmask.speech.SpeechModels
        if (models.config(models.list(ctx), vm.state.value.speechCfg) == null) return skipped("noSpeech")
        blocked()?.let { return it }
        startLive(3)?.let { return it }
        val seq = MicInjector.speechSeq
        val out = read(tr("现在读一遍，然后安静地等进度条走完："), 20) ?: return fail("noRecord")
        val known = MicInjector.speechSeq > seq
        stopLive()
        val onset = PhoneTest.onsetMs(out)
        if (onset >= 0) { heard = out; heardOf = running.orEmpty() }
        return PhoneTest.speech(known, onset)
    }

    private suspend fun sound(): Result {
        blocked()?.let { return it }
        vm.refreshSounds()
        val id = withTimeoutOrNull(10_000) {
            var s: String? = null
            while (s == null) { delay(300); s = vm.state.value.sounds.firstOrNull { SoundBoard.isExpr(it.pack) }?.id }
            s
        } ?: return skipped("noSound")
        startLive(2)?.let { return it }
        now = tr("请保持安静…")
        vm.stopSound()
        val out = coroutineScope {
            val play = launch(start = CoroutineStart.LAZY) { delay(2200); vm.playSound(id) }   // two quiet seconds first, to compare with
            record(7, 4) { play.start() }.also { play.cancel() }
        } ?: return fail("noRecord")
        vm.stopSound()
        return PhoneTest.sound(PhoneTest.loudDb(out.copyOf(2 * SR), 0.98f), PhoneTest.loudDb(out.copyOfRange(2 * SR, out.size), 0.98f))
    }

    private suspend fun mute(): Result {
        blocked()?.let { return it }
        startLive(1)?.let { return it }
        val out = try {
            withContext(Dispatchers.IO) { MicInjector.setMuted(ctx, true) }
            read(tr("已静音。请照样大声读："), 5)
        } finally { MicInjector.setMuted(ctx, false) } ?: return fail("noRecord")
        stopLive()
        now = tr("检查麦克风是否已放开…")
        delay(2000)
        return PhoneTest.mute(PhoneTest.loudDb(out, 0.98f), ctx.getSystemService(AudioManager::class.java).activeRecordingConfigurations.size, status()["phase"] == "LIVE")
    }

    private companion object {
        const val SR = 48000
        /** Kept beyond the page: opened again at once, it has to wait for what the last one still puts back */
        var job: Job? = null
        var restoring: Job? = null
    }
}

/** A built-in voice that hides the speaker and is clearly higher or lower than their own [hz] (0 = unknown) */
internal fun testPreset(hz: Float) = VoicePresets.ALL.first { it.name == if (hz > 165f) "低沉匿名" else "高音匿名" }
