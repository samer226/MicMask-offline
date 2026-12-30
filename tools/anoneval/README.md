# Offline anonymity evaluation

Measures how well the basic-mode voice changer hides who is speaking. It runs on a PC, never in the app.

For each profile in `Cand.kt`, two recordings of each of 26 speakers are processed as two separate sessions. The script then checks both with CAM++, the speaker recogniser the app's anonymity meter uses, and reports:

| column | meaning | chance level |
|---|---|---|
| meter / p90 | similarity between the changed voice and the original (the in-app meter) | – |
| top1% | how often the recogniser names the right speaker from the changed voice | 4 % |
| EER% | equal error rate of that test | 50 % |
| link% | how often session A of a speaker is matched to session B of the same speaker | 4 % |
| f0med / f0sd | output pitch across speakers | – |

## Setup

Put this in a folder next to the repo, `../MicMask-eval`, or point `MICMASK_EVAL` at it:
- `dl/campplus.onnx`: the CAM++ speaker model the app imports.
- `dl/jflac.jar`: FLAC decoder.
- `dl/ort.jar`: ONNX Runtime for Java.
- `data/LibriSpeech/dev-clean-2/`: the LibriSpeech dev-clean subset, 26 speakers.
- For `presets`: `dl/vosk.jar`, `dl/jna.jar` and `dl/vosk/vosk-model-small-en-us-0.15` (the misheard-words score, as in `call/`).

## Run

Build the app's debug classes first (`./gradlew :app:compileDebugKotlin`), then:

```
tools/anoneval/run.sh                # every profile
tools/anoneval/run.sh slots,phone    # only profiles whose name contains one of these
tools/anoneval/run.sh presets       # every built-in voice at Light / Medium / Strong, with the undo attack
tools/anoneval/run.sh presets 0-3,52  # only these entries of VoicePresets.ALL (by index)
tools/anoneval/run.sh codebook VoiceShapes.kt 256  # learns core/…/VoiceShapes.kt again (the sound shapes of "Rebuild the voice")
```

The script writes WAV samples of speakers 0 and 5 to `$MICMASK_EVAL/out/`, so you can listen to them.

## Every built-in voice, with an undo attack (2026-12-15, `run.sh presets`)

Each voice at Light / Medium / Strong. 26 speakers, one test sentence each (up to 16 s), CAM++ names the speaker from 26 enrolled ones (guessing: 4 %).

- **plain**: the changed voice as it is.
- **undo**: an attacker who knows the profile's settings and the suspect's real average pitch runs the exact inverse through the same engine (pitch back, formants back, McAdams 1/α, per-formant shifts back). What cannot be known stays: per-session random draws, Unlinkable's voice choice, Irreversible's secret per-phrase changes and replaced detail, and anything that destroys information (whisper, reverb, distortion, vocoder).
- **shields** (the app shows these): from the worse of the two. 🛡🛡🛡🛡 ≤ 15 %, 🛡🛡🛡 ≤ 25 %, 🛡🛡 ≤ 40 %, 🛡 ≤ 70 %, ○ above.
- **words misheard**: Vosk small English on the changed voice (unchanged: 10 %). It is made for ordinary voices, so it says how much harder a voice is for a machine, not what a person misses.

One speaker is about 4 points, and Irreversible's secret draws differ from run to run, so differences under ~10 points are noise. Not listened to.

