<!--
SPDX-FileCopyrightText: 2026 Contributors to the Synexia Project
SPDX-License-Identifier: Apache-2.0
-->

# Gradle consumer of Maven-owned original analyzer evidence

Source snapshot: 2026-12-05, Asia/Kolkata.
Status: implemented and merged source; **current-master release acceptance
not established**. This is an admission and source-custody register, not a
replacement for current Java/Gradle TestKit or original analyzer results.

The canonical, more extensive source register lives with the original
Maven owner:
https://github.com/hsoliwal/maven/blob/master/docs/M3-STATIC-ANALYSIS-RELEASE-LEDGER-20261205.md

## Exact reviewed sources

- Original Maven master: 6fb51caeff3848bbf03bb01fdadcb6e0b2cb3270
- Receiving Gradle master: 9950a2db8032f8ed2ad90b907f768864ab26d85b

Gradle original quality-bridge source at this exact master:

| Source owner | Git blob | Purpose |
| --- | --- | --- |
| m3/quality-bridge/src/main/java/io/synexia/gradle/quality/M3AnalysisV1.java | b5a6c26ff793ace834b35a9ec449fb05812b1550 | Strict canonical v1 finding decoder, packed severity and deterministic row handling |
| m3/quality-bridge/src/main/java/io/synexia/gradle/quality/M3NormalizeAnalyzerXmlTask.java | 7b4ad02424abd89350470ee760dd9d94d0e605b2 | Opt-in adapter-JAR SHA-256 gate and report import; originalReport alias for JSON/logs |
| m3/quality-bridge/src/main/java/io/synexia/gradle/quality/M3ReviewAnalysisTask.java | d0acf5f8661d85e8bbd511dd4c0da432994ae7f0 | Explicit report review, optional Problems UI and baseline comparison |
| m3/quality-bridge/src/main/java/io/synexia/gradle/quality/M3QualityPlugin.java | aabb6985ef91d67a9a77c928e200cc5931cab33b | Lazy task registration, no default analyzer execution |

The existing M3AnalyzerAdapterCommands.java explicitly recognizes
CHECKSTYLE, PMD, SPOTBUGS, CPD, SARIF, SEMGREP, ECJ and JAVAC, matching the
actual source enum of Maven's AnalyzerXmlNormalizer.java at the reviewed
source revision. Source formats are original report projections, not new
analyzer implementations.

## Original-engine and task boundaries

1. Maven owns original report normalization, deterministic source facts
   and optional original Maven session receipt publication.
2. Gradle owns its own existing task graph, immutable argument vectors,
   original toolchain invocations and Gradle TestKit acceptance.
3. An original Gradle Checkstyle, PMD, SpotBugs, Semgrep, CodeQL, ECJ,
   javac or CPD task remains responsible for execution, configured rules,
   suppressions and exit behavior. The import task does not execute it.
4. The external Maven adapter JAR is user-supplied and checked by
   lowercase SHA-256 before execution. Gradle verifies normalized report
   SHA-256 and original-declared PARTIAL/FAILED/COMPLETE status afterward.
5. Original source code excerpts, autofix payloads and secret contents
   stay in the original report and should not be copied into normalized
   M3 evidence. An upstream report is untrusted until validated.
6. A complete status is the producer's claim, not a proof of full
   source/ruleset coverage. A report digest proves byte identity, not
   physical analyzer execution or independent correctness.
7. Neither importer nor report reviewer admits native Gradle cache reuse,
   compilation skipping, automatic tool download, implicit check tasks,
   or OpenRewrite source mutations. Those require separate explicit
   contracts and original test/behavior proofs.

## Merged Gradle PR provenance

Original quality bridge #9; packed severity #10; baseline and replay
#12/#15; original Checkstyle/PMD XML #14; SpotBugs #18; CPD #19;
SARIF #20; Semgrep #21; real original Maven converter JAR through
TestKit #22; corrected source pin #23. All have merged histories,
as verified on 2026-12-05.

Later related native Gradle work was merged in PRs #24, #33, #47,
#57, #73, #82, #83, #84 and #85. Their scope includes independent
polyglot, IDE-delta, original Maven-engine and selected TestKit gates;
their historical test claims do not qualify today's master by
implication. The current source must be reverified at its own SHA.

## Qualification matrix — do not promote without proof

| Gate | Evidence or open dependency |
| --- | --- |
| Exact Maven/Gradle source files | Read and Git-blob identities checked at the pinned commits above |
| Original analyzer converter JDK17/21 | Historical Maven run 43869306809 passed at PR #104 source; not a current 2026-12-05 master run |
| Actual pinned Maven converter JAR through Gradle | Source/TestKit workflow exists; current-master non-skipped live execution not verified in this checkpoint |
| Latest Maven Java CI | Run 47447809232 queued, not green |
| Latest Maven PR Check | Runs 47479957641, 47452547945, 47452161631 queued |
| Current Gradle TestKit and configuration cache | No confirmed successful exact-current-HEAD receipt in retrieved Actions list |
| Original analyzer CLI/provider differential | Not independently rerun here; retain HOLD |
| Native build/goal-skip cache key completeness | NOT ADMITTED |
| Source ABI and Windows/Linux behavior | Current exact-head all-platform verification not established |

Do not convert a skipped job, a historical green workflow, a GitHub merged
PR or a standalone digest check into a complete Maven/Gradle release claim.
For a future proof, record the original tool version, JAR content SHA-256,
Maven source commit, Gradle source commit, test fixture SHAs, non-skipped
JUnit counts, return codes, line-accurate failure logs and source/ABI
comparisons.

## Specific source execution commands (opt-in)

- Maven adapter: mvn -B -ntp -f tools/m3-analyzer-report-adapter/pom.xml verify
- Gradle quality bridge: ./gradlew --no-daemon -p m3/quality-bridge test
- Gradle configuration-cache smoke:
  ./gradlew --no-daemon -p m3/quality-bridge tasks --all --configuration-cache
- Run the historical original Maven adapter JAR from the exact reviewed
  Git source and verify its internal relocated Jackson parser, original
  SARIF/Semgrep report facts and SHA-256 sidecars.
- Run Gradle's real M3NormalizeAnalyzerXmlTaskTest with an explicitly
  provided converter JAR. If it skips due to missing external JAR, record
  SKIPPED, not PASS.

No Maven jar, Semgrep engine, CodeQL CLI, proprietary rules, secrets or
private Synexia source trees are copied into this document or new PR.

## Historical Drive archive

A separate 2026-12-04 Google Drive consolidation with original ZIP,
manifest, SHA ledger and release HOLD is retained unchanged:
https://drive.google.com/drive/folders/1LFAHjhj6GjwGqVsoiwNGuewpGkpgpxv2

This 2026-12-05 ledger advances source custody but does not rewrite old
verification receipts or promise that current master has passed all gates.
