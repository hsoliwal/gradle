#!/bin/sh
# SPDX-License-Identifier: Apache-2.0
# Exact original Gradle source owner, never copied into the product tree.
set -eu
HERE=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)
REPO=$(CDPATH= cd -- "$HERE/../.." && pwd)
SOURCE_PATH='m3/quality-bridge/src/main/java/io/synexia/gradle/quality/M3IdeDeltaWire.java'
ORIGINAL='85043e9f76bd72652a83eff1092d7c387c85e080'
ORIGINAL_BLOB='7f3c42fbee79a4383b4fb5eec2019ef9216c3283'
CURRENT_BLOB='3fb40a6e5fae7fd9ba6eede522b066d47556efe3'
SOURCE="$REPO/$SOURCE_PATH"
TEST="$HERE/verification/java/io/synexia/gradle/quality/M3IdeDeltaRegressionDiffMain.java"
[ "$(git hash-object "$SOURCE")" = "$CURRENT_BLOB" ] || { echo 'REFUSED_CURRENT_CODEC_SOURCE_DRIFT' >&2; exit 1; }
[ -f "$TEST" ] && [ ! -L "$TEST" ] || { echo 'REFUSED_MISSING_DIFFERENTIAL' >&2; exit 1; }
WORK=$(mktemp -d)
trap 'rm -rf "$WORK"' EXIT HUP INT TERM
mkdir -p "$WORK/src" "$WORK/classes"
if [ -n "${M3_GRADLE_V1_BASELINE_FILE:-}" ]; then
  [ -f "$M3_GRADLE_V1_BASELINE_FILE" ] && [ ! -L "$M3_GRADLE_V1_BASELINE_FILE" ] || {
    echo 'REFUSED_BASELINE_FILE_NOT_REGULAR' >&2; exit 1;
  }
  cp -- "$M3_GRADLE_V1_BASELINE_FILE" "$WORK/baseline.java"
else
  git -C "$REPO" show "$ORIGINAL:$SOURCE_PATH" > "$WORK/baseline.java"
fi
[ "$(git hash-object "$WORK/baseline.java")" = "$ORIGINAL_BLOB" ] || {
  echo 'REFUSED_BASELINE_GIT_BLOB_DRIFT' >&2; exit 1;
}
python3 - "$WORK/baseline.java" "$WORK/src/M3IdeDeltaWireLegacy.java" <<'PY'
from pathlib import Path
import sys
source=Path(sys.argv[1]).read_text(encoding='utf-8')
assert source.count('M3IdeDeltaWire')==2, 'unexpected source identifier count'
Path(sys.argv[2]).write_text(source.replace('M3IdeDeltaWire','M3IdeDeltaWireLegacy'), encoding='utf-8')
PY
javac --release 17 -encoding UTF-8 -Xlint:all -Werror -d "$WORK/classes" \
  "$SOURCE" "$WORK/src/M3IdeDeltaWireLegacy.java" "$TEST"
java -Xmx64m -cp "$WORK/classes" io.synexia.gradle.quality.M3IdeDeltaRegressionDiffMain
java -Xmx96m -cp "$WORK/classes" io.synexia.gradle.quality.M3IdeDeltaRegressionDiffMain
