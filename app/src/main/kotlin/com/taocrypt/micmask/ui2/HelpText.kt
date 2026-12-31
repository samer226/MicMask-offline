package com.taocrypt.micmask.ui2

import com.taocrypt.micmask.I18n

/**
 * Help shown by the "?" buttons. The map key is the control's own tr() label, so the dialog title comes for free; where one label
 * means different things in two places the key is "area:label". HelpTextTest fails when a control has no entry here.
 * Written in English and shown in the language of the app: after adding or changing a text, tools/translations.py puts its French and Arabic into the app.
 */
internal class Help(private val whatEn: String, private val doesEn: String, private val tipEn: String = "") {
    val what get() = I18n.help(whatEn)
    val does get() = I18n.help(doesEn)
    val tip get() = I18n.help(tipEn)
}

/** One-line descriptions by name; like [Help], looking one up gives it in the language of the app */
private class About(private val en: Map<String, String>) : Map<String, String> by en {
    constructor(vararg p: Pair<String, String>) : this(mapOf(*p))
    override fun get(key: String) = en[key]?.let { I18n.help(it) }
}

internal val HELP: Map<String, Help> = mapOf(
    // ================================================================== Basic mode: sections
    "声线预设" to Help(
        "Ready-made voices. Each one sets the pitch and all the sliders on this page at once.",
        "Tap one to load it; the line underneath says what it sounds like. Moving any slider afterwards turns it into \"Custom\" and the preset itself stays unchanged.",
        "New profile keeps your own version as a ★ preset. After changing sliders, tap \"Save changes to\" to update it. Long-press a ★ preset to rename, share or delete it."),
    "匿名方案" to Help(
        "Voice presets built to stop people and speaker-recognition software from matching the changed voice to you.",
        "A voiceprint is made of your pitch, your melody and the shape of your throat and mouth. Each profile changes all three to a different degree. The shields show a measured strength at the chosen Light / Medium / Strong: recordings of 26 people went through each profile, and a recogniser had to name the person, once straight away and once after an attacker who knew the profile undid its settings; the worse of the two counts. It was right for ○ more than 70 %, 🛡 up to 70 %, 🛡🛡 up to 40 %, 🛡🛡🛡 up to 25 % and 🛡🛡🛡🛡 at most 15 % of the time. Unchanged voices were always recognised; guessing would give 1 in 26.",
        "No profile is a guarantee. Your words, accent and phrasing still identify you, other software may do better, and two recordings made with the same profile can often be matched to each other: in our test Balanced sessions of the same person were matched 77 % of the time, the irreversible profiles 27–50 %, Unlinkable 23 % (guessing: 4 %). For the strongest protection use Speech mode, where the other side hears a synthetic voice and never yours."),
    "音调" to Help(
        "How high or low the voice is, in semitones (12 semitones = one octave).",
        "Right makes the voice higher, left makes it lower. Your throat resonances move along with it, so large shifts start to sound like a chipmunk or a giant.",
        "Male → female is usually +4 to +8, female → male −4 to −7. Raise \"Keep natural timbre\" to make big shifts sound more human."),
    "音量增益" to Help(
        "Extra loudness added at the very end, in decibels.",
        "Right is louder, left is quieter. A limiter catches the peaks, so high values get denser instead of clipping.",
        "Turn it up if others say you are too quiet; turn it down if the voice crackles. +6 dB is about twice the signal."),
    "麦克风" to Help(
        "What your microphone lets through, before anything else happens to your voice.",
        "Gain, noise gate, range, removed frequencies, hum and loudness. They apply in every mode, live and when recording.",
        "Leave it alone if your voice is already clear: AI voices and speech recognition work best with the full range."),
    "模拟麦克风" to Help(
        "The microphone others seem to hear.",
        "Its tone, range, hiss, compression and distance, put on the finished voice."),
    "麦克风增益" to Help(
        "How loud your microphone is before the voice change.",
        "Raise it if you speak quietly or hold the phone far away; lower it if loud words crackle.",
        "+6 dB is about twice the signal."),
    "麦克风噪声门" to Help(
        "Closes the microphone while you are silent.",
        "Sound below the threshold is shut out. If the ends of words disappear, the threshold is too high.",
        "Start at about −55 dB and raise it until the room goes quiet."),
    "麦克风最低频率" to Help(
        "Everything lower is taken out before the voice change.",
        "Removes rumble, wind and handling noise. Above about 200 Hz your voice gets thin."),
    "麦克风最高频率" to Help(
        "Everything higher is taken out before the voice change.",
        "Removes hiss. Below about 4000 Hz, s and f get hard to tell apart."),
    "彻底去除范围外的声音" to Help(
        "Deletes what is outside the range instead of making it quieter.",
        "Adds about 40 ms of delay. Always on while a frequency range is removed."),
    "麦克风去掉的频率" to Help(
        "Up to four frequencies or ranges that are deleted before the voice change.",
        "Useful against a whistle or a machine nearby. Adds about 80 ms of delay in total."),
    "去除麦克风嗡声" to Help(
        "Takes out the hum of power lines and chargers.",
        "Narrow notches at 50 and 60 Hz and their multiples; your voice keeps its sound."),
    "自动增益" to Help(
        "Keeps your voice at the same loudness.",
        "Gentle follows over a few seconds, strong within a quarter of a second."),
    "麦克风压缩" to Help(
        "Makes quiet syllables louder and loud ones quieter.",
        "Too much brings up the noise of the room."),
    "麦克风限幅" to Help(
        "An upper limit for the loudness of the microphone.",
        "Protects against shouting, knocks and coughs. Quieter sound is not changed."),
    "换一个麦克风" to Help(
        "Makes you sound as if you used other hardware.",
        "The tone, range, hiss and compression of another microphone are put on the finished voice. Sounds and recordings you play get them too, so everything seems to come from one device.",
        "A recording can give away which phone made it. This hides yours."),
    "手机麦克风" to Help(
        "Ready-made settings that imitate a phone's microphone.",
        "Huawei and Xiaomi models are based on laboratory measurements (POLIPHONE dataset, Salvi et al. 2024, CC BY 4.0). Those marked as an estimate are not measured.",
        "Two phones of one brand can sound different, so a preset stands for one model. Use \"Match a recording\" to copy a phone you have."),
    "照着一段录音" to Help(
        "Copies the microphone tone of a recording.",
        "MicMask compares the recording with average speech and sets the tone curve, range and hiss. Nothing leaves the phone.",
        "Use 30 seconds or more of clear speech without music. The speaker's own voice has a small influence."),
    "麦克风距离" to Help(
        "How far from the microphone you seem to be.",
        "Farther away means less bass and highs, and some reflections from the room."),
    "麦克风底噪" to Help(
        "The constant soft hiss every microphone has.",
        "About −70 dB is a good phone, −50 dB an old or cheap one."),
    "内置压缩" to Help(
        "How strongly the imitated device evens out loudness by itself.",
        "Cheap phones and headsets compress a lot."),
    "过载失真" to Help(
        "The rough sound of a microphone that is too close or too loud.",
        "A little makes the voice denser, a lot makes it crackle."),
    "硬件采样率" to Help(
        "How finely the imitated device samples the sound.",
        "8000 Hz is an old phone line, 16000 Hz a Bluetooth headset. Higher tones than the device can record disappear."),
    "硬件最低频率" to Help(
        "The lowest tone the imitated microphone picks up.",
        "Small microphones lose the bass."),
    "硬件最高频率" to Help(
        "The highest tone the imitated microphone picks up.",
        "Old phones and headsets stop at 3400 to 8000 Hz, which makes s and f dull."),
    "音色曲线" to Help(
        "How loud the imitated microphone makes each part of the sound.",
        "Twelve bands from 60 Hz to 15 kHz. The overall loudness stays the same."),
    "麦克风预设" to Help(
        "Your own microphone settings under a name.",
        "A preset keeps both pages, Microphone and Different microphone. Presets are part of every backup."),
    "备份文件夹" to Help(
        "Keeps copies of your settings, presets and recordings in a folder you pick.",
        "You pick the folder once. MicMask fills it with three subfolders: Settings, Presets and Recordings. The copies stay when MicMask is uninstalled: install it again, pick the same folder and restore. Recordings are copied as normal WAV files and are never deleted from the folder.",
        "Pick a folder that other apps don't upload, because anyone who can open it can read it."),
    "每天自动备份" to Help(
        "Makes a backup the first time you open MicMask each day.",
        "The last 5 backups of your settings and the last 5 of your presets are kept; older ones are deleted. It needs no internet."),
    "备份声纹" to Help(
        "Also saves your voiceprint, the data MicMask uses to recognise your voice.",
        "The file isn't locked, so anyone who gets it could use it to recognise you. Without it you only have to record your voiceprint again after restoring.",
        "Leave this off unless you keep the backup in a safe place."),
    "恢复默认设置" to Help(
        "Puts settings back to how they were when you installed MicMask.",
        "Reset one part or everything. Your current settings are saved first, so \"Undo the last reset\" brings them back. MicMask restarts afterwards."),
    "重置时删除" to Help(
        "Choose what else the reset deletes.",
        "Everything here is off by default. Presets, recordings and the voiceprint come back with \"Undo the last reset\". Voices and models are too large to save, so those are gone for good."),
    "新录音" to Help(
        "Makes a recording in your changed voice.",
        "Pick Basic or AI, hold the button, speak and let go. MicMask converts it with your current settings. Then listen to it and save it to the library. You can keep as many as your phone has room for; each can be up to 10 minutes long.",
        "Say things that fit many conversations, such as \"one moment\" or \"let me think\"."),
    "朗读" to Help(
        "Reads your typed text aloud in a synthetic voice.",
        "Type in English, French or Arabic, also Lebanese in Latin letters such as \"kifak, shu 3am ta3mel\". Languages can be mixed. \"Speak now\" or the send key of the keyboard says it straight into the call, in any mode; texts sent one after the other are spoken in that order. \"Save to library\" keeps it as a recording. Your own voice is never part of it."),
    "朗读用的语音" to Help(
        "The synthetic voice that reads your text.",
        "With \"Automatic\" every language gets its own voice, as soon as you have imported one for it. If you choose a voice, it reads everything written in Latin letters; Arabic letters always go to an Arabic voice. Download voices with the links on the \"Model download links\" page."),
    "朗读的语言" to Help(
        "The language you type or speak in.",
        "\"Automatic\" finds the language of every sentence by itself and also accepts mixed sentences. Choose one if short words are read in the wrong language. For \"Talk instead of typing\" choosing your language helps: a recogniser made for it is then used, if you have one."),
    "读作" to Help(
        "Shows how your Latin letters are read as Lebanese.",
        "The Arabic voice says exactly this line. If a word is wrong, write it differently, for example with 3, 7 or 2, or in Arabic letters. A word the app doesn't know is read letter by letter."),
    "说话转文字" to Help(
        "Say it, and it is written into the text field.",
        "Tap, talk, then tap \"Done talking\"; it ends by itself after a minute. During a call the others hear nothing of it. Needs a recognition model, see the \"Model download links\" page. What you said is written on this phone and stored nowhere. Lebanese dialect is recognised worse than formal Arabic: read the text before you send it."),
    "说完马上朗读" to Help(
        "The synthetic voice says what you said, without waiting for you.",
        "After \"Done talking\" the text is spoken into the call at once. You can't correct mistakes of the recogniser then. Off: the text waits in the field until you tap \"Speak now\"."),
    "朗读时关掉我的声音" to Help(
        "The others hear only the synthetic voice and your recordings.",
        "Your microphone stays off until you switch this off again. It is the same switch as \"Only phrases and sounds\" on the sounds page."),
    "听起来像" to Help(
        "Gives the synthetic voice the sound of a voice you cloned.",
        "Any recording can be the pattern: open it in the library and tap \"Use its sound for Speak\". Needs the MeanVC2 model and takes longer before you hear something, above all on slow phones. If the sound can't be made, nothing is said. Use only voices of people who agreed to it."),
    "朗读旁边的录音" to Help(
        "Your recordings beside the text: one tap plays one into the call.",
        "Favourites come first, then recordings with words that play them. Tap again to stop. Add recordings under Sounds → Recordings."),
    "打这些字就放它" to Help(
        "When you type these words in \"Speak\", this recording plays in their place.",
        "Separate several with commas, for example \"bye, bye bye, yalla bye\". Only whole words count, capitals don't matter. The rest of the sentence is read by the synthetic voice. Empty: only by tapping."),
    "朗读用这段声音" to Help(
        "Makes the synthetic voice in \"Speak\" sound like this recording.",
        "Five to ten seconds of one clear voice are enough. Needs the MeanVC2 model. The sound is also kept as an AI voice; under \"Sounds like\" you can go back to the voice's own sound. Use only voices of people who agreed to it."),
    "朗读语速" to Help(
        "How fast the text is read.",
        "1.00× is the normal speed of the voice."),
    "录音库" to Help(
        "All your recordings, with filters.",
        "Filter by group, tag, how it was made, voice or language. Details shows everything known about a recording and lets you rename, tag or delete it. Recordings are stored only on this phone."),
    "录音的文字" to Help(
        "Writes down what is said in a recording.",
        "It uses the recognition model and the language you set in Speech mode, on this phone and without internet. The text is kept with the recording: it is in your backups if the recordings are, and is deleted together with the recording.",
        "It makes mistakes, above all with names. A model that only knows English writes nonsense for other languages. A long recording takes a while; you can cancel at any time."),
    "发送前检查" to Help(
        "Looks for things in a finished recording that could give you away, before others hear it.",
        "Voice: compares it with your untouched recording or, if that is gone, with your enrolled voiceprint. Background: listens for sounds that tell where you are, such as trains, sirens or church bells. Words: writes down what is said and marks phone and card numbers, e-mail addresses, streets, the words on your bleep list and names after \"my name is\". File: looks for a date in the name and in the file.",
        "✓ means that nothing was found, not that nothing is there, so listen to it once more yourself. Names are only found after words like \"my name is\" or if they are on your bleep list (Settings → Privacy). \"Share\" sends a new file with a random name."),
    "每句先检查再发" to Help(
        "Lets you look at each changed sentence before it goes into the call.",
        "When you let go of the button, MicMask comes to the front and checks the sentence. Tap \"Send it\" to play it into the call or \"Don't send\" to throw it away. You can decide at any time, even while the check is still running.",
        "The others wait longer for your answer. The sentence is stored nowhere. If you say another one before you decide, it takes the place of the first."),
    "快捷录音库" to Help(
        "Opens your recordings without leaving this page.",
        "Favourites come first. Send plays a recording into the call. Speak reads a typed text aloud."),
    "收藏录音" to Help(
        "Puts this recording first in the lists.",
        "Favourites are also at the top of the floating window, so you can play one during a call."),
    "可用来掩护" to Help(
        "Lets MicMask play this recording to cover a gap.",
        "Cover recordings play when the AI falls behind or when you tap \"Cover now\". Only those in your current voice are used."),
    "说话节奏" to Help(
        "Changes when you say things, so your timing can't be recognised.",
        "How long you pause, how fast you talk and how long you hold sounds is personal, and programs measure it. MicMask adds random pauses between words and sentences and keeps changing the speed a little. Works in every mode, and in recordings you convert.",
        "Live speech can only be held back, so this adds delay. It shrinks again whenever you pause. Measured with 26 people: a program that hears nothing but the rhythm named the right one in 73 % of cases. With \"Rhythm change\" at 50 % it was 41 %, at 100 % it was 28 % (guessing: 4 %). If it already knows recordings of your changed voice, it still manages 58 %. \"Maximum privacy\" doesn't switch this on."),
    "节奏变化" to Help(
        "How strongly your timing is changed.",
        "Higher means more and longer pauses and bigger changes in speed. 0 % turns it off. In our measurement 25 % hid very little, 50 % clearly more and 100 % the most.",
        "Try 40 to 60 % first. Above that, conversations can feel slow."),
    "最长延迟" to Help(
        "Others never hear you later than this.",
        "The delay grows with every added pause and shrinks in your own pauses. A shorter limit leaves less room for changes."),
    "实时语速" to Help(
        "Makes you sound like a slower or faster speaker, at the same pitch.",
        "Slower: the delay grows while you speak and shrinks again in your pauses. Faster: MicMask waits up to half a second before each sentence and then catches up with you. Once that head start is used up, you are heard at your own speed until your next pause. Recordings simply get longer or shorter.",
        "90 to 110 % is easiest in a conversation. The delay never passes \"Longest delay\"."),
    "自动换气" to Help(
        "Adds soft breaths in your pauses, as people take them when they talk.",
        "Useful for voices that sound too clean, such as synthetic ones, or when noise removal has taken your own breaths away. A breath only comes once you have spoken for 1.5 seconds. Each one is different, and it stops as soon as you go on.",
        "The slider sets how many pauses get a breath. 0 % turns it off."),
    "换气音量" to Help(
        "How loud the added breaths are compared with your voice.",
        "About -24 dB sounds natural. Calling apps that remove background noise may also remove soft breaths; turn them up there."),
    "口吃和咬舌" to Help(
        "Speech impediments, also for AI voices.",
        "The AI changes who you sound like, not how you speak. So a stutter and two kinds of lisp work on its voice too, live and in recordings.",
        "The same choice counts in the Basic voice changer. A stutter adds delay, never more than \"Longest delay\" under Settings > Speaking rhythm."),
    "掩护录音" to Help(
        "Plays a recording in your current voice when the voice changer falls silent.",
        "Useful when the AI is loading or too slow, while a recording is being converted, or when you tap \"Cover now\". Your microphone is off while one plays. It ends at a natural pause as soon as the voice is back; what you said meanwhile in AI mode (up to 10 s) follows late. Loudness and background are matched, and the same recording never plays twice in a row.",
        "Choose words that fit anywhere, for example \"One moment, let me think\". Basic voices with random parts sound a little different each time, so they can't match exactly. A careful listener may still notice a repeat."),
    "自动掩护" to Help(
        "How long the voice may be missing before a cover recording starts.",
        "Counts only while you are speaking and nothing comes out. Also used for converting recordings: short conversions stay silent. In Basic mode it starts when the voice changer fails.",
        "Off means recordings only play when you tap \"Cover now\"."),
    "填补停顿" to Help(
        "Fills your pauses, so you seem to talk more and keep your turn.",
        "Either a quiet murmur made from your changed voice, without words, or short recordings of your own such as \"hm\" or \"so\". It stops the moment you speak.",
        "Other people hear it. They may find it odd or wait for you to finish."),
    "用什么填补" to Help(
        "What is heard while you are silent.",
        "The murmur uses the last seconds of your changed voice in random order and muffled. Your own recordings are those with \"Can fill pauses\" turned on in the library."),
    "填补音量" to Help(
        "How loud the fill is compared with your voice.",
        "At -20 dB it is just audible. Louder fills count more surely as speech, but people notice them more."),
    "停顿多久后填补" to Help(
        "How long you must be silent before the fill starts.",
        "The time varies a little at random. Normal pauses between sentences are shorter than one second."),
    "最长填补" to Help(
        "After this much fill in one pause, MicMask stays quiet.",
        "Gives others a chance to speak, and keeps a call you walked away from from murmuring on."),
    "可用来填补停顿" to Help(
        "Lets MicMask play this recording in your pauses.",
        "Used by \"Talk time\" in the settings. Best are sounds under two seconds, recorded in the voice you use live."),
    "躲开语音分析" to Help(
        "Turns up everything that hides how you feel and speak.",
        "Programs that judge callers measure melody, stress, loudness, breathing, hesitations and rhythm. This flattens or varies all of them together, on top of your voice. In AI mode the melody is kept narrow as well.",
        "It can't hide everything: in a test, a detector trained on masked voices still guessed the mood in 45 % of cases (pure luck is 14 %). Your words can still be analysed. Speech mode hides the most. Adds delay through the rhythm change."),
    "速度方案" to Help(
        "Ready-made speed settings for your kind of phone.",
        "Budget = 0.5 s blocks, Mid-range = 0.3 s, High-end = 0.2 s. Budget and High-end also use the light pitch method FCPE if its model is installed. Custom appears when your own settings match none of them. The suggestion comes from your phone's processor, not from its brand.",
        "Choose the suggested one, then run Benchmark once to find out whether CPU, GPU or NPU is fastest on your phone. Benchmark sets the block length back to Auto."),
    "手机配置" to Help(
        "Shows what this phone is made of.",
        "The chip, its processor cores, the graphics chip (GPU), the AI chip (NPU), memory and storage. It only reads them: nothing is stored or sent.",
        "Only Snapdragon NPUs can be used, with Qualcomm's component imported. On other brands the CPU and GPU do the work."),
    "正在使用" to Help(
        "Shows how busy the phone is, updated every few seconds.",
        "Load of the processor, the graphics chip and the memory, MicMask's own share, and the temperature. Some values can only be read while the voice changer runs, and some phones hide the GPU load.",
        "A processor near 100% or a hot phone makes the voice break up."),
    "处理器分工" to Help(
        "Shows which processor does which part of the AI voice, and lets you choose.",
        "The AI has three parts: understanding your speech, measuring the pitch, and making the new voice. Giving them to different processors lets them run at the same time. Basic mode needs none of this.",
        "If you aren't sure, run the speed test below: it chooses for you."),
    "音高同时算" to Help(
        "Measures the pitch while your speech is still being analysed.",
        "It can shorten the wait on phones with many fast cores. On phones with few of them both jobs get in each other's way.",
        "The speed test finds out which is better and sets this switch."),
    "能跑多快" to Help(
        "Tests the AI voice on this phone, says honestly whether it keeps up, and finds the settings that suit it.",
        "It tries the CPU (two ways), the GPU and the NPU one by one, runs them together as in real use, tries the lighter pitch method FCPE and cloned voices if their files are there, and then different numbers of CPU threads. The lists show how much of the time each choice takes: up to 80% runs smoothly. Below them is every setting: what is set now → what the test suggests.",
        "Takes 1–2 minutes plus the thread test. Let the phone cool down first, and run it again after a system update."),
    "自动设置" to Help(
        "Lets the app choose the settings that suit this phone.",
        "On = the result of the speed test is used at once, and if a trained voice can't keep up during a call the app changes to the lighter pitch method FCPE by itself (it tells you). Off = the app only suggests; you apply it with the button or change each setting yourself.",
        "It never changes your voice by itself. Everything it sets can be changed below or in AI → Advanced."),
    "使用处理器（CPU）" to Help(
        "Lets the main processor make the AI voice.",
        "Switch it off to give that work to the graphics chip or the AI chip, for example when a game needs the processor. It can't be left out completely: the pitch and the first half of the voice always need it, and it takes over if the others fail.",
        "Grey means this phone has nothing else that could do the work."),
    "使用显卡（GPU）" to Help(
        "Lets the graphics chip make the AI voice.",
        "When on, the speed test tries it and uses it if it is the fastest. When off, it is never used.",
        "Switch it off if games stutter while the voice changer runs. Grey means this phone's GPU can't compute."),
    "使用 AI 芯片（NPU）" to Help(
        "Lets the AI chip of Snapdragon and Dimensity phones work for the AI voice.",
        "It can analyse your speech, make the voice, or both, and leaves the CPU free. When off, it is never used, even if its component is installed.",
        "Grey means the phone has no NPU that MicMask can use, or Qualcomm's component isn't imported yet. On Dimensity phones the first start takes up to 40 seconds and 1.2 GB of storage, and the speed test only tries the NPU once it is in use."),
    "全部测一遍" to Help(
        "Checks step by step whether MicMask really works on this phone.",
        "It goes through every way of changing the voice, measures what another app would hear and says in one sentence whether it is fine and what to try if not. You read a short sentence a few times. At the end you get a report you can copy or send.",
        "Takes about 10 minutes. You can stop, skip steps and go on another day."),
    "测试步骤" to Help(
        "The checks, best done from top to bottom.",
        "Start runs one step. ✓ = works, ⚠ = works, but something could be better, ✗ = doesn't work, – = skipped. A step stops the voice changer first and uses its own settings, so don't take a call while one runs: the other person could hear your real voice. Afterwards your settings come back, and the voice changer runs again if it did before.",
        "Wear headphones and sit in a quiet room. The recordings stay in memory and are gone when you leave the page. If a call or a recording is running, a step doesn't start."),
    "测试报告" to Help(
        "Everything the test found, as text you can send to someone who helps you.",
        "It holds the app version, the Android version, the phone model, the processor, the result and the numbers of each step, and what kinds of errors happened. No recordings, no words you said, no names, no file names. It is in English.",
        "Nothing is sent by itself. Copy it, or tap Share and choose the app and the person yourself."),
    "全部进程" to Help(
        "Lists every program that is running on the phone, updated every 3 seconds.",
        "You see how much of the processor and memory each one uses, so you can find what slows the voice down. Under MicMask you also see which part of the AI works how hard. It only looks: nothing is closed, stored or sent.",
        "100% means all processor cores together. Memory includes parts that programs share, so the numbers add up to more than is really used."),
    "实体按键" to Help(
        "Hold a volume button, or the button of a wired headset, instead of the one on the screen.",
        "It works while another app is open. MicMask keeps the press to itself, so the volume stays as it is and the headset button doesn't hang up. Android only passes buttons on through its accessibility settings, so you have to switch on \"MicMask push to talk\" there once. That service sees button presses only; it can't read the screen.",
        "If Android calls it a restricted setting: open App info of MicMask, tap the three dots, choose \"Allow restricted settings\", then try again. Bluetooth headset buttons don't work, and neither does any button while the screen is off."),
    "按键换声音" to Help(
        "A volume button, or the button of a wired headset, switches between two voices.",
        "Press it shortly while voice changing runs: one buzz means voice 1, two buzzes mean voice 2. It works in Basic and AI voice mode, also while another app is open. An AI voice needs a moment to load; the buzz comes when the others hear it. You need to switch on \"MicMask push to talk\" once in Android's accessibility settings.",
        "Push to talk keeps its own button. Bluetooth headset buttons don't work, and neither does any button while the screen is off. The setting only shows up when MicMask runs with Shizuku or root, in Basic or AI mode."),
    "屏蔽词" to Help(
        "Replaces words you choose with a beep before your voice leaves the phone.",
        "A small speech model on the phone listens ahead, so your voice is held back for about a second. It works in Basic and AI mode, on the sound card and for \"record first, then play\". Speech mode simply leaves the words out. Sound that hasn't been checked is never sent: while the model loads or if it fails, the others hear silence.",
        "It understands English only. Longer, unusual words are caught more often than short ones. For names from other languages, write them the way an English speaker would."),
    "用哔声代替" to Help(
        "What the others hear in place of the word.",
        "On: a beep. Off: silence, which is less noticeable. AI voices always use silence, because they would turn the beep into a strange noise."),
    "统一“s”“sh”音（隐藏齿音特征）" to Help(
        "Gives everyone the same \"s\" and the same \"sh\".",
        "Where your \"s\" has its energy depends on your teeth and tongue, and other voice changes leave it alone. At 100 % the hiss of every \"s\" and \"sh\" is replaced by one standard noise, as loud as yours. Vowels and soft sounds like \"f\" stay as they are. Words stayed as clear as before in our test.",
        "It only takes away one clue: on its own a recogniser still knew everyone in our test, so use it on top of an anonymity profile. About 30 ms of delay, shared with the other resonance controls. Maximum privacy and \"Mask redundant voice traits\" turn it on."),
    "重建声音（全部重新合成）" to Help(
        "Makes your voice from scratch instead of changing it.",
        "Only three things from you get through: the pitch, the loudness in coarse steps, and which of 256 shared sound shapes, averaged from 26 strangers, come closest at each moment. The tone and the noise are newly made, so your breath, your vocal cords, your room and your microphone are gone, and there is nothing left to undo.",
        "It sounds less natural, and words get harder to understand. In our test a small recogniser misheard 27 % of the words instead of 10 %, and a speaker recogniser still knew 42 of 100 people. Best together with \"Replace pitch habits\" and \"Keep natural timbre\" at 100 %: then it knew 19 of 100 (guessing: 4), with 28 % of the words misheard. Moving the resonances a lot at the same time costs many more words. About 30 ms of delay."),
    "背景声警报" to Help(
        "Tells you when a sound around you could give away where you are.",
        "A small sound recogniser on the phone listens to your microphone for sirens, trains, dogs, bells and calls to prayer, music, aircraft, children, doorbells, phones and traffic. \"Warn me\": the phone vibrates and shows what it heard and when on the voice page, in the floating window and in the notification. The others still hear the sound. \"Mute until it's over\": the others hear silence while the sound is there and a few seconds longer. Your voice is held back for 1.2 s, so that the start of a loud sound usually stays out as well. A quieter sound is noticed only after 1 to 5 s; until then the others hear it. If the recogniser fails or the phone is too slow for it, only silence is sent and you are told.",
        "Don't rely on it alone. In a test on a PC with 8 recorded sounds under a voice, it noticed 7 when they were as loud as the voice or clearly quieter, but only 2 when they were faint. Six minutes of plain speech gave no false alarm. Humming or loud laughter can set it off. Bells, calls to prayer and aircraft weren't tested with real recordings. Speech mode sends only text, so there it only warns. It needs extra computing power, so an AI voice may stutter on a slower phone."),
    "alarm:要留意的声音" to Help(
        "Which sounds set off the alarm.",
        "Tap a sound to switch it on or off. All of them are on at first. The alarm ignores what is switched off, and then it isn't muted either.",
        "Switch off what is always around you and what says nothing about the place, such as music at home. Heavy rain can be mistaken for traffic."),
    "去掉笑声、咳嗽和叹气" to Help(
        "Replaces laughs, coughs, sneezes, sighs and throat clearing with silence.",
        "The voice changer turns them into a strange version of your own laugh, and people who know you may still recognise it. A small model on the phone listens ahead and takes out what is loud but isn't speech, so your voice is held back for about a second. In a test on a PC it removed 85 to 97 % of them and about 3 % of the speech. Works in Basic and AI mode, on the sound card, for recordings and for File voice conversion.",
        "A laugh that starts right after a word is heard for a moment. Singing or humming without clear words is removed too. Needs some extra computing power. With \"Bleep out words\" on as well, the delay stays the same."),
    "统一“p”“t”“k”力度（隐藏辅音习惯）" to Help(
        "Makes your p, t, k and the other voiceless consonants equally strong.",
        "How hard you say them is a habit, and changes of pitch or resonance leave it alone. At 100 % their loudness moves most of the way to one standard level. Vowels stay as they are.",
        "It is one small clue among many, so use it on top of an anonymity profile. About 30 ms of delay, shared with the other resonance controls. Maximum privacy and \"Mask redundant voice traits\" turn it on."),
    "去除房间回声（隐藏你所在的房间）" to Help(
        "Takes the echo of your room out of your voice.",
        "A bathroom, a bare kitchen and a furnished living room each leave their own tail after every word. That tells where you are and links calls made in the same place. The voice engine learns how fast your room falls silent and turns down whatever is only left over from the sound before, by up to 20 dB at 100 %. In simulated rooms the tail after a word became 12 to 14 dB quieter, and words stayed about as clear as before.",
        "The first 50 ms of echo stay, so a very bare room can still be heard a little. It needs a few seconds of speech to learn the room. About 30 ms of delay, shared with the other resonance controls. Maximum privacy turns it on."),
    "统一嗓音质感（隐藏气声和嘎吱声）" to Help(
        "Gives everybody the same vocal cords: no breathiness, no hoarseness, no creak.",
        "Your resonances stay yours, but the sound of the cords is made new: an even tone at your pitch with one standard amount of breath. Where your voice breaks into creak, the last normal pitch goes on.",
        "It may sound a little synthetic, and it costs some clarity: in our test a small recogniser misheard 19 % of the words instead of 11 %. A speaker recogniser still knew 90 of 100 people, so use it on top of an anonymity profile. With \"Rebuild the voice\" on, it only adds the part about creak. Not part of Maximum privacy. About 30 ms of delay."),
    "统一鼻音程度（隐藏鼻音习惯）" to Help(
        "Makes everybody sound about equally nasal.",
        "How much of your voice goes through your nose depends on your body and your accent, and a change of pitch leaves it alone. MicMask measures it on your vowels and moves it toward the average of 26 speakers. At 100 % the differences between those speakers shrank by a quarter to a half, and words stayed about as clear as before.",
        "It needs a few seconds of speech to learn your voice. It is one small clue among many, so use it on top of an anonymity profile. About 30 ms of delay, shared with the other resonance controls. Maximum privacy and \"Mask redundant voice traits\" turn it on."),
    "统一“m”“n”“l”“r”“z”力度（隐藏浊辅音习惯）" to Help(
        "Makes your m, n, l, r, v and z as strong as everybody else's.",
        "How far your voice drops in these sounds is a habit, and changes of pitch or resonance leave it alone. At 100 % their loudness moves most of the way to one standard level below the vowel next to them, and the hiss in a \"z\" becomes the same for all. Vowels stay as they are, and words stayed about as clear as before in our test.",
        "It evens out how strong they are, not how long: \"Shuffle sound timing\" covers that. It is one small clue among many, so use it on top of an anonymity profile. About 30 ms of delay, shared with the other resonance controls. Maximum privacy and \"Mask redundant voice traits\" turn it on."),
    "统一发音的开头和结尾（隐藏起音习惯）" to Help(
        "Gives everybody the same start and end of each sound.",
        "Whether you start words hard or softly, and whether your sentences end in creak or breath, is a habit, and changing pitch or resonance leaves it alone. At 100 % every sound fades in over the same 20 ms, and whatever trails more than 15 dB below the sound (creak, breath, a sigh) is faded out. An \"s\" or \"f\" at the end of a word is kept.",
        "Not measured against recognisers yet, and not part of Maximum privacy. No extra delay. A very quiet final \"m\" or \"n\" can be cut short; lower it if word endings get lost."),
    "用音频线接另一部手机" to Help(
        "Turns this phone into the microphone of another phone.",
        "You speak into this phone. The changed voice leaves through its headphone socket (or a USB-C adapter) and goes into the other phone, which makes the call. On the other phone a Y-splitter separates the plug: the cable goes into its microphone side, your headphones into its headphone side, so you hear the call there. It works with every app and with normal phone calls, because the other phone only sees a headset microphone. This phone uses its own built-in microphone. If the cable comes out of this phone or the app stops, the others hear silence, and nothing is played through the loudspeaker. Careful: if the plug comes out of the OTHER phone, that phone switches to its own microphone and the others hear your real voice.",
        "A plain cable is often not enough. A headphone socket is about a hundred times too loud for a microphone input, and many phones take it for a pressed headset button. Use an adapter called \"line to microphone\" or \"headset attenuator\" (about −40 dB). Switch off equaliser and Dolby on this phone. If you hear a hum, unplug the chargers."),
    "为通话优化" to Help(
        "Fits the sound to what a phone call can carry.",
        "A normal call over 2G or 3G (UMTS) only carries about 100 to 3400 Hz, an HD call up to about 6400 Hz; \"Own band\" lets you set both ends yourself. Everything else is cut off completely before it leaves this phone, and loud peaks are held down (6 dB unless you change the peak limit) so they can't distort the other phone's input. Your band is never made wider: if you set 700 to 1900 Hz, it stays 700 to 1900 Hz. Pitch, resonances, melody and timing of your changed voice stay exactly as they are.",
        "Choose \"Normal call\" if you're not sure. The network compresses every call after that, and nobody can switch that off: it removes changes above the band and adds a little noise of its own. Some phones and networks also make up higher tones so that a call sounds fuller. They make them from your changed voice: what was cut off never left this phone and can't come back."),
    "音频线音量" to Help(
        "How loud your voice goes into the other phone.",
        "A microphone input needs very little. Set this phone's media volume to about half. With a \"line to microphone\" adapter start at −10 dB, because the adapter already makes the sound quieter; without one start at −30 dB. Then raise the level until the others understand you well.",
        "Crackling or a harsh sound means it's too loud: then lower this level, not only the volume of the call. An overloaded input also makes sound outside your band, so rather a little too quiet than too loud."),
    "音频线最低频率" to Help(
        "The lowest frequency your own call band lets through.",
        "Only with \"Optimise for calls\" set to your own band. Everything below it is removed completely before it leaves this phone. Your output filter still applies: the band is never made wider than you set it there.",
        "Calls carry from about 100 Hz (2G/3G) or 80 Hz (HD). Higher values make a thinner voice."),
    "音频线最高频率" to Help(
        "The highest frequency your own call band lets through.",
        "Only with \"Optimise for calls\" set to your own band. Everything above it is removed completely, and it is at least 200 Hz above the lowest frequency.",
        "3400 Hz is what an ordinary call carries, 6400 Hz an HD call, 8000 Hz a wideband internet call. Above what the call carries, the network removes it anyway."),
    "音频线峰值上限" to Help(
        "How far loud peaks are held down before they go into the cable, in dB.",
        "In front of the band limit, so the limiter adds nothing outside your band. It can't be switched off: an overloaded microphone input on the other phone would make sound outside the band.",
        "−6 dB is the default. Lower it if the other phone still crackles even with a lower cable level."),
    "音频线缓冲" to Help(
        "How much sound waits before it goes into the cable, in milliseconds.",
        "It evens out the two clocks of this phone's sound and the cable. Shorter means less delay; if the sound breaks up, make it longer. Takes effect the next time you start.",
        "40 ms works on most phones. Slow or busy phones may need 80 to 120 ms."),
    "音频线输出口" to Help(
        "Which socket the cable is in, if this phone has more than one output connected.",
        "Automatic uses the headphone socket first, then a USB adapter. \"Only the headphone socket\" or \"Only USB\" never plays anywhere else; without that output it stays silent, never the loudspeaker. Takes effect the next time you start.",
        "Choose one when you charge or use a USB headset while the cable is in the headphone socket, or the other way round."),
    "情绪 · 风格 · 身体状况" to Help(
        "Layers that make you sound as if you were in a certain mood, speaking in a certain style or physically unwell.",
        "They are added on top of your sliders while active; the sliders keep their values and switching a layer off restores the voice exactly. One emotion, one style and any number of conditions can be combined.",
        "Speed and pause changes only work for recordings, because live speech cannot be played before you say it."),
    "情绪" to Help(
        "One mood for the voice.",
        "Tap to switch it on, tap again to switch it off. It shifts pitch, melody, loudness, breath and vocal effort the way that mood typically does.",
        "The intensity slider goes from 0% (no effect) to 150% (exaggerated)."),
    "说话风格" to Help(
        "One way of speaking, such as a newsreader or a whisper.",
        "Works like an emotion and can be combined with one.",
        "If the result is too much, lower the intensity before touching the sliders."),
    "口音（轻微）" to Help(
        "A light hint of an accent for your live voice.",
        "Only the vowels and the melody change a little. A real accent is not possible live on a phone.",
        "For a real one, use Speech mode with an imported voice that has that accent."),
    "口音" to Help(
        "Which accent the spoken voice has.",
        "It picks the first imported voice with that accent and makes it the default voice. The accent is read from the folder name."),
    "身体状况（可多选）" to Help(
        "Simulated physical states such as a cold, hoarseness or being out of breath.",
        "Several can be active together; their changes add up.",
        "Two or three at 60–80% usually sound more believable than one at 150%."),
    "强度" to Help(
        "How strongly the chosen layer is applied.",
        "0% = no effect, 100% = as designed, 150% = exaggerated. Double-tap the percentage to go back to 100%."),
    "声纹保护（防识别）" to Help(
        "The individual controls behind the anonymity profiles.",
        "They change the parts of a voice that recognition software measures: average pitch, melody and resonances.",
        "Start from a profile, then adjust here. Check the result with the anonymity check."),
    "匿名检测" to Help(
        "An on-device test of how much of your voiceprint is left after the change.",
        "A speaker-recognition model compares your real voice with the changed one. 0.35 or more = it would still say \"same person\"; below 0.20 = it would not. Nothing leaves the phone.",
        "It needs the voiceprint model file (import it on the AI page). It is the opinion of one recogniser, and it compares the same sentence before and after, so it tends to be on the strict side."),
    "音高变化" to Help(
        "How the pitch moves while you talk.",
        "Controls melody, vibrato, wobble and stress, independent of how high the voice is overall.",
        "Flat melody sounds robotic; a wide melody sounds lively or theatrical."),
    "发声方式" to Help(
        "How the vocal cords produce the sound.",
        "Adds breath, roughness, creak or distortion, or makes the voice softer or more pressed."),
    "共鸣与音色" to Help(
        "How the throat, mouth and nose colour the sound.",
        "Changes the perceived size of the speaker, plus bass, clarity, brightness and nasality.",
        "The formant and whisper controls add about 30 ms of delay, only while they are in use."),
    "音量与动态" to Help(
        "How loudness behaves over time.",
        "Evens out or exaggerates the difference between quiet and loud, adds trembling, and tames or boosts \"s\" sounds.",
        "Overall loudness is set with the volume gain above."),
    "语速、停顿与音长" to Help(
        "Speaking speed, the length of your pauses, and how long your vowels and consonants last.",
        "Speaking rate and pauses only affect \"record first, then play\": a live voice cannot be sped up because the words are not spoken yet. Vowel and consonant lengths work live too, within limits: a phrase can grow by at most 0.3 seconds, and the next pause gives the time back."),
    "环境与效果" to Help(
        "The room around the voice and special effects.",
        "Noise gate and filters clean up or narrow the sound; echo, reverb, chorus and lo-fi place it somewhere or distort it."),
    "单独调每个元音（a e i o u）" to Help(
        "Moves the resonances of one vowel only, the way you say \"a\" differently from \"i\".",
        "Each vowel has two controls: open (F1, how far the jaw opens) and front/back (F2, where the tongue is). They only act where the sound is close to that vowel; between two vowels both count a little, consonants are left alone. The app first learns where your vowels usually are, which takes about half a second of speech.",
        "Small moves of 1 to 3 semitones change your accent and articulation. Larger ones can turn one vowel into another. Adds about 30 ms of delay."),
    "单独调每个共振峰（F1–F4）" to Help(
        "Formants are the resonances of your throat and mouth. F1 and F2 decide which vowel is heard, F3 and F4 carry personal character.",
        "Each one has three controls: move it up or down (semitones), make it stronger or weaker (dB), and choose where it is centred (Hz).",
        "Small moves (±2) already change a voice. Beyond ±4 on F1 or F2, vowels may turn into other vowels."),

    // ================================================================== Basic mode: every slider (key = FxSpec label)
    "噪声门" to Help(
        "A gate that closes when you are not talking.",
        "Sound quieter than the threshold is muted. Further right = stricter: more background noise is removed, but soft word endings may be cut off.",
        "Raise it slowly until the hiss between words disappears, then stop."),
    "低切" to Help(
        "A filter that removes deep sounds.",
        "Everything below the chosen frequency is taken out: rumble, wind, table knocks. Higher values make the voice thinner.",
        "80–120 Hz is safe for most voices."),
    "胸腔共鸣（低频）" to Help(
        "Bass level of the voice.",
        "Right adds warmth and body, left makes the voice lighter and thinner.",
        "Too much sounds boomy, especially close to the mic."),
    "清晰度（中频）" to Help(
        "Level of the middle range, where most of speech lives.",
        "Right pushes the voice forward and makes words clearer, left makes it more distant.",
        "+2 to +4 dB helps on phone speakers."),
    "明亮度（高频）" to Help(
        "Treble level of the voice.",
        "Right adds air and crispness (and some hiss), left makes the sound darker and muffled."),
    "嘶吼 / 失真" to Help(
        "Overdrive, as on a guitar amplifier.",
        "Low values add grit and energy, high values turn the voice into a growl.",
        "10–20% is enough for an angry voice."),
    "压缩（动态范围）" to Help(
        "Automatic volume control that makes loud parts quieter and lifts the rest.",
        "Higher values make the voice even, dense and close, like radio. They also raise background noise.",
        "30–50% for a steady streaming voice."),
    "合唱" to Help(
        "Slightly delayed, wavering copies of your voice mixed in.",
        "Higher values sound like several people speaking together, or a robot at 100%."),
    "回声" to Help(
        "Repeats of what you said.",
        "Sets how loud the repeats are. 0% = none.",
        "Delay sets the spacing between repeats, feedback how many there are."),
    "延时" to Help(
        "The time between your voice and its echo.",
        "Short (60–100 ms) sounds metallic or doubled, long (300+ ms) gives separate repeats. Only audible while Echo is above 0%."),
    "反馈" to Help(
        "How much of each echo is fed back to create the next one.",
        "Low = one repeat, high = a long trail of repeats. Only audible while Echo is above 0%."),
    "混响" to Help(
        "The sound of a room around you.",
        "Higher values put you further away in a bigger-sounding space. 0% = dry.",
        "Room sets the size of the space."),
    "房间" to Help(
        "Size of the reverb space.",
        "Left = small room with a short tail, right = hall with a long tail. Only audible while Reverb is above 0%."),
    "总输出" to Help(
        "Final output level of the sound card, in decibels.",
        "Up is louder, down is quieter. A limiter keeps peaks from clipping."),
    "低音炮" to Help(
        "Extra deep bass, like a club subwoofer.",
        "Higher values boost everything below the sub-bass frequency.",
        "Phone speakers cannot play it; judge it on headphones."),
    "全损" to Help(
        "Deliberately bad audio quality.",
        "Higher values lower the sample rate and the number of loudness steps and narrow the sound, like a cheap old microphone."),
    "爆音" to Help(
        "An overloaded microphone.",
        "Amplifies the voice and cuts off the peaks hard. The further right, the more it crackles and blows out.",
        "It also gets louder. Lower the volume gain first."),
    "语调起伏" to Help(
        "How much the pitch goes up and down while you talk.",
        "0% = one flat note (robot), 100% = your natural melody, 200% = exaggerated.",
        "80% sounds more serious, 130% more lively."),
    "颤音深度" to Help(
        "Vibrato: a regular wave in the pitch, as singers use.",
        "Sets how far the pitch swings, up to ±1 semitone. 0 = off.",
        "Above 0.3 it is clearly audible in speech."),
    "颤音速度" to Help(
        "Speed of the vibrato wave.",
        "5–6 Hz sounds like singing, 2–3 Hz seasick, 8–9 Hz nervous. Only audible while vibrato depth is above 0."),
    "自然颤音（只在拉长的音上、速度会变）" to Help(
        "Makes the vibrato behave like a real singer's.",
        "A real vibrato only appears on a sound you hold, starts a moment after the sound begins, fades in, and its speed and depth drift a little. At 0 % the vibrato runs all the time at one fixed speed. At 100 % short syllables get none at all. Only does something while vibrato depth is above 0.",
        "Set the delay under Advanced. Speech has few long sounds, so at 100 % you mostly hear it at the ends of phrases and when you stretch a word."),
    "颤音出现前的时间" to Help(
        "How long a sound must last before natural vibrato starts.",
        "Counted from the start of each voiced sound; the vibrato then fades in over 0.2 s. Only used when natural vibrato is above 0.",
        "250 ms is typical for singing. Shorter values put vibrato on more syllables."),
    "音高抖动" to Help(
        "Small random errors in the pitch.",
        "Higher values make the voice unsteady: old, ill, scared or nervous.",
        "Real voices have a little of this; 10–20% stays natural."),
    "气声" to Help(
        "Breath noise that follows your voice.",
        "Higher values sound airy, soft or intimate, up to short of breath."),
    "耳语" to Help(
        "Replaces the vocal-cord sound with noise, which is what a whisper is.",
        "0% = normal voice, 50% = half whispered, 100% = full whisper with no pitch at all.",
        "It removes pitch and melody completely, so it also helps anonymity. Adds about 30 ms of delay."),
    "粗糙度（振幅抖动）" to Help(
        "Fast irregular loudness changes, called shimmer.",
        "Higher values sound rough and hoarse, like a sore throat or a smoker."),
    "气泡音（嘎吱声）" to Help(
        "Vocal fry: the low creak at the bottom of the voice.",
        "Higher values add more creak, as when you are tired or have just woken up."),
    "假声" to Help(
        "Falsetto: the light, high register above your normal voice.",
        "Raises the pitch by the falsetto jump (Advanced) but leaves your throat resonances where they were, because falsetto changes the vocal cords, not the throat. The sound also gets thinner, darker and more breathy. At 50 % you get half the jump and half the colour.",
        "Adds about 30 ms of delay. The jump comes on top of the pitch slider, so lower that one if the voice gets too high."),
    "假声音高跳跃" to Help(
        "How far falsetto lifts the pitch at 100 %, in semitones.",
        "Most people's falsetto sits about 7 to 12 semitones above their speaking voice. Scaled by the falsetto amount."),
    "发音开头（气声 ↔ 硬起音）" to Help(
        "How each sound starts after a pause.",
        "Right is a hard start: the first 15 ms are up to twice as loud, like a sharp attack in the throat. Left is a breathy start: the voice rises more slowly and starts with a puff of breath.",
        "Works on the finished sound, so it costs no delay. A new sound starts after at least 60 ms of near silence."),
    "发音结尾（气声 ↔ 嘎吱声）" to Help(
        "How each sound ends.",
        "Right adds creak: once a sound has dropped 6 dB below its loudest part, it breaks into slow irregular pulses, as many people do at the end of a sentence. Left lets the end trail off in breath.",
        "No extra delay. For hiding your own ending habit, use \"Standard starts and ends\" under voiceprint protection instead."),
    "发声力度（柔和 ↔ 用力）" to Help(
        "How hard the voice is pushed.",
        "Left is soft and relaxed with less treble, right is pressed and tense with more treble.",
        "It changes the character, not the actual volume."),
    "泛音丰富度" to Help(
        "Extra overtones generated in the treble.",
        "Higher values make a dull voice sound richer and brighter."),
    "共振峰（声道长度）" to Help(
        "Moves all resonances of the throat and mouth together, as if the speaker were bigger or smaller.",
        "Right = smaller, younger, more female. Left = bigger, deeper, more male. The pitch does not change.",
        "±2 to ±3 is believable. Adds about 30 ms of delay while in use."),
    "保留原声音色" to Help(
        "Keeps your throat resonances in place when the pitch is shifted.",
        "0% = resonances move with the pitch (chipmunk or giant), 100% = only the pitch changes and the voice stays human.",
        "40–70% is a good range for changing gender. For anonymity keep it low: your resonances are part of your voiceprint. It compensates the pitch slider and emotions, not the pitch-habit replacement."),
    "元音 a：张嘴（F1）" to Help(
        "How open the \"a\" in father sounds.",
        "Up moves its first resonance higher, which sounds like a more open mouth; down sounds more closed. Only where the sound is close to this vowel."),
    "元音 a：舌位前后（F2）" to Help(
        "Whether the \"a\" in father sounds further front or back in the mouth.",
        "Up moves its second resonance higher (tongue further forward, brighter); down moves it lower (further back, darker). Only where the sound is close to this vowel."),
    "元音 e：张嘴（F1）" to Help(
        "How open the \"e\" in bed or say sounds.",
        "Up moves its first resonance higher, which sounds like a more open mouth; down sounds more closed. Only where the sound is close to this vowel."),
    "元音 e：舌位前后（F2）" to Help(
        "Whether the \"e\" in bed or say sounds further front or back in the mouth.",
        "Up moves its second resonance higher (tongue further forward, brighter); down moves it lower (further back, darker). Only where the sound is close to this vowel."),
    "元音 i：张嘴（F1）" to Help(
        "How open the \"ee\" in see sounds.",
        "Up moves its first resonance higher, which sounds like a more open mouth; down sounds more closed. Only where the sound is close to this vowel."),
    "元音 i：舌位前后（F2）" to Help(
        "Whether the \"ee\" in see sounds further front or back in the mouth.",
        "Up moves its second resonance higher (tongue further forward, brighter); down moves it lower (further back, darker). Only where the sound is close to this vowel."),
    "元音 o：张嘴（F1）" to Help(
        "How open the \"o\" in more sounds.",
        "Up moves its first resonance higher, which sounds like a more open mouth; down sounds more closed. Only where the sound is close to this vowel."),
    "元音 o：舌位前后（F2）" to Help(
        "Whether the \"o\" in more sounds further front or back in the mouth.",
        "Up moves its second resonance higher (tongue further forward, brighter); down moves it lower (further back, darker). Only where the sound is close to this vowel."),
    "元音 u：张嘴（F1）" to Help(
        "How open the \"oo\" in food sounds.",
        "Up moves its first resonance higher, which sounds like a more open mouth; down sounds more closed. Only where the sound is close to this vowel."),
    "元音 u：舌位前后（F2）" to Help(
        "Whether the \"oo\" in food sounds further front or back in the mouth.",
        "Up moves its second resonance higher (tongue further forward, brighter); down moves it lower (further back, darker). Only where the sound is close to this vowel."),
    "F1 频率（张嘴程度）" to Help(
        "First resonance, around 250–1000 Hz. It follows how far the mouth is open.",
        "Right sounds more open (towards \"ah\"), left more closed (towards \"ee\" or \"oo\")."),
    "F2 频率（舌位）" to Help(
        "Second resonance, around 800–2500 Hz. It follows the tongue.",
        "Right moves the tongue forward (brighter, towards \"ee\"), left moves it back (darker, towards \"oo\")."),
    "F3 频率（唇形 / 喉部）" to Help(
        "Third resonance, around 1800–3500 Hz, shaped by lips and throat.",
        "Changes personal character more than the vowels. Left gives a slight \"r\" colour."),
    "F4+ 频率（高频共振）" to Help(
        "Fourth resonance and everything above it.",
        "Carries a lot of personal character and hardly affects which words are understood, so it is useful for disguise."),
    "F1 强度" to Help("Loudness of the first resonance.", "Right makes the voice fuller, left thinner and hollow."),
    "F2 强度" to Help("Loudness of the second resonance.", "Right makes vowels more distinct, left makes speech more mumbled."),
    "F3 强度" to Help("Loudness of the third resonance.", "Right adds presence and clarity, left makes the voice more distant."),
    "F4+ 强度" to Help("Loudness of the upper resonances.", "Right adds brightness and detail, left muffles the voice as if through cloth."),
    "共振峰清晰度" to Help(
        "How sharply the resonances stand out.",
        "Below 100% they blur (mumbling), above 100% they become sharper (over-articulated, slightly ringing)."),
    "鼻音（鼻塞 ↔ 鼻音重）" to Help(
        "How much of the sound goes through the nose.",
        "Left = blocked nose, as with a cold. Right = talking through the nose."),
    "穿透力（约 3 kHz）" to Help(
        "The ring around 3 kHz that lets trained voices carry.",
        "Right cuts through noise better but can get sharp, left is softer and more distant."),
    "颤抖（音量起伏）" to Help(
        "A regular wobble in loudness.",
        "Higher values sound like shivering, crying or an old voice."),
    "齿音（去齿音 ↔ 加强）" to Help(
        "Level of \"s\" and \"sh\" sounds.",
        "Left tames hissing \"s\" sounds, right makes them crisper (ASMR style)."),
    "语速" to Help(
        "Playback speed of a recording, without changing its pitch.",
        "Below 100% is slower, above is faster. Recordings only."),
    "停顿长度" to Help(
        "Length of the silences between words and sentences.",
        "Below 100% shortens them (hurried), above lengthens them (thoughtful). Recordings only."),
    "金属感（环形调制）" to Help(
        "Multiplies the voice with a steady tone.",
        "Higher values sound metallic and alien, the classic film-robot effect."),
    "环形调制频率" to Help(
        "Pitch of the tone used for the metallic effect.",
        "Low (20–60 Hz) rattles, high (150+ Hz) rings like a bell. Only audible while Metallic is above 0%."),
    "高切（电话 / 收音机）" to Help(
        "A filter that removes high sounds.",
        "Everything above the chosen frequency is taken out. About 3400 Hz sounds like a phone line. Far right = off.",
        "Recognition software also uses high frequencies, so a lower cut gives it a little less to work with."),
    "低频频点" to Help("Where the bass control works.", "Chest resonance boosts or cuts everything below this frequency.", "Lower for deep male voices, higher for light voices."),
    "中频频点" to Help("Centre of the mid band.", "Clarity boosts or cuts around this frequency.", "500 Hz sounds boxy, 1500 Hz clear, 3000 Hz sharp."),
    "中频 Q 值" to Help("Width of the mid band.", "Low = a wide, gentle change; high = only a narrow band around the centre."),
    "高频频点" to Help("Where the treble control works.", "Brightness boosts or cuts everything above this frequency."),
    "噪声门释放" to Help(
        "How fast the gate closes after you stop talking.",
        "Short = closes at once (may clip word endings), long = fades out gently (lets more room noise through)."),
    "压缩起音" to Help("How fast compression reacts to a loud sound.", "Short catches every peak, long lets the start of words punch through."),
    "压缩释放" to Help("How fast compression lets go afterwards.", "Short sounds dense and may pump, long is smoother."),
    "合唱速度" to Help("Speed of the chorus movement.", "Slow is a gentle wave, fast is a wobble. Only audible while Chorus is above 0%."),
    "合唱深度" to Help("How far the chorus copies drift.", "Low is subtle, high sounds out of tune. Only audible while Chorus is above 0%."),
    "混响预延迟" to Help("Gap between your voice and the start of the reverb.", "Longer keeps words clear and makes the space feel bigger."),
    "混响音色（暗 ↔ 亮）" to Help("Tone of the reverb.", "Left = soft, carpeted room. Right = tiled, bright room."),
    "低音炮频点" to Help("Upper limit of the sub-bass boost.", "Everything below this frequency is boosted by Sub bass."),
    "音高检测下限" to Help(
        "The lowest voice pitch the tracker looks for.",
        "Intonation, fry, emphasis and pitch-habit replacement rely on this tracker.",
        "Lower it for very deep voices; raise it if rumble is mistaken for a voice."),
    "音高检测上限" to Help(
        "The highest voice pitch the tracker looks for.",
        "Raise it for children or shouting, lower it if the pitch suddenly jumps an octave up."),
    "情绪音高偏移" to Help("How far an emotion, style or condition moves your pitch.", "Set by the layer you choose, not by a slider. It is added to the pitch slider."),
    "语调跟随平滑" to Help(
        "How quickly melody changes are followed.",
        "Short follows every syllable, long glides between them (drawling, drunk, sing-song)."),
    "抖动速度" to Help("How often the random pitch error changes.", "Slow = swaying, fast = trembling. Only audible while pitch jitter is above 0%."),
    "变调颗粒（越小延迟越低）" to Help(
        "Length of the sound pieces the pitch shifter works with.",
        "Small = less delay but rougher, especially for deep voices. Large = smoother but more delay.",
        "Keep 40 ms unless delay bothers you."),
    "气声频段" to Help("Centre of the added breath noise.", "Low sounds like wheezing, high like an airy whisper."),
    "粗糙速度" to Help("Speed of the roughness.", "Slow = fluttering, fast = raspy."),
    "力度转折频率" to Help("The point vocal effort tilts around.", "Above it treble is raised or lowered, below it the opposite happens."),
    "泛音起始频率" to Help("Where added overtones begin.", "Lower adds warmth and grit, higher only adds air."),
    "F1 位置" to Help("Where the app starts looking for your first resonance.", "The F1 controls follow your real resonance as you speak; this is the centre of the range it is searched in.", "Men are typically around 500 Hz, women and children higher."),
    "F2 位置" to Help("Where the app starts looking for your second resonance.", "The F2 controls follow your real resonance as you speak; this is the centre of the range it is searched in.", "Men are typically around 1500 Hz, women and children higher."),
    "F3 位置" to Help("Where the app starts looking for your third resonance.", "The F3 controls follow your real resonance as you speak; this is the centre of the range it is searched in."),
    "F4 位置" to Help("Where the app starts looking for your fourth resonance.", "Everything above follows the F4+ settings."),
    "鼻音频点" to Help("Centre of the nasal resonance.", "Lower sounds like a big nose or a horn, higher like a child with a cold."),
    "穿透力频点" to Help("Centre of the projection ring.", "Around 2800 Hz suits low voices, 3200 Hz high voices."),
    "颤抖速度" to Help("Speed of the loudness wobble.", "2–3 Hz = panting, 5–6 Hz = trembling, 9+ Hz = shivering. Only audible while tremolo is above 0%."),
    "齿音频点" to Help("Where \"s\" sounds are detected.", "Lower for deep voices, higher for bright ones."),
    "元音长度" to Help(
        "How long your vowels last.",
        "Above 100 % vowels get longer, below shorter, without changing the pitch. It repeats or leaves out single vibrations of the voice, at most one every 10 ms. Live, the time a phrase gains comes back in the next pause, so pauses get shorter; shorter vowels make the pauses longer instead.",
        "Live, a phrase can grow by at most 0.3 s before it keeps its length until the next pause. Vowel length is part of your speaking rhythm, so changing it hides that rhythm too."),
    "辅音长度" to Help(
        "How long hissing and other consonants last.",
        "Above 100 % sounds like s, f and sh get longer, below shorter. Short bursts like p, t and k are never doubled or left out. Live, the time comes back in pauses, like vowel length."),
    "最短停顿" to Help("Silences shorter than this are left alone.", "Keeps the tiny gaps inside words intact when pause length is changed. Recordings only."),
    "语尾升降（下降 ↔ 上扬 / 疑问）" to Help(
        "Pitch movement towards the end of each phrase.",
        "Left falls (certain, tired, commanding), right rises (questions, uptalk)."),
    "重音强调（越响音越高）" to Help("Links pitch to loudness.", "The louder a syllable, the higher it goes. Makes stressed words stand out."),
    "音量起伏（平淡 ↔ 夸张）" to Help(
        "Difference between your quiet and loud moments.",
        "0% = everything equally loud, 100% = natural, 200% = dramatic."),
    "破音（声音断裂）" to Help("Random short jumps to a higher pitch.", "Higher values crack more often, as in puberty or when crying."),

    // ---- voiceprint protection
    "McAdams 变形（100% = 关）" to Help(
        "A known voice-anonymisation method that bends the resonances of your voice unevenly.",
        "100% = off. Below 100% moves them up, above 100% down. The further from 100%, the less it sounds like you, and the less natural.",
        "70–85% or 115–130% is the useful range. On its own it fools a recogniser only a little; combine it with pitch-habit replacement. Adds about 30 ms of delay."),
    "通用嗓音（抹去个人音色）" to Help(
        "Pulls the average tone colour of your voice towards a generic speaker.",
        "0% = your own colour, 100% = fully replaced. It needs a second or two of speech to learn your average.",
        "It changes what people hear. In our measurement it hardly affected the recogniser, so do not rely on it alone. Adds about 30 ms of delay."),
    "替换音高习惯（平均音高与起伏）" to Help(
        "Replaces how high you usually speak and how much your pitch moves.",
        "0% = your own habits, 100% = the target average and range below. At 100% the pitch slider no longer has any effect.",
        "This is the strongest single control for anonymity, because everybody ends up with the same average pitch."),
    "目标平均音高" to Help(
        "The average pitch the voice is moved to.",
        "About 110–120 Hz sounds male, 165 Hz neutral, 200–220 Hz female.",
        "Choose a value well away from your own pitch: the bigger the move, the harder you are to recognise. With an AI voice, choose what suits that voice."),
    "目标音高起伏" to Help(
        "How lively the replaced melody is, in semitones.",
        "Low = monotone, high = expressive. 2–3 is normal speech."),
    "每次换一个完全不同的嗓音" to Help(
        "Every session (each start of voice changing, or each recording) uses one of five clearly different voices, from deep to high, drawn at random, plus a small random change on top.",
        "It overrides the pitch habits, voice size and McAdams settings above. Two sessions get the same base voice only 1 time in 5.",
        "Makes separate calls or recordings harder to link to each other: in our test a recogniser matched two sessions of the same person 23 % of the time, against 38 % with the random voice alone (guessing: 4 %). The Unlinkable profile adds emotion masking and a phone band: the recogniser named the right person 10 % of the time, and linked sessions 23 % of the time."),
    "每次随机嗓音" to Help(
        "Adds a small random change of resonance, pitch and tone that is drawn anew for every session.",
        "0% = the same voice every time, 100% = clearly different each time you press Start.",
        "Makes it harder to tell that two calls came from the same person."),
    "不可还原（无法反推出真实声音）" to Help(
        "Makes the change impossible to undo. Pitch and resonance shifts alone are a known transform: someone who knows the profile can run it backwards and get close to your real voice.",
        "Three things nobody can reverse: at every new sentence the resonances, the McAdams warp and the pitch move by a secret random amount (from the phone's secure random generator, never stored), the fine detail of the voice above about 1.5 kHz is replaced by noise shaped like your speech, and the small wobble of your pitch is smoothed away.",
        "Combine it with the other voiceprint controls: on its own it changes little. In our test (26 people, Medium strength) an attacker who knew the settings and your real average pitch undid everything: the recogniser then named the right person 19 % of the time with the Irreversible profile, exactly as often as before the attack, but 54 % of the time with the ordinary Balanced profile (guessing: 4 %). The voice changes slightly from sentence to sentence and sounds a little breathier. Adds about 30 ms of delay."),
    "隐藏麦克风特征（每次随机音色）" to Help(
        "Every phone and microphone colours sound in its own way, and that colouring can tie recordings and calls to one device.",
        "Adds five random, gentle boosts and cuts between 200 Hz and 6 kHz (up to ±5 dB at 100 %), drawn from the phone's secure random generator each time you start, and never stored. Your device's own colouring is buried under a different one every session.",
        "30–60 % changes the sound only slightly. Combine with Random voice each session for calls that should not be linked."),
    "去除背景声（隐藏你在哪里）" to Help(
        "Takes steady background sound out of your voice: fans, traffic, fridges, air conditioning, room tone.",
        "Background sound tells where you are, and the same room's noise links recordings made there. The voice engine follows the noise floor in every frequency band and lowers whatever stays at it, by up to 20 dB at 100 %. Changing sounds (voices, music, a dog) are not removed.",
        "Starts the voice engine, about 30 ms of delay. Very high values can make quiet word endings watery; 50–80 % is a good start."),
    "去除呼吸声和口腔杂音" to Help(
        "Turns down breaths, lip smacks, sighs and other small mouth sounds between your words.",
        "They are personal and often carry your mood. After 120 ms without voice, anything more than 18 dB below your speaking level is lowered by up to 20 dB; the moment you speak again it opens within 5 ms.",
        "The first 120 ms of a breath still passes. Very soft speakers may lose the quietest word endings at 100 %."),
    "统一发音方式（隐藏元音习惯）" to Help(
        "Pulls the resonances of each vowel toward your own average, so your vowels sound less like yours.",
        "How wide you open your mouth and how far forward you place your vowels is a personal habit that speaker recognition uses. At 100 % F1–F3 sit at their averages; at 30–50 % the vowels stay clear but less individual.",
        "High values make speech sound mumbled and harder to follow. Starts the voice engine, about 30 ms of delay."),
    "音高压缩（隐藏音高突变）" to Help(
        "Compresses your pitch the way a volume compressor compresses loudness: every movement away from your average pitch shrinks, sudden jumps included.",
        "Mood shows most in how far and how fast your pitch moves. Measured on 26 voices: at 80 % the range of the pitch fell from 3.3 to 1.2 semitones and sudden jumps from 2.3 to 0.7. Your average pitch stays your own. \"Intonation range\" does the same more slowly and lets quick jumps through.",
        "60–80 % sounds calm, 100 % like a monotone. For loudness use \"Compression\" under Loudness & dynamics: at 100 % a 12 dB louder outburst came out about 1 dB louder."),
    "中性语调和音量（隐藏旋律与重音）" to Help(
        "Flattens your own melody and puts a made-up one in its place, so stress and mood no longer come through.",
        "The new melody is drawn from the phone's secure random generator: a slow fall over each sentence with small accents. Loudness swings are evened out at the same time.",
        "Stress lands on random words, so it can sound a little odd. Not measured against recognition software yet."),
    "打乱发音时长（隐藏说话节奏）" to Help(
        "Makes single sounds and pauses a little longer or shorter at random. How long you hold each sound is personal and gives away hurry and mood.",
        "Every 40–80 ms a tiny piece is repeated or left out; the pitch stays the same and no word is cut.",
        "Adds 0–0.1 s of delay that keeps changing. On its own it doesn't hide your rhythm: a program that hears only the rhythm still named the right person in 71 % of cases instead of 73 %. For that, use Settings → Speaking rhythm."),
    "隐藏声带特征" to Help(
        "Scrambles the exact shape of each pulse of your vocal cords without changing how the voice sounds.",
        "The pulse shape is the same in every part of the spectrum, so it survives filters. New secret values are drawn in every pause.",
        "No extra delay, and you should hardly hear it. Not measured against recognition software yet."),
    "人工静音（停顿里只有同样的轻微噪声）" to Help(
        "Between words the others hear the same faint, artificial hiss instead of your room.",
        "The sound is closed completely 120 ms after your voice stops and a constant noise at about −60 dB takes its place.",
        "Loud noises in a pause still pass. Very soft word endings can be cut."),
    "去除“嗯”“呃”" to Help(
        "Mutes long, steady \"um\" and \"uh\" sounds.",
        "A sound that starts after a pause and keeps its pitch, loudness and colour for 0.2 s is muted until it changes. Its first 0.2 s are still heard.",
        "It makes mistakes in both directions: a drawn-out \"so…\" can vanish, and a lively \"um\" can stay."),
    "遮蔽重复的声音特征" to Help(
        "Your voice repeats the same information in several places. Mood is in melody, loudness, brightness and speed; who you are is also in sound lengths, the pulse of your vocal cords and your vowels. Changing or filtering one of them leaves the others. This switch covers the ones a new voice colour leaves alone.",
        "On top of the voice you use, it turns these up: Neutral melody and loudness 100 % (includes full pitch compression), Compression 100 %, Emotion masking 100 %, Shuffle sound timing 100 %, Hide your vocal cords, Artificial silence, Standard s-sounds, Standard consonants, Standard voiced consonants and Standard nasality 100 %, and Normalise articulation 40 %. Basic voices, the sound card and AI voices get all of it (on an AI voice it works on what the model made), Speech mode only the compression. Your own sliders are not changed.",
        "Adds up to 0.1 s of delay for the timing plus about 30 ms. It does not change who you sound like: a speaker recogniser still knew about 60 of 100 people, so combine it with an anonymity profile. It costs clarity: a small speech recogniser misheard more than half of the words (11 % without)."),
    "最大隐私" to Help(
        "One switch for every protection, on top of the voice you are using.",
        "Basic voices and effects: irreversible change and emotion masking go to 100%, plus a new random variation each session, hidden microphone character, background, room echo, breath and hum removal, shuffled pauses, and everything in \"Mask redundant voice traits\". AI voices: your pitch habits are replaced, and all of the above works on what the model made. Your own sliders are not changed, and anything you already set higher stays higher.",
        "The voice gets breathier and harder to understand, most of all for software. It cannot hide your words, your accent, your phone number or your account. For a natural voice use an AI voice or Speech mode."),
    "打乱停顿节奏" to Help(
        "Makes every pause between your phrases a little longer or shorter, at random.",
        "How long you pause and how you time your phrases is personal. The Basic voice changer runs its output through a short delay that changes only while you are silent: at each pause it moves toward a new secret length between 0 and 0.25 s, stretching or shortening the silence. Your words themselves are never cut or sped up. Basic voices, the sound card and AI voices.",
        "Adds between 0 and 0.25 s of delay, different from pause to pause. On its own it doesn't hide your speaking rhythm: in our measurement a program recognised people by it just as often as before. For that, use Settings → Speaking rhythm. Leave it off when every millisecond counts (games, music)."),
    "去除电源嗡声" to Help(
        "Removes the hum of the mains power (50 or 60 Hz and its first harmonics) from what the other side hears and from recordings.",
        "That hum drifts by tiny amounts that grid operators log. Matching a recording's hum against those logs can tell when, and roughly where, it was made. Narrow notches take the hum out in every mode; the Basic voice changer removes it before its pitch shifter, which would otherwise move it.",
        "Costs nothing you can hear in a voice. Most useful near chargers, laptops on mains, fridges, fluorescent lights and cheap USB audio."),
    "预设强度" to Help(
        "How strongly every built-in voice and anonymity profile is applied: Light, Medium (as designed) or Strong.",
        "Light moves every setting about half as far from your own voice, Strong about half as far again. Pitch shifts, voice size, McAdams, effects and the irreversible changes all scale; filter edges, speeds and musical notes stay as the profile sets them. The voice in use switches at once.",
        "The shields under each voice are measured for the chosen strength: 26 people's recordings were changed, then a speaker recogniser had to name the person, both straight away and after an attacker undid the profile's known settings. The worse result counts. ○ = still recognised most of the time."),

    // ================================================================== AI mode
    "AI 变声" to Help(
        "Turns your voice into another voice with an AI model (RVC) running on this phone.",
        "Start sends the changed voice to the target apps. The model keeps your words and timing and replaces the timbre.",
        "Needs a voice model and the base models, and adds a quarter to half a second of delay. Hold the button below Start to record and hear yourself."),
    "普通变声" to Help(
        "Changes your own voice with signal processing: pitch, resonance, breath and effects.",
        "Start sends the changed voice to the target apps. No model is needed, the delay is tiny and every characteristic can be adjusted below.",
        "Hold the button below Start to record and hear yourself."),
    "虚拟声卡" to Help(
        "A mixing desk for your real voice: reverb, echo, equaliser, compressor.",
        "Does not change who you sound like, only how the sound is processed.",
        "Use Basic or AI if you want a different voice. This mode gives no anonymity."),
    "语音转写变声" to Help(
        "Your speech is turned into text and read out by a synthetic voice.",
        "The other side hears only the synthetic voice, never your microphone.",
        "The most anonymous mode, because nothing of your voice is sent. It answers a sentence late and may mishear words."),
    "音高偏移" to Help(
        "How far your pitch is moved before the AI voice speaks, in semitones.",
        "Match it to the voice: man → female voice about +12, same gender 0, woman → male voice about −12. The three buttons set these values.",
        "If the voice sounds squeaky or hollow, move 1–3 semitones towards 0. It has no effect while pitch habits are replaced at 100%."),
    "后期效果" to Help(
        "Runs the AI voice through a second stage.",
        "None = the AI voice as it is. Basic = adds the effect part of your Basic page (EQ, dynamics, space; no pitch or voice character). Sound card = adds the sound card settings.",
        "Changes on those pages are heard at once."),
    "档位" to Help(
        "How much sound the AI works on at a time.",
        "Short tiers react faster but need a fast phone: 0.25 s, 0.2 s (Low latency) and 0.15 s (Fastest) reuse the standard model and run it more often, so they cost about 20 %, 50 % and 100 % more computing than 0.3 s. Long tiers (0.5 s) are easier on the phone but answer later. Auto tests your phone and picks one.",
        "If the voice stutters, choose 0.5 s. For the short tiers, Pitch algorithm: FCPE (lighter than RMVPE) leaves more room; when a short tier can't keep up it falls back to 0.3 s by itself."),
    "显示延迟数值" to Help("What the status line shows while the voice changer runs.", "On = exact milliseconds. Off = just \"Smooth\" or \"Slow\"; long-press the line to see the numbers for 5 seconds."),
    "特征线程" to Help(
        "CPU threads for the step that works out what you are saying.",
        "More can be faster, up to the number of fast cores; too many slow everything down.",
        "Leave it at 3 unless Benchmark suggests otherwise."),
    "合成线程" to Help(
        "CPU threads for the step that creates the new voice.",
        "More can be faster, up to the number of fast cores; too many slow everything down.",
        "Leave it at 4 unless Benchmark suggests otherwise."),
    "静音门限" to Help(
        "Sound quieter than this is treated as silence and not sent to the AI.",
        "Right removes more background noise but may swallow quiet words. Left lets everything through.",
        "Default −60 dB. Lower it if words go missing."),
    "检索比例（index）" to Help(
        "How much the AI looks up similar sounds from the voice's own training recordings.",
        "Higher = closer to the target voice and less of your accent and your own features leaking through, but pronunciation may blur.",
        "Default 0.30. For anonymity use 0.75 or more. Needs an .index file that belongs to the voice."),
    "无声段保护" to Help(
        "Protects consonants and breathing from the index lookup.",
        "Lower = more protection and clearer consonants. 0.50 = off.",
        "Protected parts keep more of your own sound, so anonymity is better at 0.50. No effect when the index ratio is 0."),
    "输入降噪" to Help("Removes noise (fan, hum, keyboard) before the AI hears it.", "Stops the model from turning noise into singing or mumbling.", "Try it in noisy rooms; leave it off in quiet ones."),
    "降噪方式" to Help("How the noise is removed.", "\"AI denoise\" recognises speech and also removes keyboard and street noise. \"Lightweight\" only removes steady noise and needs less computing power.", "If the phone can't keep up, the app falls back to Lightweight by itself."),
    "保留原声" to Help("How much of the untouched sound stays in.", "More keeps breath and soft \"s\" sounds complete, but also more of the noise.", "25 % is a good start; use at least 20 % if other people are talking in the background."),
    "输出降噪" to Help("Removes hiss from the finished AI voice.", "Cleaner sound, but it may become slightly dull."),
    "检索条数上限（导入时）" to Help(
        "How many entries of an .index file are kept when you import it.",
        "More entries sound closer to the original voice and use more memory, about 30 MB per 10,000.",
        "Only applies to files imported after the change."),
    "声码器" to Help(
        "The last step of the AI, which turns its result into sound.",
        "Auto tests the CPU methods (and the NPU, if its component is installed) and uses the fastest. ORT = standard, NEON = optimised CPU code, NPU = Snapdragon AI chip, GPU = the graphics chip, on any brand. With GPU or NPU the other half of the AI has the CPU for itself.",
        "Run Benchmark once: it compares everything with both halves of the AI working and keeps the fastest. The GPU isn't always faster, and it can warm the phone."),
    "细化步数" to Help(
        "How often a cloned voice is polished before you hear it.",
        "Every 120 ms piece of sound is refined in 3, 2 or 1 steps. Three sound best; each step less saves computing time. Auto starts with what this phone manages, takes one step away before the sound breaks up and adds it again after a calm minute.",
        "Fix it at 3 for the best sound on a fast phone, or at 1 if the voice still stutters. It works while the voice changer runs."),
    "音高算法" to Help(
        "The method used to read the pitch of your voice.",
        "RMVPE is the most reliable. FCPE is about four times faster with slightly different pitch and needs its own model file.",
        "Switch back to RMVPE if a voice sounds off."),
    "HuBERT / 音高用 NPU" to Help("Runs speech and pitch analysis on the phone's AI chip.", "Can free the CPU. The first time, the models are prepared on the phone: 10–40 seconds, and about 0.4 GB of storage on Snapdragon or 1.2 GB on Dimensity. It stays on the CPU if that is faster or the check fails."),
    "NPU 组件" to Help("Qualcomm's library that lets the app use the AI chip.", "Without it the NPU options fall back to the CPU. This offline build imports it from a file instead of downloading it."),
    "响度跟随" to Help("Makes the AI voice follow your own loudness.", "0 = the AI decides, 1 = exactly as loud or quiet as you are.", "Raise it if whispers come out too loud."),
    "共振峰" to Help("Makes the AI voice sound thinner or thicker without changing its pitch.", "Right = thinner, brighter, smaller speaker. Left = thicker, deeper, bigger speaker."),
    "共振峰算法" to Help("How the formant slider above is calculated.", "PSOLA only touches voiced sounds and costs no delay. Envelope also covers consonants, but needs more CPU and adds about 30 ms."),
    "相位锁定" to Help("Lines up the pieces of sound the AI produces.", "Can remove a faint ticking between pieces. Switching reloads the model."),
    "高频补全" to Help("Adds the high tones that cloned voices lack.", "Cloned voices stop at 8 kHz and sound a little dull. This fills in what is above, live and for files. Live it adds about 0.1 seconds of delay and some CPU load; a phone that can't keep up changes to a lighter way by itself.", "Needs a small extra model. The app asks for the file, and the links page says where to get it."),
    "sr:引擎" to Help("Which model fills in the high tones.", "LavaSR sounds better, NovaSR is much smaller and lighter. Automatic starts with LavaSR and steps down if the phone can't keep up."),
    "LavaSR 精度" to Help("Which LavaSR file is used.", "fp16 sounds better, int8 saves power. Automatic uses int8 live and fp16 for files. A change counts from the next time voice changing starts."),
    "首句缓冲保护" to Help("Keeps a little more sound in reserve during silence.", "Helps if the first words after a pause are cut off. Adds a short delay at the start of a sentence."),
    "NEON 合并计算" to Help("Combines several calculation steps of the NEON vocoder into one.", "May reduce stutter. The result is checked first and the normal method is used if it differs."),
    "实验：CPU／NEON 联合测速（默认不需要）" to Help(
        "A longer speed test that tries combinations of threads, cores and vocoder.",
        "Uses the smoothest combination for this voice and these settings. Stop the voice changer first.",
        "If it gets worse, clear the result to return to automatic."),
    "调度方式" to Help(
        "How the AI work is spread over the processor cores.",
        "Auto uses what works best for your chip family. The other two force one of the known strategies.",
        "Only change it to track down stuttering."),
    "输入积压处理" to Help(
        "What happens when the phone cannot keep up and sound piles up.",
        "Off = nothing is skipped and the delay grows. 1.5 or 3 blocks = pauses are shortened first, then the oldest speech is dropped."),
    "推理绑大核（允许测速比较核心分配）" to Help("Keeps the AI on the fast processor cores.", "Usually smoother but warmer. Off = Android decides."),
    "性能提示收紧目标（ADPF）" to Help("Asks Android to keep the processor fast.", "On = fewer slowdowns, more heat. Off = Android saves more power."),
    "NPU 校验不够时退 NEON" to Help("What to do if the AI chip's result is slightly inaccurate.", "On = use the more accurate NEON method if the phone is fast enough. Only matters with the NPU vocoder."),
    "音色独立配置" to Help(
        "Remembers settings separately for every voice.",
        "On = pitch, gain, formant, index and so on switch together with the voice. Off = all voices share one set."),
    "AI 匿名方案" to Help(
        "One-tap settings that remove your speaking habits from the AI voice.",
        "The AI replaces your timbre, but your average pitch and melody stay and can identify you. These replace both, and also raise the index ratio when the voice has an index file. Pick the one that matches the gender of the AI voice. Off keeps your own melody.",
        "Use the anonymity check below to test the result. Your words, accent and phrasing still come through."),
    "本地音色" to Help(
        "The AI voices stored on this phone.",
        "Tap one to use it, hold ⋮⋮ and drag to reorder. Import adds .zip, .pth, .onnx or .index files. Benchmark measures how fast this phone is. Blend mixes two .pth voices into a new one that belongs to nobody. Light, Medium and Heavy say how much computing a trained voice takes; cloned voices (MeanVC2) take less than any of them.",
        "Only use voices you are allowed to use. A blended voice avoids imitating a real person."),
    "混合比例" to Help(
        "How much each of the two voices contributes to the new one.",
        "0% = only the first voice, 100% = only the second, 50% = an equal mix.",
        "Around 50% is furthest from both originals."),
    "提取音色" to Help("Clones a voice from a short recording.", "Record or choose 5–10 seconds of one person speaking. The app turns it into a voiceprint and saves that as a new voice; nothing has to be trained.", "Needs the MeanVC2 models and the voice encoder, which you import once. A quiet recording without music works best. Only copy the voice of someone who agreed to it. In our test with 26 people and one cloned voice, a speaker recogniser that knew only the real voice named the right person in 5 % of cases (guessing: 4 %). If it already knew the changed voice, it was 50 %: use a different voice for people who must not recognise you."),
    "文件变声" to Help("Converts a whole recording with an AI voice.", "Slower than live but better quality, because the AI sees the entire recording."),
    "文字转语音" to Help("Reads typed text aloud with a synthetic voice (Chinese only).", "The result can be played to the other side through the microphone."),
    "同时打包基础模型" to Help("Adds the shared AI models to the exported file.", "Only needed if the receiver has no voices yet. Makes the file about 210 MB bigger."),
    "附带该音色的配置" to Help("Adds your settings for this voice to the file.", "The receiver gets the same pitch, formant and index settings."),

    // ================================================================== Sound card
    "场景预设" to Help("Ready-made sound card settings.", "Tap one to set all knobs and faders at once; the line underneath says what it does.", "Save keeps your own mix."),
    "精细调节" to Help("Fine controls for the effects above.", "Each one only changes how an effect behaves, so you hear nothing while that effect is at 0."),
    // ---- modules (key "card:…") and their knobs (key = FxSpec label)
    "card:清理" to Help("Takes unwanted sound out of your voice before any effect hears it.", "Noise reduction, hum removal and the noise gate. The switch turns all of them off and remembers your values.", "Start with Noise Reduction alone; it adds 10 ms of delay, the others none."),
    "card:均衡" to Help("Makes ranges of your voice louder or quieter.", "Low cut and the three knobs work broadly. The 15 faders below each move one narrow range from 25 Hz to 16 kHz by up to 12 dB.", "250–400 Hz down = less boomy, 2.5–4 kHz up = clearer, above 10 kHz up = more air and more hiss."),
    "card:动态" to Help("Evens out loud and quiet, and softens sharp sounds.", "Compression, the de-esser and automatic gain. The switch turns all of them off and remembers your values."),
    "card:音色" to Help("Adds colour that wasn't in your voice.", "Exciter and Tube add overtones, Dyn bass and Sub bass add depth, Boost and Lo-fi overload the sound on purpose."),
    "card:空间" to Help("Puts your voice into a room.", "Reverb, chorus and echo. Your microphone sends one channel, so stereo effects aren't offered here."),
    "card:输出" to Help("The last step of the sound card.", "Output gain, soft clip and limiter. The limiter is always on, it keeps the signal from crackling."),
    "降噪" to Help("Removes background noise such as fans, traffic and keyboards.", "A small neural network (RNNoise) keeps what sounds like speech and turns the rest down. Higher values remove more. Adds 10 ms of delay.", "50–70 % sounds more natural than 100 %."),
    "去嗡" to Help("Removes the hum of the power supply.", "50 Hz for most of the world, 60 Hz for North America and parts of Asia. It cuts that tone and its first three overtones.", "Only switch it on if you hear a steady, deep hum."),
    "电子管" to Help("The warm sound of an old tube amplifier.", "Adds soft overtones. High values sound dense and slightly rough."),
    "动态低音" to Help("Fuller bass that follows your voice.", "Only fills up what is missing. Sounds that already have enough bass stay as they are, and noise isn't lifted."),
    "去齿音" to Help("Softens sharp \"s\" and \"sh\" sounds.", "Only turns down the high range, and only while such a sound is there. 0 = off.", "Helpful after raising the treble."),
    "齿音阈值" to Help("From which level on the de-esser works.", "Further left it reacts to softer \"s\" sounds too. Has no effect while De-esser is 0."),
    "齿音频率" to Help("Where the sharp range begins.", "Everything above it is turned down during an \"s\". Deep voices need about 5000 Hz, high ones about 7000 Hz."),
    "自动增益（AGC）" to Help("Keeps your voice at the same loudness, whether you speak softly or loudly.", "Turns the volume up or down while you talk and holds it while you are silent, so the background doesn't creep up.", "The three knobs below appear once it is on."),
    "目标电平" to Help("The loudness automatic gain aims for.", "Further right = louder. −18 dB suits calls."),
    "最大增益" to Help("How much automatic gain may turn you up at most.", "Low values keep a quiet room quiet; high ones also lift whispering, along with the noise."),
    "调整速度" to Help("How fast automatic gain reacts.", "Slow sounds natural, fast catches sudden changes but can be heard working."),
    "门侧链高通" to Help("What the noise gate listens to.", "Everything below this frequency is ignored when the gate decides whether you are talking, so hum and wind no longer open it. The sound itself stays unchanged."),
    "门语音阈值" to Help("Opens the noise gate only for speech.", "The higher, the surer the app has to be that it hears a voice. Knocks and clicks then stay outside. 0 = off, only loudness counts.", "Go back a little if it cuts off the start of your words."),
    "15 段均衡" to Help("One of 15 narrow ranges.", "Up = louder, down = quieter, by up to 12 dB."),
    "软削波" to Help("Rounds off loud peaks instead of cutting them.", "Makes the voice denser and a little louder, with a slight edge at high values."),
    "限幅" to Help("The highest level the sound card lets through.", "Louder moments are turned down just enough to stay below it. Further left = quieter and more even."),
    "释放" to Help("How quickly the limiter lets go after a loud moment.", "Short values sound louder but can crackle in deep voices, long ones sound calmer."),
    // ---- mixer, backing track, kX, JamesDSP
    "调音台" to Help("A mixing desk for your voice, sound effects and a backing track.",
        "Each channel has a fader and a mute button (M). \"Channel\" changes how loud it is everywhere, \"To Send\" how loud the other side hears it, \"To Monitor\" how loud you hear it on your headphones. The two faders on the right are the totals of both.",
        "The switch in the title opens the floating mixer. Double-tap a fader for 0 dB."),
    "伴奏" to Help("Music under your voice, for singing.",
        "\"Capture playback\" takes the sound of other apps, \"Import file\" plays songs from your phone. The other side hears the music together with your changed voice; the app delays it so both stay in time.",
        "Use headphones, otherwise the microphone records the music a second time. If you sound early or late, move Alignment trim."),
    "防止伴奏被打断" to Help("Stops the music app from pausing when the call app opens the microphone.", "The call app is no longer allowed to ask for sole use of the sound. The setting is put back when you stop. It doesn't help with music apps that pause because they notice a recording."),
    "关闭对方录音的系统降噪/回声消除（实验）" to Help("Android often cleans up what a call app records, and that eats music.", "Tries to switch this cleaning off for the app that is recording. What the app does itself can't be switched off.", "Try it if the other side hears the music only in pieces."),
    "耳返也混入抓取的伴奏" to Help("Plays the captured music on your monitor as well.", "Only needed if you no longer hear the music itself. Otherwise you hear it twice."),
    "伴奏送入 kX 机架（FX 总线）" to Help("Lets the effects of the kX Rack work on the music too.", "Only plugins that listen to the FX bus use it."),
    "说话闪避" to Help("Turns the music down while you talk.", "\"Reduce\" sets by how much. About half a second after you stop talking, the music comes back."),
    "回荡" to Help("Repeats your voice, like calling in a valley.", "Echo amount sets loudness and number of the repeats. Position decides whether the effects after it change the echo too; \"After mix\" also puts it on music and sound effects.", "It has nothing to do with the echo on the effect cards above."),
    "耳返也加回荡" to Help("Lets you hear the echo yourself.", "Off = only the other side hears it."),
    "kX 机架" to Help("Runs the effect plugins of kX Project, a driver for old Sound Blaster cards.",
        "Import a rack (.kx) that was saved with the kX mixer on a computer. \"Plugins\" shows every plugin with its settings, \"Appearance\" changes the look of the floating window. \"Similar\" means it runs with small differences, \"skipped\" means it can't run here and is passed over.",
        "Pin the controls you use most to the home page of the floating window."),
    "高级（JamesDSP）" to Help("A second set of effects, made by the JamesDSP project.",
        "Reverb, bass, tube sound, a limiter and scripts (Liveprog). The other side hears them. Presets from the JamesDSP app can be imported through the ⋯ menu.",
        "Everything here is computed in stereo and sent as one channel, so scripts that move sound left and right do little."),

    // ================================================================== Speech mode
    "打字让它念" to Help("Type something instead of saying it.", "The synthetic voice reads it to the other side."),
    "语音模型" to Help(
        "The files that recognise speech and the files that speak.",
        "You need one recognition model and at least one voice (Piper or Kokoro). Copy the unpacked sherpa-onnx folder to the phone and import it, keeping its folder name.",
        "Whisper is the heaviest recogniser: it waits for the whole sentence and writes it word by word. Lighter and faster ones start the synthetic voice sooner: Moonshine tiny (English), Zipformer, SenseVoice (Chinese, English, Japanese, Korean, Cantonese) and Paraformer (Chinese, English). Keep several and switch under Recognition model."),
    "识别模型" to Help("The model that turns your speech into text.", "Smaller (tiny) is faster, larger (base) makes fewer mistakes. Moonshine, SenseVoice, Paraformer and Zipformer are much lighter and faster than Whisper; Whisper understands the most languages."),
    "默认语音" to Help("The synthetic voice others hear.", "Used whenever no voice for the detected language is installed."),
    "说话语言" to Help("The language you speak.", "Automatic detects it per sentence. Choosing one is faster and more accurate if you only use that language."),
    "翻译成" to Help(
        "The others hear what you say in another language: English, French or Arabic.",
        "Say a sentence in one of these languages and pause. MicMask writes it down, translates it and lets the synthetic voice speak the translation, all on this phone. This hides your voice, your accent and your choice of words, but not what you tell. If a sentence can't be translated, nothing is spoken and the screen says why: your own words are never spoken instead.",
        "It is a small translator without internet, and it makes mistakes. In our test “half past three” became “half past six” in French. So check times, amounts and names on the screen, and don't use it for medical, legal or emergency matters. Every sentence is translated by itself and arrives later, on older phones clearly later. Between Arabic and French it goes by way of English, so more gets lost."),
    "说话人编号（多说话人语音）" to Help("Some voice files contain several speakers.", "Each number is a different speaker. 0 is the first; single-speaker voices ignore it."),
    "speech:语速" to Help("How fast the synthetic voice talks.", "1.00 = normal, 2.00 = twice as fast.", "A slightly faster voice helps it keep up with you."),
    "停顿多久算一句" to Help(
        "How long you must be silent before a sentence counts as finished.",
        "Short = quicker answers but sentences may be split. Long = complete sentences but more delay."),

    // ================================================================== Sounds page
    "音效包" to Help(
        "Sound effects you can play into the microphone, grouped in packs.",
        "Tap a tile to hear it yourself, tap \"Send to mic\" to play it to the others. The switch beside a pack hides or shows it in the floating window.",
        "A pack is a .mim3 file. Create one from your own audio, import one from others, or export a group to share it."),
    "本地音频" to Help("Music or recordings from this phone.", "Work like sound effects: tap to preview, \"Send to mic\" to play to the others."),
    "常用语" to Help(
        "Ready-made sentences and short paragraphs, spoken by a synthetic voice, sorted by situation.",
        "Pick a woman's or a man's voice once. Then tap \"Send to mic\" here, or the phrase in the floating window, and the others hear it at once. Nothing of your voice is in them, so there is nothing to recognise: only which phrase you chose and when.",
        "Tap a tile to hear it yourself first. Add your own recordings to a group with \"Add sounds\". If no voice changing is running, a phrase opens the microphone channel with your own voice switched off."),
    "表情音" to Help(
        "Coughs, sighs, laughs and the other sounds people make without words, by women and by men. Some are recordings of real people, the others are made by computer.",
        "Tap a tile to hear it yourself, \"Send to mic\" to let the others hear it; in the floating window one tap sends it. Most have several recordings, and each tap takes another one, so it never sounds like a repeated clip.",
        "The star puts your favourites at the top of the floating window, the switch beside a group hides the group there."),
    "经过我的变声器" to Help(
        "The others hear the cough or laugh in the same voice as you.",
        "On: the recording takes the place of your microphone for a moment and goes through the Basic or AI voice changer you are using, with all its settings, about as loud as you talk. Choose the recordings closest to your real voice, because the voice changer is set for that. Sounds the AI can't do (sniffing, a kiss, a snore, a scream) skip it: MicMask takes the women's or men's recording, whichever is closer to the AI voice, and moves it to that voice's pitch and tone. A cloned voice can only speak: it says the spoken ones (\"oh no\", \"hmm\"), and laughs, coughs and the like are moved in the same way. With \"talk first, send later\" they are moved to the voice of your last sentence. Before your first sentence they are sent as recorded.",
        "Off: the others hear the recording itself, so choose the one that fits the voice they know. That is also what happens in Speech mode and while your microphone is off, and in AI mode with voice focus or the voiceprint gate, which would remove it as another person."),
    "只发送常用语和音效" to Help(
        "Keeps your voice out completely: the others hear only the phrases and sounds you tap.",
        "Your microphone is replaced by silence, also after the voice changer. Combine it with Phrases to answer without speaking. It switches itself off when you stop.",
        "A chip in the floating window does the same during a call."),
    "sfx:音量" to Help("Loudness of sounds sent to the microphone.", "100% = original, up to 150%. Your voice is not affected."),
    "送麦时循环" to Help("Repeats the sound until you stop it.", "Useful for background music."),
    "送麦时外放" to Help("Lets you hear the sound too.", "Plays through the speaker or headphones at media volume. Without headphones the microphone may pick it up again."),

    // ================================================================== Settings
    "变声设置" to Help("Where the changed voice goes and how the microphone is read.", "Choose the target apps and the microphone, clean up the sound, listen to yourself and control the floating window."),
    "生效范围" to Help(
        "Which apps receive the changed voice.",
        "Automatic = every app that records. Manual = only the apps you pick.",
        "Choose Manual if another app should hear your real voice."),
    "目标应用" to Help("The apps that receive the changed voice in manual mode.", "Tick every app you want to use it in. All others hear your normal microphone."),
    "输入通道" to Help(
        "Which microphone is used.",
        "Automatic prefers a connected headset. Phone = always the built-in one. Bluetooth = call quality, and music turns mono while it is active.",
        "The built-in microphone usually sounds best."),
    "按需占用" to Help("Uses the Bluetooth microphone only while an app is recording.", "On = music stays in stereo the rest of the time, but the first second of speech comes from the phone's microphone."),
    "抓取方式" to Help("How \"Capture playback\" in the mixer picks up other apps.", "scrcpy: the music keeps playing as usual, some apps can't be captured. Quve: reaches more apps, but the music itself is slightly delayed. Auto tries what worked last time first.", "Change it if the captured music stays silent."),
    "降噪模式" to Help("Uses Android's call processing.", "On = less echo and noise, lower quality. Off = raw microphone, best quality.", "Switch it on when you use the loudspeaker."),
    "回声消除" to Help("The app's own echo remover (experimental).", "Removes your monitored voice when the microphone picks it up again. It cannot remove the other person's voice; use headphones for that."),
    "实时耳返" to Help("Lets you hear your changed voice.", "Plays it to your headphones with a slight delay.", "Do not use it on the loudspeaker: it will feed back."),
    "耳返音量" to Help("How loud you hear yourself.", "Changes only the sound in your headphones. What others hear stays the same."),
    "绝不泄露真声" to Help("Chosen apps hear silence whenever they aren't getting your changed voice.",
        "If you forget to start the voice changer, if it crashes, or if you stop it during a call, these apps get silence instead of your real voice. MicMask takes the microphone away from them and gives it back while they hear the changed voice. Under each app you can see what it hears right now. If the protection is lost during a call, Mute switches on. Phone, dialer and emergency apps are never touched, so normal phone calls aren't protected.",
        "Needs Shizuku or root. After the phone restarts there is no protection until you open MicMask and Shizuku is running again. In Normal mode and with the cable, the chosen apps always hear silence. Untick all apps before you uninstall MicMask; if you forgot, switch their microphone permission off and on again in Android's settings."),
    "紧急静音" to Help("Switches the phone's microphone off at once.", "It is off for every app, phone calls too, so nobody hears your changed voice or your real one. It stays off, even after Stop, until you turn Mute off. The floating window has the same button.", "Safer than pressing Stop in a call, because Stop gives the app your real microphone. Turn Mute off before you need to be heard, for example in an emergency call."),
    "通话接管" to Help("Watches for calls where the others suddenly hear nothing.", "Reconnects the changed voice automatically."),
    "兼容录音" to Help("A second way to read the microphone.", "Used automatically when the normal way fails. On = always use it.", "Only switch it on if recording keeps failing."),
    "悬浮窗开关" to Help(
        "A small ball over other apps to control the voice changer.",
        "Tap it to open the panel: start and stop each mode, monitor, noise reduction, mute, presets, emotions and sounds. Double-tap opens the app, long-press closes it."),
    "悬浮球大小" to Help("Size of the floating ball.", "Right is bigger and easier to hit, left covers less of the screen."),
    "悬浮球不透明度" to Help("How solid the ball looks.", "Left is more see-through, right is solid."),
    "控制窗内容缩放" to Help("Size of text and buttons in the floating panel.", "Right is bigger, left fits more on the screen."),
    "控制窗不透明度" to Help("How solid the floating panel looks.", "Left is more see-through, right is solid."),
    "收起后自动贴边半隐藏" to Help("Tucks the ball half into the screen edge after 3 seconds.", "Touch it to bring it back."),
    "声纹模式" to Help(
        "Makes the voice changer listen to you only.",
        "Off = everything the microphone hears is changed. Focus = your voice is separated from people nearby and from background sound before it is changed, in every live mode and in record-then-play. Gate = AI voices only: speech that does not sound like you is turned down by 20 dB.",
        "Focus adds about 0.07 s of delay in Basic and Speech mode. On a phone that is too slow for it, others can get through; the status line then says so. It protects against other people being heard, it does not make you anonymous."),
    "录入声纹" to Help("Teaches the app what your real voice sounds like.", "Speak normally for about 10 seconds. The voiceprint stays on this phone.", "Record it while the voice changer is running for the best match."),
    "删除声纹" to Help("Deletes your stored voiceprint.", "The voiceprint gate is switched off as well."),
    "注册声纹（Alkove）" to Help("Teaches voice focus what you sound like.", "Optional. Without it, the closest and loudest voice is kept."),
    "删除声纹（Alkove）" to Help("Deletes the voiceprint used by voice focus.", "Focus then keeps the closest voice."),
    "放行阈值" to Help(
        "How similar a voice must be to count as you.",
        "Right = stricter: others are blocked more reliably, but some of your own words may be too. Left = more lenient.",
        "Use the suggested value that appears after you have talked for a while."),
    "运行模式" to Help(
        "How the changed voice gets into other apps.",
        "Shizuku = live, no root needed. ROOT = the same with root. Basic = no permission needed, but only \"record, then play on the speaker\", so others may hear your real voice too."),
    "系统权限模式" to Help("Uses the MicMask Magisk / KernelSU module.", "The app gets the audio permission itself and needs neither Shizuku nor root prompts. For phones where Shizuku injection is blocked."),
    "进程内供音（模块）" to Help("Feeds the changed voice directly inside the target app.", "Works where the normal way is blocked. Needs the module.", "Games with anti-cheat may detect it."),
    "进程内供音目标应用" to Help("The apps the in-process method is loaded into.", "Only ticked apps are touched. Running apps must be restarted."),
    "模块自救" to Help("Appears when the module switched itself off after a failed start of the phone.", "Lets you turn its parts back on one at a time."),
    "清除我的声音数据" to Help(
        "Deletes everything that contains your real voice.",
        "Recordings, clips, converted files, voiceprints, logs and caches are removed. Voice models, settings and presets stay.",
        "Cannot be undone. Files you saved to Music/MicMask are not touched."),
    "外观" to Help("Colours, dark mode, language and bottom bar.", "Opens the appearance page."),
    "日志" to Help("The app's technical diary.", "Helps to find errors. Stays on the phone unless you export it."),
    "音频还原" to Help("Gives the microphone back to other apps.", "Use it if an app has no sound after the voice changer was stopped."),
    "停止注入" to Help("Forces the voice changer to stop.", "Use it when the Stop button does not work."),
    "重置换源" to Help("Forgets which recording methods failed in which app.", "They are tested again the next time you start. Use it if one app stays silent."),
    "从哪里开始" to Help(
        "The voice your new profile is copied from.",
        "Current settings = everything exactly as it is now. A ready-made voice starts clean from that voice, without extra volume or emotion layers. One of your ★ profiles makes a copy of it.",
        "Starting from a voice that is already close saves most of the work."),
    "自制声音与匿名指南" to Help(
        "A page that teaches how to build your own voice and how to stay anonymous while still being understood.",
        "It has step-by-step recipes, what helps on phone calls with measured numbers, and an explanation of every vocal feature."),
    "模型下载链接" to Help("A page with the web address of every file MicMask can use.", "Copy an address into a browser, download the file and import it here. The app itself never goes online."),
    "使用教程" to Help("The complete manual.", "Installation, all modes and common problems."),
    "电池白名单" to Help("Stops Android from closing the app in the background.", "Keeps the app and the floating window alive. The voice changer itself runs separately and is not affected."),
    "备份与恢复" to Help("Saves your settings to a file, or loads them again.", "Choose what goes in: settings, presets, recordings and sounds, or your voiceprint. Voices and models are never included. Restoring only replaces what the file contains.", "The file isn't locked, so keep it private."),
    "关于 MicMask" to Help("Version, licences and credits.", "Opens the about page."),

    // ---- appearance
    "界面语言" to Help("Language of the app.", "The app restarts its screen when you change it. The menus, this help and the manual exist in English, French and Arabic; with Chinese menus, this help stays English.",
        "French and Arabic were translated by a machine, so a sentence may sound odd here and there."),
    "深浅色" to Help("Light or dark screen.", "\"Follow system\" switches together with the phone."),
    "纯黑背景" to Help("Uses real black in dark mode.", "Saves a little battery on OLED screens."),
    "莫奈取色" to Help("Builds the app's colours from one colour.", "Off = the standard blue look."),
    "主色" to Help("The colour the theme is built from.", "\"Wallpaper\" takes it from your home screen."),
    "模糊顶栏" to Help("Makes the title bar see-through.", "What scrolls underneath is blurred. Before Android 12 it gets a half transparent colour instead."),
    "底栏样式" to Help("The look of the bottom bar.", "Liquid glass bends what is behind it and needs Android 13. Soft glass is a simple blur, which is easier on slower phones."),
    "宽屏侧栏" to Help("Moves the bottom bar to the left on wide screens.", "For tablets, unfolded phones and landscape."),
    "连续曲率圆角" to Help("Softer corners.", "Cards, buttons and dialogs get corners that curve in gradually. Off = plain round corners."),
    "省电模式时关闭模糊" to Help("Turns the blur off while the phone saves battery.", "Bars and menus become a plain half transparent colour."),

    // ================================================================== File conversion
    "加载模型" to Help("Loads the conversion models into memory.", "Takes a few seconds once. Tap again to free the memory."),
    "从手机导入模型" to Help("Adds model files from this phone.", "Accepts a .zip or single .onnx / .bin files."),
    "删除句级模型" to Help("Deletes the models used only for file conversion.", "Live voice changing keeps working."),
    "历史录音" to Help("Recordings you made earlier.", "Tap to choose one to convert. They contain your real voice."),
    "导入到历史录音" to Help("Copies audio files into the recording list.", "Several can be chosen at once."),
    "自动删除录音" to Help("Deletes your recordings after 24 hours.", "Recordings are your real, unchanged voice, so this is a privacy safeguard."),
    "变调" to Help("How far the pitch is moved, in semitones.", "Man → female voice about +8 to +12, the other way about −8 to −12, same gender 0."),
    "音色检索" to Help("Looks up similar sounds in the voice's index file.", "Closer to the target voice, slightly slower."),
    "检索混合比例" to Help("How much of the looked-up sound is used.", "Higher = closer to the target voice, but pronunciation may blur."),
    "file:无声段保护" to Help("Protects consonants and breathing from the index lookup.", "Lower = stronger protection. 0.50 = off. Default 0.33."),
    "显示高级参数" to Help("Shows the expert controls.", "They keep working with their current values while hidden."),
    "说话人 ID" to Help("Chooses a speaker inside a multi-speaker model.", "Single-speaker models always use 0."),
    "拼接重叠" to Help("How much neighbouring pieces of a long recording overlap.", "More = smoother joins, slightly slower."),
    "推理线程" to Help("CPU threads used for the conversion.", "0 = automatic. Load the model again after changing it."),
    "历史结果" to Help("Files you converted earlier.", "Play, export or delete them."),

    // ================================================================== Text to speech
    "语气" to Help("The mood the text is read in.", "Each one imitates the rhythm of a short reference recording; the voice stays the same."),
    "tts:语速" to Help("Reading speed.", "1.00x = normal, higher is faster."),
    "采样温度" to Help("How freely the AI varies its reading.", "Low = steady but flat, high = lively but more likely to go wrong."),
    "Top-K" to Help("How many candidates the AI may choose from at each step.", "Low = predictable, high = more varied."),
    "Top-P" to Help("Limits the choice to the most likely candidates.", "Lower = safer, higher = more varied. Works together with Top-K."),
    "重复惩罚" to Help("Stops the AI from repeating itself.", "Higher = fewer stretched or repeated sounds; too high may skip sounds."),
    "删除合成模型" to Help("Deletes the text-to-speech models.", "Saved phrases stay. Import the models again to use the page."),
    "常用语音" to Help("Phrases you already created.", "Play them again or send them to the microphone without waiting. Rarely used ones are removed automatically."),
    // ================================================================== Music effects, touch pad, per-app voices, output filter, emotion masking
    "音乐效果" to Help(
        "Musical effects for the basic voice: pitch correction, extra harmony voices and a robot vocoder.",
        "They work live and in recordings. Each one starts at 0 (off).",
        "Try the Choir, Robot singer and Auto-tuned pop presets to hear what they do."),
    "音准修正（自动修音）" to Help(
        "Pulls your pitch onto the notes of a musical key and scale.",
        "100% lands exactly on the nearest note of the scale; lower values only pull part of the way.",
        "With retune speed 0 you get the hard, robotic pop-song sound; 50–100 ms sounds like gentle tuning."),
    "调" to Help(
        "The key for pitch correction, harmony types and the fixed pitch (the root note of the scale).",
        "C, C♯ … B. Combined with the scale it decides which notes are allowed.",
        "If you sing along with a song, use the song's key."),
    "音阶" to Help(
        "Which notes of the key are allowed.",
        "Chromatic allows all 12 notes, Major and Minor 7, Pentatonic 5 and Blues 6.",
        "Fewer notes = bigger jumps between them and a more obvious effect."),
    "修音速度（0 = 机械感）" to Help(
        "How fast the correction moves your pitch to the target note, in milliseconds.",
        "0 jumps instantly (robotic steps between notes); 200 ms glides slowly and keeps most of your own melody.",
        "Around 20 ms is a clear but not extreme effect."),
    "和声" to Help(
        "Adds up to three extra copies of your voice at other pitches, as a duet or choir.",
        "This slider sets how loud the extra voices are; the voices themselves come from Harmony type, or from your own settings under Advanced.",
        "+4 and +7 semitones give a major chord; −12 adds a voice one octave below."),
    "和声声部 1" to Help(
        "Pitch of the first extra voice, in semitones from your own.",
        "0 switches this voice off. +12 is an octave up, −12 an octave down.",
        "Thirds (+3, +4) and fifths (+7) sound the most musical."),
    "和声声部 2" to Help(
        "Pitch of the second extra voice, in semitones from your own.",
        "0 switches this voice off.",
        "+7 (a fifth) goes with almost everything."),
    "和声声部 3" to Help(
        "Pitch of the third extra voice, in semitones from your own.",
        "0 switches this voice off.",
        "−12 (an octave down) makes the result fuller and darker."),
    "声码器（机器人和弦）" to Help(
        "A classic vocoder: your words shape a synthesizer chord, the famous robot singer sound.",
        "100% replaces your voice with the synth; lower values mix both. Consonants are passed through so you stay understandable.",
        "Combine with pitch correction so the robot sings in tune."),
    "声码器音高" to Help(
        "Which note the vocoder's synthesizer plays.",
        "“Follows your voice” uses your own (changed) pitch; any other value plays that fixed note, a monotone robot.",
        "Low notes (C2–C3) sound like a classic robot, higher ones like a sci-fi computer."),
    "声码器和弦" to Help(
        "What the vocoder's synthesizer plays on that note.",
        "A single note, an octave, a power fifth, or a full major or minor chord.",
        "Single note is the most intelligible; chords sound the most musical."),
    "固定音高（机器人）" to Help(
        "Holds your voice on one note, whatever you do with your own pitch: the flat robot voice.",
        "The note is the Key, in the octave from C3 (131 Hz), or one or two octaves lower or one higher. It replaces Pitch correction while it is on.",
        "Your own formants stay, so you remain understandable. With the vocoder on \"Follows your voice\" the synthesizer holds this note too."),
    "和声类型" to Help(
        "Ready-made chords for the Harmony slider, the ten types of the Roland E-4.",
        "The extra voices follow the key and scale: in C major a third above C is E, above D it is F. With the chromatic scale the distances stay the same. With the vocoder on, they become extra voices of the synthesizer.",
        "Harmony has to be above 0. \"Your own voices\" uses the three voices under Advanced. Turn Pitch correction up as well so the whole chord is in tune."),
    "声码器波形" to Help(
        "The sound of the vocoder's synthesizer, and everything between two sounds.",
        "Thin saw, saw, square, pulse and noise. Saw is the classic robot, square sounds hollow, pulse nasal, and noise whispers.",
        "Only does something while the vocoder is above 0."),
    "速度（BPM）" to Help(
        "The tempo, in beats per minute, for the echo in time.",
        "When you finish a loop in the Looper, its length sets the tempo, as long as \"Echo in time\" is on.",
        "The loop is taken to be 1, 2, 4, 8 … beats long; for anything else type the tempo yourself."),
    "延时跟随速度" to Help(
        "Sets the echo time as a note length at the tempo instead of in milliseconds.",
        "1/4 is one beat, 1/8. is three quarters of a beat. Off uses the Delay time slider.",
        "Turn Echo up to hear it."),
    "循环录音" to Help(
        "A looper: record up to 24 seconds of your changed voice, let it repeat, and talk or sing over it.",
        "Record, then \"Finish and loop\". \"Overdub\" adds a layer; the last layer can be undone and put back. It works in every mode while live voice changing runs, and the loop is deleted when you stop.",
        "The others hear the loop. To hear it yourself turn on ear return, with headphones: the delay of the ear return makes overdubs a little late. \"Only phrases and sounds\" silences the loop too."),
    "打散" to Help(
        "Scatter cuts the loop into 16 steps and plays them in another order, backwards, repeated or cut short.",
        "19 types, as on the Roland E-4, but the patterns are our own: Roland doesn't publish its patterns. 1–4 repeat, 5–8 play backwards, 9–12 cut short, 13–15 swap, 16–18 roll, 19 does everything.",
        "Only the playback changes, the recording stays as it is."),
    "打散程度" to Help(
        "How many of the steps scatter changes, in ten stages.",
        "Low values change a few steps spread over the loop, 100 % the whole pattern.",
        ""),
    "对讲机提示音" to Help(
        "Plays the short two-tone beep and static burst of a walkie-talkie when you finish a message.",
        "It comes half a second after at least 0.4 s of talking, not during short pauses or after a cough. The slider sets its volume.",
        "Used by the Walkie-talkie and Space helmet presets."),
    "触控板" to Help(
        "A pad you play while talking: slide up/down to bend the pitch and left/right to change the voice size.",
        "Up to ±12 semitones each way. The voice springs back when you lift your finger, unless Hold is on. The floating window has the same pad under “Touch pad”.",
        "Great for comedy, singing effects and quick reactions. It only works in Basic voice changing."),
    "触控板保持" to Help(
        "Keeps the touch pad where your finger left it.",
        "Off: the voice springs back to normal when you let go. On: it stays bent until you move it again or switch this off.",
        "Switching it off also resets the bend."),
    "触控板音高" to Help(
        "The pitch bend the touch pad is applying right now.",
        "Set by the pad, never saved.",
        ""),
    "触控板声音大小" to Help(
        "The voice-size bend the touch pad is applying right now.",
        "Set by the pad, never saved.",
        ""),
    "联系人" to Help(
        "A voice of its own for each person you talk to. Everybody always hears the same voice, and no two people hear the same one.",
        "When you add a name, the app draws a secret number and makes a voice from it. Tap the name before the call: Basic Voice then speaks with exactly that voice, live and in recordings, and emotion layers are switched off so that it sounds like last time. The name is shown while voice changing runs and in the floating window. If you move a slider or choose another voice, the contact is released; one tap on the name brings the voice back. “Nobody” goes back to the profile the voice came from, which changes from session to session.",
        "This stops people, and simple voice recognition, from noticing that two of your contacts talk to the same person. Somebody who compares long recordings can still find out from what you say and how you say it. Keep the privacy switches in Settings as they are, because they change the voice too. After moving a slider, choose another voice before you call somebody else: the changed one still resembles the contact's. The names and voices are part of your backup file, so keep that file safe. “Erase my voice data” deletes them."),
    "contact:声音类型" to Help(
        "Whether this contact hears a woman, a man, or either.",
        "“Woman” and “Man” start from the profiles Gentle & anonymous and Warm & anonymous. “Any” starts from Unlinkable, which can be anything from a deep to a high voice and sounds like a phone line. The secret number of the contact then moves pitch, resonance and tone, away from the voices your other contacts hear.",
        "It can't be changed later, because the contact would hear another voice. “Any” gives the biggest differences between your contacts."),
    "contact:预设强度" to Help(
        "How far this contact's voice is from your own.",
        "Works like the profile strength on the page, but belongs to this contact and never changes afterwards.",
        "Medium is a good start. Strong hides you better but is harder to understand."),
    "按应用切换声音" to Help(
        "Gives an app its own voice: for example Discord gets one preset and WhatsApp another.",
        "While live Basic voice changing is on, the voice switches as soon as that app starts using the mic. When it stops, the voice you had before comes back, unless you edited the voice in the meantime.",
        "Use “Set a voice for … (recording now)” to pick the app that is recording at the moment without searching for it."),
    "情绪遮蔽（隐藏情绪起伏）" to Help(
        "Hides how you feel: evens out the melody, loudness bursts, shakiness and vocal effort that give your mood away.",
        "At 100% the pitch swings drop to about a third, loudness swings to about half, a shaky voice is steadied by about half, and brightness changes from pressing harder are cancelled.",
        "Emotion and style layers still add their own fixed changes on top. Your choice of words can still reveal your mood."),
    "输出滤波" to Help(
        "Limits the sound that leaves MicMask to a frequency band, for example a real phone line.",
        "It is the very last step, after every effect, in every mode, and also applies to soundboard sounds.",
        "On its own it does not hide who you are: in our test a speaker recogniser still named 96–98 % of people through any of the phone bands. Combined with an anonymity profile it helps."),
    "输出音量" to Help(
        "How loud the sound that leaves MicMask may get, and how even it is.",
        "Very last step in every mode, also for soundboard sounds and recordings. First the normalizer, then the compressor, then the maximum.",
        "Best for anonymity: −20 dB, Strong and 100% together. In our test on 535 acted sentences, software that names the speaker's mood was right 73 % of the time without them and 43 % with them (guessing: 14 %); trained on sound changed the same way it still reached 67 %. This hides your mood, not who you are: a speaker recogniser still named everyone. Combine it with an anonymity profile."),
    "最大输出音量" to Help(
        "Nothing you send ever gets louder than this, however loud you speak or shout.",
        "0 dB is the loudest a phone can send; every 6 dB less is half of that. Louder sound is turned down smoothly, not clipped, and quieter sound stays as it is. Adds 5 ms of delay.",
        "Turning down by itself hides nothing, because apps even out the volume again. What helps is that a low maximum makes shouting as loud as calm speech: in our test shouting was 10 dB louder without it, 8 dB with −3 dB, 4 dB with −10 dB and no louder with −20 dB. Lower than −20 dB only makes you quieter. If the others hear you badly, take −15 dB."),
    "音量标准化" to Help(
        "Brings quiet and loud speech to the same level by itself.",
        "Aims for an average of −20 dB, or 6 dB under your maximum if that is lower. Light follows over about 2 seconds of speech, Strong within a quarter of a second. In pauses it holds still, so background noise is not pulled up.",
        "In our test Strong left shouting 2 dB louder than calm speech instead of 10, Light 5 dB. Strong is best for anonymity, Light sounds more natural."),
    "输出压缩" to Help(
        "Makes the loud parts of each word quieter and lifts the rest.",
        "Works in every mode, on the finished sound. The other compressor, on the Basic page, shapes the voice itself; with both on, the sound can get dense and tiring.",
        "In our test shouting came out 6 dB louder than calm speech at 30%, 2 dB at 60% and 1 dB at 100%, instead of 10 dB. 100% is best for anonymity, 30% for a natural sound."),
    "先说后发" to Help(
        "Lets slow phones use the AI voice in a call: you speak a sentence, the phone changes it, and only then is it played into the call.",
        "Hold the button on the AI page or in the floating window (or the phone or headset button from Settings → Privacy → Phone button), speak, let go. The whole sentence is changed without any hurry, so the voice never breaks up; the others hear it a few seconds later. Your own microphone stays closed the whole time. Swipe up to throw a sentence away. One sentence can be up to 60 seconds long.",
        "Everything set on the AI page counts: voice, pitch, effects, privacy. The sentence is stored nowhere. Switching this on or off during a call mutes you for a few seconds while the channel starts anew."),
    "按住说话" to Help(
        "The others hear you only while you hold the button.",
        "The button appears on the Voice page and in the floating window while the voice changer runs. It closes the microphone itself, before the voice changer, in every live mode. Phrases, sounds and cover recordings still go out. After you let go it stays open for 0.3 seconds, so the last word isn't cut; with the AI voice the end arrives a little later.",
        "Turn on the floating window to use it during a call. On the Voice page the button takes the place of the preview button. If the app or the window closes while you hold it, the microphone closes too."),
    "录音质量" to Help(
        "How \"record first, then play\" and the File page record your voice.",
        "Choose the microphone processing, sample rate, bit depth and the bit rate of M4A exports. A WAV's bit rate follows from sample rate × bit depth and is shown in the title.",
        "Live voice changing always runs at 48000 Hz. Of the settings here, only Live output bit depth changes it."),
    "录音来源" to Help(
        "How much the phone cleans up the microphone before recording.",
        "Standard is what live voice changing uses. Call removes the most background noise. Voice recognition and Raw leave the sound untouched, so hiss stays in.",
        "Hearing static? Try Call. Raw is only worth it in a very quiet room."),
    "采样率" to Help(
        "How many sound samples are recorded per second.",
        "Higher keeps more treble: 48000 Hz records everything you can hear, 16000 Hz only up to 8000 Hz, like a good phone call.",
        "Keep 48000 Hz unless you need small files. If the phone can't do the chosen rate, the nearest working one is used."),
    "位深" to Help(
        "How finely loudness is stored.",
        "16 bit is CD quality. 24 and 32 bit keep more detail in very quiet recordings but make files 1.5 to 2 times bigger. 8 bit halves the size and sounds grainy, like an old computer or answering machine; very quiet parts disappear.",
        "What is lost with 8 bit can't be brought back, so keep 16 or more for recordings you want to convert later. The result of \"record first, then play\" is always a 16-bit file; its sound follows Live output bit depth."),
    "实时输出位深" to Help(
        "How finely loudness is stored in the voice the others hear live.",
        "16 bit is normal. 8 bit leaves only 255 steps of loudness: the voice gets a grainy hiss while you speak, and very quiet sounds disappear. It works in every mode, also for phrases, sounds and \"record first, then play\".",
        "There is no 24 or 32 bit here because MicMask hands its sound to other apps in 16 bit. If you speak softly, turn on the normalizer (Output loudness), or 8 bit gets rough. With a brick-wall band, a notch or a switched-off formant the rounding happens before the filter, so nothing comes back outside. Don't count on it for anonymity: that hasn't been measured."),
    "M4A 码率" to Help(
        "Size and quality of results exported as M4A.",
        "Higher = better and bigger. 128 kbps is already very good for speech; 256 kbps is close to the maximum the format allows for one channel."),
    "输出频带" to Help(
        "Ready-made bands.",
        "Phone call (300–3400 Hz) is the standard landline and mobile band. Narrow phone (300–3000 Hz) is an older, duller line. Narrowest (250–2600 Hz) is the narrowest standard speech channel, used by long-distance radio-telephone links: still understandable but very muffled. The bands between 700 and 2000 Hz are much narrower still: thin, at least 7 dB quieter and hard to follow, so try them with someone first.",
        "Pick Custom by moving the sliders below."),
    "陷波" to Help(
        "A hole in the sound: a frequency or a range you choose is removed completely, for example 1100–1200 Hz inside the band 1000–1500 Hz.",
        "Up to four, each yours to set, change and delete; they also work without a band. Leave the second box empty for a single frequency. Inside a notch, and then also everywhere outside the band, nothing is left but the rounding error of 16-bit audio. On each side the sound fades back in over about 45 Hz, so a single frequency makes a hole about 90 Hz wide.",
        "With a notch the output filter delays the sound by about 80 ms, and what is left plays 3 dB quieter so that it can never clip, which would put sound back into the hole. The app you talk through compresses the sound again, which can put faint noise back into the hole. A voice repeats its pitch in every band, so a notch alone does not hide who you are."),
    "只保留选中的共振峰" to Help(
        "Choose which formants of your voice go out. The ones you switch off are deleted, peak and all, not just made quieter.",
        "Formants are the resonances of your mouth and throat: F1 and F2 make the vowels, F3 and everything above carry personal colour and the s and f sounds. They move with every sound you make, so MicMask follows them 100 times a second and deletes the whole stretch around each one you switch off, up to halfway to its neighbours and about 200 Hz more. In our test on 26 voices, what was left there was smaller than the rounding error of 16-bit audio in 99 % of moments. It is the last step in every mode and also applies to soundboard sounds.",
        "F1 holds most of the loudness: without it the voice gets about 9 dB quieter, F2 alone about 12 dB, F3 alone about 23 dB, so turn the volume up. Without F1 or F2 words get hard to follow. Where two formants nearly touch, the one you keep loses a part too. To be sure that nothing is missed, give the formant you switch off its own range. Adds about 80 ms of delay, 120 ms together with a notch."),
    "共振峰范围" to Help(
        "The frequencies that belong to this formant: let through while it is on, deleted while it is off.",
        "Automatic follows your voice. On, with your own range, for example 300–800 Hz for F1: only that part goes through, and whatever lies in no range of a switched-on formant is deleted. Off, with your own range, for example 900–2500 Hz for F2: all of that range is deleted all the time, and the formant itself as well wherever it moves, even inside another formant's range.",
        "A range is at least 200 Hz wide, because the sound fades in over about 90 Hz at each edge. F2 moves between about 800 and 2500 Hz, F3 between 1700 and 3500 Hz; a wide range deletes parts of the neighbours too."),
    "彻底去除频带外的声音" to Help(
        "Takes everything outside the chosen band out completely instead of making it quieter. All that is left there is the rounding error of 16-bit audio.",
        "A normal filter fades out: at the edge of the band the sound is only 3 dB quieter, and traces further out can still be analysed. With this on, the fade (about 90 Hz at each edge) lies inside the band. In our test a speaker recogniser named 85 % of 26 people through 700–1900 Hz without it and 8 % with it, but 23–42 % when the attacker sent their reference recordings through the same narrow band. Together with the Irreversible or Unlinkable profile it was 0–14 %; guessing gives 4 %.",
        "Adds about 40 ms of delay and makes the sound 3 dB quieter. It does not hide your words: the small speech-to-text program we tried gave up, but people and better programs may still understand you. The app you talk through compresses the sound again, which can put faint noise back outside the band."),
    "输出低切（高通）" to Help(
        "Removes everything below this frequency from the final output.",
        "Off at the left end. Phone lines cut at 300 Hz, which removes the chest and boom of a voice.",
        "The high cut always stays at least 300 Hz above it."),
    "输出高切（低通）" to Help(
        "Removes everything above this frequency from the final output.",
        "Off at the right end. Phone lines cut at 3400 Hz; very steep, so nothing above gets through.",
        "Below about 2600 Hz speech gets hard to understand."),
    "找到我的最佳面具" to Help(
        "Tries 24 variations of your current basic voice on your last \"record then play\" take and saves the one a speaker recogniser links least to you as a new profile, \"My best mask\".",
        "Each try moves the average pitch (within 5 semitones of your own), the resonances and the McAdams warp, always with Irreversible on. A try counts at its worse of two scores: the changed voice as it is, and after an attacker who knows the settings reversed them. Uses the first 20 seconds of the take; your emotion layers and privacy switches are included, as live.",
        "Needs the voiceprint model and a take of at least a few sentences. Takes a few minutes, longer on slow phones. One recogniser's opinion: others may score differently. The voice you hear may get less natural; listen before you use it."),
    "应用锁" to Help(
        "MicMask asks for the phone's own screen lock (PIN, pattern, password or fingerprint) when it opens.",
        "It asks again when the app was out of sight for more than 30 seconds, and always after the app was closed or restarted. While locked nothing of the app is shown, also not to screen readers. Screenshots, screen recording and the recent-apps picture are blocked too. Voice changing that is running keeps running.",
        "Needs a screen lock set in the phone's settings. The floating window, the quick settings tile and the widget are not locked."),
    "禁止截屏" to Help(
        "Android blocks screenshots and screen recordings of MicMask, and the recent-apps view shows an empty picture.",
        "Recognised text in Speech mode, recordings and voice names stay out of pictures that other apps or cloud backups could take.",
        "Turned on by the app lock anyway."),
    "每次换新声音" to Help(
        "Speech mode picks a new voice at every start, so two calls can't be linked by how the synthetic voice sounds.",
        "Drawn in secret at each start: one of your imported voices for that language, one of its speakers (Kokoro and multi-speaker Piper voices have many) and a speed between 0.9× and 1.1× of yours. It stays the same until you stop.",
        "With a single one-speaker voice only the speed changes: import more voices for more variety. Takes effect at the next start. The speaker number above is not used while this is on."),
    "去掉口头禅" to Help(
        "Drops filler sounds before the synthetic voice speaks.",
        "Um, uh, er, hmm, äh, euh and standalone 嗯 / 呃 / 额 are removed; real words that contain them stay.",
        "Fillers are personal habits, so removing them also makes you harder to recognise."),
    "不念号码和地址" to Help(
        "The synthetic voice leaves out phone numbers, card and bank numbers, e-mail and web addresses.",
        "It says “number” or “address” instead, in English, French or Arabic. Six or more digits in a row count as a number, spoken digits too. Times, prices, years, dates and small numbers stay.",
        "It can miss one or hide a harmless one, so check the text on the screen. If you pause while saying a number, its first digits may still be spoken."),
    "替换词语" to Help(
        "Words the synthetic voice says differently, for example to hide names and places.",
        "One rule per line: word = replacement. Whole words only, any capitalisation. “word =” with nothing after it deletes the word. Chinese and Japanese are replaced wherever they appear.",
        "The transcript shows what was actually spoken."),
)

