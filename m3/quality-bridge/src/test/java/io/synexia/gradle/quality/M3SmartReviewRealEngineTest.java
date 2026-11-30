/*
 * Copyright 2026 Gradle and contributors.
 * SPDX-FileCopyrightText: 2026 Contributors to the Synexia Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.synexia.gradle.quality;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;

import org.gradle.testkit.runner.GradleRunner;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** Actual Maven CLI consumers; synthetic source receipts test admission, never semantic proof. */
final class M3SmartReviewRealEngineTest {
    @TempDir Path root;

    @Test
    void preBuildAdviceRerunsTheOriginalOwnerWhenConfigurationIsReused() throws Exception {
        setup("");
        String first = runner("m3PreBuildAdvice").build().getOutput();
        assertTrue(first.contains("Configuration cache entry stored"), first);
        Path report = root.resolve("build/m3-smart/pre-build.json");
        String expected = Files.readString(report);
        assertTrue(expected.contains("\"provider\":\"none\""), expected);
        assertTrue(expected.contains("\"buildOutcome\":\"not-run\""), expected);
        assertTrue(expected.contains("\"adviceStatus\":\"disabled\""), expected);
        Files.delete(report);
        String second = runner("m3PreBuildAdvice").build().getOutput();
        assertTrue(second.contains("Reusing configuration cache"), second);
        assertEquals(expected, Files.readString(report));
    }

    @Test
    void postBuildAdvicePreservesExplicitFailureAndOmitsRawLogText() throws Exception {
        setup("tasks.named('m3PostBuildAdvice') {\n"
                + "  buildOutcome.set('failure')\n"
                + "  buildLog.set(layout.projectDirectory.file('build.log'))\n}\n");
        Files.writeString(root.resolve("build.log"), "[ERROR] cannot find symbol PRIVATE_LOG_MARKER\nBUILD FAILURE\n");
        runner("m3PostBuildAdvice").build();
        String report = Files.readString(root.resolve("build/m3-smart/post-build.json"));
        assertTrue(report.contains("\"buildOutcome\":\"failure\""), report);
        assertTrue(report.contains("\"logStatus\":\"available\""), report);
        assertFalse(report.contains("PRIVATE_LOG_MARKER"), report);
        assertFalse(report.contains("\"llmCandidateTrusted\":true"), report);
    }

    @Test
    void codeAgentAcceptsBoundFixturesAndRefusesSourceDriftAfterConfigurationCacheReuse() throws Exception {
        setup("tasks.named('m3CodeAgent') {\n"
                + "  sourceRoot.set(layout.projectDirectory.dir('src'))\n"
                + "  preparationReport.set(layout.projectDirectory.file('receipts/preparation.json'))\n"
                + "  atomPatternManifest.set(layout.projectDirectory.file('receipts/atoms.tsv'))\n"
                + "  recipeCatalog.set(layout.projectDirectory.file('receipts/recipes.tsv'))\n}\n");
        String source = writeSyntheticReceipts();
        runner("m3CodeAgent").build();
        Path report = root.resolve("build/m3-smart/code-agent.json");
        String original = Files.readString(report);
        assertTrue(original.contains("\"status\":\"awaiting-review\""), original);
        assertTrue(original.contains("\"recipeExecuted\":false"), original);
        assertTrue(original.contains("\"semanticProofAuthenticated\":false"), original);
        assertTrue(original.contains("iteration-loop"), original);
        assertEquals(source, Files.readString(root.resolve("src/Example.java")));
        Files.writeString(root.resolve("src/Example.java"), source + "// changed after receipt publication\n");
        String failed = runner("m3CodeAgent").buildAndFail().getOutput();
        assertTrue(failed.contains("Reusing configuration cache"), failed);
        assertTrue(failed.contains("M3 code-agent refused"), failed);
        String refused = Files.readString(report);
        assertTrue(refused.contains("\"status\":\"refused\""), refused);
        assertFalse(refused.contains("\"status\":\"proposed\""), refused);
    }

