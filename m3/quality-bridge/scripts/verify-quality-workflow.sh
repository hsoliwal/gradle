#!/bin/sh
# SPDX-License-Identifier: Apache-2.0
# Fail if a merge or upstream sync accidentally loses a source-pinned
# Maven/Gradle cross-fork qualification lane.
set -eu

ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/../../.." && pwd)
WORKFLOW="$ROOT/.github/workflows/m3-gradle-quality-bridge.yml"
test -f "$WORKFLOW" || { echo "M3 quality workflow is missing" >&2; exit 1; }

require_count() {
    count=$(grep -F -c -- "$2" "$WORKFLOW" || true)
    if [ "$count" -ne "$1" ]; then
        printf 'Expected %s workflow contract entries (%s), found %s\n' "$1" "$2" "$count" >&2
        exit 1
    fi
}

require_once() {
    require_count 1 "$1"
}

require_once "ref: b47e9a1e9173502c19de9bb6657a4f88b3267487"
require_once "ref: 26efa14266288f8cb11c6232bbdc8ea94ae26134"
require_once "test --tests '*M3PolyglotRealEngineTest' --rerun-tasks"
require_once "test --tests '*M3PolyglotCacheRealEngineTest' --rerun-tasks"
require_once "test --tests '*M3PolyglotStateAliasesRealEngineTest' --rerun-tasks"
require_once "test --tests '*M3MachineFingerprintRealEngineTest' --rerun-tasks"
require_once "test --tests '*M3NormalizeAnalyzerXmlTaskTest' --rerun-tasks"
require_once "test --tests '*M3CompilerDiagnosticsRealEngineTest' --rerun-tasks"
require_once "explicitlyPinnedOriginalMavenConverterRunsSarifThroughReviewAndConfigurationCache"
require_once "PASS: eight non-skipped original-adapter Gradle acceptance cases"
require_once "PASS: two non-skipped original compiler-diagnostic Gradle acceptance cases"
require_once "mvn -B -ntp -f m3-maven-clustering/tools/code-clustering/pom.xml install"
require_once "mvn -B -ntp -f m3-maven-clustering/tools/code-clustering-lsp/pom.xml verify"
require_once "export M3_CLUSTERING_REQUIRED=true"
require_once "test --tests '*M3CodeClusteringRealEngineTest' --rerun-tasks"
require_once "PASS: three non-skipped original clustering and LSP Gradle acceptance cases"
require_once "run: sh m3/quality-bridge/scripts/verify-ide-delta.sh"
require_once "run: sh m3/quality-bridge/scripts/verify-polyglot-cache-args.sh"
require_once "run: sh m3/quality-bridge/scripts/verify-portable-backends.sh"
require_once "run: sh m3/quality-bridge/scripts/verify-machine-fingerprint-args.sh"
require_once "run: sh m3/quality-bridge/scripts/verify-compiler-diagnostics-args.sh"
require_once "ref: 64e5ce257c46207eac32407f00979cfc4a79767e"
require_once "test --tests '*M3ProjectDbRealEngineTest' --rerun-tasks"
require_once "test --tests '*M3ProjectDbGradleNativeRealEngineTest' --rerun-tasks"
require_once "run: sh m3/quality-bridge/scripts/verify-project-db-args.sh"
require_once "  push:"
require_once "  pull_request:"
require_once "  workflow_dispatch:"

# Alias qualification includes the original dry-run fix, independently of
# the older #149 cache. The alias and native-advice checkouts share this pin.
require_count 2 "ref: ff1b0939e8ac962352d5fe4f4461808e867ef670"

# Maven #198 is an independent, merge-pinned LLVM SPI producer. A host Clang
# smoke is mandatory in CI but is not proof of the user's LLVM fork ABI.
require_once "ref: 83284eb8de8758fa9ffa84ca6c2d764e67c183c8"
require_once "test --tests '*M3LlvmProviderRealEngineTest' --rerun-tasks"
# Maven #206 optional storage adapters are independently source-pinned;
# missing native drivers must never silently select the embedded backend.
require_once "  m3-maven206-portable-crossfork:"
require_once "ref: fee3ca7cd8ca0b698d7308103836e99074479950"
require_once "test --tests '*M3PortableEnginesRealEngineTest' --rerun-tasks"

# Maven #203 is a separate optional LLVM/MLIR/LLD provider artifact; its
# ServiceLoader and protocol are not covered by the older compiler-only #198.
require_once "ref: 3441dc1e91a2835b7b6bca608ffb9676565d9eff"
require_once "run: sh m3/quality-bridge/scripts/verify-llvm-tools-inventory.sh"
require_once "test --tests '*M3LlvmToolsProviderRealEngineTest' --rerun-tasks"
require_once "mvn -B -ntp -f m3-maven-llvm-tools/tools/m3-llvm-tools-provider/pom.xml verify"