/** One line per emotion / style / condition: what it sounds like. The parameter changes are listed automatically from its values. */
internal val EXPR_ABOUT: Map<String, String> = About(
    // accents
    "英式口音" to "A hint of British: a darker \"a\" and a lively melody.",
    "美式口音" to "A hint of American: open vowels, flatter melody, a bit nasal.",
    "苏格兰口音" to "A hint of Scottish: short vowels and a front \"u\".",
    "爱尔兰口音" to "A hint of Irish: a soft, rolling melody.",
    "澳洲口音" to "A hint of Australian: shifted vowels and rising sentence ends.",
    "印度口音" to "A hint of Indian English: even syllables and a quick melody.",
    "法国口音" to "A hint of French: nasal, with rising ends.",
    "德国口音" to "A hint of German: firm consonants and falling ends.",
    // emotions
    "开心" to "Bright and friendly, with a smile in the voice.",
    "兴奋" to "High, loud and fast, hardly able to wait.",
    "大笑" to "Talking while laughing.",
    "温柔" to "Soft and caring, close to the ear.",
    "调情" to "Low, breathy and slow.",
    "感激" to "Warm and thankful.",
    "感动" to "Close to happy tears, slightly shaky.",
    "平静" to "Even and relaxed.",
    "释然" to "A long breath out after worry.",
    "自信" to "Low, firm and clear.",
    "坚定" to "Strong stress and falling endings.",
    "得意" to "Self-satisfied, with a drawn-out melody.",
    "调皮" to "Light, bouncy and teasing.",
    "好奇" to "Interested, with rising endings.",
    "困惑" to "Hesitant, with longer pauses.",
    "惊讶" to "Sudden jump up in pitch, with a gasp.",
    "惊叹" to "Quiet wonder, slow and breathy.",
    "害怕" to "High, trembling and breathless.",
    "焦虑" to "Tense and quick, with an unsteady pitch.",
    "担心" to "Careful, with a slight waver.",
    "悲伤" to "Low, quiet and slow, with little melody.",
    "哭腔" to "Sobbing, with cracks and a blocked nose.",
    "失望" to "Sinking, tired endings.",
    "内疚" to "Small, quiet and flat.",
    "委屈" to "Begging, high and breathy.",
    "害羞" to "Very quiet and held back.",
    "生气" to "Hard, sharp and loud.",
    "暴怒" to "Shouting with a growl.",
    "烦躁" to "Short and pressed, out of patience.",
    "厌恶" to "Nasal and drawn out.",
    "不屑" to "Flat and creaky, looking down on someone.",
    "无聊" to "Monotone and sleepy.",
    "严肃" to "Low and controlled.",
    "阴险" to "Deep, slow and whispery villain.",
    // styles
    "喊叫" to "Calling across a street.",
    "尖叫" to "A high, distorted scream.",
    "耳语" to "Full whisper without any voice.",
    "轻声细语" to "Talking quietly so nobody wakes up.",
    "ASMR" to "Close whisper with crisp \"s\" sounds.",
    "演讲" to "A speaker in front of an audience.",
    "新闻播音" to "Even, clear and neutral.",
    "电台主播" to "Deep, dense late-night radio voice.",
    "体育解说" to "Fast, high and excited.",
    "客服腔" to "Polite and upbeat, with rising endings.",
    "讲故事" to "Wide melody and well-placed pauses.",
    "鬼故事" to "Slow, hushed and echoing.",
    "戏剧腔" to "Big gestures, as on a stage.",
    "唱歌腔" to "Speech that almost sings.",
    "哄小孩" to "High and exaggerated, as if talking to a baby.",
    "发号施令" to "Short, strong commands.",
    "说教" to "Slow, with every point stressed.",
    "正式" to "Controlled and businesslike.",
    "随意聊天" to "Loose and quick, between friends.",
    "疑问上扬" to "Every sentence sounds like a question.",
    "单调朗读" to "All melody removed, like a machine.",
    "慵懒拖腔" to "Slow, sliding and creaky.",
    "急促" to "In a hurry, hardly any pauses.",
    "慢条斯理" to "Slow and careful.",
    // conditions
    "感冒鼻塞" to "Blocked nose, dull sound.",
    "喉咙痛" to "Rough and careful, hurting to talk.",
    "声音嘶哑" to "Raspy and half voiceless.",
    "失声" to "Almost no voice left.",
    "喊哑了" to "The day after a concert.",
    "发烧虚弱" to "Weak, quiet and slow.",
    "恶心反胃" to "Holding back, with pauses.",
    "冷得发抖" to "Shivering with cold.",
    "气喘吁吁" to "Out of breath after stairs.",
    "边跑边说" to "Bouncing in step while running.",
    "喘鸣" to "Wheezing, low breath noise.",
    "疲惫困倦" to "Low, creaky and slow.",
    "刚睡醒" to "Morning voice, deep and rough.",
    "刚哭过" to "Stuffy nose and shaky pitch.",
    "醉酒" to "Slurred and swaying.",
    "烟嗓" to "Deep and rough from years of smoking.",
    "变声期" to "Voice cracks of a teenager.",
    "老年声颤" to "Trembling voice of an old person.",
    "鼻音过重" to "Everything goes through the nose.",
    "嘴里含东西" to "Mumbling with a full mouth.",
    "戴口罩" to "Muffled by cloth.",
    "口吃" to "Sticks at the start of words: repeats it, stretches it or can't get it out for a moment.",
    "咬舌" to "\"S\" and \"z\" sound like \"th\".",
    "漏风" to "\"S\" and \"sh\" sound wet and slushy.",
)

