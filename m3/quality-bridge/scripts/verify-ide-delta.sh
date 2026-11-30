#!/bin/sh
# SPDX-License-Identifier: Apache-2.0
set -eu
HERE=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)
SOURCE="$HERE/src/main/java/io/synexia/gradle/quality"
TEST="$HERE/src/test/java/io/synexia/gradle/quality"
DEST="$HERE/build/offline-ide-delta"
mkdir -p "$DEST"
if command -v javac >/dev/null 2>&1; then
  javac --release 17 -encoding UTF-8 -Xlint:all -Werror -d "$DEST" \
    "$SOURCE/M3IdeDeltaWire.java" \
    "$TEST/M3IdeDeltaWireContractMain.java" \
    "$TEST/M3IdeDeltaBoundsContractMain.java"
else
  # Reduced JDKs may lack ct.sym; this fallback does NOT prove --release 17.
  java -m jdk.compiler/com.sun.tools.javac.Main \
    -source 17 -target 17 -encoding UTF-8 -Xlint:all,-options -Werror -d "$DEST" \
    "$SOURCE/M3IdeDeltaWire.java" \
    "$TEST/M3IdeDeltaWireContractMain.java" \
    "$TEST/M3IdeDeltaBoundsContractMain.java"
fi
java -Xmx96m -cp "$DEST" io.synexia.gradle.quality.M3IdeDeltaWireContractMain
java -Xmx96m -cp "$DEST" io.synexia.gradle.quality.M3IdeDeltaBoundsContractMain