    @Test
    void invalidPreparationIsRejectedByTheOriginalOwner() throws Exception {
        setup("tasks.named('m3CodeAgent') {\n"
                + "  sourceRoot.set(layout.projectDirectory.dir('src'))\n"
                + "  preparationReport.set(layout.projectDirectory.file('receipts/preparation.json'))\n"
                + "  atomPatternManifest.set(layout.projectDirectory.file('receipts/atoms.tsv'))\n"
                + "  recipeCatalog.set(layout.projectDirectory.file('receipts/recipes.tsv'))\n}\n");
        writeSyntheticReceipts();
        Files.writeString(root.resolve("receipts/preparation.json"), "{}\n");
        String failed = runner("m3CodeAgent").buildAndFail().getOutput();
        assertTrue(failed.contains("M3 code-agent refused"), failed);
        assertTrue(Files.readString(root.resolve("build/m3-smart/code-agent.json"))
                .contains("\"status\":\"refused\""));
    }

    @Test
    void substitutedEngineIsRefusedBeforeItCanPublishAdvice() throws Exception {
        setup("");
        Files.writeString(root.resolve("engine.jar"), "changed engine bytes\n");
        String failed = runner("m3PreBuildAdvice").buildAndFail().getOutput();
        assertTrue(failed.contains("SHA-256"), failed);
        assertFalse(Files.exists(root.resolve("build/m3-smart/pre-build.json")));
    }


    /**
     * Candidate-only acceptance for Maven #315 (with #317 merged into its
     * feature branch). Never run these tests against the production Maven pin.
     */
    @Test
    void candidateRefusesInvalidPreparationBeforeLaunchingSummarizer() throws Exception {
        requireRevalidationCandidate();
        setup(candidateAdviceConfiguration(candidateSummarizerCommand("unchanged")));
        writeSyntheticReceipts();
        Files.writeString(root.resolve("receipts/preparation.json"), "{}\n");

        String refused = runner("m3PreBuildAdvice").buildAndFail().getOutput();
        assertTrue(refused.contains("Build advice failed: CanonicalPreparationEvidenceRejected"), refused);
        assertFalse(Files.exists(root.resolve("summary-started.marker")),
                "a refused preparation report must not start an external summarizer");
        String report = Files.readString(root.resolve("build/m3-smart/pre-build.json"));
        assertTrue(report.contains("\"summaryStatus\":\"blocked-admission\""), report);
        assertTrue(report.contains("\"adviceStatus\":\"blocked-preparation\""), report);
        assertTrue(report.contains("\"preparationStatus\":\"refused\""), report);
    }

    @Test
    void candidateRejectsSameSizeTimestampRestoredSourceDriftAfterSummary() throws Exception {
        requireRevalidationCandidate();
        setup(candidateAdviceConfiguration(candidateSummarizerCommand("mutate")));
        String original = writeSyntheticReceipts();
        Path source = root.resolve("src/Example.java");
        long length = Files.size(source);
        java.nio.file.attribute.FileTime stamp = Files.getLastModifiedTime(source);

        String refused = runner("m3PreBuildAdvice").buildAndFail().getOutput();
        assertTrue(refused.contains("Build advice failed: CanonicalPreparationEvidenceRejected"), refused);
        assertTrue(Files.isRegularFile(root.resolve("summary-started.marker")),
                "valid preparation must allow the explicitly selected summarizer to run");
        assertEquals(length, Files.size(source), "test changes bytes but preserves byte length");
        assertEquals(stamp, Files.getLastModifiedTime(source), "test restores original file timestamp");
        assertFalse(original.equals(Files.readString(source)), "the summarizer must change source bytes");
        String report = Files.readString(root.resolve("build/m3-smart/pre-build.json"));
        assertTrue(report.contains("\"summaryStatus\":\"available\""), report);
        assertTrue(report.contains("\"preparationStatus\":\"refused\""), report);
        assertTrue(report.contains("\"adviceStatus\":\"blocked-preparation\""), report);
        assertTrue(report.contains("\"llmCandidate\":\"\""), report);
    }