| profile | Light: plain / undo | Medium: plain / undo | Strong: plain / undo | shields L / M / S | words misheard L / M / S |
|---|---|---|---|---|---|
| Original | 100 / 100 % | 100 / 100 % | 100 / 100 % | ○ / ○ / ○ | 10 / 10 / 11 % |
| Male→Female | 54 / 100 % | 15 / 100 % | 15 / 100 % | ○ / ○ / ○ | 14 / 25 / 41 % |
| Loli | 15 / 100 % | 8 / 100 % | 4 / 100 % | ○ / ○ / ○ | 27 / 62 / 94 % |
| Mature female | 81 / 100 % | 46 / 100 % | 12 / 100 % | ○ / ○ / ○ | 12 / 19 / 29 % |
| Female→Male | 42 / 100 % | 19 / 100 % | 12 / 100 % | ○ / ○ / ○ | 13 / 19 / 42 % |
| Uncle | 19 / 100 % | 15 / 100 % | 4 / 100 % | ○ / ○ / ○ | 16 / 42 / 81 % |
| Monster | 15 / 100 % | 8 / 69 % | 4 / 19 % | ○ / 🛡 / 🛡🛡🛡 | 68 / 100 / 100 % |
| Robot | 100 / 100 % | 96 / 96 % | 92 / 92 % | ○ / ○ / ○ | 15 / 21 / 29 % |
| Telephone | 100 / 100 % | 100 / 100 % | 100 / 100 % | ○ / ○ / ○ | 11 / 13 / 14 % |
| Natural female | 54 / 92 % | 19 / 77 % | 19 / 46 % | ○ / ○ / 🛡 | 19 / 33 / 52 % |
| Natural woman (soft) | 54 / 73 % | 35 / 42 % | 31 / 38 % | ○ / 🛡 / 🛡🛡 | 22 / 34 / 43 % |
| Natural woman (bright) | 58 / 73 % | 31 / 54 % | 23 / 58 % | ○ / 🛡 / 🛡 | 19 / 31 / 38 % |
| Natural woman (alto) | 77 / 69 % | 27 / 46 % | 19 / 46 % | ○ / 🛡 / 🛡 | 21 / 30 / 36 % |
| Young woman | 50 / 58 % | 31 / 42 % | 19 / 42 % | 🛡 / 🛡 / 🛡 | 24 / 37 / 51 % |
| Queen | 77 / 85 % | 50 / 54 % | 42 / 62 % | ○ / 🛡 / 🛡 | 19 / 30 / 35 % |
| Drama queen | 62 / 38 % | 27 / 38 % | 15 / 31 % | 🛡 / 🛡🛡 / 🛡🛡 | 40 / 74 / 87 % |
| Ice queen | 58 / 69 % | 12 / 50 % | 12 / 46 % | 🛡 / 🛡 / 🛡 | 22 / 41 / 51 % |
| Royal queen | 73 / 73 % | 19 / 46 % | 12 / 35 % | ○ / 🛡 / 🛡🛡 | 34 / 64 / 81 % |
| Evil queen | 42 / 38 % | 15 / 15 % | 15 / 12 % | 🛡 / 🛡🛡🛡 / 🛡🛡🛡 | 50 / 86 / 96 % |
| Sweetheart queen | 54 / 65 % | 27 / 42 % | 23 / 31 % | 🛡 / 🛡 / 🛡🛡 | 25 / 42 / 57 % |
| Husky queen | 69 / 62 % | 23 / 38 % | 27 / 35 % | 🛡 / 🛡🛡 / 🛡🛡 | 32 / 54 / 59 % |
| Natural male | 58 / 100 % | 23 / 96 % | 8 / 88 % | ○ / ○ / ○ | 15 / 18 / 25 % |
| Child | 35 / 100 % | 15 / 100 % | 8 / 92 % | ○ / ○ / ○ | 17 / 39 / 65 % |
| Elderly | 85 / 96 % | 58 / 92 % | 35 / 85 % | ○ / ○ / ○ | 22 / 32 / 48 % |
| Happy | 100 / 100 % | 92 / 100 % | 81 / 100 % | ○ / ○ / ○ | 13 / 18 / 22 % |
| Sad | 81 / 88 % | 65 / 77 % | 42 / 77 % | ○ / ○ / ○ | 23 / 32 / 42 % |
| Angry | 100 / 100 % | 92 / 96 % | 81 / 96 % | ○ / ○ / ○ | 12 / 13 / 19 % |
| Whisper | 88 / 88 % | 35 / 35 % | 31 / 31 % | ○ / 🛡🛡 / 🛡🛡 | 25 / 72 / 85 % |
| Metallic robot | 92 / 92 % | 81 / 81 % | 73 / 73 % | ○ / ○ / ○ | 20 / 32 / 33 % |
| Radio | 100 / 100 % | 100 / 100 % | 96 / 96 % | ○ / ○ / ○ | 12 / 14 / 15 % |
| Alien | 62 / 100 % | 23 / 100 % | 4 / 81 % | ○ / ○ / ○ | 17 / 47 / 86 % |
| Demon | 15 / 77 % | 8 / 54 % | 0 / 27 % | ○ / 🛡 / 🛡🛡 | 67 / 99 / 100 % |
| Chipmunk | 15 / 100 % | 15 / 100 % | 0 / 96 % | ○ / ○ / ○ | 30 / 68 / 93 % |
| Giant | 4 / 38 % | 4 / 31 % | 0 / 4 % | 🛡🛡 / 🛡🛡 / 🛡🛡🛡🛡 | 97 / 100 / 100 % |
| Underwater | 96 / 96 % | 92 / 92 % | 88 / 88 % | ○ / ○ / ○ | 37 / 69 / 94 % |
| Megaphone | 96 / 96 % | 92 / 92 % | 77 / 77 % | ○ / ○ / ○ | 14 / 20 / 26 % |
| Cave | 85 / 85 % | 65 / 65 % | 54 / 54 % | ○ / 🛡 / 🛡 | 91 / 97 / 98 % |
| Space helmet | 100 / 100 % | 100 / 100 % | 100 / 100 % | ○ / ○ / ○ | 13 / 17 / 21 % |
| Walkie-talkie | 92 / 92 % | 77 / 77 % | 69 / 69 % | ○ / ○ / 🛡 | 19 / 26 / 30 % |
| Choir | 100 / 100 % | 81 / 81 % | 31 / 31 % | ○ / ○ / 🛡🛡 | 29 / 66 / 95 % |
| Robot singer | 58 / 58 % | 12 / 12 % | 12 / 12 % | 🛡 / 🛡🛡🛡🛡 / 🛡🛡🛡🛡 | 55 / 94 / 95 % |
| Auto-tuned pop | 100 / 100 % | 100 / 100 % | 100 / 100 % | ○ / ○ / ○ | 15 / 19 / 23 % |
| Light | 65 / 69 % | 31 / 62 % | 19 / 69 % | 🛡 / 🛡 / 🛡 | 19 / 38 / 61 % |
| Balanced | 50 / 62 % | 15 / 54 % | 12 / 58 % | 🛡 / 🛡 / 🛡 | 49 / 82 / 91 % |
| High | 27 / 73 % | 23 / 38 % | 15 / 19 % | ○ / 🛡🛡 / 🛡🛡🛡 | 95 / 98 / 98 % |
| Phone line | 46 / 58 % | 15 / 35 % | 15 / 35 % | 🛡 / 🛡🛡 / 🛡🛡 | 52 / 85 / 92 % |
| Flat robot | 31 / 62 % | 8 / 31 % | 15 / 12 % | 🛡 / 🛡🛡 / 🛡🛡🛡 | 59 / 88 / 92 % |
| Deep | 23 / 62 % | 12 / 46 % | 4 / 35 % | 🛡 / 🛡 / 🛡🛡 | 73 / 91 / 95 % |
| Ghost whisper | 19 / 100 % | 4 / 69 % | 4 / 42 % | ○ / 🛡 / 🛡 | 49 / 88 / 95 % |
| Maximum | 8 / 58 % | 4 / 23 % | 12 / 15 % | 🛡 / 🛡🛡🛡 / 🛡🛡🛡 | 87 / 94 / 98 % |
| Unlinkable | 8 / 19 % | 12 / 15 % | 12 / 15 % | 🛡🛡🛡 / 🛡🛡🛡 / 🛡🛡🛡 | 85 / 87 / 88 % |
| Irreversible | 38 / 46 % | 19 / 19 % | 8 / 27 % | 🛡 / 🛡🛡🛡 / 🛡🛡 | 54 / 82 / 93 % |
| Anonymous woman | 35 / 58 % | 15 / 31 % | 31 / 15 % | 🛡 / 🛡🛡 / 🛡🛡 | 37 / 67 / 83 % |
| Cute & anonymous | 19 / 42 % | 19 / 19 % | 8 / 8 % | 🛡 / 🛡🛡🛡 / 🛡🛡🛡🛡 | 62 / 89 / 92 % |
| Soft & sweet | 31 / 35 % | 23 / 23 % | 23 / 8 % | 🛡🛡 / 🛡🛡🛡 / 🛡🛡🛡 | 53 / 88 / 93 % |
| Warm & anonymous | 15 / 19 % | 8 / 15 % | 12 / 12 % | 🛡🛡🛡 / 🛡🛡🛡 / 🛡🛡🛡🛡 | 60 / 88 / 94 % |
| Gentle & anonymous | 27 / 27 % | 12 / 23 % | 15 / 19 % | 🛡🛡 / 🛡🛡🛡 / 🛡🛡🛡 | 51 / 80 / 89 % |

