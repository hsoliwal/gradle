/*
 * SPDX-FileCopyrightText: 2026 Contributors to the Synexia Project
 * SPDX-License-Identifier: Apache-2.0
 */
package io.synexia.gradle.quality;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.gradle.testkit.runner.GradleRunner;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** Differential acceptance against original source-built Maven engine and LSP artifacts. */
@Tag("original-maven-clustering")
final class M3CodeClusteringRealEngineTest {
    private static final List<String> CLUSTER_REPORTS = List.of("ATOM_HASHES.tsv", "CLUSTERS.tsv",
            "PLANE_SUMMARY.tsv", "FILE_PAIRS.tsv", "FILE_CLUSTERS.tsv");
    @TempDir Path root;

    @Test
    void originalClusterAndJoinReportsMatchDirectCliBytes() throws Exception {
        Path engine = engine();
        fixture(engine, List.of());
        Files.writeString(root.resolve("src/Example.java"),
                "class Example { int sum(int n) { return n + 1; } int plus(int m) { return m + 1; } }\n");
        Path direct = root.resolve("build/direct-cluster");
        assertEquals(0, original(engine, List.of(), List.of(),
                List.of("cluster", direct.toString(), root.resolve("src").toString())));
        runner("m3CodeClustering").build();
        equalReports(direct, output(), CLUSTER_REPORTS);

        Path left = root.resolve("left.tsv");
        Path right = root.resolve("right.tsv");
        Files.copy(direct.resolve("ATOM_HASHES.tsv"), left);
        Files.copy(output().resolve("ATOM_HASHES.tsv"), right);
        append("tasks.named('m3CodeClustering') {\n mode.set('join')\n"
                + " baseline.set(layout.projectDirectory.file('left.tsv'))\n"
                + " against.set(layout.projectDirectory.file('right.tsv'))\n}\n");
        Path directJoin = root.resolve("build/direct-join");
        assertEquals(0, original(engine, List.of(), List.of(),
                List.of("join", left.toString(), right.toString(), directJoin.toString())));
        runner("m3CodeClustering").build();
        equalReports(directJoin, output(), List.of("JOIN.tsv", "COVERAGE.tsv"));
    }

    @Test
    void originalCompareFailureRetainsExitThreeAndExactReport() throws Exception {
        Path engine = engine();
        fixture(engine, List.of());
        Path source = root.resolve("src/Example.java");
        Files.writeString(source, "class Example { int value() { return 1; } }\n");
        Path baselineOutput = root.resolve("build/baseline");
        assertEquals(0, original(engine, List.of(), List.of(),
                List.of("cluster", baselineOutput.toString(), root.resolve("src").toString())));
        Files.copy(baselineOutput.resolve("ATOM_HASHES.tsv"), root.resolve("baseline.tsv"));
        Files.writeString(source, "class Example { int value() { return 2; } }\n");
        append("tasks.named('m3CodeClustering') {\n mode.set('compare')\n"
                + " baseline.set(layout.projectDirectory.file('baseline.tsv'))\n"
                + " failOn.set('LITERALS_CHANGED')\n}\n");
        Path direct = root.resolve("build/direct-compare");
        assertEquals(3, original(engine, List.of(), List.of("-Dclustering.failOn=LITERALS_CHANGED"),
                List.of("compare", root.resolve("baseline.tsv").toString(), direct.toString(),
                        root.resolve("src").toString())));
        String failed = runner("m3CodeClustering", "--stacktrace").buildAndFail().getOutput();
        assertTrue(failed.contains("non-zero exit value 3"), failed);
        equalReports(direct, output(), List.of("COMPARE.tsv"));
    }