    @Test
    void candidateAcceptsUnchangedPreparationAfterSummary() throws Exception {
        requireRevalidationCandidate();
        setup(candidateAdviceConfiguration(candidateSummarizerCommand("unchanged")));
        String original = writeSyntheticReceipts();
        String accepted = runner("m3PreBuildAdvice").build().getOutput();
        assertTrue(accepted.contains("BUILD SUCCESSFUL"), accepted);
        assertTrue(Files.isRegularFile(root.resolve("summary-started.marker")));
        assertEquals(original, Files.readString(root.resolve("src/Example.java")));
        String report = Files.readString(root.resolve("build/m3-smart/pre-build.json"));
        assertTrue(report.contains("\"summaryStatus\":\"available\""), report);
        assertTrue(report.contains("\"preparationStatus\":\"source-bound\""), report);
        assertTrue(report.contains("\"adviceStatus\":\"disabled\""), report);
        assertFalse(report.contains("\"adviceStatus\":\"blocked-preparation\""), report);
    }


    @Test
    void candidateRevokesAdvisoryWhenOriginalProviderMutatesSourceAfterInference() throws Exception {
        Path provider = candidateProviderFixture();
        setup(candidateProviderConfiguration(provider, "mcp-hook-drift-source.gguf", "m3PostBuildAdvice"));
        writeSyntheticReceipts();
        Files.writeString(root.resolve("llama-fixture"), "fixture backend only\n");
        Files.writeString(root.resolve("mcp-hook-drift-source.gguf"), "test-only synthetic model\n");

        String refused = runner("m3PostBuildAdvice").buildAndFail().getOutput();
        assertTrue(refused.contains("Build advice failed: CanonicalPreparationEvidenceRejected"), refused);
        assertTrue(Files.isRegularFile(root.resolve("mcp-hook-drift-source.gguf.started")),
                "the original provider must reach the inference boundary");
        assertTrue(Files.isRegularFile(root.resolve("mcp-hook-drift-source.gguf.mutated")),
                "the source-owner fixture must record its mutation before a successful reply");

        String report = Files.readString(root.resolve("build/m3-smart/post-build.json"));
        assertTrue(report.contains("\"buildOutcome\":\"failure\""), report);
        assertTrue(report.contains("\"preparationStatus\":\"refused\""), report);
        assertTrue(report.contains("\"adviceStatus\":\"blocked-preparation\""), report);
        assertTrue(report.contains("\"adviceErrorType\":\"CanonicalPreparationEvidenceRejected\""), report);
        assertTrue(report.contains("\"llmCandidate\":\"\""), report);
        assertTrue(report.contains("\"llmCandidateTrusted\":false"), report);
    }

    @Test
    void candidateRetainsSyntheticAdvisoryOnlyWithUnchangedReceipts() throws Exception {
        Path provider = candidateProviderFixture();
        setup(candidateProviderConfiguration(provider, "mcp-evidence-observer.gguf", "m3PostBuildAdvice"));
        String original = writeSyntheticReceipts();
        Files.writeString(root.resolve("llama-fixture"), "fixture backend only\n");
        Files.writeString(root.resolve("mcp-evidence-observer.gguf"), "test-only synthetic model\n");

        String accepted = runner("m3PostBuildAdvice").build().getOutput();
        assertTrue(accepted.contains("BUILD SUCCESSFUL"), accepted);
        assertTrue(Files.isRegularFile(root.resolve("mcp-evidence-observer.gguf.started")),
                "provider must actually run; missing fixture must never count as a pass");
        assertEquals(original, Files.readString(root.resolve("src/Example.java")));
        String report = Files.readString(root.resolve("build/m3-smart/post-build.json"));
        assertTrue(report.contains("\"buildOutcome\":\"failure\""), report);
        assertTrue(report.contains("\"preparationStatus\":\"source-bound\""), report);
        assertTrue(report.contains("\"adviceStatus\":\"available\""), report);
        assertTrue(report.contains("\"llmCandidate\":\"fake MCP advisory"), report);
        assertTrue(report.contains("\"llmCandidateTrusted\":false"), report);
    }