Second run of three profiles (2026-12-17, after a fix to the pitch centre behind Intonation and Emotion masking; Irreversible does not use it, so its change is noise). The app shows the worse of the two runs:

| profile | Light: plain / undo | Medium: plain / undo | Strong: plain / undo | shields in the app | words misheard L / M / S |
|---|---|---|---|---|---|
| Unlinkable | 12 / 19 % | 12 / 27 % | 12 / 27 % | 🛡🛡🛡 / 🛡🛡 / 🛡🛡 | 86 / 87 / 87 % |
| Irreversible | 27 / 42 % | 23 / 27 % | 12 / 27 % | 🛡 / 🛡🛡 / 🛡🛡 | 54 / 81 / 92 % |
| Cute & anonymous | 23 / 38 % | 19 / 15 % | 8 / 15 % | 🛡 / 🛡🛡🛡 / 🛡🛡🛡 | 60 / 84 / 95 % |

The other profiles that use Intonation (queens, natural female voices, Soft & sweet, Gentle) have not been measured again.

What it shows:
- Pitch shifts, formant shifts and the McAdams warp are fully reversible: Male → female, Cute girl, Chipmunk, Natural male fool the recogniser as they are and are recognised 88–100 % of the time once undone. The older anonymity profiles drop to 1–2 shields for the same reason (Balanced: 15 % → 54 % at Medium; Ghost whisper 4 % → 69 %).
- What destroys information holds: Unlinkable (the attacker can't know the session's voice), the irreversible mode (Irreversible, Warm, Cute, Soft & sweet, Gentle: about as well recognised after the attack as before), and the heavy effects (Giant, Robot singer, Evil queen), which also take most of the words.
- Warm & anonymous is the best trade measured: 🛡🛡🛡 already at Light, where 60 % of words are misheard by the machine. Anonymous woman is the clearest of the protective profiles (67 % at Medium, 🛡🛡).
- Light strength is usually weak against the attack; Medium is the sweet spot for the irreversible profiles (Strong adds little).

