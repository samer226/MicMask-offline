# MicMask Offline 3.3.0: how to test everything

Work through the tests one by one and write the results into the form at the end. Every test has a number, such as **B2**, and the form has a line for each one.

- **★ = must work before a release.** Do these first. If one fails, the version isn't ready.
- The other tests can wait or be skipped. An empty line in the form means "not tested".
- At the very end there is a checklist of every single control in the app.
- You can stop at any time and go on another day.
- Names in **bold** are the buttons and pages in the app, with the app set to English.
- The four tabs at the top of the **Voice** page are short: AI, Basic, Card and Speech. Here they are called AI Voice, Basic Voice, Virtual Sound Card and Speech.
- **Library** and **Speak** are at the top of the **Voice** page, and also under **Sounds → Record**.

## Before you start

**You need**

1. An Android phone (Android 10 or newer) with **Shizuku** installed and started, or a rooted phone. After every restart of the phone, Shizuku has to be started again.
2. A second phone with the same messenger (WhatsApp, Telegram, Signal …), to hear what really arrives. A friend can help too.
3. Headphones, best with a cable. Without them you get echo and howling.
4. A quiet room for the first round.

**Extra files, only for some parts.** The links are in the app under **Settings → Other → Model download links**. If you don't have a file, write "skip".

| Part | Needs |
|---|---|
| A, B, C, E, J, K | nothing extra |
| G | nothing extra for most tests; G5, G6, G12 and G14 to G18 need the files of part F, G17 also those for voice cloning |
| D and G9 (AI voice) | HuBERT, RMVPE and a voice, or the files for voice cloning |
| F (Speech) | a recognition model and a voice |
| F6 to F8 (translation) | also `MicMask-translation-1.zip`, from the same page as the app |
| C12, D7, H7, H13 | the voiceprint model (27 MB) |
| H6 | the three `.alk` files (4.5 MB) |

**Rules that save you trouble**

- Test calls only with your own second phone or a friend who knows about it, never with someone who must not hear your real voice.
- Change one thing at a time. If something fails, try it once more before you write it down.
- If something goes wrong, write down the time and save the log at once: **Settings → Other → Logs → Export**. The file lands in `Download/MicMask`.

---

## Part A. Install and first start

### ★ A1 Install over the old version
1. Download `MicMask-offline-3.3.0.apk` and open it. Don't uninstall the old MicMask first.
2. Open the app.

Should happen: it installs as an update and opens. Your voices, presets and settings are still there.

### ★ A2 The app stays open
1. Tap **Voice**, **Sounds**, **Phone** and **Settings** at the bottom, and scroll each page to the end.
2. Close the app, swipe it out of the list of recent apps, and open it again. Do that three times.

Should happen: no page is empty, and the app never closes by itself.

### ★ A3 Shizuku or root
1. **Settings → Run mode**: choose **Shizuku Mode** (or **ROOT mode**) and allow it.
2. Go to **Voice → Basic Voice** and tap **Start**, then **Stop**.

Should happen: the top card says that voice changing runs, and that it isn't running after Stop.

### A4 No internet
1. Open Android's settings → Apps → MicMask → Permissions, and look at all permissions.

Should happen: nothing about internet or network access. The app asks only for things like microphone, notifications and showing over other apps.

---

## Part B. The app tests itself

### ★ B1 Test everything
1. Put on headphones and end all calls.
2. Open **Phone → Test everything** and tap **Start**. Follow the nine steps. It takes about 10 minutes.
3. At the bottom tap **Copy the report** and paste it into the form.

Should happen: ✓ for every step you have the files for. ⚠ is worth a note, ✗ is a problem.

### ★ B2 The result is still there
1. Close the app and open **Phone → Test everything** again.

Should happen: the results are still shown, and your own voice settings are the same as before the test.

---

## Part C. Basic Voice

### ★ C1 Presets in a real voice message
1. **Voice → Basic Voice**, choose **Male→Female** (or **Female→Male**) and tap **Start**.
2. Record a voice message in your messenger, send it to the second phone and listen there.

Should happen: the message has the changed voice from the first word to the last. Your real voice is never heard.

### ★ C2 Changing the voice while it runs
1. Switch on **Settings → Voice changing settings → Floating Window**.
2. Start voice changing, begin a long voice message in your messenger, and choose three other presets in the floating window while you talk. Listen to the message on the second phone.

Should happen: the voice changes within a second or so, without your real voice in between.

### C3 Try before you call
1. Tap **Stop**. Hold **Hold to record preview**, say a sentence and let go.

Should happen: you hear yourself in the changed voice.

### C4 Sliders
1. Open the groups **Pitch & melody**, **Voice source**, **Resonance & timbre**, **Loudness & dynamics** and **Environment & effects** one after the other.
2. Move two sliders in each to the end and listen with a preview. Tap a "?" and read it.
3. Reset the group.

Should happen: you hear a difference, the "?" explains the slider, and Reset puts everything back.

### C5 Emotion, accent, condition
1. In **Emotion · Style · Condition** try **Happy**, **Sad**, **Whisper**, one accent, **Stutter** and **Lisp**.

Should happen: each one is audible, and none of them crackles.

### C6 Anonymity profiles
1. Choose **Unlinkable**, **Irreversible** and **Warm & anonymous**, each with **Light** and **Strong**. Send a voice message with each.

Should happen: the other person understands you and doesn't recognise you.

### C7 Your own profile
1. Change some sliders, tap **＋ New profile**, give it a name. Choose another voice, then tap your profile. Long-press it and rename it.

Should happen: your profile sounds the same as when you saved it.

### C8 Secret voice per contact
1. Under **Contacts** tap **＋ Add contact** and add two names. Tap the first and make a preview, tap the second and make a preview.
2. Close and open the app, tap the first name again.

Should happen: the two voices are clearly different, and the first one sounds the same after the restart.

### C9 Music effects and looper
1. Try **Pitch correction (auto-tune)**, **Harmony** and **Vocoder (robot chord)** with a sung line.
2. Start voice changing and record a loop with the **Looper**, add a second layer, undo it.

Should happen: effects follow your singing, and the loop repeats without a click.

### C10 Touch pad
1. Start voice changing, open **Touch pad** and move your finger while you talk. Switch on **Hold** and let go.

Should happen: pitch and voice size follow your finger. With Hold the voice stays where you left it.

### C11 A voice for each app
1. Under **Per-app voices** give two apps a different voice. Start voice changing and record in one, then in the other.

Should happen: each app gets its own voice by itself.

### C12 Protection sliders
1. Open **Voiceprint protection (anti-recognition)**. Switch on five of the controls one after the other, make a preview each time, then look at **Anonymity check**.

Should happen: you can still be understood each time, and the check shows a result. The check needs the voiceprint model.

