# Translation models for Speech mode

`convert.py` turns Mozilla's Firefox translation models (marian `.bin`, int8) into two ONNX graphs per direction. The weights are taken over unchanged. `pack.py` puts the four directions into `MicMask-translation-1.zip`, the file that users import.

    python convert.py model.bin vocab.spm out/fren fr en 1.0 https://github.com/mozilla/firefox-translations-models/tree/main/models/tiny/fren
    python pack.py out MicMask-translation-1.zip

Needs numpy and onnx. Sources (MPL-2.0): `models/tiny/fren`, `models/tiny/enfr`, `models/base-memory/aren`, `models/base-memory/enar` of https://github.com/mozilla/firefox-translations-models. The other sizes there have the same shape but weren't tried.

Shape of a direction:

- `enc.onnx`: `ids` int64 [1,S] (SentencePiece ids and the end sign 0) → `k1 v1 k2 v2 …`, the keys and values for the decoder.
- `dec.onnx`, one step: `prev` int64 [1,1] (-1 at the first step), `pos` int64 [1], `s` float32 [layers,1,D] (zeros at the first step) and the outputs of `enc.onnx` → `logits` [1,V], `s2` (the next `s`). Id 0 ends the sentence. Id 1 (unknown) is never chosen.
- `vocab.spm`, `info.json` (languages, source, SHA-256).

On a PC set `session.x64quantprecision` to 1, otherwise processors without VNNI calculate int8 models wrongly.

## Quality

BLEU on FLORES-200 devtest, the likeliest next piece each time (no beam search), int8:

| Direction | sentences | converted | published by Mozilla |
|---|---|---|---|
| French → English | 1012 | 41.4 | 43.8 |
| English → French | 1012 | 48.0 | 48.5 |
| Arabic → English | 1012 | 38.8 | 38.3 |
| English → Arabic | the first 837 | 30.4 | 29.8 |

Mozilla's numbers were probably made with beam search and another scoring setup, so a difference of a point or two says little.

Everyday sentences mostly come out right. Typical mistakes: times ("half past three" became "six heures et demie"), polite and familiar "you" mixed up, a short question in front of a longer sentence left out (the app therefore translates sentence by sentence).
