## In short

- **To make a voice:** on the Basic page tap **＋ New profile**, start from the ready-made voice that is closest, change one slider at a time, then tap **Save changes to ★**.
- **To be anonymous:** start from an anonymity profile (🛡), not from a normal voice. Changing only the pitch does not hide you.
- **For phone calls:** start from **Light** 🛡. Stronger profiles hide you better, but the words get hard to understand over a call. Try one with a friend before you rely on it.
- **The phone's own dialer can't be changed.** MicMask works in apps that use the microphone (internet calls), not in normal SIM calls. See "Phone calls (3G / UMTS)" below for ways around it.

## Make your own voice

1. **Create a profile.** Tap **＋ New profile**, type a name and choose where to start. "Current settings" keeps what you have now; a ready-made voice starts clean.
2. **Set the height first.** Move **Pitch**. Deeper: −3 to −6. Higher: +4 to +8.
3. **Then the size of the speaker.** Open **Resonance & timbre** and move **Formants (vocal tract length)**: left = bigger and more male, right = smaller, younger or more female. ±2 to ±3 stays believable. If a big pitch change sounds like a chipmunk or a giant, raise **Keep natural timbre**.
4. **Add character, a little at a time.** Breathiness, roughness, vocal effort, intonation range or an emotion. 10–30 % is usually enough.
5. **Listen.** Hold the record button, say the same sentence every time and play it back, or turn on Live Monitor **with headphones**. Compare with the last version, then change one more thing.
6. **Save.** Tap **Save changes to ★**. Long-press a ★ profile to copy it as a code, rename or delete it.

These are starting points, not tuned by ear:

| To sound like | Start from | Then adjust |
|---|---|---|
| A deeper man | Natural male | Pitch −4, formants −2 |
| A woman | Natural female | Pitch +5 to +7, formants +2, a little breath |
| An older person | Elderly | Intonation range 80 %, roughness 35 % |
| A calm announcer | Original | Pitch −2, intonation range 80 %, compression 40 % |
| Nobody in particular | Balanced 🛡🛡 | **Target average pitch** far from your own |

Single formants (**F1–F4**) are for fine work. F1 and F2 make the vowels: beyond ±4, "ee" may turn into "ih". F3 and F4 carry personal colour and can move further without hurting the words.

## Stay anonymous

A recogniser, and a person who knows you, go by several things at once. Change all of them:

| What gives you away | What hides it |
|---|---|
| Your usual pitch and melody | **Replace pitch habits** at 100 %, with a target pitch far from your own |
| The shape of your throat and mouth | **McAdams warp** (115–135 % or 65–85 %) plus **Formants** ±2 to ±3 |
| The same disguise every time | **A clearly different voice every session**, or **Random voice each session** at 40 % or more |
| Your mood | **Emotion masking** at 100 % |
| Your words, accent, pauses and favourite phrases | Only you: short, plain sentences, spoken slower than usual |
| Background sounds | A quiet room, and **Noise gate** around −50 dB |

1. Load an anonymity profile and tap **＋ New profile** with "Current settings" to make your own copy.
2. Move **Target average pitch** (under "Advanced") away from your own. The bigger the move, the harder you are to recognise.
3. Run the **Anonymity check** below the profiles. Below 0.20 is good; 0.35 or more means you would still be recognised.
4. **Avoid leaks of your real voice.** Use live mode (Shizuku), start MicMask *before* the call, and don't stop it until you have hung up. In Normal mode the other side can also hear you directly.
5. For the strongest protection use **Speech mode**: it types what you say and a synthetic voice reads it out, so your own voice is never sent.

## Phone calls (3G / UMTS)

**What a 3G call does to a voice.** A normal call keeps only about 300–3400 Hz and squeezes it to 12 kbit/s or less. HD voice keeps about 50–7000 Hz. Deep bass, air, whispering and fine effects are lost, so a disguise that sounds fine in your headphones can turn into mush on the other end.

**How to get a changed voice into a phone call.** Android sends a SIM call's microphone straight to the modem, where no app can change it. These ways avoid that:

1. **Call through an internet-calling app that can dial normal phone numbers.** MicMask changes the voice in that app as usual, and the person you call answers on their ordinary phone. The calling service knows your account and number.
2. **Use two phones.** The first runs MicMask with Live Monitor on. Connect its headphone output to the headset-microphone input of the second phone with a suitable adapter cable, and make the call on the second phone. *This has not been tested with this build.*
3. **Record, then play.** In Normal mode record a sentence and play the changed version next to the second phone. It needs no cable, but it is slow. Speak out of range of the second phone's microphone.

**What we measured.** 52 sentences spoken by 26 people went through a profile and then through a 3G speech codec (AMR, 12.2 kbit/s). One program tried to name the speaker, another tried to write down the words. Guessing the speaker would be right 4 % of the time.

| Profile | Speaker named correctly | Two calls matched to the same person | Words misheard |
|---|---|---|---|
| No change | 98 % | 100 % | 13 % |
| Light 🛡 | 17 % | 50 % | 46 % |
| Balanced 🛡🛡 | 6 % | 31 % | 90 % |

So there is a trade-off: the better the disguise, the fewer words get through. The word program was made for ordinary voices, so people may well understand more than it did, but nobody has tested that with listeners yet. The other profiles were not measured over a call.

**To be understood:**

- Speak slowly and clearly, and leave short gaps.
- Leave out whisper, reverb, echo, chorus, metallic sound and distortion. They do not survive the call codec well.
- Keep the output below the point where it crackles; +3 dB volume gain is plenty.
- Say numbers and names twice.

## What MicMask cannot hide

- **Your phone number, SIM, account and location.** The network and the service see them whatever your voice sounds like.
- **What you say and how you say it.**
- **Everything from stronger tools.** Our numbers come from one recogniser and recordings of 26 people reading English. Other software, or someone who knows you well, may do better. No profile is a guarantee.

Don't use a changed voice to pretend to be a real person or to deceive someone, and check your local rules before recording calls.

## What every vocal feature does

Tap a group to open it. The line under each name shows the lowest and highest setting. The same texts are behind the **?** next to each slider.