---

## Part D. AI Voice

### ★ D1 Import a voice
1. **Voice → AI Voice → Import model**: pick HuBERT, RMVPE and a voice. Wait for the message that it is done.
2. Tap the voice under **Local voices**.

Should happen: the voice shows up in the list and can be chosen.

### ★ D2 Speed of this phone
1. **Phone → Test and optimise for this phone**. Let it finish.

Should happen: it says in words whether trained and cloned voices run smoothly on this phone. Write it into the form.

### ★ D3 AI voice in a call
1. Tap **Start** on the AI page and wait until it has loaded. Call the second phone with your messenger and talk for five minutes.

Should happen: the other person hears only the AI voice, without holes. Note the delay and whether it broke up.

### D4 Change the AI voice during a call
1. With two voices installed, tap the other one while the call runs.

Should happen: the new voice comes after a moment. Your real voice is never heard.

### D5 Clone a voice
1. **Voice → AI Voice → More → Extract voice**. Import the files, record 5 to 10 seconds, tap **Preview**, then **Save as voice**.
2. Choose the new voice and tap **Start**.

Should happen: it speaks clearly in the new voice. It may sound a little dull.

### D6 Talk first, send later
1. Switch on **Talk first, send later**, tap **Start**, call the second phone, hold the button, say a sentence and let go.
2. Do it again and swipe up while you hold.

Should happen: the sentence arrives a few seconds later without holes. The second one is thrown away.

### D7 AI anonymity
1. Under **AI anonymity profiles** on the AI page choose **Male voice**, **Neutral voice** or **Female voice**, tap **Start**, talk and look at the anonymity value. This needs the voiceprint model.

Should happen: a value is shown and updated every few seconds.

### D8 Blend, share and tidy up voices
1. Tap **Blend two voices (.pth)** and mix two `.pth` voices. Share a voice to a file, delete it in the app, import the file again.

Should happen: the mixed voice works, and the imported one sounds as before.

### D9 Settings for each voice
1. In the advanced settings of the AI page switch on **Per-voice settings**. Set a different **Pitch offset** for two voices and switch between them.

Should happen: each voice gets its own value back.

### D10 Advanced AI settings
1. During a call with yourself (second phone next to you) try each **Tier**, both kinds of **Pitch algorithm**, **Vocoder**, **Input noise reduction**, **Output noise reduction** and **Formant**. Set **Post effect** to Basic Voice, then to Virtual Sound Card.
2. Tap **Reset to defaults**.

Should happen: every change is heard within a few seconds or the page says why not. After the reset everything sounds as in D3.

### D11 High-frequency restoration
1. Only with its model files: choose a cloned voice and switch on **High-frequency restoration**.

Should happen: the voice sounds clearer and doesn't break up.

### D12 Processor, graphics chip, AI chip
1. On the **Phone** page switch **Use the graphics chip (GPU)** and **Use the AI chip (NPU)** off and on, and start the AI voice each time.

Should happen: it starts every time. What the phone doesn't have is marked as skipped.

---

## Part E. Virtual Sound Card

### E1 Scenes
1. **Voice → Virtual Sound Card**, tap **Start** and try the scenes, for example **KTV** and **Streamer**. Use **Live Monitor** with headphones.

Should happen: it is your own voice with the effect, without howling or crackling.

### E2 Effect cards
1. Open **Cleanup**, **EQ**, **Dynamics**, **Tone**, **Space** and **Output**. Switch each one on and off.

Should happen: you hear each change, and nothing breaks up.

### E3 Mixer and music
1. Play music in another app, open **Mixer → Backing** and capture it. Move the faders. Switch on **Talk-over ducking**.

Should happen: the others hear your voice and the music, and the music gets quieter while you talk. Some apps don't allow capturing; try a file then.

### E4 kX Rack and JamesDSP
1. Switch on **Advanced (JamesDSP)** and try two effects. If you have a `.kx` file, import it into the **kX Rack**.

Should happen: effects are audible and the app stays open.

### E5 Save and share a scene
1. Change a few effects, save them as a preset, share it as a file, delete the preset and import the file.

Should happen: it sounds the same as before.

---

## Part F. Speech mode and translation

### ★ F1 Speak with a synthetic voice
1. **Voice → Speech**: import a recognition model and a voice with **Import model folder**. Tap **Start**.
2. Say a sentence into a voice message and pause.

Should happen: the text appears on the screen, and the message has only the synthetic voice.

### F2 Type to speak
1. While it runs, type a sentence under **Type to speak** and tap **Speak**.

Should happen: the others hear it.

### F3 Numbers and words
1. Switch on **Leave out numbers and addresses** and say a made-up phone number and a made-up e-mail address.
2. Add a line `word = replacement` under **Replace words** and say that word.

Should happen: the voice says "number" and "address", and your word is replaced.

### F4 New voice every session
1. Switch on **New voice every session**. Start, say a sentence, stop, start again and say it again.

Should happen: voice or speed is different the second time.

### F5 French and Arabic
1. If you speak them: set **Spoken language**, import a voice for that language and say three sentences.

Should happen: most words are right. Write down what was wrong.

### ★ F6 Import the translation file (new in 3.2)
1. In the settings of the Speech page choose a language under **Translate into**, then tap **Import translation file** and pick `MicMask-translation-1.zip`. Don't unpack it.

Should happen: the app says it was imported, and the line about the missing file is gone.

### ★ F7 Translate (new in 3.2)
1. Say five short sentences, for example "Where are you?", "I will call you tomorrow." and one with a time of day.
2. Try each direction you understand: English, French, Arabic.

Should happen: your words appear, the translation is below them, and the voice speaks only the translation. Write down wrong ones. Times such as "half past three" are known to go wrong.

### F8 Translation fails safely (new in 3.2)
1. Say something in a language that isn't English, French or Arabic, or mumble.

Should happen: either nothing is spoken or a wrong sentence, but never your own voice.

### F9 The other speech settings
1. Try **Speed**, **Pause that ends a sentence**, **Remove filler words**, another **Default voice** and, with a voice that has several speakers, **Speaker number (multi-speaker voices)**.

Should happen: each change is heard in the next sentence.

---

## Part G. Sounds and recordings

### G1 Sounds into a call
1. During a call open **Sounds**, choose a sound and tap **Send to mic**. Change the volume. Tap **Stop all**.

Should happen: the other person hears it at the volume you set, and it stops at once.

### G2 Phrases and expressions
1. Send two **Phrases** and five **Expressions** (a laugh, a cough, a sigh, a yawn, "oops"). Do it once in Basic Voice and once in AI Voice.

Should happen: they fit the voice you use. Write down the ones that sound wrong.

