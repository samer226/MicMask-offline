# MicMask module: system permissions + in-process audio (Magisk / KernelSU / APatch)

> Since 2.0 the same module (the id is still `micmask_privapp`; just flash over the old one to upgrade) also provides **in-process audio (Zygisk, arm64)**; see the end of this file.

For devices that are **rooted but whose shell lacks `MODIFY_AUDIO_ROUTING`** (for example some Xiaomi Android 11 phones,
where the log says in Shizuku / ROOT mode "this ROM's shell does not have the MODIFY_AUDIO_ROUTING permission").

After flashing, MicMask is mounted as a privileged system app (`/product/priv-app/MicMask`) and obtains `MODIFY_AUDIO_ROUTING` and `CAPTURE_AUDIO_OUTPUT`
through `privapp-permissions`. Once the app detects that it has these two permissions,
**System permission mode** appears under "Settings → Run mode": the injection service runs directly inside the app process, and neither Shizuku nor su is needed.

Without the module the app is not granted these two permissions, and Shizuku / ROOT / Normal mode are completely unaffected.

## Building the module

```bash
bash tools/magisk-module/build.sh      # → build/micmask-privapp-module.zip
```

The zip **does not contain the APK**. When flashing, `customize.sh` uses `pm path` to find the MicMask installed on the phone and copies its APK into the module,
so that the system copy has the same signature as the installed app (with a signature mismatch the system wipes the app data at boot).

## Installation

1. Install MicMask normally first (the module copies this installed APK).
2. In the Magisk / KernelSU / APatch manager, "Install from storage" `micmask-privapp-module.zip`.
3. Reboot the phone. Open MicMask → "Settings → Run mode"; if "System permission mode" appears, it worked (it is turned on automatically the first time it is detected).
   Some systems need **one more reboot** before the privileged permissions reach the installed app.
4. When you first start voice changing, allow MicMask to use the microphone (system permission mode records the real mic inside the app process).

## Files

| Path | Purpose |
| --- | --- |
| `system/product/etc/permissions/privapp-permissions-com.taocrypt.micmask.xml` | Grants `MODIFY_AUDIO_ROUTING`, `CAPTURE_AUDIO_OUTPUT` |
| `system/product/etc/sysconfig/micmask-hiddenapi-whitelist.xml` | Hidden API whitelist for system apps (`AudioSystem.setA11yServicesUids` etc.) |
| `customize.sh` | When flashing, copies the installed APK to `priv-app/MicMask/` and extracts the native libraries to `lib/<arch>/` |
| `META-INF/...` | Standard Magisk installer entry |

On devices without a `/product` partition, `customize.sh` automatically puts these under `system/priv-app` and `system/etc/...` instead.

## Whether privileges survive app updates

- **A normal update over the existing install (same signature) keeps them.** After flashing the module, the app in `/data` becomes an "updated version of a system app",
  and the system grants the privileged permissions according to the priv-app system copy; later installs of new versions over it work the same way.
- Since build 4, when flashing, `customize.sh` generates `privapp-permissions-*.xml` from the privileged permissions the installed app **actually requests**
  (requested permissions from `dumpsys package` ∩ those in `pm list permissions -f` whose protection level includes privileged, plus the three static ones; if they cannot be obtained, the static XML in the zip is used),
  so when the app adds privileged permissions later, just re-flash the module; a missing whitelist entry will no longer hang the boot on devices with `ro.control_privapp_permissions=enforce`.
- **A package with a different signature cannot be installed** (for example replacing a self-built debug package with the release one): the system refuses the update. To change signatures, remove the module, reboot, uninstall the app, then install.
- "Uninstall updates" falls back to the copy in the module (the version at the time you flashed it); to uninstall MicMask completely, **first remove the module in the manager and reboot**, then uninstall the app.
- To make the system copy catch up with a new version (optional): re-flash the module after updating the app and reboot.

## Acknowledgements

The `META-INF` installer entry and the directory layout of `system/product/etc/permissions` follow
the `systemless-overlay-module` of [VirtuMic](https://github.com/IndiTheo/VirtuMic) (MIT License,
Copyright (c) 2026 IndiTheo and IndiDevs); see `NOTICE.md` at the repository root.

## In-process audio (Zygisk, module 2.0)

This does not use AudioPolicy injection: only inside the processes of the apps you tick (a whitelist), Zygisk loads a small backend that hooks audio recording reads
and fills the voice changed by MicMask straight into the recording data they read. It suits devices where AudioPolicy injection is taken over by the system / game, crosstalks, or has concurrent recordings muted.

- Zygisk must be enabled in the manager: Magisk's Zygisk; on KernelSU / APatch install Zygisk Next (or an equivalent). arm64 only, Android 10-16.
- After rebooting, open MicMask → "Settings → Run mode": "In-process audio (module)" appears (turned on automatically the first time it is detected); then tap "In-process audio target apps" and tick apps (none are selected by default).
  **Apps that are already running only load it after a restart.** When the whitelist is empty, Zygisk is not in effect, or the shared channel cannot be opened, voice changing automatically falls back to AudioPolicy injection and logs the reason.
- Ticking a game shows an anti-cheat risk warning: in-process audio loads code into the game process.

### How it works