    @Test
    void originalLspProviderRunsOnlyWhenExplicitlySelectedAndMatchesDirectCli() throws Exception {
        Path engine = engine();
        List<Path> providers = lspProviders();
        fixture(engine, providers);
        Files.writeString(root.resolve("src/example.js"), "function example(values) {\n"
                + " let result = 0;\n for (const value of values) { result += value; }\n return result;\n}\n");
        Path marker = root.resolve("server-events.txt");
        Path helper = Path.of(M3ClusteringProtocolServer.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        String selected = "js=\"" + javaExecutable() + "\" -cp \"" + helper + "\" "
                + M3ClusteringProtocolServer.class.getName() + " \"" + marker + "\"";

        Map<String, String> ambient = new HashMap<>(System.getenv());
        ambient.put("CLUSTERING_LSP_SERVERS", selected);
        runner("m3CodeClustering").withEnvironment(ambient).build();
        assertFalse(Files.exists(marker), "ambient server selection must not start a process");
        assertFalse(Files.readString(output().resolve("ATOM_HASHES.tsv")).contains("serverChosen"));

        Path direct = root.resolve("build/direct-lsp");
        assertEquals(0, original(engine, providers, List.of("-Dclustering.lsp.servers=" + selected),
                List.of("cluster", direct.toString(), root.resolve("src").toString())));
        assertTrue(Files.readString(direct.resolve("ATOM_HASHES.tsv")).contains("serverChosen"),
                "the original LSP provider, not lexical fallback, must supply the symbol");
        assertEquals(1, Files.readAllLines(marker).stream().filter("symbols"::equals).count());
        append("tasks.named('m3CodeClustering') { lspServers.set('" + groovy(selected) + "') }\n");
        runner("m3CodeClustering", "--configuration-cache", "--configuration-cache-problems=fail").build();
        equalReports(direct, output(), CLUSTER_REPORTS);
        assertEquals(2, Files.readAllLines(marker).stream().filter("symbols"::equals).count());
        String replay = runner("m3CodeClustering", "--configuration-cache", "--configuration-cache-problems=fail")
                .build().getOutput();
        assertTrue(replay.contains("Reusing configuration cache"), replay);
        equalReports(direct, output(), CLUSTER_REPORTS);
        assertEquals(3, Files.readAllLines(marker).stream().filter("symbols"::equals).count(),
                "the untracked task must execute the original LSP provider again on configuration reuse");
    }

    private Path engine() throws Exception {
        String supplied = requiredArtifact("M3_CLUSTERING_JAR");
        Path original = Path.of(supplied).toAbsolutePath().normalize();
        assertTrue(Files.isRegularFile(original), "supplied original Maven engine must exist");
        Path engine = root.resolve("engine.jar");
        Files.copy(original, engine);
        return engine;
    }

    private List<Path> lspProviders() throws Exception {
        String supplied = requiredArtifact("M3_CLUSTERING_LSP_CLASSPATH");
        List<Path> originals = Arrays.stream(supplied.split(Pattern.quote(File.pathSeparator)))
                .map(Path::of).sorted(Comparator.comparing(path -> path.getFileName().toString())).toList();
        assertTrue(originals.size() >= 4, "original LSP provider, LSP4J, JSON-RPC and Gson must be supplied");
        Path directory = Files.createDirectories(root.resolve("vendor"));
        List<Path> local = new ArrayList<>();
        for (Path original : originals) {
            assertTrue(Files.isRegularFile(original), "explicit original LSP classpath entry must exist: " + original);
            Path copy = directory.resolve(original.getFileName());
            Files.copy(original, copy);
            local.add(copy);
        }
        return List.copyOf(local);
    }

    private static String requiredArtifact(String name) {
        String supplied = System.getenv(name);
        boolean available = supplied != null && !supplied.isBlank();
        if (Boolean.parseBoolean(System.getenv("M3_CLUSTERING_REQUIRED"))) {
            assertTrue(available, "required original-artifact acceptance is missing " + name);
        } else {
            assumeTrue(available, "NOT_RUN: original-artifact acceptance requires " + name);
        }
        return supplied;
    }

    private void fixture(Path engine, List<Path> providers) throws Exception {
        Files.createDirectories(root.resolve("src"));
        Files.writeString(root.resolve("settings.gradle"), "rootProject.name = 'original-maven-clustering'\n");
        StringBuilder build = new StringBuilder("plugins { id 'io.synexia.m3.quality' }\n"
                + "tasks.named('m3CodeClustering') {\n"
                + " engineJar.set(layout.projectDirectory.file('engine.jar'))\n"
                + " engineSha256.set('" + sha256(engine) + "')\n"
                + " javaExecutable.set('" + groovy(javaExecutable()) + "')\n"
                + " minTokens.set(2)\n lspTimeoutSeconds.set(5)\n");
        for (Path provider : providers) {
            String filename = provider.getFileName().toString();
            build.append(" providerJars.from(layout.projectDirectory.file('vendor/")
                    .append(groovy(filename)).append("'))\n")
                    .append(" providerJarSha256.put('").append(groovy(filename)).append("', '")
                    .append(sha256(provider)).append("')\n");
        }
        Files.writeString(root.resolve("build.gradle"), build.append("}\n"));
    }

    /** Independent original CLI invocation: deliberately does not use the Gradle command builder. */
    private int original(Path engine, List<Path> providers, List<String> options, List<String> arguments)
            throws Exception {
        String classpath = engine + providers.stream().map(path -> File.pathSeparator + path)
                .collect(Collectors.joining());
        List<String> command = new ArrayList<>(List.of(javaExecutable(), "-Dfile.encoding=UTF-8",
                "-Dclustering.minTokens=2", "-Dclustering.lsp.profiles=", "-Dclustering.lsp.servers=",
                "-Dclustering.lsp.timeoutSeconds=5"));
        command.addAll(options);
        command.addAll(List.of("-cp", classpath, "org.apache.maven.plugins.clustering.CodeClustering"));
        command.addAll(arguments);
        Path log = Files.createTempFile(root, "original-maven-", ".log");
        ProcessBuilder builder = new ProcessBuilder(command).directory(root.toFile()).redirectErrorStream(true)
                .redirectOutput(log.toFile());
        builder.environment().put("CLUSTERING_LSP_PROFILES", "");
        builder.environment().put("CLUSTERING_LSP_SERVERS", "");
        Process process = builder.start();
        try {
            assertTrue(process.waitFor(45, TimeUnit.SECONDS), "original CLI exceeded deadline; " + log);
            return process.exitValue();
        } finally {
            if (process.isAlive()) process.destroyForcibly();
        }
    }

    private void equalReports(Path expected, Path actual, List<String> names) throws Exception {
        for (String name : names) {
            assertArrayEquals(Files.readAllBytes(expected.resolve(name)), Files.readAllBytes(actual.resolve(name)), name);
        }
    }

    private GradleRunner runner(String... arguments) {
        return GradleRunner.create().withProjectDir(root.toFile()).withPluginClasspath().withArguments(arguments);
    }

    private Path output() {
        return root.resolve("build/reports/m3/code-clustering");
    }

    private void append(String text) throws Exception {
        Path build = root.resolve("build.gradle");
        Files.writeString(build, Files.readString(build) + text);
    }

    private static String javaExecutable() {
        boolean windows = System.getProperty("os.name").toLowerCase(java.util.Locale.ROOT).startsWith("windows");
        return Path.of(System.getProperty("java.home"), "bin", windows ? "java.exe" : "java").toString();
    }

    private static String groovy(String value) {
        return value.replace("\\", "\\\\").replace("'", "\\'");
    }

    private static String sha256(Path path) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(path)));
    }
}