/** One line per built-in voice preset (basic mode; the anonymity profiles included) */
internal val PRESET_ABOUT: Map<String, String> = About(
    "原声" to "Your own voice, nothing changed.",
    "男变女" to "Quick, light female voice from a male one.",
    "萝莉" to "Very high cartoon girl.",
    "御姐" to "Slightly higher, smooth and grown-up.",
    "女变男" to "Deeper voice from a female one.",
    "大叔" to "Deep, middle-aged man.",
    "怪兽" to "One octave down with growl and a big room.",
    "机器人" to "Doubled, buzzing robot.",
    "电话音" to "Thin and narrow, like an old phone.",
    "自然女声" to "Female voice that keeps human resonances.",
    "自然男声" to "Male voice that keeps human resonances.",
    "儿童" to "High, light and lively.",
    "老人" to "Trembling, breathy and unsteady.",
    "开心" to "Lively melody and a brighter tone.",
    "悲伤" to "Lower, softer and flatter.",
    "愤怒" to "Pressed, loud and gritty.",
    "耳语" to "Full whisper, no pitch at all.",
    "金属机器人" to "Flat pitch with a metallic ring.",
    "收音机" to "Narrow, slightly distorted radio sound.",
    "外星人" to "Higher, wobbling and metallic: a small creature from far away.",
    "恶魔" to "Deep voice with a second voice an octave below, growl and a dark hall.",
    "花栗鼠" to "Very high and fast-sounding cartoon animal.",
    "巨人" to "Very deep, slow melody, booming in a big hall.",
    "水下" to "Muffled and wobbling, as if talking under water.",
    "扩音喇叭" to "Loud, honky and distorted, like a bullhorn.",
    "山洞" to "Big echoing cave with a dark tail.",
    "太空头盔" to "Small metallic helmet sound with a radio beep after each message.",
    "对讲机" to "Narrow, crunchy radio with the beep when you stop talking.",
    "合唱团" to "Your voice plus a third, a fifth and an octave below, in a hall.",
    "机器人歌手" to "Vocoder robot singing a major chord on your own (auto-tuned) pitch.",
    "电音修音" to "Hard auto-tune in C major: the pop-song effect.",
    "轻度匿名" to "The smallest change to your voice. Software will often still recognise you.",
    "匿名（防声纹识别）" to "A neutral voice, moderately changed. Medium protection.",
    "高音匿名" to "High, small voice, the opposite of Deep. Pick the one further away from your own pitch.",
    "电话匿名" to "Neutral voice through a narrow phone line. Less detail for software to work with.",
    "机器匿名" to "Flat, metallic voice without any melody. Clearly artificial.",
    "低沉匿名" to "Deep, big voice with a normal melody. Fools a recogniser, but someone who knows the settings can partly undo it; Warm & anonymous holds up better.",
    "耳语匿名" to "A disguised whisper without pitch or melody. Fools a recogniser, but someone who knows the settings can undo most of it. Best in quiet places.",
    "防关联匿名" to "A clearly different voice every session, a hidden mood and a phone-line sound, so separate calls are hard to link to each other or to you.",
    "最强匿名" to "Everything combined: deep, flat, half whispered and muffled. The least natural; still hard to recognise when someone undoes its settings.",
    "自然女声（柔和）" to "Male → female: soft, slightly breathy woman's voice. Moves your average pitch to about 195 Hz whatever it was, so low and high voices both land right.",
    "自然女声（明亮）" to "Male → female: clear, bright and lively, about 215 Hz.",
    "自然女声（低沉）" to "Male → female: a low, calm alto at about 175 Hz; the most believable for deep male voices.",
    "年轻女声" to "Male → female: a young woman, about 230 Hz, light and expressive.",
    "女王" to "Male → female diva: confident, sassy melody that swoops and stresses.",
    "戏精女王" to "Male → female, everything bigger: wide swoops, loud and soft, a touch of vibrato.",
    "冰山女王" to "Male → female, cool and controlled: little melody, falling endings, crisp tone in a cold room.",
    "皇室女王" to "Male → female, regal: slow, measured, falling endings, in a hall.",
    "邪恶女王" to "Male → female villain: lower, creaky and dark, with slow sneering glides.",
    "甜心女王" to "Male → female, sweet and bubbly: high, bright, ends go up.",
    "烟嗓女王" to "Male → female, husky: low, breathy and a little rough.",
    "重建匿名" to "A voice made from scratch: your pitch goes to one standard height, and only shared sound shapes are left of your own voice, so there is nothing to undo. Clearest at Light, where a small recogniser misheard 30 % of the words; 35 % at Medium, 42 % at Strong.",
    "不可还原匿名" to "A neutral, moderately deep voice that cannot be undone: secret changes every sentence and replaced fine detail, so even someone who knows these settings can't get your voice back.",
    "匿名女声" to "Male → female and hard to trace: a natural woman's voice with the irreversible changes on top.",
    "可爱匿名" to "Cute, small and bright with rising endings, built for strong anonymity: irreversible, a new voice each session.",
    "软萌匿名" to "Soft and sweet, breathy and gentle, built for strong anonymity: irreversible, a new voice each session.",
    "温暖匿名" to "Warm, round and calm, built for strong anonymity: irreversible, a new voice each session.",
    "温柔匿名" to "A gentle, warm woman's voice, built for strong anonymity: irreversible, a new voice each session.",
)

/** One line per sound card scene */
internal val CARD_ABOUT: Map<String, String> = About(
    "原声" to "All effects off.",
    "KTV" to "Karaoke room: reverb with a light echo.",
    "唱歌" to "Reverb, a touch of chorus and more treble.",
    "喊麦" to "Strong echo and compression for shouting over music.",
    "炸麦" to "Everything overloaded on purpose. Very loud.",
    "主播" to "Clean, even voice with the noise gate on.",
    "大厅" to "Large hall with a long tail.",
)