### Linking sessions, and the newer controls (2026-12-15, `run.sh`, Medium strength, 8 s per session)

| profile | top1% | link% |
|---|---|---|
| unchanged | 100 | 100 |
| Balanced (anon preset, random 40 %) | 19 | 77 |
| Unlinkable | 15 | 23 |
| Irreversible | 17 | 50 |
| Anonymous woman | 15 | 42 |
| Cute & anonymous | 15 | 42 |
| Soft & sweet | 17 | 38 |
| Warm & anonymous | 12 | 38 |
| Gentle & anonymous | 17 | 27 |
| irreversible control alone | 56 | 50 |
| mic colouring / background removal / breath gate alone | 98–100 | 100 |
| articulation 50 % / 100 % alone | 100 / 98 | 100 |
| Balanced + articulation 50 % | 19 | 69 |
| Balanced + all four (mic, background 70 %, breath, articulation 50 %) | 13 | 46 |

The four newer controls alone don't fool CAM++ on clean audiobook recordings: they target what it does not measure here (one microphone and room per reader, no breaths in the data). Added to a profile they make sessions harder to link (77 → 46 %). Balanced sessions link more often than in the older table below (77 % vs 38 %): the corrected pitch-habit mapping now gives the same person the same pitch every session. Unlinkable is unchanged at 23 %.

The full output is in `$MICMASK_EVAL/presets-2026-12-15.txt` and `link-2026-12-15.txt`. The older tables below were measured before the formant-engine rewrite and the pitch-habit fix (2026-12-14/15).

## Output filter bands (2026-12-16, `run.sh bands`, 26 test sentences: one = 4 points)

cut = "Remove everything outside the band", soft = the normal filter. Informed = reference recordings through the same band.

| profile | band (Hz) | naive% | informed% | undo + informed% | misheard words% |
|---|---|---|---|---|---|
| unchanged | full | 100 | 100 | – | 10 |
| unchanged | 300-3400 cut | 54 | 88 | – | 27 |
| unchanged | 700-1900 soft | 85 | 92 | – | 23 |
| unchanged | 700-1900 cut | 8 | 42 | – | 100 |
| unchanged | 800-1900 cut | 4 | 27 | – | 100 |
| unchanged | 700-1500 cut | 8 | 38 | – | 100 |
| unchanged | 1000-2000 cut | 4 | 23 | – | 100 |
| unchanged | 1000-1800 cut | 8 | 31 | – | 100 |
| unchanged | 1200-1800 cut | 8 | 31 | – | 100 |
| Unlinkable | full | 12 | 12 | 23 | 88 |
| Unlinkable | 300-3400 cut | 8 | 15 | 4 | 97 |
| Unlinkable | 700-1900 cut | 0 | 4 | 4 | 100 |
| Unlinkable | 1000-2000 cut | 12 | 4 | 0 | 100 |
| Unlinkable | 1200-1800 cut | 4 | 4 | 0 | 100 |
| Irreversible | full | 8 | 15 | 23 | 86 |
| Irreversible | 300-3400 cut | 8 | 19 | 12 | 100 |
| Irreversible | 700-1900 cut | 4 | 8 | 5 | 100 |
| Irreversible | 1000-2000 cut | 4 | 0 | 14 | 100 |
| Irreversible | 1200-1800 cut | 4 | 4 | 0 | 100 |

- The cut alone mostly breaks a recogniser that has never seen such a band (85 → 8 %). An attacker who filters their own references gets 23–42 % back, so it is an addition to a profile, not a replacement.
- On top of Unlinkable or Irreversible the narrow bands end up at 0–14 %, around guessing (4 %).
- 100 % misheard words comes from one small model (vosk-small-en). Do not read it as "nobody understands it". Emotion recognition: next section.