    /** The fixture is Maven's own Java17 modular MCP fake, never a model or provider fork. */
    private static Path candidateProviderFixture() throws Exception {
        requireRevalidationCandidate();
        String supplied = System.getenv("M3_SMART_REVALIDATION_FIXTURE_JAR");
        assumeTrue(supplied != null && !supplied.isBlank(),
                "requires original Maven #315 source-built modular MCP test fixture");
        Path original = Path.of(supplied).toAbsolutePath().normalize();
        assertTrue(Files.isRegularFile(original), "real original Maven test fixture JAR required");
        return original;
    }

    private String candidateProviderConfiguration(Path provider, String scenario, String task) throws Exception {
        Path local = root.resolve("mcp-fixture.jar");
        Files.copy(provider, local);
        return "tasks.named('" + task + "') {\n"
                + "  buildOutcome.set('failure')\n"
                + "  sourceRoot.set(layout.projectDirectory.dir('src'))\n"
                + "  preparationRequired.set(true)\n"
                + "  preparationReport.set(layout.projectDirectory.file('receipts/preparation.json'))\n"
                + "  optionLlm.set(true)\n"
                + "  backend.set('cli')\n"
                + "  chromeLlmJar.set(layout.projectDirectory.file('mcp-fixture.jar'))\n"
                + "  chromeLlmJarSha256.set('" + hash(Files.readAllBytes(local)) + "')\n"
                + "  llamaExecutable.set(layout.projectDirectory.file('llama-fixture'))\n"
                + "  modelFile.set(layout.projectDirectory.file('" + scenario + "'))\n"
                + "  timeoutSeconds.set(7)\n"
                + "}\n";
    }

    private static void requireRevalidationCandidate() throws Exception {
        String candidate = System.getenv("M3_SMART_REVALIDATION_CANDIDATE_JAR");
        String engine = System.getenv("M3_SMART_BUILDER_JAR");
        assumeTrue(candidate != null && !candidate.isBlank() && engine != null && !engine.isBlank(),
                "requires exact Maven #315 candidate containing merged-to-branch #317");
        assertEquals(Path.of(candidate).toRealPath(), Path.of(engine).toRealPath(),
                "candidate proof must never silently exercise an older Maven engine");
    }

    private static String candidateAdviceConfiguration(String command) {
        return "tasks.named('m3PreBuildAdvice') {\n"
                + "  sourceRoot.set(layout.projectDirectory.dir('src'))\n"
                + "  preparationRequired.set(true)\n"
                + "  preparationReport.set(layout.projectDirectory.file('receipts/preparation.json'))\n"
                + "  summarizer.set('" + command.replace("\\", "\\\\").replace("'", "\\'") + "')\n"
                + "}\n";
    }

    /** The Java source-file launcher is available on both supported JDK 17/21 hosts. */
    private String candidateSummarizerCommand(String action) throws Exception {
        Path script = root.resolve("CandidateSummary.java");
        Files.writeString(script, """
                import java.nio.file.Files;
                import java.nio.file.Path;
                import java.nio.file.attribute.FileTime;
                public final class CandidateSummary {
                    public static void main(String[] args) throws Exception {
                        Files.writeString(Path.of(args[1]), "executed");
                        if (args.length > 2 && "mutate".equals(args[2])) {
                            Path file = Path.of(args[0]);
                            FileTime beforeTime = Files.getLastModifiedTime(file);
                            String before = Files.readString(file);
                            String after = before.replace("int n=0", "int n=1");
                            if (before.equals(after) || before.length() != after.length()) {
                                throw new AssertionError("fixture did not change equal-length content");
                            }
                            Files.writeString(file, after);
                            Files.setLastModifiedTime(file, beforeTime);
                        }
                        System.out.println("summary-test-only");
                    }
                }
                """);
        return quote(Path.of(System.getProperty("java.home"), "bin", "java"))
                + " " + quote(script)
                + " " + quote(root.resolve("src/Example.java"))
                + " " + quote(root.resolve("summary-started.marker")) + " " + action;
    }

