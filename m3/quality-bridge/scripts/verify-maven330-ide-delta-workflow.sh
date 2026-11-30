#!/bin/sh
# SPDX-License-Identifier: Apache-2.0
set -eu
ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/../../.." && pwd)
WF="$ROOT/.github/workflows/m3-gradle-maven330-ide-delta.yml"
test -f "$WF" || { echo "Maven 330 IDE parity workflow missing" >&2; exit 1; }
once() {
    count=$(grep -F -c -- "$1" "$WF" || true)
    [ "$count" -eq 1 ] || {
        printf 'Expected exactly one IDE wire gate (%s), found %s\n' "$1" "$count" >&2
        exit 1
    }
}
once "java: ['17', '21']"
once 'ref: 71bd6f108ab47bc64adbaf8bb0e135310fbc2f93'
once 'fetch-depth: 0 # original Gradle codec revision required'
once 'sh m3/quality-bridge/scripts/verify-ide-delta-legacy-diff.sh'
once 'sh m3/quality-bridge/scripts/verify-ide-delta.sh'
once 'verify-ide-wire.sh'
once 'verify-original-wire-parity.sh'
once 'M3IdeDeltaMaven330ParityMain.java'
once 'M3IdeDeltaMaven330DifferentialMain.java'
once 'java -Xmx64m -cp "$work" io.synexia.gradle.quality.M3IdeDeltaMaven330DifferentialMain'
once 'java -Xmx96m -cp "$work" io.synexia.gradle.quality.M3IdeDeltaMaven330DifferentialMain'
once 'java -Xmx128m -cp "$work" io.synexia.gradle.quality.M3IdeDeltaMaven330DifferentialMain'
once 'java -Xmx128m -cp "$work" io.synexia.gradle.quality.M3IdeDeltaMaven330ParityMain'
once "--tests '*M3IdeDeltaExportTaskTest'"
once "--tests '*M3IdeDeltaReviewTaskTest' --rerun-tasks"
once 'sha256sum -c m3/quality-bridge/receipts/M3-IDE-DELTA-MAVEN330-20261130.sha256'
once '  workflow_dispatch:'
printf '%s\n' 'PASS: exact Maven 330 and Gradle bounded v1 source-owner CI gates retained'
