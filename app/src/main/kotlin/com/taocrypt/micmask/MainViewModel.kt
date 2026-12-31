package com.taocrypt.micmask

import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import micmask.core.RvcConfig
import micmask.core.Wav
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.taocrypt.micmask.inject.Looper
import com.taocrypt.micmask.inject.Said
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.withLock
import kotlin.math.abs

/** What the app knows of the looper: [state] = Looper.EMPTY…, length and position in ms */
data class LoopState(val state: Int = Looper.EMPTY, val ms: Int = 0, val pos: Int = 0, val undo: Boolean = false, val undone: Boolean = false,
                     val scatter: Int = 0, val depth: Int = Looper.DEPTHS)

/** What is about to be saved in the recording library: 48 kHz, without the output filter, which runs when it is played */
class RecDraft(val pcm: ShortArray, val info: RecInfo, val name: String)

/** Sound card tools: kX rack, skins, mixer console and backing music: a part of [UiState] */
data class CardState(
    /** Item-by-item result of the latest JamesDSP preset import (shown on the sound card page, cleared by tapping "Got it") */
    val jdspImport: List<JdspPresetImport.Item>? = null,
    /** feat/kx-rack: sound card "kX Rack" master switch, the saved racks, the current rack's id and its per-plugin result, the one-time result list after import */
    val kxOn: Boolean = false,
    val kxRacks: List<com.taocrypt.micmask.kx.KxStore.Entry> = emptyList(),
    val kxCur: String = "",
    val kxItems: List<com.taocrypt.micmask.kx.KxStore.Item> = emptyList(),
    val kxJustImported: Boolean = false,
    /** kX rack total gain estimate (dB, NaN = not computed) and 'gain too high'; kxRev +1 on every parameter change (the floating mixer redraws from it) */
    val kxGainDb: Float = Float.NaN,
    val kxGainHigh: Boolean = false,
    val kxRev: Int = 0,
    /** The current rack is an old save (no import copy: "Restore imported" restores to the values at first load by this version) */
    val kxLegacyOrig: Boolean = false,
    /** kX floating mixer switch; .mkxs skin list, current skin id (empty = built-in default), low power (animated background shows only the first frame) */
    val kxMixer: Boolean = false,
    val skins: List<com.taocrypt.micmask.skin.SkinStore.Info> = emptyList(),
    val skinCur: String = "",
    val skinLowPower: Boolean = false,
    /** test12: ids pinned to the top in the rack / skin lists (the lists are already sorted by pin + manual order) */
    val kxRackPins: Set<String> = emptySet(),
    val skinPins: Set<String> = emptySet(),
    /** test13 mixer (ConsoleMix.P_*) and backing track: source 0 off / 1 capture / 2 import; imported file display name, duration; decode progress (-1 = not decoding); loop, volume; capture target package (empty = all media) */
    val mix: List<Float> = com.taocrypt.micmask.inject.ConsoleMix.defaults().toList(),
    val accSrc: Int = 0,
    /** test19: "Keep backing track from being interrupted" (Prefs acc_focus_guard, off by default): while capturing the backing track, stop the target app that opens the mic from taking audio focus */
    val accFocusGuard: Boolean = false,
    /** test19: experiment 'turn off the system noise reduction / echo cancellation of the other app's recording' (Prefs acc_preproc_off, off by default) */
    val accPreprocOff: Boolean = false,
    val accName: String = "",
    val accLenMs: Int = 0,
    val accDecoding: Float = -1f,
    val accLoop: Boolean = false,
    /** test14: imported backing track playlist, current track id, loop mode (AccLoop); accName / accLenMs / accLoop are derived from the current track and mode */
    val accItems: List<AccItem> = emptyList(),
    val accCur: String = "",
    val accLoopMode: Int = AccLoop.ONE,
    /** test14: the mixer floating window is open */
    val consoleFloat: Boolean = false,
    val accVol: Float = 1f,
    val accCapPkgs: List<String> = emptyList(),
)

/** "Speak": language of the typed text ("" = guess), cloned voice whose sound it gets ("" = its own), say dictated text at once; how the typed Lebanese is read; dictating: 0 no, 1 listening, 2 writing, and the text heard */
data class QuickUi(val lang: String = "", val sound: String = "", val now: Boolean = false, val read: String = "", val hear: Int = 0, val heard: String = "")
/** Kill switch "Never my real voice": the protected apps (`package@user`, comma-separated) and what each of them hears now. A part of [UiState] */
data class GuardUi(val spec: String = "", val states: Map<com.taocrypt.micmask.inject.GuardApp, com.taocrypt.micmask.inject.MicGuard.State> = emptyMap())

/** Text to speech: a part of [UiState] */
data class TtsState(
    // ---------------------------------------------------------------- Synthesis (GPT-SoVITS)
    val ttsDir: String = "",
    val ttsModelItems: List<TtsAssetStore.Item> = emptyList(),
    val ttsReady: Boolean = false,
    val ttsMissing: List<String> = emptyList(),
    /** Emotion reference features that are ready (a subset of joy/sad/angry/calm) */
    val ttsRefsReady: List<String> = emptyList(),
    /** Currently selected emotion */
    val ttsEmotion: String = "calm",

    val ttsText: String = "",
    val ttsRefText: String = "",
    val ttsLang: String = "zh",
    val ttsSpeed: Float = 1.0f,
    val ttsTemperature: Float = 1.0f,
    val ttsTopK: Int = 15,
    val ttsTopP: Float = 1.0f,
    val ttsRepetition: Float = 1.35f,
    /** The chosen reference audio (when unspecified, the newest one in the recording directory) */
    val ttsRefFile: File? = null,
    val ttsRefName: String? = null,

    val ttsBusy: Boolean = false,
    val ttsStage: String = "",
    val ttsProgress: Float = 0f,
    val ttsResultFile: File? = null,
    val ttsResultSeconds: Float = 0f,
    val ttsElapsedMs: Long = 0L,
    val ttsLog: String = "",

    /** Synthesis metrics (aligned with the PC pipeline, for A/B) */
    val ttsArSteps: Int = 0,
    val ttsMsPerStep: Double = 0.0,
    val ttsRms: Float = 0f,

    /** Favorite common voices (up to 10, LFU eviction). Synthesis is slow, so a copy is kept for reuse. */
    val library: List<TtsLibrary.Entry> = emptyList(),
)

/** What the screens show. Java allows at most 255 values per call, and copy() passes all of these at once: beyond about 245 the app no longer starts ([UiStateTest]). New ones go into a part of their own, like [tts] and [card] */
data class UiState(
    val modelDir: String = "",
    val modelItems: List<ModelStore.Item> = emptyList(),
    val modelsReady: Boolean = false,

    // ---- On first launch, unpack models from the APK (only the full package has anything to do) ----
    val importing: Boolean = false,
    val importDone: Int = 0,
    val importTotal: Int = 0,
    val importName: String = "",
    val engineLoaded: Boolean = false,

    val loadingEngine: Boolean = false,
    val engineLog: String = "",

    val srcName: String? = null,
    val srcInfo: String? = null,

    val busy: Boolean = false,
    val stage: String = "",
    val progress: Float = 0f,

    val resultFile: File? = null,
    /** File voice changing: true after tapping start (stays during conversion + after completion, used for the file_result recommendation slot); cleared on input change/failure */
    val fileVcStarted: Boolean = false,
    val resultDisplay: String? = null,
    val resultSeconds: Float = 0f,
    val elapsedMs: Long = 0L,

    val error: String? = null,
    val toast: String? = null,
    /** test19: import from file failed (a file was chosen but is invalid) → dialog (title, reason), handled the same as kX import; null = not shown */
    val importFail: Pair<String, String>? = null,

    // ---------------------------------------------------------------- Recording
    val recording: Boolean = false,
    val recElapsedMs: Long = 0L,
    /** 0..1 live level */
    val recLevel: Float = 0f,
    /** 0..1 peak level of this recording; close to 1 means it may be clipping */
    val recPeakLevel: Float = 0f,
    val recSampleRate: Int = 0,
    /** The wav (original sample rate) the latest recording was saved to */
    val recFile: File? = null,
    val recSeconds: Float = 0f,
    val recCount: Int = 0,

    val tts: TtsState = TtsState(),

    // Parameters
    val pitchShift: Float = 0f,
    val indexRate: Float = 0.3f,
    val protect: Float = 0.33f,
    val sid: Int = 0,
    val overlap: Int = 64,
    val useIndex: Boolean = true,
    /** 0 = follow the ORT default thread count (consistent with the PC baseline; setting it explicitly changes the INT8 graph's numerics, see the VcEngine.load comment) */
    val threads: Int = 0,

    // ---------------- QQ voice relay ----------------
    /** Master switch: allow automatically playing a voice out loud while QQ is recording */
    val qqAutoSend: Boolean = false,
    /** Whether the accessibility service is enabled in system settings (it can only be enabled manually in settings) */
    val qqWatchEnabled: Boolean = false,
    /** File name of the voice currently pending to send (null = none yet) */
    val qqPendingName: String? = null,
    /** Whether it is playing out loud */
    val qqPlaying: Boolean = false,
    /** Audio route: headset (disproved) or phone speaker (default, the only one that works) */
    val qqHeadsetMode: Boolean = false,
    /** Whether the floating mini window is enabled (service running) */
    val qqFloating: Boolean = false,
    /** Whether a headset is currently plugged in/connected */
    val qqHeadsetOn: Boolean = false,
    /** Current headset name */
    val qqHeadsetName: String = "",
    /** Actual output device name (for troubleshooting) */
    val qqLastOutput: String = "",
    /** Whether the last playback did not really play out loud because a headset was connected (QQ would record silence) */
    val qqBlockedByHeadset: Boolean = false,
    /** Test build: Shizuku injection mode (no speaker playback, takes over the target App's mic directly) */
    val qqInjectMode: Boolean = false,
    val qqSelfTesting: Boolean = false,
    val liveOn: Boolean = false,
    val liveSemis: Float = 0f,
    val liveAi: Boolean = true,
    /** true = call mode (system echo cancellation + noise suppression, no crosstalk when playing out loud); false = raw mic (sound quality first, headphones recommended) */
    val liveAec: Boolean = true,
    /** On-device benchmark result (empty = not measured yet) */
    val liveBench: String = "",
    /** File voice changing page: the selected audio is being read/decoded (shown in the input card), the value is the file name */
    val srcLoading: String? = null,
    /** Current stage of the shell engine while hot-switching the voice (shown on the voice list item), empty = not switching */
    val voiceStage: String = "",
    /** Hot-switching the voice while changing: the new voice is kept here until it really takes effect, the status row still shows the old voice */
    val voicePending: String = "",
    val liveVoices: List<String> = emptyList(),
    /** Pinned local voices */
    val voicePins: Set<String> = emptySet(),
    /** Voices with their own config (the local voice list shows a "configured" tag), see VoiceCfg; empty while the master switch is off */
    val voiceCfgs: Set<String> = emptySet(),
    /** Master switch for per-voice config (VoiceCfg.KEY_ENABLED, default off) */
    val voiceCfgOn: Boolean = false,
    /** An imported voice pack carries a config but this device already has one for that voice: the voice id awaiting the user's choice of "overwrite / keep local" */
    val vcfgImportAsk: List<String> = emptyList(),
    /** Disabled effect packs (not shown in the floating window) */
    val packsOff: Set<String> = emptySet(),
    val liveVoice: String = "",
    val liveBenching: Boolean = false,
    /** Content of the benchmark finished dialog (null = no dialog) */
    val benchDialog: String? = null,
    /** The main benchmark has a result, thread search is running in the background */
    val benchTuning: Boolean = false,
    /** Missing-base-model (HuBERT/RMVPE) prompt dialog: shown when only own voices were imported and no voice was ever downloaded from the repository (alpha.7) */
    val baseMissDialog: Boolean = false,
    /** alpha.11: a MeanVC2 voiceprint voice is selected but the real-time kit lacks files → dialog before starting (names of the missing files, empty = no dialog) */
    val mv2MissDialog: List<String> = emptyList(),
    /** Speaker echo prompt dialog (at most once per voice changing session, can be "don't show again") */
    val echoAsk: Boolean = false,
    /** The AI voice is too slow for this phone: dialog that offers something lighter */
    val slowAsk: Boolean = false,
    /** Confirmation dialog for enabling the ear monitor while playing out loud */
    val monSpeakerAsk: Boolean = false,
    /** alpha.32: dialog explaining that this phone's system does not allow shell (Shizuku / adb) to inject the microphone */
    val shellNoRouteAsk: Boolean = false,
    /** 2.1.4: module boot-hang self-rescue: the rescue record to show (non-null = show the "last boot was abnormal" dialog) */
    val moduleRescue: com.taocrypt.micmask.inject.ModuleRescueInfo.Rescue? = null,
    /** 2.1.4: current module state normal / soft / partial / hard ("" when the module from 2.1.4 on is not installed) */
    val moduleMode: String = "",
    /** alpha.32: dialog explaining that this phone has a third-party Shizuku-compatible build (its launcher crashes the injection process, and autostart does not work either) */
    val shizukuCompatAsk: Boolean = false,
    val logMsg: String = "",
    val liveMsg: String = "",
    /** Status row performance summary and expanded details (during live AI voice changing) */
    val livePerf: String = "",
    val livePerfDetail: String = "",
    /** latency-help: status row "smooth / slow" (null = no inference data) and whether to show the latency number (advanced setting "Show latency value") */
    val livePerfFluent: Boolean? = null,
    val showLatNum: Boolean = true,
    val qqSelfTest: String = "",
    /** Injection target package name */
    val qqInjectTarget: String = com.taocrypt.micmask.inject.MicInjector.DEFAULT_TARGET,
    /** Shizuku status text */
    val qqShizuku: String = "",
    /** Latest injection status */
    val qqInjectMsg: String = "",

    /** Speaker mode: without Shizuku authorization, voice changing and voice packs play through the speaker and the sound card is disabled */
    val speakerMode: Boolean = false,
    /** The user chose Basic mode (not via Shizuku) */
    val forceNormal: Boolean = false,
    /** The run mode ROOT was chosen (not via Shizuku, executed with su) */
    val rootMode: Boolean = false,
    /** System permission mode is in effect (the App is already a priv-app and the user chose it) */
    val privMode: Boolean = false,
    /** The App itself has been granted MODIFY_AUDIO_ROUTING (system permission module installed); when false the UI does not show the system permission mode */
    val privAvail: Boolean = false,
    /** In-process audio supply (the module's Zygisk part) is available: MICMASK_ZYGISK environment variable + /dev/micmask shared channel */
    val zygAvail: Boolean = false,
    /** The user enabled in-process audio supply */
    val zygMode: Boolean = false,
    /** Target app allowlist for in-process audio supply */
    val zygTargets: Set<String> = emptySet(),
    /** round10: a shared plain audio file, waiting for the user to choose "file voice changing / add to effect pack" */
    val shareAudioAsk: List<Uri> = emptyList(),
    /** round10: apps in the allowlist that are running and were already started before being added to the allowlist (need a restart to take effect) */
    val zygRestart: List<String> = emptyList(),
    /** Record-and-play (speaker mode): converting / progress / result */
    val clipBusy: Boolean = false,
    /** Voiceprint similarity of the last converted recording vs. the dry take (null = not measured) */
    val clipAnon: Float? = null,
    /** Live basic-mode anonymity meter (null = not measured yet / not running) */
    val anonLive: Float? = null,
    /** Panic mute on: target apps hear silence */
    val liveMuted: Boolean = false,
    /** Delete history recordings (the unmasked voice) 24 h after they were made */
    val recAutoDel: Boolean = false,
    /** AI pitch habits (anonymity): amount 0..1, target average Hz, target spread st */
    val aiF0Map: Float = 0f,
    val aiF0Tgt: Float = 165f,
    val aiF0Spread: Float = 2.5f,
    val clipStage: String = "",
    val clipProgress: Float = 0f,
    val clipFile: File? = null,
    val clipSeconds: Float = 0f,
    /** Advanced parameters expanded on the synthesis parameters page */
    val ttsAdvanced: Boolean = false,
    /** Ear monitor / live preview */
    val liveMonitor: Boolean = false,
    /** Effect chain parameters (FxChain.P_*) and the current preset name */
    val fx: List<Float> = com.taocrypt.micmask.inject.FxChain.neutral().toList(),
    val fxPreset: String = "原声",
    /** Strength the built-in voices are applied at: 0 Light, 1 Medium, 2 Strong */
    val presetLevel: Int = 1,
    /** mode → the preset that was selected before the sliders were moved ("Custom"), so the changes can be saved back to it */
    val fxBase: Map<Int, String> = emptyMap(),
    /** A fixed secret voice per contact ([ContactVoices]) and the one the current voice was made from; [contact] = nothing was changed since then */
    val contacts: List<Contact> = emptyList(), val contactSel: Contact? = null,
    /** Emotion / style / condition layers on top of the basic-mode sliders */
    val expr: com.taocrypt.micmask.inject.ExprSel = com.taocrypt.micmask.inject.ExprSel(),
    /** 0 = AI, 1 = pitch, 2 = sound card: the three modes are independent (pitch and effect parameters do not affect each other) */
    val liveMode: Int = 0,
    /** Speech mode (liveMode 3): installed models, settings, the session's transcript (newest first, memory only), its state, import busy */
    val speechModels: List<com.taocrypt.micmask.speech.SpeechModel> = emptyList(),
    val speechCfg: com.taocrypt.micmask.speech.SpeechPrefs = com.taocrypt.micmask.speech.SpeechPrefs(),
    val speechLines: List<com.taocrypt.micmask.speech.SpeechLine> = emptyList(),
    val speechState: String = "",
    /** Translation models that are there: direction ("fren") → bytes */
    val mt: Map<String, Long> = emptyMap(),
    val speechBusy: Boolean = false,
    val pitchSemis: Float = 0f,
    val aiSemis: Float = 0f,
    /** Output volume gain in dB (live voice changing), one each for AI / Basic */
    val aiGain: Float = 0f,
    val pitchGain: Float = 0f,
    /** Touch pad (basic mode): live bends in semitones, never saved; hold = stay where the finger left */
    val bendPitch: Float = 0f,
    val bendFmt: Float = 0f,
    val bendHold: Boolean = false,
    /** Looper in the audio process, as last heard from it; scatter and its depth are set here */
    val loop: LoopState = LoopState(),
    /** Global output filter (every mode), Hz: high-pass ≤ 25 = off, low-pass ≥ 19900 = off */
    val outHp: Float = 20f,
    val outLp: Float = 20000f,
    /** Remove mains hum (every mode) */
    val outHum: Boolean = false,
    /** Output filter removes everything outside the band instead of attenuating it */
    val outCut: Boolean = false,
    /** The user's notches in the output filter (every mode): lowest to highest Hz, equal = one frequency */
    val outNotch: List<Pair<Float, Float>> = emptyList(),
    /** Output loudness (every mode): ceiling in dB (0 = off), normalizer 0 off / 1 light / 2 strong, compressor 0..1 */
    val outMax: Float = 0f, val outNorm: Int = 0, val outComp: Float = 0f,
    /** Formants the output filter lets through, and their ranges (every mode) */
    val outFmt: com.taocrypt.micmask.inject.OutFilter.Formants = com.taocrypt.micmask.inject.OutFilter.Formants(),
    /** Maximum privacy: every voiceprint protection turned up, whatever voice is in use */
    val maxPriv: Boolean = false,
    /** Mask the traits a changed voice still carries elsewhere (VoicePresets.REDUNDANT) */
    val maskRedundant: Boolean = false,
    /** Settings → Privacy → Hide from speech analytics */
    val hideSpeech: Boolean = false,
    /** Rhythm, talk time, cover recordings */
    val flow: com.taocrypt.micmask.inject.FlowCfg = com.taocrypt.micmask.inject.FlowCfg(),
    /** A cover recording plays; how many fit the voice in use (live) */
    val coverOn: Boolean = false, val coverCount: Int = 0,
    /** Microphone off, only phrases and sounds go out; ends with the session, never saved */
    val micOff: Boolean = false,
    /** Push to talk: switched on (saved), and the button held right now */
    val ptt: Boolean = false, val talking: Boolean = false,
    /** Talk first, send later: in AI mode the microphone stays shut; a sentence is recorded, changed as a whole and then played into the call. For phones that are too slow to change it while you speak */
    val aiLater: Boolean = false, val aiCheck: Boolean = false,
    /** Button of the phone or headset for it (KeyTalk.codes), 0 = none; and whether Android lets KeyTalkService see buttons */
    val pttKey: Int = 0, val pttKeyOk: Boolean = false,
    /** Button that changes the voice (KeyTalk.codes), 0 = none; [voiceKeyNames] = Basic voice 1 and 2, then AI voice 1 and 2 */
    val voiceKey: Int = 0, val voiceKeyNames: List<String> = listOf("", "", "", ""),
    /** Cable to another phone: on, what kind of call it is for (CableOut.band; 0 = any, 3 = own band [cableLo]..[cableHi] Hz), its level and peak limit in dB,
     *  its queue in ms and which output it may use (CableOut.port) */
    val cable: Boolean = false, val cableCall: Int = 1, val cableDb: Float = -20f, val cableLo: Float = 300f, val cableHi: Float = 3400f,
    val cablePeak: Float = -6f, val cableBuf: Int = 40, val cablePort: Int = 0,
    /** Words bleeped out of the microphone: on, the words as typed, a tone instead of silence */
    val bleepOn: Boolean = false, val bleepWords: String = "", val bleepTone: Boolean = true, val bleepSounds: Boolean = false,
    /** Background alarm: 0 off, 1 warn, 2 mute; the sounds that count (names of Telltale); what it last heard in this session, as a line of text */
    val alarmMode: Int = 0, val alarmKinds: Set<String> = com.taocrypt.micmask.speech.Telltale.NAMES, val heard: String = "",
    val guard: GuardUi = GuardUi(),
    /** Live output: 16 or 8 bits */
    val outBits: Int = 16,
    /** Pause shuffle (basic mode) */
    val pauseShuffle: Boolean = false,
    /** Find my best mask: progress 0..1 while it runs, null = not running */
    val maskFind: Float? = null,
    /** Screenshots / screen recording / recent-apps picture blocked, and the app lock (see AppLock) */
    val secureScreen: Boolean = false, val appLock: Boolean = false,
    /** The microphone before the voice change, the microphone others seem to hear after it, and the user's presets of both (every mode) */
    val micIn: com.taocrypt.micmask.inject.MicIn = com.taocrypt.micmask.inject.MicIn(),
    val micSim: com.taocrypt.micmask.inject.MicSim = com.taocrypt.micmask.inject.MicSim(),
    val micPresets: List<MicPreset> = emptyList(),
    /** Per-app voices: package → preset name; the app recording now ("" = none) */
    val appVoices: Map<String, String> = emptyMap(),
    val recApp: String = "",
    /** AI live advanced: tier 0 auto / 1 standard / 2 power saving, silence gate dB, feature/synthesis threads */
    val aiTier: Int = 0,
    val aiGate: Float = LiveRvc.GATE_DB,
    val aiFeatTh: Int = 3,
    val aiSynTh: Int = 4,
    val liveFloat: Boolean = false,
    val fxCard: List<Float> = com.taocrypt.micmask.inject.FxChain.neutral().toList(),
    val fxCardPreset: String = "原声",
    /** Optional JamesDSP engine settings at the end of the sound card */
    val jdsp: com.taocrypt.micmask.inject.JdspCfg = com.taocrypt.micmask.inject.JdspCfg(),
    /** Bits of the modules bypassed automatically for timeout, as reported by the injection process (inject.OverrunGuard.BIT_*); 0 = none */
    val fxAutoOff: Int = 0,
    val card: CardState = CardState(),
    /** after-211: source of the post effects for live AI voice changing (AiPostFx.NONE/NORMAL/CARD) and the last source the floating window switch returns to */
    val aiPostFx: Int = 0,
    val aiPostFxLast: Int = 1,
    /** User-saved presets: mode (1/2) → list */
    val userPresets: Map<Int, List<UserPreset>> = emptyMap(),
    /** Recording preview countdown (seconds, 0 = idle) */
    val previewLeft: Int = 0,
    /** Recording preview stage: 0 idle, 1 recording, 2 converting (waiting for the voice changing tail), 3 playing; at 3 previewLeft is the remaining seconds */
    val previewPhase: Int = 0,
    /** The voice changing page currently shows 0 = AI, 1 = pitch */
    val voiceTab: Int = 0,
    // ---------------- Voice pack ----------------
    val sounds: List<SoundBoard.Sound> = emptyList(),
    /** A finished recording waiting for its name, group and tags */
    val recDraft: RecDraft? = null,
    val recFilter: RecFilter = RecFilter(),
    /** "Speak" panel: working / the voice it uses (SpeechModel.rel, "" = one for each language) */
    val quick: QuickUi = QuickUi(),
    val speakBusy: Boolean = false, val speakVoice: String = "", val speakSpeed: Float = 1f, val speakSid: Int = 0,
    /** Vocal expressions: recordings of women "f" or men "m", and whether the voice changer gets them */
    val exprVoice: String = "f", val exprFollow: Boolean = true,
    /** Id of the material being played */
    val sfxPlaying: String? = null,
    val sfxGain: Float = 0.8f,
    val sfxLoop: Boolean = false,
    /** The sound playing now only comes out of the speaker (long press in the floating window, speaker mode), it isn't sent into the microphone */
    val sfxViaSpeaker: Boolean = false,
    /** Also play out loud while sending audio (local speaker / current output): one switch each for effect packs and local audio, default off */
    val sfxMonFx: Boolean = false,
    val sfxMonLocal: Boolean = false,
    /** Import/download progress text (empty = idle) */
    val sfxBusy: String = "",
    /** Voice page category 0 = effect packs, 1 = local audio */
    val sfxTab: Int = 0,
    /** Effect multi-select: null = not in multi-select */
    val sfxSel: Set<String>? = null,
    /** Tapping "Rename" in the multi-select bar → the card of the corresponding group opens its edit box */
    val sfxRename: String? = null,
    /** Id of the material being previewed within the page (plays through the speaker) */
    val sfxPreview: String? = null,
    /** Preset/effect pack cards as a grid (true) or a list */
    val gridLayout: Boolean = true,
) {
    val jdspImport get() = card.jdspImport; val kxOn get() = card.kxOn; val kxRacks get() = card.kxRacks; val kxCur get() = card.kxCur
    val kxItems get() = card.kxItems; val kxJustImported get() = card.kxJustImported; val kxGainDb get() = card.kxGainDb; val kxGainHigh get() = card.kxGainHigh
    val kxRev get() = card.kxRev; val kxLegacyOrig get() = card.kxLegacyOrig; val kxMixer get() = card.kxMixer; val skins get() = card.skins
    val skinCur get() = card.skinCur; val skinLowPower get() = card.skinLowPower; val kxRackPins get() = card.kxRackPins; val skinPins get() = card.skinPins
    val mix get() = card.mix; val accSrc get() = card.accSrc; val accFocusGuard get() = card.accFocusGuard; val accPreprocOff get() = card.accPreprocOff
    val accName get() = card.accName; val accLenMs get() = card.accLenMs; val accDecoding get() = card.accDecoding; val accLoop get() = card.accLoop
    val accItems get() = card.accItems; val accCur get() = card.accCur; val accLoopMode get() = card.accLoopMode; val consoleFloat get() = card.consoleFloat
    val accVol get() = card.accVol; val accCapPkgs get() = card.accCapPkgs
    val ttsDir get() = tts.ttsDir; val ttsModelItems get() = tts.ttsModelItems; val ttsReady get() = tts.ttsReady; val ttsMissing get() = tts.ttsMissing
    val ttsRefsReady get() = tts.ttsRefsReady; val ttsEmotion get() = tts.ttsEmotion; val ttsText get() = tts.ttsText; val ttsRefText get() = tts.ttsRefText
    val ttsLang get() = tts.ttsLang; val ttsSpeed get() = tts.ttsSpeed; val ttsTemperature get() = tts.ttsTemperature; val ttsTopK get() = tts.ttsTopK
    val ttsTopP get() = tts.ttsTopP; val ttsRepetition get() = tts.ttsRepetition; val ttsRefFile get() = tts.ttsRefFile; val ttsRefName get() = tts.ttsRefName
    val ttsBusy get() = tts.ttsBusy; val ttsStage get() = tts.ttsStage; val ttsProgress get() = tts.ttsProgress; val ttsResultFile get() = tts.ttsResultFile
    val ttsResultSeconds get() = tts.ttsResultSeconds; val ttsElapsedMs get() = tts.ttsElapsedMs; val ttsLog get() = tts.ttsLog; val ttsArSteps get() = tts.ttsArSteps
    val ttsMsPerStep get() = tts.ttsMsPerStep; val ttsRms get() = tts.ttsRms; val library get() = tts.library
    val sendLater get() = aiLater && liveOn && liveMode == 0
}

private typealias FxChain = com.taocrypt.micmask.inject.FxChain
const val GAIN_MIN = -24f
const val GAIN_MAX = 24f

class MainViewModel(app: Application) : AndroidViewModel(app) {

    companion object {
        /** phone15: name of the description file in the voice export package */
        const val VOICE_MANIFEST = "micmask-voice.json"
        /** Benchmark config basis code (changes in step with RvcCalSettings s3 / RvcTuner.CAL_LOGIC_PINNED); when it changes, the old benchmark summary is cleared once at startup */
        const val CAL_EPOCH = "s3-cal2"
        /** latency-help: advanced setting "Show latency value" */
        const val KEY_SHOW_LAT_NUM = "show_latency_num"
        /** Maximum file voice changing duration (seconds): whole-segment inference memory grows with duration, so longer ones are blocked before decoding */
        const val MAX_FILE_SEC = 600
        /** round10 share triage: model files (same as recognized by the original model import) / plain audio / other known non-audio suffixes */
        val SHARE_MODEL_EXT = setOf("onnx", "zip", "index", "bin", "pth")
        val SHARE_AUDIO_EXT = setOf("mp3", "wav", "m4a", "ogg", "oga", "opus", "flac", "aac", "amr", "wma", "3gp", "3ga", "mp4", "webm", "mka", "aif", "aiff", "caf", "slk", "silk")
        val SHARE_KNOWN_OTHER = setOf("txt", "json", "pdf", "apk", "jpg", "jpeg", "png", "gif", "webp", "doc", "docx", "7z", "rar")
        /** Number of result history entries kept (in-App copies, LRU) */
        const val MAX_RESULTS = 30
        @Volatile var current: MainViewModel? = null
        /**
         * Playback duration (seconds) when the accessibility service triggers it **automatically**.
         *
         * Manual actions are always "one tap, one playback" ([playPendingNow]) and do not use this value.
         * It is only needed for automatic accessibility triggers: the user may not have switched to QQ yet,
         * so the sound has to stay a while longer to leave time to press and hold to talk.
         */
        const val QQ_LOOP_SEC = 12
    }

    private val ctx: Context get() = getApplication()

    /** Whose speed test result it is: one that arrives after the voice was changed or voice changing started / stopped is dropped */
    private val bench = BenchOwnership()
    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    private var engine: VcEngine? = null
    private var ttsEngine: TtsEngine? = null
    private var pendingSrc: Uri? = null
    private var pending16k: FloatArray? = null
        set(v) { field = v; _srcWave.value = v?.let { AudioIo.waveOf(it) } }
    /** Waveform thumbnail of the file voice changing input */
    private val _srcWave = MutableStateFlow<FloatArray?>(null)
    val srcWave: StateFlow<FloatArray?> = _srcWave.asStateFlow()

    private val recorder = Recorder(app)

    private val prefs = Prefs.main(ctx)

    init {
        val cutOff = com.taocrypt.micmask.inject.MicInjector.restoreMuted(ctx)
        _state.value = _state.value.copy(liveMuted = com.taocrypt.micmask.inject.MicInjector.muted)
        if (cutOff) android.os.Handler(android.os.Looper.getMainLooper()).post { alarm(tr("MicMask 在变声时被关闭。已自动静音，别人听不到你的真实声音。关掉「静音」才会恢复麦克风")) }
        com.taocrypt.micmask.inject.GuardClient.let { g ->
            _state.value = _state.value.copy(guard = GuardUi(prefs.getString(g.KEY, "").orEmpty(), g.states))
            g.onChange = { s -> android.os.Handler(android.os.Looper.getMainLooper()).post { _state.value = _state.value.copy(guard = _state.value.guard.copy(states = s)) } }
            g.onLost = { had -> android.os.Handler(android.os.Looper.getMainLooper()).post {
                _state.value = _state.value.copy(liveMuted = com.taocrypt.micmask.inject.MicInjector.muted)
                alarm(if (had) tr("「绝不泄露真声」失效了，已自动静音，别人听不到你的真实声音。关掉「静音」才会恢复麦克风") else tr("「绝不泄露真声」没能保护所有选中的应用，请到设置里查看"))
            } }
        }
        calEpochCleanup()
        // The external data directory exists but is not writable (owner mismatch): log one line on every launch, show the notice only once
        Thread({ runCatching { ExtDirCheck.onAppStart(ctx)?.let { msg ->
            // Show a system long Toast directly (not via state.toast: during initialization, a whole-state copy elsewhere may overwrite it, and the notice is only given once)
            android.os.Handler(android.os.Looper.getMainLooper()).post { android.widget.Toast.makeText(ctx, msg, android.widget.Toast.LENGTH_LONG).show() }
        } }.onFailure { L.w("External data directory check failed: ${it.javaClass.simpleName}: ${it.message}") } }, "ext-dir-check").start()
        watchClips()
        Thread({ com.taocrypt.micmask.backup.BackupFolder.auto(ctx)?.let { e -> android.os.Handler(android.os.Looper.getMainLooper()).post { toast(tr("备份文件夹出错：{0}", e.message ?: e.javaClass.simpleName)) } } }, "auto-backup").start()
        // Quick recorder: recordings made with the floating button go back to where it was opened
        viewModelScope.launch { QuickRec.result.collect { r -> if (r != null) { QuickRec.result.value = null; onQuickRec(r) } } }
        // When live voice changing starts the engine benchmarks/reads the cache and records the result on the current voice (temporary results of an automatic tier downgrade are not recorded).
        // One callback per session, stamped with it: a late summary of a session that was stopped or restarted isn't written any more
        com.taocrypt.micmask.inject.MicInjector.benchReporter = {
            val stamp = bench.snapshot()
            val report: (String) -> Unit = { r ->
                bench.publishSession(stamp) {
                    val v = _state.value.liveVoice
                    // "Vocoder preparing" is the temporary summary after hot-switching the voice (the ORT full graph speaks first); the final summary after NEON/NPU takes over is recorded later
                    if (v.isNotEmpty() && !r.contains("automatic") && !r.contains("preparing") && _state.value.voicePending.isEmpty()) {
                        ctx.getSharedPreferences("live", 0).edit().putString("bench_$v", r).apply()
                        _state.value = _state.value.copy(liveBench = r)
                    }
                }
            }
            report
        }
        // round7 R1: the injection process reports inference loading stuck → restart the injection process and restart AI voice changing (automatically only once; stop and prompt if stuck repeatedly)
        com.taocrypt.micmask.inject.MicInjector.onEngineStuck = {
            if (_state.value.liveOn && _state.value.liveAi) {
                val again = System.currentTimeMillis() - lastStuckMs < 120_000L
                lastStuckMs = System.currentTimeMillis()
                L.w("UI inference loading stuck: restarting the injection process${if (again) " (second time within 2 minutes, not restarting voice changing automatically again)" else " and restarting voice changing"}")
                _state.value = _state.value.copy(liveOn = false, liveMsg = tr("推理卡住，正在重启注入服务…"))
                Thread {
                    com.taocrypt.micmask.inject.MicInjector.recycleStuck(ctx, "loading the inference is stuck, the app restarts the injection process")
                    android.os.Handler(android.os.Looper.getMainLooper()).post {
                        LiveService.stop(ctx)
                        if (!again && !_state.value.liveOn) toggleLive()
                        else _state.value = _state.value.copy(liveMsg = tr("推理多次卡住，已停止：请在设置里「停止注入」后重试，并导出日志反馈"))
                    }
                }.start()
            }
        }
        // alpha.32: the shell lacks MODIFY_AUDIO_ROUTING (the ROM does not allow Shizuku / adb injection) → show an explanation; afterwards, tapping start on the same device in the same mode shows it directly and no longer starts injection
        com.taocrypt.micmask.inject.MicInjector.onShellNoRoute = {
            _state.value = _state.value.copy(shellNoRouteAsk = true)
        }
        // alpha.32: third-party Shizuku-compatible build. Just detected → prompt to tap again (next time use autostart); autostart does not work either → show an explanation
        com.taocrypt.micmask.inject.MicInjector.onShizukuCompat = { blocked ->
            _state.value = if (blocked) _state.value.copy(shizukuCompatAsk = true)
                else _state.value.copy(liveMsg = tr("检测到第三方 Shizuku 兼容版：已改用自启方式启动注入进程，请再点一次开始"))
        }
        // Speaker echo (two speakers playing while both mics are open → the other side's voice is picked up by the mic, changed again and sent back, getting shriller and shriller): prompt at most once per voice changing session, can be "don't show again"
        com.taocrypt.micmask.inject.MicInjector.onHold = { alarm(tr("变声出错，现在只发送静音，对方听不到你的真实声音。按「停止」归还麦克风。")) }
        com.taocrypt.micmask.inject.MicInjector.onUnexpectedStop = { alarm(tr("变声意外停止：正在录音的应用现在会听到你的真实声音")) }
        com.taocrypt.micmask.inject.MicInjector.onTargetApp = { pkg -> onTargetApp(pkg) }
        com.taocrypt.micmask.inject.MicInjector.onLeak = { alarm(tr("警告：对方应用正在直接听你的真实声音（没被变声）。先别说话，点「静音」或重新开始变声")) }
        com.taocrypt.micmask.inject.MicInjector.onBleepError = { alarm(tr("屏蔽词出错，现在只发送静音。关掉「屏蔽词」或重新开始变声")) }
        com.taocrypt.micmask.inject.MicInjector.onAlarm = { onSoundAlarm(it) }
        com.taocrypt.micmask.inject.MicInjector.onAlarmBad = { alarm(if (liveAlarmMode() != 2) tr("背景声警报出错，不会再提醒你。重新开始变声再试") else if (it == "slow") tr("手机太慢，跟不上背景声警报：现在只发送静音。把它改成「提醒我」或关掉") else tr("背景声警报出错，现在只发送静音。把它关掉或重新开始变声")) }
        com.taocrypt.micmask.inject.MicInjector.onTooSlow = { onTooSlow() }
        // The injection process bypassed a heavy module that was too slow (RNNoise / 15-band EQ / JamesDSP / AI input noise reduction): shown beside that module
        com.taocrypt.micmask.inject.MicInjector.onFxAutoOff = { bits -> _state.value = _state.value.copy(fxAutoOff = bits) }
        com.taocrypt.micmask.inject.MicInjector.onEchoRisk = {
            if (prefs.getBoolean("echo_hint_off", false)) L.i("UI speaker echo prompt: 'do not show again' is set, not shown")
            else {
                L.i("UI speaker echo prompt")
                // Dialogs are only visible while the App is in the foreground; a Toast is also visible over the floating window / in the background
                _state.value = _state.value.copy(echoAsk = true, toast = tr("外放回音：对方声音被麦克风收进去再变声送回（越来越尖）。请戴耳机，或关闭耳返、调高静音门限"))
            }
        }
        // round7 N14: model file corrupted (ORT parse failure) → rename this device's copy to .bad; for a base model, the "missing base model" dialog guides a re-download
        com.taocrypt.micmask.inject.MicInjector.onModelCorrupt = { name ->
            val f = ModelStore.locate(ctx, name)
            val ok = f?.let { runCatching { it.renameTo(File(it.path + ".bad")) }.getOrDefault(false) } ?: false
            L.w("UI model file damaged: $name ${if (f == null) "(not found on this phone)" else if (ok) "renamed to ${f.name}.bad" else "renaming failed"}")
            val base = name == ModelStore.HUBERT || name == ModelStore.RMVPE
            _state.value = _state.value.copy(toast = tr("模型文件损坏：{0}，请从模型仓库重新下载", name), baseMissDialog = base || _state.value.baseMissDialog)
            runCatching { refreshModels() }
        }
        com.taocrypt.micmask.inject.MicInjector.forceNormal = prefs.getBoolean("force_normal", false)
        com.taocrypt.micmask.inject.MicInjector.rootMode = prefs.getBoolean("root_mode", false)
        val privAvail = com.taocrypt.micmask.inject.MicInjector.privGranted(ctx)
        if (privAvail) {
            // First time system permission is detected (module just flashed) and Basic mode was not chosen: switch to system permission mode automatically; afterwards follow the user's choice
            if (!prefs.contains("priv_mode") && !com.taocrypt.micmask.inject.MicInjector.forceNormal) {
                prefs.edit().putBoolean("priv_mode", true).apply()
                L.i("System permission detected (MODIFY_AUDIO_ROUTING granted), enabling system permission mode automatically")
            }
            com.taocrypt.micmask.inject.MicInjector.privMode = prefs.getBoolean("priv_mode", false) && !com.taocrypt.micmask.inject.MicInjector.forceNormal
        }
        com.taocrypt.micmask.inject.MicInjector.cableMode = prefs.getBoolean("cable_on", false); com.taocrypt.micmask.inject.CableOut.gainDb = prefs.getFloat("cable_db", -20f)
        com.taocrypt.micmask.inject.CableOut.bufMs = prefs.getInt("cable_buf", 40); com.taocrypt.micmask.inject.CableOut.port = prefs.getInt("cable_port", 0)
        com.taocrypt.micmask.inject.MicInjector.onCable = { gone -> if (gone) alarm(tr("音频线断开了，对方现在听不到声音。插回去就会继续")) else toast(tr("音频线已接好")) }
        if (com.taocrypt.micmask.inject.MicInjector.rootMode && !com.taocrypt.micmask.inject.MicInjector.forceNormal && !com.taocrypt.micmask.inject.MicInjector.privMode)
            Thread { com.taocrypt.micmask.inject.MicInjector.checkRoot(); android.os.Handler(android.os.Looper.getMainLooper()).post { refreshInjectState() } }.start()
        // In-process audio supply (the module's Zygisk part): enabled automatically the first time it is detected as available (the allowlist is empty by default, it only really takes effect once a target app is chosen); afterwards follow the user's choice
        val zygAvail = com.taocrypt.micmask.inject.MicInjector.zygAvailable()
        if (zygAvail && !prefs.contains("zyg_mode")) {
            prefs.edit().putBoolean("zyg_mode", true).apply()
            L.i("Detected in-process audio supply of the MicMask module (Zygisk ${com.taocrypt.micmask.inject.MicInjector.zygiskVersion()}), enabled automatically; takes effect after a target app is chosen")
        }
        com.taocrypt.micmask.inject.MicInjector.zygMode = prefs.getBoolean("zyg_mode", false)
        com.taocrypt.micmask.inject.MicInjector.zygTargets = prefs.getStringSet("zyg_targets", emptySet())?.toSet() ?: emptySet()
        com.taocrypt.micmask.inject.MicInjector.zygModuleMismatch?.let { L.w("MicMask module: $it (status: ${com.taocrypt.micmask.inject.ShmSink.status().replace('\n', ' ')})") }
        if (com.taocrypt.micmask.inject.MicInjector.zygMode && !zygAvail) L.w("In-process audio supply is enabled but unavailable: ${com.taocrypt.micmask.inject.MicInjector.zygUnavailableWhy()}, falling back to AudioPolicy injection when voice changing")
        if (zygAvail) Thread { com.taocrypt.micmask.inject.MicInjector.pushZygTargets()?.let { L.w("In-process audio supply: failed to sync the allowlist: $it") } }.start()
        // round11: an allowlist chosen by an older version has no "time added" → record 0 (time unknown, treated as already in effect, no restart prompt; only targets newly added later and not yet attached are prompted)
        run { val m = zygAddedAt(); val miss = com.taocrypt.micmask.inject.MicInjector.zygTargets - m.keys; if (miss.isNotEmpty()) { miss.forEach { m[it] = 0L }; saveZygAddedAt(m) } }
        _state.value = _state.value.copy(zygAvail = zygAvail, zygMode = com.taocrypt.micmask.inject.MicInjector.zygMode, zygTargets = com.taocrypt.micmask.inject.MicInjector.zygTargets)
        // 2.1.4: all home screen (HOME) apps on this device → in-process audio supply hard-rejects them; module boot-hang self-rescue: show a prompt if there is an unread rescue event
        runCatching {
            val home = android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_HOME)
            com.taocrypt.micmask.inject.ZygDeny.homePkgs = ctx.packageManager.queryIntentActivities(home, android.content.pm.PackageManager.MATCH_ALL)
                .map { it.activityInfo.packageName }.filter { it != ctx.packageName }.toSet()
        }
        com.taocrypt.micmask.inject.ZygDeny.rejected(com.taocrypt.micmask.inject.MicInjector.zygTargets).takeIf { it.isNotEmpty() }
            ?.let { L.w("In-process audio supply: the allowlist contains critical system processes, the module will not load: ${it.joinToString()}") }
        runCatching {
            val mm = com.taocrypt.micmask.inject.ModuleRescue.mode(ctx)
            _state.value = _state.value.copy(moduleMode = mm, moduleRescue = com.taocrypt.micmask.inject.ModuleRescue.pending(ctx))
            if (mm.isNotEmpty() && mm != "normal") L.w("MicMask module current state: $mm (boot-hang self-rescue has degraded it, can be restored in 'Settings → Run mode → Module self-rescue')")
        }
        // round11: in-process audio supply is on but the module does not match the App → prompt once at startup
        if (com.taocrypt.micmask.inject.MicInjector.zygMode) com.taocrypt.micmask.inject.MicInjector.zygModuleMismatch?.let { _state.value = _state.value.copy(toast = it) }
        com.taocrypt.micmask.inject.MicInjector.recCompat = prefs.getBoolean("rec_compat", false)
        com.taocrypt.micmask.inject.MicInjector.loadScope(prefs)
        // exitstuck: the injection process left by the previous App process (one-tap cleanup / force stop) is an orphan; check and clean it up at startup
        com.taocrypt.micmask.inject.MicInjector.startupSweep(ctx)
        _state.value = _state.value.copy(forceNormal = com.taocrypt.micmask.inject.MicInjector.forceNormal, rootMode = com.taocrypt.micmask.inject.MicInjector.rootMode,
            privMode = com.taocrypt.micmask.inject.MicInjector.privMode, privAvail = privAvail)
        // The ViewModel shows the Toast directly with the system Toast: also visible when the App is in the background (floating window actions)
        viewModelScope.launch {
            var shownOn: Boolean? = null; var shownMode = 0   // what the widgets show
            _state.collect { st ->
                if (st.liveOn != shownOn || st.liveMode != shownMode) { shownOn = st.liveOn; shownMode = st.liveMode; runCatching { QuickStart.refreshWidgets(ctx) } }
                st.toast?.let { msg ->
                android.widget.Toast.makeText(ctx, trDyn(msg), android.widget.Toast.LENGTH_SHORT).show()
                _state.value = _state.value.copy(toast = null)
            } }
        }
        _state.value = _state.value.copy(liveAec = ctx.getSharedPreferences("live", 0).getBoolean("aec", true), liveBench = "", card = _state.value.card.copy(accFocusGuard = prefs.getBoolean("acc_focus_guard", false), accPreprocOff = prefs.getBoolean("acc_preproc_off", false)))
        refreshVoices()
        migrateRoutingOnce()
        runCatching { restoreLiveFloat() }
        runCatching { restoreKxMixer() }
        // The old standalone floating ball (FloatingPlayService) has been merged into the voice changing floating window: close it if it is still on after an upgrade
        runCatching { if (FloatingPlayService.running) FloatingPlayService.toggle(ctx, false) }

        val s = _state.value
        _state.value = s.copy(
            pitchShift = readPitchPref(),
            indexRate = prefs.getFloat("indexRate", 0.3f),
            protect = prefs.getFloat("protect", 0.33f),
            sid = prefs.getInt("sid", 0),
            overlap = prefs.getInt("overlap", 64),
            useIndex = prefs.getBoolean("useIndex", true),
            threads = prefs.getInt("threads", 0),
            tts = s.tts.copy(ttsLang = prefs.getString("ttsLang", "zh") ?: "zh", ttsSpeed = prefs.getFloat("ttsSpeed", 1.0f), ttsTemperature = prefs.getFloat("ttsTemperature", 1.0f), ttsTopK = prefs.getInt("ttsTopK", 15), ttsTopP = prefs.getFloat("ttsTopP", 1.0f), ttsRepetition = prefs.getFloat("ttsRepetition", 1.35f)),
            qqAutoSend = prefs.getBoolean("qqAutoSend", false),
            // Default to speaker playback: the headset route was proven not to work in tests (the headset mic does not pick up the speaker sound)
            qqHeadsetMode = prefs.getBoolean("qqHeadsetMode", false),
        )
        // bind() first restores "the last pending voice" from qq_pending.txt,
        // then overrides armed with the switch in prefs (prefs is the only source of truth for the switch).
        VoiceSender.bind(ctx)
        VoiceSender.setArmedState(_state.value.qqAutoSend)
        // bind() may have restored the last synthesized pending voice from disk → sync it into the UI,
        // otherwise the UI shows "no pending voice yet" while there is one internally (the button does nothing when tapped).
        _state.value = _state.value.copy(qqPendingName = VoiceSender.pendingFile?.name)
        // ⚠️ Must subscribe to playback state: looping playback is stopped automatically by a Handler timer,
        // without a callback the UI stays on "playing out loud" forever, and the "start relay" button can never be tapped.
        VoiceSender.injectTarget = prefs.getString("qqInjectTarget", null)
            ?: com.taocrypt.micmask.inject.MicInjector.DEFAULT_TARGET
        VoiceSender.applyRoute(
            if (prefs.getBoolean("qqInjectMode", false)) VoiceSender.Route.INJECT
            else if (prefs.getBoolean("qqHeadsetMode", false)) VoiceSender.Route.HEADSET
            else VoiceSender.Route.SPEAKER
        )
        _state.value = _state.value.copy(
            qqInjectMode = prefs.getBoolean("qqInjectMode", false),
            qqInjectTarget = VoiceSender.injectTarget,
        )
        refreshInjectState()
        _state.value = _state.value.copy(qqFloating = FloatingPlayService.running)
        refreshHeadsetState()
        VoiceSender.onState = { st ->
            viewModelScope.launch(kotlinx.coroutines.Dispatchers.Main.immediate) {
                _state.value = _state.value.copy(
                    qqPlaying = st == VoiceSender.State.PLAYING,
                    qqPendingName = VoiceSender.pendingFile?.name,
                    // Read the device name again when playback starts/ends: getRoutedDevice() resolves asynchronously,
                    // a synchronous read would get "unknown".
                    qqLastOutput = VoiceSender.lastOutputName,
                    qqBlockedByHeadset = VoiceSender.lastBlockedByHeadset,
                    qqHeadsetOn = VoiceSender.hasHeadset(ctx),
                    qqHeadsetName = VoiceSender.headsetName(ctx),
                    qqInjectMsg = VoiceSender.injectMessage,
                )
            }
        }
        refreshModels()
        refreshTtsModels()
        refreshLibrary()
        // Full package: on first launch unpack the models in the APK into the working directory so the user can use it right after installing.
        // The lite package has no models/ in assets, so this returns immediately.
        startAutoImport()
        purgeOldRecordings()
        restoreLastRecording()
        autoRunIfRequested()
        loopTestIfRequested()
        ttsAutoRunIfRequested()
        viewModelScope.launch {
            recorder.state.collect { r ->
                _state.value = _state.value.copy(
                    recording = r.recording,
                    recElapsedMs = r.elapsedMs,
                    recLevel = r.level,
                    recPeakLevel = r.peakLevel,
                    recSampleRate = r.sampleRate,
                )
            }
        }
    }

    /**
     * One-time route migration (version 2).
     *
     * Background: the v1 default route was `qqHeadsetMode = true` ("headset as virtual mic"),
     * but that route was later **proven not to work** in tests (the headset mic does not pick up the speaker sound → QQ records silence).
     * And `getBoolean(key, false)` reads the old value `true` directly when the key already exists,
     * so **existing users stay on the deprecated headset mode after upgrading**, seeing "no sound at all in QQ".
     *
     * Here a hard migration is done: only the first time v2 runs, the route is reset to speaker playback.
     * Afterwards the user switching back to headset manually is respected (but the UI shows the warning "in this mode QQ will record silence").
     */
    private fun migrateRoutingOnce() {
        val v = prefs.getInt("routeMigrated", 0)
        if (v >= 2) return
        prefs.edit()
            .putBoolean("qqHeadsetMode", false)
            .putInt("routeMigrated", 2)
            .apply()
        L.i("Route migration v1->v2: qqHeadsetMode forced to false (speaker), original value=$v")
    }

    // ------------------------------------------------ Automatic model import on first launch

    /**
     * Unpacks the models packed in the APK into the external private directory.
     *
     * Runs on a background IO thread: copying 910 MB on the UI thread would cause an ANR right away.
     * Files that already exist with the same size are skipped, so the second launch is instant.
     */
    private fun startAutoImport() {
        if (!ModelStore.hasBundledModels(ctx) && !TtsAssetStore.hasBundledModels(ctx)) return
        if (_state.value.importing) return

        viewModelScope.launch {
            _state.value = _state.value.copy(importing = true, importDone = 0,
                importTotal = 0, importName = tr("正在准备…"))
            val copied = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching {
                    val n1 = ModelStore.ensureExtractedFromAssets(ctx) { d, t, n ->
                        _state.value = _state.value.copy(
                            importDone = d, importTotal = t, importName = n)
                    }
                    val n2 = TtsAssetStore.ensureExtractedFromAssets(ctx) { d, t, n ->
                        _state.value = _state.value.copy(
                            importDone = d, importTotal = t, importName = n)
                    }
                    n1 + n2
                }.getOrElse { t ->
                    L.w("Automatic model import failed: ${t.message}")
                    -1
                }
            }
            L.i("Automatic import done: copied=$copied")
            _state.value = _state.value.copy(importing = false, importName = "")
            refreshModels()
            refreshTtsModels()
            if (copied > 0) {
                _state.value = _state.value.copy(toast = tr("模型已自动导入完成（{0} 个文件）", copied))
            } else if (copied < 0) {
                _state.value = _state.value.copy(error = tr("模型自动导入失败，请检查存储空间后重试"))
            }
        }
    }

    /**
     * Import models picked from the phone: either a model zip, or directly multi-select the .onnx/.bin files.
     * Only the four file names in ModelStore are recognized, written to the internal private directory (write .part first, then rename).
     */
    private var compat = 0
    private val importAliases = java.util.concurrent.ConcurrentHashMap<String, String>()
    /** Voice configs carried in the import package (voice id → config); handled per vcfgImportDone after the import */
    private val importCfgs = java.util.concurrent.ConcurrentHashMap<String, VoiceTune>()
    /** Imported configs waiting for the user to decide whether to overwrite */
    private val importCfgPending = java.util.concurrent.ConcurrentHashMap<String, VoiceTune>()
    private var compatErr: String? = null
    private var pthOk = 0
    private var idxOk = 0
    /** Number of entries actually kept per .index in this import, put into the import-done notice */
    private val idxNotes = mutableListOf<String>()
    private var mv2b = Mv2Batch()
    fun importModelFiles(uris: List<Uri>) {
        if (uris.isEmpty() || _state.value.importing) return
        // Offline build: add-ons that used to be download-only (voiceprint, Alkove denoise) are imported like models
        val known0 = (ModelStore.required + ModelStore.optional + ModelStore.FCPE + SpeakerEmbedder.MODEL + AlkoveStore.FILES).toSet()
        // phone15: the voice's retrieval index (<voice>_stream_index.bin) is also recognized, and the export package carries it (previously it could only be obtained via .index conversion)
        val known = object : AbstractSet<String>() { override val size get() = known0.size; override fun iterator() = known0.iterator(); override fun contains(element: String) = element in known0 || ModelStore.VOICE_RE.matches(element) || ModelStore.INDEX_RE.matches(element) || ModelStore.MV2_RE.matches(element) }
        // Repeated downloads from a browser/cloud drive rename files to "hubert_dyn8 (1).onnx", "rmvpe_q8-1.onnx" etc.; recognize them by the base file name
        val dupSuffix = Regex("""(?:\s*[（(]\d{1,3}[)）]|[-_ ]\d{1,3}|\s+copy)$""", RegexOption.IGNORE_CASE)
        fun canon(name: String): String {
            if (name in known) return name
            val ext = name.substringAfterLast('.', "")
            val stem = name.substringBeforeLast('.')
            val cand = (stem.replace(dupSuffix, "") + if (ext.isEmpty()) "" else ".$ext").trim()
            return (ModelStore.ALIASES[cand.lowercase()] ?: known0.firstOrNull { it.equals(cand, ignoreCase = true) || it.equals(name, ignoreCase = true) })
                ?.also { if (it != name) L.i("Import: $name recognized as $it") } ?: name
        }
        viewModelScope.launch {
            _state.value = _state.value.copy(importing = true, importDone = 0,
                importTotal = known.size, importName = tr("正在读取…"))
            val result = kotlinx.coroutines.withContext(Dispatchers.IO) {
                runCatching {
                    val dir = ModelStore.internalDir(ctx).also { it.mkdirs() }
                    var n = 0
                    compat = 0; compatErr = null; pthOk = 0; idxOk = 0; idxNotes.clear(); importAliases.clear(); importCfgs.clear()
                    val pthVids = ArrayList<String>(); val indexUris = ArrayList<Pair<Uri, String>>(); var pthTried = 0
                    mv2b = Mv2Batch()   // round5: MeanVC2 files (real-time kit / speaker encoder) are recognized too
                    val mv2Tick = { nm: String, nb: Long -> _state.value = _state.value.copy(importName = "$nm · ${nb shr 20} MB") }
                    fun save(name: String, input: java.io.InputStream) {
                        _state.value = _state.value.copy(importName = name)
                        val dst = File(dir, name)
                        writeAtomic(dst) { tmp ->
                            tmp.outputStream().use { input.copyTo(it, 1 shl 20) }
                            if (name.endsWith(".onnx", true)) ModelCheck.onnxProblem(tmp)?.let { why ->
                                L.w("Import: $name verification failed ($why, ${tmp.length()} bytes)")
                                throw java.io.IOException(tr("{0} 文件不完整或已损坏，请从模型仓库重新下载", name))
                            }
                            // MeanVC2 voiceprint voice (the <voice>_mv2.emb of an exported package): must have 256 numbers, otherwise not accepted
                            if (ModelStore.MV2_RE.matches(name)) runCatching { MeanVc2Live.readEmb(tmp) }.onFailure { why ->
                                L.w("import: $name is not a valid voiceprint file (${why.message})")
                                throw java.io.IOException(tr("{0} 不是有效的声纹文件", name))
                            }
                        }
                        ModelStore.dropExternal(ctx, name, "import")
                        n++
                        _state.value = _state.value.copy(importDone = n)
                    }
                    for ((name, l) in pieces(uris) { it in known || Mv2Import.identify(it) != null }) {
                        if (l == null) compatErr = listOfNotNull(compatErr, tr("{0}：分片不全。请把它的所有分片下载完整，并一起选中再导入", name)).joinToString("; ")
                        else joined(l).use { if (name in known) save(name, it) else { mv2ImportEntry(name, it, mv2b, mv2Tick); n++ } }
                    }
                    for (u in uris) {
                        val disp = queryName(u) ?: u.lastPathSegment.orEmpty()
                        val base = canon(disp.substringAfterLast('/'))
                        if (base.equals(QnnPack.AAR_NAME, ignoreCase = true)) {
                            // NPU runtime: the official Qualcomm package from Maven Central, unpacked and hash-checked
                            val arch = npuArch()
                            if (arch == null) { compatErr = listOfNotNull(compatErr, tr("{0}：这台手机不支持 NPU 加速", base)).joinToString("; "); continue }
                            _state.value = _state.value.copy(importName = base)
                            val fallback = if (com.taocrypt.micmask.inject.MicInjector.local) QnnPack.fallbackDir(ctx.filesDir, arch) else null
                            runCatching { ctx.contentResolver.openInputStream(u)!!.use { QnnPack.installFromAar(it, QnnPack.appDir(ctx, arch), arch, fallback) { ctx.getExternalFilesDir(null) } } }
                                .onSuccess { n++; syncTune(); _state.value = _state.value.copy(importDone = n) }
                                .onFailure { L.e("NPU component import failed", it); compatErr = listOfNotNull(compatErr, "$base: ${it.message}").joinToString("; ") }
                        } else if (base.lowercase().endsWith(".zip")) {
                            ctx.contentResolver.openInputStream(u)!!.use { raw ->
                                java.util.zip.ZipInputStream(raw.buffered(1 shl 20)).use { z ->
                                    while (true) {
                                        val e = z.nextEntry ?: break
                                        val en = canon(e.name.substringAfterLast('/'))
                                        if (!e.isDirectory && en == VOICE_MANIFEST) {
                                            // phone15: the voice export package's description file → remember the display name, apply it after import (a name already given on this device is not overwritten)
                                            runCatching {
                                                val j = org.json.JSONObject(String(z.readBytes().let { b -> if (b.size > 65536) b.copyOf(65536) else b }, Charsets.UTF_8))
                                                val vid = j.optString("voice"); val nm = j.optString("name")
                                                if (vid.isNotBlank() && nm.isNotBlank()) importAliases[vid] = nm
                                                // Per-voice config: the export package may carry that voice's config (config field; older export packages do not have it)
                                                if (vid.isNotBlank()) j.optJSONObject("config")?.let { c -> VoiceCfg.decode(c.toString())?.let { importCfgs[vid] = it } }
                                            }
                                        } else if (!e.isDirectory && en in known) save(en, z)
                                        else if (!e.isDirectory && mv2ImportEntry(e.name, z, mv2b, mv2Tick)) { n++; _state.value = _state.value.copy(importDone = n) }
                                    }
                                }
                            }
                        } else if (base in known) {
                            ctx.contentResolver.openInputStream(u)!!.use { save(base, it) }
                        } else if (Mv2Import.identify(disp) != null) {
                            ctx.contentResolver.openInputStream(u)!!.use { mv2ImportEntry(disp, it, mv2b, mv2Tick) }
                            n++; _state.value = _state.value.copy(importDone = n)
                        } else if (base.lowercase().endsWith(".onnx")) {
                            // Compatibility mode: RVC ONNX exported by w-okada voice-changer, written to disk and checked first, then renamed to <voice>_stream_compat.onnx
                            val tmp = File(dir, "compat_import.part")
                            _state.value = _state.value.copy(importName = base)
                            ctx.contentResolver.openInputStream(u)!!.use { i -> tmp.outputStream().use { i.copyTo(it, 1 shl 20) } }
                            val why = ModelStore.checkCompatOnnx(tmp)
                            if (why != null) { tmp.delete(); L.w("Compat import of $base failed: $why"); compatErr = "$base: $why"; continue }
                            val vid = base.substringBeforeLast('.').replace(Regex("[^\\p{L}\\p{N}-]+"), "_").replace("_stream", "").trim('_').ifEmpty { "compat" }
                            val dst = File(dir, "${vid}_stream_compat.onnx")
                            dst.delete()
                            if (!tmp.renameTo(dst)) throw java.io.IOException(tr("改名失败：{0}", dst.name))
                            L.i("compatibility-mode import $base → ${dst.name}")
                            n++; compat++
                            _state.value = _state.value.copy(importDone = n)
                        } else if (base.lowercase().endsWith(".pth")) {
                            // Import RVC .pth directly on the phone: template + weight recipe + calibrated quantization (PthConvert), generating two streaming models, standard tier and power-saving tier
                            pthTried++
                            val why = runCatching { PthConvert.run(ctx, u, base) { s -> _state.value = _state.value.copy(importName = "$base · $s") } }
                                .fold({ n += 2; pthOk++; pthVids += it; _state.value = _state.value.copy(importDone = n); null }, { L.e("pth import of $base failed", it); it.message ?: it.toString() })
                            if (why != null) compatErr = "$base: $why"
                        } else if (base.lowercase().endsWith(".index")) {
                            indexUris += u to base   // wait until all .pth are converted, then pair the voices
                        } else if (!Pieces.RE.matches(base)) {
                            L.w("Skipping unrecognized file: $base")
                        }
                    }
                    for ((u, base) in indexUris) {
                        if (pthTried > 0 && pthVids.isEmpty()) continue   // a .pth in the same batch failed; do not attach the index to another voice; the error has already been reported by the .pth
                        val v = IndexConvert.pickVoice(ctx, base, pthVids)
                        if (v == null) { compatErr = listOfNotNull(compatErr, tr("{0}：不知道属于哪个音色，请和 .pth 一起导入，或把文件名改成含音色名", base)).joinToString("; "); continue }
                        _state.value = _state.value.copy(importName = tr("{0} · 转换检索索引", base))
                        runCatching { IndexConvert.run(ctx, u, v) }
                            .onSuccess { inf -> n++; idxOk++; _state.value = _state.value.copy(importDone = n)
                                idxNotes += if (inf.memCapped) tr("{0} 保留 {1} / {2} 条（本机内存只够这么多）", base, inf.kept, inf.ntotal)
                                    else tr("{0} 保留 {1} / {2} 条", base, inf.kept, inf.ntotal) }
                            .onFailure { L.e("index import of $base failed", it); compatErr = listOfNotNull(compatErr, "$base: ${it.message}").joinToString("; ") }
                    }
                    n
                }
            }
            _state.value = _state.value.copy(importing = false, importName = "")
            val mv2Note = kotlinx.coroutines.withContext(Dispatchers.IO) { mv2BatchMsg(mv2b) }
            for ((vid, nm) in importAliases) if (vid in ModelStore.voices(ctx) && ctx.getSharedPreferences("live", 0).getString("alias_$vid", null).isNullOrBlank()) {
                ModelStore.setVoiceAlias(ctx, vid, nm); L.i("Import: voice $vid display name → $nm (from the export package)")
            }
            vcfgImportDone()

            refreshModels()
            if (result.isSuccess && baseWanted()) { L.w("Base models (HuBERT/RMVPE) still missing after import, prompting to add the official repository"); _state.value = _state.value.copy(baseMissDialog = true) }
            _state.value = _state.value.copy(
                toast = result.fold(
                    { when {
                        idxOk > 0 && pthOk == 0 -> tr("已导入 {0} 个检索索引，在 AI 页「高级」可调检索比例", idxOk) + idxNotes.joinToString("") { "; $it" } + (compatErr?.let { "; " + tr("无法导入：{0}", it) } ?: "")
                        pthOk > 0 -> (if (idxOk > 0) tr("已从 .pth 生成 {0} 个音色（含检索索引）", pthOk) + idxNotes.joinToString("") { "; $it" } else tr("已从 .pth 生成 {0} 个音色（标准档+省电档）；没带 .index，检索功能不可用", pthOk)) + (compatErr?.let { "; " + tr("无法导入：{0}", it) } ?: "")
                        compat > 0 -> tr("已按兼容模式导入 {0} 个音色：录音变声可用，实时较慢只建议高性能机；用 convert_rvc.py 转成流式版会快很多", compat)
                        it > 0 -> tr("已导入 {0} 个模型文件", it) + (compatErr?.let { "; " + tr("无法导入：{0}", it) } ?: "")
                        compatErr != null -> tr("无法导入：{0}", compatErr)
                        else -> tr("没找到模型文件（要选模型 zip 或那几个 .onnx/.bin）")
                    } },
                    { L.e("Model import failed", it); tr("模型导入失败：{0}", it.message) },
                ).let { t -> if (mv2Note == null) t else if (result.getOrNull() == mv2b.ok.size + mv2b.errs.size + (if (mv2b.spkNoConsent) 1 else 0)) mv2Note else "$t; $mv2Note" }
            )
        }
    }

    /** Voice blend: two RVC .pth of the same structure → one new voice (standard + power-saving tier); [t] = share of [b] */
    fun blendPth(a: Uri, b: Uri, t: Float, name: String) {
        if (_state.value.importing) return
        val label = name.trim().ifEmpty { "mix" }
        viewModelScope.launch {
            _state.value = _state.value.copy(importing = true, importDone = 0, importTotal = 2, importName = label)
            val r = withContext(Dispatchers.IO) {
                runCatching { PthConvert.blend(ctx, a, b, t, label) { s -> _state.value = _state.value.copy(importName = "$label · $s") } }
            }
            _state.value = _state.value.copy(importing = false, importName = "")
            refreshModels()
            _state.value = _state.value.copy(toast = r.fold(
                { L.i("Voice blend: ${queryName(a)} × ${1 - t} + ${queryName(b)} × $t → $it"); tr("已混合生成音色 {0}（标准档+省电档）", it) },
                { L.e("Voice blend failed", it); tr("混合失败：{0}", it.message) }))
        }
    }

    /** Pieces of big repository files among the picked files: real name → pieces in order, null = some missing */
    private fun pieces(uris: List<Uri>, known: (String) -> Boolean): Map<String, List<Uri>?> = Pieces.group(uris, { queryName(it).orEmpty() },
        { u -> runCatching { ctx.contentResolver.openAssetFileDescriptor(u, "r")?.use { it.length } }.getOrNull() ?: -1L }).filterKeys(known)
    private fun joined(l: List<Uri>): java.io.InputStream =
        java.io.SequenceInputStream(java.util.Collections.enumeration(l.map { ctx.contentResolver.openInputStream(it)!! }))

    private fun queryName(u: Uri): String? = runCatching {
        ctx.contentResolver.query(u, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
    }.getOrNull()

    /** Settings page "Re-import models" entry: clears half-written files, then runs again */
    fun reimportModels() {
        if (_state.value.importing) return
        viewModelScope.launch {
            _state.value = _state.value.copy(importing = true, importDone = 0,
                importTotal = 0, importName = tr("正在准备…"))
            val copied = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching {
                    ModelStore.ensureExtractedFromAssets(ctx) { d, t, n ->
                        _state.value = _state.value.copy(
                            importDone = d, importTotal = t, importName = n)
                    } + TtsAssetStore.ensureExtractedFromAssets(ctx) { d, t, n ->
                        _state.value = _state.value.copy(
                            importDone = d, importTotal = t, importName = n)
                    }
                }.getOrElse { -1 }
            }
            _state.value = _state.value.copy(importing = false, importName = "")
            refreshModels()
            refreshTtsModels()
            _state.value = _state.value.copy(
                toast = if (copied > 0) tr("已导入 {0} 个模型文件", copied) else tr("模型已是最新")
            )
        }
    }

    fun refreshModels() {
        val dir = ModelStore.modelDir(ctx)
        runCatching { refreshVoices() }
        val st = ModelStore.status(ctx)
        L.i("models dir=${dir.absolutePath} ready=${st.ready} " +
            st.items.joinToString(", ") { "${it.name}=${if (it.present) "${it.sizeBytes / 1048576}MB" else "missing"}" })
        _state.value = _state.value.copy(
            modelDir = dir.absolutePath,
            modelItems = st.items,
            modelsReady = st.ready,
        )
    }

    fun setPitch(v: Float) {
        val x = (Math.round(v.coerceIn(-24f, 24f) * 10f) / 10f)
        prefs.edit().putFloat("pitch", x).apply(); _state.value = _state.value.copy(pitchShift = x)
    }
    /** File pitch-shift pref: older versions stored an Int, newer ones store a Float; an old integer value is migrated as-is to a float */
    private fun readPitchPref(): Float {
        val raw = prefs.all["pitch"]
        return when (raw) {
            is Float -> raw
            is Int -> raw.toFloat().also { prefs.edit().remove("pitch").putFloat("pitch", it).apply() }
            is Long -> raw.toFloat().also { prefs.edit().remove("pitch").putFloat("pitch", it).apply() }
            else -> 0f
        }.coerceIn(-24f, 24f)
    }
    fun setIndexRate(v: Float) { prefs.edit().putFloat("indexRate", v).apply(); _state.value = _state.value.copy(indexRate = v) }
    fun setProtect(v: Float) { prefs.edit().putFloat("protect", v).apply(); _state.value = _state.value.copy(protect = v) }
    fun setSid(v: Int) { prefs.edit().putInt("sid", v).apply(); _state.value = _state.value.copy(sid = v) }
    fun setOverlap(v: Int) { prefs.edit().putInt("overlap", v).apply(); _state.value = _state.value.copy(overlap = v) }
    fun setUseIndex(v: Boolean) { prefs.edit().putBoolean("useIndex", v).apply(); _state.value = _state.value.copy(useIndex = v) }
    /** Reset file voice changing parameters to defaults (pitch shift / retrieval / protect / speaker / overlap / threads) */
    fun resetFileParams() {
        prefs.edit().remove("pitch").remove("indexRate").remove("protect").remove("sid").remove("overlap").remove("useIndex").remove("threads").apply()
        _state.value = _state.value.copy(pitchShift = 0f, indexRate = 0.3f, protect = 0.33f, sid = 0, overlap = 64, useIndex = true, threads = 0)
    }
    fun setThreads(v: Int) { prefs.edit().putInt("threads", v).apply(); _state.value = _state.value.copy(threads = v) }

    // ------------------------------------------------ QQ voice relay

    /** Switch "play out loud automatically while QQ is recording". The accessibility service must still be enabled manually in system settings. */
    fun setQqAutoSend(v: Boolean) {
        prefs.edit().putBoolean("qqAutoSend", v).apply()
        VoiceSender.setArmedState(v)
        _state.value = _state.value.copy(qqAutoSend = v)
        L.i("QQ voice relay = $v (accessibility service running=${QqWatchService.running})")
    }

    /**
     * Refreshes the accessibility service enabled state (called on returning from the settings page).
     *
     * Uses Settings.Secure to query the system settings rather than only looking at QqWatchService.running:
     * the latter is an in-process static flag, which is false when the App is reopened after the system reclaimed the process,
     * so the UI shows "not enabled" although accessibility is clearly on.
     */
    fun refreshQqWatchState() {
        val on = isQqWatchEnabled() || QqWatchService.running
        if (on && _state.value.qqAutoSend) VoiceSender.armed = true
        _state.value = _state.value.copy(
            qqWatchEnabled = on,
            qqPendingName = VoiceSender.pendingFile?.name,
            qqPlaying = VoiceSender.isPlaying,
        )
    }

    /** Whether this service's QQ watcher is enabled in the system "Accessibility" list */
    private fun isQqWatchEnabled() = accessibilityOn(QqWatchService::class.java)
    private fun accessibilityOn(service: Class<*>): Boolean {
        val want = ctx.packageName + "http://x/" + service.name
        val want2 = ctx.packageName + "/" + service.name
        val flat = runCatching {
            android.provider.Settings.Secure.getString(
                ctx.contentResolver,
                android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
            )
        }.getOrNull()
        if (flat.isNullOrBlank()) return false
        val hit = flat.split(":").any { it.equals(want2, ignoreCase = true) || it.equals(want, ignoreCase = true) }
        L.i("Accessibility list: $flat -> hit=$hit")
        return hit
    }

    /** Sets the audio just synthesized as "pending to send" */
    fun armQqPending(file: File) {
        VoiceSender.arm(file)
        _state.value = _state.value.copy(qqPendingName = file.name)
    }

    /** Refreshes the headset detection result (called after plugging/unplugging a headset / connecting/disconnecting Bluetooth) */
    fun refreshHeadsetState() {
        _state.value = _state.value.copy(
            qqHeadsetOn = VoiceSender.hasHeadset(ctx),
            qqHeadsetName = VoiceSender.headsetName(ctx),
        )
    }

    // ---------------- Test build: Shizuku mic injection ----------------

    fun refreshInjectState() {
        val inj = com.taocrypt.micmask.inject.MicInjector
        val txt = when {
            inj.cableMode -> tr("音频线模式（在 App 内变声，不需要 Shizuku 或 Root）")
            inj.privMode -> tr("系统权限模式（App 自带音频路由权限）") + (if (inj.binder != null) tr("，注入服务：") + inj.ping() else "")
            inj.rootMode -> if (inj.rootOk) tr("Root 已授权") + (if (inj.binder != null) tr("，注入服务：") + inj.ping() else "") else tr("Root 未授权（在 Magisk / KernelSU / APatch 里允许 MicMask）")
            !inj.shizukuRunning() -> tr("Shizuku 未运行（先装 Shizuku 并用无线调试启动）")
            !inj.shizukuPermitted() -> tr("Shizuku 已运行，未授权本 App")
            else -> tr("Shizuku 已授权") + (if (inj.binder != null) tr("，注入服务：") + inj.ping() else "")
        }
        // round5: a target may have a user (package@userId)
        val uids = com.taocrypt.micmask.inject.TargetSpec.tokens(_state.value.qqInjectTarget)
            .joinToString { t -> val tg = inj.resolveTargets(ctx, t); if (tg.uids.isEmpty()) tr("{0} 未安装", t) else "uid=" + tg.uids.joinToString("/") }
        _state.value = _state.value.copy(
            speakerMode = !inj.shizukuGranted(),
            qqShizuku = txt + tr("\n目标：{0}", uids) + "\nAndroid ${android.os.Build.VERSION.RELEASE} (API ${android.os.Build.VERSION.SDK_INT}) ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}",
            qqInjectMsg = VoiceSender.injectMessage,
        )
    }

    fun toast(msg: String) { _state.value = _state.value.copy(toast = msg) }
    /** test19: import failure dialog (shared by all 'import from file' entry points: rack, skin, preset, JamesDSP preset, script, backing track, sound effect) */
    fun importFailed(title: String, reason: String) { _state.value = _state.value.copy(importFail = title to reason) }
    fun dismissImportFail() { _state.value = _state.value.copy(importFail = null) }

    /** Unconditional stop (for the floating window/notification): ignores state, always sends DISARM */
    fun stopAll() {
        bench.sessionChanged()
        stopSoundLocal(); stopPreview()
        // User stop: also clean up other (orphan) injection processes; when not connected to the injection service (e.g. reopened after the App was cleaned up), end all injection processes
        com.taocrypt.micmask.inject.MicInjector.stopLive(ctx)
        LiveService.stop(ctx)
        SpeakerSfx.stopSfx(); letGo()
        _state.value = _state.value.copy(liveOn = false, micOff = false, talking = false, liveMsg = tr("已停止"), sfxPlaying = null)
        L.i("UI stop (floating window)")
    }

    /** Whether speaker mode is in use (no Shizuku authorization) */
    fun speakerMode(): Boolean = !com.taocrypt.micmask.inject.MicInjector.shizukuGranted().also { g ->
        if (_state.value.speakerMode == g) _state.value = _state.value.copy(speakerMode = !g)
    }


    // ---------------- Record-and-play (speaker mode): hold to record a sentence → release to convert → set as the floating ball's pending item ----------------
    private var clipEngine: LiveRvc? = null
    /** What [clipEngine] was built with; anything else needs a new one */
    private var clipEngineKey: List<Any?> = emptyList()
    private val clipEngineLock = Any()

    /** The AI for recordings, loaded; it stays in memory for the next one. Blocking */
    private fun clipAi(voice: String, progress: (String) -> Unit): LiveRvc = synchronized(clipEngineLock) {
        // Nobody waits for the single pieces of a whole sentence: 0.5 s pieces take the least computing
        val tu = _state.value; val tier = if (tu.sendLater) 2 else tu.aiTier; val key = listOf(voice, tier, tu.aiFeatTh, tu.aiSynTh, aiTuneVoc() and LiveRvc.FCPE_FLAG.inv(), aiPhaseLock())
        if (clipEngineKey != key) { clipEngine?.release(); clipEngine = null }   // a released engine can't be used again
        val e = clipEngine ?: LiveRvc { canon -> ModelStore.engineLocate(ctx, voice, canon) }
            .also { it.pickCache = File(ctx.filesDir, "pick_clip_$voice.txt"); it.phaseLock = aiPhaseLock(); clipEngine = it; clipEngineKey = key }
        e.tune(tier, tu.aiGate, tu.aiFeatTh, tu.aiSynTh); e.setVocoder(aiTuneVoc())
        e.load(progress); e
    }
    private fun warmClipAi() { val voice = ModelStore.currentVoice(ctx) ?: return
        viewModelScope.launch(Dispatchers.Default) { runCatching { clipAi(voice) {} }.onFailure { L.w("Loading the AI ahead of time failed, trying again afterwards: ${it.message}") } } }

    /** [mode] as in [clipStop]. The AI loads while you speak, so it is ready when you let go */
    fun clipStart(mode: Int) {
        if (_state.value.clipBusy || _state.value.recording) return
        if (!_state.value.sendLater) startRecording()
        else if (!com.taocrypt.micmask.inject.MicInjector.takeStart(TAKE_S)) return toast(tr("先开始实时变声"))
        else takeJob = viewModelScope.launch {
            val t0 = android.os.SystemClock.elapsedRealtime(); var ms = 0L
            while (ms < TAKE_S * 1000L) { _state.value = _state.value.copy(recording = true, recElapsedMs = ms); kotlinx.coroutines.delay(200); ms = android.os.SystemClock.elapsedRealtime() - t0 }
            clipStop(mode)
        }
        if (mode == 0) warmClipAi()
    }

    fun clipCancel() {
        val t = takeJob ?: return cancelRecording()
        t.cancel(); takeJob = null; _state.value = _state.value.copy(recording = false, recElapsedMs = 0L)
        com.taocrypt.micmask.inject.MicInjector.takeDrop()
    }

    // ---- Talk first, send later
    private val TAKE_S = 60
    // shortcut: the AI starts when you let go and takes one sentence at a time; if long sentences come too late, convert the pieces while you still speak
    /** Runs while a sentence is recorded in the injection process */
    private var takeJob: kotlinx.coroutines.Job? = null
    /** The session is over: nothing is held or recorded any more */
    private fun letGo() { held = false; if (takeJob != null) clipCancel() }
    private fun takeDone(mode: Int) {
        takeJob?.cancel(); takeJob = null
        _state.value = _state.value.copy(recording = false, recElapsedMs = 0L, clipBusy = true, clipStage = tr("读取录音"), clipProgress = 0f)
        viewModelScope.launch {
            kotlinx.coroutines.delay(300)   // as with push to talk: the last word isn't cut
            val x = withContext(Dispatchers.IO) { com.taocrypt.micmask.inject.MicInjector.takeStop() }
            if (x == null || x.size < SoundBoard.SR * 6 / 10) _state.value = _state.value.copy(clipBusy = false, clipStage = "", toast = tr("太短了，按住多说一会儿"))
            else clipConvert(mode, autoPlay = false, again = false, take = x)
        }
    }
    /** Can be changed while running too: starts the channel anew */
    fun setAiLater(on: Boolean) {
        if (on == _state.value.aiLater) return
        prefs.edit().putBoolean("ai_later", on).apply()
        L.i("UI talk first, send later → $on")
        fun set() {
            _state.value = _state.value.copy(aiLater = on)
            // its models would stay in memory next to those of the injection process
            if (!on) viewModelScope.launch(Dispatchers.Default) { synchronized(clipEngineLock) { clipEngine?.release(); clipEngine = null; clipEngineKey = emptyList() } }
        }
        if (_state.value.liveOn && _state.value.liveMode == 0) restartMuted { set() } else set()
    }
    /** Stops, changes what only counts from the start, and starts again. Muted in between, or the apps would get the real voice for that moment */
    private fun restartMuted(change: () -> Unit) = viewModelScope.launch {
        val inj = com.taocrypt.micmask.inject.MicInjector; val was = inj.muted
        suspend fun mute(on: Boolean) { if (!was) { withContext(Dispatchers.IO) { inj.setMuted(ctx, on) }; _state.value = _state.value.copy(liveMuted = on) } }
        mute(true); if (inj.liveOn || _state.value.liveOn) toggleLive()
        var w = 0; while (inj.liveOn && w < 30 || _state.value.qqSelfTesting && w < 300) { w++; kotlinx.coroutines.delay(100) }   // the self-test ends by withdrawing whatever is injected
        kotlinx.coroutines.delay(300); change()
        if (!_state.value.liveOn) toggleLive()
        w = 0; while (_state.value.liveOn && !inj.liveOn && w++ < 240) kotlinx.coroutines.delay(250)
        // didn't start: stays muted, the message says so
        if (inj.liveOn) { kotlinx.coroutines.delay(500); mute(false) } else if (!was) alarm(tr("没能重新开始。「静音」仍开着：手机麦克风保持关闭，直到你关掉它"))
    }

    /** mode 0 = AI voice, 1 = pitch (pitch shift + pitch page effects) */
    /** @param autoPlay play out loud directly on release from the home page; the floating window passes false and plays manually instead */
    fun clipStop(mode: Int, autoPlay: Boolean = true) {
        if (!_state.value.recording) return
        if (takeJob != null) return takeDone(mode)
        val r = recorder.stop()
        _state.value = _state.value.copy(recording = false, recElapsedMs = 0L, recLevel = 0f)
        if (r == null) { _state.value = _state.value.copy(toast = tr("太短了，按住多说一会儿")); return }
        clipRaw = r.file.absolutePath; clipSigDone = null
        clipConvert(mode, autoPlay, again = false)
    }

    // Original voice for record-and-play: keep the latest recording so that after switching voice/preset it can be converted again without recording again
    private var clipRaw: String? = null
    /** The last recording with only the user's voice left, and what it was made from: changing a slider must not run voice focus again */
    private var clipAlone: Pair<String, ShortArray>? = null
    private var clipSigDone: String? = null

    /** Signature of the current conversion parameters: AI = voice + pitch + tier, Basic = pitch + effects */
    private fun clipSig(mode: Int): String {
        val st = _state.value
        val out = "${st.outHp}|${st.outLp}|${st.outHum}|${st.outCut}|${st.outNotch}|${st.outMax}|${st.outNorm}|${st.outComp}|${st.outFmt}|${st.outBits}|${st.micIn}|${st.micSim}|${st.maxPriv}|${st.maskRedundant}|${st.hideSpeech}|${st.flow.rhythm}|${st.flow.maxDelay}|${st.flow.speed}|${st.flow.air}|${st.flow.airDb}|${if (focusOn()) AlkoveStore.printTime(ctx) ?: 0 else ""}"
        return if (mode == 0) "0|$out|${ModelStore.currentVoice(ctx)}|${prefs.getFloat("ai_semis", 0f)}|${st.aiTier}|${st.aiGate}|${st.aiFeatTh}|${st.aiSynTh}|${aiIndex()}|${com.taocrypt.micmask.inject.Expression.forAi(st.expr).encode()}"
        else "1|$out|${st.pauseShuffle}|${st.pitchSemis}|${st.fx.joinToString(",")}|${st.expr.encode()}"
    }

    /** The last conversion as the library stores it */
    private var clipPlain: Pair<ShortArray, RecInfo>? = null
    /** Equal = sounds like the same person: voice and pitch of the AI, everything that shapes the voice in Basic, the synthetic voice in Speech */
    fun voiceKey(mode: Int): String { val st = _state.value
        return when (mode) { 0 -> "ai|${ModelStore.currentVoice(ctx)}|${prefs.getFloat("ai_semis", 0f)}"
            3 -> st.speechModels.filter { it.kind != com.taocrypt.micmask.speech.SpeechKind.ASR }.let { l -> l.firstOrNull { it.rel == st.speechCfg.voice } ?: l.firstOrNull() }.let { "tts|${it?.rel}|${st.speechCfg.sid}" }
            else -> "basic|" + Integer.toHexString("${st.pitchSemis}|${st.fx.joinToString(",")}|${st.expr.encode()}".hashCode()) } }
    /** Voice and settings of [mode] in words, for the details of a recording */
    private fun describe(mode: Int): RecInfo { val st = _state.value; val now = System.currentTimeMillis()
        if (mode == 0) { val v = ModelStore.currentVoice(ctx).orEmpty()
            return RecInfo(RecInfo.AI, voiceLabel(v), voiceKey(0), listOf(tr("音高 {0}", prefs.getFloat("ai_semis", 0f)), tr("检索 {0}%", (aiIndex() * 100).toInt()), tr("共鸣 {0}", aiFormant())).joinToString("\n"), "", now) }
        val set = com.taocrypt.micmask.inject.FxSpec.ALL.filter { it.group != com.taocrypt.micmask.inject.FxSpec.G_HIDDEN && st.fx.getOrNull(it.idx) != null && st.fx[it.idx] != it.def }
            .map { s -> val v = st.fx[s.idx]; tr(s.label) + ": " + if (s.unit == "%") "${(v * 100).toInt()}%" else "%.2f".format(java.util.Locale.US, v).trimEnd('0').trimEnd('.') + " " + s.unit.filter { it != 'q' } }
        return RecInfo(RecInfo.BASIC, tr(st.fxPreset), voiceKey(1), (listOf(tr("音高 {0}", st.pitchSemis)) + set).joinToString("\n"), "", now) }

    // ---- recording library
    fun saveClip() { clipPlain?.let { (pcm, i) -> _state.value = _state.value.copy(recDraft = RecDraft(pcm, i, defaultRecName(i))) } ?: toast(tr("先录一段")) }
    private fun defaultRecName(i: RecInfo) = (i.voice.ifEmpty { tr("录音") } + " " + SimpleDateFormat("MM-dd HH.mm.ss", Locale.US).format(Date()))
    /** A finished file (AI file conversion, text to speech page) → library */
    fun saveFile(f: File, source: String, voice: String, lang: String = "", text: String = "") { viewModelScope.launch {
        val r = withContext(Dispatchers.IO) { runCatching { Wav.read(f).let { SoundBoard.to48k(it.samples, it.samples.size, it.sampleRate) } } }
        r.onSuccess { i -> val info = RecInfo(source, voice, "$source|$voice", "", lang, System.currentTimeMillis(), text = text); _state.value = _state.value.copy(recDraft = RecDraft(i, info, defaultRecName(info))) }
            .onFailure { L.e("Library: reading the file failed", it); toast(tr("保存失败：{0}", it.message)) } } }
    fun dropDraft() { _state.value = _state.value.copy(recDraft = null) }
    fun keepDraft(name: String, group: String, tags: String, lang: String, cover: Boolean, talk: Boolean) { val d = _state.value.recDraft ?: return; dropDraft()
        viewModelScope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { SoundBoard.saveRecording(ctx, group.ifBlank { tr("我的录音") }, name, d.pcm, d.info.copy(tags = RecInfo.tags(tags), lang = lang, cover = cover, talk = talk)) } }
            _state.value = _state.value.copy(sounds = SoundBoard.list(ctx), toast = r.fold({ tr("已存到录音库：{0}", it.name) }, { L.e("Library: saving failed", it); tr("保存失败：{0}", it.message) }))
        } }
    fun setRecFilter(f: RecFilter) { _state.value = _state.value.copy(recFilter = f) }
    fun setSoundInfo(s: SoundBoard.Sound, i: RecInfo) { runCatching { SoundBoard.setInfo(s, i) }.onFailure { toast(tr("保存失败：{0}", it.message)) }; refreshSounds() }
    fun editRecording(s: SoundBoard.Sound, name: String, group: String, i: RecInfo) {
        val n = SoundBoard.safe(name); val g = SoundBoard.safe(SoundBoard.REC + group.removePrefix(SoundBoard.REC).ifBlank { tr("我的录音") })
        if (!SoundBoard.rename(s, n, g)) { toast(tr("重名或无法改名")); return }
        setSoundInfo(SoundBoard.Sound(g, n, File(File(SoundBoard.dir(ctx), g), "$n.pcm")), i)
    }

    // ---- "Speak": typed text in a synthetic voice, in every mode
    private val speakLock = kotlinx.coroutines.sync.Mutex()
    private val speakJobs = ArrayList<kotlinx.coroutines.Job>()
    private var speakIdle: kotlinx.coroutines.Job? = null
    fun setSpeak(voice: String = _state.value.speakVoice, speed: Float = _state.value.speakSpeed, sid: Int = _state.value.speakSid) {
        prefs.edit().putString("speak_voice", voice).putFloat("speak_speed", speed).putInt("speak_sid", sid).apply(); _state.value = _state.value.copy(speakVoice = voice, speakSpeed = speed, speakSid = sid) }
    fun setQuick(q: QuickUi) { prefs.edit().putString("speak_lang", q.lang).putString("speak_sound", q.sound).putBoolean("speak_now", q.now).apply(); _state.value = _state.value.copy(quick = q) }
    private suspend fun plan(text: String): List<com.taocrypt.micmask.speech.Utter> { val st = _state.value; val voices = st.speechModels.filter { it.kind != com.taocrypt.micmask.speech.SpeechKind.ASR }
        if (voices.isEmpty()) error(tr("还没有语音：先在下面导入一个"))
        val cues = st.sounds.flatMap { s -> RecInfo.tags(s.info?.cue.orEmpty()).map { it to s.id } }
        return withContext(Dispatchers.Default) { com.taocrypt.micmask.speech.QuickPlan.of(text, com.taocrypt.micmask.speech.QuickText.get(ctx), voices, voices.firstOrNull { it.rel == st.speakVoice }, st.quick.lang, cues) } }
    /** What was made last, so that the same words, and those prepared while typing, are heard at once. In memory only, until [Speaker] is released */
    private val made = LinkedHashMap<String, ShortArray>(16, 0.75f, true)
    private fun make(u: com.taocrypt.micmask.speech.Utter, st: UiState): ShortArray =
        if (u.rec != null) pcmOf(st.sounds.firstOrNull { it.id == u.rec } ?: error(tr("录音不见了"))) else read(u, st)
    private val reading = Any()
    /** One at a time: "Speak now" waits for the sentence that is still being prepared and takes it, instead of making it a second time */
    private fun read(u: com.taocrypt.micmask.speech.Utter, st: UiState): ShortArray = synchronized(reading) {
        val v = u.voice!!; val sid = if (v.rel == st.speakVoice) st.speakSid else 0
        val key = "${v.rel}|$sid|${st.speakSpeed}|${st.quick.sound}|${u.text}"; synchronized(made) { made[key] }?.let { return it }
        var x = com.taocrypt.micmask.speech.Speaker.say(ctx, v, u.text, sid, st.speakSpeed, u.marked)
        if (st.quick.sound.isNotEmpty()) x = com.taocrypt.micmask.speech.Speaker.sound(ctx, x, ModelStore.locate(ctx, ModelStore.mv2Emb(st.quick.sound)) ?: error(tr("克隆的声音不见了，请重新选一个")))
        val g = com.taocrypt.micmask.speech.QuickPlan.gain(RecInfo.loudness(x)); x = ShortArray(x.size) { (x[it] * g).toInt().coerceIn(-32768, 32767).toShort() }
        synchronized(made) { made[key] = x; while (made.size > 12) made.remove(made.keys.first()) }
        x
    }
    private fun speakLater() { speakIdle?.cancel(); speakIdle = viewModelScope.launch(Dispatchers.IO) { kotlinx.coroutines.delay(60_000); com.taocrypt.micmask.speech.Speaker.release(); synchronized(made) { made.clear() }
        withContext(Dispatchers.Main) { if (_state.value.quick.hear == 0) { ear?.second?.close(); ear = null } } } }
    private fun speakError(e: Throwable) = when { e is com.taocrypt.micmask.speech.QuickPlan.NoVoice -> toast(when (e.lang) { "ar" -> tr("这段是阿拉伯文，需要一个阿拉伯语语音"); "fr" -> tr("还没有能读法语的语音"); else -> tr("还没有能读英语的语音") }); else -> { L.e("Speak failed", e); toast(tr("朗读失败：{0}", e.message)) } }
    private val speakTurn = kotlinx.coroutines.sync.Mutex()
    /** [live] = into the call, sentence by sentence as they are ready, one text after the other; else into the library */
    fun speak(text: String, live: Boolean) {
        speakIdle?.cancel(); speakAhead?.cancel(); speakJobs.removeAll { it.isCompleted }; val st = _state.value
        speakJobs += viewModelScope.launch { speakTurn.withLock { try {
            _state.value = _state.value.copy(speakBusy = true)
            val all = plan(text); val parts = ArrayList<ShortArray>()
            for (u in all) { val x = withContext(Dispatchers.IO) { make(u, st) }; if (live) speakJobs += viewModelScope.launch { sayLive(tr("朗读"), x) } else parts += x }
            if (!live) { val v = all.firstNotNullOfOrNull { it.voice }; val gap = ShortArray(SoundBoard.SR / 8)
                val pcm = parts.reduceOrNull { a, b -> a + gap + b } ?: error("no sound")
                val i = RecInfo(RecInfo.TTS, v?.name.orEmpty(), "tts|${v?.rel}|${if (v?.rel == st.speakVoice) st.speakSid else 0}|${st.quick.sound}", tr("语速 {0}×", "%.2f".format(Locale.US, st.speakSpeed)), all.mapNotNull { it.voice?.lang }.distinct().singleOrNull().orEmpty(), System.currentTimeMillis(), text = text.trim())
                _state.value = _state.value.copy(recDraft = RecDraft(pcm, i, text.trim().take(30))) }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Throwable) { speakError(e) } finally { _state.value = _state.value.copy(speakBusy = false); speakLater() } } }
    }
    private var speakAhead: kotlinx.coroutines.Job? = null
    /** While you type: shows how Lebanese is read, and makes the sound so that it is ready when you tap. Not while an AI voice needs the processor */
    fun speakTyped(text: String) {
        speakAhead?.cancel(); val st = _state.value
        speakAhead = viewModelScope.launch { try {
            val all = if (text.isBlank()) emptyList() else plan(text)
            _state.value = _state.value.copy(quick = _state.value.quick.copy(read = if (text.any { it in 'a'..'z' || it in 'A'..'Z' }) all.filter { it.marked }.joinToString(" ") { it.text } else ""))
            if (all.isEmpty() || text.length > 200 || st.speakBusy || st.liveOn && st.liveAi) return@launch
            speakIdle?.cancel(); withContext(Dispatchers.IO) { for (u in all) if (u.rec == null) { kotlinx.coroutines.yield(); make(u, st) } }; speakLater()
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Throwable) { L.w("Preparing the typed text failed: ${e.javaClass.simpleName}") } }
    }
    // ---- dictating: what you say becomes text in the "Speak" panel, and a synthetic voice can say it at once
    /** The recogniser used last, with its key, so that the next sentence doesn't wait for it; goes with the voices after a minute */
    private var ear: Pair<String, com.taocrypt.micmask.speech.Transcriber>? = null
    @Volatile private var hearStop = false
    private fun quick(f: (QuickUi) -> QuickUi) { _state.value = _state.value.copy(quick = f(_state.value.quick)) }
    fun heardTaken() = quick { it.copy(heard = "") }
    /** Starts listening, or ends it and writes. In a call the injection process listens, and the others hear nothing meanwhile */
    fun dictate() {
        val q = _state.value.quick; if (q.hear == 1) { hearStop = true; return }; if (q.hear != 0) return
        val asr = com.taocrypt.micmask.speech.SpeechModels.asrFor(com.taocrypt.micmask.speech.SpeechModels.list(ctx), q.lang, speechPrefs().asr) ?: return toast(sendCheck.noAsr())
        val inj = com.taocrypt.micmask.inject.MicInjector; val live = _state.value.liveOn; val mute = live && !_state.value.micOff
        if (_state.value.recording || takeJob != null) return
        if (mute) setMicOff(true)   // before the take starts, so that nothing of it goes out
        if (live && !inj.takeStart(TAKE_S)) { if (mute) setMicOff(false); return toast(tr("先开始实时变声")) }
        hearStop = false; quick { it.copy(hear = 1) }; speakIdle?.cancel()
        viewModelScope.launch { try {
            val key = asr.rel + "|" + q.lang
            val load = this.async(Dispatchers.IO) { ear?.takeIf { it.first == key }?.second ?: run { ear?.second?.close(); ear = null; com.taocrypt.micmask.speech.SpeechModels.vadFile(ctx)
                com.taocrypt.micmask.speech.Transcriber(com.taocrypt.micmask.speech.SpeechModels.root(ctx), asr, q.lang).also { ear = key to it } } }
            val x = withContext(Dispatchers.IO) {
                if (!live) MeanVc2Speaker.record({ hearStop }, TAKE_S) { _, _ -> }
                else { var ms = 0; while (!hearStop && ms < TAKE_S * 1000 && inj.liveOn) { kotlinx.coroutines.delay(50); ms += 50 }; sendCheck.to16k(inj.takeStop() ?: ShortArray(0)) } }
            if (mute) setMicOff(false)
            quick { it.copy(hear = 2) }
            val t = withContext(Dispatchers.IO) { load.await().text(x).joinToString(" ") { it.text }.trim() }
            if (t.isEmpty()) toast(tr("没听出有人说话")) else if (q.now) speak(t, live = true) else quick { it.copy(heard = t) }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Throwable) { L.w("Dictating failed: ${e.javaClass.simpleName}"); if (mute && _state.value.micOff) setMicOff(false); toast(tr("没写成：{0}", e.message)) }
        finally { quick { it.copy(hear = 0) }; speakLater() } }
    }
    /** The synthetic voice gets the sound of a recording: its voiceprint is saved like one of "Extract voice" and chosen */
    fun soundFrom(s: SoundBoard.Sound) {
        mvxBlocked()?.let { return toast(it) }; if (!MeanVc2Store.ready(ctx)) return toast(tr("需要先在「提取音色」页导入 MeanVC2 模型"))
        mvxStopRec = false; mvxCancel = false; mvxMsg.value = null; mvxResult.value = null
        mvxJob = viewModelScope.launch(Dispatchers.IO) {
            try { toast(tr("正在提取音色…")); mvxProcess(sendCheck.to16k(pcmOf(s)), s.name) } catch (t: Throwable) { mvxFail(t) } finally { mvxStage.value = null }
            withContext(Dispatchers.Main) { if (mvxResult.value != null && mvxSave(s.name)) { setQuick(_state.value.quick.copy(sound = mvxSaved)); toast(tr("朗读现在用「{0}」的声音", s.name)) } else mvxMsg.value?.let { toast(it) } }
        }
    }
    /** Cloned voices to choose from: file name to shown name */
    fun cloned(): List<Pair<String, String>> = if (!MeanVc2Store.ready(ctx)) emptyList() else ModelStore.voices(ctx).filter { ModelStore.isMv2(ctx, it) }.map { it to ModelStore.voiceLabel(ctx, it) }
    /** Into the call, after what is still being said there. [still] is asked when its turn comes */
    private suspend fun sayLive(name: String, pcm: ShortArray, gain: Float = _state.value.sfxGain, still: () -> Boolean = { true }) {
        speakLock.lock()
        val f = File(ctx.cacheDir, "speak_${System.nanoTime()}.pcm")
        try { if (!still()) return
            withContext(Dispatchers.IO) { f.writeBytes(java.nio.ByteBuffer.allocate(pcm.size * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN).also { it.asShortBuffer().put(pcm) }.array()) }
            play(SoundBoard.Sound(SoundBoard.REC, name, f), loop = false, gain)
        } finally { f.delete(); speakLock.unlock() }
    }
    private fun sendTake(pcm: ShortArray) { viewModelScope.launch {
        sayLive(tr("先说后发"), pcm, 1f) { _state.value.sendLater.also { toast(if (it) tr("正在发给对方") else tr("变声已停止，这句没有发出")) } }
    } }
    // ---- check before sending, and the written text of recordings
    val sendCheck = SendCheck(ctx)
    fun setAiCheck(on: Boolean) { prefs.edit().putBoolean("ai_check", on).apply(); _state.value = _state.value.copy(aiCheck = on); L.i("UI check before sending → $on") }
    /** The recogniser chosen for Speech mode, or the first one; null = none imported */
    private fun asrModel() = com.taocrypt.micmask.speech.SpeechModels.list(ctx).filter { it.kind == com.taocrypt.micmask.speech.SpeechKind.ASR }.let { l -> l.firstOrNull { it.rel == speechPrefs().asr } ?: l.firstOrNull() }
    private fun check(f: Finished, lang: String = "") = sendCheck.start(f, com.taocrypt.micmask.speech.WordPieces.words(_state.value.bleepWords), asrModel(), speechPrefs().lang.ifEmpty { lang })
    private fun wav48(f: File) = if (f.extension == "wav") Wav.read(f).let { SoundBoard.to48k(it.samples, it.samples.size, it.sampleRate) } else SoundBoard.decode(null, f.path)
    private fun pcmOf(s: SoundBoard.Sound) = java.nio.ByteBuffer.wrap(s.file.readBytes()).order(java.nio.ByteOrder.LITTLE_ENDIAN).asShortBuffer().let { b -> ShortArray(b.remaining()).also { b.get(it) } }
    /** The last recording of "record first, then play" */
    fun checkClip() { val f = _state.value.clipFile ?: return; val raw = clipRaw?.let(::File)?.takeIf { clipSigDone != null && it.exists() }
        check(Finished(f.name, f, own = raw?.let { r -> { wav48(r) } }) { wav48(f) }) }
    /** The input of the last file conversion: gone when another one is loaded */
    private var fileFrom: Pair<File, java.lang.ref.WeakReference<FloatArray>>? = null
    fun checkFile(f: File) { val x = fileFrom?.takeIf { it.first == f }?.second?.get(); check(Finished(f.name, f, own = x?.let { { SoundBoard.to48k(it, it.size, 16000) } }) { wav48(f) }) }
    fun checkSound(s: SoundBoard.Sound) = check(Finished(s.name, text = s.info?.text.orEmpty()) { pcmOf(s) }, s.info?.lang.orEmpty())
    /** Talk first, send later: the sentence waits in the dialog of the app, which comes to the front */
    private fun holdTake(pcm: ShortArray, own: ShortArray) {
        check(Finished(own = { own }, send = { sendTake(pcm) }) { pcm }); toast(tr("这句在 MicMask 里等你检查"))
        runCatching { ctx.startActivity(android.content.Intent(ctx, MainActivity::class.java).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)) }
    }
    /** The text kept with a recording; without one, or [anew], it is written now */
    fun showText(s: SoundBoard.Sound, anew: Boolean = false) {
        val i = s.info ?: RecInfo(); val asr = asrModel(); val again = { showText(s, true) }.takeIf { asr != null && i.source != RecInfo.TTS }
        if (i.text.isNotBlank() && !anew) sendCheck.text.value = TextState(s.name, i.text, again = again)
        else if (asr == null) sendCheck.text.value = TextState(s.name, "", error = sendCheck.noAsr())
        else sendCheck.write(s.name, asr, speechPrefs().lang.ifEmpty { i.lang }, again!!, { pcmOf(s) }) { t -> viewModelScope.launch { if (s.file.exists()) setSoundInfo(s, i.copy(text = t)) } }
    }

    fun stopSpeaking() { speakJobs.forEach { it.cancel() }; speakJobs.clear(); _state.value = _state.value.copy(speakBusy = false); stopSound() }

    // ---- Find my best mask (Basic page): see inject/MaskFinder
    private val maskStop = java.util.concurrent.atomic.AtomicBoolean(false)
    fun maskFindReady() = clipRaw?.let { File(it).exists() } == true && Voiceprint.modelFile(ctx) != null
    fun cancelMaskFind() { maskStop.set(true) }
    fun findBestMask() {
        val raw = clipRaw?.takeIf { File(it).exists() } ?: run { toast(tr("先用「先录音再播放」录一段话")); return }
        val mf = Voiceprint.modelFile(ctx) ?: run { toast(tr("先导入声纹模型 {0}", SpeakerEmbedder.MODEL)); return }
        val st0 = _state.value
        if (st0.maskFind != null) return
        maskStop.set(false)
        _state.value = st0.copy(maskFind = 0f)
        viewModelScope.launch(Dispatchers.Default) {
            val M = com.taocrypt.micmask.inject.MaskFinder
            val r = runCatching {
                val dry = Wav.read(File(raw)).let { SoundBoard.to48k(it.samples, it.samples.size, it.sampleRate) }
                    .let { x -> FloatArray(minOf(x.size, M.SR * M.MAX_S)) { x[it] / 32768f } }
                val srcHz = M.medianHz(dry)
                val base = FxChain.pad(st0.fx)
                val tries = M.variations(base, srcHz, java.security.SecureRandom())
                // what a try sounds like live: its settings plus the emotion layers and privacy switches in use
                fun live(q: FloatArray) = com.taocrypt.micmask.inject.Expression.apply(q.copyOf(), st0.expr)
                    .also { com.taocrypt.micmask.inject.VoicePresets.protect(it, st0.maxPriv, st0.maskRedundant, st0.hideSpeech) }
                SpeakerEmbedder(mf, 2).use { e ->
                    fun emb(x: FloatArray) = SpeakerGate.enrollEmbeddings(e, x, -50f).takeIf { it.isNotEmpty() }?.let { SpeakerGate.meanRef(it).first }
                    val me = emb(dry) ?: error(tr("录音里人声太少，换一段多说几句的"))
                    val seed = java.security.SecureRandom().nextLong()
                    M.best(tries.size, { maskStop.get() }) { k ->
                        val q = live(tries[k])
                        val wet = M.render(dry, q, st0.pitchSemis, seed)
                        val (u, us) = M.undo(q, st0.pitchSemis, srcHz)
                        val back = M.render(wet, u, us, seed)
                        val s = listOfNotNull(emb(wet), emb(back)).takeIf { it.size == 2 }?.maxOf { SpeakerFbank.cosine(me, it) }
                        _state.value = _state.value.copy(maskFind = (k + 1f) / tries.size)
                        s
                    }?.let { (k, s) -> tries[k] to s }
                }
            }
            withContext(Dispatchers.Main) {
                _state.value = _state.value.copy(maskFind = null)
                r.onFailure { L.w("Find my best mask failed: ${it.message}"); toast(tr("没找到：{0}", it.message)) }
                val found = r.getOrNull()
                if (found != null) {
                    val (q, s) = found
                    L.i("Find my best mask: similarity %.2f".format(s))
                    createPreset(1, tr("我的最佳面具"), UserPreset("", 1, st0.pitchSemis, q.toList(), st0.pitchGain, st0.expr.encode()))
                    _state.value = _state.value.copy(clipAnon = s, toast = tr("已保存为预设：相似度 {0} · {1}", "%.2f".format(s), AnonMeter.verdict(s)))
                } else if (r.isSuccess && !maskStop.get()) toast(tr("录音太短，测不出来"))
            }
        }
    }

    private fun clipStale(mode: Int): Boolean =
        clipRaw?.let { File(it).exists() } == true && clipSig(mode) != clipSigDone

    /** Called after the floating window switches voice/preset: if there is an original recording and the parameters changed, convert again (no automatic playback) */
    fun clipReconvertIfStale(mode: Int) {
        val st = _state.value
        if (st.clipBusy || st.recording || st.qqPlaying || !clipStale(mode)) return
        clipConvert(mode, autoPlay = false, again = true)
    }

    /** Floating window ▶: if the parameters changed, first convert again with the current voice/preset and then play, otherwise play directly */
    fun clipPlay(mode: Int) {
        val st = _state.value
        if (st.clipBusy || st.recording) return
        if (clipStale(mode)) clipConvert(mode, autoPlay = true, again = true) else playPendingNow()
    }

    /** [take] = talk first, send later: this sentence instead of the last recording. It goes into the call and is stored nowhere. [plain] = it never was at the microphone, whose settings don't apply */
    private fun clipConvert(mode: Int, autoPlay: Boolean, again: Boolean, take: ShortArray? = null, plain: Boolean = false) {
        val raw = if (take != null) "take ${System.nanoTime()}" else clipRaw ?: return
        val sig = clipSig(mode)
        val st0 = _state.value
        _state.value = st0.copy(clipBusy = true, clipStage = tr("读取录音"), clipProgress = 0f)
        val done = java.util.concurrent.atomic.AtomicBoolean(false)
        // a cover recording keeps the conversation going while this takes long
        val cover = if (again || take != null || st0.flow.coverAfter <= 0f) null else viewModelScope.launch(Dispatchers.IO) { runCatching {
            kotlinx.coroutines.delay(st0.flow.coverAfter.toLong()); if (done.get()) return@runCatching
            val l = coverSounds(mode, st0).map { s -> val b = java.nio.ByteBuffer.wrap(s.file.readBytes()).order(java.nio.ByteOrder.LITTLE_ENDIAN).asShortBuffer(); com.taocrypt.micmask.inject.Clip(ShortArray(b.remaining()).also { b.get(it) }) }
            if (l.isNotEmpty()) SpeakerSfx.cover(l, com.taocrypt.micmask.inject.OutFilter.saved(prefs)) { done.get() }
        }.onFailure { L.w("Cover recording failed: ${it.message}") } }
        viewModelScope.launch {
            val res = kotlinx.coroutines.withContext(Dispatchers.Default) {
                runCatching {
                    val x = if (plain && take != null) take else (take ?: Wav.read(File(raw)).let { SoundBoard.to48k(it.samples, it.samples.size, it.sampleRate) }).let { plain ->
                        val all = com.taocrypt.micmask.inject.MicStage().also { it.set(FxChain.neutral().also { p -> st0.micIn.put(p) }) }.offline(plain)
                        val key = "$raw|${AlkoveStore.printTime(ctx)}|${st0.micIn}"
                        if (!focusOn()) all else clipAlone?.takeIf { it.first == key }?.second ?: run {
                            _state.value = _state.value.copy(clipStage = tr("只保留你的声音"))
                            AlkoveStore.isolate(ctx, all).also { clipAlone = key to it }
                        }
                    }.let { y -> _state.value = _state.value.copy(clipStage = tr("屏蔽词")); withEar(st0) { com.taocrypt.micmask.speech.Bleeper.offline(y, it, st0.bleepTone && mode != 0) } ?: y }
                        .let { y -> if (take == null || plain || st0.alarmMode != 2 || st0.alarmKinds.isEmpty()) y else { com.taocrypt.micmask.speech.SpeechModels.earFiles(ctx, false, true)
                            com.taocrypt.micmask.speech.CedTagger(File(com.taocrypt.micmask.speech.SpeechModels.root(ctx), "tag")).let { t -> try { com.taocrypt.micmask.speech.SoundAlarm.offline(y, telltales(st0), t) } finally { t.close() } } } }
                    val seek = ArrayList<FloatArray>()   // where F1–F4 are to be expected, per 10 ms
                    val changed: ShortArray = if (mode == 0) {
                        val voice = ModelStore.currentVoice(ctx) ?: throw IllegalStateException(tr("还没有音色，先在变声页下载"))
                        _state.value = _state.value.copy(clipStage = tr("加载模型"))
                        val e = clipAi(voice) { m -> _state.value = _state.value.copy(clipStage = m) }
                        // Voice cloning gives 16 kHz; the high tones are added to the whole recording if that is switched on
                        e.bweOffline = if (ModelStore.isMv2(ctx, voice)) BweSr.offlineFiles(ctx) else null
                        e.indexRate = aiIndex(); e.protect = aiProtect()
                        e.rmsFollow = aiRms(); e.formant = aiFormant(); e.formantAlgo = aiFormantAlgo()
                        e.semis = prefs.getFloat("ai_semis", 0f); e.habits = aiHabits()
                        seek += FloatArray(4) { micmask.core.FormantEnvShifter.DEF_HZ[it] * Math.pow(2.0, e.formant / 12.0).toFloat() }
                        _state.value = _state.value.copy(clipStage = tr("AI 变声"))
                        // what the injection process does with the AI voice while it runs live: privacy settings and effects
                        val a = if (take != null) activeFx(st0) else FxChain.neutral().also { com.taocrypt.micmask.inject.Expression.applyAi(it, st0.expr) }.takeIf { it[FxChain.P_LISP] + it[FxChain.P_SLUSH] > 0f }
                        e.offline(x) { p -> _state.value = _state.value.copy(clipProgress = p) }.let { y -> if (a == null) y else
                            com.taocrypt.micmask.inject.MaskFinder.render(FloatArray(y.size) { y[it] / 32768f }, a, 0f, raw.hashCode().toLong(), com.taocrypt.micmask.inject.VoicePresets.privacyOnly(a))
                                .let { f -> ShortArray(f.size) { (f[it].coerceIn(-1f, 1f) * 32767f).toInt().toShort() } } }
                    } else {
                        _state.value = _state.value.copy(clipStage = tr("变调"))
                        val p = com.taocrypt.micmask.inject.Expression.apply(FxChain.pad(st0.fx), st0.expr)
                            .also { it[FxChain.P_HUM] = if (st0.outHum) 1f else 0f; it[FxChain.P_PAUSE_SHUF] = if (st0.pauseShuffle) 1f else 0f
                                com.taocrypt.micmask.inject.VoicePresets.protect(it, st0.maxPriv, st0.maskRedundant, st0.hideSpeech) }
                        // Recordings only: speaking rate and pause length (impossible live), applied to the dry take first
                        var dry = FloatArray(x.size) { x[it] / 32768f }
                        dry = micmask.core.TimeStretch.scalePauses(dry, SoundBoard.SR, p[FxChain.P_PAUSE], p[FxChain.P_PAUSE_MIN])
                        dry = micmask.core.TimeStretch.stretch(dry, SoundBoard.SR, p[FxChain.P_RATE])
                        // same recording → same random voice when re-converting after a slider change
                        var blk = 0
                        val out = com.taocrypt.micmask.inject.MaskFinder.render(dry, p, st0.pitchSemis, raw.hashCode().toLong(), own = st0.contact?.seed) { hz, done ->
                            seek += hz; if (++blk % 50 == 0) _state.value = _state.value.copy(clipProgress = done) }
                        ShortArray(out.size) { (out[it].coerceIn(-1f, 1f) * 32767f).toInt().toShort() }
                    }
                    if (take != null && !plain && mode == 0) takeSt = ModelStore.currentVoice(ctx) to com.taocrypt.micmask.inject.MaskFinder.medianHz(FloatArray(changed.size) { changed[it] / 32768f })
                    val flow = FxChain.neutral().also { p -> st0.flow.put(p); com.taocrypt.micmask.inject.Expression.applyAi(p, st0.expr); com.taocrypt.micmask.inject.VoicePresets.protect(p, st0.maxPriv, st0.maskRedundant, st0.hideSpeech) }.let { com.taocrypt.micmask.inject.FlowCfg.inside(it) }
                    val timed = if (flow.speed == 1f) changed else micmask.core.TimeStretch.stretch(FloatArray(changed.size) { changed[it] / 32768f }, SoundBoard.SR, flow.speed)
                        .let { f -> ShortArray(f.size) { (f[it].coerceIn(-1f, 1f) * 32767f).toInt().toShort() } }
                    val unfiltered = com.taocrypt.micmask.inject.Rhythm(SoundBoard.SR, raw.hashCode().toLong()).also { it.set(flow.rhythm, flow.maxDelay, 1f, flow.stutter, flow.air, flow.airDb) }.offline(timed)
                    if (take != null) { if (_state.value.aiCheck) holdTake(unfiltered, take) else sendTake(unfiltered); return@runCatching null }
                    clipPlain = unfiltered to describe(mode)
                    // the output filter comes last in both modes, as in live voice changing
                    val outF = com.taocrypt.micmask.inject.OutFilter(SoundBoard.SR); val outP = com.taocrypt.micmask.inject.OutFilter.saved(prefs); outF.set(outP)
                    val y = outF.offline(FloatArray(unfiltered.size) { unfiltered[it] / 32768f }, seek)
                        .let { f -> ShortArray(f.size) { Math.round(f[it] * 32767f).coerceIn(-32768, 32767).toShort() } }
                    // How much of the speaker's voiceprint survived (needs the voiceprint model); first 30 s only, to bound the time
                    val anonSim = Voiceprint.modelFile(ctx)?.let { mf ->
                        _state.value = _state.value.copy(clipStage = tr("声纹检测"))
                        val lim = SoundBoard.SR * 30
                        runCatching { SpeakerEmbedder(mf, 2).use { e -> AnonMeter.compare(e, FloatArray(minOf(x.size, lim)) { x[it] / 32768f }, FloatArray(minOf(y.size, lim)) { y[it] / 32768f }) } }
                            .onFailure { L.w("Anonymity check of the recording failed: ${it.message}") }.getOrNull()
                    }
                    val dir = File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "clips").also { it.mkdirs() }
                    dir.listFiles()?.sortedByDescending { it.lastModified() }?.drop(9)?.forEach { it.delete() }
                    val f = File(dir, "clip_${System.currentTimeMillis()}${com.taocrypt.micmask.inject.OutFilter.Formants.inside(outP).mark}.wav")
                    var pk = 1e-6f; for (v in y) pk = maxOf(pk, kotlin.math.abs(v / 32768f))
                    micmask.core.Wav.write(f, FloatArray(y.size) { y[it] / 32768f }, SoundBoard.SR, peak = minOf(0.95f, pk))
                    Triple(f, y.size / SoundBoard.SR.toFloat(), anonSim)
                }
            }
            done.set(true); cover?.join()
            res.onSuccess { r ->
                if (r == null) { _state.value = _state.value.copy(clipBusy = false, clipStage = ""); return@onSuccess }
                val (f, sec, anonSim) = r
                anonSim?.let { L.i("Record-and-play voiceprint similarity %.2f".format(it)) }
                clipSigDone = sig
                armQqPending(f)
                L.i("Record-and-play ${if (mode == 0) "AI" else "Basic"} → ${f.name} %.1fs".format(sec))
                // Play out loud directly after conversion on release (no separate floating ball/playback button needed)
                if (autoPlay) runCatching { playPendingNow() }
                _state.value = _state.value.copy(clipBusy = false, clipStage = "", clipFile = f, clipSeconds = sec, clipAnon = anonSim,
                    toast = when {
                        autoPlay -> tr("转换完成，正在外放")
                        again -> tr("已按当前音色重新转换，点 ▶ 播放")
                        else -> tr("转换完成，点 ▶ 播放")
                    })
            }.onFailure {
                L.e("Record-and-play conversion failed", it)
                _state.value = _state.value.copy(clipBusy = false, clipStage = "", toast = tr("转换失败：{0}", it.message))
            }
        }
    }


    /** The tile or widget was tapped while the app was closed: start now. Shizuku may take a moment to answer */
    fun startIfAsked() {
        if (!QuickStart.take()) return
        viewModelScope.launch {
            var n = 0; while (speakerMode() && n++ < 20) kotlinx.coroutines.delay(250)
            if (!_state.value.liveOn && !com.taocrypt.micmask.inject.MicInjector.liveOn) toggleLive()
        }
    }

    @Volatile private var lastStuckMs = 0L
    fun toggleLive() {
        val inj = com.taocrypt.micmask.inject.MicInjector
        if (!inj.liveOn && !_state.value.liveOn && speakerMode()) {
            L.w("UI start voice changing rejected: Shizuku not authorized / speaker record-and-play mode")
            _state.value = _state.value.copy(toast = if (_state.value.liveMode == 2) tr("外放模式下声卡不可用（需要 Shizuku）") else tr("未授权 Shizuku：当前为录播模式，在变声页按住按钮录一句"))
            return
        }
        if (inj.liveOn || _state.value.liveOn) {
            bench.sessionChanged()
            // Sounds stop together with voice changing: only the display was cleared before, the copy played out loud went on
            stopSound(); letGo()
            inj.stopLive(ctx)
            // Inference is in the shell process and stops with DISARM
            LiveService.stop(ctx)
            _state.value = _state.value.copy(liveOn = false, micOff = false, talking = false, liveMsg = if (inj.muted) tr("已停止。「静音」仍开着：手机麦克风保持关闭，直到你关掉它") else tr("已停止"))
            return
        }
        // alpha.32: this phone's shell is remembered to lack audio routing permission (same device + same authorization mode + same version) → show the explanation directly, do not start injection, log only this one line
        if (inj.shellRouteBlocked(ctx)) {
            L.i("UI start voice changing rejected: remembered that this device's system does not allow shell mic injection (${inj.routeGateMode()}), showing the explanation directly")
            _state.value = _state.value.copy(liveMsg = tr("启动失败：{0}", tr("这台手机的系统不允许 Shizuku / adb 注入麦克风")), shellNoRouteAsk = true)
            return
        }
        // alpha.32: this device is remembered to be a third-party Shizuku-compatible build and autostart does not work either → show the explanation directly, do not start injection, log only this one line
        if (inj.shizukuCompatBlocked(ctx)) {
            L.i("UI start voice changing rejected: remembered that this device has a third-party Shizuku-compatible build (autostart does not work either), showing the explanation directly")
            _state.value = _state.value.copy(liveMsg = tr("启动失败：{0}", tr("当前 Shizuku 不是官方版")), shizukuCompatAsk = true)
            return
        }
        // 2.1.1: the benchmark's thread search is still running in the background → do not compete with the benchmark for the injection process: request the search to stop, and start automatically after the current group finishes
        if (threadTune.deferStart()) {
            L.i("UI start voice changing: thread search in progress, ending the search first and then starting")
            _state.value = _state.value.copy(liveMsg = tr("正在结束后台线程寻优，测完当前这组后自动开始变声…"))
            return
        }
        val src = if (_state.value.liveAec) android.media.MediaRecorder.AudioSource.VOICE_COMMUNICATION else android.media.MediaRecorder.AudioSource.MIC
        if (!scopeAuto() && whitelist().isEmpty()) L.i("UI allowlist is empty: local preview only (target = self)")
        Thread { runCatching { com.taocrypt.micmask.inject.MicInjector.auditPlayAudio() } }.start()
        com.taocrypt.micmask.inject.MicInjector.modeLabel = listOf(tr("AI 变声"), tr("普通变声"), tr("虚拟声卡"), tr("语音转写变声")).getOrNull(_state.value.liveMode)
        if (_state.value.liveMode == 0 && (aiVocoder() == 3 || aiHubNpu()) && npuArch() != null && !npuInstalled()) L.w("UI start live voice changing: NPU selected but the NPU component is missing (possibly deleted by a cleaner app), using CPU this time; please re-download it under AI page 'Advanced'")
        L.i("UI start live voice changing: mode=${com.taocrypt.micmask.inject.MicInjector.modeLabel} recording=${if (_state.value.liveAec) "call (echo cancellation)" else "raw microphone"} semitones=${_state.value.liveSemis} target=${if (scopeAuto()) "auto-detect" else _state.value.qqInjectTarget}")
        bench.sessionChanged()
        _state.value = _state.value.copy(liveOn = true, liveMsg = tr("启动中…"))
        val later = _state.value.sendLater
        var weakSince = 0L; var weakWarned = false   // per session: one alarm when the meter says "still you" for 20 s
        val cb: (String) -> Unit = { msg ->
            val ended = msg.startsWith("已停止") || msg.contains("失败") || msg.startsWith("缺") || msg.startsWith("没找到") || msg.contains("Shizuku") ||
                msg.startsWith("Stopped") || msg.contains("fail", true) || msg.startsWith("Missing") || msg.startsWith("Not found") || msg.startsWith("Couldn't find")
            if (ended && !inj.liveOn) letGo()
            _state.value = _state.value.copy(liveOn = inj.liveOn || !ended, micOff = _state.value.micOff && (inj.liveOn || !ended), talking = held, liveMsg = msg, anonLive = if (ended) null else inj.anonNow,
                heard = if (ended) "" else inj.alarmText(),
                livePerf = if (ended) "" else inj.perfLine, livePerfDetail = if (ended) "" else inj.perfDetail, livePerfFluent = if (ended) null else inj.perfFluent)
            if (ended && !inj.liveOn && (!_state.value.liveAi || later)) LiveService.stop(ctx)
            if (_state.value.liveMode == 3) {
                val n = inj.speechSeq; val lines = _state.value.speechLines
                val line = com.taocrypt.micmask.speech.SpeechLine(n, inj.speechLang, inj.speechText, inj.speechOut, inj.speechWhy)   // the translation follows a moment later
                _state.value = _state.value.copy(speechState = if (ended) "" else inj.speechState,
                    speechLines = if (n > 0 && line.text.isNotEmpty() && line != lines.firstOrNull()) (listOf(line) + lines.dropWhile { it.seq == n && it.text == line.text }).take(20) else lines)
            }
            val an = if (ended) null else inj.anonNow
            if (an == null || an < AnonMeter.MATCH) weakSince = 0L
            else if (weakSince == 0L) weakSince = android.os.SystemClock.elapsedRealtime()
            else if (!weakWarned && android.os.SystemClock.elapsedRealtime() - weakSince >= 20_000L) {
                weakWarned = true; alarm(tr("用现在的设置仍能认出是你：请开启更多声纹保护"))
            }
        }
        inj.startFx = { activeFx() }
        inj.startBleep = { liveBleep() }
        inj.startAlarm = { liveAlarm() }
        if (_state.value.liveAi) {
            if (!LiveRvc.modelPresent(ctx)) {
                L.w("starting AI voice changing: streaming synthesizer model missing (no usable voice), not started")   // round7 N14: refusing to start is also written to the log
                _state.value = _state.value.copy(liveOn = false, liveMsg = tr("缺流式合成器模型，请先在模型页下载或导入实时模型包"))
                return
            }
            // alpha.11: each engine checks its own files. A voiceprint voice only needs the MeanVC2 real-time kit (all 5 files, no HuBERT/RMVPE); an RVC voice only the RVC base models
            if (!engineModelsOk(liveVoiceMv2(), "start AI voice changing")) return
        }
        if (_state.value.liveAi && !later) {
            LiveService.onStop = { stopAll() }
            L.i("Start AI voice changing: post effects=${aiPostFxDesc()}")
            LiveService.start(ctx, liveTarget(), _state.value.liveSemis, src, cb)
        } else {
            LiveService.onStop = { stopAll() }
            // round7 N12: wait until injection really enters LIVE before posting the foreground notification. Previously notifyOnly came first, and when injection failed within a few ms (target set to the system dialer etc.) →
            // the service was stopped before startForeground, and Android 12+ throws ForegroundServiceDidNotStartInTimeException and crashes
            var fgDone = false
            // round7 N13: Basic voice changing with 0 semitones and no effects = the original voice (the user thinks "no effect"); prompt once at start and write it to the log
            val fxNow = activeFx()
            if (_state.value.liveMode == 1 && _state.value.liveSemis == 0f && fxNow.contentEquals(FxChain.neutral().also { it[FxChain.P_OUT] = fxNow[FxChain.P_OUT]; it[FxChain.P_SHUT] = fxNow[FxChain.P_SHUT]; if (_state.value.cable) com.taocrypt.micmask.inject.CableOut.fit(it, _state.value.cableCall) })) {
                L.i("UI Basic voice changing: 0 semitones and no effects, the output is the original voice")
                _state.value = _state.value.copy(toast = tr("半音为 0 且没开音效：声音不会变化"))
            }
            val start = {
                inj.startLive(ctx, liveTarget(), if (_state.value.liveMode == 3 || later) 0f else _state.value.liveSemis,
                    src, external = false, speech = _state.value.liveMode == 3) { msg ->
                    if (!fgDone && inj.liveOn) { fgDone = true; android.os.Handler(android.os.Looper.getMainLooper()).post { LiveService.notifyOnly(ctx) } }
                    cb(msg)
                }
            }
            syncVp()
            if (later) { inj.tuneFocus = 0; warmClipAi() }   // the sentence goes through voice focus here in the app
            // voice focus: its models first, so that people nearby are gone from the first word
            val go = { if (inj.tuneFocus == 0) start() else { viewModelScope.launch { withContext(Dispatchers.IO) { handFocusModels() }; if (_state.value.liveOn) start() }; Unit } }
            if (_state.value.liveMode == 3) speechThenStart(go) else go()
        }
        // speech mode may first spend minutes handing its models over: wait for the session that long
        val waits = if (_state.value.liveMode == 3) 2400 else 60
        viewModelScope.launch {
            repeat(waits) { if (inj.liveOn) { kotlinx.coroutines.delay(600); sendFx(); sendMeterModel(); return@launch }; kotlinx.coroutines.delay(250) }
        }
        if (_state.value.liveMonitor) viewModelScope.launch {
            repeat(waits) { if (inj.liveOn) { kotlinx.coroutines.delay(800); if (_state.value.liveMonitor) inj.setMonitor(true); return@launch }; kotlinx.coroutines.delay(250) }
        }
    }

    // ---------------- Guided phone test (PhoneTestRun): everything it changes is in memory only, never in prefs
    internal class TestSnapshot(val st: UiState, val scopeAuto: Boolean, val live: Boolean)
    internal fun testSnapshot() = TestSnapshot(_state.value, scopeAuto(), _state.value.liveOn)
    /** Mode [mode] with this app as the only target, no ear return and nothing that holds the voice back; Basic voice gets [preset] */
    internal fun testUse(mode: Int, preset: com.taocrypt.micmask.inject.VoicePreset) {
        com.taocrypt.micmask.inject.MicInjector.scopeAuto = false
        val s = _state.value.copy(liveMode = mode, liveAi = mode == 0, liveSemis = if (mode == 0) prefs.getFloat("ai_semis", 0f) else 0f,
            liveMonitor = false, sfxMonFx = false, sfxMonLocal = false, aiLater = false, ptt = false, micOff = false, alarmMode = 0, qqInjectTarget = ctx.packageName)
        _state.value = if (mode != 1) s else s.copy(fx = preset.at(1).toList(), fxPreset = preset.name, pitchSemis = preset.semisAt(1), liveSemis = preset.semisAt(1), pitchGain = 0f, expr = com.taocrypt.micmask.inject.ExprSel())
    }
    /** Stops what the test started and puts the voice changer back. If it ran before, it runs again when the returned job ends, and apps get silence until then */
    internal fun testRestore(b: TestSnapshot): kotlinx.coroutines.Job {
        val inj = com.taocrypt.micmask.inject.MicInjector; val o = b.st
        fun on() = inj.liveOn || _state.value.liveOn
        fun put() {
            inj.scopeAuto = b.scopeAuto
            _state.value = _state.value.copy(liveMode = o.liveMode, liveAi = o.liveAi, liveSemis = o.liveSemis, liveMonitor = o.liveMonitor, sfxMonFx = o.sfxMonFx, sfxMonLocal = o.sfxMonLocal, aiLater = o.aiLater, ptt = o.ptt, micOff = o.micOff, alarmMode = o.alarmMode,
                qqInjectTarget = o.qqInjectTarget, fx = o.fx, fxPreset = o.fxPreset, pitchSemis = o.pitchSemis, pitchGain = o.pitchGain, expr = o.expr, speechLines = o.speechLines)
        }
        val untouched = on() && _state.value.qqInjectTarget == o.qqInjectTarget && inj.scopeAuto == b.scopeAuto
        if (b.live && !untouched && viewModelScope.isActive) return restartMuted { put() }
        if (!(b.live && untouched)) { if (on()) toggleLive(); put() }   // also when the app is being closed: then the voice changer stays off, and says so
        return viewModelScope.launch { }
    }
    /** Lines at the top of the test report */
    internal fun testDevice() = listOf("app ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})", "Android ${android.os.Build.VERSION.RELEASE} (${android.os.Build.VERSION.SDK_INT})",
        "phone ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}",
        "processor " + if (android.os.Build.VERSION.SDK_INT >= 31) "${android.os.Build.SOC_MANUFACTURER} ${android.os.Build.SOC_MODEL}" else android.os.Build.HARDWARE)

    /** When the allowlist is empty use our own package name as a placeholder; voice changing is then only for local preview/ear monitor */
    private fun liveTarget(): String = _state.value.qqInjectTarget.ifBlank { ctx.packageName }


    // ---------------- Custom presets: stored as prefs JSON; shared as a text share code or a .mvscp package ----------------
    private fun loadUserPresets(mode: Int): List<UserPreset> = UserPreset.listFromJson(prefs.getString("user_presets_$mode", "[]"))
    private fun saveUserPresets(mode: Int, l: List<UserPreset>) {
        prefs.edit().putString("user_presets_$mode", UserPreset.listToJson(l)).apply()
        _state.value = _state.value.copy(userPresets = _state.value.userPresets + (mode to l))
    }
    /** On a name clash a version number is appended automatically: name → name (2) → name (3)…, existing presets are not overwritten */
    private fun uniquePresetName(mode: Int, want: String, except: String? = null): String {
        val taken = _state.value.userPresets[mode].orEmpty().map { it.name }.filter { it != except }.toSet() + ContactVoices.VOICE
        if (want !in taken) return want
        val base = Regex("^(.*?) \\((\\d+)\\)$").matchEntire(want)?.groupValues?.get(1) ?: want
        var n = 2
        while ("$base ($n)" in taken) n++
        return "$base ($n)"
    }
    /** The settings of the page as they are now, as a preset called [name]; without the kX rack and the scripts ([wholePreset]) */
    fun currentPreset(mode: Int, name: String, st: UiState = _state.value) =
        if (mode == 2) UserPreset(name, 2, 0f, st.fxCard, card = CardExtra(jdsp = st.jdsp.toJson(), kxOn = st.kxOn && st.kxCur.isNotEmpty(), mix = st.mix))
        else UserPreset(name, 1, st.pitchSemis, st.fx, st.pitchGain, st.expr.encode())
    /** [currentPreset] with everything that has to be saved (reads the kX rack) */
    private fun wholePreset(mode: Int, name: String) = currentPreset(mode, name).let { p -> if (mode != 2) p else p.copy(card = runCatching { captureCard() }.onFailure { L.e("saving a preset: reading the sound card's modules failed", it) }.getOrNull()) }
    /** New profile from [start] (null = the current settings), selected right away so the sliders adjust it */
    fun createPreset(mode: Int, name: String, start: UserPreset?) {
        val p = (start ?: wholePreset(mode, "")).copy(name = uniquePresetName(mode, name.trim().ifEmpty { tr("我的预设") }))
        saveUserPresets(mode, _state.value.userPresets[mode].orEmpty() + p)
        if (start == null) applyFxPreset(mode, p.name, p.fx.toFloatArray()) else applyUserPreset(p)
        toast(tr("已保存「{0}」", p.name))
    }
    /** Overwrite the ★ preset [name] with the current settings */
    fun updateUserPreset(mode: Int, name: String) {
        val p = wholePreset(mode, name)
        saveUserPresets(mode, _state.value.userPresets[mode].orEmpty().map { if (it.name == name) p else it })
        applyFxPreset(mode, name, p.fx.toFloatArray())
        toast(tr("已保存「{0}」", name))
    }
    fun deleteUserPreset(mode: Int, name: String) = saveUserPresets(mode, _state.value.userPresets[mode].orEmpty().filter { it.name != name })
    fun renameUserPreset(mode: Int, old: String, new: String) {
        if (new.isBlank()) return
        val nm = uniquePresetName(mode, new.trim(), except = old)
        saveUserPresets(mode, _state.value.userPresets[mode].orEmpty().map { if (it.name == old) it.copy(name = nm) else it })
        // Everything that refers to the preset by name follows
        val st = _state.value
        if (st.fxBase[mode] == old) _state.value = st.copy(fxBase = st.fxBase + (mode to nm))
        if ((if (mode == 2) st.fxCardPreset else st.fxPreset) == old) applyFxPreset(mode, nm, (if (mode == 2) st.fxCard else st.fx).toFloatArray())
        if (mode == 1) st.appVoices.filterValues { it == old }.keys.forEach { setAppVoice(it, nm) }
    }
    fun applyUserPreset(p: UserPreset) { applyUserPreset(p, null) }
    /** [ext]: external files carried in .mvscp (old .mkx) (path in package → content); null = local preset / text code */
    private fun applyUserPreset(p: UserPreset, ext: Map<String, ByteArray>?) {
        if (p.mode == 1) setPitchSemis(p.semis)
        p.gain?.let { setGain(1, it) }
        p.expr?.let { setExpr(com.taocrypt.micmask.inject.ExprSel.decode(it)) }
        if (p.mode == 2) {
            // First restore the module card backup, then write the parameters (fx decides the module switches), then JamesDSP and kX (kX runs on a background thread, it reads and writes rack files)
            val card = p.card ?: CardExtra.DEFAULT
            prefs.edit().apply { prefs.all.keys.filter { it.startsWith("fxmod_") }.forEach { remove(it) }; card.modBak.forEach { (k, v) -> putString(k, v) } }.apply()
            applyFxPreset(p.mode, p.name, p.fx.toFloatArray())
            // test13: old presets have no mixer → leave it unchanged; test20: the echo effect is the mixer's own setting and does not change with presets
            card.mix?.let { setMixAll(com.taocrypt.micmask.inject.ConsoleMix.keepEcho(it.toFloatArray(), _state.value.mix.toFloatArray()).toList()) }
            Thread {
                val missing = ArrayList<String>()
                runCatching { applyCardJdsp(card, ext, missing) }.onFailure { L.e("Apply preset: JamesDSP failed", it) }
                runCatching { applyCardKx(card, ext, missing) }.onFailure { L.e("Apply preset: kX failed", it); kxMixerOff() }
                if (missing.isNotEmpty()) _state.value = _state.value.copy(toast = tr("缺少外部文件 {0}，已关闭该模块", missing.joinToString("、")))
            }.start()
            return
        }
        applyFxPreset(p.mode, p.name, p.fx.toFloatArray())
    }
    private fun kxMixerOff() { kxStore.on = false; _state.value = _state.value.copy(card = _state.value.card.copy(kxOn = false)); runCatching { syncKx() }; android.os.Handler(android.os.Looper.getMainLooper()).post { kxMixerFollow(false, false) } }

    // ———— test12: preset v2 (docs/preset-spec.md) ————
    private val presetExtDir get() = java.io.File(ctx.filesDir, "presets/ext").apply { mkdirs() }
    private val liveprogDir get() = java.io.File(ctx.filesDir, "jdsp/liveprog").apply { mkdirs() }

    /** Record the current sound card extra state: module backup, JamesDSP (including the Liveprog text), kX switch and current rack (the rack JSON is stored by sha256 in the private dir, so it can be applied even if the rack was deleted) */
    private fun captureCard(): CardExtra {
        val st = _state.value
        val bak = prefs.all.filter { (k, v) -> k.startsWith("fxmod_") && v is String }.mapValues { it.value as String }
        val jdsp = st.jdsp.toJson()
        val files = ArrayList<ExtFile>()
        if (st.jdsp.liveOn && st.jdsp.live.isNotBlank()) {
            val b = st.jdsp.live.toByteArray()
            files += ExtFile(CardExtra.KIND_LIVE, "liveprog/" + PresetMkx.safeName(st.jdsp.liveName.ifBlank { "liveprog.eel" }), st.jdsp.liveName.ifBlank { "liveprog.eel" }, PresetMkx.sha256(b), b.size.toLong())
        }
        var ref: KxRef? = null
        val cur = kxStore.current
        val rj = if (cur.isEmpty()) null else synchronized(kxLock) { kxEditRack(cur)?.toJson() }
        if (rj != null) {
            val b = rj.toByteArray(); val sha = PresetMkx.sha256(b)
            java.io.File(presetExtDir, "$sha.kxrack").takeIf { !it.isFile }?.writeBytes(b)
            val name = st.kxRacks.firstOrNull { it.id == cur }?.name ?: "kX"
            val path = "kx/" + PresetMkx.safeName(name) + com.taocrypt.micmask.kx.KxStore.RACK_EXT
            ref = KxRef(name, KxRef.rackSig(rj), path, KxRef.stateOf(rj), com.taocrypt.micmask.kx.KxPins.format(com.taocrypt.micmask.kx.KxPins.get(prefs, cur)))
            files += ExtFile(CardExtra.KIND_KX, path, name + com.taocrypt.micmask.kx.KxStore.RACK_EXT, sha, b.size.toLong())
        }
        return CardExtra(bak, jdsp, kxStore.on && cur.isNotEmpty(), ref, files, st.mix)
    }

    /** JamesDSP: v1 preset (no jdsp) = turn JamesDSP off, other parameters untouched; if the Liveprog text is missing, find a local copy by sha256, turn Liveprog off if not found */
    private fun applyCardJdsp(card: CardExtra, ext: Map<String, ByteArray>?, missing: MutableList<String>) {
        var j = card.jdsp ?: run { setJdsp(_state.value.jdsp.copy(on = false)); return }
        val lf = card.files.firstOrNull { it.kind == CardExtra.KIND_LIVE }
        if (CardExtra.liveOn(j) && CardExtra.liveText(j).isBlank()) {
            val text = lf?.let { f -> resolveLive(f, ext) }
            j = if (text != null) CardExtra.patchLive(j, true, text, null) else { missing += (lf?.name ?: CardExtra.liveName(j).ifBlank { "Liveprog" }); CardExtra.patchLive(j, false, null, null) }
        } else if (lf != null && ext?.get(lf.path) != null) saveLiveCopy(lf.name, ext.getValue(lf.path))
        setJdsp(com.taocrypt.micmask.inject.JdspCfg.fromJson(j))
    }
    /** Find the Liveprog text: carried in the package (unpacked to private dir jdsp/liveprog/, same names get (2)) → same sha256 in the current JamesDSP → same sha256 in the private dir */
    private fun resolveLive(f: ExtFile, ext: Map<String, ByteArray>?): String? {
        ext?.get(f.path)?.let { b -> saveLiveCopy(f.name, b); return String(b, Charsets.UTF_8) }
        val curLive = _state.value.jdsp.live
        if (curLive.isNotBlank() && PresetMkx.sha256(curLive.toByteArray()) == f.sha256) return curLive
        liveprogDir.listFiles()?.firstOrNull { it.isFile && it.length() == f.size && PresetMkx.sha256(it.readBytes()) == f.sha256 }?.let { return it.readText() }
        return null
    }
    private fun saveLiveCopy(name: String, b: ByteArray) {
        val d = liveprogDir; val sha = PresetMkx.sha256(b)
        if (d.listFiles()?.any { it.isFile && it.length() == b.size.toLong() && PresetMkx.sha256(it.readBytes()) == sha } == true) return
        val base = PresetMkx.safeName(name.ifBlank { "liveprog.eel" })
        val stem = base.substringBeforeLast('.'); val ext = base.substringAfterLast('.', "").let { if (it.isEmpty()) "" else ".$it" }
        var n = base; var k = 2; while (java.io.File(d, n).exists()) n = "$stem ($k)$ext".also { k++ }
        java.io.File(d, n).writeBytes(b)
    }

    /**
     * kX: v1 preset / no rack reference = turn kX off. With a reference: if a local rack has the same structure ([KxRef.sig]) select it; otherwise import the one in the package or the local copy stored by sha256 as a new rack
     * (same names get (2)); if neither exists = missing external file, turn kX off. After selecting, write back plugin parameters, bypass and pin to home, then turn kX on / off per the preset (the floating mixer follows).
     */
    private fun applyCardKx(card: CardExtra, ext: Map<String, ByteArray>?, missing: MutableList<String>) {
        val ref = card.kx
        if (ref == null) { if (kxStore.on) kxMixerOff(); return }
        val f = card.files.firstOrNull { it.kind == CardExtra.KIND_KX && it.path == ref.file } ?: card.files.firstOrNull { it.kind == CardExtra.KIND_KX }
        var id = kxStore.list().firstOrNull { e -> runCatching { kxStore.rackJson(e.id)?.let { KxRef.rackSig(it) } == ref.sig }.getOrDefault(false) }?.id
        if (id == null) {
            val bytes = f?.let { ff -> ext?.get(ff.path) ?: java.io.File(presetExtDir, ff.sha256 + ".kxrack").takeIf { it.isFile }?.readBytes()?.takeIf { PresetMkx.sha256(it) == ff.sha256 } }
            if (bytes != null) {
                id = kxStore.importJson(bytes, ref.name)
                if (ext != null) java.io.File(presetExtDir, PresetMkx.sha256(bytes) + ".kxrack").takeIf { !it.isFile }?.writeBytes(bytes)
            }
        }
        if (id == null) { missing += (f?.name ?: (ref.name + com.taocrypt.micmask.kx.KxStore.RACK_EXT)); kxMixerOff(); kxRefresh(); return }
        synchronized(kxLock) {
            kxStore.current = id
            val r = kxEditRack(id)
            if (r != null) {
                for (s0 in ref.state) { val sl = r.slot(s0.pgm) ?: continue
                    s0.params.copyInto(sl.params, 0, 0, minOf(s0.params.size, sl.params.size))
                    if (sl.status != com.taocrypt.micmask.kx.KxRack.SKIP) sl.mode = s0.mode }
                kxStore.save(id, r)
                kxLive = null; kxLoadedId = ""
            }
            com.taocrypt.micmask.kx.KxPins.put(prefs, id, com.taocrypt.micmask.kx.KxPins.parse(ref.pins))
        }
        kxStore.on = card.kxOn
        kxRefresh()
        _state.value = _state.value.copy(card = _state.value.card.copy(kxRev = _state.value.kxRev + 1))
        runCatching { syncKx() }
        android.os.Handler(android.os.Looper.getMainLooper()).post { kxMixerFollow(card.kxOn, ask = card.kxOn) }
    }

    /** Share preset: [pack] = false text code (system share of text); true packs .mvscp (preset.json + files/, shared via FileProvider) */
    fun sharePreset(p: UserPreset, pack: Boolean = false) {
        if (!pack || p.card?.hasExternal != true) {
            val code = p.toShareCode()
            val i = android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain")
                .putExtra(android.content.Intent.EXTRA_TEXT, tr("【{0}预设·{1}】复制整段后在 App 里点「导入」\n{2}", if (p.mode == 2) tr("声卡场景") else tr("声线"), p.name, code))
            ctx.startActivity(android.content.Intent.createChooser(i, tr("分享预设")).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        }
        Thread {
            runCatching {
                val card = p.card
                val files = LinkedHashMap<String, ByteArray>()
                for (f in card.files) when (f.kind) {
                    CardExtra.KIND_LIVE -> CardExtra.liveText(card.jdsp).takeIf { it.isNotEmpty() }?.toByteArray()?.let { files[f.path] = it }
                    CardExtra.KIND_KX -> java.io.File(presetExtDir, f.sha256 + ".kxrack").takeIf { it.isFile }?.readBytes()?.let { files[f.path] = it }
                }
                val lost = card.files.filter { it.path !in files }
                if (lost.isNotEmpty()) L.w("Pack preset: not found on this device ${lost.joinToString { it.name }}, written as a text reference")
                // When packing, the Liveprog text in jdsp is carried by files/ instead
                val bytes = PresetMkx.pack(p.copy(card = card.copy(jdsp = card.jdsp?.let { j -> if (files.keys.any { it.startsWith("liveprog/") }) CardExtra.stripLive(j) else j })), files)
                val d = java.io.File(ctx.cacheDir, "presetshare").apply { deleteRecursively(); mkdirs() }
                val out = java.io.File(d, PresetMkx.safeName(p.name) + PresetMkx.EXT).apply { writeBytes(bytes) }
                shareFiles(listOf(out), PresetMkx.MIME)
            }.onFailure { L.e("Packing preset failed", it); _state.value = _state.value.copy(error = tr("分享失败：{0}", it.message)) }
        }.start()
    }
    /** Import from the clipboard; returns the mode imported into (-1 on failure) */
    fun importPresetFromClipboard(): Int {
        val cm = ctx.getSystemService(android.content.ClipboardManager::class.java)
        val text = cm?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(ctx)?.toString().orEmpty()
        return importPresetText(text, tr("剪贴板里没有预设分享码"))
    }
    /** 'Import from file': files starting with zip are imported as .mvscp / old .mkx preset packages (by content, not suffix), others are read as text files containing a share code */
    fun importPresetFromUri(u: android.net.Uri) {
        Thread {
            val bytes = runCatching { ctx.contentResolver.openInputStream(u)!!.use { ins ->
                val bo = java.io.ByteArrayOutputStream(); val buf = ByteArray(8192)
                while (true) { val n = ins.read(buf); if (n < 0) break; bo.write(buf, 0, n); require(bo.size() <= PresetMkx.MAX_PACKAGE) { "too large" } }
                bo.toByteArray() } }.getOrNull()
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                when {
                    bytes == null -> importFailed(tr("导入预设失败"), tr("读取文件失败"))
                    PresetMkx.isZip(bytes) -> importPresetMkx(bytes)
                    else -> importPresetText(String(bytes, Charsets.UTF_8), tr("文件里没有预设分享码"), asDialog = true)
                }
            }
        }.start()
    }
    /** .mvscp / .mkx: verify the whole package (size / zip slip / sha256, see PresetMkx.unpack), then import as preset; external files are unpacked to the private dir and rebound on apply */
    private fun importPresetMkx(bytes: ByteArray) {
        val u = runCatching { PresetMkx.unpack(bytes) }.getOrElse { e ->
            L.w("Importing preset package failed: ${e.message}")
            importFailed(tr("导入预设失败"), tr("导入预设包失败：{0}", (e as? PresetMkx.MkxError)?.let { tr(it.key, *it.args) } ?: tr("预设包格式不对")))
            return
        }
        val p = u.preset.copy(name = uniquePresetName(u.preset.mode, u.preset.name))
        // Locally saved presets must be applicable again: store the carried rack copy by sha256 in the private dir; inline the Liveprog text back into jdsp
        var card = p.card
        if (card != null) {
            u.files.forEach { (path, b) -> card!!.files.firstOrNull { it.path == path && it.kind == CardExtra.KIND_KX }?.let { java.io.File(presetExtDir, it.sha256 + ".kxrack").takeIf { f -> !f.isFile }?.writeBytes(b) } }
            card.files.firstOrNull { it.kind == CardExtra.KIND_LIVE }?.let { lf -> u.files[lf.path]?.let { b -> card = card!!.copy(jdsp = card!!.jdsp?.let { j -> CardExtra.patchLive(j, CardExtra.liveOn(j), String(b, Charsets.UTF_8), null) }) } }
        }
        val p2 = p.copy(card = card)
        saveUserPresets(p2.mode, _state.value.userPresets[p2.mode].orEmpty() + p2)
        applyUserPreset(p2, u.files)
        _state.value = _state.value.copy(toast = tr("已导入「{0}」到{1}", p2.name, if (p2.mode == 2) tr("声卡") else tr("普通变声")))
    }
    private fun importPresetText(text: String, none: String, asDialog: Boolean = false): Int {
        val p0 = UserPreset.fromShareCode(text)
        if (p0 == null) { if (asDialog) importFailed(tr("导入预设失败"), none) else _state.value = _state.value.copy(toast = none); return -1 }
        val p = p0.copy(name = uniquePresetName(p0.mode, p0.name))
        saveUserPresets(p.mode, _state.value.userPresets[p.mode].orEmpty() + p)
        applyUserPreset(p)
        _state.value = _state.value.copy(toast = tr("已导入「{0}」到{1}", p.name, if (p.mode == 2) tr("声卡") else tr("普通变声")))
        return p.mode
    }


    /**
     * test17: the built-in effect preset "Blowout" is renamed to "Mic Blast" (same parameters). If old settings have "Blowout" selected (and the user has no custom preset of the same name), only the preset name changes to "Mic Blast",
     * the saved parameters stay as they are, still take effect and are still highlighted in the UI.
     */
    private fun migrateRenamedPresets() {
        val renamed = mapOf("炸房" to "炸麦")
        for ((mode, nameKey) in listOf(2 to "fx_card_preset", 1 to "fx_preset")) {
            val n = prefs.getString(nameKey, null) ?: continue
            val to = renamed[n] ?: continue
            if (loadUserPresets(mode).any { it.name == n }) continue
            prefs.edit().putString(nameKey, to).apply()
            L.i("Effect preset '$n' renamed to '$to' ($nameKey)")
        }
    }
    private fun loadFx(key: String): List<Float> {
        val raw = prefs.getString(key, null) ?: return FxChain.neutral().toList()
        val a = raw.split(',').mapNotNull { it.toFloatOrNull() }
        // Older versions saved fewer values: keep them and fill the new ones with defaults. 48 = a backup from the original app since 3.0, which has them in another order
        return FxChain.pad(if (a.size == 48) FxChain.fromOriginal(a) else a).toList()
    }
    /** The effect parameters to use for the current mode: AI uses "post effects" (default none = neutral), pitch uses the voice parameters, sound card uses the rack parameters */
    fun activeFx(st: UiState = _state.value): FloatArray = when (st.liveMode) {
        1 -> com.taocrypt.micmask.inject.Expression.apply(FxChain.pad(st.fx), st.expr).also {
            it[FxChain.P_OUT] += st.pitchGain; it[FxChain.P_BEND_PITCH] = st.bendPitch; it[FxChain.P_BEND_FMT] = st.bendFmt }
        2 -> st.fxCard.toFloatArray()
        3 -> FxChain.neutral()   // speech mode: the synthetic voice goes out as is
        else -> AiPostFx.compose(st.aiPostFx, st.aiGain, st.fx.toFloatArray(), st.fxCard.toFloatArray())
            // the AI pitch habits ride in the P_F0_* slots (the shell hands them to the AI engine; FxChain ignores them)
            .also { aiHabits(st).copyInto(it, FxChain.P_F0_MAP); com.taocrypt.micmask.inject.Expression.applyAi(it, st.expr) }
    }.also { com.taocrypt.micmask.inject.OutFilter.put(it, st.outHp, st.outLp, st.outHum, st.outCut, st.outNotch, st.outMax, st.outNorm, st.outComp, st.outFmt, st.outBits)
        st.micIn.put(it); st.micSim.put(it); st.flow.put(it)
        it[FxChain.P_PAUSE_SHUF] = if (st.pauseShuffle) 1f else 0f; it[FxChain.P_MIC_OFF] = if (st.micOff) 1f else 0f; it[FxChain.P_SHUT] = if (st.ptt && !held || st.aiLater && st.liveMode == 0) 1f else 0f
        com.taocrypt.micmask.inject.VoicePresets.protect(it, st.maxPriv, st.maskRedundant, st.hideSpeech)
        if (st.cable) com.taocrypt.micmask.inject.CableOut.fit(it, st.cableCall, st.cableLo to st.cableHi, st.cablePeak) }   // the output filter (and the basic mode's pause shuffle) ride along in every mode
    private fun aiHabits(st: UiState = _state.value) = floatArrayOf(if (st.maxPriv || st.hideSpeech) 1f else st.aiF0Map, st.aiF0Tgt, if (st.hideSpeech) minOf(1f, st.aiF0Spread) else st.aiF0Spread)
    fun setAiHabits(map: Float = _state.value.aiF0Map, tgt: Float = _state.value.aiF0Tgt, spread: Float = _state.value.aiF0Spread) {
        val prev = _state.value
        val st = prev.copy(aiF0Map = map.coerceIn(0f, 1f), aiF0Tgt = tgt.coerceIn(70f, 400f), aiF0Spread = spread.coerceIn(0.5f, 6f))
        _state.value = st
        prefs.edit().putFloat("ai_f0map", st.aiF0Map).putFloat("ai_f0tgt", st.aiF0Tgt).putFloat("ai_f0spread", st.aiF0Spread).apply()
        clipEngine?.habits = aiHabits(st)
        if (st.aiF0Tgt != prev.aiF0Tgt) vcfgTouch()
        if (st.liveOn && st.liveMode == 0) Thread { runCatching { sendFx(st) } }.start()
    }
    /** AI anonymity profile: replace the pitch habits with [tgt] / [spread], and when the voice has a retrieval index, use more of it with protection off (fewer of your own features leak through) */
    fun aiAnonPreset(tgt: Float, spread: Float) {
        setAiHabits(map = 1f, tgt = tgt, spread = spread)
        if (voiceHasIndex()) { setAiIndex(maxOf(aiIndex(), 0.75f)); setAiProtect(0.5f); commitAiTune() }
        aiResetGen.intValue++
        L.i("UI AI anonymity profile ${tgt.toInt()} Hz ±$spread st (index ${if (voiceHasIndex()) "%.2f".format(aiIndex()) else "none"})")
        _state.value = _state.value.copy(toast = if (voiceHasIndex()) tr("已开启匿名：替换音高习惯 + 更多检索特征") else tr("已开启匿名：替换音高习惯（当前音色没有检索索引）"))
    }
    /** Send the effect parameters to the injection process; in AI mode also carries the post source (the injection process writes its log accordingly) */
    /** Basic mode: hand the voiceprint model to the injection process so its anonymity meter can run (AI mode sends it with the rest) */
    private fun sendMeterModel() {
        if (_state.value.liveAi || !Voiceprint.modelReady(ctx)) return
        viewModelScope.launch(Dispatchers.IO) {
            com.taocrypt.micmask.inject.MicInjector.sendLiveModels(ctx, listOf(SpeakerEmbedder.MODEL))
                ?.let { L.w("Anonymity meter: handing the voiceprint model to the injection process failed: $it") }
        }
    }

    /** One at a time, and push to talk always as it is now: a slider's settings that arrive late must not open the microphone again */
    private fun sendFx(st: UiState = _state.value) = synchronized(fxOrder) {
        com.taocrypt.micmask.inject.MicInjector.setFx(activeFx(st.copy(ptt = _state.value.ptt)), if (st.liveMode == 0) st.aiPostFx else -1,
            if (st.liveMode == 2 || (st.liveMode == 0 && st.aiPostFx == AiPostFx.CARD)) st.jdsp else null)
        syncKx(st); syncMix(st)
    }
    private val fxOrder = Any()
    // ------------------------------------------------------------------ test13: mixer / backing track
    private val accDir get() = java.io.File(ctx.filesDir, "acc").apply { mkdirs() }
    /** test14: decoded file of the current track (empty list / lost file = a path that does not exist) */
    private val accFile get() = accFileOf(_state.value.accCur)
    private fun accFileOf(id: String) = java.io.File(accDir, if (id.isEmpty()) "none.pcm" else "$id.pcm")
    private fun initMix() {
        val raw = prefs.getString("mix_cfg", null)?.split(',')?.mapNotNull { it.toFloatOrNull() }?.toFloatArray()
        // test14: the old version had only one track current.pcm → migrate it to the first track of the list
        val legacy = java.io.File(accDir, "current.pcm")
        if (legacy.isFile && prefs.getString("acc_list", null) == null) {
            val id = AccList.newId(System.currentTimeMillis(), 0)
            if (legacy.renameTo(java.io.File(accDir, "$id.pcm"))) prefs.edit().putString("acc_list", AccList.encode(listOf(AccItem(id, prefs.getString("acc_name", "").orEmpty().ifEmpty { "1" }, prefs.getInt("acc_len_ms", 0)))))
                .putString("acc_cur", id).putInt("acc_loop_mode", if (prefs.getBoolean("acc_loop", false)) AccLoop.REPEAT_ONE else AccLoop.ONE).apply()
        }
        val items = AccList.decode(prefs.getString("acc_list", null)).filter { accFileOf(it.id).isFile }
        val cur = prefs.getString("acc_cur", "").orEmpty().takeIf { c -> items.any { it.id == c } } ?: items.firstOrNull()?.id.orEmpty()
        val mode = AccLoop.clamp(prefs.getInt("acc_loop_mode", AccLoop.ONE))
        _state.value = _state.value.copy(card = _state.value.card.copy(mix = migrateEcho(raw).toList(), accSrc = prefs.getInt("acc_src", 0).coerceIn(0, 2), accVol = prefs.getFloat("acc_vol", 1f), accCapPkgs = prefs.getString("acc_cap_pkgs", "").orEmpty().split(',').filter { it.isNotBlank() }))
        setAccList(items, cur, mode, persist = false)
        _state.value = _state.value.copy(card = _state.value.card.copy(consoleFloat = ConsoleFloatService.running || (prefs.getBoolean("cm_float", false) && canFloat())))
        if (prefs.getBoolean("cm_float", false) && canFloat() && !ConsoleFloatService.running && !CrashGuard.safeMode) ConsoleFloatService.toggle(ctx, true)
    }
    /**
     * test20: the echo effect moves from the FxChain echo to a separate unit, old settings migrated once: test19 echo effect on (a page's echo = the value test19 wrote by amount) → new unit on, same amount,
     * that page's FxChain echo is restored (test19 kept no record from before turning it on → wet / feedback set to 0); the amount moves from cm_echo_amt into the mixer parameters. Echo the user adjusted is untouched.
     */
    private fun migrateEcho(raw: FloatArray?): FloatArray {
        val CM = com.taocrypt.micmask.inject.ConsoleMix
        val m = CM.pad(raw)
        // test20: default of sound effects to ear monitor -60 (off) → 0 dB; if the old setting is still -60 (never changed) migrate to 0, values the user changed are kept (done only once)
        if (!prefs.getBoolean("mix_sfxmon20", false)) {
            val i = CM.idx(CM.CH_SFX, CM.O_MON)
            if (raw != null && raw.size > i && m[i] <= CM.OFF_DB) { m[i] = 0f; L.i("Mixer migration (test20): effects to ear monitor -60 dB (old default) → 0 dB") }
            prefs.edit().putString("mix_cfg", m.joinToString(",")).putBoolean("mix_sfxmon20", true).apply()
        }
        if (prefs.getBoolean(ConsoleEcho.MIG_KEY, false)) return m
        val st = _state.value
        val g = ConsoleEcho.migrate(prefs.getFloat(ConsoleEcho.AMT_KEY, ConsoleEcho.DEFAULT), st.fx, st.fxCard)
        m[CM.P_ECHO_AMT] = g.amt; m[CM.P_ECHO_ON] = if (g.echoOn) 1f else 0f
        val e = prefs.edit().putString("mix_cfg", m.joinToString(",")).putBoolean(ConsoleEcho.MIG_KEY, true)
        g.fx?.let { e.putString("fx", it.joinToString(",")); _state.value = _state.value.copy(fx = it) }
        g.fxCard?.let { e.putString("fx_card", it.joinToString(",")); _state.value = _state.value.copy(fxCard = it) }
        e.apply()
        L.i("Echo effect migration (test20): ${if (g.echoOn) "the old echo was on → new echo on, amount ${ConsoleEcho.pct(g.amt)}%" else "the old echo was off"}" +
            (if (g.fx != null) "; restored the echo of the Basic voice page" else "") + (if (g.fxCard != null) "; restored the echo of the sound card page" else ""))
        if (g.fx != null) pushIfActive(1)
        if (g.fxCard != null) pushIfActive(2)
        return m
    }
    /** Update the list state (and derive accName / accLenMs / accLoop); [persist] writes Prefs */
    private fun setAccList(items: List<AccItem>, cur: String, mode: Int, persist: Boolean = true) {
        val c = items.firstOrNull { it.id == cur }
        _state.value = _state.value.copy(card = _state.value.card.copy(accItems = items, accCur = c?.id.orEmpty(), accLoopMode = mode, accName = c?.name.orEmpty(), accLenMs = c?.lenMs ?: 0, accLoop = mode == AccLoop.REPEAT_ONE))
        if (persist) prefs.edit().putString("acc_list", AccList.encode(items)).putString("acc_cur", c?.id.orEmpty()).putInt("acc_loop_mode", mode).apply()
    }
    private val mixExec = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "mix-ui").apply { isDaemon = true } }
    /** Capture target uid (main user space) */
    private fun accCapUids(pkgs: List<String>): IntArray = pkgs.mapNotNull { runCatching { ctx.packageManager.getApplicationInfo(it, 0).uid }.getOrNull() }.toIntArray()
    /** At injection session start (sendFx) send everything once: parameters, imported backing track, source; afterwards each item is sent separately */
    private fun syncMix(st: UiState = _state.value) {
        val inj = com.taocrypt.micmask.inject.MicInjector
        if (!inj.liveOn || inj.mixSig != 0) return
        inj.mixSig = 1
        mixExec.execute {
            runCatching {
                // test16: voice change starting → first stop the in-app local preview (so both don't sound at once); if playing, the injection process continues from the same position
                val handPos = AccPreview.handoff(accFile.path)
                if (!inj.mixSet(st.mix.toFloatArray())) { L.w("Mixer: not supported by the injection process (old version), skipped"); return@runCatching }
                if (accFile.isFile) { inj.accLoad(accFile); inj.accCtl(4, if (st.accLoopMode == AccLoop.REPEAT_ONE) 1f else 0f); inj.accCtl(5, st.accVol)
                    if (handPos != null && st.accSrc == 2) { inj.accCtl(3, handPos.toFloat()); inj.accCtl(1); accWasPlaying = true; L.i("Backing preview → injection process continues playing (${handPos}ms)") } }
                if (st.accSrc != 0) inj.accSource(st.accSrc, accCapUids(st.accCapPkgs), accCapMode())?.let { e -> L.w("Sending backing source failed: $e"); _state.value = _state.value.copy(toast = tr("伴奏抓取失败：{0}", e)) }
                // test19: the switch state is sent every time voice change starts (the injection process applies it only with backing source = capture)
                inj.focusGuard(_state.value.accFocusGuard)
                inj.preprocOff(_state.value.accPreprocOff)
            }.onFailure { L.w("Sending mixer settings failed: ${it.message}") }
        }
    }
    fun setMix(i: Int, v: Float) {
        val m = _state.value.mix.toMutableList(); if (i !in m.indices || m[i] == v) return
        m[i] = v; setMixAll(m)
    }
    /** test20: the current SpeakerSfx is doing 'play aloud while sending to mic when voice change is on and ear monitor is off' (gain follows the mixer's effects ear monitor gain) */
    @Volatile private var sfxLocalMon = false
    fun setMixAll(m: List<Float>) {
        val a = com.taocrypt.micmask.inject.ConsoleMix.pad(m.toFloatArray())
        _state.value = _state.value.copy(card = _state.value.card.copy(mix = a.toList()))
        if (sfxLocalMon && _state.value.sfxPlaying != null) SpeakerSfx.setSfxGain(SfxMonitorRule.localGain(_state.value.sfxGain, true, com.taocrypt.micmask.inject.ConsoleMix.SfxMon.gain(a)))
        prefs.edit().putString("mix_cfg", a.joinToString(",")).apply()
        mixExec.execute { runCatching { com.taocrypt.micmask.inject.MicInjector.mixSet(a) } }
    }
    /** Mixer "Reset to defaults": the echo effect (switch / amount / position / also in ear monitor) stays unchanged (test20, judgment) */
    fun resetMix() = setMixAll(com.taocrypt.micmask.inject.ConsoleMix.keepEcho(com.taocrypt.micmask.inject.ConsoleMix.defaults(), _state.value.mix.toFloatArray()).toList())
    fun mixMeter(): com.taocrypt.micmask.inject.MixMeter? = com.taocrypt.micmask.inject.MicInjector.mixMeter()
    fun setAccSrc(src: Int) {
        _state.value = _state.value.copy(card = _state.value.card.copy(accSrc = src)); prefs.edit().putInt("acc_src", src).apply()
        L.i("UI backing source → $src")
        if (src != 2) { AccPreview.unload(); accWasPlaying = false }
        pushAccSrc()
    }
    private fun pushAccSrc() {
        val st = _state.value
        mixExec.execute {
            val inj = com.taocrypt.micmask.inject.MicInjector
            if (!inj.liveOn) return@execute
            inj.accSource(st.accSrc, accCapUids(st.accCapPkgs), accCapMode())?.let { e -> _state.value = _state.value.copy(toast = tr("伴奏抓取失败：{0}", e)) }
        }
    }
    /** test19: "Keep backing track from being interrupted" on / off (synced between Settings → voice change settings and the mixer backing area); sent at once during voice change */
    fun setAccFocusGuard(on: Boolean) {
        if (on == _state.value.accFocusGuard) return
        _state.value = _state.value.copy(card = _state.value.card.copy(accFocusGuard = on)); prefs.edit().putBoolean("acc_focus_guard", on).apply()
        L.i("UI keep backing track from being interrupted → ${if (on) "on" else "off"}")
        mixExec.execute { val inj = com.taocrypt.micmask.inject.MicInjector; if (inj.liveOn) inj.focusGuard(on) }
    }
    fun setAccPreprocOff(on: Boolean) {
        if (on == _state.value.accPreprocOff) return
        _state.value = _state.value.copy(card = _state.value.card.copy(accPreprocOff = on)); prefs.edit().putBoolean("acc_preproc_off", on).apply()
        L.i("UI turn off the other app's recording noise reduction / echo cancellation (experimental) → ${if (on) "on" else "off"}")
        mixExec.execute { val inj = com.taocrypt.micmask.inject.MicInjector; if (inj.liveOn) inj.preprocOff(on) }
    }
    /** test14: backing capture method (AccCapMode: 0 auto / 1 scrcpy way / 2 Quve way) */
    fun accCapMode(): Int = com.taocrypt.micmask.inject.AccCapMode.clamp(prefs.getInt("acc_cap_mode", 0))
    fun setAccCapMode(m: Int) {
        val v = com.taocrypt.micmask.inject.AccCapMode.clamp(m)
        if (v == accCapMode()) return
        prefs.edit().putInt("acc_cap_mode", v).apply()
        L.i("UI backing capture method → ${when (v) { 1 -> "scrcpy"; 2 -> "quve"; else -> "auto" }}")
        if (_state.value.accSrc == 1) pushAccSrc()
    }
    fun setAccCapPkgs(pkgs: List<String>) {
        _state.value = _state.value.copy(card = _state.value.card.copy(accCapPkgs = pkgs)); prefs.edit().putString("acc_cap_pkgs", pkgs.joinToString(",")).apply()
        if (_state.value.accSrc == 1) pushAccSrc()
    }
    /** test14: import backing tracks (multi-select): decode each to 48k mono s16le and append to the list; if the list was empty, select the first and (while injecting) load it */
    fun importAcc(u: android.net.Uri) = importAccs(listOf(u))
    fun importAccs(uris: List<android.net.Uri>) {
        if (uris.isEmpty() || _state.value.accDecoding >= 0f) return
        _state.value = _state.value.copy(card = _state.value.card.copy(accDecoding = 0f))
        Thread {
            val added = ArrayList<AccItem>(); val failed = ArrayList<String>()
            uris.forEachIndexed { k, u ->
                val name = runCatching { AudioIo.displayName(ctx, u) }.getOrNull() ?: u.lastPathSegment.orEmpty()
                runCatching {
                    var last = 0L
                    val id = AccList.newId(System.currentTimeMillis(), k)
                    val tmp = java.io.File(accDir, "decoding.pcm")
                    val r = AccDecode.decode(ctx, u, tmp) { f -> val now = android.os.SystemClock.uptimeMillis(); if (now - last > 200) { last = now; _state.value = _state.value.copy(card = _state.value.card.copy(accDecoding = (k + f) / uris.size)) } }
                    val dst = accFileOf(id); dst.delete()
                    if (!tmp.renameTo(dst)) throw IllegalStateException("rename")
                    val ms = (r.samples * 1000 / AccDecode.SR).toInt()
                    val it = AccItem(id, name, ms)
                    added += it
                    val st = _state.value
                    setAccList(st.accItems + it, st.accCur.ifEmpty { id }, st.accLoopMode)
                    L.i("Backing import: $name ${ms}ms (${k + 1}/${uris.size})")
                }.onFailure { e -> failed += name; L.w("Backing import failed ($name): ${e.message}") }
            }
            val st = _state.value
            val allFail = failed.isNotEmpty() && added.isEmpty()
            _state.value = st.copy(card = st.card.copy(accDecoding = -1f), toast = when {
                allFail -> null
                failed.isNotEmpty() -> tr("已导入 {0} 首，{1} 首失败", added.size, failed.size)
                added.size == 1 -> tr("已导入伴奏「{0}」", added[0].name)
                else -> tr("已导入 {0} 首伴奏", added.size)
            })
            // test19: all failed = the chosen files are invalid → dialog (same as other 'import from file')
            if (allFail) importFailed(tr("导入伴奏失败"), tr("伴奏导入失败：{0}", failed.joinToString("、")))
            // There was no current track (empty list) → load the newly selected first one into the injection process
            if (added.isNotEmpty() && added.any { it.id == st.accCur } && st.accItems.size == added.size) accLoadCur(play = false)
        }.start()
    }
    /** Hand the current track to the injection process ([play] = start playing after load) */
    private fun accLoadCur(play: Boolean) {
        val inj = com.taocrypt.micmask.inject.MicInjector
        val f = accFile; val st = _state.value
        if (!inj.liveOn) {
            // test16: voice change off → in-app local preview (load only if already previewing or asked to play; only mmap, done synchronously)
            if (!f.isFile) { AccPreview.unload(); return }
            if (play || AccPreview.loaded) {
                if (AccPreview.load(f)) { AccPreview.vol = st.accVol; AccPreview.looping = st.accLoopMode == AccLoop.REPEAT_ONE; if (play) AccPreview.play() }
            }
            return
        }
        mixExec.execute {
            if (f.isFile) { inj.accLoad(f); inj.accCtl(4, if (st.accLoopMode == AccLoop.REPEAT_ONE) 1f else 0f); inj.accCtl(5, st.accVol); if (play) inj.accCtl(1) }
            else inj.accLoad(null)
        }
    }
    /** Switch to a track in the list; [play] null = keep the previous play / pause state */
    fun selectAcc(id: String, play: Boolean? = null) {
        val st = _state.value
        if (st.accItems.none { it.id == id }) return
        val wasPlaying = accWasPlaying
        setAccList(st.accItems, id, st.accLoopMode)
        L.i("Backing switched → ${st.accItems.first { it.id == id }.name}")
        accLoadCur(play ?: wasPlaying)
    }
    /** Previous / next track (wraps around) */
    fun stepAcc(dir: Int) { val st = _state.value; AccList.step(st.accItems, st.accCur, dir)?.let { selectAcc(it) } }
    fun removeAcc(id: String) {
        val st = _state.value
        val next = AccList.afterRemove(st.accItems, st.accCur, id)
        val items = st.accItems.filter { it.id != id }
        accFileOf(id).delete()
        val curChanged = next != st.accCur
        setAccList(items, next, st.accLoopMode)
        if (curChanged) accLoadCur(play = false)
    }
    fun clearAcc() {
        mixExec.execute { com.taocrypt.micmask.inject.MicInjector.accLoad(null); AccPreview.unload() }
        _state.value.accItems.forEach { accFileOf(it.id).delete() }
        prefs.edit().remove("acc_name").remove("acc_len_ms").apply()
        setAccList(emptyList(), "", _state.value.accLoopMode)
    }
    /** Loop mode: stop when finished → repeat one → repeat list */
    fun setAccLoopMode(m: Int) {
        val v = AccLoop.clamp(m); val st = _state.value
        setAccList(st.accItems, st.accCur, v)
        AccPreview.looping = v == AccLoop.REPEAT_ONE
        mixExec.execute { com.taocrypt.micmask.inject.MicInjector.accCtl(4, if (v == AccLoop.REPEAT_ONE) 1f else 0f) }
    }
    /** Playback control: 0 unload 1 play 2 pause 3 seek (ms) 4 loop 5 volume */
    fun accCtl(cmd: Int, v: Float = 0f) {
        when (cmd) {
            4 -> { setAccLoopMode(if (v > 0.5f) AccLoop.REPEAT_ONE else AccLoop.ONE); return }
            5 -> { _state.value = _state.value.copy(card = _state.value.card.copy(accVol = v)); prefs.edit().putFloat("acc_vol", v).apply() }
            1 -> accWasPlaying = true
            2 -> accWasPlaying = false
        }
        // test16: when voice change is off (injection process not running), imported backing plays as a local preview in the app; during voice change it still goes to the injection process
        if (!com.taocrypt.micmask.inject.MicInjector.liveOn) {
            if (cmd == 5) AccPreview.vol = v
            if (_state.value.accSrc == 2) accPreviewCtl(cmd, v)   // done synchronously (only mmap, fast), so the list watcher thread sees the state at once
            return
        }
        mixExec.execute { com.taocrypt.micmask.inject.MicInjector.accCtl(cmd, v) }
    }
    private fun accPreviewCtl(cmd: Int, v: Float) {
        val st = _state.value; val f = accFile
        if (cmd == 0) { AccPreview.unload(); return }
        if (cmd == 2) { AccPreview.pause(); return }
        if (cmd != 1 && cmd != 3) return
        if (!f.isFile || !AccPreview.load(f)) { if (cmd == 1) { accWasPlaying = false; _state.value = _state.value.copy(toast = tr("伴奏预览播放失败")) }; return }
        AccPreview.vol = st.accVol; AccPreview.looping = st.accLoopMode == AccLoop.REPEAT_ONE
        if (cmd == 3) AccPreview.seekMs(v.toInt()) else { AccPreview.play(); L.i("Backing local preview playing: ${st.accName}") }
    }
    /** test16: backing playback state shown on the mixer card / floating window: during voice change from the injection process level reply [mt], otherwise from the in-app local preview (null if not loaded) */
    fun accPlay(mt: com.taocrypt.micmask.inject.MixMeter?): AccPlay? =
        if (com.taocrypt.micmask.inject.MicInjector.liveOn) mt?.let { AccPlay(it.playing, it.posMs, it.lenMs) } else AccPreview.state()
    /** test14: 'play next when finished' for repeat list: while imported backing plays, check the level reply every 400 ms; on natural end switch to the next track and play */
    @Volatile private var accWasPlaying = false
    private val accWatch = java.util.concurrent.Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "acc-list").apply { isDaemon = true } }.apply {
        scheduleWithFixedDelay({
            runCatching {
                val st = _state.value
                val inj = com.taocrypt.micmask.inject.MicInjector
                if (st.accSrc != 2 || st.accItems.isEmpty()) { accWasPlaying = false; return@runCatching }
                if (!accWasPlaying) return@runCatching
                // test16: when voice change is off look at the in-app local preview
                val mt = (if (inj.liveOn) inj.mixMeter()?.let { AccPlay(it.playing, it.posMs, it.lenMs) } else AccPreview.state()) ?: run { if (!inj.liveOn) accWasPlaying = false; return@runCatching }
                if (AccList.endedNaturally(accWasPlaying, mt.playing, mt.posMs, mt.lenMs)) {
                    accWasPlaying = false
                    AccList.afterEnd(st.accItems, st.accCur, st.accLoopMode)?.let { id -> selectAcc(id, play = true); accWasPlaying = true }
                } else if (!mt.playing && mt.lenMs > 0) accWasPlaying = false
            }
        }, 1000L, 400L, java.util.concurrent.TimeUnit.MILLISECONDS)
    }

    // ------------------------------------------------------------------ kX rack (feat/kx-rack)
    private val kxStore by lazy { com.taocrypt.micmask.kx.KxStore(ctx) }
    private val kxLock = Any()
    /** The rack running in the injection process: 0 = none */
    private fun kxWanted(st: UiState) = st.kxOn && st.kxCur.isNotEmpty() && (st.liveMode == 2 || (st.liveMode == 0 && st.aiPostFx == AiPostFx.CARD))
    /** Editable copy of the current rack (the floating mixer edits this) and its runtime differ; both accessed only inside kxLock */
    private var kxEdit: com.taocrypt.micmask.kx.KxRack? = null
    private var kxEditId = ""
    private var kxLive: com.taocrypt.micmask.kx.KxLive? = null
    /** Which rack is running in the injection process (same origin as kxLive); when injection restarts, MicInjector.kxSig is zeroed and it counts as none */
    private var kxLoadedId = ""
    private val kxExec = java.util.concurrent.Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "kx-ui").apply { isDaemon = true } }
    private var kxSaveF: java.util.concurrent.ScheduledFuture<*>? = null

    private fun kxEditRack(id: String): com.taocrypt.micmask.kx.KxRack? {
        if (id.isEmpty()) return null
        if (kxEditId != id || kxEdit == null) { kxEdit = kxStore.load(id); kxEditId = id; kxLive = null; kxLoadedId = "" }
        return kxEdit
    }
    /** Sync the current rack to the injection process (only takes effect in sound card mode or with the sound card applied after AI; if the same rack is loaded only the switch changes, parameters go by diff commands). Callable from any non-main thread */
    private fun syncKx(st: UiState = _state.value) { synchronized(kxLock) {
        val inj = com.taocrypt.micmask.inject.MicInjector
        if (!inj.liveOn) return
        if (!kxWanted(st)) { if (inj.kxSig != 0) { inj.kx(1, null); inj.kxSig = 0; kxLoadedId = "" }; return }
        val rack = kxEditRack(st.kxCur) ?: return
        if (inj.kxSig != 0 && kxLoadedId == st.kxCur && kxLive != null) return
        val live = runCatching { com.taocrypt.micmask.kx.KxLive(rack) }.getOrNull() ?: return
        val img = live.compiled.image
        val ok = inj.kx(1, img) == 1
        if (ok) {
            inj.kx(3, intArrayOf(1)); inj.kxSig = com.taocrypt.micmask.kx.KxStore.sig(img); kxLive = live; kxLoadedId = st.kxCur
            L.i("UI kX rack: loaded (${img.size} words, ${rack.slots.size} plugins)")
        } else L.w("UI kX rack: the injection process failed to load it")
    } }

    /** The floating mixer reads the current rack (same object; change parameters via [setKxParam] / [setKxMode]) */
    fun kxRack(): com.taocrypt.micmask.kx.KxRack? = synchronized(kxLock) { kxEditRack(_state.value.kxCur) }

    /** Change one plugin parameter: diff command sent to the injection process at once; saving and gain estimate are debounced */
    fun setKxParam(pgm: Int, idx: Int, v: Int) = kxEdit { live, rack -> if (live != null) live.setParam(pgm, idx, v) else { rack.slot(pgm)?.params?.let { if (idx in it.indices) it[idx] = v }; IntArray(0) } }
    /** Plugin run mode: 0 run / 1 bypass / 2 mute */
    fun setKxMode(pgm: Int, mode: Int) = kxEdit { live, rack -> if (live != null) live.setMode(pgm, mode) else { rack.slot(pgm)?.takeIf { it.status != com.taocrypt.micmask.kx.KxRack.SKIP }?.mode = mode; IntArray(0) } }
    /**
     * Restore parameters: [defaults] = false restores imported values, true restores plugin defaults (kX source default parameters / microcode initial values; plugins with no source stay);
     * [pgm] = null whole rack. While running only diff commands are sent (no full reload).
     */
    fun restoreKx(pgm: Int?, defaults: Boolean) = kxEdit(toast = if (defaults) tr("已恢复插件默认值") else tr("已恢复导入值")) { live, rack ->
        if (live != null) { if (defaults) live.restoreDefaults(pgm) else live.restoreImported(pgm) }
        else {
            for (s in rack.slots) { if (pgm != null && s.pgm != pgm) continue
                (if (defaults) s.defaults else s.orig)?.let { t -> t.copyInto(s.params, 0, 0, minOf(t.size, s.params.size)) } }
            IntArray(0)
        }
    }
    private fun kxEdit(toast: String? = null, f: (com.taocrypt.micmask.kx.KxLive?, com.taocrypt.micmask.kx.KxRack) -> IntArray) {
        kxExec.execute {
            runCatching {
                val inj = com.taocrypt.micmask.inject.MicInjector
                var kxItemsNew: List<com.taocrypt.micmask.kx.KxStore.Item>? = null
                synchronized(kxLock) {
                    val id = _state.value.kxCur
                    val rack = kxEditRack(id) ?: return@execute
                    val live = if (inj.liveOn && inj.kxSig != 0 && kxLoadedId == id) kxLive else null
                    val cmds = f(live, rack)
                    if (live == null) kxLive = null   // not running: next syncKx loads the whole rack with the new parameters
                    if (cmds.isNotEmpty()) inj.kx(2, cmds)
                    kxItemsNew = kxStore.items(rack)
                }
                _state.value = _state.value.copy(card = _state.value.card.copy(kxRev = _state.value.kxRev + 1, kxItems = kxItemsNew ?: _state.value.kxItems), toast = toast ?: _state.value.toast)
                kxSaveF?.cancel(false)
                kxSaveF = kxExec.schedule({ runCatching { kxSaveAndGain() }.onFailure { L.e("kX rack: saving parameters failed", it) } }, 500, java.util.concurrent.TimeUnit.MILLISECONDS)
            }.onFailure { L.e("kX rack: changing parameter failed", it) }
        }
    }
    private fun kxSaveAndGain() {
        val (id, img) = synchronized(kxLock) {
            val r = kxEdit ?: return
            kxStore.save(kxEditId, r)
            kxEditId to runCatching { r.compile().image }.getOrNull()
        }
        kxGain(id, img)
    }
    /** Rack total gain estimate (reference engine runs a test signal offline), result written to state for the kX card / floating mixer hint */
    private fun kxGain(id: String, img: IntArray?) {
        val g = img?.let { runCatching { com.taocrypt.micmask.kx.KxUi.estimateGain(it) }.getOrNull() }
        if (_state.value.kxCur != id) return
        _state.value = _state.value.copy(card = _state.value.card.copy(kxGainDb = g?.db?.toFloat() ?: Float.NaN, kxGainHigh = g?.high == true))
        if (g?.high == true) L.i("UI kX rack: estimated total gain ${"%.1f".format(g.db)} dB, clipping ${"%.1f".format(g.clip * 100)}%, shown on the kX card")
    }
    /** Switch to the previous / next rack (floating mixer) */
    fun stepKx(d: Int) {
        val l = _state.value.kxRacks; if (l.isEmpty()) return
        val i = l.indexOfFirst { it.id == _state.value.kxCur }
        selectKx(l[((if (i < 0) 0 else i) + d).mod(l.size)].id)
    }

    // ———— test12: manual order and pinning of the rack / skin lists (ListArrange, stored in Prefs kx_rack_order / kx_rack_pins, skin_order / skin_pins) ————
    private fun <T> arranged(key: String, l: List<T>, id: (T) -> String): Pair<List<T>, List<String>> {
        val pins = ListArrange.decode(prefs.getString(key + "_pins", null))
        val ord = ListArrange.arrange(l.map(id), ListArrange.decode(prefs.getString(key + "_order", null)), pins)
        val by = l.associateBy(id)
        return ord.mapNotNull { by[it] } to pins.filter { it in by }
    }
    private fun saveArr(key: String, r: Pair<List<String>, List<String>>) {
        prefs.edit().putString(key + "_order", ListArrange.encode(r.first)).putString(key + "_pins", ListArrange.encode(r.second)).apply()
    }
    fun moveKxRack(from: Int, to: Int) { val l = _state.value.kxRacks.map { it.id }; saveArr("kx_rack", ListArrange.move(l, l.filter { it in _state.value.kxRackPins }, from, to)); Thread { kxRefresh() }.start() }
    fun pinKxRack(id: String) { val l = _state.value.kxRacks.map { it.id }; saveArr("kx_rack", ListArrange.togglePin(l, l.filter { it in _state.value.kxRackPins }, id)); Thread { kxRefresh() }.start() }
    fun moveSkin(from: Int, to: Int) { val l = _state.value.skins.map { it.id }; saveArr("skin", ListArrange.move(l, l.filter { it in _state.value.skinPins }, from, to)); Thread { skinRefresh() }.start() }
    fun pinSkin(id: String) { val l = _state.value.skins.map { it.id }; saveArr("skin", ListArrange.togglePin(l, l.filter { it in _state.value.skinPins }, id)); Thread { skinRefresh() }.start() }
    fun deleteKxMany(ids: Collection<String>) {
        Thread {
            synchronized(kxLock) { if (kxEditId in ids) { kxEdit = null; kxEditId = ""; kxLive = null; kxLoadedId = "" } }
            ids.forEach { kxStore.delete(it) }; kxRefresh(); runCatching { syncKx() }
        }.start()
    }
    /** Rack export: each saved as <name>.kxrack (the saved JSON itself, with current parameters, bypass and import copy), can be imported back through 'Import .kx' */
    fun shareKxRacks(ids: Collection<String>) {
        Thread {
            runCatching {
                val files = kxStore.exportFiles(ids.toList(), java.io.File(ctx.cacheDir, "kxshare"))
                shareFiles(files, "application/json")
            }.onFailure { L.e("Exporting rack failed", it); _state.value = _state.value.copy(error = tr("分享失败：{0}", it.message)) }
        }.start()
    }
    private fun shareFiles(files: List<java.io.File>, mime: String) {
        if (files.isEmpty()) return
        val uris = ArrayList(files.map { androidx.core.content.FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", it) })
        val i = if (uris.size == 1) android.content.Intent(android.content.Intent.ACTION_SEND).putExtra(android.content.Intent.EXTRA_STREAM, uris[0]).putExtra(android.content.Intent.EXTRA_TITLE, files[0].name)
            else android.content.Intent(android.content.Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(android.content.Intent.EXTRA_STREAM, uris)
        i.type = mime; i.addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        i.clipData = android.content.ClipData.newRawUri(files[0].name, uris[0]).also { c -> uris.drop(1).forEach { c.addItem(android.content.ClipData.Item(it)) } }
        ctx.startActivity(android.content.Intent.createChooser(i, tr("分享")).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
    }
    fun deleteSkins(ids: Collection<String>) { Thread { ids.forEach { if (it != com.taocrypt.micmask.skin.SkinStore.DEFAULT_ID) skinStore.delete(it) }; skinRefresh() }.start() }
    fun shareSkins(ids: Collection<String>) {
        Thread {
            runCatching { shareFiles(skinStore.shareFiles(ids.toList()), com.taocrypt.micmask.skin.SkinStore.SHARE_MIME) }
                .onFailure { L.e("Sharing skin failed", it); _state.value = _state.value.copy(error = tr("分享失败：{0}", it.message)) }
        }.start()
    }
    /** Skin rename: change name in the manifest, repack and save under the same id (full package check), the active skin does not change */
    fun renameSkin(id: String, name: String) {
        val n = name.trim().take(64); if (n.isEmpty() || id == com.taocrypt.micmask.skin.SkinStore.DEFAULT_ID) return
        Thread {
            runCatching {
                val cur = skinStore.current
                val d = com.taocrypt.micmask.skin.SkinDoc.fromPackage(skinStore.packageBytes(id) ?: return@runCatching)
                d.name = n
                skinStore.import(d.build().first)
                skinStore.current = cur
                skinRefresh()
            }.onFailure { e -> L.e("Skin rename failed", e); _state.value = _state.value.copy(toast = (e as? com.taocrypt.micmask.skin.SkinError)?.let { tr(it.key, *it.args) } ?: tr("保存皮肤失败")) }
        }.start()
    }

    private fun kxRefresh(justImported: Boolean = false) {
        val (list, kxPins) = arranged("kx_rack", kxStore.list()) { it.id }
        var cur = kxStore.current
        if (list.none { it.id == cur }) { cur = list.firstOrNull()?.id.orEmpty(); kxStore.current = cur }
        val loaded = synchronized(kxLock) { kxEditRack(cur) }
        val items = loaded?.let { kxStore.items(it) } ?: emptyList()
        _state.value = _state.value.copy(card = _state.value.card.copy(kxOn = kxStore.on, kxRacks = list, kxRackPins = kxPins.toSet(), kxCur = cur, kxItems = items, kxLegacyOrig = loaded?.legacyOrig == true, kxJustImported = justImported, kxGainDb = Float.NaN, kxGainHigh = false))
        if (cur.isNotEmpty()) kxExec.execute { runCatching { kxGain(cur, synchronized(kxLock) { kxEditRack(cur)?.let { r -> runCatching { r.compile().image }.getOrNull() } }) } }
    }
    fun initKx() { Thread { runCatching { kxRefresh() }.onFailure { L.e("kX rack: reading saved racks failed", it) }
        // test23: after app restart kX is on but the floating window did not appear: once the rack list is read (kxCur known), restore it once per the kX master switch (not repeated if already shown)
        android.os.Handler(android.os.Looper.getMainLooper()).post { runCatching { ensureKxMixer("启动") } } }.start() }
    /** kX master switch on, overlay permission granted, but no floating window: open it (after reading racks at startup / on return to foreground). Safe to call repeatedly: show does not add again if the service has added the window */
    private fun ensureKxMixer(why: String) {
        if (CrashGuard.safeMode || !kxStore.on || KxMixerService.running || !canFloat()) return
        L.i("kX rack floating window: not shown at $why, restoring per the kX master switch (current rack=${kxStore.current.ifEmpty { "none" }})")
        kxMixerFollow(true, ask = false)
    }
    /**
     * test12: the kX master switch also controls the floating mixer: on = start KxMixerService (without overlay permission open the grant page; on return [refreshLiveFloat] opens it),
     * off = close the mixer too. Minimize on the floating window only collapses to a side block and does not go through here.
     */
    fun setKxOn(on: Boolean) {
        kxStore.on = on; _state.value = _state.value.copy(card = _state.value.card.copy(kxOn = on))
        Thread { runCatching { syncKx() } }.start()
        kxMixerFollow(on, ask = true)
    }
    @Volatile private var kmWaitPerm = false
    private fun kxMixerFollow(on: Boolean, ask: Boolean) {
        if (!on) { kmWaitPerm = false; if (KxMixerService.running) KxMixerService.toggle(ctx, false); _state.value = _state.value.copy(card = _state.value.card.copy(kxMixer = false)); return }
        if (CrashGuard.safeMode) return
        if (canFloat()) { kmWaitPerm = false; if (!KxMixerService.running) KxMixerService.toggle(ctx, true); _state.value = _state.value.copy(card = _state.value.card.copy(kxMixer = true)) }
        else if (ask) { kmWaitPerm = true; _state.value = _state.value.copy(toast = tr("kX机架悬浮窗需要「显示在其他应用上层」权限，授权后自动打开")); requestFloatPermission() }
    }
    fun selectKx(id: String) {
        Thread { kxStore.current = id; kxRefresh(); runCatching { syncKx() } }.start()
    }
    fun deleteKx(id: String) {
        Thread { synchronized(kxLock) { if (kxEditId == id) { kxEdit = null; kxEditId = ""; kxLive = null; kxLoadedId = "" } }; kxStore.delete(id); kxRefresh(); runCatching { syncKx() } }.start()
    }
    /** test13: rack item menu "Copy": for the current rack the in-memory edit copy is authoritative */
    fun copyKxRack(id: String) {
        Thread {
            runCatching {
                val r = synchronized(kxLock) { if (kxEditId == id && kxEdit != null) kxEdit!! else kxStore.load(id) } ?: return@runCatching
                kxStore.copy(r, tr("{0}（副本）", r.name).take(48))
                kxRefresh()
                _state.value = _state.value.copy(toast = tr("已复制"))
            }.onFailure { L.e("kX rack: copy failed", it) }
        }.start()
    }
    /** test13: rack item menu "Restore all imported": if it is not the current rack, make it current first */
    fun restoreKxRack(id: String) {
        if (id == _state.value.kxCur) { restoreKx(null, false); return }
        Thread { kxStore.current = id; kxRefresh(); runCatching { syncKx() }; restoreKx(null, false) }.start()
    }
    /** Rack rename (the display name is stored in that rack's JSON; for the rack being edited change the in-memory copy and save) */
    fun renameKx(id: String, name: String) {
        val n = name.trim().take(48); if (n.isEmpty() || id.isEmpty()) return
        Thread {
            runCatching {
                synchronized(kxLock) {
                    val r = if (kxEditId == id && kxEdit != null) kxEdit!! else kxStore.load(id) ?: return@runCatching
                    r.name = n; kxStore.save(id, r)
                }
                kxRefresh()
            }.onFailure { L.e("kX rack: rename failed", it) }
        }.start()
    }
    /** Sound card page "Pin to home": pin = true pins to the first empty slot (returns false if full), false unpins; kxRev +1 makes the floating mixer reread */
    fun setKxPin(pgm: Int, idx: Int, pin: Boolean): Boolean {
        val id = _state.value.kxCur; if (id.isEmpty()) return false
        val p = com.taocrypt.micmask.kx.KxPins.get(prefs, id)
        val at = com.taocrypt.micmask.kx.KxPins.indexOf(p, pgm, idx)
        if (pin) {
            if (at >= 0) return true
            val free = com.taocrypt.micmask.kx.KxPins.firstFree(p); if (free < 0) return false
            p[free] = pgm to idx
        } else { if (at < 0) return true; p[at] = null }
        com.taocrypt.micmask.kx.KxPins.put(prefs, id, p)
        _state.value = _state.value.copy(card = _state.value.card.copy(kxRev = _state.value.kxRev + 1))
        return true
    }
    fun kxPins(): Array<Pair<Int, Int>?> = com.taocrypt.micmask.kx.KxPins.get(prefs, _state.value.kxCur)
    /** Sound card page status line: kX level / load / latency of the injection process (binder call, not on the main thread) */
    fun kxMeter(): FloatArray? = com.taocrypt.micmask.inject.MicInjector.kxMeter()
    fun clearKxImport() { _state.value = _state.value.copy(card = _state.value.card.copy(kxJustImported = false)) }
    /** Import a kX 'save settings' file (.kx): saved as a new rack and made current, result list shown in the kX rack card */
    fun importKx(u: android.net.Uri) {
        Thread {
            runCatching {
                val name = runCatching { ctx.contentResolver.query(u, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null } }.getOrNull()
                    ?: u.lastPathSegment.orEmpty()
                val bytes = ctx.contentResolver.openInputStream(u)!!.use { s ->
                    val b = java.io.ByteArrayOutputStream(); val buf = ByteArray(16384); var t = 0
                    while (true) { val n = s.read(buf); if (n < 0) break; t += n; require(t <= com.taocrypt.micmask.kx.KxFile.MAX_BYTES) { "too large" }; b.write(buf, 0, n) }
                    b.toByteArray()
                }
                if (com.taocrypt.micmask.kx.KxStore.looksLikeRackJson(bytes)) kxStore.importJson(bytes, name) else kxStore.import(bytes, name)
            }.onSuccess {
                kxRefresh(justImported = true)
                val c = _state.value.kxItems.groupingBy { it.status }.eachCount()
                L.i("UI import kX rack: supported ${c[0] ?: 0}, approximate ${c[1] ?: 0}, skipped ${c[2] ?: 0}")
                runCatching { syncKx() }
            }.onFailure { e ->
                L.e("Importing kX rack failed", e)
                importFailed(tr("导入机架失败"), tr("不是可识别的 kX 设置文件（需要 kX 调音台「保存设置」导出的 .kx）"))
            }
        }.start()
    }
    // ———— kX floating mixer and .mkxs skins ————
    private val skinStore by lazy { com.taocrypt.micmask.skin.SkinStore(ctx) }
    /** Since test12 the floating mixer follows the kX master switch (the old separate switch km_on is only cleared on first start, then ignored); kept for long-press on the floating ball = turn kX off */
    fun setKxMixer(on: Boolean) = setKxOn(on)
    /** test14: the mixer's separate floating window (ConsoleFloatService), stored in cm_float; without overlay permission open the grant page, on return it opens automatically */
    @Volatile private var cmWaitPerm = false
    fun setConsoleFloat(on: Boolean) {
        prefs.edit().putBoolean("cm_float", on).apply()
        if (!on) { cmWaitPerm = false; if (ConsoleFloatService.running) ConsoleFloatService.toggle(ctx, false); _state.value = _state.value.copy(card = _state.value.card.copy(consoleFloat = false)); return }
        if (CrashGuard.safeMode) return
        if (canFloat()) { cmWaitPerm = false; if (!ConsoleFloatService.running) ConsoleFloatService.toggle(ctx, true); _state.value = _state.value.copy(card = _state.value.card.copy(consoleFloat = true)) }
        else { cmWaitPerm = true; _state.value = _state.value.copy(toast = tr("悬浮调音台需要「显示在其他应用上层」权限，授权后自动打开")); requestFloatPermission() }
    }
    private fun restoreKxMixer() {
        if (CrashGuard.safeMode) return
        if (prefs.contains("km_on")) prefs.edit().remove("km_on").apply()
        if (kxStore.on && kxStore.current.isNotEmpty()) kxMixerFollow(true, ask = false)
        L.i("kX rack floating window: startup restore kX=${kxStore.on} rack=${kxStore.current.ifEmpty { "none" }} permission=${canFloat()} shown=${KxMixerService.running}")
    }
    private fun skinRefresh() {
        val (l, sp) = arranged("skin", runCatching { skinStore.list() }.getOrDefault(emptyList())) { it.id }
        var cur = skinStore.current
        if (cur.isNotEmpty() && l.none { it.id == cur }) { cur = ""; skinStore.current = "" }
        _state.value = _state.value.copy(card = _state.value.card.copy(skins = l, skinPins = sp.toSet(), skinCur = cur, skinLowPower = skinStore.lowPower))
    }
    fun initSkins() { Thread { runCatching { skinRefresh() } }.start() }
    /** Import .mkxs: full package check (size / entries / paths / images / video / fonts / scripts), on failure reject the whole package and show why */
    fun importSkin(u: android.net.Uri) {
        Thread {
            runCatching {
                val bytes = ctx.contentResolver.openInputStream(u)!!.use { s ->
                    val b = java.io.ByteArrayOutputStream(); val buf = ByteArray(65536); var t = 0L
                    while (true) { val n = s.read(buf); if (n < 0) break; t += n
                        if (t > com.taocrypt.micmask.skin.SkinPackage.MAX_PACKAGE) throw com.taocrypt.micmask.skin.SkinError("皮肤包过大（上限 {0} MB）", com.taocrypt.micmask.skin.SkinPackage.MAX_PACKAGE shr 20)
                        b.write(buf, 0, n) }
                    b.toByteArray()
                }
                skinStore.import(bytes)
            }.onSuccess { id ->
                L.i("UI import skin: $id"); skinRefresh()
                _state.value = _state.value.copy(toast = tr("皮肤已导入并启用"))
            }.onFailure { e ->
                L.w("Importing skin failed: ${e.message}")
                val msg = (e as? com.taocrypt.micmask.skin.SkinError)?.let { tr(it.key, *it.args) } ?: tr("不是有效的 .mkxs 皮肤包")
                importFailed(tr("导入皮肤失败"), msg)
            }
        }.start()
    }
    // ———— In-app skin editor ————
    /** For the editor: the skin's original package ([id] empty = built-in default) */
    fun skinBytes(id: String): ByteArray? = runCatching { skinStore.packageBytes(id) }.getOrNull()
    fun skinIds(): Set<String> = runCatching { skinStore.ids() }.getOrDefault(emptySet())
    /** Save the editor's output: same full package check as import, saved as a skin and enabled. Returns error text (null = success) */
    fun saveEditedSkin(bytes: ByteArray): String? = runCatching { skinStore.import(bytes) }.fold(
        onSuccess = { id -> L.i("UI skin editor: saved $id (${bytes.size} bytes)"); skinRefresh(); null },
        onFailure = { e -> (e as? com.taocrypt.micmask.skin.SkinError)?.let { tr(it.key, *it.args) } ?: (e.message ?: tr("保存皮肤失败")) })
    fun selectSkin(id: String) { Thread { skinStore.current = if (id == com.taocrypt.micmask.skin.SkinStore.DEFAULT_ID) "" else id; skinRefresh() }.start() }
    fun deleteSkin(id: String) { Thread { skinStore.delete(id); skinRefresh() }.start() }
    fun setSkinLowPower(v: Boolean) { skinStore.lowPower = v; _state.value = _state.value.copy(card = _state.value.card.copy(skinLowPower = v)) }
    /** Share the skin's original package (file name .mkxs, MIME application/zip) */
    fun shareSkin(id: String) {
        Thread {
            runCatching {
                val f = skinStore.shareFile(id) ?: return@Thread
                val uri = androidx.core.content.FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", f)
                val i = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                    type = com.taocrypt.micmask.skin.SkinStore.SHARE_MIME
                    putExtra(android.content.Intent.EXTRA_STREAM, uri); putExtra(android.content.Intent.EXTRA_TITLE, f.name)
                    addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                ctx.startActivity(android.content.Intent.createChooser(i, tr("分享")).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
            }.onFailure { L.e("Sharing skin failed", it); _state.value = _state.value.copy(error = tr("分享失败：{0}", it.message)) }
        }.start()
    }

    /** Sound card JamesDSP settings (saved and sent at once) */
    fun setJdsp(c: com.taocrypt.micmask.inject.JdspCfg) {
        _state.value = _state.value.copy(jdsp = c); prefs.edit().putString("jdsp_card", c.toJson()).apply()
        pushIfActive(2)
    }
    /** Sound card module card master switch: off = return these parameters to neutral (record current values first); on = restore the recorded values, or defaults if none */
    fun setFxModule(idxs: IntArray, on: Boolean, defaults: Map<Int, Float>) {
        val n = FxChain.neutral(); val l = _state.value.fxCard.toMutableList(); val key = "fxmod_" + idxs.first()
        if (!on) {
            prefs.edit().putString(key, idxs.joinToString(",") { l[it].toString() }).apply()
            idxs.forEach { l[it] = n[it] }
        } else {
            val bak = prefs.getString(key, null)?.split(',')?.mapNotNull { it.toFloatOrNull() }
            if (bak != null && bak.size == idxs.size && idxs.indices.any { kotlin.math.abs(bak[it] - n[idxs[it]]) > 1e-3f }) idxs.forEachIndexed { k, i -> l[i] = bak[k] }
            else defaults.forEach { (i, v) -> l[i] = v }
        }
        _state.value = _state.value.copy(fxCard = l, fxCardPreset = "自定义"); prefs.edit().putString("fx_card", l.joinToString(",")).putString("fx_card_preset", "自定义").apply()
        pushIfActive(2)
    }
    /** Import a RootlessJamesDSP preset tar: mapped to sound card parameters and the JamesDSP engine, result list shown on the sound card page */
    fun importJdspPreset(u: android.net.Uri) {
        Thread {
            val r = runCatching {
                val bytes = ctx.contentResolver.openInputStream(u)!!.use { it.readBytes() }
                require(bytes.size < 32 shl 20) { "too large" }
                JdspPresetImport.parse(bytes, _state.value.fxCard.toFloatArray(), _state.value.jdsp)
            }
            r.onSuccess { res ->
                val l = res.fx.toList()
                _state.value = _state.value.copy(fxCard = l, fxCardPreset = "自定义", jdsp = res.jdsp, card = _state.value.card.copy(jdspImport = res.items))
                prefs.edit().putString("fx_card", l.joinToString(",")).putString("fx_card_preset", "自定义").putString("jdsp_card", res.jdsp.toJson()).apply()
                L.i("UI import JamesDSP preset: " + res.items.joinToString("；") { "${it.label}=${it.status}" })
                runCatching { pushIfActive(2) }
            }.onFailure { e ->
                L.e("Importing JamesDSP preset failed", e)
                importFailed(tr("导入预设失败"), tr("不是可识别的 JamesDSP 预设（需要 RootlessJamesDSP 导出的 .tar）"))
            }
        }.start()
    }
    fun clearJdspImport() { _state.value = _state.value.copy(card = _state.value.card.copy(jdspImport = null)) }
    /** Load a liveprog (EEL2) script text */
    fun loadLiveprog(u: android.net.Uri) {
        Thread {
            runCatching {
                val txt = ctx.contentResolver.openInputStream(u)!!.use { it.readBytes() }.also { require(it.size < 1 shl 20) }.toString(Charsets.UTF_8)
                val name = u.lastPathSegment?.substringAfterLast('/')?.substringAfterLast(':').orEmpty()
                setJdsp(_state.value.jdsp.copy(on = true, liveOn = true, live = txt, liveName = name))
            }.onFailure { importFailed(tr("导入脚本失败"), tr("读取脚本失败")) }
        }.start()
    }
    /** after-211: AI post effects. See AiPostFx for src; takes effect immediately while voice changing (only setFx, no model reload) */
    fun setAiPostFx(src: Int) {
        val v = AiPostFx.sanitize(src)
        val st0 = _state.value
        val last = AiPostFx.nextLast(v, st0.aiPostFxLast)
        if (v == st0.aiPostFx && last == st0.aiPostFxLast) return
        _state.value = st0.copy(aiPostFx = v, aiPostFxLast = last)
        prefs.edit().putInt(AiPostFx.KEY, v).putInt(AiPostFx.KEY_LAST, last).apply()
        L.i("UI AI post effects → ${aiPostFxDesc()}")
        val st = _state.value
        if (st.liveOn && st.liveMode == 0) Thread { runCatching { sendFx(st) } }.start()
    }
    /** Floating window "Post" button: post (none) → Basic → sound card → post, cycling */
    fun toggleAiPostFx() { setAiPostFx(AiPostFx.cycle(_state.value.aiPostFx)) }
    /** For logging: post=… preset=… noise gate=… */
    fun aiPostFxDesc(st: UiState = _state.value): String {
        val src = st.aiPostFx
        if (src == AiPostFx.NONE) return "none"
        val preset = if (src == AiPostFx.CARD) st.fxCardPreset else st.fxPreset
        val g = AiPostFx.gateDb(src, st.fx.toFloatArray(), st.fxCard.toFloatArray())
        return "${AiPostFx.logLabel(src)} preset=$preset noise gate=${if (g == null) "off" else "${g}dB"}"
    }
    /** mode 0 = AI, 1 = Basic; dB */
    fun setGain(mode: Int, db: Float) {
        val v = db.coerceIn(GAIN_MIN, GAIN_MAX)
        _state.value = if (mode == 0) _state.value.copy(aiGain = v) else _state.value.copy(pitchGain = v)
        prefs.edit().putFloat(if (mode == 0) "ai_gain" else "pitch_gain", v).apply()
        if (mode == 0) vcfgTouch()
        pushIfActive(mode)
    }
    private fun pushIfActive(mode: Int) {
        val st = _state.value
        // after-211: when the AI voice changing post effects point to this page (Basic voice / sound card), changing this page's parameters is also applied to the AI output immediately (only setFx, no model reload)
        if (st.liveOn && (st.liveMode == mode || AiPostFx.follows(st.liveOn, st.liveMode, st.aiPostFx, mode))) sendFx(st)
    }
    /** Emotion / style / condition layers (basic mode); applied live and to recordings */
    fun setExpr(sel: com.taocrypt.micmask.inject.ExprSel) {
        _state.value = _state.value.copy(expr = sel); prefs.edit().putString("expr", sel.encode()).apply()
        L.i("UI expression layer → ${sel.encode()}"); pushIfActive(if (_state.value.liveMode == 0) 0 else 1)
    }
    /** mode: 1 = pitch, 2 = sound card */
    fun setFx(mode: Int, i: Int, v: Float) = setFxMany(mode, mapOf(i to v))
    /** Several values at once (one save, one push); used by "reset group" */
    fun setFxMany(mode: Int, kv: Map<Int, Float>) {
        if (mode != 2) _state.value.contact?.let { toast(tr("你改了声音，已退出联系人「{0}」", it.name)) }
        _state.value.let { s -> (if (mode == 2) s.fxCardPreset else s.fxPreset).let { if (it != "自定义") _state.value = s.copy(fxBase = s.fxBase + (mode to it)) } }
        if (mode == 2) { val l = _state.value.fxCard.toMutableList(); kv.forEach { (i, v) -> if (i in l.indices) l[i] = v }
            _state.value = _state.value.copy(fxCard = l, fxCardPreset = "自定义"); prefs.edit().putString("fx_card", l.joinToString(",")).putString("fx_card_preset", "自定义").apply()
        } else { val l = _state.value.fx.toMutableList(); kv.forEach { (i, v) -> if (i in l.indices) l[i] = v }
            _state.value = _state.value.copy(fx = l, fxPreset = "自定义"); prefs.edit().putString("fx", l.joinToString(",")).putString("fx_preset", "自定义").apply() }
        pushIfActive(mode)
    }
    fun applyFxPreset(mode: Int, name: String, values: FloatArray) {
        if (mode != 2 && name != ContactVoices.VOICE && _state.value.contactSel != null) saveContacts(_state.value.contacts, null)
        val l = values.toList()
        if (mode == 2) { _state.value = _state.value.copy(fxCard = l, fxCardPreset = name); prefs.edit().putString("fx_card", l.joinToString(",")).putString("fx_card_preset", name).apply() }
        else { _state.value = _state.value.copy(fx = l, fxPreset = name); prefs.edit().putString("fx", l.joinToString(",")).putString("fx_preset", name).apply() }
        L.i("UI effect preset[$mode] → $name"); pushIfActive(mode)
    }
    /** A built-in basic-mode voice at the chosen strength */
    fun applyBuiltin(p: com.taocrypt.micmask.inject.VoicePreset) {
        val l = _state.value.presetLevel
        setPitchSemis(p.semisAt(l)); applyFxPreset(1, p.name, p.at(l))
    }
    /** Light / Medium / Strong; the built-in voice in use (if any) is re-applied at the new strength */
    fun setPresetLevel(l: Int) {
        _state.value = _state.value.copy(presetLevel = l.coerceIn(0, 2)); prefs.edit().putInt("preset_level", l.coerceIn(0, 2)).apply()
        com.taocrypt.micmask.inject.VoicePresets.ALL.firstOrNull { it.name == _state.value.fxPreset }?.let { applyBuiltin(it) }
    }
    // ---- A fixed secret voice per contact: see ContactVoices
    private fun saveContacts(l: List<Contact>, sel: Contact?) {
        _state.value = _state.value.copy(contacts = l, contactSel = sel)
        prefs.edit().putString("contacts", ContactVoices.encode(l)).putString("contact_sel", sel?.seed?.toString()).apply()
    }
    /** false = no name, or somebody has it already */
    private fun nameFree(n: String, but: Contact? = null) = (n.isNotEmpty() && _state.value.contacts.none { it != but && it.name == n }).also { if (!it) toast(tr("重名或无法改名")) }
    fun addContact(name: String, base: Int, level: Int) {
        val st = _state.value; val n = ContactVoices.clean(name); if (!nameFree(n)) return
        val c = Contact(n, ContactVoices.newSeed(base, level, st.contacts), base, level)
        saveContacts(st.contacts + c, st.contactSel); if (!st.liveOn) pickContact(c)   // a voice somebody is listening to right now stays
    }
    fun renameContact(c: Contact, name: String) {
        val st = _state.value; val n = ContactVoices.clean(name); if (!nameFree(n, c)) return
        saveContacts(st.contacts.map { if (it == c) c.copy(name = n) else it }, st.contactSel?.let { if (it == c) c.copy(name = n) else it })
    }
    fun deleteContact(c: Contact) { if (_state.value.contact == c) pickContact(null); _state.value.let { st -> saveContacts(st.contacts - c, st.contactSel.takeIf { it != c }) } }
    /** [c]'s voice, the same as every time. null = nobody's: the profile it came from, which draws a new voice every session */
    fun pickContact(c: Contact?) {
        val st = _state.value
        if (c == null) { if (st.contactSel != null || st.fxPreset == ContactVoices.VOICE) applyBuiltin(com.taocrypt.micmask.inject.VoicePresets.ALL.first { it.name == ContactVoices.BASES[st.contactSel?.base ?: 0] }); return }
        // what lies on top of the voice would make it another one than last time
        val none = com.taocrypt.micmask.inject.ExprSel(); if (st.expr != none) setExpr(none)
        if (st.bendPitch != 0f || st.bendFmt != 0f) setBend(0f, 0f)
        setPitchSemis(0f); saveContacts(st.contacts, c); applyFxPreset(1, ContactVoices.VOICE, ContactVoices.fx(c))
    }
    fun setPitchSemis(v: Float) {
        _state.value = _state.value.copy(pitchSemis = v); prefs.edit().putFloat("pitch_semis", v).apply()
        if (_state.value.liveOn && _state.value.liveMode == 1) setLiveSemis(v)
    }

    // ---- Touch pad: live pitch / voice-size bends, pushed at most every 30 ms, never saved
    private var bendJob: kotlinx.coroutines.Job? = null
    fun setBend(pitch: Float, fmt: Float) {
        _state.value = _state.value.copy(bendPitch = pitch.coerceIn(-12f, 12f), bendFmt = fmt.coerceIn(-12f, 12f))
        if (bendJob?.isActive == true) return
        bendJob = viewModelScope.launch(Dispatchers.IO) {
            kotlinx.coroutines.delay(30)
            val st = _state.value
            if (st.liveOn && st.liveMode == 1) runCatching { sendFx(st) }
        }
    }
    /** Finger lifted: back to 0 unless "Hold" is on */
    fun releaseBend() { if (!_state.value.bendHold) setBend(0f, 0f) }
    fun setBendHold(on: Boolean) { _state.value = _state.value.copy(bendHold = on); if (!on) setBend(0f, 0f) }

    // ---- Looper: lives in the injection process; a session's loop is gone when voice changing stops
    /** [op] = Looper.OP_*; also hands over the scatter settings and fetches the state */
    fun loopOp(op: Int) { viewModelScope.launch(Dispatchers.IO) {
        val before = _state.value.loop
        val r = com.taocrypt.micmask.inject.MicInjector.loop(op, before.scatter, before.depth)
        _state.value = _state.value.let { s -> s.copy(loop = if (r == null) LoopState(scatter = s.loop.scatter, depth = s.loop.depth)
            else s.loop.copy(state = r[0], ms = r[1], pos = r[2], undo = r[3] and 1 != 0, undone = r[3] and 2 != 0)) }
        val now = _state.value.loop
        // like on the E-4 the loop sets the tempo, but only when something uses it: it would turn the chosen voice into "Custom"
        if (before.state == Looper.REC && now.ms > 0 && _state.value.fx[FxChain.P_ECHO_SYNC] > 0f) setFx(1, FxChain.P_BPM, Looper.bpm(now.ms))
    } }
    fun setScatter(type: Int, depth: Int) { _state.value = _state.value.let { it.copy(loop = it.loop.copy(scatter = type, depth = depth)) }; loopOp(Looper.OP_ASK) }

    // ---- Output filter: global, every mode, last stage in the injection process
    fun setOutFilter(hp: Float, lp: Float) {
        // always leave a band: with "remove completely" the slopes take up to 180 Hz of it
        val h = hp.coerceIn(20f, 2000f); val l = lp.coerceIn(maxOf(1000f, h + 300f), 20000f)
        _state.value = _state.value.copy(outHp = h, outLp = l)
        prefs.edit().putFloat("out_hp", h).putFloat("out_lp", l).apply()
        L.i("UI output filter → ${if (h <= 25f) "off" else "${h.toInt()} Hz"} … ${if (l >= 19900f) "off" else "${l.toInt()} Hz"}")
        val st = _state.value
        if (st.liveOn) Thread { runCatching { sendFx(st) } }.start()
    }

    fun setPauseShuffle(on: Boolean) {
        _state.value = _state.value.copy(pauseShuffle = on); prefs.edit().putBoolean("pause_shuffle", on).apply()
        L.i("UI pause shuffle → $on")
        val st = _state.value
        if (st.liveOn) Thread { runCatching { sendFx(st) } }.start()
    }
    fun setSecureScreen(on: Boolean) {
        _state.value = _state.value.copy(secureScreen = on); prefs.edit().putBoolean("secure_screen", on).apply()
        L.i("UI block screenshots → $on")
    }
    fun setAppLock(on: Boolean) {
        if (on && !AppLock.possible(ctx)) { toast(tr("请先在手机设置里设置锁屏密码、图案或指纹")); return }
        AppLock.awayAt = 0   // just unlocked by being here
        _state.value = _state.value.copy(appLock = on); prefs.edit().putBoolean("app_lock", on).apply()
        L.i("UI app lock → $on")
    }
    fun setMaxPrivacy(on: Boolean) {
        _state.value = _state.value.copy(maxPriv = on); prefs.edit().putBoolean("max_priv", on).apply()
        L.i("UI maximum privacy → $on")
        clipEngine?.habits = aiHabits()
        val st = _state.value
        if (st.liveOn) Thread { runCatching { sendFx(st) } }.start()
    }
    fun setMaskRedundant(on: Boolean) {
        _state.value = _state.value.copy(maskRedundant = on); prefs.edit().putBoolean("mask_redundant", on).apply()
        L.i("UI mask redundant voice traits → $on")
        val st = _state.value
        if (st.liveOn) Thread { runCatching { sendFx(st) } }.start()
    }
    fun setHideSpeech(on: Boolean) {
        _state.value = _state.value.copy(hideSpeech = on); prefs.edit().putBoolean("hide_speech", on).apply()
        L.i("UI hide from speech analytics → $on"); clipEngine?.habits = aiHabits()
        val st = _state.value
        if (st.liveOn) Thread { runCatching { sendFx(st) } }.start()
    }
    fun setFlow(c: com.taocrypt.micmask.inject.FlowCfg) {
        _state.value = _state.value.copy(flow = c); prefs.edit().putString("flow", c.toArray().joinToString(",")).apply()
        val st = _state.value
        if (st.liveOn) Thread { runCatching { sendFx(st) } }.start()
    }

    // ---- cover recordings and talk time
    /** Recordings that may cover for the voice of [mode]: same voice only, favourites and newest first, 2 min at most */
    fun coverSounds(mode: Int, st: UiState = _state.value): List<SoundBoard.Sound> { val key = voiceKey(mode); return clipsFrom(st) { it.cover && it.key == key } }
    private fun clipsFrom(st: UiState, ok: (RecInfo) -> Boolean): List<SoundBoard.Sound> { var left = 120L * 2 * SoundBoard.SR
        return st.sounds.filter { s -> s.info?.let(ok) == true }.sortedWith(compareBy({ it.info?.fav != true }, { -(it.info?.created ?: 0L) })).filter { s -> val n = s.file.length(); (n in 1..left).also { if (it) left -= n } } }
    /** While live: keeps the recordings in the injection process up to date with the library and the voice, and the state of the button */
    private fun watchClips() = viewModelScope.launch {
        val inj = com.taocrypt.micmask.inject.MicInjector; var sent = ""
        while (true) {
            kotlinx.coroutines.delay(1000)
            val st = _state.value
            if (!st.liveOn || !inj.liveOn) { sent = ""; if (st.coverOn || st.coverCount != 0) _state.value = _state.value.copy(coverOn = false, coverCount = 0); continue }
            val r = withContext(Dispatchers.IO) { runCatching {
                val c = coverSounds(st.liveMode, st); val t = if (st.flow.talk >= 2) clipsFrom(st) { it.talk } else emptyList()
                val sig = (c + null + t).joinToString { it?.file?.let { f -> "${f.path}:${f.lastModified()}" } ?: "|" }
                var now = inj.cover(false)
                if (now != null && (sig != sent || now[1] == 0 && c.isNotEmpty())) { if (inj.sendClips(1, t.map { it.file }) != null) now = inj.sendClips(0, c.map { it.file })?.also { sent = sig } }
                now }.getOrNull() } ?: continue
            if (_state.value.coverOn != (r[0] == 1) || _state.value.coverCount != r[1]) _state.value = _state.value.copy(coverOn = r[0] == 1, coverCount = r[1])
        }
    }
    /** "Cover now": starts one, or lets the one playing end at its next pause */
    fun coverNow() { viewModelScope.launch {
        val r = withContext(Dispatchers.IO) { com.taocrypt.micmask.inject.MicInjector.cover(true) }
        if (r == null) toast(tr("先开始实时变声")) else if (r[2] == 0) toast(tr("这个声音还没有掩护录音：先录一段，存到录音库时打开「可用来掩护」")) else _state.value = _state.value.copy(coverOn = true) } }

    fun setMicOff(on: Boolean) {
        _state.value = _state.value.copy(micOff = on)
        L.i("UI only phrases and sounds → $on")
        val st = _state.value
        if (st.liveOn) Thread { runCatching { sendFx(st) } }.start()
    }
    fun setPtt(on: Boolean) {
        talkEnd?.cancel(); held = false; _state.value = _state.value.copy(ptt = on, talking = false); prefs.edit().putBoolean("ptt", on).apply()
        L.i("UI push to talk → $on")
        val st = _state.value
        if (st.liveOn) Thread { runCatching { sendFx(st) } }.start()
    }
    private fun bleepList(st: UiState = _state.value) = if (st.bleepOn) com.taocrypt.micmask.speech.WordPieces.words(st.bleepWords) else emptyList()
    /** For the live microphone. Speech mode leaves the words out by itself; an AI voice would make a strange noise out of the tone */
    private fun liveBleep(): com.taocrypt.micmask.inject.MicInjector.Bleep {
        val st = _state.value; val words = if (st.liveMode == 3 || st.sendLater) emptyList() else bleepList(st).filter { it !in com.taocrypt.micmask.speech.WordPieces.unknown(it) }
        val sounds = st.bleepSounds && st.liveMode != 3 && !st.sendLater   // a recorded sentence is searched before it is changed
        return com.taocrypt.micmask.inject.MicInjector.Bleep(com.taocrypt.micmask.speech.SpeechModels.earFiles(ctx, words.isNotEmpty(), sounds), words, st.bleepTone && st.liveMode != 0, sounds)
    }
    /** For a recording: null = nothing to take out */
    private fun <T> withEar(st: UiState, use: (com.taocrypt.micmask.speech.WordEar) -> T): T? {
        val words = bleepList(st).filter { it !in com.taocrypt.micmask.speech.WordPieces.unknown(it) }
        if (words.isEmpty() && !st.bleepSounds) return null
        com.taocrypt.micmask.speech.SpeechModels.earFiles(ctx, words.isNotEmpty(), st.bleepSounds)
        val ear = com.taocrypt.micmask.speech.WordEar.open(com.taocrypt.micmask.speech.SpeechModels.root(ctx), words, st.bleepSounds)
        return try { use(ear) } finally { ear.close() }
    }
    private var bleepSend: kotlinx.coroutines.Job? = null
    fun setBleep(on: Boolean = _state.value.bleepOn, words: String = _state.value.bleepWords, tone: Boolean = _state.value.bleepTone, sounds: Boolean = _state.value.bleepSounds) {
        _state.value = _state.value.copy(bleepOn = on, bleepWords = words.take(2000), bleepTone = tone, bleepSounds = sounds)
        prefs.edit().putBoolean("bleep_on", on).putString("bleep_words", words.take(2000)).putBoolean("bleep_tone", tone).putBoolean("bleep_sounds", sounds).apply()
        bleepSend?.cancel()
        if (!_state.value.liveOn) return
        bleepSend = viewModelScope.launch(Dispatchers.IO) {
            kotlinx.coroutines.delay(1000)   // still typing
            if (_state.value.liveMode == 3) { withContext(Dispatchers.Main) { setSpeechCfg(_state.value.speechCfg) }; return@launch }
            runCatching { com.taocrypt.micmask.inject.MicInjector.putBleep(liveBleep()) }.getOrElse { it.message }?.let { e -> withContext(Dispatchers.Main) { alarm(tr("屏蔽词没有生效：{0}", e)) } }
        }
    }
    private fun telltales(st: UiState) = com.taocrypt.micmask.speech.Telltale.entries.filterTo(HashSet()) { it.name in st.alarmKinds }
    /** Speech mode sends no sound of the microphone, and a sentence of "talk first, send later" is searched before it is changed: there it only warns while it runs */
    private fun liveAlarmMode(st: UiState = _state.value) = if (st.alarmKinds.isEmpty()) 0 else if (st.liveMode == 3 || st.sendLater) minOf(st.alarmMode, 1) else st.alarmMode
    private fun liveAlarm(): com.taocrypt.micmask.inject.MicInjector.Alarm {
        val st = _state.value; val mode = liveAlarmMode(st)
        return com.taocrypt.micmask.inject.MicInjector.Alarm(com.taocrypt.micmask.speech.SpeechModels.earFiles(ctx, false, mode != 0), mode, st.alarmKinds.joinToString(","))
    }
    private var alarmSend: kotlinx.coroutines.Job? = null
    fun setAlarm(mode: Int = _state.value.alarmMode, kinds: Set<String> = _state.value.alarmKinds) {
        _state.value = _state.value.copy(alarmMode = mode, alarmKinds = kinds)
        prefs.edit().putInt("alarm_mode", mode).putString("alarm_kinds", kinds.joinToString(",")).apply()
        alarmSend?.cancel(); if (mode == 0) com.taocrypt.micmask.inject.MicInjector.alarmLine = ""
        if (!_state.value.liveOn) return
        alarmSend = viewModelScope.launch(Dispatchers.IO) {
            kotlinx.coroutines.delay(500)   // still choosing
            runCatching { com.taocrypt.micmask.inject.MicInjector.putAlarm(liveAlarm()) }.getOrElse { tr("背景声警报没有生效：{0}", it.message.orEmpty()) }?.let { e -> withContext(Dispatchers.Main) { alarm(e) } }
        }
    }
    /** [kinds] = names of Telltale that have just begun. What was heard tells where the user is: on the screen only, never in the log */
    private fun onSoundAlarm(kinds: List<String>) {
        val names = com.taocrypt.micmask.speech.Telltale.entries.filter { it.name in kinds }.joinToString(", ") { tr(it.label) }
        val line = tr("听到{0}，{1}", names, android.text.format.DateFormat.getTimeFormat(ctx).format(java.util.Date()))
        com.taocrypt.micmask.inject.MicInjector.alarmLine = line; _state.value = _state.value.copy(heard = line)
        alarm(line, "a sound in the background"); LiveService.refresh(ctx)
    }
    fun setPttKey(key: Int) {
        talk(false); _state.value = _state.value.copy(pttKey = key); prefs.edit().putInt("ptt_key", key).apply(); refreshKeyTalk()
        L.i("UI push to talk button → $key")
    }
    fun setVoiceKey(key: Int) {
        // the first switch-on fills in two voices, so the button does something right away
        val st = _state.value; val n = st.voiceKeyNames.toMutableList()
        listOf(st.userPresets[1].orEmpty().map { it.name } + com.taocrypt.micmask.inject.VoicePresets.ALL.map { it.name }, st.liveVoices).forEachIndexed { m, all ->
            for (i in 0..1) if (n[m * 2 + i].isEmpty()) n[m * 2 + i] = all.getOrElse(i) { "" }
        }
        _state.value = st.copy(voiceKey = key, voiceKeyNames = n)
        prefs.edit().putInt("voice_key", key).putString("voice_key_names", n.joinToString("\n")).apply(); refreshKeyTalk()
        L.i("UI voice button → $key")
    }
    fun setVoiceKeyName(slot: Int, name: String) {
        val n = _state.value.voiceKeyNames.toMutableList().also { it[slot] = name }
        _state.value = _state.value.copy(voiceKeyNames = n); prefs.edit().putString("voice_key_names", n.joinToString("\n")).apply()
    }
    /** The voice button was pressed (main thread): the other voice, one buzz for voice 1, two for voice 2 */
    fun switchVoiceKey() {
        val st = _state.value; val ai = st.liveMode == 0; val at = if (ai) 2 else 0
        val a = st.voiceKeyNames[at]; val b = st.voiceKeyNames[at + 1]
        val i = VoiceKey.next(if (ai) st.liveVoice else st.fxPreset, a, b) ?: return toast(tr("先选好按键要换的两个声音"))
        val name = if (i == 0) a else b
        if (voiceSwitching) return   // the last press is still being carried out
        if (if (ai) name !in st.liveVoices else !applyNamedPreset(name)) return toast(tr("没能换到这个声音，请在设置里重新选"))
        if (ai) setLiveVoice(name)
        viewModelScope.launch {
            // an AI voice has to load first: the buzz means that the others hear it now. If it fails, setLiveVoice says why
            while (voiceSwitching) kotlinx.coroutines.delay(50)
            if ((if (ai) _state.value.liveVoice else _state.value.fxPreset) == name) buzz(if (i == 0) longArrayOf(0, 70) else longArrayOf(0, 70, 120, 70))
        }
    }
    fun refreshKeyTalk() { _state.value = _state.value.copy(pttKeyOk = accessibilityOn(KeyTalkService::class.java)) }
    private var talkEnd: kotlinx.coroutines.Job? = null
    /** What counts for the microphone; [UiState.talking] only shows it. Two threads changing the state at once can lose a change, and a lost release would leave the microphone open */
    @Volatile private var held = false
    /** The button of push to talk went down or up (main thread). The microphone stays open for another 0.3 s, so the last word isn't cut */
    fun talk(down: Boolean) {
        talkEnd?.cancel()
        if (_state.value.sendLater) { if (down) clipStart(0) else clipStop(0); return }
        if (!_state.value.ptt || down == held) return
        fun set() { held = down; _state.value = _state.value.copy(talking = down); Thread { runCatching { sendFx() } }.start() }
        if (down) set() else talkEnd = viewModelScope.launch { kotlinx.coroutines.delay(300); set() }
    }
    fun setOutBits(bits: Int) {
        _state.value = _state.value.copy(outBits = bits); prefs.edit().putInt("out_bits", bits).apply()
        L.i("UI live output → $bits bits")
        val st = _state.value
        if (st.liveOn) Thread { runCatching { sendFx(st) } }.start()
    }
    fun setOutCut(on: Boolean) {
        _state.value = _state.value.copy(outCut = on); prefs.edit().putBoolean("out_cut", on).apply()
        L.i("UI output filter: remove everything outside the band → $on")
        val st = _state.value
        if (st.liveOn) Thread { runCatching { sendFx(st) } }.start()
    }
    fun setOutNotches(n: List<Pair<Float, Float>>) {
        val l = n.take(FxChain.NOTCHES).sortedBy { it.first }
        _state.value = _state.value.copy(outNotch = l); prefs.edit().putString("out_notch", l.joinToString(",") { "${it.first},${it.second}" }).apply()
        L.i("UI output filter: notches → ${l.joinToString { "${it.first.toInt()}–${it.second.toInt()} Hz" }.ifEmpty { "none" }}")
        val st = _state.value
        if (st.liveOn) Thread { runCatching { sendFx(st) } }.start()
    }
    fun setOutLoud(max: Float = _state.value.outMax, norm: Int = _state.value.outNorm, comp: Float = _state.value.outComp) {
        _state.value = _state.value.copy(outMax = max, outNorm = norm, outComp = comp); prefs.edit().putFloat("out_max", max).putInt("out_norm", norm).putFloat("out_comp", comp).apply()
        L.i("UI output loudness → at most $max dB, normalizer $norm, compressor $comp")
        val st = _state.value
        if (st.liveOn) Thread { runCatching { sendFx(st) } }.start()
    }
    /** At least one formant always stays on */
    fun setOutFormants(f: com.taocrypt.micmask.inject.OutFilter.Formants) {
        if (f.off == 15) return
        _state.value = _state.value.copy(outFmt = f); prefs.edit().putString("out_fmt", f.toArray().joinToString(",")).apply()
        L.i("UI output filter: formants → ${(0..3).filter { f.on(it) }.joinToString { "F${it + 1} ${f.own[it]}" }}")
        val st = _state.value
        if (st.liveOn) Thread { runCatching { sendFx(st) } }.start()
    }
    fun setOutHum(on: Boolean) {
        _state.value = _state.value.copy(outHum = on); prefs.edit().putBoolean("out_hum", on).apply()
        L.i("UI mains hum removal → $on")
        val st = _state.value
        if (st.liveOn) Thread { runCatching { sendFx(st) } }.start()
    }

    // ---- Microphone settings (before the voice change) and the other microphone (after it): every mode
    fun setMic(input: com.taocrypt.micmask.inject.MicIn = _state.value.micIn, sim: com.taocrypt.micmask.inject.MicSim = _state.value.micSim) {
        _state.value = _state.value.copy(micIn = input, micSim = sim)
        prefs.edit().putString("mic_in", input.toArray().joinToString(",")).putString("mic_sim", sim.toArray().joinToString(",")).apply()
        val st = _state.value
        if (st.liveOn) Thread { runCatching { sendFx(st) } }.start()
    }
    private fun saveMicPresets(l: List<MicPreset>) {
        _state.value = _state.value.copy(micPresets = l); prefs.edit().putString("mic_presets", MicPreset.encode(l)).apply()
    }
    /** Saves both microphone pages under [name]; the same name is replaced */
    fun saveMicPreset(name: String) {
        val n = name.trim().take(40).ifEmpty { return }; val st = _state.value
        saveMicPresets(st.micPresets.filter { it.name != n } + MicPreset(n, st.micIn, st.micSim)); toast(tr("已保存「{0}」", n))
    }
    fun deleteMicPreset(name: String) = saveMicPresets(_state.value.micPresets.filter { it.name != name })
    /** The other microphone takes over the tone of a recording made with it */
    fun matchMic(uri: Uri) {
        toast(tr("正在分析录音…"))
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val x = ctx.contentResolver.openFileDescriptor(uri, "r")!!.use { SoundBoard.decode(it.fileDescriptor, null) }
                com.taocrypt.micmask.inject.MicSim.match(FloatArray(x.size) { x[it] / 32768f }, SoundBoard.SR)
            }.onSuccess { s -> setMic(sim = s); toast(tr("已套用录音里的麦克风音色")) }
                .onFailure { L.w("Microphone match failed: ${it.message}"); toast(if (it is IllegalArgumentException && it.message?.startsWith("too") == true) tr("录音里说话太少：至少需要几秒清楚的说话声，30 秒以上更准") else tr("读取录音失败：{0}", it.message)) }
        }
    }

    // ---- Per-app voices (basic mode)
    private var appSnap: UserPreset? = null; private var appSnapContact: Contact? = null
    /** What the app's voice looked like right after switching: gain and emotions the user changed since then are kept */
    private var appAfter: UserPreset? = null
    private var appApplied: String? = null
    fun setAppVoice(pkg: String, preset: String?) {
        val m = _state.value.appVoices.toMutableMap().apply { if (preset == null) remove(pkg) else put(pkg, preset) }
        _state.value = _state.value.copy(appVoices = m)
        prefs.edit().putString("app_voices", AppVoices.encode(m)).apply()
        L.i("UI per-app voice ${if (preset == null) "removed" else "set"} ($pkg)")
    }
    fun appLabel(pkg: String): String = runCatching { ctx.packageManager.run { getApplicationLabel(getApplicationInfo(pkg, 0)).toString() } }.getOrDefault(pkg)
    /** Launcher apps (needs the MAIN/LAUNCHER <queries> entry), sorted by name: package → label */
    fun launcherApps(): List<Pair<String, String>> = runCatching {
        val i = android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_LAUNCHER)
        ctx.packageManager.queryIntentActivities(i, 0).map { it.activityInfo.packageName }.distinct().filter { it != ctx.packageName }
            .map { it to appLabel(it) }.sortedBy { it.second.lowercase() }
    }.getOrDefault(emptyList())
    /** A built-in or ★ user preset by name (user presets win on a name clash, like the preset list) */
    private fun applyNamedPreset(name: String): Boolean {
        _state.value.userPresets[1].orEmpty().firstOrNull { it.name == name }?.let { applyUserPreset(it); return true }
        com.taocrypt.micmask.inject.VoicePresets.ALL.firstOrNull { it.name == name }?.let { applyBuiltin(it); return true }
        return false
    }
    private fun onTargetApp(pkg: String) {
        val st = _state.value
        _state.value = st.copy(recApp = pkg)
        if (pkg.isNotEmpty() && !(st.liveOn && st.liveMode == 1)) return   // switching only in live basic mode; giving the voice back always works
        when (val a = AppVoices.decide(pkg, st.appVoices, appApplied, st.fxPreset)) {
            is AppVoices.Act.Apply -> {
                if (appSnap == null) { appSnap = currentPreset(1, st.fxPreset); appSnapContact = st.contactSel }
                if (applyNamedPreset(a.preset)) { appApplied = a.preset; appAfter = currentPreset(1, a.preset); L.i("Per-app voice: switched for the recording app"); toast(tr("{0}：已切换到「{1}」", appLabel(pkg), tr(a.preset))) }
            }
            AppVoices.Act.Restore -> {
                appSnap?.let { s ->
                    saveContacts(st.contacts, st.contacts.firstOrNull { it.seed == appSnapContact?.seed })
                    applyUserPreset(s.copy(gain = s.gain.takeIf { appAfter?.gain == st.pitchGain }, expr = s.expr.takeIf { appAfter?.expr == st.expr.encode() }))
                    toast(tr("已恢复「{0}」", tr(s.name)))
                }
                appSnap = null; appApplied = null; L.i("Per-app voice: previous voice restored")
            }
            AppVoices.Act.Forget -> { appSnap = null; appApplied = null }
            AppVoices.Act.None -> {}
        }
    }
    fun initFx() {
        current = this
        vcfgEnsure()
        migrateRenamedPresets()
        ContactVoices.decode(prefs.getString("contacts", null)).let { l -> _state.value = _state.value.copy(contacts = l, contactSel = prefs.getString("contact_sel", null)?.toLongOrNull()?.let { s -> l.firstOrNull { it.seed == s } }) }
        com.taocrypt.micmask.inject.MicInjector.voiceSeed = { _state.value.let { s -> if (s.liveMode == 1) s.contact?.seed else null } }
        _state.value = _state.value.copy(voiceTab = prefs.getInt("voice_tab", 0), speakVoice = prefs.getString("speak_voice", "").orEmpty(), speakSpeed = prefs.getFloat("speak_speed", 1f), speakSid = prefs.getInt("speak_sid", 0), quick = QuickUi(prefs.getString("speak_lang", "").orEmpty(), prefs.getString("speak_sound", "").orEmpty(), prefs.getBoolean("speak_now", false)), exprVoice = prefs.getString("expr_voice", "f") ?: "f", exprFollow = prefs.getBoolean("expr_follow", true), speechModels = com.taocrypt.micmask.speech.SpeechModels.list(ctx), speechCfg = speechPrefs(), sounds = SoundBoard.list(ctx), sfxTab = prefs.getInt("sfx_tab", 0), gridLayout = prefs.getBoolean("grid_layout", true),
            sfxGain = prefs.getFloat("sfx_gain", 0.8f), sfxLoop = prefs.getBoolean("sfx_loop", false),
            sfxMonFx = sfxMonInit(), sfxMonLocal = sfxMonInit(), fx = loadFx("fx"), fxPreset = prefs.getString("fx_preset", "原声") ?: "原声",
            presetLevel = prefs.getInt("preset_level", 1).coerceIn(0, 2),
            expr = com.taocrypt.micmask.inject.ExprSel.decode(prefs.getString("expr", null)),
            fxCard = loadFx("fx_card"), fxCardPreset = prefs.getString("fx_card_preset", "原声") ?: "原声",
            jdsp = com.taocrypt.micmask.inject.JdspCfg.fromJson(prefs.getString("jdsp_card", null)),
            aiPostFx = AiPostFx.sanitize(prefs.getInt(AiPostFx.KEY, AiPostFx.NONE)), aiPostFxLast = AiPostFx.sanitizeLast(prefs.getInt(AiPostFx.KEY_LAST, AiPostFx.NORMAL)),
            userPresets = mapOf(1 to loadUserPresets(1), 2 to loadUserPresets(2)),
            pitchSemis = prefs.getFloat("pitch_semis", 0f), aiSemis = prefs.getFloat("ai_semis", 0f),
            aiGain = prefs.getFloat("ai_gain", 0f), pitchGain = prefs.getFloat("pitch_gain", 0f),
            outHp = prefs.getFloat("out_hp", 20f), outLp = prefs.getFloat("out_lp", 20000f), outHum = prefs.getBoolean("out_hum", false), outCut = prefs.getBoolean("out_cut", false), outNotch = com.taocrypt.micmask.inject.OutFilter.notches(prefs.getString("out_notch", null)),
            outMax = prefs.getFloat("out_max", 0f), outNorm = prefs.getInt("out_norm", 0), outComp = prefs.getFloat("out_comp", 0f), outFmt = com.taocrypt.micmask.inject.OutFilter.Formants.of(prefs.getString("out_fmt", null)), maxPriv = prefs.getBoolean("max_priv", false), maskRedundant = prefs.getBoolean("mask_redundant", false), pauseShuffle = prefs.getBoolean("pause_shuffle", false), secureScreen = prefs.getBoolean("secure_screen", false), appLock = prefs.getBoolean("app_lock", false), ptt = prefs.getBoolean("ptt", false), outBits = if (prefs.getInt("out_bits", 16) == 8) 8 else 16,
            hideSpeech = prefs.getBoolean("hide_speech", false), pttKey = prefs.getInt("ptt_key", 0).coerceIn(0, 3), voiceKey = prefs.getInt("voice_key", 0).coerceIn(0, 3),
            voiceKeyNames = prefs.getString("voice_key_names", "").orEmpty().split('\n').let { l -> List(4) { l.getOrElse(it) { "" } } },
            cable = com.taocrypt.micmask.inject.MicInjector.cableMode, cableCall = prefs.getInt("cable_call", 1).coerceIn(0, 3), cableDb = com.taocrypt.micmask.inject.CableOut.gainDb,
            cableLo = prefs.getFloat("cable_lo", 300f), cableHi = prefs.getFloat("cable_hi", 3400f), cablePeak = prefs.getFloat("cable_peak", -6f),
            cableBuf = com.taocrypt.micmask.inject.CableOut.bufMs, cablePort = com.taocrypt.micmask.inject.CableOut.port,
            bleepOn = prefs.getBoolean("bleep_on", false), bleepWords = prefs.getString("bleep_words", "").orEmpty(), bleepTone = prefs.getBoolean("bleep_tone", true), bleepSounds = prefs.getBoolean("bleep_sounds", false),
            alarmMode = prefs.getInt("alarm_mode", 0).coerceIn(0, 2), alarmKinds = prefs.getString("alarm_kinds", null)?.split(',')?.filterTo(LinkedHashSet()) { it in com.taocrypt.micmask.speech.Telltale.NAMES } ?: com.taocrypt.micmask.speech.Telltale.NAMES, flow = com.taocrypt.micmask.inject.FlowCfg.of(prefs.getString("flow", null)),
            micIn = com.taocrypt.micmask.inject.MicIn.of(prefs.getString("mic_in", null)), micSim = com.taocrypt.micmask.inject.MicSim.of(prefs.getString("mic_sim", null)), micPresets = MicPreset.decode(prefs.getString("mic_presets", null)), appVoices = AppVoices.decode(prefs.getString("app_voices", null)), liveMonitor = prefs.getBoolean("monitor", false), recAutoDel = prefs.getBoolean("rec_autodel", false),
            aiF0Map = prefs.getFloat("ai_f0map", 0f), aiF0Tgt = prefs.getFloat("ai_f0tgt", 165f), aiF0Spread = prefs.getFloat("ai_f0spread", 2.5f), liveMode = prefs.getInt("live_mode", 0),
            aiTier = prefs.getInt("ai_tier", 0), aiLater = prefs.getBoolean("ai_later", false), aiCheck = prefs.getBoolean("ai_check", false), aiGate = migrateGate(),
            aiFeatTh = prefs.getInt("ai_feat_th", 3), aiSynTh = prefs.getInt("ai_syn_th", 4), showLatNum = prefs.getBoolean(KEY_SHOW_LAT_NUM, true))
        initKx()
        initMix()
        initSkins()
        syncTune()
        com.taocrypt.micmask.inject.MicInjector.monVol = monVolume()
    }
    /** alpha.6: default threshold -50 → -60, upper limit -40. The old default -50 changes along; values above -40 are clamped to -40 (migrated only once) */
    private fun migrateGate(): Float {
        var g = prefs.getFloat("ai_gate", LiveRvc.GATE_DB)
        if (!prefs.getBoolean("ai_gate_v2", false)) {
            val old = g
            if (g == -50f) g = LiveRvc.GATE_DB
            g = g.coerceIn(-80f, LiveRvc.GATE_MAX)
            prefs.edit().putFloat("ai_gate", g).putBoolean("ai_gate_v2", true).apply()
            if (old != g) L.i("Silence gate migration: ${old}dB → ${g}dB")
        }
        return g.coerceIn(-80f, LiveRvc.GATE_MAX)
    }
    private fun syncTune() {
        val st = _state.value; val inj = com.taocrypt.micmask.inject.MicInjector
        inj.tuneTier = st.aiTier; inj.tuneGate = st.aiGate; inj.tuneFeat = st.aiFeatTh; inj.tuneSyn = st.aiSynTh
        inj.tunePin = prefs.getBoolean("ai_pin", true)
        inj.tuneIdx = aiIndex()
        inj.tuneProtect = aiProtect()
        inj.tuneAdpf = aiAdpfTight()
        inj.tuneSched = com.taocrypt.micmask.RvcSched.pack(aiSchedMode(), aiBacklog(), aiNpuGrey())
        inj.tuneVoc = aiTuneVoc()
        inj.tuneRms = aiRms(); inj.tuneFormant = aiFormant(); inj.tuneFormantAlgo = aiFormantAlgo(); inj.tunePl = aiPhaseLock(); inj.tuneDnIn = aiDnIn(); inj.tuneDnAlgo = aiDnAlgo(); inj.tuneDnDry = aiDnDry(); inj.tuneDnOut = aiDnOut()
        inj.tuneMic = aiMic()
        inj.tuneBtLazy = btLazy()
        inj.tuneFirstSpeechGuard = aiFirstSpeechGuard()
        inj.tuneBwe = BweSr.liveMode(ctx)
        inj.tuneMv2Steps = aiMv2Steps()
        inj.tuneAec = aecMode()
        inj.tuneCallRecycle = callRecycle()
        syncVp()
    }
    // ---- Voiceprint gate (settings page "Voiceprint gate" card): optional, default off; stacked after the silence gate, only lets through voices that sound like the user
    /** Enrollment/download progress text (null = idle), shown in the card on the UI */
    val vpProgress = MutableStateFlow<String?>(null)
    @Volatile private var vpJob: kotlinx.coroutines.Job? = null
    @Volatile private var vpCancel = false
    /** Voiceprint mode 0 = off, 1 = voiceprint gate (CAM++), 2 = voiceprint focus (Alkove); default off. Older versions only had the vp_on switch: on → gate */
    fun vpMode(): Int = if (prefs.contains("vp_mode")) prefs.getInt("vp_mode", 0).coerceIn(0, 2) else if (prefs.getBoolean("vp_on", false)) 1 else 0
    private fun saveVpMode(m: Int) { prefs.edit().putInt("vp_mode", m).putBoolean("vp_on", m == 1).apply() }
    fun vpOn(): Boolean = vpMode() == 1
    fun vpThr(): Float = prefs.getFloat("vp_thr", SpeakerGate.DEFAULT_THR)
    fun vpData(): Voiceprint.Data? = Voiceprint.load(ctx)
    fun vpModelReady(): Boolean = Voiceprint.modelReady(ctx)
    fun vpBusy(): Boolean = vpJob?.isActive == true
    /** Switch, threshold and voiceprint embedding synced to the injection process as tune parameters (passes "off" when the model or voiceprint is missing) */
    private fun syncVp() {
        val inj = com.taocrypt.micmask.inject.MicInjector
        val d = if (vpOn()) Voiceprint.load(ctx) else null
        inj.tuneVpOn = vpOn() && d != null && Voiceprint.modelReady(ctx)
        inj.tuneVpThr = vpThr()
        // In voiceprint focus mode the enrolled voiceprint-gate voiceprint is also carried (the switch stays off): when playing out loud and focus lacks compute, the shell can temporarily fall back to the voiceprint gate
        inj.tuneVpEmb = (d ?: if (vpMode() == 2 && Voiceprint.modelReady(ctx)) Voiceprint.load(ctx) else null)?.emb
        // Voiceprint focus: mutually exclusive with the gate (only one mode can be chosen); the voiceprint JSON is carried regardless of mode, and the shell persists it from there
        inj.tuneFocus = if (focusOn()) 1 else 0
        inj.tuneFocusPrint = AlkoveStore.loadPrint(ctx)
    }
    /** Voiceprint settings changed while voice changing: AI mode takes them with its other settings; the other modes use voice focus only, whose models they may not have yet */
    private fun pushVp() {
        if (_state.value.liveMode == 0) return commitAiTune()
        if (_state.value.liveOn) Thread { handFocusModels(); com.taocrypt.micmask.inject.MicInjector.pushTune() }.start()
    }
    /** Basic, sound card and Speech mode: voice focus needs its models in the injection process (AI mode sends them with the voice). Blocking */
    private fun handFocusModels() {
        val inj = com.taocrypt.micmask.inject.MicInjector
        if (inj.tuneFocus != 0) inj.sendLiveModels(ctx, AlkoveStore.FILES)?.let { L.w("Voice focus: handing over the models failed: $it") }
    }
    private fun focusOn() = vpMode() == 2 && AlkoveStore.modelsReady(ctx)
    /** Whether the voiceprint model has been imported; if not, says how to import it */
    private suspend fun vpEnsureModel(): Boolean {
        if (Voiceprint.modelReady(ctx)) return true
        withContext(Dispatchers.Main) { toast(tr("离线版本不能下载声纹模型：把 {0} 拷到手机，在 AI 变声页「导入模型」导入后再开。", SpeakerEmbedder.MODEL)) }
        return false
    }
    /** Whether the three voiceprint focus models have been imported; if not, says how to import them */
    private suspend fun focusEnsureModels(): Boolean {
        if (AlkoveStore.modelsReady(ctx)) return true
        withContext(Dispatchers.Main) { toast(tr("离线版本不能下载声纹聚焦模型：把 {0} 拷到手机，在 AI 变声页「导入模型」导入后再开。", AlkoveStore.FILES.joinToString(", "))) }
        return false
    }
    /**
     * Switch the voiceprint mode (settings page dropdown): 0 off / 1 voiceprint gate / 2 voiceprint focus, mutually exclusive. Choosing the gate downloads the missing model first, choosing focus downloads the missing model first;
     * the gate can be selected even without an enrolled voiceprint, but it has no effect before enrollment (prompts to enroll first); focus without a registered voiceprint runs on the nearest voice. [done] is called back with the final mode
     */
    fun setVpMode(m: Int, done: (Int) -> Unit) {
        val want = m.coerceIn(0, 2)
        if (want == 0) {
            saveVpMode(0); syncVp(); pushVp()
            L.i("UI voiceprint mode → off"); done(0); return
        }
        if (vpBusy()) { done(vpMode()); return }
        vpJob = viewModelScope.launch(Dispatchers.IO) {
            val had = if (want == 1) Voiceprint.modelReady(ctx) else AlkoveStore.modelsReady(ctx)
            val ok = if (want == 1) vpEnsureModel() else focusEnsureModels()
            if (ok) {
                saveVpMode(want); syncVp(); pushVp()
                L.i("UI voiceprint mode → " + if (want == 1) "voiceprint gate threshold=${vpThr()} enrolled=${Voiceprint.load(ctx) != null}" else "voiceprint focus (Alkove) registered=${AlkoveStore.printTime(ctx) != null}")
            }
            withContext(Dispatchers.Main) {
                if (ok && want == 1 && Voiceprint.load(ctx) == null) toast(tr("请先录入声纹，录入后声纹门限才生效"))
                else if (ok && !had && _state.value.liveOn) toast(tr("模型已下载，下次开始变声时生效"))
                done(if (ok) want else vpMode())
            }
        }
    }
    /** Pass threshold (block threshold = pass - 0.07, converted on the shell side): while dragging only record it, on release commitAiTune pushes it to the running engine */
    fun setVpThr(v: Float) {
        prefs.edit().putFloat("vp_thr", v.coerceIn(0.1f, 0.7f)).apply()
        com.taocrypt.micmask.inject.MicInjector.tuneVpThr = vpThr()
    }
    /**
     * Enroll a voiceprint: record [Voiceprint.ENROLL_S] seconds of the user speaking → compute the mean embedding and save it to the private directory.
     * 2.1.1-alpha.6: while voice changing, enrolls through the live path ([vpEnrollLive], same recording source/device/system processing as scoring, recommended); when not voice changing, still enrolls with the in-App device mic
     */
    fun vpEnroll(done: (Boolean) -> Unit) {
        if (vpBusy()) return
        if (_state.value.liveOn) { vpEnrollLive(done); return }
        if (!hasMicPermission()) { toast(tr("需要麦克风权限才能录音")); done(false); return }
        vpCancel = false
        vpJob = viewModelScope.launch(Dispatchers.IO) {
            val r = runCatching {
                if (!vpEnsureModel()) throw IllegalStateException(tr("声纹模型还没下载"))
                vpProgress.value = tr("准备录音…")
                val x = Voiceprint.record({ vpCancel }) { sec, db ->
                    vpProgress.value = tr("录音中 {0}/{1} 秒 · 电平 {2} dB：请用平常的音量连续说话", sec, Voiceprint.ENROLL_S, db.toInt())
                }
                vpProgress.value = tr("计算声纹…")
                Voiceprint.enroll(ctx, x)
            }
            vpProgress.value = null
            r.onSuccess { d -> syncVp(); pushVp(); L.i("UI voiceprint enrolled valid windows=${d.windows} consistency=${"%.2f".format(d.consistency)}") }
                .onFailure { L.w("UI voiceprint enrollment failed: ${it.message}") }
            withContext(Dispatchers.Main) {
                r.onSuccess { d -> toast(if (d.consistency < 0.6f) tr("声纹已录入，但录音里杂音或别人的声音偏多，建议安静环境重录") else tr("声纹已录入")) }
                    .onFailure { toast(tr("录入失败：{0}", it.message ?: it.javaClass.simpleName)) }
                done(r.isSuccess)
            }
        }
    }
    fun vpCancelEnroll() { vpCancel = true }

    /** Enroll while voice changing: have the shell take the voice from the live path and compute the embedding in the shell, save it after it is fetched back (when an older injection service does not support it, prompt to restart voice changing) */
    private fun vpEnrollLive(done: (Boolean) -> Unit) {
        val inj = com.taocrypt.micmask.inject.MicInjector
        vpCancel = false
        vpJob = viewModelScope.launch(Dispatchers.IO) {
            val r = runCatching {
                if (!vpEnsureModel()) throw IllegalStateException(tr("声纹模型还没下载"))
                var st = inj.vpEnroll(1, Voiceprint.ENROLL_S) ?: throw IllegalStateException(tr("注入服务版本较旧，不支持变声中录入：请停止变声后重新开始再试"))
                if (st.state == 4 && st.err == 2) throw IllegalStateException(tr("声纹模型还没送到变声进程：请停止变声后重新开始再试"))
                L.i("UI voiceprint enrollment (while voice changing) started")
                while (true) {
                    if (vpCancel) { inj.vpEnroll(0); throw IllegalStateException(tr("已取消")) }
                    when (st.state) {
                        1 -> vpProgress.value = tr("录音中 {0}/{1} 秒 · 电平 {2} dB：请用平常的音量连续说话（变声中，走实时链路）", st.sec, Voiceprint.ENROLL_S, st.levelDb.toInt())
                        2 -> vpProgress.value = tr("计算声纹…")
                        3 -> break
                        4 -> throw IllegalStateException(when (st.err) {
                            1 -> tr("变声已停止，录入中断")
                            2 -> tr("声纹模型还没送到变声进程：请停止变声后重新开始再试")
                            3 -> tr("有效语音太少：请离麦克风近一些，用平常的音量连续说话后重录")
                            5 -> tr("已取消")
                            else -> tr("录入失败：{0}", st.detail)
                        })
                        else -> throw IllegalStateException(tr("录入失败：{0}", "state=${st.state}"))
                    }
                    kotlinx.coroutines.delay(300)
                    st = inj.vpEnroll(2) ?: throw IllegalStateException(tr("变声已停止，录入中断"))
                }
                val e = st.emb ?: throw IllegalStateException(tr("声纹维度不对，请重新录入"))
                Voiceprint.saveComputed(ctx, e, st.consistency, st.windows)
            }
            vpProgress.value = null
            r.onSuccess { d -> syncVp(); pushVp(); L.i("UI voiceprint enrolled (while voice changing) valid windows=${d.windows} consistency=${"%.2f".format(d.consistency)}") }
                .onFailure { L.w("UI voiceprint enrollment (while voice changing) failed: ${it.message}") }
            withContext(Dispatchers.Main) {
                r.onSuccess { d -> toast(if (d.consistency < 0.6f) tr("声纹已录入，但录音里杂音或别人的声音偏多，建议安静环境重录") else tr("声纹已录入")) }
                    .onFailure { toast(tr("录入失败：{0}", it.message ?: it.javaClass.simpleName)) }
                done(r.isSuccess)
            }
        }
    }
    /**
     * after-211: suggested threshold for the voiceprint gate. [refresh] = recompute from the similarity measured after the current voiceprint enrollment, fetched from the shell while voice changing (call on an IO thread);
     * the computed suggestion is stored in prefs keyed by the voiceprint enrollment time and is still shown after voice changing stops; invalidated after re-enrollment. Only a suggestion, never changes the threshold the user set
     */
    fun vpSuggestion(refresh: Boolean): VpSuggest.Result? {
        val d = Voiceprint.load(ctx) ?: return null
        if (refresh && _state.value.liveOn && vpOn()) {
            val sims = com.taocrypt.micmask.inject.MicInjector.vpScores()
            val r = sims?.let { VpSuggest.suggest(it) }
            if (r != null) {
                val old = prefs.getFloat("vp_sug_thr", -1f).takeIf { prefs.getLong("vp_sug_t", 0L) == d.time }
                val oldN = prefs.getInt("vp_sug_n", 0)
                // When a suggestion already exists for the same voiceprint, overwrite it only if there are more samples (a few scores gathered again after switching engine / restarting the shell do not replace the earlier ones)
                if (old == null || r.n >= oldN) {
                    prefs.edit().putLong("vp_sug_t", d.time).putFloat("vp_sug_thr", r.thr).putFloat("vp_sug_low", r.low)
                        .putFloat("vp_sug_med", r.median).putInt("vp_sug_n", r.n).putInt("vp_sug_clamp", r.clamp).apply()
                    if (old == null || old != r.thr) L.i("UI voiceprint suggested threshold ${"%.2f".format(r.thr)}(measured ${r.n} times P10=${"%.2f".format(r.low)} median=${"%.2f".format(r.median)}, current ${"%.2f".format(vpThr())})")
                }
            }
        }
        if (prefs.getLong("vp_sug_t", 0L) != d.time) return null
        val thr = prefs.getFloat("vp_sug_thr", -1f).takeIf { it > 0f } ?: return null
        return VpSuggest.Result(thr, prefs.getFloat("vp_sug_low", 0f), prefs.getFloat("vp_sug_med", 0f), prefs.getInt("vp_sug_n", 0), prefs.getInt("vp_sug_clamp", 0))
    }
    /** One-tap adopt the suggested threshold (only changed when the user taps), pushed to the running engine */
    fun vpApplySuggestion(thr: Float) {
        val old = vpThr()
        setVpThr(thr); commitAiTune()
        L.i("UI voiceprint adopt suggested threshold ${"%.2f".format(old)} → ${"%.2f".format(vpThr())}")
    }
    /** Delete the enrolled voiceprint (and turn off the voiceprint gate) */
    fun vpDelete() {
        Voiceprint.delete(ctx)
        if (vpMode() == 1) saveVpMode(0)
        syncVp(); pushVp()
        L.i("UI voiceprint deleted")
    }
    // ---- Voiceprint focus (Alkove): Timbre learns the voiceprint (about 8 seconds), the JSON is stored in the private directory and handed to the shell via tune
    fun focusModelsReady(): Boolean = AlkoveStore.modelsReady(ctx)
    fun focusPrintTime(): Long? = AlkoveStore.printTime(ctx)
    /** Register the focus voiceprint. Cannot record while voice changing (the microphone is occupied by the injection path) */
    fun focusEnroll(done: (Boolean) -> Unit) {
        if (vpBusy()) return
        if (_state.value.liveOn) { toast(tr("变声中不能录入，先关闭变声")); done(false); return }
        if (!hasMicPermission()) { toast(tr("需要麦克风权限才能录音")); done(false); return }
        vpCancel = false
        vpJob = viewModelScope.launch(Dispatchers.IO) {
            val r = runCatching {
                if (!focusEnsureModels()) throw IllegalStateException(tr("声纹聚焦模型还没下载"))
                vpProgress.value = tr("准备录音…")
                AlkoveStore.enroll(ctx, { vpCancel }) { sec, p, db ->
                    vpProgress.value = tr("录音中 {0} 秒 · 已学习 {1}% · 电平 {2} dB：请用平常的音量连续说话", sec, (p * 100).toInt(), db.toInt())
                }
            }
            vpProgress.value = null
            r.onSuccess { syncVp(); pushVp(); L.i("UI focus voiceprint registered accepted=${it.accepted} rejected=${it.rejected} recording=${it.seconds}s") }
                .onFailure { L.w("UI focus voiceprint registration failed: ${it.message}") }
            withContext(Dispatchers.Main) {
                r.onSuccess { toast(if (it.rejected > it.accepted) tr("声纹已注册，但录音里杂音或别人的声音偏多，建议安静环境重录") else tr("声纹已注册")) }
                    .onFailure { toast(tr("注册失败：{0}", it.message ?: it.javaClass.simpleName)) }
                done(r.isSuccess)
            }
        }
    }
    /** Delete the focus voiceprint (mode unchanged, afterwards runs on the nearest voice) */
    fun focusDelete() {
        AlkoveStore.deletePrint(ctx)
        syncVp(); pushVp()
        L.i("UI focus voiceprint deleted (running on the nearest voice)")
    }
    fun aiRms(): Float = prefs.getFloat("ai_rms", 0f)
    fun aiFormant(): Float = prefs.getFloat("ai_formant", 0f)
    /** Formant algorithm (pref ai_formant_algo): 0 = PSOLA (default), 1 = envelope (experimental, LiveRvc.FORMANT_ENV) */
    fun aiFormantAlgo(): Int = prefs.getInt("ai_formant_algo", LiveRvc.FORMANT_PSOLA).coerceIn(0, 1)
    fun setAiFormantAlgo(v: Int) {
        val a = v.coerceIn(0, 1)
        prefs.edit().putInt("ai_formant_algo", a).apply(); vcfgTouch()
        com.taocrypt.micmask.inject.MicInjector.tuneFormantAlgo = a; clipEngine?.formantAlgo = a
        L.i("UI formant algorithm → ${LiveRvc.formantAlgoLabel(a)}")
        commitAiTune()
    }
    fun aiPhaseLock(): Boolean = prefs.getBoolean("ai_phase_lock", false)
    /**
     * First-sentence buffer guard (PR #9, experimental, pref ai_first_speech_guard, default off): during silence, leave enough "feature + synthesis" margin in the output buffer, to reduce the first sentence after silence being swallowed;
     * the cost is a slightly longer silence → speech latency (up to about one block length). Only effective on Snapdragon (not shown in the UI on non-Snapdragon, not enabled in the shell). A global item, not part of per-voice config
     */
    fun aiFirstSpeechGuard(): Boolean = prefs.getBoolean("ai_first_speech_guard", false)
    fun setAiFirstSpeechGuard(on: Boolean) {
        prefs.edit().putBoolean("ai_first_speech_guard", on).apply()
        com.taocrypt.micmask.inject.MicInjector.tuneFirstSpeechGuard = on
        L.i("UI first-phrase buffer guard (experimental) → ${if (on) "on" else "off"}")
        commitAiTune()
    }
    /** Input/output noise reduction (spectral gate): takes effect immediately, no reload */
    fun aiDnIn(): Boolean = prefs.getBoolean("ai_dn_in", false)
    fun aiDnOut(): Boolean = prefs.getBoolean("ai_dn_out", false)
    fun setAiDnIn(v: Boolean) { prefs.edit().putBoolean("ai_dn_in", v).apply(); com.taocrypt.micmask.inject.MicInjector.tuneDnIn = v; commitAiTune() }
    /** Input noise reduction algorithm: 0 = AI noise reduction (GTCRN, default) 1 = light (spectral gate); keep original % (GTCRN, default 25). Takes effect at once */
    fun aiDnAlgo(): Int = prefs.getInt("ai_dn_algo", 0).coerceIn(0, 1)
    fun aiDnDry(): Int = prefs.getInt("ai_dn_dry", 25).coerceIn(0, 100)
    fun setAiDnAlgo(v: Int) { prefs.edit().putInt("ai_dn_algo", v).apply(); com.taocrypt.micmask.inject.MicInjector.tuneDnAlgo = v; commitAiTune() }
    fun setAiDnDry(v: Int) { prefs.edit().putInt("ai_dn_dry", v).apply(); com.taocrypt.micmask.inject.MicInjector.tuneDnDry = v }
    fun setAiDnOut(v: Boolean) { prefs.edit().putBoolean("ai_dn_out", v).apply(); com.taocrypt.micmask.inject.MicInjector.tuneDnOut = v; commitAiTune() }
    /** Loudness follow / formant: no reload, commitAiTune pushes them to the running engine after release; phase locking reloads the synthesizer */
    fun setAiRms(v: Float) { prefs.edit().putFloat("ai_rms", v).apply(); vcfgTouch(); com.taocrypt.micmask.inject.MicInjector.tuneRms = v; clipEngine?.rmsFollow = v }
    fun setAiFormant(v: Float) { prefs.edit().putFloat("ai_formant", v).apply(); vcfgTouch(); com.taocrypt.micmask.inject.MicInjector.tuneFormant = v; clipEngine?.formant = v }
    fun setAiPhaseLock(v: Boolean) { prefs.edit().putBoolean("ai_phase_lock", v).apply(); vcfgTouch(); com.taocrypt.micmask.inject.MicInjector.tunePl = v; commitAiTune() }
    /** Vocoder (pref ai_vocoder = auto / ort / neon16 / npu) → 0 auto, 1 ORT full graph, 2 NEON fp16, 3 Snapdragon NPU */
    fun aiVocoder(): Int = when (prefs.getString("ai_vocoder", "auto")) { "ort" -> 1; "neon16" -> 2; "npu" -> 3; "gpu" -> 4; else -> 0 }
    /** HuBERT (content features) also goes to the Snapdragon NPU; default off */
    fun aiHubNpu(): Boolean = prefs.getBoolean("ai_hubert_npu", false)
    fun setAiHubNpu(on: Boolean) {
        if (on) useProc("npu")
        if (on == aiHubNpu()) return
        prefs.edit().putBoolean("ai_hubert_npu", on).apply()
        com.taocrypt.micmask.inject.MicInjector.tuneVoc = aiTuneVoc(); aiResetGen.intValue++
        L.i("AI HuBERT NPU → $on")
    }
    /** Value sent to the inference engine: vocoder 0..3, plus 4 when HuBERT is on the NPU, plus 8 when pitch uses FCPE (and the model is downloaded) (LiveRvc.FCPE_FLAG),
     *  plus 16 for NEON fused compute (PR #3, experimental, default off) (LiveRvc.FUSED_NEON_FLAG; the PR originally used 8, which conflicts with FCPE, changed to 16 when merging) */
    fun aiTuneVoc() = tuneVocOf(aiWay(), aiHubNpu() && procOn("npu"), aiF0Fcpe(), aiPitchBeside())
    private fun tuneVocOf(vocoder: Int, hubNpu: Boolean, fcpe: Boolean, beside: Boolean): Int {
        val fused = aiFusedNeon() && rvcCanUseNeon(vocoder)
        return (if (vocoder == 4) 1 or LiveRvc.GPU_FLAG else vocoder) or (if (hubNpu) 4 else 0) or procOff() or (if (fcpe && FcpeStore.ready(ctx)) LiveRvc.FCPE_FLAG else 0) or
            (if (fused) LiveRvc.FUSED_NEON_FLAG else 0) or (if (beside) LiveRvc.BESIDE_FLAG else 0)
    }
    // ---- Processors the AI may use: cpu / gpu / npu, all on by default. The CPU can't be left out where it is the only one
    fun procOn(p: String) = prefs.getBoolean("ai_use_$p", true)
    /** [aiVocoder] after the switches */
    fun aiWay() = if (procOn("cpu")) aiVocoder() else rvcWay(aiVocoder(), false, procOn("gpu") && gpuUsable(), procOn("npu") && npuUsable())
    private fun procOff() = (if (procOn("cpu")) 0 else LiveRvc.NO_CPU_FLAG) or (if (procOn("gpu")) 0 else LiveRvc.NO_GPU_FLAG) or (if (procOn("npu")) 0 else LiveRvc.NO_NPU_FLAG)
    private fun useProc(p: String) { if (!procOn(p)) { prefs.edit().putBoolean("ai_use_$p", true).apply(); com.taocrypt.micmask.inject.MicInjector.tuneVoc = aiTuneVoc(); aiResetGen.intValue++ } }
    fun setProc(p: String, on: Boolean) {
        prefs.edit().putBoolean("ai_use_$p", on).apply()
        if (!on && p == when (aiVocoder()) { 1, 2 -> "cpu"; 3 -> "npu"; 4 -> "gpu"; else -> "" }) setAiVocoder(0)   // a fixed choice on it becomes automatic
        com.taocrypt.micmask.inject.MicInjector.tuneVoc = aiTuneVoc(); commitAiTune(); aiResetGen.intValue++
        L.i("AI processor $p → $on")
    }
    fun aiPitchBeside() = prefs.getBoolean("ai_pitch_beside", false)
    fun setAiPitchBeside(on: Boolean) {
        prefs.edit().putBoolean("ai_pitch_beside", on).apply()
        com.taocrypt.micmask.inject.MicInjector.tuneVoc = aiTuneVoc(); aiResetGen.intValue++
        L.i("AI pitch beside speech analysis → $on")
    }
    /** Of this phone only: a backup from another one must not bring its speed along */
    private val SPEED_KEY = "speed_report@${android.os.Build.DEVICE}"
    /** Last speed test and the voice it ran with */
    internal fun speedReport() = prefs.getString(SPEED_KEY, null)?.let(SpeedReport::parse)?.to(prefs.getString("$SPEED_KEY.voice", "").orEmpty())
    /** Cloned voices in the last speed test: ms per 120 ms piece with 3, 2 and 1 refinement steps */
    internal fun cloneSpeed() = prefs.getString("$SPEED_KEY.mv2", null)?.let(SpeedReport::parseClone)
    // ---- Automatic setup: the speed test suggests, and with the switch on the app also applies it by itself
    fun aiAutoSetup() = prefs.getBoolean("ai_auto_setup", true)
    fun setAiAutoSetup(on: Boolean) { prefs.edit().putBoolean("ai_auto_setup", on).apply(); L.i("AI setup applied automatically → $on") }
    internal fun setupNow() = _state.value.let { AiSetup(it.aiTier, aiF0Fcpe() && fcpeReady(), aiVocoder(), aiHubNpu(), aiPitchBeside(), it.aiFeatTh, it.aiSynTh) }
    internal fun setupBest() = AiSetup.parse(prefs.getString("$SPEED_KEY.setup", null))
    private fun keepBest(s: AiSetup) = prefs.edit().putString("$SPEED_KEY.setup", s.pack()).apply()
    internal fun applySetup(s: AiSetup) {
        setAiVocoder(s.vocoder); setAiHubNpu(s.hubNpu); setAiPitchBeside(s.beside); setAiF0(s.fcpe); setAiTune(tier = s.tier, feat = s.feat, syn = s.syn)
        commitAiTune()
        L.i("AI setup applied: $s")
    }
    /** Refinement steps of cloned voices: 0 automatic, 1–3 fixed. Works while running */
    fun aiMv2Steps() = prefs.getInt("mv2_steps", 0).coerceIn(0, Mv2Steps.MAX)
    fun setAiMv2Steps(n: Int) {
        prefs.edit().putInt("mv2_steps", n).apply(); com.taocrypt.micmask.inject.MicInjector.tuneMv2Steps = aiMv2Steps(); aiResetGen.intValue++
        L.i("MeanVC2 refinement steps → ${if (n == 0) "automatic" else "$n"}")
        if (_state.value.liveOn) Thread { com.taocrypt.micmask.inject.MicInjector.pushTune() }.start()
    }
    /** The AI voice can't keep up. The lighter pitch method first, if the app may change settings; anything that changes how the voice sounds is the user's choice */
    private fun onTooSlow() {
        if (!_state.value.liveOn || _state.value.liveMode != 0) return
        if (aiAutoSetup() && slowFcpe()) { useFcpe(); return }
        _state.value = _state.value.copy(slowAsk = true, toast = tr("手机跟不上这个音色，声音会断。打开 MicMask 看看有什么更轻的办法"))
    }
    /** FCPE would help and is there */
    fun slowFcpe() = !liveVoiceMv2() && !aiF0Fcpe() && fcpeReady() && !aiHubNpu()
    fun useFcpe() { setAiF0(true); _state.value = _state.value.copy(slowAsk = false, toast = tr("手机跟不上，测音高已换成更轻的 FCPE。可以在 AI 的「高级」里换回来")) }
    fun dismissSlow() { _state.value = _state.value.copy(slowAsk = false) }
    fun aiModelReady() = LiveRvc.modelPresent(ctx)
    internal fun phoneSpecs() = PhoneInfo.specs(ctx, when {
        npuArch() == null -> if (npuUsable()) "MediaTek · " + tr("可以用") else tr("没有 MicMask 能用的")
        npuInstalled() -> "Hexagon ${npuArch()} · " + tr("可以用")
        else -> "Hexagon ${npuArch()} · " + tr("还没导入 NPU 组件")
    })
    /** Blocking, about half a second: one look at how busy the phone is. The second value only while the voice changer runs (an app itself can't read it) */
    internal fun phoneLoad() = LatencyProbe.collect(ctx, _state.value.aiTier, "") to com.taocrypt.micmask.inject.MicInjector.let { if (it.liveOn) it.sysStat() else null }

    /** Compute shaders need OpenGL ES 3.1 */
    fun gpuUsable() = (ctx.getSystemService(android.app.ActivityManager::class.java)?.deviceConfigurationInfo?.reqGlEsVersion ?: 0) >= 0x30001
    /** GPU makes the voice, NPU analyses the speech, CPU does the pitch and the rest. What the phone doesn't have is left out; the engine also falls back by itself */
    fun useAllProcessors() {
        listOf("cpu", "gpu", "npu").forEach { useProc(it) }
        setAiVocoder(if (gpuUsable()) 4 else 0); setAiHubNpu(npuUsable()); commitAiTune(); aiResetGen.intValue++
    }
    fun aiFusedNeon() = prefs.getBoolean("ai_fused_neon", false)
    fun setAiFusedNeon(on: Boolean) {
        prefs.edit().putBoolean("ai_fused_neon", on).apply()
        com.taocrypt.micmask.inject.MicInjector.tuneVoc = aiTuneVoc()
    }
    // ---- Pitch algorithm (2.1.1-alpha.27): pref ai_f0 = "rmvpe" (default) / "fcpe"
    fun aiF0Fcpe(): Boolean = prefs.getString("ai_f0", "rmvpe") == "fcpe"
    fun fcpeReady(): Boolean = FcpeStore.ready(ctx)
    // ---- MeanVC2 P2, extracting a voice (feat/meanvc2): voice page "More → Extract voice". Runs entirely in the app process and doesn't touch the injection process
    /** Extracted voiceprint that isn't saved yet */
    class Mv2Extracted(val emb: FloatArray, val voicedMs: Int, val usedMs: Int, val src: String)
    /** What is going on (recording / decoding / downloading / extracting), null = idle */
    val mvxStage = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    /** While recording: milliseconds recorded so far (-1 = not recording) and level */
    val mvxRecMs = kotlinx.coroutines.flow.MutableStateFlow(-1)
    val mvxRecDb = kotlinx.coroutines.flow.MutableStateFlow(-120f)
    val mvxResult = kotlinx.coroutines.flow.MutableStateFlow<Mv2Extracted?>(null)
    /** Message for the user (reason of a failure / too short, record again / saved) */
    val mvxMsg = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    @Volatile private var mvxJob: kotlinx.coroutines.Job? = null
    @Volatile private var mvxStopRec = false
    @Volatile private var mvxCancel = false
    fun mvxBusy() = mvxJob?.isActive == true
    fun mvxEncoderReady() = MeanVc2Store.speakerReady(ctx)
    fun mvxEncoderMb() = MeanVc2Store.speakerSizeMb(ctx)
    /** First-use dialog: the user ticked "the person agreed to the use of their voice" and confirmed the licence note */
    fun mvxConsented() = prefs.getBoolean("mv2_spk_consent", false)
    private fun mvxLive() = com.taocrypt.micmask.inject.MicInjector.liveOn || _state.value.liveOn
    fun mvxDeleteEncoder() {
        if (mvxBusy()) { toast(tr("正在提取音色，完成后再删")); return }
        val mb = MeanVc2Store.speakerSizeMb(ctx)
        MeanVc2Store.deleteSpeaker(ctx)
        L.i("voiceprint extraction: speaker encoder deleted (${mb}MB)")
        toast(tr("已删除说话人编码器（{0} MB）", mb))
    }
    // ---- Getting and deleting the MeanVC2 real-time kit (fbank/asr/gtm/dit/vocos): was in "Settings → Experiment: MeanVC2 speed test", moved to the bottom of the "Extract voice" page when the test was removed
    fun mv2ModelReady() = MeanVc2Store.ready(ctx)
    /** Files of the real-time kit missing on this phone (same criterion as ModelStore.locate: exists and > 1 KB) */
    fun mv2MissingFiles(): List<String> = MeanVc2Stream.FILES.values.filter { f -> java.io.File(MeanVc2Store.dir(ctx), f).let { !(it.isFile && it.length() > 1024) } }
    /** Whether the base models of the current engine are complete; if not, shows the matching dialog (MeanVC2 kit / RVC base models), logs it, resets liveOn and returns false */
    private fun engineModelsOk(mv2: Boolean, why: String, start: Boolean = true): Boolean {
        if (mv2) {
            val miss = mv2MissingFiles()
            if (miss.isEmpty()) return true
            L.w("$why: voiceprint voice, MeanVC2 real-time kit is missing ${miss.joinToString()}")
            _state.value = if (start) _state.value.copy(liveOn = false, liveMsg = tr("缺 MeanVC2 实时套装：{0}", miss.joinToString(", ")), mv2MissDialog = miss)
                else _state.value.copy(mv2MissDialog = miss)
        } else {
            if (!baseMissing()) return true
            L.w("$why: RVC voice, missing base models ${baseMissingFiles().joinToString()}")
            _state.value = if (start) _state.value.copy(liveOn = false, liveMsg = tr("缺基础模型：请在 AI 变声页「导入模型」导入 HuBERT 和 RMVPE"), baseMissDialog = true)
                else _state.value.copy(baseMissDialog = true)
        }
        return false
    }
    fun dismissMv2Miss() { _state.value = _state.value.copy(mv2MissDialog = emptyList()) }
    fun mv2ModelBytes() = MeanVc2Store.sizeBytes(ctx)
    // ---------------------------------------------------------------- High-frequency restoration (voice page, AI "Advanced → Experimental features", only shown with MeanVC2 voices, off by default)
    /**
     * Switch / engine changed: updates the value to send, and while running pushes it to shell at once over TX_LIVE_TUNE (MeanVc2Live switches with the next block). The precision isn't pushed: shell only has the LavaSR copy it received, so it applies from the next start
     */
    private fun bwePush() {
        val m = BweSr.liveMode(ctx)
        val inj = com.taocrypt.micmask.inject.MicInjector
        if (m == inj.tuneBwe) return
        inj.tuneBwe = m
        if (_state.value.liveOn) { L.i("UI high-frequency restoration: sent ${com.taocrypt.micmask.LiveRvc.bweModeLabel(m)} while changing the voice"); Thread { inj.pushTune() }.start() }
    }
    fun bweOn() = BweSr.on(ctx)
    fun bweEngine() = BweSr.engine(ctx).ordinal
    fun bwePrec() = BweSr.prec(ctx).ordinal
    /** Files of the high-frequency models still to import (empty = nothing to ask); shown as a dialog that leads to the import */
    val bweAsk = MutableStateFlow<List<Mv2Import.Spec>>(emptyList())
    /** Switch it on as soon as the files asked for are imported */
    @Volatile private var bweWant = false
    val bweGen = androidx.compose.runtime.mutableIntStateOf(0)
    private fun bwePrepareAsk(turnOn: Boolean) { bweWant = turnOn; bweAsk.value = BweSr.missingSets(ctx).map { Mv2Import.sr(it) } }

    fun setBweOn(v: Boolean) {
        if (!v) { BweSr.setOn(ctx, false); bweGen.intValue++; bwePush(); return }
        if (BweSr.missingSets(ctx).isEmpty()) { BweSr.setOn(ctx, true); bweGen.intValue++; bwePush(); return }
        bwePrepareAsk(true)
    }
    fun setBweEngine(i: Int) {
        BweSr.setEngine(ctx, BweSr.Engine.entries[i.coerceIn(0, 2)]); bweGen.intValue++; bwePush()
        if (BweSr.on(ctx) && BweSr.missingSets(ctx).isNotEmpty()) bwePrepareAsk(false)
    }
    fun setBwePrec(i: Int) {
        BweSr.setPrec(ctx, BweSr.Prec.entries[i.coerceIn(0, 2)]); bweGen.intValue++
        if (_state.value.liveOn) L.i("UI high-frequency precision: changed while the voice is being changed, applies the next time voice changing starts (the shell only has the LavaSR copied for this run)")
        if (BweSr.on(ctx) && BweSr.missingSets(ctx).isNotEmpty()) bwePrepareAsk(false)
    }
    fun bweAskDismiss() { bweWant = false; bweAsk.value = emptyList() }
    /** After an import: the switch the user wanted goes on once every file is there */
    private fun bweImported() {
        if (bweWant && BweSr.missingSets(ctx).isEmpty()) { bweWant = false; BweSr.setOn(ctx, true) }
        if (bweAsk.value.isNotEmpty()) bweAsk.value = BweSr.missingSets(ctx).map { Mv2Import.sr(it) }
        bweGen.intValue++; bwePush()
    }
    fun bweModelBytes() = MeanVc2Store.srBytes(ctx)
    fun bweDelete() { MeanVc2Store.deleteSr(ctx); BweSr.setOn(ctx, false); bweGen.intValue++; bwePush() }

    // ---- round5: importing MeanVC2 by hand (real-time kit fbank/asr/dit/vocos/gtm, speaker encoder speaker.int8.onnx; may be in one zip)
    /** Collected during this import: names of the files that passed, errors, encoder skipped because the licence wasn't accepted */
    private class Mv2Batch { val ok = LinkedHashSet<String>(); val errs = ArrayList<String>(); var spkNoConsent = false }

    /** Imports it and returns true if it is a MeanVC2 file (the encoder only after its licence was accepted, otherwise noted as skipped); returns false if not */
    private fun mv2ImportEntry(name: String, input: java.io.InputStream, b: Mv2Batch, tick: (String, Long) -> Unit = { _, _ -> }): Boolean {
        val spec = Mv2Import.identify(name) ?: return false
        if (spec.name != name.substringAfterLast('/')) L.i("MeanVC2 import by hand: $name recognized as ${spec.name}")
        if (spec.speaker && !mvxConsented()) { b.spkNoConsent = true; L.w("MeanVC2 import by hand: speaker encoder licence not accepted yet, skipping $name"); return true }
        val r = runCatching { MeanVc2Store.importOne(ctx, spec, input) { n -> tick(spec.name, n) } }
            .getOrElse { MeanVc2Store.Imported(spec, tr("{0} 导入失败：{1}", spec.name, it.message ?: it.javaClass.simpleName)) }
        if (r.err == null) b.ok += spec.name else b.errs += r.err
        return true
    }

    /** Message at the end of the import: how many passed, what the real-time kit still lacks, which one is wrong */
    private fun mv2BatchMsg(b: Mv2Batch): String? {
        if (b.ok.isEmpty() && b.errs.isEmpty() && !b.spkNoConsent) return null
        val miss = runCatching { MeanVc2Store.finishImport(ctx, b.ok) }.getOrElse { L.e("MeanVC2 import by hand: sorting the files failed", it); emptyList() }
        val parts = ArrayList<String>()
        val streamOk = Mv2Import.STREAM.count { it.name in b.ok }; val srOk = Mv2Import.SR.count { it.name in b.ok }
        if (streamOk > 0) parts += if (miss.isEmpty()) tr("MeanVC2 模型已导入，可以用了") else tr("MeanVC2 模型已导入 {0} 个，还缺 {1}", streamOk, miss.joinToString(", "))
        if (Mv2Import.SPEAKER.name in b.ok) parts += tr("说话人编码器已导入，可以提取音色了")
        if (srOk > 0) { parts += tr("高频补全模型已导入 {0} 个", srOk); android.os.Handler(android.os.Looper.getMainLooper()).post { bweImported() } }
        if (b.spkNoConsent) parts += tr("说话人编码器没有导入：请先在「提取音色」页同意许可说明后再导入")
        if (b.errs.isNotEmpty()) parts += tr("未导入：{0}", b.errs.joinToString("; "))
        L.i("MeanVC2 import by hand: passed ${b.ok.joinToString().ifEmpty { "none" }}; ${b.errs.size} failed; still missing from the real-time kit: ${miss.joinToString().ifEmpty { "nothing" }}")
        return parts.joinToString("; ")
    }

    /** "Import by hand" on the "Extract voice" page / after a failed download: choose files or a zip (several at once) */
    fun mv2ImportFiles(uris: List<Uri>) {
        if (uris.isEmpty()) return
        if (mvxLive()) { toast(tr("正在实时变声，请先停止变声再导入")); return }
        if (mvxBusy() || mvxPreview.value == 1) { toast(tr("正在处理，请稍候")); return }
        mvxMsg.value = null
        mvxJob = viewModelScope.launch(Dispatchers.IO) {
            val b = Mv2Batch(); var other = 0
            try {
                for ((name, l) in pieces(uris) { Mv2Import.identify(it) != null }) {
                    mvxStage.value = tr("正在导入 {0}…", name)
                    if (l == null) b.errs += tr("{0}：分片不全。请把它的所有分片下载完整，并一起选中再导入", name)
                    else joined(l).use { mv2ImportEntry(name, it, b) }
                }
                for (u in uris) {
                    val disp = queryName(u) ?: u.lastPathSegment.orEmpty()
                    mvxStage.value = tr("正在导入 {0}…", disp)
                    val tick = { nm: String, n: Long -> mvxStage.value = tr("正在导入并校验 {0}（{1} MB）…", nm, n shr 20) }
                    if (disp.lowercase().endsWith(".zip")) {
                        ctx.contentResolver.openInputStream(u)!!.use { raw ->
                            java.util.zip.ZipInputStream(raw.buffered(1 shl 20)).use { z ->
                                while (true) { val e = z.nextEntry ?: break; if (!e.isDirectory && !mv2ImportEntry(e.name, z, b, tick)) other++ }
                            }
                        }
                    } else if (Mv2Import.identify(disp) != null) ctx.contentResolver.openInputStream(u)!!.use { mv2ImportEntry(disp, it, b, tick) }
                    else if (!Pieces.RE.matches(disp)) other++
                }
                val msg = mv2BatchMsg(b) ?: tr("没找到 MeanVC2 模型文件（fbank.onnx、asr.int8.onnx、dit.int8.onnx、vocos.int8.onnx、gtm.onnx、speaker.int8.onnx、高频补全的三个文件，或装着它们的 zip）")
                mvxMsg.value = msg; toast(msg)   // also started from dialogs on other pages
            } catch (t: Throwable) {
                L.e("MeanVC2 import by hand failed", t); mvxMsg.value = tr("导入失败：{0}", t.message ?: t.javaClass.simpleName)
            } finally { mvxStage.value = null }
        }
    }
    /** Remembers that the user accepted the encoder's licence (same dialog before importing by hand) */
    fun mvxConsent() {
        prefs.edit().putBoolean("mv2_spk_consent", true).apply()
        L.i("voiceprint extraction: the user accepted the encoder licence (CC BY-SA 3.0) and ticked that the owner of the voice agrees (import by hand)")
    }

    /** Deletes the real-time kit; not while voice changing runs / while extracting or making a preview (the engine is reading these files) */
    fun mv2ModelDelete() {
        if (mvxLive()) { toast(tr("正在实时变声，请先停止变声再删除")); return }
        if (mvxBusy() || mvxPreview.value == 1) { toast(tr("正在处理，请稍候")); return }
        val sz = SizeFmt.of(MeanVc2Store.sizeBytes(ctx))
        MeanVc2Store.delete(ctx)
        File(ctx.cacheDir, "meanvc2-bench.wav").delete()  // Also removes the conversion results left by the deleted "MeanVC2 speed test"
        L.i("MeanVC2 models: real-time kit deleted ($sz)")
        toast(tr("已删除 MeanVC2 模型（{0}）", sz))
    }
    fun mvxCancelJob() { mvxCancel = true; mvxStopRec = true }
    /** Whether extracting may start; if not, returns the reason (shown to the user) */
    private fun mvxBlocked(): String? = when {
        mvxLive() -> tr("正在实时变声，请先停止变声再提取音色")
        mvxBusy() -> tr("正在处理，请稍候")
        !mvxEncoderReady() -> tr("还没导入说话人编码器")
        else -> null
    }
    /** Extracts after recording 5–10 seconds with the phone's microphone (AudioRecord in the app process, without injection) */
    fun mvxRecord() {
        mvxBlocked()?.let { mvxMsg.value = it; return }
        mvxStopRec = false; mvxCancel = false; mvxMsg.value = null; mvxResult.value = null
        mvxJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                mvxStage.value = tr("录音中…"); mvxRecMs.value = 0
                L.i("voiceprint extraction: recording started (${MeanVc2Speaker.REC_MIN_S}–${MeanVc2Speaker.REC_MAX_S} s, 16 kHz)")
                val x = MeanVc2Speaker.record({ mvxStopRec }) { ms, db -> mvxRecMs.value = ms; mvxRecDb.value = db }
                mvxRecMs.value = -1
                if (mvxCancel) throw java.util.concurrent.CancellationException()
                L.i("voiceprint extraction: recording ended ${x.size * 1000 / MeanVc2Speaker.SR}ms")
                mvxProcess(x, tr("录音"))
            } catch (t: Throwable) { mvxFail(t) } finally { mvxRecMs.value = -1; mvxStage.value = null }
        }
    }
    /** The user may stop after at least [MeanVc2Speaker.REC_MIN_S] seconds */
    fun mvxStopRecord() { if (mvxRecMs.value >= MeanVc2Speaker.REC_MIN_S * 1000) mvxStopRec = true }
    /** Choose an audio file (SAF): wav is decoded here, m4a / mp3 and others by MediaExtractor + MediaCodec, converted to 16 kHz mono, then extracted */
    fun mvxPickFile(uri: Uri, srcName: String? = null) {
        mvxBlocked()?.let { mvxMsg.value = it; return }
        mvxStopRec = false; mvxCancel = false; mvxMsg.value = null; mvxResult.value = null
        mvxJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                mvxStage.value = tr("正在读取并解码…")
                // A voiceprint uses at most 20 s of speech, so only the first 60 s of long files are decoded, to avoid having a whole song in memory
                val d = AudioIo.decodeTo16k(ctx, uri, maxSec = 60)
                L.i("voiceprint extraction: decoded ${d.sourceName}, original rate ${d.originRate} → 16k ${d.samples.size * 1000L / MeanVc2Speaker.SR}ms")
                if (mvxCancel) throw java.util.concurrent.CancellationException()
                mvxProcess(d.samples, srcName ?: d.sourceName)
            } catch (t: Throwable) { mvxFail(t) } finally { mvxStage.value = null }
        }
    }
    private fun mvxFail(t: Throwable) {
        if (t is java.util.concurrent.CancellationException) { L.i("voiceprint extraction: cancelled"); mvxMsg.value = tr("已取消"); return }
        L.e("voiceprint extraction failed", t)
        mvxMsg.value = tr("失败：{0}", t.message ?: t.javaClass.simpleName)
    }
    /** 16 kHz mono → cut the silence at both ends → at least 3 s of speech → load the encoder and run it once → release it at once */
    private fun mvxProcess(x16: FloatArray, src: String) {
        val tr0 = MeanVc2Speaker.trim(x16)
        L.i("voiceprint extraction: silence trimmed, start ${tr0.headMs}ms end ${tr0.tailMs}ms, ${tr0.wav.size * 1000L / MeanVc2Speaker.SR}ms left, ${tr0.voicedMs}ms of speech")
        if (tr0.voicedMs < MeanVc2Speaker.MIN_VOICED_MS) {
            mvxMsg.value = tr("有效语音只有 {0} 秒，至少要 3 秒：请离麦克风近一些，用平常的音量连续说话后重录", "%.1f".format(tr0.voicedMs / 1000f))
            return
        }
        val wav = if (tr0.wav.size > MeanVc2Speaker.SR * MeanVc2Speaker.MAX_INPUT_S) tr0.wav.copyOf(MeanVc2Speaker.SR * MeanVc2Speaker.MAX_INPUT_S) else tr0.wav
        if (mvxLive()) throw IllegalStateException(tr("正在实时变声，请先停止变声再提取音色"))
        val f = MeanVc2Store.speakerFile(ctx) ?: throw IllegalStateException(tr("还没导入说话人编码器"))
        mvxStage.value = tr("加载说话人编码器…")
        val threads = Runtime.getRuntime().availableProcessors().coerceIn(1, 4)
        val emb = MeanVc2Speaker.load(f, threads).use { enc ->
            L.i("voiceprint extraction: encoder loaded in ${enc.loadMs}ms ($threads threads)")
            if (mvxCancel) throw java.util.concurrent.CancellationException()
            mvxStage.value = tr("正在提取音色…")
            val t0 = System.nanoTime()
            enc.embed(wav).also { L.i("voiceprint extraction: encoding ${wav.size * 1000L / MeanVc2Speaker.SR}ms of audio took ${(System.nanoTime() - t0) / 1_000_000}ms, norm ${"%.3f".format(kotlin.math.sqrt(it.sumOf { v -> v.toDouble() * v }))}") }
        }
        L.i("voiceprint extraction: encoder released")
        mvxResult.value = Mv2Extracted(emb, tr0.voicedMs, wav.size * 1000 / MeanVc2Speaker.SR, src)
    }
    /** Handed back by the quick recorder (floating window): extract a voice / add to the "Quick recordings" group of the sound packs / import as local audio / file to convert (round5) */
    private fun onQuickRec(r: QuickRec.Result) {
        val u = Uri.fromFile(r.file)
        L.i("quick recorder: handling ${r.target} ${r.file.name} ${r.ms}ms from ${if (r.src == 1) "the sound of other apps" else "the microphone"}")
        when (r.target) {
            QuickRec.TARGET_MV2 -> mvxPickFile(u, tr("悬浮窗录音"))
            QuickRec.TARGET_SFX -> importToGroup(listOf(u), tr("快捷录音"))
            QuickRec.TARGET_LOCAL -> importSounds(listOf(u), fx = false)
            QuickRec.TARGET_FILE -> {
                if (_state.value.busy || _state.value.recording) { _state.value = _state.value.copy(toast = tr("正在处理其他任务，悬浮窗录音没有载入，稍后再试")); return }
                pickAudio(u)
            }
            else -> L.w("quick recorder: unknown caller ${r.target}")
        }
    }
    fun mvxDiscard() { mvxPreviewStop(); mvxResult.value = null; mvxMsg.value = null; mvxPrevHasBwe.value = false }
    // ---- P3 preview: about the first 6 s of the built-in male voice + 0.5 s of silence are converted in the app process (not in real time) with the voiceprint just extracted, then played
    /** Preview state: 0 idle, 1 being made (including getting the MeanVC2 models), 2 playing */
    val mvxPreview = kotlinx.coroutines.flow.MutableStateFlow(0)
    @Volatile private var mvxPrevFor: Mv2Extracted? = null
    private fun mvxPrevFile() = File(ctx.cacheDir, "meanvc2-preview.wav")
    /** Preview with high-frequency restoration (48 kHz); not made if restoration is off or its model is missing */
    private fun mvxPrevBweFile() = File(ctx.cacheDir, "meanvc2-preview-bwe48.wav")
    /** Comparing previews: true = play the one with high-frequency restoration, false = the original (16 kHz); only matters if the first exists */
    val mvxPrevBwe = kotlinx.coroutines.flow.MutableStateFlow(true)
    /** This preview has a version with high-frequency restoration (can be compared) */
    val mvxPrevHasBwe = kotlinx.coroutines.flow.MutableStateFlow(false)
    /** Comparison switch: changing it while playing plays the other version from the start */
    fun mvxPreviewAb(bweOn: Boolean) {
        if (mvxPrevBwe.value == bweOn) return
        mvxPrevBwe.value = bweOn
        L.i("voiceprint extraction: comparing the preview → ${if (bweOn) "with high-frequency restoration" else "original"}")
        if (mvxPreview.value == 2) { VoicePreviewPlayer.stop(); mvxPreview.value = 0; mvxPreviewToggle() }
    }
    fun mvxPreviewStop() {
        VoicePreviewPlayer.stop()
        if (mvxPreview.value == 2) mvxPreview.value = 0
    }
    fun mvxPreviewToggle() {
        when (mvxPreview.value) {
            1 -> return
            2 -> { mvxPreviewStop(); return }
        }
        val r = mvxResult.value ?: return
        if (mvxLive()) { mvxMsg.value = tr("正在实时变声，试听会抢 CPU，请先停止变声"); return }
        if (!MeanVc2Store.ready(ctx)) { mvxMsg.value = tr("试听需要 MeanVC2 模型，请先在本页导入"); return }
        if (mvxBusy()) { mvxMsg.value = tr("正在处理，请稍候"); return }
        mvxPreview.value = 1; mvxMsg.value = null
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val f = mvxPrevFile()
                val fb = mvxPrevBweFile()
                val bweFiles = BweSr.offlineFiles(ctx)
                if (mvxPrevFor !== r || !f.isFile || (bweFiles != null) != fb.isFile) {
                    mvxStage.value = tr("正在生成试听…")
                    val sr = MeanVc2Stream.SR
                    val src0 = MeanVc2Clip.source(ctx)
                    val src = src0.copyOf(minOf(src0.size, sr * 6)) + FloatArray(sr / 2)
                    val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
                    val t0 = System.nanoTime()
                    val out = java.io.ByteArrayOutputStream(src.size * 2)
                    val y16 = ArrayList<FloatArray>()
                    MeanVc2Stream.load(MeanVc2Store.dir(ctx), threads).use { s ->
                        s.setTarget(r.emb)
                        var i = 0
                        while (i < src.size) {
                            if (mvxLive()) throw IllegalStateException(tr("正在实时变声，试听会抢 CPU，请先停止变声"))
                            val n = minOf(MeanVc2Stream.CHUNK, src.size - i)
                            val y = s.process(src.copyOfRange(i, i + n)); y16 += y
                            for (v in y) { val x = (v.coerceIn(-1f, 1f) * 32767).toInt(); out.write(x and 0xff); out.write((x shr 8) and 0xff) }
                            i += n
                        }
                    }
                    MeanVc2Clip.writeWav(f, out.toByteArray())
                    L.i("voiceprint extraction: preview made ${out.size() / 2 * 1000L / sr}ms in ${(System.nanoTime() - t0) / 1_000_000}ms ($threads threads)")
                    // High-frequency restoration on: the same piece is also restored to 48 kHz as a whole and saved separately for comparing
                    fb.delete()
                    if (bweFiles != null) {
                        mvxStage.value = tr("正在生成高频补全版…")
                        val t1 = System.nanoTime()
                        val all = FloatArray(y16.sumOf { it.size }).also { a -> var w = 0; for (c in y16) { System.arraycopy(c, 0, a, w, c.size); w += c.size } }
                        val y48 = BweSr.open(bweFiles.lava, bweFiles.nova).use { m -> BweSr.process(all, m) }
                        val b = java.io.ByteArrayOutputStream(y48.size * 2)
                        for (v in y48) { val x = (v.coerceIn(-1f, 1f) * 32767).toInt(); b.write(x and 0xff); b.write((x shr 8) and 0xff) }
                        MeanVc2Clip.writeWav(fb, b.toByteArray(), 48000)
                        L.i("voiceprint extraction: preview with high-frequency restoration made ($bweFiles) 48 kHz ${y48.size * 1000L / 48000}ms in ${(System.nanoTime() - t1) / 1_000_000}ms")
                    }
                    mvxPrevFor = r
                }
                mvxPrevHasBwe.value = fb.isFile
                val play = if (fb.isFile && mvxPrevBwe.value) fb else f
                kotlinx.coroutines.withContext(Dispatchers.Main) {
                    if (mvxResult.value !== r) { mvxPreview.value = 0; return@withContext }
                    VoicePreviewPlayer.play(play, onEnd = { mvxPreview.value = 0 }, onError = { e -> mvxPreview.value = 0; mvxMsg.value = tr("试听播放失败：{0}", e) })
                    mvxPreview.value = 2
                }
            } catch (t: Throwable) {
                L.e("voiceprint extraction: preview failed", t)
                mvxPreview.value = 0; mvxMsg.value = tr("试听失败：{0}", t.message ?: t.javaClass.simpleName)
            } finally { mvxStage.value = null; if (mvxPreview.value == 1) mvxPreview.value = 0 }
        }
    }
    private var mvxSaved = ""
    /** Saves it as a voiceprint voice <voice>_mv2.emb (same format as the test voiceprint), shown name = [name]; returns whether it worked */
    fun mvxSave(name: String): Boolean {
        val r = mvxResult.value ?: return false
        val nm = name.trim().take(40)
        if (nm.isEmpty()) { mvxMsg.value = tr("请输入名称"); return false }
        val d = ModelStore.internalDir(ctx).apply { mkdirs() }
        val stamp = java.text.SimpleDateFormat("yyyyMMddHHmmss", java.util.Locale.ROOT).format(java.util.Date())
        var v = "vp$stamp"; var i = 2
        while (ModelStore.isMv2(ctx, v) || ModelStore.voices(ctx).contains(v)) v = "vp${stamp}_${i++}"
        val ok = runCatching {
            writeAtomic(File(d, ModelStore.mv2Emb(v))) { tmp -> tmp.writeText(MeanVc2Speaker.embText(r.emb)) }
            MeanVc2Live.readEmb(File(d, ModelStore.mv2Emb(v)))
        }.onFailure { L.e("voiceprint extraction: saving failed", it); mvxMsg.value = tr("保存失败：{0}", it.message) }.isSuccess
        if (!ok) return false
        ModelStore.setVoiceAlias(ctx, v, nm)
        L.i("voiceprint extraction: voiceprint voice $v saved (shown as $nm, ${r.voicedMs}ms of speech, source ${r.src})")
        refreshVoices()
        mvxPreviewStop(); mvxResult.value = null; mvxSaved = v
        mvxMsg.value = tr("已保存为音色「{0}」，在变声页的音色列表里选它即可用 MeanVC2 实时变声", nm)
        return true
    }
    /** Switch the pitch algorithm: while voice changing only the pitch session is swapped (the stream does not stop); a just-downloaded model is first handed to the injection process */
    fun setAiF0(fcpe: Boolean) {
        val k = if (fcpe) "fcpe" else "rmvpe"
        if (k == prefs.getString("ai_f0", "rmvpe")) return
        prefs.edit().putString("ai_f0", k).apply(); vcfgTouch()
        val v = aiTuneVoc()
        com.taocrypt.micmask.inject.MicInjector.tuneVoc = v; aiResetGen.intValue++
        clipEngine?.setVocoder(v)
        L.i("AI pitch algorithm → $k${if (fcpe && !FcpeStore.ready(ctx)) " (model not downloaded, still using RMVPE)" else ""}")
        if (_state.value.liveOn && _state.value.liveMode == 0) Thread {
            val inj = com.taocrypt.micmask.inject.MicInjector
            if (fcpe) inj.sendLiveModels(ctx, ModelStore.liveNames(ctx))?.let { L.w("Handing the FCPE model to the injection process failed: $it") }
            inj.pushTune()
        }.start()
    }
    fun fcpeDelete() {
        if (aiF0Fcpe()) setAiF0(false)
        FcpeStore.delete(ctx)
        L.i("FCPE pitch model deleted")
    }
    // ---- Silent-segment protection (live, 2.1.1-alpha.27): pref ai_protect, 0..0.5, 0.5 = off; stored separately from file voice changing's protect
    fun aiProtect(): Float = prefs.getFloat("ai_protect", 0.33f).coerceIn(0f, 0.5f)
    /** No model reload: while dragging update the field, after release commitAiTune pushes it to the running engine */
    fun setAiProtect(v: Float) {
        val n = v.coerceIn(0f, 0.5f)
        prefs.edit().putFloat("ai_protect", n).apply(); vcfgTouch()
        com.taocrypt.micmask.inject.MicInjector.tuneProtect = n
        clipEngine?.protect = n
    }
    /** Change the vocoder: while running, pushed to the injection process (reloads the synthesizer, 1~3 s pause; first use of NEON also needs splitting the model) */
    fun setAiVocoder(v: Int) {
        val k = when (v) { 1 -> "ort"; 2 -> "neon16"; 3 -> "npu"; 4 -> "gpu"; else -> "auto" }
        when (v) { 1, 2 -> useProc("cpu"); 3 -> useProc("npu"); 4 -> useProc("gpu") }   // choosing a way switches its processor on
        if (k == prefs.getString("ai_vocoder", "auto")) return
        prefs.edit().putString("ai_vocoder", k).apply()
        com.taocrypt.micmask.inject.MicInjector.tuneVoc = aiTuneVoc(); aiResetGen.intValue++
        L.i("AI vocoder → $k")
    }
    // ---- Snapdragon NPU component (QNN, imported by the user from the official AAR)
    /** null = this device is not a known Snapdragon; otherwise the HTP architecture */
    fun npuArch(): String? = QnnPack.deviceArch()
    /** Dimensity NPU vocoder (LiteRT, in testing): no component to download, shown on Dimensity with Android 12 or newer */
    fun mtkNpu(): Boolean = runCatching { com.taocrypt.micmask.MtkVocoder.supported }.getOrDefault(false)
    /** In system permission mode the injection service is in the App process, so the App-internal fallback directory is recognized (the shell process of Shizuku / ROOT cannot read it) */
    private fun npuDirs(arch: String) = QnnPack.appDirs(ctx, arch, allowInternal = com.taocrypt.micmask.inject.MicInjector.local)
    /** Queried fresh every time (after the external / fallback directory is deleted by a cleaner app, the UI returns to "not downloaded") */
    fun npuInstalled(): Boolean = npuArch()?.let { QnnPack.installedDir(npuDirs(it), it) != null } ?: false
    /** For the processor switches: Snapdragon with its component, or a Dimensity chip, which needs no import */
    fun npuUsable() = npuInstalled() || mtkNpu() && com.taocrypt.micmask.MtkVocoder.listed(android.os.Build.SOC_MODEL)
    /** Delete the NPU component */
    fun npuDelete() {
        val arch = npuArch() ?: return
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val dirs = QnnPack.appDirs(ctx, arch, allowInternal = true)   // delete both (the fallback directory may have been installed earlier in system permission mode)
            val ok = QnnPack.deleteAll(dirs); syncTune()
            L.i("NPU component: deleted ${dirs.joinToString { it.path }} (success=$ok)")
        }
    }

    /** Whether this device's CPU supports the NEON fp16 vocoder (ARMv8.2 asimdhp) */
    fun neonVocoderSupported(): Boolean = NeonVocoder.fp16Supported()
    fun aiIndex(): Float = prefs.getFloat("ai_index", 0.3f)
    /** Retrieval ratio: no model reload, pushed to the running engine after release */
    fun setAiIndex(v: Float) {
        prefs.edit().putFloat("ai_index", v).apply(); vcfgTouch()
        com.taocrypt.micmask.inject.MicInjector.tuneIdx = v
        clipEngine?.indexRate = v
    }
    /** Upper limit of retrieval entries kept when importing .index: 10k (default) / 30k / all (Int.MAX_VALUE, automatically limited by memory); only affects later imports */
    fun indexCap(): Int = IndexConvert.cap(ctx)
    fun setIndexCap(v: Int) {
        val n = if (v in IndexConvert.CAPS) v else IndexConvert.CAP_DEFAULT
        prefs.edit().putInt(IndexConvert.CAP_KEY, n).apply()
        L.i("Retrieval entry limit → ${if (n == Int.MAX_VALUE) "all (this device at most about ${IndexConvert.maxKeepV2()} v2 entries)" else "$n"}; takes effect after re-importing .index")
    }
    fun indexCapMaxV2(): Int = IndexConvert.maxKeepV2()
    /** The current voice is a MeanVC2 voiceprint voice (P3: the screen hides what only works with RVC) */
    fun liveVoiceMv2(): Boolean = ModelStore.currentVoice(ctx)?.let { ModelStore.isMv2(ctx, it) } == true
    /** The selected voice is an RVC voice (there is a current voice and it isn't a MeanVC2 voiceprint voice); for "Try MeanVC2" in "Latency too high?" */
    fun liveVoiceIsRvc(): Boolean = ModelStore.currentVoice(ctx)?.let { !ModelStore.isMv2(ctx, it) } == true
    fun voiceHasIndex(): Boolean = ModelStore.currentVoice(ctx)?.let { ModelStore.hasIndex(ctx, it) } == true
    /** AI live advanced parameters; pushed to the injection process while running (a changed tier/threads reloads the model, about 1~3 s pause) */
    fun setAiTune(tier: Int = _state.value.aiTier, gate: Float = _state.value.aiGate, feat: Int = _state.value.aiFeatTh, syn: Int = _state.value.aiSynTh) {
        val st = _state.value
        if (tier == st.aiTier && gate == st.aiGate && feat == st.aiFeatTh && syn == st.aiSynTh) return
        _state.value = st.copy(aiTier = tier, aiGate = gate, aiFeatTh = feat, aiSynTh = syn)
        prefs.edit().putInt("ai_tier", tier).putFloat("ai_gate", gate).putInt("ai_feat_th", feat).putInt("ai_syn_th", syn).apply()
        syncTune()
        L.i("AI advanced parameters: tier=$tier gate=${gate}dB threads=$feat/$syn")
    }
    /** Pushed to the running engine after a slider is released / an option is tapped */
    /** round7 R1: 800 ms debounce. Repeatedly tapping the tier / dragging the thread slider pushes only the last one, so the injection process does not reload the model repeatedly within 1–2 s */
    @Volatile private var tuneJob: kotlinx.coroutines.Job? = null
    fun setSpeedProfile(p: SpeedProfile) {
        setAiTune(tier = p.tier, feat = SpeedProfile.FEAT, syn = SpeedProfile.SYN); setAiF0(p.fcpe && fcpeReady()); commitAiTune()
        L.i("UI speed profile → $p (suggested ${SpeedProfile.suggested}, ${SpeedProfile.topKhz / 1000} MHz)")
    }
    fun commitAiTune() {
        if (!(_state.value.liveOn && _state.value.liveMode == 0)) return
        tuneJob?.cancel()
        tuneJob = viewModelScope.launch {
            kotlinx.coroutines.delay(800)
            if (_state.value.liveOn && _state.value.liveMode == 0) Thread { com.taocrypt.micmask.inject.MicInjector.pushTune() }.start()
        }
    }
    /** Software echo cancellation (WebRTC AEC3) 0 = off, 1 = on; default off. Changes while voice changing are pushed to the shell immediately (effective for both AI / Basic voice changing) */
    /** Automatically take over again during calls (default on): when the target app's recording is not seen for a long time after a call starts, remove the injection so it opens the mic first and then take over */
    fun callRecycle(): Boolean = prefs.getBoolean("call_recycle", true)
    fun setCallRecycle(on: Boolean) {
        prefs.edit().putBoolean("call_recycle", on).apply()
        com.taocrypt.micmask.inject.MicInjector.tuneCallRecycle = on
        L.i("UI call takeover → ${if (on) "on" else "off"}")
        if (_state.value.liveOn) Thread { com.taocrypt.micmask.inject.MicInjector.pushTune() }.start()
    }
    fun aecMode(): Int = prefs.getInt("aec_mode", 0)
    fun setAecMode(v: Int) {
        val n = v.coerceIn(0, 1)
        prefs.edit().putInt("aec_mode", n).apply()
        com.taocrypt.micmask.inject.MicInjector.tuneAec = n
        L.i("UI software echo cancellation → ${if (n != 0) "on" else "off"}")
        if (_state.value.liveOn && _state.value.liveMode == 0) commitAiTune()
        else if (_state.value.liveOn) Thread { com.taocrypt.micmask.inject.MicInjector.pushTune() }.start()
    }
    /** Input microphone 0 = auto, 1 = device mic, 2 = headset mic, 3 = Bluetooth headset (phone15); changes while voice changing are pushed to the shell immediately (effective at the next 1 s reselection) */
    fun aiMic(): Int = prefs.getInt("ai_mic", 0).coerceIn(0, 3)
    fun setAiMic(v: Int) {
        val n = v.coerceIn(0, 3)
        prefs.edit().putInt("ai_mic", n).apply()
        com.taocrypt.micmask.inject.MicInjector.tuneMic = n
        L.i("Input microphone → ${listOf("auto", "device mic", "headset mic", "Bluetooth headset")[n]}" + if (n == 3) " (connected Bluetooth headset mics: ${btInputNames().ifEmpty { "none" }})" else "")
        // round7 N9: also sent when the injection process only runs for Link (receive injection / send tap); Link sending that records with the App itself takes effect the next time the mic opens
        if (_state.value.liveOn) Thread { com.taocrypt.micmask.inject.MicInjector.pushTune() }.start()
        else Thread { com.taocrypt.micmask.inject.MicInjector.pushTuneIfAlive() }.start()
    }
    /**
     * 2.1.4-alpha.2: occupy on demand (open the Bluetooth call link only while the target app is recording, release 3 s after recording stops, and cover with the device mic when the mic opens). Default off:
     * push-to-talk has to rebuild the link every time, the first 0.5–1.5 s is the device mic's sound, and some headsets play a prompt tone / the media sound cuts out briefly when switching
     */
    fun btLazy(): Boolean = prefs.getBoolean("bt_lazy", false)
    fun setBtLazy(v: Boolean) {
        prefs.edit().putBoolean("bt_lazy", v).apply()
        com.taocrypt.micmask.inject.MicInjector.tuneBtLazy = v
        L.i("On-demand occupation → ${if (v) "on" else "off"}")
        if (_state.value.liveOn) Thread { com.taocrypt.micmask.inject.MicInjector.pushTune() }.start()
        else Thread { com.taocrypt.micmask.inject.MicInjector.pushTuneIfAlive() }.start()
    }
    /** 2.1.4-alpha.2 B1: whether the one-time explanation shown when "Bluetooth headset" is chosen (call mode → video / music becomes mono) has been seen */
    fun btMicHintSeen(): Boolean = prefs.getBoolean("bt_mic_hint_seen", false)
    fun setBtMicHintSeen() { prefs.edit().putBoolean("bt_mic_hint_seen", true).apply() }
    /** Bluetooth headset inputs currently visible (SCO / LE Audio), used for settings page hints */
    fun btInputNames(): String = runCatching {
        val am = ctx.getSystemService(android.media.AudioManager::class.java)
        am.getDevices(android.media.AudioManager.GET_DEVICES_INPUTS).filter { it.type == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO || it.type == 26 }
            .joinToString(", ") { it.productName.toString().ifBlank { if (it.type == 26) "LE Audio" else "SCO" } }
    }.getOrDefault("")
    fun btConnectGranted(): Boolean = android.os.Build.VERSION.SDK_INT < 31 ||
        ctx.checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT) == android.content.pm.PackageManager.PERMISSION_GRANTED
    fun aiPin(): Boolean = prefs.getBoolean("ai_pin", true)
    // ---- alpha.31 scheduling diagnostics (AI → Advanced → Experimental): the defaults follow the "actually effective scheduling mode" (auto = Dimensity PR #3, others v27) ----
    /** Scheduling mode 0 auto / 1 v27 scheduling / 2 PR #3 scheduling ([com.taocrypt.micmask.RvcSched]) */
    fun aiSchedMode(): Int = prefs.getInt("ai_sched", com.taocrypt.micmask.RvcSched.AUTO).coerceIn(0, 2)
    /** Actually effective: true = PR #3 scheduling */
    fun aiSchedPr3(): Boolean = com.taocrypt.micmask.RvcSched.usePr3(aiSchedMode(), CpuPin.mediaTek)
    /** Write the scheduling diagnostic items into the injection parameters (when the scheduling mode changes, the ADPF default that follows it must be recomputed too) */
    private fun syncSched() {
        val inj = com.taocrypt.micmask.inject.MicInjector
        inj.tuneSched = com.taocrypt.micmask.RvcSched.pack(aiSchedMode(), aiBacklog(), aiNpuGrey())
        inj.tuneAdpf = aiAdpfTight()
    }
    fun setAiSchedMode(m: Int) {
        if (m == aiSchedMode()) return
        prefs.edit().apply { if (m == com.taocrypt.micmask.RvcSched.AUTO) remove("ai_sched") else putInt("ai_sched", m) }.apply()
        syncSched(); L.i("Scheduling mode → ${com.taocrypt.micmask.RvcSched.label(m)} (actual ${com.taocrypt.micmask.RvcSched.pathLabel(aiSchedPr3())})")
        commitAiTune()
    }
    /** Input backlog handling 0 off / 1 1.5 blocks / 2 3 blocks (silence first); if never set, follows the scheduling path default (PR #3 → 3 blocks, v27 → off) */
    fun aiBacklog(): Int = prefs.getInt("ai_backlog", -1).takeIf { com.taocrypt.micmask.RvcBacklog.valid(it) }
        ?: com.taocrypt.micmask.RvcSched.defaultBacklog(aiSchedPr3())
    fun setAiBacklog(m: Int) {
        if (m == aiBacklog() && prefs.contains("ai_backlog")) return
        prefs.edit().apply { if (m == com.taocrypt.micmask.RvcSched.defaultBacklog(aiSchedPr3())) remove("ai_backlog") else putInt("ai_backlog", m) }.apply()
        syncSched(); L.i("Input backlog handling → ${com.taocrypt.micmask.RvcBacklog.label(m)}")
        commitAiTune()
    }
    /** NPU overload falls back to NEON (rt-overload grey zone): if never set, follows the scheduling path default (PR #3 on, v27 off) */
    fun aiNpuGrey(): Boolean = if (prefs.contains("ai_npu_grey_neon")) prefs.getBoolean("ai_npu_grey_neon", true)
        else com.taocrypt.micmask.RvcSched.defaultNpuGrey(aiSchedPr3())
    fun setAiNpuGrey(on: Boolean) {
        prefs.edit().apply { if (on == com.taocrypt.micmask.RvcSched.defaultNpuGrey(aiSchedPr3())) remove("ai_npu_grey_neon") else putBoolean("ai_npu_grey_neon", on) }.apply()
        syncSched(); L.i("NPU overload fallback to NEON → $on")
        commitAiTune()
    }
    /** Whether these scheduling items in Experimental deviate from the defaults (for the "customized" mark): scheduling mode not auto, or backlog / ADPF / NPU fallback stored with a value different from the default, or big-core binding turned off */
    fun aiSchedCustom(): Boolean = aiSchedMode() != com.taocrypt.micmask.RvcSched.AUTO ||
        (prefs.contains("ai_backlog") && aiBacklog() != com.taocrypt.micmask.RvcSched.defaultBacklog(aiSchedPr3())) ||
        (prefs.contains("ai_adpf_tight") && aiAdpfTight() != com.taocrypt.micmask.RvcSched.defaultAdpfTight(aiSchedPr3())) ||
        (prefs.contains("ai_npu_grey_neon") && aiNpuGrey() != com.taocrypt.micmask.RvcSched.defaultNpuGrey(aiSchedPr3())) ||
        !aiPin()
    /** ADPF target tightened (rt-overload): on = block length × 60%, off = whole block (alpha.27 behavior); if never set, follows the scheduling path default (alpha.31: PR #3 on, v27 off). Takes effect immediately, does not affect the benchmark config */
    fun aiAdpfTight(): Boolean = if (prefs.contains("ai_adpf_tight")) prefs.getBoolean("ai_adpf_tight", true)
        else com.taocrypt.micmask.RvcSched.defaultAdpfTight(aiSchedPr3())
    fun setAiAdpfTight(on: Boolean) {
        if (on == aiAdpfTight() && prefs.contains("ai_adpf_tight")) return
        prefs.edit().apply { if (on == com.taocrypt.micmask.RvcSched.defaultAdpfTight(aiSchedPr3())) remove("ai_adpf_tight") else putBoolean("ai_adpf_tight", on) }.apply()
        com.taocrypt.micmask.inject.MicInjector.tuneAdpf = on
        L.i("ADPF target tightened → $on")
        commitAiTune()
    }
    fun setAiPin(on: Boolean) {
        if (on == aiPin()) return
        prefs.edit().putBoolean("ai_pin", on).apply()
        com.taocrypt.micmask.inject.MicInjector.tunePin = on
        L.i("Allow benchmark to compare core assignments → $on")
        commitAiTune()
    }
    /** Incremented after the Advanced page "Restore defaults", so the UI refreshes its local switch states */
    val aiResetGen = androidx.compose.runtime.mutableIntStateOf(0)
    /**
     * Advanced page "Restore defaults" (called after confirming in the confirmation box). Global items are restored as before; the current voice's voice parameters (formant + algorithm, retrieval, protect, loudness, phase locking, pitch algorithm)
     * go back to factory values and are saved back to the current voice, other voices' individual configs are untouched; the pitch ai_semis and the gain ai_gain are untouched.
     * [clearAllVoices] = also clear every voice's individual config; the current voice then immediately gets its config rebuilt with the restored defaults ("configured" remains only on the current voice), other voices rebuild it on their next switch per "inherit"
     */
    fun resetAiTune(clearAllVoices: Boolean = false) {
        // Global items
        setAiTune(0, LiveRvc.GATE_DB, 3, 4); setAiVocoder(0); setAiHubNpu(false); setAiFusedNeon(false); setAiPitchBeside(false); listOf("cpu", "gpu", "npu").forEach { useProc(it) }
        // alpha.31: the scheduling diagnostic items go back to "auto + platform defaults" (keys cleared, defaults follow the scheduling path)
        prefs.edit().remove("ai_sched").remove("ai_backlog").remove("ai_adpf_tight").remove("ai_npu_grey_neon").apply()
        syncSched()
        // First-sentence buffer guard (PR #9, experimental): key cleared = off
        prefs.edit().remove("ai_first_speech_guard").apply(); com.taocrypt.micmask.inject.MicInjector.tuneFirstSpeechGuard = false
        setAiPin(true); setAiMic(0); setIndexCap(IndexConvert.CAP_DEFAULT); setAiAutoSetup(true); setAiMv2Steps(0)
        prefs.edit().putBoolean("ai_dn_in", false).putBoolean("ai_dn_out", false).remove("ai_dn_algo").remove("ai_dn_dry").apply()
        com.taocrypt.micmask.inject.MicInjector.tuneDnIn = false; com.taocrypt.micmask.inject.MicInjector.tuneDnOut = false
        com.taocrypt.micmask.inject.MicInjector.tuneDnAlgo = 0; com.taocrypt.micmask.inject.MicInjector.tuneDnDry = 25
        // High-frequency restoration (experimental features, MeanVC2): off, engine and precision back to "automatic"; models on the phone stay. Switch / engine are sent at once by bwePush, the precision applies from the next start
        BweSr.setOn(ctx, false); BweSr.setEngine(ctx, BweSr.Engine.AUTO); BweSr.setPrec(ctx, BweSr.Prec.AUTO); bweGen.intValue++; bwePush()
        // The current voice's voice parameters (pure logic see VoiceCfg.resetStore)
        val voice = ModelStore.currentVoice(ctx)
        // Master switch off: only restore the global set of voice parameters, per-voice configs are neither read nor written (not cleared, not saved back)
        val on = vcfgEnabled()
        val (store, t) = VoiceCfg.resetIf(on, if (on) vcfgAll() else emptyMap(), voice, vcfgCurrent(), clearAllVoices && on)
        if (on) vcfgSaveAll(store)
        vcfgApply(t)
        L.i(if (on) "UI restore defaults: global advanced parameters + voice parameters of the current voice '${voice ?: "none"}' (${t.logLine()})${if (clearAllVoices) "; individual configs of all voices cleared, the current voice is rebuilt with defaults" else "; other voices untouched"}"
            else "UI restore defaults: global advanced parameters + voice parameters (${t.logLine()}); per-voice config is off, shared by all voices, saved per-voice configs untouched")
        commitAiTune(); aiResetGen.intValue++
    }

    // ---------------------------------------------------------------- Per-voice config (VoiceCfg)
    /** Current global ai_* values (belonging to the voice in vcfg_active) */
    fun vcfgCurrent(): VoiceTune = VoiceTune(
        semis = prefs.getFloat("ai_semis", 0f), formant = aiFormant(), formantAlgo = aiFormantAlgo(), index = aiIndex(), protect = aiProtect(),
        rms = aiRms(), gain = prefs.getFloat("ai_gain", 0f), f0 = if (aiF0Fcpe()) "fcpe" else "rmvpe", phaseLock = aiPhaseLock(),
        f0Tgt = prefs.getFloat("ai_f0tgt", 165f)).sane()
    // base = current globals: a config saved before a field existed (f0Tgt) keeps the value in use instead of the factory one
    fun vcfgGet(v: String): VoiceTune? = prefs.getString(VoiceCfg.key(v), null)?.let { VoiceCfg.decode(it, base = vcfgCurrent()) }
    fun vcfgHas(v: String): Boolean = prefs.contains(VoiceCfg.key(v))
    /** Master switch for per-voice config (default off, also off for upgrading users) */
    fun vcfgEnabled(): Boolean = prefs.getBoolean(VoiceCfg.KEY_ENABLED, VoiceCfg.ENABLED_DEFAULT)
    /**
     * Toggle the master switch, takes effect immediately. On: if the current voice has a config load it (push to the running engine), otherwise take the current global values and save them as its config;
     * off: globals keep the set of values at this moment (i.e. the current voice's settings before turning off), shared by all voices afterwards; saved per-voice configs are kept
     */
    fun setVoiceCfgEnabled(on: Boolean) {
        if (on == vcfgEnabled()) return
        if (voiceSwitching) { toast(tr("正在切换音色，稍后再试")); return }
        if (on) {
            val voice = ModelStore.currentVoice(ctx)
            val e = VoiceCfg.enable(vcfgAll(), voice, vcfgCurrent())
            val ed = prefs.edit().putBoolean(VoiceCfg.KEY_ENABLED, true)
            if (e.active != null) ed.putString(VoiceCfg.KEY_ACTIVE, e.active) else ed.remove(VoiceCfg.KEY_ACTIVE)
            if (voice != null && !e.loaded) ed.putString(VoiceCfg.key(voice), VoiceCfg.encode(vcfgCurrent()))
            ed.apply()
            e.apply?.let { vcfgApply(it); vcfgPushLive(); commitAiTune() }
            L.i("Voice config: master switch → on, current voice ${voice ?: "none"}${if (e.loaded) " loaded that voice's saved config" else " has no config yet, using the current settings and saving them as its config"}: ${vcfgCurrent().logLine()}")
            _state.value = _state.value.copy(voiceCfgOn = true,
                toast = if (e.loaded) tr("已开启音色独立配置，已加载当前音色的配置") else tr("已开启音色独立配置，当前音色以现在的设置建立配置"))
        } else {
            prefs.edit().putBoolean(VoiceCfg.KEY_ENABLED, false).apply()
            L.i("Voice config: master switch → off, all voices share the settings of this moment (the values of the current voice ${prefs.getString(VoiceCfg.KEY_ACTIVE, null) ?: "none"} before turning off): ${vcfgCurrent().logLine()}; saved per-voice configs are kept")
            _state.value = _state.value.copy(voiceCfgOn = false, toast = tr("已关闭音色独立配置，所有音色共用当前这套设置"))
        }
        vcfgRefreshTags()
    }
    private fun vcfgAll(): Map<String, VoiceTune> = prefs.all.keys.mapNotNull { k -> VoiceCfg.voiceOfKey(k)?.let { v -> vcfgGet(v)?.let { v to it } } }.toMap()
    /** Replace all voice configs wholesale with [store] (remove extras, add missing ones), and refresh the "configured" tag */
    private fun vcfgSaveAll(store: Map<String, VoiceTune>) {
        val e = prefs.edit()
        prefs.all.keys.filter { k -> VoiceCfg.voiceOfKey(k)?.let { it !in store } == true }.forEach { e.remove(it) }
        for ((v, t) in store) e.putString(VoiceCfg.key(v), VoiceCfg.encode(t))
        e.apply()
        vcfgRefreshTags(store.keys)
    }
    private fun vcfgRefreshTags(keys: Set<String>? = null) {
        val k: Set<String> = if (!vcfgEnabled()) emptySet<String>() else keys ?: prefs.all.keys.mapNotNull { VoiceCfg.voiceOfKey(it) }.toSet()
        if (k != _state.value.voiceCfgs) _state.value = _state.value.copy(voiceCfgs = k)
    }
    /** A voice parameter was changed: if the current voice already has its own config, update it in sync (after "clear all voices' individual configs" the current voice was rebuilt immediately, so write as usual) */
    private fun vcfgTouch() {
        // Master switch off: per-voice config is not written (VoiceCfg.touchTarget)
        val v = VoiceCfg.touchTarget(vcfgEnabled(), prefs.getString(VoiceCfg.KEY_ACTIVE, null)) { vcfgHas(it) } ?: return
        prefs.edit().putString(VoiceCfg.key(v), VoiceCfg.encode(vcfgCurrent())).apply()
    }
    /** Write [t] back to the global ai_* and apply it to the pending parameters of the in-App engine and the injection process (does not push to the running shell, see the caller) */
    private fun vcfgApply(t: VoiceTune) {
        val x = t.sane()
        prefs.edit().putFloat("ai_semis", x.semis).putFloat("ai_formant", x.formant).putInt("ai_formant_algo", x.formantAlgo)
            .putFloat("ai_index", x.index).putFloat("ai_protect", x.protect).putFloat("ai_rms", x.rms).putFloat("ai_gain", x.gain)
            .putString("ai_f0", x.f0).putBoolean("ai_phase_lock", x.phaseLock).putFloat("ai_f0tgt", x.f0Tgt).apply()
        val inj = com.taocrypt.micmask.inject.MicInjector
        inj.tuneFormant = x.formant; inj.tuneFormantAlgo = x.formantAlgo; inj.tuneIdx = x.index; inj.tuneProtect = x.protect
        inj.tuneRms = x.rms; inj.tunePl = x.phaseLock; inj.tuneVoc = aiTuneVoc()
        clipEngine?.let { it.formant = x.formant; it.formantAlgo = x.formantAlgo; it.indexRate = x.index; it.protect = x.protect; it.rmsFollow = x.rms; it.setVocoder(aiTuneVoc()) }   // phase locking is compared and the engine rebuilt when record-and-play fetches the engine
        val st = _state.value
        _state.value = st.copy(aiSemis = x.semis, aiGain = x.gain, aiF0Tgt = x.f0Tgt, liveSemis = if (st.liveMode == 0) x.semis else st.liveSemis)
        clipEngine?.habits = aiHabits()
        aiResetGen.intValue++
    }
    /** While running (AI voice changing) push the just-written voice parameters to the shell: pitch and gain immediately; the rest via TX_LIVE_TUNE (a changed phase lock reloads the synthesizer) */
    private fun vcfgPushLive() {
        val st = _state.value
        if (!(st.liveOn && st.liveMode == 0)) return
        val inj = com.taocrypt.micmask.inject.MicInjector
        Thread {
            runCatching {
                inj.setLiveSemis(st.aiSemis); sendFx(st)
                if (aiF0Fcpe() && FcpeStore.ready(ctx)) inj.sendLiveModels(ctx, ModelStore.liveNames(ctx))?.let { L.w("Voice config: handing the FCPE model to the injection process failed: $it") }
                inj.pushTune()
            }.onFailure { L.w("Voice config: pushing to the injection process failed ${it.message}") }
        }.start()
    }
    /**
     * Verified at startup / when the voice list changes: which voice the global values belong to (vcfg_active).
     * First start after an upgrade (no vcfg_active): the current voice builds its config from the current global values, other voices are not pre-built.
     * The current voice changed but not via setLiveVoice (e.g. the current voice was deleted and fell back to another one): handled silently by the switch rules (no prompt, only logged).
     */
    private fun vcfgEnsure() {
        if (!vcfgEnabled()) { vcfgRefreshTags(); return }   // master switch off: per-voice config is neither read nor written
        val cur = ModelStore.currentVoice(ctx) ?: return
        val active = prefs.getString(VoiceCfg.KEY_ACTIVE, null)
        if (active == null) {
            if (!vcfgHas(cur)) prefs.edit().putString(VoiceCfg.key(cur), VoiceCfg.encode(vcfgCurrent())).apply()
            prefs.edit().putString(VoiceCfg.KEY_ACTIVE, cur).apply()
            L.i("Voice config: first enabled, current voice $cur builds an individual config from the current settings (${vcfgCurrent().logLine()})")
            vcfgRefreshTags(); return
        }
        if (active == cur) { vcfgRefreshTags(); return }
        val from = active.takeIf { it in ModelStore.voices(ctx) }
        val r = VoiceCfg.switch(vcfgAll(), from, vcfgCurrent(), cur)
        vcfgSaveAll(r.store); vcfgApply(r.apply)
        prefs.edit().putString(VoiceCfg.KEY_ACTIVE, cur).apply()
        L.i("Voice config: current voice ${active} → $cur (${if (from == null) "the original voice is gone" else "not via a switch"}) ${if (r.loaded) "loaded that voice's config" else "no individual config, inheriting the previous voice"}: ${r.apply.logLine()}")
        vcfgPushLive(); commitAiTune()
    }
    /**
     * On switching voice: save back the old voice, load / inherit the new voice; returns whether the new voice's own config was loaded. The caller is responsible for pushing it to the running engine and the toast.
     * Returns null when the master switch is off: globals untouched, per-voice configs neither read nor written (no prompt)
     */
    private fun vcfgSwitch(from: String, to: String, hot: Boolean): Boolean? {
        if (!vcfgEnabled()) return null
        val active = prefs.getString(VoiceCfg.KEY_ACTIVE, null) ?: from.takeIf { it.isNotBlank() }
        val r = VoiceCfg.switch(vcfgAll(), active?.takeIf { it in ModelStore.voices(ctx) }, vcfgCurrent(), to)
        vcfgSaveAll(r.store); vcfgApply(r.apply)
        prefs.edit().putString(VoiceCfg.KEY_ACTIVE, to).apply()
        L.i("Voice config: $active → $to ${if (r.loaded) "loaded that voice's config" else "no individual config, inheriting the previous voice"}${if (hot) " (voice changing is on, sent to the engine once the new synthesizer is ready)" else ""}: ${r.apply.logLine()}")
        return r.loaded
    }
    private fun vcfgToast(loaded: Boolean) = if (loaded) tr("已自动加载该音色的配置") else tr("该音色暂无单独配置，已沿用上一个音色的设置")
    /** Export: the current voice first saves the global values back, then they are read */
    private fun vcfgForExport(v: String): VoiceTune? {
        if (!vcfgEnabled()) return null   // master switch off: not attached (same as VoiceCfg.exportCfg)
        if (!vcfgHas(v)) return null
        return if (v == prefs.getString(VoiceCfg.KEY_ACTIVE, null)) vcfgCurrent() else vcfgGet(v)
    }
    /** Import done: config carried by the export package → saved if this device has none; if this device already has a different one → ask "overwrite / keep local" in a dialog */
    private fun vcfgImportDone() {
        val have = ModelStore.voices(ctx).toSet()
        val ask = ArrayList<String>()
        val on = vcfgEnabled()
        for ((vid, t) in importCfgs) {
            if (vid !in have) continue
            // With the master switch off the global values belong to no voice, so the local config only considers what is already saved
            val local = if (on && vid == prefs.getString(VoiceCfg.KEY_ACTIVE, null) && vcfgHas(vid)) vcfgCurrent() else vcfgGet(vid)
            when (VoiceCfg.importAction(local, t, on)) {
                VoiceCfg.Import.SAVE -> { vcfgImportSet(vid, t); L.i("Import: voice $vid carries an individual config, saved${if (on) "" else " (per-voice config is off, not applied)"} (${t.logLine()})") }
                VoiceCfg.Import.SAME -> L.i("Import: the config carried by voice $vid is the same as on this device")
                VoiceCfg.Import.ASK -> { importCfgPending[vid] = t; ask += vid }
                VoiceCfg.Import.KEEP -> L.i("Import: the config carried by voice $vid differs from the one saved on this device, per-voice config is off, keeping the local one (not applied)")
            }
        }
        importCfgs.clear()
        if (ask.isNotEmpty()) _state.value = _state.value.copy(vcfgImportAsk = (_state.value.vcfgImportAsk + ask).distinct())
        vcfgRefreshTags()
    }
    private fun vcfgImportSet(vid: String, t: VoiceTune) {
        prefs.edit().putString(VoiceCfg.key(vid), VoiceCfg.encode(t.sane())).apply()
        // The imported one is the voice in use: the global values are also replaced with the imported config and pushed to the running engine
        // master switch off: only save, do not apply
        if (VoiceCfg.importApplies(vcfgEnabled(), vid, prefs.getString(VoiceCfg.KEY_ACTIVE, null))) { vcfgApply(t); vcfgPushLive(); commitAiTune() }
    }
    /** Import config conflict dialog: [overwrite] = overwrite this device's config with the import package's */
    fun vcfgImportAnswer(vid: String, overwrite: Boolean) {
        val t = importCfgPending.remove(vid)
        _state.value = _state.value.copy(vcfgImportAsk = _state.value.vcfgImportAsk - vid)
        if (t != null && overwrite) { vcfgImportSet(vid, t); toast(tr("已用导入的配置覆盖「{0}」", voiceLabel(vid))) }
        L.i("Import: config of voice $vid ${if (overwrite) "overwritten by the import package" else "kept as on this device"}")
        vcfgRefreshTags()
    }
    /** Start/stop by mode; switching to another mode while running first stops, then restarts in the new mode */
    fun startMode(mode: Int) {
        if (mode == 2 && !com.taocrypt.micmask.inject.MicInjector.liveOn && speakerMode()) { _state.value = _state.value.copy(toast = tr("外放模式下声卡不可用（需要 Shizuku）")); return }
        val st = _state.value
        if (st.liveOn) {
            if (st.liveMode == mode) { toggleLive(); return }
            val needRestart = (mode == 0) != (st.liveMode == 0) || (mode == 3) != (st.liveMode == 3)
            selectMode(mode)
            // after-211: it used to wait a fixed 900 ms before toggleLive; if the injection process had not finished stopping, a second toggleLive would take the "stop" branch again → voice changing got turned off. Now it waits until it has really stopped (up to 3 s)
            if (needRestart) { toggleLive(); viewModelScope.launch {
                var w = 0
                while (com.taocrypt.micmask.inject.MicInjector.liveOn && w < 3000) { kotlinx.coroutines.delay(100); w += 100 }
                kotlinx.coroutines.delay(300)
                if (!_state.value.liveOn && !com.taocrypt.micmask.inject.MicInjector.liveOn) toggleLive()
                else L.w("UI switch mode: the injection process did not finish stopping within ${w} ms, not restarting automatically") } }
            else { com.taocrypt.micmask.inject.MicInjector.setLiveSemis(_state.value.liveSemis); sendFx()
                com.taocrypt.micmask.inject.MicInjector.modeLabel = listOf(tr("AI 变声"), tr("普通变声"), tr("虚拟声卡"), tr("语音转写变声")).getOrNull(_state.value.liveMode); LiveService.refresh(ctx) }
            return
        }
        // alpha.32: when this device's shell is remembered to lack audio routing permission, repeatedly tapping start in the same mode no longer logs "UI mode →"; only the toggleLive line stays in the log
        if (st.liveMode == mode && (com.taocrypt.micmask.inject.MicInjector.shellRouteBlocked(ctx) || com.taocrypt.micmask.inject.MicInjector.shizukuCompatBlocked(ctx))) { toggleLive(); return }
        selectMode(mode); toggleLive()
    }
    /** Floating window (Basic mode) only switches the mode used by record-and-play, does not start */
    fun pickMode(mode: Int) { if (!_state.value.liveOn) selectMode(mode.coerceIn(0, 1)) }
    private fun selectMode(mode: Int) {
        val semis = when (mode) { 0 -> prefs.getFloat("ai_semis", 0f); 1 -> _state.value.pitchSemis; else -> 0f }
        _state.value = _state.value.copy(liveMode = mode, liveAi = mode == 0, liveSemis = semis)
        prefs.edit().putInt("live_mode", mode).apply()
        com.taocrypt.micmask.inject.MicInjector.modeLabel = listOf(tr("AI 变声"), tr("普通变声"), tr("虚拟声卡"), tr("语音转写变声")).getOrNull(mode)
        L.i("UI mode → ${listOf("AI", "Basic", "Sound card", "Speech").getOrElse(mode) { "?" }} semitones=$semis")
    }

    fun setVoiceTab(t: Int) { _state.value = _state.value.copy(voiceTab = t); prefs.edit().putInt("voice_tab", t).apply() }

    // ------------------------------------------------ Voice pack
    private var sfxJob: kotlinx.coroutines.Job? = null
    fun refreshSounds() {
        viewModelScope.launch {
            val l = kotlinx.coroutines.withContext(Dispatchers.IO) { SoundBoard.installBuiltins(ctx); SoundBoard.list(ctx) }
            _state.value = _state.value.copy(sounds = l)
        }
    }
    /** [voice] "f" / "m" */
    fun installPhrases(voice: String) {
        if (_state.value.sfxBusy.isNotEmpty()) return
        _state.value = _state.value.copy(sfxBusy = tr("正在准备常用语…"))
        viewModelScope.launch {
            val r = kotlinx.coroutines.withContext(Dispatchers.IO) { runCatching { SoundBoard.installPhrases(ctx, voice) { i, n -> _state.value = _state.value.copy(sfxBusy = tr("正在准备常用语 {0}/{1}", i, n)) } } }
            _state.value = _state.value.copy(sfxBusy = "", sounds = SoundBoard.list(ctx),
                toast = r.fold({ tr("常用语已就绪，悬浮窗里也能点") }, { L.e("Installing the phrases failed", it); tr("准备常用语失败：{0}", it.message) }))
        }
    }
    fun setSfxTab(t: Int) { _state.value = _state.value.copy(sfxTab = t, sfxSel = null); prefs.edit().putInt("sfx_tab", t).apply() }
    fun setGridLayout(v: Boolean) { _state.value = _state.value.copy(gridLayout = v); prefs.edit().putBoolean("grid_layout", v).apply() }
    /** fx=true imports an effect pack (only .mim3 is recognized); false imports local audio */
    fun importSounds(uris: List<Uri>, fx: Boolean = false) {
        if (uris.isEmpty() || _state.value.sfxBusy.isNotEmpty()) return
        val ok0 = if (fx) uris.filter { SoundBoard.isMim3(ctx, it) } else uris
        val skipped = uris.size - ok0.size
        if (ok0.isEmpty()) { importFailed(tr("导入音效包失败"), tr("音效包只支持 .mim3 文件")); return }
        viewModelScope.launch {
            var ok = 0; var fail = ""
            ok0.forEachIndexed { i, u ->
                _state.value = _state.value.copy(sfxBusy = tr("正在解码 {0}/{1}…", i + 1, ok0.size))
                kotlinx.coroutines.withContext(Dispatchers.IO) { runCatching { if (fx) SoundBoard.importMim3Uri(ctx, u).size else { SoundBoard.importUri(ctx, u, SoundBoard.PACK_LOCAL); 1 } } }
                    .onSuccess { ok += it }.onFailure { L.e("Material import failed", it); fail = it.message ?: tr("未知错误") }
            }
            if (ok == 0 && fail.isNotEmpty()) { _state.value = _state.value.copy(sfxBusy = "", sounds = SoundBoard.list(ctx)); importFailed(if (fx) tr("导入音效包失败") else tr("导入本地音频失败"), tr("失败：{0}", fail)); return@launch }
            _state.value = _state.value.copy(sfxBusy = "", sounds = SoundBoard.list(ctx),
                toast = tr("已导入 {0} 个", ok) + (if (skipped > 0) tr("，跳过 {0} 个非 .mim3", skipped) else "") + if (fail.isNotEmpty()) tr("，失败：{0}", fail) else "")
        }
    }
    fun setExpr(voice: String = _state.value.exprVoice, follow: Boolean = _state.value.exprFollow) {
        prefs.edit().putString("expr_voice", voice).putBoolean("expr_follow", follow).apply(); _state.value = _state.value.copy(exprVoice = voice, exprFollow = follow)
        L.i("UI expressions: recordings=$voice through the voice changer=$follow")
    }
    /** No AI can do it, or the voice is a cloned one, which can only speak and turns a laugh or a cough into babble */
    private fun notForAi(s: SoundBoard.Sound) = s.noise || !s.word && liveVoiceMv2()
    /** Talk first, send later: the AI voice and the pitch (Hz, 0 = too little voice) of the last sentence converted with it. No AI runs live, so this is all that is known */
    @Volatile private var takeSt: Pair<String?, Float>? = null
    private fun laterSt(): Float? = takeSt?.takeIf { it.second > 0f && it.first == ModelStore.currentVoice(ctx) }?.let { micmask.core.F0Habits.st(it.second) }
    /** Whose recording of [s]: the chosen ones suit your own voice, but a sound the AI can't do has to suit the AI voice (above or below 159 Hz); [Said.toVoice] brings it closer still */
    private fun exprVoice(s: SoundBoard.Sound): String {
        val st = _state.value; val ai = if (st.sendLater) laterSt() else com.taocrypt.micmask.inject.MicInjector.aiSt
        return if (ai == null || !st.exprFollow || !notForAi(s)) st.exprVoice else if (ai > 8f) "f" else "m"
    }
    /** Runs [use] with something to play: an expression is unpacked for that long. If it can't be, there is no file, which every player reports */
    private suspend fun <T> opened(s: SoundBoard.Sound, use: suspend (SoundBoard.Sound) -> T): T {
        val x = withContext(Dispatchers.IO + kotlinx.coroutines.NonCancellable) { runCatching { SoundBoard.open(ctx, s, exprVoice(s)) }.getOrElse { L.e("Unpacking ${s.id} failed", it); s } }
        try { return use(x) } finally { if (x !== s) x.file.delete() }
    }
    /** In-page preview: plays through the speaker, does not enter the mic; tap the same one again to stop */
    fun previewSound(id: String) {
        if (_state.value.sfxPreview == id) { stopPreview(); return }
        val s = _state.value.sounds.firstOrNull { it.id == id } ?: return
        _state.value = _state.value.copy(sfxPreview = id)
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { opened(s) { x -> SoundPreview.play(x.file, _state.value.sfxGain) { if (_state.value.sfxPreview == id) _state.value = _state.value.copy(sfxPreview = null) } } }
                .onFailure { L.e("Preview failed", it); _state.value = _state.value.copy(sfxPreview = null, toast = tr("试听失败")) }
        }
    }
    fun stopPreview() { SoundPreview.stop(); if (_state.value.sfxPreview != null) _state.value = _state.value.copy(sfxPreview = null) }
    /** Custom group: several audio files packed into .mim3 (as-is, no transcoding), optionally also imported on this device */
    fun buildMim3(group: String, author: String, desc: String, items: List<SoundBoard.PackItem>, alsoImport: Boolean) {
        if (_state.value.sfxBusy.isNotEmpty()) return
        if (group.isBlank()) { _state.value = _state.value.copy(toast = tr("先填分组名")); return }
        if (items.isEmpty()) { _state.value = _state.value.copy(toast = tr("先选音频")); return }
        _state.value = _state.value.copy(sfxBusy = tr("正在打包…"))
        viewModelScope.launch {
            val r = kotlinx.coroutines.withContext(Dispatchers.IO) { runCatching {
                val path = SoundBoard.buildMim3(ctx, group, author, desc, items)
                var n = 0
                if (alsoImport && android.os.Build.VERSION.SDK_INT >= 29) {
                    val tmp = java.io.File(ctx.cacheDir, "self.mim3")
                    // read the generated file again and import it, to guarantee it matches what others get
                    val uri = ctx.contentResolver.query(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, arrayOf(android.provider.MediaStore.Downloads._ID),
                        android.provider.MediaStore.Downloads.DISPLAY_NAME + "=?", arrayOf(path.substringAfterLast('/')), android.provider.MediaStore.Downloads.DATE_ADDED + " DESC")
                        ?.use { c -> if (c.moveToFirst()) android.content.ContentUris.withAppendedId(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, c.getLong(0)) else null }
                    if (uri != null) { ctx.contentResolver.openInputStream(uri)!!.use { i -> tmp.outputStream().use { i.copyTo(it) } }
                        n = SoundBoard.importMim3(ctx, tmp, group).size; tmp.delete() }
                }
                path to n
            } }
            _state.value = _state.value.copy(sfxBusy = "", sounds = SoundBoard.list(ctx), toast = r.fold(
                { (p, n) -> tr("已打包到 {0}", p) + if (n > 0) tr("，并导入 {0} 个", n) else "" }, { L.e("mim3 packaging failed", it); tr("打包失败：{0}", it.message) }))
        }
    }
    fun packInfo(group: String) = SoundBoard.packInfo(ctx, group)
    fun fxGroups() = SoundBoard.fxGroups(ctx)
    /** Add the file voice changing result to an effect pack group */
    fun addFileToGroup(f: File, group: String, name: String) {
        val g = SoundBoard.safe(group.ifBlank { tr("我的音效") })
        if (g == SoundBoard.PACK_LOCAL) { _state.value = _state.value.copy(toast = tr("分组名不能叫「本地」")); return }
        viewModelScope.launch {
            val r = kotlinx.coroutines.withContext(Dispatchers.IO) { runCatching { SoundBoard.importFile(ctx, f, g, SoundBoard.safe(name.ifBlank { f.nameWithoutExtension }.take(40))) } }
            _state.value = _state.value.copy(sounds = SoundBoard.list(ctx),
                toast = r.fold({ tr("已加入「{0}」", if (g == SoundBoard.PACK_FX) tr("预设音效") else g) }, { L.e("Adding to the effect pack failed", it); tr("加入失败：{0}", it.message) }))
        }
    }
    /** File voice changing result: with Shizuku send it to the mic, otherwise set it as pending (handed to the voice changing page's floating ball for playback) */
    fun sendOrArm(f: File) {
        if (speakerMode()) { armQqPending(f); runCatching { playPendingNow() }; _state.value = _state.value.copy(toast = tr("正在外放")) }
        else sendFileToMic(f, f.nameWithoutExtension)
    }

    /** Add a standalone mp3 or other audio directly to a group of the effect pack (a new group is created automatically) */
    fun importToGroup(uris: List<Uri>, group: String) {
        val g = SoundBoard.safe(group.ifBlank { tr("我的音效") })
        if (uris.isEmpty() || _state.value.sfxBusy.isNotEmpty()) return
        if (g == SoundBoard.PACK_LOCAL) { _state.value = _state.value.copy(toast = tr("分组名不能叫「本地」")); return }
        viewModelScope.launch {
            var ok = 0; var fail = ""
            uris.forEachIndexed { i, u ->
                _state.value = _state.value.copy(sfxBusy = tr("正在添加 {0}/{1}…", i + 1, uris.size))
                kotlinx.coroutines.withContext(Dispatchers.IO) { runCatching { SoundBoard.importUri(ctx, u, g) } }
                    .onSuccess { ok++ }.onFailure { fail = it.message ?: tr("解码失败"); L.e("Adding the effect failed", it) }
            }
            _state.value = _state.value.copy(sfxBusy = "", sounds = SoundBoard.list(ctx),
                toast = tr("已添加 {0} 个到「{1}」", ok, if (g == SoundBoard.PACK_FX) tr("预设音效") else g) + if (fail.isNotEmpty()) tr("，{0} 个失败：{1}", uris.size - ok, fail) else "")
        }
    }
    /** Export a group of the effect pack as .mim3 */
    fun exportGroup(group: String) {
        if (_state.value.sfxBusy.isNotEmpty()) return
        _state.value = _state.value.copy(sfxBusy = tr("正在导出…"))
        viewModelScope.launch {
            val r = kotlinx.coroutines.withContext(Dispatchers.IO) { runCatching { SoundBoard.exportGroup(ctx, group) } }
            _state.value = _state.value.copy(sfxBusy = "", toast = r.fold({ tr("已导出到 {0}", it) }, { L.e("mim3 export failed", it); tr("导出失败：{0}", it.message) }))
        }
    }
    /** round11 P1-c: clear source-switch records (learning records of all source switches being invalid / source 7 being preempted) */
    fun clearSwitchRecords() {
        viewModelScope.launch {
            val r = kotlinx.coroutines.withContext(Dispatchers.IO) { runCatching { com.taocrypt.micmask.inject.MicInjector.clearSwitchRecords(ctx) } }
            _state.value = _state.value.copy(toast = r.getOrElse { L.e("Clearing source-switch records failed", it); tr("操作失败：{0}", it.message) })
        }
    }
    /** Fallback: when voice changing is still on after exit and cannot be stopped, end all injection processes (including stuck and orphan ones), and the real microphone is restored with them */
    fun forceStopInjectors() {
        stopAll()
        _state.value = _state.value.copy(toast = tr("正在结束注入进程…"))
        viewModelScope.launch {
            val r = kotlinx.coroutines.withContext(Dispatchers.IO) { runCatching { com.taocrypt.micmask.inject.MicInjector.forceKillAll(ctx) } }
            _state.value = _state.value.copy(toast = r.getOrElse { L.e("Stopping injection failed", it); tr("操作失败：{0}", it.message) })
        }
    }

    /** One-tap restore: change PLAY_AUDIO that was set to ignore/deny back to allow, and clear leftover injection processes */
    fun repairAudio() {
        if (_state.value.sfxBusy.isNotEmpty()) return
        stopAll()
        _state.value = _state.value.copy(toast = tr("正在检查…"))
        viewModelScope.launch {
            val r = kotlinx.coroutines.withContext(Dispatchers.IO) { runCatching { com.taocrypt.micmask.inject.MicInjector.repairAudio(ctx) } }
            _state.value = _state.value.copy(toast = r.getOrElse { L.e("Audio restore failed", it); tr("还原失败：{0}", it.message) })
        }
    }
    private fun presetId(id: String) = _state.value.sounds.firstOrNull { it.id == id }?.let { SoundBoard.isPreset(it) } == true
    fun sfxSelStart(id: String) {
        if (presetId(id)) { _state.value = _state.value.copy(toast = tr("预设音效不能删除或改名")); return }
        _state.value = _state.value.copy(sfxSel = (_state.value.sfxSel ?: emptySet()) + id)
    }
    fun sfxSelToggle(id: String) {
        if (presetId(id)) { _state.value = _state.value.copy(toast = tr("预设音效不能删除或改名")); return }
        val c = _state.value.sfxSel ?: emptySet(); _state.value = _state.value.copy(sfxSel = if (id in c) c - id else c + id)
    }
    fun sfxSelSet(ids: Set<String>) { _state.value = _state.value.copy(sfxSel = ids.filterNot { presetId(it) }.toSet()) }
    fun sfxRename(id: String) { _state.value = _state.value.copy(sfxRename = id, sfxSel = null) }
    fun sfxRenameDone() { _state.value = _state.value.copy(sfxRename = null) }
    fun sfxSelEnd() { _state.value = _state.value.copy(sfxSel = null) }
    /** Delete the multi-selected materials */
    fun deleteSelectedSounds() {
        val ids = _state.value.sfxSel ?: return
        val del = _state.value.sounds.filter { it.id in ids && !SoundBoard.isPreset(it) }
        if (del.any { it.id == _state.value.sfxPlaying }) stopSound()
        if (del.any { it.id == _state.value.sfxPreview }) stopPreview()
        del.forEach { SoundBoard.delete(it) }
        _state.value = _state.value.copy(sfxSel = null, toast = tr("已删除 {0} 个", del.size))
        L.i("Multi-select delete materials: ${del.size}")
        refreshSounds()
    }
    /** Delete a whole group */
    fun deleteGroup(pack: String) {
        val del = _state.value.sounds.filter { it.pack == pack && !SoundBoard.isPreset(it) }
        if (del.any { it.id == _state.value.sfxPlaying }) stopSound()
        if (del.any { it.id == _state.value.sfxPreview }) stopPreview()
        del.forEach { SoundBoard.delete(it) }
        if (pack != SoundBoard.PACK_FX) File(SoundBoard.dir(ctx), pack).takeIf { it.isDirectory }?.deleteRecursively()
        _state.value = _state.value.copy(sfxSel = null, toast = tr("已删除分组（{0} 个）", del.size))
        L.i("Delete group $pack: ${del.size} item(s)")
        refreshSounds()
    }
    /** round5: renames a sound group (folder, .pack.json and the "not shown in the floating window" switch move along) */
    fun renameGroup(from: String, to: String): Boolean {
        val playing = _state.value.sfxPlaying; val prev = _state.value.sfxPreview
        if (playing?.startsWith("$from/") == true) stopSound()
        if (prev?.startsWith("$from/") == true) stopPreview()
        val (name, err) = SoundBoard.renameGroup(ctx, from, to)
        if (err != null || name == null) { _state.value = _state.value.copy(toast = err ?: tr("改名失败")); return false }
        if (name != from) {
            val off = SfxGroups.renameOff(_state.value.packsOff, from, name)
            prefs.edit().putString("packsOff", off.joinToString("\n")).apply()
            _state.value = _state.value.copy(packsOff = off, toast = tr("分组已改名为「{0}」", name))
        }
        refreshSounds()
        return true
    }
    /** round5: moves the selected sounds to the group [group] (existing or new name); preset sounds stay, a number is added if the name exists there */
    fun moveSelectedTo(group: String) {
        val ids = _state.value.sfxSel ?: return
        val existing = SoundBoard.fxGroups(ctx)
        val g = if (SfxGroups.dirOf(group) in existing) SfxGroups.dirOf(group) else when (val c = SfxGroups.checkNew(group, existing)) {
            is SfxGroups.Check.Ok -> c.name
            is SfxGroups.Check.Exists -> c.name
            is SfxGroups.Check.Empty -> { _state.value = _state.value.copy(toast = tr("分组名不能为空")); return }
            else -> { _state.value = _state.value.copy(toast = tr("「{0}」是保留名，换一个", group.trim())); return }
        }
        val mv = _state.value.sounds.filter { it.id in ids && !SoundBoard.isPreset(it) && SoundBoard.isFx(it) && it.pack != g }
        if (mv.any { it.id == _state.value.sfxPlaying }) stopSound()
        if (mv.any { it.id == _state.value.sfxPreview }) stopPreview()
        var ok = 0
        mv.forEach { s -> runCatching { SoundBoard.moveTo(ctx, s, g) }.onSuccess { if (it != null) ok++ }.onFailure { L.e("moving the sound failed ${s.id}", it) } }
        L.i("moved $ok/${mv.size} selected sounds → $g")
        _state.value = _state.value.copy(sfxSel = null, toast = tr("已移动 {0} 个到「{1}」", ok, if (g == SoundBoard.PACK_FX) tr("预设音效") else g))
        refreshSounds()
    }
    fun deleteSound(s: SoundBoard.Sound) { if (_state.value.sfxPlaying == s.id) stopSound(); SoundBoard.delete(s); refreshSounds() }
    fun renameSound(s: SoundBoard.Sound, n: String) { if (!SoundBoard.rename(s, n)) _state.value = _state.value.copy(toast = tr("重名或无法改名")); refreshSounds() }
    fun setSfxGain(v: Float) {
        _state.value = _state.value.copy(sfxGain = v); prefs.edit().putFloat("sfx_gain", v).apply()
        // Works on what is playing at once, on both copies: the one sent into the microphone and the one played out loud
        if (_state.value.sfxPlaying != null) {
            // The 'play aloud while sending to mic' copy during voice change with ear monitor off is also multiplied by the mixer's effects ear monitor gain (feat/kx-rack test20), same as setMixAll
            SpeakerSfx.setGain(if (sfxLocalMon) SfxMonitorRule.localGain(v, true, com.taocrypt.micmask.inject.ConsoleMix.SfxMon.gain(_state.value.mix.toFloatArray())) else v)
            val inj = com.taocrypt.micmask.inject.MicInjector
            if (inj.liveOn && !_state.value.sfxViaSpeaker) viewModelScope.launch(Dispatchers.IO) { inj.sfxCtl(2, (v * 1000).toInt()) }
        }
    }
    fun setSfxLoop(v: Boolean) { _state.value = _state.value.copy(sfxLoop = v); prefs.edit().putBoolean("sfx_loop", v).apply() }
    /** Progress of what is playing: [position, length] in samples; null if unknown */
    fun sfxProgress(): IntArray? {
        if (_state.value.sfxPlaying == null) return null
        val inj = com.taocrypt.micmask.inject.MicInjector
        val r = if (!_state.value.sfxViaSpeaker && inj.liveOn) inj.sfxCtl(0) else SpeakerSfx.state()
        return r?.takeIf { it[1] > 0 }
    }
    /** Dragged the progress bar: jumps to [frac] (0..1), the copy sent into the microphone and the one played out loud together */
    fun sfxSeekTo(frac: Float) {
        val id = _state.value.sfxPlaying ?: return
        val inj = com.taocrypt.micmask.inject.MicInjector
        val via = _state.value.sfxViaSpeaker
        viewModelScope.launch(Dispatchers.IO) {
            val loc = SpeakerSfx.state()
            val len = if (!via && inj.liveOn) inj.sfxCtl(0)?.get(1) ?: 0 else loc[1]
            if (len <= 0) return@launch
            val pos = (frac.coerceIn(0f, 1f) * (len - 1)).toInt()
            if (!via && inj.liveOn) inj.sfxCtl(1, pos)
            if (loc[1] > 0) SpeakerSfx.seek(pos)
            L.i("Sound: jump in $id → ${pos * 1000L / SoundBoard.SR}ms / ${len * 1000L / SoundBoard.SR}ms (${if (via) "speaker" else "microphone"})")
        }
    }
    /** Waits until the sound is over, then clears "playing" ([loop]: right away, it stays). Asks for the real position, so it is right after dragging; an old injection process can't tell, then by its length */
    private suspend fun awaitSfxEnd(id: String, viaInj: Boolean, n: Int, loop: Boolean) {
        val inj = com.taocrypt.micmask.inject.MicInjector
        val q: suspend () -> IntArray? = { kotlinx.coroutines.withContext(Dispatchers.IO) { if (viaInj) inj.sfxCtl(0) else SpeakerSfx.state() } }
        if (viaInj && q() == null) {
            if (!loop) { kotlinx.coroutines.delay(n * 1000L / SoundBoard.SR + 100); if (_state.value.sfxPlaying == id) _state.value = _state.value.copy(sfxPlaying = null) }
            return
        }
        if (loop) return
        kotlinx.coroutines.delay(300)
        while (_state.value.sfxPlaying == id) {
            val r = q()
            if (r == null || r[1] <= 0) { if (_state.value.sfxPlaying == id) _state.value = _state.value.copy(sfxPlaying = null); return }
            kotlinx.coroutines.delay(250)
        }
    }
    /** "Play out loud while sending" is one switch for the effect and the local audio page; on if either of the two older ones was */
    private fun sfxMonInit() = prefs.getBoolean("sfx_mon_fx", false) || prefs.getBoolean("sfx_mon_local", false)
    fun setSfxMonitor(fx: Boolean, v: Boolean) {
        _state.value = _state.value.copy(sfxMonFx = v, sfxMonLocal = v)
        prefs.edit().putBoolean("sfx_mon_fx", v).putBoolean("sfx_mon_local", v).apply()
        if (!v && _state.value.sfxPlaying != null && com.taocrypt.micmask.inject.MicInjector.liveOn) SpeakerSfx.stopSfx()
        L.i("UI also play out loud while sending audio (${if (fx) "effect pack" else "local audio"} page, same switch for both) → $v")
    }
    private fun stopSoundLocal() { sfxJob?.cancel(); sfxJob = null; if (_state.value.sfxPlaying != null) _state.value = _state.value.copy(sfxPlaying = null) }
    fun stopSound() { stopSoundLocal(); com.taocrypt.micmask.inject.MicInjector.stopSfx(); SpeakerSfx.stopSfx() }
    /** Tap once to play (tap the same one again to stop). When not voice changing, automatically opens the mic channel in sound card mode. */
    /** Floating window long-press on an effect: plays only out of the speaker (not into the mic); long-press the same one again to stop */
    fun playSoundSpeaker(id: String) {
        if (_state.value.sfxPlaying == id) { stopSound(); return }
        val s = _state.value.sounds.firstOrNull { it.id == id } ?: SoundBoard.find(ctx, id) ?: return
        sfxJob?.cancel()
        sfxLocalMon = false
        _state.value = _state.value.copy(sfxPlaying = id, sfxViaSpeaker = true, toast = tr("外放：{0}", SoundBoard.label(s)))
        sfxJob = viewModelScope.launch {
            val n = opened(s) { x -> withContext(Dispatchers.IO) { SpeakerSfx.playSfx(x.file, _state.value.sfxGain, _state.value.sfxLoop, outFor(s)) } }
            if (n <= 0) { _state.value = _state.value.copy(sfxPlaying = null, toast = tr("播放失败")); return@launch }
            awaitSfxEnd(id, false, n, _state.value.sfxLoop)
        }
    }

    fun playSound(id: String) {
        if (_state.value.sfxPlaying == id) { stopSound(); return }
        val s = _state.value.sounds.firstOrNull { it.id == id } ?: SoundBoard.find(ctx, id) ?: return
        sfxJob?.cancel()
        sfxLocalMon = false
        sfxJob = viewModelScope.launch { opened(s) { x -> val st = _state.value
            // talk first, send later: there is no live voice changer to go through, the expression is converted like a sentence
            if (st.sendLater && st.exprFollow && SoundBoard.isExpr(s.pack) && notForAi(s)) {
                // the unpacked copy only: it is moved to the AI voice here, as the injection process does live
                if (x !== s) withContext(Dispatchers.IO) { SoundBoard.write(x.file, com.taocrypt.micmask.inject.Said.toVoice(SoundBoard.pcm(x.file), exprVoice(s) == "f", laterSt() ?: Float.NaN)) }
                play(x, st.sfxLoop)
            } else if (!st.sendLater || !st.exprFollow || !SoundBoard.isExpr(s.pack)) play(x, st.sfxLoop)
            else if (!st.clipBusy && !st.recording) clipConvert(0, autoPlay = false, again = false, take = withContext(Dispatchers.IO) { SoundBoard.pcm(x.file) }, plain = true)
        } }
    }
    /** Returns when it is over, right away if it repeats */
    private suspend fun play(s: SoundBoard.Sound, loop: Boolean, gain: Float = _state.value.sfxGain) {
        val id = s.id
        _state.value = _state.value.copy(sfxPlaying = id, sfxViaSpeaker = !com.taocrypt.micmask.inject.MicInjector.liveOn && speakerMode())
        val inj = com.taocrypt.micmask.inject.MicInjector
        if (!inj.liveOn && speakerMode()) {
            // Speaker mode: play straight from the speaker
            val n = kotlinx.coroutines.withContext(Dispatchers.IO) { SpeakerSfx.playSfx(s.file, _state.value.sfxGain, loop, outFor(s)) }
            if (n <= 0) { _state.value = _state.value.copy(sfxPlaying = null, toast = tr("播放失败")); return }
            awaitSfxEnd(id, false, n, loop)
            return
        }
        if (!inj.liveOn) {
            if (!_state.value.liveOn) {
                // a phrase is there to be heard instead of you: the channel opened for it must not carry your own voice
                val phrase = SoundBoard.isSpoken(s.pack)
                _state.value = _state.value.copy(micOff = phrase || _state.value.micOff,
                    toast = if (phrase) tr("已打开麦克风通道，只发送常用语，你的声音不会发出") else tr("未在变声，已自动用声卡模式打开麦克风通道"))
                selectMode(2); toggleLive()
            }
            var w = 0
            while (!inj.liveOn && w < 150) { kotlinx.coroutines.delay(100); w++ }
            if (!inj.liveOn) { _state.value = _state.value.copy(sfxPlaying = null, toast = tr("麦克风通道没打开，播放失败")); return }
            kotlinx.coroutines.delay(300)
        }
        val how = (if (loop) Said.LOOP else 0) or (if (SoundBoard.isExpr(s.pack) && _state.value.exprFollow && !(_state.value.sendLater && notForAi(s))) Said.VOICE else 0) or (if (notForAi(s)) Said.NOISE else 0) or (if (exprVoice(s) == "f") Said.WOMAN else 0)
        val n = kotlinx.coroutines.withContext(Dispatchers.IO) { inj.playSfx(s.file, gain, how) }
        if (n <= 0) { _state.value = _state.value.copy(sfxPlaying = null, toast = tr("播放失败")); return }
        // Also play out loud while sending audio: with the ear return on, the mixer's ear bus already has it. Otherwise the app plays another copy via the media stream
        // (USAGE_MEDIA, volume follows the media volume, goes to the current output) × the mixer's ear gain for effects.
        val mon = if (SoundBoard.isFx(s)) _state.value.sfxMonFx else _state.value.sfxMonLocal
        val earMon = _state.value.liveMonitor; val injLive = inj.liveOn
        val mixMon = com.taocrypt.micmask.inject.ConsoleMix.SfxMon.gain(_state.value.mix.toFloatArray())
        val local = SfxMonitorRule.playLocal(mon, earMon, injLive); sfxLocalMon = local && injLive
        if (local) kotlinx.coroutines.withContext(Dispatchers.IO) { SpeakerSfx.playSfx(s.file, SfxMonitorRule.localGain(_state.value.sfxGain, injLive, mixMon), loop, outFor(s)) }
        L.i("Send to mic ${s.name}: play-out-loud-while-sending=${if (mon) "on" else "off"} ear monitor=${if (earMon) "on" else "off"} the mixer's ear gain for effects=${"%.2f".format(mixMon)} → local effect path: ${SfxMonitorRule.localPath(mon, earMon, injLive)}")
        awaitSfxEnd(id, true, n, loop)
    }
    /** Recordings are stored without the output filter; without the injection process it is applied here */
    private fun outFor(s: SoundBoard.Sound) = if (SoundBoard.isRec(s.pack)) com.taocrypt.micmask.inject.OutFilter.saved(prefs) else null

    fun setLiveFloat(on: Boolean) {
        if (on && !canFloat()) { _state.value = _state.value.copy(toast = tr("请先授予「显示在其他应用上层」权限")); requestFloatPermission(); return }
        prefs.edit().putBoolean("lf_on", on).apply()
        LiveFloatService.toggle(ctx, on)
        _state.value = _state.value.copy(liveFloat = on)
    }
    /** Restore the last floating window switch at startup */
    private fun restoreLiveFloat() {
        if (CrashGuard.safeMode) return   // safe mode does not restore the floating window
        if (prefs.getBoolean("lf_on", false) && !LiveFloatService.running && canFloat()) {
            LiveFloatService.toggle(ctx, true); _state.value = _state.value.copy(liveFloat = true)
            L.i("UI restore floating window")
        }
    }
    fun refreshLiveFloat() {
        // test12: overlay permission missing when the kX master switch is turned on → open the floating mixer automatically on return from the grant page
        if (kmWaitPerm && kxStore.on && canFloat()) kxMixerFollow(true, ask = false)
        else runCatching { ensureKxMixer("back in the foreground") }
        if (cmWaitPerm && canFloat()) setConsoleFloat(true)
        _state.value = _state.value.copy(liveFloat = LiveFloatService.running, card = _state.value.card.copy(kxMixer = KxMixerService.running))
    }

    /** Panic mute: the target apps get silence right away and the phone's microphone goes off; stays on across restarts until tapped again */
    fun togglePanicMute() {
        val on = !com.taocrypt.micmask.inject.MicInjector.muted
        val ok = com.taocrypt.micmask.inject.MicInjector.setMuted(ctx, on)
        L.i("UI panic mute → $on, phone microphone switched: $ok")
        _state.value = _state.value.copy(liveMuted = on, toast = if (!on) tr("已取消静音") else if (ok) tr("已静音：对方现在什么也听不到")
            else tr("变声已静音，但手机麦克风没能关掉：直接用真麦克风的应用仍会听到你"))
    }

    /** Privacy alarm: long vibration + toast (the toast also shows over other apps) */
    private fun alarm(msg: String, log: String = msg) {
        L.w("UI privacy alarm: $log")
        buzz(longArrayOf(0, 300, 150, 300, 150, 300))
        _state.value = _state.value.copy(toast = msg)
    }
    private fun buzz(pattern: LongArray) {
        runCatching {
            val v = if (android.os.Build.VERSION.SDK_INT >= 31) ctx.getSystemService(android.os.VibratorManager::class.java).defaultVibrator
                else @Suppress("DEPRECATION") ctx.getSystemService(android.os.Vibrator::class.java)
            v.vibrate(android.os.VibrationEffect.createWaveform(pattern, -1))
        }
    }

    fun setRecAutoDelete(on: Boolean) {
        prefs.edit().putBoolean("rec_autodel", on).apply()
        _state.value = _state.value.copy(recAutoDel = on)
        L.i("UI auto-delete recordings → $on")
        if (on) purgeOldRecordings()
    }

    /** Auto-delete on: remove history recordings older than 24 h (they hold the real, unmasked voice) */
    private fun purgeOldRecordings() {
        if (!prefs.getBoolean("rec_autodel", false)) return
        val cut = System.currentTimeMillis() - 24 * 3600_000L
        val old = AudioIo.listWavs(ctx, "recordings").filter { it.lastModified() < cut }
        if (old.isNotEmpty()) deleteRecordings(old)
    }

    fun setLiveMonitor(on: Boolean) {
        _state.value = _state.value.copy(liveMonitor = on)
        prefs.edit().putBoolean("monitor", on).apply()
        com.taocrypt.micmask.inject.MicInjector.monVol = monVolume()
        com.taocrypt.micmask.inject.MicInjector.setMonitor(on)
        L.i("UI ear monitor → $on" + if (on) " volume=${Math.round(monVolume() * 100)}%" else "")
    }

    /** Monitor volume 0..1 (default 1 = 100%): kept in monitor_vol; not part of any "Restore defaults" */
    fun monVolume(): Float = prefs.getFloat("monitor_vol", 1f).coerceIn(0f, 1f)
    /** Sent at most every 100 ms while dragging; letting go ([commitMonVolume]) always sends the last value */
    private val monVolSend = LatestThrottle<Float>(100L)
    /** While dragging: saves and sends now and then */
    fun setMonVolume(v: Float) {
        val x = v.coerceIn(0f, 1f)
        prefs.edit().putFloat("monitor_vol", x).apply()
        com.taocrypt.micmask.inject.MicInjector.monVol = x
        monVolSend.offer(x, android.os.SystemClock.elapsedRealtime())?.let { com.taocrypt.micmask.inject.MicInjector.setMonitorVolume(it) }
    }
    /** Let go: the final value is always sent; [v] null = the saved one */
    fun commitMonVolume(v: Float? = null) {
        val x = (v ?: monVolume()).coerceIn(0f, 1f)
        if (v != null) { prefs.edit().putFloat("monitor_vol", x).apply(); com.taocrypt.micmask.inject.MicInjector.monVol = x }
        com.taocrypt.micmask.inject.MicInjector.setMonitorVolume(monVolSend.finish(x, android.os.SystemClock.elapsedRealtime()))
        L.i("UI ear monitor volume=${Math.round(x * 100)}%")
    }

    /** Recording preview: records [sec] seconds of the voice-changed result and plays it back locally when done (live voice changing must be running) */
    private var recJob: kotlinx.coroutines.Job? = null
    /** Hold to record: down=true starts; release down=false plays back; cancel=true discards */
    fun holdPreview(down: Boolean, cancel: Boolean = false) {
        val inj = com.taocrypt.micmask.inject.MicInjector
        if (down) {
            if (!inj.liveOn) { _state.value = _state.value.copy(toast = tr("先开始变声，再按住录制预览")); return }
            recJob?.cancel()
            inj.capturePreview(30)
            recJob = viewModelScope.launch {
                var t = 0
                while (t < 30) { _state.value = _state.value.copy(previewPhase = 1, previewLeft = t.coerceAtLeast(1)); kotlinx.coroutines.delay(1000); t++ }
                finishPreview()   // ends automatically after 30 seconds are recorded
            }
        } else {
            if (_state.value.previewPhase != 1) return
            recJob?.cancel()
            if (cancel) {
                inj.capturePreview(-1); _state.value = _state.value.copy(previewPhase = 0, previewLeft = 0)
                L.i("UI preview cancelled")
            } else recJob = viewModelScope.launch { finishPreview() }
        }
    }

    /** Release: wait for the voice changing tail (converting) → playback (playing, countdown) → idle */
    private suspend fun finishPreview() {
        _state.value = _state.value.copy(previewPhase = 2, previewLeft = 0)
        val r = withContext(Dispatchers.IO) { com.taocrypt.micmask.inject.MicInjector.capturePreview(0) }
        val tail = r[0]; val dur = r[1]
        L.i("UI preview release playback tail=${tail}ms duration=${dur}ms")
        if (dur <= 0) { _state.value = _state.value.copy(previewPhase = 0, previewLeft = 0, toast = tr("太短了，按住多说一会儿")); return }
        if (r.getOrNull(2) == -1) _state.value = _state.value.copy(toast = tr("试听只回放了已收到的部分，可能缺几个字，可以再录一次试试"))
        if (tail > 0) kotlinx.coroutines.delay(tail.toLong() + 150)
        var left = dur
        while (left > 0) {
            _state.value = _state.value.copy(previewPhase = 3, previewLeft = (left + 999) / 1000)
            val step = minOf(left, 1000); kotlinx.coroutines.delay(step.toLong()); left -= step
        }
        _state.value = _state.value.copy(previewPhase = 0, previewLeft = 0)
    }

    fun exportLogs() {
        _state.value = _state.value.copy(logMsg = tr("正在导出…"))
        Thread {
            val m = runCatching { tr("已导出到 ") + L.exportToDownloads(ctx) }.getOrElse { tr("导出失败：{0}", it.message) }
            _state.value = _state.value.copy(logMsg = m)
        }.start()
    }

    /** Benchmark: actually test the synthesizer of each tier on this device, pick the lowest-latency tier that runs stably, and remember the result */
    fun dismissBenchDialog() { _state.value = _state.value.copy(benchDialog = null) }
    /** After an import: only RVC voices use the base models, so importing files for voice cloning, voice focus or the voiceprint gate must not ask for them */
    private fun baseWanted() = baseMissing() && (baseMissingFiles().size == 1 || ModelStore.voices(ctx).any { !ModelStore.isMv2(ctx, it) })
    fun baseMissing(): Boolean = ModelStore.locate(ctx, ModelStore.HUBERT) == null || ModelStore.locate(ctx, ModelStore.RMVPE) == null
    /** User, 12-16 23:59: the "base models missing" dialog names what is missing; returns the missing files, such as "HuBERT (hubert_dyn8.onnx)" */
    fun baseMissingFiles(): List<String> = buildList {
        if (ModelStore.locate(ctx, ModelStore.HUBERT) == null) add("HuBERT (${ModelStore.HUBERT})")
        if (ModelStore.locate(ctx, ModelStore.RMVPE) == null) add("RMVPE (${ModelStore.RMVPE})")
    }
    fun dismissBaseDialog() { _state.value = _state.value.copy(baseMissDialog = false) }
    /** alpha.10: below Android 13 + Magisk Alpha (many phones get stuck while starting after flashing the module), a clear warning in the message about downloading the module */
    val magiskAlphaRisk = androidx.compose.runtime.mutableStateOf(false)
    fun refreshMagiskAlphaRisk() { Thread { val r = runCatching { com.taocrypt.micmask.inject.MicInjector.magiskAlphaRisk(ctx) }.getOrDefault(false); android.os.Handler(android.os.Looper.getMainLooper()).post { magiskAlphaRisk.value = r } }.start() }
    fun dismissShellNoRoute() { _state.value = _state.value.copy(shellNoRouteAsk = false) }
    /** 2.1.4: module self-rescue dialog: opened manually from settings (when there is no rescue record, shown per the current state) */
    fun showModuleRescue() {
        val r = com.taocrypt.micmask.inject.ModuleRescue.rescue(ctx)
            ?: com.taocrypt.micmask.inject.ModuleRescueInfo.Rescue("", 0L, if (_state.value.moduleMode == "hard") "hard" else "soft", "unknown", "", "")
        _state.value = _state.value.copy(moduleRescue = r)
    }
    /** Close the self-rescue dialog ("Keep off" / back): marked as read, this one is not shown again at the next launch */
    fun dismissModuleRescue() {
        com.taocrypt.micmask.inject.ModuleRescue.markSeen(ctx, _state.value.moduleRescue)
        _state.value = _state.value.copy(moduleRescue = null)
    }
    /** Partial restore (via su): restore only the system permission / only the in-process audio supply / all; takes effect after the phone restarts */
    fun restoreModule(kind: com.taocrypt.micmask.inject.ModuleRescueInfo.Kind) {
        com.taocrypt.micmask.inject.ModuleRescue.markSeen(ctx, _state.value.moduleRescue)
        _state.value = _state.value.copy(moduleRescue = null)
        L.i("UI module self-rescue → restore $kind")
        Thread {
            val (m, out) = com.taocrypt.micmask.inject.ModuleRescue.restore(kind)
            when {
                m != null -> toast(tr("已恢复，重启手机后生效"))
                out.contains("MM_NOMOD") -> toast(tr("没有找到 MicMask 模块目录（可能已被移除）"))
                else -> toast(tr("恢复失败：需要 ROOT 授权。也可以在 Magisk / KernelSU / APatch 里重新启用或重刷模块"))
            }
        }.start()
    }
    fun dismissShizukuCompat() { _state.value = _state.value.copy(shizukuCompatAsk = false) }
    /** Speaker echo prompt: close; [never] = don't prompt again */
    fun echoHintDone(never: Boolean) {
        if (never) { prefs.edit().putBoolean("echo_hint_off", true).apply(); L.i("UI speaker echo prompt → do not show again") }
        _state.value = _state.value.copy(echoAsk = false)
    }
    /** Whether it is currently speaker playback (no wired / USB / Bluetooth etc. headset-type output connected) */
    fun speakerOut(): Boolean = runCatching {
        val am = ctx.getSystemService(android.content.Context.AUDIO_SERVICE) as android.media.AudioManager
        com.taocrypt.micmask.inject.EchoPolicy.guessFromConnected(am.getDevices(android.media.AudioManager.GET_DEVICES_OUTPUTS).map { it.type }) ==
            com.taocrypt.micmask.inject.EchoPolicy.Out.SPEAKER
    }.getOrDefault(false)
    private var monConfirmMs = 0L
    /**
     * The user taps the ear monitor switch: when playing out loud, confirm before turning it on (the ear monitor played from the speaker would howl / echo). In the App a confirmation dialog is shown;
     * the floating window ([fromFloat]) shows a Toast, and it opens only if tapped again within 4 seconds. Turning the ear monitor off, or with headphones on, takes effect directly
     */
    fun requestLiveMonitor(on: Boolean, fromFloat: Boolean = false) {
        if (on && _state.value.cable) { toast(tr("音频线模式下没有耳返：耳机孔接着另一部手机")); return }
        if (!on || !speakerOut()) { setLiveMonitor(on); return }
        if (!fromFloat) { _state.value = _state.value.copy(monSpeakerAsk = true); return }
        val now = System.currentTimeMillis()
        if (now - monConfirmMs <= 4000L) { monConfirmMs = 0L; L.i("UI ear monitor: speaker playback, opened after the floating window's second confirmation"); setLiveMonitor(true) }
        else { monConfirmMs = now; toast(tr("外放时开耳返会啸叫、产生回音，建议先戴耳机；4 秒内再点一次确认打开")) }
    }
    fun monSpeakerDone(open: Boolean) {
        _state.value = _state.value.copy(monSpeakerAsk = false)
        L.i("UI ear monitor: speaker confirmation → ${if (open) "still open" else "cancelled"}")
        if (open) setLiveMonitor(true)
    }
    /**
     * After the benchmark config basis update (2026-12: the config identity dropped the App install time, and models that usually bind big cores gained a "default bind big cores" baseline and a new basis),
     * the old benchmark configs in the injection process no longer match the new keys and are not used; the old "this voice's benchmark result" summaries left in the voice list would mislead, so they are cleared once at startup with a notice.
     * Summaries of old benchmarks (non-Dimensity) are unaffected (they do not store a benchmark config).
     */
    private fun calEpochCleanup() = runCatching {
        if (prefs.getString("cal_epoch", "") == CAL_EPOCH) return@runCatching
        val lp = ctx.getSharedPreferences("live", 0)
        val stale = lp.all.filter { (k, v) -> k.startsWith("bench_") && (v as? String)?.let { it.startsWith("本音色测速结果") || it.startsWith("This voice's speed test") } == true }.keys
        if (stale.isNotEmpty()) lp.edit().apply { stale.forEach { remove(it) } }.apply()
        prefs.edit().putString("cal_epoch", CAL_EPOCH).apply()
        if (stale.isNotEmpty()) {
            L.i("Benchmark basis updated ($CAL_EPOCH): old benchmark configs no longer used, cleared the benchmark summaries of ${stale.size} voices")
            _state.value = _state.value.copy(toast = tr("测速规则已更新，之前的测速配置已失效（现在会和「默认绑大核」一起比较），需要时请重新测速"))
        }
    }.onFailure { L.w("Benchmark basis update cleanup failed: ${it.message}") }

    fun calibrateVoice(clear: Boolean) {
        val inj = com.taocrypt.micmask.inject.MicInjector
        val st = _state.value
        if (inj.liveOn || st.liveOn || st.liveBenching || threadTune.isActive) return
        if (!LiveRvc.modelPresent(ctx) || baseMissing()) {
            _state.value = st.copy(benchDialog = tr("缺实时变声模型，先在模型页导入"))
            return
        }
        _state.value = st.copy(liveBenching = true, liveMsg = if (clear) tr("正在清除测速配置…") else if (CpuPin.mediaTek && aiSchedPr3()) tr("正在用内置人声测速，中断后 30 分钟内再点「性能测试」可接着测")
            else tr("正在用内置人声测速，中断后 30 分钟内再点「CPU／NEON 实验测速」可接着测"))
        syncTune()
        val ticket = bench.begin()
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val names = ModelStore.liveNames(ctx)
                    if (clear) inj.clearCalibration(ctx, names, st.liveSemis) else inj.calibrate(ctx, names, st.liveSemis)
                }.getOrElse { "失败：${it.message}" }   // Chinese on purpose: tested with startsWith("失败") below, translated at display
            }
            L.i("RVC-CAL UI voice=${st.liveVoice} clear=$clear $result")
            val summary = result.lineSequence().take(2).joinToString(" ")
            val fresh = bench.publish(ticket) {
                val current = _state.value
                if (current.liveVoice == st.liveVoice && !result.startsWith("失败")) {
                    val editor = ctx.getSharedPreferences("live", 0).edit()
                    if (clear) editor.remove("bench_${st.liveVoice}") else editor.putString("bench_${st.liveVoice}", summary)
                    editor.apply()
                }
                _state.value = current.copy(liveBenching = false, liveMsg = summary, benchDialog = result,
                    liveBench = if (current.liveVoice == st.liveVoice) summary else current.liveBench)
            }
            if (!fresh) L.i("RVC-CAL UI the result came too late (voice changed, or voice changing started / stopped meanwhile), not saved")
            if (bench.finish(ticket) && !fresh) _state.value = _state.value.copy(liveBenching = false)
        }
    }

    /** 2.1.1: the benchmark's thread search runs in the background (the result pops up as soon as the main benchmark finishes); tapping start voice changing during the search = stop the search, and start automatically after the current group finishes */
    private val threadTune = BenchThreadTune()

    /** Cloned voices with a neutral voiceprint: the time doesn't depend on whose voice it is. Blocking; null = the real-time kit isn't there, or it failed */
    private fun benchClone(voc: Int): LongArray? {
        if (!mv2ModelReady()) return null
        val f = File(ModelStore.internalDir(ctx).also { it.mkdirs() }, MeanVc2Stream.SHELL_EMB)
        return runCatching {
            f.writeText(List(256) { "0.0625" }.joinToString(" "))
            SpeedReport.parseClone(com.taocrypt.micmask.inject.MicInjector.liveBench(ctx, MeanVc2Stream.SHELL.values + MeanVc2Stream.SHELL_EMB, tier = 0, voc = voc).substringAfter('§', ""))
        }.onFailure { L.w("UI speed test of cloned voices failed: ${it.message}") }.getOrNull().also { f.delete() }
    }

    fun runLiveBench() {
        val auto = aiAutoSetup()
        // When Dimensity uses PR #3 scheduling, "benchmark" = joint benchmark; after switching to v27 scheduling it returns to the alpha.27 benchmark. The engine uses its result without asking, so it is part of the automatic setup
        val joint = CpuPin.mediaTek && aiSchedPr3() && auto
        if (com.taocrypt.micmask.inject.MicInjector.liveOn || _state.value.liveBenching || threadTune.isActive) return
        if (!LiveRvc.modelPresent(ctx)) { _state.value = _state.value.copy(liveBench = tr("缺实时变声模型，先在模型页导入")); return }
        _state.value = _state.value.copy(liveBenching = true, liveMsg = tr("性能测试中，约 1–2 分钟…"))
        val ticket = bench.begin()
        Thread {
            // Test in "fully automatic" mode: tier auto, every vocoder method is tested, and with the NPU component installed even HuBERT is tried on the NPU; after testing, the fastest config is saved
            // Tier / vocoder are specified temporarily for this benchmark only (liveBench parameter), global tune parameters are not changed
            val inj = com.taocrypt.micmask.inject.MicInjector
            // On Dimensity only once it was switched on: the first use builds 1.2 GB of models
            val npu = procOn("npu") && (npuInstalled() || npuUsable() && aiHubNpu())
            val testVoc = LiveRvc.GPU_FLAG or (if (npu) 4 else 0) or procOff()
            val raw = runCatching { inj.liveBench(ctx, ModelStore.liveNames(ctx), tier = 0, voc = testVoc) }.getOrElse { "失败：${it.message}" }
            val r = raw.substringBefore('§'); val cfg = raw.substringAfter('§', "")
            L.i("UI benchmark result: $raw")
            if (!bench.current(ticket)) { benchStale(ticket); return@Thread }
            val report = SpeedReport.parse(cfg)
            // For the Phone page. shortcut: the thread search that follows can make it a little faster than this, measure again after it if that matters
            if (report != null) {
                prefs.edit().putString(SPEED_KEY, cfg).putString("$SPEED_KEY.voice", _state.value.liveVoice).apply()
                _state.value = _state.value.copy(liveMsg = tr("性能测试：克隆的音色…"))
            }
            val clone = SpeedReport.parseClone(cfg) ?: report?.let { benchClone(testVoc) }
            clone?.let { prefs.edit().putString("$SPEED_KEY.mv2", SpeedReport.clone(it)).apply() }
            if (!bench.current(ticket)) { benchStale(ticket); return@Thread }
            val verdict = listOfNotNull(report?.let { AiSetup.verdict(it) }, clone?.let { AiSetup.verdict(it) }).joinToString("\n")
            L.i("UI speed test verdict: ${report?.fit()} trained, ${clone?.let { AiSetup.fit(it) }} cloned")
            if (report == null && clone != null) {   // a cloned voice is selected: its steps are all there is to set
                if (auto) setAiMv2Steps(0)
                _state.value = _state.value.copy(liveBenching = false, liveBench = r, liveMsg = verdict, benchDialog = verdict)
                aiResetGen.intValue++; bench.finish(ticket); return@Thread
            }
            // The joint test of MediaTek chips only knows ORT and NEON: it follows when the GPU isn't the fastest. It finds the block length and the cores by itself
            if (joint && !cfg.startsWith("GPU")) {
                if (aiVocoder() == 4) setAiVocoder(0)
                report?.let { setAiF0(AiSetup.suggest(it, 0, setupNow()).fcpe); setAiTune(tier = 0); keepBest(setupNow()) }
                _state.value = _state.value.copy(liveBenching = false); calibrateVoice(false); return@Thread
            }
            val voice = _state.value.liveVoice
            if (!r.startsWith("失败")) ctx.getSharedPreferences("live", 0).edit().putString("bench_$voice", r).apply()
            val parts = cfg.split(';').takeIf { it.size >= 2 && !r.startsWith("失败") }
            if (parts == null || report == null) {
                _state.value = _state.value.copy(liveBenching = false, liveBench = r, liveMsg = if (r.startsWith("失败")) r else tr("性能测试完成"),
                    benchDialog = if (r.startsWith("失败")) r else listOf(tr("性能测试完成"), r).joinToString("\n\n"))
                bench.finish(ticket)
                return@Thread
            }
            val kind = parts[0]
            // phone15: when NPU/NEON only fell back to ORT because the "trial run errored", do not pin ORT as the setting, leave it "auto" (re-benchmarked each time voice changing starts to pick the fastest; the failed run does not affect the next)
            val trialFailed = "fail" in parts && kind == "ORT"
            val v = when (kind) { "NEON" -> 2; "NPU" -> 3; "GPU" -> 4; else -> if (trialFailed) 0 else 1 }
            if (trialFailed) L.w("UI speed test: the trial run of the split vocoder failed, the vocoder stays on automatic instead of being fixed to the ORT full graph")
            var setup = AiSetup.suggest(report, v, setupNow())
            keepBest(setup); if (auto) applySetup(setup)
            fun told() = verdict + "\n\n" + (if (auto) tr("已自动采用：") else tr("建议这样设（到「手机」页「能跑多快」里点「采用建议」才会生效）：")) +
                setup.rows().joinToString("") { (k, x) -> "\n· $k: $x" } + if (trialFailed) "\n" + tr("声码器") + ": " + tr("自动（NPU 试跑出错，未固定为 ORT）") else ""
            // Thread search: under the chosen vocoder try several "feature/synthesis" thread groups, and take the one whose slower of the two stages is smallest, then whose sum is smallest
            val cores = Runtime.getRuntime().availableProcessors()
            fun ms(x: String, k: String) = Regex("$k (\\d+)ms").find(x)?.groupValues?.get(1)?.toIntOrNull()
            // round10 P1 (7 Gen 3): feature / synthesis are benchmarked separately, but actually run in parallel. When binding big cores, the total threads of both stages must not exceed the big core count (4/4 = 8 threads fight for cores on 4 big cores, measured 1.7–2x slower);
            // when not binding or big cores cannot be told apart, the core count is the upper limit. If the current setting itself exceeds the limit (manual 4/4 measured by an older version), it is not a candidate
            // the big core count uses the same judgment as the usual "default bind big cores" (RvcDefaultPin.legacyBig), so measured threads are not capped by a different core count
            val nBig = if (aiPin()) CpuPin.legacyBigCores(CpuPin.topology()).size else 0
            val thLim = if (nBig >= 2) nBig else cores
            val curF = setup.feat; val curS = setup.syn
            val curDefault = curF == LiveRvc.FEAT_THREADS && curS == LiveRvc.SYN_THREADS   // default 3/4 is serialized / adapted automatically by LiveRvc.effThreads, not counted as over the limit
            val curOk = curDefault || curF + curS <= thLim
            L.i("UI benchmark: thread candidate limit, both stages combined ≤ $thLim (${if (nBig >= 2) "big cores bound, $nBig big cores" else "cores $cores"}); current $curF/$curS${if (curOk) "" else " over the limit, not kept"}")
            val cands = BenchThreadTune.candidates(thLim, curF, curS)
            if (cands.isEmpty() || !threadTune.begin()) {
                // No thread group to try: output the result directly (as before)
                L.i("UI benchmark: $setup (no thread candidates)")
                _state.value = _state.value.copy(liveBenching = false, liveBench = r, liveMsg = verdict, benchDialog = listOf(told(), r).joinToString("\n\n"))
                bench.finish(ticket)
                return@Thread
            }
            // Main benchmark done: pop up the result immediately, thread search continues in the background (before, it waited until up to 9 thread groups were all tested, and users complained "it takes ages to pop up after testing")
            val tuningNote = if (auto) tr("正在后台试 {0} 组线程，完成后自动采用最快的一组并提示；可以先关掉这个窗口。期间点「开始」会先结束寻优再开始变声", cands.size)
                else tr("正在后台试 {0} 组线程，最快的一组会写进建议；可以先关掉这个窗口。期间点「开始」会先结束寻优再开始变声", cands.size)
            val shown = listOf(told(), tuningNote, r).joinToString("\n\n")
            _state.value = _state.value.copy(liveBenching = false, benchTuning = true, liveBench = r, liveMsg = tr("性能测试：试线程…"), benchDialog = shown)
            L.i("UI benchmark: $setup; background thread search ${cands.size} groups")
            var best = Triple(curF, curS, 0 to 0)
            var note: String? = null   // something other than the result to tell
            var pending = false
            try {
                // Baseline = how the current setting runs normally (binds big cores when ai_pin is on; default 3/4 is serialized per the alpha.27 rule when big cores are few, and the summary carries "· serial").
                // Time per block: in parallel take the slower of the two stages, in serial take the sum of both (RvcDefaultPin.benchCost); before, everything was counted as parallel, which made the serial baseline look too fast
                val voc = tuneVocOf(setup.vocoder, setup.hubNpu, setup.fcpe, setup.beside)
                // Threads only apply to this benchmark: starting voice changing / changing settings midway through the search never runs with the trial threads
                fun run(f: Int, s: Int) = runCatching { inj.liveBench(ctx, ModelStore.liveNames(ctx), tier = setup.tier, voc = voc, feat = f, syn = s) }.getOrDefault("失败").substringBefore('§')
                val r = if (setup.fcpe && curOk) run(curF, curS) else r   // the main test ran with RMVPE
                val curSerial = r.contains("· serial")
                best = Triple(curF, curS, if (curOk) (ms(r, "features") ?: 9999) to (ms(r, "synthesis") ?: 9999) else 99999 to 99999)
                var bestCost = if (curOk) RvcDefaultPin.benchCost(best.third.first, best.third.second, curSerial) else 99999
                L.i("UI benchmark: baseline $curF/$curS${if (curSerial) " serial" else " parallel"}${if (nBig >= 2) " big cores bound" else ""} per block ${bestCost}ms")
                var stopped = false
                for ((f, s) in cands) {
                    if (threadTune.shouldStop()) { stopped = true; break }
                    _state.value = _state.value.copy(liveMsg = tr("性能测试：试线程 {0}/{1}…", f, s))
                    val x = run(f, s)
                    val a = ms(x, "features") ?: continue; val b = ms(x, "synthesis") ?: continue
                    val cost = RvcDefaultPin.benchCost(a, b, x.contains("· serial"))
                    L.i("UI threads $f/$s: feature ${a}ms synthesis ${b}ms per block ${cost}ms${if (x.contains("· serial")) " (serial)" else ""}")
                    val (pa, pb) = best.third
                    if (RvcDefaultPin.benchBetter(cost, a + b, bestCost, pa + pb)) { best = Triple(f, s, a to b); bestCost = cost }
                }
                if (stopped || threadTune.shouldStop()) L.i("UI benchmark: thread search interrupted (voice changing started or UI closed), adopting the fastest group tested so far")
                setup = setup.copy(feat = best.first, syn = best.second)
                val fresh = bench.publish(ticket) {
                    val nowF = _state.value.aiFeatTh; val nowS = _state.value.aiSynTh
                    keepBest(setup)
                    if (auto && BenchThreadTune.userChanged(curF, curS, nowF, nowS)) {
                        // The user changed the threads manually during the search: respect the user, do not overwrite
                        note = tr("线程寻优期间你手动改了线程，保留你的设置 {0}/{1}", nowF, nowS)
                    } else if (auto) {
                        setAiTune(feat = best.first, syn = best.second)
                        prefs.edit().putInt("ai_feat_th", best.first).putInt("ai_syn_th", best.second).apply()
                        syncTune(); commitAiTune()
                    }
                }
                if (!fresh) note = tr("线程寻优期间换了音色或开 / 停了变声，结果没有采用")
                L.i("UI benchmark: $setup")
            } catch (t: Throwable) {
                L.w("UI benchmark: thread search errored: ${t.message}")
                syncTune()
                note = tr("线程寻优出错，线程保持 {0}/{1}", _state.value.aiFeatTh, _state.value.aiSynTh)
            } finally {
                pending = threadTune.finish()
            }
            val cur = _state.value
            // If the result window is still open update it in place, if it was closed tell the user with a notice bar; no second dialog
            val dialogOpen = cur.benchDialog == shown
            _state.value = cur.copy(benchTuning = false, liveMsg = if (pending) cur.liveMsg else note ?: verdict,
                benchDialog = if (dialogOpen) listOfNotNull(note, told(), r).joinToString("\n\n") else cur.benchDialog,
                toast = if (dialogOpen) cur.toast else note ?: tr("线程寻优完成：{0}", "${best.first} / ${best.second}"))
            bench.finish(ticket)
            if (pending) viewModelScope.launch(Dispatchers.Main) {
                // Start was tapped during the search: do it now (if another entry already started in the meantime, do not switch again, to avoid turning it into "stop")
                if (!_state.value.liveOn && !com.taocrypt.micmask.inject.MicInjector.liveOn) { L.i("UI thread search finished, making up the earlier 'start voice changing'"); toggleLive() }
            }
        }.start()
    }

    /** The speed test came too late: drops it and only ends its own "busy" */
    private fun benchStale(ticket: BenchOwnership.Ticket) {
        L.i("UI benchmark: the voice was changed or voice changing started / stopped meanwhile, result dropped")
        if (bench.finish(ticket)) _state.value = _state.value.copy(liveBenching = false, benchTuning = false)
    }

    // ---------------------------------------------------------------- v2 voice management

    // ---- Local voice ordering: pinned ones first (in pin order), the rest in the order after dragging, newly downloaded ones last ----
    private fun packsOff(): Set<String> = prefs.getString("packsOff", "")!!.split('\n').filter { it.isNotEmpty() }.toSet()
    fun togglePack(pack: String, on: Boolean) {
        val s = _state.value.packsOff.toMutableSet(); if (on) s.remove(pack) else s.add(pack)
        prefs.edit().putString("packsOff", s.joinToString("\n")).apply()
        _state.value = _state.value.copy(packsOff = s)
        L.i("UI effect pack $pack ${if (on) "enabled" else "disabled"}")
    }
    private fun voicePins(): Set<String> = prefs.getString("voicePins", "")!!.split('\n').filter { it.isNotEmpty() }.toCollection(LinkedHashSet())
    private fun orderVoices(all: List<String>): List<String> {
        val ord = prefs.getString("voiceOrder", "")!!.split('\n').filter { it.isNotEmpty() }
        val pins = voicePins()
        val idx = { v: String -> ord.indexOf(v).let { if (it < 0) Int.MAX_VALUE else it } }
        return all.sortedWith(compareBy<String>({ if (it in pins) 0 else 1 }, { if (it in pins) pins.indexOf(it) else idx(it) }))
    }
    private fun saveVoiceOrder(l: List<String>, pins: Set<String>) {
        prefs.edit().putString("voiceOrder", l.joinToString("\n")).putString("voicePins", pins.joinToString("\n")).apply()
        _state.value = _state.value.copy(liveVoices = orderVoices(l), voicePins = pins)
    }
    fun togglePinVoice(v: String) {
        val p = LinkedHashSet(_state.value.voicePins); if (!p.remove(v)) p.add(v)
        saveVoiceOrder(_state.value.liveVoices, p)
    }
    /** Drag sorting: moves only within the same group (pinned group / normal group), across groups the pinned state wins */
    fun moveVoice(from: Int, to: Int) {
        val l = _state.value.liveVoices.toMutableList()
        if (from !in l.indices || to !in l.indices || from == to) return
        val v = l.removeAt(from); l.add(to, v)
        val pins = _state.value.voicePins
        // the order of the pinned group = their order in the list after dragging
        saveVoiceOrder(l, l.filter { it in pins }.toCollection(LinkedHashSet()))
    }

    /** Import TTS files from the phone: a zip (containing tts/ or flat) or directly multi-select files; refbin goes into ref/ */
    fun importTtsFiles(uris: List<Uri>) {
        if (uris.isEmpty() || _state.value.importing) return
        val names = (TtsAssetStore.MODELS.keys + TtsAssetStore.SHARED_DATA + TtsAssetStore.ASSETS).toSet()
        fun target(n: String): String? = when {
            n in names -> n
            Regex("^ref_[\\w]+\\.(refbin|txt)$").matches(n) -> "ref/$n"
            else -> null
        }
        viewModelScope.launch {
            _state.value = _state.value.copy(importing = true, importDone = 0, importTotal = names.size + 5, importName = tr("正在读取…"))
            val res = kotlinx.coroutines.withContext(Dispatchers.IO) {
                runCatching {
                    val dir = TtsAssetStore.dir(ctx)
                    var n = 0
                    fun save(rel: String, input: java.io.InputStream) {
                        _state.value = _state.value.copy(importName = rel)
                        val dst = File(dir, rel).also { it.parentFile?.mkdirs() }
                        val tmp = File(dst.path + ".part")
                        tmp.outputStream().use { input.copyTo(it, 1 shl 20) }
                        dst.delete(); if (!tmp.renameTo(dst)) throw java.io.IOException(tr("改名失败：{0}", rel))
                        n++; _state.value = _state.value.copy(importDone = n)
                    }
                    for ((name, l) in pieces(uris) { target(it) != null }) {
                        if (l == null) error(tr("{0}：分片不全。请把它的所有分片下载完整，并一起选中再导入", name))
                        joined(l).use { save(target(name)!!, it) }
                    }
                    for (u in uris) {
                        val base = (queryName(u) ?: u.lastPathSegment.orEmpty()).substringAfterLast('/')
                        if (base.lowercase().endsWith(".zip")) {
                            ctx.contentResolver.openInputStream(u)!!.use { raw ->
                                java.util.zip.ZipInputStream(raw.buffered(1 shl 20)).use { z ->
                                    while (true) { val e = z.nextEntry ?: break
                                        if (!e.isDirectory) target(e.name.substringAfterLast('/'))?.let { save(it, z) } }
                                }
                            }
                        } else target(base)?.let { rel -> ctx.contentResolver.openInputStream(u)!!.use { save(rel, it) } }
                            ?: L.w("TTS import skipped: $base")
                    }
                    n
                }
            }
            _state.value = _state.value.copy(importing = false, importName = "",
                toast = res.fold({ if (it > 0) tr("已导入 {0} 个 TTS 文件", it) else tr("没找到 TTS 文件") }, { L.e("TTS import failed", it); tr("TTS 导入失败：{0}", it.message) }))
            refreshTtsModels()
        }
    }

    fun setTtsAdvanced(v: Boolean) { _state.value = _state.value.copy(ttsAdvanced = v) }

    /** TTS result sent straight to the mic: decoded into the local voice pack "Synthesis" group and then played (via the live channel) */
    fun sendFileToMic(f: File, name: String) {
        viewModelScope.launch {
            val r = kotlinx.coroutines.withContext(Dispatchers.IO) {
                runCatching {
                    val n = SoundBoard.safe(tr("合成·") + name.take(16))
                    SoundBoard.find(ctx, SoundBoard.PACK_LOCAL + "/" + n)?.takeIf { it.file.lastModified() >= f.lastModified() }
                        ?: SoundBoard.find(ctx, SoundBoard.PACK_LOCAL + "/" + n)?.also { SoundBoard.delete(it) }.let { SoundBoard.importFile(ctx, f, SoundBoard.PACK_LOCAL, n) }
                }
            }
            r.onSuccess { s -> _state.value = _state.value.copy(sounds = SoundBoard.list(ctx)); playSound(s.id) }
                .onFailure { L.e("Sending to mic failed", it); _state.value = _state.value.copy(toast = tr("送麦失败：{0}", it.message)) }
        }
    }


    fun voiceLabel(v: String): String = ModelStore.voiceLabel(ctx, v)
    /** Only compat-mode models (original w-okada ONNX, whole-segment inference, much slower than the streaming version) */
    fun isCompatVoice(v: String): Boolean = ModelStore.isCompatOnly(ctx, v)
    fun voiceSizeMb(v: String): Float = ModelStore.voiceSize(ctx, v) / 1048576f
    fun voiceSizeBytes(v: String): Long = ModelStore.voiceSize(ctx, v)
    /** Light, medium or heavy, "" = unknown. Reads the model file: not on the main thread */
    fun voiceWeight(v: String): String = (if (voiceIsMv2(v)) VoiceWeight.LIGHT else ModelStore.voiceFiles(ctx, v).firstOrNull { it.name.endsWith(".onnx") }?.let { VoiceWeight.of(it) })?.label().orEmpty()
    fun voiceIsMv2(v: String): Boolean = ModelStore.isMv2(ctx, v)

    fun renameVoice(v: String, alias: String) {
        ModelStore.setVoiceAlias(ctx, v, alias)
        refreshVoices()
    }

    // ---------------------------------------------------------------- Voice export (phone15)
    /**
     * Export package = a zip that "Import models" can consume directly: the voice's streaming synthesizer (<voice>_stream[_b50]_<qdq|fp32|d8|compat>.onnx),
     * retrieval index (<voice>_stream_index.bin), and the description file micmask-voice.json (display name, file list, export version).
     * Optionally includes the base models (HuBERT / RMVPE, and FCPE when this voice uses it, see [VoiceExportBase]; only needed when the importing side does not have them).
     * Caches generated on this device (QNN context *.ctx.onnx, NEON split first-half graph *.pre.onnx, ORT optimization cache *.ort, benchmark results) and the QNN runtime libraries are never packaged:
     * file names are matched exactly only by VOICE_RE / INDEX_RE, and additionally excluded by keyword as a fallback.
     */
    fun voiceExportFiles(v: String, withBase: Boolean): List<File> {
        val bad = Regex("(?i)(qnn|htp|\\.ctx\\.|\\.pre\\.onnx$|\\.ort$|\\.so$|\\.part$|libQnn|cdsp)")
        val fs = ModelStore.voiceFiles(ctx, v).filter { it.length() > 1024 && !bad.containsMatchIn(it.name) }
            .distinctBy { it.name }.sortedBy { it.name }
        val base = if (withBase) voiceExportBase(v).names.mapNotNull { ModelStore.locate(ctx, it) } else emptyList()
        return fs + base
    }
    /**
     * round7: pitch algorithm of this voice when it is exported: its own setting if the master switch is on, it has settings of its own and it isn't the voice in use; otherwise the global one (the settings of the current voice are the global values;
     * voices without settings of their own use the global ones when switched to)
     */
    fun voiceF0Fcpe(v: String): Boolean {
        val own = if (vcfgEnabled() && vcfgHas(v) && v != prefs.getString(VoiceCfg.KEY_ACTIVE, null)) vcfgGet(v) else null
        return own?.let { it.f0 == "fcpe" } ?: aiF0Fcpe()
    }
    /** round7: file names of the base models to pack when a voice is exported (those on this phone); HuBERT + FCPE + RMVPE if FCPE is selected */
    fun voiceExportBase(v: String): VoiceExportBase.Pick =
        VoiceExportBase.pick(voiceF0Fcpe(v), { ModelStore.locate(ctx, it) != null }, ModelStore.HUBERT, ModelStore.RMVPE, ModelStore.FCPE)
    /** Export log: which base models were packed */
    private fun voiceExportBaseLog(v: String, withBase: Boolean): String {
        if (!withBase) return "base models=no"
        val p = voiceExportBase(v)
        return "base models=[${p.names.joinToString()}] (pitch algorithm ${if (voiceF0Fcpe(v)) "FCPE" else "RMVPE"}" +
            (if (p.fcpeMissing) ", no ${ModelStore.FCPE} on this phone, only HuBERT / RMVPE included" else "") + ")"
    }
    fun voiceExportBytes(v: String, withBase: Boolean): Long = voiceExportFiles(v, withBase).sumOf { it.length() }
    fun voiceExportName(v: String): String {
        val n = voiceLabel(v).replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").trim().take(40).ifEmpty { v }
        return "MicMask-voice-$n.zip"
    }
    private fun writeVoiceZip(os: java.io.OutputStream, v: String, withBase: Boolean, withCfg: Boolean): Int {
        val files = voiceExportFiles(v, withBase)
        // A MeanVC2 voiceprint voice is only <voice>_mv2.emb (256 numbers) and can be exported too; the importing side recognizes it by the file name and doesn't need the encoder
        if (files.none { ModelStore.VOICE_RE.matches(it.name) || ModelStore.MV2_RE.matches(it.name) }) throw IllegalStateException(tr("这个音色没有可导出的模型文件"))
        val mv2 = files.any { ModelStore.MV2_RE.matches(it.name) }
        java.util.zip.ZipOutputStream(os.buffered(1 shl 20)).use { z ->
            z.setLevel(java.util.zip.Deflater.BEST_SPEED)
            val man = org.json.JSONObject()
                .put("format", 1).put("voice", v).put("name", voiceLabel(v))
                .apply { if (mv2) put("engine", "meanvc2") }
                .put("app", BuildConfig.VERSION_NAME).put("exportedAt", System.currentTimeMillis())
                .put("files", org.json.JSONArray(files.map { org.json.JSONObject().put("name", it.name).put("size", it.length()) }))
                .put("note", "MicMask voice package: choose this zip in MicMask under AI voice › Import models. Don't pass on voices of characters or real people without permission.")
            // Per-voice config: config field (format unchanged, ignored by older versions on import)
            val cfg = if (withCfg) vcfgForExport(v) else null
            if (cfg != null) man.put("config", org.json.JSONObject(VoiceCfg.encode(cfg)))
            z.putNextEntry(java.util.zip.ZipEntry(VOICE_MANIFEST)); z.write(man.toString(2).toByteArray(Charsets.UTF_8)); z.closeEntry()
            for (f in files) {
                z.putNextEntry(java.util.zip.ZipEntry(f.name).apply { time = f.lastModified() })
                f.inputStream().use { it.copyTo(z, 1 shl 20) }
                z.closeEntry()
            }
        }
        return files.size
    }
    /** Export to a location the user chose with the system file picker (SAF) */
    fun exportVoiceTo(v: String, uri: Uri, withBase: Boolean, withCfg: Boolean = false) {
        _state.value = _state.value.copy(toast = tr("正在导出 {0}…", voiceLabel(v)))
        viewModelScope.launch(Dispatchers.IO) {
            val r = runCatching { ctx.contentResolver.openOutputStream(uri, "w")!!.use { writeVoiceZip(it, v, withBase, withCfg) } }
            r.onSuccess { L.i("UI export voice $v → $uri ($it files, ${voiceExportBaseLog(v, withBase)} voice config=${withCfg && vcfgHas(v)})") }.onFailure { L.e("Exporting voice $v failed", it) }
            _state.value = _state.value.copy(toast = r.fold({ tr("已导出 {0}（{1} 个文件）", voiceLabel(v), it) }, { tr("导出失败：{0}", it.message) }))
        }
    }
    /** Export to cache/voiceshare/ and then hand over to system sharing (FileProvider); the callback is on the main thread, null on failure */
    fun exportVoiceForShare(v: String, withBase: Boolean, withCfg: Boolean = false, done: (File?) -> Unit) {
        _state.value = _state.value.copy(toast = tr("正在打包 {0}…", voiceLabel(v)))
        viewModelScope.launch(Dispatchers.IO) {
            val r = runCatching {
                val dir = File(ctx.cacheDir, "voiceshare").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
                val f = File(dir, voiceExportName(v))
                f.outputStream().use { writeVoiceZip(it, v, withBase, withCfg) }
                L.i("UI export voice $v for sharing: ${f.name} ${f.length() shr 20}MB (${voiceExportBaseLog(v, withBase)} voice config=${withCfg && vcfgHas(v)})")
                f
            }.onFailure { L.e("Exporting voice $v failed", it) }
            r.exceptionOrNull()?.let { e -> _state.value = _state.value.copy(toast = tr("导出失败：{0}", e.message)) }
            kotlinx.coroutines.withContext(Dispatchers.Main) { done(r.getOrNull()) }
        }
    }

    /** Delete the file voice changing model (synthesizer + retrieval index); first release the engine in memory */
    fun deleteFileModels() {
        val s = _state.value
        if (s.busy || s.loadingEngine) { _state.value = s.copy(toast = tr("正在转换或下载，完成后再删")); return }
        val e = engine; engine = null
        _state.value = s.copy(engineLoaded = false, engineLog = "")
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { e?.close() }
            val b = ModelStore.deleteFileModels(ctx)
            L.i("UI delete sentence-level model ${b / 1048576}MB")
            withContext(Dispatchers.Main) {
                refreshModels()
                _state.value = _state.value.copy(toast = tr("已删除句级模型，释放 {0} MB", "%.0f".format(b / 1048576.0)))
            }
        }
    }

    /** Delete the text-to-speech model; first release the engine */
    fun deleteTtsModels() {
        val s = _state.value
        if (s.ttsBusy || s.importing) { _state.value = s.copy(toast = tr("正在合成或下载，完成后再删")); return }
        val e = ttsEngine; ttsEngine = null
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { e?.close() }
            val b = TtsAssetStore.deleteModels(ctx)
            L.i("UI delete TTS model ${b / 1048576}MB")
            withContext(Dispatchers.Main) {
                refreshTtsModels()
                _state.value = _state.value.copy(toast = tr("已删除合成模型，释放 {0} MB", "%.0f".format(b / 1048576.0)))
            }
        }
    }

    fun fileModelBytes() = ModelStore.fileOnlyBytes(ctx)
    fun ttsModelBytes() = TtsAssetStore.modelBytes(ctx)

    fun deleteVoice(v: String) {
        if (com.taocrypt.micmask.inject.MicInjector.liveOn) { _state.value = _state.value.copy(toast = tr("先停止实时变声再删除")); return }
        val label = ModelStore.voiceLabel(ctx, v)  // Deleting removes the alias, so get the shown name first
        val n = ModelStore.deleteVoice(ctx, v)
        if (vcfgHas(v)) prefs.edit().remove(VoiceCfg.key(v)).apply()
        L.i("UI delete voice $v ($n files, individual config cleared)")
        refreshModels()
        vcfgEnsure()
        _state.value = _state.value.copy(toast = tr("已删除 {0}", label))
    }

    /** Allowlist: set of selected entries (saved comma-separated in the field of the injection targets); since round5 an entry is "package@userId", a bare package name of the old settings = main space + all clones (see TargetSpec) */
    fun whitelist(): Set<String> = com.taocrypt.micmask.inject.TargetSpec.tokens(_state.value.qqInjectTarget).toCollection(LinkedHashSet())
    fun setWhitelist(pkgs: Set<String>) = setQqInjectTarget(com.taocrypt.micmask.inject.TargetSpec.format(pkgs))
    fun guardApps(): Set<String> = com.taocrypt.micmask.inject.TargetSpec.tokens(_state.value.guard.spec).toCollection(LinkedHashSet())
    fun setGuardApps(pkgs: Set<String>) {
        val spec = com.taocrypt.micmask.inject.TargetSpec.format(pkgs); prefs.edit().putString(com.taocrypt.micmask.inject.GuardClient.KEY, spec).apply()
        _state.value = _state.value.copy(guard = _state.value.guard.copy(spec = spec)); com.taocrypt.micmask.inject.GuardClient.set(spec); L.i("UI kill switch → ${pkgs.size} apps")
    }
    /** round5: for the clones in "Chosen apps": installed apps of each user except the main one (blocking, call on a background thread) */
    fun userApps(): List<com.taocrypt.micmask.inject.MicInjector.UserApps> = com.taocrypt.micmask.inject.MicInjector.userApps(ctx)

    /** In-process audio supply switch (settings "Run mode"); cannot be changed while voice changing */
    fun setZygMode(on: Boolean) {
        val inj = com.taocrypt.micmask.inject.MicInjector
        if (inj.liveOn || _state.value.liveOn) { toast(tr("请先关闭变声，再切换模式")); return }
        if (on && !inj.zygAvailable()) { toast(inj.zygUnavailableWhy()); return }
        inj.zygMode = on
        prefs.edit().putBoolean("zyg_mode", on).apply()
        _state.value = _state.value.copy(zygMode = on, zygRestart = if (on) _state.value.zygRestart else emptyList())
        L.i("UI in-process audio supply → ${if (on) "on" else "off"} (${inj.zygTargets.size} targets)")
        if (on) checkZygRestart()
    }

    fun zygTargets(): Set<String> = com.taocrypt.micmask.inject.MicInjector.zygTargets

    /** Target apps of in-process audio supply (allowlist): saved to prefs and immediately written to /dev/micmask/targets.txt (target apps already running must restart to load it) */
    fun setZygTargets(pkgs: Set<String>) {
        val inj = com.taocrypt.micmask.inject.MicInjector
        // round10: record the time each app was added to the allowlist, to judge "whether the running main process was started before it was added" (Zygisk reads the allowlist only at fork)
        val m = zygAddedAt(); val now = System.currentTimeMillis()
        (pkgs - m.keys).forEach { m[it] = now }; m.keys.retainAll(pkgs); saveZygAddedAt(m)
        inj.zygTargets = pkgs.toSet()
        prefs.edit().putStringSet("zyg_targets", pkgs.toSet()).apply()
        _state.value = _state.value.copy(zygTargets = pkgs.toSet(), zygRestart = _state.value.zygRestart.filter { it in com.taocrypt.micmask.inject.TargetSpec.pkgs(pkgs) })
        Thread {
            val err = inj.pushZygTargets()
            if (err != null) L.w("In-process audio supply: failed to write the allowlist: $err") else L.i("In-process audio supply allowlist: ${pkgs.sorted().joinToString().ifEmpty { "(empty)" }}")
            checkZygRestart0()
        }.start()
    }

    private fun zygAddedAt(): MutableMap<String, Long> = (prefs.getString("zyg_added", "") ?: "").split('\n').mapNotNull { l ->
        val i = l.lastIndexOf('='); if (i <= 0) null else l.substring(0, i) to (l.substring(i + 1).toLongOrNull() ?: return@mapNotNull null)
    }.toMap(LinkedHashMap())
    private fun saveZygAddedAt(m: Map<String, Long>) { prefs.edit().putString("zyg_added", m.entries.joinToString("\n") { "${it.key}=${it.value}" }).apply() }

    /** round10: check which targets in the allowlist are running and need a restart (background thread) */
    fun checkZygRestart() { if (_state.value.zygMode && _state.value.zygAvail) Thread { checkZygRestart0() }.start() }
    private fun checkZygRestart0() {
        val inj = com.taocrypt.micmask.inject.MicInjector
        val m = zygAddedAt(); m.keys.retainAll(inj.zygTargets)
        // round5: entries may have a user (package@userId); processes are looked up by package, the latest time of joining counts for the same package
        val byPkg = LinkedHashMap<String, Long>()
        m.forEach { (k, v) -> val p = com.taocrypt.micmask.inject.TargetSpec.pkgOf(k); byPkg[p] = maxOf(byPkg[p] ?: Long.MIN_VALUE, v) }
        val list = runCatching { inj.zygStaleRunning(byPkg) }.getOrDefault(emptyList())
        _state.value = _state.value.copy(zygRestart = list)
    }

    /** round10: one-tap restart of the target apps that need it (root runs am force-stop, Zygisk loads it after the user reopens) */
    fun restartZygTargets() {
        val pkgs = _state.value.zygRestart
        if (pkgs.isEmpty()) return
        if (_state.value.liveOn) { toast(tr("请先关闭变声，再重启目标应用")); return }
        Thread {
            val err = com.taocrypt.micmask.inject.MicInjector.forceStopPkgs(pkgs)
            if (err != null) { L.w("In-process audio supply: one-tap restart failed: $err"); toast(tr("重启失败：{0}", err)) }
            else toast(tr("已结束 {0} 个应用，重新打开它们后进程内供音即生效", pkgs.size))
            Thread.sleep(800); checkZygRestart0()
        }.start()
    }

    fun refreshVoices() {
        if (!voiceSwitching) vcfgEnsure()
        val v = ModelStore.currentVoice(ctx) ?: ""
        val cfgs = if (vcfgEnabled()) prefs.all.keys.mapNotNull { VoiceCfg.voiceOfKey(it) }.toSet() else emptySet()
        bench.locked {
            // The voice was changed somewhere else (its file was deleted, another app has its own voice): a late speed test result must not be noted for the new one
            if (v != _state.value.liveVoice) bench.selectionChanged()
            _state.value = _state.value.copy(liveVoices = orderVoices(ModelStore.voices(ctx)), voicePins = voicePins(), packsOff = packsOff(), liveVoice = v,
                voiceCfgs = cfgs, voiceCfgOn = vcfgEnabled(),
                // summaries saved by older versions are in Chinese: left out until the voice runs again
                liveBench = ctx.getSharedPreferences("live", 0).getString("bench_$v", "")?.takeUnless(DynTr.HAN::containsMatchIn) ?: "")
        }
        // Protocol revision 2 (E8): when the voice changes, push it to connected devices that may switch it remotely (not repeated if the current voice didn't change)
    }

    @Volatile private var voiceSwitching = false
    fun setLiveVoice(v: String) {
        if (_state.value.liveBenching || voiceSwitching) return
        if (v == _state.value.liveVoice) return
        if (threadTune.isActive) { _state.value = _state.value.copy(toast = tr("正在后台试线程（性能测试），完成后再换音色")); return }
        bench.selectionChanged()   // results still on their way are for the old voice
        val inj = com.taocrypt.micmask.inject.MicInjector
        val hot = inj.liveOn && _state.value.liveAi && !_state.value.sendLater
        val old = _state.value.liveVoice
        val lp = ctx.getSharedPreferences("live", 0)
        lp.edit().putString("voice", v).apply()
        L.i("UI switch voice → $v${if (hot) " (hot switch while voice changing)" else ""}")
        // alpha.11: choosing a voice checks the base models of its engine at once (HuBERT/RMVPE for RVC, the MeanVC2 real-time kit for voiceprints) and shows a dialog if something is missing; it doesn't prevent switching, and starting checks again
        engineModelsOk(ModelStore.isMv2(ctx, v), "switch voice → $v", start = false)
        // Per-voice config: the current values of the old voice are saved back to the old voice; if the new voice has a config load it, otherwise inherit (on hot switch, wait until the new synthesizer is ready before pushing to the engine)
        val oldCfg = vcfgCurrent()
        val oldActive = prefs.getString(VoiceCfg.KEY_ACTIVE, null)
        val cfgLoaded = vcfgSwitch(old, v, hot)
        // P3, pitch shift per engine: when switching RVC ↔ voiceprint and the target voice has no settings of its own, save the current value and restore the engine's last one (0 for voiceprint by default)
        VoiceCfg.semisSwitch(ModelStore.isMv2(ctx, old), ModelStore.isMv2(ctx, v), cfgLoaded == true, prefs.getFloat("ai_semis", 0f)) { k ->
            if (prefs.contains(k)) prefs.getFloat(k, 0f) else null
        }?.let { sw ->
            prefs.edit().putFloat(sw.saveKey, sw.save).apply()
            L.i("pitch offset kept per engine: ${sw.saveKey} saves ${sw.save}, the ${if (ModelStore.isMv2(ctx, v)) "voiceprint" else "RVC"} voice gets ${sw.restore}")
            setAiSemis(sw.restore)
        }
        if (!hot) {
            refreshVoices()
            if (cfgLoaded != null) { vcfgPushLive(); commitAiTune(); _state.value = _state.value.copy(toast = vcfgToast(cfgLoaded)) }
            return
        }
        // While voice changing: send the new voice's synthesizer to the shell and reload only the synthesizer (HuBERT/RMVPE untouched), the mic channel stays up.
        // Since 2.1.1-alpha.10 the shell hot switches: the old voice keeps sounding until the new synthesizer is ready, then it is swapped in with a crossfade (no stream interruption); the NPU/NEON vocoder is swapped in later in the background.
        // The status row switches to the new voice and its benchmark only after the engine really runs with the new voice (engine generation gen increases)
        voiceSwitching = true
        val label = ModelStore.voiceLabel(ctx, v)
        _state.value = _state.value.copy(voicePending = v, toast = tr("切换到 {0}…", label))
        viewModelScope.launch(Dispatchers.IO) {
            var msg: String? = null
            var loadStarted = false
            try {
                val gen0 = inj.engGenNow()
                val err = inj.sendLiveModels(ctx, ModelStore.liveNames(ctx))
                msg = when {
                    err != null -> tr("切换音色失败：{0}", err)
                    gen0 < 0 || !inj.reloadLive() -> tr("切换音色失败：注入服务没在 AI 变声，重开一次变声试试")
                    else -> null
                }
                if (msg == null) {
                    loadStarted = true
                    val t0 = System.currentTimeMillis()
                    _state.value = _state.value.copy(voiceStage = tr("准备中…"))
                    while (true) {
                        kotlinx.coroutines.delay(200)
                        if (inj.engGenNow() > gen0) break
                        val es = inj.engState
                        val stage = when {
                            es.contains("NPU 特征") -> tr("准备 NPU 特征模型（首次约 10–40 秒）…")
                            es.contains("benchmark") -> tr("首次使用，测速中…")
                            es.contains("vocoder") -> tr("准备声码器…")
                            es.contains("synthesizer") -> tr("加载合成器…")
                            es.contains("HuBERT") || es.contains("RMVPE") -> tr("加载特征模型…")
                            es.contains("加载模型") -> tr("加载模型…")
                            es.contains("ready") -> tr("启动中…")
                            else -> null
                        }
                        if (stage != null && stage != _state.value.voiceStage) _state.value = _state.value.copy(voiceStage = stage)
                        msg = when {
                            es.startsWith("失败") -> tr("切换音色失败：{0}", es.removePrefix("失败：").removePrefix("失败"))
                            !inj.liveOn -> tr("切换音色失败：变声已停止")
                            System.currentTimeMillis() - t0 > 60_000 -> tr("切换音色超时，重开一次变声试试")
                            else -> null
                        }
                        if (msg != null) break
                    }
                }
                L.i("UI hot switch voice $v result=${msg ?: "ok"}")
                if (msg == null) {
                    val b = inj.benchNow
                    if (b.isNotEmpty() && !b.contains("automatic") && !b.contains("preparing")) lp.edit().putString("bench_$v", b).apply()
                    _state.value = _state.value.copy(voicePending = "", voiceStage = "")
                    refreshVoices()
                    if (b.isNotEmpty()) _state.value = _state.value.copy(liveBench = b)
                    if (cfgLoaded != null) vcfgPushLive()
                    _state.value = _state.value.copy(toast = tr("已切换到 {0}", label) + (if (cfgLoaded != null) "; " + vcfgToast(cfgLoaded) else ""))
                } else {
                    // Switch failed: the voice settings go back to the old ones; if the reload has not started yet, send the old model back, to keep the shell consistent with the UI
                    lp.edit().putString("voice", old).apply(); if (cfgLoaded != null) vcfgRevert(old, oldActive, oldCfg)
                    if (!loadStarted) runCatching { inj.sendLiveModels(ctx, ModelStore.liveNames(ctx)) }
                    _state.value = _state.value.copy(voicePending = "", voiceStage = "")
                    refreshVoices()
                    _state.value = _state.value.copy(toast = msg)
                }
            } catch (t: Throwable) {
                L.e("UI hot switch voice error", t)
                lp.edit().putString("voice", old).apply(); if (cfgLoaded != null) vcfgRevert(old, oldActive, oldCfg)
                _state.value = _state.value.copy(voicePending = "", voiceStage = "")
                refreshVoices()
                _state.value = _state.value.copy(toast = tr("切换音色失败：{0}", t.message ?: t.javaClass.simpleName))
            } finally { voiceSwitching = false }
        }
    }

    /** Hot switch failed: globals go back to the old voice's (the shell has not received the new values, no push needed); the config newly created for the new voice via "inherit" is kept (same as the old voice) */
    private fun vcfgRevert(old: String, oldActive: String?, oldCfg: VoiceTune) {
        vcfgApply(oldCfg)
        prefs.edit().putString(VoiceCfg.KEY_ACTIVE, oldActive ?: old).apply()
        L.i("Voice config: hot switch failed, going back to the config of $old")
    }

    fun setLiveAec(on: Boolean) {
        if (com.taocrypt.micmask.inject.MicInjector.liveOn) return
        ctx.getSharedPreferences("live", 0).edit().putBoolean("aec", on).apply()
        _state.value = _state.value.copy(liveAec = on)
    }

    /** Floating window "Noise reduction": when not voice changing, switch directly; while voice changing, restart once after switching the recording source (the recording source can only be set at startup) */
    fun toggleLiveAecAnywhere() {
        val on = !_state.value.liveAec
        ctx.getSharedPreferences("live", 0).edit().putBoolean("aec", on).apply()
        _state.value = _state.value.copy(liveAec = on)
        L.i("UI noise reduction → $on")
        if (com.taocrypt.micmask.inject.MicInjector.liveOn || _state.value.liveOn) {
            toggleLive()
            viewModelScope.launch { kotlinx.coroutines.delay(900); if (!_state.value.liveOn) toggleLive() }
        }
    }

    fun setLiveAi(on: Boolean) {
        if (com.taocrypt.micmask.inject.MicInjector.liveOn) return
        selectMode(if (on) 0 else 1)
    }

    /** Pitch offset in AI mode (male to female voice is generally +10~+12) */
    fun setAiSemis(v: Float) {
        val mv2 = ModelStore.currentVoice(ctx)?.let { ModelStore.isMv2(ctx, it) } == true
        prefs.edit().putFloat("ai_semis", v).putFloat(VoiceCfg.semisKey(mv2), v).apply(); vcfgTouch()
        if (_state.value.liveMode == 0) setLiveSemis(v) else _state.value = _state.value.copy()
        _state.value = _state.value.copy(aiSemis = v)
    }

    fun setLiveSemis(v: Float) {
        _state.value = _state.value.copy(liveSemis = v)
        // semis is synced to the shell engine via TX_LIVE_SET
        com.taocrypt.micmask.inject.MicInjector.setLiveSemis(v)
    }

    fun injectSelfTest() {
        if (_state.value.qqSelfTesting) return
        _state.value = _state.value.copy(qqSelfTesting = true, qqSelfTest = tr("自检中，约 10 秒，别动手机…"))
        com.taocrypt.micmask.inject.MicInjector.selfTest(ctx) { r ->
            _state.value = _state.value.copy(qqSelfTesting = false, qqSelfTest = r)
            refreshInjectState()
        }
    }

    /** latency-help: whether the status row shows the latency number (off = shows "smooth / slow", long-press temporarily shows the number; the log still records the number) */
    fun setShowLatNum(on: Boolean) {
        prefs.edit().putBoolean(KEY_SHOW_LAT_NUM, on).apply()
        _state.value = _state.value.copy(showLatNum = on)
        L.i("UI show latency value → $on")
    }

    /** latency-help: the "Latency too high?" self-check (blocks for about 0.6 s, call on an IO thread) */
    fun latencyCheck(): Pair<LatencySnapshot, LatencyReport> {
        val bench = _state.value.liveBench
        val backend = Regex("NPU|NEON|ORT|Compat").findAll(bench).map { it.value }.distinct().joinToString("+")
        // The vocoder is set to NPU but fell back to NEON / ORT (the tier summary says so): the first advice is to change that setting, not the phone
        val npuVocFailed = LatencyAdvisor.npuVocMissing(aiVocoder(), com.taocrypt.micmask.inject.MicInjector.liveOn, bench)
        return LatencyProbe.run(ctx, _state.value.aiTier, backend, npuVocFailed)
    }

    /** dl-net-hint: when a download failure looks like a network problem, append a sentence after the error text (and show a network explanation once, only once per download) */

    /** Whether it is already in the system battery optimization allowlist */
    fun batteryWhitelisted(): Boolean = runCatching {
        (ctx.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager).isIgnoringBatteryOptimizations(ctx.packageName)
    }.getOrDefault(false)

    /** Settings page "Battery allowlist": first add it as the shell identity via Shizuku/root; if that fails, open the system authorization dialog */
    fun addBatteryWhitelist(done: (Boolean) -> Unit) {
        val pkg = ctx.packageName
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val out = runCatching {
                com.taocrypt.micmask.inject.MicInjector.shellCmd("dumpsys deviceidle whitelist +$pkg; cmd appops set $pkg RUN_ANY_IN_BACKGROUND allow")
            }.getOrElse { "ERR ${it.message}" }
            val ok = batteryWhitelisted()
            L.i("UI battery allowlist: ${if (ok) "added" else "not added"} output=${out.replace('\n', ';').take(200)}")
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                if (!ok) runCatching {
                    ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        android.net.Uri.parse("package:$pkg")).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                }.onFailure { L.w("UI battery allowlist: opening the system dialog failed: ${it.message}") }
                val vivo = android.os.Build.MANUFACTURER.equals("vivo", true) || android.os.Build.MANUFACTURER.equals("iqoo", true)
                toast(if (ok && vivo) tr("已加入电池白名单。vivo 还需在 设置 → 电池 → 后台耗电管理 里允许 MicMask 后台高耗电")
                      else if (ok) tr("已加入电池白名单") else tr("请在系统弹窗中允许忽略电池优化"))
                done(ok)
            }
        }
    }

    /** Settings page "Compatible recording": takes effect the next time voice changing starts */
    fun setRecCompat(on: Boolean) {
        prefs.edit().putBoolean("rec_compat", on).apply()
        com.taocrypt.micmask.inject.MicInjector.recCompat = on
        L.i("UI compatible recording → $on")
        if (com.taocrypt.micmask.inject.MicInjector.liveOn) toast(tr("重新开始变声后生效"))
    }

    fun recCompat(): Boolean = com.taocrypt.micmask.inject.MicInjector.recCompat

    /** Scope of effect: auto-detect / manually choose the target app */
    fun scopeAuto(): Boolean = com.taocrypt.micmask.inject.MicInjector.scopeAuto
    fun setScopeAuto(on: Boolean) {
        prefs.edit().putBoolean("scope_auto", on).apply()
        com.taocrypt.micmask.inject.MicInjector.scopeAuto = on
        L.i("UI scope → ${if (on) "auto-detect" else "manual"}")
    }

    /** Settings page permission mode: true = Basic mode (speaker playback / record-and-play), false = Shizuku live injection */
    fun setNormalMode(normal: Boolean) = setPermMode(if (normal) 2 else 0)

    /** Run mode: 0 = Shizuku, 1 = ROOT, 2 = Basic. After switching, the connected injection service is dropped, and the next start brings it up in the new mode */
    fun setPermMode(mode: Int) {
        val inj = com.taocrypt.micmask.inject.MicInjector
        if (inj.liveOn || _state.value.liveOn) { toast(tr("请先关闭变声，再切换模式")); return }
        if (inj.cableMode) setCable(false)
        // Switching from system permission mode back to Shizuku/ROOT/Basic: first unregister the injection service in this process (not entered here when not in system permission mode)
        if (inj.privMode) {
            inj.resetBackend()
            inj.privMode = false
            prefs.edit().putBoolean("priv_mode", false).apply()
            _state.value = _state.value.copy(privMode = false)
            L.i("UI turn off system permission mode")
        }
        val normal = mode == 2; val root = mode == 1
        if (!normal && root != inj.rootMode) inj.resetBackend()
        prefs.edit().putBoolean("force_normal", normal).apply { if (!normal) putBoolean("root_mode", root) }.apply()
        inj.forceNormal = normal
        if (!normal) inj.rootMode = root
        _state.value = _state.value.copy(forceNormal = normal, rootMode = inj.rootMode)
        L.i("UI permission mode → ${listOf("Shizuku", "ROOT", "Basic")[mode]}")
        if (!normal && !inj.shizukuPermitted()) requestShizuku() else refreshInjectState()
    }

    /** Cable to another phone, see CableOut; off returns to the run mode chosen before */
    fun setCable(on: Boolean) {
        val inj = com.taocrypt.micmask.inject.MicInjector
        if (inj.liveOn || _state.value.liveOn) { toast(tr("请先关闭变声，再切换模式")); return }
        if (on == inj.cableMode) return
        inj.resetBackend(); inj.cableMode = on
        prefs.edit().putBoolean("cable_on", on).apply(); _state.value = _state.value.copy(cable = on)
        L.i("UI cable to another phone → $on")
        refreshInjectState()
    }
    fun setCableCall(call: Int) {
        _state.value = _state.value.copy(cableCall = call); prefs.edit().putInt("cable_call", call).apply()
        L.i("UI cable: call type → $call")
        val st = _state.value
        if (st.liveOn) Thread { runCatching { sendFx(st) } }.start()
    }
    /** Own band and peak limit go out with the voice settings, like the call type */
    fun setCableBand(lo: Float = _state.value.cableLo, hi: Float = _state.value.cableHi, peak: Float = _state.value.cablePeak) {
        val l = lo.coerceIn(com.taocrypt.micmask.inject.CableOut.OWN_LO); val h = hi.coerceIn(com.taocrypt.micmask.inject.CableOut.OWN_HI).coerceAtLeast(l + 200f)
        _state.value = _state.value.copy(cableLo = l, cableHi = h, cablePeak = peak); prefs.edit().putFloat("cable_lo", l).putFloat("cable_hi", h).putFloat("cable_peak", peak).apply()
        val st = _state.value
        if (st.liveOn) Thread { runCatching { sendFx(st) } }.start()
    }
    /** Queue length and output: read when the cable starts playing */
    fun setCableBuf(ms: Int) { com.taocrypt.micmask.inject.CableOut.bufMs = ms; _state.value = _state.value.copy(cableBuf = ms); prefs.edit().putInt("cable_buf", ms).apply() }
    fun setCablePort(port: Int) { com.taocrypt.micmask.inject.CableOut.port = port; _state.value = _state.value.copy(cablePort = port); prefs.edit().putInt("cable_port", port).apply()
        L.i("UI cable: output → $port") }
    fun setCableDb(db: Float) { com.taocrypt.micmask.inject.CableOut.gainDb = db; _state.value = _state.value.copy(cableDb = db); prefs.edit().putFloat("cable_db", db).apply() }

    /** System permission mode switch (the UI shows it only when the App has been granted MODIFY_AUDIO_ROUTING); turning it off returns to the previous Shizuku/ROOT choice */
    fun setPrivMode(on: Boolean) {
        val inj = com.taocrypt.micmask.inject.MicInjector
        if (inj.liveOn || _state.value.liveOn) { toast(tr("请先关闭变声，再切换模式")); return }
        if (on == inj.privMode) return
        if (on && !inj.privGranted(ctx)) { toast(tr("系统权限不可用：请确认已刷入 MicMask 系统权限模块并重启手机")); return }
        inj.resetBackend()
        inj.privMode = on
        if (on) inj.forceNormal = false
        prefs.edit().putBoolean("priv_mode", on).apply { if (on) putBoolean("force_normal", false) }.apply()
        _state.value = _state.value.copy(privMode = on, forceNormal = inj.forceNormal)
        L.i("UI system permission mode → ${if (on) "on" else "off"}")
        if (!on && !inj.forceNormal && !inj.shizukuPermitted()) requestShizuku() else refreshInjectState()
    }

    /** alpha.10: "Shizuku isn't installed" dialog */
    val shizukuMissing = androidx.compose.runtime.mutableStateOf(false)
    /** Whether the official Shizuku package is installed (declared in <queries> of the manifest); only used to tell "not installed" from "not started" when it isn't running; with a third-party version / Sui running this isn't reached */
    private fun shizukuInstalled(): Boolean = runCatching {
        ctx.packageManager.getPackageInfo(com.taocrypt.micmask.inject.ShizukuCompatGate.OFFICIAL_PKG, 0); true
    }.getOrDefault(false)

    fun requestShizuku() {
        if (com.taocrypt.micmask.inject.MicInjector.rootMode) {
            com.taocrypt.micmask.inject.MicInjector.requestShizuku { ok ->
                if (!ok) toast(tr("没有获取到 Root 权限，请在 Magisk / KernelSU / APatch 里允许 MicMask"))
                android.os.Handler(android.os.Looper.getMainLooper()).post { refreshInjectState() }
            }
            return
        }
        if (!com.taocrypt.micmask.inject.MicInjector.shizukuRunning()) {
            // alpha.10 (user, 12-15 16:57): if Shizuku isn't installed show a dialog with a button to the resources page; if it is installed but not started, ask to start the service as before
            if (!shizukuInstalled()) { L.i("Shizuku permission: no Shizuku found on this phone, the dialog leads to the Links page"); shizukuMissing.value = true }
            else toast(tr("Shizuku 没有运行，请先打开 Shizuku 并启动服务"))
            refreshInjectState(); return
        }
        com.taocrypt.micmask.inject.MicInjector.requestShizuku(ctx) { ok ->
            L.i("Shizuku authorization result: $ok")
            if (!ok) toast(tr("Shizuku 授权被拒绝"))
            android.os.Handler(android.os.Looper.getMainLooper()).post { refreshInjectState() }
        }
        refreshInjectState()
    }

    fun setQqInjectMode(v: Boolean) {
        prefs.edit().putBoolean("qqInjectMode", v).apply()
        VoiceSender.applyRoute(
            if (v) VoiceSender.Route.INJECT
            else if (_state.value.qqHeadsetMode) VoiceSender.Route.HEADSET
            else VoiceSender.Route.SPEAKER
        )
        _state.value = _state.value.copy(qqInjectMode = v)
        if (v && !com.taocrypt.micmask.inject.MicInjector.shizukuGranted()) requestShizuku()
        refreshInjectState()
    }

    fun setQqInjectTarget(pkg: String) {
        val p = pkg.trim()
        prefs.edit().putString("qqInjectTarget", p).apply()
        VoiceSender.injectTarget = p
        _state.value = _state.value.copy(qqInjectTarget = p)
        refreshInjectState()
    }

    /** Switch "headset as virtual mic" / "phone speaker" */
    fun setQqHeadsetMode(v: Boolean) {
        if (!_state.value.qqInjectMode)
            VoiceSender.applyRoute(if (v) VoiceSender.Route.HEADSET else VoiceSender.Route.SPEAKER)
        prefs.edit().putBoolean("qqHeadsetMode", v).apply()
        _state.value = _state.value.copy(qqHeadsetMode = v)
        refreshHeadsetState()
        L.i("QQ relay route = ${if (v) "headset" else "speaker"}, headset=${VoiceSender.hasHeadset(ctx)}")
    }

    /**
     * **One tap, one playback** (the main entry, also the floating ball's behavior).
     *
     * Does not depend on the accessibility service. The user just taps once before pressing and holding to talk in the foreground QQ.
     */
    fun playPendingNow() {
        VoiceSender.playNow(ctx)
        _state.value = _state.value.copy(
            qqPlaying = VoiceSender.isPlaying,
            qqHeadsetOn = VoiceSender.hasHeadset(ctx),
            qqBlockedByHeadset = VoiceSender.lastBlockedByHeadset,
        )
        // The output device name is resolved asynchronously by VoiceSender; sync once more after 800 ms (usually resolved by then)
        getApplication<Application>().let { app ->
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                _state.value = _state.value.copy(qqLastOutput = VoiceSender.lastOutputName)
            }, 800)
        }
    }

    /**
     * Looping playback used for **automatic** accessibility triggers (stops automatically after `QQ_LOOP_SEC` seconds).
     *
     * ⚠️ Manual actions must not go through here, use [playPendingNow] (one tap, one playback).
     * It is kept because on an automatic trigger the user has not switched to QQ yet and needs the sound to last a while.
     */
    fun startQqLoop() {
        VoiceSender.playLoop(ctx, QQ_LOOP_SEC)
        _state.value = _state.value.copy(
            qqPlaying = VoiceSender.isPlaying,
            qqLastOutput = VoiceSender.lastOutputName,
            qqHeadsetOn = VoiceSender.hasHeadset(ctx),
            qqHeadsetName = VoiceSender.headsetName(ctx),
        )
    }

    fun stopQqLoop() {
        VoiceSender.stop()
        _state.value = _state.value.copy(qqPlaying = false)
    }

    /** Whether the floating window permission has been granted */
    fun canFloat(): Boolean = FloatingPlayService.canDraw(ctx)

    /** Open the system "Display over other apps" authorization page */
    fun requestFloatPermission() {
        runCatching {
            ctx.startActivity(
                android.content.Intent(
                    android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    android.net.Uri.parse("package:" + ctx.packageName),
                ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }.onFailure { L.w("Opening the floating window authorization page failed: ${it.message}") }
    }

    /**
     * Toggle the floating mini window.
     *
     * Without permission, do not force-start it (the system rejects silently and the user sees no feedback),
     * instead push the authorization page up directly.
     */
    fun setFloating(on: Boolean) {
        if (on && !canFloat()) {
            _state.value = _state.value.copy(toast = tr("请先授予「显示在其他应用上层」权限"))
            requestFloatPermission()
            return
        }
        FloatingPlayService.toggle(ctx, on)
        _state.value = _state.value.copy(qqFloating = on)
        L.i("Floating mini window = $on")
    }

    /** Refresh on returning from the authorization page (called from onResume) */
    fun refreshFloatingState() {
        _state.value = _state.value.copy(
            qqFloating = FloatingPlayService.running,
            qqPendingName = VoiceSender.pendingFile?.name,
        )
    }
    // ------------------------------------------------ Common voices (LFU favorites)

    /** Re-read the favorites list (up to 10, the most used first) */
    fun refreshLibrary() {
        _state.value = _state.value.copy(tts = _state.value.tts.copy(library = TtsLibrary.list(ctx)))
    }

    /**
     * Mark "used once": called on preview and on setting as pending.
     *
     * This is the source of the LFU count: on eviction the smallest count goes first, so frequently used ones are not cleared.
     */
    fun touchLibrary(e: TtsLibrary.Entry) {
        TtsLibrary.touch(ctx, e)
        refreshLibrary()
    }

    /** Set one favorite as "pending"; it is what the floating ball / settings page plays */
    fun useLibraryAsPending(e: TtsLibrary.Entry) {
        touchLibrary(e)
        armQqPending(e.file)
        _state.value = _state.value.copy(toast = tr("已设为待发送：{0}", e.preview))
    }

    fun deleteLibrary(e: TtsLibrary.Entry) {
        TtsLibrary.remove(ctx, e)
        // when the deleted one happens to be the pending one, unbind it too, so that a file that no longer exists is not played
        if (VoiceSender.pendingFile?.absolutePath == e.file.absolutePath) {
            VoiceSender.clear()
            _state.value = _state.value.copy(qqPendingName = null)
        }
        refreshLibrary()
    }

    fun clearToast() { _state.value = _state.value.copy(toast = null) }
    fun clearError() { _state.value = _state.value.copy(error = null) }

    // ---------------------------------------------------------------- Recording

    /** Whether RECORD_AUDIO has been granted (the UI layer uses it to decide whether to ask for the permission first or start recording directly) */
    fun hasMicPermission(): Boolean =
        ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    fun recFormat() = RecFormat.load(prefs)
    fun setRecFormat(f: RecFormat) { f.save(prefs); L.i("UI recording quality → $f") }

    fun startRecording() {
        val s = _state.value
        if (s.recording) return
        if (!hasMicPermission()) {
            _state.value = s.copy(error = tr("需要麦克风权限才能录音"))
            return
        }
        val err = recorder.start(recFormat())
        if (err != null) _state.value = _state.value.copy(error = err)
    }

    /**
     * Stop recording. What was recorded **both** becomes the voice changing input and the default synthesis reference audio —
     * the user records their voice once, and both pages can use it directly.
     */
    fun stopRecording() {
        val s = _state.value
        if (!s.recording) return
        val r = recorder.stop()
        if (r == null) {
            _state.value = s.copy(toast = tr("录音太短（不足 0.3 秒），已丢弃"))
            return
        }
        pending16k = r.samples16k
        pendingSrc = null
        val desc = buildString {
            append(tr("录音 %.1f 秒 · %d Hz · 已重采样到 16 kHz").format(r.seconds, r.originRate))
            if (r.clipped) append(tr(" · 峰值偏大，可能削波"))
            if (r.tooQuiet) append(tr(" · 几乎没有声音"))
        }
        L.i("Recording → voice changing input: ${r.file.absolutePath}")
        _state.value = s.copy(
            recording = false,
            recFile = r.file,
            recSeconds = r.seconds,
            recCount = s.recCount + 1,
            srcName = r.file.name,
            srcInfo = desc,
            resultFile = null, fileVcStarted = false,
            error = null,
            toast = when {
                r.tooQuiet -> tr("录到的几乎都是底噪，请检查麦克风后重录")
                r.clipped -> tr("录音完成，但音量偏大，建议离麦克风远一点")
                else -> tr("录音完成，已作为变声输入")
            },
            tts = s.tts.copy(ttsRefFile = s.ttsRefFile ?: r.file, ttsRefName = s.ttsRefName ?: r.file.name,))
    }

    fun cancelRecording() {
        recorder.cancel()
        _state.value = _state.value.copy(recording = false, recElapsedMs = 0L, recLevel = 0f)
    }

    /** Set a previously recorded playback material as the voice changing input (does not go through the recorder, reads the wav directly) */
    fun useRecordingAsInput(f: File) {
        _state.value = _state.value.copy(busy = true, stage = tr("读取录音"), progress = 0.05f, error = null)
        viewModelScope.launch(Dispatchers.Default) {
            try {
                val raw = Wav.read(f)
                val mono16k = if (raw.sampleRate == AudioIo.TARGET_SR) raw.samples
                else micmask.core.Resampler.convert(raw.samples, raw.sampleRate, AudioIo.TARGET_SR)
                AudioIo.preprocess16k(mono16k)
                pending16k = mono16k
                pendingSrc = null
                _state.value = _state.value.copy(
                    busy = false,
                    srcName = f.name,
                    srcInfo = tr("录音文件 · %.1f 秒 · %d Hz").format(
                        raw.samples.size.toFloat() / raw.sampleRate, raw.sampleRate
                    ),
                    resultFile = null, fileVcStarted = false,
                )
            } catch (t: Throwable) {
                L.e("Reading the recording failed", t)
                _state.value = _state.value.copy(busy = false, error = tr("读取录音失败：{0}", t.message))
            }
        }
    }

    fun listRecordings(): List<File> = AudioIo.listWavs(ctx, "recordings")

    /** Import audio into the recording history through the file picker (decoded into a 16k wav saved to recordings/) */
    fun importRecordings(uris: List<Uri>) {
        if (uris.isEmpty()) return
        _state.value = _state.value.copy(busy = true, stage = tr("导入音频"), progress = 0.02f, error = null)
        viewModelScope.launch(Dispatchers.Default) {
            var ok = 0; val fail = mutableListOf<String>()
            uris.forEachIndexed { i, u ->
                val nm = runCatching { AudioIo.displayName(ctx, u) }.getOrDefault("")
                _state.value = _state.value.copy(srcLoading = tr("导入 {0}/{1} · {2}", i + 1, uris.size, nm), progress = i.toFloat() / uris.size)
                runCatching {
                    val d = AudioIo.decodeTo16k(ctx, u)
                    val base = d.sourceName.substringBeforeLast('.').replace(Regex("[\\\\/:*?\"<>|\\s]+"), "_").take(40).ifBlank { "audio" }
                    var name = "imp_$base"; var k = 1
                    while (File(AudioIo.recordingsDir(ctx), "$name.wav").exists()) name = "imp_${base}_${++k}"
                    AudioIo.saveLocalWav(ctx, d.samples, 16000, "recordings", name, normalize = false)
                    ok++
                }.onFailure { L.e("Importing the recording failed $u", it); fail += AudioIo.displayName(ctx, u) }
                _state.value = _state.value.copy(progress = (i + 1f) / uris.size)
            }
            L.i("Import history recordings $ok/${uris.size}")
            _state.value = _state.value.copy(busy = false, srcLoading = null, recCount = listRecordings().size,
                toast = tr("已导入 {0} 条到历史录音", ok) + if (fail.isNotEmpty()) tr("，{0} 条失败：{1}", fail.size, fail.joinToString(", ")) else "")
        }
    }

    /** Delete history recordings (multi-select); when the current recording is deleted, fall back to the newest one */
    fun deleteRecordings(files: Collection<File>): Int {
        val n = files.count { it.delete() }
        val all = AudioIo.listWavs(ctx, "recordings")
        val s = _state.value
        _state.value = s.copy(recCount = all.size,
            recFile = s.recFile?.takeIf { it.exists() },
            tts = s.tts.copy(ttsRefFile = s.ttsRefFile?.takeIf { it.exists() }, ttsRefName = if (s.ttsRefFile?.exists() == false) null else s.ttsRefName),
            toast = tr("已删除 {0} 条录音", n))
        if (_state.value.recFile == null) restoreLastRecording()
        L.i("Delete recordings: $n, ${all.size} left")
        return n
    }

    // ---- Speech mode (liveMode 3): speech → text → synthetic voice, run inside the injection process (speech/SpeechChanger.kt)
    private fun speechPrefs() = com.taocrypt.micmask.speech.SpeechPrefs(prefs.getString("sp_asr", "").orEmpty(), prefs.getString("sp_voice", "").orEmpty(),
        prefs.getString("sp_lang", "").orEmpty(), prefs.getInt("sp_sid", 0), prefs.getFloat("sp_speed", 1f), prefs.getFloat("sp_pause", 0.6f),
        prefs.getBoolean("sp_fillers", false), prefs.getString("sp_replace", "").orEmpty(), prefs.getBoolean("sp_fresh", false), prefs.getBoolean("sp_numbers", false), prefs.getString("sp_into", "").orEmpty())
    fun speechRefresh() {
        _state.value = _state.value.copy(speechModels = com.taocrypt.micmask.speech.SpeechModels.list(ctx), speechCfg = speechPrefs(), mt = com.taocrypt.micmask.speech.MtModels.installed(ctx))
    }
    fun speechImport(tree: Uri) {
        _state.value = _state.value.copy(speechBusy = true)
        viewModelScope.launch(Dispatchers.IO) {
            val msg = runCatching { com.taocrypt.micmask.speech.SpeechModels.import(ctx, tree) }.fold(
                { L.i("Speech model imported: ${it.kind} ${it.name}"); tr("已导入：{0}", it.name) },
                { L.w("Speech model import failed: ${it.message}"); tr("导入失败：{0}", it.message) })
            _state.value = _state.value.copy(speechBusy = false, toast = msg)
            speechRefresh()
        }
    }
    fun speechDelete(m: com.taocrypt.micmask.speech.SpeechModel) {
        if (_state.value.liveOn && _state.value.liveMode == 3) { toast(tr("请先停止语音转写变声")); return }
        com.taocrypt.micmask.speech.SpeechModels.delete(ctx, m)
        L.i("Speech model deleted: ${m.kind} ${m.name}")
        speechRefresh()
    }
    fun mtImport(file: Uri) {
        _state.value = _state.value.copy(speechBusy = true)
        viewModelScope.launch(Dispatchers.IO) {
            val msg = runCatching { com.taocrypt.micmask.speech.MtModels.import(ctx, file) }.fold(
                { L.i("Translation models imported: $it"); tr("翻译文件已导入") }, { L.w("Translation import failed: ${it.message}"); tr("导入失败：{0}", it.message) })
            _state.value = _state.value.copy(speechBusy = false, toast = msg)
            withContext(Dispatchers.Main) { speechRefresh(); setSpeechCfg(_state.value.speechCfg, mt = true) }
        }
    }
    fun mtDelete() {
        if (_state.value.liveOn && _state.value.liveMode == 3) { toast(tr("请先停止语音转写变声")); return }
        com.taocrypt.micmask.speech.MtModels.delete(ctx); L.i("Translation models deleted"); speechRefresh()
    }
    /** [mt] = the translation models of a running session may have changed */
    fun setSpeechCfg(c: com.taocrypt.micmask.speech.SpeechPrefs, mt: Boolean = c.into != _state.value.speechCfg.into || c.lang != _state.value.speechCfg.lang) {
        val old = _state.value.speechCfg
        prefs.edit().putString("sp_asr", c.asr).putString("sp_voice", c.voice).putString("sp_lang", c.lang).putInt("sp_sid", c.sid)
            .putFloat("sp_speed", c.speed).putFloat("sp_pause", c.pause).putBoolean("sp_fillers", c.fillers).putString("sp_replace", c.replace).putBoolean("sp_fresh", c.fresh).putBoolean("sp_numbers", c.numbers).putString("sp_into", c.into).apply()
        _state.value = _state.value.copy(speechCfg = c)
        if (!(_state.value.liveOn && _state.value.liveMode == 3)) return
        val (ms, json) = com.taocrypt.micmask.speech.SpeechModels.config(_state.value.speechModels, c, bleepList()) ?: return
        // only a different recogniser brings new files; everything else is settings
        viewModelScope.launch(Dispatchers.IO) {
            val files = if (c.asr != old.asr) com.taocrypt.micmask.speech.SpeechModels.filesFor(ctx, ms, c) else if (mt) com.taocrypt.micmask.speech.SpeechModels.mtFiles(ctx, ms, c) else emptyList()
            com.taocrypt.micmask.inject.MicInjector.sendSpeech(ctx, files, json)?.let { L.w("Speech mode: updating the injection process failed: $it") }
        }
    }
    fun speechSay(text: String) { if (text.isNotBlank()) Thread { com.taocrypt.micmask.inject.MicInjector.speechSay(text) }.start() }
    /** Speech mode start: models and config reach the injection process before the session, so the real mic is never passed on */
    private fun speechThenStart(start: () -> Unit) {
        val c = com.taocrypt.micmask.speech.SpeechModels.config(com.taocrypt.micmask.speech.SpeechModels.list(ctx), speechPrefs(), bleepList())
        if (c == null) {
            _state.value = _state.value.copy(liveOn = false, liveMsg = tr("先导入一个 Whisper 识别模型和至少一个语音"))
            LiveService.stop(ctx); return
        }
        _state.value = _state.value.copy(liveMsg = tr("把语音模型交给注入服务…"), speechLines = emptyList(), speechState = "")
        viewModelScope.launch(Dispatchers.IO) {
            val e = runCatching { com.taocrypt.micmask.inject.MicInjector.sendSpeech(ctx, com.taocrypt.micmask.speech.SpeechModels.filesFor(ctx, c.first, speechPrefs()), c.second) }
                .getOrElse { it.message ?: it.javaClass.simpleName }
            withContext(Dispatchers.Main) {
                when {
                    !_state.value.liveOn -> L.i("Speech mode: stopped while handing over the models")   // the injection process drops the pending config at the next start / stop
                    e != null -> { L.w("Speech mode: handing over the models failed: $e"); _state.value = _state.value.copy(liveOn = false, liveMsg = tr("启动失败：{0}", e)); LiveService.stop(ctx) }
                    else -> start()
                }
            }
        }
    }

    /**
     * Privacy wipe (Settings): everything holding the user's real voice or voiceprint — recordings, clips, outputs, TTS reference
     * and results, voiceprints (also the injection process's copy), logs, crash reports and the cache. Models, settings, presets and
     * TTS favourites stay; so do copies already saved to Music/MicMask.
     */
    fun wipeVoiceData() {
        val s = _state.value
        if (s.liveOn || s.recording || s.busy || s.clipBusy || s.ttsBusy) {
            _state.value = s.copy(toast = tr("请先停止变声、录音和正在进行的处理")); return
        }
        val prints = listOf(Voiceprint.file(ctx), AlkoveStore.printFile(ctx)).count { it.exists() }
        vpDelete(); focusDelete()   // main thread, like the voiceprint card; they also tell a running injection process
        pickContact(null); saveContacts(emptyList(), null)   // a contact's voice also sits in the page's own settings
        viewModelScope.launch(Dispatchers.IO) {
            val ext = ctx.getExternalFilesDir(null) ?: ctx.filesDir
            var n = prints + listOf("clips", "output", "tts_ref", "tts").sumOf { deleteContents(File(ext, it)) } +
                deleteContents(CrashGuard.dir(ctx)) + deleteContents(ctx.cacheDir) + L.wipe() +
                (if (com.taocrypt.micmask.backup.BackupManager.undoFile(ctx).delete()) 1 else 0)
            n += deleteRecordings(AudioIo.listWavs(ctx, "recordings")) + deleteContents(File(ext, "recordings"))   // last: refreshes the recording / TTS reference state
            val shellOk = com.taocrypt.micmask.inject.MicInjector.wipeShellTraces(ctx)
            clipAlone = null
            _state.value = _state.value.copy(clipFile = null, clipAnon = null, resultFile = null, resultDisplay = null, tts = _state.value.tts.copy(ttsResultFile = null), speechLines = emptyList(),
                toast = if (shellOk) tr("已清除 {0} 个文件", n) else tr("已清除 {0} 个文件（注入进程的日志没删：没有 Shizuku / Root 授权）", n))
            L.i("Privacy wipe: $n files, injection process files ${if (shellOk) "removed" else "not reachable"}")
        }
    }

    private fun restoreLastRecording() {
        val all = AudioIo.listWavs(ctx, "recordings")
        val latest = all.firstOrNull() ?: return
        _state.value = _state.value.copy(
            recFile = latest,
            recCount = all.size,
            recSeconds = try {
                val d = Wav.read(latest)
                d.samples.size.toFloat() / d.sampleRate
            } catch (_: Throwable) {
                0f
            },
            tts = _state.value.tts.copy(ttsRefFile = _state.value.ttsRefFile ?: latest, ttsRefName = _state.value.ttsRefName ?: latest.name,))
    }

    // ---------------------------------------------------------------- Synthesis (GPT-SoVITS)

    fun refreshTtsModels() {
        // On the first call, unpack the text front end packed in the APK (symbols/syl/charmap/poly/phrases/p2s/
        // bert_vocab) and the 4 reference feature .refbin files into the working directory. Missing tables → G2P is all UNK;
        // missing refbin → the emotion list is empty and synthesis is unavailable.
        val unpacked = TtsAssetStore.unpackTextAssets(ctx)
        if (unpacked > 0) L.i("First unpack of TTS text resources: $unpacked files")

        val st = TtsAssetStore.status(ctx)
        val refs = TtsAssetStore.refsReady(ctx)
        _state.value = _state.value.copy(
            tts = _state.value.tts.copy(ttsDir = TtsAssetStore.dir(ctx).absolutePath, ttsModelItems = st.items, ttsReady = st.ready && refs.isNotEmpty(), ttsMissing = st.missing, ttsRefsReady = refs, ttsEmotion = _state.value.ttsEmotion.let { e ->
                if (e in refs) e else (refs.firstOrNull() ?: "calm")
            },))
        val assetsOk = TtsAssetStore.assetsReady(ctx)
        L.i("refreshTtsModels ready=${st.ready} assets=$assetsOk refs=$refs " +
            "missing=${st.missing} total model ${"%.1f".format(st.totalMb)} MB")
    }

    fun setTtsEmotion(emo: String) {
        if (emo !in RefFeatureStore.EMOTIONS) return
        L.i("TTS emotion switch -> $emo (${RefFeatureStore.LABELS[emo]})")
        _state.value = _state.value.copy(tts = _state.value.tts.copy(ttsEmotion = emo))
    }

    fun setTtsText(v: String) { _state.value = _state.value.copy(tts = _state.value.tts.copy(ttsText = v)) }
    fun setTtsRefText(v: String) { _state.value = _state.value.copy(tts = _state.value.tts.copy(ttsRefText = v)) }

    fun setTtsLang(v: String) {
        prefs.edit().putString("ttsLang", v).apply()
        _state.value = _state.value.copy(tts = _state.value.tts.copy(ttsLang = v))
    }

    fun setTtsSpeed(v: Float) {
        prefs.edit().putFloat("ttsSpeed", v).apply()
        _state.value = _state.value.copy(tts = _state.value.tts.copy(ttsSpeed = v))
    }

    fun setTtsTemperature(v: Float) {
        prefs.edit().putFloat("ttsTemperature", v).apply()
        _state.value = _state.value.copy(tts = _state.value.tts.copy(ttsTemperature = v))
    }

    fun setTtsTopK(v: Int) {
        prefs.edit().putInt("ttsTopK", v).apply()
        _state.value = _state.value.copy(tts = _state.value.tts.copy(ttsTopK = v))
    }

    fun setTtsTopP(v: Float) {
        prefs.edit().putFloat("ttsTopP", v).apply()
        _state.value = _state.value.copy(tts = _state.value.tts.copy(ttsTopP = v))
    }

    fun setTtsRepetition(v: Float) {
        prefs.edit().putFloat("ttsRepetition", v).apply()
        _state.value = _state.value.copy(tts = _state.value.tts.copy(ttsRepetition = v))
    }

    /** Text to speech: reset speed and advanced sampling parameters to defaults (tone untouched) */
    fun resetTtsParams() {
        prefs.edit().remove("ttsSpeed").remove("ttsTemperature").remove("ttsTopK").remove("ttsTopP").remove("ttsRepetition").apply()
        _state.value = _state.value.copy(tts = _state.value.tts.copy(ttsSpeed = 1.0f, ttsTemperature = 1.0f, ttsTopK = 15, ttsTopP = 1.0f, ttsRepetition = 1.35f))
    }

    /** Use the newest one in the recording directory as the reference audio */
    fun useLatestRecordingAsRef() {
        val f = listRecordings().firstOrNull()
        if (f == null) {
            _state.value = _state.value.copy(error = tr("还没有录过音，先去变声页录一段"))
            return
        }
        _state.value = _state.value.copy(tts = _state.value.tts.copy(ttsRefFile = f, ttsRefName = f.name), toast = tr("参考音频已设为 {0}", f.name))
    }

    /** Pick a file as the reference audio (copied into the tts_ref directory, sample rate unified to 16k) */
    fun importTtsRef(uri: Uri) {
        _state.value = _state.value.copy(tts = _state.value.tts.copy(ttsBusy = true, ttsStage = tr("准备参考音频"), ttsProgress = 0.1f), error = null)
        viewModelScope.launch(Dispatchers.Default) {
            try {
                val d = AudioIo.decodeTo16k(ctx, uri)
                val name = "ref_" + SimpleDateFormat("MMdd_HHmmss", Locale.US).format(Date())
                val f = AudioIo.saveLocalWav(ctx, d.samples, AudioIo.TARGET_SR, "tts_ref", name, normalize = false)
                _state.value = _state.value.copy(
                    tts = _state.value.tts.copy(ttsBusy = false, ttsStage = "", ttsProgress = 0f, ttsRefFile = f, ttsRefName = f.name),
                    toast = tr("参考音频已导入（%.1f 秒）").format(d.samples.size / 16000f),
                )
            } catch (t: Throwable) {
                L.e("Importing the reference audio failed", t)
                _state.value = _state.value.copy(tts = _state.value.tts.copy(ttsBusy = false, ttsStage = ""), error = tr("导入参考音频失败：{0}", t.message))
            }
        }
    }

    /**
     * Synthesize speech: up-front validation → run TtsEngine in the background → save the result → load it as "pending".
     *
     * The validation order is deliberately placed before starting the coroutine, because these three cases are the ones users hit most easily:
     * ① no text entered ② model not in place ③ reference features not placed.
     * Showing a prompt directly is much easier to troubleshoot than throwing an exception after the coroutine.
     *
     * ⚠️ The AR loop takes tens of seconds to two minutes on a real device, so **a progress callback is required** (see runSynthesis's
     * onStep). Early versions had no callback, the progress bar stayed stuck at 30%, and what users reported was "freeze/crash".
     */
    fun synthesizeTts() {
        val s = _state.value
        if (s.ttsBusy) return

        if (s.ttsText.isBlank()) {
            _state.value = s.copy(error = tr("请先输入要合成的文本"))
            return
        }
        if (s.ttsMissing.isNotEmpty()) {
            _state.value = s.copy(
                error = tr("合成模型未就位，缺少：") + s.ttsMissing.joinToString(", ") +
                    tr("\n放到 {0}", s.ttsDir)
            )
            return
        }
        if (s.ttsRefsReady.isEmpty()) {
            _state.value = s.copy(
                error = tr("还没有参考特征。把 ref_*.refbin 放到 {0}/ref/ 后重试", s.ttsDir)
            )
            return
        }

        val emo = s.ttsEmotion
        val text = s.ttsText.trim()
        _state.value = s.copy(
            tts = s.tts.copy(ttsBusy = true, ttsLog = "", ttsResultFile = null, ttsStage = tr("加载引擎…"), ttsProgress = 0f, ttsArSteps = 0, ttsMsPerStep = 0.0, ttsRms = 0f,), error = null)

        viewModelScope.launch {
            try {
                val out = withContext(Dispatchers.Default) { runSynthesis(text, emo) }
                val (file, info) = out
                // On synthesis success load it as "pending"; it plays out loud automatically while QQ is recording
                armQqPending(file)
                // Also add it to the "common voices" favorites: one synthesis takes tens of seconds, and without keeping it it would have to be rerun
                TtsLibrary.add(ctx, file, text, emo)
                refreshLibrary()
                _state.value = _state.value.copy(
                    tts = _state.value.tts.copy(ttsBusy = false, ttsResultFile = file, ttsResultSeconds = info.seconds, ttsElapsedMs = info.totalMs, ttsStage = tr("完成"), ttsProgress = 1f, ttsLog = info.log, ttsArSteps = info.steps, ttsMsPerStep = info.msPerStep, ttsRms = info.rms), toast = tr("合成完成（%s）").format(
                        RefFeatureStore.LABELS[emo]?.let { tr(it) } ?: emo),
                )
            } catch (t: Throwable) {
                L.e("Synthesis failed", t)
                // Include the exception class name: an empty G2P, an ONNX shape mismatch and OOM are hard to tell apart from the message
                val kind = t.javaClass.simpleName
                _state.value = _state.value.copy(
                    tts = _state.value.tts.copy(ttsBusy = false, ttsStage = tr("失败")),
                    error = tr("合成失败（{0}）：{1}", kind, t.message ?: tr("无详细信息")),
                )
            }
        }
    }

    private class SynthInfo(
        val seconds: Float, val totalMs: Long, val steps: Int,
        val msPerStep: Double, val rms: Float, val log: String,
    )

    /** The real synthesis flow (background thread): G2P -> BERT -> encoder -> AR -> vits */
    private fun runSynthesis(text: String, emo: String): Pair<File, SynthInfo> {
        val t0 = System.currentTimeMillis()
        val sb = StringBuilder()

        // The engine is loaded on demand (615 MB model, we do not want to slow down startup)
        var e = ttsEngine
        if (e == null || !e.loaded) {
            runCatching { e?.close() }
            val ne = TtsEngine(TtsAssetStore.dir(ctx), TtsAssetStore.dir(ctx))
            val info = ne.load(threads = 4)
            sb.append(tr("引擎加载：")).append(info).append('\n')
            L.i("TtsEngine $info")
            if (!ne.loaded) {
                ne.close()
                error(tr("TTS 引擎加载失败：{0}", info))
            }
            ttsEngine = ne
            e = ne
        }
        _state.value = _state.value.copy(tts = _state.value.tts.copy(ttsStage = tr("读取参考特征…"), ttsProgress = 0.1f))

        val ref = RefFeatureStore.load(ctx, emo)
            ?: error(tr("读取参考特征失败：ref_{0}.refbin", emo))
        val refText = RefFeatureStore.REF_TEXTS[emo] ?: ""

        _state.value = _state.value.copy(
            tts = _state.value.tts.copy(ttsStage = tr("推理中（AR 循环）…"), ttsProgress = 0.3f))

        // ⚠️ onStep must be passed: the AR loop takes tens of seconds to two minutes on a real device,
        // without a callback the progress bar stays on one value, and what the user sees is "tapped and nothing happens",
        // which is easily taken for "freeze / synthesis failed / crash".
        val tAr = System.currentTimeMillis()
        val (audio, tm) = e!!.synthesize(
            text = text,
            refText = refText,
            ref = ref.feat,
            temperature = _state.value.ttsTemperature,
            topK = _state.value.ttsTopK,
            topP = _state.value.ttsTopP,
            repetition = _state.value.ttsRepetition,
            minSteps = 45,
            onStep = { step ->
                // The AR length is unknown, so use "steps run so far" as progressive progress (advancing at most to 90%)
                val p = (0.3f + 0.6f * (1f - kotlin.math.exp(-step / 60f))).coerceAtMost(0.9f)
                // Log one line every 10 steps: when the UI progress bar cannot be seen, logcat can still confirm it is "alive and running"
                if (step % 10 == 0) {
                    L.i("tts> AR step %d, %.1f s elapsed".format(step, (System.currentTimeMillis() - tAr) / 1000f))
                }
                _state.value = _state.value.copy(
                    tts = _state.value.tts.copy(ttsStage = tr("推理中（AR 第 %d 步，%.0f 秒）…").format(
                        step, (System.currentTimeMillis() - tAr) / 1000f), ttsProgress = p, ttsArSteps = step,))
            },
        )

        sb.append("G2P %d ms\n".format(tm.g2pMs))
        sb.append("BERT %d ms\n".format(tm.bertMs))
        sb.append("encoder %d ms\n".format(tm.encoderMs))
        sb.append("prefill %d ms\n".format(tm.prefillMs))
        sb.append(tr("AR %d 步 %.1f ms/帧 共 %d ms\n").format(
            tm.arSteps, tm.msPerStep(), tm.arMs))
        sb.append("vits %d ms\n".format(tm.vitsMs))
        sb.append(tr("合计 %d ms\n").format(tm.totalMs))

        // normalize to prevent clipping, then save to disk
        var peak = 0f
        for (v in audio) if (abs(v) > peak) peak = abs(v)
        val gain = if (peak > 0.999f) 0.999f / peak else 1f
        var sq = 0.0
        for (i in audio.indices) {
            audio[i] *= gain
            sq += audio[i].toDouble() * audio[i]
        }
        val rms = Math.sqrt(sq / audio.size).toFloat()
        sb.append(tr("峰值 %.4f 增益 %.3f rms %.5f\n").format(peak, gain, rms))

        if (peak > 0.999f) {
            L.w("Synthesis clipping (peak %.4f), normalized by %.3f".format(peak, gain))
        }

        val stamp = SimpleDateFormat("MMdd_HHmmss", Locale.US).format(Date())
        // saveLocalWav normalizes once more internally (preprocess16k),
        // so normalize=false is passed here to control the gain ourselves, otherwise a second scaling would mask the real rms.
        val f = AudioIo.saveLocalWav(
            ctx, audio, TtsEngine.SAMPLE_RATE, "tts", "tts_${emo}_$stamp",
            normalize = false,
        )
        sb.append(tr("输出 ")).append(f.absolutePath).append('\n')

        val totalMs = System.currentTimeMillis() - t0
        sb.append(tr("墙钟 %d ms").format(totalMs))

        return f to SynthInfo(
            seconds = audio.size.toFloat() / TtsEngine.SAMPLE_RATE,
            totalMs = totalMs, steps = tm.arSteps, msPerStep = tm.msPerStep(),
            rms = rms, log = sb.toString(),
        )
    }

    /** Cancel loading: close the file voice changing engine to free memory (not allowed during conversion) */
    fun unloadEngine() {
        if (_state.value.busy || _state.value.loadingEngine) { _state.value = _state.value.copy(toast = tr("正在转换，完成后再释放")); return }
        val e = engine ?: run { _state.value = _state.value.copy(engineLoaded = false); return }
        engine = null
        _state.value = _state.value.copy(engineLoaded = false, engineLog = "", toast = tr("已释放模型内存"))
        viewModelScope.launch(Dispatchers.Default) { runCatching { e.close() }.onFailure { L.e("Releasing the model failed", it) }; System.gc() }
        L.i("File voice changing model unloaded")
    }

    fun loadEngine() {
        if (_state.value.loadingEngine) return
        _state.value = _state.value.copy(loadingEngine = true, engineLog = "", error = null)
        viewModelScope.launch(Dispatchers.Default) {
            try {
                ModelStore.ensureExtractedFromAssets(ctx)
                val e = engine ?: VcEngine(ModelStore.candidateDirs(ctx)).also { engine = it }
                e.load(
                    withIndex = _state.value.useIndex,
                    threads = _state.value.threads,
                    onLog = { line ->
                        _state.value = _state.value.copy(engineLog = _state.value.engineLog + line + "\n")
                    },
                )
                _state.value = _state.value.copy(
                    loadingEngine = false, engineLoaded = true,
                    engineLog = _state.value.engineLog + tr("模型加载完成\n"),
                )
            } catch (t: Throwable) {
                L.e("loadEngine failed", t)
                _state.value = _state.value.copy(
                    loadingEngine = false,
                    error = tr("模型加载失败：{0}", t.message),
                )
            }
        }
    }

    // ---------------------------------------------------------------- Input path

    private val audioExts = setOf("wav", "mp3", "m4a", "aac", "flac", "ogg")

    /** Scan the audio files in the App private directory (external first), sorted by name */
    fun scanImportableAudio(): List<File> {
        val roots = listOfNotNull(ctx.getExternalFilesDir(null), ctx.filesDir)
        return roots.asSequence()
            .flatMap { d -> d.listFiles()?.asSequence() ?: emptySequence() }
            .filter { it.isFile && it.extension.lowercase() in audioExts }
            .sortedBy { it.name }
            .toList()
    }

    /**
     * Import without a file picker: drop a wav/mp3 into the App private directory and load it with one tap.
     * Both emulator / real-device automation use this path.
     */
    fun importFromDir() {
        val found = scanImportableAudio()
        L.i("importFromDir candidates ${found.size}: " + found.joinToString(", ") { it.name })
        val f = found.firstOrNull()
        if (f == null) {
            val hint = ctx.getExternalFilesDir(null)?.absolutePath ?: ctx.filesDir.absolutePath
            _state.value = _state.value.copy(error = tr("App 目录里没找到音频；把 wav/mp3 放到 {0}", hint))
            return
        }
        pickAudio(Uri.fromFile(f))
    }

    /**
     * Files coming in via share / open-with (round10: the share menu is merged into a single "Import to MicMask", and the App triages by suffix):
     *  .mim3 → import effect pack; model files (zip / pth / onnx / index / bin) → model import;
     *  plain audio (mp3 / wav / m4a / ogg / flac etc., or MIME starting with audio/) → a dialog to choose "file voice changing / import local audio / add to effect pack"; anything else prompts that it cannot be recognized.
     * toSfx: entry flag of the old .SfxImport alias (removed), kept for compatibility: when true audio is added to the effect pack directly without asking.
     * Returns the page to open ("@sfx" = effects page, "file" = file voice changing), null = no navigation (including waiting for the user to choose in the dialog)
     */
    fun handleShared(uris: List<Uri>, toSfx: Boolean = false): String? {
        fun nameOf(u: Uri) = (runCatching { AudioIo.displayName(ctx, u) }.getOrNull() ?: u.lastPathSegment ?: "").lowercase()
        val names = uris.associateWith { nameOf(it) }
        fun ext(u: Uri) = names[u]!!.substringAfterLast('.', "").substringBefore('?')
        // test12: preset package → import preset (.mvscp since test13, old .mkx still accepted); .mkxs → skin; .kx / .kxrack → kX rack
        val mkx = uris.filter { PresetMkx.isPackageExt(ext(it)) }
        val skins = uris.filter { ext(it) == "mkxs" }
        val racks = uris.filter { ext(it) == "kx" || ext(it) == "kxrack" }
        // test19: .mmcs = mixer skin (.mkxs is still the kX skin)
        val cskins = uris.filter { ext(it) == "mmcs" }
        val own = (mkx + skins + racks + cskins).toSet()
        mkx.forEach { importPresetFromUri(it) }; skins.forEach { importSkin(it) }; racks.forEach { importKx(it) }
        cskins.forEach { u -> ConsoleSkins.import(ctx, u, names[u]) { err -> _state.value = _state.value.copy(toast = if (err == null) tr("皮肤已导入并启用") else tr("导入皮肤失败：{0}", err)) } }
        if (own.size == uris.size) return null
        val mim3 = (uris - own).filter { ext(it) == "mim3" || SoundBoard.isMim3(ctx, it) }
        val models = (uris - own - mim3.toSet()).filter { ext(it) in SHARE_MODEL_EXT }
        val audio = (uris - own - mim3.toSet() - models.toSet()).filter { u ->
            ext(u) in SHARE_AUDIO_EXT || (ext(u) !in SHARE_KNOWN_OTHER && runCatching { ctx.contentResolver.getType(u) }.getOrNull()?.startsWith("audio/") == true)
        }
        val unknown = uris - own - mim3.toSet() - models.toSet() - audio.toSet()
        L.i("Share import: effect packs ${mim3.size}, models ${models.size}, audio ${audio.size}, unrecognized ${unknown.size} (${names.values.joinToString().take(200)})")
        if (unknown.isNotEmpty()) toast(tr("无法识别：{0}。支持 .mim3 音效包、模型文件（zip / pth / onnx / index）和常见音频（mp3 / wav / m4a / ogg / flac 等）",
            unknown.joinToString(", ") { names[it]!!.ifEmpty { it.lastPathSegment ?: "?" } }.take(120)))
        var route: String? = null
        if (mim3.isNotEmpty()) { setSfxTab(0); importSounds(mim3, fx = true); route = "@sfx" }
        if (models.isNotEmpty()) importModelFiles(models)
        if (audio.isNotEmpty()) {
            if (toSfx) { setSfxTab(0); importToGroup(audio, tr("我的音效")); return "@sfx" }
            _state.value = _state.value.copy(shareAudioAsk = audio)
            return null
        }
        return route
    }

    /** round10: plain audio shared in, the user chose its destination in the dialog. toFile=true → file voice changing (only the first one is taken), false → add to the effect pack "My effects"; returns the page to open */
    fun shareAudioChoose(toFile: Boolean?): String? {
        val audio = _state.value.shareAudioAsk
        _state.value = _state.value.copy(shareAudioAsk = emptyList())
        if (audio.isEmpty() || toFile == null) { if (audio.isNotEmpty()) L.i("Shared audio: cancelled by the user"); return null }
        L.i("Shared audio ${audio.size} item(s) → ${if (toFile) "file voice changing" else "add to effect pack"}")
        if (!toFile) { setSfxTab(0); importToGroup(audio, tr("我的音效")); return "@sfx" }
        if (_state.value.busy) { _state.value = _state.value.copy(toast = tr("正在转换，完成后再分享音频过来")); return null }
        pickAudio(audio.first())
        if (audio.size > 1) _state.value = _state.value.copy(toast = tr("一次只能变声一段，已打开第一个"))
        return "file"
    }

    /** Plain audio shared in → import into "Local audio" (2.1.1-alpha.27): copied to the private directory and then decoded, the name is taken from the file name; returns the page to open */
    fun shareAudioToLocal(): String? {
        val audio = _state.value.shareAudioAsk
        _state.value = _state.value.copy(shareAudioAsk = emptyList())
        if (audio.isEmpty()) return null
        if (_state.value.sfxBusy.isNotEmpty()) { _state.value = _state.value.copy(toast = tr("正在导入，完成后再分享过来")); return null }
        L.i("Shared audio ${audio.size} item(s) → local audio")
        setSfxTab(1)
        viewModelScope.launch {
            var ok = 0; val fails = ArrayList<String>()
            audio.forEachIndexed { i, u ->
                _state.value = _state.value.copy(sfxBusy = tr("正在导入 {0}/{1}…", i + 1, audio.size))
                kotlinx.coroutines.withContext(Dispatchers.IO) { runCatching { SoundBoard.importShared(ctx, u, SoundBoard.PACK_LOCAL) } }
                    .onSuccess { ok++ }.onFailure { L.e("Importing shared audio as local audio failed", it); fails += it.message ?: it.javaClass.simpleName }
            }
            _state.value = _state.value.copy(sfxBusy = "", sounds = SoundBoard.list(ctx),
                toast = if (ok == 0) tr("导入失败：{0}", fails.firstOrNull() ?: tr("未知错误"))
                        else tr("已导入 {0} 个到本地音频", ok) + if (fails.isNotEmpty()) tr("，{0} 个失败：{1}", fails.size, fails.first()) else "")
        }
        return "@sfx"
    }

    /** QQ / WeChat voice is SILK encoded (file header #!SILK_V3, WeChat has an extra 0x02 in front), the system decoder does not recognize it */
    private fun isSilk(uri: Uri): Boolean = runCatching {
        ctx.contentResolver.openInputStream(uri)?.use { s ->
            val b = ByteArray(12); val n = s.read(b)
            n > 0 && String(b, 0, n, Charsets.ISO_8859_1).contains("#!SILK")
        } ?: false
    }.getOrDefault(false)

    fun pickAudio(uri: Uri) {
        val nm = runCatching { AudioIo.displayName(ctx, uri) }.getOrNull() ?: uri.lastPathSegment ?: ""
        if (isSilk(uri)) {
            L.w("The selected file is SILK voice (QQ/WeChat), the system cannot decode it: $nm")
            _state.value = _state.value.copy(error = tr("这是 QQ/微信的 SILK 语音，手机系统解不开。请先用 SILK 转换工具转成 mp3/wav 再导入，或直接用录音/实时变声。"))
            return
        }
        _state.value = _state.value.copy(busy = true, stage = tr("解码音频"), progress = 0.02f, error = null, resultFile = null, fileVcStarted = false, srcLoading = nm)
        viewModelScope.launch(Dispatchers.Default) {
            try {
                // Check the duration before decoding: whole-segment conversion memory grows linearly with duration, so overly long ones are blocked directly, without waiting for decoding in vain
                AudioIo.probeDurationSec(ctx, uri)?.let { sec ->
                    if (sec > MAX_FILE_SEC) {
                        L.w("File too long: %.0f s (limit %d s), not decoded".format(sec, MAX_FILE_SEC))
                        _state.value = _state.value.copy(busy = false, srcLoading = null, error = tr("音频太长（{0} 秒），文件变声最长 {1} 秒，先剪短再来", sec.toInt(), MAX_FILE_SEC))
                        return@launch
                    }
                }
                val d = AudioIo.decodeTo16k(ctx, uri)
                pendingSrc = uri
                pending16k = d.samples
                val sec = d.samples.size / 16000f
                L.i("Decoding done ${d.sourceName} original ${d.originRate}Hz -> 16k ${d.samples.size} samples (%.2f s)".format(sec))
                _state.value = _state.value.copy(
                    busy = false, srcLoading = null,
                    srcName = d.sourceName,
                    srcInfo = tr("原始 {0} Hz · %.1f 秒 · 已重采样到 16 kHz", d.originRate).format(sec),
                )
            } catch (t: Throwable) {
                L.e("Audio decoding failed", t)
                _state.value = _state.value.copy(busy = false, srcLoading = null, error = tr("音频解码失败：{0}", t.message))
            }
        }
    }

    /** Use an already decoded 16k audio (for emulator/test injection) */
    fun setPreparedAudio(name: String, samples16k: FloatArray) {
        pending16k = samples16k
        _state.value = _state.value.copy(
            srcName = name,
            srcInfo = tr("已注入 16 kHz 音频 · %.1f 秒").format(samples16k.size / 16000f),
            resultFile = null, fileVcStarted = false, error = null,
        )
    }

    fun convert() {
        val audio = pending16k
        if (audio == null) {
            _state.value = _state.value.copy(error = tr("先选一段音频"))
            return
        }
        if (!_state.value.engineLoaded) {
            _state.value = _state.value.copy(error = tr("模型还没加载，先到「模型」页加载"))
            return
        }
        val s = _state.value
        if (s.busy) return
        _state.value = s.copy(busy = true, stage = tr("准备"), progress = 0f, error = null, resultFile = null, fileVcStarted = true)
        viewModelScope.launch(Dispatchers.Default) {
            try {
                val cfg = RvcConfig(
                    outSampleRate = 40000,
                    pitchShift = s.pitchShift,
                    indexRate = if (s.useIndex) s.indexRate else 0f,
                    protect = s.protect,
                    sid = s.sid,
                    overlapFrames = s.overlap,
                    topK = 8,
                    seed = System.nanoTime(),
                )
                val t0 = System.currentTimeMillis()
                fileCancel = false
                FileVcService.start(ctx, s.srcName ?: "", { fileCancel = true; FileVcService.update(ctx, tr("正在取消…"), -1f) })
                val out = try { convertSegmented(withEar(s) { _state.value = _state.value.copy(stage = tr("屏蔽词")); com.taocrypt.micmask.speech.Bleeper.silence16(audio, it) } ?: audio, cfg) } finally { FileVcService.stop(ctx) }
                val ms = System.currentTimeMillis() - t0
                val stamp = SimpleDateFormat("MMdd_HHmmss", Locale.US).format(Date())
                val base = (s.srcName ?: "audio").substringBeforeLast('.') + "_micmask_$stamp"
                val saved = AudioIo.saveWav(ctx, out, 40000, base, recFormat().bits)
                fileFrom = saved.file to java.lang.ref.WeakReference(audio)
                AudioIo.pruneOutputs(ctx, MAX_RESULTS).let { if (it > 0) L.i("Result history exceeds $MAX_RESULTS entries, deleted the oldest $it (in-App copies)") }
                val srcSec = audio.size / 16000f
                L.i("Done: output ${out.size} samples @40k, file ${saved.file.absolutePath}, took ${ms}ms, RTF=${"%.3f".format(ms / 1000.0 / srcSec)}")
                _state.value = _state.value.copy(
                    busy = false, stage = "", progress = 1f,
                    resultFile = saved.file,
                    resultDisplay = saved.displayPath,
                    resultSeconds = out.size / 40000f,
                    elapsedMs = ms,
                    toast = tr("转换完成（%.2f 秒音频用了 %.1f 秒，RTF=%.2f）").format(
                        srcSec, ms / 1000.0, ms / 1000.0 / srcSec
                    ),
                )
            } catch (t: FileVcCancelled) {
                L.i("File voice changing cancelled")
                _state.value = _state.value.copy(busy = false, stage = "", fileVcStarted = false, toast = tr("已取消转换"))
            } catch (t: Throwable) {
                L.e("Conversion failed", t)
                _state.value = _state.value.copy(
                    busy = false, stage = "", fileVcStarted = false,
                    error = tr("转换失败：{0}", t.message),
                )
            }
        }
    }

    private class FileVcCancelled : RuntimeException("cancelled")
    @Volatile private var fileCancel = false
    fun cancelFileVc() { if (_state.value.busy && _state.value.fileVcStarted) { fileCancel = true; _state.value = _state.value.copy(stage = tr("正在取消…")) } }

    /**
     * Long audio segmentation (borrowed from RVC WebUI / mobile-rvc): about every 30 s, cut at the quietest 10 ms within 5 s before/after,
     * each segment is inferred with 0.5 s of context on both sides, and the output is stitched after trimming the context proportionally. Memory grows only with a single segment, progress can be shown per segment, and it can be cancelled midway.
     */
    private fun convertSegmented(audio: FloatArray, cfg: RvcConfig): FloatArray {
        val sr = 16000
        val cuts = quietCuts(audio, sr)
        val bounds = listOf(0) + cuts + listOf(audio.size)
        val n = bounds.size - 1
        if (n > 1) L.i("File voice changing in $n segments, cut points (s)=${cuts.joinToString { "%.1f".format(it / sr.toFloat()) }}")
        val pad = sr / 2
        val parts = ArrayList<FloatArray>(n)
        for (k in 0 until n) {
            if (fileCancel) throw FileVcCancelled()
            val a = bounds[k]; val b = bounds[k + 1]
            val a0 = maxOf(0, a - pad); val b1 = minOf(audio.size, b + pad)
            val seg = audio.copyOfRange(a0, b1)
            val label = if (n > 1) tr("第 {0}/{1} 段", k + 1, n) + " · " else ""
            val out = engine!!.convert(seg, cfg) { stage, pct ->
                if (fileCancel) throw FileVcCancelled()
                val p = (k + pct) / n
                _state.value = _state.value.copy(stage = label + stage, progress = p)
                FileVcService.update(ctx, label + stage, p)
            }
            val ratio = out.size.toDouble() / seg.size
            val s0 = ((a - a0) * ratio).toInt().coerceIn(0, out.size)
            val e0 = (out.size - ((b1 - b) * ratio).toInt()).coerceIn(s0, out.size)
            parts += out.copyOfRange(s0, e0)
        }
        if (parts.size == 1) return parts[0]
        val total = FloatArray(parts.sumOf { it.size }); var o = 0
        for (pt in parts) { System.arraycopy(pt, 0, total, o, pt.size); o += pt.size }
        return total
    }

    /** Within ±5 s of each ~30 s point, find the position where the sum of absolute values of a 20 ms window is smallest (10 ms step) */
    private fun quietCuts(a: FloatArray, sr: Int, segSec: Int = 30, querySec: Int = 5): List<Int> {
        val seg = segSec * sr; val q = querySec * sr
        if (a.size <= seg + q) return emptyList()
        val pre = DoubleArray(a.size + 1); for (i in a.indices) pre[i + 1] = pre[i] + kotlin.math.abs(a[i])
        val half = sr / 100; val step = sr / 100
        val cuts = ArrayList<Int>(); var last = 0; var pos = seg
        while (pos < a.size - q) {
            val lo = maxOf(pos - q, last + 5 * sr, half); val hi = minOf(pos + q, a.size - sr, a.size - half)
            if (lo >= hi) break
            var best = lo; var bv = Double.MAX_VALUE; var i = lo
            while (i <= hi) { val v = pre[i + half] - pre[i - half]; if (v < bv) { bv = v; best = i }; i += step }
            cuts += best; last = best; pos = best + seg
        }
        return cuts
    }

    // ---------------------------------------------------------------- Result history / export

    fun listResults(): List<File> = AudioIo.listOutputs(ctx)

    /** Pick one from the history as the current result (can be previewed, sent to the mic, exported) */
    fun useResult(f: File) {
        val sec = runCatching { Wav.read(f).let { it.samples.size.toFloat() / it.sampleRate } }.getOrDefault(0f)
        _state.value = _state.value.copy(resultFile = f, resultDisplay = f.name, resultSeconds = sec, elapsedMs = 0L)
    }

    fun deleteResults(fs: Set<File>) {
        fs.forEach { it.delete() }
        if (_state.value.resultFile in fs) _state.value = _state.value.copy(resultFile = null)
        _state.value = _state.value.copy(toast = tr("已删除 {0} 条", fs.size))
    }

    /** Export: wav as is, m4a encoded with the system AAC encoder; both saved into "Music/MicMask" */
    fun exportResult(f: File, m4a: Boolean) {
        viewModelScope.launch(Dispatchers.Default) {
            try {
                val kbps = recFormat().m4aKbps
                val src = if (m4a && f.extension != "m4a") File(AudioIo.outputDir(ctx), "${f.nameWithoutExtension}_${kbps}k.m4a").also { dst ->
                    if (!dst.exists()) { val t = System.currentTimeMillis(); AudioIo.encodeM4a(f, dst, kbps * 1000); L.i("Export m4a ${dst.length() shr 10}KB took ${System.currentTimeMillis() - t}ms") }
                } else f
                val where = AudioIo.copyToMusic(ctx, src, if (m4a) "audio/mp4" else "audio/wav") ?: src.absolutePath
                _state.value = _state.value.copy(toast = tr("已导出到 {0}", where))
            } catch (t: Throwable) {
                L.e("Export failed", t)
                _state.value = _state.value.copy(error = tr("导出失败：{0}", t.message))
            }
        }
    }

    /** System share (send to QQ / WeChat etc.) */
    fun shareResult(f: File) = shareCopy(f.extension) { f.copyTo(it) }
    /** What was checked, always as a new WAV: nothing in it but the sound */
    fun shareChecked(c: Finished) = shareCopy("wav") { out -> val x = c.open(); var pk = 1e-6f; for (v in x) pk = maxOf(pk, kotlin.math.abs(v / 32768f)); Wav.write(out, FloatArray(x.size) { x[it] / 32768f }, SoundBoard.SR, peak = minOf(1f, pk)) }
    /** Others see the name of the file, and ours say when it was made and with what: they get a copy with a random one */
    private fun shareCopy(ext: String, write: (File) -> Unit) { viewModelScope.launch(Dispatchers.IO) {
        runCatching {
            val dir = File(ctx.cacheDir, "recshare").also { it.mkdirs() }; dir.listFiles()?.filter { it.lastModified() < System.currentTimeMillis() - 3_600_000 }?.forEach { it.delete() }
            val f = File(dir, FileTraces.randomName() + "." + ext); write(f)
            val uri = androidx.core.content.FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", f)
            val i = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                type = if (f.extension == "m4a") "audio/mp4" else "audio/wav"
                putExtra(android.content.Intent.EXTRA_STREAM, uri)
                addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            ctx.startActivity(android.content.Intent.createChooser(i, tr("分享")).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure { L.e("Share failed", it); _state.value = _state.value.copy(error = tr("分享失败：{0}", it.message)) }
    } }

    // ---------------------------------------------------------------- Debug paths

    /**
     * DEBUG only: headset loopback self-test.
     *
     * Triggered by a `LOOPTEST` file in the external private directory; the audio to play is line 2 of `qq_pending.txt`.
     * The result is written to `looptest_result.txt` (Chinese log text is garbled in PowerShell, so it is saved to a file).
     *
     * Purpose: verify "can the sound played by the headset speaker be picked up again by the headset mic" —
     * the only condition under which the Bluetooth-headset-as-virtual-mic scheme works.
     */
    private fun loopTestIfRequested() {
        if (!BuildConfig.DEBUG) return
        val ext = ctx.getExternalFilesDir(null) ?: return
        if (!File(ext, "LOOPTEST").exists()) return
        L.i("=== LOOPTEST triggered ===")
        viewModelScope.launch(Dispatchers.Default) {
            val out = File(ext, "looptest_result.txt")
            try {
                // Find the audio to play: line 2 of qq_pending.txt, or the newest wav in the output directory
                val wav = runCatching {
                    val pf = File(ext, "qq_pending.txt")
                    val lines = if (pf.exists()) pf.readText().split("\n") else emptyList()
                    val p = lines.getOrNull(1)?.trim().orEmpty()
                    if (p.isNotEmpty() && File(p).exists()) File(p) else null
                }.getOrNull() ?: File(ext, "output").listFiles()
                    ?.filter { it.extension == "wav" }
                    ?.maxByOrNull { it.lastModified() }

                if (wav == null) {
                    out.writeText("LOOPTEST failed: no playable wav found (line 2 of qq_pending.txt / output folder)")
                    L.w("=== LOOPTEST no audio to play ===")
                    return@launch
                }
                L.i("LOOPTEST playback source = ${wav.absolutePath}")

                val r = HeadsetLoopTest.run(ctx, wav)
                val txt = buildString {
                    appendLine("=== headset loop test ===")
                    appendLine("played file       : ${wav.name}")
                    appendLine()
                    appendLine("[Group 1: default A2DP path]")
                    appendLine("  silence         : ${"%.1f".format(r.silentDb)} dBFS")
                    appendLine("  level in loop   : ${"%.1f".format(r.loopDb)} dBFS")
                    appendLine("  loop gain       : ${"%.1f".format(r.gainDb)} dB")
                    appendLine()
                    appendLine("[Group 2: SCO opened on purpose]")
                    appendLine("  startBluetoothSco worked : ${r.scoStarted}")
                    appendLine("  SCO gain                 : ${r.scoGainDb?.let { "%.1f".format(it) } ?: "not measured"} dB")
                    appendLine("  SCO output device        : ${r.scoOutputDevice.ifEmpty { "not measured" }}")
                    appendLine()
                    appendLine("[Group 3: speaker → phone microphone] (the main way since the headset way was ruled out)")
                    appendLine("  silence         : ${"%.1f".format(r.speakerSilentDb)} dBFS")
                    appendLine("  level playing   : ${"%.1f".format(r.speakerLoopDb)} dBFS")
                    appendLine("  speaker gain    : ${"%.1f".format(r.speakerGainDb)} dB")
                    appendLine("  output device   : ${r.speakerOutputDevice.ifEmpty { "not measured" }}")
                    appendLine("  speaker verdict : ${r.speakerVerdict}")
                    appendLine()
                    appendLine("actual output     : ${r.outputDevice}")
                    appendLine("actual input      : ${r.inputDevice}")
                    appendLine("recording source  : ${r.audioSource} (3=VOICE_COMMUNICATION)")
                    appendLine("recording rate    : ${r.sampleRate}")
                    appendLine()
                    appendLine("verdict           : ${r.verdict}")
                    appendLine("usable            : ${if (r.ok) "yes" else "no"}")
                    appendLine("(groups 1 and 2 are the Bluetooth headset loop, ruled out, kept for comparison)")
                }
                out.writeText(txt)
                L.i("=== LOOPTEST DONE ===")
                L.i("LOOPTEST verdict: ${r.verdict}")
                L.i("LOOPTEST output=${r.outputDevice} input=${r.inputDevice} gain=${"%.1f".format(r.gainDb)}dB")
            } catch (t: Throwable) {
                out.writeText("LOOPTEST error: ${t.message}\n${t.stackTraceToString()}")
                L.e("=== LOOPTEST FAILED ===", t)
            }
        }
    }

    /**
     * DEBUG only: if an `AUTORUN` file exists in the App external private directory, skip all UI interaction
     * and go directly "load model → import the first audio → convert → save to disk".
     *
     * For unattended verification on emulator/real device; this file does not exist in a release build, so it never triggers.
     */
    private fun autoRunIfRequested() {
        if (!BuildConfig.DEBUG) return
        val ext = ctx.getExternalFilesDir(null) ?: return
        if (!File(ext, "AUTORUN").exists()) return
        L.i("=== AUTORUN triggered ===")
        viewModelScope.launch(Dispatchers.Default) {
            try {
                val e = engine ?: VcEngine(ModelStore.candidateDirs(ctx)).also { engine = it }
                // The thread count can be overridden by <external dir>/threads.txt (for debugging).
                // Background: the result of ORT's INT8 quantized MatMul changes in [steps] with the intra_op thread count
                //   (measured on desktop: 4/8 -> one step, 12 -> another step, >=16 and default -> bit-identical to the baseline).
                // The PC baseline was produced with 32 threads, so only >=16 threads can reproduce it bit by bit;
                // the default threads=0 means follow the ORT default (the core count on the phone), numerically equivalent to "this device's tier".
                val thrFile = File(ext, "threads.txt")
                val threads = if (thrFile.exists()) {
                    thrFile.readText().trim().toIntOrNull()?.also { L.i("autorun> thread count overridden by threads.txt to $it") } ?: 0
                } else 0
                // Execution provider: <external dir>/ep.txt contains cpu | xnnpack | nnapi (default cpu)
                val epFile = File(ext, "ep.txt")
                val ep = if (epFile.exists()) epFile.readText().trim().lowercase() else "cpu"
                // Operator-level profiling: enabled when <external dir>/profile.txt exists, results are written to ort_profile/
                val profDir = if (File(ext, "profile.txt").exists()) File(ext, "ort_profile") else null
                e.load(
                    withIndex = _state.value.useIndex,
                    threads = threads,
                    ep = ep,
                    profileDir = profDir,
                ) { L.i("autorun> $it") }
                // net_g chunk parallelism: <external dir>/parallel.txt contains 1..8 (default 4)
                val parFile = File(ext, "parallel.txt")
                if (parFile.exists()) {
                    val n = parFile.readText().trim().toIntOrNull() ?: 4
                    e.setBlockParallelism(n)
                    L.i("autorun> net_g chunk parallelism overridden by parallel.txt to $n")
                }
                _state.value = _state.value.copy(engineLoaded = true, engineLog = "models loaded (autorun)\n")

                // Input, pick one of two:
                //  A) if input16k.f32 exists → use it directly (raw f32 @16k), to isolate the "front-end resampling" stage,
                //     from exactly the same source as the PC baseline audio16k.f32;
                //  B) otherwise take the normal front end: read 44.1k wav → resample to 16k → remove DC → peak normalize.
                val inF32 = File(ext, "input16k.f32")
                val samples: FloatArray
                val srcLabel: String
                if (inF32.exists() && inF32.length() > 4096) {
                    val n = (inF32.length() / 4).toInt()
                    samples = Wav.readF32(inF32, n)
                    srcLabel = "input16k.f32 (raw, ${n} samples)"
                    L.i("autorun> using raw 16k input, ${n} samples")
                } else {
                    val f = scanImportableAudio().firstOrNull()
                        ?: throw IllegalStateException("no audio file in the app folder")
                    val d = AudioIo.decodeTo16k(ctx, Uri.fromFile(f))
                    samples = d.samples
                    srcLabel = "${f.name} (original ${d.originRate}Hz)"
                    L.i("autorun> audio ${f.name} original ${d.originRate}Hz -> ${d.samples.size} samples")
                }

                // Save the 16k waveform actually fed into the pipeline to disk, so the PC side can recompute with the same input (isolating front-end differences)
                Wav.writeF32(File(ext, "audio16k_dump.f32"), samples)
                var pk = 1e-9f
                var msum = 0.0
                for (v in samples) { if (abs(v) > pk) pk = abs(v); msum += v }
                L.i("autorun> pipeline input %d samples peak=%.5f mean=%.6f".format(samples.size, pk, msum / samples.size))

                // If a baseline noise block is provided, reuse it (for strict "same input + same noise" comparison)
                val rndRef = File(ext, "blocks_rnd.f32")
                if (rndRef.exists() && rndRef.length() > 4096) {
                    try {
                        e.installRndFromReference(rndRef)
                    } catch (t: Throwable) {
                        L.e("Loading the baseline noise failed, using self-generated noise", t)
                    }
                }

                val cfg = RvcConfig(
                    outSampleRate = 40000,
                    pitchShift = _state.value.pitchShift,
                    indexRate = if (_state.value.useIndex) _state.value.indexRate else 0f,
                    protect = _state.value.protect,
                    sid = _state.value.sid,
                    overlapFrames = _state.value.overlap,
                    topK = 8,
                    seed = 12345L,
                )
                val t0 = System.currentTimeMillis()
                val out = e.convertWithDebugDump(samples, cfg, File(ext, "dbg"))
                val ms = System.currentTimeMillis() - t0
                L.i("Per-stage timing (ms): " + e.timings().entries.joinToString(", ") { "${it.key}=${it.value}" })
                // Raw f32 output (not quantized to 16 bit), compared directly with out_40000.f32
                Wav.writeF32(File(ext, "out_40000_dump.f32"), out)
                val saved = AudioIo.saveWav(ctx, out, 40000, "autorun_40000")
                val srcSec = samples.size / 16000f
                L.i("=== AUTORUN DONE === [$srcLabel] output ${out.size} samples @40k -> ${saved.file.absolutePath} took ${ms}ms RTF=${"%.3f".format(ms / 1000.0 / srcSec)}")
                _state.value = _state.value.copy(
                    engineLoaded = true, busy = false,
                    srcName = srcLabel,
                    resultFile = saved.file,
                    resultDisplay = saved.displayPath,
                    resultSeconds = out.size / 40000f,
                    elapsedMs = ms,
                )
                if (profDir != null) {
                    // Release the net_g session to force ONNX Runtime to flush the operator-level profile to disk
                    e.flushProfileAndUnload()
                    L.i("profile flushed -> ${profDir.absolutePath}")
                }
            } catch (t: Throwable) {
                L.e("=== AUTORUN FAILED ===", t)
                _state.value = _state.value.copy(error = "autorun failed: ${t.message}")
            }
        }
    }

    /**
     * TTS unattended path (for debugging).
     *
     * `adb shell input text` cannot type Chinese on a real device, so synthesis verification is file-driven:
     * ```
     * <external dir>/TTSAUTORUN      triggers when it exists (content ignored)
     * <external dir>/tts_text.txt    the text to synthesize (UTF-8)
     * <external dir>/tts_emo.txt     optional, joy|sad|angry|calm
     * <external dir>/tts_seed.txt    optional, sampling seed (default 11)
     * ```
     * The result wav lands in `<external dir>/output/`.
     */
    /**
     * TTS unattended path (debug builds only).
     *
     * `adb shell input text` cannot type Chinese on a real device, so synthesis verification is file-driven:
     * ```
     * <external dir>/TTSAUTORUN      triggers when it exists (content ignored)
     * <external dir>/tts_text.txt    the text to synthesize (UTF-8)
     * <external dir>/tts_emo.txt     optional, joy|sad|angry|calm (default calm)
     * <external dir>/tts_seed.txt    optional, sampling seed (default 11)
     * <external dir>/tts_threads.txt optional, ORT thread count (default 4)
     * ```
     * The result wav lands in `<external dir>/output/tts/`.
     */
    private fun ttsAutoRunIfRequested() {
        if (!BuildConfig.DEBUG) return
        val ext = ctx.getExternalFilesDir(null) ?: return
        if (!File(ext, "TTSAUTORUN").exists()) return
        val textFile = File(ext, "tts_text.txt")
        if (!textFile.exists()) { L.w("TTSAUTORUN exists but tts_text.txt is missing"); return }
        L.i("=== TTSAUTORUN triggered ===")
        viewModelScope.launch(Dispatchers.Default) {
            try {
                val text = textFile.readText(Charsets.UTF_8).trim()
                val emo = File(ext, "tts_emo.txt").let {
                    if (it.exists()) it.readText().trim().lowercase() else "calm"
                }
                val seed = File(ext, "tts_seed.txt").let {
                    if (it.exists()) it.readText().trim().toLongOrNull() ?: 11L else 11L
                }
                val thr = File(ext, "tts_threads.txt").let {
                    if (it.exists()) it.readText().trim().toIntOrNull() ?: 4 else 4
                }
                L.i("tts-autorun> text=\"$text\" emo=$emo seed=$seed threads=$thr")

                // Diagnostic switch: writing tts_uipath.txt=1 takes the **full UI path** (synthesizeTts),
                // to tell "a problem of the engine itself" from "a problem of the UI orchestration layer".
                // If the user reports "synthesis failed/crash" but AUTORUN calling the engine directly works fine — the difference must be in the orchestration layer.
                if (File(ext, "tts_uipath.txt").let { it.exists() && it.readText().trim() == "1" }) {
                    L.i("tts-autorun> taking the UI path (synthesizeTts)")
                    _state.value = _state.value.copy(
                        tts = _state.value.tts.copy(ttsText = text, ttsEmotion = if (emo in RefFeatureStore.EMOTIONS) emo else "calm",))
                    withContext(Dispatchers.Main) { synthesizeTts() }
                    return@launch
                }

                // 1) load the engine (assetsDir == modelDir: the text tables are in the same directory as the model)
                val dir = TtsAssetStore.dir(ctx)
                val e = TtsEngine(dir, dir)
                L.i("tts-autorun> " + e.load(thr))

                // 2) reference features
                val loaded = RefFeatureStore.load(ctx, emo)
                    ?: throw IllegalStateException("ref_$emo.refbin is missing")
                val ref = loaded.feat
                L.i("tts-autorun> ref $emo sslLen=${ref.sslLen} prompt=${ref.prompt.size} refer=${ref.refer.size}")

                // 3) synthesis
                val refText = RefFeatureStore.REF_TEXTS[emo] ?: ""
                val t0 = System.currentTimeMillis()
                val (audio, tm) = e.synthesize(
                    text = text,
                    refText = refText,
                    ref = ref,
                    temperature = _state.value.ttsTemperature,
                    topK = _state.value.ttsTopK,
                    topP = _state.value.ttsTopP,
                    repetition = _state.value.ttsRepetition,
                    minSteps = 45,
                    seed = seed,
                    noiseSeed = seed,
                )
                val ms = System.currentTimeMillis() - t0

                var peak = 0f
                var sum = 0.0
                for (v in audio) {
                    val a = kotlin.math.abs(v)
                    if (a > peak) peak = a
                    sum += v.toDouble() * v
                }
                val rms = kotlin.math.sqrt(sum / audio.size.coerceAtLeast(1)).toFloat()

                val savedFile = AudioIo.saveLocalWav(
                    ctx, audio, TtsEngine.SAMPLE_RATE, "tts", "tts_${emo}_aut$seed", normalize = false
                )
                L.i("tts-autorun> timing g2p=${tm.g2pMs} bert=${tm.bertMs} encoder=${tm.encoderMs} " +
                    "prefill=${tm.prefillMs} ar=${tm.arMs}(${tm.arSteps} steps, ${"%.2f".format(tm.msPerStep())}ms/step) " +
                    "vits=${tm.vitsMs} total=${ms}ms")
                L.i("tts-autorun> audio ${audio.size} samples @32k = ${"%.2f".format(audio.size / 32000f)}s " +
                    "peak=${"%.4f".format(peak)} rms=${"%.5f".format(rms)}")
                L.i("=== TTSAUTORUN DONE === ${savedFile.absolutePath}")

                // ttsEmotion must be synced, otherwise the result card shows the previous (or default) emotion name,
                // causing a mismatch like "the file is sad but shows flat".
                _state.value = _state.value.copy(
                    tts = _state.value.tts.copy(ttsBusy = false, ttsEmotion = if (emo in RefFeatureStore.EMOTIONS) emo else "calm", ttsArSteps = tm.arSteps, ttsMsPerStep = tm.msPerStep(), ttsRms = rms, ttsResultFile = savedFile, ttsResultSeconds = audio.size / 32000f, ttsElapsedMs = ms,))
            } catch (t: Throwable) {
                L.e("=== TTSAUTORUN FAILED ===", t)
                _state.value = _state.value.copy(error = "tts autorun failed: ${t.message}")
            }
        }
    }

    override fun onCleared() {
        if (current === this) current = null
        AccPreview.unload()
        bench.sessionChanged()
        threadTune.cancel()
        super.onCleared()
        recorder.release()
        engine?.close()
        engine = null
    }

    @Suppress("unused")
    private suspend fun unusedWithContext() = withContext(Dispatchers.Default) { Unit }
}