## Other software against the mask (2026-12-16, `run.sh dump`, then `attack.py`)

`run.sh dump` writes every test recording through 11 voice setups, `attack.py` lets other programs loose on them: two more speaker recognisers (TitaNet-L, ResNet152), Whisper large-v3-turbo, and emotion detection. "+max" = Settings → Privacy → Maximum privacy on top of the voice, Medium strength. Only the emotion part has been run to the end so far.

Emotion: EmoDB, 535 sentences by 10 German actors, 7 emotions (guessing: 14 %), openSMILE eGeMAPS + linear SVM, always tested on a speaker it never heard. Normal = trained on unchanged speech, retrained = trained on speech masked the same way.

| voice | normal detector | retrained detector |
|---|---|---|
| unchanged | 64 % | 64 % |
| unchanged +max | 26 % | 53 % |
| Natural woman | 35 % | 68 % |
| Natural woman +max | 19 % | 54 % |
| Irreversible | 34 % | 62 % |
| Irreversible +max | 27 % | 50 % |
| Warm & anonymous | 39 % | 60 % |
| Warm & anonymous +max | 24 % | 49 % |
| Unlinkable | 16 % | 40 % |
| Unlinkable +max | 13 % | 45 % |
| Unlinkable +max, 700–1900 cut | 13 % | 40 % |

A detector made for ordinary speech drops to guessing with Unlinkable. One trained on this very mask keeps 40–54 %: tempo, pauses and loudness still carry mood. Only Speech mode and the ready-made phrases send none of that.

Setup: Python 3.12 with `pip install sherpa-onnx soundfile scikit-learn opensmile`; in `$MICMASK_EVAL/dl2/`: `nemo_en_titanet_large.onnx` and `wespeaker_en_voxceleb_resnet152_LM.onnx` (sherpa-onnx speaker models), `x_whisper/sherpa-onnx-whisper-turbo/`, and EmoDB unpacked to `x_emodb/`.

## Output loudness (2026-12-17)

Settings → Output loudness on an unchanged voice. Same 535 EmoDB sentences and detectors as above, all sentences of a person as one session in random order. EmoDB's recording level was adjusted per sentence (anger comes out no louder than calm), so **typical differences were put back by us** (anger +10 dB, joy +7, fear +4, disgust +1, boredom −2, sadness −6, ±2 dB at random): an assumption, not data. The detector gets every setting at the same average level, as an app's automatic gain would deliver it. Calm speech at −26 dBFS.

| maximum | normalizer | compressor | anger above calm | normal detector | retrained detector | level of speech |
|---|---|---|---|---|---|---|
| off | off | off | 9.9 dB | 73 % | 73 % | −23 dBFS |
| −3 dB | off | off | 8.4 dB | 71 % | 74 % | −24 |
| −6 dB | off | off | 6.6 dB | 69 % | 74 % | −24 |
| −10 dB | off | off | 3.8 dB | 64 % | 73 % | −25 |
| −15 dB | off | off | 0.8 dB | 56 % | 69 % | −28 |
| **−20 dB** | off | off | −0.5 dB | 53 % | 71 % | −31 |
| −25 dB | off | off | −0.6 dB | 50 % | 68 % | −36 |
| −30 dB | off | off | −0.6 dB | 50 % | 65 % | −41 |
| off | light | off | 5.3 dB | 65 % | 69 % | −18 |
| off | **strong** | off | 2.1 dB | 57 % | 69 % | −18 |
| off | off | 30 % | 6.1 dB | 69 % | 74 % | −21 |
| off | off | 60 % | 2.4 dB | 62 % | 74 % | −22 |
| off | off | **100 %** | 1.2 dB | 54 % | 72 % | −27 |
| −20 dB | strong | off | −0.8 dB | 47 % | 68 % | −32 |
| off | strong | 100 % | 0.4 dB | 42 % | 68 % | −26 |
| −10 dB | strong | 100 % | 0.4 dB | 42 % | 68 % | −27 |
| **−20 dB** | **strong** | **100 %** | −0.6 dB | 43 % | 67 % | −31 |

- Bold = marked "best for anonymity" in the app. Differences of 3–4 points are noise. Below −20 dB there is little more to gain, only less loudness.
- Quiet voice (calm speech at −35 dBFS): −20 dB alone only gets from 77 to 65 %, because little reaches the ceiling; with the strong normalizer and 100 % compressor 47 %. Loud voice (−20 dBFS): −20 dB alone 55 %, all three 45 %.
- CAM++ named 26 of 26 people in every row: loudness settings do not hide who is speaking.
- A detector trained on sound changed the same way keeps 64–74 %: melody and voice quality carry mood too.

## Results (2026-12-13, 26 speakers; one speaker = about 4 points, so small differences are noise)

