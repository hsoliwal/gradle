/*
 * SPDX-FileCopyrightText: 2026 Contributors to the Synexia Project
 * SPDX-License-Identifier: Apache-2.0
 */
package io.synexia.gradle.quality;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/** Literal argv for the original Maven clustering CLI and its optional LSP providers. */
public final class M3CodeClusteringCommands {
    public static final String MAIN_CLASS = "org.apache.maven.plugins.clustering.CodeClustering";

    private M3CodeClusteringCommands() {}

    /** Original producer options; the provider owns profile and server-command interpretation. */
    public record Options(int minTokens, int radius, double fileThreshold, String failOn,
            String lspProfiles, String lspServers, Integer lspTimeoutSeconds,
            Map<String, String> lspProperties) {
        public Options {
            if (minTokens < 0 || radius < 0 || radius > 64
                    || !Double.isFinite(fileThreshold) || fileThreshold < 0 || fileThreshold > 1
                    || (lspTimeoutSeconds != null && lspTimeoutSeconds < 1)) {
                throw new IllegalArgumentException("invalid original Maven clustering option");
            }
            text(failOn);
            text(lspProfiles);
            text(lspServers);
            lspProperties = Map.copyOf(lspProperties);
            lspProperties.forEach((key, value) -> {
                if (!key.matches("clustering\\.lsp\\.[a-zA-Z][a-zA-Z0-9]*(\\.[a-zA-Z][a-zA-Z0-9]*)*")
                        || key.equals("clustering.lsp.profiles")
                        || key.equals("clustering.lsp.servers")
                        || key.equals("clustering.lsp.timeoutSeconds")) {
                    throw new IllegalArgumentException("unsupported original LSP property: " + key);
                }
                text(value);
            });
        }
    }

    /**
     * Preserves the original cluster/join/compare grammar and process exit policy.
     * Engine/provider byte validation belongs to the task's existing admission helpers.
     */
    public static List<String> command(String javaExecutable, File engineJar, List<File> providerJars,
            String mode, List<File> sources, File output, File baseline, File against,
            File receipts, Options options) {
        String java = M3QualityCommands.executable(javaExecutable);
        Objects.requireNonNull(options, "options");
        List<File> roots = List.copyOf(sources);
        requireMode(mode, roots, baseline, against, receipts, options.failOn());
        List<String> args = new ArrayList<>(List.of(java, "-Dfile.encoding=UTF-8",
                "-Dclustering.minTokens=" + options.minTokens(),
                "-Dclustering.radius=" + options.radius(),
                "-Dclustering.fileThreshold=" + options.fileThreshold(),
                "-Dclustering.lsp.profiles=" + options.lspProfiles(),
                "-Dclustering.lsp.servers=" + options.lspServers()));
        // Omission preserves each original profile's timeout (JDT defaults to 180 seconds).
        if (options.lspTimeoutSeconds() != null) {
            args.add("-Dclustering.lsp.timeoutSeconds=" + options.lspTimeoutSeconds());
        }
        new TreeMap<>(options.lspProperties()).forEach((key, value) -> args.add("-D" + key + "=" + value));
        if (mode.equals("compare")) {
            args.add("-Dclustering.failOn=" + options.failOn());
            if (receipts != null) args.add("-Dclustering.receipts=" + path(receipts));
        }
        args.addAll(List.of("-cp", M3PolyglotCommands.classpath(engineJar, providerJars), MAIN_CLASS, mode));
        if (!mode.equals("cluster")) args.add(path(baseline));
        if (mode.equals("join")) args.add(path(against));
        args.add(path(output));
        if (!mode.equals("join")) roots.forEach(root -> args.add(path(root)));
        return List.copyOf(args);
    }

    private static void requireMode(String mode, List<File> sources, File baseline, File against,
            File receipts, String failOn) {
        boolean valid = switch (mode) {
            case "cluster" -> !sources.isEmpty() && baseline == null && against == null;
            case "compare" -> !sources.isEmpty() && baseline != null && against == null;
            case "join" -> sources.isEmpty() && baseline != null && against != null;
            default -> false;
        };
        if (!valid || (!"compare".equals(mode) && (receipts != null || !failOn.isEmpty()))) {
            throw new IllegalArgumentException("invalid original Maven clustering mode or inputs");
        }
    }

    private static String path(File file) {
        return text(Objects.requireNonNull(file, "clustering path")
                .toPath().toAbsolutePath().normalize().toString());
    }

    private static String text(String value) {
        if (value == null || value.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("clustering arguments cannot contain control characters");
        }
        return value;
    }
}
