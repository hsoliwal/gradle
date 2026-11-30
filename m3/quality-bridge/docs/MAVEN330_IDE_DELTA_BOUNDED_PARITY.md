<!-- SPDX-License-Identifier: Apache-2.0 -->
# Maven #329/#330 IDE-delta bounded wire: Gradle parity

## Source owner and immutable inputs

Maven PR #329 merged the original bounded M3ExternalBuildWire decoder. Maven PR #330
added a separate exact-old-versus-new differential oracle. Gradle's existing
M3IdeDeltaWire still split the entire untrusted 8 MiB payload into strings
before applying the 65,536-row cap. This additive change keeps the V1 bytes
and public Gradle API but rejects excess rows before constructing a record.

- Exact Gradle base: 85043e9f76bd72652a83eff1092d7c387c85e080.
- Original Gradle source Git blob: 7f3c42fbee79a4383b4fb5eec2019ef9216c3283.
- Compiled postimage Git blob: 3fb40a6e5fae7fd9ba6eede522b066d47556efe3.
- Original Maven #330 merged source: 71bd6f108ab47bc64adbaf8bb0e135310fbc2f93.
- Canonical source-first recipe: Synexia PR #19620.

## Executed local proof

Exact old source rehashed to its Git blob. The exact Java 17-targeted
postimage compiled with javac --release 17 -Xlint:all -Werror.
Under Xmx96m, the bounded admission test completed 612 cases, including
65,536 valid rows, 65,537 refused, 4,096-character limits, source Unicode
and 300 fixed-seed canonical round trips. Exact legacy-versus-new Gradle
test comparison completed 5,606 accepted/refused byte-equivalence checks.
No observed packet needed a Maven goal or Gradle cache skip.

## New hosted gates (not yet executed)

The separately pinned Java17/21 CI runs original Maven #330 verifier and
original baseline parity scripts, then compiles actual Maven API and Gradle
codec in one source-compiled classpath. Its source-owned Java comparison
checks 806 exact Maven/Gradle packet cases. Existing Gradle producer and
reviewer TestKit suites must execute without JUnit skip/failure/error.
The source SHA-256 manifest is checked before running code.

Do not treat merged code, authored CI, synthetic test fixtures or JDK
compilation alone as a completed OpenRewrite SDK replay or Maven/Gradle
CI acceptance. Full SDK fixed-point, human DCO/licensing, whole-history
and cross-platform Eclipse/PDE remain pending. Keep draft/HOLD.

## Exact historical Gradle regression in CI (November 30)

The historical Gradle codec at `85043e9f76bd72652a83eff1092d7c387c85e080`
is read with `git show` from full checkout history, and its Git blob must
match `7f3c42fbee79a4383b4fb5eec2019ef9216c3283`.
The original class is renamed only in an isolated temporary directory.
The checked-in `M3IdeDeltaRegressionDiffMain` runs **5,606 fixed-seed
valid/invalid inputs**, comparing acceptance, v1 bytes, provider/project
identities and row semantics, at both `-Xmx64m` and `-Xmx96m`.

The new `verify-ide-delta-legacy-diff.sh` refuses source drift, a
missing test, and incorrect original Git blobs. The optional exact-hash
local override `M3_GRADLE_V1_BASELINE_FILE` supports offline source
qualification; it is not set in the hosted workflow, which fetches
the original Gradle commit with `fetch-depth: 0`. No historical
production Java is copied into the receiving repository.

**Actually executed locally:** 5,606 comparisons at each heap size;
the source guard and all five SHA-256 manifest entries passed.
The independent Maven #330 source execution, full TestKit, canonical
OpenRewrite SDK replay, and human DCO remain pending.
