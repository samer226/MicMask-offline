# Changelog

This file records the changes in each MicMask version. On release, CI uses the matching version's section as the GitHub Release notes and writes it into update.json for the in-app update check.
Format: one `## [version] - YYYY-MM-DD` section per version; the version matches `versionName` in `app/build.gradle.kts`, and the tag is `v<version>`.
Forced update: write a line on its own in the section, `min-version: x`; apps below that version must update (this line does not appear in the release notes).

## [3.3.0] - 2026-12-31

- Speak (Library → Speak) understands Lebanese in Latin letters, such as "kifak, shu 3am ta3mel", and shows how it will be read. English, French and Arabic can be mixed: every sentence gets a voice of its language by itself.
- Speak is faster: the sound is made while you type and sentence by sentence, and the voices stay loaded for a minute.
- Speak: "Talk instead of typing" writes what you say into the text field, on the phone. If you like, the synthetic voice says it at once. During a call the others hear nothing while you talk.
- Recordings in Speak: tap one to play it, let it play when you type certain words, or give the synthetic voice its sound (needs the MeanVC2 model).
- New recognition models can be imported: NeMo for English, French, German and Spanish, and Moonshine for Arabic. Addresses are on the "Model download links" page.
- The manual calls "Different microphone" by the name it has in the app.

## [3.2.0] - 2026-12-30

- "Never my real voice" (Settings → Voice changing settings): the apps you choose hear silence whenever they aren't getting your changed voice, also after a crash or when you stop the voice changer during a call. Needs Shizuku or root.
- Speech mode translates (Speech mode settings → Translate into): you speak English, French or Arabic, and the synthetic voice speaks another of these languages. Everything runs on the phone. Needs the file `MicMask-translation-1.zip`, imported once. If a sentence can't be translated, nothing is spoken.
- Speaking rhythm was measured: with "Rhythm change" at 100 % a program that hears only your rhythm names you in 28 % of cases instead of 73 %. "Shuffle pause rhythm" and "Shuffle sound timing" alone hide almost nothing; the help, the voice guide and the manual now say so instead of recommending them.
- A cloned AI voice was measured: a speaker recogniser that knows only your real voice names the right one of 26 people in 5 % of cases (guessing: 4 %), and in 50 % if it already knows your changed voice.
- The help for "Button changes the voice" says that the setting needs Shizuku or root.

## [3.1.0] - 2026-12-28

- Basic Voice: a secret voice per contact. Add names, tap one before the call: that person always hears the same voice, and every contact hears a different one. Also in the floating window.
- Background alarm (Settings → Privacy): a siren, train, dog, bell, music or other sound that gives away where you are makes the phone vibrate, or mutes you until it's over. You choose which sounds count. Off by default.
- "Check before you send" looks at a finished recording and answers four questions: can one still recognise you, does the background tell where you are, are names, numbers or addresses said, does the file name give something away. During a call with "Talk first, send later" it can check every sentence before it goes out.
- The recordings library can write down what is said in a recording ("Show text"), on the phone and without internet.
- Speech mode can leave out phone, card and bank numbers, e-mail and web addresses: the voice says "number" or "address" instead (English, French, Arabic).
- A volume or headset button can switch between two voices during a call; one or two buzzes tell you which one is on.
- With "talk first, send later", laughs, coughs and other expressions are moved to the pitch and tone of your AI voice instead of being sent as recorded.
- Phone tab: "Test everything" leads you step by step through every way of changing the voice, measures what other apps really hear, says in one sentence what works and what to try if not, and makes a report without personal data that you can copy or share.
- The explanations behind all "?" buttons, the manual, the voice guide and the page with the model addresses are now in French and Arabic too. The app shows them in its own language. Both were translated by a machine.
- In the Arabic manual, commands and addresses stay readable from left to right.
- The strength "Light" is no longer called "Clair" / "فاتح" (the colour) in French and Arabic, but "Léger" / "خفيف".

## [3.0.1] - 2026-12-28

- Fixed: version 3.0.0 of this fork crashed when it was opened. The merge had made the app's central list of settings longer than Android allows, and no test had looked at that. A test does now, and so does the check of every finished app file.

## [3.0.0] - 2026-12-26

New in this fork:

- The original's 3.0.0 is merged (its list is below). Left out, as always: everything that needs the internet, here the link to the original's download site for skins.
- Every new knob, card and switch has a "?" with a plain explanation. All new menu texts are in English, French and Arabic; the explanations and the manual are still in English only.
- Presets of the original app can be opened here and the other way round, although this build has far more settings: a preset carries both.
- "Voice echo" is the English name of the mixer's echo unit; the original calls it "Reverb", which it isn't.
- The manual explains the sound card, the mixer, backing music, the kX Rack and JamesDSP.

From the original:

MicMask 3.0 major upgrade: virtual sound card mode. It puts a whole sound card (kX rack, mixer, backing track, Sound Pack) into an Android phone, sending singing, shouting and fun straight into the microphone of QQ, WeChat, games and other apps.

**Virtual sound card**

- kX rack: import kX settings (.kx) and run the kX plugin chain on the phone in real time; thin sliders and number input on the plugin page, restore imported values / plugin defaults; kX rack floating window to tune parameters at any time, with skin support (.mkxs, background can be an image, GIF, animated WebP / APNG, or MP4)
- Mixer: three channels for voice / SFX / backing track, two buses for send (what the other side hears) and monitor (this device); quick switches (virtual sound card, monitor, Noise Reduction, ducking) with mode, chain latency and backing track delay info; the mixer floating window has Main / Backing track / SFX pages and its position can be locked; mixer skins (.mmcs), several built in, and new ones can be created
- Backing track: import local files or capture the backing track another app is playing, with automatic alignment and manual fine tuning; "Keep backing track from being interrupted" keeps it going and resumes automatically when a recording app takes over; explanation and confirmation before capturing
- Talk-over ducking: automatically lowers the backing track while you speak (only for send and monitor)
- Reverb: separate echo unit with adjustable amount and position, keeps the tail when turned off; long-press Reverb / ducking in the floating window for detailed settings
- Sound Pack: "SFX" page of the mixer floating window, card / list views, can be auditioned locally

**Other**

- The "Blowout" preset is renamed "Mic Blast" (old selections migrate automatically)
- Cancelling the selection in any "Import from file" under Advanced now shows the same notice; the three groups of sliders under Advanced are now small
- System preprocessing diagnostics, with an experimental option to turn off echo cancellation / Noise Reduction of the other side's recording session
- Fixed: kX rack skin list thumbnails not refreshing after pinning to top; fixed the kX rack floating window not appearing after restarting the app
- The mixer card expands automatically after its switch is turned on, consistent with other modules

## [2.1.4] - 2026-12-25

New in this fork:

- 13 more vocal expressions by women and men: dog, cat, rooster, cow and sheep impressions, "uh-oh", "whoa", booing, whining, yodelling, ululating, throat singing and beatboxing.
- Sounds the AI voice can't do, such as a sniff or a snore, are moved to its pitch and tone instead of being sent as recorded.
- Stutter, lisp and wet lisp with adjustable strength, for Basic and AI voices, live and in recordings.
- Settings > Speaking rhythm: live speaking speed from 80 to 120 % and automatic breaths, in every mode.
- Eight light accents for Basic voices. Speech mode shows the accent of imported English voices and lets you choose one.
- French and Arabic: all menu texts are translated now (329 were still in English).

The original's stable release after 2.1.3, merged into this fork. Left out: everything that needs the internet (update check, website, sponsor wall). Besides the test versions below:

- One "Play aloud while sending to mic" switch for the sound pack and local audio pages (like "Loop when sending to mic"). On in either before the update = on.
- Fixed: a sound or local audio went on playing after voice changing had stopped, and the next start went on from there. A new volume applies at once.
- Floating window: a progress bar with the time while local audio plays, drag it to jump. The end of a sound is judged by where it really is, also after a jump.
- Floating window: the mode buttons are rebuilt only when something changes, not every second. If you never set its height, it stops growing at about 78% of the screen and scrolls inside, so nothing ends up off the screen.
- Start screen: Android 12 and later draw the icon in about 1 second. It ends early when the app is ready, and stays still if animations are off.
- Exported logs include the state of the system's audio (with Shizuku or root), and other apps starting or ending a recording during voice changing is logged: helps to find out why a screen recorder hangs.
- Some Xiaomi / Redmi phones (HyperOS, Android 15) refused to start with Shizuku ("Given calling package android does not match caller's uid 2000"): the system setting is now read in another way and the start is tried again. Other phones aren't affected.

## [2.1.4-alpha.17] - 2026-12-24

**The module is build 6 now: if you use the in-process feed, flash the module of this version and reboot.**

- Fixed: changing advanced settings or the pitch several times in a row could hang for about 30 seconds until the voice changer restarted. Reloads are merged and queued now.
- Monitor volume: the position where you let go always counts.
- Dimensity NPU: if the speech analysis or the pitch hangs for seconds, this session goes on with the CPU (the NPU gets one more try at the next start). The recording buffer is larger, so words said around the push-to-talk key aren't lost meanwhile.
- Dimensity NPU vocoder: a failed trial run is tried again after an update. If it can't be used, NEON and the ORT full graph are compared and the faster one is used. Less delay at the start. "Latency too high?" says so and sets the vocoder to Auto with one tap.
- In-process feed: ByteDance apps (Douyin, Toutiao and others) load in a compatible way, so they no longer hang on their splash screen.

## [2.1.4-alpha.16] - 2026-12-23

- "Live Monitor" and "Monitor volume" are below "Compatibility recording" in the settings now.
- Noise reduction: joins the pieces by the length really recorded; steady speech and singing no longer slowly count as noise, while hum and whine are still learned; faster with the same result.
- FCPE pitch reuses what the last block already worked out.
- A paused NPU vocoder is released when the voice changes or voice changing stops. The Dimensity NPU vocoder's first check looks at the whole output.
- Stopping and starting again at once: old status checks no longer disturb the new session.
- "Is the target app recording" no longer counts the system's own recordings and notices at once when it stops.
- Voice index: sorted by similarity when there are few candidates.
- Results of the benchmark, thread search or calibration no longer overwrite a voice or setting chosen meanwhile.
- Previews stop at once, and switching between them quickly no longer causes errors.

## [2.1.4-alpha.15] - 2026-12-20

**Offline fork, 2026-12-24.** Vocal expressions, and AI voices for slower phones. Checked on a computer, not tested on a phone yet.

- New: vocal expressions. Sounds → Expressions has 115 sounds people make without words (cough, clear your throat, sniffle, sigh, laugh, cry, yawn, gasp and many more), each by women and by men. One tap here or in the floating window plays one into the call. It goes through the Basic or AI voice changer you are using, so it comes out in the same voice as you; a switch sends the recording unchanged instead. A cloned voice can only speak, so with it only the spoken ones ("oh no", "hmm") are changed, and laughs, coughs and the like are sent as recorded. About 40 in 100 recordings are of real people, the rest are made by computer.
- New: the app sets itself up for your phone. The speed test on the Phone tab now says in words whether trained and cloned voices run smoothly, shows for every setting what is set and what suits this phone, and applies it. You can switch that off, apply it by hand or change each setting yourself.
- New: "Talk first, send later" on the AI Voice page, for phones that can't keep up. Hold, say a sentence, let go: the whole sentence is changed and then played into the call, without breaks.
- New: cloned voices no longer stutter on slow phones. "Refinement steps" on Auto takes a step away before the sound breaks up and adds it again later. If a trained voice can't keep up, the app changes to the lighter pitch method FCPE and says so, or offers other ways.
- New: every trained voice shows how heavy it is: Light, Medium or Heavy.
- New: one starter file with all the base models, linked in the app, instead of collecting single files.

**Offline fork, 2026-12-23.** Four more protections on the Basic page under "Voiceprint protection", for what a new voice colour leaves alone. Measured on recordings, not tested on a phone or listened to yet.

- New: "Remove room echo" learns how fast your room falls silent and turns down what is only left over from the sound before. In simulated rooms the tail after a word became 12 to 14 dB quieter. "Maximum privacy" turns it on.
- New: "Standard nasality" and "Standard voiced consonants" (m, n, l, r, v, z) move two speaking habits toward one level for everybody. "Mask redundant voice traits" and "Maximum privacy" turn them on.
- New: "Standard voice quality" gives everybody the same vocal cords, without breathiness or creak. It costs some clarity (a small speech recogniser misheard 19% of the words instead of 11%), so no privacy switch turns it on.
- Fixed: "Standard consonants" also turned down vowels whose pitch got lost for a moment. The anonymity profile "Rebuilt voice" uses it and keeps its shields after a new measurement.
- The help now says what "Mask redundant voice traits" costs: a small speech recogniser misheard more than half of the words.

**Offline fork, 2026-12-22.** Everything from the original's alpha.6 to alpha.15 that works without the internet, plus the changes below. Not tested on a phone yet.

- Push to talk and "Hold to record preview" keep the AI loaded and awake, for trained and for cloned voices, so the first words aren't late or missing.
- GPU: a GPU you chose stays in use while it finishes within 80% of the time available, one interrupted check no longer bans it, and the Phone tab says why it isn't used.
- The processor switches on the Phone tab also know the NPU of Dimensity chips.
- "Model download links" explains for every model where to get it, also from places other than the MicMask author's, and how to add it by hand.
- All messages and logs are in English at the source. The French and Arabic screens show the engine's technical messages in English.
- Left out because they need the internet or because this fork has its own: Link, model repositories and downloads, updates, the website, feedback, the sponsor wall, the original's quick settings tile and its mute button in the floating window.

From the original:

- New: "High-frequency restoration" for cloned voices (AI Voice → Advanced → Experimental, off by default). It adds the tones above 8 kHz with LavaSR or NovaSR, can be switched while the voice changer runs, and changes to a lighter way by itself if the phone can't keep up.
- New: "Monitor volume" under "Live Monitor", 0–100%. It only changes how loud you hear yourself.
- The volume of sound packs and local audio moves in steps of 1%, and you can type the number.
- Snapdragon: when the output track has to be replaced while the voice changer runs, the rest of the current piece goes to the new track instead of being lost. The ear monitor keeps what didn't fit into its buffer, so fewer syllables are missing.
- Fixed: QQ went back to the real voice after several voice messages in a row. If the target app has just recorded, MicMask now always waits at least 8 seconds before it treats the call mode as a phone call.
- Fixed: "pure silence" was reported during pauses in speech on vivo and iQOO phones. Now only if the system reports a mute, or if an app records and gets nothing but silence for 8 seconds.
- "Latency too high?" counts the tablet chip MT8799 as a Dimensity 9400 or newer.
- "Reset to defaults" lists what you have changed. "Customized" only looks at settings that apply to the selected kind of voice. Deleting the FCPE model or the NPU component asks first.

## [2.1.4-alpha.14] - 2026-12-20

- Fixed: QQ said that audio is forbidden after three or four voice messages in a row.
- Fixed: Douyin recordings weren't changed while a Bluetooth headset was connected. MicMask takes over again up to twice per recording, and says so if the system keeps the app on the phone's own microphone.
- Fixed: importing `.pth` files trained with Applio. Models with a single speaker work, converting needs less than 24 MB of memory instead of about 200 MB, and models with another vocoder than HiFi-GAN get a clear message.
- "Latency too high?" offers "Try MeanVC2" if an RVC voice is 2500 ms or more behind.

## [2.1.4-alpha.13] - 2026-12-17

- Fixed: record-then-play with a cloned voice reported a missing synthesizer model. It now converts the whole recording with MeanVC2.
- The notice about missing base models names the missing file and lets you pick files right there.

## [2.1.4-alpha.12] - 2026-12-16

- New look, all of it adjustable under Settings → Appearance: blurred top bar, bottom bar in soft glass or liquid glass, side rail on wide screens, new drop-down panels, spring animations for buttons, smoother corners and folding. In battery saver mode the blur is switched off.
- Fixed: "Back" returns to the page you came from, the status line stays on one line, and switching between light and dark no longer jumps to the home page.

## [2.1.4-alpha.11] - 2026-12-15

- Cloned voices: MicMask checks before starting that the real-time kit is complete and names what is missing. They no longer ask for the base models of RVC.

## [2.1.4-alpha.10] - 2026-12-15

- "Extract voice" is now the first entry under "More".
- Fixed: handing the models to the voice process could time out while the app was in the background. The time limit grows with the size of the models, and time in which the system had paused the app doesn't count.
- Fixed: the voice changer gave up at once if the microphone couldn't be opened. It now tries three more times.
- Exporting a voice together with its base models includes the pitch model this voice uses.
- Module: fixed the wrong message "Zygisk 4, the app needs 5".
- Clear messages if Shizuku isn't installed, and a warning about Magisk Alpha below Android 13, where phones got stuck while starting.
- Dimensity 9400 and newer are rated like Snapdragon 8 Gen 3 and newer.

## [2.1.4-alpha.9] - 2026-12-15

- New (experimental): clone a voice from 5–10 seconds of speech with MeanVC2 (AI Voice → More → Extract voice). Real-time, with switching between voices while running, pitch shift, export and import. Voices are labelled RVC or MeanVC2.
- New: "Floating recorder", a small window that records the microphone or, from Android 10 on, the sound of other apps. For cloning, sound packs, local audio and file conversion.
- Scope: apps in clones and work profiles are listed and changed separately.
- Sound packs: move sounds to another group, rename groups.
- Fixed: with more than 16 target apps the AI voice turned into the basic one. Now up to 64 work.
- Fixed: crash at the start on Android 8.0 and 8.1.
- Fixed: the floating ball appeared by itself after the system had closed the app, and the control window lost its scroll position after each sound.
- If the folder for the models can't be created, the real reason is shown.

## [2.1.4-alpha.8] - 2026-12-13

- Dimensity NPU: a single failed step no longer moves the whole session to the CPU, and what was said during a stall is no longer lost.
- Snapdragon: fixed noise after switching voices while running (out of memory).
- Longer blocks are also chosen when the speech analysis can't keep up, not only the synthesis.

## [2.1.4-alpha.7] - 2026-12-13

- New (testing): Dimensity NPU for the vocoder, the speech analysis (HuBERT) and the pitch (RMVPE), from Android 12 on, without any extra files.
- New (testing): Snapdragon NPU also for the pitch, and a new version for the speech analysis. On a Snapdragon 8 Gen 3 the pitch takes 13 instead of 54 ms and the analysis 23 instead of 105 ms.
- The AI keeps running through the first 10 seconds of silence, so the first word after a pause breaks up less often.
- The automatic tier may choose 0.25 s if analysis and vocoder both run on the NPU.
- If preparing the NPU makes the voice process crash twice, MicMask remembers it and uses the CPU.

## [2.1.4-alpha.6] - 2026-12-09

- Only changes to Link, which this fork doesn't have.

## [2.1.4-alpha.5] - 2026-12-08

Test build, not verified on a real device.