### G3 Only phrases and sounds
1. Switch on **Only phrases and sounds (microphone off)** during a call and talk.

Should happen: the other person hears the sounds, but not you.

### G4 Recordings
1. Record something with your changed voice and tap **Save to library**. Find it in the **Library**, open **Details**, play it, delete it.

Should happen: everything works, and it is gone after deleting.

### G5 Check before you send
1. Make a recording in which you say "My name is Anna, my number is 0123456789" and tap **Check before you send**.

Should happen: it answers four questions and marks the name and the number. This needs a recognition model.

### G6 Text to speech
1. In the Library open **Speak**, type a sentence in English, French or Arabic and tap **Speak now**.

Should happen: the voice reads it correctly. With **Automatic: each language its own voice** every language gets the right voice.

### G7 Your own sounds
1. **Import local audio** with an mp3, then share an audio file from another app to MicMask.

Should happen: both appear under **Local Audio**.

### G8 Sound packs
1. Tap **Create Sound Pack** with two sounds, save it, delete the sounds, then **Import sound pack**. Try **Loop when sending to mic** and **Play aloud while sending to mic**.

Should happen: the sounds are back, the loop repeats, and you hear what you send.

### G9 Cover recordings
1. Save a recording with **Use as a cover recording**. Switch on **Settings → Cover recordings**, start an AI voice and tap **Cover now** during a call.

Should happen: the others hear the recording, then your changed voice goes on.

### G10 Talk time and breaths
1. **Settings → Talk time**: choose **Quiet murmur** and pause while you talk. Then switch on **Automatic breaths** and set **Live speaking speed** to 90 %.

Should happen: the pauses are filled quietly, breaths sound natural, and you sound a little slower.

### G11 Quick library and floating recorder
1. Mark a recording as a favourite and play it from the quick library in the floating window during a call. Record something with the **Floating recorder** over another app.

Should happen: both work without leaving the other app.

### G12 Text of a recording
1. Open a recording in the **Library** and tap **Show text**.

Should happen: most words are right. This needs a recognition model.

### G13 Chinese text to speech
1. Only if you need it and have its models: **Voice → AI Voice → More → Text to Speech**.

Should happen: it reads Chinese text. Other languages aren't supported on this page.

### ★ G14 Lebanese in Latin letters (new)
1. Import an Arabic voice (see **Model download links**). Open **Speak** and type "kifak, shu 3am ta3mel".
2. Wait a second and read the line **Read as**. Then tap **Speak now** during a call.
3. Type five sentences the way you write them in a chat, and one that mixes English, French and Lebanese.

Should happen: **Read as** shows the right words in Arabic letters, and the other person understands them. Write down each word that is read wrong, exactly as you typed it.

### ★ G15 Talk instead of typing (new)
1. In **Speak** tap **Talk instead of typing**, say a sentence and tap **Done talking**. Do it once in English, once in French and once in Lebanese, with the matching language chosen.
2. Do it again during a call and ask the other person what they heard while you talked.
3. Switch on **Say it at once after talking** and say one more sentence.

Should happen: the text appears in the field, most words are right, and the other person hears nothing while you talk. In step 3 the synthetic voice says the sentence by itself.

### G16 Recordings in Speak (new)
1. Tap one of the recordings below the text field during a call.
2. In the **Library** open a recording, tap **Details**, enter "bye" under **Words that play it** and save. In **Speak** type "ok bye" and tap **Speak now**.

Should happen: both times the other person hears the recording. In step 2 the synthetic voice says "ok" first.

### G17 The voice sounds like a recording (new)
1. In the details of a recording of 5 to 10 seconds tap **Use its sound for Speak**. Then type a sentence and tap **Speak now**.
2. Set **Sounds like** back to **The voice's own sound**.

Should happen: the synthetic voice sounds like the person in the recording, and after step 2 like itself again.

### G18 Speed of Speak (new)
1. Type a short sentence, wait three seconds and tap **Speak now**. Then type another one and tap at once.
2. Do the same during a call with an AI voice running.

Should happen: the first one starts almost at once, the second one after a short wait. Write down the waiting times in seconds. The AI voice doesn't stutter.

---

## Part H. Privacy

### ★ H1 Never my real voice (new in 3.2)
1. **Settings → Voice changing settings → Never my real voice**: tick your messenger.
2. Leave the voice changer **off** and record a voice message. Listen on the second phone.

Should happen: the message is silent, and the list says **Protected: hears silence now**.

### ★ H2 The changed voice still gets through (new in 3.2)
1. Start voice changing and record another voice message in the same messenger.

Should happen: the changed voice is there, from the first word.

### ★ H3 Stop and crash during a call (new in 3.2)
1. Call the second phone with voice changing on. Tap **Stop** in the middle of a sentence and go on talking.
2. Tap **Start** again. Then open Android's settings → Apps → MicMask, tap "Force stop" and go on talking.

Should happen: silence both times, never your real voice. After Start the changed voice comes back within a few seconds.

### H4 After a restart, and switching it off (new in 3.2)
1. Restart the phone and record a message without opening MicMask. Your real voice is heard: that is a known limit.
2. Start Shizuku, open MicMask, record again: silent.
3. Untick the messenger and record again: your real voice is heard, as normal.

Should happen: exactly this. Before you ever uninstall MicMask, untick all apps.

### ★ H5 Mute
1. Switch on **Settings → Voice changing settings → Panic mute** during a call and talk. Switch it off again.

Should happen: the other person hears nothing while it is on, and the changed voice afterwards.

### H6 Voice focus
1. **Settings → Voiceprint → Voice focus**. Register your voice. Let someone else, or a radio, talk next to you during a call.

Should happen: the other person hears mostly you.

### H7 Find my best mask
1. Record a few sentences with the button on the Basic page, then tap **Find my best mask**.

Should happen: it tries several voices and saves one as a profile that still can be understood.

### H8 Maximum privacy
1. Switch on **Settings → Privacy → Maximum privacy** and send a voice message with Basic Voice and one with AI Voice.

Should happen: both can be understood and don't crackle.

### H9 Push to talk and two voices on one button
1. **Settings → Privacy → Push to talk**: choose a **Hardware button** and allow it. Hold it in a call and talk, let go and talk.
2. Set **Button changes the voice** with two voices and press the button in a call.

Should happen: the others hear you only while you hold it. The other button changes the voice with a short buzz.

### H10 Bleeping, laughs, background
1. Switch on **Bleep out words**, add one English word and say it. Then try **Remove laughs, coughs and sighs**.
2. Set **Background alarm** to **Mute until it's over** and play a siren or a barking dog on another device.

Should happen: the word and the cough are missing. The phone vibrates at the siren and the others hear silence.

### H11 App lock and screenshots
1. Switch on **App lock** and **Block screenshots**. Leave the app for a minute, come back, try a screenshot.

