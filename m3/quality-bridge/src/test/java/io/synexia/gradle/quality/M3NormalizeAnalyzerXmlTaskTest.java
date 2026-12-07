/*
 * SPDX-FileCopyrightText: 2026 Contributors to the Synexia Project
 * SPDX-License-Identifier: Apache-2.0
 */
package io.synexia.gradle.quality;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;

import org.gradle.testkit.runner.GradleRunner;
import org.gradle.testkit.runner.TaskOutcome;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** No original Checkstyle/PMD process is started by this TestKit fixture. */
final class M3NormalizeAnalyzerXmlTaskTest {
    @TempDir
    Path project;

    // Source-owned Maven SARIF fixture semantics: Maven #94 and its current
    // AnalyzerXmlNormalizerContractTestMain; this is not a CodeQL CLI run.
    @Test
    void realMavenSarifPreservesOriginalFindings() throws Exception {
        String source = """
                {"version":"2.1.0","runs":[{
                  "results":[
                    {"ruleId":"java/sql-injection","level":"error",
                     "message":{"text":"Untrusted query input"},
                     "locations":[{"physicalLocation":{
                       "artifactLocation":{"uri":"src/A.java","uriBaseId":"%%SRCROOT%%"},
                       "region":{"startLine":22,"startColumn":3}}}]},
                    {"ruleId":"java/path-traversal","level":"warning",
                     "message":{"text":"Unsafe access"},
                     "locations":[{"physicalLocation":{
                       "artifactLocation":{"index":0},"region":{"startLine":7}}}]},
                    {"ruleId":"java/information","level":"note",
                     "message":{"text":"Project-wide observation"},"locations":[]},
                    {"kind":"pass"}],
                  "artifacts":[{"location":{"uri":"src/B.java","uriBaseId":"%%SRCROOT%%"}}],
                  "originalUriBaseIds":{"%%SRCROOT%%":{"uri":"%s"}},
                  "invocations":[{"executionSuccessful":true}],
                  "tool":{"driver":{"name":"CodeQL"}}}]}
                """.formatted(project.toUri().toASCIIString());
        assertSarifParity(source, "COMPLETE", 3, java.util.List.of(
                "CodeQL.java/sql-injection\tERROR\tsrc/A.java\t22\t3\t",
                "CodeQL.java/path-traversal\tWARNING\tsrc/B.java\t7\t0\t",
                "CodeQL.java/information\tINFO\t\t0\t0\t"));
    }

    @Test
    void realMavenSarifRefusesFalseComplete() throws Exception {
        String source = """
                {"version":"2.1.0","runs":[{"tool":{"driver":{"name":"CodeQL"}},
                   "results":[],"invocations":[{"executionSuccessful":false}]}]}
                """;
        assertSarifParity(source, "PARTIAL", 1, java.util.List.of(
                "SARIF.ToolExecutionError\tERROR\t\t0\t0\t"));
        Path report = project.resolve("build/reports/m3/import/analysis.tsv");
        Path digest = project.resolve("build/reports/m3/import/analysis.sha256");
        Files.delete(report);
        Files.delete(digest);
        Path build = project.resolve("build.gradle");
        Files.writeString(build, Files.readString(build)
                .replace("originalStatus.set('PARTIAL')", "originalStatus.set('COMPLETE')"));
        GradleRunner.create().withProjectDir(project.toFile()).withPluginClasspath()
                .withArguments("m3NormalizeAnalyzerXml", "--stacktrace").buildAndFail();
        assertTrue(!Files.exists(report), "a failed producer cannot publish COMPLETE");
        assertTrue(!Files.exists(digest), "a refused import cannot publish a new digest");
    }

