#!/usr/bin/env bash
# MicMask Link v1 pure-logic unit tests: compile the pure Kotlin files of link/ under app/ together with Concentus using kotlinc on its own, then run LinkTest.kt.
# Requires: kotlinc (set its path with KOTLINC, default is kotlinc on PATH) and JDK 17+. The Concentus jar is downloaded automatically from Maven Central into .cache/.
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"; root="$(cd "$here/../.." && pwd)"
KC="${KOTLINC:-kotlinc}"
mkdir -p "$here/.cache"
jar="$here/.cache/concentus-1.0.2.jar"
[ -f "$jar" ] || curl -fsSL -o "$jar" https://repo1.maven.org/maven2/io/github/jaredmdobson/concentus/1.0.2/concentus-1.0.2.jar
L="$root/app/src/main/kotlin/com/taocrypt/micmask/link"
"$KC" -nowarn -cp "$jar" "$L/MicYouWire.kt" "$L/LinkNet.kt" "$L/MmLinkCrypto.kt" "$L/MmLinkProto.kt" "$L/MmLinkOpus.kt" "$L/MmLinkNet.kt" "$here/LinkTest.kt" -d "$here/.cache/out" 2>&1 | grep -v "^warning" || true
java -cp "$here/.cache/out:$jar:$(dirname "$(dirname "$(readlink -f "$(command -v "$KC")")")")/lib/kotlin-stdlib.jar" LinkTestKt