| Part | Purpose |
| --- | --- |
| `post-fs-data.sh` | Early in boot, creates `/dev/micmask/{pcm,stat,targets.txt,status}` and applies the SELinux label `micmask_shm` |
| `sepolicy.rule` | `micmask_shm` (`mlstrustedobject`): zygote / apps / shell may read, write and map it, with one line each for the magisk / su / ksu root domains |
| `service.sh` | Every 3 s syncs the whitelist to `/data/adb/micmask/` (restored after reboot) and to the module directory (the loader's fallback copy) |
| `zygisk/arm64-v8a.so` | Loader: unloads immediately if not on the whitelist; MicMask itself only sets the environment variable `MICMASK_ZYGISK`; a whitelisted process mmaps the shared channel, closes the fd, and loads the backend by fd |
| `lib/arm64-v8a/libmicmask_zyg.so` | Backend: ShadowHook hooks `AudioRecord::read` (required), AAudio and OpenSL ES (best effort); lets the real mic through when the heartbeat exceeds 500 ms or the feed is off |
| `native/` | The source of the above; `prepare_deps.py` downloads ShadowHook v2.0.1 and `zygisk.hpp` with sha256 pinned in `deps.lock.json` |
| `licenses/` | ShadowHook (MIT), zygisk.hpp (ISC), GlassMic (GPL-3.0, source of the structural reference and adapted code) |

The writing side is in MicMask's injection service (the shell process of Shizuku / ROOT, or the app process in system permission mode), which writes shared memory through JNI,
so in-process audio does not need `MODIFY_AUDIO_ROUTING`. Build: `bash tools/magisk-module/build.sh` (needs the NDK; `MM_REQUIRE_ZYGISK=1` in CI).

## Boot-hang rescue and boot diagnostics (module build 4, since 2.1.4-alpha.5)

| File | Purpose |
| --- | --- |
| `post-fs-data.sh` | Judges the previous boot; rotates and keeps the last 4 boot diagnostics; automatic downgrade; captures logcat (level W and above + boot-related tags, 1 MB×3) / dmesg (2 MB) in the background with a time limit, 240 s each |
| `service.sh` | Boot watchdog, heartbeat and stage timestamps, collects the Zygisk stage markers; calls `diag-export.sh` 120 s after boot completes |
| `diag-export.sh` | Copies the summary and log bundle into the app's DE private directory `/data/user_de/0/com.taocrypt.micmask/files/module-diag/` (changes owner, copies the SELinux label of the app directory) |
| `zygisk/arm64-v8a.so` | Appends to `/dev/micmask/zyg`: `ss_spec` (system_server fork), `self`, `hit`, `deny`, `nopcm`, `fail`, `prepared`, capped at 64 KB |

- **Failure criteria** (the previous boot did not reach `sys.boot_completed`, and any one of these holds): from post-fs-data to the last heartbeat >= 45 s; the watchdog actively rebooted; system_server or zygote restarted (pid changed) >= 2 times. A boot that did not reach 45 s and shows no sign of restarts (most likely the user forcing a reboot) is not counted.
- **Downgrade**: normal / partial fails once → `soft`: writes `skip_mount` (does not mount `system/`: priv-app and the two XML files), renames `zygisk/` to `zygisk.off` (the loader is not loaded); scripts and diagnostics still run, and on Magisk this takes effect for the current boot; `soft` fails once more → `hard`: writes `disable`. If the user re-enables the module in the manager after `hard` → back to `soft`. Re-flashing the module → `normal`.
- **Watchdog**: before boot completes, system_server or zygote restarting (not counting the first appearance) >= 3 times → records `watchdog_reboot` and actively runs `reboot`; at most 2 times within 1 hour; no reboot in `hard` or when `diag/norescue` exists; if boot has not completed within 600 s and there is no sign of restarts, only `watchdog_timeout` is recorded.
- **State and diagnostics**: `/data/adb/micmask/diag/` (root 0700): `state`, `cur/`, `boot.1..3/` (including the previous pstore / last_kmsg and the `verdict`), `incident/*.tgz` (incident snapshots taken during a rescue, 3 kept), `RESCUE.txt`, `install.txt`; when `diag/norescue` exists it only diagnoses and does not downgrade (for development). `/dev/micmask/status` gains `mode=` and (when not normal) `rescue=`.
- **App**: when it detects a new rescue record at startup it shows "Last boot failed, module scaled back automatically", and items can be restored one by one (su: delete `skip_mount` / rename `zygisk.off` back / delete `disable`, and set `state` to partial or normal); "Export logs" bundles `module-diag/` and, with root, also pulls the full diagnostics `full-diag.tgz` through su.
- **Hard refusal for critical system processes**: the loader does not load in SystemUI, the launcher, GMS and its processes, GSF, the Play Store, Phone, Telecom, Settings, the permission controller, the network stack, Bluetooth, NFC, the secure element, `com.android.providers.*` or `android.process.*` (the list is in `native/loader.cpp` and the app's `inject/ZygDeny.kt`; a JVM unit test checks that the two agree).
- **In-manager updates**: `updateJson` in `module.prop` is chosen by `build.sh` per channel according to the app version: beta → `update-feed/module-beta.json`, stable → `update-feed/module-stable.json` (generated by build.yml at release time).
