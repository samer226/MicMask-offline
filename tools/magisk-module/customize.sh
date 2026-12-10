# MicMask system permission module install script (run when flashed in the Magisk / KernelSU / APatch manager)
#
# Since 2.0 the same module (the id is still micmask_privapp, upgraded in place) also carries "in-process audio": the Zygisk loader + backend,
# the shared channel /dev/micmask is created by post-fs-data.sh, and the SELinux rules are in sepolicy.rule.
#
# What it does: copy the APK of the currently installed MicMask to /product/priv-app/MicMask (a privileged system app),
# then grant MODIFY_AUDIO_ROUTING and CAPTURE_AUDIO_OUTPUT through the privapp-permissions under etc/permissions.
# The module zip does not contain the APK: it always copies the one installed on the phone so the signatures match (on a signature mismatch the system wipes the App data at boot).
# The directory layout follows the VirtuMic systemless-overlay-module (MIT, see NOTICE.md in the repo).

PKG=com.taocrypt.micmask

ui_print "- MicMask system permission module"

if [ "$API" -lt 29 ]; then
  abort "! Android 10 or above is required (current API $API)"
fi

APKS=$(pm path $PKG 2>/dev/null | sed 's/^package://')
if [ -z "$APKS" ]; then
  abort "! Installed MicMask not found: install the App normally first, then flash this module"
fi
VER=$(dumpsys package $PKG 2>/dev/null | grep -m1 versionName | sed 's/.*versionName=//')
ui_print "- MicMask $VER is installed"

# If there is a separate /product partition (or /system/product), use product, otherwise use system
if [ -d /product/priv-app ] || [ -d /system/product/priv-app ]; then
  PART=system/product
else
  PART=system
  mkdir -p $MODPATH/system/etc
  mv $MODPATH/system/product/etc/permissions $MODPATH/system/etc/permissions
  mv $MODPATH/system/product/etc/sysconfig $MODPATH/system/etc/sysconfig
  rm -rf $MODPATH/system/product
fi
DIR=$MODPATH/$PART/priv-app/MicMask
rm -rf $DIR; mkdir -p $DIR

for p in $APKS; do
  n=$(basename $p)
  [ "$n" = "base.apk" ] && n=MicMask.apk
  cp -f "$p" "$DIR/$n" || abort "! 复制 $p 失败"
  ui_print "- Copying $p → $PART/priv-app/MicMask/$n"
done

# System apps do not extract native libraries automatically: extract them to lib/<arch>, which is only needed when "uninstall updates" falls back to this system copy
X=$TMPDIR/micmask_lib; rm -rf $X; mkdir -p $X
for apk in $DIR/*.apk; do unzip -o -q "$apk" 'lib/*' -d $X 2>/dev/null; done
for pair in arm64-v8a:arm64 armeabi-v7a:arm x86_64:x86_64 x86:x86; do
  src=${pair%%:*}; dst=${pair##*:}
  if [ -d "$X/lib/$src" ]; then mkdir -p $DIR/lib/$dst; cp -f $X/lib/$src/*.so $DIR/lib/$dst/; fi
done
rm -rf $X

# ---- privapp whitelist: generated from "the privileged permissions the installed APK actually requests" (since 2.1.4)
# requested permissions (the requested permissions section of dumpsys package) ∩ permissions in the system whose protection level includes privileged (pm list permissions -f),
# then united with the three entries of the original static XML (permissions the system does not define are ignored, so extra ones are harmless). If any step yields nothing -> keep the static XML from the zip.
# This way, when the App later adds a privileged permission, or the system copy gets out of sync with the XML, there is no enforce violation any more (with ro.control_privapp_permissions=enforce it would hang the boot).
PXML=$(ls $MODPATH/$PART/etc/permissions/privapp-permissions-com.taocrypt.micmask.xml 2>/dev/null)
[ -n "$PXML" ] || PXML=$(ls $MODPATH/system/etc/permissions/privapp-permissions-com.taocrypt.micmask.xml 2>/dev/null)
STATIC_PERMS="android.permission.MODIFY_AUDIO_ROUTING
android.permission.CAPTURE_AUDIO_OUTPUT
android.permission.BYPASS_CONCURRENT_RECORD_AUDIO_RESTRICTION"
REQ=$(dumpsys package $PKG 2>/dev/null | awk '
  /^ *requested permissions:/ { if (done) exit; f=1; next }
  f && /^ *[A-Za-z ]+:$/ { f=0; done=1; next }
  f && /^ *[A-Za-z0-9_.]+(:.*)?$/ { x=$1; sub(/:.*/, "", x); if (x ~ /\./) print x }