- Fix: in the local voice list, the "Configured" tag next to the voice name took up width, so the name was truncated with an ellipsis. "Configured" is now merged into the secondary info line under the name (the same line as "Compatibility mode · Pinned · In use · Size"); the name gets the whole line and wraps if too long (up to 3 lines). Manual manual-rev 2026120151 (not verified on a real device)
- Fix: after both tiers of a .pth import converted successfully, it still failed with "Missing converted model X_stream_qdq.onnx", the same for any voice imported, and every launch showed "Pending voice installation". Cause: files in the pending installation (models/.pth-ready) left over from a failed import in 2.1.4-alpha.3 were missing, so handling it before each import failed. Now, when a leftover pending installation is incomplete (a tier is in neither the pending directory nor the internal directory, or only one tier remains and the marker is missing), one log line is written, "pth install: leftover pending installation incomplete, discarded (voice=... missing ...)", and the whole thing is deleted, no longer affecting later imports and launches; the discarded voice needs to be imported again. Includes JVM unit test PthStaleReadyTest (not verified on a real device)
- New: "Per-voice settings" master switch (AI → Advanced, above "Restore defaults"), off by default, also off for upgrading users. When off, behavior returns to what it was before this feature: all voices share one set of pitch, gain, formant, retrieval, etc. settings; switching voices does not read or write per-voice settings and shows no settings prompt; "Configured" is not shown; export does not include settings; settings carried by an imported package are stored but not applied (if the device already has different settings, the local ones are kept and no question is asked); "Restore defaults" only restores the shared set and does not offer clear-all; the per-voice settings already stored are kept, not deleted. When on, behavior is the same as alpha.3/alpha.4 and takes effect immediately: if the current voice has settings they are loaded, otherwise the current settings are saved as its settings; when turned off, the values at that moment (the current voice's settings before turning off) are kept and shared by all voices. Log: "Voice settings: master switch → on / off ...". Pure logic comes with JVM unit test VoiceCfgSwitchTest. Manual manual-rev 2026120152 (not verified on a real device)
- When exporting a voice, "Include this voice's settings" now defaults to off (unchecked), even when the master switch is on; it is included only if turned on manually; when the master switch is off this option is not shown and nothing is included. Manual manual-rev 2026120153
- In "AI → Advanced → Experimental features", "First-sentence buffer protection (experimental)" (shown on Snapdragon only) is moved before "NEON merged compute (experimental)"; order change only
- Module (build 3 → 4, version name 2.1.4-alpha.5, must be reflashed together with this version of the app) boot-hang self-rescue (not verified on a real device; the state machine was only simulated in a sandbox):
  - If the previous boot did not complete (boot-completed was not reached and ≥45 seconds passed since the module's boot script, or the watchdog actively rebooted, or system_server / zygote restarted ≥2 times) → the next boot automatically enters "soft disable": the system privileged app is not mounted (System Permission mode) and the in-process audio-feeding Zygisk part is not loaded, while diagnostics still run; on Magisk this takes effect on the same boot, ahead of Magisk's own disabling of all modules on the 3rd boot. If it fails once more after soft disable → write disable to disable the module entirely
  - Boot watchdog: if system_server or zygote restarts 3 times before boot completes → actively reboot the phone, and the next boot is treated as a failure; at most 2 times per hour. A complete hang with no activity does not trigger an active reboot (it may be first-boot optimization); the user needs to force a reboot once
  - Boot diagnostics: each boot records stage timestamps (including the Zygisk stages), captures logcat / dmesg in the background with a time limit, keeps the most recent 4 on a rolling basis, and takes an incident snapshot on rescue; the summary and log bundle are handed to the app's private directory, and full diagnostics are in /data/adb/micmask/diag
  - App: on launch it shows "Last boot was abnormal, module automatically downgraded" (time, suspected cause), with options "Export logs and report / Restore system permissions only / Restore in-process audio feeding only / Restore all / Keep disabled" (restoring needs ROOT and takes effect after reboot); afterwards it can be re-enabled in "Settings → Run mode → Module rescue". "Export logs" bundles module diagnostics (module-diag/, with full diagnostics when ROOT is available)
  - In-process audio feeding is no longer loaded into critical system processes (SystemUI, launcher, Google Play services and their processes, GSF, Play Store, phone, call management, settings, permission controller, network stack, Bluetooth, NFC, system content providers, etc.): the module skips them directly, the target app list no longer lists them, and any already selected are highlighted in red with a prompt to deselect. The list comes with JVM unit test ZygDenyTest (checked consistent with the module source)
  - When flashing, a privapp allowlist is generated from the privileged permissions the installed app actually requests (a built-in list is used if they cannot be obtained), so new privileged permissions added in future app versions will not hang boot due to a missing allowlist entry
  - The module supports one-tap update in Magisk / KernelSU / APatch (updateJson; separate channels for test and stable builds). Please update the app before updating the module
  - Manual manual-rev 2026120154; for logs see docs/lag-prompt.md "2.1.4-alpha.5 new logs". Pure logic comes with JVM unit test ModuleRescueTest

## [2.1.4-alpha.4] - 2026-12-08

Test build, not verified on a real device.

- The Link page now shows encryption status with an icon instead of an emoji
- Fix: when the app's external data directory (Android/data/com.taocrypt.micmask) is not writable (e.g. wrong ownership after clearing data / reinstalling), importing a .pth voice failed entirely after a successful conversion because the old external copy could not be deleted, and every launch showed "Pending voice installation". Now if it cannot be deleted, only one log line is written and the installation completes as usual; when looking up that voice's files, the new file in the internal directory is preferred; on launch, if the external directory is detected as not writable, a one-time prompt is shown (delete that directory with a file manager or root, then restart the app). Logs: "pth install: old external copy could not be deleted ...", "External data directory not writable: ...". Manual manual-rev 2026120149 (not verified on a real device)
- Fix: when sending to the mic, with both "Play locally while sending to mic" and "Live ear monitor" on, the sound effects could not be heard on this device. Since 2.0-alpha.58 the ear monitor carries only the voice, not sound effects, but while sending to the mic local playback was skipped whenever the ear monitor was on, so neither side had it. Now local playback happens even when the ear monitor is on (app media stream, volume follows media volume) without playing twice; the sound sent to the other side is unchanged. Log: one line per send, "Send to mic X: play locally while sending=... ear monitor=... (ear monitor excludes sound effects) → hear sound effects locally: ...". Manual manual-rev 2026120150 (not verified on a real device)

## [2.1.4-alpha.3] - 2026-12-08

Test build, not verified on a real device.

- Fix: with the USB-connected PC version, the phone's "Receive" kept showing "Port 47310 is in use" and the PC could not send to the phone. Cause: the PC version's USB mapping (adb reverse) made adb on the phone occupy 47310. Now when the receive port is in use, it first checks whether it is a USB mapping: if so it switches to "USB receive" - no longer listening; after the phone's "Send" connects to 127.0.0.1, the sound returned by the PC is received on the same connection and injected (sending does not open the mic automatically; when not connected, the card prompts to connect to 127.0.0.1); after USB is unplugged it switches back to normal receive automatically. Requires the PC version updated the same day (which removes the forward 47311 that could never succeed). Log: "USB receive ..."
- When the receive port is occupied by another program, the prompt now reads "May be the PC version's USB mapping, or another program on this device / another MicMask"; automatic retry backs off 5, 10, 30, 60 seconds, stops after at most 10 attempts with a prompt, and the log retry count now reads "attempt n/10" (previously it always showed attempt 1, with no limit)
- Manual (manual-rev 2026120144) and "User guide" now cover bidirectional USB usage
- "Codec preference" description clarified: it determines what codec others use when sending to this device; when this device sends, it follows the receiver's setting (such as the PC version's new "Receive codec"). Previously the phone chose PCM to send to the PC but it was still Opus, because the PC version's receiver was fixed to Opus; this needs the PC version updated the same day (adds "Receive codec"). The send log gains a line "Link: send codec → ... using X per the peer's receive preference", stating why the actual codec was used. Protocol and default behavior unchanged; manual manual-rev 2026120145
- New (experimental): under "AI → Advanced → Experimental features → Formant" there is now "Formant algorithm": PSOLA (default, the previous approach) / Envelope (experimental). The envelope algorithm uses a streaming STFT (40 ms window at 48 kHz, 10 ms hop, exact window-squared denominator) + true envelope (cepstral low-pass 1 ms, 20 iterations) to shift formants by 2^(semitones/12), keeping phase and harmonics as is: pitch is unchanged, and unvoiced consonants change too; when shifting down, a raised cosine pulls back only in the high-frequency bands that would go out of range, so sibilants are not frozen. About 30 ms extra latency (counted in "Latency about"), more CPU (about 18 ms per 0.3 s block on JVM, real-device test pending); with formant at 0 it is fully pass-through and uses no CPU. The algorithm idea and parameters follow the RVC enhancement pack, implemented independently in Kotlin (core FormantEnvShifter, with pure JVM unit tests). The "Voice parameters" log line includes the formant algorithm, and "live summary (20 blocks)" includes per-block envelope time. Manual manual-rev 2026120146
- New: per-voice settings. Each voice separately remembers pitch shift, volume gain, formant (including formant algorithm), retrieval ratio, unvoiced protection, loudness follow, pitch algorithm, phase lock; tier, silence threshold, threads, vocoder, NPU, noise reduction, core binding, scheduling diagnostics, etc. remain global. When switching voices, the current values are first saved back to the old voice; if the new voice has settings they are loaded (prompt "This voice's settings were loaded automatically"), otherwise the previous voice's current values are carried over and saved as its settings (prompt "This voice has no separate settings; the previous voice's settings were carried over"); during hot switching while voice changing, the new voice's values are pushed to the injection process after it starts producing sound (also effective in shell mode). On the first launch after upgrading, settings are created only for the current voice from the current settings. Deleting a voice deletes its settings too. Log: "Voice settings: A → B loaded this voice's settings / no separate settings, carried over from the previous voice: pitch=... formant=..."
- Local voice list: voices that have separate settings show a "Configured" tag next to the name
- The Advanced page "Restore defaults" now first shows a confirmation dialog: global items are restored as before; the current voice's formant (including algorithm), retrieval, protection, loudness, phase lock, and pitch algorithm return to factory values and are saved back to the current voice, other voices are untouched, and pitch and gain are untouched. You can check "Also clear all voices' separate settings" (unchecked by default); when checked, the current voice immediately re-creates its separate settings with the restored values (pitch and gain unchanged), after which slider changes are recorded as usual, "Configured" remains only on the current voice, and other voices are rebuilt by "carry over" when switched to later
- Snapdragon: the real-time voice-changing startup now has complete staged logs (RVC_STARTUP gains path, RVC_START_FLUSH gains gen / loadEngineMs / atMs, new RVC_START_PCM and RVC_START_PLAYOUT), to align the time of each stage from "start voice changing" to "sound output"; logs only, behavior unchanged. Thanks to zugsj666 (PR #8)
- New (experimental, Snapdragon only, off by default): "AI → Advanced → Experimental features → First-sentence buffer protection (experimental)": during silence the output buffer keeps extra "features + synthesis + 70 ms" (at most one block length), reducing the first sentence being swallowed after silence; the cost is slightly higher onset latency, up to about one block length. "Restore defaults" turns it off, shared by all voices. The original PR enabled it by default on Snapdragon; this version makes it a switch, off by default, pending same-device comparison and receiver-side recording verification. The "Voice parameters" log line includes "first-sentence buffer protection=", and Snapdragon RVC_START_FLUSH includes firstSpeechGuard=. Manual manual-rev 2026120148. Thanks to zugsj666 (PR #9)
- Exporting a voice gains "Include this voice's settings" (on by default, greyed out when the voice has no separate settings), written to the config field of micmask-voice.json in the export package (format unchanged, ignored by older versions); when importing a package with settings they are stored as that voice's settings, and if the device already has different settings a dialog asks "Overwrite / Keep local". Pure logic VoiceCfg (with JVM unit test VoiceCfgTest). Manual manual-rev 2026120147

## [2.1.4-alpha.2] - 2026-12-06

Test build, not verified on a real device.

- With third-party apps (WeChat, QQ, etc.), sound only came about 2 seconds after the mic was opened: when MicMask's recording is muted by the system within 2 seconds after the target opens the mic, it now takes over again immediately (switching to accessibility recording / rebuilding the recording, in the same order as before) instead of waiting the full 2 seconds; otherwise unchanged. Log: "Target mic opened and immediately muted, rebuilding now"
- Trimming the old backlog when the target opens the mic is more aggressive: when the 1 second before the mic opened was all silent output, the output backlog's trough is pulled down to half of the prebuffer (at least 150 ms), where before it was "prebuffer + margin"; if a dropout occurs within 2 seconds after trimming, this voice-changing session reverts to the original criterion (weak-device protection). Log: "Target mic opened: trimmed old backlog ... (aggressive criterion / original criterion ...)"
- When the input channel is set to "Bluetooth headset", settings and the first selection explain that the Bluetooth mic puts the headset into call mode, during which video / music becomes mono and quality drops, and recommend using the built-in mic (can be switched to the built-in mic in one tap)
- New "On-demand hold" (shown only when Bluetooth headset is selected, off by default): holds the Bluetooth call link only while the target app is recording, and releases it 3 seconds after recording stops (video / music returns to stereo); when the mic opens, the built-in mic fills in first, and once the link is established (about 0.5-1.5 seconds) it switches to the Bluetooth mic. Log: "On-demand hold: ..."
- Fix: when the input channel was set to Bluetooth headset but no Bluetooth headset mic was found and it fell back to automatic, the call link previously opened for Bluetooth was not torn down, leaving the headset stuck in call mode
- Each time the target app stops recording, a "Target window summary" line is written (dropped blocks, median block time, big-core frequency, foreground app, scheduling mode); when an app's recording has many dropped blocks (≥ 20%) and the big cores are capped below half of peak, the status line shows "X was throttled while recording", and the first suggestion in "Latency too high?" is to set scheduling to automatic, backlog to 3 blocks, and turn on performance mode (scheduling and backlog can be changed in one tap)
- Under 27-version scheduling, the status line's real-time rate underestimates overload (dropped blocks are not counted, and the remaining blocks actually run faster): when there are in-flight full-drop blocks among the last 30 admissions, the real-time rate is at least "demand ÷ processed"

## [2.1.4-alpha.1] - 2026-12-05

Test build, not verified on a real device.

- After a dropout in AI real-time voice changing, the output playback target falls back faster: after a stable period without dropouts (5 s for the 300 ms tier, 8 s for the 500 ms tier) it halves once, and returns straight to baseline once within 30 ms. Previously it took 32 blocks to halve, so the 500 ms tier took nearly 2 minutes to go from "baseline + one block" back to baseline, during which occasional dropouts restarted the count, keeping the latency trough high for a long time (inferred, not verified on a real device). Log "RVC_OUT_TARGET" records each target change
- Dimensity: a switch from 300 ms to a longer block happens only under sustained overload (in the last 2 minutes more than half of the blocks at the current tier exceeded budget, or many dropouts with substantial over-budget, or recording backlog keeps growing); a few dropouts caused by a brief stutter no longer trigger loading a longer block. Log "live long-block switch deferred"
- The "RVC_START_FLUSH" log is written on every engine start, with session number, first / reload, load time, discarded duration and block length; the behavior of discarding recording made during loading is unchanged (both first start and reload discard)
- Snapdragon: the NPU architecture is now recognized correctly when the SoC model has a suffix (such as SM8650-AB)
- Snapdragon: the 48k→16k decimation for HuBERT input now uses native NEON (following PR #5 @zugsj666); before first use it is compared bit by bit with Kotlin and used only if identical, otherwise it falls back to Kotlin
- "Latency too high?" self-check: when system thermal is high, thermal headroom is near its limit, or CPU temperature is very high while voice changing, the first suggestion is "Phone is overheating and throttling", recommending cooling down and closing background apps; the check result shows thermal headroom and CPU temperature

## [2.1.3] - 2026-12-05

Stable release after 2.1.2, including all changes of 2.1.3-alpha.1 (see the test-build section below for item-by-item notes) plus the following additions.

**Highlights since 2.1.2**

- New "Latency too high?" self-check on the AI Voice status line: checks chip, temperature, battery / power saving, memory, tier and real-time rate, Bluetooth, and compares latency inside MicMask versus after switching to other apps, gives de-duplicated suggestions, some with one-tap fixes; it can also be changed to show only "Smooth / Slow"
- When downloading models or voices is persistently slow or interrupted, a network explanation with three options is shown once (switch to a backup repository, switch network, or download manually from the Tencent channel)
- Log export gains "Problem type"; once chosen, the file name is prefixed with "[type]" (such as "[High latency] title.zip"), so received logs can be categorized at a glance
- The "This phone cannot use Shizuku injection" dialog gains "Download module", which opens the official site's module download page
- Model repository: can be shared / copied, "Add repository" auto-detects the clipboard; adding the official repository explains that voices are community-maintained and for trial only, and adding an unofficial repository requires confirming the risk; when fetching completes, a prominent prompt points to the AI Voice page, and repeated refreshing is blocked

**New in this release (after 2.1.3-alpha.1)**

- Adding the official model repository (address contains Taocrypt/MicMask) shows a one-time notice: voices are community-maintained, for trial only, with no guaranteed results; this project provides no additional voices (especially unauthorized or copyrighted models); authorized voices can be contributed by PR to the repository or hosted in your own repository; MicMask is open source and free, see the repository README for the disclaimer
- Settings → Model repository: after a successful fetch, a prominent prompt says how many voices were obtained and can take you to the AI Voice page in one tap; no repeated refresh while fetching, and tapping again within 10 seconds of a refresh only shows a prompt
- A model repository can be shared / copied to others; "Add repository" auto-detects shared text or a repository link on the clipboard and fills it in (already added ones only show a prompt)
- Adding or changing to an unofficial repository shows a risk confirmation first, and it is saved only after confirming

## [2.1.3-alpha.1] - 2026-12-05

- New "Latency too high?" on the AI Voice status line: lists common factors and checks this device's chip, temperature, battery / power saving, memory, CPU, tier and real-time rate, Bluetooth headset, and compares latency "inside MicMask / after switching to other apps", giving de-duplicated suggestions (switch to a faster tier, use a more powerful phone, use Link, turn off power saving, turn off battery optimization, etc.), some with one-tap fixes; the result is attached to the exported log
- "Still feels high": the status line can be changed to show only "Smooth / Slow" (long-press to see numbers), and AI advanced setting "Show latency values" restores it; logs still record the numbers
- When downloads of models / voices / NPU etc. are persistently slow (average < 100 KB/s for 15 consecutive seconds) or retried / failed due to network interruption, an explanation is shown once: usually a network problem; you can switch to a backup repository, switch network (such as mobile data), or download manually from "Sound sharing" in the Tencent channel; shown only once per download, and the failure message also carries this sentence
- Log export gains "Problem type" (High latency / Slow or interrupted download / Audio cutting or stutter / Other side cannot hear / Other), written into the log; choosing "High latency" runs the latency self-check first, and choosing "Slow or interrupted download" shows the network explanation first
- The "This phone cannot use Shizuku injection" dialog gains "Download module", which opens the official site's module download page (requires reading the full disclaimer and waiting for the countdown, including conflict and boot-hang handling)

## [2.1.2] - 2026-12-05

Stable release after 2.1.1, including all changes of test builds 2.1.2-alpha.1 to alpha.7 (see the test-build sections below for item-by-item notes).

**Highlights since 2.1.1**

- AI Voice gains "Post effect" (None / Basic Voice / Virtual Sound Card), which applies a Basic Voice voice or sound card knobs on top of the AI result, with one-tap cycling in the floating window
- Model repository: voice preview (male / female source sound comparison), "Complete" for missing files, and manifest check with automatic address correction when adding a repository
- New "Settings › Other › Backup and restore": settings, presets, repositories, voiceprints, frequently used voice lines, etc. packed into a local zip
- AI real-time voice-changing latency: recording made during loading is discarded at start, output buffer is reclaimed automatically, prebuffer is adaptive, noise-floor segments can be trimmed, giving lower and more consistent latency at start and over long runs; filling silence for dropped blocks now fades out and in in sequence, reducing electronic artifacts; auto tier-down keeps the power-saving tier when it cannot keep up
- Status line "Latency about" corrected: previously after the mic opened, block length and processing time were counted twice, showing several hundred ms too high (normal only after hot switching); now unified; actual sound latency is unaffected
- Voiceprint threshold "Suggested pass threshold"; Link ear-monitor volume and receive-level logs
- The top three segments of the voice-changing page now only turn pages, and floating-window buttons can be swiped left and right and adapt to width; double-tap on the bottom bar returns to top; quick log export changed to long-press; fixed exported voice being 0 B

## [2.1.2-alpha.7] - 2026-12-05

- Corrected the status line "Latency about" basis: after the mic opened, the displayed value counted block length and processing time twice (about 1100 ms measured on vivo), and only after hot-switching a voice did it return to the correct basis, which looked like "hot switching reduces latency". Now cold start and hot switch both display "block length + block-ready to push + output buffer"; actual sound latency did not change.

## [2.1.2-alpha.6] - 2026-12-05

- At the start of voice changing, all recording made during loading is now discarded (alpha.5 kept about 1 s of "context", which turned into 1 s extra latency as-is and took ten-odd seconds to trim when speaking continuously; a restart without reloading the model has no such part, so "stop and start again / switch models a few times" was actually lower) (inferred, not verified on a real device).
- Output buffer reclaim is faster: target trough 200 → 150 ms, at most 80 ms reclaimed per 1 s (previously 60 ms per 3 s, limited by "not below prebuffer"), so one on/off cycle reclaims everything within a few seconds and each start's latency is closer (alpha.5 measured only 60-120 ms reclaimed in a 6-8 s session) (inferred, not verified on a real device).

## [2.1.2-alpha.5] - 2026-12-05

- When AI real-time voice changing starts, sound recorded during the few seconds of model loading is no longer queued for conversion; only the most recent ~1 s is kept as context. Previously slow devices piled up a full 3 s at the start, delaying the whole session; fast devices also took ten-odd seconds at the start to catch up (inferred, not verified on a real device). Cost: speech during loading produces no sound. Log "RVC_START_FLUSH".
- Latency is more consistent each time voice changing is started: previously, unlucky timing at the start left a whole extra block (about 200 ms more on the 300 ms tier) that stayed forever; now, with no speech, the output buffer trough is slowly reclaimed to about 200 ms (at most 60 ms per 3 s) (inferred, not verified on a real device). Log "Output buffer reclaim".

## [2.1.2-alpha.4] - 2026-12-05

- Fixed exporting a voice via "Save to file" producing a 0 B zip (after choosing the save location the export did not start).
- When AI real-time voice changing (27-version scheduling) drops blocks because compute cannot keep up, the filler silence is now placed after the not-yet-sent blocks in order, with fade out and fade in; previously it was inserted in the middle of earlier speech with hard cuts at both ends, sounding like electronic noise.
- Fixed double-tap-to-top on the bottom bar not working on the floating glass bottom bar (Android 13 and above): the current bar was covered by the selection indicator and could not receive clicks; now tapping the indicator (without dragging) also counts as tapping the current bar. Double-tap interval relaxed to 400 ms.

## [2.1.2-alpha.3] - 2026-12-04

- The top three segments of the voice-changing page now only turn pages: while running, tapping another segment no longer switches mode directly (previously switching between AI and Basic/Sound Card required stopping and restarting, and if the injection process had not fully stopped it was treated as a stop and voice changing was shut off); that page shows "X is running, go back to that page to stop", the start button is greyed out; the running segment gets a small dot before its title. Mode buttons in the floating window can still hot-switch while running, and switching between AI and Basic/Sound Card now waits for the injection process to stop (up to 3 s) before starting, no longer occasionally being shut off.
- Floating window: the default width (never dragged manually, or after double-tapping "⤡" to restore default) is computed from the actual width of the full row of mode buttons, so it is no longer squeezed after the "Post" button was added.
- Model repository: when saving after adding / editing a repository, the manifest is checked first. Cannot open, returns a web page, not valid JSON, missing required fields, empty manifest, and duplicate additions are marked red; duplicate voice id, voice without files, and files missing sha256 / size are marked yellow; when there are problems the button becomes "Add anyway". The address is auto-corrected before saving: extra spaces removed, Chinese colon / full stop / slash changed to half-width, wrong protocol prefix (htps, https//, uppercase, repeated) fixed, and https:// added when no protocol is written.
- Link: new "Ear monitor volume" (As is / +6 / +12 / +18 dB, soft limiter), affecting only the ear monitor.
- Link: receive statistics log now includes the level of received sound (peak / mean / voiced-segment dBFS), to tell "the other side sends it quiet" from "it got quieter on this device".
- Bottom bar: double-tapping the current bar returns to the top of the page and collapses temporarily expanded content on this page (restores default state; collapsed groups remembered in settings are unchanged).
- Floating window: the first row of mode buttons can be swiped left and right, so buttons are no longer squeezed when the window is dragged narrower; the default width and double-tap restore still follow the width of the whole row of buttons.
- Floating window: when AI mode has "Post" (Basic / Sound Card) on, an extra row under the voice shows the presets of the corresponding mode, taking effect immediately when tapped. Manual updated accordingly (manual-rev 2026120129).

## [2.1.2-alpha.2] - 2026-12-04

- AI real-time voice changing (27-version scheduling path) output prebuffer is adaptive: 20 s in a row without dropouts reclaims 60 ms, one dropout puts back 120 ms, with a floor of max(220 ms, block length × 0.6); the Dimensity 0.5 s tier prebuffer can step down from 580 ms to 300 ms, cutting about 0.2-0.3 s end to end (inferred, not verified on a real device). Log "Prebuffer adaptive".
- Model repository: when an installed voice is missing some synthesizer files (e.g. only the 0.5 s tier was downloaded, missing the standard-tier 0.3 s), the card shows "Missing N files" and the button becomes "Complete", downloading only the missing files; previously having any one file counted as installed, and the missing ones were never fetched.
- The three options of AI Voice "Post effect" are renamed "None / Basic Voice / Virtual Sound Card" (previously "Basic Voice voice / Sound card"), consistent with the names at the top of the voice-changing page.
- The floating window AI mode "Post" button now cycles on each tap: Post (None) → Basic → Sound Card → Post, with the button text showing the current option (previously off ↔ last used source).
- In AI › Advanced › Experimental features "Input backlog handling", the "3 blocks (silence first only)" button is shortened to "3 blocks" so it is not cut off on narrow screens (the name in logs is unchanged).
- The description text under "Post effect" and under model repository "Preview sounds" is trimmed.
- Fixed AI Voice output backlog (1-1.5 s) not being trimmed: silent blocks output a noise floor rather than pure 0, and previously only pure 0 was trimmed, so the log kept repeating "dropped 0ms"; now noise-floor segments below -40 dBFS are also trimmed (whole 10 ms frames, with smoothed seams), and when it cannot trim, only one entry is logged per 5 s. Latency is lower when games open the mic briefly (such as PUBG Mobile).
- When standard tier / Advanced 0.25s is chosen manually but the current voice lacks the 0.3 s synthesizer (can only run at 0.5 s, with about 0.5 s higher latency), the voice-changing status line shows "This voice is missing the standard-tier model ... you can re-download this voice"; the same applies when the power-saving tier is chosen but the 0.5 s model is missing.

## [2.1.2-alpha.1] - 2026-12-04

- The quick export of the log page's "Export" is changed from double-tap to long-press (double-tap did nothing on some devices); a single tap is still fill-in-then-export.
- "About › Reference projects" and the README acknowledgments add Alkove (voiceprint focus, Apache-2.0).
- New "Settings › Other › Backup and restore" (below the battery allowlist): backs up settings, user presets, model repository addresses, voice aliases / order, sound effects you added, voiceprint enrollments, and frequently used voice lines into one local zip (location chosen via SAF, no network), and can be restored from a file (a summary is shown first, then confirm overwrite; the app restarts after completion; if voice changing is running it is stopped first). It excludes model / voice files, logs, recordings, outputs, plugins, and device-local state such as benchmark results and device identifiers.
- AI real-time voice changing auto tier-down: when the trial after dropping to the power-saving 0.5s tier would switch back to the original tier because "not enough continuous speech during the trial to compare", it first checks whether the original tier was already persistently unable to keep up before the trial (at least 8 of the original tier's inference blocks within the last ≤30 / 120 s, with ≥50% over block length; or ≥3 dropouts / dropped blocks in the last 60 s with ≥25% of blocks over block length); if so it keeps the 0.5s tier and does not switch back (log RVC_TIER_TRIAL action=KEEP reason=insufficient-speech-standard-overloaded, the TRY line carries a snapshot of the original tier). If it turns out slower, brings no benefit, or causes more dropouts, it still switches back as usual. Fixes Dimensity devices staying overnight on a 0.3s tier that could not keep up, with dropouts that never stopped
- In the same voice-changing session, once a tier-down has succeeded, changing parameters in "Advanced" that require reloading the model now reuses the lowered block length directly instead of restarting from 0.3s (log RVC_TIER_SESSION / RVC_TIER_RESUME); after stopping voice changing or switching voice, tier selection returns to following benchmark results, and the tier-selection cache is unaffected
- Voiceprint threshold gains "Suggested pass threshold": after enrolling a voiceprint, speak normally with the voiceprint threshold on; once the similarity of 20 of your own utterances has been collected, a suggested value is given as its 10th percentile minus 0.05 (rounded down to 0.05, range 0.25-0.70), and tapping "Adopt" in voiceprint settings applies it in one tap; it never changes an already set threshold automatically. The log records one "Voiceprint suggested threshold" entry at 20 / 60 / 120 utterances
- AI Voice gains "Post effect" (on the AI page below "Volume gain"): None (default) / Basic Voice voice / Sound card. It has no parameters of its own, and directly applies the voice currently set on the Basic Voice page (voice only, excluding pitch and Basic Voice's volume gain) or the knobs and faders currently set on the Virtual Sound Card, then stacks the AI page's volume gain on top; once selected, the preset name being applied is shown, and tapping "Go tune ›" jumps to the corresponding page. Switching the option while voice changing, or changing parameters on the corresponding page, takes effect immediately without reloading the model; if the chosen source has the noise gate on, a prompt warns it may cut word endings. The floating window AI mode gains a "Post" switch (off ↔ last selected source). The setting is backed up together with backup and restore; the "Voice parameters" log line gains "post=", and a new "Post effect (AI) →" line is added. Normal mode (record a sentence and play it) and Link "voice changing for the other side" do not use the post effect. The manual's "Three voice-changing methods" is rewritten as "only one used at a time" with a post effect explanation added
- Model repository gains "Voice preview" (shown when the repository manifest carries preview / previewSource; old repositories are unaffected): choose "Male source sound / Female source sound" (last choice remembered); tapping "▶ Preview" on a voice card plays that source converted by this voice, and marks the pitch used at generation (such as "Male source sound +12"); "▶ Original" plays the recording before conversion for comparison. Downloaded on demand to the cache directory (cache/previews/<voice>/), played only after sha256 and size are verified, played directly when already cached, and on failure the file is deleted and a prompt shown; with multiple repositories, previews with the same sha fall back in repository order. Played locally via MediaPlayer on the media volume, not entering the voice-changing chain and not sent to the mic, so it can be heard while voice changing; only one clip plays at a time, with progress shown, tap again to stop, and it stops automatically on leaving the AI Voice page / going to the background. The notes say previews are generated offline with the app's default parameters and may differ slightly from the real-time effect on a device. The manual's "Downloading voices and model repository" gains a preview explanation

## [2.1.1] - 2026-12-03

First stable release after 2.1.0, including all changes of test builds 2.1.1-alpha.1 to alpha.31 (see the test-build sections below for item-by-item notes) and fixes after alpha.31.

**Highlights since 2.1.0**

- New "Link": send sound between two phones / a phone and a PC (send voice-changed sound, receive and inject, ask the other side to change the voice for you), QR pairing, automatic connection, supports LAN and EasyTier / Tailscale / ZeroTier networking, remote connection plugin (experimental), performance floating window, ear monitor
- AI real-time voice changing: merged PR #3 (thanks @zugsj666) with CPU / NEON joint benchmark and Dimensity scheduling; scheduling split by platform (Snapdragon etc. return to alpha.27 scheduling, Dimensity uses PR #3 scheduling + overload protection); input backlog "silence first"; optional FCPE pitch algorithm, unvoiced protection; fewer dropouts when hot-switching voices while voice changing; better behavior under thermal throttling
- Echo cancellation (AEC3) fixed and improved, handles loudspeaker echo looping between devices; voiceprint recognition / voiceprint focus (experimental); input channel can be a Bluetooth headset microphone
- System permission mode (ROOT, experimental) and MicMask module 2.0 (Zygisk in-process audio feeding; please flash the module bundled with this version)
- A series of fixes for silent recording, original sound, and system muting on vivo / iQOO and similar devices; call takeover and push-to-talk sound start faster
- AI page "Advanced" re-laid out; voice export / share import; local voice folding; log export requires a title and problem description, can attach system logs and optional QQ
- NPU component download, model import validation, and injection-process abnormal-exit diagnostics are more robust; user tutorial rewritten for beginners

**Changes after alpha.31**

- "The current ROM's shell has no MODIFY_AUDIO_ROUTING permission" (some Huawei Android 12 devices etc., where the system does not let Shizuku / adb inject the microphone) no longer makes people tap start repeatedly: the first time it is encountered an explanation is shown (this phone needs ROOT and then the MicMask module in System Permission mode; ROOT mode alone usually does not work either; without ROOT, use Basic mode or Link), with buttons "Got it" and "View instructions" (jumps to the relevant manual section); and it is remembered by "device + run mode + app version", so afterwards tapping start in the same mode shows this explanation directly without starting the injection process, with only one log line. It is re-detected after switching run mode, toggling in-process audio feeding, upgrading the app, a system upgrade, or "Settings → Other → Reset source switch"; the manual's "FAQ" gains a section
- Third-party Shizuku compatibility builds (such as shizukucompat seen on vivo Android 15) exit immediately after starting the injection process (ClassNotFoundException moe.shizuku.api.BinderContainer, UI shows "Failed to send model: call failed"): when the injection process ends unexpectedly, the compatibility build is recognized from the tail of the shell-side logcat / stdout-stderr, with the prompt "Please tap start again", and it switches to a self-started injection process to bypass the compatibility build's user service; if self-start also fails, a "Current Shizuku is not the official version" dialog is shown (please uninstall the compatibility build, install the official RikkaApps Shizuku and re-authorize), with buttons "Got it" and "View instructions" (jumps to the manual section), and it is remembered by "device + run mode + app version + official Shizuku install stamp", so afterwards tapping start shows the explanation directly without starting injection, with only one log line. It is re-detected after re-authorizing Shizuku, installing the official version, switching run mode, upgrading the app, or "Reset source switch"; on binding, the log records one line of Shizuku server info (version / patch / uid / SELinux / official manager); the manual's "FAQ" gains a section
- Benchmark (non-Dimensity devices such as Snapdragon, and Dimensity when using 27-version scheduling) no longer "pops up only after a long wait": the result pops up immediately after the vocoder / HuBERT are measured, and thread search (up to 9 groups) continues in the background, with the button showing "Trying threads..." and the status line showing the thread count being tried; when the search ends the fastest group is adopted automatically, the result window is updated in place if still open, or a prompt is shown if closed, with no second dialog. Tapping "Start" during the search waits for the current group to finish, ends the search and starts voice changing automatically (adopting the fastest group measured so far); during the search you cannot tap benchmark again or switch voice; if you manually change threads during the search the manual setting is kept. The trial threads used in the search apply only to that benchmark and are not written into voice-changing parameters. The joint benchmark under Dimensity PR #3 scheduling already popped up when done and is unchanged; the manual is updated accordingly

## [2.1.1-alpha.31] - 2026-12-03

- The "Join channel" description text on the About and Feedback pages is changed to "If the group is full, please join the channel MicMask001"
- "Join channel" (About and Feedback pages) now first launches QQ directly to open the channel (the same way as the "Join channel" button on the QQ web page, no longer using mqqguild which showed a blank screen), and when QQ is not installed or launching fails it opens the channel web page in a browser; the channel web page is changed to a new share link. Channel / voice room links delivered remotely such as announcements also launch QQ first
- Fixed NPU component download reporting "open failed: ENOENT": before the download starts and before writing each file, it is confirmed that the component directory exists; if it cannot be created, the system is asked to rebuild it once, and if that still fails it directly shows "Unable to create NPU component directory" (no longer failing repeatedly on every mirror); it clearly prompts when the directory is deleted by a cleaner during or after the download; tapping delete during a download first cancels the download and waits for it to stop before deleting
- AI page "Advanced" re-laid out: grouped by function into "Performance and latency", "Sound quality and voice", "Inference backend" (each with a small heading and a one-line description, common ones first); loudness follow, formant, phase lock, NEON merged compute and CPU / NEON experimental benchmark are put into the default-collapsed "Experimental features" (when changed, the collapsed state also shows "Customized"); the default values, settings, and how they take effect are unchanged for every item, and the manual is updated accordingly
- NPU component download is more robust: when directory creation fails, the log records the real reason given by the system (previously only "cannot create"), and the UI message includes it too; in System Permission mode, when the external directory cannot be created it installs into the app's internal fallback directory (the injection service can read it in the app process), while the injection process in Shizuku / ROOT mode cannot read the app's internal directory, so it still uses only the external directory and explains why; after the download completes, before writing the completion marker, each file's existence and SHA-256 are verified again; when returning to the app the components are re-checked, and after being deleted by a cleaner it shows "Not downloaded" instead of failing at load time; deleting a component deletes both directories
- When the external directory for TTS resources and built-in models cannot be created, the app's internal directory is used instead (these two places already look in the internal directory), and the reason is recorded in the log
- User guide: the silence threshold default is changed to -60 (consistent with the app); the tier table adds "Advanced 0.25s"; an explanation of "Input noise reduction / Output noise reduction" is added
- Log export: "Reason" is changed back to "Specific problem encountered" (dialog label, prompt, log marker line, and report.txt field unified); a line above the input box asks you to describe the situation or reproduction steps in as much detail as possible and suggests leaving a QQ number; new optional "QQ number" (5-12 digits, blank is not blocked, a wrong entry shows a prompt), written to report.txt and the log marker line when filled in (field name "QQ"); the rules of required, 20 valid characters, and anti-repeat padding are unchanged
- AI real-time voice changing scheduling split by platform (alpha.30 user feedback: Snapdragon voice-changing quality and articulation got worse, latency rose from about 800 ms in alpha.27 to about 1400 ms; Dimensity logs showing "no dropouts" were achieved by dropping audio):
  - New "Scheduling mode": Auto / 27-version scheduling / PR #3 scheduling. Auto = non-Dimensity devices such as Snapdragon return to alpha.27 scheduling (bind to big cores, allocate threads by alpha.27 rules, when processing cannot keep up drop that block and fill silence instead of queueing, do not use the benchmark profile, injection side does not do PR #3's recording silence trimming and start-of-playback buffering, ADPF target is the whole block, no NPU gray-zone fallback to NEON), and Dimensity continues with PR #3 scheduling + overload protection
  - Input backlog handling is changed to "silence first", with a new setting "Input backlog handling": Off / 1.5 blocks / 3 blocks (silence first only). When the backlog exceeds 1.5 blocks it first compresses the inter-sentence pauses in the backlog (only deleting pauses below the silence threshold and longer than 0.2 seconds, keeping 60 ms on each side), and drops the oldest speech segments only when exceeding the limit (counted separately and logged). Snapdragon defaults to "Off" (does not drop backlog, same as alpha.27), Dimensity defaults to "3 blocks (silence first only)"; replaces alpha.30's fixed "drop the whole oldest block once over 1.5 blocks"
  - The two items above together with "Bind inference to big cores", "Performance hint tightened target (ADPF)", and "Fall back to NEON when NPU validation is insufficient" are gathered in "AI → Advanced → Experimental features → Scheduling diagnostics", with defaults following the scheduling mode actually in effect (differs between Snapdragon / Dimensity), changed items show "Customized" when collapsed, and "Restore defaults" restores them together
  - Logs: at the start of voice changing one RVC_SCHED line records the scheduling mode actually in effect, backlog handling, ADPF, core binding, NPU fallback switch, block length, platform; the 20-block summary records "silence compression" and "speech segment drop" separately (including speech segment drop sample count), 27-version scheduling also records in-flight full-drop blocks; new RVC_BACKLOG_SILENCE line; lag-prompt updated accordingly
  - Feedback that on a Dimensity device (vivo iPA2556) alpha.29 was 2-3 times slower than the PR author's R8: threads / core binding, the NEON merged compute bit, ORT session options, benchmark profile, and alpha.29's side-effect fixes were compared item by item, and no code difference that would slow inference was found on the Dimensity path, so nothing is changed this time; in both logs the slow periods had all CPU cores capped at 900 MHz by the system (target app in foreground, MicMask not on the battery allowlist), and the alpha.29 run had threads set manually to 5/3 (the R8 run used 4/4)
- Fixed repeated crashes on launch with Link (ForegroundServiceDidNotStartInTimeException, common on Android 14+): when auto-connecting to a saved device failed very quickly, the foreground service was stopped before it could enter the foreground. Now creating the foreground service and every start does going-foreground first (types tried in order: media playback + microphone → media playback → data sync; if all are rejected, log and stop the service without crashing); the service is not stopped while it has not yet entered the foreground, and stops itself after entering; when already in the foreground only the notification is refreshed, with no repeated start; when stopped in rapid succession, restart backs off 1 second, 2 seconds ... up to 30 seconds

## [2.1.1-alpha.30] - 2026-12-03

- Log export: a title and reason are required, and the reason must be at least 20 characters (only letters and digits count, punctuation and spaces do not), padding with repeated characters, repeated fragments, or whole-sentence copies does not count, and when not satisfied the dialog says directly what is still missing; the field in the log marker line and report.txt is renamed "Reason"
- "Join channel" (About and Feedback pages) now opens the Tencent channel web link directly instead of launching QQ first (mqqguild launching showed a blank screen in QQ); channel / voice room mqqguild links delivered remotely such as announcements are also replaced with the corresponding web link
- Reference project order adjusted: mobile-rvc moved before RVC-Android, FCPE moved after GPT-SoVITS (About page, Reference projects page, README); README adds FCPE, and an English README.en.md is added
- When there are more than 8 local voices they fold automatically, showing only the first 6 (the currently selected voice is always shown) + "Expand all / Collapse"
- Benchmark / benchmark and restore "default bind to big cores" aligned:
  - When non-Dimensity "Benchmark" compares thread combinations, serial ones compute per-block time as the sum of the feature + synthesis stages (default 3/4 runs serially on devices with few big cores, and previously computing it as parallel made it look faster), and the big-core count uses the same determination as normal big-core binding
  - "CPU/NEON experimental benchmark" (non-Dimensity, switch on) includes "normal big-core binding when there is no benchmark profile" as a candidate in the comparison, so the measured profile is at least no worse than normal; the Dimensity joint benchmark is unchanged (Dimensity normally does not bind cores)
  - The benchmark profile identity drops the app install time: previously every app upgrade effectively invalidated the benchmark profile (inconsistent with the "upgrade no longer re-benchmarks" description), now corrected; after upgrading to this version the old profile is invalidated once (devices that normally bind big cores also changed their benchmark basis), the app shows a one-time prompt on launch and clears the old benchmark summary
- Loudspeaker echo (when both people use loudspeakers and open mics at the same time, the other person's voice is voice-changed on your side and sent back, getting sharper and sharper):
  - When "loudspeaker + target app recording continuously + another app playing" is detected, a one-time prompt explains the cause and fixes (wear headphones, or turn off the ear monitor and raise the silence threshold), with an optional "Don't show again"; an in-app dialog, and a Toast when in the floating window / background. No prompt when wearing headphones
  - Fix: when the system echo cancellation for recording source 7 (call) was not built (creation fails on some vivo Android 16), software echo cancellation is no longer bypassed as "system echo cancellation already present", and the log records "System echo cancellation not effective, using software echo cancellation"
  - The log records the output device (speaker / earpiece / wired / Bluetooth / USB), one line at the start of voice changing and one on each change
  - The auto gain cap on loudspeaker is lowered from +30 dB to +6 dB to avoid amplifying the echo too; headphones are unaffected
  - When voiceprint focus on loudspeaker fell back to "nearest voice" several times due to insufficient compute: if a voiceprint is enrolled for the voiceprint threshold, this time it automatically switches to the voiceprint threshold (sounds that do not resemble you are lowered by 20 dB) and does not restore after loudspeaker use; no change if no voiceprint is enrolled
  - Turning on the ear monitor without headphones asks for confirmation first (in-app dialog; in the floating window, tap again within 4 seconds)
  - The "Echo cancellation" switch description states that it cannot cancel the other party's voice played on the loudspeaker by apps such as QQ
- Restored inference big-core binding on Snapdragon and similar devices (did not take effect in alpha.28/29): on non-Dimensity devices without a benchmark profile, with "Allow benchmark to compare core assignment" (formerly "Bind inference to big cores") on, the feature / synthesis threads and their helper threads are pinned to the big cores, with the thread count following alpha.27's rule (default 3/4 runs serially when exceeding "big cores + 1"); when off it is left to the system scheduler. Dimensity devices and cases with a benchmark profile are unchanged
- AI real-time voice changing UI: combining the strengths of alpha.27 and PR #3 to reduce discomfort for existing users
  - The first line of the performance status line is back to the plain "Latency about X ms · Real-time rate Y" (⚠ if over 0.9), computed with the new basis: latency about = block length + block-ready to push + to mixer pending playback, real-time rate = stage load ÷ block length; "To mixer pending playback · stage load (× block length)" moves to the first line of the details after expanding, and the algorithm is stated at the end of the details. Log field names unchanged
  - Feature / synthesis thread description merges both versions: shows the number of available cores reported by the system, and states "default 3 / 4 is automatically reduced and generally needs no change; when changing manually, keep the sum of the two within the big-core count"
  - "Allow benchmark to compare core assignment" notes that it is the former "Bind inference to big cores" (the same setting, the switch state is kept), and the description makes two things clear: when on normally it pins inference to big cores (as before), and during benchmark it allows comparing several core assignments
  - Experimental area (CPU/NEON joint benchmark, NEON merged compute) wording unified in plain language, marked "Experimental" and "Not needed by default"; the Dimensity main-screen "Clear current benchmark profile" is kept
  - Prompt wording: the entry to continue after a benchmark interruption is correct per device (Dimensity "Benchmark", other devices "CPU/NEON experimental benchmark"); when the old injection service does not support voice benchmark, a prompt says to "Stop injection" and then benchmark; a model download length mismatch prompts re-download; if the preview plays back only part, it suggests recording again
- Improved behavior when AI real-time voice changing cannot keep up (phone thermal throttling) (6 fixes after analyzing Xiaomi 14 logs):
  - Input queue now has a cap: when recording backlog exceeds 1.5 blocks (standard tier 450 ms, power-saving tier 750 ms), whole blocks are dropped from the oldest, with a 10 ms fade-out / fade-in on each side of the seam, counted in "dropped blocks"; no longer queuing up to 1.5-3 s and finally having the recording buffer overwritten and randomly swallowing about 300 ms of original sound. No drops within 2 seconds after start; benchmark playback is unaffected
  - Auto tier-down fix: when using the NPU vocoder, after overload the power-saving tier (0.5 s) synthesizer also gets an NPU vocoder prepared before comparing, so it can actually drop to the power-saving tier; previously only the CPU vocoder was used for comparison, always "keep current tier", and the log wrongly said "this voice has no larger block length available"
  - When NPU vocoder validation falls in 15-20 dB (gray zone) and fails, NEON fp16 is tried first, and if measured to keep up, NEON is used (sound quality close to the original model), and the ORT whole graph is used only if it cannot keep up; the UI shows a line (ORT says "sound quality may drop"). Below 15 dB unchanged
  - Switching voice while voice changing (with vocoder set to NPU): the new voice's NPU vocoder is first prepared in the background while the old voice keeps producing sound, then switched in together with the vocoder, no longer passing through the ORT whole graph first (previously 1-36 seconds of roughness); waits at most 20 seconds, and on timeout or preparation failure behaves as before
  - New "Performance hint tightened target (ADPF)" in Advanced (default on): the system performance hint target changes from the whole block (300 ms) to 60% of the block length, reducing the system proactively throttling after seeing headroom; turning it off restores the old behavior
  - Logs: each 20-block summary adds the vocoder's actual backend (NPU / NEON fp16 / ORT int8 whole graph / ORT whole graph), big-core current / max frequency, input queue (p50 / p95 / max), cap-dropped block count and milliseconds, latency including input queue, ADPF target; new RVC_INPUT_CAP and RVC_NPU_GREY lines

## [2.1.1-alpha.29] - 2026-12-02

- AI real-time voice changing (reducing side effects brought by PR #3):
  - When there is a benchmark profile, switching voices while voice changing is also a seamless hot switch: if the new voice has no benchmark profile of its own it reuses the current profile; only when it has a profile that differs from the current one does it stop and reload with the new profile
  - The benchmark profile depends only on tier, threads, core assignment, vocoder / HuBERT NPU / merged compute, retrieval switch, and model version; silence threshold, retrieval ratio, loudness follow, formant, phase lock, noise reduction, voiceprint, echo cancellation, and recording source take effect directly while voice changing, no longer invalidating the profile or rebuilding the engine (dropout)
  - Upgrading the app no longer invalidates benchmark results and the tier-selection cache (the version number is removed from the key, keeping the system fingerprint and ONNX Runtime version); a re-benchmark is needed once after upgrading to this version
  - Atomic writes for downloading models, importing `.index`, etc. now use the fixed name "filename.part", so after a process is killed no randomly named temp files are left in the model directory; on launch the `profile-*.tmp` left by alpha.28 is cleaned up
  - RVC v1 voices: the validation result of the HuBERT feat9 derived model is remembered, so the roughly 220 MB file is no longer checksummed at every launch; on generation failure or insufficient space the full HuBERT is used, and the same base model is not generated repeatedly
  - Non-Dimensity devices: "CPU/NEON experimental benchmark" moved to AI "Advanced → Experimental", with only "Benchmark" kept on the main screen

## [2.1.1-alpha.28] - 2026-12-02

- The FCPE pitch model is now, like the HuBERT / RMVPE base models, downloaded only from repositories added in "Settings → Model repository" (the official CNB / ModelScope repositories already provide it; with multiple repositories, earlier ones take priority and the rest are fallbacks in order, sha256 still verified), and the app no longer hard-codes download addresses (including GitHub attachments); when no repository has been added yet or the repository has no FCPE, choosing FCPE prompts you to add the official model repository first and still uses RMVPE. An already downloaded FCPE model still works as usual
- The model repository manifest gains an optional `pitch` section (pitch models, downloaded on demand, not downloaded automatically with voices); older versions ignore this section
- Merged PR #3 (thanks @zugsj666): CPU / NEON scheduling and audio continuity optimization for AI real-time voice changing, main changes:
  - Behavior changes by default on Dimensity (MediaTek) devices: tier and backend are jointly trial-run at load, new CPU scheduling and thread groups, the injection-side output backlog is changed to trim the silent prefix, and trough observation and adaptive input buffering are added
  - "Benchmark" becomes a joint benchmark: plays back about 6 seconds of voice, compares multiple configurations and then picks a tier; can continue within 30 minutes after an interruption; the current benchmark profile can be cleared
  - New "NEON merged compute (experimental)", off by default; automatically falls back to the original approach if sound validation fails
  - New "CPU/NEON experimental benchmark" button (visible on all devices, runs only when tapped manually)
  - Real-time main loop: new voice threshold, incremental decimation and incremental mel, automatic load shedding on overload; the performance status line becomes "To mixer pending playback · stage load (× block length)", the block log "end-to-end" is renamed "ready to push", and several RVC_* diagnostic logs are added
  - Model download: chunked resume retry once, atomic writes, length and sha256 verification; `.index` reading validation is stricter (old exports still read fine)
  - For v1 voices, first use of HuBERT derives a feat9 model (about 100 MB more cache); crash logs carry this app's exit history
  - Adjustments on merge: FCPE pitch hot switching and unvoiced protection are wired into the new flow, and with a benchmark profile switching pitch does not rebuild the engine

## [2.1.1-alpha.27] - 2026-12-02

- AI Voice "Advanced" gains "Pitch algorithm": RMVPE (default, unchanged) / FCPE. FCPE extracts pitch faster (measured about 1/4 of RMVPE on a host machine), the model is about 15 MB, cold start is faster, but there are small pitch differences from RMVPE, and some voices may sound slightly different. The model is downloaded on first selection (hosted on CNB, sha256 verified, stored only locally), switching while voice changing takes effect immediately without stopping the stream; if the model is missing or fails to load, RMVPE is used automatically. File voice changing still uses RMVPE. FCPE (CNChTu/FCPE, MIT) is converted to ONNX and quantized by MicMask, see NOTICE for the license
- AI real-time voice changing gains "Unvoiced protection" (AI page "Advanced", 0-0.5, default 0.33, 0.5 is off): when retrieval is on, unpitched word onsets, consonants, and breath sounds use less of the retrieval features, reducing muffled articulation and breathy sounds being sung with pitch; consistent with the same-named setting for file voice changing, saved independently of each other, taking effect when the slider is released
- The "Advanced parameters" log line adds unvoiced protection and pitch algorithm; fixed the vocoder showing as "?" on this line when "HuBERT uses NPU" is on
- Share import: when audio is shared from WeChat / QQ / a file manager to "Import to MicMask", the dialog gains "Import local audio" (multi-select; copied to the app's private directory first and then decoded, named after the original file; SILK voice messages, empty files, etc. give a reason)
- Floating window: when all sound effect packs are off, the whole "Sound effect packs" bar in the control window is hidden, no longer leaving the title and the "Enable in app" placeholder; turning on any pack shows it again
- Feedback: the About page, Feedback page, and official site gain the Tencent channel "MicMask Weiyi" (channel number MicMask001); you can join the channel when the QQ group is full
- Injection process abnormal-exit diagnostics: after the injection process crashes / is killed by the system or Shizuku, on the next launch or when the app connects, or when exporting logs, its shell-side logcat (tombstone, lmkd kills, etc.), stdout/stderr tail, and uncaught Java exceptions are automatically imported into the app log; when the injection service disconnects unexpectedly, the last call and the system logs before and after the disconnect are recorded, to help diagnose "voice changing suddenly stops during a call"
- Statistics basis: the channel is unified as android (formerly github); the system field carries the platform name (basic statistics `Android`, full statistics `Android <version>`), distinguishing it from the PC version and the official site statistics
- Official site: anonymous visit statistics added (channel web, only recording page opens and download button clicks, no cookies, no personal information collected, not counted when the browser has "Do Not Track" on), with the Privacy section updated accordingly
- AI Voice: the retrieval count cap when importing an RVC `.index` can be chosen on the AI page "Advanced" as 10k (default) / 30k / all; more means closer to the original voice and more memory (about 30 MB per 10k entries for v2); "All" is limited automatically by this device's memory, and the import completion prompt shows the number actually kept. The `.index` needs to be re-imported after changing. Retrieval index loading now reads in chunks, roughly halving peak memory during loading

## [2.1.1-alpha.26] - 2026-12-01

- vivo / iQOO: fixed the first voice message after entering call mode in Douyin being entirely the original voice (later ones were fine). When the phone's call recording and Douyin share one input, injection is now re-registered after the phone's recording source is switched, so Douyin is reconnected to the voice-changing channel
- Echo cancellation (experimental): when playing through the speaker, if echo cancellation never converges and the estimated delay stays above 100 ms (common with vivo speakers), the reference signal is automatically shifted later (up to 300 ms); other devices behave as before. When the ear monitor has just been turned on, pre-fill now waits until playback starts, reducing queue jitter at the beginning
- Fewer dropouts when changing voice during voice changing: when a tier switch is in progress, the hot switch waits until it finishes; when NPU HuBERT is on and you switch to a voice with a different feature dimension (v1 ↔ v2), CPU HuBERT is used for the hot switch instead of stopping and reloading
- When the target app is muted by the system and switching the recording method has no effect, the phone's mic is stopped for 1 second to run a diagnosis, and the log records whether the phone's recording was the cause (once per app per voice-changing session, not during calls)
- When NPU HuBERT fails, the log states the meaning of the QNN error (e.g. 6033 = execution timeout), and records the partitioning on the first compile, to ease troubleshooting
- Statistics: events of the same kind are merged before reporting, scheduled reporting is now once every 5 minutes (still reported immediately when moved to the background or when 50 entries have accumulated), reducing traffic and server writes; the queue is now written atomically
- Link: on a PC, a Windows virtual tunnel adapter (iftype53, e.g. Wintun / TAP) with no recognizable display name is also treated as a tunnel, so "No encryption inside tunnel" can take effect
- Website: the version number in the structured data (JSON-LD) is now filled in automatically at build time from the latest stable release instead of being written by hand

## [2.1.1-alpha.25] - 2026-12-01

- The Link page is back to two cards, "Send" and "Receive", which can be on at the same time (the "pick one of four modes" introduced in alpha.19 is removed). Old settings are converted automatically on upgrade: Send voice changing → Send; Receive injection → Receive; Ask peer to change voice → Send + Receive; Change voice for peer → only "Change voice for peer" on
- What is sent is chosen automatically: while Receive is injecting, the real mic is sent (so received sound is not sent back); otherwise, if the phone is changing voice, the changed voice is sent; if not, the original voice is sent. This restores the alpha.17 usage: send the phone's original voice to voice-changing software on the PC (RVC etc.), then send the processed result back to the phone and inject it into the target app
- Auto-connect now also sends while Receive is injecting, instead of pausing (removes the alpha.15 behavior "auto-connect's sending pauses while Receive is injecting")
- "Change voice for peer" moved into Link "Advanced" and is independent of "Receive": it only changes voice for the peer and does not inject the peer's voice into this phone. When it is on together with local voice changing, a notice says they compete for compute (no longer refused)
- Asking the peer to change voice is now automatic: when this phone's "Receive" is on and the connected device has "Change voice for peer" on, it is automatically asked to change voice; if the peer turns it off / is busy / fails, plain sending is used instead (previously it automatically switched back to "Send voice changing" mode). "Advanced" gains an "Auto-ask peer to change voice" switch (on by default)
- Fixed ear monitor listening to the wrong path: while Receive is injecting, the ear monitor plays the received and injected sound (e.g. sent back from voice-changing software on a PC) rather than the phone's own voice changing; when only sending, it is still the local voice-changing result
- Link protocol shared code: virtual adapters such as EasyTier / ZeroTier / WireGuard / Wintun and point-to-point interfaces are identified as tunnels by adapter display name (on Windows these adapters are named ethN and were not recognized before, so "No encryption inside tunnel" did not take effect). Wire format unchanged
- The "Link" section of the user guide was rewritten: it describes 8 usages by "two devices x which one has the microphone" and the ear monitor rules

## [2.1.1-alpha.24] - 2026-12-01

- Settings › Other: "Clear source-switch records" renamed to "Reset source switching", with the description changed to "Tap here to retry when an app has no sound for a long time"; a confirmation dialog now appears before it runs

## [2.1.1-alpha.23] - 2026-12-01

- Watchdog: on phones where the MicMask process info is not visible (e.g. OPPO), the voice changing is no longer removed when the app is unresponsive for a long time, only logged; it is also no longer removed after 20 seconds with an old app version or when no connection token was obtained. The real mic is still restored immediately when the app is cleared / force-stopped, the connection is lost, or it is stopped manually
- Setting "Force-stop injection process" renamed to "Stop injection", with the description changed to "Tap here when voice changing will not stop"
- Bluetooth headset mic: when "Bluetooth headset" is selected but 3 consecutive seconds of all-zero audio are recorded (the system did not set up a call link), the call recording method is switched once to rebuild it; if there is still no sound, the phone's mic is used for this session and a notice is shown in the status line
- MicMask module upgraded to build 3 (please re-flash the module zip bundled with this version and reboot): the app prompts to re-flash when it finds the module on the phone does not match the app version; the old module's sound-feeding statistics no longer show package names as garbled text
- "Protocol" in Link "Advanced" renamed to "Transport protocol"
- Fixed the in-app "User guide" always showing an old version: mirrors may return a cached old manual; now only versions no older than the built-in / current one are accepted, based on the manual revision number, and the newest across sources is used; the guide is also updated for this version's changes
- Settings › Other adds "Clear source-switch records": when an app keeps showing "muted by the system / use Link", or the call mic cannot use the call recording method, and the situation has since changed (changed headset, upgraded the system), clear the records to re-evaluate
- In-process sound feeding: after an upgrade, apps that are already connected no longer get a false "restart required" prompt; only newly added apps that are not yet connected are flagged
- Added missing English translations for log export, the remote connection plugin, etc.
- Log export: with Shizuku / Root, a filtered system log is attached (crashes, module, audio, Bluetooth, and logs related to in-process sound-feeding target apps) to ease troubleshooting

## [2.1.1-alpha.22] - 2026-12-01

- Fixed (regression since alpha.19): on vivo, Xiaomi and similar phones, voice changing stopped by itself about 20 seconds after switching to another app. When MicMask is frozen by the system in the background, the injection process no longer wrongly concludes that "the app has abandoned it" and removes voice changing: as long as the app process still exists, injection continues and only a log is written; when the app is cleared / force-stopped / crashes, the real mic is still restored immediately, and it is also restored when the app is stuck for a long time (30 minutes unresponsive and 10 minutes without target recording). Detection of the frozen state was added
- Fixed: when gaming with speaker output and the mic on, the phone's recording was switched to the same "call" recording method as the game and squeezed to silence by the game, so the peer heard nothing for the first 2-3 seconds and the game's mic icon did not blink (OnePlus etc.). On phones where the conflict is confirmed, it no longer switches back to the call recording method (remembered); switching back and forth is reduced during push-to-talk in games
- vivo / iQOO: when the target stopping recording cannot be determined, the call recording method is no longer always avoided; it is avoided only when a conflict is confirmed, so WeChat / QQ calls keep the system echo cancellation
- When the benchmark picks threads, the two stages together do not exceed the number of big cores (e.g. Snapdragon 7 Gen 3 with 4 big cores used to pick 4/4, which actually fought over cores and stuttered); when manual threads exceed the number of big cores, they are lowered automatically and noted in the log. Snapdragon 7 Gen 3 now tries the NPU vocoder (not verified on a real device; falls back automatically on failure)
- In-process sound feeding (module): after ticking target apps, it detects which are already running and need a restart to take effect, with a one-tap restart; when an app is recording during voice changing but is not connected, the status line names that app
- Share / open-with merged into one entry "Import to MicMask": a sound effect pack (.mim3) is imported as a sound effect pack, a model file is imported as a model, ordinary audio shows a dialog to choose "File voice changing" or "Add to sound effect pack", and unrecognized files show a notice
- The "Edit / Share / Delete" icons in the local voice list now use one unified style (same size and color, aligned in the same row; delete is red)
- The Link page title "Remote connection (Tailscale, experimental)" changed to "Remote connection"
- Items in Link "Advanced" are now ordered Auto-connect → Device name → Protocol → Encoding preference → Link ear monitor → Performance floating window → No encryption inside tunnel; "Advanced" and "Remote connection" are collapsed by default each time the page is entered
- Link page mode order changed to Send voice changing → Receive injection → Change voice for peer → Ask peer to change voice
- The user guide (in-app and on the website) was rewritten for beginners: it starts with "Three steps to get started" and an "Which one should I choose" scenario table; each run mode, voice-changing method and Link mode states the suitable scenario, requirements, how to operate it and common problems; added the MicMask module (target apps must be restarted after ticking in-process sound feeding), remote connection, the "Import to MicMask" share entry, the vivo system recorder limitation, and background and battery whitelist. The Link page "Instructions" is updated accordingly

## [2.1.1-alpha.21] - 2026-12-01

- vivo / iQOO: when the system recorder is muted by the system while voice changing has the mic open, the recording method is no longer switched repeatedly (on this phone, the system mutes the system recorder whenever MicMask is recording, and no recording method can lift that; previously every recording rebuilt the recording 4-5 times and caused several dropouts). It now keeps the current recording method and prompts in the status to use Link instead: the PC sends the changed voice and the phone only receives and injects (when the phone does not open the mic, the system recorder works normally). If another app is still muted after all recording methods have been tried, this is also remembered per app and system version so it is not tried in vain next time; afterwards, when it is no longer muted during voice changing, it is removed from the records automatically, and re-evaluated after a system upgrade
- vivo / iQOO: fixed original voice leaking for about half a second at the start and large latency when opening Douyin right after using the system recorder. When the target stops recording and the recording method cannot be determined, it no longer stays on the temporarily switched recording method but goes back to the original one (if the original was call recording, a method that avoids call recording is used), and the accessibility registration is withdrawn; the source-switching scheme no longer uses the raw mic, which shares the input with the recorder and Douyin
- vivo / iQOO: when switching to unprocessed recording (source 9), the auto gain starting point is raised from +12 dB to +20 dB, so the target volume is at least at the level of normal call recording, and soft speech is no longer skipped as silence
- Behavior on other brands is unchanged

## [2.1.1-alpha.20] - 2026-12-01

- vivo / iQOO: fixed the system recorder and Douyin being silent or recording the original voice during voice changing (regression since alpha.18). Non-call recording (recorder, Douyin push-to-talk, etc.) restores the 2.1.0 handling: when the target is muted by the system, accessibility recording is first changed once the 2.1.0 way, and only if this step has no effect and the target is still muted does it enter the source-switching scheme table; the scheme now first tries recording sources different from the target's (unprocessed recording, voice recognition) instead of first using the raw mic that shares the input with the target. Network calls (WeChat / QQ etc.) still use the original source switching and takeover. Behavior on other brands is unchanged
- vivo / iQOO: when the target is moved to the real mic by the system within 2 seconds after only the phone's recording source was switched, injection is re-taken immediately (previously only taken over during calls, so Douyin recorded the original voice); when avoiding the call recording source, unprocessed recording or the voice recognition source is used with auto gain, instead of the raw mic that is the same as Douyin / the recorder
- vivo / iQOO: "all source switches ineffective" now applies only to the app that was muted at that time, and is re-evaluated after switching apps or after all recording stops (previously the whole voice-changing session stopped processing, so switching to Douyin was still silent); when it is known that the phone's call source shares the input with the target, it no longer falls back to the call source after all schemes fail
- Dropouts within 1.5 seconds after switching the recording source or rebuilding the recording no longer trigger automatic tier reduction; when the NPU vocoder was in use, a benchmark is run first and the tier is not reduced if it would be slower; automatic tier reduction only takes effect for that voice-changing session and the original tier is restored next time; recording rebuilds caused by source switching do not count toward the "mic repeatedly failing" limit
- Log: the vocoder name of each block is now truthfully written as NPU / NEON
- Link: when "Ask peer to change voice" is selected but the connection is to a PC or a device that does not support voice changing on behalf of others (including a manually entered IP), it automatically switches back to "Send voice changing" and explains the reason under the mode card; in ask-peer mode, auto-connect no longer connects to devices without "Change voice for peer" on. Protocol unchanged
- Floating window permission: fixed Xiaomi / HyperOS etc. still asking for the permission although it is already allowed. The check now passes if any one of system settings, the app permission state, or actually adding a floating window succeeds; after returning from the system authorization page it re-checks and opens automatically; every check is logged

## [2.1.1-alpha.19] - 2026-12-01

- Fixed: on some phones, voice changing continued after exiting the app (or one-tap cleanup) and could not be stopped except by rebooting. The injection process (shell / root identity, not cleaned up with the app) is now kept to one at a time: before a new process starts, the old one is asked to unregister injection and exit, forcibly killed on timeout; the injection process has its own watchdog: when the app process disappears, is force-stopped, or there is no contact for 20 seconds, it automatically removes injection and restores the real mic (exiting if necessary), no longer using System.exit, which can hang; opening the app checks for and cleans up leftover injection processes; pressing "Stop" also ends extra injection processes, and ends all of them when not connected to the injection service; when advanced parameters are dragged continuously, model reloads are now serialized, and the model is no longer closed midway through loading (inferred to be the cause of the injection process exiting unexpectedly); logs of the new injection process are no longer lost. Settings › Other adds a fallback entry "Force-stop injection process". Every cleanup records the pid and reason in the log
- The text of the home screen icon long-press shortcuts is simplified to "Export logs" and "Safe mode"
- Fixed: after changing tier / threads repeatedly during voice changing, inference froze and there was no sound afterwards. Advanced parameters are now pushed only 800 ms after release (rapid taps reload only for the last one); when model loading holds the lock for 30 seconds without progress, the call stack is logged and it is marked "inference loading stuck", and the app automatically restarts the injection process and starts voice changing again (automatically retried only once each time)
- Fixed: on some phones, after importing multiple voices and running the benchmark, the injection process ran out of memory and voice changing stopped silently. Models are now read through memory mapping (not taking Java heap), the old one is released before switching indexes, and the benchmark and inference loading are serialized; when memory is tight, the retrieval index is dropped automatically and voice changing continues; when the main loop runs out of memory, the inference cache is released and it reopens first, and if that still fails, voice changing stops with a prompt to use "Force-stop injection process" and start again, instead of being stuck silently
- Injection recovers faster after a game takeover: when stuck, the track is no longer rebuilt synchronously in the injection thread (which used to block for about 9 seconds), and injection is simply re-registered
- On Xiaomi and similar models, accessibility recording at the start was too quiet and speech was skipped as silence: if a low level is detected within the first few seconds, auto gain is turned on automatically
- vivo etc.: when the phone's recording (non-call recording source) and the target share the input and are routed into the injection channel together, this is now recognized and only the phone's recording source is switched
- Link "receive only": the read speed is continuously fine-tuned according to the measured consumption rate to catch up with the backlog, replacing a trim every second; trimming happens only for sudden backlogs; during dropouts, light comfort noise is filled in instead of pure silence, reducing the auto gain pumping of the peer's voice app; the log records catch-up rate / start beat / unwritable every second, and the ratio of injection writes to wall clock once a minute
- Chips whose cores are all performance cores, such as Dimensity 9300/9400 and Snapdragon 8 Elite, are no longer treated as "4 big + 4 small" and made to run inference serially on only 4 cores: big / small cores are now determined by CPU microarchitecture
- During carrier phone calls (non-network calls), call takeover is no longer done and the recording source is no longer switched back and forth (previously this interfered with the Xiaomi recorder recording phone calls), and the UI says carrier phone calls do not support voice changing; call recording is no longer treated as a target
- Changing "Input mic" (including Bluetooth headset) while Link is sending / receiving takes effect immediately: it is pushed down while the injection process is running; Link sending where the app itself records also opens the mic according to the selected input device
- The voice retrieval index now supports importing IVF-SQ (IwSq) format (8/4 bit, fp16, etc. are dequantized on import); unsupported formats such as 6 bit give a clear notice, and you can continue without importing an index
- Fixed: the app crashed after starting voice changing when the target was a system app such as the system phone app. The foreground service startup order was corrected and startup failures give a readable notice; the target app list no longer lists system apps such as the system phone app that cannot be voice-changed
- After push-to-talk in games is released (the target is not recording), the log no longer says "injection write stuck → rebuild injection track" every second, and the track is no longer rebuilt needlessly
- Basic Voice / Virtual Sound Card gain a per-second diagnostic log; when the semitone is 0 and no sound effect is on, a start-of-session notice says "currently original voice"
- File integrity is verified when base models etc. are imported manually; when a model file is corrupted, a readable notice guides re-downloading, and the broken file is no longer loaded repeatedly
- In manual target mode, recordings by non-target apps such as input methods no longer count as "target is recording"
- When NPU HuBERT is bound to fail on this device, it is remembered (by chip, QNN version and model) and not tried in vain every time; noted in the benchmark summary
- The Link performance floating window was redone: horizontally centered by default and snug against the lower edge of the status bar / notch (no longer overlapping the status bar; fixed long-press drag not working and single tap not toggling); drag after a long press, the position is remembered on release, and dragging does not count as a tap; a single tap toggles full / compact (compact shows only latency); after screen rotation, one that was never dragged is re-centered automatically and one that was dragged is converted proportionally; thinner and smaller text, more transparent background, a single-line narrow capsule
- The Link page became a pick-one-of-four mode: Send voice changing, Receive injection, Ask peer to change voice, Change voice for peer, each with a one-line description; selecting one automatically turns on the corresponding channels (Change voice for peer automatically turns on Receive, Ask peer to change voice automatically turns on Send and Receive), and the "Receive must be turned on first" prompt no longer appears; in ask-peer mode the device list only lists phones with "Change voice for peer" selected (the new receiver carries a capability bit in the LAN broadcast). Protocol unchanged; the old version's switch settings are migrated automatically to the corresponding mode

## [2.1.1-alpha.18] - 2026-11-30

- Fixed (vivo etc.): the system recorder and Douyin recorded silence or only a short fragment during voice changing. When the target app is muted by the system, it tries "raw mic + accessibility registration → accessibility recording → unprocessed recording → raw mic" one by one to see whether the target is unmuted; an effective scheme is remembered and used directly next time; when switching to a recording method with low gain, auto gain restores the volume, and it no longer goes back to the original method because of low volume; when the phone records pure silence, the recording method is switched immediately instead of continuing to send silence; when the phone's recording and Douyin are routed into the injection channel together, only the phone's recording source is switched (injection is no longer re-taken every 1.5 seconds, and Douyin recording is no longer truncated); injection is not interrupted while the recording is rebuilt. The UI shows "Target muted by the system, switched scheme: ...", and the log records the reason for each source switch, the mute state of both sides and the audio mode
- Link · Ask peer to change voice: end-to-end latency is measured per block with timestamps (uplink / block assembly / inference / return buffer / downlink), the UI shows the current end-to-end latency, and the log summarizes p50/p95 every 10 s; both sides must be this version
- Link · Change voice for peer: before inference it reuses this phone's input noise reduction and silence gate (blocks where the peer is not speaking are not inferred and silence is returned directly), and can use the voiceprint sent by the peer to filter out bystanders; all three can be adjusted under the switch; when acting as a node it also holds a wake lock and a Wi-Fi lock, the notification shows "Changing voice for X", and it ends and releases automatically when the peer disconnects or sends no sound for 60 seconds
- Link ear monitor (fixed not hearing the ear monitor when remote): when changing voice on behalf of the peer, the changed result returned by the peer is played; for ordinary sending when this phone is not changing voice, the peer is asked to return a low-bitrate monitor stream; when neither is available, "Local original-voice ear monitor" can be used as a fallback (the UI states it is the original voice); the Link page shows the ear monitor source and latency. Choose it in Link "Advanced › Link ear monitor"; it follows the real-time ear monitor switch by default
- Link: no encryption inside tunnel (experimental, off by default): connections through a VPN tunnel such as Tailscale / WireGuard / ZeroTier / EasyTier can skip a second layer of audio encryption, effective only when both sides turn it on; LAN / direct public connections are always encrypted; the connection status shows "Encrypted / Unencrypted (inside tunnel)"
- Link: performance floating window (off by default): a semi-transparent small capsule at the top of the screen showing end-to-end latency (color-graded), jitter / buffer, packet loss, bitrate, the peer's inference time, and CPU; it does not block touches, can be dragged left and right, and a single tap toggles compact
- Sound effect packs: sharing from another app or choosing "Import to MicMask sound effect pack" in "Open with" imports mp3 and other audio (added to the "My sound effects" group) or .mim3 sound effect packs, and jumps to the sound effect pack page after import; .mim3 shared in from any entry is imported as a sound effect pack
- "Play through speaker while sending sound" renamed to "Play through speaker while sending to mic"; the "Remote connection" jump in settings was removed and it exists only on the Link page
- Fixed: the Tailscale plugin crashed on every start (log "no safe place found to store log state"): the log / cache directories and working directory are now prepared before the plugin starts; the plugin is updated to 0.1.1 (it fills in the directory environment itself and writes crash output to the plugin log) and is downloaded automatically when remote connection is turned on; when the plugin crashes again, the UI shows the specific reason
- In-process sound feeding module: AAudio exclusive / low-latency (MMAP) recording paths are now covered, and when hooks are incomplete it automatically downgrades to shared and logs it; the reader does 5-8 ms crossfades with similar-segment splicing when starting / stopping feeding, catching up with backlog, and underrun, reducing clicks
- Pitch / tone / gain ranges expanded: AI pitch shift, Basic Voice tone and file pitch change are all ±24 semitones with 0.1 precision (the UI warns of possible distortion beyond ±12; when Basic Voice tone is raised beyond +12, an anti-aliasing low-pass is added automatically, usable as a weird-voice effect); volume gain is now −24 ~ +24 dB with 0.5 step; tap the value to type it directly. Output now uses smooth soft limiting + fast-attack peak limiting, so high gain no longer jumps at the threshold and clicks. The old file pitch-change setting (integer) is migrated automatically

## [2.1.1-alpha.17] - 2026-11-30

- Fixed: after installing the Tailscale plugin, the app crashed every time it was opened. The plugin now runs in a separate process, so a plugin crash no longer takes the app down; if the last load crashed, the plugin is disabled automatically with a notice; the plugin is not loaded automatically on the first open after an upgrade, so there is no need to clear data
- Startup crash notice: when the last startup crashed, a dialog explains the cause and lets you export logs or start in safe mode (no plugin loading, no floating window restoration, Link does not auto-connect); 2 consecutive startup crashes enter safe mode automatically; crash reports are also saved to "Download/MicMask" (viewable directly in the Android 10+ file manager); long-pressing the home screen icon offers "Export logs" and "Safe mode"
- Sound effect packs, local audio: adds a "Play through speaker while sending sound" switch (off by default), so the phone can also hear the sound while sending; the speaker output may be picked up by the mic, so wearing headphones is recommended
- The "Remote connection (Tailscale, experimental)" entry moved under Link "Advanced", with a jump kept in settings

## [2.1.1-alpha.16] - 2026-11-30

- Flashing module 2.0 (ROOT, Magisk / KernelSU / APatch + Zygisk): adds "in-process sound feeding", which provides the changed voice directly inside the selected target app's process, no longer competing with the target app for the mic, solving problems such as the target being muted or mic contention caused by the system's concurrent recording arbitration; target apps must be ticked in settings (no app is affected by default; games may trigger anti-cheat, so use caution); the target app must be restarted after changing the whitelist; when Zygisk is not active or unavailable, it falls back to the original injection method automatically. Based on GlassMic (GPL-3.0), with credit
- Link: the receive buffer can smoothly catch up with clock drift even with continuous sound (music) and no longer grows ever larger (simulated: from up to about 390 ms down to 90 ms)
- Link: remote connection (Tailscale, experimental): after enabling it in settings, the plugin is downloaded online and you log in via browser; the tailnet address is added to the phone's addresses and QR code, and the sender can choose tailnet devices
- Link: inference node (experimental): a weak phone can "Ask peer to change voice", and a strong phone "Change voice for peer" runs inference with its own voice and sends it back for injection; both sides must be this version
- Website: the phone page offers the module download; visiting from a PC automatically switches to the PC download and manual

## [2.1.1-alpha.15] - 2026-11-29

- Link: when the phone is receiving injection, auto-connect no longer also sends to the same PC (previously it always became two-way and opened the phone's mic, causing target apps such as the recorder to be muted by the system); only a manual tap on Send makes it two-way, and when two-way the UI shows "Two-way opens the phone's mic, some apps may be muted by the system"
- Push-to-talk apps such as Douyin: after the target starts recording, the recording route is checked every 200 ms, and when the target and injection are found crossed, the injection policy is re-registered (new one first, then the old one is withdrawn; only silence during the handoff, no original voice); apps that open the mic themselves (built-in Douyin, learned automatically while running) no longer withdraw injection first after entering call mode, waiting at most 5 s; the wait before "call takeover" withdraws injection is tightened, so original-voice leakage is shorter
- Benchmark: when the NPU errors, the session is closed correctly, and a failed trial run only keeps "Auto" instead of hard-setting the vocoder to ORT; when occasional stutters occur, one more block of queue is tolerated, reducing "silence filling" dropouts. Users who were previously set to ORT should change the vocoder back to "Auto" or rerun the benchmark
- While Link is sending / receiving, a CPU wake lock is held to reduce disconnects after moving to the background; at startup the reason for the last process exit is logged (reason code, foreground / background, memory, time); when the system has logging turned off, the logcat in the log export is captured another way, and if it cannot be captured, the reason and how to enable it are written
- Settings › Other › Device name entry removed (Link page "Advanced › Device name" remains)
- Voice export: each voice can be "exported" as a re-importable package (model, retrieval index, display name, optionally with the base model), saved to a file or shared through the system; before export, a notice says not to spread unauthorized character / real-person voices. Importing a zip now also keeps the retrieval index and display name
- The input channel adds "Bluetooth headset": uses the Bluetooth headset mic (requires Bluetooth permission); when Bluetooth disconnects, it falls back to "Auto" with a notice and switches back automatically after reconnecting

## [2.1.1-alpha.14] - 2026-11-29

- Fixed target apps (e.g. system recorder, chat apps) receiving no sound during Link "Receive": when only receiving and not sending, the injection service no longer opens the phone's mic (previously this triggered the system's concurrent recording arbitration and muted the target app), and a monotonic clock drives injection instead; the phone's mic is opened only when sending and receiving at the same time, with the accessibility fallback kept, and when the target app is muted for 5 consecutive seconds, a notice is logged. The per-second statistics line adds "phone mic = off (receive only)"
- Log export: before exporting you can fill in a title (used as the file name) and the problem encountered; the content is written to report.txt inside the archive and a marker is left at the end of the log; after export it is saved to "Download/MicMask" and the system share menu is opened
- Link page "This device's address" is now one block per address (adapter type and name, IP:port, copy button), which is clearer
- Fixed the "Got it" button being pushed off screen when the body of the "Instructions" dialog is too long: the body is now a scrollable area and the button is fixed at the bottom
- The Link QR code is slimmed down and polished: it encodes only the address and pairing code (default port omitted, device ID and name taken from the handshake), shrinking the content from about 215 characters to about 54, so it is easier to scan; rounded dots, margins, and a MicMask icon in the middle (H-level error correction). Both old phone versions and the PC version can recognize the new code

## [2.1.1-alpha.13] - 2026-11-28

- Link QR pairing: the receiver's "Link" page shows a QR code (containing all of this device's adapter addresses, port, pairing code, device ID and name), and the sender taps "Scan" to connect and remember the device, with no need to type the IP and pairing code; the camera permission is requested only when "Scan" is tapped, and a notice to type manually is shown when refused. The scan library is zxing (Apache-2.0), increasing the APK by about 0.3 MB
- Link simultaneous send and receive: the phone can turn on "Send" and "Receive" at the same time. While Receive is injecting, Send takes the real mic recorded by the injection service, so the received sound is not sent back (previously the injected sound could be picked up for a moment); while voice changing is running, the received sound is now played through the speaker instead of "hearing nothing"; when playing through the speaker, the UI prompts to wear headphones to prevent echo. When "Receive" is on, the send connection also declares "want to receive too", so the peer (PC version) can send back directly on the same connection
- Link across networks (EasyTier / Tailscale) is more stable:
  - Fixed UDP never working and everything going through TCP when networked through EasyTier etc.: the receiver no longer requires the UDP source address to match the TCP peer (they differ when networking software proxies TCP), and relies only on encrypted authentication
  - The receive buffer adjusts automatically with jitter and transport: on TCP the target is raised to 100-200 ms, increased automatically after a dropout and slowly decreased once stable, reducing dropouts
  - The heartbeat timeout adapts to network latency (at least 5 seconds, at least 10 seconds on TCP, at most 20 seconds), so occasional latency spikes inside tunnels no longer disconnect; after disconnection it still reconnects automatically
  - When the network is stuck, only the latest 200 ms of pending sound is kept, so after recovery the backlog of several seconds is no longer sent all at once and turned into latency
- Link receive drift handling: when the buffer stays high, it is smoothly dropped on 10 ms segments without voice; when it stays low, a bit of silence is added where there is no voice; on dropout it fades out / on recovery it fades in (the speaker path has simple packet loss compensation), reducing "gets slower the longer you listen" and pops
- Link encoding is now "receiver's preference first": "Advanced › Encoding preference" decides what encoding others use when sending to this phone; when this phone sends, it follows the peer's preference (the phone's own setting is used if the peer is an old version). The protocol wire format is unchanged, and old and new versions interoperate
- Protocol (MicMask Link v1, wire format unchanged): CAPS adds the capability bit CAP_PREF_RX, CAPS can be resent during a session (bidirectional on the same session), the meaning of STATS.bufMs is clarified (the trough of pending playback over the last 1 second), and a reserved interface for the Tailscale plugin is added; docs/link-protocol.md is updated accordingly, and tools/linktest adds tests for encoding following, single-session bidirectional, QR code, heartbeat / buffer targets, drift trimming and PLC
- The Link page was re-laid out: split into three groups "Send / Receive / Advanced", body text size matches the settings page, with larger spacing; status is shown with a colored status line + labels (Disconnected / Connecting / Connected · UDP/TCP · encoding · latency · packet loss), with progress indication while connecting or reconnecting; the pairing code is shown in a large font and can be copied with a tap or long press; the main button is full width, and when it cannot be pressed the reason is explained below it; protocol, send encoding and long descriptions are moved into "Advanced" (the "Instructions" dialog)
- Link device management:
  - Tapping a nearby device connects directly, and the input dialog appears only when the pairing code is not remembered (a 6-digit code in the clipboard is recognized automatically, or tap "Paste"); the device is remembered after connecting
  - Adds a "Saved devices" list: devices are identified by the device ID in the protocol, so they are recognized even if the IP changes; they can be renamed and deleted; online devices are marked "Online"
  - Adds "Auto-connect" (in "Advanced", on by default): when the app is opened, Receive is restored and previously paired devices are connected automatically (the last address is tried first, while a LAN search recognizes the new address by device ID); after a disconnect while sending, it reconnects automatically (1-30 second backoff), and does not reconnect when the peer stopped it deliberately, the pairing code is wrong, or the version does not match. The log records "Link: auto-connect ..." events
  - The device name of this phone can be customized (Settings › Other › Device name, or Link page "Advanced › Device name"), defaulting to "MicMask-model", used for LAN broadcast and shown when connecting; at most 24 characters, and unsupported symbols are removed automatically
- Link remote connection (EasyTier / Tailscale / ZeroTier networking) is more stable:
  - The receive page's "This device's address" lists all adapter addresses (including VPN / virtual adapters, labeled with interface name and type), and tapping an address copies it; the receiver listens on all adapters
  - Manually entered addresses support `IP:port` and IPv6; connection and handshake timeouts for tunnel addresses are relaxed
  - Connection failures give a clear reason and are logged: connection timeout / refused / unreachable / connected but peer does not respond / wrong pairing code / version incompatible / peer is not MicMask
  - If UDP does not work within 1.5 seconds, this is stated and TCP is kept (sound is not interrupted), and it switches to UDP automatically once it works; if UDP breaks midway, it switches back to TCP within 3.5 seconds and switches back again after recovery; the UDP datagram limit is 1200 bytes, fitting the tunnel MTU
  - When the LAN search finds no device, a notice says "For different subnets, enter the peer's IP manually"
  - Protocol wire format unchanged (MicMask Link v1), interoperating with old phone / PC versions; docs/link-protocol.md adds notes on cross-subnet, UDP fallback and auto-connect, and tools/linktest adds unit tests for address parsing, connection failure classification, UDP fallback, etc.

## [2.1.1-alpha.12] - 2026-11-28

- Link adds the "MicMask native" protocol (MicMask Link v1, default): for transfers with the MicMask PC version or another MicMask; the "Protocol" at the top of the page can switch back to "MicYou compatible" (the existing compatible path is unchanged)
  - Encryption: the receiver shows a 6-digit pairing code (can be "changed"), and the sender enters it once and it is remembered per device; pairing uses SPAKE2 (RFC 9382), sound and control messages use AES-128-GCM, and 5 consecutive wrong pairing codes lock it for 60 seconds
  - Encoding can be Opus (default, about 45 kbps, with in-band FEC / PLC compensating for packet loss) or PCM (about 800 kbps, for USB / hotspot direct connection); port 47310 (same number for TCP/UDP), LAN discovery `_micmask._tcp`; when UDP does not work (or USB adb reverse), it switches to TCP automatically
  - The protocol is bidirectional: both ends of one session can send and receive (the phone currently uses one session each for sending and receiving; the PC version can send the PC's sound to a phone with "Receive" on)
  - Protocol spec in docs/link-protocol.md; pure-logic unit tests in tools/linktest (standalone run with kotlinc)
- Log: Link statistics lines note the protocol and encoding (native protocol Opus/PCM or MicYou PCM), and receive lines add the "FEC-filled / PLC-filled" frame counts

## [2.1.1-alpha.11] - 2026-11-28

- Adds a "Link" tab (2nd tab of the bottom bar, English name Link, beta feature, all off by default): LAN audio send / receive compatible with the MicYou protocol
  - Send: sends the sound the peer actually hears to MicYou on a PC or to another MicMask with "Receive" on. When voice changing is on (AI / Basic / Sound Card), the final output before injection (including effect chain and voice pack) is taken; when voice changing is off, the raw mic is sent. Supports automatic LAN search (mDNS `_micyou._tcp`, 20 seconds after tapping "Search") and manual IP entry; over Wi-Fi, TCP 8554 control + UDP 8555 audio; over a USB connection (run `adb reverse tcp:8554 tcp:8554` on the PC, enter 127.0.0.1 on the phone), pure TCP; 48 kHz mono PCM, one packet per 10 ms (about 800 kbps)
  - Receive: this phone acts as the receiver (listens on TCP 8554 / UDP 8555 and broadcasts on the LAN), and the received sound replaces the mic injected into the target app (target app and recording source follow the voice-changing settings, requiring Shizuku / ROOT / system permission mode); in normal mode it can only play through the speaker. The mic is taken over only when there is audio; injection stops and the real mic is restored when the sender disconnects or there is no audio for 3 seconds, and it takes over again automatically when audio resumes. The receive buffer target is 80 ms; when it is too high, the excess is trimmed (clock drift / Wi-Fi bursts), and when it runs empty it re-accumulates before playing
  - Not encrypted, suitable only for your own Wi-Fi or hotspot; PC → phone is not supported yet (MicYou on PC only receives and does not send); receive supports PCM only, and the MicYou Android version (Opus) cannot be a sender for now
  - A foreground service (stoppable from the notification bar) and a Wi-Fi low-latency lock are enabled at runtime; voice changing cannot be on at the same time during receive injection
- The "Effects" tab (Virtual Sound Card) moved to the top of the "Voice changing" page and became the 3rd segment of "AI Voice / Basic Voice / Virtual Sound Card"; you can switch among the three segments directly while running. Floating window and notification unchanged
- Log: Link adds "Link: send → ..." and "Link: receive ← ..." statistics lines (one line 5 seconds after starting, then every 10 seconds: packets, loss, reordering, jitter, buffer, RTT, latency estimate) and "Link: receive buffer high (drift/burst)"
- Adds `tools/micyou_sim.py`: simulates the MicYou PC / sender, for local loopback testing of the Link protocol

## [2.1.1-alpha.10] - 2026-11-27

- Fixed dropouts when switching voices during voice changing: previously inference was stopped before loading the new voice, the output buffer was drained during that stop (dropout, pop), and the first use of the NPU vocoder for the new voice had to wait 4-9 seconds for compilation before any sound. Now the old voice keeps sounding, the new synthesizer is loaded in the background and swapped in at a block boundary, crossfaded with the tail of the old voice over 50 ms; the ORT full graph produces sound first, and the NEON/NPU vocoder (including first compile) is prepared in the background before being swapped in. When a hot switch cannot be done (e.g. inference is not running, or NPU HuBERT is on and the voice has a different feature dimension), it falls back to stop and reload
- When real-time voice changing output drops out, it is no longer hard-cut to silence: it fades out over 5 ms from the last sample, and the first 10 ms when sound resumes fades in, removing the click at dropout and recovery
- Log: switching voices adds lines such as "live hot switch: ...", "hot-switched voice: new voice is sounding", "hot switch unavailable (reason), falling back to stop and reload"; the vocoder benchmark line of the background benchmark after a hot switch notes "measured in parallel with inference"
- Push-to-talk (WeChat/QQ voice messages) gets sound faster at the start: when the target app goes from not recording to recording, the old backlog in the output buffer from before the press is trimmed in one go, with the lower bound the same as silence-segment trimming (pull the near-1-s trough back to the pre-buffer, and keep at least "pre-buffer + margin"), never below it, so dropout risk does not increase; no trimming when the buffer is already at the lower bound. The trim point is smoothed over 5 ms. The default pre-buffer and tiers are unchanged. The log adds "target mic opened: trimmed old backlog N ms, M ms left (...)", and states the reason when nothing is trimmed
- "Auto re-takeover during calls" renamed "Call takeover", with the description shortened to one line
- The wait for re-takeover during calls is back to 2 seconds (2.1.1-alpha.9 lengthened it to 5 seconds, and 10 seconds when the target is in the foreground or is a manual target, which made the silent start longer on vivo when voice changing is turned on first and then WeChat is called); "withdraw only once per call", "briefly leaving call mode does not count as a new call", "retry on re-registration failure" and the "Auto re-takeover during calls" switch are kept

## [2.1.1-alpha.9] - 2026-11-27

- Auto re-takeover during calls is more stable: the wait for the target app to open the mic after entering a call is lengthened from 2 seconds to 5 seconds; when the foreground app is the target app, or a target app was specified manually, it waits 10 seconds before withdrawing injection (QQ speaker-out calls enter call mode while ringing and open the mic only 2-3 seconds after being answered; previously it withdrew at 2 seconds, and the mode flickered on answer and withdrew again). Withdraw only once per call, and briefly leaving call mode (less than 3 seconds) no longer counts as a new call; after withdrawal, a failed re-registration retries 2 more times at 0.3-second intervals instead of stopping voice changing directly
- Settings › Voice changing settings adds an "Auto re-takeover during calls" switch (on by default). When it is off, injection is not withdrawn during calls; if the peer cannot hear you after turning on voice changing first and then calling, you can turn voice changing off and on again during the call
- Fixed real-time voice changing dropping out right after trimming the output backlog in silence segments: previously it trimmed to exactly the pre-buffer as soon as the limit was exceeded, leaving only about 70 ms before the next block arrived; now it trims only when the buffer trough over a whole second is above "pre-buffer + margin (at least 120 ms or half a block)", and only pulls the trough back to the pre-buffer
- The background diagnostic every 10 seconds moved to a separate thread, no longer stalling mic reading for about 0.1 seconds (this stall caused sudden drops in the output buffer and the ear monitor queue fluctuating); the "diagnostic time" is added at the end of the diagnostic line
- Background diagnostic temperature now accepts only valid sensors: threshold / level nodes whose names contain trip/lvl/limit/crit/ibat/vbat/ocp/bcl/thresh/shutdown/cdev are excluded, only −20~120 °C is accepted, readings above 90 °C that stay unchanged for a long time are treated as constants and excluded, and CPU/SoC sensors take priority; when no valid value can be read it shows ?, and the source sensor name is stated (e.g. LENOVO TB323FU used to jump between 105.0°C(cpu-hw-trip-0) and 146.0°C(pmih010x-ibat-lvl1))
- Log: call mode changes record a line "audio mode x → y"; the re-takeover line states the wait limit and the reason (manual target / foreground is target / auto-detected); the backlog trim line states the trough, margin, dropped and remaining durations
- Real-time voice changing: after changing voice, restarting, or a long idle period (e.g. entering a game), the feature model is warmed up before starting; the in-flight limit is relaxed for 2 seconds after starting, so the first block is no longer dropped due to slow cold start and the first sentence is no longer swallowed
- NPU vocoder: the availability check now compares multiple groups of fixed samples with hysteresis (enabled at ≥20 dB, disabled at <15 dB), the result is saved to disk and not re-judged within the same session; voices judged unavailable by the old version at 15-20 dB are re-judged once automatically, requiring a recompile of about 5-9 seconds the first time

## [2.1.1-alpha.8] - 2026-11-27

- The echo cancellation fallback is gentler and no longer swallows the speaker's trailing sounds: the trigger condition is unchanged (ERLE stays below 3 dB for 2 seconds while the reference has sound), but after triggering it no longer "suppresses 15~25 dB as soon as the phone makes sound"; it suppresses only when the mic level clearly follows the speaker output (echo-dominated), by at most 8 dB (formerly 15~25 dB), slow to suppress and fast to release (starting to release about 60 ms after echo dominance ends); when you speak (the mic is more than 5 dB louder than the expected echo) it releases immediately and does not suppress for the next 0.4 seconds, preserving trailing sounds
- The echo cancellation reference now uses the ear monitor AudioTrack.getTimestamp() (including HAL/DSP output delay), aligned to the mic's recording instant (AudioRecord.getTimestamp), and falls back to the playback head when no timestamp is available; when the ear monitor underruns, the reference is padded with the same length of silence instead of slowly chasing with a 3 ms step (AEC3 treated each jump as a change of the echo path). With speaker ear monitor, the AEC estimated delay should go from about 200 ms back to tens of ms
- AEC statistics line adds: output position source (timestamp / playback head), getTimestamp output delay (average / min / max, and the extra delay compared with the playback head), recording instant source, padded silence duration; the fallback section adds suppression amount (average / deepest / limit), near-end decision count, unsuppressed duration, and the fallback-estimated echo delay / correlation / coupling

## [2.1.1-alpha.7] - 2026-11-27

- Fixed software echo cancellation (AEC3) not working at all: the webrtc-aec3-kmp 1.0.3 in use has no band splitting at 48 kHz, so AEC3 effectively received no reference, never converged, and returned the output unchanged (the real-device log of alpha.6 always showed ERL=-30.0 ERLE=0.2 estimated delay=12 ms). It now runs AEC3 at 16 kHz, brings the processed low band back up to 48 kHz, and suppresses the high band in step with the suppression ratio of the low band; the mic has about 10 ms more latency when AEC is on
- The echo cancellation reference now takes "the sound just played out" according to the ear monitor's actual playback position instead of "the sound just written into the ear monitor", so the reference is no longer sometimes early and sometimes late when the ear monitor queue length changes
- The ear monitor is steadier: 40 ms of silence is padded at the start and refilled after an underrun, and when too much backlog builds up over a long time, a few milliseconds fewer are written to pull it back; the ear monitor buffer limit 60 → 100 ms (actual queue is still about 40 ms), reducing stuttering in speaker ear monitor
- Echo cancellation fallback (only when AEC is on and playing through the speaker): when ERLE stays below 3 dB for 2 seconds while the reference has sound, the mic is suppressed by 15~25 dB while the phone is producing speaker sound (half duplex; the louder the reference, the more suppression, released within about 0.3 seconds after it stops), preventing echo from being repeatedly voice-changed and growing louder; it is released automatically when ERLE recovers or headphones are worn, and triggering / release are logged
- The AEC statistics line is now: ERL/ERLE, AEC estimated delay, internal sample rate, high-band gain, the queue compensation of reference alignment (average / min~max), count of fine adjustments / resyncs, whether the playback head is available, ear monitor queue (average / min / max, target), prefill / trim, underruns, dropped writes, fallback status (not triggered / suppressing / not applicable, suppression duration and depth), and output backlog; "reference backlog", "reference shortfall zero fill" and "reference overflow" are removed

## [2.1.1-alpha.6] - 2026-11-27

- Fixed voice changing freezing completely after entering a game (alpha.4 measured an injection write stuck for 39 seconds): real-time voice changing writes to the injection channel non-blockingly, waiting at most 0.4 seconds each time; when stuck for more than 1 second, the audio mode, the sound being played and the foreground app are logged and the injection channel is rebuilt, and if that still does not help, takeover is redone; while stuck, "no mic data" is no longer falsely reported and the recording is no longer rebuilt repeatedly
- Background diagnostic (every 10 seconds) adds temperature (system thermal service / battery temperature etc., shown as ? only when unreadable), thermal state, whether the app is on the battery whitelist, and the foreground app
- The "Battery whitelist" description is changed to: it only affects the app process (UI, floating window), not voice-changing inference in the shell injection process
- Voiceprint gate improvements:
  - A voiceprint can also be enrolled during voice changing, taking the sound directly from the real-time chain (same recording source and system processing as the scoring), giving more accurate scores; it can still be enrolled inside the app when not changing voice
  - The decision now uses smoothing over the last two scores + dual thresholds: above the pass threshold counts as the user, below "pass − 0.07" counts as someone else, and in between the previous decision is kept; after the user finishes speaking it keeps passing for another 0.7 seconds (formerly 0.5 seconds)
  - The default pass threshold is still 0.35 (suppress threshold 0.28); the threshold in settings is the pass threshold, the suppress threshold automatically takes "threshold − 0.07", and manually changed values keep their original value
  - Both scoring and enrollment cut silence first and use only the voiced part, and both require at least 0.8 seconds of voiced audio
  - When judged as someone else, it is no longer silenced entirely but attenuated by 20 dB (gradually) after voice changing, so a misjudgment of the user does not drop words completely
  - The similarity, voiced duration and level of each scoring are written to the detailed log
- Voiceprint focus improvements: processing moved to a separate thread and no longer slows down audio capture; a small segment whose processing times out uses the original sound directly; when it cannot keep up it first drops from "enrolled" to "nearest voice", then to bypass, and recovers automatically after the load falls (with debounce), and the status line shows "This device's performance is insufficient"; the 10-second summary adds input gain and sleep ratio
- With default threads (3/4) and no big-core binding, the feature / synthesis threads are adjusted automatically by the number of big cores (e.g. models with 4 big cores change to 2/3); manually set threads are unaffected; the choice is logged
- Inference threads are connected to Android PerformanceHint (API 31+), reporting the time per block length so the system can raise frequency as needed; on unsupported systems, one log line is written and it is skipped
- Echo cancellation: samples that the ear monitor cannot write are no longer counted into the reference signal (previously the reference gradually drifted from the actual speaker output when the speaker buffer was full); statistics are now logged every 3 seconds within 30 seconds after starting, every 10 seconds afterwards, and once more on stop, and add reference level, mic level before / after processing, ear monitor underruns / dropped writes, and reference zero-fill / overflow counts; the AEC3 default delay configuration is logged at startup (not modified)
- Phase locking no longer tries to rewrite non-.onnx files such as the retrieval index (previously a wire 6 error was reported on every startup)

## [2.1.1-alpha.5] - 2026-11-27

- Adds "System permission mode" (experimental, requires ROOT): for devices where the shell has no audio routing permission and Shizuku real-time voice changing fails. After flashing the module generated by `tools/magisk-module` with Magisk/KernelSU/APatch and rebooting, the app itself gets routing permission and injects directly within the app; it is not shown when the module is not flashed, and Shizuku, ROOT and normal mode are unaffected (based on VirtuMic, MIT)
- When a voice file is corrupted or in the wrong format, the notice says "Voice file is corrupted or in the wrong format, please delete this voice and download or import it again", instead of wrongly reporting a missing model
- "Software echo cancellation (experimental)" renamed "Echo cancellation" and moved below "Noise reduction mode", with the experimental note in the description
- The "Voiceprint" settings group renamed "Voiceprint recognition"

## [2.1.1-alpha.4] - 2026-11-27

- "Settings › Other" adds "Battery whitelist": one tap via Shizuku to add to the system battery optimization whitelist, with a system authorization dialog shown on failure; vivo/iQOO also get a prompt to manually enable background power consumption permission. Try it if things stutter when moved to the background
- Real-time voice changing logs a background diagnostic every 10 seconds (process groups, big core frequency, temperature), log only, no behavior change, to help troubleshoot stutter after moving to the background
- Adds "Voiceprint mode" (experimental, off by default, AI real-time voice changing only):
  - Voiceprint gate: record about 10 seconds of the user's voice to enroll; when someone other than the user is speaking, it is not fed into the model (speaker model 3D-Speaker CAM++, Apache-2.0, about 27 MB downloaded on first use)
  - Voiceprint focus: keeps only the user's voice from the vocals and can also suppress others speaking at the same time (Alkove Focus, Apache-2.0, about 4.5 MB downloaded on first use; based on an integration proposal submitted by a user); when not enrolled, the voice closest to the mic is kept
- "Voice changing settings" adds "Software echo cancellation (experimental)", off by default: removes sound that is picked up again by the mic after the real-time ear monitor and recording preview are played through the speaker (WebRTC AEC3); automatically skipped when the call recording source (system built-in echo cancellation) is used; it cannot yet cancel sound played by the other party through a speaker
- Anonymous statistics report the real version name

## [2.1.1-alpha.3] - 2026-11-27

- When voice changing is turned on first and then a WeChat/QQ voice call is made, if the other party's app is still not seen opening the mic 2 seconds after entering the call (observed on vivo V2415A, leaving the other side silent), injection is withdrawn automatically and taken over again after the other party opens the mic, equivalent to automatically doing "turn on voice changing during a call"; not triggered on normal models

## [2.1.1-alpha.2] - 2026-11-26

- On models with only 4 big cores (default threads, bound to big cores), inference is now serial: feature and synthesis run in turn, each using all big cores, replacing the 2/2 parallel of 2.1.1-alpha.1; manually changed threads still run in parallel as set

## [2.1.1-alpha.1] - 2026-11-26

- Fixed manual import of base models: files renamed by repeated browser downloads (e.g. `hubert_dyn8 (1).onnx`, `rmvpe_q8-1.onnx`) are now recognized correctly and no longer rejected as voice models
- The model repository address supports entering a ModelScope model page directly, e.g. `https://modelscope.cn/models/<user>/<repo>`
- Fixed real-time voice changing stutter on models with only 4 big cores: with default threads 3/4, feature and synthesis fought over the big cores; they are now reduced automatically to 2/2 according to the number of big cores; manually changed threads are unaffected
- Formant removes the −/+ fine-tuning buttons and keeps only the slider (still rounded to 0.1)
- "Settings › Voice changing settings" adds an "Input channel" dropdown: Auto / Phone mic / Headset mic (USB/wired), effective next time voice changing starts; plugging or unplugging a USB/wired headset during voice changing switches the input device automatically within about 1 second

## [2.1.0] - 2026-11-26

2.1 stable release. Rolls up the changes from 2.1-alpha.1 to alpha.9 and adds the "Advanced 0.25s" tier.

### Added
- New AI advanced setting tier "Advanced 0.25s": still uses the standard tier model but runs inference every 0.25 s, about 0.1 s faster than the standard tier at about 20% more compute; recommended for high-end flagships only, and automatically falls back to standard 0.3s if it can't keep up (for the current run only)
- New run mode "ROOT mode": no Shizuku needed; launches the injection service via su and drops it to the shell identity; verified on KernelSU, Magisk / APatch untested
- Input noise reduction and output noise reduction (experimental, off by default): spectral-gate noise reduction based on TorchGate (MIT), with continuous noise spectrum tracking
- Snapdragon NPU acceleration (requires downloading the Qualcomm runtime online; license consent needed the first time): the vocoder and HuBERT can be enabled separately; native NEON fp16 vocoder; the benchmark automatically picks the fastest configuration
- Loudness follow, formant shift, phase lock (experimental, based on mobile-rvc, MIT)
- A persistent progress notification is shown while downloading models; switching to the background no longer interrupts it
- Formant supports 0.1 precision adjustment, with −/+ fine-tune buttons beside it
- Tiered haptics for knobs and faders on the effects page; local voices and the model repository are now reordered by long-pressing ⋮⋮ until it vibrates, then dragging
- If you have only imported your own voices and lack the base models (HuBERT / RMVPE), a dialog explains that you should first add the official model repository

### Fixes and improvements
- Recording source is chosen per scenario: with headphones or when not on a call, accessibility recording is used from the start; on a speakerphone call, the recording source with echo cancellation is kept and switched only after the system mutes it
- When apps such as WeChat grab the mic, the accessibility recording channel is used instead of fighting back for the microphone
- The second half of a sentence was swallowed when speaking softly: silence detection now works in 20 ms segments and runs 2 extra blocks of inference after voice is detected; silence threshold defaults to -60 dB, with a maximum of -40 dB
- Automatically switch recording source when the microphone only records digital silence (some vivo models)
- The output backlog trimming threshold is lowered to "pre-buffer + one block"
- Fixed the injection channel failing to be established on Android 17 (Cannot create AudioTrack)
- The appreciation wall is split into "Sponsors" and "Contributors"; long messages display on two lines
- The benchmark immediately shows the reason when Shizuku is not running or not authorized, instead of reporting "model transfer timeout" after 90 seconds
- Other UI and stability fixes; see the individual alpha release notes for details

### Known limitations
- Noise reduction, ROOT mode, the Advanced 0.25s tier and haptic feedback have not been fully regression-tested on the developer's devices
- On non-vivo devices that start with accessibility recording, there is no system echo cancellation, so speaker playback may produce echo

## [2.1-alpha.9] - 2026-11-26

Test build, not fully regression-tested on the developer's devices.

- Haptics for knobs and faders on the effects page: a light tick for every 1%, a heavier one at every whole 10% and at the default value, and a crisp "click" when hitting the end or double-tapping to reset; Android 14 and above use the system slider tick haptics, Android 11–13 linear motors use vibration primitives, and other devices vibrate only at whole ticks
- Drag-to-reorder for local voices and the model repository now requires long-pressing ⋮⋮ until it vibrates, then dragging, with a light tick each time it moves to a new position
- Added spacing between the "base model missing" hint card and the voice card; the hint disappears automatically once the base models finish downloading

## [2.1-alpha.8] - 2026-11-26

Test build, not fully regression-tested on the developer's devices.

- New run mode "ROOT mode" (after Shizuku mode): no Shizuku needed; launches the injection service via su and drops it to the shell identity (recording as uid 0 makes the system mute the target app); if dropping privileges fails, it starts as root instead and logs it. Supports Magisk / KernelSU / APatch; experimental, not tested on Magisk

## [2.1-alpha.7] - 2026-11-26

Test build, not fully regression-tested on the developer's devices.

- A persistent progress notification is shown while downloading voice models, sentence-level models and TTS models; switching to the background no longer interrupts the download
- New input noise reduction and output noise reduction (AI advanced, experimental, off by default): spectral-gate noise reduction based on TorchGate, with continuous noise spectrum tracking; input noise reduction makes up for accessibility recording having no system noise reduction
- If you have only imported your own voices and don't have base models yet (HuBERT / RMVPE), a dialog appears after import and when starting AI Voice, explaining that you should first add the official model repository and download any voice
- Recording source is chosen per scenario: with headphones or when not on a call (e.g. WeChat hold-to-talk), accessibility recording is used from the start; on a speakerphone call, the recording source with echo cancellation is kept and switched after the system mutes it, and switches back automatically when the call ends or headphones are connected

## [2.1-alpha.6] - 2026-11-26

Test build, not fully regression-tested on the developer's devices.

- Fixed the second half of a sentence being swallowed when speaking softly: silence detection now takes the maximum volume over 20 ms segments and runs 2 extra blocks of inference after voice is detected
- AI silence threshold default changed from -50 dB to -60 dB, and it can only be raised to -40 dB at most; the old default of -50 is migrated automatically, and settings above -40 are clamped to -40
- When the microphone keeps recording only flat digital silence (some vivo models), it automatically tries the raw microphone, voice recognition and the default recording source in turn; if none work, it prompts you to check the microphone permission
- On non-vivo devices, accessibility recording (recording source 6) is used as soon as voice changing starts, so short WeChat voice messages no longer come out silent because switching was too slow
- The validity check for accessibility recording runs only while the target app is still recording, reducing false positives that cause a fallback; state changes where the target app is muted by the system are written to the log
- The output buffer backlog trimming threshold is lowered from "pre-buffer + 1 second" to "pre-buffer + one block", cutting up to about 0.5 s of latency in the power-saving tier

## [2.1-alpha.5] - 2026-11-26

Test build, not fully regression-tested on the developer's devices.

- Fixed AI advanced settings "Restore defaults" not resetting loudness follow, formant, phase lock and pinning inference to big cores, and the UI not refreshing after a reset

## [2.1-alpha.4] - 2026-11-26

Test build, not fully regression-tested on the developer's devices.

- Longer scrolling messages on the appreciation wall (over 12 characters) now display on two lines, and their lane is made taller automatically

## [2.1-alpha.3] - 2026-11-26

Test build, not fully regression-tested on the developer's devices.

- When apps such as WeChat grab the mic, the accessibility recording channel is used instead of fighting back for the microphone (fixes "mic occupied by another app" and call echo)
- The appreciation wall is split into two tabs, "Sponsors" and "Contributors": contributors come from the GitHub repository and backend additions, and no amount or expiry is shown
- Sponsors support messages and QQ avatars; spacing is widened when there are few scrolling messages
- The sponsor list, order number binding and sponsor signature verification now use the Beacon SDK interface

## [2.1-alpha.2] - 2026-11-26

Test build, not fully regression-tested on the developer's devices.

- New AI real-time "loudness follow": the volume fluctuations after voice changing follow the original voice (experimental, off by default)
- New "formant" shift: changes thickness without changing pitch, ±6, takes effect instantly while dragging (experimental, default 0)
- New "phase lock": the sinusoidal excitation phase is continuous across adjacent synthesized blocks, reducing clicking at block boundaries (experimental, off by default, toggling reloads the model)
- Benchmark: besides tier, vocoder and HuBERT backend, it also tries several combinations of feature / synthesis thread counts and automatically adopts the best one
- When the benchmark switches thread counts, it rebuilds the feature model with the new thread count so the measured per-thread timings are accurate
- The dialog at the end of the benchmark shows the tuning result
- The three parameters above are based on mobile-rvc (MIT)
- README and user manual now cover NPU acceleration, the benchmark and the new parameters

## [2.1-alpha.1] - 2026-11-26

Test build (not fully regression-tested on the developer's devices; logs welcome as feedback).

### Added
- NPU acceleration (Snapdragon, requires downloading the Qualcomm runtime online; license consent needed the first time): the vocoder and feature extraction (HuBERT) can be enabled separately
- Native NEON fp16 vocoder; the benchmark automatically picks the fastest configuration
- The appreciation dialog shows the device ID, with one-tap copy

### Fixes and improvements
- Fixed the injection channel failing to be established on Android 17 (Cannot create AudioTrack)
- When the target app (e.g. QQ, TT Voice) and voice changing fight over the microphone and one side gets muted by the system: it rebuilds automatically when muted, switches to a recording method that doesn't compete for the mic if needed, and falls back automatically if that doesn't work
- Rooted devices: the injection service automatically drops to the shell identity
- Recording now prefers specifying the real microphone (headphones first), to avoid recording the injection channel
- Fixed the big-core pinning rule (for SoCs without little cores)

## [2.0.0] - 2026-11-24

The first stable release of MicMask. Native real-time AI voice changing on Android: no Root, no virtual machine or dual-app container needed, and all AI inference runs locally on the phone.

### Main features
- AI real-time voice changing: Shizuku injects into the microphone with the shell identity, feeding directly into QQ, WeChat and games; two tiers, standard 0.3 s / power-saving 0.5 s; measured end-to-end about 300 ms on Snapdragon 8 Gen 3
- Import voices: one-tap download from the community model repository; import RVC .pth + .index directly on the phone (converted and quantized on-device); compatible with ONNX exported by w-okada
- Basic Voice with preset share codes, Virtual Sound Card, sound-effect pack mic injection (.mim3 create/import/export), file voice changing, text-to-speech, floating window
- Basic mode is available without Shizuku (speaker playback with record-and-play)
- In-app updates (stable / test channels; a download mirror is chosen automatically in China)

### Highlights since alpha
- Scope "Auto-detect": voice changing starts whenever any app starts recording, with no need to pick apps one by one
- Hot-switch voices while voice changing; automatic benchmark picks the tier and drops a tier automatically if it can't keep up
- Retrieval (index) support with a "retrieval ratio"; inference pinned to big cores to reduce stutter
- Microphone self-recovery and compatible recording, supporting more device models
- Status line performance summary (latency / inference / real-time factor); tap to see feature, synthesis and end-to-end details
- Import audio and models via Share / Open with; long audio in file voice changing is segmented automatically
- One-tap "audio restore", log export with adb self-check, in-app feedback

### Added
- Settings → Other gets a new "Tutorial": a complete built-in Chinese user manual, automatically fetching the latest version when online (falls back to a download mirror if direct GitHub access fails)
- A brand-new project homepage README and user manual docs/manual.md

## [2.0-alpha.111] - 2026-11-24

- Fix: importing .pth on the phone reported "not the new PyTorch format" (the Android system zip reader is incompatible with files saved by PyTorch; switched to a bundled reader, with ZIP64 support)
- Fix: when a .pth import fails, a .index selected at the same time is no longer wrongly attached to another voice, and the error messages are merged

## [2.0-alpha.110] - 2026-11-24
- index retrieval speedup: RVC indexes often have 1000~3000 cluster centers; they are merged into 128 groups on import, cutting per-block retrieval time to about 1/8 (50 frames 57ms → 7ms on a PC), with results basically the same as without merging
- .pth and .index conversion has been run through on a PC with the official RVC sample voices (kikiV1 v1 40k, zhanzhanv2-xi v2 40k); not tested on a real device

## [2.0-alpha.109] - 2026-11-24
- New index retrieval: when importing a model, select the RVC .index together with the .pth (or import separately an .index whose file name contains the voice name), and the phone converts it into a compact index (keeping at most 10,000 entries)
- Real-time voice changing and record-and-play use retrieval blending (file voice changing still uses its own model); AI page "Advanced" gets a new "retrieval ratio" (default 0.3, 0 turns it off), and the log shows retrieval time after hubert
- Not tested on a real device; retrieval time on the phone remains to be measured

## [2.0-alpha.108] - 2026-11-24
- New: import RVC .pth directly on the phone (v1/v2, 32k/40k/48k, must include pitch f0). Select the .pth in "Import model" or via Share / Open with, and the app generates two real-time voices on the device, a standard tier and a power-saving tier, taking tens of seconds to a minute or two.
- How it works: a built-in weightless model template is filled with the weights read from the .pth, then quantization is calibrated using built-in vocal features; on PC, the audio quality compared with PC-side conversion is on par.
- Limitations: no index retrieval; models without pitch or with unusual structures (custom upsampling rate, etc.) are reported as unsupported; legacy (non-zip) .pth must first be re-saved on a PC with a recent torch.

## [2.0-alpha.107] - 2026-11-24
- Version numbering changed to the 2.0-alpha.N format (GitHub Release list now sorts versions correctly; old version tags have been renamed too)
- The "over budget" warning is now judged by throughput: it only appears when a single feature or synthesis segment exceeds the block length (backlog / audio breakup); end-to-end latency above 2x the block length is flagged as high; at most one per 5 seconds
- About → Reference projects adds RVC-Android and mobile-rvc

## [2.0-alpha.106] - 2026-11-24
- While voice changing, the status line becomes a performance summary: estimated latency / inference time / real-time factor; tap to expand details such as the median and p95 for feature, synthesis and end-to-end, over-budget blocks, dropped blocks and output buffer (inspired by mobile-rvc)
- The settings page sections "Voice changing settings / Run mode / Model repository" are collapsible, and a summary of the current value appears next to the title when collapsed
- Supports importing via "Share" or "Open with" from QQ/WeChat/file manager: audio goes straight to file voice changing, .onnx/.zip import as models; .pth shows a conversion hint
- File voice changing: long audio is split roughly every 30 seconds at the quietest point (with 0.5 s of context on each side), with per-segment progress; foreground progress in the notification bar, cancellable at any time; QQ/WeChat SILK voice messages are detected with a hint to transcode first
- The log page gets a new "Self-check": an adb self-check command that doesn't need Shizuku, copied in one tap

## [2.0-alpha.105] - 2026-11-24
- Fixed AI advanced settings still using the power-saving tier (500ms) when "standard tier" was selected

## [2.0-alpha.104] - 2026-11-24
- Fixed AI real-time voice changing swallowing speech "halfway through a sentence": silence blocks are now sent out at the real inference latency, so output no longer drops out and then backs up when you start speaking
- Output backlog is now trimmed only during silence, no longer cutting into voice

## [2.0-alpha.103] - 2026-11-24

- Fixed the false "captured pure silence" warning when not speaking in noise reduction mode; the raw microphone now warns only after 3 continuous seconds of all zeros
- The status line "target recording" no longer counts MicMask's own recording
- AI advanced settings gets a new "Pin inference to big cores" (on by default): the injection process threads are pinned to big cores, reducing slow synthesis and audio breakup from being scheduled onto little cores

## [2.0-alpha.102] - 2026-11-24

- Voice changing settings gets a new "Scope": Auto-detect (voice changing happens whenever any app records with the microphone, in calls, voice recognition, etc., with no need to pick apps) / Manual selection (target apps only)
- New installs default to Auto-detect; existing users who already picked target apps stay on Manual
- Auto-detect excludes MicMask's own recording; when the system doesn't support exclusion, VOICE_PERFORMANCE is used to record the real mic, avoiding recording the changed voice back

## [2.0-alpha.101] - 2026-11-24

- Real-time voice changing microphone self-recovery: when no microphone data arrives for 0.6 seconds or recording errors out, the recording is rebuilt automatically (at most 5 times per minute) instead of stopping voice changing outright
- When the injection channel fails, it is rebuilt automatically once and then continues
- The status line gets new microphone hints: no microphone data received, pure silence captured, microphone muted by the system

## [2.0-alpha.100] - 2026-11-24

- Sponsor status is now signed by the server and verified by the app, so promotion can't be turned off by forging an interface response
- Order number linking: when the device limit is exceeded, a prompt says the earliest bound device was replaced; when attempts run out, a prompt says when you can try again

## [2.0-alpha.99] - 2026-11-24

- Appreciation support: jumping to Afdian from within the app automatically links this device (no ID to fill in), and all promotion is turned off during the sponsorship period
- New "Already sponsored? Enter order number": after paying on the web, switching phones or reinstalling, you can link with the order number (up to 3 devices per sponsor)
- The appreciation wall now reads a live list, with the GitHub list as fallback
- The privacy notice adds a note that the install ID is sent with appreciation

## [2.0-alpha.98] - 2026-11-24

- Added a "Don't show again" option to the announcement dialog: shown only for regular announcements that appear daily / on every launch; once checked, the same version no longer pops up (it is shown again if the content is changed in the backend).
- Anonymous statistics ai_start/ai_stop now include the processor model (SoC), core count, plus benchmark and runtime inference time, load and dropped blocks, used to decide default tiers per device model; the privacy notice is updated accordingly.

## [2.0-alpha.97] - 2026-11-24

- New recommendation slot position "banner": displayed in the banner area at the top of the Voice page (after the announcement banner), looks like a banner, automatically prefixed with "Promoted" before the title, supports a header image; closing hides only that one until 24:00 that day, and it is hidden while voice changing.

## [2.0-alpha.96] - 2026-11-24

- Unified the close rule for recommendation slots: closing at any position hides only that one until 24:00 that day, and if the same position has another recommendation it is swapped in immediately; removed the 7-day hiding after closing at the bottom of the home page (old records are cleared on startup).

## [2.0-alpha.95] - 2026-11-24

### Changes
- "Report a problem" moved to About → Community feedback, replacing the former "Submit an issue"; the entry in Settings is removed
- The order under About → Other is now: Anonymous statistics, Privacy notice, Disclaimer, Reference projects

## [2.0-alpha.94] - 2026-11-24

### Changes
- The "Anonymous statistics" switch and "Privacy notice" moved to About → Other; the "Privacy" group in Settings is removed
- Removed the "Show recommendations" switch and "Delete my statistics data"
- New basic statistics: after you agree to the terms of use, launch count and announcement and recommendation impressions and clicks are reported (carrying only the version number, system language and a random install ID, with no device model or feature usage); the anonymous statistics switch only controls feature events, crash information and device model
- "Agree to anonymous statistics" in the first-time consent dialog is checked by default; the description text is updated, and existing users will see the consent dialog once more

### Fixes
- The header image of a banner announcement overflowed, covering the title and body

## [2.0-alpha.93] - 2026-11-24

### Added
- Mandatory announcements supported from the backend: a "must read" announcement can only be closed by tapping "I have read it" after the countdown ends, and it no longer appears after confirmation (re-confirmation is required when the announcement is edited); while a "suspend use" announcement (e.g. service maintenance) is in effect it cannot be closed; you can only open the announcement link, recheck or exit
- No interruption during voice changing: mandatory announcements pop up after voice changing stops; new voice changing cannot be started while "suspend use" is in effect
- Announcements support type tags (Important notice / Risk warning / Event notice) and header images

### Changes
- Recommendation slot and announcement images are now loaded with on-demand downsampling and a memory-capped cache, and image URLs uploaded from the backend are supported

## [2.0-alpha.92] - 2026-11-24

### Changes
- Recommendation slots in the voice repository list are now all shown (except closed ones): the first is inserted after the 3rd voice, then one after every 5 voices; those that don't fit are placed in order at the end of the list; when the current category has fewer than 3 voices (including none), all are placed after the existing voices
- Recommendation slots are not shown while the model repository is loading or failed to load

## [2.0-alpha.91] - 2026-11-24

### Changes
- The recommendation card on the file voice changing page now appears as soon as you tap "Start voice changing", and stays the same one during conversion and after completion (the text-to-speech page is unchanged)
- Recommendation slots in the voice repository list support multiple entries: the first is inserted after the 3rd voice, then the next one after every 5 voices (if there are not enough voices, the remaining ones are not inserted); each can be closed individually, hiding only that one until the end of the day
- Removed "show a recommendation only once per day": launches after a recommendation already seen that day show as usual, while the same one at the same position still counts as only one impression per day; manual close rules are unchanged (7 days at the bottom of the Voice page, the same day for other positions)

## [2.0-alpha.90] - 2026-11-24

### Added
- Recommendation slots gain 3 new positions: below the model download progress (auto-collapses when the download finishes; not shown at the voice switch during voice changing), after the 3rd voice in the voice repository list (same style as voice items), and a line of text link at the bottom of the update dialog (not shown for forced updates)
- All recommendation slots can be closed: closed at the bottom of the Voice page they don't reappear for 7 days, at other positions they don't reappear that day

### Fixes
- Recommendation frequency capping: the same recommendation at the same position counts only one impression per day, scrolling back in a list no longer reports again; launches after a recommendation already seen that day no longer show it

## [2.0-alpha.89] - 2026-11-24

### Added
- Integrated Beacon (self-hosted backend, SDK under the MIT license): announcements (dialog / banner at top of the Voice page), self-run recommendation slots (marked "Promoted", hidden while voice changing, can be turned off in Settings), in-app feedback (problem description, contact info, attached logs, up to 3 screenshots)
- Optional anonymous statistics: off by default; version, device model / system version, feature usage events and crash information are reported only after consent, with no recordings or personal information
- First-launch consent dialog: information collection notice + software disclaimer, "Agree to anonymous statistics" is unchecked by default; declining exits the app
- Settings gets a new "Privacy" group: anonymous statistics switch, delete my statistics data, show recommendations, privacy notice; "Other" gets a new "Report a problem"
- The "Privacy" section of the disclaimer adds notes on anonymous statistics and voluntary feedback

## [2.0-alpha.88] - 2026-11-24

- "Compatibility recording" moved to Settings → Voice Changing Settings, below "Real-time ear monitor"; description shortened to one line

## [2.0-alpha.87] - 2026-11-24

- Cross-device recording fallback: when regular AudioRecord initialization fails on the Shizuku side (e.g. ROMs such as vivo throw an exception), recording is now created via reflective calls to native_setup, with the parameter table adapted to the device's actual values for Android 11–17
- Log adds "LIVE recording path=…", and the status carries recPath, to confirm whether the regular or fallback path is used
- Settings → Other adds a "Compatibility recording" switch that forces the fallback path (for troubleshooting/testing)
- Approach references scrcpy and ShizuCallRecorder (no code copied)

## [2.0-alpha.86] - 2026-11-24

### Improvements
- Presets with the same name no longer overwrite each other: saving, importing a share code and renaming now automatically add a version number on a name clash, e.g. "My preset (2)", "My preset (3)"

## [2.0-alpha.85] - 2026-11-24

### Improvements
- Switching local voice while voice changing: the target voice's list item shows "Switching · stage" and a progress bar (loading synthesizer / first benchmark / starting)
- File Voice Changing: the "Start voice changing" button moved back below the parameters (the loading state when selecting audio is kept)

### Fixes
- No more 11 "TTS import failed" warnings at startup: TTS files not bundled in the install package are skipped directly

## [2.0-alpha.84] - 2026-11-24

### Improvements
- File Voice Changing: when selecting/importing audio, the "Input" card shows the file name and loading progress, and the button shows "Reading audio…"
- File Voice Changing: the "Start voice changing" button moved above the parameters, so it can be tapped right after choosing audio

## [2.0-alpha.83] - 2026-11-24

### Fixes
- After switching to a compatibility-mode voice (w-okada import), the previous voice might still be in use: the synthesizer now reloads whenever its file changes
- Switching voice regenerated the .ort cache and re-ran the benchmark every time (2~3 extra seconds each time, cache file rewritten repeatedly): synthesizers are now stored per voice, and the cache and benchmark results are kept per voice; the feature-model benchmark is reused when switching voices
- Switching voice again while the model was still loading made the old startup thread report "missing model": startup is now serialized, and a superseded startup no longer reports an error
### Added
- The voice list and floating window mark compatibility-mode voices with a "Compatibility" tag

## [2.0-alpha.82] - 2026-11-23

### Fixes
- Switching voice while voice changing: the status line switches to the new voice name and its benchmark only after the new voice has actually finished loading and started inference (previously it changed on tap, and the numbers could still be from the old voice); "Switching to X…" is shown during the switch, and "Switched to X" is shown when done
- A failed or timed-out (60 seconds) switch falls back to the original voice, so the UI and the actual voice no longer disagree

## [2.0-alpha.81] - 2026-11-23
### Added
- In AI Voice you can switch voice directly (App list or floating window): only the synthesizer is hot-swapped, HuBERT/RMVPE are not reloaded, the microphone channel stays up, and the output is silent for the one or two seconds of the switch.
- Hold-to-record preview: after release it shows "Converting" (records an extra stretch of pipeline latency so the last word is fully captured) and a "Playing" countdown.
### Fixes
- The recording preview was cut off immediately on release, losing the last ~0.3~0.8 seconds of the voice-changed result.

## [2.0-alpha.80] - 2026-11-23
### Added
- File Voice Changing page: "Delete sentence-level model" removes the synthesizer and retrieval index (about 75 MB); the hubert/rmvpe shared with real-time voice changing are kept.
- Text to Speech page: "Model management → Delete synthesis model" removes the six models and shared weights; saved common voices are kept.
- Deleting a model (including deleting a real-time voice) also clears the corresponding .ort cache.

## [2.0-alpha.79] - 2026-11-23
### Fixes
- File Voice Changing page: the "History results" card was stuck to the conversion card above it; spacing added.

## [2.0-alpha.78] - 2026-11-23
### Optimizations
- AI real-time voice changing: on first model load it is also saved as an ORT-format cache (.ortcache/ under the model directory) and later loaded directly via memory mapping, making voice switching and restarting real-time faster and using less memory; if the cache is invalid or loading fails it automatically falls back to the original model.
- ONNX Runtime upgraded to 1.22.0.
### Notes
- NPU (Qualcomm QNN) acceleration is not introduced for now: on real devices the CPU already meets the latency target, while the NPU is slow and inaccurate. See the README for the reasons and the self-test method.

## [2.0-alpha.77] - 2026-11-23
- Audio quality: RMVPE input frame padding changed to mirror padding (consistent with voice-changer / Applio); voiced/unvoiced misjudgment at the tail of the real-time window is clearly reduced (jfk offline measurement about 20% → 10%)
- Audio quality: pitch quantization (f0_coarse) aligned bit by bit with numpy float32
- File Voice Changing: the input shows a waveform thumbnail; audio longer than 10 minutes is blocked before decoding
- File Voice Changing: result history (keeps the latest 30, can be set as the current result, multi-select delete)
- File Voice Changing: export WAV / M4A (system AAC encoder, 128 kbps) to "Music/MicMask", or share directly

## [2.0-alpha.76] - 2026-11-23
- Fix: after switching between two voices of exactly the same size (such as Huahuo and Huiji), the shell still used the previous voice's model; file contents are now additionally sampled and compared
- Switching voice reloads only the synthesizer; HuBERT/RMVPE stay in memory, so switching is faster and peak memory is lower
- Automatic tier downgrade now picks a tier with a larger block length based on model metadata/measured block length, no longer relying on the _b50 file name
- The benchmark cache key now includes the model modification time, so a different voice of the same size is re-benchmarked

## [2.0-alpha.75] - 2026-11-23
- New: compatibility mode imports RVC ONNX exported by w-okada voice-changer (fp32, with pitch, hubert_base v1/v2); validated on import and saved as <name>_stream_compat.onnx
- Compatibility-mode real-time/recording voice changing: whole-segment inference takes the last 35/55 frames, polyphase FIR resampling to 48k; slow, real-time is recommended only on high-performance devices, and converting to the streaming version with convert_rvc.py is recommended
- The feature dimension can also be read from w-okada metadata (metadata.embChannels)

## [2.0-alpha.74] - 2026-11-23

- Support real-time voice changing with RVC v1 voices: the base model hubert adds a 256-dim output from layer 9 + final_proj (the 768-dim output used by v2 is unchanged)
- v1/v2 is determined from ONNX metadata (written by the converter); old models are determined by input shape, no longer by file name
- When downloading a voice, if the base model and the repository version differ in size it is updated automatically
- Model repository adds KIKI and Dongxuelian (RVC v1 streaming versions)

## [2.0-alpha.73] - 2026-11-20

- When AI real-time voice changing starts, the current voice's benchmark info (tier, per step, features, synthesis, load) is recorded automatically, so newly downloaded voices show it without manually running a performance test

## [2.0-alpha.72] - 2026-11-20

- When a bullet comment on the Sponsor Wall is pressed and held, the other comments get a gray mask, and the held one is enlarged and outlined in its tier color

## [2.0-alpha.71] - 2026-11-20

- Sponsor Wall bullet comments now move independently: long-pressing the track gives 5x speed, tapping one stops only that one (resumes on another tap or after 5 seconds)
- Dates in the full list use the 26-11-11 format; when a line is too narrow, swipe left/right to see the validity period

## [2.0-alpha.70] - 2026-11-20

- Sponsor Wall bullet comments show only sponsors within their validity period, ordered from newest to oldest by latest sponsorship date
- Bullet comments and the list get different background colors by sponsorship amount tier (¥5 / ¥15 / ¥28.2 / ¥54 / ¥103.2 / ¥151.2)
- The full list is sorted by amount from high to low, with expired ones placed last
- After tapping a bullet comment to pause, it resumes automatically after 5 seconds

## [2.0-alpha.69] - 2026-11-20

- Sponsor Wall bullet comments: pressing and holding any row speeds all rows up 2x, and they return to normal on release; tapping a row stops it so the content lingers, and it resumes on another tap or after 6 seconds
- Sponsor Wall shows dates: bullet comments show the month-day of the latest sponsorship, and the full list shows first · latest · valid until

## [2.0-alpha.68] - 2026-11-20

- Floating window record-and-play (Basic mode): the original recording is kept, and after recording, switching the voice-changing preset or AI voice automatically re-converts from the original voice without re-recording; if parameters changed, tapping ▶ also re-converts first
- About page: the three capsules' background colors follow Monet colors, changed to low-saturation tones; the website capsule is changed to a purple close to the logo, with the text Website
- About page: "Build" decides beta/stable by version number (previously it looked at the debug flag, so beta builds from CI showed as stable)
- About page bottom text changed to "© 2026 Taocrypt · Made with AI & ❤️"

## [2.0-alpha.67] - 2026-11-20

- About page: tapping the version capsule opens the GitHub Release of the current version; new "Website" capsule (temporarily points to GitHub Pages, site not built yet)
- About page: the collapsed device details row shows System · Device · Architecture first
- About page: "Reference projects" is now a separate secondary page
- About page bottom text changed to "© 2026 Taocrypt · Made with ❤️ & AI" (third-party models and usage guidelines are in the disclaimer)

## [2.0-alpha.66] - 2026-11-20

- Fix: the floating window's "Hold to record a sentence" button in Basic mode was not displayed (introduced in alpha62)
- The subtitle of Settings "About MicMask" changed to "Updates, feedback, sponsor"

## [2.0-alpha.65] - 2026-11-20

- About page: "Updates" renamed "Version info", and the version and device details are merged into the end of that card, collapsed by default
- About page: the sponsor entry and the Sponsor Wall are merged into one card, sponsors become three tracks of scrolling bullet comments, and the full list is collapsed by default
- About page: new "Other" group containing the disclaimer and reference projects (collapsed by default)

## [2.0-alpha.64] - 2026-11-20

- About page: the version capsule gets a tag icon, matching the GitHub capsule style

## [2.0-alpha.63] - 2026-11-20

- About page: tapping the app icon triggers a full-screen fireworks easter egg
- About page: a GitHub capsule next to the version capsule shows the star count and opens the project home page on tap; the "Project" group is removed
- About page: version info, reference projects and acknowledgements are collapsed by default
- About page: new "Disclaimer" secondary page (copyright ownership, model and sound rights, user code of conduct, privacy, limitation of liability)
- About page: removed "All versions" and "Logs"; "Join QQ group" changed to "Join group chat", the group renamed "Community & feedback", and "Check for updates on launch" changed to "Check on launch"

## [2.0-alpha.62] - 2026-11-20

- Basic mode floating window: hold to record and release only converts, no longer plays automatically; the ▶ button next to it plays manually, and tapping ■ stops
- Descriptions of the Settings "Other" items shortened to one line
- Sponsor Wall: long-pressing a card previews a sample list (shown only on this device, not real sponsors)

## [2.0-alpha.61] - 2026-11-20

- Basic mode (no Shizuku): removed the standalone floating ball and the "Speaker" card; hold to record a sentence, and on release it converts automatically and plays through the speaker
- In Basic mode the floating window becomes a record-and-play interface: AI/Basic switch + hold to record (swipe up to cancel)
- "Authorize Shizuku" button fix: a prompt is shown when Shizuku is not running or is denied
- Settings: "Permissions" renamed "Run mode"; Appearance merged into the "Other" group
- The language card title and "Follow system" show only the current UI language

## [2.0-alpha.60] - 2026-11-20
- New English UI: the Appearance page offers "Language" (Follow system / Simplified Chinese / English), taking effect immediately after switching; when the system language is not Chinese, English is shown by default. Logs remain in Chinese.
- Appearance page "Pure black background" moved right below "Light/dark".
- Settings "Permission mode" renamed "Permissions", the two buttons changed to "Shizuku mode" and "Basic mode", and the small text under Basic mode changed to "No authorization needed"; when Shizuku is not authorized, "Basic mode" is highlighted automatically with the corresponding description, and tapping "Shizuku mode" requests authorization.
- The hint in the model repository address input changed to "Repository address or models.json link".
- Fix: the "Open/Close floating window" button state in the voice-changing notification did not update (notification refresh is now debounced with a delayed follow-up refresh, to avoid being dropped by system throttling).
- Fix: floating window buttons could not be tapped while holding a button in another app (e.g. long-pressing to record in WeChat): the floating window now dispatches multi-finger touches.

## [2.0-alpha.59] - 2026-11-20
- Toasts are now system-level pop-ups: visible even when the App is in the background and you operate via the floating window (e.g. long-press a sound effect to play aloud).
- Settings adds a "Permission mode" card: Shizuku / Basic buttons switch freely (not switchable while voice changing), and the text at the bottom changes with the mode; the former "Shizuku authorization" item is merged into it.
- Appearance adds "Pure black background": in dark mode the background is pure black (OLED), and cards keep very dark gray layering.

## [2.0-alpha.58] - 2026-11-20
- Settings "Noise Reduction mode" can also be switched while voice changing, automatically restarting voice changing once, same as in the floating window.
- "Target apps" is grayed out and not accessible while voice changing.
- Sound effects are sent only into the microphone, no longer mixed into the ear monitor and recording preview; to hear them on this device, long-press to play aloud in the floating window.
- Status bar small icon has extra padding removed, so it appears larger.
- The floating window button in the voice-changing notification becomes a toggle: "Open floating window" when off, "Close floating window" when on.

## [2.0-alpha.57] - 2026-11-20
- Target apps sorting: by name by default, the second option is install time (old sort records reset once).
- Tapping "Target apps" while voice changing prompts to turn off voice changing first, and no longer enters.

## [2.0-alpha.55] - 2026-11-20
- Floating window sound effect long-press: plays only aloud from the speaker (not into the microphone); long-press again or tap "Stop sound effect" to end.
- Floating window performance info wraps only between items, no longer splitting words such as "process".
- A "Noise reduction" button is added after "Ear monitor" in the floating window (color indicates on/off); switching while voice changing automatically restarts voice changing once.

## [2.0-alpha.53] - 2026-11-20
- Status bar small icon changed to a transparent monochrome version of the MicMask logo (all notifications: voice changing, update download, etc.).

## [2.0-alpha.52] - 2026-11-20
- The floating window no longer posts its own notification (the "Voice changing floating window" notification channel is removed); to close the floating window, long-press the floating ball or use the switch on the settings page.

## [2.0-alpha.51] - 2026-11-20
- After voice changing starts (AI / Basic / Sound card), a persistent notification is shown in the status bar with the current mode.
- The notification adds "Open floating window" (hidden when the floating window is already on) and "Stop" buttons; tapping the notification returns to the App.
- Notification text now matches the App: "Tap "Stop" to end, or return to the App and tap "Stop" of the current mode".

## [2.0-alpha.50] - 2026-11-20
- Settings page group title "Voice changing target" renamed "Voice Changing Settings".

## [2.0-alpha.49] - 2026-11-20
- Settings page "Target app whitelist" renamed "Target apps".
- "Call-mode recording" renamed "Noise Reduction mode", with a description that changes with the switch state; the "Real-time ear monitor" description is shortened.
- Descriptions of the "Voice changing target" items on the settings page are all shortened to one line.

## [2.0-alpha.48] - 2026-11-20
- Settings page "Floating window quick switch" renamed "Floating window switch", with the description changed to an operation guide: single tap expands/collapses, double tap opens the App, long press closes, drag to snap to the edge, tap a mode to start / tap again to stop.

## [2.0-alpha.47] - 2026-11-20
- Floating window buttons are tiered: primary buttons (AI / Basic / Sound card, ear monitor) use small rounded squares, and secondary buttons (presets, sound effects, etc.) use capsule corners, easy to tell apart at a glance.
- The floating window drops the "Start/Stop" button (tapping the running mode's button stops it, tapping another mode starts it); the ear monitor moves after Sound card; performance info moves to the bottom left, on the same row as the zoom buttons.
- The floating window's outer frame corner radius reduced (18dp → 10dp).

## [2.0-alpha.46] - 2026-11-20
- File Voice Changing advanced parameters now use the same style as the Text to Speech page: an "Advanced parameters" subheading + a "Show advanced parameters" switch, off by default.

## [2.0-alpha.45] - 2026-11-20
- Basic page "Pitch" card title changed to "Pitch & volume" (the card has both pitch and volume gain).
- After choosing a preset in Basic voice changing, pitch "Reset" returns to that preset's pitch, no longer to the original voice's 0.
- Floating window: the ear monitor switch moves after "Start/Stop" and shows only "Ear monitor", blue = on, gray = off; the "Open App" and "Close" buttons are removed, replaced by double-tapping the floating ball to open the App and long-pressing the floating ball to close the floating window (a single tap still expands/collapses, with a short wait for double-tap detection).

## [2.0-alpha.44] - 2026-11-20

### Added
- Model repository adds an "Anime" category, with the order changed to Male / Female / Anime / Other (manifest gender takes anime)

## [2.0-alpha.43] - 2026-11-20

### Optimizations
- Basic voice changing page: pitch and volume gain are merged into the same card, with the title left-aligned and the value right-aligned, consistent with the AI page; pitch can also be reset in one tap

### Added
- Sound pack groups can be toggled: sound packs turned off are not shown in the floating window (still usable in the App)
- "Voice pack" in the floating window and download prompts is now uniformly called "Sound pack"
- When Shizuku is not authorized, the floating window does not show the "Sound card" button (the sound card needs injection)
- An "Ear monitor" switch is added after the mode buttons in the floating window, synced with the real-time ear monitor in settings
- File Voice Changing "Advanced" parameters are collapsed by default; tap to expand and adjust
- The floating window switch remembers its state: if it was on last time, it is restored automatically the next time the App is opened
- File Voice Changing "Import from App directory" changed to "Import to recording history": pick audio with the system file picker (multi-select), and after import it can be used directly in recording history

## [2.0-alpha.42] - 2026-11-20

### Added
- AI Voice page model repository: Female / Male / Other categories, with search support; when multiple repositories are added you can filter by repository, and the model source is marked.
- Settings → Model repository: each repository can be toggled and given a note name, hold ⋮⋮ to drag to reorder; tap an item to edit or delete.
- Local voices support pinning and drag reordering.

## [2.0-alpha.41] - 2026-11-20

### Added
- The model repository supports adding multiple: in settings you can add, remove and move up, they are merged and shown in order, and for voices with the same name the earlier repository takes precedence; a failure to fetch one repository does not affect the others.
- The Sponsor Wall is split into "Current sponsors" and "Past sponsors": expiry is computed from the number of Afdian order months, with renewals extending it; long lists are collapsed and can be expanded to see all.

## [2.0-alpha.40] - 2026-11-20

### Added
- File Voice Changing: after the model is loaded, "Cancel model loading" is shown; tap to free memory

## [2.0-alpha.39] - 2026-11-20

### Changes
- Floating window A− / A+ content zoom changes by 5% each time, with a brief prompt showing the current ratio on tap

## [2.0-alpha.38] - 2026-11-20

### Added
- Settings → Floating window appearance, File Voice Changing parameters and Text to Speech parameters can all be "Restored to default"

### Changes
- The 9 built-in sound effects are renamed "Preset SFX" and cannot be deleted or renamed (ones deleted earlier are restored); sound effects you add to that group can still be deleted as usual
- File Voice Changing model section order: Load model → Import from phone → Download sentence-level model online

### Fixes
- The floating window "⤡" is now a custom-drawn icon, aligned with A− / A+

## [2.0-alpha.37] - 2026-11-20

### Changes
- Floating window: A− / A+ / ⤡ lose their button backgrounds and become plain icons, on the same row as "Start/Stop" snug to the bottom right, saving space

## [2.0-alpha.36] - 2026-11-20

### Fixes
- Floating window: long-press and drag on "⤡" to resize no longer stutters (the bottom bar is no longer re-laid out during the drag, which interrupted the gesture)
- Floating window: A− / A+ / ⤡ are the same height as the buttons on the left, vertically centered

### Changes
- Floating window "Collapse" changed to "Close", and tapping it closes the floating window directly (tapping the floating ball still collapses it)

## [2.0-alpha.35] - 2026-11-20
- Fix: the bottom glass tab stopped on the middle page when switching across pages (e.g. Voice changing → Speech)
- Fix: returning from a secondary page (Create sound pack, etc.) went back to the home page; it now returns to the original page
- File Voice Changing: sentence-level models can be downloaded online (synthesizer + retrieval index), and the list no longer shows the streaming models used for real-time
- Recording history: larger list that shows time, duration and size; long-press or "Multi-select delete" for batch deletion
- Sound packs: long-press to enter multi-select (select all, rename, batch delete); group titles add "Delete" to delete a whole group
- Create sound pack page: spacing and description text adjusted

## [2.0-alpha.34] - 2026-11-20
- "File Voice Changing" moved from settings to "More" on the voice changing page, alongside "Text to Speech", with descriptions unified as "…, synthesized with RVC / GPT-SoVITS"
- The File Voice Changing page drops the "Record-and-send" area (pending send, floating ball, auto play are only on the voice changing page); conversion completion no longer sets pending send automatically
- File Voice Changing results add "Add to sound pack" (choose group, rename); when Shizuku is not authorized, "Send to mic" becomes "Set as pending send"

## [2.0-alpha.33] - 2026-11-20
- AI Voice: pitch shift and volume gain are merged into one card, with a collapsed-by-default "Advanced" below
- Advanced: tier (Auto / Standard 0.3s / Power-saving 0.5s), silence threshold, feature threads, synthesis threads, with restore to default; changes take effect while voice changing (tier/thread changes reload, pausing for a few seconds)
- AI record-and-play in speaker mode also uses these advanced settings

## [2.0-alpha.32] - 2026-11-20
- The 15 common sound effects are no longer built in, and become the repository sound "Common sound effects" sound pack (download it in the sound repository); built-in copies already installed with alpha30 are kept and can be deleted yourself
- Sound pack page buttons changed to: Create sound pack, Import sound pack, Add sound effect, Stop all
- "Export .mim3" and "Pack as .mim3" changed to "Export sound pack" and "Pack as sound pack"
- Floating window: voice packs are shown by group; "⤡" at the bottom right enlarges, and A− / A+ content zoom buttons are added
- Floating window default parameters: floating ball 45dp, opacity 90%, content zoom 85%, control window opacity 100%
- Sound pack group titles get a color bar and a count, distinguishing them from the main title; button descriptions moved to small text below

## [2.0-alpha.31] - 2026-11-19
- Splash page: the background and icon fade out together (about 0.18 seconds), and the icon no longer lingers alone; maximum stay 0.8 seconds
- Floating window: when expanded it can also be dragged left/right to the other side (the panel may extend off-screen while dragging, and after release it snaps to the edge and flips to expand on the other side automatically)
- Floating window: long-press and drag "⤡" to freely adjust width and height (ratio not locked, content scrolls when it overflows), double tap restores the default; the slider in settings changes to "Control window content zoom"

## [2.0-alpha.30] - 2026-11-19
- Splash animation: icon enlarged to about 60%, and the exit changed to background fading first, then the icon
- "Effects" renamed "Sound packs", with 15 new built-in common sound effects (CC0, wrong answer / victory / drum / horn / explosion / heartbeat / slap, etc.)
- The sound pack page can import mp3 and choose a group, and each group can export .mim3
- Floating window: status info merged into one line, wrapping automatically when narrow; settings can adjust floating ball size/opacity and control window size/opacity; "⤡" long-press and drag to resize
- Floating window: after being collapsed for 3 seconds it snaps to the edge half-hidden automatically (can be turned off in settings), and a touch restores it
- Floating window: dragging while expanded no longer stutters and no longer auto-collapses, and the whole window moves together
- Text to Speech description changed to "Synthesized with GPT-SoVITS"

## [2.0-alpha.29] - 2026-11-19

### Added
- The floating ball is replaced with the App icon, with an outer color ring showing status: gray = off, blue = voice changing, orange = AI Voice is still outputting sound (wait for it to turn blue before releasing/stopping)
- The floating ball snaps to the edge (left/right) automatically on release, and dragging and expanding never go beyond the screen; when docked on the right, the control panel expands to the left, and moves up automatically if it does not fit

### Fixes
- The splash icon is back to a transparent background and takes up only a small area in the middle of the screen, no longer stretched into a large square by vendor masks; scaling is sharper

## [2.0-alpha.28] - 2026-11-19

### Added
- AI Voice and Basic Voice each gain "Volume gain" (-12 ~ +18 dB), adjustable directly during real-time voice changing, with the excess soft-limited

### Fixes
- The splash icon is changed to a full-bleed background, adapting to launch mask shapes of vendors such as MIUI / HyperOS, so square corners are no longer cut off

## [2.0-alpha.27] - 2026-11-19

min-version: 2.0-alpha27

### Changes
- Test forced update: Apps older than this version must update after launch (functionality is the same as alpha26)

## [2.0-alpha.26] - 2026-11-19

### Changes
- The splash page uses the system's native circular mask, with a high-definition icon and a smaller main body; the exit changes to the native circular shrink animation
- In-app update download is now a foreground service: persistent in the status bar, showing percentage / size / speed / mirror in real time, cancellable from the notification; a separate notification is sent on completion or failure
- Forced update: after a download fails or is cancelled the update dialog no longer disappears and you can retry directly; notification permission is requested before the first download (Android 13+)

## [2.0-alpha.25] - 2026-11-19

### Added
- Splash animation: the app icon is shown on cold start, and after the first frame of the main UI is ready the icon enlarges and fades out, no longer showing a white screen of about 0.5 seconds
- Splash background follows the system light/dark theme

## [2.0-alpha.24] - 2026-11-19

First public release.

### Features
- AI Voice: on-device real-time RVC (ONNX Runtime), standard / power-saving tiers, automatic tier downgrade on consecutive dropouts
- Pitch voice changing, Virtual Sound Card, voice packs (.mim3 effect pack import and creation), text to speech
- Injects the microphone as the shell identity via Shizuku, so the changed voice goes directly into calls / games; falls back to record-and-play without Shizuku
- Model repository: in settings, enter a model repository you have the right to use (models.json), with chunked download and verification
- Logging system: live view, filtering, zip export
- About: check for updates (GitHub Releases, with download mirrors and benchmark, forced update, status bar download progress and installation), Sponsor Wall

### Changes
- Code package name unified as com.taocrypt.micmask; configuration migrates automatically from the old version
- Recordings are saved to "Music/MicMask", and logs and effect pack exports to "Download/MicMask"
- No model repository or character voice is built in anymore
