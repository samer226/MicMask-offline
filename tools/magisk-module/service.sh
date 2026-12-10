#!/system/bin/sh
# MicMask module service (late_start; the manager does not wait for it to finish; all loops run in background subshells and this script returns immediately):
#   1. Boot watchdog: if system_server or zygote restarts ≥ 3 times before boot completes -> reboot the phone proactively (at most 2 times within 1 hour),
#      the next boot is judged a failure by post-fs-data.sh and downgraded automatically (the downgrade is done only in post-fs-data, so the two places cannot become inconsistent)
#   2. Stage timestamps + heartbeat (post-fs-data uses them to tell whether the previous boot got stuck); collect the Zygisk stage marker /dev/micmask/zyg
#   3. After boot completes + 120 s of stability, hand the diagnostics to the App (diag-export.sh)
#   4. Original: sync the whitelist from /dev/micmask to /data/adb/micmask (restored after a reboot) and to the module directory (the loader's fallback copy)
MODDIR=${0%/*}
R=${MM_ROOT:-}
PKG=com.taocrypt.micmask
P=$R/data/adb/micmask
G=$P/diag
D=$R/dev/micmask
WATCH_MAX=600       # the watchdog watches for 600 s at most; after that it only sets watchdog_timeout and does not reboot proactively (it may just be a slow first-boot dexopt)
RESTART_LIMIT=3     # system_server or zygote restarts before boot completes (pid changes, not counting the first appearance) ≥ 3 times -> judged a soft loop
MAX_RESCUE_REBOOT=2 # the watchdog reboots proactively at most 2 times within 1 hour, so the self-rescue itself cannot become a loop
POLL=${MM_POLL:-3}

now() { date +%s; }
up() { cut -d' ' -f1 $R/proc/uptime 2>/dev/null | cut -d. -f1; }
mark() { echo "$(now) $(up) $*" >> $G/cur/stages 2>/dev/null; }
kv() { sed -n "s/^$1=//p" $G/state 2>/dev/null | head -n 1; }
num() { case "$1" in ''|*[!0-9]*) echo 0 ;; *) echo "$1" ;; esac; }
setkv() { # setkv key value: change one line in state
  if grep -q "^$1=" $G/state 2>/dev/null; then sed -i "s|^$1=.*|$1=$2|" $G/state; else echo "$1=$2" >> $G/state; fi
}
gp() { if [ -n "$R" ]; then cat "$R/prop/$1" 2>/dev/null; else getprop "$1" 2>/dev/null; fi; }
pid_of() { if [ -n "$R" ]; then cat "$R/pid/$1" 2>/dev/null; else pidof "$1" 2>/dev/null; fi; }
do_reboot() { if [ -n "$R" ]; then echo reboot > $R/REBOOTED; else /system/bin/reboot 2>/dev/null || setprop sys.powerctl reboot,micmask-rescue; fi; }

mkdir -p $P $G/cur
mark svc_begin

# ---------------------------------------------------------------- 1. Boot watchdog + heartbeat (background)
(
  zy=; ss=; zyn=0; ssn=0; t0=$(up)
  while [ "$(gp sys.boot_completed)" != 1 ]; do
    z=$(pid_of zygote64); [ -n "$z" ] || z=$(pid_of zygote); z=${z%% *}
    s=$(pid_of system_server); s=${s%% *}
    if [ -n "$z" ] && [ "$z" != "$zy" ]; then
      if [ -n "$zy" ]; then zyn=$((zyn + 1)); mark zy_restart $z n=$zyn; else mark zy_first $z; fi; zy=$z
    fi
    if [ -n "$s" ] && [ "$s" != "$ss" ]; then
      if [ -n "$ss" ]; then ssn=$((ssn + 1)); mark ss_restart $s n=$ssn; else mark ss_first $s; fi; ss=$s
    fi
    echo "$(now) $(up)" > $G/cur/hb
    # Collect the Zygisk stage marker (the loader writes it to /dev/micmask/zyg) at any time, so it survives a crash
    [ -s $D/zyg ] && cp -f $D/zyg $G/cur/zyg.txt 2>/dev/null
    el=$(( $(up) - t0 ))
    if [ $ssn -ge $RESTART_LIMIT ] || [ $zyn -ge $RESTART_LIMIT ]; then
      mark watchdog_loop ss=$ssn zy=$zyn el=$el
      MODE=$(kv mode)
      LASTR=$(num "$(kv last_watchdog_reboot)")
      NR=$(num "$(kv watchdog_reboots)")
      [ $(( $(now) - LASTR )) -gt 3600 ] && NR=0
      if [ ! -f $G/norescue ] && [ "$MODE" != hard ] && [ $NR -lt $MAX_RESCUE_REBOOT ]; then
        # This boot can no longer complete: reboot immediately after recording the marker; next time post-fs-data sees watchdog_reboot it judges a failure and downgrades
        setkv watchdog_reboots $((NR + 1)); setkv last_watchdog_reboot $(now)
        mark watchdog_reboot n=$((NR + 1))
        sync; sleep 1; sync
        do_reboot
        exit 0
      fi
      mark watchdog_reboot_skipped n=$NR mode=$MODE
      break
    fi
    [ $el -ge $WATCH_MAX ] && { mark watchdog_timeout el=$el; break; }
    sleep $POLL
  done

  # Wait for boot_completed (it may still complete later after the watchdog breaks out), writing the heartbeat meanwhile
  until [ "$(gp sys.boot_completed)" = 1 ]; do echo "$(now) $(up)" > $G/cur/hb; sleep 5; done
  mark boot_completed boot_reason=$(gp sys.boot.reason)
  setkv fail 0
  # Only after another 120 s alive does it count as "stable" (crash loops of SystemUI etc. after boot are handled by RescueParty; here we only record, no self-rescue)
  [ -n "$R" ] || sleep 120
  mark stable
  [ -s $D/zyg ] && cp -f $D/zyg $G/cur/zyg.txt 2>/dev/null
  # Hand the diagnostics to the App after the user unlocks (DE storage does not need an unlock; the wait is so that the App directory and packages.list are both ready)
  i=0; while [ -z "$R" ] && [ "$(gp sys.user.0.ce_available)" != true ] && [ $i -lt 120 ]; do sleep 5; i=$((i + 1)); done
  [ -f $MODDIR/diag-export.sh ] && sh $MODDIR/diag-export.sh >/dev/null 2>&1
) </dev/null >/dev/null 2>&1 &
[ -n "$MM_SYNC" ] && wait

# ---------------------------------------------------------------- 2. Original: whitelist sync (it also runs during soft disable, so whitelist changes made by the App are not lost)
if [ -z "$R" ]; then
  (
    while true; do
      if [ -f $D/targets.txt ] && ! cmp -s $D/targets.txt $P/targets.txt 2>/dev/null; then
        cp -f $D/targets.txt $P/targets.txt.tmp && mv -f $P/targets.txt.tmp $P/targets.txt
        cp -f $D/targets.txt $MODDIR/targets.txt
        chmod 0644 $MODDIR/targets.txt
      fi
      sleep 3
    done
  ) </dev/null >/dev/null 2>&1 &
fi
exit 0
