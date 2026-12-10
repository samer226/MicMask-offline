# audiodiag: MicMask audio injection diagnostic tool

A standalone debug app (package name `com.taocrypt.micmask.audiodiag`) for troubleshooting cases where MicMask's injection channel
(the `AudioPolicy` injection track) cannot be created on some devices / systems. It was originally written for `createAudioTrackSource` throwing `UnsupportedOperationException: Cannot create AudioTrack`
on OnePlus devices running Android 17 (API 37).

It does not affect the release build: it has its own package name, and CI (`.github/workflows/build.yml`) builds only `:app`, not this module.
This tool does not record audio and never plays anything audible (the test track writes only 20 ms of silence).

## What it tests (audiodiag-2)

Through Shizuku, it launches `ShellDiag` with `app_process` as the shell user (uid 2000), the same way MicMask starts its own injection process, and runs about 48 tests in turn, each with a 15 s timeout.
At the **top** of the report is a summary of "combinations that work": those whose injection track initialized successfully (`STATE_INITIALIZED`), and where after `play()` writing 20 ms of silence returned >0 and `playState=PLAYING`.
Combinations that initialized but whose write/playback misbehaved are listed separately (`PART`), followed by a usage comparison, the control items and per-round statistics. The full details come below.

### Identity

- `PKG`: this package's own package context (`createPackageContext(this package)`) wrapped in a `ShellContext` (package name spoofed as `com.android.shell`, same as audiodiag-1 / what MicMask uses now).
- `SH`: SRVR style. `systemContext.createPackageContext("com.android.shell", CONTEXT_IGNORE_SECURITY)` as the base,
  `AttributionSource.Builder(2000).setPackageName("com.android.shell")`, and on API 34+ also `setPid(myPid)`.

The identity is used for `AudioPolicy.Builder(ctx)` (and the matching `AudioManager`) and for `AudioTrack.Builder.setContext`.

### mix