# Advice and source-bound recipe nomination use the original Java/JNI owner.
require_once "test --tests '*M3SmartReviewRealEngineTest' --rerun-tasks"

# Preserve the exact current SARIF and original LSP source-owner proof lanes.
require_once "  m3-current-sarif-crossfork:"
require_once "  m3-current-lsp-source-owner:"
require_count 3 "ref: be265dfddafab45d3480df1e398fabbc4689295c"
require_once "test --tests '*M3NormalizeAnalyzerXmlTaskTest.realMavenSarif*' --rerun-tasks"
require_once "Reject missing or skipped real adapter test receipts"
require_once "mvn -B -ntp -f m3-maven-current-lsp/tools/code-clustering-lsp/pom.xml verify"

# The real Gradle consumer lane supplements original source tests.
require_once "  m3-live-cdt-sarif-crossfork-20261207:"
require_once "ref: 9708f347d7efa09d0da0b25524637639a09c0e5d"
require_once "python3 m3/quality-bridge/scripts/qualify-live-crossfork.py --self-test"
require_once "Execute real CDT via original Maven and Gradle, then SARIF parity and input alias refusal"

# Independent exact reconciled SARIF source-owner lane; retain historical pins.
require_once "  m3-post371-original-sarif-crossfork:"
require_once "ref: 5e715df4f1eb5bbb332ce63d17ab275b1b3da76a"
require_once "Qualify original descriptor severity and URI root through Gradle review and cache replay"

# Independent exact merged #379 lane; retain the #376 source and all historical pins.
require_once "  m3-post379-original-sarif-crossfork:"
require_once "ref: 62b6b99a0d2a84eaf55d6a01c9abfe8b2fb68347"
require_once "Qualify original V5 artifact identities through Gradle review and fresh cache replay"
require_once ' --artifact-identity'

# Receiver byte-snapshot repair must retain standalone regression coverage and refreshed pins.
require_once "Verify bounded analyzer snapshot bytes with the original standalone reader"
require_count 3 "f7c9267f87c7da3f73e34467c7619fcd50ad8279"
require_count 2 "10e928577d6c39e5e3c757735ce26075652454c1"
require_once "62339d8cbe2a4934407806a32eff1c844e0c48a9"

# New source owner closure does not replace any original historical lane.
require_once "  m3-post385-lsp-crossfork:"
require_once "maven_ref: 5376afaf89d9a5633c2b5bb6538802a8feba0959"
require_once "maven_ref: de38dbf24050c3175b1f624d518be5770cc97f4b"
require_once "lsp_tree: 20c2be193ce46c43b8f1e35badd90f2f16e3bb49"
require_once "producer: [post385, post386, post388, post390, post392]"
require_once "maven_ref: a62215d12acd820a292e187f020b6a8055952660"
require_once "lsp_tree: 167d8d676051a42a4664a70140119727a7ce8f0e"
require_once 'PASS LSP range: CRLF second line max-int end cannot overflow'
require_once "PASS interrupt remote pending request cancelled"
require_once "lsp request cancellation: all checks passed"
require_once "c309bca82977b70865b0644febb99af25c8c2928"
require_once "Qualify merged LSP with real clangd and original fallback through fresh Gradle cache replay"
require_once "PASS: post385 original clustering TestKit cases executed without skips"

# The original lexical and LSP owners advance as one source-pinned pair.
require_once "maven_ref: 4a90108b83666363c5293c7a6c75424617c68b01"
require_count 2 "engine_tree: 5b566f9e77397b07f94cd274e34daa0098a9c2ca"
require_once "lsp_tree: 0de27306e70fbd08abbcdfeec4f96d62f496f594"
require_count 3 "engine_tree: 2c9135acf6e5d35f2a7d53c8bb9e06c14562cf36"
require_once "PASS logical EOL CR C functions and comments"
require_once "PASS LSP logical mixed CR CRLF LF ranges and lines"

# Original caller cancellation is conserved through the receiving frontend.
require_once "maven_ref: 46bf7d3ed899908ba3e92d5430c61cc9a8a16aa5"
require_once "lsp_tree: eb41a0e04542dc8a7299927da7b5ca3e4211f2d9"
require_once "PASS frontend interrupt original cancellation propagated"
require_once "PASS frontend pre-interrupt no server or fallback"
require_once "PASS frontend timeout ordinary fallback atoms conserved"

# Keep the shared original artifact verifier bound and current receiver identity.
require_once "Verify bounded engine and SPI artifact streaming digest"
require_once "2c520c6050459ad233ea31e7c5517bf7cbcfe768"

printf '%s\n' "PASS: historical and current source-pinned M3 Gradle/Maven CI lanes retained"