Should happen: the phone asks for your PIN or fingerprint, and the screenshot is refused.

### H12 Speaking rhythm and output filter
1. **Settings → Speaking rhythm**: set **Rhythm change** to 100 % and talk for a minute. Then choose a narrow **Band** under **Output filter**.

Should happen: natural-sounding pauses with up to 1.5 seconds of delay. With the narrow band you sound like an old telephone, but can still be understood.

### H13 Voiceprint gate
1. **Settings → Voiceprint → Voiceprint gate**: tap **Enroll voiceprint**, then use an AI voice while someone else talks next to you.

Should happen: your voice gets through and the other one is turned down.

### H14 The other privacy switches
1. In **Settings → Privacy** switch on **Mask redundant voice traits**, **Hide from speech analytics** and **Shuffle pause rhythm** one after the other. Send a voice message with each. Do the same with **Emotion masking (hide your mood)** on the Basic page.

Should happen: each message can be understood and doesn't crackle.

### H15 Check each sentence first
1. With **Talk first, send later** switch on **Check each sentence first**. Say a sentence with a made-up phone number.

Should happen: MicMask comes to the front. **Send it** plays the sentence into the call, **Don't send** throws it away.

### H16 Erase my voice data
1. Do this last, after a backup: **Settings → Privacy → Erase my voice data**.

Should happen: recordings, voiceprint and contacts are gone. Voices you imported and your settings are still there.

---

## Part J. Real use

### ★ J1 A long call
1. Call for 30 minutes with the voice you use most. Lock the screen for a while, open other apps, let the phone get warm.

Should happen: no holes, no growing delay, no stop. Write down the temperature and battery at the start and at the end (**Phone** page).

### ★ J2 Each app you use
1. Send a voice message and make a short call in every messenger, game or recorder you need.

Should happen: the changed voice arrives everywhere. Write down each app and its result.

### J3 Floating window
1. **Settings → Voice changing settings → Floating Window**. Use the ball to change the voice, mute and send a sound during a call.

Should happen: it works above the other app and doesn't disappear.

### J4 Headsets
1. Repeat a short call with a wired headset and with a Bluetooth headset. Unplug it during the call.

Should happen: the voice goes on within a few seconds. Your real voice isn't heard.

### J5 Interruptions
1. During a changed call let a normal phone call come in, let an alarm ring, and switch between Wi-Fi and mobile data.

Should happen: the voice changer goes on afterwards, or it says clearly that it stopped.

### J6 Tile and widget
1. Add the MicMask tile to the quick settings and the widget to the home screen. Start and stop with each.

Should happen: both start the mode you used last, and stop it.

### J7 Only chosen apps
1. **Settings → Voice changing settings → Scope**: choose **Manual** and tick only one messenger under **Target Apps**. Record in it and in another app.

Should happen: only the ticked app gets the changed voice. Switch back to **Auto-detect** afterwards.

### J8 Microphone choice and compatibility
1. In **Settings → Voice changing settings** try each **Input channel** you have, **Noise Reduction mode** on and off, and **Compatibility recording**.

Should happen: your changed voice arrives with each of them.

### J9 Repair buttons
1. Tap **Audio restore**, **Stop injection** and **Reset sources** in **Settings → Other**, then record a normal voice message with the voice changer off. Allow **Battery whitelist**.

Should happen: your messenger records normally, and voice changing starts again afterwards.

---

## Part K. Everything else

### K1 Languages
1. **Settings → Other → Appearance**: switch the language to French and to Arabic. Look at all four pages, two "?" texts and the **User guide**.

Should happen: no English or Chinese left over on the pages, and no cut-off text. Arabic runs from right to left. Write down wrong words.

### K2 Look
1. Switch between light and dark, and turn the phone sideways.

Should happen: everything can be read and nothing overlaps.

### K3 Backup
1. **Settings → Other → Backup & Restore → Back up to file**. Change something, then **Restore from file**.

Should happen: the old state comes back.

### K4 Reset and undo
1. **Settings → Other → Reset settings**: reset one part, then tap **Undo the last reset**.

Should happen: your settings come back.

### K5 Convert a file
1. **Voice → AI Voice → More → File Voice Changing**: choose an audio file, convert it, export it.

Should happen: the result is in `Music/MicMask` and plays in another app.

### K6 Processes and load
1. During voice changing open **Phone** and **All processes**.

Should happen: the values change every few seconds.

### K7 Without Shizuku
1. **Settings → Run mode → Normal Mode**. Hold the record button on the Basic page and let go. Switch back afterwards.

Should happen: the changed sentence comes out of the loudspeaker.

### K8 Cable to another phone
1. Only if you have the cable and the splitter: follow **User guide → Cable to another phone**.

Should happen: the second phone sends your changed voice in a normal call.

### K9 Microphone page
1. **Settings → Microphone**: change **Microphone gain**, **Noise gate**, **Automatic gain** and **Compressor**, and remove one frequency range. Listen with a preview each time.

Should happen: each one is audible, and resetting brings back the old sound.

### K10 Different microphone
1. **Settings → Different microphone** (the manual calls it Simulated microphone): choose three phones under **Phone microphone**, change **Distance from the mouth** and **Background hiss**. Try **Match a recording** with a recording of 30 seconds or more. Save the result under **Microphone presets**.

Should happen: it sounds like another microphone, and the preset comes back when you choose it.

### K11 Output loudness
1. **Settings → Output loudness**: set **Maximum loudness**, **Normalizer** and **Compressor** one after the other and send a message with whispered and loud words.

Should happen: loud and quiet words get closer together, and nothing crackles.

### K12 Notches and formants
1. Under **Output filter** tap **＋ Add notch** and add one. Switch on **Remove everything outside the band**. Then switch one of F1 to F4 off.

Should happen: the sound gets thinner each time. Everything is normal after switching it off.

### K13 Recording quality
1. **Settings → Recording quality and bit depth**: try 8-bit, 24-bit and another **Sample rate** with a preview, then set **Live output bit depth** to 8-bit and record in a messenger.

Should happen: recording works with each one. 8-bit sounds grainy.

### K14 Backup folder
1. **Settings → Other → Backup folder**: pick a folder, tap **Back up now**, change something and tap **Restore settings**. Switch on **Back up every day** and look again tomorrow.

Should happen: the settings come back, and the folder has a new backup the next day.

### K15 Share a file with MicMask
1. In a file manager share a voice, a sound pack and an mp3 to MicMask.

Should happen: MicMask opens and offers the right thing for each file.

### K16 Help pages and log
1. Open **Create voices & stay anonymous**, **User guide**, **Model download links** and **About MicMask**. Tap a few links in the contents. Export a log.

