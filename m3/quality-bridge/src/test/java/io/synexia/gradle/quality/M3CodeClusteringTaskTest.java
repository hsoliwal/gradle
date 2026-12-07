/*
 * SPDX-FileCopyrightText: 2026 Contributors to the Synexia Project
 * SPDX-License-Identifier: Apache-2.0
 */
package io.synexia.gradle.quality;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import javax.tools.ToolProvider;

import org.gradle.testkit.runner.GradleRunner;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Synthetic CLI boundary tests; original Maven/LSP acceptance is a separate test class. */
final class M3CodeClusteringTaskTest {
    @TempDir Path root;

    @Test
    void registrationIsLazyAndHasNoBuildLifecycleDependency() throws Exception {
        fixture();
        String output = runner("check", "--dry-run").build().getOutput();
        assertFalse(output.contains(":m3CodeClustering"), output);
        assertFalse(Files.exists(root.resolve("invoked.txt")));
    }

    @Test
    void explicitArgumentsClearAmbientLspSelectionsAndReuseConfiguration() throws Exception {
        fixture();
        Map<String, String> environment = new HashMap<>(System.getenv());
        environment.put("CLUSTERING_LSP_PROFILES", "all");
        environment.put("CLUSTERING_LSP_SERVERS", "js=unrequested-server");
        environment.put("CLUSTERING_LSP_TIMEOUT_SECONDS", "1");
        String[] arguments = {"m3CodeClustering", "--configuration-cache", "--configuration-cache-problems=fail"};
        runner(arguments).withEnvironment(environment).build();
        List<String> captured = Files.readAllLines(root.resolve("invoked.txt"), StandardCharsets.UTF_8);
        assertEquals(List.of("cluster", root.resolve("build/reports/m3/code-clustering").toString(),
                root.resolve("src").toString()), captured);
        assertEquals(List.of("profiles=", "servers=", "timeout=null", "envProfiles=", "envServers=", "envTimeout="),
                Files.readAllLines(root.resolve("selections.txt"), StandardCharsets.UTF_8));
        String second = runner(arguments).withEnvironment(environment).build().getOutput();
        assertTrue(second.contains("Reusing configuration cache"), second);
        assertTrue(second.contains(":m3CodeClustering"), second);
    }

    @Test
    void changedProviderIsRefusedAfterConfigurationCacheReplay() throws Exception {
        fixture();
        Path provider = root.resolve("provider.jar");
        try (JarOutputStream empty = new JarOutputStream(Files.newOutputStream(provider))) {
            empty.putNextEntry(new JarEntry("marker.txt"));
            empty.write("original provider".getBytes(StandardCharsets.UTF_8));
            empty.closeEntry();
        }
        append("tasks.named('m3CodeClustering') {\n"
                + " providerJars.from(layout.projectDirectory.file('provider.jar'))\n"
                + " providerJarSha256.put('provider.jar', '" + sha256(provider) + "')\n}\n");
        String[] arguments = {"m3CodeClustering", "--configuration-cache", "--configuration-cache-problems=fail",
                "--stacktrace"};
        runner(arguments).build();
        Files.delete(root.resolve("invoked.txt"));
        Files.writeString(provider, "tampered provider");
        String failed = runner(arguments).buildAndFail().getOutput();
        assertTrue(failed.contains("Reusing configuration cache"), failed);
        assertTrue(failed.contains("M3 polyglot engine SHA-256 mismatch"), failed);
        assertFalse(Files.exists(root.resolve("invoked.txt")));
    }

    @Test
    void rejectsWrongEngineDigestBeforeStartingProcess() throws Exception {
        fixture();
        append("tasks.named('m3CodeClustering') { engineSha256.set('" + "0".repeat(64) + "') }\n");
        String failed = runner("m3CodeClustering", "--stacktrace").buildAndFail().getOutput();
        assertTrue(failed.contains("M3 polyglot engine SHA-256 mismatch"), failed);
        assertFalse(Files.exists(root.resolve("invoked.txt")));
    }

    @Test
    void rejectsOutputOverlappingSourcesBeforeStartingProcess() throws Exception {
        fixture();
        append("layout.buildDirectory.set(layout.projectDirectory.dir('src/build'))\n");
        String failed = runner("m3CodeClustering", "--stacktrace").buildAndFail().getOutput();
        assertTrue(failed.contains("clustering source and output scopes must be disjoint"), failed);
        assertFalse(Files.exists(root.resolve("invoked.txt")));
    }

    private GradleRunner runner(String... arguments) {
        return GradleRunner.create().withProjectDir(root.toFile()).withPluginClasspath().withArguments(arguments);
    }

    private void fixture() throws Exception {
        Path engine = fakeCli();
        Files.createDirectories(root.resolve("src"));
        Files.writeString(root.resolve("src/Example.java"), "class Example {}\n");
        Files.writeString(root.resolve("settings.gradle"), "rootProject.name = 'clustering-boundary'\n");
        Files.writeString(root.resolve("build.gradle"),
                "plugins { id 'base'; id 'io.synexia.m3.quality' }\n"
                + "tasks.named('m3CodeClustering') {\n"
                + " engineJar.set(layout.projectDirectory.file('engine.jar'))\n"
                + " engineSha256.set('" + sha256(engine) + "')\n}\n");
    }

    private void append(String text) throws Exception {
        Path build = root.resolve("build.gradle");
        Files.writeString(build, Files.readString(build) + text);
    }

    private Path fakeCli() throws Exception {
        String binary = "org/apache/maven/plugins/clustering/CodeClustering";
        Path source = root.resolve("fixture-source/" + binary + ".java");
        Files.createDirectories(source.getParent());
        Files.writeString(source, "package org.apache.maven.plugins.clustering;\n"
                + "public final class CodeClustering {\n"
                + " public static void main(String[] args) throws Exception {\n"
                + "  java.nio.file.Files.write(java.nio.file.Path.of(\"invoked.txt\"), java.util.List.of(args));\n"
                + "  java.nio.file.Files.write(java.nio.file.Path.of(\"selections.txt\"), java.util.List.of(\n"
                + "   \"profiles=\" + System.getProperty(\"clustering.lsp.profiles\"),\n"
                + "   \"servers=\" + System.getProperty(\"clustering.lsp.servers\"),\n"
                + "   \"timeout=\" + System.getProperty(\"clustering.lsp.timeoutSeconds\"),\n"
                + "   \"envProfiles=\" + System.getenv(\"CLUSTERING_LSP_PROFILES\"),\n"
                + "   \"envServers=\" + System.getenv(\"CLUSTERING_LSP_SERVERS\"),\n"
                + "   \"envTimeout=\" + System.getenv(\"CLUSTERING_LSP_TIMEOUT_SECONDS\")));\n"
                + " }\n}\n");
        Path classes = Files.createDirectories(root.resolve("fixture-classes"));
        assertEquals(0, ToolProvider.getSystemJavaCompiler().run(null, null, null,
                "--release", "17", "-d", classes.toString(), source.toString()));
        Path jar = root.resolve("engine.jar");
        try (JarOutputStream archive = new JarOutputStream(Files.newOutputStream(jar))) {
            archive.putNextEntry(new JarEntry(binary + ".class"));
            Files.copy(classes.resolve(binary + ".class"), archive);
            archive.closeEntry();
        }
        return jar;
    }

    private static String sha256(Path path) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(path)));
    }
}