' | sort -u)
PRIV=$(pm list permissions -f 2>/dev/null | awk '
  /^\+ permission:/ { p=$0; sub(/^\+ permission:/, "", p); next }
  /protectionLevel:/ && p != "" { if ($0 ~ /privileged/) print p; p="" }
' | sort -u)
GEN=""
if [ -n "$REQ" ] && [ -n "$PRIV" ]; then
  GEN=$(printf '%s\n%s\n' "$REQ" "$PRIV" | sort | uniq -d)
fi
if [ -n "$PXML" ] && [ -n "$GEN" ]; then
  ALL=$(printf '%s\n%s\n' "$GEN" "$STATIC_PERMS" | sed '/^$/d' | sort -u)
  { echo '<?xml version="1.0" encoding="utf-8"?>'
    echo '<!-- 刷入时按已装 MicMask 实际申请的特权权限生成（customize.sh），并含静态三项 -->'
    echo '<permissions>'
    echo '    <privapp-permissions package="com.taocrypt.micmask">'
    echo "$ALL" | sed 's|.*|        <permission name="&"/>|'
    echo '    </privapp-permissions>'
    echo '</permissions>'; } > $PXML.gen && mv -f $PXML.gen $PXML
  ui_print "- privapp whitelist: generated from the privileged permissions the installed App requests, $(echo "$ALL" | grep -c .) in total"
  echo "$GEN" | sed 's/^/-   /' | while read -r l; do ui_print "$l"; done
else
  ui_print "- privapp whitelist: could not get the privileged permissions of the installed App, using the built-in static list (3 entries)"
fi
ui_print "- ro.control_privapp_permissions=$(getprop ro.control_privapp_permissions)"

set_perm_recursive $MODPATH/system 0 0 0755 0644

# ---- In-process audio (Zygisk): only the arm64 package contains zygisk/arm64-v8a.so
if [ -f $MODPATH/zygisk/arm64-v8a.so ]; then
  if [ "$ARCH" != "arm64" ]; then
    ui_print "- Current CPU architecture $ARCH: in-process audio only supports arm64, the Zygisk part has been removed (system permission mode is not affected)"
    rm -rf $MODPATH/zygisk $MODPATH/lib
  else
    set_perm_recursive $MODPATH/zygisk 0 0 0755 0644
    set_perm_recursive $MODPATH/lib 0 0 0755 0644
    for s in post-fs-data.sh service.sh uninstall.sh; do [ -f $MODPATH/$s ] && set_perm $MODPATH/$s 0 0 0755; done
    mkdir -p /data/adb/micmask
    # Upgrade in place: keep the whitelist from the old module directory (empty by default on a fresh install)
    OLD=/data/adb/modules/micmask_privapp/targets.txt
    [ -f /data/adb/micmask/targets.txt ] || { [ -f $OLD ] && cp -f $OLD /data/adb/micmask/targets.txt; }
    [ -f /data/adb/micmask/targets.txt ] && cp -f /data/adb/micmask/targets.txt $MODPATH/targets.txt
    ui_print "- In-process audio (Zygisk) is included: Zygisk must be enabled in the manager (Magisk's Zygisk, or KernelSU / APatch + Zygisk Next, etc.)"
    ui_print "- After rebooting, turn on 'In-process audio (module)' in MicMask under 'Settings → Run mode' and choose the target apps"
    ui_print "- Note: in-process audio loads code into the selected apps, and game anti-cheat may detect it; decide at your own discretion"
  fi
fi

# ---- Boot-stuck self-rescue and boot diagnostics (post-fs-data.sh / service.sh / diag-export.sh): (re)flashing = back to normal, historical diagnostics are kept
mkdir -p /data/adb/micmask/diag
chmod 0700 /data/adb/micmask /data/adb/micmask/diag
WDN=$(sed -n 's/^watchdog_reboots=//p' /data/adb/micmask/diag/state 2>/dev/null)
WDL=$(sed -n 's/^last_watchdog_reboot=//p' /data/adb/micmask/diag/state 2>/dev/null)
RSC=$(sed -n 's/^rescues=//p' /data/adb/micmask/diag/state 2>/dev/null)
printf 'mode=normal\nfail=0\nrescues=%s\nlast=\nreason=\nwatchdog_reboots=%s\nlast_watchdog_reboot=%s\n' "${RSC:-0}" "${WDN:-0}" "${WDL:-0}" > /data/adb/micmask/diag/state
rm -f /data/adb/micmask/diag/RESCUE.txt
for s in post-fs-data.sh service.sh uninstall.sh diag-export.sh; do [ -f $MODPATH/$s ] && set_perm $MODPATH/$s 0 0 0755; done
{ echo "installed=$(date '+%F %T %z')"; echo "module=$(grep_prop version $MODPATH/module.prop) ($(grep_prop versionCode $MODPATH/module.prop))"
  echo "app=$VER"; echo "api=$API"; echo "arch=$ARCH"; echo "part=$PART"
  echo "magisk=$MAGISK_VER_CODE ksu=$KSU $KSU_VER apatch=$APATCH $APATCH_VER"
  echo "other_zygisk=$(grep -l -i zygisk /data/adb/modules/*/module.prop 2>/dev/null | grep -v micmask_privapp | tr '\n' ' ')"
  echo "privapp_enforce=$(getprop ro.control_privapp_permissions)"
  echo "fp=$(getprop ro.build.fingerprint)"
} > /data/adb/micmask/diag/install.txt 2>/dev/null
ui_print "- Boot-stuck protection: when a boot does not complete (lasts ≥45 seconds, or system processes keep restarting), the next boot automatically turns off this module's system permission and in-process audio;"
ui_print "  if it fails once more, the whole module is disabled. The MicMask App will notify you and lets you restore items one by one"

ui_print "- Done. Reboot the phone, then open MicMask → 'Settings → Run mode' and check 'System permission mode'"
ui_print "- If it does not show up after the reboot, reboot once more (on some systems the permissions are only given to the installed App on the second boot)"
ui_print "- From now on just update the App normally and the permissions are kept; remove this module before uninstalling the App"