Should happen: all pages open, the links jump to the right place, and the log is in `Download/MicMask`.

### K17 Rooted phones only
1. Test **ROOT mode**, and with the MicMask module also **System permission mode**, each with one voice message.

Should happen: the changed voice arrives. The phone still starts normally after a restart.

---

# The form

Copy everything from here to the end, fill it in and send it privately to the person who fixes the app. Don't post it or a log in public: they show your phone model and what you did.

Write one of these behind each number:

- `ok` it works
- `bad` it doesn't work, then add a block under "Problems"
- `meh` it works, but something could be better, with a few words
- `skip` not tested

A `*` in front marks the tests that must work before a release.

```text
MICMASK TEST REPORT

App version (Settings > Other > About MicMask):
Phone model:
Android version:
Run mode (Shizuku / root / normal / cable):
Headphones (none / cable / Bluetooth):
Did 3.1.0 or an older version work on this phone (which one):
Date:

RESULTS
* A1 Install over the old version:
* A2 The app stays open:
* A3 Shizuku or root:
  A4 No internet:
* B1 Test everything:
* B2 The result is still there:
* C1 Presets in a real voice message:
* C2 Changing the voice while it runs:
  C3 Try before you call:
  C4 Sliders:
  C5 Emotion, accent, condition:
  C6 Anonymity profiles:
  C7 Your own profile:
  C8 Secret voice per contact:
  C9 Music effects and looper:
  C10 Touch pad:
  C11 A voice for each app:
  C12 Protection sliders:
* D1 Import a voice:
* D2 Speed of this phone:
* D3 AI voice in a call:
  D4 Change the AI voice during a call:
  D5 Clone a voice:
  D6 Talk first, send later:
  D7 AI anonymity:
  D8 Blend, share and tidy up voices:
  D9 Settings for each voice:
  D10 Advanced AI settings:
  D11 High-frequency restoration:
  D12 Processor, graphics chip, AI chip:
  E1 Scenes:
  E2 Effect cards:
  E3 Mixer and music:
  E4 kX Rack and JamesDSP:
  E5 Save and share a scene:
* F1 Speak with a synthetic voice:
  F2 Type to speak:
  F3 Numbers and words:
  F4 New voice every session:
  F5 French and Arabic:
* F6 Import the translation file (new in 3.2):
* F7 Translate (new in 3.2):
  F8 Translation fails safely (new in 3.2):
  F9 The other speech settings:
  G1 Sounds into a call:
  G2 Phrases and expressions:
  G3 Only phrases and sounds:
  G4 Recordings:
  G5 Check before you send:
  G6 Text to speech:
  G7 Your own sounds:
  G8 Sound packs:
  G9 Cover recordings:
  G10 Talk time and breaths:
  G11 Quick library and floating recorder:
  G12 Text of a recording:
  G13 Chinese text to speech:
* G14 Lebanese in Latin letters (new):
* G15 Talk instead of typing (new):
  G16 Recordings in Speak (new):
  G17 The voice sounds like a recording (new):
  G18 Speed of Speak (new):
* H1 Never my real voice (new in 3.2):
* H2 The changed voice still gets through (new in 3.2):
* H3 Stop and crash during a call (new in 3.2):
  H4 After a restart, and switching it off (new in 3.2):
* H5 Mute:
  H6 Voice focus:
  H7 Find my best mask:
  H8 Maximum privacy:
  H9 Push to talk and two voices on one button:
  H10 Bleeping, laughs, background:
  H11 App lock and screenshots:
  H12 Speaking rhythm and output filter:
  H13 Voiceprint gate:
  H14 The other privacy switches:
  H15 Check each sentence first:
  H16 Erase my voice data:
* J1 A long call:
* J2 Each app you use:
  J3 Floating window:
  J4 Headsets:
  J5 Interruptions:
  J6 Tile and widget:
  J7 Only chosen apps:
  J8 Microphone choice and compatibility:
  J9 Repair buttons:
  K1 Languages:
  K2 Look:
  K3 Backup:
  K4 Reset and undo:
  K5 Convert a file:
  K6 Processes and load:
  K7 Without Shizuku:
  K8 Cable to another phone:
  K9 Microphone page:
  K10 Different microphone:
  K11 Output loudness:
  K12 Notches and formants:
  K13 Recording quality:
  K14 Backup folder:
  K15 Share a file with MicMask:
  K16 Help pages and log:
  K17 Rooted phones only:

NUMBERS
D2 what the speed test says about trained and cloned voices:
D3 delay in the call (seconds, estimated):
J1 temperature and battery at start / end:
J2 apps tested, each with ok or bad:

REPORT FROM "TEST EVERYTHING" (B1, paste it here):


PROBLEMS (copy this block for each one)
Test number:
What I did, step by step:
What happened:
What I expected:
Every time, or only sometimes:
Did the app close by itself (yes / no):
What was the last thing I tapped:
Time of day:
Name of the exported log:
How bad (blocks everything / annoying / small):

WHAT I THINK
Sound of the voices, 1 (bad) to 5 (very good):
Easy to use, 1 to 5:
What I missed or didn't understand:
Ready for release (yes / no / only after fixing test ...):
```

**If the app won't open at all:** fill in only the first part and "PROBLEMS", and write what you see on the screen. Then connect the phone to the PC with a USB cable and switch on USB debugging, so that the exact error can be read from the phone.

**Send with it:** the exported logs from `Download/MicMask` and, if you can, a screenshot or a short recording of the problem.

---

# Checklist: every single control

This part is optional and long. It lists all 636 switches, sliders, buttons and voices that have a "?" in the app, in the order of the app's pages. The tests above already use the important ones. Use the list when you want to be sure that nothing was left out.

Write `x` between the brackets if it works. If it doesn't, write `!` and a few words behind it, for example `- [!] Chorus: crackles`. Leave the brackets empty if you haven't tried it.

### Basic Voice: voices and pitch

- [ ] Voice presets
- [ ] Anonymity profiles
- [ ] Pitch
- [ ] Volume gain

### Settings: Microphone and Different microphone

- [ ] Microphone
- [ ] Simulated microphone
- [ ] Microphone gain
- [ ] Noise gate
- [ ] Lowest frequency
- [ ] Highest frequency
- [ ] Remove everything outside the range
- [ ] Removed frequencies
- [ ] Remove microphone hum
- [ ] Automatic gain
- [ ] Compressor
- [ ] Limiter
- [ ] Different microphone
- [ ] Phone microphone
- [ ] Match a recording
- [ ] Distance from the mouth
- [ ] Background hiss
- [ ] Built-in compression
- [ ] Overload distortion
- [ ] Sample rate
- [ ] Lowest frequency it hears
- [ ] Highest frequency it hears
- [ ] Tone curve
- [ ] Microphone presets

