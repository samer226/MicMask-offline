# MicMask User Manual
<!-- manual-rev: 2026120195 -->

> This manual is written for MicMask 3.3.0.
>
> **This is the offline build.** It has no network access at all (the app does not even hold the Internet permission). Everything that needs the internet is removed: the model repository and its downloads and previews, in-app updates, the online manual, Link (sending audio to a PC or another phone), remote connection, anonymous statistics, in-app feedback, announcements and the sponsor wall. Add voices and add-on models from files on the phone with **Import model** (see [Importing voices](#importing-voices)). Sections below that describe online features are kept for reference and are marked *(not in the offline build)*.

## Contents

1. [Get started in three steps](#get-started-in-three-steps)
2. [Which setup should I use](#which-setup-should-i-use)
3. [Introduction](#introduction)
4. [System requirements](#system-requirements)
5. [Installing and updating](#installing-and-updating)
6. [Run modes](#run-modes) (how the sound gets into other apps)
7. [Three ways to change your voice](#three-ways-to-change-your-voice)
8. [First-time setup](#first-time-setup)
9. [AI real-time voice changing](#ai-real-time-voice-changing)
10. [Importing voices](#importing-voices)
11. [Basic voice changer and sound card](#basic-voice-changer-and-sound-card)
12. [Microphone, recordings, covers and rhythm](#microphone-recordings-covers-and-rhythm)
13. [Quick settings tile and widget](#quick-settings-tile-and-widget)
14. [Floating window](#floating-window)
15. [File voice conversion, text-to-speech and sound packs](#file-voice-conversion-text-to-speech-and-sound-packs)
16. [Share and Open with](#share-and-open-with)
17. [Link](#link) (sending audio between the phone and a PC or another phone)
18. [Using it in QQ / WeChat / games](#using-it-in-qq--wechat--games)
19. [Reading the performance status line](#reading-the-performance-status-line)
20. [Troubleshooting](#troubleshooting)
21. [Exporting logs and feedback](#exporting-logs-and-feedback)
22. [Supporting the project](#supporting-the-project)
23. [Disclaimer and model licensing](#disclaimer-and-model-licensing)
24. [License](#license)

---

## Get started in three steps

If this is your first time, just follow these three steps; read the details later.

1. **Install**: install the MicMask APK. Also install [Shizuku](https://shizuku.rikka.app/) and start it as it instructs (a rooted phone can skip Shizuku, see [Run modes](#run-modes)). Open MicMask, go to **Settings → Run mode**, choose "Shizuku Mode" (or "ROOT mode") and tap Allow in the authorization prompt.
2. **Get a voice (model)**: MicMask comes without voices. Put a model file on the phone, then in **Voice → AI Voice** tap **Import model** and pick it, or share the file to "Import to MicMask". After importing, tap the voice once to select it. **Settings → Model download links** says where to get each model and how to add it. You can also make a voice from a few seconds of speech, see [Clone a voice from a recording](#4-clone-a-voice-from-a-recording). *(The online build can also download voices from a model repository; the offline build cannot.)*
3. **Tap Start**: in **Voice → AI Voice**, tap "Start" on the top card, then switch to WeChat, QQ or a game and talk normally; the other side hears the changed voice. To hear it first: hold "Hold to record preview", say a sentence and release to play it back.

> On first use, run the "Benchmark" once (above the local voice list) so the app tunes its settings for your phone. Latency reference: about 300 ms measured on a Snapdragon 8 Gen 3 at the Standard tier.

---

## Which setup should I use

First decide where you want to change your voice, then use the combination from the table. The "run mode" decides how the sound gets into other apps, the "voice-changing method" decides what the sound becomes, and "Link" is for working together with a PC or another phone *(Link is not in the offline build)*.

| What you want to do | Run mode | Method / Link | Also needed |
| --- | --- | --- | --- |
| WeChat / QQ voice calls, sending voice messages | Shizuku or ROOT mode | AI Voice (Basic Voice to save power) | The speaker easily causes echo; headphones recommended |
| Open-mic in games such as Honor of Kings | Shizuku or ROOT mode | AI Voice | Headphones recommended; if performance falls short, see the last two rows |
| Douyin live streams, recording videos, other recording apps | Shizuku or ROOT mode | AI Voice / Basic Voice; the Virtual Sound Card for singing | — |
| Recording the changed voice with the system recorder | Shizuku or ROOT mode | AI Voice | Doesn't work on some vivo / iQOO phones; use the next row instead |
| vivo / iQOO system recorder, apps the system mutes when the phone opens the mic | Phone: Shizuku / ROOT | Link: a voice changer on the PC (RVC etc.) changes the voice, MicMask for PC sends it to the phone, the phone only turns on "Receive" ([setup 5](#8-setups-two-devices-which-one-has-the-mic)) | MicMask for PC and a voice changer on the PC, same network or remote connection |
| The phone is too slow; borrow another phone's processing | This phone: Shizuku / ROOT / system permission mode | On the other phone turn on "Change voice for others" under Advanced; on this phone turn on "Receive" + "Send" and tap it ([setup 2](#8-setups-two-devices-which-one-has-the-mic)) | The other phone can run AI Voice; both on the same network, or a remote connection |
| The phone is too slow; borrow a PC to change the voice | Phone: Shizuku / ROOT | The phone turns on "Send" + "Receive" to the PC; a voice changer on the PC processes it and sends it back ([setup 6](#8-setups-two-devices-which-one-has-the-mic)) | MicMask for PC and RVC or similar voice-changing software on the PC |
| Use the phone as a voice-changing microphone for a PC | Any | Phone changes the voice + "Send"; the PC turns on receiving ([setup 3](#8-setups-two-devices-which-one-has-the-mic)) | MicMask for PC (also needs VB-CABLE) or the MicYou PC client |
| The AI voice breaks up on this phone | Shizuku or ROOT mode | **Phone → How fast it can be** tests the phone and sets it up; if it still can't keep up, use [Talk first, send later](#talk-first-send-later-this-build) or a [cloned voice](#4-clone-a-voice-from-a-recording) | — |
| No Shizuku and no root | Normal Mode | Record a sentence, play a sentence (through the speaker) | The other side also hears your real voice; limited effect |
| Rooted phone whose shell has no audio permission (e.g. some Android 11 Xiaomi) | System permission mode (flash the MicMask module) | AI / Basic Voice | Magisk / KernelSU / APatch |

---

## Introduction

MicMask is a **native real-time AI voice changer** for Android. It converts your voice into a different voice locally on the phone, in real time, and feeds it straight into the microphone of apps like QQ, WeChat and games, so the other side hears the changed voice.

Main features:

- **No root needed**: with [Shizuku](https://shizuku.rikka.app/) the sound goes straight into other apps' microphones; rooted phones can also do without Shizuku (ROOT mode, system permission module).
- **No virtual machine or app-cloning container**: the target apps are installed and opened normally.
- **Real on-device AI inference**: based on RVC voice conversion, with ONNX Runtime on the phone's CPU; recordings are never uploaded to any server.
- **Latency**: about 300 ms measured on a Snapdragon 8 Gen 3 at the Standard tier.
- **Free and open source**: GPL-3.0, source code public on GitHub.

Besides AI real-time voice changing, MicMask offers a basic voice changer (pitch shifting + voice character effects), a virtual sound card, sending sound effects to the mic, file voice conversion, text-to-speech, and "Link" (sending audio between the phone and a PC or another phone; not in the offline build).

---

## System requirements

| Item | Requirement |
| --- | --- |
| Android version | Android 8.0 or later to install; **Shizuku injection mode needs Android 10 or later** |
| CPU architecture | **arm64-v8a** (64-bit ARM) only; 32-bit phones and x86 emulators are not supported |
| Chip | AI real-time voice changing is demanding on the CPU; the author's test device is a Snapdragon 8 Gen 3 (about 300 ms at the Standard tier). On other chips run the "Benchmark" first; if it can't keep up, use the Power saving 0.5 s tier, or (online build) use "Link" to let another phone change the voice for you |
| Storage | The APK is a few tens of MB; each voice needs tens of MB more; the file conversion sentence model is about 75 MB; voice cloning needs 74 MB, plus 369 MB while you make a voice; the text-to-speech models are added separately |
| Other | Real-time injection needs one of Shizuku, root or the system permission module; headphones recommended |

> Snapdragon phones, and Dimensity phones with Android 12 or later, can hand the vocoder, the speech analysis (HuBERT) and the pitch to the NPU (see [Advanced parameters](#advanced-parameters)). With all of it on the NPU, the MicMask author measured a status line latency of about 670–690 ms on a Dimensity 9400 and a 9500, and 610–650 ms on a Snapdragon 8 Gen 3. Every chip can also use the GPU for the vocoder (this build); otherwise everything runs on the CPU.

---

## Installing and updating

### Download and install

1. Get the APK file for this build (`MicMask-<version>-android-arm64-v8a.apk`) onto the phone.
2. The official MicMask app is signed with a different key, so it must be uninstalled first. Export the voices you want to keep and make a backup before uninstalling, because uninstalling erases the app's data.
3. Open the APK on the phone to install it. If the system warns about "unknown sources", allow the browser or file manager to install apps as prompted.

### In-app updates

*(Not in the offline build: there is no update check and no download. Install a newer APK by hand to update.)*

In the online build, open **Settings → Other → About MicMask**:

- **Check for updates**: tap to check now; if there's a new version its changes are shown, and after the download you tap "Tap to install".
- **Receive test builds**: when on, both alpha / beta / rc test builds and stable releases are offered; new features arrive first but may be unstable. When off, only stable releases are offered.
- **Check at startup**: when off, mandatory updates are still checked.
- **Download mirrors**: when GitHub can't be reached, a mirror is chosen automatically by speed test; you can also add mirrors manually here.

### Notes on upgrading

- Install over the existing app to upgrade; voices, presets and settings are kept.
- If real-time voice changing misbehaves after an upgrade, stop it first and start again (the new version restarts the injection service). If the voice is still changed after leaving the app, or it won't stop, tap **Settings → Other → Stop injection**.

### Backup and restore

Before switching phones, uninstalling and reinstalling, or clearing data, you can back up everything you've tuned into one file and restore it later with one tap. Location: **Settings → Other → Backup & Restore** (below "Battery whitelist").

- **Back up to file**: choose where to save it (default file name `MicMask-Backup-<date>-<time>.zip`) and a zip is created. The file only exists where you chose; **nothing goes online and nothing is uploaded**. Uninstalling the app wipes the app's own folders, so save it to a public folder such as Downloads (or copy it to a PC / cloud drive yourself), not under `Android/data`.
- **Included**: all settings (voice parameters, AI advanced parameters, run mode, scope, floating window, appearance and language, Link settings and saved devices, update settings, etc.), user presets, model repository addresses, voice aliases / order / pinning, sound effects you added (the 21 built-in preset effects are not backed up; a fresh install has them), voiceprint enrolment (voiceprint gate and voice focus; only if you tick it), the recordings in your library, and text-to-speech "frequent phrases".
- **Not included**: model and voice files (they're large; after restoring, import them again; voice names, aliases and similar settings are kept and match up automatically once the voices are back), logs, crash records, recordings outside the library, file conversion output, the cached manual, the remote-connection plugin, and state that only belongs to this phone such as benchmark results, the device identifier and privacy consent (re-run the benchmark on a new phone).
- **Restore from file**: pick a zip you backed up before. It first shows the backup time, version and a content summary; after you confirm, it **overwrites** this phone's current settings, presets, sound effects, voiceprints and frequent phrases (downloaded models are not affected), then asks you to restart the app. If voice changing is running it is stopped first.
- Restoring a backup made by a newer version into an older version shows a warning; settings the older version doesn't know are ignored and the rest is restored as usual. Files that aren't MicMask backups, or damaged files, are rejected outright and nothing is written.

**What goes into the file** (this build): **Back up to file** lets you choose between Settings, Presets, Recordings and sounds, and the Voiceprint. The file isn't encrypted: anyone who gets it can read it, and the voiceprint can identify you, so it is off by default.

**Backup folder** (this build): **Settings → Other → Backup folder**. Pick a folder once; MicMask fills it with the subfolders Settings, Presets and Recordings, when you tap "Back up now" or by itself every day ("Back up every day", the last 5 are kept). Everything in it stays when the app is uninstalled: install it again, pick the same folder, and restore settings, presets or recordings separately. Choose a folder that no other app uploads.

**Reset settings** (this build): **Settings → Other → Reset settings** puts one part or everything back to the original state. Your current settings are saved first, so "Undo the last reset" brings them back. Deleting presets, recordings or models is a separate switch for each and can't be undone.

---

## Run modes

Switch in **Settings → Run mode**. It can't be changed while voice changing is running; stop it first.

The run mode decides how MicMask gets the changed voice into the "microphone" of WeChat, QQ, games and other apps. If you can use Shizuku or root, don't use Normal Mode.

### Shizuku mode (recommended)

- **Good for**: phones without root; WeChat / QQ calls, open mic in games, live streaming, recording and almost every other scenario.
- **Needs**: Android 10 or later, Shizuku installed and started.
- **Result**: the other side hears only the changed voice, never your real voice. Supports **AI real-time voice changing, the basic voice changer and the virtual sound card**.

Preparation:

1. Install Shizuku: download it from the [Shizuku website](https://shizuku.rikka.app/) or an app store.
2. Start Shizuku:
   - **Android 11 and later**: turn on "Wireless debugging" in developer options, choose "Start via wireless debugging" in Shizuku and pair as prompted.
   - **Android 10**: connect to a PC and run the start command Shizuku shows with adb.
   - Rooted phones can also start Shizuku directly with root.
3. Back in MicMask, tap **Settings → Run mode → Shizuku Mode** and choose Allow in the Shizuku authorization prompt.

> When Shizuku is started via wireless debugging, **you have to start Shizuku again after every phone reboot**. On some systems it also stops when Wi-Fi is turned off or wireless debugging disconnects, and needs to be started again.

Common problems: voice changing does nothing after a reboot → open Shizuku and start it again; the authorization prompt didn't appear → grant MicMask in Shizuku's app management list.

### ROOT mode

- **Good for**: phones that are already rooted (Magisk / KernelSU / APatch) and don't want Shizuku.
- **Needs**: root.
- **How**: **Settings → Run mode → ROOT mode**, and allow it in the root manager's prompt. It works the same as Shizuku mode, and nothing else is needed after a reboot.
- This is experimental; if it doesn't work well, switch back to Shizuku mode.

### Normal mode (no authorization needed)

- **Good for**: you don't have Shizuku or root yet and want to try it out.
- **Needs**: nothing.

Voices and sound effects come **out of the speaker**:

- AI Voice and Basic Voice become "**record a sentence, then play it**": hold the button to record a sentence and release to convert it and play it through the speaker. You can also hold to record in the floating window. AI Voice's "Post effect" does not apply here.
- The virtual sound card is not available.
- Because it plays through the speaker, **the other side may hear your real voice at the same time**. Meant as a stopgap when Shizuku can't be used.

### Cable to another phone (this build)

Two phones and an audio cable. You speak into the phone with MicMask, and the other phone makes the call. It works for **every** call, normal phone calls (SIM, 2G/3G/4G) too, and needs neither Shizuku nor Root.

**What you need**

1. An audio cable from the headphone socket of the MicMask phone (or from a USB-C adapter).
2. A Y-splitter on the other phone that separates the 4-pin plug into **microphone** and **headphones**. The cable goes into the microphone side, your headphones into the headphone side: there you hear the call.
3. Usually an adapter in between, sold as **"line to microphone"** or **"headset attenuator"** (about −40 dB). A headphone socket is about a hundred times too loud for a microphone input, and because it has almost no resistance, many phones take it for a pressed headset button and hang up, or don't see a microphone at all.

**Setting it up**

1. **Settings → Run mode → Cable to another phone**: switch it on. Below it you see whether a cable is plugged in.
2. **Optimise for calls**: *Normal call* for 2G and 3G (UMTS), *HD call* if your network and the other side have HD Voice. Choose *Normal call* if you're not sure. *Own band* lets you set the lowest (50–1000 Hz) and highest frequency (1000–8000 Hz) yourself; it is still never wider than your output filter.
3. Set the media volume of this phone to about half and **Cable level** to −10 dB with the adapter, −30 dB without one. Start the voice changer and raise the level until the others understand you well. Crackling means it's too loud; an overloaded input also makes sound outside your band.
   More settings (this build): **Peak limit** (−1 to −20 dB, default −6) holds loud moments down in front of the band limit; **Cable buffer** (20–200 ms, default 40) trades delay against dropouts; **Cable output** picks the headphone socket or USB when both are connected. Buffer and output take effect at the next start.
4. Switch off equaliser, Dolby and similar sound effects on this phone: they would change your voice after MicMask. If you hear a hum, unplug the chargers.

**What "Optimise for calls" does:** it removes everything the call can't carry (below 100 and above 3400 Hz for a normal call) before it leaves the phone and holds loud peaks 6 dB down, so they don't distort the other phone's input. It never makes your band wider, and it doesn't touch pitch, resonances, melody or timing. What it can't do: the phone network compresses every call afterwards. In a test with the 3G voice codec on a PC (6 kinds of voices, 7 people) the changed voices kept their pitch exactly and their resonances within half a semitone. Outside the call band 47 to 50 dB less sound than the voice was left, without the option only 27 to 33 dB less. If you set a much narrower band yourself, the codec adds a faint noise around it (33 to 38 dB below the voice), and nobody can switch that off. The cable, the second phone and a real network were not part of the test. After the band limit nothing in the app widens the band again: at every cable level, and while the app evens out the two phones' clocks, sound outside it stays 75 dB below the voice. Some phones and networks make up higher tones themselves so that a call sounds fuller. They make them from your changed voice; what was cut off never left the phone.

**Safety:** this phone always listens with its own built-in microphone. If the cable comes out, MicMask stops or crashes, the others hear silence, not your real voice, and nothing is played through the loudspeaker. But the other phone's own microphone takes over if **its** plug comes out: then they hear whatever is said near that phone.

### MicMask module (optional, rooted phones)

The releases of this offline fork don't include the module. Take `MicMask-2.1.4-privapp-module.zip` from the original's release 2.1.4 (https://github.com/Taocrypt/MicMask/releases/tag/v2.1.4, download it on any device): it contains no app of its own but uses the MicMask installed on the phone, and its build 6 is the one this version needs. In Magisk / KernelSU / APatch choose "Install from storage" and reboot. The module provides two features:

- **System permission mode**: for phones whose shell lacks audio routing permission (for example some Android 11 Xiaomi phones). After flashing, a "System permission mode" drop-down appears under "Settings → Run mode" (turned on automatically the first time it's detected), and injection runs in the app's own process, so neither Shizuku nor su is needed. A few systems need one more reboot before it works.
- **In-process audio feed (module 2.0)**: turn it on in "Settings → Run mode" and tick the apps to change the voice for under "In-process feed target apps" (none are selected by default; with none selected normal injection is used). The changed voice goes straight to the place where those apps read their recording.
  - **After ticking, those apps must be restarted before it works**: the module only loads when an app starts, and apps that stay in the background such as WeChat and QQ were already running before you ticked them, so without a restart they still get your real voice. When you tick an app or open the list, MicMask lists "apps that must be restarted for this to take effect"; tap "Restart all" to end them (needs root), and it works once they're reopened.
  - If an app is recording during voice changing but isn't hooked up, the status line names that app and asks you to restart it.
  - Game anti-cheat may detect code loaded into the process; think before ticking games.
  - Douyin, Toutiao, TikTok and other ByteDance apps bring a hooking component of their own. Two in one app clash and can leave it stuck on its splash screen, so the module loads there in compatibility mode (marked "ByteDance app (compatibility mode)" in the list): it takes over the usual way of recording at once and the others when the app's own component is ready. If an app still hangs, untick it, force-stop it and turn off the in-process feed.
- **The module must match the app version**: after upgrading the app, if "In-process feed (module)" or the status line says "module version doesn't match the app", flash the module zip from the same release again and reboot (since 2.1.1-alpha.23 the module is build 3; since 2.1.4-alpha.5 build 4; since 2.1.4 build 6). An old module with a new app may lack fixes and show garbled statistics.
- **Updating the module from the manager** (build 4 and later): the module carries an update address. When "Update" appears in the Magisk / KernelSU / APatch module list, **first update the app to the same version**, then tap update and reboot (flashing the module copies the app installed on the phone). Test-build modules only offer test-build updates; stable modules only offer stable updates. *(The offline build's own APK is the one that gets copied; don't install the official app over it.)*
- **Boot-loop protection (build 4 and later)**: the module records each boot and backs off automatically when booting goes wrong, without safe mode:
  - If the previous boot **didn't finish** (stuck on the boot screen for 45 seconds or more and then force-restarted, or the system processes system_server / zygote restarted 2 or more times during boot), on the next boot the module automatically **turns off "System permission" and "In-process feed"** (no privileged system app, no in-process feed); everything else is unchanged and the phone boots normally. On Magisk this takes effect within the same boot, before Magisk's own rule of "two failed boots in a row, then disable all modules and turn off Zygisk on the third".
  - If booting **still fails** with those two off, on the next boot the module **disables itself completely** (shown as disabled in the manager).
  - If the phone stays on the boot screen while system processes keep restarting (3 restarts before booting finishes), the module **reboots the phone once by itself**, and the next boot is handled as above; it reboots by itself at most twice per hour. If the phone is completely frozen it won't reboot by itself; long-press the power button (or power + volume up) to force a restart once.
  - When you open MicMask it shows "Last boot was abnormal; the module downgraded itself", with the time and a guess at the cause. You can: **export logs for feedback**, **restore only system permission**, **restore only in-process feed**, **restore all**, or **keep them off**. Restoring needs root and takes effect after a reboot; restore one item at a time and make sure the phone boots before restoring the other. You can reopen this dialog later from "Settings → Run mode → Module rescue". Reflashing the module in the manager restores everything.
  - The module can only handle problems after it is able to run: getting stuck earlier (kernel, partition mounting), or a cause that isn't MicMask (for example two Zygisk implementations at once), still needs the manager's safe mode, see [Troubleshooting](#stuck-at-boot-or-boot-loop-module-disabled-itself).
- **In-process feed never loads into critical system apps** (build 4 and later): System UI, the launcher, Google Play services and its processes, Google Services Framework, the Play Store, Phone, call management, Settings, the permission controller, the network stack, Bluetooth, NFC, system content providers and so on are no longer listed in the target app list; ones already selected are shown in red asking you to deselect them, and the module skips them anyway.

---

## Three ways to change your voice

Switch between the three at the top of the **Voice** tab. **Only one runs at a time**: while AI Voice is on, going to the "Basic Voice" or "Virtual Sound Card" page just turns the page; the page says "another mode is running" and its Start button is greyed out. To change method, stop it on the original page first and then start on the new page; or tap another method directly in the floating window, which hot-switches automatically. The section that's running has a small dot before its title. Each method keeps its own parameters and they don't overwrite each other.

Tip: double-tap the bottom-bar tab you're on to scroll back to the top and collapse temporarily expanded content (such as "Show all" voices, advanced settings, experimental features); groups you collapsed in settings stay as you left them.

For "AI voice + reverb / EQ effects" you don't need to run two at once: on the AI Voice page set **Post effect** to "Basic Voice" or "Virtual Sound Card", and the current effects of that page are applied after the AI output (see [Post effects](#post-effects)).

### AI voice changer

- **Good for**: sounding like a different person (male to female, female to male, a specific voice); works for WeChat / QQ calls, open mic in games and live streaming.
- **Needs**: a voice model (imported from a file) or a voice [cloned from a recording](#4-clone-a-voice-from-a-recording); the better the phone, the smoother it runs. Latency reference: about 300 ms on a Snapdragon 8 Gen 3 at the Standard tier.
- **How**: select a voice → set the "Pitch offset" (a male voice using a female voice model usually +12, same gender 0) → tap "Start".
- **Common problems**: choppy → run the "Benchmark" first; if that's not enough, pick the Power saving 0.5s tier under "Advanced"; the first word is swallowed → lower the "Silence gate". See [AI real-time voice changing](#ai-real-time-voice-changing).

### Basic voice changer

- **Good for**: average phones, or when you want voice changing with almost no latency (higher/lower pitch, cute girl, older man, robot and so on) and don't need to sound like a specific person.
- **Needs**: no model.
- **How**: pick a voice preset, or set the pitch and voice character yourself → tap "Start".
- **Common problems**: sounds almost like your real voice → check you didn't pick the "Original" preset and that pitch isn't 0.

**Voice character controls (this build).** The Basic Voice page has a card for every characteristic of the voice, and each one has its own slider:

- **Pitch**: pitch shift, intonation range (monotone to exaggerated), vibrato depth and rate, **natural vibrato** (only on held sounds, after a delay you set, with drifting speed and depth), jitter.
- **Voice source**: breathiness, whisper, rasp, vocal fry, vocal effort (soft ↔ pressed), harmonic richness, **falsetto** (a pitch jump of up to 12 semitones that keeps your resonances, thinner and breathier), **start of sounds** (breathy ↔ hard) and **end of sounds** (breathy ↔ creaky).
- **Resonance**: overall formant shift, "keep natural timbre" (undoes the chipmunk effect of pitch shifting), formant definition, nasality, ring/projection, and an **Individual formants** section with frequency and strength for F1, F2, F3 and F4 separately. **Each vowel** (a, e, i, o, u) has its own open (F1) and front/back (F2) control that only acts where the sound is close to that vowel; the app learns where your vowels are during the first half second of speech.
- **Loudness & dynamics**: tremolo, sibilance, plus the existing chest, clarity, brightness, low-cut, growl, compressor, sub-bass and noise gate.
- **Music effects**, modelled on the features of the Roland E-4 Voice Tweaker:
  - **Pitch correction** to a key and scale, with adjustable speed; **Fixed pitch (robot)** holds your voice on the key's note, in four octaves.
  - **Harmony** with up to three extra voices: your own intervals, or one of ten **harmony types** that follow the key.
  - **Vocoder**: a synthesizer with your words, from thin saw over saw, square and pulse to noise. With a harmony type it plays the chord.
  - **Echo in time**: the echo follows a tempo (1/16 to 1/2 note). Reverb, echo, chorus, low cut and noise gate are under Environment & effects.
  - **Looper**: record up to 24 seconds of your changed voice, let it repeat and overdub it, with undo and redo. **Scatter** plays the loop in another order, backwards, repeated or cut short (19 types, ten depths; the patterns are our own, Roland doesn't publish its patterns). It works in every mode while live voice changing runs; the loop is deleted when you stop.
  - Not included: the E-4's MIDI, sync and USB audio connections.
- **Speaking rate, pauses & sound lengths**: speaking rate and pause length work in record-then-play only (they need the whole recording). **Vowel length** and **consonant length** (50–200 %) work live too: single vibrations or stretches of hiss are repeated or left out, the pitch stays, and the time a phrase gains (at most 0.3 s) comes back in the next pause.
- **Environment & effects**: ring modulator (metallic/robot), high cut (telephone/radio), chorus, echo, reverb and bit crush.
- **Emotion, speaking style and condition** buttons shape several of these at once (for example happy, sad, angry, calm, whispering, shouting, sick, tired); the individual sliders stay editable afterwards.
  - **Stutter**, **Lisp** ("s" becomes "th") and **Wet lisp** are conditions too. They change how you speak, not who you sound like, so AI voices can have them as well: **AI Voice → Stutter and lisp**. A stutter repeats, stretches or blocks the start of a word and adds delay, never more than "Longest delay" under Speaking rhythm.
  - **Accents (light)**: British, American, Scottish, Irish, Australian, Indian, French or German. Only a few vowels and the melody change, so it is a hint of the accent: a real one isn't possible live on a phone. For a real one, use Speech mode with a voice that has it.

Every group is folded; tap its title to open it (the title shows how many values you changed). Every slider, switch and section has a "?" button that explains what it is and what it does. Every card has an "Advanced" expander with the finer settings (filter frequencies, rates, attack/release and so on). Tap a value to type an exact number; tap "Reset", shown once a slider was changed, to put it back to its default. These controls apply to Basic Voice only; AI Voice and the sound card don't use them.

### Virtual sound card

- **Good for**: singing and live streaming, adding reverb, EQ, compression and other effects without changing whose voice it is.
- **Needs**: Shizuku / ROOT mode (not available in Normal Mode); headphones recommended.
- **How**: pick a scene preset, adjust the knobs and faders as needed → tap "Start". It also has a mixer, backing music and effect racks, see [Virtual sound card in detail](#virtual-sound-card-in-detail).
- **Common problems**: howling with the monitor on → wear headphones, or turn the monitor off.

---

## First-time setup

1. **Accept the terms**: the first launch shows the data-collection notice and disclaimer; read and accept. *(The online build also asks whether to take part in anonymous statistics; the offline build collects nothing.)*
2. **Grant microphone permission**: when you start voice changing or recording, allow recording as the system prompts.
3. **Choose a run mode**: prepare Shizuku and authorize it as described in the previous section (or use ROOT mode); if you have neither yet, use Normal Mode.
4. **Get a voice**:
   - In **Voice → AI Voice**, tap "Import model" to import a model from the phone (see [Importing voices](#importing-voices)).
   - *(Online build only: in **Settings → Model repository** tap "Add repository" and enter the address of a repository you trust (a models.json link, a GitHub repository page or a CNB repository address). Adding the official repository (address containing `Taocrypt/MicMask`) shows a one-time notice: its voices are maintained by the community, for trying out only, with no guarantee of results; this project provides no extra voice models (especially unauthorized or copyrighted ones); authorized voices are welcome as PRs to the repository, and you can also build your own repository following its rules. The full disclaimer is in the repository README. Then download a voice from the "Model repository" list in **Voice → AI Voice**.)*
5. **Set the scope**: **Settings → Voice settings → Scope**; the default "Auto-detect" is fine.
6. **Start voice changing**: in **Voice → AI Voice** select a voice and tap "Start" on the top card.
7. **Listen**: after starting, hold "Hold to record preview" to record a clip and release to play it back and check the result; you can also turn on "Live Monitor" to listen through headphones.

---

## AI real-time voice changing

Location: bottom bar **Voice** → switch to **AI Voice** at the top.

### Downloading voices and model repositories

*(Not in the offline build: there is no model repository, no downloading and no online previews. Import voices from files instead, see [Importing voices](#importing-voices). This section describes the online build.)*

- The "Model repository" section at the bottom of the page lists the voices in the repositories you've added; you can filter by "Male / Female / Anime / Other", search, and filter by repository. Tap to download; once downloaded it appears under "Local voices".
- **Preview** (only shown when the repository provides previews): below the categories pick "male source" or "female source" (your last choice is remembered), then tap "▶ Preview" on a voice card to hear the same recording converted with that voice, without downloading the whole voice first.
  - A card label such as "male source +12": the number is the pitch (in semitones) used to make the preview. Male source with a female voice is usually +12, female source with a male voice usually −12, same gender 0; you can use it as a guide for your own "Pitch offset".
  - "▶ Original" at the top right plays the recording before conversion, for comparison.
  - Progress is shown while playing; tap again to stop. Only one clip plays at a time; tapping another preview, leaving the AI Voice page or going to the background stops it.
  - Previews play at media volume through the speaker or headphones and are **never sent to the mic**; they also work while voice changing is running (through the speaker the mic may pick them up; headphones recommended).
  - The first tap downloads that clip from the repository (about 90 KB); after checking its sha256 and size it's kept in the app cache and played directly afterwards; if the repository updates the preview it's downloaded again automatically. If a download fails the reason is shown and you can tap again to retry. With several repositories, the same preview falls back through them in order.
  - Previews are generated offline by the repository maintainer with the app's default parameters, and may differ slightly from real-time voice changing on your phone (NEON / NPU vocoder, FCPE pitch, noise reduction, index and other settings); they're only a guide for choosing a voice.
- Repositories are managed in **Settings → Model repository**:
  - "Add repository": enter a note (optional) and the repository address or models.json link. On save the manifest is checked first: a red ✕ means it can't be used (won't open, is a web page, bad JSON, missing fields, empty manifest, already added), a yellow ⚠ means it works but isn't well-formed (duplicate voice ids, missing sha256 / size, etc.); if you're sure, tap "Add anyway". Extra spaces, Chinese punctuation and wrong scheme prefixes in the address are fixed automatically.
    - If the clipboard holds repository text someone shared, or a repository link, when you open it, the fields are filled in for you ("Filled from clipboard" appears below the field); repositories already added aren't filled, and you see "The repository on the clipboard is already added".
    - Adding a repository, or changing one to a non-official one, first shows "Add unofficial repository": MicMask can't review third-party repository content, and it's only saved after you confirm "I understand the risk, add it anyway".
  - Hold ⋮⋮ and drag to reorder; higher repositories take priority. Tap an entry to change its note, delete it, or "Share" / "Copy" it to someone (when they copy it, "Add repository" fills it in automatically); the switch on the right enables / disables it.
  - "Refresh all" fetches the manifests again. Tapping again while fetching doesn't fetch twice; tapping within 10 seconds of finishing just says to try again later. After a successful fetch it shows how many voices it got; tap "View" to go straight to **Voice → AI Voice**.
  - The optional FCPE pitch model (AI page "Advanced → Inference backend → Pitch algorithm") is also downloaded from these repositories; it is not downloaded automatically with voices.
- Repositories are maintained by the community; only add repositories you trust and have the right to use.

### Local voices

- Tap a voice to select it; **you can switch voices directly while voice changing is running**: the status line shows "Switching to X…" and the switch takes effect when it's done. With the vocoder set to NPU, the NPU vocoder for the new voice is prepared in the background first (the old voice keeps playing meanwhile and the status line shows "Preparing vocoder…"); once ready, the voice and its vocoder are swapped in together, without a transition on the coarser-sounding CPU full graph. It waits at most 20 seconds; on timeout it plays with the CPU full graph first and swaps in when ready.
- Hold ⋮⋮ on the left and drag to reorder; on the right are "Pin / Unpin" and three icons: edit (change the display name), share (export the voice) and delete.
- The small label at a voice says which engine it uses: **RVC** for trained models, **MeanVC2** for voices [cloned from a recording](#4-clone-a-voice-from-a-recording). For RVC voices it also says how much computing they take: **Light**, **Medium** or **Heavy**. On a slow phone choose a light one; cloned voices take less than any of them.
- Voices marked "Compatibility mode" are w-okada-format ONNX files imported directly, and are slower (see [Importing voices](#importing-voices)).
- With "Per-voice settings" on, voices whose grey subtitle under the name contains "Configured" already have their own set of settings, see [Per-voice settings](#per-voice-settings) below. Long names wrap (up to 3 lines).
- With more than 8 voices the list collapses automatically: only the first 6 are shown (the selected voice is always shown); tap "Show all" below to see all and "Collapse" to fold it again. Pinned voices come first and are visible even when collapsed.
- The "Benchmark" button: about 1–2 minutes; it measures this phone and applies the result automatically: the tier is set to auto, the fastest vocoder (ORT / NEON / NPU) and HuBERT backend are chosen, and then several feature / synthesis thread counts are tried within "the two together don't exceed the number of big cores", keeping the most stable one (measured the way it normally runs: with "Allow benchmark to compare core assignment" on it pins to big cores; the current thread setting is compared as a baseline, and serial runs count the sum of both stages). As soon as the vocoder and HuBERT are measured a dialog shows which settings were chosen, and threads keep being tried in the background (the button shows "Trying threads…" and the status line shows which set is being tried); when done the fastest set is applied automatically: if the result dialog is still open it updates there, otherwise a toast appears; the dialog isn't shown again. If you tap "Start" while threads are still being tried, it waits for the current set to finish, ends the search and starts voice changing automatically (using the fastest set measured so far); you can't change voices meanwhile. Don't switch to the background during the test. On Dimensity (MediaTek) phones this button runs a "joint benchmark" (comparing several configurations with a built-in voice clip, see the notes in [Advanced parameters](#advanced-parameters)), and "Clear current benchmark profile" sits below it.

### Talk first, send later (this build)

For phones that are too slow to change the voice while you talk. Switch on **Voice → AI Voice → Talk first, send later**, then tap "Start".

1. Hold the button "Hold and say a sentence" on the AI page or in the floating window. The phone or headset button from Settings → Privacy → Phone button works as well.
2. Speak, then let go. The whole sentence is changed without any hurry and then played into the call, so the voice never breaks up. The others hear it a few seconds later.
3. Swipe up while holding to throw the sentence away.

Your own microphone stays closed the whole time, a sentence can be up to 60 seconds long, and it is stored nowhere. All settings of the AI page count. Switching it on or off during a call mutes you for a few seconds.

### Per-voice settings

**Main switch (off by default)**: the "Per-voice settings" switch above "Reset to defaults" in "AI → Advanced". Since 2.1.4-alpha.5 it's off by default, including after upgrades.

- **When off** (same as before this feature existed): all voices share one set of pitch, gain, formant, index and other settings; changing voices doesn't change these values and no settings notice appears; the voice list doesn't show "Configured"; exporting a voice doesn't include settings (the export dialog has no such option); when importing a voice package that carries settings, they're saved (not applied) if this phone has no settings for that voice yet, and if it already has some, this phone's are kept without asking; "Reset to defaults" only resets the shared set and doesn't offer "also clear all per-voice settings". Settings saved earlier for each voice are **kept, not deleted**, and are there again when you turn it back on (deleting a voice still deletes its settings).
- **When turned on**: if the current voice has its own settings they're applied right away; if not, your current settings are saved as its settings. From then on it works as described below.
- **When turned from on to off**: the values in use at that moment (the current voice's settings before turning off) become the shared settings for all voices.

When on, each voice remembers its own set of settings and they're swapped in automatically when you change voices:

- **Remembered per voice**: pitch offset, volume gain, formant (including the formant algorithm), index ratio, unvoiced protection, loudness follow, pitch algorithm (RMVPE / FCPE), phase lock.
- **Shared by all voices**: tier, silence gate, feature / synthesis threads, vocoder, NPU, input / output noise reduction, big-core pinning, scheduling diagnostics, post effect and all other settings.
- **When switching voices**: the current voice's settings are saved back to it first; if the new voice has its own settings they're loaded automatically with the notice "Loaded this voice's settings automatically"; if not, the previous voice's current settings are carried over and saved as its starting settings, with the notice "This voice has no settings of its own yet; the previous voice's settings were carried over". After that the two voices are adjusted independently. Switching during voice changing works the same: the settings apply as soon as the new voice is heard (if phase lock or index ratio differs from the previous voice and a benchmark profile is in use, it reloads once more, pausing about 1–3 seconds).
- **"Configured" label**: in the local voice list, voices that have their own settings show "Configured" in the small text under the name (the line with size, "In use" and so on). The first time after upgrading to this version, only the currently selected voice gets settings created from your current values; other voices get theirs by the rules above the first time you switch to them.
- Deleting a voice deletes its settings too. The settings are included in "Backup & Restore".
- Voice presets (the ★ presets on the Basic Voice / sound card pages) only change the basic voice changer's pitch and effects, not any AI voice's settings.

**Reset to defaults** (this describes the switch being on; for off see above): "Reset to defaults" at the bottom of the advanced page asks for confirmation first. After confirming, advanced parameters are reset as before; the current voice's formant (including algorithm), index ratio, unvoiced protection, loudness follow, phase lock and pitch algorithm go back to defaults and are saved back to the current voice; **pitch offset and volume gain don't change**, and other voices' settings are untouched. Ticking "Also clear all voices' own settings" in the dialog (unticked by default) deletes every voice's settings; the current voice then rebuilds its own settings from the values after the reset (pitch offset and volume gain unchanged), and later slider changes are recorded into it as usual; the "Configured" label stays only on the current voice, and other voices rebuild theirs by "carry over" when you next switch to them.

**Export and import** (this describes the switch being on): when sharing (exporting) a voice, "Include this voice's settings" is off by default; turn it on manually when needed to write the voice's settings into the export package (the switch is grey if the voice has no settings of its own yet). When that package is imported on another phone, the settings are saved as that voice's settings (and applied immediately if it's the current voice); if that phone already has different settings for the voice, a dialog asks you to "Overwrite" or "Keep this phone's". Older MicMask versions ignore these settings when importing a new package; importing the model isn't affected.

### Pitch shift (semitones)

The slider ranges from -12 to +12 semitones, with three shortcut buttons:

| Button | Value | Good for |
| --- | --- | --- |
| Male → female | +12 | A male voice using a female voice model. If it's too deep use +12; if too shrill go back to +10 |
| Same gender | 0 | Your voice and the voice model are the same gender. Fine-tune ±1–3 if it's muffled or shrill |
| Female → male | -12 | A female voice using a male voice model |

+4 to +9 is in between, good for a gender-neutral voice or a boyish / deep female effect.

### Volume gain

Raise it if the other side finds you too quiet; lower it if the sound distorts or clips. It can be adjusted live while voice changing; tap "Reset" to restore it.

### Post effects

Location: below "Volume gain" on the AI Voice page. Choose one of three; the default is **None**:

- **None**: no effects are added to the AI output (as before).
- **Basic Voice**: applies the current voice-character settings of the "Basic Voice" page (body, clarity, brightness, de-muffle, rasp, ambience, noise suppression, and the other effects in the selected voice preset). **Voice character only, not pitch**: Basic Voice's "pitch" and volume gain don't take part; use the AI page's "Pitch offset" for pitch and its "Volume gain" for volume. (The new basic-mode voice character controls of this build, such as formants and vibrato, are also not applied to AI output.)
- **Virtual Sound Card**: applies all the current knobs and faders of the "Virtual Sound Card" page (reverb, echo, EQ, compression and so on); the AI page's "Volume gain" is added on top of the sound card's output.

There are no extra parameters: once selected, the name of the preset being applied is shown below; tap "Adjust ›" to jump to the matching page (it only switches pages, not the voice-changing method). Changing the option during AI voice changing, or changing parameters on the matching page, **takes effect immediately** without reloading the model.

- If the selected source has the **noise gate** (noise suppression) on, it warns "may cut word endings": AI output word endings are quiet and easily cut by the noise gate; if you don't need it, turn the noise gate all the way left (off) on that page. It isn't turned off for you automatically.
- In AI mode the floating window has a "Post" button: each tap cycles through "Post" (None) → "Basic" (Basic Voice) → "Card" (Virtual Sound Card); the button text is the current option, and it's highlighted while applied. With "Basic" or "Card" selected, an extra row of that page's presets (including your own ★ presets) appears under the voice row; tap one to apply it to the AI output immediately.
- **Not supported**: Normal Mode (no Shizuku, "record a sentence, play a sentence") and Link's "Change voice for others" (the side changing the voice for someone else) don't use post effects. Shizuku, ROOT and system permission mode (including in-process feed) all support them.
- The setting is included in "Backup & Restore".

### Advanced parameters

Tap "Advanced ▾". Changed items show "Customized"; "Reset to defaults" restores everything with one tap (including the collapsed experimental features; it asks for confirmation first and lists what you have changed; pitch and gain don't change; with "Per-voice settings" on, the voice-related items are only reset for the current voice, see [Per-voice settings](#per-voice-settings)).

When expanded it's split into four groups by function, most-used first, and ordered by how often they're used within each group:

| Group | Contains (top to bottom) |
| --- | --- |
| Performance & latency | Speed profile, tier, feature threads / synthesis threads |
| Sound quality & timbre | Silence gate, index ratio (index), unvoiced protection, input noise reduction, output noise reduction, index entry limit (on import) |
| Inference backend | Vocoder (with "NPU" on Snapdragon and Dimensity), pitch algorithm, "HuBERT / pitch on NPU" (Snapdragon and Dimensity) and NPU component (only on Snapdragon) |
| Experimental (collapsed by default) | Scheduling diagnostics (scheduling mode, input backlog handling, pin inference to big cores, performance hint target tightening (ADPF), fall back to NEON when NPU validation falls short), loudness follow, formant, phase lock, high-frequency restoration (only shown while a cloned voice is selected), first-phrase buffer guard (only shown on Snapdragon), NEON fused compute, experimental: CPU/NEON joint benchmark (only shown on non-Dimensity phones using PR #3 scheduling). When collapsed, the title shows "Customized" if anything inside was changed |

While a cloned voice (MeanVC2) is selected, everything that only works with RVC voices is hidden: tier, threads, index, vocoder, pitch algorithm, NPU, formant, phase lock and scheduling.

**Refinement steps** (this build, only for cloned voices, under "Performance & latency"): how often every piece of sound is polished, 3, 2 or 1 times. Three sound best, each step less saves computing. "Auto" takes a step away before the sound breaks up and adds it again after a calm minute.

Each item is explained below.

**Speed profile** (this build): Budget, Mid-range and High-end set the tier, the threads and the pitch algorithm in one tap; Custom lights up when your own settings match none of them. Below it, the app says which one suits your phone. It decides by the processor (speed, number of fast cores, half-precision arithmetic) and not by brand, because every brand sells phones with very different chips; so it works for Snapdragon, Exynos, Helio, Dimensity, Kirin and Unisoc alike.

| Profile | Tier | Pitch algorithm |
| --- | --- | --- |
| Budget | Power saving 0.5s | FCPE if its model is installed, otherwise RMVPE |
| Mid-range | Standard 0.3s | RMVPE |
| High-end | Low latency 0.2s | FCPE if its model is installed, otherwise RMVPE |

**Tier**

| Tier | Description |
| --- | --- |
| Auto (default) | Picks the lowest-latency tier that runs stably according to the benchmark; drops to the power-saving tier automatically if audio keeps breaking up |
| Fastest 0.15s | About 0.3 s faster than Standard (the output buffer shrinks with the step): runs the Standard model every 0.15 s, about twice the compute; needs a very fast phone; falls back to Standard 0.3s automatically if it can't keep up. "Pitch algorithm: FCPE" (lighter than RMVPE) leaves more room |
| Low latency 0.2s | About 0.2 s faster than Standard: runs the Standard model every 0.2 s, about 50% more compute; for high-end phones; falls back to Standard 0.3s automatically |
| Pro 0.25s | About 0.1 s faster than Standard: runs the Standard model every 0.25 s, about 20% more compute; only recommended for high-end flagships; falls back to Standard 0.3s automatically if it can't keep up |
| Standard 0.3s | Lowest latency; if the phone can't keep up, the audio breaks up, and it **doesn't drop a tier automatically** |
| Power saving 0.5s | About 0.2 s more latency, uses less compute and runs cooler |

> Automatic tier drop: in "Auto", if inference keeps falling behind (for example the phone heats up and throttles, or the app is sent to the background and the CPU slows down), it switches to the Power saving 0.5s tier automatically to avoid dropouts.
>
> After dropping, it "tries out" the new tier for a while to compare whether 0.5s really keeps up better: if it's slower or has more dropouts it switches back. If you happen not to talk much during the trial (not enough continuous speech to compare), it used to always switch back; now it first checks whether the original tier was already falling behind before the trial (more than half of the recent inference blocks exceeded the block length, or 3 or more dropouts / dropped blocks in the last minute with more than a quarter of blocks exceeding the block length). If so, it keeps the 0.5s tier and doesn't switch back.
>
> Once a tier drop has succeeded in a session, later changes under "Advanced" that need a model reload (for example threads or NEON fused compute) reuse the 0.5s tier instead of starting again from 0.3s and stuttering for a while before dropping; tapping "Stop" to end the session (or changing voices) returns to choosing the tier from the benchmark result. The log records these as "RVC_TIER_TRIAL action=KEEP reason=insufficient-speech-standard-overloaded" and "RVC_TIER_RESUME".

**Silence gate**: sound below this level isn't sent to the model (saves power, removes background noise). Default -60. Lower it if the first word gets swallowed; raise it if the environment is noisy.

**Index ratio (index)**: 0 is off, default 0.3. Higher sounds more like the target voice with less accent and less of your real voice leaking through, but articulation may get blurry. It can only be adjusted for voices imported with a `.index` retrieval index; without one it says "This voice has no retrieval index".

**Unvoiced protection**: 0–0.5, default 0.33, 0.5 is off. With the index on, unpitched onsets, consonants and breaths use fewer index features and keep more of the original features, reducing blurry articulation and breaths being "sung" with a pitch; smaller means stronger protection. No effect when the index ratio is 0. It applies when you release the slider, without reloading. File conversion's "Unvoiced protection" is a separate setting; the two don't affect each other.

**Input noise reduction / output noise reduction** (experimental, both off by default): input noise reduction suppresses steady background noise (fans, electrical hum) before it reaches the model, so the model doesn't "sing" it; this is especially useful when recording via accessibility and system noise reduction doesn't apply. Its method is either "AI denoise", a small neural network that also removes keyboard and street noise without extra delay, or "Lightweight", which only removes steady noise and needs less computing power. "Keep original" leaves part of the untouched sound in, so breath and soft "s" sounds stay complete. If the phone is too slow for AI denoise, the app goes back to Lightweight by itself. Output noise reduction runs noise reduction again on the changed voice to remove synthesized hiss, which may make the sound slightly muffled. Both can be toggled during voice changing. These two are different from "Noise Reduction mode" in "Settings → Voice settings" (system echo cancellation + noise suppression).

**Index entry limit (on import)**: the maximum number of retrieval vectors kept when importing a `.index`: 10k (default) / 30k / all. More sounds more like the target voice but uses more memory (v2 is about 30 MB per 10k); "all" is limited automatically by this phone's memory. It only affects later imports; re-import the `.index` for a change to take effect; the import-complete message shows how many were actually kept.

**Feature threads / synthesis threads** set how many threads are used to extract voice features and to synthesize sound; below them it shows "System reports N available cores". With the defaults of 3 / 4, the app lowers them automatically for this phone's cores (the two together no more than "big cores + 1"), so usually you don't need to change them. If you do change them manually: the two stages run at the same time, so **their sum shouldn't exceed the number of big cores**, otherwise they spill onto little cores and get slower; if unsure, tap "Benchmark" to compare. Manually set values are used as-is and no longer adjusted automatically. Changing the tier or threads during voice changing reloads the model, pausing for a few seconds.

On Dimensity phones, "AI → Benchmark" compares CPU and NEON using the same built-in voice clip. Results are saved per voice, model version and available cores. Run the benchmark with voice changing stopped. Other platforms don't need it by default and the original benchmark works as before; to try it, expand "Advanced → Experimental" and tap "CPU/NEON experimental benchmark" under "Experimental: CPU/NEON joint benchmark (not needed by default)"; results can be cleared in the same place (on Dimensity phones "Clear current benchmark profile" is below "Benchmark"). The first single runs are only for screening; the final tier is chosen by continuous output, pending-mix backlog and throughput.

A benchmark profile only depends on tier, feature / synthesis threads, "Allow benchmark to compare core assignment", vocoder (including HuBERT NPU and NEON fused compute), index on or off, and model version: changing these invalidates the profile and reloads. Silence gate, index ratio, loudness follow, formant, phase lock, noise reduction, voiceprint gate / voice focus, echo cancellation, recording source and pitch algorithm can all be adjusted during voice changing without invalidating the profile. With a benchmark profile, switching voices during voice changing is also a seamless hot switch: if the new voice hasn't been benchmarked the current profile is reused; if it has and the result differs, it pauses briefly and reloads with the new profile. Upgrading the app doesn't invalidate benchmark results; only a system update or an ONNX Runtime version change needs a re-run (exception: this version changed the benchmark rules, so after upgrading the old profile is invalidated once; the app tells you, and you can re-run it when needed).

"NEON fused compute" under "AI → Advanced → Experimental" (used with "Inference backend → Vocoder") is off by default and usually not needed. It merges several synthesis steps into one, which may reduce stutter a little and lower latency slightly. It applies when "Auto" or "NEON" is selected, the device supports FP16 and the sound validation passes. It falls back when the device doesn't support it or validation fails. Block length, inference time and pending-mix time in the interface are independent of each other; the latency from speaking to the target app picking up the sound can only be measured with recordings on both ends.

"First-phrase buffer guard" under "AI → Advanced → Experimental" is only shown on Snapdragon phones, off by default, and shared by all voices (not remembered per voice). Try it if the first phrase after a period of silence gets swallowed: during silence the output buffer keeps a little more (about the "feature + synthesis" time plus 70 ms, at most one block length), so a late first inference doesn't cause a dropout. The cost is slightly higher latency when you start talking after silence, at most about one block length. Takes effect immediately; "Reset to defaults" turns it off. The end of the "voice parameters" log line shows "first-phrase buffer guard=on" or "=off".

**High-frequency restoration** (experimental, off by default; only shown while a cloned voice is selected): cloned voices come out at 16 kHz and sound a little dull. This adds the missing tones above 8 kHz.

- It needs its own small models: import them with "Import model", see **Settings → Model download links**. If they are missing, the switch tells you which ones.
- **Engine**: Auto starts with LavaSR and changes to NovaSR, then to plain resampling, if the phone can't keep up. LavaSR sounds better; NovaSR is very small and light.
- **LavaSR precision**: Auto uses int8 for live use and fp16 for recordings and previews. A change takes effect the next time you start; the switch and the engine take effect right away.
- Extra latency in live use: about 0.1 s with LavaSR int8, 0.2 s with fp16, 0.02 s with NovaSR.
- "Reset to defaults" switches it off but keeps the models. "Delete high-frequency restoration models" frees the space.

**Scheduling diagnostics** (since 2.1.1-alpha.31, under "Advanced → Experimental"): for investigating stutter, growing latency or worse articulation; usually leave it alone. **Snapdragon and Dimensity have different defaults**:

| Item | Snapdragon etc. (non-Dimensity) default | Dimensity default |
| --- | --- | --- |
| Scheduling mode | Auto → build-27 scheduling | Auto → PR #3 scheduling |
| Input backlog handling | Off | 3 blocks |
| Pin inference to big cores | On (applies under build-27 scheduling) | On (not used normally under PR #3 scheduling, left to the system) |
| Performance hint target tightening (ADPF) | Off (target is a whole block) | On (60% of block length) |
| Fall back to NEON when NPU validation falls short | Off | On (on Dimensity it only matters while the vocoder is set to NPU) |

- **Scheduling mode**: Auto / build-27 scheduling / PR #3 scheduling. "Build-27 scheduling" is the same as 2.1.1-alpha.27: pins to big cores and assigns threads by the alpha.27 rules; when processing can't keep up it drops that block and fills in silence (latency doesn't keep building up); doesn't use benchmark profiles; the injection side doesn't do PR #3's recording silence trimming and start-up buffering. "PR #3 scheduling" is the Dimensity optimization: left to system scheduling, uses the joint benchmark profile, handles recording backlog and start-up buffering, and has overload protection. In alpha.28–30 Snapdragon also used some PR #3 changes, and users reported higher latency and worse articulation on Snapdragon, so since alpha.31 Snapdragon defaults back to build-27 scheduling. Changing the scheduling mode reloads the model; after switching to build-27 scheduling, the Dimensity "Benchmark" also goes back to the old benchmark and the benchmark profile is no longer used (it isn't deleted, and is used again when you switch back to PR #3 scheduling).
- **Input backlog handling**: what to do when inference can't keep up and recording piles up. Off = do nothing (build-27 behaviour; under PR #3 scheduling latency may keep growing). 1.5 blocks / 3 blocks = when the backlog exceeds 1.5 / 3 blocks, first compress the pauses between sentences in the backlog (only pauses below the silence gate and longer than 0.2 s are removed, keeping 60 ms at each end), and only if it's still over the limit drop the oldest speech segment (with a very short fade-out / fade-in at the seam). If the silence gate stays at -60 dB and there's background noise, pauses are often above the gate and can't be compressed, so only speech segments can be dropped; setting the silence gate to -45 to -40 dB lets pause compression work.
- **Pin inference to big cores**, **ADPF**, **fall back to NEON when NPU validation falls short**: see the items below. Their defaults follow "the scheduling mode actually in effect": for example, forcing "PR #3 scheduling" on Snapdragon makes those of these items you haven't changed use the Dimensity column's defaults. "Reset to defaults" restores these items to auto and this phone's defaults together.

**Pin inference to big cores (allow benchmark to compare core assignment)** (formerly "Pin inference to big cores"; the same setting, so its state carries over on upgrade; on by default) does two things. Normally (without a benchmark profile): when on, inference is pinned to the big cores, as in alpha.27 and earlier, reducing stutter caused by being scheduled onto little cores; takes effect next time voice changing starts. Under PR #3 scheduling (the Dimensity default) it's still normally left to the system (with separate automatic adjustment). In alpha.28 and alpha.29 this step didn't take effect; it's been restored. During benchmarking: only when on does the benchmark (Dimensity) and the "CPU/NEON experimental benchmark" also compare "pinned to the faster cores", "feature and synthesis on separate cores" and system scheduling; non-Dimensity phones also include "the usual big-core pinning" itself as a candidate (so the measured profile is at least no worse than usual), and whichever is most stable is saved into the benchmark profile; with a benchmark profile, its core assignment is used. When off, everything is left to system scheduling and existing benchmark profiles no longer apply. When big and little cores can't be told apart (for example chips with only performance cores), system scheduling is also used.

**Vocoder**: how the last stage of the synthesizer runs.

| Option | Description |
| --- | --- |
| Auto (default) | Measures the CPU options (and the NPU, if its component is installed) and picks the fastest |
| ORT | Runs the whole graph with ONNX Runtime on the CPU; best compatibility |
| NEON | Native fp16 kernels; needs a CPU with ARMv8.2 half-precision instructions |
| NPU | Hands it to the Snapdragon NPU; each voice has to be compiled on first use, and it falls back to the CPU automatically on error. On Dimensity phones it is the Dimensity NPU, see below. Only shown on these two |
| GPU (this build) | Hands it to the graphics chip through OpenGL ES 3.1, which nearly every phone since about 2016 has. No extra download, any chip family. Falls back to the CPU automatically on error |

**CPU, GPU and NPU together** (this build): the AI voice has three jobs: understanding your speech, measuring its pitch, and making the new voice. The first two and the third always run at the same time. Giving them to different processors means they no longer slow each other down: for example the NPU understands the speech while the CPU measures the pitch, and the GPU makes the voice.

- **Use the processor / the graphics chip / the AI chip**: three switches, all on at first. Switched off means never used. What your phone doesn't have is grey and skipped. The CPU can't be left out completely: the pitch and the first half of the voice always need it, and it takes over when something else fails.
- **Use CPU, GPU and NPU together**: sets the split above right away, with whatever your phone has.
- **Measure pitch at the same time**: the pitch no longer waits for the speech analysis. Faster on phones with many fast cores, slower on phones with few. With the analysis on the NPU this always happens.

On Dimensity phones the NPU takes the speech analysis and the pitch. The benchmark only tries it there once it is switched on, because the first start takes up to 40 seconds and 1.2 GB of storage.

Using all of them isn't always the fastest: a small graphics chip can be slower than the CPU, and more processors warm the phone. So let **Benchmark** decide. It tries ORT, NEON, GPU and NPU one by one, finds the best way to split the work for your graphics chip, runs both halves of the AI at the same time as in real use, checks whether the pitch should wait, and then tries different numbers of CPU threads. The fastest combination whose sound is right is saved. It measures instead of going by brand, so it works for every chip family: Snapdragon, Exynos, Dimensity, Helio, Kirin and Unisoc. On Dimensity and Helio phones the CPU/NEON test described above follows when the GPU doesn't win. "Auto" without a benchmark never tries the GPU.

| Chips from 2022 on | CPU | GPU | NPU |
| --- | --- | --- | --- |
| Snapdragon 8 Gen 1 and newer, 7 Gen 1 and newer, 7s Gen 2, 6 Gen 1 | yes | yes | yes, with Qualcomm's component (only tested on 8 Gen 3) |
| Other Snapdragon | yes | yes | no |
| Most Dimensity 7000, 8000 and 9000 | yes | yes | yes, nothing to import (measured on 9400 and 9500; on the 8300 the chip maker's software crashed, and the app then stays on the CPU) |
| Helio | yes | yes | no |
| Exynos, Kirin, Unisoc | yes | yes | no: they need their makers' own tools |

The GPU part has been checked against the exact calculation on a PC, but not yet on phones.

The first time each voice uses the GPU, its sound is compared with the exact calculation. Fast half-precision arithmetic is tried first, then full precision; below 20 dB the GPU isn't used for that voice. A phone whose graphics driver crashes during this check gets one more try; after a second crash it waits for the next system update. If you chose the GPU, it is used as long as it needs at most 80% of the time available, even when the CPU alone would be faster. If it isn't used, the Phone tab says why while the AI voice runs.

The first time each voice uses the NPU, its sound is compared with the original model once (validation). If it differs too much (below 15 dB), the NPU isn't used and it falls back to the CPU as before; if it differs slightly (15–20 dB) and "Fall back to NEON when NPU validation falls short" is on (in scheduling diagnostics; on by default under PR #3 scheduling, off under build-27 scheduling), NEON is tried first: if loading shows it can keep up (synthesis time no more than 75% of the block length) NEON is used, with sound almost identical to the original model but higher CPU load; only if it can't keep up is the ORT full graph used. In both cases an extra hint line appears under the status line; with the ORT full graph it says "sound quality may drop".

**Performance hint target tightening (ADPF)** (in scheduling diagnostics; off by default under build-27 scheduling, on under PR #3 scheduling): during voice changing the app tells the system "how soon each block of inference should finish", and the system adjusts CPU frequency accordingly. When on, the target is 60% of the block length (180 ms at Standard), so the system is less likely to lower the frequency because "there's still headroom", and headroom remains when the phone gets hot; turning it off restores the old whole-block target (300 ms), which may save power but falls behind more easily. Takes effect immediately and doesn't affect the benchmark profile. Has no effect on systems older than Android 12.

**Pitch algorithm**: RMVPE (default) or FCPE.

| Option | Description |
| --- | --- |
| RMVPE (default) | The most stable, and what most RVC voices were trained with |
| FCPE | Faster pitch extraction (measured on a PC at about 1/4 of RMVPE; on phones expected to save 25–40 ms per block), the model is only about 15 MB and starts faster; it judges pitch a little differently from RMVPE, so some voices may sound slightly different (pitch contour, breathiness); switch back to RMVPE if you don't like it |

FCPE needs its model (about 15 MB, MIT licence, from [CNChTu/FCPE](https://github.com/CNChTu/FCPE), converted to ONNX and quantized by MicMask). In the offline build, import `fcpe_q8.onnx` with "Import model"; until then RMVPE is used. *(The online build downloads it from the repositories in **Settings → Model repository**, like the HuBERT / RMVPE base models: the official repository provides it; with several repositories the higher one is tried first, then the next; after download its integrity is checked and it's stored only on the phone.)* If you no longer want it, tap "Delete FCPE model" (switches back to RMVPE). Switching during voice changing takes effect immediately, without pausing or reloading the voice; if the model was added during voice changing, the app first hands it to the injection process and then switches. If the FCPE model is missing or fails to load, RMVPE is used automatically and the log says so. It only affects real-time voice changing (including record-then-play and Link's convert-for-peer); file conversion still uses RMVPE.

**NPU vocoder on Dimensity** (in testing; Android 12 and later): choose "NPU" as the vocoder. Nothing has to be imported. The first time a voice is used, the app builds and compiles its model on the phone (about 5 seconds) and compares the sound with the original, by the same rules as on Snapdragon. Later it loads in less than a second. If building, compiling or the first trial run fails, NEON is tried, and ORT if NEON doesn't work or isn't faster; the status line shows which one is used and ends with "(NPU vocoder not usable)". A failed trial run is tried once more after each app update. "Auto" never picks the Dimensity NPU.

**HuBERT / pitch on NPU** (off by default, in testing): gives the speech analysis (HuBERT) and, with RMVPE as the pitch algorithm, most of the pitch measurement to the NPU. The first start prepares the models on the phone:

| | Snapdragon | Dimensity |
| --- | --- | --- |
| Needs | the NPU component, see below | nothing |
| First start | about 10–40 s | about 10–40 s (13 s on a 9400+, 36 s on a 9500) |
| Storage | about 400 MB | about 1.2 GB |

There is no sound during that time and the status line says that the NPU model is being prepared. Afterwards it loads in about a second. If the result differs too much from the CPU's, or the NPU is clearly slower, the work stays on the CPU. On a few phones the NPU sometimes takes seconds for one block: the app then changes to the CPU, tries the NPU once more at your next start, and stays on the CPU if it happens again. If words said just before the push-to-talk key get lost, compare with this switch off. You can stop or leave the app meanwhile: it continues next time. Only if preparing the model makes the voice process crash twice in a row does the app remember that this phone can't do it.

**NPU component**: NPU acceleration needs Qualcomm's QNN runtime. It's released under Qualcomm's own licence, isn't part of MicMask's open source and isn't shipped with the APK. In the offline build, download `qnn-runtime-2.42.0.aar` from Maven Central yourself on another device, copy it to the phone and add it with "Import model": the app unpacks the files for your phone's architecture and checks each one against its pinned checksum. *(The online build shows Qualcomm's licence on first use and, after you agree, downloads the official package from Maven Central or a domestic mirror with resumable downloads.)* The component is stored in `Android/data/com.taocrypt.micmask/files/qnn-<version>-<arch>`; if a cleaner app deletes that folder and it can't be recreated, it reports "Can't create the NPU component directory" with the system's reason; restart the phone and try again (in system permission mode it's stored in the app's internal folder instead). If the component is deleted, it shows "Not installed" again when you return to the app.

**Loudness follow** (experimental, off by default): makes the changed voice's loudness follow your real voice, so speaking softly is soft too. 0 is off; higher follows your real voice more closely; at high settings the overall volume may drop, so pair it with volume gain.

**Formant** (experimental, default 0): keeps the pitch and changes only how thick or thin the voice sounds. To the right is thinner and brighter, to the left thicker and deeper, range ±6. Takes effect as you drag, without reloading.

**Formant algorithm** (below the slider, default PSOLA):

- **PSOLA** (default): only processes voiced parts, costs almost no CPU and adds no latency; unvoiced consonants (s, sh, f etc.) are unchanged.
- **Envelope (experimental)**: estimates the whole spectral envelope (vocal tract shape) and moves it as a whole, shifting only formants and not pitch; unvoiced consonants change too, so the voice sounds more consistent. The cost is more CPU (dozens more transforms per 0.3 s block; real-device timing still to be measured) and about 30 ms more latency (already included in the status line's "Latency ~"). It does nothing and adds no latency when the formant is 0. If you get stutter or dropouts, switch back to PSOLA to compare. Switching takes effect immediately, without reloading.

**Phase lock** (experimental, off by default): makes the phase of each synthesized segment line up at its start and end, reducing faint "clicking" between blocks. Switching reloads the model; the first time it's turned on for each voice, the model is rewritten once on the phone.

### Scope

Location: **Settings → Voice settings → Scope** (can't be changed during voice changing).

- **Auto-detect** (default for new installs): any app that starts recording (voice calls, voice messages, game voice chat, speech recognition and so on) gets the changed voice; no need to choose apps. MicMask's own recording is excluded.
- **Manual**: only the selected "Target Apps" get the changed voice. Tap "Target Apps" to tick them in a list; you can search, sort by name / install time and show system apps. Apps in a clone or work profile are listed separately, for example "WeChat (clone 999)", so you can tick only the one you want (up to 64). With no app selected it only does local preview.

### Other switches in voice-changer settings

Location: **Settings → Voice settings**.

- **Input channel**: Auto (uses the headset mic when a wired / USB headset is connected) / built-in mic / headset mic / Bluetooth headset.
  - When "Bluetooth headset" is selected, the system puts the headset into **call mode**: meanwhile videos and music played on the phone become **mono** (left and right merged) and the quality drops noticeably (Bluetooth calls are only about 16 kHz). This is a limitation of the Bluetooth call protocol. The first time you select it a notice explains this. **Recommended: use the built-in mic for input and the headset only for listening.**
  - **Use only when needed** (only shown when Bluetooth headset is selected, off by default): when on, the Bluetooth call link is only taken while a target app is recording; 3 seconds after the target stops recording it's released and video / music return to stereo. When the target opens the mic, the built-in mic fills in first, and after about 0.5–1.5 s, once the Bluetooth link is up, it switches to the Bluetooth mic, so **the very start of push-to-talk is the built-in mic's sound**; some headsets also play a tone or interrupt media briefly when switching. Turn it on if you often watch videos while voice changing; keep it off if you mainly send voice messages with push-to-talk and want the start to be the headset mic too.
  - If Bluetooth headset is selected but it isn't connected / no Bluetooth mic is found, it falls back for this session and tears down the call link opened for Bluetooth (so the headset doesn't stay stuck in call mode).
- **Noise Reduction mode**: on = echo cancellation + noise suppression (call recording); off = raw microphone, quality first. Switching during voice changing restarts voice changing.
- **Compatibility recording**: on some phones MicMask's recording fails, and compatibility recording is then enabled automatically; turning this switch on always uses the compatible method. Try it if you see "no microphone data after starting voice changing".
- **Live Monitor**: sends the changed voice to the headphones. **Through the speaker it howls; wear headphones**; turning it on without headphones asks for confirmation first.
  - **Monitor volume** (shown while the monitor is on): 0–100% in steps of 1%. It only changes how loud you hear yourself, not what the others hear, and "Reset to defaults" leaves it alone.
- **Floating window switch**: see [Floating window](#floating-window).

### Never my real voice (this build)

Location: **Settings → Voice changing settings → Never my real voice**. Choose the apps that must never hear your real voice. Whenever they aren't getting your changed voice, they hear silence: when you forget to start the voice changer, when it crashes, and when you stop it during a call.

1. Shizuku or root has to be working, as for voice changing itself.
2. Tick the apps. Under each one you see what it hears right now: silence, or your changed voice.
3. Start voice changing before or during the call. The app gets the microphone back as soon as the changed voice reaches it, and loses it before the voice changer stops.

If the protection is lost while the voice changer runs, MicMask switches **Mute** on, vibrates and says so. If you see **Couldn't be protected**, that app may hear your real voice.

What to know:

- **After the phone restarts there is no protection** until you open MicMask with Shizuku or root running. Android sets the microphone permissions again at every start.
- Normal phone calls aren't protected: phone, dialer and emergency apps are never touched, so that you can always call for help.
- In Normal mode and with the cable to another phone, the chosen apps always hear silence.
- Untick all apps before you uninstall MicMask. If you forgot, they stay silent: switch their microphone permission off and on again in Android's settings.
- It hasn't been tried on a real phone yet. Test it once: tick an app, leave the voice changer off and record a voice message in it. The message has to be silent.

### Recording quality (this build)

Location: **Settings → Recording quality**. Applies to record-then-play and saved recordings; live voice changing always runs at 48000 Hz.

- **Recording source**: Standard (default), Call (strongest noise reduction), Speech recognition, or Raw (no processing). If recordings contain hiss or static, try **Call**; Raw has the most noise.
- **Sample rate**: 16000 to 48000 Hz (default 48000). **Bit depth**: 8 bit, 16 bit, 24 bit or 32-bit float, for recordings and saved WAV files. If the phone can't record with a setting, the closest one that works is used.
- **Live output bit depth** (this build): 16 bit (default) or 8 bit, for the voice the others hear live, in every mode. 8 bit sounds grainy and drops very quiet sounds. 24 and 32 bit aren't offered because MicMask hands its sound to other apps in 16 bit.
- **M4A bitrate**: 64 to 256 kbps, used when you export as M4A.

### Voiceprint recognition

Location: **Settings → Voiceprint recognition**. Voice focus works in every live mode and in record-then-play, the voiceprint gate only in AI real-time voice changing. Choose one of three modes: Off (default) / Voiceprint gate / Voice focus (Alkove). *(In the offline build, the voiceprint model and the Alkove files are added with "Import model".)*

- **Voice focus**: takes people nearby and background sound out of the microphone before anything else happens to it, and leaves only your voice. Register your voice first (about 8 seconds, in a quiet place): without that it keeps whoever is nearest and loudest. It needs the three `.alk` files (4.5 MB together) and adds about 0.07 s of delay in Basic and Speech mode. If the phone is too slow for it or a file is missing, the sound goes through unfiltered and the status line says so. File voice changing does not use it.
- **Voiceprint gate**: first enrol your voiceprint (about 10 seconds; enrolling with voice changing on is more accurate, since it uses the same audio path as actual voice changing). After that each stretch of speech is compared with your voiceprint: above the **Pass threshold** it's judged to be you and changed normally; below the lowering threshold (pass − 0.07) it's judged to be someone else and the changed voice is lowered by 20 dB; in between it keeps the previous decision, and after you finish speaking it keeps passing for 0.7 s.
- **Suggested threshold**: your own similarity varies a lot between phones and environments (on some phones your own is only 0.4–0.6). After enrolling, keep the voiceprint gate on and talk normally; once 20 similarities of your own speech are collected, a "Suggested pass threshold" appears under the pass threshold: the low end of those similarities (the 10th percentile) minus 0.05, rounded down to 0.05, in the range 0.25–0.70. Only tapping "Apply" changes it to the suggestion; **it never changes your threshold automatically**; when it's already the suggested value it shows "Applied". The suggestion is only computed from the first 120 similarities after enrolment, so if other people talked a lot during that time it will be low; if it hits the 0.25 floor, your own similarity is low to begin with, and it's best to re-enrol with voice changing on in the environment you normally use. Re-enrolling recomputes the suggestion.
- If your own words are often lowered: check for a suggested threshold and apply it, or lower the pass threshold manually. If other people's voices leak through: raise it.

---

## Importing voices

MicMask **ships without any voice models**. There are four ways to get them:

### 1. Download from a model repository (recommended)

*(Not in the offline build; use method 2 or 3.)* See the previous section. Voices in a repository are already converted into a streaming format suited to real-time inference on a phone; they work right after download and are the fastest.

### 2. Import an RVC .pth directly on the phone (optionally with .index)

For when you only have the `.pth` (and `.index`) files produced by RVC training.

1. Put the `.pth` and its matching `.index` file on the phone.
2. In **Voice → AI Voice** tap "Import model" and **select both the `.pth` and the `.index`** in the file picker (long-press for multi-select).
3. The app builds two real-time voices on the phone, "Standard tier" and "Power saving tier", and converts the `.index` into a compact retrieval index (10k entries kept by default; change it to 30k or all with "Index entry limit" under "Advanced" on the AI page). It usually takes from tens of seconds to a minute or two; don't leave the app meanwhile.

You can also use "Share" or "Open with" on a `.pth` file in QQ / WeChat / a file manager and choose "Import to MicMask" (see [Share and Open with](#share-and-open-with)).

Supported and limitations:

- RVC v1 / v2, 32k / 40k / 48k sample rates are supported; **the model must have pitch (f0)**.
- Models without pitch and unusual structures (such as custom upsampling rates) are reported as unsupported.
- Models trained with Applio can be imported directly, also those with a single speaker. Only the **HiFi-GAN** vocoder works; models trained with MRF HiFi-GAN or RefineGAN are reported as not supported and would have to be trained again with HiFi-GAN.
- If the `.pth` came inside a `.zip`, unpack it first.
- Phones with little memory can import too, because the app keeps the intermediate results in temporary files. If it still says that memory ran out, close other apps and try again.
- Old (non-zip format) `.pth` files must first be re-saved on a PC with a recent PyTorch.
- It works without a `.index`, but "Index ratio" can't be adjusted. When importing a `.index` on its own, its file name must contain the voice name so the app knows which voice it belongs to.

**Add-on files** are imported the same way, with "Import model": the HuBERT / RMVPE base models, the FCPE pitch model (`fcpe_q8.onnx`), the voiceprint model, the Alkove voice-focus files (`.alk`), the voice cloning files, the high-frequency restoration files and the NPU runtime (`qnn-runtime-2.42.0.aar`). **Settings → Model download links** lists the web address of each one to copy into a browser, with the steps to add it. Big files that come in pieces (`….onnx.p000`, `.p001` …) are joined by the app: select all pieces of a file together.

### 3. Import a model zip or ONNX

- **Model zip / streaming .onnx**: streaming models converted on a PC with the project's `tools/convert_rvc.py` (file names like `<voice>_stream_qdq.onnx`, `<voice>_stream_b50_qdq.onnx`), packed into a zip or selected directly. This is the fastest and most recommended format.
- **Compatible ONNX**: RVC ONNX exported by the w-okada voice-changer can also be imported directly; the voice gets a "Compatibility mode" label. It's the original whole-segment model and **much slower than the streaming version**: usable for record-then-play, but for real time only recommended on high-performance phones. Converting it to the streaming version with `convert_rvc.py` is recommended.

- **Starter file** (this build): one zip of about 200 MB with the base models (HuBERT, RMVPE, FCPE) and the real-time kit for cloned voices, so you don't have to collect single files. Its link is on the AI page as long as files are missing, and in **Settings → Model download links**. Download it with a browser, tap "Manual import" and pick the zip as it is. Then add a voice.

### 4. Clone a voice from a recording

Location: **Voice → AI Voice → More → Extract voice**. It makes a voice out of 5 to 10 seconds of speech, without any training. The engine is called MeanVC2 and is experimental.

**Once: add the files.** The [starter file](#3-import-a-model-zip-or-onnx) holds five of them. You need six files, the real-time kit (5 files, 74 MB) and the speaker encoder (`speaker.int8.onnx`, 369 MB). The addresses are in **Settings → Model download links**. On the page "Extract voice" read the notice, tick the box, tap "Agree and choose file" and select all six together. Each file is checked against its official checksum.

**For each voice:**

1. Tap "Record" and speak for 5 to 10 seconds, or tap "Choose audio" for a recording (wav, m4a, mp3 …; only its first minute is used). At least 3 seconds of speech are needed. "Floating recorder" opens a small window over other apps that records the microphone or, from Android 10 on, the sound another app is playing; some apps block this and give silence.
2. "Preview" plays a built-in sample in the new voice.
3. Give it a name and tap "Save as voice". It appears under "Local voices" with the label "MeanVC2". Select it and tap "Start".

| | Cloned voice (MeanVC2) | Trained voice (RVC) |
| --- | --- | --- |
| You need | 5–10 s of speech | a trained model |
| Sounds like the person | less | more |
| Singing | no | yes |
| Latency and load | lower | higher |

- The pitch is matched to the new voice by itself, so leave "Pitch offset" at 0.
- It works live, with push to talk and for record-then-play. File voice conversion still needs an RVC voice.
- For a brighter sound switch on "High-frequency restoration", see [Advanced parameters](#advanced-parameters).
- The speaker encoder is only needed to make voices: "Delete speaker encoder" frees 369 MB, and your saved voices keep working. A cloned voice is only a few KB; share it like any other voice.
- Clone only your own voice, or the voice of someone who agreed to it.

| Method | Speed | Index | Recommendation |
| --- | --- | --- | --- |
| Repository download (online build) | Fastest | Depends on the repository | ★★★ |
| Import .pth (+ .index) on the phone | Fast (quantized on the phone) | Supported | ★★★ |
| Streaming zip / .onnx converted on a PC | Fastest | Depends on whether it was included in the conversion | ★★ |
| Clone from a recording (MeanVC2) | Fast | Not used | ★★ |
| Compatible ONNX (w-okada) | Slow | Not supported | ★ |

> Only import your own voice or models you're authorized to use; see [Disclaimer and model licensing](#disclaimer-and-model-licensing).

---

## Basic voice changer and sound card

### Basic voice changer

Location: bottom bar **Voice** → switch to **Basic Voice** at the top. Low-latency pitch shifting plus voice character effects; no AI model needed, and light on the phone.

- **Voice presets**: Original, Male to female, Cute girl, Mature woman, Female to male, Older man, Monster, Robot, Telephone. This build adds Natural female, Natural male, Child, Elderly, Happy, Sad, Angry, Whisper, Metallic robot and Radio, the characters and places, natural male → female voices (soft, bright, alto, young woman) and seven queens (Queen, Drama, Ice, Royal, Evil, Sweetheart, Husky). The male → female voices move your *average* pitch to a target (about 175–240 Hz) whatever your own is, keep human resonances and add a little breath and melody. Switch between "▦ Grid / ☰ List" display.
- **Profile strength** (this build): Light / Medium / Strong above the profiles applies every built-in voice and anonymity profile more gently or more strongly; the voice in use switches at once. Every profile shows its measured anonymity for the chosen strength: 🛡 1–4, or ○ when a recogniser still names you most of the time.
- **Anonymity profiles** (this build): Light, Balanced, High, Phone line, Flat robot, Deep, Ghost whisper, Maximum, Unlinkable, Irreversible, Anonymous woman, and four warm / cute ones (Cute, Soft & sweet, Warm, Gentle). The shields come from recordings of 26 people: a speaker recogniser (CAM++) had to name the person straight away *and* after an attacker who knew the profile ran its settings backwards; the worse result counts (tools/anoneval, `run.sh presets`). This is no guarantee: words, accent and phrasing still identify you. The AI page has its own profiles that replace your average pitch and melody.
- **Irreversible** (Voiceprint protection, this build): ordinary pitch and resonance changes can be undone by anyone who knows the settings. This control adds what cannot: a secret change of resonances, McAdams warp and pitch at every new sentence (from the phone's secure random generator, never stored), the fine detail above about 1.5 kHz replaced by speech-shaped noise, your long-term average spectrum swapped for a generic one, blurred formant detail and smoothed pitch wobble. About 30 ms more delay.
- **More voiceprint protection** (this build): **Hide your microphone** (a secret random colouring each session buries your device's own frequency response), **Remove background sound** (a noise gate inside the voice engine: steady room sound, fans and traffic go, about 30 ms delay), **Remove breaths and mouth noises** (quiet sounds between words are turned down after 120 ms) and **Normalise articulation** (each vowel's resonances move toward your average). **Settings → Output filter → Remove mains hum** takes out the 50/60 Hz grid hum, which can date and place a recording; the Basic voice changer removes it before its pitch shifter. **Settings → Privacy → Shuffle pause rhythm** makes every pause up to 0.25 s longer or shorter at random (a delay that changes only while you are silent, so words are never cut); on its own it doesn't hide your speaking rhythm, see "Speaking rhythm" below. Basic voices, the sound card and AI voices, adds 0–0.25 s of delay.
- **Hide your mood and rhythm** (Voiceprint protection, this build): **Pitch compression** shrinks every pitch movement toward your average, sudden jumps included (measured on 26 voices at 80 %: range 3.3 → 1.2 semitones, jumps 2.3 → 0.7). **Neutral melody and loudness** replaces your melody with a made-up one. **Shuffle sound timing** makes sounds and pauses randomly longer or shorter (0–0.1 s of delay). **Hide your vocal cords** scrambles the pulse shape, **Artificial silence** puts the same faint noise in every pause, and **Remove "um" and "uh"** mutes long steady fillers (it sometimes hits a real word). For loudness, use **Compression** at 100 %: a 12 dB louder outburst came out about 1 dB louder.
- **Standard s-sounds** (Voiceprint protection, this build): every "s" and "sh" gets the same standard hiss, because where yours has its energy depends on your teeth and tongue. Words stay as clear as before. It takes away one clue only, so use it with an anonymity profile. **Standard consonants** does the same for how hard you say p, t, k and the other voiceless consonants: they all come out about equally strong.
- **Remove room echo** (Voiceprint protection, this build): learns how fast your room falls silent and turns down what is only left over from the sound before, so the room no longer shows where you are. In simulated rooms the tail after a word became 12 to 14 dB quieter; the first 50 ms of echo stay. It needs a few seconds of speech to learn the room.
- **Standard nasality** and **Standard voiced consonants** (Voiceprint protection, this build): the first moves how nasal your vowels sound toward the average of 26 speakers (the differences between them shrank by a quarter to a half), the second makes m, n, l, r, v and z about equally strong for everybody and gives every "z" the same hiss. Words stay about as clear as before. Each takes away one small clue, so use them with an anonymity profile.
- **Standard voice quality** (Voiceprint protection, this build): everybody gets the same vocal cords. The tone and the breath in your voice are made new on your own resonances, and where your voice breaks into creak the last normal pitch goes on. A small speech recogniser misheard 19 % of the words (11 % without), and a speaker recogniser still named 90 % of 26 people, so it needs an anonymity profile as well. Not part of Maximum privacy.
- **Standard starts and ends** (Voiceprint protection, this build): every sound fades in over the same 20 ms, and what trails more than 15 dB below it (creak, breath, a sigh) is faded out, so whether you start words hard or softly and end sentences in creak no longer shows. An "s" or "f" at a word's end is kept; a very quiet final "m" or "n" may be cut short. No extra delay. Not measured against recognisers yet and not part of Maximum privacy.
- **Rebuild the voice** (Voiceprint protection, this build): the voice is made from scratch. Only your pitch, your loudness in coarse steps and the nearest of 256 shared sound shapes get through; breath, vocal cords, room and microphone don't. Measured with 26 people: a recogniser still named 42 % of them, and a small speech recogniser misheard 27 % of the words (10 % without). With **Replace pitch habits** and **Keep natural timbre** at 100 % it named 19 % (guessing: 4 %) at 28 % misheard. Raising or lowering the resonances a lot at the same time costs many more words. It sounds less natural than the other controls. The anonymity profile **Rebuilt voice** combines all this: 🛡🛡🛡 at Light (30 % misheard), 🛡🛡🛡🛡 at Medium and Strong (35 and 42 %), also against someone who knows the settings.
- **Mask redundant voice traits** (Settings → Privacy, this build): one switch that turns up what a new voice colour leaves alone: neutral melody, compression, emotion masking, sound timing, vocal cords, artificial silence, standard s-sounds, consonants (voiced ones too) and nasality, and some vowel normalising. Basic voices, the sound card and AI voices get all of it (on an AI voice it works on what the model made), Speech mode only the compression. Measured on basic voices: a small speech recogniser misheard more than half of the words (11 % without), and a speaker recogniser still named about 60 % of 26 people, so it needs an anonymity profile as well.
- **Push to talk** (Settings → Privacy, or the chip in the floating window, this build): the others hear you only while you hold the button on the Voice page or in the floating window. It closes the microphone before the voice changer, so nothing you said before pressing gets out, even with the delay of the AI voice. The AI keeps running while the button is up, so the first words come through at full speed; this uses some battery. Phrases, sounds and cover recordings still go out. **Hardware button** lets you hold a volume button, or the button of a wired headset, while another app is open; the volume doesn't change. Switch on "MicMask push to talk" in Android's accessibility settings once (if Android calls it a restricted setting: App info of MicMask → three dots → Allow restricted settings). That service sees button presses only, not the screen. Bluetooth headset buttons don't work, and no button works while the screen is off.
- **Bleep out words** (Settings → Privacy, this build): the others hear a beep, or silence, instead of words you choose. A small speech model listens ahead on the phone, so your voice arrives 1.2 s later. Works in Basic and AI mode, on the sound card and for "record first, then play"; Speech mode leaves the words out of the text. File voice conversion uses it too. English only; write other names the way an English speaker would. In our test it caught 21 of 24 chosen words, with about one false beep a minute for 23 words, and now and then it clips a neighbouring word. Don't rely on it for something nobody may hear. Sound that hasn't been checked is never sent: while the model loads or if it fails, the others hear silence.
- **Remove laughs, coughs and sighs** (Settings → Privacy, this build): the others hear silence instead. A small sound recogniser listens ahead and takes out what is loud but isn't speech; same 1.2 s delay as bleeping, and both together don't add up. In a PC test with 46 recordings between spoken sentences it removed 85–97 % of laughs, coughs, sneezes and sighs and 3 % of the speech. The first moment of a laugh right after a word still gets through, and singing without clear words is removed as well.
- **Maximum privacy** (Settings → Privacy, this build): one switch that turns on all of the above, whatever voice you use: Irreversible and Emotion masking at 100 %, a new random variation each session, hidden microphone, background, room echo, breath and hum removal, shuffled pauses and masked redundant traits. With an AI voice it also replaces your pitch habits, and the rest works on what the model made. Your own sliders stay as they are.
- **Find my best mask** (anonymity card on the Basic page, this build): needs the voiceprint model and a "record then play" take of a few sentences. It tries 24 variations of your current voice on the first 20 seconds of that take: average pitch within 5 semitones of yours, resonances, McAdams warp, always with Irreversible on. Each try is scored by the speaker recogniser twice, as it is and after an attacker who knows the settings reversed them, and the worse score counts. The best one is saved and selected as the profile "My best mask". Takes a few minutes; Cancel saves nothing. Listen before you use it: the most anonymous try is not always the most natural one.
- **App lock** (Settings → Privacy, this build): MicMask asks for the phone's own screen lock (PIN, pattern, password or fingerprint) when it opens, and again after more than 30 seconds out of sight. While locked nothing of the app shows, also not to screen readers. Needs a screen lock in the phone's settings. Voice changing that is running goes on; the floating window, the tile and the widget are not locked. **Block screenshots** on its own keeps MicMask out of screenshots, screen recordings and the recent-apps view; the app lock includes it.
- **Accent** (Speech mode settings, this build): shown with every imported English Piper voice (American, British, Scottish, Irish, Northern English), read from its folder name. With two or more accents imported, choose one here: the first voice that has it becomes the default voice.
- **New voice every session** (Speech mode settings, this build): at each start Speech mode secretly picks one of your imported voices for the language, one of its speakers and a speed between 0.9× and 1.1× of yours, so two calls can't be linked by the synthetic voice. With a single one-speaker voice only the speed changes.
- **If voice changing breaks down** (this build): the others hear silence instead of your real voice until you tap Stop, and the phone vibrates. One limit: if Android ends the injection process itself (or Shizuku stops), the real microphone comes back; you then get the alarm "Voice changing stopped unexpectedly".
- **Output filter** (Settings, this build): the last step in every mode. Pick a phone band (300–3400, 300–3000, 250–2600 Hz) or a narrow one (700–1900, 800–1900, 700–1500, 800–1500, 800–1300, 850–1500, 850–1850, 1000–2000, 1000–1800, 1200–1800 Hz), or set the low cut (up to 2000 Hz) and high cut yourself. **Remove everything outside the band** leaves nothing there instead of only making it quieter; about 40 ms more delay. **Add notch** removes a single frequency or a range inside the band completely, for example 1100–1200 Hz out of 1000–1500 Hz: up to four, which you set, change and delete yourself, with or without a band. With a notch, everything outside the band is always removed completely too. The sound fades back in over about 45 Hz on each side; the filter then delays by about 80 ms. **Let F1 / F2 / F3 / F4+ through**: switch off the formants you don't want and they are deleted, peak and all, followed as they move with your voice (not at one fixed frequency). Each formant has a **range**: automatic, or your own in Hz (at least 200 Hz wide). On: only its range goes through, and what lies in no range is deleted. Off: the whole range you set is deleted all the time, as well as the formant itself. At least one formant stays on; about 80 ms more delay, 120 ms with a notch. Ear return, recording preview and record-then-play use the filter too.
- **Output loudness** (Settings, this build): the last step after the output filter, in every mode, also for soundboard sounds and recordings. **Maximum loudness** (−3 to −30 dB): nothing goes out louder than that; louder sound is turned down, quieter sound stays as it is. **Normalizer** (Light, Strong) brings quiet and loud speech to the same level. **Compressor** (30, 60, 100 %) flattens the loud and soft parts. Adds 5 ms of delay. The choices marked 🛡 (−20 dB, Strong, 100 %) hid mood best in our test: together they took a mood detector from 73 % to 43 % right (guessing 14 %), or 67 % if it was trained on sound changed the same way. They do not hide who you are; use an anonymity profile for that.
- **Pitch and volume**: pitch (semitones) and volume gain.
- **Voice character**: body (lows), clarity (mids), brightness (highs), de-muffle (low cut), rasp (exciter), ambience (reverb), noise suppression (noise gate). This build adds the full set of voice character controls described under [Basic voice changer](#basic-voice-changer) above.
- **New profile** (this build): tap **＋ New profile**, give it a name and choose where to start: the current settings, any ready-made voice, or a copy of one of your own profiles. A profile (★) keeps the pitch, volume gain, emotion layers and every slider on the page. After you change something, **Save changes to ★ …** appears and updates it. Long-press a ★ profile to share, rename or delete it; share codes start with `MICMASK-PRESET:` and can be pasted straight into a chat for a friend, who taps "Import". Names that are already taken get (2)(3) added automatically.
- **Create voices & stay anonymous** (this build): a guide page at the top of Basic Voice and in **Settings → Other**. It teaches how to build a voice, how to stay anonymous and still be understood on phone calls, and explains every vocal feature.

These parameters only apply to Basic Voice mode and don't affect the sound card. When the AI Voice page's "Post effect" is set to "Basic Voice", the AI output also gets this page's voice character (not the pitch).

### Virtual sound card in detail

Location: bottom bar **Voice** → **Virtual Sound Card** at the top. **Not available in Normal Mode.** It keeps your own voice and adds studio effects, a mixer and music: good for singing and live streaming. Wear headphones; without them the monitor howls and the microphone picks up the music a second time.

Pick a scene preset first, it sets all effects at once, then adjust what you like. If "Post effect" on the AI Voice page is "Virtual Sound Card", the AI voice goes through the same effects.

**Effect modules.** Each module is a card. Tap its title to open it. The switch turns it on or off and remembers your values, and the small label shows the delay it adds. Double-tap a knob or fader to reset it; every knob has a "?".

| Module | What is in it |
|---|---|
| Cleanup | Noise Reduction (a small neural network that also removes keyboard and street noise, +10 ms), De-hum (50 or 60 Hz), noise gate. "Gate SC HPF" makes the gate ignore hum and wind, "Gate voice thr" opens it only for speech |
| EQ | Low cut, three broad knobs and 15 narrow bands from 25 Hz to 16 kHz |
| Dynamics | Compressor, de-esser for sharp "s" sounds, auto gain that keeps your loudness the same |
| Tone | Exciter, Tube, Dyn bass, sub bass and two effects that overload the sound on purpose |
| Space | Reverb, chorus, echo |
| Output | Output gain, soft clip and the limiter, which is always on |
| Fine tuning | The sub-settings of these effects, such as attack and release times (this build) |

If the phone is too slow for a module, the app skips it so the sound doesn't break up, and the card says so. Switch it off and on again to retry.

**Mixer.** Three channels (Voice, SFX, Backing) go to two outputs: **Send** is what the other side hears, **Monitor** is what you hear on your headphones. "Channel", "To Send" and "To Monitor" choose what the three faders adjust. M mutes a channel, a double tap on a fader sets it to 0 dB. The mixer works with the AI and Basic voice too. The switch on the card opens it as a floating window with three pages: main, backing track and sound effects.

- **Backing**: music under your voice. "Capture playback" takes the sound of other apps, after you agreed to a notice; "Import file" plays songs from your phone, one or several, with repeat. The app delays the music for the other side so that it fits your changed voice. If you still sound early or late, move "Alignment trim".
  - **Capture method**: "scrcpy" lets the music play on as usual but can't capture some apps. "Quve" reaches more apps, with a slight delay on your own speaker. "Auto" takes what worked last time and changes after a failure or 3 seconds of silence. Some apps forbid capturing; then nothing helps.
  - **Keep backing track from being interrupted**: many music apps pause as soon as a call opens the microphone. This stops the call app from asking for sole use of the sound; the setting is put back when you stop.
- **Talk-over ducking**: turns the music down by 3 to 30 dB while you talk.
- **Voice echo**: repeats your voice like in a valley. It is separate from the echo of the effect modules. "Position" decides whether the effects after it change the echo too; with "After mix", music and sound effects echo as well.
- **Quick recording** in the floating window can record your changed voice together with the backing track.

**kX Rack.** Runs the effect plugins of the [kX Project](https://github.com/kxproject/kx-audio-driver), a driver for old Sound Blaster cards. In the kX mixer on a computer choose "Save Settings", copy the .kx file to the phone and import it. "Plugins" lists every plugin with its settings and says whether it runs exactly ("supported"), with small differences ("approximate") or not at all ("skipped"). While the rack is on, it has its own floating window; pin the controls you need most to its home page. "Appearance" changes the look of that window: import skins (.mkxs) or make your own.

**Advanced (JamesDSP).** A second set of effects from the [JamesDSP](https://github.com/james34602/JamesDSPManager) project: reverb with 19 rooms, bass, tube sound, limiter and scripts (Liveprog). The ⋯ menu imports a preset of the JamesDSP app and then lists what could be taken over.

**Presets** save all of this: effects, mixer, kX Rack and JamesDSP. Share one as a file (.mvscp) with its rack and script, or as a share code without them.

---

### A secret voice per contact (this build)

Give everybody you talk to often a voice of their own. Anna always hears the same voice, your landlord always hears another one, and the two voices don't sound like the same person.

1. Open **Basic Voice** and tap **＋ Add contact** under **Contacts**.
2. Type a name. The app never reads your address book. Choose the kind of voice (Woman, Man or Any) and the strength.
3. Tap the name before you call that person, then start voice changing as usual. The name is shown at the top while it runs. The floating window has the names too, so you can switch without opening the app.

Good to know:

- When you add a contact, the app draws a secret number and makes the voice from it. New contacts get a voice that is clearly different from the others.
- If you move a slider or choose another voice, the contact is released and the page says so. Tap the name to get the exact voice back. Before you call somebody else, choose another voice: a voice you only changed a little still resembles the contact's.
- **Nobody** goes back to the profile the voice came from. That one changes from session to session.
- Long-press a name to rename or delete it. A deleted voice can't be brought back, not even with the same name.
- The voice also stays the same with **Maximum privacy** on. Leave the privacy switches as they are, though: turning one on or off changes how you sound to everybody.
- Backups contain the names and the secret numbers. **Erase my voice data** deletes them on this phone.

What it can't do: it keeps people and simple voice recognition from noticing that two of your contacts talk to the same person. Somebody who compares long recordings can still find out from what you say, your habits and your accent.

## Microphone, recordings, covers and rhythm

This chapter describes features of this build only.

### Microphone (before the voice change)

Location: **Settings → Microphone**. Everything here happens before your voice is changed, in every mode: microphone gain, noise gate, lowest and highest frequency, removed frequency ranges, microphone hum (50 / 60 Hz), automatic gain, compressor and limiter. Removing ranges adds about 80 ms in total. The narrower the range, the less accurate AI voices, speech recognition and nearby-voice removal become.

### Different microphone (after the voice change)

Location: **Settings → Different microphone**. Makes the result sound as if it was recorded with other hardware: lowest and highest frequency, a 12-band tone curve, distance from the mouth, background hiss, built-in compression, overload distortion and sample rate.

- **Phone microphone** offers ready-made ones for Samsung, Blackview, Huawei, Tecno, Oppo, Xiaomi and others. Those marked "estimate" are not measured: no public measurements exist for them.
- **Match a recording**: pick speech recorded with the phone you want to imitate, 30 seconds or more, and MicMask copies its tone.
- **Microphone presets** saves both pages as one preset.

This changes how the microphone sounds. It can't change what other apps read about your phone's model.

### Library: your own recordings

Location: **Sounds → Recordings**. Record with your current voice settings (AI, Basic or Speech) or let MicMask read a text, then save it with a name, group and tags. Filter by group, tag, how it was made, voice or language; "Details" shows everything known about a recording, including the voice and its settings, length, loudness and date. Favourites appear first in the quick library, which opens from the Voice page, the floating window and the other modes. Recordings stay on this phone.

### Check before you send (this build)

Before a recording leaves the phone, MicMask can look for things in it that could give you away. Tap **Check before you send** below a finished recording on the voice page or below a converted file. It answers four questions, each with ✓, ⚠ or – (couldn't check, with the reason):

1. **Voice**: does it still sound like you? It is compared with your untouched recording or, if that is gone, with your enrolled voiceprint. This needs the voiceprint model.
2. **Background**: are there sounds that tell where you are, such as trains, sirens or church bells?
3. **Words**: MicMask writes down what is said and marks phone and card numbers, e-mail addresses, streets, the words on your bleep list and names after "my name is". This needs a recognition model for Speech mode.
4. **File**: is there a date in the name or in the file? **Share** sends a new file with a random name.

✓ means that nothing was found, not that nothing is there. Listen to the recording once more yourself.

**During a call**: switch on **Check each sentence first** below "Talk first, send later". When you let go of the button, MicMask comes to the front and checks the sentence; **Send it** plays it into the call, **Don't send** throws it away. You don't have to wait for the check to finish. The sentence is stored nowhere.

**Text of a recording**: open a recording in the library and tap **Show text**. MicMask writes down what is said, with the recognition model and the language of Speech mode. You can copy the text or have it written again. It is kept with the recording and deleted with it. Expect mistakes, above all with names.

Everything runs on the phone and without internet.

### Speak: text to speech in Arabic, English and French

Location: **Sounds → Recordings → Speak**, and in the quick buttons of every mode. Type a text and tap "Speak now" (or the send key of the keyboard) to say it into the call, or "Save to library". It uses the Piper and Kokoro voices of Speech mode; the page "Model download links" lists voices for all three languages. Arabic is normally written without vowel marks, which voices need: MicMask adds them by itself. In a test with six sentences that brought the misread words down from 52 % to 5 %.

**Lebanese in Latin letters** (this build): type as in a chat, for example "kifak, shu 3am ta3mel". MicMask knows about 32,000 Lebanese and Levantine words by their sound, so different spellings of a word lead to the same one, and reads the others letter by letter. "Read as" below the text shows what the Arabic voice will say. The languages can be mixed; "Automatic" finds the language of every sentence. In a test with 511 Lebanese, 400 English and 400 French sentences, more than 99 % of the words got the right language. How natural it sounds was only checked by a computer listener, which knows formal Arabic: listen to it once yourself.

**Fast on slow phones** (this build): the sound is made while you type and sentence by sentence, so the first one is heard as soon as possible. Only phones with very little memory keep one voice loaded instead of three; changing the language takes longer there.

**Talk instead of typing** (this build): tap, talk, and tap "Done talking". What you said is written into the field, on the phone and without internet. During a call the others hear nothing meanwhile. With "Say it at once after talking" the synthetic voice says it without waiting for you. It needs a recognition model: for Arabic choose the language "Arabic" and import the Arabic one from "Model download links". Lebanese dialect is recognised with more mistakes than formal Arabic.

**Your recordings in Speak** (this build):

- One tap plays a recording into the call, beside the text field.
- "Words that play it" in the details of a recording: when you type these words, the recording is played in their place, and the voice reads the rest.
- "Use its sound for Speak" gives the synthetic voice the sound of that recording. It needs the MeanVC2 model and is slower. "Sounds like" switches it off again. Use only voices of people who agreed to it.

### Cover recordings

Location: **Settings → Cover recordings**. A cover is a recording in your current voice that plays when the voice changer is silent: while the AI loads, when it is too slow or fails, or when you tap **Cover now**. Switch on "Use as a cover recording" when you save one, for example "One moment, let me think".

- It starts by itself after the time you set (0.6 s at first), fades in, matches the loudness and background of the live voice, and ends at a natural pause as soon as the voice is back. The same recording never plays twice in a row.
- Your microphone is off while a cover plays. In AI mode, what you said meanwhile (up to 10 s) follows late.
- In Speech mode a cover starts by itself only after an error, because long gaps are normal there; "Cover now" always works.
- Basic voices with random parts sound a little different each time, so a recording can't match them exactly, and a careful listener may notice a repeat.

### Speaking rhythm

Location: **Settings → Speaking rhythm**. Adds random pauses between words and sentences and keeps changing the speed and the length of sounds, because your timing can identify you. Live speech can only be held back: "Longest delay" is the most it may add, and the delay shrinks again whenever you pause.

How well it hides you, measured with 26 people and a program that hears nothing but the rhythm (guessing would be right in 4 % of cases):

| Rhythm change | The program knows your real voice | It knows your changed voice |
|---|---|---|
| off | 73 % | 73 % |
| 25 % | 62 % | 69 % |
| 50 % | 41 % | 64 % |
| 100 % | 28 % | 58 % |

Longest delay was 1.5 seconds. "Shuffle sound timing" and "Shuffle pause rhythm" alone changed almost nothing (71 % and 75 %). "Maximum privacy" doesn't switch Speaking rhythm on, because of the delay.

- **Live speaking speed** (80 to 120 %): makes you sound like a slower or faster speaker at the same pitch, in every mode. Slower adds delay that your pauses make up for. Faster holds the start of a sentence back for up to half a second and then catches up with you; once that head start is used up, you are heard at your own speed until your next pause. Recordings simply get longer or shorter.
- **Automatic breaths**: a soft breath in your pauses, once you have spoken for at least 1.5 seconds. You set how many pauses get one and how loud it is. Each breath is made anew and stops as soon as you go on.

### Talk time

Location: **Settings → Talk time**, off by default. Fills your pauses with a quiet murmur, with your own short recordings ("Can fill pauses"), or both, so that you seem to talk more. The other people hear it too. You set how loud it is, how long a pause must be and when it stops.

### Hide from speech analytics

Location: **Settings → Privacy**. One switch that turns up every protection against programs that judge callers by melody, stress, loudness, breathing, hesitations and rhythm. It can't hide everything: in a test, a detector trained on masked voices still guessed the mood in 45 % of cases (pure luck is 14 %), and your words can still be analysed. Speech mode hides the most.

---

### Two voices on one button

Location: **Settings → Privacy → Button changes the voice**. A short press on a volume button, or on the button of a wired headset, switches between two voices while voice changing runs, also while another app is open. One buzz means voice 1, two buzzes mean voice 2. The volume doesn't change; while voice changing is off, the button works normally.

- The setting only shows up when MicMask runs with Shizuku or root, in Basic or AI mode.
- Choose the button and the two voices. Basic and AI mode each remember their own pair; your own Basic presets are in the list too.
- An AI voice needs a moment to load. The old voice keeps talking until then, and the buzz comes when the others hear the new one.
- Push to talk keeps its own button, so only the free ones are offered.
- Switch on "MicMask push to talk" in Android's accessibility settings once, as for push to talk. Bluetooth headset buttons don't work, and no button works while the screen is off.

### Leave out numbers and addresses

Location: **Speech mode settings**, off by default. The synthetic voice says "number" or "address" instead of phone numbers, card and bank numbers, e-mail and web addresses, in English, French or Arabic. The text on the screen shows the same word, so you see that it works. It also applies to text you type.

- Six or more digits in a row count as a number, spoken digits ("oh six one two…") too. Times, prices, years, dates and small numbers stay.
- Speak a number without long pauses: if you pause, its first digits may be spoken before MicMask can tell that it is a number.
- It can miss one or hide a harmless one, and it can only work with what the recogniser understood. Street addresses and names stay; use "Replace words" for those.

### Translate into another language

Location: **Speech mode settings → Translate into**, off by default. You speak English, French or Arabic, and the others hear another of these three languages from the synthetic voice. Everything runs on the phone, without internet.

You need three things. What is missing is shown below the setting, each with a button:

1. **The translation file** `MicMask-translation-1.zip` (95 MB). Download it with your browser from the page with the app's files and import it as it is with **Import translation file**. Don't unpack it.
2. **A voice for the language the others shall hear.** The page **Model download links** lists voices.
3. **A recognition model that understands your language.** For French and Arabic that is Whisper (tiny or base).

Then speak one sentence and pause. On the screen you see what was understood and, below it, the translation.

What to know:

- **It makes mistakes.** In our test "half past three" became "half past six" in French. Check times, amounts and names on the screen, and don't use it for medical, legal or emergency matters.
- If a sentence can't be translated, nothing is spoken and the screen says why. Your own words are never spoken instead.
- Every sentence arrives later, on older phones clearly later. Short sentences work best.
- Between Arabic and French it translates by way of English, so more gets lost.
- Set **Spoken language** if you only speak one language. That is safer than letting it detect the language.
- Your voice, your accent and your choice of words are hidden, but not what you tell.
- "Leave out numbers and addresses" and your word list also work on the translation.

### Background alarm (this build)

Location: **Settings → Privacy → Background alarm**, off by default. A siren, a train, a dog, a church bell or a call to prayer, music, an aircraft, children, a doorbell, a phone or traffic can tell the others where you are. A small sound recogniser on the phone listens for them in every live mode. You choose which sounds count.

- **Warn me**: the phone vibrates, and the voice page, the floating window and the notification show what was heard and when, for example "Siren heard, 14:02". The others still hear the sound.
- **Mute until it's over**: the others hear silence while the sound is there and a few seconds longer. Your voice is held back by 1.2 s, so that the start of a loud sound usually stays out as well. A quieter sound is noticed only after 1 to 5 s; until then the others hear it. With "Bleep out words" on, the delay stays the same. Sound that hasn't been checked is never sent: while the recogniser loads, if it fails or if the phone is too slow for it, the others hear silence.
- Speech mode sends only text, so there it only warns. With "Talk first, send later", the recorded sentence is searched and muted before it is changed.
- Don't rely on it alone. In a PC test with 8 recorded sounds under a voice it noticed 7 when they were as loud as the voice, 7 when they were 10 dB quieter and 2 when they were 20 dB quieter. Six minutes of plain speech gave no false alarm. Humming, loud laughter or imitating an animal can set it off: 12 of 81 such clips did. Bells, calls to prayer and aircraft weren't tested with real recordings, and heavy rain can be mistaken for traffic.
- It needs extra computing power, so an AI voice may stutter on a slower phone. What was heard is shown on the screen only and never written to the log.

## Quick settings tile and widget

This build. Both start and stop the voice changer without looking for the app.

- **Tile**: pull down the quick settings, tap the pencil (Edit) and drag **MicMask** in. It shows the running mode. On a locked phone it asks you to unlock first.
- **Widget**: long-press the home screen → Widgets → **MicMask**. Blue = off, red = running.

They start the mode you used last. If MicMask was closed, it opens first and then starts. Stopping gives your real voice back to the other app, the same as Stop in the app.

---

## Floating window

Turn on: **Settings → Voice settings → Floating window switch** (the first time you need to grant the "floating window / display over other apps" permission).

- **Tap** the floating ball to expand the control window: switch mode (AI / Basic / Card), pick presets, see performance; **double-tap** to open the app; **long-press** to close the floating window.
- Tap a mode button to start, tap again to stop; drag the ball to snap it to the edge.
- In the control window you can quickly toggle "Monitor" and "Noise reduction" (in AI mode there's also the "Post" button, see [Post effects](#post-effects)), play sound packs and local audio (tap a clip to send it to the mic), and see battery temperature, memory, dropout count and so on. If all sound packs are turned off on the "Sounds" page, the whole "Sound Pack" section of the control window is hidden (no empty space); turning on any pack shows it again.
- Long-press "⤡" at the bottom right of the control window and drag to resize width and height freely; double-tap "⤡" to restore the default size.
- Appearance settings (shown when the floating window switch is on): ball size, ball opacity, control window content scale, control window opacity, "Half-hide at the edge after collapsing" (after 3 seconds without interaction the ball tucks half into the screen edge), and "Reset to defaults" to restore them all.
- In Normal Mode you can also hold to record a sentence in the floating window; release to convert it and play it through the speaker.

---

## File voice conversion, text-to-speech and sound packs

### File voice conversion

Location: "More → File Voice Changing" at the bottom of **Voice → AI Voice**. Converts a whole audio clip at once, based on RVC synthesis, with better quality than real-time voice changing.

1. **Sentence model**: on first use, "Import model from phone" (zip or .onnx / .bin) and then tap "Load model". *(The online build can also "Download sentence model online", about 75 MB, synthesizer + retrieval index.)* Once loaded it stays in memory; tap again to free the memory.
2. **Input**: "Choose audio" (wav / mp3 / m4a / flac / ogg) or "Record" directly; "Floating recorder" records over other apps, from the microphone or from what another app is playing. You can also share audio from QQ / WeChat / a file manager to "Import to MicMask" and choose "File Voice Changing". Recorded and imported audio is kept in "Recording history". QQ / WeChat SILK voice files are detected and you're asked to transcode them first.
3. **Parameters**: pitch shift (male to female usually +8 to +12), voice retrieval (closer to the target voice, a bit slower), retrieval mix ratio, unvoiced protection (default 0.33). "Advanced parameters" has speaker ID, splice overlap and inference threads; leave them at their defaults if you're unsure.
4. Tap "Start conversion". Long audio is split automatically at the quietest points; the notification shows progress, and you can "Cancel conversion" at any time.
5. **Result**: preview, export (saved to "Music/MicMask", as WAV or M4A), add to a sound pack, set as pending to send, send to mic. Recent results are kept in "Past results".

When you no longer need file conversion, "Delete sentence model" frees the space; the feature / pitch models shared with real-time voice changing are kept.

### Text-to-speech

Location: "More → Text to Speech". Type text to synthesize speech, based on GPT-SoVITS, computed entirely on the phone; each sentence takes tens of seconds.

- On first use, import the synthesis models from the phone. *(The online build can also download them from a repository, fetching only the missing files.)*
- **Chinese only**; English and digits are ignored.
- You can choose a "Tone" (each tone comes with a reference recording whose rise and fall and rhythm it imitates) and a "Speed"; the advanced parameters are sampling temperature, Top-K, Top-P and repetition penalty, and the defaults are the most stable.
- Results can be previewed and sent to the mic; ones you use go into "Frequent phrases", and rarely used ones are cleaned up automatically.

### Sound packs and local audio

Location: bottom bar **Sounds**.

- **Sound Pack**: 21 built-in preset sound effects (CC0 licensed). "Add sounds" accepts common audio such as mp3, m4a, wav, ogg and flac, into a group of your choice; "Import sound pack" imports a `.mim3` someone shared (you can also share a `.mim3` straight to "Import to MicMask"); "Create Sound Pack" packs audio on the phone into a `.mim3` (saved to `Download/MicMask/<group name>.mim3`); "Export" on the right of each group title packs it for sharing, and "Rename" changes its name.
- **Phrases** (this build): 68 ready-made English sentences and short paragraphs, sorted by situation (Greetings, Yes and no, Call quality, Questions, Privacy, Help, Goodbye, Longer texts) and read by a synthetic woman's or man's voice. Choose the voice once; after that each phrase is one tap here or in the floating window, where every group has its own row (hide the ones you don't need with the switch beside the group). Nothing of your voice is in them. Add your own recordings to a group with "Add sounds".
- **Expressions** (this build): 128 sounds people make without words, from coughing, clearing the throat, sniffling and sighing to laughing, crying and yawning, by women and by men, in 11 groups (Breathing; Throat and nose; Laughing; Crying and pain; Surprise and fear; Joy; Disgust and anger; Thinking and answering; Mouth sounds; Effort, shouting, humming; Imitations and vocal tricks such as a dog, a rooster, yodelling, throat singing and beatboxing). Tap a card to preview it, "Send to mic" to send it; in the floating window one tap sends it, a star puts it at the top, and the switch beside a group hides the group there. Most have two or three recordings per voice, and every tap takes another one. Almost half are recordings of real people, the rest are made by computer.
  - **Through my voice changer** (on): the recording takes the place of your microphone for a moment and goes through the Basic or AI voice changer with your settings, about as loud as you talk, so it comes out in the voice the others know. Choose "Woman" or "Man" by which is closer to your **real** voice. In AI mode, 55 sounds that the AI can't do (sniffing, a kiss, a snore, a scream) skip it: MicMask takes the woman's or man's recording, whichever is closer to the AI voice, and moves it to that voice's pitch and tone. With "talk first, send later" MicMask does the same before the sentence is sent.
  - A **cloned** voice can only speak and would turn a laugh or a cough into babble. It takes only the 24 spoken ones ("oh no", "oops", "hmm"); everything else is moved to its pitch and tone in the same way. A trained voice takes 73 of the 128.
  - Off: the others hear the recording itself, so choose the one that fits the voice you use. The same happens in Speech mode, while your microphone is off, and in AI mode with voice focus or the voiceprint gate.
  - Where the recordings come from: [EmoGator](https://github.com/fredbuhl/EmoGator) by Fred W. Buhl (Apache 2.0); [FSD50K](https://zenodo.org/records/4060432), sounds from Freesound (CC0, and [CC BY 3.0](https://creativecommons.org/licenses/by/3.0/) by AderuMoro, andrutzab, balloonhead, Ch0cchi, digifishmusic, Eelke, jorickhoofd, kleine_blume, LiamG_SFX, LittleRainySeasons, monkslut, njazzz, Otakua, silversatyr, unfa, ZyryTSounds, Bram, VocalPercussion); more [sounds from Freesound](https://huggingface.co/datasets/benjamin-paine/freesound-laion-640k) (CC0, CC BY 3.0 by DWOBoyle, vikuserro, xpoki, and [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/) by Benboncan, drotzruhn); the animals from the [Vocal Imitation Set](https://zenodo.org/records/1340763) by Bongjun Kim and Bryan Pardo (CC BY 4.0); computer-made: LAION's [Vocal Burst DB](https://huggingface.co/datasets/laion/vocal-burst-db) and [Synthetic Vocal Bursts](https://huggingface.co/datasets/laion/synthetic-vocal-bursts-voice-acting) ([CC BY 4.0](https://creativecommons.org/licenses/by/4.0/)). All were cut, cleaned of rumble and adjusted in loudness; the full list is in the repository's NOTICE.md.
- **Only phrases and sounds (microphone off)** (this build): the others hear what you tap and nothing else. It is on by itself when a phrase opens the microphone channel, can be switched in the floating window during a call, and ends when you stop.
- **Local Audio**: import music or recordings from the phone; you can also "Share" audio from WeChat / QQ / a file manager to "Import to MicMask" and choose "Import local audio" (it's copied into the app's private folder first, named after the original file). While one plays, the floating window shows a progress bar with the time next to "Stop sound"; drag it to jump.
- **Repository sounds**: sound effects listed in model repository manifests, downloadable directly. *(Not in the offline build.)*
- Tap a card to preview (speaker); tap "Send to mic" to play it to the other side. Sending to mic is mixed after the voice changing; when voice changing isn't running, the mic channel is opened automatically in sound card mode. You can adjust the volume (0–150% in steps of 1%, shared by sound packs and local audio; tap the percentage to type a number) and "Loop when sending to mic"; "Stop all" stops everything at once. A new volume applies at once, and stopping the voice changer also stops the sound.
- Long-press a clip to multi-select, then delete, rename or move to another group.
- "Play aloud while sending to mic" (one switch for sound packs and local audio, like "Loop when sending to mic"): while sending to the other side, also plays a copy locally at media volume (speaker or current headphones). **The live monitor only has your voice, not sound effects**; turn this on to hear the effects you send on the phone; it plays aloud even with the monitor on. Playing aloud may be picked up by the mic; headphones recommended.

> In Normal Mode there's no microphone injection; sound effects play through the speaker.

---

## Share and Open with

Use "Share" or "Open with" on a file in QQ / WeChat / a file manager; MicMask has a single entry: **Import to MicMask**. The app routes by file type automatically:

| File | Goes to |
| --- | --- |
| `.mim3` sound pack | Import sound pack, opens the "Sounds" page |
| Model files (`.zip` / `.pth` / `.onnx` / `.index` / `.bin`) | Import voice (same as "Import model") |
| Regular audio (mp3 / wav / m4a / ogg / flac etc.) | A dialog to choose: **File Voice Changing** (one clip at a time; with several, the first is opened), **Import local audio** (multi-select, imported into "Sounds → Local Audio") or **Add to Sound Pack** (added to the "My sounds" group) |
| Anything else | Reports that it can't be recognized |

> The system can't decode QQ / WeChat SILK voice files; choosing "File Voice Changing" or "Import local audio" asks you to convert them to mp3 / wav first.

---

## Link

*(Not in the offline build: Link sends audio over the network, so the page, remote connection and the performance overlay are removed. This section describes the online build.)*

Location: bottom bar **Link**. Sends audio between a phone and a PC (MicMask for PC or the MicYou PC client), or between two phones. From top to bottom the page has: **Send**, **Receive**, Advanced (including "Change voice for others"), and remote connection.

> Since 2.1.1-alpha.25 the Link page is back to two cards, "Send" and "Receive", and **both can be on at once** (the "pick one of four modes" of alpha.19–24 is gone). Old settings are converted automatically on upgrade: send changed voice → Send; receive and inject → Receive; ask the other side to change my voice → Send + Receive; change voice for others → only "Change voice for others" under Advanced.

### Send, Receive, Convert for peer

- **Send**: tap a device in the Send card (or scan a QR code / type an address) to start sending. **What gets sent is chosen automatically**:
  1. While Receive is injecting → send the **real microphone** (taken through the injection service; received sound is never sent back, so no loop forms);
  2. otherwise, if this phone is changing its voice → send the **changed voice** (the other side hears the result);
  3. neither → the app records the **raw microphone** itself.
- **Receive**: turn on the switch and this phone starts listening; the card shows the pairing code, a QR code and this phone's address. Received sound **replaces the microphone for this phone's target apps** (needs Shizuku / ROOT / system permission mode; Normal Mode can only play it aloud). While this phone is changing its own voice, received sound is played aloud instead, and goes back to injection once local voice changing stops.
- **Change voice for others** (under "Advanced"): this phone acts as an inference node; when a connected device (another phone or a PC) asks, it changes that device's voice with this phone's current voice and sends it back on the same connection. **It only changes the other side's voice and never injects the other side's sound into this phone**; to inject received sound on this phone, turn on "Receive" separately. Running it together with local voice changing competes for compute; the page warns about this but doesn't prevent it.
- **Ask the other side to change my voice** (under "Advanced", on by default): while this phone's "Receive" is on, connecting to a device with "Change voice for others" on automatically asks it to change your voice: this phone sends your real voice, the other side changes it and sends it back, and this phone injects it into the target app. If the other side turns off "Change voice for others", is busy or inference fails, it falls back to plain sending and says so on the Send card. Turn it off if you don't want it.

**How to connect (general)**: put both devices on the same Wi-Fi (5 GHz recommended) or have one open a hotspot. The device being connected to turns on "Receive" (or "Change voice for others"), and the page shows a QR code and pairing code; the connecting device taps it in the Send card's device list (entering the pairing code if asked) or taps "Scan". Devices you've connected to once are remembered and reconnect automatically next time the app opens ("Receive" is also restored automatically). When not on the same network, use [Remote connection](#remote-connection-collapsed-by-default) below.

**USB to a PC**: with adb installed on the PC and USB debugging on the phone, click "USB one-click connect" in MicMask for PC (or keep "USB auto-connect" on; you can also run `adb reverse tcp:47310 tcp:47310` yourself). Then type **127.0.0.1** in the phone's "Send" (with the pairing code shown on the PC). Over USB there's only this one connection, and **both directions use it**:

- Phone → PC: the phone's "Send" connects to 127.0.0.1, that's all.
- PC → phone: the USB mapping takes the phone's receive port 47310, so the phone's "Receive" no longer listens itself, and the card shows "The USB mapping is using port 47310: connect to 127.0.0.1 in Send…". Keep the phone's "Receive" on and "Send" connected to 127.0.0.1, then send to this phone from the PC app; the PC's sound comes back to the phone on the same connection and is injected (as with "send and receive at once", the phone's Send then takes the real mic, so there's no loop).
- After unplugging the USB cable, the phone's "Receive" goes back to normal listening within a few seconds, and Wi-Fi connections keep working.

> This is why in earlier versions the phone's "Receive" kept saying "port 47310 is in use" and retried every 5 seconds while USB was connected. When the port really is taken by another program, automatic retries slow down gradually (5, 10, 30, 60 seconds) and stop after 10 tries; turn "Receive" off and on again to retry.

### What the monitor plays

The Link monitor (Advanced → Link monitor) plays **the sound that finally goes into the target app**; wear headphones:

- **While receiving and injecting**: plays the received and injected sound. For example, when a voice changer on the PC processes the sound and sends it back to the phone, the monitor plays the PC's changed voice, not the phone's own.
- **Sending only, with this phone changing its voice**: plays this phone's changed voice (the injection service's monitor).
- **Sending only, with this phone not changing its voice**: asks the other side to send back what it receives (low bit rate); if the other side is an older version or doesn't send it back, the local raw voice can be played (marked "raw").
- **While asking the other side to change your voice**: plays the changed voice the other side sends back.

If the monitor is too quiet, set **Monitor volume** under "Link monitor" to +6 / +12 / +18 dB (soft-limited automatically after amplification). It only changes the monitor you hear, not the sound going into the target app or to the other side. If the other side is loud but you hear it quietly, export the log and look at "level" in the "Link: receive ←" lines: speech below −30 dBFS means the sound the other side sends is itself quiet, so check the volume of the other side's software output or capture device.

### 8 setups (two devices, which one has the mic)

First decide **who's talking (which device has the microphone)**, **who changes the voice**, and **which app on which device the sound should end up in**, then set it up as in the table. "Inject" always needs that phone to have Shizuku / ROOT / system permission mode (or the MicMask module).

| # | Two devices | Mic on | Who changes the voice | A setup | B setup | Sound ends up in |
| --- | --- | --- | --- | --- | --- | --- |
| 1 | Phone A → Phone B | A | A (MicMask) | Start voice changing on the Voice tab; Link "Send" tap B | "Receive" | B's target app |
| 2 | Phone A ↔ Phone B | B | A (MicMask) | Advanced "Change voice for others" | "Receive" + "Send" tap A (asks the other side automatically) | B's target app |
| 3 | Phone A → PC B | Phone | Phone (MicMask) | Start voice changing; "Send" tap the PC | PC app "Receive", "Play to" CABLE Input | The PC software that uses "CABLE Output" as its mic |
| 4 | Phone A ↔ PC B | PC | Phone (MicMask) | Advanced "Change voice for others" | PC app "Ask the phone to change my voice" + connect to the phone; "Receive" plays to CABLE Input | The PC software using "CABLE Output" |
| 5 | PC A → Phone B | PC | Voice changer on the PC (RVC etc.) | PC app "Send", "Input channel" = the voice changer's output | "Receive" | Phone B's target app |
| 6 | PC A ↔ Phone B | Phone | Voice changer on the PC | PC app "Receive" (play to = software input) + "Send" (input channel = software output) | "Send" tap the PC + "Receive" | Phone B's target app |
| 7 | PC A → PC B | A | Software on A (optional) | PC app "Send", input channel = mic or software output | PC app "Receive", play to CABLE Input | The software on B using "CABLE Output" |
| 8 | PC A ↔ PC B | B | Software on A | PC app "Receive" (play to = software input) + "Send" (input channel = software output) to B | PC app "Send" to A + "Receive" playing to CABLE Input | The software on B using "CABLE Output" |

One by one:

1. **Phone A → Phone B, A talks, A changes the voice, B injects**: A starts voice changing on the Voice tab and taps B in Link "Send"; B turns on "Receive". A sends the changed voice and B feeds it into its own WeChat / QQ / game / recorder. Monitor: A listens to its own changed voice; B doesn't need a monitor (it's not B's voice).
2. **Phone A ↔ Phone B, B talks, A changes B's voice, B injects** (when B is too slow): A turns on "Change voice for others" under "Advanced" (A has a voice selected and can run AI Voice); B turns on "Receive", then taps A in "Send". With B's "Ask the other side to change my voice" on, B asks A automatically: B sends the real voice → A changes it → sent back to B → B injects it into the target app. B's monitor plays the changed voice A sends back. A only changes the voice and never injects B's sound into A itself.
3. **Phone A → PC B, the phone talks and changes the voice** (the phone as the PC's voice-changing mic): the phone starts voice changing and taps the PC in "Send"; the PC app turns on "Receive" with "Play to" set to **CABLE Input** (VB-CABLE, installable in one click in the PC app). Chat / game / recording software on the PC selects **CABLE Output** as its microphone.
4. **Phone A ↔ PC B, the PC talks, the phone changes the PC's voice**: the phone turns on "Change voice for others" under "Advanced"; the PC app turns on "**Ask the phone to change my voice**", sets "Input channel" to the PC microphone and connects to the phone (the phone must have "Change voice for others" on; it's labelled "can change voice for others" in the list). The PC sends the real voice → the phone changes it → sent back to the PC and played to the "Play to" device (choose CABLE Input), and the PC software's mic is set to CABLE Output. The PC's monitor plays the changed voice the phone sends back.
5. **PC A → Phone B, the PC talks, a voice changer on the PC changes the voice, the phone injects**: MicMask for PC **doesn't change voices itself**; that's left to software you install such as RVC or w-okada. Set the software's input to the PC mic and its output to a virtual cable (or any speaker); in the PC app's "Send", set "Input channel" to that virtual cable (or "App: software name" to capture by process). The phone turns on "Receive" and the sound is injected into the phone's target app (needs Shizuku / ROOT / system permission / module). Good for cases like the vivo / iQOO system recorder where the system mutes the phone when it opens the mic; the phone should **not** turn on "Send" in this case (that would use the phone's mic).
6. **PC A ↔ Phone B, the phone talks, a voice changer on the PC changes the voice, the phone injects** (the two-way setup from alpha.17): the phone turns on "Receive" and then taps the PC in "Send" (the phone sends the real mic). The PC app turns on both "Receive" and "Send", wired (patched) like this: **PC app "Play to" = the voice changer's input** (for example play to CABLE Input, with the software's input set to CABLE Output), and **the voice changer's output = PC app "Input channel"** (another virtual cable, or "App: software name"). Phone's real voice → changed by the PC software → sent back to the phone → the phone injects it into the target app. The phone's monitor plays the PC's changed voice. The phone itself should **not** start voice changing (otherwise received sound is played aloud instead). The PC app's "audio device reference diagram" helps you check how to wire these two cables.
7. **PC A → PC B, A talks**: both have MicMask for PC. A "Send" connects to B with "Input channel" set to the mic (or the output of a voice changer on A); B "Receive" plays to CABLE Input, and software on B uses CABLE Output as its mic. The PC apps only bridge; processing is left to your own software.
8. **PC A ↔ PC B, B talks, software on A processes it**: B "Send" connects to A (input channel = B's mic) while B "Receive" plays to CABLE Input; A "Receive" plays to the voice changer's input, and A "Send" connects to B with input channel = the voice changer's output. Software on B uses CABLE Output as its mic.

> Tip: with send and receive both on and the other side using a speaker, the other side may hear echo; wear headphones. A phone sending and receiving at once opens its own mic, and some apps may be muted by the system (see the vivo / iQOO section below).

### Advanced (collapsed by default)

Tap "Advanced ▾"; the items are, in order:

1. **Auto-connect** (on by default): when the app opens, restores receiving and connects to paired devices, and reconnects automatically after a disconnect. After you tap "Stop sending" manually it no longer sends automatically until you connect manually again.
2. **Device name**: the name others see when searching the LAN and connecting.
3. **Transport protocol**: MicMask's own (encrypted, recommended) or MicYou-compatible (plain text, PCM only). Can't be changed while sending or receiving.
4. **Codec preference**: Opus (saves data, resists packet loss) or PCM (USB / direct hotspot). The receiver's preference wins: when this phone receives, the other side sends in the codec set here; when this phone sends, it uses the receiver's setting, not this one. When a phone sends to the PC app, the PC app's "Receive codec (phone → PC)" is used (default Opus); to use PCM change it in the PC app (turn off receiving there first). See the actual codec in the send status line and in the log line "Link: send codec → … using X per the receiver's preference".
5. **Link monitor**: see "What the monitor plays" above; wear headphones.
6. **Performance overlay**: a small capsule at the top of the screen showing end-to-end latency, jitter / buffer, packet loss, bit rate, the other side's inference time and CPU; tap to switch between full / compact, long-press to drag. The first time, allow "display over other apps".
7. **No encryption inside tunnels**: only applies to connections through VPN tunnels such as Tailscale / WireGuard / ZeroTier / EasyTier, and only when both sides turn it on; LAN and direct internet connections are always encrypted.
8. **Change voice for others** (MicMask protocol only): see above. When on, three pre-processing options appear below: denoise the other side's voice, skip inference while the other side is silent, and use the other side's voiceprint to filter out other people.
9. **Ask the other side to change my voice** (MicMask protocol only, on by default): see above.

At the end is "Instructions", covering connecting to a PC, USB and connecting across networks.

### Remote connection (collapsed by default)

At the bottom of the Link page. For when the two devices aren't on the same network: turn it on, download the plugin as prompted, sign in to the same Tailscale account, then choose the other device from the list. The node runs in the app process; remote connections drop when the system freezes or closes the app. With EasyTier, ZeroTier or WireGuard networks, just type the other device's address marked VPN; since PC app 0.1.0-alpha.6 these virtual adapters are also recognized by their display name ("No encryption inside tunnels" then applies).

### vivo and iQOO system recorder

On some vivo / iQOO phones, whenever MicMask is using the phone's microphone the system mutes the system recorder, and no recording method can lift it; the status line suggests using Link. In that case follow [setup 5](#8-setups-two-devices-which-one-has-the-mic): change the voice with a voice changer on a PC, send it to the phone with MicMask for PC, and turn on only "Receive" on the phone, not "Send" (when the phone doesn't open its own mic, the system recorder records normally). *(The offline build has no Link, so this workaround isn't available there.)*

---

## Using it in QQ / WeChat / games

Using Shizuku mode as the example:

1. Make sure Shizuku is running and MicMask's run mode is "Shizuku Mode" and shows "Authorized" (or use ROOT mode / system permission mode).
2. Keep the scope at "Auto-detect", or choose "Manual" and tick QQ / WeChat / the game under "Target Apps".
3. Select a voice in MicMask and tap "Start". Turning on the floating window too is recommended, so you can switch and stop from inside other apps.
4. Switch to QQ / WeChat / the game and start a voice call, send a voice message or open in-game voice chat as usual. The other side hears the changed voice.
5. To hear your own changed voice, put on headphones and turn on "Live Monitor".
6. When you're done, tap "Stop" in the floating window or the app. If an app has no sound after stopping, see [Troubleshooting](#troubleshooting).

Tips:

- If latency feels high in games or calls, try the "Standard 0.3s" tier in the AI advanced parameters (if the phone can handle it).
- If the other side says you're quiet or distorted, adjust "Volume gain".
- If the sound is muffled, try turning off "Noise Reduction mode" in Settings → Voice settings (uses the raw microphone instead).

In Normal Mode: hold "Hold to record a sentence" to record and release to convert it and play it through the speaker; you need to hold the phone near the other device or use speakerphone in a call. The other side also hears your real voice, so the effect is limited.

---

## Reading the performance status line

While AI real-time voice changing runs, the top card shows a one-line performance summary, for example:

```text
Latency ~516 ms · real-time factor 0.55
```

| Field | Meaning |
| --- | --- |
| Latency ~ | Approximate time from speaking to the sound being handed to the system mixer = **block length + block ready to push + output buffer** (all three are in the expanded details). In 2.1.2-alpha.6 and earlier, after the mic opened "pending to mixer" was used instead of the output buffer, so block length and processing time were counted twice and the display was several hundred ms too high until a voice hot-switch; the actual audio latency wasn't affected. Doesn't include the other app's (QQ / WeChat etc.) own processing and network time |
| Real-time factor | **Stage load ÷ block length**, i.e. the "×block" in the details. **Close to 1 means dropouts**; above 0.9 a ⚠ appears at the end of the line |

In the example: block 300 ms + block ready to push 96 ms + output buffer 120 ms ≈ 516 ms; stage load 166 ms ÷ 300 ms ≈ 0.55.

Tap the status line to expand the details:

- **Pending to mixer X ms · stage load Y ms (R×block)**: pending = sound already inferred and waiting in the output buffer for the system mixer to take it (computed from this capture's and the mixer's sample progress); stage load = the time of the slower of feature extraction and voice synthesis (the sum of both when serial); R = stage load ÷ block length. When an older service doesn't report pending, this line shows "stage load X ms · block Y ms".
- **Features X / Y ms (median/p95)**: time for HuBERT feature extraction + pitch extraction (including the index). With FCPE as the pitch algorithm this is usually noticeably smaller.
- **Synthesis X / Y ms (median/p95)**: time of the voice synthesizer.
- **Block ready to push X / Y ms (median/p95) · block Z ms**: time from a block of recording being complete to inference finishing and the result entering the output queue (formerly "end to end").
- **Over budget / dropped blocks / silent blocks**: the number of blocks whose inference exceeded the block length, blocks discarded, and blocks skipped for being below the silence gate. Under build-27 scheduling, when processing can't keep up the block is dropped and silence filled in (alpha.27 behaviour); under PR #3 scheduling, "Input backlog handling" applies: when the backlog exceeds the limit, pauses between sentences are compressed first, and only if it's still over is the oldest speech segment dropped (with a very short fade-out / fade-in at the seam); dropped speech segments count as dropped blocks: it sounds like occasionally losing half a word, rather than drifting further and further behind and finally swallowing a random stretch. Frequent dropped blocks mean the phone can't handle it at that moment; switch to the power-saving tier or let the phone cool down.
- **Output buffer / dropouts / mic level / targets recording**: output queue length, number of dropouts, microphone level, and the number of target apps currently recording.
- **Input queue / overwritten this session**: how much recording inference hasn't taken yet, and the total length overwritten by new recording when inference couldn't keep up (only shown with supporting service versions).

Pending time only goes up to the system mixer; when the target app (QQ / WeChat etc.) actually receives the sound has to be measured separately with recordings on both ends.

When you're not talking it shows "Waiting for speech… · block X ms".

How to read it:

- "Real-time factor" (i.e. "×block") stays above 0.9 and dropouts keep increasing → switch to the Power saving 0.5s tier, close background apps or cool the phone down; on Dimensity phones, stop voice changing and run the "Benchmark" once.
- The "over budget" warning only appears when a single feature or synthesis stage exceeds the block length, or block ready to push exceeds twice the block length; at most once every 5 seconds.

### The Phone tab (this build)

Location: bottom bar **Phone**. It only reads values: nothing is stored or sent.

- **Phone specs**: model, Android version, chip, processor cores with their top speeds, graphics chip, AI chip, memory and storage.
- **In use now**: updated every few seconds while the tab is open. Load of the processor, the graphics chip and the memory, MicMask's own share, temperature, and the delay of the running AI voice. The load of the whole processor can only be read while the voice changer runs. The graphics load can be read on many Snapdragon, MediaTek and Exynos phones; others show "Unavailable". No phone shows the load of its AI chip, so the tab only says whether MicMask uses it.
- **All processes** (under "In use now"): every program running on the phone with its share of the processor and its memory, updated every 3 seconds. Filter by apps, system or MicMask, and sort by CPU or memory. Under MicMask you also see each part of the AI: understanding the speech, the pitch, making the voice. Android shows an app only its own processes, so the full list needs MicMask's voice process: tap "Show all processes" to start it through Shizuku or ROOT (no voice is changed by that). In system permission mode only MicMask's own processes can be shown. The page only looks: it can't close programs, and nothing is stored or sent.
- **Who does what**: which processor does which job, with the switches described under [AI real-time voice changing](#ai-real-time-voice-changing).
- **How fast it can be**: the benchmark. Import the AI models and a voice first. Afterwards it lists, for pieces of 0.15 to 0.5 seconds, how much of the time the phone is busy and how far the voice lags behind you. Up to 80% runs smoothly, up to 100% is tight, above that the sound breaks up. The first lines say it in words, separately for trained (RVC) and for cloned voices: smooth, only just, or too heavy for this phone, and what to do then. Below are the times of each processor. The figures come from one voice in a short test, so a hot phone or a game in the foreground will be slower; the app you talk in adds its own delay.
- **Settings for this phone** (under "How fast it can be"): what is set now → what the test suggests, for the speed, the threads, the pitch method, each processor and the refinement steps. "Set up automatically" (on by default) uses the result at once and changes to the lighter pitch method FCPE if the phone can't keep up during a call; it tells you when it does. Switch it off to only get suggestions: "Apply the suggestion" takes them over, "Set everything yourself" opens every single setting. They are the same settings as under AI Voice → Advanced.

### Test everything (this build)

Location: bottom bar **Phone** → **Test everything**. The page leads you through nine checks and says after each one whether it works on this phone. It takes about 10 minutes. You can stop, skip a step and go on another day; the results stay.

Before you start: put on headphones, sit in a quiet room and end all calls. A step stops the voice changer for a while, so an app that records during that time gets your real voice. If a call is running, or an app is recording through MicMask, the step doesn't start.

1. **Preparation**: microphone permission, run mode, Mute, battery whitelist and free memory.
2. **Sound into other apps**: plays a test tone and checks that apps receive it.
3. **Basic Voice**: you read a sentence twice, first in your normal voice, then changed. MicMask picks a protected voice that is clearly higher or lower than yours, records what an app hears and checks loudness, dropouts, pitch and, if the voiceprint model is there, how recognisable you still are. Then it plays the recording and asks whether it sounded like you.
4. **AI Voice**: the same with the voice you use. It also checks whether the phone keeps up. Only if a voice is installed.
5. **Virtual Sound Card**: the same with your sound card settings.
6. **Speech**: did the phone understand the sentence, and did the synthetic voice come in time? Only if a recognition model and a voice are installed.
7. **Expressions and sounds**: plays an expression and checks that apps hear it.
8. **Mute and Stop**: apps must hear nothing while Mute is on, and the microphone must be free after Stop.
9. **A real call**: make a test call or send a voice message in the app you normally use, then answer three questions. Only this step shows what really arrives at the other end.

✓ means it works, ⚠ it works but something could be better, ✗ it doesn't work, – the step was skipped. If something is wrong, one line says what to try.

If step 3 says **Apps still seem to hear your real voice**, don't rely on the voice changer until the step passes.

**What the test can't do**: in system permission mode, with the cable and with the MicMask module, the phone can't listen to itself, and Normal mode has no voice changing during calls. There these steps are skipped; use step 9.

**Your settings** come back after every step. If the voice changer was running, it starts again, and the phone is on Mute until it runs.

**The report** at the bottom of the page holds the app version, the Android version, the phone model, the processor, the result and numbers of each step and the kinds of errors. It holds no recordings, nothing you said, no names and no file names. It is in English. Nothing is sent by itself: tap "Copy the report" or "Share the report" and choose who gets it. The recordings of the test are only kept in memory and are gone when you start the next step or leave the page.

### Latency too high? (one-tap self-check)

AI voice changing runs entirely on the phone (nothing goes to the cloud) and is very demanding, so a flagship phone is recommended. For demanding scenarios such as big games, the online build suggests using [Link](#link) to hand voice changing to a PC or another phone, with this phone only sending and receiving sound.

Tap "Latency too high?" on the right of the status line to list common factors and check this phone: chip, temperature, battery and power saving, memory, CPU, run state (tier / block length / backend / real-time factor), output device, and a latency comparison "inside MicMask / after switching to another app". Each item is marked "Normal / Warning / Major impact", followed by de-duplicated suggestions; those that can be fixed with one tap have buttons (change tier, set the vocoder to Auto, battery optimization, power-saving settings, open Link).

- **Low real-time factor (< 0.7) but high latency**: there's enough compute; the latency comes from block length and buffering, so switch to a faster tier.
- **Real-time factor near or above 1, or recently dropped blocks**: the phone is at its limit and a faster tier won't help; cool it down, turn off power saving, charge it, clear background apps, use a lighter voice, or use Link.
- **Throttled while a certain app records**: each time a target app stops recording, MicMask records that stretch's dropped blocks and big-core frequency. If an app (for example Kuaishou's hold-to-talk in private messages) drops ≥ 20% of blocks while recording and the big-core frequency is below half of its peak, the status line says "X is throttled while recording" and the self-check's first suggestion says so too: the system has limited the CPU frequency for that app (common with per-app power policies such as HyperOS), and when voice changing can't keep up it swallows every other word. Suggested: set the scheduling mode under AI → Advanced → Experimental → Scheduling diagnostics to "Auto" and input backlog handling to "3 blocks" (one tap in the self-check), turn on performance mode in system settings, and hold for 1–2 seconds more after you finish speaking before releasing. Once that app records a normal stretch, the hint disappears automatically.
- **Phone overheating and throttling**: when the system thermal state is "moderate" or higher, the thermal headroom is near its limit, or the CPU is very hot during voice changing (about 95 °C or more), the first suggestion says "Phone is hot and throttling": cool it down first (take off the case, don't play while charging), close unused background apps, then check latency again.
- **Chip**: measured on Snapdragon 8 Gen 3 and above, and on Dimensity 9400 and above with the NPU on, the status line latency can stay under 1000 ms (about 610–690 ms). Lower-tier Snapdragon, Dimensity and other chips may be higher. On a Dimensity phone, try the NPU under "Advanced → Inference backend" first; the most effective fix is a more powerful phone.
- **NPU vocoder not used**: if the vocoder is set to "NPU" but this phone couldn't use it this time, the CPU does the work and latency is higher. The first suggestion then is to set the vocoder to "Auto" (one tap in the self-check); stop voice changing and run the "Benchmark" again.
- **Slower after switching to a game or other app**: the system lowers MicMask's priority, and games compete for CPU / GPU too. Lock MicMask in recent apps, turn off battery optimization, keep the floating window on, and lower the game's graphics quality and frame rate.

If you use an RVC voice and the self-check shows 2500 ms or more, a button "Try MeanVC2" appears. It opens "Extract voice" and compares the two engines, see [Clone a voice from a recording](#4-clone-a-voice-from-a-recording).

"Still feels high" at the bottom of the dialog: latency only affects the timing of conversation, not the sound quality the other side hears, so for gaming with friends and voice chat it usually doesn't matter. After confirming, the status line shows "Smooth / Slow" instead (smooth = real-time factor < 0.85 and no dropped blocks in the last 30 seconds); long-press to see the numbers temporarily; restore them under AI "Advanced → Performance & latency → Show latency numbers". The log keeps recording the numbers, and exported logs include the latest self-check result.

---

## Troubleshooting

### An app has no sound after stopping

Tap **Settings → Other → Audio restore** ("Tap here to restore when an app has no sound"). It stops injection, restores the real microphone, and sets the `PLAY_AUDIO` permission back to allowed if it was set to denied.

> When the log says "`PLAY_AUDIO` is denied for these apps", an app's playback permission was disabled by the system or another tool (**not by MicMask**); "Audio restore" fixes it in one tap.

### After starting, the other side hears nothing or my real voice

- Make sure the run mode is Shizuku mode and authorized, and Shizuku is still running (after a phone reboot Shizuku must be started again).
- With "In-process feed (module)" on, tap "Restart all" under "In-process feed target apps", or force-stop the target app in system settings and reopen it.
- The vivo / iQOO system recorder doesn't record the changed voice: see [Link](#vivo-and-iqoo-system-recorder).
- With the scope set to "Manual", make sure the target app is ticked.
- Start voice changing first, then start the call in the target app; if you're already in a call, hang up and call again.
- If the status line shows a microphone hint (no microphone data received, pure silence, muted by the system), try turning on "Compatibility recording".
- With the input mic set to "Bluetooth headset", some phone and headset combinations record nothing (the system didn't set up the Bluetooth call link). MicMask retries once automatically; if there's still no sound it uses the phone mic for this session and the status line says "Bluetooth headset mic has no sound… switched to phone mic"; in that case set the input mic back to "Auto".
- If the voice is still changed after leaving the app, or voice changing won't stop, tap **Settings → Other → Stop injection**.
- If an app keeps saying "muted by the system" or "please use Link", or opening the mic in calls never gets the call recording method, and you've already changed headphones and updated the system: tap **Settings → Other → Reset sources** so it decides again next time.
- Some phones' systems don't support injection; export the logs for feedback. If tapping Start shows "This phone can't use Shizuku injection", see [the next section](#start-says-the-system-does-not-allow-shizuku-or-adb-to-inject-the-microphone).
- If every Start reports "Failed to pass the model: call failed" or "injection service disconnected", or shows "The current Shizuku is not the official version": see [this section](#current-shizuku-is-not-the-official-version).

### Start says "the system does not allow Shizuku or adb to inject the microphone"

The log says "Live voice changing failed to start: this ROM's shell lacks the MODIFY_AUDIO_ROUTING permission". This phone's system doesn't give the shell (services started by Shizuku or adb run as shell) audio routing permission, so MicMask can't feed the changed voice into other apps' microphones. It's a limit of the system (ROM); **tapping Start again or restarting Shizuku won't help** (seen on some Huawei Android 12 and some Xiaomi Android 11 phones).

- **Rooted phone**: flash the [MicMask module](#micmask-module-optional-rooted-phones) and reboot, then turn on "System permission mode" in "Settings → Run mode". "ROOT mode" alone usually doesn't work either: when ROOT mode launches the injection service it also drops to the shell identity.
- **No root**: you can only use [Normal Mode](#normal-mode-no-authorization-needed) (record-then-play through the speaker; the other side may hear your real voice), or (online build) use [Link](#link) so a PC / another phone changes the voice and sends it over (the receiving side also needs to be able to inject).

The first time MicMask hits this error it shows an explanation and remembers the result per "this phone + current run mode + current app version": after that, tapping Start in the same mode shows the explanation directly without starting injection. Switching run mode, toggling "In-process feed (module)", upgrading the app or a system update re-checks automatically; you can also tap **Settings → Other → Reset sources** to clear this record manually.

### "Current Shizuku is not the official version"

In the log, the injection service disconnects tens of milliseconds after connecting ("Injection service connected: uid=2000"), and "tail of injection process stdout/stderr" contains `ClassNotFoundException: moe.shizuku.api.BinderContainer`, or the word `shizukucompat` appears; the interface shows "Failed to pass the model: call failed", every time you tap Start.

Cause: this phone has a **third-party Shizuku-compatible build**, not the official Shizuku from RikkaApps. The compatible build's code that launches the injection process is faulty: after handing over the injection service it fails to read its own data and makes the whole process exit, taking the injection process with it. It's not a MicMask or phone system problem; restarting Shizuku or reinstalling MicMask won't fix it.

The first time MicMask detects this, it says "Third-party Shizuku-compatible build detected: switched to launching the injection process by itself, please tap Start again", and next time it launches the injection process itself (bypassing the compatible build's launcher). If that works, it keeps launching that way in Shizuku mode; if self-launching doesn't work either, it shows "The current Shizuku is not the official version" and remembers the result per "this phone + run mode + app version + Shizuku": after that, tapping Start shows the explanation directly without starting injection.

Fix:

1. Uninstall the third-party Shizuku-compatible build.
2. Install the official Shizuku: made by RikkaApps, from [GitHub](https://github.com/RikkaApps/Shizuku/releases) or Google Play (or via the [Shizuku website](https://shizuku.rikka.app/)), and start it following the [Shizuku mode](#shizuku-mode-recommended) steps.
3. Return to MicMask and authorize Shizuku again. After switching to the official build, re-authorizing, switching run mode or upgrading the app clears the record above automatically; you can also tap **Settings → Other → Reset sources** to clear it manually.

### "App external data directory is not writable" or voice import fails

When opening the app it says "App external data directory (Android/data/com.taocrypt.micmask) is not writable", or importing a .pth voice, QQ pending recordings, TTS and so on report "access denied": the folder still exists but no longer belongs to MicMask (common after clearing data, reinstalling, or being written by root / adb), so the app can't write to it.

- Delete the whole `Android/data/com.taocrypt.micmask` folder with a file manager (or root), then restart MicMask and the system recreates it. Recordings, outputs and models stored there are deleted along with it; copy them out first if you need them.
- Since 2.1.4-alpha.4, importing a .pth voice no longer fails because of this: models go into the app's internal folder, and old external files that can't be deleted are ignored. This notice is shown only once.

### Howling and echo

- With the speaker, its sound is picked up again by the mic and causes howling. **Wear headphones**, or turn off "Live Monitor". Turning on "Live Monitor" without headphones asks for confirmation first (in the floating window, tap again within 4 seconds).
- Turning on "Noise Reduction mode" (echo cancellation) reduces echo.
- **The other side's voice gets changed by you and sent back, getting higher and higher** (both on speaker with mics open at once, for example a QQ voice room with free mic): on speaker the other side's voice is picked up by your mic, changed and sent back, forming an echo; each loop shifts the pitch again, so it gets higher and higher. When MicMask detects "speaker + target app recording continuously + another app playing", it warns once (with a "don't show again" option). Fixes:
  - **Wear headphones** (wired or Bluetooth). If either side wears them, the escalating loop is broken; both wearing them is best.
  - Turn off "Live Monitor" when using the speaker.
  - Raise the silence gate (for example -45 dB; if the echo is still clear go to -40 dB, and back off if words get swallowed); lower the target app's volume and don't leave the phone on the table facing the mic.
  - Enrol a **voiceprint gate** voiceprint and turn it on; voices that don't sound like you are lowered. If you use voice focus but the phone can't handle it (the log says "nearest voice"), it switches to the enrolled voiceprint gate automatically on speaker.
  - The "echo cancellation" switch only cancels echo from the monitor / record preview; **it can't cancel the other side's voice played aloud by apps such as QQ**.
- On speaker the automatic gain is capped at +6 dB (headphones still +30 dB) to avoid amplifying the echo along with it; if your own voice becomes too quiet on speaker and is treated as silence, lower the silence gate a little.

### In Normal Mode the other side hears my real voice (playback leak)

Normal Mode can only play the changed voice through the speaker, and the target app's microphone still records your real voice. This is an inherent limit of Normal Mode; to replace your real voice completely, use Shizuku mode.

### Dropouts, stutter, growing latency

- Look at the status line's "real-time factor": close to 1, use the Power saving 0.5s tier, or keep "Auto" so it drops tiers automatically.
- Use the default threads first. On Dimensity phones, stop voice changing and compare scheduling modes with the current voice in "Benchmark", checking the continuous-output and backlog results.
- Run the test under **Phone → How fast it can be**. It says whether this phone keeps up and sets it up by itself ("Settings for this phone").
- If the app says "The phone can't keep up with this voice", it offers the lighter ways: the pitch method FCPE, a cloned voice, or [Talk first, send later](#talk-first-send-later-this-build), which never breaks up.
- When the phone gets very hot the CPU throttles; take off the case and lower the screen brightness.
- When MicMask is in the background some systems throttle it, synthesis time rises noticeably, and an automatic tier drop may trigger.
- Tap "Latency too high?" on the status line for the self-check, see [Latency too high? (one-tap self-check)](#latency-too-high-one-tap-self-check).

### Voice changing stops after a while in the background

- In 2.1.1-alpha.19 to alpha.21, on vivo, Xiaomi and other phones, it stopped by itself about 20 seconds after switching to another app; this is fixed, so upgrade to alpha.22 or later. Since alpha.23, on phones where MicMask can't see process information (such as some OPPO phones), voice changing is also no longer withdrawn because the app didn't respond for a long time.
- Some systems (ROMs) reclaim background apps. In system settings, allow auto-start / associated start for **both MicMask and Shizuku**, set battery optimization to "Unrestricted", and lock MicMask in recent apps; on vivo also turn on "High background power use".
- **Settings → Other → Battery whitelist** adds it in one tap (only affects the app process, i.e. the interface, floating window and Link; not the voice inference in the injection process).

### The first word gets cut off

- Lower the "Silence gate" in the advanced parameters (default -60; you can go down to -65 to -70).
- When a third-party app (WeChat, QQ etc.) opens the mic, MicMask's recording may be muted by the system (concurrent recording limit). Since 2.1.4-alpha.2 it takes over again immediately when this happens instead of waiting 2 seconds, and when the mic opens it trims more of the silence piled up before you pressed, so the first phrase gets in sooner. If the start is still swallowed, export the logs for feedback (search the log for "target mic open").
- If on a Snapdragon phone the first phrase after a period of silence is swallowed, try "Advanced → Experimental → First-phrase buffer guard"; latency when you start talking increases slightly (at most about one block length), see [Advanced parameters](#advanced-parameters).
- With a Bluetooth headset as the input channel and "Use only when needed" on, the first 0.5–1.5 s or so is the built-in mic's sound, see [Other switches in voice-changer settings](#other-switches-in-voice-changer-settings).

### Importing a .pth fails

- Make sure it's an RVC v1 / v2 model with pitch (f0), at a 32k / 40k / 48k sample rate.
- Old `.pth` files must be re-saved on a PC with a recent PyTorch.
- "Vocoder not supported" means that the model was trained with MRF HiFi-GAN or RefineGAN (Applio); only HiFi-GAN works.
- The error message is shown in the import result and also written to the log.

### Slow or interrupted downloads

*(Not in the offline build, which downloads nothing.)* Usually a network problem unrelated to the app. When a download stays very slow (under 100 KB/s on average for 15 seconds in a row) or the network drops, the app shows an explanation once (only once per download). You can:

1. Use a backup repository: add or switch in "Settings → Model repository"; addresses are available in the QQ group or Tencent channel.
2. Try another network, for example mobile data (many users report it's faster).
3. Go to the "Material sharing" board of the Tencent channel, search # base models to download the two base models, then download the voice models you need, and import them in the app.

### Stuck at boot or boot loop, module disabled itself

With the MicMask module installed (build 4 and later, the 2.1.4-alpha.5 module zip):

- **Usually you don't need to do anything**: if the previous boot didn't finish, on the next boot the module turns off "System permission" and "In-process feed" automatically; if it still can't boot, it disables the whole module on the following boot. When system processes keep restarting and the phone is stuck on the boot screen, the module reboots the phone once by itself; if it's completely frozen, long-press the power button (or power + volume up) to force a restart once.
- After booting, opening MicMask shows "Last boot was abnormal; the module downgraded itself". First tap "**Export logs for feedback**" (the export includes `module-diag/`: stage records of the last 4 boots, incident snapshots, and with root a full diagnosis plus the boot logs KernelSU / APatch keep), then restore one item at a time. You can also "Keep them off" and restore later in "Settings → Run mode → Module rescue".
- If it still can't boot after the automatic back-off, the cause is most likely not MicMask (for example a Zygisk implementation conflict or another module). Enter the manager's safe mode: when the vendor logo appears at boot, hold "volume down" until the system is up (Magisk, KernelSU and APatch all disable every module; Magisk also turns off Zygisk), then remove or disable the MicMask module in the manager.
- If after a reboot it enters recovery saying "Can't load Android system / factory data reset", **choose "Try again / Reboot", not factory reset**.
- When reporting, include the phone model, system version, Android version, the manager and its version, which Zygisk you use (Magisk built-in / Zygisk Next / ReZygisk / NeoZygisk), what other modules are installed, and which apps were ticked for in-process feed.

### Known limitations

- arm64 phones only; AI real-time voice changing is demanding on the CPU, and mid- to low-end phones may only run the power-saving tier.
- Quantized models lose some sound quality compared with the PC version.
- Some phones' or system versions' audio policies don't support injection, so real-time voice changing isn't available (Normal Mode works; with root, try the MicMask module's system permission mode).
- On some vivo / iQOO phones the system recorder is muted by the system while MicMask has the mic open; only Link works there (a voice changer on a PC changes the voice, the PC app sends it, the phone only receives). The offline build has no Link.
- Speaker use easily howls; wear headphones.
- Shizuku started via wireless debugging must be started again after a phone reboot.
- Early test builds (before 2.0-alpha7) used an old package name, which isn't the same app as today's `com.taocrypt.micmask`, so they can't be upgraded in place; uninstall the old version and reinstall; its data isn't kept.

---

## Exporting logs and feedback

When something goes wrong, logs help pin it down quickly. In this build, logs are written in English.

1. After reproducing the problem, open **Settings → Other → Logs**.
2. You can filter by level (error / warning / info / debug / metrics), search and pause.
3. Tap "Export" and fill in a **title** (used as the file name; if you chose a problem type, "[type]" is added in front) and **the specific problem** (describe the situation or the steps to reproduce it in as much detail as you can: what you did, what happened, when it started; at least 20 characters, not counting punctuation and spaces, and repeated characters or sentences don't count). Filling in the optional **QQ number** (5–12 digits) for contact is recommended, otherwise feedback may be ignored; if filled in it's written to report.txt in the export. Then save it to `Download/MicMask` and share it directly, or tap "Share" to send the log text currently shown. With Shizuku / ROOT, logcat.txt in the export includes filtered system logs (crashes, module, audio, Bluetooth), without recordings.
   At the top of the export dialog you can pick a **problem type** (high latency / slow or interrupted download / dropouts and stutter / other side can't hear / other), which is written to the log and report.txt. Choosing "high latency" lets you run a [latency self-check](#latency-too-high-one-tap-self-check) first, with the result attached to the log automatically; choosing "slow or interrupted download" first shows the [network notes](#slow-or-interrupted-downloads), and you can still continue exporting afterwards.
4. Without Shizuku, or if you suspect a system compatibility problem, tap "Self-check", copy the adb self-check command, run it on a PC and send the output to the developer together with the logs.
5. For stutter problems you can send the logs together with the [stutter analysis prompt](https://github.com/samer226/MicMask-offline/blob/main/docs/lag-prompt.md) to an AI assistant to check yourself first.

Feedback channels (**Settings → Other → About MicMask → Community & feedback**); the offline build has no in-app feedback, so use the channels below from another device:

- **Report a problem** *(online build only)*: describe the problem in the app, optionally with logs and screenshots.
- **QQ group**: 780988679 (MicMask user group).
- **Tencent channel**: MicMask001 (the only official one, [channel share page](https://pd.qq.com/qqweb/qunpro/share?_wv=3&_wwv=128&appChannel=share&attaContentID=52e2f61d5f1b4354a3fc33b79c39a447&biz=ka&businessType=9&from=246610&inviteCode=2ShAXwM1bvp&mainSourceId=share&subSourceId=others)); join the channel if the QQ group is full. "Join channel" first opens QQ directly, and falls back to the channel web page in the browser if QQ isn't installed or won't open.
- **GitHub Issues**: <https://github.com/Taocrypt/MicMask/issues>; put the phone model and chip in the title.

When reporting, include as much as possible: phone model, Android version, MicMask version, run mode, the voice and tier used, and the steps that led to the problem. Mention that you use this offline fork; upstream may not be able to help with changes made in it.

---

## Supporting the project

MicMask is completely free and open source. If it helps you, you're welcome to support the author on [Afdian](https://afdian.com/a/taocrypt).

- *(Online build only.)* **Settings → Other → About MicMask → Support development → Sponsor** goes to Afdian and links this device automatically; all in-app promotions are turned off during the sponsorship period.
- After paying on the web, switching phones or reinstalling, you can link with the order number (up to 3 devices per sponsor).
- Sponsors appear on the app's sponsor wall.

---

## Disclaimer and model licensing

> The following are usage reminders and **do not constitute legal advice**. If in doubt, consult a professional.

- This project is for learning and entertainment only. **Using it to impersonate others, defraud, harass, or for any illegal purpose is prohibited**; users bear full responsibility.
- MicMask ships without any voice models. Model repositories and third-party models are maintained by the community and are not part of this project.
- **Before using a model of someone else's voice, or cloning it from a recording, you must have the voice owner's authorization**. Training or using models of real people's voices (including streamers, celebrities and people around you) may involve portrait rights, voice rights, personality rights and similar issues; using the voices of anime or game characters may involve the rights of voice actors and copyright holders.
- Don't use voice changing to impersonate someone else in communication, transactions or authentication.
- AI-synthesized content that legally requires labelling (for example publicly published audio and video) must be labelled as required.
- All inference is done locally on the phone and recordings are never uploaded. This offline build has no network access and collects no statistics. For the online build, the data notes on anonymous statistics, announcements and feedback are in the app under "About → Other → Privacy notes".

---

## License

MicMask is open source under the [GPL-3.0](https://github.com/Taocrypt/MicMask/blob/main/LICENSE) licence. Notices for upstream projects and third-party components are in the repository's [NOTICE.md](https://github.com/Taocrypt/MicMask/blob/main/NOTICE.md).

Source code: <https://github.com/Taocrypt/MicMask>