| profile | meter | top1% | EER% | link% |
|---|---|---|---|---|
| unchanged | 1.00 | 100 | 2 | 100 |
| unchanged, phone band 300–3400 / 300–3000 / 250–2600 Hz | 0.72 | 98 / 98 / 96 | 4 | 100 |
| unchanged, emotion masking | 0.68 | 90 | 9 | 92 |
| Anonymous (anti-voiceprint) preset, random voice 40 % | 0.30 | 27 | 40 | 38 |
| a clearly different voice every session (voice slots) | 0.27 | 25 | 42 | 23 |
| Unlinkable preset (slots + emotion masking + 300–3400 Hz) | 0.16 | 10 | 44 | 23 |

What these numbers mean:
- Narrowing the band to phone quality barely affects the recogniser.
- Random jitter alone does little to stop two sessions being linked.
- Picking one of five well-separated voices per session works better.
- The harness's own slot draw reached 12–15 % link in earlier rounds. That gap is within the noise for 26 speakers and depends on how often both sessions land on the same slot (about 1 in 5).

These numbers were measured before the formant engine was rewritten (2026-12-14) and have not been repeated since.

## Standard s-sounds and Rebuild the voice (2026-12-20)

26 LibriSpeech speakers, one new recording each; CAM++ knows them from two unchanged ones. Words: Vosk small English, whole recording.

| setting | words misheard % | speaker named % (guess 4) |
|---|---|---|
| unchanged | 10 | 100 |
| Standard s-sounds | 10 | 100 |
| pitch replaced (165 Hz) | 27 | 35 |
| Rebuild the voice | 27 | 42 (earlier runs: 35, 38) |
| Rebuild + pitch replaced | 48 | 4 |
| Rebuild + pitch replaced, natural timbre kept | 28 | 19 (earlier runs: 8, 19) |

- One shape for the whole spectrum instead of three parts: 50 % misheard, 12 % named. Without any rounding to shared shapes 16 % were misheard, so the new tone and noise themselves cost little.
- One speaker is 4 points and there is one recording each: ±3 speakers is noise.
- Vosk copes with rebuilt voices (21 %) and with resonances moved up 5 semitones (25 %), not with both (56 %). The spectra of both versions are equally close to the original's, so this may be the recogniser's limit; nobody has listened yet.

Profile "Rebuilt voice" (`run.sh presets 52`, two runs; the worse one counts):

| strength | named, plain % | named after undo % | words misheard % |
|---|---|---|---|
| Light | 12 / 15 | 12 / 12 | 31 / 32 |
| Medium | 4 / 8 | 12 / 12 | 43 / 45 |
| Strong | 8 / 4 | 8 / 8 | 47 / 49 |

Again on 2026-12-23, after the fix to "Standard consonants" (see the next section), one run: Light 12 % named, 12 % after undo, 30 % misheard; Medium 8 / 12 / 35 %; Strong 4 / 8 / 42 %. The shields stay at the worst of the three runs.

## Room echo, voice quality, nasality, voiced consonants (2026-12-23)

Same speakers and recognisers as in the section above. Each control alone at 100 %, nothing else changed:

| setting | words misheard % | speaker named % (guess 4) |
|---|---|---|
| unchanged | 10.6 | 100 |
| Remove room echo | 11.5, 11.9 | 100 |
| Standard nasality | 11.5 | 100 |
| Standard voiced consonants | 11.3 | 100 |
| these three together | 11.6, 12.5 | 100 |
| Standard voice quality | 18.9 | 90 |
| "Mask redundant voice traits" as it was, two runs | 52, 54 | 71, 60 |
| the same with Standard nasality / Standard voiced consonants / room echo | 56 / 58 / 54 | 63 / 65 / 69 |
| the same with the first two (as it is now) / with all three | 59 / 53 | 60 / 62 |

"Mask redundant voice traits" draws its sound timing anew in every run, so ±3 points there are noise: the two new controls cost it at most a few points. That it costs so many words at all was not known before.

None of them hides anybody on its own: each takes one clue away. How far that works, as the spread between the 26 speakers (standard deviation of their averages over two recordings, 8 s each, once the control has learned the voice):

| clue | before | after |
|---|---|---|
| nose, 250 Hz next to F1 (vowels with F1 above 450 Hz) | 5.0 dB | 2.4 dB |
| nose, 950 Hz next to F1 (vowels with F2 above 1500 Hz) | 4.9 dB | 3.8 dB |
| voiced consonants, level under the vowel beside them | 2.2 dB | 1.6 dB |
| first harmonic next to the second (breathy or creaky) | 3.9 dB | 1.1 dB |

