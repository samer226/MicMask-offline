#!/bin/bash
# Anonymity and intelligibility over a 3G call. Needs, besides what ../run.sh needs: a running Android emulator (its AMR codecs),
# and in $MICMASK_EVAL/dl: vosk.jar + jna.jar (Maven: com.alphacephei:vosk:0.3.45, net.java.dev.jna:jna:5.13.0) and vosk/vosk-model-small-en-us-0.15.
set -e
win() { if command -v cygpath >/dev/null; then cygpath -m "$1"; else echo "$1"; fi; }
HERE="$(cd "$(dirname "$0")" && pwd)"; M="$(win "$(cd "$HERE/../../.." && pwd)")"
E="$(win "${MICMASK_EVAL:-$(cd "$HERE/../../../.." && pwd)/MicMask-eval}")"
J="${JAVA_HOME:-/c/Program Files/Android/Android Studio/jbr}/bin"; SDK="${ANDROID_HOME:-$LOCALAPPDATA/Android/Sdk}"; ADB="$SDK/platform-tools/adb"
G="$HOME/.gradle/caches/modules-2/files-2.1"; jar() { win "$(find "$G/$1" -name "$2" | head -1)"; }
KV=2.4.21; STD="$(jar org.jetbrains.kotlin/kotlin-stdlib/$KV kotlin-stdlib-$KV.jar)"
CC="$(jar org.jetbrains.kotlin/kotlin-compiler-embeddable/$KV kotlin-compiler-embeddable-$KV.jar);$STD;$(jar org.jetbrains.kotlin/kotlin-script-runtime/$KV '*.jar');$(jar org.jetbrains.kotlin/kotlin-reflect '*.jar');$(jar org.jetbrains.kotlin/kotlin-daemon-embeddable/$KV '*.jar');$(jar org.jetbrains.kotlinx/kotlinx-coroutines-core-jvm '*.jar');$(jar org.jetbrains/annotations/23.0.0 '*.jar')"
AP="$(win "$(ls -d "$SDK"/platforms/android-*/android.jar | tail -1)")"; BT="$(win "$(ls -d "$SDK"/build-tools/* | tail -1)")"
CP="$M/app/build/intermediates/built_in_kotlinc/debug/compileDebugKotlin/classes;$M/core/build/libs/core.jar;$E/dl/jflac.jar;$E/dl/ort.jar;$E/dl/vosk.jar;$E/dl/jna.jar"
C="$E/cls-call"; W="$E/call"; DATA="$E/data/LibriSpeech/dev-clean-2"; rm -rf "$W" "$C"; mkdir -p "$W" "$C/dex"
"$J/java" -cp "$CC" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -nowarn -cp "$CP;$STD;$AP" -d "$C" -jvm-target 17 "$(win "$HERE/Call.kt")"
"$J/java" -Xmx3g -cp "$C;$CP;$STD;$AP" call.CallKt gen "$DATA" "$W"
"$J/javac" -nowarn --release 11 -cp "$AP" -d "$C/amr" "$(win "$HERE/AmrTool.java")"
"$J/java" -cp "$BT/lib/d8.jar" com.android.tools.r8.D8 --min-api 30 --lib "$AP" --output "$C/dex" "$C/amr/AmrTool.class"
export MSYS_NO_PATHCONV=1
T=/data/local/tmp/mmcall; "$ADB" shell "rm -rf $T; mkdir -p $T"
"$ADB" push "$C/dex/classes.dex" $T/ >/dev/null; "$ADB" push "$W/in8" $T/ >/dev/null; "$ADB" push "$W/in16" $T/ >/dev/null
for c in "nb 12200 in8" "nb 5900 in8" "wb 12650 in16"; do set -- $c
  "$ADB" shell "CLASSPATH=$T/classes.dex app_process / AmrTool $T/$3 $T/amr-$1-$2 $1 $2"; "$ADB" pull "$T/amr-$1-$2" "$W/" >/dev/null; done
"$ADB" shell "rm -rf $T"
"$J/java" -Xmx3g -cp "$C;$CP;$STD;$AP" call.CallKt score "$DATA" "$W" "$E/dl/campplus.onnx" "$E/dl/vosk/vosk-model-small-en-us-0.15"
