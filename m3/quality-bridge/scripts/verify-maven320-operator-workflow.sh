#!/bin/sh
# SPDX-License-Identifier: Apache-2.0
set -eu
ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/../../.." && pwd)
WF="$ROOT/.github/workflows/m3-gradle-maven320-operator-catalog.yml"
test -f "$WF" || { echo "operator catalog workflow missing" >&2; exit 1; }
once() {
    count=$(grep -F -c -- "$1" "$WF" || true)
    [ "$count" -eq 1 ] || { echo "operator gate mismatch: $1 ($count)" >&2; exit 1; }
}
once "java: ['17', '21']"
once "java-version: '21'"
once 'java-version: ${{ matrix.java }}'
once 'ref: 207f57ca92b7a97a8525dd84b11dbb82e9c2a218'
once 'M3_OPERATOR_JAVA21=%s'
once 'sha256sum -c m3/quality-bridge/receipts/M3-OPERATOR-CATALOG-20261130.sha256'
once 'M3_OPERATOR_MAVEN_JAR:'
once 'sh m3/quality-bridge/scripts/verify-maven320-operator-args.sh'
once "--tests '*M3SmartReviewCommandsTest'"
once "--tests '*M3SmartReviewRealEngineTest.maven320OperatorHintsRemainSourceBoundWithoutExecution'"
once "--tests '*M3SmartReviewRealEngineTest.maven320OperatorCatalogCannotBeSubmittedWithoutMachineLedger'"
once '  workflow_dispatch:'
printf '%s\n' 'PASS: original Maven320 semantic operator and Gradle TestKit gates retained'