Two of the 26 speakers creak in 18 % and 47 % of their voiced frames (pitch under 0.65 of their median), the others in 1.6 % on average. With Standard voice quality the tone goes on at the last normal pitch there. Without that, words were 17 % misheard and 98 % of the speakers named; keeping the speaker's resonances more exactly (18 % / 88 %) or leaving the first harmonic alone (18 % / 92 %) made no difference beyond noise.

Room echo, recordings put into simulated rooms (the direct sound, then a diffuse tail; 13 speakers, 12 sentence ends). "Away from dry" is the average difference of 20 band levels to the recording without the room:

| room: time to fall 60 dB, direct sound over echo | tail 100–250 ms after a word | vowels | away from dry | words misheard % |
|---|---|---|---|---|
| none | −50 → −52 dB | −0.1 dB | 0 → 0.8 dB | 10.6 → 11.5, 11.9 |
| 0.5 s, +8 dB (living room, phone in the hand) | −27 → −40 dB | −1.1 dB | 4.2 → 3.2 dB | 13.9 → 13.6 |
| 0.9 s, 0 dB (bare room, speakerphone) | −14 → −26 dB | −2.4 dB | 9.9 → 6.0 dB | 21.6 → 23.7 |

Simulated rooms only, no recordings from real ones. The control hides the room, it does not make words clearer. Nobody has listened yet.

Time per 10 ms of sound on the PC (one thread): resonance shift 0.65 ms, room echo 0.63, nasality 0.65, voiced consonants 0.85, voice quality 0.79, all four together 0.91, Rebuild 0.89.

"Standard consonants" used to turn down vowels whose pitch the tracker had lost (one vowel frame in six): 2223 of 2826 such frames by more than 2 dB, 4.5 dB on average. Loud, dark frames now count as voice: 262 of 2822, 0.5 dB. "Rebuilt voice" uses that control and was measured again: see its table above.

## Laughs, coughs, sneezes, sighs (2026-12-20)

CED-tiny (int8) on the last second, every 0.25 s; 46 ESC-50 recordings (not in this repository), 3 s each between two 3 s pieces of LibriSpeech. Removed: the middle half of every second that is loud
and has less than 6 % "Speech". Energy removed: laughs 85 %, coughs 89 %, sneezes 91 %, breaths and sighs 97 %; speech lost 3.0 %, the same with everything 16 dB quieter. The model's own "laughter" and "cough" scores alone found only a third.
Measured with the logic of `SoundEar`, rewritten in Python.

## Bleeping out words (2026-12-20)

The 3.3 M English keyword spotter (int8, three splits per word, 8 paths, boost 1.5, threshold 0.1) on 30 recordings, 23 words of six letters and more:
21 of 24 caught, 4 false alarms in 4 minutes. With short everyday words ("there", "could") and one split per word: 68 %. From the start of a word to the answer: median 0.75 s, at most 1.09 s, so the microphone
is held back 1.2 s. Check of the result: of 20 words Vosk heard before, 1 was left; of 391 other words 43 were lost or changed.

## Background alarm (2026-12-27)

The sound recogniser of the app (CED-tiny, 527 AudioSet classes) looks at the last 2 s every second, on a PC. A sound counts from `min` in two of the last three looks or `sure` in one (`Telltale` in `speech/SoundAlarm.kt`).
Eight sounds of `assets/sfx` (train, siren, dog, baby, car, motorbike, phone, doorbell):

| Level against the voice | Noticed |
| --- | --- |
| alone | 8 of 8 |
| as loud | 7 of 8 |
| 10 dB quieter | 7 of 8 |
| 20 dB quieter | 2 of 8 |

360 s of clean speech: no false alarm. 81 clips of people laughing, coughing, humming, singing or imitating animals: 12 false alarms, mostly bells (class "Mantra") and music. Rain counted as traffic; 18 of 20 ring tones counted as music as well.
With looks every 0.5 s a sound is noticed 0.5–2 s after it starts when it is as loud as the voice, and 0.5–5 s when it is 10 dB quieter, which is longer than the 1.2 s the voice is held back.
Bells were only made by computer (2 of 6 noticed); there were no recordings of calls to prayer or aircraft. Not measured on a phone.

## "Optimise for calls" (2026-12-20)

What the cable mode sends, through AMR-NB 12.2 kbit/s (the encoder and decoder that come with Windows), 7 LibriSpeech speakers of 9 s each, Light strength. Pitch and resonances are the median change from before to after the codec;
the last two columns are the louder side outside the band (60 or 100 to 3400 Hz, or the narrower band set), compared with the voice.