    private void assertSarifParity(String source, String status, int findings,
            java.util.List<String> expectedRows) throws Exception {
        String supplied = System.getenv("M3_ADAPTER_JAR");
        assumeTrue(supplied != null && !supplied.isBlank(), "requires source-built Maven adapter");
        Path originalJar = Path.of(supplied);
        assertTrue(Files.isRegularFile(originalJar), "source-pinned Maven artifact must exist");
        Files.createDirectories(project.resolve("target"));
        Path jar = Files.copy(originalJar, project.resolve("adapter.jar"));
        String jarHash = HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(jar)));
        Path input = project.resolve("target/original.sarif");
        Files.writeString(input, source);
        Path direct = project.resolve("target/direct.tsv");
        Path directDigest = project.resolve("target/direct.sha256");
        Path log = project.resolve("target/direct.log");
        String executable = System.getProperty("os.name").startsWith("Windows") ? "java.exe" : "java";
        Path javaBin = Path.of(System.getProperty("java.home"), "bin", executable);
        Process process = new ProcessBuilder(javaBin.toString(), "-jar", jar.toString(),
                "SARIF", status, project.toString(), input.toString(), direct.toString(), directDigest.toString())
                .redirectErrorStream(true).redirectOutput(log.toFile()).start();
        if (!process.waitFor(60, java.util.concurrent.TimeUnit.SECONDS)) {
            process.destroyForcibly();
            throw new AssertionError("source-owned Maven SARIF adapter timed out");
        }
        assertTrue(process.exitValue() == 0, Files.readString(log));

        Files.writeString(project.resolve("settings.gradle"), "rootProject.name='m3-sarif-real-bridge'\n");
        Files.writeString(project.resolve("build.gradle"),
                "plugins { id 'io.synexia.m3.quality' }\n"
                + "tasks.named('m3NormalizeAnalyzerXml') {\n"
                + "  adapterJar.set(layout.projectDirectory.file('adapter.jar'))\n"
                + "  adapterSha256.set('" + jarHash + "')\n"
                + "  originalReport.set(layout.projectDirectory.file('target/original.sarif'))\n"
                + "  format.set('SARIF')\n"
                + "  originalStatus.set('" + status + "')\n"
                + "}\n");
        String output = GradleRunner.create().withProjectDir(project.toFile()).withPluginClasspath()
                .withArguments("m3NormalizeAnalyzerXml", "--stacktrace").build().getOutput();
        assertTrue(output.contains("status=" + status + ", findings=" + findings), output);
        Path report = project.resolve("build/reports/m3/import/analysis.tsv");
        Path digest = project.resolve("build/reports/m3/import/analysis.sha256");
        org.junit.jupiter.api.Assertions.assertArrayEquals(Files.readAllBytes(direct), Files.readAllBytes(report));
        org.junit.jupiter.api.Assertions.assertArrayEquals(Files.readAllBytes(directDigest), Files.readAllBytes(digest));
        String actualHash = HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(report)));
        assertTrue(actualHash.equals(Files.readString(digest).strip()), "matching report digest");
        String text = Files.readString(report);
        for (String row : expectedRows) {
            assertTrue(text.contains(row), row);
        }
        assertTrue(source.equals(Files.readString(input)), "original SARIF must remain unchanged");
    }

    @Test
    void explicitInvocationRefusesAnUnpinnedAdapterBeforeExecutingAnyTool() throws Exception {
        Files.createDirectories(project.resolve("target"));
        Files.writeString(project.resolve("target/checkstyle-result.xml"),
                "<checkstyle><file name=\"src/A.java\">"
                        + "<error line=\"1\" severity=\"warning\" source=\"Rule\" message=\"text\"/>"
                        + "</file></checkstyle>");
        Files.write(project.resolve("adapter.jar"), new byte[] {1, 2, 3, 4});
        Files.writeString(project.resolve("settings.gradle"), "rootProject.name='m3-adapter-test'\n");
        Files.writeString(project.resolve("build.gradle"),
                "plugins { id 'io.synexia.m3.quality' }\n"
                + "tasks.named('m3NormalizeAnalyzerXml') {\n"
                + "  adapterJar.set(layout.projectDirectory.file('adapter.jar'))\n"
                + "  adapterSha256.set('0' * 64)\n"
                + "  originalXml.set(layout.projectDirectory.file('target/checkstyle-result.xml'))\n"
                + "  format.set('CHECKSTYLE')\n"
                + "  originalStatus.set('PARTIAL')\n"
                + "}\n");
        var result = GradleRunner.create()
                .withProjectDir(project.toFile())
                .withPluginClasspath()
                .withArguments("m3NormalizeAnalyzerXml", "--stacktrace")
                .buildAndFail();
        assertTrue(result.getOutput().contains("adapter binary does not match its SHA-256 pin"));
        assertTrue(!Files.exists(project.resolve("build/reports/m3/import/analysis.tsv")));
    }

    @Test
    void sarifReportAliasPreservesOriginalBinaryPinAndNeverStartsCodeql() throws Exception {
        Files.createDirectories(project.resolve("target"));
        Files.writeString(project.resolve("target/codeql.sarif"),
                "{\"version\":\"2.1.0\",\"runs\":[]}");
        Files.write(project.resolve("adapter.jar"), new byte[] {5, 6, 7, 8});
        Files.writeString(project.resolve("settings.gradle"), "rootProject.name='m3-sarif-import'\n");
        Files.writeString(project.resolve("build.gradle"),
                "plugins { id 'io.synexia.m3.quality' }\n"
                + "tasks.named('m3NormalizeAnalyzerXml') {\n"
                + "  adapterJar.set(layout.projectDirectory.file('adapter.jar'))\n"
                + "  adapterSha256.set('0' * 64)\n"
                + "  originalReport.set(layout.projectDirectory.file('target/codeql.sarif'))\n"
                + "  format.set('SARIF')\n"
                + "  originalStatus.set('PARTIAL')\n"
                + "}\n");
        var output = GradleRunner.create()
                .withProjectDir(project.toFile())
                .withPluginClasspath()
                .withArguments("m3NormalizeAnalyzerXml", "--stacktrace")
                .buildAndFail().getOutput();
        assertTrue(output.contains("adapter binary does not match its SHA-256 pin"));
        assertTrue(!Files.exists(project.resolve("build/reports/m3/import/analysis.tsv")));
    }

    @Test
    void explicitSemgrepJsonImportDoesNotExecuteOriginalAnalyzerWhenAdapterPinFails() throws Exception {
        Files.createDirectories(project.resolve("target"));
        Files.writeString(project.resolve("target/original.json"),
                "{\"results\":[],\"errors\":[],\"paths\":{\"scanned\":[],\"skipped\":[]}}");
        Files.write(project.resolve("adapter.jar"), new byte[] {12, 34, 56});
        Files.writeString(project.resolve("settings.gradle"), "rootProject.name='m3-semgrep-import'\n");
        Files.writeString(project.resolve("build.gradle"),
                "plugins { id 'io.synexia.m3.quality' }\n"
                + "tasks.named('m3NormalizeAnalyzerXml') {\n"
                + "  adapterJar.set(layout.projectDirectory.file('adapter.jar'))\n"
                + "  adapterSha256.set('0' * 64)\n"
                + "  originalReport.set(layout.projectDirectory.file('target/original.json'))\n"
                + "  format.set('SEMGREP')\n"
                + "  originalStatus.set('PARTIAL')\n"
                + "}\n");
        var output = GradleRunner.create()
                .withProjectDir(project.toFile())
                .withPluginClasspath()
                .withArguments("m3NormalizeAnalyzerXml", "--stacktrace")
                .buildAndFail().getOutput();
        assertTrue(output.contains("adapter binary does not match its SHA-256 pin"));
        assertTrue(!Files.exists(project.resolve("build/reports/m3/import/analysis.tsv")));
    }

    @Test
    void explicitlyPinnedOriginalMavenConverterRunsSemgrepJsonWithoutGradleJsonEngine() throws Exception {
        String supplied = System.getenv("M3_ADAPTER_JAR");
        assumeTrue(supplied != null && !supplied.isBlank(),
                "Live converter JAR provided by the separate cross-fork CI job");
        Path originalJar = Path.of(supplied);
        assertTrue(Files.isRegularFile(originalJar), "CI's pinned Maven artifact must exist");

        Files.createDirectories(project.resolve("target"));
        Files.createDirectories(project.resolve("vendor"));
        Path jar = project.resolve("vendor/m3-analyzer-report-adapter.jar");
        Files.copy(originalJar, jar);
        String jarHash = HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(jar)));
        String source = """
                {
                  "version":"1.166.0",
                  "results":[{
                    "check_id":"java.original-rule",
                    "path":"src/A.java",
                    "start":{"line":12,"col":2},
                    "end":{"line":12,"col":8},
                    "extra":{"severity":"WARNING","message":"Original finding",
                      "metadata":{},"fingerprint":"original/1",
                      "lines":"sensitive original source excerpt"}
                  }],
                  "errors":[],
                  "paths":{"scanned":["src/A.java"],"skipped":[]}
                }
                """;
        Files.writeString(project.resolve("target/original-semgrep.json"), source);
        Files.writeString(project.resolve("settings.gradle"), "rootProject.name='m3-semgrep-live-bridge'\n");
        Files.writeString(project.resolve("build.gradle"),
                "plugins { id 'io.synexia.m3.quality' }\n"
                + "tasks.named('m3NormalizeAnalyzerXml') {\n"
                + "  adapterJar.set(layout.projectDirectory.file('vendor/m3-analyzer-report-adapter.jar'))\n"
                + "  adapterSha256.set('" + jarHash + "')\n"
                + "  originalReport.set(layout.projectDirectory.file('target/original-semgrep.json'))\n"
                + "  format.set('SEMGREP')\n"
                + "  originalStatus.set('PARTIAL')\n"
                + "}\n");

        var output = GradleRunner.create()
                .withProjectDir(project.toFile())
                .withPluginClasspath()
                .withArguments("m3NormalizeAnalyzerXml", "--stacktrace")
                .build().getOutput();
        assertTrue(output.contains("status=PARTIAL, findings=1"));
        Path normalized = project.resolve("build/reports/m3/import/analysis.tsv");
        Path digest = project.resolve("build/reports/m3/import/analysis.sha256");
        assertTrue(Files.isRegularFile(normalized));
        assertTrue(Files.isRegularFile(digest));
        String text = Files.readString(normalized);
        assertTrue(text.contains("java.original-rule\tWARNING\tsrc/A.java\t12\t2\t"));
        assertTrue(!text.contains("sensitive original source excerpt"),
                "Semgrep source snippets must not be copied into native evidence");
        String expected = Files.readString(digest).strip();
        String actual = HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(normalized)));
        assertTrue(expected.equals(actual), "Gradle's real Maven adapter must publish matching v1 bytes");
    }

    @Test
    void explicitlyPinnedOriginalMavenConverterRunsSarifThroughReviewAndConfigurationCache() throws Exception {
        prepareSarifReview(installOriginalAdapterForSarif());
        var first = sarifReview().build();
        assertEquals(TaskOutcome.SUCCESS, first.task(":m3NormalizeAnalyzerXml").getOutcome());
        assertEquals(TaskOutcome.SUCCESS, first.task(":m3ReviewAnalysis").getOutcome());
        assertTrue(first.getOutput().contains("status=PARTIAL, findings=1, errors=0"));
        byte[] original = verifiedSarifReport();
        var repeated = sarifReview().build();
        assertTrue(repeated.getOutput().contains("Reusing configuration cache."));
        assertEquals(TaskOutcome.SUCCESS, repeated.task(":m3NormalizeAnalyzerXml").getOutcome());
        assertEquals(TaskOutcome.SUCCESS, repeated.task(":m3ReviewAnalysis").getOutcome());
        assertArrayEquals(original, verifiedSarifReport());
    }

    private String installOriginalAdapterForSarif() throws Exception {
        String supplied = System.getenv("M3_ADAPTER_JAR");
        assumeTrue(supplied != null && !supplied.isBlank(),
                "requires the original Maven analyzer adapter JAR");
        Path original = Path.of(supplied);
        assertTrue(Files.isRegularFile(original), "source-pinned Maven adapter must exist");
        Files.createDirectories(project.resolve("vendor"));
        Path installed = project.resolve("vendor/adapter.jar");
        Files.copy(original, installed);
        return HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(installed)));
    }

    private void prepareSarifReview(String jarHash) throws Exception {
        Files.createDirectories(project.resolve("reports"));
        Files.writeString(project.resolve("reports/codeql.sarif"), originalCodeqlSarif());
        Files.writeString(project.resolve("settings.gradle"), "rootProject.name='m3-sarif-review'\n");
        Files.writeString(project.resolve("build.gradle"),
                "plugins { id 'io.synexia.m3.quality' }\n"
                + "def normalized = tasks.named('m3NormalizeAnalyzerXml') {\n"
                + "  adapterJar.set(layout.projectDirectory.file('vendor/adapter.jar'))\n"
                + "  adapterSha256.set('" + jarHash + "')\n"
                + "  originalReport.set(layout.projectDirectory.file('reports/codeql.sarif'))\n"
                + "  format.set('SARIF')\n"
                + "  originalStatus.set('PARTIAL')\n"
                + "}\n"
                + "tasks.named('m3ReviewAnalysis') {\n"
                + "  dependsOn(normalized)\n"
                + "  reportFile.set(normalized.flatMap { it.normalizedReport })\n"
                + "  expectedSha256.set(providers.fileContents(\n"
                + "      normalized.flatMap { it.normalizedSha256 }).asText.map { it.trim() })\n"
                + "  publishProblems.set(false)\n"
                + "  failOnReportedErrors.set(false)\n"
                + "}\n");
    }

    /** Synthetic original-report input; the fixture does not execute the CodeQL CLI. */
    private static String originalCodeqlSarif() {
        return """
                {"version":"2.1.0","runs":[{
                  "tool":{"driver":{"name":"CodeQL"}},
                  "originalUriBaseIds":{"SRC":{"uri":"src/"}},
                  "artifacts":[{"location":{"uri":"A.java","uriBaseId":"SRC"}}],
                  "invocations":[{"executionSuccessful":true}],
                  "results":[{
                    "ruleId":"java/source-check","level":"warning",
                    "message":{"text":"Original SARIF finding"},
                    "locations":[{"physicalLocation":{
                      "artifactLocation":{"index":0},
                      "region":{"startLine":12,"startColumn":2,
                        "snippet":{"text":"private source fragment"}}
                    }}]
                  }]
                }]}
                """;
    }

    private GradleRunner sarifReview() {
        return GradleRunner.create().withProjectDir(project.toFile()).withPluginClasspath()
                .withArguments("m3ReviewAnalysis", "--configuration-cache",
                        "--configuration-cache-problems=fail", "--stacktrace");
    }

    private byte[] verifiedSarifReport() throws Exception {
        Path report = project.resolve("build/reports/m3/import/analysis.tsv");
        byte[] bytes = Files.readAllBytes(report);
        var snapshot = M3AnalysisV1.parse(bytes);
        assertEquals(M3AnalysisV1.Status.PARTIAL, snapshot.status());
        assertEquals(1, snapshot.size());
        assertEquals(new M3AnalysisV1.Finding("CodeQL.java/source-check", M3AnalysisV1.Severity.WARNING,
                "src/A.java", 12, 2, "Original SARIF finding"), snapshot.entry(0));
        assertFalse(Files.readString(report).contains("private source fragment"));
        String actual = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        assertEquals(actual, Files.readString(report.resolveSibling("analysis.sha256")).strip());
        return bytes;
    }

    @Test
    void reviewTasksRemainLazyAndNoAnalyzerIsInvokedForSimpleTaskDiscovery() throws Exception {
        Files.writeString(project.resolve("settings.gradle"), "rootProject.name='m3-adapter-list'\n");
        Files.writeString(project.resolve("build.gradle"),
                "plugins { id 'io.synexia.m3.quality' }\n");
        var result = GradleRunner.create()
                .withProjectDir(project.toFile())
                .withPluginClasspath()
                .withArguments("tasks", "--all")
                .build();
        assertTrue(result.getOutput().contains("m3NormalizeAnalyzerXml"));
        assertTrue(result.getOutput().contains("m3NormalizeCompilerDiagnostics"));
        assertTrue(result.getOutput().contains("m3ReviewAnalysis"));
    }
}