| Tag | Rule |
|---|---|
| `UID` | `MIX_ROLE_INJECTOR` + `RULE_MATCH_UID(target uid)` (the WeChat uid, or this app's uid if WeChat is not installed; what MicMask uses now) |
| `PRE5` | `MIX_ROLE_INJECTOR` + `CAPTURE_PRESET` 1/5/6/7/9 |
| `TUID` / `TPRE5` | Same as above but with `setTargetMixType(MIX_TYPE_RECORDERS)` |
| `SRVR` | SRVR style: `MIX_ROLE_INJECTOR` + `CAPTURE_PRESET` DEFAULT/MIC/CAMCORDER/VOICE_RECOGNITION/VOICE_COMMUNICATION/UNPROCESSED/VOICE_PERFORMANCE, excluding itself and this app's uid (`excludeMixRule(RULE_MATCH_UID, uid)`, or `addMixRule(RULE_EXCLUDE_UID, uid)` if that is missing) |

All use `ROUTE_FLAG_LOOP_BACK`.

### Naming

- `ATTR-SYS` / `ATTR-USG`: build only the `AudioAttributes`, using reflective `setSystemUsage(USAGE_VIRTUAL_SOURCE)` and the public `setUsage(USAGE_VIRTUAL_SOURCE)` respectively, to see which one is rejected.
- `APP-MEDIA`, `S-MEDIA`, `S-MEDIA-PKG`, `S-MEDIA-SH`: controls, a plain `USAGE_MEDIA` track (app process / shell with no Context / with PKG / with SH).
- `SRC-<identity>-<mix>-<format>`: `AudioPolicy.createAudioTrackSource(mix)`.
- `MAN-<identity>-<mix>-<path>-<usage>-<performance>-<buffer>-<format>`: build the injection track by hand, bypassing `createAudioTrackSource`
  (`USAGE_VIRTUAL_SOURCE` + `addTag("addr=<mix registration>")`; the track format is taken from `mix.getFormat()`, with IN_MONO replaced by OUT_MONO).
  - Identity: `SH`, `PKG`, or crossed `SHxPKG` (policy SH, track PKG) / `PKGxSH`
  - Path: `CTOR` the old constructor (no Context, cannot set the performance mode), `BLD` Builder without Context, `BLDCTX` Builder + `setContext`
  - usage: `SYS` reflective `setSystemUsage`, `USG` public `setUsage` (audiodiag-1 had only the latter)
  - Performance: `LL` `PERFORMANCE_MODE_LOW_LATENCY`, `NO` `PERFORMANCE_MODE_NONE`, `DEF` not set
  - Buffer: `CB` compact `max(minBuf, 2×10ms frames)`, `MIN` = `minBuf`

Formats: `48s16` 48k stereo 16-bit, `48m16` 48k mono 16-bit, `48mi16` mix uses `CHANNEL_IN_MONO`, `16m16` 16k mono, `48sF` 48k stereo float.

Groups (labelled before each item in the report): A `createAudioTrackSource` (11 items), B SRVR replica (SH + SRVR mix + BLDCTX + compact buffer, SYS/USG × LL/NO),
C same as B with the PKG identity, D same as B with the UID rule, E crossed identities, F track creation path, G buffer/performance, H format, I the old audiodiag-1 MAN items (compared against setUsage after fixing usage).

Each item records success/failure, the full exception, the mix `getFormat()`, the attrs' usage / systemUsage / tags, track state / performanceMode / playState / write return value / routing;
on failure or partial success it appends the lines of `logcat -d -v threadtime -t 2000` since the start of that item that match `AudioFlinger|AudioPolicy|APM_|AudioTrack|AudioHardening|audio_hw|AudioSystem|AudioAttributes`.

The report header contains the device model, SoC, Android version / SDK, ROM fingerprint (`ro.build.fingerprint`, `ro.build.display.id`),
Shizuku version and uid, the shell permission check, `myAttributionSource()`, the AttributionSource of both the PKG and SH identities, whether `setSystemUsage` / `excludeMixRule` exist,
and the hardening-related state from `dumpsys audio`.

### Optional: temporarily disable audio hardening and test again

When ticked, this **temporarily changes a system setting**: it records the hardening state from `dumpsys audio` → runs
`cmd audio set-enable-hardening disable` → tests all combinations again → runs `cmd audio set-enable-hardening enable` to restore, whether or not it succeeded. If the app is killed midway through the diagnosis and cannot restore, the next time you open this app it runs enable automatically.

Note: the restore always runs `enable`. If the device was originally in `disable` or `throw` mode, it will be `enable` afterwards; check the "state before disabling" (关闭前状态) line in the report and adjust it yourself.

## Usage

1. Install the APK (same signature as MicMask).
2. Turn on Shizuku and start the service; open this app, tap "开始诊断" (Start diagnosis), allow it in the Shizuku authorization dialog that pops up, then tap "开始诊断" again.
3. Keep the screen on and this app in the foreground, and wait 2-4 minutes (about double if you ticked the disable-hardening re-test) until "诊断结束" (Diagnosis finished) is shown; the report returns to the top and shows the summary.
4. Tap "分享 txt" (Share txt) to send the report to the developer (or "复制" (Copy), or "保存到 Download" (Save to Download) to write it to `Download/MicMask/`).

## Build

```sh
./gradlew :audiodiag:assembleRelease -PsigningProps=<signing.properties>
```

When building on aarch64 Linux with a replacement aapt2, the release resource optimization step may produce an empty package (no AndroidManifest.xml in the APK);
add `-Pandroid.enableResourceOptimizations=false`.

## Acknowledgements

audiodiag-2's SH identity (`com.android.shell` package context + `ShellIdentityContext`), the SRVR-style mix (multiple CAPTURE_PRESETs + excluded uid),
and the idea of building the injection track by hand first (`setSystemUsage(USAGE_VIRTUAL_SOURCE)`, low-latency performance mode, compact buffer) and falling back to `createAudioTrackSource`
come from [SR-Voiceover-Roulette](https://github.com/assdazz/SR-Voiceover-Roulette--) (`ShizukuVirtualMicService.java`),
MIT license, Copyright (c) 2026 ChiZhou (迟昼). The adapted code is in `src/main/kotlin/com/taocrypt/micmask/audiodiag/SrvrStyle.kt`, whose file header carries the full MIT license text.
