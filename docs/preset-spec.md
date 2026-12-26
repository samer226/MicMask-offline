# MicMask preset format (v2) and `.mvscp` preset packages

> Chinese first, English below.

## Chinese

### 1. Preset JSON (UserPreset)

| Key | Type | Description |
|---|---|---|
| `v` | number | Version. `1` up to test11, `2` written from test12. |
| `name` | string | Preset name (≤ 24 characters). |
| `mode` | number | `1` = normal voice changing, `2` = virtual sound card. |
| `semis` | number | Pitch (semitones, −24…24, only meaningful for normal voice changing). |
| `fx` | array | Effect chain parameters (FxChain, currently 48). Missing ones are filled with neutral values, extra ones dropped. |
| `card` | object | **New in v2, only for sound card presets**, see the table below. |

`card`：

| Key | Description |
|---|---|
| `modBak` | Parameters recorded when a module card was turned off (`fxmod_<first parameter index>` → comma-separated values). Whether a module card is on / off is determined by `fx` itself (off = the module's parameters are at neutral values); turning the module on again after applying can return to these values. |
| `jdsp` | The full JamesDSP settings (same as `jdsp_card` in the app: `on` master switch, `rv`/`rp` reverb, `bo`/`bg` dynamic bass, `to`/`td` tube, `lt`/`lr` limiter, `pg` output gain, `lo` Liveprog switch, `ln` script name, `lp` script body). |
| `kxOn` | kX master switch (the floating mixer follows it). |
| `kx` | Reference to the current rack: `name` name, `sig` structure signature, `file` path of the corresponding external file, `state` per plugin `{id, p: parameter array, m: 0 run / 1 bypass / 2 mute}`, `pins` pinned to the home page (`pgm:parameter index` separated by `|`, empty slots left blank). |
| `files` | Referenced external files: `{kind: "kx" | "liveprog", path, name, sha256, size}`. |

**Structure signature `sig`**: the first 32 hex digits of the SHA-256 of the concatenated `id`, `g` (GUID), `n` (instance name) and `c` (connections) of every plugin in the saved rack JSON. Parameters and bypass are not included, so the same .kx with changed parameters after import still counts as the same rack.

**Backward compatibility**: there is no `card` when reading v1; applying a v1 sound card preset turns JamesDSP off (other JamesDSP parameters untouched), turns kX off, and clears the module backups. v1 text codes can still be imported as before.

### 2. Text share code

`MICMASK-PRESET:` + Base64URL (UTF-8 JSON). The padding `=` is optional. A text code **carries no external file content**: `jdsp.lp` (Liveprog body) is left empty, and for kX only `sig` and `state` are kept.

When importing a text code:
- kX: if this device has a rack with the same `sig`, it is selected and the parameters / bypass / pins are written back; otherwise it shows "Missing external file xxx, the module has been turned off" and turns kX off.
- Liveprog: if the current script on this device or a file in the private directory `jdsp/liveprog/` has the same `sha256`, it is bound; otherwise the same message is shown and Liveprog is turned off (the rest of JamesDSP works as usual).

### 3. .mvscp preset package

A zip file with the extension `.mvscp`, share MIME `application/octet-stream` (the file name keeps `.mvscp`). The old suffix `.mkx` exported by test12 is the same zip structure and is still accepted on import (importing from a file detects by content, external open / share routes by the `.mvscp` or `.mkx` suffix).

```
preset.json        {"mkx": 1, "app": "MicMask", "preset": <preset JSON v2>}
files/kx/<name>.kxrack      kX rack (rack JSON saved by the app, including the imported copy p0)
files/liveprog/<script name>     Liveprog (EEL2) script
```

- `preset.card.files[*].path` is a relative path under `files/`; `sha256` / `size` are written from the actual content at packing time.
- At packing time `jdsp.lp` is left empty and the body goes into `files/liveprog/`.
- The share dialog shows the "Bundle external files" switch only for presets that reference external files; off = text code, on = .mvscp (system share through FileProvider).

**Package read validation** (if any check fails the whole package is rejected):
- Whole package ≤ 8 MB; entries ≤ 32; each file ≤ 4 MB by actual decompressed bytes.
- Entry names can only be `preset.json` or safe relative paths under `files/`: they cannot start with `/`, contain `\`, `:` or control characters, and no segment may be empty, `.` or `..` (against zip slip).
- If the `mkx` version key (old name kept, unchanged) is higher than this app supports, reject and prompt to upgrade.
- Every file listed in `files` that is in the package must match its SHA-256; files not packed are handled as "missing external file".

**Rebinding after import**:
- kX: a rack with the same `sig` already on this device is used directly; otherwise the `.kxrack` in the package is imported as a new set (same names get `(2)`, `(3)`… appended), and a copy is stored by SHA-256 in the private directory `presets/ext/`, so it can still be found when this preset is applied later.
- Liveprog: extracted to the private directory `jdsp/liveprog/` (same names get `(2)` appended, identical content is not stored twice), and the body is inlined back into the JamesDSP settings.

### 4. Entry points

- Preset bar "Import" → "Import from clipboard" / "From file (.mvscp)" (old .mkx and .txt containing a share code are still silently accepted).
- System "Open with / Share" to MicMask: `.mvscp` (and old `.mkx`) → import preset; `.mkxs` → skin; `.kx` / `.kxrack` → kX rack.
- Multi-select "Share" in the kX rack list exports `.kxrack`, which can be imported back with "Import rack" (the file picker filters by .kx / .kxrack).

---

## English

### 1. Preset JSON (UserPreset)

| Key | Type | Meaning |
|---|---|---|
| `v` | number | Version: `1` up to test11, `2` since test12. |
| `name` | string | Preset name (≤ 24 chars). |
| `mode` | number | `1` = basic voice changer, `2` = virtual sound card. |
| `semis` | number | Pitch in semitones (−24…24, basic mode only). |
| `fx` | array | Effect-chain parameters (FxChain, currently 48). Missing values are filled with neutral defaults; extra values are dropped. |
| `card` | object | **New in v2, sound-card presets only** (see below). |

`card`:

| Key | Meaning |
|---|---|
| `modBak` | Values remembered when a module card was switched off (`fxmod_<first index>` → comma-separated numbers). Whether a module is on is decided by `fx` (off = neutral values); this lets the module come back to the preset's values when switched on again. |
| `jdsp` | Full JamesDSP settings (same as the in-app `jdsp_card`: `on`, `rv`/`rp` reverb, `bo`/`bg` bass, `to`/`td` tube, `lt`/`lr` limiter, `pg` post gain, `lo` Liveprog on, `ln` script name, `lp` script text). |
| `kxOn` | kX master switch (the floating mixer follows it). |
| `kx` | Current rack reference: `name`, `sig` structure signature, `file` external file path, `state` per plugin `{id, p: params, m: 0 run / 1 bypass / 2 mute}`, `pins` home-pinned params (`pgm:index` joined with `|`, empty slots left blank). |
| `files` | Referenced external files: `{kind: "kx" | "liveprog", path, name, sha256, size}`. |

**Structure signature `sig`**: the first 32 hex digits of SHA-256 over each plugin's `id`, `g` (GUID), `n` (instance name) and `c` (connections) in the saved rack JSON. Parameters and bypass are excluded, so a rack imported from the same `.kx` and then tweaked is still the same rack.

**Backward compatibility**: v1 has no `card`. Applying a v1 sound-card preset switches JamesDSP off (other JamesDSP values unchanged) and kX off, and clears module backups. v1 text codes still import.

### 2. Text share code

`MICMASK-PRESET:` + Base64URL of the UTF-8 JSON (with or without `=` padding). A text code **does not carry external file contents**: `jdsp.lp` is emptied and kX keeps only `sig` and `state`.

On import:
- kX: if a local rack has the same `sig`, it is selected and its params / bypass / pins are written back; otherwise the app shows "Missing external file xxx; that module was turned off" and kX is switched off.
- Liveprog: bound if the current script or a file in the private `jdsp/liveprog/` folder has the same `sha256`; otherwise the same notice is shown and Liveprog is turned off (the rest of JamesDSP still applies).

### 3. `.mvscp` package

A zip file with the `.mvscp` extension, shared as `application/octet-stream` (the file name keeps `.mvscp`). The older `.mkx` extension written by test12 has the same zip layout and is still imported ("From file" detects it by content; Open with / Share routes both `.mvscp` and `.mkx`).

```
preset.json                {"mkx": 1, "app": "MicMask", "preset": <preset JSON v2>}
files/kx/<name>.kxrack     kX rack (the app's saved rack JSON, including the imported copy p0)
files/liveprog/<script>    Liveprog (EEL2) script
```

- `preset.card.files[*].path` is relative to `files/`; `sha256` / `size` are computed from the packed content.
- When packing, `jdsp.lp` is emptied and the script text goes into `files/liveprog/`.
- The share dialog shows the "Bundle external files" switch only for presets that reference external files: off = text code, on = `.mvscp` shared through FileProvider.

**Validation on read** (the whole package is rejected if any check fails):
- Package ≤ 8 MB; ≤ 32 entries; each file ≤ 4 MB of actual decompressed bytes.
- Entry names must be `preset.json` or a safe relative path under `files/`: no leading `/`, no `\`, `:` or control characters, and no empty, `.` or `..` segment (zip-slip protection).
- A newer `mkx` version key (old name kept) than the app supports is rejected with an "update the app" notice.
- Every file listed in `files` that is present must match its SHA-256; files that are not packed are treated as missing.

**Re-binding after import**:
- kX: an existing local rack with the same `sig` is reused; otherwise the packed `.kxrack` is imported as a new rack (name suffixed `(2)`, `(3)`… on clashes) and a copy is kept by SHA-256 in the private `presets/ext/` folder so the preset can be applied again later.
- Liveprog: extracted to the private `jdsp/liveprog/` folder (`(2)` suffix on name clashes, identical content stored once) and inlined back into the JamesDSP settings.

### 4. Entry points

- Preset bar "Import" → "From clipboard" / "From file (.mvscp)" (still silently accepts legacy `.mkx` and `.txt` files containing a share code).
- System "Open with / Share" to MicMask: `.mvscp` (and legacy `.mkx`) → preset; `.mkxs` → skin; `.kx` / `.kxrack` → kX rack.
- Multi-select "Share" in the kX rack list exports `.kxrack` files, which "Import rack" reads back (the file picker still filters for .kx / .kxrack).