### Settings: Backup and reset

- [ ] Backup folder
- [ ] Back up every day
- [ ] Back up the voiceprint
- [ ] Reset settings
- [ ] Also delete on reset

### Recordings, covers, rhythm, talk time

- [ ] New recording
- [ ] Speak
- [ ] Voice to speak with
- [ ] Language of the text
- [ ] Read as
- [ ] Talk instead of typing
- [ ] Say it at once after talking
- [ ] Mute my own voice
- [ ] Sounds like
- [ ] Recordings to tap
- [ ] Words that play it
- [ ] Use its sound for Speak
- [ ] Speaking speed
- [ ] Library
- [ ] Text of the recording
- [ ] Check before you send
- [ ] Check each sentence first
- [ ] Quick library
- [ ] Favourite recording
- [ ] Use as a cover recording
- [ ] Speaking rhythm
- [ ] Rhythm change
- [ ] Longest delay
- [ ] Live speaking speed
- [ ] Automatic breaths
- [ ] Breath loudness
- [ ] Stutter and lisp
- [ ] Cover recordings
- [ ] Cover by itself
- [ ] Talk time
- [ ] Fill pauses with
- [ ] Fill volume
- [ ] Start after
- [ ] Longest fill
- [ ] Can fill pauses (talk time)
- [ ] Hide from speech analytics

### Phone page

- [ ] Speed profile
- [ ] Phone specs
- [ ] In use now
- [ ] Who does what
- [ ] Measure pitch at the same time
- [ ] How fast it can be
- [ ] Set up automatically
- [ ] Use the processor (CPU)
- [ ] Use the graphics chip (GPU)
- [ ] Use the AI chip (NPU)
- [ ] Test everything
- [ ] Steps
- [ ] Report
- [ ] All processes

### Settings: Privacy

- [ ] Hardware button
- [ ] Button changes the voice
- [ ] Bleep out words
- [ ] Beep instead of silence
- [ ] Standard s-sounds (hide how you say "s")
- [ ] Rebuild the voice (everything is made new)
- [ ] Background alarm
- [ ] Sounds to listen for
- [ ] Remove laughs, coughs and sighs
- [ ] Standard consonants (hide how hard you say p, t, k)
- [ ] Remove room echo (hide the room you are in)
- [ ] Standard voice quality (hide breathiness and creak)
- [ ] Standard nasality (hide how nasal you sound)
- [ ] Standard voiced consonants (hide how hard you say m, n, l, r, z)
- [ ] Standard starts and ends (hide how you start and end sounds)

### Cable to another phone

- [ ] Cable to another phone
- [ ] Optimise for calls
- [ ] Cable level
- [ ] Lowest frequency
- [ ] Highest frequency
- [ ] Peak limit
- [ ] Cable buffer
- [ ] Cable output

### Basic Voice: groups

- [ ] Emotion · Style · Condition
- [ ] Emotion
- [ ] Speaking style
- [ ] Accents (light)
- [ ] Accent
- [ ] Condition (pick several)
- [ ] Intensity
- [ ] Voiceprint protection (anti-recognition)
- [ ] Anonymity check
- [ ] Pitch & melody
- [ ] Voice source
- [ ] Resonance & timbre
- [ ] Loudness & dynamics
- [ ] Speaking rate, pauses & sound lengths
- [ ] Environment & effects
- [ ] Adjust each vowel (a e i o u)
- [ ] Adjust each formant (F1–F4)

### Basic Voice: every slider

- [ ] Noise gate
- [ ] Low cut
- [ ] Chest resonance (lows)
- [ ] Clarity (mid)
- [ ] Brightness (high)
- [ ] Growl / distortion
- [ ] Compression (dynamic range)
- [ ] Chorus
- [ ] Echo
- [ ] Delay
- [ ] Feedback
- [ ] Reverb
- [ ] Room
- [ ] Master
- [ ] Sub bass
- [ ] Lo-fi
- [ ] Boost
- [ ] Intonation range
- [ ] Vibrato depth
- [ ] Vibrato rate
- [ ] Natural vibrato (only on held sounds, drifting speed)
- [ ] Vibrato delay
- [ ] Pitch jitter
- [ ] Breathiness
- [ ] Whisper
- [ ] Roughness (shimmer)
- [ ] Vocal fry (creak)
- [ ] Falsetto
- [ ] Falsetto pitch jump
- [ ] Start of sounds (breathy ↔ hard)
- [ ] End of sounds (breathy ↔ creaky)
- [ ] Vocal effort (soft ↔ pressed)
- [ ] Harmonic richness
- [ ] Formants (vocal tract length)
- [ ] Keep natural timbre
- [ ] Vowel a: open (F1)
- [ ] Vowel a: front/back (F2)
- [ ] Vowel e: open (F1)
- [ ] Vowel e: front/back (F2)
- [ ] Vowel i: open (F1)
- [ ] Vowel i: front/back (F2)
- [ ] Vowel o: open (F1)
- [ ] Vowel o: front/back (F2)
- [ ] Vowel u: open (F1)
- [ ] Vowel u: front/back (F2)
- [ ] F1 frequency (mouth opening)
- [ ] F2 frequency (tongue position)
- [ ] F3 frequency (lips / throat)
- [ ] F4+ frequency (upper resonances)
- [ ] F1 strength
- [ ] F2 strength
- [ ] F3 strength
- [ ] F4+ strength
- [ ] Formant definition
- [ ] Nasality (blocked ↔ nasal)
- [ ] Projection / ring (~3 kHz)
- [ ] Tremolo (loudness wobble)
- [ ] Sibilance (de-ess ↔ boost)
- [ ] Speed
- [ ] Pause length
- [ ] Metallic (ring modulation)
- [ ] Ring modulation frequency
- [ ] High cut (telephone / radio)
- [ ] Low band frequency
- [ ] Mid band frequency
- [ ] Mid band Q
- [ ] High band frequency
- [ ] Noise gate release
- [ ] Compressor attack
- [ ] Compressor release
- [ ] Chorus rate
- [ ] Chorus depth
- [ ] Reverb pre-delay
- [ ] Reverb tone (dark ↔ bright)
- [ ] Sub-bass frequency
- [ ] Pitch detection minimum
- [ ] Pitch detection maximum
- [ ] Emotion pitch offset
- [ ] Intonation smoothing
- [ ] Jitter speed
- [ ] Pitch shifter grain (smaller = lower latency)
- [ ] Breath noise band
- [ ] Roughness speed
- [ ] Effort pivot frequency
- [ ] Harmonics start frequency
- [ ] F1 centre
- [ ] F2 centre
- [ ] F3 centre
- [ ] F4 centre
- [ ] Nasality frequency
- [ ] Projection frequency
- [ ] Tremolo rate
- [ ] Sibilance frequency
- [ ] Vowel length
- [ ] Consonant length
- [ ] Shortest pause
- [ ] Inflection (falling ↔ rising / question)
- [ ] Emphasis (louder = higher)
- [ ] Loudness expressiveness (flat ↔ exaggerated)
- [ ] Voice cracks