    private static String quote(Path path) {
        return "\"" + path.toAbsolutePath().normalize().toString().replace("\"", "\\\"") + "\"";
    }

    /** Source-owned Maven #320 semantic labels remain review-only under Gradle. */
    @Test
    void maven320OperatorHintsRemainSourceBoundWithoutExecution() throws Exception {
        Path java21 = originalOperatorJava21();
        String selectedJar = System.getenv("M3_OPERATOR_MAVEN_JAR");
        assumeTrue(selectedJar != null && !selectedJar.isBlank(), "original Maven #320 JAR required");
        String engine = System.getenv("M3_SMART_BUILDER_JAR");
        assertTrue(engine != null && !engine.isBlank());
        assertEquals(Path.of(selectedJar).toRealPath(), Path.of(engine).toRealPath());

        setup(operatorTaskConfiguration(java21, true));
        String originalSource = writeSyntheticReceipts();
        writeOperatorReceipts(originalSource);
        String success = runner("m3CodeAgent").build().getOutput();
        assertTrue(success.contains("BUILD SUCCESSFUL"), success);
        String report = Files.readString(root.resolve("build/m3-smart/code-agent.json"));
        assertTrue(report.contains("\"semanticOperatorFacts\":"), report);
        assertTrue(report.contains("\"operatorHints\":1"), report);
        assertTrue(report.contains("\"authority\":\"REVIEW_ONLY\""), report);
        assertTrue(report.contains("\"semanticProofAuthenticated\":false"), report);
        assertTrue(report.contains("\"promotionAuthority\":false"), report);
        assertTrue(report.contains("\"recipeExecuted\":false"), report);
        assertEquals(originalSource, Files.readString(root.resolve("src/Example.java")));

        // The source-owning Maven catalogue parser must refuse unsorted labels.
        Path operators = root.resolve("receipts/operators.tsv");
        Files.writeString(operators, Files.readString(operators)
                + "aaa-late\tFOLD\tLOGIC\t" + "c".repeat(64) + "\n");
        String refused = runner("m3CodeAgent").buildAndFail().getOutput();
        assertTrue(refused.contains("M3 code-agent refused"), refused);
        assertFalse(Files.readString(root.resolve("build/m3-smart/code-agent.json"))
                .contains("\"recipeExecuted\":true"));
    }

    @Test
    void maven320OperatorCatalogCannotBeSubmittedWithoutMachineLedger() throws Exception {
        Path java21 = originalOperatorJava21();
        setup(operatorTaskConfiguration(java21, false));
        writeSyntheticReceipts();
        Files.writeString(root.resolve("receipts/operators.tsv"),
                "operator_id\tfamily\tmatch_kind\tfingerprint_sha256\n"
                + "fold-sum\tFOLD\tLOGIC\t" + "c".repeat(64) + "\n");
        String refused = runner("m3CodeAgent").buildAndFail().getOutput();
        assertTrue(refused.contains("missing M3 review option: --machine-evidence"), refused);
        assertFalse(Files.exists(root.resolve("build/m3-smart/code-agent.json")));
    }

    private static Path originalOperatorJava21() throws Exception {
        String supplied = System.getenv("M3_OPERATOR_JAVA21");
        assumeTrue(supplied != null && !supplied.isBlank(),
                "source-built Maven #320 requires an explicit JDK21 executable");
        Path java = Path.of(supplied).toAbsolutePath().normalize();
        assertTrue(Files.isRegularFile(java), "source-built Maven JDK21 must exist");
        return java;
    }