| voice | option | pitch st | F1 / F2 / F3 st | outside, sent dB | outside, after the call dB |
|---|---|---|---|---|---|
| unchanged | off / on | 0.00 / 0.00 | +0.3 −0.1 −0.5 / 0.0 0.0 −0.1 | −22 / −67 | −28 / −50 |
| Rebuilt voice | off / on | 0.00 / 0.00 | −0.2 0.0 −0.4 / −0.1 −0.2 −0.5 | −26 / −67 | −33 / −49 |
| Balanced | off / on | 0.00 / 0.00 | +0.3 −0.1 −0.2 / −0.2 0.0 0.0 | −22 / −62 | −27 / −47 |
| Cute | off / on | 0.00 / 0.00 | −0.5 −0.3 −0.4 / +0.1 −0.3 −0.3 | −24 / −74 | −31 / −48 |
| Rebuilt, own band 700–1900 | on | 0.00 | +0.1 0.0 +0.1 | −66 | −38 |
| Balanced, own band 300–3000 | on | 0.00 | −0.1 −0.1 −0.1 | −68 | −33 |

The last step before the cable (`CableFeed`: level and clock drift) keeps what is outside the band at −75 dB for 100–3400 and 700–1900 Hz and −78 dB for 80–6400 Hz, at 0, −30 and −50 dB level and at up to 0.3 % speed change (three recordings
of the rebuilt voice). The first version scaled 16-bit samples and dropped samples: −46 dB at −30 dB level, −28 dB at −50 dB, −31 dB while correcting the clock.

The noise outside a narrow band comes from the codec. Not covered: the cable, the second phone's own processing, HD voice, a real network.

## Over a 3G call (`call/call.sh`)

Measures anonymity and intelligibility together: every profile goes through Android's own AMR encoder and decoder (on the emulator), then CAM++ names the speaker and the small Vosk English model writes down the words. CAM++ learns each speaker from three unchanged calls over the same codec. `call.sh` lists what it needs.

Partial results (2026-12-14, AMR-NB 12.2 kbit/s; the other profiles and codecs have not been scored):

| profile | top1% | link% | words misheard % |
|---|---|---|---|
| unchanged | 98 | 100 | 13 |
| Light | 17 | 50 | 46 |
| Anonymous (shown as "Balanced") | 6 | 31 | 90 |

Vosk was trained on ordinary voices, so the last column says how much harder a changed voice is for a machine, not how much a person misses.

## Speaking rhythm (2026-12-28, `rhythm.py`, `run.sh rhythm`)

Can a program tell who speaks from timing alone: pauses, speed, how long sounds are held? It gets no pitch and no sound colour. 26 LibriSpeech speakers, six recordings each (consecutive sentences, no sentence twice), read English. Half of a speaker's recordings are known, the others have to be named; every split is tried. Guessing: 4 %. ± is the spread between the splits.

| setting | attacker knows the real voice | knows recordings of the changed voice | the same, one recording only |
|---|---|---|---|
| unchanged | 73 ± 6 % | 73 ± 6 % | 61 ± 7 % |
| Shuffle sound timing 50 % | 72 % | 69 % | 56 % |
| Shuffle sound timing 100 % | 71 ± 6 % | 73 ± 6 % | 60 ± 8 % |
| Shuffle pause rhythm | 75 ± 7 % | 76 ± 7 % | 61 ± 8 % |
| Speaking rhythm, Rhythm change 25 % | 62 ± 7 % | 69 ± 7 % | 59 ± 8 % |
| Rhythm change 50 % | 41 ± 7 % | 64 ± 7 % | 49 ± 8 % |
| Rhythm change 100 % | 28 ± 8 % | 58 ± 7 % | 47 ± 10 % |
| Rhythm change 100 % + Shuffle sound timing 100 % | 28 ± 9 % | 63 ± 7 % | 50 ± 8 % |
| Cloned AI voice (MeanVC2, one female voice), nothing else on | 16 ± 4 % | 47 ± 7 % | 34 ± 8 % |

- Longest delay was 1.5 s in the "Rhythm change" rows. Live speech can only be held back, so without that delay there is little to hide with.
- The two shuffles alone do nothing that shows here. They still take away the exact length of single sounds, which this attack doesn't look at.
- Stretching the sounds more strongly was simulated as well (up to 1.5 s of delay): 65–68 %. Not built.
- An attacker with better tools (a trained network, the words as text) will do better than this one.

The same recordings with the speaker recogniser CAM++ (`run.sh voiceprint <folder> in,clone`; three recordings of each speaker known, three to name):

| voice | attacker knows the real voice | knows recordings of the changed voice |
|---|---|---|
| unchanged | 100 %, EER 0.0 % | 100 %, EER 0.0 % |
| cloned AI voice | 5 %, EER 44.9 % | 50 %, EER 32.1 % |

Only this one cloned voice was measured. Trained (RVC) voices weren't: there was no voice file on the PC.
