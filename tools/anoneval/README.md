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

## Run

Build the app's debug classes first (`./gradlew :app:compileDebugKotlin`), then:

```
tools/anoneval/run.sh                # every profile
tools/anoneval/run.sh slots,phone    # only profiles whose name contains one of these
```

The script writes WAV samples of speakers 0 and 5 to `$MICMASK_EVAL/out/`, so you can listen to them.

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

## Over a 3G call (`call/call.sh`)

Measures anonymity and intelligibility together: every profile goes through Android's own AMR encoder and decoder (on the emulator), then CAM++ names the speaker and the small Vosk English model writes down the words. CAM++ learns each speaker from three unchanged calls over the same codec. `call.sh` lists what it needs.

Partial results (2026-12-14, AMR-NB 12.2 kbit/s; the other profiles and codecs have not been scored):

| profile | top1% | link% | words misheard % |
|---|---|---|---|
| unchanged | 98 | 100 | 13 |
| Light | 17 | 50 | 46 |
| Anonymous (shown as "Balanced") | 6 | 31 | 90 |

Vosk was trained on ordinary voices, so the last column says how much harder a changed voice is for a machine, not how much a person misses.
