# M3 IDE-delta V1 — pre-copy row-budget admission

Status: **draft / release HOLD**. Exact Gradle source review, not a complete Gradle reactor or a current-head Maven cross-fork CI certificate.

## Source identities and scope

- Base: `hsoliwal/gradle@fcce48d7e94f619d4e01af43bdd27f976f620e2a`.
- Production preimage: `m3/quality-bridge/src/main/java/io/synexia/gradle/quality/M3IdeDeltaWire.java`, Git blob `3fb40a6e5fae7fd9ba6eede522b066d47556efe3`.
- Contract preimage: `m3/quality-bridge/src/test/java/io/synexia/gradle/quality/M3IdeDeltaBoundsContractMain.java`, Git blob `600b0e9713f660345ede59902ae25ad51d30069a`.
- Maven wire owner: `hsoliwal/maven@b9f0eee85d86db3a68c9d49cc6a8cdc486847712`, `M3ExternalBuildWire.java` blob `be5c8f30f3a1d44590acf7b5318945aa2dae8d94`.
- One existing production constructor and one existing bounded-wire contract test are modified; this document is additive. No new wire version, public API, task, plugin, or cache behavior.

## Invariant and reproduced defect

`Packet` must reject a list whose *reported* `size() > 65_536` before calling `List.copyOf`, while retaining its post-copy bound check for inconsistent list implementations. The original Gradle source instead called `List.copyOf` first. A hostile `AbstractList` reporting 65,537 entries with a rejecting `toArray()` failed with `OVERSIZED_LIST_COPIED` before the budget check. The Maven source owner already performs a pre-copy and post-copy check.

Patch: immediately after `Objects.requireNonNull(changes, "changes")`, add the same `IllegalArgumentException("delta row budget")` guard based on `changes.size()`. Leave the existing post-copy guard untouched. The two tests prove early rejection without reading/copying, and late rejection where `size()` lies but `toArray()` yields 65,537 elements.

## Executed local evidence before draft PR

- Exact Git blob preimages and postimage SHA-256 recorded; isolated source patch applies, reverses, reapplies; duplicate application refused.
- `javac --release 17 -encoding UTF-8 -Xlint:all -Werror` on available JDK21: PASS (major 61 bytecode); this is not JDK17 runtime execution.
- Existing original bounded-wire suite: 612 checks PASS. Proposed bounded-wire suite: 614 checks PASS. Unchanged canonical V1 wire contract PASS on both versions.
- 12,000 valid and 12,000 invalid deterministic V1 packets produced identical original/proposed accept/refuse transcripts; `javap -public -s` signatures matched.
- Additional heap settings 64 MiB, 96 MiB and 128 MiB passed locally. Original hostile-list defect fails as expected, corrected case passes.
- Review archive original SHA-256 `56847431d3c52034e86a58c8f5e865477781f07f51863288fd92556abf6f8cc1`. Locally verified exact-source independent replay; no claim that this archive is now part of the repository.

## Hard release gates

Full Gradle `m3/quality-bridge` compile/TestKit and configuration-cache check **NOT_RUN** for this branch. Current Maven owner cross-fork CI, actual hosted JDK17/21 runtime, source-history/license review, CodeQL/security checks and M3File/M3DB native parity **NOT_RUN**. This patch is intentionally reviewable before those gates. No auto-merge. No compiler/task skipping. `cache_admission=NEVER`.

### Residual limitation

The pre-copy check protects against an already over-budget *reported* size. An arbitrary malicious `List` can report a small size and make `toArray()` return an oversized array, causing allocation before the preserved post-copy refusal. This change does not claim an atomic allocation sandbox or a general cure for contradictory collection implementations. Diagnostics may be ordered differently for inputs that violate multiple independent constraints, but no previously invalid over-budget collection becomes accepted.

Approval/merge requires a current-head source-owned Gradle build and non-skipped TestKit with retained receipts; this document by itself is not admission evidence.
