<!-- SPDX-License-Identifier: Apache-2.0 -->
# Original Maven clustering and LSP bridge

`m3CodeClustering` is an explicitly invoked, untracked Gradle task that runs the
original `org.apache.maven.plugins.clustering.CodeClustering` CLI. Maven's
`tools/code-clustering` owns scanning, fingerprints, grouping, comparison and
report bytes. Its optional `tools/code-clustering-lsp` provider owns original
LSP4J communication and language-server symbol mapping. No parser or server is
copied into Gradle, and applying the plugin does not start a process or attach
this task to `check` or `build`.

## Original artifacts and explicit selection

Build and qualify the original Maven artifacts separately. Supply the clustering
engine JAR and its SHA-256. Optional provider and dependency JARs each require
their own SHA-256, keyed by unique bare filename. The shared provider admission
places those JARs in filename order after the engine; original ServiceLoader
precedence follows that exact classpath order.

```groovy
tasks.named('m3CodeClustering') {
    engineJar.set(layout.projectDirectory.file('vendor/maven-code-clustering-plugin.jar'))
    engineSha256.set(providers.gradleProperty('m3.clustering.sha256'))
    sourceDirectories.setFrom(layout.projectDirectory.dir('src/main/java'))
    // providerJars and providerJarSha256 are empty until explicitly supplied.
}
```

The default mode is `cluster`; it writes the original `ATOM_HASHES.tsv`,
`CLUSTERS.tsv`, `PLANE_SUMMARY.tsv`, `FILE_PAIRS.tsv` and `FILE_CLUSTERS.tsv`
under `build/reports/m3/code-clustering`. `minTokens`, `radius` and
`fileThreshold` default to the original 12, 3 and 0.5. The Java executable
defaults to `java` and is separately configurable. A JDK with its system Java
compiler is required for the original Java front end.

For LSP atomization, add the source-built original LSP provider, LSP4J,
LSP4J JSON-RPC and Gson dependency JARs, pin every file, and set `lspProfiles`
or `lspServers`. The provider's own configuration grammar remains authoritative:

```groovy
tasks.named('m3CodeClustering') {
    providerJars.from(files('vendor/maven-code-clustering-lsp.jar',
        'vendor/org.eclipse.lsp4j.jar', 'vendor/org.eclipse.lsp4j.jsonrpc.jar',
        'vendor/gson.jar'))
    // Supply reviewed SHA-256 values for these exact four filenames.
    providerJarSha256.put('maven-code-clustering-lsp.jar', providers.gradleProperty('m3.lsp.sha256'))
    providerJarSha256.put('org.eclipse.lsp4j.jar', providers.gradleProperty('m3.lsp4j.sha256'))
    providerJarSha256.put('org.eclipse.lsp4j.jsonrpc.jar', providers.gradleProperty('m3.jsonrpc.sha256'))
    providerJarSha256.put('gson.jar', providers.gradleProperty('m3.gson.sha256'))
    lspProfiles.set('cdt')
    lspProperties.put('clustering.lsp.cdt.home', '/opt/llvm')
    lspTimeoutSeconds.set(60)
}
```

All options travel as literal Java arguments, with no shell. Additional
`lspProperties` must use the original `clustering.lsp.*` namespace and cannot
replace the separately modeled profiles, servers or global timeout properties.
Profiles and servers are always emitted explicitly. `lspTimeoutSeconds` is
optional: leaving it unset preserves original per-profile defaults, including
JDT's 180 seconds and the original general 60-second default. Setting it supplies
an explicit positive global override; original per-profile overrides still take
precedence.

The child environment clears `CLUSTERING_LSP_PROFILES`, `CLUSTERING_LSP_SERVERS`
and `CLUSTERING_LSP_TIMEOUT_SECONDS`, because Maven treats an empty property as
unset and would otherwise fall back to inherited values. Maven's standalone
environment behavior remains unchanged. Explicit profiles may still use the
original provider's documented home/PATH discovery.

## Original join and compare modes

`mode.set('join')` requires `baseline` and `against` atom tables and writes the
original `JOIN.tsv` and `COVERAGE.tsv`. Source directories are not used in this
mode. `mode.set('compare')` requires `baseline` plus source directories and
writes `COMPARE.tsv`; optional `receipts` and `failOn` are forwarded unchanged
to the original comparison implementation. `baseline` is also the left table
for join. No `snapshot` CLI mode is invented.

The original process's nonzero status fails the Gradle task, including original
compare status 3. Gradle reports that exact child exit value; Gradle's own build
process retains its normal failure exit convention. Findings do not otherwise
fail cluster mode. These are source-owned comparisons and reuse nominations,
not proof of semantic equivalence or authorization to modify sources.

## Path and execution contract

Source directories and optional tables/receipts must exist inside the configured
workspace. Output must be a strict descendant of Gradle's build directory,
disjoint from every source root and optional input file. Linked admission paths
and linked known report files are refused. The original producer owns traversal
inside admitted source roots; this task does not add a second filesystem scanner.

Engine and provider digests are rechecked on every invocation, including
configuration-cache reuse. No build-cache entry or goal/task skipping is admitted.
The original CLI publishes its own report files; a failed invocation can leave
partial original output, which is not accepted as a successful task result.
Preserve the failed process output and status instead of treating file presence
as qualification. No new success receipt is synthesized by the adapter.

## Verification and limits

Command tests cover the original three modes, literal arguments, immutable
plans and admission refusals. TestKit tests cover lazy registration, pin and
path refusal, environment selection and configuration-cache replay. The optional
`M3CodeClusteringRealEngineTest` requires `M3_CLUSTERING_JAR` pointing to a
source-built original engine. Set `M3_CLUSTERING_REQUIRED=true` in an acceptance
lane to make a missing artifact a failure, rather than a skip.

The LSP differential additionally requires `M3_CLUSTERING_LSP_CLASSPATH`, an
OS-path-separator-delimited list of the source-built original LSP provider and
original LSP4J/JSON-RPC/Gson dependencies. A controlled protocol server proves
the original LSP provider was exercised; it does not certify an installed JDT,
clangd or other real language server. The direct original CLI and Gradle task
must produce byte-identical original reports under the same ordered classpath.
The actual LSP test repeats the task with strict configuration-cache reuse,
requires another observed protocol request and rechecks all original report bytes.
Missing or skipped tests remain explicitly unverified. Source-code existence
does not establish current JDK17/21, Windows/Linux or original-server acceptance.
