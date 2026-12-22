#!/system/bin/sh
# MicMask module post-fs-data (early boot, before zygote):
#   1. Boot diagnostics: decide whether the previous boot got stuck, rotate and keep the diagnostics of the last 4 boots, capture logcat / dmesg in the background with a time limit
#   2. Boot-stuck self-rescue: previous boot did not complete -> first "soft disable" (do not mount priv-app, do not load the Zygisk loader); if it fails again after the soft disable -> write disable to turn the whole module off
#   3. Original: create the in-process audio-feed shared channel /dev/micmask (pcm / stat / targets.txt / status, plus the new zyg stage marker)
#
# This is a blocking stage (both Magisk and KernelSU cap it at 35 s): only local file operations, wait for nothing; log capture always goes to the background with a timeout.
# No step may exit non-zero or hang when it fails.
#
# Directories (root 0700):
#   /data/adb/micmask/diag/state        key=value: mode=normal|soft|partial|hard  fail=<consecutive failures>  rescues=<total rescues>
#                                       last=<epoch of the last rescue> reason=<guessed cause> watchdog_reboots / last_watchdog_reboot (written by service.sh)
#   /data/adb/micmask/diag/cur/         this boot: stages (stage timestamps), hb (heartbeat), logcat.txt*, dmesg.txt, zyg.txt (Zygisk stage)
#   /data/adb/micmask/diag/boot.1..3/   the previous 1..3 boots (boot.1 = the last one), including the previous pstore / last_kmsg and the verdict
#   /data/adb/micmask/diag/incident/    incident snapshots taken at rescue time (tgz, the last 3 are kept)
#   /data/adb/micmask/diag/RESCUE.txt   description of the most recent rescue (diag-export.sh hands it to the App to notify the user)
#   /data/adb/micmask/diag/norescue     if present = diagnose only, no rescue (for development and debugging)
#
# Testing: MM_ROOT=<prefix> moves all absolute paths under the prefix (for sandbox simulation); it is empty in the release package.
MODDIR=${0%/*}
R=${MM_ROOT:-}
PKG=com.taocrypt.micmask
P=$R/data/adb/micmask
G=$P/diag
D=$R/dev/micmask
PCM_SIZE=192128
STAT_SIZE=4160
CTX=u:object_r:micmask_shm:s0
LONG_BOOT=45       # the previous boot did not reach boot_completed and lasted ≥ 45 s (from post-fs-data to the last heartbeat, uptime) -> counts as one failure
LOOP_RESTARTS=2    # or: it did not complete and system_server / zygote restarted (pid changed) ≥ 2 times in the meantime -> also a failure (regardless of duration)
LOGCAT_SECS=240    # upper time limit for capturing logcat / dmesg in the background

now() { date +%s; }
up() { cut -d' ' -f1 $R/proc/uptime 2>/dev/null | cut -d. -f1; }
mark() { echo "$(now) $(up) $*" >> $G/cur/stages 2>/dev/null; }
kv() { sed -n "s/^$1=//p" $G/state 2>/dev/null | head -n 1; }
num() { case "$1" in ''|*[!0-9]*) echo 0 ;; *) echo "$1" ;; esac; }
save_state() {
  { echo "mode=$MODE"; echo "fail=$FAIL"; echo "rescues=$RESC"; echo "last=$LAST"; echo "reason=$REASON"
    echo "watchdog_reboots=$WDN"; echo "last_watchdog_reboot=$WDL"; } > $G/state.tmp && mv -f $G/state.tmp $G/state
}

mkdir -p $G/incident
chmod 0700 $P $G 2>/dev/null

MODE=$(kv mode); [ -n "$MODE" ] || MODE=normal
FAIL=$(num "$(kv fail)")
RESC=$(num "$(kv rescues)")
LAST=$(kv last)
REASON=$(kv reason)
WDN=$(num "$(kv watchdog_reboots)")
WDL=$(num "$(kv last_watchdog_reboot)")
# Last time it was hard (disable was written) and the script is running again = the user re-enabled it manually in the manager: go back to soft (skip_mount / zygisk.off are still there),
# the restore button in the App restores items one by one; to restore everything at once you can also reflash the module (customize.sh resets it to normal)
[ "$MODE" = hard ] && MODE=soft

# ---------------------------------------------------------------- 1. Judge the previous boot (cur is still the previous one's)
PREV=none
if [ -f $G/cur/stages ]; then
  if grep -q ' boot_completed' $G/cur/stages; then
    PREV=ok
  else
    first=$(awk '$3=="pfs_begin"{print $2; exit}' $G/cur/stages)
    last=$(cut -d' ' -f2 $G/cur/hb 2>/dev/null)
    [ -n "$last" ] || last=$(tail -n 1 $G/cur/stages | cut -d' ' -f2)
    first=$(num "$first"); last=$(num "$last")
    ssn=$(grep -c ' ss_restart ' $G/cur/stages)
    zyn=$(grep -c ' zy_restart ' $G/cur/stages)
    if [ $((last - first)) -ge $LONG_BOOT ] || grep -q ' watchdog_reboot' $G/cur/stages \
       || [ "$ssn" -ge $LOOP_RESTARTS ] || [ "$zyn" -ge $LOOP_RESTARTS ]; then PREV=fail; else PREV=short; fi
    PREV_DUR=$((last - first))
  fi
fi

# ---------------------------------------------------------------- 2. Rotate (cur → boot.1 → boot.2 → boot.3, keeping 4 boots including this one)
rm -rf $G/boot.3
[ -d $G/boot.2 ] && mv -f $G/boot.2 $G/boot.3
[ -d $G/boot.1 ] && mv -f $G/boot.1 $G/boot.2
[ -d $G/cur ] && mv -f $G/cur $G/boot.1
mkdir -p $G/cur
mark pfs_begin prev=$PREV prev_dur=${PREV_DUR:-} mode=$MODE fail=$FAIL module=$(sed -n 's/^versionCode=//p' $MODDIR/module.prop)
# Kernel log of the previous boot (pstore / last_kmsg describe the "previous" boot, so they go into boot.1)
if [ -d $G/boot.1 ]; then
  for f in $R/sys/fs/pstore/console-ramoops* $R/sys/fs/pstore/dmesg-ramoops* $R/proc/last_kmsg; do
    [ -r "$f" ] && tail -c 262144 "$f" > "$G/boot.1/$(basename "$f").txt" 2>/dev/null
  done
  echo "$PREV" > $G/boot.1/verdict
fi

case $PREV in
  ok|none) FAIL=0 ;;
  fail) FAIL=$((FAIL + 1)) ;;
  short) : ;;   # forced reboot after only about 10 s: most likely pressed by the user, so neither count it nor clear it
esac

# ---------------------------------------------------------------- 3. Automatic downgrade
classify() { # guess the cause from the log of the failed boot (only written into RESCUE.txt for the App / feedback, does not affect the downgrade action)
  L=$G/boot.1
  if cat $L/logcat.txt* 2>/dev/null | grep -q 'privapp-permissions allowlist'; then echo privapp-allowlist
  elif cat $L/logcat.txt* $L/zyg.txt 2>/dev/null | grep -q -E 'libmicmask_zyg|MicMaskZyg.*(FATAL|abort)'; then echo micmask-zygisk
  elif cat $L/logcat.txt* 2>/dev/null | grep -q -i -E 'zygisk.*(fatal|abort|crash)'; then echo zygisk-env
  elif cat $L/logcat.txt* 2>/dev/null | grep -q -E 'FATAL EXCEPTION IN SYSTEM PROCESS'; then echo system_server-crash
  elif grep -q ' watchdog_reboot' $L/stages 2>/dev/null; then echo watchdog-loop
  else echo unknown; fi
}
snapshot() { # incident snapshot: the diagnostics of the failed boot + the state at that time, the last 3 are kept
  ts=$(date +%Y%m%d-%H%M%S)
  tar -czf $G/incident/$ts.tgz -C $G boot.1 state 2>/dev/null
  set -- $(ls -1 $G/incident/*.tgz 2>/dev/null | sort)
  while [ $# -gt 3 ]; do rm -f "$1"; shift; done
  echo $ts
}
write_rescue() { # $1=action
  { echo "time=$(date '+%Y-%m-%d %H:%M:%S %z')"; echo "epoch=$(now)"; echo "mode=$MODE"; echo "action=$1"; echo "reason=$REASON"
    echo "incident=$INC"; echo "manager=$MGR"; echo "prev_dur=${PREV_DUR:-}"; } > $G/RESCUE.txt
}
MGR=magisk; [ "$KSU" = true ] && MGR=kernelsu; [ "$APATCH" = true ] && MGR=apatch
apply_soft() {
  touch $MODDIR/skip_mount                                           # system/ (priv-app + privapp XML + hiddenapi XML) is not mounted
  [ -d $MODDIR/zygisk ] && mv -f $MODDIR/zygisk $MODDIR/zygisk.off   # the Zygisk loader is not loaded (enters no app, feeds no audio)
  MODE=soft; FAIL=0; RESC=$((RESC + 1)); LAST=$(now)
}
apply_hard() {
  touch $MODDIR/disable                                              # the whole module is disabled: scripts, sepolicy and mounts are no longer executed
  MODE=hard; FAIL=0; RESC=$((RESC + 1)); LAST=$(now)
}

if [ ! -f $G/norescue ] && [ $FAIL -ge 1 ]; then
  REASON=$(classify)
  INC=$(snapshot)
  if [ "$MODE" = normal ] || [ "$MODE" = partial ]; then
    apply_soft; save_state; write_rescue soft
    mark rescue soft reason=$REASON
    # Magisk: after the module post-fs-data scripts finish it re-collects the modules and then mounts / loads Zygisk, so skip_mount and zygisk.off take effect on this very boot,
    #         ahead of Magisk's own rule "2 consecutive boots not completed -> on the 3rd boot disable all modules and turn off Zygisk".
    # KernelSU / APatch: mounting happens after the module scripts, so skip_mount is expected to take effect this boot; when Zygisk Next and similar read the module list is unverified, at the latest the next boot.
  else
    apply_hard; save_state; write_rescue hard
    mark rescue hard reason=$REASON
    # service.sh will not run after the module is disabled: hand the description to the App now (DE storage is already available at post-fs-data)
    [ -f $MODDIR/diag-export.sh ] && sh $MODDIR/diag-export.sh >/dev/null 2>&1
    exit 0
  fi
else
  save_state
fi

# ---------------------------------------------------------------- 4. Capture logs in the background (non-blocking; each with its own timeout and a size limit)
if [ -z "$R" ]; then
  ( timeout $LOGCAT_SECS /system/bin/logcat -b main,system,crash,events -v threadtime -f $G/cur/logcat.txt -r 1024 -n 3 \
      '*:W' PackageManager:I PackageManagerService:I PackageSettings:I SystemConfig:I PermissionManager:I \
      Zygote:I zygote:I zygote64:I SystemServer:I SystemServerTiming:I ActivityManager:I RescueParty:V \
      Watchdog:V auditd:V MicMaskZyg:V Magisk:V KernelSU:V ) </dev/null >/dev/null 2>&1 &
  ( timeout $LOGCAT_SECS /system/bin/dmesg -w 2>/dev/null | head -c 2097152 > $G/cur/dmesg.txt ) </dev/null >/dev/null 2>&1 &
fi

# ---------------------------------------------------------------- 5. Original: the /dev/micmask shared channel
AUID=$(awk -v p=$PKG '$1==p {print $2; exit}' $R/data/system/packages.list 2>/dev/null)
case "$AUID" in ''|*[!0-9]*) AUID=0 ;; esac
mk() { # file size: keep it if it already exists with the right size, otherwise recreate it filled with zeros
  if [ ! -f "$1" ] || [ "$(stat -c %s "$1" 2>/dev/null)" != "$2" ]; then
    rm -f "$1"
    dd if=/dev/zero of="$1" bs="$2" count=1 2>/dev/null || truncate -s "$2" "$1"
  fi
}
mkdir -p $D
mk $D/pcm $PCM_SIZE
mk $D/stat $STAT_SIZE
: > $D/zyg                                    # Zygisk stage marker (the loader appends to it, service.sh collects it into cur/zyg.txt)
if [ ! -f $D/targets.txt ]; then
  if [ -f $P/targets.txt ]; then cp -f $P/targets.txt $D/targets.txt
  elif [ -f $MODDIR/targets.txt ]; then cp -f $MODDIR/targets.txt $D/targets.txt
  else : > $D/targets.txt; fi
fi
MV=$(sed -n 's/^version=//p' $MODDIR/module.prop)
MC=$(sed -n 's/^versionCode=//p' $MODDIR/module.prop)
{ echo "module=$MV"; echo "module_code=$MC"; echo "targets_fmt=2"; echo "app_uid=$AUID"; echo "pcm=$PCM_SIZE"; echo "stat=$STAT_SIZE"; echo "boot=$(now)"
  echo "mode=$MODE"; [ "$MODE" != normal ] && echo "rescue=$(sed -n 's/^time=//p' $G/RESCUE.txt 2>/dev/null)"; } > $D/status
chown 0:0 $D; chmod 0755 $D
chown $AUID:2000 $D/pcm $D/targets.txt $D/status; chmod 0664 $D/pcm $D/targets.txt $D/status
chown $AUID:2000 $D/stat $D/zyg; chmod 0666 $D/stat $D/zyg
chcon $CTX $D $D/pcm $D/stat $D/zyg $D/targets.txt $D/status 2>/dev/null || echo "selinux=fail" >> $D/status
mark pfs_end
exit 0