    private static String operatorTaskConfiguration(Path java21, boolean withMachineLedger) {
        String selected = java21.toString().replace("\\", "\\\\").replace("'", "\\'");
        return "tasks.named('m3CodeAgent') {\n"
                + "  javaExecutable.set('" + selected + "')\n"
                + "  sourceRoot.set(layout.projectDirectory.dir('src'))\n"
                + "  preparationReport.set(layout.projectDirectory.file('receipts/preparation.json'))\n"
                + "  atomPatternManifest.set(layout.projectDirectory.file('receipts/atoms.tsv'))\n"
                + "  recipeCatalog.set(layout.projectDirectory.file('receipts/recipes.tsv'))\n"
                + (withMachineLedger
                    ? "  machineEvidence.set(layout.projectDirectory.file('receipts/machine.tsv'))\n" : "")
                + "  operatorCatalog.set(layout.projectDirectory.file('receipts/operators.tsv'))\n"
                + "}\n";
    }

    private void writeOperatorReceipts(String source) throws Exception {
        String logic = "c".repeat(64);
        Files.writeString(root.resolve("receipts/machine.tsv"),
                "source_path\tsource_sha256\tatom_id\tstructural_sha256\tlogic_sha256"
                + "\tsimhash64\tcontract_sha256\n"
                + "Example.java\t" + hash(source) + "\tatom-one\t" + "a".repeat(64)
                + "\t" + logic + "\t0000000000000000\t" + "d".repeat(64) + "\n");
        Files.writeString(root.resolve("receipts/operators.tsv"),
                "operator_id\tfamily\tmatch_kind\tfingerprint_sha256\n"
                + "fold-sum\tFOLD\tLOGIC\t" + logic + "\n");
    }

    private void setup(String configuration) throws Exception {
        String supplied = System.getenv("M3_SMART_BUILDER_JAR");
        assumeTrue(supplied != null && !supplied.isBlank(), "requires the original Maven smart-builder JAR");
        Path original = Path.of(supplied).toAbsolutePath().normalize();
        assertTrue(Files.isRegularFile(original), "explicit original engine must exist");
        Path engine = root.resolve("engine.jar");
        Files.copy(original, engine);
        String digest = hash(Files.readAllBytes(engine));
        String candidateJava = "";
        if (System.getenv("M3_SMART_REVALIDATION_CANDIDATE_JAR") != null) {
            String selected = System.getenv("M3_SMART_CANDIDATE_JAVA21");
            assertTrue(selected != null && !selected.isBlank(),
                    "Maven source-built Java 21 engine must have an explicit Java 21 runtime");
            Path java21 = Path.of(selected).toAbsolutePath().normalize();
            assertTrue(Files.isRegularFile(java21), "selected Maven Java 21 executable must exist");
            candidateJava = "  javaExecutable.set('"
                    + java21.toString().replace("\\", "\\\\").replace("'", "\\'") + "')\n";
        }
        Files.writeString(root.resolve("settings.gradle"), "rootProject.name = 'm3-smart-review-consumer'\n");
        Files.writeString(root.resolve("build.gradle"), "plugins { id 'io.synexia.m3.quality' }\n"
                + "tasks.withType(io.synexia.gradle.quality.M3SmartReviewTask).configureEach {\n"
                + "  engineJar.set(layout.projectDirectory.file('engine.jar'))\n"
                + "  engineSha256.set('" + digest + "')\n"
                + candidateJava + "}\n" + configuration);
    }

    private GradleRunner runner(String task) {
        return GradleRunner.create().withProjectDir(root.toFile()).withPluginClasspath()
                .withArguments(task, "--configuration-cache", "--configuration-cache-problems=fail", "--stacktrace");
    }

