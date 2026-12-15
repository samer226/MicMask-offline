#!/bin/bash
# Offline anonymity evaluation. usage: tools/anoneval/run.sh [name filter, comma separated]
# Needs: a debug build of the app (./gradlew :app:compileDebugKotlin) and the eval data folder
#   $MICMASK_EVAL (default: ../MicMask-eval next to the repo) with dl/campplus.onnx, dl/jflac.jar, dl/ort.jar
#   and data/LibriSpeech/dev-clean-2 (26 speakers). See README.md.
set -e
# Windows Java needs C:/… paths (Git Bash gives /c/…)
win() { if command -v cygpath >/dev/null; then cygpath -m "$1"; else echo "$1"; fi; }
HERE="$(cd "$(dirname "$0")" && pwd)"; M="$(win "$(cd "$HERE/../.." && pwd)")"
E="$(win "${MICMASK_EVAL:-$(cd "$HERE/../../.." && pwd)/MicMask-eval}")"
JAVA="${JAVA_HOME:-/c/Program Files/Android/Android Studio/jbr}/bin/java"
G="$HOME/.gradle/caches/modules-2/files-2.1"
jar() { win "$(find "$G/$1" -name "$2" | head -1)"; }
KV=2.4.21
STD="$(jar org.jetbrains.kotlin/kotlin-stdlib/$KV kotlin-stdlib-$KV.jar)"
CC="$(jar org.jetbrains.kotlin/kotlin-compiler-embeddable/$KV kotlin-compiler-embeddable-$KV.jar);$STD;$(jar org.jetbrains.kotlin/kotlin-script-runtime/$KV '*.jar');$(jar org.jetbrains.kotlin/kotlin-reflect '*.jar');$(jar org.jetbrains.kotlin/kotlin-daemon-embeddable/$KV '*.jar');$(jar org.jetbrains.kotlinx/kotlinx-coroutines-core-jvm '*.jar');$(jar org.jetbrains/annotations/23.0.0 '*.jar')"
AP="$(win "$(ls -d "${ANDROID_HOME:-$LOCALAPPDATA/Android/Sdk}"/platforms/android-*/android.jar | tail -1)")"
# APPCLS / COREJAR: copies of the app classes and core.jar (lets the app be rebuilt while a long run is going)
CP="${APPCLS:-$M/app/build/intermediates/built_in_kotlinc/debug/compileDebugKotlin/classes};${COREJAR:-$M/core/build/libs/core.jar};$E/dl/jflac.jar;$E/dl/ort.jar;$E/dl/vosk.jar;$E/dl/jna.jar"
OUT="$E/out"; CLS="$E/cls"; mkdir -p "$OUT" "$CLS"
"$JAVA" -cp "$CC" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -nowarn -cp "$CP;$STD" -d "$CLS" -jvm-target 17 "$(win "$HERE")"/*.kt
cd "$E" && "$JAVA" -Xmx6g -cp "$CLS;$CP;$STD;$AP" EvalKt dl/campplus.onnx data/LibriSpeech/dev-clean-2 "$@"