### Voiceprint protection

- [ ] McAdams warp (100% = off)
- [ ] Generic voice (erase personal timbre)
- [ ] Replace pitch habits (average pitch and range)
- [ ] Target average pitch
- [ ] Target pitch range
- [ ] A clearly different voice every session
- [ ] Random voice each session
- [ ] Irreversible (the real voice can't be reconstructed)
- [ ] Hide your microphone (random colouring each time)
- [ ] Remove background sound (hide where you are)
- [ ] Remove breaths and mouth noises
- [ ] Normalise articulation (hide your vowel habits)
- [ ] Pitch compression (hide sudden pitch changes)
- [ ] Neutral melody and loudness (hide melody and stress)
- [ ] Shuffle sound timing (hide your rhythm)
- [ ] Hide your vocal cords
- [ ] Artificial silence (the same faint noise in every pause)
- [ ] Remove “um” and “uh”
- [ ] Mask redundant voice traits
- [ ] Maximum privacy
- [ ] Shuffle pause rhythm
- [ ] Remove mains hum
- [ ] Profile strength

### AI Voice

- [ ] AI Voice
- [ ] Basic Voice
- [ ] Virtual Sound Card
- [ ] Speech
- [ ] Pitch offset
- [ ] Post effect
- [ ] Tier
- [ ] Show latency numbers
- [ ] Feature threads
- [ ] Synthesis threads
- [ ] Silence gate
- [ ] Index ratio
- [ ] Unvoiced protection
- [ ] Input noise reduction
- [ ] Noise reduction method
- [ ] Keep original
- [ ] Output noise reduction
- [ ] Index entry limit (on import)
- [ ] Vocoder
- [ ] Refinement steps
- [ ] Pitch algorithm
- [ ] HuBERT / pitch on NPU
- [ ] NPU component
- [ ] Loudness follow
- [ ] Formant
- [ ] Formant method
- [ ] Phase lock
- [ ] High-frequency restoration
- [ ] Engine
- [ ] LavaSR precision
- [ ] First-phrase buffer guard
- [ ] Fused NEON processing
- [ ] Experimental: CPU/NEON calibration (not needed by default)
- [ ] Scheduling mode
- [ ] Input backlog handling
- [ ] Pin inference to big cores (allow comparing core layouts in benchmark)
- [ ] Tighter performance hint target (ADPF)
- [ ] Fall back to NEON when NPU check falls short
- [ ] Per-voice settings
- [ ] AI anonymity profiles
- [ ] Local voices
- [ ] Blend ratio
- [ ] Extract voice
- [ ] File Voice Changing
- [ ] Text to Speech
- [ ] Include base models
- [ ] Include this voice's settings

### Virtual Sound Card

- [ ] Scene presets
- [ ] Fine tuning

### Virtual Sound Card: effects

- [ ] Cleanup
- [ ] EQ
- [ ] Dynamics
- [ ] Tone
- [ ] Space
- [ ] Output
- [ ] Noise Reduction
- [ ] De-hum
- [ ] Tube
- [ ] Dyn bass
- [ ] De-esser
- [ ] Sibilance threshold
- [ ] Sibilance freq
- [ ] Auto gain (AGC)
- [ ] Target level
- [ ] Max gain
- [ ] Speed
- [ ] Gate SC HPF
- [ ] Gate voice thr
- [ ] 15-band EQ
- [ ] Soft clip
- [ ] Limiter
- [ ] Release

### Virtual Sound Card: mixer, music, kX, JamesDSP

- [ ] Mixer
- [ ] Backing
- [ ] Keep backing track from being interrupted
- [ ] Turn off system noise suppression / echo cancellation on the other app's recording (experimental)
- [ ] Mix captured backing into the monitor too
- [ ] Send backing into the kX rack (FX bus)
- [ ] Talk-over ducking
- [ ] Voice echo
- [ ] Echo in monitor too
- [ ] kX Rack
- [ ] Advanced (JamesDSP)

### Speech

- [ ] Type to speak
- [ ] Speech models
- [ ] Recognition model
- [ ] Default voice
- [ ] Spoken language
- [ ] Translate into
- [ ] Speaker number (multi-speaker voices)
- [ ] Speed
- [ ] Pause that ends a sentence

### Sounds

- [ ] Sound Pack
- [ ] Local Audio
- [ ] Phrases
- [ ] Expressions
- [ ] Through my voice changer
- [ ] Only phrases and sounds
- [ ] Volume
- [ ] Loop when sending to mic
- [ ] Play aloud while sending to mic

### Settings: voice changing, voiceprint, run mode, other

- [ ] Voice changing settings
- [ ] Scope
- [ ] Target Apps
- [ ] Input channel
- [ ] Use only when needed
- [ ] Capture
- [ ] Noise Reduction mode
- [ ] Echo cancellation
- [ ] Live Monitor
- [ ] Monitor volume
- [ ] Never my real voice
- [ ] Panic mute
- [ ] Call takeover
- [ ] Compatibility recording
- [ ] Floating Window
- [ ] Floating ball size
- [ ] Floating ball opacity
- [ ] Control panel content scale
- [ ] Control panel opacity
- [ ] Auto half-hide at edge when collapsed
- [ ] Voiceprint mode
- [ ] Enroll voiceprint
- [ ] Delete voiceprint
- [ ] Register voiceprint (Alkove)
- [ ] Delete voiceprint (Alkove)
- [ ] Pass threshold
- [ ] Run mode
- [ ] System permission mode
- [ ] In-process audio (module)
- [ ] In-process audio target apps
- [ ] Module rescue
- [ ] Erase my voice data
- [ ] Appearance
- [ ] Logs
- [ ] Audio restore
- [ ] Stop injection
- [ ] Reset sources
- [ ] Start from
- [ ] Create voices & stay anonymous
- [ ] Model download links
- [ ] User guide
- [ ] Battery whitelist
- [ ] Backup & Restore
- [ ] About MicMask

### Settings: Appearance

- [ ] Interface language
- [ ] Light / dark
- [ ] Pure black background
- [ ] Monet colors
- [ ] Key color
- [ ] Blurred top bar
- [ ] Bottom bar style
- [ ] Wide-screen side rail
- [ ] Continuous-curvature corners
- [ ] Turn off blur in battery saver

### File Voice Changing

- [ ] Loading model
- [ ] Import models from phone
- [ ] Delete file conversion models
- [ ] Recording history
- [ ] Import to recording history
- [ ] Auto-delete recordings
- [ ] Pitch shift
- [ ] Timbre retrieval
- [ ] Retrieval mix ratio
- [ ] Unvoiced protection
- [ ] Show advanced parameters
- [ ] Speaker ID
- [ ] Chunk overlap
- [ ] Inference threads
- [ ] Past results

### Text to Speech (Chinese)

- [ ] Tone
- [ ] Speed
- [ ] Sampling temperature
- [ ] Top-K
- [ ] Top-P
- [ ] Repetition penalty
- [ ] Delete TTS models
- [ ] Favorite voices

### Music effects, contacts, per-app voices, output filter and loudness, more

- [ ] Music effects
- [ ] Pitch correction (auto-tune)
- [ ] Key
- [ ] Scale
- [ ] Retune speed (0 = robotic)
- [ ] Harmony
- [ ] Harmony voice 1
- [ ] Harmony voice 2
- [ ] Harmony voice 3
- [ ] Vocoder (robot chord)
- [ ] Vocoder note
- [ ] Vocoder chord
- [ ] Fixed pitch (robot)
- [ ] Harmony type
- [ ] Vocoder sound
- [ ] Tempo (BPM)
- [ ] Echo in time
- [ ] Looper
- [ ] Scatter
- [ ] Scatter depth
- [ ] Walkie-talkie beep
- [ ] Touch pad
- [ ] Hold
- [ ] Touch pad pitch
- [ ] Touch pad voice size
- [ ] Contacts
- [ ] Kind of voice
- [ ] Profile strength
- [ ] Per-app voices
- [ ] Emotion masking (hide your mood)
- [ ] Output filter
- [ ] Output loudness
- [ ] Maximum loudness
- [ ] Normalizer
- [ ] Compressor
- [ ] Talk first, send later
- [ ] Push to talk
- [ ] Recording quality
- [ ] Microphone processing
- [ ] Sample rate
- [ ] Bit depth
- [ ] Live output bit depth
- [ ] M4A bit rate
- [ ] Band
- [ ] Notch
- [ ] Only chosen formants
- [ ] Formant range
- [ ] Remove everything outside the band
- [ ] Output low cut (high-pass)
- [ ] Output high cut (low-pass)
- [ ] Find my best mask
- [ ] App lock
- [ ] Block screenshots
- [ ] New voice every session
- [ ] Remove filler words
- [ ] Leave out numbers and addresses
- [ ] Replace words

### Accents

- [ ] British accent
- [ ] American accent
- [ ] Scottish accent
- [ ] Irish accent
- [ ] Australian accent
- [ ] Indian accent
- [ ] French accent
- [ ] German accent

### Emotions

- [ ] Happy
- [ ] Excited
- [ ] Laughing
- [ ] Tender
- [ ] Flirty
- [ ] Grateful
- [ ] Moved
- [ ] Calm
- [ ] Relieved
- [ ] Confident
- [ ] Determined
- [ ] Smug
- [ ] Playful
- [ ] Curious
- [ ] Confused
- [ ] Surprised
- [ ] In awe
- [ ] Scared
- [ ] Anxious
- [ ] Worried
- [ ] Sad
- [ ] Crying
- [ ] Disappointed
- [ ] Guilty
- [ ] Pleading
- [ ] Shy
- [ ] Angry
- [ ] Furious
- [ ] Irritated
- [ ] Disgusted
- [ ] Contemptuous
- [ ] Bored
- [ ] Serious
- [ ] Sinister

### Speaking styles

- [ ] Shouting
- [ ] Screaming
- [ ] Whisper
- [ ] Soft-spoken
- [ ] ASMR
- [ ] Public speech
- [ ] Newsreader
- [ ] Radio host
- [ ] Sports commentator
- [ ] Customer service
- [ ] Storyteller
- [ ] Ghost story
- [ ] Theatrical
- [ ] Sing-song
- [ ] Baby talk
- [ ] Commanding
- [ ] Lecturing
- [ ] Formal
- [ ] Casual chat
- [ ] Uptalk
- [ ] Monotone
- [ ] Lazy drawl
- [ ] Hurried
- [ ] Slow & deliberate

### Conditions

- [ ] Cold / blocked nose
- [ ] Sore throat
- [ ] Hoarse
- [ ] Lost voice
- [ ] Strained voice
- [ ] Feverish & weak
- [ ] Nauseous
- [ ] Shivering
- [ ] Out of breath
- [ ] Talking while running
- [ ] Wheezing
- [ ] Exhausted / sleepy
- [ ] Just woke up
- [ ] After crying
- [ ] Drunk
- [ ] Smoker's voice
- [ ] Voice breaking (puberty)
- [ ] Elderly tremor
- [ ] Hypernasal
- [ ] Mouth full / mumbling
- [ ] Wearing a mask
- [ ] Stutter
- [ ] Lisp
- [ ] Wet lisp

### Ready-made voices, anonymity profiles and scenes

- [ ] Original
- [ ] Male→Female
- [ ] Loli
- [ ] Mature female
- [ ] Female→Male
- [ ] Uncle
- [ ] Monster
- [ ] Robot
- [ ] Telephone
- [ ] Natural female
- [ ] Natural male
- [ ] Child
- [ ] Elderly
- [ ] Happy
- [ ] Sad
- [ ] Angry
- [ ] Whisper
- [ ] Metallic robot
- [ ] Radio
- [ ] Alien
- [ ] Demon
- [ ] Chipmunk
- [ ] Giant
- [ ] Underwater
- [ ] Megaphone
- [ ] Cave
- [ ] Space helmet
- [ ] Walkie-talkie
- [ ] Choir
- [ ] Robot singer
- [ ] Auto-tuned pop
- [ ] Light
- [ ] Balanced
- [ ] High
- [ ] Phone line
- [ ] Flat robot
- [ ] Deep
- [ ] Ghost whisper
- [ ] Unlinkable
- [ ] Maximum
- [ ] Natural woman (soft)
- [ ] Natural woman (bright)
- [ ] Natural woman (alto)
- [ ] Young woman
- [ ] Queen
- [ ] Drama queen
- [ ] Ice queen
- [ ] Royal queen
- [ ] Evil queen
- [ ] Sweetheart queen
- [ ] Husky queen
- [ ] Rebuilt voice
- [ ] Irreversible
- [ ] Anonymous woman
- [ ] Cute & anonymous
- [ ] Soft & sweet
- [ ] Warm & anonymous
- [ ] Gentle & anonymous
- [ ] Original
- [ ] KTV
- [ ] Singing
- [ ] MC shout
- [ ] Mic Blast
- [ ] Streamer
- [ ] Hall
