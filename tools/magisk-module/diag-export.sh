#!/system/bin/sh
# MicMask module: hand the boot diagnostics summary and log bundle to the App. Called by service.sh (after boot completes) or post-fs-data.sh (the time the whole module is disabled).
# Target: the App's own device-encrypted (DE) private directory /data/user_de/0/com.taocrypt.micmask/files/module-diag/
#   - DE storage is already decrypted at post-fs-data, so the App can read it without root (createDeviceProtectedStorageContext().filesDir)
#   - the owner is changed to the App uid and the SELinux label is copied from the App package directory itself (with that App's MLS categories), without relying on restorecon rules
# Exports: RESCUE.txt (when a rescue happened), state.txt, boots.txt (stage timestamps and verdicts of the last 4 boots), last-boots.tgz (this boot + the previous one),
#       incident-latest.tgz (the latest incident snapshot), exported_at; when the total exceeds 8 MB only the summary is kept.
# The full diagnostics stay in /data/adb/micmask/diag (root 0700) and the App fetches them through su when it does "Export logs".
R=${MM_ROOT:-}
PKG=com.taocrypt.micmask
G=$R/data/adb/micmask/diag
B=$R/data/user_de/0/$PKG
[ -d "$B" ] || exit 0
AUID=$(awk -v p=$PKG '$1==p {print $2; exit}' $R/data/system/packages.list 2>/dev/null)
case "$AUID" in ''|*[!0-9]*) exit 0 ;; esac
CTX=$(ls -Zd "$B" 2>/dev/null | awk '{print $1}')

NEWF=0; [ -d $B/files ] || NEWF=1
O=$B/files/module-diag
mkdir -p $O
rm -f $O/*.tgz
cp -f $G/state $O/state.txt 2>/dev/null
if [ -f $G/RESCUE.txt ]; then cp -f $G/RESCUE.txt $O/RESCUE.txt; else rm -f $O/RESCUE.txt; fi
{ for b in cur boot.1 boot.2 boot.3; do
    [ -d $G/$b ] || continue
    echo "== $b verdict=$(cat $G/$b/verdict 2>/dev/null)"
    cat $G/$b/stages 2>/dev/null
  done; } > $O/boots.txt
( cd $G && tar -czf $O/last-boots.tgz cur boot.1 2>/dev/null )
INC=$(ls -1 $G/incident/*.tgz 2>/dev/null | sort | tail -n 1)
[ -n "$INC" ] && cp -f "$INC" $O/incident-latest.tgz
[ "$(du -sk $O 2>/dev/null | cut -f1)" -gt 8192 ] 2>/dev/null && rm -f $O/last-boots.tgz
date '+%Y-%m-%d %H:%M:%S %z' > $O/exported_at

[ $NEWF = 1 ] && { chown $AUID:$AUID $B/files; chmod 0771 $B/files; } 2>/dev/null
chown $AUID:$AUID $O $O/* 2>/dev/null
chmod 0700 $O; chmod 0600 $O/* 2>/dev/null
[ -n "$CTX" ] && { [ $NEWF = 1 ] && chcon "$CTX" $B/files; chcon "$CTX" $O $O/*; } 2>/dev/null
exit 0