    /** Wire fixtures modeled on the Maven owner's tests; every attestation is explicitly synthetic. */
    private String writeSyntheticReceipts() throws Exception {
        Files.createDirectories(root.resolve("src"));
        Files.createDirectories(root.resolve("receipts"));
        String source = "class Example { int sum(int[] a) { int n=0; for(int v:a) n+=v; return n; } }\n";
        Files.writeString(root.resolve("src/Example.java"), source);
        String sourceHash = hash(source);
        String sourceDigest = hash("Example.java\0" + sourceHash + "\n");
        String proof = hash("SYNTHETIC RECEIVER TEST ONLY; NO EXECUTED PROOF");
        StringBuilder checkpoint = new StringBuilder("round\tphase\tsource_path\tbefore_sha256\tafter_sha256"
                + "\tcompiler_root\tcontract_root\tbehavior_root\tjit_root\n");
        for (int round = 1; round <= 2; round++) {
            for (String phase : List.of("INVENTORY", "FILE_ATOMIZATION", "FILE_PATTERNIZATION", "FILE_DOCUMENTATION")) {
                checkpoint.append(round).append('\t').append(phase).append("\tsrc/Example.java\t")
                        .append(sourceHash).append('\t').append(sourceHash);
                for (int i = 0; i < 4; i++) checkpoint.append('\t').append(proof);
                checkpoint.append('\n');
            }
        }
        Files.writeString(root.resolve("receipts/synthetic-checkpoints.tsv"), checkpoint);
        Files.writeString(root.resolve("receipts/atoms.tsv"), "# m3.atom-pattern.manifest.v1\n"
                + "source_path\tinput_sha256\toutput_sha256\tcheckpoint_path\tcheckpoint_sha256\n"
                + "src/Example.java\t" + sourceHash + "\t" + sourceHash
                + "\treceipts/synthetic-checkpoints.tsv\t" + hash(checkpoint.toString()) + "\n");
        String preparation = """
                {"schema":"synexia.smart-build.preparation.v1","status":"COMPLETE",
                 "sourceRoot":"src","sourceDigest":"%s","sourceFiles":1,"sourceBytes":%d,
                 "files":[{"path":"Example.java","sha256":"%s","bytes":%d,"kind":"JAVA","status":"COMPLETE",
                  "reason":"NO_SUPPORTED_EXTRACTION","atomPreparation":{"status":"UNCHANGED:NO_SUPPORTED_EXTRACTION:SYNTHETIC_TEST",
                  "candidateSha256":"%s","proposedHelpers":0},"patterns":[{"ownerKind":"METHOD","owner":"Example#sum",
                  "pattern":"ITERATION","exactSha256":"%s","structuralSha256":"%s","authority":"CANDIDATE_ONLY"}]}],
                 "recipes":[{"name":"com.synexia.rewrite.M3PreparePrivatePrimitiveAtomsRecipe","status":"EXECUTED","executedFiles":1,"rows":1},
                  {"name":"com.synexia.rewrite.M3JavaPatternInventoryRecipe","status":"EXECUTED","executedFiles":1,"rows":1}],
                 "atomCandidateFiles":0,"proposedPrivateHelpers":0,"patternRowCount":1,"patternCounts":{"ITERATION":1},"unsupportedFiles":0,
                 "executionProvenance":{"runner":"com.synexia.rewrite.ChromeLlmRecipeExecution","ownerRevision":"%s",
                  "ownerSources":{"synthetic-receiver-fixture":"%s"},"javaRuntime":"21","execution":"OPENREWRITE_SDK",
                  "sourceMutationAuthority":false,"promotionAuthority":false,"physicalExtractionExecuted":false},
                 "remainingStages":["com.synexia.rewrite.M3AtomizeRecipe","com.synexia.rewrite.M3PatternizeRecipe"]}
                """.formatted(sourceDigest, source.getBytes(StandardCharsets.UTF_8).length, sourceHash,
                        source.getBytes(StandardCharsets.UTF_8).length, sourceHash, proof, proof, "0".repeat(40), proof);
        Files.writeString(root.resolve("receipts/preparation.json"), preparation);
        Files.writeString(root.resolve("receipts/recipes.tsv"), "recipe_id\tpattern\tscope\topenrewrite_recipe\timplementation_sha256\n"
                + "iteration-loop\tITERATION\tFILE\tcom.synexia.rewrite.IterationLoop\t" + proof + "\n");
        return source;
    }

    private static String hash(String text) throws Exception {
        return hash(text.getBytes(StandardCharsets.UTF_8));
    }

    private static String hash(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }
}
